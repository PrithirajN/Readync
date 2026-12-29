package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** What goes to Embertale is what its KOReader plugin sends. */
class EmbertaleTest {
    @Test fun aBookAsThePluginSendsIt() {
        val b = Book(document = "abc", title = "Monsters", author = "Barry Windsor-Smith", percentage = 0.06, status = ReadStatus.READING, timestamp = 0, pageCount = 365)
        EmbertaleTracker.bookOf = { if (it == "abc") b else null }
        val s = Session("""{"token":"k","syncUrl":"https://embertale.app/x","bind.abc":"r1"}""")
        val d = EmbertaleTracker.document(s, Link("embertale", "abc", "abc"), 6)
        assertEquals("abc", d.getString("documentKey"))
        assertEquals(600, d.getInt("progressBasisPoints"))
        assertEquals(365, d.getInt("totalPages")); assertEquals(22, d.getInt("currentPage"))
        assertEquals("reading", d.getString("status"))
        assertEquals("r1", d.getString("readInstanceId"))
        val done = EmbertaleTracker.document(s, Link("embertale", "abc", "abc"), 100, ReadStatus.FINISHED, 4.4)
        assertEquals("complete", done.getString("status")); assertEquals(4, done.getInt("rating"))
        assertEquals("abandoned", EmbertaleTracker.koStatus(ReadStatus.PAUSED))
        assertEquals(null, EmbertaleTracker.koStatus(ReadStatus.DNF))
        val none = EmbertaleTracker.document(Session("""{"bind.abc":""}"""), Link("embertale", "abc", "abc"), 6)
        assertFalse(none.has("readInstanceId"))
    }

    @Test fun aDayAsPageSamples() {
        val e = EmbertaleTracker.events("abc", "2026-12-13", 1_000L, 600, 30, 10, 365)
        assertEquals(10, e.size)
        assertEquals("readync:abc:2026-12-13:21", e[0].getString("sourceEventId"))
        assertEquals(60, e[0].getInt("durationSeconds"))
        assertEquals(1_060L, e[1].getLong("startedAt"))
        assertEquals(30, e.last().getInt("page"))
    }

    @Test fun theShelfFromItsExport() {
        // Embertale's own export, as it came on 14 Dec (a throwaway account).
        val csv = """Title,Author,ISBN,Pages,Genre,Format,Status,Rating,Progress,Started,Started Evidence,Finished,Finished Evidence,Date Added,Review,Finished Precision,Started Precision
Dungeon Crawler Carl,Matt Dinniman,9780593820247,465,Fantasy,Book,started,,140/465,2026-12-14,observed,,,2026-12-14,,day,day
Piranesi,Susanna Clarke,9781635575637,272,Fantasy,Book,dnf,,0/272,,,,,2026-12-14,,day,day
Red Rising,Pierce Brown,9780345539786,442,Science Fiction,Book,unread,,0/442,,,,,2026-12-14,,day,day
The Way of Kings,Brandon Sanderson,9780765326355,1008,Fantasy,Book,finished,3.5,1008/1008,,,2026-12-14,observed,2026-12-14,"Test review, from Readync check.",day,day"""
        val books = EmbertaleTracker.parseExport(csv).associateBy { it.title }
        assertEquals(4, books.size)
        val dcc = books.getValue("Dungeon Crawler Carl")
        assertEquals(ReadStatus.READING, dcc.status); assertEquals(140.0 / 465, dcc.fraction!!, 1e-9); assertEquals(465, dcc.pageCount)
        assertEquals("isbn:9780593820247", dcc.id)
        assertEquals(ReadStatus.DNF, books.getValue("Piranesi").status)
        assertEquals(ReadStatus.TO_READ, books.getValue("Red Rising").status)
        val wok = books.getValue("The Way of Kings")
        assertEquals(ReadStatus.FINISHED, wok.status); assertEquals(3.5, wok.rating!!, 1e-9)
        assertEquals("Test review, from Readync check.", wok.review)
        assertEquals(java.time.LocalDate.parse("2026-12-14").atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond(), wok.finishedAt)
    }
}
