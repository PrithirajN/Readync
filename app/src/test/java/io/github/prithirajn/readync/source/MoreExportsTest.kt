package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.MoreExports
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class MoreExportsTest {
    private val book = Book("doc1", "The Gate of the Feral Gods", "Matt Dinniman", 0.0, null, 0)
    private fun item(id: String, text: String, note: String? = null) =
        Highlights.Item(Clipping(id, "doc1", text, note, "Chapter 3", 1_790_000_000L), fromPaper = false, edited = false, sentTo = emptyList(), resending = emptyList())

    @Test fun logseqKeepsWhatYouWrote() {
        val first = MoreExports.logseqPage(book, listOf(item("a", "Hello there", "my note")), null)
        assertTrue(first.startsWith("title:: The Gate of the Feral Gods"))
        assertTrue("my note" in first && "#+BEGIN_QUOTE" in first)
        val mine = first + "\n- my own thoughts\n"
        val again = MoreExports.logseqPage(book, listOf(item("a", "Hello there"), item("b", "Second")), mine)
        assertTrue("my own thoughts" in again)
        assertTrue("Second" in again)
        assertEquals(1, Regex("Highlights \\(Readync\\)").findAll(again).count())
    }
}
