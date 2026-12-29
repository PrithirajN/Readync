package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus

/**
 * Jumps aren't reading. Opening the contents, following a link or checking the endnotes moves your
 * position far ahead for a moment, and as trackers are never moved back on their own, that jump
 * would stay as your progress there. So a big move forward is held (the book here shows it; the
 * trackers keep where you were) until a later position near it says you're reading there. Back
 * before it, and it was a jump: dropped. (After ShelfSync 1.8.4, which sends no jump either.)
 *
 * Held as "jumped to;when;from;from when" (fractions and unix seconds) in the snapshot's extras.
 *
 * But a long sitting with the reader offline (or between syncs) also arrives as one big move: Tender
 * Is the Flesh went from 37% to 57% in an evening and was held as a jump (9 Dec). So the reading
 * sessions your CrossPoint measured settle it: enough minutes on the book between the two places
 * for the pages moved (at most [SECS_PER_PAGE] seconds a page) and it was reading, sent at once.
 */
object Jumps {
    /** A move forward at least this big (a tenth of the book) waits... */
    const val BIG = 0.10
    /** ...and needs at least this many print pages to count, so a short book's chapter isn't one. */
    const val PAGES = 25
    /** Reading time that proves the pages were read: this many seconds a page (a fast reader's pace). */
    const val SECS_PER_PAGE = 20
    /** Pages assumed for a book whose length isn't known. */
    private const val UNKNOWN_PAGES = 300

    fun key(document: String) = "jump.$document"

    sealed interface Decision
    /** Held: nothing goes to trackers yet. */
    data class Hold(val saved: String, val note: String) : Decision
    /** Let go: the position goes out as usual. */
    data class Release(val note: String?) : Decision

    private data class Held(val to: Double, val at: Long, val from: Double, val fromAt: Long?)

    private fun parse(saved: String?): Held? = saved?.split(';')?.takeIf { it.size == 3 || it.size == 4 }?.let {
        val to = it[0].toDoubleOrNull() ?: return null
        val at = it[1].toLongOrNull() ?: return null
        val from = it[2].toDoubleOrNull() ?: return null
        Held(to, at, from, it.getOrNull(3)?.toLongOrNull())
    }

    /** From when to when reading time counts for a move: the old place's time to the new one's. */
    fun window(old: Book?, saved: String?, at: Long): LongRange? {
        val held = parse(saved)
        val from = held?.fromAt ?: held?.at?.let { it - 2 * 86_400L } ?: old?.timestamp ?: return null
        return from..at
    }

    /** Was [secs] of measured reading enough for a move from [from] to [to] in a book of [pages]? */
    fun readEnough(from: Double, to: Double, pages: Int?, secs: Int?): Boolean {
        if (secs == null || secs <= 0) return false
        val moved = (to - from) * ((pages ?: 0).takeIf { it > 0 } ?: UNKNOWN_PAGES)
        return secs >= moved * SECS_PER_PAGE
    }

    /** Where you were before a held jump, as a whole percent; null with none held. */
    fun before(saved: String?): Int? = parse(saved)?.let { Math.round(it.from * 100).toInt() }

    private fun pct(f: Double) = "${Math.round(f * 100)}%"

    /**
     * What to do with a new position [to] (at [at]) for a book that was [old]. [saved] is a jump held
     * for it. Null: nothing to do with jumps.
     */
    fun decide(old: Book?, saved: String?, to: Double, at: Long, status: ReadStatus?, readSecs: Int? = null): Decision? {
        val held = parse(saved)
        if (held != null) {
            if (at < held.at) return null
            // Measured reading since the place before the jump covers it: it was reading after all.
            if (to >= held.to - 0.02 && readEnough(held.from, to, old?.pageCount, readSecs)) {
                return Release("${Math.round(readSecs!! / 60.0)} min read on your CrossPoint since ${pct(held.from)}, so it's sent now")
            }
            if (at == held.at) return null
            return when {
                // Reading on from there (or near it): it was where you went to read. Sent now.
                to >= held.to - 0.02 && to <= held.to + BIG -> Release("reading on from ${pct(held.to)}, so it's sent now")
                // Further ahead again: still a jump until confirmed.
                to > held.to + BIG -> Hold("$to;$at;${held.from}" + (held.fromAt?.let { ";$it" } ?: ""), "jumped again to ${pct(to)}; sent once you read on from there")
                // Back before it: it was only a look. Your real place goes out.
                else -> Release("back to ${pct(to)}, so the jump to ${pct(held.to)} wasn't sent")
            }
        }
        val from = old?.percentage ?: return null
        if (old.status != ReadStatus.READING && old.status != ReadStatus.PAUSED) return null
        // A finish is said by marking the book read; a jump to the last pages (the endnotes) is held too.
        if (status == ReadStatus.FINISHED) return null
        val pages = old.pageCount ?: 0
        if (to - from < BIG || (pages > 0 && (to - from) * pages < PAGES)) return null
        // Read, not jumped: the reader measured the time for those pages.
        if (readEnough(from, to, old.pageCount, readSecs)) return null
        return Hold("$to;$at;$from;${old.timestamp}", "jumped from ${pct(from)} to ${pct(to)}; sent once you read on from there")
    }
}
