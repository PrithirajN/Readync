package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.SendEvent
import io.github.prithirajn.readync.data.ServiceState
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first run: which tabs show, what the answers need, and what's shown when after it. */
class FirstRunTest {
    private fun with(vararg e: Pair<String, String>) = Snapshot().copy(extras = mapOf(*e))
    private val book = Book("doc", "Emma", "Jane Austen", 0.4, ReadStatus.READING, 1L)

    @Test fun installsFromBeforeKeepEveryTab() {
        assertEquals(Tab.entries.toList(), FirstRun.tabs(Snapshot()))
    }

    @Test fun newInstallsStartWithThreeTabs() {
        val s = with(FirstRun.SIMPLE to "1")
        assertEquals(listOf(Tab.LIBRARY, Tab.HIGHLIGHTS, Tab.SYNC), FirstRun.tabs(s))
        assertEquals(listOf(Tab.LIBRARY, Tab.HIGHLIGHTS, Tab.STATS, Tab.SYNC), FirstRun.tabs(s.copy(extras = s.extras + (FirstRun.SHOW_STATS to "1"))))
    }

    @Test fun answersAreRead() {
        val s = with(FirstRun.READS to "koreader,paper", FirstRun.TRACKER to "storygraph,goodreads")
        assertEquals(listOf("koreader", "paper"), FirstRun.reads(s))
        assertEquals(listOf("storygraph", "goodreads"), FirstRun.picked(s))
        // One answer, as kept before 5.30.4, and none.
        assertEquals(listOf("storygraph"), FirstRun.picked(with(FirstRun.TRACKER to "storygraph")))
        assertTrue(FirstRun.picked(with(FirstRun.TRACKER to "none")).isEmpty())
        assertEquals(AppAction.ServicePage("kohl"), FirstRun.goTo("koreader"))
        assertEquals(AppAction.ServicePage("link:kobo"), FirstRun.goTo("kobo"))
        assertEquals(AppAction.AddBook, FirstRun.goTo("paper"))
        assertEquals(AppAction.ServicePage("mihon"), FirstRun.goToTracker("anilist"))
        assertEquals(AppAction.ServicePage("social:x"), FirstRun.goToShare("x"))
    }

    @Test fun stepsAreTrackersThenPlacesThenSharing() {
        val s = with(FirstRun.READS to "koreader,crosspoint", FirstRun.TRACKER to "goodreads", FirstRun.SHARES to "notion")
        assertEquals(listOf("goodreads", "koreader", "crosspoint", "share:notion"), setupSteps(s).map { it.id })
        assertTrue(setupSteps(s).none { it.done })
        val on = s.copy(services = mapOf("goodreads" to ServiceState("goodreads", linked = true)))
        assertEquals(on.service("goodreads").linked, setupSteps(on).first().done)
    }

    @Test fun aBookThroughToAPickedTracker() {
        val s = with(FirstRun.TRACKER to "goodreads").copy(books = mapOf("doc" to book), services = mapOf("goodreads" to ServiceState("goodreads", linked = true)))
        assertFalse(FirstRun.bookSynced(s))
        assertTrue(FirstRun.bookSynced(s.copy(sent = mapOf("goodreads|doc" to listOf(SendEvent(1L, to = 40))))))
        assertFalse(FirstRun.bookSynced(s.copy(sent = mapOf("hardcover|doc" to listOf(SendEvent(1L, to = 40))))))
    }

    @Test fun featuresAreSpreadOverTwoWeeks() {
        assertNull(FirstRun.drip(Snapshot(), 100, 12))
        val s = with(FirstRun.FLOWING to "100")
        val days = (100L until 114L).map { FirstRun.drip(s, it, 12)!! }
        assertEquals((0 until 12).toList(), days.distinct())
        assertNull(FirstRun.drip(s, 114, 12))
    }

    @Test fun noTipsBeforeTheTourAndTheFirstBook() {
        assertNull(tipFor(with(FirstRun.TOUR to "wait", FirstRun.FLOWING to "100"), 100))
        assertNull(tipFor(with(FirstRun.TOUR to "done"), 100))
        val s = with(FirstRun.TOUR to "done", FirstRun.FLOWING to "100")
        assertEquals(-1, tipFor(s, 100)!!.index)
        assertNull(tipFor(s.copy(extras = s.extras + ("tips.away" to "f0")), 100))
        // An install from before: one a day, as it was.
        assertEquals("100", tipFor(Snapshot(), 100)!!.key)
    }

    @Test fun askingWhetherSomethingIsWrong() {
        assertNull(FirstRun.helpTurn(Snapshot(), 100))
        val s = with(FirstRun.SINCE to "100")
        assertNull(FirstRun.helpTurn(s, 100))
        assertEquals(1, FirstRun.helpTurn(s, 101))
        assertNull(FirstRun.helpTurn(s.copy(extras = s.extras + (FirstRun.HELP_SEEN to "2")), 103))
        assertEquals(4, FirstRun.helpTurn(s.copy(extras = s.extras + (FirstRun.HELP_SEEN to "2")), 104))
        assertEquals(32, FirstRun.helpTurn(s, 134))
        assertNull(FirstRun.helpTurn(s.copy(extras = s.extras + (FirstRun.FLOWING to "101")), 104))
        assertNull(FirstRun.helpTurn(s.copy(extras = s.extras + (FirstRun.HELP_OFF to "1")), 104))
        assertEquals(1, FirstRun.helpCount(s, 1))
        val shown = s.copy(extras = s.extras + (FirstRun.HELP_SHOWN to "21,9"))
        assertEquals(9, FirstRun.helpCount(shown, 21))
        assertEquals(10, FirstRun.helpCount(shown, 25))
    }
}
