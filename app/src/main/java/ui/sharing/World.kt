package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import io.github.prithirajn.readync.ui.Ambience.Theme
import io.github.prithirajn.readync.ui.Geo.TAU
import io.github.prithirajn.readync.ui.Geo.cyc
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The book's world behind a moving quote, made from a seed (the book's title) so every book gets its
 * own: a sky in the cover's colours, land in layers that slide past each other as the camera moves
 * (mountains and a castle, dead trees under a moon, a city at night, ruins, pine forest, soft hills),
 * fog that drifts, light shafts, solid 3D things lit from one side (crystals, rocks, a ringed planet,
 * floating shapes), and the air (embers, stars flown through, rain, ash, petals and leaves that turn
 * in 3D) with near things out of focus. Everything moves on whole cycles of the video, so it loops.
 *
 * [full] draws the sky, land and fog (the "book's world" backdrop); otherwise only what floats is
 * drawn, over another backdrop. [avoid] keeps solid things out from behind words that sit on the scene.
 */
class World(
    val theme: Theme,
    cover: Ambience.Palette,
    private val w: Int,
    private val h: Int,
    seed: Long,
    private val full: Boolean,
    private val onLight: Boolean = false,
    avoid: RectF? = null,
) {
    private val rnd = java.util.Random(seed)
    private val iseed = seed.toInt()
    private val fl = w.toFloat()                 // focal length: at depth 1, x = ±0.5 spans the width
    private val aspect = h.toFloat() / w
    private val hy = h * 0.42f                   // the horizon
    private val mix = Ambience::mix
    private val black = Color.BLACK
    private val white = Color.WHITE

    // ---- colours, all from the cover ----
    /**
     * The cover's colours made to glow: its liveliest colour (the red of a skull, the gold of a
     * title) becomes the light of the world, at full strength, and its main colour the sky's hue, so a
     * nearly black cover still gives a lit world in its own colours. A cover with no colour at all
     * takes a hue that suits the theme.
     */
    private val pal: Ambience.Palette = run {
        val hm = FloatArray(3).also { Ambience.toHsv(cover.main, it) }
        val ha = FloatArray(3).also { Ambience.toHsv(cover.accent, it) }
        val fallback = when (theme) { Theme.EMBERS -> 25f; Theme.STARS -> 210f; Theme.MIST -> 185f; Theme.ASH -> 22f; Theme.RAIN -> 38f; Theme.PETALS -> 340f; Theme.LEAVES -> 95f; else -> 260f }
        val keyIsAccent = ha[1] * ha[2] >= hm[1] * hm[2]
        val key = if (keyIsAccent) ha else hm; val other = if (keyIsAccent) hm else ha
        val keyHue = if (key[1] < 0.12f) fallback else key[0]
        val accent = Ambience.fromHsv(floatArrayOf(keyHue, max(key[1], 0.62f), max(key[2], 0.95f)))
        val mainHue = if (hm[1] >= 0.15f) hm[0] else if (other[1] >= 0.15f) other[0] else (keyHue + (if (theme == Theme.MIST) 160f else 30f)) % 360f
        val main = Ambience.fromHsv(floatArrayOf(mainHue, max(hm[1], 0.5f).coerceAtMost(0.85f), max(hm[2], 0.72f)))
        Ambience.Palette(main, accent, Ambience.fromHsv(floatArrayOf(mainHue, 0.6f, 0.07f)), Ambience.fromHsv(floatArrayOf(keyHue, 0.12f, 0.98f)))
    }
    private val soft = theme == Theme.PETALS || theme == Theme.LEAVES
    private val skyTop = mix(pal.main, black, if (soft) 0.55f else 0.86f)
    private val skyLow = mix(mix(pal.main, pal.accent, 0.45f), black, if (soft) 0.18f else 0.5f)
    private val deep = mix(pal.dark, black, 0.3f)
    private val haze = mix(mix(skyLow, pal.light, 0.18f), pal.accent, 0.1f)
    private val glowC = mix(pal.accent, white, 0.1f)
    private val base = if (onLight) mix(pal.main, black, 0.45f) else mix(pal.main, white, 0.55f)
    private val hot = if (onLight) mix(pal.accent, black, 0.3f) else mix(pal.accent, white, 0.35f)

    // ---- the camera ----
    private var camX = 0f; private var camY = 0f; private var camZ = 0f
    private val pt = FloatArray(2)
    private fun project(x: Float, y: Float, z: Float): Float {
        val zc = z - camZ
        if (zc < 0.15f) return -1f
        pt[0] = w / 2f + (x - camX) * fl / zc
        pt[1] = h / 2f + (y - camY) * fl / zc
        return zc
    }

    // ---- soft dots, made once and tinted, for glows and out-of-focus things ----
    private val sprite: Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ALPHA_8).also {
        Canvas(it).drawCircle(32f, 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(32f, 32f, 32f, intArrayOf(0xFFFFFFFF.toInt(), 0x66FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        })
    }
    private val disc: Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ALPHA_8).also {
        Canvas(it).drawCircle(32f, 32f, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(32f, 32f, 31f, intArrayOf(0x55FFFFFF, 0x99FFFFFF.toInt(), 0x00FFFFFF), floatArrayOf(0f, 0.9f, 1f), Shader.TileMode.CLAMP)
        })
    }
    private val tints = HashMap<Int, Paint>()
    private fun tint(c: Int): Paint = tints.getOrPut(c or 0xFF000000.toInt()) {
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = PorterDuffColorFilter(c or 0xFF000000.toInt(), PorterDuff.Mode.SRC_IN) }
    }
    private val dst = RectF()
    private fun glow(cv: Canvas, x: Float, y: Float, r: Float, c: Int, a: Float, bmp: Bitmap = sprite) {
        if (a <= 0.004f || r < 0.5f) return
        val p = tint(c); p.alpha = (255 * a.coerceIn(0f, 1f)).toInt()
        dst.set(x - r, y - r, x + r, y + r); cv.drawBitmap(bmp, null, dst, p)
    }

    // =====================================================================
    // Solid things
    // =====================================================================

    private enum class Look { GEM, SOLID, ROCK, DARK }
    private class Obj(
        val mesh: Geo.Mesh, val x: Float, val y: Float, val z: Float, val size: Float,
        val a0: FloatArray, val k: IntArray, val bob: Float, val bobK: Int, val ph: Float, val color: Int, val look: Look,
    )

    private val objs: List<Obj> = run {
        val out = ArrayList<Obj>()
        fun place(count: Int, zMin: Float, zMax: Float, yMin: Float, yMax: Float, make: (Int) -> Pair<Geo.Mesh, Look>, size: () -> Float, color: (Int) -> Int) {
            repeat(count) { i ->
                var x = 0f; var y = 0f; var z = 0f
                for (tries in 0 until 24) {
                    z = zMin + rnd.nextFloat() * (zMax - zMin)
                    // To the sides more than the middle, where the book and page sit.
                    val side = if (rnd.nextBoolean()) -1f else 1f
                    x = side * (0.16f + rnd.nextFloat() * 0.34f) * z
                    y = (yMin + rnd.nextFloat() * (yMax - yMin)) * 0.5f * z * aspect
                    val sx = w / 2f + x * fl / z; val sy = h / 2f + y * fl / z
                    if (avoid == null || !avoid.contains(sx, sy)) break
                }
                val (m, look) = make(i)
                fun spin() = (if (rnd.nextBoolean()) 1 else -1) * (if (rnd.nextFloat() < 0.75f) 1 else 2)
                out += Obj(m, x, y, z, size(), floatArrayOf(rnd.nextFloat() * TAU, rnd.nextFloat() * TAU, rnd.nextFloat() * TAU),
                    intArrayOf(spin(), spin(), if (rnd.nextBoolean()) 0 else spin()), 0.06f + rnd.nextFloat() * 0.12f, 1 + rnd.nextInt(2), rnd.nextFloat() * TAU, color(i), look)
            }
        }
        when (theme) {
            Theme.EMBERS -> place(6, 3.5f, 10f, -0.95f, 0.35f, { Geo.crystal(rnd) to Look.GEM }, { 0.35f + rnd.nextFloat() * 0.45f }) { if (it % 3 == 0) pal.main else pal.accent }
            Theme.STARS -> place(5, 3f, 11f, -0.9f, 0.5f, { Geo.rock(rnd) to Look.ROCK }, { 0.25f + rnd.nextFloat() * 0.5f }) { mix(pal.main, Color.GRAY, 0.45f) }
            Theme.MIST -> place(4, 4f, 11f, -0.85f, 0.1f, { Geo.crystal(rnd) to Look.DARK }, { 0.45f + rnd.nextFloat() * 0.4f }) { if (it % 2 == 0) mix(pal.main, pal.accent, 0.4f) else pal.accent }
            Theme.ASH -> place(5, 3f, 10f, -0.9f, 0.4f, { (if (it % 2 == 0) Geo.block(rnd) else Geo.rock(rnd, 0.35f)) to Look.ROCK }, { 0.2f + rnd.nextFloat() * 0.35f }) { mix(pal.main, Color.GRAY, 0.55f) }
            Theme.DUST -> place(8, 3f, 11f, -0.95f, 0.75f, {
                when (it % 4) { 0 -> Geo.icosahedron(); 1 -> Geo.octahedron(); 2 -> Geo.crystal(rnd); else -> Geo.subdivide(Geo.icosahedron()) } to (if (it % 4 == 2) Look.GEM else Look.SOLID)
            }, { 0.25f + rnd.nextFloat() * 0.45f }) { if (it % 2 == 0) pal.main else pal.accent }
            else -> Unit
        }
        out
    }

    // A pool of faces, filled each frame and drawn far to near.
    private class Face { val xs = FloatArray(3); val ys = FloatArray(3); var depth = 0f; var color = 0; var edge = 0 }
    private val faces = ArrayList<Face>()
    private var used = 0
    private val rot = FloatArray(9)
    private val tv = FloatArray(3 * 64 * 3)
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    // Light from above, a little left and in front.
    private val lx = -0.45f; private val ly = -0.75f; private val lz = -0.48f

    private fun drawObjects(cv: Canvas, t: Float, d: Float, alpha: Float) {
        used = 0
        for (o in objs) {
            Geo.rotation(o.a0[0] + cyc(t, d, o.k[0]), o.a0[1] + cyc(t, d, o.k[1]), o.a0[2] + cyc(t, d, o.k[2]), rot)
            val ox = o.x; val oy = o.y + sin(cyc(t, d, o.bobK, o.ph)) * o.bob; val oz = o.z
            val m = o.mesh
            val nv = m.verts
            val buf = if (nv * 3 <= tv.size) tv else FloatArray(nv * 3)
            for (i in 0 until nv) {
                val x = m.v[i * 3] * o.size; val y = m.v[i * 3 + 1] * o.size; val z = m.v[i * 3 + 2] * o.size
                buf[i * 3] = ox + rot[0] * x + rot[1] * y + rot[2] * z
                buf[i * 3 + 1] = oy + rot[3] * x + rot[4] * y + rot[5] * z
                buf[i * 3 + 2] = oz + rot[6] * x + rot[7] * y + rot[8] * z
            }
            for (fi in 0 until m.faces) {
                val a = m.f[fi * 3]; val b = m.f[fi * 3 + 1]; val c = m.f[fi * 3 + 2]
                val nx0 = m.n[fi * 3]; val ny0 = m.n[fi * 3 + 1]; val nz0 = m.n[fi * 3 + 2]
                val nx = rot[0] * nx0 + rot[1] * ny0 + rot[2] * nz0
                val ny = rot[3] * nx0 + rot[4] * ny0 + rot[5] * nz0
                val nz = rot[6] * nx0 + rot[7] * ny0 + rot[8] * nz0
                val cx = (buf[a * 3] + buf[b * 3] + buf[c * 3]) / 3f
                val cy = (buf[a * 3 + 1] + buf[b * 3 + 1] + buf[c * 3 + 1]) / 3f
                val cz = (buf[a * 3 + 2] + buf[b * 3 + 2] + buf[c * 3 + 2]) / 3f
                var vx = camX - cx; var vy = camY - cy; var vz = camZ - cz
                if (nx * vx + ny * vy + nz * vz <= 0f) continue    // facing away
                val vl = sqrt(vx * vx + vy * vy + vz * vz); vx /= vl; vy /= vl; vz /= vl
                val face = if (used < faces.size) faces[used] else Face().also { faces += it }
                var ok = true
                for ((k, idx) in intArrayOf(a, b, c).withIndex()) {
                    if (project(buf[idx * 3], buf[idx * 3 + 1], buf[idx * 3 + 2]) < 0f) { ok = false; break }
                    face.xs[k] = pt[0]; face.ys[k] = pt[1]
                }
                if (!ok) continue
                used++
                face.depth = cz - camZ
                // Lit from one side, a rim of the accent where it turns away, a highlight, fog with distance.
                val lam = max(0f, -(nx * lx + ny * ly + nz * lz))
                val facing = (nx * vx + ny * vy + nz * vz).coerceIn(0f, 1f)
                val rim = (1f - facing).pow(2)
                val rx = 2 * lam * nx + lx; val ry = 2 * lam * ny + ly; val rz = 2 * lam * nz + lz
                val spec = max(0f, -(rx * vx + ry * vy + rz * vz)).pow(if (o.look == Look.GEM) 24f else 12f)
                val amb = when (o.look) { Look.DARK -> 0.32f; Look.ROCK -> 0.3f; else -> 0.34f }
                var col = mix(mix(o.color, black, 0.6f), mix(o.color, white, if (o.look == Look.GEM) 0.35f else 0.18f), amb + (1 - amb) * lam)
                col = mix(col, mix(pal.accent, white, 0.15f), rim * (if (o.look == Look.DARK) 0.7f else 0.45f))
                col = mix(col, white, spec * (if (o.look == Look.GEM) 0.85f else if (o.look == Look.ROCK) 0.2f else 0.45f))
                if (full) col = mix(col, haze, ((face.depth - 3f) / 12f).coerceIn(0f, 0.55f))
                face.color = col
                face.edge = if (o.look == Look.GEM || o.look == Look.DARK) 1 else 0
            }
        }
        val order = (0 until used).sortedByDescending { faces[it].depth }
        for (i in order) {
            val f = faces[i]
            path.rewind(); path.moveTo(f.xs[0], f.ys[0]); path.lineTo(f.xs[1], f.ys[1]); path.lineTo(f.xs[2], f.ys[2]); path.close()
            fill.color = f.color; fill.alpha = (255 * alpha).toInt(); cv.drawPath(path, fill)
            // Hairlines along the seams, so faceted things read as cut, and no gaps show between faces.
            line.strokeWidth = if (f.edge == 1) 1.6f else 1f
            line.color = if (f.edge == 1) Ambience.alpha(mix(f.color, white, 0.5f), (110 * alpha).toInt()) else Ambience.alpha(f.color, (255 * alpha).toInt())
            cv.drawPath(path, line)
        }
        // Gems catch the light now and then: a four-pointed glint at the top.
        for (o in objs) if (o.look == Look.GEM) {
            val tw = max(0f, sin(cyc(t, d, 3, o.ph * 2f))).pow(14)
            if (tw < 0.02f) continue
            Geo.rotation(o.a0[0] + cyc(t, d, o.k[0]), o.a0[1] + cyc(t, d, o.k[1]), o.a0[2] + cyc(t, d, o.k[2]), rot)
            val top = o.mesh.verts - 2
            val x = o.mesh.v[top * 3] * o.size; val y = o.mesh.v[top * 3 + 1] * o.size; val z = o.mesh.v[top * 3 + 2] * o.size
            val zc = project(o.x + rot[0] * x + rot[1] * y + rot[2] * z, o.y + sin(cyc(t, d, o.bobK, o.ph)) * o.bob + rot[3] * x + rot[4] * y + rot[5] * z, o.z + rot[6] * x + rot[7] * y + rot[8] * z)
            if (zc < 0f) continue
            val r = 0.25f * fl / zc
            glow(cv, pt[0], pt[1], r * 0.5f, white, tw * alpha)
            line.strokeWidth = 2f; line.color = Ambience.alpha(white, (200 * tw * alpha).toInt())
            cv.drawLine(pt[0] - r, pt[1], pt[0] + r, pt[1], line); cv.drawLine(pt[0], pt[1] - r, pt[0], pt[1] + r, line)
        }
    }

    // =====================================================================
    // The air
    // =====================================================================

    private enum class Kind { EMBER, STAR, DUST, RAIN, ASH, PETAL, LEAF, BOKEH }
    private class P(val kind: Kind, val x: Float, val y: Float, val z: Float, val size: Float, val ph: Float, val k: Int, val hot: Boolean, val a0: FloatArray, val spin: IntArray)

    private val ps: List<P> = run {
        val out = ArrayList<P>()
        fun add(kind: Kind, n: Int, zMin: Float, zMax: Float, size: () -> Float, kOf: () -> Int = { 1 + rnd.nextInt(2) }) = repeat(n) {
            val z = zMin + rnd.nextFloat() * (zMax - zMin)
            out += P(kind, (rnd.nextFloat() * 2 - 1) * 0.6f * z, (rnd.nextFloat() * 2 - 1) * 0.6f * z * aspect, z, size(), rnd.nextFloat() * TAU, kOf(),
                rnd.nextFloat() < 0.35f, floatArrayOf(rnd.nextFloat() * TAU, rnd.nextFloat() * TAU, rnd.nextFloat() * TAU),
                intArrayOf(1 + rnd.nextInt(2), (if (rnd.nextBoolean()) 1 else -1) * (1 + rnd.nextInt(2)), if (rnd.nextBoolean()) 1 else -1))
        }
        when (theme) {
            Theme.EMBERS -> { add(Kind.EMBER, 110, 1.2f, 12f, { 0.012f + rnd.nextFloat() * 0.02f }); add(Kind.BOKEH, 6, 1.2f, 2f, { 0.025f + rnd.nextFloat() * 0.025f }) }
            Theme.STARS -> add(Kind.STAR, 260, 0.3f, 22f, { 0.004f + rnd.nextFloat() * rnd.nextFloat() * 0.012f }, { 1 })
            Theme.MIST -> add(Kind.DUST, 45, 1.2f, 10f, { 0.006f + rnd.nextFloat() * 0.012f })
            Theme.ASH -> { add(Kind.ASH, 120, 1f, 12f, { 0.012f + rnd.nextFloat() * 0.02f }); add(Kind.EMBER, 20, 2f, 10f, { 0.008f + rnd.nextFloat() * 0.01f }) }
            Theme.RAIN -> { add(Kind.RAIN, 240, 1f, 14f, { 0.08f + rnd.nextFloat() * 0.1f }, { 3 + rnd.nextInt(3) }); add(Kind.BOKEH, 26, 6f, 16f, { 0.15f + rnd.nextFloat() * 0.25f }) }
            Theme.PETALS -> { add(Kind.PETAL, 55, 1f, 11f, { 0.04f + rnd.nextFloat() * 0.03f }); add(Kind.BOKEH, 20, 3f, 14f, { 0.12f + rnd.nextFloat() * 0.2f }) }
            Theme.LEAVES -> { add(Kind.LEAF, 42, 1f, 11f, { 0.05f + rnd.nextFloat() * 0.035f }); add(Kind.DUST, 40, 1.2f, 8f, { 0.005f + rnd.nextFloat() * 0.01f }) }
            Theme.DUST -> { add(Kind.DUST, 70, 1f, 12f, { 0.006f + rnd.nextFloat() * 0.014f }); add(Kind.BOKEH, 8, 1.2f, 2f, { 0.025f + rnd.nextFloat() * 0.03f }) }
            Theme.NONE -> Unit
        }
        out
    }

    // Outlines of the flat things, in their own plane.
    private val petalShape: FloatArray = FloatArray(20).also { for (i in 0 until 10) { val a = TAU * i / 10; val r = 0.6f + 0.4f * cos(a); it[i * 2] = cos(a) * r; it[i * 2 + 1] = sin(a) * r * 0.62f } }
    private val leafShape: FloatArray = FloatArray(24).also { for (i in 0 until 12) { val a = TAU * i / 12; it[i * 2] = cos(a); it[i * 2 + 1] = sin(a) * 0.42f * (1 - 0.35f * cos(a)) } }
    private val ashShape: FloatArray = FloatArray(10).also { for (i in 0 until 5) { val a = TAU * i / 5 + rnd.nextFloat() * 0.6f; val r = 0.6f + rnd.nextFloat() * 0.5f; it[i * 2] = cos(a) * r; it[i * 2 + 1] = sin(a) * r } }

    private fun drawFlat(cv: Canvas, shape: FloatArray, x: Float, y: Float, z: Float, size: Float, ax: Float, ay: Float, az: Float, c: Int, alpha: Float) {
        Geo.rotation(ax, ay, az, rot)
        path.rewind()
        val n = shape.size / 2
        for (i in 0 until n) {
            val px = shape[i * 2] * size; val py = shape[i * 2 + 1] * size
            if (project(x + rot[0] * px + rot[1] * py, y + rot[3] * px + rot[4] * py, z + rot[6] * px + rot[7] * py) < 0f) return
            if (i == 0) path.moveTo(pt[0], pt[1]) else path.lineTo(pt[0], pt[1])
        }
        path.close()
        val facing = abs(rot[8])   // how square on it is to us: both sides lit, the edge-on dim
        fill.color = mix(mix(c, black, 0.45f), mix(c, white, 0.2f), 0.25f + 0.75f * facing); fill.alpha = (255 * alpha).toInt()
        cv.drawPath(path, fill)
    }

    private fun drawAir(cv: Canvas, t: Float, d: Float, near: Boolean, alpha: Float) {
        for (p in ps) {
            if ((p.z < 3f) != near) continue
            val a = cyc(t, d, p.k, p.ph)
            val c = if (p.hot) hot else base
            // The span of y visible at this depth, plus some room, for things that fall and come round.
            val span = 1.25f * p.z * aspect
            fun fall(dir: Float) = Geo.wrap(p.y + span / 2 + dir * p.k * span * t / d, span) - span / 2
            when (p.kind) {
                Kind.EMBER -> {
                    val y = fall(-1f); val x = p.x + sin(a * 2) * 0.08f * p.z * 0.3f
                    val zc = project(x, y, p.z); if (zc < 0f) continue
                    val flick = 0.45f + 0.55f * (0.5f + 0.5f * sin(a * 7 + p.ph))
                    val r = p.size * fl / zc
                    glow(cv, pt[0], pt[1], r * 4f, if (p.hot) hot else mix(hot, glowC, 0.5f), 0.55f * flick * alpha)
                    glow(cv, pt[0], pt[1], r * 1.1f, mix(hot, white, 0.6f), flick * alpha)
                }
                Kind.STAR -> {
                    // Flown through: each star comes towards us and goes round once a loop.
                    val range = 22f
                    val z = 0.3f + Geo.wrap(p.z - 0.3f - range * t / d, range)
                    val zc = project(p.x * 0.6f, p.y * 0.6f, z); if (zc < 0f) continue
                    val sx = pt[0]; val sy = pt[1]
                    val fade = ((range - z) / 3f).coerceIn(0f, 1f) * (z / 1.2f).coerceIn(0f, 1f)
                    val tw = 0.6f + 0.4f * sin(cyc(t, d, 5, p.ph))
                    val r = max(1.2f, p.size * fl / zc)
                    val col = if (p.hot) hot else mix(base, white, 0.6f)
                    if (z < 4f && project(p.x * 0.6f, p.y * 0.6f, z + 0.35f) > 0f) {
                        line.strokeWidth = r; line.color = Ambience.alpha(col, (200 * fade * alpha).toInt()); line.strokeCap = Paint.Cap.ROUND
                        cv.drawLine(pt[0], pt[1], sx, sy, line); line.strokeCap = Paint.Cap.BUTT
                    } else {
                        fill.color = col; fill.alpha = (255 * fade * tw * alpha).toInt(); cv.drawCircle(sx, sy, r, fill)
                    }
                    if (r > 2.5f) glow(cv, sx, sy, r * 5f, col, 0.25f * fade * alpha)
                }
                Kind.DUST -> {
                    val x = p.x + cos(a) * 0.12f; val y = p.y + sin(a) * 0.08f
                    val zc = project(x, y, p.z); if (zc < 0f) continue
                    val r = p.size * fl / zc
                    val dof = if (zc < 2f) 3f else 1f
                    glow(cv, pt[0], pt[1], r * 2.4f * dof, c, (0.5f + 0.4f * sin(a * 2)) * alpha / dof)
                }
                Kind.BOKEH -> {
                    val x = p.x + cos(a) * 0.15f; val y = p.y + sin(a) * 0.1f
                    val zc = project(x, y, p.z); if (zc < 0f) continue
                    val col = if (theme == Theme.RAIN) (if (p.hot) pal.accent else mix(pal.light, pal.accent, 0.3f)) else c
                    glow(cv, pt[0], pt[1], p.size * fl / zc, col, (0.18f + 0.1f * sin(a * 2)) * alpha, disc)
                }
                Kind.RAIN -> {
                    val y = fall(1f); val x = p.x + y * 0.06f
                    val zc = project(x, y, p.z); if (zc < 0f) continue
                    val x1 = pt[0]; val y1 = pt[1]
                    if (project(x - p.size * 0.06f, y - p.size, p.z) < 0f) continue
                    line.strokeWidth = max(1f, 0.004f * fl / zc); line.color = Ambience.alpha(mix(base, white, 0.3f), ((if (zc < 2.5f) 60 else 120) * alpha).toInt())
                    cv.drawLine(pt[0], pt[1], x1, y1, line)
                }
                Kind.ASH -> {
                    val y = fall(1f); val x = p.x + sin(a * 2) * 0.1f + y * 0.05f
                    drawFlat(cv, ashShape, x, y, p.z, p.size, p.a0[0] + cyc(t, d, p.spin[0]), p.a0[1] + cyc(t, d, p.spin[1]), p.a0[2] + cyc(t, d, p.spin[2]),
                        if (p.hot) mix(hot, base, 0.4f) else mix(base, Color.GRAY, 0.5f), (if (p.z < 2f) 0.45f else 0.8f) * alpha)
                }
                Kind.PETAL, Kind.LEAF -> {
                    val y = fall(1f); val x = p.x + sin(a * 2) * 0.18f
                    val col = if (p.kind == Kind.PETAL) (if (p.hot) mix(pal.accent, white, 0.4f) else mix(pal.main, white, 0.55f)) else (if (p.hot) pal.accent else mix(pal.main, pal.light, 0.25f))
                    drawFlat(cv, if (p.kind == Kind.PETAL) petalShape else leafShape, x, y, p.z, p.size,
                        p.a0[0] + cyc(t, d, p.spin[0]), p.a0[1] + cyc(t, d, p.spin[1]), p.a0[2] + cyc(t, d, p.spin[2]), col, (if (p.z < 2f) 0.6f else 0.92f) * alpha)
                }
            }
        }
    }

    // =====================================================================
    // Sky, land, fog, light (the "book's world" backdrop only)
    // =====================================================================

    private val margin = (w * 0.1f).toInt()
    private val layerH = (h * 0.32f).toInt()

    /** A strip of land: what's drawn, how far away (for how far it slides), where its top sits, and any fires on it. */
    private class Layer(val bmp: Bitmap, val z: Float, val top: Float, val color: Int, val fires: List<FloatArray>)

    private val layers: List<Layer> = if (!full) emptyList() else when (theme) {
        Theme.EMBERS -> listOf(land(14f, 0.55f, Ground.MOUNTAINS, castle = true), land(7f, 0.85f, Ground.RIDGE))
        Theme.MIST -> listOf(land(14f, 0.5f, Ground.HILLS, trees = Trees.DEAD), land(6f, 0.88f, Ground.HILLS, trees = Trees.DEAD))
        Theme.ASH -> listOf(land(14f, 0.55f, Ground.CITY, ruined = true), land(7f, 0.85f, Ground.CITY, ruined = true))
        Theme.RAIN -> listOf(land(14f, 0.55f, Ground.CITY), land(7f, 0.85f, Ground.CITY))
        Theme.LEAVES -> listOf(land(14f, 0.5f, Ground.HILLS, trees = Trees.PINE), land(6f, 0.85f, Ground.HILLS, trees = Trees.PINE))
        Theme.PETALS -> listOf(land(14f, 0.45f, Ground.HILLS), land(6f, 0.75f, Ground.HILLS))
        else -> emptyList()
    }

    private enum class Ground { MOUNTAINS, RIDGE, HILLS, CITY }
    private enum class Trees { NONE, PINE, DEAD }

    private fun land(z: Float, darkness: Float, ground: Ground, castle: Boolean = false, trees: Trees = Trees.NONE, ruined: Boolean = false): Layer {
        val bw = w + margin * 2; val bh = layerH
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val near = z < 10f
        val col = mix(mix(skyLow, deep, darkness), black, if (near) 0.25f else 0f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col }
        val sd = iseed + z.toInt() * 101
        val fires = ArrayList<FloatArray>()
        fun heightAt(x: Float): Float = when (ground) {
            Ground.MOUNTAINS -> bh * (0.25f + 0.65f * Geo.ridged(x / bw * 5f, 64, sd).pow(1.4f))
            Ground.RIDGE -> bh * (0.15f + 0.4f * Geo.ridged(x / bw * 7f, 64, sd))
            Ground.HILLS -> bh * (0.15f + 0.35f * Geo.fbm1(x / bw * 3f, 64, sd, 3))
            Ground.CITY -> bh * 0.1f
        }
        // The ground line.
        val ground0 = Path().apply {
            moveTo(0f, bh.toFloat())
            var x = 0f
            while (x <= bw) { lineTo(x, bh - heightAt(x)); x += 3f }
            lineTo(bw.toFloat(), bh.toFloat()); close()
        }
        cv.drawPath(ground0, p)
        // A rim of the horizon's light along the far ridges.
        if (!near && ground != Ground.CITY) {
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Ambience.alpha(glowC, 70) }
            val edge = Path(); var x = 0f; edge.moveTo(0f, bh - heightAt(0f))
            while (x <= bw) { edge.lineTo(x, bh - heightAt(x)); x += 3f }
            cv.drawPath(edge, rim)
        }
        val r = java.util.Random(sd.toLong())
        if (ground == Ground.CITY) {
            // Buildings, with lit windows; ruins have broken tops and the odd fire.
            var x = -r.nextInt(30).toFloat()
            val win = Paint(); val lit = if (theme == Theme.RAIN) 0.28f else 0.07f
            while (x < bw) {
                val bwid = (if (near) 50f else 30f) + r.nextFloat() * (if (near) 90f else 60f)
                val bhgt = bh * (0.25f + 0.65f * r.nextFloat() * r.nextFloat() + 0.2f * Geo.fbm1(x / bw * 4f, 64, sd, 2))
                val top = bh - bhgt
                val b = Path()
                if (ruined) {
                    b.moveTo(x, bh.toFloat()); b.lineTo(x, top + r.nextFloat() * 20f)
                    var bx = x; while (bx < x + bwid) { bx += 6f + r.nextFloat() * 14f; b.lineTo(min(bx, x + bwid), top + r.nextFloat() * bhgt * 0.25f) }
                    b.lineTo(x + bwid, bh.toFloat()); b.close()
                } else {
                    b.addRect(x, top, x + bwid, bh.toFloat(), Path.Direction.CW)
                    if (r.nextFloat() < 0.3f) b.addRect(x + bwid * 0.2f, top - bhgt * 0.08f, x + bwid * 0.8f, top, Path.Direction.CW)
                    if (r.nextFloat() < 0.25f) b.addRect(x + bwid * 0.48f, top - bhgt * 0.25f, x + bwid * 0.52f, top, Path.Direction.CW)
                }
                cv.drawPath(b, p)
                if (near || theme == Theme.RAIN) {
                    var wy = top + 10f
                    while (wy < bh - 6f) {
                        var wx = x + 6f
                        while (wx < x + bwid - 8f) {
                            if (r.nextFloat() < lit) {
                                win.color = Ambience.alpha(if (r.nextFloat() < 0.6f) mix(pal.light, pal.accent, 0.3f) else pal.accent, (if (near) 200 else 110) + r.nextInt(50))
                                cv.drawRect(wx, wy, wx + 4f, wy + 6f, win)
                            }
                            wx += 10f
                        }
                        wy += 13f
                    }
                }
                if (ruined && r.nextFloat() < 0.18f) fires += floatArrayOf(x + bwid / 2, top + 10f, r.nextFloat() * TAU)
                x += bwid + r.nextFloat() * 6f
            }
        }
        if (castle) {
            // A castle on the highest ridge in the middle: towers with pointed roofs and a few lit windows.
            var bestX = bw / 2f; var best = 0f
            var x = bw * 0.3f; while (x < bw * 0.7f) { val hh = heightAt(x); if (hh > best) { best = hh; bestX = x }; x += 4f }
            val baseY = bh - best + 6f
            val towers = 3 + r.nextInt(3)
            for (i in 0 until towers) {
                val tw = 10f + r.nextFloat() * 14f; val th = 40f + r.nextFloat() * 90f
                val tx = bestX + (i - towers / 2f) * 22f + r.nextFloat() * 8f
                cv.drawRect(tx, baseY - th, tx + tw, baseY + 10f, p)
                val roof = Path().apply { moveTo(tx - 3f, baseY - th); lineTo(tx + tw / 2, baseY - th - tw * 1.6f); lineTo(tx + tw + 3f, baseY - th); close() }
                cv.drawPath(roof, p)
                if (r.nextBoolean()) cv.drawRect(tx + tw * 0.4f, baseY - th * 0.7f, tx + tw * 0.6f, baseY - th * 0.7f + 6f, Paint().apply { color = Ambience.alpha(pal.accent, 220) })
            }
        }
        when (trees) {
            Trees.PINE -> {
                var x = 0f
                while (x < bw) {
                    val th = (if (near) 50f else 22f) + r.nextFloat() * (if (near) 80f else 40f)
                    val gy = bh - heightAt(x) + 4f
                    for (tier in 0 until 3) {
                        val ty = gy - th * tier / 3.2f; val tw = th * (0.42f - tier * 0.1f)
                        val tri = Path().apply { moveTo(x - tw, ty); lineTo(x, ty - th * 0.5f); lineTo(x + tw, ty); close() }
                        cv.drawPath(tri, p)
                    }
                    x += (if (near) 18f else 9f) + r.nextFloat() * (if (near) 26f else 12f)
                }
            }
            Trees.DEAD -> {
                val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
                fun branch(x: Float, y: Float, len: Float, ang: Float, width: Float, depth: Int) {
                    val ex = x + cos(ang) * len; val ey = y + sin(ang) * len
                    stroke.strokeWidth = width; cv.drawLine(x, y, ex, ey, stroke)
                    if (depth == 0) return
                    val kids = 2 + r.nextInt(2)
                    for (k in 0 until kids) branch(ex, ey, len * (0.6f + r.nextFloat() * 0.2f), ang + (r.nextFloat() - 0.5f) * 1.4f, width * 0.65f, depth - 1)
                }
                val count = if (near) 3 + r.nextInt(2) else 6 + r.nextInt(4)
                for (i in 0 until count) {
                    val x = r.nextFloat() * bw
                    branch(x, bh - heightAt(x) + 4f, (if (near) 70f else 30f) + r.nextFloat() * 30f, -TAU / 4 + (r.nextFloat() - 0.5f) * 0.3f, if (near) 9f else 4f, if (near) 5 else 4)
                }
            }
            Trees.NONE -> Unit
        }
        val top = hy - bh * (if (near) 0.45f else 0.72f) + (if (near) h * 0.03f else 0f)
        return Layer(bmp, z, top, col, fires)
    }

    /** Drifting fog: a noise picture that repeats sideways, slid along a whole number of times a loop. */
    private class Fog(val bmp: Bitmap, val y: Float, val hgt: Float, val k: Int, val alpha: Float)
    private val fogs: List<Fog> = if (!full) emptyList() else run {
        val strong = theme == Theme.MIST
        val n = when (theme) { Theme.MIST -> 4; Theme.STARS, Theme.DUST, Theme.NONE -> 0; else -> 2 }
        List(n) { i ->
            val bw = 128; val bh = 48
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = if (theme == Theme.ASH) mix(haze, pal.accent, 0.2f) else haze
            for (y in 0 until bh) for (x in 0 until bw) {
                val v = Geo.fbm2(x / 16f, y / 12f + i * 7f, 8, iseed + i * 13, 4)
                val edge = sin(Math.PI.toFloat() * y / bh)
                bmp.setPixel(x, y, Ambience.alpha(c, (255 * ((v - 0.35f) * 1.8f).coerceIn(0f, 1f) * edge).toInt()))
            }
            Fog(bmp, hy - h * 0.06f + i * h * 0.12f, h * (0.16f + i * 0.04f), if (i % 2 == 0) 1 else -1, if (strong) 0.6f - i * 0.08f else 0.4f - i * 0.1f)
        }
    }

    /** The sky, made once into the backdrop picture. */
    fun paintSky(cv: Canvas) {
        val full0 = RectF(0f, 0f, w.toFloat(), h.toFloat())
        cv.drawRect(full0, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(skyTop, skyLow, deep), floatArrayOf(0f, hy / h, 1f), Shader.TileMode.CLAMP)
        })
        val gx = w * (0.25f + rnd.nextFloat() * 0.5f)
        cv.drawCircle(gx, hy, w * 0.95f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(gx, hy, w * 0.95f, intArrayOf(Ambience.alpha(glowC, if (soft) 190 else 175), Ambience.alpha(glowC, 60), Ambience.alpha(glowC, 0)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        })
        val r = java.util.Random(iseed.toLong() * 7)
        // Far-off stars in the dark part of the sky.
        if (!soft) {
            val dot = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat(if (theme == Theme.STARS) 420 else 140) {
                val y = r.nextFloat() * hy * 0.95f
                dot.color = Ambience.alpha(mix(pal.light, white, 0.5f), ((40 + r.nextInt(150)) * (1f - y / hy).coerceIn(0.2f, 1f)).toInt())
                cv.drawCircle(r.nextFloat() * w, y, 0.6f + r.nextFloat() * r.nextFloat() * 2f, dot)
            }
        }
        when (theme) {
            Theme.STARS -> {
                // A nebula: noise in the cover's two colours, soft.
                val nb = Bitmap.createBitmap(96, 160, Bitmap.Config.ARGB_8888)
                for (y in 0 until 160) for (x in 0 until 96) {
                    val v = Geo.fbm2(x / 18f, y / 18f, 64, iseed + 5, 5)
                    val v2 = Geo.fbm2(x / 10f + 3f, y / 10f, 64, iseed + 9, 4)
                    val a = ((v - 0.42f) * 2.2f).coerceIn(0f, 1f)
                    nb.setPixel(x, y, Ambience.alpha(mix(pal.main, pal.accent, v2), (a * 150).toInt()))
                }
                cv.drawBitmap(nb, null, full0, Paint(Paint.FILTER_BITMAP_FLAG))
                nb.recycle()
            }
            Theme.MIST -> {
                // A moon with a halo, behind the trees.
                val mx = w * (0.62f + r.nextFloat() * 0.2f); val my = hy * (0.45f + r.nextFloat() * 0.2f); val mr = w * 0.09f
                val pale = mix(pal.light, white, 0.4f)
                cv.drawCircle(mx, my, mr * 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(mx, my, mr * 5f, Ambience.alpha(pale, 90), Ambience.alpha(pale, 0), Shader.TileMode.CLAMP) })
                cv.drawCircle(mx, my, mr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pale })
                val crater = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ambience.alpha(mix(pale, pal.dark, 0.3f), 60) }
                repeat(7) { cv.drawCircle(mx + (r.nextFloat() - 0.5f) * mr * 1.3f, my + (r.nextFloat() - 0.5f) * mr * 1.3f, mr * (0.08f + r.nextFloat() * 0.18f), crater) }
            }
            Theme.EMBERS, Theme.ASH, Theme.PETALS, Theme.LEAVES -> {
                // A low sun in the glow.
                val sun = mix(glowC, white, 0.5f)
                cv.drawCircle(gx, hy - h * 0.03f, w * 0.07f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(gx, hy - h * 0.03f, w * 0.07f, Ambience.alpha(sun, 230), Ambience.alpha(sun, 0), Shader.TileMode.CLAMP) })
                sunX = gx
            }
            else -> Unit
        }
        if (theme == Theme.DUST) {
            // An abstract room of light: two big soft blooms.
            for ((x, y, c) in listOf(Triple(w * 0.15f, h * 0.2f, pal.main), Triple(w * 0.85f, h * 0.55f, pal.accent)))
                cv.drawCircle(x, y, w * 0.8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(x, y, w * 0.8f, Ambience.alpha(c, 110), Ambience.alpha(c, 0), Shader.TileMode.CLAMP) })
        }
    }

    private var sunX = w * 0.3f

    // Light shafts from above the frame.
    private val rays = theme in setOf(Theme.EMBERS, Theme.LEAVES, Theme.PETALS, Theme.DUST, Theme.MIST)
    private val rayAngles = FloatArray(6) { rnd.nextFloat() }
    private val rayPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(0f, 0f, h * 1.2f, intArrayOf(Ambience.alpha(mix(pal.light, glowC, 0.55f), 34), Ambience.alpha(mix(pal.light, glowC, 0.55f), 14), Ambience.alpha(pal.light, 0)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
    }

    private fun drawRays(cv: Canvas, t: Float, d: Float) {
        val sx = if (theme == Theme.DUST) w * 0.2f else if (theme == Theme.MIST) w * 0.75f else sunX
        val sy = -h * 0.08f
        for ((i, f) in rayAngles.withIndex()) {
            val ang = (if (sx < w / 2) 62f else 118f) + (f - 0.5f) * 40f + 3f * sin(cyc(t, d, 1, f * TAU))
            val spread = 2.5f + f * 4f
            val pulse = 0.35f + 0.65f * (0.5f + 0.5f * sin(cyc(t, d, 1 + i % 2, f * 9f)))
            cv.save(); cv.translate(sx, sy); cv.rotate(ang)
            // Each shaft is three wedges, wider and fainter, so its edges are soft.
            val len = h * 1.3f
            for (layer in 0 until 3) {
                val s = Math.toRadians((spread * (1f + layer * 0.9f)).toDouble()).toFloat()
                path.rewind(); path.moveTo(0f, 0f); path.lineTo(len, -len * s); path.lineTo(len, len * s); path.close()
                rayPaint.alpha = (255 * pulse * (if (theme == Theme.MIST) 0.7f else 1f) / (1 + layer)).toInt()
                cv.drawPath(path, rayPaint)
            }
            cv.restore()
        }
    }

    // ---- a ringed planet, its bands turning (science fiction) ----
    private val planet: Bitmap? = if (theme != Theme.STARS) null else Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888).also { b ->
        for (y in 0 until 64) for (x in 0 until 128) {
            val band = Geo.fbm1(y / 6f + Geo.fbm2(x / 32f, y / 16f, 4, iseed + 3, 3) * 1.5f, 64, iseed + 11, 3)
            b.setPixel(x, y, mix(mix(pal.main, pal.dark, 0.2f), mix(pal.accent, pal.light, 0.3f), band))
        }
    }
    // Off to one side, high, so the book doesn't hide it.
    private val planetPos = floatArrayOf((if (rnd.nextBoolean()) -1f else 1f) * (1.9f + rnd.nextFloat() * 0.6f), -3.6f - rnd.nextFloat() * 0.6f, 9f + rnd.nextFloat() * 2f)
    private val ringTilt = -12f - rnd.nextFloat() * 18f

    private fun drawPlanet(cv: Canvas, t: Float, d: Float, alpha: Float) {
        val b = planet ?: return
        val zc = project(planetPos[0], planetPos[1], planetPos[2]); if (zc < 0f) return
        val cx = pt[0]; val cy = pt[1]; val rr = 1.6f * fl / zc
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        fun rings(front: Boolean) {
            cv.save(); cv.translate(cx, cy); cv.rotate(ringTilt)
            val oval = RectF(-rr * 2.1f, -rr * 0.42f, rr * 2.1f, rr * 0.42f)
            for ((i, wgt) in listOf(rr * 0.16f, rr * 0.06f).withIndex()) {
                val o = RectF(oval); o.inset(-i * rr * 0.22f, -i * rr * 0.05f)
                ring.strokeWidth = wgt; ring.color = Ambience.alpha(mix(pal.light, pal.accent, 0.3f * i), ((if (i == 0) 150 else 100) * alpha).toInt())
                cv.drawArc(o, if (front) 0f else 180f, 180f, false, ring)
            }
            cv.restore()
        }
        rings(false)
        glow(cv, cx, cy, rr * 1.6f, pal.accent, 0.25f * alpha)
        cv.save()
        path.rewind(); path.addCircle(cx, cy, rr, Path.Direction.CW); cv.clipPath(path)
        // The bands slide round once a loop (the picture repeats sideways).
        val tileW = rr * 4f
        val off = Geo.wrap(tileW * t / d, tileW)
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (255 * alpha).toInt() }
        dst.set(cx - rr - off, cy - rr, cx - rr - off + tileW, cy + rr); cv.drawBitmap(b, null, dst, p)
        dst.offset(tileW, 0f); cv.drawBitmap(b, null, dst, p)
        // Lit from the upper left, dark on the far side.
        cv.drawCircle(cx, cy, rr, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx - rr * 0.45f, cy - rr * 0.45f, rr * 1.7f, intArrayOf(0x22FFFFFF, 0x00000000, 0xEE000000.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            this.alpha = (255 * alpha).toInt()
        })
        cv.restore()
        rings(true)
    }

    // =====================================================================

    private val layerPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fogPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val groundPaint = Paint()
    private val groundShades = HashMap<Int, Shader>()

    /**
     * The world at [t] of a [d]-second video. [sway] and [sway2] are the camera's slow side-to-side
     * and up-and-down (−1–1), [push] how far it has moved in (0–1).
     */
    fun draw(cv: Canvas, t: Float, d: Float, sway: Float, sway2: Float, push: Float, alpha: Float = 1f) {
        if (theme == Theme.NONE) return
        camX = sway * 0.35f; camY = sway2 * 0.18f; camZ = push * 0.6f
        if (full && rays) drawRays(cv, t, d)
        drawPlanet(cv, t, d, alpha)
        // Land: far strip first; each slides by how near it is.
        for ((i, l) in layers.withIndex()) {
            val shift = (-camX * fl / (l.z - camZ) * 0.6f).coerceIn(-margin.toFloat(), margin.toFloat())
            val left = -margin + shift
            cv.drawBitmap(l.bmp, left, l.top, layerPaint)
            groundPaint.shader = groundShades.getOrPut(i) {
                LinearGradient(0f, l.top + l.bmp.height - 1f, 0f, h.toFloat(), intArrayOf(l.color, mix(l.color, deep, 0.5f), mix(deep, pal.accent, 0.1f)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            }
            cv.drawRect(0f, l.top + l.bmp.height - 1f, w.toFloat(), h.toFloat(), groundPaint)
            for (f in l.fires) {
                val flick = 0.6f + 0.4f * sin(cyc(t, d, 6, f[2])) * sin(cyc(t, d, 4, f[2] * 2))
                glow(cv, left + f[0], l.top + f[1], 40f * (if (l.z < 10f) 1.6f else 1f), pal.accent, 0.7f * flick)
                glow(cv, left + f[0], l.top + f[1] + 6f, 14f, mix(pal.accent, white, 0.6f), 0.9f * flick)
            }
            if (i == 0) {
                fogs.getOrNull(0)?.let { drawFog(cv, it, t, d) }
                drawAir(cv, t, d, near = false, alpha = alpha * 0.85f)
                drawObjects(cv, t, d, alpha)
            }
        }
        if (layers.isEmpty()) { drawAir(cv, t, d, near = false, alpha = alpha); drawObjects(cv, t, d, alpha) }
        for (f in fogs.drop(1)) drawFog(cv, f, t, d)
        drawAir(cv, t, d, near = true, alpha = alpha)
        // Lightning, twice a loop, far off.
        if (full && theme == Theme.MIST) {
            val fl1 = max(0f, sin(cyc(t, d, 2, 0.7f))).pow(80) + 0.6f * max(0f, sin(cyc(t, d, 2, 0.85f))).pow(120)
            if (fl1 > 0.01f) cv.drawColor(Ambience.alpha(mix(pal.light, white, 0.5f), (110 * fl1).toInt()))
        }
    }

    private fun drawFog(cv: Canvas, f: Fog, t: Float, d: Float) {
        val tileW = w * 1.6f
        val off = Geo.wrap(f.k * tileW * t / d - camX * 40f, tileW)
        fogPaint.alpha = (255 * f.alpha).toInt()
        dst.set(off - tileW, f.y, off, f.y + f.hgt); cv.drawBitmap(f.bmp, null, dst, fogPaint)
        dst.set(off, f.y, off + tileW, f.y + f.hgt); cv.drawBitmap(f.bmp, null, dst, fogPaint)
    }
}
