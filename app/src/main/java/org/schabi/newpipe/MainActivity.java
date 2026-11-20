/*
 * Created by Christian Schabesberger on 02.08.16.
 * <p>
 * Copyright (C) Christian Schabesberger 2016 <chris.schabesberger@mailbox.org>
 * DownloadActivity.java is part of NewPipe.
 * <p>
 * NewPipe is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * <p>
 * NewPipe is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with NewPipe.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe;

import android.app.PictureInPictureUiState;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.BackEventCompat;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.compose.ui.platform.ComposeView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import org.schabi.newpipe.database.feed.model.FeedGroupEntity;
import org.schabi.newpipe.databinding.ActivityMainBinding;
import org.schabi.newpipe.databinding.ToolbarLayoutBinding;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.fragments.BackPressable;
import org.schabi.newpipe.fragments.MainFragment;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment;
import org.schabi.newpipe.fragments.list.search.SearchFragment;
import org.schabi.newpipe.local.feed.notifications.NotificationWorker;
import org.schabi.newpipe.navigation.BrowseDestination;
import org.schabi.newpipe.navigation.BrowseHingeLayout;
import org.schabi.newpipe.navigation.BrowseIntents;
import org.schabi.newpipe.navigation.BrowseNavigationHost;
import org.schabi.newpipe.navigation.BrowseShell;
import org.schabi.newpipe.navigation.BrowseShortcuts;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.event.OnKeyDownListener;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.presentation.PlaybackExcursions;
import org.schabi.newpipe.player.presentation.PlayerPictureInPicture;
import org.schabi.newpipe.player.ui.MainPlayerUi;
import org.schabi.newpipe.settings.SettingsPreferences;
import org.schabi.newpipe.settings.migration.MigrationManager;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.PermissionHelper;
import org.schabi.newpipe.util.SerializedCache;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.StateSaver;
import org.schabi.newpipe.util.ThemeHelper;
import org.schabi.newpipe.views.FocusOverlayView;
import org.schabi.newpipe.views.StatusBarBackground;

import java.util.Objects;
import java.util.function.BooleanSupplier;

import kotlinx.coroutines.flow.MutableStateFlow;
import kotlinx.coroutines.flow.StateFlow;
import kotlinx.coroutines.flow.StateFlowKt;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";
    @SuppressWarnings("ConstantConditions")
    public static final boolean DEBUG = !BuildConfig.BUILD_TYPE.equals("release");

    private ActivityMainBinding mainBinding;
    private ToolbarLayoutBinding toolbarLayoutBinding;

    private BrowseShell browseShell;
    private boolean browsePlayerExpanded;
    private Rect browseHinge;
    private Insets browseViewportPadding = Insets.NONE;
    private final MutableStateFlow<Rect> libraryHinge = StateFlowKt.MutableStateFlow(null);

    private BroadcastReceiver broadcastReceiver;
    private Intent pendingBrowseIntent;
    private BrowseNavigationHost browseNavigation;
    private boolean browseResumed;
    private boolean pendingPipExpansion;
    private PlayerPictureInPicture pictureInPicture;
    private final PlaybackExcursions playbackExcursions = new PlaybackExcursions();
    public static final int PIP_PERMISSION_FCAST = -1;
    public static final int PIP_PERMISSION_NETWORK = -2;
    private static final String PLAYBACK_EXCURSIONS = "playback_excursions";

    private static final String PENDING_BROWSE_INTENT = "pending_browse_intent";
    public static final String KEY_IS_IN_BACKGROUND = "is_in_background";

    private SharedPreferences sharedPreferences;
    private SharedPreferences.Editor sharedPrefEditor;
    @Nullable
    private VideoDetailFragment backPreview;
    private final OnBackPressedCallback backCallback = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackStarted(@NonNull final BackEventCompat event) {
            cancelBackPreview();
            if (ownsPipVideoSlot()) {
                return;
            }
            final Fragment fragment = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            if (fragment instanceof VideoDetailFragment detail
                    && detail.startBackPreview(mainBinding.fragmentPlayerHolder)) {
                backPreview = detail;
            }
        }

        @Override
        public void handleOnBackProgressed(@NonNull final BackEventCompat event) {
            if (backPreview != null) {
                backPreview.updateBackPreview(event.getProgress());
            }
        }

        @Override
        public void handleOnBackCancelled() {
            cancelBackPreview();
        }

        @Override
        public void handleOnBackPressed() {
            final VideoDetailFragment detail = backPreview;
            backPreview = null;
            if (detail == null || !detail.commitBackPreview()) {
                handleBackPressed();
            }
        }
    };

    private void cancelBackPreview() {
        if (backPreview != null) {
            backPreview.cancelBackPreview();
            backPreview = null;
        }
    }
    /*//////////////////////////////////////////////////////////////////////////
    // Activity's LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        if (DEBUG) {
            Log.d(TAG, "onCreate() called with: "
                    + "savedInstanceState = [" + savedInstanceState + "]");
        }

        Localization.migrateAppLanguageSettingIfNecessary(getApplicationContext());
        ThemeHelper.setDayNightMode(this);
        ThemeHelper.setTheme(this);

        // Fixes text color turning black in dark/black mode:
        // https://github.com/TeamNewPipe/NewPipe/issues/12016
        // For further reference see: https://issuetracker.google.com/issues/37124582
        if (DeviceUtils.supportsWebView()) {
            try {
                new WebView(this);
            } catch (final Throwable e) {
                if (DEBUG) {
                    Log.e(TAG, "Failed to create WebView", e);
                }
            }
        }

        super.onCreate(savedInstanceState);
        sharedPreferences = SettingsPreferences.get(this);
        sharedPrefEditor = sharedPreferences.edit();

        mainBinding = ActivityMainBinding.inflate(getLayoutInflater());
        toolbarLayoutBinding = mainBinding.toolbarLayout;
        setContentView(mainBinding.getRoot());
        pictureInPicture = new PlayerPictureInPicture(this);
        if (savedInstanceState != null) {
            final Bundle excursions = savedInstanceState.getBundle(PLAYBACK_EXCURSIONS);
            if (excursions != null) {
                playbackExcursions.restore(excursions);
            }
        }
        StatusBarBackground.install(this);
        if (savedInstanceState != null) {
            pendingBrowseIntent = savedInstanceState.getParcelable(
                    PENDING_BROWSE_INTENT, Intent.class);
        } else {
            StateSaver.clearStateFiles();
            pendingBrowseIntent = getIntent();
        }

        setSupportActionBar(toolbarLayoutBinding.toolbar);
        browseNavigation = new BrowseNavigationHost(this, mainBinding.browseNavHost,
                this::onBrowseDestinationChanged);
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        setupBrowseNavigation();
        applyWindowInsets();
        BrowseShortcuts.schedulePublication(getApplicationContext());
        if (DeviceUtils.isTv(this)) {
            FocusOverlayView.setupFocusObserver(this);
        }
        openMiniPlayerUponPlayerStarted();
        if (isInPictureInPictureMode()) {
            pendingPipExpansion = true;
            pictureInPicture.onModeChanged(true);
        }

        if (PermissionHelper.checkPostNotificationsPermission(this,
                PermissionHelper.POST_NOTIFICATIONS_REQUEST_CODE)) {
            // Schedule worker for checking for new streams and creating corresponding notifications
            // if this is enabled by the user.
            NotificationWorker.initialize(this);
        }
        MigrationManager.showUserInfoIfPresent(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        pictureInPicture.onHostStarted();
        sharedPrefEditor.putBoolean(KEY_IS_IN_BACKGROUND, false).apply();
        Log.d(TAG, "App moved to foreground");
    }

    @Override
    protected void onStop() {
        super.onStop();
        pictureInPicture.onHostStopped();
        sharedPrefEditor.putBoolean(KEY_IS_IN_BACKGROUND, true).apply();
        Log.d(TAG, "App moved to background");
    }

    private void setupBrowseNavigation() {
        final Toolbar toolbar = toolbarLayoutBinding.toolbar;
        final ComposeView toolbarActions = new ComposeView(toolbar.getContext());
        toolbarActions.setId(R.id.browse_toolbar_actions);
        // Menu presenters can measure action views while detached. Keep the Compose host
        // attached to the toolbar independently of menu creation and invalidation.
        toolbar.addView(toolbarActions, new Toolbar.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END | Gravity.CENTER_VERTICAL));
        browseShell = new BrowseShell(mainBinding.browseBar, mainBinding.browseRail,
                toolbarActions, this::selectBrowseRoot, this::selectService,
                () -> NavigationHelper.openSettings(this));
        BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder)
                .addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
                    @Override
                    public void onStateChanged(@NonNull final View sheet, final int state) {
                        if (state != BottomSheetBehavior.STATE_DRAGGING
                                && state != BottomSheetBehavior.STATE_SETTLING) {
                            browsePlayerExpanded = state != BottomSheetBehavior.STATE_COLLAPSED
                                    && state != BottomSheetBehavior.STATE_HIDDEN;
                            updateBrowseLayout();
                        }
                    }

                    @Override
                    public void onSlide(@NonNull final View sheet, final float offset) {
                    }
                });
        mainBinding.getRoot().addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> updateBrowseLayout());
        mainBinding.fragmentPlayerHolder.addOnLayoutChangeListener((view, left, top,
                right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> updateBrowseLayout());
        BrowseHingeLayout.observe(this, bounds -> {
            browseHinge = bounds;
            updateBrowseLayout();
        });
        browsePlayerExpanded = !bottomSheetHiddenOrCollapsed();
        updateBrowseLayout();
        updateBrowseSelection();
    }

    private void updateBrowseLayout() {
        final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(mainBinding.getRoot());
        updateBrowseLayout(insets);
    }

    private void updateBrowseLayout(@Nullable final WindowInsetsCompat insets) {
        final float density = getResources().getDisplayMetrics().density;
        final Configuration configuration = getResources().getConfiguration();
        final View root = mainBinding.getRoot();
        final int width = root.getWidth();
        final int height = root.getHeight();
        final int safeTypes = WindowInsetsCompat.Type.systemBars()
                | WindowInsetsCompat.Type.displayCutout();
        final Insets bars = insets == null ? Insets.NONE : insets.getInsets(safeTypes);
        final Insets stableBars = insets == null ? Insets.NONE
                : insets.getInsetsIgnoringVisibility(safeTypes);
        final boolean playerExpanded =
                browsePlayerExpanded && mainBinding.fragmentPlayerHolder.getChildCount() != 0;
        final Rect splitHinge = findLibraryHinge(
                root, stableBars, density, configuration.fontScale, playerExpanded);
        final boolean splitChanged = !Objects.equals(libraryHinge.getValue(), splitHinge);
        libraryHinge.setValue(splitHinge);
        final Insets padding = playerExpanded || splitHinge != null ? Insets.NONE
                : BrowseHingeLayout.viewportPadding(root, browseHinge, stableBars);
        final boolean viewportChanged = !browseViewportPadding.equals(padding);
        if (viewportChanged) {
            browseViewportPadding = padding;
            root.setPadding(padding.left, padding.top, padding.right, padding.bottom);
        }
        final Insets available = Insets.max(bars, padding);
        final float widthDp = width > 0 ? (width - available.left - available.right) / density
                : configuration.screenWidthDp;
        final float heightDp = height > 0 ? (height - available.top - available.bottom) / density
                : configuration.screenHeightDp;
        final boolean keyboard = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
        final boolean shellChanged =
                browseShell.updateLayout(widthDp, heightDp, playerExpanded, keyboard);
        if (viewportChanged || shellChanged || splitChanged) {
            ViewCompat.requestApplyInsets(root);
        }
    }

    @Nullable
    private Rect findLibraryHinge(final View root, final Insets bars, final float density,
                                  final float fontScale, final boolean playerExpanded) {
        if (browseHinge == null || playerExpanded || fontScale >= 1.75f
                || browseNavigation.getCurrentDestination() != BrowseDestination.Library.INSTANCE
                || (root.getHeight() - bars.top - bars.bottom) / density < 360) {
            return null;
        }
        final int playerState = BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder)
                .getState();
        if (playerState != BottomSheetBehavior.STATE_HIDDEN
                && mainBinding.fragmentPlayerHolder.getChildCount() != 0) {
            return null;
        }
        return BrowseHingeLayout.libraryHinge(root, browseHinge, bars, density,
                Math.round(96 * density));
    }

    @NonNull
    public StateFlow<Rect> getLibraryHinge() {
        return libraryHinge;
    }

    @NonNull
    public BrowseNavigationHost getBrowseNavigation() {
        return browseNavigation;
    }

    private void selectBrowseRoot(final int item) {
        if (getSupportFragmentManager().isStateSaved()) {
            return;
        }
        final BrowseDestination destination;
        if (item == R.id.browse_home) {
            destination = BrowseDestination.Home.INSTANCE;
        } else if (item == R.id.browse_feed) {
            destination = new BrowseDestination.Feed(FeedGroupEntity.GROUP_ALL_ID, null);
        } else if (item == R.id.browse_library) {
            destination = BrowseDestination.Library.INSTANCE;
        } else if (item == R.id.browse_search) {
            destination = new BrowseDestination.Search(
                    ServiceHelper.getSelectedServiceId(this), "");
        } else {
            return;
        }
        browseNavigation.selectRoot(destination);
    }

    private void onBrowseDestinationChanged() {
        updateBrowseSelection();
        updateBrowseLayout();
        consumePendingBrowseIntent();
    }

    private void updateBrowseSelection() {
        if (browseNavigation == null) {
            return;
        }
        browseShell.updateSelection(browseNavigation.getSelectedRoot());
        updateToolbarNavigation();
    }

    @Override
    protected void onDestroy() {
        if (pictureInPicture != null) {
            pictureInPicture.close();
        }
        super.onDestroy();
        if (!isChangingConfigurations()) {
            StateSaver.clearStateFiles();
        }
        if (broadcastReceiver != null) {
            unregisterReceiver(broadcastReceiver);
        }
    }

    @Override
    protected void onResume() {
        // Change the date format to match the selected language on resume
        Localization.initPrettyTime(Localization.resolvePrettyTime());
        super.onResume();

        if (sharedPreferences.getBoolean(Constants.KEY_THEME_CHANGE, false)) {
            if (DEBUG) {
                Log.d(TAG, "Theme has changed, recreating activity...");
            }
            sharedPrefEditor.putBoolean(Constants.KEY_THEME_CHANGE, false).apply();
            ActivityCompat.recreate(this);
        }

        if (sharedPreferences.getBoolean(Constants.KEY_MAIN_PAGE_CHANGE, false)) {
            if (DEBUG) {
                Log.d(TAG, "main page has changed, recreating main fragment...");
            }
            sharedPrefEditor.putBoolean(Constants.KEY_MAIN_PAGE_CHANGE, false).apply();
            NavigationHelper.openMainActivity(this);
        }
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        super.onNewIntent(intent);
        if (intent == null || Intent.ACTION_MAIN.equals(intent.getAction())
                && (intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                        || intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))) {
            return;
        }
        setIntent(intent);
        pendingBrowseIntent = intent;
        consumePendingBrowseIntent();
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        browseResumed = true;
        pictureInPicture.onHostResumed();
        playbackExcursions.onResume();
        completePictureInPictureReturn();
        updatePictureInPicture();
        consumePendingBrowseIntent();
    }

    @Override
    protected void onPause() {
        cancelBackPreview();
        browseResumed = false;
        playbackExcursions.onPause();
        super.onPause();
    }

    @Override
    public void onConfigurationChanged(@NonNull final Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (pictureInPicture == null || !pictureInPicture.isManagingWindow()) {
            ActivityCompat.recreate(this);
        }
    }

    @androidx.annotation.RequiresApi(35)
    @Override
    public void onPictureInPictureUiStateChanged(@NonNull final PictureInPictureUiState state) {
        super.onPictureInPictureUiStateChanged(state);
        if (pictureInPicture != null && state.isTransitioningToPip()) {
            pictureInPicture.onTransitionStarted();
        }
    }

    public void requestPlaybackPermission(final int slot, final Runnable launch) {
        if (playbackExcursions.hasResult(slot)) {
            return;
        }
        final long token = playbackExcursions.beginResult(slot);
        updatePictureInPicture();
        try {
            launch.run();
        } catch (final RuntimeException failure) {
            playbackExcursions.cancelResult(slot, token);
            updatePictureInPicture();
            throw failure;
        }
    }

    public void finishPlaybackPermission(final int slot) {
        playbackExcursions.finishResult(slot);
        updatePictureInPicture();
    }

    private static boolean documentPicker(final Intent intent) {
        final String action = intent.getAction();
        return Intent.ACTION_OPEN_DOCUMENT.equals(action)
                || Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action)
                || Intent.ACTION_CREATE_DOCUMENT.equals(action)
                || Intent.ACTION_GET_CONTENT.equals(action);
    }

    @Override
    public void startActivityForResult(final Intent intent, final int requestCode,
                                       final Bundle options) {
        if (requestCode < 0 || !documentPicker(intent)) {
            super.startActivityForResult(intent, requestCode, options);
            return;
        }
        final long token = playbackExcursions.beginResult(requestCode);
        updatePictureInPicture();
        try {
            super.startActivityForResult(intent, requestCode, options);
        } catch (final RuntimeException failure) {
            playbackExcursions.cancelResult(requestCode, token);
            updatePictureInPicture();
            throw failure;
        }
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode,
                                    final Intent data) {
        playbackExcursions.finishResult(requestCode);
        try {
            super.onActivityResult(requestCode, resultCode, data);
        } finally {
            updatePictureInPicture();
        }
    }

    public static boolean launchPlaybackExcursion(final Context context,
                                                 final BooleanSupplier launch) {
        Context activityContext = context;
        while (!(activityContext instanceof MainActivity)
                && activityContext instanceof ContextWrapper wrapper) {
            if (wrapper.getBaseContext() == activityContext) {
                break;
            }
            activityContext = wrapper.getBaseContext();
        }
        if (activityContext instanceof MainActivity host) {
            final long token = host.playbackExcursions.beginDeparture();
            host.updatePictureInPicture();
            boolean launched = false;
            try {
                launched = launch.getAsBoolean();
                return launched;
            } finally {
                if (!launched) {
                    host.playbackExcursions.cancelDeparture(token);
                    host.updatePictureInPicture();
                }
            }
        }
        return launch.getAsBoolean();
    }

    public boolean ownsPipVideoSlot() {
        return pictureInPicture != null && pictureInPicture.ownsVideoSlot();
    }

    @Override
    public void onPictureInPictureModeChanged(final boolean active,
                                              @NonNull final Configuration newConfig) {
        super.onPictureInPictureModeChanged(active, newConfig);
        if (pictureInPicture != null) {
            pictureInPicture.onModeChanged(active);
        }
        if (active) {
            pendingPipExpansion = true;
        } else {
            if (browseResumed && pictureInPicture != null) {
                pictureInPicture.onHostResumed();
            }
            completePictureInPictureReturn();
            updatePictureInPicture();
            consumePendingBrowseIntent();
        }
    }

    private void completePictureInPictureReturn() {
        if (!pendingPipExpansion || !browseResumed || isFinishing() || isInPictureInPictureMode()) {
            return;
        }
        pendingPipExpansion = false;
        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragment instanceof VideoDetailFragment detail) {
            detail.restoreExpandedPlayback();
        }
    }

    public void updatePictureInPicture() {
        if (pictureInPicture != null) {
            final boolean selected = PlayerHelper.getMinimizeOnExitAction(this)
                    == PlayerHelper.MinimizeMode.MINIMIZE_ON_EXIT_MODE_POPUP;
            pictureInPicture.refreshAutoEntry(selected, playbackExcursions.isActive());
        }
    }

    public void requestPlaybackPictureInPicture() {
        if (!enterPlaybackPictureInPicture()) {
            Toast.makeText(this, R.string.pip_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean enterPlaybackPictureInPicture() {
        return PlayerHolder.getInstance().getPlayer()
                .flatMap(player -> player.UIs().get(MainPlayerUi.class)
                        .map(ui -> pictureInPicture.enter(player, ui)))
                .orElse(false);
    }

    private void consumePendingBrowseIntent() {
        final FragmentManager manager = getSupportFragmentManager();
        if (!browseResumed || isInPictureInPictureMode()
                || pendingBrowseIntent == null || manager.isStateSaved()
                || manager.findFragmentById(R.id.fragment_holder) == null) {
            return;
        }
        final Intent intent = pendingBrowseIntent;
        pendingBrowseIntent = null;
        handleIntent(intent);
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle state) {
        state.putParcelable(PENDING_BROWSE_INTENT, pendingBrowseIntent);
        state.putBundle(PLAYBACK_EXCURSIONS, playbackExcursions.save());
        super.onSaveInstanceState(state);
    }

    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent event) {
        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragment instanceof OnKeyDownListener
                && !bottomSheetHiddenOrCollapsed()) {
            // Provide keyDown event to fragment which then sends this event
            // to the main player service
            return ((OnKeyDownListener) fragment).onKeyDown(keyCode)
                    || super.onKeyDown(keyCode, event);
        }
        return super.onKeyDown(keyCode, event);
    }

    private void handleBackPressed() {
        if (DEBUG) {
            Log.d(TAG, "onBackPressed() called");
        }

        // In case bottomSheet is not visible on the screen or collapsed we can assume that the user
        // interacts with a fragment inside fragment_holder so all back presses should be
        // handled by it
        if (bottomSheetHiddenOrCollapsed()) {
            final FragmentManager fm = getSupportFragmentManager();
            final Fragment fragment = fm.findFragmentById(R.id.fragment_holder);
            // If current fragment implements BackPressable (i.e. can/wanna handle back press)
            // delegate the back press to it
            if (fragment instanceof BackPressable) {
                if (((BackPressable) fragment).onBackPressed()) {
                    return;
                }
            } else if (fragment instanceof CommentRepliesFragment) {
                // expand DetailsFragment if CommentRepliesFragment was opened
                // to show the top level comments again
                // Expand DetailsFragment if CommentRepliesFragment was opened
                // and no other CommentRepliesFragments are on top of the back stack
                // to show the top level comments again.
                openDetailFragmentFromCommentReplies(fm, false);
            }

        } else {
            final Fragment fragmentPlayer = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            // If current fragment implements BackPressable (i.e. can/wanna handle back press)
            // delegate the back press to it
            if (fragmentPlayer instanceof BackPressable) {
                if (!((BackPressable) fragmentPlayer).onBackPressed()) {
                    BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder)
                            .setState(BottomSheetBehavior.STATE_COLLAPSED);
                }
                return;
            }
        }

        if (!browseNavigation.popBackStack()) {
            finish();
        }
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        playbackExcursions.finishResult(requestCode);
        try {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        } finally {
            updatePictureInPicture();
        }
        for (final int i : grantResults) {
            if (i == PackageManager.PERMISSION_DENIED) {
                return;
            }
        }
        if (requestCode == PermissionHelper.POST_NOTIFICATIONS_REQUEST_CODE
                && grantResults.length > 0) {
            NotificationWorker.initialize(this);
        }
    }

    /**
     * Implement the following diagram behavior for the up button.
     * <pre>
     *              +---------------+
     *              |  Main Screen  +----+
     *              +-------+-------+    |
     *                      |            |
     *                      ▲ Up         | Search Button
     *                      |            |
     *                 +----+-----+      |
     *    +------------+  Search  |◄-----+
     *    |            +----+-----+
     *    |   Open          |
     *    |  something      ▲ Up
     *    |                 |
     *    |    +------------+-------------+
     *    |    |                          |
     *    |    |  Video    <->  Channel   |
     *    +---►|  Channel  <->  Playlist  |
     *         |  Video    <->  ....      |
     *         |                          |
     *         +--------------------------+
     * </pre>
     */
    private void onHomeButtonPressed() {
        final FragmentManager fm = getSupportFragmentManager();
        final Fragment fragment = fm.findFragmentById(R.id.fragment_holder);

        if (fragment instanceof CommentRepliesFragment) {
            // Expand DetailsFragment if CommentRepliesFragment was opened
            // and no other CommentRepliesFragments are on top of the back stack
            // to show the top level comments again.
            openDetailFragmentFromCommentReplies(fm, true);
        } else if (fragment instanceof SearchFragment || !browseNavigation.popToSearch()) {
            browseNavigation.popBackStack();
        }
    }

    private void selectService(final int serviceId) {
        ServiceHelper.setSelectedServiceId(this, serviceId);
        ActivityCompat.recreate(this);
    }

    @Override
    public boolean onCreateOptionsMenu(final Menu menu) {
        super.onCreateOptionsMenu(menu);
        menu.add(Menu.NONE, R.id.browse_downloads, Menu.NONE, R.string.downloads);
        menu.add(Menu.NONE, R.id.browse_about, Menu.NONE, R.string.tab_about);
        menu.add(Menu.NONE, R.id.playback_picture_in_picture, Menu.NONE,
                R.string.picture_in_picture);
        toolbarLayoutBinding.toolbarSearchContainer.getRoot().setVisibility(View.GONE);
        updateToolbarNavigation();
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(final Menu menu) {
        final MenuItem action = menu.findItem(R.id.playback_picture_in_picture);
        if (action != null) {
            action.setVisible(PlayerHolder.getInstance().getPlayer()
                    .map(player -> player.videoPlayerSelected() && player.isPlaying()
                            && !player.getCasting().isActive())
                    .orElse(false));
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        if (item.getItemId() == R.id.playback_picture_in_picture) {
            requestPlaybackPictureInPicture();
            return true;
        }
        if (item.getItemId() == R.id.browse_downloads) {
            NavigationHelper.openDownloads(this);
            return true;
        }
        if (item.getItemId() == R.id.browse_about) {
            NavigationHelper.openAbout(this);
            return true;
        }
        if (item.getItemId() == android.R.id.home) {
            onHomeButtonPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void updateToolbarNavigation() {
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar == null) {
            return;
        }

        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_holder);
        if (fragment == null || fragment instanceof MainFragment) {
            actionBar.setDisplayHomeAsUpEnabled(false);
            toolbarLayoutBinding.toolbar.setNavigationOnClickListener(null);
        } else {
            ToolbarNavigationHelper.configureUpNavigation(null, actionBar,
                    toolbarLayoutBinding.toolbar, v -> onHomeButtonPressed());
        }
    }

    private void handleIntent(final Intent intent) {
        try {
            if (NavigationHelper.ACTION_SHOW_MINI_PLAYER.equals(intent.getAction())) {
                final Fragment player = getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_player_holder);
                if (player instanceof VideoDetailFragment detail) {
                    detail.showMiniPlayback();
                } else {
                    openMiniPlayerIfMissing();
                }
                return;
            }
            final BrowseDestination destination = BrowseIntents.decode(this, intent);
            if (destination instanceof BrowseDestination.Stream stream) {
                final String cacheKey = intent.getStringExtra(Player.PLAY_QUEUE_KEY);
                final PlayQueue queue = cacheKey == null ? null
                        : SerializedCache.getInstance().take(cacheKey, PlayQueue.class);
                NavigationHelper.openVideoDetailFragment(getApplicationContext(),
                        getSupportFragmentManager(), stream.getServiceId(), stream.getUrl(),
                        stream.getTitle(), queue, intent.getBooleanExtra(
                                VideoDetailFragment.KEY_SWITCHING_PLAYERS, false));
            } else if (destination instanceof BrowseDestination.Downloads) {
                browseNavigation.selectRoot(BrowseDestination.Library.INSTANCE);
                NavigationHelper.openDownloads(this);
            } else if (destination instanceof BrowseDestination.Home) {
                browseNavigation.selectRoot(destination);
            } else {
                browseNavigation.navigate(destination);
            }
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Handling intent", e);
        }
    }

    private void openMiniPlayerIfMissing() {
        final Fragment fragmentPlayer = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragmentPlayer == null) {
            // We still don't have a fragment attached to the activity. It can happen when a user
            // started popup or background players without opening a stream inside the fragment.
            // Adding it in a collapsed state (only mini player will be visible).
            NavigationHelper.showMiniPlayer(getSupportFragmentManager());
        }
    }

    private void openMiniPlayerUponPlayerStarted() {
        if (getIntent().getSerializableExtra(Constants.KEY_LINK_TYPE,
                StreamingService.LinkType.class) == StreamingService.LinkType.STREAM) {
            // handleIntent() already takes care of opening video detail fragment
            // due to an intent containing a STREAM link
            return;
        }

        if (PlayerHolder.getInstance().isPlayerOpen()) {
            // if the player is already open, no need for a broadcast receiver
            openMiniPlayerIfMissing();
        } else {
            // listen for player start intent being sent around
            broadcastReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(final Context context, final Intent intent) {
                    if (Objects.equals(intent.getAction(),
                            VideoDetailFragment.ACTION_PLAYER_STARTED)
                            && PlayerHolder.getInstance().isPlayerOpen()) {
                        openMiniPlayerIfMissing();
                        updatePictureInPicture();
                        // At this point the player is added 100%, we can unregister. Other actions
                        // are useless since the fragment will not be removed after that.
                        unregisterReceiver(broadcastReceiver);
                        broadcastReceiver = null;
                    }
                }
            };
            final IntentFilter intentFilter = new IntentFilter();
            intentFilter.addAction(VideoDetailFragment.ACTION_PLAYER_STARTED);
            ContextCompat.registerReceiver(this, broadcastReceiver, intentFilter,
                    ContextCompat.RECEIVER_NOT_EXPORTED);

            // If the PlayerHolder is not bound yet, but the service is running, try to bind to it.
            // Once the connection is established, the ACTION_PLAYER_STARTED will be sent.
            PlayerHolder.getInstance().tryBindIfNeeded();
        }
    }

    private void openDetailFragmentFromCommentReplies(
            @NonNull final FragmentManager fm,
            final boolean popBackStack
    ) {
        // obtain the name of the fragment under the replies fragment that's going to be popped
        final Fragment visibleFragment = fm.findFragmentById(R.id.fragment_holder);
        final CommentsInfoItem rootComment =
                visibleFragment instanceof CommentRepliesFragment replies
                        ? replies.getCommentsInfoItem() : null;
        if (popBackStack) {
            browseNavigation.popBackStack();
        }

        final BottomSheetBehavior<FragmentContainerView> behavior = BottomSheetBehavior
                .from(mainBinding.fragmentPlayerHolder);
        // do not return to the comment if the details fragment was closed
        if (behavior.getState() == BottomSheetBehavior.STATE_HIDDEN) {
            return;
        }

        // scroll to the root comment once the bottom sheet expansion animation is finished
        behavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull final View bottomSheet,
                                       final int newState) {
                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    final Fragment detailFragment = fm.findFragmentById(
                            R.id.fragment_player_holder);
                    if (detailFragment instanceof VideoDetailFragment && rootComment != null) {
                        // should always be the case
                        ((VideoDetailFragment) detailFragment).scrollToComment(rootComment);
                    }
                    behavior.removeBottomSheetCallback(this);
                }
            }

            @Override
            public void onSlide(@NonNull final View bottomSheet, final float slideOffset) {
                // not needed, listener is removed once the sheet is expanded
            }
        });

        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private boolean bottomSheetHiddenOrCollapsed() {
        final BottomSheetBehavior<FrameLayout> bottomSheetBehavior =
                BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder);

        final int sheetState = bottomSheetBehavior.getState();
        return sheetState == BottomSheetBehavior.STATE_HIDDEN
                || sheetState == BottomSheetBehavior.STATE_COLLAPSED;
    }

    private void applyToolbarInsets(final View toolbar, final int left, final int top,
                                     final int right, final boolean rtl) {
        final var params = (ViewGroup.MarginLayoutParams) toolbar.getLayoutParams();
        final Rect hinge = libraryHinge.getValue();
        if (hinge == null) {
            params.setMargins(0, 0, 0, 0);
            toolbar.setPadding(left, top, right, 0);
        } else {
            final int[] position = new int[2];
            final View root = mainBinding.getRoot();
            root.getLocationInWindow(position);
            final int endMargin = rtl ? hinge.right - position[0]
                    : root.getWidth() - (hinge.left - position[0]);
            params.setMargins(rtl ? endMargin : 0, 0, rtl ? 0 : endMargin, 0);
            toolbar.setPadding(rtl ? 0 : left, top, rtl ? right : 0, 0);
        }
        toolbar.setLayoutParams(params);
    }

    private void applyWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        final View toolbar = toolbarLayoutBinding.getRoot();
        final ViewGroup.MarginLayoutParams contentParams =
                (ViewGroup.MarginLayoutParams) mainBinding.fragmentHolder.getLayoutParams();
        final int toolbarHeight = contentParams.topMargin;
        ViewCompat.setOnApplyWindowInsetsListener(mainBinding.getRoot(), (view, windowInsets) -> {
            updateBrowseLayout(windowInsets);
            final Insets padding = browseViewportPadding;
            final WindowInsetsCompat viewportInsets = windowInsets.inset(
                    padding.left, padding.top, padding.right, padding.bottom);
            final var bars = viewportInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            final var ime = viewportInsets.getInsets(WindowInsetsCompat.Type.ime());
            final boolean railVisible = mainBinding.browseRail.getVisibility() == View.VISIBLE;
            final boolean barVisible = mainBinding.browseBar.getVisibility() == View.VISIBLE;
            final boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            final int leftInset = railVisible && !rtl ? 0 : bars.left;
            final int rightInset = railVisible && rtl ? 0 : bars.right;
            applyToolbarInsets(toolbar, leftInset, bars.top, rightInset, rtl);
            contentParams.setMargins(leftInset, toolbarHeight + bars.top, rightInset,
                    barVisible ? 0 : Math.max(bars.bottom, ime.bottom));
            mainBinding.fragmentHolder.setLayoutParams(contentParams);
            final ViewGroup.MarginLayoutParams navigationParams =
                    (ViewGroup.MarginLayoutParams) mainBinding.browseNavHost.getLayoutParams();
            navigationParams.setMargins(contentParams.leftMargin, contentParams.topMargin,
                    contentParams.rightMargin, contentParams.bottomMargin);
            mainBinding.browseNavHost.setLayoutParams(navigationParams);
            // The compatibility player handles its own insets inside the current viewport.
            return viewportInsets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(mainBinding.browseContent, (view, insets) -> {
            if (mainBinding.browseBar.getVisibility() != View.VISIBLE) {
                return insets;
            }
            // The bottom bar below the coordinator owns the system navigation inset here.
            final int type = WindowInsetsCompat.Type.navigationBars();
            final Insets navigation = insets.getInsets(type);
            final Insets stableNavigation = insets.getInsetsIgnoringVisibility(type);
            return new WindowInsetsCompat.Builder(insets)
                    .setInsets(type, Insets.of(
                            navigation.left, navigation.top, navigation.right, 0))
                    .setInsetsIgnoringVisibility(type, Insets.of(
                            stableNavigation.left, stableNavigation.top, stableNavigation.right, 0))
                    .build();
        });
        ViewCompat.requestApplyInsets(mainBinding.getRoot());
    }
}
