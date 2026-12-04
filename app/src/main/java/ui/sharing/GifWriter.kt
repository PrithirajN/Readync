package io.github.prithirajn.readync.ui

import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream

/**
 * A small animated-GIF writer for Wrapped's scenes (4 Dec): frames of ARGB pixels, each with its own
 * 256-colour palette (the commonest colours, which suits the scenes' flat ink fields), LZW-packed,
 * looping for ever.
 */
internal class GifWriter(file: File, private val w: Int, private val h: Int) {
    private val out: OutputStream = BufferedOutputStream(file.outputStream(), 1 shl 16)

    init {
        out.write("GIF89a".toByteArray())
        short(w); short(h)
        out.write(0x70) // no global table, 8 bits of colour resolution
        out.write(0); out.write(0)
        // Loop for ever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11)); out.write("NETSCAPE2.0".toByteArray())
        out.write(byteArrayOf(3, 1, 0, 0, 0))
    }

    /** One frame of [w]×[h] pixels, shown for [delayMs]. */
    fun frame(px: IntArray, delayMs: Int) {
        val (palette, idx) = quantize(px)
        // Graphic control: the delay, in hundredths.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); short((delayMs / 10).coerceAtLeast(2)); out.write(0); out.write(0)
        out.write(0x2C); short(0); short(0); short(w); short(h)
        out.write(0x87) // a local table of 256 colours
        for (c in palette) { out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF) }
        lzw(idx)
    }

    fun finish() { out.write(0x3B); out.flush(); out.close() }

    private fun short(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }

    /** The 256 commonest colours (on a 5-5-5 grid), and each pixel's nearest of them. */
    private fun quantize(px: IntArray): Pair<IntArray, ByteArray> {
        val hist = IntArray(32768)
        for (c in px) hist[((c shr 9) and 0x7C00) or ((c shr 6) and 0x3E0) or ((c shr 3) and 0x1F)]++
        val bins = hist.indices.filter { hist[it] > 0 }.sortedByDescending { hist[it] }.take(256)
        val palette = IntArray(256)
        for ((i, b) in bins.withIndex()) palette[i] = (((b shr 10) and 31) * 255 / 31 shl 16) or (((b shr 5) and 31) * 255 / 31 shl 8) or ((b and 31) * 255 / 31)
        val n = bins.size.coerceAtLeast(1)
        val map = IntArray(32768) { -1 }
        val idx = ByteArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            val k = ((c shr 9) and 0x7C00) or ((c shr 6) and 0x3E0) or ((c shr 3) and 0x1F)
            var m = map[k]
            if (m < 0) {
                val r = (k shr 10) and 31; val g = (k shr 5) and 31; val b = k and 31
                var best = 0; var bd = Int.MAX_VALUE
                for (j in 0 until n) {
                    val p = palette[j]
                    val dr = r - (((p shr 16) and 0xFF) * 31 / 255); val dg = g - (((p shr 8) and 0xFF) * 31 / 255); val db = b - ((p and 0xFF) * 31 / 255)
                    val d = dr * dr * 3 + dg * dg * 4 + db * db * 2
                    if (d < bd) { bd = d; best = j; if (d == 0) break }
                }
                m = best; map[k] = m
            }
            idx[i] = m.toByte()
        }
        return palette to idx
    }

    /** LZW, 8-bit codes, as GIF wants, in sub-blocks of at most 255 bytes. */
    private fun lzw(idx: ByteArray) {
        val minSize = 8
        out.write(minSize)
        val clear = 1 shl minSize; val eoi = clear + 1
        val block = ByteArray(255); var blen = 0
        var acc = 0; var bits = 0
        fun put(code: Int, size: Int) {
            acc = acc or (code shl bits); bits += size
            while (bits >= 8) {
                block[blen++] = (acc and 0xFF).toByte(); acc = acc ushr 8; bits -= 8
                if (blen == 255) { out.write(255); out.write(block, 0, 255); blen = 0 }
            }
        }
        val dict = HashMap<Int, Int>(8192)
        var next = eoi + 1; var size = minSize + 1
        put(clear, size)
        var prefix = idx[0].toInt() and 0xFF
        for (i in 1 until idx.size) {
            val k = idx[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            val found = dict[key]
            if (found != null) { prefix = found; continue }
            put(prefix, size)
            if (next < 4096) {
                dict[key] = next++
                if (next > (1 shl size) && size < 12) size++
            } else {
                put(clear, size); dict.clear(); next = eoi + 1; size = minSize + 1
            }
            prefix = k
        }
        put(prefix, size)
        put(eoi, size)
        if (bits > 0) { block[blen++] = (acc and 0xFF).toByte(); if (blen == 255) { out.write(255); out.write(block, 0, 255); blen = 0 } }
        if (blen > 0) { out.write(blen); out.write(block, 0, blen) }
        out.write(0)
    }

    companion object {
        fun save(context: android.content.Context, f: File): Boolean {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, f.name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/gif")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/" + io.github.prithirajn.readync.Edition.name)
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val cr = context.contentResolver
            val uri = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            cr.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } } ?: return false
            cr.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return true
        }

        fun share(context: android.content.Context, f: File, text: String) {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".pages", f)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "image/gif"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_TEXT, text)
                clipData = android.content.ClipData.newRawUri("Wrapped", uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(android.content.Intent.createChooser(send, "Share your Wrapped").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
