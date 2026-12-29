@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.prithirajn.readync.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.launch

// The Stats tab's newer parts (4 Dec), in the order of its sections: Now, Patterns, You, Up next,
// Your year. Each is one list item; the numbers come from [StatsMore], worked out in the background.

private fun openBook(document: String) { AppActions.pending.value = AppAction.OpenBook(document) }
private val dayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
private fun num(n: Int) = String.format(Locale.getDefault(), "%,d", n)

/** A section of the tab: its name large, a line on what's in it, and a firm rule. */
@Composable
internal fun StatsSection(title: String, line: String? = null, folded: Boolean = false, onToggle: (() -> Unit)? = null) {
    val c = Cp.colors
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 34.dp)) {
        // Tap the name to fold the section away (or open it again); remembered (4 Dec).
        Row(
            Modifier.fillMaxWidth().then(if (onToggle != null) Modifier.clip(RoundedCornerShape(8.dp)).bouncyClickable(RoundedCornerShape(8.dp), pressedScale = 0.99f, onClickLabel = if (folded) "Show $title" else "Fold $title", onClick = onToggle) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = CpType.section, color = if (folded) c.textMid else c.text, modifier = Modifier.weight(1f))
            if (onToggle != null) Text(if (folded) "Show" else "Fold", style = CpType.small, color = c.faint)
        }
        line?.takeIf { !folded }?.let { Quiet(it, color = c.faint) }
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.5.dp).background(c.text.copy(alpha = 0.55f)))
    }
}

/** A card's heading inside a section. */
@Composable
private fun CardHead(title: String, trailing: String? = null, share: ShareCards.Kind? = null) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = CpType.mono, color = c.faint) }
        share?.let { k -> ShareLink(k) }
    }
}

/** "Share" beside a card's heading: opens its share card (ShareCards) for this year. */
@Composable
internal fun ShareLink(kind: ShareCards.Kind, period: Wrapped.Period = Wrapped.Period.THIS_YEAR) {
    val c = Cp.colors
    Text(
        "Share", style = CpType.small, color = c.accentText,
        modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "Share as a picture") { CardShare.show(kind, period) }.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp)) { CpCard { Column(Modifier.padding(16.dp)) { content() } } }
}

// ---- Now ----

/** When each book you're reading will be done at your pace, and what a finish-by day would take. */
@Composable
internal fun ForecastsCard(vm: AppViewModel, list: List<StatsMore.Forecast>) {
    if (list.isEmpty()) return
    val c = Cp.colors
    val context = LocalContext.current
    val today = LocalDate.now()
    CardHead("Finishing", "at your pace")
    Card {
        list.take(5).forEachIndexed { i, f ->
            if (i > 0) { androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp)); RowDivider(); androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp)) }
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.clip(RoundedCornerShape(4.dp)).bouncyClickable(RoundedCornerShape(4.dp), pressedScale = 0.95f, onClickLabel = "Open ${f.book.displayTitle}") { openBook(f.book.document) }) {
                    BookCover(f.book.coverUrl, f.book.displayTitle, 36.dp, 54.dp)
                }
                HSpace(12)
                Column(Modifier.weight(1f)) {
                    Text(f.book.displayTitle, style = CpType.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val pace = if (f.perDay >= 1) "about ${Math.round(f.perDay)} pages a day" else null
                    Text(
                        when {
                            f.eta == null -> "${num(f.left)} pages left · read a little this week for a forecast"
                            else -> {
                                val d = ChronoUnit.DAYS.between(today, f.eta)
                                "Done ${if (d == 0L) "today" else if (d == 1L) "tomorrow" else f.eta.format(dayFmt)}" + if (d > 1) " · in $d days" else ""
                            }
                        },
                        style = CpType.small, color = if (f.eta != null) c.accentText else c.quiet,
                    )
                    Quiet(listOfNotNull("${num(f.left)} pages left".takeIf { f.eta != null }, pace).joinToString(" at "), color = c.faint)
                    f.target?.let { t ->
                        val need = f.needPerDay ?: 0
                        val tight = f.perDay < need * 0.85
                        Text(
                            "By ${t.format(dayFmt)}: $need pages a day" + if (tight) ", more than lately" else ", on track",
                            style = CpType.small, color = if (tight) c.warn else c.good,
                        )
                    }
                }
                HSpace(8)
                PillButton(if (f.target == null) "Set a day" else "Change", {
                    val start = f.target ?: f.eta ?: today.plusDays(7)
                    val dlg = android.app.DatePickerDialog(context, { _, y, m, d -> vm.setFinishBy(f.book.document, LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth)
                    dlg.datePicker.minDate = System.currentTimeMillis()
                    if (f.target != null) dlg.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "No day") { _, _ -> vm.setFinishBy(f.book.document, null) }
                    dlg.show()
                })
            }
        }
    }
}

/** What you were reading on this day in earlier years, with a passage from then. */
@Composable
internal fun OnThisDayCard(list: List<StatsMore.OnThisDay>) {
    val first = list.firstOrNull() ?: return
    val c = Cp.colors
    CardHead("On this day")
    Card {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).bouncyClickable(RoundedCornerShape(8.dp), pressedScale = 0.98f, onClickLabel = "Open ${first.book.displayTitle}") { openBook(first.book.document) }, verticalAlignment = Alignment.Top) {
            BookCover(first.book.coverUrl, first.book.displayTitle, 40.dp, 60.dp)
            HSpace(12)
            Column(Modifier.weight(1f)) {
                Text("${if (first.yearsAgo == 1) "A year" else "${first.yearsAgo} years"} ago today", style = CpType.mono, color = c.accentText)
                Text("You ${first.what} ${first.book.displayTitle}", style = CpType.label, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                first.highlight?.let {
                    androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
                    Text("“$it”", style = CpType.body, fontStyle = FontStyle.Italic, color = c.textMid, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (list.size > 1) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            Quiet(list.drop(1).joinToString(" · ") { "${it.yearsAgo} years ago: ${it.book.displayTitle}" }, color = c.faint, maxLines = 2)
        }
    }
}

/** The week in reading (this week on Sunday, else last week), to look at or share; and the Sunday notification. */
@Composable
internal fun RecapCard(vm: AppViewModel, state: Snapshot, r: StatsMore.WeekRecap, open: Boolean, onOpened: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    // Opened from the Sunday notification: brought into view and marked so it isn't again.
    LaunchedEffect(open) { if (open) { kotlinx.coroutines.delay(400); runCatching { bring.bringIntoView() }; onOpened() } }
    val sunday = r.from.plusDays(6)
    val thisWeek = !LocalDate.now().isAfter(sunday)
    CardHead(if (thisWeek) "Your week" else "Last week", "${r.from.format(DateTimeFormatter.ofPattern("d MMM"))}–${sunday.format(DateTimeFormatter.ofPattern("d MMM"))}")
    Box(Modifier.padding(horizontal = 16.dp).bringIntoViewRequester(bring)) {
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    for ((n, label) in listOf(r.pages to "pages", r.days to "days read", r.minutes to "minutes", r.finished.size to "finished")) {
                        Column(Modifier.weight(1f)) {
                            Text(num(n), style = CpType.screenSmall, color = c.text)
                            Text(label, style = CpType.mono, color = c.accentText, maxLines = 1)
                        }
                    }
                }
                r.change?.let { Quiet("${if (it >= 0) "Up" else "Down"} ${kotlin.math.abs(it)}% on the week before", color = if (it >= 0) c.accentText else c.quiet) }
                r.best?.let { (d, p) -> Quiet("Best day: ${d.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))}, $p pages", color = c.faint) }
                if (r.finished.isNotEmpty()) Quiet("Finished " + r.finished.joinToString(", ") { it.displayTitle }, color = c.faint, maxLines = 2)
                r.highlight?.let { (t, b) ->
                    androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                    Text("“$t”", style = CpType.body, fontStyle = FontStyle.Italic, color = c.textMid, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    b?.let { Quiet("from ${it.displayTitle}", color = c.faint, maxLines = 1) }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                PillButton("Share this week", { RecapImage.share(context, state, r) }, outlined = false)
                androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
                var on by remember { mutableStateOf(io.github.prithirajn.readync.sync.WeeklyRecap.on(context)) }
                ThreadsSwitch("Sunday recap", "A notification with your week, Sunday evening", on) { on = it; io.github.prithirajn.readync.sync.WeeklyRecap.set(context, it) }
            }
        }
    }
}

// ---- Patterns ----

/** This month so far against last month to the same day, each with which way it went. */
@Composable
internal fun MonthCompareCard(m: StatsMore.MonthCompare) {
    if (m.rows.isEmpty() || m.rows.all { it.now == 0 && it.before == 0 }) return
    val c = Cp.colors
    CardHead("${m.thisName} so far", "against ${m.lastName}")
    Card {
        m.rows.forEachIndexed { i, r ->
            if (i > 0) androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.label, style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                Text(num(r.before) + (if (r.unit.isNotEmpty()) " ${r.unit}" else ""), style = CpType.small, color = c.faint, modifier = Modifier.width(80.dp), textAlign = TextAlign.End)
                HSpace(10)
                Text(num(r.now) + (if (r.unit.isNotEmpty()) " ${r.unit}" else ""), style = CpType.bodyStrong, color = c.text, modifier = Modifier.width(84.dp), textAlign = TextAlign.End)
                HSpace(8)
                val up = r.now > r.before; val same = r.now == r.before
                Text(if (same) "=" else if (up) "▲" else "▼", style = CpType.small, color = if (same) c.faint else if (up) c.good else c.warn, modifier = Modifier.width(16.dp), textAlign = TextAlign.Center)
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        Quiet("Last month counted to the same day as today.", color = c.faint)
    }
}

/** How fast you read: pages an hour, and the genres you read quickest and slowest. */
@Composable
internal fun SpeedCard(sp: StatsMore.Speed?) {
    sp ?: return
    val c = Cp.colors
    CardHead("Reading speed", "from ${sp.hours} hours timed", ShareCards.Kind.SPEED)
    Card {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(sp.overall.toString(), style = CpType.screenNumber.copy(fontSize = 52.sp, lineHeight = 52.sp), color = c.text)
            HSpace(8)
            Text("pages an hour", style = CpType.small, color = c.accentText, modifier = Modifier.padding(bottom = 8.dp))
        }
        if (sp.byGenre.size >= 2) {
            val max = sp.byGenre.maxOf { it.second }.coerceAtLeast(1)
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            for ((g, v) in sp.byGenre) {
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(g, style = CpType.small, color = c.text, modifier = Modifier.width(118.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.track)) {
                        Box(Modifier.fillMaxWidth(v / max.toFloat()).fillMaxHeight().background(c.accent))
                    }
                    Text(v.toString(), style = CpType.small, color = c.textMid, modifier = Modifier.width(40.dp), textAlign = TextAlign.End)
                }
            }
            val fast = sp.byGenre.first(); val slow = sp.byGenre.last()
            if (slow.second > 0 && fast.second >= slow.second * 1.2) {
                androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
                Quiet("You read ${fast.first} ${String.format(Locale.getDefault(), "%.1f", fast.second / slow.second.toDouble())}× as fast as ${slow.first}.", color = c.faint)
            }
        }
    }
}

// ---- You ----

/** Your stars against other readers' average. */
@Composable
internal fun CrowdCard(cr: StatsMore.Crowd?) {
    cr ?: return
    val c = Cp.colors
    CardHead("You and other readers", "${cr.books} books", ShareCards.Kind.CROWD)
    Card {
        val d = cr.diff
        Text(
            when {
                kotlin.math.abs(d) < 0.15 -> "Your stars match other readers' almost exactly."
                d > 0 -> "You rate ${fmt(Math.abs(d))} stars higher than other readers, on average."
                else -> "You rate ${fmt(Math.abs(d))} stars lower than other readers, on average."
            }.replace("1.0 stars", "a whole star"),
            style = CpType.body, color = c.text,
        )
        fun line(t: Triple<Book, Double, Double>) = "${t.first.displayTitle}: you ${fmt(t.second)}★, readers ${fmt(Math.round(t.third * 10) / 10.0)}★"
        if (cr.higher.isNotEmpty()) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Text("You liked more", style = CpType.mono, color = c.good)
            for (t in cr.higher) Text(line(t), style = CpType.small, color = c.textMid, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 3.dp).clickable { openBook(t.first.document) })
        }
        if (cr.lower.isNotEmpty()) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Text("You liked less", style = CpType.mono, color = c.warn)
            for (t in cr.lower) Text(line(t), style = CpType.small, color = c.textMid, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 3.dp).clickable { openBook(t.first.document) })
        }
    }
}

/** Your genre mix month by month, as stacked bars, with what's rising. */
@Composable
internal fun DriftCard(d: StatsMore.Drift?) {
    d ?: return
    val c = Cp.colors
    val inks = c.inks.map { it.ink }
    fun ink(g: String) = d.genres.indexOf(g).let { if (it < 0) c.track else inks[it % inks.size] }
    CardHead("Your taste lately", "books finished, by month", ShareCards.Kind.MOODS)
    Card {
        val max = (d.months.maxOfOrNull { it.second.values.sum() } ?: 0).coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            for ((m, counts) in d.months) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val total = counts.values.sum()
                    Column(Modifier.fillMaxWidth().height((86f * total / max).dp.coerceAtLeast(2.dp)).clip(RoundedCornerShape(3.dp))) {
                        for (g in d.genres + "Other") {
                            val n = counts[g] ?: 0
                            if (n > 0) Box(Modifier.fillMaxWidth().weight(n.toFloat()).background(ink(g)))
                        }
                        if (total == 0) Box(Modifier.fillMaxWidth().weight(1f).background(c.track))
                    }
                    Text(m, style = CpType.mono, color = c.faint)
                }
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (g in d.genres) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(ink(g)))
                HSpace(5)
                Text(g, style = CpType.small, color = c.textMid)
            }
        }
        val words = listOfNotNull(d.rising?.let { "more $it" }, d.falling?.let { "less $it" })
        if (words.isNotEmpty()) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
            Text("These three months: ${words.joinToString(", ")} than the three before.", style = CpType.small, color = c.accentText)
        }
    }
}

/** Where you tend to give up, and which genres you set aside most. */
@Composable
internal fun DnfCard(d: StatsMore.DnfPattern?) {
    d ?: return
    val c = Cp.colors
    CardHead("Books you set aside", "${d.count}", ShareCards.Kind.DNF)
    Card {
        Text("You usually stop around ${d.medianPercent}% in.", style = CpType.body, color = c.text)
        Quiet(if (d.medianPercent <= 25) "Early: you know quickly when a book isn't for you." else "Fairly late: worth giving yourself leave to stop sooner.", color = c.faint)
        if (d.genres.isNotEmpty()) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            for ((g, n, of) in d.genres) Row(Modifier.padding(vertical = 2.dp)) {
                Text(g, style = CpType.small, color = c.text, modifier = Modifier.weight(1f))
                Text("$n of $of set aside", style = CpType.small, color = c.warn)
            }
        }
    }
}

// ---- Up next ----

/** Your series: how far you are and what comes next. */
@Composable
internal fun SeriesCard(list: List<StatsMore.SeriesRun>) {
    if (list.isEmpty()) return
    val c = Cp.colors
    CardHead("Your series", "${list.size}")
    Card {
        list.forEachIndexed { i, r ->
            if (i > 0) { androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp)); RowDivider(); androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                BookCover(r.cover, r.name, 30.dp, 45.dp)
                HSpace(12)
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = CpType.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Quiet(listOfNotNull(r.read.takeIf { it > 0 }?.let { "$it read" }, r.upTo?.let { if (r.read > 0) "up to #$it" else "on #$it" }).joinToString(" · ").ifEmpty { "Just started" }, color = c.faint)
                    r.next?.let { n ->
                        val (txt, col) = when (r.nextState) {
                            "reading" -> "Reading $n" to c.accentText
                            "out" -> "Next is out: $n" to c.good
                            "coming" -> "Next: $n${r.nextAt?.let { " · " + java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(dayFmt) } ?: ""}" to c.accentText
                            "on your list" -> "Next, on your list: $n" to c.textMid
                            else -> "Next: $n (not out yet that we know of)" to c.quiet
                        }
                        Text(txt, style = CpType.small, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Your to-read pile: how big, how old, how long, and three you could finish this week. */
@Composable
internal fun PileCard(p: StatsMore.Pile?) {
    p ?: return
    val c = Cp.colors
    CardHead("Your to-read pile", "${p.count} books")
    Card {
        Text(
            num(p.pages) + " pages" + (p.daysToClear?.let { d -> " · about " + if (d >= 365) "${String.format(Locale.getDefault(), "%.1f", d / 365.0)} years" else if (d >= 60) "${d / 30} months" else "$d days" } ?: "") + " at your pace",
            style = CpType.body, color = c.text,
        )
        p.oldest?.takeIf { p.oldestDays >= 30 }?.let { b ->
            Quiet("Waiting longest: ${b.displayTitle}, ${if (p.oldestDays >= 365) "${p.oldestDays / 365} year${if (p.oldestDays >= 730) "s" else ""}" else "${p.oldestDays / 30} months"}", color = c.faint, maxLines = 2)
        }
        if (p.quick.isNotEmpty()) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
            Text("Short ones, a week or less", style = CpType.mono, color = c.accentText)
            androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (b in p.quick) Column(Modifier.width(76.dp).clip(RoundedCornerShape(6.dp)).bouncyClickable(RoundedCornerShape(6.dp), pressedScale = 0.95f, onClickLabel = "Open ${b.displayTitle}") { openBook(b.document) }) {
                    BookCover(b.coverUrl, b.displayTitle, 76.dp, 112.dp)
                    Text(b.displayTitle, style = CpType.small, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${b.pageCount} pages", style = CpType.mono, color = c.faint)
                }
            }
        }
    }
}

// ---- Your year ----

/** The goal, put as pages a day: what's left, and where your pace takes you. */
@Composable
internal fun GoalPaceCard(g: StatsMore.GoalPace?) {
    g ?: return
    val c = Cp.colors
    Card {
        val text = when {
            g.toGo == 0 -> "Goal reached. At this pace you'd end the year on ${g.projected} books."
            g.ahead > 0 -> "${g.ahead} ahead of pace. ${g.toGo} to go in ${g.daysLeft} days: ${g.pagesPerDayNeeded} pages a day keeps you there."
            g.ahead < 0 -> "${-g.ahead} behind. About ${g.pagesPerDayNeeded} pages a day for the ${g.daysLeft} days left gets you to ${g.goal}."
            else -> "Right on pace. ${g.pagesPerDayNeeded} pages a day keeps you there."
        }
        Text(text, style = CpType.body, color = if (g.ahead < 0 && g.toGo > 0) c.warn else c.text)
        // Far past what you usually read: said plainly, with what you could finish instead.
        if (g.toGo > 0 && g.usualPerDay > 0 && g.pagesPerDayNeeded > g.usualPerDay * 3) {
            val reachable = g.done + Math.round(g.usualPerDay * g.daysLeft / g.avgPages.toDouble()).toInt()
            Text("That's far more than your usual ${g.usualPerDay} pages a day; at that you'd reach about $reachable. A goal of $reachable would be one to aim for.", style = CpType.small, color = c.textMid)
        }
        Quiet("At your pace so far: ${g.projected} books by New Year · your books average ${num(g.avgPages)} pages", color = c.faint)
    }
}

/** This year's pages made physical: how tall the stack, and a famous long book read over. */
@Composable
internal fun FunScaleCard(f: StatsMore.FunScale?) {
    f ?: return
    val c = Cp.colors
    CardHead("Your year, in stacks", share = ShareCards.Kind.TOWER)
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The stack, drawn: one band of ink per thousand pages (at most a dozen).
            val bands = (f.pages / 1000).coerceIn(1, 12)
            Column(Modifier.width(54.dp), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                for (i in 0 until bands) Box(Modifier.width((44 - (i % 3) * 4).dp).height(6.dp).clip(RoundedCornerShape(1.dp)).background(c.inks[i % c.inks.size].ink))
            }
            HSpace(14)
            Column(Modifier.weight(1f)) {
                val h = if (f.stackCm >= 100) String.format(Locale.getDefault(), "%.1f m", f.stackCm / 100) else "${Math.round(f.stackCm)} cm"
                Text("${num(f.pages)} pages, stacked: $h, about as tall as ${f.likeA}.", style = CpType.body, color = c.text)
                Quiet("That's The Lord of the Rings ${String.format(Locale.getDefault(), "%.1f", f.lotr)} times over" + if (f.hours > 0) " · ${num(f.hours)} hours reading" else "", color = c.faint)
            }
        }
    }
}

/**
 * Stamps for milestones, inked into a grid: earned ones in colour with their day, the rest pale
 * with how far along. A new one is stamped in with a thump, once.
 */
@Composable
internal fun StampsCard(vm: AppViewModel, state: Snapshot, stamps: List<StatsMore.Milestone>) {
    if (stamps.isEmpty()) return
    val c = Cp.colors
    val view = LocalView.current
    val seenRaw = state.extras["stamps.seen"]
    val seen = remember(seenRaw) { seenRaw?.split(',')?.filter { it.isNotBlank() }?.toSet() }
    val earned = stamps.filter { it.at != null }
    // The first time, everything already earned counts as seen: no flood of thumps.
    LaunchedEffect(seen == null, earned.size) { if (seen == null) vm.markStampsSeen(earned.map { it.id }) }
    val fresh = if (seen == null) emptySet() else earned.map { it.id }.filter { it !in seen }.toSet()
    val visible = LocalTabVisible.current
    LaunchedEffect(fresh, visible) {
        if (fresh.isNotEmpty() && visible) {
            kotlinx.coroutines.delay(600)
            Haptics.confirm(view)
            kotlinx.coroutines.delay(2600)
            vm.markStampsSeen(fresh)
        }
    }
    CardHead("Stamps", "${earned.size} of ${stamps.size}")
    Card {
        if (fresh.isNotEmpty()) {
            Text("New: " + earned.filter { it.id in fresh }.joinToString(", ") { it.title }, style = CpType.bodyStrong, color = c.accentText)
            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
        }
        // Earned first (newest first), then the three nearest to come; the rest folded away.
        var all by remember { mutableStateOf(false) }
        val coming = stamps.filter { it.at == null }.sortedByDescending { it.progress }
        val order = earned.sortedByDescending { it.at } + if (all) coming else coming.take(3)
        val rows = order.chunked(3)
        for ((ri, row) in rows.withIndex()) {
            if (ri > 0) androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((ci, m) in row.withIndex()) StampMark(m, c.inks[(ri * 3 + ci) % c.inks.size].ink, m.id in fresh && visible, Modifier.weight(1f))
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
        if (coming.size > 3) {
            androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
            PillButton(if (all) "Fewer" else "All ${stamps.size} stamps", { all = !all })
        }
    }
}

@Composable
private fun StampMark(m: StatsMore.Milestone, ink: Color, thump: Boolean, modifier: Modifier) {
    val c = Cp.colors
    val got = m.at != null
    val scale = remember { Animatable(if (thump) 2.2f else 1f) }
    val alpha = remember { Animatable(if (thump) 0f else 1f) }
    LaunchedEffect(thump) {
        if (thump) {
            kotlinx.coroutines.delay(600)
            kotlinx.coroutines.coroutineScope {
                launch { alpha.animateTo(1f, androidx.compose.animation.core.tween(120)) }
                scale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 520f))
            }
        }
    }
    // Each stamp sits a little crooked, as stamped by hand.
    val tilt = remember(m.id) { ((m.id.hashCode() % 9) - 4).toFloat() }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(78.dp).graphicsLayer { scaleX = scale.value; scaleY = scale.value; this.alpha = alpha.value; rotationZ = if (got) tilt else 0f }
                .border(2.5.dp, if (got) ink else c.divider, CircleShape).padding(5.dp)
                .border(1.dp, if (got) ink.copy(alpha = 0.7f) else c.divider.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (got) {
                Text(m.title, style = CpType.chip, color = ink, textAlign = TextAlign.Center, maxLines = 3, modifier = Modifier.padding(horizontal = 8.dp))
            } else {
                // Not yet: how far along, as an arc.
                val p by animateFloatAsState(m.progress, label = "stampP")
                Canvas(Modifier.size(64.dp)) {
                    drawArc(ink.copy(alpha = 0.55f), -90f, 360f * p, false, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                Text("${Math.round(m.progress * 100)}%", style = CpType.small, color = c.faint)
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
        Text(if (got) m.at!!.format(DateTimeFormatter.ofPattern("d MMM yyyy")) else m.title, style = CpType.mono, color = if (got) c.textMid else c.faint, textAlign = TextAlign.Center, maxLines = 2)
    }
}
