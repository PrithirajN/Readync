package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** KOReader's place in one edition of a book, found in another edition by the words there. */
class SamePlaceTest {
    private fun epub(chapters: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val items = chapters.indices.joinToString("") { """<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val refs = chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }
            put("OEBPS/content.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Test</dc:title></metadata><manifest>$items</manifest><spine>$refs</spine></package>""")
            chapters.forEachIndexed { i, body -> put("OEBPS/c$i.xhtml", """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>c</title></head><body>$body</body></html>""") }
        }
        return out.toByteArray()
    }

    private val p1 = "<p>It was a bright cold day in spring, and the clocks were striking thirteen across the quiet town.</p>"
    private val p2 = "<p>Winston Smith, his chin nuzzled into his breast in an effort to escape the vile wind, slipped quickly through the glass doors.</p>"
    private val p3 = "<p>The hallway smelt of boiled cabbage and old rag mats, and at one end of it a coloured poster had been tacked to the wall.</p>"

    // KOReader's file: one chapter with all three paragraphs.
    private val koreader = EpubText.open(epub(listOf("<h1>One</h1>$p1$p2$p3")))!!
    // Readest's edition: a title page first, the chapter split in two, and a different heading.
    private val readest = EpubText.open(epub(listOf("<h1>Title page</h1><p>Copyright notice for this edition of the book.</p>", "<h2>Chapter 1</h2>$p1", "<div>$p2$p3</div>")))!!

    @Test fun theWordsAtTheSpotAreFoundInTheOtherEdition() {
        // In KOReader's file: the third paragraph, 10 characters in ("smelt of b…").
        val ch = koreader.chapter(0)!!
        val start = ch.textOf(0, ch.length).indexOf("smelt of boiled")
        val xp = ch.koreaderRange(start, start + 1)!!.first
        val there = EpubText.samePlace(koreader, xp, readest, 0.7)
        assertNotNull(there)
        // Lands in Readest's third file, inside the div's second paragraph, on the same words.
        assertEquals(3, Regex("""DocFragment\[(\d+)]""").find(there!!)!!.groupValues[1].toInt())
        val rc = readest.chapter(2)!!
        val off = rc.offsetOf(there)!!
        assertEquals("smelt of boiled", rc.textOf(off, off + 15))
    }

    @Test fun atAChaptersEndTheWordsBeforeAreUsed() {
        val ch = koreader.chapter(0)!!
        val xp = ch.koreaderRange(ch.length - 1, ch.length)!!.first
        val there = EpubText.samePlace(koreader, xp, readest, 0.99)
        assertNotNull(there)
        val rc = readest.chapter(2)!!
        val off = rc.offsetOf(there!!)!!
        assertEquals("wall.", rc.textOf(off - 4, off + 1))
    }

    @Test fun wordsThatArentThereGiveNothing() {
        val other = EpubText.open(epub(listOf("<p>Something else entirely, with no sentence in common with the other book at all.</p>")))!!
        val ch = koreader.chapter(0)!!
        val xp = ch.koreaderRange(5, 6)!!.first
        assertNull(EpubText.samePlace(koreader, xp, other, 0.1))
    }

    @Test fun theWordsHeardInAnAudiobookFindTheSentence() {
        val there = EpubText.placeOf(readest, "Winston Smith, his chin nuzzled into his breast", 0.6)!!
        val rc = readest.chapter(2)!!
        val off = rc.offsetOf(there)!!
        assertEquals("Winston", rc.textOf(off, off + 7))
        // Too few words to be sure of the place.
        assertNull(EpubText.placeOf(readest, "Winston Smith", 0.6))
    }

    @Test fun heardPlacesAreKeptWhileTheBookIsStillThere() {
        val dir = java.nio.file.Files.createTempDirectory("heard").toFile()
        try {
            HeardPlaces.dir = dir; HeardPlaces.forget()
            HeardPlaces.remember("doc", "  The hallway smelt of boiled cabbage   and old rag mats ", 0.71, 100)
            HeardPlaces.forget()
            assertEquals("The hallway smelt of boiled cabbage and old rag mats", HeardPlaces.of("doc", 0.72)?.words)
            assertNull(HeardPlaces.of("doc", 0.80))
        } finally { HeardPlaces.dir = null; HeardPlaces.forget(); dir.deleteRecursively() }
    }
}
