package org.schabi.newpipe.ui.feed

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.schabi.newpipe.design.PvcSpacing

enum class FeedLayout { Auto, List, Grid, Card }

data class FeedRow(
    val id: Long,
    val title: String,
    val service: String,
    val details: String,
    val thumbnail: String?,
    val playback: Float? = null,
    val highlighted: Boolean = false,
    val accent: Color? = null,
    val actionsAvailable: Boolean = true
)

data class FeedGroupChoice(val id: Long, val name: String)

data class FeedScreenState(
    val rows: List<FeedRow> = emptyList(),
    val updated: String = "",
    val notLoaded: String? = null,
    val refresh: FeedProgress? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val groups: List<FeedGroupChoice> = emptyList(),
    val groupId: Long? = null
)

data class FeedProgress(val text: String, val fraction: Float? = null)

data class FeedScreenLabels(
    val refresh: String,
    val cancelRefresh: String,
    val filters: String,
    val subscriptions: String,
    val newItems: String,
    val empty: String,
    val details: String,
    val group: String
)

data class FeedActions(
    val refresh: () -> Unit,
    val cancel: () -> Unit,
    val filters: () -> Unit,
    val subscriptions: () -> Unit,
    val openStream: (Long) -> Unit,
    val streamDetails: (Long) -> Unit,
    val clearHighlights: () -> Unit,
    val openGroup: (Long) -> Unit
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun FeedScreen(
    state: FeedScreenState,
    labels: FeedScreenLabels,
    actions: FeedActions,
    layout: FeedLayout,
    thumbnail: @Composable (String?, Modifier) -> Unit = ::FeedPlaceholder
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var focusId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showGroups by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        PullToRefreshBox(
            isRefreshing = state.refresh != null,
            onRefresh = actions.refresh,
            modifier = Modifier.fillMaxSize(),
            indicator = {}
        ) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                // Leave the saved lazy index untouched until the first Room snapshot arrives.
                if (state.loading && state.rows.isEmpty()) {
                    Column(Modifier.widthIn(max = PvcSpacing.readableWidth).fillMaxWidth().padding(PvcSpacing.medium)) {
                        FeedStatus(state)
                        if (state.refresh != null) {
                            TextButton(actions.cancel, Modifier.testTag("feed-cancel")) { Text(labels.cancelRefresh) }
                        }
                    }
                    return@BoxWithConstraints
                }
                val grid = layout == FeedLayout.Grid || (layout == FeedLayout.Auto && maxWidth >= 640.dp)
                val columns = if (grid) GridCells.Adaptive(250.dp) else GridCells.Fixed(1)
                LazyVerticalGrid(
                    columns = columns,
                    state = gridState,
                    modifier = Modifier.widthIn(max = if (grid) 1180.dp else PvcSpacing.readableWidth)
                        .fillMaxSize().testTag("pvcpipe_feed_list"),
                    contentPadding = PaddingValues(PvcSpacing.medium),
                    verticalArrangement = Arrangement.spacedBy(PvcSpacing.small),
                    horizontalArrangement = Arrangement.spacedBy(PvcSpacing.small)
                ) {
                    item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                            FeedActionPair(
                                first = { modifier ->
                                    if (state.refresh == null) {
                                        Button(actions.refresh, modifier.testTag("feed-refresh")) { Text(labels.refresh) }
                                    } else {
                                        Button(actions.cancel, modifier.testTag("feed-cancel")) { Text(labels.cancelRefresh) }
                                    }
                                },
                                second = { modifier ->
                                    TextButton(actions.filters, modifier.testTag("feed-filters")) { Text(labels.filters) }
                                }
                            )
                            if (state.groups.isEmpty()) {
                                TextButton(actions.subscriptions, Modifier.fillMaxWidth()) { Text(labels.subscriptions) }
                            } else {
                                FeedActionPair(
                                    first = { modifier ->
                                        Box(modifier) {
                                            TextButton(
                                                onClick = { showGroups = true },
                                                modifier = Modifier.fillMaxWidth().semantics { contentDescription = labels.group }
                                            ) {
                                                Text(state.groups.firstOrNull { it.id == state.groupId }?.name ?: labels.group)
                                            }
                                            DropdownMenu(showGroups, { showGroups = false }) {
                                                state.groups.forEach { group ->
                                                    DropdownMenuItem(
                                                        text = { Text(group.name) },
                                                        onClick = {
                                                            showGroups = false
                                                            if (state.groupId != group.id) actions.openGroup(group.id)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    second = { modifier ->
                                        TextButton(actions.subscriptions, modifier) { Text(labels.subscriptions) }
                                    }
                                )
                            }
                            FeedStatus(state)
                            if (state.rows.any { it.highlighted }) {
                                TextButton(onClick = {
                                    actions.clearHighlights()
                                    scope.launch { gridState.scrollToItem(0) }
                                }) { Text(labels.newItems) }
                            }
                        }
                    }
                    if (state.rows.isEmpty() && !state.loading && state.refresh == null && state.error == null) {
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            Text(labels.empty, Modifier.padding(PvcSpacing.medium).semantics { liveRegion = LiveRegionMode.Polite })
                        }
                    }
                    items(state.rows, key = { it.id }) { row ->
                        FeedStream(
                            row,
                            grid || layout == FeedLayout.Card,
                            labels.details,
                            onClick = {
                                focusId = row.id
                                actions.openStream(row.id)
                            },
                            focusModifier = returnFocusToRow(focusId == row.id),
                            onDetails = { actions.streamDetails(row.id) },
                            thumbnail = thumbnail
                        )
                    }
                }
                if (gridState.firstVisibleItemIndex > 0 && state.refresh != null) {
                    Surface(
                        modifier = Modifier.widthIn(max = if (grid) 1180.dp else PvcSpacing.readableWidth)
                            .fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            Modifier.padding(horizontal = PvcSpacing.medium),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(PvcSpacing.small)
                        ) {
                            Box(Modifier.weight(1f)) { FeedStatus(FeedScreenState(refresh = state.refresh)) }
                            TextButton(actions.cancel, Modifier.testTag("feed-cancel")) { Text(labels.cancelRefresh) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedStatus(state: FeedScreenState) {
    Column(
        verticalArrangement = Arrangement.spacedBy(PvcSpacing.small),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        if (state.updated.isNotEmpty()) Text(state.updated, style = MaterialTheme.typography.bodyMedium)
        state.notLoaded?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val refresh = state.refresh
        if (refresh != null) {
            Text(refresh.text, Modifier.testTag("feed-progress"))
            if (refresh.fraction == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator({ refresh.fraction }, Modifier.fillMaxWidth())
            }
        } else if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun FeedStream(
    row: FeedRow,
    stacked: Boolean,
    detailsLabel: String,
    onClick: () -> Unit,
    onDetails: () -> Unit,
    focusModifier: Modifier,
    thumbnail: @Composable (String?, Modifier) -> Unit
) {
    val click = focusModifier.combinedClickable(
        role = Role.Button,
        onClick = onClick,
        onLongClickLabel = detailsLabel.takeIf { row.actionsAvailable },
        onLongClick = onDetails.takeIf { row.actionsAvailable }
    ).fillMaxWidth().heightIn(min = PvcSpacing.minimumTouchTarget).padding(PvcSpacing.small)
    Surface(
        color = if (row.highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium
    ) {
        if (stacked) {
            Column(click, verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                FeedArtwork(row, Modifier.fillMaxWidth().aspectRatio(16f / 9f), thumbnail)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { FeedText(row) }
                    if (row.actionsAvailable) SubscriptionRowMenu(detailsLabel, onDetails)
                }
            }
        } else {
            Row(click, horizontalArrangement = Arrangement.spacedBy(PvcSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
                FeedArtwork(row, Modifier.width(104.dp).aspectRatio(16f / 9f), thumbnail)
                Box(Modifier.weight(1f)) { FeedText(row) }
                if (row.actionsAvailable) SubscriptionRowMenu(detailsLabel, onDetails)
            }
        }
    }
}

@Composable
private fun FeedArtwork(row: FeedRow, modifier: Modifier, thumbnail: @Composable (String?, Modifier) -> Unit) {
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        thumbnail(row.thumbnail, Modifier.fillMaxSize())
        row.playback?.let { progress ->
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun FeedText(row: FeedRow) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            row.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (row.highlighted) FontWeight.Bold else FontWeight.Normal
        )
        FeedServiceBadge(row.service, row.accent)
        if (row.details.isNotBlank()) Text(row.details, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun FeedServiceBadge(service: String, accent: Color?) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (accent != null) Box(Modifier.size(8.dp).background(accent, CircleShape))
            Text(service, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun FeedPlaceholder(url: String?, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small))
}
