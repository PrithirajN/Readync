package io.github.prithirajn.readync.send

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * A newer Send to Readync on GitHub: its own release in PrithirajN/Readync (tag "send", a
 * pre-release so Readync's updates never pick it), with Readync-Send.apk and "Readync Send 1.2.0"
 * in its notes. Looked at once a day, or when asked.
 */
object Updates {
    const val DOWNLOAD = "https://github.com/PrithirajN/Readync/releases/download/send/Readync-Send.apk"
    private const val LATEST = "https://api.github.com/repos/PrithirajN/Readync/releases/tags/send"

    /** The newer version's name, or null when this one is the newest (or the notes don't say). */
    fun newer(current: String): String? {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) return null
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            val hasApk = (0 until (o.optJSONArray("assets")?.length() ?: 0)).any { o.getJSONArray("assets").getJSONObject(it).optString("name") == "Readync-Send.apk" }
            if (!hasApk) return null
            val v = versionIn(o.optString("body")) ?: return null
            return v.takeIf { isNewer(it, current) }
        } finally { c.disconnect() }
    }

    fun versionIn(notes: String): String? = Regex("""Readync Send (\d+(?:\.\d+)*)""").find(notes)?.groupValues?.get(1)

    fun isNewer(a: String, b: String): Boolean {
        val x = a.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        // A test build ("1.2.0-test1") is older than the release it's named after.
        return '-' in b && '-' !in a
    }
}
