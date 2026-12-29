package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.sync.WebProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebChaptersTest {
    @Test fun royalRoadScript() {
        val html = """<script>window.chapters = [{"id":301778,"title":"1. Good Morning Brother","date":"2018-10-28T21:34:43Z","url":"/fiction/21220/mother-of-learning/chapter/301778/1-good-morning-brother"},{"id":301779,"title":"2. Life's Little Problems","date":"2018-10-29T00:00:00Z","url":"/fiction/21220/x/chapter/301779/2"}];</script>"""
        val l = WebChapters.parseRoyalRoad(html)
        assertEquals(2, l.size)
        assertEquals("https://www.royalroad.com/fiction/21220/mother-of-learning/chapter/301778/1-good-morning-brother", l[0].url)
        assertEquals(2, l[1].no)
    }

    @Test fun ao3Index() {
        val html = """<ol class="chapter index group" role="navigation">
<li><a href="/works/19280104/chapters/45852991">1. Conservation of Energy</a> <span class="datetime">(2019-06-19)</span></li>
<li><a href="/works/19280104/chapters/45892681">2. Entropy</a> <span class="datetime">(2019-06-20)</span></li></ol>"""
        val l = WebChapters.parseAo3(html)
        assertEquals(listOf("1. Conservation of Energy", "2. Entropy"), l.map { it.title })
        assertEquals("https://archiveofourown.org/works/19280104/chapters/45892681", l[1].url)
    }

    @Test fun scribbleHubOrder() {
        val html = """<li title="Bookmark Chapter" class="toc_w" order="810"><a class="toc_a" href="https://www.scribblehub.com/read/664073-x/chapter/2729342/">Chapter 805: History Lessons</a><span class="fic_date_pub" title="5 hours ago">5 hours ago</span></li>
<li title="Bookmark Chapter" class="toc_w" order="1"><a class="toc_a" href="https://www.scribblehub.com/read/664073-x/chapter/664075/">Chapter 1: Meeting D</a><span class="fic_date_pub" title="Jan 17, 2023">Jan 17, 2023</span></li>"""
        val l = WebChapters.parseScribbleHub(html)
        assertEquals(listOf(1, 810), l.map { it.no })
    }

    @Test fun webnovelCatalog() {
        val html = """<a href="/book/lord-of-mysteries_11022733006234505/bonus-chapter-that-corner-(2)_47290628165391592" title="Bonus Chapter: That Corner (2)" class="c_000 db">  <i class="fl fs16 lh24 c_l _num mr4 tal">1432</i></a>"""
        val l = WebChapters.parseWebnovel(html)
        assertEquals(1432, l.single().no)
        assertEquals("Bonus Chapter: That Corner (2)", l.single().title)
    }

    @Test fun tapasEpisodes() {
        val json = """{"data":{"pagination":{"has_next":true,"total":4},"body":"<li class=\"body__item\" data-permalink=\"/episode/8133\"><a class=\"info__label\">Episode 1</a><a class=\"info__title\">Happiness</a></li>"}}"""
        val (eps, more) = WebChapters.parseTapas(json)
        assertEquals("https://tapas.io/episode/8133", eps.single().url)
        assertEquals("Happiness", eps.single().title)
        assertEquals(true, more)
    }

    @Test fun ffnPicker() {
        val html = """<select id=chap_select title="Chapter Navigation"><option  value=1 selected>1. Prologue<option  value=2 >2. The Fall</select>"""
        val l = WebChapters.parseFfn(html, "https://www.fanfiction.net/s/5782108/1/")
        assertEquals(listOf("Prologue", "The Fall"), l.map { it.title })
        assertEquals("https://www.fanfiction.net/s/5782108/2/", l[1].url)
    }

    @Test fun matching() {
        val list = (1..20).map { WebChapter(it, "Chapter $it: Title $it", "u$it") }
        assertEquals(12, WebChapters.match(list, "Chapter 12: Title 12", null, null)?.no)
        assertEquals(7, WebChapters.match(list, "7. Title 7", null, null)?.no)
        assertEquals(10, WebChapters.match(list, null, 0.5, 20)?.no)
        assertEquals(5, WebChapters.match(list, null, 0.5, 10)?.no)
        assertNull(WebChapters.match(emptyList(), "x", 0.5, null))
    }

    @Test fun canonicalNewSites() {
        assertEquals("https://www.webnovel.com/book/11022733006234505", WebNovels.canonical("https://www.webnovel.com/book/lord-of-mysteries_11022733006234505/crimson_31208015751346911"))
        assertEquals("https://www.fanfiction.net/s/5782108/1/", WebNovels.canonical("https://www.fanfiction.net/s/5782108/7/Harry-Potter"))
        assertEquals("https://forums.spacebattles.com/threads/the-last-angel.244209/", WebNovels.canonical("https://forums.spacebattles.com/threads/the-last-angel.244209/page-3#post-1"))
        assertEquals("https://tapas.io/series/hollow-robots", WebNovels.canonical("https://tapas.io/series/hollow-robots/info"))
    }

    @Test fun storyProgress() {
        val w = WebNovel(url = "u", site = "Royal Road", chapters = 530, copyChapters = 412)
        val p = WebProgress.of(w, 100)!!
        assertEquals(412, p.chapter)
        assertEquals(77, p.percent)
        assertNull(WebProgress.of(w.copy(copyChapters = 530), 50))
    }
}
