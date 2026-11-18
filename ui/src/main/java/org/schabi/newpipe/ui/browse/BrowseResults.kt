package org.schabi.newpipe.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class BrowseLayout { Adaptive, List, Grid, Card }
enum class BrowseStatus { Idle, Loading, Results, Empty, Error }

data class BrowseRow(
    val offset: Int,
    val title: String,
    val subtitle: String,
    val service: String,
    val serviceColor: Color,
    val badge: String?,
    val live: Boolean,
    val hasActions: Boolean,
    val details: String = ""
)

data class BrowseLabels(
    val empty: String,
    val filtered: String,
    val hideLive: String,
    val loadMore: String,
    val moreOptions: String
)

/** The display projection keeps the original occurrence and its raw position. */
fun visibleBrowseRows(rows: List<BrowseRow>, hideLive: Boolean): List<BrowseRow> = if (hideLive) rows.filterNot { it.live } else rows

@Composable
fun BrowseResults(
    rows: List<BrowseRow>,
    status: BrowseStatus,
    layout: BrowseLayout,
    labels: BrowseLabels,
    hideLive: Boolean,
    canLoadMore: Boolean,
    loadingMore: Boolean,
    generation: Int,
    showFilter: Boolean = true,
    modifier: Modifier = Modifier,
    moreIcon: Painter,
    onHideLiveChanged: (Boolean) -> Unit,
    onLoadMore: () -> Unit,
    onSelect: (Int) -> Unit,
    onActions: (Int) -> Unit,
    thumbnail: @Composable (BrowseRow, Modifier) -> Unit,
    progress: @Composable (BrowseRow) -> Unit = {},
    header: (@Composable () -> Unit)? = null,
    error: (@Composable () -> Unit)? = null
) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        key(generation) {
            val scroll = rememberLazyGridState()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                when (status) {
                    BrowseStatus.Idle -> Unit

                    BrowseStatus.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                    BrowseStatus.Empty -> {
                        if (header == null) {
                            Text(labels.empty, Modifier.align(Alignment.Center).padding(16.dp))
                        } else {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                header()
                                Text(labels.empty, Modifier.padding(16.dp))
                            }
                        }
                    }

                    BrowseStatus.Error -> Box(Modifier.align(Alignment.Center)) { error?.invoke() }

                    BrowseStatus.Results -> {
                        val visible = remember(rows, hideLive) { visibleBrowseRows(rows, hideLive) }
                        val grid = layout == BrowseLayout.Grid ||
                            (layout == BrowseLayout.Adaptive && maxWidth >= 600.dp)
                        val stacked = grid || layout == BrowseLayout.Card || maxWidth < 320.dp

                        // Demand another page when the user scrolls to the end. If a filter hides
                        // the entire page, the explicit continuation remains available.
                        LaunchedEffect(scroll, canLoadMore, loadingMore, rows.size, hideLive) {
                            if (canLoadMore && !loadingMore && visible.isNotEmpty()) {
                                snapshotFlow {
                                    scroll.isScrollInProgress && !scroll.canScrollForward
                                }.collect { if (it) onLoadMore() }
                            }
                        }

                        LazyVerticalGrid(
                            modifier = Modifier.focusRestorer(),
                            columns = if (grid) GridCells.Adaptive(220.dp) else GridCells.Fixed(1),
                            state = scroll,
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (header != null) {
                                item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
                            }
                            if (showFilter && (rows.any { it.live } || hideLive)) {
                                item(key = "filter", span = { GridItemSpan(maxLineSpan) }) {
                                    FilterChip(
                                        selected = hideLive,
                                        onClick = { onHideLiveChanged(!hideLive) },
                                        label = { Text(labels.hideLive) }
                                    )
                                }
                            }
                            if (visible.isEmpty() && rows.isNotEmpty()) {
                                item(key = "filtered", span = { GridItemSpan(maxLineSpan) }) {
                                    Text(labels.filtered, Modifier.padding(vertical = 16.dp))
                                }
                            }
                            items(visible, key = { it.offset }) { row ->
                                BrowseResultRow(
                                    row,
                                    stacked,
                                    labels.moreOptions,
                                    moreIcon,
                                    { onSelect(row.offset) },
                                    { onActions(row.offset) },
                                    thumbnail,
                                    progress
                                )
                            }
                            if (canLoadMore || loadingMore) {
                                item(key = "continuation", span = { GridItemSpan(maxLineSpan) }) {
                                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                        if (loadingMore) {
                                            CircularProgressIndicator()
                                        } else {
                                            TextButton(onClick = onLoadMore) { Text(labels.loadMore) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseResultRow(
    row: BrowseRow,
    stacked: Boolean,
    actionLabel: String,
    moreIcon: Painter,
    onSelect: () -> Unit,
    onActions: () -> Unit,
    thumbnail: @Composable (BrowseRow, Modifier) -> Unit,
    progress: @Composable (BrowseRow) -> Unit
) {
    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                thumbnail(row, Modifier.fillMaxSize())
                if (row.badge != null) {
                    Text(
                        row.badge,
                        Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .background(Color.Black.copy(alpha = .8f)).padding(horizontal = 4.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            progress(row)
        }
    }
    val description: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.title, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                if (row.subtitle.isNotBlank()) {
                    Text(row.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                }
                if (row.details.isNotBlank()) {
                    Text(row.details, style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(Modifier.size(8.dp).background(row.serviceColor, CircleShape))
                    Text(row.service, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (row.hasActions) {
                IconButton(onClick = onActions) { Icon(moreIcon, contentDescription = actionLabel) }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth().combinedClickable(
            role = Role.Button,
            onClick = onSelect,
            onLongClick = onActions.takeIf { row.hasActions },
            onLongClickLabel = actionLabel.takeIf { row.hasActions }
        ),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        if (stacked) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                artwork(Modifier.fillMaxWidth())
                description()
            }
        } else {
            Row(
                Modifier.padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                artwork(Modifier.width(100.dp))
                Box(Modifier.weight(1f)) { description() }
            }
        }
    }
}
