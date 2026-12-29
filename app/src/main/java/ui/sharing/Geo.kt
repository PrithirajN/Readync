package io.github.prithirajn.readync.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plain 3D maths for the worlds behind quote videos: meshes (made with their faces pointing out),
 * rotations, and noise that repeats, so landscapes and fog can be made from a seed and loop. No
 * Android types, so it's unit-tested.
 */
object Geo {
    const val TAU = 6.2831855f

    /** Vertices (x, y, z …) and triangles (three vertex indices each), with each face's outward normal. */
    class Mesh(val v: FloatArray, val f: IntArray) {
        val verts: Int get() = v.size / 3
        val faces: Int get() = f.size / 3
        val n: FloatArray = FloatArray(f.size).also { out ->
            for (i in 0 until faces) {
                val nn = normal(v, f[i * 3], f[i * 3 + 1], f[i * 3 + 2])
                out[i * 3] = nn[0]; out[i * 3 + 1] = nn[1]; out[i * 3 + 2] = nn[2]
            }
        }
    }

    internal fun normal(v: FloatArray, a: Int, b: Int, c: Int): FloatArray {
        val ux = v[b * 3] - v[a * 3]; val uy = v[b * 3 + 1] - v[a * 3 + 1]; val uz = v[b * 3 + 2] - v[a * 3 + 2]
        val wx = v[c * 3] - v[a * 3]; val wy = v[c * 3 + 1] - v[a * 3 + 1]; val wz = v[c * 3 + 2] - v[a * 3 + 2]
        var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
        val l = sqrt(nx * nx + ny * ny + nz * nz).takeIf { it > 1e-9f } ?: 1f
        nx /= l; ny /= l; nz /= l
        return floatArrayOf(nx, ny, nz)
    }

    /** A mesh around the origin with every face turned to point outwards. */
    fun mesh(v: FloatArray, f: IntArray): Mesh {
        val ff = f.copyOf()
        for (i in 0 until ff.size / 3) {
            val a = ff[i * 3]; val b = ff[i * 3 + 1]; val c = ff[i * 3 + 2]
            val nn = normal(v, a, b, c)
            val cx = v[a * 3] + v[b * 3] + v[c * 3]; val cy = v[a * 3 + 1] + v[b * 3 + 1] + v[c * 3 + 1]; val cz = v[a * 3 + 2] + v[b * 3 + 2] + v[c * 3 + 2]
            if (nn[0] * cx + nn[1] * cy + nn[2] * cz < 0f) { ff[i * 3 + 1] = c; ff[i * 3 + 2] = b }
        }
        return Mesh(v, ff)
    }

    private fun unit(v: FloatArray): FloatArray {
        for (i in 0 until v.size / 3) {
            val l = sqrt(v[i * 3] * v[i * 3] + v[i * 3 + 1] * v[i * 3 + 1] + v[i * 3 + 2] * v[i * 3 + 2])
            v[i * 3] /= l; v[i * 3 + 1] /= l; v[i * 3 + 2] /= l
        }
        return v
    }

    fun icosahedron(): Mesh {
        val p = (1f + sqrt(5f)) / 2f
        val v = unit(floatArrayOf(-1f, p, 0f, 1f, p, 0f, -1f, -p, 0f, 1f, -p, 0f, 0f, -1f, p, 0f, 1f, p, 0f, -1f, -p, 0f, 1f, -p, p, 0f, -1f, p, 0f, 1f, -p, 0f, -1f, -p, 0f, 1f))
        val f = intArrayOf(0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11, 1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
            3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9, 4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1)
        return mesh(v, f)
    }

    fun octahedron(): Mesh = mesh(
        floatArrayOf(1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f),
        intArrayOf(0, 2, 4, 2, 1, 4, 1, 3, 4, 3, 0, 4, 2, 0, 5, 1, 2, 5, 3, 1, 5, 0, 3, 5),
    )

    /** Each triangle split in four, the new points pushed out onto the sphere. */
    fun subdivide(m: Mesh): Mesh {
        val v = ArrayList<Float>(m.v.toList()); val f = ArrayList<Int>()
        val mid = HashMap<Long, Int>()
        fun midpoint(a: Int, b: Int): Int {
            val key = if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()
            return mid.getOrPut(key) {
                var x = (v[a * 3] + v[b * 3]) / 2; var y = (v[a * 3 + 1] + v[b * 3 + 1]) / 2; var z = (v[a * 3 + 2] + v[b * 3 + 2]) / 2
                val l = sqrt(x * x + y * y + z * z); x /= l; y /= l; z /= l
                v += x; v += y; v += z; v.size / 3 - 1
            }
        }
        for (i in 0 until m.faces) {
            val a = m.f[i * 3]; val b = m.f[i * 3 + 1]; val c = m.f[i * 3 + 2]
            val ab = midpoint(a, b); val bc = midpoint(b, c); val ca = midpoint(c, a)
            f.addAll(listOf(a, ab, ca, b, bc, ab, c, ca, bc, ab, bc, ca))
        }
        return mesh(v.toFloatArray(), f.toIntArray())
    }

    /** A rock: a rounded solid with its surface pushed in and out. */
    fun rock(rnd: java.util.Random, rough: Float = 0.22f): Mesh {
        val s = subdivide(icosahedron())
        val v = s.v.copyOf()
        val sx = 0.8f + rnd.nextFloat() * 0.5f; val sy = 0.7f + rnd.nextFloat() * 0.4f
        for (i in 0 until s.verts) {
            val k = 1f - rough + rnd.nextFloat() * rough * 2f
            v[i * 3] *= k * sx; v[i * 3 + 1] *= k * sy; v[i * 3 + 2] *= k
        }
        return mesh(v, s.f)
    }

    /** A crystal: a ring of [sides] points with a long point above and a short one below. */
    fun crystal(rnd: java.util.Random, sides: Int = 5 + rnd.nextInt(3)): Mesh {
        val v = FloatArray((sides + 2) * 3)
        for (i in 0 until sides) {
            val a = TAU * i / sides + rnd.nextFloat() * 0.3f
            val r = 0.32f + rnd.nextFloat() * 0.12f
            v[i * 3] = cos(a) * r; v[i * 3 + 1] = (rnd.nextFloat() - 0.5f) * 0.12f; v[i * 3 + 2] = sin(a) * r
        }
        v[sides * 3 + 1] = -(1.0f + rnd.nextFloat() * 0.5f)
        v[sides * 3 + 4] = 0.45f + rnd.nextFloat() * 0.25f
        val f = IntArray(sides * 6)
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            f[i * 6] = i; f[i * 6 + 1] = j; f[i * 6 + 2] = sides
            f[i * 6 + 3] = j; f[i * 6 + 4] = i; f[i * 6 + 5] = sides + 1
        }
        return mesh(v, f)
    }

    /** A box, a little uneven (a broken block). */
    fun block(rnd: java.util.Random): Mesh {
        val sx = 0.5f + rnd.nextFloat() * 0.5f; val sy = 0.3f + rnd.nextFloat() * 0.4f; val sz = 0.4f + rnd.nextFloat() * 0.4f
        val v = FloatArray(24)
        for (i in 0 until 8) {
            v[i * 3] = (if (i and 1 == 0) -sx else sx) * (0.85f + rnd.nextFloat() * 0.3f)
            v[i * 3 + 1] = (if (i and 2 == 0) -sy else sy) * (0.85f + rnd.nextFloat() * 0.3f)
            v[i * 3 + 2] = (if (i and 4 == 0) -sz else sz) * (0.85f + rnd.nextFloat() * 0.3f)
        }
        val q = intArrayOf(0, 1, 3, 2, 4, 6, 7, 5, 0, 4, 5, 1, 2, 3, 7, 6, 0, 2, 6, 4, 1, 5, 7, 3)
        val f = IntArray(36)
        for (k in 0 until 6) {
            val a = q[k * 4]; val b = q[k * 4 + 1]; val c = q[k * 4 + 2]; val d = q[k * 4 + 3]
            f[k * 6] = a; f[k * 6 + 1] = b; f[k * 6 + 2] = c; f[k * 6 + 3] = a; f[k * 6 + 4] = c; f[k * 6 + 5] = d
        }
        return mesh(v, f)
    }

    /** A rotation (about x, then y, then z) as a 3×3 matrix, row by row, into [out]. */
    fun rotation(ax: Float, ay: Float, az: Float, out: FloatArray = FloatArray(9)): FloatArray {
        val cx = cos(ax); val sx = sin(ax); val cy = cos(ay); val sy = sin(ay); val cz = cos(az); val sz = sin(az)
        out[0] = cz * cy; out[1] = cz * sy * sx - sz * cx; out[2] = cz * sy * cx + sz * sx
        out[3] = sz * cy; out[4] = sz * sy * sx + cz * cx; out[5] = sz * sy * cx - cz * sx
        out[6] = -sy; out[7] = cy * sx; out[8] = cy * cx
        return out
    }

    /** An angle that goes round [k] whole times in a [d]-second video (so it's where it began at the end). */
    fun cyc(t: Float, d: Float, k: Int, ph: Float = 0f): Float = TAU * k * t / d + ph

    fun wrap(v: Float, m: Float): Float = ((v % m) + m) % m

    // ---- noise that repeats every [period] along x ----

    private fun hash(i: Int, j: Int, seed: Int): Float {
        var h = i * 374761393 + j * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777216f
    }

    private fun smooth(t: Float) = t * t * (3f - 2f * t)

    fun noise1(x: Float, period: Int, seed: Int): Float {
        val i = floor(x).toInt(); val fr = x - i
        val a = hash(Math.floorMod(i, period), 0, seed); val b = hash(Math.floorMod(i + 1, period), 0, seed)
        return a + (b - a) * smooth(fr)
    }

    /** Layered noise, 0–1, repeating every [period] (whole numbers keep every layer repeating). */
    fun fbm1(x: Float, period: Int, seed: Int, octaves: Int = 4): Float {
        var sum = 0f; var amp = 0.5f; var fx = x; var p = period; var norm = 0f
        repeat(octaves) { o ->
            sum += amp * noise1(fx, p, seed + o * 31); norm += amp
            amp *= 0.5f; fx *= 2f; p *= 2
        }
        return sum / norm
    }

    fun noise2(x: Float, y: Float, periodX: Int, seed: Int): Float {
        val i = floor(x).toInt(); val j = floor(y).toInt(); val fx = smooth(x - i); val fy = smooth(y - j)
        val i0 = Math.floorMod(i, periodX); val i1 = Math.floorMod(i + 1, periodX)
        val a = hash(i0, j, seed); val b = hash(i1, j, seed); val c = hash(i0, j + 1, seed); val d = hash(i1, j + 1, seed)
        return (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy
    }

    fun fbm2(x: Float, y: Float, periodX: Int, seed: Int, octaves: Int = 4): Float {
        var sum = 0f; var amp = 0.5f; var fx = x; var fy = y; var p = periodX; var norm = 0f
        repeat(octaves) { o ->
            sum += amp * noise2(fx, fy, p, seed + o * 17); norm += amp
            amp *= 0.5f; fx *= 2f; fy *= 2f; p *= 2
        }
        return sum / norm
    }

    /** Mountains with sharp ridges, 0–1. */
    fun ridged(x: Float, period: Int, seed: Int): Float = 1f - abs(2f * fbm1(x, period, seed) - 1f)
}
