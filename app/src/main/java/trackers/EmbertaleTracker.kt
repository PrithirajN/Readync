package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Embertale (embertale.app), the way its own KOReader plugin talks to it: Readync is paired as one
 * more "KOReader" device (Me › KOReader › Link new KOReader gives a six-digit code; POST
 * /api/koreader/pair {code} answers a device key, the sync address and the account it belongs to).
 * Each sync is one POST to that address with Bearer <device key> and x-embertale-account: the
 * books' latest state ("documents": key, title, authors, page and total, progress in basis points,
 * KOReader's status and rating, the read-through it belongs to) and reading samples ("events":
 * a page read for some seconds at a time). Embertale keeps a new book unlinked until you pick the
 * matching book on your shelf there, once; after that its progress, reading time, completion and
 * rating follow. Nothing is read back.
 */
object EmbertaleTracker : Tracker {
    override val id = "embertale"
    override val name = "Embertale"
    override val signInKind = SignInKind.TOKEN
    override val beta = true
    override val betaNote = "Beta: Readync joins Embertale as one of your KOReader devices. Each book shows up under Me › KOReader in Embertale until you link it to the book on your shelf, once."
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your progress and reading time go to your own Embertale account."
    override val readsProgress = false
    /** Your Embertale shelf, read back from its library export, once you're signed in on its website too. */
    override val readsLibrary = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.PAUSED)
    override val matchesByDocument = true
    override val reviews = ReviewSupport.RATING
    override val hint = "Progress, finished books, ratings and reading time, as a KOReader device"
    override val tokenLabel = "Pairing code"
    override val tokenPlaceholder = "6 digits"
    override val tokenUrl = "https://embertale.app/me/koreader"
    override val tokenHelp = "In Embertale, open Me › KOReader, tap Link new KOReader, name it Readync, and enter the six-digit code here within 10 minutes."
    override val tokenNote = "Only Embertale's device key for this connection is kept, encrypted on this phone. You can disconnect it in Embertale any time."

    private const val PAIR_URL = "https://embertale.app/api/koreader/pair"
    private const val EXPORT_URL = "https://embertale.app/api/library/export"
    const val WEB = "https://embertale.app"

    /** Signed in on embertale.app too (its cookies kept), so the shelf can be read back. */
    fun webSignedIn(credential: String?): Boolean = Session(credential).data.optString("cookies").contains("session-token")

    /**
     * Your whole Embertale shelf, from its own library export (GET /api/library/export with the
     * website's sign-in; CSV: Title, Author, ISBN, Pages, Genre, Format, Status (unread / started /
     * finished / dnf / paused), Rating (half stars), Progress "page/pages", Started, Finished, Date
     * Added, Review…). Nothing here changes anything there.
     */
    override fun library(session: Session): List<LibraryBook> {
        val cookies = session.data.optString("cookies").takeIf { it.contains("session-token") }
            ?: throw ServiceException("Sign in on the Embertale website (Embertale › More options) to bring your shelf back")
        val r = Http.request("GET", EXPORT_URL, mapOf("Cookie" to cookies, "Accept" to "text/csv"))
        if (r.code == 401 || r.code == 403 || r.body.trimStart().startsWith("<")) throw ServiceException("Signed out of the Embertale website; sign in again under More options")
        if (!r.ok) throw ServiceException("Embertale's library export answered HTTP ${r.code}")
        return parseExport(r.body)
    }

    /** The library export, one book a row. */
    internal fun parseExport(csv: String): List<LibraryBook> {
        val rows = io.github.prithirajn.readync.sync.HistoryImport.csvRows(csv.removePrefix("\uFEFF"))
        if (rows.isEmpty()) return emptyList()
        val head = rows.first().map { it.trim().lowercase() }
        fun col(row: List<String>, name: String) = head.indexOf(name).takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() }
        fun day(v: String?): Long? = v?.let { runCatching { java.time.LocalDate.parse(it.take(10)).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond() }.getOrNull() }
        return rows.drop(1).mapNotNull { row ->
            val title = col(row, "title") ?: return@mapNotNull null
            val author = col(row, "author")
            val isbn = col(row, "isbn")?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 10 || it.length == 13 }
            val (page, pages) = col(row, "progress")?.split('/')?.let { p -> p.getOrNull(0)?.trim()?.toIntOrNull() to p.getOrNull(1)?.trim()?.toIntOrNull() } ?: (null to null)
            val total = pages?.takeIf { it > 0 } ?: col(row, "pages")?.toIntOrNull()?.takeIf { it > 0 }
            val status = when (col(row, "status")?.lowercase()) {
                "started", "reading", "currently-reading" -> ReadStatus.READING
                "finished", "read" -> ReadStatus.FINISHED
                "dnf", "did-not-finish", "abandoned" -> ReadStatus.DNF
                "paused", "on-hold", "on_hold" -> ReadStatus.PAUSED
                "unread", "want-to-read", "to-read", "tbr" -> ReadStatus.TO_READ
                else -> null
            }
            val finished = day(col(row, "finished"))
            val started = day(col(row, "started"))
            val added = day(col(row, "date added"))
            val key = isbn?.let { "isbn:$it" } ?: ("title:" + (title + "|" + (author ?: "")).lowercase())
            LibraryBook(
                id = key, title = title, author = author, coverUrl = null, status = status,
                fraction = if (status == ReadStatus.FINISHED) 1.0 else if (page != null && total != null) (page.toDouble() / total).coerceIn(0.0, 1.0) else null,
                updatedAt = listOfNotNull(finished, started, added).maxOrNull() ?: 0L,
                keys = setOf(key), finishedAt = finished, startedAt = started,
                rating = col(row, "rating")?.toDoubleOrNull()?.takeIf { it > 0 },
                pageCount = total,
                mediaKind = when (col(row, "format")?.lowercase()) { "audiobook" -> "audiobook"; "ebook" -> "ebook"; "book", "paperback", "hardcover" -> "physical"; else -> null },
                review = col(row, "review"),
            )
        }
    }

    /** The book a document is, for its title, authors and page count. Set by the sync. */
    @Volatile var bookOf: ((String) -> Book?)? = null

    override fun signInWithToken(token: String): SignInResult {
        val code = token.filter { it.isDigit() }
        if (code.length != 6) throw ServiceException("Enter the six-digit code from Embertale's Link new KOReader")
        val r = Http.request("POST", PAIR_URL, mapOf("Content-Type" to "application/json", "Accept" to "application/json"), JSONObject().put("code", code).toString())
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        if (!r.ok) throw ServiceException(o?.str("error")?.let { "Embertale didn't take the code ($it)" } ?: "Embertale didn't take the code (HTTP ${r.code}); make a new one, it lasts 10 minutes")
        val key = o?.str("token") ?: throw ServiceException("Embertale's answer had no device key")
        val url = o.str("syncUrl")?.takeIf { it.startsWith("https://") } ?: throw ServiceException("Embertale's answer had no sync address")
        val cred = JSONObject().put("token", key).put("syncUrl", url)
        o.str("accountKey")?.let { cred.put("accountKey", it) }
        return SignInResult(cred.toString(), "Embertale (this phone as a KOReader device)")
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = emptyList()
    override fun state(session: Session, link: Link): RemoteState = RemoteState(null, null)

    /** KOReader's own words for a book's state ("abandoned" is its On hold, never DNF in Embertale). */
    internal fun koStatus(status: ReadStatus?): String? = when (status) {
        ReadStatus.READING -> "reading"
        ReadStatus.FINISHED -> "complete"
        ReadStatus.PAUSED -> "abandoned"
        else -> null
    }

    /** A book's state as the plugin sends it: [percent] 0–100, page counts from the book where known. */
    internal fun document(session: Session, link: Link, percent: Int?, status: ReadStatus? = null, rating: Double? = null): JSONObject {
        val b = bookOf?.invoke(link.document)
        val d = JSONObject()
            .put("documentKey", link.document)
            .put("title", (b?.title ?: link.title ?: "Unknown title").take(500))
        (b?.author ?: link.author)?.let { d.put("authors", it.split(Regex("\\s*[,;&]\\s*")).filter { a -> a.isNotBlank() }.joinToString("\n").take(500)) }
        val pct = percent ?: b?.percent
        if (pct != null) {
            val bp = (pct.coerceIn(0, 100) * 100)
            d.put("progressBasisPoints", bp)
            b?.pageCount?.takeIf { it > 0 }?.let { total ->
                d.put("totalPages", total)
                d.put("currentPage", Math.round(bp / 10_000.0 * total).toInt().coerceIn(0, total))
            }
        }
        koStatus(status ?: b?.status)?.let { d.put("status", it) }
        rating?.let { d.put("rating", Math.round(it).toInt().coerceIn(1, 5)) }
        session.data.optString("bind.${link.document}").takeIf { it.isNotEmpty() && it != "null" }?.let { d.put("readInstanceId", it) }
        return d
    }

    /** What a sync answered: event IDs Embertale took, and per book its outcome ("needs_linking" until you link it there). */
    data class Answer(val acknowledged: Set<String>, val outcomes: Map<String, String>)

    /** One sync: [documents] and reading [events], as the plugin's payload (trigger "manual"). */
    fun send(session: Session, documents: List<JSONObject>, events: List<JSONObject> = emptyList()): Answer {
        val url = session.data.optString("syncUrl").takeIf { it.startsWith("https://") } ?: throw AuthException("Pair Embertale again")
        val key = session.data.optString("token").takeIf { it.isNotEmpty() } ?: throw AuthException("Pair Embertale again")
        val headers = HashMap<String, String>()
        headers["Authorization"] = "Bearer $key"
        headers["Content-Type"] = "application/json"
        headers["Accept"] = "application/json"
        session.data.optString("accountKey").takeIf { it.isNotEmpty() }?.let { headers["x-embertale-account"] = it }
        val body = JSONObject().put("trigger", "manual").put("documents", JSONArray(documents)).put("events", JSONArray(events))
        val r = Http.request("POST", url, headers, body.toString())
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        if (r.code == 401 || r.code == 403) throw AuthException("Embertale no longer accepts this connection; pair it again")
        if (r.code == 409 && o?.str("error") == "account_mismatch") throw AuthException("This connection belongs to another Embertale account; pair it again")
        if (!r.ok) throw ServiceException("Embertale didn't take the update (" + (o?.str("error") ?: "HTTP ${r.code}") + ")")
        val acked = HashSet<String>()
        o?.optJSONArray("acknowledgedEventIds")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() }?.let(acked::add) }
        val outcomes = HashMap<String, String>()
        for (rc in o?.arr("documents")?.objects().orEmpty()) {
            val doc = rc.str("documentKey") ?: continue
            outcomes[doc] = rc.str("linkState")?.takeIf { it != "linked" } ?: rc.str("outcome") ?: "unchanged"
            // The read-through Embertale put it on, sent back with the book from then on (the plugin's binding).
            val bind = rc.str("readInstanceId")
            if (bind != null) session.put("bind.$doc", bind)
            else if (rc.str("outcome") == "needs_linking" && session.data.optString("bind.$doc").isNotEmpty()) session.put("bind.$doc", "")
        }
        return Answer(acked, outcomes)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        send(session, listOf(document(session, link, percent)))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (koStatus(status) == null) return
        send(session, listOf(document(session, link, if (status == ReadStatus.FINISHED) 100 else null, status)))
    }

    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        if (rating == null) return
        send(session, listOf(document(session, link, null, null, rating)))
    }

    /**
     * Reading samples for one day, as KOReader's statistics make them: one per page, each with the
     * seconds spent on it ([seconds] spread over [pages] pages ending at [endPage] of [total]),
     * one after another from [startAt] (unix seconds). IDs are fixed per book, day and page, so
     * sending the day again changes nothing.
     */
    fun events(document: String, day: String, startAt: Long, seconds: Int, endPage: Int, pages: Int, total: Int?): List<JSONObject> {
        if (pages <= 0 || seconds <= 0) return emptyList()
        val n = pages.coerceAtMost(300)
        val each = (seconds / n).coerceAtLeast(1)
        val first = (endPage - n + 1).coerceAtLeast(1)
        return (0 until n).map { i ->
            val page = first + i
            JSONObject()
                .put("sourceEventId", "readync:$document:$day:$page")
                .put("documentKey", document)
                .put("page", page)
                .apply { total?.takeIf { it > 0 }?.let { t -> put("totalPages", t); put("progressBasisPoints", Math.round(page * 10_000.0 / t).toInt().coerceIn(0, 10_000)) } }
                .put("startedAt", startAt + i.toLong() * each)
                .put("durationSeconds", each)
        }
    }
}
