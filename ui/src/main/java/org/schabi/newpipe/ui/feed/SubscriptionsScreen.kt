package org.schabi.newpipe.ui.feed

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import org.schabi.newpipe.design.PvcSpacing

data class SubscriptionRow(
    val id: Long,
    val name: String,
    val service: String,
    val avatar: String?,
    val accent: Color? = null,
    val details: String? = null
)
data class SubscriptionSection(val key: String, val title: String?, val rows: List<SubscriptionRow>)
data class SubscriptionGroup(val id: Long, val name: String, val icon: Int, val editable: Boolean = true)
data class SubscriptionTransferOption(val label: String, val onSelect: () -> Unit)

data class SubscriptionsScreenLabels(
    val groups: String,
    val subscriptions: String,
    val newGroup: String,
    val reorder: String,
    val changeGroupLayout: String,
    val filters: String,
    val import: String,
    val export: String,
    val empty: String,
    val noMatches: String,
    val actions: String,
    val editGroup: String
)

data class SubscriptionsActions(
    val openGroup: (Long) -> Unit,
    val editGroup: (Long) -> Unit,
    val addGroup: () -> Unit,
    val reorderGroups: () -> Unit,
    val switchGroupLayout: () -> Unit,
    val filters: () -> Unit,
    val export: () -> Unit,
    val openChannel: (Long) -> Unit,
    val channelActions: (Long) -> Unit
)

data class SubscriptionsScreenState(
    val groups: List<SubscriptionGroup>,
    val sections: List<SubscriptionSection> = emptyList(),
    val grid: Boolean = false,
    val groupGrid: Boolean = false,
    val filtersActive: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SubscriptionsScreen(
    state: SubscriptionsScreenState,
    labels: SubscriptionsScreenLabels,
    actions: SubscriptionsActions,
    imports: List<SubscriptionTransferOption>,
    avatar: @Composable (String?, Modifier) -> Unit = ::FeedPlaceholder,
    groupIcon: @Composable (Int) -> Unit = {}
) {
    var showImports by rememberSaveable { mutableStateOf(false) }
    var focusId by rememberSaveable { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    val columnWidth = if (LocalDensity.current.fontScale >= 1.5f) 228.dp else 168.dp
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            // Waiting for Room here avoids clamping the restored scroll position to the header rows.
            if (state.loading && state.sections.isEmpty()) {
                LinearProgressIndicator(Modifier.widthIn(max = PvcSpacing.readableWidth).fillMaxWidth())
                return@Box
            }
            LazyVerticalGrid(
                state = gridState,
                columns = if (state.grid || state.groupGrid) GridCells.Adaptive(columnWidth) else GridCells.Fixed(1),
                modifier = Modifier.widthIn(max = if (state.grid || state.groupGrid) 1080.dp else PvcSpacing.readableWidth)
                    .fillMaxSize().testTag("pvcpipe_subscriptions_list"),
                contentPadding = PaddingValues(PvcSpacing.medium),
                verticalArrangement = Arrangement.spacedBy(PvcSpacing.small),
                horizontalArrangement = Arrangement.spacedBy(PvcSpacing.small)
            ) {
                item(key = "transfer", span = { GridItemSpan(maxLineSpan) }) {
                    FeedActionPair(
                        first = { modifier ->
                            Box(modifier) {
                                Button({ showImports = true }, Modifier.fillMaxWidth()) { Text(labels.import) }
                                DropdownMenu(showImports, { showImports = false }) {
                                    imports.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option.label) },
                                            onClick = {
                                                showImports = false
                                                option.onSelect()
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        second = { modifier ->
                            Button(actions.export, modifier) { Text(labels.export) }
                        }
                    )
                }
                item(key = "group-heading", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text(labels.groups, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        TextButton(actions.addGroup) { Text(labels.newGroup) }
                        TextButton(actions.switchGroupLayout) { Text(labels.changeGroupLayout) }
                        if (state.groups.count { it.editable } > 1) {
                            TextButton(actions.reorderGroups) { Text(labels.reorder) }
                        }
                    }
                }
                items(
                    items = state.groups,
                    key = { "group-${it.id}" },
                    span = { GridItemSpan(if (state.groupGrid) 1 else maxLineSpan) }
                ) { group ->
                    val rowKey = "group-${group.id}"
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(
                            returnFocusToRow(focusId == rowKey).fillMaxWidth()
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = {
                                        focusId = rowKey
                                        actions.openGroup(group.id)
                                    },
                                    onLongClickLabel = if (group.editable) labels.editGroup else null,
                                    onLongClick = if (group.editable) ({ actions.editGroup(group.id) }) else null
                                )
                                .heightIn(min = PvcSpacing.minimumTouchTarget)
                                .padding(PvcSpacing.small),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(PvcSpacing.small)
                        ) {
                            groupIcon(group.icon)
                            Text(group.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (group.editable) {
                                SubscriptionRowMenu(labels.editGroup) { actions.editGroup(group.id) }
                            }
                        }
                    }
                }
                item(key = "subscriptions-heading", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = PvcSpacing.medium)) {
                        Text(labels.subscriptions, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        TextButton(actions.filters) { Text(labels.filters) }
                    }
                }
                state.error?.let { error ->
                    item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (state.loading) {
                    item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                } else if (state.sections.isEmpty() && state.error == null) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Text(if (state.filtersActive) labels.noMatches else labels.empty)
                    }
                }
                state.sections.forEach { section ->
                    section.title?.let { title ->
                        item(key = "service-${section.key}", span = { GridItemSpan(maxLineSpan) }) {
                            Text(title, Modifier.padding(top = PvcSpacing.small).testTag("subscription-heading").semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    items(
                        items = section.rows,
                        key = { "subscription-${it.id}" },
                        span = { GridItemSpan(if (state.grid) 1 else maxLineSpan) }
                    ) { channel ->
                        val rowKey = "subscription-${channel.id}"
                        SubscriptionChannel(
                            channel = channel,
                            grid = state.grid,
                            actionLabel = labels.actions,
                            onOpen = {
                                focusId = rowKey
                                actions.openChannel(channel.id)
                            },
                            onActions = { actions.channelActions(channel.id) },
                            focus = returnFocusToRow(focusId == rowKey),
                            avatar = avatar
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriptionChannel(
    channel: SubscriptionRow,
    grid: Boolean,
    actionLabel: String,
    onOpen: () -> Unit,
    onActions: () -> Unit,
    focus: Modifier,
    avatar: @Composable (String?, Modifier) -> Unit
) {
    val clickable = focus.fillMaxWidth()
        .combinedClickable(role = Role.Button, onClick = onOpen, onLongClickLabel = actionLabel, onLongClick = onActions)
        .heightIn(min = PvcSpacing.minimumTouchTarget)
        .padding(PvcSpacing.small)
    val artwork = Modifier.size(40.dp).clip(CircleShape)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        if (grid) {
            Column(clickable, verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    avatar(channel.avatar, artwork)
                    SubscriptionRowMenu(actionLabel, onActions)
                }
                SubscriptionChannelLabel(channel)
            }
        } else {
            Row(clickable, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                avatar(channel.avatar, artwork)
                Box(Modifier.weight(1f)) { SubscriptionChannelLabel(channel) }
                SubscriptionRowMenu(actionLabel, onActions)
            }
        }
    }
}

@Composable
private fun SubscriptionChannelLabel(channel: SubscriptionRow) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(channel.name, style = MaterialTheme.typography.titleMedium)
        FeedServiceBadge(channel.service, channel.accent)
        channel.details?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun SubscriptionRowMenu(label: String, onClick: () -> Unit) {
    IconButton(onClick, modifier = Modifier.semantics { contentDescription = label }) {
        Text("⋮", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
    }
}
