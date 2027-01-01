package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.data.reviewTitled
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

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\"([^\"]+)\"")

/**
 * One sync pass: read what changed on crosspoint-sync, then bring each linked tracker up to
 * date. Blocking; call it off the main thread. Rules follow ShelfSync's sync engine:
 * only move forward, never overwrite a finished/DNF book, and respect each tracker's privacy.
 */
class SyncEngine(internal val store: Store) {

    init {
        // Every source's changes pass each book's main-source check on their way into the store.
        Store.gate = { before, after -> Primary.gate(before, after) }
        Calibre.library = { store.snapshot }
        // The exact place in a CrossPoint book, from crosspoint-sync's KOSync side (for Readest and
        // other KOSync servers, which need KOReader's own place string, not just a percentage).
        // KOReader's own file for a book, only when it's the very file KOReader reads (its places are in it).
        io.github.prithirajn.readync.source.KoReadingPlaces.fileOf = { document ->
            koEpub(store.snapshot, document)?.takeIf { it.second }?.first
        }
        io.github.prithirajn.readync.trackers.ExactPositions.lookup = lookup@{ document ->
            val s = store.snapshot
            val b = s.books[document] ?: return@lookup null
            if (b.origin != null) return@lookup null
            val account = s.account ?: return@lookup null
            val p = KosyncClient(account).progress(document) ?: return@lookup null
            val place = p.progress?.takeIf { it.startsWith("/body") } ?: return@lookup null
            // Only while it's still where the book is here (not an older place).
            if (kotlin.math.abs(p.percentage - b.percentage) > 0.02) return@lookup null
            place to p.percentage
        }
        // Embertale wants each book's title, authors and page count with its progress.
        io.github.prithirajn.readync.trackers.EmbertaleTracker.bookOf = { doc -> store.snapshot.books[doc] }
        io.github.prithirajn.readync.trackers.Anchors.onCrossPoint = { doc -> store.snapshot.books[doc]?.origin == null }
        // A highlight's words as KOReader places, from the very file the device has (for Kavita's
        // annotations): only from the same file, since another edition's places would point elsewhere.
        io.github.prithirajn.readync.trackers.HighlightPlaces.lookup = lookup@{ document, clip ->
            val (book, same) = koEpub(store.snapshot, document) ?: return@lookup null
            if (!same) return@lookup null
            val place = io.github.prithirajn.readync.source.EpubText.find(book, clip.text, clip.spine) ?: return@lookup null
            book.chapter(place.spine)?.koreaderRange(place.start, place.end)
        }
    }

    /** What a pass did. [finished] lists books that became Finished during it (for the finish flow). */
    data class Result(
        val message: String,
        val needsAttention: List<String> = emptyList(),
        val finished: List<String> = emptyList(),
        val failed: Boolean = false,
    )

    /** Highlights posted by hand in this sync, per tracker and book (to keep to a few each time). */
    internal val byHandSent = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Set when a request failed because the phone had no connection (not because a service was down). */
    @Volatile internal var offlineThisRun = false

    /**
     * A request that couldn't get through: logged as a problem, unless the phone itself was
     * offline (no DNS, no route), when the whole sync is marked offline instead.
     */
    /** A progress update whose answer was lost on the way back ([percent]), or none (null). */
    internal fun unsure(service: String, doc: String, percent: Int?) {
        val key = "unsure.p.$service|$doc"
        if (store.snapshot.extras[key] == percent?.toString()) return
        store.update { s -> s.copy(extras = if (percent == null) s.extras - key else s.extras + (key to percent.toString())) }
    }

    /**
     * Whether [percent], sent last time with its answer lost, is on the tracker already (read back:
     * its own progress, or the percent its page shows). Not knowing counts as not there: it's sent.
     */
    internal fun unsureLanded(t: Tracker, session: Session, link: Link, doc: String, percent: Int): Boolean {
        if (store.snapshot.extras["unsure.p.${t.id}|$doc"] != percent.toString()) return false
        val there = runCatching { t.peekPercent(session, link) ?: if (t.readsProgress) t.state(session, link).percent else null }.getOrNull()
        val landed = there != null && kotlin.math.abs(there - percent) <= 1
        if (landed) {
            unsure(t.id, doc, null)
            store.log(t.id, "${store.snapshot.books[doc]?.displayTitle ?: doc}: $percent% had gone through last time (the answer was lost), so not sent again")
        }
        return landed
    }

    internal fun netFail(service: String?, message: String, e: Throwable) {
        // Your computer is off, or you're out: left alone for a while, and said on its own page.
        if (service != null && Trackers.byId(service)?.oftenAway == true) { busyUntil[service] = System.currentTimeMillis() + 600_000; Calibre.away(store); return }
        when {
            !isOffline(e) -> store.log(service, message, error = true)
            reallyOffline() -> offlineThisRun = true
            // Online, but this one site couldn't be found: blocked, not offline.
            else -> store.log(service, blockedHost(e, message), error = true)
        }
    }

    /** Whether the phone couldn't reach the internet at all this sync (checked once, by finding two well-known sites). */
    @Volatile private var onlineThisRun: Boolean? = null

    internal fun reallyOffline(): Boolean {
        onlineThisRun?.let { return !it }
        val ok = (probe ?: { listOf("www.google.com", "one.one.one.one").any { h -> runCatching { java.net.InetAddress.getByName(h) }.isSuccess } })()
        onlineThisRun = ok
        return !ok
    }

    /**
     * The phone is online but couldn't find one site's address: almost always a Private DNS or an
     * ad blocker (AdGuard, NextDNS, Blokada, RethinkDNS…) blocking it. Libby's server is called
     * "sentry", which blocklists aimed at the Sentry crash-report service catch by mistake.
     */
    internal fun blockedHost(e: Throwable, fallback: String): String {
        var t: Throwable? = e
        var host: String? = null
        while (t != null && host == null) {
            val m = t.message.orEmpty()
            host = RX_1.find(m)?.groupValues?.get(1)
                ?: m.takeIf { t is java.net.UnknownHostException }?.substringBefore(':')?.trim()?.takeIf { it.isNotEmpty() && ' ' !in it }
            t = t.cause
        }
        val h = host ?: return "$fallback (your phone couldn't find the site; a Private DNS or ad blocker may be blocking it)"
        val hint = if (h.contains("sentry", true)) " Its name looks like the Sentry crash-report service, so blocklists catch it by mistake." else ""
        return "Your phone is online but couldn't find $h: a Private DNS or ad blocker is probably blocking it. Allow $h (or ${h.split('.').takeLast(2).joinToString(".")}) there.$hint"
    }

    /** Notes what the sync is on now, for the "Syncing…" line. */
    internal fun step(what: String) { store.update { it.copy(syncStep = what) }; AppBusy.step(what) }

    /** How long each part of this sync took (part -> millis), for the line in the activity log. */
    internal val timings = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * For a background job: true once Android has ended its time (or [deadlineAt] has passed). The
     * part running then finishes, and the rest waits for the next sync, so nothing carries on in a
     * background app (Android closes one that keeps using the CPU: "excessive CPU", 28 Nov).
     */
    @Volatile var stopCheck: () -> Boolean = { false }
    @Volatile var deadlineAt: Long = Long.MAX_VALUE

    /** Thrown between parts when the job's time is up. */
    class Stopped(why: String = "the background time ran out; the rest waits for the next sync") : Exception(why)

    internal fun timeUp() = stopCheck() || System.currentTimeMillis() > deadlineAt || netTooSlow()

    /** Several requests in a row ran out of time: the connection is too slow for the rest of this sync. */
    internal fun netTooSlow() = Http.timeoutsInARow.get() >= SLOW_NET_TIMEOUTS

    internal fun <T> timed(part: String, block: () -> T): T {
        if (timeUp()) throw if (netTooSlow()) Stopped("the connection is too slow right now; the rest waits for the next sync") else Stopped()
        val t0 = System.nanoTime()
        try { return block() } finally { timings.merge(part, (System.nanoTime() - t0) / 1_000_000, Long::plus) }
    }

    /**
     * [block] for each of [items] at the same time, one worker each (up to 8), and back when all
     * are done. What one worker throws is thrown here once the others have finished.
     */
    internal fun <T> inParallel(items: List<T>, block: (T) -> Unit) {
        if (items.size <= 1) { items.forEach(block); return }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(items.size, 8))
        try {
            val futures = items.map { item -> pool.submit { block(item) } }
            var first: Throwable? = null
            for (f in futures) {
                try { f.get() } catch (e: java.util.concurrent.ExecutionException) { if (first == null) first = e.cause ?: e }
            }
            first?.let { throw it }
        } finally {
            pool.shutdown()
        }
    }

    /** "Sync took 42s: CrossPoint 3s · Kindle 18s · Trackers 15s", the slowest parts first. */
    internal fun timingLine(totalMs: Long): String {
        fun secs(ms: Long) = if (ms < 10_000) String.format(java.util.Locale.US, "%.1fs", ms / 1000.0) else "${Math.round(ms / 1000.0)}s"
        val parts = timings.entries.filter { it.key != "Extras" && it.value >= 300 }.sortedByDescending { it.value }.take(6)
        return "Sync took ${secs(totalMs)}" + if (parts.isEmpty()) "" else ": " + parts.joinToString(" \u00B7 ") { "${it.key} ${secs(it.value)}" }
    }

    /**
     * A full sync. Your progress, highlights and reviews go out first; [onDone] hears the result
     * then, and the "Syncing…" line goes away, while the slower extras (ratings, web novels, new
     * releases, the SFF feed) carry on in the same call before it returns.
     */
    fun run(): Result = runThen(null)

    /**
     * The slower extras (ratings, CrossPoint days, exports, serials, past books' details, prices,
     * book copies, releases and Coming soon, the SFF radar), each timed, within [EXTRAS_BUDGET_MS]:
     * once that's used up the rest wait for the next sync, so a run can never go on for most of an
     * hour (2,673 s on 23 Nov) and stays inside a background job's ten minutes. A line in the log
     * names the slow ones.
     */
    fun runExtras() {
        if (!lock.tryLock()) return
        try {
            val start = System.currentTimeMillis()
            val took = LinkedHashMap<String, Long>()
            val skipped = ArrayList<String>()
            // Run on its own (not straight after a sync, which keeps what it found about the connection).
            if (timings.isEmpty()) Http.timeoutsInARow.set(0)
            fun extra(name: String, everyS: Long = 0, block: () -> Unit) {
                // Heavy ones on their own schedule, not every sync (15 Dec: prices, serials, past books and
                // ratings took 2–7 minutes of every 15-minute sync, and Android closed Readync for its CPU).
                val key = "extra.at.$name"
                val nowS = System.currentTimeMillis() / 1000
                if (everyS > 0 && nowS - (store.snapshot.extras[key]?.toLongOrNull() ?: 0L) < everyS) return
                // A sync asked for meanwhile (pulled, or the button): the rest wait, so it can start.
                if (System.currentTimeMillis() - start > EXTRAS_BUDGET_MS || timeUp() || syncWanted) { skipped += name; return }
                val t0 = System.currentTimeMillis()
                AppBusy.step("Extra: $name")
                runCatching { block() }
                AppBusy.step(null)
                took[name] = System.currentTimeMillis() - t0
                // Marked only when it ran to its end inside the time it had (else it goes again next sync).
                if (everyS > 0 && !timeUp()) store.update { it.copy(extras = it.extras + (key to nowS.toString())) }
            }
            extra("Ratings", everyS = 6 * 3600L) { pullRatings() }
            extra("Books added to Seekquel", everyS = 6 * 3600L) { SeekquelAdded.check(store) }
            // Your books on a KOSync server that can't list them: looked for once a day (KosyncFind).
            extra("KOSync books") {
                val at = store.snapshot.extras["kosync.findAt"]?.toLongOrNull() ?: 0L
                if (store.snapshot.kosync != null && (System.currentTimeMillis() / 1000 - at > 86_400 || KosyncFind.newOne(store.snapshot))) {
                    store.update { it.copy(extras = it.extras + ("kosync.findAt" to (System.currentTimeMillis() / 1000).toString())) }
                    findOnKosync(emptyList())
                }
            }
            // Time for every day a book moved, where nothing measured it (and again as your pace is learnt).
            // Print page counts for books you're reading that have none (crosspoint-sync's own lookup missed them).
            extra("Print pages") { fillPrintPages(); store.update { Journal.repaged(it) } }
            extra("Reading time worked out") { store.update { s -> ReadPace.fill(s).let { d -> if (d === s.readingDays) s else s.copy(readingDays = d) } } }
            // Your CrossPoint books' reading days, as far back as the server has them.
            extra("CrossPoint days") { crossPointDays() }
            extra("Readest days", everyS = 3 * 3600L) { readestDays() }
            extra("Audiobookshelf days", everyS = 3 * 3600L) { audiobookshelfDays() }
            extra("KOReader statistics", everyS = 6 * 3600L) { koreaderStats() }
            // When you read, from the sessions your device measures (every six hours).
            extra("Reading sessions") { pullReadingSessions() }
            // The time you read on your CrossPoint, day by day, to Seekquel (hourly, changed days only).
            extra("Reading time") { sendReadingTime(); sendReadwiseBooksSessions() }
            if (store.snapshot.service(io.github.prithirajn.readync.trackers.EmbertaleTracker.id).linked) extra("Embertale reading time") { sendEmbertaleTime() }
            // Your shelves, favourites and owned books: BookOrbit's in (daily), then out to the trackers that take them.
            extra("Shelves and favourites") { pullBookOrbitShelves(); sendMarks() }
            // Highlights out to Readwise, Notion and Obsidian, where set up.
            extra("Exports") {
                // Stop on the Notion bookshelf was for that time only: this sync goes on with the rest.
                if (!ShelfJob.running.value) NotionShelf.halt = false
                Exports.run(store)
            }
            extra("Stories from books", everyS = 6 * 3600L) { storiesFromEpubs() }
            // Your ARC shelves (NetGalley, Edelweiss+, BookSirens, Booksprout), each every 12 hours.
            extra("ARCs") { arcShelves(); arcAuthorWatch() }
            // Read days a tracker didn't keep, tried again once a day.
            extra("Dates again", everyS = 6 * 3600L) { retryDates() }
            // Your BookFunnel library, every 12 hours.
            extra("BookFunnel") { bookFunnelLibrary() }
            extra("Serials", everyS = 3 * 3600L) { checkStories(); refreshSerials(); storyCovers(); publishedSerials(); findWebNovels(); webChapterLists(); webSiteReading() }
            // Books you've read (brought in from a history too): their genres, moods, series,
            // page counts and covers, a few each sync, for Wrapped, recaps and the shelf poster.
            // Every 2 hours; every half hour while books just brought in still wait for a cover.
            extra("Past books", everyS = if (coversWaiting()) 30 * 60L else 2 * 3600L) { fillPastBooks() }
            // Prices of the books you're watching, a few each time (every two hours; each book at most twice a day).
            extra("Prices", everyS = 2 * 3600L) { io.github.prithirajn.readync.source.BookPrices.refresh(store) }
            // A copy of a book you're reading, from your OPDS catalogs (one a sync), for the words around quotes.
            extra("Book copies") { io.github.prithirajn.readync.source.BookCopies.refresh(store.snapshot.books.values) }
            extra("Copies from your reader") { copyFromReaderForAudiobooks() }
            // News and releases have their own schedule now (FeedsWorker, every three hours): here only
            // when that hasn't run for a long while (a phone that holds back periodic jobs).
            val now = System.currentTimeMillis() / 1000
            if (now - (store.snapshot.extras[FeedsWorker.RELEASES_KEY]?.toLongOrNull() ?: 0L) >= 2 * FeedsWorker.RELEASES_EVERY_S) extra("Releases") {
                Releases.check(store); store.update { it.copy(extras = it.extras + (FeedsWorker.RELEASES_KEY to now.toString())) }
            }
            if (now - store.snapshot.sffUpdatedAt >= 4 * FeedsWorker.NEWS_EVERY_S) extra("News") { SffRadar.refresh(store, force = false) }
            if (store.snapshot.pending.isNotEmpty()) extra("Trackers again") { pushPending() }
            val total = System.currentTimeMillis() - start
            if (total >= 60_000 || skipped.isNotEmpty()) {
                val slow = took.entries.filter { it.value >= 5_000 }.sortedByDescending { it.value }.take(5)
                    .joinToString(" \u00B7 ") { "${it.key} ${Math.round(it.value / 1000.0)}s" }
                store.log(null, "Extras took ${Math.round(total / 1000.0)}s" + (if (slow.isNotEmpty()) ": $slow" else "") +
                    (if (skipped.isNotEmpty()) " (left for next time: ${skipped.joinToString(", ")})" else ""))
            }
        } finally {
            lock.unlock()
        }
    }

    fun runThen(onDone: ((Result) -> Unit)?, extras: Boolean = true): Result {
        if (!lock.tryLock()) {
            if (store.snapshot.running) return Result("A sync is already running")
            // Only the last sync's extras are going: they stop after the one they're on, and this sync
            // waits for that and then runs, showing as syncing meanwhile. It used to be turned away
            // ("try again in a moment"), so a pull straight after a sync did nothing (4 Dec).
            syncWanted = true
            store.update { it.copy(running = true) }
            val got = try { lock.tryLock(90, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { false } finally { syncWanted = false }
            if (!got) {
                store.update { it.copy(running = false) }
                return Result("Still finishing the last sync's extras; try again in a moment")
            }
        }
        try {
            Http.timeoutsInARow.set(0)
            timings.clear()
            Primary.startSync()
            val startedAt = System.nanoTime()
            store.update { it.copy(running = true) }
            val finishedBefore = store.snapshot.books.values.filter { it.status == ReadStatus.FINISHED }.map { it.document }.toSet()
            runCatching { recheckMatches(store) }
            val result = try {
                var sourceErrorMsg: String? = null
                var sourceNeedsAuth = false
                if (store.snapshot.account != null) {
                    try {
                        timed("CrossPoint") { Primary.within("crosspoint") { pullChanges() } }
                        // What the server itself sends where (every few hours): those CrossPoint books aren't sent again from here.
                        if (System.currentTimeMillis() - store.snapshot.serverLinkedAt > 3 * 3_600_000L) runCatching {
                            val linked = CrossPointClient(store.snapshot.account!!).linkedConnectors()
                            store.update { it.copy(serverLinked = linked, serverLinkedAt = System.currentTimeMillis()) }
                        }
                        store.update { it.copy(sourceOkAt = System.currentTimeMillis(), sourceError = null) }
                    } catch (e: AuthException) {
                        val desc = Health.describeSource(e)
                        store.update { it.copy(sourceError = desc) }
                        store.log(null, "CrossPoint sign-in failed: ${e.message}", error = true)
                        sourceErrorMsg = e.message ?: "crosspoint-sync sign-in failed"
                        sourceNeedsAuth = true
                    } catch (e: NetworkException) {
                        val desc = Health.describeSource(e)
                        store.update { it.copy(sourceError = desc) }
                        netFail(null, "CrossPoint offline: ${e.message}", e)
                        sourceErrorMsg = "Couldn't reach CrossPoint server"
                    } catch (e: Exception) {
                        val desc = Health.describeSource(e)
                        store.update { it.copy(sourceError = desc) }
                        store.log(null, "CrossPoint: ${e.message}", error = true)
                        sourceErrorMsg = e.message ?: "CrossPoint error"
                    }
                }
                libraries.clear()
                // The other sources don't depend on each other: read all at once, each in its own
                // worker (the store takes their changes one at a time). The trackers' own shelves
                // come after, since they check what Kindle, Libby and Audible brought in.
                step("Reading your sources")
                inParallel(listOfNotNull<Pair<String, () -> Unit>>(
                    ("Kindle" to { Primary.within("kindle") { pullKindle() } }).takeIf { store.snapshot.kindle != null },
                    ("Libby" to { Primary.within("libby") { pullLibby() } }).takeIf { store.snapshot.libby != null },
                    ("Audible" to { Primary.within("audible") { pullAudible() } }).takeIf { store.snapshot.audible != null },
                    ("hoopla" to { Primary.within("hoopla") { pullHoopla() } }).takeIf { store.snapshot.hoopla != null },
                    ("Everand" to { Primary.within("everand") { pullEverand() } }).takeIf { store.snapshot.everand != null },
                    "Manga" to { Primary.within("mihon") { pullManga() } },
                    ("KOSync" to { Primary.within("kosync") { pullKosync() } }).takeIf { store.snapshot.kosync != null },
                    ("Moon+ Reader" to { Primary.within("moonreader") { runCatching { pullMoon() } }; Unit }).takeIf { store.snapshot.moon != null },
                    ("Librera" to { Primary.within("librera") { runCatching { pullLibrera() } }; Unit }).takeIf { io.github.prithirajn.readync.source.Librera.folder(store.snapshot) != null },
                    ("Kobo library file" to { Primary.within("kobofile") { runCatching { pullKoboFile() } }; Unit }).takeIf {
                        io.github.prithirajn.readync.source.KoboFile.on(store.snapshot)
                    },
                    ("KOReader highlights" to { Primary.within("koreader") { runCatching { pullKoHighlights() } }; Unit }).takeIf { KoCalibreReceive.readerOn(store.snapshot) },
                )) { (name, pull) -> timed(name) { pull() } }
                step("Tracker shelves")
                // Books from trackers (Seekquel's…): each from the tracker it came from.
                // calibre's columns, once it's linked: what its library is read by.
                if (!resting("calibre")) runCatching { Calibre.prepare(store) }
                timed("Tracker shelves") { Primary.within(Primary.BY_ORIGIN) { pullSources() } }
                // Highlights on books read only in a reading app (Readest).
                timed("Reading app highlights") { runCatching { pullOwnHighlights() } }
                // Further along where you also read or listen (Audiobookshelf, Jellyfin, Spotify…).
                timed("Reading apps") { runCatching { pullPositions() } }
                // Main sources that changed hands, for the log.
                while (true) { val note = Primary.notes.poll() ?: break; store.log(null, note) }
                // Positions from sources you said to always use (Seekquel's come by its own path): taken now.
                store.snapshot.progressAsks.filter { (d, a) -> Primary.trusted(store.snapshot, d, a.source) }.keys.forEach { d ->
                    runCatching { ProgressOverride.acceptSeekquel(store, d) }
                }
                runCatching { Handoff.find(store) }
                timed("Back to CrossPoint") { runCatching { pushToCrossPoint() }; runCatching { pushKoToCrossPoint() } }
                if (store.snapshot.account != null) timed("Bookmarks") { runCatching { pullCpBookmarks() } }
                if (store.snapshot.account != null) timed("Bookmarks elsewhere") { runCatching { syncTrackerBookmarks() }.onFailure { if (it is AuthException) throw it } }
                if (store.snapshot.cpToKo) timed("To KOReader") { runCatching { pushCrossPointToKo() } }
                if (store.snapshot.koSsh?.enabled == true) timed("To KOReader over Wi-Fi") { runCatching { pushToKoSsh() } }
                timed("Highlights") { refreshClips() }
                runCatching { deleteHighlights() }
                // Time for the days nothing measured, before anything that sends or shows it.
                runCatching { store.update { s -> ReadPace.fill(s).let { d -> if (d === s.readingDays) s else s.copy(readingDays = d) } } }
                step("Sending to trackers")
                val highlights = timed("Highlights") {
                    try {
                        pushHighlights()
                    } catch (e: Exception) {
                        store.log(null, "Highlights: ${e.message}", error = true)
                        0
                    }
                }
                val progress = timed("Trackers") { pushPending() }
                // Books matched just now, while their progress was sent: their highlights go in this
                // same sync rather than waiting for the next one.
                val highlightsAfter = timed("Highlights") {
                    try {
                        pushHighlights()
                    } catch (e: Exception) {
                        store.log(null, "Highlights: ${e.message}", error = true)
                        0
                    }
                }
                val reviews = timed("Reviews") { runCatching { pushReviews() }.getOrDefault(0) }
                timed("CrossPoint ratings") { runCatching { crossPointRatings() }.onFailure { if (it is AuthException) throw it } }
                runCatching { adoptTrackerNames(store) }
                var msg = progress.message
                val allHighlights = highlights + highlightsAfter
                if (allHighlights > 0) msg += " · $allHighlights highlight${if (allHighlights == 1) "" else "s"}"
                if (reviews > 0) msg += " · $reviews review${if (reviews == 1) "" else "s"}"

                val attention = ArrayList(progress.needsAttention)
                if (sourceNeedsAuth && "CrossPoint" !in attention) {
                    attention.add(0, "CrossPoint")
                }
                if (sourceErrorMsg != null && progress.needsAttention.isEmpty() && !progress.failed && msg == "Up to date") {
                    msg = "$sourceErrorMsg (trackers up to date)"
                }
                val main = progress.copy(message = msg, needsAttention = attention)
                // Your trackers are up to date: the sync shows as done, and the extras carry on quietly.
                val mainMs = (System.nanoTime() - startedAt) / 1_000_000
                store.update { Shelves.recordPages(it).copy(running = false, syncStep = null, lastRun = System.currentTimeMillis()).also { AppBusy.step(null) } }
                runCatching { onDone?.invoke(main) }
                // The slower extras come after your progress has gone out, so a slow or unreachable
                // site never holds up the trackers; anything they queue goes out at the end.
                // With [extras] off (a sync you started in the app), they're run by ExtrasWorker instead,
                // so leaving the app can't strand a long CPU-heavy run in a background process (Android
                // kills those: "excessive CPU", 23 Nov).
                if (extras) timed("Extras") { runExtras() }
                runCatching { store.log(null, timingLine(mainMs) + timings["Extras"]?.takeIf { it >= 1000 }?.let { " (then extras ${Math.round(it / 1000.0)}s)" }.orEmpty()) }
                main
            } catch (e: Stopped) {
                // Not a failure: the background job's time was up mid-way.
                store.log(null, "Sync stopped part way: ${e.message}")
                Result("Stopped part way; the rest goes next sync")
            } catch (e: AuthException) {
                store.log(null, e.message ?: "crosspoint-sync sign-in failed", error = true)
                Result(e.message ?: "crosspoint-sync sign-in failed", failed = true)
            } catch (e: NetworkException) {
                netFail(null, "Offline: ${e.message}", e)
                Result("Couldn't reach the network; will retry")
            } catch (e: Exception) {
                store.log(null, "Sync failed: ${e.message}", error = true)
                Result("Sync failed: ${e.message}", failed = true)
            } finally {
                // The phone was offline: one quiet line, not a problem per tracker (it all catches up).
                if (offlineThisRun) {
                    if (store.snapshot.log.firstOrNull()?.message != OFFLINE_NOTE) store.log(null, OFFLINE_NOTE)
                    offlineThisRun = false
                }
                onlineThisRun = null
                store.update { Shelves.recordPages(it).copy(running = false, syncStep = null, lastRun = System.currentTimeMillis()).also { AppBusy.step(null) } }
            }
            // Newly finished books, for the "rate it" prompt and notification.
            val finishedNow = store.snapshot.books.values
                .filter { it.status == ReadStatus.FINISHED && it.document !in finishedBefore && !it.reviewAsked && !it.held }
                .map { it.document }
            return result.copy(finished = finishedNow)
        } finally {
            // A read outside a sync (a source's "check now") looks at every source again.
            Primary.fresh.clear()
            lock.unlock()
        }
    }

    /**
     * Isolated, source-aware sync for a single book.
     * 1. Pulls fresh reading progress and highlights from that book's specific reading source
     *    (Kindle Whispersync, Libby, Audible, CrossPoint, KOSync, etc.)
     * 2. Pushes the latest progress, dates, and highlights exclusively to linked trackers for this book.
     */
    fun runForBook(document: String): Result {
        if (!lock.tryLock()) return Result("A sync is already running")
        try {
            store.update { it.copy(running = true) }
            val initialBook = store.snapshot.books[document]
            val bookTitle = initialBook?.displayTitle ?: title(document)

            // Step 1: Inbound pull from the book's specific reading source
            val origin = initialBook?.origin
            val isKindle = origin == "kindle" || document.startsWith("kindle:") ||
                (store.snapshot.kindle != null && initialBook?.aliases?.any { it.startsWith("kindle:") } == true)
            val isLibby = origin == "libby" || document.startsWith("libby:") ||
                initialBook?.aliases?.any { it.startsWith("libby:") } == true
            val isAudible = origin == "audible" || document.startsWith("audible:") ||
                initialBook?.aliases?.any { it.startsWith("audible:") } == true
            val isHoopla = origin == "hoopla" || document.startsWith("hoopla:") ||
                initialBook?.aliases?.any { it.startsWith("hoopla:") } == true
            val isEverand = origin == "everand" || document.startsWith("everand:") ||
                initialBook?.aliases?.any { it.startsWith("everand:") } == true

            when {
                isKindle && store.snapshot.kindle?.enabled == true -> {
                    step("Checking Kindle for $bookTitle")
                    runCatching { pullKindle(force = true) }
                }
                isLibby && store.snapshot.libby?.enabled == true -> {
                    step("Checking Libby for $bookTitle")
                    runCatching { pullLibby() }
                }
                isAudible && store.snapshot.audible?.enabled == true -> {
                    step("Checking Audible for $bookTitle")
                    runCatching { pullAudible() }
                }
                isHoopla && store.snapshot.hoopla?.enabled == true -> {
                    step("Checking hoopla for $bookTitle")
                    runCatching { pullHoopla() }
                }
                isEverand && store.snapshot.everand?.enabled == true -> {
                    step("Checking Everand for $bookTitle")
                    runCatching { pullEverand() }
                }
                origin == null -> {
                    // CrossPoint reader book: check CrossPoint and KOSync if linked
                    if (store.snapshot.account != null) {
                        step("Checking CrossPoint for $bookTitle")
                        runCatching { pullChanges() }
                    }
                    if (store.snapshot.kosync != null) {
                        step("Checking KOSync for $bookTitle")
                        runCatching { pullKosync() }
                    }
                }
            }

            refreshClips()
            runCatching { deleteHighlights() }

            val book = store.snapshot.books[document] ?: initialBook
            val titleToSend = book?.displayTitle ?: bookTitle
            step("Sending $titleToSend to trackers")

            val highlights = try {
                pushHighlights(onlyDocument = document)
            } catch (e: Exception) {
                store.log(null, "Highlights: ${e.message}", error = true)
                0
            }

            val progress = pushPending(onlyDocument = document)

            val highlightsAfter = try {
                pushHighlights(onlyDocument = document)
            } catch (e: Exception) {
                0
            }

            val reviews = runCatching { pushReviews(onlyDocument = document) }.getOrDefault(0)

            var msg = "$titleToSend: ${progress.message}"
            val allHighlights = highlights + highlightsAfter
            if (allHighlights > 0) msg += " · $allHighlights highlight${if (allHighlights == 1) "" else "s"}"
            if (reviews > 0) msg += " · $reviews review${if (reviews == 1) "" else "s"}"

            store.log(null, msg)
            return progress.copy(message = msg)
        } catch (e: AuthException) {
            store.log(null, e.message ?: "Sign-in failed", error = true)
            return Result(e.message ?: "Sign-in failed", failed = true)
        } catch (e: NetworkException) {
            netFail(null, "Offline: ${e.message}", e)
            return Result("Couldn't reach tracker; will retry")
        } catch (e: Exception) {
            store.log(null, "Sync failed: ${e.message}", error = true)
            return Result("Sync failed: ${e.message}", failed = true)
        } finally {
            store.update { it.copy(running = false, syncStep = null, lastRun = System.currentTimeMillis()).also { AppBusy.step(null) } }
            lock.unlock()
        }
    }

    /** Libraries read this pass, so ratings don't fetch them twice. */
    internal val libraries = java.util.concurrent.ConcurrentHashMap<String, List<LibraryBook>>()

    /** Where the books Seekquel last sent without a rating are kept (see importRatings). */
    internal val SQ_NO_RATING = "seekquel.noRating"

    /** The book here that a library entry is: brought in from it, sent to it, or the same title. */
    /** Words that say little about which book it is. */
    internal val weakWords = setOf("the", "and", "vol", "volume", "book", "part", "for", "with", "from", "into", "der", "die", "das", "les", "una", "los")

    /** The EPUB of [document] from KOReader's books folder on this device, opened, or null. */
    /** Books opened this sync (a big EPUB takes a while to read, and several steps need it). */
    internal val opened = HashMap<String, Pair<io.github.prithirajn.readync.source.EpubText.Book, Boolean>?>()

    internal val placeTrust = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    data class BookmarkText(val spine: Int, val start: Int, val end: Int, val text: String)

    /** Manga lookups this sync (MangaDex, Hardcover, finding a series on MangaUpdates or AniList) and when they stop. */
    internal var mangaLookups = 0
    internal var mangaDeadline = Long.MAX_VALUE

    /** Sends every queued update, one tracker at a time (or for onlyDocument if specified). */
    internal fun pushPending(onlyDocument: String? = null): Result {
        if (!PostingDevice.isThis(store.snapshot)) return Result("Up to date · ${PostingDevice.name(store.snapshot) ?: "your other phone"} sends to your trackers")
        val attention = java.util.Collections.synchronizedList(ArrayList<String>())
        val sent = java.util.concurrent.atomic.AtomicInteger(0)
        // Every tracker at once, each in its own worker; each tracker's own updates still go one
        // at a time, at its usual pace.
        inParallel(Trackers.all) { tracker ->
            val svc = store.snapshot.service(tracker.id)
            // "Sign in again" because of Goodreads' bot check (as it used to be taken) is tried again
            // anyway: the session is usually still good once the check has passed.
            val botChecked = svc.needsReauth && svc.lastError?.contains("bot check", ignoreCase = true) == true
            if (!svc.linked || !svc.enabled || (svc.needsReauth && !botChecked)) return@inParallel
            val queue = store.snapshot.pending.values
                .filter { it.service == tracker.id && (onlyDocument == null || it.document == onlyDocument) }
                .sortedBy { it.queuedAt }
            if (queue.isEmpty()) {
                // Nothing waiting means nothing is failing: clear an old error.
                if (svc.lastError != null) store.updateService(tracker.id) { it.copy(lastError = null) }
                return@inParallel
            }
            // Busy a moment ago (rate-limited, down, a bot check): left alone until its cooldown is over,
            // so a struggling service isn't asked again every few minutes. Its books stay queued.
            val resting = (busyUntil[tracker.id] ?: 0L) - System.currentTimeMillis()
            if (resting > 0 && onlyDocument == null) return@inParallel
            var failed = false
            var busyInARow = 0
            val session = Session(svc.credential).also { it.visibility = svc.visibility }
            try {
                for (p in queue) {
                    if (!tracker.oftenAway && System.currentTimeMillis() - p.queuedAt > MAX_AGE_DAYS * DAY * 1000) {
                        dropPending(p, "Gave up after $MAX_AGE_DAYS days")
                        continue
                    }
                    // What the book was when this send started: changed by the time it's done (read on,
                    // marked finished meanwhile), the update stays queued so the newer state goes out too.
                    val before = sendSignature(store.snapshot.books[p.document])
                    try {
                        val outcome = process(tracker, session, p)
                        if (outcome != null) sent.incrementAndGet()
                        busyInARow = 0
                        store.update { s ->
                            if (sendSignature(s.books[p.document]) != before && s.pending.containsKey(p.key)) s.copy(pending = s.pending + (p.key to p.copy(tries = 0, lastError = null)))
                            else s.copy(pending = s.pending - p.key)
                        }
                    } catch (e: AwaitingConfirm) {
                        // Matched, and waiting for you to confirm it's the right book: kept queued.
                        continue
                    } catch (e: DatesRetry) {
                        // Sent, all but its days: tried again on the next syncs, three times in all, then
                        // left with the note on the book (as ShelfSync gives a refused date a few tries).
                        if (e.did != null) sent.incrementAndGet()
                        busyInARow = 0
                        val tries = p.tries + 1
                        store.update { s ->
                            if (tries >= DATE_TRIES || !s.pending.containsKey(p.key)) s.copy(pending = s.pending - p.key)
                            else s.copy(pending = s.pending + (p.key to p.copy(tries = tries, lastError = e.message)))
                        }
                    } catch (e: AuthException) {
                        throw e
                    } catch (e: NetworkException) {
                        throw e
                    } catch (e: Exception) {
                        if (BusyException.looksBusy(e)) {
                            // Not this book's fault: kept as it is, no try counted (it still ages out after
                            // $MAX_AGE_DAYS days), and after a few in a row the tracker is rested.
                            store.update { s -> if (s.pending.containsKey(p.key)) s.copy(pending = s.pending + (p.key to p.copy(lastError = e.message))) else s }
                            failed = true
                            busyInARow++
                            if (e is BusyException || busyInARow >= 3) throw e
                            Thread.sleep(PAUSE_MS)
                            continue
                        }
                        val tries = p.tries + 1
                        if (tries >= MAX_TRIES) {
                            dropPending(p, e.message ?: "Failed")
                        } else {
                            store.update { s -> s.copy(pending = s.pending + (p.key to p.copy(tries = tries, lastError = e.message))) }
                        }
                        failed = true
                        val msg = "${title(p.document)}: ${e.message}"
                        store.log(tracker.id, msg, error = true)
                        store.updateService(tracker.id) { it.copy(lastError = msg) }
                    }
                    Thread.sleep(PAUSE_MS)
                }
                // Got through: no cooldown any more.
                if (!failed) { busyUntil.remove(tracker.id); busyStrikes.remove(tracker.id) }
                // A pass where every book went through clears the error from an earlier one.
                store.updateService(tracker.id) {
                    it.copy(
                        lastSync = System.currentTimeMillis(), lastError = if (failed) it.lastError else null,
                        needsReauth = if (botChecked && !failed) false else it.needsReauth,
                    )
                }
            } catch (e: AuthException) {
                attention.add(tracker.name)
                store.updateService(tracker.id) { it.copy(needsReauth = true, lastError = e.message) }
                store.log(tracker.id, e.message ?: "Sign in again", error = true)
            } catch (e: NetworkException) {
                // This tracker is unreachable right now; its books stay queued and the others go on.
                netFail(tracker.id, "Couldn't reach ${tracker.name}; will retry (${e.message})", e)
            } catch (e: Exception) {
                if (!BusyException.looksBusy(e)) throw e
                // Busy (see above): rested for what it asked, or longer each time it happens again.
                rest(tracker.id, (e as? BusyException)?.retryAfterSec)
                val msg = "${tracker.name} is busy right now; ${queue.size} update${if (queue.size == 1) "" else "s"} kept for later (${e.message})"
                store.log(tracker.id, msg, error = true)
                store.updateService(tracker.id) { it.copy(lastError = msg) }
            } finally {
                if (session.changed) {
                    val credential = session.encode()
                    store.updateService(tracker.id) { it.copy(credential = credential) }
                }
            }
        }
        val msg = when {
            attention.isNotEmpty() -> "Sign in again: ${attention.toList().joinToString(", ")}"
            sent.get() == 0 -> "Up to date"
            else -> "Sent ${sent.get()} update${if (sent.get() == 1) "" else "s"}"
        }
        return Result(msg, attention.toList())
    }

    /**
     * Sends new CrossPoint highlights to each tracker that takes them, one batch per book.
     * Public-only trackers (Goodreads, Pagebound) need "Everyone". Books not linked yet wait.
     */
    /**
     * Seekquel's positions you chose (from its prompt) go back to crosspoint-sync with their
     * status, and to the KOSync server, so the reader and the companion app have them too.
     */
    internal fun pushToCrossPoint() {
        pushToKosync()
        val todo = store.snapshot.toCrossPoint
        if (todo.isEmpty()) return
        val a = store.snapshot.account ?: return
        val client = CrossPointClient(a)
        for (doc in todo) {
            val b = store.snapshot.books[doc]
            if (b == null || b.origin != null) { store.update { s -> s.copy(toCrossPoint = s.toCrossPoint - doc) }; continue }
            try {
                // The reader's exact place for this very position, when it reported one (not for a finished book).
                val place = if (b.status != ReadStatus.FINISHED) runCatching { io.github.prithirajn.readync.source.CrossPointPlaces.of(doc, b.percentage) }.getOrNull() else null
                // Stamped now (when you chose it): the server hands the reader its newest place, and the reader's
                // own later write (a book started again from the beginning) would otherwise stay newer.
                client.putProgress(doc, b.percentage, maxOf(b.timestamp, System.currentTimeMillis() / 1000), DEVICE_ID, place?.xpointer)
                val status = when (b.status) {
                    ReadStatus.FINISHED -> "finished"
                    ReadStatus.DNF -> "dnf"
                    ReadStatus.PAUSED -> "paused"
                    else -> "reading"
                }
                runCatching { client.putStatus(doc, status) }
                store.update { s -> s.copy(toCrossPoint = s.toCrossPoint - doc) }
                store.log(null, "${b.displayTitle}: ${b.percent}% sent to CrossPoint")
            } catch (e: NetworkException) {
                return // tried again next sync
            } catch (e: AuthException) {
                throw e
            } catch (e: Exception) {
                store.update { s -> s.copy(toCrossPoint = s.toCrossPoint - doc) }
                store.log(null, "${b.displayTitle}: couldn't send the position to CrossPoint (${e.message})", error = true)
            }
        }
    }

    internal fun pushToKosync() {
        val todo = store.snapshot.toKosync
        if (todo.isEmpty()) return
        val account = store.snapshot.kosync ?: run { store.update { it.copy(toKosync = emptySet()) }; return }
        val client = KosyncClient(account)
        for (doc in todo) {
            val b = store.snapshot.books[doc]
            if (b == null) { store.update { s -> s.copy(toKosync = s.toKosync - doc) }; continue }
            try {
                // The exact place, where crosspoint-sync has it for this very book and position.
                val exact = if (b.status != ReadStatus.FINISHED) io.github.prithirajn.readync.trackers.ExactPositions.of(doc) else null
                for (id in listOf(doc) + (store.snapshot.kosyncIds[doc] ?: emptyList())) client.putProgress(id, exact?.second ?: b.percentage, DEVICE_ID, exact?.first)
                store.update { s -> s.copy(toKosync = s.toKosync - doc) }
                store.log(null, "${b.displayTitle}: ${b.percent}% sent to KOSync")
            } catch (e: NetworkException) {
                return
            } catch (e: Exception) {
                store.update { s -> s.copy(toKosync = s.toKosync - doc, kosyncError = Health.describeKosync(e)) }
                store.log(null, "${b.displayTitle}: couldn't send the position to KOSync (${e.message})", error = true)
            }
        }
    }

    /** Marks one highlight sent to one tracker, keeping the entry's id there when it gave one. */
    internal fun record(key: String, remoteId: String?, clip: io.github.prithirajn.readync.source.Clipping? = null) = store.update { s ->
        s.copy(
            sentClippings = s.sentClippings + key,
            resend = s.resend - key,
            clipRemote = if (remoteId != null) s.clipRemote + (key to remoteId) else s.clipRemote,
            sentHash = if (clip != null) s.sentHash + (key to Highlights.fingerprint(clip)) else s.sentHash,
            sentWords = if (clip != null) s.sentWords + (clip.id to clip.document + "\u0001" + Highlights.words(clip.text)) else s.sentWords,
        )
    }

    /** What went to [trackerId] for these highlights, so a later edit (or a redrawn copy) is noticed. */
    internal fun stampSent(trackerId: String, clips: List<io.github.prithirajn.readync.source.Clipping>) = store.update { s ->
        s.copy(
            sentHash = s.sentHash + clips.associate { "$trackerId|${it.id}" to Highlights.fingerprint(it) },
            sentWords = s.sentWords + clips.associate { it.id to it.document + "\u0001" + Highlights.words(it.text) },
        )
    }

    internal fun title(document: String) = store.snapshot.books[document]?.displayTitle ?: document

    /** Whether [trackerId] is resting after being busy (see [rest]). */
    internal fun resting(trackerId: String) = (busyUntil[trackerId] ?: 0L) > System.currentTimeMillis()

    /** What a send to a tracker depends on: when any of it changes mid-send, the update stays queued. */
    internal fun sendSignature(b: Book?): List<Any?> =
        if (b == null) emptyList() else listOf(b.percent, b.status, b.startedAt, b.finishedAt, b.rating, b.pageCount, b.manualAt, b.held)

    /**
     * Rests a busy tracker: for as long as it asked (Retry-After), or 5, 15, 45 minutes and then up to
     * 3 hours the more often it happens in a row. Forgotten as soon as it takes an update again.
     */
    internal fun rest(trackerId: String, askedSec: Long?) {
        val strikes = (busyStrikes[trackerId] ?: 0) + 1
        busyStrikes[trackerId] = strikes
        val backoffMin = minOf(5L * Math.pow(3.0, (strikes - 1).toDouble()).toLong(), 180L)
        val ms = maxOf((askedSec ?: 0L) * 1000, backoffMin * 60_000)
        busyUntil[trackerId] = System.currentTimeMillis() + ms
    }

    internal fun dropPending(p: Pending, why: String) {
        store.update { s -> s.copy(pending = s.pending - p.key) }
        store.log(p.service, "${title(p.document)}: dropped ($why)", error = true)
    }

    /** Brings one book up to date on one tracker. Returns a description, or null if nothing was sent. */
    internal fun process(tracker: Tracker, session: Session, p: Pending): String? {
        if (tracker.libraryOnly) return null
        val book = store.snapshot.books[p.document] ?: return null
        // A book brought in from this tracker is already there; past reading waits for the user.
        if (io.github.prithirajn.readync.data.ownedByTracker(book, tracker.id) || book.held) return null
        var link = store.snapshot.link(tracker.id, p.document)
        if (link == null) {
            link = autoLink(tracker, session, book) ?: return null
        }
        if (link.source == LinkSource.NONE || link.externalId == null) return null
        // A first match waits for you to confirm it; the pending update is kept for then.
        if (!link.confirmed) throw AwaitingConfirm()
        // Only matched, to read its position from (Spotify): nothing goes there.
        if (!tracker.writes) return null
        // Your CrossPoint server sends this book there itself: sending it from here too would double it.
        // But a server that hasn't (two hours on, the tracker still behind) is covered from here, so a
        // book never quietly stops moving there.
        if (serverSends(tracker.id, book)) {
            val waited = System.currentTimeMillis() - book.timestamp * 1000 > 2 * 3_600_000L
            // What the tracker has. Not readable (a bot check, a page that changed) counts as behind:
            // it used to count as caught up, and the book then quietly stopped moving there.
            val state = if (tracker.readsProgress || book.status == ReadStatus.FINISHED) runCatching { tracker.state(session, link) }.getOrNull() else null
            val theirs = if (tracker.readsProgress) state?.percent else null
            // A finished book counts as behind until the tracker says Finished too (25 Dec: A Psalm for the
            // Wild-Built finished, Goodreads left at 99% and never marked; a finish was taken as always
            // covered by the server, which only sends progress there).
            val lagging = if (book.status == ReadStatus.FINISHED) state?.status != ReadStatus.FINISHED
                else theirs == null || theirs < book.percent
            if (!lagging) {
                // Said on the book, so it's never a silent nothing.
                val n = "Sent by your CrossPoint server (${tracker.name} has ${theirs ?: book.percent}%)"
                if (link.note != n) store.putLink(link.copy(note = n))
                return null
            }
            if (!waited) throw AwaitingConfirm() // kept queued: looked at again on the next syncs
            store.log(tracker.id, "${book.displayTitle}: your CrossPoint server hadn't sent " +
                (if (book.status == ReadStatus.FINISHED) "Finished" else "${book.percent}%") + " to ${tracker.name}" +
                (theirs?.let { " (it has $it%)" } ?: if (tracker.readsProgress) " (couldn't read what it has)" else "") + ", so Readync did")
        }

        val remote = tracker.state(session, link)
        // A jump still waiting to be confirmed goes out as where you were before it.
        // A finished book is at the end (100%), wherever the reader last stopped (99.4%: synced just before the end).
        val filePercent = Jumps.before(store.snapshot.extras[Jumps.key(book.document)]) ?: book.shownPercent
        // A web novel whose story has more chapters than your copy: how far through the whole story
        // you are (chapter 412 of 530), so the percentage doesn't jump about as chapters come out.
        val storyAt = WebProgress.of(store.snapshot.webNovels[book.document], filePercent)
        val percent = storyAt?.percent ?: filePercent
        val cp = book.status
        // An ongoing web novel read to its latest chapter is caught up, not finished.
        val ongoing = store.snapshot.webNovels[book.document]?.ongoing == true
        // "Read again" since this tracker was last updated: its Finished is moved back to Reading.
        val rereading = (store.snapshot.rereads[book.document] ?: 0L) * 1000 > link.updatedAt
        val target: ReadStatus = when {
            percent >= 98 && ongoing && cp != ReadStatus.FINISHED -> ReadStatus.READING
            percent >= 98 -> ReadStatus.FINISHED
            cp != null && cp in setOf(ReadStatus.FINISHED, ReadStatus.DNF, ReadStatus.PAUSED) -> cp
            else -> ReadStatus.READING
        }
        // On your Want to read list and not begun: nothing to say it's being read yet.
        if (cp == ReadStatus.TO_READ && target == ReadStatus.READING && book.percentage <= 0.0) {
            // Sent as Reading by mistake before 5.30 (28 Dec, a report: a dozen at once): put back, once, when the
            // tracker still has it just as it was sent.
            if (wronglyReading(link) && remote.status == ReadStatus.READING && (remote.percent ?: 0) <= 0 && ReadStatus.TO_READ in tracker.statuses) {
                tracker.setStatus(session, link, ReadStatus.TO_READ)
                store.putLink(link.copy(lastStatus = ReadStatus.TO_READ, lastPercent = null, note = null, updatedAt = System.currentTimeMillis()))
                store.log(tracker.id, "${book.displayTitle}: back to ${ReadStatus.TO_READ.label} (it had gone as Reading by mistake)")
                recordSent(tracker.id, book.document, SendEvent(at = System.currentTimeMillis(), other = "back to ${ReadStatus.TO_READ.label}"))
                return ReadStatus.TO_READ.label
            }
            return null
        }
        // Opened, not read (under 1%, a book tapped by mistake or looked into): trackers don't get it as
        // Reading yet. It goes once you pass 1%, or straight away when you set it to Reading yourself.
        if (target == ReadStatus.READING && book.percentage < 0.01 && book.manualAt == null && !rereading && !ManualBooks.isManual(book) &&
            remote.status != ReadStatus.READING && remote.status != ReadStatus.FINISHED && remote.status != ReadStatus.DNF
        ) return null
        val visibility = store.snapshot.service(tracker.id).visibility
        var did: String? = null
        var progressSent = false
        var alreadyThere = false
        // For the book's "what was sent" history.
        var carriedCount = 0
        val extras = ArrayList<String>()
        var note: String? = null
        var skipped = false
        // Finished there and not read again here: its read (and its days) are left alone.
        var leftAsIs = false
        // The start and finish days didn't go through: kept queued to try them again (see DatesRetry).
        var datesFailed = false

        try {
        when (target) {
            ReadStatus.READING -> {
                when (remote.status) {
                    ReadStatus.FINISHED, ReadStatus.DNF -> {
                        if (rereading) {
                            tracker.startReread(session, link)
                            did = "Reading again"
                            extras += "Reading again"
                        } else {
                            note = "Marked ${remote.status.label} on ${tracker.name}; left as is"
                            leftAsIs = true
                        }
                    }
                    ReadStatus.READING -> Unit
                    else -> {
                        tracker.setStatus(session, link, ReadStatus.READING)
                        did = "Reading"
                        extras += "Reading"
                    }
                }
                if (note == null) {
                    // Reading more than a day ago, sent only now: not posted where it'd look new (Goodreads, Fable).
                    val stale = tracker.progressFreshFor?.let { System.currentTimeMillis() / 1000 - book.timestamp > it } == true
                    if (stale && link.lastPercent != percent) store.log(tracker.id, "${book.displayTitle}: ${percent}% is over a day old, so not posted to ${tracker.name}")
                    val privateSkip = tracker.privacy == PrivacySupport.SKIP_PROGRESS && visibility == Visibility.PRIVATE
                    val skipProgress = privateSkip || !tracker.takesProgress || stale
                    // After the book got longer, a tracker further along is on the old length: bring it to the new one.
                    val grewSince = (store.snapshot.grewAt[book.document] ?: 0L) * 1000 > link.updatedAt
                    // "Move it back" chosen for this book: sent even though the tracker is further along.
                    val forcedBack = "${tracker.id}|${book.document}" in store.snapshot.moveBack
                    if (forcedBack) store.update { s -> s.copy(moveBack = s.moveBack - "${tracker.id}|${book.document}") }
                    // Set lower by you (or a jump back you chose to use) since this tracker was last updated.
                    val chosenBack = (store.snapshot.backAt[book.document] ?: 0L) * 1000 > link.updatedAt
                    // Trackers never go back on their own: further along there (read back), or further
                    // along in what this app last sent (trackers that can't be read back).
                    // Read back, but never below what this app itself last sent there on this read: a read-back
                    // that came back low or empty let 99% go out after 100% (StoryGraph journal, 12 Dec).
                    val there = if (tracker.readsProgress) listOfNotNull(remote.percent, link.lastPercent).maxOrNull()
                        else FurtherPlace.there(link.lastPercent, remote.percent.takeIf { tracker.seesFurther })
                    val behind = there != null && percent < there && !grewSince && !rereading && !forcedBack && !chosenBack
                    when {
                        // Said on the book (and once in the log), never a silent nothing: StoryGraph went
                        // a month without progress this way and nothing showed why.
                        privateSkip && !stale && tracker.takesProgress && there != percent ->
                            note = "Progress isn't sent to ${tracker.name} while “Who can see updates” is Only me (Sync › Trackers › ${tracker.name})"
                        skipProgress -> Unit
                        behind -> note = if (tracker.readsProgress || there != link.lastPercent) "${tracker.name} is further along ($there%)" else "${tracker.name} already has $there% from here; it isn't moved back"
                        // Already there: read back where possible, else what this app last sent.
                        // Already there (read back): recorded as what it has, so it shows like the others.
                        tracker.readsProgress && remote.percent == percent -> alreadyThere = true
                        !tracker.readsProgress && link.lastPercent == percent && remote.status == ReadStatus.READING -> Unit
                        // Sent last time with the answer lost on the way back (it may have gone through): looked
                        // at on the tracker first, and not sent a second time when it's there.
                        unsureLanded(tracker, session, link, book.document, percent) -> alreadyThere = true
                        else -> try {
                            // New highlights ride along in the same update where the tracker allows
                            // (StoryGraph: one journal entry, not a second "0 pages read" one).
                            val carry = if (tracker.progressCarriesHighlights) newHighlights(tracker, book.document) else emptyList()
                            val carried = carry.isNotEmpty() && tracker.pushProgressWithHighlights(session, link, percent, visibility, carry)
                            // Read on an earlier day (the reader offline, a held jump let go): dated that day where the tracker takes it.
                            val readDay = day(book.timestamp)
                            val earlier = readDay != null && readDay.isBefore(java.time.LocalDate.now())
                            if (!carried) {
                                if (earlier && tracker.datesProgress) tracker.pushProgressOn(session, link, percent, visibility, book.timestamp)
                                else tracker.pushProgress(session, link, percent, visibility)
                            }
                            progressSent = true
                            did = (did?.let { "$it, " } ?: "") + "$percent%" + (storyAt?.let { " (${it.line})" } ?: "") +
                                (if (earlier && tracker.datesProgress && !carried) ", dated $readDay" else "")
                            if (carried) {
                                store.update { s -> s.copy(sentClippings = s.sentClippings + carry.map { "${tracker.id}|${it.id}" }) }
                                stampSent(tracker.id, carry)
                                did += " with ${carry.size} highlight${if (carry.size == 1) "" else "s"}"
                                carriedCount = carry.size
                            }
                            unsure(tracker.id, book.document, null)
                        } catch (e: NetworkException) {
                            if (e.maybeSent) unsure(tracker.id, book.document, percent)
                            throw e
                        }
                    }
                }
            }
            ReadStatus.FINISHED, ReadStatus.DNF, ReadStatus.PAUSED -> {
                if (target !in tracker.statuses) {
                    note = "${tracker.name} has no ${target.label} status"
                } else if (remote.status != target) {
                    // Seekquel: the last days' reading goes first, so the finish isn't all its timeline shows for the day.
                    if (target == ReadStatus.FINISHED && tracker.id == io.github.prithirajn.readync.trackers.SeekquelTracker.id) {
                        runCatching { sendReadingTimeBeforeFinish(book, session) }.onFailure { if (it is io.github.prithirajn.readync.net.AuthException) throw it }
                    }
                    tracker.setStatus(session, link, target)
                    did = target.label
                    extras += target.label
                }
            }
            else -> Unit
        }
        } catch (e: SkipException) {
            // Something only the user can fix on the tracker: a note on the book, not an error.
            note = e.message
            skipped = true
        }

        // Read today, but not a whole percent: no progress went out, yet a tracker with a daily
        // streak (Fable) still hears that you read, so the streak isn't broken.
        if (target == ReadStatus.READING && note == null && !skipped && !progressSent && day(book.timestamp) == java.time.LocalDate.now()) {
            val streak = runCatching { tracker.readToday(session, link) }.getOrDefault(false)
            if (streak && did == null) did = "read today (streak)"
        }

        // Real start and finish days, where the tracker takes them, once per change.
        var datesSent = link.datesSent
        // Sent even when the progress was held back (the tracker further along, a status it lacks):
        // the days you read are true either way.
        if (tracker.takesDates && !skipped && !leftAsIs) {
            val finished = if (target == ReadStatus.FINISHED) day(book.finishedAt) else null
            // A start day goes once per read, on every tracker: never again partway through (a
            // changed or re-found start used to go out again mid-read, and on StoryGraph made a new
            // read). Again only after "Read again". Sent already = in what this tracker was sent, or
            // in the book's send history there (kept even when the link is redone).
            val startSentAt: Long? = link.datesSent?.substringBefore('|')?.takeIf { it.isNotBlank() }?.let { link.updatedAt.coerceAtLeast(1L) }
                ?: store.snapshot.sent[Link.key(tracker.id, book.document)]?.lastOrNull { it.other?.contains("started ") == true }?.at
            val rereadAt = (store.snapshot.rereads[book.document] ?: 0L) * 1000
            val startAllowed = startSentAt == null || rereadAt > startSentAt
            val started = day(book.startedAt)?.takeIf { startAllowed && (finished != null || tracker.takesStartAlone) }
            val key = "${started ?: link.datesSent?.substringBefore('|').orEmpty()}|${finished ?: ""}"
            if ((started != null || finished != null) && key != link.datesSent) {
                try {
                    // What was sent before (start|finish) tells a tracker which of its reads is this
                    // one; after "Read again" it belongs to the earlier read, so it isn't passed on.
                    val reread = rereadAt > 0 && (startSentAt == null || rereadAt > startSentAt)
                    tracker.setDates(session, if (reread) link.copy(datesSent = null) else link, started, finished)
                    datesSent = key
                    did = (did?.let { "$it, " } ?: "") + listOfNotNull(started?.let { "started $it" }, finished?.let { "finished $it" }).joinToString(", ")
                    extras += listOfNotNull(started?.let { "started $it" }, finished?.let { "finished $it" }).joinToString(", ")
                } catch (e: AuthException) {
                    throw e
                } catch (e: NetworkException) {
                    throw e
                } catch (e: Exception) {
                    // The dates are a nicety: noted on the book, and the update kept to try them again
                    // on the next syncs (a finished book may never change again to send them otherwise).
                    note = "Dates not set on ${tracker.name}: ${e.message}"
                    datesFailed = true
                }
            }
        }

        // Said once in the log too, not only on the book: a held-back update shouldn't look like nothing happened.
        if (note != null && note != link.note) store.log(tracker.id, "${book.displayTitle}: $note")
        if (alreadyThere && link.lastPercent != percent) store.log(tracker.id, "${book.displayTitle}: already at $percent% on ${tracker.name}")
        val updated = link.copy(
            // Only progress that actually went out counts as sent; a status change alone doesn't.
            lastPercent = if (progressSent || alreadyThere) percent else link.lastPercent,
            lastStatus = if (skipped) link.lastStatus else target,
            note = note,
            updatedAt = System.currentTimeMillis(),
            datesSent = datesSent,
        )
        store.putLink(updated)
        if (did != null) {
            store.log(tracker.id, "${book.displayTitle}: $did")
            recordSent(tracker.id, book.document, SendEvent(
                at = System.currentTimeMillis(),
                from = if (progressSent) link.lastPercent else null,
                to = if (progressSent) percent else null,
                pageCount = book.pageCount,
                highlights = carriedCount,
                other = extras.distinct().joinToString(", ").ifEmpty { null },
            ))
        }
        if (datesFailed) throw DatesRetry(did, note)
        return did
    }

    /** A book this app marked Reading at 0% on a tracker, with nothing read since. */
    internal fun wronglyReading(l: Link) = l.externalId != null && l.source != LinkSource.NONE && l.lastStatus == ReadStatus.READING && (l.lastPercent ?: 0) <= 0

    /** The update went through but its days didn't: kept queued a few syncs more to try the days again. */
    internal class DatesRetry(val did: String?, message: String?) : Exception(message)

    /** Whether the crosspoint-sync server sends [book] to [trackerId] itself (linked there too, and a CrossPoint book). */
    internal fun serverSends(trackerId: String, book: Book?): Boolean =
        book != null && book.origin == null && trackerId in store.snapshot.serverLinked

    /** A unix time as the local calendar day. */
    internal fun day(unix: Long?): java.time.LocalDate? =
        unix?.takeIf { it > 0 }?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }

    /**
     * Sends ratings and reviews from the finish flow to each tracker that takes them, once
     * per change. A tracker that refuses is noted and not retried until the review changes.
     */
    internal fun pushReviews(onlyDocument: String? = null): Int {
        if (!PostingDevice.isThis(store.snapshot)) return 0
        val s0 = store.snapshot
        val books = s0.books.values.filter { (it.rating != null || !it.reviewText.isNullOrBlank()) && !it.held && (onlyDocument == null || it.document == onlyDocument) }
        clearRatings()
        if (books.isEmpty()) return 0
        var sent = 0
        for (t in Trackers.all) {
            if (t.reviews == ReviewSupport.NONE) continue
            val svc = store.snapshot.service(t.id)
            if (!svc.linked || !svc.enabled || svc.needsReauth) continue
            if (onlyDocument == null && resting(t.id)) continue
            val session = Session(svc.credential).also { it.visibility = svc.visibility }
            // Understory's ratings went as stars until 5.23.1 (it counts half stars, 4★ = 8): each sent again once.
            if (t.id == "understory" && store.snapshot.extras["understory.halves"] == null) {
                store.update { s -> s.copy(links = s.links.mapValues { (_, l) -> if (l.service == t.id) l.copy(reviewSent = null) else l }, extras = s.extras + ("understory.halves" to "1")) }
            }
            try {
                for (b in books) {
                    if (io.github.prithirajn.readync.data.ownedByTracker(b, t.id)) continue
                    val link = store.snapshot.link(t.id, b.document) ?: continue
                    if (link.externalId == null || link.source == LinkSource.NONE || !link.confirmed) continue
                    val fp = reviewPrint(b)
                    // A refused one is tried again once a day (and right away when the review changes).
                    // ...and right away after an app update too, which may have fixed what was refused.
                    val failedToday = "x:$fp:${Shelves.day()}:${io.github.prithirajn.readync.BuildConfig.VERSION_CODE}"
                    // Text the key couldn't write: not tried again with the same key, at once with a new one.
                    val keyRefused = "k:$fp:${svc.credential.hashCode()}"
                    if (link.reviewSent == fp || link.reviewSent == failedToday || link.reviewSent == keyRefused) continue
                    // The rating came from Seekquel: it already has it.
                    if (t.id == SeekquelTracker.id && b.rating != null && store.snapshot.seekquelRatings[b.document] == b.rating) {
                        store.putLink(link.copy(reviewSent = fp)); continue
                    }
                    val text = if (t.reviews == ReviewSupport.RATING_AND_TEXT) (if (t.titlesReviews) b.reviewTitled else b.reviewText) else null
                    val alone = text != null && b.review.isNullOrBlank()
                    if (b.rating == null && text == null) continue
                    try {
                        // A one-liner alone is the whole review there: it never replaces one written on the tracker.
                        if (alone && !OneLinerPosts.ours(store.snapshot, link) && t.reviewThere(session, link) != "") {
                            if (b.rating != null) t.setReview(session, link, b.rating, null)
                            store.putLink(link.copy(reviewSent = fp))
                            store.log(t.id, "${b.displayTitle}: one-liner not sent; ${t.name} may have a review of yours, which it would replace")
                            continue
                        }
                        t.setReview(session, link, b.rating, text)
                        if (alone) OneLinerPosts.posted(store, link)
                        store.putLink(link.copy(reviewSent = fp))
                        if (t.id == SeekquelTracker.id) b.rating?.let { r -> store.update { s -> s.copy(seekquelRatings = s.seekquelRatings + (b.document to t.stepRating(r))) } }
                        store.log(t.id, "${b.displayTitle}: " + listOfNotNull(b.rating?.let { "rated ${stars(it)}" }, text?.let { "review sent" }).joinToString(", "))
                        recordSent(t.id, b.document, SendEvent(at = System.currentTimeMillis(),
                            other = listOfNotNull(b.rating?.let { "rated ${stars(t.stepRating(it))}" }, text?.let { "review" }).joinToString(", ")))
                        sent++
                    } catch (e: AuthException) {
                        throw e
                    } catch (e: NetworkException) {
                        throw e
                    } catch (e: SkipException) {
                        store.putLink(link.copy(note = e.message))
                    } catch (e: ReviewTextNotTaken) {
                        // Not a failure: the rating went, and the key can't write the text. Not retried with
                        // this key (no warning), said once in the log and on the book; a new key sends it.
                        store.putLink(link.copy(reviewSent = keyRefused, note = e.message))
                        if (e.ratingSent) {
                            val r = b.rating ?: 0.0
                            store.log(t.id, "${b.displayTitle}: rated ${stars(t.stepRating(r))}; ${e.message}")
                            recordSent(t.id, b.document, SendEvent(at = System.currentTimeMillis(), other = "rated ${stars(t.stepRating(r))}"))
                            sent++
                        } else store.log(t.id, "${b.displayTitle}: ${e.message}")
                    } catch (e: Exception) {
                        store.putLink(link.copy(reviewSent = failedToday))
                        store.log(t.id, "${b.displayTitle}: review not sent (${e.message})", error = true)
                    }
                    Thread.sleep(PAUSE_MS)
                }
            } catch (e: AuthException) {
                store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
            } catch (e: NetworkException) {
                // Offline: tried again next pass.
            } finally {
                if (session.changed) {
                    val credential = session.encode()
                    store.updateService(t.id) { it.copy(credential = credential) }
                }
            }
        }
        return sent
    }

    /** Ratings you took off a book here, taken off the trackers that allow it ([Tracker.clearsRatings]); each once. */
    internal fun clearRatings() {
        for ((k, v) in store.snapshot.extras.filterKeys { it.startsWith(FinishFlow.UNSENT) }) {
            val doc = k.removePrefix(FinishFlow.UNSENT)
            val left = v.split(',').filter { id ->
                val t = Trackers.byId(id) ?: return@filter false
                val svc = store.snapshot.service(id)
                val link = store.snapshot.link(id, doc)
                if (!svc.linked || !svc.enabled || link?.externalId == null || link.source == LinkSource.NONE || !link.confirmed || store.snapshot.books[doc]?.rating != null) return@filter false
                if (svc.needsReauth || resting(id)) return@filter true
                val session = Session(svc.credential).also { it.visibility = svc.visibility }
                try {
                    t.setReview(session, link, 0.0, null)
                    store.log(id, "${store.snapshot.books[doc]?.displayTitle}: rating removed")
                    false
                } catch (e: AuthException) { true } catch (e: NetworkException) { true } catch (e: Exception) {
                    store.log(id, "${store.snapshot.books[doc]?.displayTitle}: rating not removed (${e.message})", error = true)
                    false
                } finally { if (session.changed) store.updateService(id) { it.copy(credential = session.encode()) } }
            }
            store.update { it.copy(extras = if (left.isEmpty()) it.extras - k else it.extras + (k to left.joinToString(","))) }
        }
    }

    /** A first match not confirmed yet: its update waits. */
    internal class AwaitingConfirm : Exception("Waiting for you to confirm the match")

    /**
     * The book's match on [tracker] (found now if there's none), without sending the book there: for
     * one highlight sent by hand from a book that's held (from a tracker's history). The match isn't
     * confirmed; null when none is found.
     */
    fun matchOnly(tracker: Tracker, document: String): Link? {
        store.snapshot.link(tracker.id, document)?.takeIf { it.externalId != null && it.source != LinkSource.NONE }?.let { return it }
        val book = store.snapshot.books[document] ?: return null
        val svc = store.snapshot.service(tracker.id)
        if (!svc.linked) return null
        val session = Session(svc.credential).also { it.visibility = svc.visibility }
        return autoLink(tracker, session, book)?.takeIf { it.externalId != null && it.source != LinkSource.NONE }
    }

    /** Searches the tracker and links the book if there's one clear match. */
    internal fun autoLink(tracker: Tracker, session: Session, book: Book): Link? {
        // The tracker's own book (from its library or history) is never matched there.
        if (io.github.prithirajn.readync.data.ownedByTracker(book, tracker.id)) return null
        if (tracker.matchesByDocument) {
            // Seekquel finds the book itself from the title and author sent with it: with no author it
            // picks any book of that name (14 Dec: "Monsters" went to another Monsters). Waits for one.
            if (tracker.id == "seekquel" && book.author.isNullOrBlank() && book.isbn.isNullOrBlank()) {
                store.putLink(Link(tracker.id, book.document, null, title = book.title, note = "Needs an author to find the right book (Edit title & author)",
                    updatedAt = System.currentTimeMillis()))
                return null
            }
            // Seekquel knows the book by CrossPoint's own id; no search, nothing to pick.
            val link = Link(tracker.id, book.document, book.document, title = book.title, author = book.author,
                source = LinkSource.AUTO, updatedAt = System.currentTimeMillis())
            store.putLink(link)
            return link
        }
        val title = book.title
        if (title == null) {
            store.putLink(
                Link(tracker.id, book.document, null, note = "No title from CrossPoint; turn on Send Metadata",
                    updatedAt = System.currentTimeMillis())
            )
            return null
        }
        // The edition already on the user's shelves wins, before any search.
        val shelf = runCatching { tracker.shelfCandidates(session) }.getOrDefault(emptyList())
        val onShelf = Matcher.decide(title, book.author, shelf)
        // The same book however it's titled there ("Title [LitRPG, …]" vs "Title: tagline").
        val shelved = onShelf.best?.takeIf { onShelf.accepted }
            ?: shelf.filter { Matcher.sameBookStrict(title, book.author, it.title, it.author) }.singleOrNull()
        if (shelved != null) {
            val link = linkFor(tracker.id, book.document, shelved, LinkSource.AUTO)
            store.putLink(link)
            store.log(tracker.id, "${book.displayTitle}: matched to \"${shelved.title}\" on your shelf")
            return link
        }

        // Only if NOT already shelved: try ISBN-first matching if known from book, Kindle ASIN, or cross-tracker links
        val isbn = getKnownIsbn(book)
        if (isbn != null) {
            val isbnCandidates = runCatching { tracker.findByIsbn(session, isbn) }.getOrDefault(emptyList())
            if (isbnCandidates.isNotEmpty()) {
                // An ISBN hit still has to be the book: some searches answer an ISBN with anything.
                val bestIsbn = isbnHit(title, book.author, isbnCandidates)
                if (bestIsbn != null) {
                    val link = linkFor(tracker.id, book.document, bestIsbn, LinkSource.AUTO)
                    store.putLink(link)
                    store.log(tracker.id, "${book.displayTitle}: matched to \"${bestIsbn.title}\" by ISBN ($isbn)")
                    return link
                }
            }
        }

        // Cross-tracker title and author hint if another tracker already matched
        val crossHint = getCrossTrackerHint(book.document, tracker.id)
        // Web-novel tags ("[LitRPG, …]") get in the way of a search: try without them too.
        val author = Matcher.naturalAuthor(book.author)
        var results = tracker.search(session, title, author)
        if (results.isEmpty() && crossHint != null && crossHint.first != title) {
            results = tracker.search(session, crossHint.first, Matcher.naturalAuthor(crossHint.second) ?: author)
        }
        if (results.isEmpty() && Matcher.plainTitle(title) != title) results = tracker.search(session, Matcher.plainTitle(title), author)
        if (results.isEmpty()) results = tracker.search(session, Matcher.plainTitle(title).substringBefore(":").trim(), null)
        results = Matcher.forReading(results, book.format == "audiobook")
        val decision = Matcher.decide(title, book.author, results)
        val best = decision.best
        if (!decision.accepted || best == null) {
            store.putLink(
                Link(tracker.id, book.document, null, title = best?.title, author = best?.author,
                    note = "Needs a match", updatedAt = System.currentTimeMillis())
            )
            store.log(tracker.id, "${book.displayTitle}: no clear match, pick one in the app")
            suggestMatch(tracker, book, title, results)
            return null
        }
        val link = linkFor(tracker.id, book.document, best, LinkSource.AUTO)
        store.putLink(link)
        store.log(tracker.id, "${book.displayTitle}: matched to \"${best.title}\"")
        return link
    }

    /** Model answers asked for this run (each takes seconds on a phone). */
    @Volatile private var aiAsked = 0

    /**
     * The rules couldn't pick: the on-device model, when set up, is asked which listing is the
     * book, and its pick is shown on the book to accept or dismiss. Never matched on its own.
     */
    internal fun suggestMatch(tracker: Tracker, book: Book, title: String, results: List<RemoteBook>) {
        if (results.isEmpty() || !store.snapshot.settings.aiMatching || aiAsked >= AI_MATCHES_PER_RUN) return
        val key = Link.key(tracker.id, book.document)
        if (key in store.snapshot.aiSuggestions) return // already suggested, or dismissed
        val model = io.github.prithirajn.readync.ai.Ai.model() ?: return
        aiAsked++
        val pick = io.github.prithirajn.readync.ai.Assistant.pickMatch(model, title, book.author, results) ?: return
        store.update { s -> s.copy(aiSuggestions = s.aiSuggestions + (key to io.github.prithirajn.readync.data.AiSuggestion(pick.id, pick.title, pick.author, pick.uuid, pick.coverUrl))) }
        store.log(tracker.id, "${book.displayTitle}: the on-device AI suggests \"${pick.title}\"; accept it on the book")
    }

    internal fun getKnownIsbn(book: Book): String? {
        book.isbn?.takeIf { it.isNotBlank() }?.let { return it }
        val snap = store.snapshot
        for (l in snap.links.values) {
            if (l.document == book.document && l.externalId != null && l.source != LinkSource.NONE) {
                val isbnKey = l.libraryKeys.firstOrNull { it.startsWith("isbn:") }?.removePrefix("isbn:")
                if (isbnKey != null) return isbnKey
            }
        }
        if (book.origin == "kindle" || book.document.startsWith("kindle:")) {
            val asin = book.document.removePrefix("kindle:")
            if (asin.isNotEmpty()) {
                val resolved = runCatching { io.github.prithirajn.readync.source.OpenLibrary.isbnForAsin(asin, book.title, book.author) }.getOrNull()
                if (resolved != null) {
                    store.update { s ->
                        s.books[book.document]?.let { s.copy(books = s.books + (book.document to it.copy(isbn = resolved))) } ?: s
                    }
                    return resolved
                }
            }
        }
        return null
    }

    internal fun getCrossTrackerHint(document: String, currentTrackerId: String): Pair<String, String?>? {
        val snap = store.snapshot
        for (l in snap.links.values) {
            if (l.document == document && l.service != currentTrackerId && l.externalId != null && l.source != LinkSource.NONE) {
                if (l.title != null) return l.title to l.author
            }
        }
        return null
    }

    companion object {

        /** A comic read past its last known volume is looked up again after this many days (a new volume may be out). */
        const val COMIC_RECHECK_DAYS = 14L

        /** Where manga and comic volume books come from. */
        val MANGA_ORIGINS = setOf("mihon", "anilist", "myanimelist", "logged")

        /** The manga step's lookups stop after this long in one sync; what's left is looked up next time. */
        const val MANGA_BUDGET_MS = 60_000L

        /** Manga series read within this many days are kept in step from Mihon. */
        const val MANGA_ACTIVE_DAYS = 45L

        /** Series looked up on MangaDex in one sync, at most; one with no volumes is tried again after this many days. */
        const val MANGA_LOOKUPS_PER_RUN = 4
        const val MANGA_RETRY_DAYS = 7L

        /** Books looked for on the web novel sites in one sync, at most. */
        const val WEB_SEARCHES_PER_RUN = 3

        /** Web novel searches stop after this long in one sync. */
        const val WEB_SEARCH_BUDGET_MS = 45_000L

        /** A book not found on the web novel sites is looked for again after this many days. */
        const val WEB_SEARCH_DAYS = 30L

        /** Searches before this (1.12.2) may have been stopped by a bot check unseen, so they're redone. */
        const val WEB_SEARCH_SINCE = 1793371810L

        fun webSearchDue(s: Snapshot, document: String, now: Long = System.currentTimeMillis() / 1000): Boolean =
            s.webSearched[document]?.let { it < WEB_SEARCH_SINCE || now - it >= WEB_SEARCH_DAYS * DAY } ?: true

        /** True when every web novel site could be searched (none stopped the app or failed to answer). */
        fun webSearchComplete(): Boolean =
            io.github.prithirajn.readync.source.WebNovels.problems.keys.none { it in setOf("Royal Road", "AO3", "Scribble Hub", "Wattpad") }

        /** Libby books looked up for a page count in one sync, at most. */
        const val LIBBY_LOOKUPS_PER_RUN = 4

        const val OFFLINE_NOTE = "You were offline; everything catches up once you're back online"

        /** No connection at all: the name couldn't be looked up, or there's no route to the network. */
        /** For tests: whether the internet is reachable (default: find two well-known sites). */
        @Volatile var probe: (() -> Boolean)? = null

        fun isOffline(e: Throwable): Boolean {
            var t: Throwable? = e
            var depth = 0
            while (t != null && depth < 6) {
                if (t is java.net.UnknownHostException || t is java.net.NoRouteToHostException) return true
                val m = t.message.orEmpty()
                if ("Unable to resolve host" in m || "No address associated with hostname" in m || "Network is unreachable" in m) return true
                t = t.cause; depth++
            }
            return false
        }

        /** The ISBN search result that is this book by title (and author when both have one), or null. */
        internal fun isbnHit(title: String, author: String?, hits: List<RemoteBook>): RemoteBook? {
            if (hits.isEmpty()) return null
            val decision = Matcher.decide(title, author, hits, threshold = 0.5, needAuthor = false)
            decision.best?.takeIf { decision.accepted }?.let { return it }
            return hits.firstOrNull { Matcher.sameBook(title, author, it.title, it.author) || Matcher.score(title, author, it) >= 0.6 }
        }

        /**
         * Propagates a newly confirmed match to other linked trackers that currently need a match.
         * The other tracker's shelves are ALWAYS checked first to respect existing shelved editions.
         */
        fun propagateMatch(store: Store, document: String, fromTrackerId: String, matchedBook: RemoteBook) {
            val snap = store.snapshot
            val book = snap.books[document] ?: return
            val title = matchedBook.title.ifBlank { book.title ?: return }
            val author = matchedBook.author ?: book.author
            val isbn = book.isbn

            for (t in Trackers.all) {
                if (t.id == fromTrackerId) continue
                val svc = snap.service(t.id)
                if (!svc.linked || !svc.enabled || svc.needsReauth) continue
                val linkKey = Link.key(t.id, document)
                val currLink = snap.links[linkKey]
                if (currLink != null && currLink.source == LinkSource.NONE) continue
                if (currLink?.externalId != null) continue

                val session = Session(svc.credential)
                try {

                // PRIORITY 1: User's Shelf on tracker t ALWAYS WINS!
                val shelf = runCatching { t.shelfCandidates(session) }.getOrDefault(emptyList())
                val onShelf = Matcher.decide(title, author, shelf)
                val shelved = onShelf.best?.takeIf { onShelf.accepted }
                    ?: shelf.filter { Matcher.sameBookStrict(title, author, it.title, it.author) }.singleOrNull()
                if (shelved != null) {
                    store.putLink(linkFor(t.id, document, shelved, LinkSource.AUTO))
                    store.log(t.id, "${book.displayTitle}: matched to \"${shelved.title}\" on your shelf")
                    queue(store, t.id, listOf(document))
                    continue
                }

                // PRIORITY 2: ISBN match on tracker t
                if (isbn != null) {
                    val isbnHits = runCatching { t.findByIsbn(session, isbn) }.getOrDefault(emptyList())
                    val bestIsbn = isbnHit(title, author, isbnHits)
                    if (bestIsbn != null) {
                        store.putLink(linkFor(t.id, document, bestIsbn, LinkSource.AUTO))
                        store.log(t.id, "${book.displayTitle}: matched to \"${bestIsbn.title}\" via ISBN from ${Trackers.byId(fromTrackerId)?.name ?: fromTrackerId}")
                        queue(store, t.id, listOf(document))
                        continue
                    }
                }

                // PRIORITY 3: Search with verified title and author from matchedBook
                val results = runCatching { t.search(session, title, Matcher.naturalAuthor(author)) }.getOrDefault(emptyList())
                val decision = Matcher.decide(title, author, Matcher.forReading(results, book.format == "audiobook"))
                if (decision.accepted && decision.best != null) {
                    store.putLink(linkFor(t.id, document, decision.best, LinkSource.AUTO))
                    store.log(t.id, "${book.displayTitle}: auto-matched to \"${decision.best.title}\" from ${Trackers.byId(fromTrackerId)?.name ?: fromTrackerId}")
                    queue(store, t.id, listOf(document))
                }
                } finally {
                    // A sign-in the tracker renewed on the way is kept (else the old one is used again).
                    keepSession(store, t.id, session)
                }
            }
        }
        /**
         * Whether a lower percentage in [c] means the book got longer rather than that you went
         * back: you're in the same chapter or a later one than at the last position before it
         * (chapters keep their numbers when new ones are added at the end).
         */
        internal fun grewLonger(points: List<io.github.prithirajn.readync.data.PositionPoint>, was: Double, c: Change): Boolean {
            if (was - c.percentage < 0.01) return false
            val spine = c.spine ?: return false
            val prev = points.filter { it.timestamp < c.timestamp && it.spine != null }.maxByOrNull { it.timestamp } ?: return false
            val drop = prev.percentage - c.percentage
            // A later chapter, or the same one with a fall bigger than paging back inside it.
            return (spine > prev.spine!! && drop >= 0.01) || (spine == prev.spine && drop >= 0.02)
        }

        const val DEVICE_ID = "tracker-sync-android"
        /** EPUBs read from a WebDAV books folder per sync (each once; the rest follow on later syncs). */
        const val DAV_BOOKS_PER_SYNC = 15
        /** When the KOReader plugin's storage was last looked through for its folders, and how often (11 Dec). */
        const val KOHL_LOOKED = "koHl.lookedAt"
        const val KOHL_LOOK_EVERY_S = 6 * 3600L
        /** Notes about KOReader places already put in the log. */
        const val KOHL_SAID = "koHl.said"
        /** EPUBs in KOReader's folder on this phone looked inside for a web novel's story link, per sync. */
        const val STORY_LOOKS_PER_SYNC = 10
        internal const val SENT_KEEP = 15
        const val DAY = 86_400L
        /** How often a web novel's chapter feed is read, and how many feeds and story pages per sync. */
        const val FEED_EVERY_S = 3 * 3600L
        const val FEEDS_PER_SYNC = 20
        const val SERIAL_PAGES_PER_SYNC = 8
        const val PUBLISHED_PER_SYNC = 3
        /** Unsure matches the on-device model is asked about per sync. */
        const val AI_MATCHES_PER_RUN = 5
        /** A description search that found nothing is tried again after this many days. */
        const val DETAILS_RETRY_DAYS = 3L
        /** When the description sources last grew (unix seconds): books looked up before then are looked up again. */
        const val DETAILS_SOURCES_SINCE = 1_793_290_000L
        /** Kindle (Amazon) is checked at most this often by the regular sync. */
        const val KINDLE_EVERY_MS = 3 * 3_600_000L
        const val RECENT_DAYS = 7L
        /** Trackers resting after being busy (id -> until, ms), and how many times in a row. Kept while the app runs. */
        internal val busyUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
        internal val busyStrikes = java.util.concurrent.ConcurrentHashMap<String, Int>()
        const val MAX_AGE_DAYS = 28L
        /** Tries at a book's start and finish days that a tracker didn't take, before they're left. */
        const val DATE_TRIES = 3
        const val MAX_TRIES = 5
        const val PAUSE_MS = 700L
        /** Trackers with an API for this (the rest are posted to the way you would by hand). */
        val API_TRACKERS = setOf("hardcover", "seekquel")
        /** Highlights posted by hand at most this many per book per sync; the rest follow next time. */
        const val BY_HAND_PER_RUN = 4
        /** The pause between them: a few seconds, never the same twice (tests set it to nothing). */
        @Volatile internal var BY_HAND_GAP_MS = 4_000L
        @Volatile internal var BY_HAND_JITTER_MS = 5_000L

        internal const val KEY_LOOKUPS_PER_RUN = 25

        /** Books whose place is asked of each reading app per sync (Readwise allows 20 requests a minute). */
        internal const val POSITIONS_PER_SYNC = 12

        /** A highlight with your edit applied, if you made one. */
        fun edited(c: io.github.prithirajn.readync.source.Clipping, edits: Map<String, io.github.prithirajn.readync.data.ClipEdit>) =
            edits[c.id]?.let { c.copy(text = it.text, note = it.note) } ?: c

        /** What was sent for a book's rating and review, to send each change once. */
        fun reviewPrint(b: Book): String = "${b.rating ?: ""}|${(b.review ?: "").trim().hashCode()}" + (b.oneLiner?.trim()?.ifEmpty { null }?.let { "|" + it.hashCode() } ?: "")

        fun stars(r: Double): String = (if (r % 1.0 == 0.0) r.toInt().toString() else r.toString()) + "\u2605"

        /** KOSync checks per pass: every book in progress (up to this many), plus a few others in turn. */
        internal const val KOSYNC_ACTIVE = 40
        internal const val KOSYNC_ROTATE = 10

        /** What comes in from a source's library. Want to Read doesn't. */
        internal val IMPORTED_STATUSES = setOf(ReadStatus.READING, ReadStatus.PAUSED, ReadStatus.FINISHED, ReadStatus.DNF)

        /**
         * The user picked a held book: send it to every linked tracker from now on.
         * "Don't sync" choices made for single trackers stay.
         */
        fun release(store: Store, document: String) {
            store.update { s ->
                val b = s.books[document] ?: return@update s
                s.copy(books = s.books + (document to b.copy(held = false)))
            }
            val origin = store.snapshot.books[document]?.origin
            for (svc in store.snapshot.services.values.filter { it.linked && it.enabled && it.id != origin }) {
                queue(store, svc.id, listOf(document))
            }
        }

        /** Score at which a source's book is taken to be one already on CrossPoint. */
        internal const val SAME_BOOK = 0.8
        internal const val SLOW_NET_TIMEOUTS = 3

        fun importedDocument(source: String, id: String) = "$source:$id"

        /** Where a source's left-out books (from the preview) are kept: ids, one per line. */
        fun skipKey(source: String) = "importSkip.$source"

        /** Where a source's last check is summed up ("what came in"): JSON at, listed, added, moved, left, hl. */
        fun summaryKey(source: String) = "importSum.$source"

        /** Removes every book brought in from [source], with its links and queued updates. */
        fun forgetImported(store: Store, source: String) = store.update { s ->
            val docs = s.books.values.filter { it.origin == source }.map { it.document }.toSet()
            if (docs.isEmpty()) return@update s
            s.copy(
                books = s.books - docs,
                links = s.links.filterValues { it.document !in docs },
                pending = s.pending.filterValues { it.document !in docs },
            )
        }
        internal val lock = ReentrantLock()
        /** A sync is waiting for the extras to finish: they stop after the one they're on. */
        @Volatile internal var syncWanted = false

        /** How long the extras may run in one go (a background job gets ten minutes in all). */
        const val EXTRAS_BUDGET_MS = 6 * 60_000L

        /** Times a tracker may refuse one highlight before it's left out. */
        internal const val CLIP_TRIES = 3

        /** A highlight longer than this is tried again cut to it when a tracker refuses it whole. */
        internal const val LONG_CLIP = 1000

        internal const val COVER_LOOKUPS_PER_RUN = 10
        /** Past books looked up per sync (genres and moods, then page counts and covers), and the time allowed. */
        internal const val PAST_BOOKS_PER_RUN = 8
        internal const val PAST_BOOKS_BUDGET_MS = 60_000L

        /** Books whose cover was already looked up while the app has been running. */
        internal val coverTried: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

        /**
         * Fills a book's description: crosspoint-sync's (from Hardcover, or set by hand on the
         * server) first, then Open Library's. Runs once per book; blocking.
         */
        /** Whether [book]'s description is worth looking for now: never looked, or looked and found none a while ago. */
        /** Facts are looked up again after this long (and a lookup that found nothing, after a day). */
        const val FACTS_DAYS = 30L

        /** When the free sources joined (11 Dec 2026, unix seconds): facts looked up before then are asked once more. */
        const val PUBLIC_FACTS_FROM = 1_796_947_200L

        /** The sites facts come from, in the order they're preferred. */
        internal val FACT_SOURCES = listOf("hardcover", "storygraph", "seekquel")

        fun needsFacts(s: Snapshot, document: String, now: Long = System.currentTimeMillis() / 1000): Boolean {
            // Open Library and Google Books need no account (11 Dec), so every book is looked up, linked or not.
            if (s.books[document]?.title == null) return false
            val f = s.facts[document] ?: return true
            if (f.version < io.github.prithirajn.readync.data.BookFacts.VERSION) return true
            // A linked source that gave nothing last time is asked again after a couple of days.
            val missing = FACT_SOURCES.any { id -> s.service(id).let { it.linked && !it.needsReauth } && f.sources.none { src -> src.equals(Trackers.byId(id)?.name ?: id, true) } }
            if (missing && now - f.at >= 2 * DAY) return true
            // Looked up before the free sources were asked: once more, for its year, ratings and genres.
            val publicGap = (f.year == null || f.ratingsCount == null || f.genres.isEmpty()) &&
                f.sources.none { it == io.github.prithirajn.readync.source.PublicFacts.OPEN_LIBRARY || it == io.github.prithirajn.readync.source.PublicFacts.GOOGLE_BOOKS }
            if (publicGap && now - f.at >= (if (f.at < PUBLIC_FACTS_FROM) 0L else 7 * DAY)) return true
            return now - f.at >= (if (f.isEmpty) 1L else FACTS_DAYS) * DAY
        }

        /**
         * Asks each linked site (Hardcover, StoryGraph, Seekquel) what readers say about a book,
         * and keeps them combined: series, ratings, pace, moods, genres, tropes, content warnings.
         */
        fun loadFacts(store: Store, document: String) {
            if (!needsFacts(store.snapshot, document)) return
            val book = store.snapshot.books[document] ?: return
            val title = book.title ?: return
            val now = System.currentTimeMillis() / 1000
            val parts = FACT_SOURCES.mapNotNull { id ->
                val svc = store.snapshot.service(id)
                if (!svc.linked || svc.needsReauth) return@mapNotNull null
                val link = store.snapshot.link(id, document)?.takeIf { it.source != LinkSource.NONE }
                val session = Session(svc.credential)
                try { runCatching {
                    when (id) {
                        "hardcover" -> io.github.prithirajn.readync.trackers.HardcoverTracker.facts(session, link, title, book.author, now)
                        "storygraph" -> io.github.prithirajn.readync.trackers.StoryGraphTracker.facts(session, link, title, book.author, now)
                        else -> io.github.prithirajn.readync.trackers.SeekquelTracker.facts(session, link, title, book.author, now).also { f ->
                            // A book Seekquel keeps no tags for (common for comic issues and new books): one short
                            // note per book, not the technical details, and nothing for comics and manga.
                            if (f == null && !book.isMangaOrComic && io.github.prithirajn.readync.trackers.SeekquelTracker.factsWhy != null) {
                                val note = "Seekquel has no genres or moods for \u201C${book.displayTitle}\u201D yet"
                                if (store.snapshot.log.none { it.message == note }) store.log("seekquel", note)
                            }
                        }
                    }
                }.getOrNull() } finally { keepSession(store, id, session) }
            }
            // What the linked sites didn't give (or everything, with none linked): from Open Library and Google Books.
            val f = runCatching { io.github.prithirajn.readync.source.PublicFacts.fill(Facts.merge(parts, now), title, book.author, book.isbn) }
                .getOrElse { Facts.merge(parts, now) }.copy(at = now)
            // What ISFDB said is asked on its own (loadIsfdb), so it's kept as it was.
            store.update { s -> s.copy(facts = s.facts + (document to f.copy(isfdb = s.facts[document]?.isfdb))) }
            runCatching { adoptTrackerNames(store) }
        }

        /**
         * ISFDB's series and awards for a book with an ISBN (15 Dec). Asked only when the book's page
         * opens, never for the whole library in the background, since ISFDB asks to be read slowly.
         */
        fun loadIsfdb(store: Store, document: String) {
            val book = store.snapshot.books[document] ?: return
            if (book.isMangaOrComic) return
            val isbn = book.isbn?.takeIf { it.isNotBlank() } ?: return
            val now = System.currentTimeMillis() / 1000
            if (!io.github.prithirajn.readync.source.Isfdb.needs(store.snapshot.facts[document]?.isfdb, now)) return
            val found = io.github.prithirajn.readync.source.Isfdb.lookup(isbn, now) ?: return
            store.update { s ->
                val f = s.facts[document] ?: io.github.prithirajn.readync.data.BookFacts()
                s.copy(facts = s.facts + (document to f.copy(isfdb = found)))
            }
        }

        /**
         * Manga and comic volumes take the trackers' own names: the title a tracker matched it to
         * ("Something is Killing the Children, Vol. 1"), else the series name the trackers give
         * ("Something is Killing the Children") with its volume number. The series you log is
         * renamed the same way, so its later volumes come in under that name. A title you edited
         * yourself (anything not in the app's own "Series, Vol. N" or "Series #N" form) is left alone.
         */
        /**
         * Matches the app made on its own whose author plainly isn't the book's are let go and looked
         * for again under the title-and-author rule (an earlier rule let a matching title through
         * alone). One you picked yourself is never touched.
         */
        fun recheckMatches(store: Store) {
            val wrong = store.snapshot.let { s ->
                s.links.values.filter { l ->
                    l.source == LinkSource.AUTO && l.externalId != null &&
                        Trackers.byId(l.service)?.matchesByDocument != true &&
                        Matcher.authorsAgree(s.books[l.document]?.author, l.author) == false
                }
            }
            if (wrong.isEmpty()) return
            store.update { s -> s.copy(links = s.links - wrong.map { Link.key(it.service, it.document) }.toSet()) }
            for (l in wrong) {
                val b = store.snapshot.books[l.document]
                store.log(l.service, "${b?.displayTitle ?: l.document}: \u201C${l.title}\u201D by ${l.author} isn't by ${b?.author}; looking for it again")
                queue(store, l.service, listOf(l.document))
            }
        }

        fun adoptTrackerNames(store: Store) {
            val renamed = HashSet<String>()
            adoptNames(store, renamed)
            // Trackers that couldn't find the book under its old name or with no author try again.
            if (renamed.isNotEmpty()) {
                store.update { s -> s.copy(links = s.links.filterValues { !(it.document in renamed && it.externalId == null && it.source == LinkSource.AUTO) }) }
                val snap = store.snapshot
                for (tr in Trackers.all) if (snap.service(tr.id).let { it.linked && it.enabled }) queue(store, tr.id, renamed.filter { d -> snap.link(tr.id, d)?.externalId == null })
            }
        }

        private fun adoptNames(store: Store, renamed: MutableSet<String>) = store.update { s ->
            val books = s.books.toMutableMap()
            val logged = s.logged.toMutableMap()
            val comicMaps = s.comicMaps.toMutableMap()
            val mangaMaps = s.mangaMaps.toMutableMap()
            var changed = false
            for (b0 in s.books.values) {
                if (!b0.isMangaOrComic) continue
                var b = b0
                val trackerNames = Trackers.all.asSequence().mapNotNull { t -> s.link(t.id, b.document) }.filter { it.externalId != null }.toList()
                // No author from the source (Mihon often has none): the one the trackers matched it to give.
                if (b.author.isNullOrBlank()) trackerNames.firstNotNullOfOrNull { it.author?.trim()?.takeIf { a -> a.isNotEmpty() } }?.let { a ->
                    b = b.copy(author = a); books[b.document] = b; changed = true; renamed += b.document
                }
                val title = b.title ?: continue
                // A whole book still under the source's own name ("MONSTERS (2021)"): the plain name,
                // or the trackers' when it's the same book.
                if (b.origin in MANGA_ORIGINS && !title.contains(", Vol. ") && !Regex("""\s#\d""").containsMatchIn(title) && MangaSources.looksRaw(title)) {
                    val base0 = Matcher.baseTitle(MangaSources.seriesTitleOf(title))
                    val theirs = trackerNames.mapNotNull { it.title?.trim() }.firstOrNull { t -> Matcher.baseTitle(MangaSources.seriesTitleOf(t)) == base0 && !MangaSources.looksRaw(t) }
                    val clean = theirs?.let { MangaSources.seriesTitleOf(it) } ?: MangaSources.seriesTitleOf(title)
                    if (clean.isNotBlank() && clean != title) { b = b.copy(title = clean); books[b.document] = b; changed = true; renamed += b.document }
                    continue
                }
                val ours = Regex("""(?i)^(.*?)(?:, Vol\. |\s#)(\d+(?:\.\d+)?)$""").find(title) ?: continue
                val series = ours.groupValues[1]
                val number = ours.groupValues[2]
                val issue = !title.contains(", Vol. ")
                val base = Matcher.baseTitle(series)
                // A tracker's title for this very book: same series, same number, a volume (not a single issue) for a volume.
                val linked = Trackers.all.asSequence().mapNotNull { t -> s.link(t.id, b.document) }
                    .filter { it.externalId != null && !it.title.isNullOrBlank() }
                    .mapNotNull { it.title }
                    .firstOrNull { t ->
                        Matcher.baseTitle(MangaSources.seriesTitleOf(t)) == base && Matcher.volume(t) == number &&
                            (issue || !Matcher.isSingleIssue(t))
                    }
                val factsSeries = s.facts[b.document]?.series?.trim()?.takeIf { Matcher.baseTitle(MangaSources.seriesTitleOf(it)) == base }
                    ?.let { MangaSources.seriesTitleOf(it) }
                val seriesName = linked?.let { MangaSources.seriesTitleOf(it) } ?: factsSeries ?: continue
                val newTitle = linked ?: if (issue) "$seriesName #$number" else MangaVolumes.title(seriesName, number)
                if (newTitle != title) { books[b.document] = b.copy(title = newTitle); changed = true }
                // The series' own name, for its later volumes.
                if (seriesName != series) {
                    for ((k, l) in s.logged) if (Matcher.baseTitle(l.title) == base && l.title != seriesName) { logged[k] = l.copy(title = seriesName); changed = true }
                    for ((k, m) in s.comicMaps) if (Matcher.baseTitle(m.title) == base && m.title != seriesName) { comicMaps[k] = m.copy(title = seriesName); changed = true }
                    for ((k, m) in s.mangaMaps) if (Matcher.baseTitle(m.title) == base && m.title != seriesName) { mangaMaps[k] = m.copy(title = seriesName); changed = true }
                }
            }
            if (changed) s.copy(books = books, logged = logged, comicMaps = comicMaps, mangaMaps = mangaMaps) else s
        }

        fun needsDetails(s: Snapshot, book: Book): Boolean {
            if (!book.detailsFetched) return true
            // Looked before this app had all of today's sources (Hardcover, Goodreads, Seekquel's
            // catalogue, Royal Road search): looked again now rather than after the usual wait.
            val tried0 = s.detailsTried[book.document]
            if (book.description == null && (tried0 == null || tried0 < DETAILS_SOURCES_SINCE)) return true
            // A Kindle book also needs its print page count (from Goodreads), for pages and highlight pages.
            val kindleNoPages = book.pageCount == null && (book.origin == "kindle" || book.document.startsWith("kindle:"))
            if (book.description != null && !kindleNoPages) return false
            val tried = s.detailsTried[book.document] ?: return true
            return System.currentTimeMillis() / 1000 - tried >= DETAILS_RETRY_DAYS * DAY
        }

        /**
         * Finds a book's description and cover, from wherever it is likely to be: crosspoint-sync
         * (CrossPoint's own books), the web novel's own page, Goodreads (first, for Kindle books),
         * Seekquel (your shelf, else its catalogue), Hardcover, Goodreads, Google Books, Open Library,
         * then KalpaDB (Indian books). Books from Kindle, Seekquel, Goodreads and physical books get
         * the same search as CrossPoint's. A search that finds nothing is tried again after a few days.
         */
        fun loadDetails(store: Store, document: String, force: Boolean = false) {
            val book = store.snapshot.books[document] ?: return
            if (!force && !needsDetails(store.snapshot, book)) return
            // Every source asked, for "No description found (looked in …)".
            val asked = ArrayList<String>()
            val account = store.snapshot.account
            val client = account?.let { CrossPointClient(it) }
            val onServer = book.origin == null && client != null
            var description: String? = null
            var source: String? = null
            if (onServer) asked += "crosspoint-sync"
            if (onServer) runCatching { client.about(document) }.getOrNull()?.let { (text, manual) ->
                description = text
                source = if (manual) "you" else "Hardcover"
            }
            val title = book.title
            var cover = book.coverUrl
            if (cover == null && onServer) {
                cover = runCatching { client.cover(document) }.getOrNull()
            }

            // A web novel: its own page.
            if (description == null) store.snapshot.webNovels[document]?.url?.let { url ->
                asked += store.snapshot.webNovels[document]?.site ?: "the story's page"
                runCatching { io.github.prithirajn.readync.source.WebNovels.fetch(url) }.getOrNull()?.let { w ->
                    w.description?.let { description = it; source = w.web?.site ?: "the story's page" }
                    if (cover == null) cover = w.coverUrl
                }
            }

            // Goodreads: Amazon's own catalogue for Kindle books (found by the ASIN), and any book
            // matched there. Also the book's print page count and ISBN when this app has none.
            var pages: Int? = null
            var isbn: String? = null
            val asin = book.document.takeIf { it.startsWith("kindle:") }?.removePrefix("kindle:")
                ?: book.aliases.firstOrNull { it.startsWith("kindle:") }?.removePrefix("kindle:")
            val isKindle = asin != null || book.origin == "kindle"
            fun fromGoodreads() {
                if (description != null && cover != null && book.pageCount != null) return
                val grSvc = store.snapshot.service("goodreads")
                val session = Session(if (grSvc.linked && !grSvc.needsReauth) grSvc.credential else null)
                val gr = io.github.prithirajn.readync.trackers.GoodreadsTracker
                asked += "Goodreads"
                runCatching {
                    val id = store.snapshot.link("goodreads", document)?.externalId
                        ?: asin?.let { gr.bookIdForAsin(session, it) }
                        ?: return@runCatching
                    val g = gr.bookDetails(session, id) ?: return@runCatching
                    // The page must be this book.
                    if (title != null && !Matcher.sameBook(title, book.author, g.title, book.author) && Matcher.score(title, null, RemoteBook("", g.title, null)) < 0.6) return@runCatching
                    if (description == null && g.description != null) { description = g.description; source = "Goodreads" }
                    if (cover == null) cover = g.coverUrl
                    pages = g.pages
                    isbn = g.isbn13 ?: g.isbn10
                }
                if (session.changed && grSvc.linked) store.updateService("goodreads") { it.copy(credential = session.encode()) }
            }
            if (isKindle) fromGoodreads()

            // Seekquel (your main tracker).
            val sqSvc = store.snapshot.service("seekquel")
            if (sqSvc.linked && !sqSvc.needsReauth && title != null && (description == null || cover == null)) {
                asked += "Seekquel"
                val session = Session(sqSvc.credential)
                try { runCatching {
                    val link = store.snapshot.link("seekquel", document)
                    val sq = SeekquelTracker.details(session, link, title, book.author)
                    if (sq != null) {
                        if (description == null && sq.description != null) {
                            description = sq.description
                            source = "Seekquel"
                        }
                        if (cover == null && sq.coverUrl != null) {
                            cover = sq.coverUrl
                        }
                    }
                } } finally { keepSession(store, "seekquel", session) }
            }

            // Hardcover: the book it's matched to there, else a clear match from its search.
            val hcSvc = store.snapshot.service("hardcover")
            if (hcSvc.linked && !hcSvc.needsReauth && title != null && (description == null || cover == null)) {
                asked += "Hardcover"
                val session = Session(hcSvc.credential)
                try { runCatching {
                    val link = store.snapshot.link("hardcover", document)?.takeIf { it.source != LinkSource.NONE }
                    io.github.prithirajn.readync.trackers.HardcoverTracker.details(session, link, title, book.author)?.let { hc ->
                        if (description == null && hc.description != null) { description = hc.description; source = "Hardcover" }
                        if (cover == null) cover = hc.coverUrl
                        if (pages == null) pages = hc.pages
                    }
                } } finally { keepSession(store, "hardcover", session) }
            }

            if (!isKindle && store.snapshot.link("goodreads", document)?.externalId != null) fromGoodreads()

            // Google Books (by ISBN when known, else by title and author: often the fullest description).
            if (description == null && title != null) {
                asked += "Google Books"
                runCatching { io.github.prithirajn.readync.source.BookInfo.description(title, book.author, book.isbn ?: isbn) }.getOrNull()
                    ?.let { description = it; source = "Google Books" }
            }
            // Open Library.
            if (description == null && title != null) {
                asked += "Open Library"
                OpenLibrary.description(title, book.author)?.let { description = it; source = "Open Library" }
            }
            // A web novel not linked to its page yet (Royal Road, AO3): found by title and author.
            var webFound: io.github.prithirajn.readync.data.WebNovel? = null
            if (title != null && store.snapshot.webNovels[document] == null && book.isbn == null && webSearchDue(store.snapshot, document)) {
                if (description == null) { asked += "Royal Road"; asked += "AO3"; asked += "Scribble Hub"; asked += "Wattpad" }
                runCatching { io.github.prithirajn.readync.source.WebNovels.search(title, book.author) }.getOrNull()?.let { w ->
                    if (description == null) w.description?.let { description = it; source = w.web?.site ?: "the story's page" }
                    if (cover == null) cover = w.coverUrl
                    webFound = w.web?.copy(found = true)
                }
                // A search a site blocked doesn't count: it's tried again next time.
                if (webFound != null || webSearchComplete()) store.update { s -> s.copy(webSearched = s.webSearched + (document to System.currentTimeMillis() / 1000)) }
            }
            // KalpaDB, for a book in an Indian language.
            if (description == null && title != null && io.github.prithirajn.readync.source.KalpaDB.isIndic(title)) {
                asked += "KalpaDB"
                runCatching { io.github.prithirajn.readync.source.KalpaDB.search(title, book.author, book.isbn) }.getOrNull()?.let { k ->
                    k.description?.let { description = it; source = "KalpaDB" }
                    if (cover == null) cover = k.coverUrl
                }
            }
            if (cover == null && title != null) {
                cover = OpenLibrary.cover(title, book.author)
                    ?: io.github.prithirajn.readync.source.GoodreadsCover.find(title, book.author, document)
            }
            val d = description
            val src = source
            val c = cover
            val pg = pages
            val ib = isbn
            val wf = webFound
            val looked = asked.distinct().joinToString(", ")
            store.update { s ->
                val b = s.books[document] ?: return@update s
                s.copy(
                    webNovels = if (wf != null && document !in s.webNovels) s.webNovels + (document to wf) else s.webNovels,
                    detailsLooked = if (d == null) s.detailsLooked + (document to looked) else s.detailsLooked - document,
                    books = s.books + (document to b.copy(
                        description = d ?: b.description, descriptionSource = if (d != null) src else b.descriptionSource, coverUrl = c, detailsFetched = true,
                        // Filled only where this app has none (a CrossPoint book keeps crosspoint-sync's).
                        pageCount = b.pageCount ?: pg, isbn = b.isbn ?: ib,
                    )),
                    detailsTried = if ((d == null && b.description == null) || ((b.pageCount ?: pg) == null && (b.origin == "kindle" || document.startsWith("kindle:"))))
                        s.detailsTried + (document to System.currentTimeMillis() / 1000) else s.detailsTried - document,
                )
            }
        }

        /** Keeps a sign-in a tracker renewed during a lookup (a refreshed token), so the old one isn't used again. */
        internal fun keepSession(store: Store, service: String, session: Session) {
            if (!session.changed) return
            val credential = runCatching { session.encode() }.getOrNull() ?: return
            store.updateService(service) { if (it.linked) it.copy(credential = credential) else it }
        }

        fun linkFor(service: String, document: String, book: RemoteBook, source: LinkSource) = Link(
            service = service,
            document = document,
            externalId = book.id,
            externalUuid = book.uuid,
            title = book.title,
            author = book.author,
            source = source,
            // A match the app found waits for you to confirm it; one you picked is confirmed.
            confirmed = source != LinkSource.AUTO,
            updatedAt = System.currentTimeMillis(),
        )

        /** Queues books for a tracker: the given ones, or every book read in the last week. */
        fun queue(store: Store, service: String, documents: Collection<String>? = null): Snapshot = store.update { s ->
            val now = System.currentTimeMillis()
            val docs = documents ?: s.books.values
                .filter { now / 1000 - it.timestamp <= RECENT_DAYS * DAY }
                .map { it.document }
            val pending = HashMap(s.pending)
            for (d in docs) {
                if (s.link(service, d)?.source == LinkSource.NONE) continue
                if (s.books[d]?.origin == service) continue
                if (s.books[d]?.held == true) continue
                pending[Link.key(service, d)] = Pending(service, d, now)
            }
            s.copy(pending = pending)
        }
    }
}
