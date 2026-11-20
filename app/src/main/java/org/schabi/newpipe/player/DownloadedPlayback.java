package org.schabi.newpipe.player;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import org.schabi.newpipe.R;
import org.schabi.newpipe.util.SponsorBlockPlaybackController;
import org.schabi.newpipe.util.SponsorBlockSegment;
import org.schabi.newpipe.util.SponsorBlockSettings;

/** An internal, completed download and its per-playback SponsorBlock state. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class DownloadedPlayback {
    public static final String ACTION_START = "org.schabi.newpipe.player.PLAY_DOWNLOAD";
    public static final String ACTION_CLOSE = "org.schabi.newpipe.player.CLOSE_DOWNLOAD";
    public static final String ACTION_TOGGLE = "org.schabi.newpipe.player.TOGGLE_DOWNLOAD";
    public static final String EXTRA_OCCURRENCE = "download_occurrence";
    public static final String EXTRA_TITLE = "download_title";
    public static final String EXTRA_LEGACY_FILE = "legacy_download_file";
    public static final String EXTRA_SEGMENTS = "segments";

    private final String occurrence;
    private final Uri uri;
    @Nullable private final String mimeType;
    @Nullable private final String title;
    private final SponsorBlockSegment[] segments;
    private final SponsorBlockPlaybackController sponsorBlock =
            new SponsorBlockPlaybackController();

    private DownloadedPlayback(final String occurrence, final Uri uri, final Intent intent) {
        this.occurrence = occurrence;
        this.uri = uri;
        mimeType = intent.getType();
        title = intent.getStringExtra(EXTRA_TITLE);
        segments = SponsorBlockSegment.fromJson(intent.getStringExtra(EXTRA_SEGMENTS));
    }

    @Nullable
    static DownloadedPlayback fromServiceIntent(final Intent intent) {
        final String legacyFile = intent.getStringExtra(EXTRA_LEGACY_FILE);
        final Uri uri = intent.getData() == null && legacyFile != null
                ? Uri.parse(legacyFile) : intent.getData();
        final String occurrence = intent.getStringExtra(EXTRA_OCCURRENCE);
        if (uri == null || occurrence == null
                || !(ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || ContentResolver.SCHEME_FILE.equals(uri.getScheme()))) {
            return null;
        }
        return new DownloadedPlayback(occurrence, uri, intent);
    }

    public String occurrence() {
        return occurrence;
    }

    public String title(final Context context) {
        return title == null || title.isBlank()
                ? context.getString(R.string.unknown_content) : title;
    }

    MediaSource createMediaSource(final Context context) {
        return new ProgressiveMediaSource.Factory(new DefaultDataSource.Factory(context))
                .createMediaSource(sessionItem(context).buildUpon()
                        .setUri(uri).setMimeType(mimeType).build());
    }

    public MediaItem sessionItem(final Context context) {
        return new MediaItem.Builder().setMediaId(occurrence)
                .setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle(title(context)).setIsPlayable(true).setIsBrowsable(false).build())
                .build();
    }

    void skipSegment(final Context context, final SharedPreferences prefs,
                     final ExoPlayer engine, final int position) {
        final SponsorBlockSettings settings = new SponsorBlockSettings(context, prefs);
        if (!settings.isEnabled()) {
            sponsorBlock.reset();
            return;
        }
        final SponsorBlockSegment segment = SponsorBlockSegment.at(segments, position);
        final long target = sponsorBlock.target(segments, position, false);
        if (segment == null || target < 0) {
            return;
        }
        final SeekParameters previous = engine.getSeekParameters();
        engine.setSeekParameters(SeekParameters.EXACT);
        engine.seekTo(Math.min(target, engine.getDuration()));
        engine.setSeekParameters(previous);
        if (settings.notificationsEnabled()) {
            Toast.makeText(context, segment.category().skipToast(context), Toast.LENGTH_SHORT)
                    .show();
        }
    }
}
