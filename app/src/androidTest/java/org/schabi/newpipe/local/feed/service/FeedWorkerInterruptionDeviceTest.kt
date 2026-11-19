/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.feed.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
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
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.settings.SettingsPreferencesBridge
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.util.CancellableExtraction

/** Runs the production worker through a real Android connectivity stop and resumed attempt. */
class FeedWorkerInterruptionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.applicationContext
    private val connectivity = checkNotNull(context.getSystemService(ConnectivityManager::class.java))

    private val hasTelephony by lazy {
        when (val status = shell("service check phone").trim()) {
            "Service phone: found" -> true
            "Service phone: not found" -> false
            else -> error("Unexpected phone service status: $status")
        }
    }

    @Test
    fun runningJobRetriesOnlyUncommittedChannelsAfterConnectivityStopsWork() = runBlocking<Unit> {
        requireDisposable()
        val manager = WorkManager.getInstance(context)
        check(work(manager).none { !it.state.isFinished }) { "Existing feed work must finish before this case" }

        val airplane = shell("settings get global airplane_mode_on").trim() == "1"
        val wifi = shell("settings get global wifi_on").trim() in setOf("1", "2")
        val mobile = shell("settings get global mobile_data").trim() != "0"
        val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance")
            .apply { isAccessible = true }
        val originalDatabase = databaseField.get(null)
        val originalDownloader = NewPipe.getDownloader()
        val localization = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry()
        val downloader = FeedFixtureDownloader()
        val database = TestDatabase.createReplacingNewPipeDatabase()
        var host: Activity? = null
        var restorePreferences: (() -> Unit)? = null
        var phase = "Preparing fixtures"
        fun diagnostics(): String {
            val work = runCatching { work(manager) }.getOrNull()?.joinToString { "${it.id}: ${it.state}, attempt ${it.runAttemptCount}, stop ${it.stopReason}, output ${it.outputData}" }
            val network = connectivity.activeNetwork
            return "phase=$phase, network=$network, capabilities=${network?.let(connectivity::getNetworkCapabilities)}, " +
                "work=$work, firstRequests=${downloader.calls(FIRST_CHANNEL)}, secondRequests=${downloader.calls(SECOND_CHANNEL)}, " +
                "requestCanceled=${downloader.cancelledRequest}, feed=${count(database, "feed")}; " +
                "wifi=${shell("cmd wifi status").trim()}, " +
                "defaultNetwork=${shell("dumpsys connectivity").lineSequence().firstOrNull { it.startsWith("Active default network:") }}"
        }
        try {
            seed(database)
            restorePreferences = installFixtureSettings()
            NewPipe.init(downloader, localization, country)
            phase = "Getting a validated default network before enqueue"
            enableNetwork(::diagnostics)
            // A local informational activity grants the app foreground eligibility without
            // loading home feeds or using ActivityScenario's focus-changing EmptyActivity.
            host = instrumentation.startActivitySync(
                Intent(context, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            phase = "Enqueuing the real WorkManager job"
            FeedRefreshWorker.enqueue(context, FeedGroupEntity.GROUP_ALL_ID).result.get(10, TimeUnit.SECONDS)
            val running = awaitWork(manager, ::diagnostics) { it.state == WorkInfo.State.RUNNING }
            phase = "Waiting for one committed channel and one active extraction"
            awaitPhase(30_000, ::diagnostics) { count(database, "feed") == 1 && downloader.calls(SECOND_CHANNEL) == 1 }
            assertEquals(1, count(database, "feed_last_updated WHERE last_updated IS NOT NULL"))

            phase = "Proving a duplicate request retains the running job"
            FeedRefreshWorker.enqueue(context, FeedGroupEntity.GROUP_ALL_ID).result.get(10, TimeUnit.SECONDS)
            val active = work(manager).filterNot { it.state.isFinished }
            assertEquals(listOf(running.id), active.map { it.id })

            phase = "Disconnecting the guest and waiting for the worker to stop"
            setNetwork(airplane = true, wifi = false, mobile = false)
            awaitPhase(15_000, ::diagnostics) { connectivity.activeNetwork == null }
            awaitWork(manager, ::diagnostics) { it.id == running.id && it.state == WorkInfo.State.ENQUEUED }
            awaitPhase(10_000, ::diagnostics) { downloader.cancelledRequest }
            assertEquals(1, count(database, "feed"))
            assertEquals(1, count(database, "streams"))

            phase = "Restoring a validated default network"
            enableNetwork(::diagnostics)
            phase = "Waiting for the same job ID to complete the interrupted extraction"
            val complete = awaitWork(manager, ::diagnostics) { it.id == running.id && it.state.isFinished }
            check(complete.state == WorkInfo.State.SUCCEEDED) { diagnostics() }
            assertTrue(complete.runAttemptCount > running.runAttemptCount)
            assertEquals(0, complete.outputData.getInt(FeedRefreshWorker.ERROR_COUNT, -1))
            assertEquals(1, downloader.calls(FIRST_CHANNEL))
            assertEquals(2, downloader.calls(SECOND_CHANNEL))
            assertEquals(2, count(database, "feed"))
            assertEquals(2, count(database, "streams"))
            assertEquals(2, count(database, "feed_last_updated WHERE last_updated IS NOT NULL"))
            Log.i(TAG, "Native constraint stop and retry assertions passed for ${complete.id}")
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
                try {
                    restorePreferences?.invoke()
                } finally {
                    databaseField.set(null, originalDatabase)
                    database.close()
                    host?.let { activity -> activity.runOnUiThread { activity.finish() } }
                }
            }
        }
    }

    private fun installFixtureSettings(): () -> Unit {
        // Replace only this process's settings adapter. An instrumentation crash must
        // not leave the guest's DataStore or rollback projection with fixture values.
        val installed = SettingsPreferences::class.java.getDeclaredField("installed").apply { isAccessible = true }
            .get(null) as Map<*, *>
        val entry = checkNotNull(installed[context.filesDir.absoluteFile])
        val preferencesField = entry.javaClass.getDeclaredField("preferences").apply { isAccessible = true }
        val original = SettingsPreferences.get(context)
        val values = original.all.mapNotNull { (key, value) -> value?.let { key to it } }.toMap().toMutableMap()
        values[context.getString(R.string.feed_use_dedicated_fetch_method_key)] = true
        values[context.getString(R.string.feed_update_threshold_key)] = "300"
        preferencesField.set(entry, SettingsPreferencesBridge(values))
        return { preferencesField.set(entry, original) }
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

    private fun hasValidatedNetwork(): Boolean {
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private suspend fun enableNetwork(diagnostics: () -> String) {
        radioCommand("cmd connectivity airplane-mode disable")
        awaitPhase(15_000, diagnostics) {
            shell("settings get global airplane_mode_on").trim() == "0"
        }
        // The setting is visible before the Wi-Fi service handles the airplane-mode
        // broadcast. Give it time to settle and retry if it still reports disabled.
        delay(1_000)
        radioCommand("svc wifi enable")
        if (hasTelephony) radioCommand("svc data enable")

        var lastWifiRequest = SystemClock.elapsedRealtime()
        var lastAssociation: Long? = null
        val validated = withTimeoutOrNull(60_000) {
            while (!hasValidatedNetwork()) {
                val wifi = shell("cmd wifi status")
                val now = SystemClock.elapsedRealtime()
                if (wifi.startsWith("Wifi is enabled") && !wifi.contains("AndroidWifi")) {
                    val previousAssociation = lastAssociation
                    if (previousAssociation == null || now - previousAssociation >= 10_000) {
                        radioCommand("cmd wifi connect-network AndroidWifi open")
                        lastAssociation = now
                    }
                } else if (wifi.startsWith("Wifi is disabled") && now - lastWifiRequest >= 4_000) {
                    radioCommand("svc wifi enable")
                    lastWifiRequest = now
                }
                delay(1_000)
            }
            true
        }
        check(validated == true) { "Default network was not validated after enabling the radios: ${diagnostics()}" }
    }

    private fun setNetwork(airplane: Boolean, wifi: Boolean, mobile: Boolean) {
        buildList {
            add("cmd connectivity airplane-mode " + if (airplane) "enable" else "disable")
            add("svc wifi " + if (wifi) "enable" else "disable")
            if (hasTelephony) add("svc data " + if (mobile) "enable" else "disable")
        }.forEach(::radioCommand)
    }

    private fun radioCommand(command: String) {
        Log.i(TAG, "$command: ${shell(command).trim()}")
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun work(manager: WorkManager): List<WorkInfo> = manager.getWorkInfosForUniqueWork(FeedRefreshWorker.WORK_NAME).get(10, TimeUnit.SECONDS)

    private suspend fun awaitWork(
        manager: WorkManager,
        diagnostics: () -> String,
        predicate: (WorkInfo) -> Boolean
    ): WorkInfo {
        var matched: WorkInfo? = null
        awaitPhase(25_000, diagnostics) {
            matched = work(manager).firstOrNull(predicate)
            matched != null
        }
        return checkNotNull(matched)
    }

    private suspend fun awaitPhase(timeout: Long, diagnostics: () -> String, predicate: () -> Boolean) {
        val reached = withTimeoutOrNull(timeout) {
            while (!predicate()) delay(100)
            true
        }
        check(reached == true) { "Timed out after ${timeout}ms: ${diagnostics()}" }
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
        private const val TAG = "FeedWorkerDeviceTest"
        private const val FIRST_CHANNEL = "UC0123456789abcdefghijkl"
        private const val SECOND_CHANNEL = "UC1123456789abcdefghijkl"

        private fun channelUrl(id: String) = "https://www.youtube.com/channel/$id"
    }
}
