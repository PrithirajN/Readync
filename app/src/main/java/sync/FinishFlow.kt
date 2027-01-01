package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.net.ServiceException

/** The finish flow: rate and review a book once; it goes to every tracker that takes it. */
object FinishFlow {
    /** Finished books from the last two weeks that haven't been offered the flow yet. */
    const val RECENT_SECONDS = 14 * 86_400L

    /** Extras: the rating you took off a book, and the trackers it's still to be taken off. */
    const val CLEARED = "rating.cleared."
    const val UNSENT = "rating.unsent."

    /** Whether [rating], as a tracker still has it for [document], is the one you took away here. */
    fun tookAway(extras: Map<String, String>, document: String, rating: Double?): Boolean =
        rating != null && extras[CLEARED + document]?.toDoubleOrNull()?.let { kotlin.math.abs(it - rating) <= 0.25 } == true

    fun toRate(books: Collection<Book>, nowSeconds: Long = System.currentTimeMillis() / 1000): List<Book> =
        books.filter {
            it.status == ReadStatus.FINISHED && !it.reviewAsked && !it.held && it.rating == null &&
                nowSeconds - (it.finishedAt ?: it.timestamp) <= RECENT_SECONDS
        }.sortedByDescending { it.finishedAt ?: it.timestamp }

    /**
     * Saves the rating (0.5–5, half stars; null for none) and review, and the book in one sentence ([oneLiner]: null leaves it as it is, "" takes it away). Trackers that refused an
     * earlier version get another try, since it changed.
     */
    fun save(store: Store, document: String, rating: Double?, review: String?, oneLiner: String? = null) {
        store.update { s ->
            val b = s.books[document] ?: throw ServiceException("That book isn't in your library any more")
            // A rating you didn't change stays exact (Seekquel's 4.3 isn't turned into 4.5 by adding a review).
            // Tenths, like Seekquel; a rating you didn't change is kept exactly as it was.
            val r = if (rating != null && rating == b.rating) rating else rating?.let { Math.round(it * 10) / 10.0 }
            if (r != null && (r < 0.1 || r > 5.0)) throw ServiceException("Ratings go from 0.1 to 5 stars")
            // Taken away here: not brought back by a tracker that still has it, and removed there where that can be done.
            val gone = b.rating != null && r == null
            val extras = if (gone) s.extras + (CLEARED + document to b.rating.toString()) + (UNSENT + document to io.github.prithirajn.readync.trackers.Trackers.all.filter { it.clearsRatings }.joinToString(",") { it.id })
                else if (r != null) s.extras - (CLEARED + document) - (UNSENT + document) else s.extras
            s.copy(extras = extras, books = s.books + (document to b.copy(rating = r, review = review?.trim()?.ifEmpty { null }, oneLiner = if (oneLiner == null) b.oneLiner else oneLiner.replace(Regex("\\s+"), " ").trim().ifEmpty { null }, reviewAsked = true)))
        }
    }

    /** "Not now": stop offering the flow for this book. It can still be rated from its page. */
    fun dismiss(store: Store, document: String) = store.update { s ->
        val b = s.books[document] ?: return@update s
        s.copy(books = s.books + (document to b.copy(reviewAsked = true)))
    }
}
