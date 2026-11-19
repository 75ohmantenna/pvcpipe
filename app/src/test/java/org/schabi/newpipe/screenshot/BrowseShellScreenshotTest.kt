package org.schabi.newpipe.screenshot

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.navigation.BrowseNavigation
import org.schabi.newpipe.navigation.BrowseService
import org.schabi.newpipe.navigation.BrowseShellItem
import org.schabi.newpipe.navigation.BrowseToolbarActions

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h740dp-notnight-mdpi")
class BrowseShellScreenshotTest {
    @Test
    fun homeLight() = capture("shell-home-light", BrowseShellItem.Home, PvcThemeMode.Light)

    @Test
    fun feedDark() = capture("shell-feed-dark", BrowseShellItem.Feed, PvcThemeMode.Dark)

    @Test
    fun libraryLargeText() = capture("shell-library-large-text", BrowseShellItem.Library, PvcThemeMode.Light, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-w820dp-h660dp-notnight-mdpi")
    fun searchTablet() = capture("shell-search-tablet-rtl", BrowseShellItem.Search, PvcThemeMode.Light, expanded = true)

    @Test
    @Config(qualifiers = "en-rUS-w820dp-h660dp-night-mdpi")
    fun homeBlackTablet() = capture("shell-home-black-tablet", BrowseShellItem.Home, PvcThemeMode.Black, expanded = true)

    private fun capture(
        name: String,
        selected: BrowseShellItem,
        mode: PvcThemeMode,
        fontScale: Float = 1f,
        expanded: Boolean = false
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, fontScale),
                LocalLayoutDirection provides if (selected == BrowseShellItem.Search) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
                PvcTheme(mode) {
                    Surface(Modifier.fillMaxSize()) {
                        Row {
                            if (expanded) BrowseNavigation(true, selected, {})
                            Column(Modifier.weight(1f)) {
                                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(selected.label),
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleLarge
                                        )
                                        BrowseToolbarActions(
                                            services = listOf(BrowseService(0, "YouTube", R.drawable.ic_smart_display)),
                                            activeService = 0,
                                            onSelectService = {},
                                            onSettings = {}
                                        )
                                    }
                                }
                                Box(Modifier.weight(1f))
                                if (!expanded) BrowseNavigation(false, selected, {})
                            }
                        }
                    }
                }
            }
        }
    }
}
