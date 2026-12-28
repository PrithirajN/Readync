package io.github.prithirajn.readync

import io.github.prithirajn.readync.trackers.PlayBooksSeen
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayBooksScreenTest {
    private var y = 300
    /** A line in the book column (left 185): titles 47 high, other lines 37, as on the vivo. */
    private fun line(s: String, tall: Boolean = false): PlayBooksSeen.Bit { val h = if (tall) 47 else 37; val b = PlayBooksSeen.Bit(s, false, 185, y, y + h); y += h + 9; return b }
    private fun other(s: String, left: Int) = PlayBooksSeen.Bit(s, false, left, 238, 294)
    private fun mark() = PlayBooksSeen.Bit("Not downloaded", true, 932, y - 60, y + 50).also { y += 60 }

    // The Play Books Library tab as the screen reader gets it (vivo, 26 Dec 2026), trimmed.
    @Test fun libraryRows() {
        val rows = PlayBooksSeen.parse(listOf(
            other("Books", 136), other("Shelves", 294), other("Upcoming", 632), other("Hidden", 842),
            line("A.C. Crispin"), mark(),          // cut off at the top: only its author shows
            line("Project Hail Mary", true), line("Andy Weir"), line("9% complete"), mark(),
            line("Shadow World (StarBridge #3)", true), line("A.C. Crispin"), mark(),
            line("The Blade Itself", true), line("Joe Abercrombie"), line("Sample · ₹3,697.29 ₹2,772.97"), mark(),
            line("Revised Timetable - ISC 2017.pdf", true), mark(),
            line("The Krishna Key", true), line("Ashwin Sanghi"), line("78% complete"), mark(),
        ), library = true)
        assertEquals(listOf("Project Hail Mary", "Shadow World (StarBridge #3)", "The Blade Itself", "Revised Timetable - ISC 2017.pdf", "The Krishna Key"), rows.map { it.title })
        assertEquals(PlayBooksSeen.Row("Project Hail Mary", "Andy Weir", 9, false), rows[0])
        assertEquals(null, rows[1].percent)
        assertEquals(true, rows[2].sample)
        assertEquals(78, rows[4].percent)
    }

    // Home's continue-reading row: title, then percent.
    @Test fun homeRows() {
        val rows = PlayBooksSeen.parse(listOf(
            other("Earn 10 points per ₹5. Ends Dec 27.", 135), line("Project Hail Mary", true), line("9% complete"), mark(),
            line("Eternity Reborn 1", true), line("7% complete"), mark(),
        ), library = false)
        assertEquals(listOf("Project Hail Mary" to 9, "Eternity Reborn 1" to 7), rows.map { it.title to it.percent })
    }

    // Grid view (vivo, 28 Dec 2026): titles without progress, so nothing is taken from it.
    @Test fun aGridIsNotRead() {
        fun at(s: String, left: Int, top: Int, mark: Boolean = false) = PlayBooksSeen.Bit(s, mark, left, top, top + 37)
        assertEquals(emptyList<PlayBooksSeen.Row>(), PlayBooksSeen.parse(listOf(
            at("Downloaded", 204, 640, true), at("The Tea Shop Witch - FREE Audiobook", 37, 690), at("Thora Bluestone", 37, 736),
            at("Downloaded", 462, 640, true), at("Project Hail Mary", 297, 690), at("Andy Weir", 297, 736),
            at("Not downloaded", 691, 640, true), at("Eternity Reborn 1", 556, 690),
        ), library = true))
    }

    @Test fun filtersThatAreOn() {
        assertEquals(true, PlayBooksSeen.isJunk("Clear all"))
        assertEquals("Format" to "Audiobooks", PlayBooksSeen.filterOn("Audiobooks, Format filter"))
        assertEquals("Download status" to "Not downloaded", PlayBooksSeen.filterOn("Not downloaded, Download status filter"))
        assertEquals(null, PlayBooksSeen.filterOn("Progress"))
        assertEquals(null, PlayBooksSeen.filterOn("Library filters"))
    }

    // Home and the player show no author: the one from the Library tab stays.
    @Test fun aKnownAuthorStays() {
        assertEquals("Andy Weir", PlayBooksSeen.authorOf(null, "Andy Weir"))
        assertEquals("Andy Weir", PlayBooksSeen.authorOf("Andy Weir", ""))
        assertEquals("", PlayBooksSeen.authorOf(null, null))
    }

    @Test fun statuses() {
        assertEquals("finished", PlayBooksSeen.statusOf(9, "Finished", null, null))
        assertEquals("finished", PlayBooksSeen.statusOf(9, null, "finished", 9))
        assertEquals("reading", PlayBooksSeen.statusOf(12, null, "finished", 9))
        assertEquals("reading", PlayBooksSeen.statusOf(7, "In progress", null, null))
        assertEquals("new", PlayBooksSeen.statusOf(null, null, null, null))
        assertEquals("finished", PlayBooksSeen.statusOf(100, null, null, null))
    }
}

class PlayBooksAudioSpotTest {
    @org.junit.Test fun percentOfWholeBook() {
        val s = io.github.prithirajn.readync.sync.PlayBooksAudio.Spot("The Tea Shop Witch", null, 7_597_450, 25_327_049, false)
        org.junit.Assert.assertEquals(29, s.percent)
        org.junit.Assert.assertEquals(0, s.copy(positionMs = 0).percent)
        org.junit.Assert.assertEquals(100, s.copy(positionMs = 25_327_049).percent)
        org.junit.Assert.assertEquals(0, s.copy(durationMs = 0).percent)
    }
}
