package dev.openstream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    private fun navigation() = Navigation<String> { it.startsWith("video") }

    @Test fun aVideoOpensOverEverything() {
        val nav = navigation()
        nav.open("channel")
        nav.open("video 1")
        assertEquals("video 1", nav.video)
        assertTrue(nav.expanded)
        assertEquals(listOf("channel"), nav.stack.toList())
    }

    @Test fun backShrinksTheVideoInsteadOfClosingIt() {
        val nav = navigation()
        nav.open("video 1")
        assertTrue(nav.canGoBack)
        assertTrue(nav.back())
        assertEquals("video 1", nav.video)
        assertFalse(nav.expanded)
    }

    @Test fun backUnderAShrunkVideoClosesTheScreenOverTheTabs() {
        val nav = navigation()
        nav.open("channel")
        nav.open("video 1")
        nav.back()
        nav.back()
        assertEquals(emptyList<String>(), nav.stack.toList())
        assertEquals("video 1", nav.video)
        // Nothing left to close: back is the system's, and the video goes on in its bar.
        assertFalse(nav.canGoBack)
        assertFalse(nav.back())
    }

    @Test fun aScreenOpenedFromTheVideoShrinksIt() {
        val nav = navigation()
        nav.open("video 1")
        nav.open("channel")
        assertFalse(nav.expanded)
        assertEquals(listOf("channel"), nav.stack.toList())
    }

    @Test fun anotherVideoTakesThePlaceOfTheOne() {
        val nav = navigation()
        nav.open("video 1")
        nav.back()
        nav.open("video 2")
        assertEquals("video 2", nav.video)
        assertTrue(nav.expanded)
    }

    @Test fun theBarOpensBackUp() {
        val nav = navigation()
        nav.open("video 1")
        nav.back()
        nav.expand()
        assertTrue(nav.expanded)
    }

    @Test fun closingTheBarEndsTheVideo() {
        val nav = navigation()
        nav.open("video 1")
        nav.back()
        nav.close()
        assertNull(nav.video)
        assertFalse(nav.expanded)
    }
}
