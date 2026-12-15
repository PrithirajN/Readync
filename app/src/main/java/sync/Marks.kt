package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.trackers.BookOrbitTracker
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.trackers.Trackers

/**
 * Your shelves, favourites and owned books, sent on to the trackers that have them:
 * Goodreads shelves, StoryGraph tags, Pagebound shelves, Fable lists and
 * LibraryThing collections; favourites (a shelf, list or button) and "owned" where there is one.
 *
 * Off until you turn it on ([SEND]). Only what changes is sent; something is taken off a tracker
 * only when Readync put it there (what was sent is kept per tracker and book), so your own shelves
 * there are never touched.
 */
object Marks {
    const val SEND = "marks.send"
    private const val SENT = "marks.sent."
    /** At most this many changes per tracker per sync (each is a few requests). */
    private const val PER_SYNC = 20

    data class State(val favorite: Boolean, val owned: Boolean, val shelves: Set<String>) {
        fun encode() = "${if (favorite) 1 else 0}|${if (owned) 1 else 0}|" + shelves.sorted().joinToString("\u0001")
        companion object {
            val NONE = State(false, false, emptySet())
            fun decode(v: String?): State {
                if (v.isNullOrEmpty()) return NONE
                val p = v.split('|', limit = 3)
                return State(p.getOrNull(0) == "1", p.getOrNull(1) == "1", p.getOrNull(2)?.split('\u0001')?.filter { it.isNotBlank() }?.toSet().orEmpty())
            }
        }
    }

    fun wanted(b: Book, t: Tracker) = State(
        favorite = t.takesFavorites && b.favorite,
        owned = t.takesOwned && b.owned,
        shelves = if (t.takesShelves) b.shelves.map { it.trim() }.filter { it.isNotEmpty() }.toSet() else emptySet(),
    )

    fun sentKey(trackerId: String, doc: String) = "$SENT$trackerId.$doc"

    /** One step: what to do next to bring [sent] to [want], or null when they agree. */
    sealed class Change {
        data class Fav(val on: Boolean) : Change()
        data class Own(val on: Boolean) : Change()
        data class Shelf(val name: String, val on: Boolean) : Change()
    }

    fun changes(want: State, sent: State): List<Change> = buildList {
        if (want.favorite != sent.favorite) add(Change.Fav(want.favorite))
        if (want.owned != sent.owned) add(Change.Own(want.owned))
        val sentLower = sent.shelves.associateBy { it.lowercase() }
        val wantLower = want.shelves.associateBy { it.lowercase() }
        for ((k, n) in wantLower) if (k !in sentLower) add(Change.Shelf(n, true))
        for ((k, n) in sentLower) if (k !in wantLower) add(Change.Shelf(n, false))
    }

    fun apply(state: State, c: Change): State = when (c) {
        is Change.Fav -> state.copy(favorite = c.on)
        is Change.Own -> state.copy(owned = c.on)
        is Change.Shelf -> state.copy(shelves = if (c.on) state.shelves + c.name else state.shelves.filterNot { it.equals(c.name, true) }.toSet())
    }

    /** Every shelf name in your library, for picking one again. */
    fun allShelves(s: Snapshot): List<String> =
        s.books.values.flatMap { it.shelves }.groupBy { it.lowercase() }.values.map { it.first() }.sortedBy { it.lowercase() }
}

/** The sync step: each tracker that takes them gets the changes since last time. */
internal fun SyncEngine.sendMarks() {
    val snap = store.snapshot
    if (snap.extras[Marks.SEND] != "1") return
    for (t in Trackers.all) {
        if (!(t.takesShelves || t.takesFavorites || t.takesOwned)) continue
        val svc = snap.service(t.id)
        if (!svc.linked || !svc.enabled || svc.needsReauth) continue
        val session = Session(svc.credential)
        val saved = HashMap<String, String>()
        val done = ArrayList<String>()
        var budget = PER_SYNC_LIMIT
        try {
            for (b in snap.books.values.sortedByDescending { it.timestamp }) {
                if (budget <= 0) break
                if (b.held) continue
                val link = snap.link(t.id, b.document)?.takeIf { it.externalId != null } ?: continue
                val key = Marks.sentKey(t.id, b.document)
                var sent = Marks.State.decode(snap.extras[key])
                val want = Marks.wanted(b, t)
                val todo = Marks.changes(want, sent)
                if (todo.isEmpty()) continue
                for (c in todo) {
                    if (budget-- <= 0) break
                    try {
                        val changed = when (c) {
                            is Marks.Change.Fav -> t.setFavorite(session, link, c.on)
                            is Marks.Change.Own -> t.setOwned(session, link, c.on)
                            is Marks.Change.Shelf -> t.setOnShelf(session, link, c.name, c.on)
                        }
                        sent = Marks.apply(sent, c)
                        if (changed) done += "${b.displayTitle}: " + when (c) {
                            is Marks.Change.Fav -> if (c.on) "favourite" else "not a favourite"
                            is Marks.Change.Own -> if (c.on) "owned" else "not owned"
                            is Marks.Change.Shelf -> (if (c.on) "on " else "off ") + "“${c.name}”"
                        }
                    } catch (e: SkipException) {
                        // Can't be done there (no such collection, say): said once, not tried again until it changes.
                        sent = Marks.apply(sent, c)
                        store.log(t.id, "${b.displayTitle}: ${e.message}")
                    }
                }
                saved[key] = sent.encode()
            }
        } catch (e: AuthException) {
            store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
        } catch (e: BusyException) {
            store.log(t.id, "Shelves and favourites: ${t.name} is busy; the rest next time")
        } catch (e: Exception) {
            store.log(t.id, "Shelves and favourites: ${e.message}", error = true)
        }
        if (session.changed) store.updateService(t.id) { s -> s.copy(credential = session.encode()) }
        if (saved.isNotEmpty()) store.update { s -> s.copy(extras = s.extras + saved) }
        if (done.isNotEmpty()) store.log(t.id, done.take(4).joinToString("; ") + if (done.size > 4) "; and ${done.size - 4} more" else "")
    }
}

private const val PER_SYNC_LIMIT = 20

/**
 * Your BookOrbit shelves on your books here (daily): each book's shelves from BookOrbit replace the
 * ones it had from there before, so a book taken off a shelf there comes off here too. A shelf
 * called Favorites (or Favourites) marks favourites, one called Owned marks owned books.
 */
internal fun SyncEngine.pullBookOrbitShelves() {
    val t = BookOrbitTracker
    val snap = store.snapshot
    val svc = snap.service(t.id)
    if (!svc.linked || svc.needsReauth) return
    val now = System.currentTimeMillis() / 1000
    if (now - (snap.extras["bo.shelvesAt"]?.toLongOrNull() ?: 0L) < 24 * 3600) return
    val session = Session(svc.credential)
    val byBook = try { t.shelvesByBook(session) } catch (e: AuthException) {
        store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }; return
    } catch (e: Exception) { store.log(t.id, "Your BookOrbit shelves: ${e.message}", error = true); return }
    if (session.changed) store.updateService(t.id) { s -> s.copy(credential = session.encode()) }
    var changed = 0
    store.update { s ->
        val books = HashMap(s.books)
        val extras = HashMap(s.extras)
        extras["bo.shelvesAt"] = now.toString()
        for (b in s.books.values) {
            val boId = (listOf(b.document) + b.aliases).firstOrNull { it.startsWith("bookorbit:") }?.removePrefix("bookorbit:")
                ?: s.link(t.id, b.document)?.externalId ?: continue
            val names = byBook[boId].orEmpty()
            val key = "bo.shelves.${b.document}"
            val before = extras[key]?.split('\u0001')?.filter { it.isNotBlank() }?.toSet().orEmpty()
            val fav = names.any { it.equals("favorites", true) || it.equals("favourites", true) }
            val own = names.any { it.equals("owned", true) }
            val plain = names.filterNot { it.equals("favorites", true) || it.equals("favourites", true) || it.equals("owned", true) }.toSet()
            if (plain == before && (!fav || b.favorite) && (!own || b.owned)) continue
            val kept = b.shelves.filterNot { sh -> before.any { it.equals(sh, true) } }
            val next = (kept + plain).distinctBy { it.lowercase() }
            val nb = b.copy(shelves = next, favorite = b.favorite || fav, owned = b.owned || own)
            if (nb != b) { books[b.document] = nb; changed++ }
            extras[key] = plain.joinToString("\u0001")
        }
        s.copy(books = books, extras = extras)
    }
    if (changed > 0) store.log(t.id, "Your BookOrbit shelves on $changed book${if (changed == 1) "" else "s"}")
}
