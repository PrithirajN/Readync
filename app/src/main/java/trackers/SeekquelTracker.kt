package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("(?i)<br\\s*/?>|</p>")
private val RX_2 = Regex("\\s*,\\s*")

/**
 * Seekquel's Reading API (seekquel.app/for-developers): `https://api.seekquel.app/reading`,
 * `Authorization: Bearer <key>`. A book is a "document" keyed by our own id: CrossPoint's
 * document hash is sent as is, and the first progress push (with title and author) creates
 * it; Seekquel then matches it to a book, or the app links it with /documents/{id}/link.
 * Status, highlights and reading time need a matched document (409 until then).
 */
object SeekquelTracker : Tracker {
    override val id = "seekquel"
    override val highlightsKeyedById = true
    override val name = "Seekquel"
    override val signInKind = SignInKind.DEVICE_CODE
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val readsProgress = true
    override val statuses = ReadStatus.entries.toSet()
    override val matchesByDocument = true
    override val pairingHelp =
        "In Seekquel, open Another reading app and enter this code. Case and dashes don't matter."
    override val privacyNote =
        "Seekquel doesn't let apps choose who sees updates. Progress goes to your own library, and highlights stay private until you share them from your notebook."
    override val readsLibrary = true
    override val reviews = ReviewSupport.RATING

    /** Tenths, for readers with precise ratings on (Pro); half stars otherwise, tried when tenths are refused. */
    override val ratingStep = 0.1

    /** PUT /documents/{d}/rating: stars out of 5 (Seekquel takes no review text from apps). */
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val r0 = rating?.takeIf { it > 0 } ?: return
        val path = "/documents/${Http.enc(link.document)}/rating"
        var r = send(session, "PUT", path, JSONObject().put("rating", stepRating(r0)))
        val half = (Math.round(r0 * 2) / 2.0).coerceIn(0.5, 5.0)
        if (!r.ok && r.code in 400..422 && !notLinked(r) && half != stepRating(r0)) {
            r = send(session, "PUT", path, JSONObject().put("rating", half))
        }
        if (notLinked(r)) throw SkipException(NOT_LINKED_NOTE)
        if (!r.ok) throw ServiceException("Seekquel didn't take the rating (${errorText(r)})")
    }
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Added to the book's highlights in your Seekquel notebook, private until you share them."

    private const val BASE = "https://api.seekquel.app/reading"
    private const val APP = "Tracker Sync"
    private const val NOT_LINKED_NOTE =
        "Seekquel hasn't matched this book yet. Pick it in Seekquel, or tap Find match here."

    private val statusNames = mapOf(
        ReadStatus.TO_READ to "want_to_read", ReadStatus.READING to "reading", ReadStatus.PAUSED to "paused",
        ReadStatus.FINISHED to "read", ReadStatus.DNF to "did_not_finish",
    )

    private val json = mapOf("Accept" to "application/json", "Content-Type" to "application/json")

    private fun server(session: Session): String {
        val s = session.data.str("server") ?: BASE
        // 0.4.0 paired against the older /koreader interface; that key belongs to it.
        if (s.endsWith("/koreader")) throw AuthException("Seekquel moved to its Reading API; link it again")
        return s.trimEnd('/')
    }

    private fun send(session: Session, method: String, path: String, body: JSONObject? = null): HttpResponse {
        val key = session.data.str("key") ?: throw AuthException("Link Seekquel again")
        val r = Http.retryGateway(method == "POST") {
            Http.request(method, server(session) + path, json + ("Authorization" to "Bearer $key"), body?.toString())
        }
        if (r.code == 401) throw AuthException("Seekquel disconnected this app; link it again")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("Seekquel is rate-limiting; will retry", io.github.prithirajn.readync.net.BusyException.retryAfter(r))
        // Switched off on Seekquel's side for a while: kept, and asked again in a few hours.
        if (r.code == 503 && r.body.contains("feature_disabled")) throw io.github.prithirajn.readync.net.BusyException("Seekquel has reading apps switched off for now; will retry", io.github.prithirajn.readync.net.BusyException.retryAfter(r) ?: 3 * 3600L)
        return r
    }

    private fun errorText(r: HttpResponse): String {
        val e = runCatching { JSONObject(r.body).obj("error") }.getOrNull()
        return e?.str("message") ?: "HTTP ${r.code}"
    }

    private fun notLinked(r: HttpResponse) = r.code == 409

    // ---- your Seekquel account (optional): full details on books added here ----
    //
    // The Reading API can make a book your own private book but can't set its cover or details.
    // Seekquel's own app edits private books through its account API (api.seekquel.app/api,
    // a Bearer token from POST /login with email and password), so with the account signed in,
    // a book added from here gets its cover, description, ISBNs and the rest the same way.

    private const val ACCOUNT_API = "https://api.seekquel.app/api"

    /** Signs in to the Seekquel account; the returned credential keeps only the token, not the password. */
    fun accountSignIn(credential: String?, email: String, password: String): String {
        val r = Http.request(
            "POST", "$ACCOUNT_API/login", json,
            JSONObject().put("email", email.trim()).put("password", password).toString(),
        )
        if (r.code == 401 || r.code == 422) throw ServiceException("Seekquel didn't accept that email and password" + (accountError(r)?.let { " ($it)" } ?: ""))
        if (!r.ok) throw ServiceException("Seekquel sign-in failed (${accountError(r) ?: "HTTP ${r.code}"})")
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        val token = o?.str("token") ?: o?.obj("data")?.str("token") ?: throw ServiceException("Seekquel didn't return a sign-in token")
        val session = Session(credential)
        session.put("accountToken", token)
        session.put("accountEmail", email.trim())
        return session.encode()
    }

    /** Forgets the account sign-in (the Reading API link stays). */
    fun accountSignOut(credential: String?): String {
        val session = Session(credential)
        session.data.remove("accountEmail")
        session.put("accountToken", null)
        return session.encode()
    }

    /** The signed-in account's email, or null when only the Reading API is linked. */
    fun accountEmail(credential: String?): String? =
        Session(credential).let { if (it.data.str("accountToken") != null) it.data.str("accountEmail") ?: "your account" else null }

    private fun accountError(r: HttpResponse): String? = runCatching {
        val o = JSONObject(r.body)
        o.obj("error")?.str("message") ?: o.str("message")
    }.getOrNull()

    private fun account(session: Session, method: String, path: String, body: ByteArray? = null, contentType: String? = null): HttpResponse {
        val token = session.data.str("accountToken") ?: throw ServiceException("Not signed in to your Seekquel account")
        val headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer $token") +
            (contentType?.let { mapOf("Content-Type" to it) } ?: emptyMap())
        val r = Http.retryGateway(method == "POST") { Http.request(method, ACCOUNT_API + path, headers, null, raw = body, timeoutMs = 60_000) }
        if (r.code == 401) {
            // Expired or signed out elsewhere: forget it, so the switch shows it needs signing in again.
            session.put("accountToken", null)
            throw ServiceException("Your Seekquel account sign-in expired; sign in again in Services → Seekquel")
        }
        return r
    }

    /** A multipart form (text fields, then an optional cover image), as Seekquel's app sends a private book. */
    private fun form(fields: List<Pair<String, String>>, cover: ByteArray?): Pair<ByteArray, String> {
        val boundary = "----TrackerSync" + java.util.UUID.randomUUID().toString().replace("-", "")
        val out = java.io.ByteArrayOutputStream()
        fun w(t: String) = out.write(t.toByteArray(Charsets.UTF_8))
        for ((k, v) in fields) w("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
        if (cover != null) {
            val mime = when {
                cover.size > 3 && cover[0] == 0x89.toByte() && cover[1] == 'P'.code.toByte() -> "image/png"
                cover.size > 12 && String(cover, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
                else -> "image/jpeg"
            }
            w("--$boundary\r\nContent-Disposition: form-data; name=\"cover\"; filename=\"cover.${mime.substringAfter('/')}\"\r\nContent-Type: $mime\r\n\r\n")
            out.write(cover); w("\r\n")
        }
        w("--$boundary--\r\n")
        return out.toByteArray() to "multipart/form-data; boundary=$boundary"
    }

    /** The private book's fields, named as Seekquel's private-book form sends them. */
    internal fun privateBookFields(d: io.github.prithirajn.readync.source.BookDetails): List<Pair<String, String>> {
        val f = ArrayList<Pair<String, String>>()
        f += "title" to d.title
        d.subtitle?.let { f += "subtitle" to it }
        d.description?.let { f += "description" to it.take(20_000) }
        val authors = JSONArray()
        d.authors.ifEmpty { listOfNotNull(d.author) }.forEach { authors.put(JSONObject().put("author_id", JSONObject.NULL).put("name", it).put("role", "author")) }
        if (authors.length() > 0) f += "authors" to authors.toString()
        d.isbn13?.let { f += "isbn_13" to it }
        d.isbn10?.let { f += "isbn_10" to it }
        d.asin?.let { f += "asin" to it }
        d.pages?.let { f += "page_count" to it.toString() }
        d.publisher?.let { f += "publisher" to it }
        d.published?.let { f += "publish_date" to it }
        d.year?.let { f += "first_publish_year" to it.toString() }
        d.goodreadsUrl?.let { f += "goodreads_url" to it }
        d.web?.url?.let { f += "source_url" to it }
        d.format?.lowercase()?.let { fmt ->
            when {
                "audio" in fmt -> "audiobook"
                "hard" in fmt -> "hardcover"
                "paper" in fmt -> "paperback"
                "ebook" in fmt || "kindle" in fmt || "epub" in fmt || "digital" in fmt -> "ebook"
                else -> null
            }
        }?.let { f += "format" to it }
        return f
    }

    /** Books whose details went in through the account this run (so none are reported missing). */
    private val detailsSet = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val detailsWhy = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Finds the private book that [title] became (GET /private-books?search=) and fills in its
     * details and cover (PUT /private-books/{id}, as the app's "Edit book" sends it). True when done.
     */
    private fun fillPrivateBook(session: Session, document: String, title: String, details: io.github.prithirajn.readync.source.BookDetails): Boolean {
        if (session.data.str("accountToken") == null) return false
        val id = findPrivateBook(session, title) ?: return false
        val cover = details.coverUrl?.takeIf { it.startsWith("http") }?.let { runCatching { Http.bytes(it) }.getOrNull() }
        val fields = privateBookFields(details).toMutableList()
        if (cover == null) details.coverUrl?.takeIf { it.startsWith("http") }?.let { fields += "cover_url" to it }
        val (body, type) = form(fields, cover)
        val r = account(session, "PUT", "/private-books/${Http.enc(id)}", body, type)
        if (!r.ok) throw ServiceException("Seekquel didn't take the book's details (${accountError(r) ?: "HTTP ${r.code}"})")
        detailsSet += document
        return true
    }

    private fun findPrivateBook(session: Session, title: String): String? {
        val r = account(session, "GET", "/private-books?search=${Http.enc(title.take(80))}")
        if (!r.ok) return null
        val o = runCatching { JSONObject(r.body) }.getOrNull() ?: return null
        val list = (o.opt("data") as? JSONArray)?.objects()
            ?: o.obj("data")?.let { d -> (d.opt("data") as? JSONArray ?: d.arr("books") ?: d.arr("items"))?.objects() }
            ?: emptyList()
        fun titleOf(b: JSONObject) = b.str("title") ?: b.obj("book")?.str("title") ?: b.obj("work")?.str("title")
        val want = io.github.prithirajn.readync.sync.Matcher.normalizeText(title)
        val hit = list.firstOrNull { b -> titleOf(b)?.let { io.github.prithirajn.readync.sync.Matcher.normalizeText(it) == want } == true }
            ?: list.firstOrNull { b -> titleOf(b)?.let { io.github.prithirajn.readync.sync.Matcher.normalizeText(it).startsWith(want) } == true }
        return hit?.let { it.idString("id") ?: it.obj("book")?.idString("id") }
    }

    // ---- pairing ----

    override fun beginDeviceLink(): DeviceLink {
        val r = Http.request(
            "POST", "$BASE/pair/start", json,
            JSONObject().put("device_name", APP).put("app", APP).put("platform", "android").toString(),
        )
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        val deviceCode = o?.str("device_code")
        val userCode = o?.str("user_code")
        if (r.code != 201 || deviceCode == null || userCode == null) {
            throw ServiceException(
                if (r.code == 429) "Too many link attempts; wait a minute and try again"
                else "Seekquel didn't start the link (${errorText(r)})"
            )
        }
        return DeviceLink(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = "https://seekquel.app/settings/integrations",
            intervalSeconds = o.int("interval") ?: 2,
            expiresInSeconds = o.int("expires_in") ?: 900,
        )
    }

    override fun pollDeviceLink(deviceCode: String): DevicePoll {
        val r = Http.request("POST", "$BASE/pair/poll", json, JSONObject().put("device_code", deviceCode).toString())
        val o = runCatching { JSONObject(r.body) }.getOrNull() ?: JSONObject()
        val key = o.str("key")
        if (r.code == 200 && key != null) {
            val session = Session(null)
            session.put("server", (o.str("api_url") ?: BASE).trimEnd('/'))
            session.put("key", key)
            o.idString("device_id")?.let { session.put("deviceId", it) }
            return DevicePoll.Linked(SignInResult(session.encode(), "Seekquel"))
        }
        val type = o.obj("error")?.str("type") ?: o.str("error")
        return when {
            type == "authorization_pending" || type == "slow_down" || r.code == 429 -> DevicePoll.Pending
            type == "access_denied" -> DevicePoll.Failed("The request was declined in Seekquel.")
            type == "expired_token" -> DevicePoll.Failed("The code expired. Get a new one.")
            type == "invalid_grant" -> DevicePoll.Failed("Seekquel didn't recognise the code. Get a new one.")
            r.code >= 500 -> DevicePoll.Pending
            else -> DevicePoll.Failed("Seekquel answered HTTP ${r.code}")
        }
    }

    // ---- books ----

    /** Seekquel's catalogue search, for picking the book by hand: results are work ids. */
    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val q = listOfNotNull(title, author).joinToString(" ").trim().take(200)
        if (q.length < 2) return emptyList()
        val r = send(session, "GET", "/books/search?q=${Http.enc(q)}")
        if (!r.ok) throw ServiceException("Seekquel search failed (${errorText(r)})")
        val root = runCatching { JSONObject(r.body) }.getOrNull()
        val items = root?.arr("data")?.objects()
            ?: runCatching { JSONArray(r.body).objects() }.getOrNull()
            ?: emptyList()
        return items.mapNotNull { b ->
            val work = b.idString("work_id") ?: return@mapNotNull null
            descriptionOf(b)?.let { searchDescriptions[work] = it }
            RemoteBook(work, b.str("title") ?: "Untitled", b.str("authors"), coverUrl = b.str("cover_url"), pages = b.int("page_count"), year = b.firstYear("year"))
        }
    }

    /** Descriptions that came with search results (work id -> text), when the search sends them. */
    private val searchDescriptions = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Your Seekquel library, read at most every 5 minutes for looking up books' details and tags:
     * each book looked up read the whole library again (up to 30 pages each), many times a sync.
     */
    @Volatile private var libraryKept: Triple<String, Long, List<LibraryBook>>? = null

    private fun recentLibrary(session: Session): List<LibraryBook> {
        val who = session.data.str("key").orEmpty()
        libraryKept?.let { (k, at, list) -> if (k == who && System.currentTimeMillis() - at < 5 * 60_000L) return list }
        val list = runCatching { library(session) }.getOrNull() ?: return emptyList()
        libraryKept = Triple(who, System.currentTimeMillis(), list)
        return list
    }

    private fun descriptionOf(o: JSONObject): String? =
        (o.str("description") ?: o.str("synopsis") ?: o.str("summary") ?: o.str("blurb"))
            ?.let { io.github.prithirajn.readync.util.Html.text(it.replace(RX_1, "\n\n")) }
            ?.trim()?.takeIf { it.isNotEmpty() }

    /** A catalogue book's description: from its search result, else its own page in the API (when it has one). */
    private fun workDescription(session: Session, work: String): String? {
        searchDescriptions[work]?.let { return it }
        for (path in listOf("/books/${Http.enc(work)}", "/works/${Http.enc(work)}")) {
            val r = runCatching { send(session, "GET", path) }.getOrNull() ?: continue
            if (!r.ok) continue
            val root = runCatching { JSONObject(r.body) }.getOrNull() ?: continue
            descriptionOf(root.obj("data") ?: root)?.let { return it }
        }
        return null
    }

    /**
     * What Seekquel knows about a book, for adding it elsewhere: your library's entry when it's
     * on your shelves (title, authors, pages, cover), else its catalogue's best match (title,
     * authors, pages, year). Works with Seekquel's sync paused. Null when Seekquel hasn't got it.
     */
    fun details(session: Session, link: Link?, title: String, author: String?): io.github.prithirajn.readync.source.BookDetails? {
        val plain = io.github.prithirajn.readync.sync.Matcher.plainTitle(title)
        fun same(t: String, a: String?) = io.github.prithirajn.readync.sync.Matcher.sameBook(title, author, t, a) ||
            io.github.prithirajn.readync.sync.Matcher.score(plain, author, RemoteBook("", t, a)) >= 0.8
        val lib = recentLibrary(session)
        val mine = lib.firstOrNull { b -> link != null && link.libraryKeys.any { it in b.keys } }
            ?: lib.firstOrNull { same(it.title, it.author) }
        if (mine != null) {
            // Your shelf entry, with the catalogue book's description when the entry has none.
            val workId = mine.keys.firstOrNull { it.startsWith("work:") }?.removePrefix("work:")
            val desc = mine.description ?: workId?.let { w -> runCatching { workDescription(session, w) }.getOrNull() }
            return io.github.prithirajn.readync.source.BookDetails(
                title = mine.title, authors = mine.author?.split(RX_2)?.filter { it.isNotBlank() } ?: emptyList(),
                pages = mine.pageCount, coverUrl = mine.coverUrl, description = desc, source = "Seekquel",
                format = mine.mediaKind?.let { io.github.prithirajn.readync.source.BookInfo.formatName(it) ?: if (it.contains("phys", true) || it.contains("print", true)) "Paperback" else null },
            )
        }
        val hit = runCatching { search(session, plain, author) }.getOrNull()?.firstOrNull { same(it.title, it.author) } ?: return null
        return io.github.prithirajn.readync.source.BookDetails(
            title = hit.title, authors = hit.author?.split(RX_2)?.filter { it.isNotBlank() } ?: emptyList(),
            pages = hit.pages, published = hit.year?.toString(), coverUrl = hit.coverUrl, source = "Seekquel",
            // The catalogue book's description, which the shelf entry doesn't carry.
            description = runCatching { workDescription(session, hit.id) }.getOrNull(),
        )
    }

    /**
     * A comic's collected volumes as Seekquel's catalogue has them ("Saga, Vol. 1"…), with which
     * issues each collects, read from their descriptions ("Collects SAGA #1-6"). Null when none say.
     */
    fun comicVolumes(session: Session, title: String, now: Long = System.currentTimeMillis() / 1000): io.github.prithirajn.readync.source.ComicCollections.Map? {
        val plain = io.github.prithirajn.readync.sync.Matcher.plainTitle(title)
        val want = io.github.prithirajn.readync.sync.Matcher.baseTitle(io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(title))
        val hits = LinkedHashMap<String, RemoteBook>()
        for (q in listOf("$plain vol", "$plain volume", plain)) {
            runCatching { search(session, q, null) }.getOrNull().orEmpty().forEach { hits.putIfAbsent(it.id, it) }
        }
        val books = hits.values.mapNotNull { b ->
            // Single issues listed next to the volumes aren't volumes.
            if (io.github.prithirajn.readync.sync.Matcher.isSingleIssue(b.title, b.pages)) return@mapNotNull null
            val v = io.github.prithirajn.readync.sync.Matcher.volume(b.title)?.toDoubleOrNull() ?: return@mapNotNull null
            if (io.github.prithirajn.readync.sync.Matcher.baseTitle(io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(b.title)) != want) return@mapNotNull null
            b to v
        }.sortedBy { it.second }.take(30).map { (b, v) ->
            Triple(v, b.title, runCatching { workDescription(session, b.id) }.getOrNull())
        }
        return io.github.prithirajn.readync.source.ComicCollections.fromSeriesBooks(title, books, "seekquel", now)
    }

    /**
     * What Seekquel says about a book: its genres, and the moods, tropes, pace and content
     * warnings it keeps for the work. The work on your shelves, else a clear catalogue match.
     */
    fun facts(session: Session, link: Link?, title: String, author: String?, now: Long = System.currentTimeMillis() / 1000): io.github.prithirajn.readync.data.BookFacts? {
        val plain = io.github.prithirajn.readync.sync.Matcher.plainTitle(title)
        fun same(t: String, a: String?) = io.github.prithirajn.readync.sync.Matcher.sameBook(title, author, t, a) ||
            io.github.prithirajn.readync.sync.Matcher.score(plain, author, RemoteBook("", t, a)) >= 0.8
        val lib = recentLibrary(session)
        val mine = lib.firstOrNull { b -> link != null && link.libraryKeys.any { it in b.keys } } ?: lib.firstOrNull { same(it.title, it.author) }
        val work = mine?.keys?.firstOrNull { it.startsWith("work:") }?.removePrefix("work:")
            ?: runCatching { search(session, plain, author) }.getOrNull()?.firstOrNull { same(it.title, it.author) }?.id
            ?: run { factsWhy = "not found in Seekquel's catalogue or your library"; return null }
        val tried = ArrayList<String>()
        // With your Seekquel account signed in, the app's own API too (where Seekquel's app reads a book's page).
        val signedIn = session.data.str("accountToken") != null
        val paths = listOf("/works/${Http.enc(work)}", "/books/${Http.enc(work)}").map { false to it } +
            (if (signedIn) listOf("/works/${Http.enc(work)}", "/books/${Http.enc(work)}", "/works/${Http.enc(work)}/details").map { true to it } else emptyList())
        for ((viaAccount, path) in paths) {
            val r = runCatching { if (viaAccount) account(session, "GET", path) else send(session, "GET", path) }.getOrNull()
            val where = (if (viaAccount) "account " else "") + path
            if (r == null) { tried += "$where: no answer"; continue }
            if (!r.ok) { tried += "$where: HTTP ${r.code}"; continue }
            val root = runCatching { JSONObject(r.body) }.getOrNull()
            if (root == null) { tried += "$where: not JSON"; continue }
            val w = root.obj("data") ?: root
            val f = parseFacts(w, now)
            if (!f.isEmpty) { factsWhy = null; return f }
            // What the work did have, so the right field names can be read next time.
            val keys = w.keys().asSequence().toList().sorted().joinToString(",")
            val enrich = w.obj("enrichment")?.keys()?.asSequence()?.toList()?.sorted()?.joinToString(",")
            tried += "$where: fields [$keys]" + (enrich?.let { " enrichment [$it]" } ?: "")
        }
        // Signed in on the website: the book's own page there, as Goodreads and StoryGraph are read.
        if (session.data.optBoolean("webSignedIn")) {
            io.github.prithirajn.readync.source.SeekquelWeb.facts(work, now)?.let { factsWhy = null; return it }
            tried += "website: " + (io.github.prithirajn.readync.source.SeekquelWeb.why ?: "nothing")
        }
        factsWhy = "work $work had no tags (" + tried.joinToString("; ") + ")" +
            (if (!session.data.optBoolean("webSignedIn")) "; not signed in on the Seekquel website" else "")
        return null
    }

    /** Why the last [facts] call found nothing, for the sync log; null when it found tags. */
    @Volatile var factsWhy: String? = null

    /** "dark-academia" -> "Dark academia"; an object's name or label when it's one. */
    private fun label(v: Any?): String? {
        val raw = when (v) {
            is String -> v
            is JSONObject -> v.str("name") ?: v.str("label") ?: v.str("title") ?: v.str("slug")
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val spaced = if (raw.contains(' ')) raw else raw.replace('_', ' ').replace('-', ' ')
        return spaced.replaceFirstChar { it.uppercase() }
    }

    private fun labels(a: Any?, max: Int): List<String> {
        val arr = a as? org.json.JSONArray ?: return emptyList()
        return (0 until arr.length()).mapNotNull { label(arr.opt(it)) }.distinctBy { it.lowercase() }.take(max)
    }

    /** Reads a Seekquel work's genres and its enrichment (mood, tropes or themes, pace, content warnings). */
    fun parseFacts(w: JSONObject, now: Long): io.github.prithirajn.readync.data.BookFacts {
        val e = w.obj("enrichment") ?: JSONObject()
        val pace = (e.opt("pace") ?: w.opt("pace"))?.let { label(it) }?.let { p ->
            val l = p.lowercase()
            when {
                l.endsWith("paced") -> p.replace(" paced", "-paced")
                l in setOf("fast", "medium", "slow") -> "${p}-paced"
                else -> p
            }
        }
        val rating = listOf("average_rating", "rating_average", "avg_rating", "rating")
            .firstNotNullOfOrNull { k -> w.opt(k).let { it as? Number }?.toDouble()?.takeIf { r -> r in 0.1..5.0 } }
        return io.github.prithirajn.readync.data.BookFacts(
            rating = rating,
            pace = pace,
            moods = labels(e.opt("mood") ?: w.opt("mood") ?: w.opt("moods"), 6),
            genres = labels(w.opt("genres") ?: w.opt("genre"), 6),
            tropes = labels(e.opt("tropes") ?: e.opt("themes") ?: w.opt("tropes"), 8),
            warnings = labels(e.opt("content_warnings") ?: w.opt("content_warnings"), 16),
            ratings = rating?.let { mapOf("Seekquel" to it) } ?: emptyMap(),
            sources = listOf("Seekquel"),
            at = now,
        )
    }

    /** Seekquel's catalogue search takes an ISBN as the query. */
    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> = search(session, isbn, null)

    /** Points this CrossPoint document at the chosen Seekquel book (creating the document first). */
    // ---- a book not in Seekquel's catalogue: your own private book ----

    override val addsBooks = true
    override val addBookNote = "Becomes your own private book in Seekquel (the catalogue isn't changed), with its details."

    /**
     * The book's details (PUT /documents/{d}/metadata), then linked to nothing, which makes it
     * your own private book (PUT /documents/{d}/link with null, as the Reading API describes).
     */
    override fun addBook(session: Session, document: String, details: io.github.prithirajn.readync.source.BookDetails): RemoteBook {
        val title = listOfNotNull(details.title, details.subtitle).joinToString(": ")
        val authors = details.authors.joinToString(", ").ifEmpty { null }
        val meta = bookMetadata(details)
        // 1. The document, with every detail in the progress update's metadata (the way title and
        //    author already reach Seekquel), cover included.
        putProgress(session, document, title, authors, 0.0, meta)
        // 2. Its own details call too, where Seekquel has one (best effort: some details may only go this way).
        val full = JSONObject(meta.toString()).put("title", title).also { m -> authors?.let { m.put("authors", it) } }
        val metaCall = runCatching { send(session, "PUT", "/documents/${Http.enc(document)}/metadata", full) }.getOrNull()
        // 3. Linked to nothing: your own private book.
        val r = send(session, "PUT", "/documents/${Http.enc(document)}/link", JSONObject().put("work_id", JSONObject.NULL))
        if (!r.ok) throw ServiceException("Seekquel didn't make it a private book (${errorText(r)})")
        // 4. The details once more, now that the private book exists, so they land on it.
        runCatching { putProgress(session, document, title, authors, 0.0, meta) }
        if (metaCall?.ok == true) runCatching { send(session, "PUT", "/documents/${Http.enc(document)}/metadata", full) }
        // 5. With your Seekquel account signed in: its cover and full details, as Seekquel's app edits a private book.
        //    It's added either way; why the details didn't go is told with what's missing.
        runCatching { fillPrivateBook(session, document, title, details) }.onFailure { e ->
            detailsWhy[document] = e.message?.replaceFirstChar { it.lowercase() } ?: "the details didn't go through"
        }
        return RemoteBook("", details.title, details.author, coverUrl = details.coverUrl, pages = details.pages, year = details.year)
    }

    /** The book's details as Seekquel's metadata fields (named as its library and search send them). */
    internal fun bookMetadata(d: io.github.prithirajn.readync.source.BookDetails): JSONObject {
        val m = JSONObject()
        listOfNotNull(d.isbn13, d.isbn10).joinToString(" ").ifEmpty { null }?.let { m.put("identifiers", it) }
        d.isbn13?.let { m.put("isbn", it) }
        d.pages?.let { m.put("page_count", it) }
        d.language?.let { m.put("language", it) }
        d.description?.let { m.put("description", it.take(20_000)) }
        d.series?.let { m.put("series", it) }
        d.seriesIndex?.toDoubleOrNull()?.let { m.put("series_index", it) }
        d.format?.let { m.put("format", it) }
        d.coverUrl?.takeIf { it.startsWith("http") }?.let { m.put("cover_url", it) }
        d.publisher?.let { m.put("publisher", it) }
        d.published?.let { m.put("published", it) }
        d.year?.let { m.put("year", it) }
        if (d.genres.isNotEmpty()) m.put("genres", org.json.JSONArray(d.genres.take(10)))
        return m
    }

    /**
     * Which of the book's details Seekquel shows after adding it ("cover", "description"…), read
     * back from the document, so a detail it didn't keep is named in the activity log.
     */
    override fun missingAfterAdd(session: Session, document: String, remoteId: String, details: io.github.prithirajn.readync.source.BookDetails): List<String>? {
        if (detailsSet.remove(document)) return emptyList()
        val why = detailsWhy.remove(document)
            ?: if (session.data.str("accountToken") == null) "sign in to your Seekquel account in Services → Seekquel to send them" else null
        val r = runCatching { send(session, "GET", "/documents/${Http.enc(document)}") }.getOrNull() ?: return null
        if (!r.ok) return null
        val o = runCatching { JSONObject(r.body).let { it.obj("data") ?: it } }.getOrNull() ?: return null
        val all = o.toString()
        val book = o.obj("book") ?: o.obj("metadata") ?: o
        fun has(vararg keys: String) = keys.any { k -> book.has(k) && !book.isNull(k) && book.optString(k).isNotBlank() } ||
            keys.any { k -> all.contains("\"$k\":\"") || Regex("\"$k\":\\d").containsMatchIn(all) }
        return listOfNotNull(
            if (details.coverUrl != null && !has("cover_url", "cover", "image_url")) "cover" else null,
            if (details.description != null && !has("description", "synopsis")) "description" else null,
            if (details.pages != null && !has("page_count", "pages")) "page count" else null,
            if ((details.isbn13 ?: details.isbn10) != null && !has("isbn", "identifiers", "isbn13")) "ISBN" else null,
        ).let { missing -> if (missing.isNotEmpty() && why != null) missing.dropLast(1) + "${missing.last()} ($why)" else missing }
    }

    override fun linkToBook(session: Session, document: String, title: String?, author: String?, book: RemoteBook, percent: Int) {
        var r = send(session, "PUT", "/documents/${Http.enc(document)}/link", JSONObject().put("work_id", book.id))
        if (r.code == 404) {
            putProgress(session, document, title, author, percent / 100.0)
            r = send(session, "PUT", "/documents/${Http.enc(document)}/link", JSONObject().put("work_id", book.id))
        }
        if (!r.ok) throw ServiceException("Seekquel didn't link the book (${errorText(r)})")
    }

    /**
     * The reader's whole Seekquel library (GET /library, cursor-paged): every book with its
     * status and progress, whichever app or person put it there.
     */
    override fun library(session: Session): List<LibraryBook> {
        val out = ArrayList<LibraryBook>()
        var cursor: String? = null
        var pages = 0
        do {
            val r = send(session, "GET", "/library" + (cursor?.let { "?cursor=${Http.enc(it)}" } ?: ""))
            if (!r.ok) throw ServiceException("Seekquel didn't send your library (${errorText(r)})")
            val root = JSONObject(r.body)
            for (b in root.arr("data")?.objects() ?: emptyList()) {
                val id = b.idString("id") ?: b.idString("work_id") ?: continue
                val title = b.str("title") ?: continue
                out.add(
                    LibraryBook(
                        id = id,
                        title = title,
                        author = authorsOf(b),
                        coverUrl = b.str("cover_url"),
                        status = b.str("status")?.let { s -> statusNames.entries.firstOrNull { it.value == s }?.key },
                        // Read on Seekquel is the whole book, whatever its progress last said (24 Dec:
                        // Read with progress_percent still 26).
                        fraction = if (b.str("status") == "read") 1.0 else fractionOf(b),
                        updatedAt = b.str("updated_at")?.let { parseTime(it) } ?: 0L,
                        keys = keysOf(b, "book"),
                        finishedAt = dateOf(b, "finished_at", "finished_on", "date_finished", "finish_date", "read_at", "completed_at"),
                        startedAt = dateOf(b, "started_at", "started_on", "date_started", "start_date"),
                        rating = b.num("rating")?.takeIf { it > 0 },
                        pageCount = b.num("page_count")?.toInt()?.takeIf { it > 0 },
                        mediaKind = b.str("media_kind"),
                        description = b.str("description") ?: b.str("synopsis"),
                    )
                )
            }
            val next = root.obj("meta")?.str("next_cursor")
            cursor = next?.takeIf { it.isNotBlank() && it != cursor }
            pages++
        } while (cursor != null && pages < 30)
        return out
    }

    /**
     * Your whole Seekquel history, through your Seekquel account (the same calls its own app makes):
     * every book with its status, dates, rating and page count; your reviews; every highlight and
     * note in your notebook; and day by day, the pages and minutes of each reading log. Without the
     * account signed in, only what the Reading API shares ([library]).
     */
    fun history(session: Session, progress: (String) -> Unit = {}): List<LibraryBook> {
        if (session.data.str("accountToken") == null) return library(session)
        fun pages(path: String, max: Int = 200): List<JSONObject> {
            val out = ArrayList<JSONObject>()
            var cursor: String? = null
            var n = 0
            do {
                val sep = if (path.contains('?')) "&" else "?"
                val r = account(session, "GET", path + (cursor?.let { "${sep}cursor=${Http.enc(it)}" } ?: ""))
                if (!r.ok) throw ServiceException("Seekquel didn't send $path (${accountError(r) ?: "HTTP ${r.code}"})")
                val root = JSONObject(r.body)
                out += root.arr("data")?.objects() ?: emptyList()
                val next = root.obj("meta")?.str("next_cursor")?.takeIf { root.obj("meta")?.optBoolean("has_more", true) != false }
                cursor = next?.takeIf { it.isNotBlank() && it != cursor }
                n++
            } while (cursor != null && n < max)
            return out
        }
        fun day(v: String?): Long? = v?.takeIf { it.isNotBlank() }?.let { parseTime(it) }

        progress("your library")
        val books = pages("/user-books")
        progress("your reviews")
        val reviews = runCatching { pages("/reviews/mine") }.getOrDefault(emptyList())
            .filter { !it.optBoolean("is_draft", false) }
            .associateBy { it.str("user_book_id") ?: "" }
        progress("your notebook")
        val notes = runCatching { pages("/me/notes", max = 500) }.getOrDefault(emptyList())
            .groupBy { it.str("user_book_id") ?: it.obj("user_book")?.str("id") ?: "" }

        val out = ArrayList<LibraryBook>()
        val read = books.filter { it.str("status") != "want_to_read" }
        var done = 0
        for (b in books) {
            val ubId = b.str("id") ?: continue
            val work = b.obj("work") ?: continue
            val title = work.str("display_title") ?: work.str("title") ?: continue
            val authors = work.optJSONArray("authors")?.let { a ->
                (0 until a.length()).mapNotNull { i -> (a.opt(i) as? JSONObject)?.str("name") ?: (a.opt(i) as? String) }.joinToString(", ")
            }?.ifBlank { null }
            val status = when (b.str("status")) {
                "want_to_read" -> ReadStatus.TO_READ; "reading" -> ReadStatus.READING; "paused", "on_hold" -> ReadStatus.PAUSED
                "read", "finished" -> ReadStatus.FINISHED; "did_not_finish", "dnf" -> ReadStatus.DNF; else -> null
            }
            // Day by day: each read's logs (pages and minutes on each day), for books you've opened.
            val days = HashMap<String, io.github.prithirajn.readync.data.ReadDay>()
            if (status != ReadStatus.TO_READ && status != null) {
                done++
                if (done % 10 == 0) progress("your reading days ($done of ${read.size})")
                runCatching {
                    val sr = account(session, "GET", "/user-books/${Http.enc(ubId)}/sessions")
                    val sessions = if (sr.ok) JSONObject(sr.body).arr("data")?.objects() ?: emptyList() else emptyList()
                    for (sess in sessions) {
                        val sid = sess.str("id") ?: continue
                        var page = 1
                        while (page in 1..40) {
                            val tr = account(session, "GET", "/user-books/${Http.enc(ubId)}/sessions/${Http.enc(sid)}/timeline" + if (page > 1) "?page=$page" else "")
                            if (!tr.ok) break
                            val root = JSONObject(tr.body)
                            for (e in root.arr("data")?.objects() ?: emptyList()) {
                                val log = e.obj("log") ?: continue
                                val d = (log.str("date") ?: e.str("date"))?.take(10) ?: continue
                                val p = log.num("pages_read")?.toInt()?.takeIf { it > 0 }
                                val m = log.num("minutes_read")?.toInt()?.takeIf { it > 0 }
                                if (p == null && m == null) continue
                                val had = days[d]
                                days[d] = io.github.prithirajn.readync.data.ReadDay(
                                    pages = listOfNotNull(had?.pages, p).sum().takeIf { it > 0 },
                                    minutes = listOfNotNull(had?.minutes, m).sum().takeIf { it > 0 },
                                    source = "seekquel",
                                )
                            }
                            page = root.obj("meta")?.num("next_page")?.toInt()?.takeIf { it > page } ?: 0
                        }
                    }
                }
            }
            val rv = reviews[ubId]
            val review = rv?.str("body")?.trim()?.ifEmpty { null }
            val oneLiner = (rv?.str("one_liner") ?: b.str("one_liner"))?.trim()?.ifEmpty { null }
            val quotes = notes[ubId].orEmpty().mapNotNull { n ->
                val text = n.str("body")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val isNote = n.str("type") == "note"
                io.github.prithirajn.readync.data.ImportedQuote(
                    text = text, note = null,
                    createdAt = n.str("created_at")?.let { parseTime(it) },
                    page = n.num("page_number")?.toInt(),
                ).takeIf { !isNote }
            }
            out += LibraryBook(
                id = work.str("id") ?: ubId,
                title = title,
                author = authors,
                coverUrl = b.str("cover_url") ?: work.str("display_cover_url"),
                status = status,
                fraction = b.num("progress_percent")?.let { (it / 100.0).coerceIn(0.0, 1.0) } ?: if (status == ReadStatus.FINISHED) 1.0 else null,
                updatedAt = b.str("updated_at")?.let { parseTime(it) } ?: 0L,
                keys = setOfNotNull(work.str("id")?.let { "work:$it" }, "userbook:$ubId", b.obj("edition")?.str("isbn_13")?.let { "isbn:$it" }),
                finishedAt = day(b.str("finished_at")) ?: rv?.str("reader_finished_at")?.let { parseTime(it) },
                startedAt = day(b.str("started_at")),
                rating = b.num("rating")?.takeIf { it > 0 } ?: rv?.num("overall_rating")?.takeIf { it > 0 },
                pageCount = b.num("page_count")?.toInt()?.takeIf { it > 0 } ?: work.num("page_count")?.toInt()?.takeIf { it > 0 },
                mediaKind = b.str("media_kind"),
                review = review,
                oneLiner = oneLiner,
                days = days,
                quotes = quotes,
            )
        }
        return out
    }

    /**
     * Your books with the sentence you gave each ("one_liner", kept on your copy of the book and on its
     * review), through your Seekquel account: [all] of them, or the ones you touched last.
     */
    fun oneLiners(session: Session, all: Boolean): List<LibraryBook> {
        fun pages(path: String): List<JSONObject> {
            val out = ArrayList<JSONObject>(); var cursor: String? = null; var n = 0
            do {
                val r = account(session, "GET", path + (cursor?.let { (if ('?' in path) "&" else "?") + "cursor=" + Http.enc(it) } ?: ""))
                if (!r.ok) throw ServiceException(accountError(r) ?: "HTTP ${r.code}")
                val root = JSONObject(r.body)
                out += root.arr("data")?.objects() ?: emptyList()
                cursor = root.obj("meta")?.str("next_cursor")?.takeIf { it.isNotBlank() && it != cursor }
            } while (all && cursor != null && ++n < 100)
            return out
        }
        val onReviews = pages("/reviews/mine").filter { !it.optBoolean("is_draft", false) }.mapNotNull { r -> r.str("user_book_id")?.let { it to r.str("one_liner")?.trim()?.ifEmpty { null } } }.toMap()
        return pages("/user-books?sort=last_modified").mapNotNull { b ->
            val id = b.str("id") ?: return@mapNotNull null
            val work = b.obj("work") ?: return@mapNotNull null
            val line = b.str("one_liner")?.trim()?.ifEmpty { null } ?: onReviews[id]
            // Nothing said about it either way: left as it is here.
            if (line == null && !b.has("one_liner") && id !in onReviews) return@mapNotNull null
            LibraryBook(id = work.str("id") ?: id, title = work.str("display_title") ?: work.str("title") ?: return@mapNotNull null,
                author = work.optJSONArray("authors")?.let { a -> (0 until a.length()).mapNotNull { i -> (a.opt(i) as? JSONObject)?.str("name") ?: (a.opt(i) as? String) }.joinToString(", ") }?.ifBlank { null },
                coverUrl = null, status = null, fraction = null, updatedAt = 0L, keys = setOfNotNull(work.str("id")?.let { "work:$it" }, "userbook:$id"), oneLiner = line)
        }
    }

    /**
     * The ids Seekquel uses for a book, tagged by kind so different id spaces can't collide.
     * [ownKind] is what a bare "id" means in this object.
     */
    private fun keysOf(o: JSONObject, ownKind: String): Set<String> {
        val out = HashSet<String>()
        o.idString("id")?.let { out.add("$ownKind:$it") }
        o.idString("book_id")?.let { out.add("book:$it") }
        o.idString("work_id")?.let { out.add("work:$it") }
        o.idString("private_book_id")?.let { out.add("private:$it") }
        o.idString("edition_id")?.let { out.add("edition:$it") }
        return out
    }

    /** seekquel.app/work/<its work>, or /private-book/<id> for a book only you have there. */
    override fun bookPageUrl(session: Session, link: Link): String? = behind(session, link)?.url

    override fun behind(session: Session, link: Link): Behind? {
        val r = send(session, "GET", "/documents/${Http.enc(link.document)}")
        // Not there at all yet: no book either.
        if (r.code == 404) return Behind(Behind.Kind.NONE)
        if (!r.ok) return null
        val b = behindOf(r.body) ?: return null
        // A private book whose id isn't given: found by its name, with your account signed in.
        if (b.kind != Behind.Kind.PRIVATE || b.url != null || session.data.str("accountToken") == null) return b
        val id = link.title?.let { t -> runCatching { findPrivateBook(session, t) }.getOrNull() } ?: return b
        return b.copy(url = "https://seekquel.app/private-book/$id")
    }

    /**
     * What a document's own record says stands behind it. Seekquel keeps progress for a file it has no
     * book for too (30 Dec: a Bengali novel at 7%, with no page to open): its record then has no "book".
     */
    internal fun behindOf(body: String): Behind? {
        val o = runCatching { JSONObject(body) }.getOrNull()?.let { it.obj("data") ?: it } ?: return null
        val book = o.obj("book")
        (o.idString("work_id") ?: book?.idString("work_id"))?.let { return Behind(Behind.Kind.CATALOGUE, "https://seekquel.app/work/$it") }
        (o.idString("private_book_id") ?: book?.idString("private_book_id"))?.let { return Behind(Behind.Kind.PRIVATE, "https://seekquel.app/private-book/$it") }
        if (o.str("match_status")?.contains("private", true) == true) return Behind(Behind.Kind.PRIVATE)
        // A book without either id: there's one, but not which kind.
        return if (book != null && book.length() > 0) null else Behind(Behind.Kind.NONE)
    }

    override fun libraryKeys(session: Session, link: Link): Set<String> {
        val r = send(session, "GET", "/documents/${Http.enc(link.document)}")
        if (!r.ok) return emptySet()
        val o = runCatching { JSONObject(r.body) }.getOrNull()?.let { it.obj("data") ?: it } ?: return emptySet()
        val keys = HashSet<String>()
        // The document's own id is ours (CrossPoint's hash), so only the book's ids count.
        o.obj("book")?.let { keys.addAll(keysOf(it, "book")) }
        o.idString("book_id")?.let { keys.add("book:$it") }
        o.idString("work_id")?.let { keys.add("work:$it") }
        o.idString("private_book_id")?.let { keys.add("private:$it") }
        o.idString("edition_id")?.let { keys.add("edition:$it") }
        return keys
    }

    /** `authors` arrives as a string, a list of names, or a list of {name}. */
    private fun authorsOf(b: JSONObject): String? {
        val list = b.optJSONArray("authors")
            ?: return (b.opt("authors") as? String)?.takeIf { it.isNotBlank() }
        val names = (0 until list.length()).mapNotNull { i ->
            when (val v = list.opt(i)) {
                is String -> v
                is JSONObject -> v.str("name")
                else -> null
            }?.takeIf { it.isNotBlank() }
        }
        return names.joinToString(", ").ifEmpty { null }
    }

    /** `progress_percent` is 0–100; falls back to current page over page count. */
    private fun fractionOf(b: JSONObject): Double? {
        b.num("progress_percent")?.let { return (it / 100.0).coerceIn(0.0, 1.0) }
        val page = b.num("current_page")
        val total = b.num("page_count")
        if (page != null && total != null && total > 0) return (page / total).coerceIn(0.0, 1.0)
        return null
    }

    /**
     * A time Seekquel sends: a full timestamp ("2024-02-10T18:20:00Z"), or a plain day
     * ("2024-02-10", how reading dates usually come), read as noon that day here so it stays that day.
     */
    internal fun parseTime(s: String): Long? {
        val t = s.trim()
        return runCatching { java.time.OffsetDateTime.parse(t).toEpochSecond() }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(t.removeSuffix("Z")).toEpochSecond(java.time.ZoneOffset.UTC) }.getOrNull()
            ?: runCatching { java.time.LocalDate.parse(t.take(10)).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond() }.getOrNull()
            ?: t.toLongOrNull()?.let { if (it > 100_000_000_000L) it / 1000 else it }?.takeIf { it > 0 }
    }

    /** The first of [keys] that holds a time: at the top, or in a "dates" / "read" / "reading" object inside. */
    private fun dateOf(b: JSONObject, vararg keys: String): Long? {
        val places = listOfNotNull(b, b.obj("dates"), b.obj("read"), b.obj("reading"), b.obj("latest_read"), b.optJSONArray("reads")?.optJSONObject(0))
        for (o in places) for (k in keys) {
            val v = o.opt(k) ?: continue
            if (v == JSONObject.NULL) continue
            parseTime(v.toString())?.let { return it }
        }
        return null
    }

    override fun state(session: Session, link: Link): RemoteState {
        val r = send(session, "GET", "/documents/${Http.enc(link.document)}")
        // Not created yet: the first progress push creates it.
        if (r.code == 404) return RemoteState(null, null)
        if (!r.ok) throw ServiceException("Seekquel answered ${errorText(r)}")
        val o = JSONObject(r.body).let { it.obj("data") ?: it }
        val pct = o.num("percentage")?.let { Math.round(it * 100).toInt() }
        // The book under the document carries Seekquel's status (25 Dec diagnostics: read, did_not_finish);
        // without it, Reading unless we've marked it otherwise.
        val status = when (o.obj("book")?.optString("status")?.lowercase()) {
            "read", "finished", "completed" -> ReadStatus.FINISHED
            "did_not_finish", "dnf", "abandoned" -> ReadStatus.DNF
            "want_to_read", "to_read" -> ReadStatus.TO_READ
            "reading", "currently_reading" -> ReadStatus.READING
            else -> null
        } ?: link.lastStatus?.takeIf { it != ReadStatus.READING } ?: ReadStatus.READING
        return RemoteState(status, pct)
    }

    // Seekquel's own record of the book (20 Dec: it showed 11% after 31% was sent and accepted).
    override fun diagnose(session: Session, link: Link): String {
        fun pick(o: JSONObject?, keys: List<String>) = keys.mapNotNull { k -> o?.opt(k)?.takeIf { it != JSONObject.NULL && it !is JSONObject && it !is org.json.JSONArray }?.let { "$k=${it.toString().take(40)}" } }
        val doc = send(session, "GET", "/documents/${Http.enc(link.document)}")
        val d = jsonOrNull(doc.body)?.let { it.obj("data") ?: it }
        val prog = runCatching { send(session, "GET", "/progress?document=${Http.enc(link.document)}") }.getOrNull()
        val p = prog?.body?.let { jsonOrNull(it) }?.let { it.obj("data") ?: it }
        val docKeys = listOf("percentage", "progress", "device", "updated_at", "timestamp", "chapter", "status", "matched", "match_status", "work_id", "private_book_id")
        val bookKeys = listOf("id", "work_id", "private_book_id", "current_page", "page_count", "progress_percent", "percentage", "status", "updated_at")
        return "document HTTP ${doc.code}: " + pick(d, docKeys).joinToString(" ") +
            " · book: " + pick(d?.obj("book"), bookKeys).joinToString(" ") +
            " · GET /progress HTTP ${prog?.code ?: "-"}: " + pick(p, docKeys).joinToString(" ") +
            " · other keys: " + (d?.keys()?.asSequence()?.toList()?.joinToString(",")?.take(200) ?: "-")
    }

    private fun putProgress(session: Session, document: String, title: String?, author: String?, fraction: Double, extra: JSONObject? = null) {
        val body = JSONObject()
            .put("document", document)
            .put("progress", "%.4f".format(Locale.US, fraction))
            .put("percentage", fraction.coerceIn(0.0, 1.0))
            .put("device", APP)
        val meta = JSONObject()
        title?.let { meta.put("title", it) }
        author?.let { meta.put("authors", it) }
        // More of the book's details (adding a book): they ride in the same metadata block.
        extra?.let { e -> for (k in e.keys()) meta.put(k, e.get(k)) }
        if (meta.length() > 0) body.put("metadata", meta)
        val r = send(session, "PUT", "/progress", body)
        if (!r.ok) throw ServiceException("Seekquel didn't accept the progress (${errorText(r)})")
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        putProgress(session, link.document, link.title, link.author, percent.coerceIn(0, 100) / 100.0)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val name = statusNames[status] ?: return
        if (status == ReadStatus.READING) {
            // Reading is what a progress push says already; creating the document is enough.
            return
        }
        if (status == ReadStatus.FINISHED) putProgress(session, link.document, link.title, link.author, 1.0)
        var r = send(session, "PUT", "/documents/${Http.enc(link.document)}/status", JSONObject().put("status", name))
        if (r.code == 404) {
            putProgress(session, link.document, link.title, link.author, 0.0)
            r = send(session, "PUT", "/documents/${Http.enc(link.document)}/status", JSONObject().put("status", name))
        }
        if (notLinked(r)) throw SkipException(NOT_LINKED_NOTE)
        if (!r.ok) throw ServiceException("Seekquel didn't accept ${status.label} (${errorText(r)})")
    }

    /**
     * POST /sessions: time read on each day ([days]: the day's running total for the book, split
     * into hours that add up to it). False while Seekquel hasn't matched the book (409) or has no
     * such document yet (404).
     */
    fun sendReadingTime(session: Session, document: String, days: List<io.github.prithirajn.readync.sync.ReadingTime.Day>, pageCount: Int? = null): Boolean {
        // The book's print page count first (15 Dec): Seekquel turns the pages we send into its book's
        // pages with the file's page count, and showed none when it didn't have one.
        if (pageCount != null && sentPageCount[document] != pageCount) {
            val r = runCatching { send(session, "PUT", "/documents/${Http.enc(document)}/metadata", JSONObject().put("page_count", pageCount)) }.getOrNull()
            if (r?.ok == true) sentPageCount[document] = pageCount
        }
        for (chunk in days.chunked(400)) {
            val list = JSONArray()
            for (d in chunk) {
                val hours = JSONObject()
                d.hours.forEach { (h, secs) -> hours.put(h.toString(), secs) }
                val day = JSONObject().put("date", d.date).put("seconds", d.seconds).put("hours", hours)
                // The day's pages where we know the print count; else the share of the book. Not both:
                // Seekquel takes the share when both come, and that gave no pages for a book it has no count for.
                val pages = d.pages(pageCount)
                if (pages != null) day.put("pages", pages)
                else d.fraction?.let { day.put("fraction", Math.round(it * 10_000) / 10_000.0) }
                // The chapter reached that day, counted from 1 (15 Dec).
                if (d.chapter > 0) day.put("chapter", d.chapter)
                list.put(day)
            }
            val r = send(session, "POST", "/sessions", JSONObject().put("document", document).put("days", list))
            if (notLinked(r) || r.code == 404) return false
            if (!r.ok) throw ServiceException("Seekquel didn't take the reading time (${errorText(r)})")
        }
        return true
    }

    /** The page count last sent per document (this run of the app). */
    private val sentPageCount = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Seekquel keys highlights by our external_id, so sending again replaces the entry. */
    override val updatesHighlights = true
    override val oneEntryPerHighlight = true

    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        postHighlights(session, link, percent, listOf(clip))
        return "tracker-sync:${clip.id}"
    }

    override fun postHighlights(session: Session, link: Link, percent: Int, entries: List<Clipping>) {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        // The book's page count, where Seekquel has one, so each highlight gets its exact page.
        val total = if (entries.any { it.page == null && it.percent != null }) runCatching {
            val r = send(session, "GET", "/documents/${Http.enc(link.document)}")
            if (!r.ok) null else JSONObject(r.body).let { it.obj("data") ?: it }.let { o -> o.num("page_count") ?: o.obj("book")?.num("page_count") }?.toInt()
        }.getOrNull() else null
        for (chunk in entries.chunked(500)) {
            val list = JSONArray()
            for (c in chunk) {
                val h = JSONObject()
                    // Stable per highlight: a resend updates the entry instead of duplicating it.
                    .put("external_id", "tracker-sync:${c.id}")
                    .put("text", c.text.take(20_000))
                if (c.createdAt > 0) h.put("created_at", iso.format(Date(c.createdAt * 1000)))
                c.note?.takeIf { it.isNotBlank() }?.let { h.put("note", it) }
                c.chapter?.takeIf { it.isNotBlank() }?.let { h.put("chapter", it) }
                // Its place in the book, as a print page.
                c.pageIn(total)?.let { h.put("page", it) }
                list.put(h)
            }
            val r = send(session, "POST", "/highlights", JSONObject().put("document", link.document).put("highlights", list))
            if (notLinked(r) || r.code == 404) throw ServiceException(NOT_LINKED_NOTE)
            if (!r.ok) throw ServiceException("Seekquel didn't accept the highlights (${errorText(r)})")
        }
    }
}
