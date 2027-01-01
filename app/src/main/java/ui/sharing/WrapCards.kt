package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.finishDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The second set of cards for a stretch of time (31 Dec): thirty pictures, each with its own
 * layout, colours and way of showing the numbers (a front page, a festival bill, a metro map, a
 * tree's rings…) instead of the shared page of [ShareCards]. The numbers are [Wrapped.Data]'s and
 * [WrapStats]', so they say what the Stats tab says. This file holds the kit and the wrap-ups;
 * CoverCards, WrapCardsBest, WrapCardsCharts and WrapCardsFun the rest.
 */
internal object WrapCards {

    /** Draws [kind] on [pad]; null when it's drawn, else why it can't be. */
    fun draw(pad: ShareCards.Pad, kind: ShareCards.Kind, st: ShareCards.Stretch): String? {
        val a = Art(pad, st)
        return when (kind) {
            ShareCards.Kind.MOSAIC -> mosaic(a)
            ShareCards.Kind.BENTO -> bento(a)
            ShareCards.Kind.NEWSPAPER -> newspaper(a)
            ShareCards.Kind.MAGAZINE -> magazine(a)
            ShareCards.Kind.FILM -> film(a)
            ShareCards.Kind.VERSUS -> CoverCards.versus(a)
            ShareCards.Kind.PODIUM -> WrapCardsBest.podium(a)
            ShareCards.Kind.POLAROIDS -> WrapCardsBest.polaroids(a)
            ShareCards.Kind.FESTIVAL -> CoverCards.authors(a)
            ShareCards.Kind.VINYL -> CoverCards.topTen(a)
            ShareCards.Kind.PERSONA -> CoverCards.persona(a)
            ShareCards.Kind.SWATCHES -> WrapCardsBest.swatches(a)
            ShareCards.Kind.SKYLINE -> CoverCards.stacks(a)
            ShareCards.Kind.STREAM -> CoverCards.shelves(a)
            ShareCards.Kind.RAYS -> CoverCards.wheel(a)
            ShareCards.Kind.TIMEMACHINE -> WrapCardsCharts.timeMachine(a)
            ShareCards.Kind.ELEMENTS -> WrapCardsFun.elements(a)
            ShareCards.Kind.BOARD -> WrapCardsFun.board(a)
            else -> "Not a card for a stretch of time"
        }
    }

    // ---- the kit ----

    /** One card's canvas with what these cards share: the edges, the faces, text that always fits, shapes. */
    class Art(val p: ShareCards.Pad, val st: ShareCards.Stretch) {
        val cv: Canvas = p.cv
        val W = p.w.toFloat()
        val H = p.h.toFloat()
        val dark = p.look.dark
        val f = p.f
        val d: Wrapped.Data get() = st.d
        val books: List<Book> get() = st.finished
        /** Clear of a story's own bars at the top, and of the mark at the foot. */
        val top = if (p.tall) 150f else 64f
        val bot = H - if (p.tall) 140f else 84f
        /** 1 for a story, less where there's less room. */
        val k = if (p.tall) 1f else if (p.sq) 0.74f else 0.86f

        val poster: Typeface by lazy { face(R.font.card_anton) }
        val swash: Typeface by lazy { face(R.font.card_shrikhand) }
        val fraunces: Typeface by lazy { face(R.font.riso_fraunces) }
        val oldstyle: Typeface by lazy { face(R.font.book_oldstandard) }
        val oldItalic: Typeface by lazy { face(R.font.book_oldstandard_italic) }
        val young: Typeface by lazy { face(R.font.book_youngserif) }
        val instrument: Typeface by lazy { face(R.font.book_instrument) }
        val instrumentItalic: Typeface by lazy { face(R.font.book_instrument_italic) }
        val tech: Typeface by lazy { face(R.font.book_tektur) }
        private fun face(id: Int) = faces.getOrPut(id) { runCatching { ResourcesCompat.getFont(p.context, id) }.getOrNull() ?: f.interBold }

        fun paint(c: Int, stroke: Float = 0f) = p.paint(c, stroke)
        fun bg(c: Int) = cv.drawColor(c)
        /** A top-to-bottom wash of colours over the whole card. */
        fun wash(vararg c: Int, from: Float = 0f, to: Float = H) = cv.drawRect(0f, from, W, to, Paint().apply { shader = LinearGradient(0f, from, 0f, to, c, null, Shader.TileMode.CLAMP) })
        fun box(l: Float, t: Float, r: Float, b: Float, c: Int, rad: Float = 0f) = cv.drawRoundRect(RectF(l, t, r, b), rad, rad, paint(c))
        fun frame(l: Float, t: Float, r: Float, b: Float, c: Int, w: Float, rad: Float = 0f) = cv.drawRoundRect(RectF(l, t, r, b), rad, rad, paint(c, w).apply { strokeJoin = Paint.Join.MITER })
        fun hline(y: Float, l: Float, r: Float, c: Int, w: Float = 3f) = cv.drawRect(l, y - w / 2, r, y + w / 2, paint(c))
        fun dash(x1: Float, y1: Float, x2: Float, y2: Float, c: Int, w: Float = 3f, on: Float = 12f, off: Float = 10f) = cv.drawLine(x1, y1, x2, y2, paint(c, w).apply { pathEffect = DashPathEffect(floatArrayOf(on, off), 0f) })
        fun soft(r: RectF, rad: Float, blur: Float, a: Int = 90, dy: Float = 10f) = cv.drawRoundRect(RectF(r).apply { offset(0f, dy) }, rad, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = a shl 24; maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) })
        fun glow(x: Float, y: Float, r: Float, c: Int, a: Int = 255) = cv.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(x, y, r, intArrayOf(Ink.alpha(c, a), Ink.alpha(c, a / 3), Ink.alpha(c, 0)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP) })

        fun tp(face: Typeface, size: Float, c: Int, align: Paint.Align = Paint.Align.LEFT, sp: Float = 0f): TextPaint =
            p.tp(face, size, c).apply { textAlign = align; letterSpacing = sp }

        /** One line on its baseline, made smaller to fit [maxW] (to six tenths, then cut); returns its width. */
        fun text(t: String, x: Float, y: Float, face: Typeface, size: Float, c: Int, maxW: Float = Float.MAX_VALUE, align: Paint.Align = Paint.Align.LEFT, sp: Float = 0f, least: Float = 0.6f): Float {
            if (t.isBlank()) return 0f
            @Suppress("NAME_SHADOWING") val t = ever(t)
            val q = tp(face, size, c, align, sp)
            val w = q.measureText(t)
            if (w > maxW) { q.textSize = size * max(least, maxW / w); while (q.textSize > size * least && q.measureText(t) > maxW) q.textSize *= 0.97f }
            val s = if (q.measureText(t) > maxW + 1f) cut(t, q, maxW) else t
            cv.drawText(s, x, y, q)
            return q.measureText(s)
        }
        /** "All time" inside a sentence: "the colours of all time". */
        private fun ever(t: String): String = if (st.span != ShareCards.Span.ALL || t == st.label || !t.contains(st.label)) t else t.replace("in " + st.label, "of all time").let { if (it.startsWith(st.label)) it else it.replace(st.label, "all time") }

        private fun cut(t: String, q: TextPaint, maxW: Float): String = t.take(max(1, q.breakText(t, true, maxW - q.measureText("…"), null))).trimEnd(' ', ',', '-', ':') + "…"
        fun mid(t: String, x: Float, y: Float, face: Typeface, size: Float, c: Int, maxW: Float = Float.MAX_VALUE, sp: Float = 0f) = text(t, x, y, face, size, c, maxW, Paint.Align.CENTER, sp)
        fun end(t: String, x: Float, y: Float, face: Typeface, size: Float, c: Int, maxW: Float = Float.MAX_VALUE, sp: Float = 0f) = text(t, x, y, face, size, c, maxW, Paint.Align.RIGHT, sp)

        /** The size at which [t] is [w] wide in [face], at most [most]. */
        fun sizeFor(t: String, face: Typeface, w: Float, most: Float, sp: Float = 0f): Float = tp(face, 100f, 0, sp = sp).measureText(t).let { if (it <= 0) most else min(most, 100f * w / it) }

        /** Words over several lines, from [y] down, shrunk to fit [maxH]; returns their height. */
        fun para(t: String, x: Float, y: Float, w: Float, maxH: Float, face: Typeface, size: Float, c: Int, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, spacing: Float = 1.12f, least: Float = 0.55f): Float {
            if (t.isBlank() || w < 10f || maxH < 10f) return 0f
            @Suppress("NAME_SHADOWING") val t = ever(t)
            // Small enough that no word is broken across two lines.
            val word = tp(face, 100f, 0).let { q -> t.split(' ', '\n').maxOf { q.measureText(it) } } / 100f
            val s = if (word > 0) min(size, w * 0.98f / word).coerceAtLeast(size * 0.4f) else size
            val l = Ink.fit(t, tp(face, s, c), w.toInt(), maxH.toInt(), s, min(s, size * least), spacing, align)
            Ink.text(cv, l, x, y)
            return l.height.toFloat()
        }

        /** A cover, or its title set on [ink] when there's none. */
        fun cover(b: Book, r: RectF, rad: Float = 6f, small: Boolean = r.width() < 190f, ink: Int = p.look.inks[abs(b.document.hashCode()) % 5]) = p.book(b, r, rad, ink, small)

        /** The strongest colour of a book: its cover's, else one that stays the same for that book. */
        fun color(b: Book): Int = p.small(b)?.let { Ink.coverColor(it) } ?: Color.HSVToColor(floatArrayOf((abs(b.document.hashCode()) % 360).toFloat(), 0.55f, 0.75f))

        fun stars(cx: Float, cy: Float, size: Float, n: Double, on: Int, off: Int, gap: Float = size * 0.3f) {
            var x = cx - (size * 5 + gap * 4) / 2 + size / 2
            for (i in 1..5) {
                val path = star(x, cy, size / 2)
                cv.drawPath(path, paint(off))
                val part = (n - (i - 1)).coerceIn(0.0, 1.0).toFloat()
                if (part > 0) { cv.save(); cv.clipRect(x - size / 2, cy - size, x - size / 2 + size * part, cy + size); cv.drawPath(path, paint(on)); cv.restore() }
                x += size + gap
            }
        }

        fun star(x: Float, y: Float, r: Float, points: Int = 5, inner: Float = 0.45f, turn: Double = -90.0): Path = Path().apply {
            for (i in 0 until points * 2) {
                val a = Math.toRadians(turn + i * 180.0 / points); val q = if (i % 2 == 0) r else r * inner
                val px = x + q * Math.cos(a).toFloat(); val py = y + q * Math.sin(a).toFloat()
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }

        fun num(n: Int): String = String.format(Locale.getDefault(), "%,d", n)
        fun one(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)
        /** A picture's grain, so flat colour looks printed. */
        fun grain(c: Int, a: Int = 14, every: Int = 5) {
            val rnd = java.util.Random(7); val q = Paint().apply { color = Ink.alpha(c, a) }
            val n = (W * H / (every * every * 40f)).toInt()
            repeat(n) { val x = rnd.nextFloat() * W; val y = rnd.nextFloat() * H; cv.drawRect(x, y, x + 2f, y + 2f, q) }
        }
        fun mark(c: Int) { p.markInk = c }
        fun title(b: Book) = QuoteCard.shortTitle(b.displayTitle)
        fun author(b: Book) = b.author?.substringBefore(",")?.trim().orEmpty()
        fun date(x: LocalDate) = "${x.dayOfMonth} ${x.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"
        fun day(b: Book): LocalDate? = b.finishDay?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate() }
        fun plural(n: Int, one: String, many: String = one + "s") = if (n == 1) one else many
        val none get() = "No finished books in ${st.label} yet"
        /** Hours, whole: "1,708", or minutes under two hours. */
        val hours: Pair<String, String>? get() = d.minutes.takeIf { it > 0 }?.let { if (it < 120) num(it) to plural(it, "minute") else num(Math.round(it / 60.0).toInt()) to "hours" }
    }

    private val faces = java.util.concurrent.ConcurrentHashMap<Int, Typeface>()
    private const val WHITE = 0xFFFFFFFF.toInt()

    private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()

    // =====================================================================
    // Cover mosaic: covers sorted by colour, wall to wall, with number panels set into the wall
    // =====================================================================

    private fun mosaic(a: Art): String? = with(a) {
        if (books.size < 6) return "Needs 6 finished books in ${st.label}"
        bg(if (dark) c(0x0F0E0C) else c(0xEFE9DC)); mark(if (dark) c(0x8F8A80) else c(0x6E675B))
        p.warm(books)
        val gap = 7f; val left = 22f; val y0 = if (p.tall) 120f else 22f; val y1 = H - if (p.tall) 120f else 74f
        class Block(val c: Int, val r: Int, val w: Int, val h: Int, val draw: (RectF) -> Unit)
        val best = WrapStats.best(st).filter { (it.rating ?: 0.0) >= 4.5 }.take(if (p.sq) 5 else 6)
        val five = d.ratingCounts[4]
        val rated = d.rated
        // The wall: as many columns as it takes for every book to have a tile beside the panels.
        fun panels(cols: Int, rows: Int): List<Block> {
            val big = Math.round(cols * 0.58f); val rest = cols - big
            val h1 = max(2, Math.round(rows * 0.15f)); val h2 = max(2, Math.round(rows * 0.12f)); val h3 = max(2, Math.round(rows * 0.17f))
            // The best sit under the hours, higher up on a short wall.
            val bestH = max(2, Math.round(rows * 0.14f)); val bestAt = min(h1 + h2 + 2, rows - h3 - bestH)
            return listOfNotNull(
                Block(0, 0, big, h1) { r ->
                    cv.drawRoundRect(r, 10f, 10f, paint(if (dark) c(0xF5EEE1) else c(0x1B1815)))
                    val ink = if (dark) c(0x1B1815) else c(0xF5EEE1)
                    val n = d.finished.size.toString(); val s = min(r.height() * 0.86f, sizeFor(n, poster, r.width() * 0.46f, 900f))
                    val nw = text(n, r.left + r.width() * 0.05f, r.centerY() + s * 0.37f, poster, s, ink)
                    val x = r.left + r.width() * 0.09f + nw; val w = r.right - x - 18f; val z = r.height() * 0.24f
                    text(plural(d.finished.size, "book"), x, r.top + r.height() * 0.36f, young, z, ink, w)
                    text(if (st.span == ShareCards.Span.ALL) "so far" else "in " + st.label, x, r.top + r.height() * 0.64f, young, z, ink, w, least = 0.3f)
                    val goal = st.s.settings.yearGoal
                    text(if (goal > 0 && (st.span == ShareCards.Span.THIS_YEAR || st.span == ShareCards.Span.LAST_YEAR)) (if (books.size >= goal) "Goal of $goal reached" else "${goal - books.size} from the goal of $goal") else "${d.readingDays} days of reading", x, r.top + r.height() * 0.86f, f.interBold, r.height() * 0.1f, ink, w)
                },
                Block(cols - rest - 1, h1 + 1, rest + 1, h2) { r ->
                    cv.drawRoundRect(r, 10f, 10f, paint(c(0xE3A52C)))
                    val ink = c(0x1B1408)
                    val two = listOfNotNull(hours?.let { it.first to it.second + " reading" }, d.pages.takeIf { it > 0 }?.let { num(it) to "pages read" })
                    val w = r.width() / max(1, two.size)
                    two.forEachIndexed { i, (n, t) ->
                        val x = r.left + i * w + w * 0.09f
                        text(n, x, r.top + r.height() * 0.62f, poster, min(r.height() * 0.6f, sizeFor(n, poster, w * 0.82f, 900f)), ink)
                        text(t, x, r.top + r.height() * 0.84f, f.interBold, r.height() * 0.14f, ink, w * 0.84f)
                    }
                },
                if (best.size < 3 || bestAt <= h1 + h2) null else Block(0, bestAt, cols, bestH) { r ->
                    cv.drawRoundRect(r, 10f, 10f, paint(c(0x23406B)))
                    val cw = min((r.width() - 40f) / best.size - 14f, (r.height() * 0.76f) / 1.5f); val ch = cw * 1.5f
                    val head = r.width() - best.size * (cw + 14f) - 20f
                    val x0 = if (head > 200f) r.left + head else r.left + (r.width() - best.size * (cw + 14f) + 14f) / 2
                    if (head > 200f) { text("The best", r.left + 26f, r.centerY() - 4f, young, min(r.height() * 0.22f, 60f), WHITE, head - 46f, least = 0.4f); stars(r.left + 26f + min(head - 46f, 190f) / 2, r.centerY() + r.height() * 0.17f, min(28f, (head - 46f) / 7f), 5.0, c(0xFFC94D), 0x33FFFFFF) }
                    best.forEachIndexed { i, b -> cover(b, RectF(x0 + i * (cw + 14f), r.centerY() - ch / 2, x0 + i * (cw + 14f) + cw, r.centerY() + ch / 2), 6f) }
                },
                if (rated < 3) null else (if (rows - h3 * 2 - 1 >= (if (best.size < 3) h1 + h2 + 1 else bestAt + bestH)) intArrayOf(cols - big, rows - h3 * 2 - 1, big) else intArrayOf(big, rows - h3, rest)).let { at -> Block(at[0], at[1], at[2], h3) { r ->
                    cv.drawRoundRect(r, 10f, 10f, paint(c(0x7A1F45)))
                    val m = max(1, d.ratingCounts.max()); val bw = r.width() * 0.86f / 5
                    val base = r.bottom - r.height() * 0.3f
                    d.ratingCounts.forEachIndexed { i, n ->
                        val x = r.left + r.width() * 0.07f + i * bw; val h = max(4f, (r.height() * 0.46f) * n / m)
                        box(x + 5f, base - h, x + bw - 5f, base, if (i == 4) c(0xFFC94D) else c(0xF3A9C4), 5f)
                        mid(n.toString(), x + bw / 2, base - h - 8f, f.interBold, r.height() * 0.09f, WHITE)
                        mid("${i + 1}★", x + bw / 2, base + r.height() * 0.11f, f.interBold, r.height() * 0.085f, WHITE)
                    }
                    text("${String.format(Locale.getDefault(), "%.2f", d.ratingAvg ?: 0.0)} average", r.left + r.width() * 0.07f, r.bottom - r.height() * 0.05f, f.interBold, r.height() * 0.1f, WHITE, r.width() * 0.5f)
                    if (d.dnf > 0) end("${d.dnf} set aside", r.right - r.width() * 0.07f, r.bottom - r.height() * 0.05f, f.interBold, r.height() * 0.1f, WHITE, r.width() * 0.4f)
                } },
                Block(0, rows - h3, big, h3) { r ->
                    cv.drawRoundRect(r, 10f, 10f, paint(c(0x1F6B4F)))
                    val bars = WrapStats.bars(st); val m = max(1, bars.maxOf { it.second }); val bw = r.width() * 0.88f / bars.size
                    val peak = bars.indices.maxByOrNull { bars[it].second } ?: 0
                    bars.forEachIndexed { i, (_, v) -> val x = r.left + r.width() * 0.06f + i * bw; box(x + bw * 0.1f, r.bottom - r.height() * 0.2f - max(3f, r.height() * 0.5f * v / m), x + bw * 0.9f, r.bottom - r.height() * 0.2f, if (i == peak) c(0xFFC94D) else c(0x9FE0C4), min(6f, bw * 0.2f)) }
                    val every = ceil(bars.size / 12f).toInt()
                    bars.forEachIndexed { i, (n, _) -> if (i % every == 0) mid(if ('/' in n) n else n.take(3), r.left + r.width() * 0.06f + (i + 0.5f) * bw, r.bottom - r.height() * 0.07f, f.interBold, r.height() * 0.085f, c(0xDDF5EA)) }
                    text("${num(bars[peak].second)} pages at the peak", r.left + r.width() * 0.07f, r.top + r.height() * 0.17f, f.interBold, r.height() * 0.1f, WHITE, r.width() * 0.86f)
                },
            )
        }
        var cols = 6; var rows: Int; var ps: List<Block>; var free: Int; var cell: Float
        while (true) {
            cell = (W - 2 * left + gap) / cols; rows = ((y1 - y0 + gap) / cell).toInt(); ps = panels(cols, rows)
            free = cols * rows - ps.sumOf { it.w * it.h }
            if (free >= books.size || cols >= 20) break
            cols++
        }
        val taken = Array(rows) { BooleanArray(cols) }
        for (b in ps) for (r in b.r until min(rows, b.r + b.h)) for (q in b.c until min(cols, b.c + b.w)) taken[r][q] = true
        val lead = y0 + ((y1 - y0 + gap) - rows * cell) / 2
        val hsv = FloatArray(3)
        val sorted = books.map { it to color(it) }.sortedBy { (_, q) -> Color.colorToHSV(q, hsv); if (hsv[1] < 0.18f) 400f - hsv[2] * 30f else hsv[0] }
        var i = 0
        // Tiles to spare go to your best books, four each, spread over the wall.
        val spare = (free - books.size) / 3; val large = HashMap<Int, Book>(); val queue = WrapStats.best(st).take(max(0, spare)).toMutableList()
        fun room(r: Int, q: Int) = r + 1 < rows && q + 1 < cols && !taken[r][q] && !taken[r][q + 1] && !taken[r + 1][q] && !taken[r + 1][q + 1]
        while (queue.isNotEmpty()) {
            val at = (0 until rows).flatMap { r -> (0 until cols).filter { room(r, it) }.map { r to it } }; if (at.isEmpty()) break
            // As far from the ones already placed as can be.
            val (r, q) = at.maxByOrNull { (y, x) -> large.keys.minOfOrNull { k -> abs(k / cols - y) + abs(k % cols - x) } ?: (y * 7 + x) % 5 }!!
            large[r * cols + q] = queue.removeAt(0); for (y in 0..1) for (x in 0..1) taken[r + y][q + x] = true
        }
        val placed = large.values.map { it.document }.toSet(); val rest = sorted.filter { it.first.document !in placed }
        for ((k0, b) in large) { val r = k0 / cols; val q = k0 % cols; cover(b, RectF(left + q * cell, lead + r * cell, left + (q + 2) * cell - gap, lead + (r + 2) * cell - gap), 7f, small = false) }
        for (r in 0 until rows) for (q in 0 until cols) {
            if (taken[r][q]) continue
            val t = RectF(left + q * cell, lead + r * cell, left + q * cell + cell - gap, lead + r * cell + cell - gap)
            if (i < rest.size) cover(rest[i].first, t, 5f, small = true) else cv.drawRoundRect(t, 5f, 5f, paint(Ink.alpha(rest[(i * 7) % rest.size].second, if (dark) 90 else 70)))
            i++
        }
        for (b in ps) b.draw(RectF(left + b.c * cell, lead + b.r * cell, left + (b.c + b.w) * cell - gap, lead + (b.r + b.h) * cell - gap))
        null
    }

    // =====================================================================
    // Bento box: soft tiles of different sizes, each a small picture of one number
    // =====================================================================

    private fun bento(a: Art): String? = with(a) {
        if (books.isEmpty() && d.pages == 0) return "Nothing read in ${st.label} yet"
        val page = if (dark) c(0x101014) else c(0xF1EFF7); bg(page); mark(if (dark) c(0x8C8A99) else c(0x77748A))
        val tile = if (dark) c(0x1D1C24) else WHITE; val ink = if (dark) c(0xF6F4FF) else c(0x1A1824); val dim = if (dark) c(0xA5A2B5) else c(0x6D6A7C)
        val lilac = c(0xB9A5FF); val lime = c(0xD6F36B); val coral = c(0xFF8A6B); val sky = c(0x8AD1FF); val on = c(0x17141F)
        val g = 22f; val l = 44f; val r = W - 44f; val half = (r - l - g) / 2
        val y0 = top - if (p.tall) 10f else 24f
        text(st.label, l + 6f, y0 + 58f * k, young, 66f * k, ink, (r - l) * 0.66f)
        end("in books", r - 6f, y0 + 58f * k, instrumentItalic, 60f * k, dim, (r - l) * 0.3f)
        val start = y0 + 92f * k; val hs = if (p.tall) floatArrayOf(1.35f, 1f, 1.05f, 1.15f) else if (p.sq) floatArrayOf(1.2f, 1f, 1f) else floatArrayOf(1.25f, 1f, 1f, 1f)
        val unit = (bot - start - g * (hs.size - 1)) / hs.sum()
        var y = start
        fun t(x: Float, w: Float, h: Float, col: Int) = RectF(x, y, x + w, y + h).also { cv.drawRoundRect(it, 44f, 44f, paint(col)) }
        fun label(q: RectF, s: String, col: Int) = text(s, q.left + 32f, q.bottom - 32f, f.inter, 34f * max(k, 0.82f), col, q.width() - 64f)
        // Row one: the books, with their covers fanned out of the corner.
        run {
            val h = unit * hs[0]; val q = t(l, r - l, h, lilac)
            val n = books.size.toString(); val s = min(h * 0.66f, sizeFor(n, f.interBold, q.width() * 0.42f, 900f, -0.05f))
            text(n, q.left + 30f, q.top + h * 0.16f + s * 0.72f, f.interBold, s, on, sp = -0.05f); label(q, plural(books.size, "book") + " finished", on)
            val show = WrapStats.best(st).take(3).reversed(); val ch = h * 0.82f; val cw = ch / 1.5f
            cv.save(); cv.clipPath(Path().apply { addRoundRect(q, 44f, 44f, Path.Direction.CW) })
            show.forEachIndexed { i, b ->
                val cx = q.right - cw * 0.75f - (show.size - 1 - i) * cw * 0.5f; val turn = (i - show.size + 2) * 9f
                cv.save(); cv.rotate(turn, cx, q.bottom)
                val cr = RectF(cx - cw / 2, q.top + h * 0.16f, cx + cw / 2, q.top + h * 0.16f + ch); soft(cr, 14f, 22f, 110); cover(b, cr, 14f); cv.restore()
            }
            cv.restore(); y += h + g
        }
        // Row two: pages against hours.
        run {
            val h = unit * hs[1]; val wide = half * 1.16f; val q = t(l, wide, h, lime)
            val n = num(d.pages); text(n, q.left + 28f, q.top + h * 0.5f, f.interBold, min(h * 0.4f, sizeFor(n, f.interBold, q.width() - 60f, 900f, -0.05f)), on, sp = -0.05f)
            label(q, if (d.readingDays > 0) "pages · ${num(d.pages / max(1, d.readingDays))} a day read" else "pages", on)
            val q2 = t(l + wide + g, r - l - wide - g, h, tile)
            hours?.let { (v, u) ->
                val cx = q2.centerX(); val cy = q2.top + h * 0.42f; val rr = min(q2.width(), h) * 0.3f
                cv.drawCircle(cx, cy, rr, paint(Ink.alpha(coral, 60), rr * 0.22f))
                cv.drawArc(RectF(cx - rr, cy - rr, cx + rr, cy + rr), -90f, 360f * ((d.minutes / 60f / max(1, d.readingDays)) / 4f).coerceIn(0.06f, 1f), false, paint(coral, rr * 0.22f))
                mid(v, cx, cy + rr * 0.2f, f.interBold, rr * 0.6f, ink, rr * 1.4f); label(q2, "$u reading", dim)
            } ?: run { mid(d.readingDays.toString(), q2.centerX(), q2.top + h * 0.55f, f.interBold, h * 0.42f, ink); label(q2, "reading days", dim) }
            y += h + g
        }
        // Row three: the best run of days as a row of dots, and the genres as stacked pills.
        run {
            val h = unit * hs[2]; val q = t(l, half * 0.9f, h, tile)
            text(d.longestStreak.toString(), q.left + 28f, q.top + h * 0.45f, f.interBold, h * 0.36f, ink, sp = -0.05f)
            val dots = min(7, max(1, d.longestStreak)); for (i in 0 until 7) cv.drawCircle(q.left + 44f + i * (q.width() - 88f) / 6, q.top + h * 0.62f, q.width() * 0.045f, paint(if (i < dots) sky else Ink.alpha(sky, 50)))
            label(q, plural(d.longestStreak, "day") + " in a row", dim)
            val q2 = t(l + half * 0.9f + g, r - l - half * 0.9f - g, h, if (dark) c(0x2A2740) else c(0xE4DEFF))
            val gs = d.genres.take(if (p.sq) 3 else 4); val m = gs.maxOfOrNull { it.second } ?: 1; val rh = min(96f, (h - 60f) / max(1, gs.size))
            if (gs.isEmpty()) label(q2, "No genres known yet", dim)
            gs.forEachIndexed { i, (n, v) ->
                val by = q2.centerY() - gs.size * rh / 2 + 6f + i * rh; val bw = max(rh, (q2.width() - 56f) * v / m)
                box(q2.left + 28f, by, q2.left + 28f + bw, by + rh - 12f, listOf(lilac, coral, lime, sky)[i % 4], (rh - 12f) / 2)
                val fs = min(34f, rh * 0.38f); val inside = tp(f.interBold, fs, 0).measureText(n) < bw - 44f
                // On its bar where it fits, else just after it.
                if (inside || bw > (q2.width() - 56f) * 0.6f) text(n, q2.left + 52f, by + (rh - 12f) / 2 + fs * 0.35f, f.interBold, fs, on, bw - 40f) else text(n, q2.left + 40f + bw, by + (rh - 12f) / 2 + fs * 0.35f, f.interBold, fs, ink, q2.right - q2.left - bw - 56f)
            }
            y += h + g
        }
        // Row four: what you gave the stars to, and the days of the week.
        if (hs.size > 3) {
            val h = unit * hs[3]; val fav = WrapStats.best(st).firstOrNull(); val q = t(l, half, h, coral)
            if (fav != null) {
                val ch = h - 56f; val cw = ch / 1.5f; cover(fav, RectF(q.left + 28f, q.top + 28f, q.left + 28f + cw, q.bottom - 28f), 14f)
                val x = q.left + 50f + cw; val w = q.right - x - 22f
                para(title(fav), x, q.top + 34f, w, h * 0.5f, f.interBold, 38f, on)
                stars(x + w / 2, q.bottom - 52f, min(30f, w / 7f), fav.rating ?: 0.0, on, Ink.alpha(on, 60))
            } else { text(d.highlights.toString(), q.left + 28f, q.top + h * 0.5f, f.interBold, h * 0.36f, on); label(q, "highlights", on) }
            val next = WrapStats.best(st).drop(1).take(5); if (next.isNotEmpty()) { val q2 = t(l + half + g, half, h, tile); CoverCards.row(this, next, q2.left + 26f, q2.top + 26f, h - 52f, q2.width() - 52f, 12f) }
        }
        null
    }

    // =====================================================================
    // Front page: a broadsheet with a headline, columns and a halftone picture
    // =====================================================================

    private fun newspaper(a: Art): String? = with(a) {
        if (books.isEmpty()) return none
        val paper = if (dark) c(0x23201C) else c(0xF3ECDD); val ink = if (dark) c(0xEFE6D4) else c(0x1C1814); val dim = Ink.alpha(ink, 170)
        bg(paper); grain(ink, 16); mark(dim)
        val l = 60f; val r = W - 60f; var y = top - if (p.tall) 20f else 14f
        text("Vol. ${st.range.second.year % 100}", l, y + 20f, oldstyle, 28f, dim); mid("READ ALL ABOUT IT", W / 2, y + 20f, oldstyle, 24f, dim, sp = 0.12f); end("One page", r, y + 20f, oldstyle, 28f, dim)
        y += 36f
        hline(y, l, r, ink, 3f); val mast = "The Daily Reader"; val ms = sizeFor(mast, oldstyle, r - l, 150f * max(k, 0.8f)); y += ms * 0.95f
        mid(mast, W / 2, y, Typeface.create(oldstyle, Typeface.BOLD), ms * 0.94f, ink, r - l); y += 28f
        hline(y, l, r, ink, 6f); y += 34f; mid(st.label + "  ·  " + (d.moods.firstOrNull()?.let { "Weather: ${it.first.lowercase()}" } ?: "Weather: fine for reading") + "  ·  Late edition", W / 2, y, oldItalic, 29f, ink, r - l); y += 18f; hline(y, l, r, ink, 2f); y += 26f
        val lead = WrapStats.best(st).first()
        val head = when { d.prev != null && d.prev!!.books in 1 until books.size && d.prev!!.books * 2 <= books.size -> "Reader Doubles Up: ${books.size} Books Finished"; books.size == 1 -> "Reader Finishes “${title(lead)}”"; d.longestStreak >= 14 -> "${d.longestStreak} Days Straight: Reader Won’t Stop at ${books.size} Books"; else -> "Local Reader Finishes ${books.size} Books, Asks for More" }
        y += para(head, l, y, r - l, H * 0.17f, Typeface.create(oldstyle, Typeface.BOLD), 104f * k, ink, Layout.Alignment.ALIGN_CENTER, 1.0f) + 14f
        val deck = listOfNotNull(d.pages.takeIf { it > 0 }?.let { "${num(it)} pages turned" }, hours?.let { "${it.first} ${it.second} lost to it" }, "neighbours unconcerned").joinToString("; ")
        y += para(deck.replaceFirstChar { it.uppercase() }, l, y, r - l, 80f, oldItalic, 38f * max(k, 0.8f), dim, Layout.Alignment.ALIGN_CENTER) + 18f; hline(y, l, r, ink, 2f); y += 24f
        // The picture: the favourite's cover, in dots.
        val g = 30f; val colW = (r - l - 2 * g) / 3; val picW = colW * 2 + g; val area = bot - y
        val ph = min(area * (if (p.tall) 0.52f else if (p.sq) 0.8f else 0.6f), picW * 1.05f); val pr = RectF(l, y, l + picW, y + ph)
        cv.drawRect(pr, paint(Ink.alpha(ink, 40)))
        val cov = p.cover(lead)
        if (cov != null) {
            val soft = Ink.softBlur(cov, 120, 3); cv.save(); cv.clipRect(pr); Ink.drawCover(cv, soft, pr, 0f, 90); cv.restore()
            val inner = RectF(pr.centerX() - ph * 0.44f / 1.5f, pr.top + ph * 0.06f, pr.centerX() + ph * 0.44f / 1.5f, pr.bottom - ph * 0.06f); Ink.drawCover(cv, cov, inner)
            frame(inner.left, inner.top, inner.right, inner.bottom, ink, 3f)
        } else cover(lead, RectF(pr.centerX() - ph * 0.3f, pr.top + 20f, pr.centerX() + ph * 0.3f, pr.bottom - 20f))
        val cap = "“${title(lead)}”" + author(lead).let { if (it.isBlank()) "" else " by $it" } + (lead.rating?.let { ", ${if (it % 1.0 == 0.0) it.toInt().toString() else it.toString()} stars" } ?: "") + ". Reader “fine, thank you”."
        val ch = para(cap, l, pr.bottom + 12f, picW, 76f, oldItalic, 28f, dim)
        // Right: the numbers, boxed.
        val x3 = l + 2 * (colW + g); hline(y + 2f, x3, r, ink, 5f); mid("BY THE NUMBERS", x3 + colW / 2, y + 42f, Typeface.create(oldstyle, Typeface.BOLD), 30f, ink, colW, 0.06f); hline(y + 58f, x3, r, ink, 2f)
        val facts = listOfNotNull(books.size.toString() to plural(books.size, "book"), d.pages.takeIf { it > 0 }?.let { num(it) to "pages" }, d.readingDays.takeIf { it > 0 }?.let { it.toString() to "reading days" }, d.ratingAvg?.let { one(it) to "stars, on average" }, d.newAuthors.size.takeIf { it > 0 }?.let { it.toString() to "new " + plural(it, "author") }, d.highlights.takeIf { it > 0 }?.let { num(it) to "lines marked" })
        val room = pr.bottom - y - 70f; val fh = max(if (p.sq) 78f else 96f, room / facts.size); val fit = facts.take((room / fh + 0.05f).toInt().coerceAtLeast(1))
        fit.forEachIndexed { i, (n, t) -> val fy = y + 70f + i * fh; mid(n, x3 + colW / 2, fy + fh * 0.5f, Typeface.create(oldstyle, Typeface.BOLD), min(72f, fh * 0.52f), ink, colW); mid(t, x3 + colW / 2, fy + fh * 0.82f, oldItalic, min(28f, fh * 0.3f), dim, colW); if (i < fit.lastIndex) hline(fy + fh * 0.94f, x3 + colW * 0.3f, r - colW * 0.3f, Ink.alpha(ink, 90), 2f) }
        // Below: three short stories in columns, all of them true.
        y = pr.bottom + max(ch, 40f) + 30f
        if (bot - y > 130f) {
            hline(y, l, r, ink, 2f); y += 20f
            val stories = listOfNotNull(
                d.quickest?.takeIf { it.second < 60 }?.let { (b, n) -> Triple("SPEED", b, "${title(b)} was over in ${if (n == 1) "a single day" else "$n days"}, the quickest of the lot." + (d.slowest?.takeIf { it.second > n }?.let { s -> " ${title(s.first)} took ${s.second}." } ?: "")) },
                d.genres.firstOrNull()?.let { (g1, n) -> Triple("TASTE", WrapStats.best(st).firstOrNull { StatsMore.genreOf(st.s, it).equals(g1, true) }, "$g1 led the shelves with $n ${plural(n, "book")}" + (d.genres.getOrNull(1)?.let { ", ahead of ${it.first.lowercase()} on ${it.second}." } ?: ".")) },
                d.longest?.let { Triple("SIZE", it, "The heaviest was ${title(it)}, at ${num(it.pageCount!!)} pages" + (d.shortest?.let { s -> "; the lightest, ${title(s)}, at ${num(s.pageCount!!)}." } ?: ".")) },
                d.topAuthor?.let { Triple("PEOPLE", books.lastOrNull { b -> b.author?.contains(it.first, true) == true }, "${it.first} was read ${it.second} times, more than anyone else.") },
                d.favouriteDay?.let { Triple("HABITS", null as Book?, "${it.getDisplayName(TextStyle.FULL, Locale.getDefault())} remains the day for it.") },
                Triple("BOOKS", books.last(), books.takeLast(4).joinToString(", ") { title(it) } + " were among those finished."),
            ).take(3)
            stories.forEachIndexed { i, (h, b, t) ->
                val x = l + i * (colW + g); text(h, x, y + 30f, Typeface.create(oldstyle, Typeface.BOLD), 34f, ink, sp = 0.05f)
                // Its book beside the headline's words, where there's height for both.
                val pic = if (b != null && bot - y > 330f) min((bot - y) * 0.52f, colW * 0.9f * 1.5f) else 0f; if (pic > 0) cover(b!!, RectF(x, y + 48f, x + pic / 1.5f, y + 48f + pic), 2f, small = false)
                val ty = y + 46f + (if (pic > 0) pic + 14f else 0f); para(t, x, ty, colW, bot - ty - 8f, oldstyle, if (p.tall) 43f else 31f, ink, spacing = 1.1f)
                if (i > 0) cv.drawRect(x - g / 2 - 1f, y, x - g / 2 + 1f, bot, paint(Ink.alpha(ink, 90)))
            }
        }
        null
    }

    // =====================================================================
    // Magazine cover: the favourite's cover across the page, the reading as cover lines
    // =====================================================================

    private fun magazine(a: Art): String? = with(a) {
        val star = WrapStats.best(st).firstOrNull() ?: return none
        val col = color(star); val cov = p.cover(star)
        if (dark) wash(Ink.shade(col, 0.55f), Ink.shade(col, 0.16f)) else wash(Ink.lighten(col, 0.8f), Ink.lighten(col, 0.6f))
        if (cov != null) Ink.drawCover(cv, Ink.softBlur(cov, 150, 9), RectF(0f, 0f, W, H), 0f, if (dark) 120 else 38)
        val ink = if (dark) c(0xFFF8EC) else c(0x15110E); val pop = if (dark) c(0xFFD84D) else c(0xD6213A); mark(Ink.alpha(ink, 200))
        val l = 56f; val r = W - 56f; val name = "READER"; val s = sizeFor(name, poster, r - l, 420f)
        val my = top + s * 0.86f + 14f
        mid(name, W / 2, my, poster, s, ink)
        // The hero stands in front of the masthead.
        val ch = (bot - top) * (if (p.tall) 0.52f else 0.6f); val cw = ch / 1.5f
        val cy = my - s * 0.16f; val cx = if (p.tall) W / 2 else W * 0.5f
        val cr = RectF(cx - cw / 2, cy, cx + cw / 2, cy + ch); soft(cr, 12f, 50f, 150, 26f); cover(star, cr, 12f, small = false)
        text(st.label.uppercase(), l, top - 6f, f.interBold, 28f, ink, sp = 0.1f); end(when (st.span) { ShareCards.Span.WEEK -> "THE WEEKLY"; ShareCards.Span.MONTHS3 -> "THE QUARTERLY"; ShareCards.Span.ALL -> "THE COLLECTED"; else -> if (st.year) "THE ANNUAL" else "THE MONTHLY" }, r, top - 6f, f.interBold, 28f, ink, sp = 0.1f)
        val side = (W - cw) / 2 - 74f
        val lines = listOfNotNull(
            books.size.toString() to plural(books.size, "book") + " finished",
            d.pages.takeIf { it > 0 }?.let { num(it) to "pages, cover to cover" },
            hours?.let { it.first to it.second + " well spent" },
            d.longestStreak.takeIf { it > 1 }?.let { it.toString() to "days in a row" },
            d.newAuthors.size.takeIf { it > 0 }?.let { it.toString() to "authors met" },
        )
        if (side > 120f) lines.take(4).forEachIndexed { i, (n, t) ->
            val y = cr.top + ch * (if (i < 2) 0.36f else 0.62f) + (i % 2) * 0f; val leftSide = i % 2 == 0; val x = if (leftSide) l else r
            val z = min(100f * k, sizeFor(n, poster, side, 200f))
            text(n, x, y + if (i < 2) 0f else ch * 0.02f, poster, z, pop, side, if (leftSide) Paint.Align.LEFT else Paint.Align.RIGHT)
            para(t, if (leftSide) l else r - side, y + 14f + if (i < 2) 0f else ch * 0.02f, side, 110f, f.interBold, 30f * max(k, 0.8f), ink, if (leftSide) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE)
        }
        var y = cr.bottom + if (p.tall) 56f else 34f
        val room = bot - y
        y += para(title(star), l, y, r - l, room * 0.42f, instrument, 128f * k, ink, Layout.Alignment.ALIGN_CENTER, 0.98f) + 8f
        if (bot - y > 40f) { val sub = listOfNotNull(author(star).ifBlank { null }?.let { "$it, the book of ${st.noun}" }).joinToString(""); y += para(sub, l, y, r - l, 60f, instrumentItalic, 46f * k, pop, Layout.Alignment.ALIGN_CENTER) + 18f }
        val more = WrapStats.best(st).drop(1).take(7); if (p.tall && bot - y > 130f && more.isNotEmpty()) { val h = min(bot - y, 220f); val w = more.size * (h / 1.5f + 14f) - 14f; CoverCards.row(this, more, max(l, W / 2 - w / 2), y, h, r - l, 14f) }
        null
    }

    // =====================================================================
    // Contact sheet: covers as frames on strips of film, the favourites ringed in wax pencil
    // =====================================================================

    private fun film(a: Art): String? = with(a) {
        // As many as can still be seen; the newest when there are more.
        val books = books.takeLast(if (p.tall) 120 else if (p.sq) 56 else 90)
        if (books.size < 2) return "Needs 2 finished books in ${st.label}"
        val table = if (dark) c(0x3B4043) else c(0xF2F3EE); bg(table); val ink = if (dark) c(0xE9E9E2) else c(0x22241F); mark(Ink.alpha(ink, 160)); p.warm(books)
        val stock = c(0x1C1712); val edge = c(0xF2A33A); val l = 40f
        val y0 = top - if (p.tall) 20f else 10f
        text("ROLL ${st.range.second.year % 100}", l, y0 + 40f, f.mono, 34f, ink); mid(st.label.uppercase(), W / 2, y0 + 40f, f.mono, 34f, ink, W * 0.5f); end("${a.books.size} EXP.", W - l, y0 + 40f, f.mono, 34f, ink)
        val area = RectF(l, y0 + 66f, W - l, bot - 74f)
        // The number of strips that shows the covers biggest.
        var bestRows = 1; var bw = 0f
        for (rows in 1..9) { val h = area.height() / rows - 16f; val fw = (h - 76f) / 1.42f; if (fw < 40f) continue; val per = ((area.width() - 20f) / (fw + 14f)).toInt(); if (per * rows >= books.size && fw > bw) { bw = fw; bestRows = rows } }
        if (bw == 0f) { bestRows = 7; bw = (area.height() / 7 - 92f) / 1.42f }
        val per = max(1, ((area.width() - 20f) / (bw + 14f)).toInt()); bestRows = min(bestRows, ceil(books.size / per.toFloat()).toInt()); val rh = area.height() / bestRows - 16f; val fav = WrapStats.best(st).take(3).filter { (it.rating ?: 0.0) >= 4 }.map { it.document }.toSet()
        val rings = ArrayList<RectF>()
        for (row in 0 until bestRows) {
            val y = area.top + row * (rh + 16f); val from = row * per; if (from >= books.size && row > 0) break
            box(area.left, y, area.right, y + rh, stock, 4f)
            var x = area.left + 12f; while (x < area.right - 18f) { box(x, y + 8f, x + 16f, y + 22f, table, 3f); box(x, y + rh - 22f, x + 16f, y + rh - 8f, table, 3f); x += 32f }
            val fw = (area.width() - 14f) / per
            for (i in 0 until per) {
                val b = books.getOrNull(from + i); val r = RectF(area.left + 7f + i * fw + 7f, y + 38f, area.left + 7f + (i + 1) * fw - 7f, y + rh - 38f)
                if (b == null) { cv.drawRect(r, paint(c(0x2B241C))); continue }
                val cw = min(r.width(), r.height() / 1.5f); val cr = RectF(r.centerX() - cw / 2, r.centerY() - cw * 0.75f, r.centerX() + cw / 2, r.centerY() + cw * 0.75f)
                p.small(b)?.let { Ink.drawCover(cv, it, r, 2f, 60) } ?: cv.drawRect(r, paint(c(0x2B241C)))
                cover(b, cr, 2f, small = cw < 220f)
                text("${from + i + 1}${if (i % 2 == 1) "A" else ""}", r.left, y + rh - 24f, f.mono, 15f, edge); if (b.document in fav) rings += RectF(r).apply { inset(-10f, -12f) }
            }
            text("READYNC SAFETY FILM", area.left + area.width() * 0.4f, y + 34f, f.mono, 13f, edge)
        }
        for ((i, r) in rings.withIndex()) { val q = paint(c(0xE4322B), 9f); cv.save(); cv.rotate(if (i % 2 == 0) -4f else 3f, r.centerX(), r.centerY()); cv.drawArc(r, -70f, 340f, false, q); cv.drawArc(RectF(r).apply { inset(7f, 6f) }, -100f, 200f, false, q.apply { alpha = 150 }); cv.restore() }
        text(listOfNotNull(d.pages.takeIf { it > 0 }?.let { "${num(it)} pages" }, hours?.let { "${it.first} ${it.second}" }, if (a.books.size > books.size) "the last ${books.size}" else null, if (rings.isEmpty()) null else "the keepers, ringed").joinToString("  ·  "), l, bot - 16f, f.caveat, 54f * max(k, 0.85f), if (dark) c(0xFF7A6B) else c(0xC92A22), W - 2 * l)
        null
    }

}

/** The extra numbers these cards need, worked out apart from the drawing so they can be checked. */
internal object WrapStats {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private fun day(sec: Long?): LocalDate? = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() }

    /** Your books of the stretch, best first: by your stars, then how much you marked in them, then the newest. */
    fun best(st: ShareCards.Stretch): List<Book> {
        val marks = st.clips.groupingBy { it.clip.document }.eachCount()
        return st.finished.sortedWith(compareByDescending<Book> { it.rating ?: 0.0 }.thenByDescending { marks[it.document] ?: 0 }.thenByDescending { it.finishDay })
    }

    /** A step of the stretch: its days, and its short name ("Jan", "14", "2024"). */
    data class Step(val from: LocalDate, val to: LocalDate, val name: String)

    /** The stretch cut into steps that make a chart: days up to five weeks, then weeks, months, and years. */
    fun steps(r: Pair<LocalDate, LocalDate>): List<Step> {
        val n = java.time.temporal.ChronoUnit.DAYS.between(r.first, r.second).toInt() + 1
        val out = ArrayList<Step>(); var d = r.first
        while (!d.isAfter(r.second)) {
            val e = when { n <= 35 -> d; n <= 120 -> d.plusDays(6); n <= 800 -> d.withDayOfMonth(d.lengthOfMonth()); else -> d.withDayOfYear(d.lengthOfYear()) }.let { if (it.isAfter(r.second)) r.second else it }
            val name = when { n <= 7 -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()); n <= 35 -> d.dayOfMonth.toString(); n <= 120 -> "${d.dayOfMonth}/${d.monthValue}"; n <= 800 -> d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()); else -> d.year.toString() }
            out += Step(d, e, name); d = e.plusDays(1)
        }
        return out
    }

    /** Pages in each step, with a history book's pages in the step it was finished. */
    fun bars(st: ShareCards.Stretch): List<Pair<String, Int>> {
        val per = st.d.days.toMap()
        val extra = st.finished.filter { st.s.readingDays[it.document].isNullOrEmpty() }.mapNotNull { b -> day(b.finishDay)?.let { it to (b.pageCount ?: 0) } }
        return steps(st.range).map { s ->
            var n = 0; var d = s.from
            while (!d.isAfter(s.to)) { n += per[d] ?: 0; d = d.plusDays(1) }
            s.name to n + extra.filter { !it.first.isBefore(s.from) && !it.first.isAfter(s.to) }.sumOf { it.second }
        }
    }

    /** Which step each finished book falls in. */
    fun byStep(st: ShareCards.Stretch): Map<Int, List<Book>> {
        val s = steps(st.range)
        return st.finished.groupBy { b -> day(b.finishDay)?.let { d -> s.indexOfFirst { !d.isBefore(it.from) && !d.isAfter(it.to) } } ?: -1 }.filterKeys { it >= 0 }
    }

    /** Pages by day of the week, Monday first. */
    fun weekdays(st: ShareCards.Stretch): IntArray = IntArray(7).also { w -> st.d.days.forEach { (d, p) -> w[d.dayOfWeek.value - 1] += p } }

    /** The stretch's main genres and their books, the biggest first; the rest under "Other" when [other]. */
    fun genres(st: ShareCards.Stretch, most: Int, other: Boolean = false): List<Pair<String, List<Book>>> {
        val by = st.finished.groupBy { StatsMore.genreOf(st.s, it) ?: "" }
        val named = by.filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value.size }.map { it.key to it.value }
        val rest = named.drop(most).flatMap { it.second } + by[""].orEmpty()
        return named.take(most) + if (other && rest.isNotEmpty()) listOf("Other" to rest.sortedBy { it.finishDay }) else emptyList()
    }

    /** Reader type: four choices, each a letter with how far it leans (0 the first, 1 the second). */
    data class Side(val a: String, val b: String, val lean: Double) { val word get() = if (lean < 0.5) a else b }
    data class Persona(val sides: List<Side>) { val code get() = sides.joinToString("") { it.word.first().uppercase() } }

    /**
     * How you read, from the books of the stretch: Short or Long (average pages), Explorer or
     * Loyal (authors you came back to), Quick or Deep (days a book takes), Generous or Critical (stars).
     */
    fun persona(st: ShareCards.Stretch): Persona? {
        val d = st.d
        if (st.finished.size < 3) return null
        val pages = d.avgPages ?: 300
        val days = d.timed.map { it.second }.sorted().let { if (it.isEmpty()) 12 else it[it.size / 2] }
        val back = if (d.authors == 0) 0.5 else 1 - d.newAuthors.size / d.authors.toDouble()
        val stars = d.ratingAvg ?: 3.75
        fun s(x: Double) = x.coerceIn(0.04, 0.96)
        return Persona(listOf(
            Side("Slim", "Hefty", s((pages - 150) / 400.0)), Side("Explorer", "Loyal", s(back)),
            Side("Quick", "Unhurried", s(kotlin.math.ln(days.coerceAtLeast(1).toDouble()) / kotlin.math.ln(120.0))), Side("Generous", "Picky", s((4.6 - stars) / 1.9)),
        ))
    }

    /** The books by when they were first published, for those whose year is known. */
    fun published(st: ShareCards.Stretch): List<Pair<Int, Book>> = st.finished.mapNotNull { b -> st.s.facts[b.document]?.year?.takeIf { it in 1..(LocalDate.now().year + 1) }?.let { it to b } }.sortedBy { it.first }

    /** A colour's everyday name, as a paint shop would have it: "Deep teal", "Pale rose", "Charcoal". */
    fun colorName(c: Int): String {
        val h = FloatArray(3).also { Color.colorToHSV(c, it) }
        return colorName(h[0], h[1], h[2])
    }

    fun colorName(hue: Float, sat: Float, v: Float): String {
        if (v < 0.16f) return "Midnight ink"
        if (sat < 0.1f) return when { v > 0.92f -> "Paper white"; v > 0.7f -> "Dove grey"; v > 0.4f -> "Pencil grey"; else -> "Charcoal" }
        val base = when (hue) { in 0f..12f -> if (sat > 0.7f && v > 0.7f) "tomato" else "brick"; in 12f..32f -> if (v < 0.7f) "walnut" else if (sat > 0.75f) "tangerine" else "apricot"; in 32f..48f -> if (v < 0.6f) "bronze" else "honey"; in 48f..68f -> if (v < 0.6f) "olive" else "lemon"; in 68f..82f -> "pear"; in 82f..100f -> "moss"; in 100f..135f -> "fern"; in 135f..150f -> "jade"; in 150f..185f -> "teal"; in 185f..210f -> "lagoon"; in 210f..240f -> "cobalt"; in 240f..270f -> "indigo"; in 270f..300f -> "plum"; in 300f..335f -> "orchid"; in 335f..352f -> "rose"; else -> "brick" }
        val tone = when { v < 0.38f -> "Deep"; sat < 0.3f -> "Dusty"; sat < 0.5f && v > 0.8f -> "Pale"; sat > 0.75f && v > 0.8f -> "Bright"; else -> "" }
        return "$tone $base".trim().replaceFirstChar { it.uppercase() }
    }

    /** A two-letter symbol for a title, no two alike: "Dune" is Du, "Dubliners" then Db. */
    fun symbol(title: String, used: MutableSet<String>): String {
        val w = title.replace(Regex("^(the|a|an) ", RegexOption.IGNORE_CASE), "").filter { it.isLetterOrDigit() }.ifEmpty { "?" }
        val first = w[0].uppercase()
        for (i in 1 until w.length) { val s = first + w[i].lowercase(); if (used.add(s)) return s }
        if (used.add(first)) return first
        for (x in 'a'..'z') if (used.add(first + x)) return first + x
        return first
    }
}
