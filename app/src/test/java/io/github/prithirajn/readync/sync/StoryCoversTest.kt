package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.WebNovel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File

/** New-chapters cards get their story's cover, the ones already there too. */
class StoryCoversTest {
    private fun store() = Store(File.createTempFile("covers", ".json").also { it.delete() }, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private val web = WebNovel("https://www.royalroad.com/fiction/208229", "Royal Road", chapters = 10, copyChapters = 10, copyAt = 1)
    private fun book(cover: String? = null) = Book("d", "Exit Strategy", "LaughingBurrito", 0.5, ReadStatus.READING, 1, coverUrl = cover)
    private fun card(s: Snapshot) = s.releases.values.single()

    @Test fun aNewCardHasIt() {
        val st = store(); st.update { it.copy(books = mapOf("d" to book()), webNovels = mapOf("d" to web)) }
        Releases.webNovelGrew(st, "d", "Exit Strategy", 9, 10, "u", "Royal Road", "White Monster", "https://x/c.jpg")
        assertEquals("https://x/c.jpg", card(st.snapshot).coverUrl)
    }

    @Test fun cardsAlreadyThereGetIt() {
        val st = store(); st.update { it.copy(books = mapOf("d" to book()), webNovels = mapOf("d" to web)) }
        Releases.webNovelGrew(st, "d", "Exit Strategy", 9, 10, "u", "Royal Road")
        assertNull(card(st.snapshot).coverUrl)
        assertEquals(listOf("d"), Releases.coversWanted(st.snapshot))
        val s = Releases.withStoryCovers(st.snapshot.let { it.copy(webNovels = mapOf("d" to web.copy(coverUrl = "https://x/c.jpg"))) })
        assertEquals("https://x/c.jpg", card(s).coverUrl); assertEquals("https://x/c.jpg", s.books.getValue("d").coverUrl)
        assertEquals(emptyList<String>(), Releases.coversWanted(s))
        assertSame(s, Releases.withStoryCovers(s))
    }

    @Test fun yoursIsKeptAndNoneIsAskedOnce() {
        val s = Snapshot().copy(books = mapOf("d" to book("https://mine/a.jpg")), webNovels = mapOf("d" to web.copy(coverUrl = "https://x/c.jpg")))
        assertEquals("https://mine/a.jpg", Releases.withStoryCovers(s).books.getValue("d").coverUrl)
        val none = Snapshot().copy(books = mapOf("d" to book()), webNovels = mapOf("d" to web.copy(coverUrl = "none")))
        assertEquals(emptyList<String>(), Releases.coversWanted(none)); assertSame(none, Releases.withStoryCovers(none))
        assertEquals("none", WebNovel.fromJson(web.copy(coverUrl = "none").toJson()).coverUrl)
    }
}
