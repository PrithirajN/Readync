package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.util.Html

/**
 * Where you've read to on a story's own site, read from its signed-in pages (8 Dec): Royal Road's
 * follow list says each followed story's last-read chapter. The page is read in the app's own
 * browser, where you signed in on the site yourself; nothing is typed or kept here but the page.
 */
object SiteReading {
    /** A followed story: its page, title, the newest chapter and the chapter you last read (when the site says). */
    data class Followed(
        val storyUrl: String,
        val title: String,
        val lastReadUrl: String? = null,
        val lastReadTitle: String? = null,
        val latestUrl: String? = null,
        val latestTitle: String? = null,
    )

    private val RR_STORY = Regex("<h2[^>]*>\\s*<a[^>]*href=\"(/fiction/\\d+/[^\"/?#]*)[^\"]*\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val RR_CHAPTER = Regex("<a[^>]*href=\"(/fiction/\\d+/[^\"/]*/chapter/\\d+[^\"?#]*)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)

    /**
     * Royal Road's follow list, its newer layout and its older one: each story's heading, then its
     * "Last Update" chapter and, when you've read some, its "Last read" chapter.
     */
    fun royalRoadFollows(html: String): List<Followed> {
        val heads = RR_STORY.findAll(html).toList()
        return heads.mapIndexedNotNull { i, m ->
            val title = Html.text(m.groupValues[2]).trim().takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val block = html.substring(m.range.last, heads.getOrNull(i + 1)?.range?.first ?: minOf(html.length, m.range.last + 8000))
            fun chapterAfter(label: String): Pair<String, String>? {
                val at = Regex(label, RegexOption.IGNORE_CASE).find(block)?.range?.last ?: return null
                val a = RR_CHAPTER.find(block, at) ?: return null
                // The chapter's name is the link's first piece of text (the time comes after it).
                val name = Regex("<span[^>]*>(.*?)</span>", RegexOption.DOT_MATCHES_ALL).find(a.groupValues[2])?.let { Html.text(it.groupValues[1]) }
                    ?: Html.text(a.groupValues[2])
                return ("https://www.royalroad.com" + Html.decode(a.groupValues[1])) to name.trim()
            }
            val last = chapterAfter("Last\\s+read")
            val latest = chapterAfter("Last\\s+Update")
            Followed("https://www.royalroad.com" + m.groupValues[1], title, last?.first, last?.second, latest?.first, latest?.second)
        }.distinctBy { it.storyUrl }
    }

    /**
     * The other sites (8 Dec, beta: built without an account there, from how their pages are
     * laid out publicly): a story link, then the chapter link you're at, found next to a word that
     * says so ("Last read", "Current", "Continue", "Progress", "Bookmark"). A latest-chapter link
     * with no such word isn't taken for your place.
     */
    enum class Spec(val key: String, val siteName: String, val story: Regex, val chapter: Regex) {
        SCRIBBLE_HUB(
            "scribblehub", "Scribble Hub",
            Regex("<a[^>]*href=\"(https?://(?:www\\.)?scribblehub\\.com/series/\\d+/[^\"/?#]*/?)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            Regex("<a[^>]*href=\"(https?://(?:www\\.)?scribblehub\\.com/read/\\d+-[^\"/]*/chapter/\\d+/?)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
        ),
        AO3(
            "ao3", "AO3",
            Regex("<a[^>]*href=\"((?:https?://archiveofourown\\.org)?/works/\\d+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            Regex("<a[^>]*href=\"((?:https?://archiveofourown\\.org)?/works/\\d+/chapters/\\d+)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
        ),
        WATTPAD(
            "wattpad", "Wattpad",
            Regex("<a[^>]*href=\"((?:https?://www\\.wattpad\\.com)?/story/\\d+[^\"?#]*)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            Regex("<a[^>]*href=\"((?:https?://www\\.wattpad\\.com)?/\\d{6,}-[^\"?#]*)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
        ),
        NOVEL_UPDATES(
            "novelupdates", "Novel Updates",
            Regex("<a[^>]*href=\"(https?://(?:www\\.)?novelupdates\\.com/series/[\\w-]+/?)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            // Its reading list names releases "c45", "v2c10", "c12 part2" rather than linking the chapter itself.
            Regex("<a[^>]*href=\"([^\"]*)\"[^>]*>\\s*((?:v\\d+\\s*)?c\\d+[^<]{0,30})</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
        ),
    }

    private val PLACE_WORD = Regex("(?i)(last\\s*read|current|continue|progress|bookmark|reading\\s*now|you('|&#39;)?re\\s*on|read\\s*to)")

    private fun absolute(spec: Spec, url: String): String = when {
        url.startsWith("http") -> url
        spec == Spec.AO3 -> "https://archiveofourown.org$url"
        spec == Spec.WATTPAD -> "https://www.wattpad.com$url"
        else -> url
    }

    /** Each story on one of these sites' signed-in list pages, with your place where the page says it. */
    fun followed(spec: Spec, html: String): List<Followed> {
        val heads = spec.story.findAll(html).filter { Html.text(it.groupValues[2]).isNotBlank() }.toList()
            .distinctBy { it.groupValues[1].trimEnd('/') }
        return heads.mapIndexed { i, m ->
            val end = heads.getOrNull(i + 1)?.range?.first ?: minOf(html.length, m.range.last + 6000)
            val block = html.substring(m.range.last + 1, maxOf(m.range.last + 1, end))
            val place = spec.chapter.findAll(block).firstOrNull { c ->
                val before = block.substring(maxOf(0, c.range.first - 220), c.range.first)
                PLACE_WORD.containsMatchIn(Html.text(before)) || PLACE_WORD.containsMatchIn(before)
            }
            Followed(
                absolute(spec, m.groupValues[1]), Html.text(m.groupValues[2]).trim(),
                place?.let { absolute(spec, Html.decode(it.groupValues[1])) }, place?.let { Html.text(it.groupValues[2]).trim() },
            )
        }
    }

    /** A sign-in form on the page: signed out. */
    fun signedOut(html: String): Boolean = Regex("(?i)<input[^>]*type=[\"']?password").containsMatchIn(html)

    /** AO3's signed-in greeting names you: "/users/<name>". */
    fun ao3User(html: String): String? =
        Regex("<li[^>]*class=\"[^\"]*user[^\"]*\"[^>]*>[\\s\\S]{0,800}?href=\"/users/([^\"/]+)\"").find(html)?.groupValues?.get(1)
            ?: Regex("id=\"greeting\"[\\s\\S]{0,1500}?href=\"/users/([^\"/]+)\"").find(html)?.groupValues?.get(1)

    /** Novel Updates' release label as a chapter number ("v2c10" -> 10, "c45 part2" -> 45). */
    fun nuChapter(label: String?): Int? = label?.let { Regex("(?i)c(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** Is this Royal Road's sign-in page (signed out) rather than the list? */
    fun royalRoadSignedOut(html: String): Boolean =
        html.contains("<title>Sign In | Royal Road", ignoreCase = true) || html.contains("action=\"/account/login", ignoreCase = true)

    /** A chapter link's id ("…/chapter/4234197/chapter-117" -> "4234197"). */
    fun chapterId(url: String?): String? = url?.let { Regex("/chapter/(\\d+)").find(it)?.groupValues?.get(1) }

    /** The chapter's number in the story, from the story's chapter list (by its id, else its title). */
    fun numberOf(list: List<WebChapter>, url: String?, title: String?): Int? {
        chapterId(url)?.let { id -> list.firstOrNull { chapterId(it.url) == id }?.let { return it.no } }
        url?.let { u -> val k = sameKey(u); list.firstOrNull { sameKey(it.url) == k }?.let { return it.no } }
        return title?.takeIf { it.isNotBlank() }?.let { WebChapters.match(list, it, null, null)?.no }
    }

    /** A chapter link compared without its scheme, "www.", query or end slash; a Wattpad part by its number. */
    internal fun sameKey(url: String): String {
        Regex("wattpad\\.com/(\\d{6,})").find(url)?.let { return "wattpad:" + it.groupValues[1] }
        return url.substringBefore('#').substringBefore('?').replace(Regex("^https?://(www\\.)?"), "").trimEnd('/').lowercase()
    }
}
