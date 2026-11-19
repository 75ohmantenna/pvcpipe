/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.feed.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.util.CancellableExtraction

/** Runs the production worker through a real Android connectivity stop and resumed attempt. */
class FeedWorkerInterruptionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.applicationContext
    private val connectivity = checkNotNull(context.getSystemService(ConnectivityManager::class.java))

    @Test
    fun runningJobRetriesOnlyUncommittedChannelsAfterConnectivityStopsWork() = runBlocking {
        requireDisposable()
        val manager = WorkManager.getInstance(context)
        check(work(manager).none { !it.state.isFinished }) { "Existing feed work must finish before this case" }

        val airplane = shell("settings get global airplane_mode_on").trim() == "1"
        val wifi = shell("settings get global wifi_on").trim() in setOf("1", "2")
        val mobile = shell("settings get global mobile_data").trim() != "0"
        val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance")
            .apply { isAccessible = true }
        val originalDatabase = databaseField.get(null)
        val preferences = SettingsPreferences.get(context)
        val fastKey = context.getString(R.string.feed_use_dedicated_fetch_method_key)
        val thresholdKey = context.getString(R.string.feed_update_threshold_key)
        val originalFast = preferences.all[fastKey]
        val originalThreshold = preferences.getString(thresholdKey, null)
        val originalDownloader = NewPipe.getDownloader()
        val localization = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry()
        val downloader = FeedFixtureDownloader()
        val database = TestDatabase.createReplacingNewPipeDatabase()
        try {
            seed(database)
            preferences.edit().putBoolean(fastKey, true).putString(thresholdKey, "300").apply()
            NewPipe.init(downloader, localization, country)
            setNetwork(airplane = false, wifi = true, mobile = true)
            withTimeout(30_000) { await { connectivity.activeNetwork != null } }
            ActivityScenario.launch(MainActivity::class.java).use {
                withTimeout(120_000) {
                    FeedRefreshWorker.enqueue(context, FeedGroupEntity.GROUP_ALL_ID)
                    val running = awaitWork(manager) { it.state == WorkInfo.State.RUNNING }
                    await { count(database, "feed") == 1 && downloader.calls(SECOND_CHANNEL) == 1 }
                    assertEquals(1, count(database, "feed_last_updated WHERE last_updated IS NOT NULL"))

                    FeedRefreshWorker.enqueue(context, FeedGroupEntity.GROUP_ALL_ID)
                    val active = work(manager).filterNot { it.state.isFinished }
                    assertEquals(listOf(running.id), active.map { it.id })

                    shell("cmd connectivity airplane-mode enable")
                    shell("svc wifi disable")
                    shell("svc data disable")
                    await { connectivity.activeNetwork == null }
                    awaitWork(manager) { it.id == running.id && it.state == WorkInfo.State.ENQUEUED }
                    await { downloader.cancelledRequest }
                    assertEquals(1, count(database, "feed"))
                    assertEquals(1, count(database, "streams"))

                    setNetwork(airplane = false, wifi = true, mobile = true)
                    await { connectivity.activeNetwork != null }
                    val complete = awaitWork(manager) { it.id == running.id && it.state.isFinished }
                    assertEquals(WorkInfo.State.SUCCEEDED, complete.state)
                    assertTrue(complete.runAttemptCount > running.runAttemptCount)
                    assertEquals(0, complete.outputData.getInt(FeedRefreshWorker.ERROR_COUNT, -1))
                    assertEquals(1, downloader.calls(FIRST_CHANNEL))
                    assertEquals(2, downloader.calls(SECOND_CHANNEL))
                    assertEquals(2, count(database, "feed"))
                    assertEquals(2, count(database, "streams"))
                    assertEquals(2, count(database, "feed_last_updated WHERE last_updated IS NOT NULL"))
                }
            }
        } finally {
            try {
                try {
                    manager.cancelUniqueWork(FeedRefreshWorker.WORK_NAME).result.get(10, TimeUnit.SECONDS)
                } finally {
                    setNetwork(airplane, wifi, mobile)
                }
            } finally {
                downloader.release()
                NewPipe.init(originalDownloader, localization, country)
                val editor = preferences.edit()
                if (originalFast is Boolean) editor.putBoolean(fastKey, originalFast) else editor.remove(fastKey)
                if (originalThreshold != null) editor.putString(thresholdKey, originalThreshold) else editor.remove(thresholdKey)
                editor.apply()
                try {
                    SettingsPreferences.flush(context)
                } finally {
                    databaseField.set(null, originalDatabase)
                    database.close()
                }
            }
        }
    }

    private fun requireDisposable() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("feedWorkerDisposable") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(context.packageName == "org.seventyfiveohmantenna.pvcpipe.debug")
        val nonce = checkNotNull(args.getString("feedWorkerNonce"))
        check(nonce.matches(Regex("[a-f0-9]{32}")))
        check(context.filesDir.resolve("phase4-feed-worker-allow").readText() == nonce)
    }

    private fun setNetwork(airplane: Boolean, wifi: Boolean, mobile: Boolean) {
        shell("cmd connectivity airplane-mode " + if (airplane) "enable" else "disable")
        shell("svc wifi " + if (wifi) "enable" else "disable")
        shell("svc data " + if (mobile) "enable" else "disable")
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun work(manager: WorkManager): List<WorkInfo> = manager.getWorkInfosForUniqueWork(FeedRefreshWorker.WORK_NAME).get(10, TimeUnit.SECONDS)

    private suspend fun awaitWork(manager: WorkManager, predicate: (WorkInfo) -> Boolean): WorkInfo {
        while (true) {
            work(manager).firstOrNull(predicate)?.let { return it }
            delay(100)
        }
    }

    private suspend fun await(predicate: () -> Boolean) {
        while (!predicate()) delay(100)
    }

    private fun count(database: AppDatabase, table: String): Int = database.query("SELECT COUNT(*) FROM $table", emptyArray()).use {
        check(it.moveToFirst())
        it.getInt(0)
    }

    private fun seed(database: AppDatabase) {
        database.subscriptionDAO().upsertAll(
            listOf(FIRST_CHANNEL, SECOND_CHANNEL).map { id ->
                SubscriptionEntity(
                    serviceId = 0,
                    url = channelUrl(id),
                    name = "Fixture $id"
                )
            }
        )
    }

    private class FeedFixtureDownloader : Downloader() {
        private val calls = ConcurrentHashMap<String, Int>()
        private val latch = CountDownLatch(1)
        private val client = OkHttpClient()

        @Volatile
        var cancelledRequest = false
            private set

        fun calls(channel: String) = calls[channel] ?: 0

        fun release() = latch.countDown()

        private fun awaitInterruptedCall(url: String): Nothing {
            // The fixture never executes this HTTP call. It gives the production extraction
            // scope a cancellable request to close when Android stops the running worker.
            val unusedCall = client.newCall(okhttp3.Request.Builder().url(url).build())
            val call = object : Call by unusedCall {
                override fun cancel() {
                    unusedCall.cancel()
                    cancelledRequest = true
                    latch.countDown()
                }
            }
            CancellableExtraction.startCall(call)
            try {
                check(latch.await(120, TimeUnit.SECONDS)) { "Second channel transfer was never stopped" }
                throw IOException("Controlled request stopped")
            } finally {
                CancellableExtraction.endCall(call)
            }
        }

        override fun execute(request: Request): Response {
            val url = request.url()
            val channel = Uri.parse(url).getQueryParameter("channel_id")
                ?: throw IOException("Unexpected test request: $url")
            if (channel != FIRST_CHANNEL && channel != SECOND_CHANNEL) throw IOException("Unexpected fixture channel: $channel")
            val count = calls.merge(channel, 1, Int::plus)
            if (channel == SECOND_CHANNEL && count == 1) {
                awaitInterruptedCall(url)
            }
            val video = if (channel == FIRST_CHANNEL) "aB012345678" else "bC012345678"
            val author = "<author><name>Fixture $channel</name><uri>${channelUrl(channel)}</uri></author>"
            val rss = """
                <feed>
                  $author
                  <entry>
                    <title>Fixture $video</title>
                    <link rel="alternate" href="https://www.youtube.com/watch?v=$video" />
                    $author
                    <published>${OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)}</published>
                    <media:statistics views="1" />
                  </entry>
                </feed>
            """.trimIndent()
            return Response(200, "OK", emptyMap(), rss, url)
        }
    }

    companion object {
        private const val FIRST_CHANNEL = "UC0123456789abcdefghijkl"
        private const val SECOND_CHANNEL = "UC1123456789abcdefghijkl"

        private fun channelUrl(id: String) = "https://www.youtube.com/channel/$id"
    }
}
