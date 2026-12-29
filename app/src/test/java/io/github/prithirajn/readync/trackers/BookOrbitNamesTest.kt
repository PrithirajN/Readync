package io.github.prithirajn.readync.trackers

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The names BookOrbit's plugin gives a book's file, against what BookOrbit's own code made (bookorbit-names.jsonl, Dec 2026). */
class BookOrbitNamesTest {
    @Test fun sameAsBookOrbitsOwn() {
        val rows = javaClass.getResource("/bookorbit-names.jsonl")!!.readText().trim().lines().map { JSONObject(it) }
        assertTrue(rows.size > 80)
        for (r in rows) {
            val v = r.getJSONObject("v").let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
            assertEquals("${r.getString("p")} ${r.getBoolean("s")} $v", r.getString("x"), BookOrbitNames.name(r.getString("p"), v, r.getBoolean("s")))
        }
    }

    @Test fun authorFirstForABookOnItsOwn() {
        val n = BookOrbitNames.forBook(JSONObject("""{"title":"Lessons in Romance","authors":[{"id":1,"name":"Dylan Aubrey"}]}"""), JSONObject("""{"filename":"lir.epub"}"""), emptyList())
        assertEquals("Dylan Aubrey - Lessons in Romance.epub", n.first()); assertTrue(n.toString(), "Lessons in Romance - Dylan Aubrey.epub" in n && "Lessons in Romance.epub" in n)
        val s = BookOrbitNames.forBook(JSONObject("""{"title":"Carl's Doomsday Scenario","authors":[{"name":"Matt Dinniman"}],"seriesName":"Dungeon Crawler Carl","seriesIndex":"2"}"""), JSONObject("""{"filename":"c.epub"}"""), listOf("{authors:sort} - {series} {seriesIndex} - {title}"))
        assertEquals("Dinniman, Matt - Dungeon Crawler Carl 02 - Carl's Doomsday Scenario.epub", s.first()); assertTrue("02.00 - Carl's Doomsday Scenario.epub" in s)
    }
}
