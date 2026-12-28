package io.github.prithirajn.readync.ui

import androidx.compose.foundation.border
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.remember
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import java.time.format.TextStyle
import java.util.Locale

/*
 * The Highlighter look's own layouts for the tabs other than the Library (21 Dec: "it looks quite
 * similar to Riso structure wise"). Riso keeps its pills, posters and mastheads; Highlighter reads
 * like a notebook: underlined tabs, small tiles side by side, a week drawn as marker strokes.
 */

/**
 * A highlighter stroke behind a line of text: a band of [color] over its lower part, a little
 * wider than the words, the way a real marker crosses them. Highlighter's mark for what matters.
 * Only the stroke moves; the words are there from the start.
 */
internal fun Modifier.hiMarker(color: Color, key: Any? = null): Modifier = if (color.alpha == 0f) this else markerSweep(key) { pass ->
    drawMarkerBand(color, top = size.height * 0.38f, height = size.height * 0.56f, pass = pass)
}

/**
 * One stroke of the marker, chosen afresh each time it's drawn, so no two pages, and no two visits,
 * draw quite alike (22 Dec: "make the highlighting animation a bit dynamic, not the same on every
 * page, not the same every time"): when it starts, how fast, how it moves (smooth, a quick flick
 * that glides out, a push a touch past the end and back), a
 * slight tilt, a wavering edge, a chisel-cut front, how far past the words it runs.
 */
internal class MarkerPass(rnd: kotlin.random.Random = kotlin.random.Random.Default) {
    val delayMs = 40L + rnd.nextLong(0, 230)
    val durationMs = 380 + rnd.nextInt(0, 440)
    // No pause halfway (22 Dec: "it seems the phone is stuttering").
    private val style = listOf(0, 1, 3)[rnd.nextInt(0, 3)]
    val tiltDeg = rnd.nextFloat() * 3.2f - 1.6f
    val waveDp = 0.4f + rnd.nextFloat() * 1.4f
    val waveCycles = 1.2f + rnd.nextFloat() * 2.4f
    val wavePhase = rnd.nextFloat() * 6.283f
    val thick = 0.9f + rnd.nextFloat() * 0.18f
    val liftDp = rnd.nextFloat() * 3f - 1.5f
    val leadDp = rnd.nextFloat() * 5f - 1f
    val tailDp = 1f + rnd.nextFloat() * 7f
    val nibDp = 1.5f + rnd.nextFloat() * 5f

    /** Where the stroke is for a time 0..1 through it. */
    fun at(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return when (style) {
            0 -> androidx.compose.animation.core.FastOutSlowInEasing.transform(u)
            1 -> androidx.compose.animation.core.LinearOutSlowInEasing.transform(u)
            // A push a touch past the end, then settles back.
            else -> if (u < 0.8f) 1.035f * androidx.compose.animation.core.FastOutSlowInEasing.transform(u / 0.8f) else 1.035f - 0.035f * ((u - 0.8f) / 0.2f)
        }
    }

    /** Set by the animation: how far along the stroke is (0..~1.03). */
    var t by androidx.compose.runtime.mutableFloatStateOf(0f)
}

/** A marker band from just before the words to just past them, [pass] along, uneven like ink. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMarkerBand(color: Color, top: Float, height: Float, pass: MarkerPass, radius: Float = 3.dp.toPx()) {
    val t = pass.t
    if (t <= 0f) return
    val start = -pass.leadDp.dp.toPx() - 4.dp.toPx()
    val full = size.width - start + pass.tailDp.dp.toPx()
    val end = start + full * t
    val h = height * pass.thick
    val y0 = top + pass.liftDp.dp.toPx() + (height - h) / 2f
    val wave = pass.waveDp.dp.toPx()
    val nib = pass.nibDp.dp.toPx().coerceAtMost((end - start).coerceAtLeast(0f))
    fun waver(x: Float, phase: Float) = wave * kotlin.math.sin(phase + pass.wavePhase + x / full.coerceAtLeast(1f) * pass.waveCycles * 6.283f)
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(start + radius, y0 + waver(start, 0f))
        val steps = 14
        for (i in 1..steps) { val x = start + (end - nib - start) * i / steps; lineTo(x, y0 + waver(x, 0f)) }
        // The chisel front: the top runs ahead of the bottom.
        lineTo(end, y0 + waver(end, 0f) + h * 0.15f)
        lineTo(end - nib, y0 + h + waver(end, 1.7f))
        for (i in steps downTo 1) { val x = start + (end - nib - start) * i / steps; lineTo(x, y0 + h + waver(x, 1.7f)) }
        lineTo(start + radius, y0 + h + waver(start, 1.7f))
        quadraticTo(start, y0 + h / 2f, start + radius, y0 + waver(start, 0f))
        close()
    }
    rotate(pass.tiltDeg, pivot = androidx.compose.ui.geometry.Offset(size.width / 2f, y0 + h / 2f)) { drawPath(path, color) }
}

/**
 * Draws [draw] each time its tab comes into view (and when it first appears), with a fresh
 * [MarkerPass]: the stroke is drawn as you arrive, never the same twice.
 */
internal fun Modifier.markerSweep(key: Any? = null, draw: androidx.compose.ui.graphics.drawscope.DrawScope.(MarkerPass) -> Unit): Modifier = composed {
    val pass by rememberMarkerPass(key, maxDelayMs = Long.MAX_VALUE)
    drawBehind { draw(pass) }
}

/**
 * When the marker is drawn (22 Dec: "the highlight style is reloading" on every Discover section):
 * on arriving at a page, that is when its tab comes into view, at app start, or when a page calls
 * [MarkerClock.arrive] (a book's page); and when [key] changes (Sync's own tabs). A mark that's only
 * built again inside the same visit (another Discover section, a list row scrolled back into view)
 * is there already, not drawn again.
 */
@Composable
private fun rememberMarkerPass(key: Any?, maxDelayMs: Long, share: String? = null): androidx.compose.runtime.State<MarkerPass> {
    val visible = LocalTabVisible.current
    val fresh = remember { MarkerClock.fresh() }
    // A title built again in the same visit keeps the stroke it was drawn with (22 Dec: Discover's
    // title looked different on each section), instead of a new random one shown already drawn.
    val pass = remember { androidx.compose.runtime.mutableStateOf(share?.takeIf { !fresh }?.let { MarkerClock.kept[it] } ?: MarkerPass().also { if (!fresh) it.t = 1f }) }
    val runs = remember { intArrayOf(0) }
    androidx.compose.runtime.LaunchedEffect(visible, key) {
        val first = runs[0]++ == 0
        if (!visible) return@LaunchedEffect
        if (first && !fresh) return@LaunchedEffect
        if (!first) MarkerClock.arrive()
        val next = MarkerPass()
        pass.value = next
        share?.let { MarkerClock.kept[it] = next }
        kotlinx.coroutines.delay(next.delayMs.coerceAtMost(maxDelayMs))
        val a = androidx.compose.animation.core.Animatable(0f)
        a.animateTo(1f, androidx.compose.animation.core.tween(next.durationMs, easing = androidx.compose.animation.core.LinearEasing)) { next.t = next.at(value) }
        next.t = 1f
    }
    return pass
}

/** The last time you arrived at a page; marks made within a moment of it are drawn, later ones are there already. */
internal object MarkerClock {
    @Volatile private var at = android.os.SystemClock.elapsedRealtime()
    fun arrive() { at = android.os.SystemClock.elapsedRealtime() }
    fun fresh() = android.os.SystemClock.elapsedRealtime() - at < 1500
    /** The stroke each title was last drawn with. */
    val kept = java.util.concurrent.ConcurrentHashMap<String, MarkerPass>()
}

/**
 * A tab's title in the marker: the words are always there, in the page's ink; the marker is drawn
 * across them and, where it has passed, the words turn to the ink that reads on the marker.
 */
@Composable
internal fun HiMarkedTitle(text: String, marker: Color, modifier: Modifier = Modifier) {
    val c = Cp.colors
    val pass by rememberMarkerPass(text, maxDelayMs = 120, share = text)
    val style = androidx.compose.ui.text.TextStyle(
        fontFamily = io.github.prithirajn.readync.ui.theme.Marker, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp,
    )
    Box(modifier) {
        Text(text, style = style, color = c.text, maxLines = 1)
        Text(
            text, style = style, color = c.onAccent, maxLines = 1,
            modifier = Modifier.drawWithContent {
                val p = pass
                drawMarkerBand(marker, top = size.height * 0.12f, height = size.height * 0.82f, pass = p, radius = 4.dp.toPx())
                val start = -p.leadDp.dp.toPx() - 4.dp.toPx()
                val edge = start + (size.width - start + p.tailDp.dp.toPx()) * p.t
                clipRect(right = edge.coerceAtLeast(0f)) { this@drawWithContent.drawContent() }
            },
        )
    }
}

/** Highlighter's PageTabs: the strip of tabs, the chosen one marked (see [HiTabStrip]). */
@Composable
internal fun HiUnderlineTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) =
    HiTabStrip(tabs, selected, onSelect, modifier)

/**
 * Tabs that are easy to find (24 Dec: "I am missing them every time"): the words on a strip of
 * their own, a bit larger, and the chosen one bold over a soft stroke of marker across its lower
 * half that sweeps in when picked (24 Dec: a full stroke was too loud). [fill]: the tabs share the width (few, short ones);
 * otherwise the strip scrolls.
 */
@Composable
internal fun HiTabStrip(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().clip(shape).background(c.surface)
            .border(1.dp, c.divider, shape)
            .then(if (fill) Modifier else Modifier.horizontalScroll(rememberScrollState()))
            .padding(4.dp),
        horizontalArrangement = if (fill) Arrangement.SpaceEvenly else Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, t ->
            val on = i == selected
            val pass = remember(t) { MarkerPass(kotlin.random.Random(t.hashCode())) }
            val sweep by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(if (on) 320 else 160), label = "hiTabSweep")
            pass.t = sweep
            val fg by animateColorAsState(if (on) c.text else c.textMid, label = "hiTab")
            Box(
                Modifier
                    .then(if (fill) Modifier.weight(1f) else Modifier)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Tab, onClickLabel = t) { if (!on) Haptics.tick(view); onSelect(i) }
                    .drawBehind { if (sweep > 0f) drawMarkerBand(c.accent.copy(alpha = if (c.isDark) 0.6f else 0.55f), top = size.height * 0.66f, height = size.height * 0.2f, pass = pass, radius = 4.dp.toPx()) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(t, style = CpType.bodyStrong.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Medium), color = fg, maxLines = 1)
            }
        }
    }
}

/** A small tile for a two-up row: an icon in the tab's marker, a name, a line, a dot when it wants you. */
@Composable
internal fun RowScope.HiTile(icon: Int, title: String, line: String, signal: Boolean, onClick: () -> Unit) {
    val c = Cp.colors
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .bouncyClickable(RoundedCornerShape(14.dp), pressedScale = 0.97f, role = Role.Button, onClickLabel = title) { onClick() }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(c.accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                LucideIcon(icon, Modifier.size(17.dp), c.accent)
            }
            Box(Modifier.weight(1f))
            if (signal) Box(Modifier.size(8.dp).clip(CpShapes.pill).background(c.accent))
        }
        VSpace(10)
        Text(title, style = CpType.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(line, style = CpType.small, color = c.textMid, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Stats' top in Highlighter: one card, the week's pages and how it compares, the week as seven
 * marker strokes with their days under them (today the boldest), and the other figures as chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiTodayCard(data: ActivityData) {
    val c = Cp.colors
    val w = data.week
    val (mp, mf, mh) = data.month
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(18.dp)).background(c.surface).padding(16.dp),
    ) {
        Text("This week", style = CpType.label, color = c.quiet)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(w.total.toString(), fontFamily = io.github.prithirajn.readync.ui.theme.Display, fontWeight = FontWeight.Bold, fontSize = 52.sp, lineHeight = 56.sp, color = c.text)
            Text(" pages", style = CpType.body, color = c.textMid, modifier = Modifier.padding(bottom = 10.dp))
            Box(Modifier.weight(1f))
            w.changePercent?.let { ch ->
                Text(
                    (if (ch >= 0) "▲ " else "▼ ") + "${kotlin.math.abs(ch)}%",
                    style = CpType.small, color = if (ch >= 0) c.onAccent else c.textMid,
                    modifier = Modifier.padding(bottom = 14.dp).clip(CpShapes.pill).background(if (ch >= 0) c.accent else c.divider).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        VSpace(10)
        val max = (w.days.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
        val spoken = w.days.joinToString(", ") { (d, p) -> "${d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())} $p pages" }
        Row(Modifier.fillMaxWidth().height(70.dp).semantics { contentDescription = spoken }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            w.days.forEachIndexed { i, (_, p) ->
                val today = i == w.days.lastIndex
                val frac by animateFloatAsState(p.toFloat() / max, spring(dampingRatio = 0.6f, stiffness = 90f), label = "hiBar")
                Box(
                    Modifier.weight(1f).fillMaxHeight(frac.coerceAtLeast(0.06f)).clip(RoundedCornerShape(5.dp))
                        .background(if (p == 0) c.track else if (today) c.accent else c.accent.copy(alpha = 0.45f)),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            w.days.forEachIndexed { i, (d, _) ->
                Text(
                    d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                    style = CpType.small, color = if (i == w.days.lastIndex) c.text else c.quiet,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        VSpace(14)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((n, label) in listOf((data.todayPages ?: 0) to "today", data.streak to "day streak", mp to "this month", mf to "finished", mh to "marked")) {
                Row(
                    Modifier.clip(CpShapes.pill).background(c.divider).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(n.toString(), style = CpType.bodyStrong, color = c.text)
                    Text(" $label", style = CpType.small, color = c.textMid)
                }
            }
        }
    }
}

/**
 * Sync's top in Highlighter: no huge figure, one line in a card: how many are on, when it last
 * did something, and each service as a small chip with its light.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiSyncStatus(
    lights: List<Pair<String, Int>>, label: String, lastLine: String, running: Boolean, modifier: Modifier = Modifier,
    next: List<UpcomingPosts.Upcoming> = emptyList(), onOpenPost: (UpcomingPosts.Upcoming) -> Unit = {}, page: Int = 0,
) {
    val c = Cp.colors
    val on = lights.count { it.second > 0 }
    val needYou = lights.count { it.second == 2 }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The headline marked like a line in a book; the services themselves are listed below
            // (they were chips here too, 21 Dec: "what is the use of showing them twice").
            Text(
                "$on " + (if (on == 1) label.replaceFirst(Regex("^(\\w+)s\\b"), "$1") else label),
                fontFamily = io.github.prithirajn.readync.ui.theme.Marker, fontSize = 22.sp, lineHeight = 28.sp, color = c.text, maxLines = 1,
                modifier = Modifier.padding(start = 4.dp).hiMarker((if (needYou > 0) c.error else c.accent).copy(alpha = 0.45f), key = page),
            )
            Box(Modifier.weight(1f))
            if (needYou > 0) Text("$needYou need${if (needYou == 1) "s" else ""} you", style = CpType.small, color = c.errorText)
        }
        Text(if (running) "Syncing now…" else lastLine, style = CpType.small, color = if (running) c.accentText else c.quiet, modifier = Modifier.padding(top = 4.dp))
        // Under Sharing: what posts next, a line each.
        if (next.isNotEmpty()) {
            VSpace(14)
            Text("Next up", style = CpType.label, color = c.accentText)
            val now = System.currentTimeMillis() / 1000
            for (u in next) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenPost(u) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${UpcomingPosts.whenText(u, now)} · ${u.where}", style = CpType.small.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(u.what, style = CpType.small, color = c.textMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LucideIcon(io.github.prithirajn.readync.R.drawable.lucide_chevron_right, Modifier.size(14.dp), c.quiet)
                }
            }
        }
    }
}

/** A book's name in the margin of the highlights stream: a small cover, the title, a hairline. */
@Composable
internal fun HiBookMargin(coverUrl: String?, title: String, line: String, ink: Color, onOpen: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp)
            .bouncyClickable(RoundedCornerShape(8.dp), pressedScale = 0.98f, role = Role.Button, onClickLabel = "Open the book") { onOpen() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(coverUrl, title, 22.dp, 33.dp)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(title, style = CpType.label.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = CpType.small, color = c.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.width(36.dp).height(4.dp).clip(CpShapes.pill).background(ink))
    }
}

/** Inside a Highlighter grid list: rows draw themselves as cards, dividers draw nothing. */
internal val LocalHiGrid = androidx.compose.runtime.compositionLocalOf { false }

/**
 * A list's rows laid out two by two as cards of equal height in each row (Highlighter's Sources,
 * matching the Trackers grid). Rows that know the grid (NavRow, LinkedRow, AddServiceRow) draw as
 * cards; RowDivider draws nothing in it.
 */
@Composable
internal fun HiGridList(scope: androidx.compose.foundation.layout.ColumnScope, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalHiGrid provides true) {
        androidx.compose.ui.layout.Layout(content = { scope.content() }, modifier = Modifier.fillMaxWidth()) { ms, cons ->
            val gap = 10.dp.roundToPx()
            val w = ((cons.maxWidth - gap) / 2).coerceAtLeast(0)
            val rows = ms.chunked(2).map { r ->
                val h = r.maxOf { it.minIntrinsicHeight(w) }
                r.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) } to h
            }
            val total = rows.sumOf { it.second } + gap * (rows.size - 1).coerceAtLeast(0)
            layout(cons.maxWidth, total) {
                var y = 0
                for ((ps, h) in rows) {
                    ps.forEachIndexed { i, p -> p.place(i * (w + gap), y) }
                    y += h + gap
                }
            }
        }
    }
}

/** A NavRow as a card in a Highlighter grid: its logo or icon, its light, the title marked, its tags and line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiNavCard(icon: Int, title: String, summary: String?, summaryWarn: Boolean, trailing: (@Composable () -> Unit)?, tile: String?, tags: List<String>, onClick: () -> Unit) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .bouncyClickable(RoundedCornerShape(16.dp), pressedScale = 0.97f, role = Role.Button, onClickLabel = title) { onClick() }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (tile != null && serviceLogo(tile) != null) ServiceTile(tile, 38.dp)
            else Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background((if (summaryWarn) c.error else c.accent).copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                LucideIcon(icon, Modifier.size(18.dp), if (summaryWarn) c.errorText else c.accent)
            }
            Box(Modifier.weight(1f))
            trailing?.invoke()
        }
        VSpace(12)
        Text(
            title, style = CpType.bodyStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp).hiMarker((if (summaryWarn) c.error else c.accent).copy(alpha = 0.45f)),
        )
        if (tags.isNotEmpty()) {
            VSpace(6)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { tags.forEach { Chip(it, color = if (it.startsWith("\u21C4")) c.accentText else c.textMid) } }
        }
        summary?.let {
            VSpace(6)
            Text(it, style = CpType.small, color = if (summaryWarn) c.errorText else c.quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}


/**
 * A passage marked line by line, as with a real highlighter (22 Dec: "every highlight should be a
 * bit squiggly and every line should have a bit of separation, sometimes it can touch"): each line
 * its own stroke with wavering edges, a slight tilt and its own ends, a small gap between lines
 * that now and then closes. Fixed per passage ([seed]), so it doesn't change as you scroll.
 */
@Composable
internal fun HiMarkedPassage(
    text: String, marker: Color, seed: Int, style: androidx.compose.ui.text.TextStyle, color: Color,
    maxLines: Int = Int.MAX_VALUE, modifier: Modifier = Modifier,
) {
    var layout by remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    Text(
        text, style = style, color = color, maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = { layout = it },
        modifier = modifier.drawBehind {
            val l = layout ?: return@drawBehind
            val rnd = kotlin.random.Random(seed)
            for (i in 0 until l.lineCount) {
                val left = l.getLineLeft(i); val right = l.getLineRight(i)
                if (right - left < 1f) continue
                val top = l.getLineTop(i); val bottom = l.getLineBottom(i)
                val lh = bottom - top
                // Usually a small gap from the next line; one line in four reaches it.
                val gap = if (rnd.nextInt(4) == 0) 0f else lh * (0.07f + rnd.nextFloat() * 0.07f)
                val pass = MarkerPass(rnd).also { it.t = 1f }
                val h = lh - gap - lh * 0.04f
                val y = top + lh * 0.04f
                translate(left = left) {
                    drawLineMark(marker, y, h, right - left, pass)
                }
            }
        },
    )
}

/** One line's stroke, [width] long, edges wavering more than a title's (the squiggle). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLineMark(color: Color, top: Float, height: Float, width: Float, pass: MarkerPass) {
    val start = -2.dp.toPx() - pass.leadDp.coerceAtLeast(0f).dp.toPx() * 0.5f
    val end = width + pass.tailDp.dp.toPx() * 0.5f
    val full = (end - start).coerceAtLeast(1f)
    val wave = (pass.waveDp + 0.6f).dp.toPx()
    val cycles = pass.waveCycles * (1f + width / 220.dp.toPx())
    val h = height * pass.thick.coerceAtMost(1f)
    val y0 = top + (height - h) / 2f
    val nib = pass.nibDp.dp.toPx() * 0.6f
    fun waver(x: Float, phase: Float) = wave * kotlin.math.sin(phase + pass.wavePhase + (x - start) / full * cycles * 6.283f)
    val r = 3.dp.toPx()
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(start + r, y0 + waver(start, 0f))
        val steps = 24
        for (i in 1..steps) { val x = start + (end - nib - start) * i / steps; lineTo(x, y0 + waver(x, 0f)) }
        lineTo(end, y0 + waver(end, 0f) + h * 0.12f)
        lineTo(end - nib, y0 + h + waver(end, 2.1f))
        for (i in steps downTo 1) { val x = start + (end - nib - start) * i / steps; lineTo(x, y0 + h + waver(x, 2.1f)) }
        lineTo(start + r, y0 + h + waver(start, 2.1f))
        quadraticTo(start, y0 + h / 2f, start + r, y0 + waver(start, 0f))
        close()
    }
    rotate(pass.tiltDeg * 0.35f, pivot = androidx.compose.ui.geometry.Offset((start + end) / 2f, y0 + h / 2f)) { drawPath(path, color) }
}


/**
 * A choice among a few, as a word (Highlighter's chips and segmented strips): the chosen word marked
 * with a stroke of [ink] (the same stroke for that word each time), the others plain.
 */
@Composable
internal fun HiChoiceWord(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, ink: Color = Cp.colors.accent, leading: (@Composable () -> Unit)? = null, toggles: Boolean = false) {
    val c = Cp.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val pass = remember(label) { MarkerPass(kotlin.random.Random(label.hashCode())).also { it.t = 1f } }
    val shown by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(220), label = "hiChoice")
    Row(
        modifier
            .clip(CpShapes.pill)
            .clickable(role = Role.Tab, onClickLabel = label) { if (!on || toggles) { Haptics.detent(view); onClick() } }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { it(); androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp)) }
        Text(
            label, style = CpType.label.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), color = if (on) c.text else c.textMid, maxLines = 1,
            modifier = Modifier.drawBehind {
                if (shown > 0f) drawMarkerBand(ink.copy(alpha = (if (c.isDark) 0.5f else 0.42f) * shown), top = size.height * 0.22f, height = size.height * 0.72f, pass = pass)
            },
        )
    }
}
