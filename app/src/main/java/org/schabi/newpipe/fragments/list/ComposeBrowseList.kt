package org.schabi.newpipe.fragments.list

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.recyclerview.widget.RecyclerView
import coil3.util.CoilUtils
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.ui.browse.BrowseLabels
import org.schabi.newpipe.ui.browse.BrowseLayout
import org.schabi.newpipe.ui.browse.BrowseResults
import org.schabi.newpipe.ui.browse.BrowseRow
import org.schabi.newpipe.ui.browse.BrowseStatus
import org.schabi.newpipe.util.DependentPreferenceHelper
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.image.CoilHelper

/**
 * Connects the retained fragment's loader, saved-state data and navigation callbacks to Compose.
 * Adapter notifications are used during the migration so existing callers and StateSaver keep
 * their original source of ordered, unfiltered occurrences.
 */
internal class ComposeBrowseList(
    legacyList: RecyclerView,
    private val adapter: InfoListAdapter,
    header: View?,
    layoutOverride: BrowseLayout?,
    private val allowFilter: Boolean,
    private val loadMore: Runnable,
    private val select: java.util.function.Consumer<InfoItem>,
    private val actions: java.util.function.Consumer<StreamInfoItem>
) {
    private val context = legacyList.context
    private val preferences = SettingsPreferences.get(context)
    private var layoutOverride = layoutOverride
    private var hideLive by mutableStateOf(readHideLive())
    private var layout by mutableStateOf(readLayout())
    private var source by mutableStateOf(adapter.itemsList.toList())
    private val history by lazy { HistoryRecordManager(context) }
    private var status by mutableStateOf(BrowseStatus.Idle)
    private var canLoadMore by mutableStateOf(false)
    private var loadingMore by mutableStateOf(false)
    var nestedScrollingEnabled by mutableStateOf(true)
    var generation by mutableStateOf(0)
    var emptyMessage by mutableStateOf(R.string.no_videos)
    private val observer = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = syncItems()
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = syncItems()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = syncItems()
    }

    init {
        val parent = legacyList.parent as ViewGroup
        val index = parent.indexOfChild(legacyList)
        val params = legacyList.layoutParams
        val id = legacyList.id
        parent.removeViewAt(index)
        val headerContent: (@Composable () -> Unit)? = if (header == null) {
            null
        } else {
            { BrowseHeader(header) }
        }
        val view = ComposeView(context).apply {
            this.id = id
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PvcAppTheme {
                    val raw = source
                    val rows = remember(raw) {
                        raw.mapIndexedNotNull { offset, item -> browseRow(offset, item) }
                    }
                    val nestedScrollModifier = if (nestedScrollingEnabled) {
                        Modifier.nestedScroll(rememberNestedScrollInteropConnection())
                    } else {
                        Modifier
                    }
                    BrowseResults(
                        rows = rows,
                        status = status,
                        layout = layout,
                        labels = BrowseLabels(
                            stringResource(emptyMessage),
                            stringResource(R.string.browse_filtered_empty),
                            stringResource(R.string.browse_hide_live),
                            stringResource(R.string.browse_load_more),
                            stringResource(R.string.more_options)
                        ),
                        hideLive = hideLive,
                        canLoadMore = canLoadMore,
                        loadingMore = loadingMore,
                        generation = generation,
                        showFilter = allowFilter,
                        modifier = nestedScrollModifier,
                        moreIcon = painterResource(R.drawable.ic_more_vert),
                        onHideLiveChanged = {
                            hideLive = it
                            preferences.edit().putBoolean(context.getString(R.string.browse_hide_live_key), it).apply()
                        },
                        onLoadMore = loadMore::run,
                        onSelect = { offset -> raw.getOrNull(offset)?.let(select::accept) },
                        onActions = { offset ->
                            (raw.getOrNull(offset) as? StreamInfoItem)?.let(actions::accept)
                        },
                        thumbnail = { row, modifier -> Thumbnail(raw[row.offset], modifier) },
                        progress = { row -> StreamProgress(raw[row.offset]) },
                        header = headerContent
                    )
                }
            }
        }
        parent.addView(view, index, params)
        adapter.registerAdapterDataObserver(observer)
    }

    fun syncItems() {
        source = adapter.itemsList.toList()
    }

    fun show(next: BrowseStatus, hasMore: Boolean = false) {
        status = next
        canLoadMore = hasMore
        loadingMore = false
    }

    fun paging(hasMore: Boolean, loading: Boolean) {
        canLoadMore = hasMore
        loadingMore = loading
    }

    fun readPreferences(requestedLayout: BrowseLayout?) {
        layoutOverride = requestedLayout
        hideLive = readHideLive()
        layout = readLayout()
    }

    fun dispose() = adapter.unregisterAdapterDataObserver(observer)

    private fun readHideLive() = allowFilter && preferences.getBoolean(context.getString(R.string.browse_hide_live_key), false)

    private fun readLayout(): BrowseLayout = layoutOverride
        ?: when (preferences.getString(context.getString(R.string.list_view_mode_key), null)) {
            context.getString(R.string.list_view_mode_list_key) -> BrowseLayout.List
            context.getString(R.string.list_view_mode_grid_key) -> BrowseLayout.Grid
            context.getString(R.string.list_view_mode_card_key) -> BrowseLayout.Card
            else -> BrowseLayout.Adaptive
        }

    private fun browseRow(offset: Int, item: InfoItem): BrowseRow? {
        val stream = item as? StreamInfoItem
        val live = stream?.let { StreamTypeUtil.isLiveStream(it.streamType) } ?: false
        val badge = when {
            stream == null -> null
            stream.isPaid() -> context.getString(R.string.paid_video)
            stream.duration > 0 -> Localization.getDurationString(stream.duration)
            live -> context.getString(R.string.duration_live)
            else -> null
        }
        val subtitle = when (item) {
            is StreamInfoItem -> item.uploaderName.orEmpty()

            is ChannelInfoItem -> {
                val subscribers = if (item.subscriberCount >= 0) {
                    Localization.shortSubscriberCount(context, item.subscriberCount)
                } else {
                    ""
                }
                val streams = if (item.streamCount >= 0) {
                    Localization.localizeStreamCount(context, item.streamCount)
                } else {
                    ""
                }
                Localization.concatenateStrings(subscribers, streams)
            }

            is PlaylistInfoItem -> Localization.localizeStreamCountMini(context, item.streamCount)

            else -> return null
        }
        val themed = ThemeHelper.getThemeForService(context, item.serviceId)
        val serviceColor = Color(
            ThemeHelper.resolveColorFromAttr(
                android.view.ContextThemeWrapper(context, themed),
                androidx.appcompat.R.attr.colorPrimaryDark
            )
        )
        return BrowseRow(
            offset,
            item.name.orEmpty(),
            subtitle,
            ServiceHelper.getNameOfServiceById(item.serviceId),
            serviceColor,
            badge,
            live,
            stream != null && stream.streamType != StreamType.NONE,
            details = stream?.let { Localization.streamPreviewDetails(context, it) }.orEmpty()
        )
    }

    @Composable
    private fun StreamProgress(item: InfoItem) {
        val stream = item as? StreamInfoItem ?: return
        if (stream.isPaid() || stream.duration <= 0 || StreamTypeUtil.isLiveStream(stream.streamType) ||
            !DependentPreferenceHelper.getPositionsInListsEnabled(context)
        ) {
            return
        }

        var fraction by remember(stream) { mutableStateOf<Float?>(null) }
        DisposableEffect(stream) {
            val request = history.loadStreamState(stream)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ states ->
                    fraction = states.firstOrNull()?.let {
                        (it.progressMillis / (stream.duration * 1_000f)).coerceIn(0f, 1f)
                    }
                }, { fraction = null })
            onDispose(request::dispose)
        }
        fraction?.let { progress -> LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth()) }
    }

    private fun StreamInfoItem.isPaid() = contentAvailability == ContentAvailability.PAID ||
        contentAvailability == ContentAvailability.MEMBERSHIP
}

@Composable
private fun BrowseHeader(header: View) {
    AndroidView(factory = {
        (header.parent as? ViewGroup)?.removeView(header)
        header
    })
}

@Composable
private fun Thumbnail(item: InfoItem, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context -> ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        onReset = null,
        onRelease = CoilUtils::dispose,
        update = { view ->
            when (item) {
                is ChannelInfoItem -> CoilHelper.loadAvatar(view, item.thumbnails)
                is PlaylistInfoItem -> CoilHelper.loadPlaylistThumbnail(view, item.thumbnails)
                else -> CoilHelper.loadThumbnail(view, item.thumbnails)
            }
        }
    )
}
