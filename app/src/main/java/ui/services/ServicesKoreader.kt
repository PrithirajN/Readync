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

@Composable
internal fun KosyncCard(vm: AppViewModel, state: Snapshot, onAdd: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val k = state.kosync
    CpCard {
        if (k == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Read in KOReader with its own sync server? Add it here and newer progress there reaches your trackers too, for books already in your Library.")
                VSpace(12)
                PillButton("Add a KOSync server", onAdd)
            }
        } else {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                ServiceTile("K", 40.dp)
                HSpace(12)
                Column(Modifier.weight(1f)) {
                    Text(k.username, style = CpType.bodyStrong, color = c.text)
                    Quiet(k.server.removePrefix("https://").removePrefix("http://"), maxLines = 1)
                    state.kosyncOkAt.takeIf { it > 0 }?.let { AnimatedQuiet("Checked ${ago(it)}", color = c.faint, maxLines = 1) }
                }
                Health.kosync(state)?.let { h -> HealthLight(h) { vm.checkKosync() } }
                PillButton("Remove", onRemove, danger = true)
            }
            var finding by remember { mutableStateOf(false) }
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                PillButton("Find my books", { finding = true })
            }
            if (finding) KosyncFindSheet(vm) { finding = false }
        }
    }
}

/**
 * Finding your books on KOSync (it keeps no titles and can't list them): the server's list where it
 * has one, your books here under their file names, and file names you type.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun KosyncFindSheet(vm: AppViewModel, onClose: () -> Unit) {
    val c = Cp.colors
    var names by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
      Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
        Text("Find my books on KOSync", style = CpType.section, color = c.text)
        VSpace(8)
        Quiet("KOSync keeps only \"this book's ID is at 37%\": no titles, and no list of books. So Readync looks for them three ways:")
        VSpace(8)
        Quiet("1. The server's own list, where it has one. Those books come in untitled: name each once (Edit title & author) and it goes on to your trackers.")
        Quiet("2. With KOReader matching books by file name (Progress sync › Document matching › Filename, on every device), a book's ID comes from its file name, so the books already here (from your trackers too) are looked for under their usual names: \"Title - Author.epub\", Calibre's and Kobo's.")
        Quiet("3. File names you type below, one a line, exactly as on your e-reader, extension included. Each one found is checked against Google Books and Open Library for its proper title, author, cover, ISBN and pages.")
        VSpace(12)
        CpTextField(names, { names = it; result = null }, "File names (optional)", placeholder = "The Way of Kings - Brandon Sanderson.epub")
        VSpace(12)
        BigButton(if (busy) "Looking…" else "Look now", {
            if (!busy) {
                busy = true; result = null
                vm.findOnKosync(names.lines()) { r, e ->
                    busy = false
                    result = e ?: r?.let {
                        val found = listOfNotNull(
                            it.named.takeIf { n -> n > 0 }?.let { n -> "$n by file name" },
                            it.guessed.takeIf { n -> n > 0 }?.let { n -> "$n of your books here" },
                            it.listed.takeIf { n -> n > 0 }?.let { n -> "$n from the server's list (name them in your Library)" },
                        )
                        (if (found.isEmpty()) "Nothing found yet." else "Found " + found.joinToString(", ") + ". Their places come in now.") +
                            (if (it.confirmed > 0) " ${it.confirmed} confirmed on Google Books or Open Library (title, author, cover, ISBN, pages)." else "") +
                            (if (it.unconfirmed.isNotEmpty()) " Not confirmed, kept as the file names them: ${it.unconfirmed.take(3).joinToString(", ")} (fix with Edit title & author)." else "") +
                            (if (it.notFound.isNotEmpty()) " Not on the server: ${it.notFound.take(3).joinToString(", ")}." else "") +
                            (if (!it.serverLists) " This server can't list its books, so file names are how they're found: is KOReader set to match by file name?" else "")
                    }
                }
            }
        }, busy = busy)
        result?.let { VSpace(10); Text(it, style = CpType.small, color = c.textMid) }
      }
    }
}

/** Moon+ Reader through its WebDAV sync (Koofr…): connected or not, where its files are, and how to set it up. */
@Composable
internal fun MoonCard(vm: AppViewModel, state: Snapshot, onAdd: () -> Unit, onGuide: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    val m = state.moon
    CpCard {
        if (m == null) {
            Column(Modifier.padding(16.dp)) {
                Quiet("Read in Moon+ Reader on your phone or tablet? Turn on its sync to a free WebDAV storage like Koofr, connect the same storage here, and your progress and highlights there reach your trackers too. Books you start in Moon+ are added to your library.")
                VSpace(12)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Connect", onAdd, outlined = false)
                    PillButton("How to set it up", onGuide)
                }
            }
        } else {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("M", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(m.username, style = CpType.bodyStrong, color = c.text)
                        Quiet(m.server.removePrefix("https://").removePrefix("http://"), maxLines = 1)
                        state.moonOkAt.takeIf { it > 0 }?.let { AnimatedQuiet("Checked ${ago(it)}", color = c.faint, maxLines = 1) }
                    }
                    Health.moon(state)?.let { h -> HealthLight(h) { vm.checkMoon() } }
                }
                VSpace(10)
                val books = state.moonDocs.values.toSet().size
                Quiet(
                    (state.moonFolder?.let { "Sync files found in $it" } ?: "No sync files found yet") +
                        (if (books > 0) " · $books book${if (books == 1) "" else "s"} followed" else "") + ".",
                    color = c.faint,
                )
                state.moonError?.let { VSpace(6); Quiet(it, color = c.faint) }
                VSpace(12)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Check now", { vm.checkMoon() })
                    PillButton("How to set it up", onGuide)
                    PillButton("Remove", onRemove, danger = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoonSheet(vm: AppViewModel, onGuide: () -> Unit, onClose: () -> Unit) {
    var server by remember { mutableStateOf(KOOFR_WEBDAV) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Connect Moon+ Reader", style = CpType.section, color = c.text)
            Quiet("The same WebDAV storage Moon+ Reader syncs to. Koofr's address is filled in; for another service, use its WebDAV address.")
            VSpace(16)
            CpTextField(server, { server = it }, "WebDAV address", keyboard = KeyboardType.Uri)
            VSpace(12)
            CpTextField(email, { email = it }, "Email (your Koofr login)", keyboard = KeyboardType.Email)
            VSpace(12)
            CpTextField(password, { password = it }, "App password", password = true)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Connect",
                onClick = {
                    busy = true; error = null
                    vm.addMoon(server, email, password) { e -> busy = false; if (e == null) onClose() else error = e }
                },
                busy = busy,
                enabled = server.isNotBlank() && email.isNotBlank() && password.isNotBlank(),
            )
            VSpace(10)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { PillButton("How to set it up", onGuide) }
            VSpace(10)
            Quiet("Use an app password made for this, not your main Koofr password; it's kept encrypted on this phone. Readync only reads Moon+ Reader's sync files and never changes anything there.", color = c.faint)
        }
    }
}

/**
 * KOReader highlights, two ways in: KOReader's own sidecar files from a folder on this device
 * (KOReader on this phone or tablet), or a sync plugin's files on Koofr / WebDAV (KOReader
 * anywhere else). Either or both; the same highlight never comes in twice.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun KoHlCard(vm: AppViewModel, state: Snapshot, onAdd: () -> Unit, onRemove: () -> Unit) {
    val c = Cp.colors
    var guide by remember { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.setKoLocal(it) } }
    Column {
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Quiet("KOReader sends only your reading position to CrossPoint Sync or a KOSync server; its highlights, notes, bookmarks, rating and review stay in KOReader. Bring them in here.")
                VSpace(12)
                val places = listOf("here" to "This phone or tablet", "reader" to "A Kindle, Kobo or PocketBook", "plugin" to "I use a sync plugin")
                val said = places.firstOrNull { it.first == state.extras[KO_WHERE] }
                // Answered (here or while setting up): one line, not the question again.
                if (said != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Quiet("You read in KOReader on")
                        Text(said.second, style = CpType.label, color = c.text)
                    }
                    PillButton("Change", { vm.setKoWhere(null) })
                } else {
                    Text("Where do you read in KOReader?", style = CpType.label, color = c.text)
                    VSpace(8)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((id, label) in places) PillButton(label, { vm.setKoWhere(id) })
                    }
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Which do I need?", { guide = true }, outlined = false)
                    if (state.koClips.isNotEmpty()) {
                        val books = state.koClips.map { it.document }.toSet().size
                        Quiet("${state.koClips.size} highlight${if (state.koClips.size == 1) "" else "s"} on $books book${if (books == 1) "" else "s"}", color = c.faint)
                    }
                }
            }
        }
        // Which ways are set up, and which suit where you read (20 Dec): the ones in use first, then
        // what's recommended for your device, the rest folded away under "Other ways".
        val localCard: @Composable () -> Unit = {
            CpCard {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("KOReader on this device", style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
                        Health.koLocal(state)?.let { h -> HealthLight(h) { vm.checkKoHighlights() } }
                    }
                    VSpace(4)
                    if (state.koLocal == null) {
                        Quiet("For KOReader on this phone or tablet (a Boox too, with ${io.github.prithirajn.readync.Edition.name} installed on it). Pick the folder your books are in: KOReader keeps each book's highlights in a “.sdr” folder next to it. No plugin needed.")
                        VSpace(10)
                        PillButton("Pick the books folder", { runCatching { pickFolder.launch(null) } }, outlined = false)
                        VSpace(6)
                        Quiet("If KOReader keeps book settings in its own folder instead (Settings › Document › Book metadata location), pick koreader/docsettings (or hashdocsettings).", color = c.faint)
                    } else {
                        val folder = remember(state.koLocal) { android.net.Uri.parse(state.koLocal).lastPathSegment?.substringAfter(':')?.ifEmpty { "Main storage" } ?: "your folder" }
                        Quiet("Reading $folder" + (state.koLocalOkAt.takeIf { it > 0 }?.let { " · checked ${ago(it)}" } ?: "") + ".", color = c.faint)
                        state.koLocalError?.let { VSpace(6); Quiet(it, color = c.faint) }
                        VSpace(6)
                        Quiet(
                            state.koBooks.keys.count { it.startsWith("local:") }.let { n -> if (n > 0) "$n EPUB${if (n == 1) "" else "s"} found here too, so highlights can go on their exact words on a CrossPoint device." else null }
                                ?: "No EPUBs in this folder. To put highlights on their exact words on a CrossPoint device, pick the folder the books themselves are in.",
                            color = c.faint,
                        )
                        VSpace(10)
                        // Wraps on narrow phones instead of cutting the last button off.
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Read now", { vm.checkKoHighlights() })
                            PillButton("Change folder", { runCatching { pickFolder.launch(null) } })
                            PillButton("Remove", { vm.removeKoLocal() }, danger = true)
                        }
                    }
                }
            }
        }
        val cloudCard: @Composable () -> Unit = {
            CpCard {
                Column(Modifier.padding(16.dp)) {
                    val k = state.koHl
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("From Koofr / WebDAV", style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
                        Health.koHl(state)?.let { h -> HealthLight(h) { vm.checkKoHighlights() } }
                    }
                    VSpace(4)
                    if (k == null) {
                        Quiet("For KOReader on another device (Kindle, Kobo, another phone) with the HighlightSync or AnnotationSync plugin uploading to Koofr or any WebDAV.")
                        VSpace(10)
                        PillButton("Connect", onAdd, outlined = false)
                    } else {
                        Text(k.username, style = CpType.body, color = c.text)
                        Quiet(k.server.removePrefix("https://").removePrefix("http://") + (state.koHlOkAt.takeIf { it > 0 }?.let { " · checked ${ago(it)}" } ?: ""), maxLines = 1)
                        VSpace(6)
                        Quiet(if (state.koHlFolders.isEmpty()) "No highlight files found yet." else "Files in " + state.koHlFolders.joinToString(", ") + ".", color = c.faint)
                        state.koHlError?.let { VSpace(6); Quiet(it, color = c.faint) }
                        VSpace(10)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Check now", { vm.checkKoHighlights() })
                            PillButton("Remove", onRemove, danger = true)
                        }
                        // Your EPUBs on the same storage: for KOReader on another device, where this phone has no copy of the books.
                        VSpace(14)
                        RowDivider()
                        VSpace(12)
                        Text("Your books here (optional)", style = CpType.label, color = c.text)
                        VSpace(4)
                        val davBooks = state.koBooks.keys.count { it.startsWith("dav:") }
                        Quiet(
                            state.koDavBooks?.let { f -> "Reading EPUBs in $f" + (if (davBooks > 0) " · $davBooks found." else " · none read yet.") }
                                ?: "If your EPUBs are on this storage too (a Calibre library, say), pick that folder: books named only by KOReader's ID get their titles, and highlights can go on their exact words on a CrossPoint device.",
                            color = c.faint,
                        )
                        VSpace(8)
                        var editing by remember { mutableStateOf(false) }
                        var path by remember(state.koDavBooks) { mutableStateOf(state.koDavBooks ?: "") }
                        var finding by remember { mutableStateOf(false) }
                        if (editing) {
                            CpTextField(path, { path = it }, "Folder", placeholder = "/Calibre Library")
                            VSpace(8)
                        }
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (editing) {
                                PillButton("Save", { editing = false; vm.setKoDavBooks(path) }, outlined = false)
                                PillButton("Cancel", { editing = false; path = state.koDavBooks ?: "" })
                            } else {
                                PillButton(if (finding) "Looking…" else "Find it", { if (!finding) { finding = true; vm.findKoDavBooks { finding = false } } }, outlined = state.koDavBooks != null)
                                PillButton("Type it", { editing = true })
                                if (state.koDavBooks != null) PillButton("Stop", { vm.setKoDavBooks(null) }, danger = true)
                            }
                        }
                    }
                }
            }
        }
        val calibreOn = state.extras.containsKey(io.github.prithirajn.readync.sync.KoCalibreReceive.OK_AT)
        val methods = listOf(
            KoWay("local", "KOReader on this phone or tablet", "Its own files, no plugin. Everything: where you are, highlights, notes, bookmarks, rating and review, every sync.", state.koLocal != null, localCard),
            KoWay("calibre", "KOReader's Calibre connection", "Kindle, Kobo, PocketBook or another Android. Nothing to install: everything comes in each time you tap Connect in KOReader, on your Wi-Fi or this phone's hotspot.", calibreOn) { KoCalibreCard(vm, state) },
            KoWay("wifi", "KOReader's highlight export and Cloud sync", "Kindle, Kobo, PocketBook or another Android. Nothing to install: Export highlights sends every book's highlights, notes, status and reading time to this phone; Cloud sync sends its reading statistics.", state.extras.containsKey(io.github.prithirajn.readync.sync.KoWifiReceive.OK_AT)) { KoWifiCard(vm, state) },
            KoWay("ssh", "Over Wi-Fi with KOReader's SSH server", "Kindle, Kobo or PocketBook at home. Nothing to install: everything, every sync while the reader is awake on your Wi-Fi, and your CrossPoint highlights go back to KOReader.", state.koSsh != null) { KoSshCard(vm, state) },
            KoWay("cloud", "A sync plugin on Koofr or WebDAV", "HighlightSync or AnnotationSync in KOReader, uploading to your storage. Highlights and notes from anywhere (with AnnotationSync, where you are too).", state.koHl != null, cloudCard),
        )
        val where = state.extras[KO_WHERE]
        val recommended = when (where) { "here" -> listOf("local"); "reader" -> listOf("calibre"); "plugin" -> listOf("cloud"); else -> emptyList() }
        val inUse = methods.filter { it.on }
        val suggested = recommended.mapNotNull { id -> methods.firstOrNull { it.id == id && !it.on } }
        val others = methods.filter { !it.on && it !in suggested }
        if (inUse.isNotEmpty()) {
            KoSection("In use")
            for (m in inUse) { m.card(); VSpace(12) }
        }
        if (suggested.isNotEmpty()) {
            KoSection(if (suggested.size == 1) "Recommended for you" else "Recommended for you, easiest first")
            for (m in suggested) { m.card(); VSpace(12) }
        }
        if (others.isNotEmpty()) {
            var open by remember { mutableStateOf<String?>(null) }
            var showAll by remember { mutableStateOf(where == null && inUse.isEmpty()) }
            KoSection(if (where == null && inUse.isEmpty()) "Ways to bring KOReader in" else "Other ways")
            if (!showAll) {
                PillButton("Show ${others.size} other way${if (others.size == 1) "" else "s"}", { showAll = true })
                VSpace(12)
            } else for (m in others) {
                if (open == m.id) { m.card(); VSpace(8); PillButton("Close", { open = null }); VSpace(12) }
                else {
                    CpCard {
                        Column(Modifier.padding(16.dp)) {
                            Text(m.title, style = CpType.label, color = c.text)
                            VSpace(4)
                            Quiet(m.summary)
                            VSpace(10)
                            PillButton("Set up", { open = m.id }, outlined = false)
                        }
                    }
                    VSpace(12)
                }
            }
        }
        // KOReader plugins (KOnnotation's labels and stickers, Pencil's handwriting): from KOReader's own files.
        if (state.koLocal != null || state.koSsh != null) {
            KoSection("KOReader plugins")
            KoPluginsCard(vm, state)
            VSpace(12)
        }
        if (state.koHlUnmatched.isNotEmpty()) {
            VSpace(10)
            // Named where the title is known; the rest are only KOReader document IDs, so they're counted, not listed.
            val named = state.koHlUnmatched.mapNotNull { io.github.prithirajn.readync.sync.KoHighlightSync.nameOf(state, it) }.distinct()
            val unnamed = state.koHlUnmatched.size - named.size
            val parts = ArrayList<String>()
            if (named.isNotEmpty()) parts += "Highlights waiting for their book: " + named.take(5).joinToString(", ") +
                (if (named.size > 5) " and ${named.size - 5} more" else "") + ". They come in once the book is in your library (or its KOSync document is linked to it)."
            if (unnamed > 0) parts += "$unnamed book${if (unnamed == 1) "" else "s"} with KOReader highlights can't be named yet: the plugin's files only carry KOReader's document ID. " +
                "Show Readync the same EPUB files, either in a folder on this phone (KOReader on this device) or on your storage (Your books here, under From Koofr / WebDAV), and they come in with their titles. Or turn on AnnotationSync's \u201CUse filename instead of hash\u201D."
            Quiet(parts.joinToString("\n\n"), Modifier.padding(horizontal = 4.dp), color = c.faint)
            if (unnamed > 0) {
                // Or from a list you have: IDs with names, or IDs with Calibre numbers plus Calibre's catalog.
                var namesMsg by remember { mutableStateOf<String?>(null) }
                val pickNames = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                    if (uris.isNotEmpty()) vm.importBookNames(uris) { namesMsg = it }
                }
                VSpace(8)
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton("Name them from a file", { runCatching { pickNames.launch(arrayOf("*/*")) } })
                }
                VSpace(4)
                Quiet(namesMsg ?: "A list of KOReader document IDs with names, or with Calibre book numbers plus Calibre's CSV catalog. Pick several files at once if they go together.", Modifier.padding(horizontal = 4.dp), color = c.faint)
                // One by one: each with a few of its highlights, a guess from their words, or typed.
                val waiting = state.koHlUnmatched.filter { it in state.koUnnamed }
                if (waiting.isNotEmpty()) {
                    VSpace(12)
                    Text("Name them one by one", style = CpType.label, color = c.text, modifier = Modifier.padding(horizontal = 4.dp))
                    Quiet("Each with a few of its highlights. Guess looks their words up in Google Books (it searches inside books); pick the right one, or type the name.", Modifier.padding(horizontal = 4.dp), color = c.faint)
                    VSpace(8)
                    for (id in waiting.take(12)) UnnamedKoBook(vm, id, state.koUnnamed[id].orEmpty())
                    if (waiting.size > 12) Quiet("${waiting.size - 12} more after these.", Modifier.padding(horizontal = 4.dp), color = c.faint)
                }
            }
        }
        // ---- KOReader's highlights on to a CrossPoint reader ----
        if (state.account != null && (state.koHl != null || state.koLocal != null || state.koSsh != null)) {
            VSpace(12)
            CpCard {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Also add them to CrossPoint", style = CpType.label, color = c.text)
                        Text(
                            "If you also read on a CrossPoint device (Xteink), KOReader's highlights and bookmarks go on to crosspoint-sync so the device has them too. " +
                                "When Readync has the book's EPUB (the same file as on the device), highlights go on their exact words and the device draws them on the page; otherwise they're listed under their chapter. Bookmarks need the EPUB, to know their page." +
                                (if (state.koSentCp.isNotEmpty()) " ${state.koSentCp.size} added so far" + (if (state.koPlaced.isNotEmpty()) ", ${state.koPlaced.size} on their exact words." else ".") else ""),
                            style = CpType.small, color = c.quiet,
                        )
                    }
                    CpToggle(state.koToCrossPoint, { vm.setKoToCrossPoint(it) }, "Also add KOReader highlights and bookmarks to CrossPoint")
                }
            }
        }
        // ---- CrossPoint's highlights on to KOReader (opt-in) ----
        if (state.account != null && state.koHl != null) {
            VSpace(12)
            CpCard {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Also give CrossPoint highlights and bookmarks to KOReader", style = CpType.label, color = c.text)
                            Text(
                                "Highlights you make on a CrossPoint device are added to KOReader's sync file for the book on your storage (AnnotationSync's or HighlightSync's), and KOReader takes them in when it syncs that book (with AnnotationSync: open the book and sync it). " +
                                    "Only for books whose EPUB is in KOReader's books folder (on this phone, or a books folder on that storage; the same file as on the device), and only when the exact place is sure. " +
                                    "Your CrossPoint bookmarks go too (into AnnotationSync's file), on the same page; one you delete on the device is deleted in KOReader as well. " +
                                    "A book with no AnnotationSync file on your storage yet: they wait, and go once you've synced that book in KOReader once (which makes the file). " +
                                    "Each goes once, so one you delete in KOReader stays deleted, and a copy of the file as it was is kept next to it.",
                                style = CpType.small, color = c.quiet,
                            )
                        }
                        CpToggle(state.cpToKo, { vm.setCpToKo(it) }, "Also give CrossPoint highlights and bookmarks to KOReader")
                    }
                    if (state.cpToKo) {
                        val status = state.cpToKoNote
                            ?: if (state.koLocal == null && state.koDavBooks == null) "Pick KOReader's books folder (on this phone, or on your storage) first."
                            else if (state.cpSentKo.isNotEmpty()) "${state.cpSentKo.size} CrossPoint highlight${if (state.cpSentKo.size == 1) "" else "s"} looked at so far" + (state.cpToKoOkAt.takeIf { it > 0 }?.let { " · checked ${ago(it)}." } ?: ".")
                            else null
                        status?.let { VSpace(8); Quiet(it, color = c.faint) }
                    }
                }
            }
        }
    }
    if (guide) KoHlGuideSheet { guide = false }
}

/**
 * KOReader on a Kindle, Kobo or PocketBook, reached over your Wi-Fi through KOReader's own SSH
 * server: no plugin. Its highlights, notes and position come in, and CrossPoint highlights and
 * bookmarks go to it (KOReader takes them in when you next open the book).
 */
@Composable
internal fun KoSshCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val k = state.koSsh
    var setting by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Over Wi-Fi, no plugin", style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
                Health.koSsh(state)?.let { h -> HealthLight(h) { vm.checkKoSsh() } }
            }
            VSpace(4)
            if (k == null) {
                Quiet("For KOReader on a Kindle, Kobo or PocketBook at home: Readync reaches it through KOReader's own SSH server, so nothing needs installing. Its highlights, notes and where you are come in; your CrossPoint highlights and bookmarks go to it, and KOReader takes them in when you next open the book.")
                VSpace(10)
                PillButton("Set up", { setting = true }, outlined = false)
            } else {
                Text(k.host + ":" + k.port, style = CpType.body, color = c.text)
                Quiet(
                    listOfNotNull(
                        state.koSshInfo,
                        state.koSshOkAt.takeIf { it > 0 }?.let { "reached ${ago(it)}" } ?: "not reached yet",
                        if (k.noPassword) "signing in without a password" else "signing in with Readync's key",
                    ).joinToString(" \u00B7 "),
                    color = c.faint,
                )
                state.koSshError?.let { VSpace(6); Quiet(it, color = c.errorText) }
                VSpace(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync with KOReader over Wi-Fi", style = CpType.body, color = c.text)
                        Quiet("Each sync, whenever the device is awake on this Wi-Fi", color = c.faint)
                    }
                    CpToggle(k.enabled, { vm.setKoSshEnabled(it) }, "Sync with KOReader over Wi-Fi")
                }
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Sync now", { vm.checkKoSsh() })
                    PillButton(if (copying) "Copying\u2026" else "Copy books here", {
                        if (!copying) { copying = true; msg = null; vm.copyBooksFromKoSsh(null) { m -> copying = false; msg = m } }
                    })
                }
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Change", { setting = true })
                    PillButton("Remove", { removing = true }, danger = true)
                }
                msg?.let { VSpace(8); Quiet(it, color = c.faint) }
                VSpace(10)
                Quiet("A book open in KOReader takes new highlights and bookmarks in once you close it and open it again. \u201CCopy books here\u201D keeps your books' files in Readync, for bookmarks' pages and exact places away from home.", color = c.faint)
            }
        }
    }
    if (setting) KoSshSheet(vm, state) { setting = false }
    if (removing) {
        ConfirmSheet(
            title = "Disconnect KOReader over Wi-Fi?",
            body = "Readync stops reaching KOReader on ${k?.host ?: "the device"}. Highlights already brought in stay, and so do book files copied here.",
            action = "Disconnect",
            onConfirm = { vm.removeKoSsh() },
            onClose = { removing = false },
        )
    }
}

/** Setting up KOReader over Wi-Fi: KOReader's SSH server on, its address, and how Readync signs in. */
@Composable
internal fun KoSshSheet(vm: AppViewModel, state: Snapshot, onClose: () -> Unit) {
    val c = Cp.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val k = state.koSsh
    var host by remember { mutableStateOf(k?.host ?: "") }
    var port by remember { mutableStateOf((k?.port ?: 2222).toString()) }
    var noPassword by remember { mutableStateOf(k?.noPassword ?: false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val pub = remember { vm.koSshKey() }
    val portNo = port.trim().toIntOrNull()?.takeIf { it in 1..65535 }
    val ready = host.trim().matches(Regex("[A-Za-z0-9.:\\-]{3,}")) && portNo != null && !busy
    FlowSheet("KOReader over Wi-Fi", onClose) {
        VSpace(8)
        Quiet("On the Kindle (or Kobo, PocketBook), in KOReader:")
        VSpace(8)
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Text("1  Tools (\u2699) \u203A Network \u203A SSH server: switch it on. It shows the device's address, like 192.168.1.23", style = CpType.body, color = c.text)
                VSpace(6)
                Text("2  In the same menu, tick \u201CStart SSH server with KOReader\u201D, so it's on whenever KOReader is", style = CpType.body, color = c.text)
                VSpace(6)
                Text("3  Type that address below. The port is 2222 unless you changed it", style = CpType.body, color = c.text)
            }
        }
        VSpace(14)
        CpTextField(host, { host = it; result = null }, "Device address", placeholder = "192.168.1.23", keyboard = androidx.compose.ui.text.input.KeyboardType.Uri)
        VSpace(8)
        CpTextField(port, { port = it.filter { ch -> ch.isDigit() }.take(5); result = null }, "Port", placeholder = "2222", keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
        VSpace(16)
        Text("How Readync signs in", style = CpType.label, color = c.text)
        VSpace(8)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Readync's own key (safer)", style = CpType.body, color = c.text)
                Quiet("Only Readync gets in. Readync can put its key on the device for you: turn on \u201CLogin without password\u201D in KOReader's SSH menu for a moment, tap Put the key there, then turn it off again.", color = c.faint)
            }
            CpToggle(!noPassword, { noPassword = !it; result = null }, "Use Readync's key")
        }
        if (!noPassword) {
            VSpace(10)
            BigButton(if (busy) "Putting the key there\u2026" else "Put the key there and connect", {
                busy = true; result = null
                vm.installKoSshKey(host, portNo ?: 2222) { ok, m -> busy = false; result = ok to m }
            }, busy = busy, enabled = ready)
            VSpace(8)
            Quiet("Or add it yourself: put this line in a file named authorized_keys in koreader/settings/SSH on the device, then tap Connect.", color = c.faint)
            VSpace(6)
            Text(pub, style = CpType.small.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = c.textMid, maxLines = 3)
            VSpace(6)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Copy", { clipboard.setText(androidx.compose.ui.text.AnnotatedString(pub)) })
                PillButton("Share", {
                    runCatching {
                        context.startActivity(android.content.Intent.createChooser(
                            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, pub), "Readync's key"))
                    }
                })
            }
        } else {
            VSpace(8)
            Quiet("Turn on \u201CLogin without password\u201D in KOReader's SSH menu. Anyone on your Wi-Fi could then get into the device, so a key is better.", color = c.faint)
        }
        VSpace(14)
        BigButton(if (busy && noPassword) "Connecting\u2026" else "Connect", {
            busy = true; result = null
            vm.connectKoSsh(host, portNo ?: 2222, noPassword) { ok, m -> busy = false; result = ok to m }
        }, filled = noPassword, busy = busy && noPassword, enabled = ready)
        result?.let { (ok, m) ->
            VSpace(10)
            Quiet(m, color = if (ok) c.accentText else c.errorText)
            if (ok) { VSpace(10); BigButton("Done", onClose, filled = false) }
        }
    }
}

/**
 * KOReader highlights' way in, on the cards of the servers KOReader syncs its position with (it
 * has no row of its own): what it's for until it's set up, then how it's doing.
 */
@Composable
internal fun KoHlHint(state: Snapshot, text: String, onOpen: () -> Unit) {
    val c = Cp.colors
    val on = state.koHl != null || state.koLocal != null || state.koSsh != null
    Column(Modifier.padding(16.dp)) {
        if (on) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("KOReader highlights & bookmarks", style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
                listOfNotNull(Health.koLocal(state), Health.koHl(state), Health.koSsh(state)).let { hs -> hs.firstOrNull { it.level == Health.Level.BAD } ?: hs.firstOrNull { it.level == Health.Level.WARN } ?: hs.firstOrNull() }
                    ?.let { h -> HealthLight(h) { onOpen() } }
            }
            Quiet(
                "${state.koClips.size} highlight${if (state.koClips.size == 1) "" else "s"} \u00B7 from " +
                    listOfNotNull(state.koLocal?.let { "this device" }, state.koHl?.let { it.server.substringAfter("://").substringBefore('/') }, state.koSsh?.let { "KOReader over Wi-Fi" }).joinToString(" and "),
                maxLines = 1,
            )
            VSpace(8)
            PillButton("KOReader highlights & bookmarks", onOpen)
        } else {
            Quiet(text)
            VSpace(8)
            PillButton("Set up KOReader highlights & bookmarks", onOpen)
        }
    }
}

/** Where your highlights come from, by what you read on: which switches you need, and which you don't. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KoHlGuideSheet(onClose: () -> Unit) {
    val c = Cp.colors
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Which do I need?", style = CpType.section, color = c.text)
            Quiet("It depends on what you read on. Highlights go a different way from your reading position.")
            VSpace(16)
            GuidePart("1", "A CrossPoint device (Xteink X3, X4…)", listOf(
                "Its highlights come through your CrossPoint account already. Nothing to turn on here.",
                "On the device: Settings › CrossPoint Sync › turn on Sync Clippings.",
            ))
            VSpace(10)
            GuidePart("2", "KOReader on this phone or tablet", listOf(
                "Using CrossPoint Sync or a KOSync server in KOReader only syncs your position, not highlights.",
                "Set up KOReader on this phone or tablet and pick your books folder. That's all.",
            ))
            VSpace(10)
            GuidePart("3", "KOReader on another device (Kindle, Kobo, PocketBook, a Boox without ${io.github.prithirajn.readync.Edition.name})", listOf(
                "Easiest, nothing to install: KOReader's Calibre connection. Set KOReader's Calibre inbox to the reader's whole storage once; then tap Receive from KOReader here and Calibre \u203A Connect in KOReader, on your Wi-Fi or this phone's hotspot. Everything comes in.",
                "Every sync by itself, at home: switch on KOReader's own SSH server and set up Over Wi-Fi with KOReader's SSH server. Highlights, notes and bookmarks go both ways while the device is on your Wi-Fi.",
                "From anywhere, with a plugin: install HighlightSync or AnnotationSync in KOReader, point it at Koofr (or any WebDAV), and connect the same storage under A sync plugin on Koofr or WebDAV.",
            ))
            VSpace(10)
            GuidePart("4", "A CrossPoint device and KOReader together", listOf(
                "Set up 1, and 2 or 3: your CrossPoint highlights come through your account, KOReader's through the folder or Koofr. A passage you highlighted in both comes in once.",
                "Want KOReader's highlights and bookmarks on the CrossPoint device too? Turn on Also add them to CrossPoint.",
                "With the book's EPUB in Readync (the same file as on the device), they go on their exact words, so the device draws them on the page. With another edition, only where your own highlights or bookmarks on the device, before and after them in the chapter, confirm the place; the rest go under their chapter.",
                "The other way (CrossPoint highlights and bookmarks into KOReader): Over Wi-Fi, no plugin does it by itself; with a plugin on Koofr it's an opt-in (Also give CrossPoint highlights and bookmarks to KOReader). Only places that are sure are added.",
                "Read the same file on both so the book is the same here (or link its KOSync document from the book's ⋯ menu).",
            ))
            VSpace(10)
            GuidePart("5", "KOReader on this device and elsewhere", listOf(
                "Use both; a highlight found in both places comes in once.",
            ))
            VSpace(10)
            GuidePart("6", "Bookmarks between a CrossPoint device (Xteink) and KOReader", listOf(
                "From the device: it sends a book's bookmarks when it syncs that book (Sync in the reader menu, or Sync On Sleep with Wi-Fi). Each carries its place in KOReader's own form and the opening words of its page.",
                "Readync reads them on every sync for the 25 books you read most lately (or one book, with Check again on its Bookmarks tab). The first time for a book it reads them all; they show in the book's Bookmarks tab, and the sync log says how many came.",
                "With “every new bookmark highlights its page” on, only ones made after you switched it on become highlights; older ones stay bookmarks. Ones that came from KOReader, ones you marked done, and books without their file here are left alone.",
                "To KOReader with AnnotationSync on Koofr (Also give CrossPoint highlights and bookmarks to KOReader): they're added to the book's AnnotationSync file there (a copy of the file as it was is kept next to it), and KOReader takes them in when AnnotationSync syncs the open book.",
                "No AnnotationSync file for the book on Koofr yet? Nothing is lost: they wait in Readync, and go the first time the file is there. Open the book in KOReader and sync it with AnnotationSync once to make it. (Readync doesn't make the file itself: it's named after KOReader's ID for its own copy of the book, and a wrong name would never be read.)",
                "Over Wi-Fi, no plugin needs no such file: Readync leaves them beside the book on the Kindle (copying the book's file from there first when it needs it), and KOReader takes them in when the book is next opened. A book open in KOReader takes them in once you close it and open it again.",
                "From KOReader to the device (Also add them to CrossPoint): KOReader's bookmarks go to CrossPoint with KOReader's own place, and the device finds the page in its own file the next time it syncs that book.",
                "Each bookmark goes once, and one isn't added where the other side has a bookmark on the same page already. One you delete on the device is deleted in KOReader too (through AnnotationSync).",
                "Both directions need the book's file in Readync (for the page, its opening words and spotting duplicates). Places point at the right page when the Kindle and the device have the same edition.",
                "The device's bookmarks also help put highlights on their exact words: where its page starts is known, so a highlight that went under its chapter is tried again when new bookmarks arrive around it.",
                "Readync only reads bookmarks from the device; it never changes or removes anything there unless you remove a bookmark in Readync.",
            ))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KoHlSheet(vm: AppViewModel, state: Snapshot, onClose: () -> Unit) {
    var server by remember { mutableStateOf(KOOFR_WEBDAV) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Connect KOReader highlights & bookmarks", style = CpType.section, color = c.text)
            Quiet("The same storage the HighlightSync or AnnotationSync plugin syncs to in KOReader. Koofr's address is filled in.")
            state.moon?.let { m ->
                VSpace(10)
                PillButton("Use my Moon+ Reader Koofr account", { server = m.server; email = m.username; password = m.key })
            }
            VSpace(14)
            CpTextField(server, { server = it }, "WebDAV address", keyboard = KeyboardType.Uri)
            VSpace(12)
            CpTextField(email, { email = it }, "Email (your Koofr login)", keyboard = KeyboardType.Email)
            VSpace(12)
            CpTextField(password, { password = it }, "App password", password = true)
            VSpace(12)
            CpTextField(folder, { folder = it }, "Folder (optional)", placeholder = "The plugin's sync folder, e.g. /KOReader/highlights")
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Connect",
                onClick = {
                    busy = true; error = null
                    vm.addKoHighlights(server, email, password, folder) { e -> busy = false; if (e == null) onClose() else error = e }
                },
                busy = busy,
                enabled = server.isNotBlank() && email.isNotBlank() && password.isNotBlank(),
            )
            VSpace(16)
            Text("Setting up the plugin in KOReader", style = CpType.label, color = c.text)
            VSpace(6)
            for (line in listOf(
                "HighlightSync: Tools \u203A Highlight Sync \u203A Sync Cloud: add WebDAV with the Koofr address, your email and an app password, and pick a folder.",
                "AnnotationSync: Tools \u203A Cloud storage+ (KOReader 2026.07 or later) to add Koofr, then Tools \u203A Annotation Sync \u203A Settings \u203A Cloud settings to choose it.",
                "Sync a book once in KOReader so its file appears, then connect here. Leave the folder empty and Readync looks for it; type it if it isn't found.",
                "Both of the plugin's naming styles work. AnnotationSync's default (KOReader's document ID) matches books exactly; file names are matched by title and author.",
                "Readync only reads the plugin's files, unless you turn on Also give CrossPoint highlights and bookmarks to KOReader: then it adds to the book's file there (a copy of it as it was is kept next to it). It never makes new files.",
            )) Text("\u2022 $line", style = CpType.body, color = c.textMid, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

/** Koofr's WebDAV address for your own files. */
internal const val KOOFR_WEBDAV = "https://app.koofr.net/dav/Koofr"

/** Step by step: a free Koofr account, Moon+ Reader syncing to it, and Readync reading it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoonGuideSheet(onClose: () -> Unit) {
    val c = Cp.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    var copied by remember { mutableStateOf(false) }
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Moon+ Reader with Koofr", style = CpType.section, color = c.text)
            Quiet("Moon+ Reader saves where you are in each book to your Koofr storage; Readync reads it from there. Koofr's free plan is plenty: each book's sync file is a few bytes.")
            VSpace(16)
            GuidePart("1", "Make a Koofr account", listOf(
                "Sign up for free at koofr.eu (or in the Koofr app).",
                "Use any email; remember it, it's your WebDAV username.",
            ))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 34.dp)) {
                PillButton("Open koofr.eu", { runCatching { links.openUri("https://koofr.eu") } })
            }
            VSpace(14)
            GuidePart("2", "Make an app password", listOf(
                "In Koofr on the web: your profile picture › Preferences › Password.",
                "Under App passwords, type a name (“Moon+ and Readync”) and tap Generate.",
                "Copy the password it shows. It's shown once, so keep it until you've finished both apps. (You can make a separate one for each app if you like.)",
            ))
            VSpace(14)
            GuidePart("3", "Turn on sync in Moon+ Reader", listOf(
                "Open Moon+ Reader › Options (the menu) › Sync (in some versions: Misc › Sync).",
                "Turn on “Sync reading positions via” WebDAV, and fill in:",
                "WebDAV address: $KOOFR_WEBDAV",
                "Username: your Koofr email · Password: the app password.",
                "Tap Test, or save, then open any book and turn a page so it writes its first sync file.",
                "Older Moon+ Reader versions have cloud sync in Moon+ Reader Pro only; if you don't see WebDAV, that's why.",
            ))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 34.dp)) {
                PillButton(if (copied) "Copied" else "Copy the address", {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(KOOFR_WEBDAV)); copied = true
                })
            }
            VSpace(14)
            GuidePart("4", "Connect it in Readync", listOf(
                "Here, under Reading from › Moon+ Reader › Connect.",
                "The Koofr address is already filled in; add the same email and app password.",
                "Readync finds Moon+ Reader's folder on its own (in Koofr it's Apps › Books › .Moon+ › Cache, one \u201C.po\u201D file per book) and starts following your books on the next sync.",
            ))
            VSpace(14)
            GuidePart("5", "How it works from then on", listOf(
                "Each sync, Readync reads where you are in every book Moon+ Reader has synced, and your highlights and notes in them.",
                "Books already in your library are matched by title (Moon+ keeps the real one with your highlights) and author, and move ahead when you've read further in Moon+.",
                "Books you start in Moon+ that aren't in your library yet are added, and follow your “Auto-sync new books” setting.",
                "Readync never writes to Koofr or changes anything in Moon+ Reader.",
            ))
            VSpace(14)
            Quiet("Tip: book files named “Title - Author.epub” (how Calibre names them) match best. Using Nextcloud or another WebDAV service? The steps are the same with its WebDAV address.", color = c.faint)
        }
    }
}

@Composable
internal fun GuidePart(n: String, title: String, lines: List<String>) {
    val c = Cp.colors
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(24.dp).clip(CpShapes.pill).background(c.accentTint), contentAlignment = Alignment.Center) {
            Text(n, style = CpType.label, color = c.accentText)
        }
        HSpace(10)
        Column(Modifier.weight(1f)) {
            Text(title, style = CpType.bodyStrong, color = c.text)
            VSpace(4)
            for (l in lines) Text("• $l", style = CpType.body, color = c.textMid, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
    VSpace(8)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KosyncSheet(vm: AppViewModel, onClose: () -> Unit) {
    var server by remember { mutableStateOf(io.github.prithirajn.readync.source.KosyncClient.SUGGESTED_SERVER) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val c = Cp.colors
    GuardedSheet(
        dragHandle = { SheetGrip() },
        onDismissRequest = onClose,
        sheetState = rememberSheetState(skipPartiallyExpanded = true),
        shape = CpShapes.sheet,
        containerColor = c.page,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Add a KOSync server", style = CpType.section, color = c.text)
            Quiet("The same server, username and password as in KOReader's Progress sync settings. KOReader's own server is filled in.")
            VSpace(16)
            CpTextField(server, { server = it }, "Server", keyboard = KeyboardType.Uri)
            VSpace(12)
            CpTextField(username, { username = it }, "Username")
            VSpace(12)
            CpTextField(password, { password = it }, "Password", password = true)
            error?.let { VSpace(10); Text(it, style = CpType.small, color = c.errorText) }
            VSpace(16)
            BigButton(
                "Add",
                onClick = {
                    busy = true; error = null
                    vm.addKosync(server, username, password) { e -> busy = false; if (e == null) onClose() else error = e }
                },
                busy = busy,
                enabled = username.isNotBlank() && password.isNotEmpty(),
            )
            VSpace(12)
            Quiet("Only a hash of the password is kept, encrypted on this phone, as KOReader does. Books are matched by KOReader's document ID, so set KOReader to the same \u201CDocument matching\u201D method as your CrossPoint (binary or filename).")
        }
    }
}

/** Librera through its sync folder: chosen once; every device's places in it come in. */
@Composable
internal fun LibreraCard(vm: AppViewModel, state: Snapshot, onRemoved: () -> Unit) {
    val c = Cp.colors
    val lib = io.github.prithirajn.readync.source.Librera
    val folder = lib.folder(state)
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.setLibreraFolder(it) } }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (folder == null) {
                Quiet("Read in Librera? It keeps each book's place in its sync folder (the Librera folder on your phone, kept in step across devices by its Google Drive sync or another sync app). Choose that folder and your places reach your trackers too; books you start in Librera are added to your library.")
                VSpace(10)
                Text("In Librera first:", style = CpType.label, color = c.text)
                Quiet("Settings \u2192 Sync: turn on syncing (Google Drive, or point its Profiles folder at a folder your sync app keeps).")
                VSpace(12)
                PillButton("Choose Librera's folder", { pick.launch(null) }, outlined = false)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Librera", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("Librera", style = CpType.bodyStrong, color = c.text)
                        val err = lib.error(state)
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 3)
                        else lib.okAt(state).takeIf { it > 0 }?.let { AnimatedQuiet("Checked ${ago(it)}", color = c.faint, maxLines = 1) }
                    }
                }
                VSpace(12)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Check now", { vm.checkLibrera() })
                    PillButton("Change folder", { pick.launch(null) })
                    PillButton("Remove", { vm.removeLibrera(); onRemoved() }, danger = true)
                }
            }
        }
    }
}


/**
 * KOReader's own "Calibre wireless connect", with Readync as Calibre (20 Dec): nothing installed on
 * the reader, two KOReader settings once, then Connect (or a gesture) when Readync is listening.
 */
@Composable
internal fun KoCalibreCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val x = state.extras
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val until = x[io.github.prithirajn.readync.sync.KoCalibreReceive.UNTIL]?.toLongOrNull() ?: 0L
    // Left behind by an update or a stopped app: not listening, whatever "until" says.
    val listening = until > now && io.github.prithirajn.readync.sync.KoCalibreReceive.running
    // The minutes left kept current while listening.
    androidx.compose.runtime.LaunchedEffect(until) { while (until > System.currentTimeMillis()) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(20_000) }; now = System.currentTimeMillis() }
    var pw by remember { mutableStateOf(x[io.github.prithirajn.readync.sync.KoCalibreReceive.PASSWORD] ?: "") }
    var how by remember { mutableStateOf(false) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Through KOReader's Calibre connection", style = CpType.label, color = c.text)
            VSpace(4)
            Quiet("Nothing to install on the reader: KOReader connects to Readync as if it were Calibre, on the same Wi-Fi or this phone's hotspot. Where you are, highlights, notes, bookmarks, rating and review come in from every book KOReader has opened.")
            val okAt = x[io.github.prithirajn.readync.sync.KoCalibreReceive.OK_AT]?.toLongOrNull()
            x[io.github.prithirajn.readync.sync.KoCalibreReceive.INFO]?.let { info ->
                VSpace(8)
                Quiet(info + (okAt?.let { " \u00B7 ${ago(it)}" } ?: ""), color = c.faint)
            }
            x[io.github.prithirajn.readync.sync.KoCalibreReceive.ERROR]?.let { VSpace(6); Quiet(it, color = c.errorText) }
            VSpace(10)
            if (listening) {
                val left = ((until - now) / 60_000L).coerceAtLeast(0) + 1
                Quiet("Listening for KOReader, about $left min left. In KOReader: Calibre \u203A Connect.", color = c.textMid)
                VSpace(8)
                PillButton("Stop listening", { vm.koCalibreStop() })
            } else {
                PillButton("Receive from KOReader", { vm.koCalibreStart() }, outlined = false)
            }
            VSpace(8)
            PillButton(if (how) "Hide the steps" else "How to set up KOReader", { how = !how })
            if (how) {
                VSpace(8)
                Quiet("Once, in KOReader (top menu \u203A Tools or the search menu \u203A Calibre):")
                Quiet("1. Wireless settings \u203A Inbox folder: pick the reader's main storage (Kindle: /mnt/us, Kobo: /mnt/onboard, PocketBook: /mnt/ext1, Android: its main storage). That lets Readync reach KOReader's own folder and every book's settings.")
                Quiet("2. Leave the server address unset: KOReader finds Readync by itself.")
                Quiet("Each time: tap Receive from KOReader here, then Calibre \u203A Connect in KOReader. A gesture can be set to \u201CCalibre wireless connect\u201D for one swipe.")
                Quiet("If the reader only does 2.4 GHz Wi-Fi and doesn't see this phone's hotspot, set the hotspot's band to 2.4 GHz, or use your home Wi-Fi.", color = c.faint)
                VSpace(10)
                CpTextField(pw, { pw = it; vm.setKoCalibrePassword(it) }, "Password (optional)", placeholder = "The one set in KOReader's Calibre settings")
                Quiet("With a password, only a KOReader that knows it can connect.", Modifier.padding(top = 6.dp), color = c.faint)
            }
        }
    }
}


/**
 * KOReader over Wi-Fi with nothing installed (24 Dec): its "Export highlights › XMNote" and its
 * WebDAV cloud storage (the statistics Cloud sync), both pointed at this phone (KoWifiReceive).
 */
@Composable
internal fun KoWifiCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val x = state.extras
    val R = io.github.prithirajn.readync.sync.KoWifiReceive
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val until = x[R.UNTIL]?.toLongOrNull() ?: 0L
    // Left behind by an update or a stopped app: not listening, whatever "until" says.
    val listening = until > now && R.running
    androidx.compose.runtime.LaunchedEffect(until) { while (until > System.currentTimeMillis()) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(20_000) }; now = System.currentTimeMillis() }
    var pw by remember { mutableStateOf(x[R.PASSWORD] ?: "") }
    var how by remember { mutableStateOf(false) }
    val ips = remember(listening) { R.addresses() }
    val port = io.github.prithirajn.readync.source.KoWifi.PORT
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("KOReader's highlight export and Cloud sync", style = CpType.label, color = c.text)
            VSpace(4)
            Quiet("Nothing to install on the reader. KOReader's own Export highlights (its XMNote choice) sends each book's highlights, notes, status and reading time per day to this phone; its Cloud sync (WebDAV) sends its reading statistics. On the same Wi-Fi or this phone's hotspot.")
            val okAt = x[R.OK_AT]?.toLongOrNull()
            x[R.INFO]?.let { info -> VSpace(8); Quiet(info + (okAt?.let { " \u00B7 ${ago(it)}" } ?: ""), color = c.faint) }
            x[R.ERROR]?.let { VSpace(6); Quiet(it, color = c.errorText) }
            VSpace(10)
            if (listening) {
                val left = ((until - now) / 60_000L).coerceAtLeast(0) + 1
                Quiet("Listening, about $left min left. This phone: " + (ips.joinToString(" or ").ifEmpty { "not on Wi-Fi: join the reader's Wi-Fi or turn on this phone's hotspot" }) + ", port $port.", color = c.textMid)
                VSpace(8)
                PillButton("Stop listening", { vm.koWifiStop() })
            } else {
                PillButton("Receive from KOReader", { vm.koWifiStart() }, outlined = false)
            }
            VSpace(8)
            PillButton(if (how) "Hide the steps" else "How to set up KOReader", { how = !how })
            if (how) {
                val ip = ips.firstOrNull() ?: "this phone's address"
                VSpace(8)
                Text("Highlights, notes, status and reading time", style = CpType.bodyStrong, color = c.text)
                Quiet("Once: KOReader's top menu \u203A Tools \u203A Export highlights \u203A Choose formats and services \u203A XMNote \u203A Set XMNote IP: $ip")
                Quiet("Each time: tap Receive from KOReader here, then in KOReader Export highlights \u203A Export from all books in history (or one book's \u201CExport all notes in current book\u201D). A gesture can run it in one swipe.")
                Quiet("Colours, styles and exact places: also tick Json in Choose formats and services. After an export, in KOReader's Cloud storage open Readync (set up as below) \u203A + \u203A Upload file, and pick the .json in KOReader's clipboard folder. Newer KOReader can do it by itself: Json \u203A Upload to cloud storage \u203A Readync. Each highlight then keeps its style and colour, at its place in the book.")
                Quiet("Not carried this way: KOnnotation's label names, stickers, handwriting; use KOReader's Calibre connection or SSH for those.", color = c.faint)
                VSpace(10)
                Text("Reading statistics", style = CpType.bodyStrong, color = c.text)
                Quiet("Once: KOReader's Cloud storage \u203A + \u203A WebDAV: address http://$ip:$port, any user name, the password below (or any, if none). Then Reading statistics \u203A Settings \u203A Cloud sync: pick it.")
                Quiet("Each time: Receive from KOReader here, then Reading statistics \u203A Synchronize now. Any file you Upload in KOReader's Cloud storage comes here too.")
                Quiet("The phone's address can change; if KOReader can't connect, check the one shown here while listening.", color = c.faint)
                VSpace(10)
                CpTextField(pw, { pw = it; vm.setExtra(R.PASSWORD, it.takeIf { v -> v.isNotBlank() }) }, "WebDAV password (optional)", placeholder = "Asked of KOReader's Cloud storage")
            }
        }
    }
}

/** Whether KOReader's own data comes in by any of its ways: a folder here, a sync plugin, SSH, Calibre or its exports. */
internal fun koReaderOn(state: Snapshot): Boolean = state.koSsh != null || io.github.prithirajn.readync.sync.KoCalibreReceive.readerOn(state)

/** Where you read in KOReader, as picked on the KOReader page ("here", "reader", "plugin"), in [Snapshot.extras]. */
internal const val KO_WHERE = "ko.where"

/** One way of bringing KOReader in, for the KOReader page's sections. */
internal class KoWay(val id: String, val title: String, val summary: String, val on: Boolean, val card: @Composable () -> Unit)

@Composable
private fun KoSection(text: String) {
    Text(text, style = CpType.label, color = Cp.colors.textMid, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp))
}


/** A Kobo's own library file (23 Dec): by cable, a sync app's folder, or over Wi-Fi from an SSH server on the Kobo. */
@Composable
internal fun KoboFileCard(vm: AppViewModel, state: Snapshot, onRemoved: () -> Unit) {
    val c = Cp.colors
    val kf = io.github.prithirajn.readync.source.KoboFile
    val folder = kf.folder(state)
    val ssh = kf.ssh(state)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.setKoboFileFolder(it) } }
    var host by remember(ssh?.host) { mutableStateOf(ssh?.host ?: "") }
    var port by remember(ssh?.port) { mutableStateOf((ssh?.port ?: 22).toString()) }
    var blank by remember(ssh?.password) { mutableStateOf(ssh?.password == "") }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (kf.on(state)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ServiceTile("Kobo", 40.dp)
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text("Kobo library file", style = CpType.bodyStrong, color = c.text)
                        val err = kf.error(state)
                        if (err != null) AnimatedQuiet(err, color = c.errorText, maxLines = 3)
                        else kf.okAt(state).takeIf { it > 0 }?.let { AnimatedQuiet("Read ${ago(it)}", color = c.faint, maxLines = 1) }
                    }
                }
                VSpace(12)
            } else {
                Quiet("Books you copied onto your Kobo yourself never reach Kobo's account, so neither Kobo's StoryGraph sync nor the Kobo source sees them. The Kobo keeps them in its own library file, with how far you are, which you've finished, and your highlights and notes. Readync reads that file (never changes it), so those books reach your trackers too.")
                VSpace(12)
            }
            Text("By cable", style = CpType.label, color = c.text)
            Quiet(if (folder != null) "Read whenever the Kobo is plugged in (or the chosen folder has the file)." else "Plug the Kobo into this phone with a USB-C cable (an OTG adapter for an older Kobo), tap Connect on the Kobo, then choose its drive. Or choose a folder a sync app (Syncthing on the Kobo) keeps its .kobo folder in.")
            VSpace(8)
            PillButton(if (folder != null) "Change drive or folder" else "Choose the Kobo's drive or folder", { pick.launch(null) }, outlined = folder != null)
            VSpace(16)
            Text("Over Wi-Fi", style = CpType.label, color = c.text)
            Quiet("Kobo has no wireless file sharing of its own, so this needs an SSH server on the Kobo: NiLuJe's tools for Kobo (with NickelMenu to switch it on) run one beside Kobo's own reader, no KOReader needed. Then Readync reads the file whenever the Kobo is awake on this Wi-Fi.")
            VSpace(8)
            CpTextField(host, { host = it }, label = "The Kobo's address (Settings › Device information › IP)")
            VSpace(6)
            CpTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = "Port")
            VSpace(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sign in with its empty root password", style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                CpToggle(blank, { blank = it }, "Sign in with its empty root password")
            }
            if (!blank) Quiet("Otherwise Readync makes a key: copy it and add it as one line of /usr/local/niluje/usbnet/etc/authorized_keys on the Kobo (NiLuJe's tools; another SSH package has its own place). Its SSH server lets anyone in without a password unless that's been turned off, so the empty password usually works as it is.", color = c.faint)
            VSpace(8)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Save", { if (host.isNotBlank()) vm.setKoboSsh(host, port.toIntOrNull() ?: 22, "root", blank) }, outlined = false)
                ssh?.publicKey?.takeIf { !blank }?.let { pub ->
                    PillButton("Copy Readync's key", {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        runCatching { cm.setPrimaryClip(android.content.ClipData.newPlainText("Readync key", pub)) }
                        vm.notify("Key copied", "Add it to the Kobo's authorized_keys.")
                    })
                }
            }
            if (kf.on(state)) {
                VSpace(16)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Check now", { vm.checkKoboFile() })
                    PillButton("Remove", { vm.removeKoboFile(); onRemoved() }, danger = true)
                }
            }
        }
    }
}
