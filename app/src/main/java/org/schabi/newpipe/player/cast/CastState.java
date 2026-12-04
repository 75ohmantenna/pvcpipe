package org.schabi.newpipe.player.cast;

import androidx.annotation.Nullable;

import org.schabi.newpipe.player.playqueue.PlayQueueItem;

/**
 * Read-only presentation of the service's current receiver and selected occurrence.
 *
 * @param connection the SDK connection state
 * @param receiver display name of the current target
 * @param active whether the receiver owns playback
 * @param preparing whether the selected load is awaiting readiness
 * @param playWhenReady playback intent for the current load
 * @param position attributable position in milliseconds, or -1 when unknown
 * @param duration duration of the owned source in milliseconds
 * @param live whether this is a live source
 * @param previous whether an earlier queue occurrence is available
 * @param next whether a later queue occurrence is available
 * @param volumeSupported whether the receiver accepts volume commands
 * @param volume observed receiver volume, or NaN before its first report
 * @param occurrence selected queue item, compared by instance
 * @param generation revision of the preparation that owns transport
 */
public record CastState(
        int connection,
        String receiver,
        boolean active,
        boolean preparing,
        boolean playWhenReady,
        long position,
        long duration,
        boolean live,
        boolean previous,
        boolean next,
        boolean volumeSupported,
        double volume,
        @Nullable PlayQueueItem occurrence,
        int generation) {

    public boolean canSeek() {
        return active && !live && duration > 0 && position >= 0 && occurrence != null;
    }

    public boolean hasSameOwner(final CastState other) {
        return occurrence != null && occurrence == other.occurrence
                && generation == other.generation;
    }
}
