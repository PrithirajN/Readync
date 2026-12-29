package io.github.prithirajn.readync.ui

/** A rating as written beside its stars on pictures: "4", "4.5", "3.75". */
fun ratingLabel(r: Double): String =
    if (r % 1.0 == 0.0) r.toInt().toString() else String.format(java.util.Locale.US, "%.2f", r).trimEnd('0').trimEnd('.')

/** Stars with a half where there is one, then the exact number: "★★★★½ 4.5". */
fun starsWithNumber(r: Double): String {
    val halves = Math.round(r * 2).toInt().coerceIn(0, 10)
    return "★".repeat(halves / 2) + (if (halves % 2 == 1) "½" else "") + "  " + ratingLabel(r)
}

/**
 * Five stars drawn on a picture, each filled as far as the rating reaches (a 4.8 is four full stars
 * and a fifth filled to 80%, the rest faint), from [x] with the stars' baseline at [baseline].
 * They're shrunk if need be to fit [maxW] (25 Dec: five full stars and the "4.8" after them ran off
 * the right edge of the story, and the carousel's "★★★★★  4.8" was cut to "★★★…").
 * [scale] gives each star's size as it lands, for the animation (0 = not there yet).
 * Returns the width used.
 */
fun drawStars(cv: android.graphics.Canvas, r: Double, x: Float, baseline: Float, size: Float, maxW: Float,
              color: Int, face: android.graphics.Typeface, scale: (Int) -> Float = { 1f }): Float {
    val p = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = size; this.color = color }
    var gap = size * 0.12f
    var glyph = p.measureText("★")
    if (5 * glyph + 4 * gap > maxW) { val k = maxW / (5 * glyph + 4 * gap); p.textSize = size * k; glyph *= k; gap *= k }
    val faint = android.text.TextPaint(p).apply { this.color = (color and 0x00FFFFFF) or (0x40 shl 24) }
    val fm = p.fontMetrics
    for (i in 0 until 5) {
        val k = scale(i)
        if (k <= 0f) continue
        val sx = x + i * (glyph + gap)
        cv.save()
        cv.scale(k, k, sx + glyph / 2, baseline + (fm.ascent + fm.descent) / 2)
        cv.drawText("★", sx, baseline, faint)
        val fill = (r - i).coerceIn(0.0, 1.0).toFloat()
        if (fill > 0f) {
            cv.save()
            cv.clipRect(sx, baseline + fm.ascent, sx + glyph * fill, baseline + fm.descent)
            cv.drawText("★", sx, baseline, p)
            cv.restore()
        }
        cv.restore()
    }
    return 5 * glyph + 4 * gap
}
