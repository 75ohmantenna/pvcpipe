/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipPolicyTest {
    @Test
    fun autoEntryRequiresEveryConditionAndNoActiveExcursion() {
        val eligible = booleanArrayOf(true, true, true, true, true, true, false)
        assertTrue(canAutoEnter(eligible))
        for (index in eligible.indices) {
            val ineligible = eligible.copyOf()
            ineligible[index] = !ineligible[index]
            assertFalse("condition at index $index", canAutoEnter(ineligible))
        }
    }

    @Test
    fun correctsPixelAspectBeforeApplyingRotation() {
        assertEquals(4.0 / 3, PipPolicy.aspectRatio(720, 480, 8f / 9, 0)!!, 1e-6)
        assertEquals(0.75, PipPolicy.aspectRatio(720, 480, 8f / 9, 90)!!, 1e-6)
        assertEquals(0.75, PipPolicy.aspectRatio(720, 480, 8f / 9, -90)!!, 1e-6)
        assertEquals(4.0 / 3, PipPolicy.aspectRatio(720, 480, 8f / 9, 180)!!, 1e-6)
    }

    @Test
    fun clampsBothOrdinaryLimitsAndRejectsUnavailableDimensions() {
        assertEquals(2.39, PipPolicy.aspectRatio(3000, 600, 1f, 0)!!, 0.0)
        assertEquals(1 / 2.39, PipPolicy.aspectRatio(3000, 600, 1f, 90)!!, 0.0)
        assertNull(PipPolicy.aspectRatio(0, 480, 1f, 0))
        assertNull(PipPolicy.aspectRatio(720, -1, 1f, 0))
        assertNull(PipPolicy.aspectRatio(720, 480, 0f, 0))
        assertNull(PipPolicy.aspectRatio(720, 480, Float.NaN, 0))
        assertNull(PipPolicy.aspectRatio(720, 480, Float.POSITIVE_INFINITY, 0))
        assertNull(PipPolicy.aspectRatio(720, 480, 1f, 45))
    }

    private fun canAutoEnter(conditions: BooleanArray): Boolean = PipPolicy.canAutoEnter(
        platformSupported = conditions[0],
        permitted = conditions[1],
        backgroundPipSelected = conditions[2],
        ownsOccurrence = conditions[3],
        playingLocalVideo = conditions[4],
        videoVisible = conditions[5],
        excursionActive = conditions[6]
    )
}
