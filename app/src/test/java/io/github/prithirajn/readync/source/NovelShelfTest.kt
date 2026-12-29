package io.github.prithirajn.readync.source

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class NovelShelfTest {
    @Test fun idsAndLinksMatchThePlugin() {
        assertEquals("21220", NovelShelf.fictionId("https://www.royalroad.com/fiction/21220/mother-of-learning"))
        assertEquals("sh-123", NovelShelf.fictionId("https://www.scribblehub.com/series/123/a-story/"))
        assertEquals("ao-99", NovelShelf.fictionId("https://archiveofourown.org/works/99/chapters/5"))
        assertEquals("https://www.royalroad.com/fiction/21220/mother-of-learning", NovelShelf.storyLink("royalroad.com/fiction/21220/mother-of-learning/chapter/301778/x"))
        assertEquals("https://www.scribblehub.com/series/123/a-story/", NovelShelf.storyLink("https://www.scribblehub.com/read/123-a-story/chapter/456/"))
        assertEquals("https://archiveofourown.org/works/99", NovelShelf.storyLink("https://archiveofourown.org/works/99?view_adult=true"))
        assertNull(NovelShelf.storyLink("hello"))
        assertEquals("AB C", NovelShelf.safeName("A/B: C?"))
    }

    // The plugin names pictures by FNV-1a over UTF-16 units (values from the plugin's own code in Node).
    @Test fun pictureNamesMatchThePlugin() {
        assertEquals("925eac83", NovelShelf.fnv("https://www.royalroadcdn.com/public/a.png"))
        assertEquals("44cc4da1", NovelShelf.fnv("é😀"))
    }

    @Test fun readerFilesForABook() {
        assertEquals("/.crosspoint/epub_968179810/progress.bin", NovelShelf.progressFile("/Books/Mother of Learning.epub"))
        assertEquals("/.crosspoint/clippings/epub_968179810.bin", NovelShelf.clippingsFile("/Books/Mother of Learning.epub"))
    }

    private fun clippings(version: Int, spines: List<Int>): ByteArray {
        val b = ByteArrayOutputStream()
        fun u16(v: Int) { b.write(v and 0xff); b.write((v shr 8) and 0xff) }
        fun u32(v: Int) { u16(v and 0xffff); u16((v shr 16) and 0xffff) }
        b.write(version); u16(spines.size)
        repeat(3) { val s = "h$it".toByteArray(); u32(s.size); b.write(s) }
        for (sp in spines) {
            u16(sp); repeat(7) { u16(it) }; u32(1700000000)
            if (version >= 3) u32(7)
            if (version >= 4) b.write(ByteArray(82))
            b.write(ByteArray(48))
            val t = "a highlight".toByteArray()
            if (version == 1) u32(t.size) else u16(t.size)
            b.write(t)
        }
        return b.toByteArray()
    }

    @Test fun highlightsMoveWithTheirChapter() {
        for (v in 1..4) {
            val src = clippings(v, listOf(2, 5, 9))
            val out = NovelShelf.remapClippings(src) { it + 1 }
            val again = clippings(v, listOf(3, 6, 10))
            assertTrue("v$v", out.contentEquals(again))
        }
    }

    private fun fiction(chapters: Int) = NovelShelf.Fiction(
        "21220", "https://www.royalroad.com/fiction/21220/x", NovelShelf.Src.RR, "Title & Co", "Author", "ONGOING", "", listOf("Fantasy"),
        "<p>About</p>", "About", (1..chapters).map { NovelShelf.Chapter("$it", "Ch $it", null) }, chapters,
    )

    @Test fun bookFormatRoundTrips() {
        val f = File(System.getProperty("java.io.tmpdir"), "shelf-" + System.nanoTime() + ".epub")
        val kept = (1..3).map { NovelShelf.Kept("$it", "Ch $it", "ch-$it.xhtml", NovelShelf.chapterPage("Ch $it", "<p>$it</p><img src=\"images/img-1.jpg\" alt=\"\"/>")) }
        NovelShelf.buildEpub(f, fiction(3), NovelShelf.Range(2, null), "Royal Road", kept, byteArrayOf(1, 2, 3), mapOf("img-1.jpg" to byteArrayOf(9), "img-unused.jpg" to byteArrayOf(8)))
        val bytes = f.readBytes()
        java.util.zip.ZipFile(f).use { z ->
            assertEquals("mimetype", z.entries().nextElement().name)
            assertNull(z.getEntry("OEBPS/images/img-unused.jpg"))
            val info = JSONObject(String(z.getInputStream(z.getEntry("META-INF/royalroad.json")).readBytes()))
            assertEquals("21220", info.getString("fictionId"))
            assertEquals(2, info.getJSONObject("range").getInt("from"))
            val opf = String(z.getInputStream(z.getEntry("OEBPS/content.opf")).readBytes())
            assertTrue(opf.contains("royalroad-21220") && opf.contains("Title &amp; Co"))
            assertTrue(opf.indexOf("idref=\"cover\"") < opf.indexOf("idref=\"title\"") && opf.indexOf("idref=\"title\"") < opf.indexOf("idref=\"c0\""))
        }
        val old = NovelShelf.readEpub(bytes, true)!!
        assertEquals(listOf("#cover", "#title", "1", "2", "3"), old.spine)
        assertEquals(3, old.chapters.size)
        assertTrue(old.images.containsKey("img-1.jpg"))
        assertNotNull(old.cover)
        f.delete()
    }

    @Test fun rangesAreOneBasedAndOpenEnded() {
        val all = (1..10).map { NovelShelf.Chapter("$it", "", null) }
        assertEquals(listOf("3", "4"), NovelShelf.wanted(all, NovelShelf.Range(3, 4)).map { it.id })
        assertEquals(8, NovelShelf.wanted(all, NovelShelf.Range(3, null)).size)
        assertEquals(10, NovelShelf.wanted(all, null).size)
        assertTrue(NovelShelf.wanted(all, NovelShelf.Range(11, null)).isEmpty())
        assertEquals(JSONObject.NULL, NovelShelf.Range().json())
        assertNull(NovelShelf.Range.of(JSONObject.NULL))
        assertEquals(NovelShelf.Range(5, null), NovelShelf.Range.of(JSONObject("{\"from\":5,\"to\":null}")))
    }

    @Test fun chapterTextWithoutHiddenLines() {
        val page = """<html><head><style>.cjZq1{display:none;speak:never;}</style></head><body>
<div class="chapter-inner chapter-content"><p>First line.</p><p class="cjZq1">Stolen from Royal Road.</p><p style="text-align:center"><em>Second</em> line.<script>x()</script></p><p>&lt;--&gt;</p><img src="x.png"></div></body></html>"""
        val body = NovelShelf.parseChapter(page, NovelShelf.Src.RR, null)
        assertTrue(body.contains("<p>First line.</p>"))
        assertTrue(body.contains("<p class=\"center\"><em>Second</em> line.</p>"))
        assertFalse(body.contains("Stolen"))
        assertFalse(body.contains("script") || body.contains("img") || body.contains("&lt;--&gt;"))
    }

    // Royal Road's redesigned list cards (Dec 2026): no .fiction-list-item, a heading link per story.
    @Test fun royalRoadResults() {
        val html = """<div><div class="grid">
<a class="md:hidden" href="/fiction/14326/mother"><img src="https://www.royalroadcdn.com/public/covers-large/14326-mother.jpg"></a>
<div class="flex"><div><h2 class="inline"><a href="/fiction/14326/mother">Mother</a></h2> <a href="/profile/68587">by XiaoAiqingge</a></div></div>
<div class="flex flex-row"><span>Original</span><span>INACTIVE</span><a href="/fictions/search?tagsAdd=psychological">Psychological</a></div>
<div class="stats"><span>41</span> <span>PAGES</span> <span>3</span> <span>CHAPTERS</span> <span>2,612</span> <span>VIEWS</span></div>
<div class="mb-4 col-span-2">New Future Academy, refurbished and reopened! Students from all across the country are invited.</div>
</div></div>"""
        val r = NovelShelf.parseSearch(html)
        assertEquals(1, r.size)
        val f = r[0]
        assertEquals("14326", f.id)
        assertEquals("Mother", f.title)
        assertEquals("XiaoAiqingge", f.author)
        assertEquals("INACTIVE", f.status)
        assertEquals(3, f.chapters)
        assertEquals(listOf("Psychological"), f.genres)
        assertTrue(f.coverUrl.endsWith("14326-mother.jpg"))
        assertTrue(f.blurb.startsWith("New Future Academy"))
    }

    @Test fun royalRoadFictionPage() {
        val html = """<html><head><meta property="og:image" content="https://x/cover.jpg">
<script type="application/ld+json">{"@type":"Book","name":"Mother of Learning","author":{"name":"nobody103"},"description":"<p>Zorian is a mage.</p>"}</script></head>
<body><h1>Mother of Learning</h1><span>COMPLETED</span><a href="/fictions/search?tagsAdd=time_loop">Time Loop</a>
<script>window.chapters = [{"id":2,"title":"Two","url":"/fiction/21220/x/chapter/2/two","order":1},{"id":1,"title":"One","url":"/fiction/21220/x/chapter/1/one","order":0}];</script></body></html>"""
        val f = NovelShelf.parseFiction(html, "https://www.royalroad.com/fiction/21220/mother-of-learning")
        assertEquals("Mother of Learning", f.title)
        assertEquals("nobody103", f.author)
        assertEquals("COMPLETED", f.status)
        assertEquals(listOf("1", "2"), f.chapters.map { it.id })
        assertEquals("<p>Zorian is a mage.</p>", f.descriptionX)
        assertEquals(listOf("Time Loop"), f.genres)
    }
}
