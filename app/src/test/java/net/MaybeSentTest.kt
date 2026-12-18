package io.github.prithirajn.readync.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class MaybeSentTest {
    @Test fun lostAnswerToAPostMaySaySent() {
        val server = ServerSocket(0)
        thread {
            server.accept().use { s ->
                // Read the whole request, then hang up without answering.
                val inp = s.getInputStream().bufferedReader()
                var len = 0
                while (true) {
                    val line = inp.readLine() ?: break
                    if (line.startsWith("Content-Length:", true)) len = line.substringAfter(':').trim().toInt()
                    if (line.isEmpty()) break
                }
                repeat(len) { inp.read() }
            }
        }
        try {
            Http.request("POST", "http://127.0.0.1:${server.localPort}/x", body = "a=1", timeoutMs = 5_000)
            fail("no answer should fail")
        } catch (e: NetworkException) {
            assertTrue(e.maybeSent)
        } finally { server.close() }
    }

    @Test fun neverLeftSaysNotSent() {
        val port = ServerSocket(0).use { it.localPort }
        try {
            Http.request("POST", "http://127.0.0.1:$port/x", body = "a=1", timeoutMs = 3_000)
            fail("refused should fail")
        } catch (e: NetworkException) {
            assertFalse(e.maybeSent)
        }
    }
}
