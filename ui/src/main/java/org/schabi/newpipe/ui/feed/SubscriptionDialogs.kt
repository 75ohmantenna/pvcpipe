package org.schabi.newpipe.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.schabi.newpipe.design.PvcSpacing

data class SubscriptionChoice(val label: String, val selected: Boolean, val select: () -> Unit)

@Composable
fun SubscriptionOptionsDialog(
    title: String,
    sortLabel: String,
    filterLabel: String,
    sortChoices: List<SubscriptionChoice>,
    filterChoices: List<SubscriptionChoice>,
    close: String,
    onClose: () -> Unit,
    reorder: SubscriptionTransferOption? = null
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                SubscriptionChoiceMenu(sortLabel, sortChoices)
                SubscriptionChoiceMenu(filterLabel, filterChoices)
                reorder?.let { TextButton(it.onSelect) { Text(it.label) } }
            }
        },
        confirmButton = { TextButton(onClose) { Text(close) } }
    )
}

@Composable
private fun SubscriptionChoiceMenu(label: String, choices: List<SubscriptionChoice>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        TextButton({ expanded = true }) { Text(choices.firstOrNull { it.selected }?.label ?: label) }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.label) },
                    onClick = {
                        expanded = false
                        choice.select()
                    }
                )
            }
        }
    }
}

data class OrderDialogItem(val id: Long, val label: String)

data class OrderDialogLabels(
    val title: String,
    val done: String,
    val cancel: String,
    val up: String,
    val down: String
)

@Composable
fun SubscriptionOrderDialog(
    items: List<OrderDialogItem>,
    labels: OrderDialogLabels,
    onSave: (List<Long>) -> Unit,
    onClose: () -> Unit
) {
    var draft by rememberSaveable { mutableStateOf(items.map { it.id }.toLongArray()) }
    val byId = items.associateBy(OrderDialogItem::id)
    val rows = (draft.toList() + byId.keys).distinct().mapNotNull(byId::get)
    fun move(index: Int, to: Int) {
        val ids = rows.map { it.id }.toMutableList()
        ids.add(to, ids.removeAt(index))
        draft = ids.toLongArray()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(labels.title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                itemsIndexed(rows, key = { _, item -> item.id }) { index, item ->
                    Column(Modifier.fillMaxWidth().padding(vertical = PvcSpacing.small)) {
                        Text(item.label, style = MaterialTheme.typography.bodyLarge)
                        Row {
                            TextButton({ move(index, index - 1) }, enabled = index > 0) { Text(labels.up) }
                            TextButton({ move(index, index + 1) }, enabled = index < rows.lastIndex) { Text(labels.down) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(rows.map { it.id }) }) { Text(labels.done) } },
        dismissButton = { TextButton(onClose) { Text(labels.cancel) } }
    )
}

data class GroupEditorLabels(
    val title: String,
    val name: String,
    val icon: String,
    val search: String,
    val onlyUngrouped: String,
    val empty: String,
    val done: String,
    val cancel: String,
    val delete: String,
    val confirmDelete: String
)

data class GroupEditorChannel(val id: Long, val name: String, val alreadyGroupedElsewhere: Boolean)

@Composable
fun SubscriptionGroupEditor(
    initialName: String,
    initialIcon: Int,
    initialMembers: Set<Long>,
    editing: Boolean,
    icons: Map<Int, String>,
    channels: List<GroupEditorChannel>,
    labels: GroupEditorLabels,
    onSave: (String, Int, Set<Long>) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    busy: Boolean = false
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var icon by rememberSaveable { mutableStateOf(initialIcon) }
    var members by rememberSaveable { mutableStateOf(initialMembers.toLongArray()) }
    var onlyUngrouped by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf(false) }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = false },
            title = { Text(labels.delete) },
            text = { Text(labels.confirmDelete) },
            confirmButton = { TextButton(onDelete, enabled = !busy) { Text(labels.delete) } },
            dismissButton = { TextButton({ deleting = false }, enabled = !busy) { Text(labels.cancel) } }
        )
        return
    }
    val channelIds = channels.mapTo(mutableSetOf(), GroupEditorChannel::id)
    val selected = members.filterTo(mutableSetOf(), channelIds::contains)
    val shown = channels.filter {
        (query.isBlank() || it.name.contains(query, ignoreCase = true)) &&
            (!onlyUngrouped || !it.alreadyGroupedElsewhere || it.id in selected)
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(labels.title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 450.dp)) {
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(labels.name) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SubscriptionChoiceMenu(
                        labels.icon,
                        icons.map { (id, label) ->
                            SubscriptionChoice(label, id == icon) { icon = id }
                        }
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(labels.search) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    MembershipToggle(labels.onlyUngrouped, onlyUngrouped, !busy) { onlyUngrouped = it }
                    if (selected.isEmpty()) Text(labels.empty, style = MaterialTheme.typography.bodyMedium)
                }
                itemsIndexed(shown, key = { _, channel -> channel.id }) { _, channel ->
                    MembershipToggle(channel.name, channel.id in selected, !busy) { checked ->
                        members = if (checked) {
                            (selected + channel.id).toLongArray()
                        } else {
                            (selected - channel.id).toLongArray()
                        }
                    }
                }
                if (editing) {
                    item { TextButton({ deleting = true }, enabled = !busy) { Text(labels.delete) } }
                }
            }
        },
        confirmButton = {
            TextButton(
                { onSave(name.trim(), icon, selected) },
                enabled = name.isNotBlank() && selected.isNotEmpty() && !busy
            ) { Text(labels.done) }
        },
        dismissButton = { TextButton(onClose, enabled = !busy) { Text(labels.cancel) } }
    )
}

@Composable
internal fun MembershipToggle(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
            .heightIn(min = PvcSpacing.minimumTouchTarget),
        horizontalArrangement = Arrangement.spacedBy(PvcSpacing.small),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
