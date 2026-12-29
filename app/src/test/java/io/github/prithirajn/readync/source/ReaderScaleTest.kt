package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderScaleTest {
    // Front matter (cover, title, praise, contents) heavy with markup and light on words, then two chapters.
    private val s = EpubText.Scale(intArrayOf(200, 10_000, 10_000), longArrayOf(30_000, 40_000, 40_000))

    @Test fun charactersAsCrossPointsPercentage() {
        // The first chapter starts 1% into the text but 27% into the files.
        assertEquals(30_000.0 / 110_000, s.toReader(200.0 / 20_200), 1e-9)
        // Halfway through the second chapter.
        assertEquals((70_000.0 + 20_000) / 110_000, s.toReader((10_200.0 + 5_000) / 20_200), 1e-9)
    }

    @Test fun andBack() {
        for (x in listOf(0.0, 0.1, 0.33, 0.5, 0.9, 1.0)) assertEquals(x, s.toChars(s.toReader(x)), 1e-9)
    }
}
