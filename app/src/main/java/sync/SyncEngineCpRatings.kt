package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.source.CrossPointClient

/**
 * Your star ratings and CrossPoint's, kept the same both ways (25 Dec, his ask: "send back ratings to
 * crosspoint since they added them"; crosspoint-sync has PUT /documents/{d}/rating and `user_rating`
 * on GET /progress since 16 Dec). For your CrossPoint books only.
 *
 * `cp.rate.<doc>` holds the rating both last agreed on. A rating changed in CrossPoint Sync since then
 * comes here (and so goes on to your trackers); one changed here goes there. The first time, a rating
 * on only one side is copied to the other, and when both have one and they differ, the one here wins.
 * A rating cleared on one side isn't cleared on the other.
 *
 * Runs every sync when a rating here is new to CrossPoint; otherwise looks at CrossPoint's every 30 minutes.
 */
internal fun SyncEngine.crossPointRatings() {
    val s0 = store.snapshot
    val account = s0.account ?: return
    fun key(doc: String) = "cp.rate.$doc"
    fun same(a: Double?, b: Double?) = a != null && b != null && kotlin.math.abs(a - b) < 0.005
    val cpBooks = s0.books.values.filter { it.origin == null && !it.held }
    val toSend = cpBooks.any { b -> b.rating != null && !same(b.rating, s0.extras[key(b.document)]?.toDoubleOrNull()) }
    val nowS = System.currentTimeMillis() / 1000
    val lookedAt = s0.extras["cp.rate.at"]?.toLongOrNull() ?: 0L
    if (!toSend && nowS - lookedAt < 30 * 60) return
    val client = CrossPointClient(account)
    val theirs = client.library().associateBy { it.document }
    store.update { it.copy(extras = it.extras + ("cp.rate.at" to nowS.toString())) }
    val came = ArrayList<String>()
    var sent = 0
    for (b in cpBooks) {
        val item = theirs[b.document] ?: continue
        val seen = store.snapshot.extras[key(b.document)]?.toDoubleOrNull()
        val there = item.userRating
        val here = b.rating
        when {
            // Changed in CrossPoint Sync (or only there the first time): taken here.
            there != null && !same(there, seen) && (seen != null || here == null) && !(here == null && FinishFlow.tookAway(store.snapshot.extras, b.document, there)) -> {
                if (!same(here, there)) {
                    store.update { s -> s.books[b.document]?.let { cur -> s.copy(books = s.books + (b.document to cur.copy(rating = there, reviewAsked = true))) } ?: s }
                    came += b.displayTitle
                }
                store.update { s -> s.copy(extras = s.extras + (key(b.document) to there.toString())) }
            }
            // Changed here (or here only, or both and different the first time): sent there.
            here != null && !same(here, seen) -> {
                val ok = same(here, there) || try {
                    client.setRating(b.document, here); sent++; true
                } catch (e: io.github.prithirajn.readync.net.AuthException) {
                    throw e
                } catch (e: io.github.prithirajn.readync.net.NetworkException) {
                    false // tried again next sync
                } catch (e: Exception) {
                    store.log(null, "${b.displayTitle}: rating not sent to CrossPoint (${e.message})", error = true)
                    true // not asked again until it changes
                }
                if (ok) store.update { s -> s.copy(extras = s.extras + (key(b.document) to here.toString())) }
            }
        }
    }
    if (came.isNotEmpty()) store.log(null, "Rating from CrossPoint: " + came.take(3).joinToString(", ") + if (came.size > 3) " and ${came.size - 3} more" else "")
    if (sent > 0) store.log(null, "$sent rating${if (sent == 1) "" else "s"} sent to CrossPoint")
}
