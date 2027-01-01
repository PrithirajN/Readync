package io.github.prithirajn.readync.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.googlecode.tesseract.android.TessBaseAPI
import io.github.prithirajn.readync.sync.PageLang
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Reads pages that aren't in the Latin alphabet, on the phone, with Tesseract (Apache 2.0). A language's
 * file is fetched once from Tesseract's own GitHub and checked against its known fingerprint; the photo
 * never leaves the phone.
 */
object OpenReader {
    class Word(val text: String, val box: Rect)
    class Line(val text: String, val box: Rect, val words: List<Word>)

    /** The longest side a page is read at: enough for small print, and still a few seconds. */
    private const val SIDE = 2600

    private fun home(context: Context) = File(context.noBackupFilesDir, "reader")
    private fun file(context: Context, lang: PageLang.Lang) = File(home(context), "tessdata/${lang.code}.traineddata")
    fun has(context: Context, lang: PageLang.Lang) = file(context, lang).length() == lang.bytes.toLong()

    /** Fetches [lang]'s file if it isn't here. Not on the main thread. */
    @Synchronized
    fun fetch(context: Context, lang: PageLang.Lang, progress: (Float) -> Unit = {}) {
        if (has(context, lang)) return
        val to = file(context, lang).apply { parentFile?.mkdirs() }
        val tmp = File(to.path + ".tmp")
        try {
            val c = URL(PageLang.FILES + lang.code + ".traineddata").openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            val sha = MessageDigest.getInstance("SHA-256")
            try {
                if (c.responseCode != 200) throw IllegalStateException("GitHub answered ${c.responseCode}")
                c.inputStream.use { i -> tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024); var got = 0L
                    while (true) {
                        val n = i.read(buf); if (n < 0) break
                        o.write(buf, 0, n); sha.update(buf, 0, n); got += n
                        if (got > lang.bytes) break
                        progress(got.toFloat() / lang.bytes)
                    }
                } }
            } finally { c.disconnect() }
            val is256 = sha.digest().joinToString("") { "%02x".format(it) }
            if (is256 != lang.sha256) throw IllegalStateException("the file didn't arrive whole")
            if (!tmp.renameTo(to)) throw IllegalStateException("no room to keep it")
        } catch (e: java.io.IOException) {
            throw IllegalStateException("Couldn't get the ${lang.name} reader (${lang.size}). Check your internet and take the photo again.")
        } catch (e: IllegalStateException) {
            throw IllegalStateException("Couldn't get the ${lang.name} reader: ${e.message}. Try again.")
        } finally { tmp.delete() }
    }

    /** [bmp] no bigger than is read well, as its own copy when it had to change. */
    fun fitted(bmp: Bitmap): Bitmap {
        val k = SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        return if (k >= 1f) bmp else Bitmap.createScaledBitmap(bmp, Math.round(bmp.width * k), Math.round(bmp.height * k), true)
    }

    /** The lines of [bmp], top to bottom as Tesseract orders them, their boxes in its pixels. */
    @Synchronized
    fun read(context: Context, bmp: Bitmap, lang: PageLang.Lang): List<Line> {
        fetch(context, lang)
        val even = evened(bmp)
        val tess = TessBaseAPI()
        try {
            if (!tess.init(home(context).path + "/", lang.code)) { file(context, lang).delete(); throw IllegalStateException("The ${lang.name} reader didn't open. Take the photo again to fetch it afresh.") }
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            tess.setImage(even)
            if (tess.utF8Text.isNullOrBlank()) return emptyList()
            val it = tess.resultIterator ?: return emptyList()
            val lines = ArrayList<Line>()
            val line = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE; val word = TessBaseAPI.PageIteratorLevel.RIL_WORD
            var words = ArrayList<Word>(); var box: Rect? = null; val sure = ArrayList<Float>()
            fun done() {
                val text = PageLang.unspaced(words.joinToString(" ") { w -> w.text })
                // Specks, creases and the table under the book come out as lines it's very unsure of. A word it's
                // unsure of inside a line stays: a misspelt one is seen and put right, a missing one isn't.
                box?.let { b -> if (words.isNotEmpty() && (sure.average() >= 30 || text.all { c -> c.isDigit() })) lines += Line(text, b, words) }
                words = ArrayList(); sure.clear()
            }
            it.begin()
            do {
                if (it.isAtBeginningOf(line)) { done(); box = it.getBoundingRect(line) }
                val t = it.getUTF8Text(word)?.trim().orEmpty()
                if (t.isNotEmpty()) { words.add(Word(t, it.getBoundingRect(word))); sure.add(it.confidence(word)) }
            } while (it.next(word))
            done()
            it.delete()
            // A number alone at the head or foot is often passed over on a whole page: those strips once more, digits only.
            if (lines.none { l -> l.text.length <= 5 && l.text.any { c -> c.isDigit() } }) {
                val own = own(lang)
                tess.setVariable("tessedit_char_whitelist", "0123456789$own")
                tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                val top = lines.minOf { l -> l.box.top }; val low = lines.maxOf { l -> l.box.bottom }
                // Under the last line, else over the first; the photo's own edges cut off (the table beside the book spoils the reading).
                run@ for (foot in listOf(true, false)) for (cut in listOf(0.05f, 0.015f, 0.09f)) {
                    val side = (even.width * cut).toInt(); val end = (even.height * cut).toInt()
                    val strip = if (foot) Rect(side, low + 4, even.width - side, even.height - end) else Rect(side, end, even.width - side, top - 4)
                    if (strip.height() < 24) continue
                    tess.setRectangle(strip)
                    if (tess.utF8Text.isNullOrBlank()) continue
                    val n = tess.resultIterator ?: continue
                    val before = lines.size
                    n.begin()
                    do {
                        val t = n.getUTF8Text(word)?.trim().orEmpty()
                        if (t.length in 1..4 && t.all { c -> c.isDigit() }) { val r = n.getBoundingRect(word); lines += Line(t, r, listOf(Word(t, r))) }
                    } while (n.next(word))
                    n.delete()
                    if (lines.size > before) break@run
                }
            }
            return lines
        } finally {
            tess.recycle()
            even.recycle()
        }
    }

    /** The ten digits of [lang]'s script. */
    private fun own(lang: PageLang.Lang): String = (0x0600..0x17FF).filter { Character.isDigit(it) && Character.UnicodeScript.of(it) == lang.script }
        .ifEmpty { if (lang.script == Character.UnicodeScript.ARABIC) (0x0660..0x0669) + (0x06F0..0x06F9) else emptyList() }.joinToString("") { String(Character.toChars(it)) }

    private const val BLOCK = 16

    /**
     * The page in grey with its shadows taken out: how light the bare paper is, block by block, and every
     * dot measured against it ([colour]: kept in colour, to look for a highlighter pen). Without this a page lit from one side loses a third of its letters or more.
     */
    internal fun evened(bmp: Bitmap, colour: Boolean = false): Bitmap {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val was = if (colour) px.copyOf() else null
        for (i in px.indices) { val p = px[i]; px[i] = (77 * (p shr 16 and 0xFF) + 151 * (p shr 8 and 0xFF) + 28 * (p and 0xFF)) shr 8 }
        val gw = (w + BLOCK - 1) / BLOCK; val gh = (h + BLOCK - 1) / BLOCK
        val light = FloatArray(gw * gh); val some = IntArray(BLOCK * BLOCK / 4 + BLOCK)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            var n = 0; var y = gy * BLOCK
            while (y < minOf(h, (gy + 1) * BLOCK)) { var x = gx * BLOCK; while (x < minOf(w, (gx + 1) * BLOCK)) { some[n++] = px[y * w + x]; x += 2 }; y += 2 }
            java.util.Arrays.sort(some, 0, n); light[gy * gw + gx] = some[(n * 0.9f).toInt().coerceAtMost(n - 1)].toFloat()
        }
        val paper = FloatArray(gw * gh); val near = FloatArray(49)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            var n = 0
            for (y in maxOf(0, gy - 3)..minOf(gh - 1, gy + 3)) for (x in maxOf(0, gx - 3)..minOf(gw - 1, gx + 3)) near[n++] = light[y * gw + x]
            java.util.Arrays.sort(near, 0, n); paper[gy * gw + gx] = near[(n * 0.7f).toInt().coerceAtMost(n - 1)].coerceAtLeast(1f)
        }
        for (y in 0 until h) {
            val fy = ((y + 0.5f) / BLOCK - 0.5f).coerceIn(0f, gh - 1f); val y0 = fy.toInt(); val y1 = minOf(y0 + 1, gh - 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) / BLOCK - 0.5f).coerceIn(0f, gw - 1f); val x0 = fx.toInt(); val x1 = minOf(x0 + 1, gw - 1); val tx = fx - x0
                val top = paper[y0 * gw + x0] * (1 - tx) + paper[y0 * gw + x1] * tx; val low = paper[y1 * gw + x0] * (1 - tx) + paper[y1 * gw + x1] * tx
                val k = 255f / (top * (1 - ty) + low * ty)
                if (was != null) {
                    val p = was[y * w + x]
                    px[y * w + x] = (0xFF shl 24) or ((p shr 16 and 0xFF) * k).toInt().coerceAtMost(255).shl(16) or ((p shr 8 and 0xFF) * k).toInt().coerceAtMost(255).shl(8) or ((p and 0xFF) * k).toInt().coerceAtMost(255)
                    continue
                }
                val v = (px[y * w + x] * k).toInt().coerceIn(0, 255)
                px[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
