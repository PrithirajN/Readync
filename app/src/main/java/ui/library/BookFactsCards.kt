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
fun AwardsCard(f: BookFacts?) {
    val i = f?.isfdb ?: return
    if (i.awards.isEmpty()) return
    val c = Cp.colors
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val all = remember(i) { i.awardsInOrder }
    var more by remember(i) { mutableStateOf(false) }
    val wins = all.count { it.won }
    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (wins > 0) "Awards · won $wins of ${all.size}" else "Awards · up for ${all.size}",
                style = CpType.small, color = c.quiet,
            )
            VSpace(8)
            for (a in if (more) all else all.take(AWARDS_SHOWN)) {
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                    Text(a.year?.toString() ?: "", style = CpType.small, color = c.quiet, modifier = Modifier.padding(end = 10.dp).width(36.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.award + (a.category?.let { ", $it" } ?: ""), style = CpType.body, color = c.text)
                        a.result?.let { Text(it, style = CpType.small, color = if (a.won) c.accentText else c.textMid) }
                    }
                }
            }
            if (all.size > AWARDS_SHOWN) {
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
fun FeelCard(f: BookFacts?) {
    if (f == null || (f.moods.isEmpty() && f.genres.isEmpty() && f.warnings.isEmpty() && f.tropes.isEmpty() && f.pace == null)) return
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    remember { io.github.prithirajn.readync.data.HardNos.load(context) }
    val nos by io.github.prithirajn.readync.data.HardNos.current.collectAsState()
    val hits = remember(f, nos) { io.github.prithirajn.readync.data.HardNos.hits(nos, f.warnings) }
    var showWarnings by remember(f) { mutableStateOf(false) }
    var showEnding by remember(f) { mutableStateOf(false) }
    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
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

/**
 * The book's reading in numbers: pages, how long it's been going, pace, and when it'll be done
 * at that pace. Finished books say how long they took.
 */
@Composable
fun ReadingStatsCard(book: Book, readDays: Map<String, io.github.prithirajn.readync.data.ReadDay>? = null) {
    val r = remember(book, readDays) { ReadingStats.of(book, readDays = readDays) }
    if (r.isEmpty) return
    val c = Cp.colors
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM yyyy") }
    val finished = book.status == ReadStatus.FINISHED
    val cells = buildList {
        if (r.pagesRead != null && r.pageCount != null) add("Print pages" to "${r.pagesRead} of ${r.pageCount}")
        r.days?.let { d -> add((if (finished) "Read in" else "Days read") to "$d day${if (d == 1) "" else "s"}") }
        r.started?.let { add("Started" to fmt.format(it)) }
        r.finished?.let { add("Finished" to fmt.format(it)) }
        r.pagesPerDay?.let { p ->
            val n = if (p >= 10) "${Math.round(p)}" else String.format(java.util.Locale.getDefault(), "%.1f", p).removeSuffix(".0").removeSuffix(",0")
            add("Pace" to (if (n == "1") "a page a day" else "$n pages a day"))
        }
        r.eta?.let { add("Done around" to fmt.format(it)) }
    }
    if (cells.isEmpty()) return
    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text(if (finished) "How it went" else "Your reading", style = CpType.small, color = c.quiet)
            VSpace(10)
            for (row in cells.chunked(2)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((label, value) in row) {
                        Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
                            Text(label, style = CpType.small, color = c.quiet)
                            // Numbers in the Literata figures (Bodoni's 4 read as 1: "49 of 224" came out "19 of 22 1").
                            Text(value, style = CpType.section.copy(fontFamily = io.github.prithirajn.readync.ui.theme.Figures, fontSize = 19.sp, fontFeatureSettings = "'lnum'"), color = c.text)
                        }
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
            if (r.eta != null) Quiet("At your pace since you started.", color = c.faint)
        }
    }
}

/**
 * Day by day, compact: a strip of thin bars, one per day you read the book (oldest on the left, the
 * last sixty), tall by pages (else minutes). Tap a bar for that day; the newest is shown until you do.
 * The full list of days opens on request. Shown only when there's any.
 */
@Composable
fun DayByDayCard(days: Map<String, io.github.prithirajn.readync.data.ReadDay>?) {
    if (days.isNullOrEmpty()) return
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val sorted = remember(days) { days.entries.sortedByDescending { it.key } }
    var all by remember(days) { mutableStateOf(false) }
    val totalPages = remember(days) { days.values.mapNotNull { it.pages }.sum() }
    // Days known only by their pages get an estimate, at 75 seconds a page (crosspoint-sync 038f77e).
    fun estimate(d: io.github.prithirajn.readync.data.ReadDay): Int? = if (d.minutes == null) d.pages?.takeIf { it > 0 }?.let { (it * 75 + 59) / 60 } else null
    val totalMinutes = remember(days) { days.values.sumOf { it.minutes ?: estimate(it) ?: 0 } }
    val anyEstimated = remember(days) { days.values.any { estimate(it) != null } }
    val fmt = remember { java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy") }
    val short = remember { java.time.format.DateTimeFormatter.ofPattern("d MMM") }
    fun hours(m: Int) = if (m < 60) "$m min" else "${m / 60} h" + (if (m % 60 > 0) " ${m % 60} min" else "")
    fun line(d: io.github.prithirajn.readync.data.ReadDay) = listOfNotNull(
        d.pages?.let { "$it page${if (it == 1) "" else "s"}" },
        d.minutes?.let { hours(it) } ?: estimate(d)?.let { "≈ " + hours(it) },
        d.reached?.let { "to ${Math.round(it * 100)}%" },
    ).joinToString(" · ").ifEmpty { "read" }
    val bars = remember(sorted) { sorted.reversed().takeLast(60) }
    var picked by remember(days) { mutableStateOf(bars.size - 1) }
    VSpace(16)
    CpCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Day by day", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
                Text(
                    listOfNotNull(
                        "${days.size} day${if (days.size == 1) "" else "s"}",
                        totalPages.takeIf { it > 0 }?.let { "$it pages" },
                        totalMinutes.takeIf { it > 0 }?.let { (if (anyEstimated) "≈ " else "") + hours(it) },
                    ).joinToString(" · "),
                    style = CpType.small, color = c.quiet,
                )
            }
            val values = bars.map { (it.value.pages ?: it.value.minutes ?: 0).toFloat() }
            val top = values.maxOrNull()?.takeIf { it > 0f } ?: 1f
            VSpace(10)
            // Thin bars on a baseline; the chosen day in full ink.
            androidx.compose.foundation.Canvas(
                Modifier.fillMaxWidth().height(34.dp).pointerInput(bars) {
                    detectTapGestures { p ->
                        val i = (p.x / (size.width / bars.size.toFloat())).toInt().coerceIn(0, bars.size - 1)
                        picked = i; Haptics.tick(view)
                    }
                },
            ) {
                val slot = size.width / bars.size
                val w = (slot * 0.62f).coerceIn(2.dp.toPx(), 10.dp.toPx())
                values.forEachIndexed { i, v ->
                    val h = (v / top).coerceIn(0.08f, 1f) * size.height
                    drawRoundRect(
                        if (i == picked) c.accent else c.accent.copy(alpha = 0.38f),
                        topLeft = androidx.compose.ui.geometry.Offset(i * slot + (slot - w) / 2, size.height - h),
                        size = androidx.compose.ui.geometry.Size(w, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                    )
                }
            }
            // The chosen day, one line.
            bars.getOrNull(picked)?.let { (day, d) ->
                val date = runCatching { java.time.LocalDate.parse(day) }.getOrNull()
                VSpace(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(date?.let { fmt.format(it) } ?: day, style = CpType.label, color = c.accentText, modifier = Modifier.weight(1f))
                    Text(line(d), style = CpType.label, color = c.text)
                }
            }
            if (all) {
                VSpace(6)
                for ((day, d) in sorted) {
                    val date = runCatching { java.time.LocalDate.parse(day) }.getOrNull()
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(date?.let { short.format(it) } ?: day, style = CpType.small, color = c.textMid, modifier = Modifier.weight(1f))
                        Text(line(d), style = CpType.small, color = c.text)
                    }
                }
            }
            val from = remember(days) { days.values.map { it.source }.distinct().joinToString(", ") }
            VSpace(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("From $from", style = CpType.small, color = c.faint, modifier = Modifier.weight(1f), maxLines = 1)
                if (sorted.size > 1) Text(
                    if (all) "Hide the list" else "Every day",
                    style = CpType.small, color = c.accentText,
                    modifier = Modifier.clip(CpShapes.pill).bouncyClickable(CpShapes.pill, pressedScale = 0.92f, onClickLabel = if (all) "Hide the list" else "Show every day") { all = !all }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/**
 * What fits in the time you have: 15 minutes, half an hour, an hour — how many pages that is at
 * your own speed in this book (from the days you timed), the page you'd reach, and the time left
 * to the end. For a commute, a lunch break, bedtime.
 */
@Composable
fun FitsYourGap(book: Book, days: Map<String, io.github.prithirajn.readync.data.ReadDay>?) {
    val total = book.pageCount ?: return
    if (book.status == ReadStatus.FINISHED || book.percent >= 99) return
    val at = book.currentPage ?: Math.round(book.percentage * total).toInt()
    val left = (total - at).takeIf { it > 0 } ?: return
    val c = Cp.colors
    // Your speed here: pages over minutes on the days both were counted; else about 75 seconds a page.
    val timed = days?.values.orEmpty().filter { (it.pages ?: 0) > 0 && (it.minutes ?: 0) > 0 }
    val perMin = timed.takeIf { it.sumOf { d -> d.minutes ?: 0 } >= 20 }?.let { t -> t.sumOf { it.pages ?: 0 }.toDouble() / t.sumOf { it.minutes ?: 0 } } ?: 0.8
    fun hours(m: Int) = if (m < 60) "$m min" else "${m / 60} h" + (if (m % 60 > 0) " ${m % 60} min" else "")
    VSpace(16)
    CpCard {
        Column(Modifier.padding(16.dp)) {
            Text("Got a few minutes?", style = CpType.small, color = c.quiet)
            VSpace(8)
            for (m in listOf(15, 30, 60)) {
                val p = Math.round(m * perMin).toInt().coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(hours(m), style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(0.35f))
                    Text(if (p >= left) "the rest of the book" else "about $p pages, to page ${at + p}", style = CpType.body, color = c.textMid, modifier = Modifier.weight(1f))
                }
            }
            VSpace(6)
            Quiet("To the end: about ${hours(Math.round(left / perMin).toInt())}" + if (timed.isEmpty()) " (at a usual pace; time a session for yours)" else " at your speed in this book.", color = c.faint)
        }
    }
}
