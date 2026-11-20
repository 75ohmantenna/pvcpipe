package org.schabi.newpipe.player;

import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.PlaybackParameters;

/** Gives PlayerView the engine's video output and sends transport controls through the session. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class DownloadViewPlayer extends ForwardingPlayer {
    private final Player owner;
    private final androidx.media3.common.Player commands;

    DownloadViewPlayer(final Player owner, final androidx.media3.common.Player commands) {
        super(owner.getExoPlayer());
        this.owner = owner;
        this.commands = commands;
    }

    private boolean ownsPlayback() {
        return owner.getService().getDownloadedPlayer() == owner;
    }

    @Override
    public void play() {
        setPlayWhenReady(true);
    }

    @Override
    public void pause() {
        setPlayWhenReady(false);
    }

    @Override
    public void setPlayWhenReady(final boolean playWhenReady) {
        if (ownsPlayback()) {
            commands.setPlayWhenReady(playWhenReady);
        }
    }

    @Override
    public void prepare() {
        if (ownsPlayback()) {
            commands.prepare();
        }
    }

    @Override
    public void stop() {
        if (ownsPlayback()) {
            commands.stop();
        }
    }

    @Override
    public void seekTo(final long positionMs) {
        if (ownsPlayback()) {
            commands.seekTo(positionMs);
        }
    }

    @Override
    public void seekTo(final int mediaItemIndex, final long positionMs) {
        if (mediaItemIndex == 0) {
            seekTo(positionMs);
        }
    }

    @Override
    public void seekToDefaultPosition() {
        if (ownsPlayback()) {
            commands.seekToDefaultPosition();
        }
    }

    @Override
    public void seekToDefaultPosition(final int mediaItemIndex) {
        if (mediaItemIndex == 0) {
            seekToDefaultPosition();
        }
    }

    @Override
    public void seekToPrevious() {
        seekToDefaultPosition();
    }

    @Override
    public void seekToNext() {
        // A download is a single item.
    }

    @Override
    public void seekBack() {
        if (ownsPlayback()) {
            commands.seekBack();
        }
    }

    @Override
    public void seekForward() {
        if (ownsPlayback()) {
            commands.seekForward();
        }
    }

    @Override
    public void setRepeatMode(final int mode) {
        if (ownsPlayback()) {
            commands.setRepeatMode(mode);
        }
    }

    @Override
    public void setPlaybackParameters(final PlaybackParameters parameters) {
        if (ownsPlayback()) {
            commands.setPlaybackParameters(parameters);
        }
    }

    @Override
    public void setPlaybackSpeed(final float speed) {
        if (ownsPlayback()) {
            commands.setPlaybackSpeed(speed);
        }
    }
}
