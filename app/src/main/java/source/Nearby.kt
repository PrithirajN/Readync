package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("^Q\\d+$")

/**
 * Around a place (where you are, or a city you're going to): its bookshops and libraries from
 * OpenStreetMap, and books set there from Wikidata. Free, open data; nothing about you is sent but
 * the place's coordinates.
 */
object Nearby {
    private val UA = mapOf("User-Agent" to "Readync/1.0 (github.com/PrithirajN/readync)", "Accept" to "application/json")

    data class Place(val name: String, val kind: String, val lat: Double, val lon: Double, val street: String?, val km: Double)
    data class SetHere(val title: String, val author: String?, val place: String, val km: Double)

    /** A city or address to coordinates and its name, from OpenStreetMap's Nominatim. */
    fun geocode(q: String): Triple<Double, Double, String>? {
        val r = Http.request("GET", "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" + Http.enc(q), UA)
        if (!r.ok) return null
        val a = org.json.JSONArray(r.body)
        val o = a.optJSONObject(0) ?: return null
        return Triple(o.optString("lat").toDouble(), o.optString("lon").toDouble(), o.optString("display_name").substringBefore(','))
    }

    private fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /** Bookshops and libraries within [metres], nearest first. */
    fun shops(lat: Double, lon: Double, metres: Int = 4000): List<Place> {
        val q = "[out:json][timeout:25];(nwr[\"shop\"=\"books\"](around:$metres,$lat,$lon);nwr[\"amenity\"=\"library\"](around:$metres,$lat,$lon););out center 60;"
        val r = Http.request("POST", "https://overpass-api.de/api/interpreter", UA + ("Content-Type" to "application/x-www-form-urlencoded"), "data=" + Http.enc(q))
        if (!r.ok) return emptyList()
        val a = JSONObject(r.body).optJSONArray("elements") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val e = a.optJSONObject(i) ?: return@mapNotNull null
            val t = e.optJSONObject("tags") ?: return@mapNotNull null
            val name = t.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val la = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: return@mapNotNull null
            val lo = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: return@mapNotNull null
            val street = listOfNotNull(t.optString("addr:housenumber").ifBlank { null }, t.optString("addr:street").ifBlank { null }).joinToString(" ").ifBlank { null }
            Place(name, if (t.optString("shop") == "books") "Bookshop" else "Library", la, lo, street, km(lat, lon, la, lo))
        }.distinctBy { it.name.lowercase() + it.kind }.sortedBy { it.km }
    }

    /** Books (novels and other literary works) set within [radiusKm], nearest first. */
    fun setHere(lat: Double, lon: Double, radiusKm: Int = 30): List<SetHere> {
        val q = """SELECT ?bookLabel ?authorLabel ?placeLabel ?dist WHERE {
            SERVICE wikibase:around { ?place wdt:P625 ?loc . bd:serviceParam wikibase:center "Point($lon $lat)"^^geo:wktLiteral . bd:serviceParam wikibase:radius "$radiusKm" . bd:serviceParam wikibase:distance ?dist . }
            ?book wdt:P840 ?place ; wdt:P31/wdt:P279* wd:Q7725634 .
            OPTIONAL { ?book wdt:P50 ?author . }
            SERVICE wikibase:label { bd:serviceParam wikibase:language "en". } } ORDER BY ?dist LIMIT 40"""
        val r = Http.request("GET", "https://query.wikidata.org/sparql?query=" + Http.enc(q), UA + ("Accept" to "application/sparql-results+json"))
        if (!r.ok) return emptyList()
        val b = JSONObject(r.body).optJSONObject("results")?.optJSONArray("bindings") ?: return emptyList()
        fun JSONObject.v(k: String) = optJSONObject(k)?.optString("value")?.takeIf { it.isNotBlank() }
        return (0 until b.length()).mapNotNull { i ->
            val o = b.optJSONObject(i) ?: return@mapNotNull null
            val t = o.v("bookLabel")?.takeIf { !RX_1.matches(it) } ?: return@mapNotNull null
            SetHere(t, o.v("authorLabel")?.takeIf { !RX_1.matches(it) }, o.v("placeLabel") ?: "", o.v("dist")?.toDoubleOrNull() ?: 0.0)
        }.distinctBy { it.title.lowercase() }
    }
}
