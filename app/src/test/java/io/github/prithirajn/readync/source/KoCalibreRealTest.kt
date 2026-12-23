package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Against the real KOReader (its Linux desktop build, on a virtual screen): run only when
 * KOREADER_APPRUN points at its AppRun. A test-only KOReader patch sets nothing but starts
 * "Calibre wireless connect" a few seconds after KOReader opens; everything else is KOReader's own
 * code: finding Readync by broadcast (or the address given), the handshake, serving files.
 * KOReader's folder is ~/.config/koreader; the inbox is ~/.config, so it's "koreader/…" inside it.
 */
class KoCalibreRealTest {

    private fun run(mode: String, password: String?, byAddress: Boolean): KoCalibre.Received? {
        val appRun = System.getenv("KOREADER_APPRUN")
        assumeTrue("KOREADER_APPRUN not set", appRun != null && File(appRun).exists())
        val home = Files.createTempDirectory("kohome").toFile()
        val config = File(home, ".config").apply { mkdirs() }
        val ko = File(config, "koreader").apply { mkdirs() }
        val books = File(config, "Books").apply { mkdirs() }
        val book = File(books, "Gamma.epub")
        // A real (tiny) EPUB, so KOReader keeps it in its history.
        java.util.zip.ZipOutputStream(book.outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("c.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Gamma</dc:title><dc:identifier id="i">g</dc:identifier></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/></spine></package>""")
            put("a.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><p>Gamma text.</p></body></html>")
        }
        val sidecar = """
            return {
                ["doc_props"] = { ["title"] = "Gamma", ["authors"] = "Real Author" },
                ["percent_finished"] = 0.37,
                ["summary"] = { ["rating"] = 5, ["note"] = "Real KOReader review", ["status"] = "reading" },
            }
        """.trimIndent()
        val sdr = when (mode) {
            "dir" -> File(ko, "docsettings${books.absolutePath}/Gamma.sdr")
            else -> File(books, "Gamma.sdr")
        }
        sdr.mkdirs()
        File(sdr, "metadata.epub.lua").writeText(sidecar)
        val port = 19090
        File(ko, "settings.reader.lua").writeText(buildString {
            append("return {\n")
            append("  [\"inbox_dir\"] = \"${config.absolutePath}\",\n")
            append("  [\"document_metadata_folder\"] = \"$mode\",\n")
            append("  [\"home_dir\"] = \"${books.absolutePath}\",\n")
            if (password != null) append("  [\"calibre_wireless_password\"] = \"$password\",\n")
            if (byAddress) append("  [\"calibre_wireless_url\"] = { [\"address\"] = \"127.0.0.1\", [\"port\"] = $port },\n")
            append("}\n")
        })
        File(ko, "history.lua").writeText("return {\n [1] = { [\"file\"] = \"${book.absolutePath}\", [\"time\"] = 1797800000 },\n}\n")
        File(ko, "patches").mkdirs()
        File(ko, "patches/2-readync-test.lua").writeText("""
            local UIManager = require("ui/uimanager")
            local Event = require("ui/event")
            UIManager:scheduleIn(4, function() UIManager:broadcastEvent(Event:new("StartWirelessConnection")) end)
        """.trimIndent())

        var got: KoCalibre.Received? = null
        var err: Throwable? = null
        val done = CountDownLatch(1)
        val l = KoCalibre.Listener("Readync real test", { c ->
            try { c.handshake(password); got = KoCalibre.collect(c); c.finish() } catch (e: Throwable) { err = e } finally { done.countDown() }
        }, port = port)
        l.start()
        val log = File(home, "ko.log")
        val p = ProcessBuilder("xvfb-run", "-a", "-s", "-screen 0 600x800x24", appRun)
            .redirectErrorStream(true).redirectOutput(log)
            .apply { environment()["HOME"] = home.absolutePath; environment().remove("XDG_CONFIG_HOME"); environment()["SDL_AUDIODRIVER"] = "dummy" }
            .start()
        try {
            val ok = done.await(90, TimeUnit.SECONDS)
            assertTrue("KOReader didn't connect; its log:\n" + log.readText().takeLast(4000), ok)
            err?.let { throw it }
            return got
        } finally {
            l.stop()
            p.destroy(); if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
            runCatching { ProcessBuilder("pkill", "-f", "reader.lua").start().waitFor(5, TimeUnit.SECONDS) }
            runCatching { ProcessBuilder("pkill", "-f", "Xvfb").start().waitFor(5, TimeUnit.SECONDS) }
        }
    }

    private fun checkGamma(r: KoCalibre.Received?, mode: String) {
        assertNotNull(r)
        r!!
        assertEquals("koreader", r.koDir)
        assertEquals(mode, r.mode)
        assertEquals(1, r.items.size)
        val f = KoSidecar.parse(r.items[0].key, r.items[0].text)!!
        assertEquals("Gamma", f.title)
        assertEquals(5.0, f.rating!!, 0.0)
        assertEquals("Real KOReader review", f.review)
        assertTrue(r.deviceName, r.deviceName.startsWith("KOReader"))
    }

    @Test fun realKoreaderByBroadcast() = checkGamma(run("doc", null, byAddress = false), "doc")
    @Test fun realKoreaderDocsettingsWithPassword() = checkGamma(run("dir", "pw123", byAddress = true), "dir")
}
