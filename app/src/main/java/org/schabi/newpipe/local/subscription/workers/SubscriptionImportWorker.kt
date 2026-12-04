package org.schabi.newpipe.local.subscription.workers

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsStartup

class SubscriptionImportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (SettingsStartup.isBlocked()) return Result.retry()
        val input = try {
            SubscriptionImportInput.fromData(inputData)
        } catch (e: Exception) {
            return importFailure(e)
        }
        val outcome = SubscriptionTransfer.create(applicationContext).`import`(input) { progress ->
            when (progress) {
                is SubscriptionTransfer.Progress.Loading -> {
                    val title = applicationContext.resources.getQuantityString(
                        R.plurals.load_subscriptions,
                        progress.total,
                        progress.total
                    )
                    setForeground(createForegroundInfo(title, progress.name, progress.current, progress.total))
                }

                is SubscriptionTransfer.Progress.Importing -> {
                    val title = applicationContext.resources.getQuantityString(
                        R.plurals.import_subscriptions,
                        progress.total,
                        progress.total
                    )
                    setForeground(
                        createForegroundInfo(title, null, progress.current, if (progress.current == 0) 0 else progress.total)
                    )
                }

                is SubscriptionTransfer.Progress.Exporting -> Unit
            }
        }
        return when (outcome) {
            is SubscriptionTransfer.Outcome.Failure -> importFailure(outcome.cause, outcome.failed, outcome.skipped)

            is SubscriptionTransfer.Outcome.Success -> {
                withContext(Dispatchers.Main) {
                    val message = SubscriptionImportPresentation.completion(
                        applicationContext.resources,
                        outcome.skipped,
                        outcome.failed
                    )
                    val duration = if (outcome.skipped > 0 || outcome.failed > 0) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                    Toast.makeText(applicationContext, message, duration).show()
                }
                Result.success()
            }
        }
    }

    private suspend fun importFailure(cause: Exception, failed: Int = 0, skipped: Int = 0): Result {
        if (BuildConfig.DEBUG) {
            Log.e(TAG, "Error while importing subscriptions", cause)
        }
        withContext(Dispatchers.Main) {
            if (failed > 0) {
                val message = SubscriptionImportPresentation.completion(applicationContext.resources, skipped, failed)
                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(applicationContext, R.string.subscriptions_import_unsuccessful, Toast.LENGTH_SHORT).show()
            }
        }
        return Result.failure()
    }

    @SuppressLint("InlinedApi") // WorkManager handles the service type on older APIs.
    private fun createForegroundInfo(
        title: String,
        text: String?,
        currentProgress: Int,
        maxProgress: Int
    ): ForegroundInfo {
        val notification =
            NotificationCompat
                .Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_newpipe_triangle_white)
                .setOngoing(true)
                .setProgress(maxProgress, currentProgress, currentProgress == 0)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentTitle(title)
                .setContentText(text)
                .addAction(
                    R.drawable.ic_close,
                    applicationContext.getString(R.string.cancel),
                    WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
                ).apply {
                    if (currentProgress > 0 && maxProgress > 0) {
                        setSubText(
                            SubscriptionImportPresentation.progress(
                                applicationContext,
                                currentProgress,
                                maxProgress
                            )
                        )
                    }
                }.build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val TAG = "SubscriptionImport"

        private const val NOTIFICATION_ID = 4568
        private const val NOTIFICATION_CHANNEL_ID = "newpipe"

        const val WORK_NAME = "SubscriptionImportWorker"
    }
}
