package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Against the real KOReader (its Linux desktop build on a virtual screen), only when
 * KOREADER_APPRUN points at its launcher. KOReader opens a book whose settings have two
 * highlights; a test-only patch then fires KOReader's own "Export all notes in all books in
 * history" (XMNote set to 127.0.0.1) and its statistics "Synchronize" (a WebDAV server at
 * Readync). Everything else is KOReader's code.
 */
class KoWifiRealTest {

    @Test fun realKoreaderExportsAndSyncsStatistics() {
        val appRun = System.getenv("KOREADER_APPRUN")
        assumeTrue("KOREADER_APPRUN not set", appRun != null && File(appRun).exists())
        val home = Files.createTempDirectory("kohome").toFile()
        val ko = File(home, ".config/koreader").apply { mkdirs() }
        val books = File(home, "Books").apply { mkdirs() }
        val book = File(books, "Gamma.epub")
        java.util.zip.ZipOutputStream(book.outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("c.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Gamma</dc:title><dc:creator>Real Author</dc:creator><dc:identifier id="i">g</dc:identifier></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/></spine></package>""")
            put("a.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><h1>One</h1><p>Gamma text that is highlighted. And another line.</p></body></html>")
        }
        File(books, "Gamma.sdr").mkdirs()
        File(books, "Gamma.sdr/metadata.epub.lua").writeText("""
            return {
                ["doc_props"] = { ["title"] = "Gamma", ["authors"] = "Real Author" },
                ["percent_finished"] = 0.5,
                ["summary"] = { ["status"] = "complete", ["modified"] = "2026-12-20" },
                ["annotations"] = {
                    [1] = { ["text"] = "Gamma text that is highlighted.", ["note"] = "A real note", ["chapter"] = "One", ["pageno"] = 1,
                            ["datetime"] = "2026-12-20 10:00:00", ["page"] = "/body/DocFragment[1]/body/p/text().0", ["pos0"] = "/body/DocFragment[1]/body/p/text().0", ["pos1"] = "/body/DocFragment[1]/body/p/text().31",
                            ["drawer"] = "lighten", ["color"] = "yellow" },
                    [2] = { ["text"] = "And another line.", ["chapter"] = "One", ["pageno"] = 1,
                            ["datetime"] = "2026-12-21 11:00:00", ["page"] = "/body/DocFragment[1]/body/p/text().32", ["pos0"] = "/body/DocFragment[1]/body/p/text().32", ["pos1"] = "/body/DocFragment[1]/body/p/text().49",
                            ["drawer"] = "underscore", ["color"] = "blue" },
                },
            }
        """.trimIndent())
        val server = """{ ["name"] = "Readync", ["type"] = "webdav", ["address"] = "http://127.0.0.1:${KoWifi.PORT}", ["username"] = "k", ["password"] = "pw", ["url"] = "/koreader" }"""
        File(ko, "settings.reader.lua").writeText("""
            return {
              ["home_dir"] = "${books.absolutePath}",
              ["document_metadata_folder"] = "doc",
              ["exporter"] = { ["xmnote"] = { ["enabled"] = true, ["ip"] = "127.0.0.1" },
                               ["json"] = { ["enabled"] = true, ["upload"] = true, ["upload_server"] = $server } },
              ["statistics"] = { ["is_enabled"] = true, ["sync_server"] = $server },
            }
        """.trimIndent())
        File(ko, "history.lua").writeText("return {\n [1] = { [\"file\"] = \"${book.absolutePath}\", [\"time\"] = 1797800000 },\n}\n")
        File(ko, "patches").mkdirs()
        File(ko, "patches/2-readync-test.lua").writeText("""
            local UIManager = require("ui/uimanager")
            local Event = require("ui/event")
            UIManager:scheduleIn(6, function() UIManager:broadcastEvent(Event:new("ExportAllNotes")) end)
            UIManager:scheduleIn(12, function() UIManager:broadcastEvent(Event:new("SyncBookStats", true)) end)
        """.trimIndent())

        val dav = Files.createTempDirectory("dav").toFile()
        val got = ArrayList<KoWifi.Book>()
        val files = ArrayList<String>()
        val bothIn = CountDownLatch(2)
        val srv = KoWifi.Server(dav, "pw", { got += it; bothIn.countDown() }, { p, _ -> files += p; if (p.endsWith("statistics.sqlite3")) bothIn.countDown() },
            bind = java.net.InetAddress.getLoopbackAddress())
        srv.start()
        val log = File(home, "ko.log")
        val p = ProcessBuilder("xvfb-run", "-a", "-s", "-screen 0 600x800x24", appRun, book.absolutePath)
            .redirectErrorStream(true).redirectOutput(log)
            .apply { environment()["HOME"] = home.absolutePath; environment().remove("XDG_CONFIG_HOME"); environment()["SDL_AUDIODRIVER"] = "dummy" }
            .start()
        try {
            val ok = bothIn.await(120, TimeUnit.SECONDS)
            assertTrue("KOReader didn't send both (books ${got.size}, files $files); its log:\n" + log.readText().takeLast(6000), ok)
            val b = got.single()
            assertEquals("Gamma", b.title)
            assertEquals("Real Author", b.author)
            assertEquals(3, b.status)
            val f = KoSidecar.parse("wifi:gamma", b.sidecar)!!
            assertEquals(listOf("Gamma text that is highlighted.", "And another line."), f.annotations.map { it.text })
            assertEquals("A real note", f.annotations[0].note)
            assertEquals("One", f.annotations[0].chapter)
            // KOReader's Json export (written by KOReader to its clipboard folder): uploaded to the WebDAV as its
            // Cloud storage "Upload file" does (KOReader's newer builds upload it by themselves after the export).
            val written = File(ko, "clipboard").listFiles { f -> f.name.endsWith(".json") }!!.single()
            if (files.none { it.endsWith(".json") }) {
                val bytes = written.readBytes()
                val auth = java.util.Base64.getEncoder().encodeToString("k:pw".toByteArray())
                java.net.Socket("127.0.0.1", KoWifi.PORT).use { so ->
                    so.getOutputStream().write("PUT /koreader/${java.net.URLEncoder.encode(written.name, "UTF-8").replace("+", "%20")} HTTP/1.1\r\nAuthorization: Basic $auth\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    so.getOutputStream().write(bytes); so.getOutputStream().flush(); so.shutdownOutput(); so.getInputStream().readBytes()
                }
            }
            val json = File(dav, files.first { it.endsWith(".json") })
            val docs = KoWifi.exportDocs(json.readText())
            assertEquals(1, docs.size)
            val both = KoSidecar.parse("wifi:gamma", KoWifi.combined(b.raw, docs[0]))!!
            assertEquals(2, both.annotations.size)
            assertEquals(listOf("lighten", "underscore"), both.annotations.map { it.drawer })
            assertEquals(listOf("yellow", "blue"), both.annotations.map { it.color })
            assertTrue(both.annotations[0].key, both.annotations[0].key.startsWith("/body/DocFragment[1]"))
            assertTrue(files.toString(), files.any { it.endsWith("statistics.sqlite3") })
            val db = File(dav, files.first { it.endsWith("statistics.sqlite3") })
            assertTrue("a SQLite file", KoStats.isDatabase(db.readBytes()))
        } finally {
            srv.stop()
            p.destroy(); if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
            runCatching { ProcessBuilder("pkill", "-f", "reader.lua").start().waitFor(5, TimeUnit.SECONDS) }
            runCatching { ProcessBuilder("pkill", "-f", "Xvfb").start().waitFor(5, TimeUnit.SECONDS) }
            File("/tmp/kowifi-last.log").writeText(log.readText())
        }
    }
}
