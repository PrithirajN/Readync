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
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * NeoDB (neodb.social, or another NeoDB server): a fediverse catalog where a book is "marked" on one
 * of four shelves (wishlist, progress, complete, dropped) with optional stars and a short comment.
 * Everything here goes through NeoDB's own API (/api/...), with an access token made on the server's
 * developer page. Your place is kept as a percentage on the mark (/api/me/shelf/item/<uuid>/progress).
 * A mark is written whole each time, so the stars, comment and tags already on it are sent back as
 * they are; nothing is cross-posted to Mastodon from here.
 */
object NeoDBTracker : Tracker {
    override val id = "neodb"
    override val name = "NeoDB"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PER_UPDATE_FLAG
    override val privacyNote = "Only me marks the book as visible to you alone on NeoDB; Everyone makes the mark public. Nothing is cross-posted to Mastodon."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your shelf, place, stars and comment on NeoDB (fediverse)"
    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val titlesReviews = true
    override fun reviewThere(session: Session, link: Link): String = mark(session, uuid(link))?.str("comment_text")?.trim().orEmpty()
    override val takesDates = true
    override val takesStartAlone = false
    override val serverLogin = ServerLogin(
        serverPlaceholder = "neodb.social",
        userLabel = null,
        secretLabel = "Access token",
        help = "Your NeoDB server (neodb.social, or yours) and an access token: open the server's developer page (neodb.social/developer), sign in, and generate a token there.",
        keptNote = "Only the access token is kept (encrypted). You can revoke it on NeoDB any time.",
        defaultServer = "neodb.social",
    )

    private fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link NeoDB again")
    private fun headers(session: Session) = mapOf(
        "Authorization" to "Bearer ${session.data.str("token") ?: throw AuthException("Link NeoDB again")}",
        "Accept" to "application/json", "Content-Type" to "application/json",
    )

    private fun call(session: Session, method: String, path: String, body: JSONObject? = null, missingOk: Boolean = false): HttpResponse {
        val r = Http.request(method, base(session) + path, headers(session), body?.toString(), timeoutMs = 30_000)
        if (missingOk && r.code == 404) return r
        checkAnswer(r, name)
        return r
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server.ifBlank { "neodb.social" })
        val s = Session(JSONObject().put("server", b).put("token", secret.trim().removePrefix("Bearer ").trim()).toString())
        val r = Http.request("GET", "$b/api/me", headers(s), timeoutMs = 30_000)
        if (r.code == 401 || r.code == 403) throw AuthException("NeoDB didn't accept that token")
        if (!r.ok) throw ServiceException("That server answered HTTP ${r.code}; is it a NeoDB server?")
        val me = jsonOrNull(r.body) ?: throw ServiceException("That doesn't look like a NeoDB server")
        val who = me.str("username") ?: me.str("display_name") ?: "NeoDB"
        return SignInResult(s.encode(), "@$who@${b.removePrefix("https://").removePrefix("http://")}")
    }

    override fun bookPageUrl(session: Session, link: Link): String? = link.externalId?.let { "${base(session)}/book/$it" }

    private fun uuid(link: Link) = link.externalId?.takeIf { it.isNotBlank() } ?: throw SkipException("This book isn't matched on NeoDB")

    // ---- finding a book ----

    private fun book(o: JSONObject): RemoteBook? {
        if (o.str("category") != "book") return null
        val uuid = o.str("uuid") ?: return null
        val title = o.str("display_title") ?: o.str("title") ?: return null
        val authors = o.arr("author")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty()
        return RemoteBook(
            id = uuid, title = title, author = authors.take(2).joinToString(", ").ifEmpty { null },
            uuid = o.str("isbn"), coverUrl = o.str("cover_image_url"), pages = o.int("pages"),
            rating = o.num("rating")?.let { it / 2.0 }, ratingsCount = o.int("rating_count"), popularity = o.int("rating_count"),
            year = o.int("pub_year"), format = o.str("binding") ?: o.str("format"),
        )
    }

    private fun searchFor(session: Session, q: String): List<RemoteBook> {
        val r = Http.request("GET", base(session) + "/api/catalog/search?category=book&query=" + Http.enc(q), headers(session), timeoutMs = 30_000)
        if (!r.ok) return emptyList()
        return jsonOrNull(r.body)?.arr("data")?.objects()?.mapNotNull { book(it) }.orEmpty()
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> =
        searchFor(session, listOfNotNull(Matcher0.searchable(title), author?.split(",")?.firstOrNull()?.trim()).joinToString(" "))

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> =
        searchFor(session, isbn.filter { it.isDigit() || it == 'X' || it == 'x' })

    override fun shelfCandidates(session: Session): List<RemoteBook> = listOf("progress", "wishlist").flatMap { shelf ->
        runCatching {
            val r = call(session, "GET", "/api/me/shelf/$shelf?category=book&page=1")
            jsonOrNull(r.body)?.arr("data")?.objects()?.mapNotNull { m -> m.optJSONObject("item")?.let { book(it) } }.orEmpty()
        }.getOrDefault(emptyList())
    }.distinctBy { it.id }

    // ---- the mark ----

    private val shelfOf = mapOf("wishlist" to ReadStatus.TO_READ, "progress" to ReadStatus.READING, "complete" to ReadStatus.FINISHED, "dropped" to ReadStatus.DNF)
    private val shelfFor = shelfOf.entries.associate { (k, v) -> v to k }

    /** The mark on this book, or null when it's on none of your shelves. */
    private fun mark(session: Session, uuid: String): JSONObject? {
        val r = call(session, "GET", "/api/me/shelf/item/${Http.enc(uuid)}", missingOk = true)
        return if (r.code == 404) null else jsonOrNull(r.body)
    }

    /**
     * Writes the mark on [shelf], keeping what's already on it (stars, comment, tags), with the
     * changes in [change]. [at] backdates it (the day you started or finished).
     */
    private fun putMark(session: Session, uuid: String, shelf: String, old: JSONObject?, at: java.time.LocalDate? = null, change: (JSONObject) -> Unit = {}) {
        val body = JSONObject()
            .put("shelf_type", shelf)
            .put("visibility", if (session.visibility == Visibility.PUBLIC) 0 else 2)
            .put("post_to_fediverse", false)
        old?.str("comment_text")?.let { body.put("comment_text", it) }
        old?.int("rating_grade")?.takeIf { it in 1..10 }?.let { body.put("rating_grade", it) }
        body.put("tags", old?.arr("tags") ?: JSONArray())
        at?.let { body.put("created_time", it.atTime(12, 0).atOffset(java.time.ZoneOffset.UTC).toString()) }
        change(body)
        call(session, "POST", "/api/me/shelf/item/${Http.enc(uuid)}", body)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val u = uuid(link)
        val m = mark(session, u) ?: return RemoteState(null, null)
        val status = shelfOf[m.str("shelf_type")]
        val pct = runCatching {
            val p = jsonOrNull(call(session, "GET", "/api/me/shelf/item/${Http.enc(u)}/progress", missingOk = true).body)
            if (p?.str("type") == "percentage") p.str("value")?.trim()?.removeSuffix("%")?.toDoubleOrNull()?.toInt() else null
        }.getOrNull()
        return RemoteState(status, if (status == ReadStatus.FINISHED) 100 else pct)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val u = uuid(link)
        val m = mark(session, u)
        // A finished book isn't reopened from here: reading it again is your call, made there.
        if (m?.str("shelf_type") == "complete") return
        if (m?.str("shelf_type") != "progress") putMark(session, u, "progress", m)
        call(session, "POST", "/api/me/shelf/item/${Http.enc(u)}/progress",
            JSONObject().put("type", "percentage").put("value", percent.coerceIn(0, 100).toString()))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val shelf = shelfFor[status] ?: return
        val u = uuid(link)
        val m = mark(session, u)
        if (m?.str("shelf_type") == shelf) return
        putMark(session, u, shelf, m)
    }

    override fun startReread(session: Session, link: Link) {
        val u = uuid(link)
        putMark(session, u, "progress", mark(session, u), java.time.LocalDate.now())
    }

    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val u = uuid(link)
        val m = mark(session, u) ?: return
        // NeoDB keeps one date on a mark: when it went on its shelf. A finished book's is the day
        // you finished; one you're reading, the day you started.
        when (m.str("shelf_type")) {
            "complete", "dropped" -> finished?.let { putMark(session, u, m.str("shelf_type")!!, m, it) }
            "progress" -> started?.let { putMark(session, u, "progress", m, it) }
        }
    }

    /**
     * Stars go on the mark (NeoDB's grades are 1–10, two to a star). A short review is the mark's
     * comment; a long one (over NeoDB's 500-character comment) is posted as a NeoDB review instead.
     */
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val u = uuid(link)
        val m = mark(session, u)
        val shelf = m?.str("shelf_type") ?: "complete"
        val grade = rating?.takeIf { it > 0 }?.let { Math.round(it * 2).toInt().coerceIn(1, 10) }
        val (title, body) = io.github.prithirajn.readync.util.Markdown.titled(text.orEmpty())
        val words = body.takeIf { it.isNotEmpty() }
        // A comment has no title: the one-liner is its first line.
        val short = words?.let { listOfNotNull(title, it).joinToString("\n\n") }?.takeIf { it.length <= 500 }
        putMark(session, u, shelf, m) { b ->
            grade?.let { b.put("rating_grade", it) }
            short?.let { b.put("comment_text", it) }
        }
        if (words != null && short == null) {
            call(session, "POST", "/api/me/review/item/${Http.enc(u)}", JSONObject()
                .put("visibility", if (session.visibility == Visibility.PUBLIC) 0 else 2)
                .put("title", title ?: "Review of ${link.title ?: "this book"}")
                .put("content", words)
                .put("post_to_fediverse", false))
        }
    }
}
