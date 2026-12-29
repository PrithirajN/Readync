package io.github.prithirajn.readync.source

import org.json.JSONObject
import java.io.File

/**
 * The words at the place you last listened to in each book's audiobook (worked out by listening,
 * in the book's own text), with how far through the book that is. With them another app's
 * edition of the book (Readest's) can be put at the very sentence, by finding the same words there.
 * Only used while the book is still at that place.
 */
object HeardPlaces {
    @Volatile var dir: File? = null
    private const val NAME = "heard-places.json"
    private const val KEEP = 1000

    data class Place(val words: String, val percentage: Double, val at: Long)

    @Volatile private var cached: Map<String, Place>? = null

    /** Drops what was read, so the file is read again (tests). */
    internal fun forget() { cached = null }

    @Synchronized fun all(): Map<String, Place> {
        cached?.let { return it }
        val o = dir?.let { File(it, NAME) }?.takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val out = HashMap<String, Place>()
        o?.keys()?.forEach { doc ->
            val p = o.optJSONObject(doc) ?: return@forEach
            val w = p.optString("w", "").takeIf { it.isNotBlank() } ?: return@forEach
            out[doc] = Place(w, p.optDouble("pct", -1.0).takeIf { it in 0.0..1.0 } ?: return@forEach, p.optLong("at"))
        }
        return out.also { cached = it }
    }

    /** Keeps [words] (the text from the heard place on) as [document]'s place at [percentage]. */
    @Synchronized fun remember(document: String, words: String, percentage: Double, now: Long = System.currentTimeMillis() / 1000) {
        val w = words.replace(Regex("\\s+"), " ").trim().take(200)
        if (w.length < 25 || percentage !in 0.0..1.0) return
        val next = HashMap(all())
        next[document] = Place(w, percentage, now)
        val kept = if (next.size > KEEP) next.entries.sortedByDescending { it.value.at }.take(KEEP).associate { it.key to it.value } else next
        cached = kept
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val o = JSONObject()
            for ((doc, p) in kept) o.put(doc, JSONObject().put("w", p.words).put("pct", p.percentage).put("at", p.at))
            val tmp = File(d, "$NAME.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(File(d, NAME))
        }
    }

    /** The book's heard place, only while the book is still there ([percentage] within 3%). */
    fun of(document: String, percentage: Double): Place? =
        all()[document]?.takeIf { kotlin.math.abs(it.percentage - percentage) <= 0.03 }
}
