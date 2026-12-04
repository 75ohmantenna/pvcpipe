package org.schabi.newpipe.player.cast;

import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.annotation.Nullable;

import androidx.media3.common.PlaybackParameters;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.mediaitem.MediaItemTag;
import org.schabi.newpipe.player.notification.NotificationPlayerUi;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.SerialDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/** Owns the remote playback handoff for one player service, on the application thread. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class CastPlayback implements FCastSession.Listener {
    private final Player player;
    private final FCastSession session;
    private final SerialDisposable preparation = new SerialDisposable();
    private final List<Runnable> listeners = new ArrayList<>();
    private final PowerManager.WakeLock wakeLock;
    @Nullable private CastMediaResolver resolver;
    @Nullable private CastMediaResolver preparingResolver;
    @Nullable private CastMediaResolver previousResolver;
    @Nullable private MediaItemTag loadedTag;
    @Nullable private MediaItemTag receiverTag;
    @Nullable private PlayQueueItem loadedItem;
    private boolean active;
    private boolean preparing;
    private boolean closed;
    private boolean playWhenReady;
    private boolean ended;
    private boolean reloadOnConnection;
    private boolean pendingSeek;
    private boolean clockValid;
    private boolean waitingForSelection;
    private int generation;
    private long position;
    private long duration;
    private long updateTime;
    private float speed = 1;
    private PlaybackParameters parameters = PlaybackParameters.DEFAULT;
    private int nextSpeedHoldId;
    @Nullable private SpeedHold speedHold;
    private double volumeBeforeMute = 1;
    @Nullable private String error;
    @Nullable private Runnable connectionRequest;
    @Nullable private PlayQueueItem reconnectItem;

    private record SpeedHold(int id, float speed, boolean playWhenReady) {
    }

    public CastPlayback(final Player player) {
        this.player = player;
        session = new FCastSession(player.getContext(), this);
        final PowerManager power = (PowerManager) player.getContext()
                .getSystemService(android.content.Context.POWER_SERVICE);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PVCPipe:FCast");
        wakeLock.setReferenceCounted(false);
    }

    public FCastSession getSession() {
        return session;
    }

    public CastState snapshot() {
        final var queue = player.getPlayQueue();
        final PlayQueueItem selected = selectedOccurrence();
        final boolean ownsSelection = active && loadedItem != null && loadedItem == selected;
        final StreamType type = ownsSelection && loadedTag != null
                ? loadedTag.getStreamType() : null;
        final boolean live = type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM;
        return new CastState(session.getConnectionState(), session.getDeviceName(), active,
                preparing, playWhenReady, ownsClock(selected) ? getPosition() : -1,
                ownsSelection ? duration : 0, live,
                queue != null && queue.getIndex() > 0,
                queue != null && queue.getIndex() + 1 < queue.size(),
                session.getVolumeSupported(), session.getVolumeObserved()
                        ? session.getVolume() : Double.NaN, selected, generation);
    }

    public boolean isActive() {
        return active;
    }

    public boolean isPreparing() {
        return preparing;
    }

    public boolean getPlayWhenReady() {
        return playWhenReady;
    }

    /**
     * A receiver-observed/carried checkpoint or owned sender intent, never a reset clock.
     * @param item the selected queue occurrence
     * @return whether this occurrence owns a usable checkpoint
     */
    public boolean ownsClock(@Nullable final PlayQueueItem item) {
        return active && item != null && loadedItem == item && clockValid;
    }

    public long getPosition() {
        final long elapsed = active && playWhenReady && !preparing && !ended
                ? (long) ((SystemClock.elapsedRealtime() - updateTime) * speed) : 0;
        final long value = Math.max(0, position + elapsed);
        return duration > 0 ? Math.min(value, duration) : value;
    }

    public long getDuration() {
        return duration;
    }

    public float getSpeed() {
        return speed;
    }

    public PlaybackParameters getParameters() {
        return parameters;
    }

    @Nullable
    public String getError() {
        return error;
    }

    public void addListener(final Runnable listener) {
        listeners.add(listener);
        listener.run();
    }

    public void removeListener(final Runnable listener) {
        listeners.remove(listener);
    }

    private void notifyListeners() {
        for (final Runnable listener : List.copyOf(listeners)) {
            listener.run();
        }
    }

    public void connect(final FCastDevice device) {
        connect(() -> session.connect(device));
    }

    public void connect(final String host, final int port) {
        connect(() -> session.connect(host, port));
    }

    public void connectUrl(final String url) {
        connect(() -> session.connectUrl(url));
    }

    private void connect(final Runnable request) {
        connectionRequest = request;
        reconnectItem = selectedOccurrence();
        prepareConnection();
        request.run();
    }

    @Nullable
    private PlayQueueItem selectedOccurrence() {
        final var queue = player.getPlayQueue();
        return queue == null ? player.getCurrentItem() : queue.getItem();
    }

    public boolean canReconnect() {
        return session.getConnectionState() == 0 && error != null && connectionRequest != null
                && reconnectItem != null && reconnectItem == selectedOccurrence();
    }

    public void reconnect() {
        final Runnable request = connectionRequest;
        if (request != null && canReconnect()) {
            connect(request);
        }
    }

    private void prepareConnection() {
        error = null;
        waitingForSelection = false;
        final long currentPosition = getPosition();
        cancelPreparation();
        receiverTag = null;
        reloadOnConnection = true;
        if (active) {
            position = currentPosition;
            updateTime = SystemClock.elapsedRealtime();
            preparing = true;
            player.onCastingStateChanged(Player.STATE_BUFFERING);
        }
    }

    @Override
    public void onConnectionChanged() {
        if (closed) {
            return;
        }
        if (session.getConnectionState() == 2) {
            final boolean reload = reloadOnConnection;
            reloadOnConnection = false;
            loadCurrent(reload);
        } else if (session.getConnectionState() == 0) {
            if (active) {
                reconnectItem = selectedOccurrence();
            }
            waitingForSelection = false;
            returnToDevice(false);
        }
        player.onCastingChanged();
        notifyListeners();
    }

    /** Called when local source metadata changes, including quality/audio changes and failures. */
    public void onSourceChanged() {
        if (session.getConnectionState() == 2) {
            loadCurrent(false);
        }
    }

    private void loadCurrent(final boolean force) {
        if (closed || waitingForSelection) {
            return;
        }
        final PlayQueueItem item = player.getCurrentItem();
        // Queue-manager reloads temporarily clear currentItem without changing occurrence.
        if (item == null) {
            return;
        }
        final StreamInfo info = player.getCurrentStreamInfo().orElse(null);
        final MediaItemTag tag = player.getCurrentMetadata();
        if (info == null || tag == null) {
            cancelSourcePreparation();
            return;
        }
        if (!player.isCurrentSourceSynchronized()) {
            return; // Synchronization or the next engine metadata delivery will retry.
        }
        if (tag == loadedTag && !force
                && (preparingResolver != null || receiverTag != null)) {
            return;
        }
        if (session.getLocalAddress() == null) {
            onError(player.getContext().getString(R.string.fcast_no_route));
            return;
        }
        final boolean continuing = active && loadedItem == item && loadedTag != null;
        // A different occurrence cannot inherit an earlier source's receiver clock.
        final long start = active && loadedItem == item && (pendingSeek || clockValid)
                ? getPosition() : player.getExoPlayer().getCurrentPosition();
        if (continuing && !force && canControlReceiver()) {
            // Freeze the old source at the position used by a quality/audio replacement.
            session.pause();
        }
        cancelPreparation();
        final boolean shouldPlay = active ? playWhenReady : player.getPlayWhenReady();
        loadedTag = tag;
        loadedItem = item;
        preparing = true;
        playWhenReady = shouldPlay;
        pendingSeek = false;
        if (active) {
            // Pending controls belong to this load, not to the receiver's previous source.
            position = start;
            // Synchronization may already have consumed B's recovery into this engine
            // position. With none outstanding, this coherent start is owned sender intent.
            clockValid |= item.getRecoveryPosition() == PlayQueueItem.RECOVERY_UNSET;
            duration = Math.max(0, info.getDuration() * 1000L);
            updateTime = SystemClock.elapsedRealtime();
        }
        ended = false;
        final int request = generation;
        final CastMediaResolver next = new CastMediaResolver(player.getContext());
        preparingResolver = next;
        if (active) {
            player.onCastingStateChanged(Player.STATE_BUFFERING);
        }
        preparation.set(Single.fromCallable(() ->
                        next.resolve(info, tag, session.getLocalAddress()))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(media -> {
                    if (!ownsPreparation(request, item, next)) {
                        discardPreparation(next);
                        return;
                    }
                    if (previousResolver != null) {
                        previousResolver.close();
                    }
                    previousResolver = resolver;
                    resolver = next;
                    preparingResolver = null;
                    receiverTag = tag;
                    // Local playback continues during preparation; take its handoff position now.
                    if (!active) {
                        position = player.getCurrentPosition();
                        // This is the already-owned local clock; stored local progress
                        // is not evidence that a different resume request remains pending.
                        clockValid = true;
                    }
                    duration = Math.max(0, info.getDuration() * 1000L);
                    speed = player.getPlaybackSpeed();
                    parameters = new PlaybackParameters(speed);
                    playWhenReady = active ? playWhenReady : player.getPlayWhenReady();
                    updateTime = SystemClock.elapsedRealtime();
                    active = true;
                    player.pauseLocalForCasting();
                    player.UIs().get(NotificationPlayerUi.class)
                            .ifPresent(NotificationPlayerUi::createNotificationAndStartForeground);
                    if (!wakeLock.isHeld()) {
                        wakeLock.acquire();
                    }
                    final String thumbnail = info.getThumbnails().isEmpty()
                            ? null : info.getThumbnails().get(0).getUrl();
                    session.load(media, position, speed, playWhenReady, info.getName(), thumbnail);
                    player.onCastingStateChanged(Player.STATE_BUFFERING);
                    player.onCastingChanged();
                    player.onPlaybackParametersChanged(parameters);
                    notifyListeners();
                }, failure -> {
                    if (ownsPreparation(request, item, next)) {
                        onError(player.getContext().getString(R.string.fcast_source_error)
                                + "\n" + failure.getMessage());
                    } else {
                        discardPreparation(next);
                    }
                }));
        notifyListeners();
    }

    /** Invalidate work before the player replaces its queue/timeline. */
    public void onPlayerReset() {
        cancelPreparation();
        loadedTag = null;
        receiverTag = null;
        loadedItem = null;
        ended = false;
        pendingSeek = false;
        clockValid = false;
        if (active) {
            if (!closed && session.getConnectionState() == 2) {
                session.pause();
            }
            position = 0;
            duration = 0;
            preparing = true;
        }
    }

    /**
     * Quality reloads keep the item; another occurrence invalidates ownership,
     * including initial preparation before the local-to-cast handoff.
     *
     * @param item the selected queue occurrence, not merely its video URL
     */
    public void onQueueItemChanged(final PlayQueueItem item) {
        if (loadedItem != item) {
            onPlayerReset();
            loadedItem = item;
        }
    }

    private boolean ownsPreparation(final int request, final PlayQueueItem item,
                                    final CastMediaResolver next) {
        return item != null && !closed && request == generation && preparingResolver == next
                && item == player.getCurrentItem() && player.isCurrentSourceSynchronized()
                && session.getConnectionState() == 2;
    }

    private void discardPreparation(final CastMediaResolver next) {
        if (preparingResolver == next) {
            cancelSourcePreparation();
        } else {
            next.close();
        }
    }

    private void cancelSourcePreparation() {
        final long currentPosition = getPosition();
        final boolean restoreReceiver = active && receiverTag != null && preparingResolver != null;
        cancelPreparation();
        loadedTag = active && receiverTag == null ? loadedTag : receiverTag;
        preparing = active && receiverTag == null;
        if (active) {
            position = currentPosition;
            updateTime = SystemClock.elapsedRealtime();
            if (restoreReceiver && canControlReceiver()) {
                // The replacement paused this source; restore the latest pending controls.
                session.seek(position);
                session.setSpeed(speed);
                if (playWhenReady) {
                    session.resume();
                } else {
                    session.pause();
                }
            }
            player.onCastingStateChanged(preparing ? Player.STATE_BUFFERING
                    : playWhenReady ? Player.STATE_PLAYING : Player.STATE_PAUSED);
            player.onCastingChanged();
        }
        notifyListeners();
    }

    public void setPlayWhenReadyForSource(final boolean ready) {
        playWhenReady = ready;
    }

    private void cancelPreparation() {
        if (speedHold != null) {
            position = getPosition();
            updateTime = SystemClock.elapsedRealtime();
            speed = speedHold.speed();
            parameters = new PlaybackParameters(speed);
            playWhenReady = speedHold.playWhenReady();
            speedHold = null;
        }
        generation++;
        preparation.set(null);
        if (preparingResolver != null) {
            preparingResolver.close();
            preparingResolver = null;
        }
        preparing = false;
    }

    private boolean canControlReceiver() {
        return !closed && session.getConnectionState() == 2 && !reloadOnConnection
                && preparingResolver == null && loadedTag != null && receiverTag != null;
    }

    public void play() {
        cancelSpeedHold(false);
        playReceiver();
    }

    private void playReceiver() {
        if (ended) {
            ended = false;
            seek(0);
        }
        position = getPosition();
        updateTime = SystemClock.elapsedRealtime();
        playWhenReady = true;
        if (canControlReceiver()) {
            session.resume();
        }
        player.onCastingStateChanged(preparing ? Player.STATE_BUFFERING : Player.STATE_PLAYING);
        notifyListeners();
    }

    public void pause() {
        cancelSpeedHold(false);
        pauseReceiver();
    }

    private void pauseReceiver() {
        position = getPosition();
        playWhenReady = false;
        if (canControlReceiver()) {
            session.pause();
        }
        player.onCastingStateChanged(Player.STATE_PAUSED);
        player.saveStreamProgressState();
        notifyListeners();
    }

    public void seek(final long target) {
        cancelSpeedHold(true);
        pendingSeek = active && preparing;
        // Explicit sender intent is resumable even before the receiver accepts its load.
        clockValid = active && loadedItem != null;
        position = duration > 0 ? Math.min(duration, Math.max(0, target)) : Math.max(0, target);
        if (duration <= 0 || position < duration) {
            ended = false;
        }
        updateTime = SystemClock.elapsedRealtime();
        if (canControlReceiver()) {
            session.seek(position);
        }
        player.triggerProgressUpdate();
        notifyListeners();
    }

    public void setSpeed(final float value) {
        cancelSpeedHold(true);
        setReceiverSpeed(value);
    }

    private void setReceiverSpeed(final float value) {
        position = getPosition();
        updateTime = SystemClock.elapsedRealtime();
        speed = value;
        parameters = new PlaybackParameters(value);
        if (canControlReceiver()) {
            session.setSpeed(value);
        }
        player.onPlaybackParametersChanged(parameters);
        player.onCastingChanged();
        notifyListeners();
    }

    public int beginSpeedHold(final float temporarySpeed) {
        if (!Float.isFinite(temporarySpeed) || temporarySpeed <= 0
                || !active || ended || preparing || speedHold != null || !canControlReceiver()
                || !session.getSpeedSupported() || loadedItem == null
                || loadedItem != selectedOccurrence()) {
            return 0;
        }
        final int id = ++nextSpeedHoldId;
        speedHold = new SpeedHold(id, speed, playWhenReady);
        if (!playWhenReady) {
            playReceiver();
        }
        setReceiverSpeed(temporarySpeed);
        return id;
    }

    public void endSpeedHold(final int id) {
        if (speedHold != null && speedHold.id() == id) {
            cancelSpeedHold(true);
        }
    }

    private void cancelSpeedHold(final boolean restorePlayback) {
        final SpeedHold previous = speedHold;
        speedHold = null;
        if (previous == null) {
            return;
        }
        setReceiverSpeed(previous.speed());
        if (restorePlayback && !previous.playWhenReady()) {
            pauseReceiver();
        }
    }

    public void toggleMute() {
        if (!canControlReceiver() || !session.getVolumeSupported()) {
            return;
        }
        if (session.getVolume() > 0) {
            volumeBeforeMute = session.getVolume();
            session.setVolume(0);
        } else {
            session.setVolume(volumeBeforeMute);
        }
    }

    public void setVolume(final double volume) {
        if (!closed && session.getConnectionState() == 2 && session.getVolumeSupported()) {
            session.setVolume(volume);
        }
    }

    /**
     * End the active run while holding the receiver for another explicit selection.
     *
     * @return whether the connected receiver handled the Stop request
     */
    public boolean stopPlayback() {
        if (session.getConnectionState() != 2) {
            return false;
        }
        waitingForSelection = true;
        returnToDevice(false);
        session.stopPlayback();
        player.onCastingChanged();
        notifyListeners();
        return true;
    }

    public boolean acceptSelectionAfterStop() {
        final boolean wasStopped = waitingForSelection;
        waitingForSelection = false;
        return wasStopped;
    }

    public void stop(final boolean playHere) {
        connectionRequest = null;
        reconnectItem = null;
        disconnect(playHere);
    }

    private void disconnect(final boolean playHere) {
        returnToDevice(playHere);
        session.disconnect(true);
        player.onCastingChanged();
        notifyListeners();
    }

    private void returnToDevice(final boolean playHere) {
        final boolean wasActive = active;
        final long resumePosition = ownsClock(player.getCurrentItem())
                && player.isCurrentSourceSynchronized() ? getPosition() : -1;
        if (wasActive) {
            player.saveStreamProgressState();
        }
        active = false;
        reloadOnConnection = false;
        cancelPreparation();
        loadedTag = null;
        receiverTag = null;
        loadedItem = null;
        clockValid = false;
        if (resolver != null) {
            resolver.close();
            resolver = null;
        }
        if (previousResolver != null) {
            previousResolver.close();
            previousResolver = null;
        }
        if (wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (wasActive && !closed) {
            player.restoreLocalAfterCasting(resumePosition, playHere);
        }
    }

    @Override
    public void onPlaybackChanged(final int state, final long positionMs,
                                  final long durationMs, final double playbackSpeed) {
        if (!active || !canControlReceiver() || ended) {
            return;
        }
        final boolean observed = session.hasObservedPosition();
        // State/duration/speed emissions can still carry the load's requested position.
        // Do not replace an established checkpoint or explicit seek with that placeholder.
        position = positionMs >= 0 && (observed || !clockValid) ? positionMs : getPosition();
        clockValid |= observed && positionMs >= 0;
        if (durationMs > 0) {
            duration = durationMs;
        }
        // A finite protocol double can underflow to zero or overflow when narrowed for ExoPlayer.
        final float nextSpeed = (float) playbackSpeed;
        if (nextSpeed > 0 && Float.isFinite(nextSpeed)) {
            speed = nextSpeed;
            if (parameters.speed != speed) {
                parameters = new PlaybackParameters(speed);
                player.onPlaybackParametersChanged(parameters);
                player.onCastingChanged();
            }
        }
        updateTime = SystemClock.elapsedRealtime();
        preparing = state == 3;
        // Buffering describes readiness, not the user's play/pause intent.
        if (state != 3) {
            playWhenReady = state == 1;
        }
        player.onCastingStateChanged(state == 1 ? Player.STATE_PLAYING
                : state == 3 ? Player.STATE_BUFFERING : Player.STATE_PAUSED);
        player.triggerProgressUpdate();
        notifyListeners();
    }

    @Override
    public void onStopped() {
        if (closed || !active || reloadOnConnection || session.getConnectionState() != 2) {
            return;
        }
        returnToDevice(false);
        session.disconnect(false);
        player.onCastingChanged();
        notifyListeners();
    }

    @Override
    public void onVolumeChanged(final double volume) {
        player.onCastingChanged();
        notifyListeners();
    }

    @Override
    public void onEnded() {
        if (!active || ended || !canControlReceiver()) {
            return;
        }
        ended = true;
        position = duration;
        playWhenReady = false;
        player.onCastingEnded();
        notifyListeners();
    }

    @Override
    public void onError(final String message) {
        if (closed) {
            return;
        }
        error = message;
        Toast.makeText(player.getContext(), message, Toast.LENGTH_LONG).show();
        if (active) {
            reconnectItem = selectedOccurrence();
        }
        disconnect(false);
    }

    public void close() {
        closed = true;
        session.close();
        returnToDevice(false);
        preparation.dispose();
        listeners.clear();
    }
}
