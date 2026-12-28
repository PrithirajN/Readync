import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.sync.HistoryImport
import io.github.prithirajn.readync.trackers.BookOrbitTracker
import io.github.prithirajn.readync.trackers.PageboundTracker
import io.github.prithirajn.readync.trackers.StoryGraphTracker
import java.time.LocalDate
import java.time.ZoneOffset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What came from ShelfSync 1.9.0 and crosspoint-sync on 28 Dec. */
class UpstreamDec28Test {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d)

    @Test fun aBookFinishedHereCountsInItsYear() {
        assertEquals(2026, PageboundTracker.goalYear(false, JSONObject.NULL, day(2026, 12, 28)))
        assertEquals(2025, PageboundTracker.goalYear(false, null, day(2025, 3, 1)))
        // Already finished there: left as it is, in a goal or out of it.
        assertNull(PageboundTracker.goalYear(true, JSONObject.NULL, day(2026, 12, 28)))
        assertEquals(2024, PageboundTracker.goalYear(true, 2024, day(2026, 12, 28)))
    }

    @Test fun aPrivateBooksBarIsRead() {
        val plain = """<button class="edit-progress x"> <div class="b" style="width: 42%"></div></button>"""
        val private = """<button class="btn edit-progress" data-a="1"><svg></svg><span>Private</span><div><div style="width: 37%"></div></div></button><div style="width: 90%"></div>"""
        assertEquals(42, StoryGraphTracker.percentFrom(plain))
        assertEquals(37, StoryGraphTracker.percentFrom(private))
        assertEquals(0, StoryGraphTracker.percentFrom("""<button class="edit-progress">Track</button><div style="width: 90%"></div>"""))
    }

    @Test fun onlyARealReadAlongIsLeftOut() {
        fun f(id: String, overlay: Any?, size: Int, role: String = "other", name: String = "a.epub") = JSONObject()
            .put("id", id).put("sizeBytes", size).put("role", role).put("filename", name).apply { overlay?.let { put("mediaOverlay", it) } }
        val no = JSONObject().put("available", false); val yes = JSONObject().put("available", true)
        fun pick(vararg l: JSONObject) = BookOrbitTracker.pickEpub(l.toList())?.getString("id")
        // The read-along is the main file, and both have been looked into.
        assertEquals("plain", pick(f("audio", yes, 900, "primary"), f("plain", no, 5)))
        assertEquals("plain", pick(f("audio", true, 900, "primary"), f("plain", null, 5)))
        assertEquals("plain", pick(f("audio", no, 3, "primary", "a.readaloud.epub"), f("plain", JSONObject.NULL, 5)))
        assertEquals("main", pick(f("small", null, 5), f("main", no, 9, "primary")))
        assertEquals("audio", pick(f("audio", yes, 900)))
        assertNull(pick())
    }

    @Test fun hardcoversResetTimeIsKept() {
        fun wait(vararg h: Pair<String, String>) = BusyException.retryAfter(HttpResponse(429, h.associate { it.first to listOf(it.second) }, "", ""))
        assertEquals(12L, wait("ratelimit-reset" to "12"))
        assertEquals(7L, wait("retry-after" to "7", "ratelimit-reset" to "12"))
        val at = wait("ratelimit-reset" to "${System.currentTimeMillis() / 1000 + 40}")!!
        assert(at in 35..41)
        assertNull(wait())
        assertNull(wait("ratelimit-reset" to "soon"))
    }

    private fun entry(dates: String, last: String, status: String = "read") = HistoryImport.fromCsv(
        "Title,Authors,ISBN/UID,Read Status,Dates Read,Last Date Read\nBinti,Nnedi Okorafor,,$status,\"$dates\",$last\n", ZoneOffset.UTC,
    ).second.single()

    @Test fun anOpenRereadDoesntGiveTheFinishedReadItsStart() {
        val sec = { y: Int, m: Int, d: Int -> day(y, m, d).atStartOfDay(ZoneOffset.UTC).toEpochSecond() }
        val again = entry("2024/01/05-2024/01/20, 2026/12/01-", "2024/01/20")
        val once = entry("2024/01/05-2024/01/20", "2024/01/20")
        assertEquals(once.startedAt, again.startedAt)
        assertEquals(once.finishedAt, again.finishedAt)
        assert(kotlin.math.abs(once.startedAt!! - sec(2024, 1, 5)) <= 86_400)
    }
}
