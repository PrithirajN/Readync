package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.Snapshot
import org.json.JSONObject

/**
 * Librera Reader (7 Dec): where you are in each book, from the progress files Librera writes to
 * its sync folder (Librera/profile.<name>/device.<phone>/app-Progress.json; one per device, keyed
 * by the book's file name, "p" the share read and "t" when). Read-only: the newest device's place
 * for each book comes in, matched like Moon+ Reader's files. The folder is chosen once (Android's
 * folder access); Librera's Google Drive or another sync app keeps it current from other devices.
 */
object Librera {
    const val FOLDER = "librera.folder"
    private const val ERROR = "librera.error"
    private const val OK = "librera.ok"
    const val PROGRESS = "app-Progress.json"

    /** Reads every progress file under a folder: (its path, its text). Set by the app. */
    @Volatile var reader: ((String) -> List<Pair<String, String>>)? = null

    fun folder(s: Snapshot): String? = s.extras[FOLDER]?.takeIf { it.isNotBlank() }
    fun error(s: Snapshot): String? = s.extras[ERROR]?.takeIf { it.isNotBlank() }
    fun okAt(s: Snapshot): Long = s.extras[OK]?.toLongOrNull() ?: 0L

    fun note(s: Snapshot, error: String?): Snapshot = s.copy(extras = s.extras + (OK to System.currentTimeMillis().toString()) + (ERROR to (error ?: "")))
    fun set(s: Snapshot, folder: String?): Snapshot = if (folder == null) s.copy(extras = s.extras - FOLDER - ERROR - OK) else s.copy(extras = s.extras + (FOLDER to folder) - ERROR - OK)

    fun positions(s: Snapshot): List<MoonPosition> {
        val f = folder(s) ?: return emptyList()
        val files = reader?.invoke(f) ?: return emptyList()
        return merge(files.map { (path, text) -> path to text })
    }

    /** Each book's newest place across the devices' files. */
    internal fun merge(files: List<Pair<String, String>>): List<MoonPosition> {
        val best = HashMap<String, MoonPosition>()
        for ((_, text) in files) {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: continue
            for (name in o.keys()) {
                val b = o.optJSONObject(name) ?: continue
                val p = b.optDouble("p", -1.0).takeIf { !it.isNaN() && it >= 0 } ?: continue
                val t = b.optLong("t", 0L).takeIf { it > 0 } ?: continue
                val file = name.substringAfterLast('/')
                val pos = MoonPosition(path = "librera:" + file.lowercase(), fileName = file, savedAt = t, chapter = null, fraction = p.coerceIn(0.0, 1.0))
                val had = best[pos.path]
                if (had == null || had.savedAt < t) best[pos.path] = pos
            }
        }
        return best.values.sortedByDescending { it.savedAt }
    }
}
