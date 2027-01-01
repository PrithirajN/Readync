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
        // A page's worth of an audiobook (~300 words read out at ~155 a minute).
        AUDIO(115.0, 30.0, 400.0, 300),
    }

    fun kind(b: Book): Kind = when {
        (listOf(b.document) + b.aliases).any { it.startsWith("manga:") } -> Kind.MANGA
        (listOf(b.document) + b.aliases).any { it.startsWith("comic:") } -> Kind.COMIC
        b.format == "audiobook" -> Kind.AUDIO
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
    fun moves(
        points: List<PositionPoint>, b: Book, zone: ZoneId = ZoneId.systemDefault(),
        days: Map<String, ReadDay> = emptyMap(), secsPerPage: Double = kind(b).defaultSecs,
    ): Map<LocalDate, Pair<Double, Double>> {
        val known = (points + listOfNotNull(
            b.timestamp.takeIf { it > 0 && b.status != ReadStatus.FINISHED }?.let { PositionPoint(it, b.percentage.coerceIn(0.0, 1.0), null) }
        )).filter { it.timestamp > 0 }.sortedBy { it.timestamp }.distinctBy { it.timestamp to it.percentage }
        val out = LinkedHashMap<LocalDate, Pair<Double, Double>>()
        // The first place known, on the day you started: read from the beginning that day (30 Dec: a new book's first day had no time).
        val began = b.startedAt?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }
        var last: Double? = known.firstOrNull()?.takeIf { p -> began != null && Instant.ofEpochMilli(if (p.timestamp > 100_000_000_000L) p.timestamp else p.timestamp * 1000).atZone(zone).toLocalDate() == began }?.let { 0.0 }
        val before = if (last == null) known.firstOrNull()?.let { placeBefore(it, b, days, secsPerPage, zone) } else null
        val pts = listOfNotNull(before) + known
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

    private fun secs(t: Long) = if (t > 100_000_000_000L) t / 1000 else t
    private fun dayOf(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochSecond(secs(t)).atZone(zone).toLocalDate()

    /**
     * Every book whose place changed between [before] and [next], kept in its history of places: the
     * page typed or snapped by hand, and any source that only says where you are. Without it a move on
     * a later day belonged to no day (1 Jan). CrossPoint's own reports are already there and aren't
     * doubled. A lower page set by hand the same day corrects a slip, so the higher one is taken out.
     */
    fun noted(before: Snapshot, next: Snapshot, zone: ZoneId = ZoneId.systemDefault()): Snapshot {
        if (next.books === before.books) return next
        var out: HashMap<String, List<PositionPoint>>? = null
        for ((doc, nb) in next.books) {
            val ob = before.books[doc] ?: continue
            if (ob === nb || ob.percentage == nb.percentage || nb.timestamp <= 0 || nb.timestamp < ob.timestamp) continue
            if (nb.status == ReadStatus.TO_READ) continue
            val move = nb.percentage - ob.percentage
            // Marked finished from far back isn't a day's reading.
            if (nb.status == ReadStatus.FINISHED && move > 0.3) continue
            var pts = next.positions[doc].orEmpty()
            val byHand = nb.manualAt == nb.timestamp || ManualBooks.isManual(nb)
            if (move < 0 && byHand && nb.percentage > 0.005) {
                val today = dayOf(nb.timestamp, zone)
                pts = pts.filterNot { it.spine == null && it.percentage > nb.percentage + 0.0005 && dayOf(it.timestamp, zone) == today }
            }
            val was = PositionPoint(ob.timestamp, ob.percentage.coerceIn(0.0, 1.0), null)
            // Where it was, when nothing says so yet.
            if (pts.isEmpty() && move > 0 && was.timestamp > 0 && ob.status != ReadStatus.TO_READ) pts = listOf(was)
            pts = HighlightPosition.kept(pts + PositionPoint(nb.timestamp, nb.percentage.coerceIn(0.0, 1.0), null))
            if (pts != next.positions[doc]) (out ?: HashMap(next.positions).also { out = it })[doc] = pts
        }
        return out?.let { next.copy(positions = it) } ?: next
    }

    /** The longest catch-up put on one day when the last day kept is further back than yesterday's yesterday. */
    private const val CATCH_UP_MINUTES = 240

    /**
     * Where the book was before its first known place: the end of the last day kept before it, moved on
     * by the pages of any day since that has no place of its own. Null when no day says, or when what
     * was read since is too much to put on one day.
     */
    private fun placeBefore(first: PositionPoint, b: Book, days: Map<String, ReadDay>, secsPerPage: Double, zone: ZoneId): PositionPoint? {
        val on = dayOf(first.timestamp, zone)
        val past = days.mapNotNull { (k, v) -> runCatching { LocalDate.parse(k) }.getOrNull()?.takeIf { it.isBefore(on) }?.let { it to v } }.sortedBy { it.first }
        val at = past.indexOfLast { it.second.reached != null }
        if (at < 0) return null
        val total = pagesOf(b)
        val place = (past[at].second.reached!! + past.drop(at + 1).sumOf { it.second.pages ?: 0 }.toDouble() / total).coerceIn(0.0, 1.0)
        val move = first.percentage - place
        if (move <= 0.0005) return null
        if (past.last().first.isBefore(on.minusDays(2)) && move * total * secsPerPage / 60 > CATCH_UP_MINUTES) return null
        return PositionPoint(past.last().first.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1, place, null)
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
            val secs = paceOf(s, b, pace)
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
            for ((day, mv) in moves(s.positions[doc].orEmpty(), b, zone, have, secs)) {
                val key = day.toString()
                val cur = next[key]
                val bare = cur != null && cur.pages == null && cur.minutes == null
                // The reading timer ran for part of the day: pages turned outside it are added, at your pace.
                if (cur != null && cur.source == TIMER && !cur.est) {
                    val more = Math.round(mv.first * total).toInt() - (cur.pages ?: 0)
                    if (more >= 2) next[key] = cur.copy(pages = (cur.pages ?: 0) + more, minutes = (cur.minutes ?: 0) + minutes(more, secs), reached = mv.second)
                    continue
                }
                if (cur != null && !bare && !(cur.est && cur.source == SOURCE)) continue
                // A move under half a page still took a moment.
                val pages = Math.round(mv.first * total).toInt().coerceAtLeast(1)
                val d = if (bare) cur!!.copy(pages = pages, minutes = minutes(pages, secs), est = true)
                    else ReadDay(pages = pages, minutes = minutes(pages, secs), reached = mv.second, source = SOURCE, est = true)
                if (cur != d) next[key] = d
            }
            if (next != have) { out[doc] = next; changed = true }
        }
        return if (changed) out else s.readingDays
    }

    /** Seconds a page for [b]: from its own measured days as they add up, else your pace for its kind. */
    fun paceOf(s: Snapshot, b: Book, paces: Map<Kind, Double> = paces(s)): Double {
        val k = kind(b); val usual = paces.getValue(k)
        val own = s.readingDays[b.document].orEmpty().values.filter { d -> !d.est && (d.pages ?: 0) >= 3 && (d.minutes ?: 0) >= 3 && d.minutes!! * 60.0 / d.pages!! in k.min..k.max }
        if (own.isEmpty()) return usual
        val mine = own.sumOf { it.minutes!! } * 60.0 / own.sumOf { it.pages!! }
        val w = own.size / (own.size + 2.0)
        return w * mine + (1 - w) * usual
    }

    /**
     * Minutes for what you've read of [b] that no day accounts for (finished before Readync, or added
     * partway): those pages at your pace. It belongs to no day, so it's only for the book's own total and
     * for the year it was finished in. 0 when any of its time was measured.
     */
    fun untimed(s: Snapshot, b: Book, paces: Map<Kind, Double> = paces(s)): Int {
        val days = s.readingDays[b.document].orEmpty().values
        if (b.status == ReadStatus.TO_READ || days.any { !it.est && (it.minutes ?: 0) > 0 }) return 0
        val total = pagesOf(b)
        val left = Math.round((if (b.status == ReadStatus.FINISHED) 1.0 else b.percentage.coerceIn(0.0, 1.0)) * total).toInt() - days.sumOf { it.pages ?: 0 }
        // A page or two either way is rounding.
        return if (left <= 0 || days.isNotEmpty() && left < 3) 0 else Math.round(left * paceOf(s, b, paces) / 60.0).toInt().coerceAtLeast(1)
    }

    /** The source name of a day worked out wholly from the book's moves. */
    const val SOURCE = "estimate"

    /** The source name of a day the reading timer measured. */
    const val TIMER = "timer"

    /** The days again right after a page is set by hand, so it's there at once, sync or no sync. */
    fun refill(store: io.github.prithirajn.readync.data.Store) {
        store.update { s -> fill(s).let { d -> if (d === s.readingDays) s else s.copy(readingDays = d) } }
    }
}
