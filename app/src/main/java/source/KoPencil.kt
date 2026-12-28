package io.github.prithirajn.readync.source

// Patterns used inside functions, built once (not on every call).
private val RX_FRAGMENT = Regex("DocFragment\\[(\\d+)\\]")
private val RX_IMAGE = Regex("[A-Za-z0-9_.-]+\\.jpe?g")

/**
 * Handwritten notes from Pencil (github.com/mysticknits/pencil.koplugin) and KOPencil
 * (github.com/yanllsama/kopencil.koplugin, which grew from it and keeps the same notes in
 * "kopencil_strokes.lua"), KOReader plugins for
 * writing on EPUB pages with a stylus (Kobo Libra Colour). It keeps a book's ink in
 * "pencil_strokes.lua" in the book's ".sdr" folder, grouped into notes, each with its page, its
 * time, a KOReader position in the book (for EPUBs) and a picture of it in "pencil_images/<id>.jpg".
 * Readync brings each note in as a handwritten note on the book, with its picture: only the
 * plugin's files are read (as its own README and file describe them), nothing of it is copied.
 */
object KoPencil {
    const val FILE = "pencil_strokes.lua"
    /** KOPencil (github.com/yanllsama/kopencil.koplugin, MIT), Pencil's successor: the same notes, in its own file. It wins when both are there. */
    const val KOFILE = "kopencil_strokes.lua"
    val FILES = listOf(KOFILE, FILE)
    const val IMAGES = "pencil_images"

    /** Where the notes' pictures are kept here (the app's files), and how a picture is read as text. Set by the app. */
    @Volatile var dir: java.io.File? = null
    @Volatile var ocr: ((java.io.File) -> String?)? = null

    /** The highlight id a note gets, under its book's sidecar [key] ("local:…/metadata.epub.lua", "ssh:…"). */
    fun clipId(key: String, noteId: String) = "ko:" + Integer.toHexString(key.lowercase().hashCode()) + ":p" + Integer.toHexString(noteId.hashCode())

    /** Whether a highlight id is a handwritten note's. */
    fun isNote(clipId: String) = clipId.startsWith("ko:") && clipId.substringAfterLast(':').startsWith("p")

    /** The note's picture kept here (it may not exist yet). */
    fun imageFile(clipId: String): java.io.File? = dir?.let { java.io.File(it, clipId.replace(':', '_') + ".jpg") }

    fun hasImage(clipId: String) = imageFile(clipId)?.let { it.isFile && it.length() > 0 } == true

    /** Keeps a note's picture (written whole, then moved into place). */
    fun keep(clipId: String, bytes: ByteArray) {
        val f = imageFile(clipId) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = java.io.File(f.path + ".part")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
        }
    }

    /** One handwritten note: [time] unix seconds, [spine] its chapter (0 first) when the position says. */
    data class Note(
        val id: String,
        val page: Int?,
        val time: Long,
        val highlighter: Boolean,
        val xpointer: String?,
        val spine: Int?,
        val image: String?,
    )

    /** The notes in one "pencil_strokes.lua". Empty when it has none or isn't one. */
    fun parse(lua: String): List<Note> {
        val root = runCatching { KoSidecar.Lua.parse(lua) }.getOrNull() as? Map<*, *> ?: return emptyList()
        val groups = when (val g = root["annotation_groups"]) {
            is List<*> -> g.filterIsInstance<Map<*, *>>()
            is Map<*, *> -> g.values.filterIsInstance<Map<*, *>>()
            else -> emptyList()
        }
        return groups.mapNotNull { g ->
            val id = (g["id"] as? String)?.takeIf { it.isNotBlank() && it.length < 100 } ?: return@mapNotNull null
            val xp = (g["xpointer"] as? String)?.takeIf { it.startsWith("/body") && it.length < 4096 }
            Note(
                id = id,
                page = (g["page"] as? Double)?.toInt()?.takeIf { it > 0 },
                time = ((g["datetime_last"] ?: g["datetime"]) as? Double)?.toLong() ?: 0L,
                highlighter = g["tool"] == "highlighter",
                xpointer = xp,
                spine = xp?.let { RX_FRAGMENT.find(it)?.groupValues?.get(1)?.toIntOrNull()?.minus(1)?.takeIf { n -> n >= 0 } },
                // Only a plain file name inside pencil_images (never a path elsewhere).
                image = (g["image_path"] as? String)?.takeIf { it.matches(RX_IMAGE) },
            )
        }
    }
}
