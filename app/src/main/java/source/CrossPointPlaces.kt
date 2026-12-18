package io.github.prithirajn.readync.source

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The exact places (KOReader XPointers) your reader reported for each book through your CrossPoint
 * sync account, the last few per book, with the percentage each came with. When the reader goes
 * back (a book's file replaced over USB or from Calibre starts again from the beginning) and you
 * choose "Move it back", the place Readync kept is sent with its exact XPointer, so the reader
 * returns to that paragraph and not only near the percentage.
 */
object CrossPointPlaces {
    @Volatile var dir: File? = null
    private const val NAME = "cp-places.json"
    private const val PER_BOOK = 8
    private const val BOOKS = 3000

    data class Place(val xpointer: String, val percentage: Double, val at: Long)

    @Volatile private var cached: Map<String, List<Place>>? = null

    /** Drops what was read, so the file is read again (tests). */
    internal fun forget() { cached = null }

    @Synchronized fun all(): Map<String, List<Place>> {
        cached?.let { return it }
        val o = dir?.let { File(it, NAME) }?.takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val out = HashMap<String, List<Place>>()
        o?.keys()?.forEach { doc ->
            val arr = o.optJSONArray(doc) ?: return@forEach
            out[doc] = (0 until arr.length()).mapNotNull { i ->
                val p = arr.optJSONObject(i) ?: return@mapNotNull null
                val xp = p.optString("xp", "").takeIf { it.startsWith("/body") } ?: return@mapNotNull null
                val pct = p.optDouble("pct", -1.0).takeIf { it in 0.0..1.0 } ?: return@mapNotNull null
                Place(xp, pct, p.optLong("at"))
            }
        }
        return out.also { cached = it }
    }

    /** Keeps the reported places ([places]: document, XPointer, percentage, unix seconds); others are ignored. */
    @Synchronized fun remember(places: List<Triple<String, String, Pair<Double, Long>>>) {
        val fresh = places.filter { it.second.startsWith("/body") && it.second.length < 4096 && it.third.first in 0.0..1.0 }
        if (fresh.isEmpty()) return
        val next = HashMap(all())
        for ((doc, xp, pa) in fresh) {
            val list = (next[doc] ?: emptyList()) + Place(xp, pa.first, pa.second)
            next[doc] = list.distinctBy { it.xpointer to it.percentage }.sortedBy { it.at }.takeLast(PER_BOOK)
        }
        val kept = if (next.size > BOOKS) next.entries.sortedByDescending { e -> e.value.maxOf { it.at } }.take(BOOKS).associate { it.key to it.value } else next
        cached = kept
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            val o = JSONObject()
            for ((doc, list) in kept) o.put(doc, JSONArray().apply { for (p in list) put(JSONObject().put("xp", p.xpointer).put("pct", p.percentage).put("at", p.at)) })
            val tmp = File(d, "$NAME.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(File(d, NAME))
        }
    }

    /** The reader's own exact place for [document] at [percentage] (the very position kept here), or null. */
    fun of(document: String, percentage: Double): Place? =
        all()[document]?.filter { kotlin.math.abs(it.percentage - percentage) <= 0.002 }?.maxByOrNull { it.at }
}
