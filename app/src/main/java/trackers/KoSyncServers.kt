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
import org.json.JSONObject

/**
 * Book servers that keep your place through KOReader's sync routes (6 Dec): BookLore and
 * Calibre-Web Automated. Both know a book by the same document hash CrossPoint's binary matching
 * uses, so nothing is matched by title; they differ in where the routes are and how they're
 * signed in to.
 */
abstract class KoSyncServer : Tracker {
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val matchesByDocument = true
    override val bringsPositions = true

    /** Where KOReader's routes are on the server ("/api/koreader", "/kosync"). */
    protected abstract val routes: String

    /** The same for a signed-in [session] (Stump puts your key in it). */
    protected open fun routes(session: Session): String = routes

    /** The sign-in headers for the routes, from what's kept. */
    protected abstract fun auth(session: Session): Map<String, String>

    private val DEVICE = "Readync"

    protected fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link $name again")
    private fun headers(session: Session) = auth(session) + mapOf("Accept" to "application/vnd.koreader.v1+json", "Content-Type" to "application/json")

    /** Checks a sign-in against the server: a made-up book's place is asked for (not found, but signed in). */
    protected fun verifySignIn(b: String, h: Map<String, String>, routes: String = this.routes) {
        val r = Http.request("GET", "$b$routes/users/auth", h + ("Accept" to "application/vnd.koreader.v1+json"), timeoutMs = 20_000)
        if (r.code == 401 || r.code == 403) throw ServiceException("$name didn't accept that sign-in" + (serverReason(r.body)?.let { " ($it)" } ?: ""))
        if (r.ok) return
        // Servers without the auth route: a place for a book that isn't there.
        val p = Http.request("GET", "$b$routes/syncs/progress/00000000000000000000000000000000", h + ("Accept" to "application/vnd.koreader.v1+json"), timeoutMs = 20_000)
        if (p.code == 401 || p.code == 403) throw ServiceException("$name didn't accept that sign-in")
        if (p.code !in setOf(200, 404, 400) && !p.body.contains("document", true)) throw ServiceException("The server answered HTTP ${p.code}; is that your $name address, with KOReader sync on?")
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = emptyList()

    private fun progress(session: Session, link: Link): JSONObject? {
        val r = Http.request("GET", base(session) + routes(session) + "/syncs/progress/" + link.document.lowercase(), headers(session), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("$name didn't accept the sign-in; link it again")
        if (r.code == 404 || r.code == 400 || r.code == 409 || r.code == 403) return null
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)?.takeIf { it.str("document") != null || it.num("percentage") != null }
    }

    override fun state(session: Session, link: Link): RemoteState {
        val p = progress(session, link) ?: return RemoteState(null, null)
        val f = fraction(p.num("percentage"))
        return RemoteState(if ((f ?: 0.0) >= 0.99) ReadStatus.FINISHED else ReadStatus.READING, pct(f))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    /** A place from the server; one this app put there isn't brought back. Dated by the server, or when first seen changed. */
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

    private fun put(session: Session, link: Link, percentage: Double) {
        val exact = ExactPositions.of(link.document)
        val body = JSONObject()
            .put("document", link.document.lowercase())
            .put("progress", exact?.first ?: "/body/DocFragment[1].0")
            .put("percentage", exact?.second ?: percentage)
            .put("device", DEVICE)
            .put("device_id", "readync")
        val r = Http.request("PUT", base(session) + routes(session) + "/syncs/progress", headers(session), body.toString(), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("$name didn't accept the sign-in; link it again")
        if (r.code == 404) throw SkipException("$name doesn't have this book's file (the same file, so its fingerprint matches)")
        if (r.code == 403) throw SkipException("$name refused the place: this user needs KOReader sync allowed")
        checkAnswer(r, name, authOn403 = false)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        if (ExactPositions.of(link.document) == null && percent in 1..99) throw SkipException("$name keeps places inside the book, which come from CrossPoint books")
        put(session, link, percent.coerceIn(0, 100) / 100.0)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status == ReadStatus.FINISHED) put(session, link, 1.0)
    }
}

/**
 * BookLore (booklore.org), a self-hosted book library: KOReader sync at <server>/api/koreader,
 * signed in with the KOReader username and password made in BookLore (Settings › Device), sent as
 * KOReader does (the password's MD5). The user needs the KOReader Sync permission.
 */
object BookLoreTracker : KoSyncServer() {
    override val id = "booklore"
    // Grimmory, BookLore's community fork, keeps the same KOReader sync (same routes, sign-in and file fingerprint).
    override val name = "Grimmory / BookLore"
    override val hint = "Syncs your place with your Grimmory or BookLore library"
    override val routes = "/api/koreader"
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://grimmory.example.com",
        userLabel = "KOReader username",
        secretLabel = "KOReader password",
        help = "Your Grimmory (or BookLore) address, and the KOReader username and password made there (Settings › Device; turn KOReader Sync on there). Your user needs the KOReader Sync permission (Settings › Users). The book must be the same file there as on your CrossPoint.",
        keptNote = "Stored encrypted on this phone; change the KOReader password in Grimmory to cut this off.",
    )

    override fun auth(session: Session) = mapOf(
        "x-auth-user" to (session.data.str("user") ?: throw AuthException("Link BookLore again")),
        "x-auth-key" to (session.data.str("key") ?: throw AuthException("Link BookLore again")),
    )

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val u = user.trim()
        val key = md5Hex(secret)
        verifySignIn(b, mapOf("x-auth-user" to u, "x-auth-key" to key))
        return SignInResult(JSONObject().put("server", b).put("user", u).put("key", key).toString(), "$u @ " + b.removePrefix("https://").removePrefix("http://"))
    }
}

/**
 * Calibre-Web Automated (CWA), Calibre-Web with extras: its KOReader sync at <server>/kosync,
 * signed in with your CWA username and password (plain HTTP Basic, which CWA uses instead of
 * KOReader's MD5 key). Plain Calibre-Web has no KOReader sync; CWA 3.1 or later does.
 */
object CalibreWebTracker : KoSyncServer() {
    override val id = "calibreweb"
    override val name = "Calibre-Web"
    override val hint = "Syncs your place with Calibre-Web Automated"
    override val routes = "/kosync"
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://calibre.example.com",
        userLabel = "Username",
        secretLabel = "Password",
        help = "Your Calibre-Web Automated address and your own username and password there. Needs CWA 3.1 or later (its KOReader sync, at /kosync); plain Calibre-Web doesn't keep KOReader places. The book must be the same file in Calibre-Web as on your CrossPoint.",
        keptNote = "Stored encrypted on this phone; change your Calibre-Web password to cut this off.",
    )

    override fun auth(session: Session) = mapOf(
        "Authorization" to "Basic " + (session.data.str("basic") ?: throw AuthException("Link Calibre-Web again")),
    )

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val basic = java.util.Base64.getEncoder().encodeToString("${user.trim()}:$secret".toByteArray(Charsets.UTF_8))
        verifySignIn(b, mapOf("Authorization" to "Basic $basic"))
        return SignInResult(JSONObject().put("server", b).put("basic", basic).toString(), "${user.trim()} @ " + b.removePrefix("https://").removePrefix("http://"))
    }
}

/**
 * Stump (stumpapp.dev), a self-hosted comics and books server: KOReader sync at
 * <server>/koreader/<API key>, the key made in Stump (Settings › API keys) standing for the
 * sign-in. Needs Stump's KOReader sync turned on (enable_koreader_sync) and KOReader hashes made
 * for the library (a scan with "generate KOReader hashes").
 */
object StumpTracker : KoSyncServer() {
    override val id = "stump"
    override val name = "Stump"
    override val hint = "Syncs your place with your Stump server"
    override val routes = "/koreader"
    override fun routes(session: Session) = "/koreader/" + (session.data.str("key") ?: throw AuthException("Link Stump again"))
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://stump.example.com",
        userLabel = null,
        secretLabel = "API key",
        help = "Your Stump address and an API key made in Stump (Settings › API keys) with KOReader sync allowed. Stump's KOReader sync has to be on (STUMP_ENABLE_KOREADER_SYNC=true), and the library scanned with KOReader hashes. The book must be the same file in Stump as on your CrossPoint.",
        keptNote = "Stored encrypted on this phone; delete the key in Stump to cut this off.",
    )

    // Stump goes by the key in the address; KOReader's own headers are sent as it would (ignored).
    override fun auth(session: Session) = mapOf("x-auth-user" to "readync", "x-auth-key" to md5Hex("readync"))

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val key = secret.trim()
        if (key.isEmpty()) throw AuthException("Enter the API key made in Stump")
        verifySignIn(b, mapOf("x-auth-user" to "readync", "x-auth-key" to md5Hex("readync")), "/koreader/$key")
        return SignInResult(JSONObject().put("server", b).put("key", key).toString(), b.removePrefix("https://").removePrefix("http://"))
    }
}
