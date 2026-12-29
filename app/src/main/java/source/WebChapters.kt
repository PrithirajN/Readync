package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.util.Html
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One chapter of a web novel on its site: its number in the story, title and link. */
data class WebChapter(val no: Int, val title: String, val url: String, val at: Long? = null)

/**
 * A web novel's chapter list, read from the story's site (8 Dec): Royal Road, AO3, Scribble Hub,
 * Wattpad, Webnovel, Tapas, FanFiction.Net and SpaceBattles / Sufficient Velocity threadmarks.
 * Kept in a file per story (a long story has thousands), so a highlight can say which chapter
 * it's in and link to it, and the book page can group them by chapter.
 */
object WebChapters {
    /** Where the lists are kept (set by the app at start). */
    @Volatile var dir: File? = null
    private val memory = ConcurrentHashMap<String, List<WebChapter>>()

    private fun key(url: String): String = (WebNovels.canonical(url) ?: url).replace(Regex("[^A-Za-z0-9]+"), "_").take(120)

    /** The list kept for this story, or null when it hasn't been read yet. */
    fun cached(url: String): List<WebChapter>? {
        val k = key(url)
        memory[k]?.let { return it }
        val f = dir?.let { File(it, "$k.json") }?.takeIf { it.isFile } ?: return null
        return runCatching { fromJson(f.readText()) }.getOrNull()?.also { memory[k] = it }
    }

    /** When the kept list was read (unix seconds), 0 when never. */
    fun cachedAt(url: String): Long = dir?.let { File(it, "${key(url)}.json") }?.takeIf { it.isFile }?.lastModified()?.div(1000) ?: 0

    fun keep(url: String, list: List<WebChapter>) {
        val k = key(url)
        memory[k] = list
        dir?.let { d -> runCatching { d.mkdirs(); val t = File(d, "$k.json.tmp"); t.writeText(toJson(list)); if (!t.renameTo(File(d, "$k.json"))) t.delete() } }
    }

    /** Reads the list from the site and keeps it; null when the site couldn't be read. */
    fun refresh(url: String): List<WebChapter>? = fetch(url)?.takeIf { it.isNotEmpty() }?.also { keep(url, it) }

    internal fun toJson(list: List<WebChapter>): String = JSONArray().apply {
        list.forEach { c -> put(JSONObject().put("n", c.no).put("t", c.title).put("u", c.url).apply { c.at?.let { put("a", it) } }) }
    }.toString()

    internal fun fromJson(s: String): List<WebChapter> {
        val a = JSONArray(s)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            WebChapter(o.optInt("n"), o.optString("t"), o.optString("u"), if (o.has("a")) o.optLong("a") else null)
        }
    }

    // ---- reading it from the site ----

    fun fetch(url: String): List<WebChapter>? {
        val link = WebNovels.canonical(url) ?: return null
        return runCatching {
            when (WebNovels.site(link)) {
                "Royal Road" -> WebNovels.page(link)?.let { parseRoyalRoad(it) }
                "AO3" -> {
                    val id = Regex("/works/(\\d+)").find(link)?.groupValues?.get(1) ?: return null
                    WebNovels.page("${WebNovels.ao3}/works/$id/navigate?view_adult=true")?.let { parseAo3(it) }
                }
                "Scribble Hub" -> scribbleHub(link)
                "Wattpad" -> {
                    val id = Regex("/story/(\\d+)").find(link)?.groupValues?.get(1) ?: return null
                    WebNovels.page("${WebNovels.wattpad}/api/v3/stories/$id?fields=parts(id,title,url,createDate)")?.let { parseWattpad(it) }
                }
                "Webnovel" -> {
                    val id = WebNovels.webnovelId(link) ?: return null
                    WebNovels.page("${WebNovels.webnovel}/book/$id/catalog")?.let { parseWebnovel(it) }
                }
                "Tapas" -> tapas(link)
                "FanFiction.Net" -> WebNovels.page(link)?.let { parseFfn(it, link) }
                "SpaceBattles", "Sufficient Velocity" -> WebNovels.page(WebNovels.threadmarksUrl(link))?.let { parseThreadmarks(it, link) }
                else -> null
            }
        }.getOrNull()
    }

    /** Royal Road lists every chapter in a script on the story's page. */
    internal fun parseRoyalRoad(html: String): List<WebChapter> {
        val arr = Regex("window\\.chapters\\s*=\\s*(\\[.*?\\]);", RegexOption.DOT_MATCHES_ALL).find(html)?.let { runCatching { JSONArray(it.groupValues[1]) }.getOrNull() }
        if (arr != null) return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val u = o.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            WebChapter(i + 1, o.optString("title").trim(), "https://www.royalroad.com$u", day(o.optString("date")))
        }
        // Older pages: the chapter table's rows.
        return Regex("<tr[^>]*class=\"[^\"]*chapter-row[^\"]*\"[^>]*>.*?<a[^>]*href=\"(/fiction/[^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).mapIndexed { i, m -> WebChapter(i + 1, Html.text(m.groupValues[2]), "https://www.royalroad.com" + m.groupValues[1]) }.toList()
    }

    /** AO3's chapter index (/works/N/navigate). */
    internal fun parseAo3(html: String): List<WebChapter> {
        val ol = Regex("<ol[^>]*class=\"[^\"]*chapter index[^\"]*\"[^>]*>(.*?)</ol>", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1) ?: return emptyList()
        return Regex("<a[^>]*href=\"(/works/\\d+/chapters/\\d+)\"[^>]*>(.*?)</a>\\s*(?:<span[^>]*class=\"datetime\"[^>]*>\\((\\d{4}-\\d{2}-\\d{2})\\))?", RegexOption.DOT_MATCHES_ALL)
            .findAll(ol).mapIndexed { i, m ->
                WebChapter(i + 1, Html.text(m.groupValues[2]), "https://archiveofourown.org" + m.groupValues[1], day(m.groupValues[3]))
            }.toList()
    }

    /** Scribble Hub: every chapter in one call (the page itself shows 15); its own numbering in "order". */
    private fun scribbleHub(link: String): List<WebChapter>? {
        val id = Regex("/series/(\\d+)").find(link)?.groupValues?.get(1) ?: return null
        val r = runCatching {
            Http.request("POST", "${WebNovels.scribbleHub}/wp-admin/admin-ajax.php", mapOf(
                "Content-Type" to "application/x-www-form-urlencoded", "User-Agent" to Http.defaultUserAgent, "X-Requested-With" to "XMLHttpRequest",
            ), body = "action=wi_getreleases_pagination&pagenum=-1&mypostid=$id", timeoutMs = 20_000)
        }.getOrNull()
        val all = r?.takeIf { it.ok }?.body?.let { parseScribbleHub(it) }.orEmpty()
        if (all.isNotEmpty()) return all
        // Behind its bot check: the story's page (newest 15) at least.
        return WebNovels.page(link)?.let { parseScribbleHub(it) }
    }

    internal fun parseScribbleHub(html: String): List<WebChapter> =
        Regex("<li[^>]*class=\"toc_w\"[^>]*order=\"(\\d+)\"[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>(?:\\s*<span[^>]*title=\"([^\"]*)\")?", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).map { m -> WebChapter(m.groupValues[1].toInt(), Html.text(m.groupValues[3]), m.groupValues[2]) }
            .sortedBy { it.no }.toList()

    internal fun parseWattpad(json: String): List<WebChapter> {
        val parts = JSONObject(json).optJSONArray("parts") ?: return emptyList()
        return (0 until parts.length()).mapNotNull { i ->
            val p = parts.optJSONObject(i) ?: return@mapNotNull null
            val u = p.optString("url").takeIf { it.startsWith("http") } ?: "https://www.wattpad.com/${p.opt("id")}"
            WebChapter(i + 1, p.optString("title").trim(), u, day(p.optString("createDate")))
        }
    }

    /** Webnovel's catalog: each chapter a link with its number in an <i class="_num">. */
    internal fun parseWebnovel(html: String): List<WebChapter> =
        Regex("<a[^>]*href=\"(/book/[^\"/]+/[^\"/]+_\\d+)\"[^>]*title=\"([^\"]*)\"[^>]*>\\s*<i[^>]*_num[^>]*>(\\d+)</i>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).map { m -> WebChapter(m.groupValues[3].toInt(), Html.decode(m.groupValues[2]).trim(), "https://www.webnovel.com" + m.groupValues[1]) }
            .distinctBy { it.url }.sortedBy { it.no }.toList()

    /** Tapas: the episode list, oldest first, a page at a time. */
    private fun tapas(link: String): List<WebChapter>? {
        val id = WebNovels.tapasId(link) ?: return null
        val out = ArrayList<WebChapter>()
        var page = 1
        while (page <= 60) {
            val body = WebNovels.page("${WebNovels.tapas}/series/$id/episodes?page=$page&sort=OLDEST&max_limit=50") ?: break
            val (eps, more) = parseTapas(body, out.size)
            out += eps
            if (!more || eps.isEmpty()) break
            page++
        }
        return out.takeIf { it.isNotEmpty() }
    }

    internal fun parseTapas(json: String, before: Int = 0): Pair<List<WebChapter>, Boolean> {
        val data = JSONObject(json).optJSONObject("data") ?: return emptyList<WebChapter>() to false
        val more = data.optJSONObject("pagination")?.optBoolean("has_next") == true
        val body = data.optString("body")
        val eps = Regex("<li[^>]*data-permalink=\"(/episode/\\d+)\"[^>]*>(.*?)</li>", RegexOption.DOT_MATCHES_ALL).findAll(body).mapIndexed { i, m ->
            val title = Regex("class=\"info__title\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(m.groupValues[2])?.let { Html.text(it.groupValues[1]) }
                ?: Regex("class=\"info__label\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(m.groupValues[2])?.let { Html.text(it.groupValues[1]) } ?: "Episode ${before + i + 1}"
            WebChapter(before + i + 1, title, "https://tapas.io" + m.groupValues[1])
        }.toList()
        return eps to more
    }

    /** FanFiction.Net: the chapter picker on any chapter's page ("12. The Fall"). */
    internal fun parseFfn(html: String, link: String): List<WebChapter> {
        val id = Regex("/s/(\\d+)").find(link)?.groupValues?.get(1) ?: return emptyList()
        val sel = Regex("<select[^>]*id=['\"]?chap_select['\"]?[^>]*>(.*?)</select>", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
            ?: return listOf(WebChapter(1, "Chapter 1", "https://www.fanfiction.net/s/$id/1/"))
        return Regex("<option[^>]*value=['\"]?(\\d+)['\"]?[^>]*>([^<]*)", RegexOption.IGNORE_CASE).findAll(sel).map { m ->
            val n = m.groupValues[1].toInt()
            WebChapter(n, Html.decode(m.groupValues[2]).trim().replace(Regex("^$n\\.\\s*"), ""), "https://www.fanfiction.net/s/$id/$n/")
        }.distinctBy { it.no }.toList()
    }

    /** A XenForo forum's threadmarks (SpaceBattles, Sufficient Velocity). */
    internal fun parseThreadmarks(html: String, link: String): List<WebChapter> {
        val host = Regex("https?://[^/]+").find(link)?.value ?: return emptyList()
        // Each threadmark's block runs to the next one.
        val starts = Regex("class=\"[^\"]*structItem--threadmark\\b").findAll(html).map { it.range.first }.toList()
        return starts.mapIndexedNotNull { i, at ->
            val block = html.substring(at, starts.getOrNull(i + 1) ?: minOf(html.length, at + 6000))
            val titled = Regex("class=\"[^\"]*structItem-title[^\"]*\"[^>]*>(.*)", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1) ?: block
            val a = Regex("<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(titled) ?: return@mapIndexedNotNull null
            val href = Html.decode(a.groupValues[1])
            val at2 = Regex("data-time=\"(\\d+)\"").find(block)?.groupValues?.get(1)?.toLongOrNull()
            Triple(Html.text(a.groupValues[2]), if (href.startsWith("http")) href else host + href, at2)
        }.distinctBy { it.second }.mapIndexed { i, (t, u, at) -> WebChapter(i + 1, t, u, at) }
    }

    private fun day(s: String?): Long? = s?.takeIf { it.length >= 10 }?.let {
        runCatching { java.time.LocalDate.parse(it.take(10)).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond() }.getOrNull()
    }

    // ---- which chapter a highlight is in ----

    private fun squash(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The chapter number a heading gives ("Chapter 412: …", "412. …", "Ch. 412", "#412"), if any. */
    internal fun numberIn(name: String): Int? =
        Regex("(?i)^\\s*(?:chapter|ch\\.?|episode|ep\\.?|part|#)\\s*(\\d{1,5})\\b").find(name)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("^\\s*(\\d{1,5})\\s*[.:\\-–—]").find(name)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * The chapter a highlight is in: by the chapter heading your reader gave it (same title, or
     * the same chapter number), else by how far through your copy it is.
     */
    fun match(list: List<WebChapter>, name: String?, percent: Double?, copyChapters: Int?): WebChapter? {
        if (list.isEmpty()) return null
        name?.takeIf { it.isNotBlank() }?.let { raw ->
            val n = squash(raw)
            list.firstOrNull { squash(it.title) == n }?.let { return it }
            // "Chapter 12 - The Fall" against "12. The Fall": the words after the number.
            val words = squash(raw.replace(Regex("(?i)^\\s*(?:chapter|ch\\.?|episode|ep\\.?|part)?\\s*\\d{1,5}\\s*[.:\\-–—]?\\s*"), ""))
            if (words.length >= 4) list.filter { squash(it.title).endsWith(words) }.singleOrNull()?.let { return it }
            numberIn(raw)?.let { no ->
                list.firstOrNull { numberIn(it.title) == no }?.let { return it }
                list.firstOrNull { it.no == no }?.let { return it }
            }
        }
        val p = percent ?: return null
        val count = (copyChapters ?: list.size).coerceAtMost(list.size).coerceAtLeast(1)
        val i = Math.round(p.coerceIn(0.0, 1.0) * count).toInt().coerceIn(1, count)
        return list.getOrNull(i - 1)
    }

    /** The chapter of the story a highlight is in, from its kept chapter list; null for a book that isn't a web novel. */
    fun forClip(web: io.github.prithirajn.readync.data.WebNovel?, clip: Clipping): WebChapter? {
        val w = web ?: return null
        val list = cached(w.url) ?: return null
        return match(list, clip.chapter, clip.percent, w.copyChapters)
    }

    /** "Ch 412 · The Fall", or the title alone when it already says which chapter it is. */
    fun label(c: WebChapter): String =
        if (numberIn(c.title) != null || c.title.isBlank()) c.title.ifBlank { "Ch ${c.no}" } else "Ch ${c.no} · ${c.title}"
}
