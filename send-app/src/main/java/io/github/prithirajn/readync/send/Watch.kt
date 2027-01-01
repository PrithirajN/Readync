package io.github.prithirajn.readync.send

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Mihon's backups: its folder, chosen once (read only). Manual backups saved there and automatic
 * ones (its "autobackup" folder) are both found. Android wakes this
 * app when files change on the device (its own file index), and a check runs every 15 minutes
 * in case it doesn't. A check only reads the newest backup's name, date and size, so a burst of
 * downloads costs next to nothing; a backup is read and sent only when it's new.
 */
object Watch {
    data class Newest(val uri: Uri, val name: String, val modified: Long, val size: Long) {
        val stamp get() = "$name|$modified|$size"
    }

    private val cols = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_MIME_TYPE,
    )

    /** Folders inside Mihon's own that hold backups. Its downloads and local source are never opened. */
    private val backupDirs = setOf("autobackup", "backup", "backups")

    /**
     * The newest backup in the chosen folder, or null. The folder is Mihon's storage location (manual
     * backups saved there, automatic ones in its "autobackup" folder) or a backup folder itself.
     */
    fun newest(context: Context): Newest? {
        val saved = savedHere(context)
        val there = inFolder(context) ?: return saved
        return if (saved != null && saved.modified > there.modified) saved else there
    }

    /** The newest one saved into this app from Mihon's save screen: "Send newest now" sent the older one in Mihon's folder over it (30 Dec). */
    private fun savedHere(context: Context): Newest? =
        java.io.File(context.filesDir, "backups").listFiles().orEmpty().filter { it.isFile && it.length() > 0 }.maxByOrNull { it.lastModified() }
            ?.let { Newest(Uri.fromFile(it), it.name, it.lastModified(), it.length()) }

    private fun inFolder(context: Context): Newest? {
        val tree = Prefs(context).folder?.let(Uri::parse) ?: return null
        var best: Newest? = null
        fun look(docId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            context.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    if (c.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth == 0 && name.lowercase() in backupDirs) look(id, 1)
                        continue
                    }
                    if (!(name.endsWith(".tachibk", true) || name.endsWith(".proto.gz", true))) continue
                    val n = Newest(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(2), c.getLong(3))
                    if (best == null || n.modified > best!!.modified) best = n
                }
            }
        }
        look(DocumentsContract.getTreeDocumentId(tree), 0)
        return best
    }

    /** Sends the newest backup if it hasn't been sent yet. True when one went. */
    fun check(context: Context, force: Boolean = false): Boolean {
        val prefs = Prefs(context)
        if (!prefs.paired) return false
        // By itself only what's new in Mihon's folder goes: one saved here went when it was saved.
        val n = runCatching { if (force) newest(context) else inFolder(context)?.takeIf { f -> (savedHere(context)?.modified ?: 0L) < f.modified } }.getOrElse { prefs.error = "Can't read Mihon's folder any more: choose it again"; return false } ?: return false
        if (!force && n.stamp == prefs.folderSent) return false
        // Still being written (the size is still changing): the next wake-up sends it.
        val bytes = context.contentResolver.openInputStream(n.uri)?.use { it.readBytes() } ?: return false
        if (bytes.size.toLong() != n.size && n.size > 0) return false
        Sender.send(context, bytes, if (n.uri.toString().contains("autobackup")) "automatic" else "saved", n.modified)
        prefs.folderSent = n.stamp
        return true
    }

    /** Both ways of waking: on file changes, and every 15 minutes. */
    fun start(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            "check-15", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
        )
        onChange(context, ExistingWorkPolicy.KEEP)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork("check-15")
        WorkManager.getInstance(context).cancelUniqueWork("on-change")
    }

    /** Woken when files change on the device (a few seconds after they settle). */
    fun onChange(context: Context, policy: ExistingWorkPolicy) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "on-change", policy,
            OneTimeWorkRequestBuilder<ChangeWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)
                        .setTriggerContentUpdateDelay(5, TimeUnit.SECONDS)
                        .setTriggerContentMaxDelay(60, TimeUnit.SECONDS)
                        .build(),
                ).build(),
        )
    }
}

/** The 15-minute check. */
class CheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        runCatching { Watch.check(applicationContext) }.onFailure { Prefs(applicationContext).error = it.message }
        return Result.success()
    }
}

/** A change on the device: a quick look, then waiting for the next change. */
class ChangeWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        runCatching { Watch.check(applicationContext) }.onFailure { Prefs(applicationContext).error = it.message }
        if (Prefs(applicationContext).folder != null) Watch.onChange(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
