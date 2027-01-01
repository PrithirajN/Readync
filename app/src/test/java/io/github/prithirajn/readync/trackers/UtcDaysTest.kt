package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** 29 Dec, a report from the US: BookOrbit's "2026-12-28T00:00:00.000Z" went to every tracker as 27 December. */
class UtcDaysTest {
    private fun day(v: String, z: String) = Instant.ofEpochSecond(daySeconds(v, ZoneId.of(z))).atZone(ZoneId.of(z)).toLocalDate().toString()

    @Test fun theDayIsTheSameEverywhere() {
        for (z in listOf("America/New_York", "America/Los_Angeles", "Pacific/Honolulu", "UTC", "Europe/London", "Asia/Kolkata", "Pacific/Auckland"))
            for (d in listOf("2026-12-28", "2026-07-01", "2026-03-08")) assertEquals("$z $d", d, day("${d}T00:00:00.000Z", z))
    }
    @Test fun aRealMomentStays() {
        val t = "2026-12-28T01:30:00Z"
        assertEquals(isoSeconds(t), daySeconds(t, ZoneId.of("America/New_York")))
        assertEquals(isoSeconds("2026-12-28T00:00:00Z"), daySeconds("2026-12-28T00:00:00Z", ZoneId.of("Asia/Kolkata")))
        assertEquals(0L, daySeconds(null))
    }
}
