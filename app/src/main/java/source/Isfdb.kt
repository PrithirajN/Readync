package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.IsfdbFacts
import io.github.prithirajn.readync.net.Http
import java.util.Collections

/**
 * A book's series and awards from ISFDB, the Internet Speculative Fiction Database (15 Dec), asked
 * from the phone. ISFDB's web API finds the book by its ISBN; series and awards are only on its web
 * pages, so the publication's page and then the title's page are read ([IsfdbPages]). Four
 * requests at most a book, a second and a half apart, and only when you open the book's page:
 * ISFDB asks crawlers to go very slowly, so nothing here runs over your whole library. Its search
 * pages are never used (its robots.txt asks that they aren't), so a book with no ISBN isn't looked up.
 */
object Isfdb {
    const val NAME = "ISFDB"
    private const val BASE = "https://www.isfdb.org/cgi-bin"
    private const val GAP_MS = 1_500L
    private const val DAY = 86_400L
    /** A book ISFDB has is asked again after this long (a new award, a series renamed). */
    private const val FOUND_DAYS = 120L
    /** A book it hasn't: after this long (most of these aren't SF, fantasy or horror at all). */
    private const val MISSING_DAYS = 60L
    private const val UA = "Readync (Android reading app; one book at a time)"

    private val lock = Any()
    private var last = 0L
    private val asking: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun titleUrl(titleId: String) = "$BASE/title.cgi?$titleId"

    /** Whether to ask ISFDB again about a book, given what it said last time. */
    fun needs(i: IsfdbFacts?, now: Long): Boolean = i == null || now - i.at >= (if (i.found) FOUND_DAYS else MISSING_DAYS) * DAY

    /** The page at [url], a second and a half after the last one; null when it couldn't be read. */
    private fun get(url: String): String? {
        synchronized(lock) {
            val wait = last + GAP_MS - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            last = System.currentTimeMillis()
        }
        return Http.bytes(url, maxBytes = 3_000_000, headers = mapOf("User-Agent" to UA), timeoutMs = 20_000)?.let(IsfdbPages::decode)
    }

    /**
     * What ISFDB says of the book with [isbn]: found with its series and awards, or not found.
     * Null when ISFDB couldn't be reached, so it's asked again next time the page opens.
     */
    fun lookup(isbn: String, now: Long): IsfdbFacts? {
        val clean = IsfdbPages.cleanIsbn(isbn) ?: return null
        if (!asking.add(clean)) return null
        try {
            var pub: IsfdbPages.Pub? = null
            for (i in listOfNotNull(clean, IsfdbPages.isbn10(clean)).distinct()) {
                val xml = get("$BASE/rest/getpub.cgi?$i") ?: return null
                pub = IsfdbPages.pubs(xml).firstOrNull()
                if (pub != null) break
            }
            pub ?: return IsfdbFacts(found = false, at = now)
            val pubPage = get("$BASE/pl.cgi?${pub.record}") ?: return null
            val titleId = IsfdbPages.titleId(pubPage, pub.title) ?: return IsfdbFacts(found = true, at = now)
            val onPub = IsfdbPages.seriesOnPub(pubPage, titleId)
            val page = IsfdbPages.titlePage(get(titleUrl(titleId)) ?: return null)
            return IsfdbFacts(
                found = true,
                titleId = titleId,
                series = page.series ?: onPub?.first,
                seriesNumber = if (page.series != null) page.seriesNumber ?: onPub?.second?.takeIf { onPub.first == page.series } else onPub?.second,
                awards = page.awards,
                at = now,
            )
        } finally {
            asking.remove(clean)
        }
    }
}
