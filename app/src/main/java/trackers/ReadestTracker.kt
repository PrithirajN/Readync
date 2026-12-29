package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.util.idString
import io.github.prithirajn.readync.util.int
import io.github.prithirajn.readync.util.long
import io.github.prithirajn.readync.util.num
import io.github.prithirajn.readync.util.obj
import io.github.prithirajn.readync.util.str
import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.source.Clipping
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("^epubcfi\\(/6/(\\d+)")
private val RX_2 = Regex("[,&;]| and ")

/**
 * Readest (readest.com, the reader app): your place both ways, through the KOSync routes Readest
 * serves for CrossPoint readers (web.readest.com/api/crosspoint). Readest knows books by the same
 * document hash CrossPoint's binary matching uses, so nothing is matched; it links a copy it
 * doesn't know to the library book with the same title and first author.
 *
 * Readest keeps exact places only (KOReader XPointers), so only CrossPoint books (whose exact
 * place crosspoint-sync has) and KOReader books (whose XPointer Readync keeps, sent the way
 * Readest's own KOReader plugin does) are sent. Linked with Readest's device sign-in, approved once on
 * web.readest.com/link; the session that gives then approves a reader key of its own.
 */
object ReadestTracker : Tracker {
    override val id = "readest"
    override val highlightsKeyedById = true
    override val name = "Readest"
    override val signInKind = SignInKind.DEVICE_CODE
    override val beta = true
    override val betaNote = "Beta: follows crosspoint-sync's Readest connection. Only exact places go to Readest: from CrossPoint and KOReader books, and where you stopped listening to an audiobook. A KOReader place or an audiobook's goes to the copy in your Readest Cloud library, found there by its words when it's another edition (a KOReader one needs KOReader's own file here). Highlights need the book in your Readest Cloud library. Books read only in Readest come in from your Readest Cloud library when \"Send my Readest reading\" is on."
    override val highlights = HighlightSupport.PRIVATE_JOURNAL
    override val highlightsNote = "Added as highlights in Readest's copy of the book (it has to be in your Readest Cloud library), with your notes."
    override val oneEntryPerHighlight = true
    override val updatesHighlights = true
    override val privacy = PrivacySupport.PRIVATE_ONLY
    override val privacyNote = "Positions go to your own Readest library."
    override val readsProgress = true
    override val statuses = setOf(ReadStatus.READING, ReadStatus.FINISHED)
    override val matchesByDocument = true
    override val bringsPositions = true
    override val hint = "Syncs your place with Readest, and can bring in books you read only there"
    override val pairingHelp = "Open web.readest.com/link, sign in to Readest, and enter this code."

    private const val BASE = "https://web.readest.com"
    private const val DEVICE = "Readync"
    private const val ACCEPT = "application/vnd.koreader.v1+json"
    private val json = mapOf("Accept" to "application/json", "Content-Type" to "application/json")

    private fun headers(session: Session) = mapOf(
        "x-auth-user" to (session.data.str("username") ?: DEVICE),
        "x-auth-key" to md5Hex(session.data.str("key") ?: ""),
        "Accept" to ACCEPT, "Content-Type" to "application/json",
    )
    private fun server(session: Session) = session.data.str("server") ?: throw AuthException("Link Readest again")

    private fun code(): JSONObject {
        val r = Http.request("POST", "$BASE/api/crosspoint/device/code", json, "{}")
        val o = jsonOrNull(r.body) ?: JSONObject()
        if (r.code != 200 || o.str("device_code") == null || o.str("user_code") == null) {
            throw ServiceException("Readest didn't start the sign-in (${o.str("error") ?: "HTTP ${r.code}"})")
        }
        return o
    }

    override fun beginDeviceLink(): DeviceLink {
        val o = code()
        return DeviceLink(
            deviceCode = o.str("device_code")!!,
            userCode = o.str("user_code")!!,
            verificationUri = o.str("verification_uri_complete") ?: o.str("verification_uri") ?: "$BASE/link",
            intervalSeconds = o.int("interval") ?: 5,
            expiresInSeconds = o.int("expires_in") ?: 600,
        )
    }

    private fun tokenPoll(body: JSONObject) = Http.request("POST", "$BASE/api/crosspoint/device/token", json, body.toString())

    override fun pollDeviceLink(deviceCode: String): DevicePoll {
        val r = tokenPoll(JSONObject().put("device_code", deviceCode).put("grant", "session"))
        val o = jsonOrNull(r.body) ?: JSONObject()
        val access = o.str("access_token")
        if (r.code == 200 && access != null && o.str("refresh_token") != null) {
            return try {
                // With the session, a reader key for the KOSync routes: a second code, approved by the session itself.
                val c = code()
                val approve = Http.request("POST", "$BASE/api/crosspoint/device/approve", json + ("Authorization" to "Bearer $access"),
                    JSONObject().put("user_code", c.str("user_code")).toString())
                if (approve.code != 200) throw ServiceException("Readest didn't approve the reader key (HTTP ${approve.code})")
                val k = tokenPoll(JSONObject().put("device_code", c.str("device_code")))
                val ko = jsonOrNull(k.body)
                val key = ko?.str("access_token") ?: throw ServiceException("Readest didn't give a reader key (HTTP ${k.code})")
                val username = ko.str("username") ?: o.obj("user")?.str("email")
                val cred = JSONObject().put("server", "$BASE/api/crosspoint").put("key", key)
                    // The session too: highlights go through Readest's main sync, which takes nothing less.
                    .put("access_token", access).put("refresh_token", o.str("refresh_token"))
                    .put("expires_at", o.optLong("expires_at", 0).takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 + o.optLong("expires_in", 3600)))
                ko.str("id")?.let { cred.put("keyId", it) }
                username?.let { cred.put("username", it) }
                DevicePoll.Linked(SignInResult(cred.toString(), username?.let { "Readest ($it)" } ?: "Readest"))
            } catch (e: Exception) {
                DevicePoll.Failed("${e.message ?: "Readest didn't finish linking"}. Start again.")
            }
        }
        return when (o.str("error")) {
            "authorization_pending", "slow_down" -> DevicePoll.Pending
            "access_denied" -> DevicePoll.Failed("It was declined in Readest.")
            "expired_token" -> DevicePoll.Failed("The code expired. Start again.")
            else -> if (r.code >= 500 || r.code == 429) DevicePoll.Pending else DevicePoll.Failed(o.str("error") ?: "Readest answered HTTP ${r.code}")
        }
    }

    override fun search(session: Session, title: String, author: String?): List<RemoteBook> = emptyList()

    private fun progress(session: Session, link: Link): JSONObject? {
        val r = Http.request("GET", server(session) + "/syncs/progress/" + Http.enc(link.document), headers(session))
        if (r.code == 404) return null
        checkAnswer(r, name, authOn403 = false)
        return jsonOrNull(r.body)?.takeIf { it.str("progress")?.startsWith("/body") == true }
    }

    override fun state(session: Session, link: Link): RemoteState {
        val p = progress(session, link) ?: return RemoteState(null, null)
        val f = fraction(p.num("percentage"))
        return RemoteState(if ((f ?: 0.0) >= 0.98) ReadStatus.FINISHED else ReadStatus.READING, pct(f))
    }

    override fun position(session: Session, link: Link): RemotePosition? {
        val p = progress(session, link) ?: return null
        val f = fraction(p.num("percentage")) ?: return null
        val at = p.long("timestamp")?.takeIf { it > 0 } ?: return null
        return RemotePosition(f, false, at)
    }

    override fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility) {
        val exact = ExactPositions.of(link.document)
            ?: return pushKoreaderPlace(session, link, percent)
        val body = JSONObject()
            .put("document", link.document)
            .put("progress", exact.first)
            .put("percentage", exact.second)
            .put("device", DEVICE)
            .put("device_id", "readync")
        val meta = JSONObject()
        link.title?.let { meta.put("title", it.take(500)) }
        link.author?.let { meta.put("authors", it.take(500)) }
        if (meta.length() > 0) body.put("metadata", meta)
        val r = Http.request("PUT", server(session) + "/syncs/progress", headers(session), body.toString())
        checkAnswer(r, name, authOn403 = false)
    }

    /**
     * A KOReader book's place, the way Readest's own KOReader plugin sends it: a book config
     * (book hash, metadata hash, page and page count, and KOReader's XPointer) through Readest's
     * main sync. Only for the very file Readest holds (same partial MD5), so the XPointer lands in
     * the same text; Readest keeps another device's newer place. Otherwise nothing is sent, as before.
     */
    private fun pushKoreaderPlace(session: Session, link: Link, percent: Int) {
        val place = io.github.prithirajn.readync.source.KoReadingPlaces.of(link.document, percent / 100.0)
            ?: return pushHeardPlace(session, link, percent)
        val (hash, meta) = readestBook(session, link)
            ?: throw SkipException("This book isn't in your Readest library (upload the EPUB to Readest Cloud)")
        if (meta == null) throw SkipException("Readest hasn't finished adding this book yet")
        val xpointer = if (hash == place.file || hash == link.document) place.xpointer else {
            // Another edition: the words at KOReader's place, found in Readest's copy.
            if (place.file != null && place.file != link.document) throw SkipException("Readest's copy isn't the file KOReader is reading")
            val mine = io.github.prithirajn.readync.source.KoReadingPlaces.fileFor(link.document)
                ?: throw SkipException("Readest's copy is another edition, and KOReader's file isn't here to find the place by its words")
            io.github.prithirajn.readync.source.EpubText.samePlace(mine, place.xpointer, readestText(session, hash), place.percentage)
                ?: throw SkipException("Couldn't find KOReader's place in Readest's edition of the book")
        }
        val total = pagesOf(session, link).takeIf { it > 0 } ?: 100
        val page = Math.round(place.percentage * total).toInt().coerceIn(1, total)
        val config = JSONObject().put("bookHash", hash).put("metaHash", meta)
            .put("progress", JSONArray().put(page).put(total)).put("xpointer", xpointer)
            .put("updatedAt", place.at * 1000)
        sync(session, "POST", "", JSONObject().put("books", JSONArray()).put("notes", JSONArray()).put("configs", JSONArray().put(config)))
    }

    /**
     * Where you stopped listening, sent to Readest as the same sentence in its copy: the words at
     * the place the audiobook was heard at, found in Readest's edition (nearest that far through).
     * Nothing is sent when they aren't found there.
     */
    private fun pushHeardPlace(session: Session, link: Link, percent: Int) {
        val heard = io.github.prithirajn.readync.source.HeardPlaces.of(link.document, percent / 100.0)
            ?: throw SkipException("Readest takes exact places only, which come from CrossPoint and KOReader books and audiobooks")
        val (hash, meta) = readestBook(session, link)
            ?: throw SkipException("This book isn't in your Readest library (upload the EPUB to Readest Cloud)")
        if (meta == null) throw SkipException("Readest hasn't finished adding this book yet")
        val xpointer = io.github.prithirajn.readync.source.EpubText.placeOf(readestText(session, hash), heard.words, heard.percentage)
            ?: throw SkipException("Couldn't find where you're listening in Readest's edition of the book")
        sendConfig(session, link, hash, meta, xpointer, heard.percentage, heard.at)
    }

    /** One book config to Readest's main sync, the way its KOReader plugin sends one. */
    private fun sendConfig(session: Session, link: Link, hash: String, meta: String, xpointer: String, percentage: Double, at: Long) {
        val total = pagesOf(session, link).takeIf { it > 0 } ?: 100
        val page = Math.round(percentage * total).toInt().coerceIn(1, total)
        val config = JSONObject().put("bookHash", hash).put("metaHash", meta)
            .put("progress", JSONArray().put(page).put(total)).put("xpointer", xpointer)
            .put("updatedAt", at * 1000)
        sync(session, "POST", "", JSONObject().put("books", JSONArray()).put("notes", JSONArray()).put("configs", JSONArray().put(config)))
    }

    private val texts = object : LinkedHashMap<String, io.github.prithirajn.readync.source.EpubText.Book>(2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, io.github.prithirajn.readync.source.EpubText.Book>?) = size > 2
    }

    /** Readest's copy of the book as text, for finding a place by its words (the last two kept). */
    private fun readestText(session: Session, hash: String): io.github.prithirajn.readync.source.EpubText.Book {
        synchronized(texts) { texts[hash]?.let { return it } }
        val r = Http.request("GET", server(session) + "/books/" + Http.enc(hash), headers(session))
        if (r.code == 404) throw SkipException("This book isn't in your Readest library (upload the EPUB to Readest Cloud)")
        checkAnswer(r, name, authOn403 = false)
        val url = jsonOrNull(r.body)?.str("downloadUrl") ?: throw ServiceException("Readest gave no download link")
        // Up to 80 MB (a whole book held in memory: a bigger one could close the app on a phone).
        val bytes = Http.bytes(url, 80_000_000, timeoutMs = 60_000) ?: throw SkipException("Couldn't download Readest's copy of the book (or it's over 80 MB)")
        val book = io.github.prithirajn.readync.source.EpubText.open(bytes) ?: throw SkipException("Couldn't read Readest's copy of the book")
        return book.also { synchronized(texts) { texts[hash] = it } }
    }

    /** Readest's page count for its copy of the book (0 when it doesn't say), kept with the book. */
    private fun pagesOf(session: Session, link: Link): Int =
        session.data.optJSONObject("books")?.optJSONObject(link.document)?.optInt("pages", 0) ?: 0

    // ---- Highlights, through Readest's main sync (with the Readest session) ----

    // Readest's sign-in project and its public key, as its KOReader plugin ships them.
    private const val SUPABASE = "https://vbsyxfusjjqdxkjqlysc.supabase.co"
    private const val SUPABASE_KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZic3l4ZnVzampxZHhranFseXNjIiwicm9sZSI6ImFub24iLCJpYXQiOjE3MzQxMjM2NzEsImV4cCI6MjA0OTY5OTY3MX0.3U5Uqaou_1SgrVe1eo9rApc0uKjqhpQdUXhvwUHmUfg"

    /** The session's access token, renewed when it's about to run out (refresh tokens change each time, so the new one is kept). */
    private fun access(session: Session): String =
        Renewals.run(id, session, "refresh_token", listOf("access_token", "refresh_token", "expires_at")) { accessNow(session) }

    private fun accessNow(session: Session): String {
        val refresh = session.data.str("refresh_token") ?: throw SkipException("Link Readest again to send highlights")
        if (session.data.optLong("expires_at", 0) - 300 > System.currentTimeMillis() / 1000) session.data.str("access_token")?.let { return it }
        val r = Http.request("POST", "$SUPABASE/auth/v1/token?grant_type=refresh_token",
            mapOf("apikey" to SUPABASE_KEY, "Content-Type" to "application/json"), JSONObject().put("refresh_token", refresh).toString())
        if (r.code in 400..403) throw AuthException("Readest's sign-in expired. Link Readest again.")
        checkAnswer(r, name)
        val o = jsonOrNull(r.body) ?: throw ServiceException("Readest didn't renew the sign-in")
        session.put("access_token", o.str("access_token"))
        session.put("refresh_token", o.str("refresh_token") ?: refresh)
        session.put("expires_at", o.optLong("expires_at", 0).takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 + o.optLong("expires_in", 3600)))
        return session.data.str("access_token")!!
    }

    private fun sync(session: Session, method: String, query: String, body: JSONObject? = null): JSONObject {
        val r = Http.request(method, "$BASE/api/sync$query",
            mapOf("Authorization" to "Bearer ${access(session)}", "Accept" to "application/json", "Content-Type" to "application/json"), body?.toString(), timeoutMs = 30_000)
        checkAnswer(r, name)
        return jsonOrNull(r.body) ?: JSONObject()
    }

    /** Where Readest's library and highlights are kept between syncs (set by the app). */
    @Volatile var cacheDir: java.io.File? = null
    private const val FULL_EVERY_MS = 7 * 86_400_000L
    private const val OVERLAP_MS = 10 * 60_000L

    /** The account's own id (the sign-in's subject), so another account's kept copy isn't used. */
    private fun who(session: Session): String = runCatching {
        val part = access(session).split('.')[1]
        val json = String(java.util.Base64.getUrlDecoder().decode(part.padEnd((part.length + 3) / 4 * 4, '=')))
        JSONObject(json).str("sub")
    }.getOrNull()?.filter { it.isLetterOrDigit() || it == '-' }?.takeIf { it.isNotEmpty() } ?: "me"

    /**
     * Readest's rows of [type] ("books", "configs", or "notes" for one [book]), kept here and asked
     * again only for what changed since the last time (a little overlap for clocks), and in full once
     * a week. Readest counts what each account pulls a day and refuses past its budget, so a library
     * isn't pulled whole every sync. Rows are merged by [idOf]; deleted ones stay, marked, as Readest sends them.
     */
    private fun kept(session: Session, type: String, idOf: (JSONObject) -> String?, book: String? = null): List<JSONObject> {
        val dir = java.io.File(cacheDir ?: return pull(session, type, 0, book), who(session))
        val file = java.io.File(dir, (if (book != null) "$type-${book.filter { it.isLetterOrDigit() }}" else type) + ".json")
        synchronized(this) {
            val now = System.currentTimeMillis()
            val old = runCatching { JSONObject(file.readText()) }.getOrNull()
            val full = old == null || now - old.optLong("full") > FULL_EVERY_MS
            val since = if (full) 0L else maxOf(0L, old!!.optLong("at") - OVERLAP_MS)
            val rows = if (full) JSONObject() else old!!.optJSONObject("rows") ?: JSONObject()
            for (r in pull(session, type, since, book)) idOf(r)?.let { rows.put(it, r) }
            runCatching {
                dir.mkdirs()
                val tmp = java.io.File(dir, file.name + ".tmp")
                tmp.writeText(JSONObject().put("at", now).put("full", if (full) now else old!!.optLong("full")).put("rows", rows).toString())
                tmp.renameTo(file)
            }
            return rows.keys().asSequence().mapNotNull { rows.optJSONObject(it) }.toList()
        }
    }

    private fun pull(session: Session, type: String, since: Long, book: String?): List<JSONObject> =
        sync(session, "GET", "?since=$since&type=$type" + (book?.let { "&book=${Http.enc(it)}" } ?: "")).arr(type)?.objects().orEmpty()

    private fun libraryRows(session: Session) = kept(session, "books", { it.str("book_hash") })

    /** One page read in Readest: its book, the page in Readest's own pages, when (unix seconds), for how long (seconds), and the book's page total then. */
    data class StatPage(val book: String, val page: Int, val start: Long, val duration: Int, val total: Int)

    /**
     * Readest's own reading statistics (page by page, as KOReader keeps them) changed after
     * [sinceMs], a page of [limit] at a time, and the cursor to go on from. Pages of a book whose
     * statistics you deleted in Readest, read before you did, are left out. Readest counts what
     * each account pulls a day, so this is asked for only what's new.
     */
    fun stats(session: Session, sinceMs: Long, limit: Int = 1000): Pair<List<StatPage>, Long> {
        val o = sync(session, "GET", "?since=$sinceMs&type=stats&limit=$limit")
        val deleted = o.arr("statBooks")?.objects().orEmpty()
            .mapNotNull { b -> b.str("book_hash")?.let { h -> b.long("deleted_at_ms")?.let { h to it } } }.toMap()
        var cursor = sinceMs
        val out = ArrayList<StatPage>()
        for (r in o.arr("statPages")?.objects().orEmpty()) {
            r.long("updated_at_ms")?.let { cursor = maxOf(cursor, it) }
            if (r.opt("deleted_at") != null && r.opt("deleted_at") != JSONObject.NULL) continue
            val book = r.str("book_hash") ?: continue
            val start = r.long("start_time") ?: continue
            if (deleted[book]?.let { start * 1000 < it } == true) continue
            val dur = (r.long("duration") ?: 0L).toInt()
            val page = (r.long("page") ?: continue).toInt()
            val total = (r.long("total_pages") ?: 0L).toInt()
            if (dur <= 0 || total <= 0) continue
            out += StatPage(book, page, start, dur, total)
        }
        return out to cursor
    }

    override val bringsHighlights = true

    /**
     * Your Readest highlights on this book, with their notes. Readest keeps notes under the file's
     * own hash (which may have no library entry) as well as the library copy's, so both are read.
     * Each is placed by the chapter its CFI points into. (After crosspoint-sync eafd58c/6dc24bd.)
     */
    override fun highlights(session: Session, link: Link): List<io.github.prithirajn.readync.source.Clipping> {
        // A book brought in from Readest is known by its Readest hash (its id there).
        val own = link.externalId?.takeIf { link.document == "$id:$it" }
        val hashes = (if (own != null) listOf(own) else listOfNotNull(runCatching { readestBook(session, link)?.first }.getOrNull(), link.document)).distinct()
        val out = LinkedHashMap<String, io.github.prithirajn.readync.source.Clipping>()
        for (hash in hashes) {
            // A copy Readest doesn't hold mustn't hide the other one.
            val notes = runCatching { kept(session, "notes", { it.idString("id") }, book = hash) }.getOrNull() ?: continue
            for (n in notes) {
                if (n.str("type") != "annotation") continue
                if (n.str("deleted_at") != null || n.str("deletedAt") != null) continue
                val owner = n.str("book_hash") ?: n.str("bookHash")
                if (owner != null && owner != hash) continue
                val text = n.str("text")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val id = n.idString("id") ?: continue
                val cfi = n.str("cfi")
                // epubcfi(/6/14!/4/2,…): the 7th item of the book's spine.
                val spine = cfi?.let { RX_1.find(it)?.groupValues?.get(1)?.toIntOrNull()?.let { s -> s / 2 - 1 } }
                val at = isoSeconds(n.opt("created_at") ?: n.opt("createdAt")).takeIf { it > 0 } ?: isoSeconds(n.opt("updated_at") ?: n.opt("updatedAt"))
                out.putIfAbsent(id, io.github.prithirajn.readync.source.Clipping(
                    id = "readest:$id", document = link.document, text = text,
                    note = n.str("note")?.trim()?.takeIf { it.isNotEmpty() }, chapter = null,
                    createdAt = at.takeIf { it > 0 } ?: System.currentTimeMillis() / 1000, spine = spine,
                ))
            }
        }
        return out.values.toList()
    }

    private fun squash(v: String?) = (v ?: "").lowercase().filter { it.isLetterOrDigit() }

    /** The Readest library book for [link]: under the book's own id, else the uploaded EPUB with its title and first author. Remembered. */
    private fun readestBook(session: Session, link: Link): Pair<String, String?>? {
        val known = session.data.optJSONObject("books") ?: JSONObject()
        known.optJSONObject(link.document)?.let { k -> k.str("hash")?.let { return it to k.str("meta") } }
        fun usable(b: JSONObject) = b.str("book_hash") != null && b.str("deleted_at") == null && b.str("uploaded_at") != null &&
            (b.str("format") ?: "EPUB").equals("EPUB", true)
        val library = libraryRows(session)
        var book = library.firstOrNull { usable(it) && it.str("book_hash") == link.document }
        if (book == null) {
            val title = squash(link.title).ifEmpty { return null }
            val author = squash(link.author?.split(RX_2)?.firstOrNull())
            book = library
                .filter { usable(it) && squash(it.str("title")) == title && (author.isEmpty() || squash(it.str("author")).startsWith(author)) }
                .maxByOrNull { it.str("updated_at") ?: "" }
        }
        val hash = book?.str("book_hash") ?: return null
        val meta = book.str("meta_hash")
        session.put("books", known.put(link.document, JSONObject().put("hash", hash).put("meta", meta ?: JSONObject.NULL)
            .put("pages", (book.opt("page_count") as? Number)?.toInt() ?: 0)))
        return hash to meta
    }

    /** Readest's copy of the book, through the reader key's download link. */
    private fun epub(session: Session, hash: String): EpubCfi.Book = EpubCfi.cached("readest|$hash") {
        val r = Http.request("GET", server(session) + "/books/" + Http.enc(hash), headers(session))
        if (r.code == 404) throw SkipException("This book isn't in your Readest library (upload the EPUB to Readest Cloud)")
        checkAnswer(r, name, authOn403 = false)
        val url = jsonOrNull(r.body)?.str("downloadUrl") ?: throw ServiceException("Readest gave no download link")
        Http.bytes(url, 80_000_000, timeoutMs = 60_000) ?: throw SkipException("Couldn't download Readest's copy of the book (or it's over 80 MB)")
    }

    /** One highlight as a Readest note, at its place in Readest's copy; the same id each time, so an edit updates it. */
    override fun postHighlight(session: Session, link: Link, percent: Int, clip: Clipping, previousId: String?): String? {
        val (hash, meta) = readestBook(session, link) ?: (link.document to null)
        val range = try {
            EpubCfi.highlightRange(epub(session, hash), clip.text, clip.spine, clip.start, clip.end)
        } catch (e: EpubCfi.EpubException) {
            throw SkipException("Couldn't place this highlight in Readest's copy of the book")
        }
        // A highlight that came from Readest is changed there in place (its own id), not added again.
        val own = clip.id.takeIf { it.startsWith("$id:") }?.removePrefix("$id:")
        val id = previousId ?: own ?: md5Hex("readync:${link.document}:${clip.id}").take(7)
        val created = (clip.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis() / 1000) * 1000
        val note = JSONObject().put("bookHash", hash).put("id", id).put("type", "annotation").put("cfi", range.cfi)
            .put("text", clip.text).put("style", "highlight").put("color", "yellow")
            .put("createdAt", created).put("updatedAt", maxOf(created, System.currentTimeMillis()))
        meta?.let { note.put("metaHash", it) }
        clip.note?.trim()?.takeIf { it.isNotEmpty() }?.let { note.put("note", it) }
        sync(session, "POST", "", JSONObject().put("books", JSONArray()).put("configs", JSONArray()).put("notes", JSONArray().put(note)))
        return id
    }

    // ---- Your Readest library, for books read only in Readest ----

    override val readsLibrary = true
    override val highlightsForOwnBooks = true

    /**
     * Every book in your Readest Cloud library with where you are in it: the library row's page
     * ([current, total], 1-based) and reading status, or the book's saved place when that's newer.
     * Unread books with no page turned stay out (they'd be Want to Read). Each book is known by
     * Readest's file hash, the same one CrossPoint and KOReader use, so a book also read there is
     * recognised and not brought in twice.
     */
    override fun library(session: Session): List<LibraryBook> {
        val books = libraryRows(session)
        val configs = runCatching { kept(session, "configs", { it.str("book_hash") }) }.getOrNull().orEmpty()
            .filter { it.str("deleted_at") == null }.associateBy { it.str("book_hash") }
        val out = ArrayList<LibraryBook>()
        for (b in books) {
            val hash = b.str("book_hash") ?: continue
            if (b.str("deleted_at") != null) continue
            val title = b.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            var page = pages(b.opt("progress"))
            var at = maxOf(isoSeconds(b.opt("updated_at")), isoSeconds(b.opt("reading_status_updated_at")))
            configs[hash]?.let { c ->
                val cAt = isoSeconds(c.opt("updated_at"))
                val cPage = pages(c.opt("progress"))
                if (cPage != null && (page == null || cAt > at)) { page = cPage; at = maxOf(at, cAt) }
            }
            val f = page?.let { (cur, total) -> if (total > 0) (cur.toDouble() / total).coerceIn(0.0, 1.0) else null }
            val status = when (b.str("reading_status")) {
                "finished" -> ReadStatus.FINISHED
                "abandoned" -> ReadStatus.DNF
                "reading" -> if ((f ?: 0.0) >= 0.98) ReadStatus.FINISHED else ReadStatus.READING
                // No status set: a book with pages turned is being read.
                else -> when {
                    f == null || (page.first ?: 0) <= 1 -> ReadStatus.TO_READ
                    f >= 0.98 -> ReadStatus.FINISHED
                    else -> ReadStatus.READING
                }
            }
            val meta = b.str("metadata")?.let { jsonOrNull(it) }
            val isbn = meta?.let { m -> (m.str("isbn") ?: m.str("identifier"))?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 10 || it.length == 13 } }
            out += LibraryBook(
                id = hash,
                title = title,
                author = b.str("author")?.trim()?.takeIf { it.isNotEmpty() },
                // A web cover Readest's metadata lookup found (Google Books, Open Library), when there is one.
                coverUrl = meta?.str("coverImageUrl")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                status = status,
                fraction = if (status == ReadStatus.FINISHED) 1.0 else f,
                updatedAt = at,
                keys = setOfNotNull("hash:$hash", isbn?.let { "isbn:$it" }),
                finishedAt = if (status == ReadStatus.FINISHED) isoSeconds(b.opt("reading_status_updated_at")).takeIf { it > 0 } ?: at.takeIf { it > 0 } else null,
                pageCount = (b.opt("page_count") as? Number)?.toInt()?.takeIf { it > 0 },
                mediaKind = "ebook",
                description = meta?.str("description")?.takeIf { it.isNotBlank() },
            )
        }
        return out
    }

    /** A Readest page pair, [current, total], from a JSON array or its text. */
    private fun pages(v: Any?): Pair<Int, Int>? {
        val a = when (v) {
            is JSONArray -> v
            is String -> runCatching { JSONArray(v) }.getOrNull()
            else -> null
        } ?: return null
        if (a.length() < 2) return null
        val cur = a.optInt(0, -1); val total = a.optInt(1, -1)
        return if (cur >= 0 && total > 0) cur to total else null
    }

    /** Readest has no separate finished mark: a finished book is its last place, sent as such. */
    override fun setStatus(session: Session, link: Link, status: ReadStatus) {
        if (status == ReadStatus.FINISHED) pushProgress(session, link, 100, Visibility.PRIVATE)
    }
}
