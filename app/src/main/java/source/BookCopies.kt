package io.github.prithirajn.readync.source

import android.content.Context
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.sync.Matcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\\s+")
private val RX_2 = Regex("(?<=[.!?…])\\s+")
private val RX_3 = Regex("\\s*(?:,|&|\\band\\b|;)\\s*")

/**
 * The app's own copies of books (EPUBs found on your OPDS catalogs), kept in its private storage
 * and never shown in Downloads or to other apps. They're read for the words around a passage: the
 * real text above and below a quote in Quote Studio's book photo, and Fable's book-photo quotes.
 *
 * Books you're reading get a copy on their own (one a sync, each tried at most every few days)
 * while "Keep copies of books you're reading" is on; any book can be given one from its ⋯ menu.
 */
object BookCopies {

    data class Copy(
        val document: String,
        val file: String,
        val server: String,
        val title: String,
        val size: Long,
        val at: Long,
        /** How it was checked to be this book ("5 of 6 of your highlights are in it"). */
        val checked: String? = null,
    )

    /** Why a copy couldn't be had. */
    open class CopyException(message: String) : Exception(message)

    /** A downloaded file that turned out not to be the book (thrown away; the next match is tried). */
    class WrongBook(message: String) : CopyException(message)

    private const val PREFS = "bookcopies"
    private const val RETRY_SEC = 3 * 24 * 3600L

    @Volatile var appContext: Context? = null

    private val _copies = MutableStateFlow<Map<String, Copy>>(emptyMap())
    val copies: StateFlow<Map<String, Copy>> = _copies
    private var loaded = false

    /** Where a book's copy stands: being looked for, downloading, kept, or why it couldn't be had. */
    data class Status(val state: String, val message: String? = null, val at: Long = System.currentTimeMillis() / 1000, val done: Long = 0, val total: Long = 0) {
        companion object { const val LOOKING = "looking"; const val DOWNLOADING = "downloading"; const val KEPT = "kept"; const val FAILED = "failed" }
    }

    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    /** The latest for each book (this session, plus the last failure kept from earlier ones). */
    val status: StateFlow<Map<String, Status>> = _status

    private fun setStatus(document: String, st: Status?) {
        _status.value = if (st == null) _status.value - document else _status.value + (document to st)
    }

    /** The last time [document] couldn't be found, and why (kept between runs). */
    fun lastFailure(context: Context, document: String): Status? {
        _status.value[document]?.takeIf { it.state == Status.FAILED }?.let { return it }
        val p = prefs(context)
        val why = p.getString("why:$document", null) ?: return null
        return Status(Status.FAILED, why, p.getLong("tried:$document", 0))
    }

    /** Told when a sync keeps a copy (or can't), to say so in a notification. */
    @Volatile var onBackground: ((Book, Copy?, String?) -> Unit)? = null

    /** Books being fetched right now (by document), for the menus to say so. */
    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy

    fun install(context: Context) {
        appContext = context.applicationContext
        load(context)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun dir(context: Context): File = File(context.filesDir, "book-copies").apply { mkdirs() }

    @Synchronized
    fun load(context: Context): Map<String, Copy> {
        if (loaded) return _copies.value
        val raw = prefs(context).getString("copies", null)
        val out = LinkedHashMap<String, Copy>()
        runCatching {
            val a = JSONArray(raw ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val c = Copy(o.getString("document"), o.getString("file"), o.optString("server"), o.optString("title"), o.optLong("size"), o.optLong("at"), o.optString("checked").ifBlank { null })
                if (File(dir(context), c.file).isFile) out[c.document] = c
            }
        }
        // Entries for the same book used to get a file each (the same download copied, or fetched
        // again): those that are the same file (same catalog entry, server and size) now share one,
        // and the spare files go.
        val firstOf = HashMap<String, String>()
        var merged = false
        for ((doc, c) in out.entries.toList()) {
            val k = "${c.server}|${c.title.lowercase()}|${c.size}"
            val keep = firstOf[k]
            if (keep == null) { firstOf[k] = c.file; continue }
            if (keep != c.file) {
                runCatching { File(dir(context), c.file).delete() }
                out[doc] = c.copy(file = keep)
                merged = true
            }
        }
        _copies.value = out
        loaded = true
        if (merged) save(context, out)
        return out
    }

    /** Whether any entry other than [document] still uses [file]. */
    private fun shared(all: Map<String, Copy>, file: String, document: String): Boolean = all.any { (d, c) -> d != document && c.file == file }

    @Synchronized
    private fun save(context: Context, all: Map<String, Copy>) {
        val a = JSONArray()
        for (c in all.values) a.put(JSONObject().put("document", c.document).put("file", c.file).put("server", c.server).put("title", c.title).put("size", c.size).put("at", c.at).put("checked", c.checked ?: ""))
        prefs(context).edit().putString("copies", a.toString()).apply()
        _copies.value = all
    }

    /** Whether books you're reading get a copy on their own. On unless turned off. */
    fun auto(context: Context): Boolean = prefs(context).getBoolean("auto", true)

    fun setAuto(context: Context, on: Boolean) { prefs(context).edit().putBoolean("auto", on).apply() }

    fun get(context: Context, document: String): Copy? = load(context)[document]

    fun has(context: Context, document: String): Boolean = get(context, document) != null

    /** What the copies take up (a file shared by several entries for the same book counted once). */
    fun totalSize(context: Context): Long = load(context).values.distinctBy { it.file }.sumOf { it.size }

    fun remove(context: Context, document: String) {
        val all = LinkedHashMap(load(context))
        val c = all.remove(document) ?: return
        if (!shared(all, c.file, document)) File(dir(context), c.file).delete()
        synchronized(opened) { opened.remove(document) }
        setStatus(document, null)
        save(context, all)
    }

    /** Removes the file [file] and every entry using it (the same book under several entries). */
    fun removeFile(context: Context, file: String) {
        for ((d, c) in load(context).entries.toList()) if (c.file == file) remove(context, d)
    }

    fun removeAll(context: Context) {
        for (d in load(context).keys.toList()) remove(context, d)
    }

    // ---- reading a copy ----

    private val opened = object : LinkedHashMap<String, EpubText.Book>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EpubText.Book>?) = size > 2
    }

    /** The copy's chapters (titles and where each starts), for reading it in the reading room. Blocking. */
    fun outline(context: Context, document: String): List<EpubText.Heading> {
        val c = get(context, document) ?: return emptyList()
        val bytes = runCatching { File(dir(context), c.file).readBytes() }.getOrNull() ?: return emptyList()
        return EpubText.outline(bytes)
    }

    /** The copy of [document], opened (the last two are kept open). */
    fun open(context: Context, document: String): EpubText.Book? {
        synchronized(opened) { opened[document]?.let { return it } }
        val c = get(context, document) ?: return null
        val bytes = runCatching { File(dir(context), c.file).readBytes() }.getOrNull() ?: return null
        val book = EpubText.open(bytes) ?: return null
        synchronized(opened) { opened[document] = book }
        return book
    }

    /**
     * The text around [quote] in [document]'s copy: about [chars] characters before it, the quote,
     * and as much after, cut at sentence ends so it starts and stops cleanly. Null with no copy, or
     * when the passage isn't found exactly once. Blocking.
     */
    fun around(context: Context, document: String, quote: String, spine: Int? = null, chars: Int = 900, percent: Double? = null): String? {
        val q = quote.trim()
        if (q.length < 8) return null
        val book = open(context, document) ?: return null
        // Found even when the words come up more than once in the book (a line the title is taken from).
        val place = runCatching { EpubText.findNear(book, q, spine?.takeIf { it >= 0 }, percent) }.getOrNull() ?: return null
        val ch = book.chapter(place.spine) ?: return null
        val beforeRaw = ch.textOf((place.start - chars).coerceAtLeast(0), place.start)
        val afterRaw = ch.textOf(place.end, (place.end + chars).coerceAtMost(ch.length))
        val middle = ch.textOf(place.start, place.end)
        // Start after a sentence end, stop at one.
        val before = if (place.start - chars > 0) {
            val cut = Regex("[.!?…][\"”’)]?\\s+").findAll(beforeRaw).firstOrNull()?.range?.last
            if (cut != null && cut < beforeRaw.length - 40) beforeRaw.substring(cut + 1) else beforeRaw.substringAfter(' ')
        } else beforeRaw
        val after = if (place.end + chars < ch.length) {
            val cut = Regex("[.!?…][\"”’)]?(?=\\s)").findAll(afterRaw).lastOrNull()?.range?.last
            if (cut != null && cut > 40) afterRaw.substring(0, cut + 1) else afterRaw.substringBeforeLast(' ')
        } else afterRaw
        fun tidy(s: String) = s.replace(RX_1, " ")
        return (tidy(before) + tidy(middle) + tidy(after)).trim().takeIf { it.length > q.length + 20 }
    }

    /**
     * What comes just before [quote] in [document]'s copy (about [chars] characters, starting at a
     * sentence), and its chapter's title: what a caption needs to know what the passage is about,
     * with nothing from after it. Null with no copy, or when the passage isn't found. Blocking.
     */
    fun before(context: Context, document: String, quote: String, spine: Int? = null, chars: Int = 1200, percent: Double? = null): Pair<String, String?>? {
        val q = quote.trim()
        if (q.length < 8) return null
        val book = open(context, document) ?: return null
        val place = runCatching { EpubText.findNear(book, q, spine?.takeIf { it >= 0 }, percent) }.getOrNull() ?: return null
        val ch = book.chapter(place.spine) ?: return null
        val raw = ch.textOf((place.start - chars).coerceAtLeast(0), place.start)
        val text = if (place.start - chars > 0) {
            val cut = Regex("[.!?…][\"”’)]?\\s+").findAll(raw).firstOrNull()?.range?.last
            if (cut != null && cut < raw.length - 40) raw.substring(cut + 1) else raw.substringAfter(' ')
        } else raw
        val tidy = text.replace(RX_1, " ").trim()
        if (tidy.length < 40) return null
        // Its chapter's name from the contents, when the book has one ("Chapter 12", "The Butcher's Masquerade").
        val title = runCatching {
            val c = get(context, document) ?: return@runCatching null
            EpubText.outline(File(dir(context), c.file).readBytes()).firstOrNull { it.spine == place.spine }?.title
        }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 80 }
        return tidy to title
    }

    /**
     * Where a reading position ([upTo], 0–1) falls in [book]: its chapter and how far into it, counted
     * by the chapters' lengths the way a reader's position runs.
     */
    private fun placeOf(book: EpubText.Book, upTo: Double): Pair<Int, Int> {
        val lengths = (0 until book.size).map { book.chapter(it)?.length ?: 0 }
        val total = lengths.sum().coerceAtLeast(1)
        var left = (total * upTo.coerceIn(0.0, 1.0)).toLong()
        for ((i, n) in lengths.withIndex()) {
            if (left <= n) return i to left.toInt()
            left -= n
        }
        return (book.size - 1).coerceAtLeast(0) to (lengths.lastOrNull() ?: 0)
    }

    /**
     * The book's words just before [upTo] in this phone's copy (about [chars] characters, across
     * chapter ends when the place is near a chapter's start), with the chapter's title. Nothing from
     * after the place. Null with no copy. Blocking.
     */
    /** Sentences of the book (up to [upTo] of the way through) that match [pattern], at most [max] of them. */
    fun sentencesMatching(context: Context, document: String, pattern: Regex, upTo: Double = 1.0, max: Int = 60): List<String> {
        val book = open(context, document) ?: return emptyList()
        val last = ((book.spine.size - 1) * upTo).toInt().coerceIn(0, (book.spine.size - 1).coerceAtLeast(0))
        val out = ArrayList<String>()
        for (i in 0..last) {
            val ch = book.chapter(i) ?: continue
            val text = ch.textOf(0, ch.length).replace(RX_1, " ")
            for (sn in text.split(RX_2)) {
                if (sn.length in 20..400 && pattern.containsMatchIn(sn)) { out += sn.trim(); if (out.size >= max) return out }
            }
        }
        return out
    }

    fun textBefore(context: Context, document: String, upTo: Double, chars: Int = 6000): Pair<String, String?>? {
        val book = open(context, document) ?: return null
        val (spine, at) = placeOf(book, upTo)
        val pieces = ArrayList<String>()
        var need = chars
        var i = spine
        var end = at
        while (i >= 0 && need > 0) {
            val ch = book.chapter(i)
            if (ch != null) {
                val stop = end.coerceAtMost(ch.length)
                val start = (stop - need).coerceAtLeast(0)
                val t = ch.textOf(start, stop).replace(RX_1, " ").trim()
                if (t.isNotEmpty()) { pieces.add(0, t); need -= t.length }
            }
            i--
            end = Int.MAX_VALUE
        }
        val text = pieces.joinToString("\n\n").let { t ->
            // Start at a sentence.
            val cut = Regex("[.!?…][\"”’)]?\\s+").find(t)?.range?.last
            if (cut != null && cut < 300 && t.length > chars / 2) t.substring(cut + 1) else t
        }.trim()
        if (text.length < 80) return null
        val title = runCatching {
            val c = get(context, document) ?: return@runCatching null
            EpubText.outline(File(dir(context), c.file).readBytes()).lastOrNull { it.spine <= spine }?.title
        }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 80 }
        return text to title
    }

    /**
     * Sentences that mention [term] (or its parts: "Sunny" in "Sunny Lambert", a surname alone) in
     * this phone's copy, before [upTo] only, nearest first, each with the sentence before it for
     * context. Empty with no copy. Blocking.
     */
    fun mentionsBefore(context: Context, document: String, term: String, upTo: Double, max: Int = 30): List<String> {
        val book = open(context, document) ?: return emptyList()
        val (spine, at) = placeOf(book, upTo)
        val needles = (listOf(term) + term.split(' ').filter { it.length >= 4 }).map { it.lowercase() }.distinct()
        val out = ArrayList<String>()
        for (i in spine downTo 0) {
            val ch = book.chapter(i) ?: continue
            val txt = ch.textOf(0, if (i == spine) at.coerceAtMost(ch.length) else ch.length)
            if (needles.none { txt.contains(it, ignoreCase = true) }) continue
            val sentences = Regex("""[^.!?\n]+[.!?]+["”’)]?""").findAll(txt).map { it.value.replace(Regex("\\s+"), " ").trim() }.toList()
            for (k in sentences.indices.reversed()) {
                val x = sentences[k]
                if (x.length !in 15..500 || needles.none { Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(x) }) continue
                out += listOfNotNull(sentences.getOrNull(k - 1)?.takeIf { it.length < 300 }, x).joinToString(" ")
                if (out.size >= max) return out
            }
        }
        return out
    }

    // ---- finding and fetching a copy ----

    data class Found(val server: Opds.Server, val entry: Opds.Entry, val acquisition: Opds.Acquisition)

    private val OK_REL = Regex("(?i)acquisition(/open-access)?$|acquisition$")
    private val NOT_REL = Regex("(?i)buy|borrow|sample|subscribe|preview")

    /** The EPUB to get from [e], when it has one that's free to take. */
    fun epubOf(e: Opds.Entry): Opds.Acquisition? = e.acquisitions
        .filter { a -> (a.format == "EPUB" || a.format == "KEPUB") && (a.rel == null || (OK_REL.containsMatchIn(a.rel) && !NOT_REL.containsMatchIn(a.rel))) }
        .sortedBy { if (it.format == "EPUB") 0 else 1 }
        .firstOrNull()

    /** Whether catalog entry [e] is [book]: the same title, and an author in common when both say. */
    fun same(book: Book, e: Opds.Entry): Boolean {
        val want = Matcher.baseTitle(book.displayTitle)
        val got = Matcher.baseTitle(e.title)
        if (want.isEmpty() || got.isEmpty()) return false
        if (want != got && !(got.startsWith("$want ") && want.length >= 8)) return false
        val author = book.author?.takeIf { it.isNotBlank() } ?: return true
        if (e.authors.isEmpty()) return true
        val mine = surnames(author)
        return e.authors.any { a -> surnames(a).any { it in mine } }
    }

    private fun surnames(names: String): Set<String> =
        names.split(RX_3).mapNotNull { n ->
            Matcher.normalizeText(n).split(' ').filter { it.length >= 2 }.lastOrNull()
        }.toSet() + Matcher.normalizeText(names).split(' ').filter { it.length >= 4 }

    /** Looks for [book] as an EPUB on every saved catalog at once; the first server in your list that has it wins. Blocking. */
    fun find(context: Context, book: Book): Found? = findAll(context, book).firstOrNull()

    /** Every catalog entry that looks like [book], your first catalog's first: tried in turn until one checks out. Blocking. */
    fun findAll(context: Context, book: Book): List<Found> {
        val servers = Opds.load(context)
        if (servers.isEmpty()) throw CopyException("Add an OPDS catalog first (Catalogs tab)")
        val query = book.displayTitle.substringBefore(':').trim().ifEmpty { book.displayTitle }
        val pool = Executors.newFixedThreadPool(minOf(4, servers.size))
        try {
            val tasks = servers.map { srv ->
                pool.submit(Callable {
                    runCatching { Opds.search(context, srv, query) }.getOrDefault(emptyList())
                        .filter { e -> same(book, e) }
                        // Not another book of the series, nor a translation.
                        .filter { e -> Matcher.volume(e.title).let { v -> v == null || Matcher.volume(book.displayTitle).let { it == null || it == v } } }
                        .filter { e -> !Matcher.otherLanguage(e.title, book.displayTitle) }
                        .mapNotNull { e -> epubOf(e)?.let { Found(srv, e, it) } }
                        .take(3)
                })
            }
            return tasks.flatMap { t -> runCatching { t.get(45, TimeUnit.SECONDS) }.getOrNull().orEmpty() }.take(5)
        } finally {
            pool.shutdownNow()
        }
    }

    /** Your highlights of a book (their words and where they are), to check a copy against (set by the app). */
    @Volatile var highlightsOf: ((String) -> List<Pair<String, Double?>>)? = null

    /**
     * Whether a downloaded EPUB really is [book]: its own title and author, not another volume or a
     * sample, and (the surest sign) your highlights found in its text. Null when it is, with how it was
     * checked; the reason when it isn't.
     */
    private fun check(book: Book, bytes: ByteArray, epub: EpubText.Book): Pair<String?, String?> {
        val (title, creator) = runCatching { EpubText.metadata(bytes) }.getOrDefault(null to null)
        if (title != null) {
            val want = Matcher.baseTitle(book.displayTitle)
            val got = Matcher.baseTitle(title)
            if (want.isNotEmpty() && got.isNotEmpty() && want != got && !got.startsWith(want) && !want.startsWith(got))
                return null to "The file is “$title”, not this book"
            val vb = Matcher.volume(book.displayTitle); val vf = Matcher.volume(title)
            if (vb != null && vf != null && vb != vf) return null to "The file is another book of the series (“$title”)"
            if (Matcher.otherLanguage(title, book.displayTitle)) return null to "The file is in another language (“$title”)"
        }
        if (creator != null && !book.author.isNullOrBlank()) {
            val mine = surnames(book.author)
            if (mine.isNotEmpty() && surnames(creator).none { it in mine }) return null to "The file is by $creator, not ${book.author}"
        }
        // A sample or a cut-down edition: far less text than the book's pages would hold.
        val chars = (0 until epub.size).sumOf { (epub.chapter(it)?.length ?: 0).toLong() }
        book.pageCount?.takeIf { it >= 120 }?.let { pages -> if (chars < pages * 600L) return null to "The file looks like a sample (far shorter than the book)" }
        // Your highlights in its text.
        val sample = highlightsOf?.invoke(book.document).orEmpty().filter { it.first.trim().length >= 25 }
            .sortedByDescending { it.first.length }.take(8)
        if (sample.size >= 2) {
            val found = sample.count { (t, at) -> runCatching { EpubText.findNear(epub, t.trim(), null, at) }.getOrNull() != null }
            if (found == 0) return null to "None of your highlights are in the file (another edition or another book)"
            return "$found of ${sample.size} of your highlights are in it" to null
        }
        return (if (title != null) "Its title and author match" else "Its catalog entry matches") to null
    }

    /** Fetches [found] into the app's storage as [book]'s copy. Blocking. */
    fun fetch(context: Context, book: Book, found: Found, cancel: AtomicBoolean = AtomicBoolean(false), trust: Boolean = false, progress: (Opds.Progress) -> Unit = {}): Copy {
        val name = "copy-" + Integer.toHexString(book.document.hashCode()) + "-" + System.currentTimeMillis() / 1000 + ".epub"
        val file = File(dir(context), name)
        val size = Opds.downloadTo(found.server, found.acquisition, file, cancel, progress)
        // Only a real EPUB that is this book is kept.
        val bytes = file.readBytes()
        val epub = EpubText.open(bytes) ?: run { file.delete(); throw CopyException("${found.server.name}'s file isn't a readable EPUB") }
        val (ok, wrong) = check(book, bytes, epub)
        // One you picked yourself is kept anyway, with what didn't match said beside it.
        if (wrong != null && !trust) { file.delete(); throw WrongBook("${found.server.name}: $wrong") }
        val checked = ok ?: "⚠ $wrong (kept because you chose it)"
        val all = LinkedHashMap(load(context))
        all[book.document]?.let { old -> if (!shared(all, old.file, book.document)) File(dir(context), old.file).delete() }
        val c = Copy(book.document, name, found.server.name, found.entry.title, size, System.currentTimeMillis() / 1000, checked)
        all[book.document] = c
        synchronized(opened) { opened.remove(book.document) }
        save(context, all)
        return c
    }

    /** Where a copy came from when it wasn't a catalog (shown as "from …"). */
    const val FROM_FILE = "a file on this phone"
    const val FROM_READER = "your CrossPoint"

    /**
     * Keeps [bytes] (an EPUB you gave it, or the file on your reader) as [book]'s copy (15 Dec).
     * Only a readable EPUB is kept; whether it matches the book is checked and said beside it,
     * but it's kept either way (you chose it). Blocking.
     */
    fun keepOwn(context: Context, book: Book, bytes: ByteArray, from: String, name: String?): Copy {
        val epub = EpubText.open(bytes) ?: throw CopyException("That file isn't a readable EPUB")
        val (ok, wrong) = check(book, bytes, epub)
        val file = "own-" + Integer.toHexString(book.document.hashCode()) + "-" + System.currentTimeMillis() / 1000 + ".epub"
        File(dir(context), file).writeBytes(bytes)
        val all = LinkedHashMap(load(context))
        all[book.document]?.let { old -> if (!shared(all, old.file, book.document)) File(dir(context), old.file).delete() }
        val c = Copy(book.document, file, from, name ?: book.displayTitle, bytes.size.toLong(), System.currentTimeMillis() / 1000, ok ?: "⚠ $wrong (kept because you chose it)")
        all[book.document] = c
        synchronized(opened) { opened.remove(book.document) }
        save(context, all)
        setStatus(book.document, Status(Status.KEPT, "From $from"))
        return c
    }

    /**
     * The book's file fetched from your CrossPoint over Wi-Fi (File transfer open on the reader) and
     * kept as its copy: the exact file you read, so places in it match. Found where Readync last
     * sent it, else by its document ID (a CrossPoint book's ID comes from its file name). Blocking.
     */
    fun fromReader(context: Context, store: io.github.prithirajn.readync.data.Store, book: Book): Copy {
        _busy.value = _busy.value + book.document
        try {
            setStatus(book.document, Status(Status.LOOKING, "Looking for your CrossPoint on the Wi-Fi"))
            val host = io.github.prithirajn.readync.sync.DeviceSends.reader(store)
                ?: throw CopyException("Your CrossPoint isn't reachable: open File transfer on it, on the same Wi-Fi as this phone")
            setStatus(book.document, Status(Status.LOOKING, "Finding the book on your CrossPoint"))
            val recorded = store.snapshot.extras[io.github.prithirajn.readync.sync.DeviceSends.pathKey(book.document)]?.substringBefore('\u0001')
            val path = recorded ?: (listOf(book.document) + book.aliases).firstNotNullOfOrNull { d ->
                runCatching { io.github.prithirajn.readync.source.CrossPointDevice.findByDocument(host, d)?.path }.getOrNull()
            } ?: throw CopyException("Couldn't find this book on your CrossPoint")
            setStatus(book.document, Status(Status.DOWNLOADING, "from your CrossPoint"))
            val bytes = io.github.prithirajn.readync.source.CrossPointDevice.download(host, path)
                ?: throw CopyException("Your CrossPoint didn't send the file")
            return keepOwn(context, book, bytes, FROM_READER, path.substringAfterLast('/'))
        } catch (e: Exception) {
            setStatus(book.document, Status(Status.FAILED, e.message))
            throw e
        } finally {
            _busy.value = _busy.value - book.document
        }
    }

    /** Checks a copy kept before checks were made (or again): what it found, kept with the copy. Blocking. */
    fun recheck(context: Context, book: Book): String? {
        val c = get(context, book.document) ?: return null
        val bytes = runCatching { File(dir(context), c.file).readBytes() }.getOrNull() ?: return null
        val epub = EpubText.open(bytes) ?: return "⚠ The file isn't a readable EPUB"
        val (ok, wrong) = check(book, bytes, epub)
        val said = ok ?: "⚠ $wrong"
        val all = LinkedHashMap(load(context))
        all[book.document] = c.copy(checked = said)
        save(context, all)
        return said
    }

    /** Finds [book] on your catalogs and keeps a copy. Blocking. */
    fun get(context: Context, book: Book, cancel: AtomicBoolean = AtomicBoolean(false), progress: (Opds.Progress) -> Unit = {}): Copy {
        _busy.value = _busy.value + book.document
        try {
            noteTried(context, book.document)
            setStatus(book.document, Status(Status.LOOKING, "Looking on your ${Opds.load(context).size} catalogs"))
            progress(Opds.Progress("Looking on your catalogs"))
            val candidates = findAll(context, book)
            if (candidates.isEmpty()) throw CopyException("None of your catalogs has it as an EPUB")
            // Each match in turn until one checks out as this book (the others are thrown away).
            val wrong = ArrayList<String>()
            var c: Copy? = null
            for (found in candidates) {
                if (cancel.get()) throw CopyException("Stopped")
                setStatus(book.document, Status(Status.DOWNLOADING, "From ${found.server.name}"))
                c = try {
                    fetch(context, book, found, cancel) { p ->
                        setStatus(book.document, Status(Status.DOWNLOADING, "From ${found.server.name}", done = p.done, total = p.total))
                        progress(p)
                    }
                } catch (e: WrongBook) { wrong += e.message.orEmpty(); null }
                if (c != null) break
            }
            if (c == null) throw CopyException("Found ${candidates.size}, but none was this book: " + wrong.joinToString("; "))
            prefs(context).edit().remove("why:${book.document}").apply()
            setStatus(book.document, Status(Status.KEPT, "From ${c.server}"))
            return c
        } catch (e: Exception) {
            val why = e.message ?: "Something went wrong"
            prefs(context).edit().putString("why:${book.document}", why).apply()
            setStatus(book.document, Status(Status.FAILED, why))
            throw e
        } finally {
            _busy.value = _busy.value - book.document
        }
    }

    private fun noteTried(context: Context, document: String) {
        prefs(context).edit().putLong("tried:$document", System.currentTimeMillis() / 1000).apply()
    }

    private fun triedRecently(context: Context, document: String): Boolean =
        System.currentTimeMillis() / 1000 - prefs(context).getLong("tried:$document", 0) < RETRY_SEC

    /**
     * For a sync: one book you're reading without a copy (not tried in the last few days) is looked
     * for and kept. Does nothing when it's turned off or there are no catalogs.
     */
    /** A copy kept for another entry of the same book as [book], if there is one. */
    internal fun sameBookCopy(have: Map<String, Copy>, books: Collection<Book>, book: Book): Copy? {
        fun key(t: String?) = t.orEmpty().substringBefore(':').substringBefore(" (").lowercase().filter { it.isLetterOrDigit() }
        fun who(a: String?) = a.orEmpty().lowercase().filter { it.isLetter() }.takeLast(8)
        val byDoc = books.associateBy { it.document }
        val k = key(book.displayTitle).takeIf { it.isNotEmpty() } ?: return null
        return have.values.firstOrNull { c ->
            val other = byDoc[c.document]
            (other != null && key(other.displayTitle) == k && (who(other.author).isEmpty() || who(book.author).isEmpty() || who(other.author) == who(book.author))) ||
                key(c.title) == k
        }
    }

    fun refresh(books: Collection<Book>) {
        val context = appContext ?: return
        if (!auto(context) || Opds.load(context).isEmpty()) return
        val have = load(context)
        val next = books
            .filter { it.status == io.github.prithirajn.readync.data.ReadStatus.READING && it.document !in have && !it.isMangaOrComic }
            .filter { !triedRecently(context, it.document) }
            .maxByOrNull { it.timestamp }
            ?: return
        // The same book under another entry (another file of it on the device, say) already has a
        // copy: that file serves this one too, with no second download and no second file. The same
        // book is judged by its own title (without a subtitle) and author, or the catalog's title.
        val c0 = sameBookCopy(have, books, next)
        if (c0 != null) {
            val all = LinkedHashMap(load(context))
            all[next.document] = c0.copy(document = next.document, at = System.currentTimeMillis() / 1000)
            save(context, all)
            noteTried(context, next.document)
            return
        }
        val r = runCatching { get(context, next) }
        runCatching { onBackground?.invoke(next, r.getOrNull(), r.exceptionOrNull()?.message) }
    }
}
