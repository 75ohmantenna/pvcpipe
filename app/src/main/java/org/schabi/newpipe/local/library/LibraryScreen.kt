/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.library

import android.graphics.Rect
import android.widget.ImageView
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import org.schabi.newpipe.R
import org.schabi.newpipe.navigation.BrowseHingeLayout
import org.schabi.newpipe.util.image.CoilHelper

internal data class LibraryAction(@StringRes val label: Int, val run: () -> Unit)

internal data class LibraryRow(
    val key: String,
    val title: String,
    val detail: String = "",
    val source: String? = null,
    val thumbnailUrl: String? = null,
    val playlist: Boolean = false,
    val progress: Float = 0f,
    val selected: Boolean? = null,
    val open: (() -> Unit)? = null,
    val showOptions: (() -> Unit)? = null,
    val actions: List<LibraryAction> = emptyList(),
    val sourceAccent: Color? = null
)

internal sealed interface LibraryData<out T> {
    data object Loading : LibraryData<Nothing>
    data object Failed : LibraryData<Nothing>
    data class Ready<T>(val value: T) : LibraryData<T>
}

@Composable
internal fun LibraryLayout(
    modifier: Modifier = Modifier,
    showDetail: Boolean,
    primary: @Composable (Boolean) -> Unit,
    windowHinge: Rect? = null,
    detail: @Composable () -> Unit
) {
    val paneState = rememberSaveableStateHolder()
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var windowStart by remember { mutableStateOf<Int?>(null) }
    // Moving an active pane between slots keeps its live focus, filter, and viewport.
    // The holder saves panes that leave the composition and supports process recreation.
    val primaryContent = rememberUpdatedState(primary)
    val selectedDetail = rememberUpdatedState(showDetail)
    val detailContent = rememberUpdatedState(detail)
    val primaryPane = remember(paneState) {
        movableContentOf<Boolean> { expanded ->
            paneState.SaveableStateProvider("primary") { primaryContent.value(expanded) }
        }
    }
    val detailPane = remember(paneState) {
        movableContentOf {
            if (selectedDetail.value) {
                paneState.SaveableStateProvider("detail", detailContent.value)
            } else {
                LibraryMessage(R.string.library_select_playlist)
            }
        }
    }
    val compactContent: @Composable () -> Unit = {
        if (showDetail) detailPane() else primaryPane(false)
    }
    BoxWithConstraints(
        modifier.fillMaxSize().onGloballyPositioned { coordinates ->
            windowStart = coordinates.positionInWindow().x.roundToInt()
        }
    ) {
        val hinge = windowHinge
        val start = windowStart
        if (hinge != null && start == null) return@BoxWithConstraints

        val layoutWidth = constraints.maxWidth
        val hingeLeft = if (hinge == null) layoutWidth else (hinge.left - requireNotNull(start)).coerceIn(0, layoutWidth)
        val hingeRight = if (hinge == null) layoutWidth else (hinge.right - requireNotNull(start)).coerceIn(0, layoutWidth)
        val touchesHinge = hinge != null && hingeLeft < layoutWidth && hingeRight > 0
        val allowsTwoPanes = density.fontScale < 1.75f
        val split = if (touchesHinge && allowsTwoPanes) {
            BrowseHingeLayout.libraryPaneWidths(layoutWidth, hingeLeft, hingeRight, density.density, rtl)
        } else {
            null
        }
        if (split != null) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(with(density) { split.primary.toDp() })) {
                    primaryPane(true)
                }
                Spacer(Modifier.width(with(density) { split.divider.toDp() }))
                Box(Modifier.width(with(density) { split.detail.toDp() })) { detailPane() }
            }
        } else if (!touchesHinge && allowsTwoPanes && maxWidth >= 720.dp) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(0.43f)) { primaryPane(true) }
                VerticalDivider(Modifier.fillMaxHeight())
                Box(Modifier.weight(0.57f)) { detailPane() }
            }
        } else if (touchesHinge) {
            val rightPane = layoutWidth - hingeRight
            val leftPaneLarger = hingeLeft >= rightPane
            val usableWidth = maxOf(hingeLeft, rightPane)
            val side = if (leftPaneLarger != rtl) Alignment.CenterStart else Alignment.CenterEnd
            Box(Modifier.align(side).width(with(density) { usableWidth.toDp() })) { compactContent() }
        } else {
            compactContent()
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LibraryList(
    title: String,
    data: LibraryData<List<LibraryRow>>,
    @StringRes empty: Int,
    retry: () -> Unit = {},
    summary: String? = null,
    filter: Boolean = false,
    headerActions: List<LibraryAction> = emptyList(),
    primaryActions: List<LibraryAction> = emptyList(),
    busy: Boolean = false,
    writeFailed: Boolean = false,
    closeDetail: (() -> Unit)? = null,
    paneTag: String = "library"
) {
    var query by rememberSaveable { mutableStateOf("") }
    // A filtered projection can hide the currently visible occurrence. Keep the original
    // viewport so clearing the filter restores its exact row and offset, including duplicates.
    val unfilteredState = rememberLazyListState()
    val filteredState = rememberLazyListState()
    val listState = if (query.isBlank()) unfilteredState else filteredState
    Surface(Modifier.testTag(paneTag).semantics { testTagsAsResourceId = true }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val availableHeight = maxHeight
            val largeText = LocalDensity.current.fontScale >= 1.5f
            val condensed = largeText && availableHeight < 360.dp
            // Cap the controls independently so large text never consumes the list viewport.
            val headerLimit = maxOf(availableHeight - 88.dp, availableHeight / 2)
            val menuActions = if (condensed) primaryActions + headerActions else headerActions
            val visibleActions = if (condensed) emptyList() else primaryActions
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.heightIn(max = headerLimit).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (closeDetail != null) {
                            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                            IconButton(closeDetail) {
                                Icon(
                                    painterResource(R.drawable.ic_arrow_back),
                                    contentDescription = stringResource(R.string.library_back_to_playlists),
                                    modifier = Modifier.graphicsLayer { scaleX = if (rtl) -1f else 1f }
                                )
                            }
                        }
                        Text(
                            title,
                            Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall
                        )
                        if (menuActions.isNotEmpty()) LibraryOptions(menuActions, enabled = !busy)
                    }
                    if (!condensed && summary != null) LibrarySummary(summary)
                    visibleActions.forEach { action ->
                        TextButton(
                            onClick = action.run,
                            modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp),
                            enabled = !busy
                        ) { Text(stringResource(action.label)) }
                    }
                    if (filter) {
                        OutlinedTextField(
                            query,
                            { query = it },
                            modifier = Modifier.testTag("${paneTag}_filter")
                                .fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            label = { Text(stringResource(R.string.library_filter)) },
                            trailingIcon = if (query.isEmpty()) {
                                null
                            } else {
                                {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(
                                            painterResource(R.drawable.ic_close),
                                            contentDescription = stringResource(R.string.library_clear_filter)
                                        )
                                    }
                                }
                            },
                            singleLine = true
                        )
                    }
                    if (condensed && summary != null) LibrarySummary(summary)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (writeFailed) {
                        Text(
                            stringResource(R.string.library_edit_failed),
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    HorizontalDivider()
                }
                when (data) {
                    LibraryData.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }

                    LibraryData.Failed -> LibraryMessage(R.string.general_error, retry)

                    is LibraryData.Ready -> {
                        val rows = remember(data.value, query) {
                            val search = query.trim()
                            data.value.filter { row ->
                                row.title.contains(search, ignoreCase = true) ||
                                    row.detail.contains(search, ignoreCase = true) ||
                                    row.source?.contains(search, ignoreCase = true) == true
                            }
                        }
                        if (rows.isEmpty()) {
                            LibraryMessage(if (query.isBlank()) empty else R.string.library_no_matches)
                        } else {
                            LazyColumn(state = listState, modifier = Modifier.testTag("${paneTag}_list")) {
                                items(rows, key = LibraryRow::key) { row ->
                                    LibraryListItem(row, busy, Modifier.testTag("${paneTag}_row_${row.key}"))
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
private fun LibrarySummary(summary: String) {
    Text(
        summary,
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun LibraryMessage(@StringRes label: Int, retry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            if (retry != null) {
                TextButton(retry, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
            }
        }
    }
}

@Composable
private fun LibraryListItem(row: LibraryRow, busy: Boolean, modifier: Modifier) {
    val open = row.open
    val click = when {
        open == null -> Modifier
        row.selected != null -> Modifier.selectable(selected = row.selected, onClick = open)
        else -> Modifier.clickable(onClick = open)
    }
    ListItem(
        modifier = modifier.then(click).heightIn(min = 64.dp),
        colors = ListItemDefaults.colors(
            containerColor = if (row.selected == true) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
        ),
        headlineContent = { Text(row.title, style = MaterialTheme.typography.titleSmall) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (row.detail.isNotBlank()) Text(row.detail)
                row.source?.let {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Row(
                            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            row.sourceAccent?.let { accent ->
                                Box(Modifier.size(7.dp).background(accent, CircleShape))
                            }
                            Text(it, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (row.progress > 0) {
                    LinearProgressIndicator(
                        progress = { row.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        leadingContent = {
            val placeholder = if (row.playlist) {
                R.drawable.placeholder_thumbnail_playlist
            } else {
                R.drawable.placeholder_thumbnail_video
            }
            if (row.thumbnailUrl == null) {
                Box(
                    Modifier.size(72.dp, 46.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painterResource(if (row.playlist) R.drawable.ic_playlist_play else R.drawable.ic_play_arrow),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                AndroidView(
                    factory = {
                        ImageView(it).apply {
                            importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setImageResource(placeholder)
                        }
                    },
                    update = {
                        if (row.playlist) {
                            CoilHelper.loadPlaylistThumbnail(it, row.thumbnailUrl)
                        } else {
                            CoilHelper.loadThumbnail(it, row.thumbnailUrl)
                        }
                    },
                    modifier = Modifier.size(72.dp, 46.dp)
                )
            }
        },
        trailingContent = {
            if (row.actions.isNotEmpty()) {
                LibraryOptions(row.actions, enabled = !busy)
            } else if (row.showOptions != null) {
                IconButton(row.showOptions, enabled = !busy) {
                    Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more_options))
                }
            }
        }
    )
}

@Composable
private fun LibraryOptions(actions: List<LibraryAction>, enabled: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(stringResource(action.label)) },
                    onClick = {
                        expanded = false
                        action.run()
                    }
                )
            }
        }
    }
}
