package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.sync.Calibre
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * calibre itself, through its Content server (5.30), both ways:
 *
 * - Here: what calibre's own readers keep for the signed-in user (your place from its browser reader; highlights
 *   and bookmarks from there, and from its desktop viewer when that shares them with the same user), and what your
 *   columns say (percent read, status, dates), however they were filled in (the Kobo and KOReader plugins).
 * - There: your place, highlights and bookmarks where those readers find them. Progress, status, dates,
 *   rating, review, reading time and highlights in your columns go by [Calibre], after each sync.
 *
 * A book's id here is its number and its library ("12@Books"), so another library's books never mix with it.
 */
object CalibreTracker : Tracker {
    override val id = "calibre"
    override val name = "calibre"
    override val signInKind = SignInKind.SERVER
    override val hint = "Progress, highlights, bookmarks, ratings and dates, both ways with your calibre library"
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own library: nothing is shared."
    override val statuses = setOf(ReadStatus.READING, ReadStatus.PAUSED, ReadStatus.FINISHED, ReadStatus.DNF)
    override val oftenAway = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "192.168.1.5:8080",
        userLabel = "Username",
        secretLabel = "Password",
        help = "Once, on your computer:\n1. In calibre: Preferences › Sharing over the net. Tick Require username and password.\n2. On User accounts there, add a user for Readync that may make changes.\n3. Start the server, and tick the option to start it whenever calibre does. Its address is shown there.",
        keptNote = "Kept encrypted on this phone. Works while the phone and the computer are on the same network and calibre is open; otherwise it's caught up the next time they are.",
        serverLabel = "Address",
    )

    /** How Readync signs the places it puts there, so they aren't read back as reading done in calibre. */
    private const val DEVICE = "Readync"

    // ---- signing in ----

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult = try {
        val at = Calibre.address(server)
        val libs = Calibre.checked(at, user.trim(), secret)
        SignInResult(
            JSONObject().put("server", at).put("user", user.trim()).put("pass", secret).put("library", libs.keys.first()).toString(),
            "${user.trim()} @ ${at.substringAfter("://")}",
        )
    } catch (e: Calibre.CalibreException) { throw ServiceException(e.message ?: "calibre didn't let Readync in") }

    private fun client(session: Session): Calibre.Client = Calibre.client(session.data) ?: throw AuthException("Link calibre again")

    /** [block] with what calibre says said the way the rest of a sync expects it. */
    private fun <T> asking(block: () -> T): T = try { block() } catch (e: Calibre.CalibreException) {
        if (e.signIn) throw AuthException(e.message ?: "Sign in to calibre again") else throw ServiceException(e.message ?: "calibre didn't answer as expected")
    }

    internal fun number(externalId: String?): Int? = externalId?.substringBefore('@')?.toIntOrNull()
    internal fun libraryOf(externalId: String?): String? = externalId?.substringAfter('@', "")?.takeIf { it.isNotEmpty() }
    internal fun idOf(book: Int, library: String) = "$book@$library"

    /** The library a linked book is in (the one in use, or an earlier one). */
    private fun lib(session: Session, link: Link): Calibre.Client = client(session).let { c -> libraryOf(link.externalId)?.let(c::inLibrary) ?: c }

    // ---- finding books ----

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = asking {
        val c = client(session); val want = titleWords(title)
        Calibre.entries(c).map { e -> e to titleWords(e.title).let { w -> if (w.isEmpty() || want.isEmpty()) 0.0 else w.intersect(want).size.toDouble() / minOf(w.size, want.size) } }
            .filter { it.second >= 0.5 }.sortedByDescending { it.second }.take(20).map { (e, _) -> RemoteBook(idOf(e.id, c.library), e.title, e.author) }
    }

    /** Your whole library is your shelf: the right book is matched without a search. */
    override fun shelfCandidates(session: Session): List<RemoteBook> = asking { val c = client(session); Calibre.entries(c).map { RemoteBook(idOf(it.id, c.library), it.title, it.author) } }

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> = asking {
        val c = client(session); val want = Calibre.isbn13(isbn)
        if (want == null) emptyList() else Calibre.entries(c).filter { it.isbn == want }.map { RemoteBook(idOf(it.id, c.library), it.title, it.author) }
    }

    private fun entry(session: Session, link: Link): Calibre.Entry? { val n = number(link.externalId) ?: return null; return Calibre.entries(lib(session, link)).firstOrNull { it.id == n } }

    // ---- your place ----

    /** What calibre's readers keep of a book in one format. */
    private class Kept(val format: String, val places: List<JSONObject>, val annots: JSONObject)
    private fun kept(session: Session, link: Link): List<Kept> {
        val e = entry(session, link) ?: return emptyList()
        if (e.formats.isEmpty()) return emptyList()
        val all = lib(session, link).annotations(e.formats.map { e.id to it })
        return e.formats.mapNotNull { f -> all.optJSONObject("${e.id}:$f")?.let { Kept(f, it.optJSONArray("last_read_positions").objs(), it.optJSONObject("annotations_map") ?: JSONObject()) } }
    }

    /** Where you are in calibre's browser reader: the newest place that isn't one Readync put there. (Its desktop viewer keeps its place to itself.) */
    private fun read(kept: List<Kept>): RemotePosition? = kept.flatMap { it.places }.filter { it.optString("device") != DEVICE }.maxByOrNull { it.optDouble("epoch", 0.0) }
        ?.let { val f = it.optDouble("pos_frac", 0.0).coerceIn(0.0, 1.0); RemotePosition(f, f >= 0.995, it.optDouble("epoch", 0.0).toLong()) }?.takeIf { it.updatedAt > 0 }

    /** What the columns say, unless Readync wrote it. Dated when first seen like that (calibre gives no time with it). */
    private fun column(session: Session, link: Link, e: Calibre.Entry): RemotePosition? {
        val r = Calibre.columnReading(e, link.externalId) ?: return null
        val done = r.status == ReadStatus.FINISHED
        val f = if (done) 1.0 else r.fraction ?: return null
        val seen = session.data.optJSONObject("cols") ?: JSONObject(); val was = seen.optJSONObject(link.externalId!!); val now = "$done:$f"
        val at = if (was?.optString("v") == now) was.optLong("at") else (if (was == null) e.changedAt else System.currentTimeMillis() / 1000).also { at ->
            if (seen.length() > 300) seen.keys().asSequence().take(100).toList().forEach(seen::remove)
            session.put("cols", seen.put(link.externalId, JSONObject().put("v", now).put("at", at)))
        }
        return RemotePosition(f, done, at)
    }

    override val bringsPositions = true
    override fun position(session: Session, link: Link): RemotePosition? = asking {
        val e = entry(session, link) ?: return@asking null
        listOfNotNull(read(kept(session, link)), column(session, link, e)).maxWithOrNull(compareBy({ it.finished }, { it.updatedAt }))
    }

    // Its place moves both ways, so a step back here is a step back there.
    override val readsProgress = false
    override val seesFurther = true
    override fun state(session: Session, link: Link): RemoteState = asking {
        val c = lib(session, link); val e = entry(session, link) ?: return@asking RemoteState(null, null)
        val p = kept(session, link).flatMap { it.places }.maxByOrNull { it.optDouble("epoch", 0.0) }?.optDouble("pos_frac", 0.0)
        val col = Calibre.columnReading(e, null)
        RemoteState(col?.status ?: p?.let { if (it >= 0.995) ReadStatus.FINISHED else ReadStatus.READING }, pct(listOfNotNull(p, col?.fraction).maxOrNull()))
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) = asking {
        val c = lib(session, link); val e = entry(session, link) ?: throw SkipException("This book isn't in calibre any more")
        // calibre's readers open at a place in the text: only the formats it can be worked out for. Columns take the rest.
        val fmt = TEXT.firstOrNull { it in e.formats } ?: return@asking
        val share = percent.coerceIn(0, 100) / 100.0
        val cfi = try {
            val b = epub(c, e.id, fmt)
            val exact = if (percent >= 100) null else ExactPositions.of(link.document)?.let { (x, f) -> runCatching { EpubCfi.position(b, x) }.getOrNull()?.takeIf { kotlin.math.abs(EpubCfi.shareAt(b, x, lengths(c, e.id, fmt, b)) - f) <= 0.05 } }
            toCalibre((exact ?: EpubCfi.placeAt(b, share, lengths(c, e.id, fmt, b))).cfi)
        } catch (x: EpubCfi.EpubException) { return@asking }
        c.setPlace(e.id, fmt, DEVICE, cfi, share)
    }

    /** Finished is the end of the book there; the rest is only in your columns. */
    override fun setStatus(session: Session, link: Link, status: ReadStatus) { if (status == ReadStatus.FINISHED) pushProgress(session, link, 100, Visibility.PRIVATE) }

    // ---- calibre's way of writing a place ----

    /** The formats that are EPUBs inside, so a place in them can be worked out. */
    private val TEXT = listOf("EPUB", "KEPUB")

    /** "epubcfi(/6/14!/4/2/1:5)" the way calibre has it, "epubcfi(/14/2/4/2/1:5)": the chapter's number, then from the page's own root. */
    internal fun toCalibre(cfi: String): String { val (chapter, inside) = halves(cfi); return "epubcfi(/${2 * (chapter + 1)}/2$inside)" }
    private fun halves(cfi: String): Pair<Int, String> {
        val t = cfi.removePrefix("epubcfi(").removeSuffix(")"); val chapter = t.substringBefore('!').substringAfterLast('/').toInt() / 2 - 1
        return chapter to t.substringAfter('!')
    }
    /** Both ends of a range CFI, from the page's root, and its chapter. */
    internal fun ends(range: String): Triple<Int, String, String> {
        val (chapter, inside) = halves(range); val (shared, a, b) = inside.split(',')
        return Triple(chapter, "/2$shared$a", "/2$shared$b")
    }
    internal fun fromCalibre(book: EpubCfi.Book, cfi: String): String {
        // What calibre adds for a click inside a picture ("@50:50", "~1.5") isn't a place in the text.
        val t = Regex("\\[(?:\\^.|[^\\]^])*]").replace(cfi.removePrefix("epubcfi(").removeSuffix(")"), "").substringBefore('@').substringBefore('~')
        val m = Regex("^/(\\d+)/2(/.*)$").find(t) ?: throw EpubCfi.EpubException("not a place in a chapter")
        return "epubcfi(${EpubCfi.chapterOf(book, m.groupValues[1].toInt() / 2 - 1).second}!${m.groupValues[2]})"
    }

    private fun keyOf(c: Calibre.Client, book: Int, fmt: String) = "calibre|${c.server}|${c.library}|$book|$fmt"
    private fun epub(c: Calibre.Client, book: Int, fmt: String): EpubCfi.Book = EpubCfi.cached(keyOf(c, book, fmt)) { c.file(book, fmt) }
    private val measured = object : LinkedHashMap<String, EpubCfi.Lengths>(8, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EpubCfi.Lengths>?) = size > 12 }
    private fun lengths(c: Calibre.Client, book: Int, fmt: String, b: EpubCfi.Book): EpubCfi.Lengths {
        val k = keyOf(c, book, fmt); synchronized(measured) { measured[k] }?.let { return it }
        return EpubCfi.lengths(b).also { synchronized(measured) { measured[k] = it } }
    }

    // ---- highlights ----

    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Put in calibre at their exact place, with your notes and colours: in its browser reader and in Browse annotations."
    override val oneEntryPerHighlight = true
    override val updatesHighlights = true
    override val highlightsKeyedById = true
    override val deletesHighlights = true
    override val bringsHighlights = true
    override val highlightsForOwnBooks = true

    override fun highlights(session: Session, link: Link): List<Clipping> = asking {
        kept(session, link).flatMap { k ->
            k.annots.optJSONArray("highlight").objs().filter { !it.optBoolean("removed") }.mapNotNull { a ->
                val uuid = a.str("uuid") ?: return@mapNotNull null; val text = a.str("highlighted_text")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val style = a.optJSONObject("style")
                Clipping(
                    id = "calibre:${link.externalId}:${k.format}:$uuid", document = link.document, text = text, note = a.str("notes")?.trim()?.takeIf { it.isNotEmpty() },
                    chapter = a.optJSONArray("toc_family_titles")?.let { t -> (t.length() - 1 downTo 0).firstNotNullOfOrNull { i -> t.optString(i).trim().takeIf { it.isNotEmpty() } } },
                    createdAt = isoSeconds(a.opt("timestamp")).takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000),
                    color = style?.takeIf { it.optString("kind") == "color" }?.str("which"),
                )
            }
        }
    }

    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? = asking {
        val c = lib(session, link); val e = entry(session, link) ?: throw SkipException("This book isn't in calibre any more")
        val fmt = TEXT.firstOrNull { it in e.formats } ?: throw SkipException("calibre has no EPUB of this book to put highlights in")
        val range: EpubCfi.Range; val file: String; val b = try { epub(c, e.id, fmt) } catch (x: EpubCfi.EpubException) { throw SkipException("Couldn't read calibre's copy of the book") }
        try { range = EpubCfi.highlightRange(b, clip.text, clip.spine, clip.start, clip.end); file = EpubCfi.chapterOf(b, ends(range.cfi).first).first }
        catch (x: EpubCfi.EpubException) { throw SkipException("Couldn't place this highlight in calibre's copy of the book") }
        val (chapter, start, end) = ends(range.cfi)
        val there = kept(session, link).firstOrNull { it.format == fmt }?.annots?.optJSONArray("highlight").objs()
        val mine = previousId?.substringAfterLast(':') ?: ("r" + md5Hex(clip.id).take(21))
        // One you made there on the same words is that one: it only gets a note it didn't have.
        val same = there.firstOrNull { it.str("uuid") == mine } ?: there.firstOrNull { !it.optBoolean("removed") && EpubCfi.normalizeQuote(it.str("highlighted_text") ?: "") == EpubCfi.normalizeQuote(clip.text) }
        val uuid = same?.str("uuid") ?: mine; val full = "${link.externalId}:$fmt:$uuid"; val note = clip.note?.trim()?.takeIf { it.isNotEmpty() }
        // Deleted in calibre: it stays deleted. Already as it should be: nothing to send.
        if (same != null && (same.optBoolean("removed") || (same.str("notes")?.takeIf { it.isNotBlank() }) == note || (uuid != mine && note == null))) return@asking full
        val now = Instant.now()
        val a = JSONObject().put("type", "highlight").put("uuid", uuid).put("highlighted_text", clip.text).put("start_cfi", start).put("end_cfi", end)
            .put("spine_index", chapter).put("spine_name", file).put("style", same?.optJSONObject("style") ?: style(clip.color))
            .put("timestamp", (if (same == null && clip.createdAt > 0) minOf(Instant.ofEpochSecond(clip.createdAt), now) else now).toString())
        note?.let { a.put("notes", it) }
        (same?.optJSONArray("toc_family_titles") ?: clip.chapter?.trim()?.takeIf { it.isNotEmpty() }?.let { JSONArray().put(it) })?.let { a.put("toc_family_titles", it) }
        c.annotate(e.id, fmt, JSONObject().put("highlight", JSONArray().put(a)))
        full
    }

    /** calibre's five colours, the nearest for one it doesn't have. */
    private fun style(color: String?) = JSONObject().put("type", "builtin").put("kind", "color").put("which", when (color?.lowercase()) {
        "green", "olive" -> "green"; "blue", "cyan" -> "blue"; "red", "orange", "pink" -> "red"; "purple" -> "purple"; else -> "yellow"
    })

    override fun deleteHighlight(session: Session, remoteId: String) = asking {
        // "12@Books:EPUB:uuid"
        val uuid = remoteId.substringAfterLast(':'); val fmt = remoteId.substringBeforeLast(':').substringAfterLast(':'); val ext = remoteId.substringBeforeLast(':').substringBeforeLast(':')
        val n = number(ext) ?: return@asking
        client(session).let { c -> libraryOf(ext)?.let(c::inLibrary) ?: c }.annotate(n, fmt, JSONObject().put("highlight", JSONArray().put(JSONObject().put("type", "highlight").put("uuid", uuid).put("removed", true).put("timestamp", Instant.now().toString()))))
    }

    // ---- page bookmarks ----

    override val syncsBookmarks = true

    /** calibre knows a bookmark by its title. */
    private fun markId(title: String) = md5Hex(title).take(20)
    private fun marks(k: List<Kept>) = k.firstOrNull { it.format in TEXT }?.let { x -> x.format to x.annots.optJSONArray("bookmark").objs().filter { !it.optBoolean("removed") && it.str("title") != null } }
    private fun places() = io.github.prithirajn.readync.source.BookCopies.appContext?.getSharedPreferences("calibre-places", android.content.Context.MODE_PRIVATE)

    override fun bookmarks(session: Session, link: Link): List<RemoteBookmark> = asking {
        val c = lib(session, link); val e = entry(session, link) ?: throw SkipException("This book isn't in calibre any more")
        val (fmt, list) = marks(kept(session, link)) ?: return@asking emptyList()
        val saved = places()
        list.map { m ->
            val title = m.optString("title"); val pos = m.optString("pos"); val key = "${keyOf(c, e.id, fmt)}|$pos"
            val x = saved?.getString(key, null) ?: (if (m.optString("pos_type") != "epubcfi") "-" else {
                val b = epub(c, e.id, fmt)
                try { EpubCfi.xpath(b, fromCalibre(b, pos)).takeIf { it.length <= 512 } ?: "-" } catch (x: EpubCfi.EpubException) { "-" }
            }).also { saved?.edit()?.putString(key, it)?.apply() }
            RemoteBookmark(markId(title), if (x == "-") "" else x, title, isoSeconds(m.opt("timestamp")))
        }
    }

    override fun addBookmark(session: Session, link: Link, xpath: String, title: String?): String? = asking {
        val c = lib(session, link); val e = entry(session, link) ?: throw SkipException("This book isn't in calibre any more")
        val fmt = TEXT.firstOrNull { it in e.formats } ?: throw SkipException("calibre has no EPUB of this book to put bookmarks in")
        val cfi = try { toCalibre(EpubCfi.position(epub(c, e.id, fmt), xpath).cfi) } catch (x: EpubCfi.EpubException) { throw SkipException("Couldn't place this bookmark in calibre's copy of the book") }
        val taken = marks(kept(session, link))?.second.orEmpty().map { it.optString("title") }.toSet()
        val base = title?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: "Bookmark"
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base ($it)" }.first { it !in taken }
        c.annotate(e.id, fmt, JSONObject().put("bookmark", JSONArray().put(JSONObject().put("type", "bookmark").put("title", name).put("pos_type", "epubcfi").put("pos", cfi).put("timestamp", Instant.now().toString()))))
        markId(name)
    }

    override fun deleteBookmark(session: Session, link: Link, remoteId: String) = asking {
        val n = number(link.externalId) ?: return@asking
        val (fmt, list) = marks(kept(session, link)) ?: return@asking
        val m = list.firstOrNull { markId(it.optString("title")) == remoteId } ?: return@asking
        lib(session, link).annotate(n, fmt, JSONObject().put("bookmark", JSONArray().put(JSONObject().put("type", "bookmark").put("title", m.optString("title")).put("removed", true).put("timestamp", Instant.now().toString()))))
    }

    // ---- books read in calibre ----

    override val readsLibrary = true

    /** Books started or finished there: by what its readers keep, or by your columns. Never the whole library. */
    override fun library(session: Session): List<LibraryBook> = asking {
        val c = client(session); val all = Calibre.entries(c); val elsewhere = Calibre.heldElsewhere(all)
        // calibre lists the last few you read in its browser reader; the rest are looked through a part at a time.
        val recent = c.recent(); val once = session.data.optJSONArray("read")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
        val ids = all.map { it.id }.sorted(); val from = session.data.optInt("lookedTo", 0)
        val part = (ids.filter { it > from } + ids).distinct().take(LOOK)
        if (part.isNotEmpty() && ids.size > LOOK) session.put("lookedTo", part.last())
        val look = (recent + once + part).toSet(); val byId = all.associateBy { it.id }
        val places = HashMap<Int, RemotePosition>()
        for (some in look.mapNotNull(byId::get).filter { it.formats.isNotEmpty() }.chunked(50)) {
            val got = c.annotations(some.flatMap { e -> e.formats.map { e.id to it } })
            for (e in some) read(e.formats.mapNotNull { f -> got.optJSONObject("${e.id}:$f")?.let { Kept(f, it.optJSONArray("last_read_positions").objs(), it.optJSONObject("annotations_map") ?: JSONObject()) } })?.let { places[e.id] = it }
        }
        (places.keys + once).distinct().take(200).let { if (it.toSet() != once.toSet()) session.put("read", JSONArray(it)) }
        all.mapNotNull { e ->
            if (e.id in elsewhere) return@mapNotNull null
            val p = places[e.id]; val col = Calibre.columnReading(e, idOf(e.id, c.library))
            val f = listOfNotNull(p?.fraction, col?.fraction).maxOrNull()
            val status = col?.status ?: when { p?.finished == true || (f ?: 0.0) >= 0.995 -> ReadStatus.FINISHED; (f ?: 0.0) > 0.0 -> ReadStatus.READING; else -> return@mapNotNull null }
            if (status == ReadStatus.TO_READ) return@mapNotNull null
            LibraryBook(
                id = idOf(e.id, c.library), title = e.title, author = e.author, coverUrl = null, status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else f,
                updatedAt = p?.updatedAt ?: col?.finished ?: e.changedAt, keys = setOfNotNull("calibre:${e.id}", e.isbn?.let { "isbn:$it" }),
                finishedAt = if (status == ReadStatus.FINISHED) col?.finished ?: p?.updatedAt else null, startedAt = col?.started,
            )
        }
    }
    private const val LOOK = 200
    override fun libraryKeys(session: Session, link: Link): Set<String> = setOfNotNull(number(link.externalId)?.let { "calibre:$it" })
}
