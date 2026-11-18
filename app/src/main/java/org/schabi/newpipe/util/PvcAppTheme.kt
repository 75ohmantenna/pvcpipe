package org.schabi.newpipe.util

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.settings.SettingsPreferences

@Composable
fun PvcAppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val prefs = remember(context) { SettingsPreferences.get(context) }
    val paletteKey = stringResource(R.string.use_system_palette_key)
    val themeKey = stringResource(R.string.theme_key)
    val nightKey = stringResource(R.string.night_theme_key)

    fun mode() = when (ThemeHelper.getThemeForService(context, -1)) {
        R.style.LightTheme -> PvcThemeMode.Light
        R.style.BlackTheme -> PvcThemeMode.Black
        else -> PvcThemeMode.Dark
    }
    var theme by remember(context, configuration) { mutableStateOf(mode()) }
    var dynamicColor by remember(prefs) { mutableStateOf(prefs.getBoolean(paletteKey, true)) }
    DisposableEffect(prefs, configuration) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == themeKey || key == nightKey) theme = mode()
            if (key == null || key == paletteKey) dynamicColor = prefs.getBoolean(paletteKey, true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        listener.onSharedPreferenceChanged(prefs, null)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    PvcTheme(mode = theme, dynamicColor = dynamicColor, content = content)
}
