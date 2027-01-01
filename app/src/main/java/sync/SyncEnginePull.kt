package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.sync.SyncEngine.*
import io.github.prithirajn.readync.sync.SyncEngine.Companion.COVER_LOOKUPS_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.DAY
import io.github.prithirajn.readync.sync.SyncEngine.Companion.DEVICE_ID
import io.github.prithirajn.readync.sync.SyncEngine.Companion.IMPORTED_STATUSES
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KEY_LOOKUPS_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.PAST_BOOKS_BUDGET_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.PAST_BOOKS_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.POSITIONS_PER_SYNC
import io.github.prithirajn.readync.sync.SyncEngine.Companion.RECENT_DAYS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.SAME_BOOK
import io.github.prithirajn.readync.sync.SyncEngine.Companion.SENT_KEEP
import io.github.prithirajn.readync.sync.SyncEngine.Companion.WEB_SEARCHES_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.WEB_SEARCH_BUDGET_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.coverTried
import io.github.prithirajn.readync.sync.SyncEngine.Companion.grewLonger
import io.github.prithirajn.readync.sync.SyncEngine.Companion.importedDocument
import io.github.prithirajn.readync.sync.SyncEngine.Companion.loadDetails
import io.github.prithirajn.readync.sync.SyncEngine.Companion.loadFacts
import io.github.prithirajn.readync.sync.SyncEngine.Companion.needsDetails
import io.github.prithirajn.readync.sync.SyncEngine.Companion.needsFacts
import io.github.prithirajn.readync.sync.SyncEngine.Companion.reviewPrint
import io.github.prithirajn.readync.sync.SyncEngine.Companion.skipKey
import io.github.prithirajn.readync.sync.SyncEngine.Companion.summaryKey
import io.github.prithirajn.readync.sync.SyncEngine.Companion.webSearchComplete
import io.github.prithirajn.readync.sync.SyncEngine.Companion.webSearchDue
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

/** Reads the change feed and library; queues each changed book for each linked tracker. */
internal fun SyncEngine.pullChanges() {
    val account = store.snapshot.account ?: return
    val client = CrossPointClient(account)
    val startCursor = store.snapshot.cursor
    var cursor = startCursor
    val changed = LinkedHashMap<String, Change>()
    var pages = 0
    do {
        val page = client.changes(cursor, DEVICE_ID)
        for (c in page.changes) changed[c.document] = c
        // Books read in KOReader (its position came through this account): noted, to offer its highlights.
        page.changes.filter { KoreaderDevice.isKoreader(it.device, it.deviceId) }.map { it.document }
            .takeIf { it.isNotEmpty() }?.let { docs -> store.update { s -> KoreaderDevice.seen(s, docs) } }
        // Every reported position is kept for a while, to place highlights in the book.
        if (page.changes.isNotEmpty()) store.update { s -> HighlightPosition.record(s, page.changes) }
        // The reader's exact places, to send back with "Move it back" (Readync's own sends left out).
        runCatching {
            io.github.prithirajn.readync.source.CrossPointPlaces.remember(page.changes.filter { it.deviceId != DEVICE_ID }
                .mapNotNull { c -> c.progress?.let { Triple(c.document, it, c.percentage to c.timestamp) } })
        }
        cursor = page.cursor
        pages++
    } while (page.more && pages < 40)

    val needLibrary = changed.isNotEmpty() || store.snapshot.books.isEmpty()
    val library = if (needLibrary) client.library() else emptyList()
    library.filter { KoreaderDevice.isKoreader(it.device, it.deviceId) }.map { it.document }
        .takeIf { it.isNotEmpty() }?.let { docs -> store.update { s -> KoreaderDevice.seen(s, docs) } }
    val now = System.currentTimeMillis()
    val jumpNotes = ArrayList<Pair<String, String>>()
    // A big move forward (or one held as a jump): the reading your CrossPoint measured says whether
    // it was read. Asked only when there is one; without the session log, the jump rule as before.
    val readSecs: Map<String, Int> = run {
        val snap = store.snapshot
        val big = changed.values.filter { c ->
            val old = snap.books[c.document] ?: return@filter false
            snap.extras[Jumps.key(c.document)] != null || c.percentage - old.percentage >= Jumps.BIG
        }.map { Triple(it.document, setOf(it.document) + it.aliases, it.timestamp) }
        // Jumps held from earlier syncs, with no new place since: checked again too.
        val held = snap.extras.keys.filter { it.startsWith("jump.") }.map { it.removePrefix("jump.") }
            .filter { it !in changed && snap.books[it] != null }
            .map { d -> Triple(d, setOf(d) + snap.books[d]!!.aliases, now / 1000) }
        val ask = big + held
        if (ask.isEmpty()) return@run emptyMap()
        val tz = -java.util.TimeZone.getDefault().getOffset(now) / 60_000
        val sessions = runCatching { client.sessions(tz) }.getOrNull() ?: return@run emptyMap()
        ask.associate { (doc, docs, at) ->
            val window = Jumps.window(snap.books[doc], snap.extras[Jumps.key(doc)], at) ?: return@associate doc to 0
            doc to sessions.filter { it.document in docs && it.start + it.secs > window.first && it.start <= window.last + 60 }.sumOf { it.secs }
        }
    }

    store.update { s ->
        jumpNotes.clear()
        val books = HashMap(s.books)
        val removed = HashMap(s.removedBooks)
        // Books seen here for the first time (from the library list or the change feed).
        val newBooks = HashSet<String>()
        val coverNotes = HashMap<String, String>()
        for (item in library) {
            val old = books[item.document]
            if (old == null) {
                // Removed by you: stays out until you read further than where you left it.
                val remPct = removed[item.document]
                if (remPct != null) {
                    if (item.percentage <= remPct + 0.001) continue
                    removed.remove(item.document)
                }
                newBooks.add(item.document)
            }
            // A newer position from elsewhere (a KOSync server) isn't undone by an older one here.
            val keepOld = old != null && old.timestamp > item.timestamp
            // Progress you set by hand also keeps its status until you read further on CrossPoint.
            val manual = keepOld && old.manualAt != null && item.timestamp <= old.manualAt
            books[item.document] = Book(
                document = item.document,
                title = item.title,
                author = item.author,
                percentage = if (keepOld) old.percentage else item.percentage,
                status = if (manual) old.status else item.status,
                timestamp = if (keepOld) old.timestamp else item.timestamp,
                aliases = old?.aliases ?: emptyList(),
                coverUrl = Covers.reported(item.document, old?.coverUrl, item.coverUrl, s.extras, coverNotes),
                description = old?.description,
                descriptionSource = old?.descriptionSource,
                detailsFetched = old?.detailsFetched ?: false,
                // A book that got longer keeps the larger page count worked out for it.
                pageCount = if (item.document in s.grewAt && (old?.pageCount ?: 0) > (item.pageCount ?: 0)) old?.pageCount
                    // One you typed, or one Readync found for its print edition, isn't replaced by the server's.
                    else if (old?.pageCount != null && (s.extras[PrintPages.BY_HAND + item.document] != null || s.extras[PrintPages.KEPT + item.document] != null)) old.pageCount
                    else item.pageCount ?: old?.pageCount,
                pagesRead = old?.pagesRead,
                finishedAt = old?.finishedAt,
                startedAt = old?.startedAt,
                rating = old?.rating,
                review = old?.review, oneLiner = old?.oneLiner,
                reviewAsked = old?.reviewAsked ?: false,
                manualAt = old?.manualAt,
                currentPage = if (manual) old.currentPage else null,
            )
        }
        val grew = HashMap(s.grewAt)
        val extras = HashMap(s.extras).also { it.putAll(coverNotes) }
        for (c in changed.values) {
            val old = books[c.document]
            val remPct = removed[c.document]
            if (old == null && remPct != null) {
                if (c.percentage <= remPct + 0.001) {
                    // Stays removed! No new progress since user removed it.
                    continue
                } else {
                    // Additional progress made: re-add to library
                    removed.remove(c.document)
                }
            }
            if (old == null) newBooks.add(c.document)
            val base = old ?: Book(c.document, null, null, c.percentage, null, c.timestamp)
            books[c.document] = if (old != null && old.timestamp > c.timestamp) base.copy(aliases = c.aliases)
            else {
                // The book got longer (a web novel's new chapters): read on, yet a lower percentage.
                // Only a web novel grows; a finished book paged back in (to look at a highlight) stays finished.
                val longer = old != null && (s.webNovels.containsKey(c.document) || c.aliases.any { s.webNovels.containsKey(it) }) &&
                    grewLonger(s.positions[c.document] ?: emptyList(), old.percentage, c)
                if (longer) grew[c.document] = c.timestamp
                base.copy(
                    percentage = c.percentage, timestamp = c.timestamp, aliases = c.aliases, currentPage = null,
                    // Its page count, when crosspoint-sync still has the old one, grows to match: pages read never fall.
                    pageCount = if (longer && old.pageCount != null && base.pageCount == old.pageCount && c.percentage > 0.01)
                        Math.round(old.pageCount * old.percentage / c.percentage).toInt() else base.pageCount,
                    status = if (longer && base.status == ReadStatus.FINISHED) ReadStatus.READING else base.status,
                )
            }
            for (alias in c.aliases) books.remove(alias)
        }
        // Finished books an earlier version took for a web novel that grew (18 Dec: This Is How You Lose
        // the Time War went back to Reading after being opened again for its highlights): finished again.
        for ((doc, _) in HashMap(grew)) {
            if (s.webNovels.containsKey(doc)) continue
            val b = books[doc] ?: continue
            if (b.status == ReadStatus.READING && b.finishedAt != null && b.percentage >= 0.95 && b.manualAt == null) {
                books[doc] = b.copy(status = ReadStatus.FINISHED)
                grew.remove(doc)
            }
        }

        // On the very first pull, only recent books are queued, so a new install
        // doesn't rewrite years of reading history on every tracker.
        val firstPull = startCursor == 0L
        val pending = HashMap(s.pending)
        val links = HashMap(s.links)
        // "Auto-sync new books" off: every book seen for the first time starts paused on each
        // tracker (whether it came from the library list or the change feed), until you turn it on.
        if (!s.settings.autoEnableNewBooks) {
            for (doc in newBooks) {
                if (doc !in books) continue
                for (t in Trackers.all) {
                    val key = Link.key(t.id, doc)
                    if (links[key] == null) links[key] = Link(t.id, doc, null, source = LinkSource.NONE, note = "Not synced")
                }
            }
        }
        for (c in changed.values) {
            if (c.document in removed && c.document !in books) continue
            // Links made under a merged hash move to the canonical one.
            for (alias in c.aliases) {
                for (t in Trackers.all) {
                    links.remove(Link.key(t.id, alias))?.let { links[Link.key(t.id, c.document)] = it.copy(document = c.document) }
                    pending.remove(Link.key(t.id, alias))
                }
            }
            if (firstPull && now / 1000 - c.timestamp > RECENT_DAYS * DAY) continue
            // A jump (the contents, a link, the endnotes) isn't reading: a big move forward waits
            // until a later position near it says you're reading there (ShelfSync 1.8.4).
            when (val j = Jumps.decide(s.books[c.document], extras[Jumps.key(c.document)], c.percentage, c.timestamp, books[c.document]?.status, readSecs[c.document])) {
                is Jumps.Hold -> { extras[Jumps.key(c.document)] = j.saved; jumpNotes += c.document to j.note; continue }
                is Jumps.Release -> { extras.remove(Jumps.key(c.document)); j.note?.let { jumpNotes += c.document to it } }
                null -> Unit
            }
            for (t in Trackers.all) {
                val svc = s.service(t.id)
                if (!svc.linked || !svc.enabled) continue
                if (links[Link.key(t.id, c.document)]?.source == LinkSource.NONE) continue
                val key = Link.key(t.id, c.document)
                pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, c.document, now)
            }
        }
        // A jump held from before, now shown to be reading by the time measured on the reader: sent.
        for (doc in extras.keys.filter { it.startsWith("jump.") }.map { it.removePrefix("jump.") }) {
            if (doc in changed) continue
            val book = books[doc] ?: continue
            val saved = extras[Jumps.key(doc)]
            val j = Jumps.decide(s.books[doc], saved, book.percentage, saved?.split(';')?.getOrNull(1)?.toLongOrNull() ?: continue, book.status, readSecs[doc])
            if (j is Jumps.Release) {
                extras.remove(Jumps.key(doc))
                j.note?.let { jumpNotes += doc to it }
                for (t in Trackers.all) {
                    val svc = s.service(t.id)
                    if (!svc.linked || !svc.enabled) continue
                    if (links[Link.key(t.id, doc)]?.source == LinkSource.NONE) continue
                    val key = Link.key(t.id, doc)
                    pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, doc, now)
                }
            }
        }
        s.copy(books = books, pending = pending, links = links, cursor = cursor, grewAt = grew, removedBooks = removed, extras = extras)
    }
    for ((doc, note) in jumpNotes) store.log(null, "${title(doc)}: $note")
    for (c in changed.values) if (store.snapshot.grewAt[c.document] == c.timestamp) {
        store.log(null, "${title(c.document)} got longer (new chapters): now ${Math.round(c.percentage * 100)}% of the longer book")
    }
    if (changed.isNotEmpty()) store.log(null, "${changed.size} book${if (changed.size == 1) "" else "s"} changed on CrossPoint")
    // Pages read and finish dates for the Library's numbers: after reading, or once at first.
    if (needLibrary || store.snapshot.books.values.none { it.pagesRead != null }) fillActivity(client)
    fillCovers(client)
}

/**
 * Brings in books from trackers that can act as a source (Seekquel), when the user turned
 * that on: books marked Reading there, and later changes to ones already brought in.
 * Each tracker on its own: one failing doesn't stop CrossPoint's books from syncing.
 */
/** Adds to a book's history for one tracker (the last [SENT_KEEP] kept). */
internal fun SyncEngine.recordSent(service: String, document: String, ev: SendEvent) = store.update { s ->
    val key = Link.key(service, document)
    s.copy(sent = s.sent + (key to ((s.sent[key] ?: emptyList()) + ev).takeLast(SENT_KEEP)))
}

/**
 * Your Seekquel ratings, copied to the same books here so they go to your other trackers;
 * read even while Seekquel's sync is switched off. Seekquel has no review text to read.
 */
internal fun SyncEngine.pullRatings() {
    val t = SeekquelTracker
    val svc = store.snapshot.service(t.id)
    if (!svc.linked || svc.needsReauth) return
    runCatching { pullOneLiners() }.onFailure { store.log(t.id, "One-liners not read: ${it.message}") }
    val items = libraries[t.id] ?: try {
        val session = Session(svc.credential)
        t.library(session).also {
            if (session.changed) store.updateService(t.id) { s -> s.copy(credential = session.encode()) }
        }
    } catch (e: AuthException) {
        store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
        return
    }
    importRatings(t, items)
}

/** Extras: each book's one-liner as Seekquel last had it (document -> sentence). */
private const val SQ_LINES = "seekquel.oneLiners"

/**
 * Your one-sentence verdicts on Seekquel (30 Dec), onto the same books here, so they open your review on
 * the other trackers. Its Reading API doesn't have them; they're read with the Seekquel account signed in.
 */
internal fun SyncEngine.pullOneLiners() {
    val t = SeekquelTracker
    val svc = store.snapshot.service(t.id)
    if (t.accountEmail(svc.credential) == null) return
    val session = Session(svc.credential)
    // Everything the first time, then what changed lately.
    val items = try { t.oneLiners(session, all = store.snapshot.extras[SQ_LINES] == null) }
    finally { if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) } }
    val names = ArrayList<String>()
    store.update { s -> names.clear(); takeOneLiners(s, items.mapNotNull { i -> ratedDocument(s, t, i)?.let { d -> d to i.oneLiner } }, names) }
    if (names.isNotEmpty()) store.log(t.id, "One-liner from ${t.name}: " + names.take(3).joinToString(", ") + if (names.size > 3) " and ${names.size - 3} more" else "")
}

/**
 * [found] (document to sentence) put on the books of [s]. One you changed here stays. The first time, what
 * comes in counts as sent: years of old reviews aren't edited on every tracker at once.
 */
internal fun takeOneLiners(s: Snapshot, found: List<Pair<String, String?>>, names: MutableList<String> = ArrayList()): Snapshot {
    val first = s.extras[SQ_LINES] == null
    val had = s.extras[SQ_LINES]?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject()
    val books = HashMap(s.books); val links = HashMap(s.links)
    for ((doc, line) in found) {
        val b = books[doc] ?: continue
        val last = had.optString(doc).ifEmpty { null }
        if (line == null) had.remove(doc) else had.put(doc, line)
        if (b.oneLiner != null && b.oneLiner != last) continue
        // Until 5.30.2 history import put it on top of the review itself.
        val review = if (line != null && b.oneLiner == null && b.review != null && b.review.startsWith(line)) b.review.removePrefix(line).trim().ifEmpty { null } else b.review
        val nb = b.copy(oneLiner = line, review = review)
        if (nb == b) continue
        books[doc] = nb
        names += b.displayTitle
        val same = nb.reviewText == b.reviewText
        for ((k, l) in s.links) if (l.document == doc && (same || first)) {
            val wasIn = l.reviewSent == SyncEngine.reviewPrint(b)
            if (wasIn || first && b.rating == null && b.reviewText == null) links[k] = l.copy(reviewSent = SyncEngine.reviewPrint(nb))
        }
    }
    return s.copy(books = books, links = links, extras = s.extras + (SQ_LINES to had.toString()))
}

/**
 * Seekquel is the source of your ratings and reading dates. Its rating replaces the one here,
 * except one you just set here that's on its way to Seekquel (Seekquel's sync on and the
 * book matched there). Its start and finish days replace CrossPoint's, and go to the
 * trackers that take dates.
 */
internal fun SyncEngine.importRatings(source: Tracker, items: List<LibraryBook>) {
    val rated = ArrayList<String>()
    val dated = ArrayList<String>()
    var clearedRatings: List<String>? = null
    val now = System.currentTimeMillis()
    store.update { s ->
        val books = HashMap(s.books)
        val links = HashMap(s.links)
        val pending = HashMap(s.pending)
        val seen = HashMap(s.seekquelRatings)
        val seenDates = HashMap(s.seekquelDates)
        val asks = HashMap(s.progressAsks)
        val denied = HashMap(s.progressDenied)
        val matched = HashSet<String>()
        val svc = s.service(source.id)
        val sending = svc.linked && svc.enabled && !svc.needsReauth
        // Books Seekquel sent without their rating last time: cleared only when it happens twice running,
        // since one answer from Seekquel can come without ratings (the rating then vanished from the
        // book page while Seekquel still had it, and came back the sync after).
        val noRatingBefore = s.extras[SQ_NO_RATING].orEmpty().split('\n').filter { it.isNotBlank() }.toSet()
        val noRatingNow = HashSet<String>()
        val cleared = ArrayList<String>()
        for (item in items) {
            val doc = ratedDocument(s, source, item) ?: continue
            var b = books[doc] ?: continue
            // ---- rating ----
            val r = item.rating
            val last = seen[doc]
            val ownLink = links[Link.key(source.id, doc)]?.takeIf { it.externalId != null && it.source != LinkSource.NONE }
            // Changed here (Seekquel still has what it had) and about to be sent there: yours stays.
            val yoursOnItsWay = sending && ownLink != null && b.rating != null && b.rating != last && (r == last || r == null)
            // Taken off here: Seekquel's old one isn't brought back; a new one there is.
            val takenOff = b.rating == null && FinishFlow.tookAway(s.extras, doc, r)
            if (!yoursOnItsWay && !takenOff) {
                if (r != null) {
                    seen[doc] = r
                    if (b.rating != r) {
                        b = b.copy(rating = r, reviewAsked = true)
                        rated += b.displayTitle
                    }
                } else if (last != null) {
                    // Cleared on Seekquel: cleared here too, if you hadn't changed it here, once it's
                    // been missing two syncs running.
                    if (doc in noRatingBefore) {
                        seen.remove(doc)
                        if (b.rating == last) { b = b.copy(rating = null); cleared += b.displayTitle }
                    } else noRatingNow += doc
                }
                // Seekquel already has it: nothing to send back.
                if (ownLink != null && b.rating == r) links[ownLink.key] = ownLink.copy(reviewSent = reviewPrint(b))
            }
            // ---- start and finish days ----
            // Taken only when Seekquel's days changed since last time: otherwise another source that dates the
            // book differently (BookOrbit's "finished" day) and Seekquel set it back and forth every sync.
            val seekquelDays = "${item.startedAt ?: ""}|${item.finishedAt ?: ""}"
            // Also when the days here are only a mark (start and finish at the same moment) and Seekquel has a real, earlier start.
            val onlyMarked = b.startedAt != null && b.startedAt == b.finishedAt && item.startedAt != null && item.startedAt < b.startedAt!!
            if ((item.startedAt != null || item.finishedAt != null) && (seenDates[doc] != seekquelDays || onlyMarked)) {
                val started = item.startedAt ?: b.startedAt
                val finished = item.finishedAt ?: b.finishedAt
                seenDates[doc] = seekquelDays
                if (started != b.startedAt || finished != b.finishedAt) {
                    b = b.copy(startedAt = started, finishedAt = finished)
                    dated += b.displayTitle
                    if (!b.held) for (t in Trackers.all) {
                        if (!t.takesDates || t.id == source.id || t.id == b.origin) continue
                        val ts = s.service(t.id)
                        if (!ts.linked || !ts.enabled) continue
                        val key = Link.key(t.id, doc)
                        if (links[key]?.source == LinkSource.NONE) continue
                        pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, doc, now)
                    }
                }
            }
            // ---- position: Seekquel comes after your own entries, before CrossPoint and KOSync ----
            matched += doc
            val ask = progressAsk(b, item, links[Link.key(source.id, doc)], pending.containsKey(Link.key(source.id, doc)), denied[doc])
                // The book's main source reported this sync: Seekquel isn't looked at for it.
                ?.takeIf { doc !in Primary.fresh && Primary.of(s, doc) != source.id }
            val other = asks[doc]?.takeIf { it.source != source.id }
            // Another source's question stays unless Seekquel ranks above it for this book.
            if (ask != null && (other == null || Primary.rank(s, doc, source.id) < Primary.rank(s, doc, other.source))) asks[doc] = ask.copy(source = source.id)
            else if (ask == null && other == null) asks.remove(doc)
            // A denied position that Seekquel has since moved on from is forgotten.
            item.fraction?.let { f -> denied[doc]?.let { d -> if (d != Math.round(f * 100).toInt()) denied.remove(doc) } }
            books[doc] = b
        }
        // Books Seekquel no longer has: nothing to ask (questions from other sources stay).
        asks.entries.removeAll { (d, a) -> a.source == source.id && d !in matched }
        s.copy(
            books = books, links = links, pending = pending, seekquelRatings = seen, seekquelDates = seenDates,
            progressAsks = asks, progressDenied = denied,
            extras = s.extras + (SQ_NO_RATING to noRatingNow.joinToString("\n")),
        ).also { if (cleared.isNotEmpty()) clearedRatings = cleared }
    }
    fun names(l: List<String>) = l.take(3).joinToString(", ") + if (l.size > 3) " and ${l.size - 3} more" else ""
    if (rated.isNotEmpty()) store.log(source.id, "Rating from ${source.name}: ${names(rated)}")
    clearedRatings?.let { store.log(source.id, "Rating removed on ${source.name}, so removed here: ${names(it)}") }
    if (dated.isNotEmpty()) store.log(source.id, "Reading dates from ${source.name}: ${names(dated)}")
}

/**
 * Seekquel's position for [b], when it should be offered: it differs from the one here by a
 * point or more, wasn't put there by this app (what was last sent to Seekquel, or is about
 * to be), isn't one you turned down, and isn't older than progress you set yourself.
 */
internal fun SyncEngine.progressAsk(b: Book, item: LibraryBook, link: Link?, sendingThere: Boolean, denied: Int?): ProgressAsk? {
    val f = item.fraction ?: return null
    val theirs = Math.round(f * 100).toInt()
    if (kotlin.math.abs(theirs - b.percent) < 1) return null
    if (b.status == ReadStatus.FINISHED && theirs >= 98) return null
    // Behind where the book is here (24 Dec: CrossPoint, the main source, had A Psalm for the
    // Wild-Built at 99% then finished; Seekquel still said 26% and was offered as "went back"):
    // another source lagging isn't a question, as with every other source (Primary.gate). Seekquel
    // as the main source is asked through Primary instead.
    if (f < b.percentage - 0.0005 && item.status != ReadStatus.FINISHED) return null
    if (denied == theirs) return null
    if (sendingThere || link?.lastPercent == theirs) return null
    // Libby books carry Libby's own position: no tracker's position is offered over it.
    if (b.origin == "libby" || b.document.startsWith("libby:") || b.origin == "audible" || b.document.startsWith("audible:") || b.origin == "hoopla" || b.document.startsWith("hoopla:") || b.origin == "everand" || b.document.startsWith("everand:") || b.origin == "mihon" || b.origin == "anilist" || b.origin == "myanimelist" || b.origin == "logged") return null
    val isKindle = b.origin == "kindle" || b.document.startsWith("kindle:") ||
        (store.snapshot.kindle != null && b.aliases.any { it.startsWith("kindle:") })
    if (isKindle) return null
    // Your own entries come first: a physical book's, or progress set by hand.
    val yours = if (ManualBooks.isManual(b)) b.timestamp else b.manualAt?.takeIf { it == b.timestamp }
    if (yours != null && item.updatedAt <= yours) return null
    return ProgressAsk(f, item.status, item.updatedAt)
}

internal fun SyncEngine.titleWords(t: String): Set<String> =
    Matcher.normalizeText(t).split(' ').filter { it.length >= 3 && it !in weakWords }.toSet()

/** Books by the words of their titles, made once for a set of books. */
@Volatile private var titleIndex: Pair<Map<String, Book>, Map<String, List<Book>>>? = null

/** The books that could be [title]: ones sharing a telling word with it (all of them, for a title with none). */
internal fun SyncEngine.titleCandidates(s: Snapshot, title: String): Collection<Book> {
    val idx = titleIndex?.takeIf { it.first === s.books }?.second ?: run {
        val m = HashMap<String, MutableList<Book>>()
        for (b in s.books.values) {
            val t = b.title ?: continue
            for (w in titleWords(t)) m.getOrPut(w) { ArrayList() }.add(b)
        }
        titleIndex = s.books to m
        m
    }
    val words = titleWords(title)
    if (words.isEmpty()) return s.books.values
    val out = LinkedHashMap<String, Book>()
    for (w in words) idx[w]?.forEach { out[it.document] = it }
    return out.values
}

internal fun SyncEngine.ratedDocument(s: Snapshot, source: Tracker, item: LibraryBook): String? {
    importedDocument(source.id, item.id).takeIf { it in s.books }?.let { return it }
    s.links.values.firstOrNull { it.service == source.id && it.libraryKeys.any { k -> k in item.keys } && it.document in s.books }
        ?.let { return it.document }
    // Only books sharing a word of the title are scored (a match needs most of the title the
    // same): scoring every book for every Seekquel book took minutes of CPU (Ratings 177 s, 28 Nov).
    val pool = titleCandidates(s, item.title)
    val same = pool.filter { b ->
        b.title != null && b.origin != source.id &&
            (Matcher.sameBook(item.title, item.author, b.title, b.author) ||
                Matcher.score(item.title, item.author, RemoteBook(b.document, b.title, b.author)) >= SAME_BOOK)
    }
    return same.singleOrNull()?.document
}

/**
 * Highlights you made in [t] (Readest) for these books, kept here as your own (with the history
 * imports), so they show and go to your trackers like any other. Ones Readync itself put there,
 * and passages already here from another reader, are left out.
 */
/** Highlights made in a service that keeps no place: the books you've read lately that are matched there. */
internal fun SyncEngine.pullHighlightsOnly(t: Tracker) {
    val svc = store.snapshot.service(t.id)
    if (!svc.linked || !svc.enabled || svc.needsReauth || resting(t.id)) return
    if (timeUp()) return
    val s0 = store.snapshot
    val links = s0.links.values
        .filter { it.service == t.id && it.externalId != null && it.confirmed && it.source != LinkSource.NONE }
        .filter { l -> s0.books[l.document]?.let { !it.held && it.origin != t.id } == true }
        .sortedByDescending { s0.books[it.document]?.timestamp ?: 0L }
        .take(POSITIONS_PER_SYNC)
    if (links.isEmpty()) return
    val session = Session(svc.credential)
    try {
        pullHighlights(t, session, links)
    } catch (e: AuthException) {
        store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
        store.log(t.id, e.message ?: "Sign in again", error = true)
    } catch (e: Exception) {
        if (e is NetworkException) return
    }
    if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
}

internal fun SyncEngine.pullHighlights(t: Tracker, session: Session, links: List<Link>): Int {
    var added = 0
    for (link in links) {
        // KOnnotation's sticker mark in a note (synced through BookOrbit and the like): kept as the sticker, out of the note.
        val got = t.highlights(session, link).map { c ->
            val ref = io.github.prithirajn.readync.source.KoStickers.refOf(c.note) ?: return@map c
            c.copy(note = io.github.prithirajn.readync.source.KoLabels.withoutSticker(c.note), sticker = ref)
        }
        if (got.isEmpty()) continue
        store.update { s ->
            val ours = s.clipRemote.filterKeys { it.startsWith("${t.id}|") }.values.toSet()
            val have = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips)
                .filter { it.document == link.document }
            val ids = have.map { it.id }.toSet()
            val texts = have.joinToString("\n") { it.text }
            val fresh = got.filter { c ->
                c.id !in ids && c.id.removePrefix("${t.id}:") !in ours && !Highlights.foundIn(texts, c.text)
            }
            added += fresh.size
            // Already in that app, being from there: never sent back to it.
            val back = fresh.map { "${t.id}|${it.id}" }
            if (fresh.isEmpty()) s else s.copy(
                historyClips = s.historyClips + fresh,
                sentClippings = s.sentClippings + back,
                clipRemote = s.clipRemote + fresh.associate { "${t.id}|${it.id}" to it.id.removePrefix("${t.id}:") },
            )
        }
    }
    if (added > 0) store.log(t.id, "$added highlight${if (added == 1) "" else "s"} from ${t.name}")
    return added
}

/**
 * Highlights and notes on books brought in from a reading app's own library (Readest, Google Books): the
 * app is their source, so they come in like the app's other highlights and go on to your
 * trackers. The most recently read first, a few per sync.
 */
internal fun SyncEngine.pullOwnHighlights() {
    for (t in Trackers.all) {
        if (!t.readsLibrary || !t.bringsHighlights || !t.highlightsForOwnBooks) continue
        val svc = store.snapshot.service(t.id)
        if (!svc.linked || !svc.enabled || svc.needsReauth || !svc.importReading || resting(t.id)) continue
        if (timeUp()) return
        val s0 = store.snapshot
        val links = s0.books.values.filter { it.origin == t.id && it.document.startsWith("${t.id}:") }
            .sortedByDescending { it.timestamp }.take(POSITIONS_PER_SYNC)
            .map { b -> Link(t.id, b.document, b.document.removePrefix("${t.id}:"), title = b.title, author = b.author) }
        if (links.isEmpty()) continue
        val session = Session(svc.credential)
        try {
            val n = pullHighlights(t, session, links)
            // Added to the source's "what came in" line.
            store.update { st ->
                val o = st.extras[summaryKey(t.id)]?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject()
                st.copy(extras = st.extras + (summaryKey(t.id) to o.put("hl", o.optInt("hl") + n).put("hlAt", System.currentTimeMillis()).toString()))
            }
        } catch (e: AuthException) {
            store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
            store.log(t.id, e.message ?: "Sign in again", error = true)
        } catch (e: Exception) {
            if (e !is NetworkException) store.log(t.id, "Couldn't read your ${t.name} highlights (${e.message})", error = true)
        }
        if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
    }
}

/**
 * Linked books' positions from the services that can say where you are (Audiobookshelf,
 * Jellyfin, BookFusion, BookOrbit, Readest, Readwise Reader, Spotify): one further along, and
 * newer than the book's own, moves it, as that service. Each service's moves pass the book's
 * main-source check, so they're asked about unless you said to always use that service.
 */
internal fun SyncEngine.pullPositions() {
    for (t in Trackers.all) {
        if (!t.bringsPositions) {
            // Highlights come back from these too, though they don't say where you are (Literal,
            // BookWyrm, Google Books): was only done alongside places, so theirs never came.
            if (t.bringsHighlights) pullHighlightsOnly(t)
            continue
        }
        val svc = store.snapshot.service(t.id)
        if (!svc.linked || !svc.enabled || svc.needsReauth) continue
        if (resting(t.id)) continue
        val session = Session(svc.credential)
        val s0 = store.snapshot
        // Books being read, newest first: listening ahead happens in the one you're on.
        val todo = s0.links.values
            .filter { it.service == t.id && it.externalId != null && it.confirmed && it.source != LinkSource.NONE }
            .mapNotNull { l -> s0.books[l.document]?.takeIf { b -> !b.held && b.origin != t.id && b.status != ReadStatus.FINISHED && b.status != ReadStatus.DNF && !serverSends(t.id, b) }?.let { l to it } }
            .sortedByDescending { it.second.timestamp }
            .take(POSITIONS_PER_SYNC)
        if (todo.isEmpty()) continue
        // Highlights made in that app come back here too (Readest), once each.
        if (t.bringsHighlights) runCatching { pullHighlights(t, session, todo.map { it.first }) }
            .onFailure { e -> if (e is AuthException) throw e }
        var moved = 0
        try {
            Primary.within(t.id) {
                for ((link, book) in todo) {
                    // Its main source already reported a new position this sync: not asked here.
                    if (book.document in Primary.fresh && Primary.of(store.snapshot, book.document) != t.id) continue
                    val p = t.position(session, link) ?: continue
                    val now = store.snapshot.books[book.document] ?: continue
                    val done = p.finished || p.fraction >= 0.98
                    // Where it was when last looked at: an older place counts once, not again after you move back here.
                    var older = false
                    if (t.furthestWins) {
                        val key = "place:${t.id}:${book.document}"
                        val seen = store.snapshot.extras[key]?.toDoubleOrNull()
                        older = p.updatedAt <= now.timestamp && FurtherPlace.counts(p, now, link, seen, store.snapshot.backAt[book.document], store.snapshot.rereads[book.document])
                        if (seen == null || kotlin.math.abs(seen - p.fraction) >= 0.0005) store.update { s -> s.copy(extras = s.extras + (key to p.fraction.toString())) }
                    }
                    if (p.updatedAt <= now.timestamp && !older) continue
                    // Opened there while it was only Want to read here: it's being read now, even at 0%.
                    if (p.fraction <= now.percentage + 0.005 && !(done && now.status != ReadStatus.FINISHED) && now.status != ReadStatus.TO_READ) continue
                    val at = System.currentTimeMillis()
                    store.update { s ->
                        val b = s.books[book.document] ?: return@update s
                        val pending = HashMap(s.pending)
                        for (other in Trackers.all) {
                            if (other.id == t.id) continue
                            val o = s.service(other.id)
                            if (!o.linked || !o.enabled) continue
                            val key = Link.key(other.id, book.document)
                            if (s.links[key]?.source == LinkSource.NONE) continue
                            pending[key] = pending[key]?.copy(tries = 0) ?: Pending(other.id, book.document, at)
                        }
                        s.copy(
                            books = s.books + (book.document to b.copy(
                                percentage = if (done) 1.0 else p.fraction.coerceIn(0.0, 1.0),
                                status = if (done) ReadStatus.FINISHED else begun(b, p.updatedAt).status ?: ReadStatus.READING,
                                startedAt = begun(b, p.updatedAt).startedAt,
                                // An older place that counts is stamped just after the book's own, so that one doesn't undo it.
                                timestamp = if (older) b.timestamp + 1 else p.updatedAt,
                                currentPage = null,
                                finishedAt = if (done) b.finishedAt ?: p.updatedAt else b.finishedAt,
                            )),
                            pending = pending,
                        )
                    }
                    moved++
                }
            }
            if (moved > 0) store.log(t.id, "$moved book${if (moved == 1) "" else "s"} further along in ${t.name}")
        } catch (e: AuthException) {
            store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
            store.log(t.id, e.message ?: "Sign in again", error = true)
        } catch (e: NetworkException) {
            netFail(t.id, "Couldn't reach ${t.name} for your positions; will retry", e)
        } catch (e: Exception) {
            if (BusyException.looksBusy(e)) {
                rest(t.id, (e as? BusyException)?.retryAfterSec)
                store.log(t.id, "${t.name} is busy; your places there are read again later (${e.message})", error = true)
            } else store.log(t.id, "Couldn't read your places in ${t.name} (${e.message})", error = true)
        } finally {
            // A renewed sign-in is kept whatever happened (it used to be lost after a sign-in or network error).
            SyncEngine.keepSession(store, t.id, session)
        }
    }
}

internal fun SyncEngine.pullSources() {
    for (t in Trackers.all) {
        if (!t.readsLibrary) continue
        val svc = store.snapshot.service(t.id)
        val bridgeForKindle = t.id == "goodreads" && store.snapshot.kindle != null
        if (!svc.linked || !svc.enabled || svc.needsReauth || (!svc.importReading && !bridgeForKindle)) continue
        // Resting after being busy (see rest): its library is read again once that's over. The
        // library read has its own rest: Goodreads' bot check on its shelf pages kept every update
        // from being sent for two days, as the sends waited on the same rest (18 Dec).
        if (resting(t.id) || resting("${t.id}:library")) continue
        val session = Session(svc.credential)
        try {
            learnLibraryKeys(t, session)
            // Read only to carry Kindle progress over (bringing in its books is off): nothing else is imported.
            importLibrary(t, t.library(session).also { libraries[t.id] = it }, bridgeOnly = !svc.importReading)
        } catch (e: AuthException) {
            store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
            store.log(t.id, e.message ?: "Sign in again", error = true)
        } catch (e: NetworkException) {
            netFail(t.id, "Couldn't reach ${t.name} for your reading; will retry", e)
        } catch (e: Exception) {
            if (BusyException.looksBusy(e)) {
                rest("${t.id}:library", (e as? BusyException)?.retryAfterSec)
                store.log(t.id, "${t.name} is busy; your library there is read again later, updates still go (${e.message})", error = true)
            } else store.log(t.id, "Couldn't read your ${t.name} library (${e.message})", error = true)
        } finally {
            // Cookies it renewed while being read (a session cookie, a bot check cleared) are kept.
            if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
        }
    }
}

/**
 * Asks [source] which of its books each CrossPoint book became, a few per pass and once
 * each, so those books aren't brought back in as copies.
 */
internal fun SyncEngine.learnLibraryKeys(source: Tracker, session: Session) {
    val todo = store.snapshot.links.values
        .filter { it.service == source.id && it.source != LinkSource.NONE && it.libraryKeys.isEmpty() }
        .filter { store.snapshot.books[it.document]?.origin.let { o -> o == null || o == ManualBooks.ORIGIN } }
        .take(KEY_LOOKUPS_PER_RUN)
    for (link in todo) {
        val keys = runCatching { source.libraryKeys(session, link) }.getOrDefault(emptySet())
        if (keys.isNotEmpty()) store.putLink(link.copy(libraryKeys = keys.sorted()))
    }
}

/** Whether [b] came in from a reading app's own files, rather than from a tracker's library or its history. */
private fun fromReadingApp(b: Book): Boolean =
    b.origin == MoonSync.ORIGIN || b.origin == KoHighlightSync.ORIGIN || b.origin == "librera" || b.origin == "kobofile"

/** Merges [items] from [source] into the book list and queues what changed for the other trackers. */
internal fun SyncEngine.importLibrary(source: Tracker, items: List<LibraryBook>, bridgeOnly: Boolean = false) {
    val now = System.currentTimeMillis()
    var handed = 0
    var added = 0
    var changedCount = 0
    var history = 0
    store.update { s ->
        val moves = ArrayList<io.github.prithirajn.readync.source.Change>()
        val books = HashMap(s.books)
        val pending = HashMap(s.pending)
        val links = HashMap(s.links)
        val newExtras = HashMap(s.extras)
        // Books also read on CrossPoint come from there, with their exact progress: known by
        // the ids the source gave the copies this app sent, else by title and author.
        val onCrossPoint = s.books.values.filter { (it.origin == null || it.origin == ManualBooks.ORIGIN) && it.title != null }
            .map { RemoteBook(it.document, it.title!!, it.author) }
        val sentKeys = s.links.values.filter { it.service == source.id }.flatMap { it.libraryKeys }.toSet()
        val linkedHere = s.links.values.filter { l ->
            l.service == source.id && l.externalId != null && l.source != LinkSource.NONE &&
                s.books[l.document]?.let { it.origin == null || it.origin == ManualBooks.ORIGIN } == true
        }.associate { it.externalId!! to it.document }
        // The ids this source gave the copies sent there, each to its book.
        val sentKeysTo = HashMap<String, String>()
        for (l in s.links.values) if (l.service == source.id) for (k in l.libraryKeys) sentKeysTo[k] = l.document
        // App copies handed over to the CrossPoint book they turned out to be: old document -> new.
        val handedOver = HashMap<String, String>()
        val removed = HashMap(s.removedBooks)
        // This source's own books by title, to catch it listing one book twice ("Volume 1" and "Vol. 1").
        val ownByKey = HashMap<String, MutableList<String>>()
        for (b in s.books.values) if (b.origin == source.id && b.title != null) ownByKey.getOrPut(Matcher.bookKey(b.title)) { ArrayList() } += b.document
        fun sentElsewhere(d: String) = links.values.any { it.document == d && it.service != source.id && it.externalId != null }
        // Books you left out when it was first brought in (the preview): not brought in.
        val leftOut = s.extras[skipKey(source.id)]?.split('\n')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        for (item in items) {
            if (item.id in leftOut) continue
            val doc = importedDocument(source.id, item.id)
            val old = books[doc]
            val remPct = removed[doc]
            val itemPct = item.fraction ?: 0.0
            if (old == null && remPct != null) {
                if (itemPct <= remPct + 0.001) {
                    // Stays removed! No new progress since user removed it.
                    continue
                } else {
                    // Additional progress made: re-add to library
                    removed.remove(doc)
                }
            }
            val kindleMatch = books.values.firstOrNull { b ->
                (b.origin == "kindle" || b.origin == "libby" || b.origin == "audible" || b.origin == "hoopla" || b.origin == "everand") && b.title != null && (
                    item.keys.contains("asin:${b.document.removePrefix("kindle:")}") ||
                        Matcher.sameBook(item.title, item.author, b.title, b.author)
                    )
            }
            if (kindleMatch != null) {
                val kDoc = kindleMatch.document
                val kPct = item.fraction
                if (kPct != null && kPct > kindleMatch.percentage + 0.005) {
                    books[kDoc] = kindleMatch.copy(
                        percentage = kPct,
                        timestamp = now / 1000,
                    )
                    changedCount++
                    for (t in Trackers.all) {
                        if (t.id != source.id && s.service(t.id).let { it.linked && it.enabled }) {
                            val key = Link.key(t.id, kDoc)
                            pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, kDoc, now)
                        }
                    }
                }
                val linkKey = Link.key(source.id, kDoc)
                if (links[linkKey]?.externalId == null) {
                    links[linkKey] = Link(
                        service = source.id,
                        document = kDoc,
                        externalId = item.id,
                        title = item.title,
                        author = item.author,
                        source = LinkSource.AUTO,
                        lastPercent = kPct?.let { Math.round(it * 100).toInt() } ?: kindleMatch.percent,
                        lastStatus = kindleMatch.status ?: ReadStatus.READING,
                        libraryKeys = item.keys.sorted(),
                        updatedAt = now,
                    )
                }
                continue
            }
            if (bridgeOnly) continue
            // A copy you merged into another book, or the same title and author already here from a reading
            // app (Moon+ Reader, Librera, KOReader, a Kobo's file): that book, with this source's place and
            // a link to it. Only CrossPoint's and hand-added books were looked at before, so someone without
            // CrossPoint got a second copy, and got it back after every merge (pull request #2, and 1 Jan).
            val joined = BookEditor.mergedInto(books, doc)?.takeIf { it.document != doc && it.origin != source.id }
                ?: if (old != null) null else books.values.firstOrNull { b -> fromReadingApp(b) && !b.isMangaOrComic && b.title != null &&
                    Matcher.sameBook(item.title, item.author, b.title, b.author) && !Matcher.differentVolumes(item.title, b.title) &&
                    SameBook.keyOf(b.document, doc) !in s.keptApart }
            if (joined != null) {
                val jDoc = joined.document
                val jKey = Link.key(source.id, jDoc)
                val there = if (item.status == ReadStatus.FINISHED && (item.fraction ?: 0.0) < 0.01) 1.0 else item.fraction
                // CrossPoint's own books get their place through the link, as before.
                if (joined.origin != null && joined.origin != ManualBooks.ORIGIN && there != null && there > joined.percentage + 0.005 && item.updatedAt > joined.timestamp &&
                    item.status in IMPORTED_STATUSES) {
                    val done = item.status == ReadStatus.FINISHED
                    if (joined.timestamp > 0) moves += io.github.prithirajn.readync.source.Change(document = jDoc, aliases = emptyList(), percentage = joined.percentage, timestamp = joined.timestamp, device = null, spine = null)
                    moves += io.github.prithirajn.readync.source.Change(document = jDoc, aliases = emptyList(), percentage = there, timestamp = item.updatedAt, device = null, spine = null)
                    books[jDoc] = joined.copy(
                        percentage = there, timestamp = item.updatedAt, currentPage = null,
                        status = if (done) ReadStatus.FINISHED else if (joined.status == null || joined.status == ReadStatus.TO_READ || joined.status == ReadStatus.PAUSED) ReadStatus.READING else joined.status,
                        startedAt = joined.startedAt ?: item.startedAt,
                        finishedAt = if (done) joined.finishedAt ?: item.finishedAt ?: item.updatedAt else joined.finishedAt,
                    )
                    changedCount++
                    if (!joined.held) for (t in Trackers.all) {
                        if (t.id == source.id || s.service(t.id).let { !it.linked || !it.enabled }) continue
                        val key = Link.key(t.id, jDoc)
                        if (links[key]?.source == LinkSource.NONE) continue
                        pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, jDoc, now)
                    }
                }
                if (links[jKey] == null) links[jKey] = Link(
                    service = source.id, document = jDoc, externalId = item.id, title = item.title, author = item.author, source = LinkSource.AUTO,
                    lastPercent = there?.let { Math.round(it * 100).toInt() } ?: joined.percent, lastStatus = item.status ?: joined.status ?: ReadStatus.READING,
                    libraryKeys = item.keys.sorted(), updatedAt = now,
                )
                continue
            }
            // Readest knows a file by the same hash CrossPoint does: that book is already here.
            // And a CrossPoint book already linked to this very item there (by you or by a match),
            // however differently the app spells its title.
            // The CrossPoint book this item already is, if any: linked to it, the same file (Readest
            // knows a file by the same hash CrossPoint does), an id it gave a copy sent there, or the
            // same title and author.
            val hereAs: String? = linkedHere[item.id]
                ?: item.keys.firstNotNullOfOrNull { k -> k.removePrefix("hash:").takeIf { k.startsWith("hash:") && s.books[it]?.let { b -> b.origin == null || b.origin == ManualBooks.ORIGIN } == true } }
                ?: item.keys.firstNotNullOfOrNull { sentKeysTo[it] }
                ?: onCrossPoint.firstOrNull { Matcher.score(item.title, item.author, it) >= SAME_BOOK || Matcher.sameBook(item.title, item.author, it.title, it.author) }?.id
            if (hereAs != null) {
                if (old != null) {
                    // Read in the app first, now on CrossPoint too: the CrossPoint book takes over, keeping
                    // what the app's copy had gathered — its confirmed matches on other trackers, its
                    // highlights (moved below) and any dates or rating the CrossPoint book lacks.
                    books.remove(doc)
                    pending.keys.removeAll { it.endsWith("|$doc") }
                    val mine = links.values.filter { it.document == doc }
                    links.keys.removeAll { it.endsWith("|$doc") }
                    for (l in mine) {
                        if (l.service == source.id || l.externalId == null || l.source == LinkSource.NONE) continue
                        val k = Link.key(l.service, hereAs)
                        val have = links[k]
                        if (have == null || (have.externalId == null && have.source != LinkSource.NONE)) links[k] = l.copy(document = hereAs)
                    }
                    books[hereAs]?.let { t ->
                        books[hereAs] = t.copy(
                            startedAt = t.startedAt ?: old.startedAt,
                            finishedAt = t.finishedAt ?: old.finishedAt,
                            rating = t.rating ?: old.rating,
                            review = t.review ?: old.review,
                        )
                    }
                    handedOver[doc] = hereAs
                }
                continue
            }
            // The same book listed twice by this source: one copy here. A new twin isn't added; of two
            // already here, the one not yet sent anywhere goes (one that has been sent stays).
            val key = Matcher.bookKey(item.title)
            val twin = ownByKey[key].orEmpty().firstOrNull { d ->
                d != doc && books[d]?.let { b -> b.title != null && Matcher.sameBook(item.title, item.author, b.title, b.author) && !Matcher.differentVolumes(item.title, b.title) } == true
            }
            if (twin != null) {
                if (old == null) continue
                if (!sentElsewhere(doc)) {
                    books.remove(doc)
                    pending.keys.removeAll { it.endsWith("|$doc") }
                    links.keys.removeAll { it.endsWith("|$doc") }
                    ownByKey[key]?.remove(doc)
                    continue
                }
            }
            if (old == null) ownByKey.getOrPut(key) { ArrayList() } += doc
            // New books: ones being read, and past reading (paused, finished, abandoned).
            // Want to Read stays out. Ones already here follow every change.
            if (old == null && item.status !in IMPORTED_STATUSES) continue
            // Past reading is held: shown here, sent nowhere until the user picks the book.
            val held = old?.held ?: (item.status != ReadStatus.READING)
            // Progress you set by hand stays until Seekquel reports reading after it.
            val manual = old?.manualAt != null && item.updatedAt <= old.manualAt
            // The source's days are taken when they're new or changed since it last sent them, so days another
            // source set since (Seekquel's real start and finish) aren't put back every sync. A start at the very
            // moment of the finish (BookOrbit marks both when only "finished" was set) doesn't replace an earlier start.
            val daysKey = "libDays.${source.id}.$doc"
            val itemDays = "${item.startedAt ?: ""}|${item.finishedAt ?: ""}"
            val daysNew = old == null || newExtras[daysKey] != itemDays
            if (item.startedAt != null || item.finishedAt != null) newExtras[daysKey] = itemDays
            val markedOnly = item.startedAt != null && item.startedAt == item.finishedAt
            val startedDay = if (!daysNew) old?.startedAt
                else if (markedOnly && old?.startedAt != null && old.startedAt < item.startedAt!!) old.startedAt
                else item.startedAt ?: old?.startedAt
            val finishedDay = if (!daysNew) old?.finishedAt else item.finishedAt ?: old?.finishedAt
            val book = Book(
                document = doc,
                title = item.title,
                author = item.author,
                // Finished there with no position sent (comics, logged books): read to the end.
                percentage = if (manual) old.percentage
                    else if (item.status == ReadStatus.FINISHED && (item.fraction ?: 0.0) < 0.01) 1.0
                    else item.fraction ?: old?.percentage ?: 0.0,
                status = if (manual) old.status else item.status,
                timestamp = if (manual) old.timestamp else if (item.updatedAt > 0) item.updatedAt else old?.timestamp ?: now / 1000,
                coverUrl = Covers.reported(doc, old?.coverUrl, item.coverUrl, s.extras, newExtras),
                // The tracker's own description, when it sends one (Seekquel).
                description = old?.description ?: item.description?.takeIf { it.isNotBlank() },
                descriptionSource = old?.descriptionSource ?: item.description?.takeIf { it.isNotBlank() }?.let { source.name },
                detailsFetched = old?.detailsFetched ?: false,
                origin = source.id,
                finishedAt = finishedDay,
                startedAt = startedDay,
                held = held,
                rating = old?.rating,
                review = old?.review, oneLiner = old?.oneLiner,
                reviewAsked = old?.reviewAsked ?: (item.status != ReadStatus.READING),
                manualAt = old?.manualAt,
                currentPage = if (manual) old.currentPage else null,
                pageCount = item.pageCount ?: old?.pageCount,
            )
            books[doc] = book
            // The book's moves there, so Stats count the days read in that app (pages, streak, this
            // month): a book first seen is only a starting point; one that moved on adds where it was and
            // where it is now. Worked out into reading days the way CrossPoint's and KOReader's are.
            if (!held && (book.status == ReadStatus.READING || book.status == ReadStatus.FINISHED) && book.timestamp > 0) {
                fun point(pct: Double, at: Long) = io.github.prithirajn.readync.source.Change(document = doc, aliases = emptyList(), percentage = pct, timestamp = at, device = null, spine = null)
                if (old == null) moves += point(book.percentage, book.timestamp)
                else if (book.percentage > old.percentage + 0.0005 && book.timestamp > old.timestamp) {
                    if (old.timestamp > 0) moves += point(old.percentage, old.timestamp)
                    moves += point(book.percentage, book.timestamp)
                }
            }
            val changed = old == null || old.percent != book.percent || old.status != book.status
            if (old == null && held) history++
            // Moved back to Want to Read: nothing to tell the others.
            if (!changed || book.status == ReadStatus.TO_READ) continue
            if (held) continue
            if (old == null) {
                added++
                val autoEnable = s.settings.autoEnableNewBooks
                if (!autoEnable) {
                    for (t in Trackers.all) {
                        if (t.id == source.id) continue
                        val key = Link.key(t.id, doc)
                        if (links[key] == null) {
                            links[key] = Link(t.id, doc, null, source = LinkSource.NONE, note = "Not synced")
                        }
                    }
                    continue // Do not add to pending!
                } else {
                    for (t in Trackers.all) {
                        if (t.id == source.id) continue
                        val svc = s.service(t.id)
                        if (!svc.linked || !svc.enabled) continue
                        val key = Link.key(t.id, doc)
                        if (links[key]?.source == LinkSource.NONE) continue
                        pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, doc, now)
                    }
                }
            } else {
                changedCount++
                for (t in Trackers.all) {
                    if (t.id == source.id) continue
                    val svc = s.service(t.id)
                    if (!svc.linked || !svc.enabled) continue
                    val key = Link.key(t.id, doc)
                    if (links[key]?.source == LinkSource.NONE) continue
                    pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, doc, now)
                }
            }
        }
        // Highlights and reading days gathered on a handed-over copy go with the book.
        val clips = if (handedOver.isEmpty()) s.historyClips else s.historyClips.map { c -> handedOver[c.document]?.let { c.copy(document = it) } ?: c }
        val days = if (handedOver.isEmpty()) s.readingDays else HashMap(s.readingDays).also { d ->
            for ((from, to) in handedOver) d.remove(from)?.let { moved -> d[to] = moved + (d[to] ?: emptyMap()) }
        }
        if (handedOver.isNotEmpty()) handed = handedOver.size
        // What this check brought: shown on the source's page.
        val summary = org.json.JSONObject().put("at", now).put("listed", items.size).put("added", added + history).put("moved", changedCount)
            .put("left", leftOut.size).put("hl", s.extras[summaryKey(source.id)]?.let { runCatching { org.json.JSONObject(it).optInt("hl") }.getOrNull() } ?: 0)
        HighlightPosition.record(s.copy(books = books, pending = pending, links = links, removedBooks = removed, historyClips = clips, readingDays = days,
            extras = if (bridgeOnly) s.extras else newExtras + (summaryKey(source.id) to summary.toString())), moves)
    }
    if (handed > 0) store.log(source.id, "$handed book${if (handed == 1) "" else "s"} read in ${source.name} ${if (handed == 1) "is" else "are"} now on CrossPoint too: carried on there, with ${if (handed == 1) "its" else "their"} matches and highlights")
    if (added > 0) store.log(source.id, "Brought in $added book${if (added == 1) "" else "s"} you're reading on ${source.name}")
    if (history > 0) store.log(source.id, "Brought in $history book${if (history == 1) "" else "s"} from your ${source.name} history; open one and tap Send to my trackers to sync it")
    if (changedCount > 0) store.log(source.id, "$changedCount book${if (changedCount == 1) "" else "s"} changed on ${source.name}")
}

/** [pending] with an update queued for [docs] on each linked tracker that takes reading dates. */
internal fun SyncEngine.queueDates(s: Snapshot, books: Map<String, Book>, docs: List<String>, pending: Map<String, Pending>): Map<String, Pending> {
    if (docs.isEmpty()) return pending
    val out = HashMap(pending)
    val now = System.currentTimeMillis()
    for (doc in docs) {
        val b = books[doc] ?: continue
        if (b.held) continue
        for (t in Trackers.all) {
            if (!t.takesDates || t.id == b.origin) continue
            val svc = s.service(t.id)
            if (!svc.linked || !svc.enabled) continue
            val key = Link.key(t.id, doc)
            // Only books already on that tracker (a match waiting or turned off isn't sent).
            val link = s.links[key] ?: continue
            if (link.source == LinkSource.NONE || link.externalId == null) continue
            out[key] = out[key]?.copy(tries = 0) ?: Pending(t.id, doc, now)
        }
    }
    return out
}

/**
 * Every CrossPoint book's reading days, as far back as the server has them (its progress history
 * and the reader's statistics): pages and minutes for each day, kept on the book, for the
 * streak, the reading-days grid, the week and Wrapped. Days from elsewhere (KOReader, Seekquel,
 * by hand) stay as they are. Every few hours, a few requests of 50 books each.
 */
internal fun SyncEngine.pullReadingSessions() {
    val account = store.snapshot.account ?: return
    if (!ReadingSessions.due(store.snapshot.extras)) return
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val list = CrossPointClient(account).sessions(tz)
    val left = Counted.left(store.snapshot).flatMap { listOf(it.document) + it.aliases }.toSet()
    val summary = ReadingSessions.summarize(if (left.isEmpty()) list else list.filter { it.document !in left })
    store.update { s ->
        s.copy(extras = (if (summary != null) s.extras + (ReadingSessions.KEY to ReadingSessions.toJson(summary)) else s.extras - ReadingSessions.KEY) + ReadingSessions.stamp())
    }
}

/** Readest's page reads kept so far ("<book>|<page>|<start>" -> [duration s, total pages]). */
internal val READEST_ROWS = KeptRows("readest-stats")

/**
 * Your reading days from Readest's own statistics (which pages you read, when, for how long):
 * pages and minutes for each day, on the book brought in from Readest (or the same file read on
 * CrossPoint), for Stats, the streak and the week. Its whole history the first time, then only
 * what's new (Readest counts what each account pulls a day). Each page read is kept, so one sent
 * again (read for longer) replaces itself and nothing is counted twice ([SourceDays]). Only with
 * "Send my Readest reading" on.
 */
internal fun SyncEngine.readestDays() {
    val svc = store.snapshot.service("readest")
    if (!svc.linked || !svc.enabled || svc.needsReauth || !svc.importReading) return
    val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
    val key = "readest.statsAt"
    val from = store.snapshot.extras[key]?.toLongOrNull() ?: 0L
    var since = from
    val rows = ArrayList<io.github.prithirajn.readync.trackers.ReadestTracker.StatPage>()
    try {
        for (i in 0 until 5) {
            val (got, next) = io.github.prithirajn.readync.trackers.ReadestTracker.stats(session, since)
            rows += got
            if (next <= since) break
            since = next
            if (got.size < 1000) break
        }
    } catch (e: Exception) {
        store.log("readest", "Couldn't read your Readest reading statistics (${e.message})", error = true)
    }
    if (session.changed) store.updateService("readest") { it.copy(credential = session.encode()) }
    if (since == from && rows.isEmpty()) return
    READEST_ROWS.put(rows.associate { "${it.book}|${it.page}|${it.start}" to org.json.JSONArray().put(it.duration).put(it.total) })
    // Every book with new reads: its days from all its reads so far.
    val touched = rows.map { it.book }.toSet()
    val all = READEST_ROWS.all().entries.mapNotNull { (k, v) ->
        val parts = k.split('|'); if (parts.size != 3 || parts[0] !in touched) return@mapNotNull null
        io.github.prithirajn.readync.trackers.ReadestTracker.StatPage(parts[0], parts[1].toIntOrNull() ?: return@mapNotNull null,
            parts[2].toLongOrNull() ?: return@mapNotNull null, v.optInt(0), v.optInt(1))
    }
    val zone = java.time.ZoneId.systemDefault()
    var count = 0
    store.update { s ->
        val computed = HashMap<String, Map<String, io.github.prithirajn.readync.data.ReadDay>>()
        for ((hash, pages) in all.groupBy { it.book }) {
            val doc = listOf(SyncEngine.importedDocument("readest", hash), hash).firstOrNull { it in s.books } ?: continue
            val b = s.books.getValue(doc)
            computed[doc] = pages.groupBy { java.time.Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate().toString() }
                .mapValues { (_, list) ->
                    val total = list.maxOf { it.total }
                    io.github.prithirajn.readync.data.ReadDay(
                        pages = SourceDays.printPages(list.map { it.page }.distinct().size, total, ReadPace.pagesOf(b)).takeIf { it > 0 },
                        minutes = Math.round(list.sumOf { it.duration } / 60.0).toInt().coerceAtLeast(1),
                        reached = if (total > 0) (list.maxOf { it.page }.toDouble() / total).coerceIn(0.0, 1.0) else null, source = "readest")
                }
            count += computed.getValue(doc).size
        }
        s.copy(readingDays = SourceDays.merge(s.readingDays, "readest", computed), extras = s.extras + (key to since.toString()))
    }
    if (count > 0) store.log("readest", "Reading days from your Readest statistics: $count")
}

/** Audiobookshelf's listening sessions kept so far (session id -> [item, startedAt ms, seconds listened, from s, to s, duration s]). */
internal val ABS_SESSIONS = KeptRows("abs-sessions")

/**
 * Your listening days from Audiobookshelf's own listening sessions (when, for how long, from where
 * to where in the book), past ones too: minutes and the pages that covers, on the book the
 * audiobook is linked to, for Stats, the streak and the week. Each session is kept and replaces
 * itself when it's sent again (a session grows while you listen), and a day another source
 * measured stays as it is, so nothing is counted twice ([SourceDays]).
 */
internal fun SyncEngine.audiobookshelfDays() {
    val t = io.github.prithirajn.readync.trackers.AudiobookshelfTracker
    val svc = store.snapshot.service(t.id)
    if (!svc.linked || !svc.enabled || svc.needsReauth) return
    val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
    val key = "abs.sessionsAt"
    val from = store.snapshot.extras[key]?.toLongOrNull() ?: 0L
    val got = try {
        t.listeningSessions(session, from)
    } catch (e: Exception) {
        store.log(t.id, "Couldn't read your Audiobookshelf listening history (${e.message})", error = true)
        null
    }
    if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
    if (got.isNullOrEmpty()) return
    ABS_SESSIONS.put(got.associate { it.id to org.json.JSONArray().put(it.item).put(it.startedAt).put(it.seconds).put(it.from).put(it.to).put(it.duration) })
    val touched = got.map { it.item }.toSet()
    val zone = java.time.ZoneId.systemDefault()
    var count = 0
    store.update { s ->
        // The book each audiobook is linked to.
        val docOf = s.links.values.filter { it.service == t.id && it.externalId in touched }.associate { it.externalId!! to it.document }
        val computed = HashMap<String, Map<String, io.github.prithirajn.readync.data.ReadDay>>()
        val byItem = ABS_SESSIONS.all().values.filter { it.optString(0) in touched }.groupBy { it.optString(0) }
        for ((item, list) in byItem) {
            val doc = docOf[item]?.takeIf { it in s.books } ?: continue
            val b = s.books.getValue(doc)
            computed[doc] = list.groupBy { java.time.Instant.ofEpochMilli(it.optLong(1)).atZone(zone).toLocalDate().toString() }
                .mapValues { (_, day) ->
                    val dur = day.maxOf { it.optDouble(5) }.takeIf { it > 0 } ?: 0.0
                    // The share of the book listened through that day (where you went, not time spent on rewinds).
                    val share = if (dur > 0) day.sumOf { (it.optDouble(4) - it.optDouble(3)).coerceAtLeast(0.0) } / dur else 0.0
                    io.github.prithirajn.readync.data.ReadDay(
                        pages = Math.round(share.coerceIn(0.0, 1.0) * ReadPace.pagesOf(b)).toInt().takeIf { it > 0 },
                        minutes = Math.round(day.sumOf { it.optDouble(2) } / 60.0).toInt().coerceAtLeast(1),
                        reached = if (dur > 0) (day.maxOf { it.optDouble(4) } / dur).coerceIn(0.0, 1.0) else null,
                        source = "audiobookshelf")
                }
            count += computed.getValue(doc).size
        }
        s.copy(readingDays = SourceDays.merge(s.readingDays, "audiobookshelf", computed),
            extras = s.extras + (key to got.maxOf { it.updatedAt }.coerceAtLeast(from).toString()))
    }
    if (count > 0) store.log(t.id, "Listening days from Audiobookshelf: $count")
}

/**
 * Your reading days from KOReader's own statistics, read by themselves: the statistics file its
 * "Synchronize" keeps on your WebDAV storage (the one Readync reads KOReader from), and the one
 * on a KOReader reached over SSH. Pages (on the book's print scale) and minutes per day, matched
 * to your books by the file's id, else by title and author. Two copies of the same statistics
 * (the device's and the synced one) give each day once: the larger of the two, not their sum. A day
 * another source measured stays as it is ([SourceDays]). Books not in your library aren't added
 * (bringing in a KOReader history is still on Sync › Bring in history).
 */
internal fun SyncEngine.koreaderStats() {
    val s0 = store.snapshot
    val found = ArrayList<io.github.prithirajn.readync.source.KoStats.Book>()
    val where = ArrayList<String>()
    s0.koHl?.let { account ->
        runCatching {
            val c = io.github.prithirajn.readync.source.KoHighlightsClient(account)
            val path = c.findStatistics(s0.extras["ko.statsPath"])
            if (path != null) {
                if (path != s0.extras["ko.statsPath"]) store.update { it.copy(extras = it.extras + ("ko.statsPath" to path)) }
                c.bytes(path)?.let { found += io.github.prithirajn.readync.source.KoStats.read(it); where += "your storage" }
            }
        }.onFailure { store.log(null, "KOReader statistics: ${it.message}", error = true) }
    }
    s0.koSsh?.takeIf { it.enabled }?.let { acct ->
        runCatching {
            io.github.prithirajn.readync.source.KoSshClient(acct).connect().use { c ->
                val d = acct.koDir ?: KoSshSync.probe(c, null).koDir
                c.readOrNull("$d/settings/statistics.sqlite3")?.let { found += io.github.prithirajn.readync.source.KoStats.read(it); where += "KOReader over SSH" }
            }
        }
    }
    // KOReader over Wi-Fi (its XMNote export and its statistics Cloud sync to Readync's WebDAV).
    runCatching { KoWifiReceive.statsBooks() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { found += it; where += "KOReader over Wi-Fi" }
    if (found.isEmpty()) return
    var count = 0
    store.update { s ->
        val books = s.books.values.filter { it.title != null }
        fun docFor(k: io.github.prithirajn.readync.source.KoStats.Book): String? {
            k.md5?.let { m -> if (m in s.books) return m; books.firstOrNull { m in it.aliases }?.let { return it.document } }
            return books.filter { Matcher.sameBook(k.title, k.authors, it.title!!, it.author) }.maxByOrNull { it.timestamp }?.document
        }
        val computed = HashMap<String, MutableMap<String, io.github.prithirajn.readync.data.ReadDay>>()
        for (k in found) {
            val doc = docFor(k) ?: continue
            val b = s.books.getValue(doc)
            val into = computed.getOrPut(doc) { HashMap() }
            for ((day, d) in k.days) {
                val pages = SourceDays.printPages(d.pages, d.total.takeIf { it > 0 } ?: ReadPace.pagesOf(b), ReadPace.pagesOf(b))
                val mins = Math.round(d.seconds / 60.0).toInt()
                if (pages <= 0 && mins <= 0) continue
                val prev = into[day]
                // The same day in two copies of the statistics: once, the larger.
                into[day] = io.github.prithirajn.readync.data.ReadDay(
                    pages = maxOf(pages, prev?.pages ?: 0).takeIf { it > 0 },
                    minutes = maxOf(mins, prev?.minutes ?: 0).takeIf { it > 0 },
                    source = "KOReader")
            }
        }
        count = computed.values.sumOf { it.size }
        s.copy(readingDays = SourceDays.merge(s.readingDays, "KOReader", computed))
    }
    if (count > 0) store.log(null, "Reading days from KOReader's statistics (${where.distinct().joinToString(" and ")}): $count")
}

internal fun SyncEngine.crossPointDays(force: Boolean = false) {
    val account = store.snapshot.account ?: return
    val now = System.currentTimeMillis() / 1000
    if (!force && now - (store.snapshot.extras["cp.daysAt"]?.toLongOrNull() ?: 0L) < 6 * 3600) return
    val client = CrossPointClient(account)
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val docs = store.snapshot.books.values.filter { it.origin == null }.map { it.document }
    val found = HashMap<String, Map<String, Pair<Int, Int>>>()
    for (chunk in docs.chunked(50)) found += client.bookDays(chunk, tz)
    store.update { s ->
        val days = HashMap(s.readingDays)
        for ((doc, list) in found) {
            if (doc !in s.books || list.isEmpty()) continue
            val have = days[doc] ?: emptyMap()
            // A day worked out from the book's moves gives way to the one the reader measured.
            val add = list.filterKeys { d -> have[d]?.let { it.source == "crosspoint" || it.source == ReadPace.SOURCE } ?: true }
                .mapValues { (_, v) -> io.github.prithirajn.readync.data.ReadDay(pages = v.first.takeIf { it > 0 }, minutes = (v.second / 60).takeIf { it > 0 }, source = "crosspoint") }
            if (add.isNotEmpty()) days[doc] = have + add
        }
        s.copy(readingDays = days, extras = s.extras + ("cp.daysAt" to now.toString()))
    }
}

/** Copies each book's pages read and finish date from the server's reading activity. */
internal fun SyncEngine.fillActivity(client: CrossPointClient) {
    val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val activity = runCatching { client.activity(tz) }.getOrNull() ?: return
    val byDoc = activity.associateBy { it.document }
    store.update { s ->
        val redated = ArrayList<String>()
        val books = s.books.mapValues { (doc, b) ->
            val a = byDoc[doc] ?: return@mapValues b
            // Seekquel's reading dates win over CrossPoint's.
            if (doc in s.seekquelDates) return@mapValues b.copy(pagesRead = a.pagesRead ?: b.pagesRead)
            // A finished book keeps its finish day when the server has none (one finished in 2021,
            // before CrossPoint, would otherwise lose it and look recently read).
            val finished = a.finishedAt ?: b.finishedAt.takeIf { b.status == ReadStatus.FINISHED }
            // A finished book opened again (25 Dec: Exit Strategy, finished 20 May, opened by mistake on the
            // reader on 22 Dec): a start after the finish isn't a new read, so it doesn't replace the start,
            // and one already taken that way is dropped (Started is then yours to set).
            val fin = finished?.takeIf { b.status == ReadStatus.FINISHED }
            val started = (a.startedAt ?: b.startedAt)?.let { st -> if (fin != null && st > fin + 86_400) b.startedAt?.takeIf { it <= fin + 86_400 } else st }
                // A reread you said yes to: the server's first-read start doesn't replace the reread's.
                ?.let { st -> val again = s.rereads[doc]; if (again != null && b.startedAt != null && st < again - 86_400 && b.startedAt >= again - 86_400) b.startedAt else st }
            val nb = b.copy(pagesRead = a.pagesRead ?: b.pagesRead, finishedAt = finished, startedAt = started)
            if (nb.startedAt != b.startedAt || nb.finishedAt != b.finishedAt) redated += doc
            nb
        }
        // New start or finish days (they often come after the reading that sent the book out):
        // the trackers that take dates hear of them too.
        s.copy(books = books, pending = queueDates(s, books, redated, s.pending))
    }
}

/**
 * Looks for a few books on the web novel sites each sync (the ones being read first): books
 * with no ISBN that aren't linked to a story yet and weren't searched lately. A clear match
 * becomes the book's story, marked as found so the book page offers to change it.
 */
internal fun SyncEngine.findWebNovels() {
    io.github.prithirajn.readync.source.WebNovels.newRun()
    val deadline = System.currentTimeMillis() + WEB_SEARCH_BUDGET_MS
    val s0 = store.snapshot
    val todo = s0.books.values
        .filter { b -> b.title != null && !b.author.isNullOrBlank() && b.isbn == null && !b.held && !b.isMangaOrComic && b.document !in s0.webNovels && webSearchDue(s0, b.document) }
        .sortedWith(compareBy<Book> { if (it.status == ReadStatus.READING) 0 else 1 }.thenByDescending { it.timestamp })
        .take(WEB_SEARCHES_PER_RUN)
    for (b in todo) {
        if (System.currentTimeMillis() > deadline) break // the rest wait for the next sync
        val now = System.currentTimeMillis() / 1000
        val d = runCatching { io.github.prithirajn.readync.source.WebNovels.search(b.title!!, b.author) }.getOrNull()
        store.update { s ->
            val web = d?.web?.let { w -> w.copy(found = true, copyChapters = w.chapters, copyAt = now) }
            s.copy(
                webSearched = if (web != null || webSearchComplete()) s.webSearched + (b.document to now) else s.webSearched,
                webNovels = if (web != null && b.document !in s.webNovels) s.webNovels + (b.document to web) else s.webNovels,
            )
        }
        if (d?.web != null) store.log(null, "Found \u201C${b.displayTitle}\u201D on ${d.web.site}")
    }
}

/**
 * Finished books (and ones put down) with no genres and moods yet, or no page count or cover:
 * looked up a few at a time, the most recently finished first, so a history brought in fills
 * in over a few syncs. Each book is asked at most as often as its own page would ask.
 */
/** Books with no cover that were never looked up yet: their covers are looked for sooner. */
internal fun SyncEngine.coversWaiting(): Boolean =
    store.snapshot.books.values.any { it.coverUrl == null && it.title != null && !it.isMangaOrComic && !it.detailsFetched }

internal fun SyncEngine.fillPastBooks() {
    val s0 = store.snapshot
    val deadline = System.currentTimeMillis() + PAST_BOOKS_BUDGET_MS
    val done = s0.books.values
        .filter { (it.status == ReadStatus.FINISHED || it.status == ReadStatus.DNF) && it.title != null && !it.isMangaOrComic }
        .sortedByDescending { it.finishedAt ?: it.timestamp }
    // Then the ones you're reading and your pile (Play's mood and season apps read the pile's).
    val rest = s0.books.values.filter { (it.status == ReadStatus.READING || it.status == ReadStatus.TO_READ) && it.title != null && !it.isMangaOrComic }
        .sortedByDescending { it.timestamp }
    val facts = (done + rest).filter { needsFacts(store.snapshot, it.document) }.take(PAST_BOOKS_PER_RUN)
    for (b in facts) {
        if (System.currentTimeMillis() > deadline || timeUp()) return
        runCatching { loadFacts(store, b.document) }
    }
    // Finished books with no page count or cover, then any book with no cover yet (a library just
    // brought in: Readest, Goodreads, a history), so their covers come in over the next syncs.
    val details = (done.filter { it.pageCount == null || it.coverUrl == null } + rest.filter { it.coverUrl == null })
        .filter { needsDetails(store.snapshot, it) }.take(PAST_BOOKS_PER_RUN)
    for (b in details) {
        if (System.currentTimeMillis() > deadline || timeUp()) return
        runCatching { loadDetails(store, b.document) }
    }
    // Books looked up before Goodreads was asked for covers (5.28.2), a few at a time.
    val gr = io.github.prithirajn.readync.source.GoodreadsCover
    for (b in (rest + done).filter { it.coverUrl == null && it.detailsFetched && !it.author.isNullOrBlank() && store.snapshot.books[it.document]?.coverUrl == null && gr.due(it.document) }.take(PAST_BOOKS_PER_RUN)) {
        if (System.currentTimeMillis() > deadline || timeUp()) return
        val url = runCatching { gr.find(b.title!!, b.author, b.document) }.getOrNull()
        if (url != null) store.update { s -> s.books[b.document]?.takeIf { it.coverUrl == null }?.let { s.copy(books = s.books + (b.document to it.copy(coverUrl = url))) } ?: s }
    }
}

/** Asks the server to look up covers for a few books that have none, newest first. */
internal fun SyncEngine.fillCovers(client: CrossPointClient) {
    val missing = store.snapshot.books.values
        .filter { (it.origin == null || it.origin in setOf("kindle", "libby", "audible", "hoopla", "everand", "seekquel", "mihon", "anilist", "myanimelist", "logged", "googlebooks") || it.origin.startsWith(HistoryImport.ORIGIN_PREFIX) == true) && it.coverUrl == null && it.title != null && !it.detailsFetched && it.document !in coverTried }
        .sortedByDescending { it.timestamp }
        .take(COVER_LOOKUPS_PER_RUN)
    val sqSvc = store.snapshot.service("seekquel")
    val sqSession = if (sqSvc.linked && !sqSvc.needsReauth) Session(sqSvc.credential) else null
    for (b in missing) {
        coverTried.add(b.document)
        val title = b.title ?: continue
        val url = (if (b.origin == null) runCatching { client.cover(b.document) }.getOrNull() else null)
            ?: sqSession?.let { runCatching { SeekquelTracker.details(it, store.snapshot.link("seekquel", b.document), title, b.author)?.coverUrl }.getOrNull() }
            ?: runCatching { OpenLibrary.cover(title, b.author) }.getOrNull()
            ?: runCatching { io.github.prithirajn.readync.source.GoodreadsCover.find(title, b.author) }.getOrNull()
            ?: continue
        store.update { s -> s.books[b.document]?.let { s.copy(books = s.books + (b.document to it.copy(coverUrl = url))) } ?: s }
    }
    sqSession?.let { SyncEngine.keepSession(store, "seekquel", it) }
}
