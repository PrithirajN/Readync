package io.github.prithirajn.readync.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType

/** Highlights, quotes and notes sent on to Readwise, Notion, Obsidian and the other places after each sync. */
@Composable
fun ExportsCard(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var busy by remember { mutableStateOf(false) }
    Quiet("Every highlight, quote and note (with your note on it) goes on after each sync, from every book and every source. Your trackers aren't involved.", color = c.faint)
    VSpace(16)
    ReadwiseExport(vm, state)
    VSpace(12)
    NotionExport(vm, state)
    VSpace(12)
    ObsidianExport(vm, state)
    MoreExportsSection(vm, state)
    if (state.readwiseToken != null || state.notionToken != null || state.obsidianFolder != null || io.github.prithirajn.readync.sync.MoreExports.places.any { io.github.prithirajn.readync.sync.MoreExports.on(state, it.id) }) {
        VSpace(16)
        BigButton("Export now", { busy = true; vm.exportNow { busy = false } }, busy = busy)
    }
}

@Composable
private fun ExportStatus(state: Snapshot, name: String, connected: String, done: Boolean = true) {
    val c = Cp.colors
    Text(connected, style = CpType.bodyStrong, color = c.text)
    val err = state.exportErrors[name]
    if (err != null) Quiet(err, color = c.errorText, maxLines = 3)
    else if (done) state.exportOkAt[name]?.let { Quiet("Up to date ${ago(it * 1000)}", color = c.faint, maxLines = 1) }
}

@Composable
internal fun ReadwiseExport(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (state.readwiseToken != null) {
                ExportStatus(state, "readwise", "Readwise")
                Quiet("${state.readwiseDone.size} sent. Each goes once, with your note; books are matched by title and author there.", color = c.faint)
                VSpace(12)
                // Both ways (23 Dec): Readwise's own highlights (Kindle, Apple Books, Kobo, paper) onto your books here.
                val inOn = io.github.prithirajn.readync.sync.Exports.readwiseInOn(state)
                SettingRow("Bring Readwise's highlights here") {
                    CpToggle(inOn, { on -> vm.setReadwiseIn(on) }, "Bring Readwise's highlights here")
                }
                Quiet("Highlights you've gathered in Readwise (Kindle, Apple Books, Kobo, physical books) come onto the same books in your library, every few hours. Books that aren't here aren't added, and none go back to Readwise.", color = c.faint)
                VSpace(10)
                PillButton("Stop", { vm.stopExport("readwise") }, danger = true)
            } else {
                Text("Readwise", style = CpType.bodyStrong, color = c.text)
                Quiet("Into your Readwise library (and Reader), for daily review and its own exports. Get your token at readwise.io/access_token.", color = c.faint)
                VSpace(10)
                CpTextField(token, { token = it.trim(); error = null }, "Access token", mono = true)
                error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
                VSpace(10)
                BigButton("Connect", { busy = true; vm.connectReadwise(token) { e -> busy = false; error = e; if (e == null) token = "" } }, busy = busy, enabled = token.length > 10)
            }
        }
    }
}

@Composable
internal fun NotionExport(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    var token by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (state.notionToken != null) {
                val filling by io.github.prithirajn.readync.sync.NotionShelf.filling.collectAsState()
                ExportStatus(state, "notion", "Notion", done = !filling && !io.github.prithirajn.readync.sync.NotionShelf.eitherMore(state))
                Quiet(if (io.github.prithirajn.readync.sync.NotionShelf.on(state)) "Your highlights go onto your bookshelf, each on its book's page." else if (io.github.prithirajn.readync.sync.NotionOwn.on(state)) "Your reading goes into your own table." else if (io.github.prithirajn.readync.sync.NotionOwn.waiting(state)) "Connected. Match your table's columns below to start." else "${state.notionPages.size} book page${if (state.notionPages.size == 1) "" else "s"}, ${state.notionDone.size} highlights. A page per book, with its cover; new ones are added at the bottom.", color = c.faint)
                VSpace(12); RowDivider(); VSpace(12)
                if (!io.github.prithirajn.readync.sync.NotionOwn.on(state) && !io.github.prithirajn.readync.sync.NotionOwn.waiting(state)) { NotionShelfSection(vm, state); VSpace(12); RowDivider(); VSpace(12) }
                NotionOwnSection(vm, state)
                VSpace(12); RowDivider(); VSpace(12)
                PillButton("Stop", { vm.stopExport("notion") }, danger = true)
            } else {
                Text("Notion", style = CpType.bodyStrong, color = c.text)
                Quiet("A page per book with its highlights and, if you like, a live bookshelf that keeps up with your reading.", color = c.faint)
                VSpace(8)
                Quiet("Easiest on a computer:\n1. For the live bookshelf, get the template and press Duplicate (the two squares, top right); wait until Notion says it's ready. For highlights only, make an empty page. Have a reading template of your own already? Use that page.\n2. At notion.so/my-integrations, make a new connection with an API token, and copy the token.\n3. On your page, ⋯ › Connections, and add that connection.\n4. Copy the page's link (Share › Copy link) and paste both here.", color = c.faint)
                VSpace(8)
                TemplateButton()
                VSpace(10)
                CpTextField(token, { token = it.trim(); error = null }, "Token", placeholder = "ntn_…", mono = true)
                VSpace(8)
                CpTextField(link, { link = it.trim(); error = null }, "Page link", placeholder = "https://www.notion.so/…")
                error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
                VSpace(10)
                BigButton("Connect", { busy = true; vm.connectNotion(token, link) { e -> busy = false; error = e; if (e == null) { token = ""; link = "" } } }, busy = busy, enabled = token.length > 10 && link.isNotBlank())
            }
        }
    }
}

/** Opens the bookshelf template, to duplicate into your own Notion. */
@Composable
private fun TemplateButton() {
    val context = androidx.compose.ui.platform.LocalContext.current
    PillButton("Get the template", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(io.github.prithirajn.readync.sync.NotionShelf.TEMPLATE))) } })
}

/** The live bookshelf: pick a look for your copy of the template, then it's kept up to date after each sync. */
@Composable
private fun NotionShelfSection(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val shelf = io.github.prithirajn.readync.sync.NotionShelf
    val now = shelf.theme(state)
    var picking by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val url = shelf.link(state)
    Text("Live bookshelf", style = CpType.bodyStrong, color = c.text)
    if (now == null) {
        Quiet("One Notion page with all of your reading: what you're on, your shelves, log, goals, highlights and charts, and a page for every book, author, series and year. It's brought up to date after each sync. Duplicate the template, then pick a look; all three show the same things, and you can change it later.", color = c.faint)
        VSpace(8); TemplateButton()
    } else {
        val filling by shelf.filling.collectAsState()
        val (done, all) = remember(state.extras, state.books) { shelf.progress(state) }
        Quiet("${now.title}. " + when { url == null && filling -> "Finding your copy of the template. You can leave Readync; it goes on by itself."; url == null -> "Readync hasn't found your copy of the template yet."; filling -> "Filling it in now: $done of $all books in. You can leave Readync; it goes on until everything is in."; done < all -> "$done of $all books in. Tap “Send what's new now” to go on, or it goes on bit by bit after each sync."; shelf.more(state) -> "All $all books are in. Older reading days and highlights are still to go in."; else -> "All $all books are in." }, color = c.faint)
        if (!io.github.prithirajn.readync.sync.PostingDevice.isThis(state)) { VSpace(4); Quiet("Your other phone is the one that sends, so it's kept up to date from there.", color = c.faint) }
        if (url == null && !filling) { VSpace(8); TemplateButton() }
        VSpace(10)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            url?.let { u -> PillButton("Open", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } }) }
            PillButton(if (picking) "Keep it" else "Change look", { picking = !picking })
            PillButton("Turn off", { picking = false; vm.stopNotionShelf() }, danger = true)
        }
    }
    VSpace(8)
    if (!moving) PillButton("Use another page", { moving = true })
    else {
        CpTextField(link, { link = it.trim(); error = null }, "Link to your copy", placeholder = "https://www.notion.so/…")
        error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
        VSpace(8)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Use it", { if (link.isNotBlank()) vm.moveNotion(link) { e -> error = e; if (e == null) { link = ""; moving = false } } })
            PillButton("Not now", { moving = false; error = null })
        }
        VSpace(4); Quiet("The page has to have your connection on it. A bookshelf already filled stays as it is; the new one is filled afresh.", color = c.faint)
    }
    if (now == null || picking) {
        LookPicks(now) { t -> picking = false; busy = true; vm.useNotionShelf(t) { busy = false } }
        VSpace(10)
        Quiet("It includes your ratings, reviews and journal notes. Only you see the page unless you share it in Notion, and what you change there doesn't come back here.", color = c.faint)
    }
    if (busy && now == null) { VSpace(8); Quiet("Filling it in. This takes a few minutes the first time; you can leave this page.", color = c.faint) }
}

/** A template they already have: pick its table of books, check which column gets what, and it's kept up to date. */
@Composable
private fun NotionOwnSection(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val own = io.github.prithirajn.readync.sync.NotionOwn
    val on = own.on(state)
    var tables by remember { mutableStateOf<List<io.github.prithirajn.readync.sync.NotionOwn.Table>?>(null) }
    var table by remember { mutableStateOf<io.github.prithirajn.readync.sync.NotionOwn.Table?>(null) }
    var columns by remember { mutableStateOf<List<io.github.prithirajn.readync.sync.NotionOwn.Column>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun find() { busy = true; error = null; vm.notionTables { l, e -> busy = false; tables = l; error = e } }
    fun open(t: io.github.prithirajn.readync.sync.NotionOwn.Table) { busy = true; error = null; vm.notionColumns(t.ds) { l, e -> busy = false; error = e; if (l != null) { table = t; columns = l } } }
    Text(if (on) own.title(state) else "Your own template", style = CpType.bodyStrong, color = c.text)
    if (on) {
        val filling by io.github.prithirajn.readync.sync.NotionShelf.filling.collectAsState()
        val (done, all) = remember(state.extras, state.books) { own.progress(state) }
        Quiet(when { filling -> "Filling it in now: $done of $all books in. You can leave Readync; it goes on until everything is in."; done < all -> "$done of $all books in. The rest go in after each sync, or tap “Send what's new now”."; else -> "All $all books are in." } + " ${own.chosen(state).size} columns matched.", color = c.faint)
        VSpace(10)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            own.link(state)?.let { u -> PillButton("Open", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } }) }
            PillButton(if (busy) "Looking…" else "Columns", { if (!busy) find() })
            PillButton("Turn off", { vm.stopNotionOwn() }, danger = true)
        }
    } else {
        Quiet("Already keep your books in Notion? Readync can fill in that table instead: you choose which of its columns get what, and only those are written.", color = c.faint)
        VSpace(8)
        PillButton(if (busy) "Looking…" else "Find my table", { if (!busy) find() })
    }
    error?.let { VSpace(6); Text(it, style = CpType.small, color = c.errorText) }
    tables?.let { list ->
        SettingsSheet("Which table has your books?", onClose = { tables = null }) {
            if (list.isEmpty()) Quiet("Your connection can't see any table yet. In Notion, open the page your table is on: ⋯ › Connections, and add your connection. Then try again.")
            else CpCard {
                Column {
                    list.take(40).forEachIndexed { i, t ->
                        if (i > 0) RowDivider()
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = CpType.body, color = c.text)
                                t.on?.let { Text("On “$it”", style = CpType.small, color = c.faint) }
                            }
                            PillButton("Choose", { tables = null; open(t) })
                        }
                    }
                }
            }
        }
    }
    val t = table; val cols = columns
    if (t != null && cols != null) OwnColumnsSheet(t, cols, if (on && t.title == own.title(state)) own.chosen(state).filterValues { id -> cols.any { it.id == id } } else own.match(cols), own.marksOn(state),
        onClose = { table = null; columns = null }) { map, marks -> table = null; columns = null; vm.useNotionOwn(t, map, marks) }
}

/** Each thing Readync knows, and the column it goes in; tapping one shows the columns it fits. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OwnColumnsSheet(t: io.github.prithirajn.readync.sync.NotionOwn.Table, cols: List<io.github.prithirajn.readync.sync.NotionOwn.Column>, start: Map<io.github.prithirajn.readync.sync.NotionOwn.Field, String>, marksOn: Boolean, onClose: () -> Unit, onUse: (Map<io.github.prithirajn.readync.sync.NotionOwn.Field, String>, Boolean) -> Unit) {
    val c = Cp.colors
    val own = io.github.prithirajn.readync.sync.NotionOwn
    var map by remember { mutableStateOf(start) }
    var marks by remember { mutableStateOf(marksOn) }
    var picking by remember { mutableStateOf<io.github.prithirajn.readync.sync.NotionOwn.Field?>(null) }
    SettingsSheet(t.title, onClose = onClose) {
        Quiet("What goes in which column. Tap one to change it.")
        VSpace(12)
        CpCard {
            Column {
                var first = true
                for (f in io.github.prithirajn.readync.sync.NotionOwn.Field.entries) {
                    val fits = own.fits(f, cols)
                    if (fits.isEmpty()) continue
                    if (!first) RowDivider(); first = false
                    val now = cols.firstOrNull { it.id == map[f] }
                    val open = picking == f
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = f != io.github.prithirajn.readync.sync.NotionOwn.Field.TITLE, onClickLabel = "Change where ${f.label} goes") { picking = if (open) null else f }.padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(f.label, style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                        Text(now?.name ?: "Not filled in", style = CpType.body, color = if (now != null) c.accentText else c.faint)
                    }
                    if (open) androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (x in fits) PillButton(x.name, { map = map.filterValues { it != x.id } + (f to x.id); picking = null }, outlined = x.id != map[f])
                        if (now != null) PillButton("Leave it empty", { map = map - f; picking = null })
                    }
                }
            }
        }
        VSpace(14)
        SettingRow("Highlights on each book's page") { CpToggle(marks, { marks = it }, "Highlights on each book's page") }
        VSpace(10)
        Quiet("A book that's already in your table is found by its title, and only its empty cells are filled in (and a status still at “to read”). After that a cell changes only when it changes in Readync. Books you don't have there are added. Your other columns are never touched.", color = c.faint)
        VSpace(16)
        BigButton("Fill my table", { onUse(map, marks) })
    }
}

/** The bookshelf's looks, except [now], each with its picture. */
@Composable
internal fun LookPicks(now: io.github.prithirajn.readync.sync.NotionArt.Theme?, pick: (io.github.prithirajn.readync.sync.NotionArt.Theme) -> Unit) {
    val c = Cp.colors
    for (t in io.github.prithirajn.readync.sync.NotionArt.Theme.entries) {
        if (t == now) continue
        VSpace(12)
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(when (t) {
                io.github.prithirajn.readync.sync.NotionArt.Theme.PRINT -> io.github.prithirajn.readync.R.drawable.shelf_print
                io.github.prithirajn.readync.sync.NotionArt.Theme.MIDNIGHT -> io.github.prithirajn.readync.R.drawable.shelf_midnight
                io.github.prithirajn.readync.sync.NotionArt.Theme.GARDEN -> io.github.prithirajn.readync.R.drawable.shelf_garden
            }),
            "The ${t.title} look",
            Modifier.fillMaxWidth().clip(io.github.prithirajn.readync.ui.theme.CpShapes.field),
            contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
        )
        VSpace(8)
        Text(t.title, style = CpType.body, color = c.text)
        Quiet(t.about, color = c.faint)
        VSpace(6)
        PillButton("Use this look", { pick(t) })
    }
}

/** The live bookshelf in your vault: one page, in the look you pick. */
@Composable
private fun ObsidianShelfSection(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val shelf = io.github.prithirajn.readync.sync.ObsidianShelf
    val now = shelf.theme(state)
    var picking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Text("Live bookshelf", style = CpType.bodyStrong, color = c.text)
    if (now == null) {
        Quiet("One page in your vault with all of your reading: what you're on, your shelves, log, goals, highlights and charts, over a note for every book. It's brought up to date after each sync. Pick a look; all three show the same things, and you can change it later.", color = c.faint)
    } else {
        val (done, all) = remember(state.extras, state.books, state.obsidianHashes) { shelf.progress(state) }
        Quiet("“${shelf.pageName(state)}” in your vault, ${now.title}. " + if (done < all) "$done of $all books in; the rest go in over the next syncs." else "All $all books are in.", color = c.faint)
        VSpace(10)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vaultPath(state.obsidianFolder)?.let { at ->
                PillButton("Open", { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("obsidian://open?path=" + android.net.Uri.encode("$at/" + shelf.PAGE.removeSuffix(".md"))))) } })
            }
            PillButton(if (picking) "Keep it" else "Change look", { picking = !picking })
            PillButton("Turn off", { picking = false; vm.stopObsidianShelf() }, danger = true)
        }
    }
    if (now == null || picking) {
        LookPicks(now) { t -> picking = false; busy = true; vm.useObsidianShelf(t) { busy = false } }
        VSpace(10)
        Quiet("Your Obsidian theme sets the fonts and cards. The shelves need Obsidian 1.9 or later. Every book gets a note, with your rating, review and dates. Move, restyle or delete anything: what you delete isn't made again, and what you change there doesn't come back here.", color = c.faint)
    }
    if (busy) { VSpace(8); Quiet("Making it in your vault. A big library takes a minute or two.", color = c.faint) }
}

@Composable
internal fun ObsidianExport(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.setObsidianFolder(it) } }
    CpCard {
        Column(Modifier.padding(16.dp)) {
            if (state.obsidianFolder != null) {
                ExportStatus(state, "obsidian", "Obsidian")
                Quiet(io.github.prithirajn.readync.sync.ObsidianShelf.notes(state).let { "$it book note${if (it == 1) "" else "s"}" } + " in ${folderName(state.obsidianFolder)}. Readync rewrites only its own part of each note; anything you write above or below it stays, and so do properties and tags you add.", color = c.faint)
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Change folder", { pick.launch(null) })
                    PillButton("Stop", { vm.stopExport("obsidian") }, danger = true)
                }
                VSpace(16)
                ObsidianShelfSection(vm, state)
            } else {
                Text("Obsidian", style = CpType.bodyStrong, color = c.text)
                Quiet("A Markdown note per book in your vault: highlights as quotes, your notes as callouts, with the book's details as properties. A live bookshelf with covers and charts, if you want one. Pick a folder inside your vault (say, Books); synced vaults (Obsidian Sync, Syncthing, Drive) carry it to your other devices.", color = c.faint)
                VSpace(10)
                PillButton("Choose a folder in your vault", { pick.launch(null) })
            }
        }
    }
}

/** Where the picked folder is on this phone, as Obsidian's own links have it; null when it isn't in the phone's storage. */
private fun vaultPath(uri: String?): String? = uri?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }?.takeIf { it.authority == "com.android.externalstorage.documents" }
    ?.let { runCatching { android.provider.DocumentsContract.getTreeDocumentId(it) }.getOrNull() }
    ?.let { id -> (if (id.startsWith("primary:")) "/storage/emulated/0/" else "/storage/" + id.substringBefore(':') + "/") + id.substringAfter(':') }?.trimEnd('/')

private fun folderName(uri: String?): String =
    uri?.let { android.net.Uri.decode(it).substringAfterLast(':').substringAfterLast('/').ifBlank { null } }?.let { "“$it”" } ?: "your folder"

/**
 * One export's own page: what it does, its connection (or how to connect), and, once it's on,
 * sending what's new right away.
 */
@Composable
fun ExportPage(vm: AppViewModel, state: Snapshot, name: String) {
    val c = Cp.colors
    var busy by remember { mutableStateOf(false) }
    val on = when (name) { "readwise" -> state.readwiseToken != null; "notion" -> state.notionToken != null; else -> state.obsidianFolder != null }
    Quiet(
        when (name) {
            "readwise" -> "Every highlight, quote and note goes into your Readwise library after each sync, with your note on it, from every book and every source. It's then in Readwise's daily review, in Reader, and in Readwise's own exports."
            "notion" -> "Every highlight, quote and note goes onto a page for its book after each sync, with the book's cover. Turn on the live bookshelf and all of your reading is kept up to date on one page."
            else -> "Every highlight, quote and note goes into a Markdown note for its book after each sync. Anything you write in the note yourself stays. Turn on the live bookshelf too and all of your reading is kept up to date on one page."
        },
        color = c.faint,
    )
    VSpace(14)
    when (name) {
        "readwise" -> ReadwiseExport(vm, state)
        "notion" -> NotionExport(vm, state)
        else -> ObsidianExport(vm, state)
    }
    if (on) {
        VSpace(14)
        val filling by io.github.prithirajn.readync.sync.NotionShelf.filling.collectAsState()
        val going = busy || name == "notion" && filling
        BigButton(if (going) "Sending…" else "Send what's new now", { if (!going) { busy = true; vm.exportNow { busy = false } } }, busy = going)
        VSpace(8)
        Quiet("Otherwise it goes on by itself after each sync. Your trackers aren't involved.", color = c.faint)
    }
}
