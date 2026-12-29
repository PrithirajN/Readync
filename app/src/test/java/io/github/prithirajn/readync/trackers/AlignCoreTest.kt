package io.github.prithirajn.readync.trackers

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Pause matching against generated narration with known sentence times (skipped when the files aren't there). */
class AlignCoreTest {
    private val dir = File(System.getenv("ALIGN_DATA") ?: "/tmp/claude-0/al")

    @Test fun pausesPinPlaces() { run(90.0, 60.0); run(150.0, 100.0) }

    private fun run(len: Double, at: Double) {
        assumeTrue(File(dir, "truth.txt").exists())
        val book = File(dir, "book.txt").readText()
        val lines = File(dir, "truth.txt").readLines().map { it.split(' ') }
        val pieces = ArrayList<AlignCore.Piece>()
        for (l in lines.filter { it[0] == "P" }) {
            val s = l[1].toInt(); val e = l[2].toInt()
            val text = book.substring(s, e)
            pieces += AlignCore.sentences(text, s, e, if (text.startsWith("CHAPTER")) AlignCore.BREAK else AlignCore.PARAGRAPH)
        }
        val tl = lines.filter { it[0] == "T" }
        val tc = IntArray(tl.size) { tl[it][1].toInt() }
        val tt = DoubleArray(tl.size) { tl[it][2].toDouble() }
        fun charAt(t: Double): Int { val i = tt.indexOfLast { it <= t }.coerceIn(0, tt.size - 2); return tc[i] + ((t - tt[i]) / (tt[i + 1] - tt[i]) * (tc[i + 1] - tc[i])).toInt() }
        fun timeAt(c: Int): Double { val i = tc.indexOfLast { it <= c }.coerceIn(0, tc.size - 2); return tt[i] + (c - tc[i]).toDouble() / (tc[i + 1] - tc[i]) * (tt[i + 1] - tt[i]) }
        val bytes = File(dir, "alice16.raw").readBytes()
        val pcm = ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        val rate = 16000
        val dur = lines.first { it[0] == "D" }[1].toDouble()
        val cps = book.length / dur
        val rnd = java.util.Random(11)
        var sure = 0; var good = 0; val errs = ArrayList<Double>(); var wrongSure = 0
        val n = 60
        val t0 = System.currentTimeMillis()
        repeat(n) {
            val tau = at + 5 + rnd.nextDouble() * (dur - len - 10)
            val from = tau - at
            val clip = pcm.copyOfRange((from * rate).toInt(), ((from + len) * rate).toInt())
            val gaps = AlignCore.gaps(clip, rate)
            val guess = charAt(from) + (rnd.nextGaussian() * 50 * cps).toInt()
            val fit = AlignCore.fit(pieces, gaps, len, guess, (120 * cps).toInt(), cps) ?: return@repeat
            val errA = Math.abs(fit.charAt(at) - charAt(tau)) / cps
            // And the other way: when is the sentence at tau heard?
            val errT = Math.abs(fit.timeAt(charAt(tau)) - at)
            if (fit.sure) { sure++; errs += errA; if (errA > 5) wrongSure++ }
            if (errA < 3) good++
            if (false) println("tau=%.0f gaps=%d score=%.1f/%.1f pins=%d par=%d sure=%s errChar=%.2fs errTime=%.2fs".format(tau, gaps.size, fit.score, fit.runnerUp, fit.pins.size, fit.paragraphs, fit.sure, errA, errT))
        }
        errs.sort()
        println("len $len: sure $sure/$n, within 3s $good/$n, wrong-but-sure $wrongSure, median err of sure %.2fs, 90th %.2fs, %d ms each".format(
            errs.getOrElse(errs.size / 2) { -1.0 }, errs.getOrElse((errs.size * 0.9).toInt()) { -1.0 }, (System.currentTimeMillis() - t0) / n))
    }
}
