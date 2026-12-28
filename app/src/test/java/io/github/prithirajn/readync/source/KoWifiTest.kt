package io.github.prithirajn.readync.source

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket

/** KOReader over Wi-Fi: its XMNote export and its WebDAV, as KOReader's own code sends them. */
class KoWifiTest {
    private val utc = java.util.TimeZone.getTimeZone("UTC")

    // Shaped as plugins/exporter.koplugin/target/xmnote.lua builds it.
    private fun export() = JSONObject()
        .put("title", "Good Spirits").put("author", "B.K. Borison").put("type", 1).put("locationUnit", 1)
        .put("readingStatus", 3).put("readingStatusChangedDate", 1_798_000_000L).put("source", "KOReader")
        .put("entries", JSONArray()
            .put(JSONObject().put("text", "Cats can always tell when there is a \"ghost\".").put("note", "Yes, yes they can.").put("chapter", "Chapter Four").put("time", 1_797_900_000L).put("page", 42))
            .put(JSONObject().put("text", "No. Yes.\nI knit.").put("note", "").put("chapter", "Chapter Seven").put("time", 1_797_950_000L).put("page", 77)))
        .put("fuzzyReadingDurations", JSONArray()
            .put(JSONObject().put("date", 1_797_900_000_000L).put("durationSeconds", 1800).put("position", 50))
            .put(JSONObject().put("date", 1_797_990_000_000L).put("durationSeconds", 600).put("position", 80)))

    @Test fun exportBecomesSettingsFile() {
        val b = KoWifi.book(export(), utc)!!
        assertEquals(2, b.entries)
        assertEquals(3, b.status)
        assertEquals(2, b.days.size)
        val f = KoSidecar.parse("wifi:x", b.sidecar)!!
        assertEquals("Good Spirits", f.title)
        assertEquals("B.K. Borison", f.author)
        assertEquals(2, f.annotations.size)
        assertEquals("Cats can always tell when there is a \"ghost\".", f.annotations[0].text)
        assertEquals("Yes, yes they can.", f.annotations[0].note)
        assertEquals("Chapter Four", f.annotations[0].chapter)
        assertEquals(42, f.annotations[0].pageno)
        assertEquals("No. Yes.\nI knit.", f.annotations[1].text)
        assertTrue("each highlight its own key", f.annotations[0].key != f.annotations[1].key)
        // Finished: at the end.
        assertEquals(1.0, KoSidecar.position("wifi:x", b.sidecar, 1_798_000_000_000L)!!.percentage, 0.0)
    }

    @Test fun jsonExportAddsStyleAndPlace() {
        val ex = JSONObject().put("title", "Good Spirits").put("author", "B.K. Borison").put("number_of_pages", 352)
            .put("entries", JSONArray()
                .put(JSONObject().put("sort", "highlight").put("text", "Cats can always tell when there is a \"ghost\".").put("note", "Yes, yes they can.").put("time", 1_797_900_000L).put("page", 42)
                    .put("drawer", "underscore").put("color", "red").put("pn_xp", "/body/DocFragment[4]/body/p[3]/text().0"))
                .put(JSONObject().put("sort", "highlight").put("text", "Only in the Json one.").put("time", 1_797_960_000L).put("page", 90).put("drawer", "lighten").put("color", "green")))
        val many = JSONObject().put("documents", JSONArray().put(ex))
        assertEquals(1, KoWifi.exportDocs(many.toString()).size)
        assertEquals(1, KoWifi.exportDocs(ex.toString()).size)
        val f = KoSidecar.parse("wifi:x", KoWifi.combined(export(), ex, utc))!!
        assertEquals(3, f.annotations.size)
        val cats = f.annotations.first { it.text.startsWith("Cats") }
        assertEquals("underscore", cats.drawer)
        assertEquals("red", cats.color)
        assertEquals(3, cats.spine)
        assertEquals(352, f.pages)
        assertEquals(KoWifi.keyOf("Good Spirits", "B.K. Borison"), KoWifi.keyOf(" good spirits", "b.k. borison "))
    }

    private fun request(port: Int, raw: String, body: ByteArray = ByteArray(0)): Pair<Int, String> {
        Socket("127.0.0.1", port).use { s ->
            s.getOutputStream().write(raw.toByteArray()); s.getOutputStream().write(body); s.getOutputStream().flush()
            s.shutdownOutput()
            val text = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            return text.substringAfter(' ').take(3).toInt() to text
        }
    }

    @Test fun serverTakesExportAndWebDav() {
        val root = java.nio.file.Files.createTempDirectory("dav").toFile()
        val books = ArrayList<KoWifi.Book>()
        val files = ArrayList<String>()
        val server = KoWifi.Server(root, null, { books += it }, { p, _ -> files += p }, port = 0, bind = java.net.InetAddress.getLoopbackAddress())
        val port = server.start()
        try {
            // XMNote export
            val body = export().toString().toByteArray()
            val (code, text) = request(port, "POST /send HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n", body)
            assertEquals(200, code)
            assertTrue(text.contains("\"code\":200"))
            assertEquals(1, books.size)

            // Statistics Cloud sync: folder list, first GET (404), PUT, GET with ETag, stale If-Match.
            assertEquals(207, request(port, "PROPFIND / HTTP/1.1\r\nDepth: 1\r\nConnection: close\r\n\r\n").first)
            assertEquals(201, request(port, "MKCOL /koreader HTTP/1.1\r\nConnection: close\r\n\r\n").first)
            assertEquals(404, request(port, "GET /koreader/statistics.sqlite3 HTTP/1.1\r\nConnection: close\r\n\r\n").first)
            val db = "SQLite format 3\u0000 pretend".toByteArray()
            assertEquals(201, request(port, "PUT /koreader/statistics.sqlite3 HTTP/1.1\r\nContent-Length: ${db.size}\r\nConnection: close\r\n\r\n", db).first)
            assertEquals(listOf("koreader/statistics.sqlite3"), files)
            val (g, got) = request(port, "GET /koreader/statistics.sqlite3 HTTP/1.1\r\nConnection: close\r\n\r\n")
            assertEquals(200, g)
            val etag = got.lines().first { it.startsWith("ETag:") }.substringAfter(':').trim()
            assertEquals(201, request(port, "PUT /koreader/statistics.sqlite3 HTTP/1.1\r\nIf-Match: $etag\r\nContent-Length: ${db.size}\r\nConnection: close\r\n\r\n", db).first)
            assertEquals(412, request(port, "PUT /koreader/statistics.sqlite3 HTTP/1.1\r\nIf-Match: \"stale\"\r\nContent-Length: ${db.size}\r\nConnection: close\r\n\r\n", db).first)
            // The folder lists the file the way KOReader's listFolder reads it (no collection, a length).
            val (_, list) = request(port, "PROPFIND /koreader HTTP/1.1\r\nDepth: 1\r\nConnection: close\r\n\r\n")
            assertTrue(list.contains("<d:href>/koreader/statistics.sqlite3</d:href>"))
            assertTrue(list.contains("<d:resourcetype/>"))
            // Chunked bodies too.
            assertEquals(201, request(port, "PUT /koreader/a.txt HTTP/1.1\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n3\r\nabc\r\n0\r\n\r\n").first)
            assertEquals("abc", File(root, "koreader/a.txt").readText())
            // Nothing outside the folder.
            assertEquals(403, request(port, "GET /../x HTTP/1.1\r\nConnection: close\r\n\r\n").first)
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }

    @Test fun passwordAskedOfWebDavOnly() {
        val root = java.nio.file.Files.createTempDirectory("dav").toFile()
        val server = KoWifi.Server(root, "pw", {}, { _, _ -> }, port = 0, bind = java.net.InetAddress.getLoopbackAddress())
        val port = server.start()
        try {
            assertEquals(401, request(port, "PROPFIND / HTTP/1.1\r\nConnection: close\r\n\r\n").first)
            val auth = java.util.Base64.getEncoder().encodeToString("anyone:pw".toByteArray())
            assertEquals(207, request(port, "PROPFIND / HTTP/1.1\r\nAuthorization: Basic $auth\r\nConnection: close\r\n\r\n").first)
            val body = export().toString().toByteArray()
            assertEquals(200, request(port, "POST /send HTTP/1.1\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n", body).first)
        } finally {
            server.stop()
            root.deleteRecursively()
        }
    }
}
