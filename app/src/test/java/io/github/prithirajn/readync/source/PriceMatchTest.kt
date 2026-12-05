package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Book
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceMatchTest {
    private val book = Book("price:x", "SHAMAN KING Omnibus 5 (Vol. 13-15)", "Hiroyuki Takei", 0.0, null, 0)

    @Test fun omnibusWordedEitherWay() {
        assertTrue(BookPrices.matches(book, "SHAMAN KING Omnibus 5 (Vol. 13-15)"))
        assertTrue(BookPrices.matches(book, "Shaman King Omnibus 5 (Vol. 13-15) (Shaman King Omnibus)"))
        assertTrue(BookPrices.matches(book, "Shaman King Omnibus Vol. 5"))
        assertTrue(BookPrices.matches(book, "SHAMAN KING: Omnibus 5"))
    }

    @Test fun otherOmnibusIsNot() {
        assertFalse(BookPrices.matches(book, "SHAMAN KING Omnibus 6 (Vol. 16-18)"))
        assertFalse(BookPrices.matches(book, "Shaman King Omnibus Vol. 4"))
    }

    @Test fun plainVolumesStillStrict() {
        val v3 = Book("x", "One Piece, Vol. 3", null, 0.0, null, 0)
        assertTrue(BookPrices.matches(v3, "One Piece, Vol. 3: Don't Get Fooled Again"))
        assertFalse(BookPrices.matches(v3, "One Piece, Vol. 4"))
    }

    @Test fun wordsAreNotDropped() {
        val b = Book("x", "The Book Thief", null, 0.0, null, 0)
        assertFalse(BookPrices.matches(b, "The Thief"))
    }
}
