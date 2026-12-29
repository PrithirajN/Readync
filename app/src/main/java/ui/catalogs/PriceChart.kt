package io.github.prithirajn.readync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.data.PricePoint
import io.github.prithirajn.readync.source.BookPrices
import io.github.prithirajn.readync.ui.theme.Cp
import io.github.prithirajn.readync.ui.theme.CpType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One check: the best in-stock price then, and where. */
internal data class PriceAt(val at: Long, val price: Double, val store: String, val format: String?, val note: String? = null)

/** The best in-stock price at each check, oldest first. */
internal fun bestPrices(history: List<PricePoint>): List<PriceAt> =
    history.filter { it.price != null && it.inStock }.groupBy { it.at }.toSortedMap().map { (at, all) ->
        // New copies first, as in the best price; a used one only when no new one was in stock.
        val ps = all.filter { !it.used }.ifEmpty { all }
        val b = ps.minBy { it.price!! }
        PriceAt(at, b.price!!, b.store, b.format, b.note)
    }

private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val dayYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private fun day(at: Long, year: Boolean = false) = Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).toLocalDate().format(if (year) dayYearFmt else dayFmt)

/**
 * The best price over time, to touch: drag along it (or tap) to read the price on any day and the
 * store that had it; 30 days, 90 days or everything; your price as a dashed line; the lowest marked.
 * Prices hold until the next check, so it's drawn as steps, spaced by date.
 */
@Composable
internal fun PriceChart(history: List<PricePoint>, target: Double?, modifier: Modifier = Modifier, currency: String = io.github.prithirajn.readync.data.Regions.current.currency) {
    val c = Cp.colors
    val haptics = LocalHapticFeedback.current
    val all = remember(history) { bestPrices(history) }
    // Nothing to draw yet (no price kept): nothing, rather than closing the app.
    if (all.isEmpty()) return
    if (all.size < 2) return
    val now = System.currentTimeMillis() / 1000
    val spans = remember(all) {
        listOf("30 days" to 30L, "90 days" to 90L, "All" to null).filter { (_, d) ->
            d == null || all.count { it.at >= now - d * 86_400 } >= 2 && all.first().at < now - d * 86_400
        }
    }
    var span by remember(all) { mutableStateOf(spans.firstOrNull { it.second == 90L }?.second ?: spans.first().second) }
    val pts = remember(all, span) { span?.let { d -> all.filter { it.at >= now - d * 86_400 } }?.takeIf { it.size >= 2 } ?: all }
    var picked by remember(pts) { mutableStateOf<Int?>(null) }

    val lo = pts.minOf { it.price }
    val hi = pts.maxOf { it.price }
    val iLow = pts.indexOfLast { it.price == lo }
    val shown = picked?.let { pts[it] }
    val latest = pts.last()

    Column(modifier) {
        // What you're touching, or now and the lowest.
        val head = if (shown != null) {
            val diff = shown.price - latest.price
            listOfNotNull(
                "${day(shown.at)}: ${rupees(shown.price, currency)}",
                listOfNotNull(BookPrices.shop(shown.store)?.name, shown.format, shown.note).joinToString(" · ").takeIf { it.isNotEmpty() },
                when {
                    shown === latest -> "now"
                    diff >= 1 -> "${rupees(diff, currency)} more than now"
                    diff <= -1 -> "${rupees(-diff, currency)} less than now"
                    else -> "same as now"
                },
            ).joinToString(" · ")
        } else "Now ${rupees(latest.price, currency)} · lowest ${rupees(lo, currency)} on ${day(pts[iLow].at)}"
        Text(head, style = CpType.small, color = if (shown != null) c.text else c.textMid, maxLines = 2)
        VSpace(8)
        val chartHeight = 120.dp
        val spoken = "Best price from ${day(pts.first().at)} to ${day(latest.at)}: from ${rupees(pts.first().price, currency)} to ${rupees(latest.price, currency)}, lowest ${rupees(lo, currency)} on ${day(pts[iLow].at)}, highest ${rupees(hi, currency)}" +
            (target?.let { ", your price ${rupees(it, currency)}" } ?: "")
        Canvas(
            Modifier.fillMaxWidth().height(chartHeight).semantics { contentDescription = spoken }
                .pointerInput(pts) {
                    fun pick(x: Float) {
                        val t0 = pts.first().at; val t1 = pts.last().at
                        val t = t0 + ((x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()
                        // The check in force at that moment (prices hold until the next check).
                        val i = pts.indexOfLast { it.at <= t }.coerceAtLeast(0)
                        if (i != picked) { picked = i; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                    // Sideways only, so the sheet still scrolls up and down over it.
                    detectHorizontalDragGestures(
                        onDragStart = { pick(it.x) },
                        onHorizontalDrag = { change, _ -> change.consume(); pick(change.position.x) },
                    )
                }
                .pointerInput(pts) {
                    detectTapGestures { o ->
                        val t0 = pts.first().at; val t1 = pts.last().at
                        val t = t0 + ((o.x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()
                        val i = pts.indexOfLast { it.at <= t }.coerceAtLeast(0)
                        picked = if (picked == i) null else i
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
        ) {
            val top = 6.dp.toPx(); val bottom = size.height - 6.dp.toPx()
            val vLo = minOf(lo, target ?: lo); val vHi = maxOf(hi, target ?: hi)
            val pad = ((vHi - vLo) * 0.08).takeIf { it > 0 } ?: (vHi * 0.05).coerceAtLeast(1.0)
            val yLo = vLo - pad; val yHi = vHi + pad
            fun y(v: Double) = (bottom - (bottom - top) * ((v - yLo) / (yHi - yLo))).toFloat()
            val t0 = pts.first().at.toDouble(); val t1 = pts.last().at.toDouble().coerceAtLeast(t0 + 1)
            fun x(at: Long) = (size.width * ((at - t0) / (t1 - t0))).toFloat()

            // Steps: each price holds until the next check.
            val line = Path().apply {
                moveTo(x(pts[0].at), y(pts[0].price))
                for (i in 1 until pts.size) {
                    lineTo(x(pts[i].at), y(pts[i - 1].price))
                    lineTo(x(pts[i].at), y(pts[i].price))
                }
            }
            val area = Path().apply { addPath(line); lineTo(size.width, bottom); lineTo(0f, bottom); close() }
            drawPath(area, Brush.verticalGradient(listOf(c.accent.copy(alpha = 0.22f), c.accent.copy(alpha = 0f)), startY = top, endY = bottom))
            // Your price.
            target?.let { tp ->
                drawLine(c.good, Offset(0f, y(tp)), Offset(size.width, y(tp)), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
            }
            drawPath(line, c.accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(c.good, 4.5.dp.toPx(), Offset(x(pts[iLow].at), y(lo)))
            drawCircle(c.accent, 3.5.dp.toPx(), Offset(x(latest.at), y(latest.price)))
            // What you're touching.
            picked?.let { i ->
                val p = pts[i]
                val px = x(p.at)
                drawLine(c.text.copy(alpha = 0.35f), Offset(px, top), Offset(px, bottom), strokeWidth = 1.dp.toPx())
                drawCircle(c.surface, 7.dp.toPx(), Offset(px, y(p.price)))
                drawCircle(c.accent, 5.dp.toPx(), Offset(px, y(p.price)))
            }
        }
        VSpace(4)
        Row(Modifier.fillMaxWidth()) {
            Text(day(pts.first().at, year = span == null), style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f))
            Text("${rupees(lo, currency)} – ${rupees(hi, currency)}", style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(day(latest.at), style = CpType.mono, color = c.quiet, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        if (target != null) Text("- - your price ${rupees(target, currency)}", style = CpType.mono, color = c.good, modifier = Modifier.padding(top = 2.dp))
        if (spans.size > 1) {
            VSpace(8)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((label, d) in spans) {
                    val on = d == span
                    PillButton(label, { span = d; picked = null }, outlined = !on)
                }
            }
        }
    }
}
