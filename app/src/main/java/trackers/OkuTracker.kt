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
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Oku (oku.club): a reading log of four shelves (to-read, reading, read, abandoned) plus your own
 * collections, with a yes/no recommendation instead of stars, reviews and highlights. No reading
 * progress: Oku has none. Everything goes through the API its own website uses (oku.club/api/...,
 * read from the site's script on 19 Dec 2026), signed in with your email and password; only the
 * token it gives back is kept.
 *
 *  - POST /api/signin {email, password} -> {token}; requests carry "Authorization: Token <token>".
 *  - POST /api/search/books {query, author, startIndex, maxResults, lang} -> a list of books
 *    (id, slug, title, authors[{name}], isbn13, pageCount, imageLinks.thumbnail).
 *  - Your shelves are collections with a key, from GET /api/users/profile/<username>; a book goes
 *    on one with POST /api/collections/<id>/items {bookId}.
 *  - GET /api/books/<id> (signed in) says which of your collections hold it and your review.
 *  - Finishing with a rating is a vote: POST /api/books/<id>/vote {direction: recommend?, read_date, tags}.
 *  - Reviews: POST /api/books/<id>/reviews {text, contains_spoiler}; PATCH .../reviews/<reviewId>.
 *  - Highlights: POST /api/highlights/book/<id> {text, position, contains_spoiler}; DELETE /api/highlights/<id>.
 */
object OkuTracker : Tracker {
    override val id = "oku"
    override val name = "Oku"
    override val signInKind = SignInKind.PASSWORD
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Oku keeps no reading progress, so nothing is posted as you read. Your shelves, recommendations, reviews and highlights show on Oku as your profile's own visibility says."
    override val betaNote = "Beta: Oku has no public API; this uses the one its website uses, which it can change."
    override val beta = true
    override val readsProgress = false
    override val takesProgress = false
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your shelves, recommendation, review and highlights on Oku"
    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val highlights = HighlightSupport.PUBLIC_POST
    override val highlightsNote = "Added as highlights on the book in Oku, where others reading it can see them."
    override val oneEntryPerHighlight = true
    override val deletesHighlights = true

    private const val BASE = "https://oku.club"

    // ---- requests ----

    private fun token(session: Session) = session.data.str("token") ?: throw AuthException("Link Oku again")

    private fun call(session: Session?, method: String, path: String, body: Any? = null, missingOk: Boolean = false): HttpResponse {
        val h = linkedMapOf("Accept" to "application/json", "Referer" to "$BASE/", "Origin" to BASE)
        session?.let { h["Authorization"] = "Token ${token(it)}" }
        if (body != null) h["Content-Type"] = "application/json"
        val r = Http.request(method, BASE + path, h, body?.toString(), timeoutMs = 30_000)
        if (missingOk && r.code == 404) return r
        if (r.code in 400..499 && r.code != 401 && r.code != 403 && r.code != 429) {
            // A refused request says what it didn't like ({"field": ["..."]}): kept, short, for the log.
            val why = serverReason(r.body) ?: r.body.trim().takeIf { it.startsWith("{") || it.startsWith("[") }?.replace(Regex("\\s+"), " ")?.take(200)
            throw ServiceException("Oku answered HTTP ${r.code}" + (why?.let { ": $it" } ?: ""))
        }
        checkAnswer(r, name)
        return r
    }

    private fun json(r: HttpResponse) = jsonOrNull(r.body) ?: JSONObject()

    // ---- signing in ----

    override fun signInWithPassword(email: String, password: String): SignInResult {
        val r = Http.request("POST", "$BASE/api/signin", mapOf("Content-Type" to "application/json", "Accept" to "application/json", "Referer" to "$BASE/", "Origin" to BASE),
            JSONObject().put("email", email.trim()).put("password", password).toString(), timeoutMs = 30_000)
        val o = jsonOrNull(r.body)
        val token = o?.str("token")
        if (token == null) {
            throw AuthException(when (o?.str("error_code")) {
                "BAD_USER" -> "Oku has no account with that email"
                "BAD_PASSWORD", "BAD_CREDENTIALS", "INVALID_PASSWORD" -> "Oku didn't accept that password"
                null -> if (r.code in 500..599) "Oku is having trouble (HTTP ${r.code}); try again soon" else "Oku didn't sign you in (HTTP ${r.code})"
                else -> "Oku didn't sign you in (${o.str("error_code")})"
            })
        }
        val s = Session(null)
        s.put("token", token)
        val user = findString(o, "username") ?: runCatching { findString(json(call(s, "GET", "/api/users/me")), "username") }.getOrNull()
            ?: throw ServiceException("Oku signed you in but didn't say your username")
        s.put("user", user)
        return SignInResult(s.encode(), "@$user")
    }

    private fun findString(o: JSONObject, key: String, depth: Int = 0): String? {
        o.str(key)?.let { return it }
        if (depth > 2) return null
        for (k in o.keys()) (o.opt(k) as? JSONObject)?.let { inner -> findString(inner, key, depth + 1)?.let { return it } }
        return null
    }

    private fun user(session: Session) = session.data.str("user") ?: throw AuthException("Link Oku again")

    override fun bookPageUrl(session: Session, link: Link): String? =
        (link.externalUuid ?: link.externalId)?.let { "$BASE/book/$it" }

    private fun bookId(link: Link) = link.externalId?.trim()?.takeIf { it.isNotEmpty() } ?: throw SkipException("This book isn't matched on Oku")

    // ---- finding a book ----

    private fun bookOf(o: JSONObject): RemoteBook? {
        val id = o.str("id") ?: return null
        val title = o.str("title") ?: return null
        val sub = o.str("subtitle")?.takeIf { it.isNotBlank() }
        val authors = o.optJSONArray("authors")?.objects()?.mapNotNull { it.str("name") }.orEmpty()
        return RemoteBook(
            id = id,
            title = if (sub != null) "$title: $sub" else title,
            author = authors.take(2).joinToString(", ").ifEmpty { null },
            uuid = o.str("slug"),
            coverUrl = o.optJSONObject("imageLinks")?.str("thumbnail") ?: o.str("thumbnail"),
            pages = o.int("pageCount")?.takeIf { it > 0 },
            year = o.str("publishedDate")?.take(4)?.toIntOrNull(),
        )
    }

    private fun searchFor(session: Session, query: String, author: String?): List<RemoteBook> {
        if (query.isBlank()) return emptyList()
        val body = JSONObject().put("query", query).put("startIndex", 0).put("maxResults", 10).put("lang", JSONObject.NULL)
        author?.takeIf { it.isNotBlank() }?.let { body.put("author", it) }
        val r = call(session, "POST", "/api/search/books", body)
        val list = jsonArrayOrNull(r.body) ?: jsonOrNull(r.body)?.let { it.optJSONArray("results") ?: it.optJSONArray("books") ?: it.optJSONArray("items") } ?: JSONArray()
        return list.objects().mapNotNull { bookOf(it) }
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val first = author?.split(",")?.firstOrNull()?.trim()
        val q = Matcher0.searchable(title)
        return searchFor(session, q, first).ifEmpty { searchFor(session, listOfNotNull(q, first).joinToString(" "), null) }
    }

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> =
        searchFor(session, isbn.filter { it.isDigit() || it == 'X' || it == 'x' }, null)

    // ---- your shelves ----

    private val keyOf = mapOf(ReadStatus.TO_READ to "to-read", ReadStatus.READING to "reading", ReadStatus.FINISHED to "read", ReadStatus.DNF to "abandoned")
    private val statusOf = keyOf.entries.associate { (k, v) -> v to k }

    /** Shelf key -> its collection id, from your profile (kept for the session; they don't change). */
    private fun shelves(session: Session): Map<String, String> {
        session.data.optJSONObject("shelves")?.takeIf { it.length() > 0 }?.let { o -> return o.keys().asSequence().associateWith { o.getString(it) } }
        val o = json(call(session, "GET", "/api/users/profile/${Http.enc(user(session))}"))
        val found = HashMap<String, String>()
        for (c in (o.optJSONArray("collections") ?: o.optJSONObject("user")?.optJSONArray("collections") ?: JSONArray()).objects()) {
            val key = c.str("key") ?: continue
            val id = c.opt("id")?.takeIf { it != JSONObject.NULL }?.toString() ?: continue
            if (key in statusOf) found[key] = id
        }
        if (found.isEmpty()) throw ServiceException("Oku didn't list your shelves")
        session.put("shelves", JSONObject(found as Map<*, *>))
        return found
    }

    private class Mine(val shelf: String?, val reviewId: String?, val recommended: Boolean?)

    /** Which of your shelves holds the book, and your review of it. */
    private fun mine(session: Session, id: String): Mine? {
        val r = call(session, "GET", "/api/books/${Http.enc(id)}", missingOk = true)
        if (r.code == 404) return null
        val o = json(r)
        val keys = (o.optJSONArray("collections") ?: JSONArray()).objects().mapNotNull { it.str("key") }
        val shelf = listOf("read", "reading", "abandoned", "to-read").firstOrNull { it in keys }
        val review = o.optJSONObject("yourReview")?.opt("id")?.takeIf { it != JSONObject.NULL }?.toString()
        val rec = if (o.isNull("recommended") || !o.has("recommended")) null else o.optBoolean("recommended")
        return Mine(shelf, review, rec)
    }

    private fun put(session: Session, id: String, key: String) {
        // 19 Dec, tested: a new account lists Read, Reading and Want to read; Abandoned appears
        // only once Oku has made it, so a book you stopped is skipped (not retried) until then.
        val list = shelves(session)[key] ?: run {
            session.put("shelves", JSONObject())
            shelves(session)[key]
        } ?: if (key == "abandoned") throw SkipException("Oku hasn't made your Abandoned shelf yet: abandon one book on Oku once, then it's used")
            else throw ServiceException("Your Oku account has no ${key.replace('-', ' ')} shelf")
        call(session, "POST", "/api/collections/$list/items", JSONObject().put("bookId", id))
    }

    override fun state(session: Session, link: Link): RemoteState {
        val m = mine(session, bookId(link)) ?: return RemoteState(null, null)
        val status = m.shelf?.let { statusOf[it] }
        return RemoteState(status, if (status == ReadStatus.FINISHED) 100 else null)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val key = keyOf[status] ?: return
        val id = bookId(link)
        if (mine(session, id)?.shelf == key) return
        put(session, id, key)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        // Oku keeps no place in a book: starting it is all that goes.
        val id = bookId(link)
        val shelf = mine(session, id)?.shelf
        if (shelf == null || shelf == "to-read") put(session, id, "reading")
    }

    // ---- recommendation and review ----

    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val id = bookId(link)
        val m = mine(session, id)
        // Oku asks "would you recommend it?" rather than for stars: 3.5 and up is a yes.
        rating?.takeIf { it > 0 }?.let { stars ->
            call(session, "POST", "/api/books/${Http.enc(id)}/vote", JSONObject()
                .put("direction", stars >= 3.5).put("read_date", java.time.LocalDate.now().toString()).put("tags", JSONArray()))
        }
        val words = text?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val b = JSONObject().put("text", words).put("contains_spoiler", false)
        val rid = m?.reviewId
        if (rid != null) call(session, "PATCH", "/api/books/${Http.enc(id)}/reviews/${Http.enc(rid)}", b)
        else call(session, "POST", "/api/books/${Http.enc(id)}/reviews", b)
    }

    // ---- highlights ----

    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val id = bookId(link)
        val words = buildString {
            append(clip.text.trim())
            clip.note?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n\n").append(it) }
        }
        val b = JSONObject().put("text", words).put("contains_spoiler", clip.spoiler)
            .put("position", clip.page ?: clip.percent?.let { Math.round(it * 100).toInt() } ?: JSONObject.NULL)
        val o = jsonOrNull(call(session, "POST", "/api/highlights/book/${Http.enc(id)}", b).body)
        return o?.opt("id")?.takeIf { it != JSONObject.NULL }?.toString()?.let { "oku:$it" }
    }

    override fun deleteHighlight(session: Session, remoteId: String) {
        val id = remoteId.removePrefix("oku:").takeIf { it.isNotBlank() } ?: return
        call(session, "DELETE", "/api/highlights/${Http.enc(id)}", missingOk = true)
    }
}
