package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.Clipping

/**
 * Where a highlight's entry goes on a tracker whose entries also set your progress (StoryGraph's
 * journal, Goodreads' updates). Such a tracker counts the pages between one entry and the next as
 * read, so an entry behind the last one, followed by your place again, counted those pages twice
 * (30 Dec: 66%, a quote at 57%, then 66% again, "15 pages read"). So no entry goes behind what the
 * tracker already has; the quote's own words still say its real page.
 */
internal object EntryPlace {
    /** Its own place ([own], 0–100), but not behind [reached] (what the tracker has) nor past [now] (where you are). */
    fun percent(own: Int?, reached: Int?, now: Int): Int = maxOf(own ?: now, reached ?: 0).coerceAtMost(now)

    /**
     * The page for an entry at [percent] in the tracker's edition of [total] pages: the highlight's
     * exact page when that's where the entry goes, and never behind [reached], the page the tracker
     * is at, unless that's further than this entry. Null when the page count isn't known.
     */
    fun page(clip: Clipping, total: Int?, percent: Int, reached: Int? = null): Int? {
        val t = total?.takeIf { it > 1 } ?: return null
        val atOwn = clip.percent != null && Math.round(clip.percent * 100).toInt() == percent
        val page = if (atOwn) clip.pageOf(t) ?: return null else Math.round(percent / 100.0 * t).toInt().coerceIn(1, t)
        val floor = reached?.takeIf { it in 1..t && Math.round(it * 100.0 / t) <= percent } ?: 0
        return maxOf(page, floor)
    }
}
