package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.HooplaAccount
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

/**
 * hoopla (your library's hoopla, through hoopladigital.com): what you've borrowed, how far in you
 * are, and the highlights and notes you made in hoopla's reader. It reads what the hoopla website
 * reads: its GraphQL gateway, with the sign-in token the website gets when you sign in there (your
 * password is never seen or kept). The history query and the highlights query follow what the
 * website sends (as used by the open-source hooplights script, github.com/akamgm/hooplights).
 */
class HooplaClient(private val account: HooplaAccount) {

    data class Highlight(val id: String, val text: String, val note: String?, val page: Int?, val createdAt: Long)

    /** One borrowed title. [percent] is 0–1, null when hoopla doesn't say. */
    data class Title(
        val titleId: String,
        val title: String,
        val author: String?,
        val kind: String,
        val percent: Double?,
        val borrowedAt: Long?,
        val coverUrl: String?,
        val highlights: List<Highlight>,
    ) {
        val audio: Boolean get() = kind == "AUDIOBOOK"
        val status: ReadStatus get() = when {
            (percent ?: 0.0) >= 0.98 -> ReadStatus.FINISHED
            (percent ?: 0.0) > 0.0 -> ReadStatus.READING
            else -> ReadStatus.TO_READ
        }
    }

    data class Library(val titles: List<Title>)

    /**
     * Your borrow history (books, audiobooks and comics; not films or music), newest first, with
     * progress; highlights for up to [highlightsFor] of the ebooks and comics, newest first.
     */
    fun library(highlightsFor: Int = 20): Library {
        // The gateway answers a bad or expired sign-in with an empty history, not an error: check it first.
        checkSignIn(account.token)
        val rows = ArrayList<JSONObject>()
        // What you have borrowed now comes first (it may not be in your history yet), then your history.
        runCatching { graphql(BORROWED_QUERY, JSONObject()) }.getOrNull()?.optJSONArray("currentlyBorrowed")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { rows += JSONObject().put("title", it) }
        }
        var page = 1
        while (page <= MAX_PAGES) {
            val data = graphql(HISTORY_QUERY, JSONObject().put("page", page).put("pageSize", PAGE_SIZE))
            val got = data.optJSONArray("history") ?: JSONArray()
            for (i in 0 until got.length()) got.optJSONObject(i)?.let { rows += it }
            if (got.length() < PAGE_SIZE) break
            page++
        }
        // A title borrowed more than once shows once, at its latest borrow.
        val seen = HashSet<String>()
        val titles = ArrayList<Title>()
        var looked = 0
        for (r in rows) {
            val t = r.optJSONObject("title") ?: continue
            val kind = t.optJSONObject("kind")?.str("name")?.uppercase() ?: continue
            if (kind !in BOOK_KINDS && !kind.contains("BOOK") && !kind.contains("COMIC") && !kind.contains("MANGA")) continue
            val id = t.str("titleId") ?: t.str("id") ?: continue
            if (!seen.add(id)) continue
            val name = t.str("title") ?: continue
            val pct = t.optJSONObject("playbackPosition")?.let { p ->
                if (p.isNull("percentComplete")) null else p.optDouble("percentComplete").takeIf { !it.isNaN() }
            }?.let { it / 100.0 }?.coerceIn(0.0, 1.0)
            val highlights = if (kind != "AUDIOBOOK" && looked < highlightsFor && account.syncHighlights) {
                looked++
                runCatching { highlights(id) }.getOrElse { if (it is AuthException) throw it else emptyList() }
            } else emptyList()
            titles += Title(
                titleId = id,
                title = name,
                author = t.optJSONObject("primaryArtist")?.str("name"),
                kind = kind,
                percent = pct,
                borrowedAt = time(r.opt("borrowedDate")),
                coverUrl = t.str("artKey")?.let { "https://cover.hoopladigital.com/${it}_270.jpeg" },
                highlights = highlights,
            )
        }
        return Library(titles)
    }

    /** The highlights and notes you made in hoopla's reader for title [titleId]. */
    fun highlights(titleId: String): List<Highlight> {
        val data = graphql(HIGHLIGHTS_QUERY, JSONObject().put("contentId", titleId))
        val arr = data.optJSONArray("highlights") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val h = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = h.str("snippet")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Highlight(
                id = h.str("id") ?: "${titleId}-${text.hashCode()}",
                text = text,
                note = h.str("note")?.trim()?.takeIf { it.isNotEmpty() },
                page = h.opt("pageInChapter").let { (it as? Number)?.toInt() ?: (it as? String)?.toIntOrNull() },
                createdAt = time(h.opt("createdDate")) ?: (System.currentTimeMillis() / 1000),
            )
        }
    }

    private fun graphql(query: String, variables: JSONObject): JSONObject {
        val body = JSONObject().put("query", query).put("variables", variables).toString()
        val r = Http.request("POST", GATEWAY, headers(account.token), body, timeoutMs = 30_000)
        if (r.code == 401 || r.code == 403) throw AuthException("hoopla needs you to sign in again")
        if (!r.ok) throw ServiceException("hoopla answered HTTP ${r.code}")
        val o = runCatching { JSONObject(r.body) }.getOrElse { throw ServiceException("hoopla sent something unexpected") }
        o.optJSONArray("errors")?.takeIf { it.length() > 0 }?.let { errs ->
            val first = errs.optJSONObject(0)
            val msg = first?.str("message") ?: "hoopla refused the request"
            val code = first?.optJSONObject("extensions")?.str("code") ?: ""
            if (code.contains("UNAUTH", true) || code.contains("FORBIDDEN", true) || msg.contains("unauthori", true) || msg.contains("not authenticated", true)) {
                throw AuthException("hoopla needs you to sign in again")
            }
            if (o.optJSONObject("data") == null) throw ServiceException("hoopla: $msg")
        }
        return o.optJSONObject("data") ?: JSONObject()
    }

    companion object {
        const val GATEWAY = "https://patron-api-gateway.hoopladigital.com/graphql"
        const val SIGN_IN_URL = "https://www.hoopladigital.com/login"
        const val HISTORY_URL = "https://www.hoopladigital.com/my/history"
        private const val PAGE_SIZE = 50
        private const val MAX_PAGES = 20
        private val BOOK_KINDS = setOf("EBOOK", "AUDIOBOOK", "COMIC")

        private val HISTORY_QUERY = """
            query GetPatronHistoryQuery(${'$'}page: ConstrainNumberMIN1, ${'$'}pageSize: ConstrainNumberMIN1) {
              history(criteria: {pagination: {page: ${'$'}page, pageSize: ${'$'}pageSize}}) {
                id
                borrowedDate
                title {
                  id
                  artKey
                  kind { name }
                  primaryArtist { name }
                  title
                  titleId
                  playbackPosition { percentComplete }
                }
              }
            }
        """.trimIndent()

        private val BORROWED_QUERY = """
            query GetBorrowedTitlesQuery {
              currentlyBorrowed {
                id
                artKey
                kind { name }
                primaryArtist { name }
                title
                titleId
                playbackPosition { percentComplete }
              }
            }
        """.trimIndent()

        /** A GET the gateway refuses (401) when the sign-in is bad or expired. */
        fun checkSignIn(token: String) {
            val r = Http.request("GET", "https://patron-api-gateway.hoopladigital.com/core/v2/terms/status", headers(token), timeoutMs = 20_000)
            if (r.code == 401 || r.code == 403) throw AuthException("hoopla needs you to sign in again")
            if (!r.ok) throw ServiceException("hoopla answered HTTP ${r.code}")
        }

        /** The website keeps your sign-in in its "token" cookie (a UUID); [cookies] is the site's cookie string. */
        fun tokenFromCookies(cookies: String?): String? = cookies?.split(';')?.map { it.trim() }
            ?.firstOrNull { it.startsWith("token=") }?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            ?.let { tokenFrom(it) }

        private val HIGHLIGHTS_QUERY = """
            query GetHighlightsListQuery(${'$'}contentId: ID!) {
              highlights(contentId: ${'$'}contentId) {
                id
                createdDate
                pageInChapter
                snippet
                note
              }
            }
        """.trimIndent()

        fun headers(token: String) = mapOf(
            "Authorization" to "Bearer $token",
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "apollographql-client-name" to "hoopla-www",
            "apollographql-client-version" to "5.3.5",
            "Origin" to "https://www.hoopladigital.com",
            "Referer" to "https://www.hoopladigital.com/",
        )

        /** The token out of what you pasted: a bare token, or a copied "Authorization: Bearer …" header. */
        fun tokenFrom(raw: String): String? = raw.trim()
            .removePrefix("Authorization:").trim()
            .let { if (it.startsWith("Bearer ", true)) it.substring(7) else it }
            .trim().trim('"').takeIf { it.length >= 16 && it.length <= 4096 && it.none { c -> c.isWhitespace() || c == ';' } }

        /** Checks [rawToken] against your history, and makes the account from it. */
        fun connect(rawToken: String): HooplaAccount {
            val token = tokenFrom(rawToken) ?: throw ServiceException("That doesn't look like a hoopla token")
            checkSignIn(token)
            return HooplaAccount(token = token)
        }

        private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() && it != "null" }

        /** Seconds, from an ISO date-time, a date, or epoch milliseconds. */
        private fun time(v: Any?): Long? = when (v) {
            is Number -> v.toLong().let { if (it > 100_000_000_000L) it / 1000 else it }
            is String -> v.takeIf { it.isNotBlank() }?.let { s ->
                runCatching { Instant.parse(s).epochSecond }.getOrNull()
                    ?: runCatching { OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()
                    ?: runCatching { java.time.LocalDate.parse(s.take(10)).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond() }.getOrNull()
                    ?: s.toLongOrNull()?.let { if (it > 100_000_000_000L) it / 1000 else it }
            }
            else -> null
        }
    }
}
