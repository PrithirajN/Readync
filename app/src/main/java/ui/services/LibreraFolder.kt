package io.github.prithirajn.readync.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * Finds Librera's progress files in the folder you chose: the Librera folder itself, a profile
 * folder in it, or the folder a sync app keeps it in (looked through four levels deep).
 */
object LibreraFolder {
    fun install(app: Context) {
        io.github.prithirajn.readync.source.Librera.reader = { folder -> read(app, folder) }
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

    fun read(context: Context, folder: String): List<Pair<String, String>> {
        val tree = Uri.parse(folder)
        val out = ArrayList<Pair<String, String>>()
        fun walk(id: String, path: String, depth: Int) {
            for (d in list(context, tree, id)) {
                if (d.dir) {
                    // Only Librera's own folders below the top, so a big sync folder isn't walked whole.
                    val n = d.name.lowercase()
                    if (depth < 4 && (depth == 0 || n.startsWith("profile.") || n.startsWith("device.") || n == "librera")) walk(d.id, "$path/${d.name}", depth + 1)
                } else if (d.name.equals(io.github.prithirajn.readync.source.Librera.PROGRESS, true)) {
                    val text = runCatching {
                        context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id))?.use { it.readBytes().toString(Charsets.UTF_8) }
                    }.getOrNull() ?: continue
                    out += "$path/${d.name}" to text
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), "", 0)
        return out
    }
}
