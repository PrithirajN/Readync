package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""(\d+)$""")
private val RX_2 = Regex("""id="show_comment_(\d+)"""")

/**
 * BookWyrm, the federated reading site (joinbookwyrm.com, any instance: bookwyrm.social and
 * others): your shelf both ways (to read, reading, read, stopped), your place both ways (its read-
 * through's progress, in percent), the days you started and finished, your stars and review, and
 * your highlights both ways as BookWyrm quotes (with your note and page).
 *
 * BookWyrm has no app API for your own account yet (only ActivityPub's public data), so this signs
 * in like its web page (its form, with Django's CSRF check) and uses the same forms its pages post:
 * /reading-status/<want|start|finish|stop>/<book>, /reading-status/update/<book>, /post/<rating|
 * review|quotation>. Reading back: your shelves through ActivityPub's JSON, your quotes (private ones
 * too) from the book's "your quotes" page, and the read-through's progress from the book's page. A server with two-factor sign-in can't be linked.
 */
object BookWyrmTracker : Tracker {
    override val id = "bookwyrm"
    override val name = "BookWyrm"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PER_UPDATE_FLAG
    override val privacyNote = "Only me keeps quotes, reviews and stars to yourself (BookWyrm's \"Private\"); Everyone posts them publicly. Your shelf and place are kept as BookWyrm keeps them."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your shelf, place, dates, review and quotes on any BookWyrm server"
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "As quotes on the book in BookWyrm, with your note and page (private unless you choose Everyone)."
    override val oneEntryPerHighlight = true
    override val highlightsKeyedById = true

    /** Your quotes on the book can be read back: one whose answer was lost is looked for before it's sent again. */
    override val checksHighlights = true

    override fun existingHighlightTexts(session: Session, link: Link): String? {
        val n = book(link) ?: return null
        return runCatching { mineOnBook(session, n, "quote", 3).joinToString("\n") { it.quote } }.getOrNull()
    }
    override val deletesHighlights = true
    override val bringsHighlights = true
    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val titlesReviews = true
    /** Only a review posted from here is edited; one written there stays beside it. */
    override fun reviewThere(session: Session, link: Link): String = ""
    override val takesDates = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "bookwyrm.social",
        userLabel = "Username or email",
        secretLabel = "Password",
        help = "Your BookWyrm server (bookwyrm.social, or yours), your username or email there and your password. Books are found among the ones your server already knows (search for one on its website once if it's missing). Two-factor sign-in isn't supported.",
        keptNote = "Only the sign-in cookie BookWyrm gives is kept (encrypted); the password isn't.",
        defaultServer = "bookwyrm.social",
    )

    // ---- signing in like the web page ----

    override fun bookPageUrl(session: Session, link: Link): String? = link.externalId?.let { "${base(session).trimEnd('/')}/book/$it" }

    private fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link BookWyrm again")

    private fun cookies(session: Session): String =
        listOfNotNull(session.data.str("sessionid")?.let { "sessionid=$it" }, session.data.str("csrftoken")?.let { "csrftoken=$it" }).joinToString("; ")

    private fun cookieFrom(r: HttpResponse, name: String): String? =
        r.headers["set-cookie"].orEmpty().firstNotNullOfOrNull { c -> Regex("""(?:^|;\s*)$name=([^;]*)""").find(c)?.groupValues?.get(1) }?.takeIf { it.isNotEmpty() }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val page = Http.request("GET", "$b/login", mapOf("Accept" to "text/html"), followRedirects = false)
        if (!page.ok) throw ServiceException("That server answered HTTP ${page.code}; is it a BookWyrm server?")
        val csrf = cookieFrom(page, "csrftoken") ?: throw ServiceException("That doesn't look like a BookWyrm sign-in page")
        val token = Regex("""name="csrfmiddlewaretoken"\s+value="([^"]+)"""").find(page.body)?.groupValues?.get(1) ?: csrf
        // BookWyrm takes your username, your full @name@server or your email here.
        val typed = user.trim().removePrefix("@")
        val form = "csrfmiddlewaretoken=${Http.enc(token)}&localname=${Http.enc(typed)}&password=${Http.enc(secret)}"
        val r = Http.request("POST", "$b/login", mapOf(
            "Content-Type" to "application/x-www-form-urlencoded", "Cookie" to "csrftoken=$csrf", "Referer" to "$b/login", "Origin" to b, "Accept" to "text/html",
        ), form, followRedirects = false)
        val sid = cookieFrom(r, "sessionid")
        val to = r.header("location").orEmpty()
        // With two-factor on, BookWyrm sets a session but sends you to /2fa-check before signing you in.
        if (to.contains("2fa-check")) throw ServiceException("This account uses two-factor sign-in, which can't be linked from an app yet")
        if (to.contains("password-reset") || to.contains("confirm-email") || to.contains("reactivate")) throw ServiceException("BookWyrm wants something done on its website first (sign in there once)")
        if (sid == null || r.code !in 300..399) throw AuthException("BookWyrm didn't accept that username and password")
        val csrf2 = cookieFrom(r, "csrftoken") ?: csrf
        val s = Session(JSONObject().put("server", b).put("sessionid", sid).put("csrftoken", csrf2).toString())
        // Your account's number, which BookWyrm's forms carry (from the home page's post form), and
        // your username (its link to your profile), which you may not have typed.
        val home = Http.request("GET", "$b/", mapOf("Cookie" to cookies(s), "Accept" to "text/html"))
        val userId = Regex("""name="user"\s+value="(\d+)"""").find(home.body)?.groupValues?.get(1)
            ?: throw ServiceException("Signed in, but BookWyrm's page didn't say which account (try again)")
        val local = Regex("""href="/user/([^"/?#]+)/books"""").find(home.body)?.groupValues?.get(1)
            ?: typed.takeIf { '@' !in it }
            ?: throw ServiceException("Signed in, but couldn't tell your username; type it instead of your email")
        s.put("userId", userId); s.put("localname", local)
        return SignInResult(s.encode(), "@$local@${b.removePrefix("https://").removePrefix("http://")}")
    }

    private fun post(session: Session, path: String, fields: List<Pair<String, String>>): HttpResponse {
        val b = base(session)
        val csrf = session.data.str("csrftoken") ?: throw AuthException("Link BookWyrm again")
        val body = (listOf("csrfmiddlewaretoken" to csrf) + fields).joinToString("&") { (k, v) -> "${Http.enc(k)}=${Http.enc(v)}" }
        val r = Http.request("POST", b + path, mapOf(
            "Content-Type" to "application/x-www-form-urlencoded", "Cookie" to cookies(session), "X-CSRFToken" to csrf,
            "Referer" to "$b/", "Origin" to b, "Accept" to "application/json",
        ), body, followRedirects = false)
        signedIn(r)
        if (r.code == 403) throw AuthException("BookWyrm refused the change (signed out?); link BookWyrm again")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("BookWyrm is busy; will retry")
        if (r.code >= 400) throw ServiceException("BookWyrm didn't take it (HTTP ${r.code})")
        return r
    }

    /**
     * A page or its JSON. Redirects are followed by hand (a book's page moves to /book/<n>/s/<title>),
     * so one to the sign-in page is seen as a sign-out rather than followed.
     */
    private fun get(session: Session, path: String, json: Boolean): HttpResponse {
        val h = mapOf("Cookie" to cookies(session), "Accept" to if (json) "application/activity+json, application/json" else "text/html")
        var url = base(session) + path
        repeat(4) {
            val r = Http.request("GET", url, h, followRedirects = false, timeoutMs = 30_000)
            signedIn(r)
            val to = r.header("location")
            if (r.code !in 300..399 || to.isNullOrBlank()) return r
            url = if (to.startsWith("http")) to else base(session) + (if (to.startsWith("/")) to else "/$to")
        }
        throw ServiceException("BookWyrm kept redirecting")
    }

    private fun signedIn(r: HttpResponse) {
        if (r.code in 300..399 && r.header("location").orEmpty().contains("/login")) throw AuthException("BookWyrm signed you out; link it again")
    }

    private fun privacyOf(session: Session) = if (session.visibility == Visibility.PUBLIC) "public" else "direct"
    private fun userId(session: Session) = session.data.str("userId") ?: throw AuthException("Link BookWyrm again")
    private fun localname(session: Session) = session.data.str("localname") ?: throw AuthException("Link BookWyrm again")
    private fun book(link: Link) = link.externalId?.substringAfterLast("/book/")?.substringBefore('/')?.takeIf { it.all(Char::isDigit) }
        ?: throw SkipException("This book isn't matched on BookWyrm")

    // ---- finding a book ----

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val q = listOfNotNull(Matcher0.searchable(title), author?.split(",")?.firstOrNull()?.trim()).joinToString(" ")
        val r = Http.request("GET", base(session) + "/search.json?q=" + Http.enc(q), mapOf("Accept" to "application/json"), timeoutMs = 30_000)
        if (!r.ok) return emptyList()
        val arr = runCatching { JSONArray(r.body) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
            val key = o.str("key") ?: return@mapNotNull null
            if (!key.startsWith(base(session))) return@mapNotNull null // only this server's own books can be shelved here
            val id = key.substringAfterLast("/book/").substringBefore('/').takeIf { it.all(Char::isDigit) } ?: return@mapNotNull null
            RemoteBook(id, o.str("title") ?: return@mapNotNull null, o.str("author"), coverUrl = o.str("cover"), year = o.optInt("year").takeIf { it > 0 })
        }
    }

    // ---- shelves ----

    private val shelfOf = mapOf("to-read" to ReadStatus.TO_READ, "reading" to ReadStatus.READING, "read" to ReadStatus.FINISHED, "stopped-reading" to ReadStatus.DNF)

    /** Your shelves, book number -> shelf, kept a few minutes. */
    private val shelved = ConcurrentHashMap<String, Pair<Long, Map<String, ReadStatus>>>()

    private fun shelves(session: Session): Map<String, ReadStatus> {
        val who = base(session) + "|" + localname(session)
        shelved[who]?.takeIf { System.currentTimeMillis() - it.first < 5 * 60_000 }?.let { return it.second }
        val out = HashMap<String, ReadStatus>()
        for ((shelf, status) in shelfOf) {
            var page = 1
            while (page <= 30) {
                val r = get(session, "/user/${Http.enc(localname(session))}/books/$shelf?page=$page", json = true)
                if (!r.ok) break
                val items = jsonOrNull(r.body)?.arr("orderedItems")?.let { a -> (0 until a.length()).map { a.opt(it) } }.orEmpty()
                for (it in items) {
                    val url = (it as? JSONObject)?.str("id") ?: it as? String ?: continue
                    url.substringAfterLast("/book/").substringBefore('/').takeIf { n -> n.all(Char::isDigit) }?.let { n -> out[n] = status }
                }
                if (items.isEmpty() || jsonOrNull(r.body)?.str("next") == null) break
                page++
            }
        }
        shelved[who] = System.currentTimeMillis() to out
        return out
    }

    /** The book's page: its read-through (id and progress) as the page's progress form shows them. */
    private data class ReadThrough(val id: String?, val progress: Int?, val percentMode: Boolean)

    private fun readThrough(session: Session, bookNo: String): ReadThrough {
        val html = get(session, "/book/$bookNo", json = false).body
        val form = Regex("""<form[^>]+action="/reading-status/update/$bookNo/?"[\s\S]*?</form>""").find(html)?.value ?: return ReadThrough(null, null, true)
        val id = Regex("""name="id"\s+value="(\d+)"""").find(form)?.groupValues?.get(1)
        val prog = Regex("""name="progress"[^>]*value="(\d+)"""").find(form)?.groupValues?.get(1)?.toIntOrNull()
        val pct = Regex("""<option[^>]*value="PCT"[^>]*selected""").containsMatchIn(form) || !Regex("""<option[^>]*value="PG"[^>]*selected""").containsMatchIn(form)
        return ReadThrough(id, prog, pct)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val n = book(link)
        val st = shelves(session)[n]
        val rt = if (st == ReadStatus.READING) runCatching { readThrough(session, n) }.getOrNull() else null
        val percent = when {
            st == ReadStatus.FINISHED -> 100
            rt?.progress != null && rt.percentMode -> rt.progress
            else -> null
        }
        return RemoteState(st, percent?.coerceIn(0, 100))
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val n = book(link)
        var rt = readThrough(session, n)
        if (rt.id == null) {
            // Not started there yet: start it, which makes the read-through.
            post(session, "/reading-status/start/$n", emptyList())
            shelved.clear()
            rt = readThrough(session, n)
        }
        val id = rt.id ?: throw ServiceException("BookWyrm didn't start the book")
        post(session, "/reading-status/update/$n", listOf("id" to id, "progress" to percent.coerceIn(0, 100).toString(), "progress_mode" to "PCT"))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val n = book(link)
        val today = java.time.LocalDate.now().toString()
        when (status) {
            ReadStatus.TO_READ -> post(session, "/reading-status/want/$n", emptyList())
            ReadStatus.READING -> post(session, "/reading-status/start/$n", listOf("start_date" to today))
            ReadStatus.FINISHED -> post(session, "/reading-status/finish/$n", listOf("finish_date" to today))
            ReadStatus.DNF -> post(session, "/reading-status/stop/$n", listOf("stopped_date" to today))
            else -> return
        }
        shelved.clear()
    }

    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val n = book(link)
        val id = readThrough(session, n).id ?: return
        val fields = mutableListOf("id" to id)
        started?.let { fields += "start_date" to it.toString() }
        finished?.let { fields += "finish_date" to it.toString() }
        if (fields.size > 1) post(session, "/edit-readthrough", fields)
    }

    // ---- stars and review ----

    /**
     * Your stars and review: the one posted from here is edited after that (its id remembered),
     * rather than a new review each time; a rating that gains words becomes a review (the bare
     * rating deleted), as BookWyrm keeps them apart.
     */
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val n = book(link)
        val stars = rating?.takeIf { it > 0 }?.let { (Math.round(it * 2) / 2.0).coerceIn(0.5, 5.0).toString() }.orEmpty()
        val kind = if (text.isNullOrBlank()) "rating" else "review"
        // A review has a title of its own here (255 characters at most).
        val (title, words) = io.github.prithirajn.readync.util.Markdown.titled(text.orEmpty())
        if (kind == "rating" && stars.isEmpty()) return
        val mine = session.data.optJSONObject("reviews") ?: JSONObject()
        val had = mine.optJSONObject(n)
        val fields = if (kind == "rating") listOf("user" to userId(session), "book" to n, "rating" to stars, "privacy" to privacyOf(session))
        else listOf("user" to userId(session), "book" to n, "name" to title.orEmpty().take(255), "content" to words, "rating" to stars,
            "content_warning" to "", "privacy" to privacyOf(session))
        val oldId = had?.optString("id")?.takeIf { it.isNotBlank() }
        if (oldId != null && had.optString("kind") == kind) {
            post(session, "/post/$kind/$oldId", fields)
            return
        }
        if (oldId != null) runCatching { post(session, "/delete-status/$oldId", emptyList()) }
        post(session, "/post/$kind", fields)
        // The new one's id: the newest of yours on the book's "your reviews" page.
        val id = runCatching { mineOnBook(session, n, "review", 1).firstOrNull()?.id }.getOrNull()
        session.put("reviews", mine.put(n, JSONObject().put("kind", kind).put("id", id ?: "")))
    }

    // ---- highlights: quotes ----

    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val n = book(link)
        val fields = mutableListOf("user" to userId(session), "book" to n, "quote" to clip.text.trim(),
            "content" to clip.note?.trim().orEmpty(), "privacy" to privacyOf(session),
            "content_warning" to if (clip.spoiler) "Spoiler" else "")
        if (clip.spoiler) fields += "sensitive" to "true"
        clip.page?.let { fields += listOf("position" to it.toString(), "position_mode" to "PG") }
            ?: clip.percent?.let { fields += listOf("position" to Math.round(it * 100).toString(), "position_mode" to "PCT") }
        val prev = previousId?.let { RX_1.find(it)?.groupValues?.get(1) }
        post(session, prev?.let { "/post/quotation/$it" } ?: "/post/quotation", fields)
        if (prev != null) return "bookwyrm:$prev"
        // BookWyrm's answer doesn't carry the new quote's id: it's your newest quote on the book with these words.
        val want = html(clip.text).take(60)
        val id = runCatching { mineOnBook(session, n, "quote", 1).firstOrNull { it.quote.startsWith(want) || want.startsWith(it.quote.take(60)) }?.id }.getOrNull()
        return id?.let { "bookwyrm:$it" }
    }

    override fun deleteHighlight(session: Session, remoteId: String) {
        val id = Regex("""(\d+)$""").find(remoteId)?.groupValues?.get(1) ?: return
        post(session, "/delete-status/$id", emptyList())
    }

    internal data class Mine(val id: String, val quote: String, val note: String?, val page: Int?)

    /**
     * Your own statuses of a kind ("quote" or "review") on a book, newest first, from the book's
     * "your quotes / reviews" page: unlike your outbox, it has the private ones too.
     */
    private fun mineOnBook(session: Session, bookNo: String, kind: String, pages: Int = 20): List<Mine> {
        val out = ArrayList<Mine>()
        for (page in 1..pages) {
            val r = get(session, "/book/$bookNo/$kind?page=$page", json = false)
            if (!r.ok) break
            val got = parseMine(r.body)
            out += got.filter { m -> out.none { it.id == m.id } }
            if (got.isEmpty() || !r.body.contains("page=${page + 1}")) break
        }
        return out
    }

    /** The statuses on a BookWyrm page: each one's body comes before its reply panel ("show_comment_<id>"). */
    internal fun parseMine(page: String): List<Mine> {
        val out = ArrayList<Mine>()
        var from = 0
        for (m in RX_2.findAll(page)) {
            val chunk = page.substring(from, m.range.first)
            from = m.range.last
            val quote = Regex("""<blockquote[^>]*>([\s\S]*?)</blockquote>""").find(chunk)?.groupValues?.get(1)?.let { html(it) }.orEmpty()
            val note = Regex("""itemprop="reviewBody"\s*>([\s\S]*?)</div>""").find(chunk)?.groupValues?.get(1)?.let { html(it) }?.takeIf { it.isNotBlank() }
            val pg = Regex("""\(Page ([\d,]+)""").find(chunk.substringAfter("</blockquote>", ""))?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            out += Mine(m.groupValues[1], quote, note, pg)
        }
        return out
    }

    /** Your quotes on this book (private ones included). */
    override fun highlights(session: Session, link: Link): List<Clipping> {
        val n = book(link)
        val now = System.currentTimeMillis() / 1000
        return mineOnBook(session, n, "quote").filter { it.quote.isNotBlank() }.map { q ->
            Clipping(id = "bookwyrm:${q.id}", document = link.document, text = q.quote, note = q.note, chapter = null, createdAt = now, page = q.page)
        }
    }

    /** HTML as plain text (BookWyrm sends quotes and notes as HTML). */
    private fun html(s: String?): String = (s ?: "").replace(Regex("(?i)<br\\s*/?>|</p>"), "\n").replace(Regex("<[^>]+>"), "")
        .replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()
}
