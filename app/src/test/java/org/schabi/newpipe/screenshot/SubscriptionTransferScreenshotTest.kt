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
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.local.subscription.SubscriptionImportConfirmation
import org.schabi.newpipe.local.subscription.SubscriptionImportScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class SubscriptionTransferScreenshotTest {
    @Test
    fun documentLight() = captureImport("document-light", PvcThemeMode.Light, viaUrl = false)

    @Test
    fun profileDark() = captureImport("profile-dark", PvcThemeMode.Dark)

    @Test
    fun profileLargeText() = captureImport("profile-large-text", PvcThemeMode.Light, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun documentTablet() = captureImport("document-tablet", PvcThemeMode.Light, viaUrl = false)

    @Test
    fun confirmation() = captureRoboImage("src/test/screenshots/subscription-import-confirmation.png") {
        PvcTheme(PvcThemeMode.Dark) {
            SubscriptionImportConfirmation({}, {})
        }
    }

    private fun captureImport(name: String, mode: PvcThemeMode, fontScale: Float = 1f, viaUrl: Boolean = true) {
        RuntimeEnvironment.setFontScale(fontScale)
        val context = RuntimeEnvironment.getApplication()
        val instructions = if (viaUrl) {
            context.getString(R.string.import_soundcloud_instructions, "https://soundcloud.com/you")
        } else {
            context.getString(R.string.import_youtube_instructions, "https://takeout.google.com/")
        }
        val urlHint = context.getString(R.string.import_soundcloud_instructions_hint).takeIf { viaUrl }
        captureRoboImage("src/test/screenshots/subscription-import-$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                PvcTheme(mode) {
                    SubscriptionImportScreen(instructions, urlHint, {}, {})
                }
            }
        }
    }
}
