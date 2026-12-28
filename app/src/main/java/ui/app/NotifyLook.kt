package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.ui.theme.Look

/**
 * Notifications in the app's look (24 Dec): the status-bar icon (the Highlighter's R with its
 * marker stroke, or the Riso R) and the accent Android tints them with.
 */
object NotifyLook {
    /** The status-bar icon to use for [res]: the app's own R follows the look; others stay. */
    fun icon(res: Int): Int = if (res == R.drawable.ic_stat_sync && Look.hi) R.drawable.ic_stat_hi else res

    /** The tint for the notification's icon and accents. */
    val color: Int get() = if (Look.hi) 0xFFFFD43B.toInt() else 0xFFFF4152.toInt()
}
