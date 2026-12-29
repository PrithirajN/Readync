package io.github.prithirajn.readync.data

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your library and bookshop cards in one place: each one's name, number and barcode kind, to show at
 * the counter as a barcode drawn on the phone. Added by scanning the card or typing its number.
 * Kept on this phone only.
 */
object Cards {
    data class Card(val name: String, val number: String, val format: String)

    private fun prefs(c: Context) = c.getSharedPreferences("cards", Context.MODE_PRIVATE)

    fun all(c: Context): List<Card> = runCatching {
        val a = JSONArray(prefs(c).getString("cards", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Card(o.getString("n"), o.getString("v"), o.optString("f", "CODE_128")) } }
    }.getOrDefault(emptyList())

    private fun save(c: Context, list: List<Card>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("n", it.name).put("v", it.number).put("f", it.format)) }
        prefs(c).edit().putString("cards", a.toString()).apply()
    }

    fun add(c: Context, card: Card) = save(c, all(c).filter { it.number != card.number } + card)
    fun remove(c: Context, number: String) = save(c, all(c).filter { it.number != number })

    /** ML Kit's barcode format number as a ZXing name. */
    fun formatOf(mlkit: Int): String = when (mlkit) {
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_CODE_39 -> "CODE_39"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_CODE_93 -> "CODE_93"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_CODABAR -> "CODABAR"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_EAN_13 -> "EAN_13"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_EAN_8 -> "EAN_8"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_UPC_A -> "UPC_A"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_ITF -> "ITF"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE -> "QR_CODE"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_PDF417 -> "PDF_417"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_AZTEC -> "AZTEC"
        else -> "CODE_128"
    }

    /** The card's barcode, black on white, [w] × [h] (square for QR and the like). */
    fun barcode(card: Card, w: Int, h: Int): Bitmap? = runCatching {
        val fmt = runCatching { com.google.zxing.BarcodeFormat.valueOf(card.format) }.getOrDefault(com.google.zxing.BarcodeFormat.CODE_128)
        val square = fmt == com.google.zxing.BarcodeFormat.QR_CODE || fmt == com.google.zxing.BarcodeFormat.DATA_MATRIX || fmt == com.google.zxing.BarcodeFormat.AZTEC
        val bw = if (square) minOf(w, h * 2) else w
        val bh = if (square) bw else h
        val m = com.google.zxing.MultiFormatWriter().encode(card.number, fmt, bw, bh, mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
        val bmp = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888)
        for (y in 0 until m.height) for (x in 0 until m.width) bmp.setPixel(x, y, if (m.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        bmp
    }.getOrNull()
}
