package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import io.github.prithirajn.readync.source.SeriesGuide
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The series' guide for [name], looked up once per sheet (from the phone when it's fresh). */
@Composable
internal fun rememberSeriesGuide(state: Snapshot, name: String?, title: String?, author: String?, isbn: String?): SeriesGuide.Guide? {
    val context = LocalContext.current
    var guide by remember(name) { mutableStateOf(name?.let { SeriesGuide.cached(context, it) }) }
    LaunchedEffect(name) {
        if (name == null) return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { SeriesGuide.get(context, state, name, title, author, isbn) }.getOrNull() }?.let { guide = it }
    }
    return guide
}

/**
 * On a book's page: its series as a whole. How it stands (a next book on the way, or quiet for years),
 * then every entry in reading order, novellas between the books included, with the ones you've read
 * ticked and where you are marked. A book you haven't got goes on your Want to Read with a tap.
 */
@Composable
internal fun SeriesCard(vm: AppViewModel, state: Snapshot, book: Book) {
    val c = Cp.colors
    val facts = state.facts[book.document]
    val name = facts?.series ?: return
    val guide = rememberSeriesGuide(state, name, book.title, book.author, book.isbn) ?: return
    if (guide.entries.size < 2) return
    val standing = remember(guide) { SeriesGuide.standing(guide) }
    val yours = remember(guide, state.books) { SeriesGuide.yours(state, guide) }
    var open by remember(book.document) { mutableStateOf(false) }
    val read = guide.entries.count { SeriesGuide.read(yours[it.position]) }
    val between = guide.entries.count { !it.main }
    VSpace(14)
    CpCard {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide the reading order" else "Show the reading order") { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp)) {
            // The series, how much of it you've read, and a dot per entry (read, reading, this book, not yet).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("$read/${guide.entries.size} read", style = CpType.small, color = c.quiet)
                HSpace(4)
                LucideIcon(if (open) R.drawable.lucide_chevron_down else R.drawable.lucide_chevron_right, Modifier.size(14.dp), c.quiet)
            }
            VSpace(6)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (e in guide.entries.take(24)) {
                    val mine = yours[e.position]
                    val here = mine?.document == book.document
                    val done = SeriesGuide.read(mine)
                    val reading = !done && mine != null && mine.percent > 0
                    val d = if (e.main) 18.dp else 10.dp
                    Box(
                        Modifier.size(d).clip(CircleShape)
                            .background(if (done) c.accent else if (reading || here) c.accent.copy(alpha = 0.28f) else c.track)
                            .then(if (here) Modifier.border(1.5.dp, c.accentText, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (e.main) Text(e.label.filter { it.isDigit() || it == '.' }.take(3), style = CpType.small.copy(fontSize = 9.sp, lineHeight = 10.sp), color = if (done) c.page else c.textMid, maxLines = 1)
                    }
                }
                if (guide.entries.size > 24) Text("+${guide.entries.size - 24}", style = CpType.small, color = c.faint)
            }
            VSpace(6)
            Text(
                standing.line + if (between > 0) " · $between between the books" else "",
                style = CpType.small, color = if (standing.stalled) c.errorText else c.faint, maxLines = 2,
            )
            if (open) {
                VSpace(6)
                for (e in guide.entries) {
                    val mine = yours[e.position]
                    val here = mine?.document == book.document
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when { SeriesGuide.read(mine) -> "✓"; mine != null && mine.percent > 0 -> "▸"; else -> e.label.filter { it.isDigit() || it == '.' }.ifEmpty { "·" } },
                            style = CpType.small, color = if (SeriesGuide.read(mine)) c.accentText else c.faint, modifier = Modifier.width(26.dp),
                        )
                        Text(
                            e.title, style = if (here) CpType.label else CpType.small, color = if (here) c.text else if (e.main) c.textMid else c.quiet,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text(
                            listOfNotNull(
                                if (here) "this book" else mine?.status?.label,
                                e.date?.let { d -> if (d > System.currentTimeMillis() / 1000) "out ${day(d)}" else localDay(d).year.toString() },
                            ).joinToString(" · "),
                            style = CpType.small, color = c.faint, maxLines = 1,
                        )
                        if (mine == null) Text(
                            "+ Want", style = CpType.small, color = c.accentText,
                            modifier = Modifier.padding(start = 8.dp).clip(CpShapes.pill).clickable(onClickLabel = "Add ${e.title} to Want to Read") {
                                vm.addPostBooks(listOf(io.github.prithirajn.readync.source.PostBooks.Found(e.title, book.author, e.cover, null, null, "series"))) { vm.notify(it, null) }
                            }.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                Text("From ${guide.source}.", style = CpType.small, color = c.faint, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}
