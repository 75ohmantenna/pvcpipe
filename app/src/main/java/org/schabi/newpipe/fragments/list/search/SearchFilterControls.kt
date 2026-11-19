package org.schabi.newpipe.fragments.list.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.search.filter.FilterGroup
import org.schabi.newpipe.extractor.search.filter.FilterItem
import org.schabi.newpipe.extractor.search.filter.LibraryStringIds
import org.schabi.newpipe.fragments.list.search.filter.InjectFilterItem.DividerItem
import org.schabi.newpipe.fragments.list.search.filter.SearchFilterLogic
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.ServiceHelper

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchFilterControls(
    model: SearchViewModel,
    onDismiss: () -> Unit,
    onPresets: () -> Unit
) {
    val logic = model.searchFilterLogic
    val content = remember(logic) {
        FilterOptions(logic, false).also(logic::initContentFiltersUi)
    }
    val sort = remember(logic) {
        FilterOptions(logic, true).also {
            logic.initSortFiltersUi(it)
            logic.showSortFilterContainerUI()
        }
    }
    val context = LocalContext.current
    val styleKey = stringResource(R.string.search_filter_ui_key)
    val defaultStyle = stringResource(R.string.search_filter_ui_value)
    val filterStyle = remember(context, styleKey, defaultStyle) {
        SettingsPreferences.get(context).getString(styleKey, defaultStyle)
    }
    val chipStyle = filterStyle == stringResource(R.string.search_filter_ui_chip_dialog_key)
    val menuStyle = filterStyle == stringResource(R.string.search_filter_ui_option_menu_style_key)
    val activePreset by model.activePreset.collectAsState()
    var saveAs by rememberSaveable { mutableStateOf(false) }
    val filterContent: @Composable () -> Unit = {
        Surface(
            shape = if (menuStyle) MaterialTheme.shapes.medium else MaterialTheme.shapes.extraLarge,
            shadowElevation = if (menuStyle) 8.dp else 0.dp
        ) {
            Column(
                Modifier.widthIn(max = if (menuStyle) 336.dp else 560.dp)
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp.dp - 48.dp).coerceAtLeast(0.dp))
                    .fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.filter), style = MaterialTheme.typography.headlineSmall)
                activePreset?.let { Text(it.name, style = MaterialTheme.typography.titleSmall) }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (content.groups.isNotEmpty()) {
                        Text(
                            stringResource(R.string.filter_search_content_filters),
                            style = MaterialTheme.typography.titleMedium
                        )
                        FilterGroups(content, chipStyle, content::select)
                    }
                    if (sort.groups.any { it.state.shown }) {
                        HorizontalDivider()
                        Text(
                            stringResource(R.string.filter_search_sort_filters),
                            style = MaterialTheme.typography.titleMedium
                        )
                        FilterGroups(sort, chipStyle, sort::select)
                    }
                }
                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onPresets) { Text(stringResource(R.string.saved_presets)) }
                    TextButton(onClick = { if (!model.savePreset()) saveAs = true }) {
                        Text(stringResource(R.string.save))
                    }
                    TextButton(onClick = { saveAs = true }) { Text(stringResource(R.string.save_as)) }
                    TextButton(onClick = logic::reset) { Text(stringResource(R.string.playback_reset)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = {
                        logic.prepareForSearch()
                        onDismiss()
                    }) {
                        Text(stringResource(R.string.search))
                    }
                }
            }
        }
    }
    if (menuStyle) {
        Popup(
            alignment = Alignment.TopEnd,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true),
            content = filterContent
        )
    } else {
        Dialog(onDismissRequest = onDismiss, content = filterContent)
    }
    if (saveAs) {
        var name by rememberSaveable { mutableStateOf("") }
        var error by rememberSaveable { mutableStateOf<Int?>(null) }
        AlertDialog(
            onDismissRequest = { saveAs = false },
            title = { Text(stringResource(R.string.save_as)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { message -> { Text(stringResource(message)) } }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = name.trim()
                    val service = model.getService().serviceInfo.name
                    error = when {
                        trimmed.isEmpty() -> R.string.search_preset_name_required
                        !model.isPresetNameAvailable(service, trimmed) -> R.string.search_preset_name_taken
                        else -> null
                    }
                    if (error == null) {
                        model.savePresetAs(trimmed)
                        saveAs = false
                    }
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { saveAs = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroups(options: FilterOptions, chipStyle: Boolean, select: (Int) -> Unit) {
    options.groups.filter { it.state.shown }.forEach { group ->
        group.source.nameId?.let {
            Text(
                filterLabel(it),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.titleSmall
            )
        }
        if (chipStyle) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                group.items.filter { it.state.shown }.forEach { option ->
                    if (option.item is DividerItem) {
                        Text(
                            stringResource(option.item.stringResId),
                            Modifier.fillMaxWidth().padding(top = 8.dp),
                            style = MaterialTheme.typography.titleSmall
                        )
                    } else {
                        FilterChip(
                            selected = option.state.selected,
                            onClick = { select(option.item.identifier) },
                            label = { Text(filterLabel(option.item.nameId)) }
                        )
                    }
                }
            }
        } else {
            group.items.filter { it.state.shown }.forEach { option ->
                if (option.item is DividerItem) {
                    HorizontalDivider()
                } else {
                    val checked = option.state.selected
                    val selectOption = { select(option.item.identifier) }
                    val exclusive = group.source.isOnlyOneCheckable
                    val interaction = if (exclusive) {
                        Modifier.selectable(checked, role = Role.RadioButton, onClick = selectOption)
                    } else {
                        Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = { selectOption() })
                    }
                    Row(
                        Modifier.fillMaxWidth().then(interaction).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (exclusive) {
                            RadioButton(checked, onClick = null)
                        } else {
                            Checkbox(checked, onCheckedChange = null)
                        }
                        Text(filterLabel(option.item.nameId))
                    }
                }
            }
        }
    }
}

@Composable
private fun filterLabel(id: LibraryStringIds): String {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration, id) {
        ServiceHelper.getTranslatedFilterString(id, context)
    }
}

private class FilterOptions(
    private val logic: SearchFilterLogic,
    private val sort: Boolean
) : SearchFilterLogic.ICreateUiForFiltersWorker {
    val groups = mutableListOf<Group>()

    override fun prepare() = groups.clear()

    override fun createFilterGroupBeforeItems(filterGroup: FilterGroup) {
        groups += Group(filterGroup, register(filterGroup.identifier))
    }

    override fun createFilterItem(filterItem: FilterItem, filterGroup: FilterGroup) {
        val state = if (filterItem is DividerItem) {
            ItemState(filterItem.identifier, true)
        } else {
            register(filterItem.identifier)
        }
        groups.last().items += Option(filterItem, state)
    }

    override fun createFilterGroupAfterItems(filterGroup: FilterGroup) = Unit

    override fun finish() = Unit

    override fun filtersVisible(areFiltersVisible: Boolean) = Unit

    fun select(itemId: Int) {
        if (sort) logic.selectSortFilter(itemId) else logic.selectContentFilter(itemId)
        val selected = if (sort) logic.selectedSortFilters else logic.selectedContentFilters
        for (group in groups) {
            for (option in group.items) {
                option.state.setChecked(option.item.identifier in selected)
            }
        }
    }

    private fun register(id: Int): ItemState = ItemState(id, !sort).also {
        if (sort) {
            logic.addSortFilterUiWrapperToItemMap(id, it)
        } else {
            logic.addContentFilterUiWrapperToItemMap(id, it)
        }
    }

    data class Group(
        val source: FilterGroup,
        val state: ItemState,
        val items: MutableList<Option> = mutableListOf()
    )

    data class Option(val item: FilterItem, val state: ItemState)

    class ItemState(private val id: Int, initiallyVisible: Boolean) : SearchFilterLogic.IUiItemWrapper {
        var shown by mutableStateOf(initiallyVisible)
            private set
        var selected by mutableStateOf(false)
            private set

        override fun getItemId() = id
        override fun isChecked() = selected
        override fun setVisible(visible: Boolean) {
            shown = visible
        }
        override fun setChecked(checked: Boolean) {
            selected = checked
        }
    }
}
