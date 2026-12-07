package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Test

class RedditListTest {
    @Test fun tableRowsBecomeTitleByAuthor() {
        val md = """
            Here are this month's releases!

            |Date|Title|Author|Series|
            |:-|:-|:-|:-|
            |Dec 1|[Defiance of the Fall 15](https://www.amazon.com/dp/B0X)|TheFirstDefier|Defiance of the Fall|
            |Dec 3|**Primal Hunter 13**|Zogarth|The Primal Hunter|

            **Audiobooks**

            * [He Who Fights with Monsters 14](https://audible.com/x) by Shirtaloon
        """.trimIndent()
        val lines = PostBooks.redditList(md).lines()
        assertEquals(listOf(
            "Here are this month's releases!",
            "Defiance of the Fall 15 by TheFirstDefier",
            "Primal Hunter 13 by Zogarth",
            "Audiobooks",
            "He Who Fights with Monsters 14 by Shirtaloon",
        ), lines)
    }
}
