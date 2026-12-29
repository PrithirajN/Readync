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
 * PocketBook Cloud (6 Dec): the books on your PocketBook e-reader and in the PocketBook app, with
 * where you are in each, from PocketBook's cloud (the API its own apps use). Read only: places
 * come in and move your other trackers; PocketBook keeps its own.
 */
object PocketBookTracker : Tracker {
    override val id = "pocketbook"
    override val name = "PocketBook"
    override val signInKind = SignInKind.PASSWORD
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Nothing is sent to PocketBook."
    override val readsProgress = false
    override val statuses = emptySet<ReadStatus>()
    override val writes = false
    override val bringsPositions = true
    override val hint = "Brings in where you are on your PocketBook"

    private const val API = "https://cloud.pocketbook.digital/api/v1.0"
    // PocketBook's own app's client (public in its apps, as other PocketBook Cloud clients use it).
    private const val CLIENT_ID = "qNAx1RDb"
    private const val CLIENT_SECRET = "K3YYSjCgDJNoWKdGVOyO1mrROp3MMZqqRNXNXTmh"

    /** Signs in with each PocketBook shop your email is with until one takes the password. */
    override fun signInWithPassword(email: String, password: String): SignInResult {
        if (email.isBlank() || password.isEmpty()) throw AuthException("Enter your PocketBook Cloud email and password")
        val p = Http.request("GET", "$API/auth/login?" + Http.form("client_id" to CLIENT_ID, "client_secret" to CLIENT_SECRET, "username" to email.trim()), mapOf("Accept" to "application/json"))
        checkAnswer(p, name, "finding your account")
        val providers = jsonOrNull(p.body)?.optJSONArray("providers").objs()
        if (providers.isEmpty()) throw AuthException("PocketBook Cloud has no account with that email")
        for (pr in providers) {
            val alias = pr.str("alias") ?: continue
            val r = Http.request("POST", "$API/auth/login/$alias", mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
                Http.form("shop_id" to pr.optString("shop_id"), "username" to email.trim(), "password" to password, "client_id" to CLIENT_ID, "client_secret" to CLIENT_SECRET, "grant_type" to "password"))
            if (!r.ok) continue
            val t = jsonOrNull(r.body)?.takeIf { it.str("access_token") != null } ?: continue
            val cred = JSONObject().put("access", t.str("access_token")).put("refresh", t.str("refresh_token")).put("alias", alias).put("shop", pr.optString("shop_id"))
                .put("expires", System.currentTimeMillis() / 1000 + t.optLong("expires_in", 86_400))
            return SignInResult(cred.toString(), "${email.trim()} (${pr.str("name") ?: alias})")
        }
        throw AuthException("PocketBook Cloud didn't accept that password")
    }

    private fun access(session: Session): String =
        Renewals.run(id, session, "refresh", listOf("access", "refresh", "expires")) { accessNow(session) }

    private fun accessNow(session: Session): String {
        if (session.data.optLong("expires") - 600 > System.currentTimeMillis() / 1000) return session.data.str("access") ?: throw AuthException("Link PocketBook again")
        val r = Http.request("POST", "$API/auth/renew-token", mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
            Http.form("refresh_token" to (session.data.str("refresh") ?: throw AuthException("Link PocketBook again")), "client_id" to CLIENT_ID, "client_secret" to CLIENT_SECRET, "grant_type" to "refresh_token"))
        val t = if (r.ok) jsonOrNull(r.body)?.takeIf { it.str("access_token") != null } else null
        // No renewal (the route differs by account): the token as it is, until PocketBook refuses it.
        if (t == null) return session.data.str("access") ?: throw AuthException("Link PocketBook again")
        session.put("access", t.str("access_token"))
        t.str("refresh_token")?.let { session.put("refresh", it) }
        session.put("expires", System.currentTimeMillis() / 1000 + t.optLong("expires_in", 86_400))
        return t.str("access_token")!!
    }

    private fun call(session: Session, path: String): HttpResponse {
        val r = Http.request("GET", API + path, mapOf("Authorization" to "Bearer ${access(session)}", "Accept" to "application/json"), timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("PocketBook's sign-in ran out; link PocketBook again")
        checkAnswer(r, name)
        return r
    }

    private class PBook(val id: String, val title: String, val author: String?, val cover: String?, val percent: Int?, val status: String?, val updated: Long, val audio: Boolean)

    private val library = LibraryCache<List<PBook>>()

    private fun books(session: Session): List<PBook> = library.get {
        val out = ArrayList<PBook>()
        var offset = 0
        while (offset < 3000) {
            val o = jsonOrNull(call(session, "/books?limit=200" + if (offset > 0) "&offset=$offset" else "").body) ?: break
            val items = o.optJSONArray("items").objs()
            for (b in items) {
                val id = b.str("fast_hash") ?: b.str("id") ?: continue
                val m = b.optJSONObject("metadata")
                val title = m?.str("title") ?: b.str("title") ?: b.str("name")?.substringBeforeLast('.') ?: continue
                val pos = b.optJSONObject("read_position") ?: b.optJSONObject("position")
                val pct = b.optInt("read_percent", -1).takeIf { it >= 0 } ?: pos?.optInt("percent", -1)?.takeIf { it >= 0 } ?: b.str("percent")?.toIntOrNull()
                out += PBook(
                    id, title, m?.str("authors"),
                    m?.optJSONArray("cover").objs().maxByOrNull { it.optInt("width") }?.str("path"),
                    pct, b.str("read_status"), isoSeconds(pos?.opt("updated")).takeIf { it > 0 } ?: isoSeconds(b.opt("mtime")),
                    b.optBoolean("isAudioBook"),
                )
            }
            if (items.size < 200) break
            offset += items.size
        }
        out
    }

    private fun toRemote(b: PBook) = RemoteBook(b.id, b.title, b.author, coverUrl = b.cover, format = if (b.audio) "Audiobook" else "PocketBook")

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = libraryMatches(books(session).map(::toRemote), title, author)
    override fun shelfCandidates(session: Session): List<RemoteBook> = books(session).map(::toRemote)

    private fun book(session: Session, link: Link) = books(session).firstOrNull { it.id == link.externalId }

    private fun statusOf(b: PBook) = when {
        b.status == "read" || (b.percent ?: 0) >= 100 -> ReadStatus.FINISHED
        b.status == "reading" || (b.percent ?: 0) > 0 -> ReadStatus.READING
        else -> null
    }

    override fun state(session: Session, link: Link): RemoteState {
        val b = book(session, link) ?: throw SkipException("This book isn't in your PocketBook Cloud any more")
        return RemoteState(statusOf(b), if (statusOf(b) == ReadStatus.FINISHED) 100 else b.percent)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun position(session: Session, link: Link): RemotePosition? {
        val b = book(session, link) ?: return null
        val pct = if (statusOf(b) == ReadStatus.FINISHED) 100 else b.percent ?: return null
        return RemotePosition(pct / 100.0, pct >= 99, b.updated.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {}
    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {}

    override val readsLibrary = true

    override fun library(session: Session): List<LibraryBook> = books(session).filter { statusOf(it) != null }.map { b ->
        LibraryBook(
            id = b.id, title = b.title, author = b.author, coverUrl = b.cover, status = statusOf(b),
            fraction = if (statusOf(b) == ReadStatus.FINISHED) 1.0 else b.percent?.div(100.0), updatedAt = b.updated,
            keys = setOf("pocketbook:${b.id}"), mediaKind = if (b.audio) "audiobook" else "ebook",
        )
    }
}
