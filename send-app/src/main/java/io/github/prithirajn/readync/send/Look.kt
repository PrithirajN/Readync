package io.github.prithirajn.readync.send

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.sin
import kotlin.random.Random

/** A stroke of highlighter: edges that waver a little, ends cut at a slant. The same [seed] draws the same stroke. */
private fun stroke(l: Float, t: Float, r: Float, b: Float, wobble: Float, slant: Float, seed: Int, waves: Float = 1f) = Path().apply {
    val rnd = Random(seed)
    val a = rnd.nextFloat() * 6f; val z = rnd.nextFloat() * 6f
    val n = 24
    fun x(i: Int) = l + (r - l) * i / n
    moveTo(l + slant * 0.4f, t)
    for (i in 1..n) lineTo(x(i) + if (i == n) slant * 0.6f else 0f, t + wobble * sin(a + i * 0.45f * waves))
    for (i in n downTo 0) lineTo(x(i) - if (i == n) slant * 0.4f else if (i == 0) slant * 0.6f else 0f, b + wobble * sin(z + i * 0.38f * waves))
    close()
}

/** A dab of marker behind a word or a number. */
class Dab(private val colour: Int, private val dp: Float, private val seed: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawPath(stroke(b.left + 2 * dp, b.top + b.height() * 0.14f, b.right - 2 * dp, b.bottom - b.height() * 0.10f, 0.8f * dp, 3 * dp, seed, waves = 0.3f), paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f }
    @Deprecated("Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * The title: "Send to" plain, then the name handwritten under a stroke of marker, drawn across it
 * once when the app opens. The words are always there; where the marker has passed they turn to
 * the ink that reads on it. Shrinks to fit a narrow screen.
 */
class TitleView(
    context: Context, private val plain: String, private val marked: String,
    plainFace: Typeface, markerFace: Typeface, ink: Int, onMarker: Int, marker: Int, animate: Boolean,
) : View(context) {
    private val dp = resources.displayMetrics.density
    @Suppress("DEPRECATION") private val sp = resources.displayMetrics.scaledDensity
    private val p1 = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = plainFace; fontVariationSettings = "'wght' 500"; color = ink; letterSpacing = -0.015f }
    private val p2 = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = markerFace; color = ink }
    private val over = onMarker
    private val under = ink
    private val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = marker }
    private var t = if (animate) 0f else 1f
    private var gap = 0f

    init {
        contentDescription = "$plain $marked"
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        if (animate) ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420; startDelay = 180; interpolator = DecelerateInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }.start()
    }

    private fun size(s: Float) { p1.textSize = s * sp; p2.textSize = s * sp; gap = 15 * dp }

    override fun onMeasure(w: Int, h: Int) {
        val room = MeasureSpec.getSize(w)
        var s = 34f
        size(s)
        while (s > 18f && p1.measureText(plain) + gap + p2.measureText(marked) + 12 * dp > room) { s -= 1f; size(s) }
        setMeasuredDimension(room, (p2.textSize * 1.5f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val base = height * 0.70f
        canvas.drawText(plain, 0f, base, p1)
        val x = p1.measureText(plain) + gap
        val w = p2.measureText(marked)
        p2.color = under
        canvas.drawText(marked, x, base, p2)
        val l = x - 7 * dp; val r = x + w + 7 * dp
        canvas.save()
        canvas.clipRect(0f, 0f, l - 4 * dp + (r - l + 12 * dp) * t, height.toFloat())
        canvas.drawPath(stroke(l, height * 0.12f, r, height * 0.88f, 1.2f * dp, 5 * dp, 11), band)
        p2.color = over
        canvas.drawText(marked, x, base, p2)
        canvas.restore()
    }
}

/** How far along setting up is: a stroke of marker in a rounded track. */
class MarkerBar(context: Context, private val fraction: Float, colour: Int, track: Int) : View(context) {
    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = track }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (14 * dp).toInt())
    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, back)
        if (fraction <= 0f) return
        val r = 3 * dp + (width - 8 * dp) * fraction
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(2 * dp, 2 * dp, width - 2 * dp, h - 2 * dp, h / 2, h / 2, Path.Direction.CW) })
        canvas.drawPath(stroke(2 * dp, 3 * dp, r, h - 3 * dp, 0.7f * dp, 3 * dp, 5), fill)
        canvas.restore()
    }
}
