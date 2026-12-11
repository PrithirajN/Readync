package io.github.prithirajn.readync.source

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream

/**
 * Pictures for web novel books on the reader (8 Dec): any image as a small grayscale JPEG sized
 * for the X4's screen, and a drawn cover for a story with none (all AO3 works): high contrast for
 * e-ink, with a pattern seeded by the title so books are easy to tell apart.
 */
object ShelfPictures : NovelShelf.Pictures {
    override fun jpeg(bytes: ByteArray, maxW: Int, maxH: Int, quality: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxW && bounds.outHeight / (sample * 2) >= maxH) sample *= 2
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(1f, maxW.toFloat() / src.width, maxH.toFloat() / src.height)
        val w = maxOf(1, Math.round(src.width * scale))
        val h = maxOf(1, Math.round(src.height * scale))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE) // see-through pictures get a white ground
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }
        c.drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), p)
        src.recycle()
        return ByteArrayOutputStream().use { b -> out.compress(Bitmap.CompressFormat.JPEG, quality, b); out.recycle(); b.toByteArray() }
    }

    override fun cover(title: String, author: String, genres: List<String>, source: NovelShelf.Src): ByteArray? = runCatching {
        val W = 480; val H = 800; val M = 28f
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val g = Canvas(bmp)
        var seed = CrossPointDevice.stdHash("$title|$author").let { if (it == 0) 1 else it }
        fun rnd(): Double { seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5); return (seed.toLong() and 0xFFFFFFFFL) / 4294967296.0 }
        val serif = Typeface.SERIF
        g.drawColor(Color.WHITE)
        // The pattern band at the top: rings, bars or dots.
        val bandH = 300f
        g.save()
        g.clipRect(M, M, W - M, M + bandH)
        g.drawRect(M, M, W - M, M + bandH, Paint().apply { color = 0xFF1A1A1A.toInt() })
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        when ((rnd() * 3).toInt()) {
            0 -> {
                val cx = (M + rnd() * (W - 2 * M)).toFloat(); val cy = (M + rnd() * bandH).toFloat()
                ink.style = Paint.Style.STROKE
                var r = 18.0
                while (r < 700) { ink.strokeWidth = (1 + rnd() * 3).toFloat(); g.drawCircle(cx, cy, r.toFloat(), ink); r += 14 + rnd() * 16 }
            }
            1 -> {
                val step = 22 + rnd() * 20; val ang = if (rnd() > 0.5) 1 else -1
                var x = -bandH.toDouble()
                while (x < W + bandH) { ink.strokeWidth = (2 + rnd() * 8).toFloat(); g.drawLine(x.toFloat(), M, (x + ang * bandH).toFloat(), M + bandH, ink); x += step }
            }
            else -> repeat(90) {
                ink.alpha = ((0.35 + rnd() * 0.65) * 255).toInt()
                g.drawCircle((M + rnd() * (W - 2 * M)).toFloat(), (M + rnd() * bandH).toFloat(), (2 + rnd() * 16).toFloat(), ink)
            }
        }
        g.restore()
        g.drawRect(M / 2, M / 2, W - M / 2, H - M / 2, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.BLACK })

        val maxW = W - 2 * M - 24
        fun paint(size: Float, style: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = Typeface.create(serif, style); color = Color.BLACK; textAlign = Paint.Align.CENTER }
        fun wrap(text: String, p: Paint): List<String> {
            val lines = ArrayList<String>()
            var line = ""
            for (w0 in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
                var w = w0
                while (p.measureText(w) > maxW && w.length > 1) {
                    var k = w.length - 1
                    while (k > 1 && p.measureText(w.take(k) + "-") > maxW) k--
                    if (line.isNotEmpty()) { lines += line; line = "" }
                    lines += w.take(k) + "-"; w = w.drop(k)
                }
                val t = if (line.isNotEmpty()) "$line $w" else w
                if (p.measureText(t) > maxW && line.isNotEmpty()) { lines += line; line = w } else line = t
            }
            if (line.isNotEmpty()) lines += line
            return lines
        }
        val tagPaint = paint(15f, Typeface.NORMAL)
        val tags = genres.take(3).joinToString(" · ")
        val tagLines = if (tags.isNotEmpty()) wrap(tags.uppercase(), tagPaint).take(2) else emptyList()
        val authorPaint = paint(26f, Typeface.ITALIC)
        val authorLines = wrap(author, authorPaint).take(2)
        val bottomTop = H - M - 40 - (if (tagLines.isNotEmpty()) 18 + tagLines.size * 20 else 0)
        fun blockH(n: Int, sz: Float) = sz + (n - 1) * sz * 1.18f + sz + 10 + 40 + (authorLines.size - 1) * 32 + 8
        var size = 52f
        var top = M + bandH + 40
        var lines = wrap(title, paint(size, Typeface.BOLD))
        while (size >= 20) {
            lines = wrap(title, paint(size, Typeface.BOLD))
            if (lines.size <= 6) {
                val need = blockH(lines.size, size) + 6
                if (top + need <= bottomTop) break
                val spare = bottomTop - need - (M + 140 + 40)
                if (spare >= 0) { top = bottomTop - need; break }
            }
            size -= 2
        }
        if (lines.size > 6) lines = lines.take(6).toMutableList().also { it[5] = it[5].dropLast(2) + "…" }
        if (top < M + bandH + 40) g.drawRect(M, top - 40, W - M, M + bandH, Paint().apply { color = Color.WHITE })
        val tp = paint(size, Typeface.BOLD)
        var y = top + size
        for (l in lines) { g.drawText(l, W / 2f, y, tp); y += size * 1.18f }
        y += 10 - size * 0.18f
        g.drawLine(W / 2f - 60, y, W / 2f + 60, y, Paint().apply { strokeWidth = 2f; color = Color.BLACK })
        y += 40
        for (l in authorLines) { g.drawText(l, W / 2f, y, authorPaint); y += 32 }
        if (tagLines.isNotEmpty()) {
            var ty = H - M - 52 - (tagLines.size - 1) * 20
            for (l in tagLines) { g.drawText(l, W / 2f, ty, tagPaint); ty += 20 }
        }
        val site = when (source) { NovelShelf.Src.AO -> "ARCHIVE OF OUR OWN"; NovelShelf.Src.SH -> "SCRIBBLE HUB"; NovelShelf.Src.RR -> "ROYAL ROAD" }
        g.drawText(site, W / 2f, H - M - 14, paint(14f, Typeface.BOLD))
        ByteArrayOutputStream().use { b -> bmp.compress(Bitmap.CompressFormat.JPEG, 85, b); bmp.recycle(); b.toByteArray() }
    }.getOrNull()
}
