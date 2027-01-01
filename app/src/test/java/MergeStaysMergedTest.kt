import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.MoonPosition
import io.github.prithirajn.readync.sync.BookEditor
import io.github.prithirajn.readync.sync.HistoryImport
import io.github.prithirajn.readync.sync.MoonSync
import io.github.prithirajn.readync.sync.SyncEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * A book merged into another came back on the next sync. A merge folds the copy's id into the
 * book that stays, which keeps it as an alias, but each source asked only `books[id]`: the id
 * is no longer a key, so the source added its copy again, every sync, for ever.
 *
 * The sources rebuild that id from the file name or the title and author, so it is the same id
 * each time, and the fuzzy "is this book already here?" match is no help when the two copies are
 * named differently enough to have needed merging by hand in the first place.
 */
class MergeStaysMergedTest {

    private val moonFile = "A Parade of Horribles - Matt Dinniman.epub"
    private val moonDoc = "moonreader:" + Integer.toHexString(moonFile.lowercase().hashCode())

    /** The audiobook copy's title: the series is in front, so no title match with the Moon+ file. */
    private val keptTitle = "Dungeon Crawler Carl: A Parade of Horribles"

    private fun book(aliases: List<String>) = Book(
        document = "abs:17",
        title = keptTitle,
        author = "Matt Dinniman",
        percentage = 1.0,
        status = ReadStatus.FINISHED,
        timestamp = 1_700_000_000L,
        aliases = aliases,
    )

    // ---- the helper itself ----

    @Test fun anAliasIsTheBookItWasMergedInto() {
        val books = mapOf("abs:17" to book(listOf(moonDoc)))
        assertEquals("abs:17", BookEditor.mergedInto(books, moonDoc)?.document)
        assertEquals("abs:17", BookEditor.mergedInto(books, "abs:17")?.document)
        assertNull(BookEditor.mergedInto(books, "moonreader:nothing"))
    }

    // ---- Moon+ ----

    private fun moonLibrary(aliases: List<String>) = Snapshot(books = mapOf("abs:17" to book(aliases)))

    private fun position() = MoonPosition(
        path = "/moon/$moonFile.po",
        fileName = moonFile,
        savedAt = 1_700_100_000_000L,
        chapter = null,
        fraction = 1.0,
    )

    /** Without the alias, the titles really are too far apart to match: the copy is added. */
    @Test fun moonAddsACopyItHasNeverSeen() {
        val r = MoonSync.apply(moonLibrary(emptyList()), listOf(position()))
        assertEquals(1, r.added)
        assertEquals(setOf("abs:17", moonDoc), r.snapshot.books.keys)
    }

    @Test fun moonDoesNotAddBackTheCopyYouMerged() {
        val r = MoonSync.apply(moonLibrary(listOf(moonDoc)), listOf(position()))
        assertEquals("no second copy", setOf("abs:17"), r.snapshot.books.keys)
        assertEquals(0, r.added)
    }

    /** The file is remembered under the id the merge folded away; it still means that book. */
    @Test fun theRememberedMoonFileFollowsTheMerge() {
        val s = moonLibrary(listOf(moonDoc)).copy(moonDocs = mapOf(moonFile to moonDoc))
        assertSame(s.books["abs:17"], MoonSync.match(s, moonFile))
    }

    // ---- a tracker's own history (Audiobookshelf, Goodreads, StoryGraph…) ----

    private val entry = HistoryImport.Entry(
        title = "A Parade of Horribles",
        author = "Matt Dinniman",
        status = ReadStatus.FINISHED,
        finishedAt = 1_700_000_000L,
    )

    private val absSource = HistoryImport.Source("audiobookshelf", "Audiobookshelf")

    private fun plan() = HistoryImport.Plan(source = absSource, fresh = listOf(entry), fills = emptyList(), same = 0, wantToRead = emptyList())

    private val historyDoc get() = HistoryImport.documentFor(absSource, entry)

    @Test fun historyAddsACopyItHasNeverSeen() {
        val r = HistoryImport.apply(Snapshot(books = mapOf("abs:17" to book(emptyList()))), plan(), withWantToRead = false)
        assertEquals(1, r.added)
        assertEquals(setOf("abs:17", historyDoc), r.snapshot.books.keys)
    }

    @Test fun historyDoesNotAddBackTheCopyYouMerged() {
        val s = Snapshot(books = mapOf("abs:17" to book(listOf(historyDoc))))
        val r = HistoryImport.apply(s, plan(), withWantToRead = false)
        assertEquals("no second copy", setOf("abs:17"), r.snapshot.books.keys)
        assertEquals(0, r.added)
    }

    /** The id is rebuilt the same way every sync, which is why the copy came back every sync. */
    @Test fun theHistoryIdIsTheSameEveryTime() {
        assertEquals(historyDoc, HistoryImport.documentFor(absSource, entry.copy(updatedAt = 99L)))
    }

    // ---- a tracker's library (the real report: Audiobookshelf beside Moon+, no CrossPoint account) ----

    /**
     * The library pull asks `books[doc]` and then four checks that each need a book CrossPoint owns
     * (origin == null). With no CrossPoint account every book has a source origin, so merging two
     * of them left nothing able to say the book was here. Its id lives in the survivor's aliases.
     */
    @Test fun aLibraryIdMergedIntoASourceOwnedBookIsFound() {
        val absDoc = SyncEngine.importedDocument("audiobookshelf", "d13c04ca-b09b-4d7f-80b0-513cd07fc9f1")
        val kept = Book(
            document = moonDoc,
            title = "A Parade of Horribles",
            author = "Matt Dinniman",
            percentage = 1.0,
            status = ReadStatus.FINISHED,
            timestamp = 1_700_000_000L,
            origin = "moonreader",
            aliases = listOf(absDoc),
        )
        val books = mapOf(moonDoc to kept)
        assertNull("the merged-away id is not a key any more", books[absDoc])
        assertEquals(moonDoc, BookEditor.mergedInto(books, absDoc)?.document)
    }

    @Test fun theLibraryIdIsTheSameEveryTime() {
        assertEquals("audiobookshelf:abc", SyncEngine.importedDocument("audiobookshelf", "abc"))
    }
}
