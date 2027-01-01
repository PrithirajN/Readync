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
 * The cards made of your books' own covers (31 Dec, his ask: "more book covers, not custom
 * artworks"). The covers are the picture: stacked by month, shelved by genre, set in a wheel, or
 * filling the page behind. Shapes here are only paper, lines and type.
 */
internal object CoverCards {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()

    // ---- the kit ----

    /** [b]'s cover, soft, over the whole card, with a veil so words read on it. */
    fun backdrop(a: WrapCards.Art, b: Book, veil: Int = if (a.dark) 150 else 176) = with(a) {
        val col = color(b); bg(if (dark) Ink.shade(col, 0.25f) else Ink.lighten(col, 0.75f))
        p.cover(b)?.let { Ink.drawCover(cv, Ink.softBlur(it, 120, 9), RectF(-60f, -60f, W + 60f, H + 60f)) }
        cv.drawColor(Ink.alpha(if (dark) c(0x0B0A0D) else c(0xFBF8F1), veil))
    }

    /** Covers edge to edge over [r], row after row, starting again when they run out. */
    fun wall(a: WrapCards.Art, books: List<Book>, r: RectF, cols: Int, gap: Float = 8f) = with(a) {
        if (books.isEmpty()) return@with
        p.warm(books); val cw = (r.width() - (cols - 1) * gap) / cols; val ch = cw * 1.5f; val rows = ceil(r.height() / (ch + gap)).toInt()
        cv.save(); cv.clipRect(r)
        for (y in 0 until rows) for (x in 0 until cols) { val q = RectF(r.left + x * (cw + gap), r.top + y * (ch + gap), r.left + x * (cw + gap) + cw, r.top + y * (ch + gap) + ch); cover(books[(y * cols + x) % books.size], q, 4f, small = cw < 200f) }
        cv.restore()
    }

    /** A plain strip along the foot, so the mark reads over covers. */
    private fun WrapCards.Art.foot(c: Int) = cv.drawRect(0f, H - (if (p.tall) 118f else 76f), W, H, paint(c))

    /** Whole covers in the grid that shows them biggest inside [r]; returns the grid's bottom. */
    fun grid(a: WrapCards.Art, books: List<Book>, r: RectF, gap: Float = 12f, most: Float = 4000f, center: Boolean = true): Float = with(a) {
        if (books.isEmpty()) return r.top
        p.warm(books); var cols = 1; var cw = 0f
        for (n in 1..14) { val rows = ceil(books.size / n.toFloat()).toInt(); val w = min(min((r.width() - (n - 1) * gap) / n, (r.height() - (rows - 1) * gap) / rows / 1.5f), most); if (w > cw) { cw = w; cols = n } }
        val ch = cw * 1.5f; val rows = ceil(books.size / cols.toFloat()).toInt(); val x0 = if (center) r.centerX() - (min(cols, books.size) * (cw + gap) - gap) / 2 else r.left
        books.forEachIndexed { i, b -> val x = x0 + (i % cols) * (cw + gap); val y = r.top + (i / cols) * (ch + gap); val q = RectF(x, y, x + cw, y + ch); soft(q, 6f, 12f, 90, 5f); cover(b, q, 6f, small = cw < 200f) }
        r.top + rows * (ch + gap) - gap
    }

    /** Covers in one row [h] tall from [x], overlapping when they don't fit [w]; returns the row's right edge. */
    fun row(a: WrapCards.Art, books: List<Book>, x: Float, y: Float, h: Float, w: Float, gap: Float = 12f): Float = with(a) {
        if (books.isEmpty()) return x
        val cw = h / 1.5f; val step = if (books.size <= 1) 0f else min(cw + gap, (w - cw) / (books.size - 1))
        books.forEachIndexed { i, b -> val q = RectF(x + i * step, y, x + i * step + cw, y + h); if (step < cw) soft(q, 5f, 10f, 110, 2f); cover(b, q, 6f, small = cw < 200f) }
        x + (books.size - 1) * step + cw
    }

    private fun long(d: LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}"

    // =====================================================================
    // Stories
    // =====================================================================

    /** The one I almost quit: its cover in colour as far as you'd got, and the books that got in the way. */
    fun almost(a: WrapCards.Art): String? = with(a) {
        val q = StoryStats.almostQuit(st) ?: return "No book finished in ${st.label} was left for ten days or more"
        backdrop(this, q.book); val ink = if (dark) c(0xFFF8EE) else c(0x17130F); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 180)); val l = 60f; val r = W - 60f
        text("I almost quit", l, top + 84f * k, young, 108f * k, ink, r - l); val y0 = top + 120f * k; val foot = 270f * k; val y1 = bot - foot
        val ch = min(y1 - y0, W * (if (p.sq) 0.45f else 0.56f) * 1.5f); val cw = ch / 1.5f; val cr = RectF(l, y0, l + cw, y0 + ch); val cut = cr.top + ch * q.place.toFloat()
        soft(cr, 10f, 34f, 150, 16f); cover(q.book, cr, 10f, small = false)
        val g = Bitmap.createBitmap(max(1, cw.toInt()), max(1, ch.toInt()), Bitmap.Config.ARGB_8888); Canvas(g).also { x -> val old = p.cover(q.book); if (old != null) Ink.drawCover(x, old, RectF(0f, 0f, g.width.toFloat(), g.height.toFloat()), 10f) else x.drawColor(c(0x777777)) }
        cv.save(); cv.clipRect(cr.left, cut, cr.right, cr.bottom); cv.drawBitmap(g, cr.left, cr.top, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }); cv.drawRoundRect(cr, 10f, 10f, paint(if (dark) 0x8C0B0A0D.toInt() else 0x8CFBF8F1.toInt())); cv.restore()
        val tag = "stopped at ${Math.round(q.place * 100).toInt()}%"; hline(cut, cr.left, cr.right, hot, 6f); val tw = tp(f.interBold, 34f * k, 0).measureText(tag) + 32f; box(cr.left, cut, cr.left + tw, cut + 54f * k, hot); text(tag, cr.left + 16f, cut + 39f * k, f.interBold, 34f * k, if (dark) c(0x201400) else WHITE)
        val x0 = cr.right + 40f; val w = r - x0; val n = q.gap.toString(); val ns = sizeFor(n, poster, w, 300f * k); text(n, x0, y0 + ns * 0.86f, poster, ns, ink); var y = y0 + ns * 0.86f + 50f * k; text("days without it", x0, y, f.interBold, 38f * k, ink, w); y += 34f * k
        if (q.meanwhile.isNotEmpty()) { text("I read ${if (q.meanwhile.size == 1) "this" else "these"} instead", x0, y + 18f * k, instrumentItalic, 42f * k, ink, w); y += 44f * k; grid(this, q.meanwhile.take(if (p.sq) 6 else 8), RectF(x0, y, r, y1), 14f * k, center = false) }
        val fy = y1 + 26f * k; val eh = para("On a ${q.back.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} I picked it up again and finished it " + (if (q.after <= 1) "that same day." else "in ${q.after} days."), l, fy, r - l, 130f * k, f.interBold, 50f * k, ink, spacing = 1.08f)
        q.book.rating?.takeIf { it > 0 }?.let { val z = 40f * k; val sy = min(bot - 14f * k, fy + eh + 46f * k); val sw = z * 5 + z * 0.3f * 4; stars(l + sw / 2, sy, z, it, hot, Ink.alpha(ink, 60)); text(when { it >= 4.5 -> "I nearly missed a favourite."; it >= 3.5 -> "Glad I came back."; it >= 2.5 -> "It was fine. I needed to know."; else -> "I should have left it there." }, l + sw + 26f, sy + 14f * k, instrumentItalic, 48f * k, ink, r - l - sw - 26f) }
        null
    }

    /** The night it got me: the book, as big as it felt, and the time it let go. */
    fun night(a: WrapCards.Art): String? = with(a) {
        val n = StoryStats.night(st) ?: return "No long sitting seen in ${st.label} yet"
        backdrop(this, n.book, if (dark) 130 else 165); val ink = if (dark) WHITE else c(0x17130F); mark(Ink.alpha(ink, 180)); val cx = W / 2
        mid(if (n.end != null) "One more chapter, I said" else "The day it got me", cx, top + 66f * k, instrumentItalic, 78f * k, ink, W - 120f)
        val room = bot - top; val ch = room * (if (p.sq) 0.44f else if (n.line == null) 0.56f else 0.5f); val cw = ch / 1.5f; val cr = RectF(cx - cw / 2, top + 100f * k, cx + cw / 2, top + 100f * k + ch); soft(cr, 12f, 54f, 190, 26f); cover(n.book, cr, 12f, small = false)
        val big = if (n.end != null) StoryStats.clock(n.end) else long(n.day); val bs = sizeFor(big, poster, W - 150f, 230f * k); var y = cr.bottom + 34f * k + bs * 0.9f; mid(big, cx, y, poster, bs, ink); y += 26f * k
        val times = if (n.usual > 0) n.pages / n.usual.toDouble() else 0.0
        val say = (if (n.start != null) "I sat down at ${StoryStats.clock(n.start)} on ${long(n.day)} and read ${num(n.pages)} pages without getting up." else "${num(n.pages)} pages of it in one day.") + (if (times >= 1.8) " That’s ${if (times >= 3) Math.round(times).toString() else one(times)} of my usual days in one." else "")
        y += para(say, 90f, y, W - 180f, 150f * k, f.interBold, 40f * k, ink, Layout.Alignment.ALIGN_CENTER, 1.16f) + 26f * k
        n.line?.let { if (bot - y > 90f * k) para("“${it.trim().trim('“', '”')}”", 110f, y, W - 220f, bot - y, instrumentItalic, 46f * k, ink, Layout.Alignment.ALIGN_CENTER, 1.1f, 0.6f) }
        null
    }

    /** Two truths and a lie: each claim beside the covers it's about; then the answers. */
    fun quiz(a: WrapCards.Art, opt: ShareCards.Options): String? = with(a) {
        val cs = StoryStats.quiz(st, opt.seed) ?: return "Not enough read in ${st.label} for three claims yet"
        val answer = opt.page == 1; val tone = if (dark) c(0x12131C) else c(0xFFF3D6); bg(tone); wall(this, WrapStats.best(st), RectF(0f, 0f, W, H), 5, 0f); cv.drawColor(Ink.alpha(tone, 214)); val ink = if (dark) WHITE else c(0x1B140A); mark(Ink.alpha(ink, 190)); val mx = W / 2
        mid(if (answer) "And the lie was…" else "Two truths and a lie", mx, top + 84f * k, swash, 108f * k, ink, W - 110f); mid("my reading, " + st.label, mx, top + 138f * k, f.interBold, 36f * k, ink, W - 160f)
        val y0 = top + 170f * k; val foot = 90f * k; val gap = 26f * k; val h = (bot - foot - y0 - 2 * gap) / 3; val slip = if (dark) c(0x262836) else WHITE; val on = if (dark) c(0xFDFBF5) else c(0x17150F)
        cs.forEachIndexed { i, q ->
            val y = y0 + i * (h + gap); val r = RectF(50f, y, W - 50f, y + h); soft(r, 26f, 20f, 110, 10f); cv.drawRoundRect(r, 26f, 26f, paint(slip)); val m = 20f * k; val ch = h - 2 * m; val covers = q.books.take(3)
            val most = (r.width() * 0.4f); val end = if (covers.isEmpty()) r.left + 20f else row(this, covers, r.left + m, r.top + m, ch, most, 8f)
            val cn = 66f * k; cv.drawCircle(r.left + m + cn * 0.32f, r.top + m + cn * 0.32f, cn * 0.62f, paint(if (dark) c(0xFFD21F) else c(0x1C2BB8))); mid("${"ABC"[i]}", r.left + m + cn * 0.32f, r.top + m + cn * 0.62f, poster, cn * 0.82f, if (dark) c(0x17150F) else WHITE)
            val x = end + 34f * k; val w = r.right - x - 30f; val s0 = if (answer) 50f * k else 62f * k; val room = if (answer) h * 0.5f else h - 40f
            val col = if (q.lie) (if (dark) c(0xFF6B5E) else c(0xC92A22)) else (if (dark) c(0x4FD69C) else c(0x128A5E)); val word = q.said.split(' ').maxOf { tp(f.interBold, 100f, 0).measureText(it) } / 100f; val s1 = min(s0, w / word)
            val lay = Ink.fit(q.said, tp(f.interBold, s1, if (answer && q.lie) Ink.alpha(on, 130) else on).apply { if (answer && q.lie) flags = flags or Paint.STRIKE_THRU_TEXT_FLAG }, w.toInt(), room.toInt(), s1, s1 * 0.5f, 1.08f)
            if (!answer) Ink.text(cv, lay, x, r.centerY() - lay.height / 2f) else { Ink.text(cv, lay, x, r.top + 24f * k); para(if (q.lie) "Lie. ${q.answer}" else "True", x, r.top + 34f * k + lay.height, w, r.bottom - r.top - 54f * k - lay.height, f.interBold, 42f * k, col) }
        }
        mid(if (answer) "How many of you got it?" else "Which one is the lie?", mx, bot - 12f * k, f.interBold, 48f * k, ink, W - 120f)
        null
    }

    /** A poem by my books: each blacked-out passage beside the book it's from. */
    fun poem(a: WrapCards.Art, opt: ShareCards.Options): String? = with(a) {
        val v = StoryStats.poem(st, opt.seed)?.take(if (p.sq) 6 else if (p.tall) 9 else 7) ?: return "Needs highlights from a few books in ${st.label}"
        val paper = if (dark) c(0x191715) else c(0xF8F4EA); val ink = if (dark) c(0xF5EEDF) else c(0x1A1714); bg(paper); mark(Ink.alpha(ink, 170)); val r = W - 64f
        text("A poem by my books", 64f, top + 52f * k, instrumentItalic, 76f * k, ink, r - 64f); val y0 = top + 92f * k; val y1 = bot - 6f; val gap = 22f * k; val rh = (y1 - y0 - gap * (v.size - 1)) / v.size; val ch = min(rh, 225f * k); val cw = ch / 1.5f; val l = 64f + cw + 36f * k
        class W1(val s: String, val keep: Boolean)
        fun words(x: StoryStats.Verse, n: Int): List<W1> {
            val at = x.whole.indexOf(x.line).coerceAtLeast(0); val rest = x.whole.substring(min(x.whole.length, at + x.line.length)); val glued = rest.takeWhile { !it.isWhitespace() }; fun ws(s: String) = s.trim().split(' ').filter { it.isNotEmpty() }
            val mid = ws(x.line); return ws(x.whole.substring(0, at)).takeLast(n).map { W1(it, false) } + mid.mapIndexed { i, s -> W1(if (i == mid.lastIndex && glued.length <= 2) s + glued else s, true) } + ws(rest.drop(glued.length)).take(n).map { W1(it, false) }
        }
        val rnd = java.util.Random(9)
        v.forEachIndexed { i, x ->
            val yy = y0 + i * (rh + gap); val q = RectF(64f, yy + (rh - ch) / 2, 64f + cw, yy + (rh - ch) / 2 + ch); soft(q, 5f, 12f, 90, 5f); cover(x.book, q, 5f, small = cw < 200f)
            // As much of the passage as fits beside its cover, its own words the largest thing there.
            fun lay(size: Float, n: Int, top0: Float?): Float {
                val b = tp(Typeface.create(oldstyle, Typeface.BOLD), size, ink); val lh = size * 1.32f; val sp = b.measureText(" "); var px = l; var line = 0; var from = -1f; val marks = ArrayList<FloatArray>(); fun base() = (top0 ?: 0f) + size * 0.95f + line * lh
                val ws = words(x, n); ws.forEachIndexed { j, w -> val ww = b.measureText(w.s); if (px + ww > r && px > l) { if (from >= 0) { marks += floatArrayOf(from, base(), px - sp); from = -1f }; line++; px = l }; if (w.keep) { if (from >= 0) { marks += floatArrayOf(from, base(), px - sp); from = -1f }; if (top0 != null) cv.drawText(w.s, px, base(), b) } else if (from < 0) from = px; px += ww + sp; if (j == ws.lastIndex && from >= 0) marks += floatArrayOf(from, base(), px - sp) }
                if (top0 != null) for (m in marks) { val e = rnd.nextFloat() * 3f - 1.5f; cv.drawPath(Path().apply { moveTo(m[0] - 4f, m[1] - size * 0.76f + e); lineTo(m[2] + 2f, m[1] - size * 0.78f - e); lineTo(m[2] + 1f, m[1] + size * 0.22f + e); lineTo(m[0] - 5f, m[1] + size * 0.24f - e); close() }, paint(ink)) }
                return (line + 1) * lh
            }
            var size = min(66f * k, rh * 0.34f); var n = 10; while (lay(size, n, null) > rh && size > 20f) { if (n > 2) n-- else size *= 0.94f }
            lay(size, n, yy + (rh - lay(size, n, null)) / 2)
        }
        null
    }

    /** If my year were a novel: its cover spliced from strips of your covers, and the blurb. */
    fun novel(a: WrapCards.Art, opt: ShareCards.Options): String? = with(a) {
        val n = StoryStats.novel(st, opt.seed) ?: return "Needs 4 finished books in ${st.label}"; val lead = n.covers.first()
        backdrop(this, lead, if (dark) 178 else 200); val ink = if (dark) c(0xFFF8EE) else c(0x17130F); mark(Ink.alpha(ink, 180))
        mid(when { st.year -> "If my ${st.label} were a novel"; st.span == ShareCards.Span.ALL -> "If my reading life were a novel"; else -> "If ${st.label} were a novel" }, W / 2, top + 48f * k, instrumentItalic, 66f * k, ink, W - 120f)
        val side = p.sq; val ch = if (side) bot - top - 100f * k else (bot - top) * 0.6f; val cw = ch / 1.5f; val y0 = top + 84f * k; val x0 = if (side) 56f else W / 2 - cw / 2; val r = RectF(x0, y0, x0 + cw, y0 + ch); soft(r, 10f, 44f, 170, 24f)
        val withArt = n.covers.filter { p.small(it) != null }.shuffled(java.util.Random(opt.seed * 7L + 1)); val parts = (if (withArt.size >= 4) withArt else n.covers).take(8); cv.save(); cv.clipPath(Path().apply { addRoundRect(r, 10f, 10f, Path.Direction.CW) })
        // Each strip is that book's own cover, from the place in it where the strip falls.
        parts.forEachIndexed { i, b -> val a0 = r.left + cw * i / parts.size; val a1 = r.left + cw * (i + 1) / parts.size; cv.save(); cv.clipRect(a0, r.top, a1 + 0.6f, r.bottom); cover(b, r, 0f, small = false); cv.restore() }
        val band = RectF(r.left, r.top + ch * 0.36f, r.right, r.top + ch * 0.66f); cv.drawRect(band, paint(c(0x100E10))); val th = Ink.fit(n.title, tp(fraunces, cw * 0.17f, 0), (cw * 0.88f).toInt(), (ch * 0.2f).toInt(), cw * 0.17f, cw * 0.08f, 0.98f).height
        para(n.title, r.left + cw * 0.06f, band.centerY() - th * 0.5f - cw * 0.03f, cw * 0.88f, ch * 0.2f, fraunces, cw * 0.17f, c(0xFFF8EA), Layout.Alignment.ALIGN_CENTER, 0.98f); mid("a novel in ${books.size} books", r.centerX(), band.bottom - cw * 0.045f, instrumentItalic, cw * 0.062f, c(0xE8DCC8), cw * 0.84f); cv.restore()
        val bx = if (side) r.right + 46f else 76f; val bw = W - bx - (if (side) 46f else 76f); var y = if (side) r.top else r.bottom + 42f * k; val acts = n.acts
        val begin = if (acts.isEmpty()) "" else " It " + acts.mapIndexed { i, (verb, mood, b) -> (if (i == acts.lastIndex && acts.size > 1) "and " else "") + "$verb $mood with “${title(b)}”" }.joinToString(if (acts.size > 2) ", " else " ") + "."
        val blurb = "${num(n.pages)} pages of ${n.genre}." + begin + (if (n.about.isEmpty()) "" else " Expect " + n.about.let { if (it.size == 1) it[0] else it.dropLast(1).joinToString(", ") + " and " + it.last() } + ".")
        y += para(blurb, bx, y, bw, bot - y - 64f * k, f.inter, 42f * k, ink, spacing = 1.2f, least = 0.55f) + 18f * k; n.stars?.let { if (bot - y > 34f * k) para("“${one(it)} stars. I couldn’t put it down ${books.size} times.”", bx, y, bw, bot - y, instrumentItalic, 46f * k, ink, spacing = 1.08f) }
        null
    }

    /** It started with this one: the covers in the order read, and what each shares with the one before. */
    fun chain(a: WrapCards.Art): String? = with(a) {
        val q = StoryStats.chain(st, 6) ?: return "Needs a few more books in ${st.label} with something in common"
        backdrop(this, q.books[0]); val ink = if (dark) c(0xFFF8EE) else c(0x17130F); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 180)); val n = q.books.size
        mid("It started with", W / 2, top + 54f * k, instrumentItalic, 76f * k, ink, W - 120f); val hh = para(title(q.books[0]), 60f, top + 70f * k, W - 120f, 150f * k, young, 84f * k, ink, Layout.Alignment.ALIGN_CENTER, 1f)
        val y0 = top + 92f * k + hh; val y1 = bot - 4f; val per = if (p.sq) 3 else 2; val rows = ceil(n / per.toFloat()).toInt(); val lab = 62f * k; val rh = (y1 - y0) / rows; val ch = min(rh - lab - 12f * k, (W - 120f - (per - 1) * 60f) / per * 1.5f); val cw = ch / 1.5f; val gx = (W - 100f - per * cw) / (per + 1)
        // Left to right, then on to the next row, an arrow and the reason between.
        for (i in 0 until n) { val row = i / per; val inRow = min(per, n - row * per); val x = (W - inRow * cw - (inRow - 1) * gx) / 2 + (i % per) * (cw + gx); val y = y0 + row * rh; val r = RectF(x, y, x + cw, y + ch); soft(r, 8f, 24f, 140, 12f); cover(q.books[i], r, 8f, small = false)
            val nr = 27f * k; cv.drawCircle(r.left, r.top, nr, paint(hot)); mid("${i + 1}", r.left, r.top + nr * 0.4f, f.interBold, nr * 1.15f, if (dark) c(0x201400) else WHITE)
            val t = if (i == 0) "where it began" else q.links[i - 1]; mid(t, r.centerX(), r.bottom + 44f * k, f.interBold, 34f * k, if (i == 0) ink else hot, cw + gx - 16f) }
        null
    }

    /** Sealed until next year: this year's covers behind frosted glass; then each guess with the covers it's about. */
    fun sealed(a: WrapCards.Art, opt: ShareCards.Options): String? = with(a) {
        val s = opt.sealed ?: StoryStats.predict(st.whole) ?: return "Needs 3 books finished in the last twelve months"
        val now = LocalDate.now(); val due = !now.isBefore(LocalDate.of(s.year, 12, 1)); val then = if (due) ShareCards.Stretch(st.whole, if (now.year == s.year) ShareCards.Span.THIS_YEAR else ShareCards.Span.LAST_YEAR) else null; val told = s.told(then)
        val all = st.s.books.values.filter { it.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED }.sortedByDescending { it.finishDay }; val withArt = all.filter { it.coverUrl != null }.ifEmpty { all }
        val tone = if (dark) c(0x0E0D11) else c(0xFAF6EC); bg(tone); val ink = if (dark) c(0xFFF8EE) else c(0x17130F); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 180))
        if (opt.page == 0) {
            // Each cover down to a few squares: next year's books aren't known yet.
            val cols = if (p.sq) 6 else 5; val cw = W / cols; val ch = cw * 1.5f; val pq = Paint().apply { isFilterBitmap = false }; val list = withArt.take(40); p.warm(list)
            for (y in 0..(H / ch).toInt()) for (x in 0 until cols) { val b = list[(y * cols + x) % list.size]; val r = RectF(x * cw, y * ch, (x + 1) * cw + 0.6f, (y + 1) * ch + 0.6f); val src = p.small(b); if (src == null) cv.drawRect(r, paint(color(b))) else { val t = Bitmap.createBitmap(32, 48, Bitmap.Config.ARGB_8888); Ink.drawCover(Canvas(t), src, RectF(0f, 0f, 32f, 48f)); val z = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(t, 8, 12, true), 4, 6, true); cv.drawBitmap(z, null, r, pq) } }
            foot(tone); val bh = 520f * k; val by = (top + bot) / 2 - bh / 2; cv.drawRect(0f, by, W, by + bh, paint(tone)); hline(by, 0f, W, hot, 8f); hline(by + bh, 0f, W, hot, 8f)
            mid("Do not open until", W / 2, by + 118f * k, instrumentItalic, 80f * k, ink, W - 120f); mid("December ${s.year}", W / 2, by + 248f * k, young, 128f * k, ink, W - 100f); mid("${told.size} guesses about what I’ll read", W / 2, by + 350f * k, f.interBold, 46f * k, ink, W - 120f); mid("sealed on ${long(s.made)} ${s.made.year}", W / 2, by + 416f * k, f.inter, 36f * k, Ink.alpha(ink, 200), W - 120f)
            return null
        }
        text(if (due) "How did I do?" else "My ${s.year}, guessed", 60f, top + 84f * k, young, 100f * k, ink, W - 120f); text("written on ${long(s.made)} ${s.made.year}", 60f, top + 136f * k, f.inter, 36f * k, Ink.alpha(ink, 200), W - 120f)
        val last = CardStats.finished(st.s, s.made.minusYears(1).plusDays(1) to s.made); val scope = then?.finished ?: last; val foot = if (due) 90f * k else 10f; val y0 = top + 176f * k; val gap = 22f * k; val rh = (bot - foot - y0 - gap * (told.size - 1)) / told.size
        told.forEachIndexed { i, (t, ok) ->
            val y = y0 + i * (rh + gap); val ch = min(rh, 260f * k)
            val shows = when { t.startsWith("I’ll finish between") -> scope.sortedByDescending { it.rating ?: 0.0 }; t.startsWith("I’ll say") -> scope.filter { StatsMore.genreOf(st.s, it).equals(s.genre, true) }; t.startsWith("I’ll fall") -> scope.filter { day(it)?.monthValue == s.slump }; t.startsWith("I’ll go back") -> all.filter { it.author?.contains(s.author ?: "\u0000", true) == true }; else -> listOfNotNull(s.dustyDoc?.let { st.whole.books[it] }) }.distinctBy { it.document }
            val cw = ch / 1.5f; val pile = shows.take(3); val wide = cw * 1.9f; val end = row(this, pile, 60f, y + (rh - ch) / 2, ch, wide, 10f); val x = 60f + wide + 40f * k; if (pile.isEmpty()) frame(60f, y + (rh - ch) / 2, 60f + cw, y + (rh + ch) / 2, Ink.alpha(ink, 90), 4f, 6f)
            val w = W - 60f - (if (pile.size <= 1) 60f + cw + 40f * k else x); val tx = if (pile.size <= 1) 60f + cw + 40f * k else x; val th = Ink.fit(t, tp(f.interBold, 48f * k, 0), w.toInt(), (rh * (if (ok == null) 0.95f else 0.66f)).toInt(), 48f * k, 26f * k, 1.1f).height; val ty = y + (rh - th - (if (ok == null) 0f else 54f * k)) / 2
            para(t, tx, ty, w, rh * (if (ok == null) 0.95f else 0.66f), f.interBold, 48f * k, ink, spacing = 1.1f); if (ok != null) text(if (ok) "✓ Right" else "✕ Wrong", tx, ty + th + 46f * k, f.interBold, 40f * k, if (ok) (if (dark) c(0x4FD69C) else c(0x128A5E)) else (if (dark) c(0xFF6B5E) else c(0xC92A22)))
        }
        if (due) { val right = told.count { it.second == true }; text("$right of ${told.size}. ${if (right * 2 >= told.size) "I know myself." else "I’m full of surprises."}", 60f, bot - 10f * k, instrumentItalic, 66f * k, hot, W - 120f) }
        null
    }

    // =====================================================================
    // Wrap-ups, favourites, charts
    // =====================================================================

    /** Then and now: each side papered with the books read in it. */
    fun versus(a: WrapCards.Art): String? = with(a) {
        val was = d.prev ?: return "Nothing before ${st.label} to set it against"; val (from, to) = st.range
        val before = CardStats.finished(st.s, when { st.year -> LocalDate.of(from.year - 1, 1, 1) to LocalDate.of(from.year - 1, 12, 31); st.month -> from.minusMonths(1) to from.minusDays(1); else -> { val n = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1; from.minusDays(n) to from.minusDays(1) } })
        val tone = if (dark) c(0x0C0B0F) else c(0xFBF7EE); bg(tone); val ink = if (dark) WHITE else c(0x15120E); mark(Ink.alpha(ink, 200)); val m = W / 2
        if (before.isNotEmpty()) wall(this, before, RectF(0f, 0f, m - 3f, H), if (before.size > 24) 5 else 3, 4f); if (books.isNotEmpty()) wall(this, books.reversed(), RectF(m + 3f, 0f, W, H), if (books.size > 24) 5 else 3, 4f)
        cv.drawColor(Ink.alpha(tone, if (dark) 110 else 120)); foot(tone); val hw = m - 60f
        val rows = listOfNotNull(Triple("books", was.books, books.size), Triple("pages", was.pages, d.pages).takeIf { d.pages + was.pages > 0 }, Triple("hours", Math.round(was.minutes / 60.0).toInt(), Math.round(d.minutes / 60.0).toInt()).takeIf { d.minutes + was.minutes >= 120 }).take(3)
        val y0 = top + 120f * k; val rh = (bot - 20f - y0) / rows.size; for ((x, t) in listOf(m / 2 to was.label, m * 1.5f to st.label)) { val s = min(74f * k, sizeFor(t, young, hw - 30f, 74f * k)); val w = tp(young, s, 0).measureText(t) + 50f; box(x - w / 2, top - 4f, x + w / 2, top + 92f * k, tone, 14f); mid(t, x, top + 66f * k, young, s, ink) }
        rows.forEachIndexed { i, (name, b, n) -> val cy = y0 + (i + 0.5f) * rh; for ((x, v, win) in listOf(Triple(m / 2, b, b > n), Triple(m * 1.5f, n, n >= b))) { val t = num(v); val s = min(rh * 0.5f, sizeFor(t, poster, hw - 60f, 400f)); val w = max(tp(poster, s, 0).measureText(t), 150f * k) + 56f; val r0 = RectF(x - w / 2, cy - s * 0.62f, x + w / 2, cy + s * 0.5f + 40f * k); soft(r0, 20f, 20f, 100); box(r0.left, r0.top, r0.right, r0.bottom, if (win) ink else tone, 20f); val q = if (win) tone else ink; mid(t, x, cy + s * 0.32f, poster, s, q); mid(name, x, r0.bottom - 16f * k, f.interBold, 30f * k, q) } }
        null
    }

    /** The people I read: your authors, each with their books. */
    fun authors(a: WrapCards.Art): String? = with(a) {
        val by = books.filter { author(it).isNotBlank() }.groupBy { author(it) }.entries.sortedWith(compareByDescending<Map.Entry<String, List<Book>>> { it.value.size }.thenByDescending { e -> e.value.maxOf { it.rating ?: 0.0 } }); if (by.size < 3 || by[0].value.size < 2) return "Needs 3 authors in ${st.label}, one of them read twice"
        backdrop(this, by[0].value.last(), if (dark) 176 else 200); val ink = if (dark) c(0xFFF8EE) else c(0x17130F); mark(Ink.alpha(ink, 180))
        text("The people I read", 60f, top + 80f * k, young, 100f * k, ink, W - 120f); text("${st.label}  ·  ${by.size} authors, ${d.newAuthors.size} of them new", 60f, top + 132f * k, f.interBold, 36f * k, Ink.alpha(ink, 210), W - 120f)
        val n = min(by.size, if (p.tall) 4 else 3); val y0 = top + 170f * k; val gap = 30f * k; val rh = (bot - y0 - gap * (n - 1)) / n
        for (i in 0 until n) { val (name, bs) = by[i]; val y = y0 + i * (rh + gap); val ts = 58f * k; text(name, 60f, y + ts * 0.78f, poster, ts, ink, W - 260f); end(if (bs.size == 1) "1 book" else "${bs.size} books", W - 60f, y + ts * 0.74f, f.interBold, 34f * k, Ink.alpha(ink, 210)); row(this, bs.sortedByDescending { it.rating ?: 0.0 }.take(12), 60f, y + ts, rh - ts, W - 120f, 14f * k) }
        null
    }

    /** Top ten: the best one big, the rest in order with their covers. */
    fun topTen(a: WrapCards.Art): String? = with(a) {
        val best = WrapStats.best(st); if (best.size < 3) return "Needs 3 finished books in ${st.label}"
        backdrop(this, best[0], if (dark) 170 else 196); val ink = if (dark) c(0xFFF8EE) else c(0x17130F); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 180)); val n = min(best.size, if (p.tall) 10 else if (p.sq) 6 else 8)
        text("My top $n", 60f, top + 84f * k, young, 108f * k, ink, W * 0.6f); end(st.label, W - 60f, top + 80f * k, f.interBold, 40f * k, ink, W * 0.36f); val y0 = top + 124f * k; val hh = (bot - y0) * (if (p.tall) 0.34f else 0.4f); val cw = hh / 1.5f; val r = RectF(60f, y0, 60f + cw, y0 + hh); soft(r, 10f, 34f, 160, 16f); cover(best[0], r, 10f, small = false)
        val x = r.right + 44f; val w = W - 60f - x; text("1", x, y0 + 150f * k, poster, 170f * k, hot); val th = para(title(best[0]), x, y0 + 178f * k, w, hh * 0.42f, f.interBold, 62f * k, ink, spacing = 1.04f); text(author(best[0]), x, y0 + 178f * k + th + 44f * k, f.inter, 38f * k, Ink.alpha(ink, 215), w); best[0].rating?.takeIf { it > 0 }?.let { val z = 38f * k; stars(x + (z * 6.2f) / 2, min(r.bottom - 20f, y0 + 178f * k + th + 96f * k), z, it, hot, Ink.alpha(ink, 60)) }
        // The rest, two across, each beside its place.
        val rest = best.subList(1, n); val rows = ceil(rest.size / 2f).toInt(); val g = 20f * k; val yy = r.bottom + 40f * k; val rh = (bot - yy - g * (rows - 1)) / rows; val col = (W - 120f - 30f) / 2; val ch = min(rh, col * 0.62f); val c1 = ch / 1.5f
        rest.forEachIndexed { i, b -> val xx = 60f + (i % 2) * (col + 30f); val y = yy + (i / 2) * (rh + g); cover(b, RectF(xx, y, xx + c1, y + ch), 6f, small = false); val tx = xx + c1 + 20f; val tw = col - c1 - 20f; text("${i + 2}", tx, y + 48f * k, poster, 56f * k, hot); para(title(b), tx, y + 60f * k, tw, ch - 64f * k, f.interBold, 32f * k, ink, spacing = 1.06f) }
        null
    }

    /** Reader type: the four letters, each on the book that says it best. */
    fun persona(a: WrapCards.Art): String? = with(a) {
        val who = WrapStats.persona(st) ?: return "Needs 3 finished books in ${st.label}"; val page = if (dark) c(0x121115) else c(0xFBF7F0); bg(page); val ink = if (dark) c(0xFAF6EE) else c(0x18161B); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 170)); val best = WrapStats.best(st)
        val by = listOf(if (who.sides[0].lean < 0.5) d.shortest else d.longest, if (who.sides[1].lean < 0.5) best.firstOrNull { b -> d.newAuthors.any { it.equals(b.author, true) || b.author?.contains(it, true) == true } } else best.firstOrNull { b -> d.topAuthor?.first?.let { b.author?.contains(it, true) } == true }, if (who.sides[2].lean < 0.5) d.quickest?.first else d.slowest?.first, if (who.sides[3].lean < 0.5) best.first() else best.lastOrNull { (it.rating ?: 0.0) > 0 })
        val used = HashSet<String>(); val pick = by.map { b -> (b?.takeIf { used.add(it.document) } ?: best.firstOrNull { used.add(it.document) } ?: best.first()) }
        text("How I read", 60f, top + 40f, f.interBold, 40f, Ink.alpha(ink, 200)); end(st.label, W - 60f, top + 40f, f.interBold, 40f, Ink.alpha(ink, 200), 460f)
        val why = listOf(d.avgPages?.let { "${num(it)} pages a book" } ?: "", "${d.newAuthors.size} of ${d.authors} authors were new", d.timed.map { it.second }.sorted().let { if (it.isEmpty()) "" else "${it[it.size / 2]} ${plural(it[it.size / 2], "day")} for most books" }, d.ratingAvg?.let { "${one(it)} stars on average" } ?: "")
        val cols = if (p.sq) 4 else 2; val rows = 4 / cols; val g = 22f; val y0 = top + 74f; val cap = 120f * k; val cw0 = (W - 120f - (cols - 1) * g) / cols; val ch = min(cw0 * 1.5f, (bot - y0 - (rows - 1) * g) / rows - cap); val cw = min(cw0, ch / 1.5f * (if (p.sq) 1f else 1.15f)); val left = (W - cols * cw - (cols - 1) * g) / 2; val drop = max(0f, (bot - y0 - rows * (ch + cap) - (rows - 1) * g) / 2)
        who.sides.forEachIndexed { i, s -> val x = left + (i % cols) * (cw + g); val y = y0 + drop + (i / cols) * (ch + cap + g); val r = RectF(x, y, x + cw, y + ch); cover(pick[i], r, 12f, small = false)
            cv.drawRoundRect(r, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0x22000000, 0x55000000, 0xE6000000.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP) }); val ls = min(ch * 0.62f, cw * 0.9f); text(s.word.first().uppercase(), r.left + cw * 0.08f, r.bottom - ch * 0.05f, poster, ls, WHITE)
            text(s.word, x, r.bottom + 52f * k, f.interBold, 50f * k, hot, cw); text(why[i], x, r.bottom + 94f * k, f.inter, 32f * k, Ink.alpha(ink, 210), cw, least = 0.5f) }
        null
    }

    /** Stacks: a pile of covers for each step of the stretch. */
    fun stacks(a: WrapCards.Art): String? = with(a) {
        if (books.size < 3) return "Needs 3 finished books in ${st.label}"
        val steps = WrapStats.steps(st.range).let { s -> if (s.size <= 16) s else null }; val by = WrapStats.byStep(st); val page = if (dark) c(0x121115) else c(0xF6F1E6); bg(page); val ink = if (dark) c(0xFAF6EE) else c(0x18161B); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 170)); p.warm(books)
        text(if (st.year) "My year, stacked" else "Stacked", 60f, top + 84f * k, young, 104f * k, ink, W - 120f); text("${st.label}  ·  ${books.size} books  ·  ${num(d.pages)} pages", 60f, top + 138f * k, f.interBold, 38f * k, Ink.alpha(ink, 210), W - 120f)
        // Days are too many for a pile each: the weeks they fall in.
        val piles: List<Pair<String, List<Book>>> = steps?.mapIndexed { i, s -> s.name to by[i].orEmpty().sortedBy { it.finishDay } } ?: books.groupBy { b -> day(b)!!.let { java.time.temporal.ChronoUnit.DAYS.between(st.range.first, it) / 7 } }.let { g -> (0L..java.time.temporal.ChronoUnit.DAYS.between(st.range.first, st.range.second) / 7).map { w -> date(st.range.first.plusDays(w * 7)) to g[w].orEmpty() } }
        val y0 = top + 210f * k; val base = bot - 56f; val n = piles.size; val two = n in 7..12; val rows = if (two) 2 else 1; val per = ceil(n / rows.toFloat()).toInt(); val g = 16f; val cw = min((W - 100f - (per - 1) * g) / per, (base - y0) / rows / 1.9f); val ch = cw * 1.5f; val left = (W - per * cw - (per - 1) * g) / 2; val rh = (base - y0 + 56f) / rows; val most = piles.maxOf { it.second.size }
        val step = if (most <= 1) 0f else min(ch * 0.5f, (rh - 56f - 50f * k - ch) / (most - 1))
        // Low piles sit in the middle of the card, not at its foot.
        val lift = if (rows == 1) max(0f, (rh - 56f - 50f * k - ch - (most - 1) * step) / 2) else 0f
        piles.forEachIndexed { i, (name, bs) -> val x = left + (i % per) * (cw + g); val b0 = y0 + (i / per) * rh + rh - 56f - lift; bs.reversed().forEachIndexed { j, b -> val y = b0 - ch - (bs.size - 1 - j) * step; val r = RectF(x, y, x + cw, y + ch); soft(r, 5f, 8f, 110, 0f); cover(b, r, 5f, small = cw < 200f) }
            hline(b0 + 6f, x, x + cw, Ink.alpha(ink, 90), 4f); mid(name, x + cw / 2, b0 + 44f, f.interBold, min(32f, cw * 0.3f), ink, cw + g); if (bs.isNotEmpty()) mid(bs.size.toString(), x + cw / 2, b0 - ch - (bs.size - 1) * step - 14f, poster, min(44f * k, cw * 0.42f), hot) }
        null
    }

    /** Shelf by shelf: your genres, each a row of its covers. */
    fun shelves(a: WrapCards.Art): String? = with(a) {
        val gs = WrapStats.genres(st, if (p.tall) 4 else if (p.sq) 2 else 3, other = true); if (gs.size < 2 || books.size < 8) return "Needs a few more books of different genres in ${st.label}"
        val page = if (dark) c(0x121115) else c(0xF6F1E6); bg(page); val ink = if (dark) c(0xFAF6EE) else c(0x18161B); val hot = if (dark) c(0xFFC54A) else c(0xB8370F); mark(Ink.alpha(ink, 170)); p.warm(books)
        text("Shelf by shelf", 60f, top + 84f * k, young, 104f * k, ink, W * 0.66f); end(st.label, W - 60f, top + 80f * k, f.interBold, 40f * k, ink, W * 0.3f)
        val y0 = top + 124f * k; val g = 26f * k; val rh = (bot - y0 - g * (gs.size - 1)) / gs.size; gs.forEachIndexed { i, (name, bs) -> val y = y0 + i * (rh + g); val ts = 46f * k; val nw = text(name, 60f, y + ts * 0.8f, f.interBold, ts, ink, W - 260f); text(bs.size.toString(), 60f + nw + 20f, y + ts * 0.8f, poster, ts, hot); row(this, bs.sortedByDescending { it.rating ?: 0.0 }.take(24), 60f, y + ts * 1.15f, rh - ts * 1.15f, W - 120f, 12f * k) }
        null
    }

    /** Round the year: the covers in a wheel, in the order you finished them. */
    fun wheel(a: WrapCards.Art): String? = with(a) {
        if (books.size < 6) return "Needs 6 finished books in ${st.label}"
        val page = if (dark) c(0x0F0E12) else c(0xF8F4EA); bg(page); val ink = if (dark) c(0xFAF6EE) else c(0x18161B); mark(Ink.alpha(ink, 170)); val list = books.takeLast(120); p.warm(list); val cx = W / 2; val cy = (top + bot) / 2; val R = min(W / 2 - 20f, (bot - top) / 2)
        // The tallest covers that still go all the way round, in as many rings as that takes.
        var h = R * 0.55f; var rings = listOf<Pair<Float, Int>>()
        while (h > 40f) { val w = h / 1.5f; val out = ArrayList<Pair<Float, Int>>(); var inner = R - h; var left = list.size; while (left > 0 && inner > R * 0.3f) { val fit = (2 * Math.PI * inner / (w * 1.06f)).toInt(); val n = min(fit, left); out += inner to n; left -= n; inner -= h * 1.05f }; if (left <= 0) { rings = out; break }; h *= 0.96f }
        var i = 0; for ((ri, ring) in rings.withIndex()) { val (inner, n) = ring; val w = h / 1.5f; for (j in 0 until n) { val b = list[i++]; cv.save(); cv.rotate(j * 360f / n + ri * 3f, cx, cy); cover(b, RectF(cx - w / 2, cy - inner - h, cx + w / 2, cy - inner), 5f, small = w < 200f); cv.restore() } }
        val hole = (rings.lastOrNull()?.first ?: R * 0.4f) * 0.92f; val t = books.size.toString(); val s = min(hole * 0.95f, sizeFor(t, poster, hole * 1.3f, 900f)); mid(t, cx, cy + s * 0.22f, poster, s, ink); mid("books, ${st.label}", cx, cy + s * 0.22f + hole * 0.24f, f.interBold, hole * 0.14f, ink, hole * 1.5f)
        if (p.tall) { mid("Round and round", cx, top + 60f, young, 96f, ink, W - 120f); mid("in the order I finished them, from the top", cx, bot - 30f, f.inter, 36f, Ink.alpha(ink, 200), W - 120f) }
        null
    }
}
