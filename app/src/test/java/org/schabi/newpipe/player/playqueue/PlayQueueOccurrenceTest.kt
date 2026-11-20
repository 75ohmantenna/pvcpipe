/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player.playqueue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class PlayQueueOccurrenceTest {
    @Test
    fun equalUrlsHaveIndependentOccurrenceIds() {
        val first = newItem()
        val second = newItem()

        assertTrue(first.isSameItem(second))
        assertNotEquals(first.occurrenceId, second.occurrenceId)
        assertEquals(first.occurrenceId, roundTrip(first).occurrenceId)
    }

    @Test
    fun legacyItemKeepsItsFieldsAndReceivesAnOccurrenceId() {
        // Written by the unmodified Phase 4 PlayQueueItem from the 0.3.2 exit build.
        val bytes = checkNotNull(javaClass.getResourceAsStream("/legacy/0.3.2/play-queue-item.ser"))
        val item = bytes.use { ObjectInputStream(it).use { input -> input.readObject() as PlayQueueItem } }

        assertEquals("https://example.test/video", item.url)
        assertEquals("Phase 4 item", item.title)
        assertEquals(1_200L, item.recoveryPosition)
        assertEquals(item.occurrenceId, roundTrip(item).occurrenceId)
    }

    @Test
    fun queueWrittenBeforePredictiveBackRetainsSelectionAndHistory() {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/legacy/0.3.2/play-queue-before-predictive-back.ser"))
        val queue = bytes.use { ObjectInputStream(it).use { input -> input.readObject() as PlayQueue } }

        assertEquals(1, queue.index)
        assertEquals("https://example.test/current", queue.item?.url)
        assertEquals(7_300L, queue.item?.recoveryPosition)
        assertTrue(queue.hasPrevious())
        assertEquals(1, queue.index)
        assertTrue(queue.previous())
        assertEquals("https://example.test/previous", queue.item?.url)
        assertFalse(queue.hasPrevious())
    }

    private fun newItem() = PlayQueueItem(
        StreamInfoItem(0, "https://example.test/video", "Two occurrences", StreamType.VIDEO_STREAM)
    )

    private fun roundTrip(item: PlayQueueItem): PlayQueueItem {
        val bytes = ByteArrayOutputStream().apply {
            ObjectOutputStream(this).use { it.writeObject(item) }
        }.toByteArray()
        return ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() as PlayQueueItem }
    }
}
