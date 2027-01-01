@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.counted
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.SessionLog
import io.github.prithirajn.readync.sync.ReadingLog
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What the timeline, today and month views draw from, worked out in the background. */
internal class ReadingViewsData(
    val timeline: List<ReadingLog.Day>,
    val today: List<ReadingLog.Block>,
    val ratings: ReadingLog.Ratings?,
    val books: Map<String, Book>,
)

@Composable
internal fun rememberReadingViews(state: Snapshot): ReadingViewsData? {
    val stamp = state.extras["cp.sessionsAt"]
    return produceState<ReadingViewsData?>(null, state.books, state.readingDays, stamp) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val sessions = SessionLog.load()
                ReadingViewsData(
                    timeline = ReadingLog.timeline(state.books.values, state.readingDays, sessions),
                    today = ReadingLog.day(sessions, state.counted().books.values),
                    ratings = ReadingLog.ratings(state.counted().books.values),
                    books = state.books,
                )
            }.getOrNull()
        }
    }.value
}

private fun openBookAt(document: String) { AppActions.pending.value = AppAction.OpenBook(document) }

/** A book's own ink, the same everywhere it's drawn. */
@Composable
private fun inkOf(document: String): Color {
    val inks = Cp.colors.inks
    return inks[Math.floorMod(document.hashCode(), inks.size)].ink
}

internal fun readTime(secs: Long): String {
    val m = Math.round(secs / 60.0)
    return when {
        m < 1 -> "under a minute"
        m < 60 -> "$m min"
        m % 60 == 0L -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

@Composable
private fun ViewHead(title: String, trailing: String? = null, share: ShareCards.Kind? = null, period: Wrapped.Period = Wrapped.Period.THIS_YEAR) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = CpType.mono, color = c.faint) }
        share?.let { ShareLink(it, period) }
    }
}

@Composable
private fun ViewCard(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp)) { CpCard { Column(Modifier.padding(16.dp)) { content() } } }
}

// ---- Today, hour by hour (KOReader's "Today's timeline") ----

/** Today's reading as blocks on the day's hours, each in its book's ink, with each book's time. */
@Composable
internal fun TodayHoursCard(d: ReadingViewsData) {
    if (d.today.isEmpty()) return
    val c = Cp.colors
    val total = d.today.sumOf { it.secs.toLong() }
    ViewHead("Today, hour by hour", readTime(total))
    ViewCard {
        val first = (d.today.minOf { it.startSec } / 3600).coerceAtMost(20)
        val last = ((d.today.maxOf { it.startSec + it.secs } + 3599) / 3600).coerceIn(first + 4, 24)
        val span = (last - first) * 3600f
        val spoken = d.today.joinToString(", ") { b -> "${d.books[b.document]?.displayTitle ?: "a book"} ${readTime(b.secs.toLong())} from ${clock(b.startSec)}" }
        Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(4.dp)).background(c.track).semantics { contentDescription = "Today: $spoken" }) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight()) {
                for (b in d.today) {
                    val x = maxWidth * ((b.startSec - first * 3600) / span)
                    val w = (maxWidth * (b.secs / span)).coerceAtLeast(3.dp)
                    Box(Modifier.offset(x = x).width(w).fillMaxHeight().background(inkOf(b.document)))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(clock(first * 3600), style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f))
            Text(clock(last % 24 * 3600), style = CpType.mono, color = c.quiet)
        }
        Spacer(Modifier.height(10.dp))
        for ((doc, blocks) in d.today.groupBy { it.document }.entries.sortedByDescending { e -> e.value.sumOf { it.secs } }) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(inkOf(doc)))
                HSpace(8)
                Text(d.books[doc]?.displayTitle ?: "A book", style = CpType.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${readTime(blocks.sumOf { it.secs.toLong() })} · ${blocks.size} session${if (blocks.size == 1) "" else "s"}", style = CpType.mono, color = c.faint)
            }
        }
    }
}

private fun clock(secOfDay: Int): String {
    val h = (secOfDay / 3600) % 24
    val m = (secOfDay % 3600) / 60
    return java.time.LocalTime.of(h, m).format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
}

// ---- Timeline (CrossPoint Sync's Stats › Timeline) ----

private val dayHead = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())

private fun dayName(d: LocalDate, today: LocalDate = LocalDate.now()) = when (d) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> d.format(dayHead)
}

private fun entryLine(e: ReadingLog.Entry): String {
    val what = listOfNotNull(
        e.pages?.takeIf { it > 0 }?.let { "$it page${if (it == 1) "" else "s"}" },
        e.minutes?.takeIf { it > 0 }?.let { readTime(it * 60L) },
        when {
            e.fromPct != null && e.toPct != null && e.toPct > e.fromPct -> "${e.fromPct}% to ${e.toPct}%"
            e.toPct != null -> "to ${e.toPct}%"
            else -> null
        },
    ).joinToString(" · ")
    val mark = listOfNotNull("Started".takeIf { e.started }, "Finished".takeIf { e.finished }).joinToString(" · ")
    return listOf(mark, if (what.isNotEmpty()) (if (mark.isEmpty()) "Read $what" else what) else "").filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "Opened" }
}

@Composable
private fun TimelineDay(day: ReadingLog.Day, books: Map<String, Book>) {
    val c = Cp.colors
    Text(dayName(day.date), style = CpType.mono, color = c.accentText, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    for (e in day.entries) {
        val b = books[e.document] ?: continue
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).bouncyClickable(RoundedCornerShape(6.dp), pressedScale = 0.98f, onClickLabel = "Open ${b.displayTitle}") { openBookAt(b.document) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(3.dp).height(40.dp).clip(RoundedCornerShape(2.dp)).background(inkOf(b.document)))
            HSpace(8)
            BookCover(b.coverUrl, b.displayTitle, 27.dp, 40.dp)
            HSpace(10)
            Column(Modifier.weight(1f)) {
                Text(b.displayTitle, style = CpType.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(entryLine(e), style = CpType.small, color = if (e.finished) c.good else c.textMid, maxLines = 2)
            }
        }
    }
}

/** The last few days of reading, newest first; the whole timeline in a sheet. */
@Composable
internal fun TimelineCard(d: ReadingViewsData) {
    if (d.timeline.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    ViewHead("Timeline", "${d.timeline.size} days")
    ViewCard {
        for (day in d.timeline.take(3)) TimelineDay(day, d.books)
        Spacer(Modifier.height(8.dp))
        if (d.timeline.size > 3) PillButton("The whole timeline", onClick = { open = true })
    }
    if (open) PlainSheet("Timeline", { open = false }) {
        var shown by remember { mutableIntStateOf(21) }
        for (day in d.timeline.take(shown)) TimelineDay(day, d.books)
        if (d.timeline.size > shown) { VSpace(10); PillButton("Earlier days", onClick = { shown += 21 }) }
    }
}

// ---- A month (KOReader's and KoShelf's calendar) ----

/** A month as a calendar: each day a bar per book read (in its ink), the month's totals; back and forth by month. */
@Composable
internal fun MonthCalendarCard(d: ReadingViewsData) {
    if (d.timeline.isEmpty()) return
    val c = Cp.colors
    val now = YearMonth.now()
    val earliest = YearMonth.from(d.timeline.last().date)
    var shown by remember { mutableStateOf(now) }
    var picked by remember { mutableStateOf<LocalDate?>(null) }
    val m = remember(shown, d) { ReadingLog.month(shown, d.timeline) }
    // Its share card is for this month or the last (the months a card can be made for).
    ViewHead("Calendar", share = if (shown == now || shown == now.minusMonths(1)) ShareCards.Kind.CALENDAR else null, period = if (shown == now) Wrapped.Period.THIS_MONTH else Wrapped.Period.LAST_MONTH)
    ViewCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton("‹", onClick = { if (shown > earliest) { shown = shown.minusMonths(1); picked = null } })
            Text(shown.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + shown.year, style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            PillButton("›", onClick = { if (shown < now) { shown = shown.plusMonths(1); picked = null } })
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            for (i in 1..7) Text(java.time.DayOfWeek.of(i).getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        val first = shown.atDay(1)
        val lead = first.dayOfWeek.value - 1
        val cells = lead + shown.lengthOfMonth()
        val today = LocalDate.now()
        for (week in 0 until (cells + 6) / 7) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val n = week * 7 + col - lead + 1
                    if (n < 1 || n > shown.lengthOfMonth()) { Box(Modifier.weight(1f)); continue }
                    val date = shown.atDay(n)
                    val docs = m.days[date].orEmpty()
                    Column(
                        Modifier.weight(1f).aspectRatio(0.8f).padding(2.dp).clip(RoundedCornerShape(4.dp))
                            .background(if (date == picked) c.accent.copy(alpha = 0.18f) else if (docs.isNotEmpty()) c.track else Color.Transparent)
                            .bouncyClickable(RoundedCornerShape(4.dp), pressedScale = 0.95f, onClickLabel = date.format(dayHead)) { picked = if (picked == date) null else date }
                            .padding(3.dp),
                    ) {
                        Text("$n", style = CpType.mono, color = if (date == today) c.accentText else if (date.isAfter(today)) c.faint else c.textMid)
                        Spacer(Modifier.weight(1f))
                        for (doc in docs.take(3)) {
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(1.dp)).background(inkOf(doc)))
                            Spacer(Modifier.height(2.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val bits = listOfNotNull(
            "${m.days.size} day${if (m.days.size == 1) "" else "s"} read",
            "${m.books} book${if (m.books == 1) "" else "s"}",
            m.pages.takeIf { it > 0 }?.let { "$it pages" },
            m.minutes.takeIf { it > 0 }?.let { readTime(it * 60L) },
        )
        Quiet(bits.joinToString(" · "), color = c.faint)
        picked?.let { p -> d.timeline.firstOrNull { it.date == p }?.let { TimelineDay(it, d.books) } ?: Quiet("${p.format(dayHead)}: no reading", color = c.faint) }
    }
}

// ---- How you rate (Openreads) ----

/** Your stars as a spread, half-star steps, with the average and the one you give most. */
@Composable
internal fun RatingsCard(d: ReadingViewsData) {
    val r = d.ratings ?: return
    val c = Cp.colors
    fun stars(x: Double) = if (x % 1.0 == 0.0) "${x.toInt()}" else String.format(Locale.getDefault(), "%.1f", x)
    ViewHead("How you rate", "${r.rated} rated", ShareCards.Kind.TIERS)
    ViewCard {
        Text(
            "On average ${String.format(Locale.getDefault(), "%.2f", r.average)} stars" + (r.most?.let { " · ${stars(it)} is the one you give most" } ?: ""),
            style = CpType.body, color = c.text,
        )
        Spacer(Modifier.height(12.dp))
        val max = (r.counts.maxOrNull() ?: 0).coerceAtLeast(1)
        val spoken = r.counts.withIndex().filter { it.value > 0 }.joinToString(", ") { (i, n) -> "${stars((i + 1) / 2.0)} stars: $n" }
        Row(Modifier.fillMaxWidth().height(80.dp).semantics { contentDescription = "Your ratings: $spoken" }, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            r.counts.forEachIndexed { i, n ->
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (n > 0) Text("$n", style = CpType.mono, color = c.faint)
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((n.toFloat() / max).coerceIn(0.03f, 0.8f)).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(if (n == 0) c.track else if ((i + 1) / 2.0 == r.most) c.accent else c.accent.copy(alpha = 0.45f)),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until 10) Text(if (i % 2 == 1) stars((i + 1) / 2.0) else "", style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
