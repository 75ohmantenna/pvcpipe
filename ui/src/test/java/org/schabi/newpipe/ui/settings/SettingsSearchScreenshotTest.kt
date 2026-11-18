package org.schabi.newpipe.ui.settings

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode

private val resolution = SettingsSearchRow(
    id = "video:resolution",
    title = "Default resolution",
    category = "Video and audio"
)
private val behavior = SettingsSearchRow(
    id = "video:fullscreen",
    title = "Start main player in fullscreen",
    category = "Video and audio > Behavior"
)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class SettingsSearchScreenshotTest {
    @Test
    fun light() = captureResults("settings-search-light", PvcThemeMode.Light)

    @Test
    fun dark() = captureResults("settings-search-dark", PvcThemeMode.Dark)

    @Test
    fun largeText() = captureResults("settings-search-large-text", PvcThemeMode.Light, fontScale = 2f)

    @Test
    @Config(qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
    fun blackTablet() = captureResults("settings-search-black-tablet", PvcThemeMode.Black)

    @Test
    fun noResults() = captureResults(
        "settings-search-empty",
        PvcThemeMode.Light,
        query = "unmatched"
    )

    private fun captureResults(
        name: String,
        mode: PvcThemeMode,
        fontScale: Float = 1f,
        query: String = "video"
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("src/test/screenshots/$name.png") {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                PvcTheme(mode) {
                    SearchFixture(query) {}
                }
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class SettingsSearchSemanticsTest {
    @get:Rule
    val compose = createComposeRule()

    private var selected: SettingsSearchRow? = null

    @Test
    fun unmatchedQueryShowsEmptyState() {
        showScreen()
        compose.onNode(hasSetTextAction()).performTextInput("unmatched")
        compose.onNodeWithText("No results").assertIsDisplayed()
    }

    @Test
    fun resultOpensExactIdAndQueryCanBeCleared() {
        showScreen()
        compose.onNode(hasSetTextAction()).performTextInput("video")
        compose.onNodeWithText(behavior.title).performClick()
        assertEquals(behavior, selected)
        compose.onNodeWithContentDescription("Clear").performClick()
        compose.onNodeWithText(behavior.title).assertDoesNotExist()
    }

    @Test
    fun queryAndScrollPositionSurviveSavedStateRestoration() {
        val rows = List(30) { index ->
            SettingsSearchRow("video:$index", "Video setting ${index + 1}", "Video and audio")
        }
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            PvcTheme(PvcThemeMode.Light) {
                SettingsSearchScreen(
                    labels = SettingsSearchLabels("Search settings", "Clear", "No results"),
                    search = { query -> if (query == "video") rows else emptyList() },
                    onResultSelected = {},
                    focusOnEntry = false
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("video")
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(17)
        compose.onNodeWithText(rows[17].title).assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("video").assertIsDisplayed()
        compose.onNodeWithText(rows[17].title).assertIsDisplayed()
    }

    private fun showScreen() {
        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                SearchFixture(onResultSelected = { selected = it })
            }
        }
    }
}

@Composable
private fun SearchFixture(query: String = "", onResultSelected: (SettingsSearchRow) -> Unit) {
    SettingsSearchScreen(
        labels = SettingsSearchLabels("Search settings", "Clear", "No results"),
        search = { if (it == "video") listOf(resolution, behavior) else emptyList() },
        onResultSelected = onResultSelected,
        focusOnEntry = false,
        initialQuery = query
    )
}
