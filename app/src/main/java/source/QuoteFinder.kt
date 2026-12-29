package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""(?s)class="quoteText">(.*?)</div>""")

/**
 * Which book a quote is from: a line shared as text, or read off a screenshot (a quote card on
 * Pinterest, a reel, a post). Looked up in Goodreads' quotes (public, no sign-in); the quote whose
 * words match best wins, then the book is checked like any other found in a post.
 */
object QuoteFinder {
    data class Hit(val quote: String, val author: String, val title: String?)

    private fun words(t: String) = t.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{Nd}']+")).filter { it.length >= 2 }

    /** Whether [text] reads like a quote: a sentence or more of ordinary words, not a list of titles. */
    fun looksLikeQuote(text: String): Boolean {
        val ws = words(text)
        if (ws.size < 7) return false
        val small = setOf("the", "a", "an", "and", "of", "to", "is", "it", "in", "that", "you", "i", "we", "was", "be", "not", "but", "for", "with", "my", "your", "are", "have")
        return ws.count { it in small } * 5 >= ws.size
    }

    /** The longest run of quote-like lines in what was read off a picture, joined. */
    fun quoteIn(lines: List<String>): String? {
        val runs = ArrayList<String>()
        var cur = StringBuilder()
        for (l in lines) {
            val t = l.trim().trim('"', '“', '”', '"')
            if (t.length >= 12 && t.split(' ').size >= 3) { if (cur.isNotEmpty()) cur.append(' '); cur.append(t) }
            else if (cur.isNotEmpty()) { runs += cur.toString(); cur = StringBuilder() }
        }
        if (cur.isNotEmpty()) runs += cur.toString()
        return runs.filter(::looksLikeQuote).maxByOrNull { it.length }
    }

    /** The book [text] is quoted from, or null when no quote on Goodreads matches well enough. */
    fun find(text: String): Hit? {
        val mine = words(text)
        if (mine.size < 5) return null
        // A dozen words from the start are enough to search by; a long passage confuses the search.
        val q = mine.take(14).joinToString(" ")
        val r = Http.request("GET", "https://www.goodreads.com/quotes/search?q=" + Http.enc(q) + "&commit=Search",
            mapOf("User-Agent" to Http.PLAIN_UA, "Accept-Language" to "en"))
        if (!r.ok) return null
        val best = parse(r.body).map { h ->
            val theirs = words(h.quote).toSet()
            val probe = mine.take(40)
            h to probe.count { it in theirs }.toDouble() / probe.size
        }.filter { it.first.title != null }.maxByOrNull { it.second } ?: return null
        return best.first.takeIf { best.second >= 0.7 }
    }

    internal fun parse(html: String): List<Hit> {
        val out = ArrayList<Hit>()
        for (m in RX_1.findAll(html)) {
            val block = m.groupValues[1]
            val quote = io.github.prithirajn.readync.util.Html.text(block.substringBefore("<br")).trim().trim('“', '”', '"').trim()
            val author = Regex("""(?s)<span class="authorOrTitle">\s*(.*?)\s*</span>""").find(block)?.groupValues?.get(1)
                ?.let { io.github.prithirajn.readync.util.Html.text(it).trim().trimEnd(',').trim() } ?: continue
            val title = Regex("""(?s)<a class="authorOrTitle"[^>]*>(.*?)</a>""").find(block)?.groupValues?.get(1)?.let { io.github.prithirajn.readync.util.Html.text(it).trim() }
            out += Hit(quote, author, title?.takeIf { it.isNotBlank() })
        }
        return out
    }
}
