package io.github.prithirajn.readync.source

import org.json.JSONObject
import java.io.File

/**
 * KOReader's exact place in each book (its XPointer, from the book's sidecar or a sync plugin's
 * position file), with the percentage it came with and when it was saved. Kept in one small file so
 * an audiobook can be placed at the very sentence you stopped at in KOReader, not near a percentage.
 * Only ever used while the book is still at that percentage here.
 */
object KoReadingPlaces {
    @Volatile var dir: File? = null
    private const val NAME = "ko-places.json"

    /** KOReader's own file for a book (the very file its places are in), when Readync can read it. Set by the sync. */
    @Volatile var fileOf: ((document: String) -> EpubText.Book?)? = null

    fun fileFor(document: String): EpubText.Book? = runCatching { fileOf?.invoke(document) }.getOrNull()
    private const val KEEP = 2000

    /** [file]: the KOReader file's own id (its partial MD5) the XPointer belongs to, when known. */
    data class Place(val xpointer: String, val percentage: Double, val at: Long, val file: String? = null)

    @Volatile private var cached: Map<String, Place>? = null

    /** Drops what was read, so the file is read again (tests). */
    internal fun forget() { cached = null }

    @Synchronized fun all(): Map<String, Place> {
        cached?.let { return it }
        val f = dir?.let { File(it, NAME) }
        val o = f?.takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val out = HashMap<String, Place>()
        o?.keys()?.forEach { doc ->
            val p = o.optJSONObject(doc) ?: return@forEach
            val xp = p.optString("xp", "").takeIf { it.startsWith("/body") } ?: return@forEach
            out[doc] = Place(xp, p.optDouble("pct", -1.0).takeIf { it in 0.0..1.0 } ?: return@forEach, p.optLong("at"),
                p.optString("file", "").takeIf { it.isNotEmpty() })
        }
        return out.also { cached = it }
    }

    /** Keeps the newest place for each book in [places] (document -> XPointer and percentage). */
    @Synchronized fun remember(places: Map<String, Pair<String, Double>>, now: Long = System.currentTimeMillis() / 1000, files: Map<String, String> = emptyMap()) {
        if (places.isEmpty()) return
        val next = HashMap(all())
        for ((doc, p) in places) next[doc] = Place(p.first, p.second, now, files[doc])
        val kept = if (next.size > KEEP) next.entries.sortedByDescending { it.value.at }.take(KEEP).associate { it.key to it.value } else next
        cached = kept
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val o = JSONObject()
            for ((doc, p) in kept) o.put(doc, JSONObject().put("xp", p.xpointer).put("pct", p.percentage).put("at", p.at).apply { p.file?.let { put("file", it) } })
            val tmp = File(d, "$NAME.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(File(d, NAME))
        }
    }

    /** The book's KOReader place, only while the book is still where that place was ([percentage] within 2%). */
    fun of(document: String, percentage: Double): Place? =
        all()[document]?.takeIf { kotlin.math.abs(it.percentage - percentage) <= 0.02 }
}
