package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.*
import io.github.prithirajn.readync.trackers.LibraryBook
import io.github.prithirajn.readync.trackers.SeekquelTracker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** 30 Dec: a cover chosen by hand was back to the source's after an update. */
class ChosenCoverTest {
    private val f = File.createTempFile("cover", ".json").also { it.delete() }
    private val secrets = object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed }
    private fun open() = Store(f, secrets)
    private fun Store.cover() = snapshot.books["a"]?.coverUrl
    private fun Store.source(url: String?) = update { s -> s.copy(books = s.books + ("a" to s.books.getValue("a").copy(coverUrl = url))) }
    private fun book() = Book("a", "Dune", "Frank Herbert", 0.2, ReadStatus.READING, 1, coverUrl = "https://x/auto.jpg", origin = "kindle")
    @After fun gone() { f.delete() }

    @Test fun yoursStaysThroughARestartAndEverySource() {
        val store = open(); store.update { it.copy(books = mapOf("a" to book())) }
        store.source("https://x/new.jpg"); assertEquals("https://x/new.jpg", store.cover())
        BookEditor(store).setCover("a", "https://x/mine.jpg")
        store.source("https://x/auto.jpg"); assertEquals("https://x/mine.jpg", store.cover())
        store.source(null); assertEquals("https://x/mine.jpg", store.cover())
        store.flush()
        // The app installed again over itself: read back from the phone, then the source reports.
        val again = open(); again.source("https://x/auto.jpg"); assertEquals("https://x/mine.jpg", again.cover())
        // Out of the library and in again.
        val b = again.snapshot.books.getValue("a")
        again.update { it.copy(books = emptyMap()) }; again.update { it.copy(books = mapOf("a" to b.copy(coverUrl = "https://x/auto.jpg"))) }
        assertEquals("https://x/mine.jpg", again.cover())
        // Another choice of yours.
        BookEditor(again).setCover("a", "https://x/other.jpg"); assertEquals("https://x/other.jpg", again.cover())
    }

    @Test fun aBackupBringsItsOwnCovers() {
        val store = open(); store.update { it.copy(books = mapOf("a" to book())) }; BookEditor(store).setCover("a", "https://x/mine.jpg")
        store.replace(Snapshot(books = mapOf("a" to book()))); assertEquals("https://x/auto.jpg", store.cover())
    }

    @Test fun aSourceRepeatingItselfUndoesNothing() {
        fun say(here: String?, theirs: String?, x: MutableMap<String, String>) = Covers.reported("a", here, theirs, x.toMap(), x)
        val x = HashMap<String, String>()
        assertEquals("s1", say(null, "s1", x)); assertEquals("s1", say("s1", "s1", x)); assertEquals("s1", say("s1", null, x)); assertNull(say(null, null, x))
        // A new cover there comes in; the same one again doesn't undo what's here.
        assertEquals("s2", say("s1", "s2", x)); assertEquals("h", say("h", "s2", x)); assertEquals("s3", say("h", "s3", x))
        // One changed here before any of this was noted.
        assertEquals("h", say("h", "s1", HashMap()))
    }

    @Test fun aTrackersLibraryLeavesItAlone() {
        val store = open()
        store.update { it.copy(books = mapOf("a" to book().copy(coverUrl = "https://x/before.jpg", origin = "seekquel"))) }
        val doc = "a"
        fun lib(cover: String) = SyncEngine(store).importLibrary(SeekquelTracker, listOf(LibraryBook(id = "1", title = "Dune", author = "Frank Herbert", coverUrl = cover, status = ReadStatus.READING, fraction = 0.2, updatedAt = 5L)))
        lib("https://x/sq.jpg")
        val theirs = store.snapshot.books.values.first { it.document != doc || it.origin == "seekquel" }.document
        BookEditor(store).setCover(theirs, "https://x/mine.jpg"); lib("https://x/sq.jpg"); lib("https://x/sq2.jpg")
        assertEquals("https://x/mine.jpg", store.snapshot.books.getValue(theirs).coverUrl)
    }
}
