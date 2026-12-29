package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.EpubText
import org.junit.Assert.assertEquals
import org.junit.Test

class DayChapterTest {
    @Test fun chaptersByTheirOwnNumbersFrontMatterHasNone() {
        val h = listOf(
            EpubText.Heading("Cover", 0, 0.0), EpubText.Heading("Praise", 1, 0.006), EpubText.Heading("Contents", 2, 0.02),
        ) + (1..24).map { EpubText.Heading("Chapter $it", it + 2, 0.045 + (it - 1) * 0.039) }
        val starts = ReadingTime.chapterStarts(h)
        assertEquals(24, starts.size)
        // A place a little into the book's Chapter 7.
        val x = 0.045 + 6 * 0.039 + 0.01
        assertEquals(7, starts.last { it.first <= x }.second)
        // In the front matter: before chapter 1, none.
        assertEquals(null, starts.lastOrNull { it.first <= 0.01 }?.second)
    }

    @Test fun unnumberedChaptersCountInOrder() {
        val h = listOf(EpubText.Heading("Strand", 1, 0.0), EpubText.Heading("Red's Letter", 2, 0.1), EpubText.Heading("Blue's Reply", 3, 0.2))
        assertEquals(listOf(1, 2, 3), ReadingTime.chapterStarts(h).map { it.second })
    }

    @Test fun aChapterChangesWhatWasSent() {
        val d = ReadingTime.Day("2026-12-15", 2700, emptyMap(), bp = 200)
        val sent = ReadingTime.encode(mapOf(d.date to d))
        assertEquals(1, ReadingTime.changed(mapOf(d.date to d.copy(chapter = 7)), sent).size)
    }

    @Test fun romanChaptersAfterFrontMatter() {
        val h = listOf("Cover", "Title Page", "Copyright", "Dedication", "Contents", "I. Hunter", "II. Apprentice", "III. Captor", "IV. Untethered", "Acknowledgments")
            .mapIndexed { i, t -> EpubText.Heading(t, i, i / 10.0) }
        val starts = ReadingTime.chapterStarts(h)
        assertEquals(listOf(1, 2, 3, 4), starts.map { it.second })
        assertEquals(3, starts.last { it.first <= 0.75 }.second)
    }

    @Test fun unnumberedSkipsFrontMatter() {
        val h = listOf("Cover", "Copyright", "Strand", "Red's Letter").mapIndexed { i, t -> EpubText.Heading(t, i, i / 4.0) }
        assertEquals(listOf(1, 2), ReadingTime.chapterStarts(h).map { it.second })
    }
}
