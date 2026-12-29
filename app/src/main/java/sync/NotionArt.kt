package io.github.prithirajn.readync.sync

import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The pictures on your Notion pages, drawn from your own books: shelves of their spines, a poster of your
 * numbers, the year as a patchwork, your latest highlight, and a cover for a book that has none.
 * Everything goes through a [Pen], so the same drawing can be made on the phone and checked in a test.
 */
internal object NotionArt {
    enum class Face { POSTER, ROUND, SQUARE, PLAIN }

    /** A line made of moves, straight lines and curves. */
    class Trace {
        val steps = ArrayList<Pair<Char, FloatArray>>()
        fun m(x: Float, y: Float) = apply { steps += 'M' to floatArrayOf(x, y) }
        fun l(x: Float, y: Float) = apply { steps += 'L' to floatArrayOf(x, y) }
        fun q(a: Float, b: Float, x: Float, y: Float) = apply { steps += 'Q' to floatArrayOf(a, b, x, y) }
        fun z() = apply { steps += 'Z' to floatArrayOf() }
    }

    interface Pen {
        fun rect(x: Float, y: Float, w: Float, h: Float, color: Int, line: Float = 0f, round: Float = 0f, dash: Boolean = false)
        fun circle(x: Float, y: Float, r: Float, color: Int, line: Float = 0f, mix: Boolean = false)
        /** [mix]: like a second ink over the first. */
        fun trace(t: Trace, color: Int, line: Float = 0f, mix: Boolean = false)
        /** [x],[y]: the baseline's start (or its end or middle); [down]: read from top to bottom, centred on [x]. */
        fun text(t: String, x: Float, y: Float, size: Float, face: Face, color: Int, align: Int = 0, down: Boolean = false)
        fun width(t: String, size: Float, face: Face): Float
        fun inside(x: Float, y: Float, w: Float, h: Float, draw: () -> Unit)
    }

    /** A picture to be made; [stamp] changes when it would look different. */
    class Pic(val w: Int, val h: Int, val stamp: String, val draw: (Pen) -> Unit)

    class Vol(val title: String, val author: String?, val pages: Int, val reading: Boolean)
    class Numbers(val streak: Int, val week: List<Pair<String, Int>>, val year: Int, val finished: Int, val goal: Int)

    /** Goes up when the drawings themselves change, so they're made again. */
    private const val LOOK = "2"

    private const val RED = 0xFFFF4152.toInt()
    private const val GOLD = 0xFFFFB511.toInt()
    private const val TEAL = 0xFF19C2B2.toInt()
    private const val PINK = 0xFFFF6FB5.toInt()
    private const val BLUE = 0xFF7D96FF.toInt()
    private const val INK = 0xFF1E1A16.toInt()
    private const val PAPER = 0xFFF2F1E6.toInt()
    private const val NIGHT = 0xFF231C40.toInt()
    private const val DUSK = 0xFF3A3061.toInt()
    private val inks = intArrayOf(RED, GOLD, TEAL, PINK, BLUE)
    /** What prints well over each ink. */
    private val over = arrayOf(intArrayOf(INK, INK, INK), intArrayOf(RED, PINK, INK), intArrayOf(BLUE, INK, INK), intArrayOf(GOLD, BLUE, RED), intArrayOf(PINK, INK, PINK))

    private fun soft(c: Int, a: Float) = ((a * 255).toInt() shl 24) or (c and 0xFFFFFF)
    private fun mark(s: String): Int { var h = 7; for (c in s) h = (h * 33 + c.code) % 99_991; return h }

    /** A title as a spine would have it: without the file name's tail or the series in brackets. */
    internal fun plain(t: String): String = t.substringBefore(" -- ").replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), " ").replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifEmpty { t.trim() }
    /** The same, short enough to be drawn. */
    internal fun name(t: String): String =
        plain(t).split(' ').joinToString(" ") { if (it.length > 22) it.take(20) + "…" else it }.let { if (it.length > 60) it.take(58).trimEnd() + "…" else it }

    private fun fit(p: Pen, t: String, size: Float, room: Float, f: Face): Float = p.width(t, size, f).let { if (it <= room) size else size * room / it }

    private fun wrap(p: Pen, t: String, size: Float, room: Float, f: Face): List<String> {
        val out = ArrayList<String>(); var line = ""
        for (w in t.split(' ', '\n').filter { it.isNotBlank() }) {
            val next = if (line.isEmpty()) w else "$line $w"
            if (line.isNotEmpty() && p.width(next, size, f) > room) { out += line; line = w } else line = next
        }
        if (line.isNotEmpty()) out += line
        return out
    }

    // ---- small drawings ----

    private fun motif(p: Pen, kind: Int, x: Float, y: Float, w: Float, c: Int, mix: Boolean = true) {
        val mx = x + w / 2; val my = y + w / 2
        when (kind) {
            0 -> for (i in 0 until 5) p.circle(mx, my, w * (.46f - .09f * i), c, line = w * .036f, mix = mix)
            1 -> for (i in 0 until 5) { val t = y + w * (.18f + i * .16f); p.trace(Trace().m(x, t).q(x + w * .25f, t - w * .13f, mx, t).q(x + w * .75f, t + w * .13f, x + w, t), c, line = w * .05f, mix = mix) }
            2 -> {
                p.circle(mx, my, w * .29f, c, mix = mix)
                for (i in 0 until 12) {
                    val a = i * Math.PI / 6; val dx = cos(a).toFloat() * w; val dy = sin(a).toFloat() * w
                    p.trace(Trace().m(mx + dx * .36f, my + dy * .36f).l(mx + dx * .47f, my + dy * .47f), c, line = w * .045f, mix = mix)
                }
            }
            3 -> {
                p.trace(Trace().m(mx, y + w * .97f).l(mx, y + w * .06f), c, line = w * .04f)
                for (i in 0 until 4) for (d in intArrayOf(-1, 1)) { val t = y + w * (.34f + i * .18f); p.trace(Trace().m(mx, t).q(mx + d * w * .08f, t - w * .17f, mx + d * w * .4f, t - w * .15f).q(mx + d * w * .32f, t + w * .01f, mx, t).z(), c) }
            }
            4 -> for (i in 0 until 5) for (j in 0 until 5) if ((i + j) % 2 == 0) p.trace(box(x + w * (.05f + i * .18f), y + w * (.05f + j * .18f), w * .18f, w * .18f), c, mix = mix)
            5 -> p.trace(Trace().m(x + w * .68f, y + w * .1f).q(x - w * .02f, y + w * .12f, x + w * .06f, y + w * .56f).q(x + w * .16f, y + w * .98f, x + w * .72f, y + w * .88f).q(x + w * .34f, y + w * .8f, x + w * .34f, y + w * .48f).q(x + w * .36f, y + w * .2f, x + w * .68f, y + w * .1f).z(), c, mix = mix)
            else -> for (i in 0 until 3) { val t = y + w * (.5f + i * .18f); p.trace(Trace().m(x, t).l(x + w * .25f, t - w * .32f).l(x + w * .45f, t - w * .1f).l(x + w * .7f, t - w * .4f).l(x + w, t).l(x + w, y + w * .95f).l(x, y + w * .95f).z(), soft(c, .5f + .2f * i), mix = mix) }
        }
    }
    /** Hills one behind the other, each nearer to [hill] from [back], hiding what's behind them. */
    private fun hills(p: Pen, x: Float, y: Float, w: Float, hill: Int, back: Int) {
        fun part(shift: Int, a: Float): Int = ((back shr shift and 255) * (1 - a) + (hill shr shift and 255) * a).toInt() shl shift
        fun blend(a: Float): Int = (255 shl 24) or part(16, a) or part(8, a) or part(0, a)
        for (i in 0 until 3) { val t = y + w * (.5f + i * .18f); p.trace(Trace().m(x, t).l(x + w * .25f, t - w * .32f).l(x + w * .45f, t - w * .1f).l(x + w * .7f, t - w * .4f).l(x + w, t).l(x + w, y + w * .95f).l(x, y + w * .95f).z(), blend(.45f + .27f * i)) }
    }
    private fun box(x: Float, y: Float, w: Float, h: Float) = Trace().m(x, y).l(x + w, y).l(x + w, y + h).l(x, y + h).z()
    private fun face(h: Int) = when (h % 3) { 0 -> Face.POSTER; 1 -> Face.ROUND; else -> Face.SQUARE }

    /** An ink for each book, never the same as its neighbour's. */
    private fun colours(books: List<Vol>): List<Int> { var last = -1; return books.map { b -> val h = mark(b.title); var i = h % 5; if (i == last) i = (i + 1 + h % 3) % 5; last = i; i } }

    private fun spine(p: Pen, b: Vol, ink: Int, x: Float, floor: Float, w: Float, h: Float) {
        val m = mark(b.title); val y = floor - h; val c = inks[ink]
        if (b.reading) { p.rect(x + w * .58f, y - 26, 22f, 40f, PAPER); p.rect(x + w * .58f, y - 26, 22f, 40f, INK, line = 3f) }
        p.rect(x, y, w, h, c)
        p.rect(x, y + h * .05f, w, 7f, INK); p.rect(x, y + h * .05f + 12, w, 3f, INK)
        val art = min(w * .78f, h * .26f)
        motif(p, m / 7 % 7, x + (w - art) / 2, floor - art - 14, art, over[ink][m % 3])
        val top = y + h * .05f + 30; val room = floor - art - 26 - top; val f = face(m); val t = name(b.title)
        val one = fit(p, t, min(w * .5f, 46f), room, f)
        val words = t.split(' ')
        // Two lines when that lets the title be bigger.
        val two = if (words.size < 2) null else (1 until words.size).map { words.take(it).joinToString(" ") to words.drop(it).joinToString(" ") }.minBy { max(it.first.length, it.second.length) }
        val twoSize = two?.let { min(fit(p, it.first, w * .34f, room, f), fit(p, it.second, w * .34f, room, f)) } ?: 0f
        if (two != null && twoSize > one) { p.text(two.first, x + w / 2 + twoSize * .56f, top, twoSize, f, INK, down = true); p.text(two.second, x + w / 2 - twoSize * .56f, top, twoSize, f, INK, down = true) }
        else p.text(t, x + w / 2, top, one, f, INK, down = true)
        p.rect(x, y, w * .09f, h, soft(-1, .24f)); p.rect(x + w - 4, y, 4f, h, soft(INK, .3f))
    }

    /** Books side by side from [x], thicker with more pages, filling [room] when there are enough of them. Returns where they end. */
    private fun row(p: Pen, books: List<Vol>, x: Float, room: Float, floor: Float, tall: Float, middle: Boolean = false, fat: Float = 1.25f): Float {
        if (books.isEmpty()) return x
        val wide = books.map { 40f + it.pages.coerceIn(80, 1200) / 13f }
        val k = min((room - 3 * books.size) / wide.sum(), tall / 250f * fat)
        val used = wide.sum() * k + 3 * books.size
        var at = if (middle) x + (room - used) / 2 else x
        val inkOf = colours(books)
        books.forEachIndexed { i, b -> val w = wide[i] * k; spine(p, b, inkOf[i], at, floor, w, tall * (.78f + mark(b.title) % 23 / 100f)); at += w + 3 }
        return at
    }

    private fun plant(p: Pen, x: Float, floor: Float, s: Float) {
        motif(p, 3, x + 5 * s, floor - 235 * s, 150 * s, 0xFF0A7268.toInt(), mix = false)
        val pot = Trace().m(x + 18 * s, floor - 90 * s).l(x + 142 * s, floor - 90 * s).l(x + 126 * s, floor).l(x + 34 * s, floor).z()
        p.trace(pot, PINK); p.trace(pot, INK, line = 5 * s)
    }
    private fun mug(p: Pen, x: Float, floor: Float, s: Float) {
        p.trace(Trace().m(x + 140 * s, floor - 88 * s).q(x + 205 * s, floor - 92 * s, x + 196 * s, floor - 52 * s).q(x + 188 * s, floor - 18 * s, x + 140 * s, floor - 26 * s), INK, line = 11 * s)
        p.rect(x, floor - 112 * s, 150 * s, 112 * s, PAPER, round = 10 * s); p.rect(x, floor - 112 * s, 150 * s, 112 * s, INK, line = 5 * s, round = 10 * s)
        motif(p, 2, x + 36 * s, floor - 95 * s, 78 * s, RED)
        for (d in intArrayOf(0, 1)) { val u = x + (52 + d * 40) * s; val t = floor - 128 * s; p.trace(Trace().m(u, t).q(u - 16 * s, t - 22 * s, u, t - 42 * s).q(u + 14 * s, t - 62 * s, u, t - 82 * s), INK, line = 6 * s) }
    }
    private fun stripes(p: Pen, w: Int, h: Int) { p.rect(0f, 0f, w.toFloat(), h.toFloat(), 0xFFF7E3B0.toInt()); for (i in 0 until w step 64) p.rect(i.toFloat(), 0f, 32f, h.toFloat(), 0xFFFBCF6B.toInt()) }

    // ---- the pictures ----

    private fun stamp(books: List<Vol>) = Integer.toHexString(books.joinToString("|") { "${name(it.title)}/${it.pages}/${it.reading}" }.hashCode()) + ".$LOOK"

    /** Your books on a shelf at night. */
    fun night(all: List<Vol>): Pic {
        val books = all.take(30)
        return Pic(2000, 400, "night." + stamp(books)) { p ->
            p.rect(0f, 0f, 2000f, 400f, NIGHT)
            for (i in 0 until 120) p.circle((i * 7919 % 2000).toFloat(), (i * 4241 % 250).toFloat(), 1.4f + i % 4 * .7f, if (i % 9 == 0) GOLD else PAPER)
            p.circle(1640f, 128f, 104f, GOLD); p.circle(1652f, 120f, 104f, PINK, line = 5f)
            row(p, books, 120f, 1760f, 372f, 312f, middle = true)
            p.rect(0f, 372f, 2000f, 28f, RED); p.rect(0f, 372f, 2000f, 5f, INK)
        }
    }

    /** A sunny sill, with what you're reading in a pile. */
    fun sill(all: List<Vol>): Pic {
        val pile = (all.filter { it.reading } + all.filter { !it.reading }).take(4)
        val rest = all.filter { it !in pile }.take(12)
        return Pic(2000, 400, "sill." + stamp(pile) + stamp(rest)) { p ->
            stripes(p, 2000, 400)
            val floor = 368f
            // The window.
            p.rect(1420f, 34f, 300f, 250f, 0xFF9FE0EE.toInt()); p.circle(1610f, 140f, 62f, GOLD)
            p.inside(1420f, 34f, 300f, 250f) { hills(p, 1400f, 60f, 340f, 0xFF12A493.toInt(), 0xFF9FE0EE.toInt()) }
            p.rect(1420f, 34f, 300f, 250f, INK, line = 9f); p.rect(1566f, 34f, 8f, 250f, INK); p.rect(1420f, 155f, 300f, 8f, INK)
            row(p, rest.take(7), 110f, 430f, floor, 290f); row(p, rest.drop(7), 1742f, 186f, floor, 270f)
            mug(p, 566f, floor, 1.05f); plant(p, 1240f, floor, 1.15f)
            val high = 62f; val inkOf = colours(pile)
            pile.reversed().forEachIndexed { i, b ->
                val at = pile.size - 1 - i; val m = mark(b.title); val w = 400f + b.pages.coerceIn(80, 900) / 9f; val x = 1000f - w / 2 + (m % 5 - 2) * 11f; val y = floor - (i + 1) * high; val f = face(m); val c = inks[inkOf[at]]
                if (b.reading) { p.rect(x + w - 8, y + 22, 40f, 18f, PAPER); p.rect(x + w - 8, y + 22, 40f, 18f, INK, line = 3f) }
                p.rect(x, y, w, high, c); p.rect(x + 20, y, 7f, high, INK); p.rect(x + 32, y, 3f, high, INK); p.rect(x, y, w, 7f, soft(-1, .25f)); p.rect(x, y + high - 3, w, 3f, INK)
                motif(p, m / 7 % 7, x + w - 62, y + 9, 44f, over[inkOf[at]][m % 3])
                val t = name(b.title); val z = fit(p, t, 34f, w - 130, f); p.text(t, x + 52, y + high / 2 + z * .35f, z, f, INK)
            }
            p.rect(0f, floor, 2000f, 32f, INK)
        }
    }

    /** The books you've finished, on as many shelves as they need (three at most). */
    fun bookcase(all: List<Vol>): Pic {
        val books = all.take(54); val shelves = ((books.size + 15) / 16).coerceIn(1, 3); val h = shelves * 290
        return Pic(1400, h, "case." + stamp(books)) { p ->
            stripes(p, 1400, h)
            val each = (books.size + shelves - 1) / shelves
            for (i in 0 until shelves) {
                val floor = (i + 1) * 290f - 20; val left = i % 2 == 1; val some = books.drop(i * each).take(each)
                // Something beside the books where there's room for it.
                val wide = if (some.size >= 15) 1340f else 1100f
                val end = row(p, some, if (left && wide < 1300) 270f else 30f, wide, floor, 244f, fat = 1.5f)
                if (wide < 1300) { if (left) mug(p, 46f, floor, 1f) else plant(p, 1200f, floor, .95f) }
                if (end < 760) { if (left) plant(p, 1200f, floor, .95f) else mug(p, 900f, floor, 1f) }
                p.rect(0f, floor, 1400f, 20f, INK)
            }
        }
    }

    /** Streak, the week's pages and the year's books. */
    fun poster(n: Numbers): Pic = Pic(1400, 520, "poster.$LOOK.${n.streak}.${n.week}.${n.year}.${n.finished}.${n.goal}") { p ->
        p.rect(0f, 0f, 1400f, 520f, PAPER)
        p.rect(0f, 0f, 430f, 520f, RED)
        p.inside(0f, 0f, 430f, 520f) { motif(p, 2, 180f, 306f, 300f, GOLD, mix = false) }
        val big = n.streak.toString(); p.text(big, 36f, 226f, fit(p, big, 230f, 350f, Face.POSTER), Face.POSTER, INK)
        p.text(if (n.streak == 1) "day in a row" else "days in a row", 42f, 292f, 40f, Face.POSTER, INK)
        val sum = String.format(java.util.Locale.US, "%,d", n.week.sumOf { it.second })
        val wide = p.width(sum, 36f, Face.POSTER); p.text("Pages this week", 480f, 70f, fit(p, "Pages this week", 36f, 390f - wide, Face.POSTER), Face.POSTER, INK); p.text(sum, 886f, 70f, 36f, Face.POSTER, 0xFFD9283A.toInt(), align = 1)
        val most = max(1, n.week.maxOfOrNull { it.second } ?: 1)
        n.week.forEachIndexed { i, (d, v) ->
            val x = 480f + i * 58; val h = if (v == 0) 5f else max(12f, 300f * v / most)
            p.rect(x, 440 - h, 50f, h, if (v == 0) INK else inks[(i + 1) % 5])
            if (v > 0) { if (h > 70 && i % 2 == 0) p.inside(x, 440 - h, 50f, h) { motif(p, 1, x, 440 - h + 4, 50f, soft(INK, .55f)) }; val t = v.toString(); p.text(t, x + 25, 428 - h, fit(p, t, 21f, 54f, Face.PLAIN), Face.PLAIN, INK, align = 2) }
            p.text(d, x + 25, 476f, 20f, Face.PLAIN, INK, align = 2)
        }
        p.rect(930f, 0f, 470f, 520f, BLUE)
        val t = if (n.goal > 0) "${n.year}: ${n.finished} of ${n.goal} books" else "${n.year}: ${n.finished} book" + if (n.finished == 1) "" else "s"
        p.text(t, 966f, 70f, fit(p, t, 36f, 400f, Face.POSTER), Face.POSTER, INK)
        // Past a hundred, each stands for a share of the goal.
        val want = if (n.goal > 0) max(n.goal, n.finished) else max(10, (n.finished + 9) / 10 * 10)
        val slots = min(want, 100); val full = if (want <= 100) min(n.finished, slots) else (n.finished.toLong() * 100 / want).toInt().coerceAtMost(100)
        val cols = if (slots <= 10) 5 else if (slots <= 24) 8 else if (slots <= 40) 10 else if (slots <= 75) 15 else 20; val rows = max(1, (slots + cols - 1) / cols)
        val cw = 400f / cols; val rh = min(196f, 400f / rows); val y0 = 98f
        for (i in 0 until slots) {
            val x = 966f + i % cols * cw; val y = y0 + i / cols * rh; val dip = i * 7 % 5 * rh * .04f
            if (i < full) { val k = intArrayOf(RED, PAPER, GOLD, PINK, TEAL)[(i * 3 + i % 2) % 5]; p.rect(x, y + dip, cw * .82f, rh * .86f - dip, k); p.rect(x, y + rh * .25f, cw * .82f, max(3f, rh * .05f), INK) }
            else p.rect(x + 2, y + 2, cw * .82f - 4, rh * .86f - 6, INK, line = 2.5f, dash = true)
        }
        for (r in 0 until rows) p.rect(954f, y0 + r * rh + rh * .86f, 416f, 7f, INK)
    }

    /** The last 53 weeks, a patch a day: lit when you read, brighter with more pages. */
    fun patchwork(pages: Map<String, Int>, today: LocalDate): Pic {
        val from = today.minusDays(52L * 7 + (today.dayOfWeek.value - 1))
        val days = (0L..java.time.temporal.ChronoUnit.DAYS.between(from, today)).map { from.plusDays(it) }
        val read = days.map { pages[it.toString()] ?: 0 }
        val usual = read.filter { it > 0 }.sorted().let { if (it.isEmpty()) 1 else it[it.size * 3 / 4] }.coerceAtLeast(1)
        return Pic(2000, 400, "quilt.$LOOK.$today." + Integer.toHexString(read.hashCode())) { p ->
            p.rect(0f, 0f, 2000f, 400f, NIGHT)
            // Notion crops the sides, and the newest days are at one: they're kept clear of it.
            for (i in 0 until 60) p.circle((i * 7919 % 170).toFloat() + if (i % 2 == 0) 0f else 1830f, (i * 4241 % 400).toFloat(), 1.4f + i % 4 * .7f, if (i % 9 == 0) GOLD else PAPER)
            val w = 1660f / 53; val h = 400f / 7
            days.forEachIndexed { i, d ->
                val x = 170 + i / 7 * w + 1; val y = i % 7 * h + 1; val v = read[i]; val cw = w - 2; val ch = h - 2
                val own = inks[(d.monthValue + if (d.dayOfMonth % 7 == 3) 2 else 0) % 5]
                // A day without reading is its month's colour, waiting in the dark.
                p.rect(x, y, cw, ch, DUSK); p.rect(x, y, cw, ch, soft(own, if (v == 0) .34f + .06f * (mark("$d") % 4) else .72f + .28f * min(1f, v.toFloat() / usual)))
                if (v == 0) return@forEachIndexed
                when (mark(d.toString()) % 7) {
                    0 -> p.trace(Trace().m(x, y).l(x + cw, y).l(x, y + ch).z(), soft(PAPER, .85f))
                    1 -> p.circle(x + cw / 2, y + ch / 2, 8f, soft(INK, .85f))
                    2 -> for (k in 1..3) p.rect(x + 3, y + ch * k / 4 - 2, cw - 6, 4f, soft(INK, .85f))
                    3 -> p.circle(x + cw / 2, y + ch / 2, 9f, soft(PAPER, .95f), line = 4f)
                }
            }
        }
    }

    /** Your latest highlight, set like a print. */
    fun quote(text: String?, book: String?): Pic {
        val said = text?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
        return Pic(1400, 480, "quote.$LOOK." + Integer.toHexString((said + "|" + book).hashCode())) { p ->
            val m = mark(book ?: "Readync"); val (back, hill, sun) = listOf(Triple(PINK, BLUE, GOLD), Triple(TEAL, BLUE, GOLD), Triple(GOLD, RED, PINK), Triple(BLUE, PINK, GOLD))[m % 4]
            p.rect(0f, 0f, 1400f, 480f, back)
            p.circle(1180f, 140f, 92f, sun)
            p.inside(0f, 0f, 1400f, 480f) { hills(p, 840f, -90f, 620f, hill, back) }
            p.text("“", 44f, 200f, 230f, Face.POSTER, if (back == PINK) RED else PAPER)
            val t = said ?: "The next line you highlight goes here."
            var size = 60f; var lines = wrap(p, t, size, 700f, Face.POSTER)
            while (size > 30f && (lines.size * size * 1.2f > 270f || lines.any { p.width(it, size, Face.POSTER) > 715f })) { size -= 3f; lines = wrap(p, t, size, 700f, Face.POSTER) }
            val room = (270f / (size * 1.2f)).toInt()
            if (lines.size > room) lines = lines.take(room).let { it.dropLast(1) + (it.last().trimEnd('.', ',', ';', ' ') + "…") }
            val top = 120f + (270f - lines.size * size * 1.2f) / 2
            lines.forEachIndexed { i, l -> p.text(l, 74f, top + size + i * size * 1.2f, fit(p, l, size, 715f, Face.POSTER), Face.POSTER, INK) }
            book?.let { val b = name(it); p.text(b, 76f, 438f, fit(p, b, 26f, 700f, Face.PLAIN), Face.PLAIN, INK) }
        }
    }

    // ---- charts, for pages with room for as many as you like (Obsidian) ----

    /** Pages for each of the last twelve months, as spines on a shelf: the taller, the more you read. */
    fun months(all: List<Pair<String, Int>>): Pic = Pic(1400, 520, "months.$LOOK.$all") { p ->
        p.rect(0f, 0f, 1400f, 520f, PAPER)
        heading(p, "Pages each month", String.format(java.util.Locale.US, "%,d", all.sumOf { it.second }) + " in a year", 1400f)
        val most = max(1, all.maxOfOrNull { it.second } ?: 1); val step = 1320f / max(1, all.size)
        all.forEachIndexed { i, (m, v) ->
            val x = 44f + i * step; val w = step - 12; val h = if (v == 0) 6f else max(16f, 290f * v / most); val y = 456f - h
            p.rect(x, y, w, h, if (v == 0) soft(INK, .3f) else inks[i % 5])
            if (h > 60) { p.rect(x, y + 12, w, 6f, INK); p.rect(x, y + 22, w, 3f, INK) }
            if (h > 150) motif(p, i % 7, x + w * .16f, 456f - w * .8f, w * .68f, over[i % 5][i % 3])
            if (v > 0) { val t = String.format(java.util.Locale.US, "%,d", v); p.text(t, x + w / 2, y - 10, fit(p, t, 24f, w + 8, Face.PLAIN), Face.PLAIN, INK, align = 2) }
            p.text(m, x + w / 2, 498f, fit(p, m, 23f, w, Face.PLAIN), Face.PLAIN, INK, align = 2)
        }
        p.rect(0f, 456f, 1400f, 8f, INK)
    }

    /** The books you finished in each of the last twelve months, piled up. */
    fun piles(all: List<Pair<String, Int>>): Pic = Pic(1400, 520, "piles.$LOOK.$all") { p ->
        p.rect(0f, 0f, 1400f, 520f, GOLD)
        val n = all.sumOf { it.second }
        heading(p, "Books finished", "$n in a year", 1400f)
        val step = 1320f / max(1, all.size); val most = max(1, all.maxOfOrNull { it.second } ?: 1); val high = min(38f, 296f / most)
        all.forEachIndexed { i, (m, v) ->
            val x = 44f + i * step; val w = step - 12
            // Past what can be told apart, a pile is one block to scale.
            if (high >= 5f) for (k in 0 until v) {
                val q = mark("$m$k"); val y = 456f - (k + 1) * high; val dx = (q % 5 - 2) * w * .03f; val bw = w * (.8f + q % 4 * .04f)
                p.rect(x + (w - bw) / 2 + dx, y, bw, high, intArrayOf(RED, PAPER, TEAL, PINK, BLUE)[(k + i) % 5]); p.rect(x + (w - bw) / 2 + dx, y + high - 2, bw, 2f, INK); if (high > 14) p.rect(x + (w - bw) / 2 + dx + 10, y, 5f, high, INK)
            } else if (v > 0) p.rect(x + w * .1f, 456f - 296f * v / most, w * .8f, 296f * v / most, RED)
            if (v > 0) p.text("$v", x + w / 2, 456f - v * high - 12, 28f, Face.POSTER, INK, align = 2)
            p.text(m, x + w / 2, 498f, fit(p, m, 23f, w, Face.PLAIN), Face.PLAIN, INK, align = 2)
        }
        p.rect(0f, 456f, 1400f, 8f, INK)
    }

    /** How many books got each number of stars, five first. */
    fun ratings(five: List<Int>): Pic = Pic(900, 700, "ratings.$LOOK.$five") { p ->
        p.rect(0f, 0f, 900f, 700f, TEAL)
        val n = five.sum(); val most = max(1, five.maxOrNull() ?: 1)
        heading(p, "How you rate", if (n == 0) "" else String.format(java.util.Locale.US, "%.1f on average", five.withIndex().sumOf { (i, v) -> (5 - i) * v }.toDouble() / n), 900f)
        five.forEachIndexed { i, v ->
            val y = 130f + i * 108
            for (k in 0 until 5 - i) star(p, 44f + 20 + k * 44, y + 38, 20f, INK)
            val w = if (v == 0) 6f else max(14f, 480f * v / most)
            p.rect(280f, y, w, 76f, if (v == 0) soft(INK, .35f) else intArrayOf(GOLD, PINK, PAPER, BLUE, RED)[i])
            if (w > 90) { p.rect(280f + w - 26, y, 6f, 76f, INK); p.rect(280f + w - 14, y, 3f, 76f, INK) }
            p.text("$v", 280f + w + 16, y + 52, 38f, Face.POSTER, INK)
        }
    }

    /** Pages by day of the week, Monday first: a sun for each, bigger with more. */
    fun weekdays(all: List<Pair<String, Int>>): Pic = Pic(900, 700, "weekdays.$LOOK.$all") { p ->
        p.rect(0f, 0f, 900f, 700f, BLUE)
        val most = all.maxOfOrNull { it.second } ?: 0; val best = all.firstOrNull { it.second == most && most > 0 }
        heading(p, "Your reading days", "", 900f)
        all.forEachIndexed { i, (d, v) ->
            // Four, then three between them.
            val x = if (i < 4) 126f + i * 216 else 234f + (i - 4) * 216; val y = if (i < 4) 236f else 484f
            val r = if (most == 0) 16f else max(16f, 98f * kotlin.math.sqrt(v.toFloat() / most))
            p.circle(x, y, r, if (d == best?.first) GOLD else if (v == 0) soft(INK, .35f) else intArrayOf(PINK, PAPER, RED, TEAL)[i % 4])
            if (r > 60) p.circle(x, y, r - 12, INK, line = 4f)
            val share = if (v == 0 || all.sumOf { it.second } == 0) "" else "${Math.round(v * 100.0 / all.sumOf { it.second })}%"
            if (r > 44) p.text(share, x, y + 13, 36f, Face.POSTER, INK, align = 2)
            p.text(d, x, y + 136, fit(p, d, 27f, 200f, Face.PLAIN), Face.PLAIN, INK, align = 2)
        }
    }

    /** The writers you've finished the most books by. */
    fun writers(all: List<Pair<String, Int>>): Pic = all.take(5).let { top ->
        Pic(900, 700, "writers.$LOOK.$top") { p ->
            p.rect(0f, 0f, 900f, 700f, PINK)
            heading(p, "Your writers", "", 900f)
            if (top.isEmpty()) p.text("Finish a book and its writer goes here.", 44f, 390f, fit(p, "Finish a book and its writer goes here.", 34f, 810f, Face.PLAIN), Face.PLAIN, INK)
            val most = max(1, top.maxOfOrNull { it.second } ?: 1)
            top.forEachIndexed { i, (who, v) ->
                val y = 112f + i * 114; val t = who.trim()
                p.text(t, 44f, y + 32, fit(p, t, 33f, 810f, Face.POSTER), Face.POSTER, INK)
                // A small book for each, or a share of the row once there are many.
                val slots = if (most <= 20) v else max(1, v * 20 / most)
                for (k in 0 until slots) { val x = 44f + k * 37; p.rect(x, y + 46, 31f, 50f, intArrayOf(BLUE, GOLD, PAPER, TEAL, RED)[(k + i) % 5]); p.rect(x, y + 54, 31f, 5f, INK) }
                p.text("$v", 44f + slots * 37 + 10, y + 86, 32f, Face.POSTER, INK)
            }
        }
    }

    /** How long the books you finish are: each as wide as the books it stands for. */
    fun lengths(all: List<Pair<String, Int>>): Pic = Pic(900, 700, "lengths.$LOOK.$all") { p ->
        p.rect(0f, 0f, 900f, 700f, NIGHT)
        heading(p, "Short or long?", "", 900f, PAPER)
        val most = max(1, all.maxOfOrNull { it.second } ?: 1); val wide = floatArrayOf(84f, 128f, 176f, 236f); var x = 60f
        all.take(4).forEachIndexed { i, (t, v) ->
            val w = wide[i]; val h = if (v == 0) 8f else max(24f, 380f * v / most); val y = 610f - h
            p.rect(x, y, w, h, if (v == 0) DUSK else inks[(i * 2 + 1) % 5])
            if (h > 60) { p.rect(x, y + 14, w, 7f, INK); p.rect(x, y + 26, w, 3f, INK) }
            if (h > 150) motif(p, (i * 2 + 3) % 7, x + w / 2 - 38, 610f - 92, 76f, INK)
            p.text("$v", x + w / 2, y - 14, 38f, Face.POSTER, PAPER, align = 2)
            p.text(t, x + w / 2, 652f, fit(p, t, 24f, w + 34, Face.PLAIN), Face.PLAIN, PAPER, align = 2)
            x += w + 52
        }
        p.rect(0f, 610f, 900f, 8f, RED)
    }

    /**
     * Columns, each made of parts ([bars]: one row of numbers per part, in the order of [key]); [line] is a level drawn across.
     * [tenths]: the numbers are ten times what they stand for (an average rating).
     */
    fun columns(title: String, side: String, labels: List<String>, bars: List<List<Int>>, key: List<String> = emptyList(), wide: Int = 1400, ground: Int = 0, line: Int = 0, tenths: Boolean = false): Pic =
        Pic(wide, 560, "columns.$LOOK.$title.$side.$labels.${Integer.toHexString(bars.hashCode())}.$key.$wide.$ground.$line") { p ->
            val back = intArrayOf(PAPER, GOLD, TEAL, PINK, BLUE, NIGHT)[ground]; val ink = if (back == NIGHT) PAPER else INK
            // No part in the ground's own colour.
            val parts = (inks.toList() + PAPER + INK).filter { it != back && !(it == INK && back == NIGHT) }
            p.rect(0f, 0f, wide.toFloat(), 560f, back); heading(p, title, side, wide.toFloat(), ink)
            val sums = labels.indices.map { i -> bars.sumOf { it.getOrElse(i) { 0 } } }; val most = max(1, max(line, sums.maxOrNull() ?: 0))
            val floor = if (key.isEmpty()) 500f else 440f; val high = floor - 150f; val step = (wide - 88f) / max(1, labels.size); val w = min(step * .8f, 90f)
            if (line > 0) { val y = floor - high * line / most; for (i in 0 until ((wide - 88) / 16)) p.rect(44f + i * 16, y, 9f, 3f, soft(ink, .55f)) }
            labels.forEachIndexed { i, l ->
                val x = 44f + i * step + (step - w) / 2; var y = floor
                bars.forEachIndexed { k, b -> val v = b.getOrElse(i) { 0 }; if (v > 0) { val h = high * v / most; y -= h; p.rect(x, y, w, h, parts[(if (bars.size == 1) i else k) % parts.size]); if (bars.size > 1) p.rect(x, y, w, 2f, back) } }
                if (sums[i] > 0) { if (floor - y > 46 && bars.size == 1 && w > 26) { p.rect(x, y + 10, w, 5f, INK); p.rect(x, y + 19, w, 2.5f, INK) }
                    val t = if (tenths) String.format(java.util.Locale.US, "%.1f", sums[i] / 10.0) else String.format(java.util.Locale.US, "%,d", sums[i]); p.text(t, x + w / 2, y - 9, fit(p, t, 22f, step - 3, Face.PLAIN), Face.PLAIN, ink, align = 2) }
                else p.rect(x, floor - 4, w, 4f, soft(ink, .3f))
                if (l.isNotEmpty()) p.text(l, x + w / 2, floor + 34, max(13f, fit(p, l, 21f, step - 4, Face.PLAIN)).let { z -> if (p.width(l, z, Face.PLAIN) > step - 2) fit(p, l, z, step - 2, Face.PLAIN) else z }, Face.PLAIN, ink, align = 2)
            }
            p.rect(0f, floor, wide.toFloat(), 6f, if (back == NIGHT) RED else INK)
            if (key.isNotEmpty()) { val room = (wide - 88f) / min(4, key.size); key.take(8).forEachIndexed { i, k -> val x = 44f + i % 4 * room; val y = 500f + i / 4 * 32; p.rect(x, y, 20f, 20f, parts[i % parts.size]); val t = name(k).ifEmpty { k }; p.text(t, x + 30, y + 17, fit(p, t, 20f, room - 44, Face.PLAIN), Face.PLAIN, ink) } }
        }

    /** A ring with a share for each, and the whole in its middle. */
    fun ring(title: String, middle: String, under: String, all: List<Pair<String, Int>>): Pic = Pic(900, 700, "ring.$LOOK.$title.$middle.$under.$all") { p ->
        p.rect(0f, 0f, 900f, 700f, PAPER); heading(p, title, "", 900f)
        val sum = all.sumOf { it.second }; val cx = 300f; val cy = 390f; var a = -Math.PI / 2
        if (sum == 0) p.circle(cx, cy, 200f, soft(INK, .2f), line = 76f)
        all.filter { it.second > 0 }.forEachIndexed { i, (_, v) ->
            val b = a + 2 * Math.PI * v / sum; val steps = max(2, (120.0 * v / sum).toInt()); val t = Trace()
            for (k in 0..steps) { val g = a + (b - a) * k / steps; val x = cx + 238f * cos(g).toFloat(); val y = cy + 238f * sin(g).toFloat(); if (k == 0) t.m(x, y) else t.l(x, y) }
            for (k in steps downTo 0) { val g = a + (b - a) * k / steps; t.l(cx + 162f * cos(g).toFloat(), cy + 162f * sin(g).toFloat()) }
            p.trace(t.z(), inks[i % 5]); a = b
        }
        p.circle(cx, cy, 238f, INK, line = 5f); p.circle(cx, cy, 162f, INK, line = 5f)
        p.text(middle, cx, cy + 20, fit(p, middle, 84f, 270f, Face.POSTER), Face.POSTER, INK, align = 2); p.text(under, cx, cy + 64, fit(p, under, 26f, 240f, Face.PLAIN), Face.PLAIN, INK, align = 2)
        val shown = all.filter { it.second > 0 }.take(5)
        shown.forEachIndexed { i, (n, v) -> val y = 390f - shown.size * 45 + i * 90; p.rect(590f, y, 34f, 50f, inks[i % 5]); p.rect(590f, y + 8, 34f, 5f, INK); p.text(n, 642f, y + 20, fit(p, n, 28f, 230f, Face.POSTER), Face.POSTER, INK); p.text("$v, ${Math.round(v * 100.0 / sum)}%", 642f, y + 50, 23f, Face.PLAIN, INK) }
    }

    /** One big number. */
    fun count(n: Int, what: String, ground: Int): Pic = Pic(900, 420, "count.$LOOK.$n.$what.$ground") { p ->
        p.rect(0f, 0f, 900f, 420f, inks[ground % 5]); p.inside(0f, 0f, 900f, 420f) { motif(p, ground % 7, 560f, 60f, 400f, over[ground % 5][0].let { if (it == INK) soft(INK, .16f) else soft(it, .5f) }, mix = false) }
        val t = String.format(java.util.Locale.US, "%,d", n); p.text(t, 48f, 240f, fit(p, t, 210f, 780f, Face.POSTER), Face.POSTER, INK); p.text(what, 54f, 332f, fit(p, what, 52f, 780f, Face.POSTER), Face.POSTER, INK)
    }

    // ---- themes ----

    /** The same pictures in other inks: what each of the colours above becomes. */
    enum class Theme(val id: String, val title: String, val about: String, private val inks: Map<Int, Int> = emptyMap()) {
        PRINT("print", "Print shop", "Bright inks on paper, like a silk-screened poster"),
        MIDNIGHT("midnight", "Midnight library", "Lamplight on deep blue, for dark mode", mapOf(
            PAPER to 0xFF14213D.toInt(), INK to 0xFFF6E7C8.toInt(), NIGHT to 0xFF0B132B.toInt(), DUSK to 0xFF1C2B4F.toInt(),
            RED to 0xFFA63446.toInt(), GOLD to 0xFFB0772B.toInt(), TEAL to 0xFF1F6F78.toInt(), PINK to 0xFF8B4A7E.toInt(), BLUE to 0xFF3D5A98.toInt())),
        GARDEN("garden", "Garden shelf", "Leaf, rose and cream, like pressed flowers in a book", mapOf(
            PAPER to 0xFFFBF5E6.toInt(), INK to 0xFF2F3E2E.toInt(), NIGHT to 0xFF2F4B3C.toInt(), DUSK to 0xFF44634F.toInt(),
            RED to 0xFFD97B66.toInt(), GOLD to 0xFFE9BF6B.toInt(), TEAL to 0xFF8DB48E.toInt(), PINK to 0xFFEBB4B4.toInt(), BLUE to 0xFFA9BBD6.toInt())),
        ;

        fun ink(c: Int): Int = inks[c or (0xFF shl 24)]?.let { (c and (0xFF shl 24)) or (it and 0xFFFFFF) } ?: c

        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
    }

    /** [pic] in [theme]'s inks. */
    fun Pic.inked(theme: Theme): Pic = if (theme == Theme.PRINT) this else Pic(w, h, "${theme.id}.$stamp") { p ->
        draw(object : Pen {
            override fun rect(x: Float, y: Float, w: Float, h: Float, color: Int, line: Float, round: Float, dash: Boolean) = p.rect(x, y, w, h, theme.ink(color), line, round, dash)
            // A second ink multiplied over the first would go black on dark paper.
            override fun circle(x: Float, y: Float, r: Float, color: Int, line: Float, mix: Boolean) = p.circle(x, y, r, theme.ink(color), line, mix && theme != Theme.MIDNIGHT)
            override fun trace(t: Trace, color: Int, line: Float, mix: Boolean) = p.trace(t, theme.ink(color), line, mix && theme != Theme.MIDNIGHT)
            override fun text(t: String, x: Float, y: Float, size: Float, face: Face, color: Int, align: Int, down: Boolean) = p.text(t, x, y, size, face, if (theme == Theme.MIDNIGHT && color == PAPER) theme.ink(INK) else theme.ink(color), align, down)
            override fun width(t: String, size: Float, face: Face) = p.width(t, size, face)
            override fun inside(x: Float, y: Float, w: Float, h: Float, draw: () -> Unit) = p.inside(x, y, w, h, draw)
        })
    }

    private fun heading(p: Pen, t: String, side: String, wide: Float, ink: Int = INK) {
        val small = if (side.isEmpty()) 0f else p.width(side, 27f, Face.PLAIN)
        p.text(t, 44f, 74f, fit(p, t, 44f, wide - 120 - small, Face.POSTER), Face.POSTER, ink)
        if (side.isNotEmpty()) p.text(side, wide - 44, 72f, 27f, Face.PLAIN, ink, align = 1)
    }
    private fun star(p: Pen, x: Float, y: Float, r: Float, c: Int) {
        val t = Trace()
        for (i in 0 until 10) { val a = Math.PI * i / 5 - Math.PI / 2; val d = if (i % 2 == 0) r else r * .42f; val px = x + d * cos(a).toFloat(); val py = y + d * sin(a).toFloat(); if (i == 0) t.m(px, py) else t.l(px, py) }
        p.trace(t.z(), c)
    }

    /** What a drawn cover is known by: the same book gets the same one. */
    fun coverKey(title: String, author: String?) = "drawn:$LOOK:${name(title)}|${author.orEmpty()}"

    fun cover(title: String, author: String?): Pic = Pic(600, 900, coverKey(title, author)) { p ->
        val m = mark(title); val ink = m % 5; val f = face(m); val t = name(title)
        p.rect(0f, 0f, 600f, 900f, inks[ink])
        motif(p, m / 7 % 7, 72f, 372f, 456f, soft(INK, .14f)); motif(p, m / 7 % 7, 62f, 362f, 456f, over[ink][m % 3])
        p.rect(0f, 0f, 22f, 900f, soft(INK, .25f))
        var size = 96f; var lines = wrap(p, t, size, 500f, f)
        while (size > 34f && (lines.size * size * 1.04f > 310f || lines.any { p.width(it, size, f) > 510f })) { size -= 4f; lines = wrap(p, t, size, 500f, f) }
        lines.forEachIndexed { i, l -> p.text(l, 52f, 48f + size * .85f + i * size * 1.04f, fit(p, l, size, 510f, f), f, INK) }
        p.rect(0f, 836f, 600f, 64f, INK)
        author?.takeIf { it.isNotBlank() }?.let { p.text(it, 52f, 878f, fit(p, it, 27f, 510f, Face.PLAIN), Face.PLAIN, PAPER) }
    }
}
