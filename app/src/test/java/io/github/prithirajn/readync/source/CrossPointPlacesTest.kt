package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Account
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files

/**
 * A book's file replaced on the reader starts again from the beginning; "Move it back" sends the
 * place Readync kept with the reader's own exact XPointer for it.
 */
class CrossPointPlacesTest {
    private val doc = "ba7eb910213feb3f998407ab50596ea3"
    private val at42 = "/body/DocFragment[16]/body/p[24]/text().12"

    private fun <T> withDir(block: () -> T): T {
        val dir = Files.createTempDirectory("cp-places").toFile()
        try { CrossPointPlaces.dir = dir; CrossPointPlaces.forget(); return block() }
        finally { CrossPointPlaces.dir = null; CrossPointPlaces.forget(); dir.deleteRecursively() }
    }

    @Test fun theKeptPlaceIsFoundAfterTheReaderStartedAgain() = withDir {
        CrossPointPlaces.remember(listOf(
            Triple(doc, "/body/DocFragment[15]/body/p[3]/text().0", 0.40 to 1000L),
            Triple(doc, at42, 0.42 to 2000L),
            // The replaced file, opened from the beginning.
            Triple(doc, "/body/DocFragment[1]/body/p[1]/text().0", 0.0 to 3000L),
            Triple(doc, "tracker-sync:420000", 0.42 to 2500L),
        ))
        CrossPointPlaces.forget() // as after a restart
        assertEquals(at42, CrossPointPlaces.of(doc, 0.42)?.xpointer)
        assertNull(CrossPointPlaces.of(doc, 0.45))
        assertNull(CrossPointPlaces.of("another", 0.42))
    }

    @Test fun onlyTheLastFewAreKeptForEachBook() = withDir {
        CrossPointPlaces.remember((1..20).map { i -> Triple(doc, "/body/DocFragment[$i]/body/p[1]/text().0", i / 100.0 to i.toLong()) })
        assertNull(CrossPointPlaces.of(doc, 0.05))
        assertEquals("/body/DocFragment[20]/body/p[1]/text().0", CrossPointPlaces.of(doc, 0.20)?.xpointer)
    }

    @Test fun theChangeFeedCarriesThePlaceAndItIsSentBack() {
        val bodies = java.util.concurrent.CopyOnWriteArrayList<String>()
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
                    var len = 0
                    while (true) { val h = line(inp) ?: break; if (h.isEmpty()) break; if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toInt() }
                    val buf = ByteArray(len); var got = 0
                    while (got < len) { val n = inp.read(buf, got, len - got); if (n < 0) break; got += n }
                    val route = first.split(' ')[1].substringBefore('?')
                    val body = when (route) {
                        "/api/v1/progress/changes" -> """{"cursor":5,"more":false,"changes":[{"document":"$doc","percentage":0.42,"timestamp":2000,"device":"CrossPoint","device_id":"crosspoint-reader","progress":"$at42"}]}"""
                        "/api/v1/progress" -> { bodies += String(buf, Charsets.UTF_8); """{"document":"$doc","timestamp":3100}""" }
                        else -> "{}"
                    }.toByteArray()
                    so.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
        try {
            val client = CrossPointClient(Account("http://127.0.0.1:${server.localPort}", "u", "k"))
            assertEquals(at42, client.changes(0, "readync").changes.single().progress)
            client.putProgress(doc, 0.42, 3000, "readync", at42)
            client.putProgress(doc, 0.42, 3000, "readync")
            assertEquals(at42, JSONObject(bodies[0]).getString("progress"))
            assertEquals("tracker-sync:420000", JSONObject(bodies[1]).getString("progress"))
            assertEquals(3000L, JSONObject(bodies[0]).getLong("timestamp"))
        } finally { server.close() }
    }
}
