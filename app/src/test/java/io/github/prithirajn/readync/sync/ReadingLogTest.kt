package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReadingLogTest {
    private fun at(y: Int, m: Int, d: Int, h: Int) = java.time.LocalDateTime.of(y, m, d, h, 0).toEpochSecond(java.time.ZoneOffset.ofHoursMinutes(5, 30))
    private fun book(doc: String, rating: Double? = null, started: Long? = null, finished: Long? = null) =
        Book(document = doc, title = doc.uppercase(), author = null, percentage = 0.57, status = ReadStatus.READING, timestamp = 0, pageCount = 220, rating = rating, startedAt = started, finishedAt = finished)

    @Test fun bookTimeFromSessions() {
        // Two evenings: 37% to 47% in 50 min, 47% to 57% in 54 min (22 pages each).
        val s = listOf(
            ReadingSession("doc", at(2026, 12, 7, 21), 3000, 330, 3700, 4700),
            ReadingSession("doc", at(2026, 12, 8, 21), 3240, 330, 4700, 5700),
            ReadingSession("other", at(2026, 12, 8, 20), 999, 330, 0, 100),
        )
        val t = ReadingLog.bookTime(s, setOf("doc"), 220, 0.57, false, null, LocalDate.of(2026, 12, 9))!!
        assertEquals(6240L, t.seconds)
        assertEquals(2, t.sessions)
        assertEquals(3240, t.longestSecs)
        assertEquals(2, t.daysRead)
        assertEquals(6240.0 / 44, t.secsPerPage!!, 0.01)
        // 43% of 220 pages left at ~142 s a page ≈ 13,400 s; 3,120 s a day → 5 days.
        assertEquals(LocalDate.of(2026, 12, 14), t.doneAround)
        // The time sits in the 35–55% bands.
        assertTrue(t.bands[7] > 0 && t.bands[10] > 0 && t.bands[11] > 0)
        assertEquals(0L, t.bands[0])
        assertTrue(kotlin.math.abs(t.bands.sum() - 6240L) <= 5)
    }

    @Test fun bookTimeFromDaysWithoutSessions() {
        val days = mapOf("2026-12-01" to ReadDay(pages = 30, minutes = 40, source = "koreader"), "2026-12-02" to ReadDay(pages = 20, minutes = 20, source = "koreader"))
        val t = ReadingLog.bookTime(emptyList(), setOf("doc"), 300, 0.2, false, days, LocalDate.of(2026, 12, 3))!!
        assertEquals(3600L, t.seconds)
        assertEquals(0, t.sessions)
        assertEquals(72.0, t.secsPerPage!!, 0.01)
        assertNull(ReadingLog.bookTime(emptyList(), setOf("doc"), 300, 0.2, false, null))
    }

    @Test fun timelineMergesDaysSessionsAndMarks() {
        val b = book("doc", started = at(2026, 12, 7, 20), finished = null)
        val days = mapOf("doc" to mapOf("2026-12-08" to ReadDay(pages = 22, minutes = 10, source = "crosspoint")))
        val s = listOf(ReadingSession("doc", at(2026, 12, 8, 21), 3240, 330, 4700, 5700))
        val tl = ReadingLog.timeline(listOf(b), days, s, java.time.ZoneOffset.ofHoursMinutes(5, 30))
        assertEquals(listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 7)), tl.map { it.date })
        val e = tl[0].entries.single()
        assertEquals(22, e.pages); assertEquals(54, e.minutes); assertEquals(47, e.fromPct); assertEquals(57, e.toPct)
        assertTrue(tl[1].entries.single().started)
        val m = ReadingLog.month(java.time.YearMonth.of(2026, 12), tl)
        assertEquals(1, m.books); assertEquals(22, m.pages)
        assertEquals(listOf("doc"), m.days[LocalDate.of(2026, 12, 8)])
    }

    @Test fun todayBlocksAndRatings() {
        val s = listOf(ReadingSession("alias", at(2026, 12, 9, 8), 600, 330), ReadingSession("doc", at(2026, 12, 8, 8), 600, 330))
        val b = book("doc").copy(aliases = listOf("alias"))
        val blocks = ReadingLog.day(s, listOf(b), LocalDate.of(2026, 12, 9))
        assertEquals(listOf(ReadingLog.Block("doc", 8 * 3600, 600)), blocks)
        assertNull(ReadingLog.ratings(listOf(book("a", 4.0))))
        val r = ReadingLog.ratings(listOf(book("a", 4.0), book("b", 4.0), book("c", 3.5), book("d", 5.0)))
        assertNotNull(r); assertEquals(4.0, r!!.most!!, 0.0); assertEquals(2, r.counts[7]); assertEquals(4.125, r.average, 0.001)
    }

    @Test fun wordsCounted() {
        assertEquals(4, ReadingLog.countWords("It was the night—".codePoints().toArray()))
        assertEquals(0, ReadingLog.countWords(IntArray(0)))
    }
}
