package io.github.prithirajn.readync.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * Reads Mihon's newest backup: from the folder you chose (Android's folder access, so only that
 * folder is reachable; its "autobackup" folder too, where Mihon puts them when you pick its main
 * folder), or the one last shared to Readync from Mihon's "Backup created" notification,
 * whichever is newer. Sharing needs no folder at all.
 */
object MihonFolder {

    fun install(app: Context) {
        io.github.prithirajn.readync.source.MihonBackup.reader = { folder -> newestOf(app, folder) }
        io.github.prithirajn.readync.source.MihonSend.dir = app.filesDir
    }

    private fun sharedFile(context: Context) = java.io.File(context.filesDir, "mihon-shared.tachibk")
    private fun sharedName(context: Context) = java.io.File(context.filesDir, "mihon-shared.name")

    /** A backup shared to Readync, kept until a newer one comes (shared or in the folder). */
    fun keepShared(context: Context, name: String, bytes: ByteArray) {
        val f = sharedFile(context)
        val tmp = java.io.File(f.path + ".part")
        tmp.writeBytes(bytes)
        tmp.renameTo(f)
        sharedName(context).writeText(name)
    }

    private fun shared(context: Context): Triple<String, Long, ByteArray>? {
        val f = sharedFile(context).takeIf { it.isFile } ?: return null
        val name = runCatching { sharedName(context).readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Shared from Mihon"
        return Triple(name, f.lastModified() / 1000, f.readBytes())
    }

    private fun newestOf(context: Context, folder: String): Triple<String, Long, ByteArray>? {
        val fromFolder = if (folder.isBlank()) Result.success(null) else runCatching { newest(context, folder) }
        val inFolder = fromFolder.getOrNull()
        val s = shared(context)
        return when {
            s != null && (inFolder == null || s.second >= inFolder.second) -> s
            inFolder != null -> inFolder
            else -> fromFolder.getOrThrow()
        }
    }

    private data class Doc(val id: String, val name: String, val modified: Long, val dir: Boolean)

    private fun list(context: Context, tree: Uri, parentId: String): List<Doc> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val out = ArrayList<Doc>()
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Doc(c.getString(0), c.getString(1) ?: "", c.getLong(2), c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR)
            }
        }
        return out
    }

    private fun isBackup(name: String) = name.endsWith(".tachibk", true) || name.endsWith(".proto.gz", true)

    fun newest(context: Context, folder: String): Triple<String, Long, ByteArray>? {
        val tree = Uri.parse(folder)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        var docs = list(context, tree, rootId)
        // Backups made by hand can sit beside the "autobackup" folder: the newest of both.
        docs.firstOrNull { it.dir && it.name.equals("autobackup", true) }?.let { docs = docs + list(context, tree, it.id) }
        val pick = docs.filter { !it.dir && isBackup(it.name) }.maxByOrNull { it.modified } ?: return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, pick.id)
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return Triple(pick.name, pick.modified / 1000, bytes)
    }
}
