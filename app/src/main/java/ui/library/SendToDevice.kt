package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.BookCopies
import io.github.prithirajn.readync.source.NovelShelf
import io.github.prithirajn.readync.sync.DeviceSends
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

// Send to CrossPoint (8 Dec): the same button and sheet wherever an EPUB is (a book's page, a web
// novel, a catalog, a shared file), and the sends listed under Sync › Devices.

/** What a book can send: a web novel made into an EPUB, or the book's own copy here. Null when neither. */
internal enum class SendWhat { WEBNOVEL, COPY }

internal fun sendWhat(context: android.content.Context, state: Snapshot, book: Book): SendWhat? {
    if (state.account == null) return null
    val web = state.webNovels[book.document]
    // The reader's copy of a web novel sent from here: sent again from that first book's record.
    val base = state.extras["device.for.${book.document}"]
    if (NovelShelf.canBuild(web) && (book.origin != null || base != null || state.extras[DeviceSends.pathKey(book.document)] != null)) return SendWhat.WEBNOVEL
    // A book already on the reader (from CrossPoint) isn't sent again.
    if (book.origin == null) return null
    if (BookCopies.has(context, book.document)) return SendWhat.COPY
    return null
}

/** The book's line about the reader: sending now, on it, waiting or failed, else what Send would do. */
internal fun deviceLine(state: Snapshot, book: Book, live: Map<String, String>): String? {
    val jobs = DeviceSends.jobs(state).filter { it.document == book.document || it.document == state.extras["device.for.${book.document}"] }
    val now = jobs.firstOrNull { it.state == DeviceSends.State.SENDING }
    if (now != null) return live[now.id] ?: "Sending to your CrossPoint"
    jobs.firstOrNull { it.state == DeviceSends.State.WAITING }?.let { return "Waiting for your CrossPoint" }
    val last = jobs.maxByOrNull { it.at } ?: return null
    return when (last.state) {
        DeviceSends.State.DONE -> "On your CrossPoint" + (last.note?.let { " · $it" } ?: "")
        DeviceSends.State.FAILED -> "Not sent: " + (last.note ?: "couldn't reach the reader")
        else -> null
    }
}

/** A book's "Send to CrossPoint" and what's happened to its sends. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SendToCrossPointSheet(vm: AppViewModel, state: Snapshot, book: Book, onClose: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current.applicationContext
    val live by DeviceSends.live.collectAsState()
    val what = remember(book.document, state.webNovels, state.extras) { sendWhat(context, state, book) }
    val web = state.webNovels[book.document]
    val base = state.extras["device.for.${book.document}"] ?: book.document
    GuardedSheet(dragHandle = { SheetGrip() }, onDismissRequest = onClose, sheetState = rememberSheetState(skipPartiallyExpanded = true), shape = CpShapes.sheet, containerColor = c.page) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BookCover(book.coverUrl, book.displayTitle, 44.dp, 66.dp)
                HSpace(14)
                Column(Modifier.weight(1f)) {
                    Text("Send to CrossPoint", style = CpType.section, color = c.text)
                    Quiet(book.displayTitle, maxLines = 2)
                }
            }
            VSpace(12)
            Quiet(
                when (what) {
                    SendWhat.WEBNOVEL -> "The story as one EPUB from ${web?.site}" + (web?.chapters?.let { ", $it chapters" } ?: "") +
                        ". Sending again replaces it on the reader: new chapters go on the end, so your highlights, bookmarks and place stay where they were."
                    SendWhat.COPY -> "This book's copy here. If it's already on the reader, that file is replaced (same place, same name), so there's only ever one."
                    null -> "There's nothing to send for this book yet: no copy of it here."
                },
            )
            deviceLine(state, book, live)?.let { VSpace(10); Text(it, style = CpType.bodyStrong, color = c.accentText) }
            if (what == SendWhat.WEBNOVEL) {
                VSpace(14)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Send new chapters by themselves", style = CpType.bodyStrong, color = c.text)
                        Quiet("After a sync finds new chapters, the book goes to the reader again the next time it's on File transfer.", color = c.faint)
                    }
                    CpToggle(state.extras[DeviceSends.autoKey(book.document)] == "1", { vm.setDeviceAuto(book.document, it) }, "Send new chapters by themselves")
                }
            }
            VSpace(16)
            ReaderLine(vm, state)
            VSpace(16)
            BigButton("Send to CrossPoint", { vm.sendBookToDevice(book.document, what == SendWhat.WEBNOVEL); onClose() }, enabled = what != null)
            VSpace(8)
            Quiet("Your reader and this phone on the same Wi-Fi, with File transfer open on the reader. Keep “Document matching” on Filename in the reader's sync settings, so its sync keeps knowing the book when it's sent again.", color = c.faint)
        }
    }
}

/** Which reader: the one found on this Wi-Fi, or an address typed in; and the folder new books go to. */
@Composable
internal fun ReaderLine(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var looking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val host = state.extras[DeviceSends.HOST]
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            DeviceLabel("Your reader")
            Text(
                host?.let { (state.extras[DeviceSends.HOST_NAME]?.let { n -> "$n · " } ?: "") + it } ?: "Not found yet",
                style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            said?.let { Quiet(it, color = c.faint) }
        }
        PillButton(if (looking) "Looking…" else "Find it", {
            if (!looking) { looking = true; said = null; vm.findReader { f -> looking = false; said = f?.let { "Found ${it.name}" } ?: "No reader answered. Open File transfer on it, on this Wi-Fi." } }
        })
        HSpace(6)
        PillButton(if (editing) "Done" else "Address", { editing = !editing })
    }
    if (editing) {
        var addr by remember { mutableStateOf(host ?: "") }
        var folder by remember { mutableStateOf(state.extras[DeviceSends.FOLDER] ?: "/") }
        VSpace(8)
        CpTextField(addr, { addr = it }, "Address", placeholder = "192.168.1.40 or crosspoint.local")
        VSpace(8)
        CpTextField(folder, { folder = it }, "Folder for new books", placeholder = "/")
        VSpace(8)
        PillButton("Save", {
            vm.setReaderFolder(folder)
            vm.setReaderAddress(addr) { ok -> said = if (ok) "It answered" else "Saved; it didn't answer just now"; editing = false }
        })
    }
}

/**
 * Sync › Devices (8 Dec, his call: where the log was): Send to CrossPoint in one place. Your
 * reader, what you can send (an EPUB on this phone, your catalogs, web novels, books with a copy
 * here) and every send with how it went. The same sends also start from a book's page, a web
 * novel's card, Catalogs and the share menu.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun DevicesPage(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = LocalContext.current
    val live by DeviceSends.live.collectAsState()
    // The reader.
    DeviceLabel("Your CrossPoint", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    CpCard {
        Column(Modifier.padding(16.dp)) {
            ReaderLine(vm, state)
            VSpace(8)
            Quiet("Open File transfer on the reader, on the same Wi-Fi as this phone. Sends wait for it and are tried again after each sync.", color = c.faint)
        }
    }
    // What to send.
    VSpace(16)
    DeviceLabel("Send", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    val pickEpub = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur -> if (cur.moveToFirst()) cur.getString(0) else null }
            }.getOrNull()
            vm.sendFileToDevice(uri, name)
        }
    }
    RisoList {
        NavRow(io.github.prithirajn.readync.R.drawable.lucide_upload, "An EPUB on this phone", "Pick a file; or share one to Readync from any app") { pickEpub.launch(arrayOf("application/epub+zip")) }
        RowDivider()
        NavRow(io.github.prithirajn.readync.R.drawable.lucide_globe, "From your catalogs", "Discover › Catalogs: Send to CrossPoint on any EPUB") { AppActions.pending.value = AppAction.Catalogs }
    }
    // Web novels on the reader: find and download, Check all, Update all.
    VSpace(16)
    ShelfSection(vm, state)
    // Web novels: one EPUB each, growing with the story.
    val webBooks = remember(state.webNovels, state.books, state.extras, state.account) {
        state.webNovels.keys.mapNotNull { state.books[it] }.filter { sendWhat(context, state, it) == SendWhat.WEBNOVEL }.sortedBy { it.displayTitle }
    }
    var opened by remember { mutableStateOf<String?>(null) }
    if (webBooks.isNotEmpty()) {
        VSpace(16)
        DeviceLabel("Web novels you track", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        CpCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                webBooks.forEachIndexed { i, b ->
                    if (i > 0) RowDivider()
                    val w = state.webNovels[b.document]
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.displayTitle, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Quiet(deviceLine(state, b, live) ?: listOfNotNull(w?.site, w?.chapters?.let { "$it chapters" }).joinToString(" · "), color = c.faint, maxLines = 2)
                            if (state.extras[DeviceSends.autoKey(b.document)] == "1") Quiet("New chapters go by themselves", color = c.accentText)
                        }
                        PillButton("Send", { opened = b.document })
                    }
                }
            }
        }
    }
    // Books with a copy here (from your catalogs), not on the reader already.
    val copies by BookCopies.copies.collectAsState()
    val copyBooks = remember(copies, state.books, state.account) {
        copies.keys.mapNotNull { state.books[it] }.filter { sendWhat(context, state, it) == SendWhat.COPY }.sortedBy { it.displayTitle }
    }
    if (copyBooks.isNotEmpty()) {
        var all by remember { mutableStateOf(false) }
        VSpace(16)
        DeviceLabel("Books with a copy here", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        CpCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                (if (all) copyBooks else copyBooks.take(8)).forEachIndexed { i, b ->
                    if (i > 0) RowDivider()
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.displayTitle, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Quiet(deviceLine(state, b, live) ?: (b.author ?: ""), color = c.faint, maxLines = 1)
                        }
                        PillButton("Send", { opened = b.document })
                    }
                }
                if (copyBooks.size > 8 && !all) { VSpace(4); PillButton("All ${copyBooks.size}", { all = true }); VSpace(8) }
            }
        }
    }
    opened?.let { d -> state.books[d]?.let { b -> SendToCrossPointSheet(vm, state, b) { opened = null } } }
    // Every send, newest first.
    VSpace(16)
    DeviceLabel("Sent", color = c.quiet, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
    SentList(vm, state)
}

/** Every send, newest first, with how it went and Try again. */
@Composable
internal fun SentList(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val live by DeviceSends.live.collectAsState()
    val jobs = remember(state.extras) { DeviceSends.jobs(state) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (jobs.isEmpty()) Quiet("Nothing sent yet. One book is one file on the reader: sending it again replaces it.", color = c.faint)
            jobs.take(30).forEachIndexed { i, j ->
                if (i > 0) { VSpace(10); RowDivider(); VSpace(10) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(j.title, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Quiet(
                            when (j.state) {
                                DeviceSends.State.SENDING -> live[j.id] ?: "Sending"
                                DeviceSends.State.WAITING -> j.note ?: "Waiting for the reader"
                                DeviceSends.State.DONE -> "On the reader" + (j.path?.let { " · $it" } ?: "") + (j.note?.let { " · $it" } ?: "")
                                DeviceSends.State.FAILED -> "Not sent: " + (j.note ?: "couldn't reach the reader")
                            } + " · " + ago(j.at * 1000),
                            color = if (j.state == DeviceSends.State.FAILED) c.accentText else c.faint, maxLines = 3,
                        )
                    }
                    if (j.state == DeviceSends.State.FAILED || j.state == DeviceSends.State.WAITING) {
                        PillButton("Try again", { vm.retryDeviceSend(j.id) })
                        HSpace(6)
                    }
                    if (j.state != DeviceSends.State.SENDING) PillButton("Remove", { vm.removeDeviceSend(j.id) })
                }
            }
        }
    }
}
