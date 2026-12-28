package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.trackers.HardcoverTracker
import io.github.prithirajn.readync.trackers.Session

/**
 * Print page counts for books you're reading (or just finished) that have none. crosspoint-sync looks
 * them up online for its own books, but not always successfully. Without a print count, page numbers
 * can't be shown, a day's pages are an e-reader's small screen pages, and trackers such as Seekquel
 * get minutes but no pages.
 *
 * The hardcover edition is the default: Hardcover's hardcover (the most-owned, English), else Open Library's
 * hardcovers; then, failing those, the sources below. A count you typed is never replaced.
 * Sources, as crosspoint-sync does (Hardcover's match, then Open Library and Google Books) plus the edition
 * matched on Goodreads: the book's match on Hardcover, then Goodreads, else the catalogues. A CrossPoint book's count also goes to crosspoint-sync, so its own stats use it.
 * A few books a sync; one not found is asked again a week later.
 */
internal fun SyncEngine.fillPrintPages() {
    val snap = store.snapshot
    val now = System.currentTimeMillis() / 1000
    val active = { b: io.github.prithirajn.readync.data.Book ->
        b.title != null && !b.isMangaOrComic && snap.webNovels[b.document] == null &&
            (b.status == ReadStatus.READING || (b.status == ReadStatus.FINISHED && now - (b.finishedAt ?: 0) < 30 * 86_400))
    }
    val todo = snap.books.values
        .filter { b -> b.pageCount == null && active(b) && now - (snap.extras["pages.tried." + b.document]?.toLongOrNull() ?: 0) > retryAfter(snap, b) }
        .sortedByDescending { it.timestamp }
        .take(4)
    // A count that came with the book (crosspoint-sync's own lookup, the reader's) checked once against the others.
    val check = snap.books.values
        .filter { b -> b.pageCount != null && active(b) && snap.extras["pages.print." + b.document] == null && snap.extras[PrintPages.BY_HAND + b.document] == null }
        .sortedByDescending { it.timestamp }
        .take(2)
    if (todo.isEmpty() && check.isEmpty()) return
    val marks = HashMap<String, String>()
    for (b in todo) {
        if (timeUp()) break
        marks["pages.tried." + b.document] = now.toString()
        val (p, from) = printCounts(snap, b, all = false).firstOrNull() ?: continue
        keepPages(b, p, "Print pages for ${b.displayTitle}: $p (from $from)") { it.pageCount == null }
        marks["pages.hardcover." + b.document] = now.toString()
        marks["pages.print." + b.document] = now.toString()
    }
    for (b in check) {
        if (timeUp()) break
        // Checked again once since 25 Dec (pages.print): an English print edition now counts when there's no hardcover.
        marks["pages.print." + b.document] = now.toString()
        val had = b.pageCount ?: continue
        val counts = printCounts(snap, b, all = true)
        // The hardcover's count is the default; failing one, the others must agree it's off.
        val hard = counts.firstOrNull { it.second.endsWith("hardcover") || it.second.endsWith("print edition") }?.first
        val better = if (hard != null) hard.takeIf { kotlin.math.abs(it - had) > maxOf(2, had / 50) }
        else PrintPageCheck.better(had, counts.map { it.first })
        if (better == null) continue
        val names = counts.joinToString(", ") { "${it.second} ${it.first}" }
        keepPages(b, better, "Print pages for ${b.displayTitle}: $better, not $had ($names)") { it.pageCount == had }
    }
    store.update { s -> s.copy(extras = s.extras + marks) }
}

/**
 * How long a book with no count found waits before it's looked for again: a week once Hardcover or
 * Goodreads has matched it (their editions were asked); 6 hours while neither has, since a new
 * book is usually matched within a sync or two and their counts come with that.
 */
private fun retryAfter(snap: io.github.prithirajn.readync.data.Snapshot, b: io.github.prithirajn.readync.data.Book): Long {
    val matched = listOf(HardcoverTracker.id, "goodreads").any { id ->
        snap.service(id).linked && snap.link(id, b.document)?.let { it.source != LinkSource.NONE && it.externalId != null } == true
    }
    val anyLinked = listOf(HardcoverTracker.id, "goodreads").any { snap.service(it).linked }
    return if (!matched && anyLinked) 6 * 3600L else 7 * 86_400L
}

/** The book's print page count from each place that has one: its Hardcover match, its Goodreads edition, the catalogues. */
private fun SyncEngine.printCounts(snap: io.github.prithirajn.readync.data.Snapshot, b: io.github.prithirajn.readync.data.Book, all: Boolean): List<Pair<Int, String>> {
    val out = ArrayList<Pair<Int, String>>()
    val hc = snap.service(HardcoverTracker.id)
    // The hardcover edition first: Hardcover's (by format, the one most readers have), then Open Library's.
    if (hc.linked && !hc.needsReauth) {
        snap.link(HardcoverTracker.id, b.document)?.takeIf { it.source != LinkSource.NONE }?.externalId?.let { id ->
            runCatching { HardcoverTracker.hardcoverPages(Session(hc.credential), id)?.let { out += it to "Hardcover's hardcover" } }
        }
    }
    if (out.isEmpty()) runCatching { PrintPages.openLibraryHardcover(b.title!!, b.author, b.isbn)?.let { out += it to "Open Library's hardcover" } }
    // No hardcover anywhere: its English print edition.
    if (out.isEmpty()) runCatching { PrintPages.openLibraryPrint(b.title!!, b.author, b.isbn)?.let { out += it to "Open Library's English print edition" } }
    // Goodreads' editions list, filtered to hardcovers (signed in only).
    val grs = snap.service("goodreads")
    if (out.isEmpty() && grs.linked && !grs.needsReauth) snap.link("goodreads", b.document)?.takeIf { it.source != LinkSource.NONE }?.externalId?.let { id ->
        runCatching { io.github.prithirajn.readync.trackers.GoodreadsTracker.hardcoverPages(Session(grs.credential), id)?.let { out += it to "Goodreads' hardcover" } }
    }
    if (out.isNotEmpty() && !all) return out
    if (hc.linked && !hc.needsReauth) {
        snap.link(HardcoverTracker.id, b.document)?.takeIf { it.source != LinkSource.NONE && it.externalId != null }?.let { link ->
            runCatching { HardcoverTracker.details(Session(hc.credential), link, b.title!!, b.author)?.pages?.takeIf { it in 20..5000 }?.let { out += it to "Hardcover" } }
        }
    }
    if (out.isNotEmpty() && !all) return out
    val gr = snap.service("goodreads")
    if (gr.linked && !gr.needsReauth) {
        snap.link("goodreads", b.document)?.takeIf { it.source != LinkSource.NONE }?.externalId?.let { id ->
            runCatching { io.github.prithirajn.readync.trackers.GoodreadsTracker.bookDetails(Session(gr.credential), id)?.pages?.takeIf { it in 20..5000 }?.let { out += it to "Goodreads" } }
        }
    }
    if (out.isNotEmpty() && !all) return out
    runCatching { io.github.prithirajn.readync.source.BookInfo.lookup(b).pages?.takeIf { it in 20..5000 }?.let { out += it to "the catalogues" } }
    return out
}

/** Keeps [p] as the book's print pages (here, and for a CrossPoint book on crosspoint-sync too). */
private fun SyncEngine.keepPages(b: io.github.prithirajn.readync.data.Book, p: Int, line: String, still: (io.github.prithirajn.readync.data.Book) -> Boolean) {
    val acct = store.snapshot.account
    if (b.origin == null && acct != null) runCatching { CrossPointClient(acct).setInfo(b.document, org.json.JSONObject().put("page_count", p)) }
    // Kept here too: crosspoint-sync's own count doesn't put it back if the server didn't take ours.
    store.update { s -> s.books[b.document]?.takeIf(still)?.let { s.copy(books = s.books + (b.document to it.copy(pageCount = p)), extras = s.extras + (PrintPages.KEPT + b.document to p.toString())) } ?: s }
    store.log(null, line)
}

/** Where a book's print page count comes from: its hardcover edition by default. */
internal object PrintPages {
    /** extras key + document: a page count you typed, never replaced. */
    const val BY_HAND = "pages.byHand."
    /** A count Readync found and kept (it wins over the one crosspoint-sync sends back). */
    const val KEPT = "pages.kept."

    /**
     * The hardcover's pages among a work's Open Library editions (editions.json): English (or no language
     * given) hardcovers with a count, the count most of them give (the median when they all differ).
     */
    fun openLibraryHardcover(editionsJson: String): Int? {
        val a = runCatching { org.json.JSONObject(editionsJson).optJSONArray("entries") }.getOrNull() ?: return null
        val counts = ArrayList<Int>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            if (!e.optString("physical_format").contains("hardcover", true)) continue
            val langs = e.optJSONArray("languages")?.let { l -> (0 until l.length()).map { l.optJSONObject(it)?.optString("key").orEmpty() } }.orEmpty()
            if (langs.isNotEmpty() && langs.none { it.endsWith("/eng") }) continue
            if (io.github.prithirajn.readync.source.Translations.NOT_THE_BOOK.containsMatchIn(e.optString("title") + " " + e.optString("subtitle"))) continue
            e.optInt("number_of_pages", 0).takeIf { it in 20..5000 }?.let { counts += it }
        }
        if (counts.isEmpty()) return null
        val top = counts.groupingBy { it }.eachCount().maxByOrNull { it.value }!!
        return if (top.value >= 2) top.key else counts.sorted()[counts.size / 2]
    }

    /**
     * A book never printed in hardcover (25 Dec: Binti, a novella, showed 311 pages, crosspoint-sync's pick
     * of an Open Library paperback with no language, likely a translation): its English print editions,
     * those that say they're English (not e-books or audio), the count most give, else the middle one.
     */
    fun openLibraryEnglishPrint(editionsJson: String): Int? {
        val a = runCatching { org.json.JSONObject(editionsJson).optJSONArray("entries") }.getOrNull() ?: return null
        val counts = ArrayList<Int>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val format = e.optString("physical_format")
            if (Regex("e-?book|ebook|kindle|audio|digital|electronic", RegexOption.IGNORE_CASE).containsMatchIn(format)) continue
            val langs = e.optJSONArray("languages")?.let { l -> (0 until l.length()).map { l.optJSONObject(it)?.optString("key").orEmpty() } }.orEmpty()
            if (langs.none { it.endsWith("/eng") }) continue
            if (io.github.prithirajn.readync.source.Translations.NOT_THE_BOOK.containsMatchIn(e.optString("title") + " " + e.optString("subtitle"))) continue
            e.optInt("number_of_pages", 0).takeIf { it in 20..5000 }?.let { counts += it }
        }
        if (counts.isEmpty()) return null
        val top = counts.groupingBy { it }.eachCount().maxByOrNull { it.value }!!
        return if (top.value >= 2) top.key else counts.sorted()[counts.size / 2]
    }

    /** The work's hardcover pages on Open Library, found by the book's ISBN, else its title and author. */
    fun openLibraryHardcover(title: String, author: String?, isbn: String?): Int? = openLibraryEditions(title, author, isbn)?.let { openLibraryHardcover(it) }

    /** Its English print edition's pages on Open Library, for a book with no hardcover. */
    fun openLibraryPrint(title: String, author: String?, isbn: String?): Int? = openLibraryEditions(title, author, isbn)?.let { openLibraryEnglishPrint(it) }

    private val editionsCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun openLibraryEditions(title: String, author: String?, isbn: String?): String? {
        val ck = "$title|$author|$isbn"
        editionsCache[ck]?.let { return it }
        val h = mapOf("Accept" to "application/json")
        val work = isbn?.let { i ->
            runCatching { org.json.JSONObject(io.github.prithirajn.readync.net.Http.request("GET", "https://openlibrary.org/isbn/${io.github.prithirajn.readync.net.Http.enc(i)}.json", h).body)
                .optJSONArray("works")?.optJSONObject(0)?.optString("key") }.getOrNull()?.takeIf { it.startsWith("/works/") }
        } ?: runCatching {
            val q = "https://openlibrary.org/search.json?title=" + io.github.prithirajn.readync.net.Http.enc(title) +
                (author?.let { "&author=" + io.github.prithirajn.readync.net.Http.enc(it) } ?: "") + "&fields=key&limit=1"
            org.json.JSONObject(io.github.prithirajn.readync.net.Http.request("GET", q, h).body).optJSONArray("docs")?.optJSONObject(0)?.optString("key")
        }.getOrNull()?.takeIf { it.startsWith("/works/") } ?: return null
        val r = io.github.prithirajn.readync.net.Http.request("GET", "https://openlibrary.org$work/editions.json?limit=300", h)
        return if (r.ok) r.body.also { if (editionsCache.size > 50) editionsCache.clear(); editionsCache[ck] = it } else null
    }
}

/** Whether the count a book came with is far from what the other places say. */
internal object PrintPageCheck {
    /**
     * The count to use instead of [had], or null to keep it: when at least two other places agree
     * with each other (within 15%) and their middle is more than 25% away from [had].
     */
    fun better(had: Int, others: List<Int>): Int? {
        if (others.size < 2) return null
        val sorted = others.sorted()
        val mid = sorted[sorted.size / 2].let { if (sorted.size % 2 == 0) (sorted[sorted.size / 2 - 1] + it) / 2 else it }
        val agree = sorted.count { kotlin.math.abs(it - mid) <= mid * 0.15 }
        if (agree < 2) return null
        if (kotlin.math.abs(had - mid) <= mid * 0.25) return null
        return sorted.filter { kotlin.math.abs(it - mid) <= mid * 0.15 }.let { a -> a[a.size / 2] }
    }
}
