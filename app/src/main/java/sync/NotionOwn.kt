package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.source.CrossPointClient.ReadingSession
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * A Notion template someone already has, kept up to date (30 Dec): they pick its table of books, and each of
 * its columns is matched to what Readync knows (by name and kind; they can change any). Only matched columns are
 * written. A book already in the table is found by its title and author and only its blanks are filled; from
 * then on a cell changes when that value changes in Readync, so what they write in Notion themselves stays.
 */
object NotionOwn {
    private const val VERSION = "2026-03-11"
    private const val KEY = "notion.own"
    private const val ROWS = "$KEY.rows"
    private const val LINKED = "$KEY.linked"
    private const val MARKS = "$KEY.marks"

    internal var pauseMs = 350L
    internal var longestMs = 75_000L

    /** What Readync can put in a table, with the names such a column usually has and the kinds of column it fits, best first. */
    enum class Field(val label: String, internal val names: String, internal vararg val kinds: String) {
        TITLE("Title", "title,name,book,book title", "title"),
        AUTHOR("Author", "author,authors,writer,writers,by,written by,author(s)", "relation", "rich_text", "multi_select", "select"),
        STATUS("Status", "status,reading status,state,shelf,progress status,read status", "status", "select", "multi_select"),
        PROGRESS("Progress", "progress,percent,percentage,% read,read %,percent read,completion,% complete,reading progress,% done", "number", "rich_text"),
        CURRENT_PAGE("Page you're on", "current page,page,on page,pages read,read pages,page read,bookmark,progress (pages),last page", "number", "rich_text"),
        PAGES("Pages", "pages,page count,total pages,number of pages,length,no. of pages,# pages,# of pages,pages total", "number", "rich_text"),
        RATING("Rating", "rating,my rating,stars,score,your rating,star rating,rate", "select", "number", "rich_text", "multi_select"),
        STARTED("Started", "started,start,start date,date started,started on,started reading,begun,began", "date"),
        FINISHED("Finished", "finished,finish,finish date,date finished,finished on,end date,end,completed,date read,completed on,date completed,read on", "date"),
        DATES("Start to finish", "dates,dates read,reading dates,reading period,read dates,date", "date"),
        LAST_READ("Last read", "last read,last opened,last session", "date"),
        SERIES("Series", "series,book series,series name", "relation", "rich_text", "select", "multi_select"),
        SERIES_NUMBER("Number in series", "number in series,series number,book number,series #,#,volume,series order,book #,no.", "number", "rich_text"),
        GENRES("Genres", "genres,genre,category,categories,tags,topic,topics,type,subject", "multi_select", "relation", "select", "rich_text"),
        FORMAT("Format", "format,medium,media,book format,edition,book type", "select", "multi_select", "rich_text"),
        COVER("Cover", "cover,cover image,book cover,image,picture,photo,thumbnail", "files", "url"),
        REVIEW("Review", "review,my review,thoughts,opinion,impressions,comments,my thoughts,notes", "rich_text"),
        ONE_LINER("In one sentence", "in one sentence,one liner,one-liner,one sentence,verdict,summary in a sentence,tagline", "rich_text"),
        SUMMARY("Summary", "summary,description,synopsis,blurb,about,plot", "rich_text"),
        PUBLISHED("Published", "published,year,publication year,year published,release year,first published,publication date,published date,release date", "number", "select", "rich_text", "date"),
        ISBN("ISBN", "isbn,isbn13,isbn-13,isbn 13", "rich_text", "number"),
        TIME("Time read", "time read,time spent,reading time,hours read,time", "rich_text"),
        SHELVES("Shelves", "shelves,collections,lists,bookshelf,bookshelves", "multi_select"),
        READ("Read (tick)", "read,read?,finished?,done,completed?,is read", "checkbox"),
        OWNED("Owned (tick)", "owned,own,own it,in my library,have,owned?,bought", "checkbox"),
        FAVOURITE("Favourite (tick)", "favourite,favorite,favourites,favorites,loved,fav,favorite?,favourite?,heart", "checkbox"),
        MARKS("Highlights (number)", "highlights,quotes,highlight count,number of highlights,# highlights", "number"),
    }

    /** A column of theirs. [options]: a select's or status's choices; [to]: a relation's other table. */
    data class Column(val id: String, val name: String, val kind: String, val options: List<String> = emptyList(), val percent: Boolean = false, val to: String? = null)
    /** A table their connection can see. */
    data class Table(val ds: String, val title: String, val url: String?, /** The page it's on, to tell two tables of one name apart. */ val on: String? = null)

    // ---- what's kept ----

    private fun json(s: Snapshot, key: String): JSONObject = s.extras[key]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
    fun on(s: Snapshot): Boolean = s.notionToken != null && json(s, KEY).optString("ds").isNotBlank()
    /** A table's own link was given, and its columns aren't matched yet: nothing is written until they are. */
    fun waiting(s: Snapshot): Boolean = json(s, KEY).optBoolean("wait")
    fun wait(s: Snapshot): Snapshot = forget(s).let { it.copy(extras = it.extras + (KEY to JSONObject().put("wait", true).toString())) }
    fun title(s: Snapshot): String = json(s, KEY).optString("title").ifBlank { "Your table" }
    fun link(s: Snapshot): String? = json(s, KEY).optString("url").takeIf { it.startsWith("https://") }
    /** Whether highlights go on each book's page there. */
    fun marksOn(s: Snapshot): Boolean = json(s, KEY).optBoolean("highlights", true)
    fun progress(s: Snapshot): Pair<Int, Int> { val r = json(s, ROWS); val all = ShelfData.books(s); return all.count { r.has(it.document) } to all.size }
    fun more(s: Snapshot): Boolean = json(s, KEY).optBoolean("more", true)
    fun forget(s: Snapshot): Snapshot = s.copy(extras = s.extras.filterKeys { it != KEY && !it.startsWith("$KEY.") })
    fun stop(store: Store) = store.update { forget(it) }

    /** The columns filled now: what goes in, and the column's id. */
    fun chosen(s: Snapshot): Map<Field, String> = json(s, KEY).optJSONObject("map")?.let { m -> Field.entries.mapNotNull { f -> m.optString(f.name).takeIf { it.isNotBlank() }?.let { f to it } }.toMap() } ?: emptyMap()

    /** Starts filling [table] with the matched columns; another table starts afresh, the same one keeps its rows. */
    fun choose(store: Store, table: Table, map: Map<Field, String>, highlights: Boolean) = store.update { s ->
        val same = json(s, KEY).optString("ds") == table.ds
        val base = if (same) s else forget(s)
        // The live bookshelf and this one aren't kept up side by side: this is the one from now on.
        val x = NotionShelf.forget(base)
        x.copy(exportErrors = x.exportErrors - "notion", extras = x.extras + (KEY to JSONObject().put("ds", table.ds).put("title", table.title).put("url", table.url ?: "")
            .put("highlights", highlights).put("more", true).put("read", same && json(s, KEY).optBoolean("read")).put("map", JSONObject().also { o -> map.forEach { (f, id) -> o.put(f.name, id) } }).toString()))
    }

    // ---- finding the table and matching it ----

    private fun JSONArray?.each(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }
    private fun plain(a: JSONArray?): String = a.each().joinToString("") { it.optString("plain_text") }
    private fun call(token: String, method: String, path: String, body: JSONObject? = null): JSONObject {
        if (pauseMs > 0) Thread.sleep(pauseMs)
        return Exports.notionCall(token, method, path, body, VERSION)
    }

    /** The tables the connection can see, those that look like books first. */
    fun tables(token: String): List<Table> {
        val out = ArrayList<Table>(); val pages = HashMap<String, String>(); var from: String? = null
        do {
            val a = call(token, "POST", "/search", JSONObject().put("page_size", 100).put("filter", JSONObject().put("property", "object").put("value", "data_source")).also { o -> from?.let { o.put("start_cursor", it) } })
            for (d in a.optJSONArray("results").each()) {
                if (d.optBoolean("in_trash") || d.optBoolean("archived")) continue
                // The live bookshelf's own tables aren't a template of theirs.
                if (d.optJSONObject("properties")?.has("Readync ID") == true) continue
                (d.optJSONObject("database_parent") ?: JSONObject()).optString("page_id").takeIf { it.isNotBlank() }?.let { pages[d.optString("id")] = it }
                out += Table(d.optString("id"), plain(d.optJSONArray("title")).ifBlank { "Untitled" }, d.optString("url").takeIf { it.isNotBlank() && it != "null" })
            }
            from = a.optString("next_cursor").takeIf { a.optBoolean("has_more") && it.isNotBlank() && it != "null" }
        } while (from != null && out.size < 500)
        fun rank(t: Table) = t.title.lowercase().let { n -> if (Regex("book|reading|library|tbr|bookshelf").containsMatchIn(n)) 0 else 1 }
        val list = out.distinctBy { it.ds }.sortedWith(compareBy({ rank(it) }, { it.title.lowercase() }))
        // The page each is on: only as many as are shown, each page asked for once, and a page that can't be read is left out.
        val names = HashMap<String, String?>()
        return list.mapIndexed { i, t ->
            val page = pages[t.ds]?.takeIf { it in names || (i < 40 && names.size < 15) } ?: return@mapIndexed t
            t.copy(on = names.getOrPut(page) {
                runCatching { call(token, "GET", "/pages/$page").optJSONObject("properties")?.let { p -> p.keys().asSequence().mapNotNull { p.optJSONObject(it) }.firstOrNull { it.optString("type") == "title" }?.let { plain(it.optJSONArray("title")) } } }.getOrNull()?.takeIf { it.isNotBlank() } ?: ""
            }?.ifEmpty { null })
        }
    }

    fun columns(token: String, ds: String): List<Column> {
        val p = call(token, "GET", "/data_sources/$ds").optJSONObject("properties") ?: JSONObject()
        return p.keys().asSequence().mapNotNull { name ->
            val c = p.optJSONObject(name) ?: return@mapNotNull null
            val kind = c.optString("type"); val o = c.optJSONObject(kind)
            Column(c.optString("id"), name, kind, o?.optJSONArray("options").each().map { it.optString("name") }, o?.optString("format") == "percent",
                o?.optString("data_source_id")?.takeIf { kind == "relation" && it.isNotBlank() })
        }.filter { it.id.isNotBlank() }.toList()
    }

    /** The columns [f] can go in. */
    fun fits(f: Field, columns: List<Column>): List<Column> = columns.filter { it.kind in f.kinds }

    private fun norm(n: String) = n.lowercase().replace(Regex("[^\\p{L}\\p{N}#%?() .-]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** Each of their columns matched by its name, each used once. The title column always holds the title. */
    fun match(columns: List<Column>): Map<Field, String> {
        val out = LinkedHashMap<Field, String>()
        columns.firstOrNull { it.kind == "title" }?.let { out[Field.TITLE] = it.id }
        val names = Field.entries.associateWith { f -> f.names.split(',') }
        // The surest first: a name exactly as expected and early in its list wins the column.
        val pairs = Field.entries.filter { it != Field.TITLE }.flatMap { f ->
            fits(f, columns).mapNotNull { c -> names.getValue(f).indexOf(norm(c.name)).takeIf { it >= 0 }?.let { Triple(f, c, it * 10 + f.kinds.indexOf(c.kind)) } }
        }.sortedBy { it.third }
        for ((f, c, _) in pairs) if (f !in out && c.id !in out.values) out[f] = c.id
        // One "Dates" column does for both days; with a column for each, a plain "Date" stays theirs.
        if (Field.STARTED in out || Field.FINISHED in out) out.remove(Field.DATES)
        return out
    }

    // ---- values ----

    private fun words(t: String?): JSONObject? = t?.trim()?.takeIf { it.isNotEmpty() }?.let { JSONObject().put("rich_text", Exports.rich(it.take(15_000))) }
    private fun number(v: Number?): JSONObject? = v?.let { JSONObject().put("number", it) }
    private fun date(a: LocalDate?, b: LocalDate? = null): JSONObject? = a?.let { d -> JSONObject().put("date", JSONObject().put("start", d.toString()).also { o -> b?.takeIf { it.isAfter(d) }?.let { o.put("end", it.toString()) } }) }
    private fun option(v: String) = JSONObject().put("name", v.replace(",", " ").trim().take(100))

    /** Their own word for a status, from the choices the column has; null when none of them means it. */
    internal fun statusIn(options: List<String>, st: ReadStatus): String? {
        val mean = when (st) {
            ReadStatus.TO_READ -> listOf("to read", "want to read", "tbr", "to be read", "not started", "unread", "wishlist", "up next", "backlog", "planned", "next", "to-read", "want", "plan to read")
            ReadStatus.READING -> listOf("reading", "currently reading", "in progress", "current", "started", "now reading", "ongoing")
            ReadStatus.PAUSED -> listOf("paused", "on hold", "hold", "on pause", "stalled", "in progress", "reading")
            ReadStatus.FINISHED -> listOf("finished", "read", "done", "completed", "complete")
            ReadStatus.DNF -> listOf("dnf", "did not finish", "abandoned", "dropped", "gave up", "stopped", "didn't finish")
        }
        val clean = options.map { it to norm(it.replace(Regex("[\\p{So}\\p{Cn}\\uFE0F\\u200D]"), " ")) }
        return mean.firstNotNullOfOrNull { m -> clean.firstOrNull { it.second == m }?.first }
            ?: mean.take(if (st == ReadStatus.PAUSED) 5 else 14).firstNotNullOfOrNull { m -> clean.firstOrNull { (_, n) -> Regex("(^|\\W)" + Regex.escape(m) + "(\\W|$)").containsMatchIn(n) && (st == ReadStatus.TO_READ || !Regex("\\b(to|want|not|un)\\b").containsMatchIn(n)) }?.first }
    }

    /** Their own way of writing a rating ("⭐⭐⭐⭐", "4", "4/5"), from the choices the column has; Readync's stars when there's none. */
    internal fun ratingIn(options: List<String>, r: Double): String {
        fun worth(o: String): Double? {
            val stars = Regex("[⭐★🌟]").findAll(o).count()
            if (stars > 0) return stars + if ('½' in o) 0.5 else 0.0
            return Regex("\\d+(?:[.,]\\d+)?").find(o)?.value?.replace(',', '.')?.toDoubleOrNull()?.let { if (o.contains("/10") || o.contains("/ 10")) it / 2 else it }
        }
        val all = options.mapNotNull { o -> worth(o)?.takeIf { it in 0.0..5.0 }?.let { o to it } }
        return all.minByOrNull { kotlin.math.abs(it.second - r) }?.takeIf { kotlin.math.abs(it.second - r) <= 0.5 }?.first ?: ShelfData.stars(r).ifEmpty { "½" }
    }

    private class Run(val store: Store, val token: String) {
        val state = json(store.snapshot, KEY)
        val rows = json(store.snapshot, ROWS)
        val linked = json(store.snapshot, LINKED)
        val ds: String = state.optString("ds")
        private val started = System.nanoTime()
        fun late() = NotionShelf.halt || System.nanoTime() - started > longestMs * 1_000_000
        /** Not when it was turned off, or given another table, in the meantime. */
        private fun put(key: String, o: JSONObject) { val t = o.toString(); store.update { if (json(it, KEY).optString("ds") == ds) it.copy(extras = it.extras + (key to t)) else it } }
        fun save() { put(KEY, state) }
        fun saveRows() { put(ROWS, rows) }
        fun saveLinked() { put(LINKED, linked) }
        fun call(method: String, path: String, body: JSONObject? = null) = call(token, method, path, body)
    }

    /** The page for [name] in a table their column links to (Authors, say): found there, else made. */
    private fun related(r: Run, table: String, name: String): String? {
        val key = "$table|${name.lowercase()}"
        r.linked.optString(key).takeIf { it.isNotBlank() }?.let { return it }
        val title = r.linked.optString("title|$table").ifBlank { columns(r.token, table).firstOrNull { it.kind == "title" }?.id?.also { r.linked.put("title|$table", it) } ?: return null }
        val found = r.call("POST", "/data_sources/$table/query", JSONObject().put("page_size", 1).put("filter", JSONObject().put("property", title).put("title", JSONObject().put("equals", name)))).optJSONArray("results").each().firstOrNull()?.optString("id")
        val id = found?.takeIf { it.isNotBlank() } ?: r.call("POST", "/pages", JSONObject().put("parent", JSONObject().put("type", "data_source_id").put("data_source_id", table))
            .put("properties", JSONObject().put(title, JSONObject().put("title", Exports.rich(name.take(1900)))))).optString("id").ifBlank { return null }
        r.linked.put(key, id); r.saveLinked()
        return id
    }

    /** What goes in [c] for [b]; null when Readync has nothing for it (the cell is left alone). */
    private fun value(r: Run, s: Snapshot, b: Book, f: Field, c: Column, marks: Int, sessions: List<ReadingSession>): JSONObject? {
        val waiting = b.status == ReadStatus.TO_READ
        fun several(l: List<String>): JSONObject? {
            val v = l.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            // Their own spelling of a choice, when they have it.
            fun own(x: String) = option(c.options.firstOrNull { it.equals(x, ignoreCase = true) } ?: x)
            return if (v.isEmpty()) null else when (c.kind) {
                "multi_select" -> JSONObject().put("multi_select", JSONArray(v.map(::own)))
                "select" -> JSONObject().put("select", own(v.first()))
                "relation" -> c.to?.let { t -> v.mapNotNull { related(r, t, it) }.takeIf { it.isNotEmpty() }?.let { ids -> JSONObject().put("relation", JSONArray(ids.map { JSONObject().put("id", it) })) } }
                else -> words(v.joinToString(", "))
            }
        }
        fun day(t: Long?) = t?.takeIf { it > 0 }?.let(ShelfData::day)
        val done = day(b.finishedAt)?.takeIf { b.status == ReadStatus.FINISHED }
        return when (f) {
            Field.TITLE -> JSONObject().put("title", Exports.rich(ShelfData.title(b).take(1900)))
            Field.AUTHOR -> several(ShelfData.authors(b))
            Field.STATUS -> { val st = b.status ?: ReadStatus.READING; val name = statusIn(c.options, st)
                // A status column takes only the choices it has; a select can be given Readync's own.
                if (c.kind == "status") name?.let { JSONObject().put("status", option(it)) } else (name ?: ShelfData.status(b)).let { if (c.kind == "multi_select") JSONObject().put("multi_select", JSONArray(listOf(option(it)))) else JSONObject().put("select", option(it)) } }
            Field.PROGRESS -> if (waiting) null else if (c.kind == "number") number(if (c.percent) b.shownPercent / 100.0 else b.shownPercent) else words(ShelfData.bar(b.shownPercent))
            Field.CURRENT_PAGE -> (b.currentPage ?: b.pageCount?.let { Math.round(b.percentage * it).toInt() })?.takeIf { it > 0 && !waiting }?.let { if (c.kind == "number") number(it) else words("$it") }
            Field.PAGES -> b.pageCount?.takeIf { it > 0 }?.let { if (c.kind == "number") number(it) else words("$it") }
            Field.RATING -> b.rating?.takeIf { it > 0 }?.let { x -> when (c.kind) { "number" -> number(x); "select" -> JSONObject().put("select", option(ratingIn(c.options, x))); "multi_select" -> JSONObject().put("multi_select", JSONArray(listOf(option(ratingIn(c.options, x))))); else -> words(ShelfData.stars(x)) } }
            Field.STARTED -> date(day(b.startedAt))
            Field.FINISHED -> date(done)
            Field.DATES -> date(day(b.startedAt) ?: done, done)
            Field.LAST_READ -> if (waiting) null else date(day(b.timestamp))
            Field.SERIES -> several(listOfNotNull(ShelfData.series(s, b)?.first))
            Field.SERIES_NUMBER -> ShelfData.series(s, b)?.second?.let { if (c.kind == "number") number(it) else words(if (it % 1.0 == 0.0) "${it.toInt()}" else "$it") }
            Field.GENRES -> several(ShelfData.genres(s, b))
            Field.FORMAT -> ShelfData.format(b)?.let { v -> val same = when (v) { "Print" -> listOf("print", "physical", "paperback", "hardcover", "paper"); "Ebook" -> listOf("ebook", "e-book", "kindle", "digital"); else -> listOf("audiobook", "audio", "audio book") }
                several(listOf(c.options.firstOrNull { o -> same.any { it == norm(o.replace(Regex("[\\p{So}\\uFE0F]"), " ")) } } ?: v)) }
            Field.COVER -> b.coverUrl?.takeIf { it.startsWith("https://") && it.length < 1900 }?.let { u -> if (c.kind == "url") JSONObject().put("url", u) else JSONObject().put("files", JSONArray(listOf(JSONObject().put("type", "external").put("name", "cover").put("external", JSONObject().put("url", u))))) }
            Field.REVIEW -> words(if (Field.ONE_LINER in chosen(s)) b.review else b.reviewText)
            Field.ONE_LINER -> words(b.oneLiner)
            Field.SUMMARY -> words(b.description)
            Field.PUBLISHED -> s.facts[b.document]?.year?.takeIf { it in 1..2200 }?.let { y -> when (c.kind) { "number" -> number(y); "select" -> JSONObject().put("select", option("$y")); "date" -> date(runCatching { LocalDate.of(y, 1, 1) }.getOrNull()); else -> words("$y") } }
            Field.ISBN -> b.isbn?.let { i -> if (c.kind == "number") number(i.filter { it.isDigit() }.toLongOrNull()) else words(i) }
            Field.TIME -> words(ShelfData.time(s, b, sessions))
            Field.SHELVES -> several(b.shelves)
            Field.READ -> JSONObject().put("checkbox", b.status == ReadStatus.FINISHED)
            Field.OWNED -> JSONObject().put("checkbox", b.owned)
            Field.FAVOURITE -> JSONObject().put("checkbox", b.favorite)
            Field.MARKS -> marks.takeIf { it > 0 }?.let { number(it) }
        }
    }

    /** Whether a cell of theirs has nothing in it. An unticked box counts as empty. */
    private fun unstarted(cell: JSONObject?, c: Column): Boolean {
        val now = cell?.optJSONObject("status")?.optString("name")?.takeIf { it.isNotBlank() } ?: return false
        return now == statusIn(c.options, ReadStatus.TO_READ)
    }

    private fun blank(cell: JSONObject?): Boolean {
        val kind = cell?.optString("type") ?: return true
        return when (val v = cell.opt(kind)) { null, JSONObject.NULL -> true; is JSONArray -> v.length() == 0; is Boolean -> !v; else -> false }
    }

    // ---- filling it ----

    /** The books already in their table: (page, title, author). */
    private fun there(r: Run, title: String, author: Column?): List<Triple<String, String, String?>> {
        val out = ArrayList<Triple<String, String, String?>>(); var from: String? = null; var n = 0
        do {
            val a = r.call("POST", "/data_sources/${r.ds}/query", JSONObject().put("page_size", 100).also { o -> from?.let { o.put("start_cursor", it) } })
            for (p in a.optJSONArray("results").each()) {
                val cols = p.optJSONObject("properties") ?: continue
                fun col(id: String) = cols.keys().asSequence().mapNotNull { cols.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
                val t = plain(col(title)?.optJSONArray("title")).trim().ifEmpty { null } ?: continue
                val w = author?.let { c -> col(c.id)?.let { x -> when (c.kind) { "rich_text" -> plain(x.optJSONArray("rich_text")); "select" -> x.optJSONObject("select")?.optString("name"); "multi_select" -> x.optJSONArray("multi_select").each().joinToString(", ") { it.optString("name") }; else -> null } } }?.trim()?.ifEmpty { null }
                out += Triple(p.optString("id"), t, w)
            }
            from = a.optString("next_cursor").takeIf { a.optBoolean("has_more") && it.isNotBlank() && it != "null" }
        } while (from != null && ++n < 100)
        return out
    }

    /** One stretch: columns looked at again, then each book whose values changed, then highlights. Returns once done or out of time. */
    internal fun run(store: Store, sessions: List<ReadingSession>) {
        val s = store.snapshot
        val r = Run(store, s.notionToken ?: return)
        NotionShelf.say("Looking at your table")
        val cols = columns(r.token, r.ds).associateBy { it.id }
        val map = chosen(s).mapNotNull { (f, id) -> cols[id]?.takeIf { it.kind in f.kinds }?.let { f to it } }.toMap()
        val title = map[Field.TITLE] ?: cols.values.firstOrNull { it.kind == "title" } ?: throw Exports.ExportException("That table has no title column.")
        val books = ShelfData.books(s)
        val order = books.sortedBy { when (it.status) { ReadStatus.READING -> 0; ReadStatus.PAUSED -> 1; ReadStatus.FINISHED -> 2; else -> 3 } }
        // Books they already had: taken on, not added twice.
        if (!r.state.optBoolean("read")) {
            val used = HashSet<String>()
            val rows = there(r, title.id, map[Field.AUTHOR])
            for (b in order) {
                if (r.rows.has(b.document)) continue
                val hit = rows.firstOrNull { (id, t, w) -> id !in used && if (w != null) Matcher.sameBook(t, w, b.displayTitle, b.author) else Matcher.baseTitle(t) == Matcher.baseTitle(b.displayTitle) } ?: continue
                used += hit.first
                r.rows.put(b.document, JSONObject().put("page", hit.first).put("theirs", true).put("v", JSONObject()))
            }
            r.saveRows(); r.state.put("read", true); r.save()
        }
        val marks = Exports.books(s).associate { (b, l) -> b.document to l }
        for ((n, b) in order.withIndex()) {
            if (r.late()) break
            NotionShelf.say("Adding your books", n, order.size)
            book(r, s, b, map + (Field.TITLE to title), marks[b.document]?.size ?: 0, sessions)
        }
        if (marksOn(s)) highlights(r, marks, order)
        r.state.put("more", r.late()); r.save()
    }

    private fun book(r: Run, s: Snapshot, b: Book, map: Map<Field, Column>, marks: Int, sessions: List<ReadingSession>) {
        val row = r.rows.optJSONObject(b.document)
        if (row?.optBoolean("gone") == true) return
        val was = row?.optJSONObject("v") ?: JSONObject()
        val now = LinkedHashMap<Field, JSONObject>()
        for ((f, c) in map) {
            // Their own title for a book they had stays.
            if (f == Field.TITLE && row?.optBoolean("theirs") == true) continue
            value(r, s, b, f, c, marks, sessions)?.let { now[f] = it }
        }
        fun mark(v: JSONObject, c: Column) = c.id + ":" + Integer.toHexString(v.toString().hashCode())
        val changed = now.filter { (f, v) -> was.optString(f.name) != mark(v, map.getValue(f)) }.toMutableMap()
        if (row != null && changed.isEmpty()) return
        val keep = JSONObject(was.toString()).also { o -> now.forEach { (f, v) -> o.put(f.name, mark(v, map.getValue(f))) } }
        try {
            val page: String
            if (row == null) {
                val body = JSONObject().put("parent", JSONObject().put("type", "data_source_id").put("data_source_id", r.ds)).put("properties", props(changed, map))
                b.coverUrl?.takeIf { it.startsWith("https://") && it.length < 1900 }?.let { body.put("cover", JSONObject().put("type", "external").put("external", JSONObject().put("url", it))) }
                page = r.call("POST", "/pages", body).optString("id").ifBlank { throw Exports.ExportException("Notion didn't add a book") }
            } else {
                page = row.optString("page")
                // A book of theirs, or a column matched later: only what's still empty there is filled in.
                val new = changed.keys.filter { !was.has(it.name) }
                if (new.isNotEmpty()) {
                    val cells = r.call("GET", "/pages/$page").also { if (it.optBoolean("in_trash")) throw Exports.ExportException("In the bin", 404, gone = true) }.optJSONObject("properties") ?: JSONObject()
                    val byId = cells.keys().asSequence().mapNotNull { cells.optJSONObject(it) }.associateBy { it.optString("id") }
                    for (f in new) {
                        val cell = byId[map.getValue(f).id]
                        // A Status column is never empty in Notion: a new row starts at its first choice ("TBR"). That
                        // one counts as empty for a book you're reading or have finished.
                        if (f == Field.STATUS && b.status != ReadStatus.TO_READ && unstarted(cell, map.getValue(f))) continue
                        if (!blank(cell)) changed.remove(f)
                    }
                }
                if (changed.isNotEmpty()) r.call("PATCH", "/pages/$page", JSONObject().put("properties", props(changed, map)))
            }
            r.rows.put(b.document, JSONObject().put("page", page).put("v", keep).also { if (row?.optBoolean("theirs") == true) it.put("theirs", true) })
        } catch (e: Exports.ExportException) {
            // Deleted in Notion: it stays deleted.
            if (row == null || !e.gone) throw e
            r.rows.put(b.document, JSONObject().put("gone", true))
        }
        r.saveRows()
    }

    private fun props(v: Map<Field, JSONObject>, map: Map<Field, Column>) = JSONObject().also { o -> v.forEach { (f, x) -> o.put(map.getValue(f).id, x) } }

    /** Each book's new highlights at the end of its page, as the plain export writes them. */
    private fun highlights(r: Run, marks: Map<String, List<Highlights.Item>>, order: List<Book>) {
        val done = json(r.store.snapshot, MARKS)
        for (b in order) {
            val page = r.rows.optJSONObject(b.document)?.takeIf { !it.optBoolean("gone") }?.optString("page")?.takeIf { it.isNotBlank() } ?: continue
            val fresh = marks[b.document].orEmpty().filter { !done.has(it.clip.id) }
            if (fresh.isEmpty()) continue
            for (some in fresh.chunked(25)) {
                if (r.late()) return
                NotionShelf.say("Adding your highlights")
                try { r.call("PATCH", "/blocks/$page/children", JSONObject().put("children", JSONArray(some.flatMap { Exports.notionBlocks(b, it) }))) }
                catch (e: Exports.ExportException) { if (!e.gone) throw e; r.rows.put(b.document, JSONObject().put("gone", true)); r.saveRows(); break }
                some.forEach { done.put(it.clip.id, 1) }
                val t = done.toString()
                r.store.update { if (json(it, KEY).optString("ds") == r.ds) it.copy(extras = it.extras + (MARKS to t)) else it }
            }
        }
    }
}
