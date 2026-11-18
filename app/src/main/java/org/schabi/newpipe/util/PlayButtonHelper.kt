/*
 * SPDX-FileCopyrightText: 2023-2026 NewPipe contributors <https://newpipe.net>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.util

import android.content.Context
import android.view.View
import android.view.View.OnLongClickListener
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlaylistControlBinding
import org.schabi.newpipe.fragments.list.playlist.PlaylistControlViewHolder
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.settings.SettingsPreferences

/**
 * Utility class for play buttons and their respective click listeners.
 */
object PlayButtonHelper {
    /**
     * Initialize [OnClickListener][View.OnClickListener]
     * and [OnLongClickListener][OnLongClickListener] for playlist control
     * buttons defined in [R.layout.playlist_control].
     *
     * @param activity The activity to use for the [Toast][Toast].
     * @param playlistControlBinding The binding of the
     * [playlist control layout][R.layout.playlist_control].
     * @param fragment The fragment to get the play queue from.
     */
    @JvmStatic
    fun initPlaylistControlClickListener(
        activity: AppCompatActivity,
        playlistControlBinding: PlaylistControlBinding,
        fragment: PlaylistControlViewHolder
    ) {
        listOf(
            playlistControlBinding.playlistCtrlPlayAllButton to PlayerType.MAIN,
            playlistControlBinding.playlistCtrlPlayPopupButton to PlayerType.POPUP,
            playlistControlBinding.playlistCtrlPlayBgButton to PlayerType.AUDIO
        ).forEach { (button, playerType) ->
            button.setOnClickListener {
                playOrEnqueue(activity, fragment.getPlayQueue(), playerType, enqueue = false)
            }
            button.setOnLongClickListener {
                playOrEnqueue(activity, fragment.getPlayQueue(), playerType, enqueue = true)
                true
            }
        }
    }

    @JvmStatic
    fun playOrEnqueue(context: AppCompatActivity, queue: PlayQueue, playerType: PlayerType, enqueue: Boolean) {
        if (enqueue) {
            NavigationHelper.enqueueOnPlayer(context, queue, playerType)
            return
        }
        when (playerType) {
            PlayerType.MAIN -> NavigationHelper.playOnMainPlayer(context, queue)
            PlayerType.AUDIO -> NavigationHelper.playOnBackgroundPlayer(context, queue, false)
            PlayerType.POPUP -> NavigationHelper.playOnPopupPlayer(context, queue, false)
        }
        showHoldToAppendToastIfNeeded(context)
    }

    /**
     * Show the "hold to append" toast if the corresponding preference is enabled.
     *
     * @param context The context to show the toast.
     */
    private fun showHoldToAppendToastIfNeeded(context: Context) {
        if (shouldShowHoldToAppendTip(context)) {
            Toast.makeText(context, R.string.hold_to_append, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Check if the "hold to append" toast should be shown.
     *
     *
     *
     * The tip is shown if the corresponding preference is enabled.
     * This is the default behaviour.
     *
     *
     * @param context The context to get the preference.
     * @return `true` if the tip should be shown, `false` otherwise.
     */
    @JvmStatic
    fun shouldShowHoldToAppendTip(context: Context): Boolean {
        return SettingsPreferences.get(context)
            .getBoolean(context.getString(R.string.show_hold_to_append_key), true)
    }
}
