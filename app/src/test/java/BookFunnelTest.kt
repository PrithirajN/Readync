package io.github.prithirajn.readync

import io.github.prithirajn.readync.source.BookFunnel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookFunnelTest {
    // The shape of my.bookfunnel.com's library (25 Dec 2026), trimmed.
    private val page = """
        <div class="library-header">Showing 2 of 2 items</div>
        <div id="item-rw7gmv4lwe" title="Of Iron and Moonlight by Irene Edwards" class="library-slot" data-id="rw7gmv4lwe" data-type="ebook" data-dl-url="https://my.bookfunnel.com/rw7gmv4lwe/download">
          <div class="book-container"><button id="book-rw7gmv4lwe" class="book-button" aria-label="Of Iron and Moonlight by Irene Edwards">
            <img class="library-cover" src="//bookfunnelimages.com/images/covers/6n8zuoc3xh/cover_md.jpg" alt="Book cover Of Iron and Moonlight by Irene Edwards">
          </button></div>
          <span class="added" style="display:none;">12965327</span>
          <span class="title" style="display:none;">Of Iron and Moonlight</span>
          <span class="author" style="display:none;">Irene Edwards</span>
        </div>
        <div id="item-abc123xyz9" title="The Roswell UFO Incident: This is what really happened! by Steve Hudgins" class="library-slot" data-id="abc123xyz9" data-type="audio">
          <img class="library-cover" src="//bookfunnelimages.com/images/covers/2qjrtxdtvg/cover_md.jpg">
          <span class="title" style="display:none;">The Roswell UFO Incident: This is what really happened!</span>
          <span class="author" style="display:none;">Steve Hudgins</span>
        </div>
    """.trimIndent()

    @Test fun readsTheLibrary() {
        assertTrue(BookFunnel.isLibrary(page))
        val items = BookFunnel.parse(page)
        assertEquals(2, items.size)
        assertEquals("rw7gmv4lwe", items[0].id)
        assertEquals("Of Iron and Moonlight", items[0].title)
        assertEquals("Irene Edwards", items[0].author)
        assertEquals("https://bookfunnelimages.com/images/covers/6n8zuoc3xh/cover_md.jpg", items[0].cover)
        assertFalse(items[0].audio)
        assertEquals("The Roswell UFO Incident: This is what really happened!", items[1].title)
        assertTrue(items[1].audio)
    }

    @Test fun emptyLibraryAndSignInPage() {
        assertTrue(BookFunnel.isLibrary("<div>Showing 0 of 0 items</div>"))
        assertFalse(BookFunnel.isLibrary("<h1>Let's get you signed into your BookFunnel library!</h1>"))
    }
}
