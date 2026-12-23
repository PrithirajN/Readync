package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A KOReader place as Kobo keeps one: chapter file and kobo.<paragraph>.<sentence>, numbered as kepubify (and Kobo) do. */
class KoboPlaceTest {
    private fun epub(vararg chapters: String): EpubCfi.Book {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val items = chapters.indices.joinToString("") { """<item id="c$it" href="Text/c$it.xhtml" media-type="application/xhtml+xml"/>""" }
            val refs = chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }
            put("OEBPS/content.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata/><manifest>$items</manifest><spine>$refs</spine></package>""")
            chapters.forEachIndexed { i, body -> put("OEBPS/Text/c$i.xhtml", """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>c</title></head><body>$body</body></html>""") }
        }
        return EpubCfi.open(out.toByteArray())
    }

    private val book = epub(
        "<h1>One</h1><p>Short.</p>",
        "<h1>Two</h1><p>First one. Second one here. Third</p><div>No paragraph here. Still none.</div><p>Last <i>word</i>.</p>",
    )

    @Test fun sentenceInAParagraph() {
        // "First one. Second one here. Third": offset 15 is inside "Second one here."
        val p = EpubCfi.koboPlace(book, "/body/DocFragment[2]/body/p[1]/text()[1].15")
        assertEquals("OEBPS/Text/c1.xhtml", p.source)
        assertEquals("kobo.2.2", p.span)
        assertTrue(p.inBook > 0.5 && p.inBook < 1.0)
    }

    @Test fun headingIsItsOwnParagraph() {
        assertEquals("kobo.1.1", EpubCfi.koboPlace(book, "/body/DocFragment[2]/body/h1/text()[1].0").span)
    }

    @Test fun aDivDoesNotStartAParagraph() {
        // The div's sentences carry on paragraph 2 after its three sentences.
        assertEquals("kobo.2.5", EpubCfi.koboPlace(book, "/body/DocFragment[2]/body/div/text()[1].22").span)
    }

    @Test fun anElementPlaceIsItsFirstSpan() {
        assertEquals("kobo.3.1", EpubCfi.koboPlace(book, "/body/DocFragment[2]/body/p[2]").span)
    }

    @Test fun kobosOwnSpansAreReadAsTheyAre() {
        val kepub = epub("""<div id="book-columns"><div id="book-inner"><p><span class="koboSpan" id="kobo.7.1">Alpha. </span><span class="koboSpan" id="kobo.7.2">Beta.</span></p></div></div>""")
        assertEquals("kobo.7.2", EpubCfi.koboPlace(kepub, "/body/DocFragment[1]/body/div/div/p/span[2]/text()[1].2").span)
    }
}
