/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.player.presentation.PlaybackPresentation.CLOSED
import org.schabi.newpipe.player.presentation.PlaybackPresentation.MAXIMIZED
import org.schabi.newpipe.player.presentation.PlaybackPresentation.MINIMIZED

class PlaybackPresentationReducerTest {
    @Test
    fun closingRequiresAnExplicitOpenToRestorePresentation() {
        val reducer = PlaybackPresentationReducer
        assertEquals(MINIMIZED, reducer.transition(MAXIMIZED, PresentationEvent.MINIMIZE))
        assertEquals(MAXIMIZED, reducer.transition(MINIMIZED, PresentationEvent.RESTORE))
        assertEquals(CLOSED, reducer.transition(MINIMIZED, PresentationEvent.CLOSE))
        assertEquals(CLOSED, reducer.transition(CLOSED, PresentationEvent.RESTORE))
        assertEquals(MAXIMIZED, reducer.transition(CLOSED, PresentationEvent.OPEN))
    }

    @Test
    fun releasedDragCrossesOnlyAfterMidpointUnlessFlingDeterminesDirection() {
        val reducer = PlaybackPresentationReducer
        assertEquals(MAXIMIZED, reducer.settleDrag(MAXIMIZED, 0.5f, 0f, 100f))
        assertEquals(MINIMIZED, reducer.settleDrag(MAXIMIZED, 0.51f, 0f, 100f))
        assertEquals(MINIMIZED, reducer.settleDrag(MAXIMIZED, 0.2f, 100f, 100f))
        assertEquals(MAXIMIZED, reducer.settleDrag(MAXIMIZED, 0.8f, -100f, 100f))
        assertEquals(MAXIMIZED, reducer.settleDrag(MINIMIZED, 0.6f, 0f, 100f))
        assertEquals(CLOSED, reducer.settleDrag(CLOSED, 1f, 500f, 100f))
    }
}
