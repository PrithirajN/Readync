package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.sync.ManualBooks
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.util.Html
import org.json.JSONObject

/**
 * BookFunnel (25 Dec 2026, his ask): the books in your BookFunnel library (reader magnets, ARCs and
 * bonus stories authors send through it), read from my.bookfunnel.com while you're signed in there
 * (in a window here, so your password goes only to them; BookFunnel has no API for readers). Each
 * one becomes a book on Want to read with its cover; one already here (same title) is only marked
 * as being in BookFunnel. Only ever read; nothing is sent to BookFunnel.
 *
 * The library page lists each book as `div.library-slot[data-id][data-type]` with hidden
 * `span.title` / `span.author` and an `img.library-cover` (seen in his library on 25 Dec).
 *
 * Kept in extras: `bf.<doc>` = JSON (i = BookFunnel id, t = ebook/audio), `bf.on` = "1" (read again
 * every 12 h), `bf.at` (seconds), `bf.out` (signed out).
 */
object BookFunnel {
    const val LIBRARY = "https://my.bookfunnel.com/"
    const val START = "https://my.bookfunnel.com/login?redirect=/"
    const val ON = "bf.on"
    const val AT = "bf.at"
    const val OUT = "bf.out"

    data class Item(val id: String, val title: String, val author: String? = null, val cover: String? = null, val audio: Boolean = false)

    data class Info(val id: String, val audio: Boolean) {
        val readUrl get() = "https://read.bookfunnel.com/$id"
        val downloadUrl get() = "https://my.bookfunnel.com/$id/download"
        val detailsUrl get() = "https://my.bookfunnel.com/$id/details"
    }

    fun key(doc: String) = "bf.$doc"
    fun on(s: Snapshot) = s.extras[ON] == "1"

    fun info(s: Snapshot, doc: String): Info? = s.extras[key(doc)]?.let { raw ->
        runCatching { val o = JSONObject(raw); Info(o.getString("i"), o.optString("t") == "audio") }.getOrNull()
    }

    fun all(s: Snapshot): Map<String, Info> = s.extras.keys.asSequence()
        .filter { it.startsWith("bf.") && it != ON && it != AT && it != OUT }
        .mapNotNull { k -> val doc = k.removePrefix("bf."); if (doc in s.books) info(s, doc)?.let { doc to it } else null }
        .toMap()

    private val SLOT = Regex("""<div[^>]*class="[^"]*\blibrary-slot\b[^"]*"[^>]*>""", RegexOption.IGNORE_CASE)
    private val COUNT = Regex("""Showing\s+\d+\s+of\s+\d+\s+items""", RegexOption.IGNORE_CASE)

    private fun attr(tag: String, name: String) = Regex("""\b$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)
    private fun span(html: String, cls: String) = Regex("""<span[^>]*class="[^"]*\b$cls\b[^"]*"[^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        .find(html)?.groupValues?.get(1)?.let { Html.text(it).trim() }?.takeIf { it.isNotEmpty() }

    /** Your library page (signed in): its list, even when empty. Not the library page → false. */
    fun isLibrary(html: String): Boolean = SLOT.containsMatchIn(html) || COUNT.containsMatchIn(html)

    fun parse(html: String): List<Item> {
        val starts = SLOT.findAll(html).toList()
        return starts.mapIndexedNotNull { i, m ->
            val id = attr(m.value, "data-id")?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val body = html.substring(m.range.last + 1, starts.getOrNull(i + 1)?.range?.first ?: html.length)
            // The slot's title attribute reads "<title> by <author>": the hidden spans are clearer.
            val whole = attr(m.value, "title")?.let { Html.text(it) }
            val title = span(body, "title") ?: whole?.substringBeforeLast(" by ")?.trim() ?: return@mapIndexedNotNull null
            val author = span(body, "author") ?: whole?.takeIf { " by " in it }?.substringAfterLast(" by ")?.trim()
            val cover = Regex("""<img[^>]*class="[^"]*library-cover[^"]*"[^>]*>""", RegexOption.IGNORE_CASE).find(body)?.value?.let { attr(it, "src") }
                ?.let { if (it.startsWith("//")) "https:$it" else it }
            Item(id, title, author, cover, audio = attr(m.value, "data-type")?.contains("audio", true) == true)
        }.distinctBy { it.id }
    }

    /** Each book in: matched by its BookFunnel id, else by title; new ones on Want to read. Returns how many were new. */
    fun bringIn(store: Store, items: List<Item>, nowMs: Long = System.currentTimeMillis()): Int {
        var added = 0
        for (it in items) {
            val s = store.snapshot
            val doc = all(s).entries.firstOrNull { e -> e.value.id == it.id }?.key
                ?: s.books.values.firstOrNull { b -> b.title != null && (Matcher.baseTitle(b.title) == Matcher.baseTitle(it.title) || Matcher.sameBook(it.title, it.author, b.title, b.author)) }?.document
                ?: runCatching {
                    ManualBooks.add(store, ManualBooks.Pick(title = it.title, author = it.author, coverUrl = it.cover, status = ReadStatus.TO_READ, fraction = 0.0), nowMs).also { d ->
                        store.update { x -> x.books[d]?.let { b -> x.copy(books = x.books + (d to b.copy(status = ReadStatus.TO_READ, startedAt = null))) } ?: x }
                        added++
                    }
                }.getOrNull() ?: continue
            val o = JSONObject().put("i", it.id).put("t", if (it.audio) "audio" else "ebook")
            store.update { x -> x.copy(extras = x.extras + (key(doc) to o.toString())) }
        }
        store.update { x -> x.copy(extras = x.extras + (ON to "1") + (AT to (nowMs / 1000).toString()) - OUT) }
        return added
    }

    /** Stops reading BookFunnel; the books stay. */
    fun unlink(store: Store) = store.update { x -> x.copy(extras = x.extras - ON - AT - OUT) }
}
