package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Test

class WebtoonTest {
    @Test fun seriesAndFeed() {
        val ep = "https://www.webtoons.com/en/fantasy/tower-of-god/season-3-ep-150/viewer?title_no=95&episode_no=650"
        assertEquals("Webtoon", WebNovels.site(ep))
        assertEquals("https://www.webtoons.com/en/fantasy/tower-of-god/list?title_no=95", WebNovels.canonical(ep))
        assertEquals("https://www.webtoons.com/en/fantasy/tower-of-god/rss?title_no=95", WebNovels.feedUrl("https://www.webtoons.com/en/fantasy/tower-of-god/list?title_no=95"))
    }
}
