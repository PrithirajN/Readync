package io.github.prithirajn.readync.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import io.github.prithirajn.readync.sync.Exports
import io.github.prithirajn.readync.sync.NoteFolder

/**
 * Obsidian notes in the vault folder you picked (Android's folder access, so only that folder is
 * reachable): a book's note found by its name, read, and written whole.
 */
object ExportFolder {

    fun install(app: Context) {
        io.github.prithirajn.readync.sync.NotionShelf.painter = { runCatching { io.github.prithirajn.readync.ui.sharing.NotionPen.png(app, it) }.getOrNull() }
        Exports.openVault = { Tree(app, Uri.parse(it)) }
        Exports.readNote = { folder, name -> runCatching { read(app, folder, name) }.getOrNull() }
        Exports.writeNote = { folder, name, text -> runCatching { write(app, folder, name, text) }.getOrDefault(false) }
    }

    /** The note called [name] directly in the folder, or null. */
    private fun find(context: Context, tree: Uri, name: String): Uri? {
        val parent = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1).equals(name, ignoreCase = true)) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
        return null
    }

    private fun read(context: Context, folder: String, name: String): String? {
        val uri = find(context, Uri.parse(folder), name) ?: return null
        return context.contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    private fun write(context: Context, folder: String, name: String, text: String): Boolean {
        val tree = Uri.parse(folder)
        val uri = find(context, tree, name) ?: DocumentsContract.createDocument(
            context.contentResolver,
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
            // A type with no extension of its own, so the name stays "….md" (not "….md.txt").
            "application/octet-stream", name,
        ) ?: return false
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: return false
        return true
    }

    /** A vault folder for the length of one export: each folder in it is listed once. */
    private class Tree(private val context: Context, private val tree: Uri) : NoteFolder {
        private val root = DocumentsContract.getTreeDocumentId(tree)
        private val lists = HashMap<String, LinkedHashMap<String, String>>() // folder id -> name in small letters -> document id
        private val shown = HashMap<String, MutableSet<String>>()

        private fun list(folder: String): LinkedHashMap<String, String> = lists.getOrPut(folder) {
            val m = LinkedHashMap<String, String>(); val names = LinkedHashSet<String>()
            val c = context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?: throw java.io.IOException("No folder")
            c.use { while (it.moveToNext()) { val n = it.getString(1) ?: continue; m[n.lowercase()] = it.getString(0); names += n } }
            shown[folder] = names
            m
        }
        private fun make(folder: String, type: String, name: String): String? =
            DocumentsContract.createDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, folder), type, name)?.let { DocumentsContract.getDocumentId(it) }
                ?.also { list(folder)[name.lowercase()] = it; shown.getValue(folder) += name }
        private fun folder(sub: String?, make: Boolean): String? = if (sub == null) root else list(root)[sub.lowercase()] ?: if (make) make(root, DocumentsContract.Document.MIME_TYPE_DIR, sub) else null

        override fun names(sub: String?): Set<String> { val f = folder(sub, false) ?: return emptySet(); list(f); return shown.getValue(f).toSet() }
        override fun read(name: String): String? = runCatching {
            list(root)[name.lowercase()]?.let { id -> context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { String(it.readBytes(), Charsets.UTF_8) } }
        }.getOrNull()
        override fun write(name: String, bytes: ByteArray, sub: String?): Boolean = runCatching {
            val f = folder(sub, true) ?: return false
            // A type with no extension of its own, so the name stays as it is.
            val id = list(f)[name.lowercase()] ?: make(f, "application/octet-stream", name) ?: return false
            context.contentResolver.openOutputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id), "wt")?.use { it.write(bytes) } ?: return false
            true
        }.getOrDefault(false)
    }
}
