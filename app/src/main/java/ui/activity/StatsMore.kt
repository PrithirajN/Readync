package io.github.prithirajn.readync.ui

import androidx.compose.runtime.Immutable
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.Insights
import io.github.prithirajn.readync.sync.Matcher
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The Stats tab's planning and "about you" numbers (4 Dec): when each book you're reading will be
 * done, what your goal needs, your to-read pile, your series, this month against last, how fast you
 * read, how your stars sit against other readers', how your taste is moving, where you give up, the
 * stamps you've earned, what you read on this day in other years, and your pages made physical.
 * All worked out with [ActivityData], off the main thread.
 */
@Immutable
internal class StatsMore(
    val forecasts: List<Forecast>,
    val pace: GoalPace?,
    val pile: Pile?,
    val series: List<SeriesRun>,
    val months: MonthCompare,
    val speed: Speed?,
    val crowd: Crowd?,
    val drift: Drift?,
    val dnf: DnfPattern?,
    val stamps: List<Milestone>,
    val onThisDay: List<OnThisDay>,
    val scale: FunScale?,
    val recap: WeekRecap,
) {
    /** A book you're reading: pages left, your recent pace on it, and when that gets you to the end. */
    data class Forecast(val book: Book, val left: Int, val perDay: Double, val eta: LocalDate?, val target: LocalDate?, val needPerDay: Int?)

    /** The year's goal in pages a day: books still to go, the days left, and where your pace lands you. */
    data class GoalPace(val goal: Int, val done: Int, val ahead: Int, val toGo: Int, val daysLeft: Int, val pagesPerDayNeeded: Int, val projected: Int, val avgPages: Int, val usualPerDay: Int)

    /** Your to-read list: its size, the book waiting longest, how long the lot would take, and quick ones. */
    data class Pile(val count: Int, val oldest: Book?, val oldestDays: Int, val pages: Int, val daysToClear: Int?, val quick: List<Book>)

    /** One series: how far you are, and what's next (on your list, out, or coming, with its day). */
    data class SeriesRun(val name: String, val read: Int, val upTo: String?, val reading: Book?, val next: String?, val nextState: String?, val nextAt: Long?, val cover: String?, val lastAt: Long)

    /** This month so far against last month to the same day. */
    data class MonthCompare(val rows: List<Metric>, val thisName: String, val lastName: String)
    data class Metric(val label: String, val now: Int, val before: Int, val unit: String = "")

    /** Pages an hour, overall and by genre (from days with both pages and minutes kept). */
    data class Speed(val overall: Int, val byGenre: List<Pair<String, Int>>, val hours: Int)

    /** Your stars against other readers' average: how far off on the whole, and where you differ most. */
    data class Crowd(val books: Int, val diff: Double, val higher: List<Triple<Book, Double, Double>>, val lower: List<Triple<Book, Double, Double>>)

    /** Your genre mix by month (last six), and the genre whose share has grown most. */
    data class Drift(val months: List<Pair<String, Map<String, Int>>>, val genres: List<String>, val rising: String?, val falling: String?)

    /** How far in you usually give up, and the genres you set aside most. */
    data class DnfPattern(val count: Int, val medianPercent: Int, val genres: List<Triple<String, Int, Int>>)

    /** A stamp: earned on [at] (epoch day) or not yet, with how far along. */
    data class Milestone(val id: String, val title: String, val line: String, val at: LocalDate?, val progress: Float)

    data class OnThisDay(val yearsAgo: Int, val book: Book, val what: String, val highlight: String?)

    /** This year's pages as a stack, and as a famous long book read over. */
    data class FunScale(val pages: Int, val stackCm: Double, val likeA: String, val lotr: Double, val hours: Int)

    /** Monday to Sunday of the week just gone (or this week), for the Sunday recap. */
    data class WeekRecap(val from: LocalDate, val pages: Int, val days: Int, val minutes: Int, val finished: List<Book>, val best: Pair<LocalDate, Int>?, val highlight: Pair<String, Book?>?, val streak: Int, val change: Int?)

    companion object {
        private val zone: ZoneId get() = ZoneId.systemDefault()
        private fun day(sec: Long?): LocalDate? = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }

        /** Pages a book's print edition has, or a fair guess. */
        private fun pagesOf(b: Book, fallback: Int = 350) = b.pageCount?.takeIf { it > 0 } ?: fallback

        /** The book's main genre, plainly named, from its facts or its title's tags. */
        fun genreOf(s: Snapshot, b: Book): String? {
            val g = s.facts[b.document]?.genres?.firstOrNull { it.isNotBlank() && !it.equals("fiction", true) } ?: b.titleTags.firstOrNull()
            return g?.trim()?.replace('-', ' ')?.split(' ')?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
        }

        /** [whole]: the library with the books left out of the stats in it, for what isn't a count (what's next, days in a row). */
        fun of(s: Snapshot, all: Map<String, Int>, year: Insights.Year, streak: Int, today: LocalDate, whole: Snapshot = s): StatsMore {
            val every = if (whole === s) null else whole.books.values.filter { !it.isMangaOrComic }
            val books = s.books.values.filter { !it.isMangaOrComic }
            return StatsMore(
                forecasts = runCatching { forecasts(whole, every ?: books, today) }.getOrDefault(emptyList()),
                pace = runCatching { pace(year, all, today) }.getOrNull(),
                pile = runCatching { pile(books, all, today) }.getOrNull(),
                series = runCatching { series(whole, every ?: books) }.getOrDefault(emptyList()),
                months = runCatching { months(s, books, all, today) }.getOrDefault(MonthCompare(emptyList(), "", "")),
                speed = runCatching { speed(s, books) }.getOrNull(),
                crowd = runCatching { crowd(s, books) }.getOrNull(),
                drift = runCatching { drift(s, books, today) }.getOrNull(),
                dnf = runCatching { dnf(s, books) }.getOrNull(),
                stamps = runCatching { stamps(s, books, all, if (whole === s) all else io.github.prithirajn.readync.sync.Shelves.allDays(whole)) }.getOrDefault(emptyList()),
                onThisDay = runCatching { onThisDay(s, today) }.getOrDefault(emptyList()),
                scale = runCatching { scale(s, year, today) }.getOrNull(),
                recap = recap(s, all, streak, today),
            )
        }

        // ---- Now ----

        private fun forecasts(s: Snapshot, books: List<Book>, today: LocalDate): List<Forecast> {
            val since = today.minusDays(13)
            return books.filter { it.status == ReadStatus.READING && !it.held }.mapNotNull { b ->
                val total = b.pageCount?.takeIf { it > 0 } ?: return@mapNotNull null
                val read = (b.pagesRead ?: b.currentPage ?: Math.round(b.percentage * total).toInt()).coerceIn(0, total)
                val left = total - read
                if (left <= 0) return@mapNotNull null
                val days = s.readingDays[b.document].orEmpty()
                val recent = days.entries.sumOf { (k, v) -> if (runCatching { !LocalDate.parse(k).isBefore(since) }.getOrDefault(false)) (v.pages ?: 0) else 0 }
                // Your pace on this book over the last fortnight, from the first day you read it in that time.
                val first = days.keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.filter { !it.isBefore(since) }.minOrNull()
                val span = first?.let { ChronoUnit.DAYS.between(it, today).toInt() + 1 } ?: 14
                val perDay = if (recent > 0) recent.toDouble() / span.coerceIn(3, 14) else 0.0
                val eta = if (perDay >= 1) today.plusDays(Math.ceil(left / perDay).toLong().coerceAtMost(3650)) else null
                val target = s.extras["finishBy:${b.document}"]?.toLongOrNull()?.let { LocalDate.ofEpochDay(it) }?.takeIf { !it.isBefore(today) }
                val need = target?.let { t -> Math.ceil(left / (ChronoUnit.DAYS.between(today, t) + 1).toDouble()).toInt() }
                Forecast(b, left, perDay, eta, target, need)
            }.sortedWith(compareBy<Forecast> { it.eta == null }.thenBy { it.eta }.thenByDescending { it.book.timestamp })
        }

        // ---- Your year ----

        private fun pace(y: Insights.Year, all: Map<String, Int>, today: LocalDate): GoalPace? {
            if (y.goal <= 0) return null
            val daysLeft = (today.lengthOfYear() - today.dayOfYear + 1).coerceAtLeast(1)
            val avgPages = if (y.count > 0 && y.pages > 0) y.pages / y.count else 350
            val toGo = (y.goal - y.count).coerceAtLeast(0)
            val projected = Math.round(y.count * today.lengthOfYear().toDouble() / today.dayOfYear).toInt()
            val from = today.minusDays(89).toString()
            val usual = Math.round(all.filterKeys { it >= from && it <= today.toString() }.values.sum() / 90.0).toInt()
            return GoalPace(y.goal, y.count, y.ahead ?: 0, toGo, daysLeft, Math.ceil(toGo * avgPages / daysLeft.toDouble()).toInt(), projected, avgPages, usual)
        }

        private fun scale(s: Snapshot, y: Insights.Year, today: LocalDate): FunScale? {
            if (y.pages <= 0) return null
            // About a tenth of a millimetre a page (a leaf is two pages, about 0.2 mm).
            val cm = y.pages * 0.01
            val likeA = listOf(
                10.0 to "a coffee mug", 25.0 to "a house cat", 45.0 to "a fire hydrant", 75.0 to "a kitchen counter",
                110.0 to "a golden retriever standing tall", 180.0 to "a bookshelf", 250.0 to "a doorway",
                550.0 to "a giraffe", 700.0 to "a two-storey house", 1500.0 to "a five-storey building", 4600.0 to "Big Ben's clock tower",
            ).lastOrNull { cm >= it.first * 0.9 }?.second ?: "a teacup"
            val yearStart = today.withDayOfYear(1).toString()
            var mins = 0
            for (days in s.readingDays.values) for ((k, v) in days) if (k >= yearStart) mins += v.minutes ?: 0
            // Books finished this year with no time kept: worked out from their pages.
            val paces = io.github.prithirajn.readync.sync.ReadPace.paces(s)
            mins += s.books.values.filter { it.status == ReadStatus.FINISHED && (day(it.finishDay)?.toString() ?: "") >= yearStart }.sumOf { io.github.prithirajn.readync.sync.ReadPace.untimed(s, it, paces) }
            return FunScale(y.pages, cm, likeA, y.pages / 1216.0, mins / 60)
        }

        // ---- Up next ----

        private fun pile(books: List<Book>, all: Map<String, Int>, today: LocalDate): Pile? {
            val tbr = books.filter { it.status == ReadStatus.TO_READ }
            if (tbr.isEmpty()) return null
            val oldest = tbr.filter { it.timestamp > 0 }.minByOrNull { it.timestamp }
            val oldestDays = oldest?.let { ChronoUnit.DAYS.between(day(it.timestamp) ?: today, today).toInt() } ?: 0
            val pages = tbr.sumOf { pagesOf(it) }
            val from = today.minusDays(89).toString()
            val perDay = all.filterKeys { it >= from && it <= today.toString() }.values.sum() / 90.0
            val quick = tbr.filter { (it.pageCount ?: 0) in 1..260 }.sortedBy { it.pageCount }.take(3)
            return Pile(tbr.size, oldest, oldestDays, pages, if (perDay >= 1) Math.ceil(pages / perDay).toInt() else null, quick)
        }

        private fun series(s: Snapshot, books: List<Book>): List<SeriesRun> {
            val now = System.currentTimeMillis() / 1000
            val bySeries = books.mapNotNull { b -> s.facts[b.document]?.series?.takeIf { it.isNotBlank() }?.let { it to b } }.groupBy({ Matcher.baseTitle(it.first) }, { it })
            return bySeries.mapNotNull { (key, pairs) ->
                val name = pairs.first().first
                val list = pairs.map { it.second }
                val num = { b: Book -> s.facts[b.document]?.seriesNumber?.toDoubleOrNull() }
                val done = list.filter { it.status == ReadStatus.FINISHED }
                val reading = list.firstOrNull { it.status == ReadStatus.READING || it.status == ReadStatus.PAUSED }
                if (done.isEmpty() && reading == null) return@mapNotNull null
                val top = (done.mapNotNull(num) + listOfNotNull(reading?.let(num))).maxOrNull()
                val nextNo = top?.let { Math.floor(it).toInt() + 1 }
                var next: String? = null; var state: String? = null; var at: Long? = null
                if (reading != null) { next = reading.displayTitle; state = "reading"; at = null }
                else if (nextNo != null) {
                    val onList = list.firstOrNull { it.status == ReadStatus.TO_READ && num(it)?.let { n -> Math.floor(n).toInt() == nextNo } == true }
                    val rel = s.releases.values.filter { !it.skipped && Matcher.baseTitle(it.series) == key && it.number?.toDoubleOrNull()?.let { n -> Math.floor(n).toInt() == nextNo } == true }.minByOrNull { it.date ?: Long.MAX_VALUE }
                    when {
                        onList != null -> { next = onList.displayTitle; state = "on your list" }
                        rel != null -> { next = rel.title; state = if (rel.isOut(now)) "out" else "coming"; at = rel.date }
                        else -> { next = "Book $nextNo"; state = null }
                    }
                }
                val last = list.maxOf { it.finishDay ?: it.timestamp }
                SeriesRun(name, done.size, top?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }, reading, next, state, at, (reading ?: done.maxByOrNull { it.finishDay ?: 0 })?.coverUrl, last)
            }.sortedWith(compareByDescending<SeriesRun> { it.nextState == "out" }.thenByDescending { it.reading != null }.thenByDescending { it.lastAt }).take(8)
        }

        // ---- Patterns ----

        private fun months(s: Snapshot, books: List<Book>, all: Map<String, Int>, today: LocalDate): MonthCompare {
            val thisStart = today.withDayOfMonth(1)
            val lastStart = thisStart.minusMonths(1)
            val lastEnd = lastStart.plusDays((today.dayOfMonth - 1).toLong().coerceAtMost(lastStart.lengthOfMonth() - 1L))
            fun inRange(d: LocalDate, a: LocalDate, b: LocalDate) = !d.isBefore(a) && !d.isAfter(b)
            fun pages(a: LocalDate, b: LocalDate) = all.entries.sumOf { (k, v) -> runCatching { LocalDate.parse(k) }.getOrNull()?.takeIf { inRange(it, a, b) }?.let { v } ?: 0 }
            fun daysRead(a: LocalDate, b: LocalDate) = all.count { (k, v) -> v > 0 && runCatching { inRange(LocalDate.parse(k), a, b) }.getOrDefault(false) }
            fun minutes(a: LocalDate, b: LocalDate): Pair<Int, Int> {
                val perDay = HashMap<String, Int>()
                for (d in s.readingDays.values) for ((k, v) in d) { val m = v.minutes ?: 0; if (m > 0 && runCatching { inRange(LocalDate.parse(k), a, b) }.getOrDefault(false)) perDay[k] = (perDay[k] ?: 0) + m }
                return perDay.values.sum() to perDay.size
            }
            fun finished(a: LocalDate, b: LocalDate) = books.count { it.status == ReadStatus.FINISHED && day(it.finishDay)?.let { d -> inRange(d, a, b) } == true }
            val hl = runCatching { Highlights.all(s) }.getOrDefault(emptyList())
            fun marked(a: LocalDate, b: LocalDate) = hl.count { day(it.clip.createdAt)?.let { d -> inRange(d, a, b) } == true }
            val (mNow, dNow) = minutes(thisStart, today)
            val (mBefore, dBefore) = minutes(lastStart, lastEnd)
            val rows = buildList {
                add(Metric("Pages", pages(thisStart, today), pages(lastStart, lastEnd)))
                add(Metric("Days read", daysRead(thisStart, today), daysRead(lastStart, lastEnd)))
                add(Metric("Books finished", finished(thisStart, today), finished(lastStart, lastEnd)))
                if (mNow + mBefore > 0) {
                    add(Metric("Time reading", mNow, mBefore, "min"))
                    add(Metric("Average sitting", if (dNow > 0) mNow / dNow else 0, if (dBefore > 0) mBefore / dBefore else 0, "min"))
                }
                add(Metric("Highlights", marked(thisStart, today), marked(lastStart, lastEnd)))
            }
            val f = java.time.format.DateTimeFormatter.ofPattern("MMMM")
            return MonthCompare(rows, today.format(f), lastStart.format(f))
        }

        private fun speed(s: Snapshot, books: List<Book>): Speed? {
            var pages = 0; var mins = 0
            val byGenre = HashMap<String, IntArray>()
            for (b in books) {
                var bp = 0; var bm = 0
                for (v in s.readingDays[b.document].orEmpty().values) {
                    val p = v.pages ?: 0; val m = v.minutes ?: 0
                    // A day's pages over its minutes, only where both look like real reading (not a skim or a jump).
                    if (p > 0 && m >= 5 && p / m.toDouble() <= 4.0) { bp += p; bm += m }
                }
                if (bm == 0) continue
                pages += bp; mins += bm
                genreOf(s, b)?.let { g -> byGenre.getOrPut(g) { IntArray(2) }.let { it[0] += bp; it[1] += bm } }
            }
            if (mins < 60) return null
            val genres = byGenre.filter { it.value[1] >= 60 }.map { (g, v) -> g to Math.round(v[0] * 60.0 / v[1]).toInt() }.sortedByDescending { it.second }
            return Speed(Math.round(pages * 60.0 / mins).toInt(), genres.take(6), mins / 60)
        }

        // ---- You ----

        private fun crowd(s: Snapshot, books: List<Book>): Crowd? {
            val pts = books.mapNotNull { b ->
                val mine = b.rating ?: return@mapNotNull null
                val theirs = s.facts[b.document]?.let { f -> f.ratings["Goodreads"] ?: f.rating } ?: return@mapNotNull null
                Triple(b, mine, theirs)
            }
            if (pts.size < 3) return null
            val diff = pts.map { it.second - it.third }.average()
            val higher = pts.filter { it.second - it.third >= 0.75 }.sortedByDescending { it.second - it.third }.take(3)
            val lower = pts.filter { it.third - it.second >= 0.75 }.sortedByDescending { it.third - it.second }.take(3)
            return Crowd(pts.size, diff, higher, lower)
        }

        private fun drift(s: Snapshot, books: List<Book>, today: LocalDate): Drift? {
            val first = today.withDayOfMonth(1).minusMonths(5)
            val done = books.filter { it.status == ReadStatus.FINISHED }.mapNotNull { b -> day(b.finishDay)?.takeIf { !it.isBefore(first) }?.let { d -> d to genreOf(s, b) } }.filter { it.second != null }
            if (done.size < 4) return null
            val top = done.groupingBy { it.second!! }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key }
            val f = java.time.format.DateTimeFormatter.ofPattern("MMM")
            val months = (0..5).map { i ->
                val m = first.plusMonths(i.toLong())
                val inMonth = done.filter { it.first.year == m.year && it.first.month == m.month }
                m.format(f) to inMonth.groupingBy { if (it.second in top) it.second!! else "Other" }.eachCount()
            }
            fun share(range: IntRange, g: String): Double {
                val total = range.sumOf { months[it].second.values.sum() }
                return if (total == 0) 0.0 else range.sumOf { months[it].second[g] ?: 0 } / total.toDouble()
            }
            val change = top.map { g -> g to share(3..5, g) - share(0..2, g) }
            val rising = change.filter { it.second >= 0.15 }.maxByOrNull { it.second }?.first
            val falling = change.filter { it.second <= -0.15 }.minByOrNull { it.second }?.first
            return Drift(months, top, rising, falling)
        }

        private fun dnf(s: Snapshot, books: List<Book>): DnfPattern? {
            val set = books.filter { it.status == ReadStatus.DNF }
            if (set.size < 2) return null
            val pcts = set.map { it.percent }.sorted()
            val median = pcts[pcts.size / 2]
            val counts = HashMap<String, IntArray>()
            for (b in books) {
                if (b.status != ReadStatus.DNF && b.status != ReadStatus.FINISHED) continue
                val g = genreOf(s, b) ?: continue
                val a = counts.getOrPut(g) { IntArray(2) }
                if (b.status == ReadStatus.DNF) a[0]++ else a[1]++
            }
            val genres = counts.filter { it.value[0] > 0 && it.value[0] + it.value[1] >= 3 }.map { (g, v) -> Triple(g, v[0], v[0] + v[1]) }
                .sortedByDescending { it.second.toDouble() / it.third }.take(3)
            return DnfPattern(set.size, median, genres)
        }

        // ---- Stamps ----

        private fun stamps(s: Snapshot, books: List<Book>, all: Map<String, Int>, everyDay: Map<String, Int>): List<Milestone> {
            val out = ArrayList<Milestone>()
            val days = all.mapNotNull { (k, v) -> runCatching { LocalDate.parse(k) }.getOrNull()?.takeIf { v > 0 }?.let { it to v } }.sortedBy { it.first }
            // Pages, the day the running total crossed each mark.
            var sum = 0
            val crossed = HashMap<Int, LocalDate>()
            val pageMarks = listOf(1_000, 5_000, 10_000, 25_000, 50_000, 100_000)
            for ((d, p) in days) { val before = sum; sum += p; for (m in pageMarks) if (before < m && sum >= m) crossed[m] = d }
            for (m in pageMarks) out += Milestone("pages$m", String.format(java.util.Locale.US, "%,d pages", m), "Pages read, all told", crossed[m], (sum / m.toFloat()).coerceAtMost(1f))
            // Books finished.
            val fin = books.filter { it.status == ReadStatus.FINISHED }.mapNotNull { day(it.finishDay) }.sorted()
            for (m in listOf(10, 25, 50, 100, 250)) out += Milestone("books$m", "$m books", "Books finished", fin.getOrNull(m - 1), (fin.size / m.toFloat()).coerceAtMost(1f))
            // Runs of days in a row.
            var run = 0; var prev: LocalDate? = null; var longest = 0
            val runAt = HashMap<Int, LocalDate>()
            for (d in everyDay.mapNotNull { (k, v) -> runCatching { LocalDate.parse(k) }.getOrNull()?.takeIf { v > 0 } }.sorted()) { run = if (prev != null && d == prev.plusDays(1)) run + 1 else 1; prev = d; longest = maxOf(longest, run); for (m in listOf(7, 30, 100, 365)) if (run == m && m !in runAt) runAt[m] = d }
            for (m in listOf(7, 30, 100, 365)) out += Milestone("streak$m", "$m days running", "Days in a row with reading", runAt[m], (longest / m.toFloat()).coerceAtMost(1f))
            // A big day.
            val bigDay = days.firstOrNull { it.second >= 100 }?.first
            out += Milestone("day100", "100-page day", "A hundred pages or more in one day", bigDay, ((days.maxOfOrNull { it.second } ?: 0) / 100f).coerceAtMost(1f))
            // A doorstopper.
            val door = books.filter { it.status == ReadStatus.FINISHED && (it.pageCount ?: 0) >= 700 }.mapNotNull { day(it.finishDay) }.minOrNull()
            out += Milestone("door", "Doorstopper", "Finished a book of 700 pages or more", door, if (door != null) 1f else ((books.filter { it.status == ReadStatus.FINISHED }.maxOfOrNull { it.pageCount ?: 0 } ?: 0) / 700f).coerceAtMost(1f))
            // Highlights.
            val hl = runCatching { Highlights.all(s) }.getOrDefault(emptyList()).mapNotNull { day(it.clip.createdAt) }.sorted()
            for (m in listOf(100, 500, 1_000)) out += Milestone("hl$m", String.format(java.util.Locale.US, "%,d highlights", m), "Passages marked", hl.getOrNull(m - 1), (hl.size / m.toFloat()).coerceAtMost(1f))
            // Many genres.
            val genreDays = books.filter { it.status == ReadStatus.FINISHED }.mapNotNull { b -> genreOf(s, b)?.let { g -> g to (day(b.finishDay) ?: LocalDate.MIN) } }
            val firstOf = genreDays.groupBy({ it.first }, { it.second }).mapValues { it.value.min() }.values.sorted()
            out += Milestone("genres10", "Ten genres", "Finished books in ten different genres", firstOf.getOrNull(9)?.takeIf { it != LocalDate.MIN }, (firstOf.size / 10f).coerceAtMost(1f))
            // Night owl: from your device's measured sessions.
            val w = io.github.prithirajn.readync.sync.ReadingSessions.fromJson(s.extras[io.github.prithirajn.readync.sync.ReadingSessions.KEY])
            val owl = w != null && w.totalMin >= 300 && w.nightShare >= 40
            out += Milestone("owl", "Night owl", "Most of your reading after 9 pm", if (owl) day(w!!.at) else null, if (w == null || w.totalMin == 0) 0f else minOf(w.nightShare / 40f, w.totalMin / 300f).coerceAtMost(if (owl) 1f else 0.99f))
            // The year's goal.
            val goal = s.settings.yearGoal
            if (goal > 0) {
                val y = LocalDate.now().year
                val thisYear = fin.filter { it.year == y }
                out += Milestone("goal$y", "$y goal met", "$goal books this year", thisYear.getOrNull(goal - 1), (thisYear.size / goal.toFloat()).coerceAtMost(1f))
            }
            return out
        }

        // ---- On this day ----

        private fun onThisDay(s: Snapshot, today: LocalDate): List<OnThisDay> {
            val out = ArrayList<OnThisDay>()
            val hl = runCatching { Highlights.all(s) }.getOrDefault(emptyList())
            for (ago in 1..10) {
                val d = today.minusYears(ago.toLong())
                val key = d.toString()
                val near = (d.minusDays(1)..d.plusDays(1))
                val book = s.books.values.firstOrNull { b -> day(b.finishDay) == d }?.let { it to "finished" }
                    ?: s.books.values.firstOrNull { b -> day(b.startedAt) == d }?.let { it to "started" }
                    ?: s.books.values.firstOrNull { b -> (s.readingDays[b.document]?.get(key)?.pages ?: 0) > 0 }?.let { it to "was reading" }
                    ?: continue
                val clip = hl.firstOrNull { it.clip.document == book.first.document && day(it.clip.createdAt)?.let { c -> c in near } == true }
                    ?: hl.firstOrNull { day(it.clip.createdAt)?.let { c -> c in near } == true }
                out += OnThisDay(ago, book.first, book.second, clip?.clip?.text?.trim()?.take(240))
            }
            return out
        }

        // ---- The week's recap ----

        /** The week to recap: on Sunday this week (it's ending), other days the week just gone. */
        fun recap(s: Snapshot, all: Map<String, Int>, streak: Int, today: LocalDate): WeekRecap {
            val monday = today.minusDays((today.dayOfWeek.value - 1).toLong()).let { if (today.dayOfWeek == java.time.DayOfWeek.SUNDAY) it else it.minusWeeks(1) }
            val sunday = monday.plusDays(6)
            val days = (0..6).map { monday.plusDays(it.toLong()) }
            val pages = days.map { it to (all[it.toString()] ?: 0) }
            val before = (0..6).sumOf { all[monday.minusWeeks(1).plusDays(it.toLong()).toString()] ?: 0 }
            var mins = 0
            for (b in s.readingDays.values) for (d in days) mins += b[d.toString()]?.minutes ?: 0
            val finished = s.books.values.filter { it.status == ReadStatus.FINISHED && day(it.finishDay)?.let { d -> !d.isBefore(monday) && !d.isAfter(sunday) } == true }
            val hl = runCatching { Highlights.all(s) }.getOrDefault(emptyList()).filter { day(it.clip.createdAt)?.let { d -> !d.isBefore(monday) && !d.isAfter(sunday) } == true }
            val pick = hl.filter { it.clip.text.length in 40..260 }.ifEmpty { hl }.maxByOrNull { it.clip.text.length.coerceAtMost(200) }
            val total = pages.sumOf { it.second }
            return WeekRecap(
                from = monday, pages = total, days = pages.count { it.second > 0 }, minutes = mins, finished = finished,
                best = pages.maxByOrNull { it.second }?.takeIf { it.second > 0 },
                highlight = pick?.let { it.clip.text.trim().take(260) to s.books[it.clip.document] },
                streak = streak, change = if (before > 0) Math.round((total - before) * 100.0 / before).toInt() else null,
            )
        }
    }
}
