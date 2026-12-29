package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.KoHighlightsClient
import io.github.prithirajn.readync.source.KoPosition
import io.github.prithirajn.readync.source.KoReadingPlaces
import io.github.prithirajn.readync.source.KoSidecar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** KOReader's exact place (XPointer) kept with each book, for placing its audiobook at the sentence. */
class KoReadingPlacesTest {
    private val id = "ba7eb910213feb3f998407ab50596ea3"
    private val xp = "/body/DocFragment[16]/body/p[24]/text().12"
    private val now = java.time.LocalDateTime.of(2026, 12, 15, 21, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()

    private fun sidecar(status: String = "reading") = """-- we can read Lua syntax here!
return {
    ["doc_pages"] = 500,
    ["last_xpointer"] = "$xp",
    ["partial_md5_checksum"] = "$id",
    ["percent_finished"] = 0.4215,
    ["summary"] = {
        ["status"] = "$status",
    },
}"""

    @Test fun theSidecarsLastPlaceIsRead() {
        val p = KoSidecar.position("/Books/Mistborn.sdr/metadata.epub.lua", sidecar(), now * 1000)!!
        assertEquals(0.4215, p.percentage, 1e-9)
        assertEquals(xp, p.xpointer)
        // A finished book keeps no place.
        val done = KoSidecar.position("/Books/Mistborn.sdr/metadata.epub.lua", sidecar("complete"), now * 1000)!!
        assertEquals(1.0, done.percentage, 1e-9)
        assertNull(done.xpointer)
    }

    @Test fun aPositionFileWithoutOneStillReads() {
        val p = KoHighlightsClient.parseProgress("/AnnotationSync/$id.progress.json", """{"Pixel 8": {"percentage": 0.36, "timestamp": "2026-12-15 20:30:00"}}""", now)!!
        assertNull(p.xpointer)
        val q = KoHighlightsClient.parseProgress("/AnnotationSync/$id.progress.json", """{"Pixel 8": {"percentage": 0.36, "timestamp": "2026-12-15 20:30:00", "xpointer": "$xp"}}""", now)!!
        assertEquals(xp, q.xpointer)
    }

    private fun snap(pct: Double, at: Long) = Snapshot(books = mapOf(id to Book(id, "Mistborn", "Brandon Sanderson", pct, ReadStatus.READING, at, origin = "koreader")))
    private fun pos(pct: Double, at: Long, x: String?) = KoPosition("/AnnotationSync/$id.progress.json", id, null, pct, at, "Pixel 8", xpointer = x)

    @Test fun aPlaceThatMovesTheBookOnIsHandedBack() {
        val m = KoHighlightSync.applyPositions(snap(0.30, now - 80_000), listOf(pos(0.4215, now - 600, xp)))
        assertEquals(1, m.moved)
        assertEquals(xp to 0.4215, m.places[id])
        assertEquals(id, m.placeFiles[id])
        // An older place moves nothing and gives no place.
        val old = KoHighlightSync.applyPositions(snap(0.50, now), listOf(pos(0.4215, now - 86_400, xp)))
        assertTrue(old.places.isEmpty())
        // Without an XPointer, as before.
        val plain = KoHighlightSync.applyPositions(snap(0.30, now - 80_000), listOf(pos(0.4215, now - 600, null)))
        assertEquals(1, plain.moved)
        assertTrue(plain.places.isEmpty())
    }

    @Test fun keptAcrossRestartsAndOnlyWhileTheBookIsStillThere() {
        val dir = Files.createTempDirectory("ko-places").toFile()
        try {
            KoReadingPlaces.dir = dir
            KoReadingPlaces.forget()
            KoReadingPlaces.remember(mapOf(id to (xp to 0.4215)), now, files = mapOf(id to id))
            KoReadingPlaces.forget()
            assertEquals(xp, KoReadingPlaces.of(id, 0.43)?.xpointer)
            assertEquals(id, KoReadingPlaces.of(id, 0.43)?.file)
            assertEquals(now, KoReadingPlaces.of(id, 0.43)?.at)
            // Read on elsewhere since (the book here is at 55%): not used.
            assertNull(KoReadingPlaces.of(id, 0.55))
            assertNull(KoReadingPlaces.of("another", 0.4215))
        } finally {
            KoReadingPlaces.dir = null
            KoReadingPlaces.forget()
            dir.deleteRecursively()
        }
    }
}
