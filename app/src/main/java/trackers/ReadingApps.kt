package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("[^\\p{L}\\p{N}]+")

/*
 * Shared by the reading apps and servers linked like crosspoint-sync's connectors (Audiobookshelf,
 * Jellyfin, BookOrbit, BookFusion, Readest, Readwise Reader, Spotify, Micro.blog, another KOSync
 * server). Each one's own file follows crosspoint-sync's connector for the same service.
 */

/** Throws the right kind of error for a refused or failed answer from [name]. */
internal fun checkAnswer(r: HttpResponse, name: String, what: String = "", authOn403: Boolean = true) {
    when {
        r.code == 401 || (authOn403 && r.code == 403) -> throw AuthException("$name didn't accept the sign-in. Link it again.")
        r.code == 429 -> throw io.github.prithirajn.readync.net.BusyException("$name is busy (too many requests); will try again", io.github.prithirajn.readync.net.BusyException.retryAfter(r))
        r.code in 500..599 -> throw io.github.prithirajn.readync.net.BusyException("$name is having trouble (HTTP ${r.code}); will try again")
        !r.ok -> throw ServiceException("$name answered HTTP ${r.code}" + (if (what.isNotEmpty()) " $what" else "") +
            (serverReason(r.body)?.let { ": $it" } ?: ""))
    }
}

internal fun jsonOrNull(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()
internal fun jsonArrayOrNull(body: String): JSONArray? = runCatching { JSONArray(body) }.getOrNull()

/** Words of a title to tell whether a listed book could be it ("the", "of"… left out). */
internal fun titleWords(t: String): Set<String> =
    t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && it !in setOf("the", "and", "for", "book", "vol") }.toSet()

/** From a whole list of books (a library, a shelf): those sharing a title word with [title], for matching. */
internal fun likely(list: List<RemoteBook>, title: String): List<RemoteBook> {
    val want = titleWords(title)
    if (want.isEmpty()) return list.take(25)
    return list.filter { b -> titleWords(b.title).any { it in want } }
}

/** A position from 0–1, or from 0–100 when [hundred]. */
internal fun fraction(v: Double?, hundred: Boolean = false): Double? =
    v?.let { if (hundred) it / 100.0 else it }?.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0)

internal fun pct(f: Double?): Int? = f?.let { Math.round(it * 100).toInt().coerceIn(0, 100) }

/** Books a service has no EPUB for (audio only), so each sync doesn't ask again for an hour. */
private val noEpub = java.util.concurrent.ConcurrentHashMap<String, Long>()

/**
 * CrossPoint's exact place for [document] as a CFI in another copy of the book (downloaded with
 * [download], kept briefly under [key]), with the copy's own position. Null when there's no exact
 * place, no EPUB there, or the place lands somewhere else in that copy (another edition): then
 * only the percentage goes.
 */
internal fun exactIn(key: String, document: String, fraction: Double, download: () -> ByteArray?): EpubCfi.Position? {
    val exact = ExactPositions.of(document) ?: return null
    if ((noEpub[key] ?: 0L) > System.currentTimeMillis()) return null
    return runCatching {
        val book = EpubCfi.cached(key) { download() ?: throw EpubCfi.EpubException("no EPUB") }
        EpubCfi.position(book, exact.first).takeIf { kotlin.math.abs(it.inBook - fraction) <= 0.05 }
    }.onFailure { if (it.message?.contains("no EPUB") == true) noEpub[key] = System.currentTimeMillis() + 3_600_000 }.getOrNull()
}


/**
 * "Not the right spot?" for an audiobook: where your reading place matches a place in the
 * audiobook, kept per audiobook on the service's login. Reading and listening shares are then
 * mapped through it, in a straight line from the start to it and from it to the end: exact there,
 * proportional around it. (An EPUB's share counts every file by size, so on its own it runs ahead
 * of the narration by however much front matter there is.)
 */
object Anchors {
    data class Anchor(val text: Double, val audio: Double)

    /** A chapter (track) of an audiobook: where it starts and how long it is, in ms. */
    data class Track(val name: String, val startMs: Long, val durationMs: Long)

    /** An audiobook's tracks, its length, and where you're listening (ms into the book), when known. */
    data class Tracks(
        val tracks: List<Track>, val totalMs: Long, val positionMs: Long?,
        /** The server lines the book and the audiobook up itself, sentence by sentence (BookOrbit, with a read-along file). */
        val linedUp: Boolean = false,
    )

    fun of(session: Session, link: Link): Anchor? {
        val o = session.data.optJSONObject("anchors")?.optJSONObject(link.externalId ?: return null) ?: return null
        val t = o.optDouble("text", -1.0)
        val a = o.optDouble("audio", -1.0)
        return if (t > 0 && t < 1 && a > 0 && a < 1) Anchor(t, a) else null
    }

    fun set(session: Session, externalId: String, anchor: Anchor?) {
        val all = session.data.optJSONObject("anchors") ?: JSONObject()
        if (anchor == null) all.remove(externalId) else all.put(externalId, JSONObject().put("text", anchor.text).put("audio", anchor.audio))
        session.put("anchors", all)
        if (anchor != null) trustYours(session, externalId, anchor)
    }

    /**
     * Your "Not the right spot?" point wins over places found by listening: the ones on the wrong
     * side of it go. When the rest looked like another edition, they all go and listening starts
     * over from your point (it had stopped for this audiobook).
     */
    private fun trustYours(session: Session, externalId: String, yours: Anchor) {
        val before = heard(session, externalId)
        if (before.isEmpty()) return
        val wasOther = fit(before + yours, before).otherEdition
        val kept = if (wasOther) emptyList() else before.filter { agrees(it, yours) }
        if (kept.size == before.size) return
        val all = session.data.optJSONObject("heard") ?: JSONObject()
        all.put(externalId, JSONArray().also { arr -> kept.forEach { arr.put(JSONArray().put(it.text).put(it.audio)) } })
        session.put("heard", all)
        if (wasOther) session.data.optJSONObject("heardAt")?.let { at -> at.remove(externalId); session.put("heardAt", at) }
    }

    private fun agrees(a: Anchor, b: Anchor) = (a.text < b.text && a.audio < b.audio) || (a.text > b.text && a.audio > b.audio)

    private fun through(x: Double, from: Double, to: Double): Double {
        if (!(from > 0 && from < 1 && to > 0 && to < 1)) return x
        return if (x <= from) x * to / from else to + (x - from) * (1 - to) / (1 - from)
    }

    fun textToAudio(f: Double, a: Anchor?) = if (a == null) f else through(f, a.text, a.audio)
    fun audioToText(f: Double, a: Anchor?) = if (a == null) f else through(f, a.audio, a.text)

    // ---- Chapter by chapter ----

    /**
     * One audiobook chapter matched to one chapter of the book: [text] where that chapter starts in
     * the book (0–1), [audio] where its track starts in the audiobook (0–1). Places are mapped
     * chapter by chapter through these, so an intro, credits or a long foreword on one side only
     * doesn't push everything after it off.
     */
    data class ChapterPair(val track: Int, val chapter: Int, val text: Double, val audio: Double)

    /** What's kept per audiobook: the matched chapters, whether you set them yourself, and when they were worked out. */
    data class ChapterMap(val pairs: List<ChapterPair>, val manual: Boolean, val at: Long, val none: Boolean = false)

    fun chapterMap(session: Session, externalId: String?): ChapterMap? {
        val o = session.data.optJSONObject("chapterMaps")?.optJSONObject(externalId ?: return null) ?: return null
        val arr = o.optJSONArray("pairs") ?: JSONArray()
        val pairs = (0 until arr.length()).mapNotNull { i ->
            val p = arr.optJSONArray(i) ?: return@mapNotNull null
            ChapterPair(p.optInt(0), p.optInt(1), p.optDouble(2), p.optDouble(3)).takeIf { !it.text.isNaN() && !it.audio.isNaN() }
        }
        return ChapterMap(pairs, o.optBoolean("manual"), o.optLong("at"), o.optBoolean("none"))
    }

    fun setChapterMap(session: Session, externalId: String, map: ChapterMap?) {
        val all = session.data.optJSONObject("chapterMaps") ?: JSONObject()
        if (map == null) all.remove(externalId) else all.put(externalId, JSONObject()
            .put("pairs", JSONArray().also { a -> map.pairs.forEach { p -> a.put(JSONArray().put(p.track).put(p.chapter).put(p.text).put(p.audio)) } })
            .put("manual", map.manual).put("at", map.at).put("none", map.none))
        session.put("chapterMaps", all)
    }

    private val numberWords = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
    private val romans = Regex("^(?=[ivxlc]+$)c{0,3}(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})$")

    internal fun roman(s: String): Int? {
        if (!romans.matches(s)) return null
        val v = mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100)
        var total = 0
        for (i in s.indices) { val a = v[s[i]]!!; val b = s.getOrNull(i + 1)?.let { v[it] } ?: 0; total += if (a < b) -a else a }
        return total.takeIf { it > 0 }
    }

    /** A chapter title as (its number, its other words): "04 - Chapter Four: The Storm" -> (4, {storm}). */
    internal fun key(title: String): kotlin.Pair<Int?, Set<String>> {
        val words = title.lowercase().split(RX_1).filter { it.isNotEmpty() }
        var number: Int? = null
        val rest = LinkedHashSet<String>()
        for ((i, w) in words.withIndex()) {
            val n = w.toIntOrNull() ?: numberWords.indexOf(w).takeIf { it >= 0 } ?: (if (i > 0 && words[i - 1] in setOf("chapter", "part", "book")) roman(w) else null)
            // The number after "Chapter" wins over a track's own leading number.
            if (n != null) { if (number == null || (i > 0 && words[i - 1] == "chapter")) number = n; continue }
            if (w !in setOf("chapter", "ch", "the", "a", "an", "of", "and", "track", "part")) rest += w
        }
        return number to rest
    }

    private val FILE_NAMED = Regex("(?i)^(track|file|disc|cd|part)\\s*\\d+\\b|\\b\\d+\\s*(of|/)\\s*\\d+\\b")
    private val AUDIO_ONLY = Regex("(?i)opening credits|closing credits|^credits$|introduction by the narrator|audible|copyright|end credits|dedication|epigraph|about the author|^intro$|^outro$")

    /**
     * Audiobook tracks matched to the book's chapters, in order, by their titles: the same number
     * (and a shared word when both have more than the number), or the same words ("Prologue").
     * Null when fewer than two match (tracks named "Track 01" or "Part 1 of 12" say nothing).
     */
    fun matchChapters(tracks: Tracks, headings: List<io.github.prithirajn.readync.source.EpubText.Heading>): List<ChapterPair>? {
        if (tracks.totalMs <= 0 || tracks.tracks.size < 2 || headings.size < 2) return null
        // An audiobook can number its chapters off by one or two from the book (its "Chapter 001" an
        // intro, 15 Dec: This Is How You Lose the Time War's "Chapter 008" is the book's Chapter 7).
        // Each shift is tried. Where they line up isn't enough (front matter the narrator skips moves the
        // book ahead too): the right pairing is the one where each chapter takes as long to hear as its
        // length in the book says, so chapters of different lengths tell the shifts apart.
        val tries = (-3..3).mapNotNull { k -> matchChapters(tracks, headings, k)?.let { k to it } }
        if (tries.isEmpty()) return null
        val most = tries.maxOf { it.second.size }
        return tries.filter { it.second.size >= most * 0.7 }
            .minWithOrNull(compareBy({ uneven(it.second, tracks, headings) }, { kotlin.math.abs(it.first) }))?.second
    }

    /**
     * How unevenly the matched chapters' listening times follow their lengths in the book: the spread
     * (coefficient of variation) of seconds per share of the book. Small when each audio chapter is its book chapter.
     */
    internal fun uneven(pairs: List<ChapterPair>, tracks: Tracks, headings: List<io.github.prithirajn.readync.source.EpubText.Heading>): Double {
        val starts = headings.map { it.share }.sorted()
        val rates = pairs.mapNotNull { p ->
            val dur = tracks.tracks.getOrNull(p.track)?.durationMs?.takeIf { it > 0 } ?: return@mapNotNull null
            val next = starts.firstOrNull { it > p.text + 1e-9 } ?: return@mapNotNull null
            val len = next - p.text
            if (len <= 0.002) null else dur / len
        }
        if (rates.size < 3) return 0.0
        val mean = rates.average()
        val sd = kotlin.math.sqrt(rates.sumOf { (it - mean) * (it - mean) } / rates.size)
        return sd / mean
    }

    /** [matchChapters] with the audiobook's chapter numbers taken as [shift] more than the book's. */
    private fun matchChapters(tracks: Tracks, headings: List<io.github.prithirajn.readync.source.EpubText.Heading>, shift: Int): List<ChapterPair>? {
        val keys = headings.map { key(it.title) }
        val out = ArrayList<ChapterPair>()
        var from = 0
        for ((ti, t) in tracks.tracks.withIndex()) {
            // Credits and the like, and tracks named by file ("Track 07", "Part 1 of 12", "Disc 2"), which say nothing about chapters.
            if (AUDIO_ONLY.containsMatchIn(t.name) || FILE_NAMED.containsMatchIn(t.name.trim())) continue
            val (tn, tw) = key(t.name)
            if (tn == null && tw.isEmpty()) continue
            val hit = (from until headings.size).firstOrNull { hi ->
                val (hn, hw) = keys[hi]
                when {
                    tn != null && hn != null -> tn - shift == hn && (tw.isEmpty() || hw.isEmpty() || tw.any { it in hw })
                    tn == null && hn == null -> shift == 0 && tw.isNotEmpty() && tw == hw
                    else -> false
                }
            } ?: continue
            val audio = t.startMs.toDouble() / tracks.totalMs
            // A match that puts the two far apart is a wrong one (the same number in another part of the book).
            if (kotlin.math.abs(audio - headings[hit].share) > 0.2) continue
            // Both sides keep moving forward.
            if (out.isNotEmpty() && (audio <= out.last().audio || headings[hit].share <= out.last().text)) continue
            out += ChapterPair(ti, headings[hit].spine, headings[hit].share, audio)
            from = hit + 1
        }
        return out.takeIf { it.size >= 2 }
    }

    /** Places found by listening ([AudioAlign]) for this audiobook, oldest first. */
    fun heard(session: Session, externalId: String?): List<Anchor> {
        val arr = session.data.optJSONObject("heard")?.optJSONArray(externalId ?: return emptyList()) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONArray(i)?.let { Anchor(it.optDouble(0), it.optDouble(1)) } }
            .filter { it.text > 0 && it.text < 1 && it.audio > 0 && it.audio < 1 }
    }

    /** Keeps a place found by listening; the newest win where they'd cross, and the last 40 are kept. */
    fun addHeard(session: Session, externalId: String, a: Anchor) {
        val kept = heard(session, externalId).filter { (it.text < a.text && it.audio < a.audio) || (it.text > a.text && it.audio > a.audio) }
            .filter { kotlin.math.abs(it.text - a.text) > 0.0005 }.takeLast(39) + a
        val all = session.data.optJSONObject("heard") ?: JSONObject()
        all.put(externalId, JSONArray().also { arr -> kept.forEach { arr.put(JSONArray().put(it.text).put(it.audio)) } })
        session.put("heard", all)
    }

    /** Every point places are mapped through for this audiobook: your "Not the right spot?" one, the places found by listening, and its matched chapters, in that order of trust. */
    fun points(session: Session, link: Link): List<Anchor> {
        val chapters = chapterMap(session, link.externalId)?.pairs.orEmpty().map { Anchor(it.text, it.audio) }
        val kept = ArrayList<Anchor>()
        of(session, link)?.let { kept += it }
        // Places heard in what looks like another edition would pull everything off; your point and the chapters still count.
        if (!otherEdition(session, link)) for (a in heard(session, link.externalId).asReversed()) if (kept.all { agrees(a, it) }) kept += a
        for (a in chapters) if (kept.all { agrees(a, it) }) kept += a
        return kept.filter { it.text > 0 && it.text < 1 && it.audio > 0 && it.audio < 1 }.sortedBy { it.text }
            .fold(ArrayList<Anchor>()) { acc, a -> if (acc.isEmpty() || (a.text > acc.last().text && a.audio > acc.last().audio)) acc += a; acc }
    }

    // ---- Do the places found by listening agree? (15 Dec) ----

    /**
     * How well the places found by listening agree: each of [checked] is held against lines
     * through the other [points] around it (your point, the other places heard, the chapters; the
     * two nearest on each side, so one stray place doesn't count against its neighbours), and
     * [agree] of them fall near one. "Near" grows with the gap to the points it's held against,
     * since narration speeds up and slows down between two points far apart.
     */
    data class Fit(val checked: Int, val agree: Int) {
        val share: Double get() = if (checked == 0) 1.0 else agree.toDouble() / checked
        /** Most places heard don't fit the rest: likely another edition (abridged, another translation) than the book's copy. */
        val otherEdition: Boolean get() = checked >= EDITION_MIN && share < EDITION_SHARE
    }

    /** At least this far off is still near (0.4% of the audiobook, about 2½ minutes of a 10-hour one). */
    internal const val NEAR_MIN = 0.004
    /** And near grows by this share of the gap to the points a place is held against. */
    internal const val NEAR_PER_GAP = 0.08
    /** Places heard needed before calling it another edition. */
    internal const val EDITION_MIN = 5
    /** Fewer than this share of them fitting is another edition. */
    internal const val EDITION_SHARE = 0.5

    private fun inBook(a: Anchor) = a.text > 0 && a.text < 1 && a.audio > 0 && a.audio < 1

    /** [checked] (each one of [points]) held against the rest of [points]. */
    fun fit(points: List<Anchor>, checked: List<Anchor>): Fit {
        var ok = 0
        for (c in checked) {
            val others = points.filter { it != c && inBook(it) }.sortedBy { it.text }
                .fold(ArrayList<Anchor>()) { acc, a -> if (acc.isEmpty() || (a.text > acc.last().text && a.audio > acc.last().audio)) acc += a; acc }
            val below = (listOf(Anchor(0.0, 0.0)) + others.filter { it.text < c.text }).takeLast(2)
            val above = (others.filter { it.text > c.text } + Anchor(1.0, 1.0)).take(2)
            val fits = below.any { b ->
                above.any { a ->
                    val line = b.audio + (c.text - b.text) * (a.audio - b.audio) / (a.text - b.text)
                    kotlin.math.abs(line - c.audio) <= maxOf(NEAR_MIN, NEAR_PER_GAP * minOf(c.text - b.text, a.text - c.text))
                }
            }
            if (fits) ok++
        }
        return Fit(checked.size, ok)
    }

    /** How the places found by listening for this audiobook agree with the rest of its points. */
    fun fit(session: Session, link: Link): Fit {
        val heard = heard(session, link.externalId)
        val rest = listOfNotNull(of(session, link)) + chapterMap(session, link.externalId)?.pairs.orEmpty().map { Anchor(it.text, it.audio) }
        return fit(rest + heard, heard)
    }

    /** The audiobook looks like another edition than the book: listening stops for it until you pick "Not the right spot?". */
    fun otherEdition(session: Session, link: Link): Boolean = fit(session, link).otherEdition

    private fun piecewise(x: Double, xs: List<Double>, ys: List<Double>): Double {
        val px = listOf(0.0) + xs + 1.0
        val py = listOf(0.0) + ys + 1.0
        val v = x.coerceIn(0.0, 1.0)
        for (i in 1 until px.size) if (v <= px[i]) {
            val span = px[i] - px[i - 1]
            return if (span <= 0) py[i] else py[i - 1] + (v - px[i - 1]) * (py[i] - py[i - 1]) / span
        }
        return 1.0
    }

    fun textToAudio(f: Double, points: List<Anchor>) = if (points.isEmpty()) f else piecewise(f, points.map { it.text }, points.map { it.audio })
    fun audioToText(f: Double, points: List<Anchor>) = if (points.isEmpty()) f else piecewise(f, points.map { it.audio }, points.map { it.text })

    /** Chapter matches made before this (15 Dec 2026) didn't try shifted chapter numbers. */
    private const val SHIFT_TRIED_AT = 1_797_350_000L

    /** Worked out again after this long when nothing matched (a copy of the book may have come in since). */
    private const val RETRY_SEC = 3 * 24 * 3600L

    /**
     * Matches this audiobook's chapters to the book's, once (kept on the login), from [tracks] and
     * the book's EPUB from [epub] (the audiobook server's own ebook, or the copy kept on this phone).
     * Nothing is downloaded from the audiobook. Chapters you matched yourself are left as they are.
     */
    fun ensureChapters(session: Session, link: Link, tracks: () -> Tracks?, epub: () -> ByteArray?) {
        val id = link.externalId ?: return
        val now = System.currentTimeMillis() / 1000
        val have = chapterMap(session, id)
        // Matches made before shifted chapter numbers were tried (15 Dec) are worked out again once.
        if (have != null && (have.manual || ((!have.none || now - have.at < RETRY_SEC) && have.at >= SHIFT_TRIED_AT))) return
        val pairs = runCatching {
            val bytes = epub() ?: return@runCatching null
            val t = tracks() ?: return@runCatching null
            matchChapters(t, io.github.prithirajn.readync.source.EpubText.outline(bytes))
        }.getOrNull()
        setChapterMap(session, id, ChapterMap(pairs.orEmpty(), manual = false, at = now, none = pairs == null))
    }

    // ---- CrossPoint's percentage and the book's characters (15 Dec) ----

    /** Whether a book is read on CrossPoint (its percentage is by file size); set by the sync engine. */
    @Volatile var onCrossPoint: ((String) -> Boolean)? = null

    private val scales = object : LinkedHashMap<String, Pair<Long, io.github.prithirajn.readync.source.EpubText.Scale?>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, io.github.prithirajn.readync.source.EpubText.Scale?>>?) = size > 6
    }

    /**
     * The scale between characters and CrossPoint's percentage for [document], from its copy on this
     * phone; null for a book not read on CrossPoint, or with no copy (then both are taken as the same).
     */
    private fun scaleOf(document: String): io.github.prithirajn.readync.source.EpubText.Scale? {
        if (onCrossPoint?.invoke(document) != true) return null
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: return null
        val copy = io.github.prithirajn.readync.source.BookCopies.get(ctx, document) ?: return null
        synchronized(scales) { scales[document]?.takeIf { it.first == copy.at }?.let { return it.second } }
        val sc = phoneCopy(document)?.let { io.github.prithirajn.readync.source.EpubText.scale(it) }
        synchronized(scales) { scales[document] = copy.at to sc }
        return sc
    }

    /** Your reader's percentage for [document] as a share of the book's characters (the mapping's measure). */
    fun readerToChars(document: String, f: Double): Double = scaleOf(document)?.toChars(f) ?: f

    /** A share of the book's characters as your reader's percentage for [document]. */
    fun charsToReader(document: String, f: Double): Double = scaleOf(document)?.toReader(f) ?: f

    /** The copy of [document] kept on this phone (Catalogs › keep a copy), if there is one. */
    fun phoneCopy(document: String): ByteArray? {
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: return null
        val c = io.github.prithirajn.readync.source.BookCopies.get(ctx, document) ?: return null
        return runCatching { java.io.File(io.github.prithirajn.readync.source.BookCopies.dir(ctx), c.file).readBytes() }.getOrNull()
    }
}
// ---- Bringing in books read only in a reading app (their own library) ----

/** A field's text, or null when missing, null or blank. */
internal fun JSONObject.textOf(k: String): String? = if (!has(k) || isNull(k)) null else optString(k, "").trim().takeIf { it.isNotEmpty() }

/** A field's number, or null. */
internal fun JSONObject.numOf(k: String): Double? = if (!has(k) || isNull(k)) null else (opt(k) as? Number)?.toDouble() ?: optString(k).toDoubleOrNull()

/** The objects in a JSON array (skipping anything else). */
internal fun JSONArray?.objs(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/**
 * When [id]'s place [value] was first seen as it is now (unix seconds), for services that give no
 * time with a place: a change is dated when this app first sees it. Kept in [session] under [key].
 */
internal fun seenSince(session: Session, key: String, id: String, value: String): Long {
    val seen = session.data.optJSONObject(key) ?: JSONObject()
    val was = seen.optJSONObject(id)
    if (was != null && was.optString("v") == value) return was.optLong("at")
    val at = System.currentTimeMillis() / 1000
    session.put(key, seen.put(id, JSONObject().put("v", value).put("at", at)))
    return at
}

/**
 * Books once listed as being read there, so one that leaves its "continue reading" list (finished,
 * put down) is still looked up. Adds [now] and gives back the earlier ones not in it (newest 200 kept).
 */
internal fun earlierListed(session: Session, key: String, now: Collection<String>): List<String> {
    val old = session.data.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    val all = (now + old).distinct().take(200)
    if (all != old) session.put(key, JSONArray(all))
    return old.filter { it !in now }
}
