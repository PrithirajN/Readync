package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoodreadsStatusTextsTest {
    private fun item(book: String, body: String) = """
        <div class="left" style="float: left; width: 500px;">
          <span class="uitext greyText inlineblock user_status_header"><a href="/user/show/1-me">Me</a>
            is on page 12 of 300 of <a rel="nofollow noopener" href="https://www.goodreads.com/book/show/$book-some-title">Some Title</a></span>
          <div class="readable body">$body</div>
          <span class="greyText uitext smallText"><a class="greyText" href="/user_status/show/9">Dec 17, 2026 07:10PM</a></span>
          <a class="right actionLink" href="/user_status/show/9">add a comment</a>
        </div>
        <div class="bookCover"><a href="https://www.goodreads.com/book/show/777-next"><img src="x.jpg"></a></div>"""

    @Test fun takesOnlyThatBooksWords() {
        val html = "<html>" + item("123", "&ldquo;The sky was the color of television&rdquo;<br>Note: nice") +
            item("456", "Another book's words entirely here") + item("123", "") + "</html>"
        val (texts, count) = GoodreadsTracker.statusTexts(html, "123")
        assertEquals(3, count)
        assertTrue(io.github.prithirajn.readync.sync.Highlights.foundIn(texts, "The sky was the color of television"))
        assertFalse(texts.contains("Another book"))
    }
}
