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

/** The sources not set up yet: pick one to open its page and link it there. */
@OptIn(ExperimentalMaterial3Api::class)
/** Something that can be added under Sources: a place you read in, with what it does. */
internal class SourceChoice(val name: String, val note: String, val tags: List<String>, val group: Int, val pick: () -> Unit)

internal val GROUPS = listOf("Readers and reading apps", "Your own servers", "Stores and libraries", "Manga and comics", "ARC reviews", "Web novels")

/**
 * Which group a source goes in: 0 readers and reading apps, 1 your own servers, 2 stores and libraries,
 * 3 manga and comics, 4 ARC reviews (one per site, "arc:<site>"), 5 web novels ("web:<site>").
 */
internal fun groupOf(id: String) = when {
    id in setOf("audiobookshelf", "jellyfin", "emby", "kavita", "komga", "bookorbit", "booklore", "calibre", "calibreweb", "stump", "plex", "storyteller") -> 1
    id in setOf("kindle", "libby", "audible", "hoopla", "everand", "spotify", "storytel", "bookfunnel") -> 2
    id == "mihon" -> 3
    id.startsWith("arc:") -> 4
    id.startsWith("web:") -> 5
    else -> 0
}

/** The sources not set up yet, and the reading apps and servers not linked yet, as one list. */
internal fun sourceChoices(unset: List<Triple<String, String, String>>, apps: List<Tracker>, onPage: (String) -> Unit, onApp: (Tracker) -> Unit): List<SourceChoice> {
    val brings = "\u2190 Brings in"; val both = "\u21C4 Two-way"
    val fixed = mapOf(
        "kindle" to listOf(brings, "Highlights"), "clippings" to listOf(brings, "Highlights"), "libby" to listOf(brings, "Highlights"), "audible" to listOf(brings, "Audiobooks"),
        "hoopla" to listOf(brings, "Highlights"), "bookfunnel" to listOf(brings, "Your library"), "everand" to listOf(brings, "Highlights"), "mihon" to listOf(both, "Manga"),
        "kosync" to listOf(both), "kohl" to listOf(brings, "Highlights"), "moon" to listOf(brings, "Highlights"), "librera" to listOf(brings), "kobofile" to listOf(brings, "Highlights"),
    )
    val out = unset.map { (id, name, note) ->
        val tags = fixed[id] ?: when {
            id.startsWith("arc:") -> listOf(brings, "Beta")
            id.startsWith("web:") -> listOf(if (id == "web:novelupdates") brings else both)
            else -> emptyList()
        }
        SourceChoice(name, note, tags, groupOf(id)) { onPage(id) }
    } +
        apps.map { t ->
            val tags = buildList {
                add(if (t.writes && t.bringsPositions) both else if (!t.writes) brings else "\u2192 Sends")
                if (t.highlights != HighlightSupport.NONE || t.bringsHighlights) add("Highlights")
                if (t.readsLibrary) add("Your library")
                if (t.id in setOf("audiobookshelf", "bookorbit", "spotify", "jellyfin", "emby")) add("Audiobooks")
                if (t.beta) add("Beta")
            }
            SourceChoice(t.name, t.hint ?: "", tags, groupOf(t.id)) { onApp(t) }
        }
    return out.sortedWith(compareBy({ it.group }, { it.name.lowercase() }))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddSourceSheet(choices: List<SourceChoice>, onClose: () -> Unit) {
    val c = Cp.colors
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Add a source", style = CpType.section, color = c.text)
            VSpace(4)
            Quiet("Where you read or listen. \u21C4 Two-way: your place goes there and theirs comes back. \u2190 Brings in: your reading there comes here. Your library: books you read only there come in too.")
            VSpace(10)
            var query by remember { mutableStateOf("") }
            CpTextField(query, { query = it }, "Search", placeholder = if (io.github.prithirajn.readync.Edition.full) "Kindle, audiobooks, highlights…" else "Kobo, audiobooks, highlights…")
            val q = query.trim().lowercase()
            val shown = if (q.isEmpty()) choices else choices.filter { ch ->
                ch.name.lowercase().contains(q) || ch.note.lowercase().contains(q) || ch.tags.any { it.lowercase().contains(q) } || GROUPS[ch.group].lowercase().contains(q)
            }
            if (shown.isEmpty()) { VSpace(12); Quiet("Nothing called that yet.", color = c.faint) }
            for ((g, title) in GROUPS.withIndex()) {
                val list = shown.filter { it.group == g }
                if (list.isEmpty()) continue
                VSpace(16)
                DeviceLabel(title, color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                RisoList {
                    list.forEachIndexed { i, ch ->
                        if (i > 0) RowDivider()
                        SourceChoiceRow(ch)
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SourceChoiceRow(ch: SourceChoice) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        ServiceTile(ch.name, 40.dp)
        HSpace(12)
        Column(Modifier.weight(1f)) {
            Text(ch.name, fontFamily = io.github.prithirajn.readync.ui.theme.DisplaySmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 17.sp, lineHeight = 21.sp, color = c.text, maxLines = 1)
            if (ch.note.isNotBlank()) Quiet(ch.note, maxLines = 2)
            if (ch.tags.isNotEmpty()) {
                VSpace(4)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ch.tags.forEach { Chip(it, color = if (it.startsWith("\u21C4")) c.accentText else c.textMid) }
                }
            }
        }
        HSpace(8)
        PillButton("Add", ch.pick)
    }
}

/**
 * What [t] would bring in, before anything goes anywhere: its books with where you are, each ticked
 * (untick ones to leave out); books already here are shown but not brought in twice.
 */
@Composable
internal fun ImportPreviewSheet(vm: AppViewModel, t: Tracker, onClose: () -> Unit) {
    val c = Cp.colors
    var list by remember { mutableStateOf<List<AppViewModel.ImportPreview>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var out by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(t.id) { vm.previewImport(t) { l, e -> list = l; error = e } }
    SettingsSheet("Your ${t.name} reading", onClose = onClose) {
        val l = list
        when {
            error != null -> { Quiet(error!!, color = c.errorText); VSpace(12); BigButton("Close", onClose, filled = false) }
            l == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp); HSpace(10); Quiet("Reading your ${t.name} library…")
            }
            l.isEmpty() -> { Quiet("Nothing being read or read there yet (books you only want to read stay out)."); VSpace(12); BigButton("Turn it on anyway", { vm.startImport(t, emptySet()); onClose() }) }
            else -> {
                val fresh = l.filter { it.already == null }
                val reading = fresh.filter { it.book.status == io.github.prithirajn.readync.data.ReadStatus.READING }
                val past = fresh - reading.toSet()
                val taking = fresh.count { it.book.id !in out }
                Quiet("Untick any you don't want here. Books you're reading go on to your trackers once you've checked their matches; past ones come in held, sent only when you pick them.")
                @Composable
                fun group(title: String, rows: List<AppViewModel.ImportPreview>) {
                    if (rows.isEmpty()) return
                    VSpace(14)
                    DeviceLabel("$title · ${rows.size}", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
                    RisoList {
                        rows.forEachIndexed { i, p ->
                            if (i > 0) RowDivider()
                            val b = p.book
                            val on = p.already == null && b.id !in out
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = p.already == null) { out = if (b.id in out) out - b.id else out + b.id }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BookCover(b.coverUrl, b.title, 32.dp, 48.dp)
                                HSpace(10)
                                Column(Modifier.weight(1f)) {
                                    Text(b.title, style = CpType.body, color = if (p.already != null) c.quiet else c.text, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Quiet(listOfNotNull(
                                        b.author,
                                        when (b.status) {
                                            io.github.prithirajn.readync.data.ReadStatus.FINISHED -> "finished"
                                            io.github.prithirajn.readync.data.ReadStatus.DNF -> "did not finish"
                                            io.github.prithirajn.readync.data.ReadStatus.PAUSED -> "paused"
                                            else -> b.fraction?.let { "${Math.round(it * 100)}%" }
                                        },
                                    ).joinToString(" · "), maxLines = 1)
                                }
                                HSpace(8)
                                if (p.already != null) Chip(p.already) else CpToggle(on, { v -> out = if (v) out - b.id else out + b.id }, "Bring in ${b.title}")
                            }
                        }
                    }
                }
                group("Reading", reading)
                group("Finished and earlier", past)
                group("Already in your Library", l.filter { it.already != null })
                VSpace(16)
                BigButton(if (taking == 0) "Turn on, bring none of these" else "Bring in $taking book${if (taking == 1) "" else "s"}", {
                    vm.startImport(t, out); onClose()
                })
            }
        }
    }
}

/**
 * What [t] brought in: its last check (books listed, new, moved on, highlights so far), the books
 * from it in your Library, any left out in the preview, and the matches they're waiting on.
 */
@Composable
internal fun ImportSummary(vm: AppViewModel, state: Snapshot, t: Tracker) {
    val c = Cp.colors
    val sum = remember(state.extras[io.github.prithirajn.readync.sync.SyncEngine.summaryKey(t.id)]) {
        state.extras[io.github.prithirajn.readync.sync.SyncEngine.summaryKey(t.id)]?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
    }
    val mine = remember(state.books) { state.books.values.filter { it.origin == t.id }.sortedByDescending { it.timestamp } }
    val waiting = remember(state.links, mine) {
        val docs = mine.map { it.document }.toSet()
        state.links.values.count { it.document in docs && it.externalId != null && !it.confirmed && it.source != io.github.prithirajn.readync.data.LinkSource.NONE }
    }
    val left = state.extras[io.github.prithirajn.readync.sync.SyncEngine.skipKey(t.id)]?.split('\n')?.count { it.isNotEmpty() } ?: 0
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text("What came in", style = CpType.label, color = c.text)
        Quiet(
            if (t.libraryOnly && mine.isEmpty()) "No books from the Play Books app yet. Turn on the screen reader above and run the scan; books you already had in Readync stay as they were."
            else if (sum == null) "Not checked yet: it happens with the next sync."
            else listOfNotNull(
                "Last check ${ago(sum.optLong("at"))}: ${mine.size} book${if (mine.size == 1) "" else "s"} from ${t.name} in your Library",
                sum.optInt("added").takeIf { it > 0 }?.let { "$it new" },
                sum.optInt("moved").takeIf { it > 0 }?.let { "$it moved on" },
                sum.optInt("hl").takeIf { it > 0 }?.let { "$it highlight${if (it == 1) "" else "s"} so far" },
            ).joinToString(" · "),
        )
        for (b in mine.take(6)) {
            VSpace(6)
            Row(
                Modifier.fillMaxWidth().clickable { AppActions.pending.value = AppAction.OpenBook(b.document) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCover(b.coverUrl, b.displayTitle, 22.dp, 33.dp)
                HSpace(8)
                Text(b.displayTitle, style = CpType.small, color = c.textMid, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Quiet(if (b.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED) "finished" else "${b.percent}%", maxLines = 1)
            }
        }
        if (mine.size > 6) { VSpace(4); Quiet("and ${mine.size - 6} more in your Library", color = c.faint) }
        if (waiting > 0 || left > 0) {
            VSpace(10)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (waiting > 0) PillButton("Confirm $waiting match${if (waiting == 1) "" else "es"}", { io.github.prithirajn.readync.ui.MatchReview.open.value = true }, outlined = false)
                if (left > 0) PillButton("Bring in the $left left out", { vm.bringLeftOut(t) })
            }
        }
    }
}
