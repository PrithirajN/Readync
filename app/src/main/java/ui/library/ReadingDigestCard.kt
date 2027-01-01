package io.github.prithirajn.readync.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.source.SessionLog
import io.github.prithirajn.readync.sync.ReadingLog
import io.github.prithirajn.readync.sync.ReadingStats
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A book's reading in one card (what were four: Your reading, Your time with it, Day by day, Got a
 * few minutes?), nothing left out but smaller: three headline figures (pages, time read, time left),
 * a line for when it started and when it'll be done, the day-by-day strip (tap a bar for its day),
 * the rest as a tight grid, what fits in 15 min / 30 min / 1 h on one line, and where it came from.
 */
@Composable
fun ReadingDigestCard(book: Book, days: Map<String, ReadDay>?, /** Minutes for what was read outside any day kept ([io.github.prithirajn.readync.sync.ReadPace.untimed]). */ untimed: Int = 0) {
    val context = LocalContext.current.applicationContext
    val c = Cp.colors
    val finished = book.status == ReadStatus.FINISHED || book.percent >= 99
    val r = remember(book, days) { ReadingStats.of(book, readDays = days) }
    val timeData = produceState<Pair<ReadingLog.BookTime, Int?>?>(null, book, days, untimed) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val t = ReadingLog.bookTime(SessionLog.load(), setOf(book.document) + book.aliases, book.pageCount, book.percentage, finished, days)
                    .let { ReadingLog.withUntimed(it, untimed) } ?: return@runCatching null
                val words = if (t.sessions > 0) runCatching { WordCounts.of(context, book.document) }.getOrNull() else null
                t to words
            }.getOrNull()
        }
    }.value
    val t = timeData?.first
    if (r.isEmpty && t == null && days.isNullOrEmpty()) return
    val words = timeData?.second
    val dmy = remember { DateTimeFormatter.ofPattern("d MMM yyyy") }
    val dm = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    fun hours(m: Int) = if (m < 60) "$m min" else "${m / 60} h" + (if (m % 60 > 0) " ${m % 60} min" else "")

    // The three that matter most, big.
    val heads = buildList {
        if (r.pagesRead != null && r.pageCount != null) add("pages" to "${r.pagesRead}/${r.pageCount}")
        else add("read" to "${book.percent}%")
        t?.let { add((if (it.estimated) "read, about" else "read") to readTime(it.seconds)) }
        if (!finished) t?.leftSecs?.let { add("left" to readTime(it)) }
        else r.days?.let { d -> add("to read it" to "$d day${if (d == 1) "" else "s"}") }
    }
    // One line of dates: started, days read, done (or finished).
    val done = t?.doneAround?.let { dm.format(it) } ?: r.eta?.let { dm.format(it) }
    val dates = listOfNotNull(
        r.started?.let { "Started ${dmy.format(it)}" },
        if (!finished) r.days?.let { d -> "$d day${if (d == 1) "" else "s"} read" } else null,
        r.finished?.let { "finished ${dmy.format(it)}" } ?: done?.let { "done around $it" },
    ).joinToString(" \u00B7 ")
    // The rest, small.
    val cells = buildList {
        t?.let { b ->
            if (b.sessions > 0) add("Sessions" to "${b.sessions}") else if (b.daysRead > 0) add("Sessions" to "about ${b.daysRead}")
            if (b.sessions > 1) add("Typical" to readTime(b.averageSecs.toLong()))
            if (b.sessions > 1) add("Longest" to readTime(b.longestSecs.toLong()))
            b.secsPerPage?.let { s ->
                add("A page" to (if (s < 90) "${Math.round(s)} s" else String.format(Locale.getDefault(), "%.1f min", s / 60)))
                add("An hour" to "${Math.round(3600 / s)} pages")
            }
            if (words != null && b.seconds >= 1800 && !b.estimated) {
                val read = if (finished) 1.0 else book.percentage
                if (read >= 0.05) add("Words/min" to "${Math.round(words * read / (b.seconds / 60.0))}")
            }
            b.secsPerDay?.let { add("A reading day" to readTime(it.toLong())) }
        }
        r.pagesPerDay?.let { p ->
            val n = if (p >= 10) "${Math.round(p)}" else String.format(Locale.getDefault(), "%.1f", p).removeSuffix(".0").removeSuffix(",0")
            add("Pace" to "$n pages/day")
        }
        t?.lastRead?.let { add("Last read" to ago(it * 1000)) }
    }

    VSpace(16)
    CpCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(if (finished) "How it went" else "Your reading", style = CpType.small, color = c.quiet)
            VSpace(6)
            val figure = CpType.section.copy(fontFamily = io.github.prithirajn.readync.ui.theme.Figures, fontSize = 22.sp, lineHeight = 26.sp, fontFeatureSettings = "'lnum'")
            Row(Modifier.fillMaxWidth()) {
                for ((label, value) in heads) Column(Modifier.weight(1f)) {
                    Text(value, style = figure, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(label, style = CpType.small, color = c.quiet)
                }
            }
            if (dates.isNotEmpty()) { VSpace(8); Text(dates, style = CpType.small, color = c.textMid) }

            // Day by day: a strip of thin bars, the chosen day on one line.
            if (!days.isNullOrEmpty()) DayStrip(days, ::hours)

            if (cells.isNotEmpty()) {
                VSpace(12)
                val small = CpType.label.copy(fontFamily = io.github.prithirajn.readync.ui.theme.Figures, fontFeatureSettings = "'lnum'")
                for (row in cells.chunked(3)) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        for ((label, value) in row) Column(Modifier.weight(1f)) {
                            Text(label, style = CpType.small.copy(fontSize = 11.sp), color = c.quiet, maxLines = 1)
                            Text(value, style = small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }

            // Where in the book the time went: a bar per 5%, taller where you were slower.
            if (t != null && t.bands.count { it > 0 } >= 3) {
                val max = t.bands.max().coerceAtLeast(1)
                val slow = t.bands.withIndex().maxByOrNull { it.value }!!.index
                VSpace(4)
                Text("Where the time went · most around ${slow * 5}–${slow * 5 + 5}%", style = CpType.small.copy(fontSize = 11.sp), color = c.quiet)
                VSpace(4)
                androidx.compose.foundation.Canvas(
                    Modifier.fillMaxWidth().height(22.dp).semantics { contentDescription = "Minutes spent along the book, most around ${slow * 5}%" },
                ) {
                    val slot = size.width / t.bands.size
                    t.bands.forEachIndexed { i, s ->
                        val h = (s.toFloat() / max).coerceIn(0.06f, 1f) * size.height
                        drawRoundRect(
                            if (s <= 0) c.track else if (i == slow) c.accent else c.accent.copy(alpha = 0.4f),
                            topLeft = androidx.compose.ui.geometry.Offset(i * slot + 1.dp.toPx(), size.height - h),
                            size = androidx.compose.ui.geometry.Size(slot - 2.dp.toPx(), h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                        )
                    }
                }
                VSpace(8)
            }

            // What fits in the time you have, on one line.
            val total = book.pageCount
            if (!finished && total != null) {
                val at = book.currentPage ?: Math.round(book.percentage * total).toInt()
                val left = total - at
                if (left > 0) {
                    val timed = days?.values.orEmpty().filter { (it.pages ?: 0) > 0 && (it.minutes ?: 0) > 0 }
                    val perMin = timed.takeIf { it.sumOf { d -> d.minutes ?: 0 } >= 20 }?.let { x -> x.sumOf { it.pages ?: 0 }.toDouble() / x.sumOf { it.minutes ?: 0 } } ?: 0.8
                    VSpace(4)
                    Text("Got a few minutes?", style = CpType.small.copy(fontSize = 11.sp), color = c.quiet)
                    VSpace(4)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (m in listOf(15, 30, 60)) {
                            val p = Math.round(m * perMin).toInt().coerceAtLeast(1)
                            Column(Modifier.weight(1f).clip(CpShapes.control).padding(vertical = 2.dp)) {
                                Text(hours(m), style = CpType.label, color = c.text)
                                Text(if (p >= left) "to the end" else "+$p \u2192 p. ${at + p}", style = CpType.small, color = c.textMid, maxLines = 1)
                            }
                        }
                    }
                    if (t?.leftSecs == null) { VSpace(4); Text("To the end: about ${hours(Math.round(left / perMin).toInt())}" + if (timed.isEmpty()) " at a usual pace" else "", style = CpType.small, color = c.faint) }
                }
            }

            // Where it came from, one line.
            val notes = listOfNotNull(
                if (t?.estimated == true) "Time worked out from the pages, at the pace you usually read" else if ((t?.sessions ?: 0) > 0) "Times from your CrossPoint sessions" else null,
                days?.values?.map { it.source }?.distinct()?.takeIf { it.isNotEmpty() }?.let { from ->
                    val named = from.filter { it != io.github.prithirajn.readync.sync.ReadPace.SOURCE }.map { if (it == io.github.prithirajn.readync.sync.ReadPace.TIMER) "the reading timer" else it }
                    "days from " + (named + (if (named.size < from.size) listOf("your page updates") else emptyList())).joinToString(", ")
                },
            )
            if (notes.isNotEmpty()) { VSpace(8); Text(notes.joinToString("; ") + ".", style = CpType.small, color = c.faint) }
        }
    }
}

/** The day-by-day strip: thin bars, one per day read (the last sixty), the picked day's line, and the full list on request. */
@Composable
private fun DayStrip(days: Map<String, ReadDay>, hours: (Int) -> String) {
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val sorted = remember(days) { days.entries.sortedByDescending { it.key } }
    fun estimate(d: ReadDay): Int? = if (d.minutes == null) d.pages?.takeIf { it > 0 }?.let { (it * 75 + 59) / 60 } else null
    fun line(d: ReadDay) = listOfNotNull(
        d.pages?.let { "$it page${if (it == 1) "" else "s"}" },
        d.minutes?.let { hours(it) } ?: estimate(d)?.let { "\u2248 " + hours(it) },
        d.reached?.let { "to ${Math.round(it * 100)}%" },
    ).joinToString(" \u00B7 ").ifEmpty { "read" }
    val bars = remember(sorted) { sorted.reversed().takeLast(60) }
    var picked by remember(days) { mutableStateOf(bars.size - 1) }
    var all by remember(days) { mutableStateOf(false) }
    val fmt = remember { DateTimeFormatter.ofPattern("EEE d MMM") }
    val values = bars.map { (it.value.pages ?: it.value.minutes ?: 0).toFloat() }
    val top = values.maxOrNull()?.takeIf { it > 0f } ?: 1f
    VSpace(12)
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(26.dp)
            .semantics { contentDescription = "Day by day: ${days.size} days read. Tap a bar for that day." }
            .pointerInput(bars) {
                detectTapGestures { p ->
                    picked = (p.x / (size.width / bars.size.toFloat())).toInt().coerceIn(0, bars.size - 1); Haptics.tick(view)
                }
            },
    ) {
        val slot = size.width / bars.size
        val w = (slot * 0.62f).coerceIn(2.dp.toPx(), 8.dp.toPx())
        values.forEachIndexed { i, v ->
            val h = (v / top).coerceIn(0.1f, 1f) * size.height
            drawRoundRect(
                if (i == picked) c.accent else c.accent.copy(alpha = 0.38f),
                topLeft = androidx.compose.ui.geometry.Offset(i * slot + (slot - w) / 2, size.height - h),
                size = androidx.compose.ui.geometry.Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
            )
        }
    }
    bars.getOrNull(picked)?.let { (day, d) ->
        val date = runCatching { java.time.LocalDate.parse(day) }.getOrNull()
        VSpace(4)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(date?.let { fmt.format(it) } ?: day, style = CpType.small, color = c.accentText)
            Text("  " + line(d), style = CpType.small, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sorted.size > 1) Text(
                if (all) "Hide" else "Every day", style = CpType.small, color = c.accentText,
                modifier = Modifier.clip(CpShapes.pill).bouncyClickable(CpShapes.pill, pressedScale = 0.92f, onClickLabel = if (all) "Hide the list" else "Show every day") { all = !all }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (all) for ((day, d) in sorted) {
        val date = runCatching { java.time.LocalDate.parse(day) }.getOrNull()
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(date?.let { fmt.format(it) } ?: day, style = CpType.small, color = c.textMid, modifier = Modifier.weight(1f))
            Text(line(d), style = CpType.small, color = c.text)
        }
    }
}
