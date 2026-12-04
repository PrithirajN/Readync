package io.github.prithirajn.readync.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Your hard no's: content you never want to walk into (picked from any book's content warnings).
 * Books with one are flagged wherever they show up: a book's page, a book found in a post or
 * scanned in a shop, releases and deals. Kept on this phone.
 */
object HardNos {
    val current = MutableStateFlow<Set<String>>(emptySet())
    private var loaded = false

    private fun prefs(context: Context) = context.getSharedPreferences("hard-nos", Context.MODE_PRIVATE)
    private fun norm(w: String) = w.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    fun load(context: Context): Set<String> {
        if (!loaded) { current.value = prefs(context).getStringSet("nos", emptySet()).orEmpty(); loaded = true }
        return current.value
    }

    fun toggle(context: Context, warning: String) {
        val n = norm(warning)
        val now = load(context).let { if (n in it) it - n else it + n }
        prefs(context).edit().putStringSet("nos", now).apply()
        current.value = now
    }

    fun isNo(nos: Set<String>, warning: String) = norm(warning) in nos

    /** The warnings of [warnings] that are hard no's. */
    fun hits(nos: Set<String>, warnings: List<String>): List<String> = warnings.filter { isNo(nos, it) }.distinctBy { norm(it) }
}

/** What readers' tags say about a book's spice and its ending, when they say anything. */
object ContentHints {
    /** "Explicit", "Some", "None (closed door)", or null when the tags don't say. */
    fun spice(f: BookFacts?): String? {
        f ?: return null
        val all = (f.warnings + f.tropes + f.moods + f.genres).map { it.lowercase() }
        val sexual = f.warnings.firstOrNull { it.contains("sexual content", true) || it.contains("sex", true) && !it.contains("sexism", true) && !it.contains("sexual assault", true) && !it.contains("sexual violence", true) }
        return when {
            sexual != null && f.graphic.any { it.equals(sexual, true) } -> "Explicit"
            all.any { it.contains("spicy") || it.contains("steamy") || it.contains("open door") || it.contains("erotic") } -> "Explicit"
            sexual != null -> "Some"
            all.any { it.contains("closed door") || it.contains("clean romance") || it.contains("sweet romance") } -> "None (closed door)"
            else -> null
        }
    }

    /** "Happy ending", "Ends on a cliffhanger", "Bittersweet", "Sad ending", or null when the tags don't say. */
    fun ending(f: BookFacts?): String? {
        f ?: return null
        val all = (f.tropes + f.moods + f.genres).map { it.lowercase() }
        return when {
            all.any { it.contains("cliffhanger") } -> "Ends on a cliffhanger"
            all.any { it == "hea" || it.contains("happily ever after") || it.contains("happy ending") || it == "hfn" || it.contains("happy for now") } -> "Happy ending"
            all.any { it.contains("bittersweet") } -> "Bittersweet ending"
            all.any { it.contains("tragic ending") || it.contains("sad ending") || it.contains("tragedy") } -> "Sad ending"
            else -> null
        }
    }
}
