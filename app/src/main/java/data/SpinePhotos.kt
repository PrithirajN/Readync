package io.github.prithirajn.readync.data

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import java.io.File

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("shelf-\\d+\\.jpg")

/**
 * Photos of the spines of the books you own, cut from a shelf photo (or one book's photo), one per
 * book, kept on this phone only. The reading room puts them on its shelves instead of a spine painted
 * from the cover, at the book's real proportions (the photo's width to its height).
 *
 * Kept in their own folder with a small index, not in the snapshot.
 */
object SpinePhotos {
    /** Where the book stands at home, from the shelf photo it was cut from. */
    data class Home(val shelf: String, val pos: Int, val photo: String, val rect: List<Double>)

    data class Spine(val file: File, val width: Int, val height: Int, val at: Long, val home: Home? = null) {
        /** Thickness over height, as photographed. */
        val aspect: Double get() = width.toDouble() / height.coerceAtLeast(1)
    }

    private const val DIR = "spines"
    private val lock = Any()
    @Volatile private var cache: Map<String, Spine>? = null

    private fun dir(context: Context) = File(context.filesDir, DIR).apply { mkdirs() }
    private fun indexFile(context: Context) = File(dir(context), "index.json")
    private fun stem(document: String) = document.replace(Regex("[^A-Za-z0-9_-]"), "_").take(120)

    fun all(context: Context): Map<String, Spine> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val out = mutableMapOf<String, Spine>()
            runCatching {
                val f = indexFile(context)
                if (f.exists()) {
                    val o = JSONObject(f.readText())
                    for (doc in o.keys()) {
                        val e = o.getJSONObject(doc)
                        val file = File(dir(context), e.getString("file"))
                        val home = e.optJSONObject("home")?.let { h ->
                            val r = h.optJSONArray("rect")
                            Home(h.optString("shelf"), h.optInt("pos"), h.optString("photo"), (0 until (r?.length() ?: 0)).map { r!!.getDouble(it) })
                        }
                        if (file.exists()) out[doc] = Spine(file, e.getInt("w"), e.getInt("h"), e.optLong("at"), home)
                    }
                }
            }
            cache = out
            return out
        }
    }

    fun get(context: Context, document: String): Spine? = all(context)[document]

    /** Saves [bmp] (upright: the spine's top at the top) as [document]'s spine, replacing any before. */
    fun save(context: Context, document: String, bmp: Bitmap, home: Home? = null) {
        synchronized(lock) {
            val current = all(context).toMutableMap()
            current[document]?.file?.delete()
            // Kept to a sensible size: the room's spine slots are 512 px tall.
            val scale = (900.0 / bmp.height).coerceAtMost(1.0)
            val out = if (scale < 1.0) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(4), (bmp.height * scale).toInt(), true) else bmp
            val file = File(dir(context), "${stem(document)}-${System.currentTimeMillis()}.jpg")
            file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            current[document] = Spine(file, out.width, out.height, System.currentTimeMillis(), home ?: current[document]?.home)
            write(context, current)
        }
    }

    /** A shelf photo kept for "where is it at home?" (scaled down), its file name. */
    fun saveShelfPhoto(context: Context, bmp: Bitmap): String {
        val d = File(dir(context), "shelves").apply { mkdirs() }
        val scale = (1600.0 / maxOf(bmp.width, bmp.height)).coerceAtMost(1.0)
        val out = if (scale < 1.0) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val name = "shelf-${System.currentTimeMillis()}.jpg"
        File(d, name).outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        return name
    }

    fun shelfPhoto(context: Context, name: String): File? =
        File(File(dir(context), "shelves"), name).takeIf { RX_1.matches(name) && it.exists() }

    /** The shelf names used so far, newest first. */
    fun shelves(context: Context): List<String> = all(context).values.mapNotNull { s -> s.home?.let { it.shelf to s.at } }
        .groupBy({ it.first }, { it.second }).entries.sortedByDescending { it.value.max() }.map { it.key }

    fun remove(context: Context, document: String) {
        synchronized(lock) {
            val current = all(context).toMutableMap()
            current.remove(document)?.file?.delete()
            write(context, current)
        }
    }

    private fun write(context: Context, map: Map<String, Spine>) {
        val o = JSONObject()
        for ((doc, s) in map) o.put(doc, JSONObject().put("file", s.file.name).put("w", s.width).put("h", s.height).put("at", s.at).apply {
            s.home?.let { h -> put("home", JSONObject().put("shelf", h.shelf).put("pos", h.pos).put("photo", h.photo).put("rect", org.json.JSONArray(h.rect))) }
        })
        val f = indexFile(context)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
        cache = map.toMap()
    }
}
