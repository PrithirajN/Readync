package io.github.prithirajn.readync.send

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File

/**
 * "Send to Readync" in Android's save and open screens. When Mihon's Create backup is saved here,
 * the backup is sent the moment Mihon finishes writing it. The last few stay here (in the Files
 * app too), so they can still be used to restore Mihon.
 */
class BackupsProvider : DocumentsProvider() {
    private val dir by lazy { File(context!!.filesDir, "backups").apply { mkdirs() } }
    private val closer by lazy { Handler(HandlerThread("backup-saved").apply { start() }.looper) }

    override fun onCreate() = true

    private val rootCols = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_AVAILABLE_BYTES, Root.COLUMN_MIME_TYPES)
    private val docCols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: rootCols).apply {
        newRow()
            .add(Root.COLUMN_ROOT_ID, "send")
            .add(Root.COLUMN_DOCUMENT_ID, DIR)
            .add(Root.COLUMN_TITLE, "Send to Readync")
            .add(Root.COLUMN_SUMMARY, if (Prefs(context!!).paired) "Saved backups go to your phone" else "Pair it with your phone first")
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD)
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            .add(Root.COLUMN_AVAILABLE_BYTES, dir.usableSpace)
            .add(Root.COLUMN_MIME_TYPES, "*/*")
    }

    private fun MatrixCursor.addDir() = newRow()
        .add(Document.COLUMN_DOCUMENT_ID, DIR).add(Document.COLUMN_DISPLAY_NAME, "Send to Readync")
        .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_FLAGS, Document.FLAG_DIR_SUPPORTS_CREATE)
        .add(Document.COLUMN_SIZE, null).add(Document.COLUMN_LAST_MODIFIED, dir.lastModified())

    private fun MatrixCursor.addFile(f: File) = newRow()
        .add(Document.COLUMN_DOCUMENT_ID, PREFIX + f.name).add(Document.COLUMN_DISPLAY_NAME, f.name)
        .add(Document.COLUMN_MIME_TYPE, mime(f.name)).add(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_WRITE)
        .add(Document.COLUMN_SIZE, f.length()).add(Document.COLUMN_LAST_MODIFIED, f.lastModified())

    private fun mime(name: String) = if (name.endsWith(".tachibk", true)) "application/x-protobuf+gzip" else "application/octet-stream"

    private fun fileOf(id: String): File {
        require(id.startsWith(PREFIX)) { "No such backup" }
        val f = File(dir, id.removePrefix(PREFIX))
        require(f.parentFile == dir) { "No such backup" }
        return f
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = MatrixCursor(projection ?: docCols).apply {
        if (documentId == DIR) addDir() else addFile(fileOf(documentId))
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: docCols).apply {
            dir.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }.forEach { addFile(it) }
        }

    override fun isChildDocument(parentDocumentId: String, documentId: String) = parentDocumentId == DIR && documentId.startsWith(PREFIX)

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val clean = displayName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "backup.tachibk" }
        var f = File(dir, clean)
        var i = 1
        while (f.exists()) { f = File(dir, clean.substringBeforeLast('.') + " ($i)." + clean.substringAfterLast('.', "tachibk")); i++ }
        f.createNewFile()
        return PREFIX + f.name
    }

    override fun deleteDocument(documentId: String) { fileOf(documentId).delete() }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = fileOf(documentId)
        val m = ParcelFileDescriptor.parseMode(mode)
        if (m and ParcelFileDescriptor.MODE_WRITE_ONLY == 0 && m and ParcelFileDescriptor.MODE_READ_WRITE == 0) {
            return ParcelFileDescriptor.open(f, m)
        }
        // Written: sent as soon as the writer closes it, and only the last few kept.
        return ParcelFileDescriptor.open(f, m, closer) { e ->
            if (e == null && f.length() > 0) {
                Sender.sendFileSoon(context!!, f, "saved")
                keepLast(5)
            }
        }
    }

    private fun keepLast(n: Int) {
        dir.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }.drop(n).forEach { it.delete() }
    }

    companion object {
        private const val DIR = "dir"
        private const val PREFIX = "f/"
    }
}
