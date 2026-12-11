package io.github.prithirajn.readync.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import io.github.prithirajn.readync.sync.AutoBackup
import io.github.prithirajn.readync.sync.BackupPlace
import io.github.prithirajn.readync.sync.BackupWorker
import io.github.prithirajn.readync.sync.DrivePlace
import io.github.prithirajn.readync.sync.MoreExports
import io.github.prithirajn.readync.sync.WebDavPlace
import kotlinx.coroutines.launch

// ---- backups on a schedule (sync/AutoBackup) ----

/** Turns scheduled backups on with a password (or changes it, when [current] is the one now). */
internal fun AppViewModel.setBackupPassword(password: String, everyHours: Int?, current: String?, done: (String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        val error = try {
            io {
                if (AutoBackup.settings(app).hasKey && (current == null || !AutoBackup.isPassword(app, current))) throw IllegalStateException("That isn't the backup password now")
                AutoBackup.setPassword(app, password)
                everyHours?.let { h -> AutoBackup.edit(app) { putInt("every", h) } }
                BackupWorker.schedule(app, changed = true)
            }
            null
        } catch (e: Exception) { e.message ?: "Couldn't set the password" }
        done(error)
    }
}

/** Any other backup setting; the schedule follows. */
internal fun AppViewModel.backupSetting(block: android.content.SharedPreferences.Editor.() -> Unit) {
    val app = getApplication<Application>()
    AutoBackup.edit(app, block)
    BackupWorker.schedule(app, changed = true)
}

/** Scheduled backups off (the password asked first); those made stay. */
internal fun AppViewModel.stopBackups(password: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        val error = try {
            io {
                if (!AutoBackup.isPassword(app, password)) throw IllegalStateException("That isn't the backup password")
                AutoBackup.forget(app)
                BackupWorker.schedule(app, changed = true)
            }
            null
        } catch (e: Exception) { e.message ?: "Couldn't turn backups off" }
        done(error)
    }
}

/** The password reminder: right, or not. */
internal fun AppViewModel.checkBackupPassword(password: String, done: (Boolean) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        val ok = io { AutoBackup.isPassword(app, password).also { if (it) AutoBackup.checked(app) } }
        done(ok)
    }
}

/** One backup now, here, with its outcome. */
internal fun AppViewModel.backUpNow(done: (String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        store.flush()
        val error = io { AutoBackup.run(app, store, io.github.prithirajn.readync.BuildConfig.VERSION_NAME) }
        if (error == null) notify("Backed up", AutoBackup.settings(app).lastWhere?.let { "To $it." })
        done(error)
    }
}

/** A WebDAV server for backups: checked (and its Readync folder made) before it's kept. */
internal fun AppViewModel.connectBackupDav(server: String, user: String, password: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        val error = try {
            val url = server.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
            io { WebDavPlace(url, user, password).verify(); AutoBackup.setDav(app, url, user, password); BackupWorker.schedule(app, changed = true) }
            null
        } catch (e: Exception) { e.message ?: "Couldn't reach the WebDAV server" }
        done(error)
    }
}

/** Where backups can be brought back from on this phone. */
internal enum class BackupSource { FOLDER, DRIVE, DAV }

/** The backups in one place, newest first. */
internal fun AppViewModel.listBackups(source: BackupSource, dav: Triple<String, String, String>? = null, done: (List<BackupPlace.Item>?, BackupPlace?, String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        try {
            val place: BackupPlace = when (source) {
                BackupSource.FOLDER -> AutoBackup.places(app).first()
                BackupSource.DRIVE -> DrivePlace { MoreExports.googleToken?.invoke() }
                BackupSource.DAV -> dav?.let { (s, u, p) -> WebDavPlace(s.trim().let { if (it.startsWith("http")) it else "https://$it" }, u, p) }
                    ?: AutoBackup.places(app).firstOrNull { it is WebDavPlace } ?: throw IllegalStateException("Enter the WebDAV server")
            }
            val items = io { place.list().sortedByDescending { it.name } }
            done(items, place, null)
        } catch (e: Exception) {
            done(null, null, e.message ?: "Couldn't look for backups")
        }
    }
}

/** Opens a backup with its password, from a file or a place; nothing on the phone changes yet. */
internal fun AppViewModel.openBackup(open: () -> java.io.InputStream, password: String, done: (AutoBackup.Opened?, String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        try {
            val o = io { open().use { AutoBackup.open(app, it, password) } }
            done(o, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't open the backup")
        }
    }
}

/** Puts an opened backup in place, then starts Readync again. */
internal fun AppViewModel.restoreOpened(o: AutoBackup.Opened, keepOther: Boolean, done: (String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        try {
            io { AutoBackup.restore(app, store, o, keepOther) }
            done(null)
            kotlinx.coroutines.delay(600)
            AutoBackup.restartApp(app)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't restore")
        }
    }
}

/** The backups in a folder you pointed to (a new phone, or another folder). */
internal fun AppViewModel.listBackupsIn(tree: android.net.Uri, done: (List<BackupPlace.Item>?, BackupPlace?, String?) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        try {
            val place = io.github.prithirajn.readync.sync.FolderPlace(app, tree)
            done(io { place.list().sortedByDescending { it.name } }, place, null)
        } catch (e: Exception) {
            done(null, null, e.message ?: "Couldn't look in that folder")
        }
    }
}

/**
 * After Google Drive or WebDAV is connected for backups: the backups already there (another
 * phone's, or this one's before a reset), newest first, with the place to open them from.
 */
internal fun AppViewModel.backupsAlreadyThere(source: BackupSource, done: (List<BackupPlace.Item>, BackupPlace?) -> Unit) =
    listBackups(source) { l, p, _ -> done(l ?: emptyList(), p) }
