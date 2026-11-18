package org.schabi.newpipe.screenshot

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.about.AboutScreen
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.error.ErrorReportActions
import org.schabi.newpipe.error.ErrorReportDetails
import org.schabi.newpipe.error.ErrorReportScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-mdpi-notnight")
class LeafScreensScreenshotTest {
    @Test
    fun aboutLight() = captureAbout("about-light", PvcThemeMode.Light)

    @Test
    fun aboutDark() = captureAbout("about-dark", PvcThemeMode.Dark)

    @Test
    fun aboutLargeText() = captureAbout("about-large-text", PvcThemeMode.Light, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-mdpi-notnight")
    fun aboutTablet() = captureAbout("about-tablet", PvcThemeMode.Light)

    @Test
    fun reportLight() = captureReport("error-report-light", PvcThemeMode.Light)

    @Test
    fun reportDark() = captureReport("error-report-dark", PvcThemeMode.Dark)

    @Test
    fun reportLargeText() = captureReport("error-report-large-text", PvcThemeMode.Light, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-mdpi-notnight")
    fun reportBlackTablet() = captureReport("error-report-black-tablet", PvcThemeMode.Black)

    private fun captureAbout(name: String, mode: PvcThemeMode, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                PvcTheme(mode) {
                    AboutScreen("0.3.0", "org.seventyfiveohmantenna.pvcpipe", "release") {}
                }
            }
        }
    }

    private fun captureReport(name: String, mode: PvcThemeMode, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                PvcTheme(mode) {
                    ErrorReportScreen(
                        details = ErrorReportDetails(
                            message = "The app encountered an unexpected error.",
                            values = listOf(
                                "UI Error", "Open settings", "en", "US", "en_US", "YouTube",
                                "2026-11-18T12:00:00Z", "org.seventyfiveohmantenna.pvcpipe",
                                "0.3.0", "Android 14 (34)"
                            ),
                            stackTrace = "java.lang.IllegalStateException: Synthetic fixture"
                        ),
                        comment = "",
                        onCommentChanged = {},
                        logAvailable = mode != PvcThemeMode.Light,
                        includeLog = false,
                        onIncludeLogChanged = {},
                        actions = ErrorReportActions({}, {}, {}, {}, {}, {})
                    )
                }
            }
        }
    }
}
