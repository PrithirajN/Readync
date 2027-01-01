package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.*
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.trackers.StoryGraphTracker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Highlights on a tracker that counts pages from entry to entry: none counted twice (30 Dec, his journal). */
class EntryPlaceTest {
    private val now = System.currentTimeMillis() / 1000
    private fun clip(id: String, at: Double?, page: Int? = null) = Clipping(id, "a", "Words of $id, long enough to be a passage.", null, null, now - 50, percent = at, page = page)

    @Test fun neverBehindWhatIsThere() {
        assertEquals(66, EntryPlace.percent(53, 66, 66)); assertEquals(57, EntryPlace.percent(57, 53, 66))
        assertEquals(66, EntryPlace.percent(70, 53, 66)); assertEquals(66, EntryPlace.percent(null, null, 66))
        // Started again: the tracker's old place doesn't push an entry past where you are.
        assertEquals(5, EntryPlace.percent(3, 100, 5))
    }

    @Test fun pagesOfTheTrackersEdition() {
        val c = clip("x", 93 / 176.0, 93)
        assertEquals(86, c.pageOf(163)); assertEquals(93, c.pageIn(163))
        assertEquals(86, EntryPlace.page(c, 163, 53)); assertEquals(108, EntryPlace.page(c, 163, 66, 108))
        assertEquals(108, EntryPlace.page(clip("y", 0.659), 163, 66, 108)); assertEquals(null, EntryPlace.page(c, null, 53))
    }

    // ---- a stand-in StoryGraph that counts pages as its journal does ----

    private val server = ServerSocket(0)
    private val oldBase = StoryGraphTracker.BASE
    private val file = File.createTempFile("place", ".json").also { it.delete() }
    private val store = Store(file, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private val total = 163
    private var at = 86
    private val entries = CopyOnWriteArrayList<Pair<Int, String>>()
    private val read = CopyOnWriteArrayList<Int>()

    private fun pageHtml(): String { val p = Math.round(at * 100.0 / total); return """<html><head><meta name="csrf-token" content="tok"></head><body><a href="/profile/me">me</a>
        <button class="edit-progress"><div style="width: $p%"></div></button><input name="read_status[last_reached_pages]" value="$at"><input name="read_status[last_reached_percent]" value="$p"><input name="read_status[book_num_of_pages]" value="$total"></body></html>""" }

    @Before fun start() {
        SyncEngine.BY_HAND_GAP_MS = 0; SyncEngine.BY_HAND_JITTER_MS = 0
        StoryGraphTracker.BASE = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true) { while (!server.isClosed) { val sock = runCatching { server.accept() }.getOrNull() ?: break; sock.use { c ->
            val inp = c.getInputStream()
            fun line(): String { val o = java.io.ByteArrayOutputStream(); while (true) { val k = inp.read(); if (k < 0 || k == 10) break; if (k != 13) o.write(k) }; return o.toString("UTF-8") }
            val first = line().split(' '); if (first.size < 2) return@use
            val head = generateSequence { line().takeIf { it.isNotEmpty() } }.toList(); val len = head.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
            val raw = ByteArray(len); var got = 0; while (got < len) { val k = inp.read(raw, got, len - got); if (k < 0) break; got += k }
            if (first[0] == "POST") {
                val f = String(raw).split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
                val n = (f["progress_number"] ?: f["read_status[progress_number]"])!!.toInt()
                val to = if ((f["progress_type"] ?: f["read_status[progress_type]"]) == "pages") n else Math.round(n / 100.0 * total).toInt()
                if (to > at) read += to - at
                at = to; entries += to to f["note"].orEmpty()
            }
            val out = pageHtml().toByteArray(); c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        } } }
    }
    @After fun stop() { server.close(); StoryGraphTracker.BASE = oldBase; SyncEngine.BY_HAND_GAP_MS = 4_000; SyncEngine.BY_HAND_JITTER_MS = 5_000; file.delete() }

    private fun send(last: Int, clips: List<Clipping>) {
        store.update { it.copy(books = mapOf("a" to Book("a", "The Noodle Shop", "Ann Lee", 0.66, ReadStatus.READING, now, pageCount = 176)), paperClips = clips,
            services = mapOf("storygraph" to ServiceState("storygraph", linked = true, credential = """{"cookies":"_storygraph_session=s; remember_user_token=r"}""", highlights = true)),
            links = Link("storygraph", "a", "11111111-1111-1111-1111-111111111111", lastPercent = last, lastStatus = ReadStatus.READING).let { l -> mapOf(l.key to l) }) }
        SyncEngine(store).pushHighlights()
    }

    @Test fun aQuoteFromFurtherBackCountsNothing() {
        at = 108; send(66, listOf(clip("back", 93 / 176.0)))
        assertEquals(entries.toString(), listOf(108), entries.map { it.first }); assertEquals(0, read.sum())
        // Its own words still say where it is.
        assertTrue(entries.single().second, "53%" in entries.single().second)
    }

    @Test fun quotesAheadAreCountedOnce() {
        at = 86; send(53, listOf(clip("two", 0.62), clip("one", 0.57), clip("old", 0.20)))
        assertEquals(entries.toString(), listOf(86, 93, 101, 108), entries.map { it.first }); assertEquals(22, read.sum()); assertEquals(108, at)
        assertEquals(66, store.snapshot.links.values.single().lastPercent)
    }
}
