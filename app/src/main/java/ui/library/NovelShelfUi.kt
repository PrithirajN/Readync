package io.github.prithirajn.readync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.NovelShelf
import io.github.prithirajn.readync.sync.DeviceSends
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

// Web novels on the reader (8 Dec): find a story on Royal Road, Scribble Hub or AO3 (search,
// a link, or Royal Road's lists), download it as one EPUB, and keep every such book up to date,
// all under Sync › Devices. The books are the same ones the reader's web novel plugin keeps.

private fun statusWord(s: String) = s.lowercase().replaceFirstChar { it.uppercase() }

/** A running or waiting web novel job, and its step. */
private fun shelfBusy(state: Snapshot, live: Map<String, String>): Pair<DeviceSends.Job, String?>? =
    DeviceSends.jobs(state).filter { (it.kind == DeviceSends.Kind.SHELF || it.kind == DeviceSends.Kind.WEBNOVEL) && (it.state == DeviceSends.State.SENDING || it.state == DeviceSends.State.WAITING) }
        .minByOrNull { if (it.state == DeviceSends.State.SENDING) 0 else 1 }?.let { it to live[it.id] }

/** The section on Sync › Devices: Find a web novel, and the books in the reader's index. */
@Composable
internal fun ShelfSection(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val live by DeviceSends.live.collectAsState()
    val books = remember(state.extras[DeviceSends.SHELF_LIB]) { DeviceSends.shelf(state) }
    var finding by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val busy = shelfBusy(state, live)
    DeviceLabel("Web novels on your reader", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    RisoList {
        NavRow(io.github.prithirajn.readync.R.drawable.lucide_search, "Find a web novel", "Search Royal Road, Scribble Hub or AO3, paste a link, or browse Royal Road's lists") { finding = true }
    }
    VSpace(8)
    CpCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            busy?.let { (job, step) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(job.title, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Quiet(step ?: if (job.state == DeviceSends.State.WAITING) "Waiting for your CrossPoint" else "Starting", color = c.accentText, maxLines = 2)
                    }
                    if (job.state == DeviceSends.State.SENDING) PillButton("Stop", { vm.shelfStop() })
                }
                VSpace(10)
            }
            if (books.isEmpty()) {
                Quiet(
                    if (state.extras[DeviceSends.SHELF_LIB] == null) "Books downloaded here or with the reader's web novel plugin are listed once the reader's index is read."
                    else "None yet. Find a web novel to download one.",
                    color = c.faint,
                )
            } else {
                val newTotal = books.sumOf { it.newCount ?: 0 }
                Quiet("${books.size} books" + if (newTotal > 0) " · $newTotal new chapters to add" else "", color = c.faint)
                books.forEach { b ->
                    RowDivider()
                    Row(Modifier.fillMaxWidth().clickable { opened = b.id }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.title, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Quiet(listOfNotNull(b.source.siteName, statusWord(b.status), "${b.chapters}" + (b.online?.takeIf { it != b.chapters }?.let { " of $it" } ?: "") + " chapters",
                                b.range?.let { "from ${it.from}" + (it.to?.let { t -> " to $t" } ?: "") }).joinToString(" · "), color = c.faint, maxLines = 1)
                            if ((b.newCount ?: 0) > 0) Quiet("${b.newCount} new", color = c.accentText)
                        }
                        PillButton("Update", { vm.shelfGet(b.url, b.title) })
                    }
                }
            }
            VSpace(10)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (books.isNotEmpty()) {
                    PillButton("Check all", { vm.shelfAll(update = false) })
                    PillButton("Update all", { vm.shelfAll(update = true) })
                }
                PillButton(if (loading) "Reading…" else "Read index", {
                    if (!loading) { loading = true; said = null; vm.loadShelf { ok -> loading = false; said = if (ok) null else "Your reader didn't answer. Open File transfer on it, on this Wi-Fi." } }
                })
            }
            said?.let { VSpace(6); Quiet(it, color = c.faint) }
            VSpace(12)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Include pictures", style = CpType.bodyStrong, color = c.text)
                    Quiet("Chapter pictures as small grayscale JPEGs, sized for the reader", color = c.faint)
                }
                CpToggle(state.extras[DeviceSends.SHELF_IMAGES] != "0", { vm.setShelfImages(it) }, "Include pictures")
            }
        }
    }
    if (finding) FindNovelSheet(vm, state) { finding = false }
    opened?.let { id -> books.firstOrNull { it.id == id }?.let { ShelfBookSheet(vm, it) { opened = null } } }
}

/** One book in the reader's index: its chapter range, Update and Download all again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShelfBookSheet(vm: AppViewModel, b: NovelShelf.Entry, onClose: () -> Unit) {
    val c = Cp.colors
    var from by remember { mutableStateOf(b.range?.from?.toString() ?: "") }
    var to by remember { mutableStateOf(b.range?.to?.toString() ?: "") }
    var again by remember { mutableStateOf(false) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    fun range() = NovelShelf.Range(from.toIntOrNull()?.coerceAtLeast(1) ?: 1, to.toIntOrNull()?.takeIf { it > 0 })
    GuardedSheet(dragHandle = { SheetGrip() }, onDismissRequest = onClose, sheetState = rememberSheetState(skipPartiallyExpanded = true), shape = CpShapes.sheet, containerColor = c.page) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text(b.title, style = CpType.section, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Quiet(listOf(b.author, b.source.siteName, statusWord(b.status)).filter { it.isNotBlank() }.joinToString(" · "))
            VSpace(6)
            Quiet("${b.chapters} chapters in the book" + (b.online?.let { ", $it on ${b.source.siteName}" } ?: "") + (b.newCount?.takeIf { it > 0 }?.let { ", $it new" } ?: "") +
                ". On the reader at ${b.path}.", color = c.faint)
            if (b.genres.isNotEmpty()) { VSpace(4); Quiet(b.genres.take(6).joinToString(" · "), color = c.faint, maxLines = 2) }
            VSpace(16)
            DeviceLabel("Chapters")
            VSpace(6)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) { CpTextField(from, { from = it.filter(Char::isDigit) }, "From", placeholder = "1", keyboard = KeyboardType.Number) }
                Column(Modifier.weight(1f)) { CpTextField(to, { to = it.filter(Char::isDigit) }, "To", placeholder = "Newest", keyboard = KeyboardType.Number) }
            }
            VSpace(6)
            Quiet("Kept for this book. Leave To empty to keep adding new chapters as they come out.", color = c.faint)
            VSpace(16)
            BigButton("Update", { vm.shelfGet(b.url, b.title, range()); onClose() })
            VSpace(8)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillButton(if (again) "Tap again to download all" else "Download all again", {
                    if (again) { vm.shelfGet(b.url, b.title, range(), fresh = true); onClose() } else again = true
                }, danger = again)
                PillButton("Open on ${b.source.siteName}", { runCatching { uri.openUri(b.url) } })
            }
            VSpace(8)
            Quiet("Updating adds only the chapters the book doesn't have. Your place and highlights are moved with their chapters either way.", color = c.faint)
        }
    }
}

/** Search, a pasted link, or Royal Road's lists; each result can be downloaded to the reader. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FindNovelSheet(vm: AppViewModel, state: Snapshot, onClose: () -> Unit) {
    val c = Cp.colors
    var site by remember { mutableStateOf(NovelShelf.Src.RR) }
    var query by remember { mutableStateOf("") }
    var list by remember { mutableStateOf("trending") }
    var genre by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val results = remember { mutableStateListOf<NovelShelf.Found>() }
    var label by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var done by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableIntStateOf(0) }
    val inIndex = remember(state.extras[DeviceSends.SHELF_LIB]) { DeviceSends.shelf(state).map { it.id }.toSet() }
    val queued = remember { mutableStateListOf<String>() }

    // Reads pages until there's a screenful after the status filter (up to 3 pages a tap).
    fun more() {
        if (busy || done) return
        busy = true
        var reads = 0
        fun next() {
            page++
            vm.shelfFind(site, query, browsing, genre, page) { got, err ->
                val fresh = got.filter { f -> results.none { it.id == f.id } }
                if (err != null) { said = err; done = true }
                if (fresh.isEmpty()) done = true
                results += fresh
                reads++
                val visible = results.count { status == null || it.status == status }
                if (!done && visible < shown + 5 && reads < 3) next() else { shown = minOf(visible, shown + 5); busy = false; if (results.isEmpty() && err == null) said = "Nothing found" + if (status != null) " with that status" else "" }
            }
        }
        next()
    }
    fun start(browse: String?, name: String) {
        results.clear(); page = 0; done = false; shown = 0; said = null; browsing = browse; label = name; busy = false
        more()
    }
    GuardedSheet(dragHandle = { SheetGrip() }, onDismissRequest = onClose, sheetState = rememberSheetState(skipPartiallyExpanded = true), shape = CpShapes.sheet, containerColor = c.page) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Text("Find a web novel", style = CpType.section, color = c.text)
            Quiet("Downloads go to your CrossPoint as one EPUB each, with a cover. Later updates add only new chapters.", color = c.faint)
            VSpace(14)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NovelShelf.Src.entries.forEach { s -> PillButton(s.siteName, { site = s }, outlined = site != s) }
            }
            VSpace(10)
            CpTextField(query, { query = it }, "Title or link", placeholder = "Search ${site.siteName}, or paste a story's link")
            VSpace(8)
            BigButton(if (NovelShelf.storyLink(query) != null) "Open link" else "Search", {
                if (query.isNotBlank()) start(null, if (NovelShelf.storyLink(query) != null) "From your link" else "${site.siteName} results for “${query.trim()}”")
            }, enabled = query.isNotBlank() && !busy)
            VSpace(18)
            DeviceLabel("Browse Royal Road")
            VSpace(6)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NovelShelf.LISTS.forEach { (k, n) -> PillButton(n, { list = k }, outlined = list != k) }
            }
            VSpace(6)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NovelShelf.GENRES.forEach { (k, n) -> PillButton(n, { genre = k }, outlined = genre != k) }
            }
            VSpace(8)
            PillButton("Browse", {
                start(list, NovelShelf.LISTS.first { it.first == list }.second + (NovelShelf.GENRES.firstOrNull { it.first == genre && genre.isNotEmpty() }?.let { " · ${it.second}" } ?: ""))
            })
            VSpace(14)
            DeviceLabel("Show")
            VSpace(6)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf<String?>(null) + listOf("ONGOING", "COMPLETED", "HIATUS")).forEach { s ->
                    PillButton(s?.let(::statusWord) ?: "Any status", { status = s; shown = results.count { status == null || it.status == status } }, outlined = status != s)
                }
            }
            VSpace(10)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) { CpTextField(from, { from = it.filter(Char::isDigit) }, "Chapters from", placeholder = "1", keyboard = KeyboardType.Number) }
                Column(Modifier.weight(1f)) { CpTextField(to, { to = it.filter(Char::isDigit) }, "To", placeholder = "Newest", keyboard = KeyboardType.Number) }
            }
            label?.let { VSpace(16); Text(it, style = CpType.bodyStrong, color = c.text) }
            said?.let { VSpace(6); Quiet(it, color = c.faint) }
            val visible = results.filter { status == null || it.status == status }
            visible.take(maxOf(shown, 5)).forEach { f ->
                VSpace(10)
                CpCard {
                    Row(Modifier.padding(12.dp)) {
                        BookCover(f.coverUrl.ifEmpty { null }, f.title, 52.dp, 78.dp)
                        HSpace(12)
                        Column(Modifier.weight(1f)) {
                            Text(f.title, style = CpType.bodyStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Quiet(listOfNotNull(f.author?.takeIf { it.isNotBlank() }, f.source.siteName).joinToString(" · "), maxLines = 1)
                            Quiet(listOfNotNull(statusWord(f.status).takeIf { f.status != "UNKNOWN" }, f.chapters?.let { "$it chapters" }).joinToString(" · "), color = c.faint)
                            if (f.genres.isNotEmpty()) Quiet(f.genres.take(5).joinToString(" · "), color = c.faint, maxLines = 1)
                            var open by remember(f.id) { mutableStateOf(false) }
                            if (f.blurb.isNotBlank()) Quiet(f.blurb, modifier = Modifier.clickable { open = !open }, color = c.textMid, maxLines = if (open) Int.MAX_VALUE else 3)
                            VSpace(8)
                            val have = f.id in inIndex
                            val sent = f.id in queued
                            PillButton(
                                when { sent -> "Added to sends"; have -> "Update on reader"; else -> "Download" },
                                {
                                    if (!sent) {
                                        val r = if (from.isNotEmpty() || to.isNotEmpty()) NovelShelf.Range(from.toIntOrNull()?.coerceAtLeast(1) ?: 1, to.toIntOrNull()?.takeIf { it > 0 }) else null
                                        vm.shelfGet(f.url, f.title, r); queued += f.id
                                    }
                                },
                                outlined = have || sent,
                            )
                        }
                    }
                }
            }
            if (results.isNotEmpty() && (visible.size > shown || !done)) {
                VSpace(10)
                PillButton(if (busy) "Loading…" else if (visible.size > shown) "Show more (${visible.size - shown} ready)" else "Show more", {
                    if (visible.size > shown) shown = minOf(visible.size, shown + 5) else more()
                })
            } else if (busy) { VSpace(10); Quiet("Looking…", color = c.faint) }
        }
    }
    LaunchedEffect(Unit) { if (state.extras[DeviceSends.SHELF_LIB] == null) vm.loadShelf { } }
}
