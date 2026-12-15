package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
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
    /** A book looked for and not found is looked for again after this (a new file name, a new book). */
    const val RETRY_S = 7 * 86_400L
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
                if (authors.size > 1) names += "$ti - ${authors.joinToString(" & ")}"
                val parts = first.split(' ').filter { it.isNotEmpty() }
                if (parts.size >= 2) names += "$ti - ${parts.last()}, ${parts.dropLast(1).joinToString(" ")}"
            }
            names += ti
        }
        val exts = listOf("epub", "kepub.epub", "pdf", "mobi", "azw3")
        // The common shapes first in every extension, then the rest.
        return (names.take(3).flatMap { n -> exts.map { "$n.$it" } } + names.drop(3).flatMap { n -> listOf("$n.epub", "$n.kepub.epub") }).distinct()
    }

    /** "The Way of Kings - Brandon Sanderson.epub" -> (title, author), the way such names usually go. */
    fun fromFileName(name: String): Pair<String, String?> {
        val base = name.trim().substringAfterLast('/').replace(Regex("(?i)\\.(kepub\\.epub|epub|pdf|mobi|azw3|fb2|cbz|txt)$"), "").replace('_', ':').trim()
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
internal fun SyncEngine.findOnKosync(typed: List<String>, guess: Boolean = true): KosyncFind.Report {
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
            .filter { b -> b.title != null && b.origin != KosyncFind.ORIGIN && b.document !in snap.kosyncIds && b.status != ReadStatus.TO_READ }
            .filter { b -> now - (snap.extras["kosync.tried.${b.document}"]?.toLongOrNull() ?: 0L) > KosyncFind.RETRY_S }
            .sortedByDescending { it.timestamp }
        for (b in todo) {
            if (budget <= 0) break
            val names = KosyncFind.candidates(b.title!!, b.author)
            var hit: String? = null
            for (n in names) {
                if (budget-- <= 0) break
                val id = KosyncFind.idOf(n)
                if (id in taken) continue
                if (client.progress(id) != null) { hit = id; break }
            }
            tried["kosync.tried.${b.document}"] = now.toString()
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
