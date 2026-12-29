package io.github.prithirajn.readync.ui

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
import androidx.compose.runtime.rememberCoroutineScope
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
import io.github.prithirajn.readync.ui.theme.Figures
import kotlinx.coroutines.launch

/** Whether the welcome has been seen (kept on the phone, outside the library). */
internal object Welcomed {
    private fun prefs(c: android.content.Context) = c.getSharedPreferences("welcome", android.content.Context.MODE_PRIVATE)
    fun seen(c: android.content.Context) = prefs(c).getBoolean("seen", false)
    fun mark(c: android.content.Context) = prefs(c).edit().putBoolean("seen", true).apply()
}

private class WelcomePage(val ink: Int, val kicker: String, val title: String, val line: String)

private val pages = listOf(
    WelcomePage(0, "Welcome to Readync", "Your tracker,\nupdated while\nyou read.", "Read on your e-reader, a reading app or a paper book. Readync marks your progress, finished books and ratings on the tracker you already use. No logging by hand."),
    WelcomePage(2, "How it works", "Turn the page.\nIt's logged.", "Readync checks in the background and keeps your tracker where your book is. Nothing to open, nothing to type."),
    WelcomePage(3, "The rest can wait", "Simple first.\nMore if you want it.", "Highlights, stats and the other extras stay out of the way until you want them."),
)
/**
 * The first thing a new reader sees (4 Dec; reworded 13 Dec around the one thing it does): three
 * pages, the second showing it working, then Get started (two questions, then sign in) or a look
 * around the sample library first. Swiping moves between the pages.
 */
@Composable
internal fun WelcomeScreen(onStart: () -> Unit, onSample: () -> Unit, onBackup: (() -> Unit)? = null) {
    val c = Cp.colors
    val pager = rememberPagerState { pages.size }
    val scope = io.github.prithirajn.readync.ui.rememberSafeScope()
    val inks = c.inks.map { it.ink }
    Column(Modifier.fillMaxSize().background(c.page).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Readync", style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp), color = c.text, modifier = Modifier.weight(1f))
            if (pager.currentPage < pages.lastIndex) Text("Skip", style = CpType.bodyStrong, color = c.textMid, modifier = Modifier.clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp)) { scope.launch { pager.animateScrollToPage(pages.lastIndex) } }.padding(8.dp))
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val p = pages[i]
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
                // Ink shapes, overlapping as in a riso print, a different arrangement per page.
                if (p.kicker == "How it works") HowItWorksDemo() else Box(Modifier.fillMaxWidth().height(200.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension * 0.34f
                        val shapes = listOf(Offset(0.62f, 0.42f), Offset(0.40f, 0.62f), Offset(0.78f, 0.70f))
                        shapes.forEachIndexed { k, o ->
                            drawCircle(inks[(p.ink + k) % inks.size].copy(alpha = 0.92f), radius = r * (1f - k * 0.22f), center = Offset(size.width * o.x, size.height * o.y))
                        }
                        // The ribbon bookmark.
                        val x = size.width * 0.2f; val w = 26.dp.toPx(); val h = size.height * 0.9f
                        val path = androidx.compose.ui.graphics.Path().apply { moveTo(x, 0f); lineTo(x + w, 0f); lineTo(x + w, h); lineTo(x + w / 2, h - w * 0.6f); lineTo(x, h); close() }
                        drawPath(path, inks[0])
                    }
                }
                Spacer(Modifier.height(28.dp))
                Text(p.kicker.uppercase(), style = CpType.chip, color = c.accentText)
                Spacer(Modifier.height(6.dp))
                Text(p.title, style = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 43.sp), color = c.text)
                Spacer(Modifier.height(14.dp))
                Text(p.line, style = CpType.body, color = c.textMid)
            }
        }
        // Where you are among the pages.
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { i ->
                val w by animateFloatAsState(if (pager.currentPage == i) 22f else 8f, label = "dot")
                Box(Modifier.padding(horizontal = 4.dp).height(8.dp).width(w.dp).clip(CircleShape).background(if (pager.currentPage == i) c.accent else c.divider))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            BigButton(if (pager.currentPage < pages.lastIndex) "Next" else "Get started", {
                if (pager.currentPage < pages.lastIndex) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } else onStart()
            }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Text(
                "Look around with a sample library first", style = CpType.bodyStrong, color = c.accentText,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), onClickLabel = "Open the sample library", onClick = onSample).padding(vertical = 12.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            // A new phone: straight to bringing back the old one's backup (11 Dec).
            if (onBackup != null && pager.currentPage == pages.lastIndex) Text(
                "Carry on from another phone's backup", style = CpType.bodyStrong, color = c.textMid,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bouncyClickable(RoundedCornerShape(12.dp), onClickLabel = "Bring back a backup", onClick = onBackup).padding(vertical = 10.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** The welcome again from Things you can do, over the app: Get started closes it. */
@Composable
internal fun WelcomeReplay(onSample: (() -> Unit)?, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        WelcomeScreen(onStart = onClose, onSample = { onClose(); onSample?.invoke() })
    }
}

/** The bar at the top while the sample library is showing, with the way out. */
@Composable
internal fun SampleBar(onLeave: () -> Unit) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().background(c.inks[2].ink).statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Sample library", style = CpType.bodyStrong, color = Color(0xFF1A1216))
            Text("Books to look around with. Nothing here is yours, saved or sent.", style = CpType.small, color = Color(0xFF1A1216).copy(alpha = 0.75f))
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "Leave", style = CpType.bodyStrong, color = Color(0xFFF2E7D8),
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFF1A1216)).bouncyClickable(RoundedCornerShape(20.dp), onClickLabel = "Leave the sample library", onClick = onLeave).padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
