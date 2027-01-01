package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NewYearTest {
    private fun due(y: Int, m: Int, d: Int, s: Snapshot = Snapshot()) = NewYear.due(s, LocalDate.of(y, m, d))

    @Test fun onlyInTheFirstWeekOf2027() {
        assertFalse(due(2026, 12, 31)); assertTrue(due(2027, 1, 1)); assertTrue(due(2027, 1, 7))
        assertFalse(due(2027, 1, 8)); assertFalse(due(2028, 1, 1))
    }

    @Test fun onlyOnce() = assertFalse(due(2027, 1, 1, Snapshot(extras = mapOf(NewYear.KEY to "1"))))
}
