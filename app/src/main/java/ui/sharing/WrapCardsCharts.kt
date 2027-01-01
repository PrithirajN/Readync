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

/** The charts among the wrap-up cards (31 Dec): the same pages, drawn eight ways. See [WrapCards]. */
internal object WrapCardsCharts {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()
    private fun mix(a: Int, b: Int, t: Float): Int {
        val u = t.coerceIn(0f, 1f)
        fun m(x: Int, y: Int) = (x + (y - x) * u).toInt()
        return Color.rgb(m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }
    private fun ramp(cs: IntArray, t: Float): Int { val x = t.coerceIn(0f, 1f) * (cs.size - 1); val i = min(x.toInt(), cs.size - 2); return mix(cs[i], cs[i + 1], x - i) }
    private fun nothing(st: ShareCards.Stretch) = "No pages counted in ${st.label} yet"

    private fun heart(x: Float, y: Float, r: Float) = Path().apply { moveTo(x, y + r * 0.95f); cubicTo(x - r * 1.7f, y - r * 0.1f, x - r * 0.8f, y - r * 1.25f, x, y - r * 0.4f); cubicTo(x + r * 0.8f, y - r * 1.25f, x + r * 1.7f, y - r * 0.1f, x, y + r * 0.95f); close() }

    // =====================================================================
    // Time machine: the years your books come from, down a tunnel
    // =====================================================================

    fun timeMachine(a: WrapCards.Art): String? = with(a) {
        val pub = WrapStats.published(st); if (pub.size < 3) return "Needs 3 books whose first year is known in ${st.label}"
        bg(if (dark) c(0x0C0B16) else c(0xF7F1E1)); val ink = if (dark) c(0xF9F0DA) else c(0x23180F); mark(Ink.alpha(ink, 170)); val hue = if (dark) intArrayOf(c(0x6D5BFF), c(0x25C6DA), c(0xFFC857), c(0xFF5D73)) else intArrayOf(c(0x35478C), c(0x1C8C86), c(0xE09F1F), c(0xCF3F45))
        val old = pub.first(); val new = pub.last(); val span = new.first - old.first
        text("Time travelled", 60f, top + 48f * k, instrumentItalic, 84f * k, ink, W - 120f); val s1 = if (old.first < new.first) "${old.first} → ${new.first}" else "${old.first}"; text(s1, 60f, top + 200f * k, poster, 140f * k, hue[3], W - 120f); text("${num(span)} ${plural(span, "year")} between the oldest and the newest book of ${st.label}", 60f, top + 250f * k, f.inter, 34f, Ink.alpha(ink, 200), W - 120f)
        // Decades down a spine, with long empty stretches folded; older than 1900 by the century.
        fun box(y: Int) = if (y < 1900) y / 100 * 100 else y / 10 * 10
        val groups = pub.groupBy { box(it.first) }.toSortedMap().entries.toList(); val y0 = top + 290f * k; val y1 = bot - 8f
        val rowMost = if (p.tall) 9 else if (p.sq) 4 else 6; val g = if (groups.size > rowMost) groups.takeLast(rowMost) else groups; val older = groups.size - g.size
        val rh = min((y1 - y0) / g.size, 330f); val oy = y0 + ((y1 - y0) - rh * g.size) / 2; val sx = 232f
        cv.drawLine(sx, oy + rh * 0.1f, sx, oy + rh * (g.size - 0.1f), paint(Ink.alpha(ink, 70), 5f))
        g.forEachIndexed { i, (dec, bs) ->
            val cy = oy + (i + 0.5f) * rh; val q = ramp(hue, if (g.size == 1) 1f else i / (g.size - 1f)); val prev = g.getOrNull(i - 1)?.key; val stepSize = if (dec < 1900) 100 else 10
            if (prev != null && dec - prev > stepSize * 2) { val zy = cy - rh / 2; cv.drawRect(sx - 6f, zy - 14f, sx + 6f, zy + 14f, paint(if (dark) c(0x0C0B16) else c(0xF7F1E1))); cv.drawLine(sx - 16f, zy - 6f, sx + 16f, zy - 16f, paint(ink, 4f)); cv.drawLine(sx - 16f, zy + 16f, sx + 16f, zy + 6f, paint(ink, 4f)) }
            cv.drawCircle(sx, cy, 17f, paint(q)); cv.drawCircle(sx, cy, 7f, paint(if (dark) c(0x0C0B16) else c(0xF7F1E1))); end("${dec}s", sx - 34f, cy + 18f, poster, min(56f, rh * 0.4f), q, 180f)
            val ch = min(rh * 0.86f, 250f); val cw = ch / 1.5f; val room = W - 60f - (sx + 44f) - 96f; val gap = if (bs.size <= 1) 0f else min(cw + 12f, (room - cw) / (min(bs.size, 14) - 1)); val fan = bs.take(14)
            fan.forEachIndexed { j, (_, b) -> val x = sx + 44f + j * gap; val r = RectF(x, cy - ch / 2, x + cw, cy + ch / 2); if (gap < cw) soft(r, 6f, 8f, 80, 2f); cover(b, r, 6f) }
            if (bs.size == 1) { val x = sx + 64f + cw; para(title(bs[0].second), x, cy - rh * 0.26f, W - 60f - x, rh * 0.34f, f.interBold, min(36f, rh * 0.22f), ink); text(bs[0].first.toString(), x, cy + rh * 0.32f, f.inter, min(30f, rh * 0.18f), Ink.alpha(ink, 180)) } else end("×${bs.size}", W - 56f, cy + 14f, poster, 44f, q)
        }
        if (older > 0) mid("$older earlier ${plural(older, "time")} too", W / 2, y0 + 4f, f.inter, 26f, Ink.alpha(ink, 170))
        null
    }
}
