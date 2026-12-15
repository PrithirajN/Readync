package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.BookCopies
import io.github.prithirajn.readync.trackers.AudiobookshelfTracker
import io.github.prithirajn.readync.trackers.JellyfinTracker

/**
 * A copy for audiobook places (15 Dec): a book you read on your CrossPoint that's linked to an
 * audiobook (Audiobookshelf, Jellyfin, Emby) and has no copy here gets the reader's own file,
 * when the reader is on the Wi-Fi with File transfer open. One book a sync, each at most once a day.
 */
internal fun SyncEngine.copyFromReaderForAudiobooks() {
    val ctx = BookCopies.appContext ?: return
    val snap = store.snapshot
    if (snap.account == null && snap.extras[DeviceSends.HOST] == null) return
    val now = System.currentTimeMillis() / 1000
    val audio = listOf(AudiobookshelfTracker.id, JellyfinTracker.id, "emby").filter { snap.service(it).linked }
    if (audio.isEmpty()) return
    val book = snap.books.values
        .filter { b -> b.origin == null && !b.isMangaOrComic && b.status == io.github.prithirajn.readync.data.ReadStatus.READING }
        .filter { b -> audio.any { id -> snap.link(id, b.document)?.externalId != null } }
        .filter { b -> !BookCopies.has(ctx, b.document) && b.document !in BookCopies.busy.value }
        .filter { b -> now - (snap.extras[TRIED + b.document]?.toLongOrNull() ?: 0L) > 86_400L }
        .maxByOrNull { it.timestamp } ?: return
    store.update { s -> s.copy(extras = s.extras + (TRIED + book.document to now.toString())) }
    runCatching { BookCopies.fromReader(ctx, store, book) }
        .onSuccess { store.log(null, "Kept ${book.displayTitle} from your CrossPoint, for exact places in its audiobook") }
}

private const val TRIED = "copy.reader.tried."
