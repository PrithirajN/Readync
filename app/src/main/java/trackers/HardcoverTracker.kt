package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.util.Markdown
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.net.ReviewTextNotTaken
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.long
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("update_user_book\\s*\\([^)]*object:\\s*\\{([^}]*)\\}")
private val RX_2 = Regex("""(?i)single\s+issue""")
private val RX_3 = Regex("""\d{4}-\d{2}-\d{2}""")
private val RX_4 = Regex("""(?i)\b(box(ed)? set|omnibus|collection|books? \d+\s*[-–]\s*\d+)\b""")
private val RX_5 = Regex("\\n\\s*\\n")
private val RX_6 = Regex("(?i)^(insert_book|create_book|createbook|book_create|insert_books_one|add_book|addbook)$")

/**
 * Hardcover's official GraphQL API with a personal API token. The write logic follows
 * crosspoint-sync's src/connectors/hardcover.ts (in production on sync.crosspointreader.com):
 * change the shelf only when it differs, never re-mark a Read book, update the open read
 * instead of adding another, and turn the percentage into a page of a real edition.
 * Search and shelves follow ShelfSync's hardcover/api.lua.
 */
object HardcoverTracker : Tracker {
    override val id = "hardcover"
    override val name = "Hardcover"

    /** hardcover.app/books/<slug>, the slug asked for once. */
    override fun bookPageUrl(session: Session, link: Link): String? {
        val id = link.externalId?.toIntOrNull() ?: return null
        val d = gql(session, "query (\$id: Int!) { books(where: { id: { _eq: \$id } }) { slug } }", JSONObject().put("id", id))
        val slug = d.arr("books")?.objects()?.firstOrNull()?.str("slug") ?: return null
        return "https://hardcover.app/books/$slug"
    }
    /**
     * Readync's own Hardcover OAuth client, for signing in with a code instead of pasting a key
     * (device authorization, as ShelfSync 1.5.0 does). Hardcover gives each app its own client id;
     * until Readync has one registered, this is empty and you paste a key as before.
     */
    const val OAUTH_CLIENT_ID = ""
    private const val OAUTH = "https://api.hardcover.app/oauth2"
    /** Only what Readync uses (see the change guard): the catalogue, your library and reviews, your journal. */
    private const val OAUTH_SCOPES = "read:me read:catalog read:library read:journal write:library write:reviews"

    override val signInKind = if (OAUTH_CLIENT_ID.isBlank()) SignInKind.TOKEN else SignInKind.DEVICE_CODE
    override val pairingHelp = "Open hardcover.app/link, sign in to Hardcover, and enter this code."

    private fun oauthForm(path: String, vararg fields: Pair<String, String>) = Http.request(
        "POST", "$OAUTH/$path",
        mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
        fields.joinToString("&") { (k, v) -> Http.enc(k) + "=" + Http.enc(v) },
    )

    override fun beginDeviceLink(): DeviceLink {
        val r = oauthForm("device", "client_id" to OAUTH_CLIENT_ID, "scope" to OAUTH_SCOPES)
        val o = jsonOrNull(r.body)
        val code = o?.str("device_code") ?: throw ServiceException("Hardcover didn't start the sign-in" + (o?.str("error_description")?.let { ": $it" } ?: " (HTTP ${r.code})"))
        return DeviceLink(
            deviceCode = code,
            userCode = o.str("user_code") ?: throw ServiceException("Hardcover gave no code"),
            verificationUri = o.str("verification_uri_complete") ?: o.str("verification_uri") ?: "https://hardcover.app/link",
            intervalSeconds = o.int("interval") ?: 5,
            expiresInSeconds = o.int("expires_in") ?: 600,
        )
    }

    override fun pollDeviceLink(deviceCode: String): DevicePoll {
        val r = oauthForm("token", "grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to deviceCode, "client_id" to OAUTH_CLIENT_ID)
        val o = jsonOrNull(r.body) ?: JSONObject()
        val access = o.str("access_token")
        if (r.ok && access != null) {
            val data = gql(access, "query { me { id username } }", JSONObject())
            val me = me(data) ?: return DevicePoll.Failed("Hardcover didn't say who you are")
            val session = Session(null)
            session.put("token", access)
            o.str("refresh_token")?.let { session.put("refresh", it) }
            session.put("expires", System.currentTimeMillis() / 1000 + (o.optLong("expires_in", 3600)))
            session.put("userId", me.idString("id"))
            return DevicePoll.Linked(SignInResult(session.encode(), me.str("username") ?: "Hardcover"))
        }
        return when (o.str("error")) {
            "authorization_pending", "slow_down" -> DevicePoll.Pending
            "access_denied" -> DevicePoll.Failed("You said no on Hardcover")
            "expired_token" -> DevicePoll.Failed("The code ran out; start again")
            else -> DevicePoll.Failed(o.str("error_description") ?: "Hardcover didn't finish the sign-in (HTTP ${r.code})")
        }
    }

    /** The session's token, renewed first when it's an OAuth one about to run out. */
    private fun accessToken(session: Session): String =
        Renewals.run(id, session, "refresh", listOf("token", "refresh", "expires")) { accessTokenNow(session) }

    private fun accessTokenNow(session: Session): String {
        val token = session.data.str("token") ?: throw AuthException("Sign in to Hardcover again")
        val refresh = session.data.str("refresh") ?: return token
        if (session.data.optLong("expires", 0) - 60 > System.currentTimeMillis() / 1000) return token
        val r = oauthForm("token", "grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to OAUTH_CLIENT_ID)
        val o = jsonOrNull(r.body)
        val access = o?.str("access_token")
        if (access == null) {
            if (r.code in 400..401) throw AuthException("Hardcover's sign-in ran out; sign in again")
            throw io.github.prithirajn.readync.net.BusyException("Hardcover's sign-in couldn't be renewed (HTTP ${r.code}); will try again")
        }
        session.put("token", access)
        o.str("refresh_token")?.let { session.put("refresh", it) }
        session.put("expires", System.currentTimeMillis() / 1000 + o.optLong("expires_in", 3600))
        return access
    }
    override val privacy = PrivacySupport.PER_UPDATE_FLAG
    override val readsProgress = true
    override val statuses = ReadStatus.entries.toSet()
    // Hardcover's keys carry scopes (keys made since August 2026). This opens its new-key form with
    // what Readync uses already ticked, "write:reviews" included, so written reviews go too.
    override val tokenHelp = "Make a key on Hardcover (the page opens with only what Readync needs ticked: reading the catalogue, your library, journal and profile, and writing your library and reviews), then paste it here."
    override val tokenUrl = "https://hardcover.app/account/api/keys/new?scope=read%3Acatalog%20read%3Ajournal%20read%3Alibrary%20read%3Ame%20write%3Alibrary%20write%3Areviews"
    override val tokenPlaceholder = "Bearer eyJ…"
    override val tokenNote = "The token is stored encrypted on this phone. You can revoke it on hardcover.app any time."
    override val privacyNote =
        "Books the app adds to your shelves, and highlights, are Private with Only me or Public with Everyone. " +
            "Books already on your shelves keep their privacy."
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Added as quotes in the book's reading journal, with the same privacy as above."

    /** The API (changed only by tests, to a stand-in server). */
    internal var API = "https://api.hardcover.app/v1/graphql"
    private const val PRIVATE = 3
    private const val PUBLIC = 1

    private val statusIds = mapOf(
        ReadStatus.TO_READ to 1, ReadStatus.READING to 2, ReadStatus.FINISHED to 3,
        ReadStatus.PAUSED to 4, ReadStatus.DNF to 5,
    )
    private val statusById = statusIds.entries.associate { (k, v) -> v to k }

    private fun gql(session: Session, query: String, variables: JSONObject = JSONObject()): JSONObject =
        gql(accessToken(session), query, variables)

    /**
     * Your Hardcover key may allow far more than Readync needs (all scopes, say). So every change
     * Readync sends is checked here first, and anything outside this list is never sent, whatever
     * the key allows: your shelf entry (status, rating, review), its reads (progress and dates),
     * and the journal quotes Readync itself posts. Nothing is deleted except a quote Readync posted
     * and you removed; your lists, goals, follows, other reads and everything else are left alone.
     */
    private val ALLOWED_CHANGES = setOf(
        "insert_user_book", "update_user_book",
        "insert_user_book_read", "update_user_book_read",
        "insert_reading_journal", "update_reading_journal", "delete_reading_journal",
    )
    /** What a shelf entry may have changed: its shelf, your stars, your review. */
    private val ALLOWED_BOOK_FIELDS = setOf("status_id", "rating", "review_slate")

    /** Set only while you add a book to Hardcover's catalogue yourself (its one extra change). */
    private val addingBook = ThreadLocal<String?>()

    /** The top-level fields a mutation asks for (its changes), in order. */
    internal fun changesIn(query: String): List<String> {
        val start = query.indexOf('{').takeIf { it >= 0 } ?: return emptyList()
        val out = ArrayList<String>()
        var depth = 0; var paren = 0; var i = start
        while (i < query.length) {
            val ch = query[i]
            when {
                ch == '{' -> depth++
                ch == '}' -> depth--
                ch == '(' -> paren++
                ch == ')' -> paren--
                depth == 1 && paren == 0 && (ch.isLetter() || ch == '_') -> {
                    val m = Regex("[A-Za-z_][A-Za-z0-9_]*").find(query, i)!!
                    out += m.value; i = m.range.last
                }
            }
            i++
        }
        return out
    }

    private fun guard(query: String) {
        if (!query.trimStart().startsWith("mutation")) return
        for (c in changesIn(query)) {
            val ok = c in ALLOWED_CHANGES || (c == addingBook.get())
            if (!ok) throw ServiceException("Readync doesn't make that change on Hardcover ($c)")
        }
        // A shelf entry: only its shelf, stars and review.
        RX_1.findAll(query).forEach { m ->
            val keys = Regex("([a-z_]+)\\s*:").findAll(m.groupValues[1]).map { it.groupValues[1] }.toSet()
            val extra = keys - ALLOWED_BOOK_FIELDS
            if (extra.isNotEmpty()) throw ServiceException("Readync doesn't change ${extra.joinToString()} on Hardcover")
        }
    }

    private fun gql(token: String, query: String, variables: JSONObject): JSONObject {
        guard(query)
        val bearer = if (token.startsWith("Bearer ")) token else "Bearer $token"
        // An insert (a journal entry, a read) isn't sent again after a gateway error: it may have been
        // saved before the error, and would show twice. Reads and in-place updates are.
        val adds = query.trimStart().startsWith("mutation") && changesIn(query).any { it.startsWith("insert_") }
        val send = {
            Http.request(
                "POST", API,
                mapOf(
                    "Authorization" to bearer,
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                    "User-Agent" to "TrackerSync (Android; github.com/PrithirajN)",
                ),
                JSONObject().put("query", query).put("variables", variables).toString(),
            )
        }
        val r = Http.retryGateway(adds, send)
        if (r.code == 401) throw AuthException("Hardcover rejected the API token; paste a new one")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("Hardcover is rate-limiting; will retry", io.github.prithirajn.readync.net.BusyException.retryAfter(r))
        if (r.code in 500..599) throw io.github.prithirajn.readync.net.BusyException("Hardcover is having trouble (HTTP ${r.code}); will retry")
        val o = runCatching { JSONObject(r.body) }.getOrNull()
            ?: throw ServiceException("Hardcover answered HTTP ${r.code}")
        val errors = o.arr("errors")?.objects() ?: emptyList()
        if (errors.isNotEmpty()) {
            val msg = errors.first().str("message") ?: "Hardcover error"
            val lower = msg.lowercase()
            if ("jwt" in lower || "token" in lower || "unauthorized" in lower || "invalid_grant" in lower) {
                throw AuthException("Hardcover rejected the API token; paste a new one")
            }
            throw ServiceException("Hardcover: $msg")
        }
        // No data: what Hardcover said instead (an "error" or "message"), so the log says why.
        val why = (o.str("error") ?: o.str("message") ?: o.obj("error")?.str("message"))?.take(200)
        if (r.code == 403 && why?.lowercase()?.let { "token" in it || "expired" in it || "jwt" in it } == true) throw AuthException("Hardcover rejected the API token; paste a new one")
        return o.obj("data") ?: throw ServiceException("Hardcover sent no data (HTTP ${r.code}" + (why?.let { ": $it" } ?: "") + ")")
    }

    private fun me(data: JSONObject): JSONObject? = data.arr("me")?.optJSONObject(0) ?: data.obj("me")

    override fun signInWithToken(token: String): SignInResult {
        val clean = token.trim().removePrefix("Bearer ").trim()
        if (clean.isEmpty()) throw AuthException("Paste your Hardcover API token")
        val data = gql(clean, "query { me { id username account_privacy_setting_id } }", JSONObject())
        val me = me(data) ?: throw AuthException("Hardcover didn't recognise this token")
        val username = me.str("username") ?: throw AuthException("Hardcover didn't recognise this token")
        val session = Session(null)
        session.put("token", clean)
        session.put("userId", me.idString("id"))
        return SignInResult(session.encode(), username)
    }

    private fun authorOf(book: JSONObject): String? {
        val contributions = book.arr("contributions")?.objects() ?: return null
        // The writer, not a translator, illustrator, editor or narrator listed alongside.
        val roles = Regex("(?i)translat|illustrat|editor|narrat|introduc|foreword|afterword|cover|contributor")
        fun role(c: JSONObject) = c.optString("contribution").takeIf { !c.isNull("contribution") }?.trim().orEmpty()
        val main = contributions.firstOrNull { role(it).isEmpty() || role(it).equals("Author", true) }
            ?: contributions.firstOrNull { !roles.containsMatchIn(role(it)) }
            ?: contributions.firstOrNull()
        return main?.obj("author")?.str("name")
    }

    private const val BASIC_FIELDS = "id title pages users_read_count cached_image contributions { contribution author { name } }"
    private const val RICH_FIELDS = "$BASIC_FIELDS users_count rating ratings_count reviews_count release_year"

    private fun booksQuery(fields: String) =
        "query (\$ids: [Int!]) { books(where: { id: { _in: \$ids } }) { $fields } }"

    private fun toRemote(b: JSONObject): RemoteBook? {
        val id = b.idString("id") ?: return null
        return RemoteBook(
            id = id,
            title = b.str("title") ?: "Untitled",
            author = authorOf(b),
            coverUrl = b.obj("cached_image")?.str("url"),
            pages = b.int("pages"),
            popularity = b.int("users_read_count"),
            rating = b.firstNumber("rating")?.takeIf { it > 0.0 && it <= 5.0 },
            ratingsCount = b.firstNumber("ratings_count")?.toInt(),
            reviewsCount = b.firstNumber("reviews_count")?.toInt(),
            readers = b.firstNumber("users_count", "users_read_count")?.toInt(),
            year = b.firstNumber("release_year")?.toInt(),
        )
    }

    /**
     * Hardcover's details for a book (description, pages, cover), for books with none here: the
     * book this one is matched to on Hardcover, else a clear match from its search.
     */
    fun details(session: Session, link: Link?, title: String, author: String?): io.github.prithirajn.readync.source.BookDetails? {
        val id = link?.externalId?.toLongOrNull() ?: run {
            val plain = io.github.prithirajn.readync.sync.Matcher.plainTitle(title)
            val hits = runCatching { search(session, plain, author) }.getOrNull().orEmpty()
            val d = io.github.prithirajn.readync.sync.Matcher.decide(plain, author, hits)
            (d.best?.takeIf { d.accepted } ?: hits.firstOrNull { io.github.prithirajn.readync.sync.Matcher.sameBook(title, author, it.title, it.author) })
                ?.id?.toLongOrNull()
        } ?: return null
        val data = gql(
            session,
            """query (${"$"}id: Int!) { books_by_pk(id: ${"$"}id) { id title description pages cached_image contributions { contribution author { name } } } }""",
            JSONObject().put("id", id),
        )
        val b = data.obj("books_by_pk") ?: return null
        return io.github.prithirajn.readync.source.BookDetails(
            title = b.str("title") ?: title,
            authors = listOfNotNull(authorOf(b)),
            pages = b.int("pages"),
            description = b.str("description")?.trim()?.takeIf { it.isNotEmpty() },
            coverUrl = b.obj("cached_image")?.str("url"),
            source = "Hardcover",
        )
    }

    /**
     * What readers say about a book on Hardcover: series, rating, year, and the moods, genres and
     * content warnings tagged most. The book matched there, else a clear match from its search.
     */
    fun facts(session: Session, link: Link?, title: String, author: String?, now: Long = System.currentTimeMillis() / 1000): io.github.prithirajn.readync.data.BookFacts? {
        val id = link?.externalId?.toLongOrNull() ?: run {
            val plain = io.github.prithirajn.readync.sync.Matcher.plainTitle(title)
            val hits = runCatching { search(session, plain, author) }.getOrNull().orEmpty()
            val d = io.github.prithirajn.readync.sync.Matcher.decide(plain, author, hits)
            (d.best?.takeIf { d.accepted } ?: hits.firstOrNull { io.github.prithirajn.readync.sync.Matcher.sameBook(title, author, it.title, it.author) })
                ?.id?.toLongOrNull()
        } ?: return null
        val vars = JSONObject().put("id", id)
        // Series first; if Hardcover ever rejects that part, the rest still comes through.
        val data = runCatching {
            gql(session, """query (${"$"}id: Int!) { books_by_pk(id: ${"$"}id) { rating ratings_count release_year cached_tags book_series(limit: 3) { position series { name } } } }""", vars)
        }.getOrElse {
            gql(session, """query (${"$"}id: Int!) { books_by_pk(id: ${"$"}id) { rating ratings_count release_year cached_tags } }""", vars)
        }
        val b = data.obj("books_by_pk") ?: return null
        return parseFacts(b, now)
    }

    /**
     * A comic's collected volumes as Hardcover numbers them in the series, with which issues each
     * collects (from its description), or null when Hardcover has no such series.
     */
    /**
     * All numbered books in a Hardcover series, in reading order, with their rating, year, release
     * date, page count, cover, description and tags — for finding the next unread book or upcoming
     * sequel on the SFF Radar.
     */
    fun seriesEntries(session: Session, seriesName: String, now: Long = System.currentTimeMillis() / 1000): List<io.github.prithirajn.readync.data.SffFeedItem> {
        val q = seriesName.trim()
        if (q.isEmpty()) return emptyList()
        val ids = runCatching {
            gql(session, """query (${"$"}q: String!) { search(query: ${"$"}q, per_page: 5, page: 1, query_type: "Series") { ids } }""", JSONObject().put("q", q))
                .obj("search")?.arr("ids")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).toLongOrNull() } }.orEmpty()
        }.getOrDefault(emptyList())
        val fields = """id name book_series(where: {position: {_is_null: false}}, order_by: {position: asc}, limit: 40) {
            position book { id title slug description pages release_year release_date rating ratings_count users_read_count cached_image cached_tags contributions { contribution author { name } } }
        }"""
        val seriesList = ArrayList<JSONObject>()
        if (ids.isNotEmpty()) {
            runCatching {
                gql(session, """query (${"$"}ids: [Int!]) { series(where: {id: {_in: ${"$"}ids}}) { $fields } }""", JSONObject().put("ids", JSONArray(ids)))
                    .arr("series")?.objects()?.let { seriesList.addAll(it) }
            }
        }
        if (seriesList.isEmpty()) {
            runCatching {
                gql(session, """query (${"$"}n: String!) { series(where: {name: {_eq: ${"$"}n}}, limit: 3) { $fields } }""", JSONObject().put("n", q))
                    .arr("series")?.objects()?.let { seriesList.addAll(it) }
            }
        }
        val want = io.github.prithirajn.readync.sync.Matcher.baseTitle(q)
        val best = seriesList.firstOrNull { io.github.prithirajn.readync.sync.Matcher.baseTitle(it.str("name").orEmpty()) == want }
            ?: seriesList.firstOrNull() ?: return emptyList()
        val sName = best.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: q
        return best.arr("book_series")?.objects().orEmpty().mapNotNull { bs ->
            val posRaw = bs.opt("position")?.toString()?.toDoubleOrNull() ?: return@mapNotNull null
            val posStr = if (posRaw == Math.floor(posRaw)) posRaw.toLong().toString() else posRaw.toString()
            val b = bs.obj("book") ?: return@mapNotNull null
            val id = b.idString("id") ?: return@mapNotNull null
            val title = b.str("title") ?: return@mapNotNull null
            val facts = parseFacts(b, now)
            val slug = b.str("slug")
            io.github.prithirajn.readync.data.SffFeedItem(
                id = "hc-series-$id",
                category = "SERIES_HORIZON",
                source = "Hardcover",
                title = title,
                subtitle = "$sName · Book $posStr",
                summary = b.str("description")?.let { io.github.prithirajn.readync.util.Html.text(it) }?.take(360),
                url = slug?.let { "https://hardcover.app/books/$it" } ?: "https://hardcover.app",
                coverUrl = b.obj("cached_image")?.str("url"),
                author = authorOf(b),
                series = sName,
                seriesNumber = posStr,
                rating = facts.rating,
                ratingsCount = facts.ratingsCount,
                pages = b.int("pages"),
                year = facts.year,
                releaseDate = b.str("release_date"),
                tags = (facts.genres + facts.moods).distinct().take(6),
                externalId = id,
                publishedAt = now,
            )
        }
    }

    /**
     * Searches Hardcover for books matching [query] (a subgenre, trope, mood or author) with full
     * SFF facts (series, tags, release date, description and rating).
     */
    fun discoverBooks(session: Session, query: String, limit: Int = 10, now: Long = System.currentTimeMillis() / 1000): List<io.github.prithirajn.readync.data.SffFeedItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val found = runCatching {
            gql(session, """query (${"$"}q: String!, ${"$"}n: Int!) { search(query: ${"$"}q, per_page: ${"$"}n, page: 1, query_type: "Book") { ids } }""", JSONObject().put("q", q).put("n", limit))
        }.getOrNull() ?: return emptyList()
        val idsJson = found.obj("search")?.arr("ids") ?: return emptyList()
        val ids = (0 until idsJson.length()).mapNotNull { idsJson.opt(it)?.toString()?.toDoubleOrNull()?.toLong() }
        if (ids.isEmpty()) return emptyList()
        val fields = """id title slug description pages release_year release_date rating ratings_count users_read_count cached_image cached_tags book_series(limit: 2) { position series { name } } contributions { contribution author { name } }"""
        val data = runCatching {
            gql(session, booksQuery(fields), JSONObject().put("ids", JSONArray(ids)))
        }.getOrElse {
            runCatching { gql(session, booksQuery(RICH_FIELDS), JSONObject().put("ids", JSONArray(ids))) }.getOrNull() ?: return emptyList()
        }
        val order = ids.withIndex().associate { (i, v) -> v.toString() to i }
        return data.arr("books")?.objects().orEmpty().mapNotNull { b ->
            val id = b.idString("id") ?: return@mapNotNull null
            val title = b.str("title") ?: return@mapNotNull null
            val facts = parseFacts(b, now)
            val slug = b.str("slug")
            io.github.prithirajn.readync.data.SffFeedItem(
                id = "hc-book-$id",
                category = "DISCOVERY",
                source = "Hardcover",
                title = title,
                subtitle = facts.series?.let { s -> s + (facts.seriesNumber?.let { " · Book $it" } ?: "") } ?: authorOf(b),
                summary = b.str("description")?.let { io.github.prithirajn.readync.util.Html.text(it) }?.take(360),
                url = slug?.let { "https://hardcover.app/books/$it" } ?: "https://hardcover.app",
                coverUrl = b.obj("cached_image")?.str("url"),
                author = authorOf(b),
                series = facts.series,
                seriesNumber = facts.seriesNumber,
                rating = facts.rating,
                ratingsCount = facts.ratingsCount,
                pages = b.int("pages"),
                year = facts.year,
                releaseDate = b.str("release_date"),
                tags = (facts.genres + facts.moods).distinct().take(6),
                externalId = id,
                publishedAt = now,
            )
        }.sortedBy { order[it.externalId] ?: Int.MAX_VALUE }
    }

    /** One book of a series as Hardcover lists it. */
    data class SeriesBook(val position: Double, val id: String, val title: String, val releaseDate: Long?, val coverUrl: String?, val author: String?, val readers: Int = 0)

    /**
     * The numbered books of the series called [name] (found however it's capitalised), with their
     * release days, one per number (the main edition, not a box set or omnibus). Empty when
     * Hardcover hasn't the series.
     */
    fun seriesBooks(session: Session, name: String): List<SeriesBook> {
        val plain = io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(name)
        val want = io.github.prithirajn.readync.sync.Matcher.baseTitle(plain)
        val fields = """id name book_series(where: {position: {_is_null: false}}, order_by: {position: asc}, limit: 250) { position book { id title release_date cached_image users_count contributions(limit: 1) { author { name } } } }"""
        val candidates = LinkedHashMap<Long, JSONObject>()
        runCatching {
            val ids = gql(session, """query (${"$"}q: String!) { search(query: ${"$"}q, per_page: 8, page: 1, query_type: "Series") { ids } }""", JSONObject().put("q", plain))
                .obj("search")?.arr("ids")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).toLongOrNull() } }.orEmpty()
            if (ids.isNotEmpty()) gql(session, """query (${"$"}ids: [Int!]) { series(where: {id: {_in: ${"$"}ids}}) { $fields } }""", JSONObject().put("ids", JSONArray(ids)))
                .arr("series")?.objects()?.forEach { o -> candidates.putIfAbsent(o.optLong("id"), o) }
        }
        for (n in listOf(plain, plain.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }).distinct()) {
            runCatching {
                gql(session, """query (${"$"}n: String!) { series(where: {name: {_eq: ${"$"}n}}, limit: 5) { $fields } }""", JSONObject().put("n", n))
                    .arr("series")?.objects()?.forEach { o -> candidates.putIfAbsent(o.optLong("id"), o) }
            }
        }
        val best = candidates.values.filter { o ->
            io.github.prithirajn.readync.sync.Matcher.baseTitle(io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(o.str("name").orEmpty())) == want &&
                !RX_2.containsMatchIn(o.str("name").orEmpty())
        }.maxByOrNull { it.arr("book_series")?.length() ?: 0 } ?: return emptyList()
        return parseSeriesBooks(best)
    }

    /** A book by an author: its Hardcover id, title, release day, cover, and its series and number when it's in one. */
    data class AuthorBook(val id: String, val title: String, val releaseDate: Long?, val coverUrl: String?, val series: String?, val position: Double?, val readers: Int)

    /**
     * The books [name] wrote (not illustrated or translated) that come out on or after [fromDay]
     * ("2026-11-08"): the author's next books, in a series or not. One per title, the edition the
     * most readers have, so a book's translations and reprints don't come back as more news.
     */
    fun authorBooks(session: Session, name: String, fromDay: String): List<AuthorBook> {
        // Hardcover's documented "books by author" form (books → contributions → author), which stays
        // within its query-depth limit. The day is a plain literal, checked first.
        val day = fromDay.takeIf { RX_3.matches(it) } ?: return emptyList()
        val q = """query (${"$"}n: String!) { books(where: {contributions: {author: {name: {_eq: ${"$"}n}}, contribution: {_is_null: true}}, release_date: {_gte: "$day"}}, order_by: {release_date: asc}, limit: 40) { id title release_date cached_image users_count book_series(limit: 1) { position series { name } } } }"""
        val all = gql(session, q, JSONObject().put("n", name)).arr("books")?.objects().orEmpty()
            .mapNotNull { b ->
                val title = b.str("title") ?: return@mapNotNull null
                val released = b.str("release_date")?.let { d -> runCatching { java.time.LocalDate.parse(d.take(10)).atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond() }.getOrNull() }
                val cover = b.opt("cached_image")?.let { v -> if (v is JSONObject) v.str("url") else v.toString().takeIf { it.startsWith("http") } }
                val bs = b.arr("book_series")?.objects()?.firstOrNull()
                AuthorBook(b.optString("id"), title, released, cover, bs?.obj("series")?.str("name"), bs?.opt("position")?.toString()?.toDoubleOrNull(), b.optInt("users_count", 0))
            }
        return all.filter { !RX_4.containsMatchIn(it.title) }
            .filter { io.github.prithirajn.readync.sync.Matcher.latinShare(it.title) >= 0.8 }
            .groupBy { io.github.prithirajn.readync.sync.Matcher.baseTitle(it.title) }
            .map { (_, eds) -> eds.maxWith(compareBy<AuthorBook>({ it.readers }, { if (it.releaseDate != null) 1 else 0 })) }
            .sortedBy { it.releaseDate ?: Long.MAX_VALUE }
    }

    internal fun parseSeriesBooks(series: JSONObject): List<SeriesBook> {
        val all = series.arr("book_series")?.objects().orEmpty().mapNotNull { bs ->
            val pos = bs.opt("position")?.toString()?.toDoubleOrNull() ?: return@mapNotNull null
            val b = bs.obj("book") ?: return@mapNotNull null
            val title = b.str("title") ?: return@mapNotNull null
            val day = b.str("release_date")?.let { d -> runCatching { java.time.LocalDate.parse(d.take(10)).atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond() }.getOrNull() }
            val cover = b.opt("cached_image")?.let { c -> if (c is JSONObject) c.str("url") else c.toString().takeIf { it.startsWith("http") } }
            val author = b.arr("contributions")?.objects()?.firstOrNull()?.obj("author")?.str("name")
            SeriesBook(pos, b.optString("id"), title, day, cover, author, b.optInt("users_count", 0))
        }
        // One per number: skip box sets and omnibuses. Of a number's books (the original and its
        // translations), the one in the Latin alphabet that the most readers have, so an English
        // series doesn't come back with its Japanese or Russian edition.
        return all.filter { !RX_4.containsMatchIn(it.title) }
            .groupBy { it.position }.map { (_, eds) ->
                val latin = eds.filter { io.github.prithirajn.readync.sync.Matcher.latinShare(it.title) >= 0.8 }.ifEmpty { eds }
                latin.maxWithOrNull(compareBy<SeriesBook>({ it.readers }, { if (it.releaseDate != null) 1 else 0 })) ?: eds.first()
            }
            .sortedBy { it.position }
    }

    fun comicVolumes(session: Session, title: String, now: Long = System.currentTimeMillis() / 1000): io.github.prithirajn.readync.source.ComicCollections.Map? {
        val plain = io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(title)
        val want = io.github.prithirajn.readync.sync.Matcher.baseTitle(plain)
        val fields = """id name book_series(where: {position: {_is_null: false}}, order_by: {position: asc}, limit: 150) { position book { title description } }"""
        val candidates = LinkedHashMap<Long, JSONObject>()
        // Hardcover's own series search (finds it however you typed it), then the name as typed and in title case.
        runCatching {
            val ids = gql(session, """query (${"$"}q: String!) { search(query: ${"$"}q, per_page: 8, page: 1, query_type: "Series") { ids } }""", JSONObject().put("q", plain))
                .obj("search")?.arr("ids")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).toLongOrNull() } }.orEmpty()
            if (ids.isNotEmpty()) gql(session, """query (${"$"}ids: [Int!]) { series(where: {id: {_in: ${"$"}ids}}) { $fields } }""", JSONObject().put("ids", JSONArray(ids)))
                .arr("series")?.objects()?.forEach { o -> candidates.putIfAbsent(o.optLong("id"), o) }
        }
        val titleCase = plain.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        for (n in listOf(plain, titleCase).distinct()) {
            runCatching {
                gql(session, """query (${"$"}n: String!) { series(where: {name: {_eq: ${"$"}n}}, limit: 5) { $fields } }""", JSONObject().put("n", n))
                    .arr("series")?.objects()?.forEach { o -> candidates.putIfAbsent(o.optLong("id"), o) }
            }
        }
        // Only this series (not a spin-off), and not its run of single issues; the one with the most books first.
        val fitting = candidates.values.filter { o ->
            val name = o.str("name").orEmpty()
            !RX_2.containsMatchIn(name) &&
                io.github.prithirajn.readync.sync.Matcher.baseTitle(io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(name)) == want
        }.sortedByDescending { it.arr("book_series")?.length() ?: 0 }
        for (best in fitting) {
            val books = best.arr("book_series")?.objects().orEmpty().mapNotNull { bs ->
                val pos = bs.opt("position")?.toString()?.toDoubleOrNull() ?: return@mapNotNull null
                val b = bs.obj("book") ?: return@mapNotNull null
                Triple(pos, b.str("title"), b.str("description"))
            }
            io.github.prithirajn.readync.source.ComicCollections.fromSeriesBooks(best.str("name") ?: plain, books, "hardcover", now)?.let { return it }
        }
        return null
    }

    /** Reads a Hardcover book's rating, year, series and tags; tags readers rarely used are left out. */
    fun parseFacts(b: JSONObject, now: Long): io.github.prithirajn.readync.data.BookFacts {
        val tagsRaw = b.opt("cached_tags")
        val tags = when (tagsRaw) {
            is JSONObject -> tagsRaw
            is String -> runCatching { JSONObject(tagsRaw) }.getOrNull()
            else -> null
        }
        fun top(category: String, max: Int): List<String> {
            val arr = tags?.optJSONArray(category) ?: return emptyList()
            val all = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .mapNotNull { t -> t.optString("tag").trim().takeIf { it.isNotEmpty() }?.let { it to t.optInt("count", 0) } }
            val most = all.maxOfOrNull { it.second } ?: 0
            // A tag a handful of readers used against hundreds for the top one is noise.
            return all.filter { most < 10 || it.second * 10 >= most }
                .sortedByDescending { it.second }
                .map { it.first }
                .distinctBy { it.lowercase() }
                .take(max)
        }
        val series = b.optJSONArray("book_series")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optJSONObject("series")?.optString("name")?.isNotBlank() == true }
        }
        val pos = series?.opt("position")?.let { p ->
            when (p) {
                is Number -> p.toDouble().let { d -> if (d == Math.floor(d)) d.toLong().toString() else d.toString() }
                else -> p.toString().takeIf { it.isNotBlank() && it != "null" }
            }
        }
        return io.github.prithirajn.readync.data.BookFacts(
            series = series?.optJSONObject("series")?.optString("name")?.trim(),
            seriesNumber = pos,
            rating = b.optDouble("rating", Double.NaN).takeIf { !it.isNaN() && it > 0 },
            ratingsCount = b.optInt("ratings_count", 0).takeIf { it > 0 },
            year = b.optInt("release_year", 0).takeIf { it > 0 },
            moods = top("Mood", 6),
            genres = top("Genre", 6),
            warnings = top("Content Warning", 12),
            ratings = b.optDouble("rating", Double.NaN).takeIf { !it.isNaN() && it > 0 }?.let { mapOf("Hardcover" to it) } ?: emptyMap(),
            sources = listOf("Hardcover"),
            at = now,
        )
    }

    /** One edition's cover, with what it is ("Paperback · 2019 · 352 pages · Penguin"). */
    data class EditionCover(val url: String, val label: String)

    /**
     * The print pages of a book's hardcover edition, the one the most readers have (English first);
     * null when Hardcover lists no hardcover with a page count.
     */
    fun hardcoverPages(session: Session, bookId: String): Int? {
        val id = bookId.toLongOrNull() ?: return null
        val data = gql(
            session,
            """query (${"$"}id: Int!) { editions(where: { book_id: { _eq: ${"$"}id }, pages: { _gt: 0 }, edition_format: { _ilike: "%hardcover%" } },
                order_by: { users_count: desc_nulls_last }, limit: 20) { pages edition_format language { code2 } } }""",
            JSONObject().put("id", id),
        )
        val eds = data.arr("editions")?.objects().orEmpty()
            .filter { e -> e.str("edition_format").orEmpty().let { f -> f.contains("hardcover", true) && !f.contains("audio", true) } }
        val english = eds.filter { it.obj("language")?.str("code2").let { c -> c == null || c == "en" } }
        return (english.ifEmpty { eds }).firstNotNullOfOrNull { e -> e.int("pages")?.takeIf { it in 20..5000 } }
    }

    /**
     * The covers of a book's editions (hardcover, paperback, other countries', special editions),
     * the most-owned first. Empty when Hardcover has none, or doesn't answer.
     */
    fun editionCovers(session: Session, bookId: String): List<EditionCover> {
        val id = bookId.toLongOrNull() ?: return emptyList()
        fun query(fields: String) = gql(
            session,
            """query (${"$"}id: Int!) { editions(where: { book_id: { _eq: ${"$"}id }, cached_image: { _is_null: false } },
                order_by: { users_count: desc_nulls_last }, limit: 30) { $fields } }""",
            JSONObject().put("id", id),
        )
        val data = runCatching { query("id cached_image edition_format pages release_date publisher { name }") }
            .recoverCatching { query("id cached_image edition_format pages release_date") }.getOrNull() ?: return emptyList()
        return data.arr("editions")?.objects().orEmpty().mapNotNull { e ->
            val img = e.opt("cached_image")
            val url = (if (img is JSONObject) img.str("url") else img?.toString())?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val label = listOfNotNull(
                e.str("edition_format"), e.str("release_date")?.take(4), e.int("pages")?.let { "$it pages" }, e.obj("publisher")?.str("name"),
            ).joinToString(" · ")
            EditionCover(url, label)
        }.distinctBy { it.url }
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        // A subtitle after ":" hurts Hardcover's search, as ShelfSync found.
        val q = listOfNotNull(title.substringBefore(":").trim(), author).joinToString(" ").trim()
        if (q.isEmpty()) return emptyList()
        val found = gql(
            session,
            """query (${"$"}q: String!) { search(query: ${"$"}q, per_page: 25, page: 1, query_type: "Book") { ids } }""",
            JSONObject().put("q", q),
        )
        val idsJson = found.obj("search")?.arr("ids") ?: return emptyList()
        val ids = (0 until idsJson.length()).mapNotNull { idsJson.opt(it)?.toString()?.toDoubleOrNull()?.toLong() }
        if (ids.isEmpty()) return emptyList()
        val vars = JSONObject().put("ids", JSONArray(ids))
        // Ratings, reviews and year help pick by hand. If Hardcover ever rejects one of those
        // fields, search still works with the basic set.
        val data = try {
            gql(session, booksQuery(RICH_FIELDS), vars)
        } catch (e: ServiceException) {
            gql(session, booksQuery(BASIC_FIELDS), vars)
        }
        val books = data.arr("books")?.objects()?.mapNotNull(::toRemote) ?: emptyList()
        // Keep Hardcover's relevance order.
        val order = ids.withIndex().associate { (i, v) -> v.toString() to i }
        return books.sortedBy { order[it.id] ?: Int.MAX_VALUE }
    }

    /**
     * Every book on your Hardcover shelves, with its status, rating, review and latest read
     * (start and finish days, pages), for bringing your history in. Read only: nothing changes there.
     */
    fun history(session: Session): List<LibraryBook> {
        val full = """query (${"$"}o: Int!) { me { user_books(order_by: { id: asc }, limit: 200, offset: ${"$"}o) {
              id status_id rating review_raw updated_at
              book { id title pages cached_image contributions { contribution author { name } } }
              user_book_reads(order_by: { id: desc }, limit: 1) { started_at finished_at progress_pages edition { pages } }
            } } }"""
        // The same without the fields most likely to be renamed, if Hardcover refuses the full one.
        val plain = """query (${"$"}o: Int!) { me { user_books(order_by: { id: asc }, limit: 200, offset: ${"$"}o) {
              id status_id rating
              book { id title pages contributions { contribution author { name } } }
              user_book_reads(order_by: { id: desc }, limit: 1) { started_at finished_at progress_pages }
            } } }"""
        fun dayOf(d: String?): Long? = d?.takeIf { it.length >= 10 }?.let {
            runCatching { java.time.LocalDate.parse(it.take(10)).atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond() }.getOrNull()
        }
        val out = ArrayList<LibraryBook>()
        var query = full
        var offset = 0
        while (offset < 10_000) {
            val data = try {
                gql(session, query, JSONObject().put("o", offset))
            } catch (e: ServiceException) {
                if (query === full && offset == 0) { query = plain; continue } else throw e
            }
            val rows = me(data)?.arr("user_books")?.objects() ?: emptyList()
            for (ub in rows) {
                val b = ub.obj("book") ?: continue
                val title = b.str("title") ?: continue
                val read = ub.arr("user_book_reads")?.optJSONObject(0)
                val pages = read?.obj("edition")?.int("pages") ?: b.int("pages")
                val status = ub.int("status_id")?.let { statusById[it] }
                val progress = read?.int("progress_pages")
                out += LibraryBook(
                    id = b.idString("id") ?: continue,
                    title = title,
                    author = authorOf(b),
                    coverUrl = b.obj("cached_image")?.str("url"),
                    status = status,
                    fraction = when {
                        status == ReadStatus.FINISHED -> 1.0
                        progress != null && (pages ?: 0) > 0 -> (progress.toDouble() / pages!!).coerceIn(0.0, 1.0)
                        else -> null
                    },
                    updatedAt = dayOf(ub.str("updated_at")) ?: 0L,
                    keys = setOfNotNull(b.idString("id")?.let { "book:$it" }),
                    finishedAt = dayOf(read?.str("finished_at")),
                    startedAt = dayOf(read?.str("started_at")),
                    rating = ub.optDouble("rating", 0.0).takeIf { it > 0.0 && it <= 5.0 },
                    pageCount = pages?.takeIf { it > 0 },
                    review = ub.str("review_raw")?.takeIf { it.isNotBlank() },
                )
            }
            if (rows.size < 200) break
            offset += 200
        }
        // Your reading journal: quotes become highlights, dated progress updates become reading days.
        val journal = runCatching { journal(session) }.getOrDefault(emptyMap())
        if (journal.isEmpty()) return out
        return out.map { lb ->
            val j = journal[lb.id] ?: return@map lb
            lb.copy(quotes = j.first, days = j.second)
        }
    }

    /**
     * Your reading journal on Hardcover, per book id: its quotes (as highlights) and its progress
     * updates, as what you'd reached by the end of each day and the pages read since the day
     * before. Empty when Hardcover doesn't share it with this token.
     */
    internal fun journal(session: Session): Map<String, Pair<List<io.github.prithirajn.readync.data.ImportedQuote>, Map<String, io.github.prithirajn.readync.data.ReadDay>>> {
        val fields = "id event entry book_id action_at created_at metadata"
        val events = """["quote", "progress_updated"]"""
        val viaMe = """query (${"$"}o: Int!) { me { reading_journals(order_by: { id: asc }, limit: 200, offset: ${"$"}o, where: { event: { _in: $events } }) { $fields } } }"""
        val viaUser = """query (${"$"}o: Int!, ${"$"}u: Int!) { reading_journals(order_by: { id: asc }, limit: 200, offset: ${"$"}o, where: { user_id: { _eq: ${"$"}u }, event: { _in: $events } }) { $fields } }"""
        val rows = ArrayList<JSONObject>()
        var userId: Int? = null
        var useMe = true
        var offset = 0
        while (offset < 20_000) {
            val page = try {
                if (useMe) me(gql(session, viaMe, JSONObject().put("o", offset)))?.arr("reading_journals")?.objects()
                else gql(session, viaUser, JSONObject().put("o", offset).put("u", userId)).arr("reading_journals")?.objects()
            } catch (e: ServiceException) {
                if (!useMe || offset > 0) break
                // Not reachable from "me": by your user id instead.
                userId = runCatching { me(gql(session, "query { me { id } }"))?.int("id") }.getOrNull() ?: break
                useMe = false
                continue
            } ?: break
            rows += page
            if (page.size < 200) break
            offset += 200
        }
        val zone = java.time.ZoneId.systemDefault()
        fun timeOf(o: JSONObject): Long? = (o.str("action_at") ?: o.str("created_at"))?.let { t ->
            runCatching { java.time.OffsetDateTime.parse(t).toEpochSecond() }.getOrNull()
                ?: runCatching { java.time.LocalDateTime.parse(t.removeSuffix("Z")).toEpochSecond(java.time.ZoneOffset.UTC) }.getOrNull()
                ?: runCatching { java.time.LocalDate.parse(t.take(10)).atTime(12, 0).atZone(zone).toEpochSecond() }.getOrNull()
        }
        fun meta(o: JSONObject): JSONObject? = when (val m = o.opt("metadata")) {
            is JSONObject -> m
            is String -> runCatching { JSONObject(m) }.getOrNull()
            else -> null
        }
        val out = HashMap<String, Pair<MutableList<io.github.prithirajn.readync.data.ImportedQuote>, java.util.TreeMap<String, Pair<Int?, Double?>>>>()
        for (r in rows) {
            val book = r.idString("book_id") ?: continue
            val at = timeOf(r)
            val m = meta(r)
            val slot = out.getOrPut(book) { mutableListOf<io.github.prithirajn.readync.data.ImportedQuote>() to java.util.TreeMap() }
            when (r.str("event")) {
                "quote" -> {
                    val text = r.str("entry")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    slot.first += io.github.prithirajn.readync.data.ImportedQuote(
                        text = text,
                        note = m?.str("note") ?: m?.str("comment"),
                        createdAt = at,
                        page = m?.firstNumber("page", "pages", "page_number")?.toInt()?.takeIf { it > 0 },
                        percent = m?.firstNumber("percent", "percentage", "progress")?.let { if (it > 1.0) it / 100.0 else it }?.coerceIn(0.0, 1.0),
                    )
                }
                "progress_updated" -> {
                    val day = at?.let { java.time.Instant.ofEpochSecond(it).atZone(zone).toLocalDate().toString() } ?: continue
                    val pageNow = m?.firstNumber("page", "pages", "progress_pages", "current_page")?.toInt()
                    val pct = m?.firstNumber("percent", "percentage", "progress")?.let { if (it > 1.0) it / 100.0 else it }?.coerceIn(0.0, 1.0)
                    if (pageNow == null && pct == null) continue
                    // The furthest you'd got by the end of that day.
                    val prev = slot.second[day]
                    slot.second[day] = maxOf(pageNow ?: 0, prev?.first ?: 0).takeIf { it > 0 } to (listOfNotNull(pct, prev?.second).maxOrNull())
                }
            }
        }
        return out.mapValues { (_, v) ->
            var lastPage: Int? = null
            val days = LinkedHashMap<String, io.github.prithirajn.readync.data.ReadDay>()
            for ((day, reached) in v.second) {
                val (page, pct) = reached
                days[day] = io.github.prithirajn.readync.data.ReadDay(
                    pages = if (page != null && lastPage != null) (page - lastPage).takeIf { it > 0 } else null,
                    reached = pct,
                    source = "Hardcover",
                )
                if (page != null) lastPage = page
            }
            v.first.toList() to days
        }.filterValues { it.first.isNotEmpty() || it.second.isNotEmpty() }
    }

    override fun shelfCandidates(session: Session): List<RemoteBook> {
        val data = gql(
            session,
            """query { me { user_books(where: { status_id: { _in: [1, 2] } }, limit: 100) {
                 book { id title pages users_read_count cached_image contributions { contribution author { name } } }
               } } }""",
        )
        return me(data)?.arr("user_books")?.objects()?.mapNotNull { it.obj("book")?.let(::toRemote) } ?: emptyList()
    }

    /** The user's copy of a book (if shelved), its open reads, and editions with page counts. */
    private class Ctx(val userBook: JSONObject?, val openReads: List<JSONObject>, val edition: Pair<Long, Int>?)

    private fun ctx(session: Session, bookId: Long): Ctx {
        val data = gql(
            session,
            """query (${"$"}bookId: Int!) {
                 me {
                   user_books(where: { book_id: { _eq: ${"$"}bookId } }, limit: 1) {
                     id status_id privacy_setting_id
                     edition { id pages }
                     user_book_reads(where: { finished_at: { _is_null: true } }, order_by: { id: desc }, limit: 5) {
                       id started_at progress_pages edition { id pages }
                     }
                   }
                 }
                 books_by_pk(id: ${"$"}bookId) {
                   default_ebook_edition { id pages }
                   default_physical_edition { id pages }
                 }
                 editions(where: { book_id: { _eq: ${"$"}bookId }, pages: { _is_null: false } },
                          order_by: { users_count: desc_nulls_last }, limit: 20) { id pages }
               }""",
            JSONObject().put("bookId", bookId),
        )
        val ub = me(data)?.arr("user_books")?.optJSONObject(0)
        val reads = ub?.arr("user_book_reads")?.objects() ?: emptyList()
        val candidates = ArrayList<JSONObject?>()
        candidates.add(reads.firstOrNull()?.obj("edition"))
        candidates.add(ub?.obj("edition"))
        candidates.add(data.obj("books_by_pk")?.obj("default_ebook_edition"))
        candidates.add(data.obj("books_by_pk")?.obj("default_physical_edition"))
        candidates.addAll(data.arr("editions")?.objects() ?: emptyList())
        val edition = candidates.firstNotNullOfOrNull { e ->
            val id = e?.long("id")
            val pages = e?.int("pages")
            if (id != null && pages != null && pages > 0) id to pages else null
        }
        return Ctx(ub, reads, edition)
    }

    private fun bookId(link: Link): Long =
        link.externalId?.toLongOrNull() ?: throw ServiceException("Link this book again on Hardcover")

    override fun state(session: Session, link: Link): RemoteState {
        val c = ctx(session, bookId(link))
        val status = c.userBook?.int("status_id")?.let { statusById[it] }
        val pages = c.openReads.firstOrNull()?.int("progress_pages")
        val total = c.edition?.second
        val percent = if (pages != null && total != null && total > 0) pages * 100 / total else if (status != null) 0 else null
        return RemoteState(status, percent)
    }

    private fun privacyId(session: Session) = if (session.visibility == Visibility.PUBLIC) PUBLIC else PRIVATE

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /**
     * Read again: the shelf goes back to Currently reading and a new read starts today, so progress
     * has a read to go to. The finished read, its days and everything else stay as they are.
     */
    override fun startReread(session: Session, link: Link) {
        val id = bookId(link)
        val c = ctx(session, id)
        val ub = c.userBook ?: return setStatus(session, link, ReadStatus.READING)
        val ubId = ub.long("id") ?: throw ServiceException("Hardcover didn't give the shelf entry")
        if (ub.int("status_id") != 2) {
            val data = gql(
                session,
                """mutation (${"$"}id: Int!, ${"$"}s: Int!) { update_user_book(id: ${"$"}id, object: { status_id: ${"$"}s }) { error user_book { id } } }""",
                JSONObject().put("id", ubId).put("s", 2),
            )
            data.obj("update_user_book")?.str("error")?.let { throw ServiceException("Hardcover: $it") }
        }
        // A new open read, unless one is already open (started on Hardcover itself).
        if (c.openReads.isEmpty()) {
            val read = JSONObject().put("started_at", today())
            c.edition?.first?.let { read.put("edition_id", it) }
            val data = gql(
                session,
                """mutation (${"$"}id: Int!, ${"$"}r: DatesReadInput!) { insert_user_book_read(user_book_id: ${"$"}id, user_book_read: ${"$"}r) { error id } }""",
                JSONObject().put("id", ubId).put("r", read),
            )
            data.obj("insert_user_book_read")?.str("error")?.let { throw ServiceException("Hardcover: $it") }
        }
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val id = bookId(link)
        val target = statusIds[status] ?: return
        val c = ctx(session, id)
        val ub = c.userBook
        val current = ub?.int("status_id")
        if (current == target) return
        // Never move a Read book back to Reading.
        if (current == 3 && target == 2) return
        if (ub == null) {
            val data = gql(
                session,
                """mutation (${"$"}o: UserBookCreateInput!) { insert_user_book(object: ${"$"}o) { error user_book { id } } }""",
                JSONObject().put("o", JSONObject().put("book_id", id).put("status_id", target).put("privacy_setting_id", privacyId(session))),
            )
            val res = data.obj("insert_user_book")
            res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
            if (res?.obj("user_book")?.long("id") == null) throw ServiceException("Hardcover didn't confirm the shelf change")
        } else {
            // Paused → Reading: Hardcover starts a new, empty read; the paused one's start, pages and edition are
            // carried into it below (as crosspoint-sync does, 1e23a9a).
            val pausedRead = if (current == 4 && target == 2) c.openReads.firstOrNull() else null
            val data = gql(
                session,
                """mutation (${"$"}id: Int!, ${"$"}s: Int!) { update_user_book(id: ${"$"}id, object: { status_id: ${"$"}s }) { error user_book { id } } }""",
                JSONObject().put("id", ub.long("id")).put("s", target),
            )
            val res = data.obj("update_user_book")
            res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
            // No user_book back means the change didn't happen: failed, so it's tried again.
            if (res?.obj("user_book")?.long("id") == null) throw ServiceException("Hardcover didn't confirm the shelf change")
            if (pausedRead != null) runCatching { carryPausedRead(session, id, pausedRead) }
        }
        // Finishing closes the open read at the last page, as the server connector does.
        if (status == ReadStatus.FINISHED) {
            val after = ctx(session, id)
            val read = after.openReads.firstOrNull() ?: return
            val edition = after.edition ?: return
            writeRead(session, read, null, edition, edition.second, finishedAt = today())
        }
    }

    /** After a resume: Hardcover's new empty read takes the paused read's start date, pages and edition. */
    private fun carryPausedRead(session: Session, bookId: Long, paused: JSONObject) {
        val after = ctx(session, bookId)
        val newest = after.openReads.firstOrNull() ?: return
        if (newest.long("id") == paused.long("id")) return // no new read: the paused one carries on
        if ((newest.int("progress_pages") ?: 0) > 0) return // already has pages: leave it
        val pe = paused.obj("edition")
        val edition = pe?.long("id")?.let { eid -> pe.int("pages")?.takeIf { it > 0 }?.let { eid to it } } ?: after.edition ?: return
        val read = JSONObject().put("id", newest.long("id")).put("started_at", paused.str("started_at") ?: newest.str("started_at") ?: today())
        writeRead(session, read, null, edition, paused.int("progress_pages") ?: 0, finishedAt = null)
    }

    private fun writeRead(
        session: Session,
        openRead: JSONObject?,
        userBookId: Long?,
        edition: Pair<Long, Int>,
        pages: Int,
        finishedAt: String?,
    ) {
        val vars = JSONObject().put("pages", pages).put("editionId", edition.first).put("finishedAt", finishedAt ?: JSONObject.NULL)
        val data = if (openRead != null) {
            // Read writes replace the record, so started_at must always be sent again.
            vars.put("id", openRead.long("id")).put("startedAt", openRead.str("started_at") ?: today())
            gql(
                session,
                """mutation (${"$"}id: Int!, ${"$"}pages: Int!, ${"$"}editionId: Int!, ${"$"}startedAt: date!, ${"$"}finishedAt: date) {
                     update_user_book_read(id: ${"$"}id, object: { progress_pages: ${"$"}pages, edition_id: ${"$"}editionId,
                       started_at: ${"$"}startedAt, finished_at: ${"$"}finishedAt }) { error user_book_read { id } } }""",
                vars,
            )
        } else {
            vars.put("id", userBookId ?: throw ServiceException("No Hardcover shelf entry to add a read to")).put("startedAt", today())
            gql(
                session,
                """mutation (${"$"}id: Int!, ${"$"}pages: Int!, ${"$"}editionId: Int!, ${"$"}startedAt: date!, ${"$"}finishedAt: date) {
                     insert_user_book_read(user_book_id: ${"$"}id, user_book_read: { progress_pages: ${"$"}pages,
                       edition_id: ${"$"}editionId, started_at: ${"$"}startedAt, finished_at: ${"$"}finishedAt }) {
                       error user_book_read { id } } }""",
                vars,
            )
        }
        val res = data.obj("update_user_book_read") ?: data.obj("insert_user_book_read")
        res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
        // Hardcover sometimes throttles with an empty 200: only a returned read counts as written.
        if (res?.obj("user_book_read")?.long("id") == null) throw io.github.prithirajn.readync.net.BusyException("Hardcover didn't confirm the progress (it throttles with an empty answer); will retry")
    }

    // ---- finish flow: rating, review, dates ----

    override val reviews = ReviewSupport.RATING_AND_TEXT
    override val takesDates = true

    /** The shelf entry and its newest read (open or finished). */
    private fun latestRead(session: Session, bookId: Long): Pair<Long?, JSONObject?> {
        val data = gql(
            session,
            """query (${"$"}bookId: Int!) { me { user_books(where: { book_id: { _eq: ${"$"}bookId } }, limit: 1) {
                 id user_book_reads(order_by: { id: desc }, limit: 1) { id started_at finished_at progress_pages edition { id pages } }
               } } }""",
            JSONObject().put("bookId", bookId),
        )
        val ub = me(data)?.arr("user_books")?.optJSONObject(0)
        return ub?.long("id") to ub?.arr("user_book_reads")?.optJSONObject(0)
    }

    override val clearsRatings = true
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val (userBookId, _) = latestRead(session, bookId(link))
        val id = userBookId ?: throw ServiceException("Put the book on a Hardcover shelf first")
        val decl = ArrayList<String>()
        val fields = ArrayList<String>()
        val vars = JSONObject().put("id", id)
        if (rating != null) {
            decl.add("${"$"}rating: numeric"); fields.add("rating: ${"$"}rating")
            vars.put("rating", if (rating <= 0) JSONObject.NULL else stepRating(rating))
        }
        if (text != null) {
            decl.add("${"$"}review: jsonb"); fields.add("review_slate: ${"$"}review")
            vars.put("review", slate(Markdown.toPlain(text)) ?: JSONObject.NULL)
        }
        if (fields.isEmpty()) return
        fun send(d: List<String>, f: List<String>, v: JSONObject) = gql(
            session,
            "mutation (${"$"}id: Int!, ${d.joinToString(", ")}) { update_user_book(id: ${"$"}id, object: { ${f.joinToString(", ")} }) { error user_book { id } } }",
            v,
        )
        val data = try {
            send(decl, fields, vars)
        } catch (e: ServiceException) {
            // "insufficient_scope": Hardcover's API keys may not write review text. The rating still goes
            // on its own, and the review is said plainly to need adding on Hardcover itself.
            if (text == null || e.message?.contains("insufficient_scope") != true) throw e
            if (rating != null) {
                val v = JSONObject().put("id", id).put("rating", vars.opt("rating"))
                val res = send(listOf("${"$"}rating: numeric"), listOf("rating: ${"$"}rating"), v).obj("update_user_book")
                res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
            }
            throw ReviewTextNotTaken(rating != null, "Your Hardcover key can't write reviews. Make a new key with \"write:reviews\" (Sync › Trackers › Hardcover › Sign in again opens the form ready) and the review goes")
        }
        val res = data.obj("update_user_book")
        res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
        if (res?.obj("user_book")?.long("id") == null) throw ServiceException("Hardcover didn't confirm the review")
    }

    /**
     * Hardcover keeps reviews as Slate: a list of paragraphs, one per blank-line-separated block
     * (the shape hardcover-mcp writes and checked against the live API).
     */
    private fun slate(text: String): JSONArray? {
        val paras = text.split(RX_5).map { it.trim() }.filter { it.isNotEmpty() }
        if (paras.isEmpty()) return null
        val out = JSONArray()
        for (p in paras) out.put(JSONObject().put("type", "p").put("children", JSONArray().put(JSONObject().put("text", p))))
        return out
    }

    /**
     * The days go to the read they belong to (see ReadPick: the open read, the one started that
     * day, the one finishing on the day sent before, one this reading overlaps, one within 3 days),
     * so one reading is one read. A read is added only when Hardcover has none, or when every read
     * there finished before this reading began (a reread Hardcover doesn't have yet). Otherwise
     * nothing is changed and the book's note says so; an older read is never moved.
     */
    override fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val (userBookId, reads) = reads(session, bookId(link))
        val days = reads.map { r -> r.str("started_at")?.let(::parseDay) to r.str("finished_at")?.let(::parseDay) }
        if (reads.isEmpty()) return insertRead(session, link, userBookId, started, finished)
        if (finished == null) {
            // A start alone: the open read's start, when there is one.
            val i = days.indexOfFirst { it.second == null }.takeIf { it >= 0 } ?: return
            if (started == null || days[i].first == started) return
            return updateRead(session, reads[i], started.toString(), null)
        }
        // What went before for this read (start|finish), when no new read has begun since.
        val sent = link.datesSent.takeIf { started == null }?.split('|')
        fun sentDay(i: Int) = sent?.getOrNull(i)?.takeIf { it.isNotBlank() }?.let(::parseDay)
        when (val i = io.github.prithirajn.readync.trackers.ReadPick.pick(days, started, finished, sentDay(0), sentDay(1))) {
            io.github.prithirajn.readync.trackers.ReadPick.ALREADY -> return
            io.github.prithirajn.readync.trackers.ReadPick.NONE -> {
                val begun = started ?: sentDay(0)
                if (begun != null && days.all { it.second != null && it.second!!.isBefore(begun.minusDays(io.github.prithirajn.readync.trackers.ReadPick.NEAR_DAYS)) }) {
                    return insertRead(session, link, userBookId, started, finished)
                }
                val (s0, f0) = days.first()
                throw ServiceException("Hardcover's newest read has other days (${s0 ?: "?"} to ${f0 ?: "?"}), so it wasn't changed and no read was added; set $finished there by hand if it's this read")
            }
            else -> {
                val r = reads[i]
                updateRead(session, r, (started ?: days[i].first ?: finished).toString(), finished.toString())
            }
        }
    }

    private fun parseDay(s: String): java.time.LocalDate? = runCatching { java.time.LocalDate.parse(s.take(10)) }.getOrNull()

    /** The shelf entry and its reads, newest first. */
    private fun reads(session: Session, bookId: Long): Pair<Long?, List<JSONObject>> {
        val data = gql(
            session,
            """query (${"$"}bookId: Int!) { me { user_books(where: { book_id: { _eq: ${"$"}bookId } }, limit: 1) {
                 id user_book_reads(order_by: { id: desc }, limit: 12) { id started_at finished_at progress_pages edition { id pages } }
               } } }""",
            JSONObject().put("bookId", bookId),
        )
        val ub = me(data)?.arr("user_books")?.optJSONObject(0)
        return ub?.long("id") to (ub?.arr("user_book_reads")?.objects() ?: emptyList())
    }

    private fun insertRead(session: Session, link: Link, userBookId: Long?, started: java.time.LocalDate?, finished: java.time.LocalDate?) {
        val ub = userBookId ?: throw ServiceException("Put the book on a Hardcover shelf first")
        val edition = runCatching { ctx(session, bookId(link)).edition }.getOrNull()
        val vars = JSONObject().put("id", ub)
            .put("startedAt", (started ?: finished)?.toString() ?: today())
            .put("finishedAt", finished?.toString() ?: JSONObject.NULL)
        val decl = StringBuilder("${"$"}id: Int!, ${"$"}startedAt: date!, ${"$"}finishedAt: date")
        val extra = StringBuilder()
        if (edition != null) {
            vars.put("editionId", edition.first); decl.append(", ${"$"}editionId: Int"); extra.append(", edition_id: ${"$"}editionId")
            if (finished != null) { vars.put("pages", edition.second); decl.append(", ${"$"}pages: Int"); extra.append(", progress_pages: ${"$"}pages") }
        }
        val data = gql(
            session,
            "mutation ($decl) { insert_user_book_read(user_book_id: ${"$"}id, user_book_read: { started_at: ${"$"}startedAt, finished_at: ${"$"}finishedAt$extra }) { error user_book_read { id } } }",
            vars,
        )
        val res = data.obj("insert_user_book_read")
        res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
        if (res?.obj("user_book_read")?.long("id") == null) throw io.github.prithirajn.readync.net.BusyException("Hardcover didn't confirm the dates (it throttles with an empty answer); will retry")
    }

    private fun updateRead(session: Session, r: JSONObject, start: String, end: String?) {
        val finishedAt = end ?: r.str("finished_at")
        val vars = JSONObject().put("id", r.long("id")).put("startedAt", start).put("finishedAt", finishedAt ?: JSONObject.NULL)
        val pages = r.int("progress_pages")
        val edition = r.obj("edition")?.long("id")
        // A read write replaces the record: carry its pages and edition along.
        val extra = StringBuilder()
        if (pages != null) { vars.put("pages", pages); extra.append(", progress_pages: ${"$"}pages") }
        if (edition != null) { vars.put("editionId", edition); extra.append(", edition_id: ${"$"}editionId") }
        val decl = StringBuilder("${"$"}id: Int!, ${"$"}startedAt: date!, ${"$"}finishedAt: date")
        if (pages != null) decl.append(", ${"$"}pages: Int")
        if (edition != null) decl.append(", ${"$"}editionId: Int")
        val data = gql(
            session,
            "mutation ($decl) { update_user_book_read(id: ${"$"}id, object: { started_at: ${"$"}startedAt, finished_at: ${"$"}finishedAt$extra }) { error user_book_read { id } } }",
            vars,
        )
        val res = data.obj("update_user_book_read")
        res?.str("error")?.let { throw ServiceException("Hardcover: $it") }
        // Hardcover sometimes throttles with an empty 200: only a returned read counts as written.
        if (res?.obj("user_book_read")?.long("id") == null) throw io.github.prithirajn.readync.net.BusyException("Hardcover didn't confirm the dates (it throttles with an empty answer); will retry")
    }

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> {
        val field = if (isbn.length == 10) "isbn_10" else "isbn_13"
        val data = gql(
            session,
            """query (${"$"}isbn: String!) { editions(where: { $field: { _eq: ${"$"}isbn } }, limit: 5) {
                 id pages release_year image { url } book { $BASIC_FIELDS }
               } }""",
            JSONObject().put("isbn", isbn),
        )
        return data.arr("editions")?.objects()?.mapNotNull { e ->
            val b = e.obj("book")?.let(::toRemote) ?: return@mapNotNull null
            // The scanned edition's own cover and page count, not the book's default.
            b.copy(
                coverUrl = e.obj("image")?.str("url") ?: b.coverUrl,
                pages = e.int("pages") ?: b.pages,
                year = e.int("release_year") ?: b.year,
            )
        } ?: emptyList()
    }

    /** Its reading journal's progress entry can be given the day you read (action_at). */
    override val datesProgress = true

    override fun pushProgressOn(session: Session, link: Link, percent: Int, visibility: Visibility, readAt: Long) {
        val before = System.currentTimeMillis() / 1000 - 5
        pushProgress(session, link, percent, visibility)
        // The journal entry Hardcover just made for it, moved to the time you read. Best effort:
        // the progress itself is in either way.
        runCatching {
            val found = gql(
                session,
                """query (${"$"}b: Int!) { me { reading_journals(where: { book_id: { _eq: ${"$"}b }, event: { _eq: "progress_updated" } }, order_by: { id: desc }, limit: 1) { id created_at } } }""",
                JSONObject().put("b", bookId(link)),
            )
            val row = me(found)?.optJSONArray("reading_journals")?.optJSONObject(0) ?: return@runCatching
            val created = row.str("created_at")?.let { t -> runCatching { java.time.OffsetDateTime.parse(t.replace(" ", "T").let { if (Regex("[+-]\\d\\d(:?\\d\\d)?$|Z$").containsMatchIn(it)) it else it + "Z" }).toEpochSecond() }.getOrNull() }
            if (created != null && created < before) return@runCatching // not this update's entry
            val at = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date(readAt * 1000))
            gql(
                session,
                """mutation (${"$"}id: Int!, ${"$"}o: ReadingJournalUpdateType!) { update_reading_journal(id: ${"$"}id, object: ${"$"}o) { id errors } }""",
                JSONObject().put("id", row.long("id")).put("o", JSONObject().put("action_at", at)),
            )
        }
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val id = bookId(link)
        var c = ctx(session, id)
        if (c.userBook?.int("status_id") == 3) return
        if (c.userBook == null) {
            setStatus(session, link, ReadStatus.READING)
            c = ctx(session, id)
        }
        val edition = c.edition ?: throw SkipException(
            "Hardcover has no page count for this book, so only its shelf syncs. Add one to any edition on hardcover.app."
        )
        val total = edition.second
        // Round up, so Hardcover's own rounding shows the same percentage as CrossPoint.
        val pages = Math.ceil(percent.coerceIn(0, 100) * total / 100.0).toInt().coerceIn(0, total)
        // Only the newest open read is written; an older duplicate (Hardcover's own auto-created
        // read) is left as it is: Readync deletes no read.
        // No open read: Hardcover may still be making its own one for the shelf change (it does, a
        // moment later): looked for again before one is added, so there aren't two.
        if (c.openReads.isEmpty()) {
            Thread.sleep(2500)
            c = ctx(session, id)
        }
        writeRead(session, c.openReads.firstOrNull(), c.userBook?.long("id"), edition, pages, finishedAt = null)
    }

    /** Each highlight becomes a "quote" reading-journal entry, dated when it was made. */
    override fun postHighlights(session: Session, link: Link, percent: Int, entries: List<Clipping>) {
        for (c in entries.sortedBy { it.createdAt }) insertQuote(session, bookId(link), c)
    }

    private fun quoteEntry(c: Clipping): String? {
        val text = c.text.trim()
        if (text.isEmpty()) return null
        return c.note?.trim()?.takeIf { it.isNotEmpty() }?.let { "$text\n\n$it" } ?: text
    }

    /** One journal quote; returns its id. */
    // ---- adding a book Hardcover doesn't have ----

    override val addsBooks = true
    override val addBookNote = "Open Hardcover to add the book with pre-filled details."
    override val addBookPage = "https://hardcover.app/books/new"
    // A book's page is hardcover.app/books/<its name, e.g. a-deadly-education> (not the add page itself).
    override val addedBookId = Regex("""hardcover\.app/books/(?!new(?:[/?#]|$))([a-z0-9][a-z0-9-]*)""")

    /** The book's id for its address name ("a-deadly-education" -> 123456). */
    override fun resolveAddedId(session: Session, found: String): String {
        if (found.all { it.isDigit() }) return found
        val data = gql(session, """query (${"$"}s: String!) { books(where: { slug: { _eq: ${"$"}s } }, limit: 1) { id } }""", JSONObject().put("s", found))
        return data.arr("books")?.optJSONObject(0)?.idString("id")
            ?: throw ServiceException("Couldn't find the new book on Hardcover yet; tap Change on the book to match it")
    }

    private val NO_ADD = "Hardcover requires adding books on site. Tap below to finish on their pre-filled page."

    /** A type reference from introspection, without its NON_NULL / LIST wrappers: (kind, name). */
    private fun named(t: JSONObject?): Pair<String?, String?> {
        var x = t
        while (x != null && (x.str("kind") == "NON_NULL" || x.str("kind") == "LIST") && x.obj("ofType") != null) x = x.obj("ofType")
        return x?.str("kind") to x?.str("name")
    }

    private val TYPE_REF = "kind name ofType { kind name ofType { kind name ofType { kind name } } }"

    /**
     * Logged-in readers can add books on hardcover.app; its API isn't documented for it, so the
     * create-book mutation is found by asking the API what it offers, and filled by field name.
     */
    override fun addBook(session: Session, document: String, details: io.github.prithirajn.readync.source.BookDetails): RemoteBook {
        val schema = runCatching {
            gql(session, "{ __schema { mutationType { fields { name args { name type { $TYPE_REF } } type { $TYPE_REF } } } } }")
        }.getOrNull() ?: throw ServiceException(NO_ADD)
        val fields = schema.obj("__schema")?.obj("mutationType")?.arr("fields")?.objects() ?: throw ServiceException(NO_ADD)
        val m = fields.firstOrNull { RX_6.matches(it.str("name") ?: "") }
            ?: throw ServiceException(NO_ADD)
        val arg = m.arr("args")?.objects()?.firstOrNull { named(it.obj("type")).first == "INPUT_OBJECT" } ?: throw ServiceException(NO_ADD)
        val inputName = named(arg.obj("type")).second ?: throw ServiceException(NO_ADD)
        val input = gql(session, "query (${"$"}n: String!) { __type(name: ${"$"}n) { inputFields { name type { $TYPE_REF } } } }", JSONObject().put("n", inputName))
            .obj("__type")?.arr("inputFields")?.objects() ?: throw ServiceException(NO_ADD)
        val obj = JSONObject()
        for (f in input) {
            val name = f.str("name") ?: continue
            val (kind, type) = named(f.obj("type"))
            val isList = f.obj("type")?.let { t -> t.str("kind") == "LIST" || t.obj("ofType")?.str("kind") == "LIST" } == true
            val v: Any? = when {
                kind != "SCALAR" -> null
                name == "title" -> details.title
                name == "subtitle" -> details.subtitle
                name in setOf("pages", "page_count", "num_pages") -> details.pages
                name == "release_date" -> details.published?.let { if (it.length == 4) "$it-01-01" else if (it.length == 7) "$it-01" else it }
                name == "release_year" -> details.year
                name in setOf("description", "summary") -> details.description
                name == "isbn_13" -> details.isbn13
                name == "isbn_10" -> details.isbn10
                name in setOf("image_url", "cover_url", "image") && type == "String" -> details.coverUrl
                name in setOf("edition_format", "physical_format", "format") -> details.format
                name in setOf("author_names", "authors") && isList -> JSONArray(details.authors)
                name in setOf("author_name", "author") && type == "String" -> details.author
                name in setOf("publisher_name", "publisher") && type == "String" -> details.publisher
                name in setOf("series_name") -> details.series
                else -> null
            }
            if (v != null) obj.put(name, v)
        }
        if (!obj.has("title")) throw ServiceException(NO_ADD)
        // What comes back: an id, or the book (or edition) with one.
        val (_, returns) = named(m.obj("type"))
        val out = returns?.let { n ->
            gql(session, "query (${"$"}n: String!) { __type(name: ${"$"}n) { fields { name type { $TYPE_REF } } } }", JSONObject().put("n", n))
                .obj("__type")?.arr("fields")?.objects()
        } ?: emptyList()
        val pick = buildList {
            out.firstOrNull { it.str("name") == "id" }?.let { add("id") }
            out.firstOrNull { it.str("name") == "book_id" }?.let { add("book_id") }
            out.firstOrNull { it.str("name") == "book" && named(it.obj("type")).first == "OBJECT" }?.let { add("book { id }") }
            out.firstOrNull { it.str("name") == "errors" }?.let { add("errors") }
            out.firstOrNull { it.str("name") == "error" }?.let { add("error") }
        }.ifEmpty { listOf("__typename") }
        // The one change outside the usual list, allowed only for this call, which you asked for.
        addingBook.set(m.str("name"))
        val res = try {
            gql(
                session,
                "mutation (${"$"}o: $inputName!) { ${m.str("name")}(${arg.str("name")}: ${"$"}o) { ${pick.joinToString(" ")} } }",
                JSONObject().put("o", obj),
            ).obj(m.str("name")!!)
        } finally { addingBook.remove() }
        val id = res?.obj("book")?.idString("id") ?: res?.idString("book_id") ?: res?.idString("id")
            ?: throw ServiceException("Hardcover didn't add the book" + (res?.opt("errors")?.toString()?.take(160)?.let { ": $it" } ?: res?.str("error")?.let { ": $it" } ?: ""))
        return RemoteBook(id, details.title, details.author, coverUrl = details.coverUrl, pages = details.pages, year = details.year)
    }

    /** The edition you're reading on Hardcover (its id and page count): the current read's, else the shelf's. */
    private fun readingEdition(session: Session, bookId: Long): Pair<Long?, Int?> {
        val data = runCatching {
            gql(
                session,
                """query (${"$"}bookId: Int!) { me { user_books(where: { book_id: { _eq: ${"$"}bookId } }, limit: 1) {
                     edition { id pages } user_book_reads(order_by: { id: desc }, limit: 1) { edition { id pages } }
                   } } }""",
                JSONObject().put("bookId", bookId),
            )
        }.getOrNull() ?: return null to null
        val ub = me(data)?.arr("user_books")?.optJSONObject(0) ?: return null to null
        val ed = ub.arr("user_book_reads")?.optJSONObject(0)?.obj("edition") ?: ub.obj("edition")
        return ed?.long("id") to ed?.int("pages")?.takeIf { it > 0 }
    }

    /**
     * A journal quote the way Hardcover's own apps write one: the edition you're reading, the
     * page it's on (`metadata.position`, as the Hardcover KOReader plugin sends it), and when you
     * made it, to the minute.
     */
    private fun quoteObject(session: Session, bookId: Long, c: Clipping, entry: String): JSONObject {
        val obj = JSONObject()
            .put("book_id", bookId)
            .put("event", "quote")
            .put("entry", entry)
            .put("privacy_setting_id", privacyId(session))
            .put("tags", JSONArray())
        val (editionId, editionPages) = readingEdition(session, bookId)
        editionId?.let { obj.put("edition_id", it) }
        // The page in that edition, from where the highlight sits in the book.
        val page = when {
            c.percent != null && editionPages != null -> Math.round(c.percent * editionPages).toInt().coerceIn(1, editionPages)
            else -> c.page
        }
        if (page != null) {
            val position = JSONObject().put("type", "pages").put("value", page)
            editionPages?.let { position.put("possible", it) }
            obj.put("metadata", JSONObject().put("position", position))
        }
        if (c.createdAt > 0) {
            obj.put("action_at", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .format(Date(c.createdAt * 1000)))
        }
        return obj
    }

    private fun insertQuote(session: Session, bookId: Long, c: Clipping): String? {
        val entry = quoteEntry(c) ?: return null
        val obj = quoteObject(session, bookId, c, entry)
        val data = gql(
            session,
            """mutation (${"$"}o: ReadingJournalCreateType!) { insert_reading_journal(object: ${"$"}o) { id errors } }""",
            JSONObject().put("o", obj),
        )
        val res = data.obj("insert_reading_journal")
        val id = res?.idString("id")
        if (id == null) {
            val err = res?.arr("errors")?.let { if (it.length() > 0) it.opt(0)?.toString() else null }
            if (err != null) throw ServiceException("Hardcover didn't save the quote: $err")
            // Hardcover can save the quote and still answer without its id (crosspoint-sync #148/#150):
            // an answer with no errors counts as saved, never sent again (that would post a copy). Its
            // id is looked up by its words, for a later edit or removal.
            return runCatching {
                val found = gql(
                    session,
                    """query (${"$"}b: Int!) { me { reading_journals(where: { book_id: { _eq: ${"$"}b }, event: { _eq: "quote" } }, order_by: { id: desc }, limit: 50) { id entry } } }""",
                    JSONObject().put("b", bookId),
                )
                val me = me(found)
                me?.optJSONArray("reading_journals")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
                    ?.firstOrNull { it.optString("entry").trim() == entry.trim() }?.idString("id")
            }.getOrNull()
        }
        return id
    }

    override val checksHighlights = true

    /** The book's quotes in your Hardcover reading journal, to look a passage up in before sending it again. */
    override fun existingHighlightTexts(session: Session, link: Link): String? {
        val data = gql(
            session,
            """query (${"$"}b: Int!) { me { reading_journals(where: { book_id: { _eq: ${"$"}b }, event: { _eq: "quote" } }, limit: 1000) { entry } } }""",
            JSONObject().put("b", bookId(link)),
        )
        val rows = me(data)?.arr("reading_journals")?.objects() ?: return null
        return rows.joinToString("\n") { it.str("entry").orEmpty() }
    }

    /** Journal quotes can be edited: a resend replaces the quote's text (else posts a new one). */
    override val updatesHighlights = true
    override val oneEntryPerHighlight = true

    override val deletesHighlights = true

    override fun deleteHighlight(session: Session, remoteId: String) {
        val id = remoteId.toLongOrNull() ?: throw ServiceException("Not a Hardcover journal entry")
        val data = gql(session, """mutation (${"$"}id: Int!) { delete_reading_journal(id: ${"$"}id) { id } }""", JSONObject().put("id", id))
        if (data.opt("delete_reading_journal") == null) throw ServiceException("Hardcover didn't delete the quote")
    }

    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val prev = previousId?.toLongOrNull()
        val entry = quoteEntry(clip) ?: return null
        if (prev != null) {
            val updated = runCatching {
                val data = gql(
                    session,
                    """mutation (${"$"}id: Int!, ${"$"}o: ReadingJournalUpdateType!) { update_reading_journal(id: ${"$"}id, object: ${"$"}o) { id errors } }""",
                    JSONObject().put("id", prev).put("o", quoteObject(session, bookId(link), clip, entry).apply { remove("book_id"); remove("event"); remove("tags") }),
                )
                data.obj("update_reading_journal")?.idString("id")
            }.getOrNull()
            if (updated != null) return updated
        }
        return insertQuote(session, bookId(link), clip)
    }
}
