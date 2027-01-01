package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.Clipping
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
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The live bookshelf filling a copy of the template in a stand-in Notion, which checks what it's sent the way the real one's docs say. */
class NotionShelfTest {
    private val server = ServerSocket(0)
    private val asked = CopyOnWriteArrayList<String>()
    private val problems = CopyOnWriteArrayList<String>()
    private val fields = HashMap<String, LinkedHashMap<String, String>>() // data source -> name -> id
    private val rowsOf = LinkedHashMap<String, Pair<String, JSONObject>>() // row -> data source, properties
    private val kids = HashMap<String, List<Pair<String, JSONObject>>>()
    private val gone = HashSet<String>()
    private val uploads = HashMap<String, Boolean>() // upload -> its bytes have come
    private val covers = HashMap<String, JSONObject>()
    @Volatile private var pictures = true
    @Volatile private var dropAnswerTo: String? = null
    @Volatile private var busyOnce = false
    private var n = 0
    private fun id(p: String) = "$p${++n}"
    private val oldNotion = Exports.notion
    private val file = File.createTempFile("shelf", ".json").also { it.delete() }
    private val store = Store(file, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private val today = LocalDate.now()
    private val now = System.currentTimeMillis() / 1000

    private val tables = LinkedHashMap<String, String>() // table -> data source
    private val trash = HashSet<String>()
    private val hidden = HashSet<String>()
    private var made = 0

    private fun kid(parent: String, type: String, o: JSONObject = JSONObject(), at: String = id("block")): String { kids[parent] = kids[parent].orEmpty() + (at to JSONObject().put("type", type).put(type, o).put("created_time", "2026-12-29T00:00:%04d".format(made++))); return at }
    private val columns = mapOf(
        "Books" to "Title,Cover,Status,Progress,Percent,Number in series,Stars,Rating,Started,Finished,Last read,Release,Published,Pages,Format,Owned,Favourite,This month,Read again,Shelves,Summary,Review,Time read,ISBN,Readers' rating,Pace,Moods,Tropes,Content warnings,Readync ID,Author,Series,Genres",
        "Authors" to "Name,Picture,Readync ID", "Series" to "Name,Picture,Readync ID", "Genres" to "Name,Picture,Readync ID", "Reading log" to "Entry,Date,Book,Pages,From page,To page,Minutes,Note,Readync ID",
        "Reading history" to "Name,Book,Status,Started,Finished,Progress,Stars,Rating,Year,Cover,Readync ID", "Highlights" to "Highlight,Colour,Book,Chapter,Note,Added,Readync ID", "Yearly goals" to "Year,Books goal,Pages goal,Books read,Pages read,Achievements,Readync ID",
        "Reading stats" to "Name,Today,This week,This month,Streak,Reading,Finished,To read,Readync ID", "Achievements" to "Name,Needed,Kind,Readync ID", "Challenges" to "Challenge,Readync ID",
    )
    private val names = listOf("years", "formats", "authors", "finished", "writers", "weekdays", "poster", "days", "months", "piles", "genres", "patchwork", "ratings", "average")

    /** A copy of the template under [parent], laid out as the real one is: pictures in columns, boxes and tabs, the tables inside a toggle. */
    private fun copy(parent: String, named: Boolean = true): String {
        val page = kid(parent, "child_page", JSONObject().put("title", "My Bookshelf"), id("copy")); covers[page] = JSONObject().put("type", "external")
        val cols = kid(page, "column_list"); val main = kid(cols, "column"); val side = kid(cols, "column")
        fun pic(at: String, n: String) = kid(at, "image", JSONObject().put("type", "file").put("file", JSONObject().put("url", "https://files/x/" + (if (named) "readync-$n.png" else "image.png") + "?sig=1")))
        val all = kid(side, "heading_3"); val home = kid(all, "child_page", JSONObject().put("title", "Tables")); names.take(6).forEach { pic(side, it) }; pic(main, "poster")
        val box = kid(main, "callout"); names.subList(7, 12).forEach { pic(kid(kid(box, "tab"), "tab_item"), it) }; names.takeLast(2).forEach { pic(main, it) }; kid(page, "child_database", JSONObject().put("title", "Books"))
        for ((n, c) in columns) {
            val db = kid(home, "child_database", JSONObject().put("title", n)); val ds = id("ds"); tables[n] = ds; dbs[db] = ds
            fields[ds] = LinkedHashMap<String, String>().also { m -> c.split(',').forEachIndexed { i, k -> m[k] = if (i == 0) "title" else id("p") } }
            if (n != "Achievements") rowsOf[id("page")] = ds to JSONObject().put(fields.getValue(ds).getValue("Readync ID"), JSONObject().put("rich_text", Exports.rich("sample")))
        }
        for ((n, k, need) in listOf(Triple("w10", "Pages", 10), Triple("w9000", "Pages", 9000), Triple("w1", "Books", 1))) { val me = n + page; rowsOf[me] = tables.getValue("Achievements") to JSONObject().put("Needed", JSONObject().put("number", need)).put("Kind", JSONObject().put("select", JSONObject().put("name", k))) }
        return page
    }
    private val dbs = HashMap<String, String>()

    private fun answer(method: String, path: String, version: String, b: JSONObject): Pair<Int, JSONObject> {
        fun bad(m: String) = 400 to JSONObject().put("message", m)
        fun lost() = 404 to JSONObject().put("message", "Could not find it")
        val parts = path.substringBefore('?').trim('/').split('/')
        fun usable(o: JSONObject): Boolean = o.optJSONObject("file_upload")?.optString("id")?.let { uploads[it] == true } ?: (o.optString("type") == "external")
        if (busyOnce) { busyOnce = false; return 429 to JSONObject() }
        if (parts[0] != "file_uploads" && version != "2026-03-11") problems += "$path asked with $version"
        fun check(ds: String, o: JSONObject): Pair<Int, JSONObject>? {
            for (k in o.keys()) {
                if (k !in fields.getValue(ds).values) return bad("$k is not a property that exists.")
                val v = o.getJSONObject(k)
                v.optJSONArray("files")?.let { a -> (0 until a.length()).forEach { if (!usable(a.getJSONObject(it))) problems += "a cover that isn't there" } }
                v.optJSONArray("relation")?.let { a -> (0 until a.length()).forEach { if (a.getJSONObject(it).getString("id") !in rowsOf) problems += "linked to a row that isn't there" } }
                v.optJSONArray("rich_text")?.let { a -> (0 until a.length()).forEach { if (a.getJSONObject(it).getJSONObject("text").getString("content").length > 2000) problems += "too long" } }
            }
            return null
        }
        if (parts.getOrNull(1) in hidden) return lost()
        return when {
            method == "POST" && parts.size == 1 && parts[0] == "file_uploads" -> if (!pictures) bad("No uploads") else { val me = id("up"); uploads[me] = false; 200 to JSONObject().put("id", me) }
            method == "POST" && parts[0] == "file_uploads" -> { if (parts[2] != "send" || uploads[parts[1]] != false) problems += "sent to no upload"; uploads[parts[1]] = b.optString("raw").let { "name=\"file\"" in it && "PNG:" in it }; 200 to JSONObject() }
            method == "POST" && parts[0] == "search" -> 200 to JSONObject().put("results", JSONArray(elsewhere.map { JSONObject().put("id", it) }))
            method == "GET" && parts[0] == "pages" -> 200 to JSONObject().put("id", parts[1]).put("in_trash", parts[1] in trash)
            method == "GET" && parts[0] == "databases" -> 200 to JSONObject().put("data_sources", JSONArray(listOf(JSONObject().put("id", dbs.getValue(parts[1])))))
            method == "GET" && parts[0] == "data_sources" -> 200 to JSONObject().put("properties", JSONObject().also { o -> fields.getValue(parts[1]).forEach { (k, v) -> o.put(k, JSONObject().put("id", v)) } })
            method == "POST" && parts.getOrNull(2) == "query" -> {
                val f = b.optJSONObject("filter")
                val hit = rowsOf.entries.filter { (k, r) -> r.first == parts[1] && k !in trash && (f == null || r.second.optJSONObject(f.getString("property"))?.optJSONArray("rich_text")?.optJSONObject(0)?.getJSONObject("text")?.getString("content").let { x -> if (f.getJSONObject("rich_text").has("is_not_empty")) x != null else x == f.getJSONObject("rich_text").getString("equals") }) }
                // As Notion answers: by name, each with its id and its plain text; two at a time here.
                fun shown(ds: String, o: JSONObject) = JSONObject().also { a -> (fields.getValue(ds).entries.map { it.key to it.value } + if (f == null) o.keys().asSequence().map { it to it }.toList() else emptyList()).forEach { (n, i) -> o.optJSONObject(i)?.let { v -> a.put(n, JSONObject(v.toString()).put("id", i).also { c -> c.optJSONArray("rich_text")?.let { l -> (0 until l.length()).forEach { k -> l.getJSONObject(k).put("plain_text", l.getJSONObject(k).getJSONObject("text").getString("content")) } } }) } } }
                val at = b.optString("start_cursor", "0").toInt(); val most = if (f?.getJSONObject("rich_text")?.has("is_not_empty") == true) 2 else b.optInt("page_size", 100)
                200 to JSONObject().put("results", JSONArray(hit.drop(at).take(most).map { JSONObject().put("id", it.key).put("cover", covers[it.key] ?: JSONObject.NULL).put("properties", shown(parts[1], it.value.second)) })).put("has_more", hit.size > at + most).put("next_cursor", if (hit.size > at + most) "${at + most}" else JSONObject.NULL)
            }
            method == "POST" && parts[0] == "pages" -> {
                val me = id("page"); val ds = b.getJSONObject("parent").getString("data_source_id")
                check(ds, b.getJSONObject("properties"))?.let { return it }
                if (b.optJSONObject("cover")?.let(::usable) != true) problems += "no banner"
                b.optJSONObject("cover")?.let { covers[me] = it }
                rowsOf[me] = ds to b.getJSONObject("properties"); 200 to JSONObject().put("id", me)
            }
            parts[1] in gone -> if (parts[0] == "pages") bad("Can't edit block that is archived.") else lost()
            method == "PATCH" && parts[0] == "pages" -> {
                if (b.optBoolean("in_trash")) { trash += parts[1]; return 200 to JSONObject() }
                b.optJSONObject("cover")?.let { covers[parts[1]] = it }
                if (parts[1] !in rowsOf) return if (parts[1] in covers) 200 to JSONObject() else lost()
                val (ds, had) = rowsOf.getValue(parts[1]); val p = b.getJSONObject("properties")
                check(ds, p)?.let { return it }
                p.keys().forEach { had.put(it, p.get(it)) }; 200 to JSONObject()
            }
            method == "GET" && parts.getOrNull(2) == "children" -> {
                val l = kids[parts[1]].orEmpty(); val from = path.substringAfter("start_cursor=", "0").toInt()
                200 to JSONObject().put("results", JSONArray(l.drop(from).take(4).map { (i, x) -> JSONObject(x.toString()).put("id", i).put("has_children", i in kids) })).put("has_more", l.size > from + 4).put("next_cursor", if (l.size > from + 4) "${from + 4}" else JSONObject.NULL)
            }
            method == "PATCH" && parts[0] == "blocks" -> {
                val was = kids.values.flatten().firstOrNull { it.first == parts[1] }?.second ?: return lost()
                val type = was.getString("type"); if (!b.has(type)) return bad("body failed validation")
                if (type == "image" && !usable(b.getJSONObject("image"))) problems += "a picture that isn't there"
                was.put(type, b.getJSONObject(type)); 200 to JSONObject()
            }
            else -> { problems += "$method $path"; lost() }
        }
    }
    private val elsewhere = ArrayList<String>()

    @Before fun start() {
        NotionShelf.pauseMs = 0; NotionShelf.covers = listOf("x"); NotionShelf.longestMs = 60_000; NotionShelf.painter = { "PNG:${it.stamp}".toByteArray() }
        Exports.notion = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { c ->
                    val inp = c.getInputStream()
                    fun line(): String { val o = java.io.ByteArrayOutputStream(); while (true) { val k = inp.read(); if (k < 0 || k == 10) break; if (k != 13) o.write(k) }; return o.toString("UTF-8") }
                    val first = line().split(' '); if (first.size < 2) return@use
                    val head = generateSequence { line().takeIf { it.isNotEmpty() } }.toList()
                    fun h(k: String) = head.firstOrNull { it.startsWith("$k:", true) }?.substringAfter(':')?.trim()
                    val len = h("Content-Length")?.toInt() ?: 0
                    val raw = ByteArray(len); var at = 0; while (at < len) { val k = inp.read(raw, at, len - at); if (k < 0) break; at += k }
                    val body = if (h("Content-Type").orEmpty().startsWith("multipart")) JSONObject().put("raw", String(raw, Charsets.UTF_8)) else if (len > 0) JSONObject(String(raw, Charsets.UTF_8)) else JSONObject()
                    asked += "${first[0]} ${first[1]}"
                    val (code, a) = synchronized(this) { runCatching { answer(first[0], first[1], h("Notion-Version").orEmpty(), body) }.getOrElse { problems += "stand-in: $it"; 500 to JSONObject() } }
                    if (dropAnswerTo != null && body.toString().contains(dropAnswerTo!!)) { dropAnswerTo = null; return@use }
                    val out = a.toString().toByteArray()
                    c.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nRetry-After: 1\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
                }
            }
        }
        store.update { s ->
            s.copy(
                notionToken = "t", notionParent = "parent", pagesByDay = mapOf(today.minusDays(1).toString() to 30, today.minusDays(2).toString() to 12),
                readingDays = mapOf("a" to mapOf(today.minusDays(1).toString() to ReadDay(pages = 30, reached = 0.4, source = "x"))),
                settings = s.settings.copy(yearGoal = 10),
                books = listOf(
                    Book("a", "The Glass Monsoon (Tides Book 2)", "Tara Sen", 0.42, ReadStatus.READING, now, coverUrl = "https://x/a.jpg", pageCount = 300),
                    Book("b", "Salt Between Stars", "Ines Varga", 1.0, ReadStatus.FINISHED, now - 100, finishedAt = now - 100, rating = 4.5, review = "Good"),
                    Book("c", "Harbour of Keys", null, 0.0, ReadStatus.TO_READ, 0),
                ).associateBy { it.document },
                facts = mapOf("a" to io.github.prithirajn.readync.data.BookFacts(genres = listOf("Fantasy"))), paperClips = listOf(Clipping("h1", "a", "Rain keeps no diary.", null, null, now - 50)),
            )
        }
    }
    @After fun stop() { server.close(); Exports.notion = oldNotion; NotionShelf.pauseMs = 350; NotionShelf.longestMs = 75_000; NotionShelf.painter = null; file.delete() }

    private fun sync() { asked.clear(); Exports.run(store); assertEquals(emptyList<String>(), problems.toList()) }
    private fun ok() = assertNull(store.snapshot.exportErrors["notion"], store.snapshot.exportErrors["notion"])
    private fun rows(table: String) = rowsOf.filter { (k, r) -> r.first == tables.getValue(table) && k !in trash }
    private fun row(table: String, name: String) = rows(table).entries.single { (_, r) -> r.second.optJSONObject("title")?.toString()?.contains(name) == true }
    private fun value(table: String, name: String, field: String): JSONObject = row(table, name).value.second.getJSONObject(fields.getValue(tables.getValue(table)).getValue(field))
    private fun say(o: JSONObject): String = o.getJSONArray("rich_text").let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).getJSONObject("text").getString("content") } }
    private fun links(o: JSONObject): List<String> = o.getJSONArray("relation").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
    private fun sent() = asked.count { it.endsWith("/send") }
    private fun edit(b: String, f: (Book) -> Book) = store.update { s -> s.copy(books = s.books + (b to f(s.books.getValue(b)))) }
    private fun use(t: NotionArt.Theme = NotionArt.Theme.PRINT) { NotionShelf.choose(store, t); sync(); ok() }

    @Test fun yourCopyIsFoundAndFilled() {
        val page = copy("parent"); use()
        assertEquals("https://www.notion.so/$page", NotionShelf.link(store.snapshot)); assertEquals(3 to 3, NotionShelf.progress(store.snapshot))
        // The samples are out, the achievements aren't.
        assertTrue(rows("Books").size == 3 && rows("Challenges").isEmpty() && rows("Achievements").size == 3)
        assertEquals("▰▰▰▰▱▱▱▱▱▱ 42%", say(value("Books", "Glass", "Progress"))); assertEquals("★★★★½", say(value("Books", "Salt", "Stars")))
        assertEquals("To read", value("Books", "Harbour", "Status").getJSONObject("select").getString("name"))
        assertEquals(listOf(row("Series", "Tides").key), links(value("Books", "Glass", "Series"))); assertEquals(2, value("Books", "Glass", "Number in series").getInt("number"))
        assertEquals(listOf(row("Authors", "Tara Sen").key), links(value("Books", "Glass", "Author"))); assertEquals(listOf(row("Genres", "Fantasy").key), links(value("Books", "Glass", "Genres")))
        val g = row("Books", "Glass").key; val y = row("Yearly goals", "${LocalDate.now().year}")
        assertEquals(listOf(g), links(value("Reading log", "Glass", "Book"))); assertEquals(120, value("Reading log", "Glass", "To page").getInt("number")); assertEquals(90, value("Reading log", "Glass", "From page").getInt("number"))
        assertEquals(listOf(g), links(value("Highlights", "Rain keeps", "Book"))); assertEquals("Yellow", value("Highlights", "Rain keeps", "Colour").getJSONObject("select").getString("name"))
        assertEquals(listOf(y.key), links(value("Reading history", "Salt", "Year"))); assertEquals(2, rows("Reading history").size)
        // Around New Year the days counted fall in two years, each with its own goal.
        assertEquals(listOf("w10$page", "w1$page").toSet(), rows("Yearly goals").values.flatMap { links(it.second.getJSONObject(fields.getValue(tables.getValue("Yearly goals")).getValue("Achievements"))) }.toSet()); assertEquals(10, value("Yearly goals", "${today.year}", "Books goal").getInt("number"))
        assertEquals("📖 Reading: 1", say(value("Reading stats", "Reading", "Reading")))
        // Every picture is drawn, and a cover for each of the two books without one, handed over once.
        assertEquals(names.size + 2, sent()); assertTrue("h1" !in store.snapshot.notionDone)
    }

    @Test fun onlyWhatChangedIsWrittenAgain() {
        copy("parent"); use(); sync(); ok(); assertEquals(emptyList<String>(), asked.toList())
        edit("a") { it.copy(percentage = 0.5) }; sync(); ok()
        assertEquals(1, asked.count { "PATCH /pages/${row("Books", "Glass").key}" == it }); assertEquals("▰▰▰▰▰▱▱▱▱▱ 50%", say(value("Books", "Glass", "Progress")))
        assertTrue(asked.toString(), asked.size <= 4) // the page, the book, its read-through
    }

    @Test fun whatIsYoursStays() {
        copy("parent"); use()
        fun set(table: String, name: String, field: String, v: JSONObject) { row(table, name).value.second.put(fields.getValue(tables.getValue(table)).getValue(field), v) }
        val upNext = JSONObject().put("select", JSONObject().put("name", "Up next")); val mine = JSONObject().put("files", JSONArray(listOf(JSONObject().put("mine", true))))
        set("Books", "Harbour", "Status", upNext); set("Books", "Harbour", "This month", JSONObject().put("checkbox", true)); set("Books", "Harbour", "Cover", mine)
        edit("c") { it.copy(pageCount = 210) }; sync(); ok()
        assertEquals(210, value("Books", "Harbour", "Pages").getInt("number")); assertEquals("Up next", value("Books", "Harbour", "Status").getJSONObject("select").getString("name"))
        assertTrue(value("Books", "Harbour", "This month").getBoolean("checkbox")); assertTrue("mine" in value("Books", "Harbour", "Cover").toString())
        // Started in Readync, and another cover: those do go there.
        edit("c") { it.copy(status = ReadStatus.READING, percentage = .1, coverUrl = "https://x/new.jpg") }; sync(); ok()
        assertEquals("Reading", value("Books", "Harbour", "Status").getJSONObject("select").getString("name")); assertTrue("new.jpg" in value("Books", "Harbour", "Cover").toString().replace("\\", ""))
    }

    @Test fun whatYouDeleteStaysDeleted() {
        copy("parent"); use()
        val g = row("Books", "Glass").key; val poster = kids.values.flatten().first { (_, b) -> b.optJSONObject("image")?.toString()?.contains("file_upload") == true }.first
        gone += g; gone += kids.values.flatten().filter { it.second.getString("type") == "image" }.map { it.first }; val had = rowsOf.size
        edit("a") { it.copy(percentage = 0.6) }; store.update { it.copy(pagesByDay = it.pagesByDay + (today.minusDays(3).toString() to 5)) }
        sync(); ok(); assertEquals(had, rowsOf.size); sync(); ok(); assertTrue(asked.none { g in it || poster in it })
    }

    @Test fun anUnreachablePageDeletesNothing() {
        val page = copy("parent"); use(); val g = row("Books", "Glass").key
        hidden += page; hidden += g; edit("a") { it.copy(percentage = 0.6) }; sync()
        assertTrue(store.snapshot.exportErrors["notion"]!!.contains("Connections"))
        hidden.clear(); trash += page; sync(); assertTrue(store.snapshot.exportErrors["notion"]!!.contains("bin"))
        trash -= page; sync(); ok(); assertEquals("▰▰▰▰▰▰▱▱▱▱ 60%", say(value("Books", "Glass", "Progress")))
    }

    @Test fun aColumnYouDeletedOrRenamedIsNoProblem() {
        copy("parent"); use(); val lib = fields.getValue(tables.getValue("Books"))
        lib.remove("Series"); lib["My stars"] = lib.remove("Stars")!!
        edit("b") { it.copy(rating = 3.0) }; store.update { s -> s.copy(books = s.books + ("d" to Book("d", "New One", "X", 0.1, ReadStatus.READING, now))) }
        sync(); ok(); assertEquals("★★★", say(value("Books", "Salt", "My stars"))); row("Books", "New One")
    }

    @Test fun anotherLookIsTheSamePageInOtherColours() {
        val page = copy("parent"); use(); val rows = rowsOf.size; covers.remove(page); covers[page] = JSONObject()
        use(NotionArt.Theme.MIDNIGHT)
        assertEquals(names.size, sent()); assertEquals(rows, rowsOf.size); assertTrue("webb1" in covers.getValue(page).toString())
        assertTrue(kids.values.flatten().any { it.second.optJSONObject("callout")?.optString("color") == "blue_background" })
        sync(); ok(); assertEquals(emptyList<String>(), asked.toList())
    }

    @Test fun theCopyIsFoundWhereverItIs() {
        NotionShelf.choose(store, NotionArt.Theme.PRINT); sync(); assertTrue(store.snapshot.exportErrors["notion"]!!.contains("Get the template"))
        // The page given is the copy itself.
        val a = copy("nowhere"); assertTrue(NotionShelf.isCopy(store, "t", a)); assertFalse(NotionShelf.isCopy(store, "t", "parent")); store.update { NotionShelf.moved(it).copy(notionParent = a) }; sync(); ok(); assertTrue(NotionShelf.link(store.snapshot)!!.endsWith(a))
        // Another copy, only found by searching, whose pictures lost their names.
        val b = copy("nowhere", named = false); elsewhere += b; store.update { NotionShelf.moved(it).copy(notionParent = "parent") }; sync(); ok()
        assertTrue(NotionShelf.link(store.snapshot)!!.endsWith(b)); assertEquals(names.size + 2, sent()); assertEquals(NotionArt.Theme.PRINT, NotionShelf.theme(store.snapshot))
        // Two on one page: the newest.
        copy("parent"); val c = copy("parent"); store.update { NotionShelf.moved(it) }; sync(); ok(); assertTrue(NotionShelf.link(store.snapshot)!!.endsWith(c))
    }

    @Test fun eachSittingIsARow() {
        copy("parent"); use(); val day = row("Reading log", "Glass").key
        val dir = java.nio.file.Files.createTempDirectory("sat").toFile(); val was = io.github.prithirajn.readync.source.SessionLog.dir; io.github.prithirajn.readync.source.SessionLog.dir = dir
        try {
            val morning = today.minusDays(1).atTime(8, 10).toEpochSecond(java.time.ZoneOffset.UTC)
            fun sat(at: Long, secs: Int, a: Int, b: Int) = io.github.prithirajn.readync.source.CrossPointClient.ReadingSession("a", at, secs, 0, a, b)
            io.github.prithirajn.readync.source.SessionLog.save(listOf(sat(morning, 1200, 3000, 3300), sat(morning + 40_000, 2700, 3300, 4000), sat(morning + 60, 5, 3000, 3000)))
            store.update { it.copy(facts = mapOf("a" to io.github.prithirajn.readync.data.BookFacts(genres = listOf("Fantasy"), rating = 4.123, pace = "Slow-paced", moods = listOf("dark"), warnings = listOf("Blood, a lot"))), books = it.books + ("a" to it.books.getValue("a").copy(isbn = "978"))) }
            sync(); ok()
            val f = fields.getValue(tables.getValue("Reading log")); val l = rows("Reading log").mapValues { (_, r) -> r.second }
            assertEquals(2, l.size); assertTrue(day in l) // the day's row is its first sitting now
            assertEquals(setOf("${today.minusDays(1)}T08:10:00Z", "${today.minusDays(1)}T19:16:40Z"), l.values.map { it.getJSONObject(f.getValue("Date")).getJSONObject("date").getString("start") }.toSet())
            assertEquals(setOf(Triple(90, 99, 20), Triple(99, 120, 45)), l.values.map { Triple(it.getJSONObject(f.getValue("From page")).getInt("number"), it.getJSONObject(f.getValue("To page")).getInt("number"), it.getJSONObject(f.getValue("Minutes")).getInt("number")) }.toSet())
            assertEquals("1 h 5 min in 2 sittings", say(value("Books", "Glass", "Time read"))); assertEquals("978", say(value("Books", "Glass", "ISBN"))); assertEquals(4.12, value("Books", "Glass", "Readers' rating").getDouble("number"), 0.0)
            assertEquals("Slow", value("Books", "Glass", "Pace").getJSONObject("select").getString("name")); assertTrue("Blood  a lot" in value("Books", "Glass", "Content warnings").toString() || "Blood a lot" in value("Books", "Glass", "Content warnings").toString())
            sync(); ok(); assertEquals(emptyList<String>(), asked.toList())
        } finally { io.github.prithirajn.readync.source.SessionLog.dir = was; dir.deleteRecursively() }
    }

    @Test fun aPageFilledBeforeIsTakenOn() {
        copy("parent"); use(); val had = rowsOf.size; val covers0 = sent()
        fun set(name: String, field: String, v: JSONObject) { row("Books", name).value.second.put(fields.getValue(tables.getValue("Books")).getValue(field), v) }
        set("Harbour", "Status", JSONObject().put("select", JSONObject().put("name", "Up next")))
        // Another phone, or Readync installed again: nothing is known, and one book has moved on.
        NotionShelf.stop(store); edit("a") { it.copy(percentage = .7) }; use()
        assertEquals(had, rowsOf.size); assertEquals("▰▰▰▰▰▰▰▱▱▱ 70%", say(value("Books", "Glass", "Progress"))); assertEquals("Up next", value("Books", "Harbour", "Status").getJSONObject("select").getString("name"))
        assertEquals(covers0 - 2, sent()) // the page's pictures; the covers there stay
        sync(); ok(); assertEquals(emptyList<String>(), asked.toList())
    }

    @Test fun aRereadIsARowOfItsOwn() {
        copy("parent"); use(); store.update { it.copy(rereads = mapOf("b" to now)) }; edit("b") { it.copy(status = ReadStatus.READING, percentage = .2, finishedAt = null) }; sync(); ok()
        assertEquals(setOf("Finished", "Reading"), rows("Reading history").filter { "Salt" in it.value.second.toString() }.map { it.value.second.getJSONObject(fields.getValue(tables.getValue("Reading history")).getValue("Status")).getJSONObject("select").getString("name") }.toSet())
    }

    @Test fun aLostAnswerMakesNoSecondRow() {
        copy("parent"); dropAnswerTo = "Harbour of Keys"; NotionShelf.choose(store, NotionArt.Theme.PRINT); sync()
        assertTrue(store.snapshot.exportErrors["notion"]!!.contains("carries on"))
        sync(); ok(); row("Books", "Harbour"); assertEquals(3 to 3, NotionShelf.progress(store.snapshot))
    }

    @Test fun aBigLibraryGoesInOverAFewSyncs() {
        copy("parent"); NotionShelf.longestMs = 0; NotionShelf.choose(store, NotionArt.Theme.PRINT); sync(); ok(); assertEquals(0 to 3, NotionShelf.progress(store.snapshot))
        NotionShelf.longestMs = 60_000; sync(); ok(); assertEquals(3 to 3, NotionShelf.progress(store.snapshot)); assertEquals(3, rows("Books").size)
    }

    @Test fun aBooksPageHasItsCoverForABanner() {
        copy("parent"); use()
        fun top(t: String) = covers.getValue(rows("Books").entries.single { t in it.value.second.toString() }.key).toString().replace("\\/", "/")
        assertTrue(top("Glass Monsoon"), "https://x/a.jpg" in top("Glass Monsoon")); assertTrue(top("Salt"), "file_upload" in top("Salt"))
        // One you pick in Notion stays, until the book gets another cover here.
        val row = rows("Books").entries.single { "Glass Monsoon" in it.value.second.toString() }.key; covers[row] = JSONObject().put("mine", true)
        edit("a") { it.copy(percentage = 0.5) }; sync(); ok(); assertTrue("mine" in top("Glass Monsoon"))
        edit("a") { it.copy(coverUrl = "https://x/new.jpg") }; sync(); ok(); assertTrue("https://x/new.jpg" in top("Glass Monsoon"))
    }

    @Test fun aPageFilledByAnEarlierVersionGetsItsBanners() {
        copy("parent"); use()
        // As the version before left it: no banners yet, and not looked over for rows from another phone.
        store.update { x -> x.copy(extras = x.extras + ("notion.page" to JSONObject(x.extras.getValue("notion.page")).also { it.remove("tops"); it.remove("adopted") }.toString())) }
        val row = rows("Books").entries.single { "Glass Monsoon" in it.value.second.toString() }.key; covers[row] = JSONObject().put("old", true)
        sync(); ok(); assertTrue(covers.getValue(row).toString(), "a.jpg" in covers.getValue(row).toString())
        sync(); ok(); assertTrue(asked.none { it.startsWith("PATCH /pages") })
    }

    @Test fun aPageTakenOnKeepsABannerYouPicked() {
        copy("parent"); use()
        fun row(t: String) = rows("Books").entries.single { t in it.value.second.toString() }.key
        val a = row("Glass Monsoon"); val b = row("Salt")
        covers[a] = JSONObject().put("type", "external").put("external", JSONObject().put("url", "https://www.notion.so/images/page-cover/woodcuts_1.jpg")); covers[b] = JSONObject().put("type", "external").put("external", JSONObject().put("url", "https://mine/x.jpg"))
        NotionShelf.stop(store); use()
        assertTrue(covers.getValue(a).toString(), "a.jpg" in covers.getValue(a).toString()); assertTrue(covers.getValue(b).toString(), "mine" in covers.getValue(b).toString())
        assertEquals(3, rows("Books").size); sync(); ok(); assertTrue(asked.none { it.startsWith("PATCH /pages") })
    }

    @Test fun aCoverNotionCantShowIsHandedOver() {
        copy("parent"); edit("a") { it.copy(coverUrl = "https://gone.invalid/a.jpg") }; use()
        val f = rows("Books").values.single { "Glass Monsoon" in it.second.toString() }.second.getJSONObject(fields.getValue(tables.getValue("Books")).getValue("Cover")).toString()
        assertTrue(f, "file_upload" in f && "gone" !in f)
    }

    @Test fun namesGenresAndSeriesReadWell() {
        fun by(a: String) = ShelfData.authors(Book("x", "T", a, 0.0, ReadStatus.READING, 0))
        assertEquals(listOf("Bhoot Bahadur"), by("Bahadur, Bhoot")); assertEquals(listOf("J. R. R. Tolkien"), by("Tolkien, J. R. R.")); assertEquals(listOf("Sammy Davis, Jr."), by("Sammy Davis, Jr."))
        assertEquals(listOf("Ann Leckie", "Yoon Ha Lee"), by("Ann Leckie, Yoon Ha Lee")); assertEquals(listOf("Anand Gandhi", "Zain Memon"), by("Anand Gandhi, Zain Memon"))
        assertEquals("Dark Fantasy", ShelfData.genre("🦇 Dark Fantasy")); assertEquals("LGBTQIA+", ShelfData.genre("Lgbtqia+")); assertEquals("LitRPG", ShelfData.genre("Litrpg")); assertEquals("Science Fiction", ShelfData.genre("Science Fiction"))
        val b = store.snapshot.books.getValue("b"); fun facts(n: String?) = store.snapshot.copy(facts = mapOf("b" to io.github.prithirajn.readync.data.BookFacts(series = "Salt Between Stars", seriesNumber = n)))
        assertEquals(null, ShelfData.series(facts(null), b)); assertEquals("Salt Between Stars" to 1.0, ShelfData.series(facts("1"), b))
    }

    @Test fun aDaysPagesAreSharedByItsSittings() {
        val day = today.minusDays(3); val at = day.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond(); val off = java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at)).totalSeconds / 60
        fun sat(doc: String, after: Int, min: Int) = io.github.prithirajn.readync.source.CrossPointClient.ReadingSession(doc, at + after * 60, min * 60, off)
        val l = listOf(sat("a", 0, 30), sat("a", 60, 10), sat("b", 90, 20))
        fun pages(s: io.github.prithirajn.readync.data.Snapshot) = ShelfData.log(s, l, today, 30).filter { it.date == day }.sortedBy { it.at }.map { it.pages }
        // Known for a book: over its own sittings. Known for the day only: over all of them, nothing lost.
        assertEquals(listOf(30, 10, null), pages(store.snapshot.copy(readingDays = mapOf("a" to mapOf("$day" to ReadDay(pages = 40, source = "x"))), pagesByDay = emptyMap())))
        assertEquals(listOf(33, 11, 22), pages(store.snapshot.copy(readingDays = emptyMap(), pagesByDay = mapOf("$day" to 66))))
        assertEquals(listOf(30, 10, 26), pages(store.snapshot.copy(readingDays = mapOf("a" to mapOf("$day" to ReadDay(pages = 40, source = "x"))), pagesByDay = mapOf("$day" to 66))))
    }

    @Test fun stoppedItStartsNothingNew() {
        copy("parent"); NotionShelf.choose(store, NotionArt.Theme.PRINT); NotionShelf.halt = true
        try { sync(); ok(); Exports.finishShelf(store) } finally { NotionShelf.halt = false }
        assertEquals(0 to 3, NotionShelf.progress(store.snapshot)); Exports.finishShelf(store); ok(); assertEquals(3 to 3, NotionShelf.progress(store.snapshot))
    }

    @Test fun askedForByHandItGoesOnUntilAllIsIn() {
        copy("parent"); NotionShelf.longestMs = 0; NotionShelf.choose(store, NotionArt.Theme.PRINT); sync(); ok(); assertTrue(NotionShelf.more(store.snapshot))
        NotionShelf.handMs = 200; Exports.finishShelf(store); assertTrue(NotionShelf.more(store.snapshot)); assertFalse(NotionShelf.filling.value)
        NotionShelf.handMs = 60_000; NotionShelf.longestMs = 60_000; Exports.finishShelf(store); ok()
        assertEquals(3 to 3, NotionShelf.progress(store.snapshot)); assertFalse(NotionShelf.more(store.snapshot)); assertEquals(3, rows("Books").size)
        asked.clear(); Exports.finishShelf(store); assertEquals(emptyList<String>(), asked.toList())
    }

    @Test fun withoutPicturesTheRowsStillGoIn() { pictures = false; copy("parent"); use(); assertEquals(3 to 3, NotionShelf.progress(store.snapshot)) }

    @Test fun busyIsWaitedOutAndOffTouchesNothing() {
        copy("parent"); busyOnce = true; use()
        NotionShelf.stop(store); assertFalse(NotionShelf.on(store.snapshot)); store.update { it.copy(notionDone = setOf("h1")) }
        edit("a") { it.copy(percentage = 0.9) }; sync(); ok(); assertEquals(emptyList<String>(), asked.toList())
    }
}
