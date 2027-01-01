package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.ui.AppViewModel.*
import io.github.prithirajn.readync.data.bookLike
import io.github.prithirajn.readync.data.finishDay
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.data.Account
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.source.LibbyClient
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.source.KosyncClient
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.data.SyncSettings
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.OpenLibrary
import io.github.prithirajn.readync.sync.Backup
import io.github.prithirajn.readync.sync.FinishFlow
import io.github.prithirajn.readync.sync.Isbn
import io.github.prithirajn.readync.trackers.RemoteState
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.sync.BookEditor
import io.github.prithirajn.readync.sync.ManualBooks
import io.github.prithirajn.readync.sync.PageReader
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.trackers.GoodreadsTracker
import io.github.prithirajn.readync.trackers.HardcoverTracker
import io.github.prithirajn.readync.trackers.SeekquelTracker
import io.github.prithirajn.readync.sync.Health
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.source.BookDates
import io.github.prithirajn.readync.source.CoverCandidate
import io.github.prithirajn.readync.sync.SyncEngine
import io.github.prithirajn.readync.sync.Shelves
import io.github.prithirajn.readync.sync.SyncWorker
import io.github.prithirajn.readync.trackers.DeviceLink
import io.github.prithirajn.readync.trackers.DevicePoll
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.RemoteBook
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.SignInResult
import io.github.prithirajn.readync.trackers.Tracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("[^A-Za-z0-9_-]")

// AppViewModel functions for this part of the app, as extensions (split out of AppViewModel.kt).

// ---- barcodes ----

/** Reads an ISBN off a photo of the barcode. */
internal fun AppViewModel.scanIsbn(uri: android.net.Uri, photo: java.io.File, done: (String?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val codes = withContext(Dispatchers.IO) { PageScanner.barcodes(getApplication(), uri) }
            // The barcode first; else an ISBN printed as text on the photo (the copyright page, say).
            val isbn = codes.firstNotNullOfOrNull { Isbn.fromBarcode(it) }
                ?: withContext(Dispatchers.IO) { PageScanner.read(getApplication(), uri) }.joinToString("\n") { it.text }.let { Isbn.fromText(it) }
            done(isbn, if (isbn == null) (if (codes.isEmpty()) "No barcode or ISBN found. Get closer, with it flat and lit." else "That barcode isn't a book's ISBN, and no ISBN was written near it.") else null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't read the photo")
        } finally {
            runCatching { photo.delete() }
        }
    }
}

/** The edition with this ISBN on Hardcover and Seekquel, else Goodreads (asked signed out), else Open Library. */
internal fun AppViewModel.isbnCandidates(isbn: String, done: (List<AddCandidate>?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val out = io {
                val tries = listOfNotNull(isbn, if (isbn.length == 10) Isbn.to13(isbn) else null)
                val list = ArrayList<AddCandidate>()
                for (t in addSources()) {
                    val svc = store.snapshot.service(t.id)
                    val session = Session(svc.credential)
                    for (code in tries) {
                        val hits = runCatching { t.findByIsbn(session, code) }.getOrDefault(emptyList())
                        if (hits.isNotEmpty()) { list.addAll(hits.take(3).map { AddCandidate(t, it, null) }); break }
                    }
                    if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
                }
                if (list.isEmpty()) {
                    // Linked, the book is matched to that edition there; else it's added by its name.
                    val gr = GoodreadsTracker.takeIf { store.snapshot.service(it.id).let { s -> s.linked && !s.needsReauth } }
                    tries.firstNotNullOfOrNull { runCatching { io.github.prithirajn.readync.source.GoodreadsIsbn.find(it) }.getOrNull() }
                        ?.let { list.add(AddCandidate(gr, it, null, found = "Goodreads")) }
                }
                if (list.isEmpty()) {
                    tries.firstNotNullOfOrNull { runCatching { OpenLibrary.byIsbn(it) }.getOrNull() }
                        ?.let { list.add(AddCandidate(null, it, null)) }
                }
                list
            }
            done(out, if (out.isEmpty()) "No book found for ISBN $isbn. Search by title instead." else null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't look the book up")
        }
    }
}

/** The trackers books can be added from: linked Hardcover and Seekquel. */
internal fun AppViewModel.addSources(): List<Tracker> = listOf(HardcoverTracker, SeekquelTracker).filter {
    val svc = store.snapshot.service(it.id)
    svc.linked && !svc.needsReauth
}

internal fun AppViewModel.cachedShelf(t: Tracker, session: Session): List<AddCandidate> {
    val now = System.currentTimeMillis()
    shelfCache[t.id]?.takeIf { now - it.first < 5 * 60_000 }?.let { return it.second }
    return shelfFor(t, session).also { shelfCache[t.id] = now to it }
}

/** Your shelves' matches first, then each tracker's search; Hardcover and Seekquel are asked at once. */
internal fun AppViewModel.addCandidates(query: String, done: (List<AddCandidate>?, String?) -> Unit) {
    val q = query.trim()
    if (q.isEmpty()) { done(emptyList(), null); return }
    viewModelScope.launch {
        try {
            val perSource = addSources().map { t ->
                async(Dispatchers.IO) {
                    val session = Session(store.snapshot.service(t.id).credential)
                    try {
                        val shelfHits = runCatching { cachedShelf(t, session) }.getOrDefault(emptyList()).filter { c ->
                            Matcher.score(q, null, c.book) >= 0.3 || c.book.title.contains(q, ignoreCase = true)
                        }
                        val seen = shelfHits.map { it.book.id }.toSet()
                        Result.success(shelfHits + t.search(session, q, null).filter { it.id !in seen }.map { AddCandidate(t, it, null) })
                    } catch (e: Exception) {
                        Result.failure<List<AddCandidate>>(IllegalStateException("${t.name}: ${e.message}"))
                    } finally {
                        if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
                    }
                }
            }.awaitAll()
            val list = perSource.flatMap { it.getOrDefault(emptyList()) }
            val errors = perSource.mapNotNull { it.exceptionOrNull()?.message }
            if (list.isEmpty() && errors.isNotEmpty()) throw IllegalStateException(errors.joinToString("\n"))
            // Shelf books first (Reading before Want to Read), then search hits in the trackers' order.
            done(list.sortedBy { when (it.shelf) { "Reading" -> 0; null -> 2; else -> 1 } }, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't search")
        }
    }
}

internal fun AppViewModel.shelfFor(t: Tracker, session: Session): List<AddCandidate> = when (t) {
    HardcoverTracker -> t.shelfCandidates(session).map { AddCandidate(t, it, "On your shelves") }
    SeekquelTracker -> t.library(session)
        .filter { it.status == ReadStatus.READING || it.status == ReadStatus.TO_READ || it.status == ReadStatus.PAUSED }
        .map { lb ->
            // Seekquel links by catalogue work: the library's work id, when it has one.
            val work = lb.keys.firstOrNull { it.startsWith("work:") }?.removePrefix("work:")
            AddCandidate(
                t,
                RemoteBook(work ?: "", lb.title, lb.author, coverUrl = lb.coverUrl),
                if (lb.status == ReadStatus.TO_READ) "Want to Read" else "Reading",
                lb.fraction,
                lb.status,
            )
        }
    else -> emptyList()
}

/**
 * Adds the book and matches it on the tracker it came from, so its cover and edition are
 * the ones you picked; the other trackers match it as usual.
 */
internal fun AppViewModel.addPhysicalBook(c: AddCandidate, pages: Int?, isbn: String? = null, done: (String?, String?) -> Unit) {
    viewModelScope.launch {
        var doc: String? = null
        val error = try {
            io {
                val d = ManualBooks.add(
                    store,
                    ManualBooks.Pick(c.book.title, c.book.author, c.book.coverUrl, pages ?: c.book.pages, c.fraction, c.status,
                        isbn = isbn ?: c.book.id.takeIf { c.tracker == null && Isbn.fromBarcode(it) != null }),
                )
                doc = d
                val tracker = c.tracker
                val svc = tracker?.let { store.snapshot.service(it.id) }
                if (tracker == null || svc == null) {
                    // From Open Library or Goodreads: the trackers match it by title, as usual.
                } else if (tracker.matchesByDocument) {
                    if (c.book.id.isNotEmpty()) {
                        val session = Session(svc.credential).also { it.visibility = svc.visibility }
                        val b = store.snapshot.books[d]
                        tracker.linkToBook(session, d, b?.title, b?.author, c.book, b?.percent ?: 0)
                        if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) }
                        store.putLink(SyncEngine.linkFor(tracker.id, d, c.book, LinkSource.MANUAL).copy(externalId = d, externalUuid = c.book.id))
                    }
                } else {
                    store.putLink(SyncEngine.linkFor(tracker.id, d, c.book, LinkSource.MANUAL))
                }
            }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't add the book"
        }
        if (error == null) {
            notify("Added", c.book.title)
            syncNow(quiet = true)
        } else {
            notify("Couldn't add the book", error, error = true)
        }
        done(doc, error)
    }
}
/** Enables all connected trackers for this book in a single action. */
/** The book's public details (Open Library, Google Books, and what's here), looked up once. */
/**
 * The book's details for adding it somewhere. [link] is a KalpaDB book or a web novel's page
 * (Royal Road, AO3, Scribble Hub, Wattpad…) you pasted; a story link found before is reused.
 */
internal fun AppViewModel.bookDetails(document: String, link: String? = null, done: (io.github.prithirajn.readync.source.BookDetails?, String?) -> Unit) {
    val given = link?.trim()?.takeIf { it.isNotEmpty() }
    val kalpaId = given?.let { io.github.prithirajn.readync.source.KalpaDB.idFrom(it) }
    val storyLink = given?.takeIf { kalpaId == null }?.let { io.github.prithirajn.readync.source.WebNovels.canonical(it) }
    if (given != null && kalpaId == null && storyLink == null) {
        done(null, "Paste a KalpaDB book link, or a story's page on Royal Road, AO3, Scribble Hub or Wattpad"); return
    }
    if (given == null) detailsCache[document]?.let { done(it, null); return }
    val webUrl = storyLink ?: store.snapshot.webNovels[document]?.url
    viewModelScope.launch {
        try {
            val b = store.snapshot.books[document] ?: throw IllegalStateException("That book is gone")
            val d = io {
                // Seekquel (the main tracker) is asked first while it's linked, even with its sync off.
                val sqSvc = store.snapshot.service(SeekquelTracker.id)
                val asked = sqSvc.linked && !sqSvc.needsReauth
                val sq = if (!asked) null else runCatching {
                    val session = Session(sqSvc.credential)
                    SeekquelTracker.details(session, store.snapshot.link(SeekquelTracker.id, document), b.title ?: "", b.author)
                        .also { if (session.changed) store.updateService(SeekquelTracker.id) { s -> s.copy(credential = session.encode()) } }
                }.getOrNull()
                // crosspoint-sync knows books on the reader well (the book file's language and description, and more).
                val acct = store.snapshot.account
                val askedCp = b.origin == null && acct != null
                val cp = if (askedCp) runCatching { CrossPointClient(acct).details(document) }.getOrNull() else null
                io.github.prithirajn.readync.source.BookInfo.lookup(
                    b, kalpaId = kalpaId, seekquel = sq, askedSeekquel = asked, crosspoint = cp, askedCrossPoint = askedCp, webUrl = webUrl,
                )
            }
            if (kalpaId != null && "KalpaDB" !in d.found) throw IllegalStateException("KalpaDB didn't send that book; try again in a minute (its server wakes slowly)")
            if (storyLink != null && d.web == null) throw IllegalStateException("Couldn't read that story's page; check the link, or try again later")
            d.web?.let { w ->
                store.update { s ->
                    // The same story again keeps what's known of your copy, and whether you chose it or it was found.
                    val had = s.webNovels[document]?.takeIf { io.github.prithirajn.readync.source.WebNovels.canonical(it.url) == io.github.prithirajn.readync.source.WebNovels.canonical(w.url) }
                    s.copy(webNovels = s.webNovels + (document to (had?.refreshedFrom(w) ?: w.copy(found = true)).let { if (storyLink != null) it.copy(found = false) else it }))
                }
            }
            val grId = store.snapshot.link("goodreads", document)?.externalId
            val grUrl = grId?.let { "https://www.goodreads.com/book/show/" + it }
            val asinVal = if (document.startsWith("kindle:")) document.removePrefix("kindle:") else null
            val enriched = d.copy(goodreadsUrl = grUrl, asin = asinVal)
            detailsCache[document] = enriched
            done(enriched, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't look the book up")
        }
    }
}

/** Your sign-in cookies for a tracker's site, to open its pages as you in the app's browser. */
internal fun AppViewModel.webCookies(t: Tracker): List<Pair<String, String>> = t.webCookies(Session(store.snapshot.service(t.id).credential))

/** A cover image as base64 with its type, to put in a site's upload field; null when it can't be had. */
internal fun AppViewModel.coverForUpload(url: String?, done: (Pair<String, String>?) -> Unit) {
    if (url == null) { done(null); return }
    viewModelScope.launch {
        val bytes = io { io.github.prithirajn.readync.net.Http.bytes(url) }
        done(bytes?.let { b ->
            val mime = when {
                b.size > 3 && b[0] == 0x89.toByte() -> "image/png"
                b.size > 12 && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
                else -> "image/jpeg"
            }
            android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP) to mime
        })
    }
}

/** A book you created on the tracker's own page: match it there and send it. */
internal fun AppViewModel.linkCreated(document: String, t: Tracker, remoteId: String, details: io.github.prithirajn.readync.source.BookDetails) {
    viewModelScope.launch {
        val error = io { runCatching { io.github.prithirajn.readync.sync.AddToTracker.linkCreated(store, document, t, remoteId, details) }.exceptionOrNull() }
        if (error != null) { notify("Added on ${t.name}, but not matched", error.message, error = true); return@launch }
        notify("Added to ${t.name} and matched")
        syncNow(quiet = true)
    }
}

/** Why a book can't be added to [trackerId] from here right now, or null when it can. */
internal fun AppViewModel.addBlocked(trackerId: String): String? {
    val t = Trackers.byId(trackerId) ?: return "Unknown tracker"
    val svc = store.snapshot.service(t.id)
    return when {
        !t.addsBooks -> "${t.name} doesn't let apps add books"
        !svc.linked -> "Link ${t.name} under Sync first"
        svc.needsReauth -> "Sign in to ${t.name} again under Sync first"
        else -> null
    }
}

/**
 * A story's page shared to Readync (AO3, Royal Road, Scribble Hub, Wattpad…): added as a book from the page's own
 * title, author and cover, with the story kept on it (chapters, updates), on Want to read. A story already here
 * opens instead. [done] gets the book, or why it couldn't be added.
 */
internal fun AppViewModel.addStory(link: String, done: (String?, String?) -> Unit) {
    val url = io.github.prithirajn.readync.source.WebNovels.canonical(link.trim())
        ?: run { done(null, "That isn't a story page on AO3, Royal Road, Scribble Hub, Wattpad or a similar site"); return }
    store.snapshot.webNovels.entries.firstOrNull { io.github.prithirajn.readync.source.WebNovels.canonical(it.value.url) == url && store.snapshot.books[it.key] != null }
        ?.let { done(it.key, null); return }
    viewModelScope.launch {
        try {
            val d = io { io.github.prithirajn.readync.source.WebNovels.fetch(url) }
            val w = d?.web ?: throw IllegalStateException("Couldn't read that story's page; check the link, or try again later (AO3 may need you signed in for some works)")
            val doc = io {
                io.github.prithirajn.readync.sync.ManualBooks.add(store, io.github.prithirajn.readync.sync.ManualBooks.Pick(
                    title = d.title, author = d.authors.joinToString(", ").ifEmpty { null }, coverUrl = d.coverUrl,
                    pages = d.pages, fraction = 0.0, status = ReadStatus.TO_READ,
                ))
            }
            store.update { s -> s.copy(webNovels = s.webNovels + (doc to w.copy(copyChapters = w.chapters, copyAt = System.currentTimeMillis() / 1000))) }
            notify("Added", d.title)
            done(doc, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notify("Couldn't add that story", e.message, error = true)
            done(null, e.message)
        }
    }
}

/** Sets (or, with a blank [link], forgets) the page of the web novel this book is, after reading it once. */
internal fun AppViewModel.setStoryLink(document: String, link: String, done: (String?) -> Unit) {
    val l = link.trim()
    if (l.isEmpty()) {
        io.github.prithirajn.readync.sync.Stories.unlink(store, document, forGood = true)
        detailsCache.remove(document)
        done(null); return
    }
    val url = io.github.prithirajn.readync.source.WebNovels.canonical(l)
        ?: run { done("That isn't a story page on Royal Road, AO3, Scribble Hub, Wattpad or a similar site"); return }
    viewModelScope.launch {
        val d = io { io.github.prithirajn.readync.source.WebNovels.fetch(url) }
        val w = d?.web
        if (w == null) { done("Couldn't read that page; check the link, or try again later"); return@launch }
        store.update { s ->
            // The same story again keeps what's known of your copy, its feed and its books; a new one starts its copy now.
            val had = s.webNovels[document]
            val kept = if (had != null && io.github.prithirajn.readync.source.WebNovels.canonical(had.url) == url) had.refreshedFrom(w).copy(found = false)
                else w.copy(copyChapters = w.chapters, copyAt = System.currentTimeMillis() / 1000)
            s.copy(webNovels = s.webNovels + (document to kept))
        }
        detailsCache.remove(document)
        // A complete story you've read to the end is now Finished; send it again.
        io { for (t in Trackers.all) if (store.snapshot.service(t.id).let { it.linked && it.enabled }) io.github.prithirajn.readync.sync.SyncEngine.queue(store, t.id, listOf(document)) }
        done(null)
    }
}

/** Stories on the web novel sites that might be this book, best match first. */
internal fun AppViewModel.webCandidates(document: String, done: (List<io.github.prithirajn.readync.source.WebNovels.Found>?) -> Unit) {
    val b = store.snapshot.books[document] ?: run { done(emptyList()); return }
    val title = b.title ?: run { done(emptyList()); return }
    viewModelScope.launch {
        val found = io { runCatching { io.github.prithirajn.readync.source.WebNovels.candidates(title, b.author) }.getOrNull() }
        if (io.github.prithirajn.readync.sync.SyncEngine.webSearchComplete()) {
            io { store.update { s -> s.copy(webSearched = s.webSearched + (document to System.currentTimeMillis() / 1000)) } }
        }
        done(found)
    }
}

internal fun AppViewModel.webNovel(document: String): io.github.prithirajn.readync.data.WebNovel? = store.snapshot.webNovels[document]

/** Why [details] can't go to [trackerId] (fan fiction on Goodreads), or null. */
internal fun AppViewModel.addRefusal(trackerId: String, details: io.github.prithirajn.readync.source.BookDetails): String? =
    Trackers.byId(trackerId)?.let { io.github.prithirajn.readync.sync.AddToTracker.refusal(it, details) }

internal fun AppViewModel.addTargets(document: String): List<Tracker> = io.github.prithirajn.readync.sync.AddToTracker.candidates(store, document)

/** Adds the book to [trackers] (each checked once more first) and syncs it there. */
internal fun AppViewModel.addToTrackers(
    document: String, trackers: List<Tracker>, details: io.github.prithirajn.readync.source.BookDetails,
    done: (List<io.github.prithirajn.readync.sync.AddToTracker.Outcome>) -> Unit,
) {
    viewModelScope.launch {
        val out = io { trackers.map { io.github.prithirajn.readync.sync.AddToTracker.add(store, document, it, details) } }
        val ok = out.count { it.error == null }
        notify(
            if (ok == out.size) "Added to ${out.joinToString(", ") { it.tracker.name }}" else "$ok of ${out.size} done",
            out.filter { it.error != null }.joinToString("\n") { it.text }.ifEmpty { null },
            error = ok < out.size,
        )
        done(out)
        if (ok > 0) syncNow(quiet = true)
    }
}

/** Seekquel's different position for a book: use it, or keep the one here. */
/** Picks a book's main source yourself (null: back to automatic). */
internal fun AppViewModel.chooseMainSource(document: String, source: String?) =
    edit(source?.let { "${io.github.prithirajn.readync.sync.Primary.name(it)} is this book's main source" } ?: "Main source back to automatic", {}) { io.github.prithirajn.readync.sync.Primary.choose(store, document, source) }

/** "Always use" a source: for one book, or all books when [document] is null. */
internal fun AppViewModel.trustSource(document: String?, source: String) =
    edit("${io.github.prithirajn.readync.sync.Primary.name(source)}'s positions are taken without asking" + (if (document == null) "" else " for this book"), {}, syncAfter = true) { io.github.prithirajn.readync.sync.Primary.trust(store, document, source) }

internal fun AppViewModel.untrustSource(document: String?, source: String) =
    edit("Asking about ${io.github.prithirajn.readync.sync.Primary.name(source)}'s positions again", {}) { io.github.prithirajn.readync.sync.Primary.untrust(store, document, source) }

/** Every waiting different-position card answered at once. */
internal fun AppViewModel.keepAllPositions() = edit("Kept the positions here", {}) { io.github.prithirajn.readync.sync.Primary.keepAll(store) }

internal fun AppViewModel.updateAllPositions() = edit("Using the new positions; they go to your trackers now", {}, syncAfter = true) { io.github.prithirajn.readync.sync.Primary.updateAll(store) }

/** "Move it back" on a different-position card: that source is set to the position here. */
internal fun AppViewModel.moveBackProgress(document: String) {
    val from = store.snapshot.progressAsks[document]?.source?.let { io.github.prithirajn.readync.sync.Primary.name(it) } ?: "It"
    edit("$from goes back to this position on the next sync", {}, syncAfter = true) {
        io.github.prithirajn.readync.sync.ProgressOverride.moveBack(store, document)
    }
}

internal fun AppViewModel.acceptSeekquelProgress(document: String) =
    edit("Using the new position; it goes to your trackers now", {}, syncAfter = true) {
        io.github.prithirajn.readync.sync.ProgressOverride.acceptSeekquel(store, document)
    }

/** "Reading it again?" on a finished book a source reports partway through. */
internal fun AppViewModel.rereadYes(document: String) =
    edit("Reading again; your trackers move it to Reading", {}, syncAfter = true) {
        io.github.prithirajn.readync.sync.ProgressOverride.rereadYes(store, document)
    }

internal fun AppViewModel.rereadNo(document: String) =
    edit("Kept as finished", {}) { io.github.prithirajn.readync.sync.ProgressOverride.rereadNo(store, document) }

internal fun AppViewModel.denySeekquelProgress(document: String) =
    edit(null, {}) { io.github.prithirajn.readync.sync.ProgressOverride.denySeekquel(store, document) }

internal fun AppViewModel.setManualStatus(document: String, status: ReadStatus) =
    edit(status.label, {}, syncAfter = true) { ManualBooks.setStatus(store, document, status) }

internal fun AppViewModel.editManual(document: String, title: String, author: String, pages: Int?, done: (String?) -> Unit) =
    edit("Saved", done, syncAfter = true) { ManualBooks.edit(store, document, title, author, pages) }

internal fun AppViewModel.removeManual(document: String, done: (String?) -> Unit) {
    val before = store.snapshot
    edit(null, { err -> if (err == null) notifyUndo("Removed", before, document); done(err) }) { ManualBooks.remove(store, document) }
}

/** The language [document]'s pages are read in, from now on. */
internal fun AppViewModel.setPageLang(document: String, code: String) {
    viewModelScope.launch { io { store.update { io.github.prithirajn.readync.sync.PageLang.set(it, document, code) } } }
}

/** Reads the page number off the photo at [uri]; the photo is deleted afterwards. */
internal fun AppViewModel.readPage(uri: android.net.Uri, photo: java.io.File, document: String, done: (PageReader.Guess?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            // Decoding a full-size photo is heavy: off the main thread.
            val b = store.snapshot.books[document]
            val lang = b?.let { io.github.prithirajn.readync.sync.PageLang.of(store.snapshot, it) }
            val lines = withContext(Dispatchers.IO) { PageScanner.read(getApplication(), uri, lang) }
            val guess = PageReader.guess(lines, b?.pageCount, b?.currentPage ?: b?.pageCount?.let { pc -> Math.round(b.percentage * pc).toInt() })
            // Digits of other scripts are misread now and then: always yours to check.
            done(if (lang != null) guess?.copy(confident = false) else guess, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't read the photo")
        } finally {
            runCatching { photo.delete() }
        }
    }
}

// ---- per-book links ----

/**
 * Searches [tracker] for picking a match by hand. Editions already on the user's shelves
 * there are marked and listed first, including a shelved edition of [title] that the
 * search itself didn't return.
 */
internal fun AppViewModel.search(tracker: Tracker, query: String, title: String?, author: String?, done: (List<RemoteBook>?, String?) -> Unit) {
    // A Goodreads book link or its number pasted (22 Dec): that book, without searching, so a bot
    // check on Goodreads' search doesn't stop you linking it. Its details come with the next sync.
    if (tracker.id == "goodreads") {
        val id = Regex("""goodreads\.com/(?:[a-z]{2}/)?book/show/(\d+)""").find(query)?.groupValues?.get(1)
            ?: query.trim().takeIf { it.matches(Regex("""\d{1,12}""")) }
        if (id != null) { done(listOf(RemoteBook(id, title ?: "Goodreads book $id", author)), null); return }
    }
    viewModelScope.launch {
        try {
            val results = io {
                val svc = store.snapshot.service(tracker.id)
                val session = Session(svc.credential)
                // Nothing for what was typed: try it without [tags], then the title before a colon, then without the author.
                val tries = listOf(
                    query,
                    Matcher.plainTitle(query),
                    Matcher.plainTitle(query).substringBefore(":").trim(),
                    title?.let { Matcher.plainTitle(it).substringBefore(":").trim() },
                ).filterNotNull().filter { it.length >= 2 }.distinct()
                var found: List<RemoteBook> = emptyList()
                for (q in tries) {
                    found = tracker.search(session, q, null)
                    if (found.isNotEmpty()) break
                }
                found = runCatching { tracker.describe(session, found) }.getOrDefault(found)
                val shelf = runCatching { tracker.shelfCandidates(session) }.getOrDefault(emptyList())
                if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) }
                val shelfIds = shelf.map { it.id }.toSet()
                val foundIds = found.map { it.id }.toSet()
                val shelvedToo = if (title == null) emptyList() else shelf.filter {
                    it.id !in foundIds && (Matcher.score(title, author, it) >= 0.6 || Matcher.sameBook(title, author, it.title, it.author))
                }
                (shelvedToo + found)
                    .map { if (it.id in shelfIds) it.copy(onShelf = true) else it }
                    .sortedByDescending { it.onShelf }
            }
            done(results, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Search failed")
        }
    }
}

/** Runs a book edit off the main thread; [done] gets the error, or null when it worked. */
internal fun AppViewModel.edit(success: String?, done: (String?) -> Unit, syncAfter: Boolean = false, action: () -> Unit) {
    viewModelScope.launch {
        val error = try {
            io { action() }
            null
        } catch (e: Exception) {
            e.message ?: "Something went wrong"
        }
        if (error != null) notify("Couldn't save", error, error = true) else success?.let { notify(it) }
        done(error)
        if (error == null && syncAfter) syncNow(quiet = true)
    }
}

/** Signs in to the Seekquel account (for covers and details on books added there); keeps only the token. */
internal fun AppViewModel.seekquelAccountSignIn(email: String, password: String, done: (String?) -> Unit) =
    edit("Signed in to your Seekquel account", done) {
        val svc = store.snapshot.service(io.github.prithirajn.readync.trackers.SeekquelTracker.id)
        val cred = io.github.prithirajn.readync.trackers.SeekquelTracker.accountSignIn(svc.credential, email, password)
        store.updateService(io.github.prithirajn.readync.trackers.SeekquelTracker.id) { it.copy(credential = cred) }
    }

/**
 * Signed in (or out) on the Seekquel website, for its tags: noted on the Seekquel link, and
 * books' tags looked up again so Seekquel's join them.
 */
/** Embertale's website cookies kept with its connection (null: signed out there), for reading the shelf back. */
internal fun AppViewModel.embertaleWebCookies(cookies: String?) {
    viewModelScope.launch {
        io {
            store.updateService(io.github.prithirajn.readync.trackers.EmbertaleTracker.id) { svc ->
                val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
                session.data.put("cookies", cookies ?: "")
                svc.copy(credential = session.encode())
            }
        }
        notify(if (cookies != null) "Signed in on the Embertale website" else "Signed out of the Embertale website",
            if (cookies != null) "Turn on \"Send my Embertale reading to other trackers\" to bring your Embertale shelf in." else null)
    }
}

internal fun AppViewModel.seekquelWebSignedIn(on: Boolean) {
    viewModelScope.launch {
        io {
            val id = io.github.prithirajn.readync.trackers.SeekquelTracker.id
            store.updateService(id) { svc ->
                val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
                session.data.put("webSignedIn", on)
                svc.copy(credential = session.encode())
            }
            if (on) store.update { s -> s.copy(facts = s.facts.mapValues { (_, f) -> if (f.sources.none { it.equals("Seekquel", true) }) f.copy(at = 0L) else f }) }
        }
        notify(if (on) "Signed in on the Seekquel website" else "Signed out of the Seekquel website",
            if (on) "Seekquel's moods, tropes and warnings join the others as each book's page opens." else null)
    }
}

/** How highlights go to Fable: "quote" cards (your note as the caption) or "text" posts; and the card style. */
internal fun AppViewModel.setFableHighlights(style: String? = null, theme: String? = null) {
    viewModelScope.launch {
        io {
            store.updateService("fable") { svc ->
                val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
                style?.let { session.data.put("highlightStyle", it) }
                theme?.let { session.data.put("quoteTheme", it) }
                svc.copy(credential = session.encode())
            }
        }
    }
}

internal fun AppViewModel.seekquelAccountSignOut() = edit("Signed out of your Seekquel account", {}) {
    val id = io.github.prithirajn.readync.trackers.SeekquelTracker.id
    val cred = io.github.prithirajn.readync.trackers.SeekquelTracker.accountSignOut(store.snapshot.service(id).credential)
    store.updateService(id) { it.copy(credential = cred) }
}

internal fun AppViewModel.editDetails(document: String, title: String, author: String, done: (String?) -> Unit) =
    edit("Saved", done, syncAfter = true) { editor.editDetails(document, title, author) }

internal fun AppViewModel.coverCandidates(document: String, query: String?, done: (List<CoverCandidate>?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            done(io { editor.coverCandidates(document, query) }, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't load covers")
        }
    }
}

/**
 * A cover from your photos (a picture of your own copy, or one you saved): made at most 1200 px
 * tall, kept in the app's storage, and used here only (servers and trackers keep theirs).
 */
internal fun AppViewModel.setOwnCover(document: String, uri: android.net.Uri, done: (String?) -> Unit) {
    val app = getApplication<android.app.Application>()
    edit("Cover changed", done) {
        val r = app.contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        r.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outHeight <= 0) throw io.github.prithirajn.readync.net.ServiceException("That picture couldn't be read")
        var sample = 1
        while (bounds.outHeight / (sample * 2) >= 1200) sample *= 2
        val bmp = r.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw io.github.prithirajn.readync.net.ServiceException("That picture couldn't be read")
        val dir = java.io.File(app.filesDir, "own-covers").apply { mkdirs() }
        // Its earlier photo cover, if any, goes (one kept per book).
        val stem = document.replace(RX_1, "_")
        dir.listFiles()?.filter { it.name.startsWith("$stem-") }?.forEach { it.delete() }
        val file = java.io.File(dir, "$stem-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        editor.setOwnCover(document, file)
    }
}

internal fun AppViewModel.setCover(document: String, url: String?, done: (String?) -> Unit) =
    edit(if (url == null) "Using the automatic cover" else "Cover changed", done) { editor.setCover(document, url) }

/** Leaves a book out of every count, wrap-up and chart, or counts it again. Its page, progress and trackers stay as they are. */
internal fun AppViewModel.setUncounted(document: String, uncounted: Boolean) {
    store.update { s -> io.github.prithirajn.readync.sync.Counted.set(s, document, uncounted) }
    notify(if (uncounted) "Left out of your stats" else "Counted in your stats again",
        if (uncounted) "It stays in your library and keeps syncing. Trackers keep their own counts." else null)
}

/** Your shelves for a book, whether it's a favourite and owned, and whether these go on to your trackers. */
internal fun AppViewModel.setMarks(document: String, shelves: List<String>, favorite: Boolean, owned: Boolean, send: Boolean) {
    store.update { s ->
        val b = s.books[document] ?: return@update s
        val extras = if (send) s.extras + (io.github.prithirajn.readync.sync.Marks.SEND to "1") else s.extras - io.github.prithirajn.readync.sync.Marks.SEND
        s.copy(books = s.books + (document to b.copy(shelves = shelves, favorite = favorite, owned = owned)), extras = extras)
    }
    if (send) syncNow(quiet = true)
}

internal fun AppViewModel.setPages(document: String, pages: Int?, done: (String?) -> Unit) =
    edit("Saved", done) { editor.setPages(document, pages) }

/** The phone's offset as JavaScript's getTimezoneOffset gives it (minutes, east negative). */
internal fun AppViewModel.tzOffset(): Int = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000

internal fun AppViewModel.loadDates(document: String, done: (BookDates?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            done(io { editor.dates(document, tzOffset()) }, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't load the dates")
        }
    }
}

internal fun AppViewModel.setDates(document: String, changes: Map<String, String?>, done: (String?) -> Unit) =
    edit("Dates saved", done, syncAfter = true) { editor.setDates(document, changes) }

internal fun AppViewModel.likelyDuplicates(document: String): List<Book> = editor.likelyDuplicates(document)

internal fun AppViewModel.merge(duplicate: String, into: String, stats: Boolean, done: (String?) -> Unit) {
    val before = store.snapshot
    edit(null, { err ->
        if (err == null) {
            // Undo separates them on the server again and puts the copy back here.
            notifyUndo("Merged", before, duplicate) { runCatching { CrossPointClient(store.snapshot.account!!).unmerge(duplicate) } }
        }
        done(err)
    }, syncAfter = true) { editor.merge(duplicate, into, stats) }
}

internal fun AppViewModel.separate(document: String, alias: String, done: (String?) -> Unit) =
    edit("Separated", done) { editor.separate(document, alias) }

internal fun AppViewModel.removeBook(document: String, done: (String?) -> Unit) =
    edit("Removed from your library", done) { editor.remove(document) }

/** Looks for the book's description again now, in every source. */
internal fun AppViewModel.lookAgain(document: String) {
    viewModelScope.launch {
        store.update { s -> s.books[document]?.let { b -> s.copy(books = s.books + (document to b.copy(detailsFetched = false))) } ?: s }
        io { runCatching { SyncEngine.loadDetails(store, document, force = true) } }
        val b = store.snapshot.books[document]
        if (b?.description == null) notify("Still no description", store.snapshot.detailsLooked[document]?.let { "Looked in $it." })
    }
}

internal fun AppViewModel.loadDetails(document: String) {
    val b = store.snapshot.books[document] ?: return
    // A manga or comic volume takes the trackers' name as soon as its page is open (tags already in hand).
    if (b.isMangaOrComic) viewModelScope.launch { io { runCatching { SyncEngine.adoptTrackerNames(store) } } }
    if (SyncEngine.needsFacts(store.snapshot, document)) {
        viewModelScope.launch { io { runCatching { SyncEngine.loadFacts(store, document) } } }
    }
    // Series and awards from ISFDB: only from here, one book at a time (Isfdb).
    viewModelScope.launch { io { runCatching { SyncEngine.loadIsfdb(store, document) } } }
    if (!SyncEngine.needsDetails(store.snapshot, b)) return
    viewModelScope.launch { io { runCatching { SyncEngine.loadDetails(store, document) } } }
}

/** A held book from a tracker's history: send it to every linked tracker from now on. */
internal fun AppViewModel.sendHeld(document: String) {
    viewModelScope.launch {
        // The book's highlights from that history go too (they were held with it).
        io { SyncEngine.release(store, document); Highlights.queueNeverSent(store, document) }
        notify("Sending to your trackers")
        syncNow(quiet = true)
    }
}

/** You've checked the match the app found on [tracker]: the book's first sync there goes ahead. */
/**
 * Opens the matched book's own page on [tracker] in the browser, to check it's the right book and
 * edition before confirming or changing the match. Says so when the tracker has no page to open.
 */
internal fun AppViewModel.openMatchPage(tracker: io.github.prithirajn.readync.trackers.Tracker, document: String) {
    val link = store.snapshot.link(tracker.id, document)?.takeIf { it.externalId != null || it.externalUuid != null } ?: return
    viewModelScope.launch {
        val url = io {
            val svc = store.snapshot.service(tracker.id)
            val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
            runCatching { tracker.bookPageUrl(session, link) }.getOrNull()
                .also { if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) } }
        }
        if (url == null && tracker.matchesByDocument) {
            notify("${tracker.name} doesn't have this book yet", "Your progress is kept there. Add the book from ${tracker.name}'s card.")
            return@launch
        }
        if (url == null) { notify("${tracker.name} has no page to open for this book", "Change match shows what it's matched to."); return@launch }
        runCatching {
            getApplication<Application>().startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { notify("Couldn't open ${tracker.name}", url, error = true) }
    }
}

/** What [tracker] has behind this book ([io.github.prithirajn.readync.trackers.Tracker.behind]), asked now; null when it can't be. */
internal fun AppViewModel.behind(tracker: io.github.prithirajn.readync.trackers.Tracker, document: String, done: (io.github.prithirajn.readync.trackers.Behind?) -> Unit) {
    val link = store.snapshot.link(tracker.id, document) ?: return done(null)
    viewModelScope.launch {
        done(io {
            val session = io.github.prithirajn.readync.trackers.Session(store.snapshot.service(tracker.id).credential)
            runCatching { tracker.behind(session, link) }.getOrNull()
                .also { if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) } }
        })
    }
}

internal fun AppViewModel.confirmMatch(tracker: io.github.prithirajn.readync.trackers.Tracker, document: String) {
    viewModelScope.launch {
        io {
            store.snapshot.link(tracker.id, document)?.let { store.putLink(it.copy(confirmed = true)) }
            SyncEngine.queue(store, tracker.id, listOf(document))
        }
        syncNow(quiet = true)
    }
}

/** Every match the app found for this book is right: all of them go ahead. */
internal fun AppViewModel.confirmAllMatches(document: String) {
    viewModelScope.launch {
        io {
            for (l in store.snapshot.links.values.filter { it.document == document && it.externalId != null && !it.confirmed && it.source != io.github.prithirajn.readync.data.LinkSource.NONE }) {
                store.putLink(l.copy(confirmed = true))
                SyncEngine.queue(store, l.service, listOf(document))
            }
        }
        notify("Matches confirmed", "Sending to your trackers.")
        syncNow(quiet = true)
    }
}

/** "Sync this book now": its own source checked, then only this book sent to its trackers. */
internal fun AppViewModel.syncBook(document: String) {
    viewModelScope.launch {
        val result = io {
            for (id in store.snapshot.services.values.filter { it.linked && it.enabled }.map { it.id }) {
                SyncEngine.queue(store, id, listOf(document))
            }
            SyncEngine(store).runForBook(document)
        }
        notify(result.message, error = result.failed || result.needsAttention.isNotEmpty())
    }
}

/** Explains the SFF series/world context for [cluster] using the on-device AI model (or lore fallback). */
internal fun AppViewModel.explainSffContext(
    cluster: io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster,
    bodyMarkdown: String,
    done: (String, Boolean) -> Unit,
) {
    viewModelScope.launch {
        val (explanation, usedLlm) = io {
            io.github.prithirajn.readync.sync.SffArtifactAi.explainContext(cluster, bodyMarkdown, store.snapshot)
        }
        done(explanation, usedLlm)
    }
}

/** Synthesizes how multiple clubbed sources cover [cluster] using the on-device AI model. */
internal fun AppViewModel.compareSffPerspectives(
    cluster: io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster,
    bodyMarkdown: String,
    done: (String, Boolean) -> Unit,
) {
    viewModelScope.launch {
        val (synthesis, usedLlm) = io {
            io.github.prithirajn.readync.sync.SffArtifactAi.comparePerspectives(cluster, bodyMarkdown)
        }
        done(synthesis, usedLlm)
    }
}

/** Runs an on-device AI spoiler check on [cluster] against the reader's active/unfinished books. */
internal fun AppViewModel.checkSffSpoilers(
    cluster: io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster,
    bodyMarkdown: String,
    done: (String, Boolean) -> Unit,
) {
    viewModelScope.launch {
        val (verdict, usedLlm) = io {
            io.github.prithirajn.readync.sync.SffArtifactAi.checkArticleSpoilers(cluster, bodyMarkdown, store.snapshot)
        }
        done(verdict, usedLlm)
    }
}

/** How you're reading a book ("physical", "ebook", "audiobook"; null to not say), 20 Dec. */
internal fun AppViewModel.setFormat(document: String, format: String?) {
    store.update { s ->
        val b = s.books[document] ?: return@update s
        s.copy(books = s.books + (document to b.copy(format = format)))
    }
}
