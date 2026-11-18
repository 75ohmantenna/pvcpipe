package org.schabi.newpipe.ui.feed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

@Composable
fun FeedVisibilityDialog(
    title: String,
    accept: String,
    cancel: String,
    labels: List<String>,
    initial: BooleanArray,
    onSave: (BooleanArray) -> Unit,
    onClose: () -> Unit
) {
    var visible by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                labels.forEachIndexed { index, label ->
                    MembershipToggle(label, visible[index], true) { value ->
                        visible = visible.copyOf().apply { this[index] = value }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onSave(visible) }) { Text(accept) }
        },
        dismissButton = {
            TextButton(onClose) { Text(cancel) }
        }
    )
}
