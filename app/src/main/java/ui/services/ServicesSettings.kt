package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.prithirajn.readync.Edition
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.sync.Health
import io.github.prithirajn.readync.sync.AppUpdater
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.prithirajn.readync.trackers.DeviceLink
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.PrivacySupport
import io.github.prithirajn.readync.trackers.SignInKind
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/** How often background syncs run, on which connection, quiet hours, and what to be told about. */
@Composable
internal fun SyncSettingsCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val s = state.settings
    val intervals = listOf(15, 30, 60, 180, 360)
    fun every(m: Int) = if (m < 60) "Every $m min" else if (m == 60) "Every hour" else "Every ${m / 60} hours"
    // Quiet hours: none, or common nights.
    val quiet = listOf(-1 to -1, 22 to 7, 23 to 7, 0 to 6)
    fun quietLabel(q: Pair<Int, Int>) = if (q.first < 0) "Off" else "%02d:00–%02d:00".format(q.first, q.second)
    CpCard {
        SettingLine("Sync in the background", "When the phone is online; opening the app always syncs.") {
            CpSelect(s.intervalMinutes.let { m -> intervals.minByOrNull { kotlin.math.abs(it - m) } ?: 15 }, intervals, ::every, onChange = { m ->
                vm.updateSettings { it.copy(intervalMinutes = m) }
            })
        }
        RowDivider()
        SettingLine("Wi-Fi only", "Background syncs wait for Wi-Fi. Sync now still uses any connection.") {
            CpToggle(s.wifiOnly, { on -> vm.updateSettings { it.copy(wifiOnly = on) } }, "Wi-Fi only")
        }
        RowDivider()
        SettingLine("Quiet hours", "No background syncs at night; everything catches up after.") {
            CpSelect(quiet.firstOrNull { it.first == s.quietFrom && it.second == s.quietTo } ?: quiet[0], quiet, ::quietLabel, onChange = { q ->
                vm.updateSettings { it.copy(quietFrom = q.first, quietTo = q.second) }
            })
        }
        RowDivider()
        SettingLine("Tell me when a sync fails", "Once per new problem, not every time.") {
            CpToggle(s.notifyFailures, { on -> vm.updateSettings { it.copy(notifyFailures = on) } }, "Notify on failures")
        }
        RowDivider()
        SettingLine("Tell me when I finish a book", "With a tap to rate it for your trackers.") {
            CpToggle(s.notifyFinished, { on -> vm.updateSettings { it.copy(notifyFinished = on) } }, "Notify on finished books")
        }
        RowDivider()
        SettingLine("Tell me about a different position", "When another source is further along than a book's main source. That book's trackers wait until you choose.") {
            CpToggle(s.notifyPositions, { on -> vm.updateSettings { it.copy(notifyPositions = on) } }, "Notify on different positions")
        }
        // Sources you said to always use, for every book: stop any of them here.
        if (state.trustedSources.isNotEmpty()) {
            RowDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Used without asking", style = CpType.label, color = c.text)
                Quiet("Their positions are taken for every book, even ahead of its main source.", color = c.faint)
                for (src in state.trustedSources.sorted()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(io.github.prithirajn.readync.sync.Primary.name(src), style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                        PillButton("Ask again", { vm.untrustSource(null, src) })
                    }
                }
            }
        }
        RowDivider()
        SettingLine("Auto-sync new books", "When off, new books start paused so you can pick which trackers to sync.") {
            CpToggle(s.autoEnableNewBooks, { on -> vm.updateSettings { it.copy(autoEnableNewBooks = on) } }, "Auto-sync new books")
        }
        RowDivider()
        // The app's look: Riso (printed, the default) or Highlighter (ink navy or white, marker colours).
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("Look", style = CpType.label, color = c.text)
            Text("Riso is printed paper and bright inks. Highlighter is calm ink navy, or white when your phone is in light mode, with marker colours.",
                style = CpType.small, color = c.quiet, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
            // In a sheet the context is a wrapper: find the activity under it.
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val activity = remember(ctx) {
                var x: android.content.Context? = ctx
                while (x is android.content.ContextWrapper && x !is android.app.Activity) x = x.baseContext
                x as? android.app.Activity
            }
            io.github.prithirajn.readync.ui.Segmented(
                io.github.prithirajn.readync.ui.theme.Look.Kind.entries,
                io.github.prithirajn.readync.ui.theme.Look.current,
                { it.label },
                { k -> activity?.let { io.github.prithirajn.readync.ui.theme.Look.set(it, k) } },
                Modifier.fillMaxWidth(),
            )
        }
        RowDivider()
        SettingLine(
            "Icon colour follows your book",
            "The app's icon takes the colour of the cover you're reading, changing after you leave the app. " +
                "Some home screens drop the icon when it changes; add it back from the app drawer if yours does.",
        ) {
            CpToggle(s.iconFollowsBook, { on -> vm.updateSettings { it.copy(iconFollowsBook = on) } }, "Icon colour follows your book")
        }
    }
}

@Composable
internal fun SettingLine(label: String, note: String, control: @Composable () -> Unit) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = CpType.label, color = c.text)
            Text(note, style = CpType.small, color = c.quiet, modifier = Modifier.padding(top = 2.dp))
        }
        control()
    }
}

/**
 * Two kinds of file. A full backup: everything, sign-ins included, locked with a password, and
 * restoring it replaces what's on the phone. Reading data: the library, progress, highlights,
 * ratings and tracker matches without any sign-ins, merged into whatever's on a phone, from any
 * version of the app. One Import button takes either.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupCard(vm: AppViewModel) {
    val c = Cp.colors
    var mode by remember { mutableStateOf<String?>(null) } // "save" | "restore"
    var target by remember { mutableStateOf<Uri?>(null) }
    var incoming by remember { mutableStateOf<io.github.prithirajn.readync.sync.AccountData.Read?>(null) }
    var sealed by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val day = remember { java.time.LocalDate.now() }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) { target = uri; mode = "save" }
    }
    val createData = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) { error = null; vm.exportAccountData(uri) { e -> error = e } }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; error = null
        vm.readIncoming(uri) { kind, e ->
            busy = false
            when (kind) {
                is AppViewModel.Incoming.FullBackup -> { target = uri; mode = "restore" }
                is AppViewModel.Incoming.SealedBackup -> sealed = uri
                is AppViewModel.Incoming.Data -> incoming = kind.read
                null -> error = e
            }
        }
    }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Full backup", style = CpType.label, color = c.text)
            Quiet("The same as a scheduled backup, once, to a file you choose: everything, sign-ins, photos and book files included, locked with a password. Bring it back with Import a file.")
            VSpace(10)
            PillButton("Back up to a file", { create.launch("readync-backup-$day.rdbk") })
            VSpace(18)
            Text("Reading data", style = CpType.label, color = c.text)
            Quiet("Your library, progress, highlights, ratings, reviews and tracker matches, without any sign-ins. Importing merges it into this phone (from any version of the app) and sends nothing to your trackers. Keep it private: it has your reading in it.")
            VSpace(10)
            PillButton("Export reading data", { createData.launch("readync-data-$day.json") })
            VSpace(18)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillButton(if (busy) "Reading…" else "Import a file", { if (!busy) openDoc.launch(arrayOf("*/*")) }, outlined = false)
                HSpace(10)
                Quiet("Either kind; it's told apart for you.", color = c.faint)
            }
            error?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }
        }
    }
    val ctxB = androidx.compose.ui.platform.LocalContext.current
    sealed?.let { u ->
        OpenBackupSheet(vm, "A backup file", { ctxB.contentResolver.openInputStream(u) ?: throw IllegalStateException("Couldn't read the file") }) { sealed = null }
    }
    val uri = target
    if (mode != null && uri != null) {
        BackupPasswordSheet(vm, mode == "save", uri) { mode = null; target = null }
    }
    incoming?.let { read ->
        var merging by remember(read) { mutableStateOf(false) }
        var mergeError by remember(read) { mutableStateOf<String?>(null) }
        GuardedSheet(
            dragHandle = { SheetGrip() },
            onDismissRequest = { incoming = null },
            sheetState = rememberSheetState(skipPartiallyExpanded = true),
            shape = CpShapes.sheet,
            containerColor = c.page,
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
                Text("Bring in reading data", style = CpType.section, color = c.text)
                VSpace(6)
                val when_ = read.exportedAt.takeIf { it > 0 }?.let {
                    java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))
                }
                Quiet(
                    "${read.books} book${if (read.books == 1) "" else "s"} and ${read.highlights} highlight${if (read.highlights == 1) "" else "s"}" +
                        (when_?.let { ", saved $it" } ?: "") + (read.fromVersion?.let { " by version $it" } ?: "") + ".",
                )
                if (read.newer) {
                    VSpace(6)
                    Quiet("It's from a newer version of the app: what this version doesn't know yet is left out.", color = c.faint)
                }
                VSpace(10)
                Quiet("It's merged with what's here: new books are added, books on both keep the more recent progress, and gaps (a rating, dates, a cover) are filled in. Your sign-ins and settings stay as they are, and nothing is sent to your trackers.", color = c.faint)
                mergeError?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }
                VSpace(16)
                BigButton("Merge into this phone", {
                    merging = true; mergeError = null
                    vm.mergeAccountData(read) { e -> merging = false; if (e == null) incoming = null else mergeError = e }
                }, busy = merging)
            }
        }
    }
}

/**
 * Reading history from elsewhere: a tracker's export, KOReader's reading statistics, or straight
 * from a linked tracker's shelves. Shown as a review first; nothing's brought in until you say so.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryImportCard(vm: AppViewModel) {
    val c = Cp.colors
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<io.github.prithirajn.readync.sync.HistoryImport.Plan?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "file"; error = null
        vm.readHistoryFile(uri) { p, e -> busy = null; plan = p; error = e }
    }
    val fromTrackers = remember { vm.historyTrackers() }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Import reading history", style = CpType.label, color = c.text)
            Quiet("A Goodreads, StoryGraph or Hardcover export (CSV), any other CSV of your books, KOReader's statistics.sqlite3 (in its settings folder) or a ZIP of it, or a Kindle's My Clippings.txt, up to 50 MB. With the on-device AI set up, a CSV with unfamiliar column names is worked out for you.")
            VSpace(6)
            Quiet("Books already here keep their progress, statuses, dates and stats; only a missing rating, review or dates are filled in. New books come in as history, sent to no tracker until you choose. You see what's in it before anything changes.", color = c.faint)
            VSpace(12)
            PillButton(if (busy == "file") "Reading…" else "Choose a file", { if (busy == null) pick.launch(arrayOf("*/*")) }, outlined = false)
            if (fromTrackers.isNotEmpty()) {
                VSpace(10)
                Quiet("Or straight from a linked tracker:", color = c.faint)
                VSpace(6)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (t in fromTrackers) {
                        PillButton(if (busy == t.id) "Reading…" else "From ${t.name}", {
                            if (busy == null) {
                                busy = t.id; error = null
                                vm.readHistoryFrom(t) { p, e -> busy = null; plan = p; error = e }
                            }
                        })
                    }
                }
            }
            VSpace(8)
            Quiet("StoryGraph: Manage Account › Export StoryGraph Library. Goodreads: My Books › Import and export › Export Library. Fable and Pagebound: their export, if it's a CSV.", color = c.faint)
            error?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }
        }
    }
    plan?.let { p -> HistoryPlanSheet(vm, p) { plan = null } }
}

/** Whether a Kindle's clippings file has been brought in before. */
internal fun clippingsIn(state: Snapshot) = state.historyClips.any { it.id.startsWith(CLIPPINGS_ID) }
internal const val CLIPPINGS_ID = "hist-clippings-"

/** A Kindle's own "My Clippings.txt": where to find it, and the file. In every version of Readync. */
@Composable
internal fun ClippingsCard(vm: AppViewModel) {
    val c = Cp.colors
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<io.github.prithirajn.readync.sync.HistoryImport.Plan?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; error = null
        vm.readHistoryFile(uri) { p, e -> busy = false; plan = p; error = e }
    }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Quiet("A Kindle writes every highlight and note into one file, My Clippings.txt, for sideloaded and sent books too. No Amazon sign-in is needed.")
            VSpace(10)
            Text("Where it is", style = CpType.label, color = c.text)
            Quiet("1. Connect the Kindle by USB, to a computer or to this phone.\n2. Open its “documents” folder and find “My Clippings.txt”.\n3. Copy it to this phone, or choose it straight from the Kindle.")
            VSpace(12)
            BigButton("Choose My Clippings.txt", { pick.launch(arrayOf("*/*")) }, busy = busy)
            error?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(10)
            Quiet("You see what's in it first. Highlights go onto the same books here, and a book you don't have comes in as history. Nothing is sent to your trackers. Bring in a newer copy any time: only what's new is added.", color = c.faint)
        }
    }
    plan?.let { p -> HistoryPlanSheet(vm, p) { plan = null } }
}

/** What a history file would bring in, before anything changes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryPlanSheet(vm: AppViewModel, p: io.github.prithirajn.readync.sync.HistoryImport.Plan, onClose: () -> Unit) {
    val c = Cp.colors
    var withWant by remember(p) { mutableStateOf(false) }
    var applying by remember(p) { mutableStateOf(false) }
    var applyError by remember(p) { mutableStateOf<String?>(null) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Your ${p.source.name} history", style = CpType.section, color = c.text)
            VSpace(4)
            val quotes = (p.fresh + p.fills.map { it.entry }).sumOf { it.quotes.size }
            Quiet("${p.total} book${if (p.total == 1) "" else "s"} in it" + (if (quotes > 0) ", with $quotes highlight${if (quotes == 1) "" else "s"} and notes." else "."))
            if (p.columnsByAi.isNotEmpty()) {
                VSpace(10)
                CpCard {
                    Column(Modifier.padding(16.dp)) {
                        Text("Columns worked out by the on-device AI", style = CpType.label, color = c.text)
                        Quiet("Its column names weren't ones Readync knows, so the model read a few rows. Each match was checked against the values; if one looks wrong, close this and fix that column's name in the file.", color = c.faint)
                        VSpace(8)
                        for ((field, column) in p.columnsByAi) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(field.replaceFirstChar { it.uppercase() }, style = CpType.body, color = c.textMid, modifier = Modifier.weight(1f))
                                Text("\u201C$column\u201D", style = CpType.body, color = c.text)
                            }
                        }
                    }
                }
            }
            VSpace(14)
            CpCard {
                Column(Modifier.padding(16.dp)) {
                    val byStatus = p.fresh.groupingBy { it.status?.label ?: "without a status" }.eachCount()
                    HistoryLine("New here", p.fresh.size, byStatus.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.value} ${it.key.lowercase()}" })
                    HistoryLine("Already here, gaps filled", p.fills.size,
                        p.fills.flatMap { it.adds }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.joinToString(" · ") { if (it.value == 1 && it.key == "highlights") "highlights on 1 book" else if (it.key == "highlights") "highlights on ${it.value} books" else "${it.value} ${it.key}" })
                    HistoryLine("Already here, nothing to add", p.same, null)
                    HistoryLine("Want to Read", p.wantToRead.size, if (withWant) "brought in" else "left out")
                }
            }
            if (p.wantToRead.isNotEmpty()) {
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Bring in Want to Read too", style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                    CpToggle(withWant, { withWant = it }, "Bring in Want to Read too")
                }
            }
            VSpace(12)
            Quiet("Nothing is sent to your trackers. New books show under the library as history; open one and tap Send to my trackers to sync it.", color = c.faint)
            applyError?.let { VSpace(8); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            val count = p.fresh.size + p.fills.size + (if (withWant) p.wantToRead.size else 0)
            BigButton(if (count == 0) "Nothing to bring in" else "Bring in $count book${if (count == 1) "" else "s"}", {
                applying = true; applyError = null
                vm.applyHistory(p, withWant) { e -> applying = false; if (e == null) onClose() else applyError = e }
            }, busy = applying, enabled = count > 0)
        }
    }
}

@Composable
internal fun HistoryLine(label: String, count: Int, detail: String?) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(label, style = CpType.body, color = c.text)
            detail?.takeIf { it.isNotBlank() && count > 0 }?.let { Quiet(it, color = c.faint) }
        }
        Text(count.toString(), style = CpType.bodyStrong, color = if (count > 0) c.text else c.faint)
    }
}

/**
 * The on-device model for the AI helpers: a ".litertlm" model (Gemma, Qwen, Llama, Phi…),
 * downloaded here or chosen from the phone, run on the phone with Google's LiteRT-LM.
 */
@Composable
internal fun OnDeviceAiCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = LocalContext.current
    var model by remember { mutableStateOf(vm.aiModel()) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val supported = remember { io.github.prithirajn.readync.ai.LocalModel.supported() }
    // A download running in the background (it outlives this screen): shown here, and its ending said once.
    val dlState = io.github.prithirajn.readync.ai.ModelDownload.state.collectAsState()
    val dl = dlState.value
    LaunchedEffect(dl?.done, dl?.error) {
        val d = dl ?: return@LaunchedEffect
        if (d.done) {
            model = vm.aiModel(); choosing = false
            vm.notify("On-device AI is ready", d.name)
            io.github.prithirajn.readync.ai.ModelDownload.clear()
        } else if (d.error != null) {
            error = d.error
            io.github.prithirajn.readync.ai.ModelDownload.clear()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) cur.getString(0) else null
            }
        }.getOrNull() ?: "model.litertlm"
        error = null
        progress = 0f
        working = "Adding $name"
        vm.installModel(uri, name, { p -> progress = p }) { e ->
            progress = null; working = null
            error = e
            model = vm.aiModel()
            if (e == null) choosing = false
        }
    }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Quiet("A small language model running on this phone: it suggests matches the app isn't sure of, tidies descriptions, sums up your highlights, drafts reviews, finds passages on page photos and answers questions about your reading. Everything stays on the phone, and nothing it writes is sent anywhere until you choose to.")
            VSpace(10)
            val m = model
            when {
                !supported -> Quiet("This phone's processor can't run the on-device model (it needs a 64-bit phone).", color = c.errorText)
                dl != null && !dl.done && dl.error == null -> {
                    Text("Downloading ${dl.name}… " + (dl.progress?.let { "${(it * 100).toInt()}%" } ?: "starting"), style = CpType.small, color = c.accentText)
                    VSpace(6)
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { dl.progress ?: 0f }, modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.divider,
                    )
                    VSpace(6)
                    Quiet("It carries on while you use the rest of the app, or leave it: the notification shows how far it's got. If the network drops, it picks up where it stopped.", color = c.faint)
                    VSpace(8)
                    PillButton("Stop the download", { io.github.prithirajn.readync.ai.ModelDownload.stop(context) }, danger = true)
                }
                progress != null -> {
                    Text("${working ?: "Getting the model"}… ${((progress ?: 0f) * 100).toInt()}%", style = CpType.small, color = c.accentText)
                    VSpace(4)
                    Quiet("Keep the app open. Then it's loaded once to check it runs on this phone.", color = c.faint)
                }
                m != null && !choosing -> {
                    Text(m.first, style = CpType.bodyStrong, color = c.text)
                    Quiet("%.1f GB · on this phone".format(java.util.Locale.US, m.second / 1_000_000_000.0), color = c.faint)
                    VSpace(10)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Use another model", { choosing = true })
                        PillButton("Remove", { removing = true }, danger = true)
                    }
                }
                else -> {
                    Text("Choose a model", style = CpType.bodyStrong, color = c.text)
                    val ram = remember { io.github.prithirajn.readync.ai.LocalModel.phoneRamGb(context) }
                    val best = remember { io.github.prithirajn.readync.ai.LocalModel.recommended(context) }
                    Quiet("This phone has $ram GB of memory: ${best.name} is the best it can run well.", color = c.faint)
                    VSpace(6)
                    for (choice in io.github.prithirajn.readync.ai.LocalModel.catalog) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                Text("${choice.name} · ${choice.size}", style = CpType.body, color = c.text)
                                if (choice == best) Text("Recommended for this phone", style = CpType.small, color = c.accentText)
                                else if (choice.minRamGb > ram) Text("Needs ${choice.minRamGb} GB of memory; may not run here", style = CpType.small, color = c.errorText)
                                Quiet(choice.note, color = c.faint)
                            }
                            PillButton("Get", {
                                error = null
                                vm.downloadModel(choice)
                            }, outlined = false)
                        }
                    }
                    VSpace(8)
                    Quiet("Any .litertlm model works (Llama, Phi, DeepSeek and more are on Hugging Face's litert-community). Download one in your browser, then choose the file.", color = c.faint)
                    VSpace(8)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Choose a model file", { pick.launch(arrayOf("*/*")) })
                        PillButton("Browse models", { openLink(context, "https://huggingface.co/litert-community") })
                        if (m != null) PillButton("Keep ${m.first}", { choosing = false })
                    }
                }
            }
            error?.let { e ->
                VSpace(8)
                Text(e, style = CpType.small, color = c.errorText)
                // A model behind a licence: its page, to accept and download in the browser.
                io.github.prithirajn.readync.ai.LocalModel.catalog.firstOrNull { e.startsWith(it.name) }?.let { ch ->
                    VSpace(6)
                    PillButton("Open ${ch.name}'s page", { openLink(context, ch.page) })
                }
            }
            if (m != null) {
                VSpace(10)
                RowDivider()
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Suggest unsure matches", style = CpType.body, color = c.text)
                        Quiet("When a sync can't tell which listing is the book, the AI picks one for you to accept on the book.", color = c.faint)
                    }
                    CpToggle(state.settings.aiMatching, { on -> vm.updateSettings { it.copy(aiMatching = on) } }, "Suggest unsure matches")
                }
            }
        }
    }
    if (removing) {
        ConfirmSheet(
            title = "Remove the on-device model?",
            body = "The model file is deleted from the app. The AI helpers are hidden until you add one again.",
            action = "Remove",
            onConfirm = { vm.removeModel { model = null } },
            onClose = { removing = false },
        )
    }
}

/** Opens Obtainium ready to add this app's repo; if Obtainium isn't installed, its download page. */
internal fun openObtainium(context: android.content.Context, repo: String) = openObtainiumLink(context, AppUpdater.updateLink(repo))

internal fun openObtainiumLink(context: android.content.Context, link: String) {
    val add = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(add)
    } catch (e: android.content.ActivityNotFoundException) {
        openLink(context, AppUpdater.OBTAINIUM_DOWNLOAD)
    }
}

internal fun openLink(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
internal fun AppUpdateCard(vm: AppViewModel, state: Snapshot, appVersion: String) {
    val c = Cp.colors
    val context = LocalContext.current
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<AppUpdater.CheckResult?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var token by remember(state.settings.githubToken) { mutableStateOf(state.settings.githubToken.orEmpty()) }
    var repo by remember(state.settings.githubRepo) { mutableStateOf(state.settings.githubRepo ?: AppUpdater.DEFAULT_REPO) }

    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Current version: v$appVersion", style = CpType.bodyStrong, color = c.text)
            VSpace(4)
            Quiet("Updates install through Obtainium, a free app that installs and updates apps from GitHub releases. Add this app there once (Set up in Obtainium); it then notifies you and installs each new version.", color = c.faint)
            if (Edition.playBooks && !Edition.full) {
                VSpace(4)
                Quiet("This is the Play Books version. Keep it updated from here or Obtainium: the main Readync.apk installs over it too, but without the Play Books features.", color = c.faint)
            }
            VSpace(4)
            Quiet(if (state.settings.githubToken.isNullOrBlank()) "Check for update looks at your GitHub repository's releases (a private one needs a GitHub token)." else "Checking $repo with your GitHub token.")
            VSpace(12)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton("Check for update", {
                    checking = true
                    result = null
                    scope.launch(Dispatchers.IO) {
                        val res = AppUpdater.checkUpdate(repo, token.takeIf { it.isNotBlank() }, appVersion)
                        if (res is AppUpdater.CheckResult.Available) io.github.prithirajn.readync.sync.UpdateNotice.remember(context, res.release.versionName, res.release.notes)
                        withContext(Dispatchers.Main) {
                            checking = false
                            result = res
                        }
                    }
                }, busy = checking)
                BigButton("Set up in Obtainium", { openObtainium(context, repo) }, filled = false)
                PillButton(if (showSettings) "Hide GitHub token" else "GitHub token", { showSettings = !showSettings })
            }
            VSpace(8)
            var tell by remember { mutableStateOf(io.github.prithirajn.readync.sync.UpdateNotice.on(context)) }
            ThreadsSwitch("Tell me about new versions", "A notification and a popup when a new version is out, once each", tell) {
                tell = it; io.github.prithirajn.readync.sync.UpdateNotice.set(context, it)
            }

            if (showSettings) {
                VSpace(12)
                CpTextField(
                    repo,
                    { repo = it; vm.updateSettings { s -> s.copy(githubRepo = it.trim().ifEmpty { null }) } },
                    "Repository",
                    placeholder = "owner/repo",
                )
                VSpace(8)
                CpTextField(
                    token,
                    { token = it; vm.updateSettings { s -> s.copy(githubToken = it.trim().ifEmpty { null }) } },
                    "GitHub Personal Access Token",
                    placeholder = "ghp_...",
                    mono = true,
                )
                VSpace(4)
                Quiet("A fine-grained token with 'Contents: Read' access to your private repository, for checking here. Obtainium needs the same token in its own settings (GitHub source).", color = c.faint)
            }

            result?.let { res ->
                VSpace(12)
                when (res) {
                    is AppUpdater.CheckResult.Available -> {
                        Text("New version available: ${res.release.tagName}", style = CpType.bodyStrong, color = c.accentText)
                        if (res.release.notes.isNotBlank()) {
                            VSpace(4)
                            Quiet(res.release.notes.take(300), maxLines = 4)
                        }
                        VSpace(8)
                        // Installed by Obtainium (or by hand from the release page): this app doesn't
                        // install apps itself, which keeps Play Protect from flagging it.
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Update with Obtainium", { openObtainium(context, repo) }, outlined = false)
                            PillButton("Release page", { openLink(context, AppUpdater.updatePage(repo)) })
                        }
                    }
                    is AppUpdater.CheckResult.UpToDate -> {
                        Text("You're on the latest version (v${res.currentVersion}).", style = CpType.body, color = c.accentText)
                    }
                    is AppUpdater.CheckResult.Error -> {
                        Text(res.message, style = CpType.small, color = c.error)
                    }
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupPasswordSheet(vm: AppViewModel, saving: Boolean, uri: Uri, onClose: () -> Unit) {
    val c = Cp.colors
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var keepOther by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text(if (saving) "Lock the backup" else "Restore from backup", style = CpType.section, color = c.text)
            Quiet(
                if (saving) "Choose a password. Without it the file can't be opened, by anyone, including you."
                else "Enter the backup's password. Everything here is replaced by what's in the file.",
            )
            VSpace(16)
            CpTextField(password, { password = it }, "Password", password = true)
            if (saving) {
                VSpace(10)
                CpTextField(again, { again = it }, "Same password again", password = true)
            } else {
                // Moving phones (the usual), or Readync on both: then only the other one sends, so nothing goes twice.
                VSpace(8)
                ThreadsSwitch("Readync stays on my other phone too", "Then that phone keeps sending to your trackers and posting; this one shows everything", keepOther) { keepOther = it }
            }
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                if (saving) "Save backup" else "Restore",
                onClick = {
                    if (saving && password != again) { error = "The passwords don't match"; return@BigButton }
                    busy = true; error = null
                    val done: (String?) -> Unit = { e -> busy = false; if (e == null) onClose() else error = e }
                    if (saving) vm.exportBackup(uri, password, done) else vm.restoreBackup(uri, password, keepOther, done)
                },
                busy = busy,
                enabled = password.length >= 6,
                danger = !saving,
                filled = saving,
            )
            Quiet("At least 6 characters.", Modifier.padding(top = 8.dp), color = c.faint)
        }
    }
}
