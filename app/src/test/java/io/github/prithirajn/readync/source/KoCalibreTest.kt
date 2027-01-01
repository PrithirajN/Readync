package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Readync as "Calibre" for KOReader's own wireless connection: a stand-in for KOReader's
 * calibre.koplugin (src/test/resources/fake_koreader.py) finds it by its UDP hello, connects, and
 * serves files from an inbox set to the reader's whole storage. Each of KOReader's three places
 * for book settings, a book outside the inbox, and the password.
 */
class KoCalibreTest {

    private fun sidecar(title: String, pct: Double, rating: Int, note: String) = """
        return {
            ["doc_props"] = { ["title"] = "$title", ["authors"] = "An Author" },
            ["partial_md5_checksum"] = "0123456789abcdef0123456789abcdef",
            ["percent_finished"] = $pct,
            ["summary"] = { ["rating"] = $rating, ["note"] = "$note", ["status"] = "reading" },
            ["annotations"] = { [1] = { ["text"] = "A passage worth keeping from $title.", ["pageno"] = 12, ["pos0"] = "/body/DocFragment[2]/body/p[3]/text().0", ["pos1"] = "/body/DocFragment[2]/body/p[3]/text().40", ["drawer"] = "lighten", ["datetime"] = "2026-12-19 10:00:00", ["chapter"] = "One" } },
        }
    """.trimIndent()

    private fun epubBytes(seed: String) = ByteArray(300_000) { i -> ((i * 31 + seed.hashCode()) and 0xff).toByte() }

    /** A reader's storage: KOReader's folder, its settings (inbox = the storage) and history, books in [mode]. */
    private fun storage(mode: String): File {
        val root = Files.createTempDirectory("kostore").toFile()
        val inbox = root.absolutePath
        val ko = File(root, ".adds/koreader").apply { mkdirs() } // a Kobo's layout
        File(ko, "settings.reader.lua").writeText("return {\n [\"inbox_dir\"] = \"$inbox\",\n [\"document_metadata_folder\"] = \"$mode\",\n}\n")
        val books = File(root, "Books").apply { mkdirs() }
        val a = File(books, "Alpha.epub").apply { writeBytes(epubBytes("a")) }
        File(books, "Beta.epub").writeBytes(epubBytes("b"))
        File(ko, "history.lua").writeText("""
            return {
                [1] = { ["file"] = "${a.absolutePath}", ["time"] = 1797700000 },
                [2] = { ["file"] = "$inbox/Books/Beta.epub", ["time"] = 1797600000 },
                [3] = { ["file"] = "/mnt/sd/Elsewhere.epub", ["time"] = 1797500000 },
            }
        """.trimIndent())
        for ((name, pct) in listOf("Alpha" to 0.42, "Beta" to 0.9)) {
            val text = sidecar(name, pct, 4, "Loved $name")
            val dir = when (mode) {
                "dir" -> File(ko, "docsettings$inbox/Books/$name.sdr")
                "hash" -> {
                    val b = File(books, "$name.epub").readBytes()
                    val id = EpubText.partialMd5(b.size.toLong()) { o, n -> if (o >= b.size) null else b.copyOfRange(o.toInt(), minOf(b.size, (o + n).toInt())) }
                    File(ko, "hashdocsettings/${id.take(2)}/$id.sdr")
                }
                else -> File(books, "$name.sdr")
            }
            dir.mkdirs()
            File(dir, "metadata.epub.lua").writeText(text)
        }
        return root
    }

    private fun receive(root: File, readerPassword: String, ours: String?): Pair<KoCalibre.Received?, String> {
        var got: KoCalibre.Received? = null
        var err: Throwable? = null
        val done = CountDownLatch(1)
        val l = KoCalibre.Listener("Readync test", { c ->
            try {
                c.handshake(ours)
                got = KoCalibre.collect(c)
                c.finish()
            } catch (e: Throwable) { err = e } finally { done.countDown() }
        }, port = 0)
        l.start()
        try {
            val script = File(javaClass.classLoader!!.getResource("fake_koreader.py").toURI())
            // The stand-in for KOReader is a Python script: skipped, not failed, on a computer without Python.
            org.junit.Assume.assumeTrue("python3 isn't on this computer", runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
            val p = ProcessBuilder("python3", script.absolutePath, root.absolutePath, readerPassword, "127.0.0.1").redirectErrorStream(true).start()
            assertTrue("KOReader stand-in didn't finish", p.waitFor(60, TimeUnit.SECONDS))
            val out = p.inputStream.bufferedReader().readText().trim()
            done.await(10, TimeUnit.SECONDS)
            err?.let { if (it !is KoCalibre.PasswordException) throw it }
            return got to out
        } finally { l.stop() }
    }

    private fun check(mode: String) {
        val root = storage(mode)
        val (r, out) = receive(root, "", null)
        assertTrue(out, out.startsWith("EJECTED Readync test"))
        r!!
        assertEquals(".adds/koreader", r.koDir)
        assertEquals(mode, r.mode)
        assertEquals("KOReader (Kobo Clara)", r.deviceName)
        assertEquals(1, r.outside)
        assertEquals(2, r.items.size)
        val files = r.items.map { KoSidecar.parse(it.key, it.text)!! }
        val alpha = files.first { it.title == "Alpha" }
        assertEquals(4.0, alpha.rating!!, 0.0)
        assertEquals("Loved Alpha", alpha.review)
        assertEquals(1, alpha.annotations.size)
        // Where KOReader is, with when it last had the book open.
        val item = r.items.first { it.text.contains("Alpha") }
        assertEquals(1797700000L, item.time)
        val pos = KoSidecar.position(item.key, item.text, item.time * 1000)
        assertNotNull(pos)
        assertEquals(0.42, pos!!.percentage, 0.0001)
    }

    @Test fun nextToTheBook() = check("doc")
    @Test fun inDocsettings() = check("dir")
    @Test fun inHashdocsettings() = check("hash")

    @Test fun passwordChecked() {
        val root = storage("doc")
        val (ok, out1) = receive(root, "secret", "secret")
        assertTrue(out1, out1.startsWith("EJECTED"))
        assertEquals(2, ok!!.items.size)
        val (bad, out2) = receive(root, "wrong", "secret")
        assertNull(bad)
        assertTrue(out2, out2.contains("INVALID_PASSWORD"))
    }

    @Test fun inboxNotTheWholeStorage() {
        // Inbox a sub-folder: KOReader's own folder isn't reachable, so only books Calibre sent would be.
        val root = storage("doc")
        val (r, out) = receive(File(root, "Books"), "", null)
        assertTrue(out, out.startsWith("EJECTED"))
        assertNull(r!!.koDir)
        assertEquals(0, r.items.size)
    }

    @Test fun relativePaths() {
        assertEquals("Books/A.epub", KoCalibre.relative("/mnt/us/Books/A.epub", "/mnt/us"))
        assertEquals("Books/A.epub", KoCalibre.relative("/mnt/us/Books/A.epub", "/mnt/us/"))
        assertNull(KoCalibre.relative("/mnt/sd/A.epub", "/mnt/us"))
        assertNull(KoCalibre.relative("/mnt/us/../etc/x", "/mnt/us"))
        assertNull(KoCalibre.relative("/mnt/us/A.epub", null))
    }
}
