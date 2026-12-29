package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.WebNovel

/**
 * A web novel's progress by chapter (8 Dec): the furthest chapter you've read, in your copy or on
 * the story's own site, out of all the story's chapters. Used when the story has more chapters
 * than your copy, or you've read further on the site, so trackers get how far through the whole
 * story you are instead of a percentage of an older copy.
 */
object WebProgress {
    data class At(val chapter: Int, val of: Int, val percent: Int, val onSite: Boolean = false) {
        val line: String get() = "Ch $chapter of $of" + if (onSite) ", read on the site" else ""
    }

    fun of(web: WebNovel?, filePercent: Int): At? {
        val w = web ?: return null
        val total = w.chapters?.takeIf { it > 0 } ?: return null
        val copy = w.copyChapters?.takeIf { it > 0 }
        val fileChapter = if (copy != null) w.chapterAt(filePercent / 100.0) else null
        val site = w.siteRead?.takeIf { it > 0 }?.coerceAtMost(total)
        // Further on the site than in your copy: that chapter, whole.
        if (site != null && site > (fileChapter ?: 0)) {
            val p = if (site >= total && w.complete == true) 100 else Math.floor(site * 100.0 / total).toInt().coerceIn(0, 99)
            return At(site, total, p, onSite = true)
        }
        if (copy == null || total <= copy) return null
        val chapter = fileChapter ?: return null
        // The whole chapters behind you plus the part of this one, out of the story's.
        val exact = filePercent / 100.0 * copy
        val p = Math.floor(exact / total * 100).toInt().coerceIn(0, 99)
        return At(chapter.coerceAtMost(total), total, p)
    }

    /** The chapter you've reached in your copy (null when the copy's chapters aren't known). */
    fun copyChapter(web: WebNovel?, filePercent: Int): Int? {
        val w = web ?: return null
        if ((w.copyChapters ?: 0) <= 0) return null
        return w.chapterAt(filePercent / 100.0)?.takeIf { it > 0 }
    }
}
