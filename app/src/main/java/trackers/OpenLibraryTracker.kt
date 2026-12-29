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
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""(?:^|;\s*)session=([^;]+)""")

/**
 * Open Library (openlibrary.org), the Internet Archive's free catalogue: your Reading Log (want to
 * read, currently reading, already read) both ways, the days you started and finished (its
 * check-ins), your stars (whole stars), and your highlights as your private note on the book. Open
 * Library keeps no reading progress or page bookmarks.
 *
 * Signed in with your Open Library email and password: it hands back its session cookie (good for a
 * year), which is kept; the password isn't. The routes are the ones openlibrary.org's own pages use
 * (openlibrary/fastapi: /works/OL…W/bookshelves.json, ratings.json, notes.json, check-ins).
 */
object OpenLibraryTracker : Tracker {
    override val id = "openlibrary"
    override val name = "Open Library"
    override val signInKind = SignInKind.PASSWORD
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your Reading Log is public on Open Library unless you made it private there (Settings › Privacy); notes and stars stay yours."
    override val readsProgress = false
    override val takesProgress = false
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your Reading Log, dates, stars and highlights (as your note)"
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Added to your private note on the book in Open Library."
    override val reviews = ReviewSupport.RATING
    override val ratingStep = 1.0
    override val takesDates = true

    private const val BASE = "https://openlibrary.org"

    private fun cookie(session: Session) = session.data.str("session") ?: throw AuthException("Sign in to Open Library again")
    private fun username(session: Session) = session.data.str("username") ?: throw AuthException("Sign in to Open Library again")
    private fun headers(session: Session) = mapOf("Cookie" to "session=${cookie(session)}", "Accept" to "application/json")

    override fun signInWithPassword(email: String, password: String): SignInResult {
        if (email.isBlank() || password.isEmpty()) throw AuthException("Enter your email and password")
        val form = "username=${Http.enc(email.trim())}&password=${Http.enc(password)}&remember=true&redirect=%2F"
        val r = Http.request("POST", "$BASE/account/login", mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "text/html"), form, followRedirects = false)
        val set = r.headers["set-cookie"].orEmpty()
        val session = set.firstNotNullOfOrNull { c -> RX_1.find(c)?.groupValues?.get(1) }
            ?.takeIf { it.isNotBlank() && it != "\"\"" }
            ?: throw AuthException("Open Library didn't accept that email and password")
        // The cookie is "/people/<username>,<time>,<check>", URL-encoded.
        val user = java.net.URLDecoder.decode(session.trim('"'), "UTF-8").substringAfter("/people/", "").substringBefore(',')
            .ifBlank { throw ServiceException("Open Library signed you in but didn't say who you are") }
        return SignInResult(JSONObject().put("session", session).put("username", user).toString(), user)
    }

    // ---- finding a book ----

    private fun works(title: String, author: String?, limit: Int = 10): List<JSONObject> {
        val q = "title=" + Http.enc(Matcher0.searchable(title)) + (author?.takeIf { it.isNotBlank() }?.let { "&author=" + Http.enc(it.split(",")[0].trim()) } ?: "") +
            "&fields=key,title,author_name,cover_i,first_publish_year,number_of_pages_median,edition_count,ratings_average,ratings_count,isbn&limit=$limit"
        val r = Http.request("GET", "$BASE/search.json?$q", mapOf("Accept" to "application/json"), timeoutMs = 30_000)
        if (!r.ok) return emptyList()
        return jsonOrNull(r.body)?.arr("docs")?.objects().orEmpty()
    }

    /** ISBNs Open Library knows for this title (for services found only by ISBN, like Literal). */
    fun isbnsFor(title: String, author: String?): List<String> =
        runCatching { works(title, author, 3).flatMap { d -> d.optJSONArray("isbn")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty() } }
            .getOrDefault(emptyList()).filter { it.length == 13 }.distinct().take(20)

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = works(title, author).mapNotNull { d ->
        val key = d.str("key")?.substringAfterLast('/')?.takeIf { it.startsWith("OL") && it.endsWith("W") } ?: return@mapNotNull null
        RemoteBook(
            id = key, title = d.str("title") ?: return@mapNotNull null,
            author = d.optJSONArray("author_name")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } },
            coverUrl = d.int("cover_i")?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" },
            pages = d.int("number_of_pages_median"), year = d.int("first_publish_year"), editions = d.int("edition_count"),
            rating = d.num("ratings_average"), ratingsCount = d.int("ratings_count"), popularity = d.int("ratings_count"),
        )
    }

    override fun bookPageUrl(session: Session, link: Link): String? = link.externalId?.let { "https://openlibrary.org/works/$it" }

    private fun workNumber(link: Link): Long = link.externalId?.removePrefix("OL")?.removeSuffix("W")?.toLongOrNull()
        ?: throw SkipException("This book isn't matched on Open Library")

    // ---- the Reading Log ----

    private val shelves = mapOf("want-to-read" to ReadStatus.TO_READ, "currently-reading" to ReadStatus.READING, "already-read" to ReadStatus.FINISHED, "stopped-reading" to ReadStatus.DNF)
    // Open Library's own shelf numbers (openlibrary/core/bookshelves.py).
    private val shelfId = mapOf(ReadStatus.TO_READ to 1, ReadStatus.READING to 2, ReadStatus.FINISHED to 3, ReadStatus.DNF to 4)

    /** Your Reading Log, work id -> shelf, kept a few minutes. */
    private val logs = ConcurrentHashMap<String, Pair<Long, Map<String, ReadStatus>>>()

    private fun log(session: Session): Map<String, ReadStatus> {
        val user = username(session)
        logs[user]?.takeIf { System.currentTimeMillis() - it.first < 5 * 60_000 }?.let { return it.second }
        val out = HashMap<String, ReadStatus>()
        for ((shelf, status) in shelves) {
            var page = 1
            while (page <= 20) {
                val r = Http.request("GET", "$BASE/people/${Http.enc(user)}/books/$shelf.json?page=$page&limit=100", headers(session), timeoutMs = 30_000)
                if (r.code == 401 || r.code == 403) throw AuthException("Open Library signed you out; sign in again")
                if (!r.ok) break
                val entries = jsonOrNull(r.body)?.arr("reading_log_entries")?.objects().orEmpty()
                for (e in entries) e.optJSONObject("work")?.str("key")?.substringAfterLast('/')?.let { out[it] = status }
                if (entries.size < 100) break
                page++
            }
        }
        logs[user] = System.currentTimeMillis() to out
        return out
    }

    override fun shelfCandidates(session: Session): List<RemoteBook> = emptyList()

    override fun state(session: Session, link: Link): RemoteState =
        RemoteState(log(session)[link.externalId], null)

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {}

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val shelf = shelfId[status] ?: return
        val r = Http.request("POST", "$BASE/works/OL${workNumber(link)}W/bookshelves.json",
            headers(session) + ("Content-Type" to "application/x-www-form-urlencoded"), "bookshelf_id=$shelf&dont_remove=true", followRedirects = false)
        check(r, "shelf")
        logs.remove(username(session))
    }

    private fun check(r: io.github.prithirajn.readync.net.HttpResponse, what: String) {
        if (r.code == 401 || r.code == 403 || (r.code in 300..399 && r.header("location")?.contains("/account/login") == true)) throw AuthException("Open Library signed you out; sign in again")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("Open Library is busy; will retry")
        if (!r.ok) throw ServiceException("Open Library didn't take the $what (HTTP ${r.code})")
    }

    // ---- days: check-ins ----

    /**
     * The start and finish days as check-ins. The check-ins made here are remembered, so a day sent
     * again (or changed) updates its check-in rather than adding another.
     */
    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val work = workNumber(link)
        val all = session.data.optJSONObject("checkins") ?: JSONObject()
        val mine = all.optJSONObject("OL${work}W") ?: JSONObject()
        for ((type, day) in listOf(1 to started, 3 to finished)) {
            day ?: continue
            val k = type.toString()
            if (mine.optJSONObject(k)?.optString("day") == day.toString()) continue
            val body = JSONObject().put("event_type", type).put("year", day.year).put("month", day.monthValue).put("day", day.dayOfMonth)
            // The check-in kept here is changed only when it's this reading's (sent before for this
            // read, or within 3 days); after "Read again" or for a day far from it, a new one is made,
            // so an earlier read's day is never moved.
            val had = mine.optJSONObject(k)
            val hadDay = had?.optString("day")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            val sameRead = link.datesSent != null ||
                (hadDay != null && kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(hadDay, day)) <= ReadPick.NEAR_DAYS)
            had?.optLong("id")?.takeIf { it > 0 && sameRead }?.let { body.put("event_id", it) }
            var r = Http.request("POST", "$BASE/works/OL${work}W/check-ins", headers(session) + ("Content-Type" to "application/json"), body.toString(), followRedirects = false)
            if (r.code == 404 && body.has("event_id")) { // removed on the site since: made afresh
                body.remove("event_id")
                r = Http.request("POST", "$BASE/works/OL${work}W/check-ins", headers(session) + ("Content-Type" to "application/json"), body.toString(), followRedirects = false)
            }
            check(r, "date")
            val id = jsonOrNull(r.body)?.optLong("id") ?: 0L
            mine.put(k, JSONObject().put("day", day.toString()).put("id", id))
            session.put("checkins", all.put("OL${work}W", mine))
        }
    }

    // ---- stars ----

    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        // No stars sent: left as they are (an empty rating would remove them on Open Library).
        val stars = rating?.takeIf { it > 0 }?.let { Math.round(it).toInt().coerceIn(1, 5) } ?: return
        val r = Http.request("POST", "$BASE/works/OL${workNumber(link)}W/ratings.json",
            headers(session) + ("Content-Type" to "application/x-www-form-urlencoded"), "rating=$stars", followRedirects = false)
        check(r, "rating")
    }

    // ---- highlights, in your note on the book ----

    /**
     * New highlights added to your note on the book. Open Library keeps one note per book and replaces
     * it whole, so the note as it stands is read first (from your account's notes export, the only
     * place Open Library gives it back), and passages already in it aren't added again.
     */
    override fun postHighlights(session: Session, link: Link, percent: Int, entries: List<Clipping>) {
        val work = workNumber(link)
        val before = currentNote(session, work) ?: session.data.optJSONObject("notes")?.optString("OL${work}W").orEmpty()
        val fresh = entries.filter { c -> c.text.trim().take(80).let { it.isNotEmpty() && !before.contains(it) } }
        if (fresh.isEmpty()) return
        val added = formatHighlights(fresh, 100_000).joinToString("\n\n")
        val all = listOf(before, added).filter { it.isNotBlank() }.joinToString("\n\n").takeLast(60_000)
        val r = Http.request("POST", "$BASE/works/OL${work}W/notes.json",
            headers(session) + ("Content-Type" to "application/x-www-form-urlencoded"), "notes=" + Http.enc(all), followRedirects = false)
        check(r, "note")
        val notes = session.data.optJSONObject("notes") ?: JSONObject()
        session.put("notes", notes.put("OL${work}W", all))
    }

    /** Your note on a work as Open Library has it now (null when it couldn't be read; "" when there's none). */
    private fun currentNote(session: Session, work: Long): String? {
        val r = runCatching { Http.request("GET", "$BASE/account/export?type=book_notes", headers(session) + ("Accept" to "text/csv"), timeoutMs = 60_000, followRedirects = false) }.getOrNull() ?: return null
        if (!r.ok || !r.body.startsWith("Work ID")) return null
        val rows = parseCsv(r.body)
        // The note on the whole work (no edition: Open Library's edition -1).
        return rows.drop(1).firstOrNull { it.getOrNull(0) == "OL${work}W" && it.getOrNull(1) == "OL-1M" }?.getOrNull(2) ?: ""
    }

    internal fun parseCsv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"' && text.getOrNull(i + 1) == '"') { cell.append('"'); i++ }
                else if (c == '"') quoted = false
                else cell.append(c)
            } else when (c) {
                '"' -> quoted = true
                ',' -> { row += cell.toString(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = ArrayList() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }
}
