package org.schabi.newpipe.fragments.list.comments

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.comments.CommentsInfoItem

class CommentPaneSelectionTest {
    @Test
    fun selectionPrefersTheExactOccurrenceWhenIdsRepeat() {
        val first = comment(0, "first-stream", "comment")
        val second = comment(0, "first-stream", "comment")
        assertEquals(1, findCommentIndex(listOf(first, second), second))
    }

    @Test
    fun restoredCommentFindsItsServiceAndStream() {
        val anotherService = comment(1, "first-stream", "comment")
        val anotherStream = comment(0, "second-stream", "comment")
        val restored = comment(0, "first-stream", "comment")
        val saved = comment(0, "first-stream", "comment")
        assertEquals(2, findCommentIndex(listOf(anotherService, anotherStream, saved), restored))
    }

    @Test
    fun selectionWithoutAnIdDoesNotMatchUnrelatedRows() {
        assertEquals(-1, findCommentIndex(listOf(comment(0, "stream", "")), comment(0, "stream", "")))
    }

    private fun comment(serviceId: Int, url: String, id: String) = CommentsInfoItem(serviceId, url, "").apply { commentId = id }
}
