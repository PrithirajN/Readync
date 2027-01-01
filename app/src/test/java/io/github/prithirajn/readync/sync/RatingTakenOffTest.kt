package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.*
import io.github.prithirajn.readync.trackers.LibraryBook
import io.github.prithirajn.readync.trackers.SeekquelTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 30 Dec: a rating couldn't be cleared, and Seekquel's copy would have put it back. */
class RatingTakenOffTest {
    @Test fun itStaysOff() {
        val f = File.createTempFile("rate", ".json").also { it.delete() }
        val store = Store(f, object : Secrets { override fun seal(plain: String) = plain; override fun open(sealed: String): String? = sealed })
        store.update { it.copy(books = mapOf("a" to Book("a", "Sand Land", "Akira Toriyama", 1.0, ReadStatus.FINISHED, 1, rating = 4.3)), seekquelRatings = mapOf("a" to 4.3),
            services = mapOf("seekquel" to ServiceState("seekquel", linked = true, credential = "{}")),
            links = Link("seekquel", "a", "a", title = "Sand Land", libraryKeys = listOf("work:1")).let { l -> mapOf(l.key to l) }) }
        fun there(r: Double) = SyncEngine(store).importRatings(SeekquelTracker, listOf(LibraryBook(id = "1", title = "Sand Land", author = "Akira Toriyama", coverUrl = null, status = ReadStatus.FINISHED, fraction = 1.0, updatedAt = 0L, keys = setOf("work:1"), rating = r)))
        there(4.3); assertEquals(4.3, store.snapshot.books["a"]!!.rating!!, 0.0)
        FinishFlow.save(store, "a", null, null)
        assertNull(store.snapshot.books["a"]!!.rating); assertTrue("hardcover" in store.snapshot.extras[FinishFlow.UNSENT + "a"]!!)
        there(4.3); there(4.3); assertNull(store.snapshot.books["a"]!!.rating)
        // Not linked there: nothing left to take off.
        SyncEngine(store).clearRatings(); assertNull(store.snapshot.extras[FinishFlow.UNSENT + "a"])
        // Rated anew on Seekquel, or here: that counts.
        there(3.0); assertEquals(3.0, store.snapshot.books["a"]!!.rating!!, 0.0)
        FinishFlow.save(store, "a", 5.0, null); assertNull(store.snapshot.extras[FinishFlow.CLEARED + "a"])
        f.delete()
    }
}
