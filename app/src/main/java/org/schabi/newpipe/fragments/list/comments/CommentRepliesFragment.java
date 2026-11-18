package org.schabi.newpipe.fragments.list.comments;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.App;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.pvc.PvcPreferences;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.Localization;

import java.util.Queue;

import io.reactivex.rxjava3.core.Single;

public final class CommentRepliesFragment extends CommentPaneFragment<CommentRepliesInfo> {
    private static final String STATE_SUFFIX =
            "org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment$$StateSaver";

    public static final String TAG = CommentRepliesFragment.class.getSimpleName();

    CommentsInfoItem commentsInfoItem;

    // Also called by the framework. Saved state restores the parent comment.
    public CommentRepliesFragment() {
        super(UserAction.REQUESTED_COMMENT_REPLIES);
    }

    public CommentRepliesFragment(@NonNull final CommentsInfoItem commentsInfoItem) {
        this();
        this.commentsInfoItem = commentsInfoItem;
        setInitialData(commentsInfoItem.getServiceId(), commentsInfoItem.getUrl(), "");
    }

    @Override
    protected void saveFragmentState(@NonNull final Bundle state) {
        super.saveFragmentState(state);
        state.putSerializable("commentsInfoItem" + STATE_SUFFIX, commentsInfoItem);
    }

    @Override
    protected void restoreFragmentState(@NonNull final Bundle state) {
        super.restoreFragmentState(state);
        state.setClassLoader(getClass().getClassLoader());
        if (state.containsKey("commentsInfoItem" + STATE_SUFFIX)) {
            commentsInfoItem = (CommentsInfoItem)
                    state.getSerializable("commentsInfoItem" + STATE_SUFFIX);
        }
    }

    @Override
    public void writeTo(final Queue<Object> objectsToSave) {
        super.writeTo(objectsToSave);
        objectsToSave.add(commentsInfoItem);
    }

    @Override
    public void readFrom(@NonNull final Queue<Object> savedObjects) throws Exception {
        super.readFrom(savedObjects);
        final CommentsInfoItem saved = (CommentsInfoItem) savedObjects.poll();
        if (saved != null) {
            commentsInfoItem = saved;
        }
    }

    @Override
    protected Single<CommentRepliesInfo> loadResult(final boolean forceLoad) {
        return Single.fromCallable(() -> {
            if (commentsInfoItem == null) {
                throw new IllegalStateException("Missing parent comment");
            }
            return new CommentRepliesInfo(commentsInfoItem,
                    Localization.replyCount(requireContext(), commentsInfoItem.getReplyCount()));
        });
    }

    @Override
    protected Single<ListExtractor.InfoItemsPage<CommentsInfoItem>> loadMoreItemsLogic() {
        return ExtractorHelper.getMoreCommentItems(
                serviceId, commentsInfoItem.getUrl(), currentNextPage);
    }

    @Nullable
    @Override
    protected CommentsInfoItem parentComment() {
        return commentsInfoItem;
    }

    public CommentsInfoItem getCommentsInfoItem() {
        return commentsInfoItem;
    }

    @Override
    public void setTitle(final String title) {
        if (!PvcPreferences.commentRepliesInSameWindow(App.getInstance())) {
            super.setTitle(title);
        }
    }
}
