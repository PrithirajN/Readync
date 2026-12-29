package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.Clipping
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The bookshelf in a vault that's a map here. The files are also put in build/obsidian, to be looked at. */
class ObsidianShelfTest {
    private val files = LinkedHashMap<String, ByteArray>()
    private val wrote = ArrayList<String>()
    private val vault = object : NoteFolder {
        override fun names(sub: String?) = files.keys.filter { if (sub == null) '/' !in it else it.startsWith("$sub/") }.map { it.substringAfterLast('/') }.toSet()
        override fun read(name: String) = files[name]?.let { String(it) }
        override fun write(name: String, bytes: ByteArray, sub: String?): Boolean { val at = (sub?.let { "$it/" } ?: "") + name; files[at] = bytes; wrote += at; return true }
    }
    private val file = File.createTempFile("vault", ".json").also { it.delete() }
    private val store = Store(file, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
    private val now = System.currentTimeMillis() / 1000
    private fun text(n: String) = String(files.getValue(n))
    private fun push() { wrote.clear(); ObsidianShelf.push(store) { emptyList() } }
    private fun change(id: String, f: (Book) -> Book) = store.update { it.copy(books = it.books + (id to f(it.books.getValue(id)))) }

    @Before fun up() {
        Exports.openVault = { vault }; NotionShelf.painter = { it.stamp.toByteArray() }; ObsidianShelf.longestMs = 75_000
        store.update { s -> s.copy(obsidianFolder = "tree", pagesByDay = mapOf(java.time.LocalDate.now().toString() to 42), readingDays = mapOf("b" to mapOf(java.time.LocalDate.now().toString() to io.github.prithirajn.readync.data.ReadDay(pages = 42, source = "x"))), books = listOf(
            Book("a", title = "Jane Eyre: a \"novel\" | one", author = "Charlotte Brontë", percentage = .4, status = ReadStatus.READING, timestamp = now, coverUrl = "https://covers.example/a (1).jpg", pageCount = 532),
            Book("b", title = "Emma", author = "Jane Austen", percentage = 1.0, status = ReadStatus.FINISHED, timestamp = now, finishedAt = now, rating = 4.5, pageCount = 474),
            Book("c", title = "Emma", author = "Someone Else", percentage = 0.0, status = ReadStatus.TO_READ, timestamp = now),
        ).associateBy { it.document }, paperClips = listOf(Clipping("h1", "a", "I am no bird", null, null, now - 50, color = "blue"))) }
    }
    @After fun down() { Exports.openVault = null; NotionShelf.painter = null; file.delete() }

    @Test fun withoutTheShelfOnlyMarkedBooks() {
        push()
        assertEquals(1, files.size); assertTrue(files.keys.first().startsWith("Jane Eyre")); assertFalse("readync_id" in text(files.keys.first()))
        push(); assertEquals(emptyList<String>(), wrote)
    }

    @Test fun everyBookAndThePage() {
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push()
        assertEquals(setOf("Emma.md", "Emma (Someone Else).md"), files.keys.filter { it.startsWith("Emma") }.toSet())
        val emma = text("Emma.md")
        for (l in listOf("status: \"Finished\"", "stars: \"★★★★½\"", "pages: 474", "reviewed: true", "finished: ${java.time.LocalDate.now()}", "cover: \"[[cover-", "![[cover-", "tags: [readync, books]", "up_next: false", "owned: false", "### Reading history", "### Reading log")) assertTrue("$l in $emma", l in emma)
        assertFalse("### Highlights" in emma)
        val jane = text(files.keys.first { it.startsWith("Jane") }); assertTrue(jane, "<https://covers.example/a (1).jpg>" in jane && "> [!info] Blue\n> I am no bird" in jane)
        // Every picture and shelf the page shows is there, and every shelf is on it.
        val p = text(ObsidianShelf.PAGE)
        val shown = Regex("!\\[\\[([^\\]|]+)").findAll(p).map { it.groupValues[1] }.toSet()
        for (x in shown) assertTrue(x, if (x.endsWith(".base")) text(x) == ObsidianShelf.base(ObsidianShelf.bases.getValue(x)) else "${ObsidianShelf.PICTURES}/$x" in files)
        assertTrue(shown.containsAll(ObsidianShelf.bases.keys)); assertTrue(ShelfData.pictures(store.snapshot, emptyList(), NotionArt.Theme.PRINT).keys.all { "readync-$it.png" in shown })
        for (l in listOf("**42 pages today**", "\n\n<span id=\"readync-updated\"></span>\n\n*Kept up to date by Readync", "\\|Emma]] |", "📗 One down", "> [!info] Blue", "· Finished: 1".drop(2))) assertTrue("$l in $p", l in p)
        File("build/obsidian/${ObsidianShelf.PICTURES}").mkdirs(); files.forEach { (n, b) -> File("build/obsidian/$n").writeBytes(b) }
        push(); assertEquals(emptyList<String>(), wrote)
        // Another look: the pictures, and nothing about the books.
        ObsidianShelf.choose(store, NotionArt.Theme.GARDEN); push(); assertTrue(wrote.toString(), wrote.all { it.startsWith(ObsidianShelf.PICTURES) || it == ObsidianShelf.PAGE } && wrote.size > 10)
    }

    @Test fun oldMarkersGiveWayAndTablesStandAlone() {
        push(); val jane = files.keys.first { it.startsWith("Jane") }; assertTrue(Exports.START in text(jane))
        files[jane] = (text(jane) + "\nMine below\n").toByteArray()
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push()
        assertTrue(text(jane), Exports.FROM in text(jane) && Exports.START !in text(jane) && text(jane).trimEnd().endsWith("Mine below") && Regex("## Jane").findAll(text(jane)).count() == 1)
        val p = text(ObsidianShelf.PAGE); assertFalse(p, "<!--" in p)
        // Every table has an empty line above it, or Obsidian shows it as words.
        for (n in files.keys.filter { it.endsWith(".md") }) { val l = text(n).lines(); for (i in l.indices) if (l[i].startsWith("|") && !l[i - 1].startsWith("|")) assertEquals(n, "", l[i - 1]) }
        // A page from the version before.
        files[ObsidianShelf.PAGE] = p.replace("<span id=\"readync-goals\"></span>\n\n", "<!-- readync:goals:start -->\n").replace("\n\n<span id=\"readync-goals-end\"></span>", "\n<!-- readync:goals:end -->").toByteArray()
        push(); assertEquals(p.substringBefore("*Kept up"), text(ObsidianShelf.PAGE).substringBefore("*Kept up"))
    }

    @Test fun whatIsYoursStays() {
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push()
        files["Emma.md"] = text("Emma.md").replace("tags: [readync, books]", "tags:\n  - readync\n  - books\n  - classics\nmood: sunny\nwith:\n  - \"[[Ada]]\"").replace("up_next: false", "up_next: true").plus("\nMy own thoughts --- here\n").toByteArray()
        files[ObsidianShelf.PAGE] = ("# Hello\n\n" + text(ObsidianShelf.PAGE).replace("![[readync-poster.png]]\n\n", "")).toByteArray()
        val b = ObsidianShelf.bases.keys.first(); files[b] = (text(b) + "# mine\n").toByteArray()
        files.remove("${ObsidianShelf.PICTURES}/readync-poster.png"); files.remove("Emma (Someone Else).md")
        change("b") { it.copy(rating = 3.0) }; change("c") { it.copy(pageCount = 99) }
        push()
        val e = text("Emma.md")
        assertTrue(e, "tags: [readync, books, classics]" in e && "\nmood: sunny\nwith:\n  - \"[[Ada]]\"\n" in e && "up_next: true" in e && "up_next: false" !in e && e.trimEnd().endsWith("My own thoughts --- here") && "stars: \"★★★\"" in e)
        assertEquals(1, Regex("(?m)^tags:").findAll(e).count()); assertEquals(1, Regex(Exports.FROM).findAll(e).count())
        assertTrue(text(ObsidianShelf.PAGE).startsWith("# Hello")); assertFalse("readync-poster" in text(ObsidianShelf.PAGE)); assertFalse(files.keys.any { it.endsWith("readync-poster.png") })
        assertTrue(text(b).endsWith("# mine\n")); assertFalse("Emma (Someone Else).md" in files)
        // The page deleted: not made again until a look is picked again. A renamed note is found by its id.
        files.remove(ObsidianShelf.PAGE); files["Emma, by Austen.md"] = files.remove("Emma.md")!!; change("b") { it.copy(rating = 5.0) }; push()
        assertFalse(ObsidianShelf.PAGE in files); assertFalse("Emma.md" in files); assertTrue("★★★★★" in text("Emma, by Austen.md"))
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push(); assertTrue(ObsidianShelf.PAGE in files)
        change("b") { it.copy(title = "Emma Woodhouse") }; push(); assertEquals(1, files.keys.count { it.startsWith("Emma") })
    }

    @Test fun aRenamedPageIsStillThePage() {
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push()
        files["My library.md"] = files.remove(ObsidianShelf.PAGE)!!; change("b") { it.copy(rating = 3.0) }; change("a") { it.copy(status = ReadStatus.FINISHED, finishedAt = now) }; push()
        assertFalse(ObsidianShelf.PAGE in files); assertTrue(wrote.toString(), "My library.md" in wrote); assertTrue("Finished: 2" in text("My library.md"))
        // Another look goes on it too, and doesn't make a second page.
        ObsidianShelf.choose(store, NotionArt.Theme.GARDEN); push(); assertFalse(ObsidianShelf.PAGE in files); assertEquals(1, files.values.count { "readync-stats\"" in String(it) })
        // Deleted: gone until a look is picked.
        files.remove("My library.md"); push(); push(); assertFalse(files.keys.any { it == ObsidianShelf.PAGE || it == "My library.md" })
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push(); assertTrue(ObsidianShelf.PAGE in files)
    }

    @Test fun aNoteOfYoursIsAddedTo() {
        files["Emma.md"] = "---\naliases: [Em]\n---\nMine first.\n".toByteArray(); files[ObsidianShelf.PAGE] = "My list\n".toByteArray()
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); push()
        assertTrue(text("Emma.md"), "aliases: [Em]" in text("Emma.md") && "Mine first.\n\n${Exports.FROM}" in text("Emma.md"))
        assertTrue(text(ObsidianShelf.PAGE).startsWith("My list\n\n![[readync-banner.png]]")); push(); assertEquals(emptyList<String>(), wrote)
    }

    @Test fun aBigLibraryTakesTurnsAndOffLeavesIt() {
        ObsidianShelf.choose(store, NotionArt.Theme.PRINT); ObsidianShelf.longestMs = -1; push()
        assertEquals(0 to 3, ObsidianShelf.progress(store.snapshot)); assertTrue(ObsidianShelf.PAGE in files)
        ObsidianShelf.longestMs = 75_000; push(); assertEquals(3 to 3, ObsidianShelf.progress(store.snapshot))
        ObsidianShelf.stop(store); change("b") { it.copy(rating = 1.0) }; push(); assertEquals(1, wrote.size); assertTrue(wrote.single().startsWith("Jane"))
        assertTrue("Emma.md" in files); store.update { ObsidianShelf.moved(it) }; assertEquals(0, ObsidianShelf.notes(store.snapshot))
    }
}
