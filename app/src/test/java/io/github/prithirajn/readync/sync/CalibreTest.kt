package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.trackers.CalibreTracker
import io.github.prithirajn.readync.trackers.Session
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Reading sent into calibre: against a stand-in for its Content server, and the same steps against the real one where it's installed. */
class CalibreTest {
    private val file = File.createTempFile("calibre", ".json").also { it.delete() }
    private val store = Store(file, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private val finished = LocalDate.of(2026, 12, 20).atTime(15, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
    private val closing = ArrayList<() -> Unit>()

    @After fun close() { SyncEngine.busyUntil.remove("calibre"); closing.forEach { runCatching(it) }; file.delete() }

    private fun fill() = store.update {
        it.copy(books = listOf(
            Book("a", "Moby-Dick; or, The Whale", "Herman Melville", 0.62, ReadStatus.READING, 100, isbn = "0142437247"),
            Book("b", "Emma", "Jane Austen", 1.0, ReadStatus.FINISHED, 90, finishedAt = finished, startedAt = finished - 864_000, rating = 4.5, review = "Clever & <kind>.\n\nRead it again."),
            Book("c", "Not In Calibre", "Nobody", 0.2, ReadStatus.READING, 80),
            Book("d", "Emma", "Somebody Else", 0.3, ReadStatus.READING, 70),
        ).associateBy { it.document }, historyClips = it.historyClips + Clipping("m1", "a", "Call me <Ishmael>.", "first line", "Loomings", 1000, percent = 0.01))
    }
    private fun book(id: String, f: (Book) -> Book) = store.update { s -> s.copy(books = s.books + (id to f(s.books.getValue(id)))) }

    /** Signs in as the app does; the connector's login kept with it. */
    private fun link(url: String, user: String, pw: String) {
        val l = CalibreTracker.signInWithServer(url, user, pw)
        store.updateService("calibre") { it.copy(linked = true, enabled = true, credential = l.credential, account = l.account, needsReauth = false) }
        Calibre.library = { store.snapshot }
    }
    private fun session() = Session(store.snapshot.service("calibre").credential)

    /** What's in calibre for book 1 (Moby-Dick) or 2 (Emma), asked for the way calibre gives it. */
    private fun steps(url: String) {
        val there = Calibre.Client(url, "readync", "pw", "lib")
        fun of(id: Int) = there.set(id, JSONObject())!!
        fun st() = Calibre.state(store.snapshot)!!
        fill()

        // Wrong passwords, and a user that may only look, are told apart, and nothing is kept.
        val wrong = runCatching { link(url, "readync", "nope") }.exceptionOrNull() as ServiceException
        assertTrue(wrong.message!!, "username and password" in wrong.message!!)
        val looks = runCatching { link(url, "viewer", "pw") }.exceptionOrNull() as ServiceException
        assertTrue(looks.message!!, "isn't allowed to make changes" in looks.message!!)
        assertNull(Calibre.state(store.snapshot))

        there.set(2, JSONObject().put("#my_review", "<p>Mine</p>"))
        link(url, "readync", "pw"); Calibre.run(store, force = true)
        assertNull(st().error); assertEquals(2, st().matched); assertEquals(setOf("Not In Calibre", "Emma"), st().missing.toSet())
        assertEquals(mapOf("progress" to "#readpct", "status" to "#rstatus", "started" to "#started_on", "finished" to "#date_read", "rating" to "rating", "review" to "#my_review", "time" to "#minutes", "highlights" to "#highlights"), st().chosen.mapKeys { it.key.id })
        assertEquals(62, of(1).getInt("#readpct")); assertEquals("Reading", of(1).getString("#rstatus"))
        assertTrue(of(1).getString("#highlights"), "Call me &lt;Ishmael&gt;." in of(1).getString("#highlights") && "first line" in of(1).getString("#highlights"))
        assertEquals(100, of(2).getInt("#readpct")); assertEquals("Finished", of(2).getString("#rstatus")); assertEquals(9, of(2).getInt("rating"))
        assertEquals(LocalDate.of(2026, 12, 20), java.time.OffsetDateTime.parse(of(2).getString("#date_read")).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate())
        // Yours in calibre stays.
        assertEquals("<p>Mine</p>", of(2).getString("#my_review"))

        // Read on: the new place goes; what you changed in calibre since doesn't get undone.
        there.set(2, JSONObject().put("rating", 4))
        book("a") { it.copy(percentage = 0.7) }; book("b") { it.copy(rating = 3.0) }
        Calibre.run(store); assertEquals(70, of(1).getInt("#readpct")); assertEquals(4, of(2).getInt("rating"))

        // A place put there by something else is moved on, never back.
        there.set(1, JSONObject().put("#readpct", 90)); book("a") { it.copy(percentage = 0.8) }
        Calibre.run(store); assertEquals(90, of(1).getInt("#readpct"))
        book("a") { it.copy(percentage = 0.95) }; Calibre.run(store); assertEquals(95, of(1).getInt("#readpct"))

        // Not sent any more, then somewhere else.
        Calibre.choose(store, Calibre.Field.HIGHLIGHTS, null); Calibre.refreshColumns(store)
        assertTrue(Calibre.Field.HIGHLIGHTS !in st().chosen)
        Calibre.choose(store, Calibre.Field.PROGRESS, "#pct"); Calibre.run(store)
        assertEquals(0.95, of(1).getDouble("#pct"), 1e-6)
        fromCalibre(there)
    }

    /** What you, or a plugin, put in calibre's columns comes back: into what's empty here, and never Readync's own echo. */
    private fun fromCalibre(there: Calibre.Client) {
        val day = LocalDate.of(2026, 11, 2)
        there.set(1, JSONObject().put("#started_on", "2026-11-02T10:00:00+00:00")); there.set(2, JSONObject().put("#minutes", 90))
        book("b") { it.copy(review = null, rating = null) }; book("a") { it.copy(startedAt = null) }
        Calibre.choose(store, Calibre.Field.STARTED, "#started_on"); Calibre.choose(store, Calibre.Field.TIME, "#minutes")
        Calibre.run(store, force = true)
        val b = store.snapshot.books
        assertEquals("Mine", b.getValue("b").review); assertNull(b.getValue("b").rating) // calibre's own rating isn't taken for yours
        assertEquals(day, java.time.Instant.ofEpochSecond(b.getValue("a").startedAt!!).atZone(java.time.ZoneOffset.UTC).toLocalDate())
        // A total isn't a day's reading; what it grows by is.
        assertNull(store.snapshot.readingDays["b"]); there.set(2, JSONObject().put("#minutes", 125)); Calibre.run(store, force = true)
        assertEquals(listOf(35), store.snapshot.readingDays.getValue("b").values.map { it.minutes })

        // Gone from Readync, the columns Readync filled don't bring them back as calibre's; one you filled does.
        there.set(1, JSONObject().put("#rstatus", "Finished").put("#pct", 1.0)); store.update { it.copy(books = emptyMap()) }; Calibre.entries(there0(), now = true)
        val lib = CalibreTracker.library(session()); assertEquals(listOf("Moby-Dick"), lib.map { it.title }); assertEquals(ReadStatus.FINISHED, lib[0].status); assertEquals(1.0, lib[0].fraction!!, 0.0)
        // Here already from a reader of its own: not a second time.
        store.update { it.copy(books = mapOf("k" to Book("k", "Moby Dick", "Herman Melville", 0.5, ReadStatus.READING, 5, origin = "kosync"))) }
        assertEquals(emptyList<Any>(), CalibreTracker.library(session()))
    }
    private fun there0() = Calibre.client(session().data)!!

    private val pages = listOf("Loomings", "The Carpet-Bag", "The Spouter-Inn").map { t ->
        t to (1..12).joinToString("") { i -> "<p id=\"p$i\">$t, paragraph $i: some years ago, never mind how <i>long precisely</i>, I thought &amp; sailed about a little, number ${t.length * 100 + i}.</p>\n" }
    }
    /** A small EPUB with a cover page and three chapters. */
    private fun epub(): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val z = java.util.zip.ZipOutputStream(out)
        fun put(n: String, t: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
        put("mimetype", "application/epub+zip")
        put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
        val names = listOf("cover") + pages.indices.map { "c${it + 1}" }
        put("OEBPS/book.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Moby-Dick</dc:title><dc:creator>Herman Melville</dc:creator><dc:language>en</dc:language><dc:identifier id="i">x1</dc:identifier></metadata><manifest>${names.joinToString("") { "<item id=\"$it\" href=\"text/$it.xhtml\" media-type=\"application/xhtml+xml\"/>" }}<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest><spine toc="ncx">${names.joinToString("") { "<itemref idref=\"$it\"/>" }}</spine></package>""")
        put("OEBPS/toc.ncx", """<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head/><docTitle><text>Moby-Dick</text></docTitle><navMap>${pages.indices.joinToString("") { "<navPoint id=\"n$it\" playOrder=\"${it + 1}\"><navLabel><text>${pages[it].first}</text></navLabel><content src=\"text/c${it + 1}.xhtml\"/></navPoint>" }}</navMap></ncx>""")
        fun page(t: String, b: String) = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\">\n<head><title>$t</title></head>\n<body>\n$b</body>\n</html>"
        put("OEBPS/text/cover.xhtml", page("Cover", "<h1>Moby-Dick</h1>\n")); pages.forEachIndexed { i, (t, b) -> put("OEBPS/text/c${i + 1}.xhtml", page(t, "<h2>$t</h2>\n<div>$b</div>\n")) }
        z.close(); return out.toByteArray()
    }

    /** Place, highlights and bookmarks, there and back, for a book with an EPUB (number 3). */
    private fun both(url: String) {
        link(url, "readync", "pw"); store.update { it.copy(books = emptyMap()) }; Calibre.prepare(store)
        val T = CalibreTracker; val s = session(); val c = there0()
        val hit = T.search(s, "Moby Dick, or the Whale", "Herman Melville").first { T.number(it.id) == 3 }
        val l = Link("calibre", "doc", hit.id, title = hit.title, author = hit.author)
        assertNull(T.position(s, l))

        T.pushProgress(s, l, 60, Visibility.PRIVATE)
        fun kept() = c.annotations(listOf(3 to "EPUB")).getJSONObject("3:EPUB")
        val put = kept().getJSONArray("last_read_positions").getJSONObject(0)
        assertEquals(0.6, put.getDouble("pos_frac"), 1e-9); assertTrue(put.getString("cfi"), put.getString("cfi").startsWith("epubcfi(/6/2/4/4/"))
        // Its own place isn't taken for reading done in calibre; another device's is.
        assertNull(T.position(s, l)); assertEquals(60, T.state(s, l).percent)
        c.setPlace(3, "EPUB", "browser", "epubcfi(/8/2/4/4/4/1:0)", 0.8)
        T.position(s, l)!!.let { assertEquals(0.8, it.fraction, 1e-9); assertTrue(System.currentTimeMillis() / 1000 - it.updatedAt < 60) }
        val got = T.library(s).single { it.id == hit.id }; assertEquals(0.8, got.fraction!!, 1e-9); assertEquals(ReadStatus.READING, got.status)

        // A highlight across an italic word, with its note; edited; one made there; deleted.
        val words = "never mind how long precisely, I thought & sailed about a little, number 1405."
        val clip = Clipping("m9", "doc", words, "so it goes", "The Carpet-Bag", 1_700_000_000, color = "green")
        val id = T.postHighlight(s, l, 60, clip, null)!!
        fun hl() = kept().getJSONObject("annotations_map").getJSONArray("highlight").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.optBoolean("removed") } }
        hl().single().let { assertEquals(words, it.getString("highlighted_text")); assertEquals("so it goes", it.getString("notes")); assertEquals("green", it.getJSONObject("style").getString("which")); assertEquals(2, it.getInt("spine_index")); assertEquals("OEBPS/text/c2.xhtml", it.getString("spine_name")); assertTrue(it.getString("start_cfi"), it.getString("start_cfi").startsWith("/2/4/4/10/1:")) }
        assertEquals(id, T.postHighlight(s, l, 60, clip.copy(note = "changed"), id)); assertEquals("changed", hl().single().getString("notes"))
        T.highlights(s, l).single().let { assertEquals("calibre:$id", it.id); assertEquals("The Carpet-Bag", it.chapter); assertEquals("green", it.color); assertEquals("doc", it.document) }
        T.deleteHighlight(s, id); assertEquals(emptyList<Any>(), T.highlights(s, l)); T.postHighlight(s, l, 60, clip, null); assertEquals(emptyList<Any>(), hl())

        // Bookmarks, by the place they're at.
        val x = "/body/DocFragment[4]/body/div/p[3]/text()[1].5"
        val m = T.addBookmark(s, l, x, "Here")!!; val m2 = T.addBookmark(s, l, "/body/DocFragment[2]/body/div/p[2]", "Here")!!
        T.bookmarks(s, l).associateBy { it.id }.let { assertEquals(setOf(m, m2), it.keys); assertEquals(x.replace("div/", "div[1]/"), it.getValue(m).xpath); assertEquals("Here (2)", it.getValue(m2).title) }
        T.deleteBookmark(s, l, m2); assertEquals(listOf(m), T.bookmarks(s, l).map { it.id })
        T.setStatus(s, l, ReadStatus.FINISHED); assertEquals(100, T.state(s, l).percent)
        // Left as a reader would find it, for a look at it by eye.
        T.postHighlight(s, l, 60, clip.copy(id = "m10", text = "Loomings, paragraph 3: some years ago", note = "first"), null); T.pushProgress(s, l, 60, Visibility.PRIVATE)
    }

    @Test fun placesHighlightsAndBookmarksBothWays() { StandIn().use { it.withEpub(epub()); both(it.url) } }

    @Test fun readingGoesIntoTheStandIn() { StandIn().use { steps(it.url) } }

    @Test fun onlyWhatChangedIsSentAndAnAbsenceIsNoError() {
        val server = StandIn(); fill()
        link(server.url, "readync", "pw"); Calibre.run(store, force = true)
        server.asked.clear(); Calibre.run(store); assertEquals(emptyList<String>(), server.asked.toList())
        // Taken out of calibre: looked for again, no error.
        server.books.remove(1); book("a") { it.copy(percentage = 0.9) }; Calibre.run(store); Calibre.run(store)
        assertNull(Calibre.state(store.snapshot)!!.error); assertEquals(1, Calibre.state(store.snapshot)!!.matched)
        server.close(); book("b") { it.copy(rating = 1.0) }; Calibre.run(store, force = true)
        val s = Calibre.state(store.snapshot)!!
        assertNull(s.error); assertTrue(s.awayAt > 0)
        // It isn't asked again for a while, then it is.
        val at = s.awayAt; Calibre.run(store); assertEquals(at, Calibre.state(store.snapshot)!!.awayAt)
        store.update { it.copy(services = it.services - "calibre") }; Calibre.run(store); assertNull(Calibre.state(store.snapshot)); assertTrue(store.snapshot.extras.keys.none { it.startsWith("calibre") })
    }

    @Test fun addressesAndIsbns() {
        assertEquals("http://192.168.1.5:8080", Calibre.address("192.168.1.5")); assertEquals("http://192.168.1.5:9000", Calibre.address(" 192.168.1.5:9000/ "))
        assertEquals("https://books.home/calibre", Calibre.address("https://books.home/calibre/opds")); assertEquals("http://pc:8080", Calibre.address("http://pc:8080/#library_id=x"))
        assertEquals("epubcfi(/14/2/4/2/1:5)", CalibreTracker.toCalibre("epubcfi(/6/14!/4/2/1:5)")); assertEquals(Triple(6, "/2/4/2/1:5", "/2/4/4/1:9"), CalibreTracker.ends("epubcfi(/6/14!/4,/2/1:5,/4/1:9)"))
        assertEquals("9780142437247", Calibre.isbn13("0142437247")); assertEquals("9780142437247", Calibre.isbn13("978-0-14-243724-7")); assertNull(Calibre.isbn13("B00ABC"))
    }

    @Test fun valuesFitTheirColumns() {
        val b = Book("b", "Emma", "Jane Austen", 0.4, ReadStatus.DNF, 1, rating = 3.5)
        fun col(type: String, d: String = "{}") = Calibre.Column("#x", "X", type, JSONObject(d))
        assertEquals(40.0, Calibre.value(Calibre.Field.PROGRESS, col("float"), b, emptyList())); assertEquals(0.4, Calibre.value(Calibre.Field.PROGRESS, col("float", """{"number_format":"{:.0%}"}"""), b, emptyList()))
        assertEquals("Abandoned", Calibre.value(Calibre.Field.STATUS, col("enumeration", """{"enum_values":["TBR","Abandoned","Read"]}"""), b, emptyList()))
        assertNull(Calibre.value(Calibre.Field.STATUS, col("enumeration", """{"enum_values":["Reading","Finished"]}"""), b, emptyList())); assertNull(Calibre.value(Calibre.Field.STATUS, col("bool"), b, emptyList()))
        assertEquals(7, Calibre.value(Calibre.Field.RATING, col("rating", """{"allow_half_stars":true}"""), b, emptyList())); assertEquals(8, Calibre.value(Calibre.Field.RATING, col("rating"), b, emptyList()))
        // Only finished books have a finish; names decide which date is which.
        val dates = listOf(col("datetime").let { Calibre.Column("#started", "Started", "datetime", it.display) }, Calibre.Column("#last_seen", "Last seen", "datetime", JSONObject()))
        assertEquals("#started", Calibre.guess(Calibre.Field.STARTED, dates)?.key); assertNull(Calibre.guess(Calibre.Field.FINISHED, dates))
    }

    /** calibre itself, where it's installed (not on the build server): a library made for this, its Content server, the same steps. */
    @Test fun readingGoesIntoRealCalibre() {
        val has = runCatching { ProcessBuilder("calibredb", "--version").start().waitFor(20, TimeUnit.SECONDS) }.getOrDefault(false)
        assumeTrue("calibre isn't installed", has)
        val dir = Files.createTempDirectory("calib").toFile(); closing += { dir.deleteRecursively() }
        fun sh(vararg c: String) { val p = ProcessBuilder(*c).directory(dir).redirectErrorStream(true).also { it.environment()["CALIBRE_CONFIG_DIRECTORY"] = "$dir/conf" }.start(); val t = p.inputStream.bufferedReader().readText(); assertEquals(t, 0, p.waitFor()) }
        val db = arrayOf("calibredb", "--with-library", "$dir/lib"); File(dir, "lib").mkdirs()
        sh(*db, "add", "--empty", "-t", "Moby-Dick", "-a", "Melville, Herman", "-i", "9780142437247"); sh(*db, "add", "--empty", "-t", "Emma: A Novel", "-a", "Jane Austen")
        sh(*db, "add_custom_column", "readpct", "Read %", "int"); sh(*db, "add_custom_column", "pct", "Pct", "float", "--display", """{"number_format":"{:.0%}"}""")
        sh(*db, "add_custom_column", "rstatus", "Reading status", "enumeration", "--display", """{"enum_values":["Reading","Finished"]}"""); sh(*db, "add_custom_column", "started_on", "Began it", "datetime"); sh(*db, "add_custom_column", "minutes", "M", "int"); sh(*db, "add_custom_column", "date_read", "Date read", "datetime")
        sh(*db, "add_custom_column", "my_review", "My review", "comments"); sh(*db, "add_custom_column", "highlights", "Highlights", "comments")
        File(dir, "whale.epub").writeBytes(epub()); sh(*db, "add", "-d", "$dir/whale.epub")
        File(dir, "u.py").writeText("from calibre.srv.users import UserManager\nm=UserManager('$dir/u.db'); m.add_user('readync','pw'); m.add_user('viewer','pw',readonly=True)\n"); sh("calibre-debug", "-e", "$dir/u.py")
        val port = ServerSocket(0).use { it.localPort }
        val p = ProcessBuilder("calibre-server", "--port", "$port", "--listen-on", "127.0.0.1", "--userdb", "$dir/u.db", "--enable-auth", "$dir/lib").redirectErrorStream(true).redirectOutput(File(dir, "log")).also { it.environment()["CALIBRE_CONFIG_DIRECTORY"] = "$dir/conf" }.start()
        closing.add(0) { p.destroy(); p.waitFor(10, TimeUnit.SECONDS) }
        for (i in 0 until 60) { if (runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess) break; Thread.sleep(500) }
        both("http://127.0.0.1:$port")
        System.getenv("CALIBRE_LOOK")?.let { File(it).writeText("$port"); while (File(it).exists()) Thread.sleep(500) }
        store.update { it.copy(books = emptyMap(), services = emptyMap()) }; Calibre.run(store)
        sh(*db.copyOf(1).requireNoNulls(), "--with-library", "http://127.0.0.1:$port/#lib", "--username", "readync", "--password", "pw", "remove", "3")
        steps("http://127.0.0.1:$port")
    }

    /** calibre's Content server as far as Readync uses it, with its Digest sign-in checked. */
    private class StandIn : AutoCloseable {
        private val socket = ServerSocket(0)
        val url = "http://127.0.0.1:${socket.localPort}"
        val asked = CopyOnWriteArrayList<String>()
        private val columns = JSONObject("""{"readpct":{"name":"Read %","datatype":"int"},"pct":{"name":"Pct","datatype":"float","display":{"number_format":"{:.0%}"}},"rstatus":{"name":"Reading status","datatype":"enumeration","display":{"enum_values":["Reading","Finished"]}},
            "date_read":{"name":"Date read","datatype":"datetime"},"started_on":{"name":"Began it","datatype":"datetime"},"minutes":{"name":"M","datatype":"int"},"my_review":{"name":"My review","datatype":"comments"},"highlights":{"name":"Highlights","datatype":"comments"},"made_of":{"name":"Progress from","datatype":"composite"},"tags2":{"name":"Status tags","datatype":"text","is_multiple":true}}""")
        val books = java.util.concurrent.ConcurrentHashMap(mapOf(1 to JSONObject("""{"title":"Moby-Dick","authors":["Melville, Herman"],"identifiers":{"isbn":"9780142437247"}}"""), 2 to JSONObject("""{"title":"Emma: A Novel","authors":["Jane Austen"]}""")))
        private val annots = java.util.concurrent.ConcurrentHashMap<String, JSONObject>(); private val places = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
        private var file = ByteArray(0)
        fun withEpub(b: ByteArray) { file = b; books[3] = JSONObject("""{"title":"Moby-Dick","authors":["Herman Melville"],"formats":["EPUB"]}""") }
        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        init { thread(isDaemon = true) { while (!socket.isClosed) { val c = runCatching { socket.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { c.use(::serve) } } } } }
        override fun close() = socket.close()

        private fun serve(c: java.net.Socket) {
            val i = c.getInputStream()
            fun line(): String { val b = StringBuilder(); while (true) { val x = i.read(); if (x < 0 || x == '\n'.code) break; if (x != '\r'.code) b.append(x.toChar()) }; return b.toString() }
            val (method, path) = line().split(' '); val h = HashMap<String, String>()
            while (true) { val l = line(); if (l.isEmpty()) break; h[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
            val body = String(i.readNBytes(h["content-length"]?.toInt() ?: 0), Charsets.UTF_8)
            val a = Regex("(\\w+)=\"?([^\",]+)\"?").findAll(h["authorization"].orEmpty()).associate { it.groupValues[1] to it.groupValues[2] }
            val ok = a["nonce"] == "n1:x" && a["uri"] == path && a["response"] == md5("${md5("${a["username"]}:calibre:pw")}:n1:x:${a["nc"]}:${a["cnonce"]}:auth:${md5("$method:$path")}")
            val (code, out) = if (!ok) 401 to "" else { asked += "$method $path"; answer(path.substringBefore('?').trim('/').split('/'), a["username"], body) }
            val b = if (ok && path.startsWith("/get/")) file else out.toByteArray()
            c.getOutputStream().run { write(("HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n" + (if (code == 401) "WWW-Authenticate: Digest realm=\"calibre\", nonce=\"n1:x\", algorithm=\"MD5\", qop=\"auth\"\r\n" else "") + "\r\n").toByteArray()); write(b); flush() }
        }
        private fun answer(p: List<String>, user: String?, body: String): Pair<Int, String> = when {
            p[0] == "get" -> 200 to ""
            p[0] == "ajax" -> 200 to """{"library_map":{"lib":"lib"},"default_library":"lib"}"""
            p[2] == "custom_columns" -> 200 to JSONObject().put("result", columns).toString()
            p[2] == "list" -> 200 to JSONObject().put("result", JSONObject().put("book_ids", JSONArray(books.keys.sorted())).put("data", JSONObject().also { d ->
                val fields = JSONArray(body).getJSONArray(0)
                for (i in 0 until fields.length()) { val f = fields.getString(i); val key = f.replace('*', '#'); d.put(key, JSONObject().also { o -> books.forEach { (k, v) -> o.put("$k", v.opt(key) ?: JSONObject.NULL) } }) }
            })).toString()
            p[0] == "book-get-annotations" -> 200 to JSONObject().also { o -> p[2].split('_').forEach { w -> val k = w.replace('-', ':')
                o.put(k, JSONObject().put("last_read_positions", JSONArray(places.filter { it.key.startsWith("$k|") }.values)).put("annotations_map", annots[k] ?: JSONObject())) } }.toString()
            p[0] == "book-update-annotations" -> { val m = annots.getOrPut("${p[2]}:${p[3]}") { JSONObject() }; val n = JSONObject(body)
                n.keys().forEach { t -> val by = mapOf("highlight" to "uuid", "bookmark" to "title")[t] ?: "type"; val all = LinkedHashMap<String, JSONObject>()
                    listOfNotNull(m.optJSONArray(t), n.getJSONArray(t)).forEach { a -> for (i in 0 until a.length()) { val x = a.getJSONObject(i); val was = all[x.getString(by)]; if (was == null || was.getString("timestamp") < x.getString("timestamp")) all[x.getString(by)] = x } }
                    m.put(t, JSONArray(all.values)) }; 200 to "" }
            p[0] == "book-set-last-read-position" -> { val o = JSONObject(body); places["${p[2]}:${p[3]}|${o.getString("device")}"] = o.put("epoch", System.currentTimeMillis() / 1000.0); 200 to "" }
            p[0] == "interface-data" -> 200 to """{"recently_read_by_user":[]}"""
            user != "readync" -> 403 to "The user $user does not have permission to make changes"
            else -> { val id = p[2].toInt(); val b = books[id]; val ch = JSONObject(body).getJSONObject("changes"); if (b != null) ch.keys().forEach { b.put(it, ch.get(it)) }; 200 to JSONObject().put("$id", b ?: JSONObject.NULL).toString() }
        }
    }
}
