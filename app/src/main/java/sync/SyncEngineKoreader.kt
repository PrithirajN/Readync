package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.sync.SyncEngine.*
import io.github.prithirajn.readync.sync.SyncEngine.Companion.DAV_BOOKS_PER_SYNC
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KOHL_LOOKED
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KOHL_LOOK_EVERY_S
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KOHL_SAID
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KOSYNC_ACTIVE
import io.github.prithirajn.readync.sync.SyncEngine.Companion.KOSYNC_ROTATE
import io.github.prithirajn.readync.sync.SyncEngine.Companion.POSITIONS_PER_SYNC
import io.github.prithirajn.readync.sync.SyncEngine.Companion.STORY_LOOKS_PER_SYNC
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

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\\s+")
private val RX_2 = Regex("""\.\d+$""")

// SyncEngine functions for this part of sync, as extensions (split out of SyncEngine.kt).

/**
 * Checks the extra KOSync server (if one is added) for newer positions on books already
 * here: every book in progress each pass, plus a few others in turn. A newer position
 * updates the book and goes to the trackers like any CrossPoint change. Problems only
 * turn the server's light red; the rest of the sync carries on.
 */
/** A book on your Want to read list, now being read somewhere: Reading, from [at]. */
internal fun begun(b: io.github.prithirajn.readync.data.Book, at: Long) = if (b.status != ReadStatus.TO_READ) b else b.copy(status = ReadStatus.READING, startedAt = b.startedAt ?: at)

internal fun SyncEngine.pullKosync() {
    val account = store.snapshot.kosync ?: return
    val client = KosyncClient(account)
    // CrossPoint's books, and any other book with a KOSync document linked to it.
    val own = store.snapshot.books.values.filter { it.origin == null || store.snapshot.kosyncIds.containsKey(it.document) }
    val inProgress = own.filter { it.status == null || it.status == ReadStatus.READING || it.status == ReadStatus.PAUSED }
        .sortedByDescending { it.timestamp }
        .take(KOSYNC_ACTIVE)
    // KOSync can only be asked about books Readync already knows: it has no list of books and no titles.
    // With none known yet, say so (once a day) and how books arrive, instead of a sync that seems to do nothing.
    if (own.isEmpty()) {
        val now = System.currentTimeMillis() / 1000
        if (now - (store.snapshot.extras["kosync.noBooksSaid"]?.toLongOrNull() ?: 0L) > 86_400) {
            store.log(null, "KOSync is connected, but it can't list your books (KOReader only sends a place for each book's ID). " +
                "Use Find my books on Sync › Sources › KOSync (with KOReader matching by file name, your books are found from their names), " +
                "or bring them in from KOReader's highlights and places through AnnotationSync on WebDAV or Koofr.")
            store.update { it.copy(extras = it.extras + ("kosync.noBooksSaid" to now.toString())) }
        }
        return
    }
    val rest = own.filter { it !in inProgress }.sortedBy { it.document }
    val start = if (rest.isEmpty()) 0 else store.snapshot.kosyncRotation % rest.size
    val turn = if (rest.isEmpty()) emptyList() else (rest.drop(start) + rest.take(start)).take(KOSYNC_ROTATE)
    val found = ArrayList<io.github.prithirajn.readync.source.KosyncProgress>()
    // Positions there come from KOReader (or an app using its sync), not from this app.
    val fromKo = ArrayList<String>()
    var failed = 0
    try {
        for (b in inProgress + turn) {
            // The book's own ID and any linked by hand: the newest position among them counts.
            val ids = listOf(b.document) + (store.snapshot.kosyncIds[b.document] ?: emptyList())
            // Its main source already reported a new position this sync: KOSync isn't asked for this book.
            if (b.document in Primary.fresh && Primary.of(store.snapshot, b.document) != "kosync") continue
            // A book the server fails on is passed over, not the end of it for the others (a wrong sign-in or no connection still is).
            val asked = runCatching { ids.mapNotNull { client.progress(it) } }.getOrElse { e ->
                if (e !is io.github.prithirajn.readync.net.ServiceException || e is AuthException || ++failed > 3) throw e
                emptyList()
            }
            val p = asked.maxByOrNull { it.timestamp }?.copy(document = b.document) ?: continue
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
            books[p.document] = begun(b, p.timestamp).copy(percentage = p.percentage, timestamp = p.timestamp, currentPage = null)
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

/** Sources whose files are read in full now and then, whatever their stamps (11 Dec). */
internal const val FULL_KOHL = "koHl"
internal const val FULL_MOON = "moon"
/** How often every file is read regardless, and how long after a storage was caught not reporting changes it's done on each sync. */
internal const val FULL_READ_EVERY_S = 6 * 3600L
internal const val STALE_FOR_S = 7 * 86_400L
internal const val KOHL_STALE = "koHl.staleAt"

internal fun fullReadKey(src: String) = "fullRead.$src"

/** Whether [src]'s files are all to be read this time: every 6 h, after Check now, or always for a week after its storage hid a change. */
internal fun SyncEngine.fullReadDue(src: String, now: Long = System.currentTimeMillis() / 1000): Boolean {
    val x = store.snapshot.extras
    if (src == FULL_KOHL && (x[KOHL_STALE]?.toLongOrNull() ?: 0L) > now - STALE_FOR_S) return true
    return now - (x[fullReadKey(src)]?.toLongOrNull() ?: 0L) > FULL_READ_EVERY_S
}

internal fun SyncEngine.fullReadDone(src: String) =
    store.update { it.copy(extras = it.extras + (fullReadKey(src) to (System.currentTimeMillis() / 1000).toString())) }

/**
 * Moon+ Reader's positions from the WebDAV folder its sync writes to. Problems only turn its
 * light red; the rest of the sync carries on.
 */
internal fun SyncEngine.pullMoon() {
    val account = store.snapshot.moon ?: return
    val client = io.github.prithirajn.readync.source.MoonReaderClient(account)
    val positions = try {
        val folder = client.findFolder(store.snapshot.moonFolder)
        if (folder == null) {
            store.update { it.copy(moonOkAt = System.currentTimeMillis(), moonError = Health.MOON_NO_FILES) }
            return
        }
        val stamps = HashMap<String, String>()
        val full = fullReadDue(FULL_MOON)
        client.positions(folder, if (full) emptyMap() else store.snapshot.moonMods, stamps).also {
            store.update { s -> s.copy(moonFolder = folder, moonOkAt = System.currentTimeMillis(), moonError = null, moonMods = stamps) }
            if (full) fullReadDone(FULL_MOON)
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

/** Librera's positions, from its sync folder (every device's progress file in it). */
internal fun SyncEngine.pullLibrera() {
    val lib = io.github.prithirajn.readync.source.Librera
    val positions = try {
        lib.positions(store.snapshot).also { ps ->
            store.update { s -> lib.note(s, if (ps.isEmpty()) "No Librera progress files in that folder yet. Pick the Librera folder (or the folder it syncs to)." else null) }
        }
    } catch (e: Exception) {
        store.update { s -> lib.note(s, "Couldn't read the Librera folder: ${e.message ?: "pick it again"}") }
        return
    }
    if (positions.isEmpty()) return
    var r: MoonSync.Result? = null
    store.update { s -> MoonSync.apply(s, positions, origin = "librera").also { r = it }.snapshot }
    val res = r ?: return
    if (res.moved > 0) store.log(null, "${res.moved} book${if (res.moved == 1) "" else "s"} moved ahead in Librera" + if (res.finished > 0) " (${res.finished} finished)" else "")
    if (res.added > 0) store.log(null, "Brought in ${res.added} book${if (res.added == 1) "" else "s"} you're reading in Librera")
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
internal fun SyncEngine.sentencesBefore(s: Snapshot, document: String, term: String, upTo: Double, max: Int = 24): List<String> {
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

internal fun SyncEngine.koEpub(s: Snapshot, document: String): Pair<io.github.prithirajn.readync.source.EpubText.Book, Boolean>? {
    val found = KoPlacement.bookFor(s, document) ?: return null
    val key = "$document|${found.path}|${s.koBooks[found.path]}"
    synchronized(opened) { if (opened.containsKey(key)) return opened[key] }
    return openKoEpub(s, document, found).also { r -> synchronized(opened) { if (opened.size > 6) opened.clear(); opened[key] = r } }
}

internal fun SyncEngine.openKoEpub(s: Snapshot, document: String, found: KoPlacement.Found): Pair<io.github.prithirajn.readync.source.EpubText.Book, Boolean>? {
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
internal fun SyncEngine.pushKoBookmarksToCrossPoint() {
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
            val summary = ch.textOf(off, minOf(ch.length, off + 120)).replace(RX_1, " ").trim().take(45)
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
internal fun SyncEngine.placesTrusted(doc: String, book: io.github.prithirajn.readync.source.EpubText.Book, sameFile: Boolean, client: CrossPointClient): Boolean {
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

/**
 * The points in [doc] where the device's count is known against this copy's: the device's own
 * highlights (found by their words here) and its bookmarks (their page's opening words, and
 * where the page starts on the device).
 */
internal fun SyncEngine.anchors(doc: String, book: io.github.prithirajn.readync.source.EpubText.Book, client: CrossPointClient): List<KoPlacement.Anchor> {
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
internal fun SyncEngine.anchorKey(s: Snapshot, doc: String) =
    "${s.cpClips.count { it.document == doc }}|${(s.cpBookmarks[doc] ?: emptyList()).count { it.vo != null }}"

/** [raw] places (in this copy) as the device has them: as they are when the copy is trusted, else moved by anchors (unsure ones left out). */
internal fun SyncEngine.devicePlaces(doc: String, book: io.github.prithirajn.readync.source.EpubText.Book, same: Boolean, client: CrossPointClient, raw: Map<String, io.github.prithirajn.readync.source.EpubText.Place>): Map<String, io.github.prithirajn.readync.source.EpubText.Place> {
    if (raw.isEmpty()) return raw
    if (runCatching { placesTrusted(doc, book, same, client) }.getOrElse { if (it is AuthException) throw it; false }) return raw
    val an = runCatching { anchors(doc, book, client) }.getOrElse { if (it is AuthException) throw it; emptyList() }
    return raw.mapNotNull { (id, p) -> KoPlacement.shifted(p, an)?.let { id to it } }.toMap()
}

/**
 * Highlights put on exact words from a copy that turned out not to line up: sent again without
 * the place, so the device stops marking the wrong words (they stay under their chapter).
 */
internal fun SyncEngine.unplaceMisplaced() {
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

internal fun SyncEngine.pushKoToCrossPoint() {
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
internal fun SyncEngine.pushCrossPointToKo() {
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
internal fun SyncEngine.pushCpBookmarksToKo(dav: io.github.prithirajn.readync.source.MoonReaderClient, account: io.github.prithirajn.readync.data.Account) {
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
internal fun SyncEngine.readKoSsh(
    acct: io.github.prithirajn.readync.data.KoSshAccount,
    files: MutableList<io.github.prithirajn.readync.source.KoFile>,
    positions: MutableList<io.github.prithirajn.readync.source.KoPosition>,
    stamps: MutableMap<String, String>,
    full: Boolean = false,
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
            // KOPencil's file before Pencil's when a book has both.
            val inked = scan.pencil.sortedBy { if (it.endsWith("/" + io.github.prithirajn.readync.source.KoPencil.KOFILE)) 0 else 1 }
                .groupBy { it.substringBeforeLast('/') }.mapValues { it.value.first() }
            for (p in scan.sidecars) {
                val st = c.stat(p) ?: continue
                val key = "ssh:$p"
                // Pencil's handwriting beside it, when there is some.
                val ink = inked[p.substringBeforeLast('/')]
                val inkSt = ink?.let { c.stat(it) }
                // Its time and size together (a time alone can stay put); every file on a full read.
                val stamp = "${st.first}|${st.second}" + (inkSt?.let { "|p${it.first}|${it.second}" } ?: "")
                stamps[key] = stamp
                if (!full && store.snapshot.koHlMods[key] == stamp) continue
                val text = c.readOrNull(p)?.toString(Charsets.UTF_8) ?: continue
                val inkText = ink?.let { c.readOrNull(it)?.toString(Charsets.UTF_8) }
                if (ink != null && inkText != null) {
                    for (n in io.github.prithirajn.readync.source.KoPencil.parse(inkText)) {
                        val id = io.github.prithirajn.readync.source.KoPencil.clipId(key, n.id)
                        if (n.image == null || io.github.prithirajn.readync.source.KoPencil.hasImage(id)) continue
                        c.readOrNull(ink.substringBeforeLast('/') + "/" + io.github.prithirajn.readync.source.KoPencil.IMAGES + "/" + n.image)
                            ?.takeIf { it.size < 3_000_000 }?.let { io.github.prithirajn.readync.source.KoPencil.keep(id, it) }
                    }
                }
                io.github.prithirajn.readync.source.KoSidecar.parse(key, text)?.withPencil(inkText)?.let { read += it }
                io.github.prithirajn.readync.source.KoSidecar.position(key, text, st.first * 1000)?.let { positions += it.copy(device = "KOReader on ${d.deviceName}") }
            }
            files += read
            // KOnnotation's presets on the device (the plugin's first, then yours), and the default one.
            val presets = scan.presets.sortedBy { if (it.contains(".koplugin/")) 0 else 1 }
                .mapNotNull { c.readOrNull(it)?.takeIf { b -> b.size < 200_000 }?.toString(Charsets.UTF_8) }
            val default = c.readOrNull("${d.koDir}/settings.reader.lua")?.toString(Charsets.UTF_8)?.let { io.github.prithirajn.readync.source.KoLabels.defaultFrom(it) }
            keepLabelPresets(presets, default)
            // KOnnotation's stickers the notes use, copied here once (one search of its sticker folders).
            val wanted = missingStickers(read, store.snapshot.historyClips)
            val wholePacks = io.github.prithirajn.readync.source.KoPluginPrefs.allPacks(store.snapshot.extras) && packsDue()
            if (wanted.isNotEmpty() || wholePacks) {
                val dirs = io.github.prithirajn.readync.source.KoStickers.folders(d.koDir).joinToString(" ") { io.github.prithirajn.readync.source.KoSshClient.q(it) }
                val found = c.exec("find $dirs -type f 2>/dev/null", timeoutMs = 60_000).first.lines().map { it.trim() }.filter { it.startsWith("/") }
                val byKey = HashMap<String, String>()
                for (p in io.github.prithirajn.readync.source.KoStickers.mineFirst(found)) io.github.prithirajn.readync.source.KoStickers.keyOfFile(p)?.let { byKey.putIfAbsent(it, p) }
                for (ref in wanted) byKey[io.github.prithirajn.readync.source.KoStickers.keyOf(ref)]
                    ?.let { c.readOrNull(it) }?.takeIf { it.size < 2_000_000 }?.let { io.github.prithirajn.readync.source.KoStickers.keep(ref, it) }
                // Every pack on the reader, for adding stickers here (the ones not kept yet, a few hundred a sync at most).
                if (wholePacks) {
                    for ((key, path) in byKey.entries.filter { !io.github.prithirajn.readync.source.KoStickers.has(it.key) }.take(300)) {
                        c.readOrNull(path)?.takeIf { it.size < 2_000_000 }?.let { io.github.prithirajn.readync.source.KoStickers.keep(key, it) }
                    }
                    packsCopied()
                }
            }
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
internal fun SyncEngine.pushToKoSsh() {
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
internal fun SyncEngine.copyBooksFromKoSsh(onlyDoc: String? = null): Int {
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
 * What was already sent, brought or paired for a book's bookmarks. Kept for the book it's matched to there:
 * after a new match the old pairs mean nothing, and their bookmarks mustn't look deleted.
 */
internal fun marksDone(kept: String?, book: String): MutableSet<String> {
    val lines = kept.orEmpty().split('\n').filter { it.isNotBlank() }
    val was = lines.firstOrNull { it.startsWith("book:") }?.removePrefix("book:")
    return if (was != null && was != book) mutableSetOf() else lines.filterNot { it.startsWith("book:") }.toMutableSet()
}

internal fun marksKept(done: Collection<String>, book: String): String = (done.toList().takeLast(400) + "book:$book").joinToString("\n")

/**
 * Page bookmarks with services that keep them (Kavita, BookOrbit): your CrossPoint bookmarks go there, and
 * ones made there come to CrossPoint (and so to the device and KOReader), each once. One isn't
 * added where the other side has a bookmark within a short way of it (the same page).
 */
internal fun SyncEngine.syncTrackerBookmarks() {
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
            // Not where your CrossPoint server is linked to it too: the server keeps these in step itself.
            .filter { l -> s0.books[l.document]?.let { it.origin == null && !it.held && !serverSends(t.id, it) } == true }
            .sortedByDescending { s0.books[it.document]?.timestamp ?: 0L }
            .take(POSITIONS_PER_SYNC)
        var sent = 0; var came = 0; var gone = 0
        // The tracker's own sign-in failing is that tracker's (it used to stop the whole sync as if
        // CrossPoint's had failed); CrossPoint's still goes up as before.
        class TrackerAuth(val e: AuthException) : Exception(e.message)
        fun <T> tr(block: () -> T): T = try { block() } catch (e: AuthException) { throw TrackerAuth(e) }
        class NetStop : Exception()
        try {
        for (link in links) {
            if (timeUp()) break
            val doc = link.document
            val all = store.snapshot.cpBookmarks[doc] ?: emptyList()
            val mine = all.filter { !it.deleted && it.xpath != null }
            val theirs = try { tr { t.bookmarks(session, link) } } catch (e: TrackerAuth) { throw e } catch (e: NetworkException) { break } catch (e: Exception) { continue }
            val key = "tbm:${t.id}:$doc"
            val done = marksDone(store.snapshot.extras[key], link.externalId.orEmpty())
            fun pair(cpId: String, remoteId: String) { done += "pair:$cpId|$remoteId" }
            // The same element (a text node, a character offset or a "[1]" aside), or both at the
            // chapter's start: the same page near enough.
            fun norm(x: String) = x.substringBefore("/text()").replace(RX_2, "").replace("[1]", "")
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
                        cp?.deleted == true && there -> {
                            // Two of yours on one page share a single one there: it goes with the last of them (crosspoint-sync a5ccfed).
                            val shared = done.any { o -> o != p && o.startsWith("pair:") && o.substringAfter('|') == remoteId && mine.any { it.id == o.removePrefix("pair:").substringBefore('|') } }
                            if (!shared) { tr { t.deleteBookmark(session, link, remoteId) }; dropRemote += remoteId; gone++ }
                            done -= p
                        }
                        cp != null && !cp.deleted && !there -> { client.deleteBookmark(doc, cpId); dropCp += cpId; done -= p; gone++ }
                        cp?.deleted == true || (cp == null && !there) -> done -= p
                    }
                } catch (e: AuthException) { throw e } catch (e: TrackerAuth) { throw e } catch (e: NetworkException) { throw NetStop() } catch (e: Exception) { }
            }
            val theirsNow = theirs.filter { it.id !in dropRemote }
            val mineNow = mine.filter { it.id !in dropCp }
            // Yours to there.
            for (b in mineNow) {
                if ("cp:${b.id}" in done) continue
                theirsNow.firstOrNull { near(it.xpath, b.xpath!!) }?.let { done += "cp:${b.id}"; pair(b.id, it.id); continue }
                try {
                    val rid = tr { t.addBookmark(session, link, b.xpath!!, b.name ?: b.summary) }
                    done += "cp:${b.id}"; rid?.let { pair(b.id, it) }; sent++
                } catch (e: AuthException) { throw e } catch (e: TrackerAuth) { throw e } catch (e: NetworkException) { throw NetStop() } catch (e: SkipException) { done += "cp:${b.id}" } catch (e: Exception) { }
            }
            // Theirs to CrossPoint (unless they came from here).
            for (rb in theirsNow) {
                if ("t:${rb.id}" in done) continue
                if (rb.xpath.isBlank()) continue // there, but its place couldn't be worked out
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
                } catch (e: AuthException) { throw e } catch (e: NetworkException) { throw NetStop() } catch (e: Exception) { }
            }
            store.update { st -> st.copy(extras = st.extras + (key to marksKept(done, link.externalId.orEmpty()))) }
        }
        } catch (e: NetStop) {
            return
        } catch (e: TrackerAuth) {
            store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
            store.log(t.id, e.message ?: "Sign in again", error = true)
        } finally {
            SyncEngine.keepSession(store, t.id, session)
        }
        if (sent > 0) store.log(t.id, "$sent CrossPoint bookmark${if (sent == 1) "" else "s"} added in ${t.name}")
        if (came > 0) store.log(t.id, "$came ${t.name} bookmark${if (came == 1) "" else "s"} added to CrossPoint")
        if (gone > 0) store.log(t.id, "$gone bookmark${if (gone == 1) "" else "s"} deleted on one side, deleted on the other too")
    }
}

/**
 * Your CrossPoint bookmarks: for books read lately (and [also]), what changed since they were
 * last read, kept by book. A new one becomes a highlight of its page when that's switched on.
 */
internal fun SyncEngine.pullCpBookmarks(also: Collection<String> = emptyList(), full: Boolean = false) {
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
internal fun SyncEngine.bookmarkPage(doc: String, b: CrossPointClient.Bookmark): BookmarkText? {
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

/**
 * A highlight made from a bookmark's page (or part of it, [from] to [to] within the page's
 * text): added on CrossPoint on its exact words, so the device shows it, and from there to
 * KOReader and your trackers like any CrossPoint highlight. Without the book's file, [text] is
 * added under the bookmark's chapter. Ticks the bookmark off (and removes it, when set to).
 */
internal fun SyncEngine.highlightFromBookmark(doc: String, b: CrossPointClient.Bookmark, text: String, place: io.github.prithirajn.readync.source.EpubText.Place?, note: String?): Boolean {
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
internal fun SyncEngine.highlightBookmarkPage(doc: String, b: CrossPointClient.Bookmark): Boolean {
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
/** Set once every KOReader file has been read again for its plugins' labels, stickers and handwriting. */
private const val KO_PLUGINS_READ = "koplug.read2"

internal fun SyncEngine.pullKoHighlights() {
    val stamps = HashMap<String, String>()
    val files = ArrayList<io.github.prithirajn.readync.source.KoFile>()
    val positions = ArrayList<io.github.prithirajn.readync.source.KoPosition>()
    val pagesBefore = store.snapshot.koPages
    val modsBefore = store.snapshot.koHlMods
    // Every file read again whatever its date, size or tag say: every 6 h, on Check now, and on every sync
    // for a week after the storage was caught not reporting a change (11 Dec).
    // Once after KOReader plugins' labels, stickers and handwriting came in (5.15): every file read again for them.
    val pluginsOnce = store.snapshot.extras[KO_PLUGINS_READ] == null
    val full = fullReadDue(FULL_KOHL) || pluginsOnce
    val known = if (full) emptyMap() else store.snapshot.koHlMods
    if (pluginsOnce) store.update { it.copy(extras = it.extras + (KO_PLUGINS_READ to "1")) }
    // The sync plugins' files on WebDAV (Koofr…).
    store.snapshot.koHl?.let { account ->
        val client = io.github.prithirajn.readync.source.KoHighlightsClient(account)
        try {
            // Every few hours the whole storage is looked through again, in case the plugin now syncs to another folder.
            val lookedAt = store.snapshot.extras[KOHL_LOOKED]?.toLongOrNull() ?: 0L
            val lookAgain = System.currentTimeMillis() / 1000 - lookedAt > KOHL_LOOK_EVERY_S
            val folders = client.findFolders(store.snapshot.koHlFolders, lookAgain)
            if (lookAgain) store.update { it.copy(extras = it.extras + (KOHL_LOOKED to (System.currentTimeMillis() / 1000).toString())) }
            val newFolders = folders.filter { f -> store.snapshot.koHlFolders.none { it.equals(f, true) } }
            if (newFolders.isNotEmpty() && store.snapshot.koHlFolders.isNotEmpty()) store.log(null, "KOReader: now also reading ${newFolders.joinToString()} on your storage")
            if (folders.isEmpty()) {
                store.update { it.copy(koHlOkAt = System.currentTimeMillis(), koHlError = Health.KOHL_NO_FILES) }
            } else {
                files += client.files(folders, known, stamps, positions)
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
                    val stamp = (e.stamp ?: "") + "|0"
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
            val raws = read(tree, known, stamps)
            files += raws.mapNotNull { r -> io.github.prithirajn.readync.source.KoSidecar.parse(r.path, r.text)?.withPencil(r.pencil) }
            keepLabelPresets(io.github.prithirajn.readync.source.KoSidecar.presets, io.github.prithirajn.readync.source.KoSidecar.defaultPreset)
            // KOnnotation's stickers the notes use, copied here once.
            io.github.prithirajn.readync.source.KoSidecar.docBytes?.let { bytes ->
                val docs = io.github.prithirajn.readync.source.KoSidecar.stickerDocs
                for (ref in missingStickers(files, store.snapshot.historyClips)) docs[io.github.prithirajn.readync.source.KoStickers.keyOf(ref)]
                    ?.let { bytes(tree, it) }?.let { io.github.prithirajn.readync.source.KoStickers.keep(ref, it) }
                if (io.github.prithirajn.readync.source.KoPluginPrefs.allPacks(store.snapshot.extras)) {
                    for ((key, id) in docs.entries.filter { !io.github.prithirajn.readync.source.KoStickers.has(it.key) }.take(300)) {
                        bytes(tree, id)?.let { io.github.prithirajn.readync.source.KoStickers.keep(key, it) }
                    }
                }
            }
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
    store.snapshot.koSsh?.takeIf { it.enabled }?.let { acct -> readKoSsh(acct, files, positions, stamps, full) }
    // KOReader through its own "Calibre wireless connect" (KoCalibreReceive): what came in, read like the files here.
    for ((key, v, device) in KoCalibreReceive.kept()) {
        val (text, time) = v
        val stamp = "$time|${text.length}"
        stamps[key] = stamp
        if (!full && store.snapshot.koHlMods[key] == stamp) continue
        io.github.prithirajn.readync.source.KoSidecar.parse(key, text)?.let { files += it }
        io.github.prithirajn.readync.source.KoSidecar.position(key, text, time * 1000)?.let { positions += it.copy(device = "KOReader on $device") }
    }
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
    // Pencil's handwritten notes: their words read off their pictures (a few each sync).
    readPencilWords()
    // KOReader's exact places, for placing audiobooks at the sentence.
    m?.let { mv -> runCatching { io.github.prithirajn.readync.source.KoReadingPlaces.remember(mv.places, files = mv.placeFiles) } }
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
        // Why a place read wasn't taken (each file's note once, not every sync).
        val said = store.snapshot.extras[KOHL_SAID]?.split('\n')?.toSet() ?: emptySet()
        val fresh = mv.notes.filter { n -> n.hashCode().toString() !in said }
        for (n in fresh.take(5)) store.log(null, n)
        if (fresh.isNotEmpty()) store.update { it.copy(extras = it.extras + (KOHL_SAID to (said + fresh.map { n -> n.hashCode().toString() }).toList().takeLast(200).joinToString("\n"))) }
        if (mv.added > 0) store.log(null, "${mv.added} book${if (mv.added == 1) "" else "s"} added from KOReader")
        if (mv.moved > 0) store.log(null, "${mv.moved} book${if (mv.moved == 1) "" else "s"} moved ahead from KOReader")
    }
    val res = r ?: run { if (full) fullReadDone(FULL_KOHL); return }
    if (res.added > 0) store.log(null, "${res.added} new highlight${if (res.added == 1) "" else "s"} from KOReader")
    if (full) {
        // Something new came from a file whose date, size and tag were all as before: the storage isn't
        // telling Readync about changes. Said once, and every file is read on every sync for a week.
        val unchangedPaths = (res.changedPaths + (m?.changedPaths ?: emptyList())).filter { pth -> modsBefore[pth] != null && modsBefore[pth] == stamps[pth] }
        if (unchangedPaths.isNotEmpty()) {
            if (store.snapshot.extras[KOHL_STALE] == null) store.log(null, "KOReader: ${unchangedPaths.size} file${if (unchangedPaths.size == 1) "" else "s"} had changed though your storage still gave the old date, size and tag (${unchangedPaths.first().substringAfterLast('/')}). Every KOReader file is now read on each sync for a week.", error = true)
            store.update { it.copy(extras = it.extras + (KOHL_STALE to (System.currentTimeMillis() / 1000).toString())) }
        }
        fullReadDone(FULL_KOHL)
    }
    // Files that changed were read, yet nothing came of them: said, so a missed update can be traced.
    val changedPlaces = positions.count { p -> modsBefore[p.path] != stamps[p.path] }
    val readNow = changedPlaces + files.size
    if (readNow > 0 && res.added == 0 && res.created == 0 && (m?.moved ?: 0) == 0 && (m?.added ?: 0) == 0 && m?.notes.isNullOrEmpty())
        store.log(null, "KOReader: $readNow changed file${if (readNow == 1) "" else "s"} read (${changedPlaces} place${if (changedPlaces == 1) "" else "s"}), nothing newer than what's here")
    if (res.created > 0) store.log(null, "${res.created} book${if (res.created == 1) "" else "s"} added from KOReader highlights (not sent to trackers until you turn them on)")
}

/**
 * A Kobo's library file (23 Dec): from the folder chosen for it (the Kobo plugged in by cable, or a
 * sync app's folder), else over Wi-Fi from an SSH server on the Kobo itself. Books on the Kobo,
 * sideloaded ones too, move ahead here and their highlights come in; an unchanged file isn't read again.
 * A Kobo that isn't plugged in is no error: it's read the next time it is.
 */
internal fun SyncEngine.pullKoboFile() {
    val kf = io.github.prithirajn.readync.source.KoboFile
    val snap = store.snapshot
    val folder = kf.folder(snap)
    val ssh = kf.ssh(snap)
    if (folder == null && ssh == null) return
    // The folder first (the Kobo plugged in, or a sync app's copy); else over Wi-Fi.
    var files: Pair<ByteArray, ByteArray?>? = folder?.let { runCatching { kf.reader?.invoke(it) }.getOrNull() }
    if (files == null && ssh != null) {
        files = try {
            io.github.prithirajn.readync.source.KoSshClient(ssh).connect().use { c ->
                c.readOrNull(kf.ON_DEVICE)?.let { it to c.readOrNull(kf.ON_DEVICE + "-wal") }
                    ?: throw IllegalStateException("No library file at ${kf.ON_DEVICE}")
            }
        } catch (e: io.github.prithirajn.readync.net.AuthException) {
            store.update { s -> kf.note(s, "The Kobo didn't let Readync in. Add Readync's key on the Kobo, or use its empty root password.") }
            return
        } catch (e: io.github.prithirajn.readync.net.NetworkException) {
            // Asleep, off Wi-Fi or its SSH server off: no error, just not read this time.
            if (folder == null && kf.okAt(snap) == 0L) store.update { s -> kf.note(s, "Couldn't reach the Kobo at ${ssh.host}. Is it awake, on this Wi-Fi, with its SSH server on?") }
            return
        } catch (e: Exception) {
            store.update { s -> kf.note(s, "Couldn't read the Kobo's library file: ${e.message ?: "try again"}") }
            return
        }
    }
    if (files == null) {
        if (folder != null && kf.okAt(snap) == 0L) store.update { s -> kf.note(s, "No KoboReader.sqlite there yet. Plug in the Kobo and pick its drive (or the folder that has the file).") }
        return
    }
    val md = java.security.MessageDigest.getInstance("MD5")
    md.update(files.first); files.second?.let { md.update(it) }
    val stamp = md.digest().joinToString("") { "%02x".format(it) }
    if (stamp == kf.stamp(snap)) { store.update { s -> kf.note(s, null) }; return }
    val lib = try {
        kf.opener?.invoke(files.first, files.second) ?: return
    } catch (e: Exception) {
        store.update { s -> kf.note(s, "Couldn't read the Kobo's library file: ${e.message ?: "it may be damaged"}") }
        return
    }
    val positions = kf.positions(lib)
    var r: MoonSync.Result? = null
    store.update { s -> MoonSync.apply(kf.stamped(kf.note(s, null), stamp), positions, origin = kf.ORIGIN).also { r = it }.snapshot }
    val res = r ?: return
    if (res.moved > 0) store.log(null, "${res.moved} book${if (res.moved == 1) "" else "s"} moved ahead on your Kobo" + if (res.finished > 0) " (${res.finished} finished)" else "")
    if (res.added > 0) store.log(null, "Brought in ${res.added} book${if (res.added == 1) "" else "s"} you're reading on your Kobo")
    if (res.highlights > 0) store.log(null, "${res.highlights} new highlight${if (res.highlights == 1) "" else "s"} from your Kobo")
}

/** A sidecar's file with Pencil's handwritten notes from [ink] ("pencil_strokes.lua"), when there are some. */
internal fun io.github.prithirajn.readync.source.KoFile.withPencil(ink: String?): io.github.prithirajn.readync.source.KoFile =
    if (ink.isNullOrBlank()) this else copy(pencil = io.github.prithirajn.readync.source.KoPencil.parse(ink))

/** Keeps KOnnotation's presets and default preset (when any were found), for naming highlights. */
internal fun SyncEngine.keepLabelPresets(presets: List<String>, default: String?) {
    if (presets.isEmpty() && default == null) return
    store.update { s ->
        val extras = io.github.prithirajn.readync.source.KoLabels.intoExtras(s.extras, presets, default)
        if (extras == s.extras) s else s.copy(extras = extras)
    }
}

/**
 * The words of Pencil's handwritten notes, read off their pictures on the phone (text recognition),
 * a few each sync. Each is read once: what came out (or nothing) is kept, and shown in place of
 * "Handwritten note". You can correct it, and mark it to send, like any highlight.
 */
internal fun SyncEngine.readPencilWords(max: Int = 6) {
    val read = io.github.prithirajn.readync.source.KoPencil.ocr ?: return
    val s = store.snapshot
    val todo = s.koClips.filter {
        io.github.prithirajn.readync.source.KoPencil.isNote(it.id) && !s.extras.containsKey("pencil.text.${it.id}") &&
            io.github.prithirajn.readync.source.KoPencil.hasImage(it.id)
    }.take(max)
    if (todo.isEmpty()) return
    val words = todo.associate { c ->
        val f = io.github.prithirajn.readync.source.KoPencil.imageFile(c.id)
        c.id to (f?.let { runCatching { read(it) }.getOrNull() }?.trim().orEmpty())
    }
    store.update { st ->
        st.copy(
            extras = st.extras + words.mapKeys { "pencil.text.${it.key}" },
            koClips = st.koClips.map { c -> words[c.id]?.takeIf { it.isNotBlank() }?.let { c.copy(text = it) } ?: c },
            // Set to send handwriting: one held only until its words were read goes out now.
            clipChecked = if (st.extras[io.github.prithirajn.readync.source.KoPluginPrefs.PENCIL] != "send") st.clipChecked
                else st.clipChecked - words.filter { it.value.isNotBlank() && st.extras["pencil.held.${it.key}"] == "auto" && st.clipChecked[it.key] == "skip" }.keys,
        )
    }
}

/** Whole packs are looked for over SSH once a day (one search of the sticker folders). */
private const val PACKS_AT = "koplug.packsAt"
internal fun SyncEngine.packsDue(): Boolean =
    System.currentTimeMillis() / 1000 - (store.snapshot.extras[PACKS_AT]?.toLongOrNull() ?: 0L) > 86_400
internal fun SyncEngine.packsCopied() {
    store.update { it.copy(extras = it.extras + (PACKS_AT to (System.currentTimeMillis() / 1000).toString())) }
}

/** The stickers [files]' notes use that aren't kept here yet (a few dozen at most a sync). */
internal fun missingStickers(
    files: List<io.github.prithirajn.readync.source.KoFile>,
    /** Highlights from elsewhere (BookOrbit…) whose notes carried a sticker. */
    others: List<io.github.prithirajn.readync.source.Clipping> = emptyList(),
): List<String> =
    (files.asSequence().flatMap { it.annotations.asSequence() }.mapNotNull { it.sticker } + others.asSequence().mapNotNull { it.sticker }).distinct()
        .filter { !io.github.prithirajn.readync.source.KoStickers.has(it) }.take(40).toList()
