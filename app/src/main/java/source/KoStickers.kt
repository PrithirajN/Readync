package io.github.prithirajn.readync.source

// Patterns used inside functions, built once (not on every call).
private val RX_REF = Regex("""\[\s*(?:sticker|figurinha)\s*:\s*([^\[\]\n]+)]""", RegexOption.IGNORE_CASE)
private val RX_MARKS = Regex("\\p{Mn}+")
private val RX_EXT = Regex("""\.(png|webp|jpe?g|svg)$""", RegexOption.IGNORE_CASE)
private val RX_UNSAFE = Regex("[^a-z0-9_.-]")

/**
 * KOnnotation's stickers (see [KoLabels]): a note carries "[sticker: pack/name]" and the picture is
 * a file in a pack folder on the reader, koreader/konnotation/figurinhas/<pack>/ (yours) or the
 * plugin's own figurinhas/<pack>/; loose pictures right in figurinhas/ are the pack "minhas".
 * Readync copies the pictures a note uses once, and shows them beside the note.
 */
object KoStickers {
    /** Where the pictures are kept here. Set by the app. */
    @Volatile var dir: java.io.File? = null

    private const val LOOSE = "minhas"

    /** The sticker a note uses ("pack/name"), or null. */
    fun refOf(note: String?): String? {
        if (note == null || !note.contains('[')) return null
        val ref = RX_REF.find(note)?.groupValues?.get(1)?.trim() ?: return null
        return ref.takeIf { it.isNotEmpty() && it.length <= 200 }
    }

    /** How the plugin compares names: lower case, accents dropped, the extension off. */
    fun norm(s: String): String =
        java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(RX_MARKS, "").replace(RX_EXT, "")

    /** The key a picture is known by: "pack/name", normalised; loose pictures belong to "minhas". */
    fun keyOf(ref: String): String {
        val pack = ref.substringBefore('/', LOOSE).ifBlank { LOOSE }
        val name = ref.substringAfter('/')
        return norm(pack) + "/" + norm(name)
    }

    /**
     * The key of a picture file at [path] on the reader, when it's in a sticker folder
     * (".../figurinhas/<pack>/<file>" or ".../figurinhas/<file>"); null otherwise. SVGs are left out.
     */
    fun keyOfFile(path: String): String? {
        val i = path.lastIndexOf("/figurinhas/").takeIf { it >= 0 } ?: return null
        val rest = path.substring(i + "/figurinhas/".length)
        if (!RX_EXT.containsMatchIn(rest) || rest.endsWith(".svg", true)) return null
        val parts = rest.split('/')
        return when (parts.size) {
            1 -> keyOf(LOOSE + "/" + parts[0])
            2 -> keyOf(parts[0] + "/" + parts[1])
            else -> null
        }
    }

    /** Yours win over the plugin's for the same key. */
    fun mineFirst(paths: List<String>): List<String> = paths.sortedBy { if (it.contains(".koplugin/")) 1 else 0 }

    fun file(ref: String): java.io.File? = dir?.let { java.io.File(it, keyOf(ref).replace('/', '_').replace(RX_UNSAFE, "-") + ".img") }

    fun has(ref: String) = file(ref)?.let { it.isFile && it.length() > 0 } == true

    fun keep(ref: String, bytes: ByteArray) {
        val f = file(ref) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = java.io.File(f.path + ".part")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
        }
    }

    /** Where to look for sticker folders under KOReader's folder [koDir]. */
    fun folders(koDir: String) = listOf("$koDir/konnotation/figurinhas", "$koDir/plugins/konnotation.koplugin/figurinhas")
}

/** The stickers kept here, by pack: ("pack" -> refs "pack/name"), from the kept pictures' names. */
fun KoStickers.kept(): Map<String, List<String>> {
    val files = dir?.listFiles { f -> f.isFile && f.name.endsWith(".img") }.orEmpty()
    return files.map { it.name.removeSuffix(".img") }.filter { it.contains('_') }
        .map { it.substringBefore('_') + "/" + it.substringAfter('_') }
        .sorted().groupBy { it.substringBefore('/') }
}
