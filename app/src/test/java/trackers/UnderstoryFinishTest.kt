package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A stand-in Understory where "finished" only posts to the feed, as the real one does: the book has to be moved. */
class UnderstoryFinishTest {
    private val server = ServerSocket(0)
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var shelf = "currently_reading"
    @Volatile private var finishAnswer = 200
    @Volatile private var finishMoves = false
    @Volatile private var moves = true
    private val listIds = mapOf("1" to "want_to_read", "2" to "currently_reading", "3" to "finished_reading", "4" to "dnf")
    private val posts get() = asked.count { it.contains("finished_reading") }

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { c ->
                    val inp = c.getInputStream().bufferedReader()
                    val line = inp.readLine() ?: return@use
                    val head = generateSequence { inp.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                    val n = head.firstOrNull { it.startsWith("Content-Length", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                    val body = CharArray(n).also { var at = 0; while (at < n) { val k = inp.read(it, at, n - at); if (k < 0) break; at += k } }.concatToString()
                    asked += line.substringBeforeLast(' ')
                    var code = 200
                    val answer = when {
                        "membership" in line -> """{"memberships":[{"list_type":"$shelf","entry_id":77}]}"""
                        "/user/" in line -> """{"lists":[${listIds.entries.joinToString(",") { """{"id":${it.key},"list_type":"${it.value}"}""" }}]}"""
                        "finished_reading" in line -> { code = finishAnswer; if (finishMoves) shelf = "finished_reading"; "{}" }
                        "/move" in line -> { if (moves) shelf = listIds.getValue(JSONObject(body).get("target_list_id").toString()); "{}" }
                        else -> "{}"
                    }.toByteArray()
                    c.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(answer); flush() }
                }
            }
        }
    }

    @After fun stop() = server.close()

    private val session = Session(JSONObject().put("token", "t").put("user", "9").put("api", "http://127.0.0.1:${server.localPort}").toString())
    private val link = Link("understory", "doc", "B0TEST")
    private fun finish(l: Link = link) = UnderstoryTracker.setStatus(session, l, ReadStatus.FINISHED)

    @Test fun aFinishedBookIsMovedAndPostedOnce() {
        finish()
        assertEquals("finished_reading", shelf); assertEquals(1, posts)
        assertEquals(ReadStatus.FINISHED, UnderstoryTracker.state(session, link).status)
        finish(); assertEquals(1, posts)
    }

    @Test fun oneStuckFromAnEarlierVersionIsOnlyMoved() {
        finish(link.copy(lastStatus = ReadStatus.FINISHED))
        assertEquals("finished_reading", shelf); assertEquals(0, posts)
    }

    @Test fun notMovedIsSaidAndNeverPostedAgain() {
        moves = false
        repeat(3) { try { finish(); fail() } catch (e: Exception) { assertTrue(e.message!!.contains("currently reading")) } }
        assertEquals(1, posts)
        moves = true; finish(); assertEquals("finished_reading", shelf); assertEquals(1, posts)
    }

    @Test fun anUnsureAnswerIsNotSentTwiceButARefusalIs() {
        finishAnswer = 500; runCatching { finish() }
        finishAnswer = 200; finish(); assertEquals(1, posts); assertEquals("finished_reading", shelf)
        shelf = "currently_reading"; session.put("finishSaid", null)
        finishAnswer = 400; runCatching { finish() }
        finishAnswer = 200; finish(); assertEquals(3, posts)
    }

    @Test fun ifUnderstoryMovesItItselfNothingElseIsSent() {
        finishMoves = true; finish()
        assertEquals(1, posts); assertTrue(asked.none { "/move" in it })
    }

    @Test fun readAgainIsANewFinish() {
        finish(); UnderstoryTracker.setStatus(session, link, ReadStatus.READING)
        assertEquals("currently_reading", shelf)
        finish(link.copy(lastStatus = ReadStatus.READING)); assertEquals(2, posts)
    }
}
