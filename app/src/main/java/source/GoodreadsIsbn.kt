package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.trackers.RemoteBook
import org.json.JSONArray
import org.json.JSONObject

/**
 * The edition with an ISBN on Goodreads, asked signed out: it has many Indian and small-press books
 * the other catalogues don't (30 Dec: a Patra Bharati thriller only Goodreads and shops knew).
 */
object GoodreadsIsbn {
    private const val SITE = "https://www.goodreads.com"
    private val head = mapOf("User-Agent" to Http.DESKTOP_UA)
    private val size = Regex("\\._[A-Z0-9_]+_\\.")
    private val spaces = Regex("\\s+")
    private val data = Regex("""<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    fun find(isbn: String): RemoteBook? {
        val r = Http.request("GET", "$SITE/book/auto_complete?format=json&q=$isbn", head + ("Accept" to "application/json"), timeoutMs = 12_000)
        if (r.ok) hit(r.body)?.let { return it }
        // Its search box misses some editions its own ISBN address knows.
        val p = Http.request("GET", "$SITE/book/isbn/$isbn", head, timeoutMs = 15_000)
        return if (p.ok) page(p.body, isbn) else null
    }

    /** The search box's answer for an ISBN: that one edition, or nothing. */
    internal fun hit(json: String): RemoteBook? {
        val h = runCatching { JSONArray(json) }.getOrNull()?.takeIf { it.length() == 1 }?.optJSONObject(0) ?: return null
        val title = PostBooks.unescape(h.optString("bookTitleBare").ifBlank { h.optString("title") }).trim().ifEmpty { return null }
        return RemoteBook(
            id = h.optString("bookId").ifBlank { return null }, title = title, author = author(h.optJSONObject("author")),
            coverUrl = h.optString("imageUrl").takeIf(::cover)?.replace(size, "."), pages = h.optInt("numPages").takeIf { it > 0 },
        )
    }

    /** A book's page, only when it says it's this very ISBN: Goodreads can answer one it doesn't know with some other book. */
    internal fun page(html: String, isbn: String): RemoteBook? {
        val o = data.findAll(html).mapNotNull { m -> runCatching { JSONObject(m.groupValues[1]) }.getOrNull() }.firstOrNull { it.optString("@type") == "Book" } ?: return null
        if (o.optString("isbn").filter { it.isLetterOrDigit() } != isbn) return null
        val id = Regex("""/book/show/(\d+)""").find(html)?.groupValues?.get(1) ?: return null
        val title = PostBooks.unescape(o.optString("name")).trim().ifEmpty { return null }
        return RemoteBook(
            id = id, title = title, author = author(o.optJSONArray("author")?.optJSONObject(0)),
            coverUrl = o.optString("image").takeIf(::cover), pages = o.optInt("numberOfPages").takeIf { it > 0 },
        )
    }

    private fun author(o: JSONObject?): String? =
        PostBooks.unescape(o?.optString("name").orEmpty()).replace(spaces, " ").trim().takeIf { it.isNotEmpty() && it != "Unknown Author" }

    private fun cover(u: String) = u.startsWith("http") && !u.contains("nophoto")
}
