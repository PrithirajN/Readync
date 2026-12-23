package io.github.prithirajn.readync.ui

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import io.github.prithirajn.readync.source.KoboFile
import io.github.prithirajn.readync.source.MoonHighlight

/**
 * The phone's side of [KoboFile]: finding KoboReader.sqlite in the folder you chose (the Kobo's own
 * drive, its .kobo folder, or a folder a sync app keeps it in, looked through three levels), and
 * reading a copy of it with Android's SQLite. The Kobo's file is never opened for writing.
 */
object KoboFileReader {
    private const val NAME = "KoboReader.sqlite"

    fun install(app: Context) {
        KoboFile.reader = { folder -> find(app, folder) }
        KoboFile.opener = { main, wal -> open(app, main, wal) }
    }

    private data class Doc(val id: String, val name: String, val dir: Boolean)

    private fun list(context: Context, tree: Uri, parentId: String): List<Doc> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val out = ArrayList<Doc>()
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) out += Doc(c.getString(0), c.getString(1) ?: "", c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
        }
        return out
    }

    private fun find(context: Context, folder: String): Pair<ByteArray, ByteArray?>? {
        val tree = Uri.parse(folder)
        fun bytes(id: String) = context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { it.readBytes() }
        fun walk(id: String, depth: Int): Pair<ByteArray, ByteArray?>? {
            val docs = runCatching { list(context, tree, id) }.getOrNull() ?: return null
            docs.firstOrNull { !it.dir && it.name == NAME }?.let { f ->
                val main = bytes(f.id) ?: return null
                val wal = docs.firstOrNull { !it.dir && it.name == "$NAME-wal" }?.let { runCatching { bytes(it.id) }.getOrNull() }
                return main to wal
            }
            if (depth >= 3) return null
            // The Kobo's own .kobo folder first, then the rest (a sync folder holding a copy).
            for (d in docs.filter { it.dir }.sortedByDescending { it.name == ".kobo" }) {
                if (depth > 0 && d.name.startsWith(".") && d.name != ".kobo") continue
                walk(d.id, depth + 1)?.let { return it }
            }
            return null
        }
        return runCatching { walk(DocumentsContract.getTreeDocumentId(tree), 0) }.getOrNull()
    }

    private fun open(context: Context, main: ByteArray, wal: ByteArray?): KoboFile.Library {
        val dir = java.io.File(context.cacheDir, "kobofile").apply { mkdirs() }
        val db = java.io.File(dir, NAME)
        dir.listFiles()?.forEach { it.delete() }
        db.writeBytes(main)
        wal?.let { java.io.File(dir, "$NAME-wal").writeBytes(it) }
        try {
            // Our own copy: opened writable so SQLite can fold the journal in; the Kobo's file is untouched.
            SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE).use { d -> return read(d) }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun columns(d: SQLiteDatabase, table: String): Set<String> =
        d.rawQuery("PRAGMA table_info($table)", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }

    private fun read(d: SQLiteDatabase): KoboFile.Library {
        val cc = columns(d, "content")
        if ("ContentID" !in cc || "Title" !in cc) throw IllegalStateException("That isn't a Kobo library file")
        val bc = columns(d, "Bookmark")
        // Highlights and notes, by book.
        val marks = HashMap<String, MutableList<MoonHighlight>>()
        if ("VolumeID" in bc && "Text" in bc) {
            val hidden = if ("Hidden" in bc) " AND (Hidden IS NULL OR Hidden = 'false' OR Hidden = 0)" else ""
            val note = if ("Annotation" in bc) "Annotation" else "NULL"
            val created = if ("DateCreated" in bc) "DateCreated" else "NULL"
            d.rawQuery("SELECT BookmarkID, VolumeID, Text, $note, $created FROM Bookmark WHERE (Text IS NOT NULL AND Text != '')$hidden", null).use { c ->
                while (c.moveToNext()) {
                    val text = c.getString(2)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    marks.getOrPut(c.getString(1) ?: continue) { ArrayList() } += MoonHighlight(
                        id = c.getString(0) ?: text.hashCode().toString(), chapter = null, start = null, text = text,
                        note = c.getString(3)?.trim()?.takeIf { it.isNotEmpty() },
                        createdAt = KoboFile.time(c.getString(4)).takeIf { it > 0 } ?: System.currentTimeMillis(),
                    )
                }
            }
        }
        val pct = if ("___PercentRead" in cc) "___PercentRead" else "0"
        val status = if ("ReadStatus" in cc) "ReadStatus" else "0"
        val last = if ("DateLastRead" in cc) "DateLastRead" else "NULL"
        val author = if ("Attribution" in cc) "Attribution" else "NULL"
        val book = if ("BookID" in cc) " AND (BookID IS NULL OR BookID = '')" else ""
        val items = ArrayList<KoboFile.Item>()
        d.rawQuery("SELECT ContentID, Title, $author, $pct, $status, $last FROM content WHERE ContentType = 6$book", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val title = c.getString(1)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val hs = marks[id].orEmpty()
                items += KoboFile.Item(
                    contentId = id, title = title, author = c.getString(2)?.trim()?.takeIf { it.isNotEmpty() },
                    fraction = (c.getInt(3) / 100.0).coerceIn(0.0, 1.0), finished = c.getInt(4) == 2,
                    lastRead = KoboFile.time(c.getString(5)), sideloaded = id.startsWith("file://"), highlights = hs,
                )
            }
        }
        return KoboFile.Library(items)
    }
}
