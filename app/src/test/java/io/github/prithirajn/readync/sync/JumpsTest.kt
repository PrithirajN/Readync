package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JumpsTest {
    private val tender = Book("d", "Tender Is the Flesh", "Agustina Bazterrica", 0.37, ReadStatus.READING, 1_000L, pageCount = 220)

    @Test fun aBigMoveWithNoReadingIsHeld() {
        val j = Jumps.decide(tender, null, 0.57, 5_000L, ReadStatus.READING)
        assertTrue(j is Jumps.Hold)
        assertEquals("0.57;5000;0.37;1000", (j as Jumps.Hold).saved)
    }

    // 9 Dec: 37% → 57% in one evening with the reader offline; 44 pages in 50 min of measured reading.
    @Test fun aLongSittingIsReadingNotAJump() {
        assertNull(Jumps.decide(tender, null, 0.57, 5_000L, ReadStatus.READING, readSecs = 50 * 60))
        // A few minutes can't cover 44 pages: still held.
        assertTrue(Jumps.decide(tender, null, 0.57, 5_000L, ReadStatus.READING, readSecs = 5 * 60) is Jumps.Hold)
    }

    @Test fun aHeldJumpIsLetGoOnceTheReadingShows() {
        val saved = "0.57;5000;0.37;1000"
        // Same place, checked again with the session log: released.
        assertTrue(Jumps.decide(tender, saved, 0.57, 5_000L, ReadStatus.READING, readSecs = 40 * 60) is Jumps.Release)
        // Without it, nothing changes until you read on.
        assertNull(Jumps.decide(tender, saved, 0.57, 5_000L, ReadStatus.READING, readSecs = null))
        // An older held value (three fields) still works.
        assertTrue(Jumps.decide(tender, "0.57;5000;0.37", 0.58, 6_000L, ReadStatus.READING) is Jumps.Release)
        assertEquals(1000L..5000L, Jumps.window(tender, saved, 5000L))
    }
}
