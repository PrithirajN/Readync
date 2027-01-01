package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.NetworkException
import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import io.github.prithirajn.readync.sync.NotionArt.Theme
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Your bookshelf in Notion, kept up to date after each sync. The page itself is a ready-made template you
 * duplicate into your own Notion ([TEMPLATE]): Notion doesn't let an app lay one out like that. Readync finds
 * its tables by name, takes the sample books out, and fills in your own, with the page's pictures drawn from them.
 *
 * One way, Readync to Notion. A row is written again only when something in it has changed, a row or picture you
 * delete isn't made again, and what only you fill in (up next, this month, challenges, notes) is never touched.
 */
object NotionShelf {
    /** Forwards to the template's public page in Notion, so the template can move without an update of the app. */
    const val TEMPLATE = "https://readync.github.io/notion"

    private const val VERSION = "2026-03-11"
    private const val KEY = "notion.page"
    /** Book -> which cover its row has. */
    private const val FRONTS = "$KEY.covers"
    private const val SAMPLE = "sample"
    /** In place of a cover's key: the row had one already, and it stays until the book gets another. */
    private const val KEPT = "?"
    private const val COVERS = "https://raw.githubusercontent.com/PrithirajN/Readync/main/assets/notion"
    private const val BANNERS = "https://www.notion.so/images/page-cover/"
    /** Days of reading put in the log: the latest go in early, the rest once every book is. */
    private const val LOG_DAYS = 365L
    private const val LATEST_DAYS = 30L
    /** Notion takes about three requests a second. */
    internal var pauseMs = 350L
    /** No new row is started after this long, so a sync isn't held up; the rest goes on the next ones. */
    internal var longestMs = 75_000L

    private const val BOOKS = "Books"; private const val AUTHORS = "Authors"; private const val SERIES = "Series"; private const val GENRES = "Genres"; private const val LOG = "Reading log"
    private const val HISTORY = "Reading history"; private const val HIGHLIGHTS = "Highlights"; private const val YEARS = "Yearly goals"; private const val STATS = "Reading stats"; private const val WINS = "Achievements"
    /** The pictures in the order they have on the page, for a copy whose files lost their names. */
    private val order = listOf("poster", "days", "months", "piles", "genres", "patchwork", "ratings", "average", "years", "formats", "authors", "finished", "writers", "weekdays")

    /** Draws a picture as PNG: set up by the app. Without it, the page keeps the template's pictures. */
    @Volatile internal var painter: ((NotionArt.Pic) -> ByteArray?)? = null

    // ---- what's kept ----

    private fun json(s: Snapshot, key: String): JSONObject = s.extras[key]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
    internal fun theme(s: Snapshot): Theme? = Theme.of(json(s, KEY).optString("theme"))
    fun on(s: Snapshot): Boolean = s.notionToken != null && s.notionParent != null && theme(s) != null
    /** Your copy's address, once it's found. */
    fun link(s: Snapshot): String? = json(s, KEY).optString("page").takeIf { it.isNotBlank() }?.let { "https://www.notion.so/" + it.replace("-", "") }

    /** Books in so far, and the books there are. */
    fun progress(s: Snapshot): Pair<Int, Int> { val r = json(s, "$KEY.$BOOKS"); val all = ShelfData.books(s); return all.count { r.has(it.document) } to all.size }

    /** Turns it on, or gives it another look: the same page, in other colours. */
    internal fun choose(store: Store, t: Theme) = store.update { s -> s.copy(extras = s.extras + (KEY to json(s, KEY).put("theme", t.id).toString())) }

    /** Another copy of the template: everything goes into it afresh, in the look you had. */
    fun moved(s: Snapshot): Snapshot { val t = theme(s); return forget(s).let { if (t == null) it else it.copy(extras = it.extras + (KEY to JSONObject().put("theme", t.id).toString())) } }

    /** Off: nothing in Notion is touched any more, and turning it on again starts afresh. */
    fun forget(s: Snapshot): Snapshot = s.copy(extras = s.extras.filterKeys { it != KEY && !it.startsWith("$KEY.") })
    fun stop(store: Store) = store.update { forget(it) }

    private class Run(val store: Store, val token: String, val parent: String) {
        val state = json(store.snapshot, KEY)
        private val kept = HashMap<String, JSONObject>()
        private val started = System.nanoTime()
        /** The first time takes longer: the samples go out and every picture goes in. */
        private val longest = if (state.has("pics")) longestMs else longestMs * 3
        private var seen = false
        fun late() = halt || System.nanoTime() - started > longest * 1_000_000
        /** Not when it was turned off, or given another page, in the meantime. */
        private fun put(key: String, o: JSONObject) { val t = o.toString(); store.update { if (KEY in it.extras && it.notionParent == parent) it.copy(extras = it.extras + (key to t)) else it } }
        /** The look may have been changed since this began: that one stays. */
        fun save() { json(store.snapshot, KEY).optString("theme").takeIf { it.isNotBlank() }?.let { state.put("theme", it) }; put(KEY, state) }
        /** What was written in a table: id -> (its row, what was last put there, the last of what you may change yourself). */
        fun rows(table: String): JSONObject = kept.getOrPut("$KEY.$table") { json(store.snapshot, "$KEY.$table") }
        fun row(table: String, id: String, page: String, hash: String, sticky: String) { put("$KEY.$table", rows(table).put(id, JSONArray(listOf(page, hash, sticky)))) }
        fun fronts(): JSONObject = kept.getOrPut(FRONTS) { json(store.snapshot, FRONTS) }
        fun adopt(table: String, found: JSONObject) { val o = rows(table); found.keys().forEach { if (!o.has(it)) o.put(it, found.get(it)) }; put("$KEY.$table", o); put(FRONTS, fronts()) }
        fun front(id: String, key: String) { put(FRONTS, fronts().put(id, key)) }
        fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
            // Before anything is written: with the page out of reach every row would look deleted.
            if (method != "GET" && !seen && state.optString("page").isNotBlank()) {
                seen = true
                val p = try { ask("GET", "/pages/${state.getString("page")}", null) } catch (e: Exports.ExportException) { if (!e.gone) throw e; null }
                if (p == null || p.optBoolean("in_trash")) throw Exports.ExportException(if (p == null) "Notion no longer lets Readync see your bookshelf page. On the page: ⋯ › Connections, and add your connection." else "Your bookshelf page is in Notion's bin. Restore it, or give Readync another copy.")
            }
            return ask(method, path, body)
        }
        private fun ask(method: String, path: String, body: JSONObject?): JSONObject {
            if (pauseMs > 0) Thread.sleep(pauseMs)
            return Exports.notionCall(token, method, path, body, VERSION)
        }
        /** Draws [pic] and hands it to Notion; null when it can't be drawn or Notion won't have it (the page does without). */
        fun upload(pic: NotionArt.Pic, name: String): String? = painter?.invoke(pic)?.let { upload(it, "$name.png", "image/png") }
        fun upload(bytes: ByteArray, name: String, type: String): String? {
            if (pauseMs > 0) Thread.sleep(pauseMs * 2)
            return try { Exports.notionUpload(token, bytes, name, type, VERSION) } catch (e: Exports.ExportException) { if (e.code == 401 || e.code == 429) throw e; null }
        }
        fun part(key: String): JSONObject = state.optJSONObject(key) ?: JSONObject().also { state.put(key, it) }
        /** A table's own part: its data source, and each column's id. Null when your copy doesn't have it. */
        fun table(name: String): JSONObject? = part("tables").optJSONObject(name)
        val asked = HashSet<String>()
    }

    // ---- finding your copy ----

    private class Scan(val tables: String?, val pics: List<Pair<String?, String>>, val boxes: List<String>, val pages: List<Pair<String, JSONObject>>)

    private fun JSONArray?.each(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }

    private fun kids(r: Run, id: String): List<JSONObject> {
        val out = ArrayList<JSONObject>(); var from: String? = null
        do {
            val a = r.call("GET", "/blocks/$id/children?page_size=100" + (from?.let { "&start_cursor=$it" } ?: ""))
            out += a.optJSONArray("results").each()
            from = a.optString("next_cursor").takeIf { a.optBoolean("has_more") && it.isNotBlank() && it != "null" }
        } while (from != null && out.size < 1000)
        return out
    }

    /** Everything on a page, inside its columns, boxes and tabs too, but not inside the pages and tables on it. */
    private fun scan(r: Run, page: String): Scan {
        var tables: String? = null; val pics = ArrayList<Pair<String?, String>>(); val boxes = ArrayList<String>(); val pages = ArrayList<Pair<String, JSONObject>>()
        var asked = 0
        fun look(id: String, depth: Int) {
            if (asked++ > 80) return
            for (b in kids(r, id)) {
                val me = b.optString("id"); val type = b.optString("type"); val o = b.optJSONObject(type)
                when (type) {
                    "child_page" -> if (o?.optString("title") == "Tables" && depth > 0) tables = me else pages += me to b
                    "child_database" -> Unit
                    "image" -> pics += (o?.let { it.optJSONObject(it.optString("type"))?.optString("url") }?.let { Regex("readync-([a-z]+)\\.png").find(it)?.groupValues?.get(1) }) to me
                    else -> { if (type == "callout") boxes += me; if (b.optBoolean("has_children") && depth < 7) look(me, depth + 1) }
                }
            }
        }
        look(page, 0)
        // A page with nothing but the tables page on it is still a copy.
        if (tables == null) pages.firstOrNull { it.second.optJSONObject("child_page")?.optString("title") == "Tables" }?.let { tables = it.first }
        return Scan(tables, pics, boxes, pages)
    }

    private fun locate(r: Run) {
        if (r.state.optString("page").isNotBlank()) return
        fun use(page: String, x: Scan): Boolean {
            val tables = x.tables ?: return false
            val found = kids(r, tables).filter { it.optString("type") == "child_database" }.associate { it.optJSONObject("child_database")?.optString("title").orEmpty() to it.optString("id") }
            if (BOOKS !in found) return false
            val named = x.pics.mapNotNull { (n, id) -> n?.let { it to id } }.toMap().ifEmpty { if (x.pics.size == order.size) order.zip(x.pics.map { it.second }).toMap() else emptyMap() }
            val t = JSONObject()
            for ((name, db) in found) {
                if (name.isBlank()) continue
                val ds = r.call("GET", "/databases/$db").optJSONArray("data_sources")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() } ?: continue
                t.put(name, JSONObject().put("ds", ds).put("props", columns(r, ds)))
            }
            r.state.put("tables", t).put("blocks", JSONObject().also { o -> named.forEach { (k, v) -> o.put(k, v) } }).put("boxes", JSONArray(x.boxes)).put("page", page)
            r.save()
            return true
        }
        val top = scan(r, r.parent)
        if (use(r.parent, top)) return
        // On the page you gave, the newest copy first.
        for ((id, _) in top.pages.sortedByDescending { it.second.optString("created_time") }.take(12)) if (use(id, scan(r, id))) return
        for (p in r.call("POST", "/search", JSONObject().put("query", "My Bookshelf").put("page_size", 10).put("filter", JSONObject().put("property", "object").put("value", "page"))).optJSONArray("results").each())
            if (use(p.optString("id"), scan(r, p.optString("id")))) return
        throw Exports.ExportException("Readync can't find the bookshelf in your Notion yet. Get the template, press Duplicate (the two squares, top right), then on your copy: ⋯ › Connections, and add your connection.")
    }

    private fun columns(r: Run, ds: String): JSONObject {
        val found = r.call("GET", "/data_sources/$ds").optJSONObject("properties") ?: JSONObject()
        return JSONObject().also { o -> found.keys().forEach { n -> found.optJSONObject(n)?.optString("id")?.takeIf { it.isNotBlank() }?.let { o.put(n, it) } } }
    }

    /** The columns that are still there, by the names they had: renaming one in Notion doesn't matter. */
    private fun again(r: Run, t: JSONObject) {
        val had = t.getJSONObject("props"); val now = columns(r, t.getString("ds")); val there = now.keys().asSequence().map { now.getString(it) }.toSet()
        t.put("props", JSONObject().also { o -> had.keys().forEach { n -> if (had.getString(n) in there) o.put(n, had.getString(n)) } })
        r.save()
    }

    /** Takes the template's sample rows out. True once there are none left. */
    private fun clear(r: Run): Boolean {
        val done = r.state.optJSONArray("cleared") ?: JSONArray().also { r.state.put("cleared", it) }
        val names = (0 until done.length()).map { done.getString(it) }
        for (name in r.part("tables").keys().asSequence().toList()) {
            if (name in names) continue
            val t = r.table(name)!!; val id = t.getJSONObject("props").optString("Readync ID")
            if (id.isNotBlank()) while (true) {
                val found = r.call("POST", "/data_sources/${t.getString("ds")}/query", JSONObject().put("page_size", 100).put("filter", JSONObject().put("property", id).put("rich_text", JSONObject().put("equals", SAMPLE)))).optJSONArray("results").each()
                if (found.isEmpty()) break
                for (p in found) {
                    if (r.late()) return false
                    try { r.call("PATCH", "/pages/${p.optString("id")}", JSONObject().put("in_trash", true)) } catch (e: Exports.ExportException) { if (!e.gone) throw e }
                }
                // Notion may still list what has just gone; each is asked for once more at most.
                if (found.size < 100) break
            }
            done.put(name); r.save()
        }
        return true
    }

    /** A page filled before (from another phone, or before Readync was installed again): its rows are taken on, not made twice. */
    private fun adopt(r: Run) {
        if (r.state.optBoolean("adopted")) return
        for (name in listOf(BOOKS, AUTHORS, SERIES, GENRES, LOG, HISTORY, HIGHLIGHTS, YEARS, STATS)) {
            val t = r.table(name) ?: continue; val p = t.getJSONObject("props"); val id = p.optString("Readync ID").ifBlank { continue }
            val found = JSONObject(); var from: String? = null; var asked = 0
            do {
                val a = r.call("POST", "/data_sources/${t.getString("ds")}/query", JSONObject().put("page_size", 100).put("filter", JSONObject().put("property", id).put("rich_text", JSONObject().put("is_not_empty", true))).also { o -> from?.let { o.put("start_cursor", it) } })
                for (row in a.optJSONArray("results").each()) {
                    // Properties come by name; a column's id is the same whatever it's called now.
                    val cols = row.optJSONObject("properties") ?: continue
                    fun col(n: String): JSONObject? = p.optString(n).takeIf { it.isNotBlank() }?.let { want -> cols.keys().asSequence().mapNotNull { cols.optJSONObject(it) }.firstOrNull { it.optString("id") == want } }
                    val mine = col("Readync ID")?.optJSONArray("rich_text").each().joinToString("") { it.optString("plain_text") }
                    if (mine.isBlank() || mine == SAMPLE || found.has(mine)) continue
                    val sticky = when (name) { BOOKS -> "Status"; HIGHLIGHTS -> "Colour"; else -> null }?.let { col(it)?.optJSONObject("select")?.optString("name") }?.takeIf { it.isNotBlank() }
                    // "Up next" is yours, over "To read".
                    found.put(mine, JSONArray(listOf(row.optString("id"), "", sticky?.let { select(if (it == "Up next") "To read" else it).toString() } ?: "")))
                    // Still one of the patterns Readync puts there itself: its cover may take that place.
                    if (name == BOOKS && row.optJSONObject("cover")?.optJSONObject("external")?.optString("url").orEmpty().let { u -> u.startsWith(BANNERS) && u.removePrefix(BANNERS).removeSuffix(".jpg") in prints }) r.part("plain").put(mine, true)
                    if (name == BOOKS && !r.rows(BOOKS).has(mine) && (col("Cover")?.optJSONArray("files")?.length() ?: 0) > 0) r.fronts().put(mine, KEPT)
                }
                from = a.optString("next_cursor").takeIf { a.optBoolean("has_more") && it.isNotBlank() && it != "null" }
            } while (from != null && asked++ < 200)
            r.adopt(name, found)
        }
        r.state.put("adopted", true); r.save()
    }

    // ---- small pieces ----

    private fun text(t: String) = Exports.rich(t)
    private fun title(t: String) = JSONObject().put("title", text(t.trim().take(1900).ifEmpty { "Untitled" }))
    private fun words(t: String?): JSONObject = JSONObject().put("rich_text", if (t.isNullOrBlank()) JSONArray() else text(t.trim().take(1990)))
    /** Longer than one piece may be: a few of them. */
    private fun long(t: String?): JSONObject = JSONObject().put("rich_text", if (t.isNullOrBlank()) JSONArray() else text(t.trim().take(15_000)))
    private fun date(d: LocalDate?): JSONObject = JSONObject().put("date", d?.let { JSONObject().put("start", it.toString()) } ?: JSONObject.NULL)
    private fun number(v: Number?): JSONObject = JSONObject().put("number", v ?: JSONObject.NULL)
    private fun check(v: Boolean): JSONObject = JSONObject().put("checkbox", v)
    private fun select(v: String?): JSONObject = JSONObject().put("select", v?.let { JSONObject().put("name", it.replace(",", " ").take(100)) } ?: JSONObject.NULL)
    private fun several(v: List<String>): JSONObject = JSONObject().put("multi_select", JSONArray(v.map { it.replace(",", " ").trim().take(100) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.map { JSONObject().put("name", it) }))
    private fun linked(ids: List<String?>): JSONObject = JSONObject().put("relation", JSONArray(ids.filterNotNull().distinct().map { JSONObject().put("id", it) }))
    private fun uploaded(id: String) = JSONObject().put("type", "file_upload").put("file_upload", JSONObject().put("id", id))
    private fun outside(url: String) = JSONObject().put("type", "external").put("external", JSONObject().put("url", url))
    private fun file(f: JSONObject): JSONObject = JSONObject().put("files", JSONArray(listOf(JSONObject(f.toString()).put("name", "cover"))))

    private val prints = listOf("met_william_morris_1875", "met_william_morris_1877_willow", "met_william_morris_1878", "met_silk_kashan_carpet", "met_the_unicorn_in_captivity", "met_fitz_henry_lane", "met_frederic_edwin_church_1871", "met_cezanne_1890",
        "met_henry_lerolle_1885", "met_canaletto_1720", "met_bruegel_1565", "met_camille_pissarro_1896", "met_vincent_van_gogh_cradle", "met_vincent_van_gogh_oleanders", "rijksmuseum_jansz_1649", "rijksmuseum_avercamp_1608",
        "woodcuts_1", "woodcuts_2", "woodcuts_3", "woodcuts_4", "woodcuts_5", "woodcuts_6", "woodcuts_7", "woodcuts_8", "woodcuts_9", "woodcuts_10", "woodcuts_11", "woodcuts_13", "woodcuts_14", "woodcuts_15", "woodcuts_16")
    /** A banner for a page: one of Notion's own pictures, always the same one for the same name. */
    private fun banner(name: String) = outside(BANNERS + prints[Math.floorMod(name.lowercase().hashCode(), prints.size)] + ".jpg")

    // ---- rows ----

    /**
     * Brings one row up to date and says where it is; null when you deleted it or there's no time left for a new one.
     * [sticky]: what you may change in Notion yourself, written only when it's changed in Readync. [once]: written with a new row only.
     */
    private fun put(r: Run, table: String, id: String, icon: String, name: String, fields: Map<String, JSONObject>, sticky: Pair<String, JSONObject>? = null, stamp: String = "", front: (() -> JSONObject?)? = null, top: (() -> JSONObject?)? = null, once: () -> Map<String, JSONObject> = { emptyMap() }): String? {
        val t = r.table(table) ?: return null
        val had = r.rows(table).optJSONArray(id)
        val hash = Integer.toHexString((fields.entries.joinToString("|") { it.key + it.value } + stamp).hashCode()); val mine = sticky?.second?.toString().orEmpty()
        if (had != null && had.getString(0) == "-") return null
        if (had != null && had.getString(1) == hash && had.optString(2) == mine && top == null) return had.getString(0)
        if (r.late()) return had?.getString(0)
        // Its answer was lost last time: it may be there already.
        val at = had?.getString(0) ?: if (r.state.optString("pending") == "$table/$id") find(r, t, id) else null
        val add = LinkedHashMap(fields)
        if (sticky != null && (had == null || had.optString(2) != mine)) add[sticky.first] = sticky.second
        front?.invoke()?.let { add["Cover"] = it }
        if (at == null) { add.putAll(once()); add["Readync ID"] = words(id) }
        // A book's page has its cover for a banner; the others one of Notion's pictures.
        val over = top?.invoke()
        fun body() = (if (over == null) JSONObject() else JSONObject().put("cover", over)).put("properties", JSONObject().also { o -> add.forEach { (n, v) -> t.getJSONObject("props").optString(n).takeIf { it.isNotBlank() }?.let { o.put(it, v) } } })
        try {
            val page = if (at != null) { write(r, t, "PATCH", "/pages/$at", ::body); at }
            else {
                r.state.put("pending", "$table/$id"); r.save()
                val p = write(r, t, "POST", "/pages") { body().put("parent", JSONObject().put("type", "data_source_id").put("data_source_id", t.getString("ds"))).put("icon", JSONObject().put("type", "emoji").put("emoji", icon)).put("cover", over ?: banner(name)) }
                    .optString("id").ifBlank { throw Exports.ExportException("Notion didn't add a row") }
                r.row(table, id, p, hash, mine); r.state.remove("pending"); r.save()
                p
            }
            r.row(table, id, page, hash, mine)
            return page
        } catch (e: Exports.ExportException) {
            if (at == null || !e.gone) throw e
            r.row(table, id, "-", "", "") // You deleted this row: it stays deleted.
            return null
        }
    }

    /** A write that a column you deleted in Notion would spoil: tried again with the columns still there. */
    private fun write(r: Run, t: JSONObject, method: String, path: String, body: () -> JSONObject): JSONObject = try {
        r.call(method, path, body())
    } catch (e: Exports.ExportException) {
        if (e.gone || e.code != 400) throw e
        val had = t.getJSONObject("props").length()
        again(r, t)
        if (t.getJSONObject("props").length() == had) throw e
        r.call(method, path, body())
    }

    private fun find(r: Run, t: JSONObject, id: String): String? {
        val f = t.getJSONObject("props").optString("Readync ID").ifBlank { return null }
        return r.call("POST", "/data_sources/${t.getString("ds")}/query", JSONObject().put("page_size", 1).put("filter", JSONObject().put("property", f).put("rich_text", JSONObject().put("equals", id.take(1990))))).optJSONArray("results").each().firstOrNull()?.optString("id")?.takeIf { it.isNotBlank() }
    }

    // ---- covers ----

    /** A book's own cover, or the one drawn for it when it has none. */
    internal fun coverOf(b: Book): String = b.coverUrl?.takeIf { (it.startsWith("https://") || it.startsWith("file:")) && it.length < 1900 } ?: NotionArt.coverKey(b.displayTitle, b.author)
    /** The kind of picture [b] is, as a file's ending; null when it isn't one. */
    internal fun kind(b: ByteArray): String? = when { b.size < 12 -> null; b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpeg"; b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> "png"; String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "webp"; else -> null }

    /** Sites whose covers Notion can show by their address. From anywhere else the picture itself is handed over, or one is drawn when it's gone. */
    private fun steady(url: String): Boolean = runCatching { java.net.URI(url).host.lowercase() }.getOrNull()?.let { h -> covers.any { h == it || h.endsWith(".$it") } } == true
    internal var covers = listOf("hardcover.app", "mzstatic.com", "seekquel.app", "openlibrary.org", "archive.org", "gr-assets.com", "media-amazon.com", "ssl-images-amazon.com", "thestorygraph.com", "googleusercontent.com", "books.google.com", "githubusercontent.com")

    private fun cover(r: Run, b: Book): JSONObject {
        val key = coverOf(b)
        if (key.startsWith("https://") && steady(key)) return outside(key)
        // Handed over once: the author's card and the read-through show the same one.
        val sent = r.part("sent"); val k = Integer.toHexString(key.hashCode())
        sent.optString(k).takeIf { it.isNotBlank() }?.let { return uploaded(it) }
        val own = if (!key.startsWith("drawn:")) runCatching { io.github.prithirajn.readync.net.Http.bytes(key) }.getOrNull() else null
        val type = own?.let(::kind)
        val id = (if (own != null && type != null) r.upload(own, "cover.$type", "image/$type") else r.upload(NotionArt.cover(b.displayTitle, b.author), "cover")) ?: return outside("$COVERS/nocover.png")
        sent.put(k, id)
        return uploaded(id)
    }

    // ---- what goes in ----

    private fun named(r: Run, table: String, name: String, icon: String, b: Book): String? =
        put(r, table, name.lowercase(), icon, name, mapOf("Name" to title(name)), once = { mapOf("Picture" to file(cover(r, b))) })

    private fun book(r: Run, s: Snapshot, b: Book, sessions: List<ReadingSession>): String? {
        // Once a run is enough: the log, the read-throughs and the highlights all ask for it.
        if (!r.asked.add(b.document)) return r.rows(BOOKS).optJSONArray(b.document)?.getString(0)?.takeIf { it != "-" }
        val had = r.rows(BOOKS).optJSONArray(b.document)
        if (had?.getString(0) == "-" || had == null && r.late()) return null
        val writers = ShelfData.authors(b).map { named(r, AUTHORS, it, "🖋️", b) }
        val series = ShelfData.series(s, b); val row = series?.let { named(r, SERIES, it.first, "✨", b) }
        val genres = ShelfData.genres(s, b).map { named(r, GENRES, it, "🎭", b) }
        val waiting = b.status == ReadStatus.TO_READ; val key = coverOf(b); val feel = ShelfData.feel(s, b)
        val fields = linkedMapOf(
            "Title" to title(ShelfData.title(b)), "Author" to linked(writers), "Series" to linked(listOf(row)), "Genres" to linked(genres), "Number in series" to number(series?.second),
            "Progress" to words(if (waiting) null else ShelfData.bar(b.shownPercent)), "Percent" to number(b.shownPercent / 100.0),
            "Stars" to words(b.rating?.takeIf { it > 0 }?.let(ShelfData::stars)), "Rating" to number(b.rating?.takeIf { it > 0 }),
            "Started" to date(b.startedAt?.takeIf { it > 0 }?.let(ShelfData::day)), "Finished" to date(b.finishedAt?.takeIf { it > 0 && b.status == ReadStatus.FINISHED }?.let(ShelfData::day)),
            "Last read" to date(b.timestamp.takeIf { it > 0 && !waiting }?.let(ShelfData::day)), "Release" to date(ShelfData.release(s, b)), "Published" to select(s.facts[b.document]?.year?.takeIf { it in 1..2200 }?.toString()),
            "Pages" to number(b.pageCount?.takeIf { it > 0 }), "Format" to select(ShelfData.format(b)), "Owned" to check(b.owned), "Favourite" to check(b.favorite), "Shelves" to several(b.shelves),
            "Summary" to long(b.description), "Review" to long(b.reviewText), "Time read" to words(ShelfData.time(s, b, sessions)), "ISBN" to words(b.isbn),
            "Readers' rating" to number(feel.rating), "Pace" to select(feel.pace), "Moods" to several(feel.moods), "Tropes" to several(feel.tropes), "Content warnings" to several(feel.warnings),
        )
        val last = r.fronts().optString(b.document); val fresh = last != key && last != KEPT
        // The banner goes on once for each cover, so one you pick in Notion stays; on a page taken on from another phone only a pattern makes way.
        val tops = r.part("tops"); val mark = Integer.toHexString(key.hashCode()); val bare = tops.optString(b.document) != mark && (last != KEPT || r.part("plain").has(b.document))
        val page = put(r, BOOKS, b.document, "📖", ShelfData.title(b), fields, "Status" to select(ShelfData.status(b)), stamp = key, front = { if (fresh) file(cover(r, b)) else null }, top = if (bare) ({ cover(r, b) }) else null)
        if ((bare || last == KEPT) && page != null && !r.late()) { tops.put(b.document, mark); r.save() }
        // A cover you chose in Notion stays until the book gets another one in Readync.
        if (last != key && page != null && r.rows(BOOKS).optJSONArray(b.document) != null) r.front(b.document, key)
        return page
    }

    /** The colours the page's boxes and banner take on with each look. */
    private fun look(r: Run, t: Theme) {
        if (r.state.optString("look") == t.id) return
        val (banner, box) = when (t) { Theme.PRINT -> "met_william_morris_1878" to "default"; Theme.MIDNIGHT -> "webb1" to "blue_background"; Theme.GARDEN -> "met_william_morris_1877_willow" to "green_background" }
        // The first time, the template's own banner is already right for the first look, and may be yours by now.
        if (r.state.has("look") || t != Theme.PRINT) {
            r.call("PATCH", "/pages/${r.state.getString("page")}", JSONObject().put("cover", outside("$BANNERS$banner.jpg")))
            for (i in 0 until (r.state.optJSONArray("boxes")?.length() ?: 0)) try {
                r.call("PATCH", "/blocks/${r.state.getJSONArray("boxes").getString(i)}", JSONObject().put("callout", JSONObject().put("color", box)))
            } catch (e: Exports.ExportException) { if (e.code == 401 || e.code == 429) throw e }
        }
        r.state.put("look", t.id); r.save()
    }

    /** Draws again the pictures that would look different now. One you deleted is left out from then on. */
    private fun pictures(r: Run, pics: Map<String, NotionArt.Pic>) {
        val ids = r.part("blocks"); val had = r.part("pics")
        for ((k, pic) in pics) {
            if (!ids.has(k) || had.optString(k) == pic.stamp) continue
            val id = r.upload(pic, "readync-$k") ?: continue
            try {
                r.call("PATCH", "/blocks/${ids.getString(k)}", JSONObject().put("image", JSONObject().put("file_upload", JSONObject().put("id", id))))
                had.put(k, pic.stamp)
            } catch (e: Exports.ExportException) {
                if (!e.gone) throw e
                ids.remove(k)
            }
            r.save()
        }
    }

    /** The achievements in your copy: (row, by pages or by books, how many it takes). */
    private fun wins(r: Run): List<Triple<String, Boolean, Int>> {
        val t = r.table(WINS) ?: return emptyList()
        if (!r.state.has("wins")) {
            val a = JSONArray()
            for (p in r.call("POST", "/data_sources/${t.getString("ds")}/query", JSONObject().put("page_size", 100)).optJSONArray("results").each()) {
                val o = p.optJSONObject("properties") ?: continue
                val need = o.optJSONObject("Needed")?.optDouble("number")?.takeIf { !it.isNaN() && it > 0 }?.toInt() ?: continue
                a.put(JSONArray(listOf(p.optString("id"), o.optJSONObject("Kind")?.optJSONObject("select")?.optString("name") == "Pages", need)))
            }
            r.state.put("wins", a); r.save()
        }
        val a = r.state.getJSONArray("wins")
        return (0 until a.length()).map { a.getJSONArray(it).let { x -> Triple(x.getString(0), x.getBoolean(1), x.getInt(2)) } }
    }

    /** Whether the page [parent] is a copy of the template. */
    internal fun isCopy(store: Store, token: String, parent: String): Boolean = runCatching { scan(Run(store, token, parent), parent).tables != null }.getOrDefault(false)

    private val turn = java.util.concurrent.locks.ReentrantLock()
    private val busy = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Whether it's being filled right now, by a sync or by hand. */
    val filling: kotlinx.coroutines.flow.StateFlow<Boolean> get() = busy
    /** What it's doing, for the live alert: how many of how many, where that's known. */
    data class Step(val what: String, val done: Int = 0, val total: Int = 0)
    private val doing = kotlinx.coroutines.flow.MutableStateFlow(Step("Finding your page"))
    val step: kotlinx.coroutines.flow.StateFlow<Step> get() = doing
    /** You pressed Stop: nothing new is started. */
    @Volatile internal var halt = false
    /** Asked for by hand, it goes on for up to this long. */
    internal var handMs = 60 * 60_000L

    internal fun say(what: String, done: Int = 0, total: Int = 0) { doing.value = Step(what, done, total) }

    // Either kind of bookshelf: the template's copy, or a table of your own ([NotionOwn]).
    fun either(s: Snapshot): Boolean = on(s) || NotionOwn.on(s)
    fun eitherMore(s: Snapshot): Boolean = if (NotionOwn.on(s)) NotionOwn.more(s) else more(s)
    fun eitherProgress(s: Snapshot): Pair<Int, Int> = if (NotionOwn.on(s)) NotionOwn.progress(s) else progress(s)
    fun eitherLink(s: Snapshot): String? = if (NotionOwn.on(s)) NotionOwn.link(s) else link(s)
    private fun fill(store: Store, sessions: List<ReadingSession>) = if (NotionOwn.on(store.snapshot)) NotionOwn.run(store, sessions) else run(store, sessions)

    /** Whether rows are still to go in, as of the last time (books, or older log days and highlights). */
    fun more(s: Snapshot): Boolean = json(s, KEY).let { if (it.has("more")) it.optBoolean("more") else progress(s).let { (done, all) -> done < all } }

    /** Asked for by hand: goes on, one stretch after another, until everything is in. */
    fun finish(store: Store, sessions: () -> List<ReadingSession>) {
        // A sync may be filling it: this goes on after that.
        turn.lock(); busy.value = true
        try {
            val started = System.nanoTime()
            while (!halt && either(store.snapshot) && eitherMore(store.snapshot) && System.nanoTime() - started < handMs * 1_000_000) fill(store, sessions())
        }
        catch (e: NetworkException) { throw Exports.ExportException("Couldn't reach Notion; it carries on at the next sync.") }
        finally { busy.value = false; turn.unlock() }
    }

    /** Finds your copy the first time, then brings its numbers, pictures and rows up to date: what you look at most first. */
    fun push(store: Store, sessions: List<ReadingSession>) {
        // "Send now" during a sync: one at a time, or a row would be made twice.
        if (!turn.tryLock()) return
        busy.value = true
        try { fill(store, sessions) }
        catch (e: NetworkException) { throw Exports.ExportException("Couldn't reach Notion; it carries on at the next sync.") }
        finally { busy.value = false; turn.unlock() }
    }

    private fun run(store: Store, sessions: List<ReadingSession>) {
        val s = store.snapshot; val now = System.currentTimeMillis(); val today = ShelfData.day(now / 1000)
        val t = theme(s) ?: return
        val r = Run(store, s.notionToken ?: return, s.notionParent ?: return)
        if (!r.state.has("pics")) doing.value = Step("Finding your page")
        locate(r)
        if (!clear(r)) { r.state.put("more", true); r.save(); return }
        adopt(r)
        look(r, t)
        val x = ShelfData.stats(s, now)
        put(r, STATS, "stats", "📊", "Reading stats", linkedMapOf("Name" to title("Reading stats"), "Today" to words(x.today), "This week" to words(x.week), "This month" to words(x.month), "Streak" to words(x.streak), "Reading" to words(x.reading), "Finished" to words(x.finished), "To read" to words(x.toRead)))
        val years = HashMap<Int, String?>()
        val wins = wins(r)
        for (y in ShelfData.years(s, now)) years[y.year] = put(r, YEARS, "year-${y.year}", "🎯", "${y.year}",
            linkedMapOf("Year" to title("${y.year} reading"), "Books read" to number(y.books), "Pages read" to number(y.pages), "Achievements" to linked(wins.filter { (_, pages, need) -> (if (pages) y.pages else y.books) >= need }.map { it.first })),
            y.goal?.let { "Books goal" to number(it) })
        doing.value = Step("Drawing your charts")
        pictures(r, ShelfData.pictures(s, sessions, t, now))
        val books = ShelfData.books(s)
        fun shelve(b: Book) { book(r, s, b, sessions); doing.value = Step("Adding your books", books.count { r.rows(BOOKS).has(it.document) }, books.size) }
        for (b in books) if (b.status == ReadStatus.READING) shelve(b)
        val (latest, before) = ShelfData.rows(ShelfData.log(s, sessions, today, LOG_DAYS)).partition { !it.second.date.isBefore(today.minusDays(LATEST_DAYS)) }
        fun log(rows: List<Pair<String, ShelfData.Entry>>) { for ((n, x) in rows.withIndex()) {
            val (id, e) = x; doing.value = Step("Adding your reading days", n + 1, rows.size)
            val b = book(r, s, e.book, sessions) ?: continue
            put(r, LOG, id, "🗓️", ShelfData.title(e.book), linkedMapOf("Entry" to title(ShelfData.title(e.book)), "Date" to JSONObject().put("date", JSONObject().put("start", e.whenIso)), "Book" to linked(listOf(b)), "Pages" to number(e.pages?.takeIf { it > 0 }),
                "From page" to number(e.from), "To page" to number(e.to), "Minutes" to number(e.minutes?.takeIf { it > 0 }), "Note" to long(e.note)))
        } }
        log(latest)
        for (b in books) shelve(b)
        doing.value = Step("Adding your reading history")
        for (h in ShelfData.history(s)) {
            val b = book(r, s, h.book, sessions) ?: continue
            put(r, HISTORY, h.id, "📒", ShelfData.title(h.book), linkedMapOf("Name" to title(ShelfData.title(h.book)), "Book" to linked(listOf(b)), "Status" to select(ShelfData.status(h.book)), "Started" to date(h.started), "Finished" to date(h.finished),
                "Progress" to words(ShelfData.bar(h.book.shownPercent)), "Stars" to words(h.book.rating?.takeIf { it > 0 }?.let(ShelfData::stars)), "Rating" to number(h.book.rating?.takeIf { it > 0 }), "Year" to linked(listOf(years[h.year].takeIf { !h.book.uncounted }))),
                once = { mapOf("Cover" to file(cover(r, h.book))) })
        }
        val marks = Exports.books(s).flatMap { (b, l) -> l.map { b to it } }.sortedByDescending { it.second.clip.createdAt }
        for ((n, x) in marks.withIndex()) {
            val (from, i) = x; doing.value = Step("Adding your highlights", n + 1, marks.size)
            val b = book(r, s, from, sessions) ?: continue
            val c = i.clip
            put(r, HIGHLIGHTS, c.id, "🖍️", from.displayTitle, linkedMapOf("Highlight" to title(c.text), "Book" to linked(listOf(b)), "Chapter" to words(ShelfData.where(c)), "Note" to long(c.note), "Added" to date(c.createdAt.takeIf { it > 0 }?.let(ShelfData::day))),
                "Colour" to select(ShelfData.colour(c)))
        }
        log(before)
        // Out of time, or another look picked meanwhile: there's more to do.
        r.state.put("more", r.late() || theme(store.snapshot) != t)
        r.save()
    }
}
