package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.long
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""(?i)^(vol(ume)?\.?|chapter|ch\.?|#|issue|book)?\s*\d+(\.\d+)?$""")

/**
 * Komga, your own comics and book server (komga.org): your place both ways, through the KOReader
 * sync routes Komga serves (<server>/koreader, Komga 1.23 or later), which know a book by the same
 * document hash CrossPoint's binary matching uses, so nothing is matched. The user needs Komga's
 * KOREADER_SYNC role and the library's "KOReader hashes" on. Komga keeps a reflowable EPUB's place
 * at the start of its chapter (pre-paginated books and comics to the page), so a place from Komga
 * is the chapter you were in. Komga keeps no highlights or bookmarks.
 */
object KomgaTracker : Tracker {
    override val id = "komga"
    override val name = "Komga"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val matchesByDocument = true
    override val bringsPositions = true
    override val hint = "Syncs your place with your Komga library"
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://komga.example.com",
        userLabel = null,
        secretLabel = "API key",
        secretIsPassword = false,
        help = "Your Komga server's address, and an API key (My Account › API keys). Your Komga user needs the KOReader Sync role, and the library \"Compute hash for KOReader\" turned on (Libraries › Edit › Options).",
        keptNote = "The key is stored encrypted on this phone; delete it in Komga to cut this off.",
    )

    private const val DEVICE = "Readync"
    private const val ACCEPT = "application/vnd.koreader.v1+json"

    private fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link Komga again")
    private fun key(session: Session) = session.data.str("key") ?: throw AuthException("Link Komga again")
    // KOReader's routes: the API key is the username; Komga doesn't look at the password.
    private fun koHeaders(session: Session) = mapOf(
        "x-auth-user" to key(session), "x-auth-key" to md5Hex("readync"),
        "Accept" to ACCEPT, "Content-Type" to "application/json",
    )

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val k = secret.trim()
        val me = Http.request("GET", "$b/api/v2/users/me", mapOf("X-API-Key" to k, "Accept" to "application/json"))
        if (me.code == 401 || me.code == 403) throw ServiceException("Komga didn't accept that API key")
        if (!me.ok) throw ServiceException("The server answered HTTP ${me.code}; is that your Komga address?")
        val o = jsonOrNull(me.body)
        val roles = o?.optJSONArray("roles")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        // Komga gives admins no role by default: KOReader Sync has to be ticked, admin or not.
        if (roles.isNotEmpty() && roles.none { it.equals("KOREADER_SYNC", true) }) {
            throw ServiceException("This Komga user doesn't have the KOReader Sync role (Server settings › Users › edit the user's roles; admins need it ticked too)")
        }
        val cred = JSONObject().put("server", b).put("key", k)
        return SignInResult(cred.toString(), (o?.str("email")?.let { "$it @ " } ?: "") + b.removePrefix("https://").removePrefix("http://"))
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = emptyList()

    private fun progress(session: Session, link: Link): JSONObject? {
        // Komga keeps KOReader hashes in lower case.
        val r = Http.request("GET", base(session) + "/koreader/syncs/progress/" + link.document.lowercase(), koHeaders(session), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("Komga didn't accept the API key; link Komga again")
        if (r.code == 403) throw AuthException("This Komga user needs the KOReader Sync role")
        // 409: two books in Komga with the same file, so Komga can't tell which.
        if (r.code == 404 || r.code == 400 || r.code == 409) return null
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)?.takeIf { it.str("document") != null || it.num("percentage") != null }
    }

    override fun state(session: Session, link: Link): RemoteState {
        val p = progress(session, link) ?: return RemoteState(null, null)
        val f = fraction(p.num("percentage"))
        return RemoteState(if ((f ?: 0.0) >= 0.99) ReadStatus.FINISHED else ReadStatus.READING, pct(f))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    /**
     * Komga's KOReader routes give no time with a place, so a place is dated when it's first seen
     * changed here; one this app put there (its device name) isn't brought back.
     */
    override fun position(session: Session, link: Link): RemotePosition? {
        val p = progress(session, link) ?: return null
        val f = fraction(p.num("percentage")) ?: return null
        if (p.str("device") == DEVICE) return null
        p.long("timestamp")?.takeIf { it > 0 }?.let { return RemotePosition(f, f >= 0.99, it) }
        val seen = session.data.optJSONObject("seen") ?: JSONObject()
        val was = seen.optJSONObject(link.document)
        if (was != null && Math.abs(was.optDouble("f", -1.0) - f) < 1e-4) return RemotePosition(f, f >= 0.99, was.optLong("at"))
        val at = System.currentTimeMillis() / 1000
        session.put("seen", seen.put(link.document, JSONObject().put("f", f).put("at", at)))
        return RemotePosition(f, f >= 0.99, at)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val exact = ExactPositions.of(link.document)
        // Komga takes a place it can map to a chapter; without CrossPoint's exact place, the share alone.
        val body = JSONObject()
            .put("document", link.document.lowercase())
            .put("progress", exact?.first ?: "/body/DocFragment[1].0")
            .put("percentage", exact?.second ?: (percent.coerceIn(0, 100) / 100.0))
            .put("device", DEVICE)
            .put("device_id", "readync")
        if (exact == null && percent in 1..99) throw SkipException("Komga keeps places by chapter, which come from CrossPoint books")
        val r = Http.request("PUT", base(session) + "/koreader/syncs/progress", koHeaders(session), body.toString(), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("Komga didn't accept the API key; link Komga again")
        if (r.code == 404) throw SkipException("Komga doesn't know this book (turn on KOReader hashes for its library)")
        if (r.code == 409) throw SkipException("Komga has two copies of this book's file, so it can't tell which to update")
        checkAnswer(r, name, authOn403 = false)
    }

    /** A finished book is its last place, which Komga marks read. */
    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status != ReadStatus.FINISHED) return
        val body = JSONObject().put("document", link.document.lowercase()).put("progress", "/body/DocFragment[1].0").put("percentage", 1.0)
            .put("device", DEVICE).put("device_id", "readync")
        ExactPositions.of(link.document)?.let { body.put("progress", it.first) }
        val r = Http.request("PUT", base(session) + "/koreader/syncs/progress", koHeaders(session), body.toString(), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("Komga didn't accept the API key; link Komga again")
        if (r.code != 404) checkAnswer(r, name, authOn403 = false)
    }

    // ---- Books you read only in Komga ----

    override val readsLibrary = true

    /**
     * Your Komga reading, through its own API (the same key): books in progress and read, newest
     * first, with the page you're on. A volume named only by its number gets its series' name.
     */
    override fun library(session: Session): List<LibraryBook> {
        val h = mapOf("X-API-Key" to key(session), "Accept" to "application/json", "Content-Type" to "application/json")
        val q = "sort=readProgress.readDate,desc&size=100"
        var r = Http.request("GET", base(session) + "/api/v1/books?read_status=IN_PROGRESS&read_status=READ&$q", h, timeoutMs = 30_000)
        // Newer Komga lists books by a search condition instead.
        if (r.code == 404 || r.code == 405) {
            val cond = JSONObject().put("condition", JSONObject().put("anyOf", JSONArray()
                .put(JSONObject().put("readStatus", JSONObject().put("operator", "is").put("value", "IN_PROGRESS")))
                .put(JSONObject().put("readStatus", JSONObject().put("operator", "is").put("value", "READ")))))
            r = Http.request("POST", base(session) + "/api/v1/books/list?$q", h, cond.toString(), timeoutMs = 30_000)
        }
        if (r.code == 401) throw AuthException("Komga didn't accept the API key; link Komga again")
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)?.optJSONArray("content").objs().mapNotNull { b ->
            val id = b.textOf("id") ?: return@mapNotNull null
            val meta = b.optJSONObject("metadata")
            var title = meta?.textOf("title") ?: b.textOf("name") ?: return@mapNotNull null
            val series = b.textOf("seriesTitle")
            if (series != null && RX_1.matches(title)) title = "$series, $title"
            val rp = b.optJSONObject("readProgress") ?: return@mapNotNull null
            val pages = b.optJSONObject("media")?.optInt("pagesCount") ?: 0
            val done = rp.optBoolean("completed")
            val f = if (done) 1.0 else if (pages > 0) (rp.optInt("page").toDouble() / pages).coerceIn(0.0, 1.0) else null
            if (!done && (f ?: 0.0) <= 0.0) return@mapNotNull null
            val at = isoSeconds(rp.opt("readDate")).takeIf { it > 0 } ?: isoSeconds(rp.opt("lastModified"))
            val authors = meta?.optJSONArray("authors").objs()
            val author = (authors.filter { (it.textOf("role") ?: "").lowercase() in setOf("writer", "author") }.ifEmpty { authors })
                .mapNotNull { it.textOf("name") }.distinct().joinToString(", ").ifEmpty { null }
            val profile = b.optJSONObject("media")?.textOf("mediaProfile")
            LibraryBook(
                id = id, title = title, author = author, coverUrl = null,
                status = if (done) ReadStatus.FINISHED else ReadStatus.READING,
                fraction = f, updatedAt = at,
                keys = setOfNotNull("komga:$id", meta?.textOf("isbn")?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 }?.let { "isbn:$it" }),
                finishedAt = if (done) at.takeIf { it > 0 } else null,
                pageCount = if (profile == "EPUB") null else pages.takeIf { it > 0 },
                mediaKind = if (profile == "EPUB" || profile == "PDF") "ebook" else "comic",
            )
        }
    }
}
