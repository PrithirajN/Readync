package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.IsfdbAward
import io.github.prithirajn.readync.data.IsfdbFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ISFDB readers, on pages written the way ISFDB is known to lay them out. These samples are
 * made up, not copied from ISFDB; the real pages still need a look on the phone.
 */
class IsfdbPagesTest {

    private val xml = """<?xml version="1.0" encoding="iso-8859-1" ?>
        <ISFDB>
         <Records>1</Records>
         <Publications>
          <Publication>
            <Record>334455</Record>
            <Title>The Glass Orchard</Title>
            <Authors><Author>Mara Quill</Author><Author>J&#233;r&#244;me Vale</Author></Authors>
            <Isbn>9780000000002</Isbn>
          </Publication>
         </Publications>
        </ISFDB>"""

    @Test fun readsThePublicationForAnIsbn() {
        val p = IsfdbPages.pubs(xml).single()
        assertEquals("334455", p.record)
        assertEquals("The Glass Orchard", p.title)
        assertEquals(listOf("Mara Quill", "Jérôme Vale"), p.authors)
    }

    @Test fun noRecordsIsNoPublication() {
        assertTrue(IsfdbPages.pubs("<ISFDB><Records>0</Records><Publications></Publications></ISFDB>").isEmpty())
    }

    private val pubPage = """
        <div class="ContentBox"><ul>
        <li><b>Publication:</b> The Glass Orchard
        <li><b>Pub. Series:</b> <a href="https://www.isfdb.org/cgi-bin/pubseries.cgi?77">Orbit SF</a>
        </ul></div>
        <div class="ContentBox"><span class="containertitle">Contents</span><ul>
        <li> 1 &#8226; <a href="https://www.isfdb.org/cgi-bin/title.cgi?9001">Map of the Orchard</a> &#8226; interior artwork by Someone
        <li> 3 &#8226; <a href="https://www.isfdb.org/cgi-bin/title.cgi?9002" dir="ltr">The Glass Orchard</a> &#8226; [<a href="https://www.isfdb.org/cgi-bin/pe.cgi?55">Orchard Cycle</a> &#8226; 2] &#8226; (2019) &#8226; novel by <a href="https://www.isfdb.org/cgi-bin/ea.cgi?12">Mara Quill</a>
        </ul></div>"""

    @Test fun findsTheBooksOwnTitleRecord() {
        assertEquals("9002", IsfdbPages.titleId(pubPage, "The Glass Orchard"))
    }

    @Test fun theCoverNamedAfterTheBookIsNotTheBook() {
        // As on ISFDB's page for the Tor hardcover of The Way of Kings: the cover comes first.
        val page = """
            <li><b>Type:</b> NOVEL
            <li><b>Cover:</b>
            <a href="https://www.isfdb.org/cgi-bin/title.cgi?1327909" dir="ltr">The Way of Kings</a> (2010) &#8226;  by <a href="https://www.isfdb.org/cgi-bin/ea.cgi?1804">Michael Whelan</a>
            <li>
            </ul></div>
            <div class="ContentBox"><span class="containertitle">Contents</span><ul>
            <li>&#8194;<a href="https://www.isfdb.org/cgi-bin/title.cgi?2815048" dir="ltr">The Way of Kings Chapter Arches</a> &#8226; (2010) &#8226; interior artwork by <a href="https://www.isfdb.org/cgi-bin/ea.cgi?243499">Jian Guo</a>
            <li>19 &#8226; <a href="https://www.isfdb.org/cgi-bin/title.cgi?1139069" dir="ltr">The Way of Kings</a> &#8226; [<a href="https://www.isfdb.org/cgi-bin/pe.cgi?28101">The Stormlight Archive</a> &#8226; 1] &#8226; (2010) &#8226; novel by <a href="https://www.isfdb.org/cgi-bin/ea.cgi?32726">Brandon Sanderson</a>
            </ul></div>"""
        assertEquals("1139069", IsfdbPages.titleId(page, "The Way of Kings"))
        assertEquals("The Stormlight Archive" to "1", IsfdbPages.seriesOnPub(page, "1139069"))
    }

    @Test fun anUnknownTitleFallsBackToTheFirstTitleLink() {
        assertEquals("9001", IsfdbPages.titleId(pubPage, "Something Else Entirely"))
    }

    @Test fun readsTheSeriesInBracketsOnThePublicationPage() {
        assertEquals("Orchard Cycle" to "2", IsfdbPages.seriesOnPub(pubPage, "9002"))
        assertNull(IsfdbPages.seriesOnPub(pubPage, "9001"))
    }

    private val titleTable = """
        <div class="ContentBox"><ul>
        <li><b>Title:</b> The Glass Orchard
        <li><b>Author:</b> <a href="https://www.isfdb.org/cgi-bin/ea.cgi?12">Mara Quill</a>
        <li><b>Date:</b> 2019-03-05
        <li><b>Type:</b> NOVEL
        <li><b>Series:</b> <a href="https://www.isfdb.org/cgi-bin/pe.cgi?55">Orchard Cycle</a>
        <li><b>Series Number:</b> 2
        <li><b>Length:</b> novel
        </ul></div>
        <div class="ContentBox">
        <h3 class="contentheader">Awards</h3>
        <table>
        <tr><th>Year</th><th>Award</th><th>Category</th><th>Place</th></tr>
        <tr><td><a href="https://www.isfdb.org/cgi-bin/ay.cgi?7+2020">2020</a></td><td><a href="https://www.isfdb.org/cgi-bin/awardtype.cgi?7">Hugo Award</a></td><td><a href="https://www.isfdb.org/cgi-bin/award_category.cgi?261+0">Best Novel</a></td><td>3</td></tr>
        <tr><td>2020</td><td>Locus Award</td><td>Fantasy Novel</td><td>Win</td></tr>
        <tr><td>2019</td><td>Nebula Award</td><td>Novel</td><td>Nominee</td></tr>
        </table>
        </div>
        <div class="ContentBox"><h3 class="contentheader">Publications</h3><table><tr><td>2019</td><td>Orbit</td></tr></table></div>"""

    @Test fun readsSeriesNumberAndAwardsInATable() {
        val t = IsfdbPages.titlePage(titleTable)
        assertEquals("Orchard Cycle", t.series)
        assertEquals("2", t.seriesNumber)
        assertEquals(
            listOf(
                IsfdbAward(2020, "Hugo Award", "Best Novel", "3rd place"),
                IsfdbAward(2020, "Locus Award", "Fantasy Novel", IsfdbAward.WON),
                IsfdbAward(2019, "Nebula Award", "Novel", "Nominee"),
            ),
            t.awards,
        )
    }

    @Test fun readsAwardsWrittenAsAList() {
        val html = """<div class="ContentBox"><b>Awards</b><ul>
            <li><a href="ay.cgi?1+2001">2001</a> <a href="awardtype.cgi?3">World Fantasy Award</a> <a href="award_category.cgi?9">Novel</a> (Nomination)
            <li><a href="ay.cgi?1+2001">2001</a> <a href="awardtype.cgi?4">British Fantasy Award</a> (HM)
            </ul></div><h3>Reviews</h3><ul><li>Some review 2002</li></ul>"""
        assertEquals(
            listOf(
                IsfdbAward(2001, "World Fantasy Award", "Novel", "Nominee"),
                IsfdbAward(2001, "British Fantasy Award", null, "Honourable mention"),
            ),
            IsfdbPages.awards(html),
        )
    }

    @Test fun readsIsfdbsOwnAwardsTable() {
        // The shape of ISFDB's title page for The Fifth Season, tooltips and all.
        val html = """
            <h3 class="contentheader">Awards</h3>
            <table>
            <tr class="table2"><th>Place</th><th>Year and Award</th><th>Category</th></tr>
            <tr class="table1"><td>
            <a class="bold" href="https://www.isfdb.org/cgi-bin/award_details.cgi?45892" dir="ltr">Win</a><div class="tooltip tooltipright"><sup class="mouseover">&#x24d8;</sup><span class="tooltiptext tooltipwide tooltipright"><table>
             <tr><th>Finalist</th><th>Pass 1</th></tr><tr><td>No Preference</td><td>2073</td></tr></table></span></div>
            </td><td><a href="https://www.isfdb.org/cgi-bin/ay.cgi?23+2016" dir="ltr">2016 Hugo</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/award_category_year.cgi?261+2016" dir="ltr">Best Novel</a></td></tr>
            <tr class="table2"><td><a class="italic" href="https://www.isfdb.org/cgi-bin/award_details.cgi?45461" dir="ltr">Honorable Mentions</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/ay.cgi?43+2015" dir="ltr">2015 Tiptree / Otherwise</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/award_category_year.cgi?523+2015" dir="ltr">Gender-bending SF</a></td></tr>
            <tr class="table1"><td><a href="https://www.isfdb.org/cgi-bin/award_details.cgi?57795" dir="ltr">10</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/ay.cgi?70+2015" dir="ltr">2015 Goodreads</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/award_category_year.cgi?730+2015" dir="ltr">Fantasy</a></td></tr>
            <tr class="table2"><td><a href="https://www.isfdb.org/cgi-bin/award_details.cgi?1" dir="ltr">Nominations Below Cutoff</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/ay.cgi?9+2016" dir="ltr">2016 Locus</a></td>
            <td><a href="https://www.isfdb.org/cgi-bin/award_category_year.cgi?9+2016" dir="ltr">Fantasy Novel</a></td></tr>
            </table>
            <h3 class="contentheader">Other Titles</h3>"""
        assertEquals(
            listOf(
                IsfdbAward(2016, "Hugo", "Best Novel", IsfdbAward.WON),
                IsfdbAward(2015, "Tiptree / Otherwise", "Gender-bending SF", "Honourable mention"),
                IsfdbAward(2015, "Goodreads", "Fantasy", "10th place"),
                IsfdbAward(2016, "Locus", "Fantasy Novel", "Longlisted"),
            ),
            IsfdbPages.awards(html),
        )
    }

    @Test fun noAwardsHeadingMeansNoAwards() {
        val t = IsfdbPages.titlePage("<ul><li><b>Title:</b> Plain Book<li><b>Type:</b> NOVEL</ul><h3>Publications</h3><table><tr><td>2019</td><td>Orbit</td></tr></table>")
        assertNull(t.series)
        assertNull(t.seriesNumber)
        assertTrue(t.awards.isEmpty())
    }

    @Test fun thePublishersSeriesIsNotTheBooksSeries() {
        val t = IsfdbPages.titlePage("<ul><li><b>Pub. Series:</b> Orbit SF<li><b>Series Number:</b> 4</ul>")
        assertNull(t.series)
        assertNull(t.seriesNumber)
    }

    @Test fun sayHowItDidInPlainWords() {
        assertEquals(IsfdbAward.WON, IsfdbPages.result("Win"))
        assertEquals(IsfdbAward.WON, IsfdbPages.result("1"))
        assertEquals("2nd place", IsfdbPages.result("2"))
        assertEquals("11th place", IsfdbPages.result("11"))
        assertEquals("Nominee", IsfdbPages.result("Finalist"))
        assertEquals("Longlisted", IsfdbPages.result("Longlist"))
        assertNull(IsfdbPages.result("Best Novel"))
        assertNull(IsfdbPages.result("2020"))
    }

    @Test fun readsLatinOneAndUtf8Pages() {
        assertEquals("Jérôme", IsfdbPages.decode("Jérôme".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Jérôme", IsfdbPages.decode("Jérôme".toByteArray(Charsets.UTF_8)))
    }

    @Test fun isbns() {
        assertEquals("9780316129084", IsfdbPages.cleanIsbn("978-0-316-12908-4"))
        assertEquals("0316129089", IsfdbPages.isbn10("9780316129084"))
        assertNull(IsfdbPages.isbn10("9790000000001"))
        assertNull(IsfdbPages.cleanIsbn("12345"))
    }

    @Test fun keepsWhatItFoundThroughJson() {
        val i = IsfdbFacts(true, "9002", "Orchard Cycle", "2", listOf(IsfdbAward(2020, "Hugo Award", "Best Novel", "Won"), IsfdbAward(null, "Some Prize")), 1_700_000_000)
        assertEquals(i, IsfdbFacts.fromJson(i.toJson()))
    }

    @Test fun winsComeFirst() {
        val i = IsfdbFacts(true, awards = listOf(IsfdbAward(2021, "A", result = "Nominee"), IsfdbAward(2019, "B", result = IsfdbAward.WON), IsfdbAward(2022, "C")))
        assertEquals(listOf("B", "C", "A"), i.awardsInOrder.map { it.award })
    }
}
