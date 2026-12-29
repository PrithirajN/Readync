package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RedditReleaseListTest {
    private fun day(b: UpcomingSff.Book) = Instant.ofEpochSecond(b.day).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    @Test fun table() {
        val md = """
            Ebooks releasing this month:

            |Release Date|Title|Author|Series|Format|
            |:-|:-|:-|:-|:-|
            |Dec 1|[Defiance of the Fall 15: A LitRPG Adventure](https://www.amazon.com/dp/B0ABCDEFGH)|TheFirstDefier|Defiance of the Fall #15|Ebook|
            |December 3rd|**The Primal Hunter 13**|Zogarth|The Primal Hunter|Ebook|
            |Dec 5|He Who Fights with Monsters 14|Shirtaloon|HWFWM|Audiobook|
        """.trimIndent()
        val bs = UpcomingSff.parseRedditList(md, 2026, 12, "https://www.reddit.com/r/litrpg/x")
        assertEquals(2, bs.size)
        assertEquals("Defiance of the Fall 15", bs[0].title); assertEquals("TheFirstDefier", bs[0].author); assertEquals("2026-12-01", day(bs[0]))
        assertTrue(bs[0].cover!!.contains("B0ABCDEFGH")); assertEquals("15", bs[0].number)
        assertEquals("The Primal Hunter 13", bs[1].title); assertEquals("2026-12-03", day(bs[1]))
    }

    @Test fun headingsAndLines() {
        val md = """
            **December 2**

            * [Azarinth Healer 9](https://amzn.to/abc) by Rhaegar
            * Dungeon Crawler Carl 8 (Dungeon Crawler Carl #8) - Matt Dinniman

            ## December 10

            * Cradle: Waybound 2 by Will Wight

            ## Audiobooks

            * Beware of Chicken 6 by Casualfarmer
        """.trimIndent()
        val bs = UpcomingSff.parseRedditList(md, 2026, 12, null)
        assertEquals(listOf("Azarinth Healer 9", "Dungeon Crawler Carl 8", "Cradle: Waybound 2"), bs.map { it.title })
        assertEquals("Rhaegar", bs[0].author); assertEquals("Matt Dinniman", bs[1].author); assertEquals("Dungeon Crawler Carl", bs[1].series)
        assertEquals(listOf("2026-12-02", "2026-12-02", "2026-12-10"), bs.map { day(it) })
    }
}
