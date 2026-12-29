package io.github.prithirajn.readync.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.sync.ReadingStats
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import java.time.format.DateTimeFormatter

/** "Dungeon Crawler Carl · Book 4", for under the author (ISFDB's series when no tracker gave one). */
fun seriesLine(f: BookFacts?): String? {
    f ?: return null
    val series = f.series ?: f.isfdb?.series ?: return null
    val number = if (f.series != null) f.seriesNumber else f.isfdb?.seriesNumber
    return series + (number?.let { " · Book $it" } ?: "")
}

/**
 * The awards a book was up for, from ISFDB: wins first, five shown until you ask for the rest,
 * and a tap through to the book on ISFDB.
 */
@Composable
fun AwardsCard(f: BookFacts?, bare: Boolean = false) {
    val i = f?.isfdb ?: return
    if (i.awards.isEmpty()) return
    val c = Cp.colors
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val all = remember(i) { i.awardsInOrder }
    var more by remember(i) { mutableStateOf(false) }
    val wins = all.count { it.won }
    FactShell(bare) {
        run {
            Text(
                if (wins > 0) "Awards · won $wins of ${all.size}" else "Awards · up for ${all.size}",
                style = CpType.small, color = c.quiet,
            )
            VSpace(8)
            for (a in if (more) all else all.take(if (bare) 3 else AWARDS_SHOWN)) {
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                    Text(a.year?.toString() ?: "", style = CpType.small, color = c.quiet, modifier = Modifier.padding(end = 10.dp).width(36.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.award + (a.category?.let { ", $it" } ?: ""), style = CpType.body, color = c.text)
                        a.result?.let { Text(it, style = CpType.small, color = if (a.won) c.accentText else c.textMid) }
                    }
                }
            }
            if (all.size > (if (bare) 3 else AWARDS_SHOWN)) {
                VSpace(6)
                Text(if (more) "Show fewer" else "Show all ${all.size}", style = CpType.small, color = c.accentText,
                    modifier = Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.97f, role = Role.Button) { more = !more })
            }
            VSpace(10)
            val id = i.titleId
            Quiet(
                if (id != null) "From ISFDB · tap to see it there" else "From ISFDB",
                color = c.faint,
                modifier = if (id != null) Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.97f, role = Role.Button) {
                    runCatching { links.openUri(io.github.prithirajn.readync.source.Isfdb.titleUrl(id)) }
                } else Modifier,
            )
        }
    }
}

private const val AWARDS_SHOWN = 5

/** "4.4 from 5.1k readers · 2021", the rating's star drawn beside it. */
@Composable
fun RatingLine(f: BookFacts?) {
    if (f == null || (f.rating == null && f.year == null)) return
    val c = Cp.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        f.rating?.let { r ->
            LucideIcon(R.drawable.lucide_star_filled, Modifier.size(14.dp), Color(0xFFF2B84B))
            HSpace(4)
            Text(String.format(java.util.Locale.getDefault(), "%.1f", r), style = CpType.bodyStrong, color = c.text)
            f.ratingsCount?.let { n -> Text(" from ${compact(n)} reader${if (n == 1) "" else "s"}", style = CpType.small, color = c.quiet) }
        }
        f.year?.let { y -> Text((if (f.rating != null) " · " else "") + y, style = CpType.small, color = c.quiet) }
    }
}

private fun compact(n: Int): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.getDefault(), "%.1fM", n / 1_000_000.0).replace(".0M", "M")
    n >= 1_000 -> String.format(java.util.Locale.getDefault(), "%.1fk", n / 1_000.0).replace(".0k", "k")
    else -> n.toString()
}

/** A small picture for the moods readers tag most; a plain dot for the rest. */
private fun moodEmoji(mood: String): String = when (mood.lowercase().trim()) {
    "adventurous" -> "🗺️"
    "funny" -> "😂"
    "tense" -> "😬"
    "dark" -> "🌑"
    "lighthearted" -> "🎈"
    "emotional" -> "🥲"
    "hopeful" -> "🌱"
    "mysterious" -> "🔍"
    "reflective" -> "💭"
    "sad" -> "😢"
    "inspiring" -> "✨"
    "informative" -> "📚"
    "challenging" -> "🧗"
    "relaxing" -> "🛋️"
    "fast-paced", "fast paced", "fast" -> "⚡"
    "slow-paced", "slow paced", "slow" -> "🐢"
    "medium-paced", "medium paced", "medium" -> "🚶"
    "romantic" -> "💕"
    "scary", "creepy" -> "👻"
    else -> "•"
}

/**
 * How the book feels, from what readers tagged it with: moods as chips, genres in a line, and
 * content warnings kept behind a tap (some are spoilers).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeelCard(f: BookFacts?, bare: Boolean = false) {
    if (f == null || (f.moods.isEmpty() && f.genres.isEmpty() && f.warnings.isEmpty() && f.tropes.isEmpty() && f.pace == null)) return
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    remember { io.github.prithirajn.readync.data.HardNos.load(context) }
    val nos by io.github.prithirajn.readync.data.HardNos.current.collectAsState()
    val hits = remember(f, nos) { io.github.prithirajn.readync.data.HardNos.hits(nos, f.warnings) }
    var showWarnings by remember(f) { mutableStateOf(false) }
    var showEnding by remember(f) { mutableStateOf(false) }
    FactShell(bare) {
        run {
            // Your hard no's, first and plain: this book has something you never want to walk into.
            if (hits.isNotEmpty()) {
                Text("Has your hard no's: " + hits.joinToString(", "), style = CpType.bodyStrong, color = c.warn)
                VSpace(12)
            }
            if (f.moods.isNotEmpty() || f.pace != null) {
                Text("Readers find it", style = CpType.small, color = c.quiet)
                VSpace(8)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    f.pace?.let { p ->
                        Row(
                            Modifier
                                .background(c.accentTint, CpShapes.pill)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(moodEmoji(p), style = CpType.small)
                            HSpace(6)
                            Text(p, style = CpType.label, color = c.accentText)
                        }
                    }
                    for (m in f.moods) {
                        Row(
                            Modifier
                                .border(1.dp, c.accentRing, CpShapes.pill)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(moodEmoji(m), style = CpType.small)
                            HSpace(6)
                            Text(m.replaceFirstChar { it.uppercase() }, style = CpType.label, color = c.text)
                        }
                    }
                }
            }
            if (f.genres.isNotEmpty()) {
                if (f.moods.isNotEmpty() || f.pace != null) VSpace(14)
                Text("Genres", style = CpType.small, color = c.quiet)
                VSpace(4)
                Text(f.genres.joinToString(" · "), style = CpType.body, color = c.text)
            }
            if (f.tropes.isNotEmpty()) {
                VSpace(14)
                Text("Tropes", style = CpType.small, color = c.quiet)
                VSpace(4)
                Text(f.tropes.joinToString(" · "), style = CpType.body, color = c.text)
            }
            // Spice and the ending, from what readers tagged; the ending only when you ask (it's a spoiler of sorts).
            val spice = io.github.prithirajn.readync.data.ContentHints.spice(f)
            val ending = io.github.prithirajn.readync.data.ContentHints.ending(f)
            if (spice != null) { VSpace(12); Text("Spice: $spice", style = CpType.small, color = c.textMid) }
            if (ending != null) {
                VSpace(8)
                Text(if (showEnding) ending else "How it ends: tap to see (no plot given away)", style = CpType.small, color = c.textMid,
                    modifier = Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.97f, role = Role.Button) { showEnding = !showEnding })
            }
            if (f.warnings.isNotEmpty()) {
                VSpace(12)
                Row(
                    Modifier
                        .bouncyClickable(CpShapes.pill, pressedScale = 0.97f, role = Role.Button, onClickLabel = if (showWarnings) "Hide content warnings" else "Show content warnings") { showWarnings = !showWarnings }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LucideIcon(R.drawable.lucide_triangle_alert, Modifier.size(14.dp), c.quiet)
                    HSpace(6)
                    Text(
                        (if (showWarnings) "Hide" else "Show") + " content warnings (${f.warnings.size})",
                        style = CpType.small, color = c.textMid,
                    )
                }
                AnimatedVisibility(showWarnings) {
                    Column {
                        VSpace(6)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (w in f.warnings) {
                                // Tap one to make it a hard no (or not): flagged on every book from then on.
                                androidx.compose.foundation.layout.Box(Modifier.bouncyClickable(CpShapes.pill, pressedScale = 0.95f, role = Role.Button) { io.github.prithirajn.readync.data.HardNos.toggle(context, w) }) {
                                    when {
                                        io.github.prithirajn.readync.data.HardNos.isNo(nos, w) -> Chip("\u2715 $w", color = c.warn, background = c.warn.copy(alpha = 0.22f))
                                        w in f.graphic -> Chip("Graphic: $w", color = c.warn, background = c.warn.copy(alpha = 0.14f))
                                        else -> Chip(w, color = c.textMid, background = c.divider)
                                    }
                                }
                            }
                        }
                        VSpace(6)
                        Quiet("Tap one to make it a hard no: books with it are flagged everywhere.", color = c.faint)
                    }
                }
            }
            if (f.ratings.size > 1) {
                VSpace(12)
                Text(
                    "Rated " + f.ratings.entries.joinToString(" · ") { (site, r) -> String.format(java.util.Locale.getDefault(), "%.1f on %s", r, site) },
                    style = CpType.small, color = c.quiet,
                )
            }
            VSpace(10)
            Quiet("Tagged by readers on ${f.source}", color = c.faint)
        }
    }
}

/** A fact's own card, or (bare) a section of the About the book card, a hairline above it. */
@Composable
internal fun FactShell(bare: Boolean, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    if (bare) {
        RowDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), content = content)
    } else {
        VSpace(16)
        CpCard { Column(Modifier.padding(16.dp), content = content) }
    }
}

/**
 * About the book, in one card (it was three or four): how readers find it (moods, genres, tropes,
 * warnings), its awards, and a film or series on the way; the series stays its own compact card.
 */
@Composable
fun AboutBookCard(state: io.github.prithirajn.readync.data.Snapshot, book: io.github.prithirajn.readync.data.Book) {
    val f = state.facts[book.document]
    val feel = f != null && (f.moods.isNotEmpty() || f.genres.isNotEmpty() || f.warnings.isNotEmpty() || f.tropes.isNotEmpty() || f.pace != null)
    val awards = f?.isfdb?.awards?.isNotEmpty() == true
    val screen = onScreenItem(state, book) != null
    if (!feel && !awards && !screen) return
    val c = Cp.colors
    VSpace(16)
    CpCard {
        Column {
            Text("About the book", style = CpType.small, color = c.quiet, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 10.dp))
            if (screen) OnScreenCard(state, book, bare = true)
            if (feel) FeelCard(f, bare = true)
            if (awards) AwardsCard(f, bare = true)
        }
    }
}
