import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.KoCalibreReceive
import io.github.prithirajn.readync.sync.KoWifiReceive
import io.github.prithirajn.readync.sync.Primary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Books received by KOReader's exports alone are read by the sync: its list of ways used to leave them out. */
class KoReaderOnTest {
    @Test fun eachWayInCounts() {
        assertFalse(KoCalibreReceive.readerOn(Snapshot()))
        for (key in listOf(KoCalibreReceive.OK_AT, KoWifiReceive.OK_AT)) {
            val s = Snapshot().copy(extras = mapOf(key to "1"))
            assertTrue(key, KoCalibreReceive.readerOn(s))
            assertTrue(key, "koreader" in Primary.candidates(s, "book"))
        }
    }
}
