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

    @Test fun aNewBooksFirstDayHasTime() {
        val b = book("new", 192, 0.07, 0).copy(startedAt = at("2026-12-30", 12))
        val s = Snapshot(books = mapOf("new" to b), positions = mapOf("new" to listOf(PositionPoint(at("2026-12-30", 21), 0.07, null))))
        val d = ReadPace.fill(s, utc).getValue("new").getValue("2026-12-30")
        assertEquals(13, d.pages); assertEquals(ReadPace.minutes(13, 85.0), d.minutes); assertTrue(d.est)
        // Started on another day: how much was read that day isn't known, but the book still has a time.
        val late = s.copy(books = mapOf("new" to b.copy(startedAt = at("2026-12-20", 12))))
        assertTrue(ReadPace.fill(late, utc)["new"].isNullOrEmpty()); assertEquals(18, ReadPace.untimed(late, late.books.getValue("new")))
    }

    @Test fun whatNoDayHoldsIsWorkedOutFromPages() {
        val done = book("done", 300, 1.0).copy(status = ReadStatus.FINISHED)
        assertEquals(425, ReadPace.untimed(Snapshot(books = mapOf("done" to done)), done))
        // Days that are only worked out are added to; a book with measured time is left alone.
        fun with(d: ReadDay) = Snapshot(books = mapOf("done" to done), readingDays = mapOf("done" to mapOf("2026-12-01" to d)))
        assertEquals(Math.round(200 * 85 / 60.0).toInt(), ReadPace.untimed(with(ReadDay(pages = 100, minutes = 142, source = "estimate", est = true)), done))
        assertEquals(0, ReadPace.untimed(with(ReadDay(pages = 100, minutes = 90, source = "crosspoint")), done))
        assertEquals(0, ReadPace.untimed(Snapshot(), done.copy(status = ReadStatus.TO_READ)))
        assertEquals(425 * 60L, ReadingLog.withUntimed(null, 425)!!.seconds); assertTrue(ReadingLog.withUntimed(null, 425)!!.estimated)
        assertEquals(null, ReadingLog.withUntimed(null, 0))
        assertEquals(ReadPace.Kind.AUDIO, ReadPace.kind(done.copy(format = "audiobook")))
    }

    /** A page typed by hand on a later day is that day's reading (1 Jan: 14 pages, then 34, only the first day showed). */
    private fun moved(s: Snapshot, doc: String, page: Int, ts: Long): Snapshot {
        val b = s.books.getValue(doc)
        val n = s.copy(books = s.books + (doc to b.copy(currentPage = page, percentage = page.toDouble() / b.pageCount!!, timestamp = ts, manualAt = ts)))
        return ReadPace.noted(s, n, utc).let { it.copy(readingDays = ReadPace.fill(it, utc)) }
    }

    @Test fun aPageSetByHandIsThatDaysReading() {
        val start = Snapshot(books = mapOf("p" to book("p", 192, 0.0, at("2026-12-30", 9)).copy(startedAt = at("2026-12-30", 9))))
        var s = moved(start, "p", 14, at("2026-12-30", 21))
        assertEquals(14, s.readingDays.getValue("p").getValue("2026-12-30").pages)
        s = moved(s, "p", 34, at("2027-01-01", 1))
        val d = s.readingDays.getValue("p")
        assertEquals(14, d.getValue("2026-12-30").pages); assertEquals(20, d.getValue("2027-01-01").pages)
        assertEquals(0, ReadPace.untimed(s, s.books.getValue("p")))
        // Again the same day, then a slip put right.
        s = moved(s, "p", 40, at("2027-01-01", 8)); assertEquals(26, s.readingDays.getValue("p").getValue("2027-01-01").pages)
        s = moved(s, "p", 84, at("2027-01-01", 9)); s = moved(s, "p", 48, at("2027-01-01", 10))
        assertEquals(34, s.readingDays.getValue("p").getValue("2027-01-01").pages)
        s = moved(s, "p", 60, at("2027-01-03", 10)); assertEquals(12, s.readingDays.getValue("p").getValue("2027-01-03").pages)
        assertEquals(s.readingDays, ReadPace.fill(s, utc))
    }

    @Test fun aDayLostBeforeComesBack() {
        // As kept by 5.30.19: one day, no history of places, the book already further on.
        val b = book("p", 192, 34 / 192.0, at("2027-01-01", 1)).copy(startedAt = at("2026-12-30", 9), currentPage = 34)
        var s = Snapshot(books = mapOf("p" to b), readingDays = mapOf("p" to mapOf("2026-12-30" to ReadDay(pages = 14, minutes = 25, reached = 14 / 192.0, source = "estimate", est = true))))
        s = s.copy(readingDays = ReadPace.fill(s, utc))
        assertEquals(20, s.readingDays.getValue("p").getValue("2027-01-01").pages)
        assertEquals(14, s.readingDays.getValue("p").getValue("2026-12-30").pages)
        s = moved(s, "p", 40, at("2027-01-01", 8))
        assertEquals(26, s.readingDays.getValue("p").getValue("2027-01-01").pages)
        // Weeks apart and most of a day's worth: too much to say it was one day.
        val far = b.copy(pageCount = 900, percentage = 0.45, timestamp = at("2027-01-30", 1))
        val t = Snapshot(books = mapOf("p" to far), readingDays = mapOf("p" to mapOf("2026-12-30" to ReadDay(pages = 63, reached = 0.07, source = "estimate", est = true))))
        assertEquals(1, ReadPace.fill(t, utc).getValue("p").size)
    }

    @Test fun pagesOutsideTheTimerAreAdded() {
        val b = book("p", 200, 0.1, at("2027-01-01", 9)).copy(startedAt = at("2026-12-01", 9))
        var s = Snapshot(books = mapOf("p" to b), positions = mapOf("p" to listOf(PositionPoint(at("2026-12-31", 9), 0.05, null), PositionPoint(at("2027-01-01", 9), 0.1, null))),
            readingDays = mapOf("p" to mapOf("2027-01-01" to ReadDay(pages = 10, minutes = 30, reached = 0.1, source = "timer"))))
        assertEquals(s.readingDays, ReadPace.fill(s, utc))
        s = moved(s, "p", 40, at("2027-01-01", 20))
        val d = s.readingDays.getValue("p").getValue("2027-01-01")
        assertEquals(30, d.pages); assertTrue(d.minutes!! > 50); assertEquals(s.readingDays, ReadPace.fill(s, utc))
    }

    @Test fun aBooksOwnPaceCountsForIt() {
        val slow = book("slow", 300)
        val s = Snapshot(books = mapOf("slow" to slow), readingDays = mapOf("slow" to (1..8).associate { "2026-11-%02d".format(it) to ReadDay(pages = 10, minutes = 30, source = "crosspoint") }))
        assertTrue(ReadPace.paceOf(s, slow) > ReadPace.paces(s).getValue(ReadPace.Kind.PROSE))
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
