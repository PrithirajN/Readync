package io.github.prithirajn.readync.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionRulesTest {
    private val M = MotionRules

    @Test fun curvesRunFromZeroToOne() {
        for (c in listOf(M.decel, M.accel, M.standard)) {
            assertEquals(0f, c(0f), 1e-4f); assertEquals(1f, c(1f), 1e-4f)
            var last = 0f
            for (i in 1..20) { val v = c(i / 20f); assertTrue(v >= last - 1e-4f); last = v }
        }
        // In slow, out quick: halfway through, an entrance is mostly there, an exit has barely started.
        assertTrue(M.decel(0.5f) > 0.8f)
        assertTrue(M.accel(0.5f) < 0.3f)
    }

    @Test fun springsSettleWithAnOvershoot() {
        assertEquals(0f, M.spring(0f), 0f); assertEquals(1f, M.spring(1f), 0f)
        val peak = (1..99).maxOf { M.spring(it / 100f, bounce = 0.3f) }
        assertTrue("overshoots", peak > 1.01f)
        assertEquals(1f, M.spring(0.95f, bounce = 0.3f), 0.03f)
        val smooth = (1..99).maxOf { M.spring(it / 100f, bounce = 0f) }
        assertTrue("no bounce, no overshoot", smooth <= 1.0001f)
    }

    @Test fun cascadeQuickensAndFits() {
        val n = 12; val total = 4f; val item = 0.45f
        val starts = (0 until n).map { M.cascade(it, n, total, item) }
        assertEquals(0f, starts.first(), 0f)
        assertTrue(starts.last() <= total - item + 1e-4f)
        assertEquals(total - item, (0 until 40).map { M.cascade(it, 40, total, item) }.last(), 1e-4f)
        val gaps = starts.zipWithNext { a, b -> b - a }
        assertTrue(gaps.zipWithNext().all { (a, b) -> b <= a + 1e-5f })
        assertTrue(gaps.all { it < item }) // each begins before the last has finished
    }

    @Test fun readingHoldAndLoops() {
        assertEquals(1.8f, M.hold(3), 0f)
        assertEquals(6f, M.hold(80), 0f)
        assertEquals(M.drift(0f, 9f), M.drift(9f, 9f), 1e-5f)
        assertEquals(0f, M.swell(0f, 9f), 1e-5f); assertEquals(0f, M.swell(9f, 9f), 1e-5f)
    }

    @Test fun motionPhotoHeader() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 1, 2, 3)
        val xmp = MotionPhoto.xmp(1234, 5_000_000)
        assertTrue(xmp.contains("GCamera:MotionPhoto=\"1\"") && xmp.contains("Item:Length=\"1234\"") && xmp.contains("MicroVideoOffset=\"1234\""))
        val out = MotionPhoto.withXmp(jpeg, xmp)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte()), out.copyOfRange(0, 4))
        val len = ((out[4].toInt() and 0xFF) shl 8) or (out[5].toInt() and 0xFF)
        assertEquals(out.size - jpeg.size, len + 2)
        assertTrue(String(out, 6, 29, Charsets.US_ASCII) == "http://ns.adobe.com/xap/1.0/\u0000")
        assertArrayEquals(jpeg.copyOfRange(2, jpeg.size), out.copyOfRange(out.size - (jpeg.size - 2), out.size))
    }
}
