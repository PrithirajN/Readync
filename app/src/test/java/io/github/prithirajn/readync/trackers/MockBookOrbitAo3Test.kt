package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.PostBooks
import io.github.prithirajn.readync.source.WebNovels
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A mock BookOrbit server and a mock AO3, shaped as BookOrbit's source (github.com/bookorbit/bookorbit:
 * dashboard scrollers, POST /books/query, GET /books/{id}/annotations) and an AO3 work page say.
 * Checks 4.98.3 (every shelved book), 4.99.0 (highlights in) and the AO3 link shared to the app.
 */
class MockBookOrbitAo3Test {
    private lateinit var server: ServerSocket
    private val seen = CopyOnWriteArrayList<String>()
    @Volatile private var queryWorks = true
    private val port get() = server.localPort

    private fun route(method: String, path: String, body: String): Pair<Int, String> = when {
        path.startsWith("/api/v1/dashboard/scrollers/continue-reading") -> 200 to """{"books":[
            {"id":1,"title":"Boyfriend Auditions","authors":["TwentyFirstCenturyJane"],"readingProgress":87.3,"readStatus":{"status":"reading","startedAt":"2026-12-10T19:00:00Z"}}]}"""
        path.startsWith("/api/v1/dashboard/scrollers/continue-listening") -> 404 to "{}"
        method == "POST" && path == "/api/v1/books/query" ->
            if (!queryWorks) 404 to """{"message":"Cannot POST"}""" else 200 to """{"items":[
            {"id":1,"title":"Boyfriend Auditions","authors":["TwentyFirstCenturyJane"],"readingProgress":87.3,"readStatus":{"status":"reading"}},
            {"id":2,"title":"All Hail the Underdogs","authors":["E.L. Massey"],"pageCount":389,"readingProgress":100,
              "readStatus":{"status":"read","startedAt":"2026-12-02T10:00:00Z","finishedAt":"2026-12-09T21:00:00Z","updatedAt":"2026-12-09T21:00:00Z"}},
            {"id":3,"title":"The Well-Educated Mind","authors":["Susan Wise Bauer"],"readingProgress":5.9,"readStatus":{"status":"on_hold"}}
            ],"total":3,"page":0,"size":200}"""
        path == "/api/v1/books/2/annotations" -> 200 to """[
            {"id":11,"bookId":2,"text":"Hockey is a team sport.","note":"so true","chapterTitle":"Chapter 4","chapterIndex":4,"highlightedAt":"2026-12-05T20:15:00Z","createdAt":"2026-12-05T20:15:01Z","origin":"web"},
            {"id":12,"bookId":2,"text":"","note":"a note on a page","chapterTitle":null,"createdAt":"2026-12-06T08:00:00Z","origin":"web"}]"""
        path.startsWith("/works/12345") -> 200 to """<html><body>
            <dl class="work meta group"><dt class="status">Completed:</dt><dd class="status">2026-11-30</dd>
            <dd class="fandom tags"><ul><li><a class="tag" href="/tags/Hockey%20RPF/works">Hockey RPF</a></li></ul></dd>
            <dd class="language">English</dd><dd class="words">152,340</dd><dd class="chapters">28/28</dd></dl>
            <h2 class="title heading">Boyfriend Auditions</h2>
            <h3 class="byline heading"><a rel="author" href="/users/TwentyFirstCenturyJane/pseuds/TwentyFirstCenturyJane">TwentyFirstCenturyJane</a></h3>
            <div class="summary module"><h3 class="heading">Summary:</h3><blockquote class="userstuff"><p>A fake dating story.</p></blockquote></div>
            </body></html>"""
        else -> 404 to "{}"
    }

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { so ->
                    val inp = so.getInputStream().bufferedReader(Charsets.UTF_8)
                    val first = inp.readLine() ?: return@use
                    var len = 0
                    var key: String? = null
                    while (true) {
                        val h = inp.readLine() ?: break
                        if (h.isEmpty()) break
                        val lower = h.lowercase()
                        if (lower.startsWith("content-length:")) len = h.substringAfter(':').trim().toInt()
                        if (lower.startsWith("x-api-key:")) key = h.substringAfter(':').trim()
                    }
                    val buf = CharArray(len); var got = 0
                    while (got < len) { val n = inp.read(buf, got, len - got); if (n < 0) break; got += n }
                    val (method, path) = first.split(' ').let { it[0] to it[1] }
                    val body = String(buf, 0, got)
                    seen += "$method $path key=$key body=$body"
                    val (code, out) = route(method, path, body)
                    val bytes = out.toByteArray()
                    val type = if (out.trimStart().startsWith("<")) "text/html" else "application/json"
                    so.getOutputStream().apply {
                        write("HTTP/1.1 $code X\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes); flush()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() { server.close(); WebNovels.ao3 = "https://archiveofourown.org" }

    private fun session() = Session(JSONObject().put("server", "http://127.0.0.1:$port").put("key", "bok_test").put("user", "me").toString())

    @Test fun everyShelvedBookComesIn() {
        val books = BookOrbitTracker.library(session())
        assertEquals(listOf("1", "2", "3"), books.map { it.id }.sorted())
        val byId = books.associateBy { it.id }
        assertEquals(ReadStatus.READING, byId["1"]!!.status)
        assertEquals(0.873, byId["1"]!!.fraction!!, 0.001)
        assertEquals(ReadStatus.FINISHED, byId["2"]!!.status)
        assertEquals(389, byId["2"]!!.pageCount)
        assertNotNull(byId["2"]!!.startedAt)
        assertTrue(byId["2"]!!.finishedAt!! > byId["2"]!!.startedAt!!)
        assertEquals(ReadStatus.PAUSED, byId["3"]!!.status)
        val q = seen.first { it.startsWith("POST /api/v1/books/query") }
        assertTrue(q, "key=bok_test" in q)
        val sent = JSONObject(q.substringAfter("body="))
        val rule = sent.getJSONObject("filter").getJSONArray("rules").getJSONObject(0)
        assertEquals("readStatus", rule.getString("field"))
        assertEquals("includesAny", rule.getString("operator"))
        assertTrue(rule.getJSONArray("value").toString().contains("on_hold"))
        assertEquals(200, sent.getJSONObject("pagination").getInt("size"))
    }

    @Test fun olderServerKeepsTheDashboard() {
        queryWorks = false
        val books = BookOrbitTracker.library(session())
        assertEquals(listOf("1"), books.map { it.id })
    }

    @Test fun highlightsComeIn() {
        val link = Link(BookOrbitTracker.id, "bookorbit:2", "2")
        val clips = BookOrbitTracker.highlights(session(), link)
        assertEquals(1, clips.size)
        val c = clips[0]
        assertEquals("bookorbit:11", c.id)
        assertEquals("Hockey is a team sport.", c.text)
        assertEquals("so true", c.note)
        assertEquals("Chapter 4", c.chapter)
        assertEquals(1796501700L, c.createdAt) // 2026-12-05T20:15:00Z
        assertTrue(seen.any { it.startsWith("GET /api/v1/books/2/annotations") && "key=bok_test" in it })
    }

    @Test fun ao3LinkSharedBecomesABook() {
        // What a browser shares: the page's title and its address.
        val shared = "Boyfriend Auditions - TwentyFirstCenturyJane - Hockey RPF [Archive of Our Own] https://archiveofourown.org/works/12345/chapters/99887766#workskin"
        val link = PostBooks.linkIn(shared)!!
        assertEquals("https://archiveofourown.org/works/12345", WebNovels.canonical(link))
        WebNovels.ao3 = "http://127.0.0.1:$port"
        val d = WebNovels.fetch(link)!!
        assertEquals("Boyfriend Auditions", d.title)
        assertEquals(listOf("TwentyFirstCenturyJane"), d.authors)
        val w = d.web!!
        assertEquals("AO3", w.site)
        assertEquals(28, w.chapters)
        assertEquals("Completed", w.status)
        assertTrue(seen.any { it.startsWith("GET /works/12345?view_adult=true") })
    }
}
