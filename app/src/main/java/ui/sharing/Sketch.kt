package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import io.github.prithirajn.readync.ui.Ambience.Theme
import io.github.prithirajn.readync.ui.Geo.TAU
import io.github.prithirajn.readync.ui.Geo.cyc
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A sketchbook behind a moving quote, in the app's own look: its dark paper with the dot grid, and
 * doodles drawn by hand in its five spot inks (softened to pastels on the dark paper). Each doodle's
 * fill is printed a little off its outline, as riso prints are; its line wobbles a few times a second
 * ("boils"), as hand-drawn animation does; it draws itself in at the start and rubs itself out at the
 * end. What's drawn suits the book (moons and crowns for fantasy, rockets and planets for science
 * fiction, bats and ghosts for horror, hearts and flowers for romance, leaves and suns for nature,
 * keys and magnifiers for mysteries, bolts and gears for dystopias, books and cups otherwise), mixed
 * with sparkles, squiggles and confetti; marker swipes go behind, washi tape holds the page down.
 * Laid out from the book's title, so each book gets its own page. Everything loops.
 */
class Sketch(
    private val theme: Theme,
    inks: List<Int>,
    /** The cover's liveliest colour, used as one more ink. */
    coverInk: Int,
    private val dark: Boolean,
    private val w: Int,
    private val h: Int,
    seed: Long,
    /** Where nothing may be drawn: the words, the book. */
    private val keepOut: List<RectF>,
    /** The page, which doodles may overlap at its edges only. */
    private val page: RectF?,
) {
    private val rnd = java.util.Random(seed)
    private val cream = 0xFFFFF4E6.toInt()
    private val paper = if (dark) 0xFF0E0509.toInt() else 0xFFF2F1E6.toInt()
    /** The inks as they print on this paper: softened towards cream on the dark paper (pastels). */
    private val pens: List<Int> = (inks + coverInk).map { if (dark) Ambience.mix(it, cream, 0.22f) else it }
    private val line = if (dark) cream else 0xFF1E1A16.toInt()

    // =====================================================================
    // Doodles: strokes in a square from −1 to 1, made from a few rules each
    // =====================================================================

    /** One line of a doodle: its points, whether it closes into a shape, and whether that shape is filled. */
    class Stroke(val pts: FloatArray, val closed: Boolean, val fill: Boolean, val heavy: Float = 1f)
    class Doodle(val strokes: List<Stroke>)

    private fun ring(n: Int, r: (Float) -> Float, turns: Float = 1f, start: Float = -TAU / 4): FloatArray =
        FloatArray(n * 2).also { for (i in 0 until n) { val a = start + turns * TAU * i / n; val rr = r(i.toFloat() / n); it[i * 2] = cos(a) * rr; it[i * 2 + 1] = sin(a) * rr } }
    private fun pts(vararg v: Float) = v
    private fun circle(cx: Float, cy: Float, r: Float, n: Int = 18) = FloatArray(n * 2).also { for (i in 0 until n) { val a = TAU * i / n; it[i * 2] = cx + cos(a) * r; it[i * 2 + 1] = cy + sin(a) * r } }
    private fun wave(n: Int, amp: Float, waves: Float, y0: Float = 0f) = FloatArray(n * 2).also { for (i in 0 until n) { val x = -1f + 2f * i / (n - 1); it[i * 2] = x; it[i * 2 + 1] = y0 + amp * sin(waves * Math.PI.toFloat() * x) } }

    internal fun make(kind: String): Doodle = when (kind) {
        "star" -> Doodle(listOf(Stroke(ring(10, { if ((it * 10).roundToInt() % 2 == 0) 1f else 0.45f }), true, true)))
        "sparkle" -> Doodle(listOf(Stroke(FloatArray(32).also { for (i in 0 until 16) { val a = TAU * i / 16 - TAU / 4; val k = abs(cos(a * 2)).pow(6); val r = 0.18f + 0.82f * k; it[i * 2] = cos(a) * r; it[i * 2 + 1] = sin(a) * r } }, true, true)))
        "heart" -> Doodle(listOf(Stroke(FloatArray(48).also { for (i in 0 until 24) { val t = TAU * i / 24; it[i * 2] = 16 * sin(t).pow(3) / 17f; it[i * 2 + 1] = -(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) / 17f + 0.1f } }, true, true)))
        "scribble" -> Doodle(listOf(Stroke(ring(30, { 0.85f + 0.12f * sin(it * 9f) }, turns = 1.3f), false, false)))
        "spiral" -> Doodle(listOf(Stroke(ring(34, { 0.12f + 0.88f * it }, turns = 2.4f), false, false)))
        "squiggle" -> Doodle(listOf(Stroke(wave(16, 0.32f, 3f), false, false, 1.2f)))
        "zigzag" -> Doodle(listOf(Stroke(pts(-1f, 0.3f, -0.6f, -0.3f, -0.2f, 0.3f, 0.2f, -0.3f, 0.6f, 0.3f, 1f, -0.3f), false, false, 1.2f)))
        "swoosh" -> Doodle(listOf(Stroke(pts(-1f, 0.2f, -0.4f, 0.35f, 0.3f, 0.2f, 0.8f, -0.1f, 0.6f, -0.35f, 0.35f, -0.1f, 0.7f, 0.15f, 1f, 0.05f), false, false, 1.2f)))
        "moon" -> Doodle(listOf(Stroke(FloatArray(44).also {
            for (i in 0 until 12) { val a = -TAU * 0.36f + TAU * 0.72f * i / 11; it[i * 2] = cos(a); it[i * 2 + 1] = sin(a) }
            for (i in 0 until 10) { val a = TAU * 0.3f - TAU * 0.6f * i / 9; it[24 + i * 2] = 0.45f + cos(a) * 0.72f; it[25 + i * 2] = sin(a) * 0.8f }
        }, true, true)))
        "crown" -> Doodle(listOf(Stroke(pts(-0.9f, 0.6f, -1f, -0.5f, -0.5f, 0f, 0f, -0.8f, 0.5f, 0f, 1f, -0.5f, 0.9f, 0.6f), true, true), Stroke(circle(0f, -0.95f, 0.12f, 8), true, true), Stroke(pts(-0.8f, 0.3f, 0.8f, 0.3f), false, false, 0.7f)))
        "flower" -> Doodle((0 until 5).map { k -> val a = TAU * k / 5; Stroke(FloatArray(20).also { for (i in 0 until 10) { val t = TAU * i / 10; val px = 0.55f + 0.42f * cos(t); val py = 0.26f * sin(t); it[i * 2] = px * cos(a) - py * sin(a); it[i * 2 + 1] = px * sin(a) + py * cos(a) } }, true, true) } + Stroke(circle(0f, 0f, 0.22f, 10), true, true))
        "leaf" -> Doodle(listOf(Stroke(FloatArray(28).also { for (i in 0 until 14) { val t = TAU * i / 14; it[i * 2] = cos(t) * 0.95f; it[i * 2 + 1] = sin(t) * 0.42f * (1 - 0.3f * cos(t)) } }, true, true), Stroke(pts(-1.1f, 0.1f, -0.5f, 0f, 0.8f, 0f), false, false, 0.8f)))
        "cloud" -> Doodle(listOf(Stroke(FloatArray(48).also { for (i in 0 until 24) { val t = TAU * i / 24; val bump = 1f + 0.18f * abs(sin(t * 3f)); it[i * 2] = cos(t) * bump; it[i * 2 + 1] = sin(t) * bump * 0.55f } }, true, true)))
        "sun" -> Doodle(listOf(Stroke(circle(0f, 0f, 0.5f, 16), true, true)) + (0 until 8).map { k -> val a = TAU * k / 8; Stroke(pts(cos(a) * 0.68f, sin(a) * 0.68f, cos(a) * 1f, sin(a) * 1f), false, false) })
        "drop" -> Doodle(listOf(Stroke(FloatArray(32).also { for (i in 0 until 16) { val t = TAU * i / 16; val r = 0.62f; it[i * 2] = sin(t) * r * (1 - cos(t)) * 0.75f; it[i * 2 + 1] = 0.3f - cos(t) * 0.7f } }, true, true)))
        "bolt" -> Doodle(listOf(Stroke(pts(0.2f, -1f, -0.55f, 0.1f, -0.05f, 0.1f, -0.3f, 1f, 0.55f, -0.2f, 0.05f, -0.2f, 0.35f, -1f), true, true)))
        "planet" -> Doodle(listOf(Stroke(circle(0f, 0f, 0.55f, 16), true, true), Stroke(FloatArray(36).also { for (i in 0 until 18) { val t = TAU * i / 17; val x = cos(t) * 1.05f; val y = sin(t) * 0.28f; it[i * 2] = x * 0.94f - y * 0.34f; it[i * 2 + 1] = x * 0.34f + y * 0.94f } }, false, false)))
        "rocket" -> Doodle(listOf(Stroke(pts(0f, -1f, 0.32f, -0.5f, 0.32f, 0.45f, -0.32f, 0.45f, -0.32f, -0.5f), true, true), Stroke(circle(0f, -0.25f, 0.14f, 10), true, false),
            Stroke(pts(0.32f, 0.1f, 0.6f, 0.55f, 0.32f, 0.45f), true, true), Stroke(pts(-0.32f, 0.1f, -0.6f, 0.55f, -0.32f, 0.45f), true, true), Stroke(pts(-0.18f, 0.55f, -0.08f, 0.9f, 0f, 0.65f, 0.08f, 1f, 0.18f, 0.55f), false, false, 0.8f)))
        "bat" -> Doodle(listOf(Stroke(pts(0f, -0.25f, 0.25f, -0.45f, 0.45f, -0.2f, 1f, -0.5f, 0.85f, 0.05f, 0.62f, -0.05f, 0.5f, 0.25f, 0.28f, 0.1f, 0.12f, 0.35f, 0f, 0.2f, -0.12f, 0.35f, -0.28f, 0.1f, -0.5f, 0.25f, -0.62f, -0.05f, -0.85f, 0.05f, -1f, -0.5f, -0.45f, -0.2f, -0.25f, -0.45f), true, true)))
        "ghost" -> Doodle(listOf(Stroke(FloatArray(40).also {
            for (i in 0 until 12) { val a = TAU / 2 + TAU / 2 * i / 11; it[i * 2] = cos(a) * 0.65f; it[i * 2 + 1] = -0.2f + sin(a) * 0.75f }
            val xs = floatArrayOf(0.65f, 0.45f, 0.22f, 0f, -0.22f, -0.45f, -0.65f, -0.65f); val ys = floatArrayOf(0.9f, 0.7f, 0.9f, 0.7f, 0.9f, 0.7f, 0.9f, 0.2f)
            for (i in 0 until 8) { it[24 + i * 2] = xs[i]; it[25 + i * 2] = ys[i] }
        }, true, true), Stroke(circle(-0.22f, -0.2f, 0.09f, 8), true, false), Stroke(circle(0.22f, -0.2f, 0.09f, 8), true, false)))
        "book" -> Doodle(listOf(Stroke(pts(0f, -0.45f, -0.5f, -0.65f, -1f, -0.5f, -1f, 0.55f, -0.5f, 0.4f, 0f, 0.6f), true, true), Stroke(pts(0f, -0.45f, 0.5f, -0.65f, 1f, -0.5f, 1f, 0.55f, 0.5f, 0.4f, 0f, 0.6f), true, true),
            Stroke(pts(-0.8f, -0.25f, -0.25f, -0.2f), false, false, 0.6f), Stroke(pts(-0.8f, 0.05f, -0.25f, 0.1f), false, false, 0.6f), Stroke(pts(0.25f, -0.2f, 0.8f, -0.25f), false, false, 0.6f)))
        "bookmark" -> Doodle(listOf(Stroke(pts(-0.4f, -1f, 0.4f, -1f, 0.4f, 1f, 0f, 0.6f, -0.4f, 1f), true, true)))
        "quote" -> Doodle(listOf(Stroke(circle(-0.4f, -0.2f, 0.28f, 10), true, true), Stroke(pts(-0.14f, -0.15f, -0.3f, 0.45f, -0.62f, 0.7f), false, false), Stroke(circle(0.4f, -0.2f, 0.28f, 10), true, true), Stroke(pts(0.66f, -0.15f, 0.5f, 0.45f, 0.18f, 0.7f), false, false)))
        "cup" -> Doodle(listOf(Stroke(pts(-0.6f, -0.2f, 0.45f, -0.2f, 0.35f, 0.75f, -0.5f, 0.75f), true, true), Stroke(pts(0.42f, -0.05f, 0.75f, 0f, 0.78f, 0.3f, 0.4f, 0.45f), false, false),
            Stroke(pts(-0.25f, -0.4f, -0.15f, -0.6f, -0.3f, -0.8f, -0.2f, -1f), false, false, 0.7f), Stroke(pts(0.1f, -0.4f, 0.2f, -0.6f, 0.05f, -0.8f, 0.15f, -1f), false, false, 0.7f)))
        "key" -> Doodle(listOf(Stroke(circle(-0.6f, 0f, 0.32f, 14), true, false), Stroke(pts(-0.28f, 0f, 1f, 0f), false, false), Stroke(pts(0.65f, 0f, 0.65f, 0.3f), false, false), Stroke(pts(0.9f, 0f, 0.9f, 0.35f), false, false)))
        "magnifier" -> Doodle(listOf(Stroke(circle(-0.2f, -0.2f, 0.55f, 18), true, true), Stroke(pts(0.2f, 0.2f, 0.85f, 0.85f), false, false, 1.6f)))
        "gear" -> Doodle(listOf(Stroke(ring(32, { if (((it * 32).roundToInt() / 2) % 2 == 0) 1f else 0.74f }), true, true), Stroke(circle(0f, 0f, 0.3f, 12), true, false)))
        "mushroom" -> Doodle(listOf(Stroke(FloatArray(28).also { for (i in 0 until 13) { val a = TAU / 2 + TAU / 2 * i / 12; it[i * 2] = cos(a); it[i * 2 + 1] = 0.05f + sin(a) * 0.75f }; it[26] = -1f; it[27] = 0.05f }, true, true),
            Stroke(pts(-0.3f, 0.05f, -0.35f, 0.9f, 0.35f, 0.9f, 0.3f, 0.05f), false, false), Stroke(circle(-0.4f, -0.3f, 0.13f, 8), true, false), Stroke(circle(0.3f, -0.45f, 0.1f, 8), true, false)))
        "dots" -> Doodle((0 until 4).map { Stroke(circle(-0.7f + it * 0.47f, (if (it % 2 == 0) -0.1f else 0.15f), 0.14f, 8), true, true) })
        else -> make("sparkle")
    }

    private val motifs: List<String> = when (theme) {
        Theme.EMBERS -> listOf("moon", "crown", "star", "mushroom", "sparkle", "spiral")
        Theme.STARS -> listOf("planet", "rocket", "star", "sparkle", "spiral", "moon")
        Theme.MIST -> listOf("bat", "ghost", "moon", "spiral", "drop", "star")
        Theme.ASH -> listOf("bolt", "gear", "zigzag", "drop", "scribble", "star")
        Theme.RAIN -> listOf("magnifier", "key", "drop", "cup", "swoosh", "star")
        Theme.PETALS -> listOf("heart", "flower", "sparkle", "heart", "flower", "dots")
        Theme.LEAVES -> listOf("leaf", "flower", "cloud", "sun", "drop", "leaf")
        else -> listOf("book", "bookmark", "quote", "cup", "heart", "star")
    }
    private val fillers = listOf("sparkle", "squiggle", "dots", "star", "swoosh", "scribble", "sparkle", "zigzag")

    // =====================================================================
    // Laying the page out
    // =====================================================================

    private class Item(
        val d: Doodle, val x: Float, val y: Float, val size: Float, val rot: Float, val fillInk: Int, val lineInk: Int,
        val order: Float, val ph: Float, val sway: Float, val seed: Int,
    )

    private fun free(x: Float, y: Float, r: Float, placed: List<Item>): Boolean {
        if (x - r < -r * 0.3f || x + r > w + r * 0.3f || y - r < 30f || y + r > h - 20f) return false
        for (k in keepOut) if (x + r * 0.7f > k.left && x - r * 0.7f < k.right && y + r * 0.7f > k.top && y - r * 0.7f < k.bottom) return false
        page?.let { p ->
            // Over the page's edge is fine (a sticker on its corner); well inside it isn't.
            val inset = RectF(p); inset.inset(r * 0.9f + 30f, r * 0.9f + 30f)
            if (inset.contains(x, y)) return false
        }
        for (o in placed) { val dx = o.x - x; val dy = o.y - y; if (dx * dx + dy * dy < (0.85f * (o.size + r)).pow(2)) return false }
        return true
    }

    private val items: List<Item> = run {
        val out = ArrayList<Item>()
        val want = listOf(motifs.shuffled(rnd).take(6), fillers.shuffled(rnd).take(7), motifs.shuffled(rnd).take(3)).flatten()
        for ((i, kind) in want.withIndex()) {
            val big = i < 6
            for (tries in 0 until 300) {
                val r = (if (big) 70f else 38f) + rnd.nextFloat() * (if (big) 55f else 30f)
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                if (!free(x, y, r, out)) continue
                val fi = rnd.nextInt(pens.size); var li = rnd.nextInt(pens.size); if (li == fi) li = (li + 2) % pens.size
                out += Item(make(kind), x, y, r, (rnd.nextFloat() - 0.5f) * 0.6f, pens[fi], if (rnd.nextFloat() < 0.45f) line else pens[li],
                    0f, rnd.nextFloat() * TAU, 3f + rnd.nextFloat() * 5f, rnd.nextInt())
                break
            }
        }
        // They draw in from the top of the frame down, as a hand would work down the page.
        out.sortedBy { it.y + it.x * 0.2f }
    }

    /** Confetti: dots, dashes and little crosses. */
    private class Bit(val x: Float, val y: Float, val kind: Int, val size: Float, val ink: Int, val ph: Float, val rot: Float)
    private val bits: List<Bit> = run {
        val out = ArrayList<Bit>()
        repeat(80) {
            if (out.size >= 46) return@repeat
            val x = rnd.nextFloat() * w; val y = 40f + rnd.nextFloat() * (h - 80f)
            if (keepOut.any { it.contains(x, y) } || page?.contains(x, y) == true) return@repeat
            out += Bit(x, y, rnd.nextInt(3), 5f + rnd.nextFloat() * 7f, pens[rnd.nextInt(pens.size)], rnd.nextFloat() * TAU, rnd.nextFloat() * 180f)
        }
        out
    }

    /** Broad marker swipes behind everything. */
    private class Swipe(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val bend: Float, val width: Float, val ink: Int)
    private val swipes: List<Swipe> = List(2) { i ->
        val y = when (i) { 0 -> h * (0.06f + rnd.nextFloat() * 0.1f); else -> h * (0.88f + rnd.nextFloat() * 0.05f) }
        val left = rnd.nextBoolean()
        Swipe(if (left) -40f else w * 0.45f, y + (rnd.nextFloat() - 0.5f) * 60f, if (left) w * 0.55f else w + 40f, y + (rnd.nextFloat() - 0.5f) * 80f, (rnd.nextFloat() - 0.5f) * 90f,
            56f + rnd.nextFloat() * 30f, pens[(i * 2 + rnd.nextInt(pens.size)) % pens.size])
    }

    // =====================================================================
    // Paper
    // =====================================================================

    /** The paper, made once: the app's dark (or light) page, two soft washes of ink and the dot grid. */
    fun paintPaper(cv: Canvas) {
        cv.drawColor(paper)
        val r = java.util.Random(rnd.nextLong())
        for (k in 0 until 3) {
            val c = pens[r.nextInt(pens.size)]; val x = w * r.nextFloat(); val y = h * r.nextFloat(); val rad = w * (0.6f + r.nextFloat() * 0.4f)
            cv.drawCircle(x, y, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(x, y, rad, Ambience.alpha(c, if (dark) 46 else 38), Ambience.alpha(c, 0), Shader.TileMode.CLAMP) })
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ambience.alpha(if (dark) cream else 0xFF1E1A16.toInt(), if (dark) 22 else 26) }
        var y = 11f
        while (y < h) { var x = 11f; while (x < w) { cv.drawCircle(x, y, 1.7f, dot); x += 22f }; y += 22f }
        // Paper tooth: a fine speckle.
        val speck = Paint()
        repeat(w * h / 260) { speck.color = if (r.nextBoolean()) 0x0CFFFFFF else 0x10000000; val px = r.nextFloat() * w; val py = r.nextFloat() * h; cv.drawRect(px, py, px + 2f, py + 2f, speck) }
    }

    // =====================================================================
    // Drawing
    // =====================================================================

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val part = Path()
    private val measure = PathMeasure()

    /** A small random nudge that stays the same within one "boil" frame (8 a second, a whole number a loop). */
    private fun jit(boil: Int, i: Int, j: Int): Float {
        var x = boil * 73856093 xor i * 19349663 xor j * 83492791
        x = (x xor (x ushr 13)) * 1274126177; x = x xor (x ushr 16)
        return ((x and 0xFFFF) / 65535f) - 0.5f
    }

    /** A smooth line through the points, each nudged by hand, scaled and placed. */
    private fun build(p: FloatArray, closed: Boolean, cx: Float, cy: Float, size: Float, rot: Float, boil: Int, seed: Int, wob: Float, dx: Float = 0f, dy: Float = 0f): Path {
        path.rewind()
        val n = p.size / 2
        val c = cos(rot); val s = sin(rot)
        fun px(i: Int): Float { val k = (i % n + n) % n; val x = p[k * 2] + jit(boil, seed, k * 2) * wob; val y = p[k * 2 + 1] + jit(boil, seed, k * 2 + 1) * wob; return cx + dx + (x * c - y * s) * size }
        fun py(i: Int): Float { val k = (i % n + n) % n; val x = p[k * 2] + jit(boil, seed, k * 2) * wob; val y = p[k * 2 + 1] + jit(boil, seed, k * 2 + 1) * wob; return cy + dy + (x * s + y * c) * size }
        if (n == 2) { path.moveTo(px(0), py(0)); path.lineTo(px(1), py(1)); return path }
        if (closed) {
            path.moveTo((px(0) + px(1)) / 2, (py(0) + py(1)) / 2)
            for (i in 1..n) path.quadTo(px(i), py(i), (px(i) + px(i + 1)) / 2, (py(i) + py(i + 1)) / 2)
            path.close()
        } else {
            path.moveTo(px(0), py(0))
            for (i in 1 until n - 1) path.quadTo(px(i), py(i), (px(i) + px(i + 1)) / 2, (py(i) + py(i + 1)) / 2)
            path.lineTo(px(n - 1), py(n - 1))
        }
        return path
    }

    /** The part of [src] from its start to [k] of its length. */
    private fun partOf(src: Path, k: Float): Path {
        if (k >= 0.999f) return src
        part.rewind(); measure.setPath(src, false)
        measure.getSegment(0f, measure.length * k, part, true)
        return part
    }

    /**
     * Everything at [t] of a [d]-second video. [inEnd] is when the doodles should all be drawn
     * in, [outStart]/[outFor] when they're rubbed out (in reverse), so the loop starts and ends on bare paper.
     */
    fun draw(cv: Canvas, t: Float, d: Float, inEnd: Float, outStart: Float, outFor: Float) {
        val boils = max(1, (d * 8f).roundToInt())
        val boil = (floor(t / d * boils).toInt()) % boils
        val wob = 0.05f
        // Marker swipes first, broad and see-through, drawn across early.
        for ((i, s) in swipes.withIndex()) {
            val k = MotionRules.decel(MotionRules.phase(t, 0.1f + i * 0.18f, 0.7f)) * (1f - MotionRules.accel(MotionRules.phase(t, outStart + 0.35f, outFor)))
            if (k <= 0.01f) continue
            val mx = (s.x0 + s.x1) / 2; val my = (s.y0 + s.y1) / 2 + s.bend
            path.rewind(); path.moveTo(s.x0, s.y0); path.quadTo(mx + jit(boil, i, 1) * 10f, my + jit(boil, i, 2) * 10f, s.x1, s.y1)
            // A highlighter pass: bright and see-through, its ends cut square, a second thinner pass where the pen went over again.
            stroke.strokeCap = Paint.Cap.SQUARE
            val seg = partOf(path, k)
            // On the dark paper the ink goes on nearly solid (see-through yellow on plum reads as olive).
            stroke.strokeWidth = s.width; stroke.color = Ambience.alpha(s.ink, if (dark) 215 else 110); cv.drawPath(seg, stroke)
            stroke.strokeWidth = s.width * 0.4f; stroke.color = Ambience.alpha(Ambience.mix(s.ink, cream, 0.4f), if (dark) 150 else 70); cv.save(); cv.translate(0f, -s.width * 0.16f); cv.drawPath(seg, stroke); cv.restore()
            stroke.strokeCap = Paint.Cap.ROUND
        }
        // Confetti pops in on a spring and floats.
        for ((i, b) in bits.withIndex()) {
            val start = 0.3f + (i % 12) * 0.06f
            val k = MotionRules.spring(MotionRules.phase(t, start, MotionRules.MEDIUM), 0.35f) * (1f - MotionRules.accel(MotionRules.phase(t, outStart + (i % 12) * 0.02f, outFor)))
            if (k <= 0.01f) continue
            val y = b.y + sin(cyc(t, d, 1, b.ph)) * 8f
            val r = b.size * k
            fill.color = b.ink; stroke.color = b.ink; stroke.strokeWidth = r * 0.55f
            when (b.kind) {
                0 -> cv.drawCircle(b.x, y, r * 0.6f, fill)
                1 -> { cv.save(); cv.rotate(b.rot + 20f * sin(cyc(t, d, 1, b.ph)), b.x, y); cv.drawLine(b.x - r, y, b.x + r, y, stroke); cv.restore() }
                else -> { cv.save(); cv.rotate(b.rot, b.x, y); cv.drawLine(b.x - r, y, b.x + r, y, stroke); cv.drawLine(b.x, y - r, b.x, y + r, stroke); cv.restore() }
            }
        }
        // The doodles: each draws its outline in, its fill printing in just after, off by a few pixels.
        val n = items.size
        for ((i, it) in items.withIndex()) {
            val start = 0.25f + MotionRules.cascade(i, n, max(0.6f, inEnd - 0.25f - 0.6f), 0.6f)
            val draw = MotionRules.decel(MotionRules.phase(t, start, 0.6f))
            val pop = MotionRules.spring(MotionRules.phase(t, start, 0.7f), 0.3f)
            val rub = MotionRules.accel(MotionRules.phase(t, outStart + MotionRules.cascade(n - 1 - i, n, outFor * 0.5f, outFor * 0.5f), outFor * 0.5f))
            val k = draw * (1f - rub)
            if (k <= 0.01f) continue
            val size = it.size * (0.85f + 0.15f * pop)
            val cy = it.y + sin(cyc(t, d, 1, it.ph)) * it.sway
            val rot = it.rot + 0.08f * sin(cyc(t, d, 1, it.ph + 1.3f))
            val lw = max(4f, it.size * 0.07f)
            for ((si, s) in it.d.strokes.withIndex()) {
                if (s.fill) {
                    val fk = MotionRules.decel(((k - 0.35f) / 0.65f).coerceIn(0f, 1f))
                    if (fk > 0f) {
                        fill.color = it.fillInk; fill.alpha = (235 * fk).toInt()
                        cv.drawPath(build(s.pts, true, it.x, cy, size, rot, boil, it.seed + si * 101, wob, lw * 0.9f, lw * 0.7f), fill)
                    }
                }
                stroke.color = it.lineInk; stroke.strokeWidth = lw * s.heavy
                cv.drawPath(partOf(build(s.pts, s.closed, it.x, cy, size, rot, boil, it.seed + si * 101 + 7, wob), k), stroke)
            }
        }
    }

    /** Washi tape on the page's top corners, in two of the inks, with torn ends; [a] fades it with the page. */
    fun drawTape(cv: Canvas, card: RectF, a: Float) {
        if (a <= 0.01f) return
        val tw = 190f; val th = 52f
        for ((k, corner) in listOf(card.left + 30f to -38f, card.right - 30f to 38f).withIndex()) {
            val (x, ang) = corner
            cv.save(); cv.translate(x, card.top + 8f); cv.rotate(ang + (if (k == 0) 4f else -3f))
            path.rewind()
            path.moveTo(-tw / 2, -th / 2)
            var yy = -th / 2; var zig = 0
            path.lineTo(tw / 2, -th / 2)
            while (yy < th / 2) { yy += 7f; path.lineTo(tw / 2 + (if (zig++ % 2 == 0) 5f else -2f), min(yy, th / 2)) }
            path.lineTo(-tw / 2, th / 2)
            while (yy > -th / 2) { yy -= 7f; path.lineTo(-tw / 2 + (if (zig++ % 2 == 0) -5f else 2f), max(yy, -th / 2)) }
            path.close()
            val ink = pens[(k * 2 + 1 + (items.size % 3)) % pens.size]
            fill.color = ink; fill.alpha = (205 * a).toInt()
            cv.drawPath(path, fill)
            // Its printed pattern: thin stripes.
            cv.clipPath(path)
            stroke.color = Ambience.alpha(cream, (90 * a).toInt()); stroke.strokeWidth = 6f
            var sx = -tw; while (sx < tw) { cv.drawLine(sx, th, sx + th, -th, stroke); sx += 22f }
            cv.restore()
        }
    }

    internal val count: Int get() = items.size

    companion object {
        /** The app's five spot inks on its dark paper. */
        val DARK_INKS = listOf(0xFFFF4152.toInt(), 0xFFFFB511.toInt(), 0xFF19C2B2.toInt(), 0xFFFF6FB5.toInt(), 0xFF7D96FF.toInt())
        val KINDS = listOf("star", "sparkle", "heart", "scribble", "spiral", "squiggle", "zigzag", "swoosh", "moon", "crown", "flower", "leaf", "cloud", "sun", "drop",
            "bolt", "planet", "rocket", "bat", "ghost", "book", "bookmark", "quote", "cup", "key", "magnifier", "gear", "mushroom", "dots")
    }
}
