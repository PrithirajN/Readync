package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Test

/** The simpler layout (13 Dec): which tabs show, and where each place you read starts. */
class FirstRunTest {
    @Test fun installsFromBeforeKeepEveryTab() {
        assertEquals(Tab.entries.toList(), FirstRun.tabs(Snapshot()))
    }

    @Test fun newInstallsStartWithThreeTabs() {
        val s = Snapshot().copy(extras = mapOf(FirstRun.SIMPLE to "1"))
        assertEquals(listOf(Tab.LIBRARY, Tab.HIGHLIGHTS, Tab.SYNC), FirstRun.tabs(s))
        val more = s.copy(extras = s.extras + (FirstRun.SHOW_STATS to "1"))
        assertEquals(listOf(Tab.LIBRARY, Tab.HIGHLIGHTS, Tab.STATS, Tab.SYNC), FirstRun.tabs(more))
    }

    @Test fun answersAreRead() {
        val s = Snapshot().copy(extras = mapOf(FirstRun.READS to "koreader,paper", FirstRun.TRACKER to "storygraph"))
        assertEquals(listOf("koreader", "paper"), FirstRun.reads(s))
        assertEquals("storygraph", FirstRun.tracker(s))
        assertEquals(null, FirstRun.tracker(s.copy(extras = mapOf(FirstRun.TRACKER to "none"))))
        assertEquals(AppAction.ServicePage("kosync"), FirstRun.goTo("koreader"))
        assertEquals(AppAction.ServicePage("link:kobo"), FirstRun.goTo("kobo"))
        assertEquals(AppAction.AddBook, FirstRun.goTo("paper"))
    }
}
