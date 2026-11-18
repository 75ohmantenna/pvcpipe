package org.schabi.newpipe.fragments.detail;

import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;

import org.schabi.newpipe.pvc.fragments.PvcHostFragment;

import java.util.ArrayList;
import java.util.List;

public class TabAdapter extends FragmentPagerAdapter {
    private static final class TabEntry {
        private Fragment fragment;
        private final String title;
        private final int description;

        TabEntry(final Fragment fragment, final String title, final int description) {
            this.fragment = fragment;
            this.title = title;
            this.description = description;
        }
    }

    private final List<TabEntry> tabs = new ArrayList<>();
    private final FragmentManager fragmentManager;

    public TabAdapter(final FragmentManager fm) {
        // Resume-only behavior crashes when opening a stream enqueued in the background:
        // "Cannot setMaxLifecycle for Fragment not attached to FragmentManager".
        super(fm, BEHAVIOR_SET_USER_VISIBLE_HINT);
        this.fragmentManager = fm;
    }

    @NonNull
    @Override
    public Fragment getItem(final int position) {
        return tabs.get(position).fragment;
    }

    @NonNull
    @Override
    public Object instantiateItem(@NonNull final ViewGroup container, final int position) {
        final Object item = super.instantiateItem(container, position);
        // The comments host may restore its own replies back stack before this adapter exists.
        if (item instanceof PvcHostFragment restored
                && tabs.get(position).fragment instanceof PvcHostFragment) {
            tabs.get(position).fragment = restored;
        }
        return item;
    }

    @Override
    public int getCount() {
        return tabs.size();
    }

    public void addFragment(final Fragment fragment, final String title) {
        addFragment(fragment, title, 0);
    }

    void addFragment(final Fragment fragment, final String title, final int description) {
        tabs.add(new TabEntry(fragment, title, description));
    }

    public void clearAllItems() {
        tabs.clear();
    }

    public void removeItem(final int position) {
        tabs.remove(position == 0 ? 0 : position - 1);
    }

    public void updateItem(final int position, final Fragment fragment) {
        tabs.get(position).fragment = fragment;
    }

    public void updateItem(final String title, final Fragment fragment) {
        final int index = getItemPositionByTitle(title);
        if (index != -1) {
            updateItem(index, fragment);
        }
    }

    @Override
    public int getItemPosition(@NonNull final Object object) {
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).fragment.equals(object)) {
                return i;
            }
        }
        return POSITION_NONE;
    }

    public int getItemPositionByTitle(final String title) {
        for (int i = 0; i < tabs.size(); i++) {
            if (java.util.Objects.equals(tabs.get(i).title, title)) {
                return i;
            }
        }
        return -1;
    }

    @Nullable
    public String getItemTitle(final int position) {
        return position < 0 || position >= tabs.size() ? null : tabs.get(position).title;
    }

    public void notifyDataSetUpdate() {
        notifyDataSetChanged();
    }

    int getDetailTabDescription(final int position) {
        return tabs.get(position).description;
    }

    @Override
    public void destroyItem(@NonNull final ViewGroup container,
                            final int position,
                            @NonNull final Object object) {
        fragmentManager.beginTransaction().remove((Fragment) object).commitNowAllowingStateLoss();
    }
}
