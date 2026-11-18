package org.schabi.newpipe.fragments.list.comments

import android.content.res.ColorStateList
import android.text.Html
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import io.reactivex.rxjava3.disposables.CompositeDisposable
import java.util.function.Consumer
import kotlinx.coroutines.flow.collect
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.fragments.detail.DetailAvatar
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.text.TextLinkifier
import org.schabi.newpipe.views.NewPipeTextView

internal enum class CommentPaneStatus { Loading, Results, Empty, Error }

internal class ComposeCommentPane(
    private val activity: FragmentActivity,
    legacyList: RecyclerView,
    private val adapter: InfoListAdapter,
    parentComment: CommentsInfoItem?,
    onBack: Runnable?,
    private val loadMore: Runnable,
    onReplies: Consumer<CommentsInfoItem>,
    onSelect: Consumer<CommentsInfoItem>
) {
    private var comments by mutableStateOf(readComments())
    private var scrollRequest by mutableStateOf<Int?>(null)
    private var status by mutableStateOf(CommentPaneStatus.Loading)
    private var canPage by mutableStateOf(false)
    private var paging by mutableStateOf(false)
    private var autoPage by mutableStateOf(true)
    private var emptyLabel by mutableStateOf(R.string.no_comments)
    var scrollTogether by mutableStateOf(true)

    private val observer = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() {
            comments = readComments()
        }
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = onChanged()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = onChanged()
    }

    init {
        val parent = legacyList.parent as ViewGroup
        val index = parent.indexOfChild(legacyList)
        val params = legacyList.layoutParams
        val viewId = legacyList.id
        legacyList.id = View.NO_ID
        parent.removeViewAt(index)
        val view = ComposeView(activity).apply {
            id = viewId
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PvcAppTheme {
                    val connection = rememberNestedScrollInteropConnection()
                    val state = rememberLazyListState()
                    val displayedComments = comments
                    LaunchedEffect(scrollRequest) {
                        val item = scrollRequest ?: return@LaunchedEffect
                        state.scrollToItem(item)
                        scrollRequest = null
                    }
                    LaunchedEffect(state, displayedComments.size, status, canPage, paging, autoPage) {
                        if (status != CommentPaneStatus.Results || !canPage || paging || !autoPage) {
                            return@LaunchedEffect
                        }
                        snapshotFlow {
                            val layout = state.layoutInfo
                            layout.totalItemsCount > 0 &&
                                (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) >= layout.totalItemsCount - 2
                        }.collect { nearEnd ->
                            if (nearEnd) loadMore.run()
                        }
                    }
                    CommentPane(
                        status = status,
                        emptyLabel = stringResource(emptyLabel),
                        state = state,
                        count = displayedComments.size,
                        header = parentComment?.let { item ->
                            {
                                CommentRow(
                                    item = item,
                                    parent = true,
                                    onReplies = {},
                                    onSelect = {},
                                    onAuthor = { NavigationHelper.openCommentAuthorIfPresent(activity, item) }
                                )
                            }
                        },
                        backLabel = if (onBack != null && parentComment != null) {
                            Localization.replyCount(activity, parentComment.replyCount)
                        } else {
                            null
                        },
                        onBack = onBack?.let { it::run },
                        canPage = canPage,
                        paging = paging,
                        onLoadMore = loadMore::run,
                        listModifier = if (scrollTogether) Modifier.nestedScroll(connection) else Modifier
                    ) { index ->
                        val item = displayedComments[index]
                        CommentRow(
                            item = item,
                            onReplies = { onReplies.accept(item) },
                            onSelect = { onSelect.accept(item) },
                            onAuthor = { NavigationHelper.openCommentAuthorIfPresent(activity, item) }
                        )
                    }
                }
            }
        }
        parent.addView(view, index, params)
        adapter.registerAdapterDataObserver(observer)
    }

    fun show(status: CommentPaneStatus, message: Int) {
        this.status = status
        emptyLabel = message
        if (status == CommentPaneStatus.Loading) autoPage = true
    }

    fun updatePaging(hasNext: Boolean, loading: Boolean, failed: Boolean) {
        canPage = hasNext
        paging = loading
        autoPage = !failed
    }

    fun scrollTo(comment: CommentsInfoItem): Boolean {
        val index = findCommentIndex(comments, comment)
        if (index < 0) return false
        scrollRequest = index
        return true
    }

    fun dispose() = adapter.unregisterAdapterDataObserver(observer)

    private fun readComments() = adapter.itemsList.filterIsInstance<CommentsInfoItem>()
}

internal fun findCommentIndex(comments: List<CommentsInfoItem>, comment: CommentsInfoItem): Int {
    val exact = comments.indexOf(comment)
    if (exact >= 0 || comment.commentId.isNullOrEmpty()) return exact
    return comments.indexOfFirst {
        it.serviceId == comment.serviceId && it.url == comment.url && it.commentId == comment.commentId
    }
}

@Composable
internal fun CommentPane(
    status: CommentPaneStatus,
    emptyLabel: String,
    state: LazyListState,
    count: Int,
    header: (@Composable () -> Unit)? = null,
    backLabel: String? = null,
    onBack: (() -> Unit)? = null,
    canPage: Boolean = false,
    paging: Boolean = false,
    onLoadMore: () -> Unit = {},
    listModifier: Modifier = Modifier,
    row: @Composable (Int) -> Unit
) {
    Surface {
        Column(Modifier.fillMaxSize()) {
            if (backLabel != null && onBack != null) {
                TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.comment_replies_back))
                    Text(backLabel, Modifier.padding(start = 8.dp))
                }
            }
            if (status == CommentPaneStatus.Error) return@Column
            if (status == CommentPaneStatus.Loading) {
                header?.invoke()
                CommentProgress()
                return@Column
            }
            LazyColumn(modifier = listModifier.fillMaxSize(), state = state) {
                if (header != null) item("parent") { header() }
                when (status) {
                    CommentPaneStatus.Empty -> item("empty") {
                        Text(emptyLabel, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                    }

                    CommentPaneStatus.Results -> {
                        items(count) { index ->
                            row(index)
                            HorizontalDivider()
                        }
                        if (paging) item("paging") { CommentProgress() }
                        if (canPage && !paging) {
                            item("load") {
                                TextButton(onClick = onLoadMore, modifier = Modifier.padding(horizontal = 8.dp)) {
                                    Text(stringResource(R.string.browse_load_more))
                                }
                            }
                        }
                    }

                    CommentPaneStatus.Error, CommentPaneStatus.Loading -> Unit
                }
            }
        }
    }
}

@Composable
private fun CommentProgress() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CommentRow(
    item: CommentsInfoItem,
    parent: Boolean = false,
    onReplies: () -> Unit,
    onSelect: () -> Unit,
    onAuthor: () -> Unit
) {
    val context = LocalContext.current
    val name = Localization.localizeUserName(item.uploaderName)
    val date = Localization.relativeTimeOrTextual(context, item.uploadDate, item.textualUploadDate)
    var expanded by rememberSaveable(item.commentId, item.commentText.content) { mutableStateOf(parent) }
    val showAvatar = ImageStrategy.shouldLoadImages()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onAuthor)
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showAvatar) DetailAvatar(item.uploaderAvatars)
            Text(Localization.concatenateStrings(name, date), style = MaterialTheme.typography.labelLarge)
        }
        Column(
            Modifier.padding(start = if (showAvatar) 44.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CommentBody(
                item = item,
                expanded = expanded,
                onToggle = if (parent) {
                    null
                } else {
                    {
                        expanded = !expanded
                        onSelect()
                    }
                },
                onAuthor = onAuthor
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painterResource(R.drawable.ic_thumb_up),
                    stringResource(R.string.detail_likes_img_view_description),
                    Modifier.size(16.dp)
                )
                Text(Localization.likeCount(context, item.likeCount), style = MaterialTheme.typography.bodySmall)
                if (item.isPinned) {
                    Icon(
                        painterResource(R.drawable.ic_pin),
                        stringResource(R.string.detail_pinned_comment_view_description),
                        Modifier.size(16.dp)
                    )
                }
                if (item.isHeartedByUploader) {
                    Icon(
                        painterResource(R.drawable.ic_heart),
                        stringResource(R.string.detail_heart_img_view_description),
                        Modifier.size(16.dp)
                    )
                }
                if (!parent && item.replies != null) {
                    TextButton(onClick = onReplies) {
                        Text(Localization.replyCount(context, item.replyCount))
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentBody(
    item: CommentsInfoItem,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    onAuthor: () -> Unit
) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    val body = MaterialTheme.typography.bodyMedium
    val work = remember { CompositeDisposable() }
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { context ->
            NewPipeTextView(context).apply {
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, body.fontSize.value)
                setLinkTextColor(ColorStateList.valueOf(linkColor))
            }
        },
        onReset = null,
        onRelease = { work.clear() },
        update = { view ->
            view.setTextColor(textColor)
            view.maxLines = if (expanded) Int.MAX_VALUE else 2
            if (view.tag !== item) {
                work.clear()
                view.tag = item
                TextLinkifier.fromDescription(
                    view,
                    item.commentText,
                    Html.FROM_HTML_MODE_LEGACY,
                    ServiceHelper.getServiceById(item.serviceId),
                    item.url,
                    work,
                    TextLinkifier.SET_LINK_MOVEMENT_METHOD
                )
            }
            view.setOnClickListener(if (onToggle != null) View.OnClickListener { onToggle() } else null)
            view.setOnLongClickListener {
                if (DeviceUtils.isTv(view.context)) {
                    onAuthor()
                } else {
                    ShareUtils.copyToClipboard(view.context, view.text.toString())
                }
                true
            }
        }
    )
}
