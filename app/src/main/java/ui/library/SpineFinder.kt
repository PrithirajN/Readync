package io.github.prithirajn.readync.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.prithirajn.readync.data.Book
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("[^\\p{L}\\p{N}]+")

/**
 * Finds the spines on a photo of a shelf and which of your books each one is, all on the phone:
 * the photo is straightened (from the slant of the spines' lettering), cut into spines where strong
 * upright edges run the height of the books, and each spine's lettering (read sideways both ways by
 * ML Kit) is matched against your library's titles and authors.
 */
object SpineFinder {
    /** One spine: where it is on [Result.image], what was read on it, and the book it looks like. */
    data class Found(val rect: RectF, val text: String, val document: String?, val score: Double)

    class Result(val image: Bitmap, val spines: List<Found>)

    private class Line(val text: String, val box: RectF, val vertical: Boolean, val angle: Double)

    /** The photo upright (as the camera held it), no bigger than [maxSide] on its long side. */
    fun load(context: Context, uri: Uri, maxSide: Int = 2600): Bitmap? {
        val cr = context.contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = cr.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val degrees = runCatching {
            cr.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull().let {
            when (it) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
        return if (degrees == 0f) bmp else rotate(bmp, degrees)
    }

    private fun rotate(bmp: Bitmap, degrees: Float): Bitmap =
        Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)

    /** Lines read with the photo turned by [degrees], their boxes mapped back onto [bmp]. */
    private suspend fun read(bmp: Bitmap, degrees: Int): List<Line> {
        val turned = if (degrees == 0) bmp else rotate(bmp, degrees.toFloat())
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = suspendCancellableCoroutine { cont ->
                recognizer.process(InputImage.fromBitmap(turned, 0))
                    .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                    .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
            }
            // From the turned picture back to the photo: the inverse of the turn.
            val fwd = Matrix().apply {
                postRotate(degrees.toFloat())
                val probe = RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()); mapRect(probe)
                postTranslate(-probe.left, -probe.top)
            }
            val back = Matrix().also { fwd.invert(it) }
            return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                val b = line.boundingBox ?: return@mapNotNull null
                val r = RectF(b); back.mapRect(r)
                val p = line.cornerPoints
                val angle = if (p != null && p.size >= 2) Math.toDegrees(atan2((p[1].y - p[0].y).toDouble(), (p[1].x - p[0].x).toDouble())) else 0.0
                if (line.text.count { it.isLetterOrDigit() } < 2) null else Line(line.text, r, degrees != 0, angle)
            }
        } finally {
            recognizer.close()
        }
    }

    /** Spines on the shelf photo, each matched to one of [books] where it can be. */
    suspend fun analyse(photo: Bitmap, books: Collection<Book>): Result {
        // 1. Straighten: the spines' lettering, read sideways, should run straight across.
        val first = read(photo, 90)
        val tilts = first.filter { it.text.length >= 4 }.map { it.angle }.filter { abs(it) < 20 }.sorted()
        val tilt = if (tilts.size >= 3) tilts[tilts.size / 2] else 0.0
        val image = if (abs(tilt) > 0.8) rotate(photo, -tilt.toFloat()) else photo
        // 2. Read it every way: lettering running down (most English spines), up, and across.
        val lines = (if (image === photo) first else read(image, 90)) + read(image, 270) + read(image, 0)
        // 3. Cut it into spines.
        val segs = segments(image, lines.filter { it.vertical })
        // 4. Each spine's lettering against the library.
        val candidates = books.map { Candidate(it) }
        val found = segs.map { seg ->
            val inside = lines.filter { seg.contains(it.box.centerX(), it.box.centerY()) }.sortedBy { it.box.top }
            val text = inside.joinToString(" ") { it.text }
            Triple(seg, text, candidates.map { it to it.score(text) }.filter { it.second >= 0.55 }.sortedByDescending { it.second })
        }
        // Each book on one spine at most: the surest matches first.
        val taken = mutableSetOf<String>()
        val chosen = HashMap<Int, Pair<String, Double>>()
        found.withIndex()
            .flatMap { (i, f) -> f.third.map { Triple(i, it.first.book.document, it.second) } }
            .sortedByDescending { it.third }
            .forEach { (i, doc, s) -> if (i !in chosen && doc !in taken) { chosen[i] = doc to s; taken += doc } }
        val spines = found.withIndex().filter { (_, f) -> f.second.isNotBlank() }.map { (i, f) ->
            Found(f.first, f.second, chosen[i]?.first, chosen[i]?.second ?: 0.0)
        }
        return Result(image, mergeSplits(spines))
    }

    /** A spine cut in two (a band of gold across its middle, say) and matched to the same book both times: one spine. */
    private fun mergeSplits(list: List<Found>): List<Found> {
        val out = mutableListOf<Found>()
        for (f in list.sortedBy { it.rect.left }) {
            val last = out.lastOrNull()
            if (last != null && f.document != null && f.document == last.document && f.rect.left - last.rect.right < last.rect.width()) {
                out[out.lastIndex] = last.copy(rect = RectF(last.rect).apply { union(f.rect) }, text = last.text + " " + f.text)
            } else out += f
        }
        return out
    }

    // ---- cutting the shelf into spines ----

    /**
     * Upright strips between strong vertical edges that run most of the way down the band where the
     * lettering is; each strip's top and bottom where a strong horizontal edge crosses it.
     */
    private fun segments(image: Bitmap, lines: List<Line>): List<RectF> {
        val scale = min(1f, 900f / image.width)
        val w = (image.width * scale).toInt().coerceAtLeast(16)
        val h = (image.height * scale).toInt().coerceAtLeast(16)
        val small = Bitmap.createScaledBitmap(image, w, h, true)
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        val g = IntArray(w * h) { val c = px[it]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 }
        // The band the lettering sits in.
        var top = (h * 0.15f).toInt(); var bottom = (h * 0.85f).toInt()
        if (lines.isNotEmpty()) {
            val tops = lines.map { it.box.top * scale }.sorted(); val bots = lines.map { it.box.bottom * scale }.sorted()
            top = tops[tops.size / 5].toInt().coerceIn(1, h - 2)
            bottom = bots[bots.size * 4 / 5].toInt().coerceIn(top + 1, h - 2)
            if (bottom - top < h / 6) { val m = (top + bottom) / 2; top = (m - h / 12).coerceAtLeast(1); bottom = (m + h / 12).coerceAtMost(h - 2) }
        }
        // For each column, how much of the band an upright edge runs through.
        val col = FloatArray(w)
        for (x in 1 until w - 1) {
            var n = 0
            for (y in top..bottom) {
                val gx = abs(g[y * w + x + 1] - g[y * w + x - 1])
                val gy = abs(g[(y + 1) * w + x] - g[(y - 1) * w + x])
                if (gx > 16 && gx > gy) n++
            }
            col[x] = n.toFloat() / (bottom - top + 1)
        }
        val sm = FloatArray(w) { x -> (col[max(0, x - 1)] + col[x] * 2 + col[min(w - 1, x + 1)]) / 4 }
        val sorted = sm.sorted()
        val floor = max(0.22f, sorted[sorted.size / 2] * 2.2f)
        val gap = max(4, w / 110)
        val cuts = mutableListOf(0)
        for (x in 1 until w - 1) {
            if (sm[x] < floor) continue
            var peak = true
            for (d in -gap..gap) { val k = x + d; if (k in 0 until w && k != x && sm[k] > sm[x]) { peak = false; break } }
            if (peak && x - cuts.last() >= gap) cuts += x
        }
        cuts += w - 1
        val out = mutableListOf<RectF>()
        for (i in 0 until cuts.size - 1) {
            val x0 = cuts[i]; val x1 = cuts[i + 1]
            if (x1 - x0 < max(3, w / 140) || x1 - x0 > w / 3) continue
            // Its top and bottom: the strongest horizontal edge above and below the band.
            fun rowEdge(y: Int): Float {
                var n = 0
                for (x in x0 + 1 until x1) if (abs(g[(y + 1) * w + x] - g[(y - 1) * w + x]) > 18) n++
                return n.toFloat() / (x1 - x0)
            }
            var bestTop = (top - (bottom - top) * 0.15f).toInt().coerceAtLeast(1); var bt = 0.35f
            for (y in max(1, top - (bottom - top)) until top) { val e = rowEdge(y); if (e > bt) { bt = e; bestTop = y } }
            var bestBot = (bottom + (bottom - top) * 0.15f).toInt().coerceAtMost(h - 2); var bb = 0.35f
            for (y in bottom + 1 until min(h - 1, bottom + (bottom - top))) { val e = rowEdge(y); if (e > bb) { bb = e; bestBot = y } }
            out += RectF(x0 / scale, bestTop / scale, x1 / scale, bestBot / scale)
        }
        return out
    }

    // ---- matching lettering to the library ----

    private val STOP = setOf("the", "and", "of", "a", "an", "to", "in", "for", "on", "with", "book", "volume", "vol", "novel", "edition", "de", "la", "le")

    private fun words(s: String?): List<String> =
        (s ?: "").lowercase().replace(RX_1, " ").trim().split(' ').filter { it.isNotEmpty() }

    private class Candidate(val book: Book) {
        val title: List<String> = words(book.displayTitle.substringBefore(':')).let { all -> all.filter { it.length >= 3 && it !in STOP }.ifEmpty { all } }
        val authorLast: String? = words(book.author?.split(',', '&')?.firstOrNull()).lastOrNull()?.takeIf { it.length >= 3 }

        fun score(text: String): Double {
            if (title.isEmpty()) return 0.0
            val read = words(text)
            if (read.isEmpty()) return 0.0
            val joined = read.joinToString("")
            val hits = title.count { t -> read.any { r -> near(t, r) } || (t.length >= 5 && joined.contains(t)) }
            var s = hits.toDouble() / title.size
            // One short word (a one-word title) needs its author too.
            if (title.size == 1 && title[0].length < 6) s *= 0.75
            if (authorLast != null && (read.any { near(authorLast, it) } || joined.contains(authorLast))) s += 0.3
            return min(1.0, s)
        }
    }

    /** The same word, allowing one slip of the reading for longer words. */
    private fun near(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 5 || abs(a.length - b.length) > 1) return false
        return edits(a, b) <= 1
    }

    private fun edits(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    /** The spine cut out of the picture, upright. */
    fun crop(image: Bitmap, r: RectF): Bitmap {
        val x0 = r.left.toInt().coerceIn(0, image.width - 2); val y0 = r.top.toInt().coerceIn(0, image.height - 2)
        val x1 = r.right.toInt().coerceIn(x0 + 1, image.width); val y1 = r.bottom.toInt().coerceIn(y0 + 1, image.height)
        return Bitmap.createBitmap(image, x0, y0, x1 - x0, y1 - y0)
    }

    /** For one book's photo: its spine (the strip that reads as it, else the middle one), for a starting crop. */
    suspend fun findOne(photo: Bitmap, book: Book): Result {
        val r = analyse(photo, listOf(book))
        val hit = r.spines.filter { it.document == book.document }.maxByOrNull { it.score }
            ?: r.spines.minByOrNull { abs(it.rect.centerX() - r.image.width / 2f) }
        val rect = hit?.rect ?: RectF(r.image.width * 0.42f, r.image.height * 0.1f, r.image.width * 0.58f, r.image.height * 0.9f)
        return Result(r.image, listOf(Found(rect, hit?.text ?: "", book.document, hit?.score ?: 0.0)))
    }
}
