package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PlayTest {
    private val today = LocalDate.of(2026, 12, 11)
    private fun sec(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + 3600

    private fun fin(doc: String, daysAgo: Long, rating: Double? = null, pages: Int = 300) =
        Book(doc, "Book $doc", "Author ${doc.take(1)}", 1.0, ReadStatus.FINISHED, sec(today.minusDays(daysAgo)), finishedAt = sec(today.minusDays(daysAgo)), rating = rating, pageCount = pages)

    @Test fun everyAppHasAUniqueIdAndRuns() {
        assertEquals(Play.apps.size, Play.apps.map { it.id }.toSet().size)
        val s = Snapshot()
        for (a in Play.apps) {
            val out = Play.run(s, a.id, Play.Input(today = today))
            assertTrue(a.id, out.result != null || out.why != null)
        }
    }

    @Test fun vibesKeepOnePerDay() {
        var s = Snapshot()
        s = s.copy(extras = mapOf("play.vibes" to Play.withVibe(s, today, "Cosy")))
        s = s.copy(extras = mapOf("play.vibes" to Play.withVibe(s, today, "Gripped")))
        s = s.copy(extras = mapOf("play.vibes" to Play.withVibe(s, today.minusDays(1), "Wrecked")))
        assertEquals(mapOf(today to "Gripped", today.minusDays(1) to "Wrecked"), Play.vibes(s))
        assertNotNull(Play.run(s, "vibe", Play.Input(today = today)).result)
    }

    @Test fun doorsOpenOneADay() {
        assertEquals(1, Play.door(Snapshot(), today))
        val s = Snapshot(extras = mapOf("play.doors" to today.minusDays(3).toString()))
        assertEquals(4, Play.door(s, today))
        assertEquals(7, Play.door(Snapshot(extras = mapOf("play.doors" to today.minusDays(30).toString())), today))
    }

    @Test fun upNextSkipsItselfAndWraps() {
        val last = Play.apps.last()
        val next = Play.upNext(last)
        assertEquals(3, next.size)
        assertTrue(next.none { it.id == last.id })
        assertEquals(Play.apps.first().id, next.first().id)
    }

    @Test fun archetypeFromTropes() {
        val books = (1..4).map { fin("a$it", it.toLong() * 10) }
        val s = Snapshot(books = books.associateBy { it.document }, facts = books.associate { it.document to BookFacts(tropes = listOf("Found family")) })
        val r = Play.run(s, "archetype", Play.Input(today = today)).result
        assertEquals("The Found Family Keeper", r?.headline)
    }

    @Test fun survivalOdds() {
        val books = (1..10).map { fin("f$it", it * 30L) } + (1..5).map { Book("t$it", "T$it", null, 0.0, ReadStatus.TO_READ, sec(today.minusDays(500))) }
        val s = Snapshot(books = books.associateBy { it.document })
        val r = Play.run(s, "survival", Play.Input(today = today)).result!!
        assertEquals("100%", r.big)
    }

    @Test fun cupNeedsFourFinished() {
        assertTrue(Play.cupField(Snapshot(), today).isEmpty())
        val books = (1..9).map { fin("c$it", it * 5L, rating = (it % 5 + 1).toDouble()) }
        assertEquals(8, Play.cupField(Snapshot(books = books.associateBy { it.document }), today).size)
        assertNull(Play.run(Snapshot(), "cup", Play.Input(today = today)).result)
    }
}
