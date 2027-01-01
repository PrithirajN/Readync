package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Account
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Secrets
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.EpubText
import io.github.prithirajn.readync.trackers.md5Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A book read through BookOrbit's KOReader plugin, tied to its place on a KOSync server by BookOrbit's own file. */
class KosyncBookOrbitTest {
    private val epub = ByteArray(20_000) { (it * 7).toByte() }
    private val binary = EpubText.partialMd5(epub.size.toLong()) { o, n -> epub.copyOfRange(o.toInt(), o.toInt() + n) }

    private var opened = 0.0

    private fun run(known: Set<String>, check: (Store, MutableList<String>, () -> Unit) -> Unit) {
        val asked = CopyOnWriteArrayList<String>(); val file = File.createTempFile("kosync", ".json").also { it.delete() }
        val web = ServerSocket(0)
        thread(isDaemon = true) { while (!web.isClosed) { val c = runCatching { web.accept() }.getOrNull() ?: break; runCatching { c.use { x ->
            val lines = x.getInputStream().bufferedReader(); val p = lines.readLine().split(' ')[1]; while (lines.readLine().isNotEmpty()) Unit; asked += p
            val (code, out) = when {
                p.startsWith("/syncs/progress/") -> { val id = p.substringAfterLast('/'); if (id in known) 200 to """{"document":"$id","percentage":0.31,"progress":"/body/DocFragment[4]","device":"KOReader","timestamp":${System.currentTimeMillis() / 1000}}""".toByteArray() else 200 to "{}".toByteArray() }
                p == "/api/v1/books/1284" -> 200 to """{"id":1284,"title":"The Unrequited Love Department","authors":[{"id":3,"name":"Kristina Forest"}],"files":[{"id":77,"format":"epub","role":"primary","filename":"Series/Odd_Name (v2).epub","sizeBytes":${epub.size}}]}""".toByteArray()
                p == "/api/v1/books/files/77/serve" -> 200 to epub
                p == "/api/v1/koreader/file-naming-pattern" -> 200 to """{"pattern":"{authors:sort} -- {title}"}""".toByteArray()
                p == "/api/v1/koreader/devices" -> 200 to """[{"device":"Kobo","deviceId":"k","fileNamingPattern":null}]""".toByteArray()
                p.startsWith("/api/v1/reading-progress") -> 200 to """{"items":[{"percentage":$opened,"updatedAt":"${java.time.Instant.now().minusSeconds(60)}"}]}""".toByteArray()
                else -> 404 to "{}".toByteArray()
            }
            x.getOutputStream().run { write("HTTP/1.1 $code X\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
        } } } }
        try {
            val url = "http://127.0.0.1:${web.localPort}"
            val store = Store(file, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
            store.update { it.copy(kosync = Account(url, "me", "key"), books = mapOf("bookorbit:1284" to Book("bookorbit:1284", "The Unrequited Love Department", "Kristina Forest", 0.19, ReadStatus.READING, 100, origin = "bookorbit"))) }
            store.updateService("bookorbit") { it.copy(linked = true, enabled = true, credential = """{"server":"$url","key":"bok_x"}""") }
            check(store, asked) { SyncEngine(store).findOnKosync(emptyList()) }
        } finally { web.close(); file.delete() }
    }

    @Test fun byTheFilesOwnName() = run(setOf(md5Hex("Odd_Name (v2).epub"))) { store, _, find ->
        assertTrue(KosyncFind.newOne(store.snapshot)); find()
        assertEquals(listOf(md5Hex("Odd_Name (v2).epub")), store.snapshot.kosyncIds["bookorbit:1284"]); assertFalse(KosyncFind.newOne(store.snapshot))
    }

    @Test fun byTheFileItself() = run(setOf(binary)) { store, _, find -> find(); assertEquals(listOf(binary), store.snapshot.kosyncIds["bookorbit:1284"]) }

    @Test fun notThereYetIsAskedAgainTheNextDayWithoutFetchingTheFileTwice() {
        val known = HashSet<String>()
        run(known) { store, asked, find ->
            find(); assertEquals(null, store.snapshot.kosyncIds["bookorbit:1284"])
            val b = store.snapshot.books.getValue("bookorbit:1284"); val now = System.currentTimeMillis() / 1000
            assertFalse(KosyncFind.due(store.snapshot, b, now)); assertTrue(KosyncFind.due(store.snapshot, b, now + 86_400))
            // A day later, and KOReader has sent it by now.
            store.update { it.copy(extras = it.extras + ("kosync.tried4.bookorbit:1284" to "${now - 86_400}")) }; known += binary; asked.clear(); find()
            assertEquals(listOf(binary), store.snapshot.kosyncIds["bookorbit:1284"]); assertTrue(asked.none { "serve" in it })
        }
    }

    @Test fun byTheNameYouGiveYourReadersFiles() = run(setOf(md5Hex("Forest, Kristina -- The Unrequited Love Department.epub"))) { store, _, find ->
        find(); assertEquals(1, store.snapshot.kosyncIds["bookorbit:1284"]!!.size)
    }

    /** "Find my books" looks again for one looked for a moment ago: it was sent to KOSync since. */
    @Test fun askedByHandLooksAgainRightAway() {
        val known = HashSet<String>()
        run(known) { store, _, find ->
            find(); known += md5Hex("Kristina Forest - The Unrequited Love Department.epub"); find()
            assertEquals(null, store.snapshot.kosyncIds["bookorbit:1284"])
            SyncEngine(store).findOnKosync(emptyList(), again = true); assertEquals(1, store.snapshot.kosyncIds["bookorbit:1284"]!!.size)
        }
    }

    /** On the Want to read list here, opened in BookOrbit: it's being read, even at 0%. */
    @Test fun aWantToReadBookOpenedInBookOrbitIsBeingRead() = run(emptySet()) { store, _, _ ->
        val now = System.currentTimeMillis() / 1000
        val b = Book("manual-1", "Lessons in Romance", "Dylan Aubrey", 0.0, ReadStatus.TO_READ, now - 7200, origin = ManualBooks.ORIGIN)
        fun link(held: Boolean) = store.update { it.copy(kosync = null, books = mapOf(b.document to b.copy(held = held)), primaries = emptyMap(), links = mapOf(Link.key("bookorbit", b.document) to Link("bookorbit", b.document, "1284", title = b.title, confirmed = true))) }
        link(false); SyncEngine(store).pullPositions()
        store.snapshot.books.getValue(b.document).let { assertEquals(ReadStatus.READING, it.status); assertTrue(it.startedAt!! > now - 200); assertEquals(0.0, it.percentage, 0.0) }
        opened = 12.0; link(false); SyncEngine(store).pullPositions()
        store.snapshot.books.getValue(b.document).let { assertEquals(ReadStatus.READING, it.status); assertEquals(0.12, it.percentage, 1e-6) }
    }
}
