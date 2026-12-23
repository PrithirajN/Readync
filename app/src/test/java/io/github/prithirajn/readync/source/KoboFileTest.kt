package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KoboFileTest {
    @Test fun times() {
        val want = 1714558830000L
        assertEquals(want, KoboFile.time("2024-05-01T10:20:30Z"))
        assertEquals(want, KoboFile.time("2024-05-01T10:20:30"))
        assertEquals(want + 123, KoboFile.time("2024-05-01T10:20:30.123"))
        assertEquals(want, KoboFile.time("2024-05-01T10:20:30+00:00"))
        assertEquals(0L, KoboFile.time(""))
    }

    @Test fun positions() {
        val lib = KoboFile.Library(listOf(
            KoboFile.Item("file:///mnt/onboard/Books/Strand - Lee.epub", "Strand", "Fonda Lee", 0.42, false, 1L, true, emptyList()),
            KoboFile.Item("file:///mnt/onboard/Books/Done.epub", "Done", null, 0.9, true, 2L, true, emptyList()),
            KoboFile.Item("abc-store-id", "Untouched", null, 0.0, false, 0L, false, emptyList()),
        ))
        val ps = KoboFile.positions(lib)
        assertEquals(2, ps.size)
        assertEquals("Strand - Lee.epub", ps[0].fileName)
        assertEquals("Fonda Lee", ps[0].author)
        assertEquals(1.0, ps[1].fraction, 0.0)
        assertTrue(ps.all { it.path.startsWith("kobofile:") })
    }
}
