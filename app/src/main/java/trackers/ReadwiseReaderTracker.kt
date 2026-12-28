package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Readwise Reader (readwise.io/read), through its API v3: your place both ways (its
 * reading_progress), and a finished book is archived there (and marked seen). Books are matched by
 * title and author across the whole library, archived ones too, so a reread still matches. Reader's
 * own newer place isn't written over (the usual never-move-back rule, as it reads back), and PDFs
 * there take no progress. (After crosspoint-sync d899e02.) Highlights go on the book's document
 * there (crosspoint-sync 4ebea39). Any edit in Reader (a highlight, a tag) moves a document's
 * updated_at, so its place only counts as read on there when it differs from what Readync last
 * wrote (crosspoint-sync 525ccbb); and only EPUB and PDF documents are books (not articles).
 */
object ReadwiseReaderTracker : Tracker {
    override val id = "readwise-reader"
    override val name = "Readwise Reader"
    override val signInKind = SignInKind.TOKEN
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Reader is your own library; nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = "Syncs your place both ways, puts your highlights on the book there, and archives books you finish"
    override val tokenHelp = "Copy your access token from readwise.io/access_token and paste it here. Your place goes to Reader and comes back from it; finished books are archived there."
    override val tokenUrl = "https://readwise.io/access_token"
    override val tokenLabel = "Access token"
    override val bringsPositions = true
    override val furthestWins = true
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "As highlights on the book's document in Reader"
    override val oneEntryPerHighlight = true

    // ---- the place Readync last wrote, per document (kept between runs) ----

    private fun written() = io.github.prithirajn.readync.source.BookCopies.appContext?.getSharedPreferences("readwise-reader", android.content.Context.MODE_PRIVATE)

    /** The place Readync last wrote to [id] (0–1) and when (ms), or null. */
    private fun lastWritten(id: String): Pair<Double, Long>? =
        written()?.getString("w:$id", null)?.split('|')?.let { p -> p.getOrNull(0)?.toDoubleOrNull()?.let { it to (p.getOrNull(1)?.toLongOrNull() ?: 0L) } }

    private fun rememberWritten(id: String, progress: Double, percent: Int) {
        written()?.edit()?.putString("w:$id", "$progress|${System.currentTimeMillis()}|$percent")?.apply()
    }

    /** The percentage here that the place last written to [id] stood for. */
    private fun writtenPercent(id: String): Int? = written()?.getString("w:$id", null)?.split('|')?.getOrNull(2)?.toIntOrNull()

    // ---- Reader counts a book by its words, chapter by chapter; readers by its files or characters ----
    // The same percentage is another page there, so places go through the chapters of Reader's own copy
    // (crosspoint-sync 059cdc3). Its chapter lengths are kept, so the book is downloaded once.

    private fun lengths(id: String, d: JSONObject): EpubCfi.Lengths? {
        val kept = written() ?: return null
        kept.getString("m:$id", null)?.let { v ->
            if (!v.startsWith("none|")) return decodeLengths(v)
            if (System.currentTimeMillis() - (v.removePrefix("none|").toLongOrNull() ?: 0L) < 86_400_000L) return null
        }
        if (d.str("category") != "epub") return null
        val url = d.str("raw_source_url") ?: return null
        // The link is Readwise's own, signed; it never gets your token.
        val at = runCatching { java.net.URL(url) }.getOrNull()
        if (at?.protocol != "https" || !at.host.endsWith(".amazonaws.com")) return null
        val got = runCatching { Http.bytes(url, 80_000_000, timeoutMs = 60_000)?.let { EpubCfi.lengths(EpubCfi.open(it)) } }.getOrNull()
            ?.takeIf { it.bytes.sum() > 0 && it.words.sum() > 0 }
        kept.edit().putString("m:$id", got?.let { encodeLengths(it) } ?: "none|${System.currentTimeMillis()}").apply()
        return got
    }

    internal fun encodeLengths(l: EpubCfi.Lengths): String = listOf(l.bytes, l.chars, l.words).joinToString(";") { it.joinToString(",") }
    internal fun decodeLengths(v: String): EpubCfi.Lengths? = v.split(';').map { p -> p.split(',').mapNotNull { it.toLongOrNull() } }
        .takeIf { it.size == 3 && it[0].isNotEmpty() && it[0].size == it[1].size && it[1].size == it[2].size }?.let { EpubCfi.Lengths(it[0], it[1], it[2]) }

    /** How the reader of [document] counts: CrossPoint by the chapters' file sizes, others by their text. */
    private fun mine(document: String, l: EpubCfi.Lengths) = if (Anchors.onCrossPoint?.invoke(document) == true) l.bytes else l.chars

    /** Reader's share [p] as your reader's; as it is at the end, or without Reader's copy. */
    private fun fromReader(link: Link, d: JSONObject, p: Double): Double {
        if (p <= 0.0 || p >= 0.98) return p
        val l = lengths(link.externalId ?: return p, d) ?: return p
        // Under the finish line: only Reader's own 98% ends a book.
        return EpubCfi.reweigh(p, l.words, mine(link.document, l))?.coerceAtMost(0.979) ?: p
    }

    /** Reader still holds what Readync wrote: only its updated_at moved (an edit there, not reading). */
    private fun ours(id: String, progress: Double): Boolean = lastWritten(id)?.let { kotlin.math.abs(it.first - progress) < 0.0005 } == true

    private const val BASE = "https://readwise.io/api/v3"
    private const val MAX_PAGES = 20

    private fun headers(session: Session) = mapOf(
        "Authorization" to "Token ${session.data.str("token") ?: ""}",
        "Content-Type" to "application/json", "Accept" to "application/json",
    )

    override fun signInWithToken(token: String): SignInResult {
        val t = token.trim().removePrefix("Token ").trim()
        val s = Session(JSONObject().put("token", t).toString())
        val r = Http.request("GET", "$BASE/list/?withHtmlContent=false", headers(s))
        if (r.code == 401 || r.code == 403) throw ServiceException("Readwise didn't accept that token")
        checkAnswer(r, name)
        return SignInResult(s.encode(), "Readwise Reader")
    }

    /** What's not archived, cached for a few minutes (Readwise allows 20 requests a minute). */
    private val pools = ConcurrentHashMap<String, Pair<Long, List<RemoteBook>>>()

    private fun pool(session: Session): List<RemoteBook> {
        val key = session.data.str("token") ?: return emptyList()
        pools[key]?.takeIf { System.currentTimeMillis() - it.first < 10 * 60_000 }?.let { return it.second }
        val out = LinkedHashMap<String, RemoteBook>()
        for (category in listOf("epub", "pdf")) {
            var cursor: String? = null
            for (page in 0 until MAX_PAGES * 3) {
                val q = "withHtmlContent=false&category=$category" + (cursor?.let { "&pageCursor=" + Http.enc(it) } ?: "")
                val r = Http.request("GET", "$BASE/list/?$q", headers(session), timeoutMs = 30_000)
                if (r.code == 429) break
                checkAnswer(r, name)
                val o = jsonOrNull(r.body) ?: break
                for (d in o.arr("results")?.objects() ?: emptyList()) {
                    val id = d.str("id") ?: continue
                    // Your highlights and notes are documents there too: not books.
                    if (d.str("category") == "highlight" || d.str("category") == "note") continue
                    val title = d.str("title") ?: continue
                    out.putIfAbsent(id, RemoteBook(id, title, d.str("author") ?: d.str("site_name"), coverUrl = d.str("image_url")))
                }
                cursor = o.str("nextPageCursor") ?: break
            }
        }
        return out.values.toList().also { pools[key] = System.currentTimeMillis() to it }
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = likely(pool(session), title)
    override fun shelfCandidates(session: Session): List<RemoteBook> = pool(session)

    private fun doc(session: Session, link: Link): JSONObject? {
        val id = link.externalId ?: return null
        val r = Http.request("GET", "$BASE/list/?id=${Http.enc(id)}&withHtmlContent=false&withRawSourceUrl=true", headers(session))
        checkAnswer(r, name)
        return jsonOrNull(r.body)?.arr("results")?.optJSONObject(0)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val d = doc(session, link) ?: return RemoteState(null, null)
        val p = fraction(d.num("reading_progress"))
        val id = link.externalId
        val percent = if (p == null || id == null) pct(p) else if (ours(id, p)) writtenPercent(id) ?: pct(p) else pct(fromReader(link, d, p))
        return RemoteState(if (d.str("location") == "archive") ReadStatus.FINISHED else ReadStatus.READING, percent)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val d = doc(session, link) ?: return null
        val p = fraction(d.num("reading_progress")) ?: return null
        // Still the place Readync wrote: nothing read there since (an edit only moved updated_at).
        link.externalId?.let { if (ours(it, p)) return null }
        val at = isoSeconds(d.opt("updated_at")).takeIf { it > 0 } ?: return null
        return RemotePosition(fromReader(link, d, p), d.str("location") == "archive" && p >= 0.98, at)
    }

    /** Your place, as Reader's reading_progress (0–1). A PDF there takes none. */
    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val id = link.externalId ?: return
        val d = doc(session, link) ?: throw SkipException("This document is gone from Readwise Reader")
        if (d.str("category") == "pdf") return
        val whole = percent.coerceIn(0, 100) / 100.0
        val value = if (percent !in 1..97) whole else lengths(id, d)?.let { l ->
            // CrossPoint's exact share when it has one for this place, else the whole percent.
            val f = ExactPositions.of(link.document)?.second?.takeIf { kotlin.math.abs(it - whole) <= 0.011 } ?: whole
            EpubCfi.reweigh(f, mine(link.document, l), l.words)?.coerceAtMost(0.979)
        } ?: whole
        val update = JSONObject().put("id", id).put("reading_progress", value)
        val r = Http.request("PATCH", "$BASE/bulk_update/", headers(session), JSONObject().put("updates", JSONArray().put(update)).toString())
        if (r.code == 207) throw ServiceException("Readwise Reader didn't take the position; will try again")
        checkAnswer(r, name)
        rememberWritten(id, value, percent.coerceIn(0, 100))
    }

    /** One highlight (and its note) on the book's document in Reader; returns its id there. */
    override fun postHighlight(session: Session, link: Link, percent: Int, clip: io.github.prithirajn.readync.source.Clipping, previousId: String?): String? {
        val parent = link.externalId ?: throw SkipException("This book isn't matched in Readwise Reader")
        val text = clip.text.trim().takeIf { it.isNotEmpty() } ?: return null
        val body = JSONObject().put("parent_id", parent).put("content", text).put("saved_using", "readync")
        clip.note?.trim()?.takeIf { it.isNotEmpty() }?.let { body.put("notes", it) }
        val r = Http.request("POST", "$BASE/save/", headers(session) + ("Content-Type" to "application/json"), body.toString())
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("Readwise Reader is rate-limiting; will retry", io.github.prithirajn.readync.net.BusyException.retryAfter(r))
        checkAnswer(r, name)
        return jsonOrNull(r.body)?.str("id")
    }

    override fun postHighlights(session: Session, link: Link, percent: Int, entries: List<io.github.prithirajn.readync.source.Clipping>) {
        for (c in entries.sortedBy { it.createdAt }) postHighlight(session, link, percent, c, null)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val id = link.externalId ?: return
        val update = when (status) {
            ReadStatus.FINISHED -> JSONObject().put("id", id).put("location", "archive").put("seen", true)
            // Read again: back to Later.
            ReadStatus.READING -> JSONObject().put("id", id).put("location", "later")
            else -> return
        }
        val r = Http.request("PATCH", "$BASE/bulk_update/", headers(session), JSONObject().put("updates", JSONArray().put(update)).toString())
        // 207: the one update didn't apply.
        if (r.code == 207) throw ServiceException("Readwise Reader didn't apply the change; will try again")
        checkAnswer(r, name)
        pools.clear()
    }

    // ---- Books you read only in Reader ----

    override val readsLibrary = true

    /**
     * Your Reader books (EPUB and PDF documents) that you've opened: their reading progress and when
     * you last opened them. Archived ones you got through count as finished; archived ones barely
     * started are left out (archiving there is also just tidying up).
     */
    override fun library(session: Session): List<LibraryBook> {
        val out = ArrayList<LibraryBook>()
        for (category in listOf("epub", "pdf")) {
            var cursor: String? = null
            for (page in 0 until MAX_PAGES) {
                val q = "withHtmlContent=false&category=$category" + (cursor?.let { "&pageCursor=" + Http.enc(it) } ?: "")
                val r = Http.request("GET", "$BASE/list/?$q", headers(session), timeoutMs = 30_000)
                checkAnswer(r, name)
                val o = jsonOrNull(r.body) ?: break
                for (d in o.optJSONArray("results").objs()) {
                    val id = d.textOf("id") ?: continue
                    val title = d.textOf("title") ?: continue
                    val p = fraction(d.numOf("reading_progress")) ?: 0.0
                    val archived = d.textOf("location") == "archive"
                    val status = when {
                        p >= 0.98 || (archived && p >= 0.9) -> ReadStatus.FINISHED
                        archived -> null
                        p > 0 -> ReadStatus.READING
                        else -> null
                    } ?: continue
                    val at = isoSeconds(d.opt("last_opened_at")).takeIf { it > 0 } ?: isoSeconds(d.opt("updated_at"))
                    out += LibraryBook(
                        id = id, title = title, author = d.textOf("author"), coverUrl = d.textOf("image_url"),
                        status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else p, updatedAt = at,
                        keys = setOf("reader:$id"),
                        finishedAt = if (status == ReadStatus.FINISHED) (isoSeconds(d.opt("last_moved_at")).takeIf { it > 0 } ?: at) else null,
                        startedAt = isoSeconds(d.opt("first_opened_at")).takeIf { it > 0 },
                        mediaKind = "ebook",
                    )
                }
                cursor = o.textOf("nextPageCursor") ?: break
            }
        }
        return out
    }
}
