package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.counted
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import io.github.prithirajn.readync.data.Snapshot
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * The week's recap as a picture to share (4 Dec): the dates, the pages as one big figure, the days
 * as a row of bars, the other numbers in a line, what you finished, and a passage you marked.
 * Printed on the app's night paper in its inks.
 */
internal object RecapImage {
    private const val W = 1080
    private const val H = 1350

    fun share(context: Context, s: Snapshot, r: StatsMore.WeekRecap) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { runCatching {
            val bmp = draw(context, s, r)
            val uri = QuoteCard.cacheUri(context, bmp)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_TEXT, "My week in reading").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, "Share your week").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } }
    }

    private fun wrapText(text: String, p: Paint, width: Float): List<String> {
        val out = ArrayList<String>(); var line = ""
        for (w in text.split(' ')) {
            val t = if (line.isEmpty()) w else "$line $w"
            if (p.measureText(t) <= width) line = t else { if (line.isNotEmpty()) out += line; line = w }
        }
        if (line.isNotEmpty()) out += line
        return out
    }

    fun draw(context: Context, s: Snapshot, r: StatsMore.WeekRecap): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val bg = 0xFF1C1418.toInt(); val fg = 0xFFF2E7D8.toInt(); val dim = 0xFFB9A99A.toInt(); val faint = 0xFF3A2C31.toInt()
        val inks = intArrayOf(0xFFFF4F5E.toInt(), 0xFFFF7AC0.toInt(), 0xFFFFBF1F.toInt(), 0xFF22C3B0.toInt(), 0xFF8EA2FF.toInt())
        cv.drawColor(bg)
        // A fine dot grain, like the app's paper.
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x10FFFFFF }
        var y0 = 0f; while (y0 < H) { var x0 = 0f; while (x0 < W) { cv.drawCircle(x0, y0, 1.6f, dot); x0 += 16f }; y0 += 16f }
        val serif = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val serifI = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        val sans = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val sunday = r.from.plusDays(6)
        val f = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        p.typeface = sans; p.textSize = 32f; p.color = inks[4]
        cv.drawText("MY WEEK IN READING · ${r.from.format(f).uppercase()}–${sunday.format(f).uppercase()}", 72f, 120f, p)
        // The pages, big.
        p.typeface = serif; p.textSize = 230f; p.color = fg
        val big = String.format(Locale.getDefault(), "%,d", r.pages)
        cv.drawText(big, 64f, 360f, p)
        p.typeface = serifI; p.textSize = 54f
        cv.drawText("pages", 72f, 430f, p)
        r.change?.let { ch -> p.typeface = sans; p.textSize = 32f; p.color = if (ch >= 0) inks[3] else dim; cv.drawText("${if (ch >= 0) "up" else "down"} ${kotlin.math.abs(ch)}% on the week before", 260f, 428f, p) }
        // The days as bars.
        val all = io.github.prithirajn.readync.sync.Shelves.allDays(s.counted())
        val days = (0..6).map { r.from.plusDays(it.toLong()) }
        val vals = days.map { all[it.toString()] ?: 0 }
        val max = (vals.maxOrNull() ?: 0).coerceAtLeast(1)
        val bw = 96f; val gap = (W - 144f - bw * 7) / 6f; val base = 720f; val top = 500f
        for (i in 0..6) {
            val x = 72f + i * (bw + gap)
            val h = if (vals[i] == 0) 8f else (base - top) * vals[i] / max
            p.color = if (vals[i] == 0) faint else inks[i % inks.size]
            cv.drawRoundRect(RectF(x, base - h, x + bw, base), 10f, 10f, p)
            p.color = dim; p.typeface = sans; p.textSize = 28f; p.textAlign = Paint.Align.CENTER
            cv.drawText(days[i].dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()), x + bw / 2, base + 44f, p)
            p.textAlign = Paint.Align.LEFT
        }
        // The rest of the numbers.
        p.color = fg; p.strokeWidth = 3f
        cv.drawLine(72f, 812f, W - 72f, 812f, p)
        val cells = listOf("${r.days}" to "days read", "${r.minutes}" to "minutes", "${r.finished.size}" to "finished", "${r.streak}" to "day streak")
        cells.forEachIndexed { i, (n, l) ->
            val x = 72f + i * ((W - 144f) / 4)
            p.typeface = serif; p.textSize = 76f; p.color = fg; cv.drawText(n, x, 900f, p)
            p.typeface = sans; p.textSize = 28f; p.color = inks[(i + 1) % inks.size]; cv.drawText(l, x, 944f, p)
        }
        var y = 1020f
        if (r.finished.isNotEmpty()) {
            p.typeface = sans; p.textSize = 32f; p.color = dim
            for (line in wrapText("Finished " + r.finished.joinToString(", ") { it.displayTitle }, p, W - 144f).take(2)) { cv.drawText(line, 72f, y, p); y += 44f }
            y += 14f
        }
        r.highlight?.let { (t, b) ->
            p.typeface = serifI; p.textSize = 40f; p.color = fg
            val lines = wrapText("“$t”", p, W - 144f)
            val room = ((H - 150f - y) / 52f).toInt().coerceAtLeast(1)
            for ((i, line) in lines.take(room).withIndex()) { cv.drawText(if (i == room - 1 && lines.size > room) line.trimEnd('.', ',') + "…" else line, 72f, y, p); y += 52f }
            b?.let { p.typeface = sans; p.textSize = 28f; p.color = dim; cv.drawText("from ${it.displayTitle}", 72f, y + 6f, p) }
        }
        p.typeface = sans; p.textSize = 26f; p.color = dim; p.textAlign = Paint.Align.RIGHT
        cv.drawText("made with ${io.github.prithirajn.readync.Edition.name}", W - 72f, H - 60f, p)
        return bmp
    }
}
