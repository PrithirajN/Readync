package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.util.Markdown
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.CookieJar
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.util.Html
import io.github.prithirajn.readync.util.str

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("href=\"/profile/([^\"/?]+)\"")
private val RX_2 = Regex("Format:\\s*[^<]*audio", RegexOption.IGNORE_CASE)
private val RX_3 = Regex("(\\d+) pages")
private val RX_4 = Regex("<img[^>]+src=\"(https://[^\"]+)\"")
private val RX_5 = Regex("first pub\\s+(\\d{4})", RegexOption.IGNORE_CASE)
private val RX_6 = Regex("format:\\s*([A-Za-z][A-Za-z ]*?)\\s*(?:[•·|]|first pub|\\d|$)", RegexOption.IGNORE_CASE)
private val RX_7 = Regex("(\\d\\.\\d{1,2})\\s*(?:average|avg)", RegexOption.IGNORE_CASE)
private val RX_8 = Regex("([\\d,.]+[kKmM]?)\\s+reviews?\\b")
private val RX_9 = Regex("average-star-rating[^>]*>\\s*([0-9](?:\\.[0-9]+)?)")
private val RX_10 = Regex("edit-progress[^>]*>\\s*<div[^>]*style=\"width:\\s*(\\d+)%\"")
private val RX_10_DEEP = Regex("class=\"[^\"]*edit-progress[^\"]*\"[^>]*>(?:(?!</button>).)*?style=\"width:\\s*(\\d+)%", RegexOption.DOT_MATCHES_ALL)
private val RX_11 = Regex("name=\"review\\[explanation\\]\"[^>]*value=\"([^\"]*)\"")
// A read's edit link: "/edit-read-instance-from-book?book_id=…&read_instance_id=…" (Dec 2026), or the older "/read_instances/<id>/edit".
private val RX_12 = Regex("href=\"(/edit-read-instance-from-book\\?[^\"]*|/read_instances/[^\"/?]+/edit[^\"]*)\"")
private val RX_12_ID = Regex("read_instance_id=(\\d+)|/read_instances/(\\d+)/edit")
private val RX_13 = Regex("href=\"(/read_instances/new[^\"]*)\"")
private val RX_14 = Regex("(^|[\\[_])day\\b|day\\]")
private val RX_15 = Regex("""(?i)name\s*=\s*["'][^"']*(day|month|year)""")
private val RX_16 = Regex("""(?is)<input\b((?:[^"'>]|"[^"]*"|'[^']*')*)>""")
private val RX_17 = Regex("""(?i)\bchecked\b""")
private val RX_18 = Regex("""(?is)<select\b((?:[^"'>]|"[^"]*"|'[^']*')*)>(.*?)</select>""")
private val RX_19 = Regex("""(?i)\bselected\b""")
private val RX_20 = Regex("""(?is)<textarea\b((?:[^"'>]|"[^"]*"|'[^']*')*)>(.*?)</textarea>""")
private val RX_21 = Regex("(?i)title")
private val RX_22 = Regex("/books/([0-9a-fA-F-]{36})")
private val RX_23 = Regex("[\\p{L}\\p{N}]+")
private val RX_24 = Regex("""<img[^>]*src="([^"]+)"[^>]*>""")
private val RX_25 = Regex("(?i)description|summary|title|cover|image")
private val RX_26 = Regex("(?i)image_url|cover_url|cover_image_url|remote_image")
private val RX_27 = Regex("(?s)<script.*?</script>|<style.*?</style>")
private val RX_28 = Regex("<[^>]+>")

/**
 * The StoryGraph (app.thestorygraph.com), driven like its website: the session cookie from
 * an in-app sign-in, a CSRF token from each book page, then form posts. Endpoints and HTML
 * patterns follow ShelfSync's storygraph/api.lua.
 */
object StoryGraphTracker : Tracker {
    override val id = "storygraph"
    override val name = "StoryGraph"
    override val ratingStep = 0.25
    override val signInKind = SignInKind.WEBVIEW
    // Progress goes into the book's reading journal, which only you see, so it's sent with Only me too
    // (it used to be held back, and StoryGraph went weeks without progress unless a highlight carried it).
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val readsProgress = true
    override val statuses = ReadStatus.entries.toSet()
    override val signInUrl = "https://app.thestorygraph.com/users/sign_in"
    override val cookieUrl = "https://app.thestorygraph.com"
    override val sessionCookie = "remember_user_token"
    override val privacyNote =
        "Progress goes into the book's reading journal, which only you can see. StoryGraph may still show " +
            "Currently Reading and Read to your friends."

    /** The site (changed only by tests, to a stand-in server). */
    internal var BASE = "https://app.thestorygraph.com"

    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Added to the book's reading journal, which only you can see."

    private fun jar(session: Session) = CookieJar.parse(session.data.str("cookies") ?: "")

    /** This phone's own browser, as the site sees it when you use it yourself. */
    internal val WEB_USER_AGENT: String get() = Http.defaultUserAgent

    @Volatile private var viaBrowserUntil = 0L

    /** [method] [url] sent by the unseen browser on StoryGraph's own page; null when it couldn't. */
    private fun browserRequest(session: Session, method: String, url: String, extra: Map<String, String>, body: String?): HttpResponse? {
        val jar = jar(session)
        val h = LinkedHashMap<String, String>()
        h["Accept"] = extra["Accept"] ?: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        if (body != null && extra.keys.none { it.equals("Content-Type", true) }) h["Content-Type"] = "application/x-www-form-urlencoded"
        h.putAll(extra)
        val (r, cookies) = io.github.prithirajn.readync.net.InBrowser.send("$BASE/", jar.header(), io.github.prithirajn.readync.net.InBrowser.browserUa(session.data.str("userAgent")), method, url, h, body) ?: return null
        if (r.code == 403) return null
        if (!cookies.isNullOrBlank()) session.put("cookies", CookieJar.parse(jar.header() + "; " + cookies).header())
        if (r.url.contains("/users/sign_in")) throw AuthException("StoryGraph signed you out; sign in again")
        return r
    }

    private fun headers(session: Session, jar: CookieJar, extra: Map<String, String> = emptyMap()): Map<String, String> {
        val h = linkedMapOf(
            "User-Agent" to (io.github.prithirajn.readync.net.InBrowser.browserUa(session.data.str("userAgent"))?.takeIf { it.isNotBlank() } ?: WEB_USER_AGENT),
            "Cookie" to jar.header(),
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8",
            "Accept-Language" to "en-US,en;q=0.9",
            "Sec-Fetch-Dest" to "document",
            "Sec-Fetch-Mode" to "navigate",
            "Sec-Fetch-Site" to "same-origin",
            "Upgrade-Insecure-Requests" to "1",
        )
        // The browser's own hints, matching its user agent (as the site sees on every visit).
        h.putAll(Http.clientHints(h.getValue("User-Agent")))
        h.putAll(extra)
        return h
    }

    /**
     * StoryGraph's "Unusual activity detected" page (30 Dec): it saw its sign-in page inside another app and
     * has restricted access for now. Its own decision, so nothing is tried again or another way round: StoryGraph
     * counts as signed out until you sign in once more.
     */
    fun restricted(page: String): Boolean = page.contains("Unusual activity detected", true) && page.contains("app other than", true)
    const val RESTRICTED = "StoryGraph has restricted access for now, because it saw its sign-in page inside another app. Readync has stopped sending to it. StoryGraph's own app still works."
    private fun HttpResponse.unlessRestricted(): HttpResponse { if (restricted(body)) throw AuthException(RESTRICTED); return this }

    /** Sends one request, follows same-site redirects for GETs, keeps cookies fresh. */
    private fun request(
        session: Session,
        method: String,
        path: String,
        body: String? = null,
        extra: Map<String, String> = emptyMap(),
        raw: ByteArray? = null,
    ): HttpResponse {
        var jar = jar(session)
        var url = if (path.startsWith("http")) path else BASE + path
        var m = method
        var b = body
        var rb = raw
        var cleared = false
        // Sent from inside the browser while StoryGraph refuses Readync's own requests (20 Dec).
        if (rb == null && System.currentTimeMillis() < viaBrowserUntil) browserRequest(session, m, url, extra, b)?.let { return it.unlessRestricted() }
        repeat(6) {
            val r = Http.retryGateway(m == "POST") { Http.request(m, url, headers(session, jar, extra), b, followRedirects = false, raw = rb) }.unlessRestricted()
            // Refused (20 Dec, a report: every request "HTTP 403", while the site opened fine in Chrome after
            // its few-second check): Cloudflare's pass works only in the browser that earned it, so the
            // request goes from inside the browser instead, and later ones too for a while.
            if (r.code == 403 && rb == null) {
                browserRequest(session, m, url, extra, b)?.let { viaBrowserUntil = System.currentTimeMillis() + 6 * 3600_000L; return it.unlessRestricted() }
            }
            if (jar.absorb(r)) session.put("cookies", jar.header())
            // Cloudflare's check (a challenge page, not StoryGraph): cleared unseen once and the same
            // request tried again with its cookie; still there, the update is kept for an hour.
            // A bare 403 on a page (19 Dec, a report: search and the live check both "HTTP 403", with no
            // challenge page to see) is the same wall without its markings: cleared the same way, once.
            val marked = r.header("cf-mitigated") == "challenge" || (r.code in setOf(403, 503) && r.body.contains("challenge-platform"))
            if (!marked && r.code == 403 && m == "GET" && !cleared) {
                cleared = true
                val fresh = io.github.prithirajn.readync.net.BotCheck.clear("$BASE/", jar.header(), io.github.prithirajn.readync.net.InBrowser.browserUa(session.data.str("userAgent")))
                if (fresh != null) {
                    jar = CookieJar.parse(jar.header() + "; " + fresh)
                    session.put("cookies", jar.header())
                    return@repeat
                }
                return r
            }
            if (marked) {
                if (!cleared) {
                    cleared = true
                    val fresh = io.github.prithirajn.readync.net.BotCheck.clear("$BASE/", jar.header(), io.github.prithirajn.readync.net.InBrowser.browserUa(session.data.str("userAgent")))
                    if (fresh != null) {
                        jar = CookieJar.parse(jar.header() + "; " + fresh)
                        session.put("cookies", jar.header())
                        return@repeat
                    }
                }
                throw io.github.prithirajn.readync.net.BusyException("StoryGraph's Cloudflare check is in the way right now; will try again later", 3600)
            }
            if (r.code == 401) throw AuthException("StoryGraph signed you out; sign in again")
            val location = r.header("location")
            if (r.isRedirect && location != null) {
                if (location.contains("/users/sign_in")) throw AuthException("StoryGraph signed you out; sign in again")
                if (m != "GET") return r // a redirect after a form post is the normal success reply
                url = if (location.startsWith("http")) location else BASE + location
                if (!url.startsWith(BASE)) return r
                m = "GET"; b = null; rb = null
                return@repeat
            }
            return r
        }
        throw ServiceException("StoryGraph redirected too many times")
    }

    override val passwordToo = true
    private const val APP_USER_AGENT = "Turbo Native Android Version 39 Mozilla/5.0 (Linux; Android 16; Readync; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/151.0.7922.200 Mobile Safari/537.36"

    /**
     * Signed in with your email and password the way StoryGraph's own Android app does (its sign-in
     * page and form, as ShelfSync 1.3.3 found), keeping only the session cookies it gives; your
     * password isn't kept. StoryGraph's Cloudflare check can still refuse it: then the web sign-in.
     */
    override fun signInWithPassword(email: String, password: String): SignInResult {
        if (email.isBlank() || password.isEmpty()) throw AuthException("Enter your email and password")
        val base = mapOf(
            "User-Agent" to APP_USER_AGENT,
            "X-Requested-With" to "com.thestorygraph.thestorygraph",
            "Accept-Language" to "en-GB,en-US;q=0.9,en;q=0.8",
        )
        val page = Http.request("GET", "$BASE/users/sign_in", base + mapOf(
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Sec-Fetch-Site" to "none", "Sec-Fetch-Mode" to "navigate", "Sec-Fetch-Dest" to "document",
        ), followRedirects = false)
        if (page.header("cf-mitigated") == "challenge" || page.code == 403) throw ServiceException("StoryGraph's bot check stopped the sign-in; use Sign in on the web instead")
        if (page.code != 200) throw ServiceException("StoryGraph's sign-in page answered HTTP ${page.code}")
        val jar = CookieJar.parse("")
        jar.absorb(page)
        val csrf = csrfOf(page.body)
        if (jar["_storygraph_session"] == null) throw ServiceException("StoryGraph gave no sign-in form; use Sign in on the web instead")
        val body = Http.form(
            "authenticity_token" to csrf,
            "user[email]" to email.trim(),
            "user[password]" to password,
            "user[remember_me]" to "1",
        )
        val r = Http.request("POST", "$BASE/users/sign_in", base + mapOf(
            "Origin" to BASE, "Referer" to "$BASE/users/sign_in",
            "Accept" to "text/vnd.turbo-stream.html, text/html, application/xhtml+xml",
            "Content-Type" to "application/x-www-form-urlencoded;charset=UTF-8",
            "X-CSRF-Token" to csrf, "Cookie" to jar.header(),
            "Sec-Fetch-Site" to "same-origin", "Sec-Fetch-Mode" to "cors", "Sec-Fetch-Dest" to "empty",
        ), body, followRedirects = false)
        if (r.header("cf-mitigated") == "challenge") throw ServiceException("StoryGraph's bot check stopped the sign-in; use Sign in on the web instead")
        jar.absorb(r)
        if (r.code !in setOf(302, 303) || jar["remember_user_token"] == null) {
            throw AuthException("StoryGraph didn't accept that email and password")
        }
        return signInWithCookies(jar.header(), APP_USER_AGENT)
    }

    override fun signInWithCookies(cookieHeader: String, userAgent: String): SignInResult {
        val jar = CookieJar.parse(cookieHeader)
        if (jar["_storygraph_session"] == null || jar["remember_user_token"] == null) {
            throw AuthException("Finish signing in to StoryGraph first")
        }
        val session = Session(null)
        session.put("cookies", jar.header())
        session.put("userAgent", io.github.prithirajn.readync.net.InBrowser.browserUa(userAgent) ?: userAgent)
        val home = request(session, "GET", "/")
        if (!home.ok) throw ServiceException("StoryGraph answered HTTP ${home.code}")
        val username = Regex("href=\"/profile/([^\"/?]+)\"").find(home.body)?.groupValues?.get(1)
        return SignInResult(session.encode(), username ?: "StoryGraph account")
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val query = listOfNotNull(title, author).joinToString(" ").trim()
        if (query.isEmpty()) return emptyList()
        val r = request(session, "GET", "/browse?search_term=${Http.enc(query)}")
        if (r.code == 403) throw ServiceException("StoryGraph is refusing Readync's requests right now. Sign in to StoryGraph again with \"Sign in on the web\" (Sync › Trackers › StoryGraph), which refreshes what its bot check wants, then search again.")
        if (!r.ok) throw ServiceException("StoryGraph search answered HTTP ${r.code}")
        val found = parseBooks(r.body)
        // Books only you can see (ones you added yourself, a web novel say, waiting on StoryGraph's
        // librarians) never show in its search: looked for on your own shelves too, first when they match.
        val mine = runCatching { onShelves(session, title) }.getOrDefault(emptyList())
        return (mine + found).distinctBy { it.id }
    }

    /** The books on your own shelves (reading, to read, read) whose title has every word of [title]. */
    private fun onShelves(session: Session, title: String): List<RemoteBook> {
        val words = io.github.prithirajn.readync.sync.Matcher.baseTitle(title).split(' ').filter { it.length > 1 }
        if (words.isEmpty()) return emptyList()
        val user = session.data.str("username")?.takeIf { it.isNotBlank() } ?: run {
            val home = request(session, "GET", "/")
            RX_1.find(home.body)?.groupValues?.get(1)?.also { session.put("username", it) }
        } ?: return emptyList()
        val out = ArrayList<RemoteBook>()
        for (shelf in listOf("currently-reading", "to-read", "books-read")) {
            val page = runCatching { request(session, "GET", "/$shelf/${Http.enc(user)}") }.getOrNull()?.takeIf { it.ok } ?: continue
            out += parseBooks(page.body).filter { b -> io.github.prithirajn.readync.sync.Matcher.baseTitle(b.title).let { t -> words.all { it in t } } }
            if (out.isNotEmpty()) break
        }
        return out
    }

    /** The books listed on a StoryGraph page (its search, or a shelf). */
    private fun parseBooks(html: String): List<RemoteBook> {
        val starts = Regex("book-title-author-and-series").findAll(html).map { it.range.first }.toList()
        val seen = HashSet<String>()
        val out = ArrayList<RemoteBook>()
        for ((i, start) in starts.withIndex()) {
            val end = if (i + 1 < starts.size) starts[i + 1] else minOf(html.length, start + 6000)
            val chunk = html.substring(start, end)
            val t = Regex("<a[^>]*href=\"/books/([^\"/?]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(chunk) ?: continue
            val bookId = t.groupValues[1]
            if (!seen.add(bookId)) continue
            val a = Regex("<a[^>]*href=\"/authors/[^\"]+\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(chunk)
            if (RX_2.containsMatchIn(chunk)) continue
            val text = Html.text(chunk)
            // The cover sits just before the title block.
            val before = html.substring(maxOf(0, start - 2500), start)
            out.add(
                RemoteBook(
                    id = bookId,
                    title = Html.text(t.groupValues[2]).ifEmpty { "Untitled" },
                    author = a?.let { Html.text(it.groupValues[1]) },
                    pages = RX_3.find(chunk)?.groupValues?.get(1)?.toIntOrNull(),
                    coverUrl = RX_4.findAll(before).lastOrNull()?.groupValues?.get(1)?.let { Html.decode(it) },
                    year = RX_5.find(text)?.groupValues?.get(1)?.toIntOrNull(),
                    format = RX_6
                        .find(text)?.groupValues?.get(1)?.trim()?.replaceFirstChar { it.uppercase() }?.takeIf { it.isNotEmpty() },
                    rating = RX_7.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it <= 5.0 },
                    reviewsCount = RX_8.find(text)?.let { parseCount(it.groupValues[1]) },
                )
            )
        }
        return out
    }

    /**
     * What StoryGraph readers say about a book: the moods, pace and genres on its page, its
     * average rating, and the content warnings readers submitted (graphic ones marked). The book
     * it's matched to there, else a clear match from its search.
     */
    fun facts(session: Session, link: Link?, title: String, author: String?, now: Long = System.currentTimeMillis() / 1000): io.github.prithirajn.readync.data.BookFacts? {
        val id = link?.externalId ?: run {
            val plain = io.github.prithirajn.readync.sync.Matcher.plainTitle(title)
            val hits = runCatching { search(session, plain, author) }.getOrNull().orEmpty()
            val d = io.github.prithirajn.readync.sync.Matcher.decide(plain, author, hits)
            (d.best?.takeIf { d.accepted } ?: hits.firstOrNull { io.github.prithirajn.readync.sync.Matcher.sameBook(title, author, it.title, it.author) })?.id
        } ?: return null
        val page = request(session, "GET", "/books/$id").takeIf { it.ok }?.body ?: return null
        val tags = parseTags(page)
        val rating = runCatching {
            request(session, "GET", "/books/$id/community_reviews").takeIf { it.ok }?.body?.let { parseAverage(it) }
        }.getOrNull()
        val (warnings, graphic) = runCatching {
            request(session, "GET", "/books/$id/content_warnings").takeIf { it.ok }?.body?.let { parseWarnings(it) }
        }.getOrNull() ?: (emptyList<String>() to emptyList())
        return io.github.prithirajn.readync.data.BookFacts(
            rating = rating,
            pace = tags.pace,
            moods = tags.moods,
            genres = tags.genres,
            warnings = warnings,
            graphic = graphic,
            ratings = rating?.let { mapOf("StoryGraph" to it) } ?: emptyMap(),
            sources = listOf("StoryGraph"),
            at = now,
        )
    }

    /** StoryGraph's own mood words; anything else in a book's tags (bar the pace) is a genre. */
    private val MOODS = setOf(
        "adventurous", "challenging", "dark", "emotional", "funny", "hopeful", "informative",
        "inspiring", "lighthearted", "mysterious", "reflective", "relaxing", "sad", "tense",
    )

    data class Tags(val moods: List<String>, val pace: String?, val genres: List<String>)

    /** The tag row on a book's page ("fantasy  adventurous funny  fast-paced"), sorted into kinds. */
    fun parseTags(html: String): Tags {
        val start = html.indexOf("book-page-tag-section")
        if (start < 0) return Tags(emptyList(), null, emptyList())
        // The section ends where its block does; a few thousand characters is always enough.
        val chunk = html.substring(start, minOf(html.length, start + 6000))
        val end = Regex("</div>\\s*</div>|<h4|<turbo-frame|class=\"standard-pane").find(chunk, 30)?.range?.first ?: chunk.length
        val words = Regex("<span[^>]*>(.*?)</span>", RegexOption.DOT_MATCHES_ALL).findAll(chunk.substring(0, end))
            .map { io.github.prithirajn.readync.util.Html.text(it.groupValues[1]) }
            .filter { it.isNotBlank() && it.length < 40 }
            .distinctBy { it.lowercase() }
            .toList()
        val moods = words.filter { it.lowercase() in MOODS }
        val pace = words.firstOrNull { it.lowercase().endsWith("-paced") || it.lowercase().endsWith(" paced") }
            ?.replaceFirstChar { it.uppercase() }
        val genres = words.filter { it.lowercase() !in MOODS && it != pace && !it.lowercase().endsWith("paced") }
            .map { g -> g.split(' ').joinToString(" ") { w -> if (w.length > 2 || w == g) w.replaceFirstChar { it.uppercase() } else w } }
        return Tags(moods, pace, genres)
    }

    /** "4.12" from a book's community reviews page. */
    fun parseAverage(html: String): Double? =
        RX_9.find(html)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 0.1..5.0 }

    /**
     * Reader-submitted content warnings: "Graphic" / "Moderate" / "Minor" headings, each warning
     * with how many readers flagged it. Rarely flagged ones are left out; graphic ones come first.
     * Returns (all warnings, the graphic ones).
     */
    fun parseWarnings(html: String): Pair<List<String>, List<String>> {
        val tokens = Regex(
            "<p[^>]*>\\s*(Graphic|Moderate|Minor)\\s*</p>|<div[^>]*>\\s*([^<>]{2,80}?)\\s*\\((\\d+)\\)\\s*</div>",
            RegexOption.IGNORE_CASE,
        ).findAll(html)
        val rank = mapOf("graphic" to 0, "moderate" to 1, "minor" to 2)
        var level = "graphic"
        // lower-case name -> (as written, level, readers who flagged it)
        val found = LinkedHashMap<String, Triple<String, String, Int>>()
        for (m in tokens) {
            val head = m.groupValues[1]
            if (head.isNotEmpty()) { level = head.lowercase(); continue }
            val name = io.github.prithirajn.readync.util.Html.text(m.groupValues[2])
            val n = m.groupValues[3].toIntOrNull() ?: continue
            if (name.isBlank()) continue
            val prev = found[name.lowercase()]
            // The same warning at two levels: the stronger level, with the readers added up.
            val keep = if (prev == null || (rank[level] ?: 3) < (rank[prev.second] ?: 3)) level else prev.second
            found[name.lowercase()] = Triple(prev?.first ?: name, keep, (prev?.third ?: 0) + n)
        }
        if (found.isEmpty()) return emptyList<String>() to emptyList()
        val most = found.values.maxOf { it.third }
        val kept = found.values.filter { most < 10 || it.third * 10 >= most }
            .sortedWith(compareBy<Triple<String, String, Int>> { rank[it.second] ?: 3 }.thenByDescending { it.third })
            .take(16)
        return kept.map { it.first } to kept.filter { it.second == "graphic" }.map { it.first }
    }

    /**
     * The page's form token. Every StoryGraph page has one, signed in or not, so a page without it
     * is an error or interstitial page: kept for later, not a sign-out. Only a page that is the
     * sign-in form (and shows no profile of yours) means signing in again.
     */
    private fun csrfOf(html: String): String {
        Html.csrf(html)?.let { return it }
        val signInForm = html.contains("user[email]") || html.contains("/users/sign_in")
        if (signInForm && !html.contains("href=\"/profile/")) throw AuthException("StoryGraph signed you out; sign in again")
        throw io.github.prithirajn.readync.net.BusyException("StoryGraph sent an unexpected page; will try again")
    }

    private fun bookPage(session: Session, link: Link): String {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val r = request(session, "GET", "/books/$id")
        if (!r.ok) throw ServiceException("StoryGraph answered HTTP ${r.code}")
        return r.body
    }

    internal fun statusFrom(html: String): ReadStatus? {
        // The status button: its own label first ("Book marked as read"), else its words. Its attributes can
        // hold a ">" (15 Dec: data-action="click->status-menu#toggle"), so the tag's end is found by its quotes.
        val at = html.indexOf("read-status-label").takeIf { it >= 0 } ?: return null
        val open = html.lastIndexOf('<', at).takeIf { it >= 0 } ?: return null
        var i = open; var quote = false
        while (i < html.length && (quote || html[i] != '>')) { if (html[i] == '"') quote = !quote; i++ }
        val tag = html.substring(open, minOf(i + 1, html.length))
        val raw = Regex("""(?i)aria-label="Book marked as ([^"]+)"""").find(tag)?.groupValues?.get(1)
            ?: Regex("""(?i)title="Book marked as ([^"]+)"""").find(tag)?.groupValues?.get(1)
            ?: html.substring(minOf(i + 1, html.length), html.indexOf("</button>", i).takeIf { it > i } ?: return null)
                .replace(Regex("<[^>]+>"), " ").trim().takeIf { it.isNotEmpty() }
            ?: return null
        val t = Html.decode(raw).lowercase().trim()
        return when {
            "currently reading" in t || "rereading" in t -> ReadStatus.READING
            "to-read" in t || "to read" in t -> ReadStatus.TO_READ
            "paused" in t -> ReadStatus.PAUSED
            "did not finish" in t -> ReadStatus.DNF
            t == "read" || t.endsWith(" read") -> ReadStatus.FINISHED
            else -> null
        }
    }

    internal fun percentFrom(html: String): Int {
        // A private book's bar sits deeper in its button (ShelfSync 1.9.0).
        (RX_10.find(html) ?: RX_10_DEEP.find(html))
            ?.let { return it.groupValues[1].toInt() }
        return field(html, "read_status[last_reached_percent]")?.toDoubleOrNull()?.toInt() ?: 0
    }

    private fun field(html: String, name: String): String? {
        val n = Regex.escape(name)
        return Regex("name=\"$n\"\\s+[^>]*value=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: Regex("value=\"([^\"]+)\"\\s+[^>]*name=\"$n\"").find(html)?.groupValues?.get(1)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val html = bookPage(session, link)
        val status = statusFrom(html)
        var pct = percentFrom(html)
        // A book read before (finished reads in its journal) can show a full bar from an old read
        // while you're reading it again: the current read's own field wins then.
        if (status == ReadStatus.READING && pct >= 98) field(html, "read_status[last_reached_percent]")?.toDoubleOrNull()?.toInt()?.let { pct = it }
        return RemoteState(status, pct)
    }

    private fun ajaxHeaders(csrf: String, referer: String) = mapOf(
        "X-CSRF-Token" to csrf,
        "X-Requested-With" to "XMLHttpRequest",
        "Accept" to "text/javascript, application/javascript, application/ecmascript, application/x-ecmascript, */*; q=0.01",
        "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
        "Origin" to BASE,
        "Referer" to referer,
        "Sec-Fetch-Mode" to "cors",
        "Sec-Fetch-Dest" to "empty",
        "Sec-Fetch-Site" to "same-origin",
    )

    // ---- finish flow: rating and review ----

    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val titlesReviews = true

    override fun reviewThere(session: Session, link: Link): String? {
        val path = Regex("href=\"(/reviews/[0-9a-f-]{8,}[^\"/]*)(?:/edit)?\"").find(bookPage(session, link))?.groupValues?.get(1) ?: return ""
        val form = request(session, "GET", "$BASE$path/edit")
        // The form didn't open: not known, so nothing there is replaced.
        if (!form.ok || Html.csrf(form.body) == null) return null
        return RX_11.find(form.body)?.let { Html.text(Html.decode(it.groupValues[1])).trim() }
    }

    /**
     * StoryGraph's review form (ShelfSync's capture): stars as whole + hundredths, the text as
     * "explanation". An existing review is edited through its own form; else a new one is made.
     */
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val id = link.externalId ?: throw ServiceException("Link this book on StoryGraph first")
        val page = bookPage(session, link)
        val existing = Regex("href=\"(/reviews/[0-9a-f-]{8,}[^\"/]*)(?:/edit)?\"").find(page)?.groupValues?.get(1)
        val formUrl = if (existing != null) "$BASE$existing/edit" else "$BASE/reviews/new?book_id=$id"
        val form = request(session, "GET", formUrl)
        val token = Html.csrf(form.body) ?: throw ServiceException("StoryGraph's review form didn't open (HTTP ${form.code})")
        val keepText = Html.decode(
            RX_11.find(form.body)?.groupValues?.get(1) ?: ""
        )
        val total = Math.round((rating?.takeIf { it > 0 }?.let { stepRating(it) } ?: 0.0) * 100).toInt()
        val fields = linkedMapOf(
            "authenticity_token" to token,
            "stars_integer" to (total / 100).toString(),
            "stars_decimal" to (total % 100).let { if (it == 0) "" else it.toString() },
            "review[explanation]" to (text?.let { Markdown.toTrixHtml(it) } ?: keepText),
            "review[book_id]" to id,
            "review[mood_ids][]" to "",
            "return_to" to "/books/$id",
            "button" to "",
        )
        if (existing != null) fields["_method"] = "patch"
        val r = request(
            session, "POST", if (existing != null) "$BASE$existing" else "$BASE/reviews",
            fields.entries.joinToString("&") { (k, v) -> Http.enc(k) + "=" + Http.enc(v) },
            mapOf(
                "X-CSRF-Token" to token,
                "Accept" to "text/vnd.turbo-stream.html, text/html, application/xhtml+xml",
                "Content-Type" to "application/x-www-form-urlencoded;charset=UTF-8",
                "Origin" to BASE,
                "Referer" to formUrl,
            ),
        )
        if (r.code != 200 && !r.isRedirect) throw ServiceException("StoryGraph didn't take the review (HTTP ${r.code})")
    }

    // ---- read dates ----

    override val takesDates = true
    override val takesStartAlone = false

    /**
     * The start and finish days of your newest read, through the book's own read-dates form (its
     * "edit" link on the book page, or a new read's form when there's none). The form is read as
     * the site shows it: its day, month and year fields found by their names and filled the way
     * its menus list them; everything else on it is sent back as it was.
     */
    override fun bookPageUrl(session: Session, link: Link): String? = link.externalId?.let { "$BASE/books/$it" }

    // ---- Favourites, owned and tags ----

    override val takesShelves = true
    override val shelfWord = "tag"
    override val takesFavorites = true
    override val takesOwned = true

    private fun xhr(id: String, csrf: String) = mapOf(
        "X-CSRF-Token" to csrf, "X-Requested-With" to "XMLHttpRequest", "Referer" to "$BASE/books/$id",
        "Accept" to "text/javascript, application/javascript, text/html, */*",
        "Content-Type" to "application/x-www-form-urlencoded;charset=UTF-8",
    )

    /** A button on the book page that switches on ([onPath]) and off ([offPath]); [offPath] there means it's on. */
    private fun toggle(session: Session, link: Link, onPath: String, offPath: String, on: Boolean, what: String): Boolean {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val page = bookPage(session, link)
        if ((offPath in page) == on) return false
        if ((if (on) onPath else offPath) !in page) throw ServiceException("StoryGraph has no $what button on the book page")
        val csrf = csrfOf(page)
        val r = request(session, if (on) "POST" else "DELETE", if (on) onPath else offPath, "authenticity_token=" + Http.enc(csrf), xhr(id, csrf))
        if (!r.ok) throw ServiceException("StoryGraph didn't take the change to $what (HTTP ${r.code})")
        if ((offPath in bookPage(session, link)) != on) throw ServiceException("StoryGraph didn't keep the change to $what")
        return true
    }

    override fun setFavorite(session: Session, link: Link, on: Boolean): Boolean {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val add = "/favorites/add/$id"; val remove = "/favorites/remove/$id"
        return toggle(session, link, add, remove, on, "favourites")
    }

    override fun setOwned(session: Session, link: Link, owned: Boolean): Boolean {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        return toggle(session, link, "/mark-as-owned?book_id=$id", "/remove-owned-book?book_id=$id", owned, "owned")
    }

    private fun jsonList(session: Session, path: String): org.json.JSONArray {
        val r = request(session, "GET", path, extra = mapOf("Accept" to "application/json", "X-Requested-With" to "XMLHttpRequest"))
        if (r.code == 204) return org.json.JSONArray()
        if (!r.ok) throw ServiceException("StoryGraph $path answered HTTP ${r.code}")
        return runCatching { org.json.JSONArray(r.body) }.getOrNull() ?: throw ServiceException("StoryGraph $path didn't answer with a list")
    }

    /** (your tags by lowercase name -> id, the ids on this book), as StoryGraph's own tag editor loads them. */
    private fun tags(session: Session, id: String): Pair<Map<String, String>, List<String>> {
        val all = jsonList(session, "/user_tag_options")
        val names = (0 until all.length()).mapNotNull { i -> all.optJSONArray(i)?.takeIf { it.length() == 2 }?.let { it.optString(0).trim().lowercase() to it.optString(1) } }.toMap()
        val mine = jsonList(session, "/book_user_tags?book_id=${Http.enc(id)}")
        return names to (0 until mine.length()).map { mine.optString(it) }
    }

    /** Your shelf as a tag. The form replaces all of a book's tags, so the others go back with it. */
    override fun setOnShelf(session: Session, link: Link, name: String, on: Boolean): Boolean {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val (names, have) = tags(session, id)
        val tag = names[name.trim().lowercase()]
        if ((tag != null && tag in have) == on) return false
        if (!names.values.toSet().containsAll(have)) throw ServiceException("Couldn't read all this book's tags on StoryGraph, so they were left alone")
        val csrf = csrfOf(bookPage(session, link))
        val next = if (on) have + (tag ?: name.trim()) else have.filter { it != tag }
        val body = (listOf("authenticity_token" to csrf, "book_id" to id) + next.ifEmpty { listOf("") }.map { "user_tags[]" to it })
            .joinToString("&") { (k, v) -> Http.enc(k) + "=" + Http.enc(v) }
        val r = request(session, "POST", "/update-book-user-tags", body, xhr(id, csrf))
        if (!(r.ok || r.isRedirect)) throw ServiceException("StoryGraph didn't take the tags (HTTP ${r.code})")
        val (names2, now) = tags(session, id)
        val t2 = names2[name.trim().lowercase()]
        if ((t2 != null && t2 in now) != on) throw ServiceException("StoryGraph didn't keep the change to this book's tags")
        return true
    }

    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        // A start day alone isn't sent. StoryGraph records the start itself when the book goes to
        // Currently reading, and its read-dates form is for a read: filled with only a start day it
        // saved a whole new read marked Finished (the stray undated "Finished" reads in a journal).
        if (finished == null) return
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val page = bookPage(session, link)
        // A read is never made from here; the read these days belong to is edited (see ReadPick).
        val paths = editReadPaths(page).take(6)
        if (paths.isEmpty()) return
        // What went before for this read (start|finish), when no new read has begun since.
        val sent = link.datesSent.takeIf { started == null }?.split('|')
        fun sentDay(i: Int) = sent?.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        val forms = ArrayList<Triple<String, HttpResponse, DateForm>>()
        for (p in paths) {
            val fp = editPage(session, p)
            if (!fp.ok) throw ServiceException("StoryGraph's read dates didn't open (HTTP ${fp.code})")
            formOf(session, p, fp)?.let { (page, f) -> forms += Triple(p, page, f) }
        }
        if (forms.isEmpty()) {
            // The book page's edit links (Dec 2026: "/edit-read-instance-from-book…") can open a page
            // with no form Readync reads. The reading-history page lists each read's days: when the
            // read already has them (StoryGraph sets today's finish itself), there's nothing to do.
            val reads = history(session, id)
            if (reads.any { it.finish == finished && (started == null || it.start == null || it.start == started) }) return
            // Otherwise its reads' own edit forms ("/read_instances/<id>/edit"), newest first.
            for (r in reads.sortedByDescending { it.id }.take(6)) {
                val fp = editPage(session, r.editPath)
                if (!fp.ok) continue
                formOf(session, r.editPath, fp)?.let { (page, f) -> forms += Triple(r.editPath, page, f) }
            }
            // No form came at all: the read is sent its days the way that form does, then looked at again.
            if (forms.isEmpty() && reads.isNotEmpty()) {
                val choice = ReadPick.pick(reads.map { it.start to it.finish }, started, finished, sentDay(0), sentDay(1))
                if (choice == ReadPick.ALREADY) return
                if (choice != ReadPick.NONE) {
                    val read = reads[choice]
                    val hp = request(session, "GET", "/read_instances/new?book_id=$id")
                    submitDates(session, read.editPath, hp, knownForm(read, id, csrfOf(hp.body)), started, finished)
                    if (history(session, id).any { it.id == read.id && it.finish == finished }) return
                    throw ServiceException("StoryGraph didn't keep the read's days")
                }
            }
            if (forms.isEmpty()) throw ServiceException("StoryGraph's read-dates form wasn't found")
        }
        val choice = ReadPick.pick(forms.map { it.third.current() }, started, finished, sentDay(0), sentDay(1))
        if (choice == ReadPick.ALREADY) return
        if (choice == ReadPick.NONE) {
            val (s0, f0) = forms.first().third.current()
            throw ServiceException("StoryGraph's newest read has other days (${s0 ?: "?"} to ${f0 ?: "?"}), so it wasn't changed and no read was added; set $finished there by hand if it's this read")
        }
        val (path, formPage, form) = forms[choice]
        submitDates(session, path, formPage, form, started, finished)
    }

    /**
     * A read's edit page. StoryGraph answers with its form only as an update to the page it's on (a
     * turbo-stream, asked for by name, as its own script does); asked for as a page of its own it sends you
     * to the reading history, which has no form for a read (29 Dec diagnostics).
     */
    private fun editPage(session: Session, path: String): HttpResponse {
        val r = runCatching { request(session, "GET", path, extra = TURBO) }.getOrElse { if (it is AuthException || it is io.github.prithirajn.readync.net.BusyException) throw it; null }
        return r?.takeIf { it.ok } ?: request(session, "GET", path)
    }
    private val TURBO = mapOf("Accept" to "text/vnd.turbo-stream.html, text/html, application/xhtml+xml", "Sec-Fetch-Dest" to "empty", "Sec-Fetch-Mode" to "cors")

    /** The form StoryGraph's edit page has for a read, with the days its history shows. */
    internal fun knownForm(read: HistoryRead, bookId: String, token: String): DateForm {
        val v = linkedMapOf("_method" to "patch", "authenticity_token" to token)
        fun put(prefix: String, d: java.time.LocalDate?) {
            v["read_instance[${prefix}day]"] = d?.dayOfMonth?.toString().orEmpty()
            v["read_instance[${prefix}month]"] = d?.monthValue?.toString().orEmpty()
            v["read_instance[${prefix}year]"] = d?.year?.toString().orEmpty()
        }
        put("start_", read.start); put("", read.finish)
        v["book_id"] = bookId; v["read_instance_id"] = read.id.toString(); v["commit"] = "Update"
        return DateForm("/read_instances/${read.id}", v, emptyMap(), emptySet())
    }

    /**
     * A read-dates page's form, following a turbo-frame that loads it later (StoryGraph's page can
     * hold only `<turbo-frame src="…">`, its form fetched by the page's script with a Turbo-Frame
     * header; from 12 Dec the plain page had no form Readync could read).
     */
    private fun formOf(session: Session, path: String, page: HttpResponse): Pair<HttpResponse, DateForm>? {
        DateForm.parse(page.body)?.let { return page to it }
        // 20 Dec: the book page's "/edit-read-instance-from-book?…read_instance_id=N" now lands on the
        // reading history, whose only form adds a reread. The read's own edit page, by its id.
        RX_12_ID.find(path)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { rid ->
            // It answers 404 without the book (20 Dec): "/read_instances/N/edit?book_id=…", as the history page links it.
            val book = Regex("book_id=([^&\"]+)").find(path)?.groupValues?.get(1)
            val own = "/read_instances/$rid/edit" + (book?.let { "?book_id=$it" } ?: "")
            if (!path.startsWith("/read_instances/$rid/edit")) {
                val r = runCatching { editPage(session, own) }.getOrNull()
                if (r != null && r.ok) DateForm.parse(r.body)?.let { return r to it }
                if (r != null && r.ok) for (fr in frames(r.body).take(3)) {
                    val f = runCatching { request(session, "GET", fr.second, extra = mapOf("Turbo-Frame" to fr.first, "Accept" to "text/html, application/xhtml+xml")) }.getOrNull() ?: continue
                    if (f.ok) DateForm.parse(f.body)?.let { return f to it }
                }
            }
        }
        for (fr in frames(page.body).take(3)) {
            val (frameId, src) = fr
            val r = runCatching { request(session, "GET", src, extra = mapOf("Turbo-Frame" to frameId, "Accept" to "text/html, application/xhtml+xml")) }.getOrNull() ?: continue
            if (!r.ok) continue
            DateForm.parse(r.body)?.let { return r to it }
        }
        return null
    }

    /** (id, src) of each turbo-frame on a page that loads its content from elsewhere. */
    internal fun frames(html: String): List<Pair<String, String>> =
        Regex("""(?is)<turbo-frame\b((?:[^"'>]|"[^"]*"|'[^']*')*)>""").findAll(html).mapNotNull { m ->
            val a = m.groupValues[1]
            val src = DateForm.attr(a, "src")?.takeIf { it.startsWith("/") || it.startsWith("http") } ?: return@mapNotNull null
            (DateForm.attr(a, "id") ?: "") to src
        }.toList()

    /**
     * For diagnostics: how a finished book's read-dates pages look to Readync (each edit link's
     * answer, its forms and their field names, frames it loads), and the reads on its history page.
     */
    override fun diagnose(session: Session, link: Link): String? {
        val id = link.externalId ?: return null
        // Only where the dates didn't go (a few requests per book).
        val page = bookPage(session, link)
        if (statusFrom(page) == null) {
            // What the page has where a status would be: class names and button words only.
            val bits = Regex("""(?is)<(button|a|div|span)\b[^>]*class\s*=\s*"([^"]*(?:read-status|status-label|expand-dropdown)[^"]*)"[^>]*>(.{0,200})""").findAll(page)
                .map { "${it.groupValues[1]}.${it.groupValues[2].take(80)}: ${Html.text(it.groupValues[3]).replace(Regex("\\s+"), " ").trim().take(60)}" }.distinct().take(6).joinToString(" | ")
            return "no status on the page (${page.length} chars, signed in ${"sign_out" in page}): ${bits.ifEmpty { "nothing like one" }}"
        }
        if (link.note?.contains("Dates", true) != true) return null
        val paths = editReadPaths(page).take(3)
        fun forms(html: String) = Regex("""(?is)<form\b((?:[^"'>]|"[^"]*"|'[^']*')*)>(.*?)</form>""").findAll(html).map { f ->
            val names = Regex("""(?is)\bname\s*=\s*"([^"]+)"""").findAll(f.groupValues[2]).map { it.groupValues[1] }.filter { it != "authenticity_token" }.distinct().take(12).joinToString(",")
            "form action=${DateForm.attr(f.groupValues[1], "action") ?: "-"} fields=[$names]"
        }.toList()
        val parts = ArrayList<String>()
        parts += "edit links: ${if (paths.isEmpty()) "none" else paths.joinToString(" ")}"
        for (p in paths) {
            val r = runCatching { editPage(session, p) }.getOrNull()
            if (r == null) { parts += "$p → failed"; continue }
            val fs = forms(r.body)
            parts += "$p → HTTP ${r.code}, ${r.body.length} chars, final ${r.url.substringAfter(BASE).take(80)}, ${fs.size} forms: ${fs.joinToString(" | ").take(400)}; frames: ${frames(r.body).joinToString { "${it.first}=${it.second}" }.ifEmpty { "none" }}; read here: ${if (formOf(session, p, r) != null) "yes" else "no"}"
        }
        for (p in paths) RX_12_ID.find(p)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { rid ->
            val own = "/read_instances/$rid/edit?book_id=$id"
            val r = runCatching { editPage(session, own) }.getOrNull()
            parts += if (r == null) "$own → failed" else "$own → HTTP ${r.code}, ${r.body.length} chars, final ${r.url.substringAfter(BASE).take(80)}, forms: ${forms(r.body).joinToString(" | ").take(300)}; frames: ${frames(r.body).joinToString { "${it.first}=${it.second}" }.ifEmpty { "none" }}"
        }
        runCatching { request(session, "GET", "/read_instances/new?book_id=$id") }.getOrNull()?.let { h ->
            val links = Regex("""(?i)(?:href|action|src|data-url|data-src)\s*=\s*"([^"]*read[_-]instance[^"]*)"""").findAll(h.body).map { it.groupValues[1] }.distinct().take(12).toList()
            val at = h.body.indexOf("reading-summary")
            val text = if (at >= 0) Html.text(h.body.substring(at, minOf(h.body.length, at + 4000)).substringAfter('>')).replace(Regex("\\s+"), " ").take(500) else "-"
            parts += "history page: summary block ${if ("reading-summary" in h.body) "yes" else "no"}; read links: ${links.joinToString(" ").ifEmpty { "none" }}; text: $text"
        }
        val reads = runCatching { history(session, id) }
        parts += reads.fold({ l -> "history: ${l.size} reads " + l.joinToString { "${it.start ?: "?"}→${it.finish ?: "?"} (${it.editPath})" } }, { "history: ERROR ${it.message}" })
        return parts.joinToString(" ;; ")
    }

    /** Sends a read's dates form back with [started] and [finished] filled in (a day not given stays as it was). */
    private fun submitDates(session: Session, path: String, formPage: HttpResponse, form: DateForm, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val fields = form.fill(started, finished) ?: throw ServiceException("StoryGraph's read-dates form has no date fields")
        val token = fields["authenticity_token"] ?: csrfOf(formPage.body)
        val formPagePath = path.substringBefore('?')
        val action = when {
            form.action.startsWith("http://") || form.action.startsWith("https://") -> form.action
            form.action.startsWith("/") -> BASE + form.action
            form.action.isNotBlank() && !form.action.contains(":") -> "$BASE/${form.action.removePrefix("/")}"
            else -> if (formPagePath.startsWith("http")) formPagePath else (if (formPagePath.startsWith("/")) BASE + formPagePath else "$BASE/$formPagePath")
        }
        val r = request(
            session, "POST", action,
            fields.entries.joinToString("&") { (k, v) -> Http.enc(k) + "=" + Http.enc(v) },
            mapOf(
                "X-CSRF-Token" to token,
                "Accept" to "text/vnd.turbo-stream.html, text/html, application/xhtml+xml",
                "Content-Type" to "application/x-www-form-urlencoded;charset=UTF-8",
                "Origin" to BASE,
                "Referer" to (if (path.startsWith("http")) path else BASE + path),
            ),
        )
        if (r.code != 200 && !r.isRedirect) throw ServiceException("StoryGraph didn't take the dates (HTTP ${r.code})")
    }

    /** One of a book's reads, from its reading-history page (newest first there). */
    internal data class HistoryRead(val id: Long, val start: java.time.LocalDate?, val finish: java.time.LocalDate?, val editPath: String, val removePath: String?)

    /** The reads on a book's reading-history page ("/read_instances/new?book_id=…"): days, edit and remove links. */
    internal fun historyReads(html: String): List<HistoryRead> {
        val summary = html.substringAfter("id=\"reading-summary\"", "")
        if (summary.isEmpty()) return emptyList()
        return historyReadsOld(summary).ifEmpty { historyReadsByLinks(summary) }
    }

    private val RX_DAY = """(?:\d{1,2}\s+[A-Z][a-z]+\s+\d{4}|[A-Z][a-z]+\s+\d{1,2},\s+\d{4}|No date)"""

    /**
     * Each read by its edit link (20 Dec: the summary's reads no longer sit in `<p class="mt-5">`):
     * its days are the "X to Y" (or one day) in the text between the previous read's link and its own.
     */
    internal fun historyReadsByLinks(summary: String): List<HistoryRead> {
        val links = Regex("""href="(/read_instances/(\d+)/edit[^"]*)"""").findAll(summary).toList().distinctBy { it.groupValues[2] }
        var from = 0
        return links.map { edit ->
            val chunk = summary.substring(from, edit.range.first)
            from = edit.range.last
            val text = Html.text(chunk).replace(Regex("\\s+"), " ")
            val both = Regex("($RX_DAY)\\s+to\\s+($RX_DAY)").findAll(text).lastOrNull()
            val (start, finish) = if (both != null) readDay(both.groupValues[1]) to readDay(both.groupValues[2])
                else null to Regex(RX_DAY).findAll(text).lastOrNull()?.value?.let { readDay(it) }
            val rid = edit.groupValues[2]
            val remove = Regex("""href="(/remove-reread\?[^"]*read_instance_id=$rid[^"]*)"""").find(summary)?.groupValues?.get(1)?.let { Html.decode(it) }
            HistoryRead(rid.toLong(), start, finish, Html.decode(edit.groupValues[1]), remove)
        }
    }

    private fun historyReadsOld(summary: String): List<HistoryRead> {
        return summary.split(Regex("""<p\s+class="mt-5"\s*>""")).drop(1).mapNotNull { chunk ->
            val edit = Regex("""href="(/read_instances/(\d+)/edit[^"]*)"""").find(chunk) ?: return@mapNotNull null
            val days = Html.text(chunk.substringBefore("<br")).trim()
            val parts = days.split(Regex("\\s+to\\s+"))
            val (start, finish) = if (parts.size >= 2) readDay(parts[0]) to readDay(parts[1]) else null to readDay(parts[0])
            val removeTag = Regex("""(?is)<a\b[^>]*remove this read instance[^>]*>""").find(chunk)?.value
            val remove = removeTag?.let { DateForm.attr(it, "href") }?.takeIf { it.startsWith("/") }
            HistoryRead(edit.groupValues[2].toLong(), start, finish, Html.decode(edit.groupValues[1]), remove)
        }
    }

    private val readDayFormats = listOf("d MMMM yyyy", "d MMM yyyy", "MMMM d, yyyy", "MMM d, yyyy").map { java.time.format.DateTimeFormatter.ofPattern(it, java.util.Locale.ENGLISH) }

    /** "12 December 2026" as a day; "No date" (or anything else) as null. */
    internal fun readDay(text: String): java.time.LocalDate? {
        val t = text.trim().replace(Regex("\\s+"), " ")
        return readDayFormats.firstNotNullOfOrNull { f -> runCatching { java.time.LocalDate.parse(t, f) }.getOrNull() }
    }

    /**
     * What to do with a book's reads when it's finished on [day] (12 Dec), as a plan for [historyReads]:
     * the open read (started, no finish) to finish, and a read StoryGraph added for the finish alone
     * (no start, finishing that day, newer than the open one) to remove. Marking a book Read while a
     * read was open made that second read: "27 October to No date" plus "12 December".
     */
    internal data class FinishPlan(val finish: HistoryRead?, val remove: HistoryRead?)

    internal fun finishPlan(reads: List<HistoryRead>, day: java.time.LocalDate): FinishPlan {
        val open = reads.filter { it.start != null && it.finish == null && !it.start.isAfter(day) }.maxByOrNull { it.id }
        val target = open ?: reads.filter { it.start != null && it.finish == day }.maxByOrNull { it.id }
        val extra = target?.let { t -> reads.filter { it.id > t.id && it.start == null && it.finish == day && it.removePath != null }.maxByOrNull { it.id } }
        return FinishPlan(open, extra)
    }

    /** Whether this is [bookId]'s reading-history page (its "add a read" form is there), with no read on it. */
    internal fun noReads(html: String, bookId: String): Boolean =
        "new_read_instance" in html && bookId in html && !RX_12_ID.containsMatchIn(html) && "remove-reread" !in html

    private fun history(session: Session, bookId: String): List<HistoryRead> {
        val r = request(session, "GET", "/read_instances/new?book_id=$bookId")
        if (!r.ok) throw ServiceException("StoryGraph's reading history didn't open (HTTP ${r.code})")
        return historyReads(r.body)
    }

    /** Gives [read] the finish day [day] through its own edit form. */
    private fun finishRead(session: Session, read: HistoryRead, day: java.time.LocalDate) {
        val fp = editPage(session, read.editPath)
        if (!fp.ok) throw ServiceException("StoryGraph's read dates didn't open (HTTP ${fp.code})")
        val (page, form) = formOf(session, read.editPath, fp) ?: throw ServiceException("StoryGraph's read-dates form wasn't found")
        submitDates(session, read.editPath, page, form, null, day)
    }

    /**
     * Finishing a book (12 Dec): the open read gets today as its finish, so one reading stays one read.
     * Then, if StoryGraph added a read of its own for the finish (no start, finishing today), that
     * extra read goes, once the open read is shown finished. True when a read was finished here.
     */
    private fun finishOpenRead(session: Session, bookId: String, day: java.time.LocalDate): Boolean {
        val plan = finishPlan(history(session, bookId), day)
        val open = plan.finish ?: return false
        finishRead(session, open, day)
        return true
    }

    private fun dropExtraRead(session: Session, bookId: String, day: java.time.LocalDate): Boolean {
        val reads = history(session, bookId)
        val plan = finishPlan(reads, day)
        plan.finish?.let { finishRead(session, it, day) }
        val extra = plan.remove ?: return false
        // Only once the reading's own read shows the finish: nothing is lost by removing the extra one.
        val after = history(session, bookId)
        if (after.none { it.id != extra.id && it.start != null && it.finish == day }) return false
        val page = request(session, "GET", "/read_instances/new?book_id=$bookId")
        val csrf = csrfOf(page.body)
        val r = request(
            session, "POST", extra.removePath!!,
            Http.form("_method" to "delete", "authenticity_token" to csrf),
            mapOf("X-CSRF-Token" to csrf, "Content-Type" to "application/x-www-form-urlencoded;charset=UTF-8", "Accept" to "text/html, application/xhtml+xml", "Origin" to BASE, "Referer" to "$BASE/read_instances/new?book_id=$bookId"),
        )
        return r.ok || r.isRedirect
    }

    /** Every read's edit link on the book page, newest first (the highest read id; they only grow). */
    internal fun editReadPaths(page: String): List<String> =
        RX_12.findAll(page).map { Html.decode(it.groupValues[1]) }.distinct()
            .sortedByDescending { p -> RX_12_ID.find(p)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toLongOrNull() ?: 0L }.toList()

    /** Where the newest read's dates are edited, from the book page; null when it has none to edit. */
    internal fun editReadPath(page: String): String? =
        // The newest read when there are several: the highest read id (they only grow).
        RX_12.findAll(page).map { Html.decode(it.groupValues[1]) }
            .maxByOrNull { p -> RX_12_ID.find(p)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toLongOrNull() ?: 0L }

    /** Where the newest read's dates are edited (or a read is added), from the book page. */
    internal fun readDatesFormPath(page: String, bookId: String): String =
        editReadPath(page)
            ?: RX_13.find(page)?.groupValues?.get(1)?.let { Html.decode(it) }
            ?: "/read_instances/new?book_id=$bookId"

    /** A read-dates form as the site shows it: where it goes, and its fields with their values (and a menu's choices). */
    internal class DateForm(val action: String, val values: LinkedHashMap<String, String>, val options: Map<String, List<Pair<String, String>>>, val dateInputs: Set<String>) {
        /**
         * The fields to send: [started] into the start day, month and year (or a start date
         * field), [finished] into the others; a day not given stays as it was. Null when the form
         * has no date fields at all.
         */
        fun fill(started: java.time.LocalDate?, finished: java.time.LocalDate?): LinkedHashMap<String, String>? {
            val out = LinkedHashMap(values)
            var found = false
            for (name in values.keys.toList()) {
                val n = name.lowercase()
                val part = when {
                    name in dateInputs -> "date"
                    RX_14.containsMatchIn(n) -> "day"
                    "month" in n -> "month"
                    "year" in n -> "year"
                    else -> null
                } ?: continue
                found = true
                val isStart = "start" in n || "began" in n || "from" in n
                val d = (if (isStart) started else finished) ?: continue
                out[name] = when (part) {
                    "date" -> d.toString()
                    "day" -> pick(name, d.dayOfMonth.toString(), null)
                    "month" -> pick(name, d.monthValue.toString(), d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH))
                    else -> d.year.toString()
                }
            }
            return if (found) out else null
        }

        /** The start and finish days the form holds now (null where it has none, or only part of one). */
        fun current(): Pair<java.time.LocalDate?, java.time.LocalDate?> {
            val parts = HashMap<String, Int>()
            var startDate: java.time.LocalDate? = null; var endDate: java.time.LocalDate? = null
            for ((name, value) in values) {
                val n = name.lowercase()
                val isStart = "start" in n || "began" in n || "from" in n
                if (name in dateInputs) {
                    val d = runCatching { java.time.LocalDate.parse(value) }.getOrNull()
                    if (isStart) startDate = d else endDate = d
                    continue
                }
                val part = when { RX_14.containsMatchIn(n) -> "day"; "month" in n -> "month"; "year" in n -> "year"; else -> null } ?: continue
                val v = value.trim().toIntOrNull()
                    ?: if (part == "month") monthNumber(value, options[name]) else null
                v?.let { parts[(if (isStart) "s" else "f") + part] = it }
            }
            fun day(k: String) = runCatching { java.time.LocalDate.of(parts.getValue(k + "year"), parts.getValue(k + "month"), parts.getValue(k + "day")) }.getOrNull()
            return (startDate ?: day("s")) to (endDate ?: day("f"))
        }

        private fun monthNumber(value: String, opts: List<Pair<String, String>>?): Int? {
            val label = opts?.firstOrNull { it.first == value }?.second ?: value
            if (label.isBlank()) return null
            return java.time.Month.entries.firstOrNull { it.name.startsWith(label.trim().take(3).uppercase()) }?.value
        }

        /** The menu choice for [number] (or a month's [word]), in the form the menu uses. */
        private fun pick(name: String, number: String, word: String?): String {
            val opts = options[name] ?: return number
            opts.firstOrNull { it.first.trimStart('0') == number }?.let { return it.first }
            if (word != null) opts.firstOrNull { (v, t) -> v.startsWith(word.take(3), true) || t.startsWith(word.take(3), true) }?.let { return it.first }
            return number
        }

        companion object {
            /** Extract attribute [a] from an HTML tag string, ensuring [a] is strictly the attribute name. */
            internal fun attr(tag: String, a: String): String? {
                // Must be preceded by start or whitespace to prevent matching data-action, stimulus-action, etc.
                val regex = Regex("""(?i)(?:^|\s)${Regex.escape(a)}\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
                val m = regex.find(tag) ?: return null
                val raw = when {
                    m.groups[1] != null -> m.groups[1]!!.value
                    m.groups[2] != null -> m.groups[2]!!.value
                    m.groups[3] != null -> m.groups[3]!!.value
                    else -> ""
                }
                return Html.decode(raw)
            }

            /** The form holding the read's dates, or null. */
            fun parse(html: String): DateForm? {
                // Allow attribute values inside quotes to contain '>' characters (such as data-action="turbo:submit-end->window#...")
                val forms = Regex("""(?is)<form\b((?:[^"'>]|"[^"]*"|'[^']*')*)>(.*?)</form>""").findAll(html).toList()
                // Never the "Add a reread" form (fields "new_read_instance[…]"): sent, it adds a whole new read.
                // Older versions sent it for dates, and a finished book got three identical reads
                // (StoryGraph's own edit link moved, so the page offered only that form).
                val editable = forms.filterNot { "new_read_instance" in it.value || "/read_instances/new" in it.value }
                val m = editable.firstOrNull { "read_instance" in it.value } ?: editable.firstOrNull { f -> RX_15.containsMatchIn(f.value) } ?: return null
                val formTag = m.groupValues[1]
                val rawAction = attr(formTag, "action").orEmpty().trim()
                // Action must be a real address (starts with '/' or 'http'). If malformed or junk (like "submit-end->window"), leave empty to fallback to the page's own URL.
                val action = if (rawAction.startsWith("/") || rawAction.startsWith("http://") || rawAction.startsWith("https://")) rawAction else ""
                val body = m.groupValues[2]
                val values = LinkedHashMap<String, String>()
                val dateInputs = HashSet<String>()
                for (t in RX_16.findAll(body)) {
                    val attrs = t.groupValues[1]
                    val name = attr(attrs, "name") ?: continue
                    val type = (attr(attrs, "type") ?: "text").lowercase()
                    if (type in setOf("submit", "button", "image", "file")) continue
                    if ((type == "checkbox" || type == "radio") && !RX_17.containsMatchIn(attrs)) continue
                    if (type == "date") dateInputs += name
                    values[name] = attr(attrs, "value") ?: ""
                }
                val options = HashMap<String, List<Pair<String, String>>>()
                for (sel in RX_18.findAll(body)) {
                    val attrs = sel.groupValues[1]
                    val name = attr(attrs, "name") ?: continue
                    val opts = Regex("""(?is)<option\b((?:[^"'>]|"[^"]*"|'[^']*')*)>(.*?)</option>""").findAll(sel.groupValues[2]).map { o ->
                        val optAttrs = o.groupValues[1]
                        val text = Html.text(o.groupValues[2])
                        Triple(attr(optAttrs, "value") ?: text, text, RX_19.containsMatchIn(optAttrs))
                    }.toList()
                    options[name] = opts.map { it.first to it.second }
                    values[name] = opts.firstOrNull { it.third }?.first ?: ""
                }
                for (ta in RX_20.findAll(body)) {
                    val attrs = ta.groupValues[1]
                    val name = attr(attrs, "name") ?: continue
                    values[name] = Html.decode(ta.groupValues[2])
                }
                return DateForm(action, values, options, dateInputs)
            }
        }
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        var html = bookPage(session, link)
        val now = statusFrom(html)
        if (now == status) return
        val today = java.time.LocalDate.now()
        // Finished with a read open (12 Dec): that read gets today's finish first. "Read" sent over an
        // open read added a second one ("27 October to No date" and "12 December"), a reread by mistake.
        if (status == ReadStatus.FINISHED && runCatching { finishOpenRead(session, id, today) }.getOrDefault(false)) {
            html = bookPage(session, link)
            if (statusFrom(html) == ReadStatus.FINISHED) return
        }
        // Its status not read off the page (5 Dec): "read" isn't sent blind. Sent to a book already
        // read, StoryGraph adds another read, and the next date sync gives it the same days: the
        // same book three times over in the Read list, all "Finished" the same day. A finished read
        // already there (its "edit" link) means it's read; else it waits for a page that says.
        if (now == null && status == ReadStatus.FINISHED) {
            if (editReadPath(html) != null) return
            // On none of your shelves (29 Dec, a report: books first sent once finished were never marked Read):
            // the page has no status then. Its history says so for sure: no read there, so none can be doubled.
            val none = request(session, "GET", "/read_instances/new?book_id=$id").let { it.ok && noReads(it.body, id) }
            if (!none) throw io.github.prithirajn.readync.net.SkipException("StoryGraph's page didn't say this book's status, so it wasn't marked Read (to keep from adding a second read)")
        }
        val csrf = csrfOf(html)
        val slug = when (status) {
            ReadStatus.TO_READ -> "to-read"
            ReadStatus.READING -> "currently-reading"
            ReadStatus.FINISHED -> "read"
            ReadStatus.PAUSED -> "paused"
            ReadStatus.DNF -> "did-not-finish"
        }
        val body = Http.form("authenticity_token" to csrf)
        var r = request(session, "POST", "/update-status.js?book_id=$id&status=$slug", body, ajaxHeaders(csrf, "$BASE/books/$id"))
        if (status == ReadStatus.READING && r.code == 422) {
            r = request(session, "POST", "/update-status.js?book_id=$id&status=rereading", body, ajaxHeaders(csrf, "$BASE/books/$id"))
        }
        if (!(r.ok || r.isRedirect)) throw ServiceException("StoryGraph didn't accept the status (HTTP ${r.code})")
        // Marked Read: a read StoryGraph added for the finish alone, beside the reading's own, goes.
        if (status == ReadStatus.FINISHED) runCatching { dropExtraRead(session, id, today) }
    }

    /** A progress entry carries its day (the journal's date), so yesterday's reading lands on yesterday. */
    override val datesProgress = true

    override fun pushProgressOn(session: Session, link: Link, percent: Int, visibility: Visibility, readAt: Long) {
        // The reading journal's progress entry, dated the day you read (no words), as StoryGraph's own form does.
        journalEntry(session, link, percent.coerceIn(0, 100), "", readAt = readAt)
        val now = runCatching { percentFrom(bookPage(session, link)) }.getOrNull()
        // Not shown at the new place: the usual update (dated today) so the progress at least goes out.
        if (now != null && kotlin.math.abs(now - percent) > 1) pushProgress(session, link, percent, visibility)
    }

    /**
     * The pages to tell StoryGraph: its own count, unless that's 1 or none (a book Readync added
     * before it passed the page count, or one added without any): then the book's count here.
     * StoryGraph keeps the count your progress is entered against, so this mends those books.
     */
    private fun pagesFor(link: Link, theirs: String?): String {
        val n = theirs?.toIntOrNull() ?: 0
        if (n > 1) return theirs!!
        val ours = runCatching {
            (io.github.prithirajn.readync.source.BookCopies.appContext as? io.github.prithirajn.readync.ReadyncApp)?.store?.snapshot?.books?.get(link.document)?.pageCount
        }.getOrNull()?.takeIf { it > 1 }
        return ours?.toString() ?: theirs ?: "0"
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val html = bookPage(session, link)
        val csrf = csrfOf(html)
        val pages = pagesFor(link, field(html, "read_status[book_num_of_pages]"))
        val body = Http.form(
            "read_status[progress_number]" to percent.coerceIn(0, 100).toString(),
            "read_status[progress_type]" to "percentage",
            "read_status[book_num_of_pages]" to pages,
            "book_id" to id,
            "on_book_page" to "true",
            "authenticity_token" to csrf,
        )
        val r = request(session, "POST", "/update-progress", body, ajaxHeaders(csrf, "$BASE/books/$id"))
        if (!(r.ok || r.isRedirect)) throw ServiceException("StoryGraph didn't accept the progress (HTTP ${r.code})")
        // A 200 isn't always a yes (a page saying something went wrong, a sign-in page): read the book
        // back, and when the new percent isn't there, say so instead of counting it as sent.
        val now = runCatching { percentFrom(bookPage(session, link)) }.getOrNull()
        if (now == null || kotlin.math.abs(now - percent) <= 1) return
        // Still elsewhere: after journal entries dated earlier (highlights sent again at their own
        // places), StoryGraph can keep the bar where the last of those left it. A dated progress entry
        // for today (no words), the same way those entries went in, moves it to where you are.
        runCatching { journalEntry(session, link, percent.coerceIn(0, 100), "") }
        val after = runCatching { percentFrom(bookPage(session, link)) }.getOrNull()
        if (after != null && kotlin.math.abs(after - percent) > 1) {
            throw ServiceException("StoryGraph answered but still shows $after% (sent $percent%)" + (serverReason(r.body)?.let { ": $it" } ?: ""))
        }
    }

    // ---- adding a book StoryGraph doesn't have ----

    override val addBookPage = "$BASE/books/new"
    override val addedBookId = Regex("thestorygraph\\.com/books/([0-9a-fA-F-]{36})")
    override fun webCookies(session: Session): List<Pair<String, String>> =
        session.data.optString("cookies").split(";").map { it.trim() }.filter { it.contains('=') }.map { BASE to it }

    override val addsBooks = true
    override val addBookNote = "Added through StoryGraph's Add a Book form (/books/new); volunteer librarians may complete or review it."

    /** StoryGraph's own add-a-book form, filled from the book's details. */
    override fun addBook(session: Session, document: String, details: io.github.prithirajn.readync.source.BookDetails): RemoteBook {
        val page = request(session, "GET", "/books/new")
        if (!page.ok) throw ServiceException("StoryGraph didn't open its add-a-book form (HTTP ${page.code})")
        val form = io.github.prithirajn.readync.util.HtmlForm.find(page.body, RX_21)
            ?: throw ServiceException("Couldn't find StoryGraph's add-a-book form")
        form.fillBook(details)
        val action = form.action?.let { if (it.startsWith("http")) it else BASE + it } ?: "$BASE/books"
        // The cover goes up as a file when the form takes one (it's an upload, not an address).
        val image = form.coverField?.let { f -> details.coverUrl?.let { Http.bytes(it) }?.let { f to it } }
        val upload = image?.let { (f, bytes) -> form.multipart(f, bytes) }
        val r = request(session, form.method, action, if (upload == null) form.encoded() else null, mapOf(
            "Content-Type" to (upload?.second ?: "application/x-www-form-urlencoded"), "Origin" to BASE, "Referer" to "$BASE/books/new",
        ), raw = upload?.first)
        val where = r.header("location") ?: r.url
        val id = Regex("/books/([0-9a-fA-F-]{8,})").find(where)?.groupValues?.get(1)
            ?: RX_22.find(r.body)?.groupValues?.get(1)
            ?: throw ServiceException(
                if (r.code in 400..499)
                    "StoryGraph requires verification. Tap below to review and save."
                else "StoryGraph didn't create the book (HTTP ${r.code}" + (serverReason(r.body)?.let { ": $it" } ?: "") + ")"
            )
        // StoryGraph may only take the description and cover on the book's edit page: added there
        // when the new book's page doesn't show them yet.
        runCatching { complete(session, id, details) }.getOrNull()?.let { added[id] = it }
        return RemoteBook(id, details.title, details.author, coverUrl = details.coverUrl, pages = details.pages, year = details.year)
    }

    /** What each book added from this app still lacks (StoryGraph id -> missing details). */
    private val added = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    override fun missingAfterAdd(session: Session, document: String, remoteId: String, details: io.github.prithirajn.readync.source.BookDetails): List<String>? =
        added.remove(remoteId)

    /** Whether the book's page shows [details]' description (its first words) and a cover of its own. */
    private fun shows(html: String, details: io.github.prithirajn.readync.source.BookDetails): Pair<Boolean, Boolean> {
        val words = details.description?.let { d -> RX_23.findAll(d).take(6).map { it.value.lowercase() }.toList() }.orEmpty()
        // Compared word by word, so punctuation and line breaks don't matter.
        val text = Regex("[\\p{L}\\p{N}]+").findAll(Html.text(html)).joinToString(" ") { it.value.lowercase() }
        val hasDesc = words.isEmpty() || words.joinToString(" ").let { text.contains(it) }
        // A cover image of its own (StoryGraph's covers are stored uploads), not its placeholder.
        val hasCover = details.coverUrl == null || RX_24.findAll(html).any { m ->
            val src = m.groupValues[1].lowercase()
            (src.contains("cover") || src.contains("amazonaws") || src.contains("cloudfront") || src.contains("/uploads/")) &&
                !src.contains("placeholder") && !src.contains("default") && !src.contains("missing") && !src.contains("no-cover")
        }
        return hasDesc to hasCover
    }

    /**
     * Fills in the description and cover from the new book's edit page when its page doesn't
     * show them. Returns what is still missing afterwards ("description", "cover").
     */
    private fun complete(session: Session, id: String, details: io.github.prithirajn.readync.source.BookDetails): List<String> {
        val page = request(session, "GET", "/books/$id")
        if (!page.ok) return emptyList()
        var (hasDesc, hasCover) = shows(page.body, details)
        if (hasDesc && hasCover) return emptyList()
        val edit = request(session, "GET", "/books/$id/edit")
        val form = if (edit.ok) io.github.prithirajn.readync.util.HtmlForm.find(edit.body, RX_25) else null
        if (form != null) {
            if (!hasDesc) form.setDescription(details.description)
            val image = if (!hasCover) form.coverField?.let { f -> details.coverUrl?.let { Http.bytes(it) }?.let { f to it } } else null
            if (!hasCover && image == null) form.set(RX_26, details.coverUrl)
            val upload = image?.let { (f, bytes) -> form.multipart(f, bytes) }
            val action = form.action?.let { if (it.startsWith("http")) it else BASE + it } ?: "$BASE/books/$id"
            request(session, form.method, action, if (upload == null) form.encoded() else null, mapOf(
                "Content-Type" to (upload?.second ?: "application/x-www-form-urlencoded"), "Origin" to BASE, "Referer" to "$BASE/books/$id/edit",
            ), raw = upload?.first)
            val again = request(session, "GET", "/books/$id")
            if (again.ok) shows(again.body, details).let { hasDesc = it.first; hasCover = it.second }
        }
        return listOfNotNull(if (!hasDesc) "description" else null, if (!hasCover) "cover" else null)
    }

    override val oneEntryPerHighlight = true
    override val progressCarriesHighlights = false
    override val highlightEntriesSetProgress = true

    override fun postHighlight(
        session: Session,
        link: Link,
        percent: Int,
        clip: io.github.prithirajn.readync.source.Clipping,
        previousId: String?,
    ): String? {
        val note = formatHighlights(listOf(clip), 2000).firstOrNull() ?: return null
        // A journal entry at the highlight's place, or at StoryGraph's own when that's further; your real position
        // is sent again after the entries (see highlightEntriesSetProgress).
        journalEntry(session, link, percent.coerceIn(0, 100).takeIf { it > 0 }, note, clip)
        return null
    }

    override val checksHighlights = true

    /**
     * The book's reading journal as text, to look a passage up in before sending it again. Its
     * address is taken from the book page's own link to it; null when there's none or it won't open.
     */
    override fun existingHighlightTexts(session: Session, link: Link): String? {
        val page = bookPage(session, link)
        val href = Regex("href=\"(/[^\"]*journal[^\"]*)\"", RegexOption.IGNORE_CASE).findAll(page)
            .map { Html.decode(it.groupValues[1]) }
            .firstOrNull { link.externalId == null || it.contains(link.externalId) || "journal" in it.lowercase() } ?: return null
        val r = request(session, "GET", href)
        if (!r.ok) return null
        return Html.decode(r.body.replace(RX_27, " ").replace(RX_28, " "))
    }

    private fun journalEntry(session: Session, link: Link, progress: Int?, note: String, clip: io.github.prithirajn.readync.source.Clipping? = null, readAt: Long? = null) {
        val id = link.externalId ?: throw ServiceException("Book isn't linked")
        val html = bookPage(session, link)
        val csrf = csrfOf(html)
        val prevPercent = percentFrom(html)
        val number = progress ?: prevPercent
        val totalPagesStr = pagesFor(link, field(html, "read_status[book_num_of_pages]") ?: field(html, "book_num_of_pages"))
        val totalPages = totalPagesStr.toIntOrNull() ?: 0
        val prevPagesStr = field(html, "read_status[last_reached_pages]")
            ?: field(html, "last_reached_pages")
            ?: if (totalPages > 0) Math.round(prevPercent / 100.0 * totalPages).toInt().toString() else "0"
        val prevPctStr = field(html, "read_status[last_reached_percent]")
            ?: field(html, "last_reached_percent")
            ?: prevPercent.toString()

        // By page where StoryGraph knows the page count: the highlight's exact page, so two in the
        // same percent don't show the same page. Whole percent otherwise.
        val page = clip?.let { io.github.prithirajn.readync.sync.EntryPlace.page(it, totalPages, number, prevPagesStr.toDoubleOrNull()?.toInt()) }
        // Dated the day the passage was highlighted (so entries sent again later sit where they belong
        // in the journal), else today.
        val now = java.util.Calendar.getInstance().apply {
            (clip?.createdAt ?: readAt)?.takeIf { it in 1..(System.currentTimeMillis() / 1000) }?.let { timeInMillis = it * 1000 }
        }
        fun body(byPage: Boolean) = Http.form(
            "authenticity_token" to csrf,
            "progress_update_date[day]" to now.get(java.util.Calendar.DAY_OF_MONTH).toString(),
            "progress_update_date[month]" to (now.get(java.util.Calendar.MONTH) + 1).toString(),
            "progress_update_date[year]" to now.get(java.util.Calendar.YEAR).toString(),
            "progress_minutes" to "",
            "progress_number" to (if (byPage) page.toString() else number.toString()),
            "progress_type" to (if (byPage) "pages" else "percentage"),
            "last_reached_pages" to prevPagesStr,
            "book_num_of_pages" to totalPagesStr,
            "last_reached_percent" to prevPctStr,
            "note" to note,
            "book_id" to id,
            "return_to" to "",
            "button" to "",
        )
        val headers = ajaxHeaders(csrf, "$BASE/books/$id") +
            ("Accept" to "text/vnd.turbo-stream.html, text/html, application/xhtml+xml")
        var r = request(session, "POST", "/update-progress-with-note", body(page != null), headers)
        // By percent instead only when the page was refused outright: after a server error the entry
        // may already be there, and a second one would show twice in your journal.
        if (!(r.ok || r.isRedirect) && page != null && r.code in setOf(400, 422)) r = request(session, "POST", "/update-progress-with-note", body(false), headers)
        if (!(r.ok || r.isRedirect)) throw ServiceException("StoryGraph didn't accept the journal entry (HTTP ${r.code})")
    }

    /**
     * A reading-journal entry via /update-progress-with-note, like ShelfSync. Uses the book's
     * current percent when higher than StoryGraph's so progress and highlights land together.
     */
    override fun postHighlights(
        session: Session,
        link: Link,
        percent: Int,
        entries: List<io.github.prithirajn.readync.source.Clipping>,
    ) {
        for (c in entries) {
            postHighlight(session, link, percent, c, null)
        }
    }
}

/**
 * Which of a book's reads (newest first, as their start and finish days) a sync's days belong to,
 * so one reading is one read. In order: a read already finishing that day ([ALREADY], unless its
 * start is missing and one is given); the open read (no finish); the read started that day
 * ([started], else [sentStart], the start sent before for this read); the read finishing on the day
 * sent before ([sentFinish], corrected here since); a read finishing within [NEAR_DAYS] days.
 * [NONE] when none of them is this read: nothing is changed (a read is never added from here).
 */
internal object ReadPick {
    const val ALREADY = -1
    const val NONE = -2
    const val NEAR_DAYS = 3L

    /** The read (closest finish) of this reading, [start] to [finish], among reads with days. */
    fun overlapping(reads: List<Pair<java.time.LocalDate?, java.time.LocalDate?>>, start: java.time.LocalDate, finish: java.time.LocalDate): Int? =
        reads.indices.filter { i ->
            val (s, f) = reads[i]
            f != null && !f.isBefore(start.minusDays(NEAR_DAYS)) && (s == null || !s.isAfter(finish.plusDays(NEAR_DAYS)))
        }.minByOrNull { i -> kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(reads[i].second, finish)) }

    fun pick(
        reads: List<Pair<java.time.LocalDate?, java.time.LocalDate?>>, started: java.time.LocalDate?, finished: java.time.LocalDate,
        sentStart: java.time.LocalDate?, sentFinish: java.time.LocalDate?,
    ): Int {
        reads.indexOfFirst { it.second == finished }.takeIf { it >= 0 }?.let { i -> return if (started != null && reads[i].first == null) i else ALREADY }
        reads.indexOfFirst { it.second == null }.takeIf { it >= 0 }?.let { return it }
        (started ?: sentStart)?.let { st -> reads.indexOfFirst { it.first == st }.takeIf { it >= 0 }?.let { return it } }
        sentFinish?.let { sf -> reads.indexOfFirst { it.second == sf }.takeIf { it >= 0 }?.let { return it } }
        // A read that finished after this reading began (and didn't start after it ended): the
        // tracker dated it itself (marked read "today", started when the shelf changed).
        (started ?: sentStart)?.let { st -> overlapping(reads, st, finished)?.let { return it } }
        return reads.indices.mapNotNull { i -> reads[i].second?.let { f -> i to kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(f, finished)) } }
            .filter { it.second <= NEAR_DAYS }.minByOrNull { it.second }?.first ?: NONE
    }
}
