package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import org.json.JSONObject

/**
 * Which languages a book is out in, from Open Library's editions: "Also in Bengali, Hindi, Spanish…",
 * and for one language, that edition's title and ISBN (to look for in the shops).
 */
object Translations {
    private val NAMES = mapOf(
        "eng" to "English", "ben" to "Bengali", "hin" to "Hindi", "tam" to "Tamil", "tel" to "Telugu", "mar" to "Marathi",
        "guj" to "Gujarati", "kan" to "Kannada", "mal" to "Malayalam", "urd" to "Urdu", "pan" to "Punjabi", "ori" to "Odia",
        "asm" to "Assamese", "spa" to "Spanish", "fre" to "French", "ger" to "German", "ita" to "Italian", "por" to "Portuguese",
        "dut" to "Dutch", "rus" to "Russian", "jpn" to "Japanese", "chi" to "Chinese", "kor" to "Korean", "ara" to "Arabic",
        "tur" to "Turkish", "pol" to "Polish", "swe" to "Swedish", "nor" to "Norwegian", "dan" to "Danish", "fin" to "Finnish",
        "cze" to "Czech", "hun" to "Hungarian", "gre" to "Greek", "heb" to "Hebrew", "per" to "Persian", "ind" to "Indonesian",
        "vie" to "Vietnamese", "tha" to "Thai", "ukr" to "Ukrainian", "rum" to "Romanian", "bul" to "Bulgarian", "cat" to "Catalan",
    )

    fun name(code: String) = NAMES[code] ?: code

    data class Out(val work: String, val languages: List<String>)

    /** The work and the languages it's out in (codes, your Indian languages first). */
    fun languages(title: String, author: String?): Out? {
        val q = "https://openlibrary.org/search.json?title=" + Http.enc(title) + (author?.let { "&author=" + Http.enc(it) } ?: "") + "&fields=key,language&limit=1"
        val r = Http.request("GET", q, mapOf("Accept" to "application/json"))
        if (!r.ok) return null
        val d = JSONObject(r.body).optJSONArray("docs")?.optJSONObject(0) ?: return null
        val langs = d.optJSONArray("language")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val indian = setOf("ben", "hin", "tam", "tel", "mar", "guj", "kan", "mal", "urd", "pan", "ori", "asm")
        return Out(d.optString("key"), langs.sortedWith(compareBy({ if (it in indian) 0 else 1 }, { name(it) })))
    }

    data class Edition(val title: String, val isbn: String?, val publisher: String?)

    /** One edition in [lang] (a code): its title (as translated), ISBN and publisher. */
    fun edition(work: String, lang: String): Edition? {
        val r = Http.request("GET", "https://openlibrary.org$work/editions.json?limit=200", mapOf("Accept" to "application/json"))
        if (!r.ok) return null
        val a = JSONObject(r.body).optJSONArray("entries") ?: return null
        val found = ArrayList<Edition>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val ls = e.optJSONArray("languages")?.let { l -> (0 until l.length()).map { l.optJSONObject(it)?.optString("key").orEmpty() } }.orEmpty()
            if (ls.none { it.endsWith("/$lang") }) continue
            val title = e.optString("title")
            if (NOT_THE_BOOK.containsMatchIn(title + " " + e.optString("subtitle")) || e.optString("physical_format").contains("sampler", true)) continue
            val isbn = e.optJSONArray("isbn_13")?.optString(0) ?: e.optJSONArray("isbn_10")?.optString(0)
            found += Edition(title, isbn?.takeIf { it.isNotBlank() }, e.optJSONArray("publishers")?.optString(0))
        }
        // An edition with an ISBN (one the shops can price) first.
        return found.firstOrNull { it.isbn != null } ?: found.firstOrNull()
    }

    /** A sample, preview or excerpt is listed with a work's editions but isn't the book. */
    internal val NOT_THE_BOOK = Regex("(?i)\\b(sneak peek|sampler|sample|excerpt|preview|first \\d+ chapters|chapter one|free chapters?|teaser)\\b")
}
