package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sticker packs: names that work here and on the reader, telling pictures apart, and zips. */
class StickerPacksTest {
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)

    @Test fun packNamesAreSafe() {
        assertEquals("my-reactions", StickerPacks.safePack("My_Reactions"))
        assertEquals("cafe-pack", StickerPacks.safePack("Café pack.zip".removeSuffix(".zip")))
        assertEquals("pack", StickerPacks.safePack("___"))
        assertEquals("laughing", StickerPacks.safeName("folder/Laughing.PNG"))
    }

    @Test fun tellsPicturesApart() {
        assertEquals("png", StickerPacks.kind(png))
        assertEquals("jpg", StickerPacks.kind(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals("webp", StickerPacks.kind("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        assertNull(StickerPacks.kind("<svg></svg>".toByteArray()))
    }

    @Test fun readsTheZipsPictures() {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            for (n in listOf("pack/a.png", "pack/notes.txt", "__MACOSX/pack/._a.png", "pack/.hidden.png", "b.webp")) {
                z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(png); z.closeEntry()
            }
        }
        val pics = StickerPacks.fromZip(out.toByteArray().inputStream())
        assertEquals(listOf("pack/a.png", "b.webp"), pics.map { it.first })
    }

    /** A WhatsApp .wastickers pack: its title from title.txt, only its WebP stickers (not the tray icon). */
    @Test fun readsAWhatsAppPack() {
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1) + ByteArray(20)
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("title.txt")); z.write("Cozy Cats\n".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("author.txt")); z.write("Someone".toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("tray.png")); z.write(png); z.closeEntry()
            for (n in listOf("1.webp", "2.webp")) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(webp); z.closeEntry() }
        }
        val (title, pics) = StickerPacks.fromPackZip(out.toByteArray().inputStream())
        assertEquals("Cozy Cats", title)
        assertEquals(listOf("1.webp", "2.webp"), pics.map { it.first })
    }

    @Test fun keepsAndRemovesAPack() {
        val dir = java.nio.file.Files.createTempDirectory("st").toFile()
        val old = KoStickers.dir
        KoStickers.dir = dir
        try {
            assertEquals(true, StickerPacks.add("Mine", "Smile.png", png))
            assertEquals(false, StickerPacks.add("Mine", "x.txt", "hello".toByteArray()))
            assertEquals(listOf("mine" to 1), StickerPacks.packs())
            assertEquals("smile.png", StickerPacks.files("mine").single().first)
            StickerPacks.remove("mine")
            assertEquals(emptyList<Pair<String, Int>>(), StickerPacks.packs())
        } finally {
            KoStickers.dir = old
            dir.deleteRecursively()
        }
    }
}
