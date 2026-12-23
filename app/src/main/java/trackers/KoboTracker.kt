package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kobo (6 Dec): your Kobo account's books and where you are in each, as a Kobo e-reader sees
 * them. Signed in the way a new Kobo is: a code entered at kobo.com/activate (the way
 * kobo-book-downloader signs in), then the store's own device sign-in, tokens kept and refreshed.
 * Your place comes in from the account's reading states, and goes back the same way, so the
 * e-reader and the Kobo app pick it up when they next sync.
 */
object KoboTracker : Tracker {
    override val id = "kobo"
    override val name = "Kobo"
    override val signInKind = SignInKind.DEVICE_CODE
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own Kobo account: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val bringsPositions = true
    override val hint = "Your Kobo books and where you are in them; your exact place back when it\u2019s the same edition"
    override val pairingHelp = "Open kobo.com/activate on any device, sign in to Kobo if it asks, and enter the code. Readync signs in as a Kobo e-reader would; your password never comes here."

    private const val STORE = "https://storeapi.kobo.com"
    private const val PLATFORM = "00000000-0000-0000-0000-000000000373"
    private const val APP_VERSION = "4.38.23171"
    private const val UA = "Mozilla/5.0 (Linux; U; Android 2.0; en-us;) AppleWebKit/538.1 (KHTML, like Gecko) Version/4.0 Mobile Safari/538.1 (Kobo Touch 0373/4.38.23171)"
    private val CLIENT_KEY = java.util.Base64.getEncoder().encodeToString(PLATFORM.toByteArray())

    private fun hex(n: Int) = (1..n).map { "0123456789abcdef"[java.security.SecureRandom().nextInt(16)] }.joinToString("")

    // ---- signing in ----

    override fun beginDeviceLink(): DeviceLink {
        val deviceId = hex(64)
        val serial = hex(32)
        val q = listOf("pwspid" to PLATFORM, "wsa" to "Kobo", "pwsdid" to deviceId, "pwsav" to APP_VERSION, "pwsdm" to PLATFORM, "pwspos" to "3.0.35+", "pwspov" to "NA")
            .joinToString("&") { (k, v) -> "$k=${Http.enc(v)}" }
        val r = Http.request("GET", "https://auth.kobobooks.com/ActivateOnWeb?$q", mapOf("User-Agent" to UA), timeoutMs = 25_000)
        if (!r.ok) throw ServiceException("Kobo didn't start the sign-in (HTTP ${r.code})")
        val poll = Regex("data-poll-endpoint=\"([^\"]+)\"").find(r.body)?.groupValues?.get(1)?.replace("&amp;", "&")
            ?: throw ServiceException("Kobo's sign-in page has changed; it couldn't be started")
        val code = Regex("qrcodegenerator/generate.+?%26code%3D(\\d+)").find(r.body)?.groupValues?.get(1)
            ?: Regex("""(?s)activation-code[^>]*>\s*(\d{4,8})\s*<""").find(r.body)?.groupValues?.get(1)
            ?: throw ServiceException("Kobo's sign-in page has changed; no code came")
        val state = JSONObject().put("poll", "https://auth.kobobooks.com$poll").put("device", deviceId).put("serial", serial)
        return DeviceLink(state.toString(), code, "https://www.kobo.com/activate", 5, 900)
    }

    override fun pollDeviceLink(deviceCode: String): DevicePoll {
        val st = JSONObject(deviceCode)
        val r = Http.request("POST", st.getString("poll"), mapOf("User-Agent" to UA, "Accept" to "application/json"), "", timeoutMs = 20_000)
        if (!r.ok) return if (r.code in 500..599) DevicePoll.Pending else DevicePoll.Failed("Kobo answered HTTP ${r.code}")
        val o = jsonOrNull(r.body) ?: return DevicePoll.Pending
        if (o.str("Status") != "Complete") return DevicePoll.Pending
        val redirect = o.str("RedirectUrl") ?: return DevicePoll.Failed("Kobo didn't say who signed in")
        val query = android.net.Uri.parse(redirect)
        val userKey = query.getQueryParameter("userKey") ?: return DevicePoll.Failed("Kobo didn't give a sign-in key")
        val email = query.getQueryParameter("email")
        val auth = deviceAuth(st.getString("device"), st.getString("serial"), userKey)
        val cred = JSONObject().put("device", st.getString("device")).put("serial", st.getString("serial"))
            .put("access", auth.str("AccessToken")).put("refresh", auth.str("RefreshToken")).put("userKey", auth.str("UserKey") ?: userKey)
            .put("userId", query.getQueryParameter("userId"))
        // Kobo often sends a blank email now (kobo-book-downloader notes it too).
        return DevicePoll.Linked(SignInResult(cred.toString(), email?.takeIf { it.isNotBlank() } ?: "Kobo account"))
    }

    private fun deviceAuth(device: String, serial: String, userKey: String): JSONObject {
        val body = JSONObject().put("AffiliateName", "Kobo").put("AppVersion", APP_VERSION).put("ClientKey", CLIENT_KEY)
            .put("DeviceId", device).put("PlatformId", PLATFORM).put("SerialNumber", serial).put("UserKey", userKey)
        val r = Http.request("POST", "$STORE/v1/auth/device", mapOf("Content-Type" to "application/json", "User-Agent" to UA), body.toString())
        checkAnswer(r, name, "signing in")
        return jsonOrNull(r.body)?.takeIf { it.str("AccessToken") != null } ?: throw ServiceException("Kobo didn't sign this phone in")
    }

    private fun refresh(session: Session) =
        Renewals.run(id, session, "refresh", listOf("access", "refresh")) { refreshNow(session) }

    private fun refreshNow(session: Session) {
        val body = JSONObject().put("AppVersion", APP_VERSION).put("ClientKey", CLIENT_KEY).put("PlatformId", PLATFORM)
            .put("RefreshToken", session.data.str("refresh") ?: throw AuthException("Link Kobo again"))
        val r = Http.request("POST", "$STORE/v1/auth/refresh", mapOf("Content-Type" to "application/json", "User-Agent" to UA,
            "Authorization" to "Bearer ${session.data.str("access")}"), body.toString())
        if (r.code == 400 || r.code == 401 || r.code == 403) throw AuthException("Kobo's sign-in ran out; link Kobo again")
        checkAnswer(r, name)
        val o = jsonOrNull(r.body) ?: throw AuthException("Link Kobo again")
        session.put("access", o.str("AccessToken"))
        o.str("RefreshToken")?.let { session.put("refresh", it) }
    }

    /** A store request, signed in, refreshed once when Kobo says the token's run out. */
    private fun call(session: Session, method: String, url: String, body: String? = null, extra: Map<String, String> = emptyMap()): HttpResponse {
        fun go() = Http.request(method, url, mapOf("Authorization" to "Bearer ${session.data.str("access")}", "User-Agent" to UA,
            "Accept" to "application/json", "Content-Type" to "application/json") + extra, body, timeoutMs = 40_000)
        var r = go()
        if (r.code == 401) { refresh(session); r = go() }
        checkAnswer(r, name)
        return r
    }

    private val resources = LibraryCache<JSONObject>(6 * 3600_000L)
    private fun resources(session: Session): JSONObject = resources.get {
        jsonOrNull(call(session, "GET", "$STORE/v1/initialization").body)?.optJSONObject("Resources") ?: throw ServiceException("Kobo didn't answer as expected")
    }

    // ---- your books ----

    /** A Kobo book: its entitlement id (what reading states go by), title, authors, cover, place and status. */
    private class KBook(val id: String, val title: String, val author: String?, val cover: String?, val percent: Int?, val status: String?, val modified: Long, val isbn: String?, val audio: Boolean, val revision: String? = null, val source: String? = null)

    private val library = LibraryCache<List<KBook>>()

    /**
     * Every book in the account, from the library sync (as an e-reader asks for it, a page at a
     * time); its state changes later in the same answer win.
     */
    private fun books(session: Session): List<KBook> = library.get {
        val url = resources(session).str("library_sync") ?: "$STORE/v1/library/sync"
        val byId = LinkedHashMap<String, JSONObject>()
        val states = HashMap<String, JSONObject>()
        var token: String? = null
        for (page in 0 until 40) {
            val r = call(session, "GET", url, extra = token?.let { mapOf("x-kobo-synctoken" to it) } ?: emptyMap())
            val arr = jsonArrayOrNull(r.body) ?: break
            for (item in arr.objs()) {
                for (k in item.keys()) {
                    val v = item.optJSONObject(k) ?: continue
                    when (k) {
                        "NewEntitlement", "ChangedEntitlement" -> {
                            val e = v.optJSONObject("BookEntitlement") ?: continue
                            val id = e.str("Id") ?: continue
                            if (e.optBoolean("IsRemoved")) { byId.remove(id); continue }
                            byId[id] = v
                            v.optJSONObject("ReadingState")?.let { states[id] = it }
                        }
                        "ChangedReadingState" -> v.optJSONObject("ReadingState")?.let { rs -> rs.str("EntitlementId")?.let { states[it] = rs } }
                    }
                }
            }
            token = if (r.header("x-kobo-sync")?.contains("continue", true) == true) r.header("x-kobo-synctoken") else null
            if (token == null) break
        }
        byId.mapNotNull { (id, v) ->
            val m = v.optJSONObject("BookMetadata") ?: return@mapNotNull null
            val title = m.str("Title") ?: return@mapNotNull null
            val authors = m.optJSONArray("ContributorRoles").objs().filter { it.str("Role") == null || it.str("Role") == "Author" }.mapNotNull { it.str("Name") }
                .ifEmpty { m.optJSONArray("Contributors")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } } }.orEmpty() }
            val rs = states[id]
            val pct = rs?.optJSONObject("CurrentBookmark")?.opt("ProgressPercent")?.toString()?.toDoubleOrNull()?.let { Math.round(it).toInt() }
            KBook(
                id, title, authors.joinToString(", ").ifBlank { null },
                m.str("CoverImageId")?.let { "https://cdn.kobo.com/book-images/$it/353/569/90/False/image.jpg" },
                pct, rs?.optJSONObject("StatusInfo")?.str("Status"), isoSeconds(rs?.opt("LastModified")),
                m.str("Isbn"), v.optJSONObject("BookEntitlement")?.str("Accessibility") == "Audio" || m.str("AudiobookDuration") != null,
                m.str("RevisionId") ?: v.optJSONObject("BookEntitlement")?.str("RevisionId") ?: m.str("EntitlementId"),
                rs?.optJSONObject("CurrentBookmark")?.optJSONObject("Location")?.str("Source"),
            )
        }
    }

    private fun toRemote(b: KBook) = RemoteBook(b.id, b.title, b.author, coverUrl = b.cover, format = if (b.audio) "Audiobook" else "Kobo ebook")

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = libraryMatches(books(session).map(::toRemote), title, author)

    override fun shelfCandidates(session: Session): List<RemoteBook> = books(session).map(::toRemote)

    private fun book(session: Session, link: Link) = books(session).firstOrNull { it.id == link.externalId }

    private fun statusOf(s: String?) = when (s) {
        "Finished" -> ReadStatus.FINISHED
        "Reading" -> ReadStatus.READING
        else -> null
    }

    override fun state(session: Session, link: Link): RemoteState {
        val b = book(session, link) ?: throw SkipException("This book isn't in your Kobo account any more")
        val st = statusOf(b.status)
        return RemoteState(st, if (st == ReadStatus.FINISHED) 100 else b.percent)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val b = book(session, link) ?: return null
        val f = (if (statusOf(b.status) == ReadStatus.FINISHED) 100 else b.percent ?: return null) / 100.0
        return RemotePosition(f, f >= 0.99, b.modified.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000))
    }

    /**
     * One reading state to Kobo. A place goes only as Kobo itself keeps one, with its Location (the
     * chapter file and Kobo span): a bare percentage makes a Kobo open the book at its start
     * (19 Dec, seen by Calibre-Web, BookOrbit and others that write Kobo states). With no
     * [bookmark], only the status changes and Kobo's own place is left as it is.
     */
    private fun putState(session: Session, link: Link, status: String, bookmark: JSONObject?) {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val now = java.time.Instant.now().toString()
        val st = JSONObject().put("EntitlementId", id).put("LastModified", now).put("PriorityTimestamp", now)
            .put("StatusInfo", JSONObject().put("Status", status).put("LastModified", now))
        bookmark?.let { st.put("CurrentBookmark", it.put("LastModified", now)) }
        val template = resources(session).str("reading_state") ?: "$STORE/v1/library/{Ids}/state"
        call(session, "PUT", template.replace("{Ids}", id), JSONObject().put("ReadingStates", JSONArray().put(st)).toString())
        library.clear()
    }

    /**
     * Your exact place as a Kobo bookmark, worked out from the book's EPUB here (the one KOReader
     * or CrossPoint reads) and KOReader's exact place. Only when the chapter Kobo last had open is a
     * file of this EPUB too, so it's the same edition with the same files; null otherwise.
     */
    private fun exactBookmark(b: KBook, link: Link, percent: Int): JSONObject? {
        val kobosFile = b.source ?: return null
        val exact = ExactPositions.of(link.document) ?: return null
        val bytes = io.github.prithirajn.readync.source.BookFiles.read(io.github.prithirajn.readync.source.BookFiles.key(link.document)) ?: return null
        return runCatching {
            val book = EpubCfi.cached("kobo-place:${link.document}") { bytes }
            // Kobo names the file as a path in the EPUB; keep to its form (full, or under a folder).
            val entry = book.entries.keys.firstOrNull { it == kobosFile } ?: book.entries.keys.firstOrNull { it.endsWith("/$kobosFile") } ?: return null
            val folder = entry.removeSuffix(kobosFile)
            val place = EpubCfi.koboPlace(book, exact.first)
            if (kotlin.math.abs(place.inBook - percent / 100.0) > 0.05) return null
            if (!place.source.startsWith(folder)) return null
            JSONObject().put("ProgressPercent", percent).put("ContentSourceProgressPercent", Math.round(place.inChapter * 100).toInt())
                .put("Location", JSONObject().put("Value", place.span).put("Type", "KoboSpan").put("Source", place.source.removePrefix(folder)))
        }.getOrNull()
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val b = book(session, link) ?: return
        if (b.percent == percent) return
        val p = percent.coerceIn(0, 100)
        if (p >= 100) { if (statusOf(b.status) != ReadStatus.FINISHED) putState(session, link, "Finished", null); return }
        // Without an exact place nothing goes: Kobo keeps its own.
        val bookmark = exactBookmark(b, link, p) ?: return
        putState(session, link, "Reading", bookmark)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val b = book(session, link)
        if (statusOf(b?.status) == status) return
        when (status) {
            ReadStatus.FINISHED -> putState(session, link, "Finished", null)
            ReadStatus.READING -> putState(session, link, "Reading", null)
            else -> {}
        }
    }

    // ---- your highlights and notes on Kobo ----

    override val bringsHighlights = true
    override val highlightsForOwnBooks = true

    /**
     * Your highlights and notes on a Kobo store book, from Kobo's reading services (where its apps
     * keep annotations): the passage, your note, its chapter, when. Books you added yourself keep
     * theirs on the e-reader only, so none come for those. Dog-ears (bookmarks) aren't brought:
     * Kobo places them by its own markers in the book, which CrossPoint's places can't be told from.
     */
    override fun highlights(session: Session, link: Link): List<io.github.prithirajn.readync.source.Clipping> {
        val b = book(session, link) ?: return emptyList()
        val content = b.revision ?: b.id
        val host = resources(session).str("reading_services_host")?.trimEnd('/') ?: "https://readingservices.kobo.com"
        val out = LinkedHashMap<String, io.github.prithirajn.readync.source.Clipping>()
        var page: String? = null
        for (round in 0 until 20) {
            val r = runCatching { call(session, "GET", "$host/api/v3/content/$content/annotations" + (page?.let { "?pageOffsetToken=${Http.enc(it)}" } ?: "")) }.getOrNull() ?: break
            val o = jsonOrNull(r.body) ?: jsonArrayOrNull(r.body)?.let { JSONObject().put("annotations", it) } ?: break
            for (a in (o.optJSONArray("annotations") ?: o.optJSONArray("Annotations")).objs()) {
                val type = (a.str("type") ?: a.str("Type"))?.lowercase()
                if (type == "dogear" || type == "bookmark") continue
                val text = (a.str("highlightedText") ?: a.str("HighlightedText") ?: a.str("text"))?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val id = a.str("id") ?: a.str("Id") ?: continue
                val span = a.optJSONObject("location")?.optJSONObject("span") ?: a.optJSONObject("Location")?.optJSONObject("Span")
                val at = isoSeconds(a.opt("clientLastModifiedUtc") ?: a.opt("ClientLastModifiedUtc") ?: a.opt("created") ?: a.opt("dateCreated"))
                out[id] = io.github.prithirajn.readync.source.Clipping(
                    id = "kobo:$id", document = link.document, text = text,
                    note = (a.str("noteText") ?: a.str("NoteText"))?.trim()?.takeIf { it.isNotEmpty() },
                    chapter = span?.str("chapterTitle") ?: span?.str("ChapterTitle"),
                    createdAt = at.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000),
                )
            }
            page = o.str("nextPageOffsetToken") ?: o.str("NextPageOffsetToken")
            if (page == null) break
        }
        return out.values.toList()
    }

    // ---- what you read only on Kobo ----

    override val readsLibrary = true

    override fun library(session: Session): List<LibraryBook> = books(session).filter { it.status == "Reading" || it.status == "Finished" }.map { b ->
        LibraryBook(
            id = b.id, title = b.title, author = b.author, coverUrl = b.cover, status = statusOf(b.status),
            fraction = if (b.status == "Finished") 1.0 else b.percent?.div(100.0), updatedAt = b.modified,
            keys = setOfNotNull("kobo:${b.id}", b.isbn?.let { "isbn:$it" }), mediaKind = if (b.audio) "audiobook" else "ebook",
        )
    }
}
