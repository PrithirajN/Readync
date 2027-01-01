package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store

/**
 * Where a one-liner went out alone, as the whole review: that review is Readync's to change. Any other
 * review on a tracker may have been written there, and a one-liner alone doesn't replace it (30 Dec).
 */
internal object OneLinerPosts {
    private const val KEY = "oneLiner.posted"
    private fun keys(s: Snapshot) = s.extras[KEY]?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /** Whether the words there came from here: a one-liner posted before, or a review sent with this link ("4.0|hash"). */
    fun ours(s: Snapshot, link: Link): Boolean = link.key in keys(s) ||
        link.reviewSent?.takeIf { !it.startsWith("x:") && !it.startsWith("k:") }?.split('|')?.getOrNull(1)?.let { it != "0" && it.isNotEmpty() } == true

    fun posted(store: Store, link: Link) = store.update { s -> s.copy(extras = s.extras + (KEY to (keys(s) + link.key).joinToString("\n"))) }
}
