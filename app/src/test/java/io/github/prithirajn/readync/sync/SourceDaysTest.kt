package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.ReadDay
import org.junit.Assert.assertEquals
import org.junit.Test

/** Reading days from Readest, KOReader and Audiobookshelf, never counted twice. */
class SourceDaysTest {
    private fun day(pages: Int, mins: Int, source: String, est: Boolean = false) = ReadDay(pages = pages, minutes = mins, source = source, est = est)

    @Test fun aSourcesDaysAreWorkedOutAgainNotAdded() {
        val before = mapOf("doc" to mapOf("2026-12-16" to day(10, 15, "readest")))
        // The same session sent again, longer now: replaces, doesn't add.
        val after = SourceDays.merge(before, "readest", mapOf("doc" to mapOf("2026-12-16" to day(14, 22, "readest"))))
        assertEquals(14, after["doc"]!!["2026-12-16"]!!.pages)
        assertEquals(22, after["doc"]!!["2026-12-16"]!!.minutes)
    }

    @Test fun aDayAnotherSourceMeasuredStays() {
        val before = mapOf("doc" to mapOf("2026-12-16" to day(30, 40, "crosspoint"), "2026-12-15" to day(5, 6, ReadPace.SOURCE, est = true)))
        val after = SourceDays.merge(before, "audiobookshelf", mapOf("doc" to mapOf("2026-12-16" to day(20, 60, "x"), "2026-12-15" to day(8, 30, "x"))))
        // The reader's day stays; the estimate gives way to the measured listening.
        assertEquals("crosspoint", after["doc"]!!["2026-12-16"]!!.source)
        assertEquals(30, after["doc"]!!["2026-12-16"]!!.pages)
        assertEquals("audiobookshelf", after["doc"]!!["2026-12-15"]!!.source)
        assertEquals(30, after["doc"]!!["2026-12-15"]!!.minutes)
    }

    @Test fun pagesOnTheBooksScale() {
        assertEquals(50, SourceDays.printPages(100, 1000, 500))
        assertEquals(1, SourceDays.printPages(1, 1000, 300))
        assertEquals(0, SourceDays.printPages(0, 1000, 300))
    }
}
