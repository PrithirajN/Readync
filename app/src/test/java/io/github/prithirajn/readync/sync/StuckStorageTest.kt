package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Account
import io.github.prithirajn.readync.source.KoHighlightsClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket

/**
 * His friend's case (11 Dec): Koofr kept giving a file's old date, size and tag after KOReader
 * rewrote it. A fake WebDAV server that does just that: the usual read skips the file, a full read
 * gets the new place.
 */
class StuckStorageTest {
    private lateinit var server: ServerSocket
    @Volatile private var place = """{"KindlePaperWhite3":{"timestamp":"2026-12-10 22:11:50","page":890,"percentage":0.316}}"""
    private val name = "Wind and Truth_ The brand new epic Stormlight e international bestseller - Brandon Sanderson.epub.progress.json"
    private val enc = name.replace(" ", "%20")

    /** A bare HTTP server (the JVM's own isn't on Android's test classpath): one request per connection. */
    @Before fun start() {
        server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { so ->
                    val inp = so.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val first = inp.readLine() ?: return@use
                    var len = 0
                    while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break; if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toInt() }
                    repeat(len) { inp.read() }
                    val propfind = first.startsWith("PROPFIND")
                    // The same date, size and tag whatever the file holds.
                    val body = (if (propfind) """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">
                        <D:response><D:href>/dav/AnnotationSync/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>
                        <D:response><D:href>/dav/AnnotationSync/$enc</D:href><D:propstat><D:prop><D:resourcetype/><D:getlastmodified>Wed, 10 Dec 2026 16:41:50 GMT</D:getlastmodified><D:getcontentlength>120</D:getcontentlength><D:getetag>"same"</D:getetag></D:prop></D:propstat></D:response>
                        </D:multistatus>""" else place).toByteArray()
                    val head = "HTTP/1.1 ${if (propfind) "207 Multi-Status" else "200 OK"}\r\nContent-Type: ${if (propfind) "application/xml" else "application/json"}\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    so.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() = server.close()

    @Test fun aFullReadCatchesWhatTheStorageHid() {
        val client = KoHighlightsClient(Account("http://127.0.0.1:${server.localPort}/dav", "u", "p"))
        val stamps = HashMap<String, String>()
        val first = ArrayList<io.github.prithirajn.readync.source.KoPosition>()
        client.files(listOf("/AnnotationSync"), emptyMap(), stamps, first)
        assertEquals(0.316, first.single().percentage, 1e-6)

        // KOReader rewrites the file; the server's date, size and tag stay as they were.
        place = """{"KindlePaperWhite3":{"timestamp":"2026-12-11 21:18:03","page":1040,"percentage":0.36931818181818}}"""

        // The 20 newest place files are read every time anyway.
        val usual = ArrayList<io.github.prithirajn.readync.source.KoPosition>()
        client.files(listOf("/AnnotationSync"), HashMap(stamps), HashMap(), usual)
        assertEquals(0.369, usual.single().percentage, 0.001)

        // A full read (every 6 h, or Check now) reads it whatever the stamps say.
        val full = ArrayList<io.github.prithirajn.readync.source.KoPosition>()
        val after = HashMap<String, String>()
        client.files(listOf("/AnnotationSync"), emptyMap(), after, full)
        assertEquals(0.369, full.single().percentage, 0.001)
        // Its stamp is the one that hid the change: what the sync compares to say so.
        assertTrue(after.values.single() == stamps.values.single())
    }
}
