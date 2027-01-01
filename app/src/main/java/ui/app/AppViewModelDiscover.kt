package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.pullManga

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

// AppViewModel functions for this part of the app, as extensions (split out of AppViewModel.kt).

// ---- SFF Radar & Subgenre Star-Chart (sync/SffRadar) ----

/** Adds a custom social handle or hashtag ("x:torbooks", "insta:orbitbooks", "bsky:scalzi.com", "mastodon:sff") to the SFF Radar. */
internal fun AppViewModel.addSffSocial(rawHandle: String) {
    val clean = rawHandle.trim()
    if (clean.isEmpty()) return
    viewModelScope.launch {
        io {
            store.update { s ->
                val next = (s.settings.sffSocials + clean).distinctBy { it.lowercase() }
                s.copy(settings = s.settings.copy(sffSocials = next))
            }
        }
        notify("Followed $clean on SFF Radar", "Refreshing social feeds…")
        refreshSff(force = true)
    }
}

/** Removes a custom social handle or hashtag from the SFF Radar. */
internal fun AppViewModel.removeSffSocial(handle: String) {
    viewModelScope.launch {
        io {
            store.update { s ->
                val next = s.settings.sffSocials.filterNot { it.equals(handle, ignoreCase = true) }
                s.copy(settings = s.settings.copy(sffSocials = next))
            }
        }
        notify("Unfollowed $handle")
    }
}

/** Loads the full in-app readable article, Reddit thread + comments, or social thread for [item]. */
internal fun AppViewModel.loadSffArticle(item: io.github.prithirajn.readync.data.SffFeedItem, done: (io.github.prithirajn.readync.source.SffArticleReader.ReadableArticle) -> Unit) {
    viewModelScope.launch {
        val article = io { io.github.prithirajn.readync.source.SffArticleReader.load(item) }
        if (article.bodyMarkdown.length > (item.fullContent?.length ?: 0)) {
            io {
                store.update { s ->
                    s.copy(sffItems = s.sffItems.map { if (it.id == item.id) it.copy(fullContent = article.bodyMarkdown) else it })
                }
            }
        }
        done(article)
    }
}

/** Generates a 3-bullet Artifact-style summary for [cluster] using the on-device AI model (or extractive fallback). */
internal fun AppViewModel.summarizeSffCluster(
    cluster: io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster,
    bodyMarkdown: String,
    done: (List<String>, Boolean) -> Unit,
) {
    viewModelScope.launch {
        val (bullets, usedLlm) = io { io.github.prithirajn.readync.sync.SffArtifactAi.summarizeArticle(cluster, bodyMarkdown) }
        io {
            store.update { s ->
                s.copy(sffItems = s.sffItems.map { if (it.id == cluster.lead.id) it.copy(aiBullets = bullets) else it })
            }
        }
        done(bullets, usedLlm)
    }
}

/** Rewrites a clickbait or vague headline into a factual headline using the on-device AI model (Artifact style). */
internal fun AppViewModel.rewriteSffClickbait(
    item: io.github.prithirajn.readync.data.SffFeedItem,
    bodyMarkdown: String,
    done: (String, Boolean) -> Unit,
) {
    viewModelScope.launch {
        val body = if (bodyMarkdown.length >= 80) bodyMarkdown else io { io.github.prithirajn.readync.source.SffArticleReader.load(item).bodyMarkdown }
        val (rewritten, usedLlm) = io { io.github.prithirajn.readync.sync.SffArtifactAi.rewriteClickbait(item, body) }
        io {
            store.update { s ->
                s.copy(sffItems = s.sffItems.map { if (it.id == item.id) it.copy(aiHeadline = rewritten) else it })
            }
        }
        notify(if (usedLlm) "Headline rewritten by On-Device AI" else "Headline clarified from article lead", rewritten)
        done(rewritten, usedLlm)
    }
}

/** Records in-app reader dwell time (seconds) to train the Artifact SFF feed algorithm. */
internal fun AppViewModel.recordSffReadDwell(cluster: io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster, dwellSeconds: Int) {
    viewModelScope.launch {
        val news = io {
            io.github.prithirajn.readync.sync.SffArtifactAi.recordReadDwell(store, cluster, dwellSeconds)
            val Sky = io.github.prithirajn.readync.sync.SffChart
            val before = store.snapshot
            val t = sffNow()
            store.update { it.copy(sffSky = Sky.recordRead(it, cluster.lead, dwellSeconds, t)) }
            val after = store.snapshot
            val lvl0 = Sky.levelOf(Sky.sectorXp(before).values.sum())
            val lvl1 = Sky.levelOf(Sky.sectorXp(after).values.sum())
            val revealed = after.sffSky.revealed.values.flatten() - before.sffSky.revealed.values.flatten().toSet()
            val constellation = after.sffSky.constellations.drop(before.sffSky.constellations.size).firstOrNull()
            when {
                constellation != null -> "Expedition complete: you named ${constellation.name}" to "+${Sky.EXPEDITION_XP} XP"
                lvl1 > lvl0 -> "Level $lvl1 reached" to "Your sky is growing"
                revealed.isNotEmpty() -> "Revealed on your chart: ${revealed.joinToString(", ")}" to null
                else -> null
            }
        }
        news?.let { (title, body) -> notify(title, body) }
    }
}

/** Records explicit thumbs-up ("More like this") or thumbs-down ("Less like this") feedback on a story cluster. */
internal fun AppViewModel.sffFeedback(cluster: io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster, positive: Boolean) {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.SffArtifactAi.recordFeedback(store, cluster, positive) }
        if (positive) {
            notify("Boosted in your SFF feed", "Showing more ${cluster.canonicalTags.take(2).joinToString(" & ")}")
        } else {
            notify("Hidden from feed", "Showing less like this")
        }
    }
}

/** Runs an explicit On-Device AI re-ranking pass over the current SFF feed clusters. */
internal fun AppViewModel.curateSffWithOnDeviceAi() {
    viewModelScope.launch {
        val hasModel = io { io.github.prithirajn.readync.ai.Ai.model() != null }
        val picked = io {
            val snap = store.snapshot
            val clusters = io.github.prithirajn.readync.sync.SffArtifactAi.clusterAndRank(snap.sffItems, snap)
            val topIds = io.github.prithirajn.readync.sync.SffArtifactAi.aiCurateTopPicks(snap, clusters)
            if (!topIds.isNullOrEmpty()) {
                store.update { s ->
                    s.copy(
                        sffItems = s.sffItems.map { item ->
                            if (item.id in topIds && item.matchedLibraryBook?.startsWith("✨ On-Device AI Pick") != true) item.copy(
                                matchedLibraryBook = "✨ On-Device AI Pick · " + (item.matchedLibraryBook ?: "Top taste match"),
                                artifactScore = item.artifactScore + 10.0,
                            ) else item
                        }.sortedByDescending { it.artifactScore }
                    )
                }
            }
            topIds?.size ?: 0
        }
        if (picked > 0) {
            notify("On-Device AI curated your feed", "Highlighted $picked top stories for your library taste")
        } else if (!hasModel) {
            notify("Artifact Telemetry Ranking active", "Install an on-device .litertlm model in Services → On-device AI for local LLM re-ranking & summaries")
        } else {
            notify("Feed ranked for your library", "Sorted by your SFF taste profile & reading dwell time")
        }
    }
}

/** Refreshes the multi-source SFF Radar when stale or when [force] is true. */
internal fun AppViewModel.refreshSff(force: Boolean = false) {
    if (store.snapshot.sffLoading) return
    viewModelScope.launch {
        val items = io { io.github.prithirajn.readync.sync.SffRadar.refresh(store, force = force) }
        if (force) {
            if (items.isNotEmpty()) notify("SFF Radar updated", "${items.size} updates across all sources")
            else store.snapshot.sffError?.let { notify("Couldn't refresh SFF Radar", it, error = true) }
        }
    }
}

// ---- SFF tab: visits, reading, reactions, follows, the probe ----

internal fun AppViewModel.sffNow() = System.currentTimeMillis() / 1000

/** The SFF tab was opened: what came in since your last visit counts as new, and the sky catches up. */
internal fun AppViewModel.sffVisit() {
    viewModelScope.launch {
        io {
            val t = sffNow()
            store.update { it.copy(sffSky = io.github.prithirajn.readync.sync.SffChart.tick(it.copy(sffSky = io.github.prithirajn.readync.sync.SffChart.visit(it.sffSky, t)), t)) }
        }
    }
}

internal fun AppViewModel.sffUpdate(change: (io.github.prithirajn.readync.data.SffSky) -> io.github.prithirajn.readync.data.SffSky) {
    viewModelScope.launch { io { store.update { it.copy(sffSky = change(it.sffSky)) } } }
}

internal fun AppViewModel.oneStory(item: io.github.prithirajn.readync.data.SffFeedItem) =
    io.github.prithirajn.readync.sync.SffArtifactAi.SffStoryCluster("cluster-${item.id}", item, listOf(item), item.tags, "", "", false, 0.0)

/** Your reaction to a story (tapping the same one takes it back); the warm ones count as "more like this". */
internal fun AppViewModel.sffReact(item: io.github.prithirajn.readync.data.SffFeedItem, emoji: String) {
    val had = store.snapshot.sffSky.reactions[item.id]
    sffUpdate { sky -> sky.copy(reactions = if (had == emoji) sky.reactions - item.id else sky.reactions + (item.id to emoji)) }
    if (had == null && emoji in setOf("❤️", "🔥", "🤯")) {
        viewModelScope.launch { io { io.github.prithirajn.readync.sync.SffArtifactAi.recordFeedback(store, oneStory(item), true) } }
    }
}

/** Saves a story to read later (or takes it off the list). */
internal fun AppViewModel.sffSave(item: io.github.prithirajn.readync.data.SffFeedItem) {
    val saved = store.snapshot.sffSky.saved.any { it.id == item.id }
    sffUpdate { sky -> sky.copy(saved = if (saved) sky.saved.filter { it.id != item.id } else listOf(item) + sky.saved) }
    notify(if (saved) "Removed from Saved" else "Saved for later")
}

/** Follows a sector or topic (or stops following it). */
internal fun AppViewModel.sffFollow(id: String, label: String) {
    val on = id in store.snapshot.sffSky.followed
    sffUpdate { sky -> sky.copy(followed = if (on) sky.followed - id else sky.followed + id, mutedSectors = sky.mutedSectors - id) }
    notify(if (on) "Stopped following $label" else "Following $label", if (on) null else "More of it in For You")
}

/** Mutes a sector (or brings it back). */
internal fun AppViewModel.sffMute(id: String, label: String) {
    val on = id in store.snapshot.sffSky.mutedSectors
    sffUpdate { sky -> sky.copy(mutedSectors = if (on) sky.mutedSectors - id else sky.mutedSectors + id, followed = sky.followed - id) }
    notify(if (on) "$label is back in your feed" else "Muted $label")
}

/** Stops showing a publisher (or shows it again). */
internal fun AppViewModel.sffBlockSource(source: String) {
    val name = source.substringBefore(" ·")
    val on = name in store.snapshot.sffSky.blockedSources
    sffUpdate { sky -> sky.copy(blockedSources = if (on) sky.blockedSources - name else sky.blockedSources + name) }
    notify(if (on) "Showing $name again" else "Hiding $name", if (on) null else "Undo under Profile → Sources")
}

internal fun AppViewModel.sffAlerts(bigNews: Boolean? = null, probeAlerts: Boolean? = null) =
    sffUpdate { sky -> sky.copy(bigNews = bigNews ?: sky.bigNews, probeAlerts = probeAlerts ?: sky.probeAlerts) }

/** Clears the probe's briefing once you've looked. */
internal fun AppViewModel.sffDismissBriefing() = sffUpdate { it.copy(briefing = emptyList()) }

/** Sends the charged probe into [sector] for an hour; it's brought in when it's back (with an alert, if you want one). */
internal fun AppViewModel.launchSffProbe(sector: io.github.prithirajn.readync.sync.SffRadar.Sector) {
    viewModelScope.launch {
        val ok = io {
            val t = sffNow()
            var done = false
            store.update { st ->
                val next = io.github.prithirajn.readync.sync.SffChart.launch(st.sffSky, sector, t)
                done = next !== st.sffSky
                st.copy(sffSky = next)
            }
            done
        }
        if (ok) {
            io.github.prithirajn.readync.sync.SffProbeWorker.schedule(getApplication(), io.github.prithirajn.readync.sync.SffChart.PROBE_TRAVEL_SEC)
            notify("Probe launched into ${sector.title}", "Back in an hour with a briefing")
        } else {
            notify("The probe isn't charged yet", "Read a few pages or stories to charge it")
        }
    }
}

/** Brings the probe in, once it's back. */
internal fun AppViewModel.claimSffProbe() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.SffRadar.claimProbe(store) }
        val sky = store.snapshot.sffSky
        io { store.update { it.copy(sffSky = it.sffSky.copy(notified = (it.sffSky.notified + "probe:${sky.briefingAt}").takeLast(200))) } }
        val where = sky.briefingSector?.let { io.github.prithirajn.readync.sync.SffRadar.Sector.byId(it).title } ?: "deep space"
        notify("Probe back from $where", "+${io.github.prithirajn.readync.sync.SffChart.PROBE_XP} XP · ${sky.briefing.size} finds in your briefing")
    }
}

/**
 * 1-tap shelves a book from the SFF Radar or Star-Chart Probe as "Want to Read" in your
 * Library and queues it for Seekquel, Hardcover, and all enabled trackers.
 */
// ---- prices ----

/** Starts watching a library book's price at Amazon.in, Bookswagon and Atlantic Books (on the Deals page), and looks now. */
/**
 * A copy of the book in the app's own storage, from your OPDS catalogs (for the words around its
 * quotes): fetched when there isn't one, removed when there is.
 */
internal fun AppViewModel.toggleBookCopy(document: String) {
    val app = getApplication<Application>()
    val b = store.snapshot.books[document] ?: return
    val copies = io.github.prithirajn.readync.source.BookCopies
    if (document in copies.busy.value) { notify("Already getting a copy of it"); return }
    if (copies.has(app, document)) {
        copies.remove(app, document)
        notify("Removed the app's copy", b.displayTitle)
        return
    }
    notify("Looking for it on your catalogs", b.displayTitle)
    viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { copies.get(app, b) } }
        r.onSuccess { c -> notify("Kept a copy for quotes", "${b.displayTitle} · from ${c.server} · ${c.size / 1024} KB") }
            .onFailure { e -> notify("Couldn't get a copy", e.message ?: "Something went wrong", error = true) }
    }
}

/** Keeps an EPUB file you picked ([uri]) as the book's copy. */
internal fun AppViewModel.useCopyFile(document: String, uri: android.net.Uri) {
    val app = getApplication<Application>()
    val b = store.snapshot.books[document] ?: return
    viewModelScope.launch {
        val r = withContext(Dispatchers.IO) {
            runCatching {
                val name = app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't read that file")
                io.github.prithirajn.readync.source.BookCopies.keepOwn(app, b, bytes, io.github.prithirajn.readync.source.BookCopies.FROM_FILE, name)
            }
        }
        r.onSuccess { c -> notify(if (c.checked?.startsWith("⚠") == true) "Kept, but it may not be this book" else "Kept your file as the book's copy", c.checked?.removePrefix("⚠ ") ?: b.displayTitle) }
            .onFailure { e -> notify("Couldn't keep the file", e.message ?: "Something went wrong", error = true) }
    }
}

/** Takes the book's file from your CrossPoint (File transfer open, same Wi-Fi) as its copy. */
internal fun AppViewModel.copyFromReader(document: String) {
    val app = getApplication<Application>()
    val b = store.snapshot.books[document] ?: return
    val copies = io.github.prithirajn.readync.source.BookCopies
    if (document in copies.busy.value) { notify("Already getting a copy of it"); return }
    notify("Getting it from your CrossPoint", b.displayTitle)
    viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { copies.fromReader(app, store, b) } }
        r.onSuccess { c -> notify("Kept the copy from your CrossPoint", "${b.displayTitle} · ${c.size / 1024} KB") }
            .onFailure { e -> notify("Couldn't get it from your CrossPoint", e.message ?: "Something went wrong", error = true) }
    }
}

/** Checks the app's copy of a book is really it (its title, author, length, and your highlights in it). */
internal fun AppViewModel.recheckCopy(document: String) {
    val app = getApplication<Application>()
    val b = store.snapshot.books[document] ?: return
    viewModelScope.launch {
        val said = withContext(Dispatchers.IO) { runCatching { io.github.prithirajn.readync.source.BookCopies.recheck(app, b) }.getOrNull() }
        when {
            said == null -> notify("Couldn't check the copy", error = true)
            said.startsWith("⚠") -> notify("This copy may not be the book", said.removePrefix("⚠ "), error = true)
            else -> notify("It's the right book", said)
        }
    }
}

/** Keeps catalog entry [entry] from [server] as the app's copy of library book [document]. */
internal fun AppViewModel.keepCatalogCopy(document: String, server: io.github.prithirajn.readync.source.Opds.Server, entry: io.github.prithirajn.readync.source.Opds.Entry) {
    val app = getApplication<Application>()
    val b = store.snapshot.books[document] ?: return
    val copies = io.github.prithirajn.readync.source.BookCopies
    val acq = copies.epubOf(entry) ?: run { notify("It has no EPUB to keep", error = true); return }
    notify("Getting a copy for quotes", b.displayTitle)
    viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { copies.fetch(app, b, io.github.prithirajn.readync.source.BookCopies.Found(server, entry, acq), trust = true) } }
        r.onSuccess { notify("Kept a copy for quotes", b.displayTitle) }
            .onFailure { e -> notify("Couldn't keep a copy", e.message ?: "Something went wrong", error = true) }
    }
}

internal fun AppViewModel.watchPrice(document: String) {
    val b = store.snapshot.books[document] ?: return
    val already = document in store.snapshot.priceWatch
    store.update { s ->
        if (document in s.priceWatch) s
        else s.copy(priceWatch = s.priceWatch + (document to io.github.prithirajn.readync.data.PriceWatch(
            document, since = System.currentTimeMillis() / 1000, title = b.displayTitle, author = b.author, isbn = b.isbn, cover = b.coverUrl,
        )))
    }
    notify(if (already) "Already tracking its price" else "Tracking its price", "On Discover › Deals")
    if (!already) checkPrice(document)
}

/**
 * A book from a pasted shop page (Amazon.in, Bookswagon, Atlantic Books, Flipkart or any other
 * bookshop): tracked, as [io.github.prithirajn.readync.source.BookPrices.track] says. [done]
 * gets what happened, to say.
 */
/**
 * A store page tracked: [done] is told as soon as the page is read and the book is tracked there
 * (so the sheet can close); the other stores are then looked at in the background, shown on Deals
 * while they are (ShareJobs' "price:fill:<key>").
 */
internal fun AppViewModel.trackFromLink(url: String, target: Double?, done: (String, Boolean) -> Unit) {
    viewModelScope.launch {
        val bp = io.github.prithirajn.readync.source.BookPrices
        val r = io { bp.trackPage(store, url, target) }
        done(r.message, r.ok)
        val key = r.document ?: return@launch
        if (!r.ok) return@launch
        val job = "price:fill:$key"
        // The tracked book's own country's shops (a UK page: Amazon.co.uk, Waterstones, Blackwell's).
        val shops = bp.shopsIn(io.github.prithirajn.readync.data.Regions.byCode(store.snapshot.priceWatch[key]?.region) ?: io.github.prithirajn.readync.data.Regions.current).joinToString(", ") { it.name }
        io.github.prithirajn.readync.sync.ShareJobs.progress(job, "Looking for “${r.title ?: "it"}” at $shops")
        try {
            io { runCatching { bp.lookElsewhere(store, key) } }
            io.github.prithirajn.readync.sync.ShareJobs.lastPrice.value = r
        } finally {
            io.github.prithirajn.readync.sync.ShareJobs.running.value = io.github.prithirajn.readync.sync.ShareJobs.running.value - job
        }
    }
}

/**
 * The books on a public Amazon.in wish list, each tracked (at its Amazon page, with the price on
 * the list), matched to your library where they're in it. The other stores fill in over the next
 * syncs. [done] gets what happened.
 */
internal fun AppViewModel.importWishList(url: String, done: (String, Boolean) -> Unit) {
    viewModelScope.launch {
        val newKeys = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val r = io {
            runCatching {
                val items = io.github.prithirajn.readync.source.BookPrices.wishList(url.trim())
                if (items.isEmpty()) return@runCatching "No books found on that list (only paperbacks, hardcovers, Kindle books and the like are taken)" to false
                var added = 0; var had = 0
                val now = System.currentTimeMillis() / 1000
                store.update { s ->
                    var watch = s.priceWatch
                    // The list's own country (amazon.co.uk's list is priced in pounds), else yours.
                    val r = io.github.prithirajn.readync.data.Regions.ofAmazon(url.trim()) ?: io.github.prithirajn.readync.data.Regions.current
                    for (item in items) {
                        val link = "https://${r.amazonHost}/dp/${item.asin}"
                        val inLibrary = s.bookLike(item.title, item.author)
                        val existing = watch.values.firstOrNull { w -> w.links["amazon"]?.contains(item.asin) == true || (inLibrary != null && w.document == inLibrary.document) }
                        if (existing != null) { had++; continue }
                        val key = inLibrary?.document ?: ("price:" + java.util.UUID.randomUUID().toString())
                        val point = io.github.prithirajn.readync.data.PricePoint("amazon", now, item.price, null, item.price != null, item.format, link, item.title)
                        watch = watch + (key to io.github.prithirajn.readync.data.PriceWatch(
                            key, since = now, title = inLibrary?.displayTitle ?: item.title, author = inLibrary?.author ?: item.author,
                            isbn = inLibrary?.isbn, cover = inLibrary?.coverUrl ?: item.cover,
                            links = mapOf("amazon" to link), pinned = setOf("amazon"), history = listOfNotNull(point.takeIf { p -> p.price != null }),
                            region = r.code,
                        ))
                        added++
                    }
                    s.copy(priceWatch = watch)
                }
                // The new ones, to look up at Bookswagon and Atlantic Books once the sheet is down.
                newKeys.set(store.snapshot.priceWatch.values.filter { w -> w.links.size == 1 && w.history.size <= 1 && items.any { i -> w.links["amazon"]?.contains(i.asin) == true } }.map { it.document })
                ("Added $added book${if (added == 1) "" else "s"} from the wish list" + (if (had > 0) " ($had already tracked)" else "") +
                    ". Bookswagon and Atlantic Books are being looked up now, on Deals.") to true
            }.getOrElse { (it.message ?: "Couldn't read that list") to false }
        }
        done(r.first, r.second)
        // Then, with the sheet down, each new book looked for at the other shops, shown on Deals.
        val keys = newKeys.get()
        if (keys.isEmpty()) return@launch
        val jobs = io.github.prithirajn.readync.sync.ShareJobs
        val all = "price:wishlist"
        try {
            for ((n, k) in keys.withIndex()) {
                jobs.progress(all, "Looking up the wish list's books at Bookswagon and Atlantic Books (${n + 1} of ${keys.size})")
                jobs.progress("price:fill:$k", "")
                try { io { runCatching { io.github.prithirajn.readync.source.BookPrices.lookElsewhere(store, k) } } }
                finally { jobs.running.value = jobs.running.value - "price:fill:$k" }
            }
        } finally {
            jobs.running.value = jobs.running.value - all
        }
    }
}

/**
 * Books from a list that isn't an Amazon wish list (a Bookswagon or Atlantic Books wishlist read off
 * its page, or a CSV file), each tracked: a row with a shop page is read and followed there, one with
 * only its title, author or ISBN is looked for at every shop. [done] is told at once (the sheet goes
 * down); the work goes on in the background, said on Deals while it does, and the outcome at the end.
 */
internal fun AppViewModel.importList(rows: List<io.github.prithirajn.readync.source.ListImport.Row>, from: String, done: (String, Boolean) -> Unit) {
    if (rows.isEmpty()) { done("No books found on that $from", false); return }
    done("Importing ${rows.size} book${if (rows.size == 1) "" else "s"} from the $from, on Deals", true)
    viewModelScope.launch {
        val bp = io.github.prithirajn.readync.source.BookPrices
        val jobs = io.github.prithirajn.readync.sync.ShareJobs
        val job = "price:list:$from"
        val newKeys = ArrayList<String>()
        var had = 0; var failed = 0
        try {
            for ((n, row) in rows.withIndex()) {
                jobs.progress(job, "Adding the $from's books (${n + 1} of ${rows.size})")
                val link = row.link?.takeIf { bp.trackable(it) != null }
                if (link != null) {
                    val r = io { runCatching { bp.trackPage(store, link, row.target) }.getOrNull() }
                    when {
                        r == null || !r.ok -> failed++
                        r.message.startsWith("Already", true) -> had++
                        r.document != null -> newKeys += r.document
                    }
                    if (r != null && r.ok) continue
                    // A page that couldn't be read: looked for by its name instead, when it has one.
                    if (row.title == null && row.isbn == null) continue
                    failed--
                }
                val key = io { addListRow(row) }
                when { key == null -> had++; key.isEmpty() -> failed++; else -> newKeys += key }
            }
            // The new ones looked for at every shop now (the rest at the next syncs, a few at a time).
            for ((n, k) in newKeys.take(LIST_LOOKUPS_NOW).withIndex()) {
                // Left the app a while ago: the rest wait for the next syncs (a background job's),
                // as Android closes an app that keeps working in the background.
                if (io.github.prithirajn.readync.sync.AppVisibility.awayFor(5 * 60_000L)) break
                jobs.progress(job, "Looking up the $from's books at the shops (${n + 1} of ${minOf(newKeys.size, LIST_LOOKUPS_NOW)})")
                jobs.progress("price:fill:$k", "")
                try { io { runCatching { bp.lookElsewhere(store, k) } } }
                finally { jobs.running.value = jobs.running.value - "price:fill:$k" }
            }
        } finally {
            jobs.running.value = jobs.running.value - job
        }
        val said = buildString {
            append("Added ${newKeys.size} book${if (newKeys.size == 1) "" else "s"} from the $from")
            if (had > 0) append(" ($had already tracked)")
            if (failed > 0) append(", $failed couldn't be read")
            if (newKeys.size > LIST_LOOKUPS_NOW) append(". The rest are priced over the next syncs")
        }
        jobs.lastPrice.value = io.github.prithirajn.readync.source.BookPrices.Tracked(said, newKeys.isNotEmpty() || had > 0)
        notify(said, "On Discover › Deals")
    }
}

/** How many of an imported list's new books are looked up at the shops at once. */
private const val LIST_LOOKUPS_NOW = 40

/**
 * A list row with no shop page: tracked by what it is (matched to your library when it's there).
 * Its key, null when it was already tracked, or "" when nothing could be found for it. Blocking.
 */
private fun AppViewModel.addListRow(row: io.github.prithirajn.readync.source.ListImport.Row): String? {
    val s0 = store.snapshot
    val m = io.github.prithirajn.readync.sync.Matcher
    val inLibrary = row.isbn?.let { i -> s0.books.values.firstOrNull { b -> b.isbn?.filter { c -> c.isDigit() || c == 'X' } == i } }
        ?: row.title?.let { t -> s0.bookLike(t, row.author) }
    // Only an ISBN: the book's name and cover from Open Library or Goodreads (a row nothing can be found for is left out).
    val known = if (inLibrary == null && row.title == null) row.isbn?.let { i -> runCatching { io.github.prithirajn.readync.source.OpenLibrary.byIsbn(i) }.getOrNull() ?: runCatching { io.github.prithirajn.readync.source.GoodreadsIsbn.find(i) }.getOrNull() } else null
    val title = inLibrary?.displayTitle ?: row.title ?: known?.title ?: return ""
    val author = inLibrary?.author ?: row.author ?: known?.author
    val already = s0.priceWatch.values.firstOrNull { w ->
        (inLibrary != null && w.document == inLibrary.document) || (row.isbn != null && w.isbn == row.isbn) ||
            (w.title != null && m.sameBook(title, author, w.title, w.author))
    }
    if (already != null) {
        // A price you'd buy at, given in the file, kept on the one already tracked.
        if (row.target != null && already.target == null) store.update { s -> s.priceWatch[already.document]?.let { w -> s.copy(priceWatch = s.priceWatch + (w.document to w.copy(target = row.target))) } ?: s }
        return null
    }
    val key = inLibrary?.document ?: ("price:" + java.util.UUID.randomUUID().toString())
    store.update { s ->
        s.copy(priceWatch = s.priceWatch + (key to io.github.prithirajn.readync.data.PriceWatch(
            key, target = row.target, since = System.currentTimeMillis() / 1000, title = title,
            author = author, isbn = inLibrary?.isbn ?: row.isbn, cover = inLibrary?.coverUrl ?: known?.coverUrl,
        )))
    }
    return key
}

internal fun AppViewModel.unwatchPrice(document: String) = store.update { it.copy(priceWatch = it.priceWatch - document) }

/** Moves a tracked book into your library, as Want to Read (one tracked on its own). */
internal fun AppViewModel.addTrackedToLibrary(key: String, done: (String?) -> Unit) {
    val w = store.snapshot.priceWatch[key] ?: return
    val t = w.title ?: return
    viewModelScope.launch {
        val err = try {
            io {
                val doc = ManualBooks.add(store, ManualBooks.Pick(title = t, author = w.author, coverUrl = w.cover, isbn = w.isbn, status = ReadStatus.TO_READ, fraction = 0.0))
                // The watch follows the book to its new place.
                store.update { s -> s.priceWatch[key]?.let { old -> s.copy(priceWatch = s.priceWatch - key + (doc to old.copy(document = doc))) } ?: s }
            }
            null
        } catch (e: Exception) { e.message ?: "Couldn't add it" }
        if (err == null) notify("Added to Want to Read", t)
        done(err)
    }
}

/** Looks at the stores for this book now. [done] gets what went wrong, if nothing was found. */
internal fun AppViewModel.checkPrice(document: String, done: (String?) -> Unit = {}) {
    viewModelScope.launch {
        // Shown on Deals while it looks (the book's row, and the line at the top).
        val jobs = io.github.prithirajn.readync.sync.ShareJobs
        val job = "price:fill:$document"
        val title = store.snapshot.priceWatch[document]?.title ?: store.snapshot.books[document]?.displayTitle
        jobs.progress(job, "Looking up “${title ?: "it"}” at the shops")
        try {
            io { runCatching { io.github.prithirajn.readync.source.BookPrices.refresh(store, force = document) } }
        } finally {
            jobs.running.value = jobs.running.value - job
        }
        done(store.snapshot.priceWatch[document]?.error)
    }
}

/** The price you'd buy it at (null: tell me about any good drop). */
internal fun AppViewModel.setPriceTarget(document: String, target: Double?) = store.update { s ->
    s.priceWatch[document]?.let { w -> s.copy(priceWatch = s.priceWatch + (document to w.copy(target = target, told = null))) } ?: s
}

/** Points a store at this exact page (a pasted product address), and looks again. Null when it's not one of the stores. */
internal fun AppViewModel.setPriceLink(document: String, url: String): String? {
    val shop = io.github.prithirajn.readync.source.BookPrices.trackable(url) ?: return "That isn't a bookshop's page."
    store.update { s ->
        s.priceWatch[document]?.let { w ->
            // Your page for this store: followed as it is, and what was read from the old one let go.
            s.copy(priceWatch = s.priceWatch + (document to w.copy(links = w.links + (shop to url.trim()), pinned = w.pinned + shop, history = w.history.filter { it.store != shop })))
        } ?: s
    }
    checkPrice(document)
    return null
}

/** Your rating rubric's categories (up to eight; empty turns it off). */
internal fun AppViewModel.setRubric(categories: List<String>) {
    store.update { it.copy(rubric = categories.map { c -> c.trim() }.filter { c -> c.isNotEmpty() }.distinctBy { c -> c.lowercase() }.take(8)) }
}

/** A book's score (1 to 10) for one rubric category; null clears it. */
internal fun AppViewModel.setRubricScore(document: String, category: String, score: Int?) {
    store.update { s ->
        val cur = s.rubricScores[document].orEmpty()
        val next = if (score == null) cur - category else cur + (category to score.coerceIn(1, 10))
        s.copy(rubricScores = if (next.isEmpty()) s.rubricScores - document else s.rubricScores + (document to next))
    }
}

/** Books found in a social post, onto your Want to Read (ones already in your library left as they are). */
internal fun AppViewModel.addPostBooks(books: List<io.github.prithirajn.readync.source.PostBooks.Found>, done: (String) -> Unit) {
    viewModelScope.launch {
        var added = 0
        var had = 0
        for (f in books) {
            val existing = store.snapshot.books.values.firstOrNull { b ->
                (f.isbn != null && b.isbn?.filter { it.isDigit() } == f.isbn) || Matcher.sameBook(f.title, f.author, b.title ?: "", b.author)
            }
            if (existing != null) { had++; continue }
            val ok = runCatching {
                io { ManualBooks.add(store, ManualBooks.Pick(title = f.title, author = f.author, coverUrl = f.cover, isbn = f.isbn, pages = f.pages, fraction = 0.0, status = ReadStatus.TO_READ)) }
            }.isSuccess
            if (ok) added++
        }
        val msg = when {
            added == 0 && had > 0 -> "Already in your library"
            added == 0 -> "Couldn't add them"
            else -> "Added $added to Want to Read" + if (had > 0) " ($had already there)" else ""
        }
        notify(msg)
        done(msg)
    }
}

/** A quick look at a book found in a post: description, ratings and genres from the linked sites and Google Books. */
internal fun AppViewModel.postBookDetails(f: io.github.prithirajn.readync.source.PostBooks.Found, done: (io.github.prithirajn.readync.source.QuickDetails.Info?) -> Unit) {
    viewModelScope.launch {
        done(runCatching { io.github.prithirajn.readync.source.QuickDetails.gather(store.snapshot, f.title, f.author, f.isbn, f.cover) }.getOrNull())
    }
}

/** Books found in a social post, their prices tracked on Catalogs › Deals (in your library or not). */
internal fun AppViewModel.trackPostBooks(books: List<io.github.prithirajn.readync.source.PostBooks.Found>, done: (String) -> Unit) {
    viewModelScope.launch {
        val now = System.currentTimeMillis() / 1000
        val keys = ArrayList<String>()
        store.update { s0 ->
            var s = s0
            for (f in books) {
                val lib = s.bookLike(f.title, f.author, f.isbn)
                val key = lib?.document
                    ?: s.priceWatch.values.firstOrNull { w -> (f.isbn != null && w.isbn == f.isbn) || (w.title != null && Matcher.sameBook(f.title, f.author, w.title, w.author)) }?.document
                    ?: ("price:" + java.util.UUID.randomUUID().toString())
                if (key in s.priceWatch) continue
                s = s.copy(priceWatch = s.priceWatch + (key to io.github.prithirajn.readync.data.PriceWatch(
                    key, since = now, title = lib?.displayTitle ?: f.title, author = lib?.author ?: f.author, isbn = lib?.isbn ?: f.isbn, cover = lib?.coverUrl ?: f.cover,
                )))
                keys += key
            }
            s
        }
        val msg = if (keys.isEmpty()) "Already tracking their prices" else "Tracking ${keys.size} price${if (keys.size == 1) "" else "s"} on Deals"
        notify(msg)
        done(msg)
        io { for (k in keys) runCatching { io.github.prithirajn.readync.source.BookPrices.refresh(store, force = k) } }
    }
}

/** A book found in an OPDS catalog, onto your Want to Read (or opened, if it's already here). */
internal fun AppViewModel.addFromCatalog(title: String, author: String?, cover: String?, done: (String?) -> Unit) {
    viewModelScope.launch {
        val existing = store.snapshot.bookLike(title, author)
        if (existing != null) { AppActions.pending.value = AppAction.OpenBook(existing.document); done(null); return@launch }
        val error = try {
            io { ManualBooks.add(store, ManualBooks.Pick(title = title, author = author, coverUrl = cover, pages = null, fraction = 0.0, status = ReadStatus.TO_READ)) }
            null
        } catch (e: Exception) { e.message ?: "Couldn't add it" }
        if (error == null) notify("Added to Want to Read", title)
        done(error)
    }
}

internal fun AppViewModel.shelfSffItem(item: io.github.prithirajn.readync.data.SffFeedItem) {
    viewModelScope.launch {
        val existing = store.snapshot.books.values.firstOrNull {
            Matcher.baseTitle(it.displayTitle) == Matcher.baseTitle(item.title)
        }
        if (existing != null) {
            AppActions.pending.value = AppAction.OpenBook(existing.document)
            return@launch
        }
        val error = try {
            io {
                val d = ManualBooks.add(
                    store,
                    ManualBooks.Pick(
                        title = item.title,
                        author = item.author,
                        coverUrl = item.coverUrl,
                        pages = item.pages,
                        fraction = 0.0,
                        status = ReadStatus.TO_READ,
                    ),
                )
                // Pre-populate BookFacts if the SFF card already has series/tags/rating
                if (item.series != null || item.tags.isNotEmpty() || item.rating != null) {
                    val f = io.github.prithirajn.readync.data.BookFacts(
                        series = item.series,
                        seriesNumber = item.seriesNumber,
                        rating = item.rating,
                        ratingsCount = item.ratingsCount,
                        year = item.year,
                        genres = item.tags,
                        sources = listOf(item.source),
                        at = System.currentTimeMillis() / 1000,
                    )
                    store.update { s -> s.copy(facts = s.facts + (d to f)) }
                }
                // Link directly to Hardcover or Seekquel if the item came from there
                val extId = item.externalId
                if (!extId.isNullOrBlank()) {
                    val rb = RemoteBook(extId, item.title, item.author, coverUrl = item.coverUrl, pages = item.pages, year = item.year)
                    if (item.source.contains("Hardcover", ignoreCase = true) && store.snapshot.service(HardcoverTracker.id).linked) {
                        store.putLink(SyncEngine.linkFor(HardcoverTracker.id, d, rb, LinkSource.MANUAL))
                    } else if (item.source.contains("Seekquel", ignoreCase = true) && store.snapshot.service(SeekquelTracker.id).linked) {
                        val svc = store.snapshot.service(SeekquelTracker.id)
                        val session = Session(svc.credential).also { it.visibility = svc.visibility }
                        runCatching { SeekquelTracker.linkToBook(session, d, item.title, item.author, rb, 0) }
                        if (session.changed) store.updateService(SeekquelTracker.id) { it.copy(credential = session.encode()) }
                        store.putLink(SyncEngine.linkFor(SeekquelTracker.id, d, rb, LinkSource.MANUAL).copy(externalId = d, externalUuid = extId))
                    }
                }
                for (t in Trackers.all) {
                    val svc = store.snapshot.service(t.id)
                    if (svc.linked && svc.enabled) SyncEngine.queue(store, t.id, listOf(d))
                }
            }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't shelf the book"
        }
        if (error == null) {
            notify("Added to Want to Read", "${item.title} · syncing to your trackers")
            syncNow(quiet = true)
        } else {
            notify("Couldn't add book", error, error = true)
        }
    }
}

// ---- New & upcoming ----

/** Saves (or with null, forgets) your Metron API token, after checking Metron takes it; [done] says whether it did. */
internal fun AppViewModel.setMetronToken(token: String?, done: (Boolean) -> Unit) {
    viewModelScope.launch {
        val t = token?.trim()?.ifBlank { null }
        val ok = t == null || io { io.github.prithirajn.readync.source.UpcomingSff.metronTokenWorks(t) }
        if (ok) io {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(metronToken = t), releasesChecked = it.releasesChecked - "metron:pull" - "sff:comics", extras = it.extras - "metron.refused") }
            if (t == null) store.update { st -> st.copy(releases = st.releases.filterKeys { !it.startsWith("metron:") }) }
        }
        done(ok)
    }
}

internal fun AppViewModel.setReleaseSettings(change: (io.github.prithirajn.readync.data.ReleaseSettings) -> io.github.prithirajn.readync.data.ReleaseSettings) {
    viewModelScope.launch { io { store.update { it.copy(releaseSettings = change(it.releaseSettings)) }; io.github.prithirajn.readync.sync.Releases.tidy(store) } }
}

/** Stops showing a series' news (it can be shown again from the settings). */
internal fun AppViewModel.hideReleaseSeries(series: String) {
    viewModelScope.launch {
        io {
            val base = io.github.prithirajn.readync.sync.Matcher.baseTitle(series)
            store.update { it.copy(releasesHidden = it.releasesHidden + base) }
            io.github.prithirajn.readync.sync.Releases.tidy(store)
        }
        notify("Hidden", "$series won't show here. Show it again from New & upcoming's settings.")
    }
}

/**
 * When you last looked at Releases (unix seconds), and marks now: what was found after the
 * earlier time is shown as new. Null the first time, so nothing already listed shows as new.
 */
internal fun AppViewModel.releasesLooked(): Long? {
    val before = store.snapshot.extras["releases.lookedAt"]?.toLongOrNull()
    val now = System.currentTimeMillis() / 1000
    viewModelScope.launch { io { store.update { it.copy(extras = it.extras + ("releases.lookedAt" to now.toString())) } } }
    return before
}

/** No longer marked new ("Got it", or opened); null marks every release seen. */
internal fun AppViewModel.releaseSeen(key: String?) {
    viewModelScope.launch {
        io {
            store.update { s ->
                val changed = s.releases.filter { (k, r) -> (key == null || k == key) && !r.seen }.mapValues { it.value.copy(seen = true) }
                if (changed.isEmpty()) s else s.copy(releases = s.releases + changed)
            }
        }
    }
}

/** "Wrong story": the new chapters are another writer's story, not your book. Unlinked, and not looked for again. */
internal fun AppViewModel.wrongStory(key: String) {
    viewModelScope.launch {
        io {
            val s = store.snapshot
            val r = s.releases[key] ?: return@io
            val docs = s.webNovels.keys.filter { d -> s.books[d]?.let { io.github.prithirajn.readync.sync.Releases.chaptersOf(r, it.displayTitle) } == true }
            docs.forEach { io.github.prithirajn.readync.sync.Stories.unlink(store, it, forGood = true) }
            store.update { it.copy(releases = it.releases - key) }
        }
        notify("Unlinked", "That story isn't your book: its chapters won't show here again.")
    }
}

/** "Not this one": this release isn't shown (or found again); the rest of its series still is. */
internal fun AppViewModel.skipRelease(key: String) {
    val r = store.snapshot.releases[key] ?: return
    viewModelScope.launch {
        io { store.update { s -> s.releases[key]?.let { s.copy(releases = s.releases + (key to it.copy(skipped = true, seen = true))) } ?: s } }
        notify("Not shown", "${r.title} won't show in Releases again.")
    }
}

/**
 * A release onto your Want to Read. It stays in Releases (and its day is still followed) until
 * you start it.
 */
internal fun AppViewModel.wantRelease(r: io.github.prithirajn.readync.data.Release) {
    addFromCatalog(r.title, r.author, r.coverUrl) { }
    releaseSeen(r.key)
}

/** A release's price watched on Discover › Deals, looked up now. */
internal fun AppViewModel.watchReleasePrice(r: io.github.prithirajn.readync.data.Release) {
    viewModelScope.launch {
        val had = store.snapshot.releases[r.key]?.priceWatch?.takeIf { it in store.snapshot.priceWatch }
        if (had != null) { notify("Already tracking its price", "On Discover › Deals"); return@launch }
        var key = ""
        io { store.update { s -> io.github.prithirajn.readync.sync.Releases.watchPrice(s, r).also { key = it.second }.first } }
        notify("Tracking its price", "On Discover › Deals")
        io { runCatching { io.github.prithirajn.readync.source.BookPrices.refresh(store, force = key) } }
    }
}

/** A Coming in SFF book filled in from Goodreads now (it's been pulled off its shelf before its turn). */
internal fun AppViewModel.enrichRelease(key: String) {
    val r = store.snapshot.releases[key] ?: return
    if (r.facts?.checkedAt?.let { it > 0 } == true) return
    viewModelScope.launch {
        val f = io { io.github.prithirajn.readync.sync.Releases.factsFor(r) } ?: return@launch
        io { store.update { s -> s.releases[key]?.let { s.copy(releases = s.releases + (key to it.copy(facts = f))) } ?: s } }
    }
}

internal fun AppViewModel.unhideReleaseSeries(base: String) {
    viewModelScope.launch { io { store.update { it.copy(releasesHidden = it.releasesHidden - base, releasesChecked = it.releasesChecked - ("series:$base") - ("author:$base")) } } }
}

/** Looks at every series again now, instead of waiting for its daily turn. */
internal fun AppViewModel.checkReleasesNow(done: (Int) -> Unit) {
    viewModelScope.launch {
        val n = io {
            store.update { it.copy(releasesChecked = emptyMap()) }
            var total = 0
            // A few rounds, each within its time limit, until every series has had its look.
            repeat(4) { total += runCatching { io.github.prithirajn.readync.sync.Releases.check(store) }.getOrDefault(0) }
            total
        }
        done(n)
    }
}

// ---- Comics ----

/**
 * Sets which issues each volume of a comic holds, as you know them ([first issue, last issue]
 * per volume, in order); null goes back to the trackers' or the estimate. Volumes after your
 * last one are taken to be the same size.
 */
internal fun AppViewModel.setComicVolumes(key: String, ranges: List<Pair<Double, Double>>?, done: (String?) -> Unit = {}) {
    val clean = ranges?.filter { (a, b) -> a > 0 && b >= a && b - a <= 100 }
    if (ranges != null && (clean.isNullOrEmpty() || clean.size != ranges.size)) { done("Each volume needs a first and last issue, the last not before the first"); return }
    if (clean != null && clean.zipWithNext().any { (x, y) -> y.first <= x.second }) { done("Volumes can't share issues; each starts after the one before ends"); return }
    viewModelScope.launch {
        io {
            store.update { st ->
                val title = st.comicMaps[key]?.title ?: st.mangaMaps[key]?.title ?: ""
                if (clean == null) st.copy(comicCustom = st.comicCustom - key, comicMaps = st.comicMaps - key, comicMissing = st.comicMissing - key, mangaMissing = st.mangaMissing - key)
                else st.copy(
                    comicCustom = st.comicCustom + (key to io.github.prithirajn.readync.source.ComicCollections.Map(
                        title,
                        clean.mapIndexed { i, (a, b) ->
                            io.github.prithirajn.readync.source.ComicCollections.Volume((i + 1).toString(), generateSequence(a) { it + 1 }.takeWhile { it <= b + 1e-9 }.toList())
                        },
                        io.github.prithirajn.readync.source.ComicCollections.YOURS, System.currentTimeMillis() / 1000,
                    )),
                    comicPerVolume = st.comicPerVolume - key,
                )
            }
            io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() }
        }
        done(null)
        notify(if (clean == null) "Volumes reset" else "Volumes saved", if (clean == null) "Looked up again on the next sync." else "Your library follows them now.")
        syncNow(quiet = true)
    }
}

/** Pages in each chapter or issue of a series (null: back to the usual), for the one you're part-way through. */
internal fun AppViewModel.setPagesPer(key: String, pages: Int?) {
    viewModelScope.launch {
        io {
            store.update { st -> st.copy(pagesPer = if (pages == null || pages <= 0) st.pagesPer - key else st.pagesPer + (key to pages.coerceIn(1, 500))) }
            io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() }
        }
    }
}

/** Looks up the covers of a comic volume's single issues (once each; ones not found aren't asked again). */
internal fun AppViewModel.loadIssueCovers(series: String, issues: List<Double>) {
    val base = io.github.prithirajn.readync.sync.Matcher.baseTitle(series)
    val todo = issues.map { n -> "$base|${io.github.prithirajn.readync.sync.ComicIssues.label(n)}" to n }
        .filter { (k, _) -> k !in store.snapshot.issueCovers && coversLooking.add(k) }
    if (todo.isEmpty()) return
    viewModelScope.launch {
        io {
            val hc = store.snapshot.service("hardcover").takeIf { it.linked && !it.needsReauth }
            val search: ((String) -> List<io.github.prithirajn.readync.trackers.RemoteBook>)? = hc?.let { svc ->
                { q: String -> io.github.prithirajn.readync.trackers.HardcoverTracker.search(io.github.prithirajn.readync.trackers.Session(svc.credential), q, null) }
            }
            for ((k, n) in todo) {
                val url = runCatching { io.github.prithirajn.readync.source.IssueCovers.find(series, n, search) }.getOrNull()
                store.update { it.copy(issueCovers = it.issueCovers + (k to (url ?: ""))) }
                coversLooking.remove(k)
            }
        }
    }
}

/**
 * The series a manga or comic book in the library belongs to: (the key its volumes are kept
 * under, its title, whether it's a comic). Null for other books.
 */
internal fun AppViewModel.seriesOf(book: io.github.prithirajn.readync.data.Book): Triple<String, String, Boolean>? {
    val docs = listOf(book.document) + book.aliases
    val comic = docs.any { it.startsWith("comic:") }
    if (!comic && docs.none { it.startsWith("manga:") }) return null
    val title = io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(book.title ?: return null)
    val s = store.snapshot
    val base = io.github.prithirajn.readync.sync.Matcher.baseTitle(title)
    val key = docs.firstNotNullOfOrNull { s.extras[io.github.prithirajn.readync.sync.Collected.seriesKey(it)] }
        ?: s.comicMaps.entries.firstOrNull { io.github.prithirajn.readync.sync.Matcher.baseTitle(it.value.title) == base }?.key
        ?: s.mangaMaps.entries.firstOrNull { io.github.prithirajn.readync.sync.Matcher.baseTitle(it.value.title) == base }?.key
        ?: ("-3:" + io.github.prithirajn.readync.sync.MangaSources.loggedKey(title).removePrefix("logged:"))
    return Triple(key, title, comic)
}

/** Sets how many issues each collected volume of a comic holds (null: back to Hardcover's or the usual six), then re-reads. */
internal fun AppViewModel.setComicPerVolume(key: String, per: Int?) {
    viewModelScope.launch {
        io {
            store.update { st ->
                st.copy(
                    comicPerVolume = if (per == null) st.comicPerVolume - key else st.comicPerVolume + (key to per.coerceIn(1, 50)),
                    comicMaps = if (per == null) st.comicMaps - key else st.comicMaps,
                    comicMissing = st.comicMissing - key,
                )
            }
            io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() }
        }
    }
}

/**
 * How a series is read: as whole books (collected editions) or by issue or chapter; null goes back
 * to what its chapter names say. Its books are placed again at once.
 */
internal fun AppViewModel.setSeriesForm(key: String, form: String?) {
    viewModelScope.launch {
        io {
            store.update { st ->
                val k = io.github.prithirajn.readync.sync.Collected.formKey(key)
                st.copy(extras = if (form == null) st.extras - k else st.extras + (k to form))
            }
            io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() }
        }
    }
}

// ---- AniList ----

/** Keeps the API client id you registered on AniList, ready for sign-in. */
internal fun AppViewModel.setAniListClient(id: String) {
    viewModelScope.launch { io { store.update { it.copy(mangaLinks = it.mangaLinks.copy(anilistClientId = id.trim().takeIf { s -> s.isNotEmpty() })) } } }
}

/** Checks a token AniList gave and links the account with it. */
internal fun AppViewModel.linkAniList(token: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val t = token.trim()
            if (!io.github.prithirajn.readync.source.AniList.looksLikeToken(t)) throw IllegalArgumentException("That isn't an AniList token; copy the whole long text AniList shows.")
            val me = io { io.github.prithirajn.readync.source.AniList.viewer(t) }
            io {
                store.update {
                    it.copy(mangaLinks = it.mangaLinks.copy(
                        anilist = io.github.prithirajn.readync.data.AniListAccount(it.anilistClientId.orEmpty(), t, me.id, me.name, read = it.anilist?.read ?: true, send = it.anilist?.send ?: true),
                        anilistOkAt = 0L, anilistError = null,
                    ))
                }
            }
            done(null)
            notify("AniList linked", "Signed in as ${me.name}. Reading your manga list.")
            io { io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() } }
            syncNow(quiet = true)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't sign in to AniList")
        }
    }
}

internal fun AppViewModel.setAniListOptions(read: Boolean? = null, send: Boolean? = null) {
    viewModelScope.launch {
        io { store.update { st -> st.anilist?.let { a -> st.copy(mangaLinks = st.mangaLinks.copy(anilist = a.copy(read = read ?: a.read, send = send ?: a.send))) } ?: st } }
    }
}

internal fun AppViewModel.checkAniList() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() } }
        Health.anilist(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

internal fun AppViewModel.removeAniList() {
    viewModelScope.launch {
        io { store.update { it.copy(mangaLinks = it.mangaLinks.copy(anilist = null, anilistOkAt = 0L, anilistError = null, alSent = emptyMap())) } }
        notify("AniList disconnected", "Nothing was changed on AniList; your volumes remain in your library.")
    }
}

// ---- MyAnimeList ----

internal fun AppViewModel.setMalClient(id: String) {
    viewModelScope.launch { io { store.update { it.copy(mangaLinks = it.mangaLinks.copy(malClientId = id.trim().takeIf { s -> s.isNotEmpty() })) } } }
}

/** Swaps the code MAL's sign-in page gave for tokens, and links the account. */
internal fun AppViewModel.linkMal(clientId: String, code: String, verifier: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val t = io { io.github.prithirajn.readync.source.MyAnimeList.exchange(clientId, code, verifier) }
            val me = io { io.github.prithirajn.readync.source.MyAnimeList.me(t.access) }
            io {
                store.update {
                    it.copy(mangaLinks = it.mangaLinks.copy(
                        mal = io.github.prithirajn.readync.data.MalAccount(clientId.trim(), t.access, t.refresh, t.expiresAt, me.second, read = it.mal?.read ?: true, send = it.mal?.send ?: true),
                        malClientId = clientId.trim(), malOkAt = 0L, malError = null,
                    ))
                }
            }
            done(null)
            notify("MyAnimeList linked", "Signed in as ${me.second}. Reading your manga list.")
            checkMal()
        } catch (e: Exception) {
            done(e.message ?: "Couldn't sign in to MyAnimeList")
        }
    }
}

internal fun AppViewModel.setMalOptions(read: Boolean? = null, send: Boolean? = null) {
    viewModelScope.launch {
        io { store.update { st -> st.mal?.let { a -> st.copy(mangaLinks = st.mangaLinks.copy(mal = a.copy(read = read ?: a.read, send = send ?: a.send))) } ?: st } }
    }
}

internal fun AppViewModel.checkMal() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() } }
        Health.mal(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

internal fun AppViewModel.removeMal() {
    viewModelScope.launch {
        io { store.update { it.copy(mangaLinks = it.mangaLinks.copy(mal = null, malOkAt = 0L, malError = null, malSent = emptyMap())) } }
        notify("MyAnimeList disconnected", "Nothing was changed on MyAnimeList; your volumes remain in your library.")
    }
}

/** Where you buy books (Deals › Shops in…): kept on the phone; new watches and Kindle sign-in follow it. */
internal fun AppViewModel.setRegion(code: String) {
    val r = io.github.prithirajn.readync.data.Regions.byCode(code) ?: return
    store.update { s -> s.copy(extras = s.extras + (io.github.prithirajn.readync.data.Regions.KEY to r.code)) }
    notify("Shopping in ${r.name}", "New books are priced at ${io.github.prithirajn.readync.source.BookPrices.lookedAt(r)}.")
}
