package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Money
import io.github.prithirajn.readync.data.Regions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionTest {
    @Test fun amountsAsShopsWriteThem() {
        assertEquals(1299.0, BookPrices.amount("₹1,299")!!, 0.001)
        assertEquals(123456.0, BookPrices.amount("1,23,456")!!, 0.001)
        assertEquals(12.99, BookPrices.amount("$12.99")!!, 0.001)
        assertEquals(12.99, BookPrices.amount("12,99 €")!!, 0.001)
        assertEquals(1234.56, BookPrices.amount("1.234,56")!!, 0.001)
        assertEquals(1234.0, BookPrices.amount("1.234")!!, 0.001)
        assertEquals(450.0, BookPrices.amount("450.00")!!, 0.001)
        assertEquals(8.49, BookPrices.amount("£8.49")!!, 0.001)
    }

    @Test fun amazonLinksKnowTheirCountry() {
        assertEquals("GB", Regions.ofAmazon("https://www.amazon.co.uk/dp/1405989416")?.code)
        assertEquals("US", Regions.ofAmazon("https://www.amazon.com/dp/0593820241")?.code)
        assertEquals("IN", Regions.ofAmazon("https://amzn.in/d/08rx33Vp")?.code)
        assertEquals("DE", Regions.ofAmazon("https://amazon.de/dp/x")?.code)
        assertEquals(null, Regions.ofAmazon("https://amzn.to/abc"))
        assertEquals(null, Regions.ofAmazon("https://www.bookswagon.com/book/x"))
    }

    @Test fun moneyInItsOwnWay() {
        val inr = Money.format(123456.0, "INR")
        // Android groups lakhs (1,23,456); the JVM the tests run on may not.
        assertTrue(inr, inr.startsWith("₹") && (inr.contains("1,23,456") || inr.contains("123,456")) && !inr.contains(".00"))
        assertEquals("$12.99", Money.format(12.99, "USD"))
        assertEquals("$13", Money.format(13.0, "USD"))
        // Euros as they're written where you are (Germany here; Ireland would write €12.99).
        val was = Regions.current
        Regions.current = Regions.byCode("DE")!!
        val eur = try { Money.format(12.99, "EUR") } finally { Regions.current = was }
        assertTrue(eur, eur.contains("12,99") && eur.contains("€"))
        assertEquals("£8", Money.format(8.49, "GBP", whole = true))
    }

    @Test fun regionsHaveShops() {
        assertEquals(listOf("amazon", "bookswagon", "atlantic", "crossword", "champaca", "kitabay"), Regions.byCode("IN")!!.shops)
        assertEquals("www.amazon.co.uk", Regions.byCode("GB")!!.amazonHost)
        assertEquals("Amazon.co.uk", Regions.byCode("GB")!!.amazonName)
    }

    @Test fun jacketsFromTheIsbn() {
        assertEquals(listOf("https://cdn.waterstones.com/bookjackets/large/9781/4059/9781405989411.jpg"), BookPrices.jackets("waterstones", "9781405989411"))
        assertEquals(listOf(
            "https://cdn.waterstones.com/bookjackets/large/9780/5938/9780593820247.jpg",
            "https://covers.openlibrary.org/b/isbn/9780593820247-L.jpg?default=false",
        ), BookPrices.jackets("blackwells", "978-0-593-82024-7"))
        assertEquals(emptyList<String>(), BookPrices.jackets("blackwells", "0593820241"))
    }
}
