/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.C
import androidx.media3.common.Player as EnginePlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.reactivex.rxjava3.core.Single
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.InfoCache
import org.schabi.newpipe.util.NavigationHelper

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Phase5PipDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private val holder = PlayerHolder.getInstance()

    @Test
    fun menuOpensSystemPipThenSystemControlsExpandAndCloseTheOwnedPlayback() {
        val emulator = Build.FINGERPRINT.startsWith("generic") ||
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
            Build.PRODUCT.startsWith("sdk_gphone")
        val disposablePackage = Regex("""org\.seventyfiveohmantenna\.pvcpipe\.verification\.[a-z][a-z0-9]{1,31}\.debug""")
        check(
            emulator && Build.VERSION.SDK_INT in setOf(34, 37) &&
                disposablePackage.matches(context.packageName) &&
                InstrumentationRegistry.getArguments().getString("disposablePipEmulator") == "true"
        ) {
            "Use an API 34 or API 37 emulator, -Ppvcpipe.debugVerificationId, and -e disposablePipEmulator true"
        }
        assertFalse("Start from an idle disposable app", main { holder.isPlayerOpen })
        val config = automation.serviceInfo
        config.flags = config.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = config

        val id = UUID.randomUUID().toString()
        val media = instrumentation.context.assets.open("phase5-pip.mp4").use { it.readBytes() }
        val fixture = VideoFixture(media)
        val syntheticUrl = "https://example.invalid/pip-fixture-$id/"
        val serviceId = ServiceList.Bitchute.serviceId
        val prefs = SettingsPreferences.get(context)
        val autoplay = context.getString(R.string.autoplay_key)
        val oldAutoplay = prefs.getString(autoplay, null)
        val fullscreen = context.getString(R.string.start_main_player_fullscreen_key)
        val oldFullscreen = if (prefs.contains(fullscreen)) prefs.getBoolean(fullscreen, false) else null
        val leaving = context.getString(R.string.minimize_on_exit_key)
        val oldLeaving = prefs.getString(leaving, null)
        val activities = AtomicReference<MainActivity>()
        try {
            val stream = StreamInfo(
                serviceId,
                syntheticUrl,
                syntheticUrl,
                StreamType.VIDEO_STREAM,
                id,
                "Phase 5 PiP synthetic video",
                0
            ).apply {
                duration = 90
                uploaderName = "Instrumentation"
                likeCount = -1
                dislikeCount = -1
                videoStreams = listOf(
                    VideoStream.Builder()
                        .setId(id)
                        .setContent(fixture.url, true)
                        .setMediaFormat(MediaFormat.MPEG_4)
                        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                        .setIsVideoOnly(false)
                        .setResolution("360p")
                        .build()
                )
            }
            val occurrence = object : PlayQueueItem(stream) {
                override fun getStream(): Single<StreamInfo> = Single.just(stream)
            }
            val queue = SinglePlayQueue(occurrence)
            prefs.edit().putString(autoplay, context.getString(R.string.autoplay_always_key))
                .putBoolean(fullscreen, false)
                .putString(leaving, context.getString(R.string.minimize_on_exit_background_key))
                .apply()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activities.set(activity)
                    InfoCache.getInstance().putInfo(serviceId, syntheticUrl, stream, InfoCache.Type.STREAM)
                    NavigationHelper.playOnMainPlayer(activity, queue)
                }
                await("real service owns a playing, visible video occurrence", {
                    main { playbackDetails(activities.get(), occurrence) }
                }) {
                    main {
                        val player = holder.player.orElse(null)
                        player != null && player.playQueue?.item?.occurrenceId == occurrence.occurrenceId &&
                            player.isCurrentSourceSynchronized &&
                            player.isPlaying && surfaceBounds(player) != null &&
                            player.exoPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
                    }
                }
                val player = main { holder.player.orElseThrow() }
                val engine = main { player.exoPlayer }
                // The authenticated start carries the queue through SerializedCache. Check
                // the durable identity there, then require the live instance in every window.
                val selected = main { checkNotNull(player.playQueue?.item) }
                main { engine.repeatMode = EnginePlayer.REPEAT_MODE_ONE }

                fun enterThroughPlayerControls() {
                    main {
                        player.UIs().get(MainPlayerUi::class.java).orElseThrow().showControls(0)
                    }
                    onView(withId(R.id.moreOptionsButton)).perform(click())
                    await("the PiP button is fully visible after expanding the controls") {
                        main {
                            val button = activities.get().findViewById<View>(R.id.pictureInPicture)
                            val bounds = Rect()
                            button != null && button.isShown && button.isEnabled &&
                                button.getGlobalVisibleRect(bounds) &&
                                bounds.width() >= button.width && bounds.height() >= button.height
                        }
                    }
                    onView(withId(R.id.pictureInPicture)).perform(click())
                    await("Android puts the activity in PiP") {
                        main { activities.get().isInPictureInPictureMode }
                    }
                    assertSame("PiP retains the service Player", player, main { holder.player.orElse(null) })
                    assertSame("PiP retains the engine", engine, main { player.exoPlayer })
                    assertSame("PiP retains the selected occurrence", selected, main { player.playQueue?.item })
                    assertVisibleAdvancingVideo(player, pinned = true)
                }

                enterThroughPlayerControls()
                tapPinnedVideo()
                performSystemAction("expand_button")
                await("Android expands the same activity and the video is ready") {
                    main {
                        val activity = activities.get()
                        !activity.isInPictureInPictureMode && activity.hasWindowFocus() &&
                            holder.player.orElse(null) === player && surfaceBounds(player) != null
                    }
                }
                assertSame(engine, main { player.exoPlayer })
                assertSame(selected, main { player.playQueue?.item })
                assertVisibleAdvancingVideo(player)

                main {
                    prefs.edit().putString(leaving, context.getString(R.string.minimize_on_exit_popup_key)).apply()
                    activities.get().updatePictureInPicture()
                }
                verifyPickerKeepsPipOff(activities.get(), id)
                onView(withId(R.id.playback_drag_handle)).perform(click())
                await("video is visible in the compact player") {
                    main {
                        player.isPlaying && player.isCurrentSourceSynchronized &&
                            surfaceBounds(player)?.let { it.width() < 300 } == true
                    }
                }
                assertTrue("Start Android Home", automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                await("Home opens PiP from the minimized player") {
                    main { activities.get().isInPictureInPictureMode }
                }
                assertSame(engine, main { player.exoPlayer })
                assertSame(selected, main { player.playQueue?.item })
                assertVisibleAdvancingVideo(player, pinned = true)
                tapPinnedVideo()
                performSystemAction(id = "dismiss", label = context.getString(R.string.pip_close))
                await("PiP close finishes the host and releases playback") {
                    main { activities.get().isDestroyed && !holder.isPlayerOpen }
                }
            }
        } finally {
            main { if (holder.isPlayerOpen) holder.stopService() }
            val restore = prefs.edit()
            if (oldAutoplay == null) restore.remove(autoplay) else restore.putString(autoplay, oldAutoplay)
            if (oldFullscreen == null) restore.remove(fullscreen) else restore.putBoolean(fullscreen, oldFullscreen)
            if (oldLeaving == null) restore.remove(leaving) else restore.putString(leaving, oldLeaving)
            restore.apply()
            InfoCache.getInstance().removeInfo(serviceId, syntheticUrl, InfoCache.Type.STREAM)
            fixture.close()
        }
    }

    private fun verifyPickerKeepsPipOff(activity: MainActivity, id: String) {
        val returned = AtomicBoolean()
        val launcher = main {
            activity.activityResultRegistry.register(id, ActivityResultContracts.StartActivityForResult()) {
                returned.set(true)
            }
        }
        try {
            main {
                launcher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"))
            }
            await("DocumentsUI opens without putting playback in PiP") {
                val picker = automation.windows.any { window ->
                    window.root?.packageName?.toString()?.contains("documentsui") == true
                }
                picker && main { !activity.isInPictureInPictureMode }
            }
            assertTrue("Cancel the document picker", automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            await("the picker result returns to the same activity") {
                returned.get() && main { activity.hasWindowFocus() && !activity.isInPictureInPictureMode }
            }
        } finally {
            main { launcher.unregister() }
        }
    }

    /** Bounded loopback progressive media. Production player and queue still own the source. */
    private class VideoFixture(bytes: ByteArray) : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}/phase5-pip.mp4"
        private val worker = Thread({
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 4000
                        val reader = socket.getInputStream().bufferedReader()
                        val request = reader.readLine().orEmpty()
                        var offset = 0
                        var end = bytes.lastIndex
                        var partial = false
                        while (true) {
                            val header = reader.readLine().orEmpty()
                            if (header.isEmpty()) break
                            if (header.startsWith("Range: bytes=", ignoreCase = true)) {
                                val range = header.substringAfter('=').split('-', limit = 2)
                                offset = range.first().toIntOrNull() ?: -1
                                end = minOf(range.getOrNull(1)?.toIntOrNull() ?: bytes.lastIndex, bytes.lastIndex)
                                partial = true
                            }
                        }
                        val found = request.startsWith("GET /phase5-pip.mp4 ")
                        val readable = found && offset in 0..end
                        val rangeHeader = if (partial && readable) "Content-Range: bytes $offset-$end/${bytes.size}\r\n" else ""
                        val status = when {
                            !found -> "404 Not Found"
                            !readable -> "416 Range Not Satisfiable"
                            partial -> "206 Partial Content"
                            else -> "200 OK"
                        }
                        val size = if (readable) end - offset + 1 else 0
                        val headers = "HTTP/1.1 $status\r\nContent-Type: video/mp4\r\n" +
                            "Accept-Ranges: bytes\r\n${rangeHeader}Content-Length: $size\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(headers.toByteArray())
                            if (readable) write(bytes, offset, size)
                            flush()
                        }
                    }
                } catch (_: IOException) {
                    // Seek and teardown may cancel an in-flight response.
                }
            }
        }, "phase5-pip-loopback").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            server.close()
            worker.join(5000)
        }
    }

    private fun playbackDetails(activity: MainActivity, expected: PlayQueueItem): String {
        val player = holder.player.orElse(null) ?: return " (service has no stream player)"
        val surface = player.UIs().get(MainPlayerUi::class.java).orElse(null)?.binding?.surfaceView
        val sheet = activity.findViewById<View>(R.id.fragment_player_holder)
        val engine = player.exoPlayer
        val video = engine?.currentTracks?.isTypeSelected(C.TRACK_TYPE_VIDEO)
        val error = engine?.playerError
        val cause = generateSequence(error?.cause) { it.cause }
            .take(3).joinToString("/") { it.javaClass.simpleName }
        return " (occurrence=${player.playQueue?.item?.occurrenceId == expected.occurrenceId}, " +
            "source=${player.isCurrentSourceSynchronized}, playing=${player.isPlaying}, " +
            "video=$video, error=${error?.errorCodeName}, cause=$cause, " +
            "sheetShown=${sheet?.isShown}, sheetHeight=${sheet?.height}, " +
            "attached=${surface?.isAttachedToWindow}, shown=${surface?.isShown}, " +
            "valid=${surface?.holder?.surface?.isValid}, bounds=${surfaceBounds(player)})"
    }

    private fun surfaceBounds(player: Player): Rect? {
        val surface = player.UIs().get(MainPlayerUi::class.java).orElse(null)?.binding?.surfaceView
            ?: return null
        val rect = Rect()
        val globalOffset = Point()
        if (!surface.isShown || !surface.holder.surface.isValid ||
            !surface.getGlobalVisibleRect(rect, globalOffset) || rect.isEmpty
        ) {
            return null
        }
        val screen = IntArray(2).also(surface::getLocationOnScreen)
        rect.offset(screen[0] - globalOffset.x, screen[1] - globalOffset.y)
        return rect
    }

    private fun assertVisibleAdvancingVideo(player: Player, pinned: Boolean = false) {
        val position = main { player.exoPlayer.currentPosition }
        await("video transport clock advances on the same engine") {
            main { player.exoPlayer.currentPosition > position + 200 }
        }
        await("a decoded, colored frame is visible on the display") {
            val bounds = if (pinned) pinnedBounds() else main { surfaceBounds(player) }
            if (bounds == null) return@await false
            val bitmap = automation.takeScreenshot() ?: return@await false
            try {
                if (bounds.left < 0 || bounds.top < 0 ||
                    bounds.right > bitmap.width || bounds.bottom > bitmap.height
                ) {
                    return@await false
                }
                var colored = 0
                for (column in 2..8) {
                    for (row in 2..8) {
                        val color = bitmap.getPixel(
                            bounds.left + bounds.width() * column / 10,
                            bounds.top + bounds.height() * row / 10
                        )
                        val channels = listOf((color shr 16) and 255, (color shr 8) and 255, color and 255)
                        if (channels.max() - channels.min() > 60) colored++
                    }
                }
                colored >= 8
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun pinnedBounds(): Rect? = automation.windows.firstOrNull { window ->
        window.isInPictureInPictureMode && window.root?.packageName?.toString() == context.packageName
    }?.let { window ->
        Rect().apply(window::getBoundsInScreen).takeUnless { it.isEmpty }
    }

    private fun tapPinnedVideo() {
        val bounds = checkNotNull(pinnedBounds())
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            if (action == MotionEvent.ACTION_UP) SystemClock.sleep(50)
            val event = MotionEvent.obtain(
                now,
                SystemClock.uptimeMillis(),
                action,
                bounds.exactCenterX(),
                bounds.exactCenterY(),
                0
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue("Inject PiP tap event", automation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
    }

    private fun performSystemAction(id: String? = null, label: String? = null) {
        await("find and click PiP system action ${id ?: label}") {
            automation.windows.any { window ->
                val root = window.root ?: return@any false
                clickMatchingNode(root, id, label)
            }
        }
    }

    private fun clickMatchingNode(node: AccessibilityNodeInfo, id: String?, label: String?): Boolean {
        val matchesId = id != null && node.viewIdResourceName?.substringAfterLast('/') == id
        val matchesLabel = label != null &&
            (node.contentDescription?.toString() == label || node.text?.toString() == label)
        if (node.isVisibleToUser && (matchesId || matchesLabel)) {
            var target: AccessibilityNodeInfo? = node
            while (target != null) {
                if (target.isClickable &&
                    target.performAction(AccessibilityNodeInfo.ACTION_CLICK, Bundle.EMPTY)
                ) {
                    return true
                }
                target = target.parent
            }
        }
        return (0 until node.childCount).any { index ->
            node.getChild(index)?.let { clickMatchingNode(it, id, label) } == true
        }
    }

    private fun await(description: String, details: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 45_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $description${details()}")
    }

    private fun <T> main(block: () -> T): T {
        val result = AtomicReference<Result<T>>()
        instrumentation.runOnMainSync { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }
}
