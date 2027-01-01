package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import io.github.prithirajn.readync.source.SessionLog
import java.time.LocalDate

/**
 * Reading data shown the ways other reading apps show it (KOReader's statistics, KoShelf, Readest,
 * CrossPoint Sync, Openreads): a book's time in numbers and where in it the time went, a day-by-day
 * timeline, today hour by hour, a month calendar with a bar per book, and how you rate.
 * Pure functions over the CrossPoint session log ([SessionLog]) and the reading days kept per book.
 */
object ReadingLog {

    // ---- one book ----

    data class BookTime(
        val seconds: Long,
        val sessions: Int,
        val averageSecs: Int,
        val longestSecs: Int,
        val lastRead: Long?,
        /** Seconds a print page, where the sessions say how far each went and the book has a page count. */
        val secsPerPage: Double?,
        /** Your usual time a reading day for this book lately (last 14 days read). */
        val secsPerDay: Int?,
        val daysRead: Int,
        /** Time left to the end at [secsPerPage]; null when finished or unknown. */
        val leftSecs: Long?,
        val doneAround: LocalDate?,
        /** Seconds spent in each twentieth of the book (5% bands), from sessions that say where they were. */
        val bands: List<Long>,
        /** Some of the time is worked out from pages at your usual pace (ReadPace), not measured. */
        val estimated: Boolean = false,
    )

    /**
     * A book's time from its sessions (any of [docs]), or from the minutes counted on its reading
     * days when there are no sessions (another app's reading).
     */
    const val MIN_SITTING_SECS = 120

    fun bookTime(sessions: List<ReadingSession>, docs: Set<String>, pageCount: Int?, percent: Double, finished: Boolean,
                 days: Map<String, ReadDay>?, today: LocalDate = LocalDate.now()): BookTime? {
        val mine = sessions.filter { it.document in docs && it.secs > 0 }
        val dayMinutes = days.orEmpty().mapNotNull { (d, v) -> runCatching { LocalDate.parse(d) }.getOrNull()?.let { it to (v.minutes ?: 0) } }.filter { it.second > 0 }.toMap()
        if (mine.isEmpty() && dayMinutes.isEmpty()) return null
        // Seconds per day: sessions where there are any, else the day's counted minutes.
        val perDay = HashMap<LocalDate, Long>()
        for (s in mine) perDay.merge(SessionLog.localDay(s), s.secs.toLong(), Long::plus)
        if (mine.isEmpty()) for ((d, m) in dayMinutes) perDay[d] = m * 60L
        val total = perDay.values.sum()
        val moved = mine.filter { it.toBp > it.fromBp && it.fromBp >= 0 }
        val secsPerPage = if (pageCount != null && pageCount > 0) {
            val pages = moved.sumOf { (it.toBp - it.fromBp) / 10_000.0 * pageCount }
            val secs = moved.sumOf { it.secs.toLong() }
            if (pages >= 5 && secs >= 600) secs / pages else days.orEmpty().values.filter { (it.pages ?: 0) > 0 && (it.minutes ?: 0) > 0 }
                .takeIf { l -> l.sumOf { it.minutes ?: 0 } >= 10 }?.let { l -> l.sumOf { (it.minutes ?: 0) * 60.0 } / l.sumOf { it.pages ?: 0 } }
        } else null
        val recent = perDay.keys.sortedDescending().take(14).mapNotNull { perDay[it] }
        val secsPerDay = recent.takeIf { it.isNotEmpty() }?.let { (it.sum() / it.size).toInt() }
        val left = if (finished || pageCount == null || secsPerPage == null) null else ((1 - percent).coerceIn(0.0, 1.0) * pageCount * secsPerPage).toLong()
        val done = if (left != null && secsPerDay != null && secsPerDay > 0) today.plusDays(Math.ceil(left.toDouble() / secsPerDay).toLong().coerceAtMost(3650)) else null
        // A book opened for a moment (to look something up, or the reader waking on it) isn't a sitting;
        // its seconds still count in the time read.
        val sittings = mine.filter { it.secs >= MIN_SITTING_SECS }.ifEmpty { mine }
        val bands = LongArray(20)
        for (s in moved) {
            val a = s.fromBp / 500.0
            val b = s.toBp / 500.0
            val span = b - a
            var i = a.toInt().coerceIn(0, 19)
            while (i <= b.toInt().coerceAtMost(19)) {
                val overlap = (minOf(b, i + 1.0) - maxOf(a, i.toDouble())).coerceAtLeast(0.0)
                bands[i] += (s.secs * overlap / span).toLong()
                i++
            }
        }
        return BookTime(
            seconds = total,
            sessions = sittings.size,
            averageSecs = if (sittings.isEmpty()) 0 else (sittings.sumOf { it.secs.toLong() } / sittings.size).toInt(),
            longestSecs = mine.maxOfOrNull { it.secs } ?: 0,
            lastRead = mine.maxOfOrNull { it.start + it.secs },
            secsPerPage = secsPerPage,
            secsPerDay = secsPerDay,
            daysRead = perDay.size,
            leftSecs = left,
            doneAround = done,
            bands = bands.toList(),
            estimated = mine.isEmpty() && days.orEmpty().values.any { it.est && (it.minutes ?: 0) > 0 },
        )
    }

    /** [t] with [minutes] more that no day holds, all of it worked out; a time measured is left as it is. */
    fun withUntimed(t: BookTime?, minutes: Int): BookTime? = when {
        minutes <= 0 || t != null && !t.estimated -> t
        t != null -> t.copy(seconds = t.seconds + minutes * 60L)
        else -> BookTime(minutes * 60L, 0, 0, 0, null, null, null, 0, null, null, List(20) { 0L }, estimated = true)
    }

    /** Words in an EPUB's text (runs of letters or digits), for a words-a-minute speed. */
    fun countWords(text: IntArray): Int {
        var n = 0
        var inWord = false
        for (cp in text) {
            val w = Character.isLetterOrDigit(cp)
            if (w && !inWord) n++
            inWord = w
        }
        return n
    }

    // ---- the timeline ----

    data class Entry(
        val document: String,
        val started: Boolean,
        val finished: Boolean,
        val pages: Int?,
        val minutes: Int?,
        val fromPct: Int?,
        val toPct: Int?,
    )

    data class Day(val date: LocalDate, val entries: List<Entry>)

    /**
     * Day by day, newest first: each book read that day (pages, minutes, from where to where), the
     * days books were started and finished. Days and books come from the reading days kept per book
     * and the session log; [books] maps every document and alias to its book.
     */
    fun timeline(books: Collection<Book>, readingDays: Map<String, Map<String, ReadDay>>, sessions: List<ReadingSession>,
                 zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<Day> {
        val byDoc = HashMap<String, Book>()
        for (b in books) { byDoc[b.document] = b; for (a in b.aliases) byDoc.putIfAbsent(a, b) }
        class Acc { var pages: Int? = null; var minutes: Int? = null; var secs = 0L; var from: Int? = null; var to: Int? = null; var reached: Double? = null; var started = false; var finished = false }
        val acc = HashMap<Pair<LocalDate, String>, Acc>()
        fun at(d: LocalDate, doc: String) = acc.getOrPut(d to doc) { Acc() }
        for ((doc, days) in readingDays) {
            val b = byDoc[doc] ?: continue
            for ((d, v) in days) {
                val date = runCatching { LocalDate.parse(d) }.getOrNull() ?: continue
                if ((v.pages ?: 0) <= 0 && (v.minutes ?: 0) <= 0) continue
                val a = at(date, b.document)
                v.pages?.takeIf { it > 0 }?.let { a.pages = (a.pages ?: 0) + it }
                v.minutes?.takeIf { it > 0 }?.let { a.minutes = maxOf(a.minutes ?: 0, it) }
                v.reached?.let { a.reached = maxOf(a.reached ?: 0.0, if (it > 1) it / 100 else it) }
            }
        }
        for (s in sessions) {
            val b = byDoc[s.document] ?: continue
            if (s.secs <= 0) continue
            val a = at(SessionLog.localDay(s), b.document)
            a.secs += s.secs
            if (s.toBp > 0 || s.fromBp > 0) {
                a.from = minOf(a.from ?: s.fromBp, s.fromBp)
                a.to = maxOf(a.to ?: s.toBp, s.toBp)
            }
        }
        for (b in books) {
            b.startedAt?.takeIf { it > 0 }?.let { at(java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDate(), b.document).started = true }
            b.finishedAt?.takeIf { it > 0 }?.let { at(java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDate(), b.document).finished = true }
        }
        return acc.entries.groupBy({ it.key.first }) { (k, a) ->
            val minutes = if (a.secs >= 60) Math.round(a.secs / 60.0).toInt() else a.minutes
            Entry(
                document = k.second, started = a.started, finished = a.finished, pages = a.pages, minutes = minutes,
                fromPct = a.from?.let { Math.round(it / 100.0).toInt() },
                toPct = a.to?.let { Math.round(it / 100.0).toInt() } ?: a.reached?.let { Math.round(it * 100).toInt() },
            )
        }.map { (d, list) -> Day(d, list.sortedWith(compareByDescending<Entry> { it.finished }.thenByDescending { it.minutes ?: 0 }.thenByDescending { it.pages ?: 0 })) }
            .sortedByDescending { it.date }
    }

    // ---- today, hour by hour ----

    data class Block(val document: String, val startSec: Int, val secs: Int)

    /** Today's sessions as blocks on the day (seconds since local midnight), each named by its book. */
    fun day(sessions: List<ReadingSession>, books: Collection<Book>, date: LocalDate = LocalDate.now()): List<Block> {
        val byDoc = HashMap<String, String>()
        for (b in books) { byDoc[b.document] = b.document; for (a in b.aliases) byDoc.putIfAbsent(a, b.document) }
        return sessions.filter { it.secs > 0 && SessionLog.localDay(it) == date }
            .map { Block(byDoc[it.document] ?: it.document, SessionLog.localSecond(it), it.secs.coerceAtMost(86_400 - SessionLog.localSecond(it))) }
            .sortedBy { it.startSec }
    }

    // ---- a month ----

    data class Month(val days: Map<LocalDate, List<String>>, val pages: Int, val minutes: Int, val books: Int)

    /** Which books you read on each day of [month] (most read first), and the month's totals. */
    fun month(month: java.time.YearMonth, timeline: List<Day>): Month {
        val days = timeline.filter { java.time.YearMonth.from(it.date) == month }
        val read = days.associate { d -> d.date to d.entries.filter { (it.pages ?: 0) > 0 || (it.minutes ?: 0) > 0 || it.toPct != null }.map { it.document } }
            .filterValues { it.isNotEmpty() }
        val entries = days.flatMap { it.entries }
        return Month(read, entries.sumOf { it.pages ?: 0 }, entries.sumOf { it.minutes ?: 0 }, read.values.flatten().toSet().size)
    }

    // ---- how you rate ----

    data class Ratings(val counts: List<Int>, val average: Double, val rated: Int, val most: Double?)

    /** Your stars in half-star steps (0.5 to 5), the average, and the rating you give most. */
    fun ratings(books: Collection<Book>): Ratings? {
        val rs = books.mapNotNull { it.rating?.takeIf { r -> r > 0 } }
        if (rs.size < 3) return null
        val counts = IntArray(10)
        for (r in rs) counts[(Math.round(r * 2).toInt() - 1).coerceIn(0, 9)]++
        val most = counts.withIndex().maxByOrNull { it.value }?.index?.let { (it + 1) / 2.0 }
        return Ratings(counts.toList(), rs.average(), rs.size, most)
    }
}
