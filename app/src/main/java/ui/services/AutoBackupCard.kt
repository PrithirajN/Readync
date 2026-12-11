package io.github.prithirajn.readync.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.sync.AutoBackup
import io.github.prithirajn.readync.sync.BackupPlace
import io.github.prithirajn.readync.sync.FolderPlace
import io.github.prithirajn.readync.sync.Vault
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

private val EVERY = listOf(12, 24, 72, 168)
private fun everyLabel(h: Int) = when (h) { 12 -> "Twice a day"; 24 -> "Every day"; 72 -> "Every 3 days"; 168 -> "Every week"; else -> "Every $h hours" }
private val KEEP = listOf(2, 3, 4, 6, 10)

/** "readync-backup-2026-12-11_203512.rdbk" → "2026-12-11 20:35". */
internal fun backupLabel(name: String): String = name.removePrefix("readync-backup-").removeSuffix(".rdbk").replace('_', ' ')
    .let { n -> if (n.length >= 15) n.substring(0, 13) + ":" + n.substring(13, 15) else n }

internal fun backupSize(b: Long): String = when {
    b >= 1_000_000_000 -> "%.1f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.0f MB".format(b / 1e6)
    b >= 1_000 -> "%.0f KB".format(b / 1e3)
    else -> "$b bytes"
}

/**
 * Backups on a schedule (11 Dec), as Mihon makes them: sealed with a password, kept on the phone,
 * and if you want in Google Drive or on a WebDAV server; and bringing one back on another phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutoBackupCard(vm: AppViewModel) {
    val c = Cp.colors
    val ctx = LocalContext.current
    val tick by AutoBackup.changes.collectAsState()
    val s = remember(tick) { AutoBackup.settings(ctx) }
    var sheet by remember { mutableStateOf<String?>(null) } // setup | change | off | check | dav | restore
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var driveBusy by remember { mutableStateOf(false) }
    // Backups already in a place just connected (a new phone, or this one before a reset): the newest offered.
    var found by remember { mutableStateOf<Triple<BackupPlace, BackupPlace.Item, Int>?>(null) }
    var openFound by remember { mutableStateOf(false) }
    fun lookThere(src: BackupSource) {
        vm.backupsAlreadyThere(src) { l, p -> found = if (p != null && l.isNotEmpty()) Triple(p, l.first(), l.size) else null }
    }
    fun driveOn() { vm.backupSetting { putBoolean("drive", true) }; lookThere(BackupSource.DRIVE) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        vm.backupSetting { putString("folder", uri.toString()) }
    }
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        driveBusy = false
        if (res.resultCode != android.app.Activity.RESULT_OK) { said = "Google Drive wasn't connected"; return@rememberLauncherForActivityResult }
        runCatching { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data) }
            .onSuccess { r -> r.accessToken?.let { GoogleDocsAuth.remember(it); driveOn() } ?: run { said = "Google gave no permission for Drive" } }
            .onFailure { said = it.message ?: "Google sign-in failed" }
    }
    fun connectDrive() {
        driveBusy = true; said = null
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).authorize(GoogleDocsAuth.request())
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) runCatching { google.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }.onFailure { driveBusy = false; said = it.message }
                else { driveBusy = false; r.accessToken?.let { GoogleDocsAuth.remember(it); driveOn() } ?: run { said = "Google gave no permission for Drive" } }
            }
            .addOnFailureListener { driveBusy = false; said = io.github.prithirajn.readync.trackers.GoogleBooksTracker.explain(it).message }
    }

    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Backups on a schedule", style = CpType.label, color = c.text)
            if (!s.hasKey) {
                Quiet("Everything Readync knows, made on its own every day or week: your library and the place in every book, highlights, sessions, sign-ins, price watches, settings and photos. On a new phone, bring one back and carry on exactly where you were. Locked with a password only you know.")
                VSpace(12)
                BigButton("Set up backups", { sheet = "setup" })
            } else {
                val last = if (s.lastAt > 0) "Last one ${ago(s.lastAt)}, ${backupSize(s.lastSize)}" + (s.lastWhere?.let { ", to $it" } ?: "") else "None made yet"
                Quiet(if (s.on) "${everyLabel(s.everyHours)}. $last." else "Paused. $last.")
                s.lastError?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
                if (System.currentTimeMillis() - s.checkedAt > AutoBackup.CHECK_EVERY_MS) {
                    VSpace(10)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Quiet("Do you still know the backup password? Without it no one can open them.", Modifier.weight(1f), color = c.text)
                        HSpace(10)
                        PillButton("Check", { sheet = "check" }, outlined = false)
                    }
                }
                VSpace(12)
                RowDivider()
                SettingLine("How often", "When the battery isn't low; a missed one runs later.") {
                    CpSelect(s.everyHours.takeIf { it > 0 } ?: 24, EVERY, ::everyLabel, onChange = { h -> vm.backupSetting { putInt("every", h) } })
                }
                RowDivider()
                SettingLine("Keep", "The newest this many in each place; older ones are removed.") {
                    CpSelect(s.keep, KEEP, { "$it" }, onChange = { k -> vm.backupSetting { putInt("keep", k) } })
                }
                RowDivider()
                SettingLine("Book files too", "The EPUBs and web chapters Readync keeps. Bigger backups, but nothing to download again.") {
                    CpToggle(s.books, { on -> vm.backupSetting { putBoolean("books", on) } }, "Book files too")
                }
                RowDivider()
                SettingLine("On this phone", s.folder?.let { "In ${FolderPlace.describe(Uri.parse(it))}." }
                    ?: "In Readync's own folder, which goes if Readync is uninstalled. Choose a folder to keep them (Download, an SD card, a folder another app syncs).") {
                    PillButton(if (s.folder == null) "Choose" else "Change", { folder.launch(null) })
                }
                RowDivider()
                SettingLine("Google Drive", "A copy in “Readync backups” in your Drive. Readync can only see files it made there.") {
                    if (driveBusy) CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                    else CpToggle(s.drive, { on -> if (on) connectDrive() else vm.backupSetting { putBoolean("drive", false) } }, "Google Drive")
                }
                RowDivider()
                SettingLine("WebDAV", s.davServer?.let { "A copy in Readync/ at $it." } ?: "A copy on your own server: Nextcloud, Koofr, a NAS…") {
                    PillButton(if (s.dav) "Change" else "Set up", { sheet = "dav" })
                }
                RowDivider()
                VSpace(12)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton(if (busy) "Backing up…" else "Back up now", { if (!busy) { busy = true; said = null; vm.backUpNow { e -> busy = false; said = e } } }, outlined = false)
                    PillButton("Password", { sheet = "change" })
                    PillButton("Turn off", { sheet = "off" }, danger = true)
                }
            }
            said?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }
            found?.let { (p, newest, n) ->
                VSpace(12)
                val empty = vm.store.snapshot.books.isEmpty()
                Text(if (n == 1) "A backup is already in ${p.label}" else "$n backups are already in ${p.label}", style = CpType.bodyStrong, color = c.text)
                Quiet(
                    "The newest is from ${backupLabel(newest.name)}, ${backupSize(newest.size)}." +
                        if (empty) " This phone has no books yet: carry on from it?" else " Your backups go next to them; bring one back under Carry on from a backup.",
                )
                if (empty) { VSpace(10); BigButton("Carry on from it", { openFound = true }) }
            }
            VSpace(18)
            Text("Carry on from a backup", style = CpType.label, color = c.text)
            Quiet("On a new phone: bring back a scheduled backup from this phone, Google Drive or WebDAV (or use Import a file below). Everything here is replaced, and Readync starts again where the backup left off.")
            VSpace(10)
            PillButton("Bring one back", { sheet = "restore" })
        }
    }

    val fnd = found
    if (openFound && fnd != null) {
        val ctx2 = LocalContext.current
        OpenBackupSheet(vm, "${backupLabel(fnd.second.name)} · ${fnd.first.label}", {
            val f = java.io.File(ctx2.cacheDir, "backup-fetch.rdbk")
            f.outputStream().buffered().use { o -> fnd.first.get(fnd.second, o) }
            object : java.io.FilterInputStream(f.inputStream()) { override fun close() { super.close(); f.delete() } }
        }) { openFound = false }
    }
    when (sheet) {
        "setup", "change" -> BackupPasswordSetup(vm, changing = sheet == "change", s) { sheet = null }
        "off" -> BackupPasswordAsk(vm, "Turn backups off", "Enter the backup password. Backups already made stay where they are.", "Turn off", danger = true,
            act = { pw, done -> vm.stopBackups(pw, done) }) { sheet = null }
        "check" -> BackupPasswordAsk(vm, "The backup password", "Type it from memory. It's only checked, not sent anywhere.", "Check", danger = false,
            act = { pw, done -> vm.checkBackupPassword(pw) { ok -> done(if (ok) null else "That isn't it. If it's lost, set a new one under Password: new backups use it (older ones still need the old one).") } }) { sheet = null }
        "dav" -> BackupDavSheet(vm, s, onConnected = { lookThere(BackupSource.DAV) }) { sheet = null }
        "restore" -> BackupRestoreSheet(vm) { sheet = null }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackupSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    val c = Cp.colors
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) { content() }
    }
}

/** A new password for backups (and how often, the first time). Changing it asks for the one now. */
@Composable
private fun BackupPasswordSetup(vm: AppViewModel, changing: Boolean, s: AutoBackup.Settings, onClose: () -> Unit) {
    val c = Cp.colors
    var now by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var every by remember { mutableStateOf(24) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    BackupSheet(onClose) {
        Text(if (changing) "A new backup password" else "Lock your backups", style = CpType.section, color = c.text)
        Quiet(
            if (changing) "Backups from now on use the new one. Ones already made still open with the old one."
            else "Choose a password. Every backup is locked with it: without it no one can open them, including you, and no one can reset it. Write it down somewhere safe.",
        )
        VSpace(16)
        if (changing) { CpTextField(now, { now = it; error = null }, "Password now", password = true); VSpace(10) }
        CpTextField(pw, { pw = it; error = null }, if (changing) "New password" else "Password", password = true)
        VSpace(10)
        CpTextField(again, { again = it; error = null }, "Same password again", password = true)
        if (!changing) {
            VSpace(12)
            SettingLine("How often", "You can change it later.") { CpSelect(every, EVERY, ::everyLabel, onChange = { every = it }) }
        }
        error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
        VSpace(16)
        BigButton(if (changing) "Use the new password" else "Turn on backups", {
            if (pw != again) { error = "The passwords don't match"; return@BigButton }
            busy = true; error = null
            vm.setBackupPassword(pw, if (changing) null else every, if (changing) now else null) { e -> busy = false; if (e == null) onClose() else error = e }
        }, busy = busy, enabled = pw.length >= Vault.MIN_PASSWORD && (!changing || now.isNotEmpty()))
        Quiet("At least ${Vault.MIN_PASSWORD} characters. A few words you'll remember are stronger than a short jumble.", Modifier.padding(top = 8.dp), color = c.faint)
    }
}

/** Asks for the backup password before something (turning off, the reminder). */
@Composable
private fun BackupPasswordAsk(vm: AppViewModel, title: String, line: String, button: String, danger: Boolean, act: (String, (String?) -> Unit) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var right by remember { mutableStateOf(false) }
    BackupSheet(onClose) {
        Text(title, style = CpType.section, color = c.text)
        Quiet(line)
        VSpace(16)
        CpTextField(pw, { pw = it; error = null }, "Backup password", password = true)
        error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
        if (right) { VSpace(10); Text("That's it.", style = CpType.small, color = c.good) }
        VSpace(16)
        BigButton(if (right) "Done" else button, {
            if (right) { onClose(); return@BigButton }
            busy = true; error = null
            act(pw) { e -> busy = false; if (e != null) error = e else if (danger) onClose() else right = true }
        }, busy = busy, enabled = pw.isNotEmpty(), danger = danger && !right, filled = !danger || right)
    }
}

/** A WebDAV server for backups: checked before it's kept. */
@Composable
private fun BackupDavSheet(vm: AppViewModel, s: AutoBackup.Settings, onConnected: () -> Unit = {}, onClose: () -> Unit) {
    val c = Cp.colors
    var server by remember { mutableStateOf(s.davServer ?: "") }
    var user by remember { mutableStateOf(s.davUser ?: "") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    BackupSheet(onClose) {
        Text("WebDAV", style = CpType.section, color = c.text)
        Quiet("The address of a folder on your server. Backups go in a Readync folder inside it. Nextcloud: https://your.cloud/remote.php/dav/files/<user>; Koofr: https://app.koofr.net/dav/Koofr. Use an app password where the server has them.")
        VSpace(16)
        CpTextField(server, { server = it.trim(); error = null }, "Server address", placeholder = "https://…", keyboard = androidx.compose.ui.text.input.KeyboardType.Uri)
        VSpace(10)
        CpTextField(user, { user = it.trim(); error = null }, "User name")
        VSpace(10)
        CpTextField(pw, { pw = it; error = null }, "Password", password = true)
        Quiet("Kept on this phone, encrypted. Backups are locked with your backup password before they're sent, so the server can't read them.", Modifier.padding(top = 8.dp), color = c.faint)
        error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
        VSpace(16)
        BigButton("Connect", { busy = true; error = null; vm.connectBackupDav(server, user, pw) { e -> busy = false; if (e == null) { onConnected(); onClose() } else error = e } },
            busy = busy, enabled = server.isNotBlank() && pw.isNotEmpty())
        if (s.dav) {
            VSpace(10)
            PillButton("Stop using WebDAV", { vm.backupSetting { remove("davServer"); remove("davUser"); remove("davPassword") }; onClose() }, danger = true)
        }
    }
}

/** Finds a backup (on this phone, in Drive, on WebDAV), then opens it with its password and puts it in place. */
@Composable
internal fun BackupRestoreSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    val ctx = LocalContext.current
    var source by remember { mutableStateOf<BackupSource?>(null) }
    var items by remember { mutableStateOf<List<BackupPlace.Item>?>(null) }
    var place by remember { mutableStateOf<BackupPlace?>(null) }
    var picked by remember { mutableStateOf<BackupPlace.Item?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    val p = place
    val it0 = picked
    if (p != null && it0 != null) {
        OpenBackupSheet(vm, "${backupLabel(it0.name)} · ${p.label}", {
            // Fetched to a work file first (a network stream can't be read twice).
            val f = java.io.File(ctx.cacheDir, "backup-fetch.rdbk")
            f.outputStream().buffered().use { o -> p.get(it0, o) }
            object : java.io.FilterInputStream(f.inputStream()) { override fun close() { super.close(); f.delete() } }
        }) { picked = null; onClose() }
        return
    }
    var file by remember { mutableStateOf<Uri?>(null) }
    file?.let { u ->
        OpenBackupSheet(vm, "A backup file", { ctx.contentResolver.openInputStream(u) ?: throw IllegalStateException("Couldn't read the file") }) { file = null; onClose() }
        return
    }
    // On a new phone the backups' folder isn't known yet: you point to it (Download, an SD card, a synced folder).
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) { busy = false; return@rememberLauncherForActivityResult }
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        vm.listBackupsIn(uri) { l, pl, e -> busy = false; items = l; place = pl; error = e }
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) file = uri }
    val google = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != android.app.Activity.RESULT_OK) { busy = false; error = "Google Drive wasn't connected"; return@rememberLauncherForActivityResult }
        runCatching { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data) }
            .onSuccess { r -> r.accessToken?.let { GoogleDocsAuth.remember(it) } }
        vm.listBackups(BackupSource.DRIVE) { l, pl, e -> busy = false; items = l; place = pl; error = e }
    }
    fun look(src: BackupSource) {
        source = src; items = null; error = null; busy = true
        when (src) {
            BackupSource.DRIVE -> com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).authorize(GoogleDocsAuth.request())
                .addOnSuccessListener { r ->
                    val pi = r.pendingIntent
                    if (r.hasResolution() && pi != null) runCatching { google.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }.onFailure { busy = false; error = it.message }
                    else { r.accessToken?.let { GoogleDocsAuth.remember(it) }; vm.listBackups(src) { l, pl, e -> busy = false; items = l; place = pl; error = e } }
                }
                .addOnFailureListener { busy = false; error = io.github.prithirajn.readync.trackers.GoogleBooksTracker.explain(it).message }
            BackupSource.DAV -> if (server.isBlank() && !AutoBackup.settings(ctx).dav) busy = false
                else vm.listBackups(src, server.takeIf { it.isNotBlank() }?.let { Triple(it, user, pw) }) { l, pl, e -> busy = false; items = l; place = pl; error = e }
            // Backups made here: Readync's own folder or the one chosen; none yet (a new phone): you point to it.
            BackupSource.FOLDER -> if (AutoBackup.settings(ctx).folder == null && AutoBackup.ownDir(ctx).listFiles().isNullOrEmpty()) runCatching { pickFolder.launch(null) }.onFailure { busy = false }
                else vm.listBackups(src) { l, pl, e -> busy = false; items = l; place = pl; error = e }
        }
    }
    BackupSheet(onClose) {
        Text("Bring back a backup", style = CpType.section, color = c.text)
        Quiet("Where is it?")
        VSpace(12)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((src, label) in listOf(BackupSource.FOLDER to "This phone", BackupSource.DRIVE to "Google Drive", BackupSource.DAV to "WebDAV")) {
                PillButton(label, { look(src) }, outlined = source != src)
            }
        }
        VSpace(8)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Another folder", { source = BackupSource.FOLDER; items = null; error = null; busy = true; runCatching { pickFolder.launch(null) }.onFailure { busy = false } })
            PillButton("A file", { runCatching { pickFile.launch(arrayOf("*/*")) } })
        }
        if (source == BackupSource.DAV && !AutoBackup.settings(ctx).dav) {
            VSpace(12)
            CpTextField(server, { server = it.trim() }, "Server address", placeholder = "https://…", keyboard = androidx.compose.ui.text.input.KeyboardType.Uri)
            VSpace(8)
            CpTextField(user, { user = it.trim() }, "User name")
            VSpace(8)
            CpTextField(pw, { pw = it }, "Password", password = true)
            VSpace(10)
            PillButton("Look there", { look(BackupSource.DAV) }, outlined = false)
        }
        VSpace(12)
        if (busy) CircularProgressIndicator(Modifier.padding(8.dp), strokeWidth = 2.dp)
        error?.let { Text(it, style = CpType.small, color = c.errorText) }
        items?.let { l ->
            if (l.isEmpty()) Quiet("No Readync backups there.", color = c.faint)
            for (i in l) {
                Row(Modifier.fillMaxWidth().clickable { picked = i }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(backupLabel(i.name), style = CpType.body, color = c.text)
                        Quiet(backupSize(i.size), color = c.faint)
                    }
                    Text("Open", style = CpType.small, color = c.accentText)
                }
                RowDivider()
            }
        }
    }
}

/**
 * Opens a sealed backup with its password, says what's in it, and puts it in place when you say
 * so. Used for a file (Import a file) and for one found in a place.
 */
@Composable
internal fun OpenBackupSheet(vm: AppViewModel, from: String, open: () -> java.io.InputStream, onClose: () -> Unit) {
    val c = Cp.colors
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<AutoBackup.Opened?>(null) }
    var keepOther by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }
    // Closed without putting it in place: its unsealed copy goes.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (!restarting) opened?.let { AutoBackup.discard(it) } } }
    BackupSheet(onClose) {
        val o = opened
        if (o == null) {
            Text("Open the backup", style = CpType.section, color = c.text)
            Quiet(from)
            VSpace(16)
            CpTextField(pw, { pw = it; error = null }, "Backup password", password = true)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton("Open", { busy = true; error = null; vm.openBackup(open, pw) { r, e -> busy = false; opened = r; error = e } }, busy = busy, enabled = pw.isNotEmpty())
            Quiet("Nothing on this phone changes until you say so.", Modifier.padding(top = 8.dp), color = c.faint)
        } else {
            val m = o.manifest
            val day = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(m.at))
            Text("Carry on from here?", style = CpType.section, color = c.text)
            Quiet("From ${m.phone}, $day, Readync ${m.app}. ${m.books} books, ${m.files} files" + (if (m.withBooks) " with the book files." else ", without the book files."))
            VSpace(8)
            Quiet("Everything on this phone is replaced by it, then Readync starts again. Sites you'd signed in to inside Readync's own browser ask you to sign in again.", color = c.faint)
            VSpace(8)
            ThreadsSwitch("Readync stays on my other phone too", "Then that phone keeps sending to your trackers and posting; this one shows everything", keepOther) { keepOther = it }
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(if (restarting) "Starting again…" else "Replace everything here", {
                busy = true; error = null
                vm.restoreOpened(o, keepOther) { e -> busy = false; if (e == null) restarting = true else error = e }
            }, busy = busy || restarting, danger = true)
        }
    }
}
