package io.github.prithirajn.readync.ui.sharing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.sync.NotionArt

/** Draws [NotionArt]'s pictures on the phone, as PNG. */
internal class NotionPen private constructor(private val c: Canvas, private val faces: Map<NotionArt.Face, Typeface>) : NotionArt.Pen {
    private fun paint(color: Int, line: Float, mix: Boolean = false, dash: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.color = color
        if (line > 0f) { it.style = Paint.Style.STROKE; it.strokeWidth = line }
        if (mix) it.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        if (dash) it.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
    }
    private fun type(size: Float, face: NotionArt.Face, color: Int = 0) = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.typeface = faces.getValue(face); it.textSize = size; it.color = color
        when (face) {
            NotionArt.Face.POSTER -> it.fontVariationSettings = "'wght' 850, 'opsz' 72"
            NotionArt.Face.PLAIN -> it.fontVariationSettings = "'wght' 700"
            else -> it.isFakeBoldText = face == NotionArt.Face.SQUARE
        }
    }

    override fun rect(x: Float, y: Float, w: Float, h: Float, color: Int, line: Float, round: Float, dash: Boolean) = c.drawRoundRect(x, y, x + w, y + h, round, round, paint(color, line, dash = dash))
    override fun circle(x: Float, y: Float, r: Float, color: Int, line: Float, mix: Boolean) = c.drawCircle(x, y, r, paint(color, line, mix))
    override fun trace(t: NotionArt.Trace, color: Int, line: Float, mix: Boolean) {
        val p = Path()
        for ((k, v) in t.steps) when (k) { 'M' -> p.moveTo(v[0], v[1]); 'L' -> p.lineTo(v[0], v[1]); 'Q' -> p.quadTo(v[0], v[1], v[2], v[3]); else -> p.close() }
        c.drawPath(p, paint(color, line, mix))
    }
    override fun text(t: String, x: Float, y: Float, size: Float, face: NotionArt.Face, color: Int, align: Int, down: Boolean) {
        val p = type(size, face, color)
        p.textAlign = when (align) { 1 -> Paint.Align.RIGHT; 2 -> Paint.Align.CENTER; else -> Paint.Align.LEFT }
        if (!down) { c.drawText(t, x, y, p); return }
        c.save(); c.translate(x, y); c.rotate(90f); c.drawText(t, 0f, size * .35f, p); c.restore()
    }
    override fun width(t: String, size: Float, face: NotionArt.Face): Float = type(size, face).measureText(t)
    override fun inside(x: Float, y: Float, w: Float, h: Float, draw: () -> Unit) { c.save(); c.clipRect(x, y, x + w, y + h); draw(); c.restore() }

    companion object {
        fun png(context: Context, pic: NotionArt.Pic): ByteArray? {
            fun f(id: Int, or: Typeface) = runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: or
            val faces = mapOf(
                NotionArt.Face.POSTER to f(R.font.riso_fraunces, Typeface.SERIF), NotionArt.Face.ROUND to f(R.font.book_youngserif, Typeface.SERIF),
                NotionArt.Face.SQUARE to f(R.font.book_tektur, Typeface.SANS_SERIF), NotionArt.Face.PLAIN to f(R.font.inter, Typeface.SANS_SERIF),
            )
            val b = Bitmap.createBitmap(pic.w, pic.h, Bitmap.Config.ARGB_8888)
            return try {
                pic.draw(NotionPen(Canvas(b), faces))
                java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            } finally { b.recycle() }
        }
    }
}
