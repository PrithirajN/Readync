package io.github.prithirajn.readync.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.togetherWith
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Opens Play from anywhere (the Stats tab's strip); AppRoot shows it. [app]: start on that app. */
internal object PlayOpen {
    val open = mutableStateOf(false)
    val app = mutableStateOf<String?>(null)
    fun show(app: String? = null) { this.app.value = app; open.value = true }
}

/**
 * Small previews of each app's picture, like Shelf's list: made in the background once per day (or
 * when your library or a stored answer changes), kept in memory while the app runs.
 */
internal object PlayThumbs {
    val pics = mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>()
    var version = ""
    /** Apps whose preview would give the game away (the scratch card) or has nothing of its own. */
    private val coverOnly = setOf("scratch", "doors")

    fun versionOf(s: Snapshot, dark: Boolean) = listOf(LocalDate.now(), dark, s.books.size, s.highlightsCount(), s.extras["play.vibes"], s.extras["play.cup"], s.extras["play.pinned"]).joinToString("|")

    suspend fun fill(context: android.content.Context, s: Snapshot, dark: Boolean) {
        val v = versionOf(s, dark)
        if (v != version) { pics.clear(); version = v }
        for (a in Play.apps) {
            if (a.id in pics || a.id in coverOnly) continue
            val bmp = withContext(Dispatchers.Default) {
                runCatching {
                    Play.run(s, a.id).result?.let { r ->
                        val full = PlayDraw.draw(context, r, ShareCards.Look(dark), ShareCards.Size.STORY)
                        Bitmap.createScaledBitmap(full, 216, 384, true).also { full.recycle() }
                    }
                }.getOrNull()
            }
            if (v != version) return
            bmp?.let { pics[a.id] = it.asImageBitmap() }
        }
    }
}

private fun Snapshot.highlightsCount() = runCatching { io.github.prithirajn.readync.sync.Highlights.all(this).size }.getOrDefault(0)

/** An app's preview: its picture once made, else its cover in small (ink, the circles, its name). */
@Composable
private fun PlayThumb(a: Play.App, modifier: Modifier, words: Boolean = true) {
    val pic = PlayThumbs.pics[a.id]
    Box(modifier.aspectRatio(9f / 16f).clip(RoundedCornerShape(10.dp)).background(ink(a.ink))) {
        if (pic != null) Image(pic, a.title, Modifier.fillMaxSize())
        else {
            Canvas(Modifier.fillMaxSize()) {
                val w = this.size.width
                drawCircle(ink((a.ink + 1) % 5), w * 0.26f, Offset(w * 0.68f, w * 0.4f))
                drawCircle(ink((a.ink + 3) % 5).copy(alpha = 0.9f), w * 0.16f, Offset(w * 0.4f, w * 0.58f))
                drawRect(ON_INK, Offset(w * 0.12f, w * 0.2f), androidx.compose.ui.geometry.Size(w * 0.07f, w * 0.42f))
            }
            if (words) Text(a.cover, style = CpType.small.copy(fontWeight = FontWeight.Bold, lineHeight = 13.sp), color = ON_INK, maxLines = 4,
                modifier = Modifier.align(Alignment.BottomStart).padding(7.dp))
        }
    }
}

private val INKS = Sketch.DARK_INKS.map { Color(it) }
private val HI_INKS = io.github.prithirajn.readync.ui.theme.HiDarkInks.map { it.ink }
/** The quibs' inks: riso's spot inks, or the Highlighter look's markers. */
private fun ink(i: Int) = (if (io.github.prithirajn.readync.ui.theme.Look.flat) HI_INKS else INKS)[i.coerceIn(0, 4)]
private val ON_INK_DARK = Color(0xFF14080B)
/** What is written on an ink: dark on the bright riso and marker inks. */
private val ON_INK: Color get() = ON_INK_DARK

/** The strip at the top of the Stats tab: today's four, and every app. */
@Composable
internal fun PlayStrip(state: Snapshot) {
    val c = Cp.colors
    val today = LocalDate.now()
    val vibe = Play.vibes(state)[today]
    val scratched = state.extras["play.scratched"] == today.toString()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Play", style = CpType.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
            Text("All ${Play.apps.size} quibs", style = CpType.small, color = c.accentText, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { PlayOpen.show() }.padding(4.dp))
        }
        VSpace(8)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Vibe check", vibe ?: "How did today feel?", 3, Modifier.width(132.dp)) { PlayOpen.show("vibe") }
            Tile("Yesterday", if (scratched) "Scratched" else "Scratch your card", 1, Modifier.width(132.dp)) { PlayOpen.show("scratch") }
            Tile("Seven days", "Door ${Play.door(state, today)} is ready", 2, Modifier.width(132.dp)) { PlayOpen.show("doors") }
            Tile("Line of the day", "One of yours", 4, Modifier.width(132.dp)) { PlayOpen.show("line") }
            Tile("Roast my shelf", "Your numbers, teased", 0, Modifier.width(132.dp)) { PlayOpen.show("roast") }
        }
    }
}

@Composable
private fun Tile(title: String, line: String, i: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.height(112.dp).clip(RoundedCornerShape(16.dp)).background(ink(i)).clickable(onClick = onClick).padding(12.dp)) {
        Text(title, style = CpType.section.copy(fontSize = 17.sp, lineHeight = 20.sp), color = ON_INK, maxLines = 2)
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        Text(line, style = CpType.small, color = ON_INK.copy(alpha = 0.8f), maxLines = 2)
    }
}

/**
 * Play: Readync's little apps (after Shelf's micro-apps). A home of today's tiles, apps that can show
 * something now, every shelf of apps and a search of all of them; an app opens on its cover, takes a
 * step if it has one, and ends on a picture to share or save, with what's up next.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayHub(vm: AppViewModel, state: Snapshot, start: String?, onClose: () -> Unit) {
    val c = Cp.colors
    var open by remember { mutableStateOf(start) }
    var query by remember { mutableStateOf("") }
    // Changes made here (a vibe, pins, the cup) are used at once, before the store catches up.
    val extra = remember { mutableStateMapOf<String, String>() }
    val s = if (extra.isEmpty()) state else state.copy(extras = state.extras + extra)
    fun set(k: String, v: String) { extra[k] = v; vm.setExtra(k, v) }
    val context = LocalContext.current
    val dark = c.isDark
    LaunchedEffect(s, dark) { PlayThumbs.fill(context, s, dark) }
    val id = open
    PlainSheet(if (id == null) "Play" else Play.app(id).title, { if (id != null && start == null) open = null else onClose() }) {
        if (id != null) {
            Runner(vm, s, Play.app(id), ::set, onOpen = { open = it }, onBack = { if (start != null && id == start) onClose() else open = null })
            return@PlainSheet
        }
        Quiet("Quibs: little things your reading says about you, each ending on a picture to share.")
        VSpace(14)
        Text("Today", style = CpType.bodyStrong, color = c.text)
        VSpace(8)
        val today = LocalDate.now()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Vibe check", Play.vibes(s)[today] ?: "How did today feel?", 3, Modifier.weight(1f)) { open = "vibe" }
            Tile("Yesterday", if (s.extras["play.scratched"] == today.toString()) "Scratched" else "Scratch your card", 1, Modifier.weight(1f)) { open = "scratch" }
        }
        VSpace(10)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Seven days", "Door ${Play.door(s, today)} is ready", 2, Modifier.weight(1f)) { open = "doors" }
            Tile("Reading forecast", today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()), 4, Modifier.weight(1f)) { open = "forecast" }
        }
        // For you: apps that have something to show now, a different three each day.
        val ready = remember(state) { Play.apps.filter { it.step == Play.Step.NONE && it.shelf != Play.Shelf.DAILY && Play.run(state, it.id).result != null } }
        if (ready.isNotEmpty()) {
            VSpace(18)
            Text("For you", style = CpType.bodyStrong, color = c.text)
            val pick = ready.shuffled(java.util.Random(today.toEpochDay())).take(3)
            for (a in pick) AppRow(a) { open = a.id }
        }
        for (sh in Play.Shelf.entries) {
            VSpace(18)
            Text(sh.label, style = CpType.bodyStrong, color = c.text)
            Quiet(sh.line, color = c.faint)
            VSpace(6)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (a in Play.apps.filter { it.shelf == sh }) {
                    Column(Modifier.width(104.dp).clip(RoundedCornerShape(10.dp)).clickable { open = a.id }) {
                        PlayThumb(a, Modifier.fillMaxWidth())
                        VSpace(6)
                        Text(a.title, style = CpType.small.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 2)
                    }
                }
            }
        }
        VSpace(22)
        Text("All quibs", style = CpType.bodyStrong, color = c.text)
        VSpace(6)
        CpTextField(query, { query = it }, "Search quibs")
        val q = query.trim().lowercase()
        for (a in Play.apps.filter { q.isEmpty() || it.title.lowercase().contains(q) || it.line.lowercase().contains(q) }) AppRow(a) { open = a.id }
    }
}

@Composable
private fun AppRow(a: Play.App, onClick: () -> Unit) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayThumb(a, Modifier.width(54.dp), words = false)
        HSpace(14)
        Column(Modifier.weight(1f)) {
            Text(a.title, style = CpType.bodyStrong, color = c.text)
            Quiet(a.line, maxLines = 1)
        }
    }
}

/** One app: its cover, its step, then the picture. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Runner(vm: AppViewModel, s: Snapshot, app: Play.App, set: (String, String) -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val c = Cp.colors
    val context = LocalContext.current
    var started by remember(app.id) { mutableStateOf(false) }
    var input by remember(app.id) { mutableStateOf<Play.Input?>(if (app.step == Play.Step.NONE) null else null) }
    var dark by remember { mutableStateOf(c.isDark) }
    var size by remember { mutableStateOf(ShareCards.Size.STORY) }
    val today = LocalDate.now()
    Quiet(app.line)
    VSpace(12)
    if (!started) {
        // The cover: big words on the app's ink, the app's circles, one button; or what it needs first.
        val need = remember(s, app.id) { Play.needOf(s, app) }
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(22.dp)).background(ink(app.ink))) {
            val loop = androidx.compose.animation.core.rememberInfiniteTransition(label = "cover")
            val drift by loop.animateFloat(0f, (2 * Math.PI).toFloat(), androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(6000, easing = androidx.compose.animation.core.LinearEasing)), label = "drift")
            val enter = remember(app.id) { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(app.id) { enter.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 120f)) }
            Canvas(Modifier.fillMaxSize()) {
                val w = this.size.width
                val e = enter.value
                fun bob(k: Int) = Offset(kotlin.math.sin(drift + k * 2.1f) * w * 0.02f, kotlin.math.cos(drift * 1.3f + k.toFloat()) * w * 0.025f)
                drawCircle(ink((app.ink + 1) % 5).copy(alpha = 0.9f), w * 0.22f * e, Offset(w * 0.72f, w * 0.3f) + bob(0))
                drawCircle(ink((app.ink + 3) % 5).copy(alpha = 0.85f), w * 0.14f * e.coerceAtMost(1.2f), Offset(w * 0.5f, w * 0.42f) + bob(1))
                drawCircle(ink((app.ink + 2) % 5).copy(alpha = 0.8f), w * 0.1f * e, Offset(w * 0.86f, w * 0.52f) + bob(2))
                drawRect(ON_INK, Offset(w * 0.12f, w * 0.14f + w * 0.34f * (1 - e.coerceAtMost(1f))), androidx.compose.ui.geometry.Size(w * 0.05f, w * 0.34f * e.coerceAtMost(1f)))
            }
            Column(Modifier.fillMaxSize().padding(22.dp)) {
                Text(app.shelf.label.uppercase(), style = CpType.mono, color = ON_INK.copy(alpha = 0.7f))
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                val rise = remember(app.id) { androidx.compose.animation.core.Animatable(0f) }
                LaunchedEffect(app.id) { rise.animateTo(1f, androidx.compose.animation.core.tween(600, 150, androidx.compose.animation.core.FastOutSlowInEasing)) }
                Text(app.cover, style = CpType.pageTitle, color = ON_INK, modifier = Modifier.graphicsLayer { alpha = rise.value; translationY = (1 - rise.value) * 60f })
                VSpace(18)
                if (need != null) NeedNote(need, ON_INK)
                else Text(app.button.uppercase() + "  →", style = CpType.mono.copy(fontSize = 14.sp), color = ink(app.ink),
                    modifier = Modifier.graphicsLayer { val k = 1f + 0.03f * kotlin.math.sin(drift * 2f).toFloat(); scaleX = k; scaleY = k }.clip(RoundedCornerShape(28.dp)).background(ON_INK).clickable {
                        started = true
                        if (app.step == Play.Step.NONE) input = Play.Input()
                        if (app.step == Play.Step.DOORS && s.extras["play.doors"] == null) set("play.doors", today.toString())
                    }.padding(horizontal = 22.dp, vertical = 14.dp))
            }
        }
        return
    }
    // The step, until it gives an input.
    if (input == null) {
        when (app.step) {
            Play.Step.VIBE -> {
                Text("How did today's reading feel?", style = CpType.bodyStrong, color = c.text)
                VSpace(10)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Play.VIBES.forEachIndexed { i, v ->
                        Text(v, color = ON_INK, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(ink(i % 5)).clickable {
                            set("play.vibes", Play.withVibe(s, today, v)); input = Play.Input()
                        }.padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                }
            }
            Play.Step.SCRATCH -> Scratch(s, dark, size) { set("play.scratched", today.toString()); input = Play.Input() }
            Play.Step.DOORS -> {
                val n = Play.door(s, today)
                Text("A new door opens each day. Door $n is ready.", style = CpType.body, color = c.text)
                VSpace(12)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 4) {
                    for (k in 1..7) {
                        val openable = k <= n
                        Box(Modifier.width(72.dp).height(100.dp).clip(RoundedCornerShape(12.dp)).background(if (openable) ink(k % 5) else c.divider)
                            .clickable(enabled = openable) { onOpen(Play.DOORS[k - 1]) }, contentAlignment = Alignment.Center) {
                            Text(if (openable) "$k" else "🔒", color = if (openable) ON_INK else c.faint, fontSize = 26.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
                VSpace(8)
                Quiet("Behind them: your reading age, your archetype, your love language, TBR survival, a line, your book soulmate and your era.", color = c.faint)
            }
            Play.Step.QUESTION_DRAW -> Tarot { q, d -> input = Play.Input(question = q, draws = d) }
            Play.Step.MOOD -> {
                val moods = remember(s) { Play.pileMoods(s) }
                if (moods.isEmpty()) Quiet("The books on your to-read shelf have no moods yet.", color = c.textMid)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    moods.forEachIndexed { i, m -> PillButton(m.replaceFirstChar { it.uppercase() }, { input = Play.Input(mood = m) }, outlined = i != 0) }
                }
            }
            Play.Step.PICK5 -> Pick5(s) { docs -> set("play.pinned", docs.joinToString("\n")); input = Play.Input() }
            Play.Step.CUP -> Cup(s) { order -> set("play.cup", order.joinToString("\n")); input = Play.Input() }
            Play.Step.RATE -> Rate(vm, s) { input = Play.Input() }
            Play.Step.NONE -> {}
        }
        return
    }
    // The picture: first the reading theatre (your books going past), then the answer building
    // itself in front of you, then the finished picture to share.
    val inp = input!!
    var result by remember(app.id) { mutableStateOf<Play.Out?>(null) }
    var theatreDone by remember(app.id, inp) { mutableStateOf(app.step == Play.Step.VIBE || app.step == Play.Step.SCRATCH) }
    LaunchedEffect(app.id, inp, s) { result = withContext(Dispatchers.Default) { Play.run(s, app.id, inp) } }
    LookPickers(dark, size, { dark = it }, { size = it })
    VSpace(12)
    val out = result
    when {
        out == null -> CircularProgressIndicator(Modifier.size(22.dp), color = c.accent, strokeWidth = 2.dp)
        out.result == null -> NeedNote(out, c.textMid)
        !theatreDone -> Theatre(s, out.result, ink(app.ink)) { theatreDone = true }
        else -> {
            Reveal(out.result, dark, size, app.title)
            out.result.hint?.let { VSpace(8); Quiet(it, color = c.textMid) }
        }
    }
    if (app.step != Play.Step.NONE) { VSpace(8); PillButton("Again", { input = null; if (app.step == Play.Step.VIBE || app.step == Play.Step.SCRATCH) started = true }) }
    VSpace(18)
    Text("Up next", style = CpType.bodyStrong, color = c.text)
    for (a in Play.upNext(app)) AppRow(a) { onOpen(a.id) }
    VSpace(6)
    PillButton("All quibs", onBack)
}

/**
 * The reading theatre before an answer (Shelf's "loading" with your artists going past): the books
 * the answer is made from, one after another in the middle with the next ones beside it, a bar
 * filling for each. About two and a half seconds; tap to skip.
 */
@Composable
private fun Theatre(s: Snapshot, r: Play.Result, color: Color, onDone: () -> Unit) {
    val c = Cp.colors
    val books = remember(r) {
        (r.books + r.rows.mapNotNull { it.book } + r.cards.map { it.book } + r.points.mapNotNull { it.third } + Play.finished(s).take(6))
            .distinctBy { it.document }.take(5)
    }
    if (books.isEmpty()) { LaunchedEffect(Unit) { onDone() }; return }
    val per = 520L
    var at by remember { mutableStateOf(0) }
    val fill = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        for (i in books.indices) {
            at = i
            fill.snapTo(0f)
            fill.animateTo(1f, androidx.compose.animation.core.tween(per.toInt(), easing = androidx.compose.animation.core.LinearEasing))
        }
        onDone()
    }
    val dots = ".".repeat(1 + (at % 3))
    Column(Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(22.dp)).background(c.divider).clickable { onDone() }.padding(20.dp)) {
        Text("READING YOUR SHELF$dots", style = CpType.mono, color = color)
        VSpace(18)
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            // The ones beside, small, and the one being read, big, popping in on a spring.
            val pop by androidx.compose.animation.core.animateFloatAsState(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 300f), label = "pop")
            books.getOrNull(at - 1)?.let { Box(Modifier.align(Alignment.CenterStart).width(70.dp)) { BookCoverThumb(it) } }
            books.getOrNull(at + 1)?.let { Box(Modifier.align(Alignment.CenterEnd).width(70.dp)) { BookCoverThumb(it) } }
            androidx.compose.animation.AnimatedContent(books[at.coerceIn(0, books.lastIndex)], transitionSpec = {
                (androidx.compose.animation.scaleIn(initialScale = 0.6f, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 400f)) + androidx.compose.animation.fadeIn())
                    .togetherWith(androidx.compose.animation.scaleOut(targetScale = 1.2f) + androidx.compose.animation.fadeOut())
            }, label = "book") { b -> Box(Modifier.width((150 * pop).dp)) { BookCoverThumb(b) } }
        }
        VSpace(14)
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(color.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxWidth(fill.value).height(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        }
    }
}

/**
 * The answer building itself (PlayDraw at each moment): drawn frame by frame off the main thread
 * into two bitmaps in turn, then held as the finished picture with Share, Save, Replay and a video.
 */
@Composable
private fun Reveal(r: Play.Result, dark: Boolean, size: ShareCards.Size, title: String) {
    val c = Cp.colors
    val context = LocalContext.current
    var frame by remember(r, dark, size) { mutableStateOf<Bitmap?>(null) }
    var final by remember(r, dark, size) { mutableStateOf<Bitmap?>(null) }
    var take by remember { mutableStateOf(0) }
    LaunchedEffect(r, dark, size, take) {
        val look = ShareCards.Look(dark)
        val covers = HashMap<String, Bitmap?>()
        val bufs = arrayOfNulls<Bitmap>(2)
        var k = 0
        val t0 = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            val sec = (now - t0) / 1e9f
            val i = k++ % 2
            val b = withContext(Dispatchers.Default) { PlayDraw.draw(context, r, look, size, sec, bufs[i], covers) }
            bufs[i] = b
            frame = b
            if (sec >= PlayDraw.END) break
        }
        final = withContext(Dispatchers.Default) { PlayDraw.draw(context, r, look, size, PlayDraw.END, null, covers) }
        frame = final
    }
    val f = frame
    if (f == null) { CircularProgressIndicator(Modifier.size(22.dp), color = c.accent, strokeWidth = 2.dp); return }
    val done = final
    // Replay sits on the picture (it's about the picture); sharing below it, as everywhere.
    PictureWithCorner(f, title, if (done != null) ({ IconCircleButton(io.github.prithirajn.readync.R.drawable.lucide_refresh_cw, "Replay", { final = null; take++ }, tint = c.text) }) else null)
    VSpace(12)
    if (done != null) CardActions(context, done, title, video = { progress -> withContext(Dispatchers.Default) { PlayDraw.video(context, r, ShareCards.Look(dark), size, progress) } })
}

/** A card to scratch: silver until you rub enough of it off; then the picture. */
@Composable
private fun Scratch(s: Snapshot, dark: Boolean, cardSize: ShareCards.Size, onDone: () -> Unit) {
    val context = LocalContext.current
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(Unit) { bmp = withContext(Dispatchers.IO) { runCatching { Play.run(s, "scratch").result?.let { PlayDraw.draw(context, it, ShareCards.Look(dark), cardSize) } }.getOrNull() } }
    val strokes = remember { mutableStateListOf<Offset>() }
    var rubbed by remember { mutableStateOf(0f) }
    Text("Rub the card with your finger.", style = CpType.body, color = Cp.colors.text)
    VSpace(10)
    val b = bmp ?: run { CircularProgressIndicator(Modifier.size(22.dp), color = Cp.colors.accent, strokeWidth = 2.dp); return }
    Box(Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).clip(RoundedCornerShape(14.dp))) {
        Image(b.asImageBitmap(), "Yesterday", Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).pointerInput(Unit) {
            detectDragGestures { change, drag ->
                change.consume()
                strokes += change.position
                rubbed += drag.getDistance()
                if (rubbed > size.width * 6f) onDone()
            }
        }) {
            drawRect(Color(0xFFB9B4AE))
            for (i in 0 until 60) drawCircle(Color(0xFFD6D2CC), 3f, Offset((i * 97 % 1000) / 1000f * this.size.width, (i * 61 % 1000) / 1000f * this.size.height))
            for (pt in strokes) drawCircle(Color.Black, 48f, pt, blendMode = BlendMode.Clear)
        }
    }
}

/** Ask a question, then tap three cards from the fan. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tarot(onDone: (Int, List<Int>) -> Unit) {
    val c = Cp.colors
    var q by remember { mutableStateOf<Int?>(null) }
    val picks = remember { mutableStateListOf<Int>() }
    if (q == null) {
        Text("What would you like to ask?", style = CpType.bodyStrong, color = c.text)
        VSpace(10)
        Play.QUESTIONS.forEachIndexed { i, t ->
            Text(t.uppercase(), color = c.text, fontSize = 14.sp, letterSpacing = 1.sp,
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).border(2.dp, c.text, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).clickable { q = i }.padding(16.dp))
        }
        return
    }
    Text("Draw three cards: past, present, future.", style = CpType.bodyStrong, color = c.text)
    VSpace(10)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (k in 0 until 22) {
            val chosen = k in picks
            Box(Modifier.width(40.dp).height(64.dp).clip(RoundedCornerShape(6.dp)).background(if (chosen) ink(1) else ink(4)).clickable(enabled = !chosen && picks.size < 3) {
                picks += k
                if (picks.size == 3) onDone(q!!, picks.toList())
            }, contentAlignment = Alignment.Center) {
                Text(if (chosen) "${picks.indexOf(k) + 1}" else "✦", color = ON_INK, fontSize = 16.sp)
            }
        }
    }
}

/** Your five, in order: tap to add, tap again to take out. */
@Composable
private fun Pick5(s: Snapshot, onDone: (List<String>) -> Unit) {
    val c = Cp.colors
    val books = remember(s) { Play.finished(s).sortedByDescending { it.rating ?: 0.0 }.take(60) }
    val picks = remember { mutableStateListOf<String>().apply { addAll(Play.pinned(s).map { it.document }) } }
    Text("Tap your five, best first (${picks.size}/5).", style = CpType.bodyStrong, color = c.text)
    VSpace(8)
    if (picks.isNotEmpty()) { PillButton("Done", { onDone(picks.toList()) }, outlined = false); VSpace(8) }
    for (b in books) {
        val n = picks.indexOf(b.document)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
            if (n >= 0) picks.remove(b.document) else if (picks.size < 5) picks += b.document
        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).background(if (n >= 0) ink(n) else c.divider), contentAlignment = Alignment.Center) {
                if (n >= 0) Text("${n + 1}", color = ON_INK, fontWeight = FontWeight.Bold)
            }
            HSpace(12)
            Column(Modifier.weight(1f)) {
                Text(b.displayTitle, style = CpType.body, color = c.text, maxLines = 1)
                Quiet(listOfNotNull(b.author, b.rating?.takeIf { it > 0 }?.let { "★".repeat(Math.round(it).toInt()) }).joinToString(" · "), maxLines = 1)
            }
        }
    }
}

/** The World Cup: two books at a time, tap the winner, round by round. */
@Composable
private fun Cup(s: Snapshot, onDone: (List<String>) -> Unit) {
    val c = Cp.colors
    val field = remember(s) { Play.cupField(s) }
    if (field.size < 4) { Quiet("Needs 4 finished books.", color = c.textMid); return }
    var round by remember { mutableStateOf(field.map { it.document }) }
    val next = remember { mutableStateListOf<String>() }
    val losers = remember { mutableStateListOf<String>() }
    var i by remember { mutableStateOf(0) }
    val name = when (round.size) { 2 -> "The final"; 4 -> "Semi-finals"; else -> "Quarter-finals" }
    Text("$name · match ${i / 2 + 1} of ${round.size / 2}", style = CpType.bodyStrong, color = c.text)
    Quiet("Tap the one you'd keep.", color = c.faint)
    VSpace(10)
    val a = s.books[round[i]]; val b = s.books[round[i + 1]]
    fun pick(win: String, lose: String) {
        next += win
        if (round.size <= 4) losers += lose
        if (i + 2 >= round.size) {
            if (next.size == 1) {
                // Champion, runner-up, then the two semi-finalists who lost.
                onDone(listOf(next[0], lose) + losers.filter { it != lose }.take(2))
            } else { round = next.toList(); next.clear(); i = 0 }
        } else i += 2
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((x, y) in listOf(a to b, b to a)) {
            x ?: continue
            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { pick(x.document, y?.document ?: "") }, horizontalAlignment = Alignment.CenterHorizontally) {
                BookCoverThumb(x)
                VSpace(6)
                Text(x.displayTitle, style = CpType.body, color = c.text, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

@Composable
private fun BookCoverThumb(b: Book) {
    val context = LocalContext.current
    var bmp by remember(b.document) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(b.document) { bmp = withContext(Dispatchers.IO) { b.coverUrl?.let { runCatching { CoverCache.load(context, it, 400) }.getOrNull() } } }
    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Cp.colors.divider)) {
        bmp?.let { Image(it.asImageBitmap(), b.displayTitle, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
    }
}

/** Stars for finished books that have none; each goes to your trackers on the next sync. */
@Composable
private fun Rate(vm: AppViewModel, s: Snapshot, onDone: () -> Unit) {
    val c = Cp.colors
    val books = remember { Play.unrated(s) }
    val given = remember { mutableStateMapOf<String, Int>() }
    if (books.isEmpty()) { Quiet("Every finished book has stars. Nice.", color = c.textMid); VSpace(8); PillButton("Show my card", onDone, outlined = false); return }
    Quiet("Tap the stars. Each rating goes to your trackers on the next sync.", color = c.faint)
    VSpace(8)
    for (b in books) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(b.displayTitle, style = CpType.body, color = c.text, maxLines = 1)
            Row {
                for (k in 1..5) {
                    val on = (given[b.document] ?: 0) >= k
                    Text(if (on) "★" else "☆", color = if (on) ink(1) else c.faint, fontSize = 30.sp, modifier = Modifier.clickable {
                        given[b.document] = k
                        vm.saveReview(b.document, k.toDouble(), b.review) {}
                    }.padding(end = 6.dp))
                }
            }
        }
    }
    VSpace(8)
    PillButton(if (given.isEmpty()) "Skip to my card" else "Done (${given.size} rated)", onDone, outlined = false)
}

/**
 * What an app needs before it has an answer: the need, how far along you are ("1 of 3", with a
 * bar), and what fills it in (keep reading, link a site, the next few syncs).
 */
@Composable
private fun NeedNote(out: Play.Out, color: Color) {
    Column {
        Text(out.why ?: "Nothing to show yet", style = CpType.bodyStrong, color = color)
        val have = out.have; val want = out.want
        if (have != null && want != null && want > 0) {
            VSpace(8)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxWidth(have / want.toFloat()).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
                }
                Text("  $have of $want", style = CpType.small, color = color)
            }
        }
        out.how?.let { VSpace(8); Text(it, style = CpType.small, color = color.copy(alpha = 0.85f)) }
    }
}
