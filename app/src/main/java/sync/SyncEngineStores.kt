package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.sync.SyncEngine.*
import io.github.prithirajn.readync.sync.SyncEngine.Companion.DAY
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KINDLE_EVERY_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.LIBBY_LOOKUPS_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.edited
import io.github.prithirajn.readync.sync.SyncEngine.Companion.isOffline
import io.github.prithirajn.readync.sync.SyncEngine.Companion.queue
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Pending
import io.github.prithirajn.readync.data.ProgressAsk
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.SendEvent
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.net.NetworkException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.net.ReviewTextNotTaken
import io.github.prithirajn.readync.source.Change
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.source.KosyncClient
import io.github.prithirajn.readync.source.LibbyClient
import io.github.prithirajn.readync.source.OpenLibrary
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.LibraryBook
import io.github.prithirajn.readync.trackers.ReviewSupport
import io.github.prithirajn.readync.trackers.PrivacySupport
import io.github.prithirajn.readync.trackers.RemoteBook
import io.github.prithirajn.readync.trackers.SeekquelTracker
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.trackers.Trackers
import java.util.concurrent.locks.ReentrantLock

// SyncEngine functions for this part of sync, as extensions (split out of SyncEngine.kt).

/**
 * Reads Kindle books, Whispersync positions, and notebook highlights from read.amazon.in/.com.
 * Direct Kindle progress takes precedence over Goodreads.
 */
internal fun SyncEngine.pullKindle(force: Boolean = false) {
    val account = store.snapshot.kindle ?: return
    if (!account.enabled) return
    val startedAt = System.currentTimeMillis()
    // Amazon is strict about automated requests: asked at most every few hours (worked or not),
    // unless you tap its health light.
    if (!force && startedAt - store.snapshot.kindleTriedAt < KINDLE_EVERY_MS) return
    store.update { it.copy(kindleTriedAt = startedAt) }
    val wasNeverChecked = store.snapshot.kindleOkAt == 0L || store.snapshot.kindleError != null
    val client = io.github.prithirajn.readync.source.KindleClient(account)
    try {
        val items: List<io.github.prithirajn.readync.trackers.LibraryBook> = client.library().let { own ->
            own + io.github.prithirajn.readync.source.KindleSent.books(io.github.prithirajn.readync.source.BookCopies.appContext, force).filter { b -> own.none { it.id == b.id } }
        }
        val currentBooks = store.snapshot.books
        // Highlights fetched this time (document -> all of that book's), and what they were fetched for.
        val fetchedClips = HashMap<String, List<Clipping>>()
        val seenNow = HashMap<String, String>()
        val lengthsNow = HashMap<String, Int>()
        if (account.syncHighlights) {
            val seen = store.snapshot.kindleSeen
            val sec0 = startedAt / 1000
            for (item in items) {
                if (item.mediaKind == io.github.prithirajn.readync.source.KindleSent.SENT) continue
                // Prefer an active CrossPoint reader book if the user moved to CrossPoint
                val cpMatch = currentBooks.values.firstOrNull { b ->
                    b.origin == null && b.title != null && Matcher.sameBook(item.title, item.author, b.title, b.author)
                }
                val matched = cpMatch
                    ?: currentBooks["kindle:${item.id}"]
                    ?: currentBooks.values.firstOrNull { b ->
                        b.title != null && Matcher.sameBook(item.title, item.author, b.title, b.author)
                    }
                // Only books you've started are brought in, so only theirs are worth fetching.
                if (matched == null && (item.fraction ?: 0.0) <= 0.0) continue
                val matchDoc = matched?.document ?: "kindle:${item.id}"
                // Fetched again only when the notebook shows a newer "last annotated", or (when it
                // shows none) once a day, or when you've read on.
                val stamp = client.notebookStamps[item.id]
                val last = seen[item.id]
                val readOn = matched != null && (item.fraction ?: 0.0) > matched.percentage + 0.005
                val due = when {
                    last == null -> true
                    stamp != null -> stamp != last
                    else -> readOn || (last.removePrefix("t:").toLongOrNull()?.let { sec0 - it >= DAY } ?: true)
                }
                if (!due) continue
                // The book's length places each highlight; asked once per book.
                val length = store.snapshot.kindleLengths[item.id]
                    ?: run { runCatching { client.progress(item.id) }; client.lengths[item.id] }?.also { lengthsNow[item.id] = it }
                val clips = client.clippings(item.id, matchDoc, length, matched?.pageCount) ?: continue
                fetchedClips[matchDoc] = clips
                seenNow[item.id] = stamp ?: "t:$sec0"
            }
        }

        val now = System.currentTimeMillis()
        val sec = now / 1000
        var added = 0
        var moved = 0
        var newHighlights = 0
        val docsToQueue = ArrayList<String>()

        store.update { s ->
            val books = HashMap(s.books)
            val links = HashMap(s.links)
            val pending = HashMap(s.pending)
            var toCp = s.toCrossPoint
            var toKo = s.toKosync
            val allClips = ArrayList(s.kindleClips)
            val oldClipIds = s.kindleClips.map { it.id }.toSet()
            // Highlights whose id changed (old position-based ids): old id -> new id.
            val renamed = HashMap<String, String>()
            val removed = HashMap(s.removedBooks)

            for (item in items) {
                val kindleDoc = "kindle:${item.id}"
                val oldKindle = books[kindleDoc]
                val cpBook = books.values.firstOrNull { b ->
                    b.origin == null && b.title != null && Matcher.sameBook(item.title, item.author, b.title, b.author)
                }
                val existing = cpBook
                    ?: oldKindle
                    // Merged into another book here: that book, however its title is written.
                    ?: BookEditor.mergedInto(books, kindleDoc)
                    ?: books.values.firstOrNull { b ->
                        b.title != null && Matcher.sameBook(item.title, item.author, b.title, b.author)
                    }
                val doc = existing?.document ?: kindleDoc

                val remPct = removed[doc] ?: removed[kindleDoc]
                val itemPct = item.fraction ?: 0.0
                // Only books you've started on Kindle come in (a notebook entry with no progress doesn't).
                if (existing == null && itemPct <= 0.0) continue
                if (existing == null && remPct != null) {
                    if (itemPct <= remPct + 0.001) {
                        // Stays removed! No further progress made since removal.
                        continue
                    } else {
                        // Additional progress made: re-add to library
                        removed.remove(doc)
                        removed.remove(kindleDoc)
                    }
                }

                // If the user started on Kindle and later opened the book on CrossPoint, unify into CrossPoint
                if (cpBook != null && oldKindle != null && cpBook.document != kindleDoc) {
                    val cpDoc = cpBook.document
                    books.remove(kindleDoc)
                    pending.keys.removeAll { it.endsWith("|$kindleDoc") }
                    for (l in links.values.filter { it.document == kindleDoc }) {
                        links.remove(l.key)
                        if (l.externalId != null && l.source != LinkSource.NONE) {
                            val targetKey = Link.key(l.service, cpDoc)
                            if (links[targetKey]?.externalId == null) {
                                links[targetKey] = l.copy(document = cpDoc)
                            }
                        }
                    }
                    for (i in allClips.indices) {
                        if (allClips[i].document == kindleDoc) {
                            allClips[i] = allClips[i].copy(document = cpDoc)
                        }
                    }
                }

                // Read again: Kindle's old finished position doesn't undo it; only new reading counts.
                val rereadAt = s.rereads[doc]
                val rereading = rereadAt != null && existing != null && existing.status != ReadStatus.FINISHED
                val bestPrevPct = if (rereading) existing.percentage else maxOf(existing?.percentage ?: 0.0, oldKindle?.percentage ?: 0.0)
                val nextPct = if (rereading && itemPct >= 0.98) bestPrevPct else maxOf(bestPrevPct, itemPct)
                val prevFinished = !rereading && (existing?.status == ReadStatus.FINISHED || oldKindle?.status == ReadStatus.FINISHED)
                val nextStatus = if (prevFinished || nextPct >= 0.98) {
                    ReadStatus.FINISHED
                } else {
                    existing?.status ?: item.status
                }

                if (existing == null) {
                    added++
                    val autoEnable = s.settings.autoEnableNewBooks
                    if (!autoEnable) {
                        for (t in Trackers.all) {
                            val key = Link.key(t.id, doc)
                            if (links[key] == null) {
                                links[key] = Link(t.id, doc, null, source = LinkSource.NONE, note = "Not synced")
                            }
                        }
                        // Do NOT add to docsToQueue!
                    } else {
                        docsToQueue.add(doc)
                    }
                } else if (nextPct > existing.percentage + 0.005 || nextStatus != existing.status) {
                    moved++
                    docsToQueue.add(doc)
                    if (existing.origin == null) {
                        toCp = toCp + doc
                        if (s.kosync != null) toKo = toKo + doc
                    }
                }

                val stamp = if (existing == null || nextPct > existing.percentage + 0.005) maxOf(sec, (existing?.timestamp ?: 0L) + 1) else existing.timestamp
                val b = (existing ?: Book(
                    document = doc,
                    title = item.title,
                    author = item.author,
                    percentage = nextPct,
                    status = nextStatus,
                    timestamp = stamp,
                    coverUrl = item.coverUrl,
                    origin = "kindle",
                )).copy(
                    percentage = nextPct,
                    status = nextStatus,
                    coverUrl = existing?.coverUrl ?: oldKindle?.coverUrl ?: item.coverUrl,
                    rating = existing?.rating ?: oldKindle?.rating,
                    review = existing?.review ?: oldKindle?.review, oneLiner = existing?.oneLiner ?: oldKindle?.oneLiner,
                    startedAt = listOfNotNull(existing?.startedAt, oldKindle?.startedAt).minOrNull(),
                    finishedAt = existing?.finishedAt ?: oldKindle?.finishedAt,
                    timestamp = stamp,
                    // Kindle read further: that stands, like progress you set yourself, until the book's
                    // own source (CrossPoint, or the tracker it came from, e.g. Seekquel) reports reading after it.
                    // Without this, a book brought in from Seekquel would be put back by Seekquel on the same sync.
                    manualAt = if (existing != null && existing.origin != "kindle" && nextPct > existing.percentage + 0.005) stamp else existing?.manualAt,
                )
                books[doc] = b

                fetchedClips[doc]?.let { fetched ->
                    val before = allClips.filter { it.document == doc }
                    val clips = fetched.map { c ->
                        // The same highlight as before (by id, or by its text under an older id):
                        // it keeps when it was first seen, and what was sent stays sent.
                        val prev = before.firstOrNull { it.id == c.id } ?: before.firstOrNull { it.text == c.text }
                        if (prev != null && prev.id != c.id) renamed[prev.id] = c.id
                        if (prev != null) c.copy(createdAt = prev.createdAt) else c
                    }
                    newHighlights += clips.count { c -> c.id !in oldClipIds && before.none { it.text == c.text } }
                    allClips.removeAll { it.document == doc }
                    allClips.addAll(clips)
                }
            }
            s.copy(
                books = books,
                links = links,
                pending = pending,
                toCrossPoint = toCp,
                toKosync = toKo,
                kindleClips = allClips,
                // What was sent, edited, hidden or queued under an old id carries over to the new one.
                sentClippings = if (renamed.isEmpty()) s.sentClippings else s.sentClippings + s.sentClippings.mapNotNull { k ->
                    val i = k.indexOf('|'); renamed[k.substring(i + 1)]?.let { k.substring(0, i + 1) + it }
                },
                clipRemote = if (renamed.isEmpty()) s.clipRemote else s.clipRemote + s.clipRemote.mapNotNull { (k, v) ->
                    val i = k.indexOf('|'); renamed[k.substring(i + 1)]?.let { (k.substring(0, i + 1) + it) to v }
                },
                clipEdits = if (renamed.isEmpty()) s.clipEdits else s.clipEdits + s.clipEdits.mapNotNull { (k, v) -> renamed[k]?.let { it to v } },
                clipHidden = if (renamed.isEmpty()) s.clipHidden else s.clipHidden + s.clipHidden.mapNotNull { renamed[it] },
                clipChecked = if (renamed.isEmpty()) s.clipChecked else s.clipChecked + s.clipChecked.mapNotNull { (k, v) -> renamed[k]?.let { it to v } },
                kindleOkAt = now,
                kindleError = null,
                kindleSeen = s.kindleSeen + seenNow,
                kindleLengths = s.kindleLengths + lengthsNow,
                removedBooks = removed,
            )
        }

        if (docsToQueue.isNotEmpty()) {
            val snap = store.snapshot
            for (t in Trackers.all) {
                if (snap.service(t.id).let { it.linked && it.enabled }) {
                    queue(store, t.id, docsToQueue)
                }
            }
        }

        val logParts = ArrayList<String>()
        if (added > 0) logParts.add("Brought in $added book${if (added == 1) "" else "s"} from Kindle")
        if (moved > 0) logParts.add("$moved book${if (moved == 1) "" else "s"} moved ahead on Kindle")
        if (newHighlights > 0) logParts.add("$newHighlights new highlight${if (newHighlights == 1) "" else "s"}")

        if (logParts.isNotEmpty()) {
            store.log("kindle", logParts.joinToString(" · "))
        } else if (items.isEmpty()) {
            store.log("kindle", "Connected to ${account.domain} (0 active or annotated books found)")
        } else if (wasNeverChecked) {
            store.log("kindle", "Connected to ${account.domain}: ${items.size} book${if (items.size == 1) "" else "s"} checked")
        }
    } catch (e: io.github.prithirajn.readync.net.AuthException) {
        store.update { it.copy(kindleError = Health.describeKindle(e)) }
        store.log("kindle", "Amazon Kindle: sign in again", error = true)
    } catch (e: Exception) {
        store.update { it.copy(kindleError = Health.describeKindle(e)) }
        store.log("kindle", "Kindle: ${e.message}", error = true)
    }
}

/** An audiobook's exact place: how far (0–1), the chapter and how far into it, and a label ("Chapter 14 · 6 min in"). */
internal data class AudibleSpot(val fraction: Double, val chapter: String?, val chapterIndex: Int?, val intoChapter: Double, val label: String?)

/** Chapter lists, by title: they don't change, so asked once per run of the app. */
private val audibleChapters = java.util.concurrent.ConcurrentHashMap<String, io.github.prithirajn.readync.source.AudibleClient.Chapters>()
private val RX_LABEL_CH = Regex("""^\s*(chapter|ch\.?)\s+""", RegexOption.IGNORE_CASE)

private fun b0Place(b: Book) = b.place

/**
 * The titles you're part-way through, placed exactly (23 Dec): Audible's saved place for each
 * (/1.0/annotations/lastpositions) over the title's length, and its chapter from the chapter list
 * (/1.0/content/…/metadata, chapter_info; a few new titles per sync, then kept). Best effort: without
 * them, the library's own percent stands.
 */
internal fun SyncEngine.audibleExact(lib: io.github.prithirajn.readync.source.AudibleClient.Library): Map<String, AudibleSpot> {
    val client = io.github.prithirajn.readync.source.AudibleClient(lib.account)
    val going = lib.titles.filter { it.status != ReadStatus.FINISHED && it.percent > 0.0 }
    if (going.isEmpty()) return emptyMap()
    val positions = runCatching { client.lastPositions(going.map { it.asin }) }.getOrDefault(emptyMap())
    var asked = 0
    val out = HashMap<String, AudibleSpot>()
    for (t in going) {
        val (ms, _) = positions[t.asin] ?: continue
        val chapters = audibleChapters[t.asin] ?: if (asked < 8) {
            asked++
            runCatching { client.chapters(t.asin) }.getOrNull()?.also { audibleChapters[t.asin] = it }
        } else null
        val runtime = chapters?.runtimeMs?.takeIf { it > 0 } ?: t.minutes?.let { it * 60_000L } ?: continue
        val fraction = (ms.toDouble() / runtime).coerceIn(0.0, 1.0)
        val at = chapters?.at(ms)
        val mins = at?.let { c -> chapters?.list?.getOrNull(c.first)?.let { ((ms - it.startMs) / 60_000L).toInt() } }
        val label = at?.let { c ->
            val name = c.second.let { n -> if (n.length > 40) n.take(39) + "\u2026" else n }
            if (mins != null && mins > 0) "$name \u00B7 $mins min in" else name
        }
        out[t.asin] = AudibleSpot(fraction, at?.second, at?.first, at?.third ?: 0.0, label)
    }
    return out
}

/**
 * The audiobook's place on the same book in another form (the ebook on CrossPoint): its chapter's
 * number found in the ebook's chapters (from its copy on this phone), and as far into it. Null when
 * either doesn't number its chapters, or there's no copy: then the audiobook's own share stands.
 */
internal fun audibleOnBook(document: String, spot: AudibleSpot): Double? {
    val name = spot.chapter ?: return null
    val a = io.github.prithirajn.readync.trackers.Anchors
    val n = a.key(name).first ?: a.key(name.replace(RX_LABEL_CH, "Chapter ")).first ?: return null
    val bytes = a.phoneCopy(document) ?: return null
    val starts = ReadingTime.chapterStarts(io.github.prithirajn.readync.source.EpubText.outline(bytes))
    val i = starts.indexOfFirst { it.second == n }.takeIf { it >= 0 } ?: return null
    val from = starts[i].first
    val to = starts.getOrNull(i + 1)?.first ?: 1.0
    val chars = (from + spot.intoChapter * (to - from)).coerceIn(0.0, 1.0)
    return a.charsToReader(document, chars).coerceIn(0.0, 1.0)
}

/** Extras: "1" when finished Audible titles come in too, as past reading. */
internal const val AUDIBLE_HISTORY = "audible.history"

/**
 * What you're listening to on Audible: each title you've started and not finished (and any
 * already brought in, so finishing it is seen). A title that's already in the library (the
 * ebook on CrossPoint or Kindle, the same ISBN, or the same title and author) is that book, not
 * a second one: its position moves to Audible's when that's further along, and your trackers
 * are told. The reader itself isn't moved. Anything else comes in as an audiobook.
 */
internal fun SyncEngine.pullAudible() {
    val account = store.snapshot.audible ?: return
    if (!account.enabled) return
    val known = store.snapshot.books.values.flatMap { b -> (listOf(b.document) + b.aliases).filter { it.startsWith("audible:") } }
        .map { it.removePrefix("audible:") }.toSet()
    val history = store.snapshot.extras[AUDIBLE_HISTORY] == "1"
    try {
        val lib = io.github.prithirajn.readync.source.AudibleClient(account).library(known, history)
        val sec = System.currentTimeMillis() / 1000
        val exact = audibleExact(lib)
        val docsToQueue = LinkedHashSet<String>()
        var added = 0
        var pastAdded = 0
        var moved = 0
        store.update { s ->
            val books = s.books.toMutableMap()
            val links = s.links.toMutableMap()
            val removed = HashMap(s.removedBooks)
            for (t0 in lib.titles) {
                // Where Audible's player last saved your place, when it has it (23 Dec): to the second, not the library's rounded percent.
                val ex = exact[t0.asin]
                val t = if (ex != null && t0.status != ReadStatus.FINISHED) t0.copy(percent = ex.fraction) else t0
                val aDoc = "audible:${t.asin}"
                val existing = books[aDoc]
                    ?: books.values.firstOrNull { aDoc in it.aliases }
                    ?: books.values.firstOrNull { b -> !b.held && t.isbn != null && b.isbn == t.isbn }
                    ?: books.values.firstOrNull { b -> !b.held && b.title != null && Matcher.sameBook(t.title, t.author, b.title, b.author) }
                if (existing == null) {
                    if (aDoc.removePrefix("audible:") in known) continue
                    // Removed from the library: stays removed unless you've listened further since.
                    val remPct = removed[aDoc]
                    if (remPct != null) {
                        if (t.percent <= remPct + 0.001 && t.status != ReadStatus.FINISHED) continue
                        removed.remove(aDoc)
                    }
                    added++
                    // A finished one from your history (23 Dec): kept here as past reading, sent to no tracker until you say.
                    val past = t.status == ReadStatus.FINISHED
                    if (past) pastAdded++
                    books[aDoc] = Book(
                        document = aDoc, title = t.title, author = t.author, percentage = t.percent, status = t.status,
                        timestamp = if (past) (t.finishedAt ?: sec) else sec, coverUrl = t.coverUrl, origin = "audible", isbn = t.isbn,
                        finishedAt = if (past) (t.finishedAt ?: sec) else null,
                        description = t.description, descriptionSource = t.description?.let { "Audible" },
                        held = past, place = if (past) null else ex?.label,
                    )
                    if (past) continue
                    // New books start paused unless "Auto-sync new books" is on, like the reader's.
                    if (s.settings.autoEnableNewBooks) docsToQueue += aDoc
                    else for (tr in Trackers.all) {
                        val key = Link.key(tr.id, aDoc)
                        if (links[key] == null) links[key] = Link(tr.id, aDoc, null, source = LinkSource.NONE, note = "Not synced")
                    }
                    continue
                }
                val doc = existing.document
                // History only names a book you have: a finished title from before doesn't finish one you're reading now.
                if (t.status == ReadStatus.FINISHED && aDoc.removePrefix("audible:") !in known && existing.status != ReadStatus.FINISHED &&
                    (t.finishedAt ?: 0L) < (existing.startedAt ?: existing.timestamp)) {
                    if (aDoc !in existing.aliases && doc != aDoc) books[doc] = existing.copy(aliases = existing.aliases + aDoc)
                    continue
                }
                val finished = existing.status == ReadStatus.FINISHED || t.status == ReadStatus.FINISHED
                // An ebook (or other book) the audiobook is: its place found by chapter, when both number them.
                val mapped = if (doc != aDoc && ex != null) audibleOnBook(doc, ex) else null
                val tp = mapped ?: t.percent
                if (doc == aDoc && ex != null && b0Place(existing) != ex.label) books[doc] = existing.copy(place = ex.label)
                val ahead = tp > existing.percentage + 0.005
                val becameFinished = t.status == ReadStatus.FINISHED && existing.status != ReadStatus.FINISHED
                var b = books[doc] ?: existing
                if (doc != aDoc && aDoc !in b.aliases) b = b.copy(aliases = b.aliases + aDoc)
                if (ahead || becameFinished) {
                    moved++
                    val pct = maxOf(existing.percentage, if (becameFinished) t.percent else tp)
                    val pages = b.pageCount
                    b = b.copy(
                        percentage = pct,
                        status = if (finished) ReadStatus.FINISHED else ReadStatus.READING,
                        timestamp = maxOf(sec, existing.timestamp + 1),
                        pagesRead = if (pages != null && pages > 0) Math.round(pct * pages).toInt().coerceIn(0, pages) else b.pagesRead,
                        finishedAt = b.finishedAt ?: if (finished) (t.finishedAt ?: sec) else null,
                        coverUrl = b.coverUrl ?: t.coverUrl,
                    )
                    docsToQueue += doc
                }
                books[doc] = b
            }
            s.copy(books = books, links = links, removedBooks = removed, audible = lib.account.copy(enabled = account.enabled), audibleOkAt = System.currentTimeMillis(), audibleError = null)
        }
        if (docsToQueue.isNotEmpty()) {
            val snap = store.snapshot
            for (tr in Trackers.all) if (snap.service(tr.id).let { it.linked && it.enabled }) queue(store, tr.id, docsToQueue)
        }
        val parts = listOfNotNull(
            (added - pastAdded).takeIf { it > 0 }?.let { "Brought in $it audiobook${if (it == 1) "" else "s"}" },
            pastAdded.takeIf { it > 0 }?.let { "$it finished audiobook${if (it == 1) "" else "s"} from your history (kept here, not sent)" },
            moved.takeIf { it > 0 }?.let { "$it book${if (it == 1) "" else "s"} moved ahead on Audible" },
        )
        if (parts.isNotEmpty()) store.log("audible", parts.joinToString(" \u00B7 "))
    } catch (e: AuthException) {
        store.update { it.copy(audibleError = Health.describeAudible(e)) }
        store.log("audible", "Audible: sign in again", error = true)
    } catch (e: io.github.prithirajn.readync.net.BusyException) {
        // Asked to slow down: no error shown, it's simply read next sync.
        store.log("audible", "Audible: ${e.message}")
    } catch (e: Exception) {
        store.update { it.copy(audibleError = Health.describeAudible(e)) }
        store.log("audible", "Audible: ${e.message}", error = true)
    }
}

/**
 * Reads your Everand titles (Saved and reading history: books, audiobooks and comics) and how
 * far in you are. A title you also have elsewhere stays one book, at whichever place is further
 * along; positions only move forward.
 */
internal fun SyncEngine.pullEverand() {
    val account = store.snapshot.everand ?: return
    if (!account.enabled) return
    try {
        val lib = io.github.prithirajn.readync.source.EverandClient(account).library()
        val sec = System.currentTimeMillis() / 1000
        val docsToQueue = LinkedHashSet<String>()
        var added = 0
        var moved = 0
        var newHighlights = 0
        store.update { s ->
            val clips = ArrayList(s.everandClips)
            val oldClipIds = s.everandClips.map { it.id }.toSet()
            val books = s.books.toMutableMap()
            val links = s.links.toMutableMap()
            val removed = HashMap(s.removedBooks)
            fun takeClips(doc: String, t: io.github.prithirajn.readync.source.EverandClient.Title): Int {
                if (!account.syncHighlights || t.highlights.isEmpty()) return 0
                val mine = t.highlights.map { h ->
                    io.github.prithirajn.readync.source.Clipping(
                        id = "everand-${h.id}", document = doc, text = h.text, note = h.note,
                        chapter = null, createdAt = h.createdAt,
                    )
                }
                clips.removeAll { c -> c.id.startsWith("everand-") && (c.document == doc || mine.any { it.id == c.id }) }
                clips.addAll(mine)
                return mine.count { it.id !in oldClipIds }
            }
            for (t in lib.titles) {
                val eDoc = "everand:${t.id}"
                val existing = books[eDoc]
                    ?: books.values.firstOrNull { eDoc in it.aliases }
                    ?: books.values.firstOrNull { b -> !b.held && b.title != null && Matcher.sameBook(t.title, t.author, b.title, b.author) }
                if (existing == null) {
                    // Only what you've started or finished comes in, not every title you saved.
                    if (t.percent <= 0.0 && !t.finished && t.highlights.isEmpty()) continue
                    val remPct = removed[eDoc]
                    if (remPct != null) {
                        if (t.percent <= remPct + 0.001 && t.status != ReadStatus.FINISHED) continue
                        removed.remove(eDoc)
                    }
                    added++
                    books[eDoc] = Book(
                        document = eDoc, title = t.title, author = t.author, percentage = if (t.finished) 1.0 else t.percent,
                        status = if (t.status == ReadStatus.TO_READ) ReadStatus.READING else t.status, timestamp = sec, coverUrl = t.coverUrl, origin = "everand",
                        finishedAt = if (t.status == ReadStatus.FINISHED) sec else null,
                    )
                    if (s.settings.autoEnableNewBooks) docsToQueue += eDoc
                    else for (tr in Trackers.all) {
                        val key = Link.key(tr.id, eDoc)
                        if (links[key] == null) links[key] = Link(tr.id, eDoc, null, source = LinkSource.NONE, note = "Not synced")
                    }
                    newHighlights += takeClips(eDoc, t)
                    continue
                }
                val doc = existing.document
                val pct = if (t.finished) maxOf(t.percent, existing.percentage) else t.percent
                val finished = existing.status == ReadStatus.FINISHED || t.status == ReadStatus.FINISHED
                val ahead = pct > existing.percentage + 0.005
                val becameFinished = t.status == ReadStatus.FINISHED && existing.status != ReadStatus.FINISHED
                var b = existing
                if (doc != eDoc && eDoc !in b.aliases) b = b.copy(aliases = b.aliases + eDoc)
                if (ahead || becameFinished) {
                    moved++
                    val next = if (becameFinished) maxOf(existing.percentage, pct, 1.0) else maxOf(existing.percentage, pct)
                    val pages = b.pageCount
                    b = b.copy(
                        percentage = next,
                        status = if (finished) ReadStatus.FINISHED else ReadStatus.READING,
                        timestamp = maxOf(sec, existing.timestamp + 1),
                        pagesRead = if (pages != null && pages > 0) Math.round(next * pages).toInt().coerceIn(0, pages) else b.pagesRead,
                        finishedAt = b.finishedAt ?: if (finished) sec else null,
                        coverUrl = b.coverUrl ?: t.coverUrl,
                    )
                    docsToQueue += doc
                }
                books[doc] = b
                newHighlights += takeClips(doc, t)
            }
            s.copy(books = books, links = links, removedBooks = removed, everandClips = clips, everandOkAt = System.currentTimeMillis(), everandError = null)
        }
        if (docsToQueue.isNotEmpty()) {
            val snap = store.snapshot
            for (tr in Trackers.all) if (snap.service(tr.id).let { it.linked && it.enabled }) queue(store, tr.id, docsToQueue)
        }
        val parts = listOfNotNull(
            added.takeIf { it > 0 }?.let { "Brought in $it title${if (it == 1) "" else "s"}" },
            moved.takeIf { it > 0 }?.let { "$it book${if (it == 1) "" else "s"} moved ahead on Everand" },
            newHighlights.takeIf { it > 0 }?.let { "$it new highlight${if (it == 1) "" else "s"}" },
        )
        if (parts.isNotEmpty()) store.log("everand", parts.joinToString(" \u00B7 "))
    } catch (e: AuthException) {
        store.update { it.copy(everandError = Health.describeEverand(e)) }
        store.log("everand", "Everand: sign in again", error = true)
    } catch (e: Exception) {
        store.update { it.copy(everandError = Health.describeEverand(e)) }
        store.log("everand", "Everand: ${e.message}", error = true)
    }
}

/**
 * Reads your hoopla borrows (books, audiobooks and comics), how far in you are, and the
 * highlights and notes from hoopla's reader. A title you also have elsewhere stays one book,
 * at whichever place is further along; positions only move forward.
 */
internal fun SyncEngine.pullHoopla() {
    val account = store.snapshot.hoopla ?: return
    if (!account.enabled) return
    try {
        val lib = io.github.prithirajn.readync.source.HooplaClient(account).library()
        val sec = System.currentTimeMillis() / 1000
        val docsToQueue = LinkedHashSet<String>()
        var added = 0
        var moved = 0
        var newHighlights = 0
        store.update { s ->
            val books = s.books.toMutableMap()
            val links = s.links.toMutableMap()
            val removed = HashMap(s.removedBooks)
            val clips = ArrayList(s.hooplaClips)
            val oldClipIds = s.hooplaClips.map { it.id }.toSet()
            for (t in lib.titles) {
                val hDoc = "hoopla:${t.titleId}"
                val pct = t.percent ?: 0.0
                val existing = books[hDoc]
                    ?: books.values.firstOrNull { hDoc in it.aliases }
                    ?: books.values.firstOrNull { b -> !b.held && b.title != null && Matcher.sameBook(t.title, t.author, b.title, b.author) }
                val doc: String
                if (existing == null) {
                    // Only what you've started, or have highlights in, comes in: not every past borrow.
                    if (pct <= 0.0 && t.highlights.isEmpty()) continue
                    // Removed from the library: stays removed unless you've read further since.
                    val remPct = removed[hDoc]
                    if (remPct != null) {
                        if (pct <= remPct + 0.001 && t.status != ReadStatus.FINISHED) continue
                        removed.remove(hDoc)
                    }
                    added++
                    doc = hDoc
                    books[hDoc] = Book(
                        document = hDoc, title = t.title, author = t.author, percentage = pct,
                        status = if (t.status == ReadStatus.TO_READ) ReadStatus.READING else t.status,
                        timestamp = sec, coverUrl = t.coverUrl, origin = "hoopla",
                        startedAt = t.borrowedAt,
                        finishedAt = if (t.status == ReadStatus.FINISHED) sec else null,
                    )
                    if (s.settings.autoEnableNewBooks) docsToQueue += hDoc
                    else for (tr in Trackers.all) {
                        val key = Link.key(tr.id, hDoc)
                        if (links[key] == null) links[key] = Link(tr.id, hDoc, null, source = LinkSource.NONE, note = "Not synced")
                    }
                } else {
                    doc = existing.document
                    val finished = existing.status == ReadStatus.FINISHED || t.status == ReadStatus.FINISHED
                    val ahead = pct > existing.percentage + 0.005
                    val becameFinished = t.status == ReadStatus.FINISHED && existing.status != ReadStatus.FINISHED
                    var b = existing
                    if (doc != hDoc && hDoc !in b.aliases) b = b.copy(aliases = b.aliases + hDoc)
                    if (ahead || becameFinished) {
                        moved++
                        val next = maxOf(existing.percentage, pct)
                        val pages = b.pageCount
                        b = b.copy(
                            percentage = next,
                            status = if (finished) ReadStatus.FINISHED else ReadStatus.READING,
                            timestamp = maxOf(sec, existing.timestamp + 1),
                            pagesRead = if (pages != null && pages > 0) Math.round(next * pages).toInt().coerceIn(0, pages) else b.pagesRead,
                            startedAt = b.startedAt ?: t.borrowedAt,
                            finishedAt = b.finishedAt ?: if (finished) sec else null,
                            coverUrl = b.coverUrl ?: t.coverUrl,
                        )
                        docsToQueue += doc
                    } else if (b.coverUrl == null && t.coverUrl != null) {
                        b = b.copy(coverUrl = t.coverUrl)
                    }
                    books[doc] = b
                }
                if (account.syncHighlights && t.highlights.isNotEmpty()) {
                    val mine = t.highlights.map { h ->
                        io.github.prithirajn.readync.source.Clipping(
                            id = "hoopla-${h.id}", document = doc, text = h.text, note = h.note,
                            chapter = null, createdAt = h.createdAt,
                        )
                    }
                    newHighlights += mine.count { it.id !in oldClipIds }
                    clips.removeAll { c -> c.id.startsWith("hoopla-") && (c.document == doc || mine.any { it.id == c.id }) }
                    clips.addAll(mine)
                }
            }
            s.copy(books = books, links = links, removedBooks = removed, hooplaClips = clips, hooplaOkAt = System.currentTimeMillis(), hooplaError = null)
        }
        if (docsToQueue.isNotEmpty()) {
            val snap = store.snapshot
            for (tr in Trackers.all) if (snap.service(tr.id).let { it.linked && it.enabled }) queue(store, tr.id, docsToQueue)
        }
        val parts = listOfNotNull(
            added.takeIf { it > 0 }?.let { "Brought in $it book${if (it == 1) "" else "s"}" },
            moved.takeIf { it > 0 }?.let { "$it book${if (it == 1) "" else "s"} moved ahead on hoopla" },
            newHighlights.takeIf { it > 0 }?.let { "$it new highlight${if (it == 1) "" else "s"}" },
        )
        if (parts.isNotEmpty()) store.log("hoopla", parts.joinToString(" \u00B7 "))
    } catch (e: AuthException) {
        store.update { it.copy(hooplaError = Health.describeHoopla(e)) }
        store.log("hoopla", "hoopla: sign in again", error = true)
    } catch (e: Exception) {
        store.update { it.copy(hooplaError = Health.describeHoopla(e)) }
        store.log("hoopla", "hoopla: ${e.message}", error = true)
    }
}

/**
 * Reads Libby loans, and the reading progress and highlights/notes Libby hands over, from
 * sentry.libbyapp.com; fills in page counts, ISBNs and covers it didn't give.
 */
internal fun SyncEngine.pullLibby() {
    val account = store.snapshot.libby ?: return
    if (!account.enabled) return
    val wasNeverChecked = store.snapshot.libbyOkAt == 0L || store.snapshot.libbyError != null
    val knownIds = store.snapshot.books.values.flatMap { b ->
        listOfNotNull(
            b.document.takeIf { it.startsWith("libby:") }?.removePrefix("libby:"),
        ) + b.aliases.filter { it.startsWith("libby:") }.map { it.removePrefix("libby:") }
    }.toSet()
    val client = LibbyClient(account)
    try {
        val res = client.fetchLibrary(knownIds)
        val items = res.books
        // Page counts, ISBNs and covers Libby didn't give: looked up for a few books per sync,
        // and a book none could be found for isn't looked up again.
        val enrichedPages = HashMap<String, Int>()
        val enrichedIsbns = HashMap<String, String>()
        val enrichedCovers = HashMap<String, String>()
        val noPages = HashSet<String>()
        var lookups = 0
        for (item in items) {
            if (item.titleId in store.snapshot.libbyNoPages) continue
            val existingBook = BookEditor.mergedInto(store.snapshot.books, "libby:${item.titleId}")
                ?: store.snapshot.books.values.firstOrNull { b ->
                    b.title != null && (
                        (item.isbn != null && b.isbn == item.isbn) ||
                            Matcher.sameBook(item.title, item.author, b.title, b.author)
                        )
                }
            val currentPages = existingBook?.pageCount ?: item.totalPages
            if (currentPages != null || lookups >= LIBBY_LOOKUPS_PER_RUN) continue
            lookups++
            val currentIsbn = existingBook?.isbn ?: item.isbn
            val d = runCatching {
                io.github.prithirajn.readync.source.BookInfo.lookup(
                    Book(
                        document = "libby:${item.titleId}",
                        title = item.title,
                        author = item.author,
                        percentage = item.percentage ?: 0.0,
                        status = item.status,
                        timestamp = System.currentTimeMillis() / 1000L,
                        isbn = currentIsbn,
                    ),
                    isbn = currentIsbn,
                )
            }.getOrNull()
            val pages = d?.pages?.takeIf { it > 0 }
            if (pages != null) enrichedPages[item.titleId] = pages else noPages += item.titleId
            (currentIsbn ?: d?.isbn13 ?: d?.isbn10)?.let { enrichedIsbns[item.titleId] = it }
            ((existingBook?.coverUrl ?: item.coverUrl) ?: d?.coverUrl)?.let { enrichedCovers[item.titleId] = it }
        }

        val now = System.currentTimeMillis()
        val sec = now / 1000
        var added = 0
        var moved = 0
        var newHighlights = 0
        val docsToQueue = ArrayList<String>()

        store.update { s ->
            val books = HashMap(s.books)
            val links = HashMap(s.links)
            val pending = HashMap(s.pending)
            var toCp = s.toCrossPoint
            var toKo = s.toKosync
            val allClips = ArrayList(s.libbyClips)
            val oldClipIds = s.libbyClips.map { it.id }.toSet()
            val removed = HashMap(s.removedBooks)

            for (item in items) {
                val libbyDoc = "libby:${item.titleId}"
                val oldLibby = books[libbyDoc]
                val cpBook = books.values.firstOrNull { b ->
                    b.origin == null && b.title != null && (
                        (item.isbn != null && b.isbn == item.isbn) ||
                            Matcher.sameBook(item.title, item.author, b.title, b.author)
                        )
                }
                val existing = cpBook
                    ?: oldLibby
                    // Merged into another book here: that book, however its title is written.
                    ?: BookEditor.mergedInto(books, libbyDoc)
                    ?: books.values.firstOrNull { b ->
                        b.title != null && (
                            (item.isbn != null && b.isbn == item.isbn) ||
                                Matcher.sameBook(item.title, item.author, b.title, b.author)
                            )
                    }
                val doc = existing?.document ?: libbyDoc

                val remPct = removed[doc] ?: removed[libbyDoc]
                val itemPct = item.percentage ?: 0.0
                if (existing == null && remPct != null) {
                    if (itemPct <= remPct + 0.001) {
                        continue
                    } else {
                        removed.remove(doc)
                        removed.remove(libbyDoc)
                    }
                }

                // If the user started on Libby and later opened the book on CrossPoint, unify into CrossPoint
                if (cpBook != null && oldLibby != null && cpBook.document != libbyDoc) {
                    val cpDoc = cpBook.document
                    books.remove(libbyDoc)
                    pending.keys.removeAll { it.endsWith("|$libbyDoc") }
                    for (l in links.values.filter { it.document == libbyDoc }) {
                        links.remove(l.key)
                        if (l.externalId != null && l.source != LinkSource.NONE) {
                            val targetKey = Link.key(l.service, cpDoc)
                            if (links[targetKey]?.externalId == null) {
                                links[targetKey] = l.copy(document = cpDoc)
                            }
                        }
                    }
                    for (i in allClips.indices) {
                        if (allClips[i].document == libbyDoc) {
                            allClips[i] = allClips[i].copy(document = cpDoc)
                        }
                    }
                }

                val bestPrevPct = maxOf(existing?.percentage ?: 0.0, oldLibby?.percentage ?: 0.0)
                val nextPct = maxOf(bestPrevPct, itemPct)
                val prevFinished = existing?.status == ReadStatus.FINISHED || oldLibby?.status == ReadStatus.FINISHED
                val nextStatus = if (prevFinished || nextPct >= 0.98) {
                    ReadStatus.FINISHED
                } else {
                    existing?.status ?: item.status
                }

                if (existing == null) {
                    added++
                    val autoEnable = s.settings.autoEnableNewBooks
                    if (!autoEnable) {
                        for (t in Trackers.all) {
                            val key = Link.key(t.id, doc)
                            if (links[key] == null) {
                                links[key] = Link(t.id, doc, null, source = LinkSource.NONE, note = "Not synced")
                            }
                        }
                    } else {
                        docsToQueue.add(doc)
                    }
                } else if (nextPct > existing.percentage + 0.0005 || nextStatus != existing.status) {
                    moved++
                    docsToQueue.add(doc)
                    if (existing.origin == null) {
                        toCp = toCp + doc
                        if (s.kosync != null) toKo = toKo + doc
                    }
                }

                val pageCount = existing?.pageCount ?: oldLibby?.pageCount ?: item.totalPages ?: enrichedPages[item.titleId]
                val pagesRead = if (pageCount != null && pageCount > 0 && nextPct > 0.0) {
                    Math.round(nextPct * pageCount).toInt().coerceIn(0, pageCount)
                } else {
                    existing?.pagesRead ?: oldLibby?.pagesRead
                }
                val isbn = existing?.isbn ?: oldLibby?.isbn ?: item.isbn ?: enrichedIsbns[item.titleId]
                val coverUrl = existing?.coverUrl ?: oldLibby?.coverUrl ?: item.coverUrl ?: enrichedCovers[item.titleId]
                val startedAt = listOfNotNull(existing?.startedAt, oldLibby?.startedAt, item.startedAt).minOrNull()
                val finishedAt = existing?.finishedAt ?: oldLibby?.finishedAt ?: item.finishedAt
                val stamp = if (existing == null || nextPct > existing.percentage + 0.0005) {
                    maxOf(sec, item.updatedAt ?: 0L, (existing?.timestamp ?: 0L) + 1)
                } else {
                    existing.timestamp
                }

                val b = (existing ?: Book(
                    document = doc,
                    title = item.title,
                    author = item.author,
                    percentage = nextPct,
                    status = nextStatus,
                    timestamp = stamp,
                    coverUrl = coverUrl,
                    origin = "libby",
                    pageCount = pageCount,
                    pagesRead = pagesRead,
                    startedAt = startedAt,
                    finishedAt = finishedAt,
                    isbn = isbn,
                )).copy(
                    percentage = nextPct,
                    status = nextStatus,
                    coverUrl = coverUrl,
                    pageCount = pageCount,
                    pagesRead = pagesRead,
                    rating = existing?.rating ?: oldLibby?.rating,
                    review = existing?.review ?: oldLibby?.review, oneLiner = existing?.oneLiner ?: oldLibby?.oneLiner,
                    startedAt = startedAt,
                    finishedAt = finishedAt,
                    isbn = isbn,
                    timestamp = stamp,
                    manualAt = if (existing != null && existing.origin == null && nextPct > existing.percentage + 0.005) stamp else existing?.manualAt,
                )
                books[doc] = b

                if (account.syncHighlights && item.highlights.isNotEmpty()) {
                    val mappedClips = item.highlights.map { it.copy(document = doc) }
                    newHighlights += mappedClips.count { it.id !in oldClipIds }
                    allClips.removeAll { it.document == doc }
                    allClips.addAll(mappedClips)
                }
            }

            s.copy(
                books = books,
                links = links,
                pending = pending,
                toCrossPoint = toCp,
                toKosync = toKo,
                libby = res.account.copy(
                    enabled = account.enabled,
                    syncHighlights = account.syncHighlights,
                    syncBorrowedTag = account.syncBorrowedTag,
                ),
                libbyClips = allClips,
                libbyNoPages = s.libbyNoPages + noPages,
                libbyOkAt = now,
                libbyError = null,
                removedBooks = removed,
            )
        }

        if (docsToQueue.isNotEmpty()) {
            val snap = store.snapshot
            for (t in Trackers.all) {
                if (snap.service(t.id).let { it.linked && it.enabled }) {
                    queue(store, t.id, docsToQueue)
                }
            }
        }

        val logParts = ArrayList<String>()
        if (added > 0) logParts.add("Brought in $added book${if (added == 1) "" else "s"} from Libby")
        if (moved > 0) logParts.add("$moved book${if (moved == 1) "" else "s"} moved ahead on Libby")
        if (newHighlights > 0) logParts.add("$newHighlights new highlight${if (newHighlights == 1) "" else "s"}")

        val label = res.account.name ?: "Libby"
        if (logParts.isNotEmpty()) {
            store.log("libby", logParts.joinToString(" · "))
        } else if (items.isEmpty()) {
            // Said once a day, not every sync (it filled the log).
            val day = java.time.LocalDate.now().toString()
            if (store.snapshot.extras["libby.noLoansSaid"] != day) {
                store.update { it.copy(extras = it.extras + ("libby.noLoansSaid" to day)) }
                store.log("libby", "Connected to $label (0 active loans found)")
            }
        } else if (wasNeverChecked) {
            store.log("libby", "Connected to $label: ${items.size} loan${if (items.size == 1) "" else "s"} checked")
        }
    } catch (e: AuthException) {
        store.update { it.copy(libbyError = Health.describeLibby(e)) }
        store.log("libby", "Libby: link your account again", error = true)
    } catch (e: Exception) {
        if (isOffline(e) && reallyOffline()) { offlineThisRun = true; return }
        val msg = if (isOffline(e)) "Libby: " + blockedHost(e, e.message ?: "couldn't reach Libby") else "Libby: ${e.message}"
        store.update { it.copy(libbyError = if (isOffline(e)) msg.removePrefix("Libby: ") else Health.describeLibby(e)) }
        store.log("libby", msg, error = true)
    }
}
