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

/** The favourites among the wrap-up cards (31 Dec). See [WrapCards]. */
internal object WrapCardsBest {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()

    // =====================================================================
    // Podium: three books on three steps, lights on them
    // =====================================================================

    fun podium(a: WrapCards.Art): String? = with(a) {
        val best = WrapStats.best(st).take(3)
        if (best.size < 3) return "Needs 3 finished books in ${st.label}"
        CoverCards.backdrop(this, best[0])
        val ink = if (dark) c(0xFFF3DA) else c(0x17130F); mark(Ink.alpha(ink, 190)); val gold = c(0xFFC53D)
        mid("My top three", W / 2, top + 84f * k, swash, 118f * k, ink, W - 120f); mid(st.label + "  ·  from ${books.size} ${plural(books.size, "book")}", W / 2, top + 142f * k, f.interBold, 34f * max(k, 0.85f), Ink.alpha(ink, 210), W - 120f)
        val area = bot - (top + 170f * k); val cw = min(300f, (W - 100f) / 3 - 14f); val base = if (p.tall) bot + 20f else bot - 6f
        val steps = if (p.tall) listOf(area * 0.45f, area * 0.33f, area * 0.24f) else listOf(area * 0.4f, area * 0.29f, area * 0.21f); val order = listOf(1, 0, 2)
        for ((slot, i) in order.withIndex()) {
            val b = best[i]; val x = W / 2 + (slot - 1) * (cw + 14f); val t = base - steps[i]
            val room = t - (top + 190f * k) - 16f; val ch = min(cw * 0.92f * 1.5f, room * (if (i == 0) 0.98f else 0.88f)); val w = ch / 1.5f
            // The step: a face and a lit top edge.
            cv.drawRect(x - cw / 2, t, x + cw / 2, base, Paint().apply { shader = LinearGradient(0f, t, 0f, base, listOf(gold, c(0xC9D2DC), c(0xD98B55))[i], Ink.shade(listOf(gold, c(0xC9D2DC), c(0xD98B55))[i], 0.55f), Shader.TileMode.CLAMP) })
            cv.drawPath(Path().apply { moveTo(x - cw / 2, t); lineTo(x - cw / 2 + 22f, t - 22f); lineTo(x + cw / 2 - 22f, t - 22f); lineTo(x + cw / 2, t); close() }, paint(Ink.lighten(listOf(gold, c(0xC9D2DC), c(0xD98B55))[i], 0.45f)))
            val r = RectF(x - w / 2, t - 12f - ch, x + w / 2, t - 12f); soft(r, 8f, 24f, 130, 8f); cover(b, r, 8f, small = false)
            val on = c(0x25140A); val sh = steps[i]
            mid("${i + 1}", x, t + min(sh * 0.36f, 130f), poster, min(sh * 0.4f, 140f), on)
            val ty = t + min(sh * 0.42f, 150f)
            val h1 = para(title(b), x - cw / 2 + 16f, ty, cw - 32f, (sh - (ty - t)) * 0.5f, f.interBold, 32f, on, Layout.Alignment.ALIGN_CENTER, 1.05f, 0.7f)
            b.rating?.takeIf { it > 0 && ty + h1 + 50f < base - 20f }?.let { stars(x, ty + h1 + 32f, 26f, it, on, Ink.alpha(on, 50)) }
        }
        null
    }

    // =====================================================================
    // Superlatives: snapshots pinned to a string, each for being the most of something
    // =====================================================================

    fun polaroids(a: WrapCards.Art): String? = with(a) {
        val used = HashSet<String>(); val all = ArrayList<Triple<String, Book, String>>()
        fun add(name: String, b: Book?, note: String) { if (b != null && used.add(b.document)) all += Triple(name, b, note) }
        WrapStats.best(st).firstOrNull()?.let { add("Most loved", it, it.rating?.let { s -> "${if (s % 1.0 == 0.0) s.toInt().toString() else s.toString()} stars" } ?: "") }
        d.longest?.let { add("Longest", it, "${num(it.pageCount!!)} pages") }
        d.quickest?.let { add("Quickest", it.first, if (it.second <= 1) "in a day" else "in ${it.second} days") }
        WrapStats.published(st).firstOrNull()?.let { add("Oldest", it.second, "from ${it.first}") }
        d.shortest?.let { add("Shortest", it, "${num(it.pageCount!!)} pages") }
        d.slowest?.let { add("Took its time", it.first, "${it.second} days") }
        st.clips.groupingBy { it.clip.document }.eachCount().filterValues { it >= 3 }.maxByOrNull { it.value }?.let { m -> books.firstOrNull { it.document == m.key }?.let { add("Most marked", it, "${m.value} highlights") } }
        books.filter { (st.s.facts[it.document]?.reach ?: 1f) < 0.55f }.minByOrNull { st.s.facts[it.document]!!.reach!! }?.let { add("Hidden gem", it, "few have read it") }
        books.firstOrNull()?.let { add("The first", it, day(it)?.let { x -> date(x) } ?: "") }; books.lastOrNull()?.let { add("The latest", it, day(it)?.let { x -> date(x) } ?: "") }
        if (all.size < 4) return "Needs a few more finished books in ${st.label}"
        val wall = if (dark) c(0x33413B) else c(0xF6D9CF); bg(wall); grain(if (dark) WHITE else c(0x7A2E1D), 16); val ink = if (dark) c(0xFFF6E6) else c(0x4A1D12); mark(Ink.alpha(ink, 180))
        mid("Class of " + st.label, W / 2, top + 88f * k, f.caveat, 150f * k, ink, W - 120f); mid("${books.size} ${plural(books.size, "book")}, and these stood out", W / 2, top + 146f * k, f.interBold, 34f, Ink.alpha(ink, 200), W - 120f)
        val y0 = top + 170f * k; val cols = if (p.sq) 4 else if (p.tall) 2 else 3; val rows = if (p.tall) 3 else 2
        val show = all.take(cols * rows); val cw = (W - 70f) / cols; val rh = (bot - y0) / rows
        val rnd = java.util.Random(3)
        for (row in 0 until rows) {
            val line = show.drop(row * cols).take(cols); if (line.isEmpty()) break
            val sy = y0 + row * rh + 14f; val sag = 34f
            line.forEachIndexed { i, (name, b, note) ->
                val x = (W - line.size * cw) / 2 + (i + 0.5f) * cw; val u = x / W; val yy = sy + sag * 2 * 2 * u * (1 - u)
                val ph = rh - 44f - sag * 0.6f; val pw = min(cw - 26f, ph * 0.8f); val h = min(ph, pw * 1.34f)
                cv.save(); cv.rotate(rnd.nextFloat() * 7f - 3.5f, x, yy)
                val r = RectF(x - pw / 2, yy + 8f, x + pw / 2, yy + 8f + h); soft(r, 4f, 16f, 90); box(r.left, r.top, r.right, r.bottom, c(0xFFFDF8), 4f)
                val foot = h * 0.235f; val m = pw * 0.055f; val pic = RectF(r.left + m, r.top + m, r.right - m, r.bottom - foot)
                cv.drawRect(pic, paint(Ink.shade(color(b), 0.8f))); p.small(b)?.let { Ink.drawCover(cv, Ink.softBlur(it, 40, 3), pic, 0f, 170) }
                val ch = pic.height() * 0.92f; val w = min(ch / 1.5f, pic.width() * 0.9f); cover(b, RectF(pic.centerX() - w / 2, pic.centerY() - w * 0.75f, pic.centerX() + w / 2, pic.centerY() + w * 0.75f), 4f, small = false)
                mid(name, x, r.bottom - foot * 0.46f, f.caveat, foot * 0.56f, c(0x2A211C), pw - 2 * m); mid(note, x, r.bottom - foot * 0.14f, f.inter, foot * 0.23f, c(0x7A6E64), pw - 2 * m)
                cv.restore()
            }
        }
        null
    }

    // =====================================================================
    // Paint chips: the covers' own colours, as a paint shop's fan
    // =====================================================================

    fun swatches(a: WrapCards.Art): String? = with(a) {
        val with = books.filter { it.coverUrl != null }; if (with.size < 4) return "Needs 4 books with covers in ${st.label}"
        p.warm(with); val hsv = FloatArray(3)
        val all = with.map { it to color(it) }; val n = min(if (p.tall) 12 else if (p.sq) 8 else 9, all.size)
        // As different from each other as can be, then in the order of a rainbow.
        val pick = arrayListOf(all.maxByOrNull { Color.colorToHSV(it.second, hsv); hsv[1] * hsv[2] }!!)
        fun far(x: Int, y: Int): Double { val r = Color.red(x) - Color.red(y); val g = Color.green(x) - Color.green(y); val b = Color.blue(x) - Color.blue(y); return sqrt((r * r + g * g + b * b).toDouble()) }
        while (pick.size < n) pick += all.filter { q -> pick.none { it.first.document == q.first.document } }.maxByOrNull { q -> pick.minOf { far(it.second, q.second) } } ?: break
        val chips = pick.sortedBy { Color.colorToHSV(it.second, hsv); if (hsv[1] < 0.15f) 400f + hsv[2] * 10 else hsv[0] }
        val page = if (dark) c(0x232325) else c(0xE7E5E0); bg(page); val ink = if (dark) c(0xF4F2EC) else c(0x1E1D1B); mark(Ink.alpha(ink, 170))
        text("The colours of", 60f, top + 44f * k, instrumentItalic, 76f * k, Ink.alpha(ink, 200)); text(st.label, 60f, top + 158f * k, instrument, 130f * k, ink, W - 120f)
        val y0 = top + 196f * k; val cols = if (p.tall) 3 else if (p.sq) 4 else 3; val rows = ceil(chips.size / cols.toFloat()).toInt(); val g = 22f; val cw = (W - 120f - (cols - 1) * g) / cols; val ch = (bot - y0 - (rows - 1) * g) / rows
        // No two chips by the same name.
        val names = HashSet<String>(); val named = chips.map { (_, q) -> val n1 = WrapStats.colorName(q); listOf(n1, "Morning ${n1.lowercase()}", "Attic ${n1.lowercase()}", "Harbour ${n1.lowercase()}", "Library ${n1.lowercase()}", "Second ${n1.lowercase()}").firstOrNull { names.add(it) } ?: n1 }
        chips.forEachIndexed { i, (b, q) ->
            val x = 60f + (i % cols) * (cw + g); val y = y0 + (i / cols) * (ch + g); val r = RectF(x, y, x + cw, y + ch); soft(r, 10f, 12f, 60, 5f); box(x, y, r.right, r.bottom, c(0xFFFEFB), 10f)
            val foot = min(108f, ch * 0.36f); cv.save(); cv.clipPath(Path().apply { addRoundRect(r, 10f, 10f, Path.Direction.CW) }); cv.drawRect(x, y, r.right, r.bottom - foot, paint(q))
            // The cover, on its own colour.
            val sh = min((ch - foot) * 0.86f, cw * 0.86f * 1.5f); val sy = y + (ch - foot - sh) / 2; cv.restore(); cover(b, RectF(r.centerX() - sh / 3, sy, r.centerX() + sh / 3, sy + sh), 5f, small = false)
            text(named[i], x + 16f, r.bottom - foot * 0.55f, f.interBold, min(32f, foot * 0.32f), c(0x1E1D1B), cw - 32f); text("#%06X".format(q and 0xFFFFFF) + "  " + title(b), x + 16f, r.bottom - foot * 0.2f, f.inter, min(22f, foot * 0.22f), c(0x77736C), cw - 32f, least = 0.85f)
        }
        null
    }
}
