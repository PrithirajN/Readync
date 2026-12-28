package io.github.prithirajn.readync.source

// Patterns used inside functions, built once (not on every call).
private val RX_PACK_UNSAFE = Regex("[^a-z0-9.-]+")
private val RX_PIC = Regex("""\.(png|webp|jpe?g)$""", RegexOption.IGNORE_CASE)

/**
 * Sticker packs kept here, beside the ones KOnnotation has on the reader ([KoStickers]): packs
 * copied from the reader, packs you add (a zip or a folder of pictures, or your own photos), and
 * free packs with an open licence, fetched when you ask for them. A pack can go to the reader too,
 * into koreader/konnotation/figurinhas/<pack>/, where KOnnotation finds it.
 */
object StickerPacks {
    /** Most pictures one pack takes, and the biggest picture. */
    const val MAX_PICTURES = 300
    const val MAX_BYTES = 2_000_000

    /** A pack name as KOnnotation and the kept files can both use it (no "_", which splits pack from name here). */
    fun safePack(name: String): String =
        KoStickers.norm(name).replace(RX_PACK_UNSAFE, "-").trim('-', '.').take(40).ifEmpty { "pack" }

    fun safeName(name: String): String = safePack(name.substringAfterLast('/').replace(RX_PIC, ""))

    fun isPicture(name: String) = RX_PIC.containsMatchIn(name) && !name.substringAfterLast('/').startsWith(".")

    /** The picture's kind from its first bytes ("png", "jpg", "webp"), or null when it isn't one. */
    fun kind(b: ByteArray): String? = when {
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> "png"
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        else -> null
    }

    /** Keeps [bytes] as [pack]/[name]; false when it isn't a picture or is too big. */
    fun add(pack: String, name: String, bytes: ByteArray): Boolean {
        if (bytes.size > MAX_BYTES || kind(bytes) == null) return false
        KoStickers.keep(safePack(pack) + "/" + safeName(name), bytes)
        return true
    }

    /** The pictures in a zip ([name] inside -> bytes), folders inside it flattened, at most [MAX_PICTURES]. */
    fun fromZip(input: java.io.InputStream): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        java.util.zip.ZipInputStream(input.buffered()).use { z ->
            while (out.size < MAX_PICTURES) {
                val e = z.nextEntry ?: break
                if (e.isDirectory || !isPicture(e.name) || e.name.contains("__MACOSX")) continue
                val b = readCapped(z) ?: continue
                out += e.name to b
            }
        }
        return out
    }

    /**
     * A WhatsApp sticker pack file (.wastickers, as sticker maker apps export them: a zip of WebP
     * stickers with title.txt, author.txt and a small tray picture) or any zip: its title (from
     * title.txt, when there is one) and its stickers. In a WhatsApp pack only the WebP ones count
     * (the tray picture is the pack's icon, not a sticker).
     */
    fun fromPackZip(input: java.io.InputStream): Pair<String?, List<Pair<String, ByteArray>>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var title: String? = null
        java.util.zip.ZipInputStream(input.buffered()).use { z ->
            while (out.size < MAX_PICTURES) {
                val e = z.nextEntry ?: break
                if (e.isDirectory || e.name.contains("__MACOSX")) continue
                val base = e.name.substringAfterLast('/').lowercase()
                if (base == "title.txt") { title = readCapped(z)?.toString(Charsets.UTF_8)?.trim()?.lines()?.firstOrNull()?.take(60); continue }
                if (!isPicture(e.name)) continue
                val b = readCapped(z) ?: continue
                out += e.name to b
            }
        }
        val whatsApp = title != null && out.any { kind(it.second) == "webp" }
        return title to (if (whatsApp) out.filter { kind(it.second) == "webp" } else out)
    }

    private fun readCapped(i: java.io.InputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (true) {
            val n = i.read(chunk)
            if (n < 0) break
            buf.write(chunk, 0, n)
            if (buf.size() > MAX_BYTES) return null
        }
        return buf.toByteArray()
    }

    /** Packs kept here, with how many pictures each has. */
    fun packs(): List<Pair<String, Int>> = KoStickers.kept().map { it.key to it.value.size }

    /** Takes a pack off this phone (not off the reader). */
    fun remove(pack: String) {
        val dir = KoStickers.dir ?: return
        dir.listFiles { f -> f.isFile && f.name.startsWith(pack + "_") }?.forEach { it.delete() }
    }

    /** A pack's pictures here, with a file name for each on the reader ("name.png"). */
    fun files(pack: String): List<Pair<String, java.io.File>> =
        KoStickers.kept()[pack].orEmpty().mapNotNull { ref ->
            val f = KoStickers.file(ref)?.takeIf { it.isFile } ?: return@mapNotNull null
            val ext = runCatching { f.inputStream().use { i -> ByteArray(16).also { b -> i.read(b) }.let { kind(it) } } }.getOrNull() ?: "png"
            ref.substringAfter('/') + "." + ext to f
        }

    /** Free packs with an open licence, fetched when asked for. */
    enum class Free(val id: String, val title: String, val credit: String) {
        OPENMOJI("openmoji", "OpenMoji", "OpenMoji (openmoji.org), CC BY-SA 4.0"),
        NOTO("noto", "Noto Emoji", "Noto Emoji by Google, Apache License 2.0"),
        TWEMOJI("twemoji", "Twemoji", "Twemoji (jdecked/twemoji), CC BY 4.0"),
        ;

        fun url(code: String): String = when (this) {
            OPENMOJI -> "https://cdn.jsdelivr.net/gh/hfg-gmuend/openmoji@15.1.0/color/618x618/${code.uppercase()}.png"
            NOTO -> "https://cdn.jsdelivr.net/gh/googlefonts/noto-emoji@v2.047/png/512/emoji_u$code.png"
            TWEMOJI -> "https://cdn.jsdelivr.net/gh/jdecked/twemoji@15.1.0/assets/72x72/$code.png"
        }
    }

    /** The reactions in each free pack: code point -> name. */
    val REACTIONS: List<Pair<String, String>> = listOf(
        "1f602" to "laughing", "1f923" to "rolling", "1f60d" to "heart-eyes", "1f970" to "adoring", "1f62d" to "sobbing",
        "1f622" to "crying", "1f631" to "screaming", "1f62e" to "gasp", "1f633" to "flushed", "1f914" to "thinking",
        "1f928" to "doubtful", "1f644" to "eye-roll", "1f620" to "angry", "1f621" to "furious", "1f92f" to "mind-blown",
        "1f60f" to "smirk", "1f60a" to "happy", "1f607" to "innocent", "1f480" to "dead", "1f494" to "heartbroken",
        "2764" to "heart", "1f525" to "fire", "2b50" to "star", "1f4a1" to "idea", "1f4cc" to "pin",
        "1f516" to "bookmark", "1f4da" to "books", "1f440" to "eyes", "1f44f" to "clap", "1f44d" to "yes",
        "1f44e" to "no", "1f389" to "party", "1f62c" to "awkward", "1f634" to "sleepy", "1f97a" to "pleading",
        "1f92c" to "cursing", "1f92d" to "giggle", "1f975" to "hot", "1f976" to "chills", "1f608" to "devilish",
        "2753" to "question", "2757" to "important", "1f4af" to "hundred",
    )

    /** Where a pack goes on the reader, under KOReader's folder [koDir]. */
    fun readerDir(koDir: String, pack: String) = "$koDir/konnotation/figurinhas/${safePack(pack)}"
}
