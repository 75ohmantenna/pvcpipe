package org.schabi.newpipe.local.feed.service

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FeedRefreshWorkManagerTest {
    @Test
    fun `queued requests deduplicate and survive observer detachment until user cancellation`() {
        val context = RuntimeEnvironment.getApplication()
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        shadowOf(connectivity).setActiveNetworkInfo(null)
        val manager = runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
            WorkManager.getInstance(context)
        }

        FeedRefreshWorker.enqueue(context, 10L).result.get(10, TimeUnit.SECONDS)
        val original = manager.getWorkInfosForUniqueWork(FeedRefreshWorker.WORK_NAME)
            .get(10, TimeUnit.SECONDS).single { !it.state.isFinished }
        assertEquals(NetworkType.CONNECTED, original.constraints.requiredNetworkType)
        assertEquals(WorkInfo.State.ENQUEUED, original.state)
        assertNull(FeedRefreshWorker.activeState(original, 20L))
        runBlocking {
            withTimeout(10_000) {
                assertEquals(FeedLoadState("", -1, -1, original.id), FeedRefreshWorker.active(context, 10L).filterNotNull().first())
            }
        }

        // first() has detached. The next refresh request must retain the accepted work ID and group.
        FeedRefreshWorker.enqueue(context, 20L).result.get(10, TimeUnit.SECONDS)
        val accepted = manager.getWorkInfosForUniqueWork(FeedRefreshWorker.WORK_NAME)
            .get(10, TimeUnit.SECONDS).single { !it.state.isFinished }
        assertEquals(original.id, accepted.id)
        assertNull(FeedRefreshWorker.activeState(accepted, 20L))

        FeedRefreshWorker.cancel(context, original.id)
        runBlocking {
            withTimeout(10_000) {
                val canceled = manager.getWorkInfoByIdFlow(original.id).filterNotNull().first { it.state.isFinished }
                assertEquals(WorkInfo.State.CANCELLED, canceled.state)
                val replay = manager.getWorkInfoByIdFlow(original.id).filterNotNull().first()
                assertEquals(canceled, replay)
                assertTrue(replay.state.isFinished)
                assertNull(FeedRefreshWorker.active(context, 10L).first())
            }
        }
    }
}
