package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Release
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.source.WebNovels
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Martha Wells' Exit Strategy isn't LaughingBurrito's Exit Strategy on Royal Road. */
class StoriesTest {
    private val server = ServerSocket(0)
    private val was = listOf(WebNovels.royalRoad, WebNovels.ao3, WebNovels.scribbleHub, WebNovels.wattpad)

    @Before fun start() {
        val at = "http://127.0.0.1:${server.localPort}"
        WebNovels.royalRoad = at; WebNovels.ao3 = "$at/none"; WebNovels.scribbleHub = "$at/none"; WebNovels.wattpad = "$at/none"
        WebNovels.newRun()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                s.use { c ->
                    val inp = c.getInputStream().bufferedReader(); val path = inp.readLine()?.split(' ')?.getOrNull(1) ?: return@use
                    while (!inp.readLine().isNullOrEmpty()) Unit
                    val body = when {
                        path.contains("/fictions/search") -> "<h2><a href=\"/fiction/208229/exit-strategy\">Exit Strategy</a></h2>"
                        path.startsWith("/fiction/208229") -> "<html><meta property=\"og:title\" content=\"Exit Strategy\"/><meta property=\"books:author\" content=\"LaughingBurrito\"/><meta property=\"og:image\" content=\"https://x/rr.jpg\"/><meta property=\"og:description\" content=\"A heist.\"/></html>"
                        else -> ""
                    }.toByteArray()
                    c.getOutputStream().apply { write("HTTP/1.1 ${if (body.isEmpty()) 404 else 200} X\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush() }
                }
            }
        }
    }
    @After fun stop() { server.close(); WebNovels.royalRoad = was[0]; WebNovels.ao3 = was[1]; WebNovels.scribbleHub = was[2]; WebNovels.wattpad = was[3]; WebNovels.newRun() }

    private fun store(b: Book, w: WebNovel): Store = Store(File.createTempFile("stories", ".json").also { it.delete() }, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
        .also { st -> st.update { it.copy(books = mapOf("d" to b), webNovels = mapOf("d" to w), releases = mapOf("exit strategy|web81" to Release("exit strategy|web81", "webnovel", "Exit Strategy", "1 new chapter of Exit Strategy", source = "Royal Road"), "other|5" to Release("other|5", "book", "Other", "Five", source = "Hardcover"))) } }
    private val url = "https://www.royalroad.com/fiction/208229"
    private val wells = Book("d", "Exit Strategy", "Martha Wells", 1.0, ReadStatus.READING, 1)
    private val link = WebNovel(url, "Royal Road", "Ongoing", chapters = 81, found = true, copyChapters = 80, copyAt = 5)

    @Test fun sameTitleAnotherWriterIsNotFound() {
        assertNull(WebNovels.search("Exit Strategy", "Martha Wells"))
        assertNull(WebNovels.search("Exit Strategy", null))
        val his = WebNovels.search("Exit Strategy", "Laughing Burrito")
        assertNotNull(his); assertEquals("LaughingBurrito", his!!.web!!.author); assertEquals("https://x/rr.jpg", his.web!!.cover)
        assertNotNull(WebNovels.search("Exit Strategy", null, titleAlone = true))
    }

    @Test fun writers() {
        assertTrue(WebNovels.sameWriter("Ico Halliday", "icohalliday")); assertTrue(WebNovels.sameWriter("Matt Dinniman", "Matt Dinniman"))
        assertTrue(WebNovels.sameWriter("Wells, Martha", "Martha Wells")); assertTrue(WebNovels.sameWriter("Anand Gandhi, Zain Memon", "Zain Memon"))
        assertFalse(WebNovels.sameWriter("Martha Wells", "LaughingBurrito")); assertFalse(WebNovels.sameWriter(null, "X")); assertFalse(WebNovels.sameWriter("Prithiraj", "LaughingBurrito"))
    }

    @Test fun aWrongLinkGoesWithWhatItBrought() {
        val st = store(wells.copy(description = "A heist.", descriptionSource = "Royal Road", coverUrl = "https://x/rr.jpg"), link)
        SyncEngine(st).checkStories()
        val s = st.snapshot
        assertTrue(s.webNovels.isEmpty()); assertEquals(setOf("other|5"), s.releases.keys)
        assertNull(s.books.getValue("d").description); assertNull(s.books.getValue("d").coverUrl)
    }

    @Test fun oneMadeBeforeAndForgottenAsFoundGoesToo() {
        val st = store(wells.copy(coverUrl = "https://mine/a.jpg", description = "Murderbot.", descriptionSource = "Hardcover"), link.copy(found = false, copyChapters = null, copyAt = 0))
        SyncEngine(st).checkStories()
        assertTrue(st.snapshot.webNovels.isEmpty())
        assertEquals("https://mine/a.jpg", st.snapshot.books.getValue("d").coverUrl); assertEquals("Murderbot.", st.snapshot.books.getValue("d").description)
    }

    @Test fun theRightOneAndYourOwnChoiceStay() {
        val his = store(wells.copy(author = "Laughing Burrito"), link); SyncEngine(his).checkStories()
        assertEquals("LaughingBurrito", his.snapshot.webNovels.getValue("d").author); assertEquals(2, his.snapshot.releases.size)
        val chosen = store(wells, link.copy(found = false)); SyncEngine(chosen).checkStories(); assertEquals(1, chosen.snapshot.webNovels.size)
        val onSite = store(wells, link.copy(siteRead = 12)); SyncEngine(onSite).checkStories(); assertEquals(1, onSite.snapshot.webNovels.size)
    }

    @Test fun notMyBookIsForGood() {
        val st = store(wells, link)
        assertTrue(Stories.unlink(st, "d", forGood = true))
        assertFalse(SyncEngine.webSearchDue(st.snapshot, "d")); assertTrue(st.snapshot.webNovels.isEmpty())
    }
}
