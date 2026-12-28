package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.sync.Matcher
import org.json.JSONArray
import java.net.URLEncoder

/**
 * A book's cover from Goodreads' public search box, with no sign-in: asked when Open Library has none
 * ("The Krishna Key", 28 Dec 2026). Only for the same title by the same author.
 */
object GoodreadsCover {
    private val number = Regex("\\s*#\\s*\\d+(?:\\.\\d+)?")
    private val audio = Regex("(?i)\\s*[-–—:]?\\s*\\(?\\b(?:free |full |unabridged )*audio\\s?book\\b\\)?\\s*$")
    private val size = Regex("\\._[A-Z0-9_]+_\\.")

    /** "Mistborn #01 The Final Empire" and "The Tea Shop Witch - FREE Audiobook" the way Goodreads lists them. */
    internal fun clean(title: String): String =
        Matcher.plainTitle(audio.replace(title, "")).replace(number, "").trim().ifEmpty { title.trim() }

    /** [document]: noted as asked once Goodreads answered, so no connection isn't taken for no cover. */
    fun find(title: String, author: String?, document: String? = null): String? {
        if (author.isNullOrBlank()) return null
        val name = clean(title)
        for (q in listOf("$name $author", name)) {
            val r = runCatching {
                Http.request(
                    "GET", "https://www.goodreads.com/book/auto_complete?format=json&q=" + URLEncoder.encode(q, "UTF-8"),
                    mapOf("User-Agent" to Http.DESKTOP_UA, "Accept" to "application/json"), timeoutMs = 12_000,
                )
            }.getOrNull()?.takeIf { it.ok } ?: return null
            pick(r.body, title, author)?.let { return it }
        }
        document?.let { asked(it) }
        return null
    }

    internal fun pick(json: String, title: String, author: String): String? {
        val hits = runCatching { JSONArray(json) }.getOrNull() ?: return null
        val name = clean(title)
        val mine = Matcher.normalizeText(name)
        var best: String? = null
        var bestRank = 0L
        for (i in 0 until hits.length()) {
            val h = hits.optJSONObject(i) ?: continue
            val cover = h.optString("imageUrl").takeIf { it.startsWith("http") && !it.contains("nophoto") } ?: continue
            val t = clean(PostBooks.unescape(h.optString("bookTitleBare").ifBlank { h.optString("title") }))
            val a = PostBooks.unescape(h.optJSONObject("author")?.optString("name").orEmpty()).trim()
            if (a.isEmpty() || a == "Unknown Author" || !Matcher.sameBook(name, author, name, a) || Matcher.differentVolumes(title, t)) continue
            val theirs = Matcher.normalizeText(t)
            // The whole title, else the same one where only one side has a subtitle: "Mistborn: The Well
            // of Ascension" isn't "Mistborn: The Final Empire".
            val exact = theirs == mine
            val oneSubtitle = Matcher.sameBook(name, author, t, a) && (mine == Matcher.baseTitle(name) || theirs == Matcher.baseTitle(t))
            if (!exact && !oneSubtitle) continue
            val rank = (if (exact) 1_000_000_000L else 0L) + h.optLong("ratingsCount") + 1
            if (rank > bestRank) { bestRank = rank; best = cover.replace(size, ".") }
        }
        return best
    }

    private fun tried() = BookCopies.appContext?.getSharedPreferences("goodreads_covers", android.content.Context.MODE_PRIVATE)

    /** Whether a book whose details came in without a cover is due to be asked about (once a month). */
    fun due(document: String): Boolean = System.currentTimeMillis() - (tried()?.getLong(document, 0L) ?: return false) > 30L * 86_400_000
    private fun asked(document: String) { tried()?.edit()?.putLong(document, System.currentTimeMillis())?.apply() }
}
