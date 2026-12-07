package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your MangaDex account (7 Dec): chapters you've read here marked read there, and the series
 * followed and set to Reading. MangaDex signs third-party apps in through a "personal API client"
 * you make once on mangadex.org (Settings › API Clients): its client id and secret, with your
 * username and password, give a session. The password is used once; the session (refreshed for
 * months) and the client are kept, in the snapshot's extras.
 */
object MangaDexAccount {
    const val KEY = "mangadex"
    private const val SENT = "mangadex.sent"
    private const val SERIES = "mangadex.series"
    var api = "https://api.mangadex.org"
    var auth = "https://auth.mangadex.org/realms/mangadex/protocol/openid-connect/token"
    private const val UA = "TrackerSync (Android; github.com/PrithirajN)"

    data class Account(
        val user: String, val clientId: String, val clientSecret: String, val refresh: String,
        val access: String? = null, val accessUntil: Long = 0L, val error: String? = null, val okAt: Long = 0L,
    ) {
        fun json(): JSONObject = JSONObject().put("u", user).put("cid", clientId).put("cs", clientSecret).put("rt", refresh)
            .put("at", access ?: JSONObject.NULL).put("au", accessUntil).put("e", error ?: JSONObject.NULL).put("ok", okAt)
    }

    fun of(s: Snapshot): Account? = s.extras[KEY]?.let { raw ->
        runCatching {
            val o = JSONObject(raw)
            Account(o.getString("u"), o.getString("cid"), o.getString("cs"), o.getString("rt"),
                o.optString("at").takeIf { it.isNotBlank() && it != "null" }, o.optLong("au"),
                o.optString("e").takeIf { it.isNotBlank() && it != "null" }, o.optLong("ok"))
        }.getOrNull()
    }

    private fun save(store: Store, a: Account?) = store.update { s ->
        s.copy(extras = if (a == null) s.extras - KEY - SENT - SERIES else s.extras + (KEY to a.json().toString()))
    }

    private fun map(s: Snapshot, key: String): Map<String, String> = s.extras[key]?.let { raw ->
        runCatching { JSONObject(raw).let { o -> o.keys().asSequence().associateWith { o.optString(it) } } }.getOrNull()
    } ?: emptyMap()

    private fun putMap(store: Store, key: String, k: String, v: String) = store.update { s ->
        s.copy(extras = s.extras + (key to JSONObject(map(s, key) + (k to v)).toString()))
    }

    fun sentCount(s: Snapshot) = map(s, SENT).size

    private fun token(form: String): JSONObject {
        val r = Http.request("POST", auth, mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json", "User-Agent" to UA), form, timeoutMs = 20_000)
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        if (r.code == 400 || r.code == 401) {
            val why = o?.optString("error_description")?.takeIf { it.isNotBlank() }
            throw AuthException(when {
                why?.contains("client", true) == true -> "MangaDex didn't accept that client id and secret (is the client approved yet?)"
                why != null -> "MangaDex: $why"
                else -> "MangaDex didn't accept that sign-in"
            })
        }
        if (!r.ok || o == null) throw ServiceException("MangaDex answered HTTP ${r.code}")
        return o
    }

    /** Signs in with a personal client; the password isn't kept. */
    fun link(store: Store, user: String, password: String, clientId: String, clientSecret: String) {
        val o = token(Http.form("grant_type" to "password", "username" to user.trim(), "password" to password, "client_id" to clientId.trim(), "client_secret" to clientSecret.trim()))
        val rt = o.optString("refresh_token").takeIf { it.isNotBlank() } ?: throw ServiceException("MangaDex gave no session")
        val now = System.currentTimeMillis() / 1000
        save(store, Account(user.trim(), clientId.trim(), clientSecret.trim(), rt, o.optString("access_token"), now + o.optLong("expires_in", 900) - 60, okAt = now * 1000))
    }

    fun unlink(store: Store) = save(store, null)

    private fun access(store: Store): String {
        val a = of(store.snapshot) ?: throw AuthException("Link MangaDex again")
        val now = System.currentTimeMillis() / 1000
        a.access?.takeIf { a.accessUntil > now }?.let { return it }
        val o = try {
            token(Http.form("grant_type" to "refresh_token", "refresh_token" to a.refresh, "client_id" to a.clientId, "client_secret" to a.clientSecret))
        } catch (e: AuthException) {
            save(store, a.copy(access = null, error = "MangaDex signed you out; sign in again.")); throw e
        }
        val at = o.optString("access_token").takeIf { it.isNotBlank() } ?: throw ServiceException("MangaDex gave no session")
        save(store, a.copy(access = at, accessUntil = now + o.optLong("expires_in", 900) - 60, refresh = o.optString("refresh_token").ifBlank { a.refresh }))
        return at
    }

    private fun call(store: Store, method: String, path: String, body: JSONObject? = null): io.github.prithirajn.readync.net.HttpResponse {
        val h = mapOf("Authorization" to "Bearer ${access(store)}", "Accept" to "application/json", "Content-Type" to "application/json", "User-Agent" to UA)
        val r = Http.request(method, api + path, h, body?.toString(), timeoutMs = 20_000)
        if (r.code == 401) {
            of(store.snapshot)?.let { save(store, it.copy(access = null, accessUntil = 0)) }
            throw AuthException("MangaDex signed you out; sign in again")
        }
        if (r.code == 429) throw ServiceException("MangaDex asked to slow down; the rest wait for the next sync")
        return r
    }

    /** The ids of a series' chapters numbered up to [upTo], from its aggregate (every language's). */
    internal fun chapterIds(aggregate: JSONObject, upTo: Double): List<String> {
        val vols = aggregate.optJSONObject("volumes") ?: return emptyList()
        val out = mutableListOf<String>()
        for (v in vols.keys()) {
            val chs = vols.optJSONObject(v)?.optJSONObject("chapters") ?: continue
            for (k in chs.keys()) {
                val c = chs.optJSONObject(k) ?: continue
                val n = c.optString("chapter", k).toDoubleOrNull() ?: continue
                if (n > upTo + 1e-6) continue
                c.optString("id").takeIf { it.isNotBlank() }?.let(out::add)
                c.optJSONArray("others")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let(out::add) }
            }
        }
        return out.distinct()
    }

    /**
     * Chapter [chapter] reached in the series [mangaId]: it's followed and set to Reading (Completed
     * when [finished]), and every chapter up to it marked read. Never marks anything unread.
     */
    fun send(store: Store, mangaId: String, chapter: Double, finished: Boolean = false) {
        val agg = Http.request("GET", "$api/manga/${Http.enc(mangaId)}/aggregate", mapOf("Accept" to "application/json", "User-Agent" to UA), timeoutMs = 20_000)
        val ids = runCatching { chapterIds(JSONObject(agg.body), chapter) }.getOrDefault(emptyList())
        val already = runCatching {
            val r = call(store, "GET", "/manga/${Http.enc(mangaId)}/read")
            JSONObject(r.body).optJSONArray("data")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
        }.getOrNull().orEmpty()
        val todo = ids.filter { it !in already }
        call(store, "POST", "/manga/${Http.enc(mangaId)}/follow", JSONObject())
        call(store, "POST", "/manga/${Http.enc(mangaId)}/status", JSONObject().put("status", if (finished) "completed" else "reading"))
        for (part in todo.chunked(100)) {
            val r = call(store, "POST", "/manga/${Http.enc(mangaId)}/read?updateHistory=true", JSONObject().put("chapterIdsRead", JSONArray(part)).put("chapterIdsUnread", JSONArray()))
            if (!r.ok) throw ServiceException("MangaDex answered HTTP ${r.code}")
        }
    }

    /** What's kept per series: its MangaDex id, and the chapter already sent. */
    fun seriesId(s: Snapshot, key: String): String? = map(s, SERIES)[key]
    fun sentChapter(s: Snapshot, key: String): Double = map(s, SENT)[key]?.toDoubleOrNull() ?: 0.0

    fun noteSent(store: Store, key: String, mangaId: String, chapter: Double) {
        putMap(store, SERIES, key, mangaId)
        putMap(store, SENT, key, chapter.toString())
        of(store.snapshot)?.let { save(store, it.copy(error = null, okAt = System.currentTimeMillis())) }
    }
}
