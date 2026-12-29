package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.sync.ManualBooks
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.util.Html

/**
 * The stories you follow on Royal Road and the novels on your Novel Updates reading list (7 Dec),
 * read from the list pages while you're signed in on the site itself (in a window here, so your
 * password goes only to them), brought in as Want to Read. Royal Road stories get their story page,
 * so new chapters are followed like any other web novel.
 */
object WebFollows {
    enum class Site(val title: String, val start: String, val list: String, val spec: SiteReading.Spec? = null) {
        ROYAL_ROAD("Royal Road", "https://www.royalroad.com/account/login?returnurl=%2Fmy%2Ffollows", "https://www.royalroad.com/my/follows"),
        NOVEL_UPDATES("Novel Updates", "https://www.novelupdates.com/login/", "https://www.novelupdates.com/reading-list/", SiteReading.Spec.NOVEL_UPDATES),
        // Beta (8 Dec): built without an account on these sites.
        SCRIBBLE_HUB("Scribble Hub", "https://www.scribblehub.com/login/", "https://www.scribblehub.com/reading-list/", SiteReading.Spec.SCRIBBLE_HUB),
        AO3("AO3", "https://archiveofourown.org/users/login", "https://archiveofourown.org/", SiteReading.Spec.AO3),
        WATTPAD("Wattpad", "https://www.wattpad.com/login?nextUrl=%2Flibrary", "https://www.wattpad.com/library", SiteReading.Spec.WATTPAD),
        ;
        /** The two-way sync's key for this site (Sync › Backup › Keep … in step). */
        val key: String get() = spec?.key ?: "royalroad"
        val beta: Boolean get() = this != ROYAL_ROAD
    }

    /** The list page to read, once signed in: AO3's is under your own name (your reading history). */
    fun listUrl(site: Site, html: String): String? = when (site) {
        Site.AO3 -> SiteReading.ao3User(html)?.let { "https://archiveofourown.org/users/$it/readings" }
        else -> site.list
    }

    data class Story(val title: String, val url: String, val author: String? = null)

    private val RR_ITEM = Regex("<h2[^>]*class=\"[^\"]*fiction-title[^\"]*\"[^>]*>\\s*<a[^>]*href=\"(/fiction/\\d+[^\"]*)\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val RR_PAGE = Regex("[?&]page=(\\d+)")
    private val NU_SERIES = Regex("<a[^>]*href=\"(https?://(?:www\\.)?novelupdates\\.com/series/[\\w-]+/?)\"[^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** Is this the signed-in list page (not the sign-in form it sends you back to)? */
    fun onList(site: Site, url: String?, html: String): Boolean {
        val u = url ?: return false
        return when (site) {
            Site.ROYAL_ROAD -> "/my/follows" in u && "account/login" !in u
            Site.NOVEL_UPDATES -> "/reading-list" in u && !html.contains("name=\"log\"") && !html.contains("id=\"loginform\"")
            Site.SCRIBBLE_HUB -> "/reading-list" in u && !SiteReading.signedOut(html)
            Site.AO3 -> "/readings" in u && !SiteReading.signedOut(html)
            Site.WATTPAD -> "/library" in u && !SiteReading.signedOut(html)
        }
    }

    fun parse(site: Site, html: String): List<Story> = when (site) {
        // The list's newer layout (Dec 2026) dropped the "fiction-title" class: read by the headings' story links.
        Site.ROYAL_ROAD -> SiteReading.royalRoadFollows(html).map { Story(it.title, it.storyUrl) }.ifEmpty {
            RR_ITEM.findAll(html).mapNotNull { m ->
                val title = Html.text(m.groupValues[2]).trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Story(title, "https://www.royalroad.com" + m.groupValues[1].substringBefore('?'))
            }.distinctBy { it.url }.toList()
        }
        Site.SCRIBBLE_HUB, Site.AO3, Site.WATTPAD -> SiteReading.followed(site.spec!!, html).map { Story(it.title, it.storyUrl) }
        Site.NOVEL_UPDATES -> NU_SERIES.findAll(html).mapNotNull { m ->
            val title = Html.text(m.groupValues[2]).trim().takeIf { it.length > 1 } ?: return@mapNotNull null
            Story(title, m.groupValues[1].let { if (it.endsWith("/")) it else "$it/" }.replace("http://", "https://"))
        }.distinctBy { it.url }.toList()
    }

    /** The next page of the list, when the page shows one past [page]. */
    fun nextPage(site: Site, html: String, page: Int): String? {
        if (site != Site.ROYAL_ROAD) return null
        val pages = RR_PAGE.findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet()
        return if ((page + 1) in pages) site.list + "?page=${page + 1}" else null
    }

    /** Brings the stories in as Want to Read; ones already here (by title or story page) are left. Returns how many came in. */
    fun bringIn(store: Store, site: Site, stories: List<Story>): Int {
        var added = 0
        for (st in stories) {
            val s = store.snapshot
            val base = Matcher.baseTitle(st.title)
            val canon = WebNovels.canonical(st.url)
            if (canon != null && s.webNovels.values.any { WebNovels.canonical(it.url) == canon }) continue
            if (s.books.values.any { it.title != null && Matcher.baseTitle(it.title) == base }) continue
            val doc = runCatching { ManualBooks.add(store, ManualBooks.Pick(title = st.title, author = st.author, status = ReadStatus.TO_READ, fraction = 0.0)) }.getOrNull() ?: continue
            // A story on a site that hosts it gets its story page (Novel Updates only lists novels hosted elsewhere).
            if (site != Site.NOVEL_UPDATES && canon != null) {
                store.update { x -> x.copy(webNovels = x.webNovels + (doc to WebNovel(url = canon, site = WebNovels.site(canon) ?: site.title))) }
            }
            added++
        }
        return added
    }
}
