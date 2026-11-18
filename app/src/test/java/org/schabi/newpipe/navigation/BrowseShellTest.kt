package org.schabi.newpipe.navigation

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BrowseShellTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun layoutUsesAvailableWidthAndHeightAndYieldsToPlayerAndKeyboard() {
        assertEquals(BrowseShellLayout.Bottom, browseShellLayout(599f, 800f, false, false))
        assertEquals(BrowseShellLayout.Rail, browseShellLayout(600f, 360f, false, false))
        assertEquals(BrowseShellLayout.Bottom, browseShellLayout(900f, 359f, false, false))
        assertEquals(BrowseShellLayout.Hidden, browseShellLayout(393f, 820f, false, true))
        assertEquals(BrowseShellLayout.Rail, browseShellLayout(900f, 700f, false, true))
        assertEquals(BrowseShellLayout.Hidden, browseShellLayout(900f, 700f, true, false))
    }

    @Test
    fun resizeKeepsSelectionAndTransfersFocusToCorrespondingDestination() {
        val expanded = mutableStateOf(false)
        val preferredFocus = mutableStateOf<BrowseShellItem?>(null)
        val selected = mutableStateOf(BrowseShellItem.Library)
        var focused = BrowseShellItem.Home

        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                BrowseNavigation(
                    expanded = expanded.value,
                    selected = selected.value,
                    onSelect = { selected.value = it },
                    preferredFocus = preferredFocus.value,
                    onFocused = { focused = it }
                )
            }
        }

        compose.onNodeWithTag("browse_library").assertIsSelected()
        compose.onNodeWithTag("browse_feed").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("browse_feed").assertIsFocused()
        compose.runOnIdle {
            preferredFocus.value = focused
            expanded.value = true
        }
        compose.onNodeWithTag("browse_bar").assertDoesNotExist()
        compose.onNodeWithTag("browse_rail").assertExists()
        compose.onNodeWithTag("browse_feed").assertIsFocused()
        compose.onNodeWithTag("browse_library").assertIsSelected()
        compose.onNodeWithTag("browse_search").performClick().assertIsSelected()
    }

    @Test
    fun serviceMenuSelectsPersistentIdAndKeepsSettingsIndependent() {
        val active = mutableStateOf(0)
        var settingsOpen = false
        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                BrowseToolbarActions(
                    services = listOf(
                        BrowseService(0, "YouTube", R.drawable.ic_smart_display),
                        BrowseService(8, "Kick", R.drawable.ic_circle)
                    ),
                    activeService = active.value,
                    onSelectService = { active.value = it },
                    onSettings = { settingsOpen = true }
                )
            }
        }
        compose.onNodeWithTag("browse_service_picker").performClick()
        compose.onNodeWithTag("browse_service_0").assertIsSelected()
        compose.onNodeWithTag("browse_service_8").performClick()
        compose.onNodeWithTag("browse_service_8").assertDoesNotExist()
        compose.onNodeWithTag("browse_service_picker").performClick()
        compose.onNodeWithTag("browse_service_8").assertIsSelected()
        compose.runOnIdle { assertEquals(8, active.value) }
        compose.onNodeWithTag("browse_service_8").performClick()
        compose.onNodeWithTag("browse_settings").performClick()
        compose.runOnIdle { assertEquals(true, settingsOpen) }
    }
}
