package org.schabi.newpipe.util;

import static android.text.TextUtils.isEmpty;
import static org.schabi.newpipe.util.ListHelper.getUrlStreams;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.jakewharton.processphoenix.ProcessPhoenix;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.NewPipeDatabase;
import org.schabi.newpipe.R;
import org.schabi.newpipe.RouterActivity;
import org.schabi.newpipe.about.AboutActivity;
import org.schabi.newpipe.database.feed.model.FeedGroupEntity;
import org.schabi.newpipe.download.DownloadActivity;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.fragments.MainFragment;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.fragments.list.channel.ChannelFragment;
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment;
import org.schabi.newpipe.fragments.list.kiosk.KioskFragment;
import org.schabi.newpipe.fragments.list.playlist.PlaylistFragment;
import org.schabi.newpipe.fragments.list.search.SearchFragment;
import org.schabi.newpipe.local.feed.FeedFragment;
import org.schabi.newpipe.local.library.LibraryFragment;
import org.schabi.newpipe.local.subscription.SubscriptionFragment;
import org.schabi.newpipe.local.subscription.SubscriptionsImportFragment;
import org.schabi.newpipe.navigation.BrowseDestination;
import org.schabi.newpipe.navigation.BrowseIntents;
import org.schabi.newpipe.navigation.BrowseNavigationHost;
import org.schabi.newpipe.player.PlayQueueActivity;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.PlayerIntentType;
import org.schabi.newpipe.player.PlayerService;
import org.schabi.newpipe.player.PlayerType;
import org.schabi.newpipe.player.TimestampChangeData;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.settings.SettingsActivity;
import org.schabi.newpipe.settings.SettingsPreferences;
import org.schabi.newpipe.util.external_communication.ShareUtils;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

public final class NavigationHelper {
    public static final String MAIN_FRAGMENT_TAG = "main_fragment_tag";
    public static final String SEARCH_FRAGMENT_TAG = "search_fragment_tag";
    public static final String ACTION_SHOW_MINI_PLAYER =
            "org.schabi.newpipe.action.SHOW_MINI_PLAYER";

    private static final String TAG = NavigationHelper.class.getSimpleName();

    private NavigationHelper() {
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Players
    //////////////////////////////////////////////////////////////////////////*/
    /* INTENT */
    @NonNull
    public static <T> Intent getPlayerIntent(@NonNull final Context context,
                                             @NonNull final Class<T> targetClazz,
                                             @Nullable final PlayQueue playQueue,
                                             @NonNull final PlayerIntentType playerIntentType) {
        return getPlayerIntent(context, targetClazz, playQueue, playerIntentType, false);
    }

    @NonNull
    public static <T> Intent getPlayerIntent(@NonNull final Context context,
                                             @NonNull final Class<T> targetClazz,
                                             @Nullable final PlayQueue playQueue,
                                             @NonNull final PlayerIntentType playerIntentType,
                                             final boolean preserveCurrentPosition) {
        final String cacheKey = Optional.ofNullable(playQueue)
                .map(queue -> SerializedCache.getInstance().put(queue, PlayQueue.class))
                .orElse(null);
        return PlayerService.authenticateInternalIntent(context, new Intent(context, targetClazz))
                .putExtra(Player.PLAY_QUEUE_KEY, cacheKey)
                // Only explicit handoffs keep the live clock over their serialized snapshot.
                // A new queue from a timestamp URL must still seek, even for the same video.
                .putExtra(Player.PRESERVE_CURRENT_POSITION, preserveCurrentPosition)
                .putExtra(Player.PLAYER_TYPE, PlayerType.MAIN)
                .putExtra(PlayerService.SHOULD_START_FOREGROUND_EXTRA, true)
                .putExtra(Player.PLAYER_INTENT_TYPE, playerIntentType);
    }

    @NonNull
    public static Intent getPlayerTimestampIntent(@NonNull final Context context,
                                                  @NonNull final TimestampChangeData data) {
        return PlayerService.authenticateInternalIntent(
                context, new Intent(context, PlayerService.class))
                .putExtra(Player.PLAYER_INTENT_TYPE, PlayerIntentType.TimestampChange)
                .putExtra(Player.PLAYER_INTENT_DATA, data);
    }

    @NonNull
    public static <T> Intent getPlayerEnqueueNextIntent(@NonNull final Context context,
                                                        @NonNull final Class<T> targetClazz,
                                                        @Nullable final PlayQueue playQueue) {
        return getPlayerIntent(context, targetClazz, playQueue, PlayerIntentType.EnqueueNext)
                // see comment in `getPlayerEnqueueIntent` as to why `resumePlayback` is false
                .putExtra(Player.RESUME_PLAYBACK, false);
    }

    /* PLAY */
    public static void playOnMainPlayer(final AppCompatActivity activity,
                                        @NonNull final PlayQueue playQueue) {
        final PlayQueueItem item = playQueue.getItem();
        if (item != null) {
            openVideoDetailFragment(activity, activity.getSupportFragmentManager(),
                    item.getServiceId(), item.getUrl(), item.getTitle(), playQueue,
                    false);
        }
    }

    public static void playOnMainPlayer(final Context context,
                                        @NonNull final PlayQueue playQueue,
                                        final boolean switchingPlayers) {
        final PlayQueueItem item = playQueue.getItem();
        if (item != null) {
            openVideoDetail(context,
                    item.getServiceId(), item.getUrl(), item.getTitle(), playQueue,
                    switchingPlayers);
        }
    }

    public static void playInMiniPlayer(final Context context,
                                         final PlayQueue queue,
                                         final boolean resumePlayback) {
        playInMiniPlayer(context, queue, resumePlayback, false);
    }

    public static void playInMiniPlayer(final Context context,
                                         final PlayQueue queue,
                                         final boolean resumePlayback,
                                         final boolean preserveCurrentPosition) {
        final Intent intent = getPlayerIntent(context, PlayerService.class, queue,
                PlayerIntentType.AllOthers, preserveCurrentPosition)
                .putExtra(Player.RESUME_PLAYBACK, resumePlayback)
                .putExtra(Player.PREFER_SMALL_VIDEO, true);
        context.startForegroundService(intent);
        showMiniPlayerActivity(context);
    }

    private static void showMiniPlayerActivity(final Context context) {
        context.startActivity(new Intent(context, MainActivity.class)
                .setAction(ACTION_SHOW_MINI_PLAYER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    public static void playOnBackgroundPlayer(final Context context,
                                              final PlayQueue queue,
                                              final boolean resumePlayback) {
        playOnBackgroundPlayer(context, queue, resumePlayback, false);
    }

    public static void playOnBackgroundPlayer(final Context context,
                                              final PlayQueue queue,
                                              final boolean resumePlayback,
                                              final boolean preserveCurrentPosition) {
        Toast.makeText(context, R.string.background_player_playing_toast, Toast.LENGTH_SHORT)
                .show();

        final Intent intent = getPlayerIntent(context, PlayerService.class, queue,
                PlayerIntentType.AllOthers, preserveCurrentPosition)
                .putExtra(Player.PLAYER_TYPE, PlayerType.AUDIO)
                .putExtra(Player.RESUME_PLAYBACK, resumePlayback);
        context.startForegroundService(intent);
    }

    /* ENQUEUE */
    public static void enqueueOnPlayer(final Context context,
                                       final PlayQueue queue,
                                       final PlayerType playerType) {
        final boolean showMini = playerType == PlayerType.POPUP;
        final PlayerType currentType = PlayerHolder.getInstance().getType();
        final PlayerType destination = showMini
                ? (currentType == PlayerType.AUDIO ? PlayerType.AUDIO : PlayerType.MAIN)
                : playerType;

        Toast.makeText(context, R.string.enqueued, Toast.LENGTH_SHORT).show();

        // when enqueueing `resumePlayback` is always `false` since:
        // - if there is a video already playing, the value of `resumePlayback` just doesn't make
        //   any difference.
        // - if there is nothing already playing, it is useful for the enqueue action to have a
        //   slightly different behaviour than the normal play action: the latter resumes playback,
        //   the former doesn't. (note that enqueue can be triggered when nothing is playing only
        //   by long pressing the video detail fragment, playlist or channel controls
        final Intent intent = getPlayerIntent(context, PlayerService.class, queue,
                PlayerIntentType.Enqueue)
                .putExtra(Player.RESUME_PLAYBACK, false)
                .putExtra(Player.PLAYER_TYPE, destination)
                .putExtra(Player.PREFER_SMALL_VIDEO, showMini);
        context.startForegroundService(intent);
        if (showMini) {
            showMiniPlayerActivity(context);
        }
    }

    public static void enqueueOnPlayer(final Context context, final PlayQueue queue) {
        PlayerType playerType = PlayerHolder.getInstance().getType();
        if (playerType == null) {
            Log.e(TAG, "Enqueueing but no player is open; defaulting to background player");
            playerType = PlayerType.AUDIO;
        }

        enqueueOnPlayer(context, queue, playerType);
    }

    /* ENQUEUE NEXT */
    public static void enqueueNextOnPlayer(final Context context, final PlayQueue queue) {
        PlayerType playerType = PlayerHolder.getInstance().getType();
        if (playerType == null) {
            Log.e(TAG, "Enqueueing next but no player is open; defaulting to background player");
            playerType = PlayerType.AUDIO;
        }
        Toast.makeText(context, R.string.enqueued_next, Toast.LENGTH_SHORT).show();
        final Intent intent = getPlayerEnqueueNextIntent(context, PlayerService.class, queue)
                .putExtra(Player.PLAYER_TYPE, playerType);
        context.startForegroundService(intent);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // External Players
    //////////////////////////////////////////////////////////////////////////*/

    public static void playOnExternalAudioPlayer(@NonNull final Context context,
                                                 @NonNull final StreamInfo info) {
        final List<AudioStream> audioStreams = info.getAudioStreams();
        if (audioStreams == null || audioStreams.isEmpty()) {
            Toast.makeText(context, R.string.audio_streams_empty, Toast.LENGTH_SHORT).show();
            return;
        }

        final List<AudioStream> audioStreamsForExternalPlayers =
                getUrlStreams(audioStreams);
        if (audioStreamsForExternalPlayers.isEmpty()) {
            Toast.makeText(context, R.string.no_audio_streams_available_for_external_players,
                    Toast.LENGTH_SHORT).show();
            return;
        }

        final int index = ListHelper.getDefaultAudioFormat(context, audioStreamsForExternalPlayers);
        final AudioStream audioStream = audioStreamsForExternalPlayers.get(index);

        playOnExternalPlayer(context, info.getName(), info.getUploaderName(), audioStream);
    }

    public static void playOnExternalVideoPlayer(final Context context,
                                                 @NonNull final StreamInfo info) {
        final List<VideoStream> videoStreams = info.getVideoStreams();
        if (videoStreams == null || videoStreams.isEmpty()) {
            Toast.makeText(context, R.string.video_streams_empty, Toast.LENGTH_SHORT).show();
            return;
        }

        final List<VideoStream> videoStreamsForExternalPlayers =
                ListHelper.getSortedStreamVideosList(context,
                        getUrlStreams(videoStreams), null, false, false);
        if (videoStreamsForExternalPlayers.isEmpty()) {
            Toast.makeText(context, R.string.no_video_streams_available_for_external_players,
                    Toast.LENGTH_SHORT).show();
            return;
        }

        final int index = ListHelper.getDefaultResolutionIndex(context,
                videoStreamsForExternalPlayers);

        final VideoStream videoStream = videoStreamsForExternalPlayers.get(index);
        playOnExternalPlayer(context, info.getName(), info.getUploaderName(), videoStream);
    }

    public static void playOnExternalPlayer(@NonNull final Context context,
                                            @Nullable final String name,
                                            @Nullable final String artist,
                                            @NonNull final Stream stream) {
        final DeliveryMethod deliveryMethod = stream.getDeliveryMethod();
        final String mimeType;

        if (!stream.isUrl()) {
            Toast.makeText(context, R.string.selected_stream_external_player_not_supported,
                    Toast.LENGTH_SHORT).show();
            return;
        }

        switch (deliveryMethod) {
            case PROGRESSIVE_HTTP:
                if (stream.getFormat() == null) {
                    if (stream instanceof AudioStream) {
                        mimeType = "audio/*";
                    } else if (stream instanceof VideoStream) {
                        mimeType = "video/*";
                    } else {
                        // This should never be reached, because subtitles are not opened in
                        // external players
                        return;
                    }
                } else {
                    mimeType = stream.getFormat().getMimeType();
                }
                break;
            case HLS:
                mimeType = "application/x-mpegURL";
                break;
            case DASH:
                mimeType = "application/dash+xml";
                break;
            default:
                Toast.makeText(context, R.string.selected_stream_external_player_not_supported,
                        Toast.LENGTH_SHORT).show();
                return;
        }

        final Intent intent = new Intent();
        intent.setAction(Intent.ACTION_VIEW);
        intent.setDataAndType(Uri.parse(stream.getContent()), mimeType);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        intent.putExtra("title", name);
        intent.putExtra("artist", artist);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        resolveActivityOrAskToInstall(context, intent);
    }

    public static void resolveActivityOrAskToInstall(@NonNull final Context context,
                                                     @NonNull final Intent intent) {
        if (!ShareUtils.tryOpenIntentInApp(context, intent)) {
            if (context instanceof Activity) {
                new AlertDialog.Builder(context)
                        .setMessage(R.string.no_player_found)
                        .setPositiveButton(R.string.install, (dialog, which) ->
                                ShareUtils.openUrlInApp(context,
                                        context.getString(R.string.vlc_website)))
                        .setNegativeButton(R.string.cancel, (dialog, which) ->
                                Log.i("NavigationHelper", "You unlocked a secret unicorn."))
                        .show();
            } else {
                Toast.makeText(context, R.string.no_player_found_toast, Toast.LENGTH_LONG).show();
            }
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Through FragmentManager
    //////////////////////////////////////////////////////////////////////////*/

    @SuppressLint("CommitTransaction")
    private static FragmentTransaction defaultTransaction(final FragmentManager fragmentManager) {
        return fragmentManager.beginTransaction()
                .setCustomAnimations(R.animator.custom_fade_in, R.animator.custom_fade_out,
                        R.animator.custom_fade_in, R.animator.custom_fade_out);
    }

    private static boolean navigateIfHosted(final FragmentManager fragments,
                                            final BrowseDestination destination) {
        final BrowseNavigationHost host = BrowseNavigationHost.find(fragments);
        if (host == null) {
            return false;
        }
        host.navigate(destination);
        return true;
    }

    public static void popBrowseDestination(final FragmentManager fragments) {
        final BrowseNavigationHost host = BrowseNavigationHost.find(fragments);
        if (host == null) {
            fragments.popBackStackImmediate();
        } else {
            host.popBackStack();
        }
    }

    public static void gotoMainFragment(final FragmentManager fragmentManager) {
        final BrowseNavigationHost host = BrowseNavigationHost.find(fragmentManager);
        if (host != null) {
            host.selectRoot(BrowseDestination.Home.INSTANCE);
            return;
        }
        if (!gotoExistingBrowseRoot(fragmentManager, MAIN_FRAGMENT_TAG)) {
            openMainFragment(fragmentManager);
        }
    }

    private static boolean gotoExistingBrowseRoot(final FragmentManager fragments,
                                                 final String name) {
        if (fragments.popBackStackImmediate(name, 0)) {
            return true;
        }
        final int entries = fragments.getBackStackEntryCount();
        return entries > 0 && name.equals(fragments.getBackStackEntryAt(entries - 1).getName());
    }

    public static void openMainFragment(final FragmentManager fragmentManager) {
        final BrowseNavigationHost host = BrowseNavigationHost.find(fragmentManager);
        if (host != null) {
            host.selectRoot(BrowseDestination.Home.INSTANCE);
            return;
        }
        InfoCache.getInstance().trimCache();

        fragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, new MainFragment())
                .addToBackStack(MAIN_FRAGMENT_TAG)
                .commit();
    }

    public static boolean tryGotoSearchFragment(final FragmentManager fragmentManager) {
        final BrowseNavigationHost host = BrowseNavigationHost.find(fragmentManager);
        if (host != null) {
            return host.popToSearch();
        }
        if (MainActivity.DEBUG) {
            for (int i = 0; i < fragmentManager.getBackStackEntryCount(); i++) {
                Log.d("NavigationHelper", "tryGoToSearchFragment() [" + i + "]"
                        + " = [" + fragmentManager.getBackStackEntryAt(i) + "]");
            }
        }

        return gotoExistingBrowseRoot(fragmentManager, SEARCH_FRAGMENT_TAG);
    }

    public static void openSearchFragment(final FragmentManager fragmentManager,
                                          final int serviceId, final String searchString) {
        final String query = searchString == null ? "" : searchString;
        if (navigateIfHosted(fragmentManager, new BrowseDestination.Search(serviceId, query))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, SearchFragment.getInstance(serviceId, searchString))
                .addToBackStack(SEARCH_FRAGMENT_TAG)
                .commit();
    }

    public static void expandMainPlayer(final Context context) {
        context.sendBroadcast(new Intent(VideoDetailFragment.ACTION_SHOW_MAIN_PLAYER)
                .setPackage(context.getPackageName()));
    }

    public static void sendPlayerStartedEvent(final Context context) {
        context.sendBroadcast(new Intent(VideoDetailFragment.ACTION_PLAYER_STARTED)
                .setPackage(context.getPackageName()));
    }

    public static void showMiniPlayer(final FragmentManager fragmentManager) {
        final VideoDetailFragment instance = VideoDetailFragment.getInstanceInCollapsedState();
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_player_holder, instance)
                .runOnCommit(() -> sendPlayerStartedEvent(instance.requireActivity()))
                .commitAllowingStateLoss();
    }

    private interface RunnableWithVideoDetailFragment {
        void run(VideoDetailFragment detailFragment);
    }

    public static void openVideoDetailFragment(@NonNull final Context context,
                                               @NonNull final FragmentManager fragmentManager,
                                               final int serviceId,
                                               @Nullable final String url,
                                               @NonNull final String title,
                                               @Nullable final PlayQueue playQueue,
                                               final boolean switchingPlayers) {

        final boolean autoPlay;
        @Nullable final PlayerType playerType = PlayerHolder.getInstance().getType();
        if (playerType == null) {
            // no player open
            autoPlay = PlayerHelper.isAutoplayAllowedByUser(context);
        } else if (switchingPlayers) {
            // switching player to main player
            autoPlay = PlayerHolder.getInstance().isPlaying(); // keep play/pause state
        } else if (playerType == PlayerType.MAIN) {
            // opening new stream while already playing in main player
            autoPlay = PlayerHelper.isAutoplayAllowedByUser(context);
        } else {
            // opening new stream while already playing in another player
            autoPlay = false;
        }

        final RunnableWithVideoDetailFragment onVideoDetailFragmentReady = detailFragment -> {
            expandMainPlayer(detailFragment.requireActivity());
            detailFragment.setAutoPlay(autoPlay);
            if (switchingPlayers) {
                // Situation when user switches from players to main player. All needed data is
                // here, we can start watching (assuming newQueue equals playQueue).
                // Starting directly in fullscreen if the previous player type was popup.
                detailFragment.openVideoPlayer(playerType == PlayerType.POPUP
                        || PlayerHelper.isStartMainPlayerFullscreenEnabled(context));
            } else {
                detailFragment.selectAndLoadVideo(serviceId, url, title, playQueue);
            }
            detailFragment.scrollToTop();
        };

        final Fragment fragment = fragmentManager.findFragmentById(R.id.fragment_player_holder);
        if (fragment instanceof VideoDetailFragment && fragment.isVisible()) {
            onVideoDetailFragmentReady.run((VideoDetailFragment) fragment);
        } else {
            // Specify no url here, otherwise the VideoDetailFragment will start loading the
            // stream automatically if it's the first time it is being opened, but then
            // onVideoDetailFragmentReady will kick in and start another loading process.
            // See VideoDetailFragment.wasCleared() and its usage in doInitialLoadLogic().
            final VideoDetailFragment instance = VideoDetailFragment
                    .getInstance(serviceId, null, title, playQueue);
            instance.setAutoPlay(autoPlay);

            defaultTransaction(fragmentManager)
                    .replace(R.id.fragment_player_holder, instance)
                    .runOnCommit(() -> onVideoDetailFragmentReady.run(instance))
                    .commit();
        }
    }

    public static void openChannelFragment(final FragmentManager fragmentManager,
                                           final int serviceId, final String url,
                                           @NonNull final String name) {
        if (navigateIfHosted(fragmentManager,
                new BrowseDestination.Channel(serviceId, url, name == null ? "" : name))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, ChannelFragment.getInstance(serviceId, url, name))
                .addToBackStack(null)
                .commit();
    }

    public static void openChannelFragment(@NonNull final Fragment fragment,
                                           @NonNull final StreamInfoItem item,
                                           final String uploaderUrl) {
        // For some reason `getParentFragmentManager()` doesn't work, but this does.
        openChannelFragment(
                fragment.requireActivity().getSupportFragmentManager(),
                item.getServiceId(), uploaderUrl, item.getUploaderName());
    }

    /**
     * Opens the comment author channel fragment, if the {@link CommentsInfoItem#getUploaderUrl()}
     * of {@code comment} is non-null. Shows a UI-error snackbar if something goes wrong.
     *
     * @param activity the activity with the fragment manager and in which to show the snackbar
     * @param comment the comment whose uploader/author will be opened
     */
    public static void openCommentAuthorIfPresent(@NonNull final FragmentActivity activity,
                                                  @NonNull final CommentsInfoItem comment) {
        if (isEmpty(comment.getUploaderUrl())) {
            return;
        }
        try {
            openChannelFragment(activity.getSupportFragmentManager(), comment.getServiceId(),
                    comment.getUploaderUrl(), comment.getUploaderName());
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(activity, "Opening channel fragment", e);
        }
    }

    public static void openCommentRepliesFragment(@NonNull final FragmentActivity activity,
                                                  @NonNull final CommentsInfoItem comment) {
        final BrowseNavigationHost host = BrowseNavigationHost.find(
                activity.getSupportFragmentManager());
        if (host != null) {
            host.openCommentReplies(comment);
            return;
        }
        closeCommentRepliesFragments(activity);
        defaultTransaction(activity.getSupportFragmentManager())
                .replace(R.id.fragment_holder, new CommentRepliesFragment(comment),
                        CommentRepliesFragment.TAG)
                .addToBackStack(CommentRepliesFragment.TAG)
                .commit();
    }

    /**
     * Removes currently added {@link CommentRepliesFragment}s and pops consecutive
     * reply-fragment entries at the top of the back stack. Entries deeper in the
     * back stack are not popped.
     * @param activity the activity in which to close the CommentRepliesFragments
     */
    public static void closeCommentRepliesFragments(@NonNull final FragmentActivity activity) {
        final FragmentManager fm = activity.getSupportFragmentManager();
        final BrowseNavigationHost host = BrowseNavigationHost.find(fm);
        if (host != null) {
            host.closeCommentReplies();
            return;
        }

        // Remove currently added reply fragments, including ones beneath another fragment.
        final FragmentTransaction tx = defaultTransaction(fm);
        boolean removed = false;
        for (final Fragment fragment : fm.getFragments()) {
            if (fragment != null && CommentRepliesFragment.TAG.equals(fragment.getTag())) {
                tx.remove(fragment);
                removed = true;
            }
        }
        if (removed) {
            tx.commit();
        }

        // Only pop back stack entries named CommentRepliesFragment.TAG if they are at the top.
        while (fm.getBackStackEntryCount() > 0
                && CommentRepliesFragment.TAG.equals(
                        fm.getBackStackEntryAt(fm.getBackStackEntryCount() - 1).getName()
                    )
        ) {
            fm.popBackStackImmediate(CommentRepliesFragment.TAG,
                    FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }

    }

    public static void openPlaylistFragment(final FragmentManager fragmentManager,
                                            final int serviceId, final String url,
                                            @NonNull final String name) {
        if (navigateIfHosted(fragmentManager,
                new BrowseDestination.RemotePlaylist(serviceId, url, name == null ? "" : name))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, PlaylistFragment.getInstance(serviceId, url, name))
                .addToBackStack(null)
                .commit();
    }

    public static void openFeedFragment(final FragmentManager fragmentManager) {
        openFeedFragment(fragmentManager, FeedGroupEntity.GROUP_ALL_ID, null);
    }

    public static void openFeedFragment(final FragmentManager fragmentManager, final long groupId,
                                        @Nullable final String groupName) {
        if (navigateIfHosted(fragmentManager, new BrowseDestination.Feed(groupId, groupName))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, FeedFragment.newInstance(groupId, groupName))
                .addToBackStack(null)
                .commit();
    }

    public static void openBookmarksFragment(final FragmentManager fragmentManager) {
        if (navigateIfHosted(fragmentManager, BrowseDestination.Library.INSTANCE)) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, new LibraryFragment())
                .addToBackStack(null)
                .commit();
    }

    public static void openSubscriptionFragment(final FragmentManager fragmentManager) {
        if (navigateIfHosted(fragmentManager, BrowseDestination.Subscriptions.INSTANCE)) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, new SubscriptionFragment())
                .addToBackStack(null)
                .commit();
    }

    public static void openKioskFragment(final FragmentManager fragmentManager, final int serviceId,
                                         final String kioskId) throws ExtractionException {
        if (navigateIfHosted(fragmentManager, new BrowseDestination.Kiosk(serviceId, kioskId))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, KioskFragment.getInstance(serviceId, kioskId))
                .addToBackStack(null)
                .commit();
    }

    public static void openLocalPlaylistFragment(final FragmentManager fragmentManager,
                                                 final long playlistId, final String name) {
        if (navigateIfHosted(fragmentManager,
                new BrowseDestination.LocalPlaylist(playlistId, name))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, LibraryFragment.forPlaylist(playlistId, name))
                .addToBackStack(null)
                .commit();
    }

    public static void openStatisticFragment(final FragmentManager fragmentManager) {
        if (navigateIfHosted(fragmentManager, BrowseDestination.History.INSTANCE)) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, LibraryFragment.forHistory())
                .addToBackStack(null)
                .commit();
    }

    public static void openSubscriptionsImportFragment(final FragmentManager fragmentManager,
                                                       final int serviceId) {
        if (navigateIfHosted(fragmentManager,
                new BrowseDestination.ImportSubscriptions(serviceId))) {
            return;
        }
        defaultTransaction(fragmentManager)
                .replace(R.id.fragment_holder, SubscriptionsImportFragment.getInstance(serviceId))
                .addToBackStack(null)
                .commit();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Through Intents
    //////////////////////////////////////////////////////////////////////////*/

    public static void openSearch(final Context context, final int serviceId,
                                  final String searchString) {
        context.startActivity(BrowseIntents.searchIntent(context, serviceId, searchString));
    }

    public static void openVideoDetail(final Context context,
                                       final int serviceId,
                                       final String url,
                                       @NonNull final String title,
                                       @Nullable final PlayQueue playQueue,
                                       final boolean switchingPlayers) {

        final Intent intent = getStreamIntent(context, serviceId, url, title)
                .putExtra(VideoDetailFragment.KEY_SWITCHING_PLAYERS, switchingPlayers);

        if (playQueue != null) {
            final String cacheKey = SerializedCache.getInstance().put(playQueue, PlayQueue.class);
            if (cacheKey != null) {
                intent.putExtra(Player.PLAY_QUEUE_KEY, cacheKey);
            }
        }
        context.startActivity(intent);
    }

    /**
     * Opens {@link ChannelFragment}.
     * Use this instead of {@link #openChannelFragment(FragmentManager, int, String, String)}
     * when no fragments are used / no FragmentManager is available.
     * @param context
     * @param serviceId
     * @param url
     * @param title
     */
    public static void openChannelFragmentUsingIntent(final Context context,
                                                      final int serviceId,
                                                      final String url,
                                                      @NonNull final String title) {
        final Intent intent = BrowseIntents.linkIntent(context,
                new BrowseDestination.Channel(serviceId, url, title));
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static void openMainActivity(final Context context) {
        final Intent mIntent = new Intent(context, MainActivity.class);
        mIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        mIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
        context.startActivity(mIntent);
    }

    public static void openRouterActivity(final Context context, final String url) {
        final Intent mIntent = new Intent(context, RouterActivity.class);
        mIntent.setData(Uri.parse(url));
        context.startActivity(mIntent);
    }

    public static void openAbout(final Context context) {
        final Intent intent = new Intent(context, AboutActivity.class);
        context.startActivity(intent);
    }

    public static void openSettings(final Context context) {
        final Intent intent = new Intent(context, SettingsActivity.class);
        MainActivity.launchPlaybackExcursion(context, () -> {
            context.startActivity(intent);
            return true;
        });
    }

    public static void openDownloads(final Activity activity) {
        final Intent intent = new Intent(activity, DownloadActivity.class);
        activity.startActivity(intent);
    }

    public static Intent getPlayQueueActivityIntent(final Context context) {
        return new Intent(context, PlayQueueActivity.class);
    }

    public static void openPlayQueue(final Context context) {
        final Intent intent = new Intent(context, PlayQueueActivity.class);
        context.startActivity(intent);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Link handling
    //////////////////////////////////////////////////////////////////////////*/

    public static Intent getIntentByLink(final Context context, final String url)
            throws ExtractionException {
        return BrowseIntents.linkIntent(context, BrowseIntents.resolveLink(url));
    }

    public static Intent getIntentByLink(final Context context,
                                         final StreamingService service,
                                         final String url) throws ExtractionException {
        return BrowseIntents.linkIntent(context, BrowseIntents.resolveLink(service, url));
    }

    public static Intent getChannelIntent(final Context context,
                                          final int serviceId,
                                          final String url) {
        return BrowseIntents.linkIntent(context, new BrowseDestination.Channel(serviceId, url, ""));
    }

    public static Intent getStreamIntent(final Context context,
                                         final int serviceId,
                                         final String url,
                                         @Nullable final String title) {
        return BrowseIntents.linkIntent(context,
                new BrowseDestination.Stream(serviceId, url, title == null ? "" : title))
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /**
     * Finish this <code>Activity</code> as well as all <code>Activities</code> running below it
     * and then start <code>MainActivity</code>.
     *
     * @param activity the activity to finish
     */
    public static void restartApp(final Activity activity) {
        try {
            SettingsPreferences.flush(activity);
        } catch (final IOException e) {
            ErrorUtil.showUiErrorSnackbar(activity, "Saving settings before restart", e);
            return;
        }
        NewPipeDatabase.close();

        ProcessPhoenix.triggerRebirth(activity.getApplicationContext());
    }
}
