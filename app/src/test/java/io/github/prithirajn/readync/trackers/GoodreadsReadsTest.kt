package io.github.prithirajn.readync.trackers

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

// One reading of a book is one read on Goodreads and LibraryThing, whatever order the dates come in.
class GoodreadsReadsTest {
    private fun d(y: Int, m: Int = 0, day: Int = 0) = JSONObject().put("year", y).put("month", m).put("day", day)
    private fun read(id: String, book: String, start: JSONObject?, end: JSONObject?, state: String = if (end != null) "COMPLETED" else "READING") =
        JSONObject().put("id", id).put("bookId", book).put("state", state).apply { start?.let { put("startedDate", it) }; end?.let { put("endedDate", it) } }
    private fun state(vararg reads: JSONObject, others: List<JSONObject> = emptyList()) =
        GoodreadsEditor.State("B1", JSONArray(reads.toList()), "", "", false, false, false, false, reads.toList() + others)
    private fun day(o: JSONObject, k: String) = o.getJSONObject(k).let { "${it.getInt("year")}-${it.getInt("month")}-${it.getInt("day")}" }
    private val jul25 = LocalDate.of(2026, 7, 25)

    @Test fun aFinishADayOffMovesTheRead() {
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 16), d(2026, 7, 24))), jul25, null, 0)!!
        assertEquals(1, out.length())
        assertEquals("2026-7-25", day(out.getJSONObject(0), "endedDate"))
        assertEquals("2026-7-16", day(out.getJSONObject(0), "startedDate"))
    }

    @Test fun threeDaysOffStillMovesFourDaysOffIsAnotherRead() {
        assertEquals(1, GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 1), d(2026, 7, 22))), jul25, null, 0)!!.length())
        assertEquals(2, GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 1), d(2026, 7, 21))), jul25, null, 0)!!.length())
    }

    @Test fun theSameDayChangesNothing() {
        assertNull(GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 16), d(2026, 7, 25))), jul25, null, 0))
    }

    @Test fun aFinishDayCorrectedByWeeksMovesTheReadSentBefore() {
        // Sent 25 Jul before; corrected here to 10 Aug, no new start: the same read.
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 16), d(2026, 7, 25))), LocalDate.of(2026, 8, 10), null, 0,
            sentStart = null, sentFinish = jul25)!!
        assertEquals(1, out.length()); assertEquals("2026-8-10", day(out.getJSONObject(0), "endedDate"))
    }

    @Test fun theStartSentBeforeFindsTheRead() {
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 16), d(2026, 9, 1))), jul25, null, 0, sentStart = LocalDate.of(2026, 7, 16))!!
        assertEquals(1, out.length()); assertEquals("2026-7-25", day(out.getJSONObject(0), "endedDate"))
    }

    @Test fun theOpenReadIsClosed() {
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 7, 16), null)), jul25, null, 0)!!
        assertEquals(1, out.length()); assertEquals("2026-7-25", day(out.getJSONObject(0), "endedDate"))
    }

    @Test fun aReadMarkedWithNoDateGetsTheDay() {
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", null, null, state = "COMPLETED")), jul25, LocalDate.of(2026, 7, 16), 0)!!
        assertEquals(1, out.length()); assertEquals("2026-7-25", day(out.getJSONObject(0), "endedDate"))
    }

    @Test fun aYearOnlyReadThatAgreesGetsTheDay() {
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", null, d(2026))), jul25, null, 0)!!
        assertEquals(1, out.length()); assertEquals("2026-7-25", day(out.getJSONObject(0), "endedDate"))
        // Another year: another read.
        assertEquals(2, GoodreadsEditor.finishedSessions(state(read("1", "B1", null, d(2021))), jul25, null, 0)!!.length())
    }

    @Test fun anotherEditionThatDayOrNearChangesNothing() {
        assertNull(GoodreadsEditor.finishedSessions(state(others = listOf(read("9", "B2", d(2026, 7, 16), d(2026, 7, 25)))), jul25, null, 0))
        assertNull(GoodreadsEditor.finishedSessions(state(others = listOf(read("9", "B2", d(2026, 7, 16), d(2026, 7, 27)))), jul25, null, 0))
    }

    @Test fun aRereadMonthsLaterIsANewRead() {
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 1, 2), d(2026, 1, 20))), jul25, LocalDate.of(2026, 7, 10), 0)!!
        assertEquals(2, out.length())
        assertEquals("2026-1-20", day(out.getJSONObject(0), "endedDate"))
    }

    @Test fun aRereadNeverMovesTheEarlierRead() {
        // After "Read again" a new start goes, so the earlier finish isn't passed as sent before.
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 1, 2), d(2026, 1, 20)), read("2", "B1", d(2026, 7, 10), null)), jul25, LocalDate.of(2026, 7, 10), 0)!!
        assertEquals(2, out.length())
        assertEquals("2026-1-20", day(out.getJSONObject(0), "endedDate"))
        assertEquals("2026-7-25", day(out.getJSONObject(1), "endedDate"))
    }

    // LibraryThing's rows.
    @Test fun libraryThingRows() {
        val r = listOf("2026-07-16" to "2026-07-24")
        assertEquals(listOf("2026-07-16" to "2026-07-25"), ReadDates.rows(r, null, "2026-07-25", null, null))
        assertNull(ReadDates.rows(listOf("2026-07-16" to "2026-07-25"), null, "2026-07-25", null, null))
        assertEquals(listOf("2026-07-16" to "2026-08-10"), ReadDates.rows(listOf("2026-07-16" to "2026-07-25"), null, "2026-08-10", null, "2026-07-25"))
        assertEquals(listOf("2026-07-16" to "2026-07-25"), ReadDates.rows(listOf("2026-07-16" to ""), null, "2026-07-25", null, null))
        assertEquals(2, ReadDates.rows(listOf("2026-01-02" to "2026-01-20"), "2026-07-10", "2026-07-25", null, null)!!.size)
        assertEquals(2, ReadDates.rows(listOf("2026-07-01" to "2026-07-21"), null, "2026-07-25", null, null)!!.size)
    }

    // StoryGraph: which read gets the days (newest first); a read is never added there.
    @Test fun storyGraphReads() {
        fun ld(m: Int, d: Int) = LocalDate.of(2026, m, d)
        val r = listOf(ld(7, 16) to ld(7, 24))
        assertEquals(0, ReadPick.pick(r, null, jul25, null, null))
        assertEquals(ReadPick.ALREADY, ReadPick.pick(listOf(ld(7, 16) to jul25), null, jul25, null, null))
        assertEquals(0, ReadPick.pick(listOf(null to jul25), ld(7, 16), jul25, null, null)) // start filled in
        assertEquals(0, ReadPick.pick(listOf(ld(7, 16) to null), null, jul25, null, null)) // open or undated read
        assertEquals(0, ReadPick.pick(listOf(ld(7, 16) to ld(9, 1)), null, jul25, ld(7, 16), null)) // start sent before
        assertEquals(0, ReadPick.pick(listOf(ld(7, 16) to jul25), null, ld(8, 10), null, jul25)) // corrected by weeks
        assertEquals(1, ReadPick.pick(listOf(ld(11, 1) to ld(11, 20), ld(7, 16) to ld(7, 23)), null, jul25, null, null)) // an older read, 2 days off
        assertEquals(ReadPick.NONE, ReadPick.pick(listOf(ld(11, 1) to ld(11, 20)), null, jul25, null, null)) // a later reread: left alone
    }

    @Test fun storyGraphFormDays() {
        val html = """<form action="/read_instances/9" method="post"><input name="read_instance[start_day]" value="16">
            <select name="read_instance[start_month]"><option value="6">June</option><option value="7" selected>July</option></select>
            <input name="read_instance[start_year]" value="2026"><input name="read_instance[day]" value="24">
            <select name="read_instance[month]"><option value="July" selected>July</option></select><input name="read_instance[year]" value="2026"></form>"""
        val f = StoryGraphTracker.DateForm.parse(html)!!
        assertEquals(LocalDate.of(2026, 7, 16) to LocalDate.of(2026, 7, 24), f.current())
    }

    // A read the tracker dated itself (marked read "today", started when the shelf changed) is this reading.
    @Test fun aReadTheTrackerDatedItselfIsThisReading() {
        fun ld(m: Int, d: Int) = LocalDate.of(2026, m, d)
        // Goodreads: marked read 7 Dec, real finish 25 Nov, reading began 1 Nov.
        val out = GoodreadsEditor.finishedSessions(state(read("1", "B1", d(2026, 11, 20), d(2026, 12, 7))), ld(11, 25), ld(11, 1), 0)!!
        assertEquals(1, out.length()); assertEquals("2026-11-25", day(out.getJSONObject(0), "endedDate"))
        // StoryGraph / Hardcover: the same through ReadPick, with the start sent before.
        assertEquals(0, ReadPick.pick(listOf(ld(11, 20) to ld(12, 7)), null, ld(11, 25), ld(11, 1), null))
        // An earlier read (finished before this reading began) isn't it.
        assertEquals(ReadPick.NONE, ReadPick.pick(listOf(ld(1, 2) to ld(1, 20)), ld(11, 1), ld(11, 25), null, null))
        // LibraryThing.
        assertEquals(listOf("2026-11-01" to "2026-11-25"), ReadDates.rows(listOf("2026-11-20" to "2026-12-07"), "2026-11-01", "2026-11-25", null, null))
    }
}
