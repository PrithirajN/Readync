package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import org.json.JSONArray
import org.json.JSONObject

/**
 * Every price alert (5 Dec): a drop, your price reached, back in stock or newly at a shop, kept
 * for Deals › Alerts to look back on, notified or not. The newest 150, for 120 days, in the
 * snapshot's extras.
 */
object PriceAlerts {
    const val KEY = "priceAlerts"
    private const val KEEP = 150
    private const val DAYS = 120L

    /**
     * One alert: [watch] is its price watch's key; [kind] "drop", "target" (your price reached),
     * "back" (in stock again) or "new" (on sale there for the first time); [at] unix seconds.
     */
    data class Alert(
        val watch: String, val title: String, val kind: String, val store: String,
        val price: Double?, val mrp: Double?, val format: String?, val at: Long,
    ) {
        fun json(): JSONObject = JSONObject().put("w", watch).put("t", title).put("k", kind).put("s", store)
            .put("p", price ?: JSONObject.NULL).put("m", mrp ?: JSONObject.NULL).put("f", format ?: JSONObject.NULL).put("a", at)
    }

    private fun parse(o: JSONObject): Alert? = runCatching {
        Alert(
            o.getString("w"), o.optString("t"), o.optString("k", "drop"), o.optString("s"),
            o.optDouble("p").takeIf { !it.isNaN() }, o.optDouble("m").takeIf { !it.isNaN() },
            o.optString("f").takeIf { it.isNotBlank() && it != "null" }, o.optLong("a"),
        )
    }.getOrNull()

    /** The alerts kept, newest first. */
    fun list(s: Snapshot): List<Alert> {
        val raw = s.extras[KEY] ?: return emptyList()
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::parse) }.sortedByDescending { it.at }
    }

    /** When Alerts was last opened (unix seconds), for its count of new ones. */
    fun seenAt(s: Snapshot): Long = s.extras["$KEY.seen"]?.toLongOrNull() ?: 0L

    fun unseen(s: Snapshot): Int { val seen = seenAt(s); return list(s).count { it.at > seen } }

    fun markSeen(store: Store) {
        val now = System.currentTimeMillis() / 1000
        store.update { it.copy(extras = it.extras + ("$KEY.seen" to now.toString())) }
    }

    fun add(store: Store, alerts: List<Alert>) {
        if (alerts.isEmpty()) return
        val cutoff = System.currentTimeMillis() / 1000 - DAYS * 86_400
        store.update { s ->
            // The same alert said twice (the app and the background job both check) kept once.
            val all = (alerts + list(s)).filter { it.at >= cutoff }
                .distinctBy { Triple(it.watch, it.store, it.kind to it.at) }
                .sortedByDescending { it.at }.take(KEEP)
            s.copy(extras = s.extras + (KEY to JSONArray().apply { all.forEach { put(it.json()) } }.toString()))
        }
    }

    /** Alerts about a price watch that's gone (stopped tracking) left out of the count, kept in the list. */
    fun tracked(s: Snapshot, a: Alert): Boolean = a.watch in s.priceWatch
}
