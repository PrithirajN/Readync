package io.github.prithirajn.readync.sync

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

/**
 * One sync pass: read what changed on crosspoint-sync, then bring each linked tracker up to
 * date. Blocking; call it off the main thread. Rules follow ShelfSync's sync engine:
 * only move forward, never overwrite a finished/DNF book, and respect each tracker's privacy.
 */
class SyncEngine(private val store: Store) {

    init {
        // Every source's changes pass each book's main-source check on their way into the store.
        Store.gate = { before, after -> Primary.gate(before, after) }
        // The exact place in a CrossPoint book, from crosspoint-sync's KOSync side (for Readest and
        // other KOSync servers, which need KOReader's own place string, not just a percentage).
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
    private val byHandSent = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Set when a request failed because the phone had no connection (not because a service was down). */
    @Volatile private var offlineThisRun = false

    /**
     * A request that couldn't get through: logged as a problem, unless the phone itself was
     * offline (no DNS, no route), when the whole sync is marked offline instead.
     */
    private fun netFail(service: String?, message: String, e: Throwable) {
        when {
            !isOffline(e) -> store.log(service, message, error = true)
            reallyOffline() -> offlineThisRun = true
            // Online, but this one site couldn't be found: blocked, not offline.
            else -> store.log(service, blockedHost(e, message), error = true)
        }
    }

    /** Whether the phone couldn't reach the internet at all this sync (checked once, by finding two well-known sites). */
    @Volatile private var onlineThisRun: Boolean? = null

    private fun reallyOffline(): Boolean {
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
    private fun blockedHost(e: Throwable, fallback: String): String {
        var t: Throwable? = e
        var host: String? = null
        while (t != null && host == null) {
            val m = t.message.orEmpty()
            host = Regex("\"([^\"]+)\"").find(m)?.groupValues?.get(1)
                ?: m.takeIf { t is java.net.UnknownHostException }?.substringBefore(':')?.trim()?.takeIf { it.isNotEmpty() && ' ' !in it }
            t = t.cause
        }
        val h = host ?: return "$fallback (your phone couldn't find the site; a Private DNS or ad blocker may be blocking it)"
        val hint = if (h.contains("sentry", true)) " Its name looks like the Sentry crash-report service, so blocklists catch it by mistake." else ""
        return "Your phone is online but couldn't find $h: a Private DNS or ad blocker is probably blocking it. Allow $h (or ${h.split('.').takeLast(2).joinToString(".")}) there.$hint"
    }

    /** Notes what the sync is on now, for the "Syncing…" line. */
    private fun step(what: String) = store.update { it.copy(syncStep = what) }

    /** How long each part of this sync took (part -> millis), for the line in the activity log. */
    private val timings = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * For a background job: true once Android has ended its time (or [deadlineAt] has passed). The
     * part running then finishes, and the rest waits for the next sync, so nothing carries on in a
     * background app (Android closes one that keeps using the CPU: "excessive CPU", 28 Nov).
     */
    @Volatile var stopCheck: () -> Boolean = { false }
    @Volatile var deadlineAt: Long = Long.MAX_VALUE

    /** Thrown between parts when the job's time is up. */
    class Stopped(why: String = "the background time ran out; the rest waits for the next sync") : Exception(why)

    private fun timeUp() = stopCheck() || System.currentTimeMillis() > deadlineAt || netTooSlow()

    /** Several requests in a row ran out of time: the connection is too slow for the rest of this sync. */
    private fun netTooSlow() = Http.timeoutsInARow.get() >= SLOW_NET_TIMEOUTS

    private fun <T> timed(part: String, block: () -> T): T {
        if (timeUp()) throw if (netTooSlow()) Stopped("the connection is too slow right now; the rest waits for the next sync") else Stopped()
        val t0 = System.nanoTime()
        try { return block() } finally { timings.merge(part, (System.nanoTime() - t0) / 1_000_000, Long::plus) }
    }

    /**
     * [block] for each of [items] at the same time, one worker each (up to 8), and back when all
     * are done. What one worker throws is thrown here once the others have finished.
     */
    private fun <T> inParallel(items: List<T>, block: (T) -> Unit) {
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
    private fun timingLine(totalMs: Long): String {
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
            fun extra(name: String, block: () -> Unit) {
                if (System.currentTimeMillis() - start > EXTRAS_BUDGET_MS || timeUp()) { skipped += name; return }
                val t0 = System.currentTimeMillis()
                runCatching { block() }
                took[name] = System.currentTimeMillis() - t0
            }
            extra("Ratings") { pullRatings() }
            // Your CrossPoint books' reading days, as far back as the server has them.
            extra("CrossPoint days") { crossPointDays() }
            // When you read, from the sessions your device measures (every six hours).
            extra("Reading sessions") { pullReadingSessions() }
            // Highlights out to Readwise, Notion and Obsidian, where set up.
            extra("Exports") { Exports.run(store) }
            extra("Stories from books") { storiesFromEpubs() }
            extra("Serials") { refreshSerials(); publishedSerials(); findWebNovels() }
            // Books you've read (brought in from a history too): their genres, moods, series,
            // page counts and covers, a few each sync, for Wrapped, recaps and the shelf poster.
            extra("Past books") { fillPastBooks() }
            // Prices of the books you're watching, a few each sync (each at most twice a day).
            extra("Prices") { io.github.prithirajn.readync.source.BookPrices.refresh(store) }
            // A copy of a book you're reading, from your OPDS catalogs (one a sync), for the words around quotes.
            extra("Book copies") { io.github.prithirajn.readync.source.BookCopies.refresh(store.snapshot.books.values) }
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
        if (!lock.tryLock()) return Result(if (store.snapshot.running) "A sync is already running" else "Still finishing the last sync's extras; try again in a moment")
        try {
            Http.timeoutsInARow.set(0)
            timings.clear()
            Primary.startSync()
            val startedAt = System.nanoTime()
            store.update { it.copy(running = true) }
            val finishedBefore = store.snapshot.books.values.filter { it.status == ReadStatus.FINISHED }.map { it.document }.toSet()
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
                    ("KOReader highlights" to { Primary.within("koreader") { runCatching { pullKoHighlights() } }; Unit }).takeIf { store.snapshot.koHl != null || store.snapshot.koLocal != null || store.snapshot.koSsh?.enabled == true },
                )) { (name, pull) -> timed(name) { pull() } }
                step("Tracker shelves")
                // Books from trackers (Seekquel's…): each from the tracker it came from.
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
                store.update { Shelves.recordPages(it).copy(running = false, syncStep = null, lastRun = System.currentTimeMillis()) }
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
                store.update { Shelves.recordPages(it).copy(running = false, syncStep = null, lastRun = System.currentTimeMillis()) }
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
            store.update { it.copy(running = false, syncStep = null, lastRun = System.currentTimeMillis()) }
            lock.unlock()
        }
    }

    /**
     * Ongoing web novels you've caught up with are checked on their site once a day: when the
     * story is complete, the book is sent again so trackers get Finished.
     */
    /**
     * Books whose EPUB carries its story's link (a web novel saved by FanFicFare, WebToEpub, a
     * CrossPoint plugin…) linked to that story, a few per sync; a copy downloaded again sets which
     * chapters you have.
     */
    private fun storiesFromEpubs() {
        val now = System.currentTimeMillis() / 1000
        var fetched = 0
        for ((id, v) in store.snapshot.koStoryLinks) {
            if (v.isBlank()) continue
            val url = v.substringBefore('\t')
            val copy = v.substringAfter('\t', "").toIntOrNull()
            val s = store.snapshot
            val book = KoHighlightSync.bookFor(s, id) ?: continue
            val had = s.webNovels[book.document]
            if (had != null) {
                // Yours already: this copy's chapters, when it's a newer copy than the one counted.
                val same = io.github.prithirajn.readync.source.WebNovels.canonical(had.url) == io.github.prithirajn.readync.source.WebNovels.canonical(url)
                if (same && copy != null && copy > (had.copyChapters ?: 0)) store.update { st ->
                    st.webNovels[book.document]?.let { w -> st.copy(webNovels = st.webNovels + (book.document to w.copy(copyChapters = copy, copyAt = now))) } ?: st
                }
                // A link found by searching gives way to the one in the book itself.
                if (!had.found || same || fetched >= 3) continue
            }
            if (fetched >= 3) continue
            fetched++
            val web = runCatching { io.github.prithirajn.readync.source.WebNovels.fetch(url) }.getOrNull()?.web
                ?: io.github.prithirajn.readync.source.WebNovels.site(url)?.let { site -> io.github.prithirajn.readync.data.WebNovel(url = url, site = site, checkedAt = 0) }
                ?: continue
            store.update { st -> st.copy(webNovels = st.webNovels + (book.document to web.copy(found = false, copyChapters = copy ?: web.chapters, copyAt = now))) }
            store.log(null, "Linked \u201C${book.displayTitle}\u201D to its story on ${web.site}, from the EPUB")
        }
    }

    /**
     * The web novels you're reading (or have caught up with) looked at for new chapters: through
     * the story's feed every few hours where the site has one (Royal Road, Scribble Hub), and its
     * page once a day. New chapters are news under New & upcoming, with an alert; a story that's
     * complete is sent again so trackers get Finished.
     */
    /**
     * Web novels also published as books (Royal Road stories often are): how many are out and the
     * next one, from Hardcover's series list (when you've linked Hardcover), a few a sync, weekly.
     * The next one is news under New & upcoming.
     */
    private fun publishedSerials() {
        val s0 = store.snapshot
        val hc = s0.service("hardcover").takeIf { it.linked && !it.needsReauth }?.let { Session(it.credential) } ?: return
        val now = System.currentTimeMillis() / 1000
        var looked = 0
        fun names(a: String?) = a?.lowercase()?.split(Regex("[^\\p{L}]+"))?.filter { it.length > 2 }?.toSet().orEmpty()
        for ((doc, w) in s0.webNovels) {
            if (looked >= PUBLISHED_PER_SYNC) break
            if (w.fanfic || now - w.pubCheckedAt < 7 * DAY) continue
            val book = s0.books[doc] ?: continue
            if (book.held || book.status == ReadStatus.DNF) continue
            val name = book.title ?: continue
            looked++
            val list = runCatching { io.github.prithirajn.readync.trackers.HardcoverTracker.seriesBooks(hc, name) }.getOrNull().orEmpty()
            // By the same author (a series can share a story's name).
            val mine = list.filter { sb -> book.author == null || sb.author == null || names(sb.author).intersect(names(book.author)).isNotEmpty() }
            val whole = mine.filter { it.position >= 1 && it.position == Math.floor(it.position) }
            val out = whole.filter { it.releaseDate == null || it.releaseDate <= now }
            val next = whole.firstOrNull { it.releaseDate != null && it.releaseDate > now }
            val label = next?.let { ComicIssues.label(it.position) }
            val link = (next ?: out.lastOrNull())?.let { "https://hardcover.app/books/${it.id}" }
            store.update { s ->
                s.webNovels[doc]?.let { cur ->
                    s.copy(webNovels = s.webNovels + (doc to cur.copy(
                        published = out.size.takeIf { it > 0 }, pubSeries = name.takeIf { out.isNotEmpty() },
                        pubNext = next?.title, pubNextNo = label, pubNextAt = next?.releaseDate, pubUrl = link, pubCheckedAt = now,
                    )))
                } ?: s
            }
            if (next != null) Releases.publishedNext(store, name, next.title, label, next.releaseDate, link, next.coverUrl, next.author ?: book.author)
        }
    }

    private fun refreshSerials() {
        val now = System.currentTimeMillis() / 1000
        val wn = io.github.prithirajn.readync.source.WebNovels
        var feeds = 0
        var pages = 0
        for ((doc, w0) in store.snapshot.webNovels) {
            val book = store.snapshot.books[doc] ?: continue
            if (book.held || w0.complete == true) continue
            val following = book.status == ReadStatus.READING || book.percent >= 95
            if (!following) continue
            var w = w0
            // Downloaded again (the book got longer on your reader): your copy now has the chapters out then.
            store.snapshot.grewAt[doc]?.let { grew -> if (grew > w.copyAt && w.chapters != null) w = w.copy(copyChapters = w.chapters, copyAt = grew) }
            val feedDue = wn.feedUrl(w.url) != null && now - w.feedAt >= FEED_EVERY_S && feeds < FEEDS_PER_SYNC
            val pageDue = now - w.checkedAt >= DAY && pages < SERIAL_PAGES_PER_SYNC
            var next = w
            if (feedDue) {
                feeds++
                val items = runCatching { wn.feed(w.url) }.getOrNull()
                next = if (items.isNullOrEmpty()) next.copy(feedAt = now) else {
                    val newest = items.first()
                    // New since the feed was last read (the first read only notes where things are).
                    val since = w.feedSeen?.let { seen -> items.indexOfFirst { it.link == seen }.let { i -> if (i < 0) items.size else i } } ?: 0
                    val name = book.title?.let { t -> newest.title.removePrefix("$t - ").removePrefix("$t: ").takeIf { it.isNotBlank() } } ?: newest.title
                    next.copy(
                        feedAt = now, feedSeen = newest.link, latestTitle = name, latestUrl = newest.link, latestAt = newest.at ?: now,
                        chapters = w.chapters?.let { if (since > 0) it + since else it },
                    )
                }
            }
            if (pageDue) {
                pages++
                val fresh = runCatching { wn.fetch(w.url) }.getOrNull()?.web
                next = if (fresh != null) next.refreshedFrom(fresh).let { r ->
                    // The feed may know of a chapter the page doesn't show yet: the larger count stands.
                    r.copy(chapters = listOfNotNull(r.chapters, next.chapters).maxOrNull())
                } else next.copy(checkedAt = now)
            }
            if (next == w0) continue
            store.update { s -> s.copy(webNovels = s.webNovels + (doc to next)) }
            val was = w0.chapters
            val nowCh = next.chapters
            if (was != null && nowCh != null && nowCh > was) Releases.webNovelGrew(store, doc, book.displayTitle, was, nowCh, next.latestUrl ?: next.url, next.site, next.latestTitle)
            if (next.complete == true) {
                store.log(null, "${book.displayTitle} is complete on ${next.site}")
                for (t in Trackers.all) if (store.snapshot.service(t.id).let { sv -> sv.linked && sv.enabled }) queue(store, t.id, listOf(doc))
            }
        }
    }

    /** Reads the change feed and library; queues each changed book for each linked tracker. */
    private fun pullChanges() {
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
            cursor = page.cursor
            pages++
        } while (page.more && pages < 40)

        val needLibrary = changed.isNotEmpty() || store.snapshot.books.isEmpty()
        val library = if (needLibrary) client.library() else emptyList()
        library.filter { KoreaderDevice.isKoreader(it.device, it.deviceId) }.map { it.document }
            .takeIf { it.isNotEmpty() }?.let { docs -> store.update { s -> KoreaderDevice.seen(s, docs) } }
        val now = System.currentTimeMillis()
        val jumpNotes = ArrayList<Pair<String, String>>()

        store.update { s ->
            jumpNotes.clear()
            val books = HashMap(s.books)
            val removed = HashMap(s.removedBooks)
            // Books seen here for the first time (from the library list or the change feed).
            val newBooks = HashSet<String>()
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
                val manual = keepOld && old!!.manualAt != null && item.timestamp <= old.manualAt!!
                books[item.document] = Book(
                    document = item.document,
                    title = item.title,
                    author = item.author,
                    percentage = if (keepOld) old!!.percentage else item.percentage,
                    status = if (manual) old!!.status else item.status,
                    timestamp = if (keepOld) old!!.timestamp else item.timestamp,
                    aliases = old?.aliases ?: emptyList(),
                    coverUrl = item.coverUrl ?: old?.coverUrl,
                    description = old?.description,
                    descriptionSource = old?.descriptionSource,
                    detailsFetched = old?.detailsFetched ?: false,
                    // A book that got longer keeps the larger page count worked out for it.
                    pageCount = if (item.document in s.grewAt && (old?.pageCount ?: 0) > (item.pageCount ?: 0)) old?.pageCount else item.pageCount ?: old?.pageCount,
                    pagesRead = old?.pagesRead,
                    finishedAt = old?.finishedAt,
                    startedAt = old?.startedAt,
                    rating = old?.rating,
                    review = old?.review,
                    reviewAsked = old?.reviewAsked ?: false,
                    manualAt = old?.manualAt,
                    currentPage = if (manual) old!!.currentPage else null,
                )
            }
            val grew = HashMap(s.grewAt)
            val extras = HashMap(s.extras)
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
                    val longer = old != null && grewLonger(s.positions[c.document] ?: emptyList(), old.percentage, c)
                    if (longer) grew[c.document] = c.timestamp
                    base.copy(
                        percentage = c.percentage, timestamp = c.timestamp, aliases = c.aliases, currentPage = null,
                        // Its page count, when crosspoint-sync still has the old one, grows to match: pages read never fall.
                        pageCount = if (longer && old!!.pageCount != null && base.pageCount == old.pageCount && c.percentage > 0.01)
                            Math.round(old.pageCount!! * old.percentage / c.percentage).toInt() else base.pageCount,
                        status = if (longer && base.status == ReadStatus.FINISHED) ReadStatus.READING else base.status,
                    )
                }
                for (alias in c.aliases) books.remove(alias)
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
                when (val j = Jumps.decide(s.books[c.document], extras[Jumps.key(c.document)], c.percentage, c.timestamp, books[c.document]?.status)) {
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
    private fun recordSent(service: String, document: String, ev: SendEvent) = store.update { s ->
        val key = Link.key(service, document)
        s.copy(sent = s.sent + (key to ((s.sent[key] ?: emptyList()) + ev).takeLast(SENT_KEEP)))
    }

    /** Libraries read this pass, so ratings don't fetch them twice. */
    private val libraries = java.util.concurrent.ConcurrentHashMap<String, List<LibraryBook>>()

    /**
     * Your Seekquel ratings, copied to the same books here so they go to your other trackers;
     * read even while Seekquel's sync is switched off. Seekquel has no review text to read.
     */
    private fun pullRatings() {
        val t = SeekquelTracker
        val svc = store.snapshot.service(t.id)
        if (!svc.linked || svc.needsReauth) return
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

    /** Where the books Seekquel last sent without a rating are kept (see importRatings). */
    private val SQ_NO_RATING = "seekquel.noRating"

    /**
     * Seekquel is the source of your ratings and reading dates. Its rating replaces the one here,
     * except one you just set here that's on its way to Seekquel (Seekquel's sync on and the
     * book matched there). Its start and finish days replace CrossPoint's, and go to the
     * trackers that take dates.
     */
    internal fun importRatings(source: Tracker, items: List<LibraryBook>) {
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
                if (!yoursOnItsWay) {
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
                if (item.startedAt != null || item.finishedAt != null) {
                    val started = item.startedAt ?: b.startedAt
                    val finished = item.finishedAt ?: b.finishedAt
                    seenDates[doc] = "${item.startedAt ?: ""}|${item.finishedAt ?: ""}"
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
    private fun progressAsk(b: Book, item: LibraryBook, link: Link?, sendingThere: Boolean, denied: Int?): ProgressAsk? {
        val f = item.fraction ?: return null
        val theirs = Math.round(f * 100).toInt()
        if (kotlin.math.abs(theirs - b.percent) < 1) return null
        if (b.status == ReadStatus.FINISHED && theirs >= 98) return null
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

    /** The book here that a library entry is: brought in from it, sent to it, or the same title. */
    /** Words that say little about which book it is. */
    private val weakWords = setOf("the", "and", "vol", "volume", "book", "part", "for", "with", "from", "into", "der", "die", "das", "les", "una", "los")

    private fun titleWords(t: String): Set<String> =
        Matcher.normalizeText(t).split(' ').filter { it.length >= 3 && it !in weakWords }.toSet()

    /** Books by the words of their titles, made once for a set of books. */
    @Volatile private var titleIndex: Pair<Map<String, Book>, Map<String, List<Book>>>? = null

    /** The books that could be [title]: ones sharing a telling word with it (all of them, for a title with none). */
    private fun titleCandidates(s: Snapshot, title: String): Collection<Book> {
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

    private fun ratedDocument(s: Snapshot, source: Tracker, item: LibraryBook): String? {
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
    private fun pullHighlightsOnly(t: Tracker) {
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

    private fun pullHighlights(t: Tracker, session: Session, links: List<Link>): Int {
        var added = 0
        for (link in links) {
            val got = t.highlights(session, link)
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
    private fun pullOwnHighlights() {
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
    private fun pullPositions() {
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
                        if (p.updatedAt <= now.timestamp) continue
                        if (p.fraction <= now.percentage + 0.005 && !(done && now.status != ReadStatus.FINISHED)) continue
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
                                    status = if (done) ReadStatus.FINISHED else b.status ?: ReadStatus.READING,
                                    timestamp = p.updatedAt,
                                    currentPage = null,
                                    finishedAt = if (done) b.finishedAt ?: p.updatedAt else b.finishedAt,
                                )),
                                pending = pending,
                            )
                        }
                        moved++
                    }
                }
                if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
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
                if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
            }
        }
    }

    private fun pullSources() {
        for (t in Trackers.all) {
            if (!t.readsLibrary) continue
            val svc = store.snapshot.service(t.id)
            val bridgeForKindle = t.id == "goodreads" && store.snapshot.kindle != null
            if (!svc.linked || !svc.enabled || svc.needsReauth || (!svc.importReading && !bridgeForKindle)) continue
            // Resting after being busy (see rest): its library is read again once that's over.
            if (resting(t.id)) continue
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
                    rest(t.id, (e as? BusyException)?.retryAfterSec)
                    store.log(t.id, "${t.name} is busy; your library there is read again later (${e.message})", error = true)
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
    private fun learnLibraryKeys(source: Tracker, session: Session) {
        val todo = store.snapshot.links.values
            .filter { it.service == source.id && it.source != LinkSource.NONE && it.libraryKeys.isEmpty() }
            .filter { store.snapshot.books[it.document]?.origin.let { o -> o == null || o == ManualBooks.ORIGIN } }
            .take(KEY_LOOKUPS_PER_RUN)
        for (link in todo) {
            val keys = runCatching { source.libraryKeys(session, link) }.getOrDefault(emptySet())
            if (keys.isNotEmpty()) store.putLink(link.copy(libraryKeys = keys.sorted()))
        }
    }

    /** Merges [items] from [source] into the book list and queues what changed for the other trackers. */
    internal fun importLibrary(source: Tracker, items: List<LibraryBook>, bridgeOnly: Boolean = false) {
        val now = System.currentTimeMillis()
        var handed = 0
        var added = 0
        var changedCount = 0
        var history = 0
        store.update { s ->
            val books = HashMap(s.books)
            val pending = HashMap(s.pending)
            val links = HashMap(s.links)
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
                val manual = old?.manualAt != null && item.updatedAt <= old.manualAt!!
                val book = Book(
                    document = doc,
                    title = item.title,
                    author = item.author,
                    // Finished there with no position sent (comics, logged books): read to the end.
                    percentage = if (manual) old!!.percentage
                        else if (item.status == ReadStatus.FINISHED && (item.fraction ?: 0.0) < 0.01) 1.0
                        else item.fraction ?: old?.percentage ?: 0.0,
                    status = if (manual) old!!.status else item.status,
                    timestamp = if (manual) old!!.timestamp else if (item.updatedAt > 0) item.updatedAt else old?.timestamp ?: now / 1000,
                    coverUrl = item.coverUrl ?: old?.coverUrl,
                    // The tracker's own description, when it sends one (Seekquel).
                    description = old?.description ?: item.description?.takeIf { it.isNotBlank() },
                    descriptionSource = old?.descriptionSource ?: item.description?.takeIf { it.isNotBlank() }?.let { source.name },
                    detailsFetched = old?.detailsFetched ?: false,
                    origin = source.id,
                    finishedAt = item.finishedAt ?: old?.finishedAt,
                    startedAt = item.startedAt ?: old?.startedAt,
                    held = held,
                    rating = old?.rating,
                    review = old?.review,
                    reviewAsked = old?.reviewAsked ?: (item.status != ReadStatus.READING),
                    manualAt = old?.manualAt,
                    currentPage = if (manual) old!!.currentPage else null,
                    pageCount = item.pageCount ?: old?.pageCount,
                )
                books[doc] = book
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
            s.copy(books = books, pending = pending, links = links, removedBooks = removed, historyClips = clips, readingDays = days,
                extras = if (bridgeOnly) s.extras else s.extras + (summaryKey(source.id) to summary.toString()))
        }
        if (handed > 0) store.log(source.id, "$handed book${if (handed == 1) "" else "s"} read in ${source.name} ${if (handed == 1) "is" else "are"} now on CrossPoint too: carried on there, with ${if (handed == 1) "its" else "their"} matches and highlights")
        if (added > 0) store.log(source.id, "Brought in $added book${if (added == 1) "" else "s"} you're reading on ${source.name}")
        if (history > 0) store.log(source.id, "Brought in $history book${if (history == 1) "" else "s"} from your ${source.name} history; open one and tap Send to my trackers to sync it")
        if (changedCount > 0) store.log(source.id, "$changedCount book${if (changedCount == 1) "" else "s"} changed on ${source.name}")
    }

    /** [pending] with an update queued for [docs] on each linked tracker that takes reading dates. */
    private fun queueDates(s: Snapshot, books: Map<String, Book>, docs: List<String>, pending: Map<String, Pending>): Map<String, Pending> {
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
    private fun pullReadingSessions() {
        val account = store.snapshot.account ?: return
        if (!ReadingSessions.due(store.snapshot.extras)) return
        val tz = -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        val list = CrossPointClient(account).sessions(tz)
        val summary = ReadingSessions.summarize(list)
        store.update { s ->
            s.copy(extras = (if (summary != null) s.extras + (ReadingSessions.KEY to ReadingSessions.toJson(summary)) else s.extras - ReadingSessions.KEY) + ReadingSessions.stamp())
        }
    }

    private fun crossPointDays(force: Boolean = false) {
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
                val add = list.filterKeys { d -> have[d]?.let { it.source == "crosspoint" } ?: true }
                    .mapValues { (_, v) -> io.github.prithirajn.readync.data.ReadDay(pages = v.first.takeIf { it > 0 }, minutes = (v.second / 60).takeIf { it > 0 }, source = "crosspoint") }
                if (add.isNotEmpty()) days[doc] = have + add
            }
            s.copy(readingDays = days, extras = s.extras + ("cp.daysAt" to now.toString()))
        }
    }

    /** Copies each book's pages read and finish date from the server's reading activity. */
    private fun fillActivity(client: CrossPointClient) {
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
                val nb = b.copy(pagesRead = a.pagesRead ?: b.pagesRead, finishedAt = finished, startedAt = a.startedAt ?: b.startedAt)
                if (nb.startedAt != b.startedAt || nb.finishedAt != b.finishedAt) redated += doc
                nb
            }
            // New start or finish days (they often come after the reading that sent the book out):
            // the trackers that take dates hear of them too.
            s.copy(books = books, pending = queueDates(s, books, redated, s.pending))
        }
    }

    /**
     * Checks the extra KOSync server (if one is added) for newer positions on books already
     * here: every book in progress each pass, plus a few others in turn. A newer position
     * updates the book and goes to the trackers like any CrossPoint change. Problems only
     * turn the server's light red; the rest of the sync carries on.
     */
    internal fun pullKosync() {
        val account = store.snapshot.kosync ?: return
        val client = KosyncClient(account)
        // CrossPoint's books, and any other book with a KOSync document linked to it.
        val own = store.snapshot.books.values.filter { it.origin == null || store.snapshot.kosyncIds.containsKey(it.document) }
        val inProgress = own.filter { it.status == null || it.status == ReadStatus.READING || it.status == ReadStatus.PAUSED }
            .sortedByDescending { it.timestamp }
            .take(KOSYNC_ACTIVE)
        val rest = own.filter { it !in inProgress }.sortedBy { it.document }
        val start = if (rest.isEmpty()) 0 else store.snapshot.kosyncRotation % rest.size
        val turn = if (rest.isEmpty()) emptyList() else (rest.drop(start) + rest.take(start)).take(KOSYNC_ROTATE)
        val found = ArrayList<io.github.prithirajn.readync.source.KosyncProgress>()
        // Positions there come from KOReader (or an app using its sync), not from this app.
        val fromKo = ArrayList<String>()
        try {
            for (b in inProgress + turn) {
                // The book's own ID and any linked by hand: the newest position among them counts.
                val ids = listOf(b.document) + (store.snapshot.kosyncIds[b.document] ?: emptyList())
                // Its main source already reported a new position this sync: KOSync isn't asked for this book.
                if (b.document in Primary.fresh && Primary.of(store.snapshot, b.document) != "kosync") continue
                val p = ids.mapNotNull { client.progress(it) }.maxByOrNull { it.timestamp }?.copy(document = b.document) ?: continue
                if (p.device == null || KoreaderDevice.isKoreader(p.device, null)) fromKo += b.document
                if (p.timestamp > b.timestamp && kotlin.math.abs(p.percentage - b.percentage) > 0.0005) found.add(p)
            }
            store.update { KoreaderDevice.seen(it, fromKo).copy(kosyncOkAt = System.currentTimeMillis(), kosyncError = null, kosyncRotation = start + turn.size) }
        } catch (e: Exception) {
            store.update { it.copy(kosyncError = Health.describeKosync(e)) }
            store.log(null, "KOSync: ${e.message}", error = true)
        }
        if (found.isEmpty()) return
        val now = System.currentTimeMillis()
        store.update { s ->
            val books = HashMap(s.books)
            val pending = HashMap(s.pending)
            val syntheticChanges = ArrayList<io.github.prithirajn.readync.source.Change>()
            for (p in found) {
                val b = books[p.document] ?: continue
                books[p.document] = b.copy(percentage = p.percentage, timestamp = p.timestamp, currentPage = null)
                syntheticChanges.add(io.github.prithirajn.readync.source.Change(document = p.document, aliases = emptyList(), percentage = p.percentage, timestamp = p.timestamp, device = null, spine = null))
                for (t in Trackers.all) {
                    val svc = s.service(t.id)
                    if (!svc.linked || !svc.enabled) continue
                    val key = Link.key(t.id, p.document)
                    if (s.links[key]?.source == LinkSource.NONE) continue
                    pending[key] = pending[key]?.copy(tries = 0) ?: Pending(t.id, p.document, now)
                }
            }
            HighlightPosition.record(s.copy(books = books, pending = pending), syntheticChanges)
        }
        val devices = found.mapNotNull { it.device }.distinct().joinToString(", ")
        store.log(null, "${found.size} book${if (found.size == 1) "" else "s"} moved ahead on KOSync" + if (devices.isNotEmpty()) " ($devices)" else "")
    }

    /**
     * Moon+ Reader's positions from the WebDAV folder its sync writes to. Problems only turn its
     * light red; the rest of the sync carries on.
     */
    internal fun pullMoon() {
        val account = store.snapshot.moon ?: return
        val client = io.github.prithirajn.readync.source.MoonReaderClient(account)
        val positions = try {
            val folder = client.findFolder(store.snapshot.moonFolder)
            if (folder == null) {
                store.update { it.copy(moonOkAt = System.currentTimeMillis(), moonError = Health.MOON_NO_FILES) }
                return
            }
            val stamps = HashMap<String, String>()
            client.positions(folder, store.snapshot.moonMods, stamps).also {
                store.update { s -> s.copy(moonFolder = folder, moonOkAt = System.currentTimeMillis(), moonError = null, moonMods = stamps) }
            }
        } catch (e: Exception) {
            store.update { it.copy(moonError = Health.describeMoon(e)) }
            store.log(null, "Moon+ Reader: ${e.message}", error = true)
            return
        }
        var r: MoonSync.Result? = null
        store.update { s -> MoonSync.apply(s, positions).also { r = it }.snapshot }
        val res = r ?: return
        if (res.moved > 0) store.log(null, "${res.moved} book${if (res.moved == 1) "" else "s"} moved ahead in Moon+ Reader" + if (res.finished > 0) " (${res.finished} finished)" else "")
        if (res.added > 0) store.log(null, "Brought in ${res.added} book${if (res.added == 1) "" else "s"} you're reading in Moon+ Reader")
        if (res.highlights > 0) store.log(null, "${res.highlights} new highlight${if (res.highlights == 1) "" else "s"} from Moon+ Reader")
    }

    /**
     * KOReader highlights added to CrossPoint too, when that's on: for books read on CrossPoint,
     * placed in their chapter, each once. What each was already sent to counts for the copy on
     * CrossPoint as well, so it isn't sent to your trackers a second time when it comes back.
     */
    /**
     * Up to [max] sentences mentioning [term] from the chapters before [upTo] (0–1) of [document]'s
     * EPUB, nearest your place first; empty when the book's file isn't on this phone.
     */
    internal fun sentencesBefore(s: Snapshot, document: String, term: String, upTo: Double, max: Int = 24): List<String> {
        val epub = koEpub(s, document)?.first ?: return emptyList()
        val last = (epub.size * upTo).toInt().coerceIn(0, epub.size)
        val needle = term.lowercase()
        val out = ArrayList<String>()
        for (i in last - 1 downTo 0) {
            val ch = epub.chapter(i) ?: continue
            val txt = ch.textOf(0, ch.length)
            if (!txt.lowercase().contains(needle)) continue
            val found = Regex("""[^.!?\n]*[.!?]""").findAll(txt).map { it.value.trim() }
                .filter { it.lowercase().contains(needle) && it.length in 20..400 }.toList().asReversed()
            for (x in found) { out += x; if (out.size >= max) return out }
        }
        return out
    }

    /** The EPUB of [document] from KOReader's books folder on this device, opened, or null. */
    /** Books opened this sync (a big EPUB takes a while to read, and several steps need it). */
    private val opened = HashMap<String, Pair<io.github.prithirajn.readync.source.EpubText.Book, Boolean>?>()

    private fun koEpub(s: Snapshot, document: String): Pair<io.github.prithirajn.readync.source.EpubText.Book, Boolean>? {
        val found = KoPlacement.bookFor(s, document) ?: return null
        val key = "$document|${found.path}|${s.koBooks[found.path]}"
        synchronized(opened) { if (opened.containsKey(key)) return opened[key] }
        return openKoEpub(s, document, found).also { r -> synchronized(opened) { if (opened.size > 6) opened.clear(); opened[key] = r } }
    }

    private fun openKoEpub(s: Snapshot, document: String, found: KoPlacement.Found): Pair<io.github.prithirajn.readync.source.EpubText.Book, Boolean>? {
        val bytes = when {
            // The copy kept for quotes.
            found.path.startsWith(KoPlacement.COPY) -> io.github.prithirajn.readync.source.BookCopies.appContext?.let { ctx ->
                io.github.prithirajn.readync.source.BookCopies.get(ctx, document)?.let { c -> runCatching { java.io.File(io.github.prithirajn.readync.source.BookCopies.dir(ctx), c.file).readBytes() }.getOrNull() }
            }
            // Kept by Readync (added by you, or copied from KOReader over Wi-Fi).
            found.path.startsWith(io.github.prithirajn.readync.source.BookFiles.PREFIX) -> io.github.prithirajn.readync.source.BookFiles.read(found.path)
            // From the books folder on WebDAV (KOReader on another device).
            found.path.startsWith("dav:") -> s.koHl?.let { io.github.prithirajn.readync.source.KoHighlightsClient(it).bytes(found.path.removePrefix("dav:")) }
            else -> {
                val tree = s.koLocal ?: return null
                io.github.prithirajn.readync.source.KoSidecar.bookBytes?.invoke(tree, found.path)
            }
        } ?: return null
        return io.github.prithirajn.readync.source.EpubText.open(bytes)?.let { it to found.sameFile }
    }

    /**
     * KOReader's page bookmarks on to CrossPoint (with "Also add them to CrossPoint"), so the device
     * has them too, and they show in Readync's bookmarks. Only with the book's file here (to say
     * where the page is and how it opens); one CrossPoint already has there (or that came from it)
     * isn't added. Each goes once.
     */
    internal fun pushKoBookmarksToCrossPoint() {
        val s0 = store.snapshot
        if (!s0.koToCrossPoint || s0.koBookmarks.isEmpty()) return
        val account = s0.account ?: return
        val client = CrossPointClient(account)
        var added = 0
        for ((doc, list) in s0.koBookmarks) {
            if (s0.books[doc]?.origin != null || !s0.books.containsKey(doc)) continue
            val todo = list.filter { "$doc|${it.page}" !in s0.koBmSentCp }
            if (todo.isEmpty()) continue
            val (book, _) = runCatching { koEpub(store.snapshot, doc) }.getOrNull() ?: continue
            val lengths = (0 until book.size).map { book.chapter(it)?.length ?: 0 }
            val starts = lengths.runningFold(0L) { acc, n -> acc + n }
            fun at(xp: String): Pair<Int, Int>? {
                val sp = Regex("""DocFragment\[(\d+)]""").find(xp)?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: return null
                val off = book.chapter(sp)?.offsetOf(xp) ?: return null
                return sp to off
            }
            // Where CrossPoint's own bookmarks of this book are (and the ones given to KOReader from it).
            val theirs = (store.snapshot.cpBookmarks[doc] ?: emptyList()).mapNotNull { b -> b.xpath?.let { at(it) } }
            val done = ArrayList<String>()
            for (m in todo) {
                done += "$doc|${m.page}"
                val (sp, off) = at(m.page) ?: continue
                // Within a short way of one CrossPoint has: the same page.
                if (theirs.any { (s2, o2) -> s2 == sp && kotlin.math.abs(o2 - off) < 120 }) continue
                val ch = book.chapter(sp) ?: continue
                val summary = ch.textOf(off, minOf(ch.length, off + 120)).replace(Regex("\\s+"), " ").trim().take(45)
                val pct = if (starts.last() > 0) (starts[sp] + off).toDouble() / starts.last() else 0.0
                try {
                    client.addBookmark(doc, m.page, pct, summary, sp)
                    added++
                } catch (e: NetworkException) { return } catch (e: AuthException) { throw e } catch (e: Exception) { done.removeAt(done.size - 1) }
            }
            store.update { it.copy(koBmSentCp = it.koBmSentCp + done) }
        }
        if (added > 0) store.log(null, "$added KOReader bookmark${if (added == 1) "" else "s"} added to CrossPoint")
    }

    /**
     * Whether places worked out from Readync's copy of [doc] land on the same words on the device.
     * The device's own highlights of the book are the test: their places must give their words in
     * this copy. With none to test against, only the very file the device has is trusted. (A copy
     * from another edition, or laid out differently, puts highlights on the wrong words.)
     */
    internal fun placesTrusted(doc: String, book: io.github.prithirajn.readync.source.EpubText.Book, sameFile: Boolean, client: CrossPointClient): Boolean {
        placeTrust[doc]?.let { return it }
        val ours = store.snapshot.koSentCp.values.toSet()
        val theirs = runCatching { client.placedClippings(doc) }.getOrElse { if (it is AuthException || it is NetworkException) throw it else emptyList() }
            .filter { it.id !in ours && !it.id.startsWith("bm-") && it.layout != 0L }.takeLast(12)
        fun key(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
        var matched = 0
        for (p in theirs) {
            val got = book.chapter(p.spine)?.textOf(p.start, p.end)?.let(::key) ?: ""
            val want = key(p.text)
            if (want.isNotEmpty() && (got == want || (got.length >= 8 && (want.startsWith(got) || got.startsWith(want))))) matched++
        }
        val ok = if (theirs.isEmpty()) sameFile else matched * 5 >= theirs.size * 4
        placeTrust[doc] = ok
        if (!ok && theirs.isNotEmpty() && store.snapshot.extras["lineup:$doc"] == null) {
            store.update { it.copy(extras = it.extras + ("lineup:$doc" to "1")) }
            store.log(null, "${title(doc)}: Readync's copy of the book is laid out differently from the one on your device. Highlights go on their exact words there only where your own highlights or bookmarks on the device, before and after them in the chapter, confirm the place; the rest go under their chapter. The very file your device has puts them all on their words.")
        }
        return ok
    }

    private val placeTrust = HashMap<String, Boolean>()

    /**
     * The points in [doc] where the device's count is known against this copy's: the device's own
     * highlights (found by their words here) and its bookmarks (their page's opening words, and
     * where the page starts on the device).
     */
    internal fun anchors(doc: String, book: io.github.prithirajn.readync.source.EpubText.Book, client: CrossPointClient): List<KoPlacement.Anchor> {
        val out = ArrayList<KoPlacement.Anchor>()
        val ours = store.snapshot.koSentCp.values.toSet()
        val theirs = runCatching { client.placedClippings(doc) }.getOrElse { if (it is AuthException || it is NetworkException) throw it else emptyList() }
            .filter { it.id !in ours && !it.id.startsWith("bm-") && it.layout != 0L }
        for (p in theirs) {
            val f = runCatching { io.github.prithirajn.readync.source.EpubText.find(book, p.text, p.spine) }.getOrNull()?.takeIf { it.spine == p.spine } ?: continue
            out += KoPlacement.Anchor(p.spine, f.start, p.start - f.start, true)
            out += KoPlacement.Anchor(p.spine, f.end, p.end - f.end, true)
        }
        for (b in store.snapshot.cpBookmarks[doc] ?: emptyList()) {
            val vo = b.vo ?: continue
            val spine = Regex("""DocFragment\[(\d+)]""").find(b.xpath ?: "")?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: b.spine ?: continue
            val words = b.summary?.trim()?.trimEnd('…', '.', ' ')?.takeIf { it.length >= 20 } ?: continue
            val f = runCatching { io.github.prithirajn.readync.source.EpubText.find(book, words, spine) }.getOrNull()?.takeIf { it.spine == spine } ?: continue
            out += KoPlacement.Anchor(spine, f.start, vo - f.start, false)
        }
        return out
    }

    /** What anchors [doc] has (to try unsure highlights again only when there are new ones). */
    private fun anchorKey(s: Snapshot, doc: String) =
        "${s.cpClips.count { it.document == doc }}|${(s.cpBookmarks[doc] ?: emptyList()).count { it.vo != null }}"

    /** [raw] places (in this copy) as the device has them: as they are when the copy is trusted, else moved by anchors (unsure ones left out). */
    private fun devicePlaces(doc: String, book: io.github.prithirajn.readync.source.EpubText.Book, same: Boolean, client: CrossPointClient, raw: Map<String, io.github.prithirajn.readync.source.EpubText.Place>): Map<String, io.github.prithirajn.readync.source.EpubText.Place> {
        if (raw.isEmpty()) return raw
        if (runCatching { placesTrusted(doc, book, same, client) }.getOrElse { if (it is AuthException) throw it; false }) return raw
        val an = runCatching { anchors(doc, book, client) }.getOrElse { if (it is AuthException) throw it; emptyList() }
        return raw.mapNotNull { (id, p) -> KoPlacement.shifted(p, an)?.let { id to it } }.toMap()
    }

    /**
     * Highlights put on exact words from a copy that turned out not to line up: sent again without
     * the place, so the device stops marking the wrong words (they stay under their chapter).
     */
    internal fun unplaceMisplaced() {
        val s0 = store.snapshot
        val account = s0.account ?: return
        // Once: the ones placed before this check existed (new ones are checked before they're placed).
        if (s0.extras["placeCheck"] == "1") return
        val client = CrossPointClient(account)
        val byDoc = s0.koClips.filter { it.id in s0.koPlaced }.groupBy { it.document }
        for ((doc, clips) in byDoc) {
            val (book, same) = runCatching { koEpub(s0, doc) }.getOrNull() ?: continue
            if (placesTrusted(doc, book, same, client)) continue
            val send = clips.filter { it.spine != null }
            try {
                if (send.isNotEmpty()) client.addClippings(doc, send, emptyMap(), keepNote = send.map { it.id }.toSet())
                store.update { s -> s.copy(koPlaced = s.koPlaced - clips.map { it.id }.toSet(), koUnplaced = s.koUnplaced + clips.map { it.id }) }
                store.log(null, "${title(doc)}: ${send.size} highlight${if (send.size == 1) "" else "s"} taken off the wrong words on your device")
            } catch (e: NetworkException) { return } catch (e: AuthException) { throw e } catch (e: Exception) { }
        }
        store.update { it.copy(extras = it.extras + ("placeCheck" to "1")) }
    }

    internal fun pushKoToCrossPoint() {
        runCatching { unplaceMisplaced() }.onFailure { if (it is AuthException) throw it }
        runCatching { pushKoBookmarksToCrossPoint() }.onFailure { if (it is AuthException) throw it }
        val s0 = store.snapshot
        if (!s0.koToCrossPoint || s0.koClips.isEmpty()) return
        val account = s0.account ?: return
        fun key(t: String) = t.lowercase().filter { it.isLetterOrDigit() }.take(120)
        val onCp = s0.cpClips.groupBy { it.document }.mapValues { e -> e.value.map { key(it.text) }.toSet() }
        val cpBook = s0.koClips.filter { s0.books[it.document]?.origin == null && s0.books.containsKey(it.document) && !KoHighlightSync.isNote(it.id) }
        // New ones (not on CrossPoint already), and ones sent before that can now go on their exact words.
        val fresh = cpBook.filter { c -> c.id !in s0.koSentCp && key(c.text) !in (onCp[c.document] ?: emptySet()) }
        // (Ones that couldn't go on their words are tried again when the book has new anchors.)
        val again = cpBook.filter { c ->
            c.id in s0.koSentCp && c.id !in s0.koPlaced && KoPlacement.bookPath(s0, c.document) != null &&
                (c.id !in s0.koUnplaced || s0.extras["anchorKey:${c.document}"] != anchorKey(s0, c.document))
        }
        if (fresh.isEmpty() && again.isEmpty()) return
        val client = CrossPointClient(account)
        var added = 0
        var placedCount = 0
        for ((doc, group) in (fresh + again).groupBy { it.document }) {
            val book = runCatching { koEpub(s0, doc) }.getOrNull()
            val places = book?.let { (b, same) -> devicePlaces(doc, b, same, client, KoPlacement.forCrossPoint(b, group, same)) } ?: emptyMap()
            val unplaced = if (book != null) group.map { it.id }.filter { it !in places } else emptyList()
            store.update { it.copy(extras = it.extras + ("anchorKey:$doc" to anchorKey(s0, doc))) }
            // Sent before and still not placeable: nothing to send again.
            val send = group.filter { it.id !in s0.koSentCp || it.id in places }.filter { it.spine != null || it.id in places }
            if (send.isEmpty()) { store.update { it.copy(koUnplaced = it.koUnplaced + unplaced) }; continue }
            try {
                val ids = client.addClippings(doc, send, places, keepNote = send.map { it.id }.filter { it in s0.koSentCp }.toSet())
                added += ids.keys.count { it !in s0.koSentCp }
                placedCount += ids.keys.count { it in places }
                store.update { s ->
                    var sent = s.sentClippings
                    var remote = s.clipRemote
                    for ((koId, cpId) in ids) {
                        for (t in Trackers.all) {
                            if ("${t.id}|$koId" in sent) sent = sent + "${t.id}|$cpId"
                            remote["${t.id}|$koId"]?.let { remote = remote + ("${t.id}|$cpId" to it) }
                        }
                    }
                    s.copy(
                        koSentCp = s.koSentCp + ids, sentClippings = sent, clipRemote = remote,
                        koPlaced = s.koPlaced + ids.keys.filter { it in places }, koUnplaced = s.koUnplaced - ids.keys.filter { it in places }.toSet() + unplaced,
                    )
                }
            } catch (e: NetworkException) {
                return
            } catch (e: AuthException) {
                throw e
            } catch (e: Exception) {
                store.log(null, "${title(doc)}: KOReader highlights not added to CrossPoint (${e.message})", error = true)
            }
        }
        if (added > 0) store.log(null, "$added KOReader highlight${if (added == 1) "" else "s"} added to CrossPoint" +
            if (placedCount > 0) " ($placedCount on their exact words)" else "")
        else if (placedCount > 0) store.log(null, "$placedCount KOReader highlight${if (placedCount == 1) "" else "s"} put on their exact words on CrossPoint")
    }

    /**
     * CrossPoint highlights (made on the Xteink, say) given to KOReader, when you've turned that
     * on: added to the HighlightSync plugin's file for the book on your WebDAV storage, which
     * KOReader merges in on its next sync. Only books whose EPUB is in KOReader's books folder
     * here (the same file), only highlights whose place is sure, never ones that came from
     * KOReader, never words KOReader already has highlighted, and each one only once (so one you
     * delete in KOReader stays deleted). The file as it was is kept next to it first.
     */
    internal fun pushCrossPointToKo() {
        val s0 = store.snapshot
        if (!s0.cpToKo) return
        val account = s0.account ?: return
        val dav = s0.koHl?.let { io.github.prithirajn.readync.source.MoonReaderClient(it) }
        if (dav == null || s0.koBooks.isEmpty()) {
            store.update { it.copy(cpToKoNote = "Needs KOReader's AnnotationSync or HighlightSync plugin on Koofr or WebDAV, and your EPUBs: KOReader's books folder on this phone, or a books folder on that storage") }
            return
        }
        runCatching { pushCpBookmarksToKo(dav, account) }.onFailure { if (it is AuthException) throw it }
        val fromKo = s0.koSentCp.values.toSet()
        val all = try { CrossPointClient(account).clippings() } catch (e: Exception) { if (e is AuthException) throw e; return }
        val todo = all.filter { c ->
            c.id !in fromKo && c.id !in s0.cpSentKo && c.text.isNotBlank() && s0.books[c.document]?.origin == null && s0.books.containsKey(c.document) &&
                KoPlacement.bookPath(s0, c.document) != null
        }
        if (todo.isEmpty()) { store.update { it.copy(cpToKoOkAt = System.currentTimeMillis(), cpToKoNote = null) }; return }
        var added = 0
        val notes = ArrayList<String>()
        for ((doc, group) in todo.groupBy { it.document }) {
            // The plugin's file for this book: one already read that belongs to it.
            val files = s0.koHlDocs.filter { it.value == doc && !it.key.startsWith("local:") && !it.key.startsWith("ssh:") }.keys
            if (files.isEmpty()) continue
            val (book, sameFile) = runCatching { koEpub(s0, doc) }.getOrNull() ?: continue
            for (rel in files) {
                try {
                    val before = dav.fetch(rel)?.let { String(it, Charsets.UTF_8) }
                    val r = KoPlacement.addToHighlightSync(before, book, group, sameFile = sameFile)
                    if (r == null) { notes += "${title(doc)}: KOReader's file for it couldn't be read, so nothing was added"; continue }
                    if (r.added.isNotEmpty()) {
                        if (before != null) dav.put("$rel.readync-backup", before)
                        dav.put(rel, r.json)
                        added += r.added.size
                    }
                    // Placed or not, each is only tried once.
                    store.update { it.copy(cpSentKo = it.cpSentKo + r.added + r.skipped) }
                    break
                } catch (e: NetworkException) {
                    return
                } catch (e: AuthException) {
                    store.update { it.copy(cpToKoNote = e.message) }
                    return
                } catch (e: Exception) {
                    store.log(null, "${title(doc)}: CrossPoint highlights not given to KOReader (${e.message})", error = true)
                }
            }
        }
        store.update { it.copy(cpToKoOkAt = System.currentTimeMillis(), cpToKoNote = notes.firstOrNull()) }
        if (added > 0) store.log(null, "$added CrossPoint highlight${if (added == 1) "" else "s"} given to KOReader (in when KOReader next syncs the book)")
    }

    /**
     * CrossPoint bookmarks on to KOReader: added to AnnotationSync's file for each book that has
     * one (KOReader keeps them as "BOOKMARK|<position>"), on the same page when the book's EPUB is
     * here to check it against; one deleted on CrossPoint afterwards is deleted there too. Each goes
     * once, so one deleted in KOReader stays deleted. KOReader takes them in when it syncs the book.
     */
    private fun pushCpBookmarksToKo(dav: io.github.prithirajn.readync.source.MoonReaderClient, account: io.github.prithirajn.readync.data.Account) {
        val s0 = store.snapshot
        val client = CrossPointClient(account)
        val docs = s0.koHlDocs.filter { !it.key.startsWith("local:") && !it.key.startsWith("ssh:") && s0.books[it.value]?.origin == null && s0.books.containsKey(it.value) }
            .entries.groupBy({ it.value }, { it.key })
        var added = 0
        var removed = 0
        for ((doc, files) in docs) {
            if (KoPlacement.bookPath(s0, doc) == null) continue
            val marks = try { client.bookmarks(doc) } catch (e: NetworkException) { return } catch (e: AuthException) { throw e } catch (e: Exception) { continue }
            val sent = store.snapshot.cpBmSentKo.filterKeys { it.startsWith("$doc|") }.mapKeys { it.key.substringAfter('|') }
            if (marks.none { (!it.deleted && it.id !in sent) || (it.deleted && it.id in sent) }) continue
            val (book, sameFile) = runCatching { koEpub(s0, doc) }.getOrNull() ?: continue
            for (rel in files) {
                try {
                    val before = dav.fetch(rel)?.let { String(it, Charsets.UTF_8) }
                    val r = KoPlacement.addBookmarksToAnnotationSync(before, book, marks, sent, sameFile) ?: continue
                    val had = before?.let { b -> runCatching { org.json.JSONObject(b) }.getOrNull() }
                    val wrote = r.added.filterKeys { it !in sent }
                    val fresh = wrote.filterValues { k -> had?.has(k) != true }
                    if (r.removed.isNotEmpty() || fresh.isNotEmpty()) {
                        if (before != null) dav.put("$rel.readync-backup", before)
                        dav.put(rel, r.json)
                    }
                    added += fresh.size
                    removed += r.removed.size
                    store.update { s ->
                        s.copy(cpBmSentKo = s.cpBmSentKo + wrote.mapKeys { "$doc|${it.key}" } + r.skipped.associate { "$doc|$it" to "" })
                    }
                    break
                } catch (e: NetworkException) {
                    return
                } catch (e: Exception) {
                    store.log(null, "${title(doc)}: CrossPoint bookmarks not given to KOReader (${e.message})", error = true)
                }
            }
        }
        val parts = listOfNotNull(
            added.takeIf { it > 0 }?.let { "$it CrossPoint bookmark${if (it == 1) "" else "s"} given to KOReader" },
            removed.takeIf { it > 0 }?.let { "$it deleted there too" },
        )
        if (parts.isNotEmpty()) store.log(null, parts.joinToString(" \u00B7 ") + " (in when KOReader next syncs the book)")
    }

    /**
     * KOReader on another device over its SSH server: its books' settings files that changed (their
     * highlights, notes and where you are), and its EPUBs with their document IDs (so books can be
     * matched by the very file, and copied here when a highlight needs placing). Problems only turn
     * its light red; the rest of the sync carries on.
     */
    private fun readKoSsh(
        acct: io.github.prithirajn.readync.data.KoSshAccount,
        files: MutableList<io.github.prithirajn.readync.source.KoFile>,
        positions: MutableList<io.github.prithirajn.readync.source.KoPosition>,
        stamps: MutableMap<String, String>,
    ) {
        try {
            io.github.prithirajn.readync.source.KoSshClient(acct).connect().use { c ->
                val d = KoSshSync.probe(c, acct.koDir)
                val scan = KoSshSync.scan(c, d)
                val oldBooks = store.snapshot.koSshBooks
                val books = HashMap<String, String>()
                for (p in scan.epubs) {
                    val st = c.stat(p) ?: continue
                    val stamp = "${st.first}|${st.second}"
                    val prev = oldBooks[p]
                    if (prev != null && prev.substringBeforeLast('|') == stamp) { books[p] = prev; continue }
                    val id = KoSshSync.bookId(c, p, st.second) ?: continue
                    books[p] = "$stamp|$id"
                }
                val read = ArrayList<io.github.prithirajn.readync.source.KoFile>()
                for (p in scan.sidecars) {
                    val st = c.stat(p) ?: continue
                    val key = "ssh:$p"
                    val stamp = st.first.toString()
                    stamps[key] = stamp
                    if (store.snapshot.koHlMods[key] == stamp) continue
                    val text = c.readOrNull(p)?.toString(Charsets.UTF_8) ?: continue
                    io.github.prithirajn.readync.source.KoSidecar.parse(key, text)?.let { read += it }
                    io.github.prithirajn.readync.source.KoSidecar.position(key, text, st.first * 1000)?.let { positions += it.copy(device = "KOReader on ${d.deviceName}") }
                }
                files += read
                // Each book's title and author from its settings, for matching it.
                val titles = HashMap(store.snapshot.koTitles)
                for (f in read) {
                    val t = f.title ?: continue
                    for (id in KoHighlightSync.idsOf(f)) titles[id] = t + "\t" + (f.author ?: "")
                }
                val mine = books.values.map { it.substringAfterLast('|') }.count { store.snapshot.books.containsKey(it) }
                store.update { s ->
                    s.copy(
                        koSsh = s.koSsh?.copy(koDir = d.koDir),
                        koSshBooks = books, koTitles = titles, koSshOkAt = System.currentTimeMillis(), koSshError = null,
                        koSshInfo = listOfNotNull(
                            "KOReader" + (d.version?.substringBefore('-')?.let { " $it" } ?: "") + " on ${d.deviceName}",
                            "${books.size} book${if (books.size == 1) "" else "s"}" + (if (mine > 0) ", $mine in your library" else ""),
                            if (!d.canImport) "update KOReader to 2025.04 or later so it can take highlights in" else null,
                        ).joinToString(" \u00B7 "),
                    )
                }
            }
        } catch (e: NetworkException) {
            // Asleep, or not on this Wi-Fi: normal for an e-reader, tried again next sync.
        } catch (e: Exception) {
            store.update { it.copy(koSshError = Health.describeKoSsh(e)) }
            store.log(null, "KOReader over Wi-Fi: ${e.message}", error = true)
        }
    }

    /**
     * CrossPoint highlights and bookmarks on to KOReader on another device, over its SSH server, for
     * the books it has as the very same file: put in the annotation file KOReader takes in when it
     * next opens the book (see [KoSshSync]). Each goes once; ones KOReader already has (the same
     * words) are left out. The book's EPUB is copied here first when it isn't yet, to find the places.
     */
    internal fun pushToKoSsh() {
        val s0 = store.snapshot
        val acct = s0.koSsh?.takeIf { it.enabled } ?: return
        val account = s0.account ?: return
        val onDevice = s0.koSshBooks.entries.mapNotNull { (p, v) ->
            val id = v.substringAfterLast('|')
            if (s0.books[id]?.let { it.origin == null } == true) id to p else null
        }.toMap()
        if (onDevice.isEmpty()) return
        val fromKo = s0.koSentCp.values.toSet()
        val all = try { CrossPointClient(account).clippings() } catch (e: Exception) { if (e is AuthException) throw e; return }
        val clips = all
            .filter { it.document in onDevice && it.text.isNotBlank() && it.id !in fromKo && it.id !in s0.koSshSent }
            .groupBy { it.document }
        // CrossPoint's bookmarks KOReader doesn't have (ones it gave CrossPoint aren't given back).
        val marks = onDevice.keys.associateWith { d ->
            val koPages = (s0.koBookmarks[d] ?: emptyList()).map { it.page }.toSet()
            (s0.cpBookmarks[d] ?: emptyList()).filter { "bm:$d|${it.id}" !in s0.koSshSent && it.xpath !in koPages }
        }
        val docs = onDevice.keys.filter { !clips[it].isNullOrEmpty() || !marks[it].isNullOrEmpty() }
        if (docs.isEmpty()) return
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun time(sec: Long) = fmt.format(java.time.Instant.ofEpochSecond(sec.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000)).atZone(java.time.ZoneId.systemDefault()))
        fun key(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
        var hl = 0
        var bm = 0
        try {
            io.github.prithirajn.readync.source.KoSshClient(acct).connect().use { c ->
                val d = KoSshSync.probe(c, acct.koDir)
                if (!d.canImport) {
                    store.update { it.copy(koSshError = "KOReader ${d.version?.substringBefore('-') ?: ""} on ${d.deviceName} can't take highlights in. Update KOReader to 2025.04 or later.") }
                    return
                }
                for (doc in docs) {
                    val devicePath = onDevice[doc] ?: continue
                    // The book's file here (copied from the device, the very same file), to find the places.
                    if (KoPlacement.bookFor(store.snapshot, doc)?.sameFile != true) {
                        val bytes = c.readOrNull(devicePath) ?: continue
                        val (k, v) = io.github.prithirajn.readync.source.BookFiles.save(doc, bytes)
                        store.update { it.copy(koBooks = it.koBooks + (k to v)) }
                    }
                    val (book, _) = runCatching { koEpub(store.snapshot, doc) }.getOrNull() ?: continue
                    val have = store.snapshot.koClips.filter { it.document == doc }.map { key(it.text) }.filter { it.isNotEmpty() }
                    val items = ArrayList<KoSshSync.Item>()
                    val done = ArrayList<String>()
                    for (cl in clips[doc].orEmpty()) {
                        done += cl.id
                        val k = key(cl.text)
                        if (k.isEmpty() || have.any { it.contains(k) || k.contains(it) }) continue
                        val (_, p0, p1) = KoPlacement.koreaderPlace(book, cl, true) ?: continue
                        items += KoSshSync.Item(p0, p1, cl.text, time(cl.createdAt), cl.chapter, cl.note)
                    }
                    for (b in marks[doc].orEmpty()) {
                        done += "bm:$doc|${b.id}"
                        val p = KoPlacement.bookmarkPlace(book, b, true) ?: continue
                        val label = b.name?.trim()?.takeIf { it.isNotEmpty() } ?: b.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { it.take(80) + "\u2026" } ?: "Bookmark"
                        items += KoSshSync.Item(p, null, label, time(b.updatedAt))
                    }
                    if (items.isNotEmpty()) {
                        val path = KoSshSync.importPath(d, devicePath, doc)
                        val merged = KoSshSync.mergeImport(c.readOrNull(path)?.toString(Charsets.UTF_8), items, path)
                        if (merged != null) c.write(path, merged.toByteArray(Charsets.UTF_8))
                        hl += items.count { it.isHighlight }
                        bm += items.count { !it.isHighlight }
                    }
                    store.update { it.copy(koSshSent = it.koSshSent + done) }
                }
            }
        } catch (e: AuthException) {
            store.update { it.copy(koSshError = Health.describeKoSsh(e)) }
            return
        } catch (e: NetworkException) {
            return
        } catch (e: Exception) {
            store.update { it.copy(koSshError = Health.describeKoSsh(e)) }
            store.log(null, "KOReader over Wi-Fi: ${e.message}", error = true)
            return
        }
        val parts = listOfNotNull(
            hl.takeIf { it > 0 }?.let { "$it highlight${if (it == 1) "" else "s"}" },
            bm.takeIf { it > 0 }?.let { "$it bookmark${if (it == 1) "" else "s"}" },
        )
        if (parts.isNotEmpty()) store.log(null, parts.joinToString(" and ") + " from CrossPoint given to KOReader (in when you next open the book there)")
    }

    /** Copies the EPUBs of your library's books from KOReader's device here (the very same files). How many. */
    internal fun copyBooksFromKoSsh(onlyDoc: String? = null): Int {
        val s0 = store.snapshot
        val acct = s0.koSsh ?: throw ServiceException("Connect KOReader over Wi-Fi first")
        val wanted = s0.koSshBooks.entries.mapNotNull { (p, v) ->
            val id = v.substringAfterLast('|')
            if (s0.books.containsKey(id) && (onlyDoc == null || id == onlyDoc) && KoPlacement.bookFor(s0, id)?.sameFile != true) id to p else null
        }
        if (wanted.isEmpty()) return 0
        var n = 0
        io.github.prithirajn.readync.source.KoSshClient(acct).connect().use { c ->
            for ((doc, p) in wanted) {
                val bytes = c.readOrNull(p) ?: continue
                val (k, v) = io.github.prithirajn.readync.source.BookFiles.save(doc, bytes)
                store.update { it.copy(koBooks = it.koBooks + (k to v)) }
                n++
            }
        }
        return n
    }

    /**
     * Your CrossPoint bookmarks: for books read lately (and [also]), what changed since they were
     * last read, kept by book. A new one becomes a highlight of its page when that's switched on.
     */
    /**
     * Page bookmarks with services that keep them (Kavita): your CrossPoint bookmarks go there, and
     * ones made there come to CrossPoint (and so to the device and KOReader), each once. One isn't
     * added where the other side has a bookmark within a short way of it (the same page).
     */
    internal fun syncTrackerBookmarks() {
        val account = store.snapshot.account ?: return
        val client = CrossPointClient(account)
        for (t in Trackers.all) {
            if (!t.syncsBookmarks) continue
            val svc = store.snapshot.service(t.id)
            if (!svc.linked || !svc.enabled || svc.needsReauth || resting(t.id)) continue
            val session = Session(svc.credential)
            val s0 = store.snapshot
            val links = s0.links.values
                .filter { it.service == t.id && it.externalId != null && it.confirmed && it.source != LinkSource.NONE }
                .filter { l -> s0.books[l.document]?.let { it.origin == null && !it.held } == true }
                .sortedByDescending { s0.books[it.document]?.timestamp ?: 0L }
                .take(POSITIONS_PER_SYNC)
            var sent = 0; var came = 0; var gone = 0
            for (link in links) {
                if (timeUp()) return
                val doc = link.document
                val all = store.snapshot.cpBookmarks[doc] ?: emptyList()
                val mine = all.filter { !it.deleted && it.xpath != null }
                val theirs = try { t.bookmarks(session, link) } catch (e: AuthException) { throw e } catch (e: NetworkException) { return } catch (e: Exception) { continue }
                val key = "tbm:${t.id}:$doc"
                val done = store.snapshot.extras[key].orEmpty().split('\n').filter { it.isNotBlank() }.toMutableSet()
                fun pair(cpId: String, remoteId: String) { done += "pair:$cpId|$remoteId" }
                // The same element (a text node, a character offset or a "[1]" aside), or both at the
                // chapter's start: the same page near enough.
                fun norm(x: String) = x.substringBefore("/text()").replace(Regex("""\.\d+$"""), "").replace("[1]", "")
                fun near(a: String, b: String): Boolean {
                    val fa = io.github.prithirajn.readync.trackers.KavitaTracker.docFragment(a)
                    val fb = io.github.prithirajn.readync.trackers.KavitaTracker.docFragment(b)
                    if (fa == null || fa != fb) return false
                    return norm(a) == norm(b)
                }
                // Deleted on one side since they were paired: deleted on the other too (only pairs made here).
                val dropRemote = HashSet<String>(); val dropCp = HashSet<String>()
                for (p in done.filter { it.startsWith("pair:") }) {
                    val cpId = p.removePrefix("pair:").substringBefore('|')
                    val remoteId = p.substringAfter('|')
                    val cp = all.firstOrNull { it.id == cpId }
                    val there = theirs.any { it.id == remoteId }
                    try {
                        when {
                            cp?.deleted == true && there -> { t.deleteBookmark(session, link, remoteId); dropRemote += remoteId; done -= p; gone++ }
                            cp != null && !cp.deleted && !there -> { client.deleteBookmark(doc, cpId); dropCp += cpId; done -= p; gone++ }
                            cp?.deleted == true || (cp == null && !there) -> done -= p
                        }
                    } catch (e: AuthException) { throw e } catch (e: NetworkException) { return } catch (e: Exception) { }
                }
                val theirsNow = theirs.filter { it.id !in dropRemote }
                val mineNow = mine.filter { it.id !in dropCp }
                // Yours to there.
                for (b in mineNow) {
                    if ("cp:${b.id}" in done) continue
                    theirsNow.firstOrNull { near(it.xpath, b.xpath!!) }?.let { done += "cp:${b.id}"; pair(b.id, it.id); continue }
                    try {
                        val rid = t.addBookmark(session, link, b.xpath!!, b.name ?: b.summary)
                        done += "cp:${b.id}"; rid?.let { pair(b.id, it) }; sent++
                    } catch (e: AuthException) { throw e } catch (e: NetworkException) { return } catch (e: SkipException) { done += "cp:${b.id}" } catch (e: Exception) { }
                }
                // Theirs to CrossPoint (unless they came from here).
                for (rb in theirsNow) {
                    if ("t:${rb.id}" in done) continue
                    mineNow.firstOrNull { near(it.xpath!!, rb.xpath) }?.let { done += "t:${rb.id}"; pair(it.id, rb.id); continue }
                    val spine = io.github.prithirajn.readync.trackers.KavitaTracker.docFragment(rb.xpath)
                    val pct = runCatching {
                        val (book, _) = koEpub(store.snapshot, doc) ?: return@runCatching null
                        val starts = (0 until book.spine.size).map { book.chapter(it)?.length ?: 0 }.runningFold(0) { a, n -> a + n }
                        val ch = spine?.let { book.chapter(it) }
                        val off = ch?.offsetOf(rb.xpath) ?: 0
                        if (spine != null && starts.last() > 0) (starts[spine] + off).toDouble() / starts.last() else null
                    }.getOrNull() ?: store.snapshot.books[doc]?.percentage ?: 0.0
                    try {
                        val cpId = client.addBookmark(doc, rb.xpath, pct, (rb.title ?: "").take(45), spine)
                        done += "t:${rb.id}"; if (cpId.isNotBlank()) pair(cpId, rb.id); came++
                    } catch (e: AuthException) { throw e } catch (e: NetworkException) { return } catch (e: Exception) { }
                }
                store.update { st -> st.copy(extras = st.extras + (key to done.toList().takeLast(400).joinToString("\n"))) }
            }
            if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
            if (sent > 0) store.log(t.id, "$sent CrossPoint bookmark${if (sent == 1) "" else "s"} added in ${t.name}")
            if (came > 0) store.log(t.id, "$came ${t.name} bookmark${if (came == 1) "" else "s"} added to CrossPoint")
            if (gone > 0) store.log(t.id, "$gone bookmark${if (gone == 1) "" else "s"} deleted on one side, deleted on the other too")
        }
    }

    internal fun pullCpBookmarks(also: Collection<String> = emptyList(), full: Boolean = false) {
        val s0 = store.snapshot
        val account = s0.account ?: return
        val client = CrossPointClient(account)
        // The books read most lately whose position moved since they were last looked at (the device
        // sends a book's bookmarks when it syncs that book, which sends its position too), and each
        // of them again every half a day anyway; [also] always. Was all 25 every sync: up to 50
        // requests, minutes on a slow connection.
        val nowMs = System.currentTimeMillis()
        val recent = s0.books.values.filter { it.origin == null }.sortedByDescending { it.timestamp }.take(25)
            .filter { b ->
                s0.extras["bmSeen:${b.document}"] != b.timestamp.toString() ||
                    nowMs - (s0.extras["bookmarksChecked:${b.document}"]?.toLongOrNull() ?: 0L) > 12 * 3_600_000L
            }.map { it.document }
        val docs = (also.toList() + recent).distinct().take(25)
        val fresh = ArrayList<Pair<String, CrossPointClient.Bookmark>>()
        // New since "every bookmark highlights its page" was switched on (the ones before it stay bookmarks).
        val autoSince = store.snapshot.extras["bookmarkAutoSince"]?.toLongOrNull() ?: Long.MAX_VALUE
        var got = 0
        val hex32 = Regex("[0-9a-f]{32}")
        for (doc in docs) {
            if (timeUp() && doc !in also) break
            // The book under its own ID and the other IDs it's known by here (a copy merged into it).
            val ids = (listOf(doc) + (store.snapshot.books[doc]?.aliases ?: emptyList()).filter { hex32.matches(it) }).distinct()
            val items = ArrayList<CrossPointClient.Bookmark>()
            val cursors = HashMap<String, Long>()
            var failed = false
            for (id in ids) {
                val key = if (id == doc) doc else "$doc|$id"
                // The server's own clock only: a cursor from the phone's or the device's would skip some.
                // (Cursors saved before 4.29.3 could be ahead of the server's clock: read from the start once.)
                // Check again reads the book's whole list, so nothing a cursor skipped stays missing.
                val from = if (full && doc in also) 0L else if (s0.extras["bookmarkCursor"] == "2") store.snapshot.cpBookmarksAt[key] ?: 0L else 0L
                try {
                    val (list, until) = client.bookmarksSince(id, from)
                    items += list
                    // A little behind the server's "until": one uploaded later in that same second is still read next time.
                    cursors[key] = maxOf(from, until - 2)
                } catch (e: NetworkException) {
                    return
                } catch (e: AuthException) {
                    throw e
                } catch (e: Exception) {
                    failed = true
                    store.log(null, "${title(doc)}: couldn't read its bookmarks from CrossPoint (${e.message})", error = true)
                }
            }
            if (failed && items.isEmpty()) continue
            val known = (store.snapshot.cpBookmarks[doc] ?: emptyList()).map { it.id }.toSet()
            // Ones that came from KOReader (added there, given to CrossPoint) aren't made into highlights.
            val fromKo = (store.snapshot.koBookmarks[doc] ?: emptyList()).map { it.page }.toSet()
            for (bm in items) {
                if (!bm.deleted && bm.id !in known && bm.updatedAt >= autoSince && "$doc|${bm.id}" !in store.snapshot.bookmarkDone && bm.xpath !in fromKo) fresh += doc to bm
            }
            got += items.count { !it.deleted && it.id !in known }
            store.update { st ->
                // A whole list read (and read without a failure) is the server's list: replace, so its removals go too.
                val have = (if (full && doc in also && !failed) emptyMap() else (st.cpBookmarks[doc] ?: emptyList()).associateBy { it.id }).toMutableMap()
                for (bm in items) if (bm.deleted) have.remove(bm.id) else have[bm.id] = bm
                val list = have.values.sortedBy { it.percentage ?: 0.0 }
                st.copy(
                    cpBookmarks = if (list.isEmpty()) st.cpBookmarks - doc else st.cpBookmarks + (doc to list),
                    cpBookmarksAt = st.cpBookmarksAt + cursors,
                    extras = st.extras + ("bookmarksChecked:$doc" to System.currentTimeMillis().toString()) +
                        ("bmSeen:$doc" to (st.books[doc]?.timestamp ?: 0L).toString()),
                )
            }
        }
        if (s0.extras["bookmarkCursor"] != "2") store.update { it.copy(extras = it.extras + ("bookmarkCursor" to "2")) }
        if (got > 0) store.log(null, "$got new bookmark${if (got == 1) "" else "s"} from CrossPoint")
        if (fresh.isNotEmpty() && store.snapshot.bookmarkAutoHighlight) {
            var made = 0
            for ((doc, bm) in fresh) if (runCatching { highlightBookmarkPage(doc, bm) }.getOrDefault(false)) made++
            if (made > 0) store.log(null, "$made bookmark${if (made == 1) "" else "s"} turned into highlights of their page")
        }
    }

    /** The text of [b]'s page in the book's EPUB (as a CrossPoint device lays it out, near enough), or null without the file. */
    internal fun bookmarkPage(doc: String, b: CrossPointClient.Bookmark): BookmarkText? {
        val (book, _) = runCatching { koEpub(store.snapshot, doc) }.getOrNull() ?: return null
        val spineOf = Regex("""DocFragment\[(\d+)]""").find(b.xpath ?: "")?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: b.spine ?: return null
        val ch = book.chapter(spineOf) ?: return null
        // Where the page starts: the exact place, else the page's opening words (the device ends its
        // summary with "…" when it cuts it), else the page number the device gave in the chapter.
        val summary = b.summary?.trim()?.trimEnd('…', '.', ' ')?.takeIf { it.length >= 12 }
        val start = b.xpath?.let { runCatching { ch.offsetOf(it) }.getOrNull() }
            ?: summary?.let { sm ->
                listOf(sm, sm.take(80), sm.take(40)).distinct().firstNotNullOfOrNull { q ->
                    runCatching { io.github.prithirajn.readync.source.EpubText.find(book, q, spineOf) }.getOrNull()?.takeIf { p -> p.spine == spineOf }?.start
                }
            }
            ?: b.page?.let { pg -> b.pages?.takeIf { it > 0 && pg in 0 until it }?.let { (ch.length.toLong() * pg / it).toInt() } }
            ?: return null
        // How much a page holds: the chapter's length over the pages the device last split it into.
        val per = store.snapshot.account?.let { a -> runCatching { CrossPointClient(a).devicePages(doc) }.getOrNull() }
            ?.let { (sp, pages) -> book.chapter(sp)?.length?.div(pages) }?.coerceIn(150, 2500) ?: 600
        val end = minOf(ch.length, start + per)
        // Ends at the end of a word.
        var e = end
        while (e < ch.length && e < end + 40 && !ch.textOf(e - 1, e).isBlank()) e++
        return BookmarkText(spineOf, start, e, ch.textOf(start, e))
    }

    data class BookmarkText(val spine: Int, val start: Int, val end: Int, val text: String)

    /**
     * A highlight made from a bookmark's page (or part of it, [from] to [to] within the page's
     * text): added on CrossPoint on its exact words, so the device shows it, and from there to
     * KOReader and your trackers like any CrossPoint highlight. Without the book's file, [text] is
     * added under the bookmark's chapter. Ticks the bookmark off (and removes it, when set to).
     */
    internal fun highlightFromBookmark(doc: String, b: CrossPointClient.Bookmark, text: String, place: io.github.prithirajn.readync.source.EpubText.Place?, note: String?): Boolean {
        val account = store.snapshot.account ?: throw ServiceException("Sign in to CrossPoint first")
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length < 2) return false
        val now = System.currentTimeMillis() / 1000
        // Words from a photo or typed: put on their exact words when the book's file has them (once).
        val client = CrossPointClient(account)
        // Where the words are in Readync's copy, then where the device has them (left out when not sure).
        val place = runCatching {
            val (book, same) = koEpub(store.snapshot, doc) ?: return@runCatching null
            val near = Regex("""DocFragment\[(\d+)]""").find(b.xpath ?: "")?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: b.spine
            val here = place ?: io.github.prithirajn.readync.source.EpubText.find(book, clean, near) ?: return@runCatching null
            devicePlaces(doc, book, same, client, mapOf("x" to here))["x"]
        }.getOrElse { if (it is AuthException) throw it; null }
        val spine = place?.spine ?: Regex("""DocFragment\[(\d+)]""").find(b.xpath ?: "")?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: b.spine ?: 0
        val c = Clipping(id = "bm-${b.id}-$now", document = doc, text = clean, note = note?.trim()?.takeIf { it.isNotEmpty() }, chapter = null, createdAt = now, spine = spine)
        client.addClippings(doc, listOf(c), place?.let { mapOf(c.id to it) } ?: emptyMap())
        store.update { s -> s.copy(bookmarkDone = s.bookmarkDone + "$doc|${b.id}") }
        if (store.snapshot.bookmarkRemoveWhenDone) {
            runCatching { client.deleteBookmark(doc, b.id) }.onSuccess {
                store.update { s -> s.copy(cpBookmarks = s.cpBookmarks + (doc to (s.cpBookmarks[doc] ?: emptyList()).filter { it.id != b.id })) }
            }
        }
        return true
    }

    /** "Highlight this page" for bookmark [b]: its whole page. False without the book's file. */
    internal fun highlightBookmarkPage(doc: String, b: CrossPointClient.Bookmark): Boolean {
        val page = bookmarkPage(doc, b) ?: return false
        val t = page.text.trim()
        if (t.isEmpty()) return false
        val lead = page.text.length - page.text.trimStart().length
        val place = io.github.prithirajn.readync.source.EpubText.Place(page.spine, page.start + lead, page.start + lead + t.length)
        return highlightFromBookmark(doc, b, t, place, null)
    }

    /**
     * KOReader highlights from its sync plugins' files on WebDAV storage (Koofr…). Problems only
     * turn its light red; the rest of the sync carries on.
     */
    internal fun pullKoHighlights() {
        val stamps = HashMap<String, String>()
        val files = ArrayList<io.github.prithirajn.readync.source.KoFile>()
        val positions = ArrayList<io.github.prithirajn.readync.source.KoPosition>()
        val pagesBefore = store.snapshot.koPages
        // The sync plugins' files on WebDAV (Koofr…).
        store.snapshot.koHl?.let { account ->
            val client = io.github.prithirajn.readync.source.KoHighlightsClient(account)
            try {
                val folders = client.findFolders(store.snapshot.koHlFolders)
                if (folders.isEmpty()) {
                    store.update { it.copy(koHlOkAt = System.currentTimeMillis(), koHlError = Health.KOHL_NO_FILES) }
                } else {
                    files += client.files(folders, store.snapshot.koHlMods, stamps, positions)
                    store.update { s -> s.copy(koHlFolders = folders, koHlOkAt = System.currentTimeMillis(), koHlError = null) }
                }
                // A folder of your EPUBs there (for KOReader on another device): each new or changed one read once, for its IDs and title.
                store.snapshot.koDavBooks?.let { folder ->
                    val listed = client.epubs(folder)
                    val old = store.snapshot.koBooks
                    val books = HashMap(old.filterKeys { !it.startsWith("dav:") })
                    var downloads = 0
                    for (e in listed) {
                        val key = "dav:" + e.path
                        val stamp = (e.modified ?: "") + "|0"
                        val prev = old[key]
                        // Read before story links were looked for: read once more for that.
                        if (prev != null && prev.substringBeforeLast('|') == stamp && store.snapshot.koStoryLinks.containsKey(prev.substringAfterLast('|'))) { books[key] = prev; continue }
                        if (downloads >= DAV_BOOKS_PER_SYNC) continue // the rest next time
                        val bytes = runCatching { client.bytes(e.path) }.getOrNull() ?: continue
                        downloads++
                        val id = io.github.prithirajn.readync.source.EpubText.partialMd5(bytes.size.toLong()) { o, n -> bytes.copyOfRange(o.toInt(), o.toInt() + n) }
                        books[key] = "$stamp|$id"
                        // Its title now, while it's here, and a web novel's story link.
                        val info = io.github.prithirajn.readync.source.EpubText.info(bytes)
                        val value = (info.title ?: e.path.substringAfterLast('/').substringBeforeLast('.')) + "\t" + (info.creator ?: "")
                        val story = info.storyLink?.let { it + "\t" + (info.chapters ?: "") } ?: ""
                        store.update { it.copy(
                            koTitles = it.koTitles + mapOf(id to value, KoPlacement.fileId(e.path) to value),
                            koStoryLinks = it.koStoryLinks + mapOf(id to story, KoPlacement.fileId(e.path) to story),
                        ) }
                    }
                    if (books != old) store.update { it.copy(koBooks = books) }
                }
            } catch (e: Exception) {
                store.update { it.copy(koHlError = Health.describeKoHl(e)) }
                store.log(null, "KOReader highlights: ${e.message}", error = true)
            }
        }
        // KOReader's own sidecar files, from a folder on this device.
        store.snapshot.koLocal?.let { tree ->
            try {
                val read = io.github.prithirajn.readync.source.KoSidecar.reader ?: throw IllegalStateException("Folder access isn't available")
                val raws = read(tree, store.snapshot.koHlMods, stamps)
                files += raws.mapNotNull { io.github.prithirajn.readync.source.KoSidecar.parse(it.path, it.text) }
                // Where KOReader on this device is in each book (when it isn't syncing that anywhere).
                positions += raws.mapNotNull { io.github.prithirajn.readync.source.KoSidecar.position(it.path, it.text, it.modified) }
                // The EPUBs next to them, by KOReader document ID, for putting highlights on their exact words.
                val idOf = io.github.prithirajn.readync.source.KoSidecar.bookId
                val found = io.github.prithirajn.readync.source.KoSidecar.books
                if (idOf != null) {
                    val old = store.snapshot.koBooks
                    // This folder's books worked out again; ones from WebDAV are kept as they are.
                    val books = KoPlacement.refresh(old.filterKeys { it.startsWith("local:") }, found) { idOf(tree, it) } + old.filterKeys { !it.startsWith("local:") }
                    if (books != old) store.update { it.copy(koBooks = books) }
                }
                // Each book's title and author: from its sidecar, else from the EPUB itself (read once).
                val titles = HashMap(store.snapshot.koTitles)
                for (f in files) {
                    val t = f.title ?: continue
                    // Under both IDs a reader might use for it: by content, and by file name.
                    for (id in KoHighlightSync.idsOf(f)) titles[id] = t + "\t" + (f.author ?: "")
                }
                val bytesOf = io.github.prithirajn.readync.source.KoSidecar.bookBytes
                if (bytesOf != null) for ((path, v) in store.snapshot.koBooks.filterKeys { it.startsWith("local:") }) {
                    val id = v.substringAfterLast('|')
                    val byName = KoPlacement.fileId(path)
                    if (titles.containsKey(id) && titles.containsKey(byName)) continue
                    val known = titles[id] ?: titles[byName]
                    val value = known ?: runCatching { bytesOf(tree, path)?.let { io.github.prithirajn.readync.source.EpubText.metadata(it) } }.getOrNull()
                        ?.let { (t, a) -> (t ?: path.substringAfterLast('/').substringBeforeLast('.')) + "\t" + (a ?: "") } ?: continue
                    titles[id] = value
                    titles[byName] = value
                }
                if (titles != store.snapshot.koTitles) store.update { it.copy(koTitles = titles) }
                // Web novels among them: each EPUB looked inside once for its story's link (a few per sync).
                if (bytesOf != null) {
                    val links = HashMap(store.snapshot.koStoryLinks)
                    var looked = 0
                    for ((path, v) in store.snapshot.koBooks.filterKeys { it.startsWith("local:") }) {
                        val id = v.substringAfterLast('|')
                        if (links.containsKey(id) || looked >= STORY_LOOKS_PER_SYNC) continue
                        looked++
                        val info = runCatching { bytesOf(tree, path)?.let { io.github.prithirajn.readync.source.EpubText.info(it) } }.getOrNull() ?: continue
                        val story = info.storyLink?.let { it + "\t" + (info.chapters ?: "") } ?: ""
                        links[id] = story
                        links[KoPlacement.fileId(path)] = story
                    }
                    if (links != store.snapshot.koStoryLinks) store.update { it.copy(koStoryLinks = links) }
                }
                val any = stamps.keys.any { it.startsWith("local:") }
                store.update { it.copy(koLocalOkAt = System.currentTimeMillis(), koLocalError = if (any) null else Health.KOLOCAL_NO_FILES) }
            } catch (e: Exception) {
                store.update { it.copy(koLocalError = e.message ?: "Couldn't read that folder") }
                store.log(null, "KOReader folder: ${e.message}", error = true)
            }
        }
        // KOReader on another device (Kindle, Kobo…), over its own SSH server.
        store.snapshot.koSsh?.takeIf { it.enabled }?.let { acct -> readKoSsh(acct, files, positions, stamps) }
        if (files.isEmpty() && stamps.isEmpty()) return
        var r: KoHighlightSync.Result? = null
        var m: KoHighlightSync.Moved? = null
        store.update { s0 ->
            // Where KOReader is (AnnotationSync's position files) first, so its books are here for their highlights.
            val moved = KoHighlightSync.applyPositions(s0, positions).also { m = it }
            val s = moved.snapshot
            val res = KoHighlightSync.apply(s, files).also { r = it }
            // Files that matched no book are read again next time (a book or its title may have arrived).
            res.snapshot.copy(koHlMods = s.koHlMods + stamps - res.unmatchedPaths.toSet() - moved.unmatchedPaths.toSet())
        }
        // Highlights read before their book's page count was known: their files are read again next time, to place them.
        store.snapshot.let { s1 ->
            val learned = s1.koPages.filter { (d, n) -> pagesBefore[d] != n }.keys
            val unplacedDocs = s1.koClips.filter { it.percent == null && !KoHighlightSync.isNote(it.id) && it.document in learned }.map { it.document }.toSet()
            if (unplacedDocs.isNotEmpty()) {
                val paths = s1.koHlDocs.filterValues { it in unplacedDocs }.keys
                if (paths.any { it in s1.koHlMods }) store.update { it.copy(koHlMods = it.koHlMods - paths) }
            }
        }
        m?.let { mv ->
            if (mv.added > 0) store.log(null, "${mv.added} book${if (mv.added == 1) "" else "s"} added from KOReader")
            if (mv.moved > 0) store.log(null, "${mv.moved} book${if (mv.moved == 1) "" else "s"} moved ahead from KOReader")
        }
        val res = r ?: return
        if (res.added > 0) store.log(null, "${res.added} new highlight${if (res.added == 1) "" else "s"} from KOReader")
        if (res.created > 0) store.log(null, "${res.created} book${if (res.created == 1) "" else "s"} added from KOReader highlights (not sent to trackers until you turn them on)")
    }

    /**
     * Reads Kindle books, Whispersync positions, and notebook highlights from read.amazon.in/.com.
     * Direct Kindle progress takes precedence over Goodreads.
     */
    internal fun pullKindle(force: Boolean = false) {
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
            val items: List<io.github.prithirajn.readync.trackers.LibraryBook> = client.library()
            val currentBooks = store.snapshot.books
            // Highlights fetched this time (document -> all of that book's), and what they were fetched for.
            val fetchedClips = HashMap<String, List<Clipping>>()
            val seenNow = HashMap<String, String>()
            val lengthsNow = HashMap<String, Int>()
            if (account.syncHighlights) {
                val seen = store.snapshot.kindleSeen
                val sec0 = startedAt / 1000
                for (item in items) {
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
                    val bestPrevPct = if (rereading) existing!!.percentage else maxOf(existing?.percentage ?: 0.0, oldKindle?.percentage ?: 0.0)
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
                        review = existing?.review ?: oldKindle?.review,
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

    /** Kept for callers of the old name: manga and comics from every source. */
    internal fun pullMihon() = pullManga()

    /** Mihon's newest backup in the chosen folder, or null when there's none set (errors noted). */
    private fun readMihon(): List<io.github.prithirajn.readync.source.MihonBackup.Series>? {
        val src = store.snapshot.mihon ?: return null
        if (!src.enabled) return null
        val reader = io.github.prithirajn.readync.source.MihonBackup.reader ?: return null
        return try {
            val (name, at, bytes) = reader(src.folder)
                ?: throw ServiceException("No Mihon backup in that folder yet. In Mihon: More \u2192 Settings \u2192 Data and storage \u2192 Automatic backups.")
            val all = io.github.prithirajn.readync.source.MihonBackup.parse(bytes)
            store.update { it.copy(mihon = src.copy(backupName = name, backupAt = at), mihonOkAt = System.currentTimeMillis(), mihonError = null) }
            all
        } catch (e: Exception) {
            val msg = when (e) {
                is IllegalArgumentException -> "That folder's newest file isn't a Mihon backup."
                else -> e.message ?: "Couldn't read Mihon's backup"
            }
            store.update { it.copy(mihonError = msg) }
            store.log("mihon", "Mihon: $msg", error = true)
            null
        }
    }

    /** Your AniList manga list (what Mihon on any device has sent there), or null when not linked or reading is off. */
    private fun readAniList(): List<io.github.prithirajn.readync.source.AniList.Entry>? {
        val al = store.snapshot.anilist ?: return null
        if (!al.read) return null
        return try {
            val list = io.github.prithirajn.readync.source.AniList.list(al.token, al.userId)
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(anilistOkAt = System.currentTimeMillis(), anilistError = null)) }
            list
        } catch (e: AuthException) {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(anilistError = "AniList signed you out; sign in again.")) }
            store.log("anilist", "AniList: signed out; sign in again", error = true)
            null
        } catch (e: Exception) {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(anilistError = e.message ?: "Couldn't reach AniList")) }
            store.log("anilist", "AniList: ${e.message ?: "couldn't reach it"}", error = true)
            null
        }
    }

    /** A MyAnimeList access token that works now (renewed with the refresh token when it's about to run out). */
    private fun malToken(): String? {
        val m = store.snapshot.mal ?: return null
        if (m.expiresAt - 3600 > System.currentTimeMillis() / 1000) return m.token
        val t = io.github.prithirajn.readync.source.MyAnimeList.refresh(m.clientId, m.refresh)
        store.update { s -> s.copy(mangaLinks = s.mangaLinks.copy(mal = s.mal?.copy(token = t.access, refresh = t.refresh.ifBlank { m.refresh }, expiresAt = t.expiresAt))) }
        return t.access
    }

    /** Your MyAnimeList manga list, or null when not linked or reading is off. */
    private fun readMal(): List<io.github.prithirajn.readync.source.MyAnimeList.Entry>? {
        val m = store.snapshot.mal ?: return null
        if (!m.read) return null
        return try {
            val list = io.github.prithirajn.readync.source.MyAnimeList.list(malToken() ?: return null)
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(malOkAt = System.currentTimeMillis(), malError = null)) }
            list
        } catch (e: AuthException) {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(malError = "MyAnimeList signed you out; sign in again.")) }
            store.log("myanimelist", "MyAnimeList: signed out; sign in again", error = true)
            null
        } catch (e: Exception) {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(malError = e.message ?: "Couldn't reach MyAnimeList")) }
            store.log("myanimelist", "MyAnimeList: ${e.message ?: "couldn't reach it"}", error = true)
            null
        }
    }

    /**
     * Chapters read here (in Mihon on this phone, or on AniList), to MyAnimeList (never back). A
     * series that came from your MAL list is already there, and one MAL is already past isn't sent.
     */
    private fun sendMal(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
        val m = store.snapshot.mal ?: return
        if (!m.send || s.origin == "myanimelist") return
        val chapter = s.chapters.filter { it.read && !it.url.startsWith("mal:") }.mapNotNull { it.number }.maxOrNull()?.toInt() ?: return
        if (s.comic == true) return // MyAnimeList doesn't list Western comics
        val known = s.tracking.firstOrNull { it.trackerId == io.github.prithirajn.readync.source.MihonBackup.MYANIMELIST }?.lastChapter?.toInt() ?: 0
        if (maxOf(store.snapshot.malSent[s.key] ?: 0, known) >= chapter) return
        try {
            val token = malToken() ?: return
            val id = store.snapshot.malSeries[s.key] ?: s.malId ?: run {
                val missKey = "mal|" + s.key
                val missed = store.snapshot.mangaMissing[missKey]?.let { System.currentTimeMillis() / 1000 - it < MANGA_RETRY_DAYS * DAY } == true
                if (missed || !mayLookUp()) return
                mangaLookups++
                io.github.prithirajn.readync.source.MyAnimeList.find(token, s.title).also { found ->
                    if (found == null) store.update { it.copy(mangaMissing = it.mangaMissing + (missKey to System.currentTimeMillis() / 1000)) }
                }
            }
            if (id == null) { store.log("myanimelist", "\u201C${s.title}\u201D isn't on MyAnimeList under that title"); return }
            io.github.prithirajn.readync.source.MyAnimeList.setProgress(token, id, chapter)
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(malSeries = it.malSeries + (s.key to id), malSent = it.malSent + (s.key to chapter), malOkAt = System.currentTimeMillis(), malError = null)) }
            store.log("myanimelist", "\u201C${s.title}\u201D: chapter $chapter")
        } catch (e: AuthException) {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(malError = "MyAnimeList signed you out; sign in again.")) }
            throw e
        }
    }

    /**
     * Manga and comics, from Mihon's backup on this phone and your AniList list (which Mihon on any
     * device keeps up to date), merged per series. Manga becomes volumes: MangaDex says which
     * chapters each volume holds, and each volume you're in, finished lately, or already have here
     * becomes a book at its share read ("Chainsaw Man, Vol. 5" at 49%). Western comics become one
     * book per issue ("Saga #54"). Your trackers get them; MangaUpdates and AniList get the chapter.
     */
    internal fun pullManga() {
        mangaDeadline = System.currentTimeMillis() + MANGA_BUDGET_MS
        mangaLookups = 0
        val mihon = readMihon()
        val anilist = readAniList()
        val malList = readMal()
        val logged = store.snapshot.logged
        if (mihon == null && anilist == null && malList == null && logged.isEmpty()) return
        val all = MangaSources.withLogged(MangaSources.withMalList(MangaSources.merge(mihon.orEmpty(), anilist.orEmpty()), malList.orEmpty()), logged)
        val now = System.currentTimeMillis() / 1000
        val docs = store.snapshot.books.keys
        val here = docs.filter { it.startsWith("manga:") }.map { it.substringAfter("manga:").substringBefore(":v") }.toSet()
        val comicsHere = docs.filter { it.startsWith("comic:") }.map { it.substringAfter("comic:").substringBefore(":") }.toSet()
        val active = all.filter { s ->
            s.chapters.any { it.started } &&
                ((s.lastReadAt ?: 0L) >= now - MANGA_ACTIVE_DAYS * DAY || store.snapshot.mangaMaps[s.key]?.mangadexId in here || comicId(s) in comicsHere)
        }
        val docsToQueue = LinkedHashSet<String>()
        var moved = 0
        // What's been read of each series, for its volumes' issue and chapter lists.
        store.update { st -> st.copy(seriesRead = st.seriesRead + active.associate { s -> s.key to seriesReadOf(s) }) }
        for (s in active) {
            if (ComicIssues.isComic(s)) {
                val id = comicId(s)
                val cm = comicMap(s, now, mayLookUp()) { mangaLookups++ }
                if (cm != null) {
                    val pages = store.snapshot.pagesPer[s.key] ?: ComicIssues.TYPICAL_ISSUE_PAGES
                    moved += applyMangaBooks(s, ComicIssues.volumes(cm, s.chapters, pages), docsToQueue, comic = false,
                        docOf = { "comic:$id:v${it.volume}" }, titleOf = { MangaVolumes.title(s.title, it.volume) },
                        numbersOf = { p -> cm.volumes.firstOrNull { it.number == p.volume }?.issues.orEmpty() })
                    // Issues not collected yet stay single issues until their volume is out.
                    if (cm.exact) moved += applyMangaBooks(s, ComicIssues.uncollected(cm, s.chapters, pages), docsToQueue, comic = true, docOf = { "comic:$id:${it.volume}" }, titleOf = { ComicIssues.title(s.title, it.volume) })
                    // A single issue that's now counted in its volume isn't a book of its own any more.
                    val collected = cm.volumes.flatMap { it.issues }.toSet()
                    store.update { st ->
                        val gone = st.books.keys.filter { k ->
                            k.startsWith("comic:$id:") && !k.startsWith("comic:$id:v") && k.substringAfterLast(':').toDoubleOrNull() in collected && st.books[k]?.origin in MANGA_ORIGINS
                        }.toSet()
                        if (gone.isEmpty()) st else st.copy(books = st.books - gone, links = st.links.filterValues { it.document !in gone }, pending = st.pending.filterValues { it.document !in gone })
                    }
                }
            } else {
                val furthest = s.chapters.filter { it.started }.mapNotNull { it.number }.maxOrNull() ?: 0.0
                val pages = store.snapshot.pagesPer[s.key] ?: MangaVolumes.TYPICAL_CHAPTER_PAGES
                val estId = "x" + java.lang.Long.toString(s.key.hashCode().toLong() and 0xffffffffL, 36)
                var map = store.snapshot.mangaMaps[s.key]
                val custom = store.snapshot.comicCustom[s.key]
                if (custom != null) {
                    // Your own chapters-per-volume beat MangaDex and the estimate.
                    map = MangaVolumes.fromCustom(map?.takeIf { !it.estimated && it.source != "you" }?.mangadexId ?: estId, s.title, custom, furthest)
                    val m = map
                    store.update { st -> st.copy(mangaMaps = st.mangaMaps + (s.key to m)) }
                } else {
                    // Looked up when there's none yet, it's an estimate, or you've read past its last volume a while (a new one may be out).
                    val stale = map == null || map.estimated || map.source == "you" ||
                        (furthest > (map.lastChapter ?: 0.0) + 1e-6 && now - map.at >= COMIC_RECHECK_DAYS * DAY)
                    val missed = store.snapshot.mangaMissing[s.key]?.let { now - it < MANGA_RETRY_DAYS * DAY } == true
                    if (stale && !missed && mayLookUp()) {
                        mangaLookups++
                        val found = io.github.prithirajn.readync.source.MangaDex.find(s.title, s.anilistId, s.malId, s.mangaUpdatesId)
                            ?: s.otherTitles.asSequence().take(3).firstNotNullOfOrNull { io.github.prithirajn.readync.source.MangaDex.find(it, s.anilistId, s.malId, s.mangaUpdatesId) }
                        val fresh = found?.let { (id, t) -> io.github.prithirajn.readync.source.MangaDex.volumes(id, t) }
                        if (fresh != null) {
                            map = fresh
                            store.update { st -> st.copy(mangaMaps = st.mangaMaps + (s.key to fresh), mangaMissing = st.mangaMissing - s.key) }
                        } else {
                            store.update { st -> st.copy(mangaMissing = st.mangaMissing + (s.key to now)) }
                            if (map == null || map.estimated) store.log(s.origin, "\u201C${s.title}\u201D: MangaDex doesn't list its volumes; counted as ${MangaVolumes.TYPICAL_PER_VOLUME} chapters a volume for now (change it on a volume's page)")
                        }
                    }
                    if (map == null || map.estimated) {
                        // MangaDex hasn't got it: so many chapters a volume, until it does or you set them.
                        map = MangaVolumes.estimate(estId, s.title, furthest, MangaVolumes.TYPICAL_PER_VOLUME, now)
                        val m = map
                        store.update { st -> st.copy(mangaMaps = st.mangaMaps + (s.key to m)) }
                    }
                }
                val m = map!!
                moved += applyMangaBooks(s, MangaVolumes.of(m, s.chapters, pages), docsToQueue, comic = false, docOf = { "manga:${m.mangadexId}:v${it.volume}" }, titleOf = { MangaVolumes.title(s.title, it.volume) },
                    numbersOf = { p -> m.volumes.firstOrNull { it.number == p.volume }?.chapters?.map { it.number }.orEmpty() })
                // Chapters out but not yet in a volume: shown toward the volume to come, sent once it's out.
                if (!m.estimated && m.source != "you") {
                    moved += applyMangaBooks(s, MangaVolumes.upcoming(m, s.chapters, pages), docsToQueue, comic = false, held = true,
                        docOf = { "manga:${m.mangadexId}:v${it.volume}" }, titleOf = { MangaVolumes.title(s.title, it.volume) })
                }
            }
            sendChapterTrackers(s)
        }
        if (docsToQueue.isNotEmpty()) {
            val snap = store.snapshot
            for (tr in Trackers.all) if (snap.service(tr.id).let { it.linked && it.enabled }) queue(store, tr.id, docsToQueue)
        }
        runCatching { adoptTrackerNames(store) }
        if (moved > 0) store.log(if (mihon != null) "mihon" else if (anilist != null) "anilist" else "logged", "$moved manga volume${if (moved == 1) "" else "s"} or comic issue${if (moved == 1) "" else "s"} moved ahead")
    }

    /**
     * A comic's collected volumes: your own issues-a-volume when you set one; else what Hardcover's
     * volumes say they collect (looked up again once you've read past the last one, in case a new
     * volume is out); else six issues a volume.
     */
    private fun comicMap(
        s: io.github.prithirajn.readync.source.MihonBackup.Series,
        now: Long,
        mayLookUp: Boolean,
        lookedUp: () -> Unit,
    ): io.github.prithirajn.readync.source.ComicCollections.Map? {
        val furthest = ComicIssues.furthest(s.chapters) ?: return null
        val snap = store.snapshot
        // The volumes you set: carried on past your last one, the same size, as you read further.
        snap.comicCustom[s.key]?.let { mine ->
            val m = io.github.prithirajn.readync.source.ComicCollections.extend(mine, furthest).copy(title = s.title)
            store.update { it.copy(comicMaps = it.comicMaps + (s.key to m)) }
            return m
        }
        snap.comicPerVolume[s.key]?.let { per ->
            val m = io.github.prithirajn.readync.source.ComicCollections.estimate(s.title, furthest, per, now)
            store.update { it.copy(comicMaps = it.comicMaps + (s.key to m)) }
            return m
        }
        // A run of single issues taken for volumes (each "volume" one issue) isn't trusted.
        val have = snap.comicMaps[s.key]?.takeIf { it.exact && it.volumes.any { v -> v.issues.size > 1 } }
        val stale = have == null || (furthest > (have.lastIssue ?: 0.0) + 1e-6 && now - have.at >= COMIC_RECHECK_DAYS * DAY)
        val missed = snap.comicMissing[s.key]?.let { now - it < MANGA_RETRY_DAYS * DAY } == true
        val hc = snap.service("hardcover")
        val sq = snap.service("seekquel")
        val canHc = hc.linked && !hc.needsReauth
        val canSq = sq.linked && !sq.needsReauth
        if (stale && !missed && mayLookUp && (canHc || canSq)) {
            lookedUp()
            // Hardcover's series first; Seekquel's catalogue fills volumes Hardcover doesn't say (or has none).
            val fromHc = if (canHc) runCatching { io.github.prithirajn.readync.trackers.HardcoverTracker.comicVolumes(Session(hc.credential), s.title, now) }.getOrNull() else null
            val needSq = fromHc == null || (fromHc.lastIssue ?: 0.0) < furthest - 1e-6
            val fromSq = if (canSq && needSq) runCatching { io.github.prithirajn.readync.trackers.SeekquelTracker.comicVolumes(Session(sq.credential), s.title, now) }.getOrNull() else null
            val found = io.github.prithirajn.readync.source.ComicCollections.combine(fromHc, fromSq)?.copy(title = s.title)
            if (found != null) {
                store.update { it.copy(comicMaps = it.comicMaps + (s.key to found), comicMissing = it.comicMissing - s.key) }
                if (have == null) store.log(s.origin, "\u201C${s.title}\u201D: ${found.volumes.size} collected volume${if (found.volumes.size == 1) "" else "s"} found on ${io.github.prithirajn.readync.source.ComicCollections.sourceName(found)}")
                return found
            }
            if (have != null) store.update { it.copy(comicMaps = it.comicMaps + (s.key to have.copy(at = now))) }
            else store.update { it.copy(comicMissing = it.comicMissing + (s.key to now)) }
        }
        if (have != null) return have
        val guess = io.github.prithirajn.readync.source.ComicCollections.estimate(s.title, furthest, io.github.prithirajn.readync.source.ComicCollections.TYPICAL_PER_VOLUME, now)
        store.update { it.copy(comicMaps = it.comicMaps + (s.key to guess)) }
        return guess
    }

    /** Manga lookups this sync (MangaDex, Hardcover, finding a series on MangaUpdates or AniList) and when they stop. */
    private var mangaLookups = 0
    private var mangaDeadline = Long.MAX_VALUE

    /** Another lookup fits in this sync: few enough so far, and the manga step hasn't run long. The rest wait for the next sync. */
    private fun mayLookUp() = mangaLookups < MANGA_LOOKUPS_PER_RUN && System.currentTimeMillis() < mangaDeadline

    /** A comic series' id in its books' names: AniList's id when known, else one from its Mihon key. */
    private fun comicId(s: io.github.prithirajn.readync.source.MihonBackup.Series): String =
        s.anilistId?.let { "al$it" } ?: "m" + java.lang.Long.toString(s.key.hashCode().toLong() and 0xffffffffL, 36)

    private fun sendChapterTrackers(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
        runCatching { sendMangaUpdates(s) }
        runCatching { sendAniList(s) }
        runCatching { sendMal(s) }
    }

    /** Each volume (or issue) as a book here: new ones added, ones further along moved ahead. Returns how many moved. */
    private fun applyMangaBooks(
        s: io.github.prithirajn.readync.source.MihonBackup.Series,
        progress: List<MangaVolumes.Progress>,
        docsToQueue: MutableSet<String>,
        comic: Boolean,
        docOf: (MangaVolumes.Progress) -> String,
        titleOf: (MangaVolumes.Progress) -> String,
        /** A volume not out yet: kept here, not sent to trackers until it is. */
        held: Boolean = false,
        /** The chapters or issues in a volume, for its start and finish days from your log. */
        numbersOf: (MangaVolumes.Progress) -> List<Double> = { listOfNotNull(it.lastChapter) },
    ): Int {
        val now = System.currentTimeMillis() / 1000
        var moved = 0
        store.update { st ->
            val books = st.books.toMutableMap()
            val links = st.links.toMutableMap()
            val removed = HashMap(st.removedBooks)
            for (v in progress) {
                val doc = docOf(v)
                val title = titleOf(v)
                // Its days: started when its first issue was, finished when its last one was.
                val nums = numbersOf(v)
                val days = nums.mapNotNull { s.issueDates[it] }
                val startDay = days.mapNotNull { it.first ?: it.second }.minOrNull()
                val finishDay = if (v.finished) (nums.lastOrNull()?.let { s.issueDates[it]?.second } ?: days.mapNotNull { it.second }.maxOrNull()) else null
                val place = placeIn(s, v, comic || ComicIssues.isComic(s))
                val existing = books[doc] ?: books.values.firstOrNull { doc in it.aliases }
                    ?: books.values.firstOrNull { b ->
                        !b.held && b.title != null && (
                            if (comic) b.title.trim().equals(title, true)
                            else Matcher.sameBook(title, s.author, b.title, b.author) && Matcher.volume(b.title) == v.volume
                            )
                    }
                val recent = v.lastReadAt != null && v.lastReadAt >= now - MANGA_ACTIVE_DAYS * DAY
                if (existing == null && v.finished && !recent) continue // long-finished volumes aren't brought in
                // Removed from the library: stays removed unless you've read further in it since.
                val remPct = if (existing == null) removed[doc] else null
                if (remPct != null) {
                    if (v.percent <= remPct + 0.001) continue
                    removed.remove(doc)
                }
                val status = if (v.finished) ReadStatus.FINISHED else ReadStatus.READING
                if (existing == null) {
                    books[doc] = Book(
                        document = doc, title = title, author = s.author, percentage = v.percent, status = status,
                        timestamp = maxOf(now, v.lastReadAt ?: now), coverUrl = s.coverUrl, origin = s.origin,
                        startedAt = startDay,
                        finishedAt = if (v.finished) (finishDay ?: v.lastReadAt ?: now) else null,
                        place = if (held) place?.let { "$it \u00B7 volume not out yet" } else place, held = held,
                    )
                    if (!held) {
                        // New books start paused unless "Auto-sync new books" is on: you turn each on yourself.
                        if (st.settings.autoEnableNewBooks) docsToQueue += doc
                        else for (tr in Trackers.all) {
                            val key = Link.key(tr.id, doc)
                            if (links[key] == null) links[key] = Link(tr.id, doc, null, source = LinkSource.NONE, note = "Not synced")
                        }
                    }
                    moved++
                    continue
                }
                if (existing.held && existing.document == doc && existing.origin in MANGA_ORIGINS) {
                    if (held) {
                        // Still to come: follows the estimate as it is (it may shift when the volume's out).
                        books[doc] = existing.copy(percentage = v.percent, place = place?.let { "$it \u00B7 volume not out yet" }, timestamp = maxOf(existing.timestamp, v.lastReadAt ?: existing.timestamp))
                        continue
                    }
                    // The volume is out now: sent to your trackers from here on.
                    books[doc] = existing.copy(held = false, percentage = v.percent, status = if (v.finished) ReadStatus.FINISHED else ReadStatus.READING,
                        place = place, timestamp = maxOf(now, existing.timestamp + 1), startedAt = existing.startedAt ?: startDay,
                        finishedAt = if (v.finished) (finishDay ?: v.lastReadAt ?: now) else null)
                    docsToQueue += doc
                    moved++
                    continue
                }
                val ahead = v.percent > existing.percentage + 0.005 || (v.finished && existing.status != ReadStatus.FINISHED)
                var b = existing
                if (existing.document != doc && doc !in b.aliases) b = b.copy(aliases = b.aliases + doc)
                if (ahead || (b.place == null && place != null)) b = b.copy(place = place, coverUrl = b.coverUrl ?: s.coverUrl)
                if (ahead) {
                    val pct = maxOf(existing.percentage, v.percent)
                    val pages = b.pageCount
                    b = b.copy(
                        percentage = pct,
                        status = if (existing.status == ReadStatus.FINISHED || v.finished) ReadStatus.FINISHED else ReadStatus.READING,
                        timestamp = maxOf(now, existing.timestamp + 1),
                        pagesRead = if (pages != null && pages > 0) Math.round(pct * pages).toInt().coerceIn(0, pages) else b.pagesRead,
                        finishedAt = b.finishedAt ?: if (v.finished) (v.lastReadAt ?: now) else null,
                    )
                    docsToQueue += b.document
                    moved++
                }
                // The days you gave: the volume's start (its first issue's) and finish (its last issue's).
                val newStart = startDay?.takeIf { b.startedAt == null || it < b.startedAt!! }
                val newFinish = finishDay?.takeIf { b.status == ReadStatus.FINISHED && it != b.finishedAt }
                if (newStart != null || newFinish != null) {
                    b = b.copy(startedAt = newStart ?: b.startedAt, finishedAt = newFinish ?: b.finishedAt)
                    docsToQueue += b.document
                }
                books[b.document] = b
            }
            st.copy(books = books, links = links, removedBooks = removed)
        }
        return moved
    }

    /**
     * A series' volumes (number -> its chapters or issues), looked up the way a sync would, for
     * filling in the issues before the one you log. [key] is the series' key here.
     */
    fun volumesFor(key: String, title: String, comic: Boolean, upTo: Double): List<Pair<String, List<Double>>> {
        mangaDeadline = System.currentTimeMillis() + MANGA_BUDGET_MS
        mangaLookups = 0
        val now = System.currentTimeMillis() / 1000
        val src = key.substringBefore(':').toLongOrNull() ?: -3L
        val probe = io.github.prithirajn.readync.source.MihonBackup.Series(
            src, key.substringAfter(':'), title, null, null, true,
            listOf(io.github.prithirajn.readync.source.MihonBackup.Chapter("probe", if (comic) "#${ComicIssues.label(upTo)}" else "Chapter ${ComicIssues.label(upTo)}", upTo, false, 0, null, opened = true)),
            emptyList(), origin = "logged", comic = comic,
        )
        if (comic) return comicMap(probe, now, true) { mangaLookups++ }?.volumes?.map { it.number to it.issues }.orEmpty()
        val snap = store.snapshot
        val estId = "x" + java.lang.Long.toString(key.hashCode().toLong() and 0xffffffffL, 36)
        val m = snap.comicCustom[key]?.let { MangaVolumes.fromCustom(estId, title, it, upTo) }
            ?: snap.mangaMaps[key]?.takeIf { !it.estimated && (it.lastChapter ?: 0.0) >= upTo }
            ?: io.github.prithirajn.readync.source.MangaDex.find(title)?.let { (id, t) -> io.github.prithirajn.readync.source.MangaDex.volumes(id, t) }
                ?.also { found -> store.update { st -> st.copy(mangaMaps = st.mangaMaps + (key to found)) } }
            ?: MangaVolumes.estimate(estId, title, upTo, MangaVolumes.TYPICAL_PER_VOLUME, now)
        return m.volumes.map { v -> v.number to v.chapters.map { it.number } }
    }

    /** A series' chapters or issues read, and the one you're in. */
    private fun seriesReadOf(s: io.github.prithirajn.readync.source.MihonBackup.Series): io.github.prithirajn.readync.data.SeriesRead {
        val comic = ComicIssues.isComic(s)
        fun num(c: io.github.prithirajn.readync.source.MihonBackup.Chapter) = (if (comic) ComicIssues.issueNumber(c.name) else null) ?: c.number
        val read = s.chapters.filter { it.read }.mapNotNull { num(it) }.toSet()
        val cur = s.chapters.filter { !it.read && it.started }.mapNotNull { c -> num(c)?.takeIf { it !in read }?.let { it to c.lastPage + 1 } }.maxByOrNull { it.first }
        return io.github.prithirajn.readync.data.SeriesRead(io.github.prithirajn.readync.data.SeriesRead.ranges(read), cur?.first, cur?.second ?: 0)
    }

    /** Where you are in a volume: "Issue #50, page 12", "Chapter 44 read", or "Finished". */
    private fun placeIn(s: io.github.prithirajn.readync.source.MihonBackup.Series, v: MangaVolumes.Progress, comic: Boolean): String? {
        if (v.finished) return "Finished"
        val n = v.lastChapter ?: return null
        val word = if (comic) "Issue #" else "Chapter "
        val chs = s.chapters.filter { c -> ((if (comic) ComicIssues.issueNumber(c.name) else null) ?: c.number)?.let { kotlin.math.abs(it - n) < 1e-6 } == true }
        val label = word + ComicIssues.label(n)
        return when {
            chs.any { it.read } -> "$label read"
            chs.any { it.started } -> "$label, page ${chs.maxOf { it.lastPage } + 1}"
            else -> label
        }
    }

    /** The highest chapter you've read, to MangaUpdates (Reading list; never back). */
    private fun sendMangaUpdates(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
        val mu = store.snapshot.mangaUpdates ?: return
        if (!mu.enabled) return
        val chapter = s.chapters.filter { it.read }.mapNotNull { it.number }.maxOrNull()?.toInt() ?: return
        if ((store.snapshot.muSent[s.key] ?: 0) >= chapter) return
        try {
            val id = store.snapshot.muSeries[s.key] ?: s.mangaUpdatesId ?: run {
                val missKey = "mu|" + s.key
                val missed = store.snapshot.mangaMissing[missKey]?.let { System.currentTimeMillis() / 1000 - it < MANGA_RETRY_DAYS * DAY } == true
                if (missed || !mayLookUp()) return
                mangaLookups++
                io.github.prithirajn.readync.source.MangaUpdates.find(s.title).also { found ->
                    if (found == null) store.update { it.copy(mangaMissing = it.mangaMissing + (missKey to System.currentTimeMillis() / 1000)) }
                }
            }
            if (id == null) { store.log("mangaupdates", "\u201C${s.title}\u201D isn't on MangaUpdates under that title"); return }
            io.github.prithirajn.readync.source.MangaUpdates.setChapter(mu.token, id, chapter)
            store.update { it.copy(muSeries = it.muSeries + (s.key to id), muSent = it.muSent + (s.key to chapter), mangaUpdatesOkAt = System.currentTimeMillis(), mangaUpdatesError = null) }
            store.log("mangaupdates", "\u201C${s.title}\u201D: chapter $chapter")
        } catch (e: AuthException) {
            store.update { it.copy(mangaUpdatesError = "MangaUpdates signed you out; sign in again.") }
            throw e
        }
    }

    /**
     * Chapters read in Mihon on this phone, to AniList (never back). A series that came from your
     * AniList list is already there, and one AniList is already past isn't sent.
     */
    private fun sendAniList(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
        val al = store.snapshot.anilist ?: return
        if (!al.send || s.origin == "anilist") return
        val chapter = s.chapters.filter { it.read && !it.url.startsWith("al:") }.mapNotNull { it.number }.maxOrNull()?.toInt() ?: return
        if (s.comic == true) return // AniList doesn't list Western comics
        val known = s.tracking.firstOrNull { it.trackerId == io.github.prithirajn.readync.source.MihonBackup.ANILIST }?.lastChapter?.toInt() ?: 0
        if (maxOf(store.snapshot.alSent[s.key] ?: 0, known) >= chapter) return
        try {
            val id = store.snapshot.alSeries[s.key] ?: s.anilistId ?: run {
                val missKey = "al|" + s.key
                val missed = store.snapshot.mangaMissing[missKey]?.let { System.currentTimeMillis() / 1000 - it < MANGA_RETRY_DAYS * DAY } == true
                if (missed || !mayLookUp()) return
                mangaLookups++
                io.github.prithirajn.readync.source.AniList.find(s.title, s.malId).also { found ->
                    if (found == null) store.update { it.copy(mangaMissing = it.mangaMissing + (missKey to System.currentTimeMillis() / 1000)) }
                }
            }
            if (id == null) { store.log("anilist", "\u201C${s.title}\u201D isn't on AniList under that title"); return }
            io.github.prithirajn.readync.source.AniList.setProgress(al.token, id, chapter)
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(alSeries = it.alSeries + (s.key to id), alSent = it.alSent + (s.key to chapter), anilistOkAt = System.currentTimeMillis(), anilistError = null)) }
            store.log("anilist", "\u201C${s.title}\u201D: chapter $chapter")
        } catch (e: AuthException) {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(anilistError = "AniList signed you out; sign in again.")) }
            throw e
        }
    }

    /**
     * What you're listening to on Audible: each title you've started and not finished (and any
     * already brought in, so finishing it is seen). A title that's already in the library (the
     * ebook on CrossPoint or Kindle, the same ISBN, or the same title and author) is that book, not
     * a second one: its position moves to Audible's when that's further along, and your trackers
     * are told. The reader itself isn't moved. Anything else comes in as an audiobook.
     */
    internal fun pullAudible() {
        val account = store.snapshot.audible ?: return
        if (!account.enabled) return
        val known = store.snapshot.books.values.flatMap { b -> (listOf(b.document) + b.aliases).filter { it.startsWith("audible:") } }
            .map { it.removePrefix("audible:") }.toSet()
        try {
            val lib = io.github.prithirajn.readync.source.AudibleClient(account).library(known)
            val sec = System.currentTimeMillis() / 1000
            val docsToQueue = LinkedHashSet<String>()
            var added = 0
            var moved = 0
            store.update { s ->
                val books = s.books.toMutableMap()
                val links = s.links.toMutableMap()
                val removed = HashMap(s.removedBooks)
                for (t in lib.titles) {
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
                        books[aDoc] = Book(
                            document = aDoc, title = t.title, author = t.author, percentage = t.percent, status = t.status,
                            timestamp = sec, coverUrl = t.coverUrl, origin = "audible", isbn = t.isbn,
                            finishedAt = if (t.status == ReadStatus.FINISHED) (t.finishedAt ?: sec) else null,
                            description = t.description, descriptionSource = t.description?.let { "Audible" },
                        )
                        // New books start paused unless "Auto-sync new books" is on, like the reader's.
                        if (s.settings.autoEnableNewBooks) docsToQueue += aDoc
                        else for (tr in Trackers.all) {
                            val key = Link.key(tr.id, aDoc)
                            if (links[key] == null) links[key] = Link(tr.id, aDoc, null, source = LinkSource.NONE, note = "Not synced")
                        }
                        continue
                    }
                    val doc = existing.document
                    val finished = existing.status == ReadStatus.FINISHED || t.status == ReadStatus.FINISHED
                    val ahead = t.percent > existing.percentage + 0.005
                    val becameFinished = t.status == ReadStatus.FINISHED && existing.status != ReadStatus.FINISHED
                    var b = existing
                    if (doc != aDoc && aDoc !in b.aliases) b = b.copy(aliases = b.aliases + aDoc)
                    if (ahead || becameFinished) {
                        moved++
                        val pct = maxOf(existing.percentage, t.percent)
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
                added.takeIf { it > 0 }?.let { "Brought in $it audiobook${if (it == 1) "" else "s"}" },
                moved.takeIf { it > 0 }?.let { "$it book${if (it == 1) "" else "s"} moved ahead on Audible" },
            )
            if (parts.isNotEmpty()) store.log("audible", parts.joinToString(" \u00B7 "))
        } catch (e: AuthException) {
            store.update { it.copy(audibleError = Health.describeAudible(e)) }
            store.log("audible", "Audible: sign in again", error = true)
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
    internal fun pullEverand() {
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
    internal fun pullHoopla() {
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
    internal fun pullLibby() {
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
                val existingBook = store.snapshot.books["libby:${item.titleId}"]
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
                        review = existing?.review ?: oldLibby?.review,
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
                store.log("libby", "Connected to $label (0 active loans found)")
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

    /**
     * Looks for a few books on the web novel sites each sync (the ones being read first): books
     * with no ISBN that aren't linked to a story yet and weren't searched lately. A clear match
     * becomes the book's story, marked as found so the book page offers to change it.
     */
    private fun findWebNovels() {
        io.github.prithirajn.readync.source.WebNovels.newRun()
        val deadline = System.currentTimeMillis() + WEB_SEARCH_BUDGET_MS
        val s0 = store.snapshot
        val todo = s0.books.values
            .filter { b -> b.title != null && b.isbn == null && !b.held && !b.isMangaOrComic && b.document !in s0.webNovels && webSearchDue(s0, b.document) }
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
    private fun fillPastBooks() {
        val s0 = store.snapshot
        val deadline = System.currentTimeMillis() + PAST_BOOKS_BUDGET_MS
        val done = s0.books.values
            .filter { (it.status == ReadStatus.FINISHED || it.status == ReadStatus.DNF) && it.title != null && !it.isMangaOrComic }
            .sortedByDescending { it.finishedAt ?: it.timestamp }
        val facts = done.filter { needsFacts(store.snapshot, it.document) }.take(PAST_BOOKS_PER_RUN)
        for (b in facts) {
            if (System.currentTimeMillis() > deadline || timeUp()) return
            runCatching { loadFacts(store, b.document) }
        }
        val details = done.filter { (it.pageCount == null || it.coverUrl == null) && needsDetails(store.snapshot, it) }.take(PAST_BOOKS_PER_RUN)
        for (b in details) {
            if (System.currentTimeMillis() > deadline || timeUp()) return
            runCatching { loadDetails(store, b.document) }
        }
    }

    /** Asks the server to look up covers for a few books that have none, newest first. */
    private fun fillCovers(client: CrossPointClient) {
        val missing = store.snapshot.books.values
            .filter { (it.origin == null || it.origin in setOf("kindle", "libby", "audible", "hoopla", "everand", "seekquel", "mihon", "anilist", "myanimelist", "logged") || it.origin?.startsWith(HistoryImport.ORIGIN_PREFIX) == true) && it.coverUrl == null && it.title != null && !it.detailsFetched && it.document !in coverTried }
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
                ?: continue
            store.update { s -> s.books[b.document]?.let { s.copy(books = s.books + (b.document to it.copy(coverUrl = url))) } ?: s }
        }
    }

    /** Sends every queued update, one tracker at a time (or for onlyDocument if specified). */
    private fun pushPending(onlyDocument: String? = null): Result {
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
                    if (System.currentTimeMillis() - p.queuedAt > MAX_AGE_DAYS * DAY * 1000) {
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
                client.putProgress(doc, b.percentage, b.timestamp, DEVICE_ID)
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

    private fun pushToKosync() {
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

    /** CrossPoint's highlights are kept here too, to show (and edit) under each book, and to send. */
    private fun refreshClips() {
        store.snapshot.account?.let { a ->
            runCatching { CrossPointClient(a).clippings() }.getOrNull()
                ?.let { cp -> store.update { s -> s.copy(cpClips = HighlightPosition.place(s, cp.filter { it.id !in s.clipHidden })) } }
        }
    }

    /** Deletes the tracker entries of highlights you deleted, where the tracker allows it. */
    private fun deleteHighlights() {
        val todo = store.snapshot.clipDeletes
        if (todo.isEmpty()) return
        for ((svcId, keys) in todo.groupBy { it.substringBefore('|') }) {
            val t = Trackers.byId(svcId)
            val svc = store.snapshot.service(svcId)
            if (t == null || !svc.linked) { store.update { s -> s.copy(clipDeletes = s.clipDeletes - keys.toSet()) }; continue }
            if (!svc.enabled || svc.needsReauth) continue
            val session = Session(svc.credential)
            for (key in keys) {
                try {
                    t.deleteHighlight(session, key.substringAfter('|'))
                    store.log(t.id, "Highlight deleted")
                } catch (e: NetworkException) {
                    continue // tried again next sync
                } catch (e: AuthException) {
                    store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
                    break
                } catch (e: Exception) {
                    store.log(t.id, "Highlight not deleted (${e.message}); delete it there", error = true)
                }
                store.update { s -> s.copy(clipDeletes = s.clipDeletes - key) }
            }
            if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
        }
    }

    private fun highlightsOn(t: Tracker, s: Snapshot): Boolean {
        val svc = s.service(t.id)
        return svc.linked && svc.enabled && !svc.needsReauth && svc.highlights &&
            t.highlights != HighlightSupport.NONE &&
            (t.highlights != HighlightSupport.PUBLIC_POST || svc.visibility == Visibility.PUBLIC || t.highlightsIgnoreVisibility)
    }

    /** Linked and able to take highlights, whether or not "Send highlights" is on (for one sent by hand). */
    private fun canTakeHighlights(t: Tracker, s: Snapshot): Boolean {
        val svc = s.service(t.id)
        return svc.linked && svc.enabled && !svc.needsReauth && t.highlights != HighlightSupport.NONE
    }

    /** A book's highlights not yet sent to [t] (not counting ones to send again), as you edited them. */
    private fun newHighlights(t: Tracker, document: String): List<io.github.prithirajn.readync.source.Clipping> {
        val s = store.snapshot
        if (!highlightsOn(t, s)) return emptyList()
        val since = s.service(t.id).highlightsSince
        val all = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips).filter { it.document == document && it.id !in s.clipHidden && !KoHighlightSync.isNote(it.id) }
            .map { Highlights.tidy(HighlightPosition.withPage(edited(it, s.clipEdits), s.books[it.document])) }
        val fresh = all
            .filter { val key = "${t.id}|${it.id}"; it.createdAt >= since && key !in s.sentClippings && key !in s.resend }
            // Waiting to be checked, marked not to send, or a spoiler held back from this tracker.
            .filter { !SpoilerCheck.blocked(s, it.id) && SpoilerCheck.prepare(t, s, it) != null }
        return onePerPassage(t, all, fresh)
    }

    /**
     * One post per passage on each tracker. The same words reaching here by another route
     * (CrossPoint's and KOReader's copies of one highlight, an echo of one sent across, Moon+…)
     * count as already sent there; a new copy that grew out of one since gone from the reader (the
     * highlight redrawn or extended) replaces that one's entry where the tracker can. Of several
     * copies arriving together, the earliest goes. Deleted highlights stay on trackers.
     */
    private fun onePerPassage(
        t: Tracker,
        all: List<io.github.prithirajn.readync.source.Clipping>,
        candidates: List<io.github.prithirajn.readync.source.Clipping>,
    ): List<io.github.prithirajn.readync.source.Clipping> {
        if (candidates.isEmpty()) return candidates
        val s = store.snapshot
        val prefix = "${t.id}|"
        val present = all.associateBy { it.id }
        val docs = candidates.map { it.document }.toSet()
        // What this tracker already has, per book: (clip id, its words then or now).
        val have = HashMap<String, MutableList<Pair<String, String>>>()
        for (k in s.sentClippings) {
            if (!k.startsWith(prefix)) continue
            val id = k.substring(prefix.length)
            val c = present[id] ?: continue
            if (c.document in docs) have.getOrPut(c.document) { ArrayList() } += id to Highlights.words(c.text)
        }
        // Gone ones (no longer on any reader) that this tracker has: only their stored words are left
        // ("document\u0001words"), so a redrawn copy in the same book can take over their entry.
        val gone = s.sentWords.mapNotNull { (id, v) ->
            val doc = v.substringBefore('\u0001')
            if (doc in docs && id !in present && "$prefix$id" in s.sentClippings) Triple(id, doc, v.substringAfter('\u0001')) else null
        }
        val out = ArrayList<io.github.prithirajn.readync.source.Clipping>()
        val dupes = HashMap<String, String>() // new id -> the id it's a copy of (already there)
        val grown = HashMap<String, String>() // new id -> the gone id it replaces
        for (c in candidates.sortedBy { it.createdAt }) {
            val w = Highlights.words(c.text)
            if (w.isEmpty()) { out += c; continue }
            val there = have[c.document]?.firstOrNull { Highlights.samePassage(it.second, w) }
            if (there != null) { dupes[c.id] = there.first; continue }
            // Arriving together with one already picked: the earlier goes, this one waits a sync (then it's a copy).
            if (out.any { it.document == c.document && Highlights.samePassage(Highlights.words(it.text), w) }) continue
            val was = gone.firstOrNull { (id, doc, words) -> doc == c.document && id !in grown.values && Highlights.samePassage(words, w) && s.clipRemote["$prefix$id"] != null }
            if (was != null && t.updatesHighlights) grown[c.id] = was.first
            out += c
        }
        if (dupes.isNotEmpty() || grown.isNotEmpty()) store.update { st ->
            var sent = st.sentClippings
            var remote = st.clipRemote
            var hashes = st.sentHash
            var resend = st.resend
            for ((id, of) in dupes) {
                sent = sent + "$prefix$id"
                st.clipRemote["$prefix$of"]?.let { remote = remote + ("$prefix$id" to it) }
                present[id]?.let { hashes = hashes + ("$prefix$id" to Highlights.fingerprint(it)) }
            }
            // Sent as a replacement of the gone one's entry (the "send again" path reads clipRemote).
            for ((id, of) in grown) {
                st.clipRemote["$prefix$of"]?.let { remote = remote + ("$prefix$id" to it) - "$prefix$of" }
                resend = resend + "$prefix$id"
            }
            st.copy(sentClippings = sent, clipRemote = remote, sentHash = hashes, resend = resend)
        }
        if (dupes.isNotEmpty()) store.log(t.id, "${dupes.size} highlight${if (dupes.size == 1) " was" else "s were"} already there from another reader; not sent twice")
        return out.filter { it.id !in grown }
    }

    /**
     * Highlights whose words or note changed since they went to [t] (edited here, or on the reader
     * with the same highlight kept): sent again, replacing the entry there, where [t] can update one.
     */
    private fun queueEdited(t: Tracker, all: List<io.github.prithirajn.readync.source.Clipping>) {
        if (!t.updatesHighlights) return
        val s = store.snapshot
        val changed = all.mapNotNull { c ->
            val key = "${t.id}|${c.id}"
            val was = s.sentHash[key] ?: return@mapNotNull null
            key.takeIf { was != Highlights.fingerprint(c) && key in s.sentClippings && key !in s.resend && s.clipRemote[key] != null }
        }
        if (changed.isNotEmpty()) store.update { it.copy(resend = it.resend + changed) }
    }

    private fun pushHighlights(onlyDocument: String? = null): Int {
        // Another phone sends (Readync on two phones): nothing goes out twice.
        if (!PostingDevice.isThis(store.snapshot)) return 0
        val s0 = store.snapshot
        // Trackers with "Send highlights" on, and ones a highlight was sent to by hand ("Post to Fable").
        val active = Trackers.all.filter { t ->
            (highlightsOn(t, s0) || (canTakeHighlights(t, s0) && s0.resend.any { it.startsWith("${t.id}|") })) &&
                // Resting after being busy: its highlights wait until that's over.
                (onlyDocument != null || !resting(t.id))
        }
        if (active.isEmpty()) return 0
        // CrossPoint's highlights and ones photographed from paper, as you edited them.
        val clips = (s0.cpClips + s0.paperClips + s0.kindleClips + s0.libbyClips + s0.hooplaClips + s0.everandClips + s0.moonClips + s0.historyClips + s0.koClips)
            // KOReader's notes on bookmarks have no passage: they stay here, not sent as quotes.
            .filter { it.id !in s0.clipHidden && (onlyDocument == null || it.document == onlyDocument) && !KoHighlightSync.isNote(it.id) }
            // Cleaned for the trackers: no invisible characters, HTML entities or stray tags.
            .map { Highlights.tidy(HighlightPosition.withPage(edited(it, s0.clipEdits), s0.books[it.document])) }
        if (clips.isEmpty()) return 0
        val sent = java.util.concurrent.atomic.AtomicInteger(0)
        // Every tracker at once; on each one the highlights still go out a few at a time, a little
        // apart, so the waits on one tracker don't hold up the others.
        inParallel(active) { t ->
            val svc = store.snapshot.service(t.id)
            val on = highlightsOn(t, store.snapshot)
            // CrossPoint's own highlights go from the server where it's linked there too (it has them; KOReader's and paper ones it doesn't).
            val cpIds = if (t.id in store.snapshot.serverLinked) store.snapshot.cpClips.map { it.id }.toSet() else emptySet()
            // Edited since sent: queued to replace the entry there.
            queueEdited(t, clips)
            // Fingerprints are taken from your words as they are here (not as made ready for this tracker, spoilers hidden…).
            val rawById = clips.associateBy { it.id }
            val snap = store.snapshot
            val fresh0 = clips.filter {
                val key = "${t.id}|${it.id}"
                it.id !in cpIds && (key in snap.resend || (on && it.createdAt >= svc.highlightsSince && key !in snap.sentClippings)) &&
                    // Refused 3 times (sent again by hand still tries).
                    ((snap.clipFails[key] ?: 0) < CLIP_TRIES || key in snap.resend)
            }
                // With Check highlights before sending: unchecked ones wait (one sent by hand goes anyway),
                // "don't send" ones stay here, and spoilers go as this tracker can take them (or not at all).
                .filter { "${t.id}|${it.id}" in snap.resend || !SpoilerCheck.blocked(snap, it.id) }
                .mapNotNull { SpoilerCheck.prepare(t, snap, it) }
            // Copies of a passage already there (from another reader) aren't posted again; sent-again ones go as they are.
            val (againFirst, newFirst) = fresh0.partition { "${t.id}|${it.id}" in snap.resend }
            val dedupedNew = onePerPassage(t, clips, newFirst)
            // A redrawn copy now takes over a gone one's entry: it moved to the "send again" list.
            val promoted = newFirst.filter { it !in dedupedNew && "${t.id}|${it.id}" in store.snapshot.resend }
            val fresh = againFirst + promoted + dedupedNew
            if (fresh.isEmpty()) return@inParallel
            val session = Session(svc.credential).also { it.visibility = svc.visibility }
            try {
                for ((doc, group) in fresh.groupBy { it.document }) {
                    val linkNow = store.snapshot.link(t.id, doc) ?: continue
                    if (linkNow.externalId == null || linkNow.source == LinkSource.NONE || !linkNow.confirmed) continue
                    val book = store.snapshot.books[doc]
                    val name = book?.displayTitle ?: doc
                    val pct = book?.percent ?: 0
                    val link = linkNow
                    // Each highlight at its own place in the book (26%, 28%…), never past where you are.
                    // Trackers other than Hardcover and Seekquel get them a few at a time, a little apart.
                    val byHand = t.id !in API_TRACKERS
                    fun at(c: io.github.prithirajn.readync.source.Clipping): Int =
                        c.percent?.let { Math.round(it * 100).toInt().coerceIn(0, 100) }?.coerceAtMost(pct) ?: pct
                    val (again, new) = group.partition { "${t.id}|${it.id}" in store.snapshot.resend }
                    val sortedNew = new.sortedWith(compareBy({ it.percent ?: 0.0 }, { it.createdAt }))
                        // A few per book per sync (counting every pass of this sync); the rest go on the next one.
                        .let { if (byHand) it.take((BY_HAND_PER_RUN - (byHandSent["${t.id}|$doc"] ?: 0)).coerceAtLeast(0)) else it }
                    var posted = 0
                    fun pace() { if (byHand && posted++ > 0) Thread.sleep(BY_HAND_GAP_MS + (Math.random() * BY_HAND_JITTER_MS).toLong()) }
                    // The position the last entry went out at: where the tracker's progress is left.
                    var lastAt: Int? = null
                    /**
                     * One highlight posted. One the tracker refuses (too long, characters it won't take)
                     * doesn't hold up the rest: a long one is tried again cut to $LONG_CLIP characters,
                     * and after $CLIP_TRIES syncs it's left out. A busy or rate-limited tracker stops for now.
                     */
                    fun post(c: io.github.prithirajn.readync.source.Clipping, clipPct: Int, previous: String?): kotlin.Result<String?> {
                        val key = "${t.id}|${c.id}"
                        fun transient(e: Exception) = e is AuthException || e is NetworkException ||
                            Regex("(?i)rate.?limit|busy|too many|try again|retry|timed? ?out|HTTP 5\\d\\d").containsMatchIn(e.message ?: "")
                        val first = try { return kotlin.Result.success(t.postHighlight(session, link, clipPct, c, previous)) } catch (e: Exception) { if (transient(e)) throw e; e }
                        if (c.text.length > LONG_CLIP) {
                            try {
                                val id = t.postHighlight(session, link, clipPct, c.copy(text = c.text.take(LONG_CLIP).trimEnd() + "\u2026"), previous)
                                store.log(t.id, "$name: a long highlight went cut to $LONG_CLIP characters (${t.name} didn't take it whole)")
                                return kotlin.Result.success(id)
                            } catch (e: Exception) { if (transient(e)) throw e }
                        }
                        val n = (store.snapshot.clipFails[key] ?: 0) + 1
                        store.update { s -> s.copy(clipFails = s.clipFails + (key to n), resend = s.resend - key) }
                        store.log(t.id, "$name: ${t.name} didn't take a highlight (${first.message})" + if (n >= CLIP_TRIES) "; left out from now on" else "; trying again next sync", error = true)
                        return kotlin.Result.failure(first)
                    }
                    val positions = ArrayList<Int>()
                    try {
                        // Sent again with no entry there to replace (no id, not keyed by ours): first look at
                        // what the tracker already has, so a note still there isn't doubled. A tracker that
                        // can't be read back gets none of these.
                        // Also one sent by hand for the first time (a single highlight, an older or a history
                        // one): where the tracker can be read back, it's looked for there first too, in case
                        // it was added there some other way. One never sent from here goes where it can't be read.
                        val unkeyed = again.filter { c ->
                            val k = "${t.id}|${c.id}"
                            store.snapshot.clipRemote[k] == null && !t.highlightsKeyedById &&
                                (k in store.snapshot.sentClippings || t.checksHighlights)
                        }
                        val there: String? = if (unkeyed.isNotEmpty() && t.checksHighlights) runCatching { t.existingHighlightTexts(session, link) }.getOrNull() else null
                        var alreadyThere = 0
                        var unread = 0
                        val againToSend = again.filter { c ->
                            if (c !in unkeyed) return@filter true
                            val neverSent = !Highlights.reallySent(store.snapshot, "${t.id}|${c.id}")
                            val go = if (there != null) !Highlights.foundIn(there, c.text) else neverSent && !t.checksHighlights
                            if (!go) {
                                if (there == null) unread++ else alreadyThere++
                                store.update { s -> s.copy(resend = s.resend - "${t.id}|${c.id}") }
                            }
                            go
                        }
                        if (alreadyThere > 0) store.log(t.id, "$name: $alreadyThere highlight${if (alreadyThere == 1) " is" else "s are"} still on ${t.name}, so not sent again")
                        if (unread > 0) store.log(t.id, "$name: couldn't read what's on ${t.name}, so $unread highlight${if (unread == 1) " wasn't" else "s weren't"} sent again (to avoid doubles)")
                        // Sent again: replace the earlier entry where the tracker allows, else post anew.
                        for (c in againToSend) {
                            pace()
                            val key = "${t.id}|${c.id}"
                            val previous = store.snapshot.clipRemote[key]
                            val clipPct = at(c)
                            val r = post(c, clipPct, previous)
                            if (r.isFailure) continue
                            val id = r.getOrNull()
                            // A new entry (not an edit of the old one in place) moves the progress there.
                            if (id == null || id != previous) lastAt = clipPct
                            record(key, id, rawById[c.id] ?: c)
                            val first = key !in store.snapshot.sentClippings && previous == null
                            val what = when {
                                previous != null && id == previous -> "highlight updated"
                                first -> "highlight sent"
                                else -> "highlight sent again"
                            }
                            store.log(t.id, "$name: $what")
                            recordSent(t.id, doc, SendEvent(at = System.currentTimeMillis(), other = what))
                            sent.incrementAndGet()
                        }
                        if (sortedNew.isNotEmpty()) {
                            if (t.oneEntryPerHighlight) {
                                // One entry each, in book order, with its id kept, so an edit can replace it later.
                                for (c in sortedNew) {
                                    pace()
                                    if (byHand) byHandSent["${t.id}|$doc"] = (byHandSent["${t.id}|$doc"] ?: 0) + 1
                                    val clipPct = at(c)
                                    val r = post(c, clipPct, null)
                                    if (r.isFailure) continue
                                    val id = r.getOrNull()
                                    record("${t.id}|${c.id}", id, rawById[c.id] ?: c)
                                    lastAt = clipPct
                                    positions += clipPct
                                }
                            } else {
                                t.postHighlights(session, link, pct, sortedNew)
                                store.update { s -> s.copy(sentClippings = s.sentClippings + sortedNew.map { "${t.id}|${it.id}" }) }
                                stampSent(t.id, sortedNew.map { rawById[it.id] ?: it })
                            }
                        }
                        // Entries that also set your progress (Goodreads, StoryGraph) went out at the
                        // highlights' own places: your real position goes last, so the tracker ends where you are.
                        val endedAt = lastAt
                        var restoredProgress: Int? = null
                        if (t.highlightEntriesSetProgress && endedAt != null) {
                            if (endedAt != pct) {
                                t.pushProgress(session, linkNow, pct, svc.visibility)
                                restoredProgress = pct
                                store.log(t.id, "$name: back to $pct% after the highlights")
                            }
                            store.snapshot.link(t.id, doc)?.let { curr -> store.putLink(curr.copy(lastPercent = pct)) }
                        }
                        if (sortedNew.isNotEmpty()) {
                            store.log(t.id, "$name: sent ${sortedNew.size} highlight${if (sortedNew.size == 1) "" else "s"}")
                            // "at 26%, 28%" where each went in as its own entry at its own place,
                            // followed by ", back to X%" if your real reading progress was restored.
                            val where = if (t.highlightEntriesSetProgress && positions.isNotEmpty()) {
                                val atStr = "at " + positions.distinct().joinToString(", ") { "$it%" }
                                if (restoredProgress != null) "$atStr, then your place ($restoredProgress%)" else atStr
                            } else null
                            recordSent(t.id, doc, SendEvent(at = System.currentTimeMillis(), highlights = sortedNew.size, other = where))
                            sent.addAndGet(sortedNew.size)
                        }
                    } catch (e: AuthException) {
                        throw e
                    } catch (e: NetworkException) {
                        throw e
                    } catch (e: Exception) {
                        store.log(t.id, "$name: highlights not sent (${e.message})", error = true)
                    }
                    Thread.sleep(PAUSE_MS)
                }
            } catch (e: AuthException) {
                store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
                store.log(t.id, e.message ?: "Sign in again", error = true)
            } catch (e: NetworkException) {
                netFail(t.id, "Couldn't reach ${t.name} for highlights; will retry", e)
            } finally {
                if (session.changed) {
                    val credential = session.encode()
                    store.updateService(t.id) { it.copy(credential = credential) }
                }
            }
        }
        return sent.get()
    }

    /** Marks one highlight sent to one tracker, keeping the entry's id there when it gave one. */
    private fun record(key: String, remoteId: String?, clip: io.github.prithirajn.readync.source.Clipping? = null) = store.update { s ->
        s.copy(
            sentClippings = s.sentClippings + key,
            resend = s.resend - key,
            clipRemote = if (remoteId != null) s.clipRemote + (key to remoteId) else s.clipRemote,
            sentHash = if (clip != null) s.sentHash + (key to Highlights.fingerprint(clip)) else s.sentHash,
            sentWords = if (clip != null) s.sentWords + (clip.id to clip.document + "\u0001" + Highlights.words(clip.text)) else s.sentWords,
        )
    }

    /** What went to [trackerId] for these highlights, so a later edit (or a redrawn copy) is noticed. */
    private fun stampSent(trackerId: String, clips: List<io.github.prithirajn.readync.source.Clipping>) = store.update { s ->
        s.copy(
            sentHash = s.sentHash + clips.associate { "$trackerId|${it.id}" to Highlights.fingerprint(it) },
            sentWords = s.sentWords + clips.associate { it.id to it.document + "\u0001" + Highlights.words(it.text) },
        )
    }

    private fun title(document: String) = store.snapshot.books[document]?.displayTitle ?: document

    /** Whether [trackerId] is resting after being busy (see [rest]). */
    private fun resting(trackerId: String) = (busyUntil[trackerId] ?: 0L) > System.currentTimeMillis()

    /** What a send to a tracker depends on: when any of it changes mid-send, the update stays queued. */
    private fun sendSignature(b: Book?): List<Any?> =
        if (b == null) emptyList() else listOf(b.percent, b.status, b.startedAt, b.finishedAt, b.rating, b.pageCount, b.manualAt, b.held)

    /**
     * Rests a busy tracker: for as long as it asked (Retry-After), or 5, 15, 45 minutes and then up to
     * 3 hours the more often it happens in a row. Forgotten as soon as it takes an update again.
     */
    private fun rest(trackerId: String, askedSec: Long?) {
        val strikes = (busyStrikes[trackerId] ?: 0) + 1
        busyStrikes[trackerId] = strikes
        val backoffMin = minOf(5L * Math.pow(3.0, (strikes - 1).toDouble()).toLong(), 180L)
        val ms = maxOf((askedSec ?: 0L) * 1000, backoffMin * 60_000)
        busyUntil[trackerId] = System.currentTimeMillis() + ms
    }

    private fun dropPending(p: Pending, why: String) {
        store.update { s -> s.copy(pending = s.pending - p.key) }
        store.log(p.service, "${title(p.document)}: dropped ($why)", error = true)
    }

    /** Brings one book up to date on one tracker. Returns a description, or null if nothing was sent. */
    private fun process(tracker: Tracker, session: Session, p: Pending): String? {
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
            val theirs = if (tracker.readsProgress) runCatching { tracker.state(session, link).percent }.getOrNull() else null
            val lagging = book.status != ReadStatus.FINISHED && (theirs == null || theirs < book.percent)
            if (!lagging) {
                // Said on the book, so it's never a silent nothing.
                val n = "Sent by your CrossPoint server (${tracker.name} has ${theirs ?: book.percent}%)"
                if (link.note != n) store.putLink(link.copy(note = n))
                return null
            }
            if (!waited) throw AwaitingConfirm() // kept queued: looked at again on the next syncs
            store.log(tracker.id, "${book.displayTitle}: your CrossPoint server hadn't sent ${book.percent}% to ${tracker.name}" + (theirs?.let { " (it has $it%)" } ?: " (couldn't read what it has)") + ", so Readync did")
        }

        val remote = tracker.state(session, link)
        // A jump still waiting to be confirmed goes out as where you were before it.
        val percent = Jumps.before(store.snapshot.extras[Jumps.key(book.document)]) ?: book.percent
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
                            note = "Marked ${remote.status?.label} on ${tracker.name}; left as is"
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
                    val there = if (tracker.readsProgress) remote.percent else link.lastPercent
                    val behind = there != null && percent < there && !grewSince && !rereading && !forcedBack && !chosenBack
                    when {
                        // Said on the book (and once in the log), never a silent nothing: StoryGraph went
                        // a month without progress this way and nothing showed why.
                        privateSkip && !stale && tracker.takesProgress && there != percent ->
                            note = "Progress isn't sent to ${tracker.name} while “Who can see updates” is Only me (Sync › Trackers › ${tracker.name})"
                        skipProgress -> Unit
                        behind -> note = if (tracker.readsProgress) "${tracker.name} is further along (${remote.percent}%)" else "${tracker.name} already has $there% from here; it isn't moved back"
                        // Already there: read back where possible, else what this app last sent.
                        // Already there (read back): recorded as what it has, so it shows like the others.
                        tracker.readsProgress && remote.percent == percent -> alreadyThere = true
                        !tracker.readsProgress && link.lastPercent == percent && remote.status == ReadStatus.READING -> Unit
                        else -> {
                            // New highlights ride along in the same update where the tracker allows
                            // (StoryGraph: one journal entry, not a second "0 pages read" one).
                            val carry = if (tracker.progressCarriesHighlights) newHighlights(tracker, book.document) else emptyList()
                            val carried = carry.isNotEmpty() && tracker.pushProgressWithHighlights(session, link, percent, visibility, carry)
                            if (!carried) tracker.pushProgress(session, link, percent, visibility)
                            progressSent = true
                            did = (did?.let { "$it, " } ?: "") + "$percent%"
                            if (carried) {
                                store.update { s -> s.copy(sentClippings = s.sentClippings + carry.map { "${tracker.id}|${it.id}" }) }
                                stampSent(tracker.id, carry)
                                did += " with ${carry.size} highlight${if (carry.size == 1) "" else "s"}"
                                carriedCount = carry.size
                            }
                        }
                    }
                }
            }
            ReadStatus.FINISHED, ReadStatus.DNF, ReadStatus.PAUSED -> {
                if (target !in tracker.statuses) {
                    note = "${tracker.name} has no ${target.label} status"
                } else if (remote.status != target) {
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
                    tracker.setDates(session, link, started, finished)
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

    /** The update went through but its days didn't: kept queued a few syncs more to try the days again. */
    private class DatesRetry(val did: String?, message: String?) : Exception(message)

    /** Whether the crosspoint-sync server sends [book] to [trackerId] itself (linked there too, and a CrossPoint book). */
    private fun serverSends(trackerId: String, book: Book?): Boolean =
        book != null && book.origin == null && trackerId in store.snapshot.serverLinked

    /** A unix time as the local calendar day. */
    private fun day(unix: Long?): java.time.LocalDate? =
        unix?.takeIf { it > 0 }?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }

    /**
     * Sends ratings and reviews from the finish flow to each tracker that takes them, once
     * per change. A tracker that refuses is noted and not retried until the review changes.
     */
    private fun pushReviews(onlyDocument: String? = null): Int {
        if (!PostingDevice.isThis(store.snapshot)) return 0
        val s0 = store.snapshot
        val books = s0.books.values.filter { (it.rating != null || !it.review.isNullOrBlank()) && !it.held && (onlyDocument == null || it.document == onlyDocument) }
        if (books.isEmpty()) return 0
        var sent = 0
        for (t in Trackers.all) {
            if (t.reviews == ReviewSupport.NONE) continue
            val svc = store.snapshot.service(t.id)
            if (!svc.linked || !svc.enabled || svc.needsReauth) continue
            if (onlyDocument == null && resting(t.id)) continue
            val session = Session(svc.credential).also { it.visibility = svc.visibility }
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
                    val text = if (t.reviews == ReviewSupport.RATING_AND_TEXT) b.review?.takeIf { it.isNotBlank() } else null
                    if (b.rating == null && text == null) continue
                    try {
                        t.setReview(session, link, b.rating, text)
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
                            store.log(t.id, "${b.displayTitle}: rated ${stars(t.stepRating(b.rating!!))}; ${e.message}")
                            recordSent(t.id, b.document, SendEvent(at = System.currentTimeMillis(), other = "rated ${stars(t.stepRating(b.rating))}"))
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

    /** A first match not confirmed yet: its update waits. */
    private class AwaitingConfirm : Exception("Waiting for you to confirm the match")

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
    private fun autoLink(tracker: Tracker, session: Session, book: Book): Link? {
        // The tracker's own book (from its library or history) is never matched there.
        if (io.github.prithirajn.readync.data.ownedByTracker(book, tracker.id)) return null
        if (tracker.matchesByDocument) {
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
            ?: shelf.filter { Matcher.sameBook(title, book.author, it.title, it.author) }.singleOrNull()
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
    private fun suggestMatch(tracker: Tracker, book: Book, title: String, results: List<RemoteBook>) {
        if (results.isEmpty() || !store.snapshot.settings.aiMatching || aiAsked >= AI_MATCHES_PER_RUN) return
        val key = Link.key(tracker.id, book.document)
        if (key in store.snapshot.aiSuggestions) return // already suggested, or dismissed
        val model = io.github.prithirajn.readync.ai.Ai.model() ?: return
        aiAsked++
        val pick = io.github.prithirajn.readync.ai.Assistant.pickMatch(model, title, book.author, results) ?: return
        store.update { s -> s.copy(aiSuggestions = s.aiSuggestions + (key to io.github.prithirajn.readync.data.AiSuggestion(pick.id, pick.title, pick.author, pick.uuid, pick.coverUrl))) }
        store.log(tracker.id, "${book.displayTitle}: the on-device AI suggests \"${pick.title}\"; accept it on the book")
    }

    private fun getKnownIsbn(book: Book): String? {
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

    private fun getCrossTrackerHint(document: String, currentTrackerId: String): Pair<String, String?>? {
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
            val decision = Matcher.decide(title, author, hits, threshold = 0.5)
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

                // PRIORITY 1: User's Shelf on tracker t ALWAYS WINS!
                val shelf = runCatching { t.shelfCandidates(session) }.getOrDefault(emptyList())
                val onShelf = Matcher.decide(title, author, shelf)
                val shelved = onShelf.best?.takeIf { onShelf.accepted }
                    ?: shelf.filter { Matcher.sameBook(title, author, it.title, it.author) }.singleOrNull()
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
                val decision = Matcher.decide(title, author, results)
                if (decision.accepted && decision.best != null) {
                    store.putLink(linkFor(t.id, document, decision.best, LinkSource.AUTO))
                    store.log(t.id, "${book.displayTitle}: auto-matched to \"${decision.best.title}\" from ${Trackers.byId(fromTrackerId)?.name ?: fromTrackerId}")
                    queue(store, t.id, listOf(document))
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
        /** EPUBs in KOReader's folder on this phone looked inside for a web novel's story link, per sync. */
        const val STORY_LOOKS_PER_SYNC = 10
        private const val SENT_KEEP = 15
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
        private val busyUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val busyStrikes = java.util.concurrent.ConcurrentHashMap<String, Int>()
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

        private const val KEY_LOOKUPS_PER_RUN = 25

        /** Books whose place is asked of each reading app per sync (Readwise allows 20 requests a minute). */
        private const val POSITIONS_PER_SYNC = 12

        /** A highlight with your edit applied, if you made one. */
        fun edited(c: io.github.prithirajn.readync.source.Clipping, edits: Map<String, io.github.prithirajn.readync.data.ClipEdit>) =
            edits[c.id]?.let { c.copy(text = it.text, note = it.note) } ?: c

        /** What was sent for a book's rating and review, to send each change once. */
        fun reviewPrint(b: Book): String = "${b.rating ?: ""}|${(b.review ?: "").trim().hashCode()}"

        fun stars(r: Double): String = (if (r % 1.0 == 0.0) r.toInt().toString() else r.toString()) + "\u2605"

        /** KOSync checks per pass: every book in progress (up to this many), plus a few others in turn. */
        private const val KOSYNC_ACTIVE = 40
        private const val KOSYNC_ROTATE = 10

        /** What comes in from a source's library. Want to Read doesn't. */
        private val IMPORTED_STATUSES = setOf(ReadStatus.READING, ReadStatus.PAUSED, ReadStatus.FINISHED, ReadStatus.DNF)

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
        private const val SAME_BOOK = 0.8
        private const val SLOW_NET_TIMEOUTS = 3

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
        private val lock = ReentrantLock()

        /** How long the extras may run in one go (a background job gets ten minutes in all). */
        const val EXTRAS_BUDGET_MS = 6 * 60_000L

        /** Times a tracker may refuse one highlight before it's left out. */
        private const val CLIP_TRIES = 3

        /** A highlight longer than this is tried again cut to it when a tracker refuses it whole. */
        private const val LONG_CLIP = 1000

        private const val COVER_LOOKUPS_PER_RUN = 10
        /** Past books looked up per sync (genres and moods, then page counts and covers), and the time allowed. */
        private const val PAST_BOOKS_PER_RUN = 8
        private const val PAST_BOOKS_BUDGET_MS = 60_000L

        /** Books whose cover was already looked up while the app has been running. */
        private val coverTried: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

        /**
         * Fills a book's description: crosspoint-sync's (from Hardcover, or set by hand on the
         * server) first, then Open Library's. Runs once per book; blocking.
         */
        /** Whether [book]'s description is worth looking for now: never looked, or looked and found none a while ago. */
        /** Facts are looked up again after this long (and a lookup that found nothing, after a day). */
        const val FACTS_DAYS = 30L

        /** The sites facts come from, in the order they're preferred. */
        private val FACT_SOURCES = listOf("hardcover", "storygraph", "seekquel")

        fun needsFacts(s: Snapshot, document: String, now: Long = System.currentTimeMillis() / 1000): Boolean {
            val linked = FACT_SOURCES.any { id -> s.service(id).let { it.linked && !it.needsReauth } }
            if (!linked || s.books[document]?.title == null) return false
            val f = s.facts[document] ?: return true
            if (f.version < io.github.prithirajn.readync.data.BookFacts.VERSION) return true
            // A linked source that gave nothing last time is asked again after a couple of days.
            val missing = FACT_SOURCES.any { id -> s.service(id).let { it.linked && !it.needsReauth } && f.sources.none { src -> src.equals(Trackers.byId(id)?.name ?: id, true) } }
            if (missing && now - f.at >= 2 * DAY) return true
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
                runCatching {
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
                }.getOrNull()
            }
            val f = Facts.merge(parts, now)
            store.update { s -> s.copy(facts = s.facts + (document to f)) }
            runCatching { adoptTrackerNames(store) }
        }

        /**
         * Manga and comic volumes take the trackers' own names: the title a tracker matched it to
         * ("Something is Killing the Children, Vol. 1"), else the series name the trackers give
         * ("Something is Killing the Children") with its volume number. The series you log is
         * renamed the same way, so its later volumes come in under that name. A title you edited
         * yourself (anything not in the app's own "Series, Vol. N" or "Series #N" form) is left alone.
         */
        fun adoptTrackerNames(store: Store) = store.update { s ->
            val books = s.books.toMutableMap()
            val logged = s.logged.toMutableMap()
            val comicMaps = s.comicMaps.toMutableMap()
            val mangaMaps = s.mangaMaps.toMutableMap()
            var changed = false
            for (b in s.books.values) {
                if (!b.isMangaOrComic) continue
                val title = b.title ?: continue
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
            if (onServer) runCatching { client!!.about(document) }.getOrNull()?.let { (text, manual) ->
                description = text
                source = if (manual) "you" else "Hardcover"
            }
            val title = book.title
            var cover = book.coverUrl
            if (cover == null && onServer) {
                cover = runCatching { client!!.cover(document) }.getOrNull()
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
                runCatching {
                    val session = Session(sqSvc.credential)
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
                }
            }

            // Hardcover: the book it's matched to there, else a clear match from its search.
            val hcSvc = store.snapshot.service("hardcover")
            if (hcSvc.linked && !hcSvc.needsReauth && title != null && (description == null || cover == null)) {
                asked += "Hardcover"
                runCatching {
                    val session = Session(hcSvc.credential)
                    val link = store.snapshot.link("hardcover", document)?.takeIf { it.source != LinkSource.NONE }
                    io.github.prithirajn.readync.trackers.HardcoverTracker.details(session, link, title, book.author)?.let { hc ->
                        if (description == null && hc.description != null) { description = hc.description; source = "Hardcover" }
                        if (cover == null) cover = hc.coverUrl
                        if (pages == null) pages = hc.pages
                    }
                }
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
