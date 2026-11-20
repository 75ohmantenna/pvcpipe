package org.schabi.newpipe.pvc.feature.logcat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundLogcatTest {
    @Test
    fun retainsRecentEntriesWithoutBufferMarkersOrPopupRelayoutNoise() {
        val entries = ForegroundLogcat.retainRecentLines(
            sequenceOf(
                "--------- beginning of main",
                "ViewRootImpl: PopupWindow Relayout",
                "ViewRootImpl: regular message"
            ) + (1..1_000).asSequence().map { "Log entry $it" }
        )

        assertEquals(1_000, entries.size)
        assertEquals("Log entry 1", entries.first())
        assertEquals("Log entry 1000", entries.last())
        assertEquals(
            listOf("ViewRootImpl: regular message"),
            ForegroundLogcat.retainRecentLines(
                sequenceOf(
                    "--------- beginning of main",
                    "ViewRootImpl: PopupWindow Relayout",
                    "ViewRootImpl: regular message"
                )
            )
        )
    }

    @Test
    fun boundsTextForTheShareIntentAndFiltersCaseInsensitively() {
        val older = "a".repeat(160_000)
        val latest = "The latest MESSAGE"
        val entries = ForegroundLogcat.retainRecentLines(sequenceOf(older, latest))

        assertEquals(listOf(latest), entries)
        assertTrue(
            ForegroundLogcat.retainRecentLines(sequenceOf(older)).single().length < 160_000
        )
        assertEquals(listOf(latest), ForegroundLogcat.filter(entries, "message"))
        assertTrue(ForegroundLogcat.filter(entries, "absent").isEmpty())
    }
}
