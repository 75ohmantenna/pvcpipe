/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.navigation

import android.app.Application
import android.graphics.Rect
import android.view.View
import androidx.core.graphics.Insets
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BrowseHingeLayoutTest {
    @Test
    fun tracksSeparatingCreasesAndOccludingHingesOnly() {
        val crease = Rect(500, 0, 500, 600)
        val hinge = Rect(490, 0, 520, 600)
        val flat = InjectedFold(crease, false, FoldingFeature.OcclusionType.NONE)
        val separated = InjectedFold(crease, true, FoldingFeature.OcclusionType.NONE)
        val occluded = InjectedFold(hinge, false, FoldingFeature.OcclusionType.FULL)

        assertNull(BrowseHingeLayout.hingeBounds(WindowLayoutInfo(listOf(flat))))
        assertEquals(crease, BrowseHingeLayout.hingeBounds(WindowLayoutInfo(listOf(separated))))
        assertEquals(hinge, BrowseHingeLayout.hingeBounds(WindowLayoutInfo(listOf(flat, occluded))))
        assertNull(BrowseHingeLayout.hingeBounds(WindowLayoutInfo(emptyList())))
    }

    @Test
    fun physicalHingeSelectsLargerSafePane() {
        val bars = Insets.of(36, 26, 12, 18)
        val padding = BrowseHingeLayout.viewportPadding(
            1000,
            600,
            Rect(490, 0, 510, 600),
            bars,
            rtl = false
        )

        assertEquals(Insets.of(510, 0, 0, 0), padding)
    }

    @Test
    fun flatSeparatingCreaseUsesReadingOrderForEqualPanes() {
        val crease = Rect(500, 0, 500, 600)
        fun padding(rtl: Boolean) = BrowseHingeLayout.viewportPadding(
            1000,
            600,
            crease,
            Insets.NONE,
            rtl
        )

        assertEquals(Insets.of(0, 0, 500, 0), padding(rtl = false))
        assertEquals(Insets.of(500, 0, 0, 0), padding(rtl = true))
    }

    @Test
    fun tabletopKeepsTheShellOnOneSideOfTheHinge() {
        val bars = Insets.of(0, 80, 0, 20)
        val padding = BrowseHingeLayout.viewportPadding(
            800,
            1000,
            Rect(0, 480, 800, 520),
            bars,
            rtl = false
        )
        assertEquals(Insets.of(0, 520, 0, 0), padding)
    }

    @Test
    fun ignoresFeatureOutsideTheAvailableWindow() {
        val padding = BrowseHingeLayout.viewportPadding(
            500,
            600,
            Rect(0, 0, 14, 600),
            Insets.of(20, 0, 0, 0),
            rtl = false
        )
        assertEquals(Insets.NONE, padding)
    }

    @Test
    fun libraryListAndEditorFitOnSeparateSidesWithCorrectReadingOrder() {
        val ltr = BrowseHingeLayout.libraryPaneWidths(900, 420, 450, density = 1f, rtl = false)
        val rtl = BrowseHingeLayout.libraryPaneWidths(900, 420, 450, density = 1f, rtl = true)

        assertEquals(BrowseHingeLayout.LibraryPaneWidths(420, 30, 450), ltr)
        assertEquals(BrowseHingeLayout.LibraryPaneWidths(450, 30, 420), rtl)
    }

    @Test
    fun narrowLibraryHingeUsesSinglePaneAndZeroWidthHingeStillSeparatesPanes() {
        assertNull(BrowseHingeLayout.libraryPaneWidths(750, 270, 290, density = 1f, rtl = false))
        assertNull(BrowseHingeLayout.libraryPaneWidths(750, 435, 450, density = 1f, rtl = false))
        assertEquals(
            BrowseHingeLayout.LibraryPaneWidths(420, 0, 480),
            BrowseHingeLayout.libraryPaneWidths(900, 420, 420, density = 1f, rtl = false)
        )
    }

    @Test
    fun librarySplitAccountsForWindowOffsetAndSpaceUsedByTheRail() {
        val root = object : View(RuntimeEnvironment.getApplication()) {
            override fun getLocationInWindow(outLocation: IntArray) {
                outLocation[0] = 60
                outLocation[1] = 20
            }
        }.apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layout(0, 0, 1020, 600)
        }
        val hinge = Rect(498, 20, 538, 620)
        val bars = Insets.of(24, 0, 16, 0)

        assertEquals(hinge, BrowseHingeLayout.libraryHinge(root, hinge, bars, 1f, 84))
        assertNull(BrowseHingeLayout.libraryHinge(root, hinge, bars, 1f, 120))
    }

    private class InjectedFold(
        override val bounds: Rect,
        override val isSeparating: Boolean,
        override val occlusionType: FoldingFeature.OcclusionType
    ) : FoldingFeature {
        override val orientation = FoldingFeature.Orientation.VERTICAL
        override val state = FoldingFeature.State.FLAT
    }
}
