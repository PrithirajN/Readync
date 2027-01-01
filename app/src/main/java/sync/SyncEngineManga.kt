package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.sync.SyncEngine.*
import io.github.prithirajn.readync.sync.SyncEngine.Companion.COMIC_RECHECK_DAYS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.DAY
import io.github.prithirajn.readync.sync.SyncEngine.Companion.MANGA_ACTIVE_DAYS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.MANGA_BUDGET_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.MANGA_LOOKUPS_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.MANGA_ORIGINS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.MANGA_RETRY_DAYS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.adoptTrackerNames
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

/** Kept for callers of the old name: manga and comics from every source. */
internal fun SyncEngine.pullMihon() = pullManga()

/**
 * What you've read in Mihon: on this phone (its backups) and on another device (sent with Send to
 * Readync), one series read on both counted once. Null when neither is set up.
 */
internal fun SyncEngine.readMihon(): List<io.github.prithirajn.readync.source.MihonBackup.Series>? {
    val here = readMihonHere()
    val sent = readMihonSent()
    if (here == null && sent == null) return null
    return io.github.prithirajn.readync.source.MihonSend.merge(here.orEmpty(), sent.orEmpty())
}

/**
 * Looks for a new Send to Readync message and keeps it. True when one came. Errors are noted on
 * the pairing and the last one received is still used.
 */
internal fun SyncEngine.pollMihonSend(): Boolean {
    val p = store.snapshot.mangaLinks.sendPair ?: return false
    val now = System.currentTimeMillis() / 1000
    return try {
        val got = io.github.prithirajn.readync.source.MihonSend.check(p.topic, p.key, p.lastId, p.relay)
        if (got == null) {
            store.update { s -> s.copy(mangaLinks = s.mangaLinks.copy(sendPair = s.mangaLinks.sendPair?.copy(checkedAt = now, error = null))) }
            false
        } else {
            // An older backup sent after a newer one isn't put over it.
            if (io.github.prithirajn.readync.source.MihonSend.older(got.json, io.github.prithirajn.readync.source.MihonSend.keptJson())) {
                store.update { s -> s.copy(mangaLinks = s.mangaLinks.copy(sendPair = s.mangaLinks.sendPair?.copy(lastId = got.id, checkedAt = now, error = null))) }
                store.log("mihon", "Mihon on ${got.json.optString("from").ifBlank { "another device" }}: an older backup came in after a newer one; the newer one stays")
                return false
            }
            io.github.prithirajn.readync.source.MihonSend.keep(got.json)
            val n = got.json.optJSONArray("s")?.length() ?: 0
            val from = got.json.optString("from").takeIf { it.isNotBlank() }
            store.update { s ->
                s.copy(mangaLinks = s.mangaLinks.copy(sendPair = s.mangaLinks.sendPair?.copy(
                    lastId = got.id, receivedAt = now, sentAt = got.json.optLong("at") / 1000, from = from, series = n, checkedAt = now, error = null,
                )))
            }
            store.log("mihon", "Mihon on ${from ?: "another device"}: reading for $n series came in" + (got.json.optLong("b").takeIf { it > 0 }?.let { b -> ", from a backup made " + java.time.Instant.ofEpochMilli(b).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm")) } ?: "") + (io.github.prithirajn.readync.source.MihonSend.lastRead(got.json)?.let { (what, at) -> "; last read there: $what, " + java.time.Instant.ofEpochSecond(at).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm")) } ?: ""))
            true
        }
    } catch (e: Exception) {
        val msg = e.message ?: "Couldn't reach the relay"
        store.update { s -> s.copy(mangaLinks = s.mangaLinks.copy(sendPair = s.mangaLinks.sendPair?.copy(checkedAt = now, error = msg))) }
        false
    }
}

/** What another device sent (looked for again first), or null when none is paired. */
internal fun SyncEngine.readMihonSent(): List<io.github.prithirajn.readync.source.MihonBackup.Series>? {
    store.snapshot.mangaLinks.sendPair ?: return null
    pollMihonSend()
    return io.github.prithirajn.readync.source.MihonSend.kept().orEmpty()
}

/** Mihon's newest backup in the chosen folder (or shared here), or null when there's none set (errors noted). */
internal fun SyncEngine.readMihonHere(): List<io.github.prithirajn.readync.source.MihonBackup.Series>? {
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
internal fun SyncEngine.readAniList(): List<io.github.prithirajn.readync.source.AniList.Entry>? {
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
internal fun SyncEngine.malToken(): String? {
    val m = store.snapshot.mal ?: return null
    if (m.expiresAt - 3600 > System.currentTimeMillis() / 1000) return m.token
    val t = io.github.prithirajn.readync.source.MyAnimeList.refresh(m.clientId, m.refresh)
    store.update { s -> s.copy(mangaLinks = s.mangaLinks.copy(mal = s.mal?.copy(token = t.access, refresh = t.refresh.ifBlank { m.refresh }, expiresAt = t.expiresAt))) }
    return t.access
}

/** Your MyAnimeList manga list, or null when not linked or reading is off. */
internal fun SyncEngine.readMal(): List<io.github.prithirajn.readync.source.MyAnimeList.Entry>? {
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
internal fun SyncEngine.sendMal(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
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
internal fun SyncEngine.pullManga() {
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
        val form = Collected.formOf(store.snapshot.extras, s)
        val wasForm = store.snapshot.extras[Collected.nowKey(s.key)]
        if (form == Collected.WHOLE) {
            moved += pullWhole(s, docsToQueue, replace = wasForm != Collected.WHOLE)
            continue
        }
        if (wasForm != Collected.PARTS) store.update { st -> st.copy(extras = st.extras + (Collected.nowKey(s.key) to Collected.PARTS)) }
        if (ComicIssues.isComic(s)) {
            val id = comicId(s)
            val cm = comicMap(s, now, mayLookUp()) { mangaLookups++ }
            if (cm != null) {
                val pages = store.snapshot.pagesPer[s.key] ?: ComicIssues.TYPICAL_ISSUE_PAGES
                moved += applyMangaBooks(s, ComicIssues.volumes(cm, s.chapters, pages), docsToQueue, comic = false,
                    docOf = { "comic:$id:v${it.volume}" }, titleOf = { MangaVolumes.title(MangaSources.seriesTitleOf(s.title), it.volume) },
                    numbersOf = { p -> cm.volumes.firstOrNull { it.number == p.volume }?.issues.orEmpty() })
                // Issues not collected yet stay single issues until their volume is out.
                if (cm.exact) moved += applyMangaBooks(s, ComicIssues.uncollected(cm, s.chapters, pages), docsToQueue, comic = true, docOf = { "comic:$id:${it.volume}" }, titleOf = { ComicIssues.title(MangaSources.seriesTitleOf(s.title), it.volume) })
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
                    map = MangaVolumes.settle(MangaVolumes.estimate(estId, s.title, furthest, MangaVolumes.TYPICAL_PER_VOLUME, now), s)
                    val m = map
                    store.update { st -> st.copy(mangaMaps = st.mangaMaps + (s.key to m)) }
                }
            }
            // Kept before MangaDex was asked whether a series is finished: asked once.
            if (map.source == "mangadex" && map.complete == null && !s.complete && mayLookUp()) { mangaLookups++; map = io.github.prithirajn.readync.source.MangaDex.withStatus(map) }
            val settled = MangaVolumes.settle(map, s)
            if (settled != store.snapshot.mangaMaps[s.key]) store.update { st -> st.copy(mangaMaps = st.mangaMaps + (s.key to settled)) }
            val m = settled
            moved += applyMangaBooks(s, MangaVolumes.of(m, s.chapters, pages), docsToQueue, comic = false, docOf = { "manga:${m.mangadexId}:v${it.volume}" },
                titleOf = { if (MangaVolumes.oneBook(m, s)) MangaSources.seriesTitleOf(s.title) else MangaVolumes.title(s.title, it.volume) }, oldTitleOf = { MangaVolumes.title(s.title, it.volume) },
                numbersOf = { p -> m.volumes.firstOrNull { it.number == p.volume }?.chapters?.map { it.number }.orEmpty() })
            // Chapters out but not yet in a volume: shown toward the volume to come, sent once it's out.
            if (!m.estimated && m.source != "you") {
                moved += applyMangaBooks(s, MangaVolumes.upcoming(m, s.chapters, pages), docsToQueue, comic = false, held = true,
                    docOf = { "manga:${m.mangadexId}:v${it.volume}" }, titleOf = { MangaVolumes.title(s.title, it.volume) })
            }
        }
        runCatching { mangaCovers(s) }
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
 * Covers for a series' books: one that has none takes the source's, and one whose picture can't be
 * opened outside Mihon (some sites only give it to their own pages) takes MangaDex's. Each address is
 * tried once a day until it opens.
 */
internal fun SyncEngine.mangaCovers(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
    val snap = store.snapshot
    val mine = snap.books.values.filter { snap.extras[Collected.seriesKey(it.document)] == s.key && (it.coverUrl == null || it.coverUrl == s.coverUrl) }
    if (mine.isEmpty()) return
    val key = "coverTried:" + s.key
    val was = snap.extras[key].orEmpty()
    var url = s.coverUrl
    if (url == null || was != "ok $url") {
        val today = java.time.LocalDate.now().toString()
        if (was == "$today $url") { if (url != null && mine.none { it.coverUrl == null }) return } else {
            val opens = url != null && io.github.prithirajn.readync.net.Http.picture(url) != null
            store.update { it.copy(extras = it.extras + (key to if (opens) "ok $url" else "$today $url")) }
            if (!opens) url = snap.mangaMaps[s.key]?.takeIf { it.source == "mangadex" && it.mangadexId.isNotBlank() }
                ?.let { io.github.prithirajn.readync.source.MangaDex.cover(it.mangadexId) } ?: url
        }
    }
    val pick = url ?: return
    val docs = mine.filter { it.coverUrl != pick }.map { it.document }
    if (docs.isEmpty()) return
    store.update { st -> st.copy(books = st.books + docs.mapNotNull { d -> st.books[d]?.let { d to it.copy(coverUrl = pick) } }) }
}

/**
 * A series read as whole books (collected editions, a graphic novel, one-shots): each book's place
 * is your page in it. Its single issues or chapter-count volumes, if any were made before, go.
 */
internal fun SyncEngine.pullWhole(s: io.github.prithirajn.readync.source.MihonBackup.Series, docsToQueue: MutableSet<String>, replace: Boolean): Int {
    val snap = store.snapshot
    val comic = s.comic ?: (ComicIssues.isComic(s) || (s.anilistId == null && s.malId == null && s.mangaUpdatesId == null))
    val estId = "x" + java.lang.Long.toString(s.key.hashCode().toLong() and 0xffffffffL, 36)
    val prefix = if (comic) "comic:${comicId(s)}:v" else "manga:${snap.mangaMaps[s.key]?.takeIf { !it.estimated && it.source != "you" }?.mangadexId ?: estId}:v"
    val books = Collected.of(s)
    val single = s.chapters.count { it.name.isNotBlank() } == 1
    val byLabel = books.associateBy { it.label }
    val moved = applyMangaBooks(s, books.map { it.progress }, docsToQueue, comic = comic,
        docOf = { prefix + it.volume }, titleOf = { p -> Collected.title(s.title, byLabel.getValue(p.volume), single) },
        whole = true, oldTitleOf = { p -> MangaVolumes.title(s.title, p.volume) }, replace = replace)
    store.update { st ->
        // Single issues of this series made before (read as issues) aren't books of their own now.
        val id = if (comic) comicId(s) else null
        val gone = if (id == null) emptySet() else st.books.keys.filter { k ->
            k.startsWith("comic:$id:") && !k.startsWith("comic:$id:v") && st.books[k]?.origin in MANGA_ORIGINS &&
                st.links.values.none { l -> l.document == k && l.source == io.github.prithirajn.readync.data.LinkSource.MANUAL }
        }.toSet()
        st.copy(
            books = st.books - gone, links = st.links.filterValues { it.document !in gone }, pending = st.pending.filterValues { it.document !in gone },
            // The estimate of issues a volume doesn't apply to whole books.
            comicMaps = st.comicMaps[s.key]?.takeIf { !it.exact }?.let { st.comicMaps - s.key } ?: st.comicMaps,
            extras = st.extras + (Collected.nowKey(s.key) to Collected.WHOLE),
        )
    }
    return moved
}

/**
 * A comic's collected volumes: your own issues-a-volume when you set one; else what Hardcover's
 * volumes say they collect (looked up again once you've read past the last one, in case a new
 * volume is out); else six issues a volume.
 */
internal fun SyncEngine.comicMap(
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

/** Another lookup fits in this sync: few enough so far, and the manga step hasn't run long. The rest wait for the next sync. */
internal fun SyncEngine.mayLookUp() = mangaLookups < MANGA_LOOKUPS_PER_RUN && System.currentTimeMillis() < mangaDeadline

/** A comic series' id in its books' names: AniList's id when known, else one from its Mihon key. */
internal fun SyncEngine.comicId(s: io.github.prithirajn.readync.source.MihonBackup.Series): String =
    s.anilistId?.let { "al$it" } ?: "m" + java.lang.Long.toString(s.key.hashCode().toLong() and 0xffffffffL, 36)

internal fun SyncEngine.sendChapterTrackers(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
    runCatching { sendMangaUpdates(s) }
    runCatching { sendAniList(s) }
    runCatching { sendMal(s) }
    runCatching { sendMangaDex(s) }
}

/** Each volume (or issue) as a book here: new ones added, ones further along moved ahead. Returns how many moved. */
internal fun SyncEngine.applyMangaBooks(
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
    /**
     * Whole books (a collected edition, a graphic novel): the place is the page you're on out of
     * the book's own page count, and Mihon's place is taken as it is, lower too.
     */
    whole: Boolean = false,
    /** The title it had before (read another way): a book still called that takes the new one. */
    oldTitleOf: ((MangaVolumes.Progress) -> String)? = null,
    /** The way the series is read just changed: its books are placed again even if you set them by hand. */
    replace: Boolean = false,
): Int {
    val now = System.currentTimeMillis() / 1000
    var moved = 0
    store.update { st ->
        val books = st.books.toMutableMap()
        val links = st.links.toMutableMap()
        val removed = HashMap(st.removedBooks)
        val extras = HashMap(st.extras)
        val backAt = HashMap(st.backAt)
        for (v in progress) {
            val doc = docOf(v)
            val title = titleOf(v)
            // Its days: started when its first issue was, finished when its last one was.
            val nums = numbersOf(v)
            val days = nums.mapNotNull { s.issueDates[it] }
            val startDay = days.mapNotNull { it.first ?: it.second }.minOrNull()
            val finishDay = if (v.finished) (nums.lastOrNull()?.let { s.issueDates[it]?.second } ?: days.mapNotNull { it.second }.maxOrNull()) else null
            val place = if (whole) (if (v.finished) "Finished" else v.page?.let { "Page $it" }) else placeIn(s, v, comic || ComicIssues.isComic(s))
            val existing = books[doc] ?: books.values.firstOrNull { doc in it.aliases }
                ?: books.values.firstOrNull { b ->
                    !b.held && b.title != null && (
                        if (comic) b.title.trim().equals(title, true)
                        else Matcher.sameBook(title, s.author, b.title, b.author) && Matcher.volume(b.title).let { it == v.volume || (it == null && Matcher.volume(title) == null) }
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
                    currentPage = if (whole) v.page else null,
                )
                extras[Collected.seriesKey(doc)] = s.key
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
            val ex: Book = existing!!
            extras[Collected.seriesKey(ex.document)] = s.key
            // Progress you set by hand (lower, or a status) stays until you read further in Mihon after it.
            val yours = !replace && ex.manualAt != null && (v.lastReadAt ?: 0L) <= ex.manualAt
            if (whole) {
                var b = ex
                if (ex.document != doc && doc !in b.aliases) b = b.copy(aliases = b.aliases + doc)
                oldTitleOf?.let { old -> if (b.origin in MANGA_ORIGINS && b.title == old(v) && b.title != title) b = b.copy(title = title) }
                val pages = b.pageCount?.takeIf { it > 0 }
                val pct = when {
                    v.finished -> 1.0
                    v.page != null && pages != null -> (v.page.toDouble() / pages).coerceIn(0.0, 0.99)
                    else -> v.percent
                }
                val st2 = if (v.finished || (ex.status == ReadStatus.FINISHED && !replace)) ReadStatus.FINISHED else ReadStatus.READING
                // A book of yours from elsewhere that this joined only moves ahead.
                val ours = ex.origin in MANGA_ORIGINS
                val changed = (if (ours) kotlin.math.abs(pct - ex.percentage) > 0.0005 else pct > ex.percentage + 0.005) ||
                    (st2 != ex.status && (ours || st2 == ReadStatus.FINISHED)) || (replace && ours && b.place != place)
                if (!yours && changed) {
                    // Mihon's page is where you are in the book: lower too (trackers further along are brought back).
                    if (pct < ex.percentage - 0.0005 && st2 != ReadStatus.FINISHED) backAt[b.document] = maxOf(now, ex.timestamp + 1)
                    b = b.copy(
                        percentage = if (st2 == ReadStatus.FINISHED) 1.0 else pct, status = st2, place = place,
                        currentPage = if (st2 == ReadStatus.FINISHED) pages ?: b.currentPage else v.page ?: b.currentPage,
                        pagesRead = pages?.let { Math.round((if (st2 == ReadStatus.FINISHED) 1.0 else pct) * it).toInt() } ?: b.pagesRead,
                        timestamp = maxOf(now, ex.timestamp + 1),
                        startedAt = b.startedAt ?: startDay,
                        finishedAt = if (st2 == ReadStatus.FINISHED) b.finishedAt ?: v.lastReadAt ?: now else b.finishedAt,
                        manualAt = if (replace) null else b.manualAt,
                    )
                    docsToQueue += b.document
                    moved++
                }
                books[b.document] = b
                continue
            }
            val ahead = !yours && (v.percent > existing.percentage + 0.005 || (v.finished && existing.status != ReadStatus.FINISHED))
            var b: Book = ex
            if (existing.document != doc && doc !in b.aliases) b = b.copy(aliases = b.aliases + doc)
            // One volume and finished: its own name, without the "Vol. 1" it had before that was known.
            oldTitleOf?.let { old -> if (b.origin in MANGA_ORIGINS && b.title != title && b.title == old(v)) b = b.copy(title = title) }
            if (ahead || (b.place == null && place != null)) b = b.copy(place = place, coverUrl = b.coverUrl ?: s.coverUrl)
            if (ahead) {
                val pct = maxOf(existing.percentage, v.percent)
                val pages = b.pageCount
                b = b.copy(
                    percentage = pct,
                    status = if (existing.status == ReadStatus.FINISHED || v.finished) ReadStatus.FINISHED else ReadStatus.READING,
                    timestamp = maxOf(now, existing.timestamp + 1),
                    pagesRead = if (pages != null && pages > 0) Math.round(pct * pages).toInt().coerceIn(0, pages) else b.pagesRead,
                    // The page you once set by hand is behind now: the volume's page follows the new place.
                    currentPage = if (pages != null && pages > 0) Math.round(pct * pages).toInt().coerceIn(0, pages) else null,
                    finishedAt = b.finishedAt ?: if (v.finished) (v.lastReadAt ?: now) else null,
                )
                docsToQueue += b.document
                moved++
            }
            // The days you gave: the volume's start (its first issue's) and finish (its last issue's).
            val newStart = startDay?.takeIf { b.startedAt == null || it < b.startedAt }
            val newFinish = finishDay?.takeIf { b.status == ReadStatus.FINISHED && it != b.finishedAt }
            if (newStart != null || newFinish != null) {
                b = b.copy(startedAt = newStart ?: b.startedAt, finishedAt = newFinish ?: b.finishedAt)
                docsToQueue += b.document
            }
            books[b.document] = b
        }
        st.copy(books = books, links = links, removedBooks = removed, extras = extras, backAt = backAt)
    }
    return moved
}

/**
 * A series' volumes (number -> its chapters or issues), looked up the way a sync would, for
 * filling in the issues before the one you log. [key] is the series' key here.
 */
internal fun SyncEngine.volumesFor(key: String, title: String, comic: Boolean, upTo: Double): List<Pair<String, List<Double>>> {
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
internal fun SyncEngine.seriesReadOf(s: io.github.prithirajn.readync.source.MihonBackup.Series): io.github.prithirajn.readync.data.SeriesRead {
    val comic = ComicIssues.isComic(s)
    fun num(c: io.github.prithirajn.readync.source.MihonBackup.Chapter) = (if (comic) ComicIssues.issueNumber(c.name) else null) ?: c.number
    val read = s.chapters.filter { it.read }.mapNotNull { num(it) }.toSet()
    val cur = s.chapters.filter { !it.read && it.started }.mapNotNull { c -> num(c)?.takeIf { it !in read }?.let { it to c.lastPage + 1 } }.maxByOrNull { it.first }
    return io.github.prithirajn.readync.data.SeriesRead(io.github.prithirajn.readync.data.SeriesRead.ranges(read), cur?.first, cur?.second ?: 0)
}

/** Where you are in a volume: "Issue #50, page 12", "Chapter 44 read", or "Finished". */
internal fun SyncEngine.placeIn(s: io.github.prithirajn.readync.source.MihonBackup.Series, v: MangaVolumes.Progress, comic: Boolean): String? {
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
internal fun SyncEngine.sendMangaUpdates(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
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
internal fun SyncEngine.sendAniList(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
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

/** Chapters read here, marked read on MangaDex (and the series followed); never marks one unread. */
internal fun SyncEngine.sendMangaDex(s: io.github.prithirajn.readync.source.MihonBackup.Series) {
    val md = io.github.prithirajn.readync.source.MangaDexAccount
    if (md.of(store.snapshot) == null || s.comic == true) return
    val chapter = s.chapters.filter { it.read && !it.url.startsWith("al:") }.mapNotNull { it.number }.maxOrNull() ?: return
    if (md.sentChapter(store.snapshot, s.key) >= chapter) return
    val id = md.seriesId(store.snapshot, s.key)
        ?: store.snapshot.mangaMaps[s.key]?.takeIf { it.source == "mangadex" && it.mangadexId.isNotBlank() }?.mangadexId
        // Mihon's MangaDex source keeps "/manga/<its id>".
        ?: Regex("^/manga/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$").find(s.url)?.groupValues?.get(1)
        ?: run {
            val missKey = "md|" + s.key
            val missed = store.snapshot.mangaMissing[missKey]?.let { System.currentTimeMillis() / 1000 - it < MANGA_RETRY_DAYS * DAY } == true
            if (missed || !mayLookUp()) return
            mangaLookups++
            io.github.prithirajn.readync.source.MangaDex.find(s.title, s.anilistId, s.malId, s.mangaUpdatesId)?.first.also { found ->
                if (found == null) store.update { it.copy(mangaMissing = it.mangaMissing + (missKey to System.currentTimeMillis() / 1000)) }
            }
        }
    if (id == null) { store.log("mangadex", "\u201C${s.title}\u201D isn't on MangaDex under that title"); return }
    md.send(store, id, chapter)
    md.noteSent(store, s.key, id, chapter)
    store.log("mangadex", "\u201C${s.title}\u201D: chapter ${io.github.prithirajn.readync.sync.ComicIssues.label(chapter)}")
}
