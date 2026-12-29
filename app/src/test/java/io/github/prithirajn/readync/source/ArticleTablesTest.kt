package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tables in articles, laid out like Locus's weekly bestsellers (Dec 2026): a one-cell box with the opening, then the list. */
class ArticleTablesTest {
    private val page = """<table border="1"><tbody><tr><td align="center"><a href="https://x.test/b"><img title="Melody" src="https://x.test/cover-300.jpg" alt="" /></a><br />
No debuts this holiday week. Movements include <strong><a href="https://x.test/c">A Court of Melody</a></strong>, due in January. (<em>Publishers Weekly</em> is off.)</td></tr></tbody></table>
<p><span id="more-1"></span></p>
<table class="t"><tbody><tr bgcolor="#eee"><td>Title</td><td>Debut / #wks</td><td><a href="https://x.test/n">NYT<br />01.04</a></td></tr>
<tr><td colspan="3">Hardcovers</td></tr>
<tr><td>Bright, <a href="https://x.test/w">Wings of Reverie</a></td><td>08.17.26 / 20</td><td>6 =</td></tr>
<tr><td>Burke, <a href="https://x.test/y">Yesteryear</a></td><td>04.20.26 / 37</td><td></td></tr></tbody></table>
<p>The table shows the current rank of each book and the change since last week, where:</p>
<p>All lists rank hardcovers and paperbacks separately, except for one list that combines both.</p>"""

    private fun check(html: String) {
        assertTrue(html, html.indexOf("No debuts this holiday week") in 0 until html.indexOf("Debut / #wks"))
        assertEquals(html, 1, Regex("<table").findAll(html).count())
        assertTrue(html, "<th>Title</th>" in html && "NYT 01.04" in html.replace("<br>", " ") && "colspan=\"3\">Hardcovers" in html)
        assertTrue(html, "Wings of Reverie" in html && "<td>6 =</td>" in html && "<td></td>" in html)
        assertTrue(html, html.indexOf("Yesteryear") < html.indexOf("The table shows"))
    }

    @Test fun fromThePage() = check(SffArticleReader.sanitizeRichArticleHtml(page, "https://locusmag.com/x/", "https://x.test/cover-300.jpg"))

    @Test fun fromTheFeedWhenThePageDoesNotCome() {
        val md = SffArticleReader.htmlToMarkdown(page)
        assertTrue(md, "| Title | Debut / #wks | NYT 01.04 |\n| Hardcovers |\n| Bright, Wings of Reverie | 08.17.26 / 20 | 6 = |" in md)
        check(SffArticleReader.markdownToHtml(md))
    }

    @Test fun theLineOfDateAndCommentsIsNotTheArticle() {
        val out = SffArticleReader.withoutWidgets("""<div class="below-entry-meta "><span class="posted-on"><a href="/d">December 28, 2026</a></span><div><a href="/c">0 Comments</a></div></div><div class="entry-content"><p>No debuts.</p></div>""")
        assertTrue(out, "0 Comments" !in out && "December 28" !in out && "No debuts." in out)
    }

    @Test fun wordPressTablesInAFigure() {
        val out = SffArticleReader.sanitizeRichArticleHtml("""<figure class="wp-block-table"><table><thead><tr><th>Award</th><th>Winner</th></tr></thead><tbody><tr><td>Novel</td><td>A Book</td></tr></tbody></table><figcaption>This year's winners</figcaption></figure><p>And that is the whole of the list.</p>""", "https://x.test/")
        assertTrue(out, "<th>Award</th><th>Winner</th>" in out && "<td>A Book</td>" in out && "This year's winners" in out && "whole of the list" in out)
        assertFalse(out, "wp-block" in out)
    }
}
