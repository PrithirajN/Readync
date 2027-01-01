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

/** The playful wrap-up cards (31 Dec): the books as stars, stations, flowers, stamps, elements, squares. See [WrapCards]. */
internal object WrapCardsFun {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()

    private fun WrapCards.Art.flower(x: Float, y: Float, z: Float, q: Int, seed: Int, stars: Double) {
        val kind = abs(seed) % 4; val n = if (stars <= 0) 5 else (3 + Math.round(stars).toInt()); val dk = Ink.shade(q, 0.74f); val mid = c(0xFFD45C)
        when (kind) {
            0 -> { for (i in 0 until n) { cv.save(); cv.rotate(i * 360f / n, x, y); cv.drawOval(RectF(x - z * 0.27f, y - z, x + z * 0.27f, y - z * 0.14f), paint(if (i % 2 == 0) q else Ink.lighten(q, 0.18f))); cv.restore() }; cv.drawCircle(x, y, z * 0.28f, paint(mid)) }
            1 -> { val w = z * 0.72f; val path = Path().apply { moveTo(x - w, y - z * 0.5f); lineTo(x - w * 0.5f, y - z * 0.1f); lineTo(x, y - z); lineTo(x + w * 0.5f, y - z * 0.1f); lineTo(x + w, y - z * 0.5f); cubicTo(x + w * 1.1f, y + z * 0.7f, x - w * 1.1f, y + z * 0.7f, x - w, y - z * 0.5f); close() }; cv.drawPath(path, paint(q)); cv.drawPath(Path().apply { moveTo(x - w * 0.42f, y - z * 0.05f); lineTo(x, y - z); lineTo(x + w * 0.42f, y - z * 0.05f); quadTo(x, y + z * 0.7f, x - w * 0.42f, y - z * 0.05f); close() }, paint(Ink.lighten(q, 0.2f))) }
            2 -> { for (ring in 0..2) { val r = z * (0.92f - ring * 0.27f); val col = listOf(dk, q, Ink.lighten(q, 0.28f))[ring]; val m = n + 5 - ring; for (i in 0 until m) { val an = i * 2 * Math.PI / m + ring * 0.4; cv.drawCircle(x + r * 0.62f * Math.cos(an).toFloat(), y + r * 0.62f * Math.sin(an).toFloat(), r * 0.4f, paint(col)) } }; cv.drawCircle(x, y, z * 0.17f, paint(mid)) }
            else -> { cv.drawPath(star(x, y, z, n + 6, 0.62f, seed % 40.0), paint(q)); cv.drawPath(star(x, y, z * 0.68f, n + 6, 0.62f, seed % 40.0 + 14), paint(Ink.lighten(q, 0.24f))); cv.drawCircle(x, y, z * 0.24f, paint(c(0x5A3320))); cv.drawCircle(x, y, z * 0.12f, paint(mid)) }
        }
    }

    // =====================================================================
    // Periodic table: each book an element, its genre the family
    // =====================================================================

    fun elements(a: WrapCards.Art): String? = with(a) {
        if (books.size < 4) return "Needs 4 finished books in ${st.label}"
        val page = if (dark) c(0x10131A) else c(0xF4F5F0); bg(page); val ink = if (dark) c(0xF1F4F8) else c(0x161A22); mark(Ink.alpha(ink, 160))
        val pal = if (dark) listOf(c(0x4FC3B4), c(0xFFB454), c(0xFF7C70), c(0x7FA8FF), c(0xC48BFF), c(0xE8E06A), c(0x7E8796)) else listOf(c(0x7FD8CB), c(0xFFC878), c(0xFF9D92), c(0xA3C0FF), c(0xD6B0FF), c(0xEFE788), c(0xC9CDD4)); val on = c(0x12161D)
        val gs = WrapStats.genres(st, 6).map { it.first }; val y0 = top + 60f * k
        text("The periodic table", 50f, y0, tech, 82f * k, ink, W - 100f); text("of ${st.label}", 50f, y0 + 72f * k, tech, 56f * k, Ink.alpha(ink, 180), W - 100f)
        // Families, one legend row (or two).
        var lx = 50f; var ly = y0 + 124f * k; for ((i, g) in (gs + if (books.any { StatsMore.genreOf(st.s, it) !in gs }) listOf("Other") else emptyList()).withIndex()) { val w = tp(f.interBold, 27f, 0).measureText(g) + 60f; if (lx + w > W - 40f) { lx = 50f; ly += 42f }; box(lx, ly - 22f, lx + 26f, ly + 4f, pal[if (g == "Other") 6 else i], 5f); text(g, lx + 36f, ly + 1f, f.interBold, 27f, ink); lx += w }
        val y1 = ly + 34f; val mostTiles = if (p.sq) 42 else 77; val over = if (books.size > mostTiles) books.size - mostTiles + 1 else 0; val all = books.drop(over).sortedWith(compareBy<Book> { gs.indexOf(StatsMore.genreOf(st.s, it)).let { i -> if (i < 0) 99 else i } }.thenBy { it.finishDay }); val area = RectF(46f, y1, W - 46f, bot - 6f)
        val show = all; val n = show.size + (if (over > 0) 1 else 0); var cols = 2; var s = 0f
        for (q in 2..9) { val rows = ceil(n / q.toFloat()).toInt(); val z = min(area.width() / q, area.height() / rows / 1.12f); if (z > s) { s = z; cols = q } }
        val rows = ceil(n / cols.toFloat()).toInt(); val th = min(s * 1.3f, area.height() / rows); s = area.width() / cols; val g = max(5f, s * 0.035f); val symbols = HashSet<String>()
        val order = books.withIndex().associate { it.value.document to it.index + 1 }; val oy = area.top + (area.height() - rows * th) / 2 * 0.6f
        for (i in 0 until n) {
            val x = area.left + (i % cols) * s; val y = oy + (i / cols) * th; val b = show.getOrNull(i); val q = b?.let { gs.indexOf(StatsMore.genreOf(st.s, it)) } ?: 6; val r = RectF(x + g / 2, y + g / 2, x + s - g / 2, y + th - g / 2); cv.save(); cv.clipPath(Path().apply { addRoundRect(r, s * 0.05f, s * 0.05f, Path.Direction.CW) }); cv.drawRect(r, paint(pal[if (q < 0) 6 else q])); if (b != null) { cover(b, r, 0f, small = false); cv.drawRect(r.left, r.bottom - r.height() * 0.4f, r.right, r.bottom, paint(pal[if (q < 0) 6 else q])) }; cv.restore(); val m = s * 0.09f
            if (b == null) { mid("+$over", r.centerX(), r.centerY() + s * 0.12f, tech, s * 0.34f, on, s * 0.8f); continue }
            // The element on its book: number, symbol and name on the family's colour.
            val b0 = r.bottom - r.height() * 0.4f; val bh = r.height() * 0.4f; text(WrapStats.symbol(title(b), symbols), r.left + m * 0.8f, b0 + bh * 0.62f, tech, bh * 0.62f, on, r.width() * 0.6f); end(order[b.document].toString(), r.right - m * 0.8f, b0 + bh * 0.34f, f.interBold, bh * 0.24f, on); text(title(b), r.left + m * 0.8f, r.bottom - bh * 0.13f, f.interBold, bh * 0.19f, on, r.width() - 1.6f * m, least = 0.75f)
        }
        null
    }

    // =====================================================================
    // Board game: the books as squares on a winding track
    // =====================================================================

    fun board(a: WrapCards.Art): String? = with(a) {
        if (books.size < 3) return "Needs 3 finished books in ${st.label}"
        val felt = if (dark) c(0x123A34) else c(0xBFE6D2); bg(felt); grain(if (dark) WHITE else c(0x1E5A45), 14); val ink = if (dark) c(0xFFF3D9) else c(0x173B30); mark(Ink.alpha(ink, 180)); p.warm(books)
        val cols0 = listOf(c(0xF2545B), c(0xF9B233), c(0x3FA7D6), c(0x59B86C), c(0x9B6BD3)); val most = if (p.tall) 58 else if (p.sq) 28 else 40; val skip = max(0, books.size - most); val list = books.takeLast(most); val n = list.size + 2
        val dz0 = 104f * k * (1.14f * max(2, books.size.toString().length))
        text("Once round", 60f, top + 84f * k, swash, 100f * k, ink, W - 160f - dz0); text(st.label, 60f, top + 158f * k, f.interBold, 52f * k, ink, W * 0.6f)
        val y0 = top + 190f * k; val area = RectF(44f, y0, W - 44f, bot - 6f); var cols = 3; var s = 0f
        for (q in 3..9) { val rows = ceil(n / q.toFloat()).toInt(); val z = min(area.width() / q, area.height() / (rows * 1.32f)); if (z > s) { s = z; cols = q } }
        val rows = ceil(n / cols.toFloat()).toInt(); val rh = min(area.height() / rows, s * 1.75f); val ox = area.centerX() - cols * s / 2; val oy = area.top + (area.height() - rh * rows) / 2
        fun at(i: Int): Pair<Float, Float> { val row = i / cols; val q = i % cols; val cc = if (row % 2 == 0) q else cols - 1 - q; return (ox + (cc + 0.5f) * s) to (oy + (row + 0.5f) * rh) }
        // The track under the squares, turning at the ends.
        val track = Path(); for (i in 0 until n) { val (x, y) = at(i); if (i == 0) track.moveTo(x, y) else if (i % cols == 0) { val (px, py) = at(i - 1); val out = (if ((i / cols) % 2 == 1) 1 else -1) * s * 0.36f; track.cubicTo(px + out, py, x + out, y, x, y) } else track.lineTo(x, y) }
        cv.drawPath(track, paint(0x33000000, s * 0.7f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }.also { cv.save(); cv.translate(0f, 8f) }); cv.restore(); cv.drawPath(track, paint(if (dark) c(0xEBDDBB) else c(0xFFF9EA), s * 0.66f).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND })
        cv.drawPath(track, paint(Ink.alpha(c(0x6B5B3A), 110), 4f).apply { pathEffect = DashPathEffect(floatArrayOf(14f, 14f), 0f) })
        val best = WrapStats.best(st).take(3).map { it.document }.toSet()
        for (i in 0 until n) {
            val (x, y) = at(i); val q = cols0[i % 5]; val z = s * 0.43f
            if (i == 0 || i == n - 1) { val big = z * 1.02f; cv.drawCircle(x, y + 5f, big, paint(0x40000000)); cv.drawCircle(x, y, big, paint(if (i == 0) c(0x2E9E5B) else c(0xE0353B))); cv.drawCircle(x, y, big * 0.84f, paint(WHITE, 4f)); mid(if (i == 0) "START" else if (st.span == ShareCards.Span.THIS_MONTH || st.span == ShareCards.Span.THIS_YEAR || st.span == ShareCards.Span.WEEK) "NOW" else "HOME", x, y + big * 0.14f, poster, big * 0.42f, WHITE, big * 1.5f); if (i == 0 && skip > 0) mid("after $skip", x, y + big * 0.5f, f.interBold, big * 0.2f, WHITE); continue }
            val b = list[i - 1]; val h = min(rh * 0.94f, z * 2 * 1.42f); val w = h / 1.42f; val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2); soft(r, 10f, 9f, 90, 5f); cv.drawRoundRect(r, w * 0.09f, w * 0.09f, paint(q)); val m = w * 0.075f; cover(b, RectF(r.left + m, r.top + m, r.right - m, r.bottom - m), w * 0.05f)
            val nr = w * 0.17f; cv.drawCircle(r.left + nr * 0.6f, r.top + nr * 0.6f, nr, paint(q)); mid("${i + skip}", r.left + nr * 0.6f, r.top + nr * 0.95f, f.interBold, nr * 1.05f, if (i % 5 == 1) c(0x2B1B00) else WHITE); if (b.document in best) { cv.drawPath(star(r.right - nr * 0.5f, r.bottom - nr * 0.5f, nr * 1.45f), paint(c(0x5A3A00))); cv.drawPath(star(r.right - nr * 0.5f, r.bottom - nr * 0.5f, nr * 1.15f), paint(c(0xFFD23F))) }
        }
        // The pawn by the last square, and two dice for the books finished.
        val (ex, ey) = at(n - 1).let { (x, y) -> x + s * 0.34f to y - s * 0.12f }; val pz = s * 0.3f; val py = ey - s * 0.32f; cv.drawPath(Path().apply { moveTo(ex - pz * 0.55f, py + pz); quadTo(ex - pz * 0.1f, py + pz * 0.4f, ex - pz * 0.2f, py - pz * 0.1f); lineTo(ex + pz * 0.2f, py - pz * 0.1f); quadTo(ex + pz * 0.1f, py + pz * 0.4f, ex + pz * 0.55f, py + pz); close() }, paint(c(0x1D2A6B))); cv.drawCircle(ex, py - pz * 0.35f, pz * 0.42f, paint(c(0x1D2A6B))); cv.drawCircle(ex - pz * 0.13f, py - pz * 0.48f, pz * 0.11f, paint(0x99FFFFFF.toInt()))
        val dz = 104f * k; val two = "%02d".format(books.size); val dx = W - 60f - dz * (1.14f * two.length - 0.14f); val dy = top + 26f * k
        two.forEachIndexed { i, ch -> val x = dx + i * dz * 1.14f; cv.save(); cv.rotate(if (i % 2 == 0) -9f else 7f, x + dz / 2, dy + dz / 2); soft(RectF(x, dy, x + dz, dy + dz), 20f, 10f, 90, 6f); box(x, dy, x + dz, dy + dz, c(0xFFFDF6), dz * 0.2f); mid(ch.toString(), x + dz / 2, dy + dz * 0.78f, poster, dz * 0.72f, c(0xD9343B)); cv.restore() }
        end("books finished", W - 60f, dy + dz + 42f * k, f.interBold, 30f, ink, W * 0.34f)
        null
    }
}
