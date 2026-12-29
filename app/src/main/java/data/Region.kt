package io.github.prithirajn.readync.data

import java.util.Currency
import java.util.Locale

/**
 * Where you buy books (11 Dec): which Amazon, which other bookshops, and what money prices are in.
 * Readync started in India (Amazon.in and Indian shops, rupees); a reader anywhere else picks their
 * country once (it starts as the phone's own), and Deals, the price checks, Kindle and the money
 * shown follow it. Kept on the phone only, in the snapshot's extras ("region"); the only places it
 * reaches are that country's shops, when they're read for a price.
 */
data class Region(
    val code: String,
    val name: String,
    /** ISO 4217: "INR", "USD", "GBP"… */
    val currency: String,
    /** "www.amazon.in", "www.amazon.co.uk"… */
    val amazonHost: String,
    /** Kindle's notebook and library site: "read.amazon.in", "read.amazon.co.uk"… */
    val kindleHost: String,
    /** How money is written there: "en-IN" groups 1,29,900; "de-DE" writes 12,99 €. */
    val locale: Locale,
    /** The bookshops read for a price there, besides any page you paste (ids in BookPrices). */
    val shops: List<String>,
) {
    val amazonName: String get() = "Amazon." + amazonHost.removePrefix("www.amazon.")
    val symbol: String get() = runCatching { Currency.getInstance(currency).getSymbol(locale) }.getOrDefault(currency)
}

object Regions {
    const val KEY = "region"

    // Blackwell's prices in pounds, dollars or euros only, so it's listed where that's the money.
    private fun r(code: String, name: String, cur: String, tld: String, lang: String, shops: List<String> = if (cur in setOf("USD", "GBP", "EUR")) listOf("amazon", "blackwells") else listOf("amazon")) =
        Region(code, name, cur, "www.amazon.$tld", "read.amazon.$tld", Locale.forLanguageTag("$lang-$code"), shops)

    /** Readync's first shops, as they've always been. */
    val INDIA = r("IN", "India", "INR", "in", "en", listOf("amazon", "bookswagon", "atlantic", "crossword", "champaca", "kitabay"))

    val all: List<Region> = listOf(
        INDIA,
        r("US", "United States", "USD", "com", "en"),
        r("GB", "United Kingdom", "GBP", "co.uk", "en", listOf("amazon", "waterstones", "blackwells")),
        r("CA", "Canada", "CAD", "ca", "en"),
        r("AU", "Australia", "AUD", "com.au", "en"),
        r("DE", "Germany", "EUR", "de", "de"),
        r("FR", "France", "EUR", "fr", "fr"),
        r("ES", "Spain", "EUR", "es", "es"),
        r("IT", "Italy", "EUR", "it", "it"),
        r("NL", "Netherlands", "EUR", "nl", "nl"),
        r("JP", "Japan", "JPY", "co.jp", "ja"),
        r("SG", "Singapore", "SGD", "sg", "en"),
        r("AE", "United Arab Emirates", "AED", "ae", "en"),
        r("BR", "Brazil", "BRL", "com.br", "pt"),
        r("MX", "Mexico", "MXN", "com.mx", "es"),
    )

    fun byCode(code: String?): Region? = code?.uppercase()?.let { c -> all.firstOrNull { it.code == c } }

    /**
     * Where the phone is, from its SIM or mobile network (set by the app at start; no permission, and
     * it never leaves the phone). Many phones in India are set to US English, so the language's
     * country alone would send an Indian reader to Amazon.com (seen on the vivo, 11 Dec).
     */
    @Volatile var phoneCountry: String? = null

    /** The phone's own country (SIM or network, else its language's), when Readync has shops for it; else the United States. */
    fun fromPhone(locale: Locale = Locale.getDefault()): Region = byCode(phoneCountry) ?: byCode(locale.country) ?: byCode("US")!!

    /**
     * The one you chose; before you chose, India for anyone already tracking prices (every price
     * tracked before countries came was India's), else the phone's country.
     */
    fun of(s: Snapshot): Region = byCode(s.extras[KEY]) ?: (if (s.priceWatch.isNotEmpty()) INDIA else fromPhone())

    /** The region of an Amazon address ("www.amazon.co.uk/dp/…", "amzn.in/d/…"), if it's one of these. */
    fun ofAmazon(url: String): Region? {
        val h = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
        if (h == "amzn.in") return INDIA
        if (h == "amzn.eu" || h == "amzn.to" || h == "amzn.asia") return null
        val tld = h.removePrefix("amazon.").takeIf { h.startsWith("amazon.") } ?: return null
        return all.firstOrNull { it.amazonHost == "www.amazon.$tld" && it.code != "IE" }
    }

    /** The region in effect now, for code that formats money without a snapshot at hand. Kept by the store. */
    @Volatile var current: Region = INDIA
}

/**
 * Money as it's written where it's priced: "₹1,299" in India, "$12.99", "£8.49", "12,99 €". Whole
 * amounts lose their decimals ("$13", not "$13.00"); rupees and yen are always whole.
 */
object Money {
    fun format(v: Double, currency: String = Regions.current.currency, whole: Boolean = false): String {
        val region = Regions.all.firstOrNull { it.currency == currency && it.code == Regions.current.code }
            ?: Regions.all.firstOrNull { it.currency == currency } ?: Regions.current
        val nf = java.text.NumberFormat.getCurrencyInstance(region.locale)
        runCatching { nf.currency = Currency.getInstance(currency) }
        val noCents = whole || currency == "INR" || currency == "JPY" || Math.abs(v - Math.rint(v)) < 0.005
        nf.minimumFractionDigits = if (noCents) 0 else 2
        nf.maximumFractionDigits = if (noCents) 0 else 2
        // A Locale's own symbol for its money ("₹", "$", "£", "€"); "US$" and the like only abroad.
        return nf.format(if (noCents) Math.rint(v) else v).replace("US$", "$").replace("CA$", "CA$").replace("A$", "A$")
    }

    /** A typical book price there, for a field's hint: "299" (₹), "15" ($, £, €), "2000" (¥). */
    fun example(currency: String = Regions.current.currency): String = when (currency) {
        "INR" -> "299"; "JPY" -> "2000"; "AED" -> "60"; "BRL", "MXN" -> "80"; else -> "15"
    }

    /**
     * How a country's money is named in a list: its symbol, with the code beside a dollar that isn't
     * the US one ("$ CAD") so Canada, Australia and Singapore aren't mistaken for US prices.
     */
    fun label(currency: String): String = symbol(currency).let { s -> if (s == "$" && currency != "USD") "$ $currency" else s }

    /** The symbol alone, for a field's label: "Your price (₹)". */
    fun symbol(currency: String = Regions.current.currency): String =
        (Regions.all.firstOrNull { it.currency == currency } ?: Regions.current).let { r ->
            runCatching { Currency.getInstance(currency).getSymbol(r.locale) }.getOrDefault(currency)
        }
}
