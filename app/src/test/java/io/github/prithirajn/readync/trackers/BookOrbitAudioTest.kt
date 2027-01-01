package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.sync.Matcher
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/** BookOrbit's audiobooks, shaped as BookOrbit 3.14's source answers: on their own (1), beside an EPUB (2), with a read-along (3). */
class BookOrbitAudioTest {
    private lateinit var server: ServerSocket
    private val seen = CopyOnWriteArrayList<String>()
    @Volatile private var heard = "null"
    @Volatile private var textAt = "2026-12-20T10:00:00Z"
    @Volatile private var sync = """{"mode":"auto","state":"enabled","unavailableReason":null}"""

    private fun audio(id: Int, d: Int, name: String) = """{"id":$id,"format":"${name.substringAfterLast('.')}","role":"content","filename":"$name","absolutePath":"/b/$name","durationSeconds":$d}"""
    private val epub = """{"id":20,"format":"epub","role":"primary","filename":"b.epub","absolutePath":"/b/b.epub","sizeBytes":1000,"mediaOverlay":{"available":false}}"""

    private fun route(method: String, path: String): Pair<Int, String> = when {
        path.startsWith("/api/v1/books/search") -> 200 to """[
            {"id":1,"title":"Binti","authors":["Nnedi Okorafor"],"formats":["m4b"],"libraryName":"Audiobooks"},
            {"id":2,"title":"Binti","authors":["Nnedi Okorafor"],"formats":["epub"],"libraryName":"Ebooks"},
            {"id":3,"title":"Binti","authors":["Nnedi Okorafor"],"formats":["m4b","epub"],"hasReadAlong":true,"seriesName":"Binti","libraryName":"Audiobooks"},
            {"id":4,"title":"Binti","authors":["Nnedi Okorafor"],"formats":["pdf"]}]"""
        path == "/api/v1/books/1" -> 200 to """{"id":1,"title":"Binti","publishedYear":2015,"seriesName":"Binti","seriesIndex":1,
            "audioMetadata":{"narrators":[{"id":1,"name":"Robin Miles"}],"durationSeconds":9000,"chapters":[{"title":"Chapter 1","startMs":0},{"title":"Chapter 2","startMs":4000000}]},
            "files":[${audio(11, 3000, "01.mp3")},${audio(12, 6000, "02.mp3")}]}"""
        path == "/api/v1/books/2" -> 200 to """{"id":2,"files":[$epub,${audio(21, 10000, "b.m4b")},${audio(22, 10000, "b.mp3")}],"readAloudSync":$sync}"""
        path == "/api/v1/books/3" -> 200 to """{"id":3,"files":[$epub,{"id":30,"format":"epub","filename":"b.readaloud.epub","sizeBytes":9,"mediaOverlay":{"available":true}},${audio(31, 10000, "b.m4b")}],"readAloudSync":$sync}"""
        method == "GET" && path.endsWith("/audio-progress") -> 200 to heard
        method == "PATCH" -> 204 to ""
        path.startsWith("/api/v1/reading-progress") -> 200 to """{"items":[{"fileId":20,"percentage":40,"updatedAt":"$textAt","text":{"cfi":null,"updatedAt":"$textAt"}}],"results":[]}"""
        else -> 404 to "{}"
    }

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                Thread {
                    sock.use { so ->
                        val inp = so.getInputStream().bufferedReader()
                        val first = inp.readLine() ?: return@use
                        var len = 0
                        while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break; if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toInt() }
                        val buf = CharArray(len); var got = 0
                        while (got < len) { val n = inp.read(buf, got, len - got); if (n < 0) break; got += n }
                        val (method, path) = first.split(' ').let { it[0] to it[1] }
                        seen += "$method $path ${String(buf, 0, got)}"
                        val (code, out) = route(method, path)
                        val b = out.toByteArray()
                        so.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\n${if (code == 204) "" else "Content-Length: ${b.size}\r\n"}Connection: close\r\n\r\n".toByteArray()); write(b); flush() }
                    }
                }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() = server.close()

    private fun session() = Session(JSONObject().put("server", "http://127.0.0.1:${server.localPort}").put("key", "bok_t").put("user", "me").toString())
    private fun link(id: String) = Link("bookorbit", "doc$id", id)
    private fun patched() = seen.filter { it.startsWith("PATCH") }.map { JSONObject(it.substringAfter("audio-progress ")) }

    @Test fun searchTellsCopiesApart() {
        val s = session()
        val found = BookOrbitTracker.search(s, "Binti", null)
        assertEquals(listOf("3", "2", "1"), found.map { it.id })
        assertEquals(listOf("Ebook", "Audiobook", "Read-along"), found[0].kinds)
        assertTrue(found[2].audioOnly)
        val one = BookOrbitTracker.describe(s, found)[2]
        assertEquals(2015, one.year); assertEquals("Binti #1", one.series); assertEquals(150, one.minutes); assertEquals("Robin Miles", one.narrator)
        // On its own, an audiobook alone is only matched to a book you listen to.
        assertEquals("3", Matcher.decide("Binti", "Nnedi Okorafor", Matcher.forReading(found, false)).best?.id)
        assertFalse(Matcher.forReading(found, false).any { it.id == "1" })
        assertTrue(Matcher.forReading(found, true).any { it.id == "1" })
    }

    @Test fun anAudiobookAloneTakesAndGivesThePlace() {
        val s = session()
        BookOrbitTracker.pushProgress(s, link("1"), 50, Visibility.PRIVATE)
        val p = patched().single()
        assertEquals(12, p.getInt("currentFileId")); assertEquals(1500.0, p.getDouble("positionSeconds"), 0.2); assertEquals(50.0, p.getDouble("percentage"), 0.01)
        assertFalse(seen.any { it.startsWith("PUT") })
        heard = """{"currentFileId":12,"positionSeconds":3750,"percentage":75,"capturedAt":"2026-12-30T10:00:00Z"}"""
        val at = BookOrbitTracker.position(s, link("1"))!!
        assertEquals(0.75, at.fraction, 0.001)
        assertEquals(ReadStatus.READING, BookOrbitTracker.state(s, link("1")).status)
        BookOrbitTracker.pushProgress(s, link("1"), 100, Visibility.PRIVATE)
        assertEquals(6000.0, patched().last().getDouble("positionSeconds"), 0.1)
    }

    @Test fun besideAnEbookTheNewerPlaceCounts() {
        val s = session()
        // Two formats of one recording are one audiobook.
        heard = """{"currentFileId":21,"positionSeconds":6000,"percentage":60,"capturedAt":"2026-12-30T10:00:00Z"}"""
        assertEquals(0.60, BookOrbitTracker.position(s, link("2"))!!.fraction, 0.001)
        textAt = "2026-12-31T10:00:00Z"
        assertEquals(0.40, BookOrbitTracker.position(s, link("2"))!!.fraction, 0.001)
        // Listened further than read: that place is left.
        BookOrbitTracker.pushProgress(s, link("2"), 45, Visibility.PRIVATE)
        assertTrue(seen.any { it.startsWith("PUT") }); assertTrue(patched().isEmpty())
        BookOrbitTracker.pushProgress(s, link("2"), 70, Visibility.PRIVATE)
        assertEquals(7000.0, patched().single().getDouble("positionSeconds"), 0.2)
        // What was put there from here isn't read back as listening.
        heard = """{"currentFileId":21,"positionSeconds":7000,"percentage":70,"capturedAt":"2027-01-01T10:00:00Z"}"""
        assertEquals(0.40, BookOrbitTracker.position(s, link("2"))!!.fraction, 0.001)
    }

    @Test fun withAReadAlongBookOrbitMovesTheAudiobook() {
        val s = session()
        heard = """{"currentFileId":31,"positionSeconds":6000,"percentage":60,"capturedAt":"2026-12-30T10:00:00Z"}"""
        assertEquals(0.40, BookOrbitTracker.position(s, link("3"))!!.fraction, 0.001)
        BookOrbitTracker.pushProgress(s, link("3"), 70, Visibility.PRIVATE)
        assertTrue(patched().isEmpty())
        assertTrue(BookOrbitTracker.tracks(s, link("3"))!!.linedUp)
    }

    @Test fun aReadAlongOfAnotherRecordingIsDoneFromHere() {
        sync = """{"mode":"auto","state":"unavailable","unavailableReason":null}"""
        BookOrbitTracker.pushProgress(session(), link("3"), 70, Visibility.PRIVATE)
        assertEquals(7000.0, patched().single().getDouble("positionSeconds"), 0.2)
    }

    @Test fun switchedOffInBookOrbitTheAudiobookIsLeftAlone() {
        sync = """{"mode":"disabled","unavailableReason":null}"""
        val s = session()
        heard = """{"currentFileId":21,"positionSeconds":6000,"percentage":60,"capturedAt":"2026-12-30T10:00:00Z"}"""
        assertEquals(0.40, BookOrbitTracker.position(s, link("2"))!!.fraction, 0.001)
        BookOrbitTracker.pushProgress(s, link("2"), 70, Visibility.PRIVATE)
        assertTrue(patched().isEmpty())
        assertNull(BookOrbitTracker.tracks(s, link("2")))
    }
}
