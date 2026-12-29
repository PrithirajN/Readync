package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.util.arr
import io.github.prithirajn.readync.util.objects
import io.github.prithirajn.readync.util.str
import org.json.JSONObject

/**
 * The file names BookOrbit's KOReader plugin gives the books it downloads (29 Dec, a report: KOReader set to
 * match by file name, and BookOrbit's update had put the author first, so none were found). BookOrbit names
 * them by a pattern ("<Series/{series}/|Standalone/{authors:first} - ><{seriesIndex:fixed2} - >{title}"), its own
 * or one you set, for all readers or each; this reads such a pattern the way its pattern-resolver does.
 */
internal object BookOrbitNames {
    /** What it uses when you've set none, and what it used before the author came first. */
    val USUAL = listOf(
        "<Series/{series}/|Standalone/{authors:first} - |Standalone/><{seriesIndex:fixed2} - >{title}",
        "<Series/{series}/|Standalone/><{seriesIndex:fixed2} - >{title}",
    )

    /** The names [book]'s [file] may have on a reader, likeliest first. */
    fun forBook(book: JSONObject, file: JSONObject, patterns: List<String>): List<String> {
        val v = values(book, file); val out = LinkedHashSet<String>()
        for (p in patterns + USUAL) for (safe in listOf(true, false)) name(p, v, safe)?.let { out += it }
        // With no path from the server the plugin falls back on "Title - Author".
        val title = v["title"].orEmpty(); val author = v["authors"]?.substringBefore(", ")
        if (title.isNotEmpty()) out += (if (author != null) "$title - $author" else title).replace(Regex("[\"\\\\/:*?<>|]+"), " ").replace(Regex("\\s+"), " ").trim() + ".epub"
        return out.toList()
    }

    private fun values(book: JSONObject, file: JSONObject): Map<String, String> {
        // A book's details sit on it or under "metadata", by BookOrbit version.
        val m = book.optJSONObject("metadata")
        fun of(k: String): String? = (book.str(k) ?: m?.str(k))?.trim()?.takeIf { it.isNotEmpty() }
        val authors = (book.arr("authors") ?: m?.arr("authors"))?.let { a ->
            (0 until a.length()).mapNotNull { i -> (a.optJSONObject(i)?.str("name") ?: a.optString(i).takeIf { a.optJSONObject(i) == null })?.trim()?.takeIf { it.isNotEmpty() } }
        }.orEmpty()
        val index = of("seriesIndex")?.let { Regex("(\\d+)(?:\\.(\\d+))?").matchEntire(it) }?.let { g -> g.groupValues[1].trimStart('0').padStart(2, '0') + g.groupValues[2].trimEnd('0').let { if (it.isEmpty()) "" else ".$it" } }
        return listOf(
            "title" to of("title"), "subtitle" to of("subtitle"), "publisher" to of("publisher"), "language" to of("language"),
            "isbn" to (of("isbn13") ?: of("isbn10")), "year" to of("publishedYear"), "firstPublishedYear" to of("originalPublishedYear"),
            "series" to of("seriesName"), "seriesIndex" to index, "library" to of("libraryName"), "authors" to authors.joinToString(", "),
            "originalFilename" to file.str("filename")?.substringAfterLast('/')?.replace(Regex("(?i)\\.epub$"), ""), "extension" to "epub",
        ).mapNotNull { (k, x) -> x?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
    }

    private val TOKEN = Regex("\\{([^}:]+)(?::([^}]+))?\\}")
    private fun changed(v: String, how: String, field: String): String {
        val first = v.split(", ")[0].trim()
        return when (how) {
            "first" -> first
            "sort" -> first.lastIndexOf(' ').let { if (it > 0) first.substring(it + 1) + ", " + first.substring(0, it) else first }
            "initial" -> (if (field == "authors") first.substringAfterLast(' ') else v).take(1).uppercase()
            "max3" -> v.split(", ").map { it.trim() }.filter { it.isNotEmpty() }.let { if (it.size > 3) "" else it.joinToString(", ") }
            "upper" -> v.uppercase(); "lower" -> v.lowercase()
            "fixed2" -> if (Regex("\\d+(\\.\\d+)?").matches(v)) v.substringBefore('.') + "." + v.substringAfter('.', "").padEnd(2, '0') else v
            else -> v
        }
    }
    private fun of(m: MatchResult, v: Map<String, String>): String {
        val field = m.groupValues[1].removeSuffix("[0]"); val x = v[field].orEmpty()
        return if (x.isEmpty() || m.groupValues[2].isEmpty()) x else changed(x, m.groupValues[2], field)
    }
    private fun fill(s: String, v: Map<String, String>) = TOKEN.replace(s) { of(it, v) }

    private fun ends(s: String) = s.trimEnd('.', ' ')
    private fun safe(s: String) = ends(s.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1F]"), "_").trim()).ifEmpty { "_" }

    /** The last part of the path [pattern] makes: the file's name. */
    fun name(pattern: String, values: Map<String, String>, sanitize: Boolean): String? {
        val v = if (sanitize) values.mapValues { safe(it.value) } else values
        // "<this|or this|or else this>": the first whose every part is known, the last as it is.
        val groups = Regex("<([^<>]+)>").findAll(pattern); val sb = StringBuilder(); var at = 0
        for (g in groups) {
            sb.append(fill(pattern.substring(at, g.range.first), v)); at = g.range.last + 1
            val parts = g.groupValues[1].split('|'); val tried = if (parts.size > 1) parts.dropLast(1) else parts
            sb.append((tried.firstOrNull { p -> TOKEN.findAll(p).all { of(it, v).isNotBlank() } } ?: parts.last().takeIf { parts.size > 1 })?.let { fill(it, v) }.orEmpty())
        }
        sb.append(fill(pattern.substring(at), v))
        val path = sb.toString().trim()
        val last = if (path.endsWith("/")) v["originalFilename"].orEmpty() else path.substringAfterLast('/').let { if (sanitize) ends(it) else it }
        // KOReader itself then replaces what a reader's storage can't hold.
        return last.trim().takeIf { it.isNotEmpty() }?.let { if (it.endsWith(".epub", true)) it else "$it.epub" }?.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    }
}
