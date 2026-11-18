package org.schabi.newpipe.fragments.list.channel;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.google.android.material.snackbar.Snackbar;

import org.schabi.newpipe.R;
import org.schabi.newpipe.database.subscription.NotificationMode;
import org.schabi.newpipe.database.subscription.SubscriptionEntity;
import org.schabi.newpipe.databinding.FragmentChannelBinding;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.exceptions.ContentNotSupportedException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.search.filter.FilterItem;
import org.schabi.newpipe.fragments.BaseStateFragment;
import org.schabi.newpipe.local.feed.notifications.NotificationHelper;
import org.schabi.newpipe.local.subscription.SubscriptionManager;
import org.schabi.newpipe.settings.SettingsPreferences;
import org.schabi.newpipe.util.ChannelTabHelper;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.StateSaver;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.util.image.ImageStrategy;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeUnit;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.functions.Action;
import io.reactivex.rxjava3.functions.Consumer;
import io.reactivex.rxjava3.functions.Function;
import io.reactivex.rxjava3.schedulers.Schedulers;
import io.reactivex.rxjava3.subjects.PublishSubject;

public class ChannelFragment extends BaseStateFragment<ChannelInfo>
        implements StateSaver.WriteRead {
    private static final String STATE_SUFFIX =
            "org.schabi.newpipe.fragments.list.channel.ChannelFragment$$StateSaver";

    private static final int BUTTON_DEBOUNCE_INTERVAL = 100;

    protected int serviceId = Constants.NO_SERVICE_ID;
    protected String name;
    protected String url;

    @Override
    protected void saveFragmentState(@NonNull final Bundle state) {
        super.saveFragmentState(state);
        state.putString("name" + STATE_SUFFIX, name);
        state.putInt("serviceId" + STATE_SUFFIX, serviceId);
        state.putString("url" + STATE_SUFFIX, url);
        state.putBoolean("InitialKickTabApplied", initialKickTabApplied);
        retainKickClipFilters();
        state.putSerializable("KickClipTab" + STATE_SUFFIX, retainedKickClips);
    }

    @Override
    protected void restoreFragmentState(@NonNull final Bundle state) {
        super.restoreFragmentState(state);
        if (state.containsKey("name" + STATE_SUFFIX)) {
            name = state.getString("name" + STATE_SUFFIX);
        }
        if (state.containsKey("serviceId" + STATE_SUFFIX)) {
            serviceId = state.getInt("serviceId" + STATE_SUFFIX);
        }
        if (state.containsKey("url" + STATE_SUFFIX)) {
            url = state.getString("url" + STATE_SUFFIX);
        }
        initialKickTabApplied = state.getBoolean("InitialKickTabApplied", false);
        retainedKickClips = (ListLinkHandler) state.getSerializable("KickClipTab" + STATE_SUFFIX);
    }

    private ChannelInfo currentInfo;
    private org.schabi.newpipe.util.SavedState savedState;
    private Disposable currentWorker;
    private final CompositeDisposable disposables = new CompositeDisposable();
    private Disposable subscribeButtonMonitor;
    private SubscriptionManager subscriptionManager;
    private static final int ABOUT_TAB = -1;
    private static final int NO_TAB = Integer.MIN_VALUE;
    private int lastTab;
    private int selectedTabKey = NO_TAB;
    private boolean initialKickTabApplied;
    private ListLinkHandler retainedKickClips;
    private boolean channelContentNotSupported = false;

    /*//////////////////////////////////////////////////////////////////////////
    // Views
    //////////////////////////////////////////////////////////////////////////*/

    private FragmentChannelBinding binding;
    private FragmentPagerAdapter tabAdapter;
    private final List<Fragment> tabFragments = new ArrayList<>();
    private final List<Integer> tabKeys = new ArrayList<>();
    private final List<Long> tabFragmentIds = new ArrayList<>();
    private ChannelPresentation presentation;
    private boolean updatingTabs;
    private final PublishSubject<Object> subscribeClicks = PublishSubject.create();

    private MenuItem menuRssButton;
    private MenuItem menuNotifyButton;
    private SubscriptionEntity channelSubscription;
    private MenuProvider menuProvider;

    public static ChannelFragment getInstance(final int serviceId, final String url,
                                              final String name) {
        final ChannelFragment instance = new ChannelFragment();
        instance.setInitialData(serviceId, url, name);
        return instance;
    }

    private void setInitialData(final int sid, final String u, final String title) {
        this.serviceId = sid;
        this.url = u;
        this.name = !TextUtils.isEmpty(title) ? title : "";
    }


    /*//////////////////////////////////////////////////////////////////////////
    // LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onAttach(@NonNull final Context context) {
        super.onAttach(context);
        subscriptionManager = new SubscriptionManager(activity);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        binding = FragmentChannelBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull final View rootView, final Bundle savedInstanceState) {
        super.onViewCreated(rootView, savedInstanceState);
            menuProvider = new MenuProvider() {
                @Override
                public void onCreateMenu(@NonNull final Menu menu,
                                         @NonNull final MenuInflater inflater) {
                    inflater.inflate(R.menu.menu_channel, menu);

                    if (DEBUG) {
                        Log.d(TAG, "onCreateOptionsMenu() called with: "
                                + "menu = [" + menu + "], inflater = [" + inflater + "]");
                    }

                }

                @Override
                public void onPrepareMenu(@NonNull final Menu menu) {
                    menuRssButton = menu.findItem(R.id.menu_item_rss);
                    menuNotifyButton = menu.findItem(R.id.menu_item_notify);
                    updateRssButton();
                    updateNotifyButton(channelSubscription);
                }

                @Override
                public boolean onMenuItemSelected(@NonNull final MenuItem item) {
                    final int itemId = item.getItemId();
                    if (itemId == R.id.menu_item_notify) {
                        final boolean value = !item.isChecked();
                        item.setEnabled(false);
                        setNotify(value);
                    } else if (itemId == R.id.action_settings) {
                        NavigationHelper.openSettings(requireContext());
                    } else if (itemId == R.id.menu_item_rss) {
                        if (currentInfo != null) {
                            ShareUtils.openUrlInApp(requireContext(), currentInfo.getFeedUrl());
                        }
                    } else if (itemId == R.id.menu_item_openInBrowser) {
                        if (currentInfo != null) {
                            ShareUtils.openUrlInBrowser(requireContext(),
                                    currentInfo.getOriginalUrl());
                        }
                    } else if (itemId == R.id.menu_item_share) {
                        if (currentInfo != null) {
                            final var sharedInfo = currentInfo;
                            ShareUtils.shareText(requireContext(), name,
                                    sharedInfo.getOriginalUrl(), sharedInfo.getAvatars(),
                                    getViewLifecycleOwner(), () -> currentInfo == sharedInfo);
                        }
                    } else {
                        return false;
                    }
                    return true;
                }
            };
            activity.addMenuProvider(menuProvider);
    }

    @Override // called from onViewCreated in BaseFragment.onViewCreated
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);

        tabAdapter = new FragmentPagerAdapter(getChildFragmentManager(),
                FragmentPagerAdapter.BEHAVIOR_SET_USER_VISIBLE_HINT) {
            @Override
            public int getCount() {
                return tabFragments.size();
            }

            @NonNull
            @Override
            public Fragment getItem(final int position) {
                return tabFragments.get(position);
            }

            @Override
            public int getItemPosition(@NonNull final Object object) {
                final int position = tabFragments.indexOf(object);
                return position >= 0 ? position : POSITION_NONE;
            }

            @Override
            public long getItemId(final int position) {
                return tabFragmentIds.get(position);
            }
        };
        presentation = new ChannelPresentation(
                binding.channelMetadata, binding.tabLayout, name == null ? "" : name,
                () -> subscribeClicks.onNext(this), this::openParentChannel,
                position -> binding.viewPager.setCurrentItem(position, true));
        // The saved logical tab key owns selection, even if tab preferences reorder pages.
        binding.viewPager.setSaveEnabled(false);
        binding.viewPager.setAdapter(tabAdapter);
        binding.viewPager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(final int position) {
                presentation.setSelected(position);
                if (!updatingTabs && position < tabKeys.size()) {
                    lastTab = position;
                    selectedTabKey = tabKeys.get(position);
                }
            }
        });
        setTitle(name);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        StateSaver.onDestroy(savedState);
    }

    private void openParentChannel() {
        if (currentInfo == null || TextUtils.isEmpty(currentInfo.getParentChannelUrl())) {
            return;
        }
        try {
            NavigationHelper.openChannelFragment(getFM(), currentInfo.getServiceId(),
                    currentInfo.getParentChannelUrl(), currentInfo.getParentChannelName());
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Opening channel fragment", e);
        }
    }

    @Override
    public void onDestroyView() {
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        disposables.clear();
        if (subscribeButtonMonitor != null) {
            subscribeButtonMonitor.dispose();
            subscribeButtonMonitor = null;
        }
        if (menuProvider != null) {
            activity.removeMenuProvider(menuProvider);
            menuProvider = null;
        }
        binding.viewPager.clearOnPageChangeListeners();
        tabKeys.clear();
        tabFragmentIds.clear();
        tabFragments.clear();
        tabAdapter = null;
        binding = null;
        presentation = null;
        super.onDestroyView();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Channel Subscription
    //////////////////////////////////////////////////////////////////////////*/

    private void monitorSubscription(final ChannelInfo info) {
        final Consumer<Throwable> onError = (final Throwable throwable) -> {
            presentation.setSubscribed(null);
            showSnackBarError(new ErrorInfo(throwable, UserAction.SUBSCRIPTION_GET,
                    "Get subscription status", currentInfo));
        };

        final Observable<List<SubscriptionEntity>> observable = subscriptionManager
                .subscriptionTable()
                .getSubscriptionFlowable(info.getServiceId(), info.getUrl())
                .toObservable();

        disposables.add(observable
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(getSubscribeUpdateMonitor(info), onError));

        disposables.add(observable
                .map(List::isEmpty)
                .distinctUntilChanged()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(isEmpty -> updateSubscribeButton(!isEmpty), onError));

        disposables.add(observable
                .map(List::isEmpty)
                .distinctUntilChanged()
                .skip(1) // channel has just been opened
                .filter(x -> NotificationHelper.areNewStreamsNotificationsEnabled(requireContext()))
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(isEmpty -> {
                    if (!isEmpty) {
                        showNotifySnackbar();
                    }
                }, onError));
    }

    private Function<Object, Object> mapOnSubscribe(final SubscriptionEntity subscription) {
        return (@NonNull final Object o) -> {
            subscriptionManager.insertSubscription(subscription);
            return o;
        };
    }

    private Function<Object, Object> mapOnUnsubscribe(final SubscriptionEntity subscription) {
        return (@NonNull final Object o) -> {
            subscriptionManager.deleteSubscription(subscription);
            return o;
        };
    }

    private void updateSubscription(final ChannelInfo info) {
        if (DEBUG) {
            Log.d(TAG, "updateSubscription() called with: info = [" + info + "]");
        }
        final Action onComplete = () -> {
            if (DEBUG) {
                Log.d(TAG, "Updated subscription: " + info.getUrl());
            }
        };

        final Consumer<Throwable> onError = (@NonNull Throwable throwable) ->
                showSnackBarError(new ErrorInfo(throwable, UserAction.SUBSCRIPTION_UPDATE,
                        "Updating subscription for " + info.getUrl(), info));

        disposables.add(subscriptionManager.updateChannelInfo(info)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(onComplete, onError));
    }

    private Disposable monitorSubscribeButton(final Function<Object, Object> action) {
        final Consumer<Object> onNext = (@NonNull final Object o) -> {
            if (DEBUG) {
                Log.d(TAG, "Changed subscription status to this channel!");
            }
        };

        final Consumer<Throwable> onError = (@NonNull Throwable throwable) ->
                showSnackBarError(new ErrorInfo(throwable, UserAction.SUBSCRIPTION_CHANGE,
                        "Changing subscription for " + currentInfo.getUrl(), currentInfo));

        /* Emit clicks from main thread unto io thread */
        return subscribeClicks
                .subscribeOn(AndroidSchedulers.mainThread())
                .observeOn(Schedulers.io())
                .debounce(BUTTON_DEBOUNCE_INTERVAL, TimeUnit.MILLISECONDS) // Ignore rapid clicks
                .map(action)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(onNext, onError);
    }

    private Consumer<List<SubscriptionEntity>> getSubscribeUpdateMonitor(final ChannelInfo info) {
        return (final List<SubscriptionEntity> subscriptionEntities) -> {
            if (DEBUG) {
                Log.d(TAG, "subscriptionManager.subscriptionTable.doOnNext() called with: "
                        + "subscriptionEntities = [" + subscriptionEntities + "]");
            }
            if (subscribeButtonMonitor != null) {
                subscribeButtonMonitor.dispose();
            }

            if (subscriptionEntities.isEmpty()) {
                if (DEBUG) {
                    Log.d(TAG, "No subscription to this channel!");
                }
                final SubscriptionEntity channel = new SubscriptionEntity();
                channel.setServiceId(info.getServiceId());
                channel.setUrl(info.getUrl());
                channel.setName(info.getName());
                channel.setAvatarUrl(ImageStrategy.imageListToDbUrl(info.getAvatars()));
                channel.setDescription(info.getDescription());
                channel.setSubscriberCount(info.getSubscriberCount());
                channelSubscription = null;
                updateNotifyButton(null);
                subscribeButtonMonitor = monitorSubscribeButton(mapOnSubscribe(channel));
            } else {
                if (DEBUG) {
                    Log.d(TAG, "Found subscription to this channel!");
                }
                channelSubscription = subscriptionEntities.get(0);
                updateNotifyButton(channelSubscription);
                subscribeButtonMonitor =
                        monitorSubscribeButton(mapOnUnsubscribe(channelSubscription));
            }
        };
    }

    private void updateSubscribeButton(final boolean isSubscribed) {
        presentation.setSubscribed(isSubscribed);
    }

    private void updateRssButton() {
        if (menuRssButton == null || currentInfo == null) {
            return;
        }
        menuRssButton.setVisible(!TextUtils.isEmpty(currentInfo.getFeedUrl()));
    }

    private void updateNotifyButton(@Nullable final SubscriptionEntity subscription) {
        if (menuNotifyButton == null) {
            return;
        }
        if (subscription != null) {
            menuNotifyButton.setEnabled(
                    NotificationHelper.areNewStreamsNotificationsEnabled(requireContext())
            );
            menuNotifyButton.setChecked(
                    subscription.getNotificationMode() == NotificationMode.ENABLED
            );
        }

        menuNotifyButton.setVisible(subscription != null);
    }

    private void setNotify(final boolean isEnabled) {
        final Context appContext = requireContext().getApplicationContext();
        disposables.add(
                subscriptionManager
                        .updateNotificationMode(
                                currentInfo.getServiceId(),
                                currentInfo.getUrl(),
                                isEnabled ? NotificationMode.ENABLED : NotificationMode.DISABLED)
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(() -> { }, throwable -> ErrorUtil.reportDetached(
                                appContext, throwable, UserAction.SUBSCRIPTION_UPDATE,
                                "Changing the notification mode of a channel"))
        );
    }

    /**
     * Show a snackbar with the option to enable notifications on new streams for this channel.
     */
    private void showNotifySnackbar() {
        Snackbar.make(binding.getRoot(), R.string.you_successfully_subscribed, Snackbar.LENGTH_LONG)
                .setAction(R.string.get_notified, v -> setNotify(true))
                .setActionTextColor(Color.YELLOW)
                .show();
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    private void retainKickClipFilters() {
        if (serviceId != ServiceList.Kick.getServiceId() || currentInfo == null) {
            return;
        }
        final Fragment clips = findRetainedTab(ChannelTabs.ID_CLIPS);
        if (clips instanceof ChannelTabFragment) {
            final ListLinkHandler handler = ((ChannelTabFragment) clips).tabHandler;
            if (handler != null && handler.getId().equals(currentInfo.getId())) {
                try {
                    // Retain only the lightweight selection, not a raw channel snapshot.
                    retainedKickClips = ServiceList.Kick.getChannelTabLHFactory().fromQuery(
                            handler.getId(), handler.getContentFilters(), handler.getSortFilter());
                } catch (final ParsingException e) {
                    Log.w(TAG, "Could not retain Kick clip filters", e);
                }
            }
        }
    }

    private void updateTabs() {
        retainKickClipFilters();
        updatingTabs = true;
        tabFragments.clear();
        tabKeys.clear();
        tabFragmentIds.clear();
        final List<String> titles = new ArrayList<>();

        if (currentInfo != null && !channelContentNotSupported) {
            final Context context = requireContext();
            final SharedPreferences preferences = SettingsPreferences.get(context);

            ListLinkHandler initialClips = null;
            if (!initialKickTabApplied && serviceId == ServiceList.Kick.getServiceId()) {
                try {
                    final ListLinkHandler requested = ServiceList.Kick.getChannelTabLHFactory()
                            .fromUrl(currentInfo.getOriginalUrl());
                    if (requested.getContentFilters().contains(ChannelTabs.CLIPS)) {
                        initialClips = requested;
                        retainedKickClips = requested;
                    }
                } catch (final ParsingException e) {
                    Log.w(TAG, "Could not resolve initial Kick channel tab", e);
                }
                initialKickTabApplied = true;
            }

            for (final ListLinkHandler linkHandler : currentInfo.getTabs()) {
                final FilterItem tab = linkHandler.getContentFilters().get(0);
                if (ChannelTabHelper.showChannelTab(context, preferences, tab)) {
                    final ListLinkHandler selected;
                    if (tab.equals(ChannelTabs.CLIPS) && initialClips != null) {
                        selected = initialClips;
                        selectedTabKey = tab.getIdentifier();
                    } else if (tab.equals(ChannelTabs.CLIPS) && retainedKickClips != null
                            && retainedKickClips.getId().equals(currentInfo.getId())) {
                        selected = retainedKickClips;
                    } else {
                        selected = linkHandler;
                    }
                    final ChannelTabFragment channelTabFragment = createChannelTab(selected);
                    channelTabFragment.useAsFrontPage(useAsFrontPage);
                    addTab(tab.getIdentifier(), channelTabFragment,
                            context.getString(ChannelTabHelper.getTranslationKey(tab)), titles);
                }
            }

            if (ChannelTabHelper.showChannelTab(
                    context, preferences, R.string.show_channel_tabs_about)) {
                addTab(ABOUT_TAB, new ChannelAboutFragment(currentInfo),
                        context.getString(R.string.channel_tab_about), titles);
            }
        }

        tabAdapter.notifyDataSetChanged();

        if (!tabKeys.isEmpty()) {
            final int retained = tabKeys.indexOf(selectedTabKey);
            lastTab = retained >= 0 ? retained : Math.max(0, Math.min(lastTab, tabKeys.size() - 1));
            selectedTabKey = tabKeys.get(lastTab);
            binding.viewPager.setCurrentItem(lastTab, false);
            presentation.setSelected(lastTab);
        }
        presentation.setTabs(binding.tabLayout, titles);
        updatingTabs = false;
    }

    protected ChannelTabFragment createChannelTab(final ListLinkHandler handler) {
        return ChannelTabFragment.getInstance(serviceId, handler, name);
    }

    private void addTab(final int key, final Fragment fragment, final String title,
                        final List<String> titles) {
        final Fragment restored = findRetainedTab(key);
        tabKeys.add(key);
        titles.add(title);
        if (restored == null) {
            tabFragments.add(fragment);
            tabFragmentIds.add(stableTabId(key));
        } else {
            tabFragments.add(restored);
            final String savedId = restored.getTag().substring(tabTagPrefix().length());
            tabFragmentIds.add(Long.parseLong(savedId));
        }
    }

    private Fragment findRetainedTab(final int key) {
        final var manager = getChildFragmentManager();
        final String prefix = tabTagPrefix();
        final Fragment stable = manager.findFragmentByTag(prefix + stableTabId(key));
        if (stable != null) {
            return stable;
        }
        // Before stable IDs, the pager saved children under their numerical positions.
        for (final Fragment child : manager.getFragments()) {
            final String tag = child.getTag();
            if (tag == null || !tag.startsWith(prefix)) {
                continue;
            }
            if (child instanceof ChannelAboutFragment && key == ABOUT_TAB) {
                return child;
            }
            if (child instanceof ChannelTabFragment) {
                final ListLinkHandler handler = ((ChannelTabFragment) child).tabHandler;
                if (handler != null && handler.getId().equals(currentInfo.getId())
                        && !handler.getContentFilters().isEmpty()
                        && handler.getContentFilters().get(0).getIdentifier() == key) {
                    return child;
                }
            }
        }
        return null;
    }

    private static String tabTagPrefix() {
        return "android:switcher:" + R.id.view_pager + ":";
    }

    private static long stableTabId(final int key) {
        // Leave the original positional IDs available for restored children.
        return 100L + key;
    }


    /*//////////////////////////////////////////////////////////////////////////
    // State Saving
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public String generateSuffix() {
        return "." + System.identityHashCode(currentInfo) + ".channel";
    }

    @Override
    public void writeTo(final Queue<Object> objectsToSave) {
        objectsToSave.add(currentInfo);
    }

    @Override
    public void readFrom(@NonNull final Queue<Object> savedObjects) {
        currentInfo = (ChannelInfo) savedObjects.poll();
    }

    @Override
    public void onSaveInstanceState(final @NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("LastTab", lastTab);
        outState.putInt("SelectedTabKey", selectedTabKey);
        savedState = StateSaver.tryToSave(activity.isChangingConfigurations(), savedState,
                outState, this);
    }

    @Override
    protected void onRestoreInstanceState(@NonNull final Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        lastTab = savedInstanceState.getInt("LastTab", 0);
        selectedTabKey = savedInstanceState.getInt("SelectedTabKey", NO_TAB);
        savedState = StateSaver.tryToRestore(savedInstanceState, this);
    }


    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void doInitialLoadLogic() {
        if (currentInfo == null) {
            startLoading(false);
        } else {
            handleResult(currentInfo);
        }
    }

    @Override
    public void startLoading(final boolean forceLoad) {
        super.startLoading(forceLoad);

        retainKickClipFilters();
        currentInfo = null;
        disposables.clear();
        if (subscribeButtonMonitor != null) {
            subscribeButtonMonitor.dispose();
            subscribeButtonMonitor = null;
        }
        if (tabAdapter.getCount() > 0) {
            final List<Fragment> previousTabs = new ArrayList<>(tabFragments);
            updateTabs();
            final var transaction = getChildFragmentManager().beginTransaction();
            for (final Fragment child : previousTabs) {
                if (child.getTag() != null) {
                    transaction.remove(child);
                }
            }
            transaction.commitNowAllowingStateLoss();
        }
        if (currentWorker != null) {
            currentWorker.dispose();
        }

        runWorker(forceLoad);
    }

    private void runWorker(final boolean forceLoad) {
        currentWorker = ExtractorHelper.getChannelInfo(serviceId, url, forceLoad)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    isLoading.set(false);
                    handleResult(result);
                }, throwable -> showError(new ErrorInfo(throwable, UserAction.REQUESTED_CHANNEL,
                        url == null ? "No URL" : url, serviceId, url)));
    }

    @Override
    public void showLoading() {
        super.showLoading();
        presentation.setInfo(null);
        presentation.setSubscribed(null);
    }

    @Override
    public void handleResult(@NonNull final ChannelInfo result) {
        super.handleResult(result);
        currentInfo = result;
        setInitialData(result.getServiceId(), result.getOriginalUrl(), result.getName());

        presentation.setInfo(result);
        setTitle(name);
        binding.errorContentNotSupported.setVisibility(View.GONE);

        updateRssButton();

        channelContentNotSupported = false;
        for (final Throwable throwable : result.getErrors()) {
            if (throwable instanceof ContentNotSupportedException) {
                channelContentNotSupported = true;
                showEmptyState();
                showContentNotSupportedIfNeeded();
                break;
            }
        }

        disposables.clear();
        if (subscribeButtonMonitor != null) {
            subscribeButtonMonitor.dispose();
        }

        updateTabs();
        updateSubscription(result);
        monitorSubscription(result);
    }

    private void showContentNotSupportedIfNeeded() {
        // channelBinding might not be initialized when handleResult() is called
        // (e.g. after rotating the screen, #6696)
        if (!channelContentNotSupported || binding == null) {
            return;
        }

        binding.errorContentNotSupported.setVisibility(View.VISIBLE);
        binding.channelKaomoji.setText("(︶︹︺)");
        binding.channelKaomoji.setTextSize(TypedValue.COMPLEX_UNIT_SP, 45f);
    }
}
