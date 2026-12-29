package io.github.prithirajn.readync.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import io.github.prithirajn.readync.data.Book
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Play's result pictures, one drawing per [Play.Look], in the share cards' riso kit, drawn at a
 * moment [sec] of their reveal (after Shelf's apps, which build their answer in front of you): the
 * heading rises in, numbers spin and wobble before they settle, gauges sweep past and come back,
 * rows and covers cascade in, tarot cards flip, books drop onto the nook's shelves, the mark comes
 * last. At [END] and after it's the finished picture (what's shared as an image).
 */
internal object PlayDraw {
    private val M = MotionRules

    /** When the reveal has settled, in seconds. */
    const val END = 2.6f
    /** A video of the reveal: the reveal and a hold. */
    const val VIDEO = END + 2.4f

    fun draw(context: Context, r: Play.Result, look: ShareCards.Look, size: ShareCards.Size, sec: Float = END, reuse: Bitmap? = null, covers: MutableMap<String, Bitmap?> = HashMap()): Bitmap {
        val p = ShareCards.Pad(context, look, size, reuse, covers)
        val a = A(sec.coerceAtLeast(0f))
        val l = p.look
        val ink = l.inks[r.ink.coerceIn(0, 4)]
        a.layer(p, a.e(0f, 0.35f), 24f) { p.kicker(r.kicker, ink) }
        when (r.look) {
            Play.Look.BIG -> big(p, r, ink, a)
            Play.Look.GAUGE -> gauge(p, r, ink, a)
            Play.Look.QUOTE -> quote(p, r, ink, a)
            Play.Look.QUAD -> quad(p, r, ink, a)
            Play.Look.TAROT -> tarot(p, r, ink, a)
            Play.Look.PAIR -> pair(p, r, ink, a)
            Play.Look.NOOK -> nook(p, r, ink, a)
            Play.Look.LINES -> lines(p, r, ink, a)
            Play.Look.BARS -> bars(p, r, ink, a)
            Play.Look.VIBES -> vibes(p, r, ink, a)
            Play.Look.COVERS -> covers(p, r, ink, a)
            Play.Look.ROWS -> { head(p, r, a); rows(p, r.rows, p.box(foot(p, r, a)), a, 0.5f) }
        }
        a.layer(p, a.e(END - 0.45f, 0.4f), 14f) { p.mark() }
        return p.bmp
    }

    /** The reveal as frames, for a video ([QuoteVideo.encode]). */
    class Frames(private val context: Context, private val r: Play.Result, private val look: ShareCards.Look, size: ShareCards.Size) : QuoteVideo.Frames {
        override val w = size.w
        override val h = size.h
        override val duration = VIDEO
        private val sz = size
        private val covers = HashMap<String, Bitmap?>()
        private var buf: Bitmap? = null
        override fun draw(cv: Canvas, t: Float) {
            val b = draw(context, r, look, sz, t, buf, covers)
            buf = b
            cv.drawBitmap(b, 0f, 0f, null)
        }
    }

    fun video(context: Context, r: Play.Result, look: ShareCards.Look, size: ShareCards.Size, progress: (Float) -> Unit): File =
        QuoteVideo.encode(context, Frames(context, r, look, size), progress)

    // ---- time ----

    /** A moment of the reveal, with its curves. */
    class A(val sec: Float) {
        val settled get() = sec >= END
        /** 0–1 through [start]…[start]+[dur], plain. */
        fun p(start: Float, dur: Float) = MotionRules.phase(sec, start, dur)
        /** Decelerated (entrances). */
        fun e(start: Float, dur: Float) = if (settled) 1f else MotionRules.decel(p(start, dur))
        /** On a spring ([bounce] 0.3 a small overshoot). */
        fun s(start: Float, dur: Float, bounce: Float = 0.3f) = if (settled) 1f else MotionRules.spring(p(start, dur), bounce)

        /** Draws [block] faded to [f] and moved by (1−f)×[dy] (and [dx]); nothing at 0, straight at 1. */
        inline fun layer(p: ShareCards.Pad, f: Float, dy: Float = 0f, dx: Float = 0f, block: () -> Unit) {
            if (f <= 0.001f) return
            if (f >= 0.999f) { block(); return }
            val c = p.cv.saveLayerAlpha(0f, 0f, p.w.toFloat(), p.h.toFloat(), (255 * f).roundToInt())
            p.cv.translate((1 - f) * dx, (1 - f) * dy)
            block()
            p.cv.restoreToCount(c)
        }
    }

    /**
     * A number's digits on their way to [final] (Shelf's slot wobble): far off at first, swinging
     * past it and back, settling at [f] = 1. Words around the number stay as they are.
     */
    fun wobble(final: String, f: Float): String {
        if (f >= 1f) return final
        val m = Regex("[\\d,]+").find(final) ?: return final
        val n = m.value.replace(",", "").toLongOrNull() ?: return final
        val swing = (1 - f).pow(1.6f) * sin(f * 19f + 0.7f) * (n * 0.9 + 12)
        val v = (n * M.decel(f) + swing).roundToInt().coerceAtLeast(0)
        val shown = if (m.value.contains(',')) String.format(java.util.Locale.getDefault(), "%,d", v) else v.toString()
        return final.replaceRange(m.range, shown)
    }

    /** A fraction (a gauge) on its way to [g]: sweeps past and back like the number. */
    private fun wobbleFrac(g: Float, f: Float): Float {
        if (f >= 1f) return g
        return (g * M.decel(f) + (1 - f).pow(1.5f) * sin(f * 15f + 1.2f) * 0.45f).coerceIn(0f, 1f)
    }

    // ---- shared pieces ----

    private fun head(p: ShareCards.Pad, r: Play.Result, a: A) {
        val y0 = p.y
        a.layer(p, a.e(0.12f, 0.5f), 40f) { p.title(r.headline, lines = 3) }
        if (p.y == y0) p.title(r.headline, lines = 3, color = 0) // keep the cursor right while hidden
        r.sub?.let { t -> val y1 = p.y; a.layer(p, a.e(0.3f, 0.5f), 24f) { p.words(t) }; if (p.y == y1) p.words(t, color = 0) }
        p.y += 10f
    }

    /** The quote (if any) at the foot; returns where the content above must stop. */
    private fun foot(p: ShareCards.Pad, r: Play.Result, a: A, quote: Boolean = true): Float {
        val q = r.quote?.takeIf { quote } ?: return r.note?.let { n -> var top = p.bottom; a.layer(p, a.e(1.6f, 0.5f), 20f) { top = p.foot(n) }; if (top == p.bottom) p.foot(n, color = 0) else top } ?: p.bottom
        val t = if (q.length > 200) q.take(198).substringBeforeLast(' ') + "…" else q
        val lay = Ink.layout("“$t”", p.tp(p.f.loraItalic, if (p.sq) 30f else 36f, p.look.fg), (p.w - 2 * p.m - 30f).toInt(), 1.2f, if (p.tall) 5 else 3)
        val top = p.bottom - lay.height
        val f = a.e(1.5f, 0.6f)
        // The bar draws down, then the words fade up beside it.
        p.cv.drawRect(p.m, top, p.m + 8f, top + lay.height * a.e(1.4f, 0.4f), p.paint(p.look.pink))
        a.layer(p, f, 16f) { Ink.text(p.cv, lay, p.m + 30f, top) }
        return top - 30f
    }

    private fun rows(p: ShareCards.Pad, rows: List<Play.Row>, box: RectF, a: A, start: Float) {
        if (rows.isEmpty()) return
        val l = p.look
        val withBooks = rows.any { it.book != null }
        val rowH = min(if (withBooks) (if (p.tall) 170f else 130f) else (if (p.tall) 96f else 78f), box.height() / rows.size)
        rows.forEachIndexed { i, row ->
            val top = box.top + i * rowH
            val f = a.e(start + M.cascade(i, rows.size, 1.1f, 0.45f), 0.45f)
            a.layer(p, f, 0f, 90f) {
                var x = box.left
                row.book?.let { b -> val ch = rowH - 18f; p.book(b, RectF(x, top + 6f, x + ch / 1.5f, top + 6f + ch), 6f); x += ch / 1.5f + 24f }
                val fs = min(36f, rowH * 0.32f)
                val vw = if (row.value.isNotEmpty()) min(p.tp(p.f.interBold, fs, 0).measureText(row.value), box.width() * 0.45f) else 0f
                val base = top + rowH / 2 + fs * 0.35f
                Ink.line(p.cv, row.label, x, base, p.f.inter, fs, l.dim, box.right - x - vw - 24f)
                if (row.value.isNotEmpty()) Ink.line(p.cv, wobble(row.value, a.p(start + 0.2f + i * 0.08f, 0.9f)), box.right, base, p.f.interBold, fs, l.fg, vw + 2f, Paint.Align.RIGHT)
                if (i < rows.size - 1) p.cv.drawLine(box.left, top + rowH, box.left + box.width() * f, top + rowH, p.paint(l.faint, 2f))
            }
        }
    }

    // ---- the looks ----

    private fun big(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        r.big?.let { b ->
            // The number pops on a spring while its digits spin to the answer.
            val s = a.s(0.2f, 0.7f, 0.35f)
            val y0 = p.y
            a.layer(p, min(1f, s * 1.4f), 30f) { p.big(wobble(b, a.p(0.2f, 1.3f)), color = ink) }
            if (p.y == y0) p.big(b, color = 0)
        }
        val y0 = p.y
        a.layer(p, a.e(0.5f, 0.5f), 30f) { p.title(r.headline, start = if (p.sq) 56f else 66f, lines = 2, face = p.f.lora) }
        if (p.y == y0) p.title(r.headline, start = if (p.sq) 56f else 66f, lines = 2, face = p.f.lora, color = 0)
        r.sub?.let { t -> val y1 = p.y; a.layer(p, a.e(0.65f, 0.5f), 20f) { p.words(t) }; if (p.y == y1) p.words(t, color = 0) }
        val stop = foot(p, r, a)
        val box = p.box(stop)
        box.top += 16f
        if (r.books.isNotEmpty() && r.rows.isEmpty()) stripe(p, r.books, box, a, 0.8f) else rows(p, r.rows, box, a, 0.8f)
    }

    private fun stripe(p: ShareCards.Pad, books: List<Book>, box: RectF, a: A, start: Float) {
        val n = books.size.coerceAtMost(4)
        val ch = min(box.height(), (box.width() - (n - 1) * 20f) / n * 1.5f)
        val cw = ch / 1.5f
        val x0 = box.centerX() - (n * cw + (n - 1) * 20f) / 2
        books.take(n).forEachIndexed { i, b ->
            val f = a.s(start + i * 0.12f, 0.7f, 0.35f)
            a.layer(p, min(1f, f * 1.5f), -120f) { p.book(b, RectF(x0 + i * (cw + 20f), box.top, x0 + i * (cw + 20f) + cw, box.top + ch), 8f) }
        }
    }

    private fun gauge(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        val stop = foot(p, r, a)
        val rowsH = if (r.rows.isEmpty()) 0f else min(stop - p.y - 300f, r.rows.size * (if (r.rows.any { it.book != null }) 150f else 90f))
        val dialTop = p.y + 20f
        val rad = min((p.w - 2 * p.m) / 2f, (stop - rowsH - dialTop - 260f) * 0.9f).coerceAtLeast(120f)
        val cx = p.w / 2f; val cy = dialTop + rad
        val arc = RectF(cx - rad + 30f, cy - rad + 30f, cx + rad - 30f, cy + rad - 30f)
        val target = (r.gauge ?: 0f).coerceIn(0f, 1f)
        val f = a.p(0.25f, 1.5f)
        val g = wobbleFrac(target, f)
        // The track draws itself first, then the fill sweeps past the answer and back.
        p.cv.drawArc(arc, 180f, 180f * a.e(0f, 0.5f), false, p.paint(l.faint, rad * 0.2f).apply { strokeCap = Paint.Cap.BUTT })
        if (g > 0f) {
            p.cv.drawArc(RectF(arc).apply { offset(7f, 7f) }, 180f, 180f * g, false, p.paint(Ink.alpha(l.inks[(r.ink + 2) % 5], 150), rad * 0.2f).apply { strokeCap = Paint.Cap.BUTT })
            p.cv.drawArc(arc, 180f, 180f * g, false, p.paint(ink, rad * 0.2f).apply { strokeCap = Paint.Cap.BUTT })
        }
        val ang = Math.toRadians(180.0 + 180.0 * g)
        val dot = rad - 30f
        val pop = a.s(0.2f, 0.5f, 0.5f)
        p.cv.drawCircle(cx + dot * cos(ang).toFloat(), cy + dot * sin(ang).toFloat(), rad * 0.13f * pop, p.paint(l.fg))
        r.big?.let { b ->
            // The number reads what the dial shows until it lands.
            val shown = if (f >= 1f) b else b.replace(Regex("\\d+"), "${(g * 100).roundToInt()}")
            Ink.bigNumber(p.cv, shown, cx - p.tp(p.f.interBold, rad * 0.42f, 0).measureText(shown) / 2, cy - rad * 0.05f, rad * 0.42f, rad * 1.4f, l.fg, p.f.interBold)
        }
        r.ends?.let { (a0, a1) ->
            a.layer(p, a.e(0.4f, 0.4f)) {
                val t = p.tp(p.f.mono, 26f, l.dim)
                p.cv.drawText(a0.uppercase(), arc.left - 10f, cy + 50f, t)
                p.cv.drawText(a1.uppercase(), arc.right + 10f - t.measureText(a1.uppercase()), cy + 50f, t)
            }
        }
        p.y = cy + 90f
        val y0 = p.y
        a.layer(p, a.e(1.5f, 0.5f), 30f) { p.title(r.headline, lines = 2, align = Layout.Alignment.ALIGN_CENTER) }
        if (p.y == y0) p.title(r.headline, lines = 2, align = Layout.Alignment.ALIGN_CENTER, color = 0)
        r.sub?.let { t -> val y1 = p.y; a.layer(p, a.e(1.65f, 0.5f), 20f) { p.words(t, align = Layout.Alignment.ALIGN_CENTER) }; if (p.y == y1) p.words(t, align = Layout.Alignment.ALIGN_CENTER, color = 0) }
        rows(p, r.rows, p.box(stop), a, 1.8f)
    }

    private fun quote(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        val q = r.quote ?: ""
        val qs = a.s(0.1f, 0.6f, 0.5f)
        p.cv.save(); p.cv.scale(qs, qs, p.m + 60f, p.y + 120f)
        p.cv.drawText("“", p.m - 10f, p.y + (if (p.sq) 170f else 230f), p.tp(p.f.loraBold, if (p.sq) 240f else 320f, ink))
        p.cv.restore()
        p.y += if (p.sq) 150f else 200f
        val coverH = if (r.books.isNotEmpty()) (if (p.sq) 150f else 220f) else 0f
        val room = p.bottom - p.y - coverH - 120f
        val lay = Ink.fit(q, p.tp(p.f.lora, if (p.sq) 64f else 76f, l.fg), (p.w - 2 * p.m).toInt(), room.toInt(), if (p.sq) 64f else 76f, 30f, 1.22f)
        // The words come in line by line, like being read.
        val shown = lay.height * a.p(0.4f, 1.5f)
        p.cv.save(); p.cv.clipRect(0f, p.y, p.w.toFloat(), p.y + if (a.settled) lay.height.toFloat() else shown)
        Ink.text(p.cv, lay, p.m, p.y)
        p.cv.restore()
        p.y += lay.height + 50f
        val bx = p.m
        val y = p.y
        a.layer(p, a.e(1.8f, 0.5f), 30f) {
            r.books.firstOrNull()?.let { b -> p.book(b, RectF(bx, y, bx + coverH / 1.5f, y + coverH), 8f) }
            val tx = bx + (if (coverH > 0) coverH / 1.5f + 30f else 0f)
            Ink.line(p.cv, r.headline, tx, y + 46f, p.f.loraBold, 40f, l.fg, p.w - p.m - tx)
            r.sub?.let { Ink.line(p.cv, it, tx, y + 96f, p.f.inter, 32f, l.dim, p.w - p.m - tx) }
        }
    }

    private fun quad(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        head(p, r, a)
        val box = p.box()
        val side = min(box.width(), box.height() - 60f)
        val q = RectF(box.centerX() - side / 2, box.top + 30f, box.centerX() + side / 2, box.top + 30f + side)
        val cols = intArrayOf(l.inks[3], l.inks[2], l.inks[1], l.inks[4])
        for (i in 0 until 4) {
            val f = a.e(0.3f + i * 0.08f, 0.4f)
            val rr = RectF(if (i % 2 == 0) q.left else q.centerX(), if (i < 2) q.top else q.centerY(), if (i % 2 == 0) q.centerX() else q.right, if (i < 2) q.centerY() else q.bottom)
            p.cv.drawRect(rr, p.paint(Ink.alpha(cols[i], (70 * f).roundToInt())))
        }
        // The axes draw out from the middle.
        val ax = p.paint(Ink.alpha(l.fg, 160), 3f)
        val ex = a.e(0.4f, 0.5f)
        p.cv.drawLine(q.centerX() - side / 2 * ex, q.centerY(), q.centerX() + side / 2 * ex, q.centerY(), ax)
        p.cv.drawLine(q.centerX(), q.centerY() - side / 2 * ex, q.centerX(), q.centerY() + side / 2 * ex, ax)
        val lab = p.tp(p.f.mono, 26f, l.fg)
        val ax0 = r.axes
        if (ax0.size == 4) a.layer(p, a.e(0.6f, 0.4f)) {
            p.cv.drawText(ax0[2].uppercase(), q.centerX() - lab.measureText(ax0[2].uppercase()) / 2, q.top - 10f, lab)
            p.cv.drawText(ax0[3].uppercase(), q.centerX() - lab.measureText(ax0[3].uppercase()) / 2, q.bottom + 34f, lab)
            p.cv.save(); p.cv.rotate(-90f, q.left + 30f, q.centerY()); p.cv.drawText(ax0[0].uppercase(), q.left + 30f - lab.measureText(ax0[0].uppercase()) / 2, q.centerY() + 10f, lab); p.cv.restore()
            p.cv.save(); p.cv.rotate(90f, q.right - 30f, q.centerY()); p.cv.drawText(ax0[1].uppercase(), q.right - 30f - lab.measureText(ax0[1].uppercase()) / 2, q.centerY() + 10f, lab); p.cv.restore()
        }
        val cw = side * 0.08f
        val books = r.points.filter { it.third != null }
        // Each book flies from the middle to its place; you land last, with a bounce.
        books.forEachIndexed { i, (x, y, b) ->
            val f = a.s(0.8f + M.cascade(i, books.size, 1.0f, 0.5f), 0.6f, 0.25f)
            if (f <= 0f) return@forEachIndexed
            val px = q.centerX() + (q.left + 40f + (side - 80f) * x - q.centerX()) * f
            val py = q.centerY() + (q.top + 40f + (side - 80f) * y - q.centerY()) * f
            p.book(b!!, RectF(px - cw / 2, py - cw * 0.75f, px + cw / 2, py + cw * 0.75f), 4f)
        }
        r.points.lastOrNull { it.third == null }?.let { (x, y, _) ->
            val f = a.s(1.9f, 0.6f, 0.55f)
            if (f > 0f) {
                val px = q.left + 40f + (side - 80f) * x; val py = q.top + 40f + (side - 80f) * y
                val rad = side * 0.06f * f
                p.cv.drawCircle(px + 6f, py + 6f, rad, p.paint(Ink.alpha(l.blue, 150)))
                p.cv.drawCircle(px, py, rad, p.paint(ink))
                p.cv.drawText("YOU", px, py + side * 0.02f * f, p.tp(p.f.interBold, side * 0.04f * f, l.onInk).apply { textAlign = Paint.Align.CENTER })
            }
        }
    }

    private val ARCANA_ORDER = listOf("The Fool", "The Magician", "The High Priestess", "The Empress", "The Emperor", "The Hierophant", "The Lovers", "The Chariot", "Strength", "The Hermit", "Wheel of Fortune", "Justice", "The Hanged Man", "Death", "Temperance", "The Devil", "The Tower", "The Star", "The Moon", "The Sun", "Judgement", "The World")
    private val ROMAN = listOf("0", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI", "XII", "XIII", "XIV", "XV", "XVI", "XVII", "XVIII", "XIX", "XX", "XXI")

    private fun tarot(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        val y0 = p.y
        a.layer(p, a.e(0.1f, 0.5f), 40f) { p.title(r.headline, lines = 3) }
        if (p.y == y0) p.title(r.headline, lines = 3, color = 0)
        val box = p.box()
        val gap = 24f
        val cw = (box.width() - 2 * gap) / 3
        val ch = min(cw * 1.7f, box.height() * (if (p.tall) 0.5f else 0.62f))
        r.cards.forEachIndexed { i, c ->
            val x = box.left + i * (cw + gap)
            a.layer(p, a.e(0.3f, 0.3f)) { p.cv.drawText(c.slot, x + cw / 2, box.top + 26f, p.tp(p.f.mono, 24f, l.dim).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.12f }) }
            val card = RectF(x, box.top + 44f, x + cw, box.top + 44f + ch)
            // Dealt face down, then turned over one by one.
            val deal = a.s(0.25f + i * 0.12f, 0.5f, 0.3f)
            if (deal <= 0f) return@forEachIndexed
            val flip = a.p(0.9f + i * 0.4f, 0.45f)
            val sx = abs(cos(flip * Math.PI).toFloat()).coerceAtLeast(0.02f)
            p.cv.save()
            p.cv.translate(0f, (1 - deal) * -300f)
            p.cv.scale(sx, 1f, card.centerX(), card.centerY())
            p.cv.drawRoundRect(RectF(card).apply { offset(8f, 10f) }, 12f, 12f, p.paint(0x50000000))
            if (flip < 0.5f) {
                p.cv.drawRoundRect(card, 12f, 12f, p.paint(l.inks[(i * 2 + r.ink + 4) % 5]))
                val inner = RectF(card).apply { inset(16f, 16f) }
                p.cv.drawRoundRect(inner, 8f, 8f, p.paint(l.onInk, 3f))
                p.cv.drawText("✦", card.centerX(), card.centerY() + 30f, p.tp(p.f.inter, cw * 0.35f, l.onInk).apply { textAlign = Paint.Align.CENTER })
            } else {
                p.cv.drawRoundRect(card, 12f, 12f, p.paint(l.slip))
                p.cv.drawRoundRect(RectF(card).apply { inset(10f, 10f) }, 8f, 8f, p.paint(l.inks[(i * 2 + r.ink) % 5], 4f))
                val idx = ARCANA_ORDER.indexOf(c.name)
                p.cv.drawText(ROMAN.getOrElse(idx) { "" }, card.centerX(), card.top + 50f, p.tp(p.f.loraBold, 32f, l.slipInk).apply { textAlign = Paint.Align.CENTER })
                p.book(c.book, RectF(card.left + 24f, card.top + 70f, card.right - 24f, card.bottom - 70f), 4f)
                Ink.line(p.cv, c.name.uppercase(), card.centerX(), card.bottom - 26f, p.f.interBold, min(26f, cw * 0.09f), l.slipInk, cw - 30f, Paint.Align.CENTER)
            }
            p.cv.restore()
        }
        var y = box.top + 44f + ch + 50f
        r.cards.forEachIndexed { i, c ->
            if (y > p.bottom - 60f) return@forEachIndexed
            val lay = Ink.layout(c.line, p.tp(p.f.inter, if (p.sq) 26f else 30f, l.dim), (p.w - 2 * p.m).toInt(), 1.2f, 2)
            val yy = y
            a.layer(p, a.e(1.3f + i * 0.4f, 0.5f), 24f) {
                Ink.line(p.cv, c.name, p.m, yy, p.f.loraBold, 36f, l.fg, p.w * 0.45f)
                Ink.line(p.cv, c.words.uppercase(), p.w - p.m, yy, p.f.mono, 22f, l.dim, p.w * 0.4f, Paint.Align.RIGHT)
                Ink.text(p.cv, lay, p.m, yy + 14f)
            }
            y += lay.height + 70f
        }
    }

    private fun pair(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        val stop = foot(p, r, a)
        val heroH = min((stop - p.y) * (if (p.sq) 0.5f else 0.55f), 760f)
        val cw = heroH / 1.5f
        val cy = p.y + 20f
        fun hero(b: Book, rr: RectF, rot: Float, from: Float, start: Float) {
            val f = a.s(start, 0.8f, 0.3f)
            if (f <= 0f) return
            p.cv.save(); p.cv.translate((1 - f) * from, 0f); p.cv.rotate(rot * f, rr.centerX(), rr.centerY())
            p.cv.drawRoundRect(RectF(rr).apply { offset(10f, 14f) }, 12f, 12f, p.paint(0x50000000)); p.book(b, rr, 12f)
            p.cv.restore()
        }
        if (r.books.size >= 2) {
            hero(r.books[0], RectF(p.w / 2f - cw * 0.95f, cy + 30f, p.w / 2f - cw * 0.95f + cw, cy + 30f + heroH), -6f, -p.w * 0.9f, 0.2f)
            hero(r.books[1], RectF(p.w / 2f - cw * 0.05f, cy, p.w / 2f - cw * 0.05f + cw, cy + heroH), 5f, p.w * 0.9f, 0.4f)
            r.big?.let { t ->
                val f = a.s(1.0f, 0.6f, 0.55f)
                if (f > 0f) {
                    val rad = heroH * 0.13f * f
                    val cxx = p.w / 2f; val cyy = cy + heroH * 0.55f
                    p.cv.drawCircle(cxx + 6f, cyy + 6f, rad, p.paint(Ink.alpha(l.blue, 160)))
                    p.cv.drawCircle(cxx, cyy, rad, p.paint(ink))
                    p.cv.drawText(wobble(t, a.p(1.0f, 1.0f)), cxx, cyy + rad * 0.2f, p.tp(p.f.interBold, rad * 0.62f, l.onInk).apply { textAlign = Paint.Align.CENTER })
                }
            }
        } else r.books.firstOrNull()?.let { b ->
            hero(b, RectF(p.w / 2f - cw / 2, cy, p.w / 2f + cw / 2, cy + heroH), -3f, 0f, 0.15f)
        }
        p.y = cy + heroH + 60f
        val y0 = p.y
        a.layer(p, a.e(1.2f, 0.5f), 30f) { p.title(r.headline, lines = 3, align = Layout.Alignment.ALIGN_CENTER, start = if (p.sq) 56f else 70f) }
        if (p.y == y0) p.title(r.headline, lines = 3, align = Layout.Alignment.ALIGN_CENTER, start = if (p.sq) 56f else 70f, color = 0)
        r.sub?.let { t -> val y1 = p.y; a.layer(p, a.e(1.35f, 0.5f), 20f) { p.words(t, align = Layout.Alignment.ALIGN_CENTER) }; if (p.y == y1) p.words(t, align = Layout.Alignment.ALIGN_CENTER, color = 0) }
        val box = p.box(stop)
        var x = box.left; var y = box.top + 10f
        val chipP = p.tp(p.f.interBold, 28f, l.onInk)
        r.rows.forEachIndexed { i, row ->
            val t = if (row.value.isNotEmpty()) "${row.label}: ${row.value}" else row.label
            val w = chipP.measureText(t) + 44f
            if (x + w > box.right) { x = box.left; y += 70f }
            if (y + 56f > box.bottom) return@forEachIndexed
            val f = a.s(1.5f + i * 0.1f, 0.5f, 0.45f)
            if (f > 0f) {
                p.cv.save(); p.cv.scale(f, f, x + w / 2, y + 28f)
                p.cv.drawRoundRect(RectF(x, y, x + w, y + 56f), 28f, 28f, p.paint(l.inks[(i + r.ink + 1) % 5]))
                p.cv.drawText(t, x + 22f, y + 38f, chipP)
                p.cv.restore()
            }
            x += w + 14f
        }
    }

    private fun covers(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        head(p, r, a)
        val box = p.box(foot(p, r, a))
        val books = r.books
        if (books.isEmpty()) return
        var best = 1; var bestW = 0f
        for (cols in 1..5) {
            val rowsN = (books.size + cols - 1) / cols
            val cw = min((box.width() - (cols - 1) * 22f) / cols, ((box.height() - (rowsN - 1) * 22f) / rowsN) / 1.5f)
            if (cw > bestW) { bestW = cw; best = cols }
        }
        val cw = bestW; val chh = cw * 1.5f
        val rowsN = (books.size + best - 1) / best
        val y0 = box.top + (box.height() - (rowsN * chh + (rowsN - 1) * 22f)) / 2
        books.forEachIndexed { i, b ->
            val row = i / best; val col = i % best
            val inRow = if (row == rowsN - 1) books.size - row * best else best
            val x = box.centerX() - (inRow * cw + (inRow - 1) * 22f) / 2 + col * (cw + 22f)
            val rr = RectF(x, y0 + row * (chh + 22f), x + cw, y0 + row * (chh + 22f) + chh)
            // Each cover is dropped onto the table: falls in, lands with a little bounce, settles at its tilt.
            val f = a.s(0.55f + M.cascade(i, books.size, 1.3f, 0.6f), 0.7f, 0.35f)
            if (f <= 0f) return@forEachIndexed
            val tilt = ((abs(b.document.hashCode()) % 7) - 3) * 0.8f
            p.cv.save()
            p.cv.translate(0f, (1 - f) * -260f)
            p.cv.rotate(tilt + (1 - f) * (if (i % 2 == 0) -14f else 14f), rr.centerX(), rr.centerY())
            p.cv.drawRoundRect(RectF(rr).apply { offset(8f, 10f) }, 10f, 10f, p.paint(0x40000000))
            p.book(b, rr, 10f)
            p.cv.restore()
            if (r.ranked) {
                val g = a.s(0.9f + i * 0.15f, 0.5f, 0.55f)
                if (g > 0f) {
                    val rad = cw * 0.16f * g
                    p.cv.drawCircle(rr.left + cw * 0.1f, rr.top + cw * 0.1f, rad, p.paint(l.inks[i % 5]))
                    p.cv.drawText("${i + 1}", rr.left + cw * 0.1f, rr.top + cw * 0.1f + rad * 0.35f, p.tp(p.f.interBold, rad, l.onInk).apply { textAlign = Paint.Align.CENTER })
                }
            }
        }
        if (ink == 0) return
    }

    private fun lines(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        head(p, r, a)
        val box = p.box()
        val n = r.rows.size.coerceAtLeast(1)
        val slot = min(box.height() / n, if (p.tall) 300f else 220f)
        val y0 = box.top + (box.height() - slot * n) / 3
        r.rows.forEachIndexed { i, row ->
            val top = y0 + i * slot
            val dot = min(56f, slot * 0.4f)
            // One line at a time, like being told.
            val start = 0.5f + i * (1.6f / n)
            val pop = a.s(start, 0.5f, 0.55f)
            if (pop > 0f) {
                p.cv.save(); p.cv.scale(pop, pop, box.left + dot / 2, top + dot / 2)
                p.cv.drawCircle(box.left + dot / 2 + 5f, top + dot / 2 + 5f, dot / 2, p.paint(Ink.alpha(l.inks[(i + 3) % 5], 150)))
                p.cv.drawCircle(box.left + dot / 2, top + dot / 2, dot / 2, p.paint(l.inks[(i + r.ink) % 5]))
                p.cv.drawText("${i + 1}", box.left + dot / 2, top + dot * 0.68f, p.tp(p.f.interBold, dot * 0.5f, l.onInk).apply { textAlign = Paint.Align.CENTER })
                p.cv.restore()
            }
            a.layer(p, a.e(start + 0.1f, 0.5f), 0f, 60f) {
                val lay = Ink.fit(row.label, p.tp(p.f.lora, if (p.sq) 34f else 40f, l.fg), (box.width() - dot - 30f).toInt(), (slot - 24f).toInt(), if (p.sq) 34f else 40f, 20f, 1.18f)
                Ink.text(p.cv, lay, box.left + dot + 30f, top)
            }
        }
        if (ink == 0) return
    }

    private fun bars(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        head(p, r, a)
        val stop = foot(p, r, a)
        val box = p.box(stop)
        if (r.rows.isEmpty()) return
        val vertical = r.rows.all { it.label.length <= 3 }
        if (vertical) {
            val n = r.rows.size
            val gap = 18f
            val bw = (box.width() - gap * (n - 1)) / n
            val area = box.height() - 70f
            r.rows.forEachIndexed { i, row ->
                val g = a.s(0.6f + i * 0.1f, 0.7f, 0.3f)
                val bh = max(8f, area * (row.frac ?: 0f) * g)
                val x = box.left + i * (bw + gap)
                val rr = RectF(x, box.top + area - bh, x + bw, box.top + area)
                if ((row.frac ?: 0f) > 0f) p.riso(rr, ink, l.inks[(r.ink + 2) % 5], 10f) else p.cv.drawRoundRect(rr, 6f, 6f, p.paint(l.faint))
                p.cv.drawText(row.label, rr.centerX(), box.top + area + 44f, p.tp(p.f.mono, 28f, l.dim).apply { textAlign = Paint.Align.CENTER })
                if ((row.frac ?: 0f) > 0f && g > 0.5f) p.cv.drawText(wobble(row.value, a.p(0.6f + i * 0.1f, 0.9f)), rr.centerX(), rr.top - 12f, p.tp(p.f.interBold, 26f, l.fg).apply { textAlign = Paint.Align.CENTER })
            }
        } else {
            val rowH = min(if (p.tall) 130f else 100f, box.height() / r.rows.size)
            r.rows.forEachIndexed { i, row ->
                val top = box.top + i * rowH
                val fs = min(32f, rowH * 0.3f)
                val start = 0.55f + M.cascade(i, r.rows.size, 1.0f, 0.5f)
                val g = a.s(start, 0.8f, 0.25f)
                a.layer(p, a.e(start, 0.3f)) {
                    Ink.line(p.cv, row.label, box.left, top + fs, p.f.inter, fs, l.dim, box.width() * 0.7f)
                    Ink.line(p.cv, wobble(row.value, a.p(start, 0.9f)), box.right, top + fs, p.f.interBold, fs, l.fg, box.width() * 0.28f, Paint.Align.RIGHT)
                    val bar = RectF(box.left, top + fs + 16f, box.right, top + fs + 16f + rowH * 0.22f)
                    p.cv.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, p.paint(l.faint))
                    val c = if (row.ink >= 0) l.inks[row.ink] else if (i == 0) ink else l.inks[(i + 1) % 5]
                    p.cv.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * ((row.frac ?: 0f) * g).coerceIn(0.02f, 1.05f), bar.bottom), bar.height() / 2, bar.height() / 2, p.paint(c))
                }
            }
        }
    }

    private fun vibes(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        head(p, r, a)
        val box = p.box()
        val n = r.rows.size
        val gap = 14f
        val cw = (box.width() - gap * (n - 1)) / n
        val ch = min(box.height() - 60f, cw * 3.2f)
        r.rows.forEachIndexed { i, row ->
            val x = box.left + i * (cw + gap)
            val rr = RectF(x, box.top + 50f, x + cw, box.top + 50f + ch)
            p.cv.drawText(row.label.uppercase(), rr.centerX(), box.top + 30f, p.tp(p.f.mono, 24f, l.dim).apply { textAlign = Paint.Align.CENTER })
            if (row.value.isEmpty()) { p.cv.drawRoundRect(rr, 14f, 14f, p.paint(l.faint, 3f)); return@forEachIndexed }
            // Each day grows up from the floor on a spring.
            val g = a.s(0.6f + i * 0.12f, 0.7f, 0.35f)
            if (g <= 0f) return@forEachIndexed
            p.cv.save(); p.cv.scale(1f, g, rr.centerX(), rr.bottom)
            p.riso(rr, l.inks[row.ink.coerceAtLeast(0)], l.inks[(row.ink.coerceAtLeast(0) + 2) % 5], 14f)
            p.cv.restore()
            a.layer(p, a.e(0.9f + i * 0.12f, 0.4f)) {
                p.cv.save(); p.cv.rotate(-90f, rr.centerX(), rr.centerY())
                Ink.line(p.cv, row.value.uppercase(), rr.centerX(), rr.centerY() + cw * 0.14f, p.f.interBold, min(cw * 0.42f, 44f), l.onInk, ch - 30f, Paint.Align.CENTER, spacing = 0.08f)
                p.cv.restore()
            }
        }
        if (ink == 0) return
    }

    /** A room: a wall with a window, shelves your books drop onto, a lamp that comes on, a chair. */
    private fun nook(p: ShareCards.Pad, r: Play.Result, ink: Int, a: A) {
        val l = p.look
        head(p, r, a)
        val box = p.box()
        val wall = if (l.dark) 0xFF24161D.toInt() else 0xFFE8E2D2.toInt()
        val floorC = if (l.dark) 0xFF3A2620.toInt() else 0xFFC9A77E.toInt()
        val room = RectF(box)
        a.layer(p, a.e(0.2f, 0.5f), 30f) {
            p.cv.drawRoundRect(room, 20f, 20f, p.paint(wall))
        }
        if (a.sec < 0.2f) return
        val floorY = room.bottom - room.height() * 0.18f
        p.cv.drawRect(room.left, floorY, room.right, room.bottom - 20f, p.paint(floorC)); p.cv.drawRoundRect(RectF(room.left, room.bottom - 40f, room.right, room.bottom), 20f, 20f, p.paint(floorC))
        val win = RectF(room.right - room.width() * 0.32f, room.top + 40f, room.right - 40f, room.top + 40f + room.height() * 0.22f)
        p.cv.drawRect(win, p.paint(0).apply { shader = LinearGradient(0f, win.top, 0f, win.bottom, if (l.dark) 0xFF1D2550.toInt() else 0xFF9FC6E8.toInt(), if (l.dark) 0xFF4A2B5C.toInt() else 0xFFF6D9A8.toInt(), Shader.TileMode.CLAMP) })
        // The moon rises in the window.
        if (l.dark) p.cv.drawCircle(win.right - win.width() * 0.28f, win.top + win.height() * (0.7f - 0.38f * a.e(0.3f, 1.6f)), win.height() * 0.13f, p.paint(0xFFF5EAD8.toInt()))
        val frame = p.paint(if (l.dark) 0xFF6B4A3A.toInt() else 0xFF8A6A50.toInt(), 10f)
        p.cv.drawRect(win, frame); p.cv.drawLine(win.centerX(), win.top, win.centerX(), win.bottom, frame); p.cv.drawLine(win.left, win.centerY(), win.right, win.centerY(), frame)
        val shelfW = room.width() - 80f
        val shelves = 3
        val shelfTop = win.bottom + 40f
        val shelfBottom = floorY - 260f
        val shelfH = ((shelfBottom - shelfTop) / shelves).coerceAtLeast(80f)
        val wood = p.paint(if (l.dark) 0xFF7A5238.toInt() else 0xFF9B7352.toInt())
        // First where everything goes, so the books can drop in one after another.
        data class Item(val x: Float, val base: Float, val kind: Int, val book: Book?, val w: Float, val h: Float)
        val items = ArrayList<Item>()
        var bi = 0; var deco = 0
        for (sIdx in 0 until shelves) {
            val base = shelfTop + (sIdx + 1) * shelfH
            val right = if (base - shelfH < win.bottom) win.left - 30f else room.left + 40f + shelfW
            p.cv.drawRect(room.left + 40f, base, right, base + 14f, wood)
            var x = room.left + 50f
            val limit = right - 20f
            while (x < limit - 40f) {
                if (bi < r.books.size) {
                    val b = r.books[bi]
                    val h = shelfH * (0.62f + (abs(b.document.hashCode()) % 30) / 100f)
                    if (bi % 5 == 2 && x + h / 1.5f < limit) { items += Item(x, base, 0, b, h / 1.5f, h); x += h / 1.5f + 8f }
                    else { val w = 20f + ((b.pageCount ?: 300) / 30f).coerceIn(0f, 26f); items += Item(x, base, 1, b, w, h); x += w + 3f }
                    bi++
                } else {
                    x += 30f
                    if (x > limit - 90f) break
                    val k = 2 + deco++ % 3
                    items += Item(x, base, k, null, 0f, 0f)
                    x += when (k) { 2 -> 80f; 3 -> 140f; else -> 60f }
                }
            }
        }
        items.forEachIndexed { i, it ->
            val f = a.s(0.45f + M.cascade(i, items.size, 1.5f, 0.5f), 0.5f, 0.3f)
            if (f <= 0f) return@forEachIndexed
            p.cv.save(); p.cv.translate(0f, (1 - f) * -220f)
            val x = it.x; val base = it.base
            when (it.kind) {
                0 -> p.book(it.book!!, RectF(x, base - it.h, x + it.w, base), 4f)
                1 -> {
                    val c = p.cover(it.book!!)?.let { b -> Ink.coverColor(b) } ?: l.inks[i % 5]
                    p.cv.drawRoundRect(RectF(x, base - it.h, x + it.w, base), 3f, 3f, p.paint(c))
                    p.cv.drawRect(x + 4f, base - it.h + 16f, x + it.w - 4f, base - it.h + 22f, p.paint(Ink.alpha(0xFFFFFFFF.toInt(), 120)))
                }
                2 -> {
                    p.cv.drawRoundRect(RectF(x, base - 50f, x + 54f, base), 6f, 6f, p.paint(l.red))
                    for (k in 0 until 5) p.cv.drawOval(RectF(x - 10f + k * 14f, base - 110f + (k % 2) * 16f, x + 20f + k * 14f, base - 50f), p.paint(Ink.alpha(l.teal, 230)))
                }
                3 -> for (k in 0 until 3) p.cv.drawRoundRect(RectF(x + k * 4f, base - 22f * (k + 1), x + 120f - k * 6f, base - 22f * k - 2f), 3f, 3f, p.paint(l.inks[(k + 1) % 5]))
                else -> {
                    p.cv.drawRect(x, base - 60f, x + 26f, base, p.paint(l.slip))
                    val flick = 1f + 0.12f * sin(a.sec * 11f + i)
                    p.cv.drawCircle(x + 13f, base - 74f, 22f * flick, p.paint(Ink.alpha(l.amber, 60)))
                    p.cv.drawOval(RectF(x + 6f, base - 88f, x + 20f, base - 62f), p.paint(l.amber))
                }
            }
            p.cv.restore()
        }
        val lx = room.left + 90f
        val lh = 200f
        p.cv.drawLine(lx, floorY, lx, floorY - lh, p.paint(l.dim, 6f))
        val shade = Path().apply { moveTo(lx - 50f, floorY - lh); lineTo(lx + 50f, floorY - lh); lineTo(lx + 30f, floorY - lh - 60f); lineTo(lx - 30f, floorY - lh - 60f); close() }
        // The lamp comes on last.
        val on = a.e(1.9f, 0.4f)
        if (on > 0f) p.cv.drawCircle(lx, floorY - lh + 20f, 120f, p.paint(Ink.alpha(l.amber, (40 * on).roundToInt())))
        p.cv.drawPath(shade, p.paint(if (on > 0.5f) l.amber else l.dim))
        val cx = room.centerX() + 40f
        val chairF = a.s(0.35f, 0.6f, 0.35f)
        p.cv.save(); p.cv.scale(1f, chairF.coerceAtLeast(0.01f), cx, floorY + 20f)
        p.cv.drawRoundRect(RectF(cx - 140f, floorY - 150f, cx + 140f, floorY + 10f), 40f, 40f, p.paint(ink))
        p.cv.drawRoundRect(RectF(cx - 170f, floorY - 90f, cx - 110f, floorY + 20f), 24f, 24f, p.paint(Ink.shade(ink, 0.8f)))
        p.cv.drawRoundRect(RectF(cx + 110f, floorY - 90f, cx + 170f, floorY + 20f), 24f, 24f, p.paint(Ink.shade(ink, 0.8f)))
        p.cv.restore()
    }
}
