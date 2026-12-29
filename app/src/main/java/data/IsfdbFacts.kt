package io.github.prithirajn.readync.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * One award a book was up for, as ISFDB lists it: "2012 · Hugo Award · Best Novel · Nominee".
 * [result] is said in words: "Won", "Nominee", "2nd place", "Honourable mention", or ISFDB's own
 * wording when it's something else.
 */
data class IsfdbAward(
    val year: Int? = null,
    val award: String,
    val category: String? = null,
    val result: String? = null,
) {
    val won: Boolean get() = result == WON

    /** "2012 Hugo Award, Best Novel: Won". */
    val line: String get() = listOfNotNull(year?.toString(), award + (category?.let { ", $it" } ?: "")).joinToString(" ") +
        (result?.let { ": $it" } ?: "")

    fun toJson(): JSONObject = JSONObject().put("year", year ?: JSONObject.NULL).put("award", award)
        .put("category", category ?: JSONObject.NULL).put("result", result ?: JSONObject.NULL)

    companion object {
        const val WON = "Won"

        fun fromJson(o: JSONObject): IsfdbAward? {
            fun str(k: String) = o.optString(k).takeIf { o.has(k) && !o.isNull(k) && it.isNotBlank() }
            return IsfdbAward(
                year = if (o.isNull("year") || !o.has("year")) null else o.optInt("year"),
                award = str("award") ?: return null,
                category = str("category"),
                result = str("result"),
            )
        }
    }
}

/**
 * What ISFDB (the Internet Speculative Fiction Database) says of a book, found by its ISBN and
 * read on the phone from ISFDB's own pages (15 Dec): its series and number there, and its awards.
 * Kept apart from the other facts so a later look at Hardcover or Open Library doesn't drop it.
 * [found] false: ISFDB was asked and doesn't have this ISBN (most books outside SF, fantasy and horror).
 */
data class IsfdbFacts(
    val found: Boolean = false,
    /** ISFDB's title record, for "see it on ISFDB". */
    val titleId: String? = null,
    val series: String? = null,
    /** "1", "4.5". */
    val seriesNumber: String? = null,
    val awards: List<IsfdbAward> = emptyList(),
    /** Unix seconds when ISFDB was asked (also when it didn't have the book). */
    val at: Long = 0,
) {
    /** Wins first, then by year (newest first). */
    val awardsInOrder: List<IsfdbAward> get() = awards.sortedWith(compareByDescending<IsfdbAward> { it.won }.thenByDescending { it.year ?: 0 })

    fun toJson(): JSONObject = JSONObject().put("found", found).put("titleId", titleId ?: JSONObject.NULL)
        .put("series", series ?: JSONObject.NULL).put("seriesNumber", seriesNumber ?: JSONObject.NULL)
        .put("awards", JSONArray(awards.map { it.toJson() })).put("at", at)

    companion object {
        fun fromJson(o: JSONObject?): IsfdbFacts? {
            o ?: return null
            fun str(k: String) = o.optString(k).takeIf { o.has(k) && !o.isNull(k) && it.isNotBlank() }
            val a = o.optJSONArray("awards")
            return IsfdbFacts(
                found = o.optBoolean("found"),
                titleId = str("titleId"),
                series = str("series"),
                seriesNumber = str("seriesNumber"),
                awards = (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it)?.let(IsfdbAward::fromJson) },
                at = o.optLong("at"),
            )
        }
    }
}
