package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.ui.Ambience.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbienceTest {
    private fun hue(c: Int) = FloatArray(3).also { Ambience.toHsv(c, it) }[0]
    private fun gap(a: Float, b: Float) = kotlin.math.abs(a - b).let { if (it > 180f) 360f - it else it }

    @Test fun themeFromGenres() {
        assertEquals(Theme.EMBERS, Ambience.themeFor(listOf("Fantasy", "Fiction")))
        assertEquals(Theme.STARS, Ambience.themeFor(listOf("Science Fiction", "Space Opera")))
        assertEquals(Theme.MIST, Ambience.themeFor(listOf("Fantasy", "Gothic Horror")))   // horror wins over fantasy
        assertEquals(Theme.ASH, Ambience.themeFor(listOf("Dystopia")))
        assertEquals(Theme.RAIN, Ambience.themeFor(listOf("Mystery Thriller")))
        assertEquals(Theme.STARS, Ambience.themeFor(setOf("ORBIT")))                      // the app's own kinds
        assertEquals(Theme.DUST, Ambience.themeFor(listOf("Memoir")))
        assertEquals(Theme.DUST, Ambience.themeFor(emptyList()))
    }

    @Test fun hsvRoundTrips() {
        for (c in listOf(0xFFFF0000.toInt(), 0xFF2E7D32.toInt(), 0xFF1565C0.toInt(), 0xFF7A3B2E.toInt(), 0xFF808080.toInt())) {
            val v = FloatArray(3); Ambience.toHsv(c, v)
            val back = Ambience.fromHsv(v)
            for (s in listOf(16, 8, 0)) assertTrue(kotlin.math.abs((c shr s and 0xFF) - (back shr s and 0xFF)) <= 1)
        }
    }

    @Test fun paletteFindsMainAndAccent() {
        // A blue cover (80%) with an orange title (20%).
        val px = IntArray(1000) { if (it < 800) 0xFF1E3A8A.toInt() else 0xFFF97316.toInt() }
        val p = Ambience.palette(px)
        assertTrue(gap(hue(p.main), hue(0xFF1E3A8A.toInt())) < 15f)
        assertTrue(gap(hue(p.accent), hue(0xFFF97316.toInt())) < 15f)
    }

    @Test fun mostlyBlackCoverStillTakesItsColour() {
        // Black (60%) with a red band (40%): the scene should be red, not grey.
        val px = IntArray(1000) { if (it < 600) 0xFF0A0A0A.toInt() else 0xFFB91C1C.toInt() }
        val p = Ambience.palette(px)
        assertTrue(gap(hue(p.main), 0f) < 15f)
    }

    @Test fun smallVividPatchLightsADarkCover() {
        // Dark teal-black (97%) with a small red skull (1.5%) and pale lettering: the red is the light.
        val px = IntArray(1000) { when { it < 970 -> 0xFF0E2A30.toInt(); it < 985 -> 0xFFC0281E.toInt(); else -> 0xFFE8E0C8.toInt() } }
        val p = Ambience.palette(px)
        assertTrue(gap(hue(p.accent), hue(0xFFC0281E.toInt())) < 15f)
    }

    @Test fun wrapLoops() {
        assertEquals(10f, Geo.wrap(110f, 100f), 1e-4f)
        assertEquals(10f, Ambience.wrap(110f, 100f), 1e-4f)
        assertEquals(90f, Ambience.wrap(-10f, 100f), 1e-4f)
    }
}
