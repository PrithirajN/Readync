package io.github.prithirajn.readync.source

// Patterns used inside functions, built once (not on every call).
private val RX_LINK = Regex("""(?i)^https?://\S+$""")
private val RX_ISBN = Regex("""^(?:97[89])?\d{9}[\dX]$""")
private val RX_BW = Regex("""(?:https://www\.bookswagon\.com)?/book/[^/"'?#\s]+/(\d{13})""")
private val RX_AB = Regex("""(?:https://(?:www\.)?atlanticbooks\.com)?/(?:collections/[^/]+/)?products/([a-z0-9][a-z0-9-]*)""")
private val RX_PRODUCT = Regex("""/(?:collections/[^/]+/)?products/([a-z0-9][a-z0-9-]*)""")
private val RX_SPACES = Regex("\\s+")
private val RX_COVER_WORDS = Regex("""(?i)^(?:(?:book\s+)?cover(?:\s+image)?\s+(?:not\s+available\s+)?(?:of|for)|image\s+of|picture\s+of)\s+""")

/**
 * Lists of books to track on Deals that aren't an Amazon wish list: a Bookswagon, Atlantic Books,
 * Crossword, Kitabay or Champaca wishlist (read off the page you're signed in to, in the app), or a plain CSV file. Each comes out
 * as [Row]s, tracked by [io.github.prithirajn.readync.ui.importList].
 */
object ListImport {
    /** One book to track: a shop page to follow, or what it is (title, author, ISBN) to look for. */
    data class Row(val title: String? = null, val author: String? = null, val isbn: String? = null, val link: String? = null, val target: Double? = null)

    /** The shops whose wishlist is read off its page, signed in, in the app. */
    data class WishShop(val id: String, val name: String, val start: String, val help: String)

    val wishShops = listOf(
        WishShop(
            "bookswagon", "Bookswagon", "https://www.bookswagon.com/wishlist",
            "Sign in (Menu › Sign In), open Menu › My Wishlist, scroll to its end, then tap Import.",
        ),
        WishShop(
            "atlantic", "Atlantic Books", "https://atlanticbooks.com/account",
            "Sign in, open your wishlist (the heart, or from your account), scroll to its end, then tap Import.",
        ),
        WishShop(
            "crossword", "Crossword", "https://www.crossword.in/account",
            "Sign in, open your wishlist (the heart at the top, or from your account), scroll to its end, then tap Import.",
        ),
        WishShop(
            "kitabay", "Kitabay", "https://kitabay.com/a/wishlist-hero/wishlist",
            "Sign in if it asks, let your wishlist show, scroll to its end, then tap Import.",
        ),
        WishShop(
            "champaca", "Champaca", "https://champaca.in/account",
            "Sign in, open your wishlist (or a list you saved), scroll to its end, then tap Import.",
        ),
    )

    /**
     * Run on a wishlist's page: every book page it links to (a shop's own links, kept once each), as
     * JSON [{href, text}], the link's text or its picture's alt being the book's name.
     */
    const val PAGE_LINKS_JS = """(function(){var seen={},out=[];
document.querySelectorAll('a[href]').forEach(function(a){var h=a.href.split('#')[0].split('?')[0];
if(!/\/book\/[^\/]+\/\d{13}$/.test(h)&&!/\/products\/[a-z0-9-]+$/.test(h))return;
var t=(a.innerText||'').trim();if(!t){var i=a.querySelector('img');if(i)t=i.alt||'';}
if(seen[h]){if(t&&!seen[h].text)seen[h].text=t;return;}seen[h]={href:h,text:t};out.push(seen[h]);});
if(!out.length)document.querySelectorAll('img').forEach(function(i){var m=(i.currentSrc||i.src||'').match(/97[89]\d{10}/);
if(!m||seen['isbn:'+m[0]])return;seen['isbn:'+m[0]]=1;out.push({href:'isbn:'+m[0],text:i.alt||''});});
return JSON.stringify(out);})()"""

    /** The book pages of [shop] in what [PAGE_LINKS_JS] gave (as JSON), each as a [Row] to follow. */
    fun fromPage(shop: String, json: String): List<Row> {
        val arr = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = LinkedHashMap<String, Row>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val href = o.optString("href")
            // The link's text, or its cover's description ("Cover of Crone", "Cover not available
            // for …" on Bookswagon): the book's name without the words about the picture.
            val name = o.optString("text").replace(RX_SPACES, " ").trim().replace(RX_COVER_WORDS, "").trim().takeIf { it.length in 2..200 }
            when (shop) {
                // No book links on the page (items opened by script): their covers' ISBNs.
                "bookswagon" -> if (href.startsWith("isbn:")) out.putIfAbsent(href.removePrefix("isbn:"), Row(title = name, isbn = href.removePrefix("isbn:"))) else RX_BW.find(href)?.let { m ->
                    out.putIfAbsent(m.groupValues[1], Row(title = name, isbn = m.groupValues[1], link = "https://www.bookswagon.com" + m.value.substringAfter("bookswagon.com")))
                }
                "atlantic" -> RX_AB.find(href)?.let { m ->
                    val h = m.groupValues[1]
                    out.putIfAbsent(h, Row(title = name, link = "https://atlanticbooks.com/products/$h"))
                }
                // Other Shopify shops: their own /products/ pages (a related-books row on another shop's site isn't taken).
                else -> BookPrices.SHOPIFY[shop]?.let { base ->
                    val host = BookPrices.host(base)
                    if (BookPrices.host(href) == host) RX_PRODUCT.find(href)?.let { m ->
                        val h = m.groupValues[1]
                        out.putIfAbsent(h, Row(title = name, link = "$base/products/$h"))
                    }
                }
            }
        }
        return out.values.toList()
    }

    /** Why a CSV gave nothing, to say. */
    class CsvException(message: String) : Exception(message)

    /**
     * A CSV file's books. With a header row, its columns are found by name (Title, Author, ISBN /
     * ISBN13, Link / URL, Target price; Goodreads' and StoryGraph's exports work as they are, only
     * their to-read rows taken). Without one: title, author, ISBN in that order, and any cell that's a
     * web address is a shop page. A file of only links (one per line) works too. At most [max] rows.
     */
    fun fromCsv(text: String, max: Int = 300): List<Row> {
        val rows = parseCsv(text.removePrefix("\uFEFF")).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) throw CsvException("That file is empty")
        val head = rows.first().map { it.trim().lowercase() }
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOf(n).takeIf { it >= 0 } }
        val title = col("title", "book title", "book", "name")
        val author = col("author", "authors", "author l-f", "by", "writer")
        val isbn13 = col("isbn13", "isbn/uid", "isbn 13", "ean")
        val isbn = col("isbn", "isbn10", "isbn 10")
        val link = col("link", "url", "store link", "page", "shop link")
        val target = col("target", "target price", "max price", "my price", "alert price", "buy under")
        val shelf = col("exclusive shelf", "read status")
        val hasHead = listOf(title, author, isbn13, isbn, link).any { it != null }
        val body = if (hasHead) rows.drop(1) else rows
        val out = ArrayList<Row>()
        for (r in body) {
            fun at(i: Int?) = i?.let { r.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() }
            val row = if (hasHead) {
                // Goodreads and StoryGraph exports: the to-read shelf only (a "to-read" column value).
                val s = at(shelf)?.lowercase()
                if (shelf != null && s != null && s.replace(" ", "-") !in setOf("to-read", "want-to-read", "wishlist", "wish-list", "to-buy")) continue
                Row(at(title), at(author), cleanIsbn(at(isbn13)) ?: cleanIsbn(at(isbn)), at(link)?.takeIf { RX_LINK.matches(it) }, at(target)?.let(::price))
            } else {
                val cells = r.map { it.trim() }.filter { it.isNotEmpty() }
                val url = cells.firstOrNull { RX_LINK.matches(it) }
                val words = cells.filter { !RX_LINK.matches(it) && cleanIsbn(it) == null }
                Row(words.getOrNull(0), words.getOrNull(1), cells.firstNotNullOfOrNull { cleanIsbn(it) }, url)
            }
            if (row.title == null && row.isbn == null && row.link == null) continue
            out += row
            if (out.size >= max) break
        }
        if (out.isEmpty()) throw CsvException(
            if (hasHead) "No books in that file: it needs a Title, ISBN or Link column (and, for a Goodreads export, books on to-read)"
            else "No books in that file: put a title, author and ISBN (or a shop link) on each line",
        )
        return out
    }

    /** An ISBN from a cell as exports write it (="9780…", with dashes), else null. */
    internal fun cleanIsbn(cell: String?): String? {
        val d = cell?.removePrefix("=")?.trim('"', ' ')?.replace("-", "")?.replace(" ", "")?.uppercase() ?: return null
        return d.takeIf { RX_ISBN.matches(it) }
    }

    private fun price(cell: String): Double? = cell.filter { it.isDigit() || it == '.' }.toDoubleOrNull()?.takeIf { it > 0 }

    /** Rows of cells: commas (or semicolons or tabs, whichever the first line has most of), quotes as RFC 4180. */
    internal fun parseCsv(text: String): List<List<String>> {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val sep = listOf(',', ';', '\t').maxBy { c -> firstLine.count { it == c } }.takeIf { c -> firstLine.count { it == c } > 0 } ?: ','
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                sep -> { row += cell.toString(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = ArrayList() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }
}
