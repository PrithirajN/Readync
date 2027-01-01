package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.sync.HighlightPosition
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.Shelves
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The numbers behind the share cards (ShareCards): worked out from what Readync already keeps (your
 * reading days, the positions your reader reported, your highlights, your stars and the books'
 * details), for a stretch of time or one book. Kept apart from the drawing so it can be checked.
 */
internal object CardStats {

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private fun day(sec: Long?, z: ZoneId = zone): LocalDate? = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(z).toLocalDate() }

    /** The first and last day of [p] (the last is today for a stretch still running). */
    fun range(p: Wrapped.Period, today: LocalDate = LocalDate.now()): Pair<LocalDate, LocalDate> = when (p) {
        Wrapped.Period.THIS_MONTH -> today.withDayOfMonth(1) to today
        Wrapped.Period.LAST_MONTH -> YearMonth.from(today).minusMonths(1).let { it.atDay(1) to it.atEndOfMonth() }
        Wrapped.Period.THIS_YEAR -> today.withDayOfYear(1) to today
        Wrapped.Period.LAST_YEAR -> today.minusYears(1).withDayOfYear(1).let { it to it.withDayOfYear(it.lengthOfYear()) }
    }

    /** As above, for the cards' longer list of stretches; all time starts at your first day or finished book. */
    fun range(p: ShareCards.Span, s: Snapshot, today: LocalDate = LocalDate.now()): Pair<LocalDate, LocalDate> = p.period?.let { range(it, today) } ?: when (p) {
        ShareCards.Span.WEEK -> today.minusDays((today.dayOfWeek.value - 1).toLong()) to today
        ShareCards.Span.MONTHS3 -> today.withDayOfMonth(1).minusMonths(2) to today
        else -> {
            val first = (Shelves.allDays(s).filterValues { it > 0 }.keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() } +
                s.books.values.filter { it.status == ReadStatus.FINISHED }.mapNotNull { day(it.finishDay) }).filter { it.year > 1950 && !it.isAfter(today) }.minOrNull()
            (first ?: today.withDayOfYear(1)) to today
        }
    }

    private fun inside(d: LocalDate?, r: Pair<LocalDate, LocalDate>) = d != null && !d.isBefore(r.first) && !d.isAfter(r.second)

    // ---- tiers: your stars, sorted into S to D ----

    /** S is five stars, A four or more, B three or more, C two or more, D the rest. Only rated books. */
    fun tiers(books: List<Book>): List<Pair<String, List<Book>>> {
        val rated = books.filter { (it.rating ?: 0.0) > 0 }.sortedByDescending { it.rating }
        fun tier(r: Double) = when { r >= 5.0 -> "S"; r >= 4.0 -> "A"; r >= 3.0 -> "B"; r >= 2.0 -> "C"; else -> "D" }
        return listOf("S", "A", "B", "C", "D").map { t -> t to rated.filter { tier(it.rating!!) == t } }.filter { it.second.isNotEmpty() }
    }

    // ---- trope bingo ----

    /** Tropes common enough to fill a card when your books have few of their own. */
    val STOCK_TROPES = listOf(
        "Found family", "Enemies to lovers", "Chosen one", "Unreliable narrator", "Slow burn", "Morally grey",
        "Heist", "Dark academia", "Time loop", "Locked room", "Revenge", "Prophecy", "Mentor dies",
        "Twist ending", "Forced proximity", "Secret identity", "Quest", "Second chance", "Villain origin", "Fake dating",
    )

    data class Bingo(val squares: List<String>, val hit: Set<Int>, val lines: Int)

    /**
     * A 4 × 4 card: the tropes you meet most across your whole library (topped up with common ones),
     * each square lit when a book finished in the stretch has it. [lines]: rows, columns and
     * diagonals all lit.
     */
    fun bingo(s: Snapshot, finished: List<Book>): Bingo {
        fun norm(t: String) = t.trim().lowercase()
        val counts = s.facts.values.flatMap { it.tropes }.map { it.trim() }.filter { it.length in 3..28 }
            .groupingBy { norm(it) }.eachCount()
        val names = s.facts.values.flatMap { it.tropes }.map { it.trim() }.associateBy { norm(it) }
        val mine = counts.entries.sortedByDescending { it.value }.map { names[it.key]!!.replaceFirstChar { c -> c.uppercase() } }
        val squares = (mine + STOCK_TROPES).distinctBy { norm(it) }.take(16)
        val have = finished.flatMap { s.facts[it.document]?.tropes.orEmpty() }.map { norm(it) }.toSet()
        val hit = squares.indices.filter { norm(squares[it]) in have }.toSet()
        val lines = buildList {
            for (r in 0 until 4) add((0 until 4).map { r * 4 + it })
            for (c in 0 until 4) add((0 until 4).map { it * 4 + c })
            add(listOf(0, 5, 10, 15)); add(listOf(3, 6, 9, 12))
        }.count { l -> l.all { it in hit } }
        return Bingo(squares, hit, lines)
    }

    // ---- A to Z ----

    /** Each letter to a book whose title starts with it ("The", "A", "An" skipped), finished in the stretch. */
    fun aToZ(finished: List<Book>): Map<Char, Book> {
        val out = LinkedHashMap<Char, Book>()
        for (b in finished.sortedBy { it.finishedAt ?: it.timestamp }) {
            val t = b.displayTitle.trim().replace(Regex("^(the|a|an)\\s+", RegexOption.IGNORE_CASE), "")
            val ch = t.firstOrNull { it.isLetter() }?.uppercaseChar() ?: continue
            if (ch in 'A'..'Z' && ch !in out) out[ch] = b
        }
        return out
    }

    // ---- book tower ----

    /** About a tenth of a millimetre a page (as the Stats tab counts it), and what that's as tall as. */
    fun towerCm(pages: Int) = pages * 0.01

    fun asTallAs(cm: Double): String = listOf(
        10.0 to "a coffee mug", 25.0 to "a house cat", 45.0 to "a fire hydrant", 75.0 to "a kitchen counter",
        110.0 to "a golden retriever standing tall", 180.0 to "a bookshelf", 250.0 to "a doorway",
        550.0 to "a giraffe", 700.0 to "a two-storey house", 1500.0 to "a five-storey building", 4600.0 to "Big Ben's clock tower",
    ).lastOrNull { cm >= it.first * 0.9 }?.second ?: "a teacup"

    // ---- you against other readers ----

    /** Your stars against other readers' (Goodreads first, as on the Stats tab), for books with both. */
    fun crowd(s: Snapshot, books: List<Book>): List<Triple<Book, Double, Double>> = books.mapNotNull { b ->
        val mine = b.rating?.takeIf { it > 0 } ?: return@mapNotNull null
        val theirs = s.facts[b.document]?.let { f -> f.ratings["Goodreads"] ?: f.rating } ?: return@mapNotNull null
        Triple(b, mine, theirs)
    }

    // ---- speed by genre (the Stats tab's rule, for one stretch) ----

    /** Pages an hour, by main genre, from the timed days inside [r]. Genres with under an hour are left out. */
    fun speed(s: Snapshot, r: Pair<LocalDate, LocalDate>): Pair<Int, List<Pair<String, Int>>>? {
        var pages = 0; var mins = 0
        val byGenre = HashMap<String, IntArray>()
        for (b in s.books.values) {
            if (b.isMangaOrComic) continue
            var bp = 0; var bm = 0
            for ((d, v) in s.readingDays[b.document].orEmpty()) {
                if (!inside(runCatching { LocalDate.parse(d) }.getOrNull(), r)) continue
                val p = v.pages ?: 0; val m = v.minutes ?: 0
                if (p > 0 && m >= 5 && p / m.toDouble() <= 4.0) { bp += p; bm += m }
            }
            if (bm == 0) continue
            pages += bp; mins += bm
            StatsMore.genreOf(s, b)?.let { g -> byGenre.getOrPut(g) { IntArray(2) }.let { it[0] += bp; it[1] += bm } }
        }
        if (mins < 60) return null
        val genres = byGenre.filter { it.value[1] >= 60 }.map { (g, v) -> g to Math.round(v[0] * 60.0 / v[1]).toInt() }.sortedByDescending { it.second }
        return Math.round(pages * 60.0 / mins).toInt() to genres.take(6)
    }

    // ---- where highlights land ----

    data class Hotspots(val bins: IntArray, val total: Int, val lastFifth: Int, val word: String?)

    private val STOP = (
        "the a an and or but of to in on at for with by from as is was were be been being it its this that these those i you he she we they " +
        "me him her us them my your his our their not no so if then than there here what which who whom when where why how all any each " +
        "would could should will can may might must do does did done have has had just only also into out up down over again very more most " +
        "some such one two like said say says about after before because while through"
    ).split(' ').toSet()

    /** Your highlights placed in their books (start to end, in [n] bins), the share in the last fifth, and the word you mark most. */
    fun hotspots(s: Snapshot, items: List<Highlights.Item>, n: Int = 20): Hotspots? {
        val bins = IntArray(n)
        var total = 0
        for (it in items) {
            val p = it.clip.percent ?: HighlightPosition.estimate(it.clip, s.positions[it.clip.document].orEmpty()) ?: continue
            bins[(p.coerceIn(0.0, 0.9999) * n).toInt()]++; total++
        }
        if (total < 5) return null
        val last = bins.drop(n * 4 / 5).sum()
        val word = items.flatMap { it.clip.text.lowercase().split(Regex("[^\\p{L}']+")) }
            .map { it.trim('\'') }.filter { it.length >= 4 && it !in STOP }
            .groupingBy { it }.eachCount().entries.filter { it.value >= 3 }.maxByOrNull { it.value }?.key
        return Hotspots(bins, total, Math.round(last * 100.0 / total).toInt(), word)
    }

    // ---- library loans ----

    data class Loan(val book: Book, val borrowed: LocalDate?, val finished: LocalDate?, val price: Double?)

    fun isLibby(b: Book) = b.origin == "libby" || b.document.startsWith("libby:") || b.aliases.any { it.startsWith("libby:") }

    /** Libby books borrowed or finished inside [r], with what each would have cost (the lowest price seen for it, when watched). */
    fun loans(s: Snapshot, r: Pair<LocalDate, LocalDate>): List<Loan> = s.books.values.filter { isLibby(it) }.mapNotNull { b ->
        val borrowed = day(b.startedAt); val fin = day(b.finishedAt)?.takeIf { b.status == ReadStatus.FINISHED }
        if (!inside(borrowed, r) && !inside(fin, r)) return@mapNotNull null
        val price = s.priceWatch[b.document]?.history?.mapNotNull { it.price?.takeIf { p -> p > 0 } }?.minOrNull()
        Loan(b, borrowed, fin, price)
    }.sortedBy { it.borrowed ?: it.finished }

    // ---- one book: where the time went, the pace through it ----

    /** Back-to-back reports less than this apart are one sitting. */
    private const val SITTING_GAP = 45 * 60L

    /**
     * Time spent at each part of the book (in [n] bins, seconds), from the positions your reader
     * reported: the time between two reports in one sitting goes to where you were.
     */
    fun timeAlong(points: List<PositionPoint>, n: Int = 40): LongArray {
        val out = LongArray(n)
        val pts = points.sortedBy { it.timestamp }
        for (i in 1 until pts.size) {
            val dt = pts[i].timestamp - pts[i - 1].timestamp
            if (dt <= 0 || dt > SITTING_GAP) continue
            val a = pts[i - 1].percentage.coerceIn(0.0, 1.0); val b = pts[i].percentage.coerceIn(0.0, 1.0)
            if (b < a) continue
            val from = (a * n).toInt().coerceAtMost(n - 1); val to = (b * n).toInt().coerceAtMost(n - 1)
            val span = to - from + 1
            for (k in from..to) out[k] += dt / span
        }
        return out
    }

    /** Your pace through the book (pages an hour) at each point, sitting by sitting: (where 0–1, pace). */
    fun heartbeat(points: List<PositionPoint>, pages: Int): List<Pair<Double, Double>> {
        val pts = points.sortedBy { it.timestamp }
        val out = ArrayList<Pair<Double, Double>>()
        var i = 0
        while (i < pts.size) {
            var j = i
            while (j + 1 < pts.size && pts[j + 1].timestamp - pts[j].timestamp in 1..SITTING_GAP) j++
            // One sitting, cut into steps of at least ten minutes so a single page turn isn't a spike.
            var k = i
            while (k < j) {
                var e = k + 1
                while (e < j && pts[e].timestamp - pts[k].timestamp < 600) e++
                val dt = pts[e].timestamp - pts[k].timestamp
                val dp = (pts[e].percentage - pts[k].percentage) * pages
                if (dt >= 120 && dp >= 0) out += ((pts[k].percentage + pts[e].percentage) / 2) to (dp * 3600.0 / dt).coerceAtMost(400.0)
                k = e
            }
            i = j + 1
        }
        return out.sortedBy { it.first }
    }

    /** How many sittings the reports show (runs with no gap over 45 minutes, at least two reports). */
    fun sittings(points: List<PositionPoint>): Int {
        val pts = points.sortedBy { it.timestamp }
        if (pts.size < 2) return 0
        var n = 0; var run = 1
        for (i in 1 until pts.size) {
            if (pts[i].timestamp - pts[i - 1].timestamp in 1..SITTING_GAP) run++ else { if (run >= 2) n++; run = 1 }
        }
        if (run >= 2) n++
        return n
    }

    /** The days you read [b] (from its reading days), oldest first. */
    fun daysRead(s: Snapshot, b: Book): List<LocalDate> = s.readingDays[b.document].orEmpty()
        .filter { (_, v) -> (v.pages ?: 0) > 0 || (v.minutes ?: 0) > 0 }
        .keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()

    /** Your last day with [b]: the day, its pages and minutes. */
    fun lastSession(s: Snapshot, b: Book): Triple<LocalDate, Int, Int>? = s.readingDays[b.document].orEmpty()
        .mapNotNull { (d, v) -> runCatching { LocalDate.parse(d) }.getOrNull()?.let { Triple(it, v.pages ?: 0, v.minutes ?: 0) } }
        .filter { it.second > 0 || it.third > 0 }.maxByOrNull { it.first }

    /** Minutes to the end of [b] at [pace] pages an hour. */
    fun minutesLeft(b: Book, pace: Double?): Int? {
        val pages = b.pageCount?.takeIf { it > 0 } ?: return null
        val p = pace?.takeIf { it > 1 } ?: return null
        val left = pages * (1 - b.percentage.coerceIn(0.0, 1.0))
        return Math.round(left / p * 60).toInt()
    }

    // ---- web novels: chapters read ----

    /** Chapters of [doc]'s story read between [r]'s first and last day, from the positions reported then: (from, to). */
    fun chapters(s: Snapshot, doc: String, r: Pair<LocalDate, LocalDate>): Pair<Int, Int>? {
        val wn = s.webNovels[doc] ?: return null
        val total = wn.chapters?.takeIf { it > 0 } ?: return null
        val pts = s.positions[doc].orEmpty().filter { inside(day(it.timestamp), r) }
        if (pts.size < 2) return null
        val from = Math.round(pts.minOf { it.percentage } * total).toInt().coerceAtLeast(1)
        val to = Math.round(pts.maxOf { it.percentage } * total).toInt()
        return if (to > from) from to to else null
    }

    // ---- streak ----

    /** The longest run of reading days inside [r], and the run going on now. */
    fun streaks(s: Snapshot, r: Pair<LocalDate, LocalDate>): Pair<Int, Int> {
        return longest(Shelves.allDays(s), r) to Shelves.streak(s, null)
    }

    /** The longest run of days with pages inside [r]. */
    fun longest(all: Map<String, Int>, r: Pair<LocalDate, LocalDate>): Int {
        var run = 0; var best = 0
        var d = r.first
        while (!d.isAfter(r.second)) { if ((all[d.toString()] ?: 0) > 0) { run++; best = maxOf(best, run) } else run = 0; d = d.plusDays(1) }
        return best
    }

    /** Finished books inside [r], oldest first. */
    fun finished(s: Snapshot, r: Pair<LocalDate, LocalDate>): List<Book> = s.books.values
        .filter { it.status == ReadStatus.FINISHED && inside(day(it.finishDay), r) }
        .sortedBy { it.finishDay }

    fun dnfs(s: Snapshot, r: Pair<LocalDate, LocalDate>): List<Book> = s.books.values
        .filter { it.status == ReadStatus.DNF && inside(day(it.finishDay ?: it.timestamp), r) }
        .sortedBy { it.percent }

    fun daysBetween(a: LocalDate, b: LocalDate) = ChronoUnit.DAYS.between(a, b).toInt()
}
