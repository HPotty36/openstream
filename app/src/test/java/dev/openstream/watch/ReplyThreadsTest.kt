package dev.openstream.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyThreadsTest {
    // The list starts with the video's header and the comments title.
    @Test fun withNoThreadOpenACommentIsTwoRowsAfterItsIndex() {
        assertEquals(2, rowOfComment(0, emptyMap()))
        assertEquals(7, rowOfComment(5, emptyMap()))
    }

    // An open thread adds its bar, its replies and its footer under its comment.
    @Test fun anOpenThreadAboveMovesTheCommentDown() {
        assertEquals(2 + 3 + (1 + 10 + 1), rowOfComment(3, mapOf(1 to 10)))
    }

    @Test fun aThreadBelowOrUnderTheCommentItselfDoesNotMoveIt() {
        assertEquals(5, rowOfComment(3, mapOf(3 to 10, 7 to 4)))
    }

    // Comment 0 at row 2 with 10 replies: its bar at row 3, replies at 4..13, footer at 14, comment 1 at 15.
    private val oneThread = mapOf(0 to 10)

    @Test fun theBarIsPinnedWhileTheRepliesScrollBy() {
        assertEquals(0, pinnedThread(5, 0, oneThread))
        assertEquals(0, pinnedThread(14, 0, oneThread))
        // The bar itself partly scrolled away.
        assertEquals(0, pinnedThread(3, 10, oneThread))
    }

    // Seen on the phone: a sticky header stayed pinned over the comments after its thread.
    @Test fun theBarLetsGoOnceTheThreadIsPast() {
        assertNull(pinnedThread(15, 0, oneThread))
        assertNull(pinnedThread(2, 0, oneThread))
        // The bar in its own place at the top needs no copy.
        assertNull(pinnedThread(3, 0, oneThread))
        assertNull(pinnedThread(5, 0, emptyMap()))
    }

    @Test fun pinsTheThreadBeingScrolledWhenSeveralAreOpen() {
        // Comment 2 sits at 16 under the first thread; its bar at 17, replies 18..22, footer 23.
        assertEquals(2, pinnedThread(20, 0, mapOf(0 to 10, 2 to 5)))
        assertEquals(0, pinnedThread(8, 0, mapOf(0 to 10, 2 to 5)))
        assertNull(pinnedThread(24, 0, mapOf(0 to 10, 2 to 5)))
    }
}
