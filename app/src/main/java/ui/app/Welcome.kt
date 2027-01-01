package io.github.prithirajn.readync.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.ui.theme.Display
import io.github.prithirajn.readync.ui.theme.Marker
import io.github.prithirajn.readync.R
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch

/** Whether the welcome has been seen (kept on the phone, outside the library). */
internal object Welcomed {
    private fun prefs(c: android.content.Context) = c.getSharedPreferences("welcome", android.content.Context.MODE_PRIVATE)
    fun seen(c: android.content.Context) = prefs(c).getBoolean("seen", false)
    fun mark(c: android.content.Context) = prefs(c).edit().putBoolean("seen", true).apply()
}

private class WelcomePage(val ink: Int, val kicker: String, val title: String, val line: String)

private val pages = listOf(
    WelcomePage(0, "Welcome to Readync", "You read.\nReadync does\n*the tracking.*", "Reading and tracking shouldn't be two separate tasks. Read on your e-reader, a reading app or a physical book, and your tracker keeps up."),
    WelcomePage(2, "How it works", "Turn the page.\n*It's logged.*", "Readync checks in the background and keeps your tracker where your book is. Nothing to open, nothing to type."),
    WelcomePage(3, "Ready when you are", "Let's get\n*your books in.*", ""),
)

/**
 * The first thing a new reader sees (4 Dec; redone 30 Dec): what it does, the same shown working,
 * then the two ways in, setting up or bringing back a backup. The name, the dots and the button
 * stay where they are from page to page. Swiping moves between the pages.
 */
@Composable
internal fun WelcomeScreen(onStart: () -> Unit, onBackup: (() -> Unit)? = null, startAtEnd: Boolean = false) {
    val c = Cp.colors
    val pager = rememberPagerState(initialPage = if (startAtEnd) pages.lastIndex else 0) { pages.size }
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val last = pager.currentPage == pages.lastIndex
    Column(Modifier.fillMaxSize().background(c.page).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Readync", style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp), color = c.text)
            Spacer(Modifier.width(10.dp))
            // Said like the word: "ync" becomes "ing".
            Text("say \u201Creading\u201D", style = TextStyle(fontFamily = Marker, fontWeight = FontWeight.Bold, fontSize = 16.sp), color = c.textMid, maxLines = 1, modifier = Modifier.weight(1f))
            if (!last) Text("Skip", style = CpType.bodyStrong, color = c.textMid, modifier = Modifier.clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp)) { scope.launch { pager.animateScrollToPage(pages.lastIndex) } }.padding(8.dp))
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
        // On a tall screen the page starts lower, the same on each, instead of leaving its bottom half empty.
        val top = ((maxHeight - 500.dp) / 2).coerceIn(12.dp, 120.dp)
        HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
            val p = pages[i]
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                if (i == pages.lastIndex) {
                    Spacer(Modifier.height(top))
                    Kicker(p.kicker)
                    MarkedHeadline(p.title, c.inks[p.ink].ink, 38)
                    Spacer(Modifier.height(22.dp))
                    WayIn(R.drawable.lucide_book_open, c.inks[0].ink, if (onBackup == null) "Back to Readync" else "Set up Readync", "Two quick questions: where you read, and which tracker you use.", onStart)
                    if (onBackup != null) {
                        Spacer(Modifier.height(12.dp))
                        WayIn(R.drawable.lucide_download, c.inks[2].ink, "Restore a backup", "New phone or a reinstall? Bring back your books, highlights and settings.", onBackup)
                    }
                } else {
                    Spacer(Modifier.height(top))
                    Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) { if (i == 1) HowItWorksDemo() else DriftingInk(p.ink) }
                    Spacer(Modifier.height(24.dp))
                    Kicker(p.kicker)
                    MarkedHeadline(p.title, c.inks[p.ink].ink, 38)
                    Spacer(Modifier.height(14.dp))
                    Text(p.line, style = CpType.body, color = c.textMid)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        }
        // Where you are among the pages.
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { i ->
                val w by animateFloatAsState(if (pager.currentPage == i) 22f else 8f, label = "dot")
                Box(Modifier.padding(horizontal = 4.dp).height(8.dp).width(w.dp).clip(CircleShape).background(if (pager.currentPage == i) c.accent else c.divider))
            }
        }
        // The button's place is kept on the last page too, where the two cards are the way on.
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).heightIn(min = 64.dp), contentAlignment = Alignment.Center) {
            if (last) Text("There's no Readync account to make. Your books stay on this phone and go only to the places you connect.", style = CpType.small, color = c.textMid, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            else BigButton("Next", { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }, Modifier.fillMaxWidth())
        }
    }
}

/** The small line over a headline, handwritten. */
@Composable
private fun Kicker(text: String) = Text(text, style = TextStyle(fontFamily = Marker, fontWeight = FontWeight.Bold, fontSize = 17.sp), color = Cp.colors.accentText, modifier = Modifier.padding(bottom = 4.dp))

/**
 * Ink shapes, overlapping as in a print. The three circles drift a few dp, each on its own round and
 * at its own pace; the ribbon keeps still. With animations off nothing moves.
 */
@Composable
private fun DriftingInk(first: Int) {
    val inks = Cp.colors.inks.map { it.ink }
    val moving = LocalAnimationsOn.current
    val clock = androidx.compose.animation.core.rememberInfiniteTransition(label = "drift")
    val turns = listOf(9_000, 11_500, 7_600).mapIndexed { k, ms ->
        if (!moving) null else clock.animateFloat(0f, 6.2831855f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(ms, easing = androidx.compose.animation.core.LinearEasing)), label = "drift$k")
    }
    Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension * 0.34f
        listOf(Offset(0.62f, 0.42f), Offset(0.40f, 0.62f), Offset(0.78f, 0.70f)).forEachIndexed { k, o ->
            val a = turns[k]?.value
            val reach = (5f + k * 1.5f).dp.toPx()
            // Rounder for one, flatter for another, and the middle one the other way about.
            val dx = if (a == null) 0f else kotlin.math.cos(if (k == 1) -a else a) * reach
            val dy = if (a == null) 0f else kotlin.math.sin(if (k == 1) -a else a) * reach * (if (k == 2) 0.6f else 1f)
            drawCircle(inks[(first + k) % inks.size].copy(alpha = 0.92f), radius = r * (1f - k * 0.22f), center = Offset(size.width * o.x + dx, size.height * o.y + dy))
        }
        // The ribbon bookmark.
        val x = size.width * 0.2f; val w = 26.dp.toPx(); val h = size.height * 0.9f
        val path = androidx.compose.ui.graphics.Path().apply { moveTo(x, 0f); lineTo(x + w, 0f); lineTo(x + w, h); lineTo(x + w / 2, h - w * 0.6f); lineTo(x, h); close() }
        drawPath(path, inks[0])
    }
}

/** One of the two ways in: a card with its icon, both the same size. */
@Composable
private fun WayIn(icon: Int, ink: Color, title: String, line: String, onClick: () -> Unit) {
    val c = Cp.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 124.dp).clip(shape).background(c.surface).border(1.5.dp, c.divider, shape)
            .bouncyClickable(shape, pressedScale = 0.98f, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = title, onClick = onClick).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(serviceTileShape(52.dp)).background(ink), contentAlignment = Alignment.Center) { LucideIcon(icon, Modifier.size(26.dp), c.onAccent) }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = CpType.section, color = c.text)
            Spacer(Modifier.height(2.dp))
            Text(line, style = CpType.small, color = c.textMid)
        }
        LucideIcon(R.drawable.lucide_chevron_right, Modifier.size(20.dp), c.textMid)
    }
}

/** The welcome again from Things you can do, over the app. */
@Composable
internal fun WelcomeReplay(onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        WelcomeScreen(onStart = onClose)
    }
}
