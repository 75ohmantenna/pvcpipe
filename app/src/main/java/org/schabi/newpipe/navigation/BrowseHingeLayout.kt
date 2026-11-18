/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.navigation

import android.graphics.Rect
import android.view.View
import androidx.core.graphics.Insets
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import java.util.function.Consumer
import kotlinx.coroutines.launch

/** Keeps the browse shell within the larger usable pane when a hinge divides the window. */
object BrowseHingeLayout {
    @JvmStatic
    fun observe(activity: FragmentActivity, onChanged: Consumer<Rect?>) {
        val tracker = WindowInfoTracker.getOrCreate(activity)
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                tracker.windowLayoutInfo(activity).collect { onChanged.accept(hingeBounds(it)) }
            }
        }
    }

    internal fun hingeBounds(info: WindowLayoutInfo): Rect? = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull {
        it.isSeparating || it.occlusionType == FoldingFeature.OcclusionType.FULL
    }?.bounds?.let(::Rect)

    /** Convert the feature's window-relative position into the shell's layout coordinates. */
    @JvmStatic
    fun viewportPadding(root: View, windowBounds: Rect?, safeInsets: Insets): Insets {
        if (windowBounds == null) return Insets.NONE
        return viewportPadding(
            root.width,
            root.height,
            root.toLocalBounds(windowBounds),
            safeInsets,
            root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        )
    }

    internal fun viewportPadding(
        width: Int,
        height: Int,
        hinge: Rect,
        safeInsets: Insets,
        rtl: Boolean
    ): Insets {
        val safeRight = width - safeInsets.right
        val safeBottom = height - safeInsets.bottom
        if (safeRight <= safeInsets.left || safeBottom <= safeInsets.top) return Insets.NONE
        // A separating crease can have zero thickness; still keep the shell on one side.
        if (hinge.height() >= hinge.width()) {
            if (hinge.bottom <= safeInsets.top || hinge.top >= safeBottom ||
                hinge.right <= safeInsets.left || hinge.left >= safeRight
            ) {
                return Insets.NONE
            }
            val leftWidth = hinge.left - safeInsets.left
            val rightWidth = safeRight - hinge.right
            if (leftWidth <= 0 && rightWidth <= 0) return Insets.NONE
            val leftPane = leftWidth > rightWidth || (leftWidth == rightWidth && !rtl)
            return if (leftPane) {
                Insets.of(0, 0, width - hinge.left, 0)
            } else {
                Insets.of(hinge.right, 0, 0, 0)
            }
        }

        if (hinge.right <= safeInsets.left || hinge.left >= safeRight ||
            hinge.bottom <= safeInsets.top || hinge.top >= safeBottom
        ) {
            return Insets.NONE
        }
        val topHeight = hinge.top - safeInsets.top
        val bottomHeight = safeBottom - hinge.bottom
        if (topHeight <= 0 && bottomHeight <= 0) return Insets.NONE
        return if (topHeight >= bottomHeight) {
            Insets.of(0, 0, 0, height - hinge.top)
        } else {
            Insets.of(0, hinge.bottom, 0, 0)
        }
    }

    /** Use both panes only if the Library list and editor fit without spanning the hinge. */
    @JvmStatic
    fun libraryHinge(
        root: View,
        windowBounds: Rect?,
        safeInsets: Insets,
        density: Float,
        railWidthPx: Int
    ): Rect? {
        if (windowBounds == null) return null
        val hinge = root.toLocalBounds(windowBounds)
        if (hinge.height() <= hinge.width() ||
            hinge.bottom <= safeInsets.top || hinge.top >= root.height - safeInsets.bottom
        ) {
            return null
        }

        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val contentLeft = safeInsets.left + if (rtl) 0 else railWidthPx
        val contentRight = root.width - safeInsets.right - if (rtl) railWidthPx else 0
        val panes = libraryPaneWidths(
            contentRight - contentLeft,
            hinge.left - contentLeft,
            hinge.right - contentLeft,
            density,
            rtl
        )
        return if (panes == null) null else Rect(windowBounds)
    }

    internal data class LibraryPaneWidths(val primary: Int, val divider: Int, val detail: Int)

    internal fun libraryPaneWidths(
        width: Int,
        hingeLeft: Int,
        hingeRight: Int,
        density: Float,
        rtl: Boolean
    ): LibraryPaneWidths? {
        if (hingeLeft <= 0 || hingeLeft > hingeRight || hingeRight >= width) return null
        val left = hingeLeft
        val right = width - hingeRight
        val primary = if (rtl) right else left
        val detail = if (rtl) left else right
        if (primary < 320 * density || detail < 360 * density) return null
        return LibraryPaneWidths(primary, hingeRight - hingeLeft, detail)
    }

    private fun View.toLocalBounds(windowBounds: Rect): Rect {
        val position = IntArray(2).also(::getLocationInWindow)
        return Rect(windowBounds).apply { offset(-position[0], -position[1]) }
    }
}
