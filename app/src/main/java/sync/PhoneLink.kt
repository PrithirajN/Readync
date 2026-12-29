package io.github.prithirajn.readync.sync

import android.content.Context
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.source.CrossPointClient
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Phones talking through your crosspoint-sync account. Each phone keeps its own copy of your data,
 * so on their own two phones can't tell what the other did. Here they share one hidden "book"
 * ([DOC]) and leave each other notes as its bookmarks:
 *
 * - "sender": which phone sends (its id, name and when it last said so). A phone that finds
 *   another phone named there, heard from within a day, holds back (see [PostingDevice]).
 * - "p:<hash>": something that went out (a post, a story), by its key, so no phone sends it again.
 *
 * Bookmarks are the channel because crosspoint-sync passes nothing of them on to linked services
 * (progress and highlights it does), and a book with only bookmarks isn't in your library there.
 * No secrets ever go through here. Without a crosspoint-sync account none of this runs.
 * Blocking; network.
 */
object PhoneLink {
    const val DOC = "readync-phone-link-v1"
    private const val SENDER = "sender"
    private const val CURSOR = "link.cursor"
    private const val SENT = "link.sent"
    private const val OTHER = "link.sender"
    private const val CHECKED = "link.checked"
    /** A sending phone not heard from in this long has gone quiet; another may take over. */
    const val FRESH_S = 26 * 3600L

    /** The phone named as sending, as last heard: id, name, when (server seconds). */
    data class Sender(val id: String, val name: String, val at: Long)

    fun sender(s: Snapshot): Sender? = s.extras[OTHER]?.split('\t')?.takeIf { it.size == 3 }?.let { Sender(it[0], it[1], it[2].toLongOrNull() ?: 0L) }

    /** Another phone is sending (named on the link, heard from lately). */
    fun otherSends(context: Context, s: Snapshot, now: Long = System.currentTimeMillis() / 1000): Sender? =
        sender(s)?.takeIf { it.id != PostingDevice.id(context) && now - it.at < FRESH_S }

    /** Whether [key] went out from any phone (as of the last check). */
    fun wasSent(s: Snapshot, key: String): Boolean = hash(key) in sentSet(s)

    private fun sentSet(s: Snapshot): Set<String> = s.extras[SENT]?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
    private fun hash(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)

    /**
     * Reads what's new on the link, and when this phone is the one that sends, says so there (once
     * every few hours). At most once in [minGapS]. Quietly does nothing without an account or a network.
     */
    fun refresh(context: Context, store: Store, minGapS: Long = 600) {
        val s0 = store.snapshot
        val account = s0.account ?: return
        val now = System.currentTimeMillis() / 1000
        if (now - (s0.extras[CHECKED]?.toLongOrNull() ?: 0L) < minGapS) return
        runCatching {
            val cp = CrossPointClient(account)
            read(cp, store)
            store.update { it.copy(extras = it.extras + (CHECKED to now.toString())) }
            // This phone sends by its own data, and no other phone is named (or that one has gone quiet): say so.
            val s = store.snapshot
            if (s.extras["post.device"] == PostingDevice.id(context) && otherSends(context, s, now) == null) {
                val mine = sender(s)
                if (mine == null || mine.id != PostingDevice.id(context) || now - mine.at > 6 * 3600L) {
                    announce(context, cp)
                    read(cp, store)
                }
            }
        }
    }

    /** This phone takes over sending (Services › Send from this phone): said on the link at once. */
    fun claim(context: Context, store: Store) {
        val account = store.snapshot.account ?: return
        runCatching { val cp = CrossPointClient(account); announce(context, cp); read(cp, store) }
    }

    /** [keys] went out from this phone: noted on the link, so other phones don't send them too. */
    fun markSent(store: Store, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val hashes = keys.map { hash(it) }
        store.update { s -> s.copy(extras = s.extras + (SENT to (sentSet(s) + hashes).toList().takeLast(3000).joinToString("\n"))) }
        val account = store.snapshot.account ?: return
        runCatching {
            CrossPointClient(account).putBookmarks(DOC, keys.map { k ->
                JSONObject().put("id", "p:" + hash(k)).put("xpath", k.take(512)).put("percentage", 0.0).put("summary", "sent")
            })
        }
    }

    private fun announce(context: Context, cp: CrossPointClient) {
        val name = PostingDevice.thisName()
        cp.putBookmarks(DOC, listOf(JSONObject().put("id", SENDER).put("xpath", PostingDevice.id(context)).put("percentage", 0.0)
            .put("summary", "Readync on this phone sends").put("name", name.take(60))))
    }

    private fun read(cp: CrossPointClient, store: Store) {
        val from = store.snapshot.extras[CURSOR]?.toLongOrNull() ?: 0L
        // A second back, so a note written in the same second as the last read isn't missed.
        val (marks, until) = cp.bookmarksSince(DOC, (from - 1).coerceAtLeast(0))
        store.update { s ->
            var x = s.extras + (CURSOR to until.toString())
            val sent = marks.filter { it.id.startsWith("p:") && !it.deleted }.map { it.id.removePrefix("p:") }
            if (sent.isNotEmpty()) x = x + (SENT to (sentSet(s) + sent).toList().takeLast(3000).joinToString("\n"))
            marks.firstOrNull { it.id == SENDER && !it.deleted && !it.xpath.isNullOrBlank() }?.let { m ->
                x = x + (OTHER to listOf(m.xpath.orEmpty(), (m.name ?: "your other phone").replace('\t', ' '), m.updatedAt.toString()).joinToString("\t"))
            }
            s.copy(extras = x)
        }
    }
}
