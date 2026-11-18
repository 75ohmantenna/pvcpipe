package org.schabi.newpipe.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

enum class PvcThemeMode { System, Light, Dark, Black }

object PvcSpacing {
    val small = 8.dp
    val medium = 16.dp
    val large = 24.dp
    val extraLarge = 32.dp
    val minimumTouchTarget = 48.dp
    val readableWidth = 680.dp
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF006B58),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9DF2D8),
    onPrimaryContainer = Color(0xFF002019),
    background = Color(0xFFF5FBF7),
    onBackground = Color(0xFF171D1A),
    surface = Color(0xFFF5FBF7),
    onSurface = Color(0xFF171D1A),
    surfaceVariant = Color(0xFFDAE5E0),
    onSurfaceVariant = Color(0xFF3F4945),
    surfaceContainer = Color(0xFFE8F0EB),
    surfaceContainerHigh = Color(0xFFE2EBE6),
    outline = Color(0xFF6F7975),
    outlineVariant = Color(0xFFBEC9C3)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF81D6BD),
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF005141),
    onPrimaryContainer = Color(0xFF9DF2D8),
    background = Color(0xFF101613),
    onBackground = Color(0xFFDDE5E0),
    surface = Color(0xFF101613),
    onSurface = Color(0xFFDDE5E0),
    surfaceVariant = Color(0xFF3F4945),
    onSurfaceVariant = Color(0xFFBEC9C3),
    surfaceContainer = Color(0xFF1D2521),
    surfaceContainerHigh = Color(0xFF28312C),
    outline = Color(0xFF89948E),
    outlineVariant = Color(0xFF3F4945)
)

private val PvcShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp)
)
private val PvcTypography = Typography()

@Composable
fun PvcTheme(
    mode: PvcThemeMode = PvcThemeMode.System,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val dark = when (mode) {
        PvcThemeMode.System -> isSystemInDarkTheme()
        PvcThemeMode.Light -> false
        PvcThemeMode.Dark, PvcThemeMode.Black -> true
    }
    val palette = when {
        dynamicColor && dark -> dynamicDarkColorScheme(context)
        dynamicColor -> dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(
        colorScheme = if (mode == PvcThemeMode.Black) {
            palette.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceContainer = Color(0xFF101412),
                surfaceContainerHigh = Color(0xFF19201B)
            )
        } else {
            palette
        },
        typography = PvcTypography,
        shapes = PvcShapes,
        content = content
    )
}
