package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.MangaDex
import io.github.prithirajn.readync.source.MihonBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 29 Dec: Domu, one finished volume, is 4 chapters on MangaDex and 6 in Mihon. */
class MangaSettleTest {
    private fun ch(n: Int, read: Boolean, page: Int = 0) = MihonBackup.Chapter("/$n", "Chapter $n", n.toDouble(), read, page, if (read || page > 0) 1798500000L else null)
    private fun series(chapters: List<MihonBackup.Chapter>, complete: Boolean = true, last: Double? = 6.0) =
        MihonBackup.Series(1, "/manga/domu", "Domu", "Otomo Katsuhiro", null, true, chapters, emptyList(), complete = complete, lastListed = last)
    private val dex = MangaDex.Map("id", "Domu", listOf(MangaDex.Volume("1", (1..4).map { MangaDex.Chapter(it.toDouble(), 58) })))

    @Test fun theWholeBookIsOneVolume() {
        // As a phone paired with a tablet gets it: only the chapters read, and how many there are.
        val s = series(listOf(ch(1, true, 42), ch(2, false, 19)))
        val m = MangaVolumes.settle(dex, s)
        assertEquals(6, m.volumes.single().chapters.size)
        val p = MangaVolumes.of(m, s.chapters).single()
        assertEquals((43 + 20) / (6 * 43.0), p.percent, 0.001); assertEquals(2.0, p.lastChapter!!, 0.0)
        assertSame(m, MangaVolumes.settle(m, s))
    }
    @Test fun notFinishedAtChapterFourAndNoSecondVolume() {
        val s = series((1..4).map { ch(it, true, 42) } + ch(5, false, 3))
        val m = MangaVolumes.settle(dex, s)
        assertFalse(MangaVolumes.of(m, s.chapters).single().finished); assertTrue(MangaVolumes.upcoming(m, s.chapters).isEmpty())
        val all = series((1..6).map { ch(it, true, 42) })
        assertTrue(MangaVolumes.of(MangaVolumes.settle(m, all), all.chapters).single().finished)
    }
    @Test fun anOngoingSeriesStillHasVolumesToCome() {
        val s = series((1..5).map { ch(it, true, 42) }, complete = false)
        assertSame(dex, MangaVolumes.settle(dex, s)); assertEquals("2", MangaVolumes.upcoming(dex, s.chapters).single().volume)
    }
    @Test fun aSourceWithFewerChaptersChangesNothing() = assertSame(dex, MangaVolumes.settle(dex, series(listOf(ch(1, true, 42)), last = 2.0)))

    private fun dexOf(vararg sizes: Int): MangaDex.Map { var n = 0; return MangaDex.Map("id", "X", sizes.mapIndexed { i, k -> MangaDex.Volume("${i + 1}", (1..k).map { MangaDex.Chapter((++n).toDouble(), 20) }) }) }
    private fun sizes(m: MangaDex.Map) = m.volumes.map { it.chapters.size }

    @Test fun aLongSeriesKeepsItsVolumes() {
        val read = listOf(ch(1, true, 19))
        // 58 chapters, MangaDex has the first volume only: the rest are volumes too, not one huge book.
        assertEquals(listOf(10, 9, 9, 9, 9, 9, 3), sizes(MangaVolumes.settle(dexOf(10), series(read, last = 58.0))))
        assertEquals(listOf(10, 10, 10, 10, 10, 8), sizes(MangaVolumes.settle(dexOf(10, 10, 10), series(read, last = 58.0))))
        // A couple of extra chapters end the last volume.
        assertEquals(listOf(10, 10, 13), sizes(MangaVolumes.settle(dexOf(10, 10, 10), series(read, last = 33.0))))
        val s = series(read, last = 58.0); assertFalse(MangaVolumes.oneBook(MangaVolumes.settle(dexOf(10), s), s))
    }
    @Test fun withNoVolumesListedAShortOneIsABook() {
        fun est(top: Double, at: Int) = series((1..at).map { ch(it, true, 19) }, last = top).let { it to MangaVolumes.settle(MangaVolumes.estimate("x", "X", at.toDouble()), it) }
        est(11.0, 2).let { (s, m) -> assertEquals(listOf(11), sizes(m)); assertTrue(MangaVolumes.oneBook(m, s)) }
        est(58.0, 56).let { (s, m) -> assertEquals(listOf(9, 9, 9, 9, 9, 9, 4), sizes(m)); assertFalse(MangaVolumes.oneBook(m, s)) }
    }
    @Test fun oneFinishedVolumeHasItsOwnName() {
        assertTrue(MangaVolumes.oneBook(dex, series(listOf(ch(1, true))))); assertFalse(MangaVolumes.oneBook(dex, series(listOf(ch(1, true)), complete = false)))
        assertEquals("1", MangaVolumes.numberOf(io.github.prithirajn.readync.data.Book("manga:abc:v1", "Domu", null, 0.1, io.github.prithirajn.readync.data.ReadStatus.READING, 1)))
    }

    @Test fun mangaDexsWordIsEnoughWhenTheTabletDoesntSay() {
        val s = series(listOf(ch(1, true, 42), ch(2, false, 19)), complete = false, last = null)
        assertFalse(MangaVolumes.oneBook(dex, s))
        fun said(status: String, vol: String) = MangaDex.withStatus(dex, org.json.JSONObject("""{"data":{"attributes":{"status":"$status","lastVolume":$vol,"lastChapter":"4"}}}"""))
        val m = said("completed", "\"1\""); assertTrue(MangaVolumes.oneBook(MangaVolumes.settle(m, s), s))
        assertEquals(m, MangaDex.Map.fromJson(m.toJson())); assertEquals(dex, MangaDex.Map.fromJson(dex.toJson()))
        assertFalse(MangaVolumes.oneBook(said("ongoing", "null"), s)); assertFalse(MangaVolumes.oneBook(said("completed", "\"7\""), s))
        // Read on past chapter 4: the rest is still this book.
        val on = series((1..4).map { ch(it, true, 42) } + ch(5, false, 3), complete = false, last = null)
        val k = MangaVolumes.settle(m, on); assertFalse(MangaVolumes.of(k, on.chapters).single().finished); assertTrue(MangaVolumes.upcoming(k, on.chapters).isEmpty())
    }

    @Test fun theRealBackup() {
        val f = java.io.File("/tmp/domu.tachibk"); assumeTrue(f.isFile)
        val s = MihonBackup.parse(f.readBytes()).first { it.title == "Domu" }
        assertTrue(s.complete); assertEquals(6.0, s.lastListed!!, 0.0)
        assertEquals(0.244, MangaVolumes.of(MangaVolumes.settle(dex, s), s.chapters).single().percent, 0.001)
    }
}
