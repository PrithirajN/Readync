package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.counted
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.finishDay
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.DarkGadget
import io.github.prithirajn.readync.ui.theme.Display
import io.github.prithirajn.readync.ui.theme.Figures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle as DateStyle
import java.util.Locale

/*
 * Wrapped as a live story (4 Dec), after Spotify's and YouTube's year-end recaps: full-bleed colour
 * fields in the app's five inks, kinetic numbers that count up, covers that fly in, a countdown of
 * your top five to tap through, two "guess" moments (your pages, your most-highlighted book) that
 * wait for your answer, your reading clock, your year in seasons, the age of what you read, your
 * reader type, and a closing card. Each scene is shared and saved as it looks here (recorded from the screen).
 */

private val Plum = Color(0xFF1A1216)
private val Cream = Color(0xFFF2E7D8)
private val Inks = listOf(Color(0xFFFF4F5E), Color(0xFFFF7AC0), Color(0xFFFFBF1F), Color(0xFF22C3B0), Color(0xFF8EA2FF))
private fun num(n: Int) = String.format(Locale.getDefault(), "%,d", n)
private fun wDay(sec: Long?): LocalDate? = sec?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate() }

/** What the story adds to [Wrapped.Data]: a top five, the most-highlighted book, the clock, seasons, the books' age. */
internal class WrappedPlus(
    val top: List<Book>,
    val mostMarked: Pair<Book, Int>?,
    val markedChoices: List<Book>,
    val peakHour: Int?,
    val nightShare: Int?,
    val hours: List<Int>?,
    val seasons: List<Season>,
    val era: Era?,
    val persona: Pair<String, String>?,
) {
    data class Season(val name: String, val genre: String?, val book: Book?, val books: Int)
    data class Era(val avgYear: Int, val oldest: Pair<Book, Int>, val newest: Pair<Book, Int>, val share: Int)

    companion object {
        fun of(whole: Snapshot, d: Wrapped.Data): WrappedPlus {
            val s = whole.counted()
            val docs = d.finished.map { it.document }.toSet()
            val rubric = { b: Book -> s.rubric.mapNotNull { s.rubricScores[b.document]?.get(it) }.takeIf { it.isNotEmpty() }?.average() ?: -1.0 }
            val marks = runCatching { Highlights.all(s) }.getOrDefault(emptyList()).groupingBy { it.clip.document }.eachCount()
            val top = d.finished.sortedWith(compareByDescending<Book> { it.rating ?: 0.0 }.thenByDescending(rubric).thenByDescending { marks[it.document] ?: 0 }.thenByDescending { it.finishedAt ?: 0 }).take(5)
            // Most-highlighted among the stretch's books (finished or read in it).
            val from = d.days.firstOrNull()?.first; val to = d.days.lastOrNull()?.first
            val readHere = s.books.values.filter { b -> b.document in docs || (from != null && s.readingDays[b.document]?.keys?.any { k -> k >= from.toString() && k <= to.toString() } == true) }
            val most = readHere.mapNotNull { b -> marks[b.document]?.let { b to it } }.maxByOrNull { it.second }?.takeIf { it.second >= 3 }
            val choices = most?.let { m -> (listOf(m.first) + readHere.filter { it.document != m.first.document && it.coverUrl != null }.sortedByDescending { marks[it.document] ?: 0 }.take(2)).shuffled(java.util.Random(m.first.document.hashCode().toLong())) }.orEmpty()
            val w = io.github.prithirajn.readync.sync.ReadingSessions.fromJson(s.extras[io.github.prithirajn.readync.sync.ReadingSessions.KEY])
            // The year (or month) in seasons: each quarter's (or week's) main genre and favourite book.
            val seasons = if (d.year) {
                val names = listOf("Winter" to 1..3, "Spring" to 4..6, "Summer" to 7..9, "Autumn" to 10..12)
                names.map { (n, months) ->
                    val inQ = d.finished.filter { wDay(it.finishDay)?.monthValue in months }
                    val g = inQ.mapNotNull { StatsMore.genreOf(s, it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                    Season(n, g, inQ.maxByOrNull { (it.rating ?: 0.0) * 10 + (marks[it.document] ?: 0).coerceAtMost(9) }, inQ.size)
                }.filter { it.books > 0 }
            } else emptyList()
            val years = d.finished.mapNotNull { b -> s.facts[b.document]?.year?.takeIf { it in 1000..2100 }?.let { b to it } }
            val era = if (years.size >= 3) Era(
                years.map { it.second }.average().toInt(), years.minBy { it.second }, years.maxBy { it.second },
                years.count { it.second >= LocalDate.now().year - 1 } * 100 / years.size,
            ) else null
            return WrappedPlus(
                top, most, choices, w?.peak, w?.nightShare, w?.hours, seasons, era,
                runCatching { Wrapped.persona(d) }.getOrNull(),
            )
        }
    }
}

/** One scene of the story. [share] names the printed slide that goes with it. */
private sealed class Scene(val share: String, val ink: Int, val waits: Boolean = false) {
    class Intro(ink: Int) : Scene("cover", ink)
    class GuessPages(val options: List<Int>, ink: Int) : Scene("pages", ink, waits = true)
    class Pages(ink: Int) : Scene("pages", ink)
    class Time(ink: Int) : Scene("pages", ink)
    class Streak(ink: Int) : Scene("streak", ink)
    class Clock(ink: Int) : Scene("summary", ink)
    class Months(ink: Int) : Scene("months", ink)
    class Seasons(ink: Int) : Scene("summary", ink)
    class Finished(ink: Int) : Scene("finished", ink)
    class Countdown(ink: Int) : Scene("star", ink, waits = true)
    class GuessMarked(ink: Int) : Scene("passage", ink, waits = true)
    class Passage(ink: Int) : Scene("passage", ink)
    class Genres(ink: Int) : Scene("genres", ink)
    class Era(ink: Int) : Scene("summary", ink)
    class Authors(ink: Int) : Scene("authors", ink)
    class Compare(ink: Int) : Scene("compare", ink)
    class Persona(ink: Int) : Scene("persona", ink)
    class Outro(ink: Int) : Scene("summary", ink)
}

private fun scenes(d: Wrapped.Data, p: WrappedPlus): List<Scene> = buildList {
    var i = 0
    fun ink() = (i++) % Inks.size
    add(Scene.Intro(ink()))
    if (d.pages > 0) {
        // Three answers: yours and two near misses, rounded so none gives itself away.
        val r = { n: Double -> (if (n >= 1000) Math.round(n / 100) * 100 else Math.round(n / 10) * 10).toInt().coerceAtLeast(10) }
        val opts = listOf(d.pages, r(d.pages * 0.62), r(d.pages * 1.55)).distinct().shuffled(java.util.Random(d.pages.toLong()))
        if (opts.size == 3) add(Scene.GuessPages(opts, ink()))
        add(Scene.Pages(ink()))
    }
    if (d.minutes >= 60) add(Scene.Time(ink()))
    if (d.longestStreak >= 2) add(Scene.Streak(ink()))
    if (p.peakHour != null) add(Scene.Clock(ink()))
    if (d.year && d.months.any { it.third > 0 }) add(Scene.Months(ink()))
    if (p.seasons.size >= 2) add(Scene.Seasons(ink()))
    if (d.finished.isNotEmpty()) add(Scene.Finished(ink()))
    if (p.top.size >= 2) add(Scene.Countdown(ink()))
    if (p.mostMarked != null && p.markedChoices.size >= 2) add(Scene.GuessMarked(ink()))
    if (d.passage != null) add(Scene.Passage(ink()))
    if (d.genres.isNotEmpty()) add(Scene.Genres(ink()))
    if (p.era != null) add(Scene.Era(ink()))
    if (d.authors > 0) add(Scene.Authors(ink()))
    if (d.prev != null) add(Scene.Compare(ink()))
    if (p.persona != null) add(Scene.Persona(ink()))
    add(Scene.Outro(ink()))
}

/**
 * The story: scenes advance by themselves (bars along the top), tap right for the next and left for
 * the one before, hold to pause; a guess waits for your answer and the countdown for your taps.
 * Share, post or save the picture of what's showing, or save them all.
 */
@Composable
fun WrappedSheet(state: Snapshot, start: Wrapped.Period = Wrapped.Period.THIS_YEAR, onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var period by remember { mutableStateOf(start) }
    val data = remember(period, state.pagesByDay, state.books) { Wrapped.data(state, period) }
    val plus by produceState<WrappedPlus?>(null, data) { value = null; value = withContext(Dispatchers.Default) { runCatching { WrappedPlus.of(state, data) }.getOrNull() } }
    val list = remember(plus) { plus?.let { scenes(data, it) } }
    // What's shared and saved is the scene itself, as it looks here (4 Dec: the old printed slides
    // went out instead): the coloured card is recorded into a layer and turned into a picture.
    var said by remember { mutableStateOf<String?>(null) }
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    var busy by remember { mutableStateOf(false) }
    // While recording a video, each scene plays by itself: guesses answered after a moment, the
    // countdown turned over one by one. [take] replays the scene from its start.
    var autoplay by remember { mutableStateOf(false) }
    var take by remember { mutableIntStateOf(0) }
    /** How long a scene plays in a video, its animations through and a moment to read. */
    fun playFor(sc: Scene): Long = when (sc) {
        is Scene.Countdown -> 900L + 750L * (plus?.top?.size ?: 3) + 2000L
        is Scene.GuessPages, is Scene.GuessMarked -> 4400L
        is Scene.Passage -> 300L + ((data.passage?.clip?.text?.trim()?.take(420)?.length ?: 100) * 22L).coerceIn(900L, 5000L) + 1800L
        is Scene.Streak -> 3600L
        // The last one: every figure counted up, then a few seconds to take it in.
        is Scene.Outro -> 6500L
        else -> 4000L
    }
    /** Records the scene card as it plays for [ms], frame after frame, into [v] (made from the first frame's size). */
    suspend fun record(into: SceneVideo?, ms: Long, make: (Int, Int) -> SceneVideo): SceneVideo? {
        var v = into
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            val img = runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull()
            if (img != null) { if (v == null) v = make(img.width, img.height); runCatching { v.frame(img) } }
            delay(5)
        }
        return v
    }
    suspend fun snap(): Bitmap? = runCatching {
        val img = layer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888).also { out ->
            android.graphics.Canvas(out).apply { drawColor(android.graphics.Color.rgb(0x1A, 0x12, 0x16)); drawBitmap(img, 0f, 0f, null) }
        }
    }.getOrNull()
    fun withPicture(what: (Bitmap) -> Unit) {
        if (busy) return
        scope.launch { busy = true; val b = snap(); busy = false; if (b != null) what(b) else said = "Couldn't make the picture; try again." }
    }
    var at by remember(list) { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    // A scene that waits (a guess, the countdown) says when it's done.
    val done = remember(list) { mutableStateMapOf<Int, Boolean>() }
    val fill = remember(at, list) { Animatable(0f) }
    LaunchedEffect(at, list, paused, busy, done[at]) {
        val n = list?.size ?: return@LaunchedEffect
        val scene = list.getOrNull(at) ?: return@LaunchedEffect
        if (paused || busy) return@LaunchedEffect
        if (scene.waits && done[at] != true) return@LaunchedEffect
        val ms = if (scene.waits) 3500 else 6500
        fill.animateTo(1f, tween(((1f - fill.value) * ms).toInt().coerceAtLeast(1), easing = LinearEasing))
        if (at < n - 1) at++
    }
    /** Records the scene card as it plays for [ms] into an animated GIF (360 wide, about 12 frames a second). */
    suspend fun recordGif(f: java.io.File, ms: Long): Boolean {
        val frames = kotlinx.coroutines.channels.Channel<Pair<IntArray, Int>>(6)
        var size: Pair<Int, Int>? = null
        val writer = scope.async(Dispatchers.Default) {
            var g: GifWriter? = null
            for ((px, delayMs) in frames) { val (w, h) = size!!; if (g == null) g = GifWriter(f, w, h); g.frame(px, delayMs) }
            g?.finish(); g != null
        }
        try {
            val end = System.currentTimeMillis() + ms
            var last = System.currentTimeMillis()
            while (System.currentTimeMillis() < end) {
                val img = runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                if (img != null) {
                    val gw = 360; val gh = (360f * img.height / img.width).toInt()
                    val px = withContext(Dispatchers.Default) {
                        val soft = img.copy(Bitmap.Config.ARGB_8888, false)
                        val small = Bitmap.createScaledBitmap(soft, gw, gh, true)
                        // The card's rounded corners on the night page, as on screen.
                        val flat = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
                        android.graphics.Canvas(flat).apply { drawColor(android.graphics.Color.rgb(0x1A, 0x12, 0x16)); drawBitmap(small, 0f, 0f, null) }
                        IntArray(gw * gh).also { flat.getPixels(it, 0, gw, 0, 0, gw, gh) }
                    }
                    if (size == null) size = gw to gh
                    val now = System.currentTimeMillis()
                    frames.send(px to (now - last).toInt().coerceIn(40, 200)); last = now
                }
                delay((83 - (System.currentTimeMillis() - last)).coerceAtLeast(1))
            }
        } finally { frames.close() }
        return writer.await()
    }
    /** GIFs run a little shorter than the video's scenes: enough for the animation and a beat. */
    fun gifFor(sc: Scene) = playFor(sc).coerceAtMost(5200L)

    fun saveVideo() {
        val all = list ?: return
        scope.launch {
            // The whole story as one video, every scene playing through by itself.
            val back = at
            busy = true; autoplay = true
            var v: SceneVideo? = null
            val f = SceneVideo.cacheFile(context, "wrapped")
            try {
                for (i in all.indices) {
                    said = "Recording ${i + 1} of ${all.size}…"
                    at = i; take++
                    v = record(v, playFor(all[i]) + if (i > 0) 450L else 0L) { w, h -> SceneVideo(f, w, h) }
                }
                val out = withContext(Dispatchers.IO) { v?.finish() }
                val ok = out != null && withContext(Dispatchers.IO) { SceneVideo.save(context, out) }
                said = if (ok) "Saved the video to Movies/${io.github.prithirajn.readync.Edition.name}" else "Couldn't save the video here; use Share instead."
            } catch (e: Exception) {
                v?.abandon(); said = "Couldn't make the video: ${e.message ?: "something went wrong"}"
            } finally { at = back; autoplay = false; busy = false; take++ }
        }
    }

    /** Every scene as its own looping GIF, saved to Pictures. */
    fun saveGifs(only: Int? = null) {
        val all = list ?: return
        scope.launch {
            val back = at
            busy = true; autoplay = true
            var saved = 0
            val which = only?.let { listOf(it) } ?: all.indices.toList()
            try {
                for ((n, i) in which.withIndex()) {
                    said = if (only != null) "Making the GIF…" else "Making GIF ${n + 1} of ${which.size}…"
                    at = i; take++
                    delay(if (n == 0) 120L else 450L)
                    val f = java.io.File(SceneVideo.cacheFile(context, "wrapped-${i + 1}").path.replace(".mp4", ".gif"))
                    if (recordGif(f, gifFor(all[i])) && withContext(Dispatchers.IO) { GifWriter.save(context, f) }) saved++
                }
                said = when {
                    saved == which.size && only != null -> "Saved the GIF to Pictures/${io.github.prithirajn.readync.Edition.name}"
                    saved == which.size -> "Saved $saved GIFs to Pictures/${io.github.prithirajn.readync.Edition.name}"
                    else -> "Saved $saved of ${which.size} GIFs."
                }
            } catch (e: Exception) {
                said = "Couldn't make the GIFs: ${e.message ?: "something went wrong"}"
            } finally { at = back; autoplay = false; busy = false; take++ }
        }
    }

    /** This scene, played again from its start, as a video or a GIF, to share. */
    fun shareScene(gif: Boolean) {
        val sc = list?.getOrNull(at) ?: return
        scope.launch {
            busy = true; autoplay = true; take++
            said = if (gif) "Making a GIF of this scene…" else "Making a video of this scene…"
            try {
                delay(100)
                if (gif) {
                    val f = java.io.File(SceneVideo.cacheFile(context, "wrapped-scene").path.replace(".mp4", ".gif"))
                    val ok = recordGif(f, gifFor(sc))
                    said = null
                    if (ok) GifWriter.share(context, f, Wrapped.caption(data)) else said = "Couldn't make the GIF."
                } else {
                    val f = SceneVideo.cacheFile(context, "wrapped-scene")
                    var v: SceneVideo? = null
                    try { v = record(null, playFor(sc)) { w, h -> SceneVideo(f, w, h) } } catch (e: Exception) { v?.abandon(); throw e }
                    val out = withContext(Dispatchers.IO) { v?.finish() }
                    said = null
                    if (out != null) SceneVideo.share(context, out, Wrapped.caption(data)) else said = "Couldn't make the video."
                }
            } catch (e: Exception) {
                said = "Couldn't make it: ${e.message ?: "something went wrong"}"
            } finally { autoplay = false; busy = false }
        }
    }
    // The Save and Share choices.
    var menu by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose, properties = FullScreen) {
        DarkGadget {
            val c = Cp.colors
            val scene = list?.getOrNull(at)
            val bg by androidx.compose.animation.animateColorAsState(scene?.let { Inks[it.ink] } ?: Plum, tween(500), label = "bg")
            Box(Modifier.fillMaxSize().background(Plum)) {
                Column(Modifier.fillMaxSize().fullScreenSafe()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconCircleButton(io.github.prithirajn.readync.R.drawable.lucide_x, "Close", onClose, tint = c.text)
                        Spacer(Modifier.width(10.dp))
                        Segmented(Wrapped.Period.entries, period, { when (it) { Wrapped.Period.THIS_MONTH -> "This month"; Wrapped.Period.LAST_MONTH -> "Last month"; Wrapped.Period.THIS_YEAR -> "${LocalDate.now().year}"; Wrapped.Period.LAST_YEAR -> "${LocalDate.now().year - 1}" } }, { period = it }, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(list?.size ?: 1) { i ->
                            Box(
                                Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Cream.copy(alpha = 0.18f))
                                    .drawBehind {
                                        val f = when { i < at -> 1f; i == at -> fill.value; else -> 0f }
                                        drawRoundRect(Cream, size = Size(size.width * f, size.height), cornerRadius = CornerRadius(2.dp.toPx()))
                                    },
                            )
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)
                            .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }
                            .clip(RoundedCornerShape(26.dp)).background(bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            list == null || plus == null -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp), color = Plum, strokeWidth = 2.dp)
                            data.isEmpty -> Text("Nothing read in this stretch yet.", color = Plum, fontSize = 18.sp)
                            else -> {
                                Blobs(at)
                                AnimatedContent(
                                    at.coerceIn(0, list.lastIndex),
                                    transitionSpec = {
                                        val fwd = targetState > initialState
                                        (slideInHorizontally(tween(420, easing = FastOutSlowInEasing)) { w -> if (fwd) w / 3 else -w / 3 } + fadeIn(tween(300))) togetherWith
                                            (slideOutHorizontally(tween(320)) { w -> if (fwd) -w / 4 else w / 4 } + fadeOut(tween(200)))
                                    },
                                    label = "scene",
                                ) { i ->
                                    Box(
                                        Modifier.fillMaxSize().pointerInput(i, list.size) {
                                            detectTapGestures(
                                                onPress = { paused = true; tryAwaitRelease(); paused = false },
                                                onTap = { o ->
                                                    if (busy) return@detectTapGestures
                                                    val sc = list[i]
                                                    // A waiting scene takes its own taps until it's done.
                                                    if (sc.waits && done[i] != true && o.x >= size.width / 3) return@detectTapGestures
                                                    Haptics.tick(view)
                                                    if (o.x < size.width / 3) { if (at > 0) at-- } else if (at < list.lastIndex) at++
                                                },
                                            )
                                        },
                                    ) {
                                        androidx.compose.runtime.key(take) {
                                            SceneView(list[i], data, plus!!, state, autoplay) { done[i] = true; if (!autoplay) Haptics.confirm(view) }
                                        }
                                    }
                                }
                                // Signed at the foot, so a shared picture says where it's from.
                                Text("${data.short} · made with ${io.github.prithirajn.readync.Edition.name}", style = Body.copy(fontSize = 11.sp), color = Plum.copy(alpha = 0.55f), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                            }
                        }
                    }
                    said?.let { AnimatedQuiet(it, Modifier.padding(horizontal = 16.dp), color = c.textMid) }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val ready = list != null && plus != null && !data.isEmpty && !busy
                        BigButton("Save", { menu = "save" }, Modifier.weight(1f), filled = false, enabled = ready, busy = busy && said?.contains(" of ") == true)
                        BigButton("Threads", {
                            withPicture { said = when (QuoteCard.postToThreads(context, it, Wrapped.caption(data))) { "app" -> "Opened in Threads"; "web" -> "Threads opened in the browser"; else -> "Couldn't open Threads" } }
                        }, Modifier.weight(1f), look = KeyKind.INK, enabled = ready)
                        BigButton("X", { withPicture { said = XPost.said(XPost.pictures(context, listOf(it), Wrapped.caption(data)), "this slide") } }, Modifier.weight(0.6f), look = KeyKind.INK, enabled = ready)
                        BigButton("Share", { menu = "share" }, Modifier.weight(1f), enabled = ready, busy = busy && said?.startsWith("Making") == true)
                    }
                    menu?.let { m ->
                        PlainSheet(if (m == "save") "Save" else "Share", { menu = null }) {
                            val options = if (m == "save") listOf(
                                Triple("The whole story, as a video", "One video of every scene playing through (about ${((list?.sumOf { playFor(it) } ?: 0L) / 1000)} seconds), to Movies") { saveVideo() },
                                Triple("Every scene, as GIFs", "${list?.size ?: 0} looping GIFs, one per scene, to Pictures") { saveGifs() },
                                Triple("This scene, as a GIF", "Just the one showing now") { saveGifs(only = at) },
                                Triple("This scene, as a picture", "A still of it as it is now") { withPicture { said = if (QuoteCard.save(context, it)) "Saved the picture to Pictures" else "Couldn't save here." } },
                            ) else listOf(
                                Triple("Video", "This scene, playing from its start") { shareScene(gif = false) },
                                Triple("GIF", "This scene, looping") { shareScene(gif = true) },
                                Triple("Picture", "A still of it as it is now") { withPicture { runCatching { QuoteCard.share(context, it, Wrapped.caption(data)) } } },
                            )
                            for ((t, l, go) in options) {
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), pressedScale = 0.98f, onClickLabel = t) { menu = null; go() }.padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(t, style = io.github.prithirajn.readync.ui.theme.CpType.bodyStrong, color = Cp.colors.text)
                                        Quiet(l)
                                    }
                                }
                                RowDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Big soft shapes drifting behind each scene, a different arrangement per scene. */
@Composable
private fun Blobs(seed: Int) {
    val t = rememberInfiniteTransition(label = "blobs")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "blobA")
    Canvas(Modifier.fillMaxSize()) {
        val r = java.util.Random(seed * 31L + 7)
        repeat(3) { k ->
            val cx = size.width * (0.15f + r.nextFloat() * 0.7f) + kotlin.math.sin((a + k) * 3.1f) * size.width * 0.08f
            val cy = size.height * (0.1f + r.nextFloat() * 0.8f) + kotlin.math.cos((a + k) * 2.3f) * size.height * 0.05f
            drawCircle(Color.White.copy(alpha = 0.09f + 0.04f * k), radius = size.minDimension * (0.22f + r.nextFloat() * 0.25f), center = Offset(cx, cy))
        }
        // A fine dot grain, as on the app's paper.
        val step = 14.dp.toPx(); var y = 0f
        while (y < size.height) { var x = 0f; while (x < size.width) { drawCircle(Plum.copy(alpha = 0.07f), 1.2f, Offset(x, y)); x += step }; y += step }
    }
}

/** 0 → 1 as a scene comes in, for its entrances. */
@Composable
private fun rememberAppear(delayMs: Int = 0, durationMs: Int = 900): Float {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(delayMs.toLong()); a.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing)) }
    return a.value
}

@Composable
private fun CountUp(target: Int, style: TextStyle, color: Color = Plum, delayMs: Int = 200, modifier: Modifier = Modifier, plain: Boolean = false) {
    val a = remember(target) { Animatable(0f) }
    LaunchedEffect(target) { delay(delayMs.toLong()); a.animateTo(1f, tween(1600, easing = FastOutSlowInEasing)) }
    val v = Math.round(target * a.value)
    Text(if (plain) v.toString() else num(v), style = style, color = color, modifier = modifier, maxLines = 1)
}

private val Kicker = TextStyle(fontSize = 13.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold)
private val Huge = TextStyle(fontFamily = Figures, fontSize = 96.sp, lineHeight = 96.sp)
private val Head = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 42.sp)
private val Body = TextStyle(fontSize = 17.sp, lineHeight = 23.sp)

@Composable
private fun SceneColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 30.dp), verticalArrangement = Arrangement.Center, content = content)
}

@Composable
private fun KickerText(t: String) = Text(t.uppercase(), style = Kicker, color = Plum.copy(alpha = 0.7f))

/** Text that rises into place, [i]-th in a sequence. */
@Composable
private fun Rise(i: Int = 0, content: @Composable () -> Unit) {
    val a = rememberAppear(120 * i, 700)
    Box(Modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 60f }) { content() }
}

@Composable
private fun Cover(b: Book, w: Int, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(6.dp)).border(2.dp, Plum, RoundedCornerShape(6.dp))) { BookCover(b.coverUrl, b.displayTitle, w.dp, (w * 1.5f).dp) }
}

@Composable
private fun SceneView(sc: Scene, d: Wrapped.Data, p: WrappedPlus, s: Snapshot, autoplay: Boolean, onDone: () -> Unit) {
    when (sc) {
        is Scene.Intro -> SceneColumn {
            val a = rememberAppear(0, 1100)
            Rise(0) { KickerText(d.short) }
            Spacer(Modifier.height(10.dp))
            // The title drops in word by word.
            d.title.split(' ').forEachIndexed { i, w ->
                val k = rememberAppear(150 + i * 140, 600)
                Text(w, style = Head.copy(fontSize = 44.sp, lineHeight = 44.sp), color = Plum, modifier = Modifier.graphicsLayer { alpha = k; translationY = (1f - k) * -80f; rotationZ = (1f - k) * (if (i % 2 == 0) -6f else 6f) })
            }
            Spacer(Modifier.height(28.dp))
            val pile = d.finished.takeLast(5).ifEmpty { s.books.values.sortedByDescending { it.timestamp }.take(3) }
            Box(Modifier.fillMaxWidth().height(220.dp)) {
                pile.forEachIndexed { i, b ->
                    val k = rememberAppear(500 + i * 160, 700)
                    Cover(b, 88, Modifier.align(Alignment.Center).graphicsLayer {
                        translationX = (i - (pile.size - 1) / 2f) * 54.dp.toPx() * k
                        translationY = (1f - k) * 600f
                        rotationZ = (i - (pile.size - 1) / 2f) * 7f * k
                        alpha = k
                    })
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Tap to begin", style = Body, color = Plum.copy(alpha = if (autoplay) 0f else 0.6f * a), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }

        is Scene.GuessPages -> SceneColumn {
            var picked by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(autoplay) { if (autoplay) { delay(1600); picked = d.pages } }
            Rise(0) { KickerText("Quick guess") }
            Rise(1) { Text("How many pages do you think you read?", style = Head, color = Plum) }
            Spacer(Modifier.height(24.dp))
            sc.options.forEachIndexed { i, o ->
                val right = o == d.pages
                val show = picked != null
                Rise(2 + i) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(40.dp))
                            .background(if (show && right) Plum else if (show && picked == o) Plum.copy(alpha = 0.25f) else Cream.copy(alpha = 0.55f))
                            .border(2.dp, Plum, RoundedCornerShape(40.dp))
                            .pointerInput(o) { detectTapGestures { if (picked == null) { picked = o; onDone() } } }
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(num(o) + if (show && right) "  ✓" else "", style = Body.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp), color = if (show && right) Cream else Plum) }
                }
            }
            picked?.let { pk ->
                Spacer(Modifier.height(16.dp))
                Rise(0) { Text(if (pk == d.pages) "Spot on. You know yourself." else if (pk < d.pages) "More than you thought: ${num(d.pages)}." else "A little less: ${num(d.pages)}. Still lovely.", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum) }
            }
        }

        is Scene.Pages -> SceneColumn {
            Rise(0) { KickerText("You read") }
            CountUp(d.pages, Huge.copy(fontSize = 104.sp, lineHeight = 104.sp))
            Rise(1) { Text("pages", style = Head.copy(fontStyle = FontStyle.Italic), color = Plum) }
            Spacer(Modifier.height(10.dp))
            Rise(2) { Text(listOfNotNull("on ${d.readingDays} days", (d.pages / d.days.size.coerceAtLeast(1)).takeIf { it > 0 }?.let { "$it a day on average" }).joinToString(" · "), style = Body, color = Plum.copy(alpha = 0.75f)) }
            Spacer(Modifier.height(22.dp))
            // A bar per day (per week over a year), growing in from the left.
            val bars = if (d.year) d.days.chunked(7).map { w -> w.sumOf { it.second } } else d.days.map { it.second }
            val max = (bars.maxOrNull() ?: 1).coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                bars.forEachIndexed { i, v ->
                    val k = rememberAppear(300 + i * (900 / bars.size.coerceAtLeast(1)), 500)
                    Box(Modifier.weight(1f).fillMaxHeight((if (v == 0) 0.03f else v / max.toFloat()) * k).clip(RoundedCornerShape(2.dp)).background(if (v == max) Plum else Plum.copy(alpha = 0.45f)))
                }
            }
            d.bestDay?.let { (dd, pg) ->
                Spacer(Modifier.height(10.dp))
                Rise(3) { Text("Biggest day: ${dd.dayOfWeek.getDisplayName(DateStyle.FULL, Locale.getDefault())} ${dd.dayOfMonth} ${dd.month.getDisplayName(DateStyle.SHORT, Locale.getDefault())}, $pg pages", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum) }
            }
        }

        is Scene.Time -> SceneColumn {
            val h = Math.round(d.minutes / 60.0).toInt()
            Rise(0) { KickerText("Time with a book") }
            CountUp(h, Huge)
            Rise(1) { Text("hours of reading", style = Head, color = Plum) }
            Spacer(Modifier.height(18.dp))
            val films = h * 60 / 120
            Rise(2) { Text("That's ${if (h >= 24) "${h / 24} full day${if (h >= 48) "s" else ""} and ${h % 24} hours" else "$h hours"}, or about $films films' worth of time spent in pages instead.", style = Body, color = Plum.copy(alpha = 0.8f)) }
        }

        is Scene.Streak -> SceneColumn {
            Rise(0) { KickerText("Longest streak") }
            CountUp(d.longestStreak, Huge)
            Rise(1) { Text("days in a row", style = Head, color = Plum) }
            Spacer(Modifier.height(20.dp))
            // A light for each day, coming on one after another.
            val n = d.longestStreak.coerceAtMost(49)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in 0 until (n + 6) / 7) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (col in 0 until 7) {
                        val idx = row * 7 + col
                        if (idx >= n) break
                        val k = rememberAppear(300 + idx * 45, 260)
                        Box(Modifier.size(28.dp).graphicsLayer { scaleX = 0.4f + 0.6f * k; scaleY = 0.4f + 0.6f * k }.clip(CircleShape).background(Plum.copy(alpha = 0.2f + 0.8f * k)))
                    }
                }
            }
            d.favouriteDay?.let { fd -> Spacer(Modifier.height(22.dp)); Rise(3) { Text("And ${fd.getDisplayName(DateStyle.FULL, Locale.getDefault())}s were your reading day.", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum) } }
        }

        is Scene.Clock -> SceneColumn {
            val peak = p.peakHour ?: 0
            Rise(0) { KickerText("Your reading clock") }
            val label = java.time.LocalTime.of(peak, 0).format(java.time.format.DateTimeFormatter.ofPattern("h a"))
            Rise(1) { Text("You read most around $label", style = Head, color = Plum) }
            Spacer(Modifier.height(18.dp))
            val hours = p.hours ?: List(24) { 0 }
            val mx = (hours.maxOrNull() ?: 1).coerceAtLeast(1)
            val k = rememberAppear(200, 1400)
            Canvas(Modifier.fillMaxWidth().height(240.dp)) {
                val c = Offset(size.width / 2, size.height / 2); val r0 = size.minDimension * 0.18f; val r1 = size.minDimension * 0.48f
                for (h in 0 until 24) {
                    val ang = Math.toRadians((h * 15.0) - 90.0)
                    val len = r0 + (r1 - r0) * (hours[h] / mx.toFloat()) * k
                    val dir = Offset(kotlin.math.cos(ang).toFloat(), kotlin.math.sin(ang).toFloat())
                    drawLine(if (h == peak) Plum else Plum.copy(alpha = 0.4f), c + dir * r0, c + dir * len.coerceAtLeast(r0 + 4f), strokeWidth = 7.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
                drawCircle(Plum, r0 * 0.5f, c)
            }
            p.nightShare?.let { n -> Rise(3) { Text(if (n >= 40) "A night owl: $n% after 9 pm." else if (peak in 5..10) "An early bird, mostly before the day starts." else "$n% of it after 9 pm.", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum) } }
        }

        is Scene.Months -> SceneColumn {
            val best = d.months.maxByOrNull { it.third }
            Rise(0) { KickerText("Month by month") }
            best?.let { (m, b, pg) -> Rise(1) { Text("${java.time.Month.of(m).getDisplayName(DateStyle.FULL, Locale.getDefault())} was your big one", style = Head, color = Plum) }; Rise(2) { Text("${num(pg)} pages" + if (b > 0) ", $b book${if (b == 1) "" else "s"}" else "", style = Body, color = Plum.copy(alpha = 0.8f)) } }
            Spacer(Modifier.height(22.dp))
            val mx = d.months.maxOf { it.third }.coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(200.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
                d.months.forEachIndexed { i, (m, b, pg) ->
                    val k = rememberAppear(300 + i * 90, 700)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (b > 0) Text("$b", style = Body.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Plum.copy(alpha = k))
                        Box(Modifier.fillMaxWidth().height((170f * (pg / mx.toFloat()) * k).dp.coerceAtLeast(3.dp)).clip(RoundedCornerShape(4.dp)).background(if (m == best?.first) Plum else Plum.copy(alpha = 0.4f)))
                        Text(java.time.Month.of(m).getDisplayName(DateStyle.NARROW, Locale.getDefault()), style = Body.copy(fontSize = 12.sp), color = Plum)
                    }
                }
            }
        }

        is Scene.Seasons -> SceneColumn {
            Rise(0) { KickerText("Your year in seasons") }
            Rise(1) { Text("Every season had its story", style = Head, color = Plum) }
            Spacer(Modifier.height(16.dp))
            p.seasons.forEachIndexed { i, se ->
                Rise(2 + i) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(Cream.copy(alpha = 0.45f)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        se.book?.let { Cover(it, 44) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(se.name, style = Body.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp), color = Plum)
                            Text(listOfNotNull(se.genre, "${se.books} book${if (se.books == 1) "" else "s"}").joinToString(" · "), style = Body.copy(fontSize = 14.sp), color = Plum.copy(alpha = 0.8f))
                            se.book?.let { Text(it.displayTitle, style = Body.copy(fontSize = 14.sp, fontStyle = FontStyle.Italic), color = Plum, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }

        is Scene.Finished -> SceneColumn {
            Rise(0) { KickerText("You finished") }
            Row(verticalAlignment = Alignment.Bottom) {
                CountUp(d.finished.size, Huge)
                Spacer(Modifier.width(10.dp))
                Rise(1) { Text("book${if (d.finished.size == 1) "" else "s"}", style = Head, color = Plum, modifier = Modifier.padding(bottom = 14.dp)) }
            }
            Spacer(Modifier.height(16.dp))
            // Covers raining in, in a grid.
            val shown = d.finished.takeLast(if (d.year) 15 else 9)
            val cols = if (shown.size <= 4) 2 else if (shown.size <= 9) 3 else 5
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.chunked(cols).forEachIndexed { r, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEachIndexed { cIdx, b ->
                            val k = rememberAppear(250 + (r * cols + cIdx) * 90, 500)
                            Cover(b, if (cols == 2) 110 else if (cols == 3) 84 else 52, Modifier.graphicsLayer { alpha = k; translationY = (1f - k) * -300f; rotationZ = (1f - k) * 20f })
                        }
                    }
                }
            }
            if (d.finished.size > shown.size) Text("and ${d.finished.size - shown.size} more", style = Body, color = Plum.copy(alpha = 0.7f), modifier = Modifier.padding(top = 8.dp))
        }

        is Scene.Countdown -> {
            // Your top books, from the bottom up: each tap turns the next one over.
            val list = p.top.reversed()
            var shown by remember { mutableIntStateOf(0) }
            LaunchedEffect(autoplay) { if (autoplay) { delay(900); while (shown < list.size) { shown++; delay(750) } } }
            LaunchedEffect(shown) { if (shown >= list.size) onDone() }
            SceneColumn {
                KickerText("Your top ${list.size}")
                Text(if (shown >= list.size) "Your book of the stretch" else if (autoplay) "Counting down…" else "Tap to reveal #${list.size - shown}", style = Head.copy(fontSize = 32.sp), color = Plum)
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().weight(1f).pointerInput(shown) { detectTapGestures { if (shown < list.size) shown++ } }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEachIndexed { i, b ->
                            val rank = list.size - i
                            val open = i < shown
                            val flip by androidx.compose.animation.core.animateFloatAsState(if (open) 0f else 180f, spring(dampingRatio = 0.7f, stiffness = 220f), label = "flip")
                            Row(
                                Modifier.fillMaxWidth().graphicsLayer { rotationX = flip; cameraDistance = 16 * density }
                                    .clip(RoundedCornerShape(14.dp)).background(if (rank == 1 && open) Plum else Cream.copy(alpha = 0.5f)).padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Past half way the card shows its back: drawn the right way up again.
                                val back = flip >= 90f
                                Text("#$rank", style = Huge.copy(fontSize = 30.sp, lineHeight = 30.sp), color = if (rank == 1 && open) Cream else Plum, modifier = Modifier.width(52.dp).graphicsLayer { rotationX = if (back) 180f else 0f })
                                if (!back) {
                                    Cover(b, 34)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(b.displayTitle, style = Body.copy(fontWeight = FontWeight.Bold), color = if (rank == 1) Cream else Plum, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(listOfNotNull(b.author, b.rating?.let { starsWithNumber(it) }).joinToString(" · "), style = Body.copy(fontSize = 13.sp), color = (if (rank == 1) Cream else Plum).copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                } else Text("?", style = Head, color = Plum.copy(alpha = 0.5f), modifier = Modifier.graphicsLayer { rotationX = 180f })
                            }
                        }
                    }
                }
            }
        }

        is Scene.GuessMarked -> SceneColumn {
            val most = p.mostMarked!!
            var picked by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(autoplay) { if (autoplay) { delay(1600); picked = most.first.document } }
            Rise(0) { KickerText("Another guess") }
            Rise(1) { Text("Which book did you highlight the most?", style = Head, color = Plum) }
            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                p.markedChoices.forEachIndexed { i, b ->
                    val right = b.document == most.first.document
                    val show = picked != null
                    val k = rememberAppear(300 + i * 150, 600)
                    val scale by androidx.compose.animation.core.animateFloatAsState(if (show && right) 1.12f else if (show) 0.86f else 1f, spring(dampingRatio = 0.5f), label = "pick")
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.graphicsLayer { alpha = k * (if (show && !right) 0.45f else 1f); scaleX = scale; scaleY = scale }
                        .pointerInput(b.document) { detectTapGestures { if (picked == null) { picked = b.document; onDone() } } }) {
                        Cover(b, 90)
                        if (show && right) Text("${most.second} highlights", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            picked?.let { pk -> Spacer(Modifier.height(18.dp)); Rise(0) { Text(if (pk == most.first.document) "Yes! ${most.first.displayTitle} had you reaching for the highlighter." else "It was ${most.first.displayTitle}, with ${most.second} passages marked.", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum) } }
        }

        is Scene.Passage -> {
            val item = d.passage!!
            val b = s.books[item.clip.document]
            SceneColumn {
                Rise(0) { KickerText(if (d.year) "Your passage of the year" else "Your passage of the month") }
                Spacer(Modifier.height(12.dp))
                // Typed out, a few letters at a time.
                val text = item.clip.text.trim().take(420)
                val k = rememberAppear(300, (text.length * 22).coerceIn(900, 5000))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Cream).padding(20.dp)) {
                    Column {
                        Text("“", style = Head.copy(fontSize = 72.sp, lineHeight = 60.sp), color = Plum.copy(alpha = 0.3f))
                        Text(text.take((text.length * k).toInt()), style = TextStyle(fontFamily = Display, fontSize = 21.sp, lineHeight = 29.sp), color = Plum)
                        item.clip.note?.takeIf { it.isNotBlank() }?.let { Text(it.trim(), style = Body.copy(fontStyle = FontStyle.Italic), color = Plum.copy(alpha = 0.7f * k), modifier = Modifier.padding(top = 10.dp)) }
                        b?.let { Text("— ${it.displayTitle}", style = Body.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp), color = Plum.copy(alpha = k), modifier = Modifier.padding(top = 12.dp)) }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Rise(2) { Text("${num(d.highlights)} passages highlighted in all.", style = Body, color = Plum.copy(alpha = 0.8f)) }
            }
        }

        is Scene.Genres -> SceneColumn {
            Rise(0) { KickerText("What you couldn't put down") }
            Rise(1) { Text(d.genres.first().first, style = Head.copy(fontSize = 50.sp, lineHeight = 52.sp), color = Plum) }
            Spacer(Modifier.height(18.dp))
            val mx = d.genres.first().second.coerceAtLeast(1)
            d.genres.forEachIndexed { i, (g, n) ->
                val k = rememberAppear(300 + i * 140, 700)
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(40.dp)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth((n / mx.toFloat()) * k).clip(RoundedCornerShape(20.dp)).background(if (i == 0) Plum else Plum.copy(alpha = 0.35f)))
                    Text("$g · $n", style = Body.copy(fontWeight = FontWeight.Bold), color = if (i == 0) Cream else Plum, modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp))
                }
            }
            if (d.moods.isNotEmpty()) { Spacer(Modifier.height(14.dp)); Rise(6) { Text("Moods: " + d.moods.joinToString(", ") { it.first.lowercase() }, style = Body, color = Plum) } }
            d.pace?.let { Rise(7) { Text("Pace: $it", style = Body, color = Plum.copy(alpha = 0.8f)) } }
        }

        is Scene.Era -> SceneColumn {
            val e = p.era!!
            Rise(0) { KickerText("Your reading era") }
            CountUp(e.avgYear, Huge, delayMs = 100, plain = true)
            Rise(1) { Text("the average year your books came out", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum) }
            Spacer(Modifier.height(18.dp))
            Rise(2) { Text(if (e.share >= 50) "Mostly fresh off the press: ${e.share}% from the last two years." else if (e.avgYear < 1990) "An old soul: classics and backlist suit you." else "A backlist browser, picking from across the years.", style = Body, color = Plum) }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((label, pair) in listOf("Oldest" to e.oldest, "Newest" to e.newest)) Rise(3) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label.uppercase(), style = Kicker, color = Plum.copy(alpha = 0.7f))
                        Cover(pair.first, 80, Modifier.padding(vertical = 6.dp))
                        Text("${pair.second}", style = Huge.copy(fontSize = 26.sp, lineHeight = 26.sp), color = Plum)
                    }
                }
            }
        }

        is Scene.Authors -> SceneColumn {
            Rise(0) { KickerText("New to you") }
            CountUp(d.newAuthors.size, Huge)
            Rise(1) { Text("new author${if (d.newAuthors.size == 1) "" else "s"}, of ${d.authors} you read", style = Head.copy(fontSize = 30.sp, lineHeight = 34.sp), color = Plum) }
            Spacer(Modifier.height(16.dp))
            d.newAuthors.take(6).forEachIndexed { i, a -> Rise(2 + i) { Text(a, style = Body.copy(fontWeight = FontWeight.Bold, fontSize = 19.sp), color = Plum) } }
            d.topAuthor?.let { (a, n) -> Spacer(Modifier.height(16.dp)); Rise(9) { Text("Most read: $a, $n books", style = Body, color = Plum.copy(alpha = 0.8f)) } }
        }

        is Scene.Compare -> SceneColumn {
            val pr = d.prev!!
            Rise(0) { KickerText("Against ${pr.label}") }
            Rise(1) { Text(if (d.pages >= pr.pages) "You read more" else "A quieter stretch", style = Head, color = Plum) }
            Spacer(Modifier.height(18.dp))
            listOf(Triple("Books", d.finished.size, pr.books), Triple("Pages", d.pages, pr.pages), Triple("Hours", Math.round(d.minutes / 60.0).toInt(), Math.round(pr.minutes / 60.0).toInt()), Triple("Highlights", d.highlights, pr.highlights))
                .filter { it.second > 0 || it.third > 0 }.forEachIndexed { i, (k, now, before) ->
                    Rise(2 + i) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(k, style = Body.copy(fontWeight = FontWeight.Bold), color = Plum, modifier = Modifier.weight(1f))
                            Text(num(before), style = Body, color = Plum.copy(alpha = 0.6f))
                            Text("  →  ", style = Body, color = Plum.copy(alpha = 0.6f))
                            Text(num(now), style = Huge.copy(fontSize = 30.sp, lineHeight = 30.sp), color = Plum)
                        }
                    }
                }
        }

        is Scene.Persona -> SceneColumn {
            val (name, line) = p.persona!!
            Rise(0) { KickerText("Your reader type") }
            val k = rememberAppear(300, 900)
            // The name stamped on, slightly crooked.
            Box(Modifier.padding(vertical = 18.dp).graphicsLayer { scaleX = 1.6f - 0.6f * k; scaleY = 1.6f - 0.6f * k; alpha = k; rotationZ = -4f }
                .border(4.dp, Plum, RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 14.dp)) {
                Text(name, style = Head.copy(fontSize = 38.sp, lineHeight = 40.sp), color = Plum)
            }
            Rise(3) { Text(line, style = TextStyle(fontFamily = Display, fontSize = 20.sp, lineHeight = 27.sp, fontStyle = FontStyle.Italic), color = Plum) }
        }

        is Scene.Outro -> SceneColumn {
            Rise(0) { KickerText(d.short) }
            Rise(1) { Text("That was your reading", style = Head, color = Plum) }
            Spacer(Modifier.height(18.dp))
            val cells = listOf("Pages" to d.pages, "Books" to d.finished.size, "Days" to d.readingDays, "Streak" to d.longestStreak, "Highlights" to d.highlights, "Hours" to Math.round(d.minutes / 60.0).toInt())
            cells.chunked(2).forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    row.forEachIndexed { cI, (k, v) ->
                        Column(Modifier.weight(1f)) {
                            Text(k.uppercase(), style = Kicker, color = Plum.copy(alpha = 0.7f))
                            CountUp(v, Huge.copy(fontSize = 44.sp, lineHeight = 46.sp), delayMs = 150 + (r * 2 + cI) * 120)
                        }
                    }
                }
            }
            p.top.firstOrNull()?.let { b ->
                Spacer(Modifier.height(10.dp))
                Rise(4) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Cover(b, 40); Spacer(Modifier.width(10.dp))
                        Column { Text("BOOK OF THE ${if (d.year) "YEAR" else "MONTH"}", style = Kicker, color = Plum.copy(alpha = 0.7f)); Text(b.displayTitle, style = Body.copy(fontWeight = FontWeight.Bold), color = Plum, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
            p.persona?.let { Rise(5) { Text("Reader type: ${it.first}", style = Body.copy(fontWeight = FontWeight.Bold), color = Plum, modifier = Modifier.padding(top = 10.dp)) } }
            Spacer(Modifier.height(14.dp))
            Rise(6) { Text("Share it below.", style = Body, color = Plum.copy(alpha = 0.7f)) }
        }
    }
}
