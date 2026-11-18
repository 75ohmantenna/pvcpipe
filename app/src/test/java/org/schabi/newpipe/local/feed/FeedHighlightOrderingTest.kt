/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.feed

import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedHighlightOrderingTest {
    private val cutoff = OffsetDateTime.parse("2026-11-01T12:00:00Z")

    @Test
    fun oldPinnedLiveStreamDoesNotSuppressNewUploadsOrUndatedItemsBelowIt() {
        val feedInDisplayOrder = listOf(cutoff.minusDays(1), null, cutoff.plusMinutes(1), cutoff)

        assertEquals(
            listOf(false, true, true, false),
            feedInDisplayOrder.map { isNewFeedStream(it, cutoff) }
        )
        assertEquals(
            listOf(false, true, false, false),
            feedInDisplayOrder.map { isNewFeedStream(it, cutoff.plusDays(1)) }
        )
    }
}
