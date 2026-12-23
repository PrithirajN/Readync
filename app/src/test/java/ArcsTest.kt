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
        val shelf = """<nav><a href="/bookshelf/feedback-sent">Feedback Sent (104)</a> <a href="/bookshelf/not-active">Not Active</a> <a href="/bookshelf/give-feedback">Give Feedback</a></nav>"""
        val parts = Arcs.parts(Arcs.Site.NETGALLEY, shelf)
        assertEquals(listOf("https://www.netgalley.com/bookshelf/feedback-sent" to Arcs.Part.SENT, "https://www.netgalley.com/bookshelf/not-active" to Arcs.Part.SET_ASIDE), parts)
        val notActive = """<div><a href="/catalog/book/1">Pending One</a> <span>Pending</span></div>
            <div><a href="/catalog/book/2">Left Aside</a> <span>Will Not Give Feedback</span></div>"""
        val items = Arcs.inPart(Arcs.parse(Arcs.Site.NETGALLEY, notActive).items, Arcs.Part.SET_ASIDE, notActive)
        assertEquals(listOf("Left Aside"), items.map { it.title })
        assertTrue(items[0].past && items[0].dnf)
        val sent = Arcs.inPart(Arcs.parse(Arcs.Site.NETGALLEY, notActive).items, Arcs.Part.SENT, notActive)
        assertTrue(sent.all { it.past && it.feedback })
    }
}
