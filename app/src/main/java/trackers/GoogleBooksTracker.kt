package io.github.prithirajn.readync.trackers

import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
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
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""[?&]id=([A-Za-z0-9_-]{12})""")
private val RX_2 = Regex("""/books/(?:edition/[^/]+/|details/[^?]*?id=)?([A-Za-z0-9_-]{12})(?:[/?#]|$)""")
private val RX_3 = Regex("""[A-Za-z0-9_-]{12}""")

/**
 * Google Books / Google Play Books, through Google's Books API (developers.google.com/books,
 * /mylibrary): your Play Books library, the highlights and notes you make in Play Books brought here
 * with their page, and the Google Books shelves (To read, Reading now, Have read) both ways. Your
 * place in a book went: Google answers "501 Not Implemented" for reading positions since late 2026,
 * so progress comes from the Play Books screen reader (PlayBooksWatcher) or the shelves you pick. Books are matched in your Play
 * Books library first (bought and uploaded ones), or by a Play Books link pasted when matching.
 *
 * Signed in through Google's own sheet on the phone (Play services' authorization, the Books
 * scope), so no password or client secret is kept: each sync asks Play services for a fresh token.
 * Google needs to know the app for that: an Android OAuth client for its package and signing key in
 * a Google Cloud project with the Books API on (see [setupHelp]).
 *
 * What Google's API doesn't do: stars and reviews (taken out of the API years ago), Play Books' own
 * shelves and its "finished" mark (the new Play Books library shows neither the API's shelves nor
 * gives its own to apps; the shelves show on books.google.com › My library), and highlights written
 * from outside Play Books (they need Play Books' own positions in its copy).
 */
object GoogleBooksTracker : Tracker {
    override val id = "googlebooks"
    override val name = "Google Books"
    override val signInKind = SignInKind.GOOGLE
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your Google Books shelves are private unless you made one public on Google Books."
    override val readsProgress = true
    override val bringsPositions = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = "Your Play Books library and highlights" + (if (io.github.prithirajn.readync.Edition.playBooks) "; progress through the Play Books screen reader" else "")
    override val bringsHighlights = true

    const val SCOPE = "https://www.googleapis.com/auth/books"
    private const val API = "https://www.googleapis.com/books/v1"

    val setupHelp = "Google lets an app use your Books library only once it's registered: in a Google Cloud project with the Books API on, an OAuth client of type Android for package %s and SHA-1 %s (and the Books scope on its consent screen, with your account as a test user while it's in testing)."

    fun authorizationRequest(): AuthorizationRequest =
        AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    // ---- tokens, from Play services ----

    @Volatile private var cached: Pair<String, Long>? = null

    /** A token for the Books scope, asked of Play services (no screen: one that needs you is a sign-in again). */
    private fun token(): String {
        cached?.takeIf { it.second > System.currentTimeMillis() }?.let { return it.first }
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: throw ServiceException("Google Books isn't ready yet")
        val r = try {
            Tasks.await(Identity.getAuthorizationClient(ctx).authorize(authorizationRequest()), 30, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw explain(e.cause ?: e)
        } catch (e: java.util.concurrent.TimeoutException) {
            throw io.github.prithirajn.readync.net.BusyException("Google didn't answer; will retry")
        }
        if (r.hasResolution()) throw AuthException("Google wants you to allow Google Books again: sign in again")
        val t = r.accessToken?.takeIf { it.isNotBlank() } ?: throw AuthException("Google gave no permission for Google Books: sign in again")
        cached = t to System.currentTimeMillis() + 45 * 60_000L
        return t
    }

    /** What a Play services refusal means, in words. */
    fun explain(e: Throwable): Exception {
        val code = (e as? ApiException)?.statusCode
        return when (code) {
            10 -> ServiceException("Google doesn't know this copy of Readync yet (DEVELOPER_ERROR): it needs registering for the Books API first")
            7 -> io.github.prithirajn.readync.net.NetworkException("No connection to Google")
            16, 12501 -> AuthException("Google sign-in was cancelled")
            null -> ServiceException(e.message ?: "Google sign-in failed")
            else -> ServiceException("Google sign-in failed (code $code)")
        }
    }

    private fun call(method: String, path: String): HttpResponse {
        var r = Http.request(method, API + path, mapOf("Authorization" to "Bearer ${token()}", "Accept" to "application/json"), if (method == "POST") "" else null, timeoutMs = 30_000)
        if (r.code == 401) { // the token ran out early: one fresh try
            cached = null
            r = Http.request(method, API + path, mapOf("Authorization" to "Bearer ${token()}", "Accept" to "application/json"), if (method == "POST") "" else null, timeoutMs = 30_000)
            if (r.code == 401) throw AuthException("Google signed Google Books out: sign in again")
        }
        if (r.code == 403 && r.body.contains("accessNotConfigured", true)) throw ServiceException("The Books API isn't turned on in Readync's Google Cloud project")
        if (r.code == 429 || (r.code == 403 && r.body.contains("rateLimitExceeded", true))) throw io.github.prithirajn.readync.net.BusyException("Google Books is busy; will retry")
        return r
    }

    /** Called with the token from the sign-in sheet: checks it reaches your library. */
    fun signInWithAccessToken(token: String, email: String?): SignInResult {
        cached = token to System.currentTimeMillis() + 45 * 60_000L
        val r = call("GET", "/mylibrary/bookshelves")
        if (!r.ok) throw ServiceException("Google Books answered HTTP ${r.code}")
        return SignInResult(JSONObject().put("email", email ?: "").toString(), email?.takeIf { it.isNotBlank() } ?: "Google Books")
    }

    // ---- finding a book ----

    private fun toBook(v: JSONObject): RemoteBook? {
        val id = v.str("id") ?: return null
        val info = v.obj("volumeInfo") ?: return null
        val title = listOfNotNull(info.str("title"), info.str("subtitle")).joinToString(": ").ifBlank { return null }
        val authors = info.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }?.ifBlank { null }
        return RemoteBook(
            id, title, authors,
            coverUrl = info.obj("imageLinks")?.let { it.str("thumbnail") ?: it.str("smallThumbnail") }?.replace("http://", "https://"),
            pages = info.int("pageCount"),
            year = info.str("publishedDate")?.take(4)?.toIntOrNull(),
            rating = info.num("averageRating"), ratingsCount = info.int("ratingsCount"), popularity = info.int("ratingsCount"),
        )
    }

    private fun volumes(q: String): List<RemoteBook> {
        val r = call("GET", "/volumes?printType=books&maxResults=10&q=" + Http.enc(q))
        if (!r.ok) return emptyList()
        return jsonOrNull(r.body)?.arr("items")?.objects().orEmpty().mapNotNull(::toBook)
    }

    /** A Play Books / Google Books link's book id ("…/reader?id=2lZJPQAAAEAJ", "books?id=…"), or a bare id. */
    internal fun idFrom(text: String): String? {
        val t = text.trim()
        RX_1.find(t)?.let { return it.groupValues[1] }
        RX_2.find(t)?.let { return it.groupValues[1] }
        return t.takeIf { RX_3.matches(it) && it.any(Char::isDigit) && it.any(Char::isUpperCase) }
    }

    private fun volume(id: String): JSONObject? {
        val r = call("GET", "/volumes/${Http.enc(id)}")
        return if (r.ok) jsonOrNull(r.body) else null
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        // A Play Books link (or its id) pasted when matching by hand: that book.
        idFrom(title)?.let { id -> return listOfNotNull(volume(id)?.let(::toBook)) }
        val digits = title.filter { it.isDigit() || it == 'X' }
        if (digits.length == 10 || digits.length == 13) return findByIsbn(session, digits)
        // Your Play Books library first (the copy whose place and highlights Play Books keeps), then all of Google Books.
        val mine = runCatching { library(Matcher0.searchable(title)) }.getOrDefault(emptyList())
        val q = "intitle:" + Matcher0.searchable(title) + (author?.split(",")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { " inauthor:$it" } ?: "")
        return (mine + volumes(q).filter { v -> mine.none { it.id == v.id } }).take(12)
    }

    /** Books in your Play Books library ("My Google eBooks", shelf 7: bought and uploaded), optionally matching [q]. */
    private fun library(q: String? = null, max: Int = 200): List<RemoteBook> {
        val out = ArrayList<RemoteBook>()
        var start = 0
        while (out.size < max) {
            val r = call("GET", "/mylibrary/bookshelves/7/volumes?maxResults=40&startIndex=$start" + (q?.let { "&q=" + Http.enc(it) } ?: ""))
            if (!r.ok) break
            val items = jsonOrNull(r.body)?.arr("items")?.objects().orEmpty()
            out += items.mapNotNull(::toBook)
            if (items.size < 40) break
            start += 40
        }
        return out
    }

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> = volumes("isbn:" + isbn.filter { it.isDigit() || it == 'X' })

    // ---- shelves ----

    // Google's own shelf numbers (developers.google.com/books/docs/v1/using#ids).
    private val shelfOf = mapOf(2 to ReadStatus.TO_READ, 3 to ReadStatus.READING, 4 to ReadStatus.FINISHED)
    private val shelfFor = shelfOf.entries.associate { it.value to it.key }

    /** Volume id -> shelf, kept a few minutes. */
    private val shelved = ConcurrentHashMap<String, Pair<Long, Map<String, ReadStatus>>>()

    private fun shelves(session: Session): Map<String, ReadStatus> {
        val who = session.data.str("email").orEmpty()
        shelved[who]?.takeIf { System.currentTimeMillis() - it.first < 5 * 60_000 }?.let { return it.second }
        val out = HashMap<String, ReadStatus>()
        // Have read last, so a book on two shelves counts as read.
        for ((shelf, status) in shelfOf.entries.sortedBy { it.key }) {
            var start = 0
            while (start < 2000) {
                val r = call("GET", "/mylibrary/bookshelves/$shelf/volumes?projection=lite&maxResults=40&startIndex=$start")
                if (!r.ok) break
                val o = jsonOrNull(r.body) ?: break
                val items = o.arr("items")?.objects().orEmpty()
                for (v in items) v.str("id")?.let { out[it] = status }
                if (items.size < 40) break
                start += 40
            }
        }
        shelved[who] = System.currentTimeMillis() to out
        return out
    }

    /** Your Play Books library, to match books against. */
    override fun shelfCandidates(session: Session): List<RemoteBook> = runCatching { library() }.getOrDefault(emptyList())

    override fun state(session: Session, link: Link): RemoteState {
        val vol = link.externalId ?: throw SkipException("This book isn't matched on Google Books")
        val shelf = shelves(session)[vol]
        val pct = runCatching { place(session, vol) }.getOrNull()?.let { (page, total, _) -> Math.round(page * 100.0 / total).toInt().coerceIn(0, 100) }
        return RemoteState(shelf ?: if ((pct ?: 0) > 0) ReadStatus.READING else null, pct)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    // ---- your place in Play Books: a page ("GBS.PA9") ----

    /** The page in a Play Books position ("GBS.PA9", "GBS.PA9.w.1.0.0"; front matter "GBS.PR3" is page 0), or null. */
    internal fun pageOf(pos: String?): Int? {
        val m = Regex("""GBS\.P([A-Z])(\d+)""").find(pos ?: return null) ?: return pos.trim().toIntOrNull()
        return if (m.groupValues[1] == "A") m.groupValues[2].toIntOrNull() else 0
    }

    /** The book's page count in Play Books' numbering (kept per book). */
    private fun pages(session: Session, vol: String): Int? {
        val known = session.data.optJSONObject("pages") ?: JSONObject()
        known.optInt(vol).takeIf { it > 0 }?.let { return it }
        val info = volume(vol)?.obj("volumeInfo") ?: return null
        val n = (info.int("pageCount") ?: info.int("printedPageCount"))?.takeIf { it > 0 } ?: return null
        session.put("pages", known.put(vol, n))
        return n
    }

    /** Where you are in Play Books: (page, pages, when, in unix seconds), or null when it has no place for the book. */
    private fun place(session: Session, vol: String): Triple<Int, Int, Long>? {
        val r = call("GET", "/mylibrary/readingpositions/${Http.enc(vol)}")
        if (!r.ok) return null
        val o = jsonOrNull(r.body) ?: return null
        val page = pageOf(o.str("gbTextPosition")) ?: pageOf(o.str("gbImagePosition")) ?: pageOf(o.str("pdfPosition")) ?: return null
        val total = pages(session, vol) ?: return null
        return Triple(page.coerceIn(0, total), total, isoSeconds(o.opt("updated")))
    }

    override fun position(session: Session, link: Link): RemotePosition? {
        val vol = link.externalId ?: return null
        val (page, total, at) = place(session, vol) ?: return null
        if (at <= 0 || page <= 0) return null
        // Its last page (or one before it) counts as finished.
        return RemotePosition(page.toDouble() / total, page >= total - 1, at)
    }

    /**
     * Your place as a page in Play Books ("GBS.PA<n>", its own numbering), only ever forward: Play
     * Books opens the book there next time.
     */
    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val vol = link.externalId ?: throw SkipException("This book isn't matched on Google Books")
        val total = pages(session, vol) ?: throw SkipException("Google Books doesn't say how many pages this book has")
        val page = Math.round(percent.coerceIn(0, 100) / 100.0 * total).toInt().coerceIn(1, total)
        val now = runCatching { place(session, vol)?.first }.getOrNull() ?: 0
        if (page <= now) return
        val at = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
        val r = call("POST", "/mylibrary/readingpositions/${Http.enc(vol)}/setPosition?position=${Http.enc("GBS.PA$page")}&timestamp=${Http.enc(at)}&action=next-page")
        // Google switched reading positions off for apps (26 Dec): nothing to send; the shelf still goes.
        if (r.code == 501) return
        if (r.code == 404 || r.code == 400) throw SkipException("Play Books doesn't keep a place for this book (only for ones in your Play Books library)")
        checkAnswer(r, name, "place", authOn403 = false)
    }

    /** On its shelf, and off the other two (Google lets a book sit on several). */
    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val vol = link.externalId ?: throw SkipException("This book isn't matched on Google Books")
        val to = shelfFor[status] ?: return
        val r = call("POST", "/mylibrary/bookshelves/$to/addVolume?volumeId=${Http.enc(vol)}")
        checkAnswer(r, name, "shelf", authOn403 = false)
        for (other in shelfOf.keys - to) {
            runCatching { call("POST", "/mylibrary/bookshelves/$other/removeVolume?volumeId=${Http.enc(vol)}") }
        }
        shelved.clear()
    }

    // ---- highlights from Play Books ----

    /** The highlights and notes you made on this book in Google Play Books (deleted ones left out). */
    override fun highlights(session: Session, link: Link): List<Clipping> {
        val vol = link.externalId ?: return emptyList()
        val out = ArrayList<Clipping>()
        var page: String? = null
        var rounds = 0
        do {
            // Every layer of yours (Play Books keeps highlights and notes on its "notes" layer); "notes"
            // named only if Google asks for a layer.
            val q = "/mylibrary/annotations?volumeId=${Http.enc(vol)}&maxResults=40" + (page?.let { "&pageToken=${Http.enc(it)}" } ?: "")
            var r = call("GET", q)
            if (r.code == 400) r = call("GET", "$q&layerId=notes")
            if (!r.ok) break
            val o = jsonOrNull(r.body) ?: break
            for (a in o.arr("items")?.objects().orEmpty()) {
                if (a.optBoolean("deleted")) continue
                val text = a.str("selectedText")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val id = a.str("id") ?: continue
                out += Clipping(
                    id = "googlebooks:$id", document = link.document, text = text,
                    note = a.str("data")?.trim()?.takeIf { it.isNotEmpty() }, chapter = null,
                    page = a.optJSONArray("pageIds")?.optString(0)?.let { pageOf(it) }?.takeIf { it > 0 },
                    createdAt = isoSeconds(a.opt("created")).takeIf { it > 0 } ?: isoSeconds(a.opt("updated")).takeIf { it > 0 } ?: System.currentTimeMillis() / 1000,
                )
            }
            page = o.str("nextPageToken")
            rounds++
        } while (page != null && rounds < 15)
        return out
    }

    // ---- Books you read only in Play Books ----

    override val readsLibrary = true
    override val highlightsForOwnBooks = true

    /** A book in your Play Books library, for choosing its shelf (GooglePicksSheet). */
    data class PlayBook(
        val id: String, val title: String, val author: String?, val coverUrl: String?, val isbn: String?,
        val sample: Boolean, val googleShelf: ReadStatus?, val pageCount: Int?, val updatedAt: Long,
        /** A file you uploaded to Play Books: Google gives its cover only to you, so the API's cover is a grey "no image". */
        val uploaded: Boolean = false,
    )

    private fun shelfItems(n: Int, max: Int = 400): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var start = 0
        while (out.size < max) {
            val r = call("GET", "/mylibrary/bookshelves/$n/volumes?maxResults=40&startIndex=$start")
            if (!r.ok) break
            val items = jsonOrNull(r.body)?.optJSONArray("items").objs()
            out += items
            if (items.size < 40) break
            start += 40
        }
        return out
    }

    /** Every book in your Play Books library (and on Google's Reading now / Have read / To read shelves). */
    fun playLibrary(): List<PlayBook> {
        val on = HashMap<String, ReadStatus>()
        for ((n, st) in listOf(2 to ReadStatus.TO_READ, 3 to ReadStatus.READING, 4 to ReadStatus.FINISHED)) for (v in shelfItems(n)) v.textOf("id")?.let { on[it] = st }
        val seen = HashSet<String>()
        val out = ArrayList<PlayBook>()
        val all = shelfItems(7) + listOf(3, 4).flatMap { shelfItems(it) }
        for (v in all) {
            val id = v.textOf("id") ?: continue
            if (!seen.add(id)) continue
            val info = v.optJSONObject("volumeInfo") ?: continue
            val title = info.textOf("title") ?: continue
            val user = v.optJSONObject("userInfo")
            out += PlayBook(
                id = id, title = title,
                author = info.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }?.ifBlank { null },
                // Not for uploads: without your sign-in Google answers with a grey placeholder (27 Dec).
                coverUrl = info.optJSONObject("imageLinks")?.textOf("thumbnail")?.replace("http://", "https://")?.takeIf { user?.optBoolean("isUploaded") != true },
                uploaded = user?.optBoolean("isUploaded") == true,
                isbn = info.optJSONArray("industryIdentifiers").objs().firstOrNull { it.textOf("type") == "ISBN_13" }?.textOf("identifier"),
                // Samples and free previews: in the list, but not yours (no copy of your own).
                sample = user == null || !user.optBoolean("isPurchased") && !user.optBoolean("isUploaded"),
                googleShelf = on[id], pageCount = info.optInt("pageCount").takeIf { it > 0 },
                updatedAt = isoSeconds(user?.opt("updated")),
            )
        }
        return out
    }

    /** How many highlights and notes you made in this book in Play Books (for the shelf list). */
    fun highlightCount(vol: String): Int = runCatching {
        val r = call("GET", "/mylibrary/annotations?volumeId=${Http.enc(vol)}&maxResults=40")
        jsonOrNull(r.body)?.optJSONArray("items").objs().count { !it.optBoolean("deleted") && !it.optString("selectedText").isNullOrBlank() }
    }.getOrDefault(0)

    /**
     * Your Play Books reading, as far as Readync can know it: Google's API gives no progress any
     * more ("501 Not Implemented", 26 Dec), so each book's shelf comes from what the Play Books
     * screen reader saw in the Play Books app (with its percent), else the shelf you picked for it
     * after signing in, else Google's own Reading now / Have read shelves.
     */
    override fun library(session: Session): List<LibraryBook> {
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext
        val picks = ctx?.let { PlayBooksSeen.picks(it) }.orEmpty()
        val out = ArrayList<LibraryBook>()
        for (b in playLibrary()) {
            if (b.sample) continue
            val seen = ctx?.let { PlayBooksSeen.find(it, b.title, b.author) }
            val status = seen?.let { PlayBooksSeen.status(it) } ?: picks[b.id] ?: b.googleShelf?.takeIf { it != ReadStatus.TO_READ } ?: continue
            if (status == ReadStatus.TO_READ) continue
            val pct = seen?.percent?.takeIf { status == ReadStatus.READING }
            val at = seen?.at?.takeIf { it > 0 } ?: b.updatedAt
            out += LibraryBook(
                id = b.id, title = b.title, author = b.author, coverUrl = b.coverUrl,
                status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else pct?.let { it / 100.0 },
                updatedAt = at, keys = setOfNotNull("gbooks:${b.id}", b.isbn?.let { "isbn:$it" }),
                finishedAt = if (status == ReadStatus.FINISHED) at.takeIf { it > 0 } else null,
                pageCount = b.pageCount, mediaKind = "ebook",
            )
        }
        // Books the Play Books app showed as reading or finished that Google's list doesn't have
        // under the same title: brought in anyway, so none goes missing.
        if (ctx != null) for (s in PlayBooksSeen.all(ctx)) {
            val status = PlayBooksSeen.status(s) ?: continue
            if (out.any { io.github.prithirajn.readync.sync.Matcher.bookKey(it.title) == io.github.prithirajn.readync.sync.Matcher.bookKey(s.title) || io.github.prithirajn.readync.sync.Matcher.sameBook(it.title, it.author, s.title, s.author) }) continue
            out += LibraryBook(
                id = "seen:" + io.github.prithirajn.readync.sync.Matcher.bookKey(s.title), title = s.title, author = s.author, coverUrl = null,
                status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else s.percent?.let { it / 100.0 },
                updatedAt = s.at, finishedAt = if (status == ReadStatus.FINISHED) s.at else null, mediaKind = "ebook",
            )
        }
        return out
    }
}
