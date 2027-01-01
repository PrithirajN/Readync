package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.sync.KoHighlightSync
import io.github.prithirajn.readync.sync.KosyncFind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 29 Dec diagnostics: a read's edit page sends you to the history; the form's own fields are used then. */
class StoryGraphKnownFormTest {
    @Test fun sameFieldsAsTheirForm() {
        val read = StoryGraphTracker.HistoryRead(912714008, LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 29), "/read_instances/912714008/edit?book_id=547b", null)
        val f = StoryGraphTracker.knownForm(read, "547b", "tok")
        assertEquals("/read_instances/912714008", f.action); assertEquals(read.start to read.finish, f.current())
        val out = f.fill(null, LocalDate.of(2026, 12, 30))!!
        assertEquals("28", out["read_instance[start_day]"]); assertEquals("30", out["read_instance[day]"]); assertEquals("12", out["read_instance[month]"]); assertEquals("2026", out["read_instance[year]"])
        assertEquals("patch", out["_method"]); assertEquals("912714008", out["read_instance_id"])
    }
    @Test fun koreaderNamesWithATightDash() {
        val b = Book("bookorbit:1284", "The Unrequited Love Department", "Kristina Forest", 0.2, ReadStatus.READING, 1, origin = "bookorbit")
        val file = "Kristina Forest-The Unrequited Love Department.epub"
        assertTrue(file in KosyncFind.namesFor(b.title!!, b.author)); assertTrue(KoHighlightSync.isFor(file, b))
        assertFalse(KoHighlightSync.isFor("Amy J. Elliott-Soulless Hart.epub", b))
        assertFalse(KoHighlightSync.isFor("Someone Else-The Unrequited Love Department.epub", b))
    }
}
