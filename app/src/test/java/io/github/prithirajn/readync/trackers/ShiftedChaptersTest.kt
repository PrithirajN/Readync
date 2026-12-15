package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.source.EpubText
import org.junit.Assert.assertEquals
import org.junit.Test

class ShiftedChaptersTest {
    // The book: front matter (4.5%, not narrated), then Chapter 1–24 of different lengths.
    private val lengths = java.util.Random(7).let { r -> List(24) { 0.5 + r.nextDouble() } }
    private val scale = 0.955 / lengths.sum()
    private val starts = lengths.runningFold(0.045) { a, l -> a + l * scale }
    private val headings = (1..24).map { EpubText.Heading("Chapter $it", it + 2, starts[it - 1]) }
    private val total = 13_362_000L
    private val intro = 60_000L
    private fun audioTracks(name: (Int) -> String): List<Anchors.Track> {
        var at = intro
        return lengths.mapIndexed { i, l ->
            val dur = (l * scale / 0.955 * (total - intro)).toLong()
            Anchors.Track(name(i + 1), at, dur).also { at += dur }
        }
    }

    @Test fun anAudiobookNumberedOneAheadIsMatchedChapterForChapter() {
        // Its "Chapter 001" is an opening; "Chapter 002" is the book's Chapter 1 (This Is How You Lose the Time War, 15 Dec).
        val tracks = Anchors.Tracks(listOf(Anchors.Track("Chapter 001", 0, intro)) + audioTracks { "Chapter %03d".format(it + 1) }, total, null)
        val pairs = Anchors.matchChapters(tracks, headings)!!
        // Its "Chapter 008" (track 7) is the book's Chapter 7.
        assertEquals(headings[6].share, pairs.first { it.track == 7 }.text, 1e-9)
    }

    @Test fun numbersThatAgreeStayAsTheyAre() {
        val tracks = Anchors.Tracks(listOf(Anchors.Track("Opening Credits", 0, intro)) + audioTracks { "Chapter %03d".format(it) }, total, null)
        val pairs = Anchors.matchChapters(tracks, headings)!!
        assertEquals(headings[6].share, pairs.first { it.track == 7 }.text, 1e-9)
    }
}
