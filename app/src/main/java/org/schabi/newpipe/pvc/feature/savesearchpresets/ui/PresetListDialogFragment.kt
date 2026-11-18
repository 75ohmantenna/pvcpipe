package org.schabi.newpipe.pvc.feature.savesearchpresets.ui

import androidx.annotation.StringRes
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.compose.runtime.collectAsState
import java.text.DateFormat
import java.util.Date
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.list.search.SearchViewModel
import org.schabi.newpipe.pvc.feature.savesearchpresets.domain.SortDirection
import org.schabi.newpipe.pvc.feature.savesearchpresets.domain.SortType
import org.schabi.newpipe.pvc.feature.savesearchpresets.ui.PresetListDialogFragment.Companion.MENU_GROUP_SORT_DIRECTION
import org.schabi.newpipe.pvc.feature.savesearchpresets.ui.PresetListDialogFragment.Companion.MENU_GROUP_SORT_PRESETS
import org.schabi.newpipe.pvc.feature.savesearchpresets.ui.PresetListDialogFragment.Companion.MENU_ID_SORT_DIRECTION
import org.schabi.newpipe.util.PvcAppTheme

class PresetListDialogFragment : DialogFragment() {
    private val searchViewModel by viewModels<SearchViewModel>({ requireParentFragment() })
    private val presetListViewModel by viewModels<PresetListViewModel> {
        PresetListViewModel.getFactory(searchViewModel)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ) = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent { PvcAppTheme { PresetList() } }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    @Composable
    private fun PresetList() {
        val state by presetListViewModel.uiState.collectAsState()
        var sortOpen by remember { mutableStateOf(false) }
        var rename by remember { mutableStateOf<PresetUiEntry?>(null) }
        val dateFormat = remember { DateFormat.getDateTimeInstance() }
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { dismiss() }) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.cancel))
                    }
                    Text(
                        stringResource(R.string.presets),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Box {
                        IconButton(onClick = { sortOpen = true }) {
                            Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.sort))
                        }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                            sortItems.forEach { sort ->
                                val icon = when (sort) {
                                    SortMenuItem.Direction -> if (state.direction == SortDirection.ASC) {
                                        R.drawable.ic_arrow_drop_up
                                    } else {
                                        R.drawable.ic_arrow_drop_down
                                    }

                                    is SortMenuItem.SortOption -> if (sort.sortType == state.sorting) {
                                        R.drawable.ic_done
                                    } else {
                                        R.drawable.ic_empty
                                    }
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(sort.title)) },
                                    leadingIcon = { Icon(painterResource(icon), null) },
                                    onClick = {
                                        presetListViewModel.onSortSelected(sort)
                                        sortOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
                LazyColumn {
                    items(state.entries, key = { it.entry.createdAt }) { item ->
                        PresetRow(
                            item = item,
                            lastUsed = dateFormat.format(Date(item.entry.lastUsed)),
                            onSelect = {
                                presetListViewModel.selectPreset(item.entry)
                                dismiss()
                            },
                            onRename = { rename = item }
                        )
                    }
                }
            }
        }
        rename?.let { item ->
            var name by remember(item) { mutableStateOf(item.entry.name) }
            AlertDialog(
                onDismissRequest = { rename = null },
                title = { Text(stringResource(R.string.rename_preset)) },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.name)) }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        presetListViewModel.renamePreset(item.entry, name)
                        rename = null
                    }) { Text(stringResource(R.string.ok)) }
                },
                dismissButton = {
                    TextButton(onClick = { rename = null }) { Text(stringResource(R.string.cancel)) }
                }
            )
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun PresetRow(
        item: PresetUiEntry,
        lastUsed: String,
        onSelect: () -> Unit,
        onRename: () -> Unit
    ) {
        var menuOpen by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f)
                    .combinedClickable(onClick = onSelect, onLongClick = { menuOpen = true })
                    .padding(16.dp)
            ) {
                val title = buildString {
                    if (item.isActive) append("● ")
                    if (item.isDefault) append("★ ")
                    append(item.entry.name)
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.last_used, lastUsed), style = MaterialTheme.typography.bodySmall)
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more_options))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = {
                        menuOpen = false
                        onRename()
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                        menuOpen = false
                        presetListViewModel.deletePreset(item.entry)
                    })
                    if (!item.isDefault) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.set_as_default)) }, onClick = {
                            menuOpen = false
                            presetListViewModel.setDefault(item.entry)
                        })
                    }
                }
            }
        }
    }

    companion object {
        const val MENU_GROUP_SORT_DIRECTION = 100
        const val MENU_ID_SORT_DIRECTION = 1
        const val MENU_GROUP_SORT_PRESETS = 101

        private val sortItems = listOf(
            SortMenuItem.Direction,
            SortMenuItem.SortOption(2, R.string.sort_by_name, SortType.NAME),
            SortMenuItem.SortOption(3, R.string.sort_by_last_used, SortType.LAST_USED),
            SortMenuItem.SortOption(4, R.string.sort_by_created, SortType.CREATED),
            SortMenuItem.SortOption(5, R.string.sort_by_modified, SortType.MODIFIED)
        )
    }
}

sealed class SortMenuItem(val id: Int, val title: Int, val groupId: Int) {

    data class SortOption(
        val menuId: Int,
        @StringRes
        val label: Int,
        val sortType: SortType
    ) : SortMenuItem(menuId, label, MENU_GROUP_SORT_PRESETS)

    object Direction : SortMenuItem(
        MENU_ID_SORT_DIRECTION,
        R.string.sort_order,
        MENU_GROUP_SORT_DIRECTION
    )
}
