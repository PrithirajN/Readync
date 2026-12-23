package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Popfeed (popfeed.social, and Paperbnd on the same data): book tracking on Bluesky's AT Protocol.
 * Your books are records in your own Bluesky account's repository, so Readync writes them there
 * directly with an app password: each book is a `social.popfeed.feed.listItem` on one of your
 * lists (Want to Read, Currently Reading, Read Books), with `bookProgress` for your place and
 * `startedAt` / `completedAt` for the dates; stars and words are a `social.popfeed.feed.review`.
 * The record shapes follow the lexicons Popfeed publishes on its own account (checked 19 Dec 2026)
 * and what Popfeed's app writes. Popfeed knows books by ISBN, so matching finds editions (and
 * their ISBNs) on Open Library, and books already on your lists first.
 * Everything in an AT Protocol repository is public, so there is no "Only me" here.
 */
object PopfeedTracker : Tracker {
    override val id = "popfeed"
    override val name = "Popfeed"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.SKIP_PROGRESS
    override val privacyNote = "Popfeed keeps your books in your Bluesky account, where everything is public. Only me sends your shelf changes but not your place in each book."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = "Your lists, place, dates and review on Popfeed (Bluesky)"
    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val takesDates = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "bsky.social",
        serverLabel = "Account host",
        userLabel = "Handle",
        secretLabel = "App password",
        help = "Your Bluesky handle (you.bsky.social, or your own domain) and an app password made in Bluesky under Settings › Privacy and security › App passwords. Leave the host as bsky.social unless your account lives on your own server.",
        keptNote = "The app password and the sign-in Bluesky gives are kept (encrypted), so the sign-in can be renewed. You can revoke the app password in Bluesky any time.",
        defaultServer = "bsky.social",
    )

    private const val ITEM = "social.popfeed.feed.listItem"
    private const val LIST = "social.popfeed.feed.list"
    private const val REVIEW = "social.popfeed.feed.review"
    private const val OL = "https://openlibrary.org"

    private val listTypeOf = mapOf(ReadStatus.TO_READ to "to_read_books", ReadStatus.READING to "currently_reading_books", ReadStatus.FINISHED to "read_books")
    private val statusOfList = listTypeOf.entries.associate { (k, v) -> v to k }
    private val listName = mapOf("to_read_books" to "Want to Read", "currently_reading_books" to "Currently Reading", "read_books" to "Read Books")

    // ---- signing in (com.atproto.server.*) ----

    private fun now() = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString()

    private fun json(body: String) = jsonOrNull(body) ?: JSONObject()

    /** Your repository's own server, from the sign-in's DID document (an entryway like bsky.social hands it over). */
    private fun pdsOf(session: JSONObject, fallback: String): String =
        session.optJSONObject("didDoc")?.arr("service")?.objects()
            ?.firstOrNull { it.str("id")?.endsWith("#atproto_pds") == true }?.str("serviceEndpoint")?.trimEnd('/') ?: fallback

    private fun create(host: String, handle: String, password: String): JSONObject {
        val r = Http.request("POST", "$host/xrpc/com.atproto.server.createSession", mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
            JSONObject().put("identifier", handle).put("password", password).toString(), timeoutMs = 30_000)
        if (r.code == 401 || (r.code == 400 && r.body.contains("AuthenticationRequired"))) throw AuthException("Bluesky didn't accept that handle and app password")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("Bluesky is busy; will try again", io.github.prithirajn.readync.net.BusyException.retryAfter(r))
        if (!r.ok) throw ServiceException("That host answered HTTP ${r.code}" + (serverReason(r.body)?.let { ": $it" } ?: ""))
        return json(r.body)
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val host = serverBase(server.ifBlank { "bsky.social" })
        val handle = user.trim().removePrefix("@")
        if (handle.isEmpty()) throw ServiceException("Type your Bluesky handle")
        val s = create(host, handle, secret.trim())
        val did = s.str("did") ?: throw ServiceException("Bluesky signed you in but didn't say who you are")
        val session = Session(JSONObject()
            .put("host", host).put("pds", pdsOf(s, host)).put("handle", s.str("handle") ?: handle).put("did", did)
            .put("appPassword", secret.trim()).put("access", s.str("accessJwt")).put("refresh", s.str("refreshJwt")).toString())
        return SignInResult(session.encode(), "@${s.str("handle") ?: handle}")
    }

    private fun renew(session: Session) {
        val pds = session.data.str("pds") ?: throw AuthException("Link Popfeed again")
        val refresh = session.data.str("refresh")
        val r = refresh?.let { Http.request("POST", "$pds/xrpc/com.atproto.server.refreshSession", mapOf("Authorization" to "Bearer $it", "Accept" to "application/json"), timeoutMs = 30_000) }
        val s = if (r != null && r.ok) json(r.body) else {
            val pw = session.data.str("appPassword") ?: throw AuthException("Link Popfeed again")
            create(session.data.str("host") ?: "https://bsky.social", session.data.str("handle") ?: session.data.str("did")!!, pw)
        }
        session.put("access", s.str("accessJwt")); session.put("refresh", s.str("refreshJwt"))
        pdsOf(s, "").takeIf { it.isNotEmpty() }?.let { session.put("pds", it) }
    }

    private fun expired(r: HttpResponse) = r.code == 401 || (r.code == 400 && (r.body.contains("ExpiredToken") || r.body.contains("InvalidToken")))

    private fun xrpc(session: Session, method: String, nsid: String, query: String = "", body: JSONObject? = null, missingOk: Boolean = false): HttpResponse {
        fun send(): HttpResponse {
            val pds = session.data.str("pds") ?: throw AuthException("Link Popfeed again")
            val h = linkedMapOf("Accept" to "application/json", "Authorization" to "Bearer ${session.data.str("access") ?: ""}")
            if (body != null) h["Content-Type"] = "application/json"
            return Http.request(method, "$pds/xrpc/$nsid" + (if (query.isNotEmpty()) "?$query" else ""), h, body?.toString(), timeoutMs = 30_000)
        }
        var r = send()
        if (expired(r)) { renew(session); r = send() }
        if (missingOk && r.code == 400 && r.body.contains("RecordNotFound")) return r
        checkAnswer(r, name)
        return r
    }

    private fun did(session: Session) = session.data.str("did") ?: throw AuthException("Link Popfeed again")

    // ---- your records ----

    private class Rec(val rkey: String, val value: JSONObject)

    private fun listAll(session: Session, collection: String): List<Rec> {
        val out = ArrayList<Rec>()
        var cursor: String? = null
        repeat(20) {
            val q = "repo=${Http.enc(did(session))}&collection=$collection&limit=100" + (cursor?.let { "&cursor=${Http.enc(it)}" } ?: "")
            val o = json(xrpc(session, "GET", "com.atproto.repo.listRecords", q).body)
            o.arr("records")?.objects()?.forEach { r ->
                val key = r.str("uri")?.substringAfterLast('/') ?: return@forEach
                r.optJSONObject("value")?.let { out += Rec(key, it) }
            }
            cursor = o.str("cursor") ?: return out
        }
        return out
    }

    /** Your books, kept a couple of minutes (one sync asks about each book). */
    private val cache = ConcurrentHashMap<String, Pair<Long, List<Rec>>>()

    private fun books(session: Session): List<Rec> {
        val d = did(session)
        cache[d]?.takeIf { System.currentTimeMillis() - it.first < 120_000 }?.let { return it.second }
        val all = listAll(session, ITEM).filter { it.value.str("creativeWorkType") == "book" }
        cache[d] = System.currentTimeMillis() to all
        return all
    }

    private fun forget(session: Session) { cache.remove(did(session)) }

    private fun keyOf(v: JSONObject): String? = v.obj("identifiers")?.let { it.str("isbn13") ?: it.str("isbn10") }

    private fun asBook(r: Rec): RemoteBook = RemoteBook(
        id = keyOf(r.value) ?: "rkey:${r.rkey}", title = r.value.str("title") ?: "Untitled",
        author = r.value.str("mainCredit"), uuid = keyOf(r.value), coverUrl = r.value.str("posterUrl"),
        pages = r.value.obj("bookProgress")?.int("totalPages"),
    )

    private fun mine(session: Session, link: Link): Rec? {
        val id = link.externalId ?: throw SkipException("This book isn't matched on Popfeed")
        val all = books(session)
        if (id.startsWith("rkey:")) return all.firstOrNull { it.rkey == id.removePrefix("rkey:") }
        val digits = id.filter { it.isDigit() || it == 'X' }
        return all.firstOrNull { r -> r.value.obj("identifiers")?.let { it.str("isbn13") == digits || it.str("isbn10") == digits } == true }
    }

    /** Your list of this kind (made the way Popfeed's app makes it when you have none yet). */
    private fun listUri(session: Session, type: String): String {
        listAll(session, LIST).firstOrNull { it.value.str("listType") == type }?.let { return "at://${did(session)}/$LIST/${it.rkey}" }
        val made = json(xrpc(session, "POST", "com.atproto.repo.createRecord", body = JSONObject()
            .put("repo", did(session)).put("collection", LIST)
            .put("record", JSONObject().put("\$type", LIST).put("name", listName[type] ?: type).put("listType", type)
                .put("ordered", false).put("createdAt", now()))).body)
        return made.str("uri") ?: throw ServiceException("Popfeed's list wasn't made")
    }

    private fun put(session: Session, rkey: String, value: JSONObject) {
        xrpc(session, "POST", "com.atproto.repo.putRecord", body = JSONObject()
            .put("repo", did(session)).put("collection", ITEM).put("rkey", rkey).put("record", value))
        forget(session)
    }

    /** A new book on the list for [status], from what the match knows (Popfeed fills in the rest by ISBN). */
    private fun add(session: Session, link: Link, status: ReadStatus): Rec {
        val id = link.externalId?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 }
            ?: throw SkipException("This book needs an ISBN to go on Popfeed; pick its match again")
        val type = listTypeOf[status] ?: listTypeOf.getValue(ReadStatus.READING)
        val v = JSONObject().put("\$type", ITEM)
            .put("creativeWorkType", "book")
            .put("identifiers", JSONObject().put(if (id.length == 13) "isbn13" else "isbn10", id))
            .put("addedAt", now())
            .put("listUri", listUri(session, type)).put("listType", type)
            .put("posterUrl", "https://covers.openlibrary.org/b/isbn/$id-L.jpg")
        link.title?.let { v.put("title", it) }
        link.author?.let { v.put("mainCredit", it); v.put("mainCreditRole", "author") }
        if (status == ReadStatus.READING) v.put("startedAt", now())
        if (status == ReadStatus.FINISHED) v.put("completedAt", now())
        val made = json(xrpc(session, "POST", "com.atproto.repo.createRecord", body = JSONObject()
            .put("repo", did(session)).put("collection", ITEM).put("record", v)).body)
        forget(session)
        return Rec(made.str("uri")?.substringAfterLast('/') ?: throw ServiceException("Popfeed's book wasn't saved"), v)
    }

    private fun moveTo(session: Session, r: Rec, status: ReadStatus) {
        val type = listTypeOf[status] ?: return
        val v = JSONObject(r.value.toString())
        v.put("listUri", listUri(session, type)).put("listType", type)
        when (status) {
            ReadStatus.READING -> if (!v.has("startedAt")) v.put("startedAt", now())
            ReadStatus.FINISHED -> {
                if (!v.has("completedAt")) v.put("completedAt", now())
                v.put("bookProgress", (v.optJSONObject("bookProgress") ?: JSONObject()).put("status", "completed").put("percent", 100).put("updatedAt", now()))
            }
            else -> {}
        }
        put(session, r.rkey, v)
    }

    // ---- finding a book ----

    private fun openLibrary(q: String): List<RemoteBook> {
        val r = Http.request("GET", "$OL/search.json?$q&fields=title,author_name,cover_i,first_publish_year,number_of_pages_median,ratings_count,isbn&limit=10",
            mapOf("Accept" to "application/json"), timeoutMs = 30_000)
        if (!r.ok) return emptyList()
        return jsonOrNull(r.body)?.arr("docs")?.objects()?.mapNotNull { d ->
            val isbns = d.arr("isbn")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            val isbn = isbns.firstOrNull { it.length == 13 && it.startsWith("978") } ?: isbns.firstOrNull { it.length == 13 } ?: isbns.firstOrNull { it.length == 10 } ?: return@mapNotNull null
            RemoteBook(
                id = isbn, title = d.str("title") ?: return@mapNotNull null,
                author = d.arr("author_name")?.let { a -> (0 until a.length()).take(2).joinToString(", ") { a.optString(it) } },
                uuid = isbn, coverUrl = d.int("cover_i")?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" },
                pages = d.int("number_of_pages_median"), year = d.int("first_publish_year"), popularity = d.int("ratings_count"),
            )
        }.orEmpty()
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val shelved = runCatching { likely(books(session).map { asBook(it) }, title) }.getOrDefault(emptyList())
        val q = "title=" + Http.enc(Matcher0.searchable(title)) + (author?.takeIf { it.isNotBlank() }?.let { "&author=" + Http.enc(it.split(",")[0].trim()) } ?: "")
        return (shelved + openLibrary(q)).distinctBy { it.id }
    }

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> {
        val digits = isbn.filter { it.isDigit() || it == 'X' }
        return openLibrary("isbn=" + Http.enc(digits)).map { it.copy(id = digits, uuid = digits) }.take(1)
    }

    override fun shelfCandidates(session: Session): List<RemoteBook> =
        books(session).filter { it.value.str("listType") in setOf("currently_reading_books", "to_read_books") }.map { asBook(it) }

    // ---- shelf, place, dates ----

    override fun state(session: Session, link: Link): RemoteState {
        val r = mine(session, link) ?: return RemoteState(null, null)
        val status = statusOfList[r.value.str("listType")]
        val pct = r.value.obj("bookProgress")?.int("percent")
        return RemoteState(status, if (status == ReadStatus.FINISHED) 100 else pct)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        var r = mine(session, link) ?: add(session, link, ReadStatus.READING)
        // A finished book isn't reopened from here: reading it again is your call, made there.
        if (r.value.str("listType") == "read_books") return
        if (r.value.str("listType") != "currently_reading_books") {
            moveTo(session, r, ReadStatus.READING)
            r = mine(session, link) ?: return
        }
        val v = JSONObject(r.value.toString())
        val bp = (v.optJSONObject("bookProgress") ?: JSONObject())
            .put("status", "in_progress").put("percent", percent.coerceIn(0, 100)).put("updatedAt", now())
        bp.optInt("totalPages", 0).takeIf { it > 0 }?.let { bp.put("currentPage", Math.round(it * percent / 100.0).toInt()) }
        put(session, r.rkey, v.put("bookProgress", bp))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status !in statuses) return
        val r = mine(session, link)
        if (r == null) { add(session, link, status); return }
        if (r.value.str("listType") == listTypeOf[status]) return
        moveTo(session, r, status)
    }

    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val r = mine(session, link) ?: return
        fun at(d: java.time.LocalDate) = d.atTime(12, 0).atOffset(java.time.ZoneOffset.UTC).toInstant().toString()
        val v = JSONObject(r.value.toString())
        started?.let { v.put("startedAt", at(it)) }
        finished?.let { v.put("completedAt", at(it)) }
        if (started != null || finished != null) put(session, r.rkey, v)
    }

    // ---- stars and words: a Popfeed review ----

    /**
     * One review per book from here: found again by the book's ISBN and edited, never doubled.
     * Popfeed's ratings are 0–10, two to a star.
     */
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val book = mine(session, link)
        val ids = book?.value?.obj("identifiers") ?: link.externalId?.filter { it.isDigit() || it == 'X' }?.let {
            JSONObject().put(if (it.length == 13) "isbn13" else "isbn10", it)
        } ?: throw SkipException("This book isn't matched on Popfeed")
        val grade = rating?.takeIf { it > 0 }?.let { Math.round(it * 2).toInt().coerceIn(0, 10) }
        val words = text?.trim()?.takeIf { it.isNotEmpty() }
        if (grade == null && words == null) return
        val key = ids.str("isbn13") ?: ids.str("isbn10")
        val old = listAll(session, REVIEW).firstOrNull { r ->
            r.value.str("creativeWorkType") == "book" && r.value.obj("identifiers")?.let { (it.str("isbn13") ?: it.str("isbn10")) == key } == true
        }
        val v = old?.let { JSONObject(it.value.toString()) } ?: JSONObject().put("\$type", REVIEW).put("createdAt", now())
        v.put("creativeWorkType", "book").put("identifiers", ids)
        (book?.value?.str("title") ?: link.title)?.let { v.put("title", it) }
        (book?.value?.str("mainCredit") ?: link.author)?.let { v.put("mainCredit", it); v.put("mainCreditRole", "author") }
        book?.value?.str("posterUrl")?.let { v.put("posterUrl", it) }
        v.put("rating", grade ?: v.optInt("rating", 0))
        words?.let { v.put("text", it) }
        if (old != null) {
            xrpc(session, "POST", "com.atproto.repo.putRecord", body = JSONObject()
                .put("repo", did(session)).put("collection", REVIEW).put("rkey", old.rkey).put("record", v))
        } else {
            xrpc(session, "POST", "com.atproto.repo.createRecord", body = JSONObject()
                .put("repo", did(session)).put("collection", REVIEW).put("record", v))
        }
    }
}
