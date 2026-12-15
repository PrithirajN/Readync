package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.KoHighlightsClient
import io.github.prithirajn.readync.source.KoPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KoPlacesTest {
    private val id = "ba7eb910213feb3f998407ab50596ea3"
    private val now = java.time.LocalDateTime.of(2026, 12, 11, 21, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()

    @Test fun removedAndFutureDevicesAreLeftOut() {
        val json = """{
            "Pixel 8": {"percentage": 0.36, "timestamp": "2026-12-11 20:30:00", "page": 400},
            "Old Kobo": {"removed": true, "timestamp": "2026-12-11 20:59:00"},
            "Kindle": {"percentage": 0.30, "timestamp": "2027-03-01 10:00:00"}
        }"""
        val p = KoHighlightsClient.parseProgress("/AnnotationSync/$id.progress.json", json, now)!!
        assertEquals(0.36, p.percentage, 1e-9)
        assertEquals("Pixel 8", p.device)
        assertEquals(id, p.documentId)
        assertNull(KoHighlightsClient.parseProgress("/a/$id.progress.json", """{"x": {"removed": true, "timestamp": "2026-12-11 20:00:00"}}""", now))
    }

    private fun snap(pct: Double, at: Long) = Snapshot(books = mapOf(id to Book(id, "Wind and Truth", "Brandon Sanderson", pct, ReadStatus.READING, at, origin = "koreader")))

    private fun pos(pct: Double, at: Long) = KoPosition("/AnnotationSync/$id.progress.json", id, null, pct, at, "Pixel 8")

    @Test fun newerPlaceMoves() {
        val m = KoHighlightSync.applyPositions(snap(0.316, now - 80_000), listOf(pos(0.36, now - 1800)))
        assertEquals(1, m.moved)
        assertEquals(0.36, m.snapshot.books[id]!!.percentage, 1e-9)
    }

    @Test fun furtherOnWithAClockAFewHoursBehindMoves() {
        val m = KoHighlightSync.applyPositions(snap(0.316, now), listOf(pos(0.36, now - 3 * 3600)))
        assertEquals(1, m.moved)
    }

    @Test fun anOlderPlaceIsLeftAndSaysWhy() {
        val m = KoHighlightSync.applyPositions(snap(0.40, now), listOf(pos(0.36, now - 86_400)))
        assertEquals(0, m.moved)
        assertEquals(0.40, m.snapshot.books[id]!!.percentage, 1e-9)
        assertTrue(m.notes.single().startsWith("Wind and Truth: KOReader's place (36.0%"))
    }

    @Test fun aFileIsToldChangedBySizeOrTagNotOnlyItsDate() {
        val xml = """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>/dav/Koofr/AnnotationSync/Wind%20and%20Truth_%20The%20brand%20new%20epic%20Stormlight%20e%20international%20bestseller%20-%20Brandon%20Sanderson.epub.json</D:href>
            <D:propstat><D:prop><D:getlastmodified>Wed, 10 Dec 2026 16:41:50 GMT</D:getlastmodified><D:getcontentlength>41233</D:getcontentlength><D:getetag>"abc123"</D:getetag><D:resourcetype/></D:prop></D:propstat></D:response></D:multistatus>"""
        val e = io.github.prithirajn.readync.source.MoonReaderClient.parseListing(xml).single()
        assertTrue(e.path.endsWith("Brandon Sanderson.epub.json"))
        assertEquals("Wed, 10 Dec 2026 16:41:50 GMT|41233|abc123", e.stamp)
        val same = e.copy(size = 41500)
        assertTrue(same.stamp != e.stamp)
    }

    @Test fun theirWindAndTruthPlaceIsRead() {
        val json = """{"KindlePaperWhite3":{"pos":"/body/DocFragment[84]/body/p[11]/text().27","timestamp":"2026-12-11 21:18:03","page":1040,"percentage":0.36931818181818}}"""
        val p = KoHighlightsClient.parseProgress("/AnnotationSync/Wind and Truth_ The brand new epic Stormlight e international bestseller - Brandon Sanderson.epub.progress.json", json, now + 3600)!!
        assertEquals(0.369, p.percentage, 0.001)
        assertEquals("Wind and Truth_ The brand new epic Stormlight e international bestseller - Brandon Sanderson.epub", p.fileName)
        // Matched to the book by its file name's ID, as CrossPoint names it.
        val m = KoHighlightSync.applyPositions(snap(0.316, now - 80_000), listOf(p))
        assertEquals(1, m.moved)
        assertEquals(0.369, m.snapshot.books[id]!!.percentage, 0.001)
    }
}
