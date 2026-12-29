package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.source.EpubText

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.bool
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.long
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONObject

/**
 * Audiobookshelf, your own audiobook server: your place in the ebook moves the audiobook, and
 * listening ahead moves the book here. Places go by percentage: the audiobook's time is that share
 * of its length (approximate, since words and narration don't run exactly together). The item's
 * own ebook progress is set as well, for Audiobookshelf's reader.
 */
object AudiobookshelfTracker : Tracker {
    override val id = "audiobookshelf"
    override val name = "Audiobookshelf"
    override val signInKind = SignInKind.SERVER
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = "Keeps your place between the ebook and the audiobook"
    override val bringsPositions = true
    override val furthestWins = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://abs.example.com",
        userLabel = "Username",
        secretLabel = "Password (or an API key)",
        secretIsPassword = true,
        help = "Your Audiobookshelf server's address, and the username and password you sign in with. Or leave the username empty and put an API key (Settings › API Keys) in the password box.",
        keptNote = "Readync keeps Audiobookshelf's sign-in (not your password), encrypted on this phone; sign out in Audiobookshelf's sessions, or delete the key, to cut this off.",
        userOptional = true,
    )

    private fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link Audiobookshelf again")

    /** The token for a request: a password sign-in's access token is renewed first when it's near its end (it lasts an hour). */
    private fun token(session: Session): String {
        if (session.data.str("refresh") != null) fresh(session)
        return session.data.str("token") ?: ""
    }

    private fun headers(session: Session) = mapOf(
        "Authorization" to "Bearer ${token(session)}", "Content-Type" to "application/json", "Accept" to "application/json",
    )

    private fun get(session: Session, path: String): JSONObject? {
        var r = Http.request("GET", base(session) + path, headers(session), timeoutMs = 30_000)
        // Signed in with a password: an access token turned down is renewed once and the call made again.
        if (r.code == 401 && session.data.str("refresh") != null && fresh(session, force = true)) r = Http.request("GET", base(session) + path, headers(session), timeoutMs = 30_000)
        if (r.code == 404) return null
        checkAnswer(r, name)
        return jsonOrNull(r.body)
    }

    /** One listening session: its id, the library item, when it started (ms), seconds listened, from and to (s in the book), the book's length (s), when it was last updated (ms). */
    data class Listened(val id: String, val item: String, val startedAt: Long, val seconds: Double, val from: Double, val to: Double, val duration: Double, val updatedAt: Long)

    /**
     * Your listening sessions updated after [sinceMs] (the server lists them newest first), a
     * hundred at a time, up to 50 pages the first time and 5 after. Podcast episodes are left out.
     */
    fun listeningSessions(session: Session, sinceMs: Long): List<Listened> {
        val out = ArrayList<Listened>()
        val pages = if (sinceMs == 0L) 50 else 5
        for (page in 0 until pages) {
            val o = get(session, "/api/me/listening-sessions?itemsPerPage=100&page=$page") ?: break
            val list = o.arr("sessions")?.objects().orEmpty()
            var older = false
            for (x in list) {
                val updated = x.long("updatedAt") ?: 0L
                if (updated <= sinceMs) { older = true; continue }
                if (x.str("mediaType") == "podcast") continue
                out += Listened(
                    id = x.str("id") ?: continue, item = x.str("libraryItemId") ?: continue,
                    startedAt = x.long("startedAt") ?: updated,
                    seconds = x.num("timeListening") ?: 0.0, from = x.num("startTime") ?: 0.0,
                    to = x.num("currentTime") ?: 0.0, duration = x.num("duration") ?: 0.0, updatedAt = updated,
                )
            }
            if (older || list.size < 100 || page + 1 >= (o.int("numPages") ?: 0)) break
        }
        return out.filter { it.seconds > 0 }
    }

    // ---- Signing in with a username and password (15 Dec) ----

    /** Access tokens last an hour on a current server; renewed when less than 10 minutes are left. */
    private const val RENEW_AFTER_S = 50 * 60L

    /** The newest tokens per account, so every copy of the sign-in uses them (the server renews the refresh token each time). */
    private val newest = HashMap<String, JSONObject>()

    private fun account(session: Session) = "${session.data.str("server")}|${session.data.str("user")}"

    /**
     * Renews a password sign-in's access token (POST /auth/refresh with the refresh token) when it's
     * due or [force]d. Takes newer tokens another copy already got. False when the server refused
     * (then Link Audiobookshelf again).
     */
    private fun fresh(session: Session, force: Boolean = false): Boolean = synchronized(newest) {
        val key = account(session)
        newest[key]?.let { n -> if (n.optLong("at") > (session.data.optLong("at"))) { session.put("token", n.optString("token")); session.put("refresh", n.optString("refresh")); session.put("at", n.optLong("at")) } }
        val now = System.currentTimeMillis() / 1000
        if (!force && now - session.data.optLong("at") < RENEW_AFTER_S) return true
        val refresh = session.data.str("refresh") ?: return false
        val r = runCatching { Http.request("POST", base(session) + "/auth/refresh", mapOf("x-refresh-token" to refresh, "Accept" to "application/json"), "") }.getOrNull() ?: return false
        if (r.code == 401 || r.code == 403) throw AuthException("Audiobookshelf signed this phone out; link it again")
        if (!r.ok) return false
        val u = jsonOrNull(r.body)?.obj("user") ?: return false
        val access = u.str("accessToken") ?: return false
        session.put("token", access)
        u.str("refreshToken")?.let { session.put("refresh", it) }
        session.put("at", now)
        newest[key] = JSONObject().put("token", access).put("refresh", session.data.str("refresh")).put("at", now)
        true
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val s = if (user.isBlank()) {
            // An API key (or an older server's user token).
            Session(JSONObject().put("server", b).put("token", secret.trim().removePrefix("Bearer ").trim()).toString())
        } else {
            // Username and password: Audiobookshelf's own login, asking for its tokens as its app does.
            val r = Http.request("POST", "$b/login", mapOf("Content-Type" to "application/json", "Accept" to "application/json", "x-return-tokens" to "true"),
                JSONObject().put("username", user.trim()).put("password", secret).toString())
            if (r.code == 401 || r.code == 403) throw ServiceException("Audiobookshelf didn't accept that username and password")
            if (r.code == 429) throw ServiceException("Audiobookshelf says too many tries; wait a minute and try again")
            if (!r.ok) throw ServiceException("The server answered HTTP ${r.code}; is that your Audiobookshelf address?")
            val u = jsonOrNull(r.body)?.obj("user") ?: throw ServiceException("Audiobookshelf's answer had no sign-in in it")
            val access = u.str("accessToken")
            val o = JSONObject().put("server", b).put("user", user.trim())
            if (access != null && u.str("refreshToken") != null) o.put("token", access).put("refresh", u.str("refreshToken")).put("at", System.currentTimeMillis() / 1000)
            else o.put("token", u.str("token") ?: access ?: throw ServiceException("Audiobookshelf's answer had no token in it")) // older servers: a lasting user token
            Session(o.toString())
        }
        val r = Http.request("GET", "$b/api/me", headers(s))
        if (r.code == 401 || r.code == 403) throw ServiceException(if (user.isBlank()) "Audiobookshelf didn't accept that API key" else "Audiobookshelf didn't accept the sign-in")
        if (!r.ok) throw ServiceException("The server answered HTTP ${r.code}; is that your Audiobookshelf address?")
        val me = jsonOrNull(r.body)?.str("username")
        return SignInResult(s.encode(), (me?.let { "$it @ " } ?: "") + b.removePrefix("https://").removePrefix("http://"))
    }

    private fun bookLibraries(session: Session): List<String> =
        get(session, "/api/libraries")?.arr("libraries")?.objects()
            ?.filter { it.str("mediaType") == "book" }?.mapNotNull { it.idString("id") } ?: emptyList()

    private fun toBook(item: JSONObject): RemoteBook? {
        val li = item.obj("libraryItem") ?: item
        val id = li.idString("id") ?: return null
        val media = li.obj("media")
        val meta = media?.obj("metadata") ?: return null
        val title = meta.str("title") ?: return null
        // The audiobook's length rides along as the match's second id.
        return RemoteBook(id, title, meta.str("authorName"), uuid = media.num("duration")?.toString(),
            year = meta.str("publishedYear")?.take(4)?.toIntOrNull(), format = if ((media.num("duration") ?: 0.0) > 0) "Audiobook" else "Ebook")
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        // On the title alone: Audiobookshelf finds little for "title author".
        val out = ArrayList<RemoteBook>()
        for (lib in bookLibraries(session)) {
            val o = get(session, "/api/libraries/${Http.enc(lib)}/search?q=${Http.enc(title)}") ?: continue
            val items = o.arr("book") ?: o.arr("results") ?: continue
            items.objects().mapNotNullTo(out) { toBook(it) }
        }
        return out
    }

    override fun shelfCandidates(session: Session): List<RemoteBook> =
        get(session, "/api/me/items-in-progress")?.arr("libraryItems")?.objects()?.mapNotNull { toBook(it) } ?: emptyList()

    /** The audiobook's length in seconds: from the match, else asked (summing its files on older servers). */
    private fun duration(session: Session, link: Link): Double? {
        link.externalUuid?.toDoubleOrNull()?.takeIf { it > 0 }?.let { return it }
        val id = link.externalId ?: return null
        val media = get(session, "/api/items/${Http.enc(id)}?expanded=1")?.obj("media") ?: return null
        media.num("duration")?.takeIf { it > 0 }?.let { return it }
        return media.arr("audioFiles")?.objects()?.sumOf { it.num("duration") ?: 0.0 }?.takeIf { it > 0 }
    }

    private fun progress(session: Session, link: Link): JSONObject? {
        val id = link.externalId ?: return null
        return get(session, "/api/me/progress/${Http.enc(id)}")
    }

    /**
     * Where reading and listening places map through for this audiobook: its chapters matched to
     * the book's (worked out once, from the server's own ebook or the copy on this phone), the places
     * found by listening ([AudioAlign]), and your "Not the right spot?" point.
     */
    private fun points(session: Session, link: Link): List<Anchors.Anchor> {
        Anchors.ensureChapters(session, link, tracks = { tracks(session, link, withPlace = false) }, epub = { epub(session, link) })
        return Anchors.points(session, link)
    }

    /** The book's EPUB: the copy kept on this phone, else the item's own ebook on the server. */
    fun epub(session: Session, link: Link): ByteArray? {
        Anchors.phoneCopy(link.document)?.let { return it }
        val id = link.externalId ?: return null
        return runCatching { Http.bytes(base(session) + "/api/items/${Http.enc(id)}/ebook", 80_000_000, mapOf("Authorization" to "Bearer ${token(session)}"), 60_000) }.getOrNull()
    }

    /** The reading share in [p]: the listening one (through the chapters and your calibration) for an audiobook, the reader's for an ebook-only item. */
    private fun share(session: Session, link: Link, p: JSONObject): Double? {
        val dur = p.num("duration") ?: 0.0
        if (dur <= 0) return fraction(p.num("ebookProgress")) ?: fraction(p.num("progress"))
        // The listening time first (ABS's own "progress" is worked out from it and can lag; crosspoint-sync 14739e4).
        val audio = p.num("currentTime")?.takeIf { it > 0 }?.let { fraction(it / dur) } ?: fraction(p.num("progress"))
        // Worked out in the book's characters, given back as your reader's percentage (CrossPoint's is by file size).
        audio?.let { a -> runCatching { heardText(session, link, a * dur, dur) }.getOrNull()?.let { return Anchors.charsToReader(link.document, it) } }
        return audio?.let { Anchors.charsToReader(link.document, Anchors.audioToText(it, points(session, link))) }
    }

    // ---- Exact places by listening (4 Dec) ----

    /** The audiobook's files with where each starts, kept a while per item. */
    private val partsCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<AudioAlign.Part>>>()

    private fun parts(session: Session, id: String): List<AudioAlign.Part> {
        partsCache[id]?.takeIf { it.first > System.currentTimeMillis() }?.let { return it.second }
        val media = get(session, "/api/items/${Http.enc(id)}?expanded=1")?.obj("media") ?: return emptyList()
        val b = base(session)
        val tracks = media.arr("tracks")?.objects().orEmpty().mapNotNull { tr ->
            val url = tr.str("contentUrl") ?: return@mapNotNull null
            AudioAlign.Part(if (url.startsWith("http")) url else b + url, tr.num("startOffset") ?: 0.0, tr.num("duration") ?: 0.0)
        }
        val list = tracks.ifEmpty {
            var run = 0.0
            media.arr("audioFiles")?.objects().orEmpty().sortedBy { it.num("index") ?: 0.0 }.mapNotNull { f ->
                val ino = f.idString("ino") ?: return@mapNotNull null
                val d = f.num("duration") ?: 0.0
                AudioAlign.Part("$b/api/items/${Http.enc(id)}/file/${Http.enc(ino)}", run, d).also { run += d }
            }
        }.filter { it.duration > 0 }.sortedBy { it.start }
        partsCache[id] = (System.currentTimeMillis() + 3_600_000) to list
        return list
    }

    private fun audioHeaders(session: Session) = mapOf("Authorization" to "Bearer ${token(session)}")

    /** The book's text for listening, from its EPUB here or on the server; null without one. */
    private fun bookText(session: Session, link: Link): AudioAlign.BookText? {
        val id = link.externalId ?: return null
        val bytes = epub(session, link) ?: return null
        return AudioAlign.bookText("abs|${base(session)}|$id", bytes)
    }

    /** Where you are in the book when listening at [second]: worked out by listening when you've moved on, else null. */
    private fun heardText(session: Session, link: Link, second: Double, dur: Double): Double? {
        val id = link.externalId ?: return null
        // Stopped for an audiobook that looks like another edition, until you pick "Not the right spot?".
        if (Anchors.otherEdition(session, link)) return null
        if (second < 30 || second > dur - 30 || !AudioAlign.due(session, id, "a", second, 20.0)) return null
        val bt = bookText(session, link) ?: return null
        val pts = points(session, link)
        val guess = (Anchors.audioToText(second / dur, pts) * bt.total).toInt()
        val found = AudioAlign.toText(bt, parts(session, id), audioHeaders(session), pts, dur, second, guess) ?: return null
        val share = found.char.toDouble() / bt.total
        if (share <= 0 || share >= 1) return null
        Anchors.addHeard(session, id, Anchors.Anchor(share, second / dur))
        // The words there, to put another edition (Readest's) at the same sentence.
        runCatching { io.github.prithirajn.readync.source.HeardPlaces.remember(link.document, bt.text(found.char, found.char + 160), share) }
        return share
    }

    /** Where in the audiobook (0–1) your exact reading place is, worked out by listening when it has moved on, else null. */
    private fun heardAudio(session: Session, link: Link, f: Double): Double? {
        val id = link.externalId ?: return null
        // CrossPoint's exact place, else KOReader's (while the book is still at its percentage).
        val xpath = ExactPositions.of(link.document)?.first
            ?: io.github.prithirajn.readync.source.KoReadingPlaces.of(link.document, f)?.xpointer ?: return null
        val dur = duration(session, link) ?: return null
        val bytes = epub(session, link) ?: return null
        val bt = AudioAlign.bookText("abs|${base(session)}|$id", bytes) ?: return null
        // The place in this copy of the book: only when it's the same book there (the place lands near the percentage).
        val pos = runCatching { EpubCfi.position(EpubCfi.cached("abs|${base(session)}|$id") { bytes }, xpath) }.getOrNull() ?: return null
        if (kotlin.math.abs(pos.inBook - f) > 0.05) return null
        val n = EpubText.open(bytes)?.size ?: return null
        val char = bt.charIn(pos.chapterIndex, pos.inBook * n - pos.chapterIndex) ?: return null
        if (Anchors.otherEdition(session, link) || !AudioAlign.due(session, id, "t", char.toDouble(), 150.0)) return null
        val pts = points(session, link)
        val guess = Anchors.textToAudio(char.toDouble() / bt.total, pts) * dur
        val found = AudioAlign.toAudio(bt, parts(session, id), audioHeaders(session), pts, dur, char, guess) ?: return null
        val audio = found.second / dur
        if (audio <= 0 || audio >= 1) return null
        Anchors.addHeard(session, id, Anchors.Anchor(char.toDouble() / bt.total, audio))
        return audio
    }

    override fun state(session: Session, link: Link): RemoteState {
        val p = progress(session, link) ?: return RemoteState(null, null)
        if (p.bool("isFinished")) return RemoteState(ReadStatus.FINISHED, 100)
        return RemoteState(ReadStatus.READING, pct(share(session, link, p)))
    }

    override fun position(session: Session, link: Link): RemotePosition? {
        val p = progress(session, link) ?: return null
        val at = (p.long("lastUpdate") ?: 0L) / 1000
        if (at <= 0) return null
        val f = share(session, link, p) ?: return null
        return RemotePosition(if (p.bool("isFinished")) 1.0 else f, p.bool("isFinished"), at)
    }

    private fun patch(session: Session, link: Link, body: JSONObject) {
        val id = link.externalId ?: return
        val r = Http.request("PATCH", base(session) + "/api/me/progress/${Http.enc(id)}", headers(session), body.toString())
        checkAnswer(r, name)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val f = percent.coerceIn(0, 100) / 100.0
        // The listening side through your calibration for this book; the ebook side stays your reading place.
        val audio = (if (percent < 100) runCatching { heardAudio(session, link, f) }.getOrNull() else null) ?: Anchors.textToAudio(Anchors.readerToChars(link.document, f), points(session, link))
        // No isFinished here: with isFinished false, Audiobookshelf ignores the progress.
        val body = JSONObject().put("progress", audio).put("ebookProgress", f)
        duration(session, link)?.let { d -> body.put("duration", d).put("currentTime", (audio * d).coerceIn(0.0, d)) }
        // Audiobookshelf's reader resumes only from a CFI: CrossPoint's exact place, found in its own copy.
        if (percent < 100) {
            val id = link.externalId
            if (id != null) exactIn("abs|${base(session)}|$id", link.document, f) {
                Http.bytes(base(session) + "/api/items/${Http.enc(id)}/ebook", 80_000_000, mapOf("Authorization" to "Bearer ${token(session)}"), 60_000)
            }?.let { body.put("ebookLocation", it.cfi) }
        }
        patch(session, link, body)
    }

    /** The audiobook's chapters and where you're listening, for "Not the right spot?". */
    fun tracks(session: Session, link: Link, withPlace: Boolean = true): Anchors.Tracks? {
        val id = link.externalId ?: return null
        val media = get(session, "/api/items/${Http.enc(id)}?expanded=1")?.obj("media") ?: return null
        val total = (media.num("duration")?.takeIf { it > 0 } ?: media.arr("audioFiles")?.objects()?.sumOf { it.num("duration") ?: 0.0 } ?: 0.0)
        if (total <= 0) return null
        val chapters = media.arr("chapters")?.objects().orEmpty()
        val list = if (chapters.isEmpty()) listOf(Anchors.Track("Whole book", 0L, Math.round(total * 1000)))
            else chapters.mapIndexed { i, c ->
                val s = c.num("start") ?: 0.0
                Anchors.Track(c.str("title") ?: "Chapter ${i + 1}", Math.round(s * 1000), Math.round(((c.num("end") ?: s) - s) * 1000).coerceAtLeast(0))
            }
        val p = if (withPlace) progress(session, link) else null
        return Anchors.Tracks(list, Math.round(total * 1000), p?.num("currentTime")?.let { Math.round(it * 1000) })
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        when (status) {
            ReadStatus.FINISHED -> patch(session, link, JSONObject().put("isFinished", true).put("progress", 1).put("ebookProgress", 1))
            // Read again: unfinished, back at the start (the next progress moves it on).
            ReadStatus.READING -> patch(session, link, JSONObject().put("isFinished", false).put("progress", 0).put("currentTime", 0).put("ebookProgress", 0))
            else -> Unit
        }
    }

    // ---- Books you listen to or read only on Audiobookshelf ----

    override val readsLibrary = true

    /**
     * Your Audiobookshelf listening and reading: every item you've started or finished (its own
     * progress list), with where you are and when. Titles and authors are asked once per item and kept.
     */
    override fun library(session: Session): List<LibraryBook> {
        val me = get(session, "/api/me") ?: return emptyList()
        val progress = me.optJSONArray("mediaProgress").objs()
            .filter { it.textOf("episodeId") == null && it.textOf("libraryItemId") != null }
            .sortedByDescending { it.optLong("lastUpdate") }.take(150)
        val listed = runCatching { get(session, "/api/me/items-in-progress") }.getOrNull()?.optJSONArray("libraryItems").objs()
            .associateBy { it.textOf("id") }
        val info = session.data.optJSONObject("libInfo") ?: JSONObject()
        val out = ArrayList<LibraryBook>()
        for (p in progress) {
            val id = p.textOf("libraryItemId") ?: continue
            val done = p.optBoolean("isFinished")
            val dur = p.numOf("duration") ?: 0.0
            val f = when {
                done -> 1.0
                dur > 0 -> p.numOf("currentTime")?.takeIf { it > 0 }?.let { fraction(it / dur) } ?: fraction(p.numOf("progress"))
                else -> fraction(p.numOf("ebookProgress"))?.takeIf { it > 0 } ?: fraction(p.numOf("progress"))
            }
            if (!done && (f ?: 0.0) <= 0.0) continue
            var known = info.optJSONObject(id)
            if (known == null) {
                val li = listed[id] ?: runCatching { get(session, "/api/items/${Http.enc(id)}") }.getOrNull() ?: continue
                val media = li.optJSONObject("media") ?: continue
                val m = media.optJSONObject("metadata") ?: continue
                val title = m.textOf("title") ?: continue
                val author = m.textOf("authorName") ?: m.optJSONArray("authors").objs().mapNotNull { it.textOf("name") }.joinToString(", ").ifEmpty { null }
                known = JSONObject().put("t", title).put("a", author ?: JSONObject.NULL)
                    .put("audio", (media.numOf("duration") ?: 0.0) > 0 || media.optJSONArray("audioFiles")?.length()?.let { it > 0 } == true)
                info.put(id, known)
            }
            val at = p.optLong("lastUpdate") / 1000
            out += LibraryBook(
                id = id, title = known.optString("t"), author = known.textOf("a"), coverUrl = null,
                status = if (done) ReadStatus.FINISHED else ReadStatus.READING,
                fraction = f, updatedAt = at, keys = setOf("abs:$id"),
                finishedAt = if (done) (p.optLong("finishedAt") / 1000).takeIf { it > 0 } ?: at else null,
                startedAt = (p.optLong("startedAt") / 1000).takeIf { it > 0 },
                mediaKind = if (known.optBoolean("audio")) "audiobook" else "ebook",
            )
        }
        session.put("libInfo", info)
        return out
    }
}
