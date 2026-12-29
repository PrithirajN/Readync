package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.WebNovel
import io.github.prithirajn.readync.source.WebNovels
import io.github.prithirajn.readync.trackers.Trackers

/**
 * Books linked to a story on a web novel site by searching for their title: whether it's really the same
 * book (28 Dec: a published book was taken for another writer's story of the same name, which brought its
 * new chapters, its description and a lower percentage on your trackers).
 */
object Stories {
    /** So far ahead that a book you've said isn't a web novel is never searched for again. */
    private const val NEVER = 4_102_444_800L

    /**
     * A link made by searching and not checked yet. Opening a book's details used to forget that a link was
     * found rather than chosen; those have no copy of yours counted, which one you chose always has.
     */
    internal fun unsure(w: WebNovel): Boolean = w.author == null && (w.found || w.copyAt == 0L && w.copyChapters == null)

    /** Whether a found link should go: the authors differ, or there's nothing to tell by. One you read on the site itself stays. */
    internal fun wrong(b: Book, w: WebNovel): Boolean = w.found && w.author != null && w.siteRead == null && !WebNovels.sameWriter(b.author, w.author.takeIf { it != "none" })

    /** Takes a story off a book, with what came from it: its new-chapters cards, and its description and cover. */
    fun unlink(store: Store, document: String, forGood: Boolean = false): Boolean {
        val s0 = store.snapshot
        val w = s0.webNovels[document] ?: return false
        val b = s0.books[document]
        store.update { s ->
            val book = s.books[document]?.let { x ->
                val said = x.descriptionSource == w.site
                val pictured = w.cover != null && x.coverUrl == w.cover
                if (!said && !pictured) x
                else x.copy(description = x.description.takeIf { !said }, descriptionSource = x.descriptionSource.takeIf { !said }, coverUrl = x.coverUrl.takeIf { !pictured }, detailsFetched = false)
            }
            s.copy(
                webNovels = s.webNovels - document,
                releases = if (b == null) s.releases else s.releases.filterValues { !Releases.chaptersOf(it, b.displayTitle) },
                books = if (book == null) s.books else s.books + (document to book),
                webSearched = if (forGood) s.webSearched + (document to NEVER) else s.webSearched,
            )
        }
        // Its progress went out as a part of the longer story: sent again as the book's own.
        if (b != null && WebProgress.of(w, b.shownPercent) != null || w.ongoing && b != null && b.percent >= 98) {
            for (t in Trackers.all) if (store.snapshot.service(t.id).let { it.linked && it.enabled }) SyncEngine.queue(store, t.id, listOf(document))
        }
        return true
    }
}

/** Links found by searching, made before authors were checked: each looked at once, a few a sync, and the wrong ones undone. */
internal fun SyncEngine.checkStories() {
    val unsure = store.snapshot.webNovels.filterValues(Stories::unsure).keys.take(SyncEngine.SERIAL_PAGES_PER_SYNC)
    for (doc in unsure) {
        val w = store.snapshot.webNovels[doc] ?: continue
        val got = runCatching { WebNovels.fetch(w.url) }.getOrNull()?.web ?: continue
        store.update { s -> s.webNovels[doc]?.let { s.copy(webNovels = s.webNovels + (doc to it.copy(found = true, author = got.author, coverUrl = got.coverUrl))) } ?: s }
    }
    for ((doc, w) in store.snapshot.webNovels) {
        val b = store.snapshot.books[doc] ?: continue
        if (!Stories.wrong(b, w)) continue
        Stories.unlink(store, doc)
        store.log(null, "\u201C${b.displayTitle}\u201D isn't the story of that name on ${w.site}" + (w.author?.takeIf { it != "none" }?.let { " by $it" } ?: "") + ": unlinked")
    }
}
