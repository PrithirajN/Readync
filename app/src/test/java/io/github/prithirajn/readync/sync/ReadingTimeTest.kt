package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTimeTest {
    // 8 Dec 2026 23:30 IST = 18:00 UTC
    private val start = java.time.LocalDateTime.of(2026, 12, 8, 18, 0).toEpochSecond(java.time.ZoneOffset.UTC)

    @Test fun splitAcrossMidnightAndHours() {
        // 23:30 to 00:45 IST: 30 min on the 8th (hour 23), 45 min on the 9th (hour 0).
        val days = ReadingTime.days(listOf(ReadingSession("doc", start, 75 * 60, 330)), setOf("doc"))
        assertEquals(1800, days["2026-12-08"]!!.seconds)
        assertEquals(mapOf(23 to 1800), days["2026-12-08"]!!.hours)
        assertEquals(2700, days["2026-12-09"]!!.seconds)
        assertEquals(mapOf(0 to 2700), days["2026-12-09"]!!.hours)
    }

    @Test fun totalsPerDayAndOtherBooksLeftOut() {
        val s = listOf(
            ReadingSession("doc", start - 6 * 3600, 600, 330),
            ReadingSession("alias", start - 3 * 3600, 900, 330),
            ReadingSession("other", start, 900, 330),
        )
        val days = ReadingTime.days(s, setOf("doc", "alias"))
        assertEquals(1, days.size)
        val d = days["2026-12-08"]!!
        assertEquals(1500, d.seconds)
        assertEquals(d.seconds, d.hours.values.sum())
    }

    @Test fun onlyChangedDaysAgain() {
        val days = ReadingTime.days(listOf(ReadingSession("doc", start, 75 * 60, 330)), setOf("doc"))
        assertEquals(2, ReadingTime.changed(days, null).size)
        val sent = ReadingTime.encode(days)
        assertTrue(ReadingTime.changed(days, sent).isEmpty())
        val more = ReadingTime.days(listOf(ReadingSession("doc", start, 75 * 60, 330), ReadingSession("doc", start + 3 * 3600, 600, 330)), setOf("doc"))
        assertEquals(listOf("2026-12-09"), ReadingTime.changed(more, sent).map { it.date })
    }

    @Test fun howMuchOfTheBookEachDay() {
        // Two sittings on the 8th: 31.6% → 33.0% and 33.0% → 34.0% of a 1,000-page book; a jump back isn't counted.
        val s = listOf(
            ReadingSession("doc", start - 6 * 3600, 1200, 330, 3160, 3300),
            ReadingSession("doc", start - 3 * 3600, 900, 330, 3300, 3400),
            ReadingSession("doc", start - 2 * 3600, 300, 330, 3400, 1000),
        )
        val d = ReadingTime.days(s, setOf("doc"))["2026-12-08"]!!
        assertEquals(240, d.bp)
        assertEquals(0.024, d.fraction!!, 1e-9)
        assertEquals(24, d.pages(1000))
        assertEquals(null, d.pages(null))
        // Across midnight: shared out by time (30 of 75 min on the 8th).
        val m = ReadingTime.days(listOf(ReadingSession("doc", start, 75 * 60, 330, 5000, 5500)), setOf("doc"))
        assertEquals(200, m["2026-12-08"]!!.bp)
        assertEquals(300, m["2026-12-09"]!!.bp)
    }

    @Test fun daysSentBeforePagesGoAgainOnce() {
        val days = ReadingTime.days(listOf(ReadingSession("doc", start - 6 * 3600, 1200, 330, 3160, 3300)), setOf("doc"))
        // What 4.73–4.87 stored: seconds only.
        assertEquals(1, ReadingTime.changed(days, """{"2026-12-08":1200}""").size)
        assertTrue(ReadingTime.changed(days, ReadingTime.encode(days)).isEmpty())
    }

    @Test fun pagesFromTheServersActivity() {
        // The export gives measured sessions from 0 to 0 (12 Dec): the day's move comes from the activity.
        val days = ReadingTime.days(listOf(ReadingSession("doc", start, 18 * 60, 330)), setOf("doc"))
        assertEquals(0, days.values.first().bp)
        val day = days.keys.first()
        val moved = ReadingTime.withMoves(days, mapOf(day to ReadingTime.Move(17, 0.92, 1.0)))[day]!!
        assertEquals(800, moved.bp)
        assertEquals(17, moved.pages(211))
        // Time only that day on the server: its print pages, when it has some.
        val pagesOnly = ReadingTime.withMoves(days, mapOf(day to ReadingTime.Move(12, 0.0, 0.0)))[day]!!
        assertEquals(null, pagesOnly.fraction)
        assertEquals(12, pagesOnly.pages(null))
        // Sent before pages were known: goes again once.
        val sentBefore = ReadingTime.encode(days)
        assertEquals(1, ReadingTime.changed(mapOf(day to moved), sentBefore).size)
        assertTrue(ReadingTime.changed(mapOf(day to moved), ReadingTime.encode(mapOf(day to moved))).isEmpty())
    }
}
