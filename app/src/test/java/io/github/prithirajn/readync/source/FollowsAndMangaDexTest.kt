package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Test

class FollowsAndMangaDexTest {
    @Test fun royalRoadFollows() {
        val html = """<div class="fiction-list-item"><h2 class="fiction-title"><a href="/fiction/21220/mother-of-learning" class="font-red-sunglo bold">Mother of Learning</a></h2></div>
            <div><h2 class="fiction-title"><a href="/fiction/36049/the-primal-hunter?x=1">The Primal Hunter</a></h2></div>
            <ul class="pagination"><li><a data-page="2" href="/my/follows?page=2">2</a></li></ul>"""
        val s = WebFollows.parse(WebFollows.Site.ROYAL_ROAD, html)
        assertEquals(listOf("Mother of Learning", "The Primal Hunter"), s.map { it.title })
        assertEquals("https://www.royalroad.com/fiction/36049/the-primal-hunter", s[1].url)
        assertEquals("https://www.royalroad.com/my/follows?page=2", WebFollows.nextPage(WebFollows.Site.ROYAL_ROAD, html, 1))
        assertEquals(null, WebFollows.nextPage(WebFollows.Site.ROYAL_ROAD, html, 2))
    }

    @Test fun novelUpdatesList() {
        val html = """<tr><td><a href="https://www.novelupdates.com/series/lord-of-the-mysteries/" title="x">Lord of the Mysteries</a></td><td><a href="https://www.novelupdates.com/series/lord-of-the-mysteries/">c1430</a></td></tr>
            <tr><td><a href="http://novelupdates.com/series/omniscient-readers-viewpoint">Omniscient Reader&#8217;s Viewpoint</a></td></tr>"""
        val s = WebFollows.parse(WebFollows.Site.NOVEL_UPDATES, html)
        assertEquals(2, s.size)
        assertEquals("Lord of the Mysteries", s[0].title)
        assertEquals("https://novelupdates.com/series/omniscient-readers-viewpoint/", s[1].url)
    }
}
