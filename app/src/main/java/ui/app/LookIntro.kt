package io.github.prithirajn.readync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.prithirajn.readync.ui.PillButton
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpShapes
import io.github.prithirajn.readync.ui.theme.CpType
import io.github.prithirajn.readync.ui.theme.HiDarkInks
import io.github.prithirajn.readync.ui.theme.Look
import io.github.prithirajn.readync.ui.theme.Marker

/**
 * Once, a little after the app opens on Riso (a new install once it's set up, or after updating to
 * 5.6.0): a note about the Highlighter look, with a small picture of it, to try it or leave it.
 * Either answer is final; the look stays in Sync › Settings › Sync settings › Look.
 */
@Composable
internal fun LookIntro() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!Look.introDue(context)) return@LaunchedEffect
        // Not the instant the app opens: let the library draw first.
        kotlinx.coroutines.delay(1_500)
        show = true
    }
    if (!show) return
    val activity = remember(context) {
        var x: android.content.Context? = context
        while (x is android.content.ContextWrapper && x !is android.app.Activity) x = x.baseContext
        x as? android.app.Activity
    }
    val close = { Look.introSeen(context); show = false }
    val c = Cp.colors
    Dialog(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().clip(CpShapes.card).background(c.surface).padding(20.dp)) {
            HighlighterPreview()
            Spacer(Modifier.height(18.dp))
            Text("New look: Highlighter", style = CpType.section, color = c.text)
            Text(
                "Calm ink navy, or clean white when your phone is in light mode, with marker colours for your shelves and highlights. " +
                    "You can switch back any time in Sync › Settings › Sync settings › Look.",
                style = CpType.body, color = c.textMid, modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                PillButton("Not now", close)
                Spacer(Modifier.width(10.dp))
                PillButton("Try Highlighter", {
                    close()
                    activity?.let { Look.set(it, Look.Kind.HIGHLIGHTER) }
                }, outlined = false)
            }
        }
    }
}

/** A small Library drawn in Highlighter's night colours, whatever look is on now. */
@Composable
private fun HighlighterPreview() {
    val page = Color(0xFF15172B)
    val raised = Color(0xFF20233D)
    val text = Color(0xFFECEEFB)
    val quiet = Color(0xFFA5A9CC)
    val inks = HiDarkInks.map { it.ink }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(page).padding(horizontal = 16.dp, vertical = 14.dp)) {
        // The title on a stroke of yellow marker, as on the Library.
        Box(Modifier.drawBehind {
            drawRoundRect(inks[0].copy(alpha = 0.85f), Offset(-4.dp.toPx(), size.height * 0.52f), Size(size.width + 8.dp.toPx(), size.height * 0.38f), CornerRadius(4.dp.toPx()))
        }) {
            Text("Library", style = TextStyle(fontFamily = Marker, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 30.sp), color = text)
        }
        Spacer(Modifier.height(10.dp))
        val rows = listOf(0.72f to 1, 0.35f to 3, 0.9f to 2)
        for ((i, r) in rows.withIndex()) {
            val (frac, ink) = r
            Row(Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp, 32.dp).clip(RoundedCornerShape(3.dp)).background(inks[ink].copy(alpha = 0.55f)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.55f - i * 0.08f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(text.copy(alpha = 0.85f)))
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(raised).padding(1.5.dp)) {
                        Box(Modifier.fillMaxWidth(frac).height(5.dp).clip(RoundedCornerShape(50)).background(inks[ink]))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("${(frac * 100).toInt()}%", style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = quiet)
            }
        }
    }
}
