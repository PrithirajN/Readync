import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.Pending
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.ServiceState
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.PlayBooksMove
import io.github.prithirajn.readync.trackers.GoogleBooksTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Google's sign-in left the public versions in 5.28.2. */
class PlayBooksMoveTest {
    private val signedIn = Snapshot(
        services = mapOf(
            "googlebooks" to ServiceState("googlebooks", linked = true, account = "me@example.com", credential = """{"email":"me@example.com"}""", needsReauth = true),
            "goodreads" to ServiceState("goodreads", linked = true),
        ),
        pending = mapOf("googlebooks|a" to Pending("googlebooks", "a", 1), "goodreads|a" to Pending("goodreads", "a", 1)),
        links = mapOf(
            "googlebooks|a" to Link("googlebooks", "a", "AbCdEf123456"),
            "googlebooks|b" to Link("googlebooks", "b", null),
            "goodreads|b" to Link("goodreads", "b", null),
        ),
    )

    @Test fun theMainDownloadTakesGoogleBooksOffAndSaysSo() {
        val s = PlayBooksMove.moved(signedIn, playBooks = false)
        assertFalse(s.service("googlebooks").linked); assertNull(s.service("googlebooks").credential)
        assertTrue(s.service("goodreads").linked)
        assertEquals(setOf("goodreads|a"), s.pending.keys)
        assertEquals(setOf("googlebooks|a", "goodreads|b"), s.links.keys)
        assertEquals("1", s.extras[PlayBooksMove.MOVED])
        // Only once.
        assertSame(s, PlayBooksMove.moved(s, playBooks = false))
    }

    @Test fun thePlayBooksVersionCarriesOn() {
        for (from in listOf(signedIn, PlayBooksMove.moved(signedIn, playBooks = false))) {
            val s = PlayBooksMove.moved(from, playBooks = true)
            val g = s.service("googlebooks")
            assertTrue(g.linked && g.importReading && GoogleBooksTracker.isLocalLink(g.credential)); assertFalse(g.needsReauth)
            assertNull(s.extras[PlayBooksMove.MOVED])
            assertSame(s, PlayBooksMove.moved(s, playBooks = true))
        }
    }

    @Test fun whoeverNeverUsedItSeesNothing() {
        val s = Snapshot()
        assertSame(s, PlayBooksMove.moved(s, playBooks = true)); assertSame(s, PlayBooksMove.moved(s, playBooks = false))
    }

    private fun book(id: String, title: String, author: String?) =
        GoogleBooksTracker.PlayBook(id, title, author, null, null, false, ReadStatus.READING, 300, 5L, true)

    @Test fun aBookAlreadyHereKeepsItsId() {
        val known = listOf(GoogleBooksTracker.Known("AbCdEf123456", "Project Hail Mary", "Andy Weir"))
        assertEquals("AbCdEf123456", GoogleBooksTracker.idFor(book(GoogleBooksTracker.seenId("Project Hail Mary"), "Project Hail Mary", null), known))
        assertEquals(GoogleBooksTracker.seenId("Artemis"), GoogleBooksTracker.idFor(book(GoogleBooksTracker.seenId("Artemis"), "Artemis", "Andy Weir"), known))
    }

    @Test fun theKeptLibraryComesBackTheSame() {
        val l = listOf(book("x1", "One", null), book("x2", "Two", "Someone").copy(coverUrl = "https://a/b", isbn = "9780000000001", googleShelf = null, pageCount = null))
        assertEquals(l, GoogleBooksTracker.decode(GoogleBooksTracker.encode(l)))
    }

    @Test fun googlesDayStartsAtMidnightPacific() {
        val at = java.time.ZonedDateTime.of(2026, 12, 27, 21, 30, 0, 0, java.time.ZoneId.of("America/Los_Angeles"))
        assertEquals(2 * 3600L + 1800, GoogleBooksTracker.secondsToReset(at))
    }
}
