package org.schabi.newpipe.fragments.list.comments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.R;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.ListInfo;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.info_list.ItemViewMode;
import org.schabi.newpipe.pvc.PvcPreferences;
import org.schabi.newpipe.pvc.fragments.PagerHostedListInfoFragment;
import org.schabi.newpipe.pvc.fragments.PvcHostFragment;

/**
 * Shares the paging and retry lifecycle between comments and replies.
 * @param <L> the extractor result containing the comments
 */
abstract class CommentPaneFragment<L extends ListInfo<CommentsInfoItem>>
        extends PagerHostedListInfoFragment<CommentsInfoItem, L> {
    @Nullable
    private ComposeCommentPane pane;

    CommentPaneFragment(final UserAction action) {
        super(action);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_comments, container, false);
    }

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);
        final PvcHostFragment host = PvcHostFragment.findHostOf(this);
        final Runnable onBack = host != null && PvcPreferences
                .commentRepliesInSameWindow(requireContext()) ? host::handleRepliesBackPressed
                : null;
        pane = new ComposeCommentPane(requireActivity(), itemsList, infoListAdapter,
                parentComment(), onBack, this::onScrollToBottom,
                this::onCommentRepliesSelected, this::onItemSelected);
    }

    @Override
    protected ItemViewMode getItemViewMode() {
        return ItemViewMode.LIST;
    }

    @Nullable
    protected CommentsInfoItem parentComment() {
        return null;
    }

    protected int emptyLabel() {
        return R.string.no_comments;
    }

    @Override
    public void showLoading() {
        super.showLoading();
        if (pane != null) {
            pane.show(CommentPaneStatus.Loading, emptyLabel());
            pane.updatePaging(false, false, false);
        }
    }

    @Override
    public void hideLoading() {
        super.hideLoading();
        if (pane != null) {
            pane.show(CommentPaneStatus.Results, emptyLabel());
            pane.updatePaging(hasMoreItems(), false, false);
        }
    }

    @Override
    protected void loadMoreItems() {
        super.loadMoreItems();
        if (pane != null) {
            pane.updatePaging(hasMoreItems(), true, false);
        }
    }

    @Override
    public void handleNextItems(final ListExtractor.InfoItemsPage<CommentsInfoItem> result) {
        super.handleNextItems(result);
        if (!hasMoreItems() && infoListAdapter.getItemsList().isEmpty()
                && result.getErrors().isEmpty()) {
            showEmptyState();
        } else if (pane != null) {
            pane.updatePaging(hasMoreItems(), false, !result.getErrors().isEmpty());
        }
    }

    @Override
    public void showEmptyState() {
        super.showEmptyState();
        if (pane != null) {
            pane.show(CommentPaneStatus.Empty, emptyLabel());
        }
    }

    @Override
    public void handleError() {
        super.handleError();
        if (pane != null) {
            pane.show(CommentPaneStatus.Error, emptyLabel());
        }
    }

    @Override
    public void showSnackBarError(final ErrorInfo info) {
        super.showSnackBarError(info);
        if (pane != null && !isLoading.get()) {
            pane.updatePaging(hasMoreItems(), false, true);
        }
    }

    @Override
    protected void onPagerScrollModeChanged(final boolean nestedScrolling) {
        if (pane != null) {
            pane.setScrollTogether(nestedScrolling);
        }
    }

    protected final boolean scrollToCommentRow(final CommentsInfoItem item) {
        return pane != null && pane.scrollTo(item);
    }

    @Override
    public void onDestroyView() {
        if (pane != null) {
            pane.dispose();
            pane = null;
        }
        super.onDestroyView();
    }
}
