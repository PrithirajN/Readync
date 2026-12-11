package io.github.prithirajn.readync.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    private fun outward(m: Geo.Mesh) {
        for (i in 0 until m.faces) {
            val a = m.f[i * 3]; val b = m.f[i * 3 + 1]; val c = m.f[i * 3 + 2]
            val cx = m.v[a * 3] + m.v[b * 3] + m.v[c * 3]; val cy = m.v[a * 3 + 1] + m.v[b * 3 + 1] + m.v[c * 3 + 1]; val cz = m.v[a * 3 + 2] + m.v[b * 3 + 2] + m.v[c * 3 + 2]
            assertTrue("face $i points in", m.n[i * 3] * cx + m.n[i * 3 + 1] * cy + m.n[i * 3 + 2] * cz > 0f)
        }
    }

    @Test fun meshes() {
        val ico = Geo.icosahedron(); assertEquals(12, ico.verts); assertEquals(20, ico.faces); outward(ico)
        val oct = Geo.octahedron(); assertEquals(8, oct.faces); outward(oct)
        val sub = Geo.subdivide(ico); assertEquals(42, sub.verts); assertEquals(80, sub.faces); outward(sub)
        val rnd = java.util.Random(3)
        repeat(20) { outward(Geo.crystal(rnd)); outward(Geo.rock(rnd)); outward(Geo.block(rnd)) }
    }

    @Test fun rotationKeepsLengths() {
        val r = Geo.rotation(0.7f, -1.3f, 2.1f)
        for (row in 0 until 3) {
            val l = r[row * 3] * r[row * 3] + r[row * 3 + 1] * r[row * 3 + 1] + r[row * 3 + 2] * r[row * 3 + 2]
            assertEquals(1f, l, 1e-4f)
        }
        assertEquals(0f, r[0] * r[3] + r[1] * r[4] + r[2] * r[5], 1e-4f)
    }

    @Test fun noiseRepeats() {
        for (x in listOf(0.3f, 5.7f, 17.2f)) {
            assertEquals(Geo.noise1(x, 16, 9), Geo.noise1(x + 16f, 16, 9), 1e-5f)
            assertEquals(Geo.fbm1(x, 16, 9), Geo.fbm1(x + 16f, 16, 9), 1e-5f)
            assertEquals(Geo.fbm2(x, 2.5f, 8, 4), Geo.fbm2(x + 8f, 2.5f, 8, 4), 1e-5f)
            val v = Geo.ridged(x, 16, 2); assertTrue(v in 0f..1f)
        }
    }

    @Test fun cyclesComeRound() {
        for (k in listOf(1, 2, -1, 3)) {
            val a0 = Geo.cyc(0f, 9.3f, k, 0.4f); val a1 = Geo.cyc(9.3f, 9.3f, k, 0.4f)
            assertEquals(kotlin.math.sin(a0), kotlin.math.sin(a1), 1e-4f)
            assertEquals(kotlin.math.cos(a0), kotlin.math.cos(a1), 1e-4f)
        }
    }
}
