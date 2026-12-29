package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.sync.WebProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteReadingTest {
    // Royal Road's follow list as it was on 8 Dec 2026 (the newer layout), trimmed.
    private val follows = """
<li class="list-none mb-0"><div><div class="flex flex-row w-full"><h2 class="text-lg md:text-xl font-bold"><a class="text-accent hover:text-primary" href="/fiction/165573/the-doomsday-reaver-litrpg-a-journey-across-all">The Doomsday Reaver [LitRPG , A journey across all of Mythology ]</a></h2></div></div></li>
<li class="list-none"><div class="flex flex-row justify-between"><div class="text-on-surface">Last Update:</div><div class="text-sm"><span class="font-semibold">by</span><a href="/profile/906977">icohalliday</a></div></div>
<a class="flex items-center justify-between" href="/fiction/165573/the-doomsday-reaver-litrpg-a-journey-across-all/chapter/4380477/chapter-127"><span class="flex-1 min-w-0">Chapter 127</span><span class="text-xs"><time>19 days</time></span></a></li>
<li class="list-none"><div class="text-on-surface">Last read:</div><a class="flex items-center" href="/fiction/165573/the-doomsday-reaver-litrpg-a-journey-across-all/chapter/4234197/chapter-117"><span class="flex-1 min-w-0">Chapter 117</span><span><time>1 month</time></span></a></li>
<li class="list-none mb-0"><div><div class="flex flex-row w-full"><h2 class="text-lg"><a href="/fiction/99999/her-grace-uncrowned">Her Grace, Uncrowned</a></h2></div></div></li>
<li class="list-none"><div>Last Update:</div><a href="/fiction/99999/her-grace-uncrowned/chapter/5000001/ch-135"><span class="flex-1">Chapter One Hundred and Thirty-Five</span></a></li>
"""

    @Test fun royalRoadFollowList() {
        val f = SiteReading.royalRoadFollows(follows)
        assertEquals(2, f.size)
        assertEquals("https://www.royalroad.com/fiction/165573/the-doomsday-reaver-litrpg-a-journey-across-all", f[0].storyUrl)
        assertEquals("Chapter 117", f[0].lastReadTitle)
        assertTrue(f[0].lastReadUrl!!.endsWith("/chapter/4234197/chapter-117"))
        assertEquals("Chapter 127", f[0].latestTitle)
        assertNull(f[1].lastReadUrl)
        assertEquals(2, WebFollows.parse(WebFollows.Site.ROYAL_ROAD, follows).size)
    }

    @Test fun chapterNumberById() {
        val list = listOf(WebChapter(1, "Chapter 1", "https://www.royalroad.com/fiction/1/x/chapter/11/c1"), WebChapter(2, "Chapter 2", "https://www.royalroad.com/fiction/1/x/chapter/22/c2"))
        assertEquals(2, SiteReading.numberOf(list, "https://www.royalroad.com/fiction/1/x/chapter/22/whatever", null))
        assertEquals(1, SiteReading.numberOf(list, null, "Chapter 1"))
    }

    @Test fun furtherOnTheSite() {
        val w = WebNovel(url = "u", site = "Royal Road", status = "Ongoing", chapters = 127, copyChapters = 100, siteRead = 117)
        val at = WebProgress.of(w, 50)!!
        assertEquals(117, at.chapter)
        assertEquals(92, at.percent)
        assertTrue(at.onSite)
        // Further in your copy than on the site: the copy decides.
        assertEquals(false, WebProgress.of(w.copy(siteRead = 10), 100)!!.onSite)
    }

    @Test fun signedOut() {
        assertTrue(SiteReading.royalRoadSignedOut("<html><head><title>Sign In | Royal Road</title>"))
    }

    @Test fun otherSitesPlace() {
        val sh = """<div><a href="https://www.scribblehub.com/series/664073/rebirth-of-the-nephilim/">Rebirth of the Nephilim</a>
<span>Latest:</span><a href="https://www.scribblehub.com/read/664073-rebirth-of-the-nephilim/chapter/2729342/">Chapter 805</a>
<span>Last Read:</span> <a href="https://www.scribblehub.com/read/664073-rebirth-of-the-nephilim/chapter/2700000/">Chapter 790</a></div>
<div><a href="https://www.scribblehub.com/series/1/other/">Other</a><a href="https://www.scribblehub.com/read/1-other/chapter/5/">Chapter 9</a></div>"""
        val f = SiteReading.followed(SiteReading.Spec.SCRIBBLE_HUB, sh)
        assertEquals(2, f.size)
        assertEquals("Chapter 790", f[0].lastReadTitle)
        assertNull(f[1].lastReadUrl)

        val nu = """<tr><td><a href="https://www.novelupdates.com/series/lord-of-mysteries/">Lord of Mysteries</a></td><td>Current: <a href="https://www.novelupdates.com/extnu/1/">c412</a></td><td><a href="https://www.novelupdates.com/extnu/2/">c1430</a></td></tr>"""
        val n = SiteReading.followed(SiteReading.Spec.NOVEL_UPDATES, nu).single()
        assertEquals(412, SiteReading.nuChapter(n.lastReadTitle))
        assertEquals(10, SiteReading.nuChapter("v2c10"))

        assertEquals("someone", SiteReading.ao3User("""<ul class="primary navigation actions"><li class="dropdown"><a href="/users/someone">Hi, someone!</a></li></ul><p id="greeting"><a href="/users/someone">Hi</a></p>"""))
        assertTrue(SiteReading.signedOut("""<form><input type="password" name="user[password]"></form>"""))
        val list = listOf(WebChapter(3, "Part 3", "https://www.wattpad.com/1288785987-chapter-1"))
        assertEquals(3, SiteReading.numberOf(list, "https://www.wattpad.com/1288785987-chapter-1-welcome?x=1", null))
    }
}
