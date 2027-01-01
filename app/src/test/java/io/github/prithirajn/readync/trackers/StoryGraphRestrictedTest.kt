package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryGraphRestrictedTest {
    @Test fun itsOwnPageIsKnown() {
        assertTrue(StoryGraphTracker.restricted("<h1>Unusual activity detected</h1><p>This can happen when we detect you were shown the StoryGraph login page through an app other than StoryGraph.</p>"))
        assertFalse(StoryGraphTracker.restricted("<h1>Sign in</h1>"))
    }
}
