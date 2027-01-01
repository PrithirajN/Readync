package io.github.prithirajn.readync

import io.github.prithirajn.readync.sync.BusyLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class BusyLogTest {
    @Test fun stepsThatDidNothingAreLeftOut() {
        val recent = "Sync: Extra: Embertale reading time|1000|1000|0\nSync: Extra: ARCs|1000|1000|4\nSync: Extra: Exports|1000|2000|900"
        val s = BusyLog.describe(null, recent, null, ZoneOffset.UTC)!!
        assertFalse(s, "Embertale" in s || "ARCs" in s)
        assertTrue(s, "Extra: Exports (ended 00:00:02, 0.9s CPU)" in s)
        assertNull(BusyLog.describe(null, "Sync: Extra: ARCs|1000|1000|4", null, ZoneOffset.UTC))
    }

    @Test fun aJobGoingIsNamed() {
        assertEquals("Job: Send to Readync check (from 00:00:01)", BusyLog.describe("Job: Send to Readync check|1000", null, null, ZoneOffset.UTC))
    }

    @Test fun threadsAreReadAndAddedUp() {
        val line = "12 (pool (a) b) S 1 1 0 0 -1 0 0 0 0 0 30 20 0 0 20"
        assertEquals("pool (a) b" to 500L, BusyLog.threadStat(line, 10))
        val was = mapOf("1 main" to 100L, "7 worker-1" to 0L)
        val now = mapOf("1 main" to 3100L, "7 worker-1" to 400L, "8 worker-2" to 600L)
        val one = BusyLog.sample(0, 60_000, 4100, was, now)
        assertEquals("0|60000|4100|main=3000;worker=1000", one)
        val s = BusyLog.describe(null, null, one + "\n" + BusyLog.sample(60_000, 120_000, 2000, now, now + ("1 main" to 5100L)), ZoneOffset.UTC)!!
        assertEquals("nothing it had noted; in the background 00:00:00–00:02:00: 6.1s CPU (main 5.0s, worker 1.0s)", s)
    }
}
