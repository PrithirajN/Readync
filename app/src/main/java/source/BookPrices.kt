package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.PriceListing
import io.github.prithirajn.readync.data.PricePoint
import io.github.prithirajn.readync.data.PriceWatch
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.sync.Matcher
import org.json.JSONObject
import java.net.URLEncoder

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\\s+")
private val RX_2 = Regex("(?i)\\b(Anniversary|Special|Deluxe|Collector's|Limited|Illustrated|Signed|\\d+(?:st|nd|rd|th))\\s+ED\\b\\.?")
private val RX_3 = Regex("(?i)[\\s(\\[-]*\\b(PB|HB|HBK|PBK)\\b[)\\]]?\\s*$")
private val RX_4 = Regex("^\\d+(st|nd|rd|th)$")
private val RX_5 = Regex("^[ivxlc]+$")
private val RX_6 = Regex("(?<=['’-])(\\p{L})")
private val RX_7 = Regex("(?i)[(\\[]?\\s*\\b(\\d+(st|nd|rd|th)\\s+)?(anniversary|deluxe|special|collector['’]?s|limited|illustrated|signed|exclusive|gift|premium)(\\s+(hardcover\\s+)?edition)?\\b\\s*[)\\]]?")
private val RX_8 = Regex("(?i)\\b(hardcover|paperback|edition)\\b")
private val RX_9 = Regex("/products/([^/?#]+)")
private val RX_10 = Regex("""data-old-hires="(https[^"]+)"""")
private val RX_11 = Regex(""""hiRes":"(https[^"]+)"""")
private val RX_12 = Regex("""id="(?:landingImage|imgBlkFront)"[^>]*src="(https[^"]+)"""")
private val RX_13 = Regex("(?i)hard ?(cover|back)")
private val RX_14 = Regex("(?i)paper ?back|mass market")
private val RX_15 = Regex("""(?i)(?:print length|no\.? of pages|number of pages|pages)\s*(?:&rlm;|&lrm;|\u200f|\u200e|[:\s]|</?[a-z][^>]*>)*(\d{2,4})""")
private val RX_16 = Regex("""(?i)\b(\d{2,4})\s*pages\b""")
private val RX_17 = Regex("""(?is)Publisher\s*(?:&rlm;|&lrm;|\u200f|\u200e|[:\s])*</span>\s*<span[^>]*>\s*([^<(;]{2,80})""")
private val RX_18 = Regex("""(?is)Publisher\s*(?:&rlm;|&lrm;|[:\s]|</?[a-z][^>]*>){1,12}([A-Za-z][^<(;]{1,80})""")
private val RX_19 = Regex("""(?:&#8377;|&#x20b9;|₹)\s*(?:</span>)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
private val RX_20 = Regex("""(?is)<h1[^>]*product_title[^>]*>(.*?)</h1>""")
private val RX_21 = Regex("""(?is)<title>(.*?)</title>""")
private val RX_22 = Regex("<[^>]+>")
private val RX_23 = Regex("""(?is)<span[^>]*class="[^"]*\bprice\b[^"]*"[^>]*>(.*?)</span>\s*</span>""")
private val RX_24 = Regex("""(?is)<ins[^>]*>(.*?)</ins>""")
private val RX_25 = Regex("""(?is)<del[^>]*>(.*?)</del>""")
private val RX_26 = Regex("""(?is)\bby\s+(?:<[^>]+>\s*)*([^<(]{2,80}?)\s*(?:<[^>]+>\s*)*\(Author\)""")
private val RX_27 = Regex("""href="(https://boichitro\.in/product/[^"/?#]+/)"""")
private val RX_28 = Regex("(?i)Author\\(?s?\\)?\\s*:\\s*([^<\\n]{2,160})")
private val RX_29 = Regex("[^\\p{L}]+")
private val RX_30 = Regex("(?i)hard ?(cover|back)|paper ?back|mass market|board book")
private val RX_31 = Regex("(?i)\\b(hardcover|hardback|paperback)\\b")
private val RX_32 = Regex("(?i)pages?\\D{0,3}(\\d{2,4})")
private val RX_33 = Regex("/(\\d{13})")
private val RX_34 = Regex("[^a-z0-9]+")
private val RX_35 = Regex("""(?i)out\s+of\s+stock|currently\s+unavailable|not\s+available""")
private val RX_36 = Regex("""\\+u([0-9a-fA-F]{4})""")
private val RX_37 = Regex("""\\(.)""")
private val RX_38 = Regex("(?i)\\b(Paperback|Hardcover|Hardback|Board book|Mass Market)\\b")
private val RX_39 = Regex("""\\"iD_Product\\":""")
private val RX_40 = Regex("\\d{13}")
private val RX_41 = Regex("[a-z0-9-]+")
private val RX_42 = Regex("""images\.bookswagon\.com/productimages/(?:mainimages|images\d*)/([^"'\s?]+)""")
private val RX_43 = Regex("(?is)<(script|style)\\b.*?</\\1>")
private val RX_44 = Regex("""(?i)(?:alt|title)="([^"]{3,200})"""")
private val RX_45 = Regex("(?i)^\\s*(?:cover\\s+(?:image\\s+)?of|book\\s+cover\\s*(?:of|:)?)\\s+")
private val RX_46 = Regex("""(?is)<h1[^>]*product-title[^>]*>(.*?)</h1>""")
private val RX_47 = Regex("""(?is)<h1[^>]*>(.*?)</h1>""")
private val RX_48 = Regex("(?i)\\s+-\\s+books?wagon.*$")
private val RX_49 = Regex(""""price"\s*:\s*"?([\d,.]+)"?""")
private val RX_50 = Regex("""itemprop=["']price["'][^>]*content=["']([\d.,]+)""")
private val RX_51 = Regex("""(?is)(?:our\s*price|offer\s*price|lblOfferPrice|lblourprice|actualprice|sell(?:ing)?\s*price|price-?box|sellingprice)[^₹]{0,240}₹\s*([\d,]+(?:\.\d+)?)""")
private val RX_52 = Regex("[^a-z0-9 ]")
private val RX_53 = Regex("""(?i)\b(Paperback|Hardcover|Hardback|Board book|Mass Market)\b""")
private val RX_54 = Regex("""id="productTitle"[^>]*>\s*([^<]+)<""")
private val RX_55 = Regex("/(?:dp|gp/product|d)/([A-Z0-9]{10})")
private val RX_56 = Regex("""(?s)<div[^>]+data-asin="([A-Z0-9]{10})"[^>]*data-component-type="s-search-result"(.{0,1500})""")
// Amazon's money in any country: the symbol before ("₹1,299", "$12.99", "£8.49") or after ("12,99 €").
private const val CUR = """(?:₹|Rs\.?|US\$|CDN\$|CA\$|AU?\$|S\$|R\$|MX\$|\$|£|€|¥|￥|AED|EUR|USD|GBP)"""
private val RX_57 = Regex("""(?s)(?:Kindle Edition|Kindle Ausgabe|Format Kindle|Edición Kindle|Versione Kindle|Kindle editie|Kindle版|eBook Kindle).{0,600}?(?:$CUR\s*([\d][\d.,]*)|([\d][\d.,]*)\s*(?:&nbsp;|\u00a0)?$CUR)""")
private val RX_58 = Regex("""(?s)twister-plus-buying-options-price-data[^>]*>\s*(\{.*?\}|\[.*?\])\s*</""")
private val RX_59 = Regex(""""displayPrice"\s*:\s*"[^"\d]*([\d,]+(?:\.\d+)?)"[^}]*"buyingOptionType"\s*:\s*"NEW"""")
private val RX_60 = Regex(""""priceAmount"\s*:\s*([\d.]+)""")
private val RX_61 = Regex("""id="(?:attach-base-product-price|twister-plus-price-data-price)"[^>]*value="([\d.]+)"""")
private val RX_62 = Regex("""(?s)class="[^"]*(?:priceToPay|apexPriceToPay)[^"]*".{0,600}?a-offscreen">\s*(?:$CUR)?\s*([\d][\d.,]*)""")
private val RX_63 = Regex("""(?s)class="a-price-whole">\s*([\d.,]+)(?:<span class="a-price-decimal">[.,]?</span>)?\s*(?:</span>)?\s*(?:<span class="a-price-fraction">(\d+)</span>)?""")
private val RX_64 = Regex("""id="(?:price|newBuyBoxPrice|price_inside_buybox)"[^>]*>\s*(?:$CUR)?\s*([\d][\d.,]*)""")
// The printed price, by its name in each Amazon: M.R.P. (India), List Price (US), RRP (UK, Australia), UVP (Germany)…
private val RX_65 = Regex("""(?s)(?:M\.R\.P\.?|List Price|RRP|Print List Price|UVP|Prix conseillé|Precio recomendado|Prezzo consigliato|Adviesprijs|参考価格):?.{0,300}?a-offscreen">\s*(?:$CUR)?\s*([\d][\d.,]*)""")
private val RX_66 = Regex("""(?s)id="productSubtitle"[^>]*>\s*([A-Za-z ]+)""")
private val RX_67 = Regex("""(?s)Format:\s*(?:</[^>]+>\s*)*(?:<[^>]+>\s*)*([A-Za-z][A-Za-z ]{2,28})""")
private val RX_68 = Regex("""id="tmm-grid-swatch-([A-Z_]+)"[^>]*class="[^"]*\bselected""")
private val RX_69 = Regex("""class="[^"]*\bselected[^"]*"[^>]*id="tmm-grid-swatch-([A-Z_]+)"""")
private val RX_70 = Regex("""(?s)class="[^"]*swatchElement selected[^"]*".{0,400}?<span>\s*([A-Za-z][A-Za-z ]{2,28})\s*</span>""")
private val RX_71 = Regex(""""binding"\s*:\s*"([A-Za-z ]{3,28})"""")
private val RX_72 = Regex("""(?is)ISBN-13[^0-9]{0,40}(97[89][-\s]?[0-9][-0-9\s]{8,14})""")
private val RX_73 = Regex("""(?is)ISBN-10[^0-9]{0,40}([0-9]{9}[0-9Xx])""")
private val RX_74 = Regex("""(?is)(?:\bby\b|author)[^<]{0,30}<a[^>]*>([^<]{2,80})</a>""")
private val RX_75 = Regex("""id="title"[^>]*>\s*(?:<span[^>]*>)?\s*([^<]{3,})<""")
private val RX_76 = Regex("""(?is)<title>\s*(?:Amazon\.in\s*:\s*(?:Buy\s+)?)?([^<]+?)\s*(?:Book Online at.*|:\s*Amazon\.in.*)?</title>""")
private val RX_77 = Regex("""(?s)class="author[^"]*".{0,400}?<a[^>]*>([^<]{2,80})</a>""")
private val RX_78 = Regex("""id="(?:landingImage|imgBlkFront|ebooksImgBlkFront)"[^>]*src="(https[^"]+)"""")
private val RX_79 = Regex("^[0-9]{9}[0-9X]$")
private val RX_80 = Regex("(?is)<h1[^>]*>(.*?)</h1>")
private val RX_81 = Regex("""itemprop="price"[^>]*content="([0-9.,]+)"""")
private val RX_82 = Regex("(?i)out.?of.?stock|sold.?out|discontinued|unavailable")
private val RX_83 = Regex("(?i)\\b(paperback|hardcover|hardback|board book)\\b")
private val RX_84 = Regex("""(?is)<script[^>]*application/ld\+json[^>]*>(.*?)</script>""")
private val RX_85 = Regex("(?i)^buy\\s+")
private val RX_86 = Regex("(?i)\\s+(?:book\\s+)?online\\s+at\\s+.*$")
private val RX_87 = Regex("(?i)\\s*[|–—-]\\s*(?:buy|shop|order|online|flipkart|amazon|crossword|sapna|bookchor|best price).*$")
private val RX_88 = Regex("(?i)\\s*:\\s*buy\\b.*$")
private val RX_89 = Regex("(?i)\\s*\\((?:paperback|hardcover|hardback|english|board book)[^)]*\\)")
private val RX_90 = Regex("""name="ASIN"[^>]*value="([A-Z0-9]{10})"""")
private val RX_91 = Regex(""""asin"\s*:\s*"([A-Z0-9]{10})"""")
private val RX_92 = Regex("""<link rel="canonical" href="[^"]*/dp/([A-Z0-9]{10})""")
private val RX_93 = Regex("/(?:hz/)?wishlist/(?:ls/|genericItemsPage/)?([A-Z0-9]{10,16})")
private val RX_94 = Regex("""title="([^"]*)"""")
private val RX_95 = Regex("""href="([^"]+)"""")
private val RX_96 = Regex("/dp/([A-Z0-9]{10})")
private val RX_97 = Regex("""\(([^)]*)\)\s*$""")
private val RX_98 = Regex("(?i)paperback|hardcover|hardback|kindle|mass market|board book|audible|audiobook|library binding|flexibound")
private val RX_99 = Regex("""\._[A-Z0-9_,]+_\.""")
private val RX_ESD = Regex("""(?s)product-block--ESD.{0,800}?<p[^>]*>\s*([^<]{3,120}?)\s*</p>""")
private val RX_DAYS = Regex("""(\d+)\s*-\s*(\d+)\s*Days""", RegexOption.IGNORE_CASE)
private val RX_100 = Regex(""""showMoreUrl"\s*:\s*"([^"]+)"""")

/**
 * Book prices at the stores you buy from: Amazon.in, Bookswagon, Atlantic Books, Crossword, Champaca and
 * Kitabay (used copies), read the way a
 * browser sees them. A book is found by its ISBN where it has one (else its title and author), or at
 * the exact page you pointed it to, which always wins. Atlantic runs on Shopify, so its prices come
 * from the store's own product data; Amazon and Bookswagon are read from their pages, and a change
 * to those pages can stop a price being found until it's caught up with here.
 */
object BookPrices {
    data class Shop(val id: String, val name: String, val home: String)

    /** The Indian shops, as they've always been. */
    val shops get() = shopsIn(io.github.prithirajn.readync.data.Regions.INDIA)

    /** A country's shops: India's six, or that country's Amazon and the shops listed for it. */
    fun shopsIn(r: io.github.prithirajn.readync.data.Region): List<Shop> =
        if (r.code != "IN") listOf(Shop("amazon", r.amazonName, "https://" + r.amazonHost), waterstones, blackwells).filter { it.id in r.shops }
        else listOf(
        Shop("amazon", r.amazonName, "https://" + r.amazonHost),
        Shop("bookswagon", "Bookswagon", "https://www.bookswagon.com"),
        Shop("atlantic", "Atlantic Books", "https://atlanticbooks.com"),
        Shop("crossword", "Crossword", "https://www.crossword.in"),
        Shop("champaca", "Champaca", "https://champaca.in"),
        Shop("kitabay", "Kitabay", "https://kitabay.com"),
    )

    /** Bengali books' shop: asked only for a Bengali book (its title or author in Bengali script, or found there by ISBN) or one you've pointed at it. */
    val boichitro = Shop("boichitro", "Boichitro", "https://boichitro.in")

    /** Whether [book] is a Bengali book: its title or author written in Bengali script. */
    fun bengali(book: Book): Boolean = listOfNotNull(book.title, book.author).any { s -> s.any { it in '\u0980'..'\u09FF' } }

    /** Shops outside India, read by the book's ISBN (11 Dec). Blackwell's ships worldwide and prices in your money. */
    val waterstones = Shop("waterstones", "Waterstones", "https://www.waterstones.com")
    val blackwells = Shop("blackwells", "Blackwell's", "https://blackwells.co.uk")

    /**
     * The shops to ask for [book]: the country's (India: the six, and Boichitro for a Bengali book or
     * one already followed there; elsewhere that country's Amazon and the shops listed for it).
     */
    fun shopsFor(book: Book, watch: PriceWatch?): List<Shop> {
        val r = watch?.let { io.github.prithirajn.readync.data.Regions.byCode(it.region) } ?: region
        if (r.code != "IN") return shopsIn(r)
        val shops = shopsIn(r)
        return if (bengali(book) || watch?.links?.containsKey("boichitro") == true || watch?.history?.any { it.store == "boichitro" && it.price != null } == true ||
            (watch?.title?.let { t -> t.any { it in '\u0980'..'\u09FF' } } == true)) shops + boichitro else shops
    }

    /** The shops a new book is looked for at, by name: "Amazon.in, Bookswagon and Atlantic Books", "Amazon.co.uk, Waterstones and Blackwell's". */
    fun lookedAt(r: io.github.prithirajn.readync.data.Region = region): String {
        val names = if (r.code == "IN") listOf(r.amazonName, "Bookswagon", "Atlantic Books")
            else r.shops.mapNotNull { id -> if (id == "amazon") r.amazonName else shop(id)?.name }
        return if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    /** Examples of shops whose pages can be pasted, for the words on Deals. */
    fun pasteExamples(r: io.github.prithirajn.readync.data.Region = region): String =
        if (r.code == "IN") "${r.amazonName}, Flipkart, Bookswagon, Atlantic Books, Crossword…"
        else (listOf(r.amazonName) + r.shops.filter { it != "amazon" }.mapNotNull { shop(it)?.name }).joinToString(", ") + "…"

    /** A shop's name for one tracked book: its Amazon is its own country's ("Amazon.in" for one tracked in India). */
    fun shopName(id: String, w: PriceWatch?): String =
        if (id == "amazon") (w?.let { io.github.prithirajn.readync.data.Regions.byCode(it.region) } ?: region).amazonName else shop(id)?.name ?: id

    fun shop(id: String): Shop? = (if (id == "amazon") Shop("amazon", region.amazonName, "https://" + region.amazonHost) else shops.firstOrNull { it.id == id })
        ?: boichitro.takeIf { it.id == id }
        ?: waterstones.takeIf { it.id == id } ?: blackwells.takeIf { it.id == id }
        ?: id.takeIf { it.startsWith("site:") }?.removePrefix("site:")?.let { h -> Shop(id, siteName(h), "https://$h") }

    /** Other bookshops' own names, by address (any shop's page works; these are just named nicely). */
    private val SITE_NAMES = mapOf(
        "flipkart.com" to "Flipkart", "crossword.in" to "Crossword", "sapnaonline.com" to "Sapna Online",
        "bookchor.com" to "Bookchor", "notionpress.com" to "Notion Press", "harpercollins.co.in" to "HarperCollins India",
        "bookishsanta.com" to "Bookish Santa", "pothi.com" to "Pothi", "panmacmillan.co.in" to "Pan Macmillan India",
        "kitabay.com" to "Kitabay", "booksbywords.com" to "Books by Words", "blinkit.com" to "Blinkit",
        "ubuy.co.in" to "Ubuy (imported)",
    )

    /** Addresses that aren't shops (reading sites, social posts, link shorteners): never tracked as one. */
    private val NOT_SHOPS = setOf(
        "goodreads", "hardcover", "thestorygraph", "instagram", "instagr", "tiktok", "youtube", "youtu", "threads", "x", "twitter",
        "facebook", "fb", "google", "goo", "reddit", "fable", "openlibrary", "wikipedia", "royalroad", "archiveofourown", "t", "bit", "linktr", "pinterest", "pin",
    )

    /** An address's site, without www./m./dl. */
    fun host(url: String): String? = runCatching { java.net.URI(url.trim()).host }.getOrNull()?.lowercase()
        ?.removePrefix("www.")?.removePrefix("m.")?.removePrefix("dl.")?.ifBlank { null }

    /** A shop's name from its address: "Flipkart", else its main word ("shop.penguin.co.in" -> "Penguin"). */
    fun siteName(host: String): String = SITE_NAMES.entries.firstOrNull { host == it.key || host.endsWith("." + it.key) }?.value
        ?: host.split('.').firstOrNull { it !in setOf("www", "m", "shop", "store", "books", "in", "co", "com") }?.replaceFirstChar { it.uppercase() } ?: host

    /**
     * Which shop a pasted address is: one of the three followed closely, else "site:<address>" for any
     * other bookshop's book page (its price read from the page itself). Null for what isn't a shop's page.
     */
    fun trackable(url: String): String? {
        shopOf(url)?.let { return it }
        val u = url.trim()
        if (!u.startsWith("http")) return null
        val h = host(u) ?: return null
        if (h.split('.').dropLast(1).any { it in NOT_SHOPS }) return null
        // A page of the shop, not its front page.
        if (runCatching { java.net.URI(u).path }.getOrNull().orEmpty().trim('/').isEmpty()) return null
        return "site:$h"
    }

    /** A browser for shops that turn plain requests away (set by the app). */
    @Volatile var browser: ((String) -> String?)? = null

    /** The country being priced in (the watch's own, during its check). */
    private val regionNow = ThreadLocal<io.github.prithirajn.readync.data.Region>()
    private val region: io.github.prithirajn.readync.data.Region get() = regionNow.get() ?: io.github.prithirajn.readync.data.Regions.current
    /** That country's Amazon: "https://www.amazon.co.uk" + [path]. */
    private fun amz(path: String) = "https://" + region.amazonHost + path

    /** Runs [block] priced in [r] (a wish list or a pasted page from another country's Amazon). */
    fun <T> inRegion(r: io.github.prithirajn.readync.data.Region?, block: () -> T): T {
        val was = regionNow.get()
        if (r != null) regionNow.set(r)
        try { return block() } finally { if (was == null) regionNow.remove() else regionNow.set(was) }
    }

    /** The same unseen browser, waiting until the page shows what's wanted (results a shop's script fills in). */
    @Volatile var browserUntil: ((String, Regex?) -> String?)? = null

    /** Which store a pasted address belongs to. */
    fun shopOf(url: String): String? {
        val u = url.lowercase()
        return when {
            Regions_isAmazon(u) -> "amazon"
            "waterstones.com" in u -> "waterstones"
            "blackwells.co.uk" in u -> "blackwells"
            "bookswagon.com" in u -> "bookswagon"
            "atlanticbooks.com" in u -> "atlantic"
            "crossword.in" in u -> "crossword"
            "champaca.in" in u -> "champaca"
            "kitabay.com" in u -> "kitabay"
            "boichitro.in" in u -> "boichitro"
            else -> null
        }
    }

    private fun Regions_isAmazon(u: String) = Regex("""(^|[/.])amazon\.(in|com|co\.uk|ca|com\.au|de|fr|es|it|nl|co\.jp|sg|ae|com\.br|com\.mx)(/|$)""").containsMatchIn(u) ||
        "amzn.in" in u || "amzn.to" in u || "amzn.eu" in u || "amzn.asia" in u

    class PriceException(message: String) : Exception(message)

    private fun get(url: String): String = fetch(url).body

    /**
     * Amazon shows a visitor abroad its prices converted to their money (Amazon.co.uk opened in India
     * read "INR 665.10" for a £6.29 book, 11 Dec); its own money is asked for, as its currency setting does.
     */
    private fun amazonMoney(url: String): Map<String, String> =
        if (Regions_isAmazon(url.lowercase())) mapOf("Cookie" to "i18n-prefs=${region.currency}") else emptyMap()

    private fun fetch(url: String): io.github.prithirajn.readync.net.HttpResponse {
        val r = Http.request("GET", url, mapOf(
            "Accept" to "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8",
            "Accept-Language" to "${region.locale.toLanguageTag()},en;q=0.9",
        ) + amazonMoney(url), timeoutMs = 20_000)
        if (r.code == 503 || r.body.contains("api-services-support@amazon.com") || r.body.contains("Type the characters you see")) {
            throw PriceException("the store asked to check this isn't a robot; tried again later")
        }
        if (!r.ok) throw PriceException("HTTP ${r.code}")
        return r
    }

    private fun money(s: String?): Double? = amount(s)

    /**
     * An amount as shops write it anywhere: "1,299" and "1,23,456" (commas between thousands),
     * "12.99", "12,99" and "1.234,56" (a comma before the cents, as in Europe). The last separator
     * with one or two digits after it is the decimal point; any other is a thousands mark.
     */
    internal fun amount(s: String?): Double? {
        val t = s?.replace(Regex("[^0-9.,]"), "")?.trim('.', ',')?.ifEmpty { null } ?: return null
        val last = maxOf(t.lastIndexOf('.'), t.lastIndexOf(','))
        val clean = if (last >= 0 && t.length - last - 1 in 1..2) t.substring(0, last).replace(Regex("[.,]"), "") + "." + t.substring(last + 1)
            else t.replace(Regex("[.,]"), "")
        return clean.toDoubleOrNull()?.takeIf { it > 0 }
    }

    private fun query(book: Book): String =
        book.isbn?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 }
            ?: listOfNotNull(book.displayTitle, book.author).joinToString(" ")

    private fun letters(s: String) = s.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }

    /** The book's ISBN-10 (from a 978 ISBN-13), which is a printed book's ASIN on Amazon, or null. */
    private fun isbn10(book: Book): String? {
        val d = book.isbn?.filter { it.isDigit() || it == 'X' || it == 'x' }?.uppercase() ?: return null
        if (d.length == 10) return d
        if (d.length != 13 || !d.startsWith("978")) return null
        val core = d.substring(3, 12)
        val sum = core.mapIndexed { i, ch -> (ch - '0') * (10 - i) }.sum()
        val check = (11 - sum % 11) % 11
        return core + if (check == 10) "X" else check.toString()
    }

    /** The book's ISBN as 13 digits (an ISBN-10 converted), or null. */
    private fun isbn13(book: Book): String? {
        val d = book.isbn?.filter { it.isDigit() || it == 'X' || it == 'x' } ?: return null
        if (d.length == 13) return d
        if (d.length != 10) return null
        val core = "978" + d.take(9)
        val sum = core.mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        return core + ((10 - sum % 10) % 10)
    }

    /**
     * Whether a store's [title] (and the [isbn] its page carries, when it does) is this book. The ISBN
     * decides when both are known; otherwise the titles must agree (the main title, without series or
     * subtitle, inside the store's), and a book number, where either has one, must be the same.
     */
    internal fun matches(book: Book, title: String?, isbn: String? = null): Boolean {
        val mine = isbn13(book)
        if (mine != null && isbn != null && isbn.length == 13) {
            if (isbn == mine) return true
            // A book followed from a store's page is that edition; a library book is any printing of it.
            if (strictEdition.get() == true) return false
            // Another ISBN is another printing at best: only the same title, word for word (once
            // asides and "&" are set aside), counts as this book then, never a title merely like it.
            if (title.isNullOrBlank()) return false
            // ("…10th Anniversary Edition" and the like left out: another printing of the same book.)
            fun plain(t: String) = letters(Matcher.baseTitle(withoutEdition(tidyShopTitle(t))))
            return plain(book.displayTitle) == plain(title) &&
                numbers(book.displayTitle).let { va -> numbers(title).let { vb -> va.isEmpty() || vb.isEmpty() || va.any { it in vb } } }
        }
        if (title.isNullOrBlank()) return false
        if (Matcher.sameBook(book.displayTitle, book.author, title, null)) return true
        val a = letters(Matcher.baseTitle(book.displayTitle)); val b = letters(Matcher.baseTitle(title))
        if (a.length < 4 || b.length < 4) return false
        // The store's title starts with the book's (so "El Portal de… / The Gate of…" isn't the English book).
        val full = letters(title)
        // "Omnibus 5" and "Omnibus Vol. 5" are worded alike once the volume words are left out.
        val a2 = letters(VOLWORD.replace(Matcher.baseTitle(book.displayTitle), "")); val b2 = letters(VOLWORD.replace(Matcher.baseTitle(title), ""))
        // The shop's title may be the book's cut short (a series or subtitle left off), but not to a
        // bare word of it: "Batman: Black Mirror" isn't "Batman by Scott Snyder and Greg Capullo
        // Omnibus Volume 1" because both start "Batman".
        fun cut(long: String, short: String) = long.startsWith(short) && short.length >= long.length * 0.6
        val same = b.startsWith(a) || cut(a, b) || full.startsWith(a) || (a2.length >= 4 && (b2.startsWith(a2) || cut(a2, b2)))
        val va = numbers(book.displayTitle); val vb = numbers(title)
        return same && (va.isEmpty() || vb.isEmpty() || va.any { it in vb })
    }

    private val VOLWORD = Regex("(?i)\\b(?:vol(?:ume)?|no)\\.?\\s*(?=\\d)")
    private val OMNIBUS = Regex("(?i)\\b(?:omnibus|collection|box set)\\s*(?:vol(?:ume)?\\.?\\s*)?(\\d{1,3})\\b")
    private val RANGE = Regex("(?i)\\bvol(?:ume)?s?\\.?\\s*(\\d{1,4})\\s*[-–—]\\s*(\\d{1,4})\\b")

    /**
     * The numbers a title gives its book by, any of which may be how a shop words it: "SHAMAN KING
     * Omnibus 5 (Vol. 13-15)" is 5 (the omnibus) and 13, 14, 15 (the volumes it holds), so a shop's
     * "Shaman King Omnibus Vol. 5" is the same book, and "Omnibus 6 (Vol. 16-18)" isn't.
     */
    private fun numbers(title: String): Set<String> {
        val out = LinkedHashSet<String>()
        Matcher.volume(title)?.let { out += it }
        OMNIBUS.findAll(title).forEach { out += it.groupValues[1].trimStart('0').ifEmpty { "0" } }
        RANGE.findAll(title).forEach { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            if (b in a..a + 30) for (n in a..b) out += n.toString()
        }
        return out
    }

    /** [block] with any printing of the book counting, not only the edition followed. */
    private fun <T> loose(block: () -> T): T {
        val was = strictEdition.get()
        strictEdition.set(false)
        try { return block() } finally { strictEdition.set(was) }
    }

    /** Each store's listings found while looking for the book being checked (editions to choose from). */
    private val listings = ThreadLocal<MutableMap<String, List<PriceListing>>>()

    /** The listings the last [check] on this thread found, by store. */
    fun lastListings(): Map<String, List<PriceListing>> = listings.get().orEmpty()

    private val EDITION = Regex("(?i)\\b(deluxe|special|collector['’]?s|limited|anniversary|signed|illustrated|exclusive|sprayed[- ]edges?|gift|premium)\\b(?:\\s+(?:hardcover\\s+)?edition)?")

    private val SMALL = setOf("a", "an", "and", "as", "at", "but", "by", "for", "in", "of", "on", "or", "the", "to", "with", "from", "into")

    /**
     * A shop's shouting, shortened title made readable: "LEVIATHAN WAKES 10TH ANNIV ED" becomes
     * "Leviathan Wakes 10th Anniversary Edition". Titles already in normal case keep their case.
     */
    fun tidyShopTitle(raw: String): String {
        var t = raw.trim().replace(RX_1, " ")
        val letters = t.filter { it.isLetter() }
        val shouting = letters.length >= 6 && letters.count { it.isUpperCase() } >= letters.length * 0.8
        // Shop shorthand spelled out.
        val words = mapOf(
            "anniv" to "Anniversary", "annv" to "Anniversary", "edn" to "Edition", "spl" to "Special", "spcl" to "Special",
            "ltd" to "Limited", "coll" to "Collector's", "collectors" to "Collector's", "illus" to "Illustrated", "dlx" to "Deluxe",
        )
        t = t.split(' ').joinToString(" ") { w ->
            val bare = w.trim('(', ')', ',', '.').lowercase()
            words[bare]?.let { w.replace(Regex("(?i)" + Regex.escape(bare)), it) } ?: w
        }
        // "ED" after an edition word (or at the very end after one): "Edition".
        t = t.replace(RX_2, "$1 Edition")
        // "(PB)", "HB", "Paperback" tags off the end.
        t = t.replace(RX_3, "").trim()
        if (!shouting) return t
        return t.split(' ').mapIndexed { i, w ->
            val lower = w.lowercase()
            when {
                RX_4.matches(lower) -> lower
                RX_5.matches(lower) && lower.length <= 4 && i > 0 -> w.uppercase()
                i > 0 && lower in SMALL -> lower
                else -> lower.replaceFirstChar { it.uppercase() }.replace(RX_6) { m -> m.value.uppercase() }.replace("'S", "'s").replace("’S", "’s")
            }
        }.joinToString(" ")
    }

    /** A title without its edition words, for searching ("Leviathan Wakes 10th Anniversary Edition" -> "Leviathan Wakes"). */
    fun withoutEdition(title: String): String =
        title.replace(RX_7, " ")
            .replace(RX_8, " ")
            .replace(RX_1, " ").trim().trimEnd(':', '-', '–', ',').trim()
            .ifBlank { title }

    /**
     * A tracked book's missing pieces (a shop's shouty title, no cover, no author) filled in from
     * Google Books: by its ISBN when known (then the ISBN is this edition's), else by its title. Blocking.
     */
    fun fillIn(w: PriceWatch): PriceWatch {
        val title = w.title ?: return w
        val tidy = tidyShopTitle(title)
        val needs = w.cover == null || w.author == null || tidy != title
        if (!needs) return w
        val q = w.isbn?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 }?.let { "isbn:$it" }
            ?: ("intitle:" + withoutEdition(tidy) + (w.author?.let { " inauthor:$it" } ?: ""))
        val v = runCatching {
            JSONObject(get("https://www.googleapis.com/books/v1/volumes?maxResults=3&printType=books&q=" + URLEncoder.encode(q, "UTF-8")))
                .optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optJSONObject("volumeInfo") } }
                ?.firstOrNull { v -> q.startsWith("isbn:") || letters(Matcher.baseTitle(v.optString("title"))) == letters(Matcher.baseTitle(withoutEdition(tidy))) }
        }.getOrNull()
        val name = v?.optString("title")?.ifBlank { null }
        // The edition the shop page is for stays in the name ("Leviathan Wakes (10th Anniversary Edition)").
        val edition = Regex("(?i)\\b(\\d+(?:st|nd|rd|th)\\s+)?(anniversary|deluxe|special|collector's|limited|illustrated|signed)\\s+edition\\b").find(tidy)?.value
        val shown = when {
            name == null -> tidy
            edition != null && !name.contains(edition, true) -> "$name ($edition)"
            else -> name
        }
        val author = w.author ?: v?.optJSONArray("authors")?.optString(0)?.ifBlank { null }
        // Google Books often has no picture for a new book: then Open Library's, then the picture on
        // the store pages it's followed at (the stores always show one).
        val cover = w.cover
            ?: v?.optJSONObject("imageLinks")?.let { it.optString("thumbnail").ifBlank { it.optString("smallThumbnail") } }
                ?.ifBlank { null }?.replace("http://", "https://")?.replace("&edge=curl", "")
            ?: runCatching { OpenLibrary.cover(withoutEdition(tidy), author) }.getOrNull()
            ?: storeCover(w)
        return w.copy(title = shown, author = author, cover = cover)
    }

    /** The book's picture on a store page it's followed at: Atlantic's product data, else Bookswagon's or Amazon's page. */
    private fun storeCover(w: PriceWatch): String? {
        fun abs(u: String?) = u?.trim()?.ifBlank { null }?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { it.startsWith("https://") }
        for ((id, base) in SHOPIFY) w.links[id]?.let { link ->
            RX_9.find(link)?.groupValues?.get(1)?.let { handle ->
                runCatching { abs(JSONObject(get("$base/products/$handle.js")).optString("featured_image")) }.getOrNull()?.let { return it }
            }
        }
        w.links["bookswagon"]?.let { link -> runCatching { abs(bwCover(meta(fetch(link).body, "og:image"))) }.getOrNull()?.let { return it } }
        w.links["amazon"]?.let { link ->
            runCatching {
                val html = get(link)
                abs(RX_10.find(html)?.groupValues?.get(1))
                    ?: abs(RX_11.find(html)?.groupValues?.get(1))
                    ?: abs(RX_12.find(html)?.groupValues?.get(1))
                    ?: abs(meta(html, "og:image"))
            }.getOrNull()?.let { return it }
        }
        return null
    }

    /**
     * The picture of exactly the edition followed: from the page you followed it from, else from a
     * shop's page at its ISBN (Bookswagon's addresses end in it). (store, picture) or null.
     */
    private fun exactCover(w: PriceWatch): Pair<String, String>? {
        fun abs(u: String?) = u?.trim()?.ifBlank { null }?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { it.startsWith("https://") }
        val isbn = w.isbn?.filter { it.isDigit() }?.takeIf { it.length == 13 }
        val anchor = anchorOf(w, emptyList())
        val bw = w.latest.firstOrNull { it.store == "bookswagon" && it.price != null && it.url != null }
        val bwSame = w.links["bookswagon"] != null && ((isbn != null && w.links["bookswagon"]!!.endsWith("/$isbn")) || (bw != null && anchor != null && !outOfBand(bw, anchor)))
        val order = w.pinned.toList() + listOfNotNull("bookswagon".takeIf { bwSame })
        for (id in order.distinct()) {
            val link = w.links[id] ?: continue
            val pic = when (id) {
                "bookswagon" -> runCatching { abs(bwCover(meta(fetch(link).body, "og:image"))) }.getOrNull()
                "amazon" -> runCatching {
                    val html = get(link)
                    abs(RX_10.find(html)?.groupValues?.get(1)) ?: abs(RX_11.find(html)?.groupValues?.get(1)) ?: abs(RX_12.find(html)?.groupValues?.get(1)) ?: abs(meta(html, "og:image"))
                }.getOrNull()
                in SHOPIFY.keys -> RX_9.find(link)?.groupValues?.get(1)?.let { h -> runCatching { abs(JSONObject(get("${SHOPIFY.getValue(id)}/products/$h.js")).optString("featured_image")) }.getOrNull() }
                // Both keep the jacket at an address made from the ISBN in the page's own address.
                "waterstones", "blackwells" -> jacket(id, Regex("""(97[89]\d{10})""").find(link)?.value)
                else -> null
            }
            if (pic != null) return id to pic
        }
        return null
    }

    /**
     * Where a jacket for an ISBN can be shown from, best first (11 Dec). Waterstones keeps it at
     * cdn.waterstones.com/bookjackets/large/9781/4059/9781405989411.jpg, open to anyone. Blackwell's
     * own (blackwells.co.uk/jacket/…) sit behind a browser check and answer the app 403, so a
     * Blackwell's book takes the same ISBN's jacket from Waterstones, else from Open Library.
     */
    internal fun jackets(shop: String, isbn: String?): List<String> {
        val i = isbn?.filter { it.isDigit() }?.takeIf { it.length == 13 } ?: return emptyList()
        val waterstones = "https://cdn.waterstones.com/bookjackets/large/${i.take(4)}/${i.substring(4, 8)}/$i.jpg"
        return when (shop) {
            "waterstones" -> listOf(waterstones)
            "blackwells" -> listOf(waterstones, "https://covers.openlibrary.org/b/isbn/$i-L.jpg?default=false")
            else -> emptyList()
        }
    }

    /** The first of [jackets] that really is a picture. Blocking. */
    private fun jacket(shop: String, isbn: String?): String? = jackets(shop, isbn).firstOrNull { u ->
        runCatching {
            val r = Http.request("GET", u, mapOf("Accept" to "image/*"), timeoutMs = 10_000)
            r.ok && r.header("Content-Type")?.startsWith("image/") == true
        }.getOrDefault(false)
    }

    /** A picture the app can load: not one at Blackwell's (403 to anything but a browser). */
    private fun showable(u: String?): String? = u?.takeUnless { it.contains("blackwells.co.uk") }

    /** "Deluxe edition", "Special edition"… when the title says so. */
    fun editionOf(title: String?): String? = title?.let { EDITION.find(it)?.groupValues?.get(1) }
        ?.replace('-', ' ')?.replace('’', '\'')?.lowercase()?.replaceFirstChar { it.uppercase() }?.let { if (it.endsWith("edges")) it else "$it edition" }

    /** Hardcovers first, then paperbacks, then anything else. */
    private fun formatRank(format: String?): Int = when {
        format == null -> 2
        RX_13.containsMatchIn(format) -> 0
        RX_14.containsMatchIn(format) -> 1
        else -> 2
    }

    private fun pagesIn(text: String): Int? =
        RX_15.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: RX_16.find(text)?.groupValues?.get(1)?.toIntOrNull()

    private fun publisherIn(html: String): String? =
        RX_17.find(html)?.groupValues?.get(1)
            ?: RX_18.find(html)?.groupValues?.get(1)
                ?.let { it.trim() }?.takeIf { it.isNotBlank() }

    /**
     * What the stores already read this check found for the book (Atlantic is read last): the binding
     * it is there, its price, and the edition its title names. Used to tell the right one among a shop's
     * several listings, where the shop's title alone can't ("A Knight of the Seven Kingdoms" is the
     * paperback, the illustrated one and the collector's hardcover alike).
     */
    private data class Clue(val formatRank: Int?, val price: Double?, val edition: String?, val anchored: Boolean = false)
    private val clue = ThreadLocal<Clue?>()

    /** The stores whose page you followed the book from (or chose), for this check: the edition is theirs. */
    private val anchors = ThreadLocal<Set<String>>()
    /** The followed page's last good read, for when it can't be read this time (Amazon's robot page). */
    private val anchorBefore = ThreadLocal<PricePoint?>()

    /** The followed page's print price now, else its last one: what a book followed from a page is matched to. */
    internal fun anchorOf(w: PriceWatch, now: List<PricePoint>): PricePoint? {
        // Any page you chose counts, a library book's too (11 Dec: Dungeon Crawler Carl came in from the
        // Amazon wish list, keyed by the library book, so 4.84.2–4.84.3's anchor never applied to it).
        if (w.pinned.isEmpty()) return null
        fun ok(p: PricePoint) = p.store in w.pinned && p.price != null && p.format != "Kindle"
        return now.firstOrNull(::ok) ?: w.history.lastOrNull(::ok)
    }

    /** A print price far from the followed page's (40%–220% of its list price): another edition's. */
    internal fun outOfBand(p: PricePoint, anchor: PricePoint?): Boolean {
        val ref = anchor?.let { it.mrp ?: it.price } ?: return false
        val q = p.price ?: return false
        return p.store != anchor.store && p.format != "Kindle" && (q < ref * 0.4 || q > ref * 2.2)
    }

    private fun clueFrom(book: Book, so: List<PricePoint>): Clue {
        // Followed from a shop's page: that page is the edition (its binding, its list price, its
        // edition word), not what most shops happen to list (11 Dec: "Dungeon Crawler Carl" deluxe
        // hardcover from Amazon, ₹7,169, was matched to ₹999 and ₹1,235 paperbacks and hardcovers elsewhere).
        if (strictEdition.get() == true || anchoredEdition.get() == true) {
            val a = so.firstOrNull { it.store in anchors.get().orEmpty() && it.price != null && it.format != "Kindle" } ?: anchorBefore.get()
            if (a != null) return Clue(formatRank(a.format).takeIf { it < 2 }, a.mrp ?: a.price, (editionOf(book.displayTitle) ?: editionOf(a.title))?.lowercase(), anchored = true)
        }
        val print = so.filter { it.price != null && it.format != "Kindle" }
        val rank = print.mapNotNull { pp -> formatRank(pp.format).takeIf { it < 2 } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val prices = print.mapNotNull { it.price }.sorted()
        return Clue(rank, prices.getOrNull(prices.size / 2), editionOf(book.displayTitle)?.lowercase())
    }

    /**
     * For a book followed from a shop's page: whether [l] is plainly another edition than that page's:
     * another edition word (or one where the page has none), another binding, or a price far from
     * its (40%–220% of its list price; shops discount, but not a deluxe hardcover to a paperback's price).
     */
    private fun offEdition(l: PriceListing, c: Clue): Boolean {
        if (!c.anchored) return false
        // An edition word on the followed page must be on the listing too (one without isn't told apart by words alone).
        if (c.edition != null && l.edition?.lowercase() != c.edition) return true
        val r = c.formatRank; val mine = formatRank(l.format)
        if (r != null && mine < 2 && mine != r) return true
        val p = c.price; val q = l.price
        if (p != null && q != null && p > 0 && (q < p * 0.4 || q > p * 2.2)) return true
        return false
    }

    /** For tests: [pick] for a book followed from a page of [format] at [price] with [edition]. */
    internal fun pickAnchored(found: List<PriceListing>, format: String?, price: Double, edition: String?): PriceListing? {
        strictEdition.set(true); clue.set(Clue(formatRank(format).takeIf { it < 2 }, price, edition?.lowercase(), anchored = true))
        return try { pick("test", found) } finally { strictEdition.remove(); clue.remove() }
    }

    /** How well [l] fits the [clue]: lower is better (the same edition, then binding, then price nearest). */
    private fun fit(l: PriceListing, c: Clue?): Triple<Int, Int, Double> {
        if (c == null) return Triple(0, formatRank(l.format), 0.0)
        val ed = when { c.edition == null -> 0; l.edition?.lowercase() == c.edition -> 0; l.edition == null -> 1; else -> 2 }
        val fmt = c.formatRank?.let { r -> val mine = formatRank(l.format); if (mine == r) 0 else if (mine == 2) 1 else 2 } ?: formatRank(l.format)
        val far = if (c.price != null && l.price != null && l.price > 0) kotlin.math.abs(kotlin.math.ln(l.price / c.price)) else 1.0
        return Triple(ed, fmt, far)
    }

    /**
     * The listing to follow among [found]: the one that fits what the other stores found (its edition,
     * then its binding, then the nearest price); without those, hardcovers before paperbacks, otherwise
     * the store's own order.
     */
    private fun pick(store: String, found: List<PriceListing>): PriceListing? {
        if (found.isEmpty()) return null
        listings.get()?.put(store, found)
        val c = clue.get()
        // One the shop can sell you comes before one it can't, unless you're following one exact edition.
        val strict = strictEdition.get() == true
        // Followed from a shop's page: only that edition, or nothing (the shop's editions stay to choose from).
        val pool = if (c?.anchored == true) found.filter { !offEdition(it, c) } else found
        if (pool.isEmpty()) return null
        return pool.withIndex().minWith(
            compareBy<IndexedValue<PriceListing>>({ if (!strict && it.value.inStock == false) 1 else 0 }, { fit(it.value, c).first }, { fit(it.value, c).second }, { fit(it.value, c).third }, { it.index })
        ).value
    }

    /** Whether the book being checked is one exact edition (it was added from a store's page). */
    private val strictEdition = ThreadLocal<Boolean>()

    /**
     * Whether a page you chose (or followed it from) sets the edition for the other shops. A library
     * book with a chosen page is anchored to it too, but isn't [strictEdition]: its own ISBN is
     * whichever printing the library has, so another ISBN isn't ruled out by that.
     */
    private val anchoredEdition = ThreadLocal<Boolean>()

    /** What to search a store for: the ISBN, then the title (without its subtitle) and the author's surname. */
    private fun queries(book: Book, titleOnly: Boolean = false): List<String> {
        val surname = book.author?.split(",", "&", " and ")?.firstOrNull()?.trim()?.split(" ")?.lastOrNull()
        val title = tidyShopTitle(book.displayTitle).substringBefore(":").substringBefore(" (").trim().ifEmpty { book.displayTitle }
        // Atlantic's search wants every word in the product's title: with the author's name added it
        // finds only the listings that happen to carry it (the paperback, not "…Collector's Edition").
        if (titleOnly) return listOfNotNull(
            book.isbn?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 },
            title, withoutEdition(title), listOfNotNull(title, surname).joinToString(" "),
        ).distinct()
        return listOfNotNull(
            book.isbn?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 },
            listOfNotNull(title, surname).joinToString(" "),
            // Without "10th Anniversary Edition" and the like, which shops word differently.
            listOfNotNull(withoutEdition(title), surname).joinToString(" "),
        ).distinct()
    }

    /** Every store's price for [book] now (one point per store, and Kindle beside print on Amazon). Stores that fail are left out. */
    fun check(book: Book, watch: PriceWatch, now: Long = System.currentTimeMillis() / 1000): Pair<List<PricePoint>, List<String>> =
        inRegion(io.github.prithirajn.readync.data.Regions.byCode(watch.region)) { checkHere(book, watch, now) }

    private fun checkHere(book: Book, watch: PriceWatch, now: Long): Pair<List<PricePoint>, List<String>> {
        val out = ArrayList<PricePoint>()
        val problems = ArrayList<String>()
        strictEdition.set(watch.document.startsWith("price:"))
        anchoredEdition.set(watch.pinned.isNotEmpty())
        anchors.set(watch.pinned)
        anchorBefore.set(anchorOf(watch, emptyList()))
        listings.set(HashMap())
        // The page you followed it from is read first, so the others are matched to its edition.
        for (s in shopsFor(book, watch).sortedBy { if (it.id in watch.pinned) 0 else 1 }) {
            try {
                // What the stores read so far found, to tell this store's right listing (see Clue).
                clue.set(clueFrom(book, out))
                out += when (s.id) {
                    "amazon" -> amazon(book, watch.links["amazon"], now, "amazon" in watch.pinned)
                    "bookswagon" -> bookswagon(book, watch.links["bookswagon"], now, "bookswagon" in watch.pinned)
                    "boichitro" -> boichitro(book, watch.links["boichitro"], now, "boichitro" in watch.pinned)
                    "waterstones", "blackwells" -> byIsbn(s.id, book, watch.links[s.id], now, s.id in watch.pinned)
                    else -> shopify(s.id, book, watch.links[s.id], now, s.id in watch.pinned)
                }
            } catch (e: Exception) {
                problems += "${s.name}: ${e.message ?: "couldn't read it"}"
            }
            Thread.sleep(400)
        }
        // Other shops (Flipkart, Crossword…): the pages you gave, read as they are.
        for ((id, link) in watch.links.filterKeys { it.startsWith("site:") }) {
            try {
                val p = sitePage(link)
                if (p.title == null && p.price == null) throw PriceException("couldn't read the page")
                out += PricePoint(id, now, p.price, null, p.inStock && p.price != null, p.format, link, p.title, note = siteNote(id))
            } catch (e: Exception) {
                problems += "${shop(id)?.name ?: id}: ${e.message ?: "couldn't read it"}"
            }
        }
        return out to problems
    }

    /** What a book sells for now, for filling in what you paid: the printed (list) price, and the cheapest in stock where. */
    data class Quote(val mrp: Double?, val mrpAt: String?, val now: Double?, val nowAt: String?)

    /**
     * A quick look at the shops for one edition, without tracking it: its list price (MRP) and the
     * cheapest in-stock price, print only, in [format] when the shops say. Null when none answered.
     */
    fun quote(title: String, author: String?, isbn: String?, format: String?): Quote? {
        val doc = "quote:" + (isbn ?: title)
        val book = Book(doc, title, author, 0.0, null, 0L, isbn = isbn)
        val (points, _) = check(book, PriceWatch(doc))
        val print = points.filter { p -> p.price != null && p.format?.contains("kindle", ignoreCase = true) != true }
        val same = print.filter { p -> format == null || p.format == null || p.format.contains(format, ignoreCase = true) }.ifEmpty { print }
        if (same.isEmpty()) return null
        val withMrp = same.filter { it.mrp != null }.maxByOrNull { it.mrp!! }
        val cheapest = same.filter { it.inStock }.minByOrNull { it.price!! }
        return Quote(withMrp?.mrp, withMrp?.let { shop(it.store)?.name }, cheapest?.price, cheapest?.let { shop(it.store)?.name })
    }

    // ---- Boichitro (Bengali books; WooCommerce) ----

    /** What a Boichitro product page says: its title in parts ("English || Author || বাংলা || লেখক"), price, MRP, stock, binding, ISBN, cover. */
    internal data class BcPage(val url: String, val title: String, val parts: List<String>, val author: String?, val price: Double?, val mrp: Double?,
        val inStock: Boolean, val binding: String?, val isbn: String?, val cover: String?, val publisher: String?)

    /** An amount after Woo's currency symbol ("<span class=…currencySymbol>&#8377;</span>450"), or after "₹". */
    private fun bcAmount(s: String): Double? =
        RX_19.find(s)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()

    internal fun bcRead(url: String, html: String): BcPage? {
        val raw = meta(html, "og:title")
            ?: RX_20.find(html)?.groupValues?.get(1)
            ?: RX_21.find(html)?.groupValues?.get(1)
            ?: return null
        val title = unescape(raw.replace(RX_22, "")).substringBefore(" – Boichitro").substringBefore(" - Boichitro").trim()
        if (title.isBlank()) return null
        val parts = title.split("||").map { it.trim() }.filter { it.isNotEmpty() }
        // Price: WooCommerce's own words for a sale ("Original price was: ₹600. Current price is: ₹450."), else the first amount in the price block.
        // Only the product itself (not the related books under it, which have prices and stock too).
        val main = html.substringAfter("product_title", html).let { m -> listOf("class=\"related", "class=\"upsells", "class=\"up-sells", "Related products").map { k -> m.indexOf(k) }.filter { it > 0 }.minOrNull()?.let { m.substring(0, it) } ?: m }
        val was = Regex("""(?is)Original price was:\s*(.{0,80}?)\.""").find(main)?.groupValues?.get(1)?.let(::bcAmount)
        val now = Regex("""(?is)Current price is:\s*(.{0,80}?)\.""").find(main)?.groupValues?.get(1)?.let(::bcAmount)
        val block = Regex("""(?is)<p[^>]*class="[^"]*\bprice\b[^"]*"[^>]*>(.*?)</p>""").find(main)?.groupValues?.get(1)
            ?: RX_23.find(main)?.groupValues?.get(1)
        val price = now ?: block?.let { b -> RX_24.find(b)?.groupValues?.get(1)?.let(::bcAmount) ?: bcAmount(b) }
        val mrp = was ?: block?.let { b -> RX_25.find(b)?.groupValues?.get(1)?.let(::bcAmount) }
        val out = Regex("""(?i)class="[^"]*\bstock\s+out-of-stock|Out of stock right now|>\s*Out of stock\s*<""").containsMatchIn(main)
        val preorder = Regex("""(?i)pre-?order""").containsMatchIn(main)
        fun attr(tax: String) = Regex("""(?is)href="[^"]*/$tax/[^"]+"[^>]*>([^<]{1,120})</a>""").find(html)?.groupValues?.get(1)?.let(::unescape)
        val author = attr("authorname") ?: RX_26.find(html)?.groupValues?.get(1)?.let(::unescape)
            ?: parts.getOrNull(1)
        val isbn = Regex("""/isbn/([0-9Xx]{10,13})/""").find(html)?.groupValues?.get(1)
        return BcPage(url, title, parts, author, price, mrp, !out || preorder, attr("binding"), isbn, meta(html, "og:image"), attr("publisher"))
    }

    /** A page of Boichitro's, from the app's own request, else the unseen browser (the site turns some plain requests away). */
    private fun bcGet(url: String): String? =
        runCatching { get(url) }.getOrNull()?.takeIf { it.contains("boichitro", ignoreCase = true) && !it.contains("cf-challenge") }
            ?: browser?.invoke(url)

    /** The /product/ pages a Boichitro listing (an ISBN's page, a search) links to, each once. */
    private fun bcProducts(html: String): List<String> =
        RX_27.findAll(html).map { it.groupValues[1] }.distinct().toList()

    /** Whether a Boichitro page is [book]: its English or Bengali title, by the same author. */
    private fun bcIs(book: Book, p: BcPage): Boolean {
        val titles = listOfNotNull(p.parts.getOrNull(0), p.parts.getOrNull(2), p.title)
        val names = listOfNotNull(p.author, p.parts.getOrNull(1), p.parts.getOrNull(3)).joinToString(" ")
        return titles.any { matches(book, it, p.isbn) } && authorsAgree(book.author, names.ifBlank { null })
    }

    private fun bcListing(p: BcPage) = PriceListing("boichitro", p.url, p.parts.firstOrNull() ?: p.title, p.binding?.let(::formatName), p.publisher, null, editionOf(p.title), p.price, p.inStock)

    private fun formatName(b: String): String = when {
        b.contains("hard", true) -> "Hardcover"
        b.contains("paper", true) || b.contains("soft", true) -> "Paperback"
        else -> b.trim()
    }

    /**
     * Boichitro: the page you follow, else the book's ISBN page there (/isbn/<isbn>/), else a search by
     * title. Its titles carry English and Bengali (and the author's name both ways); either matches.
     */
    private fun boichitro(book: Book, link: String?, now: Long, pinned: Boolean = false): List<PricePoint> {
        fun point(p: BcPage) = PricePoint("boichitro", now, p.price, p.mrp?.takeIf { m -> p.price == null || m > p.price }, p.inStock && p.price != null, p.binding?.let(::formatName), p.url, p.parts.firstOrNull() ?: p.title)
        link?.let { u -> bcGet(u)?.let { h -> bcRead(u, h) } }?.let { p -> if (pinned || bcIs(book, p)) return listOf(point(p)) }
        val pages = ArrayList<BcPage>()
        val isbn = isbn13(book)
        if (isbn != null) bcGet("https://boichitro.in/isbn/$isbn/")?.let { h -> for (u in bcProducts(h).take(4)) bcGet(u)?.let { bcRead(u, it) }?.let { pages += it } }
        if (pages.isEmpty()) {
            val q = java.net.URLEncoder.encode(Matcher.baseTitle(book.displayTitle), "UTF-8")
            bcGet("https://boichitro.in/?s=$q&post_type=product")?.let { h ->
                // A search that lands straight on the one product it found.
                if (h.contains("product_title")) bcRead("https://boichitro.in/?s=$q", h)?.let { pages += it }
                else for (u in bcProducts(h).take(6)) bcGet(u)?.let { bcRead(u, it) }?.let { pages += it }
            }
        }
        val ours = pages.filter { (isbn != null && it.isbn == isbn) || bcIs(book, it) }
        if (ours.isEmpty()) return listOf(PricePoint("boichitro", now, null, inStock = false, url = if (link != null) "drop" else null))
        val chosen = pick("boichitro", ours.map(::bcListing)) ?: return emptyList()
        return listOf(point(ours.first { it.url == chosen.url }))
    }

    // ---- Atlantic Books (Shopify) ----

    /**
     * A page followed from an earlier check (not one you chose) that's another edition or binding than
     * the book: "A Knight of the Seven Kingdoms Collector's Edition" followed at the plain paperback
     * because that was all the shop listed then. The shop is searched again for the right one (which
     * may turn out to be the same page, if it's all the shop has).
     */
    private fun wrongEdition(l: PriceListing): Boolean {
        val c = clue.get() ?: return false
        if (c.anchored) return offEdition(l, c)
        if (c.edition != null && l.edition?.lowercase() != c.edition) return true
        val r = c.formatRank ?: return false
        val mine = formatRank(l.format)
        return mine < 2 && mine != r
    }

    /**
     * The author Atlantic gives a product: its description says "• Author(s): Paulette Alden<br>"
     * (there's no field for it). Null when it doesn't say.
     */
    internal fun atlanticAuthor(p: JSONObject): String? {
        val body = p.optString("description").ifBlank { p.optString("body") }.ifBlank { p.optString("body_html") }
        return RX_28.find(body)?.groupValues?.get(1)
            ?.replace("&amp;", "&")?.trim()?.trimEnd(',', ';', '.')?.takeIf { it.isNotBlank() }
    }

    /**
     * Whether a shop's [author] can be the book's: true when either is unknown, else they must share
     * a name of three letters or more ("Robert Kolker" and "Kolker, Robert" agree; "Paulette Alden" doesn't).
     */
    internal fun authorsAgree(book: String?, shop: String?): Boolean {
        if (book.isNullOrBlank() || shop.isNullOrBlank()) return true
        fun names(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).lowercase()
            .split(RX_29).filter { it.length >= 3 && it !in setOf("and", "the", "with", "editor", "edited", "translated", "illustrated") }.toSet()
        val a = names(book); val b = names(shop)
        if (a.isEmpty() || b.isEmpty()) return true
        return a.any { it in b }
    }

    /** Shops that only import: what their price leaves out. */
    internal fun siteNote(id: String): String? = when (id.removePrefix("site:")) {
        "ubuy.co.in" -> "Imported from abroad · shipping and customs at checkout"
        else -> null
    }

    /** Bookshops on Shopify, read from each shop's own product data (search/suggest.json, products/<handle>.js): id to address. */
    internal val SHOPIFY = linkedMapOf(
        "atlantic" to "https://atlanticbooks.com",
        "crossword" to "https://www.crossword.in",
        "champaca" to "https://champaca.in",
        "kitabay" to "https://kitabay.com",
    )

    private fun tags(p: JSONObject): List<String> = p.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) } }.orEmpty()

    /**
     * Who a shop says wrote it: Atlantic in its description; Champaca and Kitabay among the tags
     * (the author's name is one of them, so the tags are matched as a whole); Crossword doesn't say
     * in its product data (its ISBN and title decide).
     */
    private fun shopAuthor(id: String, p: JSONObject): String? = when (id) {
        "atlantic" -> atlanticAuthor(p)
        "champaca", "kitabay" -> tags(p).filter { t -> t.firstOrNull()?.isUpperCase() == true && !RX_30.containsMatchIn(t) }.joinToString(", ").ifBlank { null }
        else -> null
    }

    /** What its tags say about the copy: Champaca marks imported books "international"; Kitabay sells used ones ("Gently Used", "Used"). */
    internal fun shopTagNote(id: String, p: JSONObject): String? {
        val t = tags(p).map { it.lowercase().trim() }
        return when {
            id == "kitabay" && "gently used" in t -> "Used, gently"
            id == "kitabay" && ("used" in t || "preloved" in t || "pre-loved" in t) -> "Used"
            id == "champaca" && "international" in t -> "Imported"
            else -> null
        }
    }

    /**
     * Whether the copy is imported and how long it takes: Atlantic says so on the book's page
     * ("Imported Edition - Ships in 18-21 Days"; a local one "Ships in 7-10 Days"), not in its
     * product data, so the page is read for the copy being followed. Others from their tags.
     */
    private fun shopNote(id: String, base: String, handle: String, p: JSONObject): String? {
        shopTagNote(id, p)?.let { return it }
        if (id != "atlantic") return null
        val html = runCatching { get("$base/products/$handle") }.getOrNull() ?: return null
        return importNote(html)
    }

    /** "Imported · ships in 18–21 days" from an Atlantic page's shipping line; null for a copy in India. */
    internal fun importNote(html: String): String? {
        val line = RX_ESD.find(html)?.groupValues?.get(1)?.replace(RX_1, " ")?.trim() ?: return null
        if (!line.contains("import", ignoreCase = true)) return null
        val days = RX_DAYS.find(line)?.let { "${it.groupValues[1]}–${it.groupValues[2]}" }
        return if (days != null) "Imported · ships in $days days" else "Imported"
    }

    private fun shopify(id: String, book: Book, link: String?, now: Long, pinned: Boolean = false): List<PricePoint> {
        val base = SHOPIFY.getValue(id)
        val mineIsbn = isbn13(book)
        val linked = link?.let { RX_9.find(it)?.groupValues?.get(1) }
            ?.takeIf { h ->
                // A followed page by another author (a different book of the same name) is searched again;
                // so is another edition than the one followed (the same ISBN always is the one).
                pinned || runCatching { JSONObject(get("$base/products/$h.js")) }.getOrNull()
                    ?.let { (mineIsbn != null && atlanticIsbn(it) == mineIsbn) || (!wrongEdition(shopifyListing(id, base, h, it)) && authorsAgree(book.author, shopAuthor(id, it))) } ?: true
            }
        val handle = linked
            ?: run {
                // Every listing of it (each edition read for its format, publisher and pages); a hardcover is followed first.
                val found = ArrayList<PriceListing>()
                var exactHandle: String? = null
                for (qRaw in queries(book, titleOnly = true)) {
                    val q = URLEncoder.encode(qRaw, "UTF-8")
                    val o = runCatching { JSONObject(get("$base/search/suggest.json?q=$q&resources[type]=product&resources[limit]=10")) }.getOrNull() ?: continue
                    val products = o.optJSONObject("resources")?.optJSONObject("results")?.optJSONArray("products") ?: continue
                    val handles = (0 until products.length()).map { products.getJSONObject(it) }
                        .filter { matches(book, it.optString("title")) && authorsAgree(book.author, shopAuthor(id, it)) }
                        .mapNotNull { it.optString("handle").takeIf { h -> h.isNotBlank() } }
                        .filter { h -> found.none { it.url.endsWith("/$h") } }
                        .take(6)
                    for (h in handles) {
                        if (found.size >= 10) break
                        val pj = runCatching { JSONObject(get("$base/products/$h.js")) }.getOrNull() ?: continue
                        if (!authorsAgree(book.author, shopAuthor(id, pj))) continue
                        // Its ISBN read too: another one with a title only like this book's isn't it.
                        if (!matches(book, pj.optString("title"), atlanticIsbn(pj))) continue
                        found += shopifyListing(id, base, h, pj)
                        if (mineIsbn != null && atlanticIsbn(pj) == mineIsbn) exactHandle = h
                    }
                    // Enough once one fits what the other stores found (its edition and binding); otherwise
                    // the next search (without the edition words, say) may turn up the right one.
                    val c = clue.get()
                    if (exactHandle != null) break
                    if (found.isNotEmpty() && (c == null || found.any { fit(it, c).let { f -> f.first == 0 && f.second == 0 } })) break
                }
                // The same ISBN is the edition; otherwise the best fit, or none. A page followed before and
                // let go now ("drop") takes its prices with it, so another edition's don't linger.
                exactHandle?.also { listings.get()?.put(id, found) }
                    ?: pick(id, found)?.url?.substringAfterLast("/products/")
                    ?: return listOf(PricePoint(id, now, null, inStock = false, url = if (link != null && !pinned) "drop" else null))
            }
        val p = JSONObject(get("$base/products/$handle.js"))
        if (!pinned && (!matches(book, p.optString("title"), atlanticIsbn(p)) || !authorsAgree(book.author, shopAuthor(id, p))))
            return listOf(PricePoint(id, now, null, inStock = false, url = if (link != null) "drop" else null))
        // The variant the shop itself shows: the cheapest one in stock (the first was read before, and when it
        // was sold out the book read as out of stock while the shop sold it).
        val v = atlanticVariant(p)
        val variants = p.optJSONArray("variants")
        // Shopify gives prices in paise.
        val price = (v?.optLong("price") ?: p.optLong("price")).takeIf { it > 0 }?.let { it / 100.0 }
        val mrp = (v?.optLong("compare_at_price") ?: p.optLong("compare_at_price")).takeIf { it > 0 }?.let { it / 100.0 }
        val available = if (variants != null && variants.length() > 0) (0 until variants.length()).any { variants.optJSONObject(it)?.optBoolean("available") == true }
            else p.optBoolean("available", true)
        return listOf(PricePoint(id, now, price, mrp?.takeIf { price == null || it > price }, available, shopifyListing(id, base, handle, p).format, "$base/products/$handle", p.optString("title").ifBlank { null },
            note = shopNote(id, base, handle, p)))
    }

    /** An Atlantic product (Shopify's .js) as a listing: its binding from the variant, type or tags; its publisher (the vendor); pages from its description. */
    /** The variant Atlantic shows: the cheapest in stock, else the first. */
    private fun atlanticVariant(p: JSONObject): JSONObject? {
        val a = p.optJSONArray("variants") ?: return null
        val all = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        return all.filter { it.optBoolean("available") && it.optLong("price") > 0 }.minByOrNull { it.optLong("price") } ?: all.firstOrNull()
    }

    /** The ISBN on an Atlantic product (Shopify keeps it as the variant's barcode, or its SKU), or null. */
    private fun atlanticIsbn(p: JSONObject): String? {
        val vs = p.optJSONArray("variants") ?: return null
        for (i in 0 until vs.length()) {
            val v = vs.optJSONObject(i) ?: continue
            val code = v.optString("barcode").filter { it.isDigit() || it == 'X' }.takeIf { it.length == 13 || it.length == 10 }
                ?: v.optString("sku").filter { it.isDigit() }.takeIf { it.length == 13 && it.startsWith("97") }
            if (code != null) return if (code.length == 13) code else isbn13(Book("x", null, null, 0.0, null, 0, isbn = code))
        }
        return null
    }

    private fun shopifyListing(id: String, base: String, handle: String, p: JSONObject): PriceListing {
        val v = atlanticVariant(p)
        val tags = p.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) } }.orEmpty()
        val body = p.optString("description").ifBlank { p.optString("body_html") }
        val format = listOfNotNull(v?.optString("title")?.takeIf { it != "Default Title" }, p.optString("type").ifBlank { null })
            .plus(tags).firstOrNull { RX_30.containsMatchIn(it) }
            ?.let { RX_30.find(it)!!.value.replaceFirstChar { c -> c.uppercase() } }
            ?: RX_31.find(body)?.value?.replaceFirstChar { it.uppercase() }
        val pages = tags.firstNotNullOfOrNull { RX_32.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: pagesIn(body)
        val title = p.optString("title").ifBlank { null }
        val price = ((v?.optLong("price") ?: p.optLong("price")).takeIf { it > 0 })?.let { it / 100.0 }
        val variants = p.optJSONArray("variants")
        val available = if (variants != null && variants.length() > 0) (0 until variants.length()).any { variants.optJSONObject(it)?.optBoolean("available") == true }
            else p.optBoolean("available", true)
        return PriceListing(id, "$base/products/$handle", title, format, p.optString("vendor").ifBlank { null }.takeIf { id == "atlantic" || id == "champaca" }, pages, editionOf(title), price, available, note = shopTagNote(id, p))
    }

    // ---- Bookswagon ----

    private val BW_LINK = Regex("""href="((?:https://www\.bookswagon\.com)?/book/[^"]+/(\d{13}))"""")

    private fun bookswagon(book: Book, link: String?, now: Long, pinned: Boolean = false): List<PricePoint> {
        val isbn = isbn13(book)
        fun abs(u: String) = if (u.startsWith("/")) "https://www.bookswagon.com$u" else u
        fun titleOf(html: String) = bwTitle(html)
        var url: String? = link
        var page0: String? = null
        var rejected = false
        if (url != null) {
            page0 = get(url)
            // A page found earlier (not one you chose) that turns out to be another book is let go.
            // (Any printing of it counts here: Bookswagon often has another edition than the one followed.)
            val linkIsbn = link?.let { RX_33.find(it)?.groupValues?.get(1) }
            val linkTitle = titleOf(page0)
            val linkData = bwBook(page0)
            if (!pinned && (!loose { matches(book, linkTitle, linkIsbn) } || !authorsAgree(book.author, linkData?.author))) { url = null; page0 = null; rejected = true }
            // Sold out there: another edition the shop has in stock is looked for (this one stays if none is).
            else if (!pinned && strictEdition.get() != true && linkData?.inStock == false) { url = null; page0 = null }
            // This book, but another edition or binding than the one followed: looked for again below.
            else if (!pinned && (isbn == null || linkIsbn != isbn) && wrongEdition(bookswagonListing(url, page0))) { url = null; page0 = null }
        }
        // Bookswagon's own search first (/search-books/leviathan-wakes): one page lists every edition it
        // has, each with its price, so nothing more needs opening to compare them.
        var tile: BwTile? = null
        if (url == null) {
            val title = withoutEdition(tidyShopTitle(book.displayTitle)).substringBefore(":").substringBefore(" (").trim()
            val surname = book.author?.split(",", "&", " and ")?.firstOrNull()?.trim()?.split(" ")?.lastOrNull()
            val searches = listOfNotNull(title, surname?.let { "$title $it" }, isbn).distinct()
            for (qRaw in searches) {
                val slug = qRaw.lowercase().replace(RX_34, "-").trim('-')
                val page = bwGet("https://www.bookswagon.com/search-books/$slug", BW_LINK)?.takeIf { BW_LINK.containsMatchIn(it) } ?: continue
                val tiles = bwTiles(page)
                // Your exact edition first, then the others that are this book, in Bookswagon's order.
                // By the book's author (a different book of the same name is left out).
                val ours = tiles.filter { t -> ((isbn != null && t.isbn == isbn) || loose { matches(book, t.title, t.isbn) }) && authorsAgree(book.author, t.author) }
                    .sortedBy { if (isbn != null && it.isbn == isbn) 0 else 1 }
                if (ours.isEmpty()) continue
                // The search doesn't say what's in stock: with more than one edition, their pages are
                // opened (a few) to see, so one you can buy is followed before a sold-out one.
                val opened = HashMap<String, String>()
                val found = ours.mapIndexed { i, t ->
                    val h = if (ours.size > 1 && i < 6) bwGet(t.url)?.also { opened[t.url] = it } else null
                    val d = h?.let { bwBook(it) }
                    PriceListing("bookswagon", t.url, t.title, d?.format ?: t.format, d?.publisher, null, editionOf(t.title), d?.price ?: t.price, d?.inStock)
                }.filter { l -> authorsAgree(book.author, opened[l.url]?.let { bwBook(it)?.author }) }
                if (found.isEmpty()) continue
                val exact = found.firstOrNull { isbn != null && it.url.endsWith("/$isbn") }
                val chosen = if (exact != null && (strictEdition.get() == true || exact.inStock != false)) exact.also { listings.get()?.put("bookswagon", found) } else pick("bookswagon", found)
                if (chosen != null) {
                    tile = ours.firstOrNull { it.url == chosen.url }
                    url = chosen.url
                    page0 = opened[chosen.url] ?: bwGet(chosen.url)
                    break
                }
            }
        }
        // Then its pages addressed by ISBN (/book/<name>/<isbn>): the book's own ISBN, then the ISBNs
        // Google Books knows for the title (its other printings), each opened straight away.
        if (url == null) {
            val found = ArrayList<PriceListing>()
            val pages = HashMap<String, String>()
            fun tryIsbn(i: String) {
                for (u in bwAddresses(book, i)) {
                    val h = bwGet(u) ?: continue
                    val t = titleOf(h) ?: continue
                    if (matches(book, t, i) && authorsAgree(book.author, bwBook(h)?.author)) { pages[u] = h; found += bookswagonListing(u, h) }
                    return
                }
            }
            isbn?.let { tryIsbn(it) }
            if (found.isEmpty()) {
                loose { for (i in googleIsbns(book).filter { it != isbn }.take(5)) tryIsbn(i) }
            }
            val best = pick("bookswagon", found)
            if (best != null) { url = best.url; page0 = pages[best.url] }
        }
        if (url == null) return listOf(PricePoint("bookswagon", now, null, inStock = false, url = if (rejected) "drop" else null))
        // Found in the search but its own page wouldn't open: the search's price stands.
        if (page0 == null) {
            val t = tile ?: return listOf(PricePoint("bookswagon", now, null, inStock = false, url = url))
            return listOf(PricePoint("bookswagon", now, t.price, t.mrp?.takeIf { t.price == null || it > t.price }, t.price != null, t.format, url, t.title))
        }
        var html: String = page0
        // A page whose price is filled in by its script: read as a browser would.
        if (bwBook(html)?.price == null && bwPrice(html) == null) browser?.invoke(url)?.takeIf { bwBook(it)?.price != null || bwPrice(it) != null }?.let { html = it }
        val title = titleOf(html)
        // The book's own data on the page first (the redesigned site), then structured data, then the
        // page's price labels.
        val data = bwBook(html)
        val ld = Regex(""""price"\s*:\s*"?([\d,.]+)"?""").find(html)?.groupValues?.get(1)
        val labelled = Regex("""(?is)(?:our\s*price|offer\s*price|lblOfferPrice|actualprice|sell(?:ing)?\s*price)[^₹]{0,200}₹\s*([\d,]+(?:\.\d+)?)""").find(html)?.groupValues?.get(1)
        val mrp = Regex("""(?is)(?:M\.?R\.?P\.?|lblMrp|mrp)[^₹]{0,120}₹\s*([\d,]+(?:\.\d+)?)""").find(html)?.groupValues?.get(1)
        val price = data?.price ?: money(ld) ?: money(labelled) ?: bwPrice(html) ?: tile?.price
        val out = data?.inStock == false ||
            (RX_35.containsMatchIn(html) && price == null)
        val binding = data?.format ?: bookswagonListing(url, html).format
        // With the book's data there, no struck-out price means none (the label hunt could catch another book's).
        val listPrice = if (data?.price != null) data.mrp ?: tile?.mrp else money(mrp) ?: tile?.mrp
        return listOf(PricePoint("bookswagon", now, price, listPrice?.takeIf { price == null || it > price }, !out && price != null, binding ?: tile?.format, url, title ?: tile?.title))
    }

    /** One book in Bookswagon's search results: its page, ISBN, title, and the prices shown under it. */
    private data class BwTile(val url: String, val isbn: String, val title: String?, val price: Double?, val mrp: Double?, val format: String?, val author: String? = null)

    /**
     * One field of the data Bookswagon's pages carry for their script (since its 2026 redesign): the
     * data sits inside a script string, so its quotes come escaped (\"productTitle\":\"…\").
     */
    private fun bwField(obj: String, name: String): String? =
        Regex("""\\"${Regex.escape(name)}\\":(?:\\"(.*?)\\"|([\d.]+|null|true|false))(?=,\\"|\})""").find(obj)
            ?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }?.takeIf { it.isNotEmpty() && it != "null" }

    /** A text value from that data, with its two layers of escaping undone. */
    private fun bwText(raw: String): String =
        raw.replace(RX_36) { it.groupValues[1].toInt(16).toChar().toString() }
            .replace(RX_37) { it.groupValues[1] }.replace(RX_37) { it.groupValues[1] }
            .let(::unescape).replace(RX_1, " ").trim()

    /** "Paperback", "Hardcover"… as the rest of the app writes them. */
    private fun bwBinding(s: String?): String? =
        s?.let { RX_38.find(it)?.value }
            ?.replaceFirstChar { it.uppercase() }?.replace("Hardback", "Hardcover")

    /** The selling price and the struck-out list price among two amounts, whichever field each came in. */
    private fun bwPrices(a: Double?, b: Double?): Pair<Double?, Double?> {
        val price = listOfNotNull(a, b).minOrNull()
        return price to listOfNotNull(a, b).maxOrNull()?.takeIf { price != null && it > price }
    }

    /**
     * The books in the data behind a Bookswagon search page (its "initialBooks"): title, ISBN, binding
     * and both prices, exactly as the shop has them. Read before the page's markup, which since the
     * redesign shows no "By:" line and names each book only as "Cover of …".
     */
    private fun bwDataTiles(page: String): List<BwTile> {
        val out = LinkedHashMap<String, BwTile>()
        for (m in RX_39.findAll(page)) {
            val end = page.indexOf('}', m.range.last).takeIf { it > 0 } ?: continue
            val obj = page.substring(m.range.first, end + 1)
            val isbn = bwField(obj, "iSBN13")?.takeIf { RX_40.matches(it) } ?: continue
            if (isbn in out) continue
            val slug = bwField(obj, "product_TitleURl")?.takeIf { RX_41.matches(it) } ?: "book"
            // The search names its prices the opposite way to the book page, so the lower one is the price.
            val (price, mrp) = bwPrices(money(bwField(obj, "product_SalePrice")), money(bwField(obj, "product_ActualPrice")))
            out[isbn] = BwTile("https://www.bookswagon.com/book/$slug/$isbn", isbn, bwField(obj, "product_Title")?.let(::bwText),
                price, mrp, bwBinding(bwField(obj, "binding")), bwField(obj, "authorName1")?.let(::bwText)?.ifBlank { null })
        }
        return out.values.toList()
    }

    /** What a Bookswagon book page's own data says about the book it's for. */
    private data class BwBook(val title: String?, val author: String?, val isbn: String?, val format: String?, val publisher: String?,
                              val price: Double?, val mrp: Double?, val inStock: Boolean?)

    /** The book a Bookswagon page is for, from the data its script is given ("book":{"productId":…}). */
    private fun bwBook(html: String): BwBook? {
        val start = html.indexOf("""\"book\":{\"productId\"""").takeIf { it >= 0 } ?: return null
        val end = html.indexOf('}', start).takeIf { it > 0 } ?: return null
        val obj = html.substring(start, end + 1)
        // Here "actualPrice" is what you pay and "salePrice" the list price; taken by size, not by name.
        val (price, mrp) = bwPrices(money(bwField(obj, "discountedPrice") ?: bwField(obj, "actualPrice")), money(bwField(obj, "salePrice")))
        return BwBook(
            bwField(obj, "productTitle")?.let(::bwText)?.ifBlank { null },
            bwField(obj, "authorName1")?.let(::bwText)?.ifBlank { null },
            bwField(obj, "iSBN13"),
            bwBinding(bwField(obj, "binding")),
            bwField(obj, "publisherName")?.let(::bwText)?.ifBlank { null },
            price, mrp,
            bwField(obj, "isInStock")?.let { it != "0" && it != "false" },
        )
    }

    /**
     * A Bookswagon picture's address that the app can load: its image server answers only plain http
     * (https fails there), so the shop's own https address for the same cover is used instead.
     */
    private fun bwCover(u: String?): String? {
        val path = u?.let { RX_42.find(it)?.groupValues?.get(1) }
        return when {
            path != null -> "https://www.bookswagon.com/api/cover/$path"
            u.isNullOrBlank() -> null
            u.startsWith("//") -> "https:$u"
            u.startsWith("/") -> "https://www.bookswagon.com$u"
            else -> u
        }
    }

    /**
     * The books on a Bookswagon search page, each with its price and list price (the struck-out one):
     * from the page's data when it has it, else read from the part of the markup between a book's
     * link and the next book's.
     */
    private fun bwTiles(page: String): List<BwTile> {
        val data = bwDataTiles(page)
        val out = LinkedHashMap<String, BwTile>()
        data.forEach { out[it.isbn] = it }
        val links = BW_LINK.findAll(page).toList()
        for ((k, m) in links.withIndex()) {
            val isbn = m.groupValues[2]
            if (isbn in out) continue
            val end = links.drop(k + 1).firstOrNull { it.groupValues[2] != isbn }?.range?.first ?: (m.range.last + 6000).coerceAtMost(page.length)
            val chunk = page.substring(m.range.first, end)
            val parts = chunk.replace(RX_43, " ").split(RX_22)
                .map { unescape(it).replace(RX_1, " ").trim() }.filter { it.isNotEmpty() }
            val amounts = Regex("(?:₹|Rs\\.?)\\s*([\\d,]+(?:\\.\\d+)?)").findAll(parts.joinToString(" ")).mapNotNull { money(it.groupValues[1]) }.toList()
            val (mrp, price) = when {
                amounts.size >= 2 -> if (amounts[0] >= amounts[1]) amounts[0] to amounts[1] else amounts[1] to amounts[0]
                else -> null to amounts.firstOrNull()
            }
            // Its title: the line just before "By:", else the picture's description.
            val byAt = parts.indexOfFirst { it.startsWith("By", true) && (it.length <= 3 || it[2] == ':' || it[2] == ' ') }
            val title = parts.getOrNull(byAt - 1)?.takeIf { byAt > 0 && !it.endsWith("%") && !it.contains('₹') }
                ?: RX_44.find(chunk)?.groupValues?.get(1)?.let(::unescape)
                    // The redesigned site describes each picture as "Cover of <title>".
                    ?.replace(RX_45, "")
            val format = Regex("(?i)\\b(Paperback|Hardcover|Hardback|Board book|Mass Market)\\b").find(chunk)?.value?.replaceFirstChar { it.uppercase() }?.replace("Hardback", "Hardcover")
            val u = m.groupValues[1].let { if (it.startsWith("/")) "https://www.bookswagon.com$it" else it }
            out[isbn] = BwTile(u, isbn, title?.trim(), price, mrp, format)
        }
        return out.values.toList()
    }

    /** A Bookswagon page: fetched plainly, else through the unseen browser (its bot check turns some requests away). */
    private fun bwGet(u: String, ready: Regex? = BW_PAGE): String? =
        runCatching { get(u) }.getOrNull()?.takeIf { it.length > 2000 && !it.contains("Just a moment", true) && (ready == null || ready.containsMatchIn(it)) }
            // Not there in the plain page (turned away, or filled in by the shop's script): opened in the
            // app's unseen browser, which waits for it.
            ?: browserUntil?.invoke(u, ready) ?: browser?.invoke(u)

    /**
     * A Bookswagon page's title: the book's own data, else its title heading (tags inside it dropped),
     * else its og:title. The redesigned page's first heading is the shop's "BW" logo, so headings
     * that short don't count.
     */
    private fun bwTitle(html: String): String? {
        bwBook(html)?.title?.let { return it }
        fun clean(s: String) = unescape(s.replace(RX_22, " ")).replace(RX_1, " ").trim()
        RX_46.find(html)?.groupValues?.get(1)?.let(::clean)?.takeIf { it.isNotBlank() }?.let { return it }
        RX_47.findAll(html).map { clean(it.groupValues[1]) }.firstOrNull { it.length > 2 && it != "BW" }?.let { return it }
        // "Buy The Great Indian Novel Book by Shashi Tharoor - BooksWagon"
        return meta(html, "og:title")?.let(::unescape)?.substringBefore(" | ")?.replace(RX_48, "")
            ?.removePrefix("Buy ")?.substringBefore(" by ")?.trim()?.removeSuffix(" Book")?.trim()?.ifBlank { null }
    }

    /** A Bookswagon book page that has loaded: the book's data, or a title heading that isn't the "BW" logo. */
    private val BW_PAGE = Regex("""\\"productTitle\\":\\"[^\\]|<h1[^>]*product-title|<h1[^>]*>\s*(?!BW\s*</h1>)[^<\s]""")

    /** The selling price on a Bookswagon page, however it's marked up. */
    private fun bwPrice(html: String): Double? =
        money(RX_49.find(html)?.groupValues?.get(1))
            ?: money(RX_50.find(html)?.groupValues?.get(1))
            ?: money(RX_51.find(html)?.groupValues?.get(1))

    /**
     * Bookswagon's address for a book's page: /book/<the title's and author's main words>/<ISBN>
     * ("infinite-state-richard-swan/9781250386229"), as the shop writes it, then a plain one.
     */
    private fun bwAddresses(book: Book, isbn: String): List<String> {
        val stop = setOf("the", "a", "an", "of", "and", "in", "to", "for", "on", "at", "by", "with", "from", "edition", "book", "novel")
        fun words(t: String?) = t.orEmpty().lowercase().replace(RX_52, " ").split(' ').filter { it.isNotBlank() && it !in stop }
        val title = withoutEdition(tidyShopTitle(book.displayTitle)).substringBefore(":")
        val slug = (words(title).take(4) + words(book.author?.substringBefore(',')?.substringBefore('&'))).take(5).joinToString("-").ifBlank { "book" }
        return listOf("https://www.bookswagon.com/book/$slug/$isbn", "https://www.bookswagon.com/book/book/$isbn").distinct()
    }

    /** The ISBN-13s Google Books knows for this title (its printings), for opening Bookswagon's pages directly. */
    private fun googleIsbns(book: Book): List<String> = runCatching {
        val q = "intitle:" + withoutEdition(tidyShopTitle(book.displayTitle)).substringBefore(":").trim() +
            (book.author?.substringBefore(',')?.trim()?.split(' ')?.lastOrNull()?.let { " inauthor:$it" } ?: "")
        val items = JSONObject(get("https://www.googleapis.com/books/v1/volumes?maxResults=10&printType=books&q=" + URLEncoder.encode(q, "UTF-8"))).optJSONArray("items")
            ?: return@runCatching emptyList<String>()
        (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optJSONObject("volumeInfo") }
            .filter { v -> matches(book.copy(isbn = null), v.optString("title")) }
            .flatMap { v -> v.optJSONArray("industryIdentifiers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty() }
            .filter { it.optString("type") == "ISBN_13" }.map { it.optString("identifier") }.filter { it.length == 13 }.distinct()
    }.getOrDefault(emptyList())

    /** A Bookswagon page as a listing: binding, publisher, pages and price. */
    private fun bookswagonListing(url: String, html: String): PriceListing {
        val title = bwTitle(html)
        bwBook(html)?.takeIf { it.price != null || it.format != null }?.let { d ->
            return PriceListing("bookswagon", url, title, d.format, d.publisher ?: publisherIn(html), pagesIn(html), editionOf(title), d.price, d.inStock)
        }
        val binding = Regex("""(?i)(?:binding|format)\s*(?:[:\s]|</?[a-z][^>]*>){0,8}(Paperback|Hardcover|Hardback|Board book|Mass Market)""").find(html)?.groupValues?.get(1)
            ?: RX_53.find(html)?.value
        val price = money(RX_49.find(html)?.groupValues?.get(1))
        return PriceListing("bookswagon", url, title, binding, publisherIn(html), pagesIn(html), editionOf(title), price)
    }

    // ---- Amazon.in ----

    private val ASIN = Regex("""data-asin="([A-Z0-9]{10})"""")

    private fun amazon(book: Book, link: String?, now: Long, pinned: Boolean = false): List<PricePoint> {
        fun titleOf(html: String) = RX_54.find(html)?.groupValues?.get(1)?.trim()
        // A pasted short link (amzn.in/d/…) is followed to its product.
        val linked = link?.let { RX_55.find(it)?.groupValues?.get(1) ?: amazonAsin(it) }
        var asin: String? = null
        var html: String? = null
        var title: String? = null
        if (linked != null) {
            asin = linked
            html = get(amz("/dp/$linked"))
            title = titleOf(html)
            if (!pinned && !matches(book, title, isbnIn(html))) {
                // The saved page is no longer this book: look again below, and drop the old one.
                asin = null; html = null; title = null
            }
        }
        if (asin == null) {
            // A printed book's ASIN is its ISBN-10: that exact edition first.
            val candidates = ArrayList<String>()
            // Amazon turning a page away (its robot check) isn't "not found": said as it is, and tried again next time.
            var refused: PriceException? = null
            isbn10(book)?.let { candidates += it }
            // Then search, by ISBN and by title and author (an ISBN Amazon doesn't list finds nothing),
            // reading the first few results (sponsored ones left out) until one is this book.
            for (qRaw in (listOfNotNull(isbn13(book)) + queries(book)).distinct()) {
                if (candidates.size >= 6) break
                val page = runCatching { get(amz("/s?k=${URLEncoder.encode(qRaw, "UTF-8")}&i=stripbooks")) }
                    .onFailure { if (it is PriceException) refused = it }.getOrNull() ?: continue
                candidates += RX_56
                    .findAll(page).filter { !it.groupValues[2].contains("AdHolder") && !it.groupValues[2].contains("Sponsored") }
                    .map { it.groupValues[1] }.toList()
                    .ifEmpty { ASIN.findAll(page).map { it.groupValues[1] }.filter { it.isNotBlank() }.toList() }
                    .take(3)
            }
            val pages = HashMap<String, String>()
            val found = ArrayList<PriceListing>()
            for (a in candidates.distinct().take(6)) {
                val h = runCatching { get(amz("/dp/$a")) }.onFailure { if (it is PriceException && it.message?.contains("robot") == true) refused = it }.getOrNull() ?: continue
                val t = titleOf(h)
                if (pinned || matches(book, t, isbnIn(h))) {
                    val l = amazonListing(a, h, t)
                    // Kindle editions are priced beside print; the listings to choose from are printed ones.
                    if (l.format?.contains("Kindle", true) == true) continue
                    pages[a] = h; found += l
                }
            }
            val chosen = pick("amazon", found)
            if (chosen != null) { asin = chosen.url.substringAfterLast("/dp/"); html = pages[chosen.url.substringAfterLast("/dp/")]; title = chosen.title }
            if (asin == null) {
                refused?.let { throw it }
                return listOf(PricePoint("amazon", now, null, inStock = false, url = if (link != null) "drop" else null))
            }
        }
        val url = amz("/dp/$asin")
        html!!
        val price = amazonPrice(html)
        val mrp = amazonMrp(html)
        val unavailable = Regex("""(?i)Currently unavailable|Temporarily out of stock""").containsMatchIn(html) && price == null
        val format = amazonFormat(html)
        val out = arrayListOf(PricePoint("amazon", now, price, mrp?.takeIf { price == null || it > price }, !unavailable && price != null, format ?: "Print", url, title))
        // The Kindle edition's price, from the formats offered beside it.
        RX_57.find(html)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }?.let(::money)
            ?.takeIf { format?.contains("Kindle", true) != true }
            ?.let { out += PricePoint("amazon", now, it, null, true, "Kindle", url, title) }
        return out
    }

    /**
     * The price you'd pay on an Amazon page for the format it's open on: the buying options' own
     * data (a "NEW" offer), the hidden base price, then the buy box's "price to pay" (never the M.R.P.,
     * an EMI, a cashback or another product's price elsewhere on the page). A reading far under the
     * page's M.R.P. is taken as a misread and dropped.
     */
    private fun amazonPrice(html: String): Double? {
        val mrp = amazonMrp(html)
        val buyBox = Regex("""(?s)id="(?:corePriceDisplay_desktop_feature_div|corePrice_feature_div|apex_offerDisplay_desktop|apex_desktop)".{0,3000}""").find(html)?.value.orEmpty()
        val candidates = sequence {
            RX_58.find(html)?.groupValues?.get(1)?.let { j ->
                RX_59.find(j)?.groupValues?.get(1)?.let { yield(money(it)) }
                RX_60.find(j)?.groupValues?.get(1)?.let { yield(money(it)) }
            }
            RX_61.find(html)?.groupValues?.get(1)?.let { yield(money(it)) }
            RX_62.find(buyBox)?.groupValues?.get(1)?.let { yield(money(it)) }
            RX_63.find(buyBox)?.let { m -> yield(money(m.groupValues[1].trimEnd('.', ',') + (m.groupValues[2].takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ""))) }
            RX_64.find(html)?.groupValues?.get(1)?.let { yield(money(it)) }
        }
        return candidates.filterNotNull().firstOrNull { mrp == null || it >= mrp * 0.25 }
    }

    /** The page's M.R.P. (the printed price, struck through). */
    private fun amazonMrp(html: String): Double? =
        money(RX_65.find(html)?.groupValues?.get(1))

    /** The format the Amazon page is for: its subtitle, the "Format:" line, the selected format swatch, or the binding in its data. */
    private fun amazonFormat(html: String): String? =
        RX_66.find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.length in 3..29 && !it.startsWith("Select", ignoreCase = true) }
            ?: RX_67.find(html)?.groupValues?.get(1)?.trim()?.takeIf { !it.startsWith("Select", ignoreCase = true) }
            ?: RX_68.find(html)?.groupValues?.get(1)?.let(::swatchName)
            ?: RX_69.find(html)?.groupValues?.get(1)?.let(::swatchName)
            ?: RX_70.find(html)?.groupValues?.get(1)?.trim()
            ?: RX_71.find(html)?.groupValues?.get(1)

    private fun swatchName(id: String) = id.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** An Amazon product page as a listing: its format, publisher, pages and price. */
    private fun amazonListing(asin: String, html: String, title: String?): PriceListing {
        val format = amazonFormat(html)
        val price = amazonPrice(html)
        return PriceListing("amazon", amz("/dp/$asin"), title, format, publisherIn(html)?.substringBefore(";")?.trim(), pagesIn(html), editionOf(title), price)
    }

    // ---- a book from a store's page ----

    /** A book as one store's page describes it. */
    data class Found(
        val store: String, val url: String, val title: String, val author: String?, val isbn: String?, val cover: String?,
        val points: List<PricePoint>,
    )

    private fun meta(html: String, prop: String): String? =
        Regex("""<meta[^>]+(?:property|name)="$prop"[^>]+content="([^"]+)"""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("""<meta[^>]+content="([^"]+)"[^>]+(?:property|name)="$prop"""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)

    private fun unescape(s: String) = android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()

    private fun isbnIn(html: String): String? =
        RX_72.find(html)?.groupValues?.get(1)?.filter { it.isDigit() }?.takeIf { it.length == 13 }
            ?: RX_73.find(html)?.groupValues?.get(1)

    /**
     * Reads the book on a pasted Amazon.in, Bookswagon or Atlantic Books page: its title, author,
     * ISBN, cover and price there. Short links (amzn.in…) are followed. Blocking.
     */
    fun identify(link: String, now: Long = System.currentTimeMillis() / 1000): Found {
        val shop = shopOf(link) ?: if (trackable(link) != null) return identifySite(link, now) else throw PriceException("That isn't a bookshop's page")
        return when (shop) {
            // Waterstones and Blackwell's (11 Dec): the page read as any shop's, then priced at it as their check does.
            "waterstones", "blackwells" -> {
                val f = identifySite(link, now)
                val fake = Book(document = "x", title = f.title, author = f.author, percentage = 0.0, status = null, timestamp = 0, isbn = f.isbn)
                // Its picture: the page's own, else the shop's jacket for the ISBN in its address.
                val pageIsbn = Regex("""(97[89]\d{10})""").find(f.url)?.value ?: f.isbn
                f.copy(store = shop, points = byIsbn(shop, fake, f.url, now, pinned = true), cover = showable(f.cover) ?: jacket(shop, pageIsbn))
            }
            in SHOPIFY.keys -> {
                val base = SHOPIFY.getValue(shop)
                val handle = Regex("/products/([^/?#]+)").find(link)?.groupValues?.get(1) ?: throw PriceException("That ${shops.first { it.id == shop }.name} address isn't a book's page")
                val p = JSONObject(get("$base/products/$handle.js"))
                val v = p.optJSONArray("variants")?.optJSONObject(0)
                val barcode = v?.optString("barcode")?.filter { it.isDigit() }?.takeIf { it.length == 13 || it.length == 10 }
                    ?: v?.optString("sku")?.filter { it.isDigit() }?.takeIf { it.length == 13 && it.startsWith("97") }
                val author = p.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) }.firstOrNull { it.startsWith("author:", true) || it.startsWith("Author_", true) } }
                    ?.substringAfter(':')?.substringAfter('_')?.trim() ?: shopAuthor(shop, p)
                val cover = p.optString("featured_image").ifBlank { null }?.let { if (it.startsWith("//")) "https:$it" else it }
                val title = p.optString("title").ifBlank { throw PriceException("No book on that page") }
                val fake = Book(document = "x", title = title, author = author, percentage = 0.0, status = null, timestamp = 0, isbn = barcode)
                Found(shop, "$base/products/$handle", title, author, barcode, cover, shopify(shop, fake, link, now, pinned = true))
            }
            "bookswagon" -> {
                val r = fetch(link)
                val url = r.url.ifBlank { link }
                val html = r.body
                val data = bwBook(html)
                val title = bwTitle(html) ?: throw PriceException("No book on that page")
                val author = data?.author
                    ?: RX_74.find(html)?.groupValues?.get(1)?.let(::unescape)
                val isbn = Regex("/(\\d{13})").find(url)?.groupValues?.get(1) ?: data?.isbn ?: isbnIn(html)
                val fake = Book(document = "x", title = title, author = author, percentage = 0.0, status = null, timestamp = 0, isbn = isbn)
                Found("bookswagon", url, title, author, isbn, bwCover(meta(html, "og:image")), bookswagon(fake, url, now, pinned = true))
            }
            "boichitro" -> {
                val url = link.trim().substringBefore('?').let { if (it.endsWith("/")) it else "$it/" }
                val html = bcGet(url) ?: throw PriceException("Couldn't read that Boichitro page")
                val p = bcRead(url, html) ?: throw PriceException("No book on that page")
                val title = p.parts.firstOrNull() ?: p.title
                val author = p.author ?: p.parts.getOrNull(1)
                val fake = Book(document = "x", title = title, author = author, percentage = 0.0, status = null, timestamp = 0, isbn = p.isbn)
                Found("boichitro", url, title, author, p.isbn, p.cover, boichitro(fake, url, now, pinned = true))
            }
            else -> {
                // A short link (amzn.in/d/…, amzn.to/…): its redirects followed one by one, so the
                // product's ASIN is read from the address even when the page itself is a robot check.
                val asin = amazonAsin(link) ?: throw PriceException("That Amazon address isn't a product's page")
                val url = amz("/dp/$asin")
                fun titleIn(html: String): String? =
                    RX_54.find(html)?.groupValues?.get(1)?.let(::unescape)?.takeIf { it.isNotBlank() }
                        ?: RX_75.find(html)?.groupValues?.get(1)?.let(::unescape)?.takeIf { it.isNotBlank() }
                        ?: meta(html, "title")?.let(::unescape)?.substringBefore(" : ")?.substringBefore(": Amazon")?.takeIf { it.isNotBlank() && !it.startsWith("Amazon.", true) }
                        ?: RX_76.find(html)?.groupValues?.get(1)
                            ?.let(::unescape)?.takeIf { it.isNotBlank() && !it.contains("Robot", true) && !it.startsWith("Amazon.", true) }
                // The product page, then its mobile page (a robot check on one often lets the other through).
                var html = ""
                var title: String? = null
                for (u in listOf(url, amz("/gp/aw/d/$asin"))) {
                    val h = runCatching { get(u) }.getOrNull() ?: continue
                    titleIn(h)?.let { html = h; title = it }
                    if (title != null) break
                }
                var author: String? = null
                var cover: String? = null
                var isbn: String? = null
                if (title != null) {
                    author = RX_77.find(html)?.groupValues?.get(1)?.let(::unescape)
                    cover = RX_10.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                        ?: RX_11.find(html)?.groupValues?.get(1)
                        ?: RX_78.find(html)?.groupValues?.get(1)
                    isbn = isbnIn(html)
                } else if (RX_79.matches(asin)) {
                    // Amazon wouldn't show the page, but a printed book's ASIN is its ISBN: the book from Google Books.
                    val v = runCatching {
                        JSONObject(get("https://www.googleapis.com/books/v1/volumes?q=isbn:$asin")).optJSONArray("items")?.optJSONObject(0)?.optJSONObject("volumeInfo")
                    }.getOrNull()
                    title = v?.optString("title")?.ifBlank { null }?.let { t -> v.optString("subtitle").ifBlank { null }?.let { "$t: $it" } ?: t }
                    author = v?.optJSONArray("authors")?.optString(0)?.ifBlank { null }
                    cover = v?.optJSONObject("imageLinks")?.optString("thumbnail")?.ifBlank { null }?.replace("http://", "https://")
                    isbn = asin
                }
                val t = title ?: throw PriceException("Amazon asked to check this isn't a robot, so the page couldn't be read. Try again in a minute, or paste the book's page from " + (if (region.code == "IN") "Bookswagon or Atlantic Books" else region.shops.filter { it != "amazon" }.mapNotNull { shop(it)?.name }.joinToString(" or ").ifBlank { "another shop" }) + ".")
                val fake = Book(document = "x", title = t, author = author, percentage = 0.0, status = null, timestamp = 0, isbn = isbn)
                // Its price now when Amazon shows it; otherwise on the next check.
                val points = runCatching { amazon(fake, url, now, pinned = true) }.getOrDefault(emptyList())
                Found("amazon", url, t, author, isbn, cover, points)
            }
        }
    }

    // ---- any other bookshop's page ----

    private val RX_BW_PRICE = Regex("""(?s)product-price--current">\s*([^\d<]{0,8})([\d][\d.,]*)""")
    private val RX_BW_RRP = Regex("""(?s)product-price--(?:rrp|old|was)[^>]*>\s*[^\d<]{0,8}([\d][\d.,]*)""")
    private val RX_BW_FORMAT = Regex("""itemprop="bookFormat"[^>]*>\s*([A-Za-z ]{3,20})""")

    /**
     * Waterstones and Blackwell's (11 Dec), read at the book's own page by its ISBN (the address
     * both use), or the page you pasted. Waterstones gives schema.org data like most shops; Blackwell's
     * price is read from its page. A page for another book (Waterstones sends an ISBN it doesn't sell
     * to its own nearest edition) is taken only when it's still this book by title.
     */
    private fun byIsbn(id: String, book: Book, link: String?, now: Long, pinned: Boolean): List<PricePoint> {
        val isbn = isbn13(book)
        val url = link ?: isbn?.let { if (id == "waterstones") "https://www.waterstones.com/book/x/x/x/$it" else "https://blackwells.co.uk/bookshop/product/$it" }
            ?: return listOf(PricePoint(id, now, null, inStock = false))
        val r = runCatching { fetch(url) }.getOrElse { e ->
            if (e is PriceException && e.message?.startsWith("HTTP 404") == true) return listOf(PricePoint(id, now, null, inStock = false))
            null
        }
        // Turned away (Waterstones answers an app's request with 403): read in the unseen browser, as a visit.
        val html = r?.body ?: browser?.invoke(url) ?: throw PriceException("the shop turned the app away; tried again later")
        val page = r?.url?.ifBlank { null } ?: Regex("""<link rel="canonical" href="([^"]+)"""").find(html)?.groupValues?.get(1) ?: url
        val ld = products(html)
        val title = (ld.firstOrNull { it.optString("name").isNotBlank() }?.optString("name") ?: meta(html, "og:title"))?.let(::unescape)?.let(::cleanTitle)
        val pageIsbn = (ld.firstNotNullOfOrNull { o -> o.optString("isbn").ifBlank { o.optString("gtin13") }.ifBlank { null } } ?: meta(html, "book:isbn"))
            ?.filter { it.isDigit() }?.takeIf { it.length == 13 } ?: isbnIn(html)
        if (title == null || (!pinned && pageIsbn != isbn && !matches(book, title, pageIsbn))) return listOf(PricePoint(id, now, null, inStock = false, url = if (link != null) "drop" else null))
        val offer = ld.firstNotNullOfOrNull { offerOf(it.opt("offers")) }
        // Blackwell's shows prices in the visitor's money (pounds, dollars or euros, by where they are):
        // one in another money than the country's isn't this country's price, so it isn't taken.
        val bw = RX_BW_PRICE.find(html)
        val bwCur = when (bw?.groupValues?.get(1)?.trim()) { "£" -> "GBP"; "$", "US$" -> "USD"; "€" -> "EUR"; else -> null }
        val price = offer?.let { o -> money(o.optString("price")).takeIf { o.optString("priceCurrency").ifBlank { region.currency } == region.currency } }
            ?: bw?.groupValues?.get(2)?.let(::money)?.takeIf { bwCur == null || bwCur == region.currency }
        val mrp = RX_BW_RRP.find(html)?.groupValues?.get(1)?.let(::money)?.takeIf { price == null || it > price }
        val availability = offer?.optString("availability")?.ifBlank { null }
        val inStock = price != null && (availability?.let { a -> !RX_82.containsMatchIn(a) } ?: !Regex("(?i)out of stock|currently unavailable|not available").containsMatchIn(html.take(200_000)))
        val format = ld.firstNotNullOfOrNull { it.optString("bookFormat").substringAfterLast('/').ifBlank { null } }
            ?: RX_BW_FORMAT.find(html)?.groupValues?.get(1)?.trim() ?: meta(html, "book:format")
        val otherMoney = price == null && bwCur != null && bwCur != region.currency
        return listOf(PricePoint(id, now, price, mrp, inStock, format?.replace("Hardback", "Hardcover"), page, title,
            note = if (otherMoney) "priced in $bwCur from where you are, not ${region.currency}" else null))
    }

    /** What a shop's page says of its book. */
    private data class SitePage(val url: String, val title: String?, val author: String?, val isbn: String?, val cover: String?, val price: Double?, val inStock: Boolean, val format: String?)

    /** A book from another shop's page (Flipkart, Crossword…): read, its ISBN filled in from Google Books where the page has none. */
    private fun identifySite(link: String, now: Long): Found {
        val p = sitePage(link)
        val id = trackable(p.url) ?: trackable(link) ?: throw PriceException("That isn't a bookshop's page")
        var title = p.title
        var author = p.author
        var isbn = p.isbn
        var cover = p.cover
        // The address names it when the page wouldn't show (flipkart.com/last-song-of-ash-paperback-adrian-tchaikovsky/p/itm…).
        if (title == null) slugBook(p.url)?.let { (t, a) -> title = t; if (author == null) author = a }
        val t = title ?: throw PriceException("Couldn't read the book on that page (the shop may have turned the app away). Try its page on ${lookedAt().replace(" and ", " or ")}.")
        if (isbn == null || author == null) {
            runCatching { PostBooks.lookUp(t, author) }.getOrNull()?.takeIf { it.from != "typed" }?.let { f ->
                if (isbn == null) isbn = f.isbn
                if (author == null) author = f.author
                if (cover == null) cover = f.cover
            }
        }
        return Found(id, p.url, t, author, isbn, cover, listOf(PricePoint(id, now, p.price, null, p.inStock && p.price != null, p.format, p.url, t)))
    }

    /** A shop's page: its schema.org data (what shops give search engines), else its tags, else its words. */
    private fun sitePage(link: String): SitePage {
        val r = runCatching { fetch(link) }.getOrNull()
        val url = r?.url?.ifBlank { null } ?: link
        var html = r?.body.orEmpty()
        if (products(html).isEmpty() && meta(html, "og:title") == null) browser?.invoke(url)?.let { html = it }
        val ld = products(html)
        val named = ld.firstOrNull { it.optString("name").isNotBlank() }
        val offer = ld.firstNotNullOfOrNull { offerOf(it.opt("offers")) }
        val title = (named?.optString("name")?.ifBlank { null } ?: meta(html, "og:title")
            ?: RX_80.find(html)?.groupValues?.get(1)?.replace(RX_22, ""))
            ?.let(::unescape)?.let(::cleanTitle)?.takeIf { it.length >= 2 }
        val author = ld.firstNotNullOfOrNull { authorOf(it.opt("author")) }
            ?: meta(html, "book:author")?.takeIf { !it.startsWith("http") } ?: meta(html, "author")?.takeIf { it.length in 3..60 }
        val isbn = (ld.firstNotNullOfOrNull { o -> o.optString("isbn").ifBlank { o.optString("gtin13") }.ifBlank { null } } ?: meta(html, "book:isbn"))
            ?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 13 || it.length == 10 } ?: isbnIn(html)
        val cover = ld.firstNotNullOfOrNull { imageOf(it.opt("image")) } ?: meta(html, "og:image")
        val price = offer?.let { o -> money(o.optString("price").ifBlank { o.optString("lowPrice") }) }
            ?: money(meta(html, "product:price:amount")) ?: money(meta(html, "og:price:amount"))
            ?: RX_81.find(html)?.groupValues?.get(1)?.let(::money)
        val availability = offer?.optString("availability")?.ifBlank { null } ?: meta(html, "product:availability") ?: meta(html, "og:availability")
        val inStock = availability?.let { a -> !RX_82.containsMatchIn(a) } ?: true
        val format = ld.firstNotNullOfOrNull { it.optString("bookFormat").substringAfterLast('/').ifBlank { null } }
            ?.replace("EBook", "Ebook")?.replace("Hardback", "Hardcover")
            ?: RX_83.find(title.orEmpty() + " " + url)?.value?.lowercase()?.replaceFirstChar { it.uppercase() }?.replace("Hardback", "Hardcover")
        return SitePage(url, title, author, isbn, cover, price, inStock, format)
    }

    /** The page's schema.org Book and Product entries. */
    private fun products(html: String): List<JSONObject> {
        val found = ArrayList<JSONObject>()
        fun types(o: JSONObject): List<String> = when (val t = o.opt("@type")) {
            is String -> listOf(t)
            is org.json.JSONArray -> (0 until t.length()).map { t.optString(it) }
            else -> emptyList()
        }
        fun walk(x: Any?, depth: Int) {
            if (depth > 6) return
            when (x) {
                is JSONObject -> {
                    if (types(x).any { it == "Book" || it == "Product" || it == "ProductGroup" }) found += x
                    x.keys().forEach { k -> walk(x.opt(k), depth + 1) }
                }
                is org.json.JSONArray -> for (i in 0 until x.length()) walk(x.opt(i), depth + 1)
            }
        }
        RX_84.findAll(html).forEach { m ->
            runCatching { org.json.JSONTokener(m.groupValues[1].trim()).nextValue() }.getOrNull()?.let { walk(it, 0) }
        }
        return found
    }

    /** An offer with a price, in rupees where there's a choice. */
    private fun offerOf(x: Any?): JSONObject? = when (x) {
        is JSONObject -> if (x.has("price") || x.has("lowPrice")) x else if (x.has("offers")) offerOf(x.opt("offers")) else null
        is org.json.JSONArray -> {
            val all = (0 until x.length()).mapNotNull { offerOf(x.opt(it)) }
            all.firstOrNull { o -> o.optString("priceCurrency").let { it.isBlank() || it == "INR" } } ?: all.firstOrNull()
        }
        else -> null
    }

    private fun authorOf(x: Any?): String? = when (x) {
        is String -> x.ifBlank { null }
        is JSONObject -> x.optString("name").ifBlank { null }
        is org.json.JSONArray -> (0 until x.length()).mapNotNull { authorOf(x.opt(it)) }.take(2).joinToString(", ").ifBlank { null }
        else -> null
    }?.let(::unescape)

    private fun imageOf(x: Any?): String? = when (x) {
        is String -> x.ifBlank { null }
        is JSONObject -> x.optString("url").ifBlank { x.optString("contentUrl") }.ifBlank { null }
        is org.json.JSONArray -> (0 until x.length()).firstNotNullOfOrNull { imageOf(x.opt(it)) }
        else -> null
    }?.let { if (it.startsWith("//")) "https:$it" else it }

    /** A shop's page title without the shop's words: "Buy X Book Online at…", "X (Paperback) | Flipkart". */
    private fun cleanTitle(t: String): String = t
        .replace(RX_85, "")
        .replace(RX_86, "")
        .replace(RX_87, "")
        .replace(RX_88, "")
        .replace(RX_89, "")
        // Waterstones names the series after the title: "Dungeon Crawler Carl - Dungeon Crawler Carl Series".
        .replace(Regex("""\s+[-–]\s+[^-–]{2,60}\s+Series$"""), "")
        .trim().trim('-', '|', ':').trim()

    /** A book named by a shop's address: "last-song-of-ash-paperback-adrian-tchaikovsky" -> Last Song of Ash, Adrian Tchaikovsky. */
    private fun slugBook(url: String): Pair<String, String?>? {
        val path = runCatching { java.net.URI(url).path }.getOrNull() ?: return null
        val seg = path.split('/').filter { it.contains('-') && it.count { c -> c.isLetter() } >= 4 }.maxByOrNull { it.length } ?: return null
        val words = seg.lowercase().split('-', '_').filter { it.isNotBlank() && !(it.all { c -> c.isDigit() } && it.length >= 5) }
        val fmt = setOf("paperback", "hardcover", "hardback", "english", "ebook", "kindle", "edition", "book", "books", "buy", "online")
        val cut = words.indexOfFirst { it in fmt }
        val tw = if (cut > 0) words.take(cut) else words.filter { it !in fmt }
        if (tw.isEmpty()) return null
        val aw = if (cut > 0) words.drop(cut).filter { it !in fmt && it.all { c -> c.isLetter() || c == '.' } } else emptyList()
        val small = setOf("of", "the", "a", "an", "and", "in", "on", "to", "for", "at", "or")
        fun cap(ws: List<String>) = ws.mapIndexed { i, w -> if (i > 0 && w in small) w else w.replaceFirstChar { it.uppercase() } }.joinToString(" ")
        return cap(tw) to aw.takeIf { it.size in 1..4 }?.let { cap(it) }
    }

    private val ASIN_IN = Regex("/(?:dp|gp/product|gp/aw/d|d|o/ASIN)/([A-Z0-9]{10})(?:[/?#]|$)")

    /** The ASIN an Amazon address leads to: read from it, or from each redirect a short link makes. */
    private fun amazonAsin(link: String): String? {
        ASIN_IN.find(link)?.groupValues?.get(1)?.let { return it }
        var url = link.trim()
        repeat(6) {
            val r = runCatching {
                Http.request("GET", url, mapOf("Accept" to "text/html", "Accept-Language" to "en-IN,en;q=0.9"), followRedirects = false, timeoutMs = 15_000)
            }.getOrNull() ?: return null
            val loc = r.headers.entries.firstOrNull { it.key.equals("Location", true) }?.value?.firstOrNull()
                ?.let { runCatching { java.net.URL(java.net.URL(url), it).toString() }.getOrNull() }
            if (loc == null) {
                // No more redirects: the page itself names its product.
                return ASIN_IN.find(r.url.ifBlank { url })?.groupValues?.get(1)
                    ?: RX_90.find(r.body)?.groupValues?.get(1)
                    ?: RX_91.find(r.body)?.groupValues?.get(1)
                    ?: RX_92.find(r.body)?.groupValues?.get(1)
            }
            ASIN_IN.find(java.net.URLDecoder.decode(loc, "UTF-8"))?.groupValues?.get(1)?.let { return it }
            url = loc
        }
        return null
    }

    private const val DESKTOP_UA = Http.DESKTOP_UA

    /** One book on an Amazon wish list. */
    data class Wished(val asin: String, val title: String, val author: String?, val format: String?, val price: Double?, val cover: String?)

    /**
     * The books on a public Amazon.in wish list (other things on it left out: a book is one whose
     * line says Paperback, Hardcover, Kindle and the like). Follows its pages, up to a few hundred items.
     */
    fun wishList(link: String): List<Wished> = inRegion(io.github.prithirajn.readync.data.Regions.ofAmazon(link)) { wishListHere(link) }

    private fun wishListHere(link: String): List<Wished> {
        // Amazon now shows a list as a grid of pictures (no format, no author) unless asked for its list
        // view, and gives the list view only to a desktop browser: so the list view, as a desktop asks.
        // (On a phone's user agent the shared list came back as a grid and read as "private".)
        fun page(u: String): io.github.prithirajn.readync.net.HttpResponse {
            val r = Http.request("GET", u, mapOf(
                "User-Agent" to DESKTOP_UA,
                "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
                "Accept-Language" to "${region.locale.toLanguageTag()},en;q=0.9",
            ) + amazonMoney(u), timeoutMs = 20_000)
            if (r.code == 503 || r.body.contains("api-services-support@amazon.com") || r.body.contains("Type the characters you see")) {
                throw PriceException("Amazon asked to check this isn't a robot; try again in a minute")
            }
            if (!r.ok) throw PriceException("Amazon answered HTTP ${r.code}")
            return r
        }
        // The list's own address (a short amzn.in link followed first), in list view.
        val listId = Regex("/(?:hz/)?wishlist/(?:ls/|genericItemsPage/)?([A-Z0-9]{10,16})").find(link)?.groupValues?.get(1)
            ?: RX_93.find(runCatching { page(link).url }.getOrDefault(""))?.groupValues?.get(1)
            ?: throw PriceException("That isn't a wish list's address (open the list, then Share › Copy link)")
        val first = page(amz("/hz/wishlist/ls/$listId?viewType=list"))
        val out = LinkedHashMap<String, Wished>()
        var html = first.body
        var pages = 0
        while (true) {
            // Each item: its id, then its name (with the product link), its byline, its price.
            val ids = Regex("""id="itemName_([A-Z0-9]+)"""").findAll(html).map { it.groupValues[1] }.toList()
            if (ids.isEmpty() && pages == 0) {
                // Still the grid: its items have a name, a picture and a price but no format, so a book
                // is told by its ASIN (a printed book's is its ISBN-10).
                val grid = Regex("""(?s)<li[^>]*data-itemId="([A-Z0-9]+)"(.*?)</li>""").findAll(html).mapNotNull { m ->
                    val body = m.groupValues[2]
                    val asin = Regex("/dp/([A-Z0-9]{10})").find(body)?.groupValues?.get(1) ?: return@mapNotNull null
                    if (!RX_79.matches(asin)) return@mapNotNull null
                    val title = Regex("""(?:aria-label|title)="([^"]{2,})"""").find(body)?.groupValues?.get(1)?.let(::unescape) ?: return@mapNotNull null
                    val price = Regex("""a-offscreen">\s*(?:$CUR)?\s*([\d][\d.,]*)""").find(body)?.groupValues?.get(1)?.let(::money)
                    val cover = Regex("""<img[^>]+src="(https[^"]+)"""").find(body)?.groupValues?.get(1)
                    Wished(asin, title, null, null, price, cover)
                }.toList()
                if (grid.isNotEmpty()) return grid
                if (html.contains("signin", true)) throw PriceException("That list is private: make it Public (or Shared) on Amazon, then paste its link again")
            }
            for (id in ids) {
                // The name is the link's title (attributes in either order), else its text.
                val name = Regex("""<a[^>]*id="itemName_$id"[^>]*>""").find(html)?.value
                val titleAttr = name?.let { RX_94.find(it)?.groupValues?.get(1) }
                val title = titleAttr?.takeIf { it.isNotBlank() }?.let(::unescape)
                    ?: Regex("""(?s)id="itemName_$id"[^>]*>([^<]+)<""").find(html)?.groupValues?.get(1)?.let(::unescape) ?: continue
                val href = name?.let { RX_95.find(it)?.groupValues?.get(1) }
                val asin = href?.let { RX_96.find(it)?.groupValues?.get(1) } ?: continue
                val byline = Regex("""(?s)id="item-byline-$id"[^>]*>(.*?)</span>""").find(html)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), " ")?.let(::unescape)?.replace(Regex("\\s+"), " ")
                val format = byline?.let { RX_97.find(it)?.groupValues?.get(1) }
                val bookish = format?.let { RX_98.containsMatchIn(it) } == true
                if (!bookish) continue
                val author = byline.removePrefix("by ")?.substringBefore(" (")?.trim()?.takeIf { it.isNotBlank() }
                val price = Regex("""(?s)id="itemPrice_$id".{0,300}?a-offscreen">\s*(?:$CUR)?\s*([\d][\d.,]*)""").find(html)?.groupValues?.get(1)?.let(::money)
                    ?: Regex("""data-price="([\d.]+)"[^>]*data-itemid="$id"""").find(html)?.groupValues?.get(1)?.let(::money)
                // The item's picture: in its own block (list view puts it before the name), full size.
                val cover = (Regex("""(?s)id="itemImage_$id".{0,400}?src="(https[^"]+)"""").find(html)?.groupValues?.get(1)
                    ?: Regex("""(?s)data-itemId="$id".{0,4000}?<img[^>]+src="(https://m\.media-amazon\.com/images/I/[^"]+)"""").find(html)?.groupValues?.get(1))
                    ?.replace(RX_99, ".")
                out[asin] = Wished(asin, title, author, format, price, cover)
            }
            // More of the list, a page at a time.
            val more = Regex("""name="showMoreUrl"[^>]*value="([^"]+)"""").find(html)?.groupValues?.get(1)
                ?: RX_100.find(html)?.groupValues?.get(1)
            if (more.isNullOrBlank() || ++pages >= 15) break
            html = runCatching { page(if (more.startsWith("/")) amz(unescape(more)) else unescape(more)).body }.getOrNull() ?: break
            Thread.sleep(500)
        }
        return out.values.toList()
    }

    /** What tracking a pasted page did: what to say, whether it worked, and the tracked book's key. */
    data class Tracked(val message: String, val ok: Boolean, val document: String? = null, val title: String? = null)

    /**
     * A book from a pasted shop page: read, matched to your library when it's there (else tracked on
     * its own), followed at that page, looked for at Amazon.in, Bookswagon and Atlantic Books, with
     * [target] as the price you'd buy at. Blocking.
     */
    fun track(store: Store, url: String, target: Double?): Tracked =
        trackPage(store, url, target).also { r -> if (r.ok && r.document != null) lookElsewhere(store, r.document) }

    /**
     * The first half of [track]: the page read and the book tracked at it, at once. The other stores
     * are looked for after, by [lookElsewhere] (so the sheet can close as soon as the book's known).
     */
    fun trackPage(store: Store, url: String, target: Double?): Tracked = runCatching {
        // An Amazon page from another country is read, and tracked, in that country (its money, its shops).
        val pageRegion = io.github.prithirajn.readync.data.Regions.ofAmazon(url.trim())
        val f = inRegion(pageRegion) { identify(url.trim()) }
        val s0 = store.snapshot
        val inLibrary = s0.books.values.firstOrNull { b ->
            (f.isbn != null && b.isbn?.filter { it.isDigit() } == f.isbn) || io.github.prithirajn.readync.sync.Matcher.sameBook(f.title, f.author, b.title ?: "", b.author)
        }
        val key = inLibrary?.document
            ?: s0.priceWatch.values.firstOrNull { w -> (f.isbn != null && w.isbn == f.isbn) || (w.title != null && io.github.prithirajn.readync.sync.Matcher.sameBook(f.title, f.author, w.title, w.author)) }?.document
            ?: ("price:" + java.util.UUID.randomUUID().toString())
        val already = key in s0.priceWatch
        val now = System.currentTimeMillis() / 1000
        store.update { s ->
            val here = (pageRegion ?: io.github.prithirajn.readync.data.Regions.current).code
            // Tracked before in another country: started again in this one (two moneys can't be compared).
            val old = s.priceWatch[key]?.let { o -> if (o.region == here) o else o.copy(region = here, history = emptyList(), links = emptyMap(), pinned = emptySet(), choices = emptyMap(), base = null, told = null) }
            val w = (old ?: PriceWatch(key, since = now, region = here)).copy(
                title = old?.title ?: inLibrary?.displayTitle ?: f.title, author = old?.author ?: inLibrary?.author ?: f.author,
                // The page's ISBN is the edition you're after (a library book may be another printing).
                isbn = f.isbn ?: old?.isbn ?: inLibrary?.isbn, cover = old?.cover ?: inLibrary?.coverUrl ?: f.cover,
                links = (old?.links ?: emptyMap()) + (f.store to f.url), pinned = (old?.pinned ?: emptySet()) + f.store,
                history = ((old?.history ?: emptyList()).filter { it.store != f.store } + f.points).takeLast(400),
                target = target ?: old?.target, told = null,
            )
            s.copy(priceWatch = s.priceWatch + (key to w))
        }
        val title = inLibrary?.displayTitle ?: f.title
        val msg = when {
            already -> "Already tracking “$title”: now followed at ${shop(f.store)?.name ?: f.store} too"
            inLibrary != null -> "Tracking “$title” (from your library)"
            else -> "Tracking “$title”"
        }
        Tracked(msg, true, key, title)
    }.getOrElse { Tracked(it.message ?: "Couldn't read that page", false) }

    /** The second half of [track]: the book's details filled in and the other stores looked at now. */
    fun lookElsewhere(store: Store, key: String) {
        fillInWatch(store, key)
        refresh(store, force = key)
    }

    // ---- keeping watch ----

    /**
     * Looks at a few watched books' prices (the longest since looked at first, each at most every
     * [EVERY_SEC]), keeping what's found. Blocking; spread over syncs so the stores aren't asked much.
     */
    fun refresh(store: Store, force: String? = null, perRun: Int = 5) {
        val now = System.currentTimeMillis() / 1000
        val s0 = store.snapshot
        val due = if (force != null) listOfNotNull(s0.priceWatch[force])
            else s0.priceWatch.values.filter { now - it.checkedAt >= EVERY_SEC }.sortedBy { it.checkedAt }.take(perRun)
        for (w0 in due) {
            fillInWatch(store, w0.document)
            val w = store.snapshot.priceWatch[w0.document] ?: continue
            val book = w.book(store.snapshot) ?: continue
            val (points, problems) = runCatching { check(book, w, now) }.getOrElse { emptyList<PricePoint>() to listOf(it.message ?: "couldn't check") }
            val found2 = lastListings().filterValues { it.isNotEmpty() }
            // A print price under 40% of every other store's is a misread (another product's price,
            // an EMI…), not a deal: kept without a price, so it neither leads nor sets off an alert.
            val others = points.filter { it.price != null && it.inStock && it.format != "Kindle" }
            // Followed from a shop's page: another shop's price far from that page's is another edition's,
            // shown as not found there (its editions stay to choose from) and its page let go.
            val anchor = anchorOf(w, points)
            val offBand = points.filter { it.store !in w.pinned && outOfBand(it, anchor) }.map { it.store }.toSet()
            val points2 = points.map { p ->
                val rest = others.filter { it.store != p.store }.mapNotNull { it.price }
                if (p.store in offBand && p.format != "Kindle") p.copy(price = null, mrp = null, inStock = false, url = null, title = null)
                else if (p.price != null && p.format != "Kindle" && rest.isNotEmpty() && p.price < rest.min() * 0.4 && anchor == null) p.copy(price = null, inStock = false) else p
            }
            store.update { s ->
                val cur = s.priceWatch[w.document] ?: return@update s
                // Pages the stores were found at are kept, so next time goes straight there; a kept page
                // that turned out to be another book is let go, with the prices read from it.
                val wrong = points.filter { it.url == "drop" }.map { it.store }.toSet() + offBand
                val found = points2.filter { it.url != null && it.url != "drop" && it.price != null && it.format != "Kindle" }
                val links = (cur.links - wrong) + found.filter { it.store !in cur.pinned }.associate { it.store to it.url!! }
                // A store now followed at another page (the right edition found, in place of the one followed
                // before): what the old page's prices were aren't this book's, so they go ("lowest seen ₹360"
                // was the paperback's, under the collector's hardcover).
                val moved = found.filter { it.store !in cur.pinned && cur.links[it.store] != null && cur.links[it.store] != it.url }.associate { it.store to it.url }
                // Earlier misreads (a price under 40% of every other store's at the same check) are let go too.
                val byCheck = cur.history.groupBy { it.at }
                val keep = cur.history.filter { h ->
                    val rest = byCheck[h.at].orEmpty().filter { it.store != h.store && it.price != null && it.inStock && it.format != "Kindle" }.mapNotNull { it.price }
                    h.price == null || h.format == "Kindle" || rest.isEmpty() || h.price >= rest.min() * 0.4
                }.filter { h ->
                    h.store !in wrong && !(h.store !in cur.pinned && outOfBand(h, anchor)) && !(h.store in moved && h.url != null && h.url != moved[h.store]) && (h.store in cur.pinned || h.title == null || (if (h.store == "bookswagon") loose { matches(book, h.title, h.url?.let { u -> RX_33.find(u)?.groupValues?.get(1) }) } else matches(book, h.title, h.url?.let { u -> RX_33.find(u)?.groupValues?.get(1) })))
                }
                val history = (keep + points2.map { if (it.url == "drop") it.copy(url = null) else it }).takeLast(400)
                // Prices let go as another book's: the starting price worked out again without them.
                val base = (if (keep.size < cur.history.size) null else cur.base) ?: PriceWatch.settledStart(history, now)
                s.copy(priceWatch = s.priceWatch + (w.document to cur.copy(
                    history = history, base = base,
                    checkedAt = now, links = links, choices = cur.choices + found2,
                    error = problems.takeIf { it.isNotEmpty() && points.none { p -> p.price != null } }?.joinToString("; "),
                )))
            }
            // Followed from a shop's page: the picture from that edition's own page (the page followed,
            // else a shop at the same ISBN), not Google Books' (often another edition's) or another shop's.
            store.snapshot.priceWatch[w.document]?.takeIf { it.pinned.isNotEmpty() && (it.coverFrom == null || it.cover?.contains("blackwells.co.uk") == true) }?.let { cur ->
                runCatching { exactCover(cur) }.getOrNull()?.let { (from, pic) ->
                    store.update { s -> s.priceWatch[w.document]?.let { c -> s.copy(priceWatch = s.priceWatch + (w.document to c.copy(cover = pic, coverFrom = from))) } ?: s }
                }
            }
            // Still no picture (none on Google Books or Open Library): the one on the store pages just found.
            if (store.snapshot.books[w.document]?.coverUrl == null) store.snapshot.priceWatch[w.document]?.takeIf { it.cover == null }?.let { cur ->
                runCatching { storeCover(cur) }.getOrNull()?.let { pic ->
                    store.update { s -> s.priceWatch[w.document]?.let { c -> s.copy(priceWatch = s.priceWatch + (w.document to c.copy(cover = c.cover ?: pic))) } ?: s }
                }
            }
        }
    }

    /** [fillIn] for one tracked book that isn't in the library (a library book has its own details). */
    private fun fillInWatch(store: Store, key: String) {
        val w = store.snapshot.priceWatch[key] ?: return
        if (key in store.snapshot.books) return
        val filled = runCatching { fillIn(w) }.getOrNull() ?: return
        if (filled != w) store.update { s -> s.priceWatch[key]?.let { cur -> s.copy(priceWatch = s.priceWatch + (key to cur.copy(title = filled.title, author = filled.author, cover = filled.cover))) } ?: s }
    }

    /** At most this often per book on its own (twice a day). */
    const val EVERY_SEC = 12 * 3600L

    /**
     * Drops worth saying: under your price, or 10% or more under the lowest seen before, and not
     * said already at this price or lower. Marks them said.
     */
    /**
     * Watched books newly on sale at a shop: sold out there at its check before, or not listed there
     * at all (that shop was looked in and didn't have it), and on sale there now; whatever the other
     * shops had meanwhile (in stock at Amazon, sold out or missing at Bookswagon: the alert is for
     * Bookswagon). A shop never looked in before (one the app has only just started following) doesn't
     * count. Each shop's arrival comes up once. [Triple.third] says which: "back" or "new".
     */
    /**
     * Watched books back on sale worth telling you about (5 Dec): one that no shop had in stock
     * coming back at any shop, or a shop that hadn't got it (sold out there, or not listed) now
     * selling it under the price it started at ([PriceWatch.start]). A shop merely restocking at
     * its old price, while others had it all along, isn't news. Each check is told once.
     */
    fun newRestocks(store: Store): List<Restock> {
        // (11 Dec: "back" needs it gone from every shop for the last checks; a shop's first listing
        // needs to be 10% under the starting price, not any amount.)
        val s = store.snapshot
        val out = ArrayList<Restock>()
        val told = HashMap<String, String>()
        for (w in s.priceWatch.values) {
            val pts = w.history.filter { it.format != "Kindle" }
            val last = pts.maxOfOrNull { it.at } ?: continue
            val key = "restock.${w.document}"
            // Told about this check already (the app and the background job both ask).
            if (s.extras[key] == last.toString()) continue
            // Each shop's newest reading before this check (shops are read on their own at times: a page you shared).
            val before = pts.filter { it.at < last }.groupBy { it.store }.mapValues { (_, ps) -> val at = ps.maxOf { it.at }; ps.filter { it.at == at } }
            if (before.isEmpty()) continue
            val nowPts = pts.filter { it.at == last }
            val inStockBefore = before.filterValues { ps -> ps.any { it.inStock && it.price != null } }.keys
            val now = nowPts.filter { it.inStock && it.price != null }
            val book = w.book(s) ?: continue
            // "Back" only if it really was gone: no shop in stock at any of the last three checks (one
            // failed read of a shop's page isn't the book disappearing), with two checks at least.
            val earlierChecks = pts.map { it.at }.filter { it < last }.distinct().sortedDescending().take(3)
            val goneEverywhere = earlierChecks.size >= 2 && pts.none { it.at in earlierChecks && it.inStock && it.price != null }
            val pick = if (inStockBefore.isEmpty()) (if (goneEverywhere) now.minByOrNull { it.price!! } else null)
                // A shop newly selling it is news only well under (10%) the price it started at.
                else w.start?.let { base -> now.filter { it.store !in inStockBefore && it.price!! <= base * 0.9 }.minByOrNull { it.price!! } }
            if (pick == null) continue
            // Sold out there before (its page known) or not listed there at all (looked for, not found).
            val firstTime = before[pick.store].orEmpty().none { it.url != null || it.title != null }
            out += Restock(book, pick, firstTime, w.document)
            told[key] = last.toString()
        }
        if (told.isNotEmpty()) store.update { st -> st.copy(extras = st.extras + told) }
        return out
    }

    /** A watched book on sale at a shop: again ([firstTime] false) or the first time it's there; [watch] is its price watch's key. */
    data class Restock(val book: Book, val at: PricePoint, val firstTime: Boolean, val watch: String)

    /** Watched books now under your price or well under what they were: (book, its best price now, its price watch's key). */
    fun newDrops(store: Store): List<Triple<Book, PricePoint, String>> {
        val out = ArrayList<Triple<Book, PricePoint, String>>()
        store.update { s ->
            var watch = s.priceWatch
            for ((doc, w) in s.priceWatch) {
                val best = w.best ?: continue
                val p = best.price ?: continue
                val earlier = w.history.filter { it.at < best.at && it.inStock }.mapNotNull { it.price }.minOrNull()
                val under = w.target?.let { p <= it } == true
                val fell = earlier != null && p <= earlier * 0.9
                if ((under || fell) && (w.told == null || p < w.told)) {
                    w.book(s)?.let { out += Triple(it, best, doc) }
                    watch = watch + (doc to w.copy(told = p))
                }
            }
            s.copy(priceWatch = watch)
        }
        return out
    }
}
