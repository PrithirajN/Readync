package io.github.prithirajn.readync.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Shelves
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.ui.theme.Marker
import java.time.LocalDate
import java.util.Locale

/*
 * The Library in the Highlighter look (21 Dec): the riso front page, stamps and slips drawn
 * instead as a notebook marked up with highlighters. The date and "The library" with the second
 * word under a stroke of yellow marker; the book on your nightstand with your last highlight
 * marked in the text; the shelves as plain tabs underlined in marker; each book a quiet row with
 * its progress as a marker stroke in its cover's colour.
 */


/** The top of the Library: today's date, "The library" marked up, and the tab's buttons. */
@Composable
internal fun HiLibraryHeader(actions: @Composable RowScope.() -> Unit) {
    val c = Cp.colors
    val today = LocalDate.now()
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                today.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + " \u00B7 day ${today.dayOfYear}",
                style = CpType.small.copy(fontSize = 13.sp), color = c.quiet, modifier = Modifier.weight(1f), maxLines = 1,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("The ", style = CpType.pageTitle.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium), color = c.text)
            HiMarkedTitle("library", c.accent, Modifier.padding(start = 6.dp))
        }
    }
}

/**
 * The book you're reading now: "Still on your nightstand" in marker pink, the title, where you are,
 * progress as a stroke of marker, and the last line you highlighted in it, marked as you marked it.
 */
@Composable
internal fun HiNightstand(state: Snapshot, book: Book, modifier: Modifier = Modifier) {
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val pink = c.inks[3]
    val pct = book.shownPercentage.toFloat().coerceIn(0f, 1f)
    val total = book.pageCount
    val where = if (total != null && total > 0) "page ${(pct * total).toInt().coerceIn(0, total)} of $total" else "${book.shownPercent}% read"
    val last = io.github.prithirajn.readync.sync.HistoryImport.clipsOf(state, book.document).maxByOrNull { it.createdAt }
    Column(
        modifier
            .fillMaxWidth()
            .clip(CpShapes.card)
            .background(c.raised)
            .border(1.dp, c.hairline, CpShapes.card)
            .bouncyClickable(CpShapes.card, pressedScale = 0.985f, role = Role.Button, onClickLabel = "Open ${book.displayTitle}") {
                Haptics.tick(view)
                AppActions.pending.value = AppAction.OpenBook(book.document)
            }
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Still on your nightstand", fontFamily = Marker, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = pink.text, modifier = Modifier.weight(1f))
            Text("${book.shownPercent}%", style = CpType.small, color = c.quiet)
        }
        Text(book.displayTitle, style = CpType.section.copy(fontSize = 21.sp, lineHeight = 26.sp), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        Text(listOfNotNull(book.author, where).joinToString(" \u00B7 "), style = CpType.small.copy(fontSize = 13.sp), color = c.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        Box(Modifier.padding(top = 12.dp)) { MarkerBar(pct, c.accent) }
        last?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { said ->
            val short = if (said.length > 90) said.take(88).trimEnd() + "\u2026" else said
            Text("Last marked", style = CpType.small, color = c.quiet, modifier = Modifier.padding(top = 12.dp))
            HiMarkedPassage(
                short, c.accent.copy(alpha = if (c.isDark) 0.45f else 0.38f), seed = short.hashCode(),
                style = CpType.body.copy(lineHeight = CpType.body.lineHeight * 1.25f), color = c.text, maxLines = 3,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        val lastLine = state.journal[book.document]?.maxByOrNull { it.at }
        Text(
            if (lastLine == null) "Write in your journal \u203A" else "Write the next line \u203A",
            style = CpType.small.copy(fontSize = 13.sp), color = c.accentText,
            modifier = Modifier.padding(top = 10.dp).clickable(role = Role.Button) {
                Haptics.tick(view)
                AppActions.pending.value = AppAction.OpenJournal(book.document)
            },
        )
    }
}

/** Progress as a marker stroke inside a rounded track. */
@Composable
internal fun MarkerBar(fraction: Float, color: Color, height: androidx.compose.ui.unit.Dp = 14.dp) {
    val c = Cp.colors
    Box(Modifier.fillMaxWidth().height(height).clip(CpShapes.pill).background(c.track).padding(2.dp)) {
        SegmentBar(fraction, height = height - 4.dp, on = color.copy(alpha = 0.92f), off = Color.Transparent)
    }
}

/** The shelves as tabs on their own strip, the chosen one marked (see [HiTabStrip]). */
@Composable
internal fun HiShelfTabs(current: ReadStatus, counts: Map<ReadStatus, Int>, highlightsOn: Boolean, onSelect: (ReadStatus) -> Unit) {
    val tabs = Shelves.tabs
    val labels = tabs.map { t ->
        val n = counts[t] ?: 0
        (if (t == ReadStatus.DNF) "Did not finish" else t.label) + if (t == current && !highlightsOn && n > 0) " $n" else ""
    }
    val sel = if (highlightsOn) -1 else tabs.indexOf(current)
    HiTabStrip(labels, sel, { onSelect(tabs[it]) }, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
}

/** One book in the list: its cover, title and author, a marker stroke for where you are, and the figures at the right. */
@Composable
internal fun HiIndexRow(
    book: Book, status: String?, lastRead: String, where: String?, held: Boolean, place: String?,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val c = Cp.colors
    val ink = rememberBookInk(book.coverUrl)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = book.displayTitle, onClick = onClick).padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The cover a size up (24 Dec), resting on a stroke of marker in its own ink.
            HiMarkedCover(book, ink, 56.dp, 84.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(book.displayTitle, style = CpType.label.copy(fontSize = 15.sp, lineHeight = 20.sp), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    // A small tag (an ARC, 22 Dec): the word on a short stroke of marker.
                    status?.let {
                        Spacer(Modifier.width(8.dp))
                        Text(it, style = CpType.chip, color = c.text, maxLines = 1,
                            modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(c.accent.copy(alpha = if (c.isDark) 0.45f else 0.38f)).padding(horizontal = 6.dp, vertical = 1.dp))
                    }
                }
                val sub = listOfNotNull(book.author, place ?: where, if (held) "not sent yet" else null).joinToString(" \u00B7 ")
                if (sub.isNotEmpty()) Text(sub, style = CpType.small, color = c.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
                Box(Modifier.padding(top = 8.dp)) {
                    MarkerBar(book.shownPercentage.toFloat().coerceIn(0f, 1f), ink, 10.dp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text("${book.shownPercent}%", style = CpType.label.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                Text(lastRead, style = CpType.small.copy(fontSize = 11.sp), color = c.quiet, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
    }
}

/** "Index" and its list/covers switch, set plainly. */
@Composable
internal fun HiIndexHeading(subtitle: String, switch: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val c = Cp.colors
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("All books", style = CpType.section, color = c.text)
            Text(subtitle, style = CpType.small, color = c.quiet)
        }
        switch()
    }
}

/**
 * A cover on a stroke of marker in the book's ink (Highlighter): the stroke runs across behind its
 * lower half and past both sides, a little tilted, never twice alike between books.
 */
@Composable
internal fun HiMarkedCover(book: Book, ink: Color, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
    val c = Cp.colors
    val pass = remember(book.document) { MarkerPass(kotlin.random.Random(book.document.hashCode())).also { it.t = 1f } }
    Box(
        Modifier.size(width + 12.dp, height + 4.dp).drawBehind {
            drawMarkerBand(ink.copy(alpha = if (c.isDark) 0.4f else 0.32f), top = size.height * 0.64f, height = size.height * 0.24f, pass = pass, radius = 4.dp.toPx())
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { rotationZ = pass.tiltDeg * 0.6f; shadowElevation = 4.dp.toPx(); shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp); clip = true }) {
            BookCover(book.coverUrl, book.displayTitle, width, height)
        }
    }
}
