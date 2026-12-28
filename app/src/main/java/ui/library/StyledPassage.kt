package io.github.prithirajn.readync.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.sync.ClipLook
import io.github.prithirajn.readync.ui.theme.Cp

/**
 * A passage drawn the way the reader drew it (KOReader's style and colour, and KOnnotation's look
 * for its category): a fill, an underline (plain, thin, thick, double, dashed, dotted, wavy,
 * zigzag), a line through it, dark behind light words, a bar beside it, a box round it, or a
 * pattern under it. Line by line, from the text's own layout. In the Highlighter look a fill keeps
 * the hand-drawn marker ([HiMarkedPassage]).
 */
@Composable
internal fun StyledPassage(
    text: String, look: ClipLook, seed: Int, style: TextStyle, color: Color,
    maxLines: Int = Int.MAX_VALUE, modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val ink = ClipLook.colorOf(look.color, c.isDark)
    val kind = look.kind()
    if (kind == ClipLook.Kind.FILL && io.github.prithirajn.readync.ui.theme.Look.hi) {
        HiMarkedPassage(text, ink.copy(alpha = if (c.isDark) 0.42f else 0.55f), seed, style, color, maxLines, modifier)
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val inverted = kind == ClipLook.Kind.INVERT
    Text(
        text, style = style, color = if (inverted) c.page else color, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout = it },
        modifier = modifier
            .then(if (kind == ClipLook.Kind.SIDEBAR) Modifier.padding(start = 12.dp) else Modifier)
            .drawBehind {
                val l = layout ?: return@drawBehind
                if (kind == ClipLook.Kind.SIDEBAR) {
                    val w = 3.dp.toPx()
                    drawRoundRect(ink, Offset(-12.dp.toPx(), l.getLineTop(0)), Size(w, l.getLineBottom(l.lineCount - 1) - l.getLineTop(0)), CornerRadius(w / 2))
                    return@drawBehind
                }
                if (kind == ClipLook.Kind.FRAME) {
                    var left = Float.MAX_VALUE; var right = 0f
                    for (i in 0 until l.lineCount) { left = minOf(left, l.getLineLeft(i)); right = maxOf(right, l.getLineRight(i)) }
                    val pad = 4.dp.toPx()
                    drawRoundRect(ink, Offset(left - pad, l.getLineTop(0) - pad / 2), Size(right - left + 2 * pad, l.getLineBottom(l.lineCount - 1) - l.getLineTop(0) + pad),
                        CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                    return@drawBehind
                }
                for (i in 0 until l.lineCount) {
                    val left = l.getLineLeft(i); val right = l.getLineRight(i)
                    if (right - left < 1f) continue
                    val top = l.getLineTop(i); val bottom = l.getLineBottom(i); val base = l.getLineBaseline(i)
                    drawLine(kind, look.mask, ink, left, right, top, bottom, base, c.isDark, c.text)
                }
            },
    )
}

private fun DrawScope.drawLine(
    kind: ClipLook.Kind, mask: String?, ink: Color, left: Float, right: Float, top: Float, bottom: Float, base: Float, dark: Boolean, textInk: Color,
) {
    val w = right - left
    val under = base + 3.dp.toPx()
    when (kind) {
        ClipLook.Kind.FILL -> drawRect(ink.copy(alpha = if (dark) 0.42f else 0.6f), Offset(left - 1.dp.toPx(), top + 1.dp.toPx()), Size(w + 2.dp.toPx(), bottom - top - 2.dp.toPx()))
        ClipLook.Kind.INVERT -> drawRect(textInk, Offset(left - 2.dp.toPx(), top), Size(w + 4.dp.toPx(), bottom - top))
        ClipLook.Kind.STRIKE -> drawLine(ink, Offset(left, (top + base) / 2 + 2.dp.toPx()), Offset(right, (top + base) / 2 + 2.dp.toPx()), 2.dp.toPx())
        ClipLook.Kind.OUTLINE -> drawRoundRect(ink, Offset(left - 2.dp.toPx(), top + 1.dp.toPx()), Size(w + 4.dp.toPx(), bottom - top - 2.dp.toPx()), CornerRadius(3.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        ClipLook.Kind.PATTERN -> {
            drawRect(ink.copy(alpha = if (dark) 0.16f else 0.22f), Offset(left, top), Size(w, bottom - top))
            clipRect(left, top, right, bottom) { pattern(mask, ink.copy(alpha = if (dark) 0.6f else 0.75f), left, right, top, bottom) }
        }
        ClipLook.Kind.UNDERLINE -> underline(mask, ink, left, right, under)
        else -> {}
    }
}

private fun DrawScope.underline(mask: String?, ink: Color, left: Float, right: Float, y: Float) {
    val px = 1.dp.toPx()
    when (mask) {
        "thin" -> drawLine(ink, Offset(left, y), Offset(right, y), 1f * px)
        "thick" -> drawLine(ink, Offset(left, y + px), Offset(right, y + px), 3.5f * px)
        "double" -> { drawLine(ink, Offset(left, y), Offset(right, y), 1.3f * px); drawLine(ink, Offset(left, y + 3.5f * px), Offset(right, y + 3.5f * px), 1.3f * px) }
        "dashed" -> drawLine(ink, Offset(left, y), Offset(right, y), 1.8f * px, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * px, 4 * px)))
        "dotted" -> drawLine(ink, Offset(left, y), Offset(right, y), 2f * px, cap = androidx.compose.ui.graphics.StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 4 * px)))
        "wavy", "waves" -> wave(ink, left, right, y + px, 2.2f * px, 7 * px, smooth = true)
        "zigzag" -> wave(ink, left, right, y + px, 2.2f * px, 6 * px, smooth = false)
        else -> drawLine(ink, Offset(left, y), Offset(right, y), 1.8f * px)
    }
}

private fun DrawScope.wave(ink: Color, left: Float, right: Float, y: Float, amp: Float, period: Float, smooth: Boolean) {
    val p = Path().apply {
        moveTo(left, y)
        var x = left; var up = true
        while (x < right) {
            val nx = minOf(x + period / 2, right)
            if (smooth) quadraticTo((x + nx) / 2, y + if (up) -amp * 2 else amp * 2, nx, y) else lineTo(nx, y + if (up) -amp else amp)
            x = nx; up = !up
        }
    }
    drawPath(p, ink, style = Stroke(1.6.dp.toPx()))
}

private fun DrawScope.pattern(mask: String?, ink: Color, left: Float, right: Float, top: Float, bottom: Float) {
    val px = 1.dp.toPx()
    val step = 5 * px
    when (mask) {
        "stripes", "stripes2" -> { var y = top + step / 2; while (y < bottom) { drawLine(ink, Offset(left, y), Offset(right, y), 0.8f * px); y += if (mask == "stripes2") step * 0.7f else step } }
        "dots" -> { var y = top + step / 2; while (y < bottom) { var x = left + step / 2; while (x < right) { drawCircle(ink, 0.9f * px, Offset(x, y)); x += step }; y += step } }
        "grid", "crosshatch" -> {
            if (mask == "grid") {
                var x = left; while (x < right) { drawLine(ink, Offset(x, top), Offset(x, bottom), 0.7f * px); x += step }
                var y = top; while (y < bottom) { drawLine(ink, Offset(left, y), Offset(right, y), 0.7f * px); y += step }
            } else {
                var x = left - (bottom - top); while (x < right) { drawLine(ink, Offset(x, bottom), Offset(x + (bottom - top), top), 0.7f * px); drawLine(ink, Offset(x, top), Offset(x + (bottom - top), bottom), 0.7f * px); x += step }
            }
        }
        else -> { var x = left - (bottom - top); while (x < right) { drawLine(ink, Offset(x, bottom), Offset(x + (bottom - top), top), 0.8f * px); x += step } }
    }
}

/** Whether a highlight has a look of its own to draw (from KOReader, or chosen here). */
internal fun hasLook(look: ClipLook) = look.drawer != null || look.mask != null

/** The look of [clip], with what you chose here over what the reader gave. */
@Composable
internal fun rememberClipLook(clip: Clipping): ClipLook {
    val vm = LocalToasts.current
    val extras = vm?.state?.value?.extras ?: emptyMap()
    return remember(clip, extras[ClipLook.key(clip.id)]) { ClipLook.of(extras, clip) }
}
