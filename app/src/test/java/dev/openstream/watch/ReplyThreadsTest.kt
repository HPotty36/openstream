package dev.openstream.watch

import org.junit.Assert.assertEquals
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
}
