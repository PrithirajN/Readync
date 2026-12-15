package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.source.Clipping
import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/**
 * Against a real BookOrbit server (12 Dec), only when one is given:
 * BOOKORBIT_URL, BOOKORBIT_KEY (a read-and-write API key), and for the password sign-in
 * BOOKORBIT_USER / BOOKORBIT_PASSWORD. Each step prints what it saw, for the report.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class BookOrbitLiveTest {
    private val url = System.getenv("BOOKORBIT_URL")
    private val key = System.getenv("BOOKORBIT_KEY")
    private val user = System.getenv("BOOKORBIT_USER")
    private val pass = System.getenv("BOOKORBIT_PASSWORD")
    private fun say(s: String) = println("BOOKORBIT| $s")

    // Signed in once for every test: BookOrbit turns away quick repeat sign-ins (HTTP 429).
    companion object { private var cached: List<Pair<String, Session>>? = null }

    private fun sessions(): List<Pair<String, Session>> {
        assumeTrue(url != null && key != null)
        cached?.let { return it }
        val out = ArrayList<Pair<String, Session>>()
        out += "key" to Session(BookOrbitTracker.signInWithServer(url!!, "", key!!).credential)
        if (user != null && pass != null) out += "password" to Session(BookOrbitTracker.signInWithServer(url, user, pass).credential)
        cached = out
        return out
    }

    private fun link(session: Session, title: String, author: String, doc: String): Link {
        val hit = BookOrbitTracker.search(session, title, author).firstOrNull { it.title.equals(title, true) }
            ?: error("$title not found")
        return Link("bookorbit", doc, hit.id, title = hit.title, author = hit.author)
    }

    @Test fun a_signIn() {
        for ((how, s) in sessions()) say("sign-in by $how ok: user=${s.data.optString("user")} key=${s.data.has("key")} refresh=${s.data.has("refresh")}")
    }

    @Test fun b_searchAndProgressBothWays() {
        for ((how, s) in sessions()) {
            val l = link(s, "Middlemarch", "George Eliot", "doc-middlemarch-$how")
            say("[$how] search found id=${l.externalId} author=${l.author}")
            BookOrbitTracker.pushProgress(s, l, 34, Visibility.PRIVATE)
            val st = BookOrbitTracker.state(s, l)
            say("[$how] after sending 34%: state=${st.status} ${st.percent}%")
            check(st.percent == 34) { "expected 34, got ${st.percent}" }
            val pos = BookOrbitTracker.position(s, l)
            say("[$how] position=${pos?.fraction} at=${pos?.updatedAt}")
            check(pos != null && pos.updatedAt > 0)
        }
    }

    @Test fun c_highlightPlacedAndUpdated() {
        for ((how, s) in sessions()) {
            val l = link(s, "Middlemarch", "George Eliot", "doc-middlemarch-$how")
            val clip = Clipping("hl-$how-1", l.document, "Marriage is so unlike everything else in the world.", null, "Chapter 3", 1_797_000_000L, spine = 3)
            val id = BookOrbitTracker.postHighlight(s, l, 30, clip, null)
            say("[$how] highlight posted id=$id")
            check(id != null)
            val again = BookOrbitTracker.postHighlight(s, l, 30, clip.copy(note = "Dorothea's mistake"), id)
            say("[$how] same highlight with a note -> id=$again (same=${again == id})")
            check(again == id)
        }
    }

    @Test fun d_finish() {
        for ((how, s) in sessions()) {
            val l = link(s, "Frankenstein", "Mary Shelley", "doc-frank-$how")
            BookOrbitTracker.pushProgress(s, l, 60, Visibility.PRIVATE)
            BookOrbitTracker.setStatus(s, l, ReadStatus.FINISHED)
            val st = BookOrbitTracker.state(s, l)
            say("[$how] after finishing: state=${st.status} ${st.percent}%")
            check(st.status == ReadStatus.FINISHED)
        }
    }

    @Test fun e_otherStatuses() {
        for ((how, s) in sessions()) {
            val l = link(s, "The Count of Monte Cristo", "Alexandre Dumas", "doc-monte-$how")
            BookOrbitTracker.pushProgress(s, l, 20, Visibility.PRIVATE)
            for (st in listOf(ReadStatus.PAUSED, ReadStatus.DNF)) {
                BookOrbitTracker.setStatus(s, l, st)
                val seen = BookOrbitTracker.library(s).firstOrNull { it.id == l.externalId }?.status
                say("[$how] setStatus($st): BookOrbit now shows $seen")
                check(seen == st) { "expected $st, BookOrbit shows $seen" }
            }
        }
    }

    @Test fun f_library() {
        for ((how, s) in sessions()) {
            val lib = BookOrbitTracker.library(s)
            say("[$how] library: " + lib.joinToString { "${it.title}=${it.status}/${it.fraction}" })
        }
    }

    @Test fun h_keyWithUsernameTyped() {
        assumeTrue(url != null && key != null)
        val s = Session(BookOrbitTracker.signInWithServer(url!!, "reader", key!!).credential)
        say("key with a username typed: key=${s.data.has("key")}")
        check(s.data.has("key"))
    }

    /** Two copies of one password session (a sync and the book page): both renew without signing it out. */
    @Test fun i_twoCopiesRenew() {
        val (_, s) = sessions().firstOrNull { it.first == "password" } ?: return assumeTrue(false)
        val a = Session(s.encode()); val b = Session(s.encode())
        val l = link(a, "Middlemarch", "George Eliot", "doc-mm-copies")
        a.put("expires", 0); BookOrbitTracker.state(a, l)
        Thread.sleep(31_000) // past BookOrbit's 30-second grace for an old refresh token
        b.put("expires", 0); val st = BookOrbitTracker.state(b, l)
        say("second copy after the first renewed: ${st.percent}% same token=${a.data.optString("refresh") == b.data.optString("refresh")}")
        a.put("expires", 0); BookOrbitTracker.state(a, l)
        say("first copy again: ok")
    }

    @Test fun g_badKey() {
        assumeTrue(url != null)
        val r = runCatching { BookOrbitTracker.signInWithServer(url!!, "", "bok_wrong0000000000000000000000000000000000000000000") }
        say("bad key: ${r.exceptionOrNull()?.message}")
        check(r.isFailure)
    }
}
