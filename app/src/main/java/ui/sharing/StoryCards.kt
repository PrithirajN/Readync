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
 * The story cards (31 Dec): what happened in your reading, not how much of it there was. Each
 * tells one thing [StoryStats] found, drawn the way that thing would look: tally marks for the
 * days a book waited, a bedside clock for the night you couldn't stop, a page blacked out down to
 * a poem. Quiz, Guess and Sealed have a second picture ([ShareCards.Options.page] 1): the answer.
 */
internal object StoryCards {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()

    /** What a second picture is called, for the cards that have one; null for the rest. */
    fun pages(k: ShareCards.Kind): Pair<String, String>? = when (k) {
        ShareCards.Kind.QUIZ, ShareCards.Kind.GUESS -> "Question" to "Answer"
        ShareCards.Kind.SEALED -> "Sealed" to "Inside"
        else -> null
    }

    /** Cards that can be dealt again: another three claims, another line. */
    fun again(k: ShareCards.Kind) = when (k) { ShareCards.Kind.QUIZ -> "Another three"; ShareCards.Kind.GUESS -> "Another line"; ShareCards.Kind.POEM -> "Another poem"; ShareCards.Kind.NOVEL -> "Another title"; else -> null }

    fun draw(pad: ShareCards.Pad, kind: ShareCards.Kind, st: ShareCards.Stretch, opt: ShareCards.Options): String? {
        val a = WrapCards.Art(pad, st)
        return when (kind) {
            ShareCards.Kind.ALMOST -> CoverCards.almost(a)
            ShareCards.Kind.NIGHT -> CoverCards.night(a)
            ShareCards.Kind.QUIZ -> CoverCards.quiz(a, opt)
            ShareCards.Kind.GUESS -> guess(a, opt)
            ShareCards.Kind.POEM -> CoverCards.poem(a, opt)
            ShareCards.Kind.NOVEL -> CoverCards.novel(a, opt)
            ShareCards.Kind.CHAIN -> CoverCards.chain(a)
            ShareCards.Kind.RACE -> race(a)
            ShareCards.Kind.SEALED -> CoverCards.sealed(a, opt)
            else -> "Not a story card"
        }
    }

    private fun WrapCards.Art.stretchDays(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    private fun long(d: LocalDate) = "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}"

    /** One digit of a clock, its seven bars. */
    private fun WrapCards.Art.segment(ch: Char, x: Float, y: Float, w: Float, h: Float, col: Int) {
        val on = mapOf('0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd", '4' to "fgbc", '5' to "afgcd", '6' to "afgedc", '7' to "abc", '8' to "abcdefg", '9' to "abcdfg")[ch].orEmpty(); val t = w * 0.17f; val g = t * 0.22f
        fun bar(x1: Float, y1: Float, x2: Float, y2: Float, s: Char) { val p1 = Path(); if (y1 == y2) { p1.moveTo(x1 + g, y1); p1.lineTo(x1 + g + t / 2, y1 - t / 2); p1.lineTo(x2 - g - t / 2, y1 - t / 2); p1.lineTo(x2 - g, y1); p1.lineTo(x2 - g - t / 2, y1 + t / 2); p1.lineTo(x1 + g + t / 2, y1 + t / 2) } else { p1.moveTo(x1, y1 + g); p1.lineTo(x1 + t / 2, y1 + g + t / 2); p1.lineTo(x1 + t / 2, y2 - g - t / 2); p1.lineTo(x1, y2 - g); p1.lineTo(x1 - t / 2, y2 - g - t / 2); p1.lineTo(x1 - t / 2, y1 + g + t / 2) }; p1.close(); cv.drawPath(p1, paint(if (s in on) col else Ink.alpha(col, 22))) }
        val l = x + t / 2; val r = x + w - t / 2; val a = y + t / 2; val m = y + h / 2; val b = y + h - t / 2
        bar(l, a, r, a, 'a'); bar(r, a, r, m, 'b'); bar(r, m, r, b, 'c'); bar(l, b, r, b, 'd'); bar(l, m, l, b, 'e'); bar(l, a, l, m, 'f'); bar(l, m, r, m, 'g')
    }

    // =====================================================================
    // Guess the book: the cover down to a few squares and one line you marked; then the book
    // =====================================================================

    private fun guess(a: WrapCards.Art, opt: ShareCards.Options): String? = with(a) {
        val g = StoryStats.guess(st, opt.seed) ?: return "Needs a highlight from ${st.label} that doesn’t give its book away"
        val col = color(g.book); val open = opt.page == 1; val cov = p.cover(g.book); val back = if (dark) Ink.shade(col, 0.22f) else Ink.lighten(col, 0.84f); bg(back); val ink = if (dark) c(0xFFF7EA) else c(0x17130F); mark(Ink.alpha(ink, 170))
        mid(if (open) "It was…" else "Which book is this?", W / 2, top + 84f * k, swash, 104f * k, ink, W - 110f)
        val line = "“${g.line.trim('“', '”', '"').replaceFirstChar { it.uppercase() }}”"
        if (open) {
            val ch = (bot - top) * 0.52f; val cw = ch / 1.5f; val y = top + 130f * k; val r = RectF(W / 2 - cw / 2, y, W / 2 + cw / 2, y + ch); glow(W / 2, r.centerY(), ch * 0.85f, col, 130); soft(r, 10f, 44f, 160, 24f); cover(g.book, r, 10f, small = false)
            var ty = r.bottom + 44f * k; ty += para(title(g.book), 80f, ty, W - 160f, 150f * k, young, 84f * k, ink, Layout.Alignment.ALIGN_CENTER, 1.02f) + 8f; if (author(g.book).isNotBlank()) { mid(author(g.book), W / 2, ty + 40f * k, f.interBold, 42f * k, Ink.alpha(ink, 200), W - 160f); ty += 66f * k }
            g.book.rating?.takeIf { it > 0 }?.let { stars(W / 2, ty + 26f * k, 44f * k, it, if (dark) c(0xFFC94D) else c(0xC98A00), Ink.alpha(ink, 50)); ty += 74f * k }
            if (bot - ty > 90f * k) para(line, 110f, ty + 6f, W - 220f, bot - ty - 10f, instrumentItalic, 44f * k, Ink.alpha(ink, 220), Layout.Alignment.ALIGN_CENTER, 1.12f, 0.6f)
            return null
        }
        // The cover in 6 by 9 squares: enough of its colours to be tempting.
        val ph = (bot - top) * (if (p.tall) 0.48f else 0.42f); val pw = ph / 1.5f; val y0 = top + 126f * k; val r = RectF(W / 2 - pw / 2, y0, W / 2 + pw / 2, y0 + ph); soft(r, 6f, 34f, 130, 18f)
        val gx = 6; val gy = 9; val px = IntArray(gx * gy); if (cov != null) { val m = Bitmap.createBitmap(gx * 8, gy * 8, Bitmap.Config.ARGB_8888); Ink.drawCover(Canvas(m), cov, RectF(0f, 0f, gx * 8f, gy * 8f)); for (yy in 0 until gy) for (xx in 0 until gx) { var rr = 0; var gg = 0; var bb = 0; for (v in 0 until 8) for (u in 0 until 8) { val q = m.getPixel(xx * 8 + u, yy * 8 + v); rr += Color.red(q); gg += Color.green(q); bb += Color.blue(q) }; px[yy * gx + xx] = Color.rgb(rr / 64, gg / 64, bb / 64) }; m.recycle() } else for (i in px.indices) px[i] = Ink.lighten(col, (i * 37 % 10) / 28f)
        for (yy in 0 until gy) for (xx in 0 until gx) cv.drawRect(r.left + xx * pw / gx, r.top + yy * ph / gy, r.left + (xx + 1) * pw / gx + 0.6f, r.top + (yy + 1) * ph / gy + 0.6f, paint(px[yy * gx + xx])); mid("?", W / 2, r.centerY() + ph * 0.21f, poster, ph * 0.6f, 0xE6FFFFFF.toInt())
        // The hints, along the bottom.
        val chips = g.hints; var rowsY = bot - 20f * k; val fs = 34f * k; val rows = ArrayList<List<String>>(); var cur = ArrayList<String>(); var cw = 0f; fun wOf(s: String) = tp(f.interBold, fs, 0).measureText(s) + 48f * k
        for (h in chips) { val w = wOf(h) + 14f; if (cw + w > W - 120f && cur.isNotEmpty()) { rows += cur; cur = ArrayList(); cw = 0f }; cur.add(h); cw += w }; if (cur.isNotEmpty()) rows += cur
        val keep = rows.take(if (p.sq) 1 else 3); for (row in keep.reversed()) { val tot = row.sumOf { (wOf(it) + 14f).toDouble() }.toFloat() - 14f; var x = W / 2 - tot / 2; for (h in row) { val w = wOf(h); cv.drawRoundRect(RectF(x, rowsY - 58f * k, x + w, rowsY), 29f * k, 29f * k, paint(Ink.alpha(ink, 32))); text(h, x + 24f * k, rowsY - 18f * k, f.interBold, fs, ink); x += w + 14f }; rowsY -= 72f * k }
        val ty = r.bottom + 44f * k; val room = rowsY - ty - 10f; val lay = Ink.fit(line, tp(instrument, 76f * k, ink), (W - 170f).toInt(), room.toInt(), 76f * k, 34f * k, 1.08f, Layout.Alignment.ALIGN_CENTER); Ink.text(cv, lay, 85f, ty + (room - lay.height) / 2)
        null
    }

    // =====================================================================
    // Where I raced, where I crawled: the cover cut in twenty, each strip as tall as the time it took
    // =====================================================================

    private fun race(a: WrapCards.Art): String? = with(a) {
        val q = StoryStats.race(st) ?: return "Needs a book finished in ${st.label} that Readync saw you read from start to end"
        val col = color(q.book); val back = if (dark) Ink.shade(col, 0.2f) else Ink.lighten(col, 0.86f); bg(back); val ink = if (dark) c(0xFFF8EC) else c(0x15120F); mark(Ink.alpha(ink, 170)); val hot = if (dark) c(0xFFCF4A) else c(0xC2340F)
        text("The shape of", 60f, top + 60f * k, instrumentItalic, 76f * k, Ink.alpha(ink, 210)); val th = para(title(q.book), 60f, top + 78f * k, W - 120f, 190f * k, young, 92f * k, ink, spacing = 1f)
        text(if (q.timed) "Its cover, stretched by the time each part took me" else "Its cover, stretched by the days each part took me", 60f, top + 78f * k + th + 44f * k, f.inter, 34f * k, Ink.alpha(ink, 200), W - 120f)
        val y0 = top + 78f * k + th + 84f * k; val y1 = bot - 12f; val h = y1 - y0; val w = min(W * 0.5f, h * 0.62f); val x0 = 60f + (if (p.sq) 40f else 0f); val n = q.time.size; val sum = q.time.sum(); val cov = p.cover(q.book)
        val src = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888); Canvas(src).let { x -> if (cov != null) Ink.drawCover(x, cov, RectF(0f, 0f, 400f, 600f)) else { x.drawColor(col); val t = Ink.fit(title(q.book), tp(young, 74f, WHITE), 340, 420, 74f, 30f, 1.05f, Layout.Alignment.ALIGN_CENTER); Ink.text(x, t, 30f, 60f) } }
        val typical = sum / n; var y = y0; val ys = FloatArray(n + 1); ys[0] = y0; val pq = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        soft(RectF(x0, y0, x0 + w, y1), 4f, 30f, 120, 14f)
        for (i in 0 until n) {
            val sh = (h * q.time[i] / sum).toFloat(); val s = android.graphics.Rect(0, i * 600 / n, 400, (i + 1) * 600 / n); val fast = (typical / q.time[i]).toFloat()
            // Read at a run, a strip leaves its colours behind it.
            if (fast > 1.25f) { val trail = min(W - x0 - w - 20f, 90f + 90f * (fast - 1f)); val k1 = 16; for (j in 0 until k1) { val c0 = src.getPixel(399 - j * 4, (s.top + s.bottom) / 2); val yy = y + sh * j / k1; val len = trail * (0.45f + ((j * 37 + i * 11) % 10) / 18f); cv.drawRect(x0 + w - 1f, yy, x0 + w + len, yy + sh / k1 + 0.5f, Paint().apply { shader = LinearGradient(x0 + w, 0f, x0 + w + len, 0f, Ink.alpha(c0, 210), Ink.alpha(c0, 0), Shader.TileMode.CLAMP) }) } }
            cv.drawBitmap(src, s, RectF(x0, y, x0 + w, y + sh + 0.6f), pq); y += sh; ys[i + 1] = y
        }
        src.recycle()
        // The two places worth telling.
        val total = sum; fun amount(v: Double) = if (q.timed) (if (v < 1) "${Math.round(v * 60).toInt()} minutes" else "${one(v)} hours") else "${Math.round(v).toInt().coerceAtLeast(1)} ${plural(Math.round(v).toInt().coerceAtLeast(1), "day")}"
        val bx = x0 + w + 40f; val tx = bx + 34f; val bw = W - 50f - tx
        val notes = listOf(Triple(q.slow, "I crawled", hot), Triple(q.fast, "I raced", ink)).map { (r, t, cc) -> val from = r.first * 100 / n; val to = (r.last + 1) * 100 / n; val v = r.sumOf { q.time[it] }; Triple(RectF(bx, ys[r.first], bx + 16f, ys[r.last + 1]), t to "$from% to $to% took ${amount(v)}, ${Math.round(v * 100 / total).toInt()}% of the ${if (q.timed) "time" else "days"}", cc) }
        val need = 250f * k; val at = notes.map { it.first.centerY() - need * 0.45f }.toFloatArray(); val o = if (at[0] < at[1]) intArrayOf(0, 1) else intArrayOf(1, 0); at[o[0]] = at[o[0]].coerceIn(y0, y1 - need * 2); at[o[1]] = at[o[1]].coerceIn(at[o[0]] + need, y1 - need)
        notes.forEachIndexed { i, (r, t, cc) -> cv.drawPath(Path().apply { moveTo(r.left, r.top + 3f); lineTo(r.right, r.top + 3f); lineTo(r.right, r.bottom - 3f); lineTo(r.left, r.bottom - 3f) }, paint(cc, 6f)); val hz = text(t.first, tx + 8f, at[i] + 74f * k, swash, 74f * k, cc, bw - 8f); para(t.second, tx + 8f, at[i] + 92f * k, bw - 8f, need - 96f * k, f.interBold, 36f * k, ink, spacing = 1.12f) }
        null
    }

}
