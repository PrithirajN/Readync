package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.data.bookLike
import android.content.Context
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.trackers.GoodreadsTracker
import io.github.prithirajn.readync.trackers.Session
import org.json.JSONArray
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("""\d{2,12}""")

/**
 * Friends' Goodreads shelves, read through your own signed-in Goodreads (so you see what Goodreads
 * shows you): gift ideas from their Want to Read, and how your reading matches theirs. The friends
 * you add are kept on this phone.
 */
object FriendShelves {
    data class Friend(val uid: String, val name: String)

    private fun prefs(c: Context) = c.getSharedPreferences("friend-shelves", Context.MODE_PRIVATE)

    fun friends(c: Context): List<Friend> = runCatching {
        val a = JSONArray(prefs(c).getString("friends", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Friend(o.getString("u"), o.getString("n")) } }
    }.getOrDefault(emptyList())

    private fun saveFriends(c: Context, list: List<Friend>) {
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("u", it.uid).put("n", it.name)) }
        prefs(c).edit().putString("friends", a.toString()).apply()
    }

    fun remove(c: Context, uid: String) = saveFriends(c, friends(c).filter { it.uid != uid })

    /** The member id in a Goodreads profile link ("goodreads.com/user/show/1234-name", or the number). */
    fun uidIn(text: String): String? = Regex("""goodreads\.com/(?:user/show|review/list)/(\d+)""").find(text)?.groupValues?.get(1)
        ?: text.trim().takeIf { RX_1.matches(it) }

    fun add(c: Context, uid: String, name: String) = saveFriends(c, friends(c).filter { it.uid != uid } + Friend(uid, name.trim().ifBlank { "Friend $uid" }))

    fun session(s: Snapshot): Session? = s.service("goodreads").takeIf { it.linked && !it.needsReauth }?.let { Session(it.credential) }

    /** Their shelf, kept a day. */
    fun shelf(c: Context, s: Snapshot, uid: String, shelf: String): List<GoodreadsTracker.ShelfBook> {
        val key = "shelf:$uid:$shelf"
        val now = System.currentTimeMillis() / 1000
        val p = prefs(c)
        if (now - p.getLong("$key:at", 0) < 86400) runCatching {
            val a = JSONArray(p.getString(key, "[]"))
            return (0 until a.length()).map { a.getJSONObject(it).let { o -> GoodreadsTracker.ShelfBook(o.getString("i"), o.getString("t"), o.optString("a").ifBlank { null }, o.optString("c").ifBlank { null }, o.optInt("s")) } }
        }
        val se = session(s) ?: return emptyList()
        val list = GoodreadsTracker.userShelf(se, uid, shelf)
        val a = JSONArray(); list.forEach { b -> a.put(JSONObject().put("i", b.id).put("t", b.title).put("a", b.author ?: "").put("c", b.cover ?: "").put("s", b.stars)) }
        p.edit().putString(key, a.toString()).putLong("$key:at", now).apply()
        return list
    }

    private fun mine(s: Snapshot, b: GoodreadsTracker.ShelfBook): Book? = s.bookLike(b.title, b.author)

    /** Gift ideas: their Want to Read, the books you haven't given them (can't know) but they don't have read. */
    fun giftIdeas(c: Context, s: Snapshot, uid: String): List<GoodreadsTracker.ShelfBook> = shelf(c, s, uid, "to-read").take(40)

    data class Match(
        val score: Int,
        val both: Int,
        val bothLoved: List<GoodreadsTracker.ShelfBook>,
        /** They rated 4–5 and you haven't read. */
        val forYou: List<GoodreadsTracker.ShelfBook>,
        /** You rated 4–5 (or finished) and they haven't read: to lend or recommend. */
        val forThem: List<Book>,
    )

    /** How your reading matches theirs: books in common, ones you both loved, and what each should read next. */
    fun match(c: Context, s: Snapshot, uid: String): Match? {
        val theirs = shelf(c, s, uid, "read").takeIf { it.isNotEmpty() } ?: return null
        val yoursRead = s.books.values.filter { it.status == ReadStatus.FINISHED }
        val pairs = theirs.mapNotNull { t -> mine(s, t)?.takeIf { it.status == ReadStatus.FINISHED }?.let { t to it } }
        val bothLoved = pairs.filter { (t, m) -> t.stars >= 4 && (m.rating ?: 0.0) >= 4.0 }.map { it.first }
        // Agreement on the books you both rated: close stars count for more.
        val rated = pairs.filter { (t, m) -> t.stars > 0 && m.rating != null }
        val agree = if (rated.isEmpty()) 0.5 else rated.map { (t, m) -> 1.0 - kotlin.math.abs(t.stars - m.rating!!) / 4.0 }.average()
        val overlap = pairs.size.toDouble() / kotlin.math.max(1, kotlin.math.min(theirs.size, yoursRead.size))
        val score = Math.round((overlap.coerceAtMost(1.0) * 0.5 + agree * 0.5) * 100).toInt()
        val forYou = theirs.filter { it.stars >= 4 && mine(s, it)?.status != ReadStatus.FINISHED }.take(12)
        val theirKeys = theirs.map { Matcher.baseTitle(it.title) }.toSet()
        val forThem = yoursRead.filter { (it.rating ?: 0.0) >= 4.0 && Matcher.baseTitle(it.title ?: "") !in theirKeys }.sortedByDescending { it.rating ?: 0.0 }.take(12)
        return Match(score, pairs.size, bothLoved.take(12), forYou, forThem)
    }
}
