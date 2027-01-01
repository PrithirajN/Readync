package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.source.KosyncClient
import io.github.prithirajn.readync.source.KosyncProgress

/**
 * Finding your KOReader books on a plain KOSync server, which keeps only "this ID is at 37%" and
 * can't list what it holds (14 Dec, a Reddit report: KOSync set up, nothing came in). Three ways:
 *  - a server that can list its documents (kosync-dotnet and the like): every one comes in as an
 *    untitled book to name once here;
 *  - KOReader matching by file name (Progress sync › Document matching › Filename): a book's ID is
 *    the MD5 of its file name, so the books already here (from your trackers…) are looked for under
 *    the names files usually have ("Title - Author.epub", Calibre's and Kobo's), one small request each;
 *  - a file name you type: its ID, and the book it is.
 */
object KosyncFind {
    /** Requests a run may make for the guesses (each is one tiny GET). */
    const val MAX_GUESSES = 400
    /** Files fetched from BookOrbit in a run for their fingerprint, and books it's asked about. */
    const val MAX_FILES = 3
    const val MAX_ASKED = 40
    /** A book looked for and not found is looked for again after this (a new file name, a new book). */
    const val RETRY_S = 7 * 86_400L
    /** One you're reading now is looked for every day: KOReader may only have sent its place since. */
    const val RETRY_READING_S = 20 * 3600L

    /** Whether [b] is due to be looked for on the server. */
    fun due(s: io.github.prithirajn.readync.data.Snapshot, b: Book, now: Long): Boolean =
        now - (s.extras["kosync.tried4.${b.document}"]?.toLongOrNull() ?: 0L) > if (b.status == ReadStatus.READING) RETRY_READING_S else RETRY_S

    /** A book you've started that KOSync hasn't been asked about at all: no waiting for the daily look. */
    fun newOne(s: io.github.prithirajn.readync.data.Snapshot): Boolean = s.books.values.any { b ->
        b.status == ReadStatus.READING && !b.held && b.title != null && b.origin != null && b.origin != ORIGIN && b.document !in s.kosyncIds && "kosync.tried4.${b.document}" !in s.extras
    }

    /** BookOrbit's number for [b], when it came from there or is matched there. */
    internal fun bookOrbitId(s: io.github.prithirajn.readync.data.Snapshot, b: Book): String? =
        if (b.origin == "bookorbit") b.document.removePrefix("bookorbit:")
        else s.link("bookorbit", b.document)?.takeIf { it.confirmed && it.source != LinkSource.NONE }?.externalId
    const val ORIGIN = "kosync"

    data class Report(
        val listed: Int, val named: Int, val guessed: Int, val typed: Int, val notFound: List<String>, val serverLists: Boolean,
        /** Typed books Google Books or Open Library confirmed (their proper title, author, cover, ISBN, pages). */
        val confirmed: Int = 0,
        /** Typed books neither knew under that name: kept as the file names them. */
        val unconfirmed: List<String> = emptyList(),
    )

    /**
     * A typed file's book as Google Books and Open Library know it (BookInfo.lookup): taken only when
     * it's the same book (title, and an author when the file name has one), else null and the file's
     * own name stands.
     */
    fun confirm(title: String, author: String?): io.github.prithirajn.readync.source.BookDetails? {
        val d = runCatching {
            io.github.prithirajn.readync.source.BookInfo.lookup(Book(document = "lookup", title = title, author = author, percentage = 0.0, status = null, timestamp = 0))
        }.getOrNull() ?: return null
        if (d.found.isEmpty() || d.title.isBlank()) return null
        val ok = if (author != null) Matcher.sameBook(title, author, d.title, d.author) && Matcher.authorsAgree(author, d.authors.joinToString(", ")) != false
            else Matcher.titleAgrees(title, d.title)
        return d.takeIf { ok }
    }

    /** KOReader's file-name ID: the MD5 of the file's name, extension included. */
    fun idOf(fileName: String): String = CrossPointClient.md5(fileName.trim())

    private fun clean(s: String) = s.replace(Regex("[:/\\\\?*\"<>|]"), "_").replace(Regex("\\s+"), " ").trim()

    /** The file names a book usually has, likeliest first. */
    fun candidates(title: String, author: String?): List<String> {
        val t = title.trim()
        val main = Matcher.plainTitle(t).substringBefore(":").trim()
        val titles = listOf(t, clean(t), main, clean(t).replace("_", ""), t.replace(":", " -")).filter { it.isNotBlank() }.distinct()
        val authors = author?.split(Regex("\\s*[,;&]\\s*|\\s+and\\s+"))?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val first = authors.firstOrNull()
        val names = ArrayList<String>()
        for (ti in titles) {
            if (first != null) {
                names += "$ti - $first"
                names += "$first - $ti"
                // "Kristina Forest-The Unrequited Love Department": nothing round the dash (29 Dec, a report).
                names += "$first-$ti"
                if (authors.size > 1) names += "$ti - ${authors.joinToString(" & ")}"
                val parts = first.split(' ').filter { it.isNotEmpty() }
                if (parts.size >= 2) names += "$ti - ${parts.last()}, ${parts.dropLast(1).joinToString(" ")}"
            }
            names += ti
        }
        val exts = listOf("epub", "kepub.epub", "pdf", "mobi", "azw3")
        // The common shapes first in every extension, then the rest.
        return (names.take(4).flatMap { n -> exts.map { "$n.$it" } } + names.drop(4).flatMap { n -> listOf("$n.epub", "$n.kepub.epub") }).distinct()
    }

    /**
     * Every file name worth trying for a book: as it's named here, then as your trackers have it
     * (19 Dec, a report: a book typed in as "sometimes I lie" by "Alice feeney" never matched its
     * "Sometimes I Lie - Alice Feeney.epub"; a file name's ID changes with every capital letter),
     * then capitalised like a title. The likeliest shapes of each come first.
     */
    fun namesFor(title: String, author: String?, matched: List<Pair<String?, String?>> = emptyList(), seriesNumber: String? = null): List<String> {
        val pairs = ArrayList<Pair<String, String?>>()
        pairs += title to author
        for ((t, a) in matched) if (!t.isNullOrBlank()) pairs += t to (a?.takeIf { it.isNotBlank() } ?: author)
        pairs += titleCase(title) to author?.let { titleCase(it) }
        val lists = pairs.distinct().map { (t, a) -> candidates(t, a) }
        val numbered = numbered(pairs.map { it.first }.distinct(), seriesNumber)
        // The first few of each, then the rest, so a capitalised match isn't left past the budget.
        return (lists.flatMap { it.take(5) } + numbered + lists.flatMap { it.drop(5) }).distinct()
    }

    /**
     * Series-numbered names, the way BookOrbit files a book under Series/<series>/ (19 Dec, a
     * report: "01.00 - Because I Killed Him.epub", the author left out as the folder has it).
     */
    fun numbered(titles: List<String>, seriesNumber: String?): List<String> {
        val n = seriesNumber?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 && it < 1000 } ?: return emptyList()
        val whole = n.toLong()
        val frac = Math.round((n - whole) * 100).toInt()
        val prefixes = listOf(
            "%02d.%02d".format(whole, frac),
            if (frac == 0) "%02d".format(whole) else "%02d.%02d".format(whole, frac).trimEnd('0'),
            if (frac == 0) "$whole" else n.toString(),
        ).distinct()
        val ts = titles.map { it.trim() }.filter { it.isNotEmpty() }.flatMap { listOf(it, clean(it)) }.distinct()
        return ts.flatMap { t -> prefixes.map { p -> "$p - $t.epub" } } + ts.flatMap { t -> prefixes.take(1).map { p -> "$p - $t.kepub.epub" } }
    }

    private val seriesPrefix = Regex("^\\d{1,3}(\\.\\d{1,2})?\\s*-\\s+")

    private val small = setOf("a", "an", "and", "as", "at", "but", "by", "for", "in", "nor", "of", "on", "or", "the", "to", "with")

    /** "sometimes i lie" -> "Sometimes I Lie": first and last words and all but the small ones capitalised; words already capitalised inside (McCarthy) kept. */
    fun titleCase(s: String): String {
        val words = s.trim().split(Regex("\\s+"))
        return words.mapIndexed { i, w ->
            val lower = w.lowercase()
            if (i != 0 && i != words.lastIndex && lower in small) lower
            else w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }.joinToString(" ")
    }

    /** "The Way of Kings - Brandon Sanderson.epub" -> (title, author), the way such names usually go. */
    fun fromFileName(name: String): Pair<String, String?> {
        val base = name.trim().substringAfterLast('/').replace(Regex("(?i)\\.(kepub\\.epub|epub|pdf|mobi|azw3|fb2|cbz|txt)$"), "").replace('_', ':').trim()
            // "01.00 - Because I Killed Him": a series number in front, not an author.
            .let { b -> b.replace(seriesPrefix, "").ifBlank { b } }
        val parts = base.split(" - ").map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> parts.first() to parts.drop(1).joinToString(", ")
            else -> base to null
        }
    }

    /** A book for a KOSync document found by listing or by a typed name, with what the catalogues confirmed. */
    fun book(p: KosyncProgress, title: String?, author: String?, d: io.github.prithirajn.readync.source.BookDetails? = null): Book = Book(
        document = p.document,
        title = d?.let { listOfNotNull(it.title, it.subtitle).joinToString(": ") } ?: title,
        author = d?.authors?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: author,
        percentage = p.percentage,
        status = if (p.percentage >= 0.995) ReadStatus.FINISHED else ReadStatus.READING,
        timestamp = p.timestamp, origin = ORIGIN,
        coverUrl = d?.coverUrl, description = d?.description, descriptionSource = d?.source,
        pageCount = d?.pages?.takeIf { it > 0 }, isbn = d?.isbn13 ?: d?.isbn10,
    )
}

/**
 * Looks for your books on the KOSync server (see [KosyncFind]): the server's own list where it has
 * one, the books here under their usual file names, and [typed] file names. Found books are linked
 * to their ID (books here) or added (new ones), and their place comes in on the next sync.
 */
/** [again]: you asked, so books looked for lately are looked for again too. */
internal fun SyncEngine.findOnKosync(typed: List<String>, guess: Boolean = true, again: Boolean = false): KosyncFind.Report {
    val account = store.snapshot.kosync ?: throw io.github.prithirajn.readync.net.ServiceException("Add your KOSync server first")
    val client = KosyncClient(account)
    val now = System.currentTimeMillis() / 1000
    val snap = store.snapshot
    val taken = HashSet<String>().apply {
        addAll(snap.books.keys); snap.books.values.forEach { addAll(it.aliases) }; snap.kosyncIds.values.forEach { addAll(it) }
    }
    val addBooks = ArrayList<Book>()
    val links = HashMap<String, MutableList<String>>()
    val notFound = ArrayList<String>()
    var listed = 0; var guessed = 0; var named = 0; var confirmed = 0
    val unconfirmed = ArrayList<String>()

    // Typed names: each one's ID, then the book.
    for (n in typed.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
        val id = KosyncFind.idOf(n)
        val p = client.progress(id)
        if (p == null) { notFound += n; continue }
        if (id in taken) { named++; continue }
        val (t, a) = KosyncFind.fromFileName(n)
        // Confirmed against Google Books and Open Library: the proper title, author, cover and ISBN.
        val d = KosyncFind.confirm(t, a)
        if (d != null) confirmed++ else unconfirmed += n
        val title = d?.title ?: t
        val author = d?.author ?: a
        // The same book already here (from a tracker): linked to it, not added again.
        val here = snap.books.values.firstOrNull { b -> b.title != null && (Matcher.sameBook(title, author, b.title, b.author) || Matcher.sameBook(t, a, b.title, b.author)) }
        if (here != null) links.getOrPut(here.document) { ArrayList() } += id
        else addBooks += KosyncFind.book(p.copy(document = id), t, a, d)
        taken += id; named++
    }

    // The server's own list, where it can give one.
    val docs = runCatching { client.documents() }.getOrNull()
    for (d in docs.orEmpty()) {
        if (d.document in taken) continue
        addBooks += KosyncFind.book(d, null, null)
        taken += d.document; listed++
    }

    // The books here under their usual file names.
    val tried = HashMap<String, String>()
    if (guess) {
        var budget = KosyncFind.MAX_GUESSES
        val todo = snap.books.values
            .filter { b -> b.title != null && b.origin != KosyncFind.ORIGIN && b.document !in snap.kosyncIds && !(b.status == ReadStatus.TO_READ && b.held) }
            .filter { b -> again || KosyncFind.due(snap, b, now) }
            .sortedWith(compareByDescending<Book> { it.status == ReadStatus.READING }.thenByDescending { it.timestamp })
        // BookOrbit has the very file KOReader reads: its own name, and its fingerprint for a book you're reading.
        val T = io.github.prithirajn.readync.trackers.BookOrbitTracker; val svc = snap.service(T.id)
        // (Only read here, so with sending to BookOrbit turned off too.)
        val orbit = if (svc.linked && !svc.needsReauth) io.github.prithirajn.readync.trackers.Session(svc.credential) else null
        var files = KosyncFind.MAX_FILES; var asked = 0
        val patterns by lazy { orbit?.let { runCatching { T.koreaderPatterns(it) }.getOrNull() }.orEmpty() }
        fun fileIds(b: Book): List<String> {
            val bo = orbit?.let { KosyncFind.bookOrbitId(snap, b) } ?: return emptyList()
            if (asked++ >= KosyncFind.MAX_ASKED) return emptyList()
            // The file's fingerprint is worked out once; its name is asked for each time (you can change how readers' files are named).
            val kept = snap.extras["kosync.file.${b.document}"]?.split(' ')?.lastOrNull()
            val whole = kept == null && b.status == ReadStatus.READING && files-- > 0
            val ids = runCatching { T.koreaderIds(orbit, bo, bytes = whole, patterns = patterns) }.getOrDefault(emptyList())
            if (whole && ids.isNotEmpty()) tried["kosync.file.${b.document}"] = ids.last()
            return ids + listOfNotNull(kept)
        }
        val readerFiles = snap.koHlMods.keys.mapNotNull { io.github.prithirajn.readync.source.KoHighlightsClient.fileNameOf(it) }.distinct()
        for (b in todo) {
            if (budget <= 0) break
            val names = KosyncFind.namesFor(b.title!!, b.author, snap.links.values.filter { it.document == b.document && it.source != LinkSource.NONE }.map { it.title to it.author }, snap.facts[b.document]?.seriesNumber)
            // The very names KOReader uses, from its own sync files (AnnotationSync's "…epub.progress.json").
            val seen = readerFiles.filter { f -> KoHighlightSync.isFor(f, b) }
            var hit: String? = null
            for (id in (seen.map(KosyncFind::idOf) + fileIds(b) + names.map(KosyncFind::idOf)).distinct()) {
                if (budget-- <= 0) break
                if (id in taken) continue
                if (client.progress(id) != null) { hit = id; break }
            }
            tried["kosync.tried4.${b.document}"] = now.toString()
            if (hit != null) { links.getOrPut(b.document) { ArrayList() } += hit; taken += hit; guessed++ }
        }
    }

    store.update { s ->
        val books = HashMap(s.books)
        for (b in addBooks) if (b.document !in books) books[b.document] = b
        val ids = HashMap(s.kosyncIds)
        for ((doc, add) in links) ids[doc] = ((ids[doc] ?: emptyList()) + add).distinct()
        // An added book's own ID is its KOSync document: listed so the KOSync step asks about it.
        for (b in addBooks) if (b.document !in ids) ids[b.document] = emptyList()
        s.copy(books = books, kosyncIds = ids, extras = s.extras + tried)
    }
    val parts = listOfNotNull(
        named.takeIf { it > 0 }?.let { "$it by file name" },
        guessed.takeIf { it > 0 }?.let { "$it of your books under their file names" },
        listed.takeIf { it > 0 }?.let { "$it from the server's list, to name" },
    )
    store.log(null, if (parts.isEmpty()) "KOSync: no books found" + (if (notFound.isNotEmpty()) " (${notFound.size} file names not on the server)" else "")
        else "KOSync: found " + parts.joinToString(", "))
    return KosyncFind.Report(listed, named, guessed, typed.size, notFound, docs != null, confirmed, unconfirmed)
}
