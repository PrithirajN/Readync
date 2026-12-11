package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.str
import org.json.JSONObject

/**
 * Storytel (6 Dec): the audiobooks on your Storytel bookshelf and where you are in each, both
 * ways, through the API Storytel's own apps use (as storytel-tui and audiobook-dl do): signed in
 * with your email and password (the password sent the way the apps send it), your listening
 * place read from the bookshelf and set with its bookmark.
 */
object StorytelTracker : Tracker {
    override val id = "storytel"
    override val name = "Storytel"
    override val signInKind = SignInKind.PASSWORD
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own Storytel account: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val bringsPositions = true
    override val beta = true
    override val betaNote = "Beta: Storytel has no public API; this uses the one its apps use, which it can change."
    override val hint = "Your Storytel audiobooks and where you are in them"

    private const val WEB = "https://www.storytel.com"
    private const val API = "https://api.storytel.net"
    private const val UA = "Storytel/24.22 (Android 14; Google Pixel 8 Pro) Release/2288629"

    /** The password as Storytel's apps send it: AES-CBC with their fixed key, in hex. */
    private fun encrypt(password: String): String {
        val c = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec("VQZBJ6TD8M9WBUWT".toByteArray(), "AES"), javax.crypto.spec.IvParameterSpec("joiwef08u23j341a".toByteArray()))
        return c.doFinal(password.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun login(email: String, pwd: String): JSONObject {
        val device = java.util.UUID.randomUUID().toString()
        val r = Http.request("POST", "$WEB/api/login.action?m=1&token=guestsv&userid=-1&version=24.22&terminal=android&locale=en&deviceId=$device&kidsMode=false",
            mapOf("Content-Type" to "application/x-www-form-urlencoded", "User-Agent" to UA, "Accept" to "application/json"),
            Http.form("uid" to email, "pwd" to pwd), timeoutMs = 25_000)
        if (r.code == 401 || r.code == 403) throw AuthException("Storytel didn't accept that email and password" + if (r.body.contains("cloudflare", true)) " (its bot check stopped the app; try again later)" else "")
        checkAnswer(r, name, "signing in")
        return jsonOrNull(r.body)?.optJSONObject("accountInfo")?.takeIf { it.str("singleSignToken") != null || it.str("jwt") != null }
            ?: throw AuthException("Storytel didn't accept that email and password")
    }

    override fun signInWithPassword(email: String, password: String): SignInResult {
        if (email.isBlank() || password.isEmpty()) throw AuthException("Enter your Storytel email and password")
        val pwd = encrypt(password)
        val a = login(email.trim(), pwd)
        // The encrypted password is kept (as the apps keep it) to sign in again when the session runs out.
        val cred = JSONObject().put("email", email.trim()).put("pwd", pwd).put("sso", a.str("singleSignToken")).put("jwt", a.str("jwt"))
        return SignInResult(cred.toString(), a.str("email") ?: email.trim())
    }

    private fun relogin(session: Session) {
        val a = login(session.data.str("email") ?: throw AuthException("Link Storytel again"), session.data.str("pwd") ?: throw AuthException("Link Storytel again"))
        session.put("sso", a.str("singleSignToken"))
        session.put("jwt", a.str("jwt"))
    }

    /** A request with the session's token, signed in again once when Storytel says it's run out. */
    private fun call(session: Session, method: String, url: (String) -> String, body: String? = null): HttpResponse {
        fun go() = Http.request(method, url(session.data.str("sso") ?: ""), mapOf("User-Agent" to UA, "Accept" to "application/json",
            "Authorization" to "Bearer ${session.data.str("jwt") ?: ""}") + (if (body != null) mapOf("Content-Type" to "application/x-www-form-urlencoded") else emptyMap()), body, timeoutMs = 30_000)
        var r = go()
        if (r.code == 401 || r.code == 403 || (r.ok && r.body.contains("\"result\":\"error\"") && r.body.contains("token", true))) { relogin(session); r = go() }
        checkAnswer(r, name)
        return r
    }

    /** A Storytel audiobook: its consumable id, the audiobook's id (bookmarks go by it), title, author, cover, place and length (ms). */
    private class SBook(val id: String, val abookId: String?, val title: String, val author: String?, val cover: String?, val posMs: Long?, val lengthMs: Long?, val updated: Long, val isbn: String?)

    private val library = LibraryCache<List<SBook>>()
    private val lengths = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun books(session: Session): List<SBook> = library.get {
        val o = jsonOrNull(call(session, "GET", { t -> "$WEB/api/getBookShelf.action?token=${Http.enc(t)}" }).body) ?: throw ServiceException("Storytel didn't send your bookshelf")
        o.optJSONArray("books").objs().mapNotNull { e ->
            val b = e.optJSONObject("book") ?: return@mapNotNull null
            val ab = e.optJSONObject("abook") ?: return@mapNotNull null
            val id = b.str("consumableId") ?: b.optString("id").ifBlank { null } ?: return@mapNotNull null
            val title = b.str("name") ?: return@mapNotNull null
            val mark = e.optJSONObject("abookMark")
            val isbn = ab.str("isbn")
            SBook(
                id, ab.optString("id").ifBlank { null }, title,
                b.optJSONArray("authors").objs().mapNotNull { it.str("name") }.joinToString(", ").ifBlank { null },
                isbn?.let { "$WEB/images/$it/640x640/cover.jpg" } ?: b.str("largeCover")?.let { if (it.startsWith("http")) it else "$WEB$it" },
                // The place in microseconds, as the apps keep it.
                mark?.optLong("pos", -1)?.takeIf { it >= 0 }?.div(1000),
                ab.optLong("length", 0).takeIf { it > 0 } ?: ab.optLong("time", 0).takeIf { it > 0 },
                isoSeconds(mark?.opt("insertDate")).takeIf { it > 0 } ?: (mark?.optLong("timestamp", 0)?.takeIf { it > 0 }?.let { if (it > 1e11) it / 1000 else it } ?: 0),
                isbn,
            )
        }
    }

    /** The audiobook's length (ms): from the bookshelf, else its chapters' lengths added up. */
    private fun length(session: Session, b: SBook): Long? = b.lengthMs ?: lengths[b.id] ?: runCatching {
        val o = jsonOrNull(call(session, "GET", { _ -> "$API/playback-metadata/consumable/${b.id}" }).body)
        val f = o?.optJSONArray("formats").objs().firstOrNull { it.str("type") == "abook" }
        (f?.optLong("durationInMilliseconds", 0)?.takeIf { it > 0 } ?: f?.optJSONArray("chapters").objs().sumOf { it.optLong("durationInMilliseconds") }.takeIf { it > 0 })
            ?.also { lengths[b.id] = it }
    }.getOrNull()

    private fun toRemote(b: SBook) = RemoteBook(b.id, b.title, b.author, coverUrl = b.cover, format = "Audiobook")

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = libraryMatches(books(session).map(::toRemote), title, author)
    override fun shelfCandidates(session: Session): List<RemoteBook> = books(session).map(::toRemote)

    private fun book(session: Session, link: Link) = books(session).firstOrNull { it.id == link.externalId }

    private fun fraction(session: Session, b: SBook): Double? {
        val pos = b.posMs ?: return null
        val len = length(session, b) ?: return null
        return (pos.toDouble() / len).coerceIn(0.0, 1.0)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val b = book(session, link) ?: throw SkipException("This audiobook isn't on your Storytel bookshelf any more")
        val f = fraction(session, b)
        return RemoteState(when { f == null -> null; f >= 0.99 -> ReadStatus.FINISHED; f > 0 -> ReadStatus.READING; else -> null }, pct(f))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val b = book(session, link) ?: return null
        val f = fraction(session, b) ?: return null
        return RemotePosition(f, f >= 0.99, b.updated.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000))
    }

    private fun bookmark(session: Session, b: SBook, ms: Long) {
        val abook = b.abookId ?: throw SkipException("Storytel didn't say which audiobook this is")
        call(session, "POST", { _ -> "$WEB/api/setABookmark.action" }, Http.form("token" to (session.data.str("sso") ?: ""), "bookId" to abook, "pos" to (ms * 1000).toString(), "type" to "1"))
        library.clear()
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val b = book(session, link) ?: throw SkipException("This audiobook isn't on your Storytel bookshelf")
        val len = length(session, b) ?: throw SkipException("Storytel didn't say how long this audiobook is")
        val ms = (len * percent.coerceIn(0, 100) / 100.0).toLong()
        if (b.posMs != null && Math.abs(b.posMs - ms) < 15_000) return
        bookmark(session, b, ms)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status != ReadStatus.FINISHED) return
        val b = book(session, link) ?: return
        val len = length(session, b) ?: return
        if (fraction(session, b)?.let { it >= 0.99 } == true) return
        bookmark(session, b, len)
    }

    override val readsLibrary = true

    override fun library(session: Session): List<LibraryBook> = books(session).filter { (it.posMs ?: 0) > 0 }.map { b ->
        val f = runCatching { fraction(session, b) }.getOrNull()
        LibraryBook(
            id = b.id, title = b.title, author = b.author, coverUrl = b.cover,
            status = if ((f ?: 0.0) >= 0.99) ReadStatus.FINISHED else ReadStatus.READING, fraction = f, updatedAt = b.updated,
            keys = setOfNotNull("storytel:${b.id}", b.isbn?.let { "isbn:$it" }), mediaKind = "audiobook",
        )
    }
}
