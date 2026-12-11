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
}
