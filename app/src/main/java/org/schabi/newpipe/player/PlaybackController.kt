package org.schabi.newpipe.player

import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** Commands used by the app controls and its Media3 session on the playback thread. */
interface PlaybackController {
    fun play()
    fun pause()
    fun playPause()
    fun playPrevious()
    fun playNext()
    fun fastRewind()
    fun fastForward()
    fun seekTo(positionMillis: Long)
    fun seekToDefault()
    fun selectQueueItem(item: PlayQueueItem)
    fun cycleNextRepeatMode()
    fun setRepeatMode(repeatMode: Int)
    fun toggleShuffleModeEnabled()
    fun setShuffleModeEnabled(enabled: Boolean)

    /** Stops transport while retaining the current queue and session. */
    fun stopPlayback()

    /** Discards the current playback and lets the service shut down. */
    fun closePlayback()
}
