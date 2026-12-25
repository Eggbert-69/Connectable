package com.eggbert.worldwideegg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarAndFindTest {
    // a cover screen: 1080 x 2400, 80 status bar, 60 navigation bar
    private fun room(ime: Int = 0) = BarRoom(1080, 2400, 80, 60, ime, 30, 25)
    private val barH = 140; private val miniH = 90

    @Test fun `starts at the bottom, in the middle`() {
        assertEquals(2400 - 60 - 25 - 140f, BarMath.top(BarSpot(), room(), barH), 0.1f)
        assertEquals((1080 - 1020) / 2f, BarMath.left(BarSpot(), room(), 1020), 0.1f)
        // the small one sits on the same bottom line
        assertEquals(2400 - 60 - 25 - 90f, BarMath.miniTop(BarSpot(), room(), barH, miniH), 0.1f)
    }

    @Test fun `the keyboard pushes a low bar up and leaves a high one alone`() {
        assertEquals(2400 - 900 - 25 - 140f, BarMath.top(BarSpot(), room(900), barH), 0.1f)
        val high = BarSpot(0.5f, 0.1f)
        assertEquals(BarMath.top(high, room(), barH), BarMath.top(high, room(900), barH), 0.1f)
    }

    @Test fun `dropping it somewhere brings it back to the same place`() {
        for (h in listOf(barH, miniH)) for (top in listOf(300f, 900f, 1700f)) {
            val s = BarMath.spot(300f, top, h, room(), 40f, 30f)
            val back = if (h == barH) BarMath.top(s, room(), barH) else BarMath.miniTop(s, room(), barH, miniH)
            assertEquals(top, back, 1f)
        }
    }

    @Test fun `close to an edge or the middle, it snaps`() {
        assertEquals(BarSpot(0.5f, 1f), BarMath.spot(560f, 2170f, barH, room(), 40f, 30f))
        assertEquals(BarSpot(0.5f, 0f), BarMath.spot(520f, 110f, barH, room(), 40f, 30f))
    }

    @Test fun `never leaves the screen`() {
        for (x in listOf(0f, 0.2f, 1f)) for (y in listOf(0f, 0.5f, 1f)) {
            val s = BarSpot(x, y)
            val l = BarMath.left(s, room(), 300); assertTrue(l >= 30 && l + 300 <= 1050)
            val t = BarMath.top(s, room(2200), barH); assertTrue(t >= 80)
        }
    }

    @Test fun `slow scrolling still hides the bar and a wobble doesn't`() {
        val s = BarMath.Scroll(hideAfter = 60, showAfter = 120, topZone = 20)
        s.reset(500)
        val slow = (1..30).map { s.on(500 + it * 5) }
        assertTrue(true in slow)
        assertNull(s.on(640)); assertNull(s.on(648))
        assertEquals(false, s.on(10))
    }

    @Test fun `host without android's help`() {
        assertEquals("reddit.com", plainHost("https://reddit.com/r/a?x=1"))
        assertEquals("a.b.co", plainHost("http://a.b.co:8080/x"))
        assertEquals("x.com", plainHost("https://x.com#top"))
        assertNull(plainHost("https://me:pw@evil.com/"))
        assertNull(plainHost("https://good.com@evil.com/"))
        assertNull(plainHost("about:blank")); assertNull(plainHost("https:///x"))
    }

    @Test fun `finds the right page first`() {
        val list = listOf(
            Page("https://news.site/story?ref=reddit", "Something about reddit", 5),
            Page("https://www.youtube.com/watch?v=1", "Pasta by Joshua Weissman", 4),
            Page("https://www.reddit.com/r/android/", "r/Android", 3),
            Page("https://www.reddit.com/", "Reddit", 2),
        )
        assertEquals("https://www.reddit.com/", Find.best(list, "red", 3).first().url)
        assertEquals(1, Find.best(list, "weissman pasta", 3).size)   // words in any order
        assertEquals(0, Find.best(list, "weissman pizza", 3).size)
        assertEquals(4, Find.all(list, " ").size)
    }
}
