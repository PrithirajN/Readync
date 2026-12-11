package io.github.prithirajn.readync.trackers

/**
 * A reading app's whole library, read once and kept a few minutes (6 Dec): Kobo, PocketBook,
 * Plex and Storytel list everything in one go, and a sync asks about many books one after
 * another (finding each, its state, its place). Forgotten after [maxAgeMs] or when written to.
 */
internal class LibraryCache<T>(private val maxAgeMs: Long = 10 * 60_000L) {
    @Volatile private var at = 0L
    @Volatile private var value: T? = null

    @Synchronized
    fun get(load: () -> T): T {
        val v = value
        if (v != null && System.currentTimeMillis() - at < maxAgeMs) return v
        return load().also { value = it; at = System.currentTimeMillis() }
    }

    fun clear() { value = null; at = 0 }
}

/** The books in [list] that could be [title] (by [author]), best first, for matching against a library. */
internal fun libraryMatches(list: List<RemoteBook>, title: String, author: String?): List<RemoteBook> {
    val want = titleWords(title)
    val surname = author?.lowercase()?.split(Regex("[^\\p{L}]+"))?.lastOrNull { it.length >= 3 }
    return likely(list, title).sortedByDescending { b ->
        val have = titleWords(b.title)
        val share = if (want.isEmpty()) 0.0 else want.count { it in have }.toDouble() / want.size
        share + (if (surname != null && b.author?.lowercase()?.contains(surname) == true) 0.5 else 0.0)
    }.take(15)
}
