package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.PricePoint
import io.github.prithirajn.readync.data.PriceWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PriceDropTest {
    private fun p(store: String, at: Long, price: Double) = PricePoint(store, at, price, null, true, "Hardcover", null, null)

    @Test fun dropIsFromTheLowestAtTheStart() {
        // The shared page (Amazon ₹1,500) first, the other shops a minute later (Bookswagon ₹1,200).
        val start = listOf(p("amazon", 1000, 1500.0), p("bookswagon", 1060, 1200.0), p("atlantic", 1060, 1400.0))
        val w = PriceWatch("x", history = start)
        assertEquals(1200.0, w.start!!, 0.01)
        assertNull(w.drop) // nothing under ₹1,200 yet
        // A day later Atlantic is ₹900: 25% under ₹1,200 (not 40% under ₹1,500).
        val later = PriceWatch("x", history = start + listOf(p("amazon", 90000, 1500.0), p("bookswagon", 90000, 1200.0), p("atlantic", 90000, 900.0)))
        assertEquals(0.25, later.drop!!, 0.001)
    }

    @Test fun keptOnceSettled() {
        val h = listOf(p("amazon", 1000, 800.0))
        assertNull(PriceWatch.settledStart(h, 2000))
        assertEquals(800.0, PriceWatch.settledStart(h, 1000 + PriceWatch.START_WINDOW)!!, 0.01)
    }
}
