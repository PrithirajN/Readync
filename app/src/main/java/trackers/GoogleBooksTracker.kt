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
 *
 * Google's sign-in is only in the full app (5.28.2): Google gives every copy of Readync together
 * 1,000 requests a day, which the public one used up. The public Play Books version reads the Play
 * Books app on the phone instead ([local]); the main public download has no Google Books at all and
 * points to that version.
 */
object GoogleBooksTracker : Tracker {
    override val id = "googlebooks"
    override val name = "Google Books"
    override val signInKind = SignInKind.GOOGLE

    /** No Google account: everything comes from what the Play Books app shows on this phone (PlayBooksSeen). */
    val local: Boolean = !io.github.prithirajn.readync.Edition.full
    override val writes = !local
    override val libraryOnly = local

    /** The "sign-in" of the Play Books version: nothing to sign in to. */
    fun localLink() = SignInResult(JSONObject().put(LOCAL, true).toString(), "this phone")
    fun isLocalLink(credential: String?) = Session(credential).data.optBoolean(LOCAL)
    private const val LOCAL = "local"

    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = if (local) "Only what the Play Books app shows on this phone; nothing is sent to Google."
        else "Your Google Books shelves are private unless you made one public on Google Books."
    override val readsProgress = true
    override val bringsPositions = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = when {
        !local -> "Your Play Books library and highlights; progress through the Play Books screen reader"
        io.github.prithirajn.readync.Edition.playBooks -> "Your books, audiobooks and progress, read from the Play Books app on this phone"
        else -> "Only in the Play Books version of Readync, which installs through Obtainium"
    }
    override val bringsHighlights = !local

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

    /** When Google's daily allowance starts again: midnight Pacific time. */
    internal fun secondsToReset(now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(java.time.ZoneId.of("America/Los_Angeles"))): Long =
        java.time.Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).seconds.coerceAtLeast(60)

    private fun call(method: String, path: String): HttpResponse {
        if (local) throw ServiceException("This version of Readync doesn't use Google's sign-in")
        var r = Http.request(method, API + path, mapOf("Authorization" to "Bearer ${token()}", "Accept" to "application/json"), if (method == "POST") "" else null, timeoutMs = 30_000)
        if (r.code == 401) { // the token ran out early: one fresh try
            cached = null
            r = Http.request(method, API + path, mapOf("Authorization" to "Bearer ${token()}", "Accept" to "application/json"), if (method == "POST") "" else null, timeoutMs = 30_000)
            if (r.code == 401) throw AuthException("Google signed Google Books out: sign in again")
        }
        if (r.code == 403 && r.body.contains("accessNotConfigured", true)) throw ServiceException("The Books API isn't turned on in Readync's Google Cloud project")
        if ((r.code == 429 || r.code == 403) && (r.body.contains("per day", true) || r.body.contains("dailyLimitExceeded", true)))
            throw io.github.prithirajn.readync.net.BusyException("Google's daily limit for Readync is used up; will retry after it resets", secondsToReset())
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
        if (local) return emptyList()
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

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> = if (local) emptyList() else volumes("isbn:" + isbn.filter { it.isDigit() || it == 'X' })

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
        return RemoteState(shelf, null)
    }

    /** Google gives no place any more, so there's nothing to look up. */
    override fun peekPercent(session: Session, link: Link): Int? = null

    // ---- pages in Play Books ("GBS.PA9") ----

    /** The page in a Play Books position ("GBS.PA9", "GBS.PA9.w.1.0.0"; front matter "GBS.PR3" is page 0), or null. */
    internal fun pageOf(pos: String?): Int? {
        val m = Regex("""GBS\.P([A-Z])(\d+)""").find(pos ?: return null) ?: return pos.trim().toIntOrNull()
        return if (m.groupValues[1] == "A") m.groupValues[2].toIntOrNull() else 0
    }

    /**
     * Google switched reading positions off for apps (26 Dec: always "501 Not Implemented"), so they
     * aren't asked for or sent any more: 429 of the 2,120 requests in December were these, all refused.
     */
    override fun position(session: Session, link: Link): RemotePosition? = null
    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) = Unit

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

    private const val ASKED = "googlebooks_asked"
    private const val HIGHLIGHTS_EVERY = 6 * 3_600_000L
    private const val LIBRARY_EVERY = 3 * 3_600_000L
    private fun asked() = io.github.prithirajn.readync.source.BookCopies.appContext?.getSharedPreferences(ASKED, android.content.Context.MODE_PRIVATE)

    /**
     * The highlights and notes you made on this book in Google Play Books (deleted ones left out).
     * A book is asked about every six hours at most: every sync used to ask for each of them.
     */
    override fun highlights(session: Session, link: Link): List<Clipping> {
        val vol = link.externalId ?: return emptyList()
        if (local || vol.startsWith(SEEN)) return emptyList()
        val now = System.currentTimeMillis()
        if (now - (asked()?.getLong("hl.$vol", 0L) ?: 0L) in 0 until HIGHLIGHTS_EVERY) return emptyList()
        val out = ArrayList<Clipping>()
        var page: String? = null
        var rounds = 0
        do {
            // Every layer of yours (Play Books keeps highlights and notes on its "notes" layer); "notes"
            // named only if Google asks for a layer.
            val q = "/mylibrary/annotations?volumeId=${Http.enc(vol)}&maxResults=40" + (page?.let { "&pageToken=${Http.enc(it)}" } ?: "")
            var r = call("GET", q)
            if (r.code == 400) r = call("GET", "$q&layerId=notes")
            if (!r.ok) return out
            val o = jsonOrNull(r.body) ?: return out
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
        asked()?.edit()?.putLong("hl.$vol", now)?.apply()
        return out
    }

    // ---- Books you read only in Play Books ----

    override val readsLibrary = true
    override val highlightsForOwnBooks = !local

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
            // Said, not taken for an empty shelf ("0 books").
            if (!r.ok) throw ServiceException("Google Books answered HTTP ${r.code}")
            val items = jsonOrNull(r.body)?.optJSONArray("items").objs()
            out += items
            if (items.size < 40) break
            start += 40
        }
        return out
    }

    private const val SEEN = "seen:"

    /** What the Play Books app showed, as a library to put on shelves. */
    private fun seenLibrary(): List<PlayBook> {
        val ctx = io.github.prithirajn.readync.source.BookCopies.appContext ?: return emptyList()
        return PlayBooksSeen.all(ctx).sortedByDescending { it.at }.map { s ->
            PlayBook(
                id = seenId(s.title), title = s.title, author = s.author, coverUrl = null, isbn = null,
                sample = false, googleShelf = null, pageCount = null, updatedAt = s.at,
            )
        }
    }

    internal fun seenId(title: String) = SEEN + io.github.prithirajn.readync.sync.Matcher.bookKey(title)

    /** The last library read, so a sync within three hours doesn't ask Google again (what the screen reader saw is still new). */
    @Volatile private var libraryRead: Pair<Long, List<PlayBook>>? = null

    /** Every book in your Play Books library (and on Google's Reading now / Have read / To read shelves). */
    fun playLibrary(fresh: Boolean = true): List<PlayBook> {
        if (local) return seenLibrary()
        val now = System.currentTimeMillis()
        if (!fresh) (libraryRead ?: keptLibrary())?.takeIf { now - it.first in 0 until LIBRARY_EVERY }?.let { return it.second }
        return readLibrary().also { l ->
            libraryRead = now to l
            asked()?.edit()?.putLong("library.at", now)?.putString("library", encode(l))?.apply()
        }
    }

    private fun keptLibrary(): Pair<Long, List<PlayBook>>? {
        val p = asked() ?: return null
        val text = p.getString("library", null) ?: return null
        return runCatching { p.getLong("library.at", 0L) to decode(text) }.getOrNull()?.also { libraryRead = it }
    }

    internal fun encode(l: List<PlayBook>): String = org.json.JSONArray().also { a ->
        for (b in l) a.put(
            JSONObject().put("id", b.id).put("t", b.title).put("a", b.author).put("c", b.coverUrl).put("i", b.isbn).put("s", b.sample)
                .put("g", b.googleShelf?.name).put("p", b.pageCount).put("u", b.updatedAt).put("up", b.uploaded),
        )
    }.toString()

    internal fun decode(text: String): List<PlayBook> = org.json.JSONArray(text).objs().map { o ->
        PlayBook(
            id = o.getString("id"), title = o.getString("t"), author = o.textOf("a"), coverUrl = o.textOf("c"), isbn = o.textOf("i"),
            sample = o.optBoolean("s"), googleShelf = o.textOf("g")?.let { ReadStatus.valueOf(it) }, pageCount = o.optInt("p").takeIf { it > 0 },
            updatedAt = o.optLong("u"), uploaded = o.optBoolean("up"),
        )
    }

    private fun readLibrary(): List<PlayBook> {
        val on = HashMap<String, ReadStatus>()
        // Each shelf once (Reading now and Have read used to be read twice).
        val shelf = listOf(2, 3, 4).associateWith { shelfItems(it) }
        for ((n, items) in shelf) for (v in items) v.textOf("id")?.let { on[it] = shelfOf.getValue(n) }
        val seen = HashSet<String>()
        val out = ArrayList<PlayBook>()
        val all = shelfItems(7) + shelf.getValue(3) + shelf.getValue(4)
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
    fun highlightCount(vol: String): Int = if (local) 0 else runCatching {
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
        // Books that came in before under Google's own ids keep them, so none is taken for a second copy.
        val known = if (local) knownIds(ctx) else emptyList()
        for (b in playLibrary(fresh = false)) {
            if (b.sample) continue
            val seen = ctx?.let { PlayBooksSeen.find(it, b.title, b.author) }
            val status = seen?.let { PlayBooksSeen.status(it) } ?: picks[b.id] ?: b.googleShelf?.takeIf { it != ReadStatus.TO_READ } ?: continue
            if (status == ReadStatus.TO_READ) continue
            val pct = seen?.percent?.takeIf { status == ReadStatus.READING }
            val at = seen?.at?.takeIf { it > 0 } ?: b.updatedAt
            out += LibraryBook(
                id = if (local) idFor(b, known) else b.id, title = b.title,
                // Read off a screen without its author (Play Books' Home): the one the Library has stays.
                author = b.author ?: known.firstOrNull { it.id == idFor(b, known) }?.author, coverUrl = b.coverUrl,
                status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else pct?.let { it / 100.0 },
                updatedAt = at, keys = setOfNotNull("gbooks:${b.id}".takeIf { !local }, b.isbn?.let { "isbn:$it" }),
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
                id = seenId(s.title), title = s.title, author = s.author, coverUrl = null,
                status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else s.percent?.let { it / 100.0 },
                updatedAt = s.at, finishedAt = if (status == ReadStatus.FINISHED) s.at else null, mediaKind = "ebook",
            )
        }
        return out
    }

    /** A book already in the Library from Google Books: its id there, title and author. */
    internal data class Known(val id: String, val title: String, val author: String?)

    private fun knownIds(ctx: android.content.Context?): List<Known> =
        (ctx?.applicationContext as? io.github.prithirajn.readync.ReadyncApp)?.store?.snapshot?.books?.values.orEmpty()
            .filter { it.origin == id && it.title != null && it.document.startsWith("$id:") }
            .map { Known(it.document.removePrefix("$id:"), it.title!!, it.author) }

    internal fun idFor(b: PlayBook, known: List<Known>): String {
        if (known.any { it.id == b.id }) return b.id
        val m = io.github.prithirajn.readync.sync.Matcher
        val key = m.bookKey(b.title)
        return (known.firstOrNull { m.bookKey(it.title) == key } ?: known.firstOrNull { m.sameBook(it.title, it.author, b.title, b.author) && !m.differentVolumes(it.title, b.title) })?.id ?: b.id
    }
}
