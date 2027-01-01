package io.github.prithirajn.readync.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.ui.theme.Lora
import java.time.LocalDate

/** When the New Year's wish is shown: once, in the first week of 2027 (updating later than that, never). */
object NewYear {
    const val KEY = "newyear.2027"
    private val FIRST = LocalDate.of(2027, 1, 1)
    private val LAST = LocalDate.of(2027, 1, 7)

    fun due(s: Snapshot, today: LocalDate = LocalDate.now()): Boolean =
        s.extras[KEY] == null && today in FIRST..LAST
}

/**
 * Happy New Year 2027, once, with confetti from both corners. It waits for what else may be up as the
 * app opens: the setup of a new install, its tour, or a book just finished.
 */
@Composable
internal fun NewYearPopup(vm: AppViewModel, state: Snapshot) {
    var show by rememberSaveable { mutableStateOf(false) }
    val tour by Tour.at.collectAsState()
    val free = tour < 0 && state.extras[FirstRun.SETUP] != "1" &&
        !io.github.prithirajn.readync.ui.theme.Look.introDue(androidx.compose.ui.platform.LocalContext.current) &&
        FinishCelebrations.next(state) == null
    LaunchedEffect(free) {
        if (show || !free || !NewYear.due(state)) return@LaunchedEffect
        // Not the instant the app opens: let the library draw first.
        kotlinx.coroutines.delay(1_200)
        show = true
        vm.setExtra(NewYear.KEY, "1")
    }
    if (!show) return
    val close = { show = false }
    val c = Cp.colors
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 220f)) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close") { close() },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.padding(28.dp).widthIn(max = 380.dp)
                    .graphicsLayer {
                        val k = rise.value
                        alpha = k.coerceIn(0f, 1f); scaleX = 0.8f + 0.2f * k; scaleY = scaleX
                    }
                    .clip(CpShapes.card).background(c.surface)
                    // A tap on the card itself doesn't close it.
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Happy New Year", fontFamily = Lora, fontWeight = FontWeight.SemiBold, fontSize = 27.sp, lineHeight = 33.sp, color = c.text, textAlign = TextAlign.Center)
                Row(Modifier.padding(top = 2.dp)) {
                    "2027".forEachIndexed { i, d ->
                        Text(d.toString(), fontFamily = Lora, fontWeight = FontWeight.Bold, fontSize = 68.sp, lineHeight = 78.sp, color = c.inks[i % c.inks.size].ink)
                    }
                }
                Text("Thank you for reading with Readync. May this year's pile be full of books you can't put down.",
                    style = CpType.body, color = c.textMid, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                PillButton("Here's to more books", close, Modifier.padding(top = 20.dp), outlined = false)
            }
            CornerConfetti(c.inks.map { it.ink }, Modifier.fillMaxSize().clearAndSetSemantics {})
        }
    }
}

/** One paper: where it's thrown from, how hard, when, and how it tumbles. Speeds are shares of the screen a second. */
private class Paper(
    val left: Boolean, val vx: Float, val vy: Float, val wait: Float, val spin: Float, val flip: Float,
    val w: Float, val h: Float, val round: Boolean, val color: Color,
)

private const val PARTY_SECONDS = 5.5f
private const val PAPERS = 150

/** Confetti thrown up from both bottom corners in three goes, tumbling down over the page. Takes no taps. */
@Composable
private fun CornerConfetti(inks: List<Color>, modifier: Modifier) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, tween((PARTY_SECONDS * 1000).toInt(), easing = LinearEasing)) }
    val papers = remember {
        val r = java.util.Random(2027L)
        List(PAPERS) { i ->
            Paper(
                left = i % 2 == 0, vx = 0.08f + r.nextFloat() * 0.62f, vy = 0.75f + r.nextFloat() * 0.75f,
                wait = (i % 3) * 0.55f + r.nextFloat() * 0.2f, spin = (r.nextFloat() - 0.5f) * 540f, flip = 3f + r.nextFloat() * 6f,
                w = 6f + r.nextFloat() * 5f, h = 9f + r.nextFloat() * 7f, round = r.nextInt(4) == 0, color = inks[r.nextInt(inks.size)],
            )
        }
    }
    if (t.value >= 1f) return
    Canvas(modifier) {
        val now = t.value * PARTY_SECONDS
        val fade = ((PARTY_SECONDS - now) / 0.8f).coerceIn(0f, 1f)
        for (p in papers) {
            val s = now - p.wait
            if (s < 0f) continue
            // The air slows the throw, then the paper falls at a steady pace.
            val drag = (1f - kotlin.math.exp(-1.7f * s)) / 1.7f
            val across = p.vx * drag * 1.7f * size.width + kotlin.math.sin(s * p.flip * 0.5f) * 8.dp.toPx()
            val x = if (p.left) across else size.width - across
            val y = size.height * (1.02f - p.vy * drag * 1.5f + 0.32f * (s - drag))
            if (y > size.height * 1.05f) continue
            val w = p.w.dp.toPx()
            val h = p.h.dp.toPx() * (0.25f + 0.75f * kotlin.math.abs(kotlin.math.cos(s * p.flip)))
            if (p.round) drawCircle(p.color.copy(alpha = fade), w * 0.55f, Offset(x, y))
            else rotate(p.spin * s, Offset(x, y)) { drawRect(p.color.copy(alpha = fade), Offset(x - w / 2, y - h / 2), Size(w, h)) }
        }
    }
}
