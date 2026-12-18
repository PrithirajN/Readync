package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.ReadDay

/**
 * Reading days from one source (Readest's statistics, KOReader's, Audiobookshelf's listening),
 * put on the books without anything counted twice:
 *
 * - A source's days for a book are worked out again from everything it has given so far and
 *   replace that source's earlier days for the book, so a session or page sent again (longer now)
 *   isn't added on top of itself.
 * - A day another source measured stays as it is (the reader that measured it first); a day only
 *   estimated from the book's moves gives way.
 */
object SourceDays {
    fun merge(
        days: Map<String, Map<String, ReadDay>>,
        source: String,
        computed: Map<String, Map<String, ReadDay>>,
    ): Map<String, Map<String, ReadDay>> {
        if (computed.isEmpty()) return days
        val out = HashMap(days)
        for ((doc, fresh) in computed) {
            val have = days[doc] ?: emptyMap()
            // This source's earlier days go; others' stay.
            val next = LinkedHashMap(have.filterValues { it.source != source })
            for ((day, d) in fresh) {
                val cur = next[day]
                if (cur != null && cur.source != ReadPace.SOURCE) continue
                next[day] = d.copy(source = source)
            }
            if (next != have) out[doc] = next
        }
        return out
    }

    /** Print pages for [read] of a source's own [total] pages, on the book's scale ([bookPages]). */
    fun printPages(read: Int, total: Int, bookPages: Int): Int =
        if (total <= 0 || read <= 0) 0 else Math.round(read.toDouble() * bookPages / total).toInt().coerceAtLeast(1)
}

/**
 * What a source gave so far (Readest's page reads, Audiobookshelf's listening sessions), kept by
 * key in one small file, so its days can be worked out again from all of it (see [SourceDays]).
 * A key sent again replaces what it held. The oldest go past [keep].
 */
class KeptRows(private val name: String, private val keep: Int = 60_000) {
    @Volatile private var cached: LinkedHashMap<String, org.json.JSONArray>? = null

    private fun file() = dir?.let { java.io.File(it, "$name.json") }

    @Synchronized fun all(): Map<String, org.json.JSONArray> {
        cached?.let { return it }
        val o = file()?.takeIf { it.isFile }?.let { runCatching { org.json.JSONObject(it.readText()) }.getOrNull() }
        val out = LinkedHashMap<String, org.json.JSONArray>()
        o?.keys()?.forEach { k -> o.optJSONArray(k)?.let { out[k] = it } }
        return out.also { cached = it }
    }

    @Synchronized fun put(rows: Map<String, org.json.JSONArray>) {
        if (rows.isEmpty()) return
        val next = LinkedHashMap(all())
        for ((k, v) in rows) { next.remove(k); next[k] = v }
        while (next.size > keep) next.remove(next.keys.first())
        cached = next
        val f = file() ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val o = org.json.JSONObject()
            for ((k, v) in next) o.put(k, v)
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        }
    }

    /** Drops what was read, so the file is read again (tests). */
    internal fun forget() { cached = null }

    companion object {
        @Volatile var dir: java.io.File? = null
    }
}
