package org.schabi.newpipe.fragments.list

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.schabi.newpipe.ui.browse.BrowseRow
import org.schabi.newpipe.ui.browse.visibleBrowseRows

class BrowseResultsTest {
    @Test
    fun filteringAcrossPagesPreservesDuplicateOccurrencesAndRawOffsets() {
        val duplicate = row(1, "Episode")
        val firstPage = listOf(row(0, "Live now", live = true), duplicate)
        val secondPage = listOf(duplicate.copy(offset = 2), row(3, "Live again", live = true))
        val allRows = firstPage + secondPage

        val filtered = visibleBrowseRows(allRows, hideLive = true)
        assertEquals(listOf(1, 2), filtered.map { it.offset })
        assertSame(firstPage[1], filtered[0])
        assertSame(secondPage[0], filtered[1])
        assertSame(allRows, visibleBrowseRows(allRows, hideLive = false))
    }

    @Test
    fun wholeFilteredPageIsReversible() {
        val allRows = listOf(row(0, "Live audio", live = true))
        assertEquals(emptyList<BrowseRow>(), visibleBrowseRows(allRows, hideLive = true))
        assertEquals(listOf(0), visibleBrowseRows(allRows, hideLive = false).map { it.offset })
    }

    private fun row(offset: Int, title: String, live: Boolean = false) = BrowseRow(
        offset,
        title,
        "",
        "YouTube",
        Color.Red,
        null,
        live,
        true
    )
}
