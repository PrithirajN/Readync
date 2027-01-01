package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.BookFacts
import io.github.prithirajn.readync.data.PositionPoint
import io.github.prithirajn.readync.data.ReadDay
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.source.Clipping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class StoryStatsTest {
    private val today = LocalDate.of(2026, 12, 31)
    private fun at(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toEpochSecond()
    private fun d(m: Int, day: Int) = LocalDate.of(2026, m, day)
    private fun book(id: String, end: LocalDate, title: String = "Book $id", rating: Double? = null, by: String = "Writer $id") =
        Book(id, title, by, 1.0, ReadStatus.FINISHED, at(end.atTime(12, 0)), rating = rating, pageCount = 300, startedAt = at(end.minusDays(9).atTime(12, 0)), finishedAt = at(end.atTime(12, 0)))
    private fun days(vararg x: Pair<LocalDate, Int>) = x.associate { it.first.toString() to ReadDay(it.second, it.second, source = "t") }
    private fun year(s: Snapshot) = ShareCards.Stretch(s, ShareCards.Span.THIS_YEAR, today)
    private fun clip(id: String, doc: String, text: String, t: Long = at(d(6, 1).atTime(9, 0)), percent: Double? = 0.2) = Clipping(id, doc, text, null, null, t, percent = percent)

    @Test fun almostQuitFindsTheLongGapAndWhatFilledIt() {
        val s = Snapshot(books = listOf(book("a", d(5, 20)), book("b", d(4, 20))).associateBy { it.document }, readingDays = mapOf(
            "a" to days(d(3, 1) to 60, d(3, 2) to 30, d(5, 18) to 100, d(5, 19) to 80, d(5, 20) to 30), "b" to days(d(4, 18) to 150, d(4, 19) to 150)))
        val q = StoryStats.almostQuit(year(s))!!
        assertEquals("a", q.book.document); assertEquals(d(3, 2), q.left); assertEquals(d(5, 18), q.back); assertEquals(77, q.gap)
        assertEquals(0.3, q.place, 1e-6); assertEquals(3, q.after); assertEquals(listOf("b"), q.meanwhile.map { it.document })
    }

    @Test fun aSteadyBookWasNeverAlmostQuit() = assertNull(StoryStats.almostQuit(year(Snapshot(books = mapOf("a" to book("a", d(5, 5))), readingDays = mapOf("a" to days(d(5, 1) to 100, d(5, 4) to 100))))))

    @Test fun aLateNightBeatsABiggerDay() {
        val t0 = at(d(6, 9).atTime(22, 0)); val pts = (0..9).map { PositionPoint(t0 + it * 1500L, 0.2 + it * 0.03, null) } // to 1:45 am, 81 pages
        val s = Snapshot(books = mapOf("a" to book("a", d(6, 12))), positions = mapOf("a" to pts), readingDays = mapOf("a" to days(d(6, 11) to 160)), cpClips = listOf(clip("c", "a", "One more page, she said.", t0 + 9000)))
        val n = StoryStats.night(year(s))!!
        assertEquals(81, n.pages); assertEquals(d(6, 9), n.day); assertEquals("1:45 am", StoryStats.clock(n.end!!)); assertEquals("One more page, she said.", n.line)
    }

    @Test fun aJumpInPlaceIsNotASitting() {
        val t0 = at(d(6, 9).atTime(20, 0))
        assertNull(StoryStats.night(year(Snapshot(books = mapOf("a" to book("a", d(6, 12))), positions = mapOf("a" to listOf(PositionPoint(t0, 0.0, null), PositionPoint(t0 + 1800, 1.0, null)))))))
    }

    private fun shelf() = Snapshot(
        books = listOf(book("a", d(2, 1), "The Salt Road", 5.0, "Ann Vale"), book("b", d(4, 1), "Iron Garden", 4.0, "Ann Vale"), book("c", d(6, 1), "A Winter Machine", 2.0, "Bo Lind"), book("e", d(8, 1), "Kite Season", 4.5, "Cy Moss"), book("f", d(9, 1), "The Last Orchard", 3.0, "Cy Moss")).associateBy { it.document },
        facts = mapOf("a" to BookFacts(genres = listOf("Fantasy"), moods = listOf("Tense"), tropes = listOf("Heist"), year = 1901), "b" to BookFacts(genres = listOf("Fantasy"), moods = listOf("Dark"), tropes = listOf("Heist")), "c" to BookFacts(genres = listOf("Horror"), moods = listOf("Dark")), "e" to BookFacts(genres = listOf("Horror"), moods = listOf("Hopeful")), "f" to BookFacts(genres = listOf("Horror"), moods = listOf("Hopeful"))),
        pagesByDay = (1..20).associate { d(3, it).toString() to 20 + it * 5 },
        cpClips = listOf(
            clip("1", "a", "The road went on without us, and we were glad of it."), clip("2", "b", "Nobody waters a garden made of iron, he said to the gate."),
            clip("3", "c", "All night the engine hummed, and in the morning it had learned a song."), clip("4", "e", "Hold the string, not the sky; the sky will hold itself."), clip("5", "f", "We picked the fruit in silence, then ate it laughing."), clip("6", "f", "The ending is that they all lived in the lighthouse after that.", percent = 0.99)))

    @Test fun quizHasOneLieAndSaysSo() {
        for (seed in 0..30) { val q = StoryStats.quiz(year(shelf()), seed)!!; assertEquals(3, q.size); assertEquals(1, q.count { it.lie }); assertTrue(q.filter { !it.lie }.all { it.answer == "True." }); assertTrue(q.first { it.lie }.answer != "True.") }
        assertEquals(StoryStats.quiz(year(shelf()), 4)!!.map { it.said }, StoryStats.quiz(year(shelf()), 4)!!.map { it.said })
    }

    @Test fun guessNeverGivesTheBookOrItsEndingAway() {
        for (seed in 0..20) { val g = StoryStats.guess(year(shelf()), seed)!!; assertFalse(g.line, g.line.contains("garden") && g.book.document == "b"); assertFalse(g.line.contains("lighthouse")) }
        val hidden = shelf().copy(clipChecked = (1..6).associate { "$it" to "spoiler" }); assertNull(StoryStats.guess(year(hidden), 0)); assertNull(StoryStats.poem(year(hidden), 0))
    }

    @Test fun poemIsYourOwnWordsAsTheyStand() {
        val p = StoryStats.poem(year(shelf()), 2)!!
        assertTrue(p.size >= 5); assertTrue(p.all { it.line in it.whole }); assertEquals(p.size, p.map { it.line }.toSet().size)
    }

    @Test fun novelTitleComesFromTwoOfYourBooks() {
        for (seed in 0..10) { val n = StoryStats.novel(year(shelf()), seed)!!; val w = n.title.split(' '); assertEquals("The", w[0]); assertTrue(w[1] in n.from.first.title!!); assertTrue(w[2] in n.from.second.title!!); assertTrue(n.from.first.document != n.from.second.document) }
        assertEquals(1500, StoryStats.novel(year(shelf()), 0)!!.pages)
    }

    @Test fun chainRunsForwardAndEachTieIsReal() {
        val c = StoryStats.chain(year(shelf()))!!
        assertEquals(c.books.size - 1, c.links.size); assertEquals(c.books.map { it.finishedAt }, c.books.map { it.finishedAt }.sortedBy { it }); assertTrue(c.links.none { it.isBlank() })
    }

    @Test fun raceFindsTheSlowPart() {
        // 5% every ten minutes, but fifty minutes for each 5% from 50% to 65%.
        var t = at(d(6, 1).atTime(8, 0)); val pts = ArrayList<PositionPoint>()
        for (i in 0..20) { pts += PositionPoint(t, i / 20.0, null); if (i in 10..12) { for (k in 1..4) { t += 600; pts += PositionPoint(t, i / 20.0 + k * 0.009, null) } }; t += 600 }
        val r = StoryStats.race(year(Snapshot(books = mapOf("a" to book("a", d(6, 5))), positions = mapOf("a" to pts))))!!
        assertTrue(r.timed); assertTrue("${r.slow}", r.slow.first in 9..11); assertTrue(r.share(r.slow) > 0.35)
    }

    @Test fun aSealedLetterReadsBackAndIsMarked() {
        val s = shelf().let { it.copy(books = it.books + ("w" to Book("w", "Unread Giant", "Zed", 0.0, ReadStatus.TO_READ, 1000))) }
        val p = StoryStats.predict(s, today)!!
        assertEquals(2027, p.year); assertEquals("Unread Giant", p.dusty); assertEquals("Horror", p.genre)
        val back = StoryStats.Sealed.from(p.toJson())!!; assertEquals(p.told(null), back.told(null)); assertTrue(back.told(null).all { it.second == null })
        val done = back.told(year(s)); assertEquals(true, done.first().second); assertEquals(true, done.last().second)
        val read = s.copy(books = s.books + ("w" to s.books["w"]!!.copy(status = ReadStatus.FINISHED))); assertEquals(false, back.told(year(read)).last().second)
        assertNotNull(StoryStats.sealYear(d(3, 1)).also { assertEquals(2026, it) }); assertNull(StoryStats.Sealed.from("junk"))
    }
}
