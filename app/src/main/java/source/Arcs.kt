package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.sync.ManualBooks
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.util.Html
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/**
 * Advance review copies (22 Dec 2026, his ask: "bring NetGalley and other ARC reading sites"): your
 * shelf on NetGalley, Edelweiss+, BookSirens and Booksprout, read from the site's own pages while
 * you're signed in there (in a window here, so your password goes only to them; none of these sites
 * has an API for readers). Each ARC becomes a book on Want to read with its dates kept beside it:
 * when it archives (NetGalley), when your review is due (BookSirens, Booksprout), when it's
 * published, and whether you've sent feedback. Only ever read; nothing is sent to these sites.
 *
 * Kept in extras: `arc.<doc>` = JSON (site, url, archive/due/pub as epoch days, feedback, at),
 * `arc.on.<site>` = "1" (read it again every 12 h), `arc.at.<site>`, `arc.out.<site>` (signed out),
 * `arc.ratio.<site>` = "percent|approved|sent", `arc.told.<doc>` (reminder sent for that deadline).
 *
 * Built without accounts on these sites: the page shapes are read loosely (the book links each site
 * uses, and dates and words near them), so it's marked beta until seen against real shelves.
 */
object Arcs {
    enum class Site(val key: String, val title: String, val start: String, val shelf: String, val link: Regex, val host: String) {
        NETGALLEY(
            "netgalley", "NetGalley", "https://www.netgalley.com/auth/login?redirectTo=%2Fbookshelf", "https://www.netgalley.com/bookshelf",
            Regex("""href="((?:https?://(?:www\.)?netgalley\.(?:com|co\.uk))?/(?:catalog/book|book)/(\d+)[^"]*)""", RegexOption.IGNORE_CASE), "netgalley",
        ),
        EDELWEISS(
            "edelweiss", "Edelweiss+", "https://www.edelweiss.plus/", "https://www.edelweiss.plus/#reviewCopies",
            Regex("""href="([^"]*[#?&]sku=(\d{6,})[^"]*)""", RegexOption.IGNORE_CASE), "edelweiss",
        ),
        BOOKSIRENS(
            "booksirens", "BookSirens", "https://booksirens.com/login", "https://booksirens.com/reader/books",
            Regex("""href="((?:https?://(?:www\.)?booksirens\.com)?/book/([A-Z0-9]{5,10})[^"]*)""", RegexOption.IGNORE_CASE), "booksirens",
        ),
        BOOKSPROUT(
            "booksprout", "Booksprout", "https://booksprout.co/login", "https://booksprout.co/reviewer/my-arcs",
            Regex("""href="((?:https?://(?:www\.)?booksprout\.co)?/reviewer/review-copy/(?:view/)?(\d+)[^"]*)""", RegexOption.IGNORE_CASE), "booksprout",
        ),
        ;
        val origin: String get() = Regex("https?://[^/]+").find(shelf)!!.value
        companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
    }

    /** One ARC on your shelf there. Dates are epoch days. */
    data class Item(
        val site: Site, val id: String, val url: String, val title: String,
        val author: String? = null, val cover: String? = null,
        val archive: Long? = null, val due: Long? = null, val pub: Long? = null,
        val feedback: Boolean = false,
        /** From your shelf's history (Feedback Sent, Will Not Give Feedback), not what's waiting now. */
        val past: Boolean = false,
        /** "Will Not Give Feedback": you set it aside. */
        val dnf: Boolean = false,
    )

    data class Shelf(val items: List<Item>, val ratio: Int? = null, val approved: Int? = null, val sent: Int? = null)

    /** What's kept beside a book that came from an ARC site. */
    data class Info(val site: Site, val url: String, val archive: Long?, val due: Long?, val pub: Long?, val feedback: Boolean) {
        /** The date that matters most: your review due, else when it archives. */
        val deadline: Long? get() = due ?: archive
    }

    fun key(doc: String) = "arc.$doc"
    fun onKey(site: Site) = "arc.on.${site.key}"
    fun atKey(site: Site) = "arc.at.${site.key}"
    fun outKey(site: Site) = "arc.out.${site.key}"
    fun ratioKey(site: Site) = "arc.ratio.${site.key}"
    fun toldKey(doc: String) = "arc.told.$doc"

    fun info(s: Snapshot, doc: String): Info? = s.extras[key(doc)]?.let { raw ->
        runCatching {
            val o = JSONObject(raw)
            Info(
                Site.of(o.optString("s")) ?: return null, o.optString("u"),
                o.optLong("a", -1).takeIf { it >= 0 }, o.optLong("d", -1).takeIf { it >= 0 }, o.optLong("p", -1).takeIf { it >= 0 },
                o.optBoolean("f", false),
            )
        }.getOrNull()
    }

    fun all(s: Snapshot): Map<String, Info> = s.extras.keys.asSequence()
        .filter { it.startsWith("arc.") && it.count { ch -> ch == '.' } >= 1 && !it.startsWith("arc.on.") && !it.startsWith("arc.at.") && !it.startsWith("arc.out.") && !it.startsWith("arc.ratio.") && !it.startsWith("arc.told.") }
        .mapNotNull { k -> val doc = k.removePrefix("arc."); if (doc in s.books) info(s, doc)?.let { doc to it } else null }
        .toMap()

    fun linked(s: Snapshot): List<Site> = Site.entries.filter { s.extras[onKey(it)] == "1" }

    fun ratio(s: Snapshot, site: Site): Triple<Int?, Int?, Int?>? = s.extras[ratioKey(site)]?.split('|')?.takeIf { it.size == 3 }?.let { p ->
        Triple(p[0].toIntOrNull(), p[1].toIntOrNull(), p[2].toIntOrNull())
    }

    // ---- reading a shelf page ----

    /** Is this your shelf (not the sign-in page it sends you back to)? */
    fun onShelf(site: Site, url: String?, html: String): Boolean {
        val u = url ?: return false
        if (site.host !in u) return false
        if (SiteReading.signedOut(html)) return false
        return when (site) {
            Site.NETGALLEY -> "/bookshelf" in u || "/shelf" in u
            Site.EDELWEISS -> "reviewCopies" in u || "review-copies" in u.lowercase() || "drc" in u.lowercase()
            Site.BOOKSIRENS -> "/reader" in u || "/my" in u
            Site.BOOKSPROUT -> "/reviewer" in u && "/review-copy/" !in u
        }
    }

    private val IMG = Regex("""<img[^>]*\ssrc="([^"]+)"[^>]*>""", RegexOption.IGNORE_CASE)
    private val ALT = Regex("""\salt="([^"]{2,200})"""", RegexOption.IGNORE_CASE)
    private val ANCHOR_TEXT = Regex("""^[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val BY = Regex("""\b[Bb]y\s+([A-Z][\p{L}.'\- ]{2,60}?)\s*(?=(?i:archiv|publi|pub\b|release|review|due|feedback|request|approved|download|read\b|give)|[|·,(]|$)""")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val DATE = """(\d{4}-\d{2}-\d{2}|\d{1,2}/\d{1,2}/\d{2,4}|[A-Za-z]{3,9}\.?\s+\d{1,2}(?:st|nd|rd|th)?,?\s+\d{4}|\d{1,2}(?:st|nd|rd|th)?\s+[A-Za-z]{3,9}\.?,?\s+\d{4})"""
    private val ARCHIVE = Regex("""(?i)\barchiv\w*(?:\s+(?:on|date|by))?\s*:?\s*$DATE""")
    private val DUE = Regex("""(?i)\b(?:review\s+)?(?:due|deadline|review\s+by)(?:\s+(?:on|date|by))?\s*:?\s*$DATE""")
    private val PUB = Regex("""(?i)\b(?:pub(?:lication|lishes|lished|\.)?\s*(?:date|on)?|release(?:s|d)?\s*(?:date|on)?)\s*:?\s*$DATE""")
    private val SENT = Regex("""(?i)\b(?:feedback\s+sent|review\s+(?:sent|submitted|complete[d]?|posted)|reviewed\s+on|you\s+reviewed)\b""")
    private val RATIO = Regex("""(?i)feedback\s+ratio[^0-9]{0,60}(\d{1,3})\s*%""")
    private val APPROVED = Regex("""(?i)(\d{1,5})\s*approved\b|\bapproved[^0-9<]{0,20}(\d{1,5})""")
    private val SENT_COUNT = Regex("""(?i)(\d{1,5})\s*feedback\s+sent\b|\bfeedback\s+sent[^0-9<]{0,20}(\d{1,5})""")
    private val TAG = Regex("<[^>]+>")

    /** Turns "Jan 14, 2027", "14 January 2027", "2027-01-14" or "1/14/2027" into an epoch day. */
    fun day(text: String): Long? {
        val t = text.trim().replace(Regex("(\\d)(st|nd|rd|th)"), "$1").replace(",", " ").replace(".", " ").replace(Regex("\\s+"), " ")
        Regex("""^(\d{4})-(\d{2})-(\d{2})$""").find(t)?.let { m -> return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()).toEpochDay() }.getOrNull() }
        Regex("""^(\d{1,2})/(\d{1,2})/(\d{2,4})$""").find(t)?.let { m ->
            val y = m.groupValues[3].toInt().let { if (it < 100) 2000 + it else it }
            return runCatching { LocalDate.of(y, m.groupValues[1].toInt(), m.groupValues[2].toInt()).toEpochDay() }.getOrNull()
        }
        val parts = t.split(' ')
        if (parts.size == 3) {
            val (a, b, c) = parts
            val month = { w: String -> MONTHS.indexOf(w.lowercase().take(3)).takeIf { it >= 0 }?.plus(1) }
            val y = c.toIntOrNull() ?: return null
            month(a)?.let { mo -> b.toIntOrNull()?.let { d -> return runCatching { LocalDate.of(y, mo, d).toEpochDay() }.getOrNull() } }
            month(b)?.let { mo -> a.toIntOrNull()?.let { d -> return runCatching { LocalDate.of(y, mo, d).toEpochDay() }.getOrNull() } }
        }
        return null
    }

    /** Your ARCs on the page: each book link, with the title, cover and dates found near it. */
    fun parse(site: Site, html: String): Shelf {
        val hits = site.link.findAll(html).toList()
        val items = LinkedHashMap<String, Item>()
        hits.forEachIndexed { i, m ->
            val id = m.groupValues[2]
            // The book's own stretch of the page: from just before its link to the next book's.
            val from = (m.range.first - 1200).coerceAtLeast(hits.getOrNull(i - 1)?.range?.last ?: 0)
            val to = (hits.getOrNull(i + 1)?.range?.first ?: html.length).coerceAtMost(m.range.last + 2500)
            val block = html.substring(from, to.coerceAtLeast(from))
            // Dates, author and "feedback sent" from the link onward (what's before it belongs to the page
            // header or the book above); the cover may sit just before the link.
            val text = Html.text(html.substring(m.range.first, to.coerceAtLeast(m.range.first)).replace(TAG, " ")).replace(Regex("\\s+"), " ")
            val linkText = ANCHOR_TEXT.find(html.substring(m.range.last + 1, (m.range.last + 600).coerceAtMost(html.length)))
                ?.groupValues?.get(1)?.let { Html.text(it.replace(TAG, " ")).trim() }.orEmpty()
            val img = IMG.find(block)
            val alt = img?.value?.let { ALT.find(it)?.groupValues?.get(1) }?.let { Html.text(it).trim() }
                ?.removePrefix("Cover of ")?.removePrefix("cover of ")?.removeSuffix(" cover")
            val title = linkText.takeIf { it.length in 2..200 && !it.equals("view", true) && !it.contains("give feedback", true) }
                ?: alt?.takeIf { it.length in 2..200 } ?: return@forEachIndexed
            val prev = items[id]
            val url = m.groupValues[1].let { if (it.startsWith("http")) it else site.origin + (if (it.startsWith("/")) "" else "/") + it }
            items[id] = Item(
                site, id, url.substringBefore('"'), prev?.title?.takeIf { it.length >= title.length } ?: title,
                author = prev?.author ?: BY.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.length in 3..60 },
                cover = prev?.cover ?: img?.groupValues?.get(1)?.takeIf { it.startsWith("http") && !it.endsWith(".svg") },
                archive = prev?.archive ?: ARCHIVE.find(text)?.groupValues?.get(1)?.let(::day),
                due = prev?.due ?: DUE.find(text)?.groupValues?.get(1)?.let(::day),
                pub = prev?.pub ?: PUB.find(text)?.groupValues?.get(1)?.let(::day),
                feedback = (prev?.feedback ?: false) || SENT.containsMatchIn(text),
            )
        }
        val plain = Html.text(html.replace(TAG, " ")).replace(Regex("\\s+"), " ")
        fun num(r: Regex) = r.find(plain)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
        return Shelf(items.values.toList(), ratio = num(RATIO)?.takeIf { it in 0..100 }, approved = num(APPROVED), sent = num(SENT_COUNT))
    }

    // ---- your shelf's history ----

    /** Which part of the shelf a page is: what's waiting, feedback sent, or set aside. */
    enum class Part { WAITING, SENT, SET_ASIDE }

    private val SECTION = Regex("""<a[^>]*href="([^"#]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /**
     * The shelf's other parts, as the page links to them (22 Dec: past ARCs): NetGalley's "Feedback
     * Sent" and "Not Active" (where "Will Not Give Feedback" books go), and any later pages of each.
     * Pending, declined and archived-before-download books there are left out: never read.
     */
    fun parts(site: Site, html: String): List<Pair<String, Part>> {
        if (site != Site.NETGALLEY) return emptyList()
        val out = LinkedHashMap<String, Part>()
        for (m in SECTION.findAll(html)) {
            val words = Html.text(m.groupValues[2].replace(TAG, " ")).trim().lowercase()
            val part = when {
                words.startsWith("feedback sent") -> Part.SENT
                words.startsWith("not active") || words.contains("will not give feedback") -> Part.SET_ASIDE
                else -> null
            } ?: continue
            val href = Html.text(m.groupValues[1])
            val url = if (href.startsWith("http")) href else site.origin + (if (href.startsWith("/")) "" else "/") + href
            if (site.host in url) out.putIfAbsent(url, part)
        }
        return out.entries.map { it.key to it.value }
    }

    private val NEXT = Regex("""<a[^>]*href="([^"#]+)"[^>]*(?:rel="next"|aria-label="next[^"]*"|class="[^"]*next[^"]*")[^>]*>""", RegexOption.IGNORE_CASE)

    /** The next page of a long part of the shelf, when the page links one. */
    fun nextPage(site: Site, html: String): String? = NEXT.find(html)?.groupValues?.get(1)?.let { Html.text(it) }
        ?.let { if (it.startsWith("http")) it else site.origin + (if (it.startsWith("/")) "" else "/") + it }

    /** The items of a page from that [part]: feedback sent ones marked so; set-aside ones as DNF; the rest of Not Active left out. */
    fun inPart(items: List<Item>, part: Part, html: String): List<Item> = when (part) {
        Part.WAITING -> items
        Part.SENT -> items.map { it.copy(feedback = true, past = true) }
        Part.SET_ASIDE -> {
            val text = Html.text(html.replace(TAG, " ")).lowercase()
            val starts = items.map { text.indexOf(it.title.lowercase()) }.filter { it >= 0 }.sorted()
            items.filter { it.feedback.not() }.mapNotNull { it ->
                // Only books you were given and chose not to review; requests never approved aren't ARCs you had.
                val at = text.indexOf(it.title.lowercase()).takeIf { i -> i >= 0 } ?: return@mapNotNull null
                // Its own stretch: up to the next book's title.
                val end = (starts.firstOrNull { p -> p > at } ?: text.length).coerceAtMost(at + 600)
                val near = text.substring(at, end)
                if ("will not give feedback" in near || "won't give feedback" in near) it.copy(past = true, dnf = true) else null
            }
        }
    }

    // ---- into the library ----

    /**
     * Each ARC as a book: one already here (same title) gets the ARC's dates beside it; a new one comes
     * in on Want to read with its cover. Returns how many were new.
     */
    fun bringIn(
        store: Store, site: Site, shelf: Shelf, nowMs: Long = System.currentTimeMillis(),
        /** For past ARCs not in your library: brought in from a tracker that has them (with your dates, rating and review), by ARC id → document. */
        fromTrackers: (List<Item>) -> Map<String, String> = { emptyMap() },
    ): Int {
        var added = 0
        fun here(s: Snapshot, it: Item): String? {
            val base = Matcher.baseTitle(it.title)
            return all(s).entries.firstOrNull { e -> e.value.url == it.url }?.key
                ?: s.books.values.firstOrNull { b -> b.title != null && (Matcher.baseTitle(b.title) == base || Matcher.sameBook(it.title, it.author, b.title, b.author)) }?.document
        }
        // Past ARCs (already read) not here yet: from a tracker that has them first, so nothing is sent
        // there again (no second "Read", no second review).
        val fromThere = shelf.items.filter { it.past && here(store.snapshot, it) == null }.takeIf { it.isNotEmpty() }
            ?.let { runCatching { fromTrackers(it) }.getOrDefault(emptyMap()) }.orEmpty()
        for (it in shelf.items) {
            val s = store.snapshot
            // Already kept for this ARC (by its page), else a book of the same title.
            val doc = here(s, it) ?: fromThere[it.id]?.takeIf { d -> d in s.books } ?: runCatching {
                // A past one found nowhere: read (or set aside) on an unknown day, held, sent nowhere until
                // you pick it. One waiting now: on Want to read.
                val status = when { !it.past -> ReadStatus.TO_READ; it.dnf -> ReadStatus.DNF; else -> ReadStatus.FINISHED }
                ManualBooks.add(store, ManualBooks.Pick(title = it.title, author = it.author, coverUrl = it.cover, status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else 0.0), nowMs)
                    .also { d ->
                        store.update { x ->
                            x.books[d]?.let { b ->
                                x.copy(books = x.books + (d to if (it.past) b.copy(status = status, held = true, startedAt = null, finishedAt = null) else b.copy(status = ReadStatus.TO_READ, startedAt = null)))
                            } ?: x
                        }
                        added++
                    }
            }.getOrNull() ?: continue
            val o = JSONObject().put("s", site.key).put("u", it.url).put("at", nowMs / 1000)
            it.archive?.let { v -> o.put("a", v) }; it.due?.let { v -> o.put("d", v) }; it.pub?.let { v -> o.put("p", v) }
            o.put("f", it.feedback)
            store.update { x -> x.copy(extras = x.extras + (key(doc) to o.toString())) }
        }
        store.update { x ->
            var e = x.extras + (onKey(site) to "1") + (atKey(site) to (nowMs / 1000).toString()) - outKey(site)
            if (shelf.ratio != null || shelf.approved != null) e = e + (ratioKey(site) to "${shelf.ratio ?: ""}|${shelf.approved ?: ""}|${shelf.sent ?: ""}")
            x.copy(extras = e)
        }
        return added
    }

    /** Stops reading that site; the books and their dates stay. */
    fun unlink(store: Store, site: Site) = store.update { x -> x.copy(extras = x.extras - onKey(site) - atKey(site) - outKey(site)) }

    // ---- what's due ----

    fun today(): Long = LocalDate.now(ZoneId.systemDefault()).toEpochDay()

    /** ARCs whose deadline is within [days] (or past), not finished-and-reviewed, soonest first. */
    fun dueSoon(s: Snapshot, days: Int = 7, today: Long = today()): List<Pair<String, Info>> =
        all(s).entries.filter { (doc, i) ->
            val d = i.deadline ?: return@filter false
            val b = s.books[doc] ?: return@filter false
            !i.feedback && b.status != ReadStatus.DNF && d - today <= days && today - d <= 60
        }.map { it.key to it.value }.sortedBy { it.second.deadline }

    /** Finished, but feedback not sent yet. */
    fun waitingFeedback(s: Snapshot): List<String> = all(s).filter { (doc, i) -> !i.feedback && s.books[doc]?.status == ReadStatus.FINISHED }.keys.toList()

    /** "archives 14 Jan" / "review due in 5 days" / "overdue by 2 days". */
    fun when_(i: Info, today: Long = today()): String? {
        val d = i.deadline ?: return null
        val what = if (i.due != null) "review due" else "archives"
        val left = d - today
        return when {
            left < 0 -> if (i.due != null) "review overdue by ${-left} day${if (left == -1L) "" else "s"}" else "archived"
            left == 0L -> "$what today"
            left == 1L -> "$what tomorrow"
            left <= 14 -> "$what in $left days"
            else -> "$what " + LocalDate.ofEpochDay(d).let { "${it.dayOfMonth} ${it.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())}" }
        }
    }
}
