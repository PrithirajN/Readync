package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.source.EpubText
import org.json.JSONObject
import java.io.File

/**
 * Exact places between an audiobook and its book (4 Dec), worked out on the phone:
 *
 * 1. By the narrator's pauses: a minute and a half of the audio around the place is fetched and
 *    its quiet stretches lined up with where the book's sentences and paragraphs end
 *    ([AlignCore]). Sure answers pin the place to the sentence; no model needed.
 * 2. By voice, when the pauses aren't sure (15 Dec): the phone's own offline voice reads the
 *    stretch of the book and its sound is laid along the narrator's ([VoiceMatch]); taken only
 *    when it clearly fits. Works on any phone with an offline voice for the book's language.
 * 3. By ear, when neither is sure: a few seconds are played to the on-device model
 *    (Gemma 4, which hears) and the words it takes down are found in the book.
 *
 * Every place found is kept as a match point for that audiobook ([Anchors.heard]), so later
 * places map through it even without listening again.
 */
object AudioAlign {
    /** A book's text as the pauses work: its pieces, its length in characters, and its chapters' starts. */
    class BookText(val pieces: List<AlignCore.Piece>, val total: Int, private val starts: IntArray, private val lengths: IntArray, private val book: EpubText.Book) {
        /** Book character of the place [frac] (0–1) of the way through chapter [spine]. */
        fun charIn(spine: Int, frac: Double): Int? = starts.getOrNull(spine)?.let { it + (frac.coerceIn(0.0, 1.0) * lengths[spine]).toInt() }

        /** The book's language, as its package file gives it. */
        val language: String? get() = book.language

        /** The book's visible text from character [from] to [to] (across chapters). */
        fun text(from: Int, to: Int): String {
            val sb = StringBuilder()
            for (i in starts.indices) {
                val s = starts[i]; val e = s + lengths[i]
                if (e <= from || s >= to || lengths[i] == 0) continue
                val ch = book.chapter(i) ?: continue
                sb.append(ch.textOf(maxOf(0, from - s), minOf(lengths[i], to - s))).append(' ')
            }
            return sb.toString()
        }
    }

    private val cache = object : LinkedHashMap<String, BookText>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BookText>?) = size > 2
    }

    private val BLOCK = Regex("""(?is)<(?:script|style|head)\b.*?</(?:script|style|head)>|<(/?)(p|div|h[1-6]|li|blockquote|br|tr|section|hr|dd|dt|figcaption)\b[^>]*>""")
    private val TAG = Regex("<[^>]+>")
    private val SPACE = Regex("\\s+")
    private val SCENE = Regex("""^[\s*#~•·◆◇§—–-]{1,12}$""")

    /** The book's text in pieces, by chapter: each chapter's blocks from its XHTML, cut at sentence ends and placed by visible characters. */
    fun bookText(key: String, bytes: ByteArray): BookText? = synchronized(cache) { cache[key] }
        ?: runCatching {
            val book = EpubText.open(bytes) ?: return null
            val lengths = IntArray(book.size) { book.chapter(it)?.length ?: 0 }
            val total = lengths.sum().takeIf { it > 0 } ?: return null
            val starts = IntArray(book.size).also { var run = 0; for (i in it.indices) { it[i] = run; run += lengths[i] } }
            val pieces = ArrayList<AlignCore.Piece>()
            for (i in 0 until book.size) {
                if (lengths[i] == 0) continue
                val html = book.html(i) ?: continue
                // The chapter's blocks: (text, a heading?), with scene breaks marked on the block before.
                val blocks = ArrayList<Pair<String, Boolean>>()
                val breakAfter = HashSet<Int>()
                var at = 0
                var heading = false
                fun take(raw: String) {
                    val s = SPACE.replace(unescape(TAG.replace(raw, " ")), " ").trim()
                    if (s.isEmpty()) return
                    if (SCENE.matches(s)) { if (blocks.isNotEmpty()) breakAfter += blocks.lastIndex; return }
                    blocks += s to heading
                }
                for (m in BLOCK.findAll(html)) {
                    take(html.substring(at, m.range.first))
                    at = m.range.last + 1
                    val tag = m.groupValues[2].lowercase()
                    if (tag.startsWith("h") && tag.length == 2) heading = m.groupValues[1].isEmpty()
                    if (tag == "hr" && blocks.isNotEmpty()) breakAfter += blocks.lastIndex
                }
                take(html.substring(at))
                val sum = blocks.sumOf { it.first.length }.takeIf { it > 0 } ?: continue
                var run = 0
                for ((bi, b) in blocks.withIndex()) {
                    val s = starts[i] + (lengths[i].toLong() * run / sum).toInt()
                    run += b.first.length
                    val e = starts[i] + (lengths[i].toLong() * run / sum).toInt()
                    val last = bi == blocks.lastIndex
                    val pause = if (b.second || last || bi in breakAfter) AlignCore.BREAK else AlignCore.PARAGRAPH
                    pieces += if (b.second) listOf(AlignCore.Piece(s, e, pause)) else AlignCore.sentences(b.first, s, e, pause)
                }
            }
            BookText(pieces.filter { it.end > it.start }, total, starts, lengths, book).also { bt -> synchronized(cache) { cache[key] = bt } }
        }.getOrNull()

    private fun unescape(s: String) = s.replace("&nbsp;", " ").replace("&#160;", " ").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&rsquo;", "’").replace("&lsquo;", "‘").replace("&rdquo;", "”")
        .replace("&ldquo;", "“").replace("&mdash;", "—").replace("&ndash;", "–").replace("&hellip;", "…").replace("&amp;", "&")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: "" }

    /** One audio file of an audiobook: where to fetch it, and where it sits in the whole, in seconds. */
    data class Part(val url: String, val start: Double, val duration: Double)

    /** Which part holds second [t], and where in it. */
    private fun partAt(parts: List<Part>, t: Double): Pair<Part, Double>? =
        parts.lastOrNull { it.start <= t }?.let { it to (t - it.start) }

    /** Characters a second near book character [c]: from the match points around it, else the whole book's pace. */
    private fun pace(points: List<Anchors.Anchor>, total: Int, duration: Double, c: Int): Double {
        val f = c.toDouble() / total
        val xs = listOf(Anchors.Anchor(0.0, 0.0)) + points + Anchors.Anchor(1.0, 1.0)
        val i = xs.indexOfLast { it.text <= f }.coerceIn(0, xs.size - 2)
        val dt = xs[i + 1].text - xs[i].text; val da = xs[i + 1].audio - xs[i].audio
        val local = if (dt > 0.002 && da > 0.002) dt * total / (da * duration) else 0.0
        val whole = total / duration
        return if (local in whole * 0.5..whole * 2.0) local else whole
    }

    /** How a place was found, for the log. */
    enum class By { PAUSES, VOICE, EAR }

    data class Found(val char: Int, val second: Double, val by: By)

    private const val CLIP = 90.0

    /**
     * Where in the audiobook (seconds) the narrator reaches book character [char], starting from
     * [guess] seconds. Null when neither the pauses nor the model are sure.
     */
    fun toAudio(bt: BookText, parts: List<Part>, headers: Map<String, String>, points: List<Anchors.Anchor>, duration: Double, char: Int, guess: Double): Found? {
        val cps = pace(points, bt.total, duration, char)
        val (part, local) = partAt(parts, guess) ?: return null
        val from = (local - CLIP / 2).coerceIn(0.0, maxOf(0.0, part.duration - CLIP))
        val pcm = AudioClip.read(part.url, headers, from, CLIP) ?: return null
        val len = pcm.size.toDouble() / AudioClip.RATE
        val fit = AlignCore.fit(bt.pieces, AlignCore.gaps(pcm, AudioClip.RATE), len, char - ((local - from) * cps).toInt(), (120 * cps).toInt(), cps)
        if (fit != null && fit.sure) {
            val t = fit.timeAt(char)
            if (t in 2.0..(len - 2.0)) return Found(char, part.start + from + t, By.PAUSES)
        }
        // By voice: the phone reads the stretch and its sound is laid along the narrator's.
        voiceToAudio(bt, pcm, char, cps)?.let { t -> if (t in 0.0..len) return Found(char, part.start + from + t, By.VOICE) }
        // By ear: a few seconds where it's thought to be, then a step to where the words say.
        var at = (if (fit != null && fit.sure) fit.timeAt(char) else local - from).coerceIn(0.0, len - 12)
        repeat(2) {
            val heard = hearAt(pcm, at, at + 12) ?: return null
            val c0 = AlignCore.locate(heard, bt.text(char - (90 * cps).toInt(), char + (90 * cps).toInt()), maxOf(0, char - (90 * cps).toInt())) ?: return null
            val t = at + (char - c0) / cps
            if (kotlin.math.abs(char - c0) / cps < 8 || t !in 0.0..(len - 12)) return Found(char, part.start + from + t.coerceIn(0.0, len), By.EAR)
            at = t
        }
        return null
    }

    /** The book character the narrator is at [second] seconds into the audiobook, starting from [guess] (a book character). */
    fun toText(bt: BookText, parts: List<Part>, headers: Map<String, String>, points: List<Anchors.Anchor>, duration: Double, second: Double, guess: Int): Found? {
        val cps = pace(points, bt.total, duration, guess)
        val (part, local) = partAt(parts, second) ?: return null
        val from = (local - 60).coerceIn(0.0, maxOf(0.0, part.duration - CLIP))
        val pcm = AudioClip.read(part.url, headers, from, CLIP) ?: return null
        val len = pcm.size.toDouble() / AudioClip.RATE
        val at = local - from
        val fit = AlignCore.fit(bt.pieces, AlignCore.gaps(pcm, AudioClip.RATE), len, guess - (at * cps).toInt(), (120 * cps).toInt(), cps)
        if (fit != null && fit.sure) return Found(fit.charAt(at), second, By.PAUSES)
        voiceToText(bt, pcm, at, guess, cps)?.let { return Found(it, second, By.VOICE) }
        val heard = hearAt(pcm, at, at + 10) ?: return null
        val span = (100 * cps).toInt()
        val c = AlignCore.locate(heard, bt.text(guess - span, guess + span), maxOf(0, guess - span)) ?: return null
        return Found(c, second, By.EAR)
    }

    // ---- By voice ----

    /** The book's sentences from character [from] to [to], ready for the voice. */
    private fun sentencesFor(bt: BookText, from: Int, to: Int): List<Triple<Int, Int, String>> =
        bt.pieces.filter { it.end > from && it.start < to }.flatMap { p ->
            val t = bt.text(p.start, p.end).trim()
            if (t.length <= 400) listOfNotNull(Triple(p.start, p.end, t).takeIf { t.isNotEmpty() }) else VoiceMatch.sentences(t, p.start)
        }

    /** The phone's voice reading [sentences]; null without an offline voice for the book's language. */
    private fun voiceRead(bt: BookText, sentences: List<Triple<Int, Int, String>>): Pair<ShortArray, List<VoiceMatch.Said>>? {
        if (sentences.isEmpty()) return null
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: return null
        val voice = runCatching { PhoneVoice.open(ctx, bt.language) }.getOrNull() ?: return null
        return try { runCatching { voice.read(sentences) }.getOrNull() } finally { voice.close() }
    }

    /** The second of [pcm] where the narrator says book character [char]: about 25 s of the book read and laid along the clip. */
    private fun voiceToAudio(bt: BookText, pcm: ShortArray, char: Int, cps: Double): Double? = runCatching {
        val (syn, said) = voiceRead(bt, sentencesFor(bt, char - (8 * cps).toInt(), char + (17 * cps).toInt())) ?: return null
        val l = VoiceMatch.find(VoiceMatch.print(syn), VoiceMatch.print(pcm)) ?: return null
        val s = VoiceMatch.sampleOf(said, char) ?: return null
        l.rowOf[(s / VoiceMatch.HOP).toInt().coerceIn(0, l.rowOf.lastIndex)] * VoiceMatch.STEP_S
    }.getOrNull()

    /**
     * The book character the narrator says at second [at] of [pcm]: 25 s of the clip around it laid
     * along the voice's reading of the book a minute each side of [guess].
     */
    private fun voiceToText(bt: BookText, pcm: ShortArray, at: Double, guess: Int, cps: Double): Int? = runCatching {
        val rate = VoiceMatch.RATE
        val a = ((at - 12) * rate).toInt().coerceIn(0, pcm.size); val b = ((at + 13) * rate).toInt().coerceIn(a, pcm.size)
        if (b - a < rate * 10) return null
        val (syn, said) = voiceRead(bt, sentencesFor(bt, guess - (60 * cps).toInt(), guess + (60 * cps).toInt())) ?: return null
        val l = VoiceMatch.find(VoiceMatch.print(pcm.copyOfRange(a, b)), VoiceMatch.print(syn)) ?: return null
        val row = ((at * rate - a) / VoiceMatch.HOP).toInt().coerceIn(0, l.rowOf.lastIndex)
        VoiceMatch.charOf(said, l.rowOf[row] * VoiceMatch.HOP.toDouble())
    }.getOrNull()

    /** What the on-device model hears from [from] to [to] seconds of [pcm]; null without a model that hears. */
    private fun hearAt(pcm: ShortArray, from: Double, to: Double): String? {
        val model = io.github.prithirajn.readync.ai.Ai.model() ?: return null
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: return null
        val f = AudioClip.wav(pcm, from, to, File(ctx.cacheDir, "listen.wav"))
        return try {
            model.listen(f.path, "Write down exactly the words spoken in this recording of an audiobook, in order. Only the words, nothing else.")
                ?.trim()?.takeIf { it.length > 10 }
        } finally { f.delete() }
    }

    // ---- When to listen ----

    /**
     * Whether a place moved enough since the last one worked out for this audiobook ([kind] "t"
     * reading, "a" listening) to be worth listening again, and notes it.
     */
    fun due(session: Session, id: String, kind: String, value: Double, enough: Double): Boolean {
        val all = session.data.optJSONObject("heardAt") ?: JSONObject()
        val o = all.optJSONObject(id) ?: JSONObject()
        val last = o.optDouble(kind, Double.NaN)
        if (!last.isNaN() && kotlin.math.abs(last - value) < enough) return false
        all.put(id, o.put(kind, value))
        session.put("heardAt", all)
        return true
    }
}
