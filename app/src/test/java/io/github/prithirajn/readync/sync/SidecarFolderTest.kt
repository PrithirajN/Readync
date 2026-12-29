package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Account
import io.github.prithirajn.readync.source.KoHighlightsClient
import io.github.prithirajn.readync.source.KoPosition
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket

/**
 * A Reddit report (14 Dec): books kept in author folders on Koofr, each with KOReader's own .sdr
 * folder beside it, and no plugin files. The sidecars deep in /books are found and read.
 */
class SidecarFolderTest {
    private lateinit var server: ServerSocket
    private val lua = """-- we can read Lua syntax here!
return {
    ["doc_props"] = {
        ["authors"] = "Brandon Sanderson",
        ["title"] = "Mistborn",
    },
    ["doc_pages"] = 640,
    ["partial_md5_checksum"] = "0123456789abcdef0123456789abcdef",
    ["percent_finished"] = 0.25,
    ["annotations"] = {
        [1] = {
            ["datetime"] = "2026-12-13 21:00:00",
            ["pos0"] = "/body/DocFragment[5]/body/p[3]/text().0",
            ["pos1"] = "/body/DocFragment[5]/body/p[3]/text().40",
            ["text"] = "The ash fell from the sky.",
        },
    },
}
"""

    private fun dir(href: String, vararg kids: Pair<String, Boolean>): String =
        """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">""" +
            """<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>""" +
            kids.joinToString("") { (h, folder) ->
                """<D:response><D:href>$h</D:href><D:propstat><D:prop>""" +
                    (if (folder) "<D:resourcetype><D:collection/></D:resourcetype>" else "<D:resourcetype/><D:getlastmodified>Sun, 13 Dec 2026 21:00:00 GMT</D:getlastmodified><D:getcontentlength>500</D:getcontentlength><D:getetag>\"a\"</D:getetag>") +
                    "</D:prop></D:propstat></D:response>"
            } + "</D:multistatus>"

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
                    val path = java.net.URLDecoder.decode(first.split(' ')[1], "UTF-8").trimEnd('/')
                    val propfind = first.startsWith("PROPFIND")
                    val body = if (propfind) when (path) {
                        "/dav" -> dir("/dav/", "/dav/books/" to true)
                        "/dav/books" -> dir("/dav/books/", "/dav/books/Brandon%20Sanderson/" to true)
                        "/dav/books/Brandon Sanderson" -> dir("/dav/books/Brandon%20Sanderson/",
                            "/dav/books/Brandon%20Sanderson/Mistborn.epub" to false, "/dav/books/Brandon%20Sanderson/Mistborn.sdr/" to true)
                        "/dav/books/Brandon Sanderson/Mistborn.sdr" -> dir("/dav/books/Brandon%20Sanderson/Mistborn.sdr/",
                            "/dav/books/Brandon%20Sanderson/Mistborn.sdr/metadata.epub.lua" to false)
                        else -> dir("$path/")
                    } else lua
                    val bytes = body.toByteArray()
                    val head = "HTTP/1.1 ${if (propfind) "207 Multi-Status" else "200 OK"}\r\nContent-Type: ${if (propfind) "application/xml" else "text/plain"}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    so.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun stop() = server.close()

    @Test fun sidecarsInAuthorFoldersAreRead() {
        val client = KoHighlightsClient(Account("http://127.0.0.1:${server.localPort}/dav", "u", "p"))
        assertTrue(KoHighlightsClient.isSidecar("/books/A/Mistborn.sdr/metadata.epub.lua"))
        assertTrue(!KoHighlightsClient.isSidecar("/books/A/Mistborn.sdr/metadata.epub.lua.old"))
        val places = ArrayList<KoPosition>()
        val files = client.files(listOf("/books"), emptyMap(), HashMap(), places)
        val f = files.single()
        assertEquals("Mistborn", f.title); assertEquals("Brandon Sanderson", f.author)
        assertEquals("0123456789abcdef0123456789abcdef", f.documentId)
        assertEquals(1, f.annotations.size)
        assertEquals(0.25, places.single().percentage, 1e-9)
        // Found from the top when no folder is known: the books folder, not the deep .sdr one.
        assertEquals(listOf("/books"), client.findFolders())
    }
}
