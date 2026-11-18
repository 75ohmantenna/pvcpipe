package org.schabi.newpipe.fragments.list.videos

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.PvcAppTheme

internal fun relatedAutoplayHeader(context: Context) = ComposeView(context).apply {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        PvcAppTheme {
            val prefs = remember(context) { SettingsPreferences.get(context) }
            val prefKey = stringResource(R.string.auto_queue_key)
            var checked by remember(prefs, prefKey) { mutableStateOf(prefs.getBoolean(prefKey, false)) }
            DisposableEffect(prefs, prefKey) {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == null || key == prefKey) checked = prefs.getBoolean(prefKey, false)
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            RelatedAutoplayToggle(checked) {
                checked = it
                prefs.edit { putBoolean(prefKey, it) }
            }
        }
    }
}

@Composable
internal fun RelatedAutoplayToggle(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, onValueChange = onChange, role = Role.Switch)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            stringResource(R.string.auto_queue_toggle),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}
