package org.schabi.newpipe.settings.preferencesearch;

import android.graphics.drawable.Drawable;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.recyclerview.widget.RecyclerView;

import org.schabi.newpipe.R;

public final class PreferenceSearchResultHighlighter {
    private PreferenceSearchResultHighlighter() {
    }

    /**
     * Scrolls after preference binding and marks the exact setting for this view's lifetime.
     *
     * @param key the exact preference key
     * @param fragment the settings destination
     */
    public static void highlight(
            final String key,
            final PreferenceFragmentCompat fragment
    ) {
        final Preference preference = fragment.findPreference(key);
        if (preference == null || !preference.isVisible()) {
            return;
        }

        final Drawable previousIcon = preference.getIcon();
        final Drawable marker = AppCompatResources.getDrawable(
                fragment.requireContext(), R.drawable.ic_play_arrow);
        if (marker != null) {
            final var colors = fragment.requireContext().obtainStyledAttributes(
                    new int[]{android.R.attr.textColorPrimary});
            DrawableCompat.setTint(marker.mutate(), colors.getColor(0, 0xff888888));
            colors.recycle();
            preference.setIcon(marker);
            fragment.getViewLifecycleOwner().getLifecycle().addObserver(
                    new DefaultLifecycleObserver() {
                        @Override
                        public void onDestroy(@NonNull final LifecycleOwner owner) {
                            preference.setIcon(previousIcon);
                        }
                    });
        }

        fragment.scrollToPreference(preference);
        final RecyclerView list = fragment.getListView();
        list.post(() -> {
            // Scroll requests made before binding run when the adapter is installed.
            final RecyclerView.Adapter<?> adapter = list.getAdapter();
            if (adapter instanceof PreferenceGroup.PreferencePositionCallback positions) {
                final int position = positions.getPreferenceAdapterPosition(preference);
                if (position != RecyclerView.NO_POSITION) {
                    focusResultOnLayout(list, position);
                }
            }
        });
    }

    private static void focusResultOnLayout(final RecyclerView list, final int position) {
        final var manager = list.getContext().getSystemService(AccessibilityManager.class);
        final boolean touchExploration = manager != null && manager.isTouchExplorationEnabled();
        if (list.isInTouchMode() && !touchExploration) {
            return;
        }
        OneShotPreDrawListener.add(list, () -> focusResult(list, touchExploration, position));
        // A layout is needed even when the destination row was already visible.
        list.requestLayout();
    }

    private static void focusResult(
            final RecyclerView list,
            final boolean touchExploration,
            final int position
    ) {
        final RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        if (holder != null) {
            if (touchExploration) {
                holder.itemView.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } else {
                holder.itemView.requestFocus();
            }
        }
    }
}
