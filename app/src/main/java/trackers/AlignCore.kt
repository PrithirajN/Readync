package io.github.prithirajn.readync.trackers

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Lining up a stretch of an audiobook with the book's text by the narrator's pauses (4 Dec).
 *
 * A narrator breathes between sentences, waits longer at the end of a paragraph and longer still
 * at a chapter or scene break. Those quiet stretches can be found in the audio from its loudness
 * alone (no speech recognition), and the book's text says where its sentences and paragraphs end
 * and how long each should take at the narrator's pace. Sliding the expected pattern along the
 * heard one (at a few speeds) finds where they agree; the matched pauses then pin places to the
 * sentence. Plain Kotlin, no Android, so it can be checked away from the phone.
 */
object AlignCore {
    /** What follows a stretch of text: the end of a sentence, a paragraph, or a heading or break. */
    const val SENTENCE = 1
    const val PARAGRAPH = 2
    const val BREAK = 3

    /** A stretch of the book's text the narrator reads without a planned pause, in characters from the book's start, and the pause after it. */
    data class Piece(val start: Int, val end: Int, val pause: Int)

    /** A quiet stretch in the audio: where it starts and how long it lasts, in seconds from the clip's start. */
    data class Gap(val at: Double, val len: Double)

    /** One place known on both sides: [time] seconds into the clip is [char] characters into the book. */
    data class Pin(val time: Double, val char: Int)

    /**
     * Where the clip sits in the book: [startChar] at its first moment, read at [cps] characters a
     * second, with the pauses that matched ([pins]). [score] against [runnerUp] (the best placement
     * clearly elsewhere) says how sure it is.
     */
    data class Fit(val startChar: Int, val cps: Double, val score: Double, val runnerUp: Double, val pins: List<Pin>, val paragraphs: Int) {
        /** Sure enough to use: several pauses agree and nothing else comes close. */
        val sure: Boolean get() = paragraphs >= 2 && pins.size >= 10 && score >= 5.5 && score - runnerUp >= 2.5

        /** The book character heard [t] seconds into the clip. */
        fun charAt(t: Double): Int {
            if (pins.isEmpty()) return startChar + (t * cps).toInt()
            val i = pins.indexOfLast { it.time <= t }
            if (i < 0) return pins[0].char - ((pins[0].time - t) * cps).toInt()
            if (i == pins.lastIndex) return pins[i].char + ((t - pins[i].time) * cps).toInt()
            val a = pins[i]; val b = pins[i + 1]
            if (b.char == a.char) return a.char
            return a.char + ((t - a.time) / (b.time - a.time) * (b.char - a.char)).toInt()
        }

        /** The moment in the clip the narrator reaches book character [c] (the start of speech there). */
        fun timeAt(c: Int): Double {
            if (pins.isEmpty()) return (c - startChar) / cps
            val i = pins.indexOfLast { it.char <= c }
            if (i < 0) return pins[0].time - (pins[0].char - c) / cps
            // At a pause's end the next sentence starts: take the last pin with that character.
            if (i == pins.lastIndex) return pins[i].time + (c - pins[i].char) / cps
            val a = pins[i]; val b = pins[i + 1]
            if (b.char == a.char) return b.time
            return a.time + (c - a.char).toDouble() / (b.char - a.char) * (b.time - a.time)
        }
    }

    // ---- The text ----

    private val SENTENCE_END = Regex("""[.!?…]+["'”’)\]]*\s+(?=["'“‘(\[]?\p{Lu}|["'“‘])""")

    /**
     * A paragraph's text cut at its sentence ends, as pieces placed in the book from [start] to
     * [end] (characters). The paragraph's own text may differ a little in length from its span
     * (spaces, entities), so cuts are placed in proportion.
     */
    fun sentences(text: String, start: Int, end: Int, last: Int): List<Piece> {
        val t = text.trim()
        if (t.isEmpty() || end <= start) return emptyList()
        val cuts = SENTENCE_END.findAll(t).map { it.range.last + 1 }.filter { it in 1 until t.length }.toList()
        val out = ArrayList<Piece>()
        var from = start
        for (cut in cuts) {
            val at = start + ((end - start).toLong() * cut / t.length).toInt()
            if (at > from) { out += Piece(from, at, SENTENCE); from = at }
        }
        out += Piece(from, end, last)
        return out
    }

    // ---- The audio ----

    /**
     * The quiet stretches in [pcm] (mono, [rate] samples a second): stretches of at least
     * [minLen] seconds well below the speech around them. The level that counts as quiet is set
     * from the clip itself, so a narrator's room noise or a soft voice don't matter.
     */
    fun gaps(pcm: ShortArray, rate: Int, minLen: Double = 0.16): List<Gap> {
        val hop = max(1, rate / 100)
        val n = pcm.size / hop
        if (n < 50) return emptyList()
        val db = DoubleArray(n)
        for (i in 0 until n) {
            var sum = 0.0
            val off = i * hop
            for (j in 0 until hop) { val v = pcm[off + j].toDouble(); sum += v * v }
            db[i] = 10 * log10(sum / hop + 1.0)
        }
        // A short running minimum-of-maxima smooths out single loud clicks in a pause.
        val smooth = DoubleArray(n) { i -> max(db[max(0, i - 1)], min(db[i], db[min(n - 1, i + 1)])) }
        val sorted = smooth.sortedArray()
        val floor = sorted[(n * 0.06).toInt()]
        val speech = sorted[(n * 0.85).toInt()]
        val quiet = floor + 0.32 * (speech - floor)
        val out = ArrayList<Gap>()
        var i = 0
        while (i < n) {
            if (smooth[i] < quiet) {
                var j = i
                while (j < n && smooth[j] < quiet) j++
                val len = (j - i) * hop.toDouble() / rate
                if (len >= minLen && i > 0 && j < n) out += Gap(i * hop.toDouble() / rate, len)
                i = j
            } else i++
        }
        return out
    }

    // ---- Lining them up ----

    /** How long a narrator usually waits after each kind of ending, in seconds. */
    private fun rest(kind: Int) = when (kind) { BREAK -> 1.8; PARAGRAPH -> 0.7; else -> 0.32 }

    private class Boundary(val time: Double, val kind: Int, val char: Int)

    /** The pauses expected in a clip of [length] seconds that starts at book character [c], read at [r] characters a second. */
    private fun expected(pieces: List<Piece>, c: Int, r: Double, length: Double): List<Boundary> {
        var i = pieceAt(pieces, c)
        if (i < 0) return emptyList()
        val out = ArrayList<Boundary>()
        var t = (pieces[i].end - c) / r
        while (i < pieces.size && t < length + 1.5) {
            val p = pieces[i]
            out += Boundary(t, p.pause, p.end)
            t += rest(p.pause)
            i++
            if (i < pieces.size) t += (pieces[i].end - pieces[i].start) / r
        }
        return out
    }

    private fun pieceAt(pieces: List<Piece>, c: Int): Int {
        var lo = 0; var hi = pieces.lastIndex
        if (hi < 0 || c < pieces[0].start || c >= pieces[hi].end) return -1
        while (lo < hi) { val mid = (lo + hi + 1) / 2; if (pieces[mid].start <= c) lo = mid else hi = mid - 1 }
        return lo
    }

    private class Scored(val score: Double, val pins: List<Pin>, val paragraphs: Int)

    private fun score(b: List<Boundary>, gaps: List<Gap>, length: Double, keepPins: Boolean): Scored {
        if (b.isEmpty()) return Scored(-1e9, emptyList(), 0)
        val times = DoubleArray(b.size) { b[it].time }
        val taken = BooleanArray(b.size)
        var s = 0.0
        var paragraphs = 0
        val pins = if (keepPins) ArrayList<Pin>() else null
        // Longest pauses first: they're the surest to be paragraph ends.
        for (g in gaps.sortedByDescending { it.len }) {
            if (g.at < 0.15 || g.at > length - 0.15) continue
            var k = java.util.Arrays.binarySearch(times, g.at).let { if (it < 0) -it - 1 else it }
            var best = -1; var bestD = Double.MAX_VALUE
            for (j in max(0, k - 2)..min(b.lastIndex, k + 1)) {
                val d = abs(times[j] - g.at)
                if (!taken[j] && d < bestD) { bestD = d; best = j }
            }
            val long = g.len >= 0.55
            val tol = if (long) 0.6 else 0.4
            if (best >= 0 && bestD < tol) {
                taken[best] = true
                val kind = b[best].kind
                val w = when {
                    long && kind >= PARAGRAPH -> { paragraphs++; 3.0 }
                    long -> 0.6
                    kind == SENTENCE -> 1.0
                    else -> 0.5
                }
                s += w * (1 - 0.5 * bestD / tol)
                pins?.let { it += Pin(g.at, b[best].char); it += Pin(g.at + g.len, b[best].char) }
            } else s -= if (long) 1.5 else 0.12
        }
        for (j in b.indices) if (!taken[j] && b[j].time in 0.3..(length - 0.3)) s -= if (b[j].kind >= PARAGRAPH) 1.5 else 0.25
        return Scored(s, pins?.sortedBy { it.time }.orEmpty(), paragraphs)
    }

    /**
     * Where a clip of [length] seconds with these [gaps] sits in the book, searching [radius]
     * characters either side of [guess] (the character thought to be at the clip's start), at
     * speeds around [cps] characters a second. Null when the text there is missing.
     */
    fun fit(pieces: List<Piece>, gaps: List<Gap>, length: Double, guess: Int, radius: Int, cps: Double): Fit? {
        if (pieces.isEmpty() || cps <= 0) return null
        val lo = max(pieces.first().start, guess - radius)
        val hi = min(pieces.last().end - 1, guess + radius)
        if (hi <= lo) return null
        val step = max(1, (cps * 0.1).toInt())
        data class Cand(val c: Int, val r: Double, val s: Double)
        val all = ArrayList<Cand>()
        var k = 0.82
        while (k <= 1.2001) {
            val r = cps * k
            var c = lo
            while (c <= hi) {
                all += Cand(c, r, score(expected(pieces, c, r, length), gaps, length, false).score)
                c += step
            }
            k += 0.03
        }
        val best = all.maxByOrNull { it.s } ?: return null
        // The best placement clearly elsewhere (more than three seconds of text away).
        val runnerUp = all.filter { abs(it.c - best.c) > cps * 3 }.maxOfOrNull { it.s } ?: -1e9
        // Fine-tune around the winner.
        var top = best
        for (dc in -step..step) for (dk in listOf(-0.015, 0.0, 0.015)) {
            val r = best.r * (1 + dk); val c = best.c + dc
            val s = score(expected(pieces, c, r, length), gaps, length, false).score
            if (s > top.s) top = Cand(c, r, s)
        }
        val sc = score(expected(pieces, top.c, top.r, length), gaps, length, true)
        return Fit(top.c, top.r, top.s, runnerUp, sc.pins, sc.paragraphs)
    }

    // ---- By ear ----

    private val WORD = Regex("""[\p{L}\p{N}]+(?:['’][\p{L}]+)?""")
    private fun norm(w: String) = w.lowercase().replace("’", "'").replace("'", "")

    /**
     * Where [heard] (words taken down from a recording) starts in [text], a stretch of the book
     * beginning at book character [offset]: the book character of its first word. Three-word runs
     * vote for a lining-up, so a few misheard words don't matter. Null when too little agrees.
     */
    fun locate(heard: String, text: String, offset: Int): Int? {
        val hw = WORD.findAll(heard).map { norm(it.value) }.filter { it.isNotEmpty() }.toList()
        if (hw.size < 4) return null
        val tm = WORD.findAll(text).toList()
        val tw = tm.map { norm(it.value) }
        val index = HashMap<String, MutableList<Int>>()
        for (i in 0 until tw.size - 2) index.getOrPut(tw[i] + " " + tw[i + 1] + " " + tw[i + 2]) { ArrayList() } += i
        val votes = HashMap<Int, Int>()
        for (i in 0 until hw.size - 2) index[hw[i] + " " + hw[i + 1] + " " + hw[i + 2]]?.forEach { j -> votes.merge(j - i, 1, Int::plus) }
        val (shift, n) = votes.maxByOrNull { it.value }?.toPair() ?: return null
        // Enough agreement, and a clear winner over any other lining-up.
        val second = votes.filterKeys { kotlin.math.abs(it - shift) > 3 }.values.maxOrNull() ?: 0
        if (n < 3 || n < (hw.size - 2) / 4 || n < second * 2) return null
        val first = shift.coerceIn(0, tm.lastIndex)
        return offset + tm[first].range.first
    }
}
