package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Time worked out where nothing measured it, and worked out again as the pace is learnt. */
class ReadPaceTest {
    private val utc = ZoneOffset.UTC
    private fun at(date: String, hour: Int) = LocalDate.parse(date).atTime(hour, 0).toEpochSecond(utc)
    private fun book(doc: String, pages: Int?, pct: Double = 0.3, ts: Long = 0) =
        Book(document = doc, title = "T", author = "A", percentage = pct, status = ReadStatus.READING, timestamp = ts, pageCount = pages)

    @Test fun movesBecomeDaysWithTime() {
        val b = book("mihon1", 200, 0.3, at("2026-12-12", 22))
        val s = Snapshot(books = mapOf(b.document to b), positions = mapOf(b.document to listOf(
            PositionPoint(at("2026-12-10", 21), 0.0, null),
            PositionPoint(at("2026-12-10", 22), 0.1, null),
            PositionPoint(at("2026-12-11", 21), 0.2, null),
        )))
        val d = ReadPace.fill(s, utc).getValue(b.document)
        assertEquals(20, d.getValue("2026-12-10").pages)
        assertEquals(Math.round(20 * 85 / 60.0).toInt(), d.getValue("2026-12-10").minutes)
        assertTrue(d.getValue("2026-12-11").est)
        assertEquals(20, d.getValue("2026-12-12").pages) // the book's current place
    }

    @Test fun measuredDaysTeachThePaceAndStay() {
        val cp = book("cp", 300)
        val other = book("ko", 300)
        val measured = (1..10).associate { "2026-11-%02d".format(it) to ReadDay(pages = 30, minutes = 60, source = "crosspoint") }
        val s = Snapshot(books = mapOf("cp" to cp, "ko" to other), readingDays = mapOf(
            "cp" to measured,
            "ko" to mapOf("2026-12-01" to ReadDay(pages = 30, source = "hardcover")),
        ))
        val pace = ReadPace.paces(s).getValue(ReadPace.Kind.PROSE)
        assertTrue(pace > 100 && pace < 120) // 120 s a page measured, drawn a little toward 85
        val out = ReadPace.fill(s, utc)
        assertEquals(measured, out.getValue("cp"))
        val ko = out.getValue("ko").getValue("2026-12-01")
        assertTrue(ko.est); assertEquals(ReadPace.minutes(30, pace), ko.minutes)
        // Worked out again at a new pace; the measured day is never touched.
        val again = ReadPace.fill(s.copy(readingDays = out + ("cp" to measured + ("2026-11-20" to ReadDay(pages = 10, minutes = 50, source = "crosspoint")))), utc)
        assertTrue(again.getValue("ko").getValue("2026-12-01").minutes!! > ko.minutes!!)
    }

    @Test fun aJumpIsNotReading() {
        val b = book("x", 300, 0.0)
        val s = Snapshot(books = mapOf("x" to b), positions = mapOf("x" to listOf(
            PositionPoint(at("2026-12-10", 10), 0.0, null), PositionPoint(at("2026-12-10", 11), 0.9, null))))
        assertTrue(ReadPace.fill(s, utc)["x"].isNullOrEmpty())
    }

    @Test fun daysToSeekquel() {
        val days = ReadingTime.fromDays(mapOf("2026-12-10" to ReadDay(pages = 20, minutes = 28, source = "estimate", est = true), "2001-01-01" to ReadDay(pages = 5, minutes = 5, source = "x")),
            LocalDate.parse("2026-12-14"))
        assertEquals(1, days.size); val d = days.getValue("2026-12-10"); assertEquals(28 * 60, d.seconds); assertEquals(20, d.pages(null))
    }
}
