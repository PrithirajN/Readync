package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.NetworkException
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Understory (understory-app.com): a social reading tracker that plants trees, phone apps only, with
 * no public API. This talks to the server its own app uses, as read from the app (Understory 1.11.0,
 * 19 Dec 2026): a Django REST API with "Authorization: Token <token>", the app's URLs built as the
 * base plus "/path/" (so a double slash, kept as the app sends it).
 *  - Sign-in has no password: /email_token/ emails a code, /authenticate_email/ trades it for a token.
 *  - Books are known by ISBN; your shelves are lists with a list_type (want_to_read,
 *    currently_reading, finished_reading, dnf, paused); /book/<isbn>/booklist-membership/ says which a book is on.
 *  - Adding is POST /booklistentries/ {booklist_id, isbn}; moving is PATCH /booklistentry/<id>/move/;
 *    starting and finishing are /start_reading/ and /finished_reading/ (finishing is what grows the
 *    garden's seeds); dates, stars and the review are PATCH /booklistentry/<id>/.
 *  - Your place is logged the way the app logs it: a day's reading entry from one page to the next
 *    (/readingentries/), read back from /booklistentry/<id>/progress_page/.
 */
object UnderstoryTracker : Tracker {
    override val id = "understory"
    override val name = "Understory"
    override val signInKind = SignInKind.EMAIL_CODE
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your shelves, places and reviews go to your Understory account as the app would; who sees them is set in Understory."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your shelves, pages read, dates and review on Understory (the tree-planting tracker)"
    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val takesDates = true
    override val beta = true
    override val betaNote = "Beta: Understory has no public API; this uses the one its app uses, which it can change."

    /** The app's own server; kept in the session too, as its name carries a date and may move on. */
    private const val API = "https://api-y2026m05.understory-app.com/"

    private fun base(session: Session?) = (session?.data?.str("api") ?: API).trimEnd('/') + "/"
    private fun url(session: Session?, path: String) = base(session) + path

    private fun json(body: String) = jsonOrNull(body) ?: JSONObject()

    private fun send(session: Session?, method: String, path: String, body: JSONObject? = null, missingOk: Boolean = false): HttpResponse {
        val h = linkedMapOf("Accept" to "application/json")
        session?.data?.str("token")?.let { h["Authorization"] = "Token $it" }
        if (body != null) h["Content-Type"] = "application/json"
        val r = Http.request(method, url(session, path), h, body?.toString(), timeoutMs = 30_000)
        if (r.code == 401 || r.code == 403 && session != null && r.body.contains("credentials", true)) throw AuthException("Understory signed you out; link it again")
        if (missingOk && r.code == 404) return r
        if (!r.ok) {
            // A refused request says which field it didn't like ({"isbn": ["..."]}): kept, short, for the log.
            val why = serverReason(r.body) ?: r.body.trim().takeIf { r.code in 400..499 && it.startsWith("{") }?.replace(Regex("\\s+"), " ")?.take(200)
            throw ServiceException("Understory answered HTTP ${r.code}" + (why?.let { ": $it" } ?: ""))
        }
        return r
    }

    // ---- signing in: an emailed code ----

    override fun requestSignInCode(email: String) {
        val r = send(null, "POST", "/email_token/", JSONObject().put("email", email.trim()).put("current_user_id", JSONObject.NULL))
        val o = json(r.body)
        if (o.has("success") && !o.optBoolean("success", true)) throw ServiceException(o.str("message") ?: "Understory didn't send a code")
    }

    override fun signInWithCode(email: String, code: String): SignInResult {
        val r = Http.request("POST", url(null, "/authenticate_email/"), mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
            JSONObject().put("email", email.trim()).put("token", code.trim()).put("current_user_id", JSONObject.NULL).toString(), timeoutMs = 30_000)
        if (r.code in 400..499) throw AuthException("Understory didn't accept that code" + (serverReason(r.body)?.let { ": $it" } ?: ""))
        if (!r.ok) throw ServiceException("Understory answered HTTP ${r.code}")
        val o = json(r.body)
        val token = findString(o, setOf("token", "auth_token", "key")) ?: throw ServiceException("Understory signed you in but sent no token")
        val user = findString(o, setOf("user_id")) ?: o.opt("id")?.takeIf { it !is JSONObject && it != JSONObject.NULL }?.toString() ?: o.optJSONObject("user")?.let { it.str("id") ?: it.opt("id")?.toString() }
            ?: throw ServiceException("Understory signed you in but didn't say who you are")
        val who = findString(o, setOf("username")) ?: email.trim()
        val session = Session(JSONObject().put("token", token).put("user", user).put("email", email.trim()).put("api", API).toString())
        return SignInResult(session.encode(), who)
    }

    /** The first value under one of [keys] anywhere in [o] (the answer's shape isn't documented). */
    private fun findString(o: JSONObject, keys: Set<String>, depth: Int = 0): String? {
        for (k in keys) if (o.has(k) && !o.isNull(k)) { val v = o.opt(k); if (v !is JSONObject && v !is JSONArray) return v.toString() }
        if (depth > 2) return null
        for (k in o.keys()) (o.opt(k) as? JSONObject)?.let { inner -> findString(inner, keys, depth + 1)?.let { return it } }
        return null
    }

    private fun user(session: Session) = session.data.str("user") ?: throw AuthException("Link Understory again")

    // ---- finding a book ----

    private fun bookOf(o: JSONObject): RemoteBook? {
        val isbn = o.str("isbn") ?: o.str("isbn13") ?: o.str("isbn_13") ?: return null
        val title = o.str("title") ?: return null
        val authors = o.optJSONArray("authors")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.str("name") ?: a.optString(i).takeIf { it.isNotBlank() } } }
        return RemoteBook(
            id = isbn, title = title,
            author = authors?.take(2)?.joinToString(", ")?.ifEmpty { null } ?: o.str("first_author") ?: o.str("author"),
            uuid = isbn, coverUrl = o.str("cover_url") ?: o.str("cover") ?: o.str("thumbnail"),
            pages = o.int("page_count") ?: o.int("pages") ?: o.int("num_pages"),
            year = (o.str("published_date") ?: o.str("publish_date"))?.take(4)?.toIntOrNull(),
        )
    }

    /** Every book-like object in an answer (search answers come in a few lists). */
    private fun booksIn(any: Any?, out: MutableList<RemoteBook>, depth: Int = 0) {
        if (depth > 4) return
        when (any) {
            is JSONArray -> for (i in 0 until any.length()) booksIn(any.opt(i), out, depth + 1)
            is JSONObject -> {
                bookOf(any)?.let { out += it; return }
                for (k in any.keys()) booksIn(any.opt(k), out, depth + 1)
            }
        }
    }

    private fun searchFor(session: Session, q: String): List<RemoteBook> {
        val r = send(session, "GET", "/book_search/" + Http.enc(q).replace("+", "%20"))
        val out = ArrayList<RemoteBook>()
        booksIn(jsonOrNull(r.body) ?: runCatching { JSONArray(r.body) }.getOrNull(), out)
        return out.distinctBy { it.id }
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> =
        searchFor(session, listOfNotNull(Matcher0.searchable(title), author?.split(",")?.firstOrNull()?.trim()).joinToString(" "))

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> =
        searchFor(session, isbn.filter { it.isDigit() || it == 'X' }).take(3)

    // Understory's book key, as its search gave it: an ISBN or, for many ebooks, an ASIN (B0…).
    // 19 Dec, tested: keeping only digits turned "B09X79…" into "09X79" and every add was refused.
    private fun isbn(link: Link) = link.externalId?.trim()?.replace(Regex("[\\s-]"), "")?.takeIf { it.isNotEmpty() }
        ?: throw SkipException("This book isn't matched on Understory")

    // ---- your lists ----

    /** list_type -> your list's id, from your account (kept for the session; lists rarely change). */
    private fun lists(session: Session): Map<String, String> {
        session.data.optJSONObject("lists")?.takeIf { it.length() > 0 }?.let { o -> return o.keys().asSequence().associateWith { o.getString(it) } }
        val r = send(session, "GET", "/user/${user(session)}/")
        val found = HashMap<String, String>()
        fun walk(any: Any?, depth: Int) {
            if (depth > 4) return
            when (any) {
                is JSONArray -> for (i in 0 until any.length()) walk(any.opt(i), depth + 1)
                is JSONObject -> {
                    val type = any.str("list_type"); val id = any.opt("id")?.takeIf { it != JSONObject.NULL }?.toString()
                    if (type != null && id != null && type != "custom" && type !in found) found[type] = id
                    for (k in any.keys()) walk(any.opt(k), depth + 1)
                }
            }
        }
        walk(jsonOrNull(r.body) ?: runCatching { JSONArray(r.body) }.getOrNull(), 0)
        if (found.isEmpty()) throw ServiceException("Understory didn't list your shelves")
        session.put("lists", JSONObject(found as Map<*, *>))
        return found
    }

    private val typeOf = mapOf(ReadStatus.TO_READ to "want_to_read", ReadStatus.READING to "currently_reading", ReadStatus.FINISHED to "finished_reading", ReadStatus.DNF to "dnf")
    // 19 Dec, tested: the finished shelf's list_type is finished_reading.
    private val statusOf = typeOf.entries.associate { (k, v) -> v to k } + ("paused" to ReadStatus.READING) + ("finished" to ReadStatus.FINISHED)
    private fun done(type: String?) = type == "finished_reading" || type == "finished" || type == "dnf"

    private class Entry(val id: String, val type: String?)

    /** The book on your default shelves: its entry and which shelf (a custom list doesn't count). */
    private fun entry(session: Session, isbn: String): Entry? {
        val r = send(session, "GET", "/book/${Http.enc(isbn)}/booklist-membership/", missingOk = true)
        if (r.code == 404) return null
        val ms = json(r.body).optJSONArray("memberships")?.objects().orEmpty()
        val m = ms.firstOrNull { it.str("list_type") in statusOf.keys } ?: return null
        val id = m.opt("entry_id")?.takeIf { it != JSONObject.NULL }?.toString()
            ?: m.opt("booklistentry_id")?.takeIf { it != JSONObject.NULL }?.toString()
            ?: m.opt("id")?.takeIf { it != JSONObject.NULL }?.toString() ?: return null
        return Entry(id, m.str("list_type"))
    }

    private fun add(session: Session, isbn: String, type: String, document: String? = null): Entry {
        val list = lists(session)[type] ?: throw ServiceException("Your Understory account has no ${type.replace('_', ' ')} shelf")
        // The body the app sends (19 Dec, tested: {booklist_id, isbn} alone is refused with HTTP 400).
        // Progress is kept as a percentage, as Readync has it, so no page count is needed.
        val b = JSONObject().put("isbn", isbn).put("booklist_id", list.toLongOrNull() ?: list)
            .put("rating", JSONObject.NULL).put("audio", false).put("silent", false).put("spoiler", false)
            .put("reading_format", "physical").put("tracking_mode", "percentage")
        // An audiobook you said you're listening to (20 Dec): Understory's own audio flag.
        if (document?.let { BookFormat.of(it) } == "audiobook") b.put("audio", true).put("reading_format", "audio")
        val today = java.time.LocalDate.now().toString()
        if (type == "currently_reading" || type == "finished_reading") b.put("started_date", today)
        if (type == "finished_reading") b.put("finished_date", today)
        send(session, "POST", "/booklistentries/", b)
        return entry(session, isbn) ?: throw ServiceException("Understory didn't add the book")
    }

    private fun move(session: Session, e: Entry, type: String) {
        val list = lists(session)[type] ?: throw ServiceException("Your Understory account has no ${type.replace('_', ' ')} shelf")
        send(session, "PATCH", "/booklistentry/${e.id}/move/", JSONObject().put("target_list_id", list.toLongOrNull() ?: list))
    }

    private fun body(session: Session, e: Entry) = JSONObject().put("user_id", user(session).toLongOrNull() ?: user(session)).put("booklistentry_id", e.id.toLongOrNull() ?: e.id)

    // ---- shelf, place, dates ----

    override fun state(session: Session, link: Link): RemoteState {
        val e = entry(session, isbn(link)) ?: return RemoteState(null, null)
        val status = statusOf[e.type]
        if (status == ReadStatus.FINISHED) return RemoteState(status, 100)
        return RemoteState(status, runCatching { percentOf(session, e) }.getOrNull())
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    private fun detailOf(session: Session, e: Entry): JSONObject = json(send(session, "GET", "/booklistentry/${e.id}/").body)

    private fun pagesOf(o: JSONObject): Int? =
        o.int("user_page_count") ?: o.optJSONObject("book")?.let { it.int("page_count") ?: it.int("pages") } ?: o.int("page_count")

    /** Tracked by percentage (what Readync adds): progress entries carry percents in their page fields. */
    private fun byPercent(o: JSONObject) = o.str("tracking_mode") == "percentage"
    private fun audio(o: JSONObject) = o.str("reading_format") == "audio" || o.optBoolean("audio", false)

    private fun pageNow(session: Session, e: Entry): Int =
        json(send(session, "GET", "/booklistentry/${e.id}/progress_page/", missingOk = true).body).int("ending_page") ?: 0

    private fun percentOf(session: Session, e: Entry): Int? {
        val o = detailOf(session, e)
        if (audio(o)) return null
        if (byPercent(o)) return pageNow(session, e).coerceIn(0, 100)
        val pages = pagesOf(o)?.takeIf { it > 0 } ?: return null
        return (pageNow(session, e) * 100 / pages).coerceIn(0, 100)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val n = isbn(link)
        var e = entry(session, n) ?: add(session, n, "currently_reading", link.document)
        // A finished or dropped book isn't reopened from here: that's your call, made there.
        if (done(e.type)) return
        if (e.type == "want_to_read") { send(session, "POST", "/start_reading/", body(session, e)); e = entry(session, n) ?: return }
        val o = detailOf(session, e)
        if (audio(o)) throw SkipException("Tracked as an audiobook (minutes) on Understory")
        val from = pageNow(session, e)
        val to = if (byPercent(o)) percent.coerceIn(0, 100) else {
            val pages = pagesOf(o)?.takeIf { it > 0 } ?: throw SkipException("Understory doesn't know this book's page count yet; set it once in Understory")
            Math.round(pages * percent.coerceIn(0, 100) / 100.0).toInt()
        }
        if (to <= from) return
        send(session, "POST", "/readingentries/", JSONObject()
            .put("booklist_entry_id", e.id.toLongOrNull() ?: e.id)
            .put("starting_page", from).put("ending_page", to)
            .put("entry_date", java.time.LocalDate.now().toString())
            .put("timezone", java.util.TimeZone.getDefault().id))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val type = typeOf[status] ?: return
        val n = isbn(link)
        val e = entry(session, n)
        if (e?.type == type) return
        when {
            e == null -> add(session, n, type, link.document)
            // Starting and finishing the way the app does (finishing is what grows your garden).
            status == ReadStatus.READING && e.type == "want_to_read" -> send(session, "POST", "/start_reading/", body(session, e))
            status == ReadStatus.FINISHED -> finish(session, link, n, e)
            else -> {
                move(session, e, type)
                // Reading it again: its next finish is a new one.
                session.data.optJSONArray("finishSaid")?.let { a ->
                    val said = (0 until a.length()).map { a.optString(it) }
                    if (e.id in said) session.put("finishSaid", JSONArray(said - e.id))
                }
            }
        }
    }

    /**
     * Finishing takes two steps (28 Dec, a user's report): /finished_reading/ posts it to the feed and
     * grows the garden but leaves the book on Currently reading, so the next sync saw it unfinished and
     * posted it again, every time. It's said once per book, and the move to Finished is made and checked.
     */
    private fun finish(session: Session, link: Link, isbn: String, e: Entry) {
        val said = session.data.optJSONArray("finishSaid")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        // Finished already sent by an earlier version (it stands on the link): only the move is missing.
        if (e.id !in said && link.lastStatus != ReadStatus.FINISHED) {
            // Kept before it's sent: an answer lost on the way back mustn't post it twice.
            session.put("finishSaid", JSONArray((said + e.id).takeLast(300)))
            try {
                send(session, "POST", "/finished_reading/", body(session, e))
            } catch (x: Exception) {
                // Plainly refused, or never sent: said again next time. Anything unsure stays said.
                val refused = x is AuthException || x is ServiceException && "HTTP 4" in x.message.orEmpty() || x is NetworkException && !x.maybeSent
                if (refused) session.put("finishSaid", JSONArray(said))
                throw x
            }
        }
        val now = entry(session, isbn) ?: return
        if (done(now.type)) return
        move(session, now, "finished_reading")
        val after = entry(session, isbn)?.type
        if (!done(after)) throw ServiceException("Understory kept the book on ${after?.replace('_', ' ') ?: "no shelf"} after it was finished")
    }

    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        if (started == null && finished == null) return
        val e = entry(session, isbn(link)) ?: return
        val b = JSONObject()
        started?.let { b.put("started_date", it.toString()) }
        finished?.let { b.put("finished_date", it.toString()) }
        send(session, "PATCH", "/booklistentry/${e.id}/", b)
    }

    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val e = entry(session, isbn(link)) ?: return
        val b = JSONObject()
        // Understory's rating is a whole number (25 Dec, a user's report and the log: 3.5 was refused with
        // "A valid integer is required"), and the app rates in half stars: so it's half stars, 1–10
        // (4★ = 8). If Understory says its most is 5 instead, whole stars are sent and that's kept.
        val whole = session.data.optString("rating5") == "1"
        rating?.takeIf { it > 0 }?.let { r -> b.put("rating", if (whole) Math.round(r).toInt().coerceIn(1, 5) else Math.round(r * 2).toInt().coerceIn(1, 10)) }
        text?.trim()?.takeIf { it.isNotEmpty() }?.let { b.put("review", it) }
        if (b.length() == 0) return
        try {
            send(session, "PATCH", "/booklistentry/${e.id}/", b)
        } catch (x: ServiceException) {
            val r = rating?.takeIf { it > 0 }
            if (whole || r == null || !Regex("less than or equal to 5", RegexOption.IGNORE_CASE).containsMatchIn(x.message.orEmpty())) throw x
            session.put("rating5", "1")
            send(session, "PATCH", "/booklistentry/${e.id}/", b.put("rating", Math.round(r).toInt().coerceIn(1, 5)))
        }
    }
}
