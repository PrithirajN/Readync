package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.trackers.RemoteBook
import org.json.JSONObject

/**
 * What a book is (its first year, how many people rated it, its subjects), from Open Library and
 * Google Books, which need no account (11 Dec). Hardcover, StoryGraph and Seekquel come first when
 * you've linked them; these fill what they don't give, so Play's apps (How mainstream?, Reading
 * age, Day-one reader…) work for someone with none of them, instead of saying nothing or guessing.
 * Moods and tropes have no free source, so the mood apps still need one of the three.
 */
object PublicFacts {
    const val OPEN_LIBRARY = "Open Library"
    const val GOOGLE_BOOKS = "Google Books"

    private fun json(url: String): JSONObject? = runCatching {
        val r = Http.request("GET", url, mapOf("Accept" to "application/json"), timeoutMs = 15_000)
        if (r.ok) JSONObject(r.body) else null
    }.getOrNull()

    private fun same(title: String, author: String?, t: String?, a: String?): Boolean {
        t ?: return false
        return Matcher.sameBook(title, author, t, a) || Matcher.score(title, author, RemoteBook("", t, a)) >= 0.75
    }

    /** Open Library's work for the book: first year, its ratings, its subjects. */
    fun openLibrary(title: String, author: String?, isbn: String?): BookFacts? {
        val a = author?.let { BookInfo.cleanAuthor(it) }
        val fields = "&limit=5&fields=key,title,author_name,first_publish_year,ratings_average,ratings_count,subject"
        val queries = buildList {
            isbn?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 10 || it.length == 13 }?.let { add("${OpenLibrary.base}/search.json?isbn=$it$fields") }
            for (t in BookInfo.titleVariants(title)) {
                if (!a.isNullOrBlank()) add("${OpenLibrary.base}/search.json?title=${Http.enc(t)}&author=${Http.enc(a)}$fields")
                add("${OpenLibrary.base}/search.json?title=${Http.enc(t)}$fields")
            }
        }.distinct().take(4)
        for ((i, q) in queries.withIndex()) {
            val docs = json(q)?.optJSONArray("docs") ?: continue
            val d = (0 until docs.length()).mapNotNull { docs.optJSONObject(it) }.firstOrNull { d ->
                // Found by its ISBN: that's the book; by name: it has to be the same book.
                (i == 0 && isbn != null && q.contains("isbn=")) || same(title, a, d.optString("title"), d.optJSONArray("author_name")?.optString(0))
            } ?: continue
            val year = d.optInt("first_publish_year", 0).takeIf { it in 1400..2100 }
            val count = d.optInt("ratings_count", 0).takeIf { it > 0 }
            val rating = d.optDouble("ratings_average").takeIf { !it.isNaN() && it > 0 && count != null }
            val subjects = d.optJSONArray("subject")?.let { s -> (0 until s.length()).map { s.optString(it) } }.orEmpty()
            val f = BookFacts(year = year, rating = rating, ratingsCount = count, countFrom = count?.let { OPEN_LIBRARY },
                genres = genres(subjects), ratings = rating?.let { mapOf(OPEN_LIBRARY to it) }.orEmpty(), sources = listOf(OPEN_LIBRARY))
            if (!f.isEmpty) return f
        }
        return null
    }

    /** Google Books' volume: its ratings and categories, and a year (the edition's, so only when nothing better has one). */
    fun googleBooks(title: String, author: String?, isbn: String?): BookFacts? {
        val a = author?.let { BookInfo.cleanAuthor(it) }
        val base = "${BookInfo.googleBooks}/volumes?maxResults=5&printType=books&fields=items(volumeInfo(title,authors,publishedDate,averageRating,ratingsCount,categories))&q="
        val queries = buildList {
            isbn?.filter { it.isDigit() || it == 'X' }?.takeIf { it.length == 10 || it.length == 13 }?.let { add(base + Http.enc("isbn:$it")) }
            add(base + Http.enc("intitle:" + BookInfo.titleVariants(title).first() + (a?.let { " inauthor:$it" } ?: "")))
        }
        for ((i, q) in queries.withIndex()) {
            val items = json(q)?.optJSONArray("items") ?: continue
            val v = (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optJSONObject("volumeInfo") }.firstOrNull { v ->
                (i == 0 && q.contains("isbn%3A")) || same(title, a, v.optString("title"), v.optJSONArray("authors")?.optString(0))
            } ?: continue
            val count = v.optInt("ratingsCount", 0).takeIf { it > 0 }
            val rating = v.optDouble("averageRating").takeIf { !it.isNaN() && it > 0 && count != null }
            val year = v.optString("publishedDate").take(4).toIntOrNull()?.takeIf { it in 1400..2100 }
            val cats = v.optJSONArray("categories")?.let { c -> (0 until c.length()).flatMap { c.optString(it).split('/') } }.orEmpty()
            val f = BookFacts(year = year, rating = rating, ratingsCount = count, countFrom = count?.let { GOOGLE_BOOKS },
                genres = genres(cats), ratings = rating?.let { mapOf(GOOGLE_BOOKS to it) }.orEmpty(), sources = listOf(GOOGLE_BOOKS))
            if (!f.isEmpty) return f
        }
        return null
    }

    private val NOISE = listOf(
        ":", "accessible", "daisy", "library", "large type", "large print", "staff pick", "reading level", "translations",
        "in english", "readers", "award", "bestseller", "new york times", "general", "open syllabus", "textbook",
    )

    /** Library subjects as genres: "Fiction, fantasy, epic" → "Fantasy, epic"; catalogue tags and bare "Fiction" left out. */
    internal fun genres(raw: List<String>): List<String> = raw.asSequence()
        .map { it.trim() }
        .filter { s -> s.length in 3..40 && NOISE.none { s.lowercase().contains(it) } }
        .map { s -> s.replace(Regex("(?i)^(juvenile |young adult )?fiction,?\\s*"), "").replace(Regex("(?i),?\\s*fiction$"), "").trim().trimEnd(',') }
        .filter { it.length >= 3 && !it.equals("fiction", true) }
        .map { it.replaceFirstChar { c -> c.uppercase() } }
        .distinctBy { it.lowercase() }
        .take(8).toList()

    /**
     * [f] with what Open Library and Google Books know filling its gaps (year, ratings, genres).
     * What the linked trackers said is kept; nothing is asked when nothing is missing.
     */
    fun fill(f: BookFacts, title: String, author: String?, isbn: String?): BookFacts {
        fun wants(x: BookFacts) = x.year == null || x.ratingsCount == null || x.genres.isEmpty()
        if (!wants(f)) return f
        var out = f
        for (look in listOf({ openLibrary(title, author, isbn) }, { googleBooks(title, author, isbn) })) {
            if (!wants(out)) break
            val p = runCatching { look() }.getOrNull() ?: continue
            out = out.copy(
                year = out.year ?: p.year,
                ratingsCount = out.ratingsCount ?: p.ratingsCount,
                countFrom = if (out.ratingsCount == null) p.countFrom else out.countFrom,
                rating = out.rating ?: p.rating,
                genres = out.genres.ifEmpty { p.genres.take(6) },
                ratings = p.ratings + out.ratings,
                sources = (out.sources + p.sources).distinct(),
            )
        }
        return out
    }
}
