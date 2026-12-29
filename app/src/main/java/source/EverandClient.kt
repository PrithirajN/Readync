package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.EverandAccount
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everand (Scribd's books and audiobooks): the titles in your Saved list and your reading history,
 * with how far in you are and which you've finished. It reads what everand.com's own pages read:
 * `/saved/items/<kind>/<page>` (JSON, with a load-more link) and `/your-account/reading_history_data`,
 * with the website's sign-in from when you signed in there (your password is never seen or kept).
 * Checked against the live site on 26 Nov 2026; a signed-out request answers 401.
 */
class EverandClient(private val account: EverandAccount) {

    /** One title. [percent] is 0–1. */
    data class Title(
        val id: String,
        val title: String,
        val author: String?,
        val kind: String,
        val percent: Double,
        val finished: Boolean,
        val coverUrl: String?,
        val url: String?,
        val highlights: List<Highlight> = emptyList(),
    ) {
        val audio: Boolean get() = kind == "audiobook"
        val status: ReadStatus get() = when {
            finished || percent >= 0.98 -> ReadStatus.FINISHED
            percent > 0.0 -> ReadStatus.READING
            else -> ReadStatus.TO_READ
        }
    }

    data class Library(val titles: List<Title>)

    /** A highlight, or a note on one, from Everand's reader. [page] is Everand's own page number. */
    data class Highlight(val id: String, val text: String, val note: String?, val page: Int?, val createdAt: Long)

    /** Your Saved titles and reading history (books, audiobooks and comics), with progress. */
    fun library(): Library {
        val byId = LinkedHashMap<String, Title>()
        val finished = HashSet<String>()
        var url: String? = "$BASE/saved/items/mixed/1"
        var pages = 0
        while (url != null && pages < MAX_PAGES) {
            val o = getJson(url)
            pages++
            o.optJSONObject("finishedDocuments")?.keys()?.forEach { finished += it }
            val data = o.optJSONArray("data") ?: JSONArray()
            for (i in 0 until data.length()) data.optJSONObject(i)?.let { d -> parse(d, finished)?.let { byId.putIfAbsent(it.id, it) } }
            url = o.str("load_more_url")?.let { if (it.startsWith("http")) it else BASE + it }
        }
        // Reading history: what you opened without saving. Its shape varies; titles are read from wherever they are.
        runCatching { getJson("$BASE/your-account/reading_history_data") }.getOrNull()?.let { h ->
            for (key in listOf("documents", "readingHistoryDocs")) {
                val v = h.opt(key)
                val docs: List<JSONObject> = when (v) {
                    is JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }
                    is JSONObject -> v.keys().asSequence().mapNotNull { k -> v.optJSONObject(k) }.toList()
                    else -> emptyList()
                }
                for (d in docs) parse(d, finished)?.let { byId.putIfAbsent(it.id, it) }
            }
        }
        // Highlights and notes, for the ebooks and comics you've started (Everand's reader keeps none for audiobooks).
        var looked = 0
        val withHighlights = byId.values.map { t ->
            val done = if (t.id in finished && !t.finished) t.copy(finished = true) else t
            if (account.syncHighlights && !done.audio && looked < MAX_HIGHLIGHT_LOOKUPS) {
                looked++
                val hl = runCatching { highlights(done.id) }.getOrElse { if (it is AuthException) throw it else emptyList() }
                done.copy(highlights = hl)
            } else done
        }
        return Library(withHighlights)
    }

    /** Your highlights and notes in title [id] (what the reader's Notes & Bookmarks shows). */
    fun highlights(id: String): List<Highlight> {
        val r = Http.request("GET", "$BASE/book_annotations/$id", headers(account.cookies), followRedirects = false, timeoutMs = 20_000)
        if (r.code == 401 || r.code == 403 || r.code in 300..399) throw AuthException("Everand needs you to sign in again")
        if (!r.ok) return emptyList()
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val a = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = a.str("preview_text")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Highlight(
                id = a.opt("id")?.toString() ?: "$id-${text.hashCode()}",
                text = text,
                note = a.str("user_text")?.trim()?.takeIf { it.isNotEmpty() },
                page = a.opt("page_number").let { (it as? Number)?.toInt() },
                createdAt = a.str("created_at")?.let { runCatching { java.time.Instant.parse(it).epochSecond }.getOrNull() } ?: (System.currentTimeMillis() / 1000),
            )
        }
    }

    private fun parse(d: JSONObject, finished: Set<String>): Title? {
        val id = d.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
        val kind = (d.str("type") ?: d.str("document_type") ?: "book").lowercase()
        if (kind !in KINDS) return null
        val name = d.str("short_title") ?: d.str("title") ?: return null
        val pct = d.optJSONObject("reading_progress_bar_props")?.let { p ->
            if (p.isNull("percentage")) null else p.optDouble("percentage").takeIf { !it.isNaN() }
        }?.let { (it / 100.0).coerceIn(0.0, 1.0) } ?: 0.0
        return Title(
            id = id,
            title = name,
            author = d.str("author"),
            kind = kind,
            percent = pct,
            finished = id in finished || pct >= 0.995,
            coverUrl = d.str("retina_image_url") ?: d.str("image_url"),
            url = d.str("book_preview_url"),
        )
    }

    private fun getJson(url: String): JSONObject {
        val r = Http.request("GET", url, headers(account.cookies), followRedirects = false, timeoutMs = 30_000)
        if (r.code == 401 || r.code == 403 || r.code in 300..399) throw AuthException("Everand needs you to sign in again")
        if (!r.ok) throw ServiceException("Everand answered HTTP ${r.code}")
        return runCatching { JSONObject(r.body) }.getOrElse { throw AuthException("Everand needs you to sign in again") }
    }

    companion object {
        const val BASE = "https://www.everand.com"
        const val SIGN_IN_URL = "https://www.everand.com/login"
        private const val MAX_PAGES = 40
        private const val MAX_HIGHLIGHT_LOOKUPS = 30
        private val KINDS = setOf("book", "audiobook", "comic")

        fun headers(cookies: String) = mapOf(
            "Cookie" to cookies,
            "Accept" to "application/json",
            "X-Requested-With" to "XMLHttpRequest",
            "Referer" to "$BASE/saved",
        )

        /** Whether [cookies] (the site's cookie string) are signed in: your Saved list answers. */
        fun connect(cookies: String): EverandAccount {
            val clean = cookies.trim().takeIf { it.contains('=') } ?: throw ServiceException("Sign in on everand.com first")
            val acct = EverandAccount(cookies = clean)
            EverandClient(acct).getJson("$BASE/saved/items/mixed/1")
            return acct
        }

        private fun JSONObject.str(k: String): String? = if (isNull(k)) null else opt(k)?.let { it as? String }?.takeIf { it.isNotBlank() && it != "null" }
    }
}
