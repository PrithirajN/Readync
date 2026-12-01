package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONObject

/**
 * MyAnimeList, through its official API v2 (myanimelist.net/apiconfig/references/api/v2): your
 * manga list read here (chapters, volumes and status, from Mihon or MAL's own apps on any device),
 * and chapters read here sent there. MAL gives every app its own client, so you register one
 * (app type "other", redirect URL [REDIRECT]); sign-in is MAL's own page (OAuth 2 with a PKCE
 * "plain" challenge, the only kind MAL takes). Tokens last about a month and are renewed with the
 * refresh token, which lasts a month too.
 */
object MyAnimeList {
    var site = "https://myanimelist.net"
    var api = "https://api.myanimelist.net/v2"

    /** The redirect URL to register on your MAL client; the sign-in page sends the code there, and the app catches it. */
    const val REDIRECT = "http://localhost/readync-mal"

    data class Tokens(val access: String, val refresh: String, val expiresAt: Long)

    data class Entry(
        val mediaId: Long,
        val title: String,
        val otherTitles: List<String>,
        val author: String?,
        val coverUrl: String?,
        val mediaType: String?,
        val status: String,
        val chapters: Int,
        val volumes: Int,
        val totalChapters: Int?,
        val updatedAt: Long?,
    )

    /** A PKCE verifier (MAL takes the "plain" method: the challenge is the verifier itself). */
    fun newVerifier(): String = io.github.prithirajn.readync.trackers.randomUrlSafe(64).take(128)

    fun authorizeUrl(clientId: String, verifier: String, state: String) =
        "$site/v1/oauth2/authorize?response_type=code&client_id=${Http.enc(clientId.trim())}&code_challenge=${Http.enc(verifier)}" +
            "&code_challenge_method=plain&state=${Http.enc(state)}&redirect_uri=${Http.enc(REDIRECT)}"

    /** The code (and state) from where MAL sent the browser, or null. */
    fun codeFrom(url: String): Pair<String, String?>? {
        if (!url.startsWith(REDIRECT)) return null
        val q = url.substringAfter('?', "").split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        return q["code"]?.takeIf { it.isNotBlank() }?.let { it to q["state"] }
    }

    private fun token(form: String): Tokens {
        val r = Http.request("POST", "$site/v1/oauth2/token", mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"), form)
        val o = runCatching { JSONObject(r.body) }.getOrNull()
        if (r.code == 400 || r.code == 401) throw AuthException("MyAnimeList refused the sign-in (${o?.optString("message")?.takeIf { it.isNotBlank() } ?: o?.optString("error") ?: "HTTP ${r.code}"})")
        if (!r.ok || o == null) throw ServiceException("MyAnimeList answered HTTP ${r.code}")
        val access = o.optString("access_token").takeIf { it.isNotBlank() } ?: throw AuthException("MyAnimeList gave no token")
        return Tokens(access, o.optString("refresh_token"), System.currentTimeMillis() / 1000 + o.optLong("expires_in", 2_592_000))
    }

    fun exchange(clientId: String, code: String, verifier: String): Tokens = token(
        "client_id=${Http.enc(clientId.trim())}&grant_type=authorization_code&code=${Http.enc(code)}&code_verifier=${Http.enc(verifier)}&redirect_uri=${Http.enc(REDIRECT)}",
    )

    fun refresh(clientId: String, refreshToken: String): Tokens = token(
        "client_id=${Http.enc(clientId.trim())}&grant_type=refresh_token&refresh_token=${Http.enc(refreshToken)}",
    )

    private fun call(access: String, method: String, path: String, form: String? = null): JSONObject {
        val h = buildMap {
            put("Authorization", "Bearer $access"); put("Accept", "application/json")
            if (form != null) put("Content-Type", "application/x-www-form-urlencoded")
        }
        val r = Http.request(method, api + path, h, form, timeoutMs = 30_000)
        if (r.code == 401) throw AuthException("MyAnimeList signed you out; sign in again")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("MyAnimeList is busy; will retry")
        if (r.code == 404) return JSONObject()
        if (!r.ok) throw ServiceException("MyAnimeList answered HTTP ${r.code}")
        return runCatching { JSONObject(r.body) }.getOrDefault(JSONObject())
    }

    /** Who you are: (id, name). */
    fun me(access: String): Pair<Long, String> {
        val o = call(access, "GET", "/users/@me")
        return o.optLong("id") to (o.optString("name").takeIf { it.isNotBlank() } ?: "MyAnimeList")
    }

    /** Your manga list: reading, finished, on hold and rereading (plan to read and dropped left out). */
    fun list(access: String): List<Entry> {
        val out = ArrayList<Entry>()
        var path: String? = "/users/@me/mangalist?limit=1000&nsfw=true&fields=list_status,alternative_titles,authors{first_name,last_name},media_type,num_chapters"
        var pages = 0
        while (path != null && pages < 10) {
            pages++
            val o = call(access, "GET", path)
            out += parseList(o)
            path = o.optJSONObject("paging")?.optString("next")?.takeIf { it.startsWith(api) }?.removePrefix(api)
        }
        return out
    }

    internal fun parseList(o: JSONObject): List<Entry> {
        val data = o.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val item = data.optJSONObject(i) ?: return@mapNotNull null
            val n = item.optJSONObject("node") ?: return@mapNotNull null
            val ls = item.optJSONObject("list_status") ?: return@mapNotNull null
            val status = ls.optString("status")
            if (status == "plan_to_read" || status == "dropped") return@mapNotNull null
            val id = n.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
            val alt = n.optJSONObject("alternative_titles")
            val en = alt?.optString("en")?.takeIf { it.isNotBlank() }
            val title = en ?: n.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val others = (listOfNotNull(n.optString("title").takeIf { it.isNotBlank() }, alt?.optString("ja")?.takeIf { it.isNotBlank() }) +
                (alt?.optJSONArray("synonyms")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())).filter { it != title }.distinct()
            val authors = n.optJSONArray("authors")
            val author = authors?.optJSONObject(0)?.optJSONObject("node")?.let { a ->
                listOf(a.optString("first_name"), a.optString("last_name")).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
            }
            Entry(
                mediaId = id, title = title, otherTitles = others, author = author,
                coverUrl = n.optJSONObject("main_picture")?.optString("large")?.takeIf { it.startsWith("http") }
                    ?: n.optJSONObject("main_picture")?.optString("medium")?.takeIf { it.startsWith("http") },
                mediaType = n.optString("media_type").takeIf { it.isNotBlank() },
                status = status,
                chapters = ls.optInt("num_chapters_read"), volumes = ls.optInt("num_volumes_read"),
                totalChapters = n.optInt("num_chapters").takeIf { it > 0 },
                updatedAt = io.github.prithirajn.readync.trackers.isoSeconds(ls.opt("updated_at")).takeIf { it > 0 },
            )
        }
    }

    /** The MAL series for a title, or null (an exact match of its name, English name or a synonym). */
    fun find(access: String, title: String): Long? {
        val o = call(access, "GET", "/manga?limit=8&fields=alternative_titles&q=" + Http.enc(title.take(64)))
        val data = o.optJSONArray("data") ?: return null
        val want = io.github.prithirajn.readync.sync.Matcher.baseTitle(title)
        for (i in 0 until data.length()) {
            val n = data.optJSONObject(i)?.optJSONObject("node") ?: continue
            val alt = n.optJSONObject("alternative_titles")
            val names = listOfNotNull(n.optString("title"), alt?.optString("en"), alt?.optString("ja")) +
                (alt?.optJSONArray("synonyms")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
            if (names.any { it.isNotBlank() && io.github.prithirajn.readync.sync.Matcher.baseTitle(it) == want }) return n.optLong("id").takeIf { it > 0 }
        }
        return null
    }

    /** Your entry for a series: (status, chapters read), or null when it isn't on your list. */
    fun entry(access: String, mediaId: Long): Pair<String, Int>? {
        val o = call(access, "GET", "/manga/$mediaId?fields=my_list_status")
        val ls = o.optJSONObject("my_list_status") ?: return null
        return ls.optString("status") to ls.optInt("num_chapters_read")
    }

    /**
     * Sets the chapters read on a series (adding it as Reading when it isn't on your list). Never
     * moves you back, and leaves a reread as it is.
     */
    fun setProgress(access: String, mediaId: Long, chapter: Int, finished: Boolean = false) {
        val now = entry(access, mediaId)
        if (now != null && now.second >= chapter && (!finished || now.first == "completed")) return
        val status = when {
            finished -> "completed"
            now?.first == "completed" -> null // a reread: keep the finish
            else -> "reading"
        }
        val form = buildString {
            append("num_chapters_read=").append(maxOf(chapter, now?.second ?: 0))
            status?.let { append("&status=").append(it) }
            if (now?.first == "completed" && !finished) append("&is_rereading=true")
        }
        call(access, "PATCH", "/manga/$mediaId/my_list_status", form)
    }
}
