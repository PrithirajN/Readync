package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Web novels kept on your CrossPoint reader as one EPUB each (8 Dec), searched and browsed on
 * Royal Road, Scribble Hub and AO3, and brought up to date with only their new chapters.
 *
 * The books use the same layout as the reader's own web novel plugin, so a book made by either
 * one can be updated by the other: /RoyalRoad, /ScribbleHub and /AO3 folders, an index at
 * /RoyalRoad/library.json, and inside each EPUB a META-INF/royalroad.json listing its chapters
 * by their site ids. The spine is [cover] + title page + chapters, so when a book is rebuilt the
 * reading place and every highlight are moved to the same chapter, found by its id.
 */
object NovelShelf {
    enum class Src(val key: String, val siteName: String, val dir: String, val delayMs: Long, val base: String) {
        RR("rr", "Royal Road", "/RoyalRoad", 1200, "https://www.royalroad.com"),
        SH("sh", "Scribble Hub", "/ScribbleHub", 7500, "https://www.scribblehub.com"),
        AO("ao", "AO3", "/AO3", 3000, "https://archiveofourown.org"),
    }

    const val ROOT = "/RoyalRoad"
    const val LIB_FILE = "library.json"
    private const val CHECKPOINT_EVERY = 50
    val STATUSES = listOf("ONGOING", "COMPLETED", "HIATUS", "STUB", "DROPPED", "INACTIVE")

    /** Royal Road's lists and genres, for browsing. */
    val LISTS = listOf(
        "trending" to "Trending", "best-rated" to "Best Rated", "rising-stars" to "Rising Stars",
        "weekly-popular" to "Popular This Week", "latest-updates" to "Latest Updates",
        "active-popular" to "Popular Ongoing", "complete" to "Popular Completed",
    )
    val GENRES = listOf(
        "" to "All genres", "action" to "Action", "adventure" to "Adventure", "comedy" to "Comedy",
        "contemporary" to "Contemporary", "drama" to "Drama", "fantasy" to "Fantasy", "historical" to "Historical",
        "horror" to "Horror", "mystery" to "Mystery", "psychological" to "Psychological", "romance" to "Romance",
        "satire" to "Satire", "sci_fi" to "Sci-fi", "tragedy" to "Tragedy", "litrpg" to "LitRPG",
        "progression" to "Progression", "gamelit" to "GameLit",
    )

    /** Readync's own story sites a book can be made from. */
    val sites = setOf("Royal Road", "Scribble Hub", "AO3")
    fun canBuild(web: io.github.prithirajn.readync.data.WebNovel?): Boolean = web != null && web.site in sites

    class ShelfException(message: String) : Exception(message)

    /** Set to stop the running job between chapters. */
    val stop = AtomicBoolean(false)

    // ---- links ----

    fun sourceOf(url: String?): Src {
        val u = (url ?: "").lowercase()
        return when {
            "scribblehub.com" in u -> Src.SH
            "archiveofourown.org" in u || "ao3.org" in u -> Src.AO
            else -> Src.RR
        }
    }

    fun fictionId(url: String?): String? {
        val u = url ?: return null
        return when (sourceOf(u)) {
            Src.SH -> Regex("/series/(\\d+)").find(u)?.let { "sh-" + it.groupValues[1] }
            Src.AO -> Regex("/works/(\\d+)").find(u)?.let { "ao-" + it.groupValues[1] }
            Src.RR -> Regex("/fiction/(\\d+)").find(u)?.groupValues?.get(1)
        }
    }

    fun shSeriesUrl(url: String): String {
        val m = Regex("/series/(\\d+)(?:/([^/?#]+))?").find(url) ?: return url
        return Src.SH.base + "/series/" + m.groupValues[1] + "/" + (m.groupValues[2].takeIf { it.isNotEmpty() }?.let { "$it/" } ?: "")
    }

    private fun aoWorkId(url: String) = Regex("/works/(\\d+)").find(url)?.groupValues?.get(1)
    fun aoWorkUrl(url: String) = Src.AO.base + "/works/" + aoWorkId(url)
    fun aoAdult(u: String) = u + (if ('?' in u) "&" else "?") + "view_adult=true"

    /** A pasted link as the story's own page, or null when it isn't a Royal Road, Scribble Hub or AO3 story. */
    fun storyLink(input: String): String? {
        val q = input.trim()
        Regex("royalroad\\.com/fiction/(\\d+)(?:/([^/?#\\s]+))?", RegexOption.IGNORE_CASE).find(q)?.let { m ->
            return Src.RR.base + "/fiction/" + m.groupValues[1] + (m.groupValues[2].takeIf { it.isNotEmpty() }?.let { "/$it" } ?: "")
        }
        if (Regex("scribblehub\\.com/(series|read)/", RegexOption.IGNORE_CASE).containsMatchIn(q)) {
            var url = if (q.startsWith("http")) q else "https://" + q.trimStart('/')
            Regex("/read/(\\d+)-([^/]+)").find(url)?.let { url = Src.SH.base + "/series/" + it.groupValues[1] + "/" + it.groupValues[2] + "/" }
            return shSeriesUrl(url)
        }
        if (Regex("(archiveofourown\\.org|ao3\\.org)/works/\\d+", RegexOption.IGNORE_CASE).containsMatchIn(q)) return aoWorkUrl(q)
        return null
    }

    // ---- small helpers ----

    private val BAD_XML = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\uFFFE\\uFFFF]")
    internal fun esc(s: String?): String = (s ?: "").replace(BAD_XML, "")
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    internal fun safeName(s: String?): String =
        (s ?: "Untitled").replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "Untitled" }

    private fun txt(e: Element?): String = e?.text()?.replace(Regex("\\s+"), " ")?.trim() ?: ""
    private fun num(m: MatchResult?): Int? = m?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
    private fun absFor(base: String, href: String?): String = when {
        href.isNullOrEmpty() -> ""
        Regex("^https?:", RegexOption.IGNORE_CASE).containsMatchIn(href) -> href
        href.startsWith("//") -> "https:$href"
        else -> base + (if (href.startsWith("/")) "" else "/") + href
    }
    private fun uniq(l: List<String>) = l.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    private fun pickStatus(labels: List<String>) = labels.firstOrNull { it in STATUSES } ?: "UNKNOWN"
    private fun meta(doc: Document, names: List<String>): String {
        for (n in names) doc.selectFirst("meta[property=\"$n\"], meta[name=\"$n\"]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    internal fun nowIso(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    /** The plugin's image name hash (FNV-1a over UTF-16 units), so both tools name pictures alike. */
    internal fun fnv(s: String): String {
        var h = 0x811c9dc5.toInt()
        for (ch in s) { h = h xor ch.code; h *= 0x01000193 }
        return "%08x".format(h.toLong() and 0xFFFFFFFFL)
    }

    // ---- pages ----

    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    private fun shHeaders(referer: String?) = mapOf(
        "Referer" to (referer ?: (Src.SH.base + "/")), "Sec-Fetch-Dest" to "document", "Sec-Fetch-Mode" to "navigate", "Sec-Fetch-Site" to "same-origin",
    )

    /** A page from a story site, without your sign-in; tried three times with the site's waits. Tests swap it. */
    @Volatile var fetcher: (url: String, referer: String?) -> String = ::fetchPage

    private fun fetchPage(url: String, referer: String?): String {
        val src = sourceOf(url)
        var last = ""
        for (attempt in 1..3) {
            if (stop.get()) throw ShelfException("Stopped")
            val headers = mapOf("User-Agent" to UA, "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "Accept-Language" to "en-US,en;q=0.9") +
                (if (src == Src.SH) shHeaders(referer) else emptyMap())
            val r = runCatching { Http.request("GET", url, headers, timeoutMs = 25_000) }.getOrNull()
            if (r != null && r.ok && !WebNovels.looksBlocked(r.code, r.body)) return r.body
            if (r?.code == 404) throw ShelfException("Page not found on ${src.siteName}: $url")
            // Past a bot check: the app's own clean browser (no sign-ins).
            WebNovels.cleanBrowser?.let { b -> runCatching { b(url) }.getOrNull() }?.takeIf { it.isNotBlank() && !WebNovels.looksBlocked(200, it) }?.let { return it }
            last = when (r?.code) {
                null -> "${src.siteName} didn't answer"
                429 -> "${src.siteName} says too many requests"
                403 -> "${src.siteName} refused the request (its bot check)"
                else -> "${src.siteName} answered HTTP ${r.code}"
            }
            if (attempt < 3) pause((if (r?.code == 429) 60_000L else if (r?.code == 403) 30_000L else 10_000L) * attempt)
        }
        throw ShelfException("$last: $url")
    }

    internal fun pause(ms: Long) {
        var left = ms
        while (left > 0 && !stop.get()) { Thread.sleep(minOf(500, left)); left -= 500 }
    }

    private fun doc(url: String, referer: String? = null): Document = Jsoup.parse(fetcher(url, referer), url)

    // ---- shapes ----

    data class Chapter(val id: String, val title: String, val url: String?, val bodyHtml: String? = null)

    data class Fiction(
        val id: String, val url: String, val source: Src, val title: String, val author: String, val status: String,
        val coverUrl: String, val genres: List<String>, val descriptionX: String, val descriptionText: String,
        val chapters: List<Chapter>, val total: Int?, val partial: Boolean = false, val firstPage: List<Chapter> = emptyList(),
    )

    /** A search or list result. */
    data class Found(
        val id: String, val source: Src, val title: String, val author: String?, val url: String, val status: String,
        val chapters: Int?, val genres: List<String>, val coverUrl: String, val blurb: String,
    )

    /** Chapters from..to (1-based; to null = up to the newest, so updates keep adding). */
    data class Range(val from: Int = 1, val to: Int? = null) {
        val all get() = from <= 1 && to == null
        fun json(): Any = if (all) JSONObject.NULL else JSONObject().put("from", from).put("to", to ?: JSONObject.NULL)
        companion object {
            fun of(o: Any?): Range? = (o as? JSONObject)?.let { Range(it.optInt("from", 1).coerceAtLeast(1), if (it.isNull("to")) null else it.optInt("to").takeIf { t -> t > 0 }) }?.takeIf { !it.all }
        }
    }

    /** A book in /RoyalRoad/library.json. */
    data class Entry(
        val id: String, val title: String, val author: String, val url: String, val file: String, val dir: String, val source: Src,
        val status: String, val chapters: Int, val online: Int?, val genres: List<String>, val coverUrl: String, val range: Range?,
        val checked: String?, val ids: List<String>?, val newCount: Int?,
    ) {
        val path get() = dir.trimEnd('/') + "/" + file
        companion object {
            fun of(id: String, o: JSONObject): Entry = Entry(
                id, o.optString("title", "Untitled"), o.optString("author", ""), o.optString("url"), o.optString("file"),
                o.optString("dir").ifEmpty { ROOT }, sourceOf(o.optString("url")), o.optString("status", "UNKNOWN"),
                o.optInt("chapters", 0), if (o.isNull("online")) null else o.optInt("online"),
                o.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
                o.optString("coverUrl", ""), Range.of(o.opt("range")), o.optString("checked").ifEmpty { null },
                o.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.optString(it) } },
                if (o.has("newCount") && !o.isNull("newCount")) o.optInt("newCount") else null,
            )
        }
    }

    fun entries(lib: JSONObject): List<Entry> = lib.keys().asSequence().mapNotNull { k -> lib.optJSONObject(k)?.let { Entry.of(k, it) } }.toList()

    // ---- Royal Road ----

    private fun bookJsonLd(doc: Document): JSONObject? {
        for (s in doc.select("script[type=application/ld+json]")) {
            val d = runCatching { org.json.JSONTokener(s.data().trim()).nextValue() }.getOrNull()
            val list = when (d) { is JSONArray -> (0 until d.length()).mapNotNull { d.optJSONObject(it) }; is JSONObject -> listOf(d); else -> emptyList() }
            list.firstOrNull { it.optString("@type") == "Book" }?.let { return it }
        }
        return null
    }

    private fun tagsIn(el: Element) = uniq(el.select("a.fiction-tag, a[href*=tagsAdd=]").map { txt(it) })

    /** A result card's own text: a fiction's link heading, walked up to the block with its cover and counts. */
    internal fun parseSearch(html: String): List<Found> {
        val doc = Jsoup.parse(html, Src.RR.base)
        val out = LinkedHashMap<String, Found>()
        val heads = doc.select(".fiction-list-item .fiction-title a, h2 a[href^=/fiction/]")
        for (a in heads) {
            val href = a.attr("href")
            val id = fictionId(href) ?: continue
            if (id in out) continue
            var card: Element = a.closest(".fiction-list-item") ?: a
            if (card === a) {
                var e: Element? = a
                for (i in 0 until 8) {
                    e = e?.parent() ?: break
                    if (e.selectFirst("img") != null && Regex("Chapters", RegexOption.IGNORE_CASE).containsMatchIn(e.text())) { card = e; break }
                }
            }
            val t = txt(card)
            val img = card.selectFirst("img")
            val coverSrc = img?.attr("data-src")?.ifEmpty { null } ?: img?.attr("src") ?: ""
            val desc = card.selectFirst("[id^=description]")?.let { txt(it) }
                ?: card.children().filter { it.selectFirst("h2, img") == null && it.selectFirst("a[href*=tagsAdd=]") == null && it.text().length > 60 && !Regex("CHAPTERS|FOLLOWERS", RegexOption.IGNORE_CASE).containsMatchIn(it.text()) }
                    .maxByOrNull { it.text().length }?.let { txt(it) }
                ?: t.substringAfter("VIEWS", "").trim()
            val labels = card.select(".label, span").map { txt(it).uppercase() }
            out[id] = Found(
                id, Src.RR, txt(a), card.selectFirst("a[href^=/profile/]")?.let { txt(it).removePrefix("by ").trim() }, absFor(Src.RR.base, href).substringBefore('?'),
                pickStatus(labels), num(Regex("([\\d,]+)\\s+Chapters?", RegexOption.IGNORE_CASE).find(t)), tagsIn(card),
                if (coverSrc.isNotEmpty() && !Regex("nocover|^data:", RegexOption.IGNORE_CASE).containsMatchIn(coverSrc)) absFor(Src.RR.base, coverSrc) else "",
                desc.take(400),
            )
        }
        return out.values.toList()
    }

    internal fun parseChapterList(html: String, doc: Document): List<Chapter> {
        Regex("window\\.chapters\\s*=\\s*(\\[[\\s\\S]*?\\])\\s*;").find(html)?.let { m ->
            runCatching {
                val a = JSONArray(m.groupValues[1])
                val l = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.has("id") && !it.isNull("id") }
                val sorted = if (l.isNotEmpty() && l[0].has("order")) l.sortedBy { it.optDouble("order") } else l
                return sorted.map { c -> Chapter(c.get("id").toString().removeSuffix(".0"), c.optString("title", "Chapter").trim().ifEmpty { "Chapter" }, absFor(Src.RR.base, c.optString("url"))) }
            }
        }
        return doc.select("#chapters tbody tr, table tbody tr").mapNotNull { tr ->
            val a = tr.selectFirst("a[href*=/chapter/]")
            val href = tr.attr("data-url").ifEmpty { a?.attr("href") ?: "" }
            val id = Regex("/chapter/(\\d+)").find(href)?.groupValues?.get(1) ?: return@mapNotNull null
            Chapter(id, txt(a).ifEmpty { "Chapter" }, absFor(Src.RR.base, href))
        }
    }

    internal fun parseFiction(html: String, url: String): Fiction {
        val doc = Jsoup.parse(html, url)
        val ld = bookJsonLd(doc)
        val header = doc.selectFirst(".fic-header") ?: doc
        val ogTitle = meta(doc, listOf("og:title")).replace(Regex("\\s*\\|\\s*Royal Road\\s*$", RegexOption.IGNORE_CASE), "")
        val title = txt(doc.selectFirst(".fic-header h1")).ifEmpty { txt(doc.selectFirst(".fic-title h1")) }.ifEmpty { ld?.optString("name")?.trim() ?: "" }
            .ifEmpty { ogTitle }.ifEmpty { txt(doc.selectFirst("h1")) }.ifEmpty { "Untitled" }
        val ldAuthor = ld?.opt("author").let { (it as? JSONArray)?.optJSONObject(0) ?: it as? JSONObject }?.optString("name")?.trim() ?: ""
        val author = txt(header.selectFirst("a[href^=/profile/]")).ifEmpty { meta(doc, listOf("books:author")) }.ifEmpty { ldAuthor }
            .ifEmpty { txt(doc.selectFirst(".fic-title h4 a")) }.ifEmpty { "Unknown" }
        var status = pickStatus(doc.select(".fiction-info .label, .fic-header .label, span.label").map { txt(it).uppercase() })
        if (status == "UNKNOWN") {
            fun own(e: Element) = e.textNodes().joinToString(" ") { it.text() }.replace(Regex("\\s+"), " ").trim().uppercase()
            for (scope in listOf<Element>(header, doc)) {
                scope.select("span, a, div, p, li, label").firstOrNull { own(it) in STATUSES }?.let { status = own(it) }
                if (status != "UNKNOWN") break
            }
        }
        val coverEl = doc.selectFirst(".cover-art-container img, img.thumbnail, img[data-type=cover]")
        val coverUrl = absFor(Src.RR.base, meta(doc, listOf("og:image", "twitter:image")).ifEmpty { coverEl?.attr("src") ?: "" })
        var descEl: Element? = doc.selectFirst(".description .hidden-content, .fiction-info .description, div.description")
        if (descEl == null && !ld?.optString("description").isNullOrEmpty()) descEl = Jsoup.parseBodyFragment(ld!!.optString("description")).body()
        val og = meta(doc, listOf("og:description", "description"))
        val descriptionX = descEl?.let { toXhtml(it) } ?: if (og.isNotEmpty()) "<p>${esc(og)}</p>" else ""
        var genres = tagsIn(doc)
        if (genres.isEmpty()) ld?.optJSONArray("genre")?.let { a ->
            genres = uniq((0 until a.length()).map { val g = a.optString(it); Regex("genre=([^&]+)").find(g)?.groupValues?.get(1)?.let { x -> java.net.URLDecoder.decode(x, "UTF-8").replace('_', ' ') } ?: g })
        }
        val chapters = parseChapterList(html, doc)
        return Fiction(
            fictionId(url) ?: "", url.substringBefore('?'), Src.RR, title, author, status, coverUrl, genres, descriptionX,
            descEl?.let { d -> d.select("p").map { txt(it) }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { txt(d) } } ?: og,
            chapters, chapters.size,
        )
    }

    // ---- Scribble Hub ----

    private val SH_STATUS = Regex("\\b(ongoing|completed|hiatus|dropped)\\b", RegexOption.IGNORE_CASE)
    private fun spaced(e: Element) = e.select("*").flatMap { it.textNodes() }.joinToString(" ") { it.wholeText }.replace(Regex("\\s+"), " ").trim()

    private fun shStatus(doc: Document): String {
        for (el in doc.select(".widget_fic_similar li, .fic_stats span, .rnd_stats, .copyright, [class*=status]")) {
            SH_STATUS.find(spaced(el))?.let { return it.groupValues[1].uppercase() }
        }
        return Regex("Status\\s*:?\\s*(Ongoing|Completed|Hiatus|Dropped)", RegexOption.IGNORE_CASE).find(doc.body()?.text() ?: "")?.groupValues?.get(1)?.uppercase() ?: "UNKNOWN"
    }

    private fun shTocPage(doc: Document): List<Chapter> = doc.select("a.toc_a").mapNotNull { a ->
        val href = absFor(Src.SH.base, a.attr("href"))
        val id = Regex("/chapter/(\\d+)").find(href)?.groupValues?.get(1) ?: return@mapNotNull null
        Chapter("sh$id", txt(a).ifEmpty { "Chapter" }, href)
    }

    internal fun shParseFiction(doc: Document, url: String): Fiction {
        val desc = doc.selectFirst(".wi_fic_desc")
        desc?.select(".dots, .morelink")?.remove()
        val coverEl = doc.selectFirst("div.fic_image img")
        val total = txt(doc.selectFirst("span.cnt_toc")).replace(",", "").toIntOrNull()
        return Fiction(
            fictionId(url) ?: "", shSeriesUrl(url), Src.SH,
            txt(doc.selectFirst("div.fic_title")).ifEmpty { meta(doc, listOf("og:title")) }.ifEmpty { "Untitled" },
            txt(doc.selectFirst("span.auth_name_fic")).ifEmpty { "Unknown" }, shStatus(doc),
            absFor(Src.SH.base, coverEl?.attr("data-src")?.ifEmpty { null } ?: coverEl?.attr("src")?.ifEmpty { null } ?: meta(doc, listOf("og:image"))),
            uniq(doc.select("a.fic_genre, [property=genre]").map { txt(it) }),
            desc?.let { toXhtml(it) } ?: "",
            desc?.let { d -> d.select("p").map { txt(it) }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { txt(d) } } ?: "",
            emptyList(), total?.takeIf { it > 0 }, firstPage = shTocPage(doc),
        )
    }

    private fun shPeek(url: String): Fiction {
        val f = shParseFiction(doc(shSeriesUrl(url), Src.SH.base + "/"), url)
        if (f.id.isEmpty()) throw ShelfException("Not a Scribble Hub series link: $url")
        return f
    }

    /** The chapter list, oldest first; with [known], reading stops at the first page that reaches a chapter the book has. */
    private fun shFiction(url: String, known: Set<String>?, step: (String) -> Unit): Fiction {
        val f = shPeek(url)
        val seen = HashSet<String>()
        val newestFirst = ArrayList<Chapter>()
        fun add(l: List<Chapter>) = l.filter { seen.add(it.id) }.also { newestFirst += it }.size
        fun reached(l: List<Chapter>) = known != null && l.any { it.id in known }
        add(f.firstPage)
        var partial = reached(f.firstPage)
        var referer = f.url
        var page = 1
        val perPage = maxOf(1, f.firstPage.size)
        while (!partial && f.firstPage.isNotEmpty() && (f.total == null || newestFirst.size < f.total)) {
            if (stop.get()) throw ShelfException("Stopped")
            page++
            step("Reading the chapter list, page $page" + (f.total?.let { " of ${(it + perPage - 1) / perPage}" } ?: ""))
            pause(Src.SH.delayMs)
            val u = f.url + "?toc=" + page
            val list = shTocPage(doc(u, referer))
            referer = u
            if (add(list) == 0) break
            if (reached(list)) partial = true
        }
        val chapters = newestFirst.reversed()
        return f.copy(chapters = chapters, partial = partial, total = f.total ?: chapters.size)
    }

    internal fun shParseSearch(html: String): List<Found> {
        val doc = Jsoup.parse(html, Src.SH.base)
        var boxes = doc.select(".search_main_box").toList()
        if (boxes.isEmpty()) {
            val byId = LinkedHashMap<String, Element>()
            for (a in doc.select("a[href*=/series/]")) {
                val id = fictionId(absFor(Src.SH.base, a.attr("href"))) ?: continue
                if (id !in byId) byId[id] = a.closest("li, article, div") ?: a
            }
            boxes = byId.values.toList()
        }
        return boxes.mapNotNull { box ->
            val a = box.selectFirst(".search_title a") ?: box.selectFirst("a[href*=/series/]") ?: return@mapNotNull null
            val url = shSeriesUrl(absFor(Src.SH.base, a.attr("href")))
            val id = fictionId(url) ?: return@mapNotNull null
            val img = box.selectFirst("img")
            val t = spaced(box)
            val genres = uniq(box.select("a.fic_genre").map { txt(it) })
            val clone = box.clone()
            clone.select(".search_title, .search_stats, [class*=stat], .fdi, a.fic_genre, .search_genre, img").remove()
            val coverSrc = img?.attr("data-src")?.ifEmpty { null } ?: img?.attr("src") ?: ""
            Found(
                id, Src.SH, txt(a), null, url, SH_STATUS.find(t)?.groupValues?.get(1)?.uppercase() ?: "UNKNOWN",
                num(Regex("([\\d,]+)\\s+Chapters?", RegexOption.IGNORE_CASE).find(t)), genres,
                if (coverSrc.isNotEmpty() && !Regex("noimage|nocover|^data:", RegexOption.IGNORE_CASE).containsMatchIn(coverSrc)) absFor(Src.SH.base, coverSrc) else "",
                txt(clone).replace(txt(a), "").trim().take(400),
            )
        }.distinctBy { it.id }
    }

    // ---- AO3 ----

    private data class AoCount(val done: Int?, val planned: Int?, val status: String)
    private fun aoChapters(text: String): AoCount {
        val m = Regex("(\\d[\\d,]*)\\s*/\\s*(\\d[\\d,]*|\\?)").find(text) ?: return AoCount(null, null, "UNKNOWN")
        val done = m.groupValues[1].replace(",", "").toInt()
        val planned = if (m.groupValues[2] == "?") null else m.groupValues[2].replace(",", "").toInt()
        return AoCount(done, planned, if (planned != null && done >= planned) "COMPLETED" else "ONGOING")
    }

    private fun aoCheckOpen(doc: Document, url: String) {
        if (doc.selectFirst("#chapters, h2.title.heading, ol.chapter.index, li.work.blurb, #workskin") != null) return
        if (Regex("registered users|log in|sign in", RegexOption.IGNORE_CASE).containsMatchIn(doc.text())) throw ShelfException("This AO3 work is only for signed-in AO3 users, so it can't be downloaded here.")
        throw ShelfException("AO3's page didn't load as expected: $url")
    }

    private fun aoMeta(doc: Document, url: String): Fiction {
        val metaEl: Element = doc.selectFirst("dl.work.meta, dl.meta") ?: doc
        fun tags(sel: String) = uniq(metaEl.select(sel).map { txt(it) })
        val ch = aoChapters(txt(doc.selectFirst("dd.chapters")))
        val summary = doc.selectFirst("div.summary blockquote, .summary .userstuff")
        return Fiction(
            "ao-" + aoWorkId(url), aoWorkUrl(url), Src.AO, txt(doc.selectFirst("h2.title.heading, h2.heading")).ifEmpty { "Untitled" },
            uniq(doc.select("a[rel=author]").map { txt(it) }).joinToString(", ").ifEmpty { "Anonymous" }, ch.status, "",
            tags("dd.fandom a") + tags("dd.freeform a").take(6),
            summary?.let { toXhtml(it) } ?: "",
            summary?.let { s -> s.select("p").map { txt(it) }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { txt(s) } } ?: "",
            emptyList(), ch.done,
        )
    }

    private fun aoBody(userstuff: Element?): String {
        val box = Jsoup.parseBodyFragment("<div id=\"ao3body\">" + (userstuff?.html() ?: "") + "</div>")
        box.select("h3.landmark").remove()
        return box.body().html()
    }

    private fun aoTitle(n: Int, name: String?): String {
        val rest = (name ?: "").replace(Regex("^\\s*\\d+\\.\\s*"), "").trim()
        return "Chapter $n" + if (rest.isNotEmpty() && !Regex("^chapter\\s+$n$", RegexOption.IGNORE_CASE).matches(rest)) ": $rest" else ""
    }

    private fun aoFullWork(url: String): Fiction {
        val u = aoAdult(aoWorkUrl(url) + "?view_full_work=true")
        val d = doc(u)
        aoCheckOpen(d, u)
        val f = aoMeta(d, url)
        val wid = aoWorkId(url)
        val blocks = d.select("#chapters > div.chapter")
        val chapters = if (blocks.isEmpty()) {
            val body = d.selectFirst("#chapters .userstuff") ?: d.selectFirst("#chapters")
            listOf(Chapter("ao-w$wid", f.title, aoAdult(aoWorkUrl(url)), aoBody(body)))
        } else blocks.mapIndexed { i, b ->
            val a = b.selectFirst("h3.title a")
            val cid = Regex("/chapters/(\\d+)").find(a?.attr("href") ?: "")?.groupValues?.get(1)
            val name = txt(b.selectFirst("h3.title")).replace(Regex("^Chapter\\s+\\d+\\s*:?\\s*", RegexOption.IGNORE_CASE), "")
            Chapter(
                if (cid != null) "ao$cid" else "ao-$wid-${i + 1}", aoTitle(i + 1, name),
                cid?.let { aoAdult(Src.AO.base + "/works/$wid/chapters/$it") }, aoBody(b.selectFirst("div.userstuff[role=article], div.userstuff")),
            )
        }
        return f.copy(chapters = chapters, total = maxOf(f.total ?: 0, chapters.size))
    }

    private fun aoChapterList(url: String): List<Chapter> {
        val u = aoAdult(aoWorkUrl(url) + "/navigate")
        val d = doc(u)
        aoCheckOpen(d, u)
        val wid = aoWorkId(url)
        return d.select("ol.chapter.index a, ol.index a").mapIndexedNotNull { i, a ->
            val cid = Regex("/chapters/(\\d+)").find(a.attr("href"))?.groupValues?.get(1) ?: return@mapIndexedNotNull null
            Chapter("ao$cid", aoTitle(i + 1, txt(a)), aoAdult(Src.AO.base + "/works/$wid/chapters/$cid"))
        }
    }

    /** A one-shot kept as "ao-w<work>": when it grows chapters, that text is chapter 1. */
    private fun aoKeepOneShotId(list: List<Chapter>, url: String, known: Set<String>?): List<Chapter> {
        val w = "ao-w" + aoWorkId(url)
        return if (known != null && w in known && list.isNotEmpty() && list[0].id !in known) listOf(list[0].copy(id = w)) + list.drop(1) else list
    }

    private fun aoFiction(url: String, known: Set<String>?): Fiction {
        if (known == null) return aoFullWork(url)
        val wu = aoAdult(aoWorkUrl(url))
        val wd = doc(wu)
        aoCheckOpen(wd, wu)
        val f = aoMeta(wd, url)
        if (wd.selectFirst("li.chapter, #chapter_index, ul#chapter_index") == null) {
            return f.copy(chapters = listOf(Chapter("ao-w" + aoWorkId(url), f.title, wu, aoBody(wd.selectFirst("#chapters .userstuff") ?: wd.selectFirst("#chapters")))))
        }
        pause(Src.AO.delayMs)
        val list = aoKeepOneShotId(aoChapterList(url), url, known)
        return f.copy(chapters = list, total = maxOf(f.total ?: 0, list.size))
    }

    private fun aoChapterBody(c: Chapter): String {
        val d = doc(c.url!!)
        aoCheckOpen(d, c.url)
        return aoBody(d.selectFirst("#chapters div.userstuff[role=article]") ?: d.selectFirst("#chapters .userstuff"))
    }

    internal fun aoParseSearch(html: String): List<Found> = Jsoup.parse(html, Src.AO.base).select("li.work.blurb, li.blurb.work").mapNotNull { li ->
        val a = li.select("h4.heading a").firstOrNull { Regex("/works/\\d+").containsMatchIn(it.attr("href")) } ?: return@mapNotNull null
        val url = aoWorkUrl(absFor(Src.AO.base, a.attr("href")))
        val ch = aoChapters(txt(li.selectFirst("dd.chapters")))
        val status = when {
            li.selectFirst(".complete-yes") != null -> "COMPLETED"
            li.selectFirst(".complete-no") != null && ch.status == "UNKNOWN" -> "ONGOING"
            else -> ch.status
        }
        Found(
            "ao-" + aoWorkId(url), Src.AO, txt(a), uniq(li.select("a[rel=author]").map { txt(it) }).joinToString(", "), url, status, ch.done,
            uniq(li.select("h5.fandoms a").map { txt(it) }) + uniq(li.select("li.freeforms a").map { txt(it) }).take(4), "",
            txt(li.selectFirst("blockquote.summary, .summary")).take(400),
        )
    }

    // ---- any site ----

    fun fiction(url: String, known: Set<String>? = null, step: (String) -> Unit = {}): Fiction = when (sourceOf(url)) {
        Src.SH -> shFiction(url, known, step)
        Src.AO -> aoFiction(url, known)
        Src.RR -> parseFiction(fetcher(url, null), url)
    }

    /** One story's card from its link. */
    fun peek(url: String): Found {
        val f = when (sourceOf(url)) {
            Src.SH -> shPeek(url).let { it.copy(total = it.total ?: it.firstPage.size) }
            Src.AO -> aoAdult(aoWorkUrl(url)).let { wu -> doc(wu).also { aoCheckOpen(it, wu) }.let { aoMeta(it, url) } }
            Src.RR -> parseFiction(fetcher(url, null), url).also { if (it.chapters.isEmpty()) throw ShelfException("That page didn't look like a Royal Road fiction (no chapter list)") }
        }
        return Found(f.id, f.source, f.title, f.author, f.url, f.status, f.total, f.genres, f.coverUrl, f.descriptionText.take(400))
    }

    /** A page of results: [n] is 1-based. */
    fun searchPage(src: Src, query: String, n: Int): List<Found> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        return when (src) {
            Src.AO -> aoParseSearch(fetcher(Src.AO.base + "/works/search?work_search%5Bquery%5D=" + q + (if (n > 1) "&page=$n" else ""), null))
            Src.SH -> shParseSearch(fetcher(Src.SH.base + "/series-finder/?sf=1&sh=" + q + (if (n > 1) "&pg=$n" else ""), Src.SH.base + "/"))
            Src.RR -> parseSearch(fetcher(Src.RR.base + "/fictions/search?title=" + q + (if (n > 1) "&page=$n" else ""), null))
        }
    }

    fun browsePage(list: String, genre: String, n: Int): List<Found> {
        val base = Src.RR.base + "/fictions/" + list + (if (genre.isNotEmpty()) "?genre=" + java.net.URLEncoder.encode(genre, "UTF-8") else "")
        return parseSearch(fetcher(base + (if (n > 1) (if (genre.isNotEmpty()) "&" else "?") + "page=$n" else ""), null))
    }

    // ---- chapter text ----

    /** Pictures in chapters, and covers: made by the app (Android's graphics), stubbed in tests. */
    interface Pictures {
        /** Any image as a grayscale JPEG fitting [maxW]×[maxH], or null. */
        fun jpeg(bytes: ByteArray, maxW: Int, maxH: Int, quality: Int): ByteArray?
        /** A drawn 480×800 cover for a book with none. */
        fun cover(title: String, author: String, genres: List<String>, source: Src): ByteArray?
        /** An image's bytes from the web. */
        fun fetch(url: String, referer: String?): ByteArray? = Http.bytes(url, maxBytes = 12_000_000, headers = mapOf("User-Agent" to UA) + (referer?.let { mapOf("Referer" to it) } ?: emptyMap()), timeoutMs = 30_000)
    }

    class Images(val pictures: Pictures?, val map: MutableMap<String, ByteArray> = LinkedHashMap(), val failed: MutableSet<String> = HashSet())

    internal fun parseChapter(html: String, src: Src, imgs: Images?, say: (String) -> Unit = {}): String {
        val doc = Jsoup.parse(html, src.base)
        val body = when (src) {
            Src.AO -> doc.selectFirst("#ao3body")
            Src.SH -> doc.selectFirst("#chp_raw") ?: doc.selectFirst("div.fic_row")
            Src.RR -> doc.selectFirst(".chapter-inner.chapter-content") ?: doc.selectFirst("div.chapter-inner") ?: doc.selectFirst(".chapter-content")
        } ?: throw ShelfException("Chapter text not found on the page")
        // Royal Road hides lines with random classes set to display:none.
        val hidden = HashSet<String>()
        doc.select("style").forEach { s -> Regex("\\.([A-Za-z0-9_-]+)\\s*\\{[^}]*display\\s*:\\s*none", RegexOption.IGNORE_CASE).findAll(s.data()).forEach { hidden += it.groupValues[1] } }
        body.select("[class], [style]").toList().forEach { e ->
            if (e.classNames().any { it in hidden }) e.remove()
            else if (Regex("display\\s*:\\s*none", RegexOption.IGNORE_CASE).containsMatchIn(e.attr("style"))) e.remove()
        }
        body.select(".wi_authornotes, .wi_news, .p-avatar-wrap, .sp-body > .spdiv").remove()
        body.select("p").toList().forEach { if (txt(it) == "<-->") it.remove() }
        if (imgs != null) {
            for (img in body.select("img").toList()) {
                val s = img.attr("src").ifEmpty { img.attr("data-src") }
                if (s.isEmpty()) { img.remove(); continue }
                val url = if (s.startsWith("data:")) s else runCatching { java.net.URL(java.net.URL(src.base + "/"), s).toString() }.getOrNull() ?: run { img.remove(); null } ?: continue
                val name = "img-" + fnv(url) + ".jpg"
                if (name in imgs.failed) { img.remove(); continue }
                if (name !in imgs.map) {
                    val bytes = runCatching {
                        val raw = if (url.startsWith("data:")) java.util.Base64.getMimeDecoder().decode(url.substringAfter(',')) else imgs.pictures?.fetch(url, if (src == Src.SH) Src.SH.base + "/" else null)
                        raw?.let { imgs.pictures?.jpeg(it, 480, 800, 75) }
                    }.getOrNull()
                    if (bytes == null || bytes.isEmpty()) { say("Image skipped"); imgs.failed += name; img.remove(); continue }
                    imgs.map[name] = bytes
                }
                img.attr("data-epub", "images/$name")
            }
        }
        return toXhtml(body)
    }

    private val KEEP = setOf("p", "div", "br", "hr", "em", "i", "strong", "b", "u", "s", "del", "sup", "sub", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6",
        "ul", "ol", "li", "table", "thead", "tbody", "tr", "td", "th", "pre", "code")
    private val DROP = setOf("script", "style", "iframe", "noscript", "svg", "button", "form", "input", "select", "textarea", "video", "audio", "object", "embed")

    /** HTML → clean XHTML: an allow-list of tags, no attributes but centring and kept pictures. */
    internal fun toXhtml(node: Element): String {
        val out = StringBuilder()
        for (n in node.childNodes()) {
            if (n is TextNode) { out.append(esc(n.wholeText)); continue }
            if (n !is Element) continue
            val tag = n.tagName().lowercase()
            if (tag in DROP) continue
            if (tag == "img") {
                n.attr("data-epub").takeIf { it.isNotEmpty() }?.let { out.append("<img src=\"").append(esc(it)).append("\" alt=\"").append(esc(n.attr("alt"))).append("\"/>") }
                continue
            }
            val inner = toXhtml(n)
            if (tag !in KEEP) { out.append(inner); continue }
            if (tag == "br" || tag == "hr") { out.append("<$tag/>"); continue }
            val center = Regex("text-align\\s*:\\s*center", RegexOption.IGNORE_CASE).containsMatchIn(n.attr("style")) || n.attr("align") == "center"
            out.append("<").append(tag).append(if (center) " class=\"center\"" else "").append(">").append(inner).append("</").append(tag).append(">")
        }
        return out.toString()
    }

    // ---- the EPUB ----

    private const val CSS_TEXT = "body{margin:0 4%;line-height:1.45}h1,h2{text-align:center;margin:1em 0 .8em}p{margin:0 0 .7em}" +
        ".center{text-align:center}table{border-collapse:collapse}td,th{border:1px solid #888;padding:.2em .4em}" +
        ".meta{text-align:center;font-size:.9em}img{max-width:100%;height:auto}img.cover{max-height:100%}"

    private fun page(title: String, bodyX: String) = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n" +
        "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"en\" xml:lang=\"en\">\n" +
        "<head><meta charset=\"utf-8\"/><title>" + esc(title) + "</title><link rel=\"stylesheet\" type=\"text/css\" href=\"style.css\"/></head>\n" +
        "<body>\n" + bodyX + "\n</body>\n</html>\n"

    internal fun chapterPage(title: String, bodyX: String) = page(title, "<section epub:type=\"chapter\"><h2>" + esc(title) + "</h2>\n" + bodyX + "\n</section>")

    /** A chapter in the book: its site id, title, file and page. */
    data class Kept(val id: String, val title: String, val file: String, val xhtml: String)

    /** The book's spine: [cover], title page, then the chapters. */
    internal fun spineOf(hasCover: Boolean, ids: List<String>) = (if (hasCover) listOf("#cover") else emptyList()) + "#title" + ids

    internal fun buildEpub(out: File, f: Fiction, range: Range?, publisher: String, chapters: List<Kept>, cover: ByteArray?, images: Map<String, ByteArray>) {
        val uid = "royalroad-" + f.id
        val updated = nowIso()
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun put(name: String, bytes: ByteArray, stored: Boolean = false) {
                val e = ZipEntry(name)
                if (stored) { e.method = ZipEntry.STORED; e.size = bytes.size.toLong(); e.compressedSize = bytes.size.toLong(); e.crc = CRC32().apply { update(bytes) }.value }
                z.putNextEntry(e); z.write(bytes); z.closeEntry()
            }
            fun put(name: String, s: String) = put(name, s.toByteArray(Charsets.UTF_8))
            put("mimetype", "application/epub+zip".toByteArray(), stored = true)
            z.setLevel(6)
            put("META-INF/container.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">" +
                "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>\n")
            put("META-INF/royalroad.json", JSONObject().put("fictionId", f.id).put("url", f.url).put("title", f.title).put("author", f.author).put("status", f.status)
                .put("updated", updated).put("genres", JSONArray(f.genres)).put("range", range?.json() ?: JSONObject.NULL)
                .put("chapters", JSONArray().apply { chapters.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("file", it.file)) } }).toString())
            put("OEBPS/style.css", CSS_TEXT)
            val items = mutableListOf("<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>", "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>",
                "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>")
            val spine = mutableListOf<String>()
            if (cover != null) {
                put("OEBPS/cover.jpg", cover)
                put("OEBPS/cover.xhtml", page("Cover", "<div class=\"center\"><img class=\"cover\" src=\"cover.jpg\" alt=\"Cover\"/></div>"))
                items += "<item id=\"cover-img\" href=\"cover.jpg\" media-type=\"image/jpeg\" properties=\"cover-image\"/>"
                items += "<item id=\"cover\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>"
                spine += "<itemref idref=\"cover\"/>"
            }
            put("OEBPS/title.xhtml", page(f.title, "<h1>" + esc(f.title) + "</h1><p class=\"meta\">by " + esc(f.author) + "</p>" +
                "<p class=\"meta\">" + esc(f.status) + " · " + chapters.size + " chapters · updated " + esc(updated.take(10)) + "</p>" +
                (if (f.genres.isNotEmpty()) "<p class=\"meta\">Genres: " + esc(f.genres.joinToString(", ")) + "</p>" else "") +
                "<p class=\"meta\">" + esc(f.url) + "</p><hr/>" + f.descriptionX))
            items += "<item id=\"title\" href=\"title.xhtml\" media-type=\"application/xhtml+xml\"/>"
            spine += "<itemref idref=\"title\"/>"
            chapters.forEachIndexed { i, c ->
                put("OEBPS/" + c.file, c.xhtml)
                items += "<item id=\"c$i\" href=\"${c.file}\" media-type=\"application/xhtml+xml\"/>"
                spine += "<itemref idref=\"c$i\"/>"
            }
            val used = HashSet<String>()
            for (c in chapters) Regex("src=\"images/([^\"]+)\"").findAll(c.xhtml).forEach { used += it.groupValues[1] }
            var n = 0
            for ((name, bytes) in images) {
                if (name !in used) continue
                put("OEBPS/images/$name", bytes)
                items += "<item id=\"i${n++}\" href=\"images/$name\" media-type=\"image/jpeg\"/>"
            }
            put("OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"uid\">\n" +
                "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"uid\">" + esc(uid) + "</dc:identifier>" +
                "<dc:title>" + esc(f.title) + "</dc:title><dc:creator>" + esc(f.author) + "</dc:creator>" +
                f.genres.joinToString("") { "<dc:subject>" + esc(it) + "</dc:subject>" } +
                "<dc:language>en</dc:language><dc:publisher>" + esc(publisher) + "</dc:publisher><dc:source>" + esc(f.url) + "</dc:source>" +
                (if (f.descriptionText.isNotEmpty()) "<dc:description>" + esc(f.descriptionText) + "</dc:description>" else "") +
                "<meta property=\"dcterms:modified\">" + updated + "</meta>" + (if (cover != null) "<meta name=\"cover\" content=\"cover-img\"/>" else "") +
                "</metadata>\n<manifest>" + items.joinToString("") + "</manifest>\n<spine toc=\"ncx\">" + spine.joinToString("") + "</spine>\n</package>\n")
            put("OEBPS/nav.xhtml", page("Contents", "<nav epub:type=\"toc\" id=\"toc\"><h2>Contents</h2><ol>" +
                chapters.joinToString("") { "<li><a href=\"${it.file}\">" + esc(it.title) + "</a></li>" } + "</ol></nav>"))
            put("OEBPS/toc.ncx", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">" +
                "<head><meta name=\"dtb:uid\" content=\"" + esc(uid) + "\"/></head><docTitle><text>" + esc(f.title) + "</text></docTitle><navMap>" +
                chapters.mapIndexed { i, c -> "<navPoint id=\"n$i\" playOrder=\"${i + 1}\"><navLabel><text>" + esc(c.title) + "</text></navLabel><content src=\"${c.file}\"/></navPoint>" }.joinToString("") +
                "</navMap></ncx>\n")
        }
    }

    /** What a book already holds: its chapters (by id), pictures, cover and spine. */
    class Old(val chapters: LinkedHashMap<String, Kept>, val images: MutableMap<String, ByteArray>, val cover: ByteArray?, val spine: List<String>)

    internal fun readEpub(bytes: ByteArray, withContent: Boolean): Old? {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) files[e.name] = z.readBytes()
            }
        }
        val info = files["META-INF/royalroad.json"]?.let { JSONObject(String(it, Charsets.UTF_8)) } ?: return null
        val list = info.optJSONArray("chapters") ?: JSONArray()
        val chapters = LinkedHashMap<String, Kept>()
        val ids = ArrayList<String>()
        for (i in 0 until list.length()) {
            val c = list.optJSONObject(i) ?: continue
            val id = c.optString("id")
            ids += id
            if (withContent) files["OEBPS/" + c.optString("file")]?.let { chapters[id] = Kept(id, c.optString("title"), c.optString("file"), String(it, Charsets.UTF_8)) }
        }
        val cover = files["OEBPS/cover.jpg"]
        val images = LinkedHashMap<String, ByteArray>()
        if (withContent) files.filterKeys { Regex("^OEBPS/images/[^/]+$").matches(it) }.forEach { (k, v) -> images[k.substringAfterLast('/')] = v }
        return Old(chapters, images, if (withContent) cover else null, spineOf(cover != null, ids))
    }

    // ---- the reader's own record of the book: place and highlights ----

    private fun cacheHash(path: String) = (CrossPointDevice.stdHash(path).toLong() and 0xFFFFFFFFL).toString()
    internal fun progressFile(path: String) = "/.crosspoint/epub_" + cacheHash(path) + "/progress.bin"
    internal fun clippingsFile(path: String) = "/.crosspoint/clippings/epub_" + cacheHash(path) + ".bin"

    class ReaderState(val progress: ByteArray?, val clippings: ByteArray?, val deleted: ByteArray?)

    /** Moves every highlight's chapter (spine index) with [mapIdx]; the layout is the firmware's ClippingStore. */
    internal fun remapClippings(bytes: ByteArray, mapIdx: (Int) -> Int): ByteArray {
        val out = bytes.copyOf()
        fun u16(o: Int) = (out[o].toInt() and 0xff) or ((out[o + 1].toInt() and 0xff) shl 8)
        fun u32(o: Int) = u16(o).toLong() or (u16(o + 2).toLong() shl 16)
        var o = 0
        val version = out[o].toInt() and 0xff; o += 1
        if (version < 1 || version > 4) throw ShelfException("unknown highlights format v$version")
        val count = u16(o); o += 2
        repeat(3) { o += 4 + u32(o).toInt() }
        repeat(count) {
            if (o + 2 > out.size) throw ShelfException("highlights file looks truncated")
            val idx = mapIdx(u16(o))
            out[o] = (idx and 0xff).toByte(); out[o + 1] = ((idx shr 8) and 0xff).toByte()
            o += 20 + (if (version >= 3) 4 else 0) + (if (version >= 4) 82 else 0) + 48
            o += if (version == 1) 4 + u32(o).toInt() else 2 + u16(o)
            if (o > out.size) throw ShelfException("highlights file looks truncated")
        }
        return out
    }

    fun readState(host: String, path: String): ReaderState {
        val clip = clippingsFile(path)
        // The place is read from the folder the reader uses now (renamed by firmware from Dec 2026)
        // and put back under the old name ([progressFile]), which newer firmware moves into its own.
        val place = CrossPointDevice.findCacheDir(host, path, CrossPointDevice.sizeOf(host, path)) + "/progress.bin"
        return ReaderState(
            CrossPointDevice.download(host, place)?.takeIf { it.size in setOf(4, 6, 10) },
            CrossPointDevice.download(host, clip) ?: CrossPointDevice.download(host, "$clip.bak"),
            CrossPointDevice.download(host, "$clip.deleted"),
        )
    }

    private fun writeBytes(host: String, path: String, bytes: ByteArray) {
        val dir = path.substringBeforeLast('/')
        runCatching { CrossPointDevice.mkdir(host, dir.substringBeforeLast('/').ifEmpty { "/" }, dir.substringAfterLast('/')) }
        CrossPointDevice.upload(host, dir, path.substringAfterLast('/'), bytes = bytes)
    }

    /** Puts the place and highlights back after the book was replaced. Returns (place kept, highlights kept). */
    fun restoreState(host: String, path: String, st: ReaderState, mapIdx: (Int) -> Int, say: (String) -> Unit): Pair<Boolean, Int> {
        var place = false
        var marks = 0
        st.progress?.let { p ->
            val out = p.copyOf()
            val idx = mapIdx((out[0].toInt() and 0xff) or ((out[1].toInt() and 0xff) shl 8))
            out[0] = (idx and 0xff).toByte(); out[1] = ((idx shr 8) and 0xff).toByte()
            runCatching { writeBytes(host, progressFile(path), out); place = true }.onFailure { say("Couldn't put back your reading place (${it.message})") }
        }
        val c = st.clippings
        if (c != null && c.size > 3) {
            runCatching {
                val bytes = runCatching { remapClippings(c, mapIdx) }.getOrElse { say("Highlights kept as they were (${it.message})"); c }
                writeBytes(host, clippingsFile(path), bytes)
                st.deleted?.takeIf { it.isNotEmpty() }?.let { writeBytes(host, clippingsFile(path) + ".deleted", it) }
                marks = (c[1].toInt() and 0xff) or ((c[2].toInt() and 0xff) shl 8)
            }.onFailure { say("Couldn't put back your highlights (${it.message})") }
        }
        return place to marks
    }

    // ---- the index on the reader ----

    fun loadLibrary(host: String): JSONObject =
        CrossPointDevice.download(host, "$ROOT/$LIB_FILE")?.let { runCatching { JSONObject(String(it, Charsets.UTF_8)) }.getOrNull() } ?: JSONObject()

    fun saveLibrary(host: String, lib: JSONObject) {
        ensureDir(host, ROOT)
        CrossPointDevice.upload(host, ROOT, LIB_FILE, bytes = lib.toString(1).toByteArray(Charsets.UTF_8))
    }

    private fun ensureDir(host: String, dir: String) {
        runCatching { CrossPointDevice.mkdir(host, dir.substringBeforeLast('/').ifEmpty { "/" }, dir.substringAfterLast('/')) }
    }

    /** Chapters within the range. */
    fun wanted(all: List<Chapter>, range: Range?): List<Chapter> {
        val from = range?.from?.coerceAtLeast(1) ?: 1
        val to = range?.to?.let { minOf(it, all.size) } ?: all.size
        return if (from - 1 >= all.size) emptyList() else all.subList(from - 1, maxOf(from - 1, to))
    }

    // ---- the jobs ----

    data class Options(
        val fresh: Boolean = false,
        /** A range given now (Range() clears one remembered). Null keeps the remembered one. */
        val range: Range? = null,
        val images: Boolean = true,
        /** Where a book new to the index goes when it already sits elsewhere on the reader (one sent before). */
        val at: String? = null,
    )

    data class Done(val id: String, val added: Int, val total: Int, val path: String, val title: String, val author: String, val url: String,
                    val keptPlace: Boolean, val highlights: Int, val status: String, val online: Int?)

    /** Uploads the book in place of the old one; when the reader won't overwrite, as .new, then swaps. */
    private fun putBook(host: String, dir: String, name: String, file: File, progress: (Long, Long) -> Unit) {
        try {
            CrossPointDevice.upload(host, dir, name, file = file, progress = progress)
        } catch (e: CrossPointDevice.DeviceException) {
            if (!Regex("exist", RegexOption.IGNORE_CASE).containsMatchIn(e.message ?: "")) throw e
            CrossPointDevice.upload(host, dir, "$name.new", file = file, progress = progress)
            CrossPointDevice.delete(host, "$dir/$name")
            CrossPointDevice.rename(host, "$dir/$name.new", name)
        }
    }

    /**
     * Downloads a story as a book on the reader, or adds its new chapters. [say] gets lines for the
     * log; [step] gets (what, done, of).
     */
    fun sync(host: String, url0: String, opts: Options, pictures: Pictures?, work: File, say: (String) -> Unit, step: (String, Int, Int) -> Unit): Done {
        val src = sourceOf(url0)
        val url = when (src) { Src.SH -> shSeriesUrl(url0); Src.AO -> aoWorkUrl(url0); Src.RR -> storyLink(url0) ?: url0 }
        val id = fictionId(url) ?: throw ShelfException("Not a novel link: $url0")
        step("Reading your reader's index", 0, 0)
        val lib = loadLibrary(host)
        val prev = lib.optJSONObject(id)
        val prevEntry = prev?.let { Entry.of(id, it) }
        val atDir = opts.at?.substringBeforeLast('/')?.ifEmpty { "/" }
        val bookDir = prevEntry?.dir ?: atDir ?: src.dir
        ensureDir(host, bookDir)
        val range: Range? = opts.range?.takeIf { !it.all } ?: if (opts.range != null) null else prevEntry?.range

        // What the book already has.
        var have = LinkedHashMap<String, Kept>()
        var images: MutableMap<String, ByteArray> = LinkedHashMap()
        var cover: ByteArray? = null
        var oldSpine: List<String>? = null
        val oldFile = prevEntry?.file ?: opts.at?.substringAfterLast('/')
        if (oldFile != null) {
            step("Reading the book on your reader", 0, 0)
            val bytes = CrossPointDevice.download(host, "$bookDir/$oldFile") ?: CrossPointDevice.download(host, "$bookDir/$oldFile.new")
            if (bytes != null) {
                val old = runCatching { readEpub(bytes, !opts.fresh) }.getOrElse { say("The book on your reader couldn't be read, so it's made again (${it.message})"); null }
                if (old != null) {
                    oldSpine = old.spine
                    if (!opts.fresh) { have = old.chapters; images = old.images; cover = old.cover; say("The book on your reader has ${have.size} chapters") }
                }
            }
        }

        step("Reading ${src.siteName}'s page", 0, 0)
        var fic = fiction(url, if (opts.fresh || range != null || have.isEmpty()) null else have.keys) { step(it, 0, 0) }
        if (fic.id.isEmpty() || fic.chapters.isEmpty()) throw ShelfException("No chapters found on $url")
        if (fic.partial) fic = fic.copy(chapters = have.values.map { Chapter(it.id, it.title, null) } + fic.chapters.filter { it.id !in have })
        val all = fic.chapters
        val from = range?.from?.coerceAtLeast(1) ?: 1
        if (from > all.size) throw ShelfException("This story only has ${all.size} chapters")
        val want = wanted(all, range)
        if (want.isEmpty()) throw ShelfException("That chapter range is empty")

        var file = prevEntry?.file ?: opts.at?.substringAfterLast('/')
        if (file == null) {
            file = safeName(fic.title) + ".epub"
            val clash = entries(lib).any { it.id != id && it.file == file && it.dir == bookDir }
            if (clash) file = safeName(fic.title) + " ($id).epub"
        }
        val bookPath = bookDir.trimEnd('/') + "/" + file
        if (cover == null && fic.coverUrl.isNotEmpty() && !Regex("nocover", RegexOption.IGNORE_CASE).containsMatchIn(fic.coverUrl)) {
            cover = runCatching { pictures?.fetch(fic.coverUrl, if (src == Src.SH) Src.SH.base + "/" else null)?.let { pictures.jpeg(it, 480, 800, 80) } }.getOrNull()
        }
        if (cover == null) cover = runCatching { pictures?.cover(fic.title, fic.author, fic.genres, src) }.getOrNull()?.also { say("No cover on ${src.siteName}, so one was drawn") }

        fun entry(count: Int) = (prev?.let { JSONObject(it.toString()) } ?: JSONObject())
            .put("title", fic.title).put("author", fic.author).put("url", fic.url).put("file", file).put("dir", bookDir).put("source", src.key)
            .put("status", fic.status).put("chapters", count).put("online", fic.total ?: JSONObject.NULL).put("genres", JSONArray(fic.genres))
            .put("coverUrl", fic.coverUrl).put("range", range?.json() ?: JSONObject.NULL).put("checked", nowIso())
            .put("ids", JSONArray(have.keys.toList())).put("newCount", want.count { it.id !in have })

        val missing = want.filter { it.id !in have }
        var keptPlace = false
        var marks = 0
        if (missing.isEmpty()) {
            say("Up to date: ${have.size} chapters in the book")
            lib.put(id, entry(have.size)); saveLibrary(host, lib)
            return Done(id, 0, have.size, bookPath, fic.title, fic.author, fic.url, false, 0, fic.status, fic.total)
        }
        say("${missing.size} chapter(s) to add" + if (src == Src.SH) " (Scribble Hub asks for a few seconds between pages)" else "")
        val out = File(work.apply { mkdirs() }, "shelf-$id.epub")

        fun save(final: Boolean) {
            // The site's order; chapters the author took down stay at the end.
            val online = all.map { it.id }.toHashSet()
            val ordered = all.mapNotNull { have[it.id] } + have.values.filter { it.id !in online }
            step(if (final) "Making the EPUB" else "Saving progress", ordered.size, ordered.size)
            buildEpub(out, fic, range, src.siteName, ordered, cover, images)
            val state = if (oldSpine != null) readState(host, bookPath) else null
            putBook(host, bookDir, file!!, out) { sent, total ->
                step("Sending to your reader · ${sent * 100 / total.coerceAtLeast(1)}%", 0, 0)
            }
            val newSpine = spineOf(cover != null, ordered.map { it.id })
            if (state != null) {
                val fromSpine = oldSpine!!
                val (p, m) = restoreState(host, bookPath, state, { i -> fromSpine.getOrNull(i)?.let { newSpine.indexOf(it) }?.takeIf { it >= 0 } ?: minOf(i, newSpine.size - 1) }, say)
                keptPlace = keptPlace || p
                marks = maxOf(marks, m)
            }
            oldSpine = newSpine
            lib.put(id, entry(ordered.size)); saveLibrary(host, lib)
        }

        val imgs = if (opts.images) Images(pictures, images) else null
        var added = 0
        try {
            for ((i, c) in missing.withIndex()) {
                if (stop.get()) { say("Stopped"); break }
                step("Chapter ${i + 1} of ${missing.size}: ${c.title}", i + 1, missing.size)
                var body: String? = null
                for (attempt in 1..3) {
                    try {
                        val html = c.bodyHtml ?: if (src == Src.AO) aoChapterBody(c) else fetcher(c.url ?: throw ShelfException("No link"), if (src == Src.SH) fic.url else null)
                        body = parseChapter(html, src, imgs, say)
                        break
                    } catch (e: Exception) {
                        if (attempt == 3 || stop.get()) throw ShelfException("Chapter “${c.title}”: ${e.message}")
                        say("Trying “${c.title}” again (${e.message})")
                        pause(src.delayMs * 3 * attempt)
                    }
                }
                val f = "ch-" + c.id + ".xhtml"
                have[c.id] = Kept(c.id, c.title, f, chapterPage(c.title, body!!))
                added++
                if (added % CHECKPOINT_EVERY == 0 && i < missing.size - 1) save(false)
                if (c.bodyHtml == null && i < missing.size - 1) pause(src.delayMs)
            }
        } catch (e: Exception) {
            // What was fetched isn't lost: the book is saved with it, then the error goes on.
            if (added > 0) runCatching { save(true) }
            throw e
        }
        if (added > 0) save(true)
        runCatching { out.delete() }
        say("Added $added chapter(s); ${have.size} in the book")
        return Done(id, added, have.size, bookPath, fic.title, fic.author, fic.url, keptPlace, marks, fic.status, fic.total)
    }

    data class Checked(val id: String, val title: String, val newCount: Int?, val error: String?)

    /** Counts new chapters for every book in the index, without downloading any. */
    fun checkAll(host: String, say: (String) -> Unit, step: (String, Int, Int) -> Unit): List<Checked> {
        val lib = loadLibrary(host)
        val list = entries(lib)
        val out = ArrayList<Checked>()
        for ((i, e) in list.withIndex()) {
            if (stop.get()) { say("Stopped"); break }
            step("Checking ${e.title}", i + 1, list.size)
            try {
                val have = e.ids?.toHashSet()
                val n: Int
                val status: String
                val online: Int?
                when (e.source) {
                    Src.AO -> {
                        val l = aoKeepOneShotId(aoChapterList(e.url), e.url, have)
                        n = if (have != null) l.count { it.id !in have } else maxOf(0, l.size - e.chapters); status = e.status; online = l.size
                    }
                    Src.SH -> {
                        val f = shPeek(e.url)
                        val fresh = if (have != null) f.firstPage.count { it.id !in have } else 0
                        n = if (have != null && fresh < f.firstPage.size) fresh else maxOf(fresh, (f.total ?: 0) - e.chapters); status = f.status; online = f.total
                    }
                    Src.RR -> {
                        val f = parseFiction(fetcher(e.url, null), e.url)
                        val w = wanted(f.chapters, e.range)
                        n = if (have != null) w.count { it.id !in have } else maxOf(0, w.size - e.chapters); status = f.status; online = f.chapters.size
                    }
                }
                lib.optJSONObject(e.id)?.put("status", status)?.put("online", online ?: JSONObject.NULL)?.put("newCount", n)?.put("checked", nowIso())
                say(e.title + ": " + if (n > 0) "$n new" else "up to date")
                out += Checked(e.id, e.title, n, null)
            } catch (x: Exception) {
                say(e.title + ": " + x.message)
                out += Checked(e.id, e.title, null, x.message)
            }
            if (i < list.size - 1) pause(e.source.delayMs)
        }
        saveLibrary(host, lib)
        return out
    }

    /** Was this book checked in the last ten minutes with nothing new? Then Update all passes it by. */
    fun justChecked(e: Entry): Boolean {
        if (e.newCount != 0 || e.checked == null) return false
        val at = runCatching { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(e.checked)?.time }.getOrNull() ?: return false
        return System.currentTimeMillis() - at < 10 * 60 * 1000
    }
}
