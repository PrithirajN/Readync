package io.github.prithirajn.readync.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.ClipLook
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.launch

/** Settings kept in extras for the Notebook view. */
internal object NotebookPrefs {
    const val VIEW = "hl.view"          // "notebook" or (default) cards
    const val LAYOUT = "hl.nb.layout"   // "pages" or (default) chapters
    const val SORT = "hl.nb.sort"       // "book" (default), "newest", "oldest"
    const val PAGE_SIZE = 20
}

/**
 * A book's highlights as a notebook, like KOReader's Annotations Viewer with KOnnotation, set as a
 * commonplace book (printed, so it doesn't look like the hand-written Journal): All / Highlights /
 * Notes, then small menus (order, by chapter or in pages, which label, jump to a chapter). Each
 * entry has a page flag in its label's colour, its label · where · day in small capitals, the
 * passage as the reader drew it, your note in italics, its sticker stuck on. By chapter (fold one,
 * or jump to it) or in pages of 20.
 */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun HighlightsNotebook(
    vm: AppViewModel, state: Snapshot, items: List<Highlights.Item>,
    onOpen: (String) -> Unit, onShare: (String) -> Unit,
) {
    val c = Cp.colors
    val x = state.extras
    var tab by remember { mutableStateOf(0) } // 0 all, 1 highlights, 2 notes
    var filter by remember { mutableStateOf("") } // "", "c:<category>", "l:<category › label>"
    var page by remember { mutableStateOf(0) }
    val folded = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val sort = x[NotebookPrefs.SORT] ?: "book"
    val pages = x[NotebookPrefs.LAYOUT] == "pages"
    val scope = rememberCoroutineScope()

    val looks = remember(items, x) { items.associate { it.clip.id to ClipLook.of(x, it.clip) } }
    fun tagOf(i: Highlights.Item) = looks[i.clip.id]?.tag?.takeIf { it.isNotBlank() }
    fun hasNote(i: Highlights.Item) = !i.clip.note.isNullOrBlank() || io.github.prithirajn.readync.sync.KoHighlightSync.isNote(i.clip.id)
    // Every label in this book, by category, with its colour.
    val tags = remember(items, looks) {
        items.mapNotNull { i -> tagOf(i)?.let { it to looks[i.clip.id]?.color } }.distinctBy { it.first }
            .sortedBy { it.first.lowercase() }
    }
    fun catOf(t: String) = t.substringBefore('\u203A').trim()
    val shown = remember(items, looks, tab, filter, sort) {
        items.filter { i ->
            val t = tagOf(i)
            when (tab) { 1 -> !hasNote(i); 2 -> hasNote(i); else -> true } && when {
                filter.startsWith("c:") -> t != null && catOf(t) == filter.drop(2)
                filter.startsWith("l:") -> t == filter.drop(2)
                else -> true
            }
        }.let { l ->
            when (sort) {
                "newest" -> l.sortedByDescending { it.clip.createdAt }
                "oldest" -> l.sortedBy { it.clip.createdAt }
                else -> l.sortedWith(compareBy<Highlights.Item>({ it.clip.percent ?: 2.0 }, { it.clip.createdAt }))
            }
        }
    }
    val noteCount = items.count { hasNote(it) }
    val groups = remember(shown) { shown.groupBy { it.clip.chapter?.takeIf { s -> s.isNotBlank() } ?: "" }.toList() }
    val heads = remember(groups) { groups.associate { it.first to BringIntoViewRequester() } }

    Column(Modifier.fillMaxWidth().animateContentSize()) {
        // All / Highlights / Notes, as tabs.
        Row(verticalAlignment = Alignment.Bottom) {
            listOf("All" to items.size, "Highlights" to items.size - noteCount, "Notes" to noteCount).forEachIndexed { i, (t, n) ->
                val on = i == tab
                Column(
                    Modifier.clip(CpShapes.control).combinedClickable(role = Role.Tab, onClick = { tab = i; page = 0 }).padding(end = 18.dp, top = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(t, style = if (on) CpType.bodyStrong else CpType.body, color = if (on) c.text else c.quiet)
                        HSpace(4)
                        Text("$n", style = CpType.small, color = c.faint)
                    }
                    VSpace(4)
                    Box(Modifier.size(width = if (on) 22.dp else 0.dp, height = 2.dp).background(c.text, RoundedCornerShape(1.dp)))
                }
            }
        }
        VSpace(10)
        // Order, layout, label, and a jump to a chapter: small menus in one row.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MenuPill(
                when (sort) { "newest" -> "Newest first"; "oldest" -> "Oldest first"; else -> "Book order" },
                listOf(MenuOption("book", "Book order"), MenuOption("newest", "Newest first"), MenuOption("oldest", "Oldest first")), sort,
            ) { vm.setExtra(NotebookPrefs.SORT, it.takeIf { v -> v != "book" }); page = 0 }
            MenuPill(
                if (pages) "Pages" else "By chapter",
                listOf(MenuOption("chapters", "By chapter"), MenuOption("pages", "Pages of ${NotebookPrefs.PAGE_SIZE}")), if (pages) "pages" else "chapters",
            ) { vm.setExtra(NotebookPrefs.LAYOUT, it.takeIf { v -> v == "pages" }); page = 0 }
            if (tags.isNotEmpty()) {
                val options = buildList {
                    add(MenuOption("", "Every label"))
                    for ((cat, list) in tags.groupBy { catOf(it.first) }) {
                        if (list.any { it.first.contains('\u203A') }) add(MenuOption("c:$cat", "All $cat", bold = true))
                        for ((t, col) in list) add(MenuOption("l:$t", if (t.contains('\u203A')) t.substringAfter('\u203A').trim() else t, color = col, indent = t.contains('\u203A')))
                    }
                }
                MenuPill(
                    when { filter.startsWith("c:") -> filter.drop(2); filter.startsWith("l:") -> filter.drop(2).substringAfter('\u203A').trim(); else -> "Every label" },
                    options, filter, dot = tags.firstOrNull { "l:" + it.first == filter }?.second,
                ) { filter = it; page = 0 }
            }
            if (!pages && groups.size > 2) {
                MenuPill("Jump to", groups.map { (ch, list) -> MenuOption(ch, (ch.ifEmpty { "No chapter" }) + "  \u00B7 ${list.size}") }, null) { ch ->
                    folded.remove(ch); scope.launch { heads[ch]?.bringIntoView() }
                }
            }
        }
        VSpace(4)

        NotebookPaper { p ->
            // The page's head.
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("NOTEBOOK", style = p.meta.copy(color = p.ink.muted, letterSpacing = 2.sp), modifier = Modifier.weight(1f))
                Text(if (shown.size == 1) "1 ENTRY" else "${shown.size} ENTRIES", style = p.meta.copy(color = p.ink.muted))
            }
            if (shown.isEmpty()) { VSpace(12); Text("Nothing here with these choices.", style = p.note); return@NotebookPaper }
            if (pages) {
                val count = (shown.size + NotebookPrefs.PAGE_SIZE - 1) / NotebookPrefs.PAGE_SIZE
                val pg = page.coerceIn(0, count - 1)
                var lastChapter: String? = null
                for (i in shown.drop(pg * NotebookPrefs.PAGE_SIZE).take(NotebookPrefs.PAGE_SIZE)) {
                    if (sort == "book" && i.clip.chapter != lastChapter) {
                        lastChapter = i.clip.chapter
                        i.clip.chapter?.takeIf { it.isNotBlank() }?.let { p.ChapterHead(it, null, null, null) }
                    }
                    p.Entry(i, looks[i.clip.id]!!, onOpen, onShare)
                }
                if (count > 1) Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("‹ PREVIOUS", style = p.meta.copy(color = if (pg > 0) p.ink.text else p.ink.faint),
                        modifier = Modifier.clip(CpShapes.control).combinedClickable(role = Role.Button, onClick = { if (pg > 0) page = pg - 1 }).padding(6.dp))
                    Text("PAGE ${pg + 1} OF $count", style = p.meta.copy(color = p.ink.muted), textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
                    Text("NEXT ›", style = p.meta.copy(color = if (pg < count - 1) p.ink.text else p.ink.faint),
                        modifier = Modifier.clip(CpShapes.control).combinedClickable(role = Role.Button, onClick = { if (pg < count - 1) page = pg + 1 }).padding(6.dp))
                }
            } else {
                for ((ch, list) in groups) {
                    val closed = ch in folded
                    p.ChapterHead(ch.ifEmpty { "No chapter" }, list.size, closed, heads[ch]) { if (closed) folded.remove(ch) else folded.add(ch) }
                    if (!closed) for (i in list) p.Entry(i, looks[i.clip.id]!!, onOpen, onShare)
                }
            }
        }
    }
}

internal data class MenuOption(val key: String, val label: String, val color: String? = null, val bold: Boolean = false, val indent: Boolean = false)

/** A small pill that opens a menu: what's chosen on it, the choices in the menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuPill(text: String, options: List<MenuOption>, selected: String?, dot: String? = null, onPick: (String) -> Unit) {
    val c = Cp.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(99.dp)).border(1.dp, c.hairline, RoundedCornerShape(99.dp))
                .combinedClickable(role = Role.DropdownList, onClick = { open = true }).padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dot?.let { Box(Modifier.size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(ClipLook.colorOf(it, c.isDark))); HSpace(6) }
            Text(text, style = CpType.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            HSpace(4)
            LucideIcon(R.drawable.lucide_chevron_down, Modifier.size(14.dp), c.quiet)
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }, containerColor = c.surface, shape = CpShapes.control) {
            for (o in options) androidx.compose.material3.DropdownMenuItem(
                text = {
                    Row(Modifier.padding(start = if (o.indent) 14.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                        o.color?.let { Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(ClipLook.colorOf(it, c.isDark))); HSpace(8) }
                        Text(o.label, style = if (o.bold || o.key == selected) CpType.bodyStrong else CpType.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (o.key == selected) { HSpace(8); Text("\u2713", style = CpType.body, color = c.accentText) }
                    }
                },
                onClick = { open = false; onPick(o.key) },
            )
        }
    }
}

/** The commonplace book's colours: a dark page with faint dots by night, a warm white one by day. */
internal data class BookInk(val paper: Color, val dot: Color, val text: Color, val muted: Color, val faint: Color, val rule: Color) {
    companion object {
        fun of(dark: Boolean) = if (dark) BookInk(
            paper = Color(0xFF1E1B2B), dot = Color(0xFF3A3550), text = Color(0xFFEEE8F8), muted = Color(0xFFB9B2CF), faint = Color(0xFF5E5875), rule = Color(0xFF4A4560),
        ) else BookInk(
            paper = Color(0xFFFBF8F1), dot = Color(0xFFDCD5C6), text = Color(0xFF26222E), muted = Color(0xFF6E6779), faint = Color(0xFFBDB5A6), rule = Color(0xFFD8D0C0),
        )
    }
}

/**
 * The page entries are printed on, like a commonplace book: printed type (no handwriting, unlike
 * the Journal), chapters set as centred small capitals, each entry with a coloured page flag in its
 * label's colour at the page's edge, a line of small capitals (label, where, day), the passage as
 * the reader drew it, and your note in italics beside a thin rule.
 */
internal class NotebookPage(val ink: BookInk, val meta: androidx.compose.ui.text.TextStyle, val passage: androidx.compose.ui.text.TextStyle, val note: androidx.compose.ui.text.TextStyle) {
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun ChapterHead(title: String, count: Int?, closed: Boolean?, bring: BringIntoViewRequester?, onToggle: (() -> Unit)? = null) {
        Row(
            Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp)
                .then(if (bring != null) Modifier.bringIntoViewRequester(bring) else Modifier)
                .clip(CpShapes.control)
                .then(if (onToggle != null) Modifier.combinedClickable(role = Role.Button, onClickLabel = if (closed == true) "Open chapter" else "Fold chapter", onClick = onToggle) else Modifier)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).height(1.dp).background(ink.rule))
            Text(
                "—  " + title.uppercase() + "  —", style = passage.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 1.6.sp, color = ink.muted),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp).widthIn(max = 250.dp),
            )
            Box(Modifier.weight(1f).height(1.dp).background(ink.rule))
            if (closed != null) {
                HSpace(6)
                if (closed) Text("${count ?: ""}", style = meta.copy(color = ink.muted))
                LucideIcon(if (closed) R.drawable.lucide_chevron_right else R.drawable.lucide_chevron_down, Modifier.size(14.dp), ink.muted)
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun Entry(i: Highlights.Item, look: ClipLook, onOpen: (String) -> Unit, onShare: (String) -> Unit) {
        val c = Cp.colors
        val clip = i.clip
        val extras = LocalToasts.current?.state?.value?.extras ?: emptyMap()
        val tag = io.github.prithirajn.readync.source.KoPluginPrefs.shown(extras, look.tag)
        val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(clip.createdAt * 1000))
        val flag = if (hasLook(look) && look.color != null) ClipLook.colorOf(look.color, c.isDark) else null
        val labelInk = flag?.let { if (!c.isDark) androidx.compose.ui.graphics.lerp(it, ink.text, 0.45f) else it } ?: ink.muted
        val isNote = io.github.prithirajn.readync.sync.KoHighlightSync.isNote(clip.id)
        val stuck = look.sticker != null && io.github.prithirajn.readync.source.KoPluginPrefs.stickers(extras)
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(
                Modifier.fillMaxWidth().clip(CpShapes.control)
                    .combinedClickable(role = Role.Button, onClickLabel = "Edit highlight", onLongClickLabel = "Share", onLongClick = { onShare(clip.id) }, onClick = { onOpen(clip.id) })
                    .padding(end = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val where = clip.percent?.let { "${kotlin.math.round(it * 100).toInt()}%" }
                    Text(listOfNotNull(tag, where, day).joinToString("  ·  ").uppercase(), style = meta.copy(color = labelInk),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    markIcon(look.mark)?.let { HSpace(6); LucideIcon(it, Modifier.size(14.dp), labelInk) }
                }
                VSpace(6)
                val end = if (stuck) 58.dp else 0.dp
                if (!isNote) {
                    if (hasLook(look)) StyledPassage(clip.text.trim(), look, clip.id.hashCode(), passage, ink.text, modifier = Modifier.padding(end = end))
                    else Text(clip.text.trim(), style = passage, modifier = Modifier.padding(end = end))
                }
                if (isNote) ClipPicture(clip, Modifier.padding(top = 4.dp))
                (if (isNote) clip.text else clip.note)?.takeIf { it.isNotBlank() }?.let { n ->
                    VSpace(8)
                    Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                        Box(Modifier.width(2.dp).fillMaxHeight().background(ink.rule))
                        HSpace(10)
                        Text(n.trim(), style = note, modifier = Modifier.padding(end = end))
                    }
                }
            }
            // The page flag, in the label's colour, at the page's edge.
            if (flag != null) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 16.dp).padding(top = 2.dp)
                    .size(width = 10.dp, height = 30.dp).clip(RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp)).background(flag),
            )
            if (stuck) Box(
                Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 14.dp)
                    .size(48.dp).graphicsLayer { rotationZ = if (clip.id.hashCode() % 2 == 0) -8f else 7f },
            ) { StickerImage(look.sticker!!) }
        }
    }
}

/** The commonplace book's page: faint dots on it, printed type, to set [content] on. */
@Composable
private fun NotebookPaper(content: @Composable androidx.compose.foundation.layout.ColumnScope.(NotebookPage) -> Unit) {
    val c = Cp.colors
    val ink = BookInk.of(c.isDark)
    val page = remember(ink) {
        NotebookPage(
            ink,
            meta = CpType.mono.copy(fontSize = 11.sp, letterSpacing = 0.8.sp),
            passage = CpType.reading.copy(fontSize = 16.sp, lineHeight = 26.sp, color = ink.text),
            note = CpType.reading.copy(fontSize = 14.sp, lineHeight = 22.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = ink.muted),
        )
    }
    VSpace(10)
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ink.paper)
            .drawBehind {
                val step = 14.dp.toPx(); val r = 0.9.dp.toPx()
                var y = step / 2
                while (y < size.height) { var x = step / 2; while (x < size.width) { drawCircle(ink.dot, r, Offset(x, y)); x += step }; y += step }
            },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)) { content(page) }
    }
}

/** Readync's own icon for KOnnotation's margin symbol names (the plugin's pictures aren't used). */
internal fun markIcon(name: String?): Int? = when (name) {
    "star" -> R.drawable.lucide_star
    "question" -> R.drawable.lucide_circle_help
    "flag" -> R.drawable.lucide_flag
    "lightbulb" -> R.drawable.lucide_lightbulb
    "heart" -> R.drawable.lucide_heart
    "heartbreak" -> R.drawable.lucide_heart_crack
    "laugh" -> R.drawable.lucide_laugh
    "gem" -> R.drawable.lucide_gem
    "key" -> R.drawable.lucide_key
    "bolt" -> R.drawable.lucide_zap
    "fire" -> R.drawable.lucide_flame
    "pin" -> R.drawable.lucide_pin
    "place" -> R.drawable.lucide_map_pin
    "person" -> R.drawable.lucide_user
    "footprints" -> R.drawable.lucide_footprints
    "swords" -> R.drawable.lucide_swords
    "puzzle" -> R.drawable.lucide_puzzle
    "search" -> R.drawable.lucide_search
    "eye" -> R.drawable.lucide_eye
    "quotes" -> R.drawable.lucide_quote
    "asterisk" -> R.drawable.lucide_asterisk
    "warning", "spoiler" -> R.drawable.lucide_triangle_alert
    "sparkle", "ddbug_sparkle" -> R.drawable.lucide_sparkle
    null -> null
    else -> null
}

/** A kept sticker's picture, filling its box. */
@Composable
private fun StickerImage(ref: String) {
    var bmp by remember(ref) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(ref) {
        bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            io.github.prithirajn.readync.source.KoStickers.file(ref)?.takeIf { it.isFile }?.let { f ->
                runCatching { android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    bmp?.let { androidx.compose.foundation.Image(it, ref.substringAfter('/'), Modifier.fillMaxWidth(), contentScale = androidx.compose.ui.layout.ContentScale.Fit) }
}
