package io.github.prithirajn.readync.data

import android.content.Context
import org.json.JSONObject

/** Books you've lent: who has each and since when. Kept on this phone. */
object Lending {
    data class Loan(val to: String, val at: Long)

    private fun prefs(context: Context) = context.getSharedPreferences("lending", Context.MODE_PRIVATE)

    fun all(context: Context): Map<String, Loan> = runCatching {
        val o = JSONObject(prefs(context).getString("loans", "{}") ?: "{}")
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { Loan(it.optString("to"), it.optLong("at")) } }
    }.getOrDefault(emptyMap())

    /** Lends [document] to [to]; null or blank marks it back. */
    fun set(context: Context, document: String, to: String?) {
        val o = runCatching { JSONObject(prefs(context).getString("loans", "{}") ?: "{}") }.getOrDefault(JSONObject())
        if (to.isNullOrBlank()) o.remove(document)
        else o.put(document, JSONObject().put("to", to.trim().take(60)).put("at", System.currentTimeMillis() / 1000))
        prefs(context).edit().putString("loans", o.toString()).apply()
    }
}
