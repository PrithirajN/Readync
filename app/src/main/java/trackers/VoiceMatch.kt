package io.github.prithirajn.readync.trackers

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Finding a stretch of the book in the narrator's sound (15 Dec), without words: the phone's own
 * voice reads the stretch, both readings become sound prints, and the voice's print is laid along
 * the narrator's, each allowed to go up to twice as fast as the other.
 *
 * A print is nine numbers every 20 ms (the shape of the sound in 20 bands up to 3.8 kHz), each
 * number put on its own scale over the clip, so two voices and two recordings compare.
 *
 * A place is believed only when the laying is clearly good: it fits better than the same reading
 * played backwards (sounds like the voice, says nothing) by [DECOY], and better than the best
 * laying anywhere else in the clip by [MARGIN]. Worked out on two LibriVox narrators of
 * Pride and Prejudice against espeak-ng: 29 of 48 places taken, all within a tenth of a second,
 * and none of 48 stretches of another chapter.
 */
object VoiceMatch {
    const val RATE = 16_000
    const val HOP = 320
    private const val WIN = 400
    private const val NFFT = 512
    private const val BANDS = 20
    private const val TOP_HZ = 3800.0
    const val NUMBERS = 9

    /** How much better than the backwards reading, and than the next best place (4 s away or more), a laying must fit. */
    const val DECOY = 1.02
    const val MARGIN = 1.01

    /** Seconds a print step stands for. */
    const val STEP_S = HOP.toDouble() / RATE

    // ---- Prints ----

    private val bands: Array<DoubleArray> by lazy {
        fun mel(f: Double) = 2595 * log10(1 + f / 700)
        fun hz(m: Double) = 700 * (10.0.pow(m / 2595) - 1)
        val top = mel(TOP_HZ)
        val bins = IntArray(BANDS + 2) { k -> kotlin.math.floor((NFFT + 1) * hz(top * k / (BANDS + 1)) / RATE).toInt() }
        Array(BANDS) { b ->
            val l = bins[b]; val c = bins[b + 1]; val r = bins[b + 2]
            DoubleArray(NFFT / 2 + 1) { k ->
                when {
                    k in l until c -> (k - l).toDouble() / maxOf(1, c - l)
                    k in c until r -> (r - k).toDouble() / maxOf(1, r - c)
                    else -> 0.0
                }
            }
        }
    }
    private val dct: Array<DoubleArray> by lazy { Array(NUMBERS) { k -> DoubleArray(BANDS) { n -> cos(PI * (k + 1) * (2 * n + 1) / (2.0 * BANDS)) } } }
    private val window: DoubleArray by lazy { DoubleArray(WIN) { 0.54 - 0.46 * cos(2 * PI * it / (WIN - 1)) } }

    /** A clip's print: one row of [NUMBERS] a step, each number put on its own scale over the clip. */
    fun print(pcm: ShortArray): Array<FloatArray> {
        if (pcm.size < WIN) return emptyArray()
        val x = DoubleArray(pcm.size)
        x[0] = pcm[0] / 32768.0
        for (i in 1 until pcm.size) x[i] = pcm[i] / 32768.0 - 0.97 * (pcm[i - 1] / 32768.0)
        val n = 1 + (x.size - WIN) / HOP
        val out = Array(n) { FloatArray(NUMBERS) }
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        val energy = DoubleArray(BANDS)
        for (f in 0 until n) {
            java.util.Arrays.fill(re, 0.0); java.util.Arrays.fill(im, 0.0)
            val o = f * HOP
            for (k in 0 until WIN) re[k] = x[o + k] * window[k]
            fft(re, im)
            for (b in 0 until BANDS) {
                var s = 0.0
                val w = bands[b]
                for (k in 0..NFFT / 2) if (w[k] != 0.0) s += w[k] * (re[k] * re[k] + im[k] * im[k])
                energy[b] = ln(s + 1e-8)
            }
            for (c in 0 until NUMBERS) { var s = 0.0; val d = dct[c]; for (b in 0 until BANDS) s += d[b] * energy[b]; out[f][c] = s.toFloat() }
        }
        for (c in 0 until NUMBERS) {
            var mean = 0.0; for (r in out) mean += r[c]; mean /= n
            var v = 0.0; for (r in out) v += (r[c] - mean) * (r[c] - mean)
            val sd = sqrt(v / n) + 1e-6
            for (r in out) r[c] = ((r[c] - mean) / sd).toFloat()
        }
        return out
    }

    /** In-place radix-2 FFT of length [NFFT]. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    // ---- Laying one print along another ----

    /**
     * [q] laid along [r], starting and ending anywhere in [r]: steps of one row of each, two of [r]
     * for one of [q], or two of [q] for one of [r]. [rowOf] is, for each row of [q], the row of [r]
     * it sits at; [fit] the mean distance a row of [q]; [nextBest] the best ending 4 s or more away.
     */
    class Laying(val fit: Double, val nextBest: Double, val rowOf: IntArray)

    fun lay(q: Array<FloatArray>, r: Array<FloatArray>): Laying? {
        val n = q.size; val m = r.size
        if (n < 10 || m < n / 2 + 2) return null
        val back = ByteArray(n * m)
        var prev2: DoubleArray? = null
        var prev = DoubleArray(m)
        var dPrev = DoubleArray(m)
        val inf = Double.POSITIVE_INFINITY
        for (i in 0 until n) {
            val d = DoubleArray(m)
            val qi = q[i]
            for (j in 0 until m) {
                val rj = r[j]; var s = 0.0
                for (c in 0 until NUMBERS) { val t = qi[c] - rj[c]; s += t * t }
                d[j] = sqrt(s)
            }
            val cur = DoubleArray(m)
            if (i == 0) System.arraycopy(d, 0, cur, 0, m)
            else for (j in 0 until m) {
                val a = if (j >= 1) prev[j - 1] else inf
                val b = if (j >= 2) prev[j - 2] else inf
                val c = if (j >= 1 && prev2 != null) prev2[j - 1] + dPrev[j] else inf
                var best = a; var k = 0
                if (b < best) { best = b; k = 1 }
                if (c < best) { best = c; k = 2 }
                cur[j] = best + d[j]; back[i * m + j] = k.toByte()
            }
            prev2 = prev; prev = cur; dPrev = d
        }
        var end = 0
        for (j in 1 until m) if (prev[j] < prev[end]) end = j
        if (prev[end].isInfinite()) return null
        val away = (4.0 / STEP_S).toInt()
        var next = inf
        for (j in 0 until m) if ((j < end - away || j > end + away) && prev[j] < next) next = prev[j]
        val rowOf = IntArray(n)
        var i = n - 1; var j = end
        while (i >= 0) {
            rowOf[i] = j
            if (i == 0) break
            when (back[i * m + j].toInt()) {
                0 -> { i -= 1; j -= 1 }
                1 -> { i -= 1; j -= 2 }
                else -> { rowOf[i - 1] = j; i -= 2; j -= 1 }
            }
            if (j < 0) j = 0
        }
        return Laying(prev[end] / n, next / n, rowOf)
    }

    /** Whether [l] is believed, given [decoy]: [q] laid backwards along the same [r]. */
    fun believed(l: Laying, decoy: Laying?): Boolean {
        val d = decoy?.fit ?: return false
        return d / l.fit >= DECOY && l.nextBest / l.fit >= MARGIN
    }

    /** [q] laid along [r] and checked against the backwards reading; null when not believed. */
    fun find(q: Array<FloatArray>, r: Array<FloatArray>): Laying? {
        val l = lay(q, r) ?: return null
        val decoy = lay(q.reversedArray(), r)
        return l.takeIf { believed(it, decoy) }
    }

    // ---- The voice's reading, sentence by sentence ----

    /** A sentence the voice read: where it sits in its reading (samples) and in the book (characters). */
    class Said(val fromSample: Int, val toSample: Int, val fromChar: Int, val toChar: Int)

    /** The sample of the reading where book character [c] is said (linearly within its sentence); null when not in it. */
    fun sampleOf(said: List<Said>, c: Int): Double? = said.firstOrNull { c >= it.fromChar && c < it.toChar }?.let {
        it.fromSample + (it.toSample - it.fromSample) * (c - it.fromChar).toDouble() / maxOf(1, it.toChar - it.fromChar)
    }

    /** The book character said at sample [s] of the reading. */
    fun charOf(said: List<Said>, s: Double): Int {
        val it = said.firstOrNull { s >= it.fromSample && s < it.toSample } ?: return if (said.isEmpty()) 0 else if (s < said.first().fromSample) said.first().fromChar else said.last().toChar
        return (it.fromChar + (it.toChar - it.fromChar) * (s - it.fromSample) / maxOf(1, it.toSample - it.fromSample)).toInt()
    }

    /** A stretch of text cut into sentences with their book characters (from [base]), each short enough for a voice. */
    fun sentences(text: String, base: Int): List<Triple<Int, Int, String>> {
        val out = ArrayList<Triple<Int, Int, String>>()
        val rx = Regex("""[^.!?…]+[.!?…]+["”’)\]]*\s*|[^.!?…]+$""")
        for (m in rx.findAll(text)) {
            val s = m.value.trim()
            if (s.isEmpty()) continue
            if (s.length <= 400) out += Triple(base + m.range.first, base + m.range.last + 1, s)
            else { // A very long sentence: in pieces at commas or spaces.
                var at = 0
                while (at < m.value.length) {
                    var end = minOf(m.value.length, at + 300)
                    if (end < m.value.length) m.value.lastIndexOfAny(charArrayOf(',', ';', ' '), end).takeIf { it > at + 100 }?.let { end = it + 1 }
                    val piece = m.value.substring(at, end).trim()
                    if (piece.isNotEmpty()) out += Triple(base + m.range.first + at, base + m.range.first + end, piece)
                    at = end
                }
            }
        }
        return out
    }
}
