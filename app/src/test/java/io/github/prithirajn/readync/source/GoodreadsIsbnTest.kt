package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 30 Dec: a scanned Bengali book (978-93-47601-59-0) that only Goodreads knew. */
class GoodreadsIsbnTest {
    private val hit = """{"imageUrl":"https://i.gr-assets.com/images/S/compressed.photo.goodreads.com/books/1776255612i/251070396._SY75_.jpg","bookId":"251070396","title":"নিজের হাতে সাজা দিলাম","bookTitleBare":"নিজের হাতে সাজা দিলাম","numPages":192,"author":{"id":69823367,"name":"Pramit  Gupta"}}"""
    private fun page(isbn: String) = """<a href="/book/show/251070396">x</a><script type="application/ld+json">{"@type":"Book","name":"নিজের হাতে সাজা দিলাম","image":"https://m.media-amazon.com/nophoto/a.jpg","numberOfPages":192,"isbn":"$isbn","author":[{"name":"Pramit Gupta"}]}</script>"""

    @Test fun theEditionByItsIsbn() {
        val b = GoodreadsIsbn.hit("[$hit]")!!
        assertEquals("251070396", b.id); assertEquals("নিজের হাতে সাজা দিলাম", b.title); assertEquals("Pramit Gupta", b.author); assertEquals(192, b.pages)
        assertEquals("https://i.gr-assets.com/images/S/compressed.photo.goodreads.com/books/1776255612i/251070396.jpg", b.coverUrl)
        assertNull(GoodreadsIsbn.hit("[]")); assertNull(GoodreadsIsbn.hit("[$hit,$hit]"))
    }
    @Test fun aPageOnlyWhenItIsThatIsbn() {
        val b = GoodreadsIsbn.page(page("9789347601590"), "9789347601590")!!
        assertEquals("251070396", b.id); assertEquals("Pramit Gupta", b.author); assertNull(b.coverUrl)
        assertNull(GoodreadsIsbn.page(page("9782825700000"), "9789347601590")); assertNull(GoodreadsIsbn.page("<html></html>", "9789347601590"))
    }
    @Test fun live() {
        org.junit.Assume.assumeTrue(System.getenv("LIVE") != null)
        println("LIVE " + GoodreadsIsbn.find("9789347601590")); println("LIVE " + GoodreadsIsbn.find("9789350403303"))
    }
}
