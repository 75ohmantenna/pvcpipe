/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.navigation

import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import java.util.function.IntConsumer
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ThemeHelper

internal enum class BrowseShellItem(
    @param:IdRes @get:IdRes val id: Int,
    @param:StringRes @get:StringRes val label: Int,
    @param:DrawableRes @get:DrawableRes val icon: Int,
    val tag: String
) {
    Home(R.id.browse_home, R.string.browse_home, R.drawable.ic_explore, "browse_home"),
    Feed(R.id.browse_feed, R.string.browse_feed, R.drawable.ic_rss_feed, "browse_feed"),
    Library(R.id.browse_library, R.string.browse_library, R.drawable.ic_bookmark, "browse_library"),
    Search(R.id.browse_search, R.string.search, R.drawable.ic_search, "browse_search")
}

internal enum class BrowseShellLayout { Bottom, Rail, Hidden }

internal fun browseShellLayout(
    widthDp: Float,
    heightDp: Float,
    playerExpanded: Boolean,
    keyboardVisible: Boolean
): BrowseShellLayout = when {
    playerExpanded -> BrowseShellLayout.Hidden
    widthDp >= 600 && heightDp >= 360 -> BrowseShellLayout.Rail
    keyboardVisible -> BrowseShellLayout.Hidden
    else -> BrowseShellLayout.Bottom
}

/** Owns the chrome shared by the navigation host and the retained fragment and player views. */
class BrowseShell(
    private val bar: ComposeView,
    private val rail: ComposeView,
    toolbarActions: ComposeView,
    onSelect: IntConsumer,
    onSelectService: IntConsumer,
    onSettings: Runnable
) {
    private var selected by mutableStateOf(BrowseShellItem.Home)
    private var layout = BrowseShellLayout.Bottom
    private var focusedItem = BrowseShellItem.Home
    private var railFocus by mutableStateOf<BrowseShellItem?>(null)
    private var barFocus by mutableStateOf<BrowseShellItem?>(null)

    init {
        bar.mount {
            BrowseNavigation(
                expanded = false,
                selected = selected,
                onSelect = { onSelect.accept(it.id) },
                preferredFocus = barFocus,
                onFocused = { focusedItem = it }
            )
        }
        rail.mount {
            BrowseNavigation(
                expanded = true,
                selected = selected,
                onSelect = { onSelect.accept(it.id) },
                preferredFocus = railFocus,
                onFocused = { focusedItem = it }
            )
        }
        val context = toolbarActions.context
        val services = ServiceList.all().map {
            BrowseService(it.serviceId, it.serviceInfo.name, ServiceHelper.getIcon(it.serviceId))
        }
        val selectedService = ServiceHelper.getSelectedServiceId(context)
        val iconTint = Color(ThemeHelper.resolveColorFromAttr(context, R.attr.actionColor))
        toolbarActions.mount {
            BrowseToolbarActions(
                services = services,
                activeService = selectedService,
                onSelectService = onSelectService::accept,
                onSettings = onSettings::run,
                iconTint = iconTint
            )
        }
    }

    fun updateSelection(@IdRes id: Int) {
        selected = BrowseShellItem.entries.first { it.id == id }
    }

    fun updateLayout(
        widthDp: Float,
        heightDp: Float,
        playerExpanded: Boolean,
        keyboardVisible: Boolean
    ): Boolean {
        val nextLayout = browseShellLayout(widthDp, heightDp, playerExpanded, keyboardVisible)
        if (nextLayout == layout) return false
        val restoreFocus = bar.hasFocus() || rail.hasFocus()
        layout = nextLayout
        val showRail = layout == BrowseShellLayout.Rail
        val showBar = layout == BrowseShellLayout.Bottom
        railFocus = focusedItem.takeIf { restoreFocus && showRail }
        barFocus = focusedItem.takeIf { restoreFocus && showBar }
        rail.visibility = if (showRail) View.VISIBLE else View.GONE
        bar.visibility = if (showBar) View.VISIBLE else View.GONE
        return true
    }

    private fun ComposeView.mount(content: @Composable () -> Unit) {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent { PvcAppTheme(content) }
    }
}

@Composable
internal fun BrowseNavigation(
    expanded: Boolean,
    selected: BrowseShellItem,
    onSelect: (BrowseShellItem) -> Unit,
    preferredFocus: BrowseShellItem? = null,
    onFocused: (BrowseShellItem) -> Unit = {}
) {
    val focusRequester = remember { FocusRequester() }
    fun itemModifier(item: BrowseShellItem): Modifier {
        val focus = if (item == preferredFocus) Modifier.focusRequester(focusRequester) else Modifier
        return Modifier
            .testTag(item.tag)
            .then(focus)
            .onFocusChanged { if (it.isFocused) onFocused(item) }
    }

    val tags = Modifier.semantics { testTagsAsResourceId = true }
    if (expanded) {
        NavigationRail(
            modifier = tags.testTag("browse_rail"),
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
        ) {
            BrowseShellItem.entries.forEach { item ->
                NavigationRailItem(
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    icon = { DestinationIcon(item) },
                    modifier = itemModifier(item),
                    label = { DestinationLabel(item) }
                )
            }
        }
    } else {
        NavigationBar(
            modifier = tags.testTag("browse_bar"),
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        ) {
            BrowseShellItem.entries.forEach { item ->
                NavigationBarItem(
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    icon = { DestinationIcon(item) },
                    modifier = itemModifier(item),
                    label = { DestinationLabel(item) }
                )
            }
        }
    }
    LaunchedEffect(preferredFocus) {
        if (preferredFocus != null) focusRequester.requestFocus()
    }
}

@Composable
private fun DestinationIcon(item: BrowseShellItem) {
    Icon(painterResource(item.icon), contentDescription = null)
}

@Composable
private fun DestinationLabel(item: BrowseShellItem) {
    Text(stringResource(item.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

internal data class BrowseService(val id: Int, val label: String, @param:DrawableRes @get:DrawableRes val icon: Int)

@Composable
internal fun BrowseToolbarActions(
    services: List<BrowseService>,
    activeService: Int,
    onSelectService: (Int) -> Unit,
    onSettings: () -> Unit,
    iconTint: Color = MaterialTheme.colorScheme.onSurface
) {
    val current = services.first { it.id == activeService }
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        horizontalArrangement = Arrangement.End
    ) {
        Box {
            IconButton(onClick = { expanded = true }, modifier = Modifier.testTag("browse_service_picker")) {
                Icon(
                    painterResource(current.icon),
                    contentDescription = stringResource(R.string.browse_select_service, current.label),
                    tint = iconTint
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                services.forEach { service ->
                    val active = service.id == activeService
                    DropdownMenuItem(
                        text = { Text(service.label) },
                        onClick = {
                            expanded = false
                            if (!active) onSelectService(service.id)
                        },
                        modifier = Modifier.testTag("browse_service_${service.id}").semantics {
                            testTagsAsResourceId = true
                            selected = active
                        },
                        leadingIcon = { Icon(painterResource(service.icon), contentDescription = null) },
                        trailingIcon = if (active) {
                            { Icon(painterResource(R.drawable.ic_done), contentDescription = null) }
                        } else {
                            null
                        }
                    )
                }
            }
        }
        IconButton(onClick = onSettings, modifier = Modifier.testTag("browse_settings")) {
            Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings), tint = iconTint)
        }
    }
}
