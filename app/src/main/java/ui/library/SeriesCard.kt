package io.github.prithirajn.readync.ui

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
    VSpace(14)
    CpCard {
        Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp)) {
            Text(name, style = CpType.bodyStrong, color = c.text)
            Text(standing.line, style = CpType.small, color = if (standing.stalled) c.errorText else c.quiet)
            val read = guide.entries.count { SeriesGuide.read(yours[it.position]) }
            val between = guide.entries.count { !it.main }
            Quiet(
                "You've read $read of ${guide.entries.size}" + (if (between > 0) " (with $between novella${if (between == 1) "" else "s"} or stories between the books)" else "") +
                    if (open) "" else " · Reading order ›",
                color = c.faint,
            )
            if (open) {
                VSpace(10)
                for (e in guide.entries) {
                    val mine = yours[e.position]
                    val here = mine?.document == book.document
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                SeriesGuide.read(mine) -> "✓"
                                mine != null && mine.percent > 0 -> "▶"
                                else -> "·"
                            },
                            style = CpType.bodyStrong, color = if (SeriesGuide.read(mine)) c.accentText else c.faint, modifier = Modifier.width(22.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(e.title, style = if (here) CpType.bodyStrong else CpType.body, color = if (e.main) c.text else c.textMid, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Quiet(
                                listOfNotNull(
                                    e.label + if (!e.main) " · novella or story" else "",
                                    e.date?.let { d -> if (d > System.currentTimeMillis() / 1000) "out ${day(d)}" else localDay(d).year.toString() },
                                    if (here) "this book" else mine?.status?.label,
                                ).joinToString(" · "),
                                color = c.faint, maxLines = 1,
                            )
                        }
                        if (mine == null) PillButton("Want", {
                            vm.addPostBooks(listOf(io.github.prithirajn.readync.source.PostBooks.Found(e.title, book.author, e.cover, null, null, "series"))) { vm.notify(it, null) }
                        })
                    }
                }
                Quiet("From ${guide.source}.", Modifier.padding(top = 6.dp), color = c.faint)
            }
        }
    }
}
