package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""(?:p\.?|page)\s*(\d+)""", RegexOption.IGNORE_CASE)

/**
 * Literal (literal.club), through its public GraphQL API (literal.club/developers): your shelf
 * (want to read, reading, finished, dropped) both ways, your place both ways (percent), your stars
 * and review, and your highlights both ways as Literal "moments" (with your notes and where they
 * are). Signed in with your Literal email and password, which give a token; the password isn't kept.
 *
 * Literal's API has no title search of its catalogue, so a book is found by its ISBN (from the
 * book's edition here, or a search that finds one), or among the books already in your Literal
 * library by title.
 */
object LiteralTracker : Tracker {
    override val id = "literal"

    override fun bookPageUrl(session: Session, link: Link): String? = link.externalUuid?.let { "https://literal.club/book/$it" }
    override val name = "Literal"
    override val signInKind = SignInKind.PASSWORD
    override val privacy = PrivacySupport.SKIP_PROGRESS
    override val privacyNote = "Literal has no private updates: your shelf, place, review and moments show on your Literal profile. Only me keeps your place off Literal."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Your shelf, place, review and highlights (moments)"
    override val highlights = HighlightSupport.PUBLIC_POST
    override val highlightsNote = "As moments on the book in Literal, with your notes and the page (they show on your profile)."
    override val oneEntryPerHighlight = true
    override val highlightsKeyedById = true
    override val updatesHighlights = true
    override val deletesHighlights = true
    override val bringsHighlights = true
    override val reviews = ReviewSupport.RATING_AND_TEXT

    private const val API = "https://literal.club/graphql/"

    private fun gql(token: String?, query: String, variables: JSONObject = JSONObject()): JSONObject {
        val h = buildMap {
            put("Content-Type", "application/json"); put("Accept", "application/json")
            token?.let { put("Authorization", "Bearer $it") }
        }
        val r = Http.retryGateway(query.trimStart().startsWith("mutation")) { Http.request("POST", API, h, JSONObject().put("query", query).put("variables", variables).toString(), timeoutMs = 30_000) }
        if (r.code == 401) throw AuthException("Literal signed you out; sign in again")
        if (r.code == 429) throw io.github.prithirajn.readync.net.BusyException("Literal is rate-limiting; will retry", io.github.prithirajn.readync.net.BusyException.retryAfter(r))
        if (r.code in 500..599) throw io.github.prithirajn.readync.net.BusyException("Literal is having trouble (HTTP ${r.code}); will retry")
        val o = jsonOrNull(r.body) ?: throw ServiceException("Literal answered HTTP ${r.code}")
        o.arr("errors")?.objects()?.firstOrNull()?.let { e ->
            val msg = e.str("message") ?: "Literal error"
            if (e.optJSONObject("extensions")?.optString("code") == "EMAIL_VERIFICATION_REQUIRED") {
                throw io.github.prithirajn.readync.net.SkipException("Literal takes moments and reviews once your email is verified (literal.club/verify-account)")
            }
            if (msg.contains("auth", true) || msg.contains("logged in", true) || msg.contains("unauthor", true)) throw AuthException("Literal signed you out; sign in again")
            throw ServiceException("Literal: $msg")
        }
        return o.obj("data") ?: JSONObject()
    }

    private fun token(session: Session) = session.data.str("token") ?: throw AuthException("Sign in to Literal again")

    override fun signInWithPassword(email: String, password: String): SignInResult {
        if (email.isBlank() || password.isEmpty()) throw AuthException("Enter your email and password")
        val d = gql(null, "mutation (\$e: String!, \$p: String!) { login(email: \$e, password: \$p) { token profile { id handle name } } }",
            JSONObject().put("e", email.trim()).put("p", password))
        val login = d.obj("login") ?: throw AuthException("Literal didn't accept that email and password")
        val token = login.str("token") ?: throw AuthException("Literal didn't accept that email and password")
        val profile = login.obj("profile")
        val cred = JSONObject().put("token", token).put("profileId", profile?.idString("id")).put("handle", profile?.str("handle"))
        return SignInResult(cred.toString(), profile?.str("handle")?.let { "@$it" } ?: email.trim())
    }

    // ---- finding a book ----

    private const val BOOK_FIELDS = "id slug title isbn13 isbn10 pageCount cover authors { name }"

    private fun toBook(b: JSONObject): RemoteBook? {
        val id = b.idString("id") ?: return null
        val title = b.str("title") ?: return null
        val authors = b.arr("authors")?.objects()?.mapNotNull { it.str("name") }?.joinToString(", ")?.ifBlank { null }
        return RemoteBook(id, title, authors, uuid = b.str("slug"), coverUrl = b.str("cover"), pages = b.int("pageCount"))
    }

    override fun findByIsbn(session: Session, isbn: String): List<RemoteBook> {
        val d = gql(session.data.str("token"), "query (\$i: String!) { bookByIsbn(isbn: \$i) { $BOOK_FIELDS } }", JSONObject().put("i", isbn.filter { it.isDigit() || it == 'X' }))
        return listOfNotNull(d.obj("bookByIsbn")?.let(::toBook))
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        // An ISBN typed or passed as the title: that edition.
        val digits = title.filter { it.isDigit() || it == 'X' }
        if (digits.length == 10 || digits.length == 13) return runCatching { findByIsbn(session, digits) }.getOrDefault(emptyList())
        // Otherwise the books in your Literal library with this title.
        val d = gql(token(session), "query (\$s: String) { myBooks(limit: 20, offset: 0, search: \$s) { $BOOK_FIELDS } }",
            JSONObject().put("s", Matcher0.searchable(title)))
        val mine = d.arr("myBooks")?.objects().orEmpty().mapNotNull(::toBook)
        if (mine.isNotEmpty()) return mine
        // Not there: by the ISBNs Open Library knows for this title, the first Literal has.
        return OpenLibraryTracker.isbnsFor(title, author).asSequence().take(6)
            .mapNotNull { runCatching { findByIsbn(session, it).firstOrNull() }.getOrNull() }
            .take(1).toList()
    }

    override fun shelfCandidates(session: Session): List<RemoteBook> =
        gql(token(session), "query { myBooks(limit: 200, offset: 0, sortBy: recency, sortDirection: desc) { $BOOK_FIELDS } }")
            .arr("myBooks")?.objects().orEmpty().mapNotNull(::toBook)

    private fun bookId(link: Link) = link.externalId ?: throw SkipException("This book isn't matched on Literal")

    // ---- shelf and place ----

    private fun statusOf(v: String?): ReadStatus? = when (v) {
        "WANTS_TO_READ" -> ReadStatus.TO_READ
        "IS_READING" -> ReadStatus.READING
        "FINISHED" -> ReadStatus.FINISHED
        "DROPPED" -> ReadStatus.DNF
        else -> null
    }

    override fun state(session: Session, link: Link): RemoteState {
        val id = bookId(link)
        val d = gql(token(session),
            "query (\$ids: [String!]!) { myReadingStates { status bookId } readingProgresses(bookIds: \$ids, active: true) { bookId progress capacity unit completed } }",
            JSONObject().put("ids", JSONArray().put(id)))
        val st = d.arr("myReadingStates")?.objects()?.firstOrNull { it.idString("bookId") == id }?.let { statusOf(it.str("status")) }
        val p = d.arr("readingProgresses")?.objects()?.firstOrNull { it.idString("bookId") == id }
        val percent = p?.let { pr ->
            if (pr.optBoolean("completed")) 100
            else {
                val prog = pr.num("progress") ?: return@let null
                val cap = pr.num("capacity")
                when {
                    pr.str("unit").equals("percent", true) -> prog.toInt()
                    cap != null && cap > 0 -> Math.round(prog * 100 / cap).toInt()
                    else -> null
                }
            }
        }?.coerceIn(0, 100)
        return RemoteState(st, percent)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        if (visibility == Visibility.PRIVATE) return
        gql(token(session),
            "mutation (\$b: String!, \$p: Int!) { updateReadingProgress(bookId: \$b, progress: \$p, capacity: 100, unit: Percent) { id } }",
            JSONObject().put("b", bookId(link)).put("p", percent.coerceIn(0, 100)))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val v = when (status) {
            ReadStatus.TO_READ -> "WANTS_TO_READ"
            ReadStatus.READING -> "IS_READING"
            ReadStatus.FINISHED -> "FINISHED"
            ReadStatus.DNF -> "DROPPED"
            else -> return
        }
        gql(token(session), "mutation (\$b: String!) { updateReadingState(bookId: \$b, readingStatus: $v) { id status } }", JSONObject().put("b", bookId(link)))
    }

    // ---- stars and review ----

    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        val book = bookId(link)
        val profile = session.data.str("profileId")
        val existing = profile?.let {
            runCatching { gql(token(session), "query (\$b: String!, \$p: String!) { review(bookId: \$b, profileId: \$p) { id } }", JSONObject().put("b", book).put("p", it)).obj("review")?.idString("id") }.getOrNull()
        }
        // Its edit takes the stars and the words together, so a rating alone goes with the words already there
        // (they were blanked until 30 Dec); when those can't be read, nothing is sent.
        val words = text?.trim() ?: if (existing == null) "" else runCatching {
            gql(token(session), "query (\$b: String!, \$p: String!) { review(bookId: \$b, profileId: \$p) { id text } }", JSONObject().put("b", book).put("p", profile)).obj("review")
        }.getOrNull()?.let { it.str("text") ?: "" } ?: throw io.github.prithirajn.readync.net.SkipException("Literal's review couldn't be read, so your rating wasn't sent (it would have cleared the review there)")
        val vars = JSONObject().put("r", (rating ?: 0.0).let { Math.round(it * 2) / 2.0 }.coerceIn(0.0, 5.0)).put("t", words)
        if (existing != null) {
            gql(token(session), "mutation (\$id: String!, \$r: Float!, \$t: String!) { updateReview(id: \$id, rating: \$r, text: \$t, spoiler: false, tags: []) { id } }", vars.put("id", existing))
        } else {
            gql(token(session), "mutation (\$b: String!, \$r: Float!, \$t: String!) { createReview(bookId: \$b, rating: \$r, text: \$t, spoiler: false, tags: []) { id } }", vars.put("b", book))
        }
    }

    // ---- highlights: moments ----

    private fun where(clip: Clipping, percent: Int): String =
        clip.page?.let { "p. $it" } ?: clip.percent?.let { "${Math.round(it * 100)}%" } ?: "$percent%"

    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val vars = JSONObject().put("b", bookId(link)).put("q", clip.text.trim()).put("n", clip.note?.trim().orEmpty())
            .put("w", where(clip, percent)).put("s", clip.spoiler)
        val prev = previousId?.removePrefix("literal:")
        val d = if (prev != null) {
            gql(token(session), "mutation (\$id: String!, \$b: String!, \$q: String!, \$n: String, \$w: String, \$s: Boolean) { updateMoment(momentId: \$id, bookId: \$b, quote: \$q, note: \$n, where: \$w, spoiler: \$s) { id } }", vars.put("id", prev))
                .obj("updateMoment")
        } else {
            gql(token(session), "mutation (\$b: String!, \$q: String!, \$n: String, \$w: String, \$s: Boolean) { createMoment(bookId: \$b, quote: \$q, note: \$n, where: \$w, spoiler: \$s) { id } }", vars)
                .obj("createMoment")
        }
        return d?.idString("id")?.let { "literal:$it" } ?: previousId
    }

    override fun deleteHighlight(session: Session, remoteId: String) {
        gql(token(session), "mutation (\$id: String!) { deleteMoment(momentId: \$id) }", JSONObject().put("id", remoteId.removePrefix("literal:")))
    }

    /** Your moments on this book, from your newest ones. */
    override fun highlights(session: Session, link: Link): List<Clipping> {
        val book = bookId(link)
        val out = ArrayList<Clipping>()
        var offset = 0
        while (offset < 600) {
            val d = gql(token(session),
                "query (\$o: Int!) { myMoments(limit: 50, offset: \$o) { ... on MomentActivity { data { id quote note where createdAt bookId } } } }",
                JSONObject().put("o", offset))
            val items = d.arr("myMoments")?.objects().orEmpty()
            for (a in items) {
                val m = a.obj("data") ?: continue
                if (m.str("bookId") != book) continue
                val text = m.str("quote")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val id = m.idString("id") ?: continue
                out += Clipping(
                    id = "literal:$id", document = link.document, text = text,
                    note = m.str("note")?.trim()?.takeIf { it.isNotEmpty() }, chapter = null,
                    createdAt = isoSeconds(m.opt("createdAt")).takeIf { it > 0 } ?: System.currentTimeMillis() / 1000,
                    page = m.str("where")?.let { RX_1.find(it)?.groupValues?.get(1)?.toIntOrNull() },
                )
            }
            if (items.size < 50) break
            offset += 50
        }
        return out
    }
}
