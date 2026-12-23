package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType

/**
 * Highlights, as a tab of their own: those waiting to be checked before they go out (or today's
 * passage), today's review, what your social networks post next, then every passage, searchable,
 * by book. Tap a passage to edit it, the arrow to share it as a picture, a book to open it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HighlightsScreen(vm: AppViewModel, state: Snapshot) {
    val c = Cp.colors
    val context = LocalContext.current
    val all = rememberAllHighlights(state)
    var query by rememberSaveable { mutableStateOf("") }
    var bookFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Highlights.Item?>(null) }
    var sharing by remember { mutableStateOf<Highlights.Item?>(null) }
    var photoFrom by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }
    var reviewRound by remember { mutableStateOf(0) }
    var bookmarks by remember { mutableStateOf(false) }
    // Choosing several to share (by the button by Export, or a long press on one).
    var selecting by remember { mutableStateOf(false) }
    val picked = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var sharingDoc by remember { mutableStateOf<String?>(null) }
    val pick: (Highlights.Item) -> Unit = { h ->
        if (!selecting) { selecting = true; picked.clear() }
        if (h.clip.id in picked) picked.remove(h.clip.id) else picked.add(h.clip.id)
    }
    val toCheck = remember(state.checkHighlights, state.clipChecked, state.sentClippings, state.cpClips, state.paperClips, state.kindleClips, state.koClips, state.clipEdits) {
        val ids = io.github.prithirajn.readync.sync.SpoilerCheck.waiting(state)
        if (ids.isEmpty()) emptyList() else Highlights.all(state).associateBy { it.clip.id }.let { m -> ids.mapNotNull { m[it] } }
    }
    val books = remember(all) { highlightBooks(all) }
    // Each book's passages together (books in the order of their newest passage, passages newest first
    // within): by date alone the same book card came up three or four times between other books.
    val shown = remember(all, bookFilter, query) {
        Highlights.search(state, all.filter { bookFilter == null || it.clip.document == bookFilter }, query)
            .groupBy { it.clip.document }.values.flatten()
    }
    val reviewLeft = remember(state, reviewRound) { runCatching { DailyReview.left(context.applicationContext, state) }.getOrDefault(0) }
    // What your networks post next (worked out off the main thread).
    var nextPosts by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) }
    LaunchedEffect(state.threadsPostLog, state.threadsBooks, state.extras, state.books.size, state.threadsToken) {
        nextPosts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { UpcomingPosts.next(context.applicationContext, state).map { Triple(UpcomingPosts.whenText(it), it.where, it.what) } }.getOrDefault(emptyList())
        }
    }
    val openBook: (String) -> Unit = { AppActions.pending.value = AppAction.OpenBook(it) }
    val listState = rememberLazyListState()
    val hiLook = io.github.prithirajn.readync.ui.theme.Look.hi
    val searchItems: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
            if (all.isNotEmpty()) {
                item(key = "search") {
                    Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
                        val clear: (@Composable () -> Unit)? = if (query.isNotEmpty()) { { IconCircleButton(R.drawable.lucide_x, "Clear", { query = "" }) } } else null
                        CpTextField(query, { query = it }, "Search highlights", placeholder = "A word, a note, a book or an author", trailing = clear)
                    }
                }
                if (query.isNotBlank()) item(key = "count") {
                    Quiet("${shown.size} match${if (shown.size == 1) "" else "es"}", Modifier.padding(start = 16.dp, top = 8.dp), color = c.accentText)
                }
            }
    }

    // Pull past the top to sync now: new highlights come in with your books.
    val pullSync = rememberPullToAct { if (!state.running) vm.syncNow() }
    PullFrame(pullSync, state.running, "Pull to bring in new highlights", "Let go to sync", "Syncing…") { pm ->
        LazyColumn(pm.fillMaxSize().edgeBump().fadeTopEdge(listState.canScrollBackward), state = listState, contentPadding = PaddingValues(bottom = 32.dp + TabBarSpace)) {
            item(key = "head") {
                TabHeader(if (all.isEmpty()) "every passage you mark" else "${all.size} passages from ${books.size} books", "Highlights") {
                    if (all.isNotEmpty()) {
                        IconCircleButton(R.drawable.lucide_list_checks, if (selecting) "Stop choosing" else "Choose several to share", { selecting = !selecting; picked.clear() }, tint = if (selecting) c.accent else c.textMid)
                        Spacer(Modifier.size(8.dp))
                        IconCircleButton(R.drawable.lucide_upload, "Export all highlights", { exportHighlights(context, state, all) }, tint = c.textMid)
                        Spacer(Modifier.size(8.dp))
                        // Where in books you mark, and the word you mark most, as a picture.
                        IconCircleButton(R.drawable.lucide_image, "Share where you highlight", { CardShare.show(ShareCards.Kind.HOTSPOTS) }, tint = c.textMid)
                    }
                }
            }
            // Highlighter: search first, under the title (Riso has it under today's passage).
            if (hiLook) searchItems()
            // Waiting to be checked, else today's passage.
            if (all.isNotEmpty() && query.isBlank() && bookFilter == null) {
                item(key = "daily") {
                    DailyHighlightCard(
                        state, all,
                        onOpenBook = openBook,
                        onOpen = { editing = it },
                        onShare = { sharing = it },
                        onSeeAll = { },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
                        toCheck = toCheck,
                        onCheck = { checking = true },
                        showAll = false,
                    )
                }
                // Today's review and what posts next, side by side as two quiet rows.
                if (hiLook) item(key = "extras-hi") {
                    // Highlighter: the day's review and the bookmarks as two tiles side by side.
                    val allMarks = allBookmarks(state)
                    val marks = allMarks.count { (bk, b) -> !bookmarkDone(state, bk.document, b) }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HiTile(R.drawable.lucide_refresh_cw, "Daily review", if (reviewLeft > 0) "$reviewLeft to look back on" else "Done for today", reviewLeft > 0) { reviewing = true }
                        if (allMarks.isNotEmpty()) HiTile(R.drawable.lucide_bookmark, "Bookmarks", if (marks > 0) "$marks to turn into highlights" else "All done", marks > 0) { bookmarks = true }
                        if (nextPosts.isNotEmpty()) HiTile(R.drawable.lucide_calendar_days, "Going out next", nextPosts.first().let { (w, where, _) -> "$where $w" }, false) { AppActions.pending.value = AppAction.ServicePage("share") }
                    }
                }
                if (!hiLook) item(key = "extras") {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                        ExtraRow(R.drawable.lucide_refresh_cw, "Daily review", if (reviewLeft > 0) "$reviewLeft passages to look back on today" else "Done for today", signal = reviewLeft > 0) { reviewing = true }
                        // The same bookmarks the list shows (ones whose book is gone aren't counted).
                        val all = allBookmarks(state)
                        val marks = all.count { (bk, b) -> !bookmarkDone(state, bk.document, b) }
                        if (all.isNotEmpty()) {
                            Spacer(Modifier.size(8.dp))
                            ExtraRow(R.drawable.lucide_bookmark, "Bookmarks", if (marks > 0) "$marks to turn into highlights" else "All done", signal = marks > 0) { bookmarks = true }
                        }
                        if (nextPosts.isNotEmpty()) {
                            Spacer(Modifier.size(8.dp))
                            ExtraRow(R.drawable.lucide_calendar_days, "Going out next", nextPosts.take(2).joinToString("  ·  ") { (w, where, _) -> "$where $w" }, signal = false) {
                                AppActions.pending.value = AppAction.ServicePage("share")
                            }
                        }
                    }
                }
            }
            if (!hiLook) searchItems()
            // Choosing: how many, and a Share for each book they're from (a set of cards is one book's).
            if (selecting) item(key = "choosing") {
                val byBook = all.filter { it.clip.id in picked }.groupBy { it.clip.document }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Quiet(if (picked.isEmpty()) "Tap the highlights to share" else "${picked.size} chosen", Modifier.weight(1f), color = c.textMid)
                        if (picked.isNotEmpty()) Text("Clear", style = CpType.small, color = c.accent, modifier = Modifier.clip(CpShapes.control).clickable { picked.clear() }.padding(6.dp))
                        Text("Done", style = CpType.small, color = c.accent, modifier = Modifier.clip(CpShapes.control).clickable { selecting = false; picked.clear() }.padding(6.dp))
                    }
                    if (byBook.isNotEmpty()) {
                        Spacer(Modifier.size(6.dp))
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((doc, hs) in byBook) {
                                val title = state.books[doc]?.displayTitle ?: "this book"
                                PillButton(if (byBook.size == 1) "Share ${hs.size}" else "Share ${hs.size} from ${title.take(24)}", { sharingDoc = doc }, outlined = false)
                            }
                        }
                    }
                }
            }
            highlightShelf(
                state, shown, books, all.size, bookFilter, query,
                onFilter = { bookFilter = it },
                onOpenBook = openBook,
                onOpen = { editing = it },
                onShare = { sharing = it },
                picked = if (selecting) picked.toSet() else null,
                onPick = pick,
            )
        }
    }

    if (checking) HighlightCheckSheet(vm, state) { checking = false }
    if (reviewing) DailyReviewSheet(vm, state) { reviewing = false; reviewRound++ }
    if (bookmarks) AllBookmarksSheet(vm, state) { bookmarks = false }
    editing?.let { e -> EditHighlightSheet(vm, state, e) { editing = null } }
    sharing?.let { h ->
        QuoteShareSheet(
            h.clip, state.books[h.clip.document], others = BookShot.othersFor(state, h.clip), pageText = state.clipPages[h.clip.id],
            onPageText = { vm.setClipPage(h.clip.id, it) },
            onFromPhoto = state.books[h.clip.document]?.let { b -> { sharing = null; photoFrom = b.document } },
            sectors = BookShot.sectorsFor(state, state.books[h.clip.document]),
        ) { sharing = null }
    }
    photoFrom?.let { doc -> state.books[doc]?.let { PaperHighlightSheet(vm, state, it) { photoFrom = null } } }
    sharingDoc?.let { doc ->
        state.books[doc]?.let { book ->
            // In book order, whatever order they were tapped in.
            val chosen = all.filter { it.clip.document == doc && it.clip.id in picked }.sortedWith(compareBy({ it.clip.percent ?: 2.0 }, { it.clip.createdAt }))
            io.github.prithirajn.readync.ui.MultiShareSheet(book, state.facts[doc], chosen.map { it.clip }, markdown = Highlights.toMarkdown(book, chosen)) {
                sharingDoc = null
                picked.removeAll(chosen.map { it.clip.id }.toSet())
                if (picked.isEmpty()) selecting = false
            }
        } ?: run { sharingDoc = null }
    }
}

/** A quiet row under today's passage: an icon, a name, a line, and a dot when it wants you. */
@Composable
private fun ExtraRow(icon: Int, title: String, line: String, signal: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().clip(CpShapes.control).background(c.divider)
            .bouncyClickable(CpShapes.control, pressedScale = 0.98f, role = Role.Button, onClickLabel = title, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(icon, Modifier.size(16.dp), if (signal) c.accentText else c.quiet)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = CpType.label, color = c.text)
            Text(line, style = CpType.small, color = c.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (signal) Box(Modifier.size(8.dp).clip(CpShapes.pill).background(c.accent))
        Spacer(Modifier.width(6.dp))
        LucideIcon(R.drawable.lucide_chevron_right, Modifier.size(16.dp), c.faint)
    }
}
