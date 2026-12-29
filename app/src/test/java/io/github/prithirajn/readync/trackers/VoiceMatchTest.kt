package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceMatchTest {
    /** Made-up "speech": syllables of two tones each, with short gaps, at [speed] and pitch × [pitch]. */
    private fun speak(syllables: List<Pair<Double, Double>>, speed: Double, pitch: Double, seed: Int = 0): ShortArray {
        val rate = VoiceMatch.RATE
        val out = ArrayList<Short>()
        val rnd = java.util.Random(seed.toLong())
        for ((a, b) in syllables) {
            val len = (0.16 / speed * rate).toInt()
            for (i in 0 until len) {
                val t = i.toDouble() / rate
                val env = sin(PI * i / len)
                val v = env * (0.45 * sin(2 * PI * a * pitch * t) + 0.35 * sin(2 * PI * b * pitch * t)) + 0.02 * rnd.nextGaussian()
                out += (v * 12000).toInt().toShort()
            }
            repeat((0.05 / speed * rate).toInt()) { out += (0.01 * rnd.nextGaussian() * 12000).toInt().toShort() }
        }
        return out.toShortArray()
    }

    private fun syllables(n: Int, seed: Int) = java.util.Random(seed.toLong()).let { r -> List(n) { 300.0 + r.nextInt(30) * 100 to 400.0 + r.nextInt(30) * 100 } }

    @Test fun aStretchIsFoundInTheNarratorsSound() {
        val book = syllables(600, 1)
        // The narrator: slower and lower than the phone's voice.
        val narrator = speak(book, speed = 0.85, pitch = 0.9, seed = 2)
        val stretch = book.subList(300, 420)
        val voice = speak(stretch, speed = 1.0, pitch = 1.0, seed = 3)
        val l = VoiceMatch.find(VoiceMatch.print(voice), VoiceMatch.print(narrator))
        assertNotNull(l)
        // Syllable 300 starts at 300 × (0.16 + 0.05) / 0.85 s in the narrator's reading.
        val expected = 300 * 0.21 / 0.85
        assertEquals(expected, l!!.rowOf[0] * VoiceMatch.STEP_S, 0.3)
    }

    @Test fun anotherStretchIsNotBelieved() {
        val narrator = speak(syllables(600, 1), speed = 0.85, pitch = 0.9, seed = 2)
        val other = speak(syllables(120, 99), speed = 1.0, pitch = 1.0, seed = 3)
        assertNull(VoiceMatch.find(VoiceMatch.print(other), VoiceMatch.print(narrator)))
    }

    @Test fun sentencesAndPlaces() {
        val s = VoiceMatch.sentences("It is a truth. Universally acknowledged! A man", 100)
        assertEquals(listOf(100, 115, 141), s.map { it.first })
        val said = listOf(VoiceMatch.Said(0, 1000, 100, 115), VoiceMatch.Said(1000, 3000, 115, 141))
        assertEquals(2000.0, VoiceMatch.sampleOf(said, 128)!!, 1.0)
        assertEquals(128, VoiceMatch.charOf(said, 2000.0))
    }
}
