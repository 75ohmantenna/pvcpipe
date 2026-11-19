/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.presentation

import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PlaybackExcursionsTest {
    @Test
    fun anUnrelatedResultAndALaunchFailureKeepTheOtherExcursion() {
        val excursions = PlaybackExcursions()
        excursions.beginResult(8)
        val failedLaunch = excursions.beginResult(8)
        excursions.finishResult(4)
        excursions.cancelResult(8, failedLaunch)
        assertTrue(excursions.isActive())

        excursions.finishResult(8)
        assertFalse(excursions.isActive())
    }

    @Test
    fun recreationPreservesThePendingPickerAndTaskDepartureIndependently() {
        val excursions = PlaybackExcursions()
        excursions.beginResult(8)
        excursions.beginDeparture()
        excursions.onPause()

        val restored = PlaybackExcursions()
        restored.restore(excursions.save())
        restored.onResume()
        assertTrue(restored.isActive())
        restored.finishResult(8)
        assertFalse(restored.isActive())
    }

    @Test
    fun aDepartureEndsOnlyAfterLeavingAndReturningOrBeingCancelled() {
        val excursions = PlaybackExcursions()
        val token = excursions.beginDeparture()
        excursions.onResume()
        assertTrue(excursions.isActive())

        excursions.cancelDeparture(token)
        assertFalse(excursions.isActive())
    }
}
