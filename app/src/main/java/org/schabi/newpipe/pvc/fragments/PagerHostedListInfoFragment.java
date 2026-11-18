package org.schabi.newpipe.pvc.fragments;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import org.schabi.newpipe.R;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListInfo;
import org.schabi.newpipe.fragments.detail.DetailPagerViewModel;
import org.schabi.newpipe.fragments.detail.PagerContentSizer;
import org.schabi.newpipe.fragments.detail.PagerScrollPolicy;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.fragments.list.BaseListInfoFragment;
import org.schabi.newpipe.util.DeviceUtils;

/**
 * A list that can be shown inside the detail screen's pager. It follows the pager's content height
 * and the "scroll only below player" setting.
 *
 * @param <I> the type of the listed items
 * @param <L> the type of the list info that provides them
 */
public abstract class PagerHostedListInfoFragment<I extends InfoItem, L extends ListInfo<I>>
        extends BaseListInfoFragment<I, L> {
    protected PagerHostedListInfoFragment(final UserAction errorUserAction) {
        super(errorUserAction);
    }

    @Override
    public void onViewCreated(@NonNull final View rootView, final Bundle savedInstanceState) {
        super.onViewCreated(rootView, savedInstanceState);

        if (!isInDetailPager()) {
            return;
        }
        final PagerContentSizer sizer = new PagerContentSizer();
        final DetailPagerViewModel pager = DetailPagerViewModel.of(this);
        final View list = rootView.findViewById(R.id.items_list);
        pager.getPagerContentHeight().observe(getViewLifecycleOwner(), height -> {
            if (PagerScrollPolicy.scrollsBelowPlayer(DeviceUtils.isLandscape(requireContext()),
                    Boolean.TRUE.equals(pager.getScrollOnlyBelowPlayer().getValue()))) {
                sizer.onContentHeight(list, Math.max(1, height));
            }
        });
        pager.getScrollOnlyBelowPlayer().observe(getViewLifecycleOwner(), scrollOnly -> {
            final boolean landscape = DeviceUtils.isLandscape(requireContext());
            sizer.onScrollMode(list, landscape, scrollOnly);
            onPagerScrollModeChanged(!PagerScrollPolicy.scrollsBelowPlayer(landscape, scrollOnly));
        });
    }

    protected void onPagerScrollModeChanged(final boolean nestedScrolling) {
    }

    private boolean isInDetailPager() {
        for (Fragment parent = getParentFragment(); parent != null;
                parent = parent.getParentFragment()) {
            if (parent instanceof VideoDetailFragment) {
                return true;
            }
        }
        return false;
    }
}
