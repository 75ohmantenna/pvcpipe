package org.schabi.newpipe.fragments.list.search

import android.app.Application
import android.content.Context
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.filter.LibraryStringIds
import org.schabi.newpipe.fragments.list.search.filter.SearchFilterLogic
import org.schabi.newpipe.pvc.feature.savesearchpresets.data.EntryDatabase
import org.schabi.newpipe.pvc.feature.savesearchpresets.data.EntryStore
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class SearchControlsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun metadataTapOpensAndLongPressCopiesWithoutOpening() {
        val url = "https://example.test/safety"
        val opened = mutableListOf<String>()
        val copied = mutableListOf<String>()
        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                SearchMetadata(
                    """<a href="$url">Read more</a>""",
                    onOpenLink = { opened += it },
                    onCopyLink = { copied += it }
                )
            }
        }
        val node = compose.onNodeWithText("Read more")
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val glyph = layouts.single().getBoundingBox(2)
        assertTrue("Native text layout must expose a hittable glyph: $glyph", !glyph.isEmpty)
        val point = glyph.center

        node.performTouchInput { click(point) }
        compose.runOnIdle {
            assertEquals("After tap, opened=$opened copied=$copied", listOf(url), opened)
            assertTrue("Tap must not copy: $copied", copied.isEmpty())
        }

        node.performTouchInput { longClick(point) }
        compose.runOnIdle {
            assertEquals("After long press, opened=$opened copied=$copied", listOf(url), opened)
            assertEquals("After long press, opened=$opened copied=$copied", listOf(url), copied)
        }
        val actions = node.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val context = RuntimeEnvironment.getApplication()
        val openAction = actions.single { it.label == context.getString(R.string.search_open_link, "Read more") }
        val copyAction = actions.single { it.label == context.getString(R.string.search_copy_link, "Read more") }
        compose.runOnIdle {
            assertEquals(listOf(url), opened)
            assertTrue(openAction.action())
            assertTrue(copyAction.action())
            assertEquals(listOf(url, url), opened)
            assertEquals(listOf(url, url), copied)
        }
    }

    @Test
    fun metadataLinksHaveIndependentDpadTargets() {
        val first = "https://example.test/first"
        val second = "https://example.test/second"
        lateinit var input: InputModeManager
        val opened = mutableListOf<String>()
        compose.setContent {
            input = LocalInputModeManager.current
            PvcTheme(PvcThemeMode.Light) {
                SearchMetadata(
                    """<a href="$first">First</a> and <a href="$second">Second</a>""",
                    onOpenLink = { opened += it },
                    onCopyLink = {}
                )
            }
        }
        compose.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        val links = compose.onAllNodes(hasClickAction(), useUnmergedTree = true).assertCountEquals(2)
        for (index in 0..1) {
            links[index].performSemanticsAction(SemanticsActions.RequestFocus)
                .assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionCenter) }
        }
        compose.runOnIdle { assertEquals(listOf(first, second), opened) }
    }

    @Test
    fun alternateFilterMenuUpdatesExclusiveSelectionAndAppliesThroughSearchLogic() {
        val context = RuntimeEnvironment.getApplication()
        SettingsPreferences.initialize(context)
        SettingsPreferences.get(context).edit().putString(
            context.getString(R.string.search_filter_ui_key),
            context.getString(R.string.search_filter_ui_option_menu_style_key)
        ).apply()
        val model = SearchViewModel(
            ServiceList.YouTube.serviceId,
            SearchFilterLogic.Factory.Variant.SEARCH_FILTER_LOGIC_DEFAULT,
            emptyList(),
            emptyList(),
            EntryStore(EntryDatabase(context.getSharedPreferences("search-test-presets", Context.MODE_PRIVATE)))
        )

        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                SearchFilterControls(model, onDismiss = {}, onPresets = {})
            }
        }
        val factory = ServiceList.YouTube.searchQHFactory
        val group = factory.availableContentFilter.filterGroups.first()
        val channels = group.filterItems.first { it.nameId == LibraryStringIds.SEARCH_FILTERS_CHANNELS }
        val label = ServiceHelper.getTranslatedFilterString(channels.nameId, context)
        val all = ServiceHelper.getTranslatedFilterString(LibraryStringIds.SEARCH_FILTERS_ALL, context)

        compose.onNodeWithText(label).performClick().assertIsSelected()
        compose.onNodeWithText(all).assertIsNotSelected()
        compose.onNodeWithText(context.getString(R.string.search)).performClick()

        compose.runOnIdle {
            assertTrue(model.doSearchLiveData.value == true)
            assertEquals(listOf(channels.identifier), model.userSelectedContentFilterListLiveData.value)
        }
    }
}
