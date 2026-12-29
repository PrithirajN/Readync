package io.github.prithirajn.readync.source

import android.content.Context
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.trackers.GoodreadsTracker
import io.github.prithirajn.readync.trackers.HardcoverTracker
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""/book/show/(\d+)""")

/**
 * A series as a whole: every entry in reading order (novellas and short stories, the "2.5"s, too),
 * which of them you've read, and how the series stands: is there a next book, or has it gone quiet?
 * From Goodreads' series page (else Hardcover's list), kept on the phone for a week.
 */
object SeriesGuide {
    /** Guides made before this (15 Dec 2026) read Goodreads' year-only dates as none: looked up again. */
    private const val FORMAT_AT = 1_797_336_000L
    data class Entry(val position: Double, val title: String, val cover: String?, val date: Long?) {
        /** A whole number is a main book; 2.5 is a novella or story between them. */
        val main: Boolean get() = position % 1.0 == 0.0
        val label: String get() = if (main) "Book ${position.toLong()}" else "Book ${position.toString().trimEnd('0').trimEnd('.')}"
    }

    data class Guide(val name: String, val entries: List<Entry>, val source: String, val at: Long)

    private const val WEEK = 7 * 86400L
    private fun dir(context: Context) = File(context.filesDir, "series-guide").also { it.mkdirs() }
    private fun key(name: String) = Matcher.baseTitle(name).replace(Regex("[^a-z0-9]+"), "-").take(60)

    fun cached(context: Context, name: String): Guide? = runCatching {
        val o = JSONObject(File(dir(context), key(name) + ".json").readText())
        val a = o.getJSONArray("e")
        Guide(o.getString("n"), (0 until a.length()).map { i ->
            val e = a.getJSONObject(i)
            Entry(e.getDouble("p"), e.getString("t"), e.optString("c").takeIf { it.startsWith("http") }, e.optLong("d").takeIf { it > 0 })
        }, o.optString("s"), o.optLong("at"))
    }.getOrNull()

    private fun save(context: Context, g: Guide) = runCatching {
        val a = JSONArray()
        for (e in g.entries) a.put(JSONObject().put("p", e.position).put("t", e.title).put("c", e.cover ?: "").put("d", e.date ?: 0))
        File(dir(context), key(g.name) + ".json").writeText(JSONObject().put("n", g.name).put("e", a).put("s", g.source).put("at", g.at).toString())
    }

    /**
     * The guide for [name], the series [book] is in: from the phone when it's under a week old, else
     * looked up (Goodreads by the book, else Hardcover by the series' name). Slow; not on the main thread.
     */
    fun get(context: Context, s: Snapshot, name: String, title: String?, author: String?, isbn: String?, goodreadsId: String? = null): Guide? {
        val now = System.currentTimeMillis() / 1000
        cached(context, name)?.takeIf { now - it.at < WEEK && it.entries.isNotEmpty() && it.at >= FORMAT_AT }?.let { return it }
        val gr = s.service("goodreads").takeIf { it.linked && !it.needsReauth }?.let { Session(it.credential) }
        val fromGr = gr?.let { se ->
            runCatching {
                val id = goodreadsId
                    ?: isbn?.let { GoodreadsTracker.bookIdFor(se, it) }
                    ?: title?.let { GoodreadsTracker.bookUrlFor(se, it, author, isbn, null) }?.let { RX_1.find(it)?.groupValues?.get(1) }
                    ?: return@runCatching emptyList()
                val url = GoodreadsTracker.seriesUrlForBook(se, id) ?: return@runCatching emptyList()
                GoodreadsTracker.seriesBooks(se, url).map { Entry(it.position, it.title, it.coverUrl, it.date) }
            }.getOrNull()
        }.orEmpty()
        val fromHc = s.service("hardcover").takeIf { it.linked && !it.needsReauth }?.let { Session(it.credential) }?.let { hc ->
            runCatching { HardcoverTracker.seriesBooks(hc, name).map { Entry(it.position, it.title, it.coverUrl, it.releaseDate) } }.getOrNull()
        }.orEmpty()
        val entries = merged(fromGr, fromHc)
        if (entries.isEmpty()) return cached(context, name)
        val source = when {
            fromGr.isEmpty() -> "Hardcover"
            entries.size > fromGr.size || entries.count { it.date != null } > fromGr.count { it.date != null } -> "Goodreads and Hardcover"
            else -> "Goodreads"
        }
        val g = Guide(name, entries.sortedBy { it.position }, source, now)
        save(context, g)
        return g
    }

    /**
     * Goodreads' list, with what Hardcover knows where Goodreads is silent: a main book it doesn't
     * list (its series page can leave one out), and a release day it doesn't give (often only a year).
     */
    internal fun merged(gr: List<Entry>, hc: List<Entry>): List<Entry> {
        if (gr.isEmpty()) return hc
        if (hc.isEmpty()) return gr
        val byPos = hc.groupBy { it.position }.mapValues { it.value.first() }
        val out = gr.map { e ->
            val h = byPos[e.position]?.takeIf { titleNear(it.title, e.title) }
            if (e.date == null && h?.date != null) e.copy(date = h.date) else e
        }.toMutableList()
        val have = out.map { it.position }.toSet()
        out += hc.filter { it.main && it.position !in have && out.none { o -> titleNear(o.title, it.title) } }
        return out.sortedBy { it.position }
    }

    private fun titleNear(a: String, b: String): Boolean {
        val x = Matcher.baseTitle(a); val y = Matcher.baseTitle(b)
        return x == y || x.startsWith(y) || y.startsWith(x)
    }

    /** How the series stands, in a line: "Book 4 out 12 May 2027", "3 books; the last in 2011, nothing announced since". */
    data class Standing(val line: String, val stalled: Boolean, val next: Entry?)

    fun standing(g: Guide, now: Long = System.currentTimeMillis() / 1000): Standing {
        val main = g.entries.filter { it.main }
        val next = main.filter { (it.date ?: 0) > now }.minByOrNull { it.position }
        // A book with no date after the last one out is announced (a "Book 3" placeholder), not out.
        val lastOut = main.filter { it.date != null && it.date <= now }.maxOfOrNull { it.position } ?: 0.0
        val out = main.filter { (it.date != null && it.date <= now) || (it.date == null && it.position < lastOut) }
        val planned = main.count { it.date == null && it.position > lastOut }
        val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")
        fun day(sec: Long) = java.time.Instant.ofEpochSecond(sec).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val n = out.size
        val books = if (n == 1) "1 book" else "$n books"
        val more = if (planned > 0) " · ${if (planned == 1) "1 more" else "$planned more"} planned" else ""
        if (next != null) return Standing("$books so far · ${next.label} out ${fmt.format(day(next.date!!))}$more", false, next)
        val lastDay = out.mapNotNull { it.date }.maxOrNull()
        val years = lastDay?.let { ((now - it) / (365.25 * 86400)).toInt() } ?: 0
        val lastYear = lastDay?.let { day(it).year }
        return when {
            lastYear == null -> Standing("$books so far$more", false, null)
            years >= 4 -> Standing("$books; the last in $lastYear, no next book announced in $years years", true, null)
            planned > 0 -> Standing("$books so far; the last in $lastYear$more, no date yet", false, null)
            else -> Standing("$books so far; the last in $lastYear, nothing announced yet", false, null)
        }
    }

    /** Which entries you've read, are reading or have on your shelves, matched by title (else by number). */
    fun yours(s: Snapshot, g: Guide): Map<Double, Book> {
        val inSeries = s.books.values.filter { b -> s.facts[b.document]?.series?.let { Matcher.baseTitle(it) == Matcher.baseTitle(g.name) } == true }
        val out = HashMap<Double, Book>()
        for (e in g.entries) {
            val b = s.books.values.firstOrNull { Matcher.sameBook(e.title, null, it.title ?: "", null) }
                ?: inSeries.firstOrNull { s.facts[it.document]?.seriesNumber?.toDoubleOrNull() == e.position }
            if (b != null) out[e.position] = b
        }
        return out
    }

    fun read(b: Book?): Boolean = b != null && (b.status == ReadStatus.FINISHED || b.percent >= 95)
}
