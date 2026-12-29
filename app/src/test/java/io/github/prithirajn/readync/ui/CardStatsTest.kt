package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CardStatsTest {
    private fun book(doc: String, title: String, rating: Double? = null, pages: Int? = null) =
        Book(doc, title, "A. Writer", 1.0, ReadStatus.FINISHED, 0, rating = rating, pageCount = pages)

    @Test fun tiersFollowStars() {
        val t = CardStats.tiers(listOf(book("a", "A", 5.0), book("b", "B", 4.5), book("c", "C", 3.0), book("d", "D", 1.5), book("e", "E")))
        assertEquals(listOf("S", "A", "B", "D"), t.map { it.first })
        assertEquals(listOf("b"), t.first { it.first == "A" }.second.map { it.document })
    }

    @Test fun aToZSkipsArticlesAndKeepsFirst() {
        val az = CardStats.aToZ(listOf(book("1", "The Devils"), book("2", "A Memory Called Empire"), book("3", "Dune"), book("4", "42 Things")))
        assertEquals("1", az['D']!!.document)
        assertEquals("2", az['M']!!.document)
        assertEquals(setOf('D', 'M', 'T'), az.keys)
    }

    @Test fun bingoLitsTropesOfFinishedBooks() {
        val s = Snapshot(facts = mapOf(
            "a" to BookFacts(tropes = listOf("Found family", "Heist")),
            "b" to BookFacts(tropes = listOf("Found family", "Chosen one")),
        ))
        val bg = CardStats.bingo(s, listOf(book("a", "A")))
        assertEquals(16, bg.squares.size)
        assertEquals("Found family", bg.squares[0])
        val lit = bg.hit.map { bg.squares[it] }.toSet()
        assertEquals(setOf("Found family", "Heist"), lit)
        assertEquals(0, bg.lines)
    }

    @Test fun towerComparesHeights() {
        assertEquals(1.0, CardStats.towerCm(100), 1e-9)
        assertEquals("a doorway", CardStats.asTallAs(260.0))
        assertEquals("a teacup", CardStats.asTallAs(2.0))
    }

    @Test fun timeGoesWhereYouWere() {
        // Two sittings: 30 min near the start, 10 min at the end; the long gap between isn't counted.
        val pts = listOf(
            PositionPoint(0, 0.0, null), PositionPoint(900, 0.02, null), PositionPoint(1800, 0.04, null),
            PositionPoint(100_000, 0.95, null), PositionPoint(100_600, 0.99, null),
        )
        val bins = CardStats.timeAlong(pts, 10)
        assertEquals(1800L, bins[0])
        assertEquals(600L, bins[9])
        assertEquals(2400L, bins.sum())
        assertEquals(2, CardStats.sittings(pts))
    }

    @Test fun heartbeatPaceIsPagesAnHour() {
        // 300 pages; 10% (30 pages) in 30 minutes = 60 pages an hour.
        val pts = listOf(PositionPoint(0, 0.0, null), PositionPoint(900, 0.05, null), PositionPoint(1800, 0.10, null))
        val hb = CardStats.heartbeat(pts, 300)
        assertTrue(hb.isNotEmpty())
        hb.forEach { assertEquals(60.0, it.second, 0.5) }
    }

    @Test fun minutesLeftAtYourPace() {
        val b = Book("x", "X", null, 0.5, ReadStatus.READING, 0, pageCount = 300)
        assertEquals(150, CardStats.minutesLeft(b, 60.0))
        assertNull(CardStats.minutesLeft(b, null))
    }

    @Test fun rangesCoverTheStretch() {
        val today = LocalDate.of(2026, 12, 10)
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30), CardStats.range(Wrapped.Period.LAST_MONTH, today))
        assertEquals(LocalDate.of(2026, 1, 1) to today, CardStats.range(Wrapped.Period.THIS_YEAR, today))
    }

    @Test fun libbyBooksAreKnown() {
        assertTrue(CardStats.isLibby(Book("libby:123", "T", null, 0.0, null, 0)))
        assertTrue(CardStats.isLibby(Book("cp1", "T", null, 0.0, null, 0, aliases = listOf("libby:9"))))
    }
}
