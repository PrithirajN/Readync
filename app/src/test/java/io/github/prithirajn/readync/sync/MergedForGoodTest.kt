package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.MoonPosition
import io.github.prithirajn.readync.trackers.LibraryBook
import io.github.prithirajn.readync.trackers.Trackers
import org.junit.Assert.assertEquals
import org.junit.Test

/** The whole way: a real merge, then the source syncs again. */
class MergedForGoodTest {
    private val abs = Trackers.all.first { it.id == "audiobookshelf" }
    private val file = "A Parade of Horribles - Matt Dinniman.epub"
    private val moon = "moonreader:" + Integer.toHexString(file.lowercase().hashCode())
    private val absDoc = SyncEngine.importedDocument("audiobookshelf", "17")
    private fun item(f: Double, at: Long) = LibraryBook(id = "17", title = "Dungeon Crawler Carl 7.5: The Horribles Parade", author = "Matt Dinniman", coverUrl = null, status = ReadStatus.READING, fraction = f, updatedAt = at)
    private fun pos(f: Double, at: Long) = MoonPosition(path = "/moon/$file.po", fileName = file, savedAt = at * 1000, chapter = null, fraction = f)

    private fun merged(into: String = moon): Store {
        val store = Store(java.io.File.createTempFile("merge", ".json").also { it.delete() }, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
        store.update { MoonSync.apply(it, listOf(pos(0.2, 1_700_000_000))).snapshot }
        SyncEngine(store).importLibrary(abs, listOf(item(0.3, 1_700_000_100)))
        assertEquals("two copies to begin with", setOf(moon, absDoc), store.snapshot.books.keys)
        BookEditor(store).merge(if (into == moon) absDoc else moon, into, false)
        return store
    }

    @Test fun libraryCopyStaysMerged() {
        val s = merged(); SyncEngine(s).importLibrary(abs, listOf(item(0.3, 1_700_000_100)))
        assertEquals(setOf(moon), s.snapshot.books.keys)
    }
    @Test fun listeningAfterTheMergeStillMovesTheBook() {
        val s = merged(); SyncEngine(s).importLibrary(abs, listOf(item(0.6, 1_700_200_000)))
        assertEquals(0.6, s.snapshot.books.getValue(moon).percentage, 0.001)
    }
    @Test fun moonCopyStaysMergedAndMovesIt() {
        val s = merged(absDoc); s.update { MoonSync.apply(it, listOf(pos(0.7, 1_700_300_000))).snapshot }
        assertEquals(setOf(absDoc), s.snapshot.books.keys); assertEquals(0.7, s.snapshot.books.getValue(absDoc).percentage, 0.001)
    }
    @Test fun separatedMoonCopyComesBack() {
        val s = merged(absDoc); BookEditor(s).separate(absDoc, moon)
        s.update { MoonSync.apply(it, listOf(pos(0.8, 1_700_400_000))).snapshot }
        assertEquals(setOf(absDoc, moon), s.snapshot.books.keys)
    }
    @Test fun separatedLibraryCopyComesBack() {
        val s = merged(); BookEditor(s).separate(moon, absDoc); SyncEngine(s).importLibrary(abs, listOf(item(0.6, 1_700_200_000)))
        assertEquals(setOf(absDoc, moon), s.snapshot.books.keys)
    }

    private fun fresh() = Store(java.io.File.createTempFile("merge", ".json").also { it.delete() }, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private fun same(f: Double, at: Long) = item(f, at).copy(title = "A Parade of Horribles")

    /** The same book from two apps is one book, whichever comes first (Moon+ first gave two before). */
    @Test fun theSameBookFromTwoAppsIsOne() {
        for (moonFirst in listOf(true, false)) {
            val s = fresh(); val m = { s.update { MoonSync.apply(it, listOf(pos(0.2, 1_700_000_000))).snapshot } }; val a = { SyncEngine(s).importLibrary(abs, listOf(same(0.3, 1_700_000_100))) }
            if (moonFirst) { m(); a() } else { a(); m() }
            assertEquals("moon first: $moonFirst", 1, s.snapshot.books.size); assertEquals(0.3, s.snapshot.books.values.single().percentage, 0.001)
        }
    }
    /** An older place in the other app doesn't move the book back. */
    @Test fun anOlderPlaceIsLeft() {
        val s = fresh(); s.update { MoonSync.apply(it, listOf(pos(0.5, 1_700_000_500))).snapshot }
        SyncEngine(s).importLibrary(abs, listOf(same(0.6, 1_700_000_100))); SyncEngine(s).importLibrary(abs, listOf(same(0.3, 1_700_000_900)))
        assertEquals(0.5, s.snapshot.books.values.single().percentage, 0.001)
    }
    /** Other books aren't joined: another volume, another author. */
    @Test fun otherBooksStayApart() {
        val s = fresh(); s.update { MoonSync.apply(it, listOf(pos(0.5, 1_700_000_500))).snapshot }
        SyncEngine(s).importLibrary(abs, listOf(same(0.6, 1_700_000_900).copy(author = "Someone Else"), same(0.6, 1_700_000_900).copy(id = "18", title = "A Parade of Horribles, Vol. 2")))
        assertEquals(3, s.snapshot.books.size)
    }
    /** Separated by you, they stay two, though their titles are the same. */
    @Test fun separatedOnesAreNotJoinedByTitle() {
        val s = fresh(); s.update { MoonSync.apply(it, listOf(pos(0.2, 1_700_000_000))).snapshot }
        SyncEngine(s).importLibrary(abs, listOf(item(0.3, 1_700_000_100))); BookEditor(s).merge(absDoc, moon, false); BookEditor(s).separate(moon, absDoc)
        SyncEngine(s).importLibrary(abs, listOf(same(0.6, 1_700_200_000)))
        assertEquals(setOf(absDoc, moon), s.snapshot.books.keys)
    }
    /** What the fix must not do: a book never seen is still added. */
    @Test fun anIdIsTheBookItWasMergedInto() {
        val s = merged(); assertEquals(moon, BookEditor.mergedInto(s.snapshot.books, absDoc)?.document); assertEquals(null, BookEditor.mergedInto(s.snapshot.books, "moonreader:nothing"))
    }
}
