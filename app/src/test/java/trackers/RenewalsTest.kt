package io.github.prithirajn.readync.trackers

import org.junit.Assert.assertEquals
import org.junit.Test

class RenewalsTest {
    private var calls = 0
    private var issued = 0

    /** A renewal as a tracker does it: only when the token's run out, the refresh token swapped. */
    private fun access(s: Session): String = Renewals.run("test-tracker", s, "refresh", listOf("access", "refresh", "expires")) {
        if (s.data.optLong("expires") > 100) return@run s.data.getString("access")
        calls++
        issued++
        s.put("access", "a$issued"); s.put("refresh", "r$issued"); s.put("expires", 1000L)
        s.data.getString("access")
    }

    @Test fun aCopyWithTheOldRefreshTokenTakesTheNewOne() {
        val saved = """{"access":"a0","refresh":"r0","expires":0}"""
        val first = Session(saved)
        val second = Session(saved)
        assertEquals("a1", access(first))
        // The second copy still holds r0, already used: it takes r1's tokens, not renewing with r0.
        assertEquals("a1", access(second))
        assertEquals("r1", second.data.getString("refresh"))
        assertEquals(1, calls)
    }
}
