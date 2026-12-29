package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.trackers.RemoteBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spelled-out volumes, and things that aren't the book itself. */
class StricterMatchTest {
    @Test fun spelledVolumesAreTheSame() {
        assertEquals("2", Matcher.volume("Mistborn: Volume II"))
        assertEquals("1", Matcher.volume("The Expanse Book One"))
        assertEquals("2", Matcher.volume("Fullmetal Alchemist, 2"))
        assertEquals(null, Matcher.volume("The Book I Wish I'd Read"))
        assertFalse(Matcher.differentVolumes("Mistborn: Volume II", "Mistborn, Vol. 2"))
        assertTrue(Matcher.differentVolumes("Book Two of the Saga", "Saga, Book 3"))
    }

    @Test fun boxSetsGuidesAndAdaptationsAreNotTheBook() {
        val want = "The Way of Kings"
        fun rb(t: String) = RemoteBook(id = t, title = t, author = "Brandon Sanderson")
        assertEquals(0.0, Matcher.score(want, "Brandon Sanderson", rb("The Way of Kings Box Set"), ), 0.0)
        assertEquals(0.0, Matcher.score(want, "Brandon Sanderson", rb("Summary of The Way of Kings"), ), 0.0)
        assertEquals(0.0, Matcher.score(want, "Brandon Sanderson", rb("The Way of Kings (Full-Cast Audio Drama)"), ), 0.0)
        assertTrue(Matcher.score(want, "Brandon Sanderson", rb("The Way of Kings")) > 0.9)
        // A box set you have is matched to the box set.
        assertTrue(Matcher.score("Stormlight Archive Box Set", "Brandon Sanderson", rb("The Stormlight Archive Box Set")) > 0.6)
        val d = Matcher.decide(want, "Brandon Sanderson", listOf(rb("The Way of Kings Study Guide"), rb("The Way of Kings")))
        assertEquals("The Way of Kings", d.best?.title)
        assertTrue(d.accepted)
    }
}
