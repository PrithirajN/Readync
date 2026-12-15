package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.ReadStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StoryGraphStatusTest {
    // StoryGraph's status button as served on 15 Dec 2026 (its data-action holds a ">").
    private fun button(label: String, words: String) = """<div data-controller="status-menu"> <button class="read-status-label h-40px w-full rounded-full" data-status-menu-target="button" data-action="click->status-menu#toggle" aria-haspopup="true" aria-expanded="false" title="Book marked as $label" aria-label="Book marked as $label">$words</button></div>"""

    @Test fun readIsFinished() = assertEquals(ReadStatus.FINISHED, StoryGraphTracker.statusFrom(button("read", "Read")))
    @Test fun currentlyReading() = assertEquals(ReadStatus.READING, StoryGraphTracker.statusFrom(button("currently reading", "Currently reading")))
    @Test fun didNotFinish() = assertEquals(ReadStatus.DNF, StoryGraphTracker.statusFrom(button("did not finish", "Did not finish")))
    @Test fun olderButtonWithoutLabel() = assertEquals(ReadStatus.FINISHED, StoryGraphTracker.statusFrom("""<button class="read-status-label x">Read</button>"""))
}
