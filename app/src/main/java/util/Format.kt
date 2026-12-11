package io.github.prithirajn.readync.util

import java.util.Locale

/** Small text formats used all over the app, in one place. */
object Format {
    /** Indian English: "1,29,900" grouping for rupees and counts. */
    val INDIA: Locale = Locale.forLanguageTag("en-IN")

    /** 1st, 2nd, 3rd, 4th, 11th, 21st… */
    fun ordinal(n: Int): String = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    /** "₹1,299" in India, "$13", "£9": a whole amount in [currency] (the country you're in, unless said). */
    fun wholeRupees(v: Double, currency: String = io.github.prithirajn.readync.data.Regions.current.currency): String =
        io.github.prithirajn.readync.data.Money.format(v, currency, whole = true)

    /** A count with Indian grouping: "1,24,000". */
    fun count(n: Number): String = java.text.NumberFormat.getIntegerInstance(INDIA).format(n)
}
