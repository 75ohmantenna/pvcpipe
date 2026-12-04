/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.media3.common.C
import androidx.media3.common.Player as EnginePlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.openActionBarOverflowOrOptionsMenu
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import io.reactivex.rxjava3.core.Single
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.endsWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.RouterActivity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.navigation.BrowseDestination
import org.schabi.newpipe.navigation.BrowseIntents
import org.schabi.newpipe.navigation.BrowseNavigationHost
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.notification.NotificationUtil
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.util.InfoCache
import org.schabi.newpipe.util.NavigationHelper

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Phase5PipDeviceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private val holder = PlayerHolder.getInstance()

    @Test
    fun predictiveBackPreviewsCancelsAndMinimizesTheOwnedPlayback() = withPlayingVideo { activity, player, engine, selection ->
        val sheet = main { activity.findViewById<View>(R.id.fragment_player_holder) }
        val overlay = main { activity.findViewById<View>(R.id.overlay_layout) }
        val behavior = main { BottomSheetBehavior.from(sheet) }
        val initialTranslation = main { sheet.translationY }
        val initialAlpha = main { overlay.alpha }
        val focus = main { activity.currentFocus }
        val y = main { activity.window.decorView.height * 0.55f }
        val end = main { activity.window.decorView.width * 0.40f }

        swipeBack(y, end, commit = false) {
            await("edge Back moves the expanded sheet during the gesture") {
                main {
                    sheet.translationY > initialTranslation && overlay.alpha > initialAlpha &&
                        behavior.state == BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        await("cancel restores the layout and focus") {
            main {
                sheet.translationY == initialTranslation && overlay.alpha == initialAlpha &&
                    activity.currentFocus === focus && behavior.state == BottomSheetBehavior.STATE_EXPANDED
            }
        }
        assertPlaybackOwner(player, engine, selection)

        swipeBack(y, end, commit = true) {
            await("the second gesture previews minimization") { main { sheet.translationY > initialTranslation } }
        }
        await("completed Back settles in the mini player") {
            main { behavior.state == BottomSheetBehavior.STATE_COLLAPSED && !activity.isFinishing }
        }
        assertEquals(initialTranslation, main { sheet.translationY })
        assertPlaybackOwner(player, engine, selection)
        assertVisibleAdvancingVideo(player)
    }

    private fun swipeBack(y: Float, end: Float, commit: Boolean, inspect: () -> Unit) {
        val start = 1f
        val downTime = SystemClock.uptimeMillis()
        fun inject(action: Int, x: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue("Inject edge Back motion", automation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        inject(MotionEvent.ACTION_DOWN, start)
        var position = start
        var shouldCommit = false
        try {
            for (step in 1..8) {
                SystemClock.sleep(35)
                position = start + (end - start) * step / 8
                inject(MotionEvent.ACTION_MOVE, position)
            }
            inspect()
            shouldCommit = commit
        } finally {
            inject(if (shouldCommit) MotionEvent.ACTION_UP else MotionEvent.ACTION_CANCEL, position)
        }
    }

    @Test
    fun explicitControlShowsDecodedVideoInTheSamePlayback() = withPlayingVideo { activity, player, engine, selection ->
        enterThroughPlayerControls(activity, player)
        assertPlaybackOwner(player, engine, selection)
        assertVisibleAdvancingVideo(player, pinned = true)
    }

    @Test
    fun rotatingWhilePinnedKeepsDecodedVideoAndPlaybackOwnership() {
        assumeTrue(
            "Rotation requires a disposable display configured to honor the user rotation lock",
            InstrumentationRegistry.getArguments().getString("rotatePipEmulator") == "true"
        )
        withPlayingVideo { activity, player, engine, selection ->
            val display = checkNotNull(context.getSystemService(DisplayManager::class.java))
                .getDisplay(Display.DEFAULT_DISPLAY)
            val originalRotation = display.rotation
            val rotated = (originalRotation + Surface.ROTATION_90) % 4
            requestPictureInPicture(activity, selection)
            assertVisibleAdvancingVideo(player, pinned = true)
            try {
                for (rotation in listOf(rotated, originalRotation)) {
                    assertTrue("Set display rotation to $rotation", automation.setRotation(rotation))
                    await("the display rotates to $rotation with PVCPipe pinned", {
                        " (rotation=${display.rotation}, " +
                            "playback=${main { playbackDetails(activity, selection) }})"
                    }) {
                        display.rotation == rotation &&
                            main { activity.isInPictureInPictureMode && surfaceBounds(player) != null }
                    }
                    assertPlaybackOwner(player, engine, selection)
                    // Accessibility can omit the pinned window during display relayout.
                    assertVisibleAdvancingVideo(player)
                }
                performPinnedWindowAction(AccessibilityNodeInfo.ACTION_EXPAND, "expand")
                awaitInlinePlaybackAfterRotation(player, selection)
                assertPlaybackOwner(player, engine, selection)
                assertVisibleAdvancingVideo(player)
            } finally {
                assertTrue("Release the test rotation lock", automation.setRotation(UiAutomation.ROTATION_UNFREEZE))
            }
        }
    }

    private fun awaitInlinePlaybackAfterRotation(player: Player, selection: PlayQueueItem) {
        fun resumedHost() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<MainActivity>().singleOrNull()
        await("the resumed host shows the inline video after rotation", {
            main {
                val host = resumedHost() ?: return@main " (no resumed MainActivity)"
                val sheet = host.findViewById<View>(R.id.fragment_player_holder)
                " (sheetState=${sheet?.let { BottomSheetBehavior.from(it).state }}, " +
                    "playback=${playbackDetails(host, selection)})"
            }
        }) {
            main {
                val host = resumedHost() ?: return@main false
                val ui = player.UIs().get(MainPlayerUi::class.java).orElse(null)
                    ?: return@main false
                val sheet = host.findViewById<View>(R.id.fragment_player_holder)
                host.hasWindowFocus() && !host.isInPictureInPictureMode &&
                    holder.player.orElse(null) === player && surfaceBounds(player) != null &&
                    ui.binding.surfaceView.windowToken == host.window.decorView.windowToken &&
                    sheet != null && BottomSheetBehavior.from(sheet).state == BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }

    @Test
    fun pipQueueActionsChangeBetweenOccurrencesOfTheSameUrl() = withPlayingVideo(duplicate = true) { activity, player, engine, first ->
        val second = main { checkNotNull(player.playQueue?.getItem(1)) }
        assertEquals(first.url, second.url)
        assertNotEquals(first.occurrenceId, second.occurrenceId)

        requestPictureInPicture(activity, first)
        clickPipAction(R.string.next_stream)
        await("Next synchronizes the second occurrence while pinned") {
            main {
                activity.isInPictureInPictureMode && player.playQueue?.item === second &&
                    player.isCurrentSourceSynchronized && engine.isPlaying
            }
        }
        assertPlaybackOwner(player, engine, second)
        assertVisibleAdvancingVideo(player, pinned = true)

        // Previous restarts the current occurrence once it has played for five seconds.
        // Pause through the system menu and seek to the start to exercise the queue branch.
        clickPipAction(R.string.pause)
        await("PiP pauses the second occurrence") { main { !engine.playWhenReady } }
        main { engine.seekTo(0) }
        await("the paused clock is at the start") { main { engine.currentPosition < 1000 } }
        clickPipAction(R.string.previous_stream)
        await("Previous synchronizes the first occurrence while pinned") {
            main {
                activity.isInPictureInPictureMode && player.playQueue?.item === first &&
                    player.isCurrentSourceSynchronized && !engine.playWhenReady
            }
        }
        assertPlaybackOwner(player, engine, first)
        clickPipAction(R.string.play)
        assertVisibleAdvancingVideo(player, pinned = true)
    }

    @Test
    fun feedShortcutFromPipReturnsToBrowsingWithTheSamePlayback() = withPlayingVideo { activity, player, engine, selection ->
        val fragments = activity.supportFragmentManager
        requestPictureInPicture(activity, selection)
        assertVisibleAdvancingVideo(player, pinned = true)
        assertFalse(main { BrowseNavigationHost.find(fragments)?.currentDestination is BrowseDestination.Feed })

        val launchIntent = main { activity.intent }
        try {
            context.startActivity(BrowseIntents.feedIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("the Feed route is visible after the same activity exits PiP", {
                main { playbackDetails(activity, selection) }
            }) {
                main {
                    !activity.isDestroyed && !activity.isInPictureInPictureMode && activity.hasWindowFocus() &&
                        BrowseNavigationHost.find(fragments)?.currentDestination is BrowseDestination.Feed
                }
            }
            assertPlaybackOwner(player, engine, selection)
            assertVisibleAdvancingVideo(player)
        } finally {
            // ActivityScenario tracks callbacks that match the original launcher intent.
            main { activity.intent = launchIntent }
        }
    }

    @Test
    fun awaitExternalProcessDeathWhilePipIsActive() {
        val token = InstrumentationRegistry.getArguments().getString("pipProcessDeathToken")
        assumeTrue("Process death requires the guarded host driver", token != null)
        withPlayingVideo { activity, player, engine, selection ->
            requestPictureInPicture(activity, selection)
            assertPlaybackOwner(player, engine, selection)
            assertVisibleAdvancingVideo(player, pinned = true)
            val preferences = context.getSharedPreferences("phase5_pip_recreation_fixture", Context.MODE_PRIVATE)
            assertTrue(
                "Persist the synthetic private data before killing the process",
                preferences.edit().putString("token", token).commit()
            )
            instrumentation.sendStatus(2, Bundle().apply { putInt("phase5PinnedPid", Process.myPid()) })
            await("the host kills this process while its window is pinned") { false }
        }
    }

    @Test
    fun inlineQualityAndMinimizeHaveSeparateTouchTargets() = withPlayingVideo(
        legacyRoute = true,
        allowPhysicalInlineControls = true
    ) { activity, player, engine, selection ->
        val ui = main { player.UIs().get(MainPlayerUi::class.java).orElseThrow() }
        val sheet = main { BottomSheetBehavior.from(activity.findViewById<View>(R.id.fragment_player_holder)) }
        val qualityView = ui.binding.qualityTextView
        val handleView = main { activity.findViewById<View>(R.id.playback_drag_handle) }
        val compactSlot = main { activity.findViewById<View>(R.id.overlay_video_slot) }
        await("the inline player is expanded") { main { sheet.state == BottomSheetBehavior.STATE_EXPANDED } }
        main {
            player.pause()
            ui.showControls(0)
        }
        // Showing an initially hidden row may request layout for the next frame.
        await("Quality and Minimize are both laid out", {
            main {
                " (sheet=${sheet.state}, controls=${ui.isControlsVisible}, " +
                    "quality=${qualityView.visibility}/${qualityView.width}x${qualityView.height}, " +
                    "minimize=${handleView.visibility}/${handleView.width}x${handleView.height})"
            }
        }) {
            main {
                val quality = Rect()
                val handle = Rect()
                if (!qualityView.isShown || !handleView.isShown ||
                    !qualityView.getGlobalVisibleRect(quality) || !handleView.getGlobalVisibleRect(handle)
                ) {
                    false
                } else {
                    assertFalse("The Minimize target covers an inline control", Rect.intersects(quality, handle))
                    true
                }
            }
        }
        onView(withId(R.id.qualityTextView)).perform(click())
        onView(withText(endsWith(" 360p"))).inRoot(isPlatformPopup()).check(matches(isDisplayed()))
        pressBack()
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, main { sheet.state })
        onView(withId(R.id.playback_drag_handle)).perform(click())
        await("Minimize moves playback into the compact video slot") {
            main {
                sheet.state == BottomSheetBehavior.STATE_COLLAPSED &&
                    ui.binding.root.parent === compactSlot && surfaceBounds(player) != null
            }
        }
        assertPlaybackOwner(player, engine, selection)
    }

    @Test
    fun pickerSuppressesPipAndHomeEntersFromTheMiniPlayer() = withPlayingVideo { activity, player, engine, selection ->
        main {
            SettingsPreferences.get(context).edit()
                .putString(
                    context.getString(R.string.minimize_on_exit_key),
                    context.getString(R.string.minimize_on_exit_popup_key)
                )
                .apply()
            activity.updatePictureInPicture()
        }
        verifyPickerKeepsPipOff(activity, UUID.randomUUID().toString())
        onView(withId(R.id.playback_drag_handle)).perform(click())
        await("video is visible in the compact player") {
            main {
                player.isPlaying && player.isCurrentSourceSynchronized &&
                    surfaceBounds(player)?.let { it.width() < 300 } == true
            }
        }
        assertTrue("Start Android Home", automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        await("Home opens PiP from the minimized player") {
            main { activity.isInPictureInPictureMode }
        }
        assertPlaybackOwner(player, engine, selection)
        assertVisibleAdvancingVideo(player, pinned = true)
    }

    @Test
    fun deniedPipKeepsExplicitPlaybackAndHomeContinuesAsAudio() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("deniedPipEmulator") == "true")
        withPlayingVideo { activity, player, engine, selection ->
            val operations = checkNotNull(context.getSystemService(AppOpsManager::class.java))
            assertEquals(
                AppOpsManager.MODE_IGNORED,
                operations.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, Process.myUid(), context.packageName)
            )
            main {
                SettingsPreferences.get(context).edit()
                    .putString(
                        context.getString(R.string.minimize_on_exit_key),
                        context.getString(R.string.minimize_on_exit_popup_key)
                    )
                    .apply()
                activity.updatePictureInPicture()
                activity.requestPlaybackPictureInPicture()
            }
            assertFalse(main { activity.isInPictureInPictureMode })
            assertPlaybackOwner(player, engine, selection)
            assertVisibleAdvancingVideo(player)

            assertTrue("Start Android Home", automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            await("denied PiP leaves the same engine playing audio in the background") {
                main {
                    !activity.hasWindowFocus() && !activity.isInPictureInPictureMode && engine.isPlaying &&
                        engine.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) &&
                        !engine.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
                }
            }
            assertPlaybackOwner(player, engine, selection)
            val position = main { engine.currentPosition }
            await("the audio clock advances after Home") { main { engine.currentPosition > position + 200 } }
        }
    }

    @Test
    fun systemExpandReturnsToTheOwnedPlayback() = withPlayingVideo { activity, player, engine, selection ->
        requestPictureInPicture(activity, selection)
        expandPictureInPicture(activity, player)
        assertPlaybackOwner(player, engine, selection)
        assertVisibleAdvancingVideo(player)
    }

    @Test
    fun canReenterPictureInPictureAfterExpansion() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("PiP re-entry has a separate device replay", arguments.getString("replayPipReentry") == "true")
        withPlayingVideo { activity, player, engine, selection ->
            assertVisibleAdvancingVideo(player)
            requestPictureInPicture(activity, selection)
            val useMenu = arguments.getString("expandPipFromMenu") == "true"
            repeat(2) {
                if (useMenu) {
                    clickPipMenuItem("Expand") { node ->
                        node.findAccessibilityNodeInfosByViewId("com.android.systemui:id/expand_button")
                    }
                    awaitExpandedPlayback(activity, player)
                } else {
                    expandPictureInPicture(activity, player)
                }
                assertVisibleAdvancingVideo(player)
                requestPictureInPicture(activity, selection, "reopens PiP after expansion")
                assertPlaybackOwner(player, engine, selection)
                assertVisibleAdvancingVideo(player, pinned = true)
            }
        }
    }

    private fun expandPictureInPicture(activity: MainActivity, player: Player) {
        performPinnedWindowAction(AccessibilityNodeInfo.ACTION_EXPAND, "expand")
        awaitExpandedPlayback(activity, player)
    }

    private fun awaitExpandedPlayback(activity: MainActivity, player: Player) {
        await("Android expands the same activity and the video is ready", {
            main {
                " (destroyed=${activity.isDestroyed}, focused=${activity.hasWindowFocus()}, " +
                    "pinned=${activity.isInPictureInPictureMode}, samePlayer=${holder.player.orElse(null) === player}, " +
                    "surface=${surfaceBounds(player)})"
            }
        }) {
            main {
                !activity.isInPictureInPictureMode && activity.hasWindowFocus() &&
                    holder.player.orElse(null) === player && surfaceBounds(player) != null
            }
        }
    }

    @Test
    fun systemCloseReleasesTheOwnedPlayback() = withPlayingVideo { activity, player, engine, selection ->
        requestPictureInPicture(activity, selection)
        assertPlaybackOwner(player, engine, selection)
        performPinnedWindowAction(AccessibilityNodeInfo.ACTION_DISMISS, "dismiss")
        await("PiP close finishes the host and releases playback", {
            main {
                " (destroyed=${activity.isDestroyed}, finishing=${activity.isFinishing}, " +
                    "pinned=${activity.isInPictureInPictureMode}, playerOpen=${holder.isPlayerOpen})"
            }
        }) {
            main { activity.isDestroyed && !holder.isPlayerOpen }
        }
    }

    @Test
    fun systemPipAudioActionKeepsTheOwnedPlayback() = withPlayingVideo { activity, player, engine, selection ->
        assertVisibleAdvancingVideo(player)
        requestPictureInPicture(activity, selection)
        assertVisibleAdvancingVideo(player, pinned = true)
        clickPipAction(R.string.pip_audio)
        await("PiP audio finishes the host while playback continues") {
            main {
                activity.isDestroyed && !player.videoPlayerSelected() && engine.isPlaying &&
                    engine.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) &&
                    !engine.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
            }
        }
        assertPlaybackOwner(player, engine, selection)
        val position = main { engine.currentPosition }
        await("the audio clock advances after dismissing PiP") { main { engine.currentPosition > position + 200 } }
    }

    private fun clickPipAction(@StringRes labelId: Int) {
        val label = context.getString(labelId)
        clickPipMenuItem(label) { root ->
            root.findAccessibilityNodeInfosByText(label).filter { node ->
                node.contentDescription?.toString() == label || node.text?.toString() == label
            }
        }
    }

    private fun clickPipMenuItem(label: String, matches: (AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>) {
        var nextOpen = 0L
        await("Android exposes the PiP action $label") {
            val clicked = automation.windows.any { window ->
                window.root?.let(matches)?.any { node ->
                    node.isVisibleToUser && node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } == true
            }
            val now = SystemClock.elapsedRealtime()
            if (!clicked && now >= nextOpen &&
                pinnedWindow()?.root?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            ) {
                nextOpen = now + 1500
            }
            clicked
        }
    }

    private fun requestPictureInPicture(
        activity: MainActivity,
        selection: PlayQueueItem,
        outcome: String = "puts the activity in PiP"
    ) {
        val before = main {
            playbackDetails(activity, selection).also { activity.requestPlaybackPictureInPicture() }
        }
        await("Android $outcome", { " (before=$before, after=${main { playbackDetails(activity, selection) }})" }) {
            main { activity.isInPictureInPictureMode }
        }
    }

    private fun enterThroughPlayerControls(activity: MainActivity, player: Player) {
        val needsExpansion = main {
            val playerUi = player.UIs().get(MainPlayerUi::class.java).orElseThrow()
            playerUi.showControls(0)
            playerUi.binding.secondaryControls.visibility != View.VISIBLE
        }
        if (needsExpansion) {
            onView(withId(R.id.moreOptionsButton)).perform(click())
        }
        await("the PiP button is ready after expanding the controls") {
            main {
                val button = activity.findViewById<View>(R.id.pictureInPicture)
                button?.isEnabled == true && isDisplayingAtLeast(90).matches(button)
            }
        }
        onView(withId(R.id.pictureInPicture)).perform(click())
        await("Android puts the activity in PiP") { main { activity.isInPictureInPictureMode } }
    }

    private fun assertPlaybackOwner(player: Player, engine: EnginePlayer, selection: PlayQueueItem) {
        assertSame("The service Player is unchanged", player, main { holder.player.orElse(null) })
        assertSame("The engine is unchanged", engine, main { player.exoPlayer })
        assertSame("The playing occurrence is unchanged", selection, main { player.playQueue?.item })
    }

    @Test
    fun savedPopupShareActionReplacesTheQueueInTheMiniPlayer() = withPlayingVideo(duplicate = true, legacyRoute = true) { activity, player, _, selection ->
        val prefs = SettingsPreferences.get(context)
        val key = context.getString(R.string.preferred_open_action_key)
        val saved = prefs.getString(key, null)
        val lastChoice = context.getString(R.string.preferred_open_action_last_selected_key)
        val savedLastChoice = prefs.getString(lastChoice, null)
        try {
            assertTrue(prefs.edit().putString(key, context.getString(R.string.popup_player_key)).commit())
            val originalSelector = main {
                player.trackSelector.apply {
                    setParameters(buildUponParameters().setPreferredAudioLanguage("en"))
                }
            }
            main {
                activity.startActivity(
                    Intent(Intent.ACTION_SEND)
                        .setClass(activity, RouterActivity::class.java)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, selection.url)
                )
            }
            await("the saved share action replaces the queue with the routed stream", { routePlaybackDetails(player) }) {
                main {
                    val queue = player.playQueue
                    queue?.size() == 1 && queue.item?.url == selection.url &&
                        queue.item?.occurrenceId != selection.occurrenceId && player.isCurrentSourceSynchronized
                }
            }
            assertPlayingInMiniPlayer(player)
            val replacementSelector = main { player.trackSelector }
            assertNotSame("A replacement engine owns its own track selector", originalSelector, replacementSelector)
            assertEquals(listOf("en"), main { replacementSelector.parameters.preferredAudioLanguages })
        } finally {
            val restore = prefs.edit()
            if (saved == null) restore.remove(key) else restore.putString(key, saved)
            if (savedLastChoice == null) restore.remove(lastChoice) else restore.putString(lastChoice, savedLastChoice)
            restore.commit()
        }
    }

    @Test
    fun holdingTheStreamMiniPlayerActionAppendsWithoutRestarting() = withPlayingVideo(legacyRoute = true) { _, player, engine, selection ->
        val label = context.getString(R.string.open_in_popup_mode)
        val position = main { engine.currentPosition }
        if (compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription(context.getString(R.string.stream_detail_show_actions)).performClick()
        }
        compose.onNodeWithContentDescription(label).performSemanticsAction(SemanticsActions.OnLongClick)
        await("the mini-player action appends the same URL as a new occurrence") {
            main {
                val queue = player.playQueue
                val appended = queue?.getItem(1)
                queue?.size() == 2 && appended != null && appended.url == selection.url && appended.occurrenceId != selection.occurrenceId
            }
        }
        assertPlayingInMiniPlayer(player)
        assertPlaybackOwner(player, engine, selection)
        assertTrue("The ongoing clock did not restart", main { engine.currentPosition >= position })
    }

    @Test
    fun localPlaylistMiniPlayerMenuAppendsAndReplacesPlayback() = withPlayingVideo(legacyRoute = true) { activity, player, engine, selection ->
        main {
            // Keep this synthetic video replay independent of the emulator's audio decoder.
            player.trackSelector.apply {
                setParameters(buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true))
            }
        }
        val manager = LocalPlaylistManager(NewPipeDatabase.getInstance(context))
        val name = "Phase 5 route replay ${selection.occurrenceId}"
        checkNotNull(manager.createPlaylist(name, listOf(StreamEntity(selection))).blockingGet())
        val playlist = manager.playlists.blockingFirst().single { it.orderingName == name }
        try {
            pressBack()
            assertPlayingInMiniPlayer(player)
            main { NavigationHelper.openLocalPlaylistFragment(activity.supportFragmentManager, playlist.uid, name) }
            val options = compose.onAllNodesWithContentDescription(context.getString(R.string.more_options))
            compose.waitUntil(15000) { options.fetchSemanticsNodes().size >= 2 }
            val position = main { engine.currentPosition }
            options[0].performClick()
            compose.onNodeWithText(context.getString(R.string.library_enqueue_popup)).performClick()
            compose.waitForIdle()
            await("the playlist enqueue action appends a new occurrence", { routePlaybackDetails(player) }) {
                main {
                    val queue = player.playQueue
                    val appended = queue?.getItem(1)
                    queue?.size() == 2 && appended != null && appended.url == selection.url && appended.occurrenceId != selection.occurrenceId
                }
            }
            assertPlayingInMiniPlayer(player)
            assertPlaybackOwner(player, engine, selection)
            assertTrue("The ongoing clock did not restart", main { engine.currentPosition >= position })

            options[0].performClick()
            compose.onNodeWithText(context.getString(R.string.popup_player)).performClick()
            compose.waitForIdle()
            await("the playlist mini-player start replaces the current queue", { routePlaybackDetails(player) }) {
                main {
                    val queue = player.playQueue
                    queue?.size() == 1 && queue.item?.url == selection.url &&
                        queue.item?.occurrenceId != selection.occurrenceId && player.isCurrentSourceSynchronized
                }
            }
            main { if (!player.isPlaying) player.play() }
            assertPlayingInMiniPlayer(player)
        } finally {
            manager.updatePlaylists(emptyList(), listOf(playlist.uid)).blockingAwait()
        }
    }

    @Test
    fun notificationQueueSwitchReturnsTheSamePlaybackToTheMiniPlayer() = withPlayingVideo(legacyRoute = true) { _, player, engine, selection ->
        await("playback starts far enough in to detect a clock reset") { main { engine.currentPosition >= 2000 } }
        val position = main {
            val checkpoint = engine.currentPosition
            player.continuePlaybackAsAudio()
            assertEquals(PlayerType.AUDIO, player.playerType)
            NotificationUtil(player.service).contentIntent(player).send()
            checkpoint
        }
        openActionBarOverflowOrOptionsMenu(context)
        onView(withText(R.string.switch_to_popup)).perform(click())
        assertPlayingInMiniPlayer(player)
        assertPlaybackOwner(player, engine, selection)
        assertTrue("The queue switch restored the playback position", main { engine.currentPosition >= position })
    }

    private fun assertPlayingInMiniPlayer(player: Player) {
        await("the in-app mini player is visible and renders video", { routePlaybackDetails(player) }) {
            main {
                val activity = resumedMainActivity()
                val sheet = activity?.findViewById<View>(R.id.fragment_player_holder)
                activity?.hasWindowFocus() == true && sheet != null &&
                    BottomSheetBehavior.from(sheet).state == BottomSheetBehavior.STATE_COLLAPSED &&
                    player.playerType == PlayerType.MAIN && player.isPlaying &&
                    player.exoPlayer.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
            }
        }
        assertVisibleAdvancingVideo(player)
    }

    private fun resumedMainActivity() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<MainActivity>().singleOrNull()

    private fun routePlaybackDetails(player: Player): String = main {
        val activity = resumedMainActivity()
        val sheet = activity?.findViewById<View>(R.id.fragment_player_holder)
        val state = sheet?.let { BottomSheetBehavior.from(it).state }
        " (focused=${activity?.hasWindowFocus()}, sheet=$state, type=${player.playerType}, " +
            "queue=${player.playQueue?.size()}, synchronized=${player.isCurrentSourceSynchronized}, " +
            "playing=${player.isPlaying})"
    }

    private fun withPlayingVideo(
        duplicate: Boolean = false,
        legacyRoute: Boolean = false,
        allowPhysicalInlineControls: Boolean = false,
        observe: (MainActivity, Player, EnginePlayer, PlayQueueItem) -> Unit
    ) {
        val emulator = Build.FINGERPRINT.startsWith("generic") ||
            Build.HARDWARE in setOf("ranchu", "goldfish") ||
            Build.PRODUCT.startsWith("sdk_gphone")
        val disposablePackage = Regex("""org\.seventyfiveohmantenna\.pvcpipe\.verification\.[a-z][a-z0-9]{1,31}\.debug""")
        val arguments = InstrumentationRegistry.getArguments()
        val physicalRequested = arguments.getString("disposablePhysicalInlineControls") == "true"
        val physicalInline = physicalRequested && allowPhysicalInlineControls && !emulator &&
            Build.VERSION.SDK_INT == 37 && Build.DEVICE == "bluejay" &&
            arguments.getString("expectedPackage") == context.packageName
        val disposableEmulator = !physicalRequested && emulator && Build.VERSION.SDK_INT in setOf(34, 37) &&
            arguments.getString("disposablePipEmulator") == "true"
        check(disposablePackage.matches(context.packageName) && (disposableEmulator || physicalInline)) {
            "Use a disposable PiP emulator, or explicitly select the inline-only Pixel 6a test with its exact package"
        }
        assertFalse("Start from an idle disposable app", main { holder.isPlayerOpen })
        val config = automation.serviceInfo
        config.flags = config.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        automation.serviceInfo = config

        val id = UUID.randomUUID().toString()
        // Keep the AV1 decoder check on the API 37 emulator; the Pixel fixture has no audio track.
        val format = if (!physicalInline && Build.VERSION.SDK_INT == 37) MediaFormat.WEBM else MediaFormat.MPEG_4
        val asset = if (physicalInline) "phase5-pip-inline-silent.mp4" else "phase5-pip.${format.suffix}"
        val media = instrumentation.context.assets.open(asset).use { it.readBytes() }
        val fixture = VideoFixture(media, format)
        val syntheticUrl = if (legacyRoute) {
            ServiceList.Bitchute.streamLHFactory.getUrl(id)
        } else {
            "https://example.invalid/pip-fixture-$id/"
        }
        val serviceId = ServiceList.Bitchute.serviceId
        val prefs = SettingsPreferences.get(context)
        val autoplay = context.getString(R.string.autoplay_key)
        val oldAutoplay = prefs.getString(autoplay, null)
        val fullscreen = context.getString(R.string.start_main_player_fullscreen_key)
        val oldFullscreen = if (prefs.contains(fullscreen)) prefs.getBoolean(fullscreen, false) else null
        val leaving = context.getString(R.string.minimize_on_exit_key)
        val oldLeaving = prefs.getString(leaving, null)
        val savedTabs = context.getString(R.string.saved_tabs_key)
        val oldTabs = prefs.getString(savedTabs, null)
        val comments = context.getString(R.string.show_comments_key)
        val oldComments = if (prefs.contains(comments)) prefs.getBoolean(comments, true) else null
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
                        .setMediaFormat(format)
                        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                        .setIsVideoOnly(false)
                        .setResolution("360p")
                        .build()
                )
            }
            fun newOccurrence() = object : PlayQueueItem(stream) {
                override fun getStream(): Single<StreamInfo> = Single.just(stream)
            }
            val occurrence = newOccurrence()
            val queue = SinglePlayQueue(occurrence)
            if (duplicate) queue.append(listOf(newOccurrence()))
            prefs.edit().putString(autoplay, context.getString(R.string.autoplay_never_key))
                .putBoolean(fullscreen, false)
                .putString(leaving, context.getString(R.string.minimize_on_exit_background_key))
                .apply()
            if (legacyRoute) {
                // Offline kiosk and comments failures clear the stream cache during playback.
                TabsManager.getManager(context).saveTabs(listOf(Tab.BlankTab()))
                prefs.edit().putBoolean(comments, false).apply()
            }
            withMainActivity(legacyRoute) { activity ->
                main {
                    activities.set(activity)
                    InfoCache.getInstance().putInfo(serviceId, syntheticUrl, stream, InfoCache.Type.STREAM)
                    NavigationHelper.playOnMainPlayer(activity, queue)
                }
                await("the detail screen is ready for explicit playback", {
                    main {
                        val activity = activities.get()
                        " (destroyed=${activity.isDestroyed}, focused=${activity.hasWindowFocus()}, " +
                            "detailButtonShown=${activity.findViewById<View>(R.id.detail_thumbnail_play_button)?.isShown})"
                    }
                }) {
                    main {
                        val activity = activities.get()
                        activity.hasWindowFocus() &&
                            activity.findViewById<View>(R.id.detail_thumbnail_play_button)?.isShown == true
                    }
                }
                onView(withId(R.id.detail_thumbnail_root_layout)).perform(click())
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
                if (legacyRoute) InfoCache.getInstance().putInfo(serviceId, syntheticUrl, stream, InfoCache.Type.STREAM)

                observe(activities.get(), player, engine, selected)
            }
        } finally {
            main { if (holder.isPlayerOpen) holder.stopService() }
            val restore = prefs.edit()
            if (oldAutoplay == null) restore.remove(autoplay) else restore.putString(autoplay, oldAutoplay)
            if (oldFullscreen == null) restore.remove(fullscreen) else restore.putBoolean(fullscreen, oldFullscreen)
            if (oldLeaving == null) restore.remove(leaving) else restore.putString(leaving, oldLeaving)
            if (legacyRoute) {
                if (oldTabs == null) restore.remove(savedTabs) else restore.putString(savedTabs, oldTabs)
                if (oldComments == null) restore.remove(comments) else restore.putBoolean(comments, oldComments)
            }
            restore.apply()
            InfoCache.getInstance().removeInfo(serviceId, syntheticUrl, InfoCache.Type.STREAM)
            fixture.close()
        }
    }

    private fun withMainActivity(legacyRoute: Boolean, observe: (MainActivity) -> Unit) {
        if (!legacyRoute) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val activity = AtomicReference<MainActivity>()
                scenario.onActivity(activity::set)
                observe(activity.get())
            }
            return
        }
        // The notification and share routes can bring the single-task activity to the front by
        // replacing its intent, which causes ActivityScenario to lose its original launch match.
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        try {
            await("the route fixture's activity is ready for navigation") {
                main { resumedMainActivity() === activity && !activity.supportFragmentManager.isStateSaved }
            }
            observe(activity)
        } finally {
            main { if (!activity.isDestroyed) activity.finish() }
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
    private class VideoFixture(bytes: ByteArray, format: MediaFormat) : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val path = "/phase5-pip.${format.suffix}"
        val url = "http://127.0.0.1:${server.localPort}$path"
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
                        val found = request.startsWith("GET $path ")
                        val readable = found && offset in 0..end
                        val rangeHeader = if (partial && readable) "Content-Range: bytes $offset-$end/${bytes.size}\r\n" else ""
                        val status = when {
                            !found -> "404 Not Found"
                            !readable -> "416 Range Not Satisfiable"
                            partial -> "206 Partial Content"
                            else -> "200 OK"
                        }
                        val size = if (readable) end - offset + 1 else 0
                        val headers = "HTTP/1.1 $status\r\nContent-Type: ${format.mimeType}\r\n" +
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
            "valid=${surface?.holder?.surface?.isValid}, bounds=${surfaceBounds(player)}, " +
            "sameWindow=${surface?.windowToken == activity.window.decorView.windowToken}, " +
            "focused=${activity.hasWindowFocus()}, pinned=${activity.isInPictureInPictureMode})"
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

    private fun pinnedWindow() = automation.windows.firstOrNull { window ->
        window.isInPictureInPictureMode && window.root?.packageName?.toString() == context.packageName
    }

    private fun pinnedBounds(): Rect? = pinnedWindow()?.let { window ->
        Rect().apply(window::getBoundsInScreen).takeUnless { it.isEmpty }
    }

    private fun performPinnedWindowAction(action: Int, name: String) {
        await("Android exposes the pinned window $name action") {
            pinnedWindow()?.root?.performAction(action) == true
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
