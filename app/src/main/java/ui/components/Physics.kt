package io.github.prithirajn.readync.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/*
 * Small physical behaviours, in the spirit of the Library's ribbon: things that can be held, that
 * lift and tilt and land, and that you can feel through the phone (Haptics' finer effects). Each
 * stays still when the phone's animations are off, and is felt only when touch feedback is on.
 */

/**
 * Hold it and it lifts off the page: it grows a little, casts a deeper shadow, and tilts toward
 * your finger as you move it around, with a grain of texture as it turns. Let go and it drops back
 * with a soft landing you can feel. A tap still reaches whatever it sits in; once lifted, the
 * gesture is its own (so letting go doesn't also open the row).
 */
fun Modifier.liftable(maxTilt: Float = 14f, lift: Float = 1.1f): Modifier = composed {
    val view = LocalView.current
    val animate = LocalAnimationsOn.current
    val scale = remember { Animatable(1f) }
    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }
    val shadow = remember { Animatable(0f) }
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    this
        .pointerInput(animate) {
            if (!animate) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // Up, or taken by a scroll, before the hold: a tap or a scroll, not ours.
                val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(); Unit }
                if (early != null) return@awaitEachGesture
                Haptics.rise(view, 0.45f)
                scope.launch { scale.animateTo(lift, spring(dampingRatio = 0.5f, stiffness = 500f)) }
                scope.launch { shadow.animateTo(1f, tween(160)) }
                var lastAngle = 0f
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)
                var at = down.position
                while (true) {
                    val e = awaitPointerEvent()
                    val ch = e.changes.firstOrNull { it.id == down.id } ?: e.changes.first()
                    e.changes.forEach { it.consume() }
                    if (!ch.pressed) break
                    at = ch.position
                    // Tilt toward the finger: from the middle, up to maxTilt at the edges.
                    val tx = (((at.y / h) - 0.5f) * -2f).coerceIn(-1.2f, 1.2f) * maxTilt
                    val ty = (((at.x / w) - 0.5f) * 2f).coerceIn(-1.2f, 1.2f) * maxTilt
                    scope.launch { tiltX.animateTo(tx, spring(dampingRatio = 0.8f, stiffness = 900f)) }
                    scope.launch { tiltY.animateTo(ty, spring(dampingRatio = 0.8f, stiffness = 900f)) }
                    // A grain each few degrees it turns, firmer the further over it leans.
                    val angle = abs(tx) + abs(ty)
                    if (abs(angle - lastAngle) > 3f) {
                        Haptics.texture(view, 0.12f + 0.4f * (angle / (2 * maxTilt)).coerceIn(0f, 1f))
                        lastAngle = angle
                    }
                }
                Haptics.thud(view, 0.32f)
                scope.launch { scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 420f)) }
                scope.launch { tiltX.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 300f)) }
                scope.launch { tiltY.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 300f)) }
                scope.launch { shadow.animateTo(0f, tween(260)) }
            }
        }
        .graphicsLayer {
            scaleX = scale.value; scaleY = scale.value
            rotationX = tiltX.value; rotationY = tiltY.value
            cameraDistance = 10f * density
            shadowElevation = shadow.value * 18.dp.toPx()
            transformOrigin = TransformOrigin.Center
        }
}

/**
 * Comes in after the ones before it: fades up from a little smaller and lower, [index] × 35 ms
 * after it first appears. For a row of buttons opening, so they arrive one after another.
 */
fun Modifier.staggerIn(index: Int): Modifier = composed {
    val animate = LocalAnimationsOn.current
    val t = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        kotlinx.coroutines.delay(index * 35L)
        t.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 520f))
    }
    graphicsLayer {
        val v = t.value
        alpha = v.coerceIn(0f, 1f)
        val s = 0.82f + 0.18f * v
        scaleX = s; scaleY = s
        translationY = (1f - v) * 8.dp.toPx()
    }
}

private object StampClock { var last = 0L }

/**
 * Stamped onto the page: it comes down from big and askew, lands with a little bounce, and (once
 * every half second at most, so a page of them isn't a drumroll) is felt landing.
 */
fun Modifier.stampIn(play: Boolean): Modifier = composed {
    val view = LocalView.current
    val animate = LocalAnimationsOn.current && play
    val t = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        t.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 650f)) {
            // Felt the moment it touches down, not after it settles.
            if (value >= 0.98f && velocity > 0f) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - StampClock.last > 500) { StampClock.last = now; Haptics.stamp(view) }
            }
        }
    }
    graphicsLayer {
        val v = t.value
        alpha = (v * 2f).coerceIn(0f, 1f)
        val s = 1.9f - 0.9f * v
        scaleX = s; scaleY = s
        rotationZ = -14f + 10f * v
    }
}

/**
 * A list you can feel the ends of: flung into its top or bottom, it gives a bump as hard as it
 * hit. Put it on the list itself (Modifier.nestedScroll goes inside).
 */
fun Modifier.edgeBump(): Modifier = composed {
    val view = LocalView.current
    val connection = remember {
        object : NestedScrollConnection {
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // Speed left over after the list stopped: it hit an end at that speed.
                if (abs(available.y) > 600f) Haptics.bump(view, (abs(available.y) / 9000f).coerceIn(0f, 1f))
                return Velocity.Zero
            }
        }
    }
    nestedScroll(connection)
}

/**
 * Pull past the top of a list to do something (look for new releases): the list stretches down
 * with a rubber band's give, a grain of texture every few dp that firms up as it nears the point,
 * a rise when it's far enough, and a firm click when let go there. [progress] (0 to past 1) is how
 * far, for drawing what's being pulled.
 */
@Stable
class PullToAct internal constructor(private val threshold: Float, private val view: android.view.View, private val scope: kotlinx.coroutines.CoroutineScope) {
    var offset by mutableFloatStateOf(0f)
        private set
    var armed by mutableStateOf(false)
        private set
    val progress: Float get() = offset / threshold
    internal var onAct: () -> Unit = {}
    /** When the page was last pulled far enough and let go (ms), to tell a pulled sync from one that started by itself. */
    var actedAt by androidx.compose.runtime.mutableLongStateOf(0L)
        private set
    private var lastGrain = 0f
    private val settle = Animatable(0f)

    private fun pullBy(dy: Float): Float {
        val before = offset
        // Each dp further takes more: a band that tightens toward twice its point.
        val give = (1f - (offset / (threshold * 2.2f))).coerceIn(0.08f, 1f)
        offset = (offset + dy * 0.55f * give).coerceIn(0f, threshold * 2.2f)
        if (abs(offset - lastGrain) > threshold / 9f) {
            Haptics.texture(view, 0.1f + 0.45f * progress.coerceIn(0f, 1f))
            lastGrain = offset
        }
        val nowArmed = offset >= threshold
        if (nowArmed != armed) {
            armed = nowArmed
            if (nowArmed) Haptics.rise(view, 0.6f) else Haptics.fall(view, 0.3f)
        }
        return offset - before
    }

    private fun letGo() {
        val act = armed
        armed = false
        if (act) { Haptics.done(view, 0.85f); actedAt = System.currentTimeMillis(); onAct() }
        val from = offset
        scope.launch {
            settle.snapTo(from)
            settle.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) { offset = value }
            lastGrain = 0f
        }
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // Pushing back up while stretched: the stretch gives way first.
            if (offset > 0f && available.y < 0f && source == NestedScrollSource.UserInput) {
                val before = offset
                offset = (offset + available.y * 0.8f).coerceAtLeast(0f)
                if (offset < threshold && armed) { armed = false; Haptics.fall(view, 0.3f) }
                return Offset(0f, offset - before)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // Dragging down at the top: what the list couldn't use stretches it.
            if (available.y > 0f && source == NestedScrollSource.UserInput) { pullBy(available.y); return Offset(0f, available.y) }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (offset > 0f) { letGo(); return available }
            return Velocity.Zero
        }
    }
}

/** A [PullToAct] that, pulled [threshold] dp and let go, does [onAct]. */
@Composable
fun rememberPullToAct(threshold: Float = 96f, onAct: () -> Unit): PullToAct {
    val view = LocalView.current
    val px = with(LocalDensity.current) { threshold.dp.toPx() }
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val state = remember(px) { PullToAct(px, view, scope) }
    state.onAct = onAct
    return state
}

/**
 * A page you can pull down to do something (sync, look again, bring the news in): [content] gets
 * the modifier for its list (it carries the stretch), and a shelf of books fills in above it as far
 * as the page has come ([PullShelf]), with a line saying what letting go will do. While [busy], the
 * shelf stays and a wave runs along its books.
 */
@Composable
fun PullFrame(
    pull: PullToAct,
    busy: Boolean,
    idle: String,
    armed: String,
    working: String,
    content: @Composable (Modifier) -> Unit,
) {
    // While it works, the page stays down far enough for the shelf and its words to sit above the
    // heading (it slid back to the top before, and the ribbon hung over "Good afternoon").
    val density = LocalDensity.current
    // Only work you pulled for holds the page down under the ribbon. Work that started by itself
    // (a sync on opening, the news coming in) used to hold every page 86 dp down for as long as it
    // ran (minutes, on Discover), and the page jumped up when it ended: that shows as a thin line instead.
    // Also a pull while the work is already going (a sync started on another tab, or by itself):
    // that pull holds the shelf too, until the work ends. It used to spring straight back up there,
    // since only the work starting was watched (4 Dec: "stays on Library, disappears on other tabs").
    var fromPull by remember { mutableStateOf(false) }
    LaunchedEffect(busy, pull.actedAt) { fromPull = busy && System.currentTimeMillis() - pull.actedAt < 5_000 }
    // And shown for a moment at least, so a pull whose work is over at once (nothing to do) is seen
    // to have been taken, rather than flashing past.
    var brief by remember { mutableStateOf(false) }
    LaunchedEffect(pull.actedAt) {
        if (pull.actedAt == 0L) return@LaunchedEffect
        brief = true
        kotlinx.coroutines.delay(1_200)
        brief = false
    }
    val held = (busy && fromPull) || brief
    val hold by androidx.compose.animation.core.animateFloatAsState(
        if (held) with(density) { 66.dp.toPx() } else 0f, spring(dampingRatio = 0.8f, stiffness = 300f), label = "pullHold",
    )
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().nestedScroll(pull.connection)) {
        PullShelf(pull, held, idle, armed, working)
        content(Modifier.graphicsLayer { translationY = maxOf(pull.offset, hold) })
        if (busy && !held) androidx.compose.material3.LinearProgressIndicator(
            Modifier.fillMaxWidth().height(2.dp).align(androidx.compose.ui.Alignment.TopCenter).statusBarsPadding(),
            color = io.github.prithirajn.readync.ui.theme.Cp.colors.accent,
            trackColor = androidx.compose.ui.graphics.Color.Transparent,
        )
    }
}

/**
 * What a pulled page shows above itself: a shelf. A thin line grows across from the middle as far as
 * the page has come, and small book spines, each in one of the tabs' inks, stand up on it one by one.
 * Far enough to let go, the shelf takes the accent and the last book leans over; while it works, a
 * wave runs along the spines, a book at a time (4 Dec: he chose it over the cloth ribbon).
 */
@Composable
fun PullShelf(pull: PullToAct, busy: Boolean, idle: String, armedText: String, working: String) {
    val c = io.github.prithirajn.readync.ui.theme.Cp.colors
    val shown = if (busy) 64f else 0f
    val drop = with(LocalDensity.current) { pull.offset.toDp() }.coerceAtLeast(shown.dp)
    if (drop <= 1.dp) return
    val q = if (busy) 1f else pull.progress.coerceIn(0f, 1f)
    val armed = pull.armed && !busy
    val animate = LocalAnimationsOn.current
    val wave = if (busy && animate) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "shelfWave")
        val v by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.LinearEasing)), label = "shelfT")
        v
    } else -1f
    // The last book leans over as it's let go far enough, and back up as it's pushed back.
    val lean by androidx.compose.animation.core.animateFloatAsState(if (armed) 14f else 0f, spring(dampingRatio = 0.45f, stiffness = 420f), label = "shelfLean")
    val shelfInk = if (armed || busy) c.accent else c.text.copy(alpha = 0.45f + 0.4f * q)
    val inks = c.inks.map { it.ink }
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val d = 1.dp.toPx()
            val shelfY = size.height - 3f * d
            val lineW = size.width * q
            // The books: width, height (dp) and which ink, a mixed row as on a real shelf.
            val total = SHELF_BOOKS.sumOf { (it.first + 2f).toDouble() }.toFloat() * d
            var x = (size.width - total) / 2f
            val count = SHELF_BOOKS.size
            SHELF_BOOKS.forEachIndexed { i, (bw, bh, ink) ->
                // Each book stands up over its own share of the pull, so they rise one after another.
                val up = (q * count - i).coerceIn(0f, 1f)
                val w = bw * d
                if (up > 0f) {
                    var h = bh * d * (0.4f + 0.6f * up)
                    if (wave >= 0f) {
                        val k = wave * (count + 3) - 1.5f
                        h += (1f - kotlin.math.abs(i - k) / 1.6f).coerceAtLeast(0f) * 4f * d
                    }
                    // Only ever the end book leans: it's the one standing when the pull is far enough.
                    val tilt = if (i == count - 1) lean else 0f
                    rotate(tilt, pivot = androidx.compose.ui.geometry.Offset(x + w, shelfY)) {
                        val col = inks[ink % inks.size].copy(alpha = 0.35f + 0.65f * up)
                        drawRoundRect(col, androidx.compose.ui.geometry.Offset(x, shelfY - h), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(1.2f * d))
                        // A band near the top of the spine, where the title would be printed.
                        drawRect(c.page.copy(alpha = 0.35f), androidx.compose.ui.geometry.Offset(x + 1f * d, shelfY - h + h * 0.18f), androidx.compose.ui.geometry.Size((w - 2f * d).coerceAtLeast(0f), 1.4f * d))
                    }
                }
                x += w + 2f * d
            }
            drawRect(shelfInk, androidx.compose.ui.geometry.Offset((size.width - lineW) / 2f, shelfY), androidx.compose.ui.geometry.Size(lineW, 2f * d))
        }
        // On a backing of the page's own colour, so it reads over a heading it's pulled across.
        androidx.compose.material3.Text(
            when { busy -> working; armed -> armedText; else -> idle },
            style = io.github.prithirajn.readync.ui.theme.CpType.small,
            color = if (armed || busy) c.accentText else c.textMid,
            modifier = Modifier.padding(top = 4.dp)
                .background(c.page.copy(alpha = 0.92f), androidx.compose.foundation.shape.RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 2.dp),
        )
    }
}

/** The books on [PullShelf]: width and height in dp, and which tab's ink. */
private val SHELF_BOOKS = listOf(
    Triple(7f, 20f, 0), Triple(5f, 15f, 1), Triple(9f, 24f, 2), Triple(6f, 18f, 3), Triple(5f, 13f, 4),
    Triple(8f, 22f, 0), Triple(6f, 17f, 2), Triple(9f, 20f, 3), Triple(5f, 14f, 1), Triple(7f, 21f, 4),
    Triple(6f, 18f, 0), Triple(8f, 15f, 2),
)

/**
 * Hung from its top like a tag on a string: it comes in swinging and settles, the swing dying away
 * as a pendulum's would. [index] staggers a column of them and sets which way each starts.
 */
fun Modifier.swingIn(index: Int = 0): Modifier = composed {
    val animate = LocalAnimationsOn.current
    val a = remember { Animatable(if (animate) (if (index % 2 == 0) 11f else -9f) else 0f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        kotlinx.coroutines.delay(60L + index.coerceAtMost(12) * 45L)
        a.animateTo(0f, spring(dampingRatio = 0.18f, stiffness = 120f))
    }
    graphicsLayer { rotationZ = a.value; transformOrigin = TransformOrigin(0.5f, 0f) }
}

/**
 * Grows up from its base (a bar of a chart), a little past its height and back, [index] × 50 ms
 * after the one before it.
 */
fun Modifier.growIn(index: Int = 0): Modifier = composed {
    val animate = LocalAnimationsOn.current
    val t = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        kotlinx.coroutines.delay(80L + index * 50L)
        t.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 260f))
    }
    graphicsLayer { scaleY = t.value.coerceAtLeast(0f); transformOrigin = TransformOrigin(0.5f, 1f) }
}

/** A grain of texture each time a row of things scrolls past the next one, while it's moving. */
@Composable
fun ScrollTicks(list: androidx.compose.foundation.lazy.LazyListState, strength: Float = 0.14f) {
    val view = LocalView.current
    LaunchedEffect(list) {
        var first = true
        androidx.compose.runtime.snapshotFlow { list.firstVisibleItemIndex }.collect {
            if (first) { first = false; return@collect }
            if (list.isScrollInProgress) Haptics.texture(view, strength)
        }
    }
}

/**
 * Draws [shape] itself, filled or as an even edge of [stroke] px, nudged by [offset]. A stamp's second
 * ink and its outline have to follow its own cut corners; a stand-in rounded box drawn under or inside
 * a differently cornered clip shows as a mismatched shadow and an edge that thins and breaks at the
 * tight corners. The edge is drawn inset by half its width, so the clip doesn't shave it.
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawShape(
    shape: androidx.compose.ui.graphics.Shape,
    color: androidx.compose.ui.graphics.Color,
    offset: Offset = Offset.Zero,
    stroke: Float = 0f,
    dash: FloatArray? = null,
) {
    val inset = stroke / 2f
    // Nothing to draw while collapsed (a shape smaller than its edge would have negative corners, which throws).
    if (size.width - stroke <= 0f || size.height - stroke <= 0f) return
    val outline = shape.createOutline(androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke), layoutDirection, this)
    translate(offset.x + inset, offset.y + inset) {
        if (stroke > 0f) drawOutline(outline, color, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, pathEffect = dash?.let { androidx.compose.ui.graphics.PathEffect.dashPathEffect(it) }))
        else drawOutline(outline, color)
    }
}
