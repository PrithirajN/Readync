package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Storyteller (storyteller.sh, 23 Dec), a self-hosted server for ebooks with synced narration, through
 * its own API (/api/v2, as its apps and its KOReader plugin use it): your books there, your place in
 * each (read or listened: the server keeps one place for both) and its reading statuses, both ways.
 * Signed in with your Storyteller username and password (POST /api/v2/token); the token it gives
 * has no refresh, so a new one is asked for when it runs out.
 *
 * A place sent there is a Readium locator: the book's chapter file and how far into it. Worked out
 * from CrossPoint's exact place and the book's copy on this phone, so it lands where you are only when
 * Storyteller's book is the same edition (it keeps the original's files).
 */
private val RX_FRAGMENT = Regex("""DocFragment\[(\d+)]""")

object StorytellerTracker : Tracker {
    override val id = "storyteller"
    override val name = "Storyteller"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = "Your place both ways with your Storyteller server, read or listened"
    override val bringsPositions = true
    override val readsLibrary = true
    override val beta = true
    override val betaNote = "Beta: a place goes to Storyteller only for books whose file is on this phone (from CrossPoint), and lands exactly when Storyteller has the same edition."
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://storyteller.example.com",
        userLabel = "Username or email",
        secretLabel = "Password",
        help = "Your Storyteller server's address, and the username (or email) and password you sign in to it with.",
        keptNote = "Stored encrypted on this phone, to sign in again when Storyteller's sign-in runs out.",
    )

    private fun base(session: Session) = session.data.optString("server").takeIf { it.isNotBlank() } ?: throw AuthException("Link Storyteller again")

    private fun token(server: String, user: String, password: String): Pair<String, Long> {
        val body = "usernameOrEmail=" + Http.enc(user) + "&password=" + Http.enc(password)
        val r = Http.request("POST", "$server/api/v2/token", mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"), body, timeoutMs = 20_000)
        if (r.code == 401) throw ServiceException("Storyteller didn't accept that username and password")
        if (r.code == 404) throw ServiceException("No Storyteller there (HTTP 404); is that its address?")
        checkAnswer(r, name)
        val o = jsonOrNull(r.body) ?: throw ServiceException("Storyteller answered with something unexpected")
        val t = o.optString("access_token").takeIf { it.isNotBlank() } ?: throw ServiceException("Storyteller gave no sign-in")
        val expires = o.optLong("expires_in", 0L).takeIf { it > 0 }?.let { System.currentTimeMillis() / 1000 + it - 300 } ?: Long.MAX_VALUE
        return t to expires
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val (t, exp) = token(b, user.trim(), secret)
        val s = Session(JSONObject().put("server", b).put("user", user.trim()).put("password", secret).put("token", t).put("exp", exp).toString())
        call(s, "GET", "/api/v2/statuses")
        return SignInResult(s.encode(), user.trim())
    }

    /** A request with the kept sign-in; a new one asked for when it ran out or was refused. */
    private fun call(session: Session, method: String, path: String, body: String? = null): HttpResponse {
        val b = base(session)
        fun fresh() {
            val (t, exp) = token(b, session.data.optString("user"), session.data.optString("password").takeIf { it.isNotEmpty() } ?: throw AuthException("Link Storyteller again"))
            session.put("token", t); session.put("exp", exp)
        }
        if (session.data.optString("token").isBlank() || System.currentTimeMillis() / 1000 > session.data.optLong("exp", Long.MAX_VALUE)) fresh()
        fun send() = Http.request(method, b + path, mapOf("Authorization" to "Bearer " + session.data.optString("token"), "Accept" to "application/json", "Content-Type" to "application/json"), body, timeoutMs = 30_000)
        var r = send()
        if (r.code == 401) { fresh(); r = send() }
        if (r.code == 401) throw AuthException("Storyteller didn't accept the sign-in; link it again")
        return r
    }

    // ---- books ----

    private val pools = ConcurrentHashMap<String, Pair<Long, List<JSONObject>>>()

    private fun all(session: Session, fresh: Boolean = false): List<JSONObject> {
        val key = base(session) + "|" + session.data.optString("user")
        if (!fresh) pools[key]?.takeIf { System.currentTimeMillis() - it.first < 5 * 60_000 }?.let { return it.second }
        val r = call(session, "GET", "/api/v2/books")
        checkAnswer(r, name)
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: jsonOrNull(r.body)?.optJSONArray("books") ?: JSONArray()
        val out = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        return out.also { pools[key] = System.currentTimeMillis() to it }
    }

    private fun idOf(b: JSONObject) = b.optString("uuid").takeIf { it.isNotBlank() } ?: b.opt("id")?.toString()
    private fun authorOf(b: JSONObject): String? = b.optJSONArray("authors")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }.joinToString(", ").takeIf { it.isNotBlank() }
    }
    private fun remote(b: JSONObject) = RemoteBook(idOf(b) ?: "", b.optString("title"), authorOf(b))

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> =
        likely(all(session).filter { idOf(it) != null && it.optString("title").isNotBlank() }.map(::remote), title)

    override fun shelfCandidates(session: Session): List<RemoteBook> = all(session).filter { idOf(it) != null }.map { remote(it).copy(onShelf = true) }

    private fun book(session: Session, link: Link): JSONObject? {
        val id = link.externalId ?: return null
        val r = call(session, "GET", "/api/v2/books/" + Http.enc(id))
        if (r.code == 404) return null
        checkAnswer(r, name)
        return jsonOrNull(r.body)
    }

    private fun statusOf(b: JSONObject): ReadStatus? = when (b.optJSONObject("status")?.optString("name")?.lowercase()?.trim()) {
        "to read", "to-read", "want to read" -> ReadStatus.TO_READ
        "reading", "currently reading" -> ReadStatus.READING
        "read", "finished" -> ReadStatus.FINISHED
        else -> null
    }

    /** The place in a book (0–1) and when it was set (unix s), from its locator. */
    private fun placeOf(b: JSONObject): Pair<Double, Long>? {
        val p = b.optJSONObject("position") ?: return null
        val loc = p.opt("locator").let { it as? JSONObject ?: (it as? String)?.let { s -> jsonOrNull(s) } } ?: return null
        val f = loc.optJSONObject("locations")?.let { if (it.has("totalProgression")) it.optDouble("totalProgression") else null } ?: return null
        val ts = p.optLong("timestamp", 0L).let { if (it > 100_000_000_000L) it / 1000 else it }.takeIf { it > 0 } ?: isoSeconds(p.opt("updatedAt"))
        return fraction(f)?.let { it to ts }
    }

    override fun state(session: Session, link: Link): RemoteState {
        val b = book(session, link) ?: return RemoteState(null, null)
        return RemoteState(statusOf(b), pct(placeOf(b)?.first))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val b = book(session, link) ?: return null
        val (f, at) = placeOf(b) ?: return null
        if (at <= 0) return null
        // A place this app put there isn't brought back.
        val mine = session.data.optJSONObject("sent")?.optJSONObject(link.externalId ?: "")
        if (mine != null && mine.optLong("at") == at) return null
        return RemotePosition(f, statusOf(b) == ReadStatus.FINISHED || f >= 0.995, at)
    }

    /** The place as a Readium locator Storyteller keeps: the chapter file from CrossPoint's exact place, how far into it, and into the book. */
    private fun locator(document: String, percent: Double): JSONObject? {
        val (xp, f) = ExactPositions.of(document) ?: return null
        val n = RX_FRAGMENT.find(xp)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val bytes = Anchors.phoneCopy(document) ?: return null
        val epub = io.github.prithirajn.readync.source.EpubText.open(bytes) ?: return null
        val href = epub.spine.getOrNull(n - 1) ?: return null
        val ch = epub.chapter(n - 1)
        val inChapter = ch?.let { c -> c.offsetOf(xp)?.let { o -> if (c.length > 0) (o.toDouble() / c.length).coerceIn(0.0, 1.0) else 0.0 } } ?: 0.0
        return JSONObject()
            .put("href", href)
            .put("type", "application/xhtml+xml")
            .put("locations", JSONObject().put("progression", inChapter).put("totalProgression", f.takeIf { it > 0 } ?: percent))
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val id = link.externalId ?: return
        val f = percent.coerceIn(0, 100) / 100.0
        val loc = locator(link.document, f) ?: if (percent in 1..99) throw SkipException("Storyteller keeps places inside the book, which come from CrossPoint books with their file on this phone") else return
        val ts = System.currentTimeMillis()
        val r = call(session, "POST", "/api/v2/books/" + Http.enc(id) + "/positions", JSONObject().put("locator", loc).put("timestamp", ts).toString())
        // A newer place there (read or listened since): left as it is; it comes back here.
        if (r.code == 409) return
        if (r.code == 404) throw SkipException("This book is gone from Storyteller")
        checkAnswer(r, name, authOn403 = false)
        val sent = session.data.optJSONObject("sent") ?: JSONObject()
        session.put("sent", sent.put(id, JSONObject().put("at", ts / 1000)))
    }

    /** Storyteller's statuses for this user, by name (they can be renamed or added to there). */
    private fun statusIds(session: Session): Map<String, String> {
        val r = call(session, "GET", "/api/v2/statuses")
        checkAnswer(r, name)
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
            val uuid = o.optString("uuid").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            o.optString("name").lowercase().trim() to uuid
        }.toMap()
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val id = link.externalId ?: return
        val names = when (status) {
            ReadStatus.TO_READ -> listOf("to read", "to-read", "want to read")
            ReadStatus.READING -> listOf("reading", "currently reading")
            ReadStatus.FINISHED -> listOf("read", "finished")
            else -> return
        }
        val ids = statusIds(session)
        val uuid = names.firstNotNullOfOrNull { ids[it] } ?: return
        val r = call(session, "PUT", "/api/v2/books/" + Http.enc(id) + "/status", JSONObject().put("status", uuid).toString())
        checkAnswer(r, name, authOn403 = false)
        pools.clear()
    }

    override fun library(session: Session): List<LibraryBook> = all(session, fresh = true).mapNotNull { b ->
        val id = idOf(b) ?: return@mapNotNull null
        val title = b.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val place = placeOf(b)
        val status = statusOf(b) ?: if ((place?.first ?: 0.0) > 0) ReadStatus.READING else return@mapNotNull null
        LibraryBook(
            id = id, title = title, author = authorOf(b), coverUrl = null,
            status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else place?.first,
            updatedAt = place?.second ?: isoSeconds(b.opt("updatedAt")),
            keys = setOf("storyteller:$id"),
            mediaKind = if (b.optJSONObject("ebook") == null && b.optJSONObject("readaloud") == null && b.optJSONObject("audiobook") != null) "audiobook" else "ebook",
        )
    }
}
