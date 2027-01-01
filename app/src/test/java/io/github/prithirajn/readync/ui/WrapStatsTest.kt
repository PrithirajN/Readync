package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WrapStatsTest {
    private val today = LocalDate.of(2026, 12, 31)
    private fun at(d: LocalDate) = d.atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
    private fun book(id: String, end: LocalDate, rating: Double? = null, pages: Int? = 300, by: String = "A. Writer") =
        Book(id, "Book $id", by, 1.0, ReadStatus.FINISHED, at(end), rating = rating, pageCount = pages, startedAt = at(end.minusDays(4)), finishedAt = at(end))
    private fun shelf(vararg b: Book, days: Map<String, Int> = emptyMap(), facts: Map<String, BookFacts> = emptyMap()) = Snapshot(books = b.associateBy { it.document }, pagesByDay = days, facts = facts)

    @Test fun everyStretchCoversItsDays() {
        val s = shelf(book("a", LocalDate.of(2023, 3, 2)))
        assertEquals(LocalDate.of(2026, 12, 28) to today, CardStats.range(ShareCards.Span.WEEK, s, today)) // a Thursday; weeks from Monday
        assertEquals(LocalDate.of(2026, 10, 1) to today, CardStats.range(ShareCards.Span.MONTHS3, s, today))
        assertEquals(LocalDate.of(2023, 3, 2) to today, CardStats.range(ShareCards.Span.ALL, s, today))
        assertEquals(CardStats.range(Wrapped.Period.THIS_YEAR, today), CardStats.range(ShareCards.Span.THIS_YEAR, s, today))
    }

    @Test fun stepsCoverTheStretchOnce() {
        for ((from, to) in listOf(LocalDate.of(2026, 12, 28) to today, LocalDate.of(2026, 12, 1) to today, LocalDate.of(2026, 10, 1) to today, LocalDate.of(2026, 1, 1) to today, LocalDate.of(2019, 5, 9) to today)) {
            val steps = WrapStats.steps(from to to)
            assertEquals(from, steps.first().from); assertEquals(to, steps.last().to)
            steps.zipWithNext().forEach { (a, b) -> assertEquals(a.to.plusDays(1), b.from) }
        }
        assertEquals(12, WrapStats.steps(LocalDate.of(2026, 1, 1) to today).size)
    }

    @Test fun barsAddUpToYourPages() {
        val s = shelf(book("a", LocalDate.of(2026, 5, 5)), days = mapOf("2026-02-01" to 40, "2026-02-20" to 10, "2026-07-04" to 25, "2025-07-04" to 99))
        val bars = WrapStats.bars(ShareCards.Stretch(s, ShareCards.Span.THIS_YEAR, today))
        assertEquals(50, bars[1].second); assertEquals(25, bars[6].second)
        assertEquals(300, bars[4].second) // a book with no days counted stands in the month it was finished
    }

    @Test fun bestIsByStarsThenNewest() {
        val st = ShareCards.Stretch(shelf(book("old", LocalDate.of(2026, 1, 5), 5.0), book("new", LocalDate.of(2026, 9, 5), 5.0), book("low", LocalDate.of(2026, 10, 5), 3.0)), ShareCards.Span.THIS_YEAR, today)
        assertEquals(listOf("new", "old", "low"), WrapStats.best(st).map { it.document })
    }

    @Test fun personaFollowsTheNumbers() {
        val d = LocalDate.of(2026, 6, 1)
        assertNull(WrapStats.persona(ShareCards.Stretch(shelf(book("a", d)), ShareCards.Span.THIS_YEAR, today)))
        val p = WrapStats.persona(ShareCards.Stretch(shelf(book("a", d, 5.0, 150, "One"), book("b", d, 5.0, 160, "Two"), book("c", d, 4.5, 170, "Three")), ShareCards.Span.THIS_YEAR, today))
        assertNotNull(p); assertEquals("SEQG", p!!.code)
    }

    @Test fun genresPutTheRestUnderOther() {
        val d = LocalDate.of(2026, 6, 1); val f = mapOf("a" to BookFacts(genres = listOf("Fantasy")), "b" to BookFacts(genres = listOf("Fantasy")), "c" to BookFacts(genres = listOf("Horror")))
        val g = WrapStats.genres(ShareCards.Stretch(shelf(book("a", d), book("b", d), book("c", d), book("x", d), facts = f), ShareCards.Span.THIS_YEAR, today), 1, other = true)
        assertEquals(listOf("Fantasy" to 2, "Other" to 2), g.map { it.first to it.second.size })
    }

    @Test fun symbolsAreNeverTheSame() {
        val used = HashSet<String>()
        val s = listOf("Dune", "The Dubliners", "Duma Key", "Du", "Du", "1984", "").map { WrapStats.symbol(it, used) }
        assertEquals("Du", s[0]); assertEquals(s.size, s.toSet().size); assertTrue(s.all { it.length in 1..2 })
    }

    @Test fun coloursHaveNames() {
        assertEquals("Paper white", WrapStats.colorName(40f, 0.03f, 0.98f)); assertEquals("Midnight ink", WrapStats.colorName(220f, 0.9f, 0.1f)); assertTrue(WrapStats.colorName(170f, 0.6f, 0.6f).contains("eal"))
    }

    @Test fun aWeekIsSetAgainstTheWeekBefore() {
        val s = shelf(book("a", today), book("b", LocalDate.of(2026, 12, 25)), days = mapOf("2026-12-30" to 30, "2026-12-26" to 12))
        val d = ShareCards.Stretch(s, ShareCards.Span.WEEK, today).d
        // Books with no days counted bring their own 300 pages.
        assertEquals(330, d.pages); assertEquals(1, d.prev!!.books); assertEquals(312, d.prev!!.pages)
    }
}
