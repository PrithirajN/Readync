import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.sync.FurtherPlace
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.sync.marksDone
import io.github.prithirajn.readync.sync.marksKept
import io.github.prithirajn.readync.trackers.BookOrbitTracker
import io.github.prithirajn.readync.trackers.EpubCfi
import io.github.prithirajn.readync.trackers.FableTracker
import io.github.prithirajn.readync.trackers.ReadwiseReaderTracker
import io.github.prithirajn.readync.trackers.RemoteBook
import io.github.prithirajn.readync.trackers.RemotePosition
import io.github.prithirajn.readync.trackers.Session
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.28.0: places further along elsewhere, series titles, BookOrbit bookmarks, Reader's own page. */
class FurtherAndPlacesTest {
    // ---- titles ----

    @Test fun twoBooksOfASeriesAreNotOneTitle() {
        assertFalse(Matcher.titleAgrees("Diary of a Wimpy Kid The Getaway", "Diary of a Wimpy Kid The Meltdown"))
        assertFalse(Matcher.titleAgrees("Monster Hunter Vendetta", "Monster Hunter International"))
        val d = Matcher.decide("Diary of a Wimpy Kid The Getaway", "Jeff Kinney", listOf(RemoteBook("1", "Diary of a Wimpy Kid The Meltdown", "Jeff Kinney")))
        assertFalse(d.accepted)
        assertEquals("1", d.best?.id) // still there to pick
        assertTrue(Matcher.titleAgrees("The Way of Kings", "Way of Kings"))
        assertTrue(Matcher.titleAgrees("The Hitchhiker's Guide to the Galaxy", "The Hitchhikers Guide to the Galaxy"))
        assertTrue(Matcher.titleAgrees("Foundryside", "Foundryside: A Novel"))
    }

    // ---- further places ----

    @Test fun aTrackersOwnPlaceOnlyCountsWhenFurther() {
        assertEquals(40, FurtherPlace.there(40, null))
        assertEquals(40, FurtherPlace.there(40, 41)) // its rounding
        assertEquals(72, FurtherPlace.there(40, 72))
        assertEquals(40, FurtherPlace.there(40, 10))
        assertEquals(5, FurtherPlace.there(null, 5))
        assertNull(FurtherPlace.there(null, null))
    }

    @Test fun anOlderPlaceCountsOnceWhenFurther() {
        val now = 1_800_000_000L
        val book = Book(document = "d", title = "T", author = "A", percentage = 0.10, timestamp = now, status = ReadStatus.READING)
        val link = Link(service = "audiobookshelf", document = "d", externalId = "x")
        fun c(f: Double, at: Long = now - 3600, seen: Double? = null, back: Long? = null, again: Long? = null, l: Link = link, b: Book = book, fin: Boolean = false) =
            FurtherPlace.counts(RemotePosition(f, fin, at), b, l, seen, back, again)
        assertTrue(c(0.60))
        assertTrue(c(0.60, seen = 0.40))
        assertFalse("looked at before", c(0.60, seen = 0.60))
        assertFalse("behind", c(0.08))
        assertFalse("sent from here", c(0.60, l = link.copy(lastPercent = 60)))
        assertFalse("set back here since", c(0.60, back = now))
        assertFalse("started again since", c(0.60, again = now - 60))
        assertFalse("an earlier read", c(1.0, fin = true))
        assertFalse("over a month old", c(0.60, at = now - 40 * 86_400L))
        assertFalse("finished here", c(0.60, b = book.copy(status = ReadStatus.FINISHED)))
    }

    // ---- Fable ----

    @Test fun fablesReadingListIsRead() {
        fun p(s: String) = FableTracker.readingPercentOf(JSONObject(s))
        assertEquals(72, p("""{"id":"a","reading_progress":{"current_percentage":72,"current_page":1,"page_count":400}}"""))
        assertEquals(75, p("""{"id":"a","reading_progress":{"current_page":150,"page_count":200}}"""))
        assertNull(p("""{"id":"a","reading_progress":{"current_page":150}}"""))
        assertNull(p("""{"id":"a","reading_progress":null}"""))
        assertEquals(10, FableTracker.nextOffset("https://example.invalid/api/v2/reading?limit=10&offset=10"))
        assertNull(FableTracker.nextOffset(null))
    }

    // ---- places ----

    private fun epub(vararg chapters: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="o/c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("o/c.opf", "<package><metadata/><manifest>" + chapters.indices.joinToString("") { """<item id="c$it" href="c$it.xhtml"/>""" } +
                "</manifest><spine>" + chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" } + "</spine></package>")
            chapters.forEachIndexed { i, b -> put("o/c$i.xhtml", "<html><head><title>not counted</title></head><body>$b</body></html>") }
        }
        return out.toByteArray()
    }

    private val file = epub("<h1>One</h1><p>Short.</p>", "<div><p>First <i>one</i> here.</p><p>\uD83D\uDE00 Second one.</p></div>")

    @Test fun placesGoToCfiAndBack() {
        val book = EpubCfi.open(file)
        for (x in listOf(
            "/body/DocFragment[2]/body/div[1]/p[2]/text()[1].4", "/body/DocFragment[2]/body/div[1]/p[1]/text()[2].3",
            "/body/DocFragment[2]/body/div[1]/p[1]/i[1]/text()[1].0", "/body/DocFragment[1]/body/p[1]",
        )) assertEquals(x, EpubCfi.xpath(book, EpubCfi.position(book, x).cfi))
        // A range is its start; ids and text beside the steps are left out.
        assertEquals("/body/DocFragment[2]/body/div[1]/p[1]/text()[1].2", EpubCfi.xpath(book, "epubcfi(/6/4[c1]!/4/2/2[a^]b],/1:2[x,y],/1:5)"))
        for (bad in listOf("epubcfi(/6/40!/4/2)", "epubcfi(/6/4!/4/2/2/1:999)", "nonsense", "epubcfi(/6/4)"))
            assertThrows(EpubCfi.EpubException::class.java) { EpubCfi.xpath(book, bad) }
    }

    @Test fun readersCountsAreTurnedIntoEachOther() {
        val l = EpubCfi.lengths(EpubCfi.open(epub("<p>one two three</p>\n<p>four</p>", "<p>${"word ".repeat(96)}</p>")))
        assertEquals(listOf(3L, 96L), l.words) // Reader joins "three" and "four"
        assertEquals(l, ReadwiseReaderTracker.decodeLengths(ReadwiseReaderTracker.encodeLengths(l)))
        assertNull(ReadwiseReaderTracker.decodeLengths("1,2;3;4,5"))
        val files = listOf(500L, 0L, 500L); val words = listOf(100L, 0L, 900L)
        assertEquals(0.05, EpubCfi.reweigh(0.25, files, words)!!, 1e-9)
        assertEquals(0.55, EpubCfi.reweigh(0.75, files, words)!!, 1e-9)
        assertEquals(1.0, EpubCfi.reweigh(1.0, files, words)!!, 1e-9)
        for (i in 1..97) assertEquals(i / 100.0, EpubCfi.reweigh(EpubCfi.reweigh(i / 100.0, files, words)!!, words, files)!!, 1e-6)
        assertNull(EpubCfi.reweigh(0.5, files, listOf(1L)))
    }

    @Test fun aNewMatchForgetsTheOldPairs() {
        val kept = marksKept(listOf("cp:a", "pair:a|1"), "7")
        assertEquals(setOf("cp:a", "pair:a|1"), marksDone(kept, "7").toSet())
        assertTrue(marksDone(kept, "8").isEmpty())
        assertEquals(setOf("pair:a|1"), marksDone("pair:a|1", "7").toSet()) // kept before 5.28
        assertTrue(marksDone(null, "7").isEmpty())
    }

    // ---- BookOrbit's bookmarks, against a small server ----

    @Test fun bookOrbitBookmarks() {
        val posted = ArrayList<String>(); val deleted = ArrayList<String>(); var status = 200
        fun answer(method: String, path: String, body: String): Pair<Int, ByteArray> {
            return when {
                path == "/books/7" -> 200 to """{"id":7,"files":[{"id":3,"format":"epub","role":"primary","mediaOverlay":{"available":false}}]}""".toByteArray()
                path == "/books/files/3/serve" -> 200 to file
                path == "/books/7/bookmarks" && method == "POST" -> { posted += body; 201 to """{"id":99}""".toByteArray() }
                path == "/books/7/bookmarks" -> status to """[
                    {"id":1,"cfi":"epubcfi(/6/4!/4/2/4/1:5)","title":"Mine","bookFileId":3},
                    {"id":2,"cfi":"epubcfi(/6/4!/4/2/4/1:5)","title":"Another edition","bookFileId":8},
                    {"id":4,"title":"A PDF page"},{"id":5,"cfi":"epubcfi(/6/90!/4)","title":"Gone","bookFileId":3}]""".toByteArray()
                method == "DELETE" -> { deleted += path; 404 to ByteArray(0) }
                else -> 500 to ByteArray(0)
            }
        }
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { c ->
                    val input = c.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return@use; head.append(b.toChar()) }
                    val (method, path) = head.lines().first().split(' ')
                    val n = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    val body = ByteArray(n).also { var at = 0; while (at < n) at += input.read(it, at, n - at) }.decodeToString()
                    val (code, out) = answer(method, path.removePrefix("/api/v1"), body)
                    c.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
                }
            }
        }
        try {
            val s = Session(JSONObject().put("server", "http://127.0.0.1:${server.localPort}").put("key", "bok_x").toString())
            val link = Link(service = "bookorbit", document = "d", externalId = "7")
            val got = BookOrbitTracker.bookmarks(s, link)
            // All four are listed: one with no place must never look deleted.
            assertEquals(listOf("1", "2", "4", "5"), got.map { it.id })
            assertEquals(listOf("/body/DocFragment[2]/body/div[1]/p[2]/text()[1].4", "", "", ""), got.map { it.xpath })
            assertEquals("99", BookOrbitTracker.addBookmark(s, link, "/body/DocFragment[2]/body/div/p[2]/text().4", "Here"))
            val sent = JSONObject(posted.single())
            assertEquals("epubcfi(/6/4!/4/2/4/1:5)", sent.getString("cfi")); assertEquals(3, sent.getInt("bookFileId")); assertEquals("Here", sent.getString("title"))
            assertThrows(SkipException::class.java) { BookOrbitTracker.addBookmark(s, link, "/body/DocFragment[9]/body/p[1]", null) }
            BookOrbitTracker.deleteBookmark(s, link, "1")
            assertEquals(listOf("/books/7/bookmarks/1"), deleted)
            status = 500
            assertTrue(runCatching { BookOrbitTracker.bookmarks(s, link) }.isFailure)
        } finally { server.close() }
    }
}
