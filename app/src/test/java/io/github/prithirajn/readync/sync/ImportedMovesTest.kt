package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * A book read in another app (Readest, brought in from its library): where it was and where it is
 * now, kept as its moves, become a reading day with pages for Stats.
 */
class ImportedMovesTest {
    private val zone = ZoneOffset.UTC
    private val yesterday = LocalDate.of(2026, 12, 15).atStartOfDay(zone).toEpochSecond() + 20 * 3600
    private val today = LocalDate.of(2026, 12, 16).atStartOfDay(zone).toEpochSecond() + 21 * 3600

    private fun change(pct: Double, at: Long) = Change(document = "readest:abc", aliases = emptyList(), percentage = pct, timestamp = at, device = null, spine = null)

    @Test fun aMoveInReadestBecomesTodaysPages() {
        val book = Book("readest:abc", "Dune", "Frank Herbert", 0.40, ReadStatus.READING, today, origin = "readest", pageCount = 500)
        val s = HighlightPosition.record(Snapshot(books = mapOf(book.document to book)), listOf(change(0.30, yesterday), change(0.40, today)))
        val days = ReadPace.fill(s, zone)["readest:abc"]!!
        assertEquals(50, days["2026-12-16"]!!.pages)
        assertTrue((days["2026-12-16"]!!.minutes ?: 0) > 0)
    }

    @Test fun aBookFirstSeenIsOnlyAStartingPoint() {
        val book = Book("readest:abc", "Dune", "Frank Herbert", 0.40, ReadStatus.READING, today, origin = "readest", pageCount = 500)
        val s = HighlightPosition.record(Snapshot(books = mapOf(book.document to book)), listOf(change(0.40, today)))
        assertTrue(ReadPace.fill(s, zone)["readest:abc"].isNullOrEmpty())
    }
}
