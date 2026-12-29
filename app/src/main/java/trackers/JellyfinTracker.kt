package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.source.EpubText
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.bool
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONObject

/**
 * Jellyfin's book library (ebooks and audiobooks it serves): your place both ways, as Jellyfin's
 * played percentage. For an audiobook, places go through its chapters and the places found by
 * listening, as on Audiobookshelf, all worked out on this phone. Signed in once with your Jellyfin
 * username and password; only the session token Jellyfin gives is kept.
 */
object JellyfinTracker : MediaBrowserServer("jellyfin", "Jellyfin", isEmby = false)

/**
 * Emby (emby.media), the server Jellyfin grew out of: the same sign-in, items and user data, with
 * its own authorization header and its older resume route. Ebooks and audiobooks in its libraries.
 */
object EmbyTracker : MediaBrowserServer("emby", "Emby", isEmby = true)

/** Jellyfin and Emby: one API, kept apart where they differ. */
open class MediaBrowserServer(override val id: String, override val name: String, private val isEmby: Boolean) : Tracker {
    override val signInKind = SignInKind.SERVER
    override val beta = true
    override val betaNote = if (isEmby) "Beta: Emby 4.7 or newer." else "Beta: follows crosspoint-sync's Jellyfin connection, which needs Jellyfin 12 or newer."
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val hint = "Syncs your place with your $name book library"
    override val bringsPositions = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://$id.example.com",
        userLabel = "Username",
        secretLabel = "Password",
        help = "Your $name server's address and your $name sign-in. Books in its Books libraries are matched by title and author.",
        keptNote = "Your password is used once to sign in. Only the session token is kept, encrypted; sign it out under Devices in $name to cut this off.",
    )

    private val CLIENT = "Readync"

    private fun base(session: Session) = session.data.str("server") ?: throw AuthException("Link $name again")
    private fun user(session: Session) = session.data.str("userId") ?: throw AuthException("Link $name again")
    private fun headers(session: Session): Map<String, String> {
        val token = session.data.str("token") ?: ""
        return if (isEmby) mapOf("X-Emby-Token" to token, "Content-Type" to "application/json", "Accept" to "application/json")
        else mapOf("Authorization" to "MediaBrowser Token=\"$token\"", "Content-Type" to "application/json", "Accept" to "application/json")
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        val device = md5Hex("$b\n$user")
        val auth = "MediaBrowser Client=\"$CLIENT\", Device=\"$CLIENT\", DeviceId=\"$device\", Version=\"1.0\""
        val r = Http.request("POST", "$b/Users/AuthenticateByName",
            mapOf((if (isEmby) "X-Emby-Authorization" else "Authorization") to auth, "Content-Type" to "application/json", "Accept" to "application/json"),
            JSONObject().put("Username", user).put("Pw", secret).toString())
        if (r.code == 401 || r.code == 403) throw ServiceException("$name didn't accept that username and password")
        if (r.code == 400) throw ServiceException("$name refused the sign-in (check the address" + (if (isEmby) ")" else "; Jellyfin 12 or newer is needed)"))
        if (!r.ok) throw ServiceException("The server answered HTTP ${r.code}; is that your $name address?")
        val o = jsonOrNull(r.body)
        val token = o?.str("AccessToken") ?: throw ServiceException("$name gave no session")
        val uid = o.obj("User")?.str("Id") ?: throw ServiceException("$name gave no session")
        val s = Session(JSONObject().put("server", b).put("token", token).put("userId", uid).toString())
        if (!isEmby) {
            val info = Http.request("GET", "$b/System/Info", headers(s))
            val major = jsonOrNull(info.body)?.str("Version")?.substringBefore('.')?.toIntOrNull()
            if (major != null && major < 12) throw ServiceException("This needs Jellyfin 12 or newer (the server is ${jsonOrNull(info.body)?.str("Version")})")
        }
        return SignInResult(s.encode(), "$user @ ${b.removePrefix("https://").removePrefix("http://")}")
    }

    private fun get(session: Session, path: String): JSONObject? {
        val r = Http.request("GET", base(session) + path, headers(session), timeoutMs = 30_000)
        if (r.code == 404) return null
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)
    }

    private fun author(item: JSONObject): String? {
        val writers = item.arr("People")?.objects()?.filter { p ->
            listOfNotNull(p.str("Type"), p.str("Role")).any { it.lowercase().let { k -> "writer" in k || "author" in k } }
        }?.mapNotNull { it.str("Name") }.orEmpty()
        if (writers.isNotEmpty()) return writers.joinToString(", ")
        return item.arr("Artists")?.optString(0)?.takeIf { it.isNotBlank() }
    }

    private fun books(o: JSONObject?): List<RemoteBook> =
        o?.arr("Items")?.objects()?.mapNotNull { item ->
            val id = item.idString("Id") ?: return@mapNotNull null
            val title = item.str("Name") ?: return@mapNotNull null
            // Its length (in ticks) rides along as the match's second id.
            RemoteBook(id, title, author(item), uuid = item.num("RunTimeTicks")?.takeIf { it > 0 }?.toLong()?.toString(),
                year = item.num("ProductionYear")?.toInt())
        } ?: emptyList()

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> =
        books(get(session, "/Users/${Http.enc(user(session))}/Items?Recursive=true&IncludeItemTypes=Book&SearchTerm=${Http.enc(title)}&Fields=People,RunTimeTicks&Limit=25"))

    override fun shelfCandidates(session: Session): List<RemoteBook> =
        books(get(session, if (isEmby) "/Users/${Http.enc(user(session))}/Items/Resume?IncludeItemTypes=Book&Fields=People,RunTimeTicks&Limit=50"
            else "/UserItems/Resume?UserId=${Http.enc(user(session))}&IncludeItemTypes=Book&Fields=People,RunTimeTicks&Limit=50"))

    private fun itemPath(session: Session, link: Link) = "/Users/${Http.enc(user(session))}/Items/${Http.enc(link.externalId ?: "")}"

    private fun ticks(session: Session, link: Link): Long? =
        link.externalUuid?.toLongOrNull()?.takeIf { it > 0 }
            ?: get(session, itemPath(session, link) + "?Fields=RunTimeTicks")?.num("RunTimeTicks")?.toLong()?.takeIf { it > 0 }

    private fun userData(session: Session, link: Link): JSONObject? = get(session, itemPath(session, link) + "/UserData")

    private fun share(session: Session, link: Link, ud: JSONObject): Double? {
        val played = fraction(ud.num("PlayedPercentage"), hundred = true)
            ?: ud.num("PlaybackPositionTicks")?.let { t -> ticks(session, link)?.let { fraction(t / it) } }
        val book = runCatching { item(session, link) }.getOrNull()?.takeIf { it.audio && it.seconds > 0 } ?: return played
        // An audiobook: the listening time first, then where that is in the book.
        val audio = ud.num("PlaybackPositionTicks")?.takeIf { it > 0 }?.let { fraction(it / TICKS_PER_SECOND / book.seconds) } ?: played ?: return null
        runCatching { heardText(session, link, audio * book.seconds, book.seconds) }.getOrNull()?.let { return Anchors.charsToReader(link.document, it) }
        return runCatching { Anchors.charsToReader(link.document, Anchors.audioToText(audio, points(session, link))) }.getOrDefault(audio)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val ud = userData(session, link) ?: return RemoteState(null, null)
        if (ud.bool("Played")) return RemoteState(ReadStatus.FINISHED, 100)
        return RemoteState(ReadStatus.READING, pct(share(session, link, ud)))
    }

    override fun position(session: Session, link: Link): RemotePosition? {
        val ud = userData(session, link) ?: return null
        // No time, no trust: a position without one could be anything.
        val at = isoSeconds(ud.opt("LastPlayedDate")).takeIf { it > 0 } ?: return null
        val f = share(session, link, ud) ?: 0.0
        val done = ud.bool("Played") || f >= 0.999
        return RemotePosition(if (done) 1.0 else f, done, at)
    }

    private fun post(session: Session, link: Link, f: Double, finished: Boolean) {
        val body = JSONObject()
            .put("PlayedPercentage", if (finished) 100.0 else f * 100)
            .put("Played", finished)
            .put("LastPlayedDate", java.time.Instant.now().toString())
        ticks(session, link)?.let { body.put("PlaybackPositionTicks", Math.round((if (finished) 1.0 else f) * it)) }
        val r = Http.request("POST", base(session) + itemPath(session, link) + "/UserData", headers(session), body.toString())
        checkAnswer(r, name, authOn403 = false)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val f = percent.coerceIn(0, 100) / 100.0
        val book = runCatching { item(session, link) }.getOrNull()?.takeIf { it.audio && it.seconds > 0 }
        // For an audiobook, the listening place for your reading one; an ebook keeps your reading place.
        val sent = if (book == null || percent >= 100) f
            else runCatching { heardAudio(session, link, f) }.getOrNull() ?: runCatching { Anchors.textToAudio(Anchors.readerToChars(link.document, f), points(session, link)) }.getOrDefault(f)
        post(session, link, sent, false)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        when (status) {
            ReadStatus.FINISHED -> post(session, link, 1.0, true)
            ReadStatus.READING -> post(session, link, 0.0, false)
            else -> Unit
        }
    }

    // ---- Audiobooks: chapter by chapter and by listening, as on Audiobookshelf (15 Dec) ----

    private val TICKS_PER_SECOND = 10_000_000.0

    /** What's needed of an item for listening: whether it's an audiobook, its length (s) and its chapters (name, start in s). */
    private class Item(val audio: Boolean, val seconds: Double, val chapters: List<Pair<String, Double>>, val until: Long)

    /** Kept an hour per server and item. */
    private val itemCache = java.util.concurrent.ConcurrentHashMap<String, Item>()

    private fun item(session: Session, link: Link): Item? {
        val id = link.externalId ?: return null
        val key = "${base(session)}|$id"
        itemCache[key]?.takeIf { it.until > System.currentTimeMillis() }?.let { return it }
        val o = get(session, itemPath(session, link) + "?Fields=RunTimeTicks,Chapters") ?: return null
        val audio = o.str("Type") == "AudioBook" || o.str("MediaType") == "Audio"
        val seconds = (o.num("RunTimeTicks") ?: 0.0) / TICKS_PER_SECOND
        val chapters = o.arr("Chapters")?.objects().orEmpty().mapIndexed { i, c ->
            (c.str("Name")?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}") to (c.num("StartPositionTicks") ?: 0.0) / TICKS_PER_SECOND
        }.filter { it.second >= 0 && it.second < seconds }.sortedBy { it.second }
        return Item(audio, seconds, chapters, System.currentTimeMillis() + 3_600_000).also { itemCache[key] = it }
    }

    /** The audiobook's chapters (from its file) and where you're listening, for "Not the right spot?"; null for an ebook. */
    fun tracks(session: Session, link: Link, withPlace: Boolean = true): Anchors.Tracks? {
        val book = item(session, link)?.takeIf { it.audio && it.seconds > 0 } ?: return null
        val totalMs = Math.round(book.seconds * 1000)
        val list = if (book.chapters.isEmpty()) listOf(Anchors.Track("Whole book", 0L, totalMs))
            else book.chapters.mapIndexed { i, (n, start) ->
                val end = book.chapters.getOrNull(i + 1)?.second ?: book.seconds
                Anchors.Track(n, Math.round(start * 1000), Math.round((end - start) * 1000).coerceAtLeast(0))
            }
        val at = if (withPlace) userData(session, link)?.num("PlaybackPositionTicks")?.let { Math.round(it / 10_000) } else null
        return Anchors.Tracks(list, totalMs, at)
    }

    /** The book's EPUB: only the copy kept on this phone (Jellyfin's audiobook items carry none). */
    fun epub(link: Link): ByteArray? = Anchors.phoneCopy(link.document)

    private fun points(session: Session, link: Link): List<Anchors.Anchor> {
        Anchors.ensureChapters(session, link, tracks = { tracks(session, link, withPlace = false) }, epub = { epub(link) })
        return Anchors.points(session, link)
    }

    /**
     * The audiobook's file, as it is on the server: the static stream answers range requests, so
     * only the 90 seconds listened to are fetched. Jellyfin and Emby keep an audiobook item to one file.
     */
    private fun parts(session: Session, link: Link): List<AudioAlign.Part> {
        val id = link.externalId ?: return emptyList()
        val book = item(session, link)?.takeIf { it.audio && it.seconds > 0 } ?: return emptyList()
        return listOf(AudioAlign.Part("${base(session)}/Audio/${Http.enc(id)}/stream?static=true", 0.0, book.seconds))
    }

    /** Only the sign-in for the audio itself (the JSON ones would confuse a media request). */
    private fun audioHeaders(session: Session): Map<String, String> = headers(session).filterKeys { it != "Content-Type" && it != "Accept" }

    private fun textKey(session: Session, link: Link) = "$id|${base(session)}|${link.externalId}"

    /** Where you are in the book when listening at [second]: worked out by listening when you've moved on, else null. */
    private fun heardText(session: Session, link: Link, second: Double, dur: Double): Double? {
        val id = link.externalId ?: return null
        if (Anchors.otherEdition(session, link)) return null
        if (second < 30 || second > dur - 30 || !AudioAlign.due(session, id, "a", second, 20.0)) return null
        val bytes = epub(link) ?: return null
        val bt = AudioAlign.bookText(textKey(session, link), bytes) ?: return null
        val pts = points(session, link)
        val guess = (Anchors.audioToText(second / dur, pts) * bt.total).toInt()
        val found = AudioAlign.toText(bt, parts(session, link), audioHeaders(session), pts, dur, second, guess) ?: return null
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
        val dur = item(session, link)?.takeIf { it.audio }?.seconds?.takeIf { it > 0 } ?: return null
        val bytes = epub(link) ?: return null
        val key = textKey(session, link)
        val bt = AudioAlign.bookText(key, bytes) ?: return null
        // The place in this copy of the book: only when it's the same book there (the place lands near the percentage).
        val pos = runCatching { EpubCfi.position(EpubCfi.cached(key) { bytes }, xpath) }.getOrNull() ?: return null
        if (kotlin.math.abs(pos.inBook - f) > 0.05) return null
        val n = EpubText.open(bytes)?.size ?: return null
        val char = bt.charIn(pos.chapterIndex, pos.inBook * n - pos.chapterIndex) ?: return null
        if (Anchors.otherEdition(session, link) || !AudioAlign.due(session, id, "t", char.toDouble(), 150.0)) return null
        val pts = points(session, link)
        val guess = Anchors.textToAudio(char.toDouble() / bt.total, pts) * dur
        val found = AudioAlign.toAudio(bt, parts(session, link), audioHeaders(session), pts, dur, char, guess) ?: return null
        val audio = found.second / dur
        if (audio <= 0 || audio >= 1) return null
        Anchors.addHeard(session, id, Anchors.Anchor(char.toDouble() / bt.total, audio))
        return audio
    }

    // ---- Books you read or listen to only on Jellyfin ----

    override val readsLibrary = true

    /** Your books and audiobooks being read or played through, with where you are. */
    override fun library(session: Session): List<LibraryBook> {
        val q = "/Users/${Http.enc(user(session))}/Items?Recursive=true&IncludeItemTypes=Book,AudioBook&Fields=People,RunTimeTicks,UserData&EnableUserData=true&SortBy=DatePlayed&SortOrder=Descending&Limit=100"
        val items = (get(session, "$q&Filters=IsResumable")?.optJSONArray("Items").objs() +
            get(session, "$q&Filters=IsPlayed")?.optJSONArray("Items").objs()).distinctBy { it.textOf("Id") }
        return items.mapNotNull { item ->
            val id = item.textOf("Id") ?: return@mapNotNull null
            val title = item.textOf("Name") ?: return@mapNotNull null
            val ud = item.optJSONObject("UserData") ?: return@mapNotNull null
            val done = ud.optBoolean("Played")
            val ticks = item.numOf("RunTimeTicks") ?: 0.0
            val f = if (done) 1.0 else fraction(ud.numOf("PlayedPercentage"), hundred = true)
                ?: ud.numOf("PlaybackPositionTicks")?.takeIf { ticks > 0 }?.let { fraction(it / ticks) }
            if (!done && (f ?: 0.0) <= 0.0) return@mapNotNull null
            val at = isoSeconds(ud.opt("LastPlayedDate"))
            LibraryBook(
                id = id, title = title, author = author(item), coverUrl = null,
                status = if (done || (f ?: 0.0) >= 0.999) ReadStatus.FINISHED else ReadStatus.READING,
                fraction = f, updatedAt = at, keys = setOf("${this.id}:$id"),
                finishedAt = if (done) at.takeIf { it > 0 } else null,
                mediaKind = if (item.textOf("Type") == "AudioBook") "audiobook" else "ebook",
            )
        }
    }
}
