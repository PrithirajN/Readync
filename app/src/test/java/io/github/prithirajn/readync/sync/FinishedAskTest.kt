package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ProgressAsk
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 24 Dec: "Seekquel went back to 26%" on a book finished here and Read on Seekquel. */
class FinishedAskTest {
    private val doc = "psalm"
    private fun book(p: Double, s: ReadStatus) = Book(doc, "A Psalm for the Wild-Built", "Becky Chambers", p, s, 1_000L)

    @Test fun jumpBackCardGoesOnceFinished() {
        Primary.startSync()
        val ask = ProgressAsk(0.26, ReadStatus.READING, 900L, "seekquel")
        val sq = Snapshot(primaries = mapOf(doc to "seekquel"))
        assertTrue(Primary.stale(sq, book(1.0, ReadStatus.FINISHED), ask))
        assertFalse(Primary.stale(sq, book(0.99, ReadStatus.READING), ask))
        val old = Snapshot(books = mapOf(doc to book(0.99, ReadStatus.READING)), progressAsks = mapOf(doc to ask), primaries = mapOf(doc to "seekquel"))
        val new = old.copy(books = mapOf(doc to book(1.0, ReadStatus.FINISHED)))
        val out = Primary.within("crosspoint") { Primary.gate(old, new) }
        assertFalse(out.progressAsks.containsKey(doc))
    }

    @Test fun finishedThereBehindHereStaysAtTheFurthest() {
        Primary.startSync()
        val old = Snapshot(books = mapOf(doc to book(0.99, ReadStatus.READING)), primaries = mapOf(doc to "seekquel"))
        val new = old.copy(books = mapOf(doc to book(0.26, ReadStatus.FINISHED).copy(timestamp = 2_000L)))
        val out = Primary.within("seekquel") { Primary.gate(old, new) }
        val b = out.books[doc]!!
        assertEquals(ReadStatus.FINISHED, b.status)
        assertEquals(0.99, b.percentage, 1e-9)
        assertFalse(out.progressAsks.containsKey(doc))
    }

    /** 25 Dec: Seekquel's 26% offered while the book was behind it; CrossPoint (main) then went past it. */
    @Test fun passedCardFromAnotherSourceGoes() {
        Primary.startSync()
        val ask = ProgressAsk(0.26, ReadStatus.READING, 900L, "seekquel")
        val old = Snapshot(books = mapOf(doc to book(0.20, ReadStatus.READING)), progressAsks = mapOf(doc to ask), primaries = mapOf(doc to "crosspoint"))
        val new = old.copy(books = mapOf(doc to book(0.99, ReadStatus.READING).copy(timestamp = 2_000L)))
        val out = Primary.within("crosspoint") { Primary.gate(old, new) }
        assertEquals(0.99, out.books[doc]!!.percentage, 1e-9)
        assertFalse(out.progressAsks.containsKey(doc))
        // Still ahead of the book: stays.
        assertFalse(Primary.stale(old, book(0.20, ReadStatus.READING), ask))
    }
}
