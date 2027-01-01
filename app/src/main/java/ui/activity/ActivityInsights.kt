package io.github.prithirajn.readync.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Insights
import io.github.prithirajn.readync.sync.Shelves
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private fun openBook(document: String) { AppActions.pending.value = AppAction.OpenBook(document) }

/** The views at the top of Stats (24 Dec), named Pulse · Patterns · Pages: what you open daily, how you read, the big picture. */
internal object StatsView {
    const val KEY = "stats.view"
    const val NOW = "now"
    const val PATTERNS = "patterns"
    const val YEAR = "year"
    fun of(state: Snapshot) = state.extras[KEY]?.takeIf { it == PATTERNS || it == YEAR } ?: NOW
}

/** The reading half of the Stats page, as list items, for one of its three views ([StatsView]). */
internal fun LazyListScope.activityInsights(vm: AppViewModel, state: Snapshot, data: ActivityData?, recapOpen: Boolean, onRecapOpened: () -> Unit, views: ReadingViewsData? = null, view: String = StatsView.NOW, onReviewClosed: () -> Unit) {
    // Worked out in the background (a moment, the first time only): until then just the header.
    if (data == null) return
    val m = data.more
    val hi = io.github.prithirajn.readync.ui.theme.Look.hi
    when (view) {
        StatsView.NOW -> {
            // This week (today's hours just under it), the year's goal in a line, what's next, the last days, last week.
            item(key = "today", contentType = "today") { DebugTimed("today") { Box(Modifier.riseIn(0)) { if (hi) HiTodayCard(data) else TodayPanel(data) } } }
            if (views != null && views.today.isNotEmpty()) item(key = "today-hours", contentType = "today-hours") { TodayHoursCard(views) }
            if (data.year.goal > 0 || data.year.count > 0) item(key = "goal-strip", contentType = "goal-strip") { GoalStrip(data.year) { vm.setExtra(StatsView.KEY, StatsView.YEAR) } }
            if (m.forecasts.isNotEmpty() || m.series.isNotEmpty() || m.pile != null) {
                item(key = "s-next", contentType = "section") { StatsSection("Next up", "When your books will be done, and what comes after them") }
                if (m.forecasts.isNotEmpty()) item(key = "forecasts", contentType = "forecasts") { ForecastsCard(vm, m.forecasts) }
                if (m.series.isNotEmpty()) item(key = "series", contentType = "series") { SeriesCard(m.series) }
                m.pile?.let { item(key = "pile", contentType = "pile") { PileCard(it) } }
            }
            if (views != null && views.timeline.isNotEmpty()) item(key = "timeline", contentType = "timeline") { TimelineCard(views) }
            item(key = "recap", contentType = "recap") { RecapCard(vm, state, m.recap, recapOpen, onRecapOpened) }
            if (m.onThisDay.isNotEmpty()) item(key = "onthisday", contentType = "onthisday") { OnThisDayCard(m.onThisDay) }
        }
        StatsView.PATTERNS -> {
            // How and when you read, then your taste.
            item(key = "months", contentType = "months") { MonthCompareCard(m.months) }
            data.rhythm?.let { r -> item(key = "rhythm", contentType = "rhythm") { DebugTimed("rhythm") { RhythmCard(r) } } }
            io.github.prithirajn.readync.sync.ReadingSessions.fromJson(state.extras[io.github.prithirajn.readync.sync.ReadingSessions.KEY])?.takeIf { it.count > 0 }?.let { w ->
                item(key = "when", contentType = "when") { DebugTimed("when") { WhenCard(state, w) } }
            }
            // Reading days: the grid of weeks or the month's calendar, one card with a switch.
            item(key = "days", contentType = "days") { ReadingDaysCard(vm, state, data, views) }
            m.speed?.let { item(key = "speed", contentType = "speed") { SpeedCard(it) } }
            val arcsHere = io.github.prithirajn.readync.source.Arcs.all(state).isNotEmpty()
            if (m.drift != null || m.crowd != null || m.dnf != null || views?.ratings != null || arcsHere || (state.rubric.isNotEmpty() && data.gut.size >= 2)) {
                item(key = "s-you", contentType = "section") { StatsSection("Your taste", "What you read, your stars against others', where you stop") }
                m.drift?.let { item(key = "drift", contentType = "drift") { DriftCard(it) } }
                if (views?.ratings != null) item(key = "ratings", contentType = "ratings") { RatingsCard(views) }
                m.crowd?.let { item(key = "crowd", contentType = "crowd") { CrowdCard(it) } }
                if (state.rubric.isNotEmpty() && data.gut.size >= 2) item(key = "gut-rubric", contentType = "gut-rubric") { DebugTimed("gut") { GutVsRubricCard(data.gut) } }
                m.dnf?.let { item(key = "dnf", contentType = "dnf") { DnfCard(it) } }
                if (arcsHere) item(key = "arcs", contentType = "arcs") { ArcStatsCard(state) }
            }
        }
        else -> {
            // The goal and what it needs, your pages made physical, stamps, and what to make of the year.
            item(key = "year", contentType = "year") { DebugTimed("year") { YearCard(vm, state, data.year) } }
            m.pace?.let { item(key = "pace", contentType = "pace") { Box(Modifier.padding(top = 10.dp)) { GoalPaceCard(it) } } }
            m.scale?.let { item(key = "scale", contentType = "scale") { FunScaleCard(it) } }
            item(key = "stamps", contentType = "stamps") { StampsCard(vm, state, m.stamps) }
            item(key = "tools", contentType = "tools") { DebugTimed("tools") { androidx.compose.foundation.layout.Column { ReadingToolsRow(vm, state, data.reviewLeft, onReviewClosed) } } }
        }
    }
}

/** How many books these numbers leave out, and which; each can be counted again from here. */
@Composable
internal fun LeftOutLine(vm: AppViewModel, state: Snapshot) {
    val left = remember(state.books) { io.github.prithirajn.readync.sync.Counted.left(state) }
    var open by remember { mutableStateOf(false) }
    if (left.isNotEmpty()) Quiet(
        "${left.size} book${if (left.size == 1) "" else "s"} left out of these numbers  ›",
        Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp).clickable(onClickLabel = "See which") { open = true }.padding(vertical = 8.dp),
        color = Cp.colors.faint,
    )
    if (open) PlainSheet("Left out of your stats", { open = false }) {
        Quiet("These stay in your library and keep syncing. To leave out another, open it and choose Leave out of stats in its ⋯ menu.")
        VSpace(12)
        if (left.isEmpty()) Quiet("Every book is counted.") else CpCard {
            Column {
                left.forEachIndexed { i, b ->
                    if (i > 0) RowDivider()
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.displayTitle, style = CpType.body, color = Cp.colors.text, maxLines = 2)
                            b.author?.let { Quiet(it, color = Cp.colors.faint, maxLines = 1) }
                        }
                        HSpace(8)
                        PillButton("Count it", { vm.setUncounted(b.document, false) })
                    }
                }
            }
        }
        VSpace(12)
    }
}

/** The three views' switch, under the Stats title. */
@Composable
internal fun StatsViewSwitch(vm: AppViewModel, state: Snapshot) {
    Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp)) {
        Segmented(
            listOf(StatsView.NOW, StatsView.PATTERNS, StatsView.YEAR), StatsView.of(state),
            { when (it) { StatsView.PATTERNS -> "Patterns"; StatsView.YEAR -> "Pages"; else -> "Pulse" } },
            { vm.setExtra(StatsView.KEY, it.takeIf { v -> v != StatsView.NOW }) }, Modifier.fillMaxWidth(),
        )
    }
}

/** The year's goal in one line on Now ("7 of 52 · 44 behind ›"); tap for the Year view. */
@Composable
private fun GoalStrip(y: Insights.Year, onOpen: () -> Unit) {
    val c = Cp.colors
    val ahead = y.ahead
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp).clip(CpShapes.control)
            .bouncyClickable(CpShapes.control, pressedScale = 0.98f, onClickLabel = "Pages: your year") { onOpen() }
            .background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${y.year}", style = CpType.small, color = c.quiet)
        HSpace(10)
        Text(if (y.goal > 0) "${y.count} of ${y.goal} books" else "${y.count} book${if (y.count == 1) "" else "s"} read", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
        ahead?.let { a -> Text(when { a > 0 -> "$a ahead"; a < 0 -> "${-a} behind"; else -> "on pace" }, style = CpType.small, color = if (a < 0) c.warn else c.accentText) }
        HSpace(4)
        LucideIcon(R.drawable.lucide_chevron_right, Modifier.size(14.dp), c.quiet)
    }
}

/** Reading days as one card: the grid of weeks (with its months) or a month's calendar, switched at the top. */
@Composable
private fun ReadingDaysCard(vm: AppViewModel, state: Snapshot, data: ActivityData, views: ReadingViewsData?) {
    val month = state.extras["stats.days"] == "month" && views != null && views.timeline.isNotEmpty()
    androidx.compose.foundation.layout.Column {
        if (views != null && views.timeline.isNotEmpty()) Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp)) {
            Segmented(listOf("grid", "month"), if (month) "month" else "grid", { if (it == "month") "Month" else "Weeks" },
                { vm.setExtra("stats.days", it.takeIf { v -> v == "month" }) }, Modifier.fillMaxWidth())
        }
        if (month) MonthCalendarCard(views!!) else DebugTimed("heat") { HeatmapCard(state, data) }
    }
}

// ---- What needs you ----

@Composable
internal fun NeedsCard(state: Snapshot, needs: List<Insights.Need>, quietWhenEmpty: Boolean = false) {
    val c = Cp.colors
    if (needs.isEmpty()) {
        if (quietWhenEmpty) return
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth()
                .clip(CpShapes.card).background(c.accentTint).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LucideIcon(R.drawable.lucide_circle_check, Modifier.size(16.dp), c.accentText)
            HSpace(10)
            Text("All caught up: nothing needs you.", style = CpType.small, color = c.accentText)
        }
        return
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Text("Needs you", style = CpType.bodyStrong, color = c.text)
        VSpace(8)
        CpCard {
            needs.forEachIndexed { i, n ->
                if (i > 0) RowDivider()
                val (icon, title, detail, warn) = when (n) {
                    is Insights.Need.SignIn -> Quad(R.drawable.lucide_lock, "Sign in to ${Trackers.byId(n.service)?.name ?: n.service} again", "Nothing reaches it until you do", true)
                    is Insights.Need.Source -> Quad(R.drawable.lucide_triangle_alert, "${n.name} isn't answering", n.detail, true)
                    is Insights.Need.Matches -> Quad(
                        R.drawable.lucide_search,
                        // Which trackers want it, so you know where to look.
                        state.links.values.filter { it.document in n.documents && (it.externalId == null || !it.confirmed) && it.source != io.github.prithirajn.readync.data.LinkSource.NONE && !io.github.prithirajn.readync.data.ownedByTracker(state.books[it.document], it.service) }
                            .mapNotNull { Trackers.byId(it.service)?.name }.distinct().sorted().let { names ->
                                "${n.documents.size} book${if (n.documents.size == 1) "" else "s"} need${if (n.documents.size == 1) "s" else ""} a match on " +
                                    (if (names.size <= 2) names.joinToString(" and ") else names.dropLast(1).joinToString(", ") + " and " + names.last()).ifEmpty { "a tracker" }
                            },
                        io.github.prithirajn.readync.sync.Health.titles(state, n.documents),
                        false,
                    )
                    is Insights.Need.Positions -> Quad(
                        R.drawable.lucide_scale,
                        n.documents.mapNotNull { state.progressAsks[it]?.source }.distinct().let { srcs ->
                            if (srcs.size == 1) io.github.prithirajn.readync.sync.Primary.name(srcs[0]) + " has a different position" else "Different positions from your sources"
                        },
                        "For ${n.documents.size} book${if (n.documents.size == 1) "" else "s"}: pick which to keep",
                        false,
                    )
                    is Insights.Need.Arcs -> Quad(
                        R.drawable.lucide_bookmark,
                        if (n.documents.size == 1) "An ARC is due soon" else "${n.documents.size} ARCs due soon",
                        n.documents.take(2).mapNotNull { d ->
                            val b = state.books[d] ?: return@mapNotNull null
                            val w = io.github.prithirajn.readync.source.Arcs.info(state, d)?.let { io.github.prithirajn.readync.source.Arcs.when_(it) }
                            b.displayTitle + (w?.let { " ($it)" } ?: "")
                        }.joinToString(", ") + if (n.documents.size > 2) " and more" else "",
                        true,
                    )
                    is Insights.Need.Rate -> Quad(
                        R.drawable.lucide_star,
                        "Rate what you finished",
                        n.documents.take(2).mapNotNull { state.books[it]?.displayTitle }.joinToString(", ") + if (n.documents.size > 2) " and more" else "",
                        false,
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .bouncyClickable(RectangleShape, pressedScale = 0.99f, role = Role.Button, onClickLabel = title) {
                            when (n) {
                                is Insights.Need.SignIn -> AppActions.pending.value = AppAction.Services
                                // Straight to that source's own page in Sync, where Sign in is.
                                is Insights.Need.Source -> AppActions.pending.value = n.page?.let { AppAction.ServicePage(it) } ?: AppAction.Services
                                // All of them in one sheet, to tick through (one book: its own page).
                                is Insights.Need.Matches -> if (n.documents.size == 1) openBook(n.documents.first()) else io.github.prithirajn.readync.ui.MatchReview.open.value = true
                                is Insights.Need.Positions -> openBook(n.documents.first())
                                is Insights.Need.Rate -> AppActions.pending.value = AppAction.Rate(n.documents.first())
                                is Insights.Need.Arcs -> openBook(n.documents.first())
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CpShapes.control).background(if (warn) c.warn.copy(alpha = 0.16f) else c.accentTint),
                        contentAlignment = Alignment.Center,
                    ) { LucideIcon(icon, Modifier.size(16.dp), if (warn) c.warn else c.accentText) }
                    HSpace(12)
                    Column(Modifier.weight(1f)) {
                        Text(title, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (detail.isNotBlank()) Quiet(detail, maxLines = 1)
                    }
                    LucideIcon(R.drawable.lucide_chevron_right, Modifier.size(16.dp), c.faint)
                }
            }
        }
    }
}

private data class Quad(val icon: Int, val title: String, val detail: String, val warn: Boolean)

// ---- The year ----

@Composable
private fun YearCard(vm: AppViewModel, state: Snapshot, y: Insights.Year) {
    val c = Cp.colors
    if (y.finished.isEmpty() && y.goal == 0 && state.books.isEmpty()) return
    var editing by remember { mutableStateOf(false) }
    val tick = rememberTick()
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${y.year} so far", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
            if (y.goal > 0) ShareLink(ShareCards.Kind.GOAL)
        }
        VSpace(8)
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GoalRing(y.count, y.goal)
                    HSpace(16)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (y.goal > 0) "${y.count} of ${y.goal} books" else "${y.count} book${if (y.count == 1) "" else "s"}" + if (y.setAside.isEmpty()) " finished" else "",
                            style = CpType.section, color = c.text,
                        )
                        if (y.setAside.isNotEmpty()) Quiet("${y.finished.size} finished, ${y.setAside.size} set aside")
                        if (y.pages > 0) Quiet(String.format(Locale.getDefault(), "%,d print pages", y.pages))
                        y.ahead?.let { a ->
                            Text(
                                when {
                                    y.count >= y.goal -> "Goal reached 🎉"
                                    a > 0 -> "$a ahead of pace"
                                    a < 0 -> "${-a} behind pace"
                                    else -> "Right on pace"
                                },
                                style = CpType.small,
                                color = if (a >= 0 || y.count >= y.goal) c.accentText else c.warn,
                            )
                        }
                        VSpace(6)
                        Text(
                            if (y.goal > 0) (if (editing) "Done" else "Change goal") else "Set a yearly goal",
                            style = CpType.small,
                            color = c.accentText,
                            modifier = Modifier
                                .clip(CpShapes.pill)
                                .bouncyClickable(CpShapes.pill, pressedScale = 0.94f, role = Role.Button) {
                                    if (y.goal == 0 && !editing) vm.updateSettings { it.copy(yearGoal = maxOf(12, y.count + 6)) }
                                    editing = !editing
                                }
                                .padding(vertical = 4.dp),
                        )
                    }
                }
                if (editing) {
                    VSpace(10)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Books this year", style = CpType.body, color = c.text, modifier = Modifier.weight(1f))
                        PillButton("−", { vm.updateSettings { it.copy(yearGoal = (it.yearGoal - 1).coerceAtLeast(0)) }; tick() })
                        Text(
                            if (y.goal == 0) "Off" else y.goal.toString(),
                            style = CpType.bodyStrong, color = c.text,
                            modifier = Modifier.width(48.dp).padding(horizontal = 8.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        PillButton("+", { vm.updateSettings { it.copy(yearGoal = (it.yearGoal + 1).coerceAtMost(999)) }; tick() })
                    }
                }
                if (y.finished.isNotEmpty()) {
                    VSpace(14)
                    // The year's covers as one drawn strip: one thing to make and lay out as the card
                    // scrolls in, however many books (a row of cover views each was the stutter here).
                    CoverStrip(y.finished) { openBook(it.document) }
                }
            }
        }
    }
}

/**
 * Covers in a row that scrolls sideways, drawn in one go (no view per cover): those already on
 * the phone at once, the rest as they arrive. Tap one to open its book.
 */
@Composable
private fun CoverStrip(books: List<io.github.prithirajn.readync.data.Book>, onOpen: (io.github.prithirajn.readync.data.Book) -> Unit) {
    val c = Cp.colors
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val density = androidx.compose.ui.platform.LocalDensity.current
    val w = 44.dp; val h = 66.dp; val gap = 8.dp
    val hPx = with(density) { h.roundToPx() }
    val urls = remember(books) { books.map { it.coverUrl } }
    val covers by androidx.compose.runtime.produceState(
        urls.map { u -> u?.let { CoverCache.cached(it, hPx)?.asImageBitmap() } }, urls, hPx,
    ) {
        if (value.indices.none { value[it] == null && urls[it] != null }) return@produceState
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            urls.mapIndexed { i, u -> value[i] ?: u?.let { runCatching { CoverCache.load(context, it, hPx) }.getOrNull()?.asImageBitmap() } }
        }
        value = loaded
    }
    val spoken = remember(books) { "Finished: " + books.joinToString(", ") { it.displayTitle } }
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Canvas(
            Modifier
                .width((w + gap) * books.size - gap)
                .height(h)
                .semantics { contentDescription = spoken }
                .pointerInput(books) {
                    detectTapGestures { p ->
                        val cell = (w + gap).toPx()
                        val i = (p.x / cell).toInt()
                        if (i in books.indices && p.x - i * cell <= w.toPx()) onOpen(books[i])
                    }
                },
        ) {
            val cw = w.toPx(); val ch = h.toPx(); val step = (w + gap).toPx()
            val r = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
            for (i in books.indices) {
                val x = i * step
                val img = covers.getOrNull(i)
                val shape = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(x, 0f, x + cw, ch, r))
                }
                clipPath(shape) {
                    drawRect(c.cover, Offset(x, 0f), Size(cw, ch))
                    if (img != null) {
                        // Cropped to fill, like the covers elsewhere.
                        val scale = maxOf(cw / img.width, ch / img.height)
                        val sw = (cw / scale).toInt().coerceAtMost(img.width)
                        val sh = (ch / scale).toInt().coerceAtMost(img.height)
                        drawImage(
                            img,
                            srcOffset = androidx.compose.ui.unit.IntOffset((img.width - sw) / 2, (img.height - sh) / 2),
                            srcSize = androidx.compose.ui.unit.IntSize(sw, sh),
                            dstOffset = androidx.compose.ui.unit.IntOffset(x.toInt(), 0),
                            dstSize = androidx.compose.ui.unit.IntSize(cw.toInt(), ch.toInt()),
                        )
                    }
                }
                drawRoundRect(c.hairline, Offset(x, 0f), Size(cw, ch), r, style = Stroke(1.dp.toPx()))
            }
        }
    }
}

/** A ring that fills toward the goal; without one, just the count in a circle. */
@Composable
private fun GoalRing(done: Int, goal: Int) {
    val c = Cp.colors
    val frac = if (goal > 0) (done.toFloat() / goal).coerceIn(0f, 1f) else 0f
    val anim by animateFloatAsState(frac, Motion.bouncy(), label = "ring")
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(72.dp)) {
            val stroke = 8.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(c.divider, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            if (goal > 0) drawArc(c.accent, -90f, 360f * anim, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text(if (goal > 0) "${Math.round(frac * 100)}%" else done.toString(), style = CpType.bodyStrong, color = c.text)
    }
}



/** You as a reviewer (22 Dec): each ARC site's feedback ratio, and your ARCs: finished, reviewed, due, late. */
@Composable
internal fun ArcStatsCard(state: Snapshot) {
    val c = Cp.colors
    val A = io.github.prithirajn.readync.source.Arcs
    val all = A.all(state)
    val today = A.today()
    val year = java.time.LocalDate.now().year
    val finished = all.keys.count { d -> state.books[d]?.let { b -> b.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED && (b.finishedAt?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).year } == year) } == true }
    val sent = all.values.count { it.feedback }
    val late = all.values.count { !it.feedback && (it.deadline ?: Long.MAX_VALUE) < today }
    val waiting = A.waitingFeedback(state).size
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        CpCard {
            Column(Modifier.padding(16.dp)) {
                Text("Your review copies", style = CpType.bodyStrong, color = c.text)
                VSpace(4)
                Quiet("${all.size} ARC${if (all.size == 1) "" else "s"} · feedback sent on $sent · $finished finished this year")
                if (waiting > 0 || late > 0) {
                    VSpace(4)
                    Quiet(listOfNotNull(
                        if (waiting > 0) "$waiting finished, feedback not sent" else null,
                        if (late > 0) "$late past their date" else null,
                    ).joinToString(" · "), color = c.errorText)
                }
                for (site in A.linked(state)) {
                    val r = A.ratio(state, site) ?: continue
                    val pct = r.first ?: if (r.second != null && r.third != null && r.second!! > 0) Math.round(r.third!! * 100f / r.second!!) else null
                    pct ?: continue
                    VSpace(12)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(site.title, style = CpType.label, color = c.text, modifier = Modifier.weight(1f))
                        Text("$pct%" + (r.second?.let { a -> " of $a approved" } ?: ""), style = CpType.label, color = if (pct >= 80) c.good else c.textMid)
                    }
                    VSpace(6)
                    SegmentBar(pct / 100f, height = 6.dp, on = if (pct >= 80) c.good else c.accent)
                }
            }
        }
    }
}
