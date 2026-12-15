package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.trackers.FableTracker
import io.github.prithirajn.readync.trackers.StoryGraphTracker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarksTest {
    private val book = Book("d1", "The Way of Kings", "Brandon Sanderson", 0.5, ReadStatus.READING, 0,
        shelves = listOf("Comfort reads", "Epic"), favorite = true, owned = true)

    @Test fun onlyWhatChangedGoes() {
        val want = Marks.wanted(book, StoryGraphTracker)
        val first = Marks.changes(want, Marks.State.NONE)
        assertEquals(4, first.size)
        var sent = Marks.State.NONE
        for (c in first) sent = Marks.apply(sent, c)
        assertTrue(Marks.changes(want, sent).isEmpty())
        // Saved and read back.
        assertEquals(sent, Marks.State.decode(sent.encode()))
        // A shelf taken off here comes off there; one in another case is the same shelf.
        val later = Marks.wanted(book.copy(shelves = listOf("comfort reads")), StoryGraphTracker)
        assertEquals(listOf(Marks.Change.Shelf("Epic", false)), Marks.changes(later, sent))
    }

    @Test fun onlyWhatTheTrackerHas() {
        val fable = Marks.wanted(book, FableTracker)
        assertFalse(fable.owned) // Fable has no "owned"
        assertTrue(fable.favorite)
    }

    @Test fun keptInTheBook() {
        val back = Book.fromJson(JSONObject(book.toJson().toString()))
        assertEquals(book.shelves, back.shelves)
        assertTrue(back.favorite && back.owned)
        assertFalse(Book.fromJson(JSONObject(book.copy(shelves = emptyList(), favorite = false, owned = false).toJson().toString())).favorite)
    }
}
