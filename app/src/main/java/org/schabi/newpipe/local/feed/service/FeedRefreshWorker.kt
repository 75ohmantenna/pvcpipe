package org.schabi.newpipe.local.feed.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.settings.SettingsStartup

class FeedRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (SettingsStartup.isBlocked()) return Result.retry()
        val groupId = inputData.getLong(GROUP_ID, FeedGroupEntity.GROUP_ALL_ID)
        val cancellation = FeedRefresh.Cancellation()
        val session = FeedEventManager.begin(groupId)
        var lastNotification = 0L
        return try {
            withContext(Dispatchers.IO) { FeedRefreshCancellation.start(applicationContext, id, cancellation) }
            setForeground(foregroundInfo(FeedLoadState("", -1, -1)))
            val requestedAt = inputData.getLong(REQUESTED_AT, 0L).takeIf { it > 0L }
                ?.let { Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC) }
            val errors = FeedLoadManager(applicationContext).refresh(
                groupId,
                requestedAt = requestedAt,
                cancellation = cancellation
            ) { progress ->
                val state = when (progress) {
                    is FeedRefresh.Progress.Loading -> FeedLoadState(progress.description, progress.total, progress.current)

                    FeedRefresh.Progress.Processing -> FeedLoadState(
                        applicationContext.getString(R.string.feed_processing_message),
                        -1,
                        -1
                    )
                }
                session.post(
                    if (progress is FeedRefresh.Progress.Loading) {
                        FeedEventManager.Event.ProgressEvent(progress.current, progress.total)
                    } else {
                        FeedEventManager.Event.ProgressEvent(progressMessage = R.string.feed_processing_message)
                    }
                )
                val now = SystemClock.elapsedRealtime()
                if (state.currentProgress <= 0 || state.currentProgress == state.maxProgress || now - lastNotification >= NOTIFICATION_INTERVAL_MS) {
                    lastNotification = now
                    setProgress(
                        workDataOf(
                            CURRENT_PROGRESS to state.currentProgress,
                            MAX_PROGRESS to state.maxProgress,
                            PROCESSING to (progress == FeedRefresh.Progress.Processing)
                        )
                    )
                    setForeground(foregroundInfo(state))
                }
            }
            session.post(FeedEventManager.Event.SuccessResultEvent(errors))
            val output = workDataOf(ERROR_COUNT to errors.size, CANCELLED to cancellation.requested)
            if (errors.any { it is FeedRefresh.StorageException }) Result.failure(output) else Result.success(output)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            session.post(FeedEventManager.Event.ErrorResultEvent(e))
            Result.failure(workDataOf(ERROR_COUNT to 1, CANCELLED to cancellation.requested))
        } finally {
            session.close()
            withContext(NonCancellable + Dispatchers.IO) {
                FeedRefreshCancellation.finish(id, cancellation)
            }
        }
    }

    @SuppressLint("InlinedApi") // WorkManager handles the service type on older APIs.
    private fun foregroundInfo(state: FeedLoadState): ForegroundInfo {
        val context = applicationContext
        val notification = NotificationCompat.Builder(context, context.getString(R.string.notification_channel_id))
            .setOngoing(true)
            .setProgress(state.maxProgress, state.currentProgress, state.maxProgress < 0)
            .setSmallIcon(R.drawable.ic_newpipe_triangle_white)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentTitle(context.getString(R.string.feed_notification_loading))
            .setContentText(state.updateDescription.takeIf(String::isNotBlank))
            .addAction(
                R.drawable.ic_close,
                context.getString(R.string.cancel),
                PendingIntent.getBroadcast(
                    context,
                    NOTIFICATION_ID,
                    Intent(context, FeedRefreshCancelReceiver::class.java).setData(Uri.parse("pvcpipe://feed-refresh/$id")),
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val WORK_NAME = "FeedRefreshWorker"
        internal const val NOTIFICATION_ID = 7293450
        private const val GROUP_ID = "feed_group_id"
        private const val REQUESTED_AT = "requested_at"
        private const val GROUP_TAG = "feed_refresh_group:"
        private const val CURRENT_PROGRESS = "current_progress"
        private const val MAX_PROGRESS = "max_progress"
        private const val PROCESSING = "processing"
        const val ERROR_COUNT = "error_count"
        const val CANCELLED = "cancelled"
        private const val NOTIFICATION_INTERVAL_MS = 1500L

        fun enqueue(context: Context, groupId: Long): Operation {
            val request = OneTimeWorkRequestBuilder<FeedRefreshWorker>()
                .setInputData(workDataOf(GROUP_ID to groupId, REQUESTED_AT to System.currentTimeMillis()))
                .addTag("$GROUP_TAG$groupId")
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            return WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context, workId: UUID) {
            FeedRefreshCancellation.request(context, workId)
        }

        /** WorkManager owns accepted refreshes and can restore active progress after a process restart. */
        fun active(context: Context, groupId: Long): Flow<FeedLoadState?> = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkFlow(WORK_NAME)
            .map { work ->
                val processing = context.getString(R.string.feed_processing_message)
                work.firstNotNullOfOrNull { activeState(it, groupId, processing) }
            }
            .distinctUntilChanged()

        internal fun activeState(info: WorkInfo, groupId: Long, processingDescription: String = ""): FeedLoadState? {
            if (info.state.isFinished || !matchesGroup(info.tags, groupId)) return null
            return FeedLoadState(
                if (info.progress.getBoolean(PROCESSING, false)) processingDescription else "",
                info.progress.getInt(MAX_PROGRESS, -1),
                info.progress.getInt(CURRENT_PROGRESS, -1),
                info.id
            )
        }

        private fun matchesGroup(tags: Set<String>, groupId: Long) = "$GROUP_TAG$groupId" in tags || "$GROUP_TAG${FeedGroupEntity.GROUP_ALL_ID}" in tags
    }
}
