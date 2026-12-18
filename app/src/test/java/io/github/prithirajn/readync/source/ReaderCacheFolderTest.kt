package io.github.prithirajn.readync.source

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket

/**
 * CrossPoint firmware from Dec 2026 names a book's cache folder epub_<hash>_<size>_<FAT date-time>
 * and moves an old epub_<hash> folder there when the book is opened.
 */
class ReaderCacheFolderTest {
    private val key = "epub_968179810" // "/Books/Mother of Learning.epub"

    @Test fun picksTheFolderForTheFileAsItIsNow() {
        val names = listOf("epub_1", "${key}_1000_1500000000", "${key}_2048_1600000000", "${key}_2048_1700000000", "epub_9686_2048_1")
        assertEquals("${key}_2048_1700000000", CrossPointDevice.pickCache(key, names, 2048))
        assertEquals("${key}_1000_1500000000", CrossPointDevice.pickCache(key, names, 1000))
    }

    @Test fun oldFirmwareOrNotYetMovedKeepsTheOldName() {
        assertEquals(key, CrossPointDevice.pickCache(key, listOf(key, "${key}_5_5"), 2048))
        assertEquals(key, CrossPointDevice.pickCache(key, listOf("epub_1"), 2048))
        assertEquals(key, CrossPointDevice.pickCache(key, emptyList(), null))
    }

    @Test fun sizeUnknownTakesTheNewestNewFolder() {
        assertEquals("${key}_9_300", CrossPointDevice.pickCache(key, listOf("${key}_9_200", "${key}_9_300", "${key}x_9_999"), null))
    }

    /** A reader on new firmware, replacing a book: the place is read from the new folder and put back under the old name. */
    @Test fun sendBookCarriesThePlaceAcrossTheRename() {
        val place = byteArrayOf(3, 0, 7, 0, 40, 0)
        val uploads = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        fun line(i: InputStream): String? {
            val b = StringBuilder()
            while (true) { val c = i.read(); if (c < 0) return if (b.isEmpty()) null else b.toString(); if (c == '\n'.code) return b.toString().trimEnd('\r'); b.append(c.toChar()) }
        }
        Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { so ->
                    val inp = so.getInputStream()
                    val first = line(inp) ?: return@use
                    var len = 0L
                    while (true) { val h = line(inp) ?: break; if (h.isEmpty()) break; if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toLong() }
                    var left = len; val skip = ByteArray(8192)
                    while (left > 0) { val n = inp.read(skip, 0, minOf(left, 8192L).toInt()); if (n < 0) break; left -= n }
                    val target = first.split(' ')[1]
                    val route = target.substringBefore('?')
                    val path = java.net.URLDecoder.decode(target.substringAfter("path=", "").substringBefore('&'), "UTF-8")
                    val (code, body) = when {
                        route == "/api/files" && path == "/.crosspoint" ->
                            200 to """[{"name":"$key","size":0,"isDirectory":false},{"name":"${key}_2048_1700000000","size":0,"isDirectory":true},{"name":"${key}_10_1","size":0,"isDirectory":true}]""".toByteArray()
                        route == "/api/files" && path == "/Books" ->
                            200 to """[{"name":"Mother of Learning.epub","size":2048,"isDirectory":false}]""".toByteArray()
                        route == "/download" && path == "/.crosspoint/${key}_2048_1700000000/progress.bin" -> 200 to place
                        route == "/upload" -> { uploads += path; 200 to ByteArray(0) }
                        route == "/mkdir" -> 200 to ByteArray(0)
                        else -> 404 to ByteArray(0)
                    }
                    so.getOutputStream().apply {
                        write("HTTP/1.1 $code X\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body); flush()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
        try {
            val host = "127.0.0.1:" + server.localPort
            assertEquals("/.crosspoint/${key}_2048_1700000000", CrossPointDevice.findCacheDir(host, "/Books/Mother of Learning.epub", 2048))
            assertArrayEquals(place, CrossPointDevice.download(host, CrossPointDevice.findCacheDir(host, "/Books/Mother of Learning.epub", CrossPointDevice.sizeOf(host, "/Books/Mother of Learning.epub")) + "/progress.bin"))
            val file = File.createTempFile("mol", ".epub").apply { writeBytes(ByteArray(3000)); deleteOnExit() }
            CrossPointDevice.sendBook(host, file, "/Books/Mother of Learning.epub", "/Books", "Mother of Learning.epub") { _, _ -> }
            assertEquals(listOf("/Books", "/.crosspoint/$key"), uploads.toList())
        } finally { server.close() }
    }
}
