package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.source.SiteReading
import io.github.prithirajn.readync.source.WebChapters
import io.github.prithirajn.readync.source.WebNovels

/**
 * Web novels kept in step with the story's own site (8 Dec), both ways, for sites you turned it on
 * for (Sync › Backup › Web novels you follow). Royal Road (checked against a real account), and as
 * beta (built without an account there) Scribble Hub, AO3, Wattpad and Novel Updates:
 * - In: the chapter your list there says you're at. Further than here → the book's progress by
 *   chapter (a book only followed gets the percentage; a book in your reader keeps its place, and
 *   trackers get the furthest of the two). AO3 says only which works you've opened: those move to Reading.
 * - Out: a chapter you reached in your reader, further than the site has, is opened on the site in
 *   the app's browser (signed in), which is how these sites note what you've read. Not Novel
 *   Updates (it links to chapters on other sites).
 * - AO3, if you turn it on: kudos on a work when you finish it.
 * Every few hours; pages are read in the app's own browser, where you signed in on the site.
 */
object WebSiteSync {
    const val RR = "royalroad"
    const val KUDOS = "webSync.ao3.kudos"
    internal const val EVERY_S = 3 * 3600L
    internal const val SENDS_PER_SITE = 5

    fun onKey(site: String) = "webSync.$site"
    fun atKey(site: String) = "webSync.$site.at"
    fun outKey(site: String) = "webSync.$site.signedOut"

    fun on(s: io.github.prithirajn.readync.data.Snapshot, site: String) = s.extras[onKey(site)] == "1"

    fun set(store: Store, site: String, on: Boolean) = store.update { s ->
        s.copy(extras = if (on) s.extras + (onKey(site) to "1") - outKey(site) - atKey(site) else s.extras - onKey(site))
    }
}

internal fun SyncEngine.webSiteReading() {
    runCatching { royalRoadReading() }
    for (spec in SiteReading.Spec.values()) {
        if (SyncEngine.syncWanted) return
        runCatching { otherSiteReading(spec) }.onFailure { store.log(null, "${spec.siteName}: ${it.message ?: "couldn't keep in step"}", error = true) }
    }
}

/** Due for its every-few-hours look (and marks it looked at); false when off or looked at lately. */
private fun SyncEngine.due(key: String): Boolean {
    val s0 = store.snapshot
    if (!WebSiteSync.on(s0, key)) return false
    val now = System.currentTimeMillis() / 1000
    if (now - (s0.extras[WebSiteSync.atKey(key)]?.toLongOrNull() ?: 0L) < WebSiteSync.EVERY_S) return false
    store.update { s -> s.copy(extras = s.extras + (WebSiteSync.atKey(key) to now.toString())) }
    return true
}

private fun SyncEngine.signedOut(key: String, name: String) {
    val now = System.currentTimeMillis() / 1000
    store.update { s -> s.copy(extras = s.extras + (WebSiteSync.outKey(key) to now.toString())) }
    store.log(null, "$name: signed out, so reading there isn't kept in step. Sign in again under Web novels you follow.", error = true)
}

internal fun SyncEngine.royalRoadReading() {
    val site = WebSiteSync.RR
    if (!due(site)) return
    val followed = ArrayList<SiteReading.Followed>()
    var page = 1
    while (page <= 5) {
        val url = "https://www.royalroad.com/my/follows" + if (page > 1) "?page=$page" else ""
        val html = WebNovels.signedInPage(url) ?: break
        if (SiteReading.royalRoadSignedOut(html)) { signedOut(site, "Royal Road"); return }
        val got = SiteReading.royalRoadFollows(html)
        followed += got
        if (got.isEmpty() || !Regex("[?&]page=${page + 1}\\b").containsMatchIn(html)) break
        page++
    }
    if (followed.isEmpty()) return
    store.update { s -> s.copy(extras = s.extras - WebSiteSync.outKey(site)) }
    keepInStep("Royal Road", followed, sends = true)
}

internal fun SyncEngine.otherSiteReading(spec: SiteReading.Spec) {
    if (!due(spec.key)) return
    val list = when (spec) {
        SiteReading.Spec.AO3 -> {
            val home = WebNovels.signedInPage("https://archiveofourown.org/") ?: return
            val user = SiteReading.ao3User(home) ?: run { signedOut(spec.key, spec.siteName); return }
            "https://archiveofourown.org/users/$user/readings"
        }
        SiteReading.Spec.SCRIBBLE_HUB -> "https://www.scribblehub.com/reading-list/"
        SiteReading.Spec.WATTPAD -> "https://www.wattpad.com/library"
        SiteReading.Spec.NOVEL_UPDATES -> "https://www.novelupdates.com/reading-list/"
    }
    val html = WebNovels.signedInPage(list) ?: return
    if (SiteReading.signedOut(html)) { signedOut(spec.key, spec.siteName); return }
    val followed = SiteReading.followed(spec, html)
    store.update { s -> s.copy(extras = s.extras - WebSiteSync.outKey(spec.key)) }
    if (followed.isEmpty()) return
    if (spec == SiteReading.Spec.NOVEL_UPDATES) novelUpdatesIn(followed) else keepInStep(spec.siteName, followed, sends = true)
    if (spec == SiteReading.Spec.AO3) {
        ao3Opened(followed)
        if (store.snapshot.extras[WebSiteSync.KUDOS] == "1") ao3Kudos()
    }
}

/** The book here for a story on the site: by its story page. */
private fun findStory(s: io.github.prithirajn.readync.data.Snapshot, storyUrl: String): Pair<String, WebNovel>? {
    val canon = WebNovels.canonical(storyUrl) ?: return null
    return s.webNovels.entries.firstOrNull { WebNovels.canonical(it.value.url) == canon }?.toPair()
}

/** Your place there comes in; chapters you reached in your reader go out. */
private fun SyncEngine.keepInStep(siteName: String, followed: List<SiteReading.Followed>, sends: Boolean) {
    val now = System.currentTimeMillis() / 1000
    var sent = 0
    for (f in followed) {
        val s = store.snapshot
        val (doc, w) = findStory(s, f.storyUrl) ?: continue
        val book = s.books[doc] ?: continue
        if (book.status == ReadStatus.DNF) continue
        val list = WebChapters.cached(w.url) ?: WebChapters.refresh(w.url) ?: continue
        val there = SiteReading.numberOf(list, f.lastReadUrl, f.lastReadTitle)

        // In: read further on the site.
        if (there != null && there > (w.siteRead ?: 0)) {
            store.update { x ->
                x.webNovels[doc]?.let { cur -> x.copy(webNovels = x.webNovels + (doc to cur.copy(siteRead = there, siteReadTitle = f.lastReadTitle, siteReadAt = now))) } ?: x
            }
            val total = w.chapters?.takeIf { it > 0 } ?: list.size
            if (ManualBooks.isManual(book)) {
                // Only followed (no copy to read in): its progress is the chapter, kept short of Finished while it's ongoing.
                val pct = Math.floor(there * 100.0 / total).toInt().let { if (w.complete == true) it else it.coerceAtMost(97) }.coerceIn(1, 100)
                if (pct > book.percent) runCatching { ManualBooks.setPercent(store, doc, pct) }
            } else {
                ManualBooks.queueEverywhere(store, doc)
            }
            store.log(null, "“${book.displayTitle}”: read to ${f.lastReadTitle ?: "chapter $there"} on $siteName")
            continue
        }

        // Out: further in your reader than the site has.
        if (!sends || ManualBooks.isManual(book) || sent >= WebSiteSync.SENDS_PER_SITE) continue
        val here = WebProgress.copyChapter(w, book.percent) ?: continue
        val known = maxOf(there ?: 0, w.siteRead ?: 0, w.siteSent ?: 0)
        if (here <= known) continue
        val chapter = list.getOrNull(here - 1) ?: continue
        sent++
        val opened = WebNovels.signedInPage(chapter.url)
        if (opened == null || SiteReading.signedOut(opened) || SiteReading.royalRoadSignedOut(opened)) { store.log(null, "$siteName: couldn't open ${chapter.title} to mark it read"); continue }
        store.update { x ->
            x.webNovels[doc]?.let { cur -> x.copy(webNovels = x.webNovels + (doc to cur.copy(siteSent = here, siteRead = maxOf(here, cur.siteRead ?: 0), siteReadTitle = chapter.title, siteReadAt = now))) } ?: x
        }
        store.log(null, "“${book.displayTitle}”: ${WebChapters.label(chapter)} marked read on $siteName")
    }
}

/**
 * Novel Updates: the release your reading list is on ("c45"). Matched to a book here by title;
 * a book with its story page gets it as read on the site, by number.
 */
private fun SyncEngine.novelUpdatesIn(followed: List<SiteReading.Followed>) {
    val now = System.currentTimeMillis() / 1000
    for (f in followed) {
        val no = SiteReading.nuChapter(f.lastReadTitle) ?: continue
        val s = store.snapshot
        val base = Matcher.baseTitle(f.title)
        val book = s.books.values.firstOrNull { it.title != null && Matcher.baseTitle(it.title) == base } ?: continue
        val w = s.webNovels[book.document]
        if (w != null) {
            if (no <= (w.siteRead ?: 0)) continue
            store.update { x -> x.webNovels[book.document]?.let { cur -> x.copy(webNovels = x.webNovels + (book.document to cur.copy(siteRead = no, siteReadTitle = f.lastReadTitle, siteReadAt = now))) } ?: x }
            val total = w.chapters?.takeIf { it > 0 }
            if (ManualBooks.isManual(book) && total != null) {
                val pct = Math.floor(no * 100.0 / total).toInt().let { if (w.complete == true) it else it.coerceAtMost(97) }.coerceIn(1, 100)
                if (pct > book.percent) runCatching { ManualBooks.setPercent(store, book.document, pct) }
            } else ManualBooks.queueEverywhere(store, book.document)
        } else {
            // No story page to count chapters by: noted, and a book not started yet moves to Reading.
            val key = "webSync.novelupdates.at.${book.document}"
            if ((s.extras[key]?.toIntOrNull() ?: 0) >= no) continue
            store.update { x -> x.copy(extras = x.extras + (key to no.toString())) }
            if (ManualBooks.isManual(book) && book.status == ReadStatus.TO_READ) runCatching { ManualBooks.setStatus(store, book.document, ReadStatus.READING) }
        }
        store.log(null, "“${book.displayTitle}”: on ${f.lastReadTitle} on Novel Updates")
    }
}

/** AO3 history lists works you've opened: one still Want to Read here (only followed) moves to Reading. */
private fun SyncEngine.ao3Opened(followed: List<SiteReading.Followed>) {
    for (f in followed) {
        val s = store.snapshot
        val (doc, _) = findStory(s, f.storyUrl) ?: continue
        val book = s.books[doc] ?: continue
        if (ManualBooks.isManual(book) && book.status == ReadStatus.TO_READ) {
            runCatching { ManualBooks.setStatus(store, doc, ReadStatus.READING) }
            store.log(null, "“${book.displayTitle}”: opened on AO3, so Reading")
        }
    }
}

/**
 * Kudos on AO3 works you've finished (once each; you turned it on). The work's page gives the form's
 * token; the kudos goes with your AO3 sign-in from the app's browser.
 */
private fun SyncEngine.ao3Kudos() {
    val s = store.snapshot
    var left = 3
    for ((doc, w) in s.webNovels) {
        if (left <= 0) return
        if (w.site != "AO3") continue
        val book = s.books[doc] ?: continue
        if (book.status != ReadStatus.FINISHED || s.extras["ao3.kudos.$doc"] != null) continue
        val id = Regex("/works/(\\d+)").find(w.url)?.groupValues?.get(1) ?: continue
        left--
        val page = WebNovels.signedInPage("https://archiveofourown.org/works/$id?view_adult=true") ?: continue
        val token = Regex("name=\"authenticity_token\"[^>]*value=\"([^\"]+)\"").find(page)?.groupValues?.get(1)
            ?: Regex("<meta[^>]*name=\"csrf-token\"[^>]*content=\"([^\"]+)\"").find(page)?.groupValues?.get(1) ?: continue
        val cookies = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://archiveofourown.org") }.getOrNull() ?: continue
        val r = runCatching {
            Http.request("POST", "https://archiveofourown.org/kudos.js", mapOf(
                "Cookie" to cookies, "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
                "X-CSRF-Token" to token, "X-Requested-With" to "XMLHttpRequest", "Accept" to "application/json, text/javascript, */*",
                "Referer" to "https://archiveofourown.org/works/$id", "User-Agent" to Http.defaultUserAgent,
            ), body = "authenticity_token=${Http.enc(token)}&kudo%5Bcommentable_id%5D=$id&kudo%5Bcommentable_type%5D=Work", timeoutMs = 15_000)
        }.getOrNull()
        // 201 left; 422 already left (yours, or you're its author): either way, done.
        if (r != null && (r.ok || r.code == 422)) {
            store.update { x -> x.copy(extras = x.extras + ("ao3.kudos.$doc" to (System.currentTimeMillis() / 1000).toString())) }
            if (r.ok) store.log(null, "“${book.displayTitle}”: kudos left on AO3")
        }
    }
}
