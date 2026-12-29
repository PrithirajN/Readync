package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Finishing a book on StoryGraph with a read open (12 Dec): one reading stays one read. */
class StoryGraphFinishTest {
    private fun read(id: Long, days: String) = """
        <p class="mt-5"> $days <span class="text-sm"></span><br />
        <a class="edit-read-instance" data-method="get" href="/read_instances/$id/edit?book_id=618d&amp;from=history"><svg></svg></a>
        <a data-confirm="Are you sure you want to remove this read instance?" rel="nofollow" data-method="delete" href="/remove-reread?book_id=618d&amp;read_instance_id=$id"><svg></svg></a>
        </p>"""

    // As the reading-history page showed it on 12 Dec: the finish alone added as a second read.
    private val page = """<h1>Your reading history for <a href="/books/618d">Tender Is the Flesh</a></h1>
        <div id="reading-summary" class="text-sm md:text-base px-3"><p class="my-5"><i>You have read this book 2 times, including in 2026.</i></p>
        ${read(905, "12 December 2026")}${read(870, "27 October 2026 to No date")}</div>
        <form class="new_read_instance" action="/read_instances" method="post"><select name="new_read_instance[day]"></select></form>"""

    private val dec12 = LocalDate.of(2026, 12, 12)

    @Test fun readsTheHistory() {
        val reads = StoryGraphTracker.historyReads(page)
        assertEquals(2, reads.size)
        assertEquals(905L, reads[0].id); assertNull(reads[0].start); assertEquals(dec12, reads[0].finish)
        assertEquals(LocalDate.of(2026, 10, 27), reads[1].start); assertNull(reads[1].finish)
        assertEquals("/read_instances/870/edit?book_id=618d&from=history", reads[1].editPath)
        assertEquals("/remove-reread?book_id=618d&amp;read_instance_id=905".replace("&amp;", "&"), reads[0].removePath)
    }

    @Test fun finishesTheOpenReadAndDropsTheExtra() {
        val plan = StoryGraphTracker.finishPlan(StoryGraphTracker.historyReads(page), dec12)
        assertEquals(870L, plan.finish?.id)
        assertEquals(905L, plan.remove?.id)
    }

    @Test fun afterTheOpenReadIsFinished() {
        val fixed = page.replace("27 October 2026 to No date", "27 October 2026 to 12 December 2026")
        val plan = StoryGraphTracker.finishPlan(StoryGraphTracker.historyReads(fixed), dec12)
        assertNull(plan.finish)
        assertEquals(905L, plan.remove?.id)
    }

    @Test fun aRealRereadIsLeftAlone() {
        // An older finished read and a newer one of its own: nothing open, nothing finishing that day with a start.
        val two = page.replace("27 October 2026 to No date", "2 March 2024 to 9 April 2024")
        val plan = StoryGraphTracker.finishPlan(StoryGraphTracker.historyReads(two), dec12)
        assertNull(plan.finish)
        assertNull(plan.remove)
    }

    @Test fun onlyAnOpenRead() {
        val one = """<div id="reading-summary">${read(870, "27 October 2026 to No date")}</div>"""
        val plan = StoryGraphTracker.finishPlan(StoryGraphTracker.historyReads(one), dec12)
        assertEquals(870L, plan.finish?.id)
        assertNull(plan.remove)
    }

    @Test fun days() {
        assertEquals(dec12, StoryGraphTracker.readDay(" 12  December 2026 "))
        assertEquals(LocalDate.of(2026, 1, 3), StoryGraphTracker.readDay("Jan 3, 2026"))
        assertNull(StoryGraphTracker.readDay("No date"))
    }
}
