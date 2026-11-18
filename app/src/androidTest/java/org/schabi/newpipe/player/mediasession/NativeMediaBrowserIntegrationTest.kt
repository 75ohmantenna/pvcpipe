package org.schabi.newpipe.player.mediasession

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.browse.MediaBrowser
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.ResultReceiver
import android.os.SystemClock
import android.service.media.MediaBrowserService.BrowserRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.notification.NotificationUtil

@RunWith(AndroidJUnit4::class)
class NativeMediaBrowserIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val serviceComponent = ComponentName(context, PlayerService::class.java)

    @Before
    fun requireDisposableEnvironment() {
        val arguments = InstrumentationRegistry.getArguments()
        check(arguments.getString("media3DisposableEnvironment") == "true") {
            "Run this service-lifecycle suite only on a disposable installation"
        }
        arguments.getString("expectedPackage")?.let { assertEquals(it, context.packageName) }
    }

    @Test
    fun nativeBrowserAloneBindsIdleSessionAndLoadsRootChildren() {
        awaitServiceUnbound()
        val connected = LinkedBlockingQueue<Boolean>()
        val children = LinkedBlockingQueue<List<MediaBrowser.MediaItem>>()
        val serviceBinding = LinkedBlockingQueue<PlayerService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                serviceBinding.add((binder as PlayerService.LocalBinder).service)
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val browser = connect(connected)
        try {
            assertEquals("The in-app native browser connects", true, connected.poll(20, TimeUnit.SECONDS))
            assertIdleService()
            instrumentation.runOnMainSync {
                assertEquals("//${BuildConfig.APPLICATION_ID}", browser.root)
                assertTrue(browser.extras!!.getBoolean("android.media.browse.SEARCH_SUPPORTED"))
                assertNotNull(browser.sessionToken)
                browser.subscribe(browser.root, object : MediaBrowser.SubscriptionCallback() {
                    override fun onChildrenLoaded(parentId: String, items: MutableList<MediaBrowser.MediaItem>) {
                        children.add(items)
                    }

                    override fun onError(parentId: String) {
                        children.add(emptyList())
                    }
                })
            }
            val rootChildren = checkNotNull(children.poll(20, TimeUnit.SECONDS)) { "No root children callback" }
            assertEquals(2, rootChildren.size)
            assertTrue(rootChildren.all { it.isBrowsable && !it.isPlayable })
            assertIdleService()

            // Inspect the application player only after exercising the native-only bind.
            assertTrue(context.bindService(Intent().setComponent(serviceComponent)
                .setAction(PlayerService.BIND_PLAYER_HOLDER_ACTION), connection, 0))
            try {
                val service = checkNotNull(serviceBinding.poll(20, TimeUnit.SECONDS))
                instrumentation.runOnMainSync { assertNull(service.player) }
            } finally {
                context.unbindService(connection)
            }
            assertIdleService()
        } finally {
            instrumentation.runOnMainSync { browser.disconnect() }
        }
        awaitServiceUnbound()
    }

    @Test
    fun nativeBrowserCannotRequestARecentPlaybackRoot() {
        val connected = LinkedBlockingQueue<Boolean>()
        val browser = connect(connected, Bundle().apply { putBoolean(BrowserRoot.EXTRA_RECENT, true) })
        try {
            assertEquals("Recent root is rejected", false, connected.poll(20, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync { browser.disconnect() }
        }
    }

    @Test
    fun nativeBrowserRejectsADistinctUntrustedUid() {
        val completed = CountDownLatch(1)
        var receivedStatus = -1
        var receivedUid = -1
        val result = object : ResultReceiver(null) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle) {
                receivedStatus = resultCode
                receivedUid = resultData.getInt(NativeBrowserCallerActivity.CALLER_UID, -1)
                completed.countDown()
            }
        }
        context.startActivity(Intent()
            .setComponent(ComponentName(instrumentation.context.packageName, NativeBrowserCallerActivity::class.java.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(NativeBrowserCallerActivity.SERVICE, serviceComponent)
            .putExtra(NativeBrowserCallerActivity.RESULT, result))
        assertTrue("The cross-UID native browser did not report a result", completed.await(20, TimeUnit.SECONDS))
        assertTrue("The caller reported its UID", receivedUid >= 0)
        assertNotEquals(Process.myUid(), receivedUid)
        assertEquals("The native service bound successfully and then denied access",
            NativeBrowserCallerActivity.REJECTED, receivedStatus)
    }

    private fun connect(connected: LinkedBlockingQueue<Boolean>, rootHints: Bundle? = null): MediaBrowser {
        lateinit var browser: MediaBrowser
        instrumentation.runOnMainSync {
            browser = MediaBrowser(context, serviceComponent, object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    connected.add(true)
                }

                override fun onConnectionFailed() {
                    connected.add(false)
                }
            }, rootHints)
            browser.connect()
        }
        return browser
    }

    @Suppress("DEPRECATION")
    private fun runningService(): ActivityManager.RunningServiceInfo? =
        context.getSystemService(ActivityManager::class.java).getRunningServices(100)
            .singleOrNull { it.service == serviceComponent }

    private fun assertIdleService() {
        val running = checkNotNull(runningService())
        assertFalse("Browser binding must not start the service", running.started)
        assertFalse("Browser binding must not bring the service to the foreground", running.foreground)
        assertTrue(context.getSystemService(NotificationManager::class.java).activeNotifications
            .none { it.id == NotificationUtil.NOTIFICATION_ID })
    }

    private fun awaitServiceUnbound() {
        val deadline = SystemClock.elapsedRealtime() + TimeUnit.SECONDS.toMillis(5)
        while (runningService() != null && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50)
        }
        assertNull("Player service outlived its browser binding", runningService())
    }
}
