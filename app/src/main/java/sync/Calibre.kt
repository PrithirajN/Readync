package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.HttpResponse
import io.github.prithirajn.readync.net.NetworkException
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/**
 * Your calibre library's columns, both ways (5.30), beside [io.github.prithirajn.readync.trackers.CalibreTracker]:
 * progress, status, dates, rating, review, reading time and highlights go into them, and what they say that
 * Readync doesn't know comes back. All through calibre's own Content server on your network. calibre has no way
 * for an app to make columns, so they're made there once; Readync finds the ones that fit.
 *
 * - Only books already in calibre are written to (matched, or found by ISBN, title and author); none are added.
 * - What you typed on either side stays: a value Readync didn't put in calibre is never replaced, and calibre
 *   only fills in what's empty here.
 * - calibre is often off, or you're out: that's not an error, it's caught up the next time it answers.
 */
object Calibre {
    private const val KEY = "calibre"
    /** Book -> its number in calibre, what was last sent (by field), and how calibre keeps it. */
    private const val BOOKS = "calibre.books"
    @Volatile internal var longestMs = 60_000L
    private const val AWAY = "calibre.away"
    private const val WHOLE_EVERY_MS = 6 * 3_600_000L
    private const val FRESH_MS = 90_000L

    class CalibreException(message: String, val signIn: Boolean = false) : Exception(message)

    /** Something Readync can send, the kinds of column it fits in, and the kind to make for it (as calibre names it). */
    enum class Field(val id: String, val label: String, val types: Set<String>, val make: String, internal val names: Regex) {
        PROGRESS("progress", "Progress", setOf("int", "float", "text"), "Integers", Regex("percent|progress|pct|%|\\bperc")),
        STATUS("status", "Status", setOf("enumeration", "text", "bool"), "Text, with a fixed set of values: Reading, Finished", Regex("status|\\bread\\b|reading|finished|shelf")),
        STARTED("started", "Started on", setOf("datetime"), "Date", Regex("start|began|begun")),
        FINISHED("finished", "Finished on", setOf("datetime"), "Date", Regex("finish|complet|date.?read|read.?date|read.?on|\\bend")),
        RATING("rating", "Rating", setOf("rating"), "Ratings, or calibre's own", Regex("rating|stars|\\bmy")),
        REVIEW("review", "Review", setOf("comments"), "Long text, like comments", Regex("review")),
        TIME("time", "Time read", setOf("int", "float", "text"), "Integers (minutes)", Regex("time|minutes|hours|duration")),
        HIGHLIGHTS("highlights", "Highlights and notes", setOf("comments"), "Long text, like comments", Regex("highlight|annotation|quote|clipping|passages")),
    }

    class Column(val key: String, val name: String, val type: String, val display: JSONObject)

    /** calibre's own rating, beside the columns you made. */
    private val OWN_RATING = Column("rating", "calibre's own rating", "rating", JSONObject().put("allow_half_stars", true))

    // ---- what's kept ----

    /** Set up by the sync engine: what Readync has now. */
    @Volatile var library: () -> Snapshot? = { null }

    private const val ID = "calibre"
    private fun login(s: Snapshot): JSONObject? = s.service(ID).takeIf { it.linked && !it.needsReauth }?.credential?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun stamp(l: JSONObject) = l.optString("user") + "@" + l.optString("server")
    /** The columns and what they get, for the calibre that's linked now. */
    private fun saved(s: Snapshot): JSONObject? { val l = login(s) ?: return null; return s.extras[KEY]?.let { runCatching { JSONObject(it) }.getOrNull() }?.takeIf { it.optString("of") == stamp(l) } }
    private fun booksOf(s: Snapshot): JSONObject = s.extras[BOOKS]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    /** What its page shows. */
    class State(
        val library: String, val libraries: Map<String, String>, val columns: List<Column>, val chosen: Map<Field, String>,
        val matched: Int, val missing: List<String>, val okAt: Long, val awayAt: Long, val error: String?,
    )
    fun state(s: Snapshot): State? = saved(s)?.let { o ->
        State(
            o.optString("library"), strings(o.optJSONObject("libraries")), columns(o), chosen(o),
            booksOf(s).let { b -> b.keys().asSequence().count { b.optJSONObject(it)?.has("id") == true } },
            o.optJSONArray("missing")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            o.optLong("okAt"), s.extras[AWAY]?.toLongOrNull() ?: 0L, o.optString("error").takeIf { it.isNotBlank() },
        )
    }
    private fun strings(o: JSONObject?): Map<String, String> = o?.keys()?.asSequence()?.associateWith { o.optString(it) }.orEmpty()
    private fun columns(o: JSONObject): List<Column> = o.optJSONArray("columns")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Column(it.optString("key"), it.optString("name"), it.optString("type"), it.optJSONObject("display") ?: JSONObject()) }
    }.orEmpty() + OWN_RATING
    private fun chosen(o: JSONObject): Map<Field, String> = strings(o.optJSONObject("chosen")).let { m -> Field.entries.mapNotNull { f -> m[f.id]?.takeIf { it.isNotBlank() }?.let { f to it } }.toMap() }
    /** The column each thing goes into and comes from. */
    private fun wanted(o: JSONObject): Map<Field, Column> { val cols = columns(o).associateBy { it.key }; return chosen(o).mapNotNull { (f, k) -> cols[k]?.let { f to it } }.toMap() }

    private fun edit(store: Store, change: (JSONObject) -> Unit) = store.update { s ->
        val o = saved(s) ?: return@update s
        change(o); s.copy(extras = s.extras + (KEY to o.toString()))
    }

    /** calibre didn't answer just now: no error, only said on its page. */
    fun away(store: Store) = store.update { it.copy(extras = it.extras + (AWAY to "${System.currentTimeMillis() / 1000}")) }

    /** [field] goes to and comes from [column] from now on; null: neither. What was sent to the old one stays there. */
    fun choose(store: Store, field: Field, column: String?) = store.update { s ->
        val o = saved(s) ?: return@update s
        o.put("chosen", (o.optJSONObject("chosen") ?: JSONObject()).put(field.id, column ?: ""))
        shelves.clear()
        s.copy(extras = s.extras + (KEY to o.toString()) + (BOOKS to forgetting(booksOf(s), field).toString()))
    }
    private fun forgetting(b: JSONObject, field: Field): JSONObject = b.also { it.keys().forEach { k -> b.optJSONObject(k)?.let { e -> e.optJSONObject("sent")?.remove(field.id); e.optJSONObject("kept")?.remove(field.id) } } }

    /** Another of your libraries: its own columns and books. Books matched in the one before keep their match. */
    fun useLibrary(store: Store, id: String) {
        store.update { s ->
            val o = saved(s) ?: return@update s; val l = login(s) ?: return@update s
            o.put("library", id).remove("chosen"); l.put("library", id)
            s.copy(extras = s.extras + (KEY to o.toString()) - BOOKS, services = s.services + (ID to s.service(ID).copy(credential = l.toString())))
        }
        refreshColumns(store)
    }

    // ---- talking to calibre ----

    /** calibre's Content server. It asks for the sign-in with a one-time number (Digest), so the password itself isn't sent. */
    class Client internal constructor(val server: String, private val user: String, private val pass: String, val library: String = "") {
        private var ask: Map<String, String>? = null
        private var basic = false
        private var count = 0
        /** Short until it has answered once: it's often off, or on another network. */
        private var wait = 6_000

        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        fun inLibrary(id: String): Client = if (id == library) this else of(server, user, pass, id)
        private fun auth(method: String, uri: String): Map<String, String> {
            if (basic) return mapOf("Authorization" to "Basic " + java.util.Base64.getEncoder().encodeToString("$user:$pass".toByteArray()))
            val a = ask ?: return emptyMap()
            val realm = a["realm"].orEmpty(); val nonce = a["nonce"].orEmpty()
            val nc = "%08x".format(++count); val own = md5("$nonce$count${System.nanoTime()}").take(16)
            val secret = md5("$user:$realm:$pass"); val what = md5("$method:$uri")
            val answer = if (a["qop"] != null) md5("$secret:$nonce:$nc:$own:auth:$what") else md5("$secret:$nonce:$what")
            return mapOf("Authorization" to buildString {
                append("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", algorithm=MD5, response=\"$answer\"")
                if (a["qop"] != null) append(", qop=auth, nc=$nc, cnonce=\"$own\"")
                a["opaque"]?.let { append(", opaque=\"$it\"") }
            })
        }
        @Synchronized private fun send(method: String, path: String, body: String?): HttpResponse {
            // The address as it's asked for, with any folder the server sits in ("/calibre").
            val uri = java.net.URL(server).path.trimEnd('/') + path
            fun once() = Http.request(method, server + path, mapOf("Accept" to "application/json") + (if (body != null) mapOf("Content-Type" to "application/json") else emptyMap()) + auth(method, uri), body, timeoutMs = wait)
            // The next one after an absence gives up soon again.
            var r = try { once() } catch (e: NetworkException) { wait = 6_000; throw e }
            wait = 30_000
            if (r.code == 401) {
                val h = r.header("www-authenticate").orEmpty()
                if (user.isBlank()) throw CalibreException("calibre asks for a username and password.", signIn = true)
                basic = h.startsWith("Basic", true)
                if (!basic) { ask = Regex("(\\w+)=(?:\"([^\"]*)\"|([^,\\s]+))").findAll(h).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] } }; count = 0 }
                r = once()
                if (r.code == 401) throw CalibreException("calibre didn't accept that username and password.", signIn = true)
            }
            return r
        }
        private fun json(r: HttpResponse): JSONObject { check(r); return runCatching { JSONObject(r.body) }.getOrNull() ?: throw CalibreException("That address answered, but not like calibre's Content server.") }
        private fun check(r: HttpResponse) {
            if (r.code == 403) throw CalibreException(
                when {
                    "nonymous" in r.body -> "calibre only takes changes from a signed-in user. In calibre: Preferences › Sharing over the net › Require username and password, then add a user."
                    "restriction" in r.body -> "That calibre user is limited to part of the library, and calibre doesn't let such a user make changes. Use one without a restriction."
                    else -> "That calibre user isn't allowed to make changes. In calibre: Preferences › Sharing over the net › User accounts, let it make changes."
                }, signIn = true)
            if (!r.ok) throw CalibreException("calibre answered HTTP ${r.code}. Is that the address of its Content server?")
        }
        private fun enc(s: String) = Http.enc(s).replace("+", "%20")

        /** Library id -> name, the default one first. */
        fun libraries(): Map<String, String> {
            val o = json(send("GET", "/ajax/library-info", null)); val m = strings(o.optJSONObject("library_map"))
            if (m.isEmpty()) throw CalibreException("That address answered, but not like calibre's Content server.")
            val d = o.optString("default_library"); return (listOfNotNull(d.takeIf { it in m }) + m.keys).distinct().associateWith { m.getValue(it) }
        }
        private fun run(what: String, args: JSONArray): JSONObject {
            val o = json(send("POST", "/cdb/cmd/$what/0?library_id=" + enc(library), args.toString()))
            o.optString("err").takeIf { it.isNotBlank() }?.let { throw CalibreException("calibre: $it") }
            return o.optJSONObject("result") ?: throw CalibreException("calibre gave an answer Readync doesn't know.")
        }
        fun columns(): List<Column> = run("custom_columns", JSONArray()).let { o ->
            o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.takeIf { it.optString("datatype") != "composite" && !it.optBoolean("is_multiple") && it.optBoolean("editable", true) }
                ?.let { Column("#$k", it.optString("name").ifBlank { k }, it.optString("datatype"), it.optJSONObject("display") ?: JSONObject()) } }.sortedBy { it.name.lowercase() }.toList()
        }
        /** The books there (all, or those changed since [day]), with what [cols] say of each. */
        internal fun index(cols: List<Column> = emptyList(), day: java.time.LocalDate? = null): List<Entry> {
            val names = listOf("title", "authors", "identifiers", "formats", "last_modified") + cols.map { if (it.key.startsWith("#")) "*" + it.key.drop(1) else it.key }
            val o = run("list", JSONArray().put(JSONArray(names)).put("id").put(true).put(day?.let { "last_modified:\">=$it\"" } ?: "").put(-1))
            val ids = o.optJSONArray("book_ids") ?: JSONArray(); val d = o.optJSONObject("data") ?: JSONObject()
            fun of(k: String) = d.optJSONObject(k) ?: JSONObject()
            val t = of("title"); val a = of("authors"); val n = of("identifiers"); val f = of("formats"); val m = of("last_modified"); val values = cols.map { it.key to of(it.key) }
            fun list(x: Any?): List<String> = when (x) { is JSONArray -> (0 until x.length()).map { x.optString(it) }; is JSONObject -> list(x.opt("v")); null, JSONObject.NULL -> emptyList(); else -> x.toString().split(',').map { it.trim() } }
            return (0 until ids.length()).map { ids.getInt(it) }.map { id ->
                val who = a.opt("$id").let { x -> if (x is JSONArray) (0 until x.length()).joinToString(", ") { i -> plainName(x.optString(i)) } else x?.toString().orEmpty() }
                Entry(id, t.optString("$id"), who.takeIf { it.isNotBlank() && it != "Unknown" }, isbn13(n.optJSONObject("$id")?.optString("isbn")), library,
                    list(f.opt("$id")).map { it.uppercase() }.filter { it.isNotEmpty() }.sortedBy { if (it == "EPUB") 0 else if (it == "KEPUB") 1 else 2 },
                    seconds(m.opt("$id")) ?: 0L, values.mapNotNull { (k, v) -> plainValue(v.opt("$id"))?.let { k to it } }.toMap())
            }
        }

        // ---- what calibre's own readers keep for this user ----

        /** Places, highlights and bookmarks of books in a format, by "number:FORMAT". */
        fun annotations(which: List<Pair<Int, String>>): JSONObject {
            val out = JSONObject()
            for (some in which.chunked(120)) json(send("GET", "/book-get-annotations/" + enc(library) + "/" + some.joinToString("_") { "${it.first}-${enc(it.second)}" }, null)).let { o -> o.keys().forEach { k -> out.put(k, o.get(k)) } }
            return out
        }
        /** Adds to (or changes in) them; calibre keeps the newest of each. */
        fun annotate(book: Int, format: String, what: JSONObject) = check(send("POST", "/book-update-annotations/${enc(library)}/$book/${enc(format)}", what.toString()))
        fun setPlace(book: Int, format: String, device: String, cfi: String, share: Double) =
            check(send("POST", "/book-set-last-read-position/${enc(library)}/$book/${enc(format)}", JSONObject().put("device", device).put("cfi", cfi).put("pos_frac", share).toString()))
        /** The last few books read in the browser reader, in this library. */
        fun recent(): List<Int> = runCatching { json(send("GET", "/interface-data/update/x", null)) }.getOrElse { if (it is CalibreException && !it.signIn) return emptyList() else throw it }
            .optJSONArray("recently_read_by_user")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("library_id") == library }.map { it.optInt("book_id") } }.orEmpty().distinct()
        /** calibre's copy of a book. */
        fun file(book: Int, format: String): ByteArray {
            val path = "/get/${enc(format)}/$book/${enc(library)}"; val uri = java.net.URL(server).path.trimEnd('/') + path
            for (go in 0..1) {
                // Something small first: it settles the sign-in, which a download can't do on its own.
                if (go == 1 || synchronized(this) { ask == null && !basic }) check(send("GET", "/ajax/library-info", null))
                Http.bytes(server + path, 80_000_000, synchronized(this) { auth("GET", uri) }, 60_000)?.let { return it }
            }
            throw CalibreException("Couldn't download calibre's copy of the book.")
        }

        /** Makes [changes] to a book (none: just reads it) and returns it as calibre has it now; null when it's gone. */
        fun set(book: Int, changes: JSONObject): JSONObject? {
            val r = send("POST", "/cdb/set-fields/$book/" + enc(library), JSONObject().put("changes", changes).toString())
            // calibre has no "not found" here: a book that's gone is a server error, or an empty one.
            if (r.code == 404 || r.code >= 500) return null
            return json(r).optJSONObject("$book")?.takeIf { it.optString("title").isNotBlank() }
        }
    }

    /** A book in calibre: [formats] with the EPUB first, [changedAt] when anything about it last changed, and what its columns say. */
    class Entry internal constructor(val id: Int, val title: String, val author: String?, val isbn: String?, val library: String = "", val formats: List<String> = emptyList(), val changedAt: Long = 0L, internal val values: Map<String, Any> = emptyMap())

    /** calibre wraps a date as {…:0,"v":"2026-12-20T…"}. */
    private fun plainValue(v: Any?): Any? = when (v) { null, JSONObject.NULL -> null; is JSONObject -> v.opt("v"); is String -> v.takeIf { it.isNotBlank() }; else -> v }
    private fun seconds(v: Any?): Long? = plainValue(v)?.let { io.github.prithirajn.readync.trackers.isoSeconds(it) }?.takeIf { it > 0 }

    private val clients = java.util.concurrent.ConcurrentHashMap<String, Client>()
    private fun of(server: String, user: String, pass: String, library: String) = clients.getOrPut("$server|$user|$pass|$library") { Client(server, user, pass, library) }
    /** The calibre a login is for, or null when there's none in it. */
    fun client(login: JSONObject): Client? = login.optString("server").takeIf { it.isNotBlank() }?.let { of(it, login.optString("user"), login.optString("pass"), login.optString("library")) }

    /** A library's books as last read: the whole list now and then, only what changed in between. */
    private class Shelf(val books: LinkedHashMap<Int, Entry>, val whole: Long, val at: Long, val asked: String)
    private val shelves = java.util.concurrent.ConcurrentHashMap<String, Shelf>()
    fun entries(c: Client, now: Boolean = false): List<Entry> = synchronized(c) {
        val s = library(); val o = s?.let(::saved)?.takeIf { it.optString("library") == c.library }
        val cols = o?.let(::wanted).orEmpty().filterKeys { it != Field.HIGHLIGHTS }.values.toList(); val asked = cols.joinToString("|") { it.key }
        val key = "${c.server}|${c.library}"; val t = System.currentTimeMillis(); val had = shelves[key]?.takeIf { it.asked == asked && t - it.whole < WHOLE_EVERY_MS && !now }
        if (had != null && t - had.at < FRESH_MS) return had.books.values.toList()
        // A day to spare: calibre's days are the computer's, and a change can be a while in coming.
        val since = had?.let { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate().minusDays(1) }
        val got = c.index(cols, since); val books = LinkedHashMap(had?.books.orEmpty()); got.forEach { books[it.id] = it }
        shelves[key] = Shelf(books, had?.whole ?: t, t, asked)
        return books.values.toList()
    }

    /** "Austen, Jane" as "Jane Austen", so several authors can be listed together. */
    private fun plainName(n: String) = n.split(',').map { it.trim() }.let { if (it.size == 2) "${it[1]} ${it[0]}" else n }
    internal fun isbn13(raw: String?): String? {
        val d = raw.orEmpty().filter { it.isDigit() || it == 'X' || it == 'x' }.uppercase()
        return when (d.length) { 13 -> d; 10 -> runCatching { Isbn.to13(d) }.getOrNull() ?: d; else -> null }
    }

    /** "192.168.1.5" as calibre would be there: http, port 8080, and nothing after it. */
    internal fun address(typed: String): String {
        var a = typed.trim().substringBefore('#').substringBefore('?').trimEnd('/').removeSuffix("/opds").removeSuffix("/mobile").trimEnd('/')
        if (!a.startsWith("http://") && !a.startsWith("https://")) { a = "http://$a"; val host = a.removePrefix("http://").substringBefore('/'); if (':' !in host) a = a.replaceFirst(host, "$host:8080") }
        return a
    }

    // ---- setting up ----

    /** Its libraries, when that user may read and change them. Throws with what's wrong, in words. */
    fun checked(server: String, user: String, pass: String): Map<String, String> {
        val libs = try { Client(server, user, pass).libraries() } catch (e: NetworkException) {
            throw CalibreException("Couldn't reach calibre at ${server.substringAfter("://")}. Is its Content server running, and is this phone on the same Wi-Fi?")
        } catch (e: java.net.MalformedURLException) { throw CalibreException("That doesn't look like an address. It's like 192.168.1.5:8080.") }
        // An empty change, to a book that needn't be there: whether this user may make them.
        Client(server, user, pass, libs.keys.first()).set(1, JSONObject())
        return libs
    }

    /** Looks for columns that fit, once calibre is linked. */
    fun prepare(store: Store) {
        val s = store.snapshot; val l = login(s) ?: return
        if (saved(s) != null) return
        val c = client(l) ?: return; val libs = c.libraries(); val library = l.optString("library").takeIf { it in libs } ?: libs.keys.first()
        val cols = c.inLibrary(library).columns()
        store.update { x ->
            val o = JSONObject().put("of", stamp(l)).put("library", library).put("libraries", JSONObject(libs))
            x.copy(extras = x.extras + (KEY to keep(o, cols).toString()) - BOOKS)
        }
    }

    /** Looks at calibre's columns again (one made since, or taken away). */
    fun refreshColumns(store: Store) {
        val c = login(store.snapshot)?.let(::client) ?: return
        val cols = try { c.columns() } catch (e: NetworkException) { throw CalibreException("calibre isn't answering. Start its Content server and try again.") }
        shelves.clear()
        edit(store) { keep(it, cols).remove("error") }
    }

    private fun keep(o: JSONObject, cols: List<Column>): JSONObject {
        o.put("columns", JSONArray(cols.map { JSONObject().put("key", it.key).put("name", it.name).put("type", it.type).put("display", it.display) }))
        val had = o.optJSONObject("chosen") ?: JSONObject(); val all = cols + OWN_RATING
        val taken = strings(had).values.toMutableSet(); val next = JSONObject()
        for (f in Field.entries) {
            val was = if (had.has(f.id)) had.optString(f.id) else null
            // Yours stays, "don't send" too, unless its column is gone.
            val now = if (was != null && (was.isEmpty() || all.any { it.key == was })) was else guess(f, all.filter { it.key !in taken })?.key
            if (now != null) { next.put(f.id, now); taken += now }
        }
        return o.put("chosen", next)
    }

    /** The column that looks made for [f], by its name; of the kinds that fit, the best first. */
    internal fun guess(f: Field, cols: List<Column>): Column? =
        f.types.firstNotNullOfOrNull { t -> cols.filter { it.type == t && it.key != "rating" }.firstOrNull { c -> f.names.containsMatchIn((c.key.drop(1).replace('_', ' ') + " " + c.name).lowercase()) } }
            ?: OWN_RATING.takeIf { f == Field.RATING }

    // ---- what a book sends ----

    private fun status(c: Column, st: ReadStatus): Any? {
        val say = when (st) {
            ReadStatus.READING -> listOf("Reading", "Currently reading", "In progress", "Started")
            ReadStatus.FINISHED -> listOf("Finished", "Read", "Completed", "Complete", "Done")
            ReadStatus.PAUSED -> listOf("Paused", "On hold", "Abandoned for now")
            ReadStatus.DNF -> listOf("Did not finish", "DNF", "Abandoned", "Dropped", "Given up")
            ReadStatus.TO_READ -> listOf("To read", "Want to read", "TBR", "Unread", "Not started")
        }
        return when (c.type) {
            "bool" -> if (st == ReadStatus.FINISHED) true else null
            "enumeration" -> c.display.optJSONArray("enum_values")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().let { vs ->
                fun plain(x: String) = x.lowercase().filter { it.isLetter() }
                say.firstNotNullOfOrNull { w -> vs.firstOrNull { plain(it) == plain(w) } }
            }
            else -> say.first()
        }
    }
    private fun date(sec: Long): String = Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).toLocalDate().atTime(12, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime().format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    private fun html(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")

    /** Long text the way its column shows it: HTML, Markdown or plain. */
    private fun long(c: Column, paras: List<Pair<Char, String>>): String = when (c.display.optString("interpret_as")) {
        "markdown" -> paras.joinToString("\n\n") { (k, t) -> when (k) { '"' -> "> " + t.replace("\n", "\n> "); 'i' -> "*${t.replace('\n', ' ')}*"; else -> t } }
        "short-text", "long-text" -> paras.joinToString("\n\n") { (k, t) -> if (k == '"') "“$t”" else t }
        else -> paras.joinToString("") { (k, t) -> when (k) { '"' -> "<blockquote><p>${html(t)}</p></blockquote>"; 'i' -> "<p><em>${html(t)}</em></p>"; else -> "<p>${html(t)}</p>" } }
    }

    internal fun value(f: Field, c: Column, b: Book, marks: List<Highlights.Item>, secs: Long = 0L): Any? = when (f) {
        Field.PROGRESS -> if (b.status == ReadStatus.TO_READ || b.shownPercent == 0) null else when (c.type) {
            // A percentage column in calibre holds 0.62 and shows 62%.
            "float" -> if ("%" in c.display.optString("number_format")) b.shownPercent / 100.0 else b.shownPercent.toDouble()
            "int" -> b.shownPercent
            else -> "${b.shownPercent}%"
        }
        Field.STATUS -> (b.status ?: ReadStatus.READING.takeIf { b.shownPercent > 0 })?.let { status(c, it) }
        Field.STARTED -> b.startedAt?.takeIf { it > 0 }?.let(::date)
        Field.FINISHED -> if (b.status == ReadStatus.FINISHED) b.finishDay?.takeIf { it > 0 }?.let(::date) else null
        // calibre counts half stars, 0 to 10; a column without them gets whole ones.
        Field.RATING -> b.rating?.takeIf { it > 0 }?.let { r -> if (c.display.optBoolean("allow_half_stars")) Math.round(r * 2).toInt() else Math.round(r).toInt() * 2 }
        Field.REVIEW -> b.reviewText?.let { long(c, it.trim().split(Regex("\n\\s*\n")).map { p -> 'p' to p.trim() }) }
        Field.TIME -> (secs / 60).takeIf { it > 0 }?.let { m -> when { c.type == "text" -> if (m < 60) "${m}m" else "${m / 60}h ${m % 60}m"; unit(c) == 60.0 -> Math.round(m / 60.0 * 10) / 10.0; unit(c) < 1 -> m * 60; else -> m }.let { if (c.type == "int") Math.round((it as Number).toDouble()) else it } }
        Field.HIGHLIGHTS -> marks.takeIf { it.isNotEmpty() }?.let { l ->
            long(c, l.flatMap { i ->
                val note = KoHighlightSync.isNote(i.clip.id)
                val at = listOfNotNull(Exports.chapterName(i.clip), i.clip.page?.let { "p. $it" }, i.clip.percent?.takeIf { i.clip.page == null }?.let { "${Math.round(it * 100)}%" }).joinToString(" · ")
                listOfNotNull((if (note) 'p' else '"') to i.clip.text.trim(), i.clip.note?.trim()?.takeIf { it.isNotEmpty() && !note }?.let { 'p' to it }, at.takeIf { it.isNotEmpty() }?.let { 'i' to it })
            })
        }
    }

    /** The minutes in one of what a time column counts, by its name: hours, seconds, else minutes. */
    private fun unit(c: Column): Double = (c.key + " " + c.name).lowercase().let { if ("hour" in it || "hrs" in it) 60.0 else if ("sec" in it) 1 / 60.0 else 1.0 }

    // ---- what a book's columns say ----

    /** What the columns say of a book's reading. */
    class Reading(val status: ReadStatus?, val fraction: Double?, val started: Long?, val finished: Long?)

    private fun statusOf(v: Any?): ReadStatus? = when ("${v ?: ""}".lowercase().filter { it.isLetter() }) {
        "" -> null
        "true", "yes", "read", "finished", "finish", "complete", "completed", "done" -> ReadStatus.FINISHED
        "reading", "currentlyreading", "inprogress", "started" -> ReadStatus.READING
        "paused", "onhold", "hold", "abandonedfornow" -> ReadStatus.PAUSED
        "didnotfinish", "dnf", "abandoned", "dropped", "givenup" -> ReadStatus.DNF
        "toread", "wanttoread", "tbr", "unread", "notstarted" -> ReadStatus.TO_READ
        else -> null
    }
    private fun share(c: Column, v: Any?): Double? = number(v)?.let { n -> if (c.type == "float" && ("%" in c.display.optString("number_format") || (n > 0 && n < 1))) n else n / 100 }?.takeIf { it > 0 }?.coerceAtMost(1.0)
    private fun minutes(c: Column, v: Any?): Long? = (number(v)?.let { it * unit(c) } ?: Regex("(?:(\\d+)\\s*h\\w*)?\\s*(?:(\\d+)\\s*m\\w*)?").matchEntire("${v ?: ""}".trim())?.let { m -> (m.groupValues[1].toDoubleOrNull() ?: 0.0) * 60 + (m.groupValues[2].toDoubleOrNull() ?: 0.0) }
        ?: Regex("(\\d+):(\\d\\d)(?::\\d\\d)?").matchEntire("${v ?: ""}".trim())?.let { it.groupValues[1].toDouble() * 60 + it.groupValues[2].toDouble() })?.toLong()?.takeIf { it > 0 }

    /** What Readync itself put in a book's columns, by field. */
    private fun ownMarks(s: Snapshot, book: Int): JSONObject? = booksOf(s).let { b -> b.keys().asSequence().mapNotNull(b::optJSONObject).firstOrNull { it.optInt("id", -1) == book }?.optJSONObject("kept") }

    /** The reading [e]'s columns tell of; for [externalId] (null: all of it), leaving out what Readync wrote there. */
    fun columnReading(e: Entry, externalId: String?): Reading? {
        val s = library() ?: return null; val o = saved(s)?.takeIf { it.optString("library") == e.library } ?: return null
        val want = wanted(o); val ours = if (externalId == null) null else ownMarks(s, e.id)
        fun of(f: Field): Pair<Column, Any>? = want[f]?.let { c -> e.values[c.key]?.takeIf { mark(it).isNotEmpty() && ours?.optString(f.id) != mark(it) }?.let { c to it } }
        val status = statusOf(of(Field.STATUS)?.second); val f = of(Field.PROGRESS)?.let { (c, v) -> share(c, v) }
        val end = seconds(of(Field.FINISHED)?.second)
        // A finish day alone says it's finished; a start day alone says nothing about where you are.
        return Reading(status ?: if ((f ?: 0.0) >= 0.995 || (end != null && f == null)) ReadStatus.FINISHED else null, f, seconds(of(Field.STARTED)?.second), end).takeIf { it.status != null || it.fraction != null }
    }

    /** Books in calibre that are here already from a reader or app of their own, so they aren't brought in a second time. */
    fun heldElsewhere(all: List<Entry>): Set<Int> {
        val s = library() ?: return emptySet(); val finder = Finder(all)
        // CrossPoint's, and the stores', are recognised where a library is brought in.
        val there = setOf(null, io.github.prithirajn.readync.sync.ManualBooks.ORIGIN, ID, "kindle", "libby", "audible", "hoopla", "everand")
        return s.books.values.filter { it.origin !in there && it.title != null }.mapNotNull { finder.find(it)?.id }.toSet()
    }

    /** calibre's long text as plain words. */
    private fun words(html: String): String = if ('<' !in html) html.trim() else html.replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("(?i)</(p|div|blockquote|li|h\\d)>"), "\n\n").replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&").replace(Regex("[ \\t]*\n[ \\t]*"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()

    /** [b] with what's empty here filled from what you have in calibre. */
    private fun filled(b: Book, e: Entry, want: Map<Field, Column>, kept: JSONObject?): Book {
        fun of(f: Field): Pair<Column, Any>? = want[f]?.let { c -> e.values[c.key]?.takeIf { mark(it).isNotEmpty() && kept?.optString(f.id) != mark(it) }?.let { c to it } }
        var n = b
        // calibre's own rating is often one it downloaded with the book's details, not yours: only a column of your own counts.
        if (b.rating == null) of(Field.RATING)?.takeIf { it.first.key != "rating" }?.let { (_, v) -> number(v)?.takeIf { it > 0 }?.let { n = n.copy(rating = it / 2, reviewAsked = true) } }
        if (b.review.isNullOrBlank()) of(Field.REVIEW)?.let { (_, v) -> words("$v").takeIf { it.isNotEmpty() }?.let { n = n.copy(review = it, reviewAsked = true) } }
        if (b.startedAt == null) seconds(of(Field.STARTED)?.second)?.takeIf { it <= (b.finishedAt ?: Long.MAX_VALUE) }?.let { n = n.copy(startedAt = it) }
        if (b.finishedAt == null && b.status == ReadStatus.FINISHED) seconds(of(Field.FINISHED)?.second)?.let { n = n.copy(finishedAt = it) }
        return n
    }

    private fun mark(raw: Any?): String {
        val v = plainValue(raw)
        if (v == null || "$v".isBlank() || "$v" == "None" || "$v".startsWith("0101-01-01")) return ""
        (v as? Number)?.let { return it.toDouble().toString() }
        val t = "$v"
        // A day is the same day however it's written.
        if (t.length in 10..40 && t[4] == '-') io.github.prithirajn.readync.trackers.isoSeconds(t).takeIf { it != 0L }?.let { return "@$it" }
        return if (t.length < 40) t else Integer.toHexString(t.hashCode()) + ":" + t.length
    }

    /** Whether [f] may be written over what calibre has: nothing there, or only what Readync put there. */
    private fun mayWrite(f: Field, there: Any?, ours: Any, kept: String?): Boolean {
        val now = mark(there)
        if (now.isEmpty() || now == kept) return true
        // A place or status that came some other way (the KOReader or Kobo plugin): moved on, never back.
        return when (f) {
            Field.PROGRESS -> (number(ours) ?: 0.0) >= (number(there) ?: return false)
            Field.TIME -> kept != null && (number(ours) ?: return false) >= (number(there) ?: return false)
            Field.STATUS -> kept == null && "$there".lowercase().let { t -> listOf("finish", "complet", "done", "abandon", "true").none { it in t } && t != "read" }
            else -> false
        }
    }
    private fun number(v: Any?): Double? = (v as? Number)?.toDouble() ?: v?.toString()?.trim()?.removeSuffix("%")?.toDoubleOrNull()

    // ---- bringing it up to date ----

    /** The book in calibre that [b] is, if one is: the same ISBN, else the same title by the same author. */
    internal class Finder(entries: List<Entry>) {
        private val byIsbn = entries.filter { it.isbn != null }.associateBy { it.isbn }
        private val byTitle = entries.groupBy { Matcher.bookKey(it.title) }
        fun find(b: Book): Entry? {
            isbn13(b.isbn)?.let { byIsbn[it] }?.let { return it }
            val t = b.title ?: return null; val key = Matcher.bookKey(t)
            if (key.isEmpty()) return null
            val same = byTitle[key].orEmpty().filter { Matcher.sameBook(t, b.author, it.title, it.author) }
            // An author on both sides has to agree; without one, only when there's a single book it could be.
            return same.firstOrNull { b.author != null && it.author != null } ?: same.singleOrNull()
        }
    }

    /** The book in calibre each of yours is: as matched, else found; null for one you said isn't there, or are still to confirm. */
    private fun matches(s: Snapshot, o: JSONObject, books: List<Book>, all: List<Entry>): Map<String, Entry?> {
        val byId = all.associateBy { it.id }; val finder = Finder(all); val here = o.optString("library"); val T = io.github.prithirajn.readync.trackers.CalibreTracker
        fun of(ext: String?) = if (T.libraryOf(ext) == here) byId[T.number(ext)] else null
        return books.associate { b ->
            val l = s.link(ID, b.document)
            b.document to when {
                b.origin == ID -> of(b.document.removePrefix("$ID:"))
                l?.source == LinkSource.NONE -> null
                l?.externalId != null -> if (l.confirmed) of(l.externalId) else null
                else -> finder.find(b)
            }
        }
    }

    /** Time read, measured (not worked out from pages). */
    private fun time(b: Book, days: Map<String, ReadDay>?): Long = ReadingLog.bookTime(io.github.prithirajn.readync.source.SessionLog.load(), setOf(b.document) + b.aliases, null, b.percentage, true, days?.filterValues { !it.est })?.seconds ?: 0L

    /**
     * Brings your columns and Readync up to date with each other: what's empty here is filled from calibre,
     * then what changed here goes there. [force]: you asked, so calibre is looked at afresh and right away.
     */
    fun run(store: Store, force: Boolean = false) {
        if (login(store.snapshot) == null) { if (KEY in store.snapshot.extras) store.update { it.copy(extras = it.extras - KEY - BOOKS - AWAY) }; return }
        if (!store.snapshot.service(ID).enabled || (!force && (SyncEngine.busyUntil[ID] ?: 0L) > System.currentTimeMillis())) return
        val now = System.currentTimeMillis() / 1000
        try {
            prepare(store)
            val o = saved(store.snapshot) ?: return; val want = wanted(o)
            val c = login(store.snapshot)?.let(::client) ?: return; val started = System.nanoTime()
            if (want.isEmpty()) { store.update { it.copy(extras = it.extras - AWAY) }; edit(store) { it.remove("error"); it.put("okAt", now) }; return }
            val known = booksOf(store.snapshot); val all = entries(c, force)
            fun mine(s: Snapshot) = s.books.values.filter { it.title != null && (!it.held || it.origin == ID) && (it.status != null || it.percentage > 0) }.sortedByDescending { it.timestamp }
            val found = matches(store.snapshot, o, mine(store.snapshot), all)
            // From calibre.
            val minutesThere = HashMap<String, Long>()
            for ((doc, e) in found) {
                val had = known.optJSONObject(doc)
                if (e == null) { known.put(doc, JSONObject()); continue }
                val k = if (had?.optInt("id", -1) == e.id) had else JSONObject().put("id", e.id).also { known.put(doc, it) }
                want[Field.TIME]?.let { col -> e.values[col.key]?.takeIf { v -> k.optJSONObject("kept")?.optString(Field.TIME.id) != mark(v) }?.let { v -> minutes(col, v)?.let { minutesThere[doc] = it } } }
            }
            store.update { s ->
                val books = HashMap(s.books); val days = HashMap(s.readingDays); val today = java.time.LocalDate.now().toString()
                for ((doc, e) in found) { val b = books[doc] ?: continue; if (e != null) books[doc] = filled(b, e, want, known.optJSONObject(doc)?.optJSONObject("kept")) }
                // calibre has a total, not days: what it grows by since last time was read about now. Not for a book timed some other way.
                for ((doc, m) in minutesThere) {
                    val k = known.optJSONObject(doc) ?: continue; val was = if (k.has("minutes")) k.optLong("minutes") else m; val more = (m - was).toInt(); k.put("minutes", m)
                    val d = days[doc].orEmpty(); if (more !in 1..1440 || d.values.any { it.source != ID && !it.est && (it.minutes ?: 0) > 0 }) continue
                    days[doc] = d + (today to (d[today]?.copy(minutes = (d[today]?.minutes?.takeIf { d[today]?.source == ID } ?: 0) + more, source = ID, est = false) ?: ReadDay(minutes = more, source = ID)))
                }
                s.copy(books = books, readingDays = days)
            }
            keepBooks(store, known)
            // To calibre.
            val s = store.snapshot; val marks = if (Field.HIGHLIGHTS in want) Exports.books(s).associate { (b, i) -> b.document to i } else emptyMap()
            val ours = mine(s).map { b -> b to want.mapNotNull { (f, col) -> value(f, col, b, marks[b.document].orEmpty(), if (f == Field.TIME) time(b, s.readingDays[b.document]) else 0L)?.let { f to it } }.toMap() }
            var whole = true
            for ((b, values) in ours) {
                val e = known.optJSONObject(b.document) ?: continue; if (!e.has("id")) continue
                val sent = e.optJSONObject("sent") ?: JSONObject().also { e.put("sent", it) }; val kept = e.optJSONObject("kept") ?: JSONObject().also { e.put("kept", it) }
                val news = values.filter { (f, v) -> sent.optString(f.id) != mark(v) }
                if (news.isEmpty()) continue
                if ((System.nanoTime() - started) / 1_000_000 > longestMs) { whole = false; break }
                val there = c.set(e.getInt("id"), JSONObject())
                if (there == null) { shelves.clear(); known.remove(b.document); keepBooks(store, known); whole = false; continue } // gone from calibre: looked for again
                val write = news.filter { (f, v) -> mayWrite(f, there.opt(want.getValue(f).key), v, if (kept.has(f.id)) kept.optString(f.id) else null) }
                val after = if (write.isEmpty()) there else c.set(e.getInt("id"), JSONObject().also { j -> write.forEach { (f, v) -> j.put(want.getValue(f).key, v) } })
                    ?: throw CalibreException("calibre couldn't save ${b.displayTitle}. If a column was changed or taken away there, look at the columns again.")
                write.keys.forEach { f -> kept.put(f.id, mark(after.opt(want.getValue(f).key))) }
                news.forEach { (f, v) -> sent.put(f.id, mark(v)) }
                keepBooks(store, known)
            }
            val missing = ours.filter { (b, v) -> v.isNotEmpty() && known.optJSONObject(b.document)?.has("id") != true && s.link(ID, b.document)?.externalId == null }.map { it.first.displayTitle }
            store.update { it.copy(extras = it.extras - AWAY) }
            edit(store) { it.put("missing", JSONArray(missing.take(200))); it.remove("error"); if (whole) it.put("okAt", now) }
        } catch (e: NetworkException) {
            SyncEngine.busyUntil[ID] = System.currentTimeMillis() + 600_000; away(store)
        } catch (e: CalibreException) {
            if (e.signIn) store.updateService(ID) { it.copy(needsReauth = true, lastError = e.message) } else edit(store) { it.put("error", e.message) }
        }
    }
    private fun keepBooks(store: Store, b: JSONObject) { val t = b.toString(); store.update { it.copy(extras = it.extras + (BOOKS to t)) } }
}
