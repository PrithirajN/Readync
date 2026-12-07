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

/**
 * Mihon: its backup folder, what was read from it, and MangaUpdates for chapter-by-chapter
 * tracking beside the volumes your book trackers get.
 */
@Composable
internal fun MihonCard(
    vm: AppViewModel, state: Snapshot, onRemove: () -> Unit, onLinkMu: () -> Unit, onRemoveMu: () -> Unit,
    onLinkAl: () -> Unit, onRemoveAl: () -> Unit,
) {
    val c = Cp.colors
    val m = state.mihon
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.setMihonFolder(it) } }
    Quiet("Manga become volumes (\u201CChainsaw Man, Vol. 5\u201D at 49%), using MangaDex to know which chapters each volume holds. Western comics are counted by the collected volume that holds each issue (\u201CSaga, Vol. 9\u201D), as trackers list them.", color = c.faint)
    VSpace(12)
    SectionTitle("Log it yourself")
    VSpace(8)
    LoggedCard(vm, state)
    VSpace(16)
    SectionTitle("From any device")
    VSpace(8)
    AniListCard(vm, state, onLinkAl, onRemoveAl)
    VSpace(10)
    MalCard(vm, state)
    VSpace(16)
    SectionTitle("On this phone")
    VSpace(8)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (m == null) {
                Quiet("Mihon on this phone? Its automatic backups also say the page you're on, so a chapter you're part-way through counts too. (Reading on another device? AniList above covers it.)")
                VSpace(10)
                Text("In Mihon first:", style = CpType.label, color = c.text)
                Quiet("More \u2192 Settings \u2192 Data and storage: set a storage location, and Automatic backups to daily (or more often).")
                VSpace(12)
                PillButton("Choose Mihon's backup folder", { pick.launch(null) })
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Mihon", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("Mihon", style = CpType.bodyStrong, color = c.text)
                        Quiet(m.backupName ?: "No backup read yet", maxLines = 1)
                        val err = state.mihonError
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 3)
                        else if (m.backupAt > 0) AnimatedQuiet("Backup made ${ago(m.backupAt * 1000)}", color = c.faint, maxLines = 1)
                    }
                    Health.mihon(state)?.let { h -> HealthLight(h) { vm.checkMihon() } }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Change folder", { pick.launch(null) })
                    PillButton("Disconnect", onRemove, danger = true)
                }
                VSpace(10)
                Quiet("Series you've read in the last six weeks are kept in step. A volume you've finished comes in as Finished; your reader's own places aren't changed.", color = c.faint)
            }
        }
    }
    VSpace(16)
    SectionTitle("Chapter tracker")
    VSpace(8)
    CpCard {
        val mu = state.mangaUpdates
        Column(Modifier.padding(16.dp)) {
            if (mu == null) {
                Quiet("MangaUpdates keeps your place by chapter. Link it and the chapter you've reached (in Mihon here, or on AniList) goes to your Reading list there, beside the volumes your book trackers get.")
                VSpace(12)
                PillButton("Link MangaUpdates", onLinkMu)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("MangaUpdates", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(mu.username, style = CpType.bodyStrong, color = c.text)
                        Quiet("MangaUpdates \u00B7 ${state.muSent.size} series sent", maxLines = 1)
                        state.mangaUpdatesError?.let { AnimatedQuiet(it, color = c.errorText, maxLines = 2) }
                    }
                    Health.mangaUpdates(state)?.let { h -> HealthLight(h) {} }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.mangaUpdatesError != null) PillButton("Sign in again", onLinkMu)
                    PillButton("Disconnect", onRemoveMu, danger = true)
                }
            }
        }
    }
    VSpace(10)
    MangaDexCard(vm, state)
    if (state.comicMaps.isNotEmpty()) {
        VSpace(16)
        SectionTitle("Comics as volumes")
        VSpace(8)
        ComicVolumesCard(vm, state)
    }
}

/** How "1, 2, 3, 5, 6" reads: "#1–3, #5–6". */
internal fun issueRanges(issues: List<Double>): String {
    val out = ArrayList<String>()
    var start: Double? = null
    var prev: Double? = null
    fun lab(n: Double) = io.github.prithirajn.readync.sync.ComicIssues.label(n)
    fun flush() { val a = start ?: return; val b = prev!!; out += if (a == b) "#${lab(a)}" else "#${lab(a)}\u2013${lab(b)}" }
    for (n in issues.sorted()) {
        if (prev != null && n - prev <= 1.0 + 1e-6) { prev = n; continue }
        flush(); start = n; prev = n
    }
    flush()
    return out.joinToString(", ")
}

/**
 * Each comic you're reading and how its issues are bundled into volumes: from Hardcover's own
 * volumes when they say which issues they collect, else an estimate you can change.
 */
@Composable
internal fun ComicVolumesCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var editingVolumes by remember { mutableStateOf<String?>(null) }
    editingVolumes?.let { k -> ComicVolumesSheet(vm, state, k) { editingVolumes = null } }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Quiet("Single issues are counted toward the collected volume that holds them, the way book trackers list comics. When Hardcover's or Seekquel's volumes say which issues they collect (\u201CCollects #1\u20136\u201D), that's used; otherwise six issues a volume, the usual trade paperback. You can set each volume's issues yourself.", color = c.faint)
            for ((key, m) in state.comicMaps.entries.sortedBy { it.value.title.lowercase() }) {
                VSpace(12)
                RowDivider()
                VSpace(12)
                val custom = state.comicPerVolume[key]
                Text(m.title, style = CpType.bodyStrong, color = c.text)
                Quiet(
                    when {
                        state.comicCustom[key] != null -> "Set by you \u00B7 ${state.comicCustom[key]!!.volumes.size} volume${if (state.comicCustom[key]!!.volumes.size == 1) "" else "s"}, later ones the same size"
                        custom != null -> "Your setting: $custom issues a volume"
                        m.exact -> "From ${io.github.prithirajn.readync.source.ComicCollections.sourceName(m)} \u00B7 ${m.volumes.size} volume${if (m.volumes.size == 1) "" else "s"}"
                        else -> "Estimated: ${m.perVolume ?: 6} issues a volume"
                    },
                    color = c.faint,
                    maxLines = 1,
                )
                val shown = m.volumes.takeLast(3)
                Quiet(shown.joinToString("  \u00B7  ") { "Vol. ${it.number}: ${issueRanges(it.issues)}" }, maxLines = 2)
                VSpace(8)
                PillButton(if (state.comicCustom[key] != null) "Edit volumes (yours)" else "Set which issues each volume holds", { editingVolumes = key })
                if (state.comicCustom[key] != null) {
                    // Nothing more: your volumes, carried on at your last one's size.
                } else if (m.exact && custom == null) {
                    m.lastIssue?.let { Quiet("Issues after #${io.github.prithirajn.readync.sync.ComicIssues.label(it)} count singly until their volume is out.", color = c.faint) }
                    VSpace(8)
                    PillButton("Set issues a volume myself", { vm.setComicPerVolume(key, m.volumes.firstOrNull()?.issues?.size ?: 6) })
                } else {
                    VSpace(8)
                    val per = custom ?: m.perVolume ?: 6
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("\u2212", { if (per > 1) vm.setComicPerVolume(key, per - 1) })
                        Text("$per a volume", style = CpType.label, color = c.text)
                        PillButton("+", { if (per < 50) vm.setComicPerVolume(key, per + 1) })
                        if (custom != null) PillButton("Reset", { vm.setComicPerVolume(key, null) })
                    }
                }
            }
        }
    }
}

/**
 * Manga and comics you log by hand: read on a device the app can't see, tell it the chapter or
 * issue (and the page), and the volume follows. "Done" when you finish the one you're in.
 */
@Composable
internal fun LoggedCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (state.logged.isEmpty()) {
                Quiet("Reading in Mihon on another device? Note the chapter or issue you're on here (and the page, if you're part-way), and the volume it's in is worked out and sent to your trackers.")
                VSpace(12)
            }
            for ((key, l) in state.logged.entries.sortedByDescending { it.value.loggedAt }) {
                val what = (if (l.comic) "Issue #" else "Chapter ") + io.github.prithirajn.readync.sync.ComicIssues.label(l.at)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).bouncyClickable(CpShapes.card, onClickLabel = "Change") { editing = key }) {
                        Text(l.title, style = CpType.bodyStrong, color = c.text, maxLines = 1)
                        Quiet(what + (if (l.finished) " \u00B7 finished" else " \u00B7 page ${l.page}") + " \u00B7 ${ago(l.loggedAt * 1000)}", maxLines = 1)
                    }
                    if (!l.finished) PillButton("Done", { vm.logNext(key) })
                }
                VSpace(10)
            }
            PillButton("Log reading", { adding = true })
        }
    }
    if (adding) LogReadingSheet(vm, state, null, onClose = { adding = false })
    editing?.let { k -> LogReadingSheet(vm, state, k, onClose = { editing = null }) }
}

/**
 * Which issues each volume of a comic holds, set by you: a first and last issue per volume. Starts
 * from what the app has now (a tracker's volumes or the estimate); volumes after your last one are
 * taken to be the same size.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComicVolumesSheet(vm: AppViewModel, state: Snapshot, key: String, comic: Boolean = true, onClose: () -> Unit) {
    val c = Cp.colors
    // A manga's volumes are chapters; shown the same way.
    val start = state.comicCustom[key] ?: state.comicMaps[key] ?: state.mangaMaps[key]?.let { m ->
        io.github.prithirajn.readync.source.ComicCollections.Map(m.title, m.volumes.map { v -> io.github.prithirajn.readync.source.ComicCollections.Volume(v.number, v.chapters.map { it.number }) }, m.source, m.at)
    }
    val lab = { n: Double -> io.github.prithirajn.readync.sync.ComicIssues.label(n) }
    val rows = remember {
        androidx.compose.runtime.mutableStateListOf<Pair<String, String>>().apply {
            val vs = start?.volumes.orEmpty().take(40)
            if (vs.isEmpty()) add(if (comic) "1" to "6" else "1" to "9") else vs.forEach { v -> add(lab(v.issues.min()) to lab(v.issues.max())) }
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text(start?.title?.takeIf { it.isNotBlank() } ?: "Volumes", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet(if (comic) "Which single issues each collected volume holds (it's on the volume's back cover or contents page: \u201CCollects #1\u20136\u201D). Volumes after your last one are taken to be the same size."
                else "Which chapters each volume holds (on the volume's contents page). Volumes after your last one are taken to be the same size.", color = c.faint)
            VSpace(14)
            rows.forEachIndexed { i, (a, b) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Vol. ${i + 1}", style = CpType.label, color = c.text, modifier = Modifier.width(56.dp))
                    Box(Modifier.weight(1f)) { CpTextField(a, { v -> rows[i] = v.filter { ch -> ch.isDigit() || ch == '.' } to rows[i].second; error = null }, if (comic) "From #" else "From ch.") }
                    Box(Modifier.weight(1f)) { CpTextField(b, { v -> rows[i] = rows[i].first to v.filter { ch -> ch.isDigit() || ch == '.' }; error = null }, if (comic) "To #" else "To ch.") }
                }
                VSpace(8)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Add a volume", {
                    // The next one: starting after the last, the same size.
                    val last = rows.lastOrNull()
                    val lo = last?.first?.toDoubleOrNull(); val hi = last?.second?.toDoubleOrNull()
                    if (lo != null && hi != null) rows.add(lab(hi + 1) to lab(hi + 1 + (hi - lo))) else rows.add("" to "")
                })
                if (rows.size > 1) PillButton("Remove last", { rows.removeAt(rows.lastIndex) })
            }
            error?.let { VSpace(8); Quiet(it, color = c.errorText) }
            VSpace(16)
            BigButton("Save", {
                val ranges = rows.map { (a, b) -> (a.toDoubleOrNull() ?: -1.0) to (b.toDoubleOrNull() ?: -1.0) }
                vm.setComicVolumes(key, ranges) { e -> if (e == null) onClose() else error = e }
            })
            if (state.comicCustom[key] != null) {
                VSpace(10)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PillButton(if (comic) "Use the trackers' volumes again" else "Use MangaDex's volumes again", { vm.setComicVolumes(key, null); onClose() })
                }
            }
        }
    }
}

/**
 * AniList: the bridge from Mihon on another device. Mihon there sends each chapter to AniList;
 * your list is read here. Chapters read in Mihon on this phone go back to it.
 */
@Composable
internal fun AniListCard(vm: AppViewModel, state: Snapshot, onLink: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val a = state.anilist
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (a == null) {
                Quiet("Read in Mihon on a tablet or another phone? No plugin needed: link AniList in Mihon there (More \u2192 Settings \u2192 Tracking), and link the same AniList here. Each chapter Mihon sends to AniList reaches your book trackers as volumes and issues.")
                VSpace(12)
                PillButton("Link AniList", onLink)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("AniList", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(a.name, style = CpType.bodyStrong, color = c.text)
                        Quiet("AniList" + (state.alSent.size.takeIf { it > 0 }?.let { " \u00B7 $it series sent" } ?: ""), maxLines = 1)
                        val err = state.anilistError
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 3)
                        else state.anilistOkAt.takeIf { it > 0 }?.let { AnimatedQuiet("List read ${ago(it)}", color = c.faint, maxLines = 1) }
                    }
                    Health.anilist(state)?.let { h -> HealthLight(h) { vm.checkAniList() } }
                }
                VSpace(12)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read my AniList list", style = CpType.body, color = c.text)
                        Quiet("What you read on other devices", color = c.faint)
                    }
                    CpToggle(a.read, { vm.setAniListOptions(read = it) }, "Read my AniList list")
                }
                VSpace(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Send chapters to AniList", style = CpType.body, color = c.text)
                        Quiet("Read in Mihon on this phone; never moves you back", color = c.faint)
                    }
                    CpToggle(a.send, { vm.setAniListOptions(send = it) }, "Send chapters to AniList")
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.anilistError != null) PillButton("Sign in again", onLink)
                    PillButton("Disconnect", onRemove, danger = true)
                }
            }
        }
    }
}

/**
 * MyAnimeList: your manga list read here, and chapters read here sent there (like AniList). Linking
 * and disconnecting live in the card itself.
 */
@Composable
internal fun MalCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val a = state.mal
    var linking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (a == null) {
                Quiet("Keep your manga on MyAnimeList? Link it: your MAL list (chapters read in Mihon or MAL's apps anywhere) reaches your book trackers as volumes, and chapters read here go to MAL.")
                VSpace(12)
                PillButton("Link MyAnimeList", { linking = true })
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("MyAnimeList", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(a.name, style = CpType.bodyStrong, color = c.text)
                        Quiet("MyAnimeList" + (state.malSent.size.takeIf { it > 0 }?.let { " \u00B7 $it series sent" } ?: ""), maxLines = 1)
                        val err = state.malError
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 3)
                        else state.malOkAt.takeIf { it > 0 }?.let { AnimatedQuiet("List read ${ago(it)}", color = c.faint, maxLines = 1) }
                    }
                    Health.mal(state)?.let { h -> HealthLight(h) { vm.checkMal() } }
                }
                VSpace(12)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read my MyAnimeList list", style = CpType.body, color = c.text)
                        Quiet("What you read on other devices", color = c.faint)
                    }
                    CpToggle(a.read, { vm.setMalOptions(read = it) }, "Read my MyAnimeList list")
                }
                VSpace(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Send chapters to MyAnimeList", style = CpType.body, color = c.text)
                        Quiet("Read here (Mihon on this phone, or AniList); never moves you back", color = c.faint)
                    }
                    CpToggle(a.send, { vm.setMalOptions(send = it) }, "Send chapters to MyAnimeList")
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.malError != null) PillButton("Sign in again", { linking = true })
                    PillButton("Disconnect", { removing = true }, danger = true)
                }
            }
        }
    }
    if (linking) MalSheet(vm, state) { linking = false }
    if (removing) ConfirmSheet(
        title = "Disconnect MyAnimeList?",
        body = "Your MAL list stops being read here, and chapters stop going there. Nothing is changed on MyAnimeList; your volumes remain in your library.",
        action = "Disconnect",
        onConfirm = { vm.removeMal() },
        onClose = { removing = false },
    )
}

/** Linking MyAnimeList: MAL gives each app its own client, so you register one once, then sign in on MAL's own page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MalSheet(vm: AppViewModel, state: Snapshot, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var clientId by remember { mutableStateOf(state.malClientId ?: state.mal?.clientId.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<Pair<String, String>?>(null) } // verifier, state
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Link MyAnimeList", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet("MyAnimeList gives every app its own key. Make one for ${io.github.prithirajn.readync.Edition.name} once; it takes a minute.")
            VSpace(14)
            Text("1. On myanimelist.net: Account Settings \u2192 API \u2192 Create ID", style = CpType.label, color = c.text)
            VSpace(4)
            Quiet("App Type: other. App Name: ${io.github.prithirajn.readync.Edition.name}. App Redirect URL: the one below. Fill the rest as you like, agree, and submit.")
            VSpace(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(io.github.prithirajn.readync.source.MyAnimeList.REDIRECT, style = CpType.small, color = c.textMid, modifier = Modifier.weight(1f))
                PillButton("Copy", {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Redirect URL", io.github.prithirajn.readync.source.MyAnimeList.REDIRECT))
                    said = "Redirect URL copied."
                })
            }
            VSpace(4)
            PillButton("Open MyAnimeList's API page", {
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://myanimelist.net/apiconfig"))) }
            })
            said?.let { VSpace(6); AnimatedQuiet(it, color = c.faint) }
            VSpace(14)
            Text("2. The app's Client ID", style = CpType.label, color = c.text)
            VSpace(6)
            CpTextField(clientId, { v -> clientId = v.trim(); error = null }, "Client ID")
            VSpace(12)
            BigButton(
                if (busy) "Checking\u2026" else "3. Sign in on MyAnimeList",
                { vm.setMalClient(clientId); web = io.github.prithirajn.readync.source.MyAnimeList.newVerifier() to io.github.prithirajn.readync.trackers.randomUrlSafe(12) },
                busy = busy,
                enabled = clientId.length >= 16 && !busy,
            )
            error?.let { VSpace(8); Quiet(it, color = c.errorText) }
        }
    }
    web?.let { (verifier, st) ->
        MalWebDialog(
            url = io.github.prithirajn.readync.source.MyAnimeList.authorizeUrl(clientId, verifier, st),
            onCode = { code, back ->
                web = null
                if (back != null && back != st) { error = "The sign-in came back for another request; try again." } else {
                    busy = true; error = null
                    vm.linkMal(clientId, code, verifier) { e -> busy = false; if (e == null) onClose() else error = e }
                }
            },
            onClose = { web = null },
        )
    }
}

/** MAL's sign-in and allow page; the code it sends to the redirect URL is caught. */
@Composable
internal fun MalWebDialog(url: String, onCode: (String, String?) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var done by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to MyAnimeList", style = CpType.bodyStrong, color = c.text)
                    Quiet("Then tap Allow")
                }
                PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        fun check(u: String?): Boolean {
                            val got = u?.let { io.github.prithirajn.readync.source.MyAnimeList.codeFrom(it) } ?: return false
                            if (!done) { done = true; onCode(got.first, got.second) }
                            return true
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean = check(request?.url?.toString())
                            override fun onPageStarted(view: WebView?, u: String?, favicon: android.graphics.Bitmap?) { if (check(u)) view?.stopLoading() }
                        }
                        loadUrl(url)
                    }
                },
            )
        }
    }
}

/**
 * Linking AniList: AniList gives each app its own client, so you register one (two fields, once),
 * then sign in on AniList's own page. The token AniList shows is caught; pasting it works too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AniListSheet(vm: AppViewModel, state: Snapshot, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var clientId by remember { mutableStateOf(state.anilistClientId ?: state.anilist?.clientId.orEmpty()) }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    fun link(t: String) {
        busy = true; error = null
        vm.linkAniList(t) { e -> busy = false; if (e == null) onClose() else error = e }
    }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link AniList", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet("AniList gives every app its own key. Make one for ${io.github.prithirajn.readync.Edition.name} once; it takes a minute.")
            VSpace(14)
            Text("1. On anilist.co: Settings \u2192 Developer \u2192 Create New Client", style = CpType.label, color = c.text)
            VSpace(4)
            Quiet("Name: ${io.github.prithirajn.readync.Edition.name}. Redirect URL: the one below. Save.")
            VSpace(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(io.github.prithirajn.readync.source.AniList.PIN_REDIRECT, style = CpType.small, color = c.textMid, modifier = Modifier.weight(1f))
                PillButton("Copy", {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Redirect URL", io.github.prithirajn.readync.source.AniList.PIN_REDIRECT))
                    said = "Redirect URL copied."
                })
            }
            VSpace(4)
            PillButton("Open AniList's developer page", {
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://anilist.co/settings/developer"))) }
            })
            said?.let { VSpace(6); AnimatedQuiet(it, color = c.faint) }
            VSpace(14)
            Text("2. The client's ID (a number)", style = CpType.label, color = c.text)
            VSpace(6)
            CpTextField(clientId, { v -> clientId = v.filter { it.isDigit() }; error = null }, "Client ID")
            VSpace(12)
            BigButton(
                if (busy) "Checking\u2026" else "3. Sign in on AniList",
                { vm.setAniListClient(clientId); web = true },
                busy = busy,
                enabled = clientId.isNotBlank() && !busy,
            )
            error?.let { VSpace(8); Quiet(it, color = c.errorText) }
            VSpace(18)
            Quiet("Or paste the token AniList showed you:", color = c.faint)
            VSpace(6)
            CpTextField(token, { token = it.trim(); error = null }, "Token")
            VSpace(8)
            PillButton("Use this token", { if (token.isNotBlank() && !busy) link(token) })
        }
    }
    if (web) AniListWebDialog(
        url = io.github.prithirajn.readync.source.AniList.authorizeUrl(clientId),
        onToken = { t -> web = false; link(t) },
        onClose = { web = false },
    )
}

/** AniList's own sign-in and allow page; the token it then shows (or redirects with) is caught. */
@Composable
internal fun AniListWebDialog(url: String, onToken: (String) -> Unit, onClose: () -> Unit) {
    val c = Cp.colors
    var done by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        Column(Modifier.fillMaxSize().background(c.page).fullScreenSafe()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sign in to AniList", style = CpType.bodyStrong, color = c.text)
                    Quiet("Then tap Authorize")
                }
                PillButton("Close", onClose)
            }
            AndroidView(
                onRelease = { Webs.release(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    Webs.make(ctx).apply {
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        fun take(t: String?): Boolean {
                            val tok = t?.trim()?.takeIf { io.github.prithirajn.readync.source.AniList.looksLikeToken(it) } ?: return false
                            if (!done) { done = true; onToken(tok) }
                            return true
                        }
                        fun check(u: String?): Boolean = take(u?.let { io.github.prithirajn.readync.source.AniList.tokenFrom(it) })
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean =
                                check(request?.url?.toString())
                            override fun onPageStarted(view: WebView?, u: String?, favicon: android.graphics.Bitmap?) {
                                if (check(u)) view?.stopLoading()
                            }
                            override fun onPageFinished(view: WebView?, u: String?) {
                                if (check(u) || u?.startsWith(io.github.prithirajn.readync.source.AniList.PIN_REDIRECT) != true) return
                                // The token page fills its box after loading; look a few times.
                                fun look(left: Int) {
                                    view?.evaluateJavascript("(function(){var t=document.querySelector('textarea');return t?t.value:''})()") { raw ->
                                        val v = raw?.trim('"')?.replace("\\n", "")
                                        if (!take(v) && left > 0) view.postDelayed({ look(left - 1) }, 500)
                                    }
                                }
                                look(10)
                            }
                        }
                        loadUrl(url)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MangaUpdatesSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link MangaUpdates", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet("Your MangaUpdates (Baka-Updates) username and password. The password is only used to sign in; just the session is kept, encrypted.")
            VSpace(14)
            CpTextField(user, { user = it; error = null }, "Username")
            VSpace(10)
            CpTextField(pass, { pass = it; error = null }, "Password", password = true)
            error?.let { VSpace(8); Quiet(it, color = c.errorText) }
            VSpace(14)
            BigButton(
                if (busy) "Signing in\u2026" else "Link",
                {
                    busy = true
                    vm.linkMangaUpdates(user, pass) { e -> busy = false; if (e == null) onClose() else error = e }
                },
                busy = busy,
                enabled = user.isNotBlank() && pass.isNotBlank() && !busy,
            )
        }
    }
}

/** MangaDex: chapters read here marked read there, the series followed. Linked with a personal API client. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MangaDexCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val md = io.github.prithirajn.readync.source.MangaDexAccount
    val a = md.of(state)
    var linking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (a == null) {
                Quiet("Read on MangaDex too? Link it and the chapters you reach here are marked read there, with the series followed and set to Reading. Never marks anything unread.")
                VSpace(12)
                PillButton("Link MangaDex", { linking = true })
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("MangaDex", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(a.user, style = CpType.bodyStrong, color = c.text)
                        Quiet("MangaDex" + (md.sentCount(state).takeIf { it > 0 }?.let { " \u00B7 $it series sent" } ?: ""), maxLines = 1)
                        if (a.error != null) AnimatedQuiet(a.error, color = c.errorText, maxLines = 2)
                        else a.okAt.takeIf { it > 0 }?.let { AnimatedQuiet("Up to date ${ago(it)}", color = c.faint, maxLines = 1) }
                    }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (a.error != null) PillButton("Sign in again", { linking = true })
                    PillButton("Disconnect", { removing = true }, danger = true)
                }
            }
        }
    }
    if (linking) MangaDexSheet(vm) { linking = false }
    if (removing) ConfirmSheet(
        title = "Disconnect MangaDex?",
        body = "Chapters stop being marked read there. Nothing is changed on MangaDex.",
        action = "Disconnect",
        onConfirm = { vm.removeMangaDex() },
        onClose = { removing = false },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MangaDexSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var cid by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
        ) {
            Text("Link MangaDex", style = CpType.section, color = c.text)
            VSpace(6)
            Quiet("MangaDex lets other apps in through a personal API client you make once: on mangadex.org, Settings \u203A API Clients \u203A Create (any name). Once it's approved, copy its client id and secret here, with your username and password. The password is only used to sign in; the session is kept, encrypted.")
            VSpace(14)
            CpTextField(user, { user = it; error = null }, "Username")
            VSpace(10)
            CpTextField(pass, { pass = it; error = null }, "Password", password = true)
            VSpace(10)
            CpTextField(cid, { cid = it.trim(); error = null }, "Client id", placeholder = "personal-client-…", mono = true)
            VSpace(10)
            CpTextField(secret, { secret = it.trim(); error = null }, "Client secret", password = true, mono = true)
            error?.let { VSpace(8); Quiet(it, color = c.errorText) }
            VSpace(14)
            BigButton(
                if (busy) "Signing in\u2026" else "Link",
                {
                    busy = true
                    vm.linkMangaDex(user, pass, cid, secret) { e -> busy = false; if (e == null) onClose() else error = e }
                },
                busy = busy,
                enabled = user.isNotBlank() && pass.isNotBlank() && cid.isNotBlank() && secret.isNotBlank() && !busy,
            )
        }
    }
}
