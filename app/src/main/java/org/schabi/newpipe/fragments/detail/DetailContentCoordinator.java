package org.schabi.newpipe.fragments.detail;

import static org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.COMMENTS;

import android.content.SharedPreferences;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.schabi.newpipe.R;
import org.schabi.newpipe.pvc.fragments.PvcHostFragment;
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.fragments.EmptyFragment;
import org.schabi.newpipe.fragments.list.comments.CommentsFragment;
import org.schabi.newpipe.fragments.list.videos.RelatedItemsFragment;
import org.schabi.newpipe.settings.SettingsPreferences;

import java.util.Objects;

/** Owns detail page selection, content placement and scrolling independently of playback. */
final class DetailContentCoordinator {
    private final Fragment fragment;
    private FragmentVideoDetailBinding binding;
    private TabAdapter pageAdapter;
    private DetailTabStrip tabStrip;
    private static final String COMMENTS_TAB_TAG = "COMMENTS";
    private static final String RELATED_TAB_TAG = "NEXT VIDEO";
    private static final String DESCRIPTION_TAB_TAG = "DESCRIPTION TAB";
    private static final String EMPTY_TAB_TAG = "EMPTY TAB";

    // tabs
    private boolean showComments;
    private boolean showRelatedItems;
    private boolean showDescription;
    private String selectedTabTag;
    private boolean tabSettingsChanged;
    private int tabsServiceId;
    private String tabsUrl;

    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChangeListener =
            this::onPreferenceChanged;

    private void onPreferenceChanged(final SharedPreferences sharedPreferences, final String key) {
        // A preference callback posted before unregistering can outlive the fragment.
        if (!fragment.isAdded()) {
            return;
        }
        if (fragment.getString(R.string.show_comments_key).equals(key)) {
            showComments = sharedPreferences.getBoolean(key, true);
            tabSettingsChanged = true;
        } else if (fragment.getString(R.string.show_next_video_key).equals(key)) {
            showRelatedItems = sharedPreferences.getBoolean(key, true);
            tabSettingsChanged = true;
        } else if (fragment.getString(R.string.show_description_key).equals(key)) {
            showDescription = sharedPreferences.getBoolean(key, true);
            tabSettingsChanged = true;
        }
    }

    DetailContentCoordinator(final Fragment fragment) {
        this.fragment = fragment;
        final SharedPreferences prefs = SettingsPreferences.get(
                fragment.requireContext());
        showComments = prefs.getBoolean(fragment.getString(R.string.show_comments_key), true);
        showRelatedItems = prefs.getBoolean(fragment.getString(R.string.show_next_video_key), true);
        showDescription = prefs.getBoolean(fragment.getString(R.string.show_description_key), true);
        selectedTabTag = prefs.getString(
                fragment.getString(R.string.stream_info_selected_tab_key), COMMENTS_TAB_TAG);
        prefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener);
    }

    void attach(final FragmentVideoDetailBinding viewBinding) {
        binding = viewBinding;
        pageAdapter = new TabAdapter(fragment.getChildFragmentManager());
        binding.viewPager.setAdapter(pageAdapter);
        tabStrip = new DetailTabStrip(binding.tabLayout, binding.viewPager);
    }

    void detach() {
        tabStrip.detach();
        tabStrip = null;
        pageAdapter = null;
        binding = null;
    }

    void destroy() {
        SettingsPreferences.get(fragment.requireContext())
                .unregisterOnSharedPreferenceChangeListener(preferenceChangeListener);
    }

    void saveSelection() {
        if (binding == null) {
            return;
        }
        final String currentTab = pageAdapter.getItemTitle(binding.viewPager.getCurrentItem());
        if (currentTab != null) {
            selectedTabTag = currentTab;
            SettingsPreferences.get(fragment.requireContext()).edit()
                    .putString(fragment.getString(R.string.stream_info_selected_tab_key),
                            currentTab).apply();
        }
    }

    void refreshSettings(final int serviceId, final String url, final String title,
                         final StreamInfo info, final boolean fullscreen) {
        if (tabSettingsChanged) {
            initTabs(serviceId, url, title);
            if (info != null) {
                updateTabs(info, fullscreen);
            }
        }
    }

    void updateRelatedVisibility(final boolean fullscreen, final boolean loading) {
        if (binding.relatedItemsLayout != null) {
            binding.relatedItemsLayout.setVisibility(!showRelatedItems || fullscreen
                    ? View.GONE : loading ? View.INVISIBLE : View.VISIBLE);
        }
    }

    void initTabs(final int serviceId, final String url, final String title) {
        if (pageAdapter.getCount() != 0 && !tabSettingsChanged
                && tabsServiceId == serviceId && Objects.equals(tabsUrl, url)) {
            return;
        }
        tabSettingsChanged = false;
        tabsServiceId = serviceId;
        tabsUrl = url;
        if (pageAdapter.getCount() != 0) {
            selectedTabTag = pageAdapter.getItemTitle(binding.viewPager.getCurrentItem());
        }
        pageAdapter.clearAllItems();

        if (shouldShowComments(serviceId)) {
            pageAdapter.addFragment(PvcHostFragment.newInstance(
                    CommentsFragment.getInstance(serviceId, url, title)), COMMENTS_TAB_TAG,
                    R.string.comments_tab_description);
        }

        if (showRelatedItems && binding.relatedItemsLayout == null) {
            // temp empty fragment. will be updated in handleResult
            pageAdapter.addFragment(EmptyFragment.newInstance(false), RELATED_TAB_TAG,
                    R.string.related_items_tab_description);
        }

        if (showDescription) {
            // temp empty fragment. will be updated in handleResult
            pageAdapter.addFragment(EmptyFragment.newInstance(false), DESCRIPTION_TAB_TAG,
                    R.string.description_tab_description);
        }

        if (pageAdapter.getCount() == 0) {
            pageAdapter.addFragment(EmptyFragment.newInstance(true), EMPTY_TAB_TAG);
        }
        pageAdapter.notifyDataSetUpdate();

        if (pageAdapter.getCount() >= 2) {
            final int position = pageAdapter.getItemPositionByTitle(selectedTabTag);
            if (position != -1) {
                binding.viewPager.setCurrentItem(position);
            }
        }
        tabStrip.update(pageAdapter);
        // the page adapter now contains tabs: show the tab layout
        updateTabLayoutVisibility();
    }

    void updateTabs(@NonNull final StreamInfo info, final boolean fullscreen) {
        if (showRelatedItems) {
            if (binding.relatedItemsLayout == null) { // phone
                pageAdapter.updateItem(RELATED_TAB_TAG, RelatedItemsFragment.getInstance(info));
            } else { // tablet + TV
                fragment.getChildFragmentManager().beginTransaction()
                        .replace(R.id.relatedItemsLayout, RelatedItemsFragment.getInstance(info))
                        .commitAllowingStateLoss();
                binding.relatedItemsLayout.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
            }
        }

        if (showDescription) {
            pageAdapter.updateItem(DESCRIPTION_TAB_TAG, new DescriptionFragment(info));
        }

        binding.viewPager.setVisibility(View.VISIBLE);
        // make sure the tab layout is visible
        updateTabLayoutVisibility();
        pageAdapter.notifyDataSetUpdate();
        tabStrip.update(pageAdapter);
    }

    private boolean shouldShowComments(final int serviceId) {
        try {
            return showComments && NewPipe.getService(serviceId)
                    .getServiceInfo()
                    .getMediaCapabilities()
                    .contains(COMMENTS);
        } catch (final ExtractionException e) {
            return false;
        }
    }

    private void updateTabLayoutVisibility() {
        binding.tabLayout.setVisibility(
                pageAdapter.getCount() >= 2 && binding.viewPager.getVisibility() == View.VISIBLE
                        ? View.VISIBLE : View.GONE);
    }

    public void scrollToTop() {
        binding.appBarLayout.setExpanded(true, true);
    }

    public void scrollToComment(final CommentsInfoItem comment) {
        if (binding == null) {
            return;
        }
        final int commentsTabPos = pageAdapter.getItemPositionByTitle(COMMENTS_TAB_TAG);
        if (commentsTabPos < 0) {
            return;
        }
        for (final Fragment tab : fragment.getChildFragmentManager().getFragments()) {
            final CommentsFragment commentsFragment = resolveCommentsFragment(tab);
            if (commentsFragment != null && commentsFragment.scrollToComment(comment)) {
                binding.appBarLayout.setExpanded(false, false);
                binding.viewPager.setCurrentItem(commentsTabPos, false);
                return;
            }
        }
    }

    @Nullable
    static CommentsFragment resolveCommentsFragment(final Fragment tabFragment) {
        final Fragment resolved = tabFragment instanceof PvcHostFragment
                ? ((PvcHostFragment) tabFragment).getHostedFragment() : tabFragment;
        return resolved instanceof CommentsFragment ? (CommentsFragment) resolved : null;
    }
}
