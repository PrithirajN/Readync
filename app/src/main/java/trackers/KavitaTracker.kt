package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.long
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""\.\d+$""")
private val RX_2 = Regex("^//body/?", RegexOption.IGNORE_CASE)

/**
 * Kavita, your own library server (kavitareader.com): your place both ways, your highlights both
 * ways (Kavita's annotations), and your page bookmarks both ways (Kavita's personal table of
 * contents in its EPUB reader).
 *
 * Places go through the KOReader sync routes Kavita serves (/api/koreader/<auth key>/syncs/…), which
 * know a book by the same document hash CrossPoint's binary matching uses, so CrossPoint books need
 * no matching (Kavita needs a force scan once to make the hashes of books it had before 0.8.7). The
 * exact place is sent (Kavita turns it into its own scroll place); a place Kavita sends back is its
 * chapter and the paragraph it was on. Annotations and bookmarks are placed the way Kavita's reader
 * keeps them ("//body/…" inside the chapter), worked out from the KOReader place, the same way
 * Kavita's own KOReader sync does (Kavita.Services/Helpers/KoreaderHelper.cs).
 */
object KavitaTracker : Tracker {
    override val id = "kavita"
    override val name = "Kavita"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val matchesByDocument = true
    override val bringsPositions = true
    override val hint = "Syncs your place, highlights and bookmarks with your Kavita library"
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "As annotations on the book in Kavita, on their words, with your notes (needs the book's file here to find the words)."
    override val oneEntryPerHighlight = true
    override val highlightsKeyedById = true
    override val updatesHighlights = true
    override val deletesHighlights = true
    override val bringsHighlights = true
    override val syncsBookmarks = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://kavita.example.com",
        userLabel = null,
        secretLabel = "Auth key",
        secretIsPassword = false,
        help = "Your Kavita server's address, and an auth key: in Kavita, your account's Settings › Auth Keys (or 3rd Party Clients on older servers). For places to sync, the book's library needs KOReader hashes: Kavita makes them for books it adds; for older ones run a force scan once.",
        keptNote = "The key is stored encrypted on this phone; delete it in Kavita to cut this off.",
    )

    private const val DEVICE = "Readync"

    private fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link Kavita again")
    private fun key(session: Session) = session.data.str("key") ?: throw AuthException("Link Kavita again")
    private fun headers(session: Session) = mapOf("x-api-key" to key(session), "Accept" to "application/json", "Content-Type" to "application/json")

    private fun call(session: Session, method: String, path: String, body: Any? = null): io.github.prithirajn.readync.net.HttpResponse {
        val r = Http.request(method, base(session) + path, headers(session), body?.toString(), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("Kavita didn't accept the auth key; link Kavita again")
        return r
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val k = secret.trim()
        val r = Http.request("POST", "$b/api/Plugin/authenticate?apiKey=${Http.enc(k)}&pluginName=$DEVICE", mapOf("Accept" to "application/json"), "")
        if (r.code == 401 || r.code == 403) throw ServiceException("Kavita didn't accept that auth key")
        if (!r.ok) throw ServiceException("The server answered HTTP ${r.code}; is that your Kavita address?")
        val me = jsonOrNull(r.body)?.str("username")
        val cred = JSONObject().put("server", b).put("key", k)
        return SignInResult(cred.toString(), (me?.let { "$it @ " } ?: "") + b.removePrefix("https://").removePrefix("http://"))
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = emptyList()

    // ---- your place, through the KOReader routes ----

    private fun koPath(session: Session) = "/api/Koreader/${Http.enc(key(session))}"

    private fun progress(session: Session, link: Link): JSONObject? {
        val r = call(session, "GET", koPath(session) + "/syncs/progress/" + link.document.uppercase())
        // Kavita answers 400 for a book it has no hash for (not in a library, or not scanned since 0.8.7).
        if (r.code == 400 || r.code == 404) return null
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val p = progress(session, link) ?: return RemoteState(null, null)
        val f = fraction(p.num("percentage"))
        return RemoteState(if ((f ?: 0.0) >= 0.98) ReadStatus.FINISHED else ReadStatus.READING, pct(f))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val p = progress(session, link) ?: return null
        val f = fraction(p.num("percentage")) ?: return null
        val at = p.long("timestamp")?.takeIf { it > 0 } ?: return null
        return RemotePosition(f, false, at)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        // The exact place when it's known (a CrossPoint book); else the chapter-less share, which Kavita
        // can't place, so nothing is sent.
        val exact = ExactPositions.of(link.document)
            ?: throw SkipException("Kavita takes exact places, which come from CrossPoint books")
        val body = JSONObject()
            .put("document", link.document.uppercase())
            .put("progress", exact.first)
            .put("percentage", exact.second)
            .put("device", DEVICE)
            .put("device_id", "readync")
        val r = call(session, "PUT", koPath(session) + "/syncs/progress", body)
        if (r.code == 400) throw SkipException("Kavita doesn't have this book (it needs a force scan once to know it)")
        checkAnswer(r, name, authOn403 = false)
    }

    /** Kavita has no finished mark apart from the last page: a finished book is marked read there. */
    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status != ReadStatus.FINISHED) return
        val ids = ids(session, link) ?: return
        val r = call(session, "POST", "/api/Reader/mark-chapter-read", JSONObject().put("seriesId", ids.series).put("chapterId", ids.chapter))
        if (!r.ok) runCatching { pushProgress(session, link, 100, Visibility.PRIVATE) }
    }

    // ---- the book's ids in Kavita (for annotations and bookmarks) ----

    internal data class Ids(val library: Long, val series: Long, val volume: Long, val chapter: Long)

    /** The library, series, volume and chapter holding the file with this book's hash; found by title, then remembered. */
    private fun ids(session: Session, link: Link): Ids? {
        val known = session.data.optJSONObject("ids") ?: JSONObject()
        known.optJSONObject(link.document)?.let { o ->
            return Ids(o.optLong("l"), o.optLong("s"), o.optLong("v"), o.optLong("c"))
        }
        val hash = link.document.uppercase()
        val title = link.title?.takeIf { it.isNotBlank() } ?: return null
        val r = call(session, "GET", "/api/Search/search?queryString=" + Http.enc(Matcher0.searchable(title)) + "&includeChapterAndFiles=false")
        if (!r.ok) return null
        val series = jsonOrNull(r.body)?.arr("series")?.objects().orEmpty().take(8)
        for (s in series) {
            val sid = s.long("seriesId") ?: continue
            val lib = s.long("libraryId") ?: continue
            val vr = call(session, "GET", "/api/Series/volumes?seriesId=$sid")
            if (!vr.ok) continue
            val vols = runCatching { JSONArray(vr.body) }.getOrNull() ?: continue
            for (v in (0 until vols.length()).mapNotNull { vols.optJSONObject(it) }) {
                for (c in v.arr("chapters")?.objects().orEmpty()) {
                    val hit = c.arr("files")?.objects().orEmpty().any { (it.str("koreaderHash") ?: "").equals(hash, ignoreCase = true) }
                    if (!hit) continue
                    val ids = Ids(lib, sid, v.long("id") ?: c.long("volumeId") ?: 0, c.long("id") ?: continue)
                    session.put("ids", known.put(link.document, JSONObject().put("l", ids.library).put("s", ids.series).put("v", ids.volume).put("c", ids.chapter)))
                    return ids
                }
            }
        }
        return null
    }

    // ---- highlights: Kavita's annotations ----

    override fun highlights(session: Session, link: Link): List<Clipping> {
        val ids = ids(session, link) ?: return emptyList()
        val r = call(session, "GET", "/api/Annotation/all?chapterId=${ids.chapter}")
        if (!r.ok) return emptyList()
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .mapNotNull { a ->
                val text = a.str("selectedText")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val id = a.idString("id") ?: return@mapNotNull null
                Clipping(
                    id = "kavita:$id", document = link.document, text = text,
                    note = (a.str("commentPlainText") ?: a.str("commentHtml")?.let { stripHtml(it) })?.trim()?.takeIf { it.isNotEmpty() },
                    chapter = a.str("chapterTitle"),
                    createdAt = isoSeconds(a.opt("createdUtc")).takeIf { it > 0 } ?: System.currentTimeMillis() / 1000,
                    spine = a.long("pageNumber")?.toInt(),
                )
            }
    }

    /** One highlight as a Kavita annotation, on its words (from the book's file here); the same annotation updated after an edit. */
    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val ids = ids(session, link) ?: throw SkipException("Kavita doesn't have this book (or it hasn't made its KOReader hash yet)")
        val (p0, p1) = HighlightPlaces.of(link.document, clip) ?: throw SkipException("Couldn't find this highlight's words in the book's file here")
        val spine = docFragment(p0) ?: throw SkipException("Couldn't place this highlight")
        val body = JSONObject()
            .put("xPath", kavitaPath(p0)).put("endingXPath", kavitaPath(p1))
            .put("selectedText", clip.text.trim())
            .put("comment", comment(clip.note) ?: JSONObject.NULL).put("commentHtml", commentHtml(clip.note) ?: JSONObject.NULL)
            .put("containsSpoiler", clip.spoiler)
            .put("pageNumber", spine).put("selectedSlotIndex", 0).put("highlightCount", clip.text.trim().length)
            .put("chapterId", ids.chapter).put("volumeId", ids.volume).put("seriesId", ids.series).put("libraryId", ids.library)
            .put("ownerUserId", 0) // required by Kavita's model; it uses the signed-in user
        previousId?.removePrefix("kavita:")?.toLongOrNull()?.let { body.put("id", it) }
        val r = call(session, "POST", if (previousId != null) "/api/Annotation/update" else "/api/Annotation/create", body)
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)?.idString("id")?.let { "kavita:$it" } ?: previousId
    }

    override fun deleteHighlight(session: Session, remoteId: String) {
        val id = remoteId.removePrefix("kavita:").toLongOrNull() ?: return
        val r = call(session, "DELETE", "/api/Annotation?annotationId=$id")
        if (r.code != 404) checkAnswer(r, name, authOn403 = false)
    }

    // ---- bookmarks: Kavita's personal table of contents ----

    override fun bookmarks(session: Session, link: Link): List<RemoteBookmark> {
        // Failures throw rather than look like "no bookmarks", which would read as all of them deleted.
        val ids = ids(session, link) ?: throw SkipException("Kavita doesn't have this book")
        val r = call(session, "GET", "/api/Reader/ptoc?chapterId=${ids.chapter}")
        checkAnswer(r, name, authOn403 = false)
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: throw ServiceException("Kavita sent bookmarks it couldn't read")
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { t ->
            val page = t.long("pageNumber")?.toInt() ?: return@mapNotNull null
            RemoteBookmark(
                id = "$page|${t.str("title")?.trim()}", // as addBookmark names it, so one isn't taken for two
                xpath = koreaderPlace(page, t.str("bookScrollId")),
                title = t.str("title") ?: t.str("selectedText"),
                createdAt = 0L,
            )
        }
    }

    override fun addBookmark(session: Session, link: Link, xpath: String, title: String?): String? {
        val ids = ids(session, link) ?: throw SkipException("Kavita doesn't have this book")
        val page = docFragment(xpath) ?: throw SkipException("Couldn't place this bookmark")
        val label = title?.trim()?.takeIf { it.isNotEmpty() }?.take(120) ?: "Bookmark"
        val body = JSONObject()
            .put("chapterId", ids.chapter).put("volumeId", ids.volume).put("seriesId", ids.series).put("libraryId", ids.library)
            .put("pageNumber", page).put("title", label)
        if (xpath.substringAfter("/body/DocFragment[", "").contains("/body/")) body.put("bookScrollId", kavitaPath(xpath))
        title?.let { body.put("selectedText", it.take(500)) }
        val r = call(session, "POST", "/api/Reader/create-ptoc", body)
        // Kavita refuses a second bookmark with the same page and title: it's already there.
        if (!(r.code == 400 && r.body.contains("duplicate", true))) checkAnswer(r, name, authOn403 = false)
        return "$page|$label"
    }

    /** A note as Kavita's editor keeps one (a Quill document), as Kavita's own Kobo sync writes it. */
    private fun comment(note: String?): String? = note?.trim()?.takeIf { it.isNotEmpty() }?.let {
        JSONObject().put("ops", JSONArray().put(JSONObject().put("insert", it + "\n"))).toString()
    }

    private fun commentHtml(note: String?): String? = note?.trim()?.takeIf { it.isNotEmpty() }?.let {
        "<p>" + it.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("\n", "<br>") + "</p>"
    }

    private fun stripHtml(html: String) = android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT).toString()

    override fun deleteBookmark(session: Session, link: Link, remoteId: String) {
        val ids = ids(session, link) ?: return
        val page = remoteId.substringBefore('|').toIntOrNull() ?: return
        val title = remoteId.substringAfter('|', "")
        val r = call(session, "DELETE", "/api/Reader/ptoc?chapterId=${ids.chapter}&pageNum=$page&title=${Http.enc(title)}")
        if (r.code != 404) checkAnswer(r, name, authOn403 = false)
    }

    // ---- places: KOReader's and Kavita's ----

    /** The chapter (0-based spine item) a KOReader place is in. */
    internal fun docFragment(xpath: String): Int? = Regex("""DocFragment\[(\d+)]""").find(xpath)?.groupValues?.get(1)?.toIntOrNull()?.minus(1)

    /**
     * A KOReader place as Kavita's reader keeps one: the element path inside the chapter's body,
     * "//body/div[1]/p[5]", without the text node and offset (as Kavita's own KOReader sync does).
     */
    internal fun kavitaPath(xpath: String): String {
        var rest = xpath.substringAfter("/body/DocFragment[", "").substringAfter("]", "")
        rest = rest.removePrefix("/body").removePrefix("/")
        rest = rest.substringBefore("/text()")
        rest = RX_1.replace(rest, "")
        return if (rest.isEmpty()) "//body" else "//body/$rest"
    }

    /** A Kavita place (chapter, and "//body/…" path) as a KOReader place. */
    internal fun koreaderPlace(page: Int, scrollId: String?): String {
        val path = scrollId?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("id(", true) }
            ?.replace(RX_2, "")
        return if (path.isNullOrEmpty()) "/body/DocFragment[${page + 1}].0" else "/body/DocFragment[${page + 1}]/body/$path.0"
    }

    // ---- Books you read only in Kavita ----

    override val readsLibrary = true

    /**
     * Your Kavita reading: its On Deck list (series you're partway through), plus series once on it
     * that have since left (finished, or put down), each with pages read of its pages. Authors come
     * from the series' writers, asked once and kept.
     */
    override fun library(session: Session): List<LibraryBook> {
        val r = call(session, "POST", "/api/Series/on-deck?PageNumber=1&PageSize=60&libraryId=0", JSONObject())
        checkAnswer(r, name, authOn403 = false)
        val onDeck = jsonArrayOrNull(r.body).objs()
        val now = onDeck.mapNotNull { it.optLong("id").takeIf { id -> id > 0 }?.toString() }
        val earlier = earlierListed(session, "libSeries", now).take(40).mapNotNull { id ->
            runCatching { call(session, "GET", "/api/Series/$id") }.getOrNull()?.takeIf { it.ok }?.let { jsonOrNull(it.body) }
        }
        val writers = session.data.optJSONObject("libWriters") ?: JSONObject()
        val out = ArrayList<LibraryBook>()
        for (s in onDeck + earlier) {
            val id = s.optLong("id").takeIf { it > 0 }?.toString() ?: continue
            val title = s.textOf("localizedName") ?: s.textOf("name") ?: continue
            val pages = s.optInt("pages"); val read = s.optInt("pagesRead")
            if (pages <= 0 || read <= 0) continue
            val f = (read.toDouble() / pages).coerceIn(0.0, 1.0)
            if (!writers.has(id)) {
                val m = runCatching { call(session, "GET", "/api/Series/metadata?seriesId=$id") }.getOrNull()?.takeIf { it.ok }?.let { jsonOrNull(it.body) }
                writers.put(id, m?.optJSONArray("writers").objs().mapNotNull { it.textOf("name") }.joinToString(", ").ifEmpty { "" })
            }
            val at = isoSeconds(s.opt("latestReadDateUtc")).takeIf { it > 0 } ?: isoSeconds(s.opt("latestReadDate"))
            val done = f >= 0.99
            // Kavita's formats: 3 EPUB, 4 PDF; the rest are comics and manga.
            val format = s.optInt("format", 3)
            out += LibraryBook(
                id = id, title = title, author = writers.optString(id).ifEmpty { null }, coverUrl = null,
                status = if (done) ReadStatus.FINISHED else ReadStatus.READING,
                fraction = if (done) 1.0 else f, updatedAt = at, keys = setOf("kavita:$id"),
                finishedAt = if (done) at.takeIf { it > 0 } else null,
                pageCount = if (format == 3 || format == 4) null else pages,
                mediaKind = if (format == 3 || format == 4) "ebook" else "comic",
            )
        }
        session.put("libWriters", writers)
        return out
    }
}

/** Title tidying for a server's search box (no subtitle or series part, which a search may not match). */
internal object Matcher0 {
    fun searchable(title: String): String = io.github.prithirajn.readync.sync.Matcher.coreTitle(title).ifBlank { title }
}
