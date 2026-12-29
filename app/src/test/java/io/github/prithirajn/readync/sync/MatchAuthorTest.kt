package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.trackers.RemoteBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A match is taken on its own only when the title and at least one author agree (14 Dec: Seekquel's wrong Monsters). */
class MatchAuthorTest {
    @Test fun oneOfSeveralAuthorsIsEnough() {
        assertEquals(true, Matcher.authorsAgree("Brian K. Vaughan & Fiona Staples", "Fiona Staples"))
        assertEquals(true, Matcher.authorsAgree("Neil Gaiman, Terry Pratchett", "Pratchett, Terry"))
        assertEquals(true, Matcher.authorsAgree("Barry Windsor-Smith", "Barry Windsor Smith"))
        assertEquals(true, Matcher.authorsAgree("J.K. Rowling", "Joanne Rowling"))
        assertEquals(true, Matcher.authorsAgree("Matt Dinniman", "Dinniman, Matt"))
        assertEquals(true, Matcher.authorsAgree("Alan Moore, Dave Gibbons (Illustrator)", "Dave Gibbons"))
        assertEquals(false, Matcher.authorsAgree("Barry Windsor-Smith", "Ken Niimura"))
        assertEquals(false, Matcher.authorsAgree("Stephen King", "Stephen Graham Jones"))
        assertNull(Matcher.authorsAgree(null, "Ken Niimura"))
    }

    @Test fun titleAloneIsNotAMatch() {
        val other = RemoteBook("1", "Monsters", "Ken Niimura")
        val right = RemoteBook("2", "Monsters", "Barry Windsor-Smith")
        assertFalse(Matcher.decide("Monsters", null, listOf(other)).accepted)
        assertFalse(Matcher.decide("Monsters", "Barry Windsor-Smith", listOf(other)).accepted)
        val d = Matcher.decide("MONSTERS (2021)", "Barry Windsor-Smith", listOf(other, right))
        assertTrue(d.accepted); assertEquals("2", d.best?.id)
        assertFalse(Matcher.decide("Monsters", "Barry Windsor-Smith", listOf(RemoteBook("3", "Monsters", null))).accepted)
    }

    @Test fun anIsbnHitNeedsNoAuthor() {
        assertTrue(Matcher.decide("Monsters", null, listOf(RemoteBook("1", "Monsters", null)), needAuthor = false).accepted)
    }
}
