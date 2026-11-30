package dev.openstream.ui

import dev.openstream.platform.Page
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PagedTest {
    /** Five pages of ten numbers, 0 to 49. */
    private fun numbers(onCall: () -> Unit = {}): suspend (String?) -> Page<Int> = { token ->
        onCall()
        val from = token?.toInt() ?: 0
        Page((from until from + 10).toList(), if (from < 40) "${from + 10}" else null)
    }

    @Test fun loadUntilStopsOnceFound() = runBlocking {
        var calls = 0
        val paged = Paged(this, numbers { calls++ })
        assertTrue(paged.loadUntil { 23 in it })
        assertEquals(30, paged.items.size)
        assertEquals(3, calls)
    }

    @Test fun loadUntilGivesUpAtTheEnd() = runBlocking {
        val paged = Paged(this, numbers())
        assertFalse(paged.loadUntil { 99 in it })
        assertTrue(paged.ended)
        assertEquals(50, paged.items.size)
    }

    @Test fun keepsThePagesNote() = runBlocking {
        val paged = Paged<Int>(this) { Page(emptyList(), null, note = "숨김") }
        assertFalse(paged.more())
        assertEquals("숨김", paged.note)
        assertTrue(paged.ended)
    }
}
