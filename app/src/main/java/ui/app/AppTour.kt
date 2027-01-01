package io.github.prithirajn.readync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The app tour (30 Dec, his idea): after setting up, a walk from the Library round the tabs, the
 * screen dimmed and one part lit at a time, ending with you starting the first sync yourself. Once
 * on a new install; again any time from Things you can do.
 */
internal object Tour {
    /** The stop you're at; -1 when there's no tour. */
    val at = MutableStateFlow(-1)
    /** The tab a stop is on, for the pager to go to (it clears this). */
    val tab = MutableStateFlow<Tab?>(null)
    /** The part of the Sync tab a stop is on: 0 Trackers, 1 Sources, 2 Sharing, 3 Devices. */
    val part = MutableStateFlow<Int?>(null)
    /** What you did on the page, for the last stop, which ends when you do it. */
    val did = MutableStateFlow<String?>(null)

    /** Where the parts a stop can light are, by name; asked for their place as it's drawn. */
    val spots = java.util.concurrent.ConcurrentHashMap<String, LayoutCoordinates>()

    fun start() { did.value = null; at.value = 0 }
    fun done(what: String) { if (at.value >= 0) did.value = what }

    /** One stop: where it is, what's lit (the first of [lit] on screen), and what's said. [ends]: doing this ends the tour. */
    class Stop(val tab: Tab, val part: Int?, val lit: List<String>, val title: String, val line: String, val ends: String? = null)

    /** The stops: the last one is the sync, or adding a book when there is none and nothing is connected. */
    fun stops(s: Snapshot): List<Stop> = listOf(
        Stop(Tab.LIBRARY, null, listOf("tab:LIBRARY"), "Library", "All your books live here."),
        Stop(Tab.HIGHLIGHTS, null, listOf("tab:HIGHLIGHTS"), "Highlights", "Every highlight and note, from everywhere you read."),
        Stop(Tab.SYNC, 0, listOf("tab:SYNC"), "Sync", "All your connections are here."),
        Stop(Tab.SYNC, 0, listOf("add-tracker", "parts"), "Trackers", "Where your reading goes. Tap + to add another."),
        Stop(Tab.SYNC, 1, listOf("add-source", "parts"), "Sources", "Where you read. Tap + to add one."),
        Stop(Tab.SYNC, 2, listOf("parts"), "Sharing and Devices", "Send your books to places like Notion and Obsidian, or to another phone."),
        if (s.books.isNotEmpty() || FirstRun.anyTracker(s) || FirstRun.anySource(s)) Stop(Tab.LIBRARY, null, listOf("ribbon"), "Your first sync", "Pull down, or tap this ribbon, to sync.", ends = "sync")
        else Stop(Tab.LIBRARY, null, listOf("add-book"), "Your first book", "Tap + to add the book you're reading.", ends = "add-book"),
    )
}

/** Marks a part of the app the tour can light. */
internal fun Modifier.tourSpot(name: String): Modifier = onGloballyPositioned { Tour.spots[name] = it }

/** The tour over the whole app, while there is one. [onEnd] is told once it's finished or skipped. */
@Composable
internal fun AppTour(state: Snapshot, onEnd: () -> Unit) {
    val at by Tour.at.collectAsState()
    if (at < 0) return
    val c = Cp.colors
    val stops = Tour.stops(state)
    val stop = stops.getOrNull(at) ?: return
    val last = at == stops.lastIndex
    var self by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var target by remember { mutableStateOf<Rect?>(null) }
    fun end() { Tour.at.value = -1; Tour.part.value = null; Tour.tab.value = Tab.LIBRARY; onEnd() }
    LaunchedEffect(at) { Tour.tab.value = stop.tab; stop.part?.let { Tour.part.value = it } }
    // The lit part followed as the page slides in under it.
    LaunchedEffect(at) {
        while (true) {
            val me = self?.takeIf { it.isAttached }
            if (me != null) {
                val screen = Rect(0f, 0f, me.size.width.toFloat(), me.size.height.toFloat())
                val found = stop.lit.firstNotNullOfOrNull { n ->
                    val there = Tour.spots[n]?.takeIf { it.isAttached } ?: return@firstNotNullOfOrNull null
                    runCatching { me.localBoundingBoxOf(there, clipBounds = false) }.getOrNull()
                        ?.takeIf { it.width > 0f && it.left >= -2f && it.right <= screen.right + 2f && it.top >= 0f && it.bottom <= screen.bottom + 2f }
                }
                if (found != null && found != target) target = found
            }
            kotlinx.coroutines.delay(60)
        }
    }
    val did by Tour.did.collectAsState()
    LaunchedEffect(did, at) { if (did != null) { if (last && did == stop.ends) end() else Tour.did.value = null } }
    BackHandler { if (at > 0) Tour.at.value = at - 1 else end() }

    val ink = c.inks[at % c.inks.size].ink
    // The last stop leaves the page free, for you to pull it down or tap the button yourself.
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { self = it }
            .then(if (last) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { } }),
    ) {
        val hole by animateRectAsState(target ?: Rect.Zero, spring(dampingRatio = 0.85f, stiffness = 320f), label = "tourHole")
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(Color.Black.copy(alpha = if (last) 0.6f else 0.72f))
            if (target != null) {
                val pad = 6.dp.toPx()
                val r = CornerRadius(16.dp.toPx())
                val o = androidx.compose.ui.geometry.Offset(hole.left - pad, hole.top - pad)
                val sz = Size(hole.width + pad * 2, hole.height + pad * 2)
                drawRoundRect(Color.Black, o, sz, r, blendMode = BlendMode.Clear)
                drawRoundRect(ink, o, sz, r, style = Stroke(2.5.dp.toPx()))
            }
        }
        // Said beside what's lit: above it when it's low on the screen, below it when it's high.
        if (target != null) Column(
            Modifier
                .layout { m, cs ->
                    val p = m.measure(cs.copy(minHeight = 0))
                    val gap = 22.dp.roundToPx()
                    val y = if (hole.center.y > cs.maxHeight / 2f) (hole.top - gap - p.height).toInt() else (hole.bottom + gap).toInt()
                    layout(p.width, cs.maxHeight) { p.place(0, y.coerceIn(gap, (cs.maxHeight - p.height - gap).coerceAtLeast(gap))) }
                }
                .fillMaxWidth().padding(horizontal = 20.dp).clip(RoundedCornerShape(20.dp)).background(c.page)
                // Read out as it changes.
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(18.dp),
        ) {
            androidx.compose.runtime.key(at) {
                Text(stop.title, style = CpType.section, color = c.text, modifier = Modifier.hiMarker(ink.copy(alpha = if (c.isDark) 0.5f else 0.6f), key = at))
            }
            Spacer(Modifier.height(6.dp))
            Text(stop.line, style = CpType.body, color = c.text)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${at + 1} of ${stops.size}", style = CpType.small, color = c.textMid, modifier = Modifier.weight(1f))
                PillButton("Skip", { end() })
                if (!last) PillButton("Next", { Tour.at.value = at + 1 }, outlined = false)
            }
        }
    }
}
