package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.trackers.RemotePosition

/** Places further along on a service than here: which ones count. */
object FurtherPlace {
    /** How much older than the book's own place one may be: past this it's likely from an earlier read. */
    private const val OLDEST = 30 * 86_400L

    /**
     * How far you are on a tracker that isn't read back in full: what this app last sent, or what the
     * tracker shows when that's further (a percent more is only its rounding).
     */
    fun there(lastSent: Int?, shown: Int?): Int? = when {
        shown == null -> lastSent
        lastSent == null || shown > lastSent + 1 -> shown
        else -> lastSent
    }

    /**
     * Whether [p], older than [book]'s own place, still counts because it's further along. Not when it was
     * looked at before ([seen]), is what this app put there, was finished (an earlier read), is from before
     * you started it again or set it back yourself, or is over a month older.
     */
    fun counts(p: RemotePosition, book: Book, link: Link, seen: Double?, backAt: Long?, rereadAt: Long?): Boolean = when {
        p.finished || p.fraction >= 0.98 || book.status == ReadStatus.FINISHED -> false
        p.fraction <= book.percentage + 0.005 -> false
        book.timestamp - p.updatedAt > OLDEST -> false
        seen != null && kotlin.math.abs(seen - p.fraction) < 0.0005 -> false
        link.lastPercent?.let { p.fraction * 100 <= it + 1 } == true -> false
        p.updatedAt <= maxOf(backAt ?: 0L, rereadAt ?: 0L) -> false
        else -> true
    }
}
