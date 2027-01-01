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
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * BookOrbit (bookorbit, a self-hosted library with a web reader): your place both ways, through
 * the REST API its own reader uses (/api/v1). Books are matched by title and author; progress is
 * kept per EPUB file there. CrossPoint books also send KOReader's exact place, which BookOrbit
 * keeps for its KOReader devices. A finished book is marked Read. An audiobook there, on its own or
 * beside the ebook, gets your place too (its time), and where you listened comes back.
 *
 * Signed in with a BookOrbit API key (BookOrbit 3.8+, sent as X-Api-Key: no password kept, no
 * sign-in to renew), or with your username and password once, keeping only the refresh token it
 * gives (as a "native" app), renewed as it's used. (After crosspoint-sync d2475d9.)
 */
object BookOrbitTracker : Tracker {
    override val id = "bookorbit"
    override val highlightsKeyedById = true
    override val name = "BookOrbit"
    override val signInKind = SignInKind.SERVER
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Added as highlights in BookOrbit's own copy of the book, at their exact place, with your notes."
    override val oneEntryPerHighlight = true
    override val updatesHighlights = true

    /** Highlights made in BookOrbit (its web reader, KOReader, Kobo) come here too, with their notes. */
    override val bringsHighlights = true
    override val highlightsForOwnBooks = true

    override fun highlights(session: Session, link: Link): List<Clipping> {
        val bookId = link.externalId ?: return emptyList()
        val r = call(session, "GET", "/books/${Http.enc(bookId)}/annotations")
        if (r.code == 404) return emptyList()
        check(r)
        return jsonArrayOrNull(r.body)?.objects().orEmpty().mapNotNull { a ->
            val id = a.idString("id") ?: return@mapNotNull null
            // A note on a comic or PDF page has no words: nothing to keep as a highlight.
            val text = a.str("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val at = isoSeconds(a.opt("highlightedAt")).takeIf { it > 0 } ?: isoSeconds(a.opt("createdAt"))
            Clipping(
                id = "bookorbit:$id", document = link.document, text = text,
                note = a.str("note")?.trim()?.takeIf { it.isNotEmpty() },
                chapter = a.str("chapterTitle")?.takeIf { it.isNotBlank() },
                createdAt = at.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000),
            )
        }
    }
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Your own server: nothing is shared."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.PAUSED, ReadStatus.FINISHED, ReadStatus.DNF)
    override val hint = "Syncs your place both ways with your BookOrbit library"
    override val bringsPositions = true
    override val serverLogin = ServerLogin(
        serverPlaceholder = "https://books.example.com",
        userLabel = "Username (leave empty with an API key)",
        secretLabel = "API key or password",
        help = "Your BookOrbit server's address, then an API key (BookOrbit 3.8+: Settings › API keys, with Read and write access) with the username left empty, or your username and password.",
        keptNote = "An API key is kept encrypted on this phone. A password is used once to sign in; only BookOrbit's sign-in token is kept.",
        userOptional = true,
    )

    private fun api(session: Session) = (session.data.str("server") ?: throw AuthException("Link BookOrbit again")) + "/api/v1"
    private val json = mapOf("Content-Type" to "application/json", "Accept" to "application/json")

    private fun keep(session: Session, o: JSONObject) {
        val access = o.str("accessToken") ?: throw ServiceException("BookOrbit gave no sign-in token")
        session.put("access", access)
        o.str("refreshToken")?.let { session.put("refresh", it) }
        val exp = isoSeconds(o.opt("accessTokenExpiresAt")).takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 + 600)
        session.put("expires", exp)
    }

    override fun signInWithServer(server: String, user: String, secret: String): SignInResult {
        val b = serverBase(server)
        // An API key (bok_…) works whether or not a username was typed too.
        if (user.isBlank() || secret.trim().startsWith("bok_")) {
            // An API key: checked against the account it belongs to, and kept as it is.
            val key = secret.trim()
            val r = Http.request("GET", "$b/api/v1/auth/me", json + ("X-Api-Key" to key))
            if (r.code == 401 || r.code == 403) throw ServiceException("BookOrbit didn't accept that API key (keys need BookOrbit 3.8 or newer)")
            if (r.code == 429) throw ServiceException(TOO_MANY)
            if (!r.ok) throw ServiceException("The server answered HTTP ${r.code}; is that your BookOrbit address?")
            val me = jsonOrNull(r.body)?.str("username") ?: throw ServiceException("BookOrbit gave no account for that key")
            val s = Session(JSONObject().put("server", b).put("key", key).put("user", me).toString())
            return SignInResult(s.encode(), "$me @ ${b.removePrefix("https://").removePrefix("http://")} (API key)")
        }
        val s = Session(JSONObject().put("server", b).put("user", user.trim()).toString())
        val body = JSONObject().put("username", user).put("password", secret).put("clientKind", "native").put("deviceLabel", "Readync")
        var r = Http.request("POST", "$b/api/v1/auth/login", json, body.toString())
        // Older servers refuse the native-app fields: once more without them.
        if (r.code == 400 && r.body.contains("should not exist")) {
            r = Http.request("POST", "$b/api/v1/auth/login", json, JSONObject().put("username", user).put("password", secret).toString())
        }
        if (r.code == 401 || r.code == 403) throw ServiceException("BookOrbit didn't accept that username and password")
        if (r.code == 429) throw ServiceException(TOO_MANY)
        if (!r.ok) throw ServiceException("The server answered HTTP ${r.code}; is that your BookOrbit address?")
        keep(s, jsonOrNull(r.body) ?: throw ServiceException("BookOrbit gave no sign-in token"))
        if (s.data.str("refresh") == null) throw ServiceException("This BookOrbit server doesn't give apps a lasting sign-in; update BookOrbit and try again")
        return SignInResult(s.encode(), "$user @ ${b.removePrefix("https://").removePrefix("http://")}")
    }

    private const val TOO_MANY = "BookOrbit is turning away sign-ins for a moment (too many tries). Wait a minute and try again."

    /** How this session signs its calls: its API key, else its sign-in token. */
    private fun auth(session: Session): Pair<String, String> =
        session.data.str("key")?.let { "X-Api-Key" to it } ?: ("Authorization" to "Bearer ${token(session)}")

    /**
     * The newest sign-in tokens for each account, shared by every copy of its session in this app.
     * BookOrbit hands out a new refresh token each time one is used, and an old one used again
     * (after 30 seconds) signs the whole session out. So a sync, the book page and an import running
     * side by side, each with its own copy, all use the newest, and only one renews at a time.
     */
    private class Tokens(val refresh: String, val access: String, val expires: Long, val from: Set<String>)
    private val newest = HashMap<String, Tokens>()

    private fun account(session: Session) = "${session.data.str("server")}|${session.data.str("user") ?: ""}"

    private fun token(session: Session): String = synchronized(newest) {
        val now = System.currentTimeMillis() / 1000
        val mine = session.data.str("refresh") ?: throw AuthException("Sign in to BookOrbit again")
        // Another copy of this session renewed it already: take its tokens.
        newest[account(session)]?.takeIf { it.refresh != mine && mine in it.from }?.let { t ->
            session.put("refresh", t.refresh); session.put("access", t.access); session.put("expires", t.expires)
        }
        val exp = session.data.optLong("expires", 0)
        session.data.str("access")?.takeIf { exp - 60 > now }?.let { return it }
        val refresh = session.data.str("refresh")!!
        val r = Http.request("POST", api(session) + "/auth/refresh", json, JSONObject().put("refreshToken", refresh).toString())
        if (r.code in 400..403) throw AuthException("BookOrbit's sign-in expired. Link it again.")
        check(r)
        keep(session, jsonOrNull(r.body) ?: throw ServiceException("BookOrbit gave no sign-in token"))
        val earlier = newest[account(session)]?.takeIf { refresh == it.refresh || refresh in it.from }?.from.orEmpty()
        newest[account(session)] = Tokens(session.data.str("refresh")!!, session.data.str("access")!!, session.data.optLong("expires"), (earlier + refresh).toList().takeLast(20).toSet())
        session.data.str("access")!!
    }

    private fun call(session: Session, method: String, path: String, body: Any? = null): HttpResponse {
        session.data.str("key")?.let { key ->
            return Http.request(method, api(session) + path, json + ("X-Api-Key" to key), body?.toString(), timeoutMs = 30_000)
        }
        val r = Http.request(method, api(session) + path, json + ("Authorization" to "Bearer ${token(session)}"), body?.toString(), timeoutMs = 30_000)
        if (r.code != 401) return r
        // A token cut short on the server: renewed once.
        session.put("expires", 0)
        return Http.request(method, api(session) + path, json + ("Authorization" to "Bearer ${token(session)}"), body?.toString(), timeoutMs = 30_000)
    }

    /**
     * BookOrbit's answer checked. A 401 is the sign-in; a 403 only when BookOrbit tags it as the API
     * key's (errorCode API_KEY…): a plain 403 is one library or book this account can't see, so it
     * fails that book alone instead of asking you to sign in again. (crosspoint-sync 6d2ce2f.)
     */
    private fun check(r: HttpResponse) {
        if (r.code == 403 && jsonOrNull(r.body)?.str("errorCode")?.startsWith("API_KEY") != true) {
            throw ServiceException("BookOrbit: no access to this book for your account")
        }
        checkAnswer(r, name)
    }

    /** A 404 that means the server has no such route (an older BookOrbit), not a missing book. */
    private fun noRoute(r: HttpResponse) = r.code == 404 && (jsonOrNull(r.body)?.str("message")?.startsWith("Cannot ") == true)

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> {
        val r = call(session, "GET", "/books/search?q=${Http.enc(title.take(500))}&limit=20")
        check(r)
        return (jsonArrayOrNull(r.body)?.objects() ?: emptyList()).mapNotNull { b ->
            val id = b.idString("id") ?: return@mapNotNull null
            val t = b.str("title") ?: return@mapNotNull null
            val formats = b.arr("formats")?.let { f -> (0 until f.length()).map { f.optString(it) } }.orEmpty()
            val text = formats.any { textFile(it) }
            val audio = formats.any { audioFile(it) }
            // Neither: a PDF or a comic, whose place can't be kept from here.
            if (formats.isNotEmpty() && !text && !audio) return@mapNotNull null
            val authors = b.arr("authors")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty()
            RemoteBook(
                id, t, authors.joinToString(", ").ifEmpty { null },
                kinds = listOfNotNull("Ebook".takeIf { text }, "Audiobook".takeIf { audio }, "Read-along".takeIf { b.optBoolean("hasReadAlong") }),
                audioOnly = audio && !text, series = b.str("seriesName"), library = b.str("libraryName"),
            )
            // The same title several times: the copy with the most in it first, an audiobook alone last.
        }.sortedWith(compareBy<RemoteBook> { it.audioOnly }.thenByDescending { it.kinds.size })
    }

    /** The first results' covers, years, lengths and narrators: two copies of a book looked the same (31 Dec, Binti). */
    override fun describe(session: Session, books: List<RemoteBook>): List<RemoteBook> {
        val first = books.take(DESCRIBED)
        if (first.isEmpty()) return books
        // Signed in once before the calls go side by side.
        val auth = auth(session)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(first.size, 6))
        try {
            val jobs = first.map { b -> pool.submit<RemoteBook> { runCatching { described(session, b, auth) }.getOrDefault(b) } }
            return jobs.mapIndexed { i, j -> runCatching { j.get(20, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(first[i]) } + books.drop(DESCRIBED)
        } finally { pool.shutdownNow() }
    }

    private const val DESCRIBED = 12

    private fun described(session: Session, b: RemoteBook, auth: Pair<String, String>): RemoteBook {
        val o = detail(session, b.id) ?: return b
        val audio = o.obj("audioMetadata")
        val series = o.str("seriesName")?.let { s -> o.num("seriesIndex")?.let { n -> "$s #${if (n % 1.0 == 0.0) n.toInt().toString() else n.toString()}" } ?: s }
        val length = audioTracks(o.arr("files")?.objects().orEmpty()).sumOf { it.second }.takeIf { it > 0 } ?: audio?.num("durationSeconds")
        val cover = io.github.prithirajn.readync.source.BookCopies.appContext?.let { ctx ->
            val dir = java.io.File(ctx.cacheDir, "match-covers").apply { mkdirs() }
            val f = java.io.File(dir, md5Hex("${api(session)}|${b.id}|${o.str("updatedAt")}") + ".jpg")
            if (f.length() > 0L) f else Http.bytes(api(session) + "/books/${Http.enc(b.id)}/thumbnail", 2_000_000, mapOf(auth), 15_000)?.takeIf { it.size > 100 }?.let { f.writeBytes(it); f }
        }
        return b.copy(
            year = o.num("publishedYear")?.toInt()?.takeIf { it > 0 }, pages = o.num("pageCount")?.toInt()?.takeIf { it > 0 },
            series = series ?: b.series, minutes = length?.let { Math.round(it / 60).toInt() },
            narrator = audio?.arr("narrators")?.objects()?.mapNotNull { it.str("name") }?.take(3)?.joinToString(", ")?.ifEmpty { null },
            coverFile = cover?.path,
        )
    }

    /** A book's own page there, kept a minute (its files, chapters and details are read from it one after another). */
    private val details = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, JSONObject>>()

    private fun detail(session: Session, bookId: String): JSONObject? {
        val key = "${api(session)}|${session.data.str("user")}|$bookId"
        val now = System.currentTimeMillis()
        details[key]?.takeIf { it.first > now }?.let { return it.second }
        val r = call(session, "GET", "/books/${Http.enc(bookId)}")
        if (r.code == 404) return null
        check(r)
        val o = jsonOrNull(r.body) ?: return null
        details.entries.removeAll { it.value.first <= now }
        details[key] = (now + 60_000) to o
        return o
    }

    /**
     * An EPUB, or a KEPUB: BookOrbit lists Kobo's kind apart ("kepub"), and takes places and highlights in it
     * the same way (29 Dec, a report: "This book has no EPUB in BookOrbit" for one whose highlights came from there).
     */
    internal fun textFile(format: String?) = format.equals("epub", true) || format.equals("kepub", true)

    /** The files picked, by book. "files" held the ones picked before 5.27.4, some of them read-alongs: looked up again. */
    private const val FILES = "epubs"

    /**
     * A read-along EPUB carries its audio (often too big to be the one): only when there's nothing else.
     * Then the primary file, else the smallest (crosspoint-sync 525ccbb). BookOrbit describes the overlay
     * of every EPUB it has looked into, {"available": false} too, so only an available one counts (ba846cc).
     */
    internal fun pickEpub(epubs: List<JSONObject>): JSONObject? {
        val plain = epubs.filter {
            it.opt("mediaOverlay") != true && it.optJSONObject("mediaOverlay")?.optBoolean("available") != true &&
                !(it.str("filename") ?: "").lowercase().endsWith(".readaloud.epub")
        }
        val pool = plain.ifEmpty { epubs }
        // A plain EPUB before Kobo's own kind, when a book has both.
        val epub = pool.filterNot { it.str("format").equals("kepub", true) }.ifEmpty { pool }
        return epub.firstOrNull { it.str("role") == "primary" } ?: epub.minByOrNull { it.optLong("sizeBytes", Long.MAX_VALUE) }
    }

    /** The book's EPUB file (progress is kept per file there): its main one first. Remembered. */
    private fun fileId(session: Session, link: Link): String? {
        val bookId = link.externalId ?: return null
        val files = session.data.optJSONObject(FILES) ?: JSONObject()
        files.str(bookId)?.let { return it }
        val r = call(session, "GET", "/books/${Http.enc(bookId)}")
        if (r.code == 404) return null
        check(r)
        val epubs = jsonOrNull(r.body)?.arr("files")?.objects()?.filter { textFile(it.str("format")) && it.idString("id") != null }.orEmpty()
        val chosen = pickEpub(epubs)?.idString("id") ?: return null
        session.put(FILES, files.put(bookId, chosen))
        return chosen
    }

    /**
     * What KOReader may know this book's file by on a KOSync server: the MD5 of its file name and, with
     * [bytes] and a file that isn't too big, of the file itself ("Binary", KOReader's own default).
     */
    internal fun koreaderIds(session: Session, bookId: String, bytes: Boolean, patterns: List<String> = emptyList()): List<String> {
        val r = call(session, "GET", "/books/${Http.enc(bookId)}")
        if (r.code == 404) return emptyList()
        check(r)
        val book = jsonOrNull(r.body) ?: return emptyList()
        val f = pickEpub(book.arr("files")?.objects()?.filter { textFile(it.str("format")) && it.idString("id") != null }.orEmpty()) ?: return emptyList()
        val out = ArrayList<String>()
        // The name its KOReader plugin gives the file on the reader, which isn't the one BookOrbit keeps it under.
        BookOrbitNames.forBook(book, f, patterns).forEach { out += md5Hex(it) }
        f.str("filename")?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }?.let { out += md5Hex(it) }
        if (bytes && f.optLong("sizeBytes", 0L) <= KOREADER_ID_MAX) Http.bytes(api(session) + "/books/files/${Http.enc(f.idString("id")!!)}/serve", KOREADER_ID_MAX, mapOf(auth(session)), 60_000)?.let { b ->
            out += io.github.prithirajn.readync.source.EpubText.partialMd5(b.size.toLong()) { o, n -> b.copyOfRange(o.toInt(), o.toInt() + n) }
        }
        return out
    }
    private const val KOREADER_ID_MAX = 30_000_000

    /** How this account's KOReader files are named: its own pattern and each reader's. None when BookOrbit won't say (an API key without that permission). */
    internal fun koreaderPatterns(session: Session): List<String> {
        fun get(path: String) = runCatching { call(session, "GET", path).takeIf { it.ok }?.body }.getOrNull()
        val own = get("/koreader/file-naming-pattern")?.let { jsonOrNull(it)?.str("pattern") }
        val each = get("/koreader/devices")?.let { runCatching { JSONArray(it) }.getOrNull() }.objs()
            .flatMap { d -> listOf("seriesFileNamingPattern", "standaloneFileNamingPattern", "fileNamingPattern").map { d.str(it) } }
        return (each + own).mapNotNull { it?.trim()?.takeIf { p -> p.isNotEmpty() } }.distinct().take(8)
    }

    /** Where the ebook is there, when that was saved (unix seconds), and the exact spot when it has one. */
    private class TextPlace(val fraction: Double, val at: Long, val cfi: String?)

    private fun fileProgress(session: Session, file: String): TextPlace? {
        val r = call(session, "GET", "/reading-progress?fileId=${Http.enc(file)}")
        val row: JSONObject? = if (noRoute(r)) {
            val old = call(session, "GET", "/books/files/${Http.enc(file)}/progress")
            if (old.code == 404) return null
            check(old)
            jsonOrNull(old.body)
        } else {
            check(r)
            jsonOrNull(r.body)?.arr("items")?.optJSONObject(0)?.let { e ->
                JSONObject().put("percentage", e.opt("percentage")).put("updatedAt", e.opt("updatedAt")).put("textUpdatedAt", e.obj("text")?.opt("updatedAt")).put("cfi", e.obj("text")?.opt("cfi"))
            }
        }
        row ?: return null
        val p = fraction(row.num("percentage"), hundred = true) ?: return null
        val at = isoSeconds(row.opt("textUpdatedAt")).takeIf { it > 0 } ?: isoSeconds(row.opt("updatedAt"))
        return TextPlace(p, at, row.str("cfi"))
    }

    /**
     * The book's file and its progress. Merging duplicates in BookOrbit deletes one copy's file, so a
     * remembered file that's gone is looked up again from the book once (crosspoint-sync 6d2ce2f).
     */
    private fun fileWithProgress(session: Session, link: Link): Pair<String, TextPlace?>? {
        val file = fileId(session, link) ?: return null
        val first = runCatching { fileProgress(session, file) }
        val gone = first.exceptionOrNull()?.message?.contains("404") == true
        if (!gone) return file to first.getOrThrow()
        val bookId = link.externalId ?: return null
        session.put(FILES, (session.data.optJSONObject(FILES) ?: JSONObject()).apply { remove(bookId) })
        session.put(COPIES, (session.data.optJSONObject(COPIES) ?: JSONObject()).apply { remove(bookId) })
        details.clear()
        val again = fileId(session, link) ?: return null
        if (again == file) first.getOrThrow()
        return again to fileProgress(session, again)
    }

    override fun state(session: Session, link: Link): RemoteState {
        val (p, _) = place(session, link) ?: return RemoteState(null, null)
        return RemoteState(if (p >= 0.999) ReadStatus.FINISHED else ReadStatus.READING, pct(p))
    }

    override fun position(session: Session, link: Link): RemotePosition? {
        val (p, at) = place(session, link) ?: return null
        if (at <= 0) return null
        return RemotePosition(p, p >= 0.999, at)
    }

    private fun put(session: Session, link: Link, percent: Int) {
        val copy = copy(session, link)
        val file = fileId(session, link)
        if (file == null) {
            if (copy == null || copy.audio.isEmpty()) throw SkipException("BookOrbit has no EPUB of this book, and no audiobook whose length it knows")
            putAudio(session, link, copy, percent, withText = false)
            return
        }
        val f = percent.coerceIn(0, 100) / 100.0
        // KOReader's exact place, for CrossPoint books, kept as BookOrbit keeps its KOReader devices'.
        val exact = ExactPositions.of(link.document)?.takeIf { percent < 100 }
        val pctOut = Math.round((exact?.second ?: f) * 1_000_000) / 10_000.0
        val write = JSONObject().put("fileId", file.toLongOrNull() ?: file).put("percentage", pctOut).put("editedAt", java.time.Instant.now().toString())
        exact?.let { write.put("koreader", it.first) }
        // With a read-along, BookOrbit moves the audiobook to the sentence you're at, but only from an exact place:
        // without KOReader's, the one this far through the book's text.
        val cfi = if (exact == null && percent in 1..99 && copy != null && copy.readAlong && copy.audio.isNotEmpty())
            runCatching { cfiAt(session, file, Anchors.readerToChars(link.document, f)) }.getOrNull() else null
        cfi?.let { write.put("text", JSONObject().put("cfi", it)) }
        var r = call(session, "PUT", "/reading-progress", JSONObject().put("writes", JSONArray().put(write)))
        if (noRoute(r)) {
            val old = JSONObject().put("percentage", pctOut)
            exact?.let { old.put("koreaderProgress", it.first) }
            cfi?.let { old.put("cfi", it) }
            r = call(session, "POST", "/books/files/${Http.enc(file)}/progress", old)
        }
        check(r)
        // No read-along: BookOrbit keeps the two apart, so the audiobook is brought along from here.
        if (copy != null && copy.audio.isNotEmpty() && !copy.readAlong) try {
            putAudio(session, link, copy, percent, withText = true)
        } catch (e: AuthException) { throw e } catch (_: Exception) { /* the ebook's place went; the audiobook's goes with the next one */ }
    }

    // ---- Audiobooks (31 Dec): on their own, beside the ebook, and with a read-along file ----

    /** What BookOrbit plays, best first where a recording is kept in several formats (its AUDIO_FORMAT_LIST). */
    private val AUDIO = listOf("m4b", "mp3", "m4a", "opus", "ogg", "flac")

    internal fun audioFile(format: String?) = format?.lowercase() in AUDIO

    /** A book's files as places need them: whether an EPUB in it carries the narration, and the audiobook's files with their lengths. */
    internal class Copy(val readAlong: Boolean, val audio: List<Pair<String, Double>>) { val seconds = audio.sumOf { it.second } }

    private const val COPIES = "copies"
    private const val COPY_KEPT_S = 86_400L

    /**
     * The audiobook's files in playing order with their seconds. The same recording in several formats
     * (one name, one length, different endings) counts once, as BookOrbit plays it. Empty when a length isn't known.
     */
    internal fun audioTracks(files: List<JSONObject>): List<Pair<String, Double>> {
        val audio = files.filter { audioFile(it.str("format")) && it.idString("id") != null }
        if (audio.isEmpty() || audio.any { (it.num("durationSeconds") ?: 0.0) <= 0 }) return emptyList()
        fun name(f: JSONObject) = (f.str("absolutePath") ?: f.str("filename") ?: "").substringBeforeLast('.')
        val lengths = audio.map { it.num("durationSeconds")!! }
        val versions = audio.size > 1 && audio.map { name(it) }.distinct().size == 1 && lengths.max() - lengths.min() <= 1 &&
            audio.map { it.str("format")!!.lowercase() }.distinct().size == audio.size
        val play = if (versions) listOf(audio.minBy { AUDIO.indexOf(it.str("format")!!.lowercase()) }) else audio
        return play.map { it.idString("id")!! to it.num("durationSeconds")!! }
    }

    /** What's in the matched book, asked once a day (files are added and read-alongs made there). Null when it can't be read. */
    private fun copy(session: Session, link: Link): Copy? {
        val id = link.externalId ?: return null
        val now = System.currentTimeMillis() / 1000
        val all = session.data.optJSONObject(COPIES) ?: JSONObject()
        fun read(o: JSONObject) = Copy(o.optBoolean("along"), o.optJSONArray("audio")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { it.optString(0) to it.optDouble(1) } }
        }.orEmpty())
        val kept = all.optJSONObject(id)
        if (kept != null && now - kept.optLong("at") < COPY_KEPT_S) return read(kept)
        val o = try { detail(session, id) } catch (e: AuthException) { throw e } catch (_: Exception) { return kept?.let { read(it) } } ?: return null
        val files = o.arr("files")?.objects().orEmpty()
        val sync = o.obj("readAloudSync")
        val along = files.any { it.str("format").equals("epub", true) && (it.opt("mediaOverlay") == true || it.optJSONObject("mediaOverlay")?.optBoolean("available") == true) } &&
            // BookOrbit has one but can't line the audiobook up with it (another recording): done from here instead.
            sync?.str("state") != "unavailable"
        // Switched off for this book in BookOrbit: the ebook and the audiobook are kept apart, so its audiobook is left alone.
        val apart = sync?.str("mode") == "disabled" && files.any { textFile(it.str("format")) }
        val audio = if (apart) emptyList() else audioTracks(files)
        val fresh = JSONObject().put("at", now).put("along", along)
            .put("audio", JSONArray().also { a -> audio.forEach { (f, d) -> a.put(JSONArray().put(f).put(d)) } })
        // The books asked about longest ago go once there are many.
        if (all.length() >= 120) all.keys().asSequence().toList().minByOrNull { all.optJSONObject(it)?.optLong("at") ?: 0L }?.let { all.remove(it) }
        session.put(COPIES, all.put(id, fresh))
        return read(fresh)
    }

    /** Where you're listening: seconds into the whole audiobook, and when. */
    private class Listening(val seconds: Double, val at: Long)

    private fun listening(session: Session, bookId: String, copy: Copy): Listening? {
        val r = call(session, "GET", "/books/${Http.enc(bookId)}/audio-progress")
        if (r.code == 404) return null
        check(r)
        val o = jsonOrNull(r.body) ?: return null
        val at = isoSeconds(o.opt("capturedAt")).takeIf { it > 0 } ?: isoSeconds(o.opt("updatedAt"))
        val file = o.idString("currentFileId")
        val i = copy.audio.indexOfFirst { it.first == file }
        val local = o.num("positionSeconds") ?: 0.0
        val s = when {
            i >= 0 -> copy.audio.take(i).sumOf { it.second } + local
            // The same recording's other format, played there.
            copy.audio.size == 1 -> local
            else -> (o.num("percentage") ?: return null) / 100 * copy.seconds
        }
        return Listening(s.coerceIn(0.0, copy.seconds), at)
    }

    /**
     * Where you are in the book there and when: the ebook's place or the audiobook's, whichever is newer.
     * With a read-along BookOrbit has already moved the ebook to where you listened, to the sentence.
     */
    private fun place(session: Session, link: Link): Pair<Double, Long>? {
        val (file, text) = fileWithProgress(session, link) ?: (null to null)
        val id = link.externalId ?: return null
        val copy = copy(session, link)
        if (copy == null || copy.audio.isEmpty()) return text?.let { it.fraction to it.at }
        if (copy.readAlong && file != null) return text?.let { (exactShare(session, link, file, it) ?: it.fraction) to it.at }
        val heard = listening(session, id, copy)?.takeIf { it.seconds > 0 && it.at > 0 }
        val read = text?.let { it.fraction to it.at }
        if (heard == null || (read != null && (heard.at <= read.second || ours(session, id, heard)))) return read
        val share = heard.seconds / copy.seconds
        if (share >= 0.995) return 1.0 to heard.at
        val chars = runCatching { heardText(session, link, copy, heard.seconds) }.getOrNull() ?: Anchors.audioToText(share, points(session, link))
        return Anchors.charsToReader(link.document, chars) to heard.at
    }

    /**
     * The ebook's exact place as a share of its text. After listening, the percentage BookOrbit keeps is the
     * audiobook's (time, not text); the place it found in the book is exact.
     */
    private fun exactShare(session: Session, link: Link, file: String, t: TextPlace): Double? {
        val cfi = t.cfi ?: return null
        if (t.fraction <= 0 || t.fraction >= 0.995) return null
        return runCatching {
            shares.getOrPut("${api(session)}|$file|$cfi") {
                val book = epub(session, file)
                EpubCfi.shareAt(book, EpubCfi.xpath(book, cfi), lengthsOf(session, file, book))
            }
        }.getOrNull()?.takeIf { it > 0 && it < 1 && kotlin.math.abs(it - t.fraction) <= 0.2 }?.let { Anchors.charsToReader(link.document, it) }
    }

    private val shares = java.util.concurrent.ConcurrentHashMap<String, Double>()
    private val lengths = java.util.concurrent.ConcurrentHashMap<String, EpubCfi.Lengths>()
    private fun lengthsOf(session: Session, file: String, book: EpubCfi.Book) = lengths.getOrPut("${api(session)}|$file") { EpubCfi.lengths(book) }

    private fun cfiAt(session: Session, file: String, share: Double): String? {
        val book = epub(session, file)
        return EpubCfi.placeAt(book, share, lengthsOf(session, file, book)).cfi
    }

    /** The audiobook is where it was put from here, not somewhere you listened to. */
    private fun ours(session: Session, bookId: String, l: Listening): Boolean =
        session.data.optJSONObject("audioSent")?.optDouble(bookId, -1.0)?.let { it >= 0 && kotlin.math.abs(it - l.seconds) < 2 } == true

    /** Moves the audiobook to [percent] of the book: by listening, the matched chapters, or its length alone. */
    private fun putAudio(session: Session, link: Link, copy: Copy, percent: Int, withText: Boolean) {
        val id = link.externalId ?: return
        val f = percent.coerceIn(0, 100) / 100.0
        val share = if (percent >= 100) 1.0 else runCatching { heardAudio(session, link, copy, f) }.getOrNull()
            ?: Anchors.textToAudio(Anchors.readerToChars(link.document, f), points(session, link))
        val now = listening(session, id, copy)?.takeIf { it.seconds > 0 }
        if (now != null && percent < 100) {
            val there = now.seconds / copy.seconds
            // Already there: the exact second you stopped at is better than one worked out.
            if (kotlin.math.abs(there - share) < 0.005) return
            // Listened further than you've read, at some earlier time: that place isn't lost to this one.
            if (withText && there > share && !ours(session, id, now)) return
        }
        val at = (share * copy.seconds).coerceIn(0.0, copy.seconds)
        var i = 0
        var before = 0.0
        while (i < copy.audio.lastIndex && at >= before + copy.audio[i].second) { before += copy.audio[i].second; i++ }
        val (file, length) = copy.audio[i]
        val body = JSONObject().put("percentage", Math.round(share * 10_000) / 100.0)
            .put("currentFileId", file.toLongOrNull() ?: file)
            .put("positionSeconds", Math.round((at - before).coerceIn(0.0, length) * 10) / 10.0)
        check(call(session, "PATCH", "/books/${Http.enc(id)}/audio-progress", body))
        session.put("audioSent", (session.data.optJSONObject("audioSent") ?: JSONObject()).put(id, at))
    }

    /** The book's EPUB: the copy kept on this phone, else BookOrbit's own. */
    fun epubBytes(session: Session, link: Link): ByteArray? {
        Anchors.phoneCopy(link.document)?.let { return it }
        val file = fileId(session, link) ?: return null
        return Http.bytes(api(session) + "/books/files/${Http.enc(file)}/serve", 80_000_000, mapOf(auth(session)), 60_000)
    }

    /** Where reading and listening places map through: matched chapters, places heard, and your "Not the right spot?" point ([Anchors]). */
    private fun points(session: Session, link: Link): List<Anchors.Anchor> {
        Anchors.ensureChapters(session, link, tracks = { tracks(session, link, withPlace = false) }, epub = { runCatching { epubBytes(session, link) }.getOrNull() })
        return Anchors.points(session, link)
    }

    /** The audiobook's chapters and where you're listening; null for a book with no audio. */
    fun tracks(session: Session, link: Link, withPlace: Boolean = true): Anchors.Tracks? {
        val id = link.externalId ?: return null
        val copy = copy(session, link)?.takeIf { it.audio.isNotEmpty() } ?: return null
        val total = Math.round(copy.seconds * 1000)
        val chapters = detail(session, id)?.obj("audioMetadata")?.arr("chapters")?.objects().orEmpty()
            .mapNotNull { c -> c.num("startMs")?.toLong()?.takeIf { it < total }?.let { (c.str("title") ?: "") to it } }
        val list = if (chapters.isEmpty()) listOf(Anchors.Track("Whole book", 0L, total))
            else chapters.mapIndexed { i, (t, s) -> Anchors.Track(t.ifBlank { "Chapter ${i + 1}" }, s, ((chapters.getOrNull(i + 1)?.second ?: total) - s).coerceAtLeast(0)) }
        val at = if (withPlace) listening(session, id, copy)?.takeIf { it.seconds > 0 } else null
        return Anchors.Tracks(list, total, at?.let { Math.round(it.seconds * 1000) }, linedUp = copy.readAlong && fileId(session, link) != null)
    }

    // By listening, as for Audiobookshelf ([AudioAlign]): only where no read-along does it already.

    private val partsKept = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<AudioAlign.Part>>>()

    private fun parts(session: Session, bookId: String): List<AudioAlign.Part> {
        val key = "${api(session)}|$bookId"
        partsKept[key]?.takeIf { it.first > System.currentTimeMillis() }?.let { return it.second }
        val r = call(session, "GET", "/audiobooks/${Http.enc(bookId)}/manifest")
        if (!r.ok) return emptyList()
        var run = 0.0
        val list = jsonOrNull(r.body)?.arr("assets")?.objects().orEmpty().mapNotNull { a ->
            val asset = a.str("assetId") ?: return@mapNotNull null
            val d = (a.num("durationMs") ?: return@mapNotNull null) / 1000
            AudioAlign.Part(api(session) + "/audiobooks/${Http.enc(bookId)}/assets/${Http.enc(asset)}/content", run, d).also { run += d }
        }
        partsKept[key] = (System.currentTimeMillis() + 3_600_000) to list
        return list
    }

    private fun heardText(session: Session, link: Link, copy: Copy, second: Double): Double? {
        val id = link.externalId ?: return null
        val dur = copy.seconds
        if (Anchors.otherEdition(session, link)) return null
        if (second < 30 || second > dur - 30 || !AudioAlign.due(session, id, "a", second, 20.0)) return null
        val bytes = epubBytes(session, link) ?: return null
        val bt = AudioAlign.bookText("bookorbit|${api(session)}|$id", bytes) ?: return null
        val pts = points(session, link)
        val found = AudioAlign.toText(bt, parts(session, id), mapOf(auth(session)), pts, dur, second, (Anchors.audioToText(second / dur, pts) * bt.total).toInt()) ?: return null
        val share = found.char.toDouble() / bt.total
        if (share <= 0 || share >= 1) return null
        Anchors.addHeard(session, id, Anchors.Anchor(share, second / dur))
        return share
    }

    private fun heardAudio(session: Session, link: Link, copy: Copy, f: Double): Double? {
        val id = link.externalId ?: return null
        val xpath = ExactPositions.of(link.document)?.first
            ?: io.github.prithirajn.readync.source.KoReadingPlaces.of(link.document, f)?.xpointer ?: return null
        val dur = copy.seconds
        val bytes = epubBytes(session, link) ?: return null
        val bt = AudioAlign.bookText("bookorbit|${api(session)}|$id", bytes) ?: return null
        // The place in this copy of the book: only when it's the same book there (the place lands near the percentage).
        val pos = runCatching { EpubCfi.position(EpubCfi.cached("bookorbit|${api(session)}|listen|$id") { bytes }, xpath) }.getOrNull() ?: return null
        if (kotlin.math.abs(pos.inBook - f) > 0.05) return null
        val n = io.github.prithirajn.readync.source.EpubText.open(bytes)?.size ?: return null
        val char = bt.charIn(pos.chapterIndex, pos.inBook * n - pos.chapterIndex) ?: return null
        if (Anchors.otherEdition(session, link) || !AudioAlign.due(session, id, "t", char.toDouble(), 150.0)) return null
        val pts = points(session, link)
        val found = AudioAlign.toAudio(bt, parts(session, id), mapOf(auth(session)), pts, dur, char, Anchors.textToAudio(char.toDouble() / bt.total, pts) * dur) ?: return null
        val audio = found.second / dur
        if (audio <= 0 || audio >= 1) return null
        Anchors.addHeard(session, id, Anchors.Anchor(char.toDouble() / bt.total, audio))
        return audio
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) = put(session, link, percent)

    /** BookOrbit's copy of the book (its EPUB file), kept briefly. */
    private fun epub(session: Session, file: String): EpubCfi.Book =
        EpubCfi.cached("bookorbit|${api(session)}|$file") {
            Http.bytes(api(session) + "/books/files/${Http.enc(file)}/serve", 80_000_000, mapOf(auth(session)), 60_000)
                ?: throw ServiceException("Couldn't download BookOrbit's copy of the book")
        }

    /**
     * A highlight placed in BookOrbit's own copy at its exact place (CrossPoint's offsets, else
     * found by its words). One already there (the same place, or the same words) gets your note
     * updated instead of a second copy. Returns BookOrbit's id for it.
     */
    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val bookId = link.externalId ?: return null
        val file = fileId(session, link) ?: throw SkipException(if (copy(session, link)?.audio.isNullOrEmpty()) "This book has no EPUB in BookOrbit" else "Only an audiobook in BookOrbit, which has no text to highlight")
        val range = try {
            EpubCfi.highlightRange(epub(session, file), clip.text, clip.spine, clip.start, clip.end)
        } catch (e: EpubCfi.EpubException) {
            throw SkipException("Couldn't place this highlight in BookOrbit's copy of the book")
        }
        val path = "/books/${Http.enc(bookId)}/annotations"
        val listed = call(session, "GET", path)
        check(listed)
        val note = clip.note?.trim()?.takeIf { it.isNotEmpty() }
        val existing = jsonArrayOrNull(listed.body)?.objects().orEmpty()
        val same = existing.firstOrNull { it.idString("id") == previousId && previousId != null }
            ?: existing.firstOrNull { it.str("cfi") == range.cfi }
            ?: existing.firstOrNull { EpubCfi.normalizeQuote(it.str("text") ?: "") == EpubCfi.normalizeQuote(clip.text) && (it.idString("jumpFileId") ?: file) == file }
        if (same != null) {
            val id = same.idString("id")
            if (id != null && (same.str("note") ?: null) != note) {
                check(call(session, "PATCH", "$path/${Http.enc(id)}", JSONObject().put("note", note ?: JSONObject.NULL)))
            }
            return id
        }
        val body = JSONObject().put("cfi", range.cfi).put("bookFileId", file.toLongOrNull() ?: file).put("text", clip.text)
        note?.let { body.put("note", it) }
        clip.chapter?.takeIf { it.isNotBlank() }?.let { body.put("chapterTitle", it.take(500)) }
        val r = call(session, "POST", path, body)
        check(r)
        return jsonOrNull(r.body)?.idString("id")
    }

    // ---- page bookmarks, both ways (crosspoint-sync 180cfa9) ----

    override val syncsBookmarks = true

    /** Places worked out before, so a book isn't downloaded again to read its bookmarks. "-": couldn't be. */
    private fun places() = io.github.prithirajn.readync.source.BookCopies.appContext?.getSharedPreferences("bookorbit-places", android.content.Context.MODE_PRIVATE)

    override fun bookmarks(session: Session, link: Link): List<RemoteBookmark> {
        // Failures throw rather than look like "no bookmarks", which would read as all of them deleted.
        val bookId = link.externalId ?: throw SkipException("Book isn't linked")
        val r = call(session, "GET", "/books/${Http.enc(bookId)}/bookmarks")
        check(r)
        val list = jsonArrayOrNull(r.body)?.objects() ?: throw ServiceException("BookOrbit sent bookmarks it couldn't read")
        if (list.isEmpty()) return emptyList()
        val file = fileId(session, link) ?: throw SkipException("This book has no EPUB in BookOrbit")
        val kept = places()
        return list.mapNotNull { b ->
            val id = b.idString("id") ?: return@mapNotNull null
            val cfi = b.str("cfi")
            // PDF pages have no CFI, and another edition's points somewhere else in this file: listed without a place.
            val here = b.idString("bookFileId").let { it == null || it == file }
            val xpath = if (cfi == null || !here) "" else {
                val key = "${api(session)}|$file|$cfi"
                (kept?.getString(key, null) ?: run {
                    val book = epub(session, file)
                    val x = try { EpubCfi.xpath(book, cfi).takeIf { it.length <= 512 } ?: "-" } catch (e: EpubCfi.EpubException) { "-" }
                    kept?.edit()?.putString(key, x)?.apply()
                    x
                }).takeIf { it != "-" } ?: ""
            }
            RemoteBookmark(id, xpath, b.str("title"), isoSeconds(b.opt("createdAt")))
        }
    }

    override fun addBookmark(session: Session, link: Link, xpath: String, title: String?): String? {
        val bookId = link.externalId ?: return null
        val file = fileId(session, link) ?: throw SkipException("This book has no EPUB in BookOrbit")
        val cfi = try { EpubCfi.position(epub(session, file), xpath).cfi } catch (e: EpubCfi.EpubException) {
            throw SkipException("Couldn't place this bookmark in BookOrbit's copy of the book")
        }
        val body = JSONObject().put("bookFileId", file.toLongOrNull() ?: file).put("cfi", cfi)
            .put("title", title?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: "Bookmark")
        val r = call(session, "POST", "/books/${Http.enc(bookId)}/bookmarks", body)
        check(r)
        return jsonOrNull(r.body)?.idString("id")
    }

    override fun deleteBookmark(session: Session, link: Link, remoteId: String) {
        val bookId = link.externalId ?: return
        val r = call(session, "DELETE", "/books/${Http.enc(bookId)}/bookmarks/${Http.enc(remoteId)}")
        if (r.code != 404) check(r)
    }

    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        val bookId = link.externalId ?: return
        when (status) {
            ReadStatus.FINISHED -> {
                put(session, link, 100)
                check(call(session, "PATCH", "/books/${Http.enc(bookId)}/status", JSONObject().put("status", "read")))
            }
            // Paused and stopped are BookOrbit's On hold and Abandoned; Reading follows from the position.
            ReadStatus.PAUSED, ReadStatus.DNF -> {
                val name = if (status == ReadStatus.PAUSED) "on_hold" else "abandoned"
                check(call(session, "PATCH", "/books/${Http.enc(bookId)}/status", JSONObject().put("status", name)))
            }
            else -> Unit
        }
    }

    // ---- Books you read or listen to only in BookOrbit ----

    override val readsLibrary = true

    /**
     * Your BookOrbit reading: its Continue reading and Continue listening shelves, plus books once on
     * them that have since left (finished, put down), with progress and your reading status.
     */
    /**
     * Your BookOrbit shelves ("collections" in its API) by book: book id -> shelf names. Smart shelves
     * aren't included (they're worked out from rules, often your reading status). Up to 40 shelves,
     * 1,000 books each.
     */
    fun shelvesByBook(session: Session): Map<String, Set<String>> {
        val r = call(session, "GET", "/collections")
        if (r.code == 404) return emptyMap()
        check(r)
        val shelves = jsonArrayOrNull(r.body)?.objects().orEmpty()
        val out = HashMap<String, MutableSet<String>>()
        for (sh in shelves.take(40)) {
            val id = sh.optLong("id").takeIf { it > 0 } ?: continue
            val name = sh.textOf("name")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            for (page in 0 until 10) {
                val q = JSONObject().put("pagination", JSONObject().put("page", page).put("size", 100))
                val br = call(session, "POST", "/collections/$id/books/query", q)
                if (!br.ok) break
                val o = jsonOrNull(br.body) ?: break
                val items = o.optJSONArray("items").objs()
                for (b in items) b.optLong("id").takeIf { it > 0 }?.let { out.getOrPut(it.toString()) { HashSet() } += name }
                if (items.size < 100) break
            }
        }
        return out
    }

    private fun shelved(session: Session): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        val statuses = JSONArray().put("reading").put("rereading").put("on_hold").put("read").put("skimmed").put("abandoned")
        for (page in 0 until 5) {
            val q = JSONObject()
                .put("filter", JSONObject().put("type", "group").put("join", "AND").put("rules", JSONArray().put(
                    JSONObject().put("type", "rule").put("field", "readStatus").put("operator", "includesAny").put("value", statuses))))
                .put("sort", JSONArray().put(JSONObject().put("field", "addedAt").put("dir", "desc")))
                .put("pagination", JSONObject().put("page", page).put("size", 200))
            val r = runCatching { call(session, "POST", "/books/query", q) }.getOrNull() ?: break
            if (!r.ok) break
            val o = jsonOrNull(r.body) ?: break
            val items = o.optJSONArray("items").objs()
            out += items
            if (items.size < 200 || out.size >= o.optInt("total", out.size)) break
        }
        return out
    }

    override fun library(session: Session): List<LibraryBook> {
        val cards = ArrayList<JSONObject>()
        for (type in listOf("continue-reading", "continue-listening")) {
            val r = call(session, "GET", "/dashboard/scrollers/$type?limit=50")
            if (r.code == 404) continue
            check(r)
            cards += jsonOrNull(r.body)?.optJSONArray("books").objs()
        }
        // Every book you've started, finished, put on hold or abandoned (BookOrbit's library query, POST /books/query
        // with a readStatus rule): the dashboard only lists what's in progress, so finished and on-hold books never
        // came in. Newest change first, up to 1,000. Older servers without it: the dashboard alone, as before.
        cards += shelved(session)
        val now = cards.mapNotNull { it.optLong("id").takeIf { id -> id > 0 }?.toString() }.distinct()
        val earlier = earlierListed(session, "libBooks", now).take(40).mapNotNull { id ->
            runCatching { call(session, "GET", "/books/$id") }.getOrNull()?.takeIf { it.ok }?.let { jsonOrNull(it.body) }
        }
        val out = ArrayList<LibraryBook>()
        for (b in (cards + earlier).distinctBy { it.optLong("id") }) {
            val id = b.optLong("id").takeIf { it > 0 }?.toString() ?: continue
            val title = b.textOf("title") ?: continue
            val authors = b.optJSONArray("authors")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.textOf("name") ?: a.optString(i).takeIf { it.isNotBlank() } } }.orEmpty()
            val rs = b.optJSONObject("readStatus")
            val f = fraction(b.numOf("readingProgress"), hundred = true)
            val status = when (rs?.textOf("status")) {
                "read", "skimmed" -> ReadStatus.FINISHED
                "abandoned" -> ReadStatus.DNF
                "on_hold" -> ReadStatus.PAUSED
                "reading", "rereading" -> ReadStatus.READING
                else -> if ((f ?: 0.0) >= 0.999) ReadStatus.FINISHED else if ((f ?: 0.0) > 0) ReadStatus.READING else null
            } ?: continue
            val at = isoSeconds(rs?.opt("updatedAt")).takeIf { it > 0 } ?: seenSince(session, "libSeen", id, "${status.name}:${f ?: 0.0}")
            out += LibraryBook(
                id = id, title = title, author = authors.joinToString(", ").ifEmpty { null }, coverUrl = null,
                status = status, fraction = if (status == ReadStatus.FINISHED) 1.0 else f, updatedAt = at,
                keys = setOfNotNull("bookorbit:$id", b.textOf("isbn13")?.let { "isbn:$it" }),
                finishedAt = daySeconds(rs?.opt("finishedAt")).takeIf { it > 0 } ?: if (status == ReadStatus.FINISHED) at else null,
                startedAt = daySeconds(rs?.opt("startedAt")).takeIf { it > 0 },
                pageCount = b.optInt("pageCount").takeIf { it > 0 },
            )
        }
        return out
    }
}
