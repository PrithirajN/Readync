package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Clipping
import org.json.JSONObject

/**
 * Books left out of your stats (his ask, 30 Dec): each stays in the library, keeps syncing and keeps
 * its own page as it was, but isn't in any count, wrap-up, chart or card. Whatever counts books,
 * pages, minutes or highlights over the library is given [counted] of the library instead of all of
 * it. The run of days in a row is the exception: a day you read is a day you read.
 */
object Counted {
    /** Per left-out book, the pages this app counted each day while it was left out ({"doc":{"2026-12-30":12}}). */
    internal const val KEY = "uncounted.days"

    @Volatile private var last: Pair<Snapshot, Snapshot>? = null

    fun left(s: Snapshot): List<Book> = s.books.values.filter { it.uncounted }.sortedBy { it.displayTitle.lowercase() }

    fun of(s: Snapshot): Snapshot {
        last?.let { (from, to) -> if (from === s) return to }
        val out = s.books.values.filter { it.uncounted }
        if (out.isEmpty()) return s
        val docs = out.flatMap { listOf(it.document) + it.aliases }.toSet()
        val books = s.books.filterValues { !it.uncounted }
        val theirs = pages(s, out)
        fun List<Clipping>.kept() = filter { it.document !in docs }
        return s.copy(
            books = books, readingDays = s.readingDays.filterKeys { it !in docs },
            pagesByDay = if (theirs.isEmpty()) s.pagesByDay else s.pagesByDay.mapValues { (d, p) -> maxOf(0, p - (theirs[d] ?: 0)) },
            pagesTotal = Shelves.pagesRead(books.values),
            cpClips = s.cpClips.kept(), paperClips = s.paperClips.kept(), kindleClips = s.kindleClips.kept(), libbyClips = s.libbyClips.kept(), hooplaClips = s.hooplaClips.kept(),
            everandClips = s.everandClips.kept(), moonClips = s.moonClips.kept(), historyClips = s.historyClips.kept(), koClips = s.koClips.kept(),
        ).also { last = s to it }
    }

    /** What the left-out books add to each day's pages: from their own reading days, or as counted here, the larger. */
    private fun pages(s: Snapshot, out: List<Book>): Map<String, Int> {
        val kept = json(s)
        val sum = HashMap<String, Int>()
        for (b in out) {
            val days = HashMap<String, Int>()
            for (doc in (listOf(b.document) + b.aliases).distinct()) {
                for ((d, v) in s.readingDays[doc].orEmpty()) worth(v).takeIf { it > 0 }?.let { days[d] = maxOf(days[d] ?: 0, it) }
                kept.optJSONObject(doc)?.let { o -> for (d in o.keys()) days[d] = maxOf(days[d] ?: 0, o.optInt(d)) }
            }
            for ((d, p) in days) sum[d] = (sum[d] ?: 0) + p
        }
        return sum
    }

    /** A day's pages, or 1 when only its minutes are known (as [Shelves.allDays] counts them). */
    internal fun worth(v: ReadDay): Int = v.pages ?: if ((v.minutes ?: 0) > 0) 1 else 0

    private fun json(s: Snapshot) = s.extras[KEY]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    /** [KEY] with today's pages of the left-out books as they are now, and ones read on earlier days but synced only now added there. */
    internal fun noted(s: Snapshot, today: String, now: Map<String, Int>, late: Map<Pair<String, String>, Int>): Map<String, String> {
        if (now.values.none { it > 0 } && late.isEmpty() && KEY !in s.extras) return s.extras
        val o = json(s)
        fun of(doc: String) = o.optJSONObject(doc) ?: JSONObject().also { o.put(doc, it) }
        for ((doc, p) in now) if (p > 0 || o.optJSONObject(doc)?.has(today) == true) of(doc).put(today, p)
        for ((k, p) in late) if (p > 0) of(k.first).let { it.put(k.second, it.optInt(k.second) + p) }
        return s.extras + (KEY to o.toString())
    }

    /** Leaves [document] out, or counts it again. Today's pages are worked out anew at once. */
    fun set(s: Snapshot, document: String, uncounted: Boolean, now: Long = System.currentTimeMillis()): Snapshot {
        val b = s.books[document] ?: return s
        return Shelves.recordPages(s.copy(books = s.books + (document to b.copy(uncounted = uncounted))), now)
    }
}

/** The library as your stats see it: without the books you've left out ([Counted]). */
fun Snapshot.counted(): Snapshot = Counted.of(this)
