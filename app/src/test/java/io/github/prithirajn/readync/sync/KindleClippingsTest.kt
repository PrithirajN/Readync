package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** A Kindle's "My Clippings.txt", as Kindles write it in several languages. */
class KindleClippingsTest {
    private val utc = ZoneId.of("UTC")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(utc).toEpochSecond()
    private fun file(vararg b: String) = "\uFEFF" + b.joinToString("") { it.trimIndent().replace("\n", "\r\n") + "\r\n==========\r\n" }

    @Test fun highlightsNotesAndBookmarks() {
        val f = file(
            """
            The Glass Monsoon (Tides Book 2) (Sen, Tara)
            - Your Highlight on page 12 | Location 170-172 | Added on Sunday, January 4, 2015 10:11:02 PM

            Rain keeps no diary.
            """,
            """
            The Glass Monsoon (Tides Book 2) (Sen, Tara)
            - Your Note on page 12 | Location 172 | Added on Sunday, January 4, 2015 10:12:00 PM

            the whole book in a line
            """,
            """
            The Glass Monsoon (Tides Book 2) (Sen, Tara)
            - Your Bookmark on page 40 | Location 600 | Added on Monday, 5 January 2015 08:00:00


            """,
            """
            Salt Between Stars (Ines Varga;Noor Haddad)
            - Your Highlight at location 1230-34 | Added on Monday, 5 January 2015 08:01:00

            She counted
            """,
            """
            Salt Between Stars (Ines Varga;Noor Haddad)
            - Your Highlight at location 1230-36 | Added on Monday, 5 January 2015 08:01:20

            She counted the lamps twice.
            """,
            """
            Salt Between Stars (Ines Varga;Noor Haddad)
            - Your Highlight at location 1300-1302 | Added on Monday, 5 January 2015 08:03:20

             <You have reached the clipping limit for this item>
            """,
        )
        assertTrue(KindleClippings.looksLike(f))
        val (a, b) = KindleClippings.read(f, utc)
        assertEquals("The Glass Monsoon (Tides Book 2)", a.title); assertEquals("Tara Sen", a.author)
        val q = a.quotes.single()
        assertEquals("Rain keeps no diary.", q.text); assertEquals("the whole book in a line", q.note); assertEquals(12, q.page); assertEquals(at("2015-01-04T22:11:02"), q.createdAt)
        assertEquals("Ines Varga, Noor Haddad", b.author)
        // Made longer afterwards: once, as it was left. The copying-limit line isn't a highlight.
        assertEquals(listOf("She counted the lamps twice."), b.quotes.map { it.text })
    }

    @Test fun otherLanguages() {
        fun one(meta: String) = KindleClippings.read(file("Buch (Autor Name)\n$meta\n\nEin Satz."), utc).single().quotes.single()
        one("- Ihre Markierung auf Seite 12 | bei Position 170-172 | Hinzugefügt am Sonntag, 4. Januar 2015 22:11:02").let { assertEquals(12, it.page); assertEquals(at("2015-01-04T22:11:02"), it.createdAt) }
        one("- Votre surlignement sur la page 7 | emplacement 80-81 | Ajouté le mercredi 5 août 2020 07:05:09").let { assertEquals(7, it.page); assertEquals(at("2020-08-05T07:05:09"), it.createdAt) }
        one("- La subrayado en la página 9 | posición 100-101 | Añadido el jueves, 1 de octubre de 2020 9:05:09").let { assertEquals(9, it.page); assertEquals(at("2020-10-01T09:05:09"), it.createdAt) }
        one("- 您在第 28 页（位置 #100-101）的标注 | 添加于 2020年8月5日星期三 下午7:05:09").let { assertEquals(28, it.page); assertEquals(at("2020-08-05T19:05:09"), it.createdAt) }
        // A note in German stands by itself when nothing near it is marked; a date it can't read is left out.
        assertNull(one("- Ihre Notiz bei Position 5 | gestern").createdAt)
    }

    @Test fun anOrdinaryCsvIsntOne() = assertFalse(KindleClippings.looksLike("Title,Author\nDune,Frank Herbert\n"))

    @Test fun ontoTheBookOnceAndSentNowhere() {
        val f = file("Dune (Herbert, Frank)\n- Your Highlight on page 8 | Added on Monday, 5 January 2015 08:01:00\n\nFear is a page.")
        val s = Snapshot(books = mapOf("d" to Book("d", "Dune", "Frank Herbert", 0.5, ReadStatus.READING, 1)))
        val plan = HistoryImport.plan(s, HistoryImport.KINDLE, KindleClippings.read(f, utc))
        assertEquals(listOf("d"), plan.fills.map { it.document })
        val r = HistoryImport.apply(s, plan, false)
        assertEquals("Fear is a page.", r.snapshot.historyClips.single().text); assertEquals(8, r.snapshot.historyClips.single().page)
        assertTrue(r.snapshot.historyClips.single().id.startsWith("hist-clippings-")); assertTrue(r.snapshot.sentClippings.any { it.startsWith("goodreads|") })
        // The same file again adds nothing.
        assertEquals(1, HistoryImport.plan(r.snapshot, HistoryImport.KINDLE, KindleClippings.read(f, utc)).same)
    }

    /** What Readync writes as "My Clippings.txt" reads back as it was. */
    @Test fun readsReadyncsOwnFile() {
        val s = Snapshot(books = mapOf("d" to Book("d", "Dune", "Frank Herbert", 0.5, ReadStatus.READING, 1)),
            paperClips = listOf(io.github.prithirajn.readync.source.Clipping("x", "d", "Fear is a page.", "yes", null, 1_420_444_860, page = 8)))
        val q = KindleClippings.read(MoreExports.clippingsFile(s)).single().quotes.single()
        assertEquals("Fear is a page.", q.text); assertEquals("yes", q.note); assertEquals(1_420_444_860L, q.createdAt)
    }
}
