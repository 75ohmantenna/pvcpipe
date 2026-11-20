/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import android.app.Activity
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.util.UUID
import kotlin.math.roundToInt
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.ui.MainPlayerUi

private const val REENTRY_WINDOW_MS = 2_000L
private const val REENTRY_INTERVAL_MS = 100L
private const val TAG = "PlayerPictureInPicture"

/**
 * Owns the PiP window and its Android actions. The activity and detail view retain
 * their browse state, and the service continues to own the player and queue.
 */
@OptIn(markerClass = [UnstableApi::class])
class PlayerPictureInPicture(private val activity: Activity) {
    private var player: Player? = null
    private var occurrence: PlayQueueItem? = null
    private var token: String? = null
    private val pendingActions = mutableMapOf<Command, PendingIntent>()
    private var lastAspectRatio: Double? = null
    private var lastVideoBounds: Rect? = null
    private var slot: FrameLayout? = null
    private var windowUi: MainPlayerUi? = null
    private var inlineHost: ViewGroup? = null
    private var inWindow = false
    private var changingWindow = false
    private var browseRoot: View? = null
    private var inlineAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    private var autoEntryArmed = false
    private var hostStopped = false
    private var windowPlayback: WindowPlayback? = null
    private var expandedOccurrence: UUID? = null
    private var pendingEntry: Runnable? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val reconcileDismissal = Runnable {
        // A dismissed window can stop the host before Android clears the PiP mode flag.
        if (hostStopped && !activity.isChangingConfigurations) {
            finishDismissedWindow(finishHost = true)
        }
    }
    private val actionFilter = activity.packageName + ".PLAYBACK_PIP"
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == actionFilter && activity.isInPictureInPictureMode) {
                onAction(intent)
            }
        }
    }

    init {
        ContextCompat.registerReceiver(activity, receiver, IntentFilter(actionFilter).apply { addDataScheme("pvcpipe-pip") }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun enter(player: Player, ui: MainPlayerUi): Boolean {
        cancelPendingEntry()
        val selection = ownedOccurrence(player)
        val bounds = entryBounds(player, ui)
        if (selection == null || bounds == null) {
            if (BuildConfig.DEBUG) Log.d(TAG, "Explicit PiP entry requires an owned and visible video")
            return false
        }
        if (enterWindow(player, selection, bounds)) return true

        val expanded = selection.occurrenceId == expandedOccurrence
        val focused = activity.hasWindowFocus()
        if (BuildConfig.DEBUG) Log.d(TAG, "Android declined explicit PiP entry (expanded=$expanded, focused=$focused)")
        if (!expanded || !focused) return false

        // Android can still be finishing Expand after the inline video is visible again.
        val deadline = SystemClock.uptimeMillis() + REENTRY_WINDOW_MS
        if (BuildConfig.DEBUG) Log.d(TAG, "Retrying explicit PiP entry after system expansion")
        val retry = object : Runnable {
            override fun run() {
                pendingEntry = null
                val active = PlayerHolder.getInstance().player.orElse(null)
                if (!activity.hasWindowFocus() || activity.isFinishing || active !== player ||
                    ownedOccurrence(player) !== selection ||
                    player.UIs().get(MainPlayerUi::class.java).orElse(null) !== ui
                ) {
                    return
                }
                val currentBounds = entryBounds(player, ui) ?: return
                if (SystemClock.uptimeMillis() >= deadline) {
                    Toast.makeText(activity, R.string.pip_unavailable, Toast.LENGTH_SHORT).show()
                    return
                }
                if (enterWindow(player, selection, currentBounds)) return
                pendingEntry = this
                mainHandler.postDelayed(this, REENTRY_INTERVAL_MS)
            }
        }
        pendingEntry = retry
        mainHandler.postDelayed(retry, REENTRY_INTERVAL_MS)
        return true
    }

    private fun entryBounds(player: Player, ui: MainPlayerUi): Rect? {
        if (activity.isInPictureInPictureMode || !isSupported() || !isPermitted()) return null
        val engine = player.exoPlayer ?: return null
        return if (engine.isPlaying && engine.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
            visibleVideoBounds(ui)
        } else {
            null
        }
    }

    private fun enterWindow(player: Player, selection: PlayQueueItem, bounds: Rect): Boolean {
        bind(player, selection)
        changingWindow = true
        val accepted = try {
            activity.enterPictureInPictureMode(parameters(player, bounds))
        } catch (failure: IllegalStateException) {
            if (BuildConfig.DEBUG) Log.d(TAG, "Android rejected the PiP lifecycle state: ${failure.message}")
            false
        }
        if (!accepted) {
            clearBinding()
            changingWindow = false
        }
        return accepted
    }

    private fun cancelPendingEntry() {
        pendingEntry?.let(mainHandler::removeCallbacks)
        pendingEntry = null
    }

    fun isManagingWindow(): Boolean = inWindow || changingWindow || activity.isInPictureInPictureMode

    fun onHostStarted() {
        hostStopped = false
    }

    fun onHostResumed() {
        if (!activity.isInPictureInPictureMode) {
            changingWindow = false
            windowPlayback?.let { expandedOccurrence = it.occurrence.occurrenceId }
            windowPlayback = null
        }
    }

    fun onHostPaused() {
        cancelPendingEntry()
    }

    fun onHostStopped() {
        hostStopped = true
        scheduleDismissalCheck()
    }

    private fun scheduleDismissalCheck() {
        if (windowPlayback != null && hostStopped) {
            mainHandler.removeCallbacks(reconcileDismissal)
            mainHandler.post(reconcileDismissal)
        }
    }

    fun onTransitionStarted() {
        changingWindow = true
        windowPlayerUi()?.setCompactVideoPresentation(true)
    }

    fun ownsVideoSlot(): Boolean = isManagingWindow()

    fun refreshAutoEntry(wantsPip: Boolean, away: Boolean) {
        if (away) cancelPendingEntry()
        if (isManagingWindow()) {
            if (activity.isInPictureInPictureMode) onPlayerChanged()
            return
        }
        val active = PlayerHolder.getInstance().player.orElse(null)
        val selection = active?.let(::ownedOccurrence)
        val engine = active?.exoPlayer
        val ui = active?.UIs()?.get(MainPlayerUi::class.java)?.orElse(null)
        val bounds = ui?.let(::visibleVideoBounds)
        val playingVideo = engine?.isPlaying == true && engine.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
        val armed = PipPolicy.canAutoEnter(
            isSupported(),
            isPermitted(),
            wantsPip,
            selection != null,
            playingVideo,
            bounds != null,
            away
        )
        if (armed && active != null && selection != null) {
            bind(active, selection)
            activity.setPictureInPictureParams(parameters(active, bounds, autoEntry = true))
        } else if (autoEntryArmed) {
            activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
            clearBinding()
        }
        autoEntryArmed = armed
    }

    fun onModeChanged(active: Boolean) {
        changingWindow = true
        inWindow = active
        autoEntryArmed = false
        if (active) {
            cancelPendingEntry()
            expandedOccurrence = null
            onPlayerChanged()
        } else {
            windowPlayback?.let { expandedOccurrence = it.occurrence.occurrenceId }
            restoreInline()
            clearBinding()
            scheduleDismissalCheck()
        }
    }

    fun onPlayerChanged() {
        if (!activity.isInPictureInPictureMode) return
        val active = PlayerHolder.getInstance().player.orElse(null) ?: player ?: return
        val selection = ownedOccurrence(active)
        if (selection == null) {
            clearActions()
            activity.setPictureInPictureParams(PictureInPictureParams.Builder().setActions(emptyList()).build())
            return
        }
        bind(active, selection)
        if (windowPlayback?.player !== active || windowPlayback?.occurrence !== selection) {
            windowPlayback = WindowPlayback(active, selection)
        }
        attachWindow()
        activity.setPictureInPictureParams(parameters(active))
    }

    fun close() {
        cancelPendingEntry()
        mainHandler.removeCallbacks(reconcileDismissal)
        if (activity.isFinishing && !activity.isChangingConfigurations) {
            finishDismissedWindow(finishHost = false)
        }
        restoreInline()
        clearBinding()
        activity.unregisterReceiver(receiver)
    }

    private fun finishDismissedWindow(finishHost: Boolean) {
        val playback = windowPlayback ?: return
        windowPlayback = null
        val active = PlayerHolder.getInstance().player.orElse(null)
        if (active === playback.player && active.playQueue?.item === playback.occurrence &&
            active.videoPlayerSelected() && !active.casting.isActive
        ) {
            active.closePlayback()
        }
        if (finishHost && !activity.isFinishing && !activity.isDestroyed) {
            activity.finish()
        }
    }

    private class WindowPlayback(val player: Player, val occurrence: PlayQueueItem)

    private fun visibleVideoBounds(ui: MainPlayerUi): Rect? {
        val surface = ui.binding.surfaceView
        if (!surface.isShown || !surface.isAttachedToWindow || !surface.holder.surface.isValid ||
            surface.windowToken != activity.window.decorView.windowToken
        ) {
            return null
        }
        return Rect().takeIf { surface.getGlobalVisibleRect(it) && !it.isEmpty }
    }

    private fun isSupported() = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun isPermitted(): Boolean {
        val appOps = activity.getSystemService(AppOpsManager::class.java) ?: return false
        return appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
            Process.myUid(),
            activity.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    private fun ownedOccurrence(player: Player): PlayQueueItem? {
        if (!player.videoPlayerSelected() || player.casting.isActive || !player.isCurrentSourceSynchronized) return null
        return player.playQueue?.item
    }

    private fun bind(player: Player, selection: PlayQueueItem) {
        if (this.player !== player || occurrence !== selection) {
            clearActions()
            this.player = player
            occurrence = selection
            token = UUID.randomUUID().toString()
        }
    }

    private fun clearBinding() {
        clearActions()
        player = null
    }

    private fun clearActions() {
        pendingActions.values.forEach(PendingIntent::cancel)
        pendingActions.clear()
        lastAspectRatio = null
        lastVideoBounds = null
        occurrence = null
        token = null
    }

    private fun windowPlayerUi(): MainPlayerUi? = player?.UIs()?.get(MainPlayerUi::class.java)?.orElse(null)

    private fun attachWindow() {
        val ui = windowPlayerUi() ?: return
        if (windowUi === ui) return
        restoreInline()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val host = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK) }
        inlineHost = ui.binding.root.parent as? ViewGroup
        windowUi = ui
        slot = host
        browseRoot = content.getChildAt(0).also { root ->
            inlineAccessibility = root.importantForAccessibility
            root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        content.addView(
            host,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        ui.setCompactVideoPresentation(true)
        ui.attachTo(host)
    }

    private fun restoreInline() {
        val ui = windowUi
        val host = inlineHost
        val overlay = slot
        if (ui != null) {
            ui.setCompactVideoPresentation(false)
            if (ui.binding.root.parent === overlay) {
                if (host?.isAttachedToWindow == true) {
                    ui.attachTo(host)
                } else {
                    ui.removeViewFromParent()
                }
            }
        } else {
            windowPlayerUi()?.setCompactVideoPresentation(false)
        }
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        browseRoot?.importantForAccessibility = inlineAccessibility
        browseRoot = null
        slot = null
        windowUi = null
        inlineHost = null
    }

    private fun parameters(
        player: Player,
        bounds: Rect? = null,
        autoEntry: Boolean = false
    ): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAutoEnterEnabled(autoEntry)
        val video = player.exoPlayer?.videoSize
        if (video != null) {
            PipPolicy.aspectRatio(
                video.width,
                video.height,
                video.pixelWidthHeightRatio,
                video.unappliedRotationDegrees
            )?.let { lastAspectRatio = it }
        }
        lastAspectRatio?.let { ratio ->
            // Round inward to stay in the platform's permitted range.
            val numerator = (ratio * 10000).roundToInt().coerceIn(4185, 23900)
            builder.setAspectRatio(Rational(numerator, 10000))
        }
        if (bounds != null) lastVideoBounds = Rect(bounds)
        lastVideoBounds?.let(builder::setSourceRectHint)

        val actions = buildList {
            if (player.playWhenReady) {
                add(action(Command.PLAY_PAUSE, R.drawable.ic_pause, R.string.pause))
            } else {
                add(action(Command.PLAY_PAUSE, R.drawable.ic_play_arrow, R.string.play))
            }
            add(action(Command.AUDIO, R.drawable.ic_headset, R.string.pip_audio))
            if (hasNext(player)) add(action(Command.NEXT, R.drawable.ic_next, R.string.next_stream))
            if (hasPrevious(player)) add(action(Command.PREVIOUS, R.drawable.ic_previous, R.string.previous_stream))
        }
        return builder.setActions(actions.take(activity.maxNumPictureInPictureActions))
            .setCloseAction(action(Command.CLOSE, R.drawable.ic_close, R.string.pip_close))
            .build()
    }

    private fun action(command: Command, icon: Int, @StringRes label: Int): RemoteAction {
        val pending = pendingActions.getOrPut(command) {
            val identity = checkNotNull(token)
            val selection = checkNotNull(occurrence)
            val uri = Uri.Builder().scheme("pvcpipe-pip")
                .appendPath(identity)
                .appendPath(selection.occurrenceId.toString())
                .appendPath(command.name)
                .build()
            val intent = Intent(actionFilter).setPackage(activity.packageName).setData(uri)
            PendingIntent.getBroadcast(activity, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
        val title = activity.getText(label)
        return RemoteAction(Icon.createWithResource(activity, icon), title, title, pending)
    }

    private fun onAction(intent: Intent) {
        val active = player ?: return
        val segments = intent.data?.pathSegments ?: return
        val selection = ownedOccurrence(active) ?: return
        if (segments.size != 3 || segments.first() != token || selection !== occurrence ||
            segments[1] != selection.occurrenceId.toString()
        ) {
            return
        }
        when (Command.entries.firstOrNull { it.name == segments.last() }) {
            Command.PLAY_PAUSE -> active.playPause()

            Command.AUDIO -> {
                active.continuePlaybackAsAudio()
                activity.finish()
            }

            Command.NEXT -> if (hasNext(active)) active.playNext()

            Command.PREVIOUS -> if (hasPrevious(active)) active.playPrevious()

            Command.CLOSE -> {
                active.closePlayback()
                activity.finish()
            }

            null -> return
        }
        onPlayerChanged()
    }

    private fun hasNext(player: Player) = player.playQueue?.let { it.index + 1 < it.size() } == true
    private fun hasPrevious(player: Player) = player.playQueue?.let { it.index > 0 } == true

    private enum class Command { PLAY_PAUSE, AUDIO, NEXT, PREVIOUS, CLOSE }
}
