package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.PriceListing
import io.github.prithirajn.readync.data.PricePoint
import io.github.prithirajn.readync.data.PriceWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A book followed from a shop's page (Amazon's deluxe hardcover) is matched to that edition only. */
class PriceEditionTest {
    private fun l(url: String, format: String?, price: Double, edition: String? = null) =
        PriceListing("x", url, "Dungeon Crawler Carl", format, null, null, edition, price, true)

    @Test fun otherEditionsAreNotTaken() {
        val found = listOf(l("pb", "Paperback", 999.0), l("hc", "Hardcover", 1235.0))
        assertNull(BookPrices.pickAnchored(found, "Hardcover", 7169.0, "Deluxe edition"))
    }

    @Test fun theSameEditionIs() {
        val found = listOf(l("pb", "Paperback", 999.0), l("dx", "Hardcover", 4656.0, "Deluxe edition"))
        assertEquals("dx", BookPrices.pickAnchored(found, "Hardcover", 7169.0, "Deluxe edition")?.url)
    }

    @Test fun aPriceFarFromThePagesIsNot() {
        assertNull(BookPrices.pickAnchored(listOf(l("hc", "Hardcover", 1425.0)), "Hardcover", 7169.0, null))
        assertEquals("hc", BookPrices.pickAnchored(listOf(l("hc", "Hardcover", 5200.0)), "Hardcover", 7169.0, null)?.url)
    }

    @Test fun oneCopyPerShopIsShown() {
        val w = PriceWatch(document = "price:x", history = listOf(
            PricePoint("amazon", 5, 6075.0, inStock = true, url = "a", format = "Hardcover"),
            PricePoint("amazon", 5, 899.0, inStock = true, url = "b", format = "Paperback"),
            PricePoint("amazon", 5, 499.0, inStock = true, url = "k", format = "Kindle"),
        ))
        assertEquals(2, w.latest.size)
    }

    @Test fun theFollowedPagesLastReadStillAnchors() {
        val w = PriceWatch(document = "price:x", pinned = setOf("amazon"), history = listOf(
            PricePoint("amazon", 1, 6075.0, mrp = 7169.0, inStock = true, url = "a", format = "Hardcover"),
            PricePoint("champaca", 1, 999.0, inStock = true, url = "c"),
            PricePoint("bookswagon", 1, 4656.0, inStock = true, url = "b"),
        ))
        val a = BookPrices.anchorOf(w, emptyList())
        assertEquals("amazon", a?.store)
        assertEquals(true, BookPrices.outOfBand(w.history[1], a))
        assertEquals(false, BookPrices.outOfBand(w.history[2], a))
        // A library book with a chosen page (the wish list's) is anchored to it too; with none, it isn't.
        assertEquals("amazon", BookPrices.anchorOf(w.copy(document = "goodreads:1"), emptyList())?.store)
        assertNull(BookPrices.anchorOf(w.copy(document = "goodreads:1", pinned = emptySet()), emptyList()))
    }
}
