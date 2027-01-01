package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 29 Dec, a report: books finished before StoryGraph had them were never marked Read. */
class StoryGraphNoShelfTest {
    private val id = "18dead4d-37de-4d57-a017-8c907d1c33da"
    private val add = """<form action="/read_instances?book_id=$id"><input name="new_read_instance[day]"></form>"""

    @Test fun aHistoryWithNoReadSaysSo() = assertTrue(StoryGraphTracker.noReads("<div id=\"reading-summary\"></div>$add", id))
    @Test fun aReadThereIsSeen() {
        assertFalse(StoryGraphTracker.noReads("""<a href="/read_instances/123/edit?book_id=$id">x</a>$add""", id))
        assertFalse(StoryGraphTracker.noReads("""<a href="/edit-read-instance-from-book?book_id=$id&amp;read_instance_id=9">x</a>$add""", id))
    }
    @Test fun anotherPageIsNotTakenForIt() {
        assertFalse(StoryGraphTracker.noReads("<html>Just a moment</html>", id)); assertFalse(StoryGraphTracker.noReads(add, "other"))
    }

    private fun file(id: Int, format: String, role: String = "content") = org.json.JSONObject().put("id", id).put("format", format).put("role", role).put("sizeBytes", id)
    @Test fun aKepubCountsAndAPlainEpubComesFirst() {
        assertTrue(BookOrbitTracker.textFile("kepub")); assertFalse(BookOrbitTracker.textFile("azw3"))
        assertEquals(1, BookOrbitTracker.pickEpub(listOf(file(1, "kepub", "primary")))!!.getInt("id"))
        assertEquals(2, BookOrbitTracker.pickEpub(listOf(file(1, "kepub", "primary"), file(2, "epub")))!!.getInt("id"))
    }
}
