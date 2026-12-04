package org.schabi.newpipe.fragments.detail;

import static android.text.TextUtils.isEmpty;
import static org.schabi.newpipe.extractor.stream.StreamExtractor.NO_AGE_LIMIT;
import static org.schabi.newpipe.ktx.ViewUtils.animate;
import static org.schabi.newpipe.player.helper.PlayerHelper.globalScreenOrientationLocked;
import static org.schabi.newpipe.player.helper.PlayerHelper.isClearingQueueConfirmationRequired;
import static org.schabi.newpipe.util.DependentPreferenceHelper.getResumePlaybackEnabled;
import static org.schabi.newpipe.util.NavigationHelper.openPlayQueue;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;

import androidx.media3.common.PlaybackException;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackParameters;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomsheet.BottomSheetBehavior;

import org.schabi.newpipe.App;
import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding;
import org.schabi.newpipe.download.DownloadDialog;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.ReCaptchaActivity;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.fragments.BackPressable;
import org.schabi.newpipe.fragments.BaseStateFragment;
import org.schabi.newpipe.fragments.MainFragment;
import org.schabi.newpipe.ktx.AnimationType;
import org.schabi.newpipe.local.dialog.PlaylistDialog;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.local.playlist.LocalPlaylistFragment;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.resolver.PlaybackResolver;
import org.schabi.newpipe.player.PlayerIntentType;
import org.schabi.newpipe.player.PlayerService;
import org.schabi.newpipe.player.PlayerType;
import org.schabi.newpipe.player.event.OnKeyDownListener;
import org.schabi.newpipe.player.event.PlayerServiceExtendedEventListener;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.presentation.PlaybackPresentation;
import org.schabi.newpipe.player.presentation.PlaybackPresentationReducer;
import org.schabi.newpipe.player.presentation.PresentationEvent;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.player.playqueue.SinglePlayQueue;
import org.schabi.newpipe.player.ui.MainPlayerUi;
import org.schabi.newpipe.player.ui.VideoPlayerUi;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.ReturnYouTubeDislikeUtils;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.PlayButtonHelper;
import org.schabi.newpipe.util.external_communication.KoreUtils;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.util.image.CoilHelper;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import coil3.util.CoilUtils;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.schabi.newpipe.settings.SettingsPreferences;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class VideoDetailFragment
        extends BaseStateFragment<StreamInfo>
        implements BackPressable,
        PlayerServiceExtendedEventListener,
        OnKeyDownListener {
    public static final String KEY_SWITCHING_PLAYERS = "switching_players";

    private static final String STATE_SUFFIX =
            "org.schabi.newpipe.fragments.detail.VideoDetailFragment$$StateSaver";

    private static final float MAX_OVERLAY_ALPHA = 0.9f;
    private static final float MAX_PLAYER_HEIGHT = 0.7f;

    public static final String ACTION_SHOW_MAIN_PLAYER =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_SHOW_MAIN_PLAYER";
    public static final String ACTION_HIDE_MAIN_PLAYER =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_HIDE_MAIN_PLAYER";
    public static final String ACTION_PLAYER_STARTED =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_PLAYER_STARTED";
    public static final String ACTION_VIDEO_FRAGMENT_RESUMED =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_VIDEO_FRAGMENT_RESUMED";
    public static final String ACTION_VIDEO_FRAGMENT_STOPPED =
            App.PACKAGE_NAME + ".VideoDetailFragment.ACTION_VIDEO_FRAGMENT_STOPPED";

    private final DetailPagerScrollController pagerScroll =
            new DetailPagerScrollController(this);
    private FragmentVideoDetailBinding binding;
    private StreamDetailHeader detailHeader;
    private final Handler detailRenderHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private Runnable pendingDetailRender;
    private long detailRenderGeneration;

    private DetailContentCoordinator content;

    protected int serviceId = Constants.NO_SERVICE_ID;
    @NonNull
    protected String title = "";
    @Nullable
    protected String url = null;
    @Nullable
    protected PlayQueue playQueue = null;
    int bottomSheetState = BottomSheetBehavior.STATE_EXPANDED;
    int lastStableBottomSheetState = BottomSheetBehavior.STATE_EXPANDED;
    protected boolean autoPlayEnabled = true;

    @Override
    protected void saveFragmentState(@NonNull final Bundle state) {
        super.saveFragmentState(state);
        state.putBoolean("autoPlayEnabled" + STATE_SUFFIX, autoPlayEnabled);
        state.putInt("bottomSheetState" + STATE_SUFFIX, bottomSheetState);
        state.putInt("lastStableBottomSheetState" + STATE_SUFFIX, lastStableBottomSheetState);
        state.putInt("serviceId" + STATE_SUFFIX, serviceId);
        state.putString("title" + STATE_SUFFIX, title);
        state.putString("url" + STATE_SUFFIX, url);
    }

    @Override
    protected void restoreFragmentState(@NonNull final Bundle state) {
        super.restoreFragmentState(state);
        if (state.containsKey("autoPlayEnabled" + STATE_SUFFIX)) {
            autoPlayEnabled = state.getBoolean("autoPlayEnabled" + STATE_SUFFIX);
        }
        if (state.containsKey("bottomSheetState" + STATE_SUFFIX)) {
            bottomSheetState = state.getInt("bottomSheetState" + STATE_SUFFIX);
        }
        if (state.containsKey("lastStableBottomSheetState" + STATE_SUFFIX)) {
            lastStableBottomSheetState = state.getInt("lastStableBottomSheetState" + STATE_SUFFIX);
        }
        if (state.containsKey("serviceId" + STATE_SUFFIX)) {
            serviceId = state.getInt("serviceId" + STATE_SUFFIX);
        }
        if (state.containsKey("title" + STATE_SUFFIX)) {
            title = state.getString("title" + STATE_SUFFIX);
        }
        if (state.containsKey("url" + STATE_SUFFIX)) {
            url = state.getString("url" + STATE_SUFFIX);
        }
    }

    @Nullable
    private StreamInfo currentInfo = null;
    private Disposable currentWorker;
    @Nullable
    private Disposable dislikeWorker;
    @NonNull
    private final CompositeDisposable disposables = new CompositeDisposable();
    @Nullable
    private Disposable positionSubscriber = null;
    @Nullable
    private Disposable playQueueBroadcastSubscriber = null;

    private BottomSheetBehavior<FrameLayout> bottomSheetBehavior;
    private BottomSheetBehavior.BottomSheetCallback bottomSheetCallback;
    @Nullable
    private View backPreviewSheet;
    private float backPreviewStartTranslation;
    private float backPreviewStartOverlayAlpha;
    private int backPreviewDistance;
    private int miniPlayerBottomInset = 0;
    private BroadcastReceiver broadcastReceiver;

    /*//////////////////////////////////////////////////////////////////////////
    // Views
    //////////////////////////////////////////////////////////////////////////*/

    private ContentObserver settingsContentObserver;
    @Nullable
    private PlayerService playerService;
    private Player player;
    private final PlayerHolder playerHolder = PlayerHolder.getInstance();

    /*//////////////////////////////////////////////////////////////////////////
    // Service management
    //////////////////////////////////////////////////////////////////////////*/
    @Override
    public void onServiceConnected(@NonNull final PlayerService connectedPlayerService) {
        playerService = connectedPlayerService;
    }

    @Override
    public void onPlayerConnected(@NonNull final Player connectedPlayer,
                                  final boolean playAfterConnect) {
        player = connectedPlayer;

        // It will do nothing if the player is not in fullscreen mode
        hideSystemUiIfNeeded();

        final Optional<MainPlayerUi> playerUi = player.UIs().get(MainPlayerUi.class);
        if (!player.videoPlayerSelected() && !playAfterConnect) {
            return;
        }

        if (DeviceUtils.isLandscape(requireContext())) {
            // If the video is playing but orientation changed
            // let's make the video in fullscreen again
            checkLandscape();
        } else if (playerUi.map(ui -> DetailOrientation.leavesFullscreenInPortrait(
                ui.isFullscreen(), ui.isVerticalVideo(), DeviceUtils.isTablet(activity)))
                .orElse(false)) {
            // Device is in portrait orientation after rotation but UI is in fullscreen.
            // Return back to non-fullscreen state
            playerUi.ifPresent(MainPlayerUi::toggleFullscreen);
        }

        if (playAfterConnect
                || (currentInfo != null
                && isAutoplayEnabled()
                && playerUi.isEmpty())) {
            autoPlayEnabled = true; // forcefully start playing
            openVideoPlayerAutoFullscreen();
        }
        updateOverlayPlayQueueButtonVisibility();
    }

    @Override
    public void onPlayerDisconnected() {
        player = null;
        // the binding could be null at this point, if the app is finishing
        if (binding != null) {
            restoreDefaultBrightness();
        }
    }

    @Override
    public void onServiceDisconnected() {
        playerService = null;
    }


    /*////////////////////////////////////////////////////////////////////////*/

    public static VideoDetailFragment getInstance(final int serviceId,
                                                  @Nullable final String url,
                                                  @NonNull final String name,
                                                  @Nullable final PlayQueue queue) {
        final VideoDetailFragment instance = new VideoDetailFragment();
        instance.setInitialData(serviceId, url, name, queue);
        return instance;
    }

    public static VideoDetailFragment getInstanceInCollapsedState() {
        final VideoDetailFragment instance = new VideoDetailFragment();
        instance.updateBottomSheetState(BottomSheetBehavior.STATE_COLLAPSED);
        return instance;
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Fragment's Lifecycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        content = new DetailContentCoordinator(this);

        setupBroadcastReceiver();

        settingsContentObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(final boolean selfChange) {
                if (activity != null && !globalScreenOrientationLocked(activity)) {
                    activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                }
            }
        };
        activity.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false,
                settingsContentObserver);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, final ViewGroup container,
                             final Bundle savedInstanceState) {
        binding = FragmentVideoDetailBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull final View rootView, final Bundle savedInstanceState) {
        super.onViewCreated(rootView, savedInstanceState);
        pagerScroll.attach(binding);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        restoreDefaultBrightness();
        content.saveSelection();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (DEBUG) {
            Log.d(TAG, "onResume() called");
        }

        activity.sendBroadcast(new Intent(ACTION_VIDEO_FRAGMENT_RESUMED)
                .setPackage(activity.getPackageName()));

        updateOverlayPlayQueueButtonVisibility();

        setupBrightness();

        content.refreshSettings(serviceId, url, title, currentInfo, isFullscreen());

        // Check if it was loading when the fragment was stopped/paused
        if (wasLoading.getAndSet(false) && !wasCleared()) {
            startLoading(false);
        }
    }

    @Override
    public void onStop() {
        super.onStop();

        if (!activity.isChangingConfigurations()) {
            activity.sendBroadcast(new Intent(ACTION_VIDEO_FRAGMENT_STOPPED)
                    .setPackage(activity.getPackageName()));
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        // Stop the service when user leaves the app with double back press
        // if video player is selected. Otherwise unbind
        if (activity.isFinishing() && isPlayerAvailable() && player.videoPlayerSelected()
                && !player.getCasting().isActive()) {
            playerHolder.stopService();
        } else {
            playerHolder.setListener(null);
        }

        content.destroy();
        activity.unregisterReceiver(broadcastReceiver);
        activity.getContentResolver().unregisterContentObserver(settingsContentObserver);

        if (positionSubscriber != null) {
            positionSubscriber.dispose();
        }
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        if (playQueueBroadcastSubscriber != null) {
            playQueueBroadcastSubscriber.dispose();
        }
        disposables.clear();
        positionSubscriber = null;
        currentWorker = null;
        bottomSheetBehavior.removeBottomSheetCallback(bottomSheetCallback);

        if (activity.isFinishing()) {
            playQueue = null;
            currentInfo = null;
            STACK.clear();
        }
    }

    @Override
    public void onDestroyView() {
        cancelBackPreview();
        cancelPendingDetailRender();
        super.onDestroyView();
        pagerScroll.detach();
        disposeDislikeWorker();
        content.detach();
        if (detailHeader != null) {
            detailHeader.dispose();
            detailHeader = null;
        }
        binding = null;
    }

    @Override
    public void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        switch (requestCode) {
            case ReCaptchaActivity.RECAPTCHA_REQUEST:
                if (resultCode == Activity.RESULT_OK) {
                    NavigationHelper.openVideoDetailFragment(requireContext(), getFM(),
                            serviceId, url, title, null, false);
                } else {
                    Log.e(TAG, "ReCaptcha failed");
                }
                break;
            default:
                Log.e(TAG, "Request code from activity not supported [" + requestCode + "]");
                break;
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // OnClick
    //////////////////////////////////////////////////////////////////////////*/

    private void setOnClickListeners() {
        binding.detailThumbnailRootLayout.setOnClickListener(v -> {
            autoPlayEnabled = true; // forcefully start playing
            // Capture the owned playback position before reopening the player.
            if (isPlayerAvailable()) {
                player.setRecovery();
            }
            openVideoPlayerAutoFullscreen();
        });

        final View.OnClickListener overlayListener = v ->
                changePlayerPresentation(PresentationEvent.RESTORE);
        binding.overlayThumbnail.setOnClickListener(overlayListener);
        binding.overlayVideoSlot.setOnClickListener(overlayListener);
        binding.playbackDragHandle.setOnClickListener(v ->
                changePlayerPresentation(PresentationEvent.MINIMIZE));
        addMiniPlayerSwipeToClose(binding.overlayThumbnail);
        addMiniPlayerSwipeToClose(binding.overlayVideoSlot);
        addMiniPlayerSwipeToClose(binding.overlayMetadataLayout);
        binding.overlayMetadataLayout.setOnClickListener(overlayListener);
        binding.overlayButtonsLayout.setOnClickListener(overlayListener);
        binding.overlayCloseButton.setOnClickListener(v ->
                changePlayerPresentation(PresentationEvent.CLOSE));
        binding.overlayPlayQueueButton.setOnClickListener(v -> openPlayQueue(requireContext()));
        binding.overlayPlayPauseButton.setOnClickListener(v -> {
            if (playerIsNotStopped()) {
                player.playPause();
                player.UIs().get(VideoPlayerUi.class).ifPresent(ui -> ui.hideControls(0, 0));
                showSystemUi();
            } else {
                autoPlayEnabled = true; // forcefully start playing
                openVideoPlayer(false);
            }

            setOverlayPlayPauseImage(isPlayerAvailable() && player.isPlaying());
        });
    }

    private void setOnLongClickListeners() {
        final View.OnLongClickListener overlayListener = makeOnLongClickListener(info ->
                openChannel(info.getUploaderUrl(), info.getUploaderName()));
        binding.overlayThumbnail.setOnLongClickListener(overlayListener);
        binding.overlayMetadataLayout.setOnLongClickListener(overlayListener);
    }

    private View.OnLongClickListener makeOnLongClickListener(final Consumer<StreamInfo> consumer) {
        return v -> {
            if (isLoading.get() || currentInfo == null) {
                return false;
            }
            consumer.accept(currentInfo);
            return true;
        };
    }

    private void openChannel(final String subChannelUrl, final String subChannelName) {
        try {
            NavigationHelper.openChannelFragment(getFM(), currentInfo.getServiceId(),
                    subChannelUrl, subChannelName);
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Opening channel fragment", e);
        }
    }

    private void onDetailAction(final DetailAction action) {
        final StreamInfo info = currentInfo;
        if (isLoading.get() || info == null || detailHeader == null) {
            return;
        }
        switch (action) {
            case TOGGLE_TITLE:
                detailHeader.toggleTitle();
                break;
            case TOGGLE_DETAILS:
                if (pagerScroll.scrollsBelowPlayer()) {
                    detailHeader.toggleDetails();
                    pagerScroll.onDetailHeightChanged();
                } else {
                    detailHeader.toggleTitle();
                }
                break;
            case COPY_TITLE:
                ShareUtils.copyToClipboard(requireContext(), title);
                break;
            case OPEN_CHANNEL:
                if (!isEmpty(info.getSubChannelUrl())) {
                    openChannel(info.getSubChannelUrl(), info.getSubChannelName());
                } else if (!isEmpty(info.getUploaderUrl())) {
                    openChannel(info.getUploaderUrl(), info.getUploaderName());
                }
                break;
            case OPEN_PARENT_CHANNEL:
                if (!isEmpty(info.getSubChannelUrl()) && !isEmpty(info.getUploaderUrl())) {
                    openChannel(info.getUploaderUrl(), info.getUploaderName());
                }
                break;
            case PLAYLIST:
                appendToPlaylist(info);
                break;
            case AUDIO:
                openBackgroundPlayer(false);
                break;
            case POPUP:
                openPopupPlayer(false);
                break;
            case DOWNLOAD:
                openDownloadDialog();
                break;
            case SHARE:
                ShareUtils.shareText(requireContext(), info.getName(), info.getUrl(),
                        info.getThumbnails(), getViewLifecycleOwner(),
                        () -> currentInfo == info && binding != null);
                break;
            case BROWSER:
                ShareUtils.openUrlInBrowser(requireContext(), info.getUrl());
                break;
            case KODI:
                KoreUtils.playWithKore(requireContext(), Uri.parse(info.getUrl()));
                break;
            case CRASH:
                if (DEBUG) {
                    VideoDetailPlayerCrasher.onCrashThePlayer(requireContext(), player);
                }
                break;
            default:
                break;
        }
    }

    private void appendToPlaylist(final StreamInfo info) {
        if (getFM() == null) {
            return;
        }
        final Fragment fragment = getParentFragmentManager().findFragmentById(R.id.fragment_holder);
        // Commit previous pending changes to database.
        if (fragment instanceof LocalPlaylistFragment) {
            ((LocalPlaylistFragment) fragment).saveImmediate();
        } else if (fragment instanceof MainFragment) {
            ((MainFragment) fragment).commitPlaylistTabs();
        }
        disposables.add(PlaylistDialog.createCorrespondingDialog(requireContext(),
                List.of(new StreamEntity(info)),
                dialog -> dialog.show(getParentFragmentManager(), TAG)));
    }

    private void onDetailLongAction(final DetailAction action) {
        if (isLoading.get() || currentInfo == null) {
            return;
        }
        switch (action) {
            case AUDIO:
                openBackgroundPlayer(true);
                break;
            case POPUP:
                openPopupPlayer(true);
                break;
            case DOWNLOAD:
                NavigationHelper.openDownloads(activity);
                break;
            default:
                break;
        }
    }

    void setDetailScrollMode(final boolean scrollOnlyBelowPlayer) {
        if (detailHeader != null) {
            detailHeader.setScrollOnlyBelowPlayer(scrollOnlyBelowPlayer);
        }
    }

    private void showAppendTip() {
        if (binding != null && PlayButtonHelper.shouldShowHoldToAppendTip(activity)) {
            final View hint = binding.touchAppendDetail;
            animate(hint, true, 250, AnimationType.ALPHA, 0, () ->
                    animate(hint, false, 1500, AnimationType.ALPHA, 1000));
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    @Override // called from onViewCreated in {@link BaseFragment#onViewCreated}
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);

        content.attach(binding);

        applyDetailContentInsets();

        binding.detailThumbnailRootLayout.requestFocus();

        detailHeader = new StreamDetailHeader(binding.detailTitleRootLayout,
                this::onDetailAction, this::onDetailLongAction, this::showAppendTip);
        detailHeader.setTitle(title == null ? "" : title);
        accommodateForDesktopMode();
    }

    private void applyDetailContentInsets() {
        final int contentPaddingLeft = binding.detailMainContent.getPaddingLeft();
        final int contentPaddingTop = binding.detailMainContent.getPaddingTop();
        final int contentPaddingRight = binding.detailMainContent.getPaddingRight();
        final int contentPaddingBottom = binding.detailMainContent.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (view, windowInsets) -> {
            final var statusBars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.statusBars());
            final var displayCutout = windowInsets.getInsets(
                    WindowInsetsCompat.Type.displayCutout());
            final var navigationBars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.navigationBars());
            final boolean statusBarsVisible = windowInsets.isVisible(
                    WindowInsetsCompat.Type.statusBars());
            updateMiniPlayerInsets(windowInsets, displayCutout);
            final boolean useSafeInsets = !isFullscreen()
                    || (activity != null && DeviceUtils.isInMultiWindow(activity));
            binding.detailMainContent.setPadding(
                    contentPaddingLeft + (useSafeInsets ? Math.max(navigationBars.left,
                            statusBarsVisible ? displayCutout.left : 0) : 0),
                    contentPaddingTop + (useSafeInsets ? Math.max(statusBars.top,
                            statusBarsVisible ? displayCutout.top : 0) : 0),
                    contentPaddingRight + (useSafeInsets ? Math.max(navigationBars.right,
                            statusBarsVisible ? displayCutout.right : 0) : 0),
                    contentPaddingBottom + (useSafeInsets ? navigationBars.bottom : 0));
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(binding.getRoot());
    }

    @Override
    protected void initListeners() {
        super.initListeners();

        // Workaround for #5600
        // Forcefully catch click events uncaught by children because otherwise
        // they will be caught by underlying view and "click through" will happen
        binding.getRoot().setOnClickListener(v -> { });
        binding.getRoot().setOnLongClickListener(v -> true);

        setOnClickListeners();
        setOnLongClickListeners();

        setupBottomPlayer();
        if (!playerHolder.isBound()) {
            setHeightThumbnail();
        } else {
            playerHolder.startService(false, this);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // OwnStack
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * Stack that contains the "navigation history".<br>
     * The peek is the current video.
     */
    private static final DetailStack STACK = new DetailStack();

    @Override
    public boolean onKeyDown(final int keyCode) {
        return isPlayerAvailable()
                && player.UIs().get(VideoPlayerUi.class)
                .map(playerUi -> playerUi.onKeyDown(keyCode)).orElse(false);
    }

    @Override
    public boolean onBackPressed() {
        final Optional<MainPlayerUi> playerUi = playerWithOpenItemsList();
        if (playerUi.isPresent()) {
            playerUi.get().closeItemsList();
            return true;
        }
        if (pagerScroll.onBackPressed()) {
            return true;
        }

        if (DEBUG) {
            Log.d(TAG, "onBackPressed() called");
        }

        // If we are in fullscreen mode just exit from it via first back press
        if (isFullscreen()) {
            if (!DeviceUtils.isTablet(activity) && !player.getCasting().isActive()) {
                player.pause();
            }
            restoreDefaultOrientation();
            setAutoPlay(false);
            return true;
        }

        // If we have something in history of played items we replay it here
        if (isPlayerAvailable()
                && player.getPlayQueue() != null
                && player.videoPlayerSelected()
                && player.getPlayQueue().previous()) {
            return true; // no code here, as previous() was used in the if
        }

        // Remove top and get stack item from the new top
        final StackItem previous = STACK.goBack();
        // That means that we are on the start of the stack,
        if (previous == null) {
            restoreDefaultOrientation();
            return false; // let MainActivity handle the onBack (e.g. to minimize the mini player)
        }

        setupFromHistoryItem(previous);

        return true;
    }

    private Optional<MainPlayerUi> playerWithOpenItemsList() {
        return Optional.ofNullable(player)
                .flatMap(active -> active.UIs().get(MainPlayerUi.class))
                .filter(MainPlayerUi::isAnyListViewOpen);
    }

    private boolean canPreviewMinimize() {
        return binding != null && bottomSheetBehavior != null
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED
                && playerWithOpenItemsList().isEmpty() && !pagerScroll.hasBackHistory()
                && !isFullscreen()
                && !STACK.hasPrevious()
                && (!isPlayerAvailable() || !player.videoPlayerSelected()
                || player.getPlayQueue() == null || !player.getPlayQueue().hasPrevious());
    }

    public boolean startBackPreview(@NonNull final View sheet) {
        if (!canPreviewMinimize() || !(sheet.getParent() instanceof View parent)) {
            return false;
        }
        final int distance = parent.getHeight() - bottomSheetBehavior.getPeekHeight()
                - sheet.getTop();
        if (distance <= 0) {
            return false;
        }
        backPreviewSheet = sheet;
        backPreviewDistance = distance;
        backPreviewStartTranslation = sheet.getTranslationY();
        backPreviewStartOverlayAlpha = binding.overlayLayout.getAlpha();
        return true;
    }

    public void updateBackPreview(final float progress) {
        if (backPreviewSheet == null) {
            return;
        }
        if (!canPreviewMinimize()) {
            cancelBackPreview();
            return;
        }
        backPreviewSheet.setTranslationY(backPreviewStartTranslation + backPreviewDistance
                * progress);
        binding.overlayLayout.setAlpha(backPreviewStartOverlayAlpha
                + (MAX_OVERLAY_ALPHA - backPreviewStartOverlayAlpha) * progress);
    }

    public void cancelBackPreview() {
        if (backPreviewSheet != null) {
            backPreviewSheet.setTranslationY(backPreviewStartTranslation);
            binding.overlayLayout.setAlpha(backPreviewStartOverlayAlpha);
            backPreviewSheet = null;
        }
    }

    public boolean commitBackPreview() {
        final View sheet = backPreviewSheet;
        final boolean minimize = sheet != null && canPreviewMinimize();
        final int offset = minimize
                ? Math.round(sheet.getTranslationY() - backPreviewStartTranslation) : 0;
        cancelBackPreview();
        if (!minimize) {
            return false;
        }
        // Start the normal bottom-sheet settling animation at the gesture's visual position.
        sheet.offsetTopAndBottom(offset);
        restoreDefaultOrientation();
        changePlayerPresentation(PresentationEvent.MINIMIZE);
        return true;
    }

    private void setupFromHistoryItem(final StackItem item) {
        setAutoPlay(false);
        hideMainPlayerOnLoadingNewStream();

        setInitialData(item.getServiceId(), item.getUrl(),
                item.getTitle() == null ? "" : item.getTitle(), item.getPlayQueue());
        startLoading(false);

        // Maybe an item was deleted in background activity
        if (item.getPlayQueue().getItem() == null) {
            return;
        }

        final PlayQueueItem playQueueItem = item.getPlayQueue().getItem();
        // Update title, url, uploader from the last item in the stack (it's current now)
        final boolean isPlayerStopped = !isPlayerAvailable() || player.isStopped();
        if (playQueueItem != null && isPlayerStopped) {
            updateOverlayData(playQueueItem.getTitle(),
                    playQueueItem.getUploader(), playQueueItem.getThumbnails());
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Info loading and handling
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void doInitialLoadLogic() {
        if (wasCleared()) {
            return;
        }

        if (currentInfo == null) {
            prepareAndLoadInfo();
        } else {
            prepareAndHandleInfoIfNeededAfterDelay(currentInfo, false, 50);
        }
    }

    public void selectAndLoadVideo(final int newServiceId,
                                   @Nullable final String newUrl,
                                   @NonNull final String newTitle,
                                   @Nullable final PlayQueue newQueue) {
        if (isPlayerAvailable() && newQueue != null && playQueue != null
                && playQueue.getItem() != null && !playQueue.getItem().getUrl().equals(newUrl)) {
            // Preloading can be disabled since playback is surely being replaced.
            player.disablePreloadingOfCurrentTrack();
        }

        setInitialData(newServiceId, newUrl, newTitle, newQueue);
        startLoading(false, true);
    }

    private void prepareAndHandleInfoIfNeededAfterDelay(final StreamInfo info,
                                                        final boolean scrollToTop,
                                                        final long delay) {
        cancelPendingDetailRender();
        final FragmentVideoDetailBinding targetBinding = binding;
        final long generation = detailRenderGeneration;
        if (targetBinding == null) {
            return;
        }
        pendingDetailRender = () -> {
            if (generation != detailRenderGeneration || binding != targetBinding
                    || activity == null || currentInfo != info) {
                return;
            }
            pendingDetailRender = null;
            prepareAndHandleInfo(info, scrollToTop);
        };
        detailRenderHandler.postDelayed(pendingDetailRender, delay);
    }

    private void cancelPendingDetailRender() {
        detailRenderGeneration++;
        if (pendingDetailRender != null) {
            detailRenderHandler.removeCallbacks(pendingDetailRender);
            pendingDetailRender = null;
        }
    }

    private void prepareAndHandleInfo(final StreamInfo info, final boolean scrollToTop) {
        if (DEBUG) {
            Log.d(TAG, "prepareAndHandleInfo() called with: "
                    + "info = [" + info + "], scrollToTop = [" + scrollToTop + "]");
        }

        showLoading();
        content.initTabs(serviceId, url, title);

        if (scrollToTop) {
            scrollToTop();
        }
        handleResult(info);

    }

    protected void prepareAndLoadInfo() {
        scrollToTop();
        startLoading(false);
    }

    @Override
    public void startLoading(final boolean forceLoad) {
        startLoading(forceLoad, STACK.isEmpty());
    }

    private void startLoading(final boolean forceLoad, final boolean addToBackStack) {
        cancelPendingDetailRender();
        super.startLoading(forceLoad);

        content.initTabs(serviceId, url, title);
        currentInfo = null;
        disposeDislikeWorker();
        if (currentWorker != null) {
            currentWorker.dispose();
        }

        runWorker(forceLoad, addToBackStack);
    }

    private void runWorker(final boolean forceLoad, final boolean addToBackStack) {
        final SharedPreferences prefs = SettingsPreferences.get(activity);
        currentWorker = ExtractorHelper.getStreamInfo(serviceId, url, forceLoad)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    isLoading.set(false);
                    hideMainPlayerOnLoadingNewStream();
                    if (result.getAgeLimit() != NO_AGE_LIMIT && !prefs.getBoolean(
                            getString(R.string.show_age_restricted_content), false)) {
                        hideAgeRestrictedContent();
                    } else {
                        handleResult(result);
                                        if (addToBackStack) {
                            if (playQueue == null) {
                                playQueue = new SinglePlayQueue(result);
                            }
                            STACK.onStreamLoaded(serviceId, url, title, playQueue);
                        }

                        if (isAutoplayEnabled()) {
                            openVideoPlayerAutoFullscreen();
                        }
                    }
                }, throwable -> showError(new ErrorInfo(throwable, UserAction.REQUESTED_STREAM,
                        url == null ? "no url" : url, serviceId, url)));
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Tabs
    //////////////////////////////////////////////////////////////////////////*/

    public void scrollToTop() {
        content.scrollToTop();
    }

    public void scrollToComment(final CommentsInfoItem comment) {
        content.scrollToComment(comment);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Play Utils
    //////////////////////////////////////////////////////////////////////////*/

    private void toggleFullscreenIfInFullscreenMode() {
        // If a user watched video inside fullscreen mode and than chose another player
        // return to non-fullscreen mode
        if (isPlayerAvailable()) {
            player.UIs().get(MainPlayerUi.class).ifPresent(playerUi -> {
                if (playerUi.isFullscreen()) {
                    playerUi.toggleFullscreen();
                }
            });
        }
    }

    private void openBackgroundPlayer(final boolean append) {
        final boolean useExternalAudioPlayer = SettingsPreferences.get(activity)
                .getBoolean(activity.getString(R.string.use_external_audio_player_key), false);

        toggleFullscreenIfInFullscreenMode();

        if (isPlayerAvailable()) {
            // Capture the owned playback position before switching player modes.
            player.setRecovery();
        }

        if (useExternalAudioPlayer) {
            ExternalStreamDialog.showAudio(activity, currentInfo, url,
                    stream -> startOnExternalPlayer(activity, currentInfo, stream));
        } else {
            openNormalBackgroundPlayer(append);
        }
    }

    private void openPopupPlayer(final boolean append) {
        // See UI changes while remote playQueue changes
        if (!isPlayerAvailable()) {
            playerHolder.startService(false, this);
        } else {
            // Capture the owned playback position before switching player modes.
            player.setRecovery();
        }

        toggleFullscreenIfInFullscreenMode();

        final PlayQueue queue = setupPlayQueueForIntent(append);
        if (append) { //resumePlayback: false
            NavigationHelper.enqueueOnPlayer(activity, queue, PlayerType.POPUP);
        } else {
            replaceQueueIfUserConfirms(() -> NavigationHelper
                    .playInMiniPlayer(activity, queue, true,
                            isPlayerAvailable() && queue == player.getPlayQueue()));
        }
    }

    /**
     * Opens the video player, in fullscreen if needed. In order to open fullscreen, the activity
     * is toggled to landscape orientation (which will then cause fullscreen mode).
     *
     * @param directlyFullscreenIfApplicable whether to open fullscreen if we are not already
     *                                       in landscape and screen orientation is locked
     */
    public void openVideoPlayer(final boolean directlyFullscreenIfApplicable) {
        if (DetailOrientation.rotatesToOpenFullscreen(directlyFullscreenIfApplicable,
                DeviceUtils.isLandscape(requireContext()),
                PlayerHelper.globalScreenOrientationLocked(requireContext()))) {
            // Make sure the bottom sheet turns out expanded. When this code kicks in the bottom
            // sheet could not have fully expanded yet, and thus be in the STATE_SETTLING state.
            // When the activity is rotated, and its state is saved and then restored, the bottom
            // sheet would forget what it was doing, since even if STATE_SETTLING is restored, it
            // doesn't tell which state it was settling to, and thus the bottom sheet settles to
            // STATE_COLLAPSED. This can be solved by manually setting the state that will be
            // restored (i.e. bottomSheetState) to STATE_EXPANDED.
            updateBottomSheetState(BottomSheetBehavior.STATE_EXPANDED);
            // toggle landscape in order to open directly in fullscreen
            onScreenRotationButtonClicked();
        }

        if (SettingsPreferences.get(activity)
                .getBoolean(this.getString(R.string.use_external_video_player_key), false)) {
            ExternalStreamDialog.showVideo(activity, currentInfo, url,
                    stream -> startOnExternalPlayer(activity, currentInfo, stream));
        } else {
            replaceQueueIfUserConfirms(this::openMainPlayer);
        }
    }

    /**
     * If the option to start directly fullscreen is enabled, calls
     * {@link #openVideoPlayer(boolean)} with {@code directlyFullscreenIfApplicable = true}, so that
     * if the user is not already in landscape and he has screen orientation locked the activity
     * rotates and fullscreen starts. Otherwise, if the option to start directly fullscreen is
     * disabled, calls {@link #openVideoPlayer(boolean)} with {@code directlyFullscreenIfApplicable
     * = false}, hence preventing it from going directly fullscreen.
     */
    public void openVideoPlayerAutoFullscreen() {
        openVideoPlayer(PlayerHelper.isStartMainPlayerFullscreenEnabled(requireContext()));
    }

    private void openNormalBackgroundPlayer(final boolean append) {
        // See UI changes while remote playQueue changes
        if (!isPlayerAvailable()) {
            playerHolder.startService(false, this);
        }

        final PlayQueue queue = setupPlayQueueForIntent(append);
        if (append) {
            NavigationHelper.enqueueOnPlayer(activity, queue, PlayerType.AUDIO);
        } else {
            replaceQueueIfUserConfirms(() -> NavigationHelper
                    .playOnBackgroundPlayer(activity, queue, true,
                            isPlayerAvailable() && queue == player.getPlayQueue()));
        }
    }

    private void openMainPlayer() {
        if (!isPlayerServiceAvailable()) {
            playerHolder.startService(autoPlayEnabled, this);
            return;
        }
        if (currentInfo == null) {
            return;
        }

        final PlayQueue queue = setupPlayQueueForIntent(false);
        tryAddVideoPlayerView();

        final Context context = requireContext();
        final Intent playerIntent =
                NavigationHelper.getPlayerIntent(context, PlayerService.class, queue,
                                PlayerIntentType.AllOthers,
                                isPlayerAvailable() && queue == player.getPlayQueue())
                        .putExtra(Player.PLAY_WHEN_READY, autoPlayEnabled)
                        .putExtra(Player.RESUME_PLAYBACK, true);
        activity.startForegroundService(playerIntent);
    }

    /**
     * When the video detail fragment is already showing details for a video and the user opens a
     * new one, the video detail fragment changes all of its old data to the new stream, so if there
     * is a video player currently open it should be hidden. This method does exactly that. If
     * autoplay is enabled, the underlying player is not stopped completely, since it is going to
     * be reused in a few milliseconds and the flickering would be annoying.
     */
    private void hideMainPlayerOnLoadingNewStream() {
        final var root = getRoot();
        if (!isPlayerServiceAvailable() || root.isEmpty() || !player.videoPlayerSelected()) {
            return;
        }

        removeVideoPlayerView();
        if (player.getCasting().isActive()) {
            root.ifPresent(view -> view.setVisibility(View.GONE));
            return;
        }
        if (isAutoplayEnabled()) {
            playerService.stopForImmediateReusing();
            root.ifPresent(view -> view.setVisibility(View.GONE));
        } else {
            playerHolder.stopService();
        }
    }

    private PlayQueue setupPlayQueueForIntent(final boolean append) {
        if (append) {
            return new SinglePlayQueue(currentInfo);
        }

        PlayQueue queue = playQueue;
        // Size can be 0 because queue removes bad stream automatically when error occurs
        if (queue == null || queue.isEmpty()) {
            queue = new SinglePlayQueue(currentInfo);
        }

        return queue;
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    public void setAutoPlay(final boolean autoPlay) {
        this.autoPlayEnabled = autoPlay;
    }

    private void startOnExternalPlayer(@NonNull final Context context,
                                       @NonNull final StreamInfo info,
                                       @NonNull final Stream selectedStream) {
        NavigationHelper.playOnExternalPlayer(context, currentInfo.getName(),
                currentInfo.getSubChannelName(), selectedStream);

        final HistoryRecordManager recordManager = new HistoryRecordManager(requireContext());
        disposables.add(recordManager.onViewed(info).onErrorComplete()
                .subscribe(
                        ignored -> { /* successful */ },
                        error -> showSnackBarError(
                                new ErrorInfo(
                                        error,
                                        UserAction.PLAY_STREAM,
                                        "Got an error when modifying history on viewed"
                                )
                        )
                ));
    }

    private boolean isExternalPlayerEnabled() {
        return SettingsPreferences.get(requireContext())
                .getBoolean(getString(R.string.use_external_video_player_key), false);
    }

    // This method overrides default behaviour when setAutoPlay() is called.
    // Don't auto play if the user selected an external player or disabled it in settings
    private boolean isAutoplayEnabled() {
        return autoPlayEnabled
                && !isExternalPlayerEnabled()
                && (!isPlayerAvailable() || player.videoPlayerSelected())
                && bottomSheetState != BottomSheetBehavior.STATE_HIDDEN
                && PlayerHelper.isAutoplayAllowedByUser(requireContext());
    }

    private void tryAddVideoPlayerView() {
        if (isPlayerAvailable() && getView() != null) {
            // Setup the surface view height, so that it fits the video correctly; this is done also
            // here, and not only in the Handler, to avoid a choppy fullscreen rotation animation.
            setHeightThumbnail();
        }

        // do all the null checks in the posted lambda, too, since the player, the binding and the
        // view could be set or unset before the lambda gets executed on the next main thread cycle
        new Handler(Looper.getMainLooper()).post(() -> {
            if (!isPlayerAvailable() || getView() == null) {
                return;
            }

            // setup the surface view height, so that it fits the video correctly
            setHeightThumbnail();

            player.UIs().get(MainPlayerUi.class).ifPresent(playerUi -> {
                // sometimes binding would be null here, even though getView() != null above u.u
                if (binding != null && !(activity instanceof MainActivity main
                        && main.ownsPipVideoSlot())) {
                    attachInlinePlayer(playerUi);
                }
            });
        });
    }

    private void attachInlinePlayer(final MainPlayerUi ui) {
        final boolean miniVideo = lastStableBottomSheetState == BottomSheetBehavior.STATE_COLLAPSED
                && !player.getCasting().isActive() && player.isCurrentSourceSynchronized()
                && player.getExoPlayer().getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO);
        binding.overlayVideoSlot.setVisibility(miniVideo ? View.VISIBLE : View.GONE);
        binding.overlayThumbnail.setVisibility(miniVideo ? View.INVISIBLE : View.VISIBLE);
        binding.playbackDragStrip.setVisibility(
                lastStableBottomSheetState == BottomSheetBehavior.STATE_EXPANDED
                        ? View.VISIBLE : View.GONE);
        ui.setCompactVideoPresentation(miniVideo);
        if (miniVideo) {
            ui.attachTo(binding.overlayVideoSlot);
        } else {
            binding.playerPlaceholder.attach(ui);
        }
    }

    public void showMiniPlayback() {
        restoreDefaultOrientation();
        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
    }

    public void restoreExpandedPlayback() {
        if (isPlayerAvailable()) {
            changePlayerPresentation(PresentationEvent.RESTORE);
        }
    }

    private void changePlayerPresentation(final PresentationEvent event) {
        if (bottomSheetBehavior == null) {
            return;
        }
        final PlaybackPresentation current = switch (lastStableBottomSheetState) {
            case BottomSheetBehavior.STATE_HIDDEN -> PlaybackPresentation.CLOSED;
            case BottomSheetBehavior.STATE_COLLAPSED -> PlaybackPresentation.MINIMIZED;
            default -> PlaybackPresentation.MAXIMIZED;
        };
        final PlaybackPresentation next = PlaybackPresentationReducer.transition(current, event);
        if (current != next) {
            if (next == PlaybackPresentation.CLOSED) {
                bottomSheetBehavior.setHideable(true);
            }
            bottomSheetBehavior.setState(switch (next) {
                case MAXIMIZED -> BottomSheetBehavior.STATE_EXPANDED;
                case MINIMIZED -> BottomSheetBehavior.STATE_COLLAPSED;
                case CLOSED -> BottomSheetBehavior.STATE_HIDDEN;
            });
        }
    }

    private void addMiniPlayerSwipeToClose(final View target) {
        final int flingDistance = ViewConfiguration.get(target.getContext())
                .getScaledTouchSlop() * 4;
        target.setOnTouchListener(new View.OnTouchListener() {
            private float startX;
            private float startY;

            @Override
            public boolean onTouch(final View view, final MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    startX = event.getRawX();
                    startY = event.getRawY();
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                        && lastStableBottomSheetState == BottomSheetBehavior.STATE_COLLAPSED) {
                    final float horizontal = Math.abs(event.getRawX() - startX);
                    final float vertical = Math.abs(event.getRawY() - startY);
                    if (horizontal > Math.max(flingDistance, vertical)) {
                        view.setPressed(false);
                        changePlayerPresentation(PresentationEvent.CLOSE);
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private void removeVideoPlayerView() {
        makeDefaultHeightForVideoPlaceholder();
        if (binding != null) {
            binding.playbackDragStrip.setVisibility(View.GONE);
        }

        if (player != null && !(activity instanceof MainActivity main
                && main.ownsPipVideoSlot())) {
            player.UIs().get(VideoPlayerUi.class).ifPresent(VideoPlayerUi::removeViewFromParent);
        }
    }

    private void makeDefaultHeightForVideoPlaceholder() {
        if (getView() == null) {
            return;
        }

        binding.playerPlaceholder.getLayoutParams().height = FrameLayout.LayoutParams.MATCH_PARENT;
        binding.playerPlaceholder.requestLayout();
    }

    private final ViewTreeObserver.OnPreDrawListener preDrawListener =
            new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    final DisplayMetrics metrics = getResources().getDisplayMetrics();

                    if (getView() != null) {
                        final int height = (DeviceUtils.isInMultiWindow(activity)
                                ? requireView()
                                : activity.getWindow().getDecorView()).getHeight();
                        setHeightThumbnail(height, metrics);
                        getView().getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
                    }
                    return false;
                }
            };

    /**
     * Method which controls the size of thumbnail and the size of main player inside
     * a layout with thumbnail. It decides what height the player should have in both
     * screen orientations. It knows about multiWindow feature
     * and about videos with aspectRatio ZOOM (the height for them will be a bit higher,
     * {@link #MAX_PLAYER_HEIGHT})
     */
    private void setHeightThumbnail() {
        final DisplayMetrics metrics = getResources().getDisplayMetrics();
        final boolean isPortrait = metrics.heightPixels > metrics.widthPixels;
        requireView().getViewTreeObserver().removeOnPreDrawListener(preDrawListener);

        if (isFullscreen()) {
            final int height = (DeviceUtils.isInMultiWindow(activity)
                    ? requireView()
                    : activity.getWindow().getDecorView()).getHeight();
            // Height is zero when the view is not yet displayed like after orientation change
            if (height != 0) {
                setHeightThumbnail(height, metrics);
            } else {
                requireView().getViewTreeObserver().addOnPreDrawListener(preDrawListener);
            }
        } else {
            final int height = (int) (isPortrait
                    ? metrics.widthPixels / (16.0f / 9.0f)
                    : metrics.heightPixels / 2.0f);
            setHeightThumbnail(height, metrics);
        }
    }

    private void setHeightThumbnail(final int newHeight, final DisplayMetrics metrics) {
        final boolean fullscreen = isFullscreen();
        final int dragStripHeight = fullscreen
                && lastStableBottomSheetState == BottomSheetBehavior.STATE_EXPANDED
                ? getResources().getDimensionPixelSize(R.dimen.playback_drag_handle_height) : 0;
        final int videoHeight = Math.max(1, newHeight - dragStripHeight);
        binding.detailThumbnailImageView.setLayoutParams(
                new FrameLayout.LayoutParams(
                        RelativeLayout.LayoutParams.MATCH_PARENT, videoHeight));
        binding.detailThumbnailImageView.setMinimumHeight(videoHeight);
        if (isPlayerAvailable()) {
            final int maxHeight = (int) (metrics.heightPixels * MAX_PLAYER_HEIGHT);
            player.UIs().get(VideoPlayerUi.class).ifPresent(ui ->
                    ui.getBinding().surfaceView.setHeights(videoHeight,
                            fullscreen ? videoHeight : maxHeight));
        }
    }

    protected void setInitialData(final int newServiceId,
                                  @Nullable final String newUrl,
                                  @NonNull final String newTitle,
                                  @Nullable final PlayQueue newPlayQueue) {
        cancelPendingDetailRender();
        this.serviceId = newServiceId;
        this.url = newUrl;
        this.title = newTitle;
        this.playQueue = newPlayQueue;
    }

    private void setErrorImage(final int imageResource) {
        if (binding == null || activity == null) {
            return;
        }

        binding.detailThumbnailImageView.setImageDrawable(
                AppCompatResources.getDrawable(requireContext(), imageResource));
        animate(binding.detailThumbnailImageView, false, 0, AnimationType.ALPHA,
                0, () -> animate(binding.detailThumbnailImageView, true, 500));
    }

    @Override
    public void handleError() {
        super.handleError();
        if (detailHeader != null) {
            detailHeader.setLoading(false);
        }
        setErrorImage(R.drawable.not_available_monkey);

        if (binding.relatedItemsLayout != null) { // hide related streams for tablets
            binding.relatedItemsLayout.setVisibility(View.INVISIBLE);
        }

        // hide comments / related streams / description tabs
        binding.viewPager.setVisibility(View.GONE);
        binding.tabLayout.setVisibility(View.GONE);
    }

    private void hideAgeRestrictedContent() {
        showTextError(getString(R.string.restricted_video,
                getString(R.string.show_age_restricted_content_title)));
    }

    private void setupBroadcastReceiver() {
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context context, final Intent intent) {
                switch (intent.getAction()) {
                    case ACTION_SHOW_MAIN_PLAYER:
                        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                        break;
                    case ACTION_HIDE_MAIN_PLAYER:
                        changePlayerPresentation(PresentationEvent.CLOSE);
                        break;
                    case ACTION_PLAYER_STARTED:
                        // If the state is not hidden we don't need to show the mini player
                        if (bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_HIDDEN) {
                            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                        }
                        // Rebound to the service if it was closed via notification or mini player
                        if (!playerHolder.isBound()) {
                            playerHolder.startService(
                                    false, VideoDetailFragment.this);
                        }
                        break;
                }
            }
        };
        final IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(ACTION_SHOW_MAIN_PLAYER);
        intentFilter.addAction(ACTION_HIDE_MAIN_PLAYER);
        intentFilter.addAction(ACTION_PLAYER_STARTED);
        ContextCompat.registerReceiver(activity, broadcastReceiver, intentFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Orientation listener
    //////////////////////////////////////////////////////////////////////////*/

    private void restoreDefaultOrientation() {
        if (isPlayerAvailable() && player.videoPlayerSelected()) {
            toggleFullscreenIfInFullscreenMode();
        }

        // This will show systemUI and pause the player.
        // User can tap on Play button and video will be in fullscreen mode again
        // Note for tablet: trying to avoid orientation changes since it's not easy
        // to physically rotate the tablet every time
        if (activity != null && !DeviceUtils.isTablet(activity)) {
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void showLoading() {

        super.showLoading();

        detailHeader.reset(title == null ? "" : title);
        animate(binding.detailThumbnailPlayButton, false, 50);
        animate(binding.detailDurationView, false, 100);
        binding.detailPositionView.setVisibility(View.GONE);
        binding.positionView.setVisibility(View.GONE);
        content.updateRelatedVisibility(isFullscreen(), true);

        CoilUtils.dispose(binding.detailThumbnailImageView);
        CoilUtils.dispose(binding.overlayThumbnail);
        binding.detailThumbnailImageView.setImageDrawable(null);
    }

    @Override
    public void handleResult(@NonNull final StreamInfo info) {
        super.handleResult(info);

        disposeDislikeWorker();
        currentInfo = info;
        setInitialData(info.getServiceId(), info.getOriginalUrl(), info.getName(), playQueue);

        content.updateTabs(info, isFullscreen());

        animate(binding.detailThumbnailPlayButton, true, 200);
        detailHeader.setTitle(title == null ? "" : title);
        detailHeader.setLoading(false);

        if (info.getDislikeCount() == -1 && info.getLikeCount() != -1) {
            final Context applicationContext = requireContext().getApplicationContext();
            dislikeWorker = Single.fromCallable(() ->
                            ReturnYouTubeDislikeUtils.getDislikes(applicationContext, info))
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(dislikeCount -> {
                        info.setDislikeCount(dislikeCount);
                        if (dislikeCount >= 0 && currentInfo == info && detailHeader != null) {
                            detailHeader.updateDislikes(Localization.shortCount(
                                    activity, dislikeCount));
                        }
                    }, throwable -> Log.w(TAG, "Failed to load dislike count", throwable));
        }

        if (info.getDuration() > 0) {
            binding.detailDurationView.setText(Localization.getDurationString(info.getDuration()));
            binding.detailDurationView.setBackgroundColor(
                    activity.getColor(R.color.duration_background_color));
            animate(binding.detailDurationView, true, 100);
        } else if (info.getStreamType() == StreamType.LIVE_STREAM) {
            binding.detailDurationView.setText(R.string.duration_live);
            binding.detailDurationView.setBackgroundColor(
                    activity.getColor(R.color.live_duration_background_color));
            animate(binding.detailDurationView, true, 100);
        } else {
            binding.detailDurationView.setVisibility(View.GONE);
        }

        checkUpdateProgressInfo(info);
        CoilHelper.INSTANCE.loadDetailsThumbnail(binding.detailThumbnailImageView,
                info.getThumbnails());
        detailHeader.showMetaInfo(info.getMetaInfo());

        if (!isPlayerAvailable() || player.isStopped()) {
            updateOverlayData(info.getName(), info.getUploaderName(), info.getThumbnails());
        }

        if (!info.getErrors().isEmpty()) {
            showSnackBarError(new ErrorInfo(info.getErrors(), UserAction.REQUESTED_STREAM,
                    "Some info not extracted: " + info.getUrl(), info));
        }

        final boolean onDemandHls = PlaybackResolver.youtubeOnDemandHlsUrl(info) != null;
        final boolean noVideoStreams = !onDemandHls
                && info.getVideoStreams().isEmpty() && info.getVideoOnlyStreams().isEmpty();
        final boolean canPlayAudio = onDemandHls || !info.getAudioStreams().isEmpty()
                || !info.getVideoStreams().isEmpty();
        detailHeader.setDetails(StreamDetailPresentationKt.streamDetailMetadata(
                activity, info, canPlayAudio, !noVideoStreams, DEBUG));
        binding.detailThumbnailPlayButton.setImageResource(
                noVideoStreams ? R.drawable.ic_headset_shadow : R.drawable.ic_play_arrow_shadow);
    }

    public void openDownloadDialog() {
        if (currentInfo == null) {
            return;
        }

        try {
            final DownloadDialog downloadDialog = new DownloadDialog(activity, currentInfo);
            downloadDialog.show(activity.getSupportFragmentManager(), "downloadDialog");
        } catch (final Exception e) {
            ErrorUtil.showSnackbar(activity, new ErrorInfo(e, UserAction.DOWNLOAD_OPEN_DIALOG,
                    "Showing download dialog", currentInfo));
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Stream Results
    //////////////////////////////////////////////////////////////////////////*/

    private void checkUpdateProgressInfo(@NonNull final StreamInfo info) {
        if (positionSubscriber != null) {
            positionSubscriber.dispose();
        }
        if (!getResumePlaybackEnabled(activity)) {
            binding.positionView.setVisibility(View.GONE);
            binding.detailPositionView.setVisibility(View.GONE);
            return;
        }
        final HistoryRecordManager recordManager = new HistoryRecordManager(requireContext());
        positionSubscriber = recordManager.loadStreamState(info)
                .subscribeOn(Schedulers.io())
                .onErrorComplete()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(state -> {
                    updatePlaybackProgress(
                            state.getProgressMillis(), info.getDuration() * 1000);
                }, e -> {
                    // impossible since the onErrorComplete()
                }, () -> {
                    binding.positionView.setVisibility(View.GONE);
                    binding.detailPositionView.setVisibility(View.GONE);
                });
    }

    private void updatePlaybackProgress(final long progress, final long duration) {
        if (!getResumePlaybackEnabled(activity)) {
            return;
        }
        final int progressSeconds = (int) TimeUnit.MILLISECONDS.toSeconds(progress);
        final int durationSeconds = (int) TimeUnit.MILLISECONDS.toSeconds(duration);
        // If the old and the new progress values have a big difference then use animation.
        // Otherwise don't because it affects CPU
        final int progressDifference = Math.abs(binding.positionView.getProgress()
                - progressSeconds);
        binding.positionView.setMax(durationSeconds);
        if (progressDifference > 2) {
            binding.positionView.setProgressAnimated(progressSeconds);
        } else {
            binding.positionView.setProgress(progressSeconds);
        }
        final String position = Localization.getDurationString(progressSeconds);
        if (position != binding.detailPositionView.getText()) {
            binding.detailPositionView.setText(position);
        }
        if (binding.positionView.getVisibility() != View.VISIBLE) {
            animate(binding.positionView, true, 100);
            animate(binding.detailPositionView, true, 100);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Player event listener
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onViewCreated() {
        tryAddVideoPlayerView();
    }

    @Override
    public void onQueueUpdate(final PlayQueue queue) {
        playQueue = queue;
        if (DEBUG) {
            Log.d(TAG, "onQueueUpdate() called with: serviceId = ["
                    + serviceId + "], url = [" + url + "], name = ["
                    + title + "], playQueue = [" + playQueue + "]");
        }

        // Register broadcast receiver to listen to playQueue changes
        // and hide the overlayPlayQueueButton when the playQueue is empty / destroyed.
        if (playQueueBroadcastSubscriber != null) {
            playQueueBroadcastSubscriber.dispose();
            playQueueBroadcastSubscriber = null;
        }
        if (playQueue != null && playQueue.getBroadcastReceiver() != null) {
            playQueueBroadcastSubscriber = playQueue.getBroadcastReceiver().subscribe(
                    event -> updateOverlayPlayQueueButtonVisibility());
        }

        // It will allow to have live instance of PlayQueue with actual information about
        // deleted/added items inside Channel/Playlist queue and makes possible to have
        // a history of played items
        STACK.onQueueUpdate(queue);
    }

    @Override
    public void onPlaybackUpdate(final int state,
                                 final int repeatMode,
                                 final boolean shuffled,
                                 final PlaybackParameters parameters) {
        setOverlayPlayPauseImage(player != null && player.isPlaying());

        switch (state) {
            case Player.STATE_PLAYING:
                tryAddVideoPlayerView();
                if (binding.positionView.getAlpha() != 1.0f
                        && player.getPlayQueue() != null
                        && player.getPlayQueue().getItem() != null
                        && player.getPlayQueue().getItem().getUrl().equals(url)) {
                    animate(binding.positionView, true, 100);
                    animate(binding.detailPositionView, true, 100);
                }
                break;
        }
    }

    @Override
    public void onProgressUpdate(final int currentProgress,
                                 final int duration,
                                 final int bufferPercent) {
        // Progress updates every second even if media is paused. It's useless until playing
        if (!player.isPlaying() || playQueue == null) {
            return;
        }

        if (player.getPlayQueue().getItem().getUrl().equals(url)) {
            updatePlaybackProgress(currentProgress, duration);
        }
    }

    @Override
    public void onMetadataUpdate(final StreamInfo info, final PlayQueue queue) {
        STACK.onMetadataUpdate(queue, info.getName(), info.getUrl());
        // They are not equal when user watches something in popup while browsing in fragment and
        // then changes screen orientation. In that case the fragment will set itself as
        // a service listener and will receive initial call to onMetadataUpdate()
        if (!queue.equalStreams(playQueue)) {
            return;
        }

        updateOverlayData(info.getName(), info.getUploaderName(), info.getThumbnails());
        if (currentInfo != null && info.getUrl().equals(currentInfo.getUrl())) {
            return;
        }

        currentInfo = info;
        setInitialData(info.getServiceId(), info.getUrl(), info.getName(), queue);
        setAutoPlay(false);
        // Delay execution just because it freezes the main thread, and while playing
        // next/previous video you see visual glitches
        // (when non-vertical video goes after vertical video)
        prepareAndHandleInfoIfNeededAfterDelay(info, true, 200);
    }

    @Override
    public void onPlayerError(final PlaybackException error, final boolean isCatchableException) {
        if (!isCatchableException) {
            // Properly exit from fullscreen
            toggleFullscreenIfInFullscreenMode();
            hideMainPlayerOnLoadingNewStream();
        }
    }

    @Override
    public void onServiceStopped() {
        // the binding could be null at this point, if the app is finishing
        if (binding != null) {
            setOverlayPlayPauseImage(false);
            if (currentInfo != null) {
                updateOverlayData(currentInfo.getName(),
                        currentInfo.getUploaderName(),
                        currentInfo.getThumbnails());
            }
            updateOverlayPlayQueueButtonVisibility();
        }
    }

    @Override
    public void onFullscreenStateChanged(final boolean fullscreen) {
        setupBrightness();
        if (!isPlayerAndPlayerServiceAvailable()
                || player.UIs().get(MainPlayerUi.class).isEmpty()
                || getRoot().map(View::getParent).isEmpty()) {
            return;
        }

        if (fullscreen) {
            hideSystemUiIfNeeded();
            binding.overlayPlayPauseButton.requestFocus();
        } else {
            showSystemUi();
        }

        content.updateRelatedVisibility(fullscreen, false);
        scrollToTop();

        tryAddVideoPlayerView();
    }

    @Override
    public void onScreenRotationButtonClicked() {
        switch (DetailOrientation.onRotationButton(DeviceUtils.isTv(activity),
                DeviceUtils.isTablet(activity), globalScreenOrientationLocked(activity),
                DeviceUtils.isLandscape(requireContext()))) {
            case TOGGLE_FULLSCREEN:
                player.UIs().get(MainPlayerUi.class).ifPresent(MainPlayerUi::toggleFullscreen);
                break;
            case REQUEST_PORTRAIT:
                activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                break;
            case REQUEST_SENSOR_LANDSCAPE:
            default:
                activity.setRequestedOrientation(
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                break;
        }
    }

    /*
     * Will scroll down to description view after long click on moreOptionsButton
     * */
    @Override
    public void onMoreOptionsLongClicked() {
        final CoordinatorLayout.LayoutParams params =
                (CoordinatorLayout.LayoutParams) binding.appBarLayout.getLayoutParams();
        final AppBarLayout.Behavior behavior = (AppBarLayout.Behavior) params.getBehavior();
        final ValueAnimator valueAnimator = ValueAnimator
                .ofInt(0, -binding.playerPlaceholder.getHeight());
        valueAnimator.setInterpolator(new DecelerateInterpolator());
        valueAnimator.addUpdateListener(animation -> {
            behavior.setTopAndBottomOffset((int) animation.getAnimatedValue());
            binding.appBarLayout.requestLayout();
        });
        valueAnimator.setInterpolator(new DecelerateInterpolator());
        valueAnimator.setDuration(500);
        valueAnimator.start();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Player related utils
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * The mini player is part of a full-bleed bottom sheet, so it has to stay clear of the bars.
     *
     * @param windowInsets  the current window insets
     * @param displayCutout the display cutout insets
     */
    private void updateMiniPlayerInsets(final WindowInsetsCompat windowInsets,
                                        final Insets displayCutout) {
        // Ignoring visibility keeps the height stable while fullscreen hides the bars.
        final var navigationBars = windowInsets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.navigationBars());
        binding.overlayLayout.setPadding(Math.max(navigationBars.left, displayCutout.left), 0,
                Math.max(navigationBars.right, displayCutout.right), 0);
        miniPlayerBottomInset = navigationBars.bottom;
        if (bottomSheetBehavior != null && bottomSheetState != BottomSheetBehavior.STATE_HIDDEN) {
            bottomSheetBehavior.setPeekHeight(getMiniPlayerPeekHeight());
        }
    }

    private int getMiniPlayerPeekHeight() {
        return getResources().getDimensionPixelSize(R.dimen.mini_player_height)
                + miniPlayerBottomInset;
    }

    private void showSystemUi() {
        if (DEBUG) {
            Log.d(TAG, "showSystemUi() called");
        }

        if (activity == null) {
            return;
        }

        WindowCompat.getInsetsController(activity.getWindow(),
                activity.getWindow().getDecorView()).show(WindowInsetsCompat.Type.systemBars());
    }

    private void hideSystemUi() {
        if (DEBUG) {
            Log.d(TAG, "hideSystemUi() called");
        }

        if (activity == null) {
            return;
        }

        final WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                activity.getWindow(), activity.getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        // Multiwindow keeps the status bar visible while navigation is hidden.
        controller.hide(DeviceUtils.isInMultiWindow(activity)
                ? WindowInsetsCompat.Type.navigationBars() : WindowInsetsCompat.Type.systemBars());
    }

    // Listener implementation
    @Override
    public void hideSystemUiIfNeeded() {
        if (isFullscreen()
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            hideSystemUi();
        }
    }

    private boolean isFullscreen() {
        return isPlayerAvailable() && player.UIs().get(VideoPlayerUi.class)
                .map(VideoPlayerUi::isFullscreen).orElse(false);
    }

    private boolean playerIsNotStopped() {
        return isPlayerAvailable() && !player.isStopped();
    }

    private void restoreDefaultBrightness() {
        final WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        if (lp.screenBrightness == -1) {
            return;
        }

        // Restore the old  brightness when fragment.onPause() called or
        // when a player is in portrait
        lp.screenBrightness = -1;
        activity.getWindow().setAttributes(lp);
    }

    private void setupBrightness() {
        if (activity == null) {
            return;
        }

        final WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        if (!isFullscreen() || bottomSheetState != BottomSheetBehavior.STATE_EXPANDED) {
            // Apply system brightness when the player is not in fullscreen
            restoreDefaultBrightness();
        } else {
            // Do not restore if user has disabled brightness gesture
            if (!PlayerHelper.getActionForRightGestureSide(activity)
                    .equals(getString(R.string.brightness_control_key))
                    && !PlayerHelper.getActionForLeftGestureSide(activity)
                    .equals(getString(R.string.brightness_control_key))) {
                return;
            }
            // Restore already saved brightness level
            final float brightnessLevel = PlayerHelper.getScreenBrightness(activity);
            if (brightnessLevel == lp.screenBrightness) {
                return;
            }
            lp.screenBrightness = brightnessLevel;
            activity.getWindow().setAttributes(lp);
        }
    }

    private void accommodateForDesktopMode() {
        if (DeviceUtils.isDesktopMode(getContext())) {
            // Remove the "hover" overlay (since it is visible on all mouse events and interferes
            // with the video content being played)
            binding.detailThumbnailRootLayout.setForeground(null);
        }
    }

    private void checkLandscape() {
        if ((!player.isPlaying() && player.getPlayQueue() != playQueue)
                || player.getPlayQueue() == null) {
            setAutoPlay(true);
        }

        player.UIs().get(MainPlayerUi.class).ifPresent(MainPlayerUi::checkLandscape);
        // Let's give a user time to look at video information page if video is not playing
        if (DetailOrientation.startsPlaybackInLandscape(globalScreenOrientationLocked(activity),
                player.isPlaying(), player.getPlayWhenReady(),
                player.getCurrentState() == Player.STATE_COMPLETED)) {
            player.play();
        }
    }

    /*
     * Means that the player fragment was swiped away via BottomSheetLayout
     * and is empty but ready for any new actions. See cleanUp()
     * */
    private boolean wasCleared() {
        return url == null;
    }

    private void replaceQueueIfUserConfirms(final Runnable onAllow) {
        @Nullable final PlayQueue activeQueue = isPlayerAvailable() ? player.getPlayQueue() : null;

        // Player will have STATE_IDLE when a user pressed back button
        if (isClearingQueueConfirmationRequired(activity)
                && playerIsNotStopped()
                && activeQueue != null
                && !activeQueue.equalStreams(playQueue)) {
            showClearingQueueConfirmation(onAllow);
        } else {
            onAllow.run();
        }
    }

    private void showClearingQueueConfirmation(final Runnable onAllow) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.clear_queue_confirmation_description)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    onAllow.run();
                    dialog.dismiss();
                })
                .show();
    }


    /*
     * Remove unneeded information while waiting for a next task
     * */
    private void cleanUp() {
        // New beginning
        STACK.clear();
        disposeDislikeWorker();
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        playerHolder.stopService();
        setInitialData(0, null, "", null);
        currentInfo = null;
        updateOverlayData(null, null, List.of());
    }

    private void disposeDislikeWorker() {
        if (dislikeWorker != null) {
            dislikeWorker.dispose();
            dislikeWorker = null;
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Bottom mini player
    //////////////////////////////////////////////////////////////////////////*/

    /**
     * That's for Android TV support. Move focus from main fragment to the player or back
     * based on what is currently selected
     *
     * @param toMain if true than the main fragment will be focused or the player otherwise
     */
    private void moveFocusToMainFragment(final boolean toMain) {
        setupBrightness();
        final ViewGroup mainFragment = requireActivity().findViewById(R.id.fragment_holder);
        // Hamburger button steels a focus even under bottomSheet
        final Toolbar toolbar = requireActivity().findViewById(R.id.toolbar);
        final int afterDescendants = ViewGroup.FOCUS_AFTER_DESCENDANTS;
        final int blockDescendants = ViewGroup.FOCUS_BLOCK_DESCENDANTS;
        if (toMain) {
            mainFragment.setDescendantFocusability(afterDescendants);
            toolbar.setDescendantFocusability(afterDescendants);
            ((ViewGroup) requireView()).setDescendantFocusability(blockDescendants);
            // Only focus the mainFragment if the mainFragment (e.g. search-results)
            // or the toolbar (e.g. Textfield for search) don't have focus.
            // This was done to fix problems with the keyboard input, see also #7490
            if (!mainFragment.hasFocus() && !toolbar.hasFocus()) {
                mainFragment.requestFocus();
            }
        } else {
            mainFragment.setDescendantFocusability(blockDescendants);
            toolbar.setDescendantFocusability(blockDescendants);
            ((ViewGroup) requireView()).setDescendantFocusability(afterDescendants);
            // Only focus the player if it not already has focus
            if (!binding.getRoot().hasFocus()) {
                binding.detailThumbnailRootLayout.requestFocus();
            }
        }
    }

    /**
     * When the mini player exists the view underneath it is not touchable.
     * Bottom padding should be equal to the mini player's height in this case
     *
     * @param showMore whether main fragment should be expanded or not
     */
    private void manageSpaceAtTheBottom(final boolean showMore) {
        final int peekHeight = getResources().getDimensionPixelSize(R.dimen.mini_player_height);
        final ViewGroup holder = requireActivity().findViewById(R.id.fragment_holder);
        final int newBottomPadding;
        if (showMore) {
            newBottomPadding = 0;
        } else {
            newBottomPadding = peekHeight;
        }
        if (holder.getPaddingBottom() == newBottomPadding) {
            return;
        }
        holder.setPadding(holder.getPaddingLeft(),
                holder.getPaddingTop(),
                holder.getPaddingRight(),
                newBottomPadding);
    }

    private void setupBottomPlayer() {
        final CoordinatorLayout.LayoutParams params =
                (CoordinatorLayout.LayoutParams) binding.appBarLayout.getLayoutParams();
        final AppBarLayout.Behavior behavior = (AppBarLayout.Behavior) params.getBehavior();

        final FrameLayout bottomSheetLayout = activity.findViewById(R.id.fragment_player_holder);
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheetLayout);
        // The peek height already includes the navigation bar, which covers the gesture area.
        bottomSheetBehavior.setGestureInsetBottomIgnored(true);
        bottomSheetBehavior.setState(lastStableBottomSheetState);
        updateBottomSheetState(lastStableBottomSheetState);

        if (bottomSheetState != BottomSheetBehavior.STATE_HIDDEN) {
            manageSpaceAtTheBottom(false);
            bottomSheetBehavior.setPeekHeight(getMiniPlayerPeekHeight());
            if (bottomSheetState == BottomSheetBehavior.STATE_COLLAPSED) {
                binding.overlayLayout.setAlpha(MAX_OVERLAY_ALPHA);
            } else if (bottomSheetState == BottomSheetBehavior.STATE_EXPANDED) {
                binding.overlayLayout.setAlpha(0);
                setOverlayElementsClickable(false);
            }
        }

        bottomSheetCallback = new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull final View bottomSheet, final int newState) {
                updateBottomSheetState(newState);
                if (newState == BottomSheetBehavior.STATE_EXPANDED
                        || newState == BottomSheetBehavior.STATE_COLLAPSED) {
                    bottomSheetBehavior.setHideable(true);
                }

                switch (newState) {
                    case BottomSheetBehavior.STATE_HIDDEN:
                        moveFocusToMainFragment(true);
                        manageSpaceAtTheBottom(true);

                        bottomSheetBehavior.setPeekHeight(0);
                        cleanUp();
                        break;
                    case BottomSheetBehavior.STATE_EXPANDED:
                        moveFocusToMainFragment(false);
                        manageSpaceAtTheBottom(false);

                        bottomSheetBehavior.setPeekHeight(getMiniPlayerPeekHeight());
                        // Disable click because overlay buttons located on top of buttons
                        // from the player
                        setOverlayElementsClickable(false);
                        hideSystemUiIfNeeded();
                        // Conditions when the player should be expanded to fullscreen
                        if (DetailOrientation.entersFullscreenWhenExpanded(
                                DeviceUtils.isLandscape(requireContext()),
                                isPlayerAvailable() && player.isPlaying(),
                                isFullscreen(),
                                DeviceUtils.isTablet(activity))) {
                            player.UIs().get(MainPlayerUi.class)
                                    .ifPresent(MainPlayerUi::toggleFullscreen);
                        }
                        setOverlayLook(binding.appBarLayout, behavior, 1);
                        tryAddVideoPlayerView();
                        break;
                    case BottomSheetBehavior.STATE_COLLAPSED:
                        moveFocusToMainFragment(true);
                        manageSpaceAtTheBottom(false);

                        bottomSheetBehavior.setPeekHeight(getMiniPlayerPeekHeight());

                        // Re-enable clicks
                        setOverlayElementsClickable(true);
                        if (isPlayerAvailable()) {
                            player.UIs().get(MainPlayerUi.class)
                                    .ifPresent(MainPlayerUi::closeItemsList);
                        }
                        setOverlayLook(binding.appBarLayout, behavior, 0);
                        tryAddVideoPlayerView();
                        break;
                    case BottomSheetBehavior.STATE_DRAGGING:
                    case BottomSheetBehavior.STATE_SETTLING:
                        if (isFullscreen()) {
                            showSystemUi();
                        }
                        if (isPlayerAvailable()) {
                            player.UIs().get(MainPlayerUi.class).ifPresent(ui -> {
                                if (ui.isControlsVisible()) {
                                    ui.hideControls(0, 0);
                                }
                            });
                        }
                        break;
                    case BottomSheetBehavior.STATE_HALF_EXPANDED:
                        break;
                }
            }

            @Override
            public void onSlide(@NonNull final View bottomSheet, final float slideOffset) {
                setOverlayLook(binding.appBarLayout, behavior, slideOffset);
            }
        };

        bottomSheetBehavior.addBottomSheetCallback(bottomSheetCallback);

        // User opened a new page and the player will hide itself
        activity.getSupportFragmentManager().addOnBackStackChangedListener(() -> {
            if (bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        });
    }

    private void updateOverlayPlayQueueButtonVisibility() {
        final boolean isPlayQueueEmpty =
                player == null // no player => no play queue :)
                        || player.getPlayQueue() == null
                        || player.getPlayQueue().isEmpty();
        if (binding != null) {
            // binding is null when rotating the device...
            binding.overlayPlayQueueButton.setVisibility(
                    isPlayQueueEmpty ? View.GONE : View.VISIBLE);
        }
    }

    private void updateOverlayData(@Nullable final String overlayTitle,
                                   @Nullable final String uploader,
                                   @NonNull final List<Image> thumbnails) {
        binding.overlayTitleTextView.setText(isEmpty(overlayTitle) ? "" : overlayTitle);
        binding.overlayChannelTextView.setText(isEmpty(uploader) ? "" : uploader);
        binding.overlayThumbnail.setImageDrawable(null);
        CoilHelper.INSTANCE.loadDetailsThumbnail(binding.overlayThumbnail, thumbnails);
    }

    private void setOverlayPlayPauseImage(final boolean playerIsPlaying) {
        final int drawable = playerIsPlaying
                ? R.drawable.ic_pause
                : R.drawable.ic_play_arrow;
        binding.overlayPlayPauseButton.setImageResource(drawable);
    }

    private void setOverlayLook(final AppBarLayout appBar,
                                final AppBarLayout.Behavior behavior,
                                final float slideOffset) {
        // SlideOffset < 0 when mini player is about to close via swipe.
        // Stop animation in this case
        if (behavior == null || slideOffset < 0) {
            return;
        }
        binding.overlayLayout.setAlpha(Math.min(MAX_OVERLAY_ALPHA, 1 - slideOffset));
        // These numbers are not special. They just do a cool transition
        behavior.setTopAndBottomOffset(
                (int) (-binding.detailThumbnailImageView.getHeight() * 2 * (1 - slideOffset) / 3));
        appBar.requestLayout();
    }

    private void setOverlayElementsClickable(final boolean enable) {
        binding.overlayThumbnail.setClickable(enable);
        binding.overlayVideoSlot.setClickable(enable);
        binding.overlayThumbnail.setLongClickable(enable);
        binding.overlayMetadataLayout.setClickable(enable);
        binding.overlayMetadataLayout.setLongClickable(enable);
        binding.overlayButtonsLayout.setClickable(enable);
        binding.overlayPlayQueueButton.setClickable(enable);
        binding.overlayPlayPauseButton.setClickable(enable);
        binding.overlayCloseButton.setClickable(enable);
    }

    // helpers to check the state of player and playerService
    boolean isPlayerAvailable() {
        return player != null;
    }

    boolean isPlayerServiceAvailable() {
        return playerService != null;
    }

    boolean isPlayerAndPlayerServiceAvailable() {
        return player != null && playerService != null;
    }

    public Optional<View> getRoot() {
        return Optional.ofNullable(player)
                .flatMap(player1 -> player1.UIs().get(VideoPlayerUi.class))
                .map(playerUi -> playerUi.getBinding().getRoot());
    }

    private void updateBottomSheetState(final int newState) {
        bottomSheetState = newState;
        if (newState != BottomSheetBehavior.STATE_DRAGGING
                && newState != BottomSheetBehavior.STATE_SETTLING) {
            lastStableBottomSheetState = newState;
        }
    }
}
