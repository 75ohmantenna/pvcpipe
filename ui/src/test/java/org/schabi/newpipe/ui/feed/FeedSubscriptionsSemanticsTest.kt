package org.schabi.newpipe.ui.feed

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-w393dp-h960dp-notnight-mdpi")
class FeedSubscriptionsSemanticsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun cachedRowsAndFilterStayUsableDuringRefresh() {
        var state by mutableStateOf(sampleFeed)
        var requests = 0
        var cancellations = 0
        var filters = 0
        var selected: Long? = null
        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                SampleFeed(
                    state,
                    onRefresh = {
                        requests++
                        state = state.copy(refresh = FeedProgress("2/5", 0.4f))
                    },
                    onCancel = {
                        cancellations++
                        state = state.copy(refresh = null)
                    },
                    onFilter = { filters++ },
                    onStream = { selected = it }
                )
            }
        }
        compose.onNodeWithTag("feed-refresh").performClick()
        compose.onNodeWithTag("feed-progress").assertIsDisplayed()
        compose.onNodeWithText(sampleFeed.rows.first().title).performClick()
        compose.onNodeWithTag("feed-filters").performClick()
        compose.onNodeWithTag("feed-cancel").performClick()
        compose.onNodeWithTag("feed-refresh").assertIsDisplayed()
        assertEquals(listOf(1, 1, 1), listOf(requests, cancellations, filters))
        assertEquals(1L, selected)
    }

    @Test
    fun changingFeedVisibilityRequiresConfirmation() {
        var saved: BooleanArray? = null
        var open by mutableStateOf(true)
        compose.setContent {
            PvcTheme {
                if (open) {
                    FeedVisibilityDialog(
                        "Show streams",
                        "OK",
                        "Cancel",
                        listOf("Upcoming"),
                        booleanArrayOf(true),
                        { saved = it },
                        { open = false }
                    )
                }
            }
        }
        compose.onNodeWithText("Upcoming").assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(null, saved)
        compose.runOnIdle { open = true }
        compose.onNodeWithText("Upcoming").assertIsOn().performClick()
        compose.onNodeWithText("OK").performClick()
        assertEquals(false, saved?.single())
    }

    @Test
    fun feedScrollSurvivesSavedStateRestore() {
        val rows = List(50) { index -> sampleFeed.rows[0].copy(id = index.toLong(), title = "Feed stream $index") }
        val loaded = sampleFeed.copy(rows = rows)
        var state by mutableStateOf(loaded)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { PvcTheme { SampleFeed(state = state) } }
        compose.onNodeWithTag("pvcpipe_feed_list").performScrollToIndex(21)
        compose.onNodeWithText(rows[20].title).assertIsDisplayed()
        compose.runOnIdle { state = FeedScreenState(loading = true) }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { state = loaded }
        compose.onNodeWithText(rows[20].title).assertIsDisplayed()
    }

    @Test
    fun transferActionsUseSeparateRowsAtLargeFontSize() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                PvcTheme { SampleSubscriptions() }
            }
        }
        val importBounds = compose.onNodeWithText("Import from").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val exportBounds = compose.onNodeWithText("Export subscriptions").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(exportBounds.top >= importBounds.bottom)
        assertEquals(importBounds.width, exportBounds.width, 1f)
    }

    @Test
    fun serviceHeadersAndChannelRowsSurviveAdaptiveLayoutChange() {
        var state by mutableStateOf(sampleSubscriptions)
        compose.setContent { PvcTheme { SampleSubscriptions(state) } }
        val grid = compose.onNodeWithTag("pvcpipe_subscriptions_list")
        grid.performScrollToNode(hasText("Workshop Bench"))
        compose.onNodeWithText("Workshop Bench").assertIsDisplayed()
        compose.onNodeWithText("Subscriptions").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.runOnIdle { state = state.copy(grid = true, groupGrid = true) }
        compose.onNodeWithText("Workshop Bench").assertIsDisplayed()
        compose.onNode(hasText("YouTube") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertIsDisplayed()
    }
}
