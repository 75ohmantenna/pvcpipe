package org.schabi.newpipe.fragments.list.channel

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.function.BiConsumer
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.list.playlist.PlaylistActions
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.util.PvcAppTheme

internal class ChannelClipFilters(view: ComposeView, onChange: BiConsumer<String, String>) {
    private var filters by mutableStateOf<Pair<String, String>?>(null)

    init {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            PvcAppTheme {
                filters?.let { (sort, range) ->
                    ClipFilters(sort, range, onChange::accept)
                }
            }
        }
    }

    fun update(sort: String, range: String) {
        filters = sort to range
    }
}

internal class ChannelTabPlaylistActions(context: Context, onPlayback: BiConsumer<PlayerType, Boolean>) {
    var visible by mutableStateOf(false)

    val view = ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            PvcAppTheme {
                if (visible) {
                    PlaylistActions(onPlayback::accept)
                }
            }
        }
    }
}

private val sortOptions = mapOf(
    "views" to R.string.search_filters_views,
    "date" to R.string.search_filters_upload_date
)

private val timeOptions = mapOf(
    "day" to R.string.search_filters_past_day,
    "week" to R.string.search_filters_past_week,
    "month" to R.string.search_filters_past_month,
    "all" to R.string.search_filters_any_time
)

@Composable
private fun ClipFilters(sort: String, range: String, onChange: (String, String) -> Unit) {
    Surface {
        FlowRow(
            Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ClipMenu(sort, sortOptions, R.string.kick_clips_sort_selected) { onChange(it, range) }
            ClipMenu(range, timeOptions, R.string.kick_clips_time_selected) { onChange(sort, it) }
        }
    }
}

@Composable
private fun ClipMenu(
    value: String,
    values: Map<String, Int>,
    @StringRes label: Int,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(label, stringResource(values.getValue(value))))
            Icon(painterResource(R.drawable.ic_arrow_drop_down), null, Modifier.size(20.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            values.forEach { (option, optionLabel) ->
                DropdownMenuItem(
                    text = { Text(stringResource(optionLabel)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    modifier = Modifier.semantics { selected = option == value },
                    trailingIcon = { RadioButton(selected = option == value, onClick = null) }
                )
            }
        }
    }
}
