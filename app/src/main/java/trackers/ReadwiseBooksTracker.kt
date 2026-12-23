package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Readwise Books (readwise.io/books), through its public API (https://readwise.io/books_api, 23 Dec):
 * a place you read in, so a source as well as somewhere to send. Brings in your books there, how
 * far along you are and when you started and finished; takes your shelf, dates, rating and review,
 * and your measured reading sessions ([sendSessions], after crosspoint-sync's readwise-books.ts).
 * Its place in a book can't be written through the API (read-only), so a session carries it.
 */
object ReadwiseBooksTracker : Tracker {
    override val id = "readwise-books"
    override val name = "Readwise Books"
    override val signInKind = SignInKind.TOKEN
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your shelves there; sessions aren't posted to your feed."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.PAUSED, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your place and reading sessions both ways, with shelves, dates and ratings"
    override val tokenHelp = "Copy your access token from readwise.io/access_token (the same one Readwise and Reader use) and paste it here."
    override val tokenUrl = "https://readwise.io/access_token"
    override val tokenLabel = "Access token"
    override val beta = true
    override val betaNote = "Beta: Readwise's Books API is new and can change. Your place there moves with the reading sessions Readync sends."
    override val bringsPositions = true
    override val readsLibrary = true
    override val takesDates = true
    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val ratingStep = 0.25
    override val takesProgress = false

    private const val BASE = "https://readwise.io/books/api/v1"

    private fun headers(session: Session) = mapOf(
        "Authorization" to "Token ${session.data.optString("token")}",
        "Content-Type" to "application/json", "Accept" to "application/json",
    )

    private fun call(session: Session, method: String, path: String, body: JSONObject? = null): HttpResponse {
        val r = Http.request(method, BASE + path, headers(session), body?.toString(), timeoutMs = 30_000)
        if (r.code == 429) throw BusyException("Readwise Books is rate-limiting; will retry", BusyException.retryAfter(r))
        if (r.code == 403) throw ServiceException("This Readwise account has no access to Readwise Books")
        checkAnswer(r, name, authOn403 = false)
        return r
    }

    override fun signInWithToken(token: String): SignInResult {
        val t = token.trim().removePrefix("Token ").trim()
        val s = Session(JSONObject().put("token", t).toString())
        val r = Http.request("GET", "$BASE/books?limit=1", headers(s), timeoutMs = 20_000)
        if (r.code == 401) throw ServiceException("Readwise didn't accept that token")
        if (r.code == 403) throw ServiceException("This Readwise account has no access to Readwise Books")
        checkAnswer(r, name)
        return SignInResult(s.encode(), "Readwise Books")
    }

    // ---- your books there ----

    /** Every book on a shelf there, cached for a few minutes (GET /books allows 20 a minute). */
    private val pools = ConcurrentHashMap<String, Pair<Long, List<JSONObject>>>()

    private fun all(session: Session, fresh: Boolean = false): List<JSONObject> {
        val key = session.data.optString("token")
        if (!fresh) pools[key]?.takeIf { System.currentTimeMillis() - it.first < 5 * 60_000 }?.let { return it.second }
        val out = ArrayList<JSONObject>()
        var path: String? = "/books?limit=1000"
        for (page in 0 until 20) {
            val p = path ?: break
            val o = jsonOrNull(call(session, "GET", p).body) ?: break
            val rs = o.optJSONArray("results") ?: JSONArray()
            for (i in 0 until rs.length()) rs.optJSONObject(i)?.takeIf { it.optString("status") != "deleted" }?.let { out += it }
            path = o.optString("next").takeIf { it.startsWith("$BASE/") }?.removePrefix(BASE)
        }
        return out.also { pools[key] = System.currentTimeMillis() to it }
    }

    private fun title(b: JSONObject) = b.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: b.optJSONObject("product")?.optString("title")?.takeIf { it.isNotBlank() }
    private fun author(b: JSONObject) = b.optString("author").takeIf { it.isNotBlank() && it != "null" } ?: b.optJSONObject("product")?.optString("author")?.takeIf { it.isNotBlank() && it != "null" }
    private fun cover(b: JSONObject) = b.optJSONObject("product")?.optString("cover_url")?.takeIf { it.startsWith("http") }

    private fun remote(b: JSONObject) = RemoteBook(
        b.optLong("id").toString(), title(b) ?: "", author(b), coverUrl = cover(b),
        pages = b.optJSONObject("product")?.optInt("page_count")?.takeIf { it > 0 },
    )

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> =
        likely(all(session).filter { title(it) != null }.map(::remote), title)

    override fun shelfCandidates(session: Session): List<RemoteBook> = all(session).filter { title(it) != null }.map { remote(it).copy(onShelf = true) }

    private fun book(session: Session, link: Link): JSONObject? {
        val id = link.externalId ?: return null
        val o = jsonOrNull(call(session, "GET", "/books?ids=$id").body) ?: return null
        return o.optJSONArray("results")?.optJSONObject(0)
    }

    private fun statusOf(s: String?): ReadStatus? = when (s) {
        "want_to_read", "interested" -> ReadStatus.TO_READ
        "currently_reading" -> ReadStatus.READING
        "paused" -> ReadStatus.PAUSED
        "finished" -> ReadStatus.FINISHED
        "did_not_finish" -> ReadStatus.DNF
        else -> null
    }

    private fun shelfOf(s: ReadStatus): String = when (s) {
        ReadStatus.TO_READ -> "want_to_read"
        ReadStatus.READING -> "currently_reading"
        ReadStatus.PAUSED -> "paused"
        ReadStatus.FINISHED -> "finished"
        ReadStatus.DNF -> "did_not_finish"
    }

    override fun state(session: Session, link: Link): RemoteState {
        val b = book(session, link) ?: return RemoteState(null, null)
        val st = statusOf(b.optString("status"))
        val p = if (b.isNull("progress")) null else fraction(b.optDouble("progress"))
        return RemoteState(st, pct(if (st == ReadStatus.FINISHED) 1.0 else p))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val b = book(session, link) ?: return null
        if (b.isNull("progress")) return null
        val p = fraction(b.optDouble("progress")) ?: return null
        val at = isoSeconds(b.opt("updated")).takeIf { it > 0 } ?: return null
        // What Readync's own sessions put there isn't brought back.
        val mine = session.data.optJSONObject("sent")?.optJSONObject(link.externalId ?: "")
        if (mine != null && kotlin.math.abs(mine.optDouble("f", -1.0) - p) < 0.001) return null
        return RemotePosition(p, b.optString("status") == "finished" || p >= 0.995, at)
    }

    private fun patch(session: Session, link: Link, item: JSONObject) {
        val id = link.externalId?.toLongOrNull() ?: throw SkipException("This book isn't matched in Readwise Books")
        call(session, "PATCH", "/books", JSONObject().put("items", JSONArray().put(item.put("id", id))))
        pools.clear()
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) = patch(session, link, JSONObject().put("status", shelfOf(status)))

    /** Its place can't be set through the API; reading sessions move it ([sendSessions]). */
    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {}

    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val item = JSONObject()
        started?.let { item.put("started_reading_at", it.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toString()) }
        finished?.let { item.put("finished_reading_at", it.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toString()) }
        if (item.length() > 0) patch(session, link, item)
    }

    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val item = JSONObject()
        if (rating != null) item.put("rating", stepRating(rating))
        if (text != null) item.put("review", text.trim().ifEmpty { JSONObject.NULL })
        if (item.length() > 0) patch(session, link, item)
    }

    override val addsBooks = true

    override fun addBook(session: Session, document: String, details: io.github.prithirajn.readync.source.BookDetails): RemoteBook {
        val title = details.title
        val author = details.authors.firstOrNull()
        val product = JSONObject()
        val isbn = (details.isbn13 ?: details.isbn10)?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 10 || it.length == 13 }
        if (isbn != null) product.put("isbn", isbn) else product.put("title", title).put("author", author ?: "")
        val r = call(session, "POST", "/books", JSONObject().put("items", JSONArray().put(JSONObject().put("product", product).put("status", "currently_reading"))))
        val res = jsonOrNull(r.body)?.optJSONArray("results")?.optJSONObject(0)
        val id = res?.opt("book_id")?.toString()?.takeIf { it != "null" } ?: res?.optJSONObject("book")?.opt("id")?.toString()
            ?: throw ServiceException(res?.optJSONObject("error")?.optString("message") ?: "Readwise Books didn't add the book")
        pools.clear()
        return RemoteBook(id, title, author)
    }

    override fun library(session: Session): List<LibraryBook> = all(session, fresh = true).mapNotNull { b ->
        val t = title(b) ?: return@mapNotNull null
        val st = statusOf(b.optString("status")) ?: return@mapNotNull null
        val p = if (b.isNull("progress")) null else fraction(b.optDouble("progress"))
        LibraryBook(
            id = b.optLong("id").toString(), title = t, author = author(b), coverUrl = cover(b),
            status = st, fraction = if (st == ReadStatus.FINISHED) 1.0 else p,
            updatedAt = isoSeconds(b.opt("updated")),
            keys = setOf("rwbooks:" + b.optLong("id")),
            finishedAt = isoSeconds(b.opt("finished_reading_at")).takeIf { it > 0 },
            startedAt = isoSeconds(b.opt("started_reading_at")).takeIf { it > 0 },
            rating = if (b.isNull("rating")) null else b.optDouble("rating").takeIf { it > 0 },
            pageCount = b.optJSONObject("product")?.optInt("page_count")?.takeIf { it > 0 },
            mediaKind = when (b.optJSONObject("product")?.optString("format")) { "audiobook" -> "audiobook"; "paper", "hardcover", "paperback" -> "physical"; else -> "ebook" },
            review = b.optString("review").takeIf { it.isNotBlank() && it != "null" },
        )
    }

    // ---- reading sessions ----

    /** One sitting: start (unix s), length read (s), where it began and ended (0–1). */
    data class Sitting(val start: Long, val end: Long, val seconds: Int, val from: Double?, val to: Double?)

    /** Readwise Books' sessions for a book (deleted ones too), as start..end spans. */
    private fun sent(session: Session, bookId: String): List<LongRange> {
        val out = ArrayList<LongRange>()
        var path: String? = "/sessions?book_ids=$bookId&include_deleted=true&limit=1000"
        for (page in 0 until 10) {
            val p = path ?: break
            val o = jsonOrNull(call(session, "GET", p).body) ?: break
            val rs = o.optJSONArray("results") ?: JSONArray()
            for (i in 0 until rs.length()) {
                val s = rs.optJSONObject(i) ?: continue
                if (s.optInt("total_time_seconds", -1) == 0) continue
                val a = isoSeconds(s.opt("started_at")); val b = isoSeconds(s.opt("ended_at"))
                if (a > 0 && b > a) out += a..b
            }
            path = o.optString("next").takeIf { it.startsWith("$BASE/") }?.removePrefix(BASE)
        }
        return out
    }

    /**
     * Sittings close together (under 10 minutes apart) joined, ones under a minute left out, and any
     * Readwise Books already has (overlapping one there, deleted ones too: a session sent twice is
     * stored twice, and can't be changed) left out; the rest recorded there. Returns how many went.
     */
    fun sendSessions(session: Session, link: Link, sittings: List<Sitting>): Int {
        val id = link.externalId?.toLongOrNull() ?: return 0
        val grouped = ArrayList<Sitting>()
        for (s in sittings.sortedBy { it.start }) {
            val last = grouped.lastOrNull()
            if (last != null && s.start - last.end < 600) grouped[grouped.size - 1] = last.copy(end = maxOf(last.end, s.end), seconds = last.seconds + s.seconds, to = s.to ?: last.to)
            else grouped += s
        }
        val todo = grouped.filter { it.seconds >= 60 }
        if (todo.isEmpty()) return 0
        val there = sent(session, id.toString())
        val fresh = todo.filter { s -> there.none { r -> minOf(r.last, s.end) > maxOf(r.first, s.start) } }
        if (fresh.isEmpty()) return 0
        val tz = java.util.TimeZone.getDefault().id
        val items = fresh.map { s ->
            val o = JSONObject()
                .put("book_id", id)
                .put("started_at", java.time.Instant.ofEpochSecond(s.start).toString())
                .put("ended_at", java.time.Instant.ofEpochSecond(s.end).toString())
                .put("paused_seconds", (s.end - s.start - s.seconds).coerceAtLeast(0))
                .put("format", "ebook")
                .put("timezone", tz)
                .put("device", JSONObject().put("type", "E-Reader").put("vendor", "CrossPoint"))
                .put("publish_to_feed", false)
            val end = s.to?.coerceIn(0.0, 1.0)
            s.from?.coerceIn(0.0, 1.0)?.let { o.put("percent_at_start", if (end != null) minOf(it, end) else it) }
            end?.let { o.put("percent_at_end", it) }
            o
        }
        var n = 0
        for (batch in items.chunked(10)) {
            val r = call(session, "POST", "/sessions", JSONObject().put("items", JSONArray(batch)))
            val results = jsonOrNull(r.body)?.optJSONArray("results") ?: JSONArray()
            for (i in 0 until results.length()) if (results.optJSONObject(i)?.optString("status") != "error") n++
        }
        // The place those sessions left there: not brought back as a move of its own.
        fresh.lastOrNull()?.to?.let { f ->
            val sentAt = session.data.optJSONObject("sent") ?: JSONObject()
            session.put("sent", sentAt.put(id.toString(), JSONObject().put("f", f)))
        }
        pools.clear()
        return n
    }
}
