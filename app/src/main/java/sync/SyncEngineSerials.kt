package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.sync.SyncEngine.*
import io.github.prithirajn.readync.sync.SyncEngine.Companion.DAY
import io.github.prithirajn.readync.sync.SyncEngine.Companion.FEEDS_PER_SYNC
import io.github.prithirajn.readync.sync.SyncEngine.Companion.FEED_EVERY_S
import io.github.prithirajn.readync.sync.SyncEngine.Companion.PUBLISHED_PER_SYNC
import io.github.prithirajn.readync.sync.SyncEngine.Companion.SERIAL_PAGES_PER_SYNC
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
 * Ongoing web novels you've caught up with are checked on their site once a day: when the
 * story is complete, the book is sent again so trackers get Finished.
 */
/**
 * Books whose EPUB carries its story's link (a web novel saved by FanFicFare, WebToEpub, a
 * CrossPoint plugin…) linked to that story, a few per sync; a copy downloaded again sets which
 * chapters you have.
 */
internal fun SyncEngine.storiesFromEpubs() {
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
internal fun SyncEngine.publishedSerials() {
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

/**
 * Web novels' covers, from the story's own page (28 Dec: new-chapters cards had none), a few a sync, each
 * looked for once.
 */
internal fun SyncEngine.storyCovers() {
    for (doc in Releases.coversWanted(store.snapshot).take(SERIAL_PAGES_PER_SYNC)) {
        val w = store.snapshot.webNovels[doc] ?: continue
        // No answer (offline, a busy site): looked for again next time.
        val got = runCatching { io.github.prithirajn.readync.source.WebNovels.fetch(w.url) }.getOrNull() ?: continue
        store.update { s -> s.webNovels[doc]?.let { s.copy(webNovels = s.webNovels + (doc to it.copy(coverUrl = got.coverUrl ?: "none", author = got.author ?: "none"))) } ?: s }
    }
    val with = Releases.withStoryCovers(store.snapshot)
    if (with !== store.snapshot) store.update { Releases.withStoryCovers(it) }
}

internal fun SyncEngine.refreshSerials() {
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
        if (was != null && nowCh != null && nowCh > was) Releases.webNovelGrew(store, doc, book.displayTitle, was, nowCh, next.latestUrl ?: next.url, next.site, next.latestTitle, book.coverUrl?.takeIf { it.isNotBlank() } ?: next.cover)
        if (next.complete == true) {
            store.log(null, "${book.displayTitle} is complete on ${next.site}")
            for (t in Trackers.all) if (store.snapshot.service(t.id).let { sv -> sv.linked && sv.enabled }) queue(store, t.id, listOf(doc))
        }
    }
}

/**
 * Web novels' chapter lists (for which chapter each highlight is in, and chapter-based progress),
 * read from the story's site: when there's none yet, or the story has more chapters than the list,
 * at most a day apart; a few stories a sync, those with highlights and those you're reading first.
 */
internal fun SyncEngine.webChapterLists() {
    val now = System.currentTimeMillis() / 1000
    val wc = io.github.prithirajn.readync.source.WebChapters
    val s = store.snapshot
    val withClips = runCatching { Highlights.all(s).map { it.clip.document }.toSet() }.getOrDefault(emptySet())
    val due = s.webNovels.entries.filter { (doc, w) ->
        val book = s.books[doc] ?: return@filter false
        if (book.held) return@filter false
        val wanted = doc in withClips || book.status == ReadStatus.READING
        if (!wanted) return@filter false
        val have = wc.cached(w.url)
        have == null || ((w.chapters ?: 0) > have.size && now - wc.cachedAt(w.url) >= DAY / 4) || now - wc.cachedAt(w.url) >= 7 * DAY
    }.sortedByDescending { it.key in withClips }.take(3)
    for ((doc, w) in due) {
        val list = runCatching { wc.refresh(w.url) }.getOrNull()
        if (list != null) store.log(null, "Read ${list.size} chapters of \u201C${s.books[doc]?.displayTitle}\u201D from ${w.site}")
    }
}
