package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\\s+")

/** The Library's status tabs and numbers, as the companion app's library page has them. */
object Shelves {
    val tabs = listOf(ReadStatus.READING, ReadStatus.PAUSED, ReadStatus.FINISHED, ReadStatus.DNF)

    /** The tab a book sits under. A book with no status is being read; Want to Read has no tab. */
    fun tabOf(b: Book): ReadStatus? = when (b.status) {
        null, ReadStatus.READING -> ReadStatus.READING
        ReadStatus.TO_READ -> null
        else -> b.status
    }

    fun counts(books: Collection<Book>): Map<ReadStatus, Int> =
        tabs.associateWith { t -> books.count { tabOf(it) == t } }

    enum class Sort(val label: String) { RECENT("Recent"), TITLE("Title"), AUTHOR("Author"), PROGRESS("Progress") }

    /**
     * A tab's books. Recent is newest first by what the tab is about (when it was finished for
     * Finished, the last sync otherwise); [query] matches title or author, any word order.
     */
    fun shown(books: Collection<Book>, tab: ReadStatus, sort: Sort = Sort.RECENT, query: String = "", homes: Map<String, String> = emptyMap()): List<Book> {
        val words = query.lowercase().split(RX_1).filter { it.isNotEmpty() }
        // Searched by title, author, or the shelf at home it stands on ("living room").
        val on = books.filter { b ->
            tabOf(b) == tab && words.all { w ->
                (b.title ?: "").lowercase().contains(w) || (b.author ?: "").lowercase().contains(w) || (homes[b.document] ?: "").lowercase().contains(w)
            }
        }
        return when (sort) {
            Sort.RECENT -> if (tab == ReadStatus.FINISHED) on.sortedByDescending { it.finishDay ?: 0L }
                else on.sortedByDescending { it.timestamp }
            Sort.TITLE -> on.sortedBy { (it.title ?: "").lowercase().removePrefix("the ").removePrefix("a ") }
            Sort.AUTHOR -> on.sortedWith(compareBy({ (it.author ?: "\uFFFF").lowercase() }, { (it.title ?: "").lowercase() }))
            Sort.PROGRESS -> on.sortedByDescending { it.percentage }
        }
    }

    /**
     * Print pages read in one book: crosspoint-sync's own count, else the page you're on (a
     * physical book, or progress set by page), else progress × page count (all of it when
     * finished). Null when the book has no page count. Want to Read counts nothing.
     */
    fun pagesOf(b: Book): Int? {
        if (b.status == ReadStatus.TO_READ) return 0
        b.pagesRead?.let { return it }
        val pages = b.pageCount ?: return null
        if (b.status == ReadStatus.FINISHED) return pages
        b.currentPage?.let { return it.coerceIn(0, pages) }
        return Math.round(b.percentage.coerceIn(0.0, 1.0) * pages).toInt()
    }

    /** "2026-10" for [now] in this phone's time zone. */
    fun month(now: Long = System.currentTimeMillis()): String = day(now).take(7)

    /** "October" for [now]. */
    fun monthName(now: Long = System.currentTimeMillis()): String =
        java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).month
            .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())

    /** The last two asked for: all of the library, and the part your stats count ([counted]). */
    @Volatile private var daysCache: List<Triple<Any, Any, Map<String, Int>>> = emptyList()

    /**
     * Pages read each day ("2026-11-19" -> pages): what this app counted, and the days your history
     * brought in (each book's reading days, from KOReader, Hardcover, Seekquel…), the larger for a
     * day where both have it. A day with minutes but no pages counts as 1, so it keeps a streak. A
     * day you cleared stays at none.
     */
    fun allDays(s: Snapshot): Map<String, Int> {
        daysCache.firstOrNull { (a, b, _) -> a === s.pagesByDay && b === s.readingDays }?.let { return it.third }
        val out = HashMap<String, Int>()
        for (days in s.readingDays.values) for ((d, v) in days) {
            val p = v.pages ?: if ((v.minutes ?: 0) > 0) 1 else 0
            if (p > 0) out[d] = (out[d] ?: 0) + p
        }
        for ((d, p) in s.pagesByDay) out[d] = maxOf(out[d] ?: 0, p)
        for (d in s.pagesCleared) out[d] = 0
        daysCache = (listOf(Triple(s.pagesByDay, s.readingDays, out)) + daysCache).take(2)
        return out
    }

    /**
     * Pages read this month: the days so far this month ([allDays]: counted here, and from your
     * books' reading days), with today's live count ([today]) in place of today's saved one.
     */
    fun pagesThisMonth(s: Snapshot, today: Int?, now: Long = System.currentTimeMillis()): Int {
        val m = month(now)
        val d = day(now)
        val earlier = allDays(s).filterKeys { it.startsWith(m) && it != d }.values.sum()
        return earlier + (today ?: s.pagesByDay[d] ?: 0)
    }

    /**
     * Days in a row with pages read, up to today (today counts once it has pages; until then the
     * streak still stands from yesterday). [today] is today's live count, when known.
     */
    fun streak(s: Snapshot, today: Int?, now: Long = System.currentTimeMillis()): Int {
        val zone = java.time.ZoneId.systemDefault()
        var d = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val all = allDays(s)
        fun pages(day: java.time.LocalDate): Int =
            if (day.toString() == day(now)) (today ?: s.pagesByDay[day.toString()] ?: 0).let { maxOf(it, all[day.toString()] ?: 0) } else (all[day.toString()] ?: 0)
        if (pages(d) <= 0) d = d.minusDays(1)
        var n = 0
        while (pages(d) > 0 && n < 3650) { n++; d = d.minusDays(1) }
        return n
    }

    /** Books finished this month (by their finish date, else when they were last read). */
    fun finishedThisMonth(books: Collection<Book>, now: Long = System.currentTimeMillis()): Int {
        val m = month(now)
        return books.count { b ->
            b.status == ReadStatus.FINISHED &&
                b.finishDay?.let { t -> month(t * 1000) == m } == true
        }
    }

    /** Print pages read across the library, every book with a page count; null when none has one. */
    fun pagesRead(books: Collection<Book>): Int? {
        val known = books.mapNotNull { pagesOf(it) }
        return if (known.isEmpty()) null else known.sum()
    }

    /** "2026-10-28" for [now] in this phone's time zone: the day pages are counted under. */
    fun day(now: Long = System.currentTimeMillis()): String =
        java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()

    fun startOfDay(now: Long = System.currentTimeMillis()): Long {
        val zone = java.time.ZoneId.systemDefault()
        return java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toEpochSecond()
    }

    /** True if this book was finished or last read on a date prior to today. */
    fun isBeforeToday(b: Book, startOfDay: Long): Boolean {
        if (b.held) return true
        if (b.status == ReadStatus.FINISHED) {
            val finished = b.finishedAt ?: b.timestamp
            return finished < startOfDay
        }
        return b.timestamp < startOfDay
    }

    /** Print pages read across all books whose reading activity was before today. */
    fun pagesBeforeToday(books: Collection<Book>, now: Long = System.currentTimeMillis()): Int {
        val start = startOfDay(now)
        return books.filter { isBeforeToday(it, start) }.mapNotNull { pagesOf(it) }.sum()
    }

    /**
     * Today's pages, book by book: how far each book with a page count moved since today began
     * (its share then, or where it stood when last seen yesterday), times its pages. So only real
     * reading counts: a book that arrives today (an import, a new sync, a copy merged in) starts
     * where it already is, unless you started it today; a page count set or changed adds nothing;
     * a book read again counts from where it went back to. Keeps two months of days.
     */
    fun recordPages(s: Snapshot, now: Long = System.currentTimeMillis()): Snapshot {
        val today = day(now)
        val sod = startOfDay(now)
        val newDay = s.pagesDay != today
        val firstRun = s.pagesStartF.isEmpty() && s.pagesLastF.isEmpty()
        val starts = HashMap<String, Double>()
        val last = HashMap<String, Double>()
        var read = 0.0
        // Pages read on an earlier day but synced only today (read before midnight, synced after):
        // they belong to the day they were read, so a streak doesn't lose that day.
        val late = HashMap<String, Double>()
        // The same, for the books left out of your stats: each one's own, so it can be taken off.
        val outNow = HashMap<String, Int>(); val outLate = HashMap<Pair<String, String>, Int>()
        for (b in s.books.values) {
            if (b.held) continue
            val pages = b.pageCount?.takeIf { it > 0 } ?: continue
            val f = when (b.status) {
                ReadStatus.FINISHED -> 1.0
                ReadStatus.TO_READ -> 0.0
                else -> b.percentage.coerceIn(0.0, 1.0)
            }
            // A book last moved before today (read yesterday, synced only now) starts the day where it
            // is; what it moved since the last count goes to the day it was read on.
            if (b.timestamp in 1 until sod) {
                val was = s.pagesLastF[b.document] ?: (if (newDay) null else s.pagesStartF[b.document])
                if (was != null && f > was) {
                    val on = day(b.timestamp * 1000)
                    if (on != today) {
                        late[on] = (late[on] ?: 0.0) + (f - was) * pages
                        if (b.uncounted) outLate[b.document to on] = Math.round((f - was) * pages).toInt()
                    }
                }
            }
            var start = (if (newDay && b.timestamp >= sod) s.pagesLastF[b.document] else if (newDay || b.timestamp in 1 until sod) f else s.pagesStartF[b.document])
                // Not seen before: where it is now, unless you started it today (then from the start).
                ?: if (!firstRun && (b.startedAt ?: 0L) >= sod) 0.0 else f
            // Gone back (read again, or a position moved back): today counts from there.
            if (f < start) start = f
            read += (f - start) * pages
            if (b.uncounted) outNow[b.document] = Math.round((f - start) * pages).toInt()
            starts[b.document] = start
            last[b.document] = f
        }
        val counted = Math.round(read).toInt()
        val todayPages = when {
            today in s.pagesCleared -> 0
            // The first count by this way: what was already counted today stands until something moves.
            firstRun -> maxOf(counted, s.pagesByDay[today] ?: 0)
            else -> counted
        }
        // Every day kept (a number a day: years of them are a few kilobytes).
        val earlier = late.filterKeys { it !in s.pagesCleared }.mapValues { (d, v) -> (s.pagesByDay[d] ?: 0) + Math.round(v).toInt() }.filterValues { it > 0 }
        val days = s.pagesByDay + earlier + (today to todayPages)
        return s.copy(
            pagesTotal = pagesRead(s.books.values), pagesDay = today, pagesByDay = days,
            pagesStartF = starts, pagesLastF = last,
            pagesCleared = s.pagesCleared,
            extras = if (s.books.values.any { it.uncounted }) Counted.noted(s, today, outNow, outLate) else s.extras,
        )
    }

    /** Today's pages as [recordPages] counts them, without saving anything (for the screens). */
    fun todayPages(s: Snapshot, now: Long = System.currentTimeMillis()): Int? {
        if (s.books.values.none { (it.pageCount ?: 0) > 0 }) return null
        return recordPages(s, now).pagesByDay[day(now)]
    }

    /** A day that wasn't reading (an import or a fix counted as pages): set to none, and kept that way. */
    fun clearDay(s: Snapshot, day: String): Snapshot =
        s.copy(pagesByDay = s.pagesByDay + (day to 0), pagesCleared = s.pagesCleared + day)

    /** A CrossPoint book that looks like another synced copy of itself, for the merge hint. */
    fun firstDuplicate(books: Collection<Book>): Book? {
        val own = books.filter { it.origin == null }.sortedByDescending { it.timestamp }
        return own.firstOrNull { b -> own.any { BookEditor.looksLikeSame(b, it) } }
    }
}
