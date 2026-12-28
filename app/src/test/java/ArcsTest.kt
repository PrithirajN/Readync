package io.github.prithirajn.readync

import io.github.prithirajn.readync.source.Arcs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ArcsTest {
    @Test fun dates() {
        val d = LocalDate.of(2027, 1, 14).toEpochDay()
        assertEquals(d, Arcs.day("Jan 14, 2027"))
        assertEquals(d, Arcs.day("14 January 2027"))
        assertEquals(d, Arcs.day("2027-01-14"))
        assertEquals(d, Arcs.day("1/14/2027"))
        assertEquals(d, Arcs.day("January 14th, 2027"))
    }

    @Test fun netgalleyShelf() {
        val html = """
            <div class="shelf-header">Feedback Ratio <span>72%</span> 18 Approved 13 Feedback Sent</div>
            <div class="title-row"><a href="/catalog/book/412345"><img src="https://covers.example/412345.jpg" alt="Cover of The Heretics"></a>
              <a href="/catalog/book/412345">The Heretics</a><p>by Joe Abercrombie</p><p>Archive Date: Feb 3, 2027</p><p>Publication Date: May 4, 2027</p></div>
            <div class="title-row"><a href="/catalog/book/400001">Old One</a><p>by Somebody Else</p><span>Feedback Sent</span><p>Archive Date: Nov 1, 2026</p></div>
        """.trimIndent()
        val s = Arcs.parse(Arcs.Site.NETGALLEY, html)
        assertEquals(2, s.items.size)
        val h = s.items.first { it.id == "412345" }
        assertEquals("The Heretics", h.title)
        assertEquals("Joe Abercrombie", h.author)
        assertEquals("https://www.netgalley.com/catalog/book/412345", h.url)
        assertEquals(LocalDate.of(2027, 2, 3).toEpochDay(), h.archive)
        assertEquals(LocalDate.of(2027, 5, 4).toEpochDay(), h.pub)
        assertTrue(!h.feedback)
        assertTrue(s.items.first { it.id == "400001" }.feedback)
        assertEquals(72, s.ratio); assertEquals(18, s.approved); assertEquals(13, s.sent)
    }

    @Test fun bookSirensDue() {
        val html = """<li><a href="https://booksirens.com/book/XT9G8Y8/the-book">The Book</a> <span>Review due: 14 January 2027</span></li>"""
        val s = Arcs.parse(Arcs.Site.BOOKSIRENS, html)
        assertEquals(1, s.items.size)
        assertEquals(LocalDate.of(2027, 1, 14).toEpochDay(), s.items[0].due)
    }

    @Test fun shelfHistory() {
        // NetGalley's shelf as seen signed in, 25 Dec 2026.
        val parts = Arcs.parts(Arcs.Site.NETGALLEY, """<a href="/member/shelf/feedback_sent">Feedback Sent</a>""")
        assertEquals(listOf(
            "https://www.netgalley.com/member/shelf/read" to Arcs.Part.WAITING,
            "https://www.netgalley.com/member/shelf/feedback_sent" to Arcs.Part.SENT,
            "https://www.netgalley.com/member/shelf/inactive/no_feedback" to Arcs.Part.SET_ASIDE_ALL,
        ), parts)
        assertEquals("https://www.netgalley.com/member/shelf", Arcs.Site.NETGALLEY.shelf)
        val notActive = """<div><a href="/catalog/book/1">Pending One</a> <span>Pending</span></div>
            <div><a href="/catalog/book/2">Left Aside</a> <span>Will Not Give Feedback</span></div>"""
        val items = Arcs.inPart(Arcs.parse(Arcs.Site.NETGALLEY, notActive).items, Arcs.Part.SET_ASIDE, notActive)
        assertEquals(listOf("Left Aside"), items.map { it.title })
        assertTrue(items[0].past && items[0].dnf)
        val sent = Arcs.inPart(Arcs.parse(Arcs.Site.NETGALLEY, notActive).items, Arcs.Part.SENT, notActive)
        assertTrue(sent.all { it.past && it.feedback })
    }

    /** NetGalley's shelf table names its dates only in the header (25 Dec 2026). */
    @Test fun netGalleyTableDates() {
        val html = """<table><thead><tr><th>Title</th><th>Pub Date</th><th>Archive Date</th><th>Downloaded on</th><th></th></tr></thead>
            <tbody><tr><td><a href="/catalog/book/123456"><img src="https://x/c.jpg"></a><a href="/catalog/book/123456">A Test Book</a> Some Author</td>
            <td nowrap>Sep 1 2026</td><td nowrap>Dec 21 2026</td><td nowrap>Dec 18 2026</td><td nowrap><a href="/member/book/123456/review">Give Feedback</a></td></tr></tbody></table>"""
        val s = Arcs.parse(Arcs.Site.NETGALLEY, html)
        assertEquals(1, s.items.size)
        assertEquals("A Test Book", s.items[0].title)
        assertEquals(LocalDate.of(2026, 9, 1).toEpochDay(), s.items[0].pub)
        assertEquals(LocalDate.of(2026, 12, 21).toEpochDay(), s.items[0].archive)
        assertTrue(!s.items[0].feedback)
        val sent = """<table><tr><th>Title</th><th>Pub Date</th><th>Opinions on</th><th>Reviewed on</th><th>Social Sharing</th></tr>
            <tr><td><a href="/catalog/book/9">Sent One</a></td><td>Mar 16 2027</td><td>Aug 2 2026</td><td>Aug 2 2026</td><td></td></tr></table>"""
        val t = Arcs.parse(Arcs.Site.NETGALLEY, sent).items.single()
        assertEquals(LocalDate.of(2027, 3, 16).toEpochDay(), t.pub)
        assertTrue(t.feedback)
    }

    /** A NetGalley shelf row as it really is (25 Dec 2026): cover link with "book cover for …" alt, title link, format, author. */
    @Test fun netGalleyRowTitleAuthorFormat() {
        val html = """<table><thead><tr><th>Title</th><th>Pub Date</th><th>Archive Date</th><th>Downloaded on</th><th></th></tr></thead><tbody><tr>
            <td><div class="row"><div class="col-auto verify-title-image"><a href="/catalog/book/894565"><img alt="book cover for Death And The Taxman" src="https://covers.bksh.co/cover894565-micro.png"></a></div>
            <div class="col ps-0"><a href="/catalog/book/894565">Death And The Taxman</a><br><span class="gray fs-6"><i>Audiobook</i></span><br>David Hankins</div></div></td>
            <td nowrap>Sep 1 2026</td><td nowrap>Dec 21 2026</td><td nowrap>Dec 18 2026</td><td nowrap><a href="/member/book/894565/review">Give Feedback</a></td></tr></tbody></table>"""
        val it = Arcs.parse(Arcs.Site.NETGALLEY, html).items.single()
        assertEquals("Death And The Taxman", it.title)
        assertEquals("David Hankins", it.author)
        assertTrue(it.audio)
        assertEquals("https://covers.bksh.co/cover894565-large.png", it.cover)
        assertEquals(LocalDate.of(2026, 12, 21).toEpochDay(), it.archive)
    }
}
