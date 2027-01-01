package io.github.prithirajn.readync.source

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.Base64

/**
 * Send to Readync (13 Dec): a sample Mihon backup, read and sealed by the web app's own code
 * (send/mihon.js, run in Node with the key 0x07 × 32), opened here and checked against Readync's
 * reading of the same backup.
 */
class MihonSendTest {
    private val backup = Base64.getDecoder().decode("H4sIALWxHWsC/+PazMQx+9PiH7d/NRytEuLSL8ksyUnVT0xKluJxzkjMzCtOLFfwTczTEghJLCkuzc5UcCvNyszNL8n34s8oKSkottLXr9BP1ssqSG9ilOZi1U/O0DcU4gRqLShJLVIwVGA0YPBlYGiwh8saIWSNoLIMDnBZY4SsMVTWASFrgpA1UWAw4AGZjJA1RciaAmVBehcAZeW52MF69UyFuOG69WAqJjhMYuThYFrAtmkXmynIsgVsjIfY+KCuEWh4sn7NMhO4gIlAw8HudctMuH4xclQLcesn5+dmJusXJ6YnSrEEA0mQW9jBfGAosINEFJRRwwAqawSTRQ0DqKwxTBY1DKCyJjBZE5jJyLKmMFlTqOwCZFkzmKwZVPYAsqw5TNYcGjoPHA6xCcD1CjQsa78D9LwZB6sQu35pXlFqYooUj19qGTBE/QtS81JTmhiluFj0S1GTAAPU+0L8XLzB+bmpCsmJJanp+UWVAN/iX9R8AgAA")
    private val sealed = "rdy1:JFgYM0sq3BmkMRnFAIJRjrJ9rZReNPyRjnAS2aVBD3M3HquWgfPx++1bmti/I8D9TLwliEMJIhT4ZINyMt30vlo00U6rzYtsOu2eLl10CDXWBfKTyHcoGTkdI6kNN8pC/IzKKfHjrmt0N+xayY5M48DoKCOIZQ1dH2DeljlhTXplNU2TQo8IeP1qKpSWEb/1EmJa5a1/0hV60eRAmB8F5bxpM+wF9QWkDWu7sXlm0JSJe42YSUCUPZa8cgZwQSjw8DF68OCXRI5hHv/BgwEpPuwpYDGrHkF3a/psy2zo1+aHQDom3p6qD5uF8p9RKPBB0GmiGTAa+nMtrAna3/wh1U1x+BAisU3isAK92fIiWUCwfXKF+Kxgx46Y93WRf6UwM/UQGwUGY9ymJATg2jVplB7jk1TQ7DM1KsvQm/BzF/j1J+xGw4g5auGjRw=="
    private val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })

    @Test fun opensWhatTheWebAppSealed() {
        val sent = MihonSend.series(MihonSend.open(sealed, key))
        val here = MihonBackup.parse(backup)
        // Only series with something read are sent; only the chapters started.
        assertEquals(listOf("Chainsaw Man", "Saga"), sent.map { it.title })
        for (s in sent) {
            val h = here.first { it.key == s.key }
            assertEquals(h.source, s.source)
            assertEquals(h.author, s.author)
            assertEquals(h.anilistId, s.anilistId)
            val started = h.chapters.filter { it.read || it.lastPage > 0 || it.readAt != null }
            assertEquals(started.map { it.url }, s.chapters.map { it.url })
            assertEquals(started.map { it.read }, s.chapters.map { it.read })
            assertEquals(started.map { it.lastPage }, s.chapters.map { it.lastPage })
            assertEquals(started.map { it.readAt }, s.chapters.map { it.readAt })
            assertEquals(started.map { it.number }, s.chapters.map { it.number })
        }
        // A source id past 2^53 survives the trip through JavaScript.
        assertEquals(8829874235981232411L, sent[0].source)
    }

    @Test fun wrongKeyOrJunkIsRefused() {
        val other = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 9 })
        assertTrue(runCatching { MihonSend.open(sealed, other) }.isFailure)
        assertTrue(runCatching { MihonSend.open("hello", key) }.isFailure)
    }

    @Test fun twoDevicesMerge() {
        val a = MihonBackup.Series(1, "/s", "S", null, null, true, listOf(
            MihonBackup.Chapter("/1", "Ch 1", 1.0, true, 0, 100), MihonBackup.Chapter("/2", "Ch 2", 2.0, false, 5, 200),
        ), emptyList())
        val b = a.copy(chapters = listOf(MihonBackup.Chapter("/2", "Ch 2", 2.0, true, 0, 300), MihonBackup.Chapter("/3", "Ch 3", 3.0, false, 4, 310)))
        val other = a.copy(url = "/other", title = "Other")
        val m = MihonSend.merge(listOf(a), listOf(b, other))
        assertEquals(2, m.size)
        val s = m.first { it.url == "/s" }
        assertEquals(listOf("/1", "/2", "/3"), s.chapters.map { it.url })
        val two = s.chapters[1]
        assertTrue(two.read); assertEquals(5, two.lastPage); assertEquals(300L, two.readAt)
    }

    @Test fun pairingLinkKeepsTheKeyAfterTheHash() {
        val (t, k) = MihonSend.newPair()
        assertTrue(t.startsWith("rdy-") && t.length in 20..40)
        assertEquals(43, k.length)
        val l = MihonSend.link(t, k)
        assertTrue(l.startsWith("https://readync.github.io/send/#t=$t&k=$k"))
    }

    /** A stand-in for ntfy (a bare server: the JVM's own isn't on Android's test classpath). */
    @Test fun picksUpTheNewestFromTheRelay() {
        val server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${server.localPort}"
        var lastSince: String? = null
        Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { so ->
                    val inp = so.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val first = inp.readLine() ?: return@use
                    while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break }
                    val path = first.split(" ")[1]
                    val body = if (path.startsWith("/file/")) sealed else {
                        lastSince = path.substringAfter("since=")
                        if (lastSince == "m2") "" else listOf(
                            JSONObject().put("id", "m1").put("time", 100).put("event", "message").put("topic", "rdy-test").put("message", "not ours"),
                            JSONObject().put("id", "m2").put("time", 200).put("event", "message").put("topic", "rdy-test").put("message", "You received a file: attachment.txt")
                                .put("attachment", JSONObject().put("name", "attachment.txt").put("url", "$base/file/m2.txt")),
                            JSONObject().put("id", "k").put("time", 300).put("event", "keepalive").put("topic", "rdy-test"),
                        ).joinToString("\n")
                    }.toByteArray()
                    val head = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    so.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
        try {
            val got = MihonSend.check("rdy-test", key, null, base)
            assertNotNull(got)
            assertEquals("m2", got!!.id)
            assertEquals("all", lastSince)
            assertEquals(2, MihonSend.series(got.json).size)
            assertNull(MihonSend.check("rdy-test", key, "m2", base))
        } finally { server.close() }
    }

    /** 30 Dec: a finished book saved and sent, then "Send newest now" sent the older automatic backup after it. */
    @Test fun anOlderBackupSentLaterDoesNotWin() {
        fun sent(at: Long, made: Long?, vararg readAt: Long, from: String = "Tablet") = JSONObject().put("at", at).put("from", from).also { o -> made?.let { o.put("b", it) } }
            .put("s", org.json.JSONArray().put(JSONObject().put("t", "Sand Land").put("ch", org.json.JSONArray(readAt.map { org.json.JSONArray(listOf("/$it", "Ch", 1, 1, 0, it)) }))))
        val finished = sent(1000, null, 10, 20, 30); val auto = sent(2000, 500, 10, 20)
        assertTrue(MihonSend.older(auto, finished)); assertTrue(!MihonSend.older(finished, auto))
        // Read marks put on by hand don't change when anything was read: then the backup's own time says.
        assertTrue(MihonSend.older(sent(3000, 400, 10), sent(900, 800, 10)))
        assertTrue(!MihonSend.older(auto, null))
        // Another device's is its own.
        assertTrue(!MihonSend.older(sent(2000, 500, 10, from = "Phone"), finished))
    }
}
