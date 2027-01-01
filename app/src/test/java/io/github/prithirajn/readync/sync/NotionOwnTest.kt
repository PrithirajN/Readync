package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.sync.NotionOwn.Column
import io.github.prithirajn.readync.sync.NotionOwn.Field
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A Notion template of their own, filled by matched columns, in a stand-in Notion. */
class NotionOwnTest {
    private val server = ServerSocket(0)
    private val asked = CopyOnWriteArrayList<String>()
    private val problems = CopyOnWriteArrayList<String>()
    private val oldNotion = Exports.notion
    private val file = File.createTempFile("own", ".json").also { it.delete() }
    private val store = Store(file, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private val now = System.currentTimeMillis() / 1000

    // A typical shared "Reading tracker" template: a status, star choices, a linked table of authors.
    private val cols = linkedMapOf(
        "Name" to JSONObject("""{"id":"title","type":"title","title":{}}"""),
        "Author" to JSONObject("""{"id":"au","type":"relation","relation":{"data_source_id":"people"}}"""),
        "Status" to JSONObject("""{"id":"st","type":"status","status":{"options":[{"name":"Not started"},{"name":"📖 In progress"},{"name":"Done"}]}}"""),
        "Rating" to JSONObject("""{"id":"ra","type":"select","select":{"options":[{"name":"⭐⭐⭐"},{"name":"⭐⭐⭐⭐"},{"name":"⭐⭐⭐⭐⭐"}]}}"""),
        "% Read" to JSONObject("""{"id":"pr","type":"number","number":{"format":"percent"}}"""),
        "Pages" to JSONObject("""{"id":"pg","type":"number","number":{"format":"number"}}"""),
        "Notes" to JSONObject("""{"id":"no","type":"rich_text","rich_text":{}}"""),
        "Bought at" to JSONObject("""{"id":"bo","type":"rich_text","rich_text":{}}"""),
        "Average" to JSONObject("""{"id":"fo","type":"formula","formula":{}}"""),
    )
    private val people = linkedMapOf("Name" to JSONObject("""{"id":"title","type":"title","title":{}}"""))
    private class Page(val ds: String, val cells: JSONObject, val kids: ArrayList<JSONObject> = ArrayList(), var trashed: Boolean = false)
    private val pages = LinkedHashMap<String, Page>()
    private var n = 0

    private fun text(t: String) = JSONArray(listOf(JSONObject().put("text", JSONObject().put("content", t)).put("plain_text", t)))
    private fun words(a: JSONArray?) = (0 until (a?.length() ?: 0)).joinToString("") { a!!.getJSONObject(it).getJSONObject("text").getString("content") }
    private fun schema(ds: String) = if (ds == "books") cols else people

    private fun shown(p: Page) = JSONObject().also { o -> for ((name, c) in schema(p.ds)) { val id = c.getString("id"); val k = c.getString("type")
        o.put(name, JSONObject().put("id", id).put("type", k).put(k, p.cells.optJSONObject(id)?.opt(k)?.let { v -> if (v is JSONArray && k in setOf("title", "rich_text")) text(words(v)) else v } ?: if (k in setOf("title", "rich_text", "relation", "files", "multi_select")) JSONArray() else JSONObject.NULL)) } }

    private fun answer(method: String, path: String, b: JSONObject): Pair<Int, JSONObject> {
        fun bad(m: String) = 400 to JSONObject().put("message", m)
        val x = path.substringBefore('?').trim('/').split('/')
        fun check(ds: String, p: JSONObject): Pair<Int, JSONObject>? { for (id in p.keys()) { val c = schema(ds).values.firstOrNull { it.getString("id") == id } ?: return bad("$id is not a property that exists."); val k = c.getString("type")
            if (!p.getJSONObject(id).has(k)) return bad("$id is expected to be $k")
            if (k == "status") { val name = p.getJSONObject(id).getJSONObject("status").getString("name"); val o = c.getJSONObject("status").getJSONArray("options"); if ((0 until o.length()).none { o.getJSONObject(it).getString("name") == name }) return bad("Status option $name does not exist") } }; return null }
        return when {
            method == "POST" && x[0] == "search" -> 200 to JSONObject().put("results", JSONArray(listOf(JSONObject().put("id", "people").put("title", text("Authors")), JSONObject().put("id", "books").put("title", text("Reading tracker")).put("url", "https://www.notion.so/books").put("database_parent", JSONObject("""{"type":"page_id","page_id":"home"}""")),
                JSONObject().put("id", "ours").put("title", text("Books")).put("properties", JSONObject().put("Readync ID", JSONObject())))))
            method == "GET" && x[0] == "data_sources" -> 200 to JSONObject().put("properties", JSONObject().also { o -> schema(x[1]).forEach { (k, v) -> o.put(k, v) } })
            method == "POST" && x.getOrNull(2) == "query" -> { val f = b.optJSONObject("filter")?.getJSONObject("title")?.getString("equals")
                200 to JSONObject().put("results", JSONArray(pages.filter { (_, p) -> p.ds == x[1] && !p.trashed && (f == null || words(p.cells.getJSONObject("title").getJSONArray("title")) == f) }.map { (i, p) -> JSONObject().put("id", i).put("properties", shown(p)) })) }
            method == "POST" && x[0] == "pages" -> { val ds = b.getJSONObject("parent").getString("data_source_id"); check(ds, b.getJSONObject("properties"))?.let { return it }; val i = "page${++n}"; pages[i] = Page(ds, b.getJSONObject("properties")); 200 to JSONObject().put("id", i) }
            method == "GET" && x.getOrNull(1) == "home" -> 200 to JSONObject().put("properties", JSONObject().put("title", JSONObject().put("type", "title").put("title", text("My 2026 books"))))
            method == "GET" && x[0] == "pages" -> pages[x[1]]?.let { 200 to JSONObject().put("id", x[1]).put("in_trash", it.trashed).put("properties", shown(it)) } ?: (404 to JSONObject())
            method == "PATCH" && pages[x[1]]?.trashed == true -> bad("Can't edit block that is archived.")
            method == "PATCH" && x[0] == "pages" -> { val p = pages.getValue(x[1]); check(p.ds, b.getJSONObject("properties"))?.let { return it }; b.getJSONObject("properties").let { q -> q.keys().forEach { p.cells.put(it, q.get(it)) } }; 200 to JSONObject() }
            method == "PATCH" && x[0] == "blocks" -> { val a = b.getJSONArray("children"); (0 until a.length()).forEach { pages.getValue(x[1]).kids += a.getJSONObject(it) }; 200 to JSONObject() }
            else -> { problems += "$method $path"; 404 to JSONObject() }
        }
    }

    @Before fun start() {
        NotionOwn.pauseMs = 0; NotionOwn.longestMs = 60_000; NotionShelf.halt = false; Exports.notion = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true) { while (!server.isClosed) { val sock = runCatching { server.accept() }.getOrNull() ?: break; sock.use { c ->
            val inp = c.getInputStream()
            fun line(): String { val o = java.io.ByteArrayOutputStream(); while (true) { val k = inp.read(); if (k < 0 || k == 10) break; if (k != 13) o.write(k) }; return o.toString("UTF-8") }
            val first = line().split(' '); if (first.size < 2) return@use
            val head = generateSequence { line().takeIf { it.isNotEmpty() } }.toList(); val len = head.firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
            val raw = ByteArray(len); var at = 0; while (at < len) { val k = inp.read(raw, at, len - at); if (k < 0) break; at += k }
            asked += "${first[0]} ${first[1]}"
            val (code, a) = synchronized(this) { runCatching { answer(first[0], first[1], if (len > 0) JSONObject(String(raw)) else JSONObject()) }.getOrElse { problems += "stand-in: $it"; 500 to JSONObject() } }
            val out = a.toString().toByteArray(); c.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        } } }
        store.update { it.copy(notionToken = "t", notionParent = "parent", paperClips = listOf(Clipping("h1", "a", "Rain keeps no diary.", "yes", null, now - 50)), books = listOf(
            Book("a", "The Glass Monsoon", "Tara Sen", 0.42, ReadStatus.READING, now, pageCount = 300),
            Book("b", "Salt Between Stars", "Ines Varga", 1.0, ReadStatus.FINISHED, now - 100, finishedAt = now - 100, rating = 4.3, review = "Good", oneLiner = "Lamps."),
            Book("c", "Harbour of Keys", "Tara Sen", 0.0, ReadStatus.TO_READ, 0)).associateBy { b -> b.document }) }
    }
    @After fun stop() { server.close(); Exports.notion = oldNotion; NotionOwn.pauseMs = 350; NotionOwn.longestMs = 75_000; file.delete() }

    private fun sync() { asked.clear(); Exports.run(store); assertNull(store.snapshot.exportErrors["notion"], store.snapshot.exportErrors["notion"]); assertEquals(emptyList<String>(), problems.toList()) }
    private fun page(t: String) = pages.values.single { it.ds == "books" && words(it.cells.optJSONObject("title")?.optJSONArray("title")) == t }
    private fun edit(b: String, f: (Book) -> Book) = store.update { s -> s.copy(books = s.books + (b to f(s.books.getValue(b)))) }
    private fun use() { val t = NotionOwn.tables("t").first(); val c = NotionOwn.columns("t", t.ds); NotionOwn.choose(store, t, NotionOwn.match(c), true); sync() }

    @Test fun columnsAreMatchedByName() {
        assertEquals(listOf("Reading tracker", "Authors"), NotionOwn.tables("t").map { it.title }); assertEquals(listOf("My 2026 books", null), NotionOwn.tables("t").map { it.on })
        val m = NotionOwn.match(NotionOwn.columns("t", "books"))
        assertEquals(mapOf(Field.TITLE to "title", Field.AUTHOR to "au", Field.STATUS to "st", Field.RATING to "ra", Field.PROGRESS to "pr", Field.PAGES to "pg", Field.REVIEW to "no"), m)
    }

    @Test fun filledInItsOwnWords() {
        use()
        val g = page("The Glass Monsoon"); val s = page("Salt Between Stars")
        assertEquals("📖 In progress", g.cells.getJSONObject("st").getJSONObject("status").getString("name")); assertEquals("Not started", page("Harbour of Keys").cells.getJSONObject("st").getJSONObject("status").getString("name"))
        assertEquals("⭐⭐⭐⭐", s.cells.getJSONObject("ra").getJSONObject("select").getString("name")); assertEquals(0.42, g.cells.getJSONObject("pr").getDouble("number"), 0.001)
        assertEquals("Lamps.\n\nGood", words(s.cells.getJSONObject("no").getJSONArray("rich_text"))); assertFalse(g.cells.has("bo"))
        // Both of Tara Sen's books are linked to the one page made for her.
        assertEquals(2, pages.values.count { it.ds == "people" }); assertEquals(g.cells.getJSONObject("au").toString(), page("Harbour of Keys").cells.getJSONObject("au").toString())
        assertEquals("quote", g.kids.first().getString("type")); assertTrue(s.kids.isEmpty())
        assertFalse(NotionOwn.more(store.snapshot)); assertEquals(3 to 3, NotionOwn.progress(store.snapshot))
        // Nothing new: nothing written.
        sync(); assertTrue(asked.none { it.startsWith("PATCH") || it == "POST /pages" })
    }

    @Test fun theirBookAndTheirWordsStay() {
        pages["mine"] = Page("books", JSONObject().put("title", JSONObject().put("title", text("The Glass Monsoon"))).put("pg", JSONObject().put("number", 512)).put("bo", JSONObject().put("rich_text", text("Blossoms"))))
        use()
        val g = pages.getValue("mine")
        assertEquals(3, pages.values.count { it.ds == "books" }); assertEquals(512, g.cells.getJSONObject("pg").getInt("number")); assertEquals(0.42, g.cells.getJSONObject("pr").getDouble("number"), 0.001)
        // Changed by hand there: kept until it changes in Readync.
        g.cells.put("pr", JSONObject().put("number", 0.9)); edit("a") { it.copy(rating = 5.0) }; sync()
        assertEquals(0.9, g.cells.getJSONObject("pr").getDouble("number"), 0.001); assertEquals("⭐⭐⭐⭐⭐", g.cells.getJSONObject("ra").getJSONObject("select").getString("name"))
        edit("a") { it.copy(percentage = 0.5) }; sync(); assertEquals(0.5, g.cells.getJSONObject("pr").getDouble("number"), 0.001)
        assertEquals("Blossoms", words(g.cells.getJSONObject("bo").getJSONArray("rich_text")))
    }

    @Test fun aStatusStillAtItsStartMovesOn() {
        fun row(t: String, st: String) = Page("books", JSONObject().put("title", JSONObject().put("title", text(t))).put("st", JSONObject().put("status", JSONObject().put("name", st))))
        pages["x"] = row("The Glass Monsoon", "Not started"); pages["y"] = row("Salt Between Stars", "📖 In progress")
        use()
        fun st(p: String) = pages.getValue(p).cells.getJSONObject("st").getJSONObject("status").getString("name")
        assertEquals("📖 In progress", st("x")); assertEquals("📖 In progress", st("y"))
    }

    @Test fun deletedThereStaysDeleted() {
        use(); page("Harbour of Keys").trashed = true; edit("c") { it.copy(status = ReadStatus.READING, percentage = 0.1) }; sync(); sync()
        assertEquals(2, pages.values.count { it.ds == "books" && !it.trashed })
    }

    @Test fun aLinkToATableWritesNothingYet() {
        store.update { NotionOwn.wait(it) }; sync(); assertTrue(asked.isEmpty()); assertFalse(NotionOwn.on(store.snapshot))
        use(); assertFalse(NotionOwn.waiting(store.snapshot)); assertTrue(NotionOwn.on(store.snapshot))
    }

    @Test fun wordsForAStatus() {
        val o = listOf("To Read", "Reading", "Read", "Abandoned 💔")
        assertEquals(o, listOf(ReadStatus.TO_READ, ReadStatus.READING, ReadStatus.FINISHED, ReadStatus.DNF).map { NotionOwn.statusIn(o, it) }); assertEquals("Reading", NotionOwn.statusIn(o, ReadStatus.PAUSED))
        assertNull(NotionOwn.statusIn(listOf("Not started", "Done"), ReadStatus.READING))
        assertEquals("4/5", NotionOwn.ratingIn(listOf("3/5", "4/5"), 4.0)); assertEquals("★★★½", NotionOwn.ratingIn(emptyList(), 3.5))
    }

    @Test fun aDateColumnForBothDays() {
        val m = NotionOwn.match(listOf(Column("t", "Book", "title"), Column("d", "Dates Read", "date"), Column("x", "Tags", "multi_select"), Column("p", "Current Page", "number"), Column("q", "Total Pages", "number")))
        assertEquals(mapOf(Field.TITLE to "t", Field.DATES to "d", Field.GENRES to "x", Field.CURRENT_PAGE to "p", Field.PAGES to "q"), m)
    }
}
