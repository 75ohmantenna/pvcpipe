package org.schabi.newpipe.local.feed.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.WorkManager
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** User cancellation stops new extractions while active extractions finish their channel writes. */
internal object FeedRefreshCancellation {
    private const val PREFERENCES = "feed_refresh_cancellation"
    private val running = mutableMapOf<UUID, FeedRefresh.Cancellation>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Synchronized
    fun start(context: Context, id: UUID, cancellation: FeedRefresh.Cancellation) {
        running[id] = cancellation
        val preferences = preferences(context)
        val key = id.toString()
        if (preferences.getBoolean(key, false)) cancellation.stop()
        // A new unique run can prune old markers. Leave this run's marker through
        // WorkManager's terminal write, which happens after doWork has returned.
        val oldKeys = preferences.all.keys - key
        if (oldKeys.isNotEmpty()) {
            preferences.edit().apply { oldKeys.forEach(::remove) }.apply()
        }
    }

    @Synchronized
    fun finish(id: UUID, cancellation: FeedRefresh.Cancellation) {
        if (running[id] === cancellation) running.remove(id)
    }

    fun request(context: Context, workId: UUID, onComplete: () -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            try {
                val manager = WorkManager.getInstance(app)
                val active = manager.getWorkInfoById(workId).get()?.takeUnless { it.state.isFinished }
                if (active != null && recordRequest(app, active.id)) {
                    manager.cancelWorkById(active.id).result.get()
                    clearIfInactive(app, active.id)
                }
            } catch (e: Exception) {
                Log.e(FeedRefreshWorker.WORK_NAME, "Unable to cancel feed refresh", e)
            } finally {
                onComplete()
            }
        }
    }

    @Synchronized
    private fun recordRequest(context: Context, id: UUID): Boolean {
        if (!preferences(context).edit().putBoolean(id.toString(), true).commit()) {
            Log.w(FeedRefreshWorker.WORK_NAME, "Could not persist cancellation for $id")
        }
        val cancellation = running[id] ?: return true
        cancellation.stop()
        return false
    }

    @Synchronized
    private fun clearIfInactive(context: Context, id: UUID) {
        if (running[id] == null) preferences(context).edit().remove(id.toString()).apply()
    }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}

/** Receives the foreground notification's work-specific cancel action. */
class FeedRefreshCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val workId = intent.data?.lastPathSegment?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return
        val pending = goAsync()
        FeedRefreshCancellation.request(context, workId, pending::finish)
    }
}
