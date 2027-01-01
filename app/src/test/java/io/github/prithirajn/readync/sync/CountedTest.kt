package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.CardStats
import io.github.prithirajn.readync.ui.Wrapped
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CountedTest {
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()
    private fun at(d: LocalDate) = d.atTime(12, 0).atZone(zone).toEpochSecond()
    private fun done(id: String, pages: Int, out: Boolean = false) =
        Book(id, "Book $id", "Ann $id", 1.0, ReadStatus.FINISHED, at(today), pageCount = pages, finishedAt = at(today), rating = 4.0, uncounted = out)
    private fun days(vararg p: Pair<Int, Int>) = p.associate { (ago, n) -> today.minusDays(ago.toLong()).toString() to ReadDay(pages = n, source = "x") }
    private val y1 = today.minusDays(1).toString(); private val y2 = today.minusDays(2).toString()

    private fun lib(out: Boolean) = Snapshot(
        books = listOf(done("a", 100), done("b", 300, out)).associateBy { it.document },
        readingDays = mapOf("a" to days(1 to 10), "b" to days(1 to 40, 2 to 30)),
        pagesByDay = mapOf(y1 to 50, y2 to 30),
    )

    @Test fun nothingLeftOutIsTheSameLibrary() { val s = lib(false); assertSame(s, s.counted()) }

    @Test fun itsPagesAndItselfAreGoneFromEveryCount() {
        val s = lib(true); val n = s.counted()
        assertEquals(setOf("a"), n.books.keys)
        assertEquals(10, Shelves.allDays(n)[y1]); assertEquals(0, Shelves.allDays(n)[y2] ?: 0)
        // All of it is still there.
        assertEquals(50, Shelves.allDays(s)[y1]); assertEquals(30, Shelves.allDays(s)[y2])
        assertEquals(1, Insights.year(n, today).count); assertEquals(100, Insights.year(n, today).pages)
        assertEquals(1, ShelfData.years(s).first { it.year == today.year }.books)
        assertEquals("⭐ Finished: 1", ShelfData.stats(s).finished)
        val w = Wrapped.data(s, Wrapped.Period.THIS_YEAR, today)
        assertEquals(listOf("a"), w.finished.map { it.document })
        assertSame(n, s.counted())
    }

    @Test fun daysInARowStillCount() {
        val s = lib(true)
        assertEquals(2, Shelves.streak(s, null))
        assertEquals(ShelfData.stats(lib(false)).streak, ShelfData.stats(s).streak)
        assertEquals(2, CardStats.longest(Shelves.allDays(s), today.minusDays(5) to today))
    }

    @Test fun pagesCountedHereComeOffToo() {
        val now = System.currentTimeMillis()
        val start = Book("a", "A", null, 0.2, ReadStatus.READING, now / 1000, pageCount = 100, startedAt = 1)
        val b = start.copy(document = "b", title = "B")
        var s = Shelves.recordPages(Snapshot(books = mapOf("a" to start, "b" to b)), now)
        s = Shelves.recordPages(s.copy(books = mapOf("a" to start.copy(percentage = 0.3), "b" to b.copy(percentage = 0.6))), now)
        val day = Shelves.day(now)
        assertEquals(50, s.pagesByDay[day])
        // Left out after today's reading: today's pages come off at once, and only its own.
        val out = Counted.set(s, "b", true, now)
        assertEquals(50, out.pagesByDay[day]); assertEquals(10, out.counted().pagesByDay[day]); assertEquals(10, Shelves.todayPages(out.counted(), now))
        // And back.
        val back = Counted.set(out, "b", false, now)
        assertSame(back, back.counted()); assertEquals(50, back.pagesByDay[day])
        assertFalse(back.books.getValue("b").uncounted)
    }

    @Test fun keptWithTheBook() {
        assertTrue(Book.fromJson(JSONObject(done("a", 1, true).toJson().toString())).uncounted)
        assertFalse(Book.fromJson(JSONObject(done("a", 1).toJson().toString())).uncounted)
    }
}
