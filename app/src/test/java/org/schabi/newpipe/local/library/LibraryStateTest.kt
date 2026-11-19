/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.library

import android.app.Application
import android.graphics.Rect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcTheme
import org.schabi.newpipe.design.PvcThemeMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "en-rUS-sw800dp-w800dp-h1024dp-notnight-mdpi")
class LibraryStateTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun verticalHingeStaysBetweenPanesInBothLayoutDirections() {
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val hinge = Rect(380, 0, 420, 1024)
        compose.setContent {
            PvcTheme(PvcThemeMode.Light) {
                CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                    LibraryLayout(
                        showDetail = true,
                        primary = { Box(Modifier.fillMaxSize().testTag("primary")) },
                        windowHinge = hinge
                    ) {
                        Box(Modifier.fillMaxSize().testTag("detail"))
                    }
                }
            }
        }

        fun leftPane(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.right
        fun rightPane(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
        assertTrue(leftPane("primary") <= hinge.left)
        assertTrue(rightPane("detail") >= hinge.right)
        compose.runOnIdle { direction.value = LayoutDirection.Rtl }
        assertTrue(leftPane("detail") <= hinge.left)
        assertTrue(rightPane("primary") >= hinge.right)
    }

    @Test
    fun largeTextOnShortPhoneKeepsEditorControlsAndRowsReachable() {
        // The mounted 410 x 460 dp display leaves about 275 dp after system and app chrome.
        val rows = List(18) { index ->
            LibraryRow("fixture-$index", "Fixture stream $index", "Uploader · 10:00", "YouTube")
        }
        var played = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                PvcTheme(PvcThemeMode.Light) {
                    Box(Modifier.size(410.dp, 275.dp)) {
                        LibraryList(
                            title = "Fixture playlist",
                            data = LibraryData.Ready(rows),
                            empty = R.string.library_empty_playlist,
                            summary = "18 videos",
                            filter = true,
                            primaryActions = listOf(LibraryAction(R.string.play_all) { played = true }),
                            closeDetail = {}
                        )
                    }
                }
            }
        }
        val list = compose.onNodeWithTag("library_list")
        assertTrue(list.fetchSemanticsNode().boundsInRoot.height >= 88f)
        compose.onNodeWithTag("library_filter").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to playlists").assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Play all").performClick()
        compose.runOnIdle { assertTrue(played) }
        list.performScrollToIndex(10)
        compose.onNodeWithTag("library_row_fixture-10").assertIsDisplayed()
        compose.onNodeWithTag("library_filter").assertIsDisplayed()
    }

    @Test
    fun selectedEditorPreservesExactDuplicateAnchorThroughResizeAndRestore() {
        val rows = List(50) { index ->
            val title = when (index) {
                2, 38 -> "Repeated recording"
                3 -> "After first occurrence"
                39 -> "After second occurrence"
                else -> "Track #$index"
            }
            LibraryRow(key = index.toString(), title = title)
        }
        val width = mutableStateOf(800.dp)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            PvcTheme(PvcThemeMode.Light) {
                Box(Modifier.width(width.value)) {
                    LibraryLayout(showDetail = true, primary = {}) {
                        LibraryList(
                            "Weekend listening",
                            LibraryData.Ready(rows),
                            R.string.library_empty_playlist,
                            filter = true
                        )
                    }
                }
            }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(38)
        compose.onNodeWithText("After second occurrence").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("Track")
        compose.onNodeWithText("Track").assertIsDisplayed()
        compose.runOnIdle { width.value = 400.dp }
        compose.onNodeWithText("Track").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Track").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear filter").performClick()
        compose.onNodeWithText("Repeated recording").assertIsDisplayed()
        compose.onNodeWithText("After second occurrence").assertIsDisplayed()
        compose.runOnIdle { width.value = 800.dp }
        compose.onNodeWithText("After second occurrence").assertIsDisplayed()
    }
}
