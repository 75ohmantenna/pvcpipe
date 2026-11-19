package org.schabi.newpipe;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.util.Pair;
import android.view.View;
import android.view.WindowManager;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;

import org.schabi.newpipe.player.DownloadedPlayback;
import org.schabi.newpipe.player.PlayerService;
import org.schabi.newpipe.player.helper.PlaybackParameterDialog;
import org.schabi.newpipe.util.ThemeHelper;

import java.util.UUID;
import java.util.function.Consumer;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class LocalPlayerActivity extends AppCompatActivity
        implements Player.Listener, PlaybackParameterDialog.Callback {
    public static final String TAG = "LocalPlayerActivity";

    private PlayerView playerView;
    private boolean bound;
    @Nullable private String occurrence;
    @Nullable private PlayerService service;
    @Nullable private org.schabi.newpipe.player.Player downloadPlayer;
    private final Consumer<org.schabi.newpipe.player.Player> downloadListener =
            this::onDownloadChanged;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(final ComponentName name, final IBinder binder) {
            service = ((PlayerService.LocalBinder) binder).getService();
            if (service != null) {
                service.addDownloadListener(downloadListener);
            }
        }

        @Override
        public void onServiceDisconnected(final ComponentName name) {
            service = null;
            onDownloadChanged(null);
        }
    };

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        ThemeHelper.setTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_local_player);
        playerView = findViewById(R.id.player_view);
        playerView.setErrorMessageProvider(error -> Pair.create(error.errorCode, getString(
                error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                        ? R.string.missing_file : R.string.general_error)));
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.local_player_root),
                (view, insets) -> {
                    final var safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                    return insets;
                });

        hideSystemUi(isLandscape());
        playerView.getVideoSurfaceView().setOnLongClickListener(view -> {
            showPlaybackParameterDialog();
            return false;
        });
        playerView.getVideoSurfaceView().setOnClickListener(view -> playerView.performClick());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (occurrence != null) {
                    startService(PlayerService.authenticateInternalIntent(LocalPlayerActivity.this,
                            new Intent(LocalPlayerActivity.this, PlayerService.class)
                                    .setAction(DownloadedPlayback.ACTION_CLOSE)
                                    .putExtra(DownloadedPlayback.EXTRA_OCCURRENCE, occurrence)));
                }
                finish();
            }
        });
        if (savedInstanceState == null) {
            handlePlaybackIntent(getIntent());
        } else {
            occurrence = savedInstanceState.getString(DownloadedPlayback.EXTRA_OCCURRENCE);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle state) {
        state.putString(DownloadedPlayback.EXTRA_OCCURRENCE, occurrence);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handlePlaybackIntent(intent);
    }

    private void handlePlaybackIntent(final Intent intent) {
        final Uri uri = intent.getData();
        if (uri == null) {
            final String requested = intent.getStringExtra(DownloadedPlayback.EXTRA_OCCURRENCE);
            final var active = service == null ? null : service.getDownloadedPlayer();
            if (active == null || active.getDownload().occurrence().equals(requested)) {
                occurrence = requested;
                onDownloadChanged(active);
            }
            return;
        }
        final boolean legacyFile = ContentResolver.SCHEME_FILE.equals(uri.getScheme());
        occurrence = UUID.randomUUID().toString();
        setDownloadPlayer(null);
        final Intent start = PlayerService.authenticateInternalIntent(this,
                new Intent(this, PlayerService.class)
                        .setAction(DownloadedPlayback.ACTION_START)
                        // A legacy same-app file URI cannot travel as Intent data on API 24+.
                        .setDataAndType(legacyFile ? null : uri, intent.getType())
                        .putExtra(DownloadedPlayback.EXTRA_LEGACY_FILE,
                                legacyFile ? uri.toString() : null)
                        .putExtra(PlayerService.SHOULD_START_FOREGROUND_EXTRA, true)
                        .putExtra(DownloadedPlayback.EXTRA_OCCURRENCE, occurrence)
                        .putExtra(DownloadedPlayback.EXTRA_TITLE,
                                intent.getStringExtra(DownloadedPlayback.EXTRA_TITLE))
                        .putExtra(DownloadedPlayback.EXTRA_SEGMENTS,
                                intent.getStringExtra(DownloadedPlayback.EXTRA_SEGMENTS)));
        ContextCompat.startForegroundService(this, start);
    }

    @Override
    protected void onStart() {
        super.onStart();
        final Intent bindIntent = new Intent(this, PlayerService.class)
                .setAction(PlayerService.BIND_PLAYER_HOLDER_ACTION);
        bound = bindService(bindIntent, serviceConnection, BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        if (service != null) {
            service.removeDownloadListener(downloadListener);
            service = null;
        }
        setDownloadPlayer(null);
        if (bound) {
            unbindService(serviceConnection);
            bound = false;
        }
        super.onStop();
    }

    private void onDownloadChanged(@Nullable final org.schabi.newpipe.player.Player active) {
        final var matching = active != null
                && active.getDownload().occurrence().equals(occurrence) ? active : null;
        if (downloadPlayer == matching) {
            return;
        }
        final boolean wasAttached = downloadPlayer != null;
        setDownloadPlayer(matching);
        if (wasAttached && matching == null) {
            finish();
        }
    }

    private void setDownloadPlayer(@Nullable final org.schabi.newpipe.player.Player matching) {
        final Player previous = playerView.getPlayer();
        if (previous != null) {
            previous.removeListener(this);
        }
        playerView.setPlayer(null);
        downloadPlayer = matching;
        if (matching != null) {
            final Player output = service.downloadViewPlayer(matching);
            playerView.setPlayer(output);
            output.addListener(this);
        }
        updateKeepScreenOn();
    }

    @Override
    public void onEvents(@NonNull final Player player, @NonNull final Player.Events events) {
        updateKeepScreenOn();
    }

    private void updateKeepScreenOn() {
        final Player player = playerView.getPlayer();
        setKeepScreenOn(player != null && (player.isPlaying()
                || (player.getPlayWhenReady()
                && player.getPlaybackState() == Player.STATE_BUFFERING)));
    }

    public void showPlaybackParameterDialog() {
        if (downloadPlayer == null) {
            return;
        }
        final PlaybackParameters playbackParameters = downloadPlayer.getPlaybackParameters();
        PlaybackParameterDialog.newInstance(playbackParameters.speed, playbackParameters.pitch,
                downloadPlayer.getPlaybackSkipSilence(), this)
                .show(getSupportFragmentManager(), TAG);
    }

    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideSystemUi(isLandscape());
    }

    @Override
    public void onPlaybackParameterChanged(final float playbackTempo, final float playbackPitch,
                                           final boolean playbackSkipSilence) {
        if (downloadPlayer != null) {
            downloadPlayer.setPlaybackParameters(playbackTempo, playbackPitch, playbackSkipSilence);
        }
    }

    private void setKeepScreenOn(final boolean keepScreenOn) {
        if (keepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        playerView.getRootView().setKeepScreenOn(keepScreenOn);
    }

    private void hideSystemUi(final boolean isLandscape) {
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;

        int visibility;

        if (isLandscape) {
            visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        } else {
            visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }

        if (!isInMultiWindow()) {
            visibility |= View.SYSTEM_UI_FLAG_FULLSCREEN;
        }

        getWindow().getDecorView().setSystemUiVisibility(visibility);

        if (isInMultiWindow()) {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }

    private boolean isInMultiWindow() {
        return isInMultiWindowMode();
    }

    boolean isLandscape() {
        final DisplayMetrics metrics = getResources().getDisplayMetrics();
        return metrics.heightPixels < metrics.widthPixels;
    }
}
