package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kitsu (kitsu.app), the anime and manga tracker (6 Dec): manga, manhwa and light novels, through
 * its open JSON:API. Signed in with your email and password (its own password sign-in, the token
 * kept and refreshed). Kitsu counts chapters, not pages: a place is sent as the chapter it comes
 * to when the series' chapter count is known.
 */
object KitsuTracker : Tracker {
    override val id = "kitsu"

    override fun bookPageUrl(session: Session, link: Link): String? = link.externalId?.let { "https://kitsu.app/manga/$it" }
    override val name = "Kitsu"
    override val signInKind = SignInKind.PASSWORD
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Library entries are added private when Only me is chosen (Kitsu's own \"private\" flag)."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.PAUSED, ReadStatus.DNF)
    override val hint = "Your manga and light novels on Kitsu"
    override val ratingStep = 0.25

    private const val API = "https://kitsu.io/api/edge"
    private const val TOKEN = "https://kitsu.io/api/oauth/token"
    private const val JSONAPI = "application/vnd.api+json"

    override fun signInWithPassword(email: String, password: String): SignInResult {
        if (email.isBlank() || password.isEmpty()) throw AuthException("Enter your Kitsu email and password")
        val t = token(Http.form("grant_type" to "password", "username" to email.trim(), "password" to password))
            ?: throw AuthException("Kitsu didn't accept that email and password")
        val me = Http.request("GET", "$API/users?filter[self]=true", mapOf("Authorization" to "Bearer ${t.str("access_token")}", "Accept" to JSONAPI))
        checkAnswer(me, name)
        val u = jsonOrNull(me.body)?.optJSONArray("data")?.optJSONObject(0) ?: throw ServiceException("Kitsu didn't say who you are")
        val cred = JSONObject().put("access", t.str("access_token")).put("refresh", t.str("refresh_token"))
            .put("expires", System.currentTimeMillis() / 1000 + t.optLong("expires_in", 2_592_000L)).put("user", u.optString("id"))
        return SignInResult(cred.toString(), u.optJSONObject("attributes")?.str("name") ?: email.trim())
    }

    private fun token(form: String): JSONObject? {
        val r = Http.request("POST", TOKEN, mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"), form)
        if (r.code == 400 || r.code == 401) return null
        checkAnswer(r, name)
        return jsonOrNull(r.body)?.takeIf { it.str("access_token") != null }
    }

    /** The access token, refreshed when it's run out (or nearly). */
    private fun access(session: Session): String =
        Renewals.run(id, session, "refresh", listOf("access", "refresh", "expires")) { accessNow(session) }

    private fun accessNow(session: Session): String {
        val exp = session.data.optLong("expires", 0)
        if (exp - 3600 > System.currentTimeMillis() / 1000) return session.data.str("access") ?: throw AuthException("Link Kitsu again")
        val refresh = session.data.str("refresh") ?: throw AuthException("Link Kitsu again")
        val t = token(Http.form("grant_type" to "refresh_token", "refresh_token" to refresh)) ?: throw AuthException("Kitsu's sign-in ran out; link Kitsu again")
        session.put("access", t.str("access_token"))
        t.str("refresh_token")?.let { session.put("refresh", it) }
        session.put("expires", System.currentTimeMillis() / 1000 + t.optLong("expires_in", 2_592_000L))
        return t.str("access_token")!!
    }

    private fun user(session: Session) = session.data.str("user") ?: throw AuthException("Link Kitsu again")

    private fun call(session: Session, method: String, path: String, body: JSONObject? = null): HttpResponse {
        val h = mapOf("Authorization" to "Bearer ${access(session)}", "Accept" to JSONAPI, "Content-Type" to JSONAPI)
        val r = Http.request(method, if (path.startsWith("http")) path else API + path, h, body?.toString(), timeoutMs = 25_000)
        checkAnswer(r, name, authOn403 = false)
        return r
    }

    // ---- finding a series ----

    private fun toBook(m: JSONObject): RemoteBook? {
        val id = m.optString("id").ifBlank { return null }
        val a = m.optJSONObject("attributes") ?: return null
        val title = a.str("canonicalTitle") ?: a.optJSONObject("titles")?.let { t -> t.str("en") ?: t.str("en_jp") } ?: return null
        val kind = a.str("subtype")?.let { s -> when (s) { "novel" -> "Light novel"; "manhwa" -> "Manhwa"; "manhua" -> "Manhua"; "oneshot" -> "One-shot"; "oel" -> "OEL manga"; else -> "Manga" } }
        return RemoteBook(
            id, title, null,
            coverUrl = a.optJSONObject("posterImage")?.let { p -> p.str("medium") ?: p.str("small") ?: p.str("original") },
            rating = a.str("averageRating")?.toDoubleOrNull()?.let { it / 20.0 },
            ratingsCount = a.optJSONObject("ratingFrequencies")?.let { f -> f.keys().asSequence().sumOf { k -> f.optString(k).toIntOrNull() ?: 0 } },
            readers = a.optInt("userCount").takeIf { it > 0 },
            popularity = a.optInt("userCount").takeIf { it > 0 },
            year = a.firstYear("startDate"),
            format = kind,
        )
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val q = Http.enc(title.substringBefore(" (").take(80))
        val r = call(session, "GET", "/manga?filter[text]=$q&page[limit]=12")
        return jsonOrNull(r.body)?.optJSONArray("data").objs().mapNotNull(::toBook)
    }

    // ---- your entry ----

    private class Entry(val id: String?, val status: String?, val progress: Int, val chapters: Int?)

    private fun entry(session: Session, link: Link): Entry {
        val mangaId = link.externalId ?: throw ServiceException("Book isn't linked")
        val r = call(session, "GET", "/library-entries?filter[userId]=${user(session)}&filter[mangaId]=$mangaId&include=manga&page[limit]=1")
        val o = jsonOrNull(r.body)
        val e = o?.optJSONArray("data")?.optJSONObject(0)
        val chapters = o?.optJSONArray("included").objs().firstOrNull { it.optString("type") == "manga" }?.optJSONObject("attributes")?.optInt("chapterCount")?.takeIf { it > 0 }
            ?: chaptersOf(session, mangaId)
        val a = e?.optJSONObject("attributes")
        return Entry(e?.optString("id")?.ifBlank { null }, a?.str("status"), a?.optInt("progress") ?: 0, chapters)
    }

    private fun chaptersOf(session: Session, mangaId: String): Int? = runCatching {
        jsonOrNull(call(session, "GET", "/manga/$mangaId?fields[manga]=chapterCount").body)?.optJSONObject("data")?.optJSONObject("attributes")?.optInt("chapterCount")?.takeIf { it > 0 }
    }.getOrNull()

    private fun statusOf(s: String?): ReadStatus? = when (s) {
        "current" -> ReadStatus.READING
        "completed" -> ReadStatus.FINISHED
        "planned" -> ReadStatus.TO_READ
        "on_hold" -> ReadStatus.PAUSED
        "dropped" -> ReadStatus.DNF
        else -> null
    }

    private fun kitsuStatus(s: ReadStatus) = when (s) {
        ReadStatus.READING -> "current"
        ReadStatus.FINISHED -> "completed"
        ReadStatus.TO_READ -> "planned"
        ReadStatus.PAUSED -> "on_hold"
        ReadStatus.DNF -> "dropped"
    }

    override fun state(session: Session, link: Link): RemoteState {
        val e = entry(session, link)
        val st = statusOf(e.status)
        val pct = when {
            st == ReadStatus.FINISHED -> 100
            e.chapters != null && e.progress > 0 -> (e.progress * 100 / e.chapters).coerceIn(0, 100)
            else -> null
        }
        return RemoteState(st, pct)
    }

    override fun peekPercent(session: Session, link: Link): Int? = runCatching { state(session, link).percent }.getOrNull()

    /** Your entry made or changed: [attrs] set on it (one entry per series: an existing one is changed, never a second made). */
    private fun write(session: Session, link: Link, e: Entry, attrs: JSONObject) {
        if (e.id != null) {
            call(session, "PATCH", "/library-entries/${e.id}", JSONObject().put("data", JSONObject().put("type", "libraryEntries").put("id", e.id).put("attributes", attrs)))
            return
        }
        if (!attrs.has("status")) attrs.put("status", "current")
        if (session.visibility == Visibility.PRIVATE) attrs.put("private", true)
        val data = JSONObject().put("type", "libraryEntries").put("attributes", attrs).put("relationships", JSONObject()
            .put("user", JSONObject().put("data", JSONObject().put("type", "users").put("id", user(session))))
            .put("media", JSONObject().put("data", JSONObject().put("type", "manga").put("id", link.externalId))))
        call(session, "POST", "/library-entries", JSONObject().put("data", data))
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val e = entry(session, link)
        if (statusOf(e.status) == status) return
        val attrs = JSONObject().put("status", kitsuStatus(status))
        if (status == ReadStatus.FINISHED && e.chapters != null) attrs.put("progress", e.chapters)
        write(session, link, e, attrs)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val e = entry(session, link)
        val chapters = e.chapters ?: throw SkipException("Kitsu counts chapters, and it doesn't list how many this series has yet, so the place wasn't sent")
        val ch = Math.round(percent.coerceIn(0, 100) / 100.0 * chapters).toInt()
        if (ch == e.progress) return
        val attrs = JSONObject().put("progress", ch)
        if (statusOf(e.status) == null || statusOf(e.status) == ReadStatus.TO_READ) attrs.put("status", "current")
        write(session, link, e, attrs)
    }

    // ---- your rating ----

    override val reviews: ReviewSupport get() = ReviewSupport.RATING

    /** Kitsu rates out of 20 (ratingTwenty): a rating out of 5 times four. */
    override val clearsRatings = true
    override fun setReview(session: Session, link: Link, rating: Double?, text: String?) {
        if (rating == null) return
        val e = entry(session, link)
        write(session, link, e, JSONObject().put("ratingTwenty", if (rating <= 0) JSONObject.NULL else Math.round(rating * 4).toInt().coerceIn(2, 20)))
    }

    // ---- what you read on Kitsu ----

    override val readsLibrary = true

    override fun library(session: Session): List<LibraryBook> {
        val r = call(session, "GET", "/library-entries?filter[userId]=${user(session)}&filter[kind]=manga&filter[status]=current,completed,on_hold&include=manga&sort=-progressedAt&page[limit]=40")
        val o = jsonOrNull(r.body) ?: return emptyList()
        val manga = o.optJSONArray("included").objs().filter { it.optString("type") == "manga" }.associateBy { it.optString("id") }
        return o.optJSONArray("data").objs().mapNotNull { e ->
            val a = e.optJSONObject("attributes") ?: return@mapNotNull null
            val mid = e.optJSONObject("relationships")?.optJSONObject("manga")?.optJSONObject("data")?.optString("id") ?: return@mapNotNull null
            val m = manga[mid] ?: return@mapNotNull null
            val b = toBook(m) ?: return@mapNotNull null
            val st = statusOf(a.str("status"))
            val chapters = m.optJSONObject("attributes")?.optInt("chapterCount")?.takeIf { it > 0 }
            val f = if (st == ReadStatus.FINISHED) 1.0 else chapters?.let { (a.optInt("progress").toDouble() / it).coerceIn(0.0, 1.0) }
            LibraryBook(
                id = mid, title = b.title, author = null, coverUrl = b.coverUrl, status = st, fraction = f,
                updatedAt = isoSeconds(a.opt("progressedAt")).takeIf { it > 0 } ?: isoSeconds(a.opt("updatedAt")),
                keys = setOf("kitsu:$mid"),
                finishedAt = daySeconds(a.opt("finishedAt")).takeIf { it > 0 },
                startedAt = daySeconds(a.opt("startedAt")).takeIf { it > 0 },
                rating = a.optInt("ratingTwenty").takeIf { it > 0 }?.let { it / 4.0 },
                mediaKind = if (b.format == "Light novel") "ebook" else "comic",
            )
        }
    }
}
