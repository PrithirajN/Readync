package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.KoHighlightsClient
import io.github.prithirajn.readync.source.MoonReaderClient
import org.junit.Assert.assertEquals
import org.junit.Test

/** 29 Dec, a report: "Kristina Forest-The Unrequited Love Department.epub" was added beside the BookOrbit book. */
class KoTightNamesTest {
    private val now = java.time.LocalDateTime.of(2026, 12, 28, 21, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
    private fun at(name: String, pct: Double) = KoHighlightsClient.parseProgress("/Books/$name.epub.progress.json",
        """{"Boox": {"percentage": $pct, "timestamp": "2026-12-28 20:30:00", "page": 50}}""", now)!!

    @Test fun aBookOrbitBookIsNotAddedAgain() {
        val b = Book("bookorbit:1284", "The Unrequited Love Department", "Kristina Forest", 0.09, ReadStatus.READING, now - 9000, origin = "bookorbit")
        val m = KoHighlightSync.applyPositions(Snapshot(books = mapOf(b.document to b)), listOf(at("Kristina Forest-The Unrequited Love Department", 0.17)))
        assertEquals(0, m.added); assertEquals(1, m.moved)
        assertEquals(0.17, m.snapshot.books.values.single().percentage, 1e-9)
    }

    @Test fun aNewOneGetsItsTitleAndAuthor() {
        val b = KoHighlightSync.applyPositions(Snapshot(), listOf(at("Amy J. Elliott-Soulless Hart", 0.06))).snapshot.books.values.single()
        assertEquals("Soulless Hart", b.title); assertEquals("Amy J. Elliott", b.author)
    }

    @Test fun titlesWithAHyphenStayWhole() {
        for (t in listOf("Nineteen Eighty-Four", "Catch-22", "Spider-Man No More", "My Ex-Best Friend's Wedding", "Slaughterhouse-Five", "The Twenty-One Balloons",
            "Station Twenty-One Stories", "Death Valley-Girl", "The Half-Blood Prince Returns", "Dungeon Crawler Carl"))
            assertEquals(t, listOf(t to null), MoonReaderClient.guesses("$t.epub"))
        assertEquals("Frank Herbert" to "Dune", MoonReaderClient.guesses("Frank Herbert - Dune.epub").first())
    }
}
