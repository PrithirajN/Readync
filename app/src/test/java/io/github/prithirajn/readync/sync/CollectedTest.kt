package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.MihonBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whole books in Mihon (13 Dec: Monsters, a graphic novel, was counted as issue #1 of six). */
class CollectedTest {
    private fun ch(name: String, n: Double?, lastPage: Int = 0, read: Boolean = false) =
        MihonBackup.Chapter("u:$name", name, n, read, lastPage, if (lastPage > 0 || read) 1_700_000_000L else null)

    private fun series(title: String, vararg cs: MihonBackup.Chapter) =
        MihonBackup.Series(1, "/s", title, null, null, true, cs.toList(), emptyList())

    @Test fun aGraphicNovelIsOneBook() {
        val s = series("Monsters (2021)", ch("Full", 1.0, lastPage = 8))
        assertTrue(Collected.detect(s))
        val b = Collected.of(s).single()
        assertEquals(9, b.progress.page)
        assertEquals("Monsters", Collected.title(s.title, b, single = true))
    }

    @Test fun tradesAreBooksWithTheirVolumeNumbers() {
        val s = series("Saga", ch("TPB 1", 1.0, read = true), ch("TPB 2", 2.0, lastPage = 40), ch("Vol. 3", 3.0))
        assertTrue(Collected.detect(s))
        val books = Collected.of(s)
        assertEquals(listOf("1", "2"), books.map { it.label })
        assertEquals(1.0, books[0].progress.percent, 1e-9)
        assertEquals(41, books[1].progress.page)
        assertEquals("Saga, Vol. 2", Collected.title(s.title, books[1], single = false))
    }

    @Test fun issuesAndChaptersStayParts() {
        assertFalse(Collected.detect(series("Saga", ch("Saga #1", 1.0, read = true), ch("Saga #2", 2.0, lastPage = 5))))
        assertFalse(Collected.detect(series("Berserk", ch("Vol.1 Ch.1", 1.0, read = true), ch("Vol.1 Ch.2", 2.0))))
        // One issue out so far, a normal length: still an issue.
        assertFalse(Collected.detect(series("New Comic", ch("New Comic #1", 1.0, lastPage = 10))))
        // ...unless it's far longer than an issue could be.
        assertTrue(Collected.detect(series("Long One", ch("Long One #1", 1.0, lastPage = 120))))
        assertTrue(Collected.detect(series("Some Manga", ch("Oneshot", 1.0, lastPage = 3))))
    }

    @Test fun namesAreRead() {
        assertTrue(Collected.isWholeName("Volume 4"))
        assertTrue(Collected.isWholeName("Omnibus"))
        assertFalse(Collected.isWholeName("Vol.2 Chapter 10"))
        assertEquals("4", Collected.volumeIn("Volume 4"))
        assertNull(Collected.volumeIn("Full"))
    }

    @Test fun yourChoiceWins() {
        val s = series("Monsters (2021)", ch("Full", 1.0, lastPage = 8))
        assertEquals(Collected.PARTS, Collected.formOf(mapOf(Collected.formKey(s.key) to Collected.PARTS), s))
        assertEquals(Collected.WHOLE, Collected.formOf(emptyMap(), s))
    }

    @Test fun shoutedNamesInTitleCase() {
        org.junit.Assert.assertEquals("Monsters", MangaSources.seriesTitleOf("MONSTERS (2021)"))
        org.junit.Assert.assertEquals("The Walking Dead", MangaSources.unshout("THE WALKING DEAD"))
        org.junit.Assert.assertEquals("Saga of the Swamp Thing", MangaSources.unshout("SAGA OF THE SWAMP THING"))
        org.junit.Assert.assertEquals("X-Men: Grand Design", MangaSources.unshout("X-Men: Grand Design"))
        org.junit.Assert.assertTrue(MangaSources.looksRaw("MONSTERS (2021)"))
        org.junit.Assert.assertTrue(MangaSources.looksRaw("Monsters (2021)"))
        org.junit.Assert.assertFalse(MangaSources.looksRaw("Monsters"))
    }
}
