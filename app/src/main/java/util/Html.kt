package io.github.prithirajn.readync.util

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("<meta\\s+[^>]*name=[\"']csrf-token[\"']\\s+[^>]*content=[\"']([^\"']+)[\"']")
private val RX_2 = Regex("<meta\\s+[^>]*content=[\"']([^\"']+)[\"']\\s+[^>]*name=[\"']csrf-token[\"']")
private val RX_3 = Regex("<input\\s+[^>]*name=[\"']authenticity_token[\"']\\s+[^>]*value=[\"']([^\"']+)[\"']")

object Html {
    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…",
        "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
    )
    private val entity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val tag = Regex("<[^>]*>")
    private val space = Regex("\\s+")

    /** Text made safe to put inside HTML. */
    fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun decode(s: String): String = entity.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") ->
                e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") ->
                e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> named[e] ?: m.value
        }
    }

    /** Visible text of an HTML fragment: tags removed, entities decoded, spaces collapsed. */
    fun text(fragment: String): String {
        val once = decode(tag.replace(fragment, " "))
        // Escaped twice (some feeds do): the tags only show up after decoding, so take them out again.
        val twice = if (realTag.containsMatchIn(once)) decode(realTag.replace(once, " ")) else once
        return space.replace(twice, " ").trim()
    }
    private val realTag = Regex("</?[a-zA-Z][a-zA-Z0-9]*(\\s[^<>]{0,300})?/?>")

    /** The Rails CSRF token from a page's meta tag or hidden form field. */
    fun csrf(html: String): String? {
        val patterns = listOf(
            RX_1,
            RX_2,
            RX_3,
        )
        for (p in patterns) {
            p.find(html)?.let { return decode(it.groupValues[1]) }
        }
        return null
    }
}
