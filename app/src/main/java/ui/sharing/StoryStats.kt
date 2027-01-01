package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.Shelves
import org.json.JSONObject
import io.github.prithirajn.readync.sync.counted
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The moments behind the story cards (31 Dec): not how much you read, but what happened. The book
 * you left and came back to, the sitting you couldn't stop, what your own marked lines say. Each
 * is found in what Readync has seen (reading days, reported places, highlights, the books' facts)
 * or isn't told at all: nothing here is made up, but the quiz's one false claim.
 */
internal object StoryStats {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private fun day(sec: Long?): LocalDate? = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }
    private fun title(b: Book) = QuoteCard.shortTitle(b.displayTitle)
    private fun author(b: Book) = b.author?.substringBefore(",")?.trim()?.takeIf { it.isNotEmpty() }
    private fun num(n: Int) = String.format(Locale.getDefault(), "%,d", n)
    private fun s(n: Int, one: String, many: String = one + "s") = if (n == 1) one else many
    private fun date(d: LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}"

    // ---- the one I almost quit ----

    /** [place]: how far in it was left (0–1). [after]: days from picking it up again to the end. */
    class Quit(val book: Book, val left: LocalDate, val back: LocalDate, val place: Double, val after: Int, val finish: LocalDate, val meanwhile: List<Book>) {
        val gap = CardStats.daysBetween(left, back)
    }

    /** The finished book with the longest time away from it, when it was ten days or more. */
    fun almostQuit(st: ShareCards.Stretch): Quit? = st.finished.mapNotNull { b ->
        val fin = day(b.finishDay) ?: return@mapNotNull null
        val days = (CardStats.daysRead(st.whole, b).filter { it.isBefore(fin) } + fin).distinct()
        val (left, back) = days.zipWithNext().maxByOrNull { (a, c) -> CardStats.daysBetween(a, c) } ?: return@mapNotNull null
        if (CardStats.daysBetween(left, back) < 10) return@mapNotNull null
        val place = placeAfter(st.whole, b, left) ?: return@mapNotNull null
        if (place !in 0.02..0.97) return@mapNotNull null
        val others = st.whole.readingDays.filterKeys { it != b.document }.mapNotNull { (doc, ds) ->
            val o = st.s.books[doc] ?: return@mapNotNull null
            val n = ds.count { (d, v) -> ((v.pages ?: 0) > 0 || (v.minutes ?: 0) > 0) && runCatching { LocalDate.parse(d) }.getOrNull()?.let { it.isAfter(left) && it.isBefore(back) } == true }
            if (n > 0) o to n else null
        }.sortedByDescending { it.second }.map { it.first }
        val ended = st.s.books.values.filter { o -> o.document != b.document && o.status == ReadStatus.FINISHED && day(o.finishDay)?.let { it.isAfter(left) && it.isBefore(back) } == true }
        Quit(b, left, back, place, CardStats.daysBetween(back, fin) + 1, fin, (ended + others).distinctBy { it.document })
    }.maxByOrNull { it.gap * (1 + (it.book.rating ?: 2.5) / 5) }

    /** How far into [b] you were at the end of [d]: from the places reported, else its pages day by day. */
    private fun placeAfter(s: Snapshot, b: Book, d: LocalDate): Double? {
        val end = d.plusDays(1).atStartOfDay(zone).toEpochSecond() + 4 * 3600
        s.positions[b.document].orEmpty().filter { it.timestamp < end }.maxByOrNull { it.timestamp }?.let { return it.percentage }
        val pages = b.pageCount?.takeIf { it > 0 } ?: return null
        val read = s.readingDays[b.document].orEmpty().filterKeys { it <= d.toString() }.values.sumOf { it.pages ?: 0 }
        return if (read > 0) min(1.0, read / pages.toDouble()) else null
    }

    // ---- the night it got me ----

    /** One sitting. [start]/[end] are null when only the day is known. [usual]: pages on an ordinary reading day. */
    class Night(val book: Book, val day: LocalDate, val start: Long?, val end: Long?, val pages: Int, val from: Double?, val to: Double?, val usual: Int, val line: String?) {
        val minutes: Int? = if (start != null && end != null) ((end - start) / 60).toInt() else null
    }

    private const val GAP = 45 * 60L

    /** The sitting with the most pages (late hours count for more), else your biggest day with one book. */
    fun night(st: ShareCards.Stretch): Night? {
        val per = st.d.days.map { it.second }.filter { it > 1 }.sorted()
        val usual = if (per.isEmpty()) 0 else per[per.size / 2]
        val books = st.s.books.values.filter { !it.isMangaOrComic && (it.pageCount ?: 0) > 40 }
        fun inside(d: LocalDate) = !d.isBefore(st.range.first) && !d.isAfter(st.range.second)
        val sat = books.flatMap { b ->
            sittings(st.s.positions[b.document].orEmpty()).mapNotNull { run ->
                val a = run.first(); val z = run.last(); val mins = (z.timestamp - a.timestamp) / 60; val pages = ((z.percentage - a.percentage) * b.pageCount!!).roundToInt()
                val d = day(a.timestamp - 4 * 3600) ?: return@mapNotNull null // to 4 am it's still that night
                // A place carried over from another copy isn't reading: no faster than three pages a minute.
                if (!inside(d) || mins < 25 || pages < 20 || pages > mins * 3) null else Night(b, d, a.timestamp, z.timestamp, pages, a.percentage, z.percentage, usual, lineBetween(st, b, a.timestamp, z.timestamp))
            }
        }
        val clock = sat.maxByOrNull { n -> val h = Instant.ofEpochSecond(n.end!!).atZone(zone).hour; n.pages * (if (h < 5) 2.2 else if (h >= 23) 1.5 else 1.0) * Math.pow(n.minutes!! / 60.0, 0.4) }
        val big = books.flatMap { b -> st.s.readingDays[b.document].orEmpty().mapNotNull { (k, v) -> val d = runCatching { LocalDate.parse(k) }.getOrNull(); val p = v.pages ?: 0; if (d == null || !inside(d) || p < 30) null else Night(b, d, null, null, p, null, null, usual, lineOn(st, b, d)) } }.maxByOrNull { it.pages }
        return if (clock != null && (big == null || clock.pages * 1.6 >= big.pages || Instant.ofEpochSecond(clock.end!!).atZone(zone).hour < 5)) clock else big
    }

    private fun sittings(points: List<PositionPoint>): List<List<PositionPoint>> {
        val out = ArrayList<MutableList<PositionPoint>>()
        for (p in points.sortedBy { it.timestamp }) { val run = out.lastOrNull(); if (run != null && p.timestamp - run.last().timestamp <= GAP && p.percentage >= run.last().percentage) run += p else out += mutableListOf(p) }
        return out.filter { it.size >= 2 }
    }

    private fun lineBetween(st: ShareCards.Stretch, b: Book, a: Long, z: Long) = lines(st).filter { it.clip.document == b.document && it.clip.createdAt in a..z }.minByOrNull { abs(it.clip.text.length - 90) }?.clip?.text
    private fun lineOn(st: ShareCards.Stretch, b: Book, d: LocalDate) = lines(st).filter { it.clip.document == b.document && day(it.clip.createdAt) == d }.minByOrNull { abs(it.clip.text.length - 90) }?.clip?.text

    /** Your marked lines of the stretch that may be shown: none you called a spoiler or not to send. */
    private fun lines(st: ShareCards.Stretch): List<Highlights.Item> = st.clips.filter { val v = st.s.clipChecked[it.clip.id]; v != "spoiler" && v != "skip" && !it.clip.spoiler }

    // ---- two truths and a lie ----

    /** A thing about your reading: [said] on the card, [answer] beside it on the second one. */
    class Claim(val said: String, val lie: Boolean, val answer: String, val books: List<Book> = emptyList())

    /** Three claims, one of them false. [seed]: another three. Null with too little to say. */
    fun quiz(st: ShareCards.Stretch, seed: Int): List<Claim>? {
        val d = st.d; val r = Random(seed * 7919L + st.label.hashCode())
        class Fact(val truth: String, val lie: String, val answer: String, val books: List<Book>, val lieBooks: List<Book> = books)
        val f = ArrayList<Fact>()
        val timed = d.timed.filter { it.second >= 1 }.sortedBy { it.second }
        if (timed.size >= 2) { val (q, n) = timed.first(); val (w, m) = timed.last(); if (m > n * 2) f += Fact("I read “${title(q)}” in ${if (n == 1) "one day" else "$n days"}.", "I read “${title(w)}” in ${if (n == 1) "one day" else "$n days"}.", "“${title(w)}” took me $m days.", listOf(q), listOf(w)) }
        almostQuit(st)?.let { q -> f += Fact("I left “${title(q.book)}” alone for ${q.gap} days, then finished it.", "I read “${title(q.book)}” without missing a day.", "I left “${title(q.book)}” alone for ${q.gap} days.", listOf(q.book)) }
        d.bestDay?.takeIf { it.second >= 60 }?.let { (x, n) -> val more = (n * 1.7).roundToInt() / 10 * 10; f += Fact("I once read ${num(n)} pages in a day.", "I once read ${num(more)} pages in a day.", "My most was ${num(n)}, on ${date(x)}.", readOn(st, x)) }
        d.topAuthor?.takeIf { it.second >= 2 }?.let { (a, n) -> f += Fact("I read $n books by $a.", "I read ${n + 1 + r.nextInt(3)} books by $a.", "It was $n.", st.finished.filter { it.author?.contains(a, true) == true }) }
        WrapStats.published(st).firstOrNull()?.takeIf { it.first < LocalDate.now().year - 25 }?.let { (y, b) -> f += Fact("I read a book from $y.", "I read a book from ${y - 40 - r.nextInt(60)}.", "The oldest was “${title(b)}”, from $y.", listOf(b)) }
        d.longest?.takeIf { (it.pageCount ?: 0) > 350 }?.let { b -> val n = b.pageCount!!; f += Fact("My longest book had ${num(n)} pages.", "My longest book had ${num(n + 300 + r.nextInt(5) * 50)} pages.", "It was “${title(b)}”, at ${num(n)}.", listOf(b)) }
        // What friends wouldn't guess: a book you gave few stars that others loved, or the other way round.
        CardStats.crowd(st.s, st.finished).maxByOrNull { abs(it.second - it.third) }?.takeIf { abs(it.second - it.third) >= 1.0 }?.let { (b, mine, _) -> val m = stars(mine); val o = if (mine >= 3.5) "2 stars" else "5 stars"; f += Fact("I gave “${title(b)}” $m.", "I gave “${title(b)}” $o.", "I gave it $m.", listOf(b)) }
        val wd = WrapStats.weekdays(st); if (wd.sum() > 300) { val hi = wd.indices.maxByOrNull { wd[it] }!!; val lo = wd.indices.minByOrNull { wd[it] }!!
            fun dn(i: Int) = java.time.DayOfWeek.of(i + 1).getDisplayName(TextStyle.FULL, Locale.getDefault())
            f += Fact("${dn(hi)} is my biggest reading day.", "${dn(lo)} is my biggest reading day.", "It’s ${dn(hi)}. ${dn(lo)} is the smallest.", WrapStats.best(st).take(3)) }
        night(st)?.takeIf { it.end != null }?.let { n -> val h = Instant.ofEpochSecond(n.end!!).atZone(zone); if (h.hour < 5) f += Fact("I was still reading at ${clock(n.end)} one night.", "I have never read past midnight.", "I was still going at ${clock(n.end)} on ${date(n.day)}.", listOf(n.book)) }
        if (d.longestStreak >= 5) f += Fact("I read ${d.longestStreak} days in a row.", "I read ${d.longestStreak * 2 + 3 + r.nextInt(5)} days in a row.", "My best run was ${d.longestStreak}.", st.finished.takeLast(3))
        val left = CardStats.dnfs(st.s, st.range); if (left.isNotEmpty()) { val b = left.maxByOrNull { it.percent }!!; if (b.percent in 5..95) f += Fact("I gave up on “${title(b)}” at ${b.percent}%.", "I never gave up on a book.", "I gave up on “${title(b)}” at ${b.percent}%.", listOf(b)) }
        if (f.size < 3) return null
        val pick = f.shuffled(r).take(3); val lie = r.nextInt(3)
        return pick.mapIndexed { i, x -> Claim(if (i == lie) x.lie else x.truth, i == lie, if (i == lie) x.answer else "True.", if (i == lie) x.lieBooks else x.books) }
    }

    /** What you were reading on [d], the most first; when that isn't known, what you finished nearest to it. */
    private fun readOn(st: ShareCards.Stretch, d: LocalDate): List<Book> = st.s.readingDays.mapNotNull { (doc, ds) -> ds[d.toString()]?.pages?.takeIf { it > 0 }?.let { p -> st.s.books[doc]?.let { it to p } } }.sortedByDescending { it.second }.map { it.first }
        .ifEmpty { listOfNotNull(st.finished.minByOrNull { b -> day(b.finishDay)?.let { abs(CardStats.daysBetween(d, it)) } ?: 9999 }) }

    private fun stars(v: Double) = (if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()) + if (v == 1.0) " star" else " stars"
    fun clock(sec: Long): String = Instant.ofEpochSecond(sec).atZone(zone).let { t -> val h = t.hour % 12; "${if (h == 0) 12 else h}:${"%02d".format(t.minute)} ${if (t.hour < 12) "am" else "pm"}" }

    // ---- guess the book ----

    class Guess(val book: Book, val line: String, val hints: List<String>)

    private fun giveaway(text: String, b: Book): Boolean {
        val low = text.lowercase()
        val words = (title(b).lowercase().split(Regex("[^\\p{L}]+")).filter { it.length >= 5 } + listOfNotNull(author(b)?.lowercase()?.substringAfterLast(' ')))
        return words.any { it in low }
    }

    /** A line you marked that doesn't name its book, from the first three fifths of it where the place is known. */
    fun guess(st: ShareCards.Stretch, seed: Int): Guess? {
        val ok = lines(st).filter { (it.clip.percent ?: 0.0) <= 0.6 && it.clip.text.trim().length in 40..230 }
            .mapNotNull { x -> st.s.books[x.clip.document]?.takeIf { !giveaway(x.clip.text, it) }?.let { it to x.clip.text.trim() } }
        if (ok.isEmpty()) return null
        // A book first, then a line of it, so one with many marks doesn't always come up.
        val by = ok.groupBy { it.first.document }.toSortedMap().values.toList(); val r = Random(seed * 31L + 5)
        val from = by.shuffled(Random(77)).let { it[Math.floorMod(seed, it.size)] }; val (b, line) = from[r.nextInt(from.size)]
        val fx = st.s.facts[b.document]
        val hints = listOfNotNull(StatsMore.genreOf(st.s, b), fx?.year?.let { "From $it" }, fx?.moods?.firstOrNull(), b.pageCount?.takeIf { it > 0 }?.let { "${num(it)} pages" }, author(b)?.let { "Author’s initials: " + it.split(' ').filter { w -> w.isNotEmpty() }.joinToString("") { w -> w.first().uppercase() + "." } })
        return Guess(b, line, hints)
    }

    // ---- a poem by my books ----

    /** [line] as it stands in [whole], the passage you marked. */
    class Verse(val line: String, val book: Book, val whole: String)

    /** A found poem: a short piece of a line you marked in each book, longest in the middle, a short one to end on. */
    fun poem(st: ShareCards.Stretch, seed: Int): List<Verse>? {
        val r = Random(seed * 101L + 3)
        val by = lines(st).groupBy { it.clip.document }.mapNotNull { (doc, xs) ->
            val b = st.s.books[doc] ?: return@mapNotNull null
            val parts = xs.flatMap { x ->
                val whole = x.clip.text.replace(Regex("\\s+"), " ").trim()
                whole.split(Regex("(?<=[.;:!?—,])\\s+|\\s*—\\s*|[“”\"()]")).map { it.trim().trim(',', ';', ':', '-', '–', '\'', '‘').trim() }
                    .filter { p -> val n = p.split(' ').size; n in 3..9 && p.length in 12..52 && p.none { it.isDigit() } && !p.contains("http") && whole.contains(p) }
                    .map { it to whole }
            }.distinctBy { it.first }
            if (parts.isEmpty()) null else b to parts
        }
        val pool = ArrayList<Verse>()
        val each = if (by.size >= 6) 1 else if (by.size >= 3) 2 else 3
        for ((b, ps) in by.shuffled(r)) ps.shuffled(r).take(each).forEach { pool += Verse(it.first, b, it.second) }
        val fresh = pool.distinctBy { it.line.lowercase() }.distinctBy { it.whole }
        if (fresh.size < 5) return null
        val take = fresh.take(9)
        // Ends on its shortest whole sentence; two lines from one book are kept apart.
        val last = take.filter { it.line.last() in ".!?" }.minByOrNull { it.line.length } ?: take.minByOrNull { it.line.length }!!
        val rest = (take - last).toMutableList(); val out = ArrayList<Verse>()
        while (rest.isNotEmpty()) { val next = rest.firstOrNull { it.book != out.lastOrNull()?.book } ?: rest.first(); out += next; rest -= next }
        return out + last
    }

    // ---- if my year were a novel ----

    class Novel(val title: String, val from: Pair<Book, Book>, val genre: String, val pages: Int, val acts: List<Triple<String, String, Book>>, val about: List<String>, val warning: List<String>, val stars: Double?, val covers: List<Book>)

    private val SMALL = setOf("the", "a", "an", "of", "and", "in", "to", "for", "on", "at", "with", "from", "by", "is", "my", "your", "under", "or", "vol", "book", "part", "volume", "how", "what", "who", "we", "i", "you", "it", "that", "this")

    /** Your books run together into one: a title spliced from two of theirs, what it's about, how it goes, what to be warned of. */
    fun novel(st: ShareCards.Stretch, seed: Int): Novel? {
        val b = st.finished; if (b.size < 4) return null
        val r = Random(seed * 53L + 11)
        fun words(x: Book) = title(x).split(Regex("[^\\p{L}’']+")).filter { it.length >= 3 && it.lowercase() !in SMALL && !it.lowercase().endsWith("’s") && !it.lowercase().endsWith("'s") }
        val heads = b.filter { words(it).size >= 2 }.map { it to words(it).first() }; val tails = b.filter { words(it).isNotEmpty() }.map { it to words(it).last() }
        if (heads.isEmpty() || tails.size < 2) return null
        val (hb, h) = heads[r.nextInt(heads.size)]; val (tb, t) = tails.filter { it.first != hb && !it.second.equals(h, true) }.let { if (it.isEmpty()) return null else it[r.nextInt(it.size)] }
        val genres = st.d.genres; val fx = b.mapNotNull { st.s.facts[it.document] }
        fun top(xs: List<String>, n: Int) = xs.groupingBy { it.lowercase().trim() }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(n)
        // Beginning, middle and end: the mood that stands out most in each third against the whole.
        val all = fx.flatMap { it.moods }.groupingBy { it.lowercase() }.eachCount(); val used = HashSet<String>()
        val thirds = b.chunked(max(1, (b.size + 2) / 3)).take(3); val names = listOf("begins", "turns", "ends")
        val acts = thirds.mapIndexedNotNull { i, bs ->
            val m = bs.flatMap { st.s.facts[it.document]?.moods.orEmpty() }.groupingBy { it.lowercase() }.eachCount().filterKeys { it !in used }.maxByOrNull { (k, v) -> v.toDouble() / Math.sqrt(all[k]!!.toDouble()) }?.key ?: return@mapIndexedNotNull null
            used += m; val lead = bs.maxByOrNull { it.rating ?: 0.0 }!!; Triple(names[i], m, lead)
        }
        val about = top(fx.flatMap { it.tropes }, 3).ifEmpty { top(fx.flatMap { it.genres }.filter { !it.equals("fiction", true) }, 3) }
        return Novel("The $h ${t.replaceFirstChar { it.uppercase() }}", hb to tb, genres.take(2).joinToString(" and ") { it.first.lowercase() }.ifEmpty { "everything" }, b.sumOf { it.pageCount ?: 0 }, acts, about, top(fx.flatMap { it.graphic.ifEmpty { it.warnings } }, 3), st.d.ratingAvg, WrapStats.best(st))
    }

    // ---- it started with this one ----

    /** The chain's books in the order read, and between them what each shares with the one before. */
    class Chain(val books: List<Book>, val links: List<String>)

    private fun link(s: Snapshot, a: Book, b: Book): Pair<String, Double>? {
        val x = s.facts[a.document]; val y = s.facts[b.document]
        if (x?.series != null && x.series == y?.series) return "same series" to 1.2
        val an = author(a); if (an != null && an == author(b)) return "more $an" to 2.2
        if (x == null || y == null) return null
        x.tropes.firstOrNull { t -> y.tropes.any { it.equals(t, true) } }?.let { return "more ${it.lowercase()}" to 2.6 }
        val g = StatsMore.genreOf(s, a)?.takeIf { it == StatsMore.genreOf(s, b) }; val m = x.moods.firstOrNull { q -> y.moods.any { it.equals(q, true) } }
        if (g != null && m != null) return "more ${m.lowercase()} ${g.lowercase()}" to 1.7
        if (m != null) return "also ${m.lowercase()}" to 1.0
        return if (g != null) "more ${g.lowercase()}" to 0.7 else null
    }

    /** The best thread through your books: up to [most], each tied to the one before, the ties as varied as can be. */
    fun chain(st: ShareCards.Stretch, most: Int = 6): Chain? {
        val b = st.finished.takeLast(120); if (b.size < 4) return null
        class Node(val i: Int, val score: Double, val prev: Node?, val via: String?) { val len: Int = (prev?.len ?: 0) + 1; fun uses(l: String): Boolean = via == l || prev?.uses(l) == true }
        val at = Array(b.size) { ArrayList<Node>() }; var best: Node? = null
        for (i in b.indices) {
            at[i] += Node(i, 0.0, null, null)
            for (j in max(0, i - 25) until i) { val (l, w) = link(st.s, b[j], b[i]) ?: continue; for (n in at[j]) if (n.len < most) at[i] += Node(i, n.score + w * (if (n.uses(l)) 0.3 else 1.0) + (b[i].rating ?: 0.0) * 0.05, n, l) }
            // The best of each length is enough to go on from.
            val keep = at[i].groupBy { it.len }.values.map { g -> g.maxByOrNull { it.score }!! }; at[i].clear(); at[i] += keep
            keep.maxByOrNull { it.score }?.let { if (best == null || it.score > best!!.score) best = it }
        }
        val out = generateSequence(best) { it.prev }.toList().reversed(); if (out.size < 4) return null
        return Chain(out.map { b[it.i] }, out.drop(1).map { it.via!! })
    }

    // ---- where I raced, where I crawled ----

    /** Time spent in each of twenty parts of [book] ([unit]: "hours" timed, or "days" it took); the quickest and slowest stretch of it. */
    class Race(val book: Book, val time: DoubleArray, val timed: Boolean, val slow: IntRange, val fast: IntRange) {
        fun share(r: IntRange) = r.sumOf { time[it] } / time.sum()
    }

    private const val PARTS = 20

    fun race(st: ShareCards.Stretch): Race? = st.finished.mapNotNull { b -> raceOf(st, b) }.maxByOrNull { r -> (r.share(r.slow) / max(0.01, r.share(r.fast))).coerceAtMost(12.0) * (if (r.timed) 1.6 else 1.0) * (1 + (r.book.rating ?: 2.5) / 10) }

    private fun raceOf(st: ShareCards.Stretch, b: Book): Race? {
        val pts = st.s.positions[b.document].orEmpty()
        val t = CardStats.timeAlong(pts, PARTS).map { it / 3600.0 }.toDoubleArray(); val timed = t.count { it > 0 } >= 15 && t.sum() >= 1.5
        val v = if (timed) t else days(st.whole, b) ?: return null
        // Never less than a sliver, so a part no report fell in isn't told as the fastest.
        val floor = v.filter { it > 0 }.average() * 0.12; for (i in v.indices) if (v[i] < floor) v[i] = floor
        val win = 3; val sums = (0..PARTS - win).map { i -> i to (i until i + win).sumOf { v[it] } }
        val hi = sums.maxByOrNull { it.second }!!; val lo = sums.filter { abs(it.first - hi.first) >= win }.minByOrNull { it.second } ?: return null
        if (hi.second < lo.second * 1.6) return null
        return Race(b, v, timed, hi.first until hi.first + win, lo.first until lo.first + win)
    }

    /** Calendar days each part took, pages read on a day covering that much of the book and the days since the last one counted with it. */
    private fun days(s: Snapshot, b: Book): DoubleArray? {
        val pages = b.pageCount?.takeIf { it > 0 } ?: return null
        val ds = s.readingDays[b.document].orEmpty().mapNotNull { (k, v) -> runCatching { LocalDate.parse(k) }.getOrNull()?.let { d -> v.pages?.takeIf { it > 0 }?.let { d to it } } }.sortedBy { it.first }
        if (ds.size < 5 || ds.sumOf { it.second } < pages * 0.7) return null
        val sum = ds.sumOf { it.second }.toDouble(); val out = DoubleArray(PARTS); var at = 0.0; var last: LocalDate? = null
        for ((d, p) in ds) { val n = last?.let { CardStats.daysBetween(it, d) } ?: 1; last = d; val to = at + p / sum * PARTS; var x = at; while (x < to - 1e-9) { val i = min(PARTS - 1, x.toInt()); val e = min(to, i + 1.0); out[i] += n * (e - x) / (to - at); x = if (e > x) e else to }; at = to }
        return out
    }

    // ---- sealed until next year ----

    /** What your habits say about [year]; kept as you sealed it, and marked when the year's done. */
    class Sealed(val year: Int, val made: LocalDate, val lo: Int, val hi: Int, val genre: String?, val slump: Int?, val author: String?, val dusty: String?, val dustyDoc: String?) {
        fun toJson(): String = JSONObject().put("y", year).put("d", made.toString()).put("lo", lo).put("hi", hi).put("g", genre).put("m", slump).put("a", author).put("t", dusty).put("td", dustyDoc).toString()

        /** Each prediction, and whether it came true (null while the year isn't over). */
        fun told(now: ShareCards.Stretch?): List<Pair<String, Boolean?>> {
            val d = now?.d
            return listOfNotNull(
                "I’ll finish between $lo and $hi books." to d?.let { it.finished.size in lo..hi },
                genre?.let { "I’ll say I’m trying new things, then read mostly ${it.lowercase()}." to d?.let { x -> x.genres.firstOrNull()?.first.equals(it, true) } },
                slump?.let { m -> "I’ll fall off in ${java.time.Month.of(m).getDisplayName(TextStyle.FULL, Locale.getDefault())}." to d?.let { x -> x.months.filter { it.third > 0 }.let { ms -> x.months.isNotEmpty() && x.months.withIndex().minByOrNull { it.value.third }?.index == m - 1 && ms.isNotEmpty() } } },
                author?.let { "I’ll go back to $it." to now?.let { x -> x.finished.any { b -> b.author?.contains(it, true) == true } } },
                dusty?.let { "“$it” will still be waiting." to now?.let { x -> x.whole.books[dustyDoc]?.status.let { q -> q == null || q == ReadStatus.TO_READ } } },
            )
        }

        companion object {
            fun from(t: String?): Sealed? = runCatching {
                val o = JSONObject(t!!); fun str(k: String) = if (o.has(k) && !o.isNull(k)) o.getString(k) else null
                Sealed(o.getInt("y"), LocalDate.parse(o.getString("d")), o.getInt("lo"), o.getInt("hi"), str("g"), if (o.has("m") && !o.isNull("m")) o.getInt("m") else null, str("a"), str("t"), str("td"))
            }.getOrNull()
        }
    }

    fun sealKey(year: Int) = "cards.sealed.$year"

    /** The year a prediction made [today] is about: the next one from November on, else this one. */
    fun sealYear(today: LocalDate = LocalDate.now()) = if (today.monthValue >= 11) today.year + 1 else today.year

    fun predict(s: Snapshot, today: LocalDate = LocalDate.now()): Sealed? {
        val c = s.counted(); val from = today.minusYears(1).plusDays(1)
        val b = CardStats.finished(c, from to today); if (b.size < 3) return null
        val before = CardStats.finished(c, today.minusYears(2).plusDays(1) to from.minusDays(1)).size
        // This year leaning half as far again as it moved from the one before.
        val mid = (b.size + (if (before > 0) (b.size - before) * 0.35 else 0.0)).coerceAtLeast(b.size * 0.6); val w = max(2.0, mid * 0.12)
        val genre = b.mapNotNull { StatsMore.genreOf(c, it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val per = IntArray(12); Shelves.allDays(c).forEach { (k, n) -> runCatching { LocalDate.parse(k) }.getOrNull()?.let { if (!it.isBefore(from) && !it.isAfter(today)) per[it.monthValue - 1] += n } }
        val slump = if (per.count { it > 0 } >= 8) per.indices.minByOrNull { per[it] }!! + 1 else null
        val writer = b.filter { (it.rating ?: 0.0) >= 4 }.mapNotNull { author(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val old = c.books.values.filter { it.status == ReadStatus.TO_READ && it.timestamp > 0 && !it.isMangaOrComic }.minByOrNull { it.timestamp }
        return Sealed(sealYear(today), today, (mid - w).roundToInt().coerceAtLeast(1), (mid + w).roundToInt(), genre, slump, writer, old?.let { title(it) }, old?.document)
    }
}
