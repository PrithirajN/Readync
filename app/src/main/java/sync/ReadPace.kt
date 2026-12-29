package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reading time where no source measured any (Mihon, KOReader without its statistics, Kindle,
 * progress set by hand…): each day's pages, from how far the book moved that day, times your own
 * pace (seconds a page), learnt from the days where both pages and minutes were measured. Days
 * worked out this way are marked [ReadDay.est] and worked out again on every sync, so they follow
 * your pace as more is measured; a measured day always wins and is never changed.
 */
object ReadPace {
    enum class Kind(val defaultSecs: Double, val min: Double, val max: Double, val defaultPages: Int) {
        // A printed page of prose (~300 words at ~220 words a minute).
        PROSE(85.0, 20.0, 400.0, 300),
        // A comic page (an issue is ~24 pages).
        COMIC(30.0, 6.0, 180.0, 24),
        // A manga page (a volume is ~190 pages).
        MANGA(15.0, 4.0, 120.0, 190),
    }

    fun kind(b: Book): Kind = when {
        (listOf(b.document) + b.aliases).any { it.startsWith("manga:") } -> Kind.MANGA
        (listOf(b.document) + b.aliases).any { it.startsWith("comic:") } -> Kind.COMIC
        else -> Kind.PROSE
    }

    /** Pages in the book: its own count, else the usual for its kind. */
    fun pagesOf(b: Book): Int = b.pageCount?.takeIf { it > 0 } ?: kind(b).defaultPages

    /** How many measured days (pages and minutes both) a pace is drawn from before it's fully yours. */
    private const val TRUST_DAYS = 5.0

    /**
     * Your seconds a page for each kind: the measured days' minutes over their pages, drawn toward
     * the usual pace while there are few of them. A day under 3 pages or 3 minutes, or one far
     * outside what's possible, doesn't count.
     */
    fun paces(s: Snapshot): Map<Kind, Double> = Kind.values().associateWith { k ->
        var secs = 0.0; var pages = 0.0; var n = 0
        for ((doc, days) in s.readingDays) {
            val b = s.books[doc] ?: continue
            if (kind(b) != k) continue
            for (d in days.values) {
                if (d.est) continue
                val p = d.pages ?: continue
                val m = d.minutes ?: continue
                if (p < 3 || m < 3) continue
                val per = m * 60.0 / p
                if (per < k.min || per > k.max) continue
                secs += m * 60.0; pages += p; n++
            }
        }
        if (n == 0 || pages <= 0) k.defaultSecs
        else {
            val mine = secs / pages
            val w = n / (n + TRUST_DAYS)
            (w * mine + (1 - w) * k.defaultSecs).coerceIn(k.min, k.max)
        }
    }

    /**
     * Each local day's forward move for a book, 0..1 of it, from its reported positions (and its
     * current place). A move back counts nothing; a single step past half the book (a book marked
     * finished, an import) isn't reading and counts nothing either, unless the book is short.
     */
    fun moves(points: List<PositionPoint>, b: Book, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Pair<Double, Double>> {
        val pts = (points + listOfNotNull(
            b.timestamp.takeIf { it > 0 && b.status != ReadStatus.FINISHED }?.let { PositionPoint(it, b.percentage.coerceIn(0.0, 1.0), null) }
        )).filter { it.timestamp > 0 }.sortedBy { it.timestamp }.distinctBy { it.timestamp to it.percentage }
        val out = LinkedHashMap<LocalDate, Pair<Double, Double>>()
        var last: Double? = null
        val short = pagesOf(b) <= 60
        for (p in pts) {
            val prev = last
            last = p.percentage
            if (prev == null) continue
            val d = p.percentage - prev
            if (d <= 0.0005) continue
            if (d > 0.5 && !short) continue
            val ms = if (p.timestamp > 100_000_000_000L) p.timestamp else p.timestamp * 1000
            val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            val (had, _) = out[day] ?: (0.0 to 0.0)
            out[day] = (had + d) to p.percentage
        }
        return out
    }

    /** Minutes for [pages] at [secsPerPage], at least one, at most a long day's reading. */
    fun minutes(pages: Int, secsPerPage: Double): Int = Math.round(pages * secsPerPage / 60.0).toInt().coerceIn(1, 600)

    /**
     * The reading days with time everywhere it can be worked out: a day with pages and no minutes
     * gets them; a day the book moved on with nothing kept gets pages and minutes; days worked out
     * before are worked out again at today's pace. Measured minutes are never touched. Returns the
     * same map when nothing changed.
     */
    fun fill(s: Snapshot, zone: ZoneId = ZoneId.systemDefault()): Map<String, Map<String, ReadDay>> {
        val pace = paces(s)
        var changed = false
        val out = HashMap(s.readingDays)
        val docs = s.readingDays.keys + s.positions.keys + s.books.keys
        for (doc in docs) {
            val b = s.books[doc] ?: continue
            val secs = pace.getValue(kind(b))
            val total = pagesOf(b)
            val have = s.readingDays[doc] ?: emptyMap()
            val next = LinkedHashMap(have)
            // Days that already have pages: minutes for them where none were measured, or again at today's pace.
            for ((date, d) in have) {
                val p = d.pages ?: continue
                if (p <= 0) continue
                if (d.minutes != null && !d.est) continue
                val m = minutes(p, secs)
                if (d.minutes != m || !d.est) next[date] = d.copy(minutes = m, est = true)
            }
            // Days the book moved on that have nothing kept: pages from the move, minutes from them.
            for ((day, mv) in moves(s.positions[doc].orEmpty(), b, zone)) {
                val key = day.toString()
                val cur = next[key]
                if (cur != null && !(cur.est && cur.source == SOURCE)) continue
                val pages = Math.round(mv.first * total).toInt()
                if (pages <= 0) continue
                val d = ReadDay(pages = pages, minutes = minutes(pages, secs), reached = mv.second, source = SOURCE, est = true)
                if (cur != d) next[key] = d
            }
            if (next != have) { out[doc] = next; changed = true }
        }
        return if (changed) out else s.readingDays
    }

    /** The source name of a day worked out wholly from the book's moves. */
    const val SOURCE = "estimate"
}
