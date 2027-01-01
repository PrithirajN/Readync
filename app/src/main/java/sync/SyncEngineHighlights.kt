package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.sync.SyncEngine.*
import io.github.prithirajn.readync.sync.SyncEngine.Companion.BY_HAND_JITTER_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.BY_HAND_GAP_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.API_TRACKERS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.BY_HAND_PER_RUN
import io.github.prithirajn.readync.sync.SyncEngine.Companion.CLIP_TRIES
import io.github.prithirajn.readync.sync.SyncEngine.Companion.LONG_CLIP
import io.github.prithirajn.readync.sync.SyncEngine.Companion.PAUSE_MS
import io.github.prithirajn.readync.sync.SyncEngine.Companion.edited
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Pending
import io.github.prithirajn.readync.data.ProgressAsk
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.SendEvent
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.BusyException
import io.github.prithirajn.readync.net.NetworkException
import io.github.prithirajn.readync.net.Http
import io.github.prithirajn.readync.net.ServiceException
import io.github.prithirajn.readync.net.SkipException
import io.github.prithirajn.readync.net.ReviewTextNotTaken
import io.github.prithirajn.readync.source.Change
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.source.KosyncClient
import io.github.prithirajn.readync.source.LibbyClient
import io.github.prithirajn.readync.source.OpenLibrary
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.LibraryBook
import io.github.prithirajn.readync.trackers.ReviewSupport
import io.github.prithirajn.readync.trackers.PrivacySupport
import io.github.prithirajn.readync.trackers.RemoteBook
import io.github.prithirajn.readync.trackers.SeekquelTracker
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.Tracker
import io.github.prithirajn.readync.trackers.Trackers
import java.util.concurrent.locks.ReentrantLock

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("(?i)rate.?limit|busy|too many|try again|retry|timed? ?out|HTTP 5\\d\\d")

// SyncEngine functions for this part of sync, as extensions (split out of SyncEngine.kt).

/** CrossPoint's highlights are kept here too, to show (and edit) under each book, and to send. */
internal fun SyncEngine.refreshClips() {
    store.snapshot.account?.let { a ->
        runCatching { CrossPointClient(a).clippings() }.getOrNull()
            ?.let { cp -> store.update { s -> s.copy(cpClips = HighlightPosition.place(s, cp.filter { it.id !in s.clipHidden })) } }
    }
}

/** Deletes the tracker entries of highlights you deleted, where the tracker allows it. */
internal fun SyncEngine.deleteHighlights() {
    val todo = store.snapshot.clipDeletes
    if (todo.isEmpty()) return
    for ((svcId, keys) in todo.groupBy { it.substringBefore('|') }) {
        val t = Trackers.byId(svcId)
        val svc = store.snapshot.service(svcId)
        if (t == null || !svc.linked) { store.update { s -> s.copy(clipDeletes = s.clipDeletes - keys.toSet()) }; continue }
        if (!svc.enabled || svc.needsReauth) continue
        val session = Session(svc.credential)
        for (key in keys) {
            try {
                t.deleteHighlight(session, key.substringAfter('|'))
                store.log(t.id, "Highlight deleted")
            } catch (e: NetworkException) {
                continue // tried again next sync
            } catch (e: AuthException) {
                store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
                break
            } catch (e: Exception) {
                store.log(t.id, "Highlight not deleted (${e.message}); delete it there", error = true)
            }
            store.update { s -> s.copy(clipDeletes = s.clipDeletes - key) }
        }
        if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
    }
}

internal fun SyncEngine.highlightsOn(t: Tracker, s: Snapshot): Boolean {
    val svc = s.service(t.id)
    return svc.linked && svc.enabled && !svc.needsReauth && svc.highlights &&
        t.highlights != HighlightSupport.NONE &&
        (t.highlights != HighlightSupport.PUBLIC_POST || svc.visibility == Visibility.PUBLIC || t.highlightsIgnoreVisibility)
}

/** Linked and able to take highlights, whether or not "Send highlights" is on (for one sent by hand). */
internal fun SyncEngine.canTakeHighlights(t: Tracker, s: Snapshot): Boolean {
    val svc = s.service(t.id)
    return svc.linked && svc.enabled && !svc.needsReauth && t.highlights != HighlightSupport.NONE
}

/** A book's highlights not yet sent to [t] (not counting ones to send again), as you edited them. */
internal fun SyncEngine.newHighlights(t: Tracker, document: String): List<io.github.prithirajn.readync.source.Clipping> {
    val s = store.snapshot
    if (!highlightsOn(t, s)) return emptyList()
    val since = s.service(t.id).highlightsSince
    val all = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips).filter { it.document == document && it.id !in s.clipHidden && !KoHighlightSync.isNote(it.id) }
        .map { Highlights.tidy(HighlightPosition.withPage(edited(it, s.clipEdits), s.books[it.document])) }
    val fresh = all
        .filter { val key = "${t.id}|${it.id}"; it.createdAt >= since && key !in s.sentClippings && key !in s.resend }
        // Waiting to be checked, marked not to send, or a spoiler held back from this tracker.
        .filter { !SpoilerCheck.blocked(s, it.id) && SpoilerCheck.prepare(t, s, it) != null }
    return onePerPassage(t, all, fresh)
}

/**
 * One post per passage on each tracker. The same words reaching here by another route
 * (CrossPoint's and KOReader's copies of one highlight, an echo of one sent across, Moon+…)
 * count as already sent there; a new copy that grew out of one since gone from the reader (the
 * highlight redrawn or extended) replaces that one's entry where the tracker can. Of several
 * copies arriving together, the earliest goes. Deleted highlights stay on trackers.
 */
internal fun SyncEngine.onePerPassage(
    t: Tracker,
    all: List<io.github.prithirajn.readync.source.Clipping>,
    candidates: List<io.github.prithirajn.readync.source.Clipping>,
): List<io.github.prithirajn.readync.source.Clipping> {
    if (candidates.isEmpty()) return candidates
    val s = store.snapshot
    val prefix = "${t.id}|"
    val present = all.associateBy { it.id }
    val docs = candidates.map { it.document }.toSet()
    // What this tracker already has, per book: (clip id, its words then or now).
    val have = HashMap<String, MutableList<Pair<String, String>>>()
    for (k in s.sentClippings) {
        if (!k.startsWith(prefix)) continue
        val id = k.substring(prefix.length)
        val c = present[id] ?: continue
        if (c.document in docs) have.getOrPut(c.document) { ArrayList() } += id to Highlights.words(c.text)
    }
    // Gone ones (no longer on any reader) that this tracker has: only their stored words are left
    // ("document\u0001words"), so a redrawn copy in the same book can take over their entry.
    val gone = s.sentWords.mapNotNull { (id, v) ->
        val doc = v.substringBefore('\u0001')
        if (doc in docs && id !in present && "$prefix$id" in s.sentClippings) Triple(id, doc, v.substringAfter('\u0001')) else null
    }
    val out = ArrayList<io.github.prithirajn.readync.source.Clipping>()
    val dupes = HashMap<String, String>() // new id -> the id it's a copy of (already there)
    val grown = HashMap<String, String>() // new id -> the gone id it replaces
    for (c in candidates.sortedBy { it.createdAt }) {
        val w = Highlights.words(c.text)
        if (w.isEmpty()) { out += c; continue }
        val there = have[c.document]?.firstOrNull { Highlights.samePassage(it.second, w) }
        if (there != null) { dupes[c.id] = there.first; continue }
        // Arriving together with one already picked: the earlier goes, this one waits a sync (then it's a copy).
        if (out.any { it.document == c.document && Highlights.samePassage(Highlights.words(it.text), w) }) continue
        val was = gone.firstOrNull { (id, doc, words) -> doc == c.document && id !in grown.values && Highlights.samePassage(words, w) && s.clipRemote["$prefix$id"] != null }
        if (was != null && t.updatesHighlights) grown[c.id] = was.first
        out += c
    }
    if (dupes.isNotEmpty() || grown.isNotEmpty()) store.update { st ->
        var sent = st.sentClippings
        var remote = st.clipRemote
        var hashes = st.sentHash
        var resend = st.resend
        for ((id, of) in dupes) {
            sent = sent + "$prefix$id"
            st.clipRemote["$prefix$of"]?.let { remote = remote + ("$prefix$id" to it) }
            present[id]?.let { hashes = hashes + ("$prefix$id" to Highlights.fingerprint(it)) }
        }
        // Sent as a replacement of the gone one's entry (the "send again" path reads clipRemote).
        for ((id, of) in grown) {
            st.clipRemote["$prefix$of"]?.let { remote = remote + ("$prefix$id" to it) - "$prefix$of" }
            resend = resend + "$prefix$id"
        }
        st.copy(sentClippings = sent, clipRemote = remote, sentHash = hashes, resend = resend)
    }
    if (dupes.isNotEmpty()) store.log(t.id, "${dupes.size} highlight${if (dupes.size == 1) " was" else "s were"} already there from another reader; not sent twice")
    return out.filter { it.id !in grown }
}

/**
 * Highlights whose words or note changed since they went to [t] (edited here, or on the reader
 * with the same highlight kept): sent again, replacing the entry there, where [t] can update one.
 */
internal fun SyncEngine.queueEdited(t: Tracker, all: List<io.github.prithirajn.readync.source.Clipping>) {
    if (!t.updatesHighlights) return
    val s = store.snapshot
    val changed = all.mapNotNull { c ->
        val key = "${t.id}|${c.id}"
        val was = s.sentHash[key] ?: return@mapNotNull null
        key.takeIf { was != Highlights.fingerprint(c) && key in s.sentClippings && key !in s.resend && s.clipRemote[key] != null }
    }
    if (changed.isNotEmpty()) store.update { it.copy(resend = it.resend + changed) }
}

internal fun SyncEngine.pushHighlights(onlyDocument: String? = null): Int {
    // Another phone sends (Readync on two phones): nothing goes out twice.
    if (!PostingDevice.isThis(store.snapshot)) return 0
    val s0 = store.snapshot
    // Trackers with "Send highlights" on, and ones a highlight was sent to by hand ("Post to Fable").
    val active = Trackers.all.filter { t ->
        (highlightsOn(t, s0) || (canTakeHighlights(t, s0) && s0.resend.any { it.startsWith("${t.id}|") })) &&
            // Resting after being busy: its highlights wait until that's over.
            (onlyDocument != null || !resting(t.id))
    }
    if (active.isEmpty()) return 0
    // CrossPoint's highlights and ones photographed from paper, as you edited them.
    val clips = (s0.cpClips + s0.paperClips + s0.kindleClips + s0.libbyClips + s0.hooplaClips + s0.everandClips + s0.moonClips + s0.historyClips + s0.koClips)
        // KOReader's notes on bookmarks have no passage: they stay here, not sent as quotes.
        .filter { it.id !in s0.clipHidden && (onlyDocument == null || it.document == onlyDocument) && !KoHighlightSync.isNote(it.id) }
        // Cleaned for the trackers: no invisible characters, HTML entities or stray tags.
        .map { Highlights.tidy(HighlightPosition.withPage(edited(it, s0.clipEdits), s0.books[it.document])) }
    if (clips.isEmpty()) return 0
    val sent = java.util.concurrent.atomic.AtomicInteger(0)
    // Every tracker at once; on each one the highlights still go out a few at a time, a little
    // apart, so the waits on one tracker don't hold up the others.
    inParallel(active) { t ->
        val svc = store.snapshot.service(t.id)
        val on = highlightsOn(t, store.snapshot)
        // CrossPoint's own highlights go from the server where it's linked there too (it has them; KOReader's and paper ones it doesn't).
        val cpIds = if (t.id in store.snapshot.serverLinked) store.snapshot.cpClips.map { it.id }.toSet() else emptySet()
        // Edited since sent: queued to replace the entry there.
        queueEdited(t, clips)
        // Fingerprints are taken from your words as they are here (not as made ready for this tracker, spoilers hidden…).
        val rawById = clips.associateBy { it.id }
        val snap = store.snapshot
        val fresh0 = clips.filter {
            val key = "${t.id}|${it.id}"
            it.id !in cpIds && (key in snap.resend || (on && it.createdAt >= svc.highlightsSince && key !in snap.sentClippings)) &&
                // Refused 3 times (sent again by hand still tries).
                ((snap.clipFails[key] ?: 0) < CLIP_TRIES || key in snap.resend)
        }
            // With Check highlights before sending: unchecked ones wait (one sent by hand goes anyway),
            // "don't send" ones stay here, and spoilers go as this tracker can take them (or not at all).
            .filter { "${t.id}|${it.id}" in snap.resend || !SpoilerCheck.blocked(snap, it.id) }
            .mapNotNull { SpoilerCheck.prepare(t, snap, it) }
        // Copies of a passage already there (from another reader) aren't posted again; sent-again ones go as they are.
        val (againFirst, newFirst) = fresh0.partition { "${t.id}|${it.id}" in snap.resend }
        val dedupedNew = onePerPassage(t, clips, newFirst)
        // A redrawn copy now takes over a gone one's entry: it moved to the "send again" list.
        val promoted = newFirst.filter { it !in dedupedNew && "${t.id}|${it.id}" in store.snapshot.resend }
        val fresh = againFirst + promoted + dedupedNew
        if (fresh.isEmpty()) return@inParallel
        val session = Session(svc.credential).also { it.visibility = svc.visibility }
        try {
            for ((doc, group) in fresh.groupBy { it.document }) {
                val linkNow = store.snapshot.link(t.id, doc) ?: continue
                if (linkNow.externalId == null || linkNow.source == LinkSource.NONE || !linkNow.confirmed) continue
                val book = store.snapshot.books[doc]
                val name = book?.displayTitle ?: doc
                // A finished book's place is the end (25 Dec: "back to your place (99%)" went to Goodreads
                // for a book already Finished at 99.4%, and the Finished was then held back).
                val pct = book?.shownPercent ?: 0
                val link = linkNow
                // Each highlight at its own place in the book (26%, 28%…), never past where you are, and
                // where an entry sets your progress, never behind what's there (see EntryPlace).
                // Trackers other than Hardcover and Seekquel get them a few at a time, a little apart.
                val byHand = t.id !in API_TRACKERS
                // The position the last entry went out at: where the tracker's progress is left.
                var lastAt: Int? = null
                fun at(c: io.github.prithirajn.readync.source.Clipping): Int = EntryPlace.percent(
                    c.percent?.let { Math.round(it * 100).toInt().coerceIn(0, 100) },
                    if (t.highlightEntriesSetProgress) maxOf(linkNow.lastPercent ?: 0, lastAt ?: 0) else null, pct)
                val (again, new) = group.partition { "${t.id}|${it.id}" in store.snapshot.resend }
                val sortedNew = new.sortedWith(compareBy({ it.percent ?: 0.0 }, { it.createdAt }))
                    // A few per book per sync (counting every pass of this sync); the rest go on the next one.
                    .let { if (byHand) it.take((BY_HAND_PER_RUN - (byHandSent["${t.id}|$doc"] ?: 0)).coerceAtLeast(0)) else it }
                var posted = 0
                fun pace() { if (byHand && posted++ > 0) Thread.sleep(BY_HAND_GAP_MS + (Math.random() * BY_HAND_JITTER_MS).toLong()) }
                /**
                 * One highlight posted. One the tracker refuses (too long, characters it won't take)
                 * doesn't hold up the rest: a long one is tried again cut to $LONG_CLIP characters,
                 * and after $CLIP_TRIES syncs it's left out. A busy or rate-limited tracker stops for now.
                 */
                // What the tracker already has for this book, read once (for highlights whose answer was lost).
                var thereNow: String? = null
                var thereRead = false
                fun post(c: io.github.prithirajn.readync.source.Clipping, clipPct: Int, previous: String?): kotlin.Result<String?> {
                    val key = "${t.id}|${c.id}"
                    fun transient(e: Exception) = e is AuthException || e is NetworkException ||
                        RX_1.containsMatchIn(e.message ?: "")
                    val unsureKey = "unsure.h.$key"
                    // Sent last time with the answer lost on the way back: looked for on the tracker first
                    // (your entries or posts on the book, where they can be read). Found: not sent again.
                    // Can't be read: not sent again either (twice is worse than once by hand), and said so.
                    if (previous == null && store.snapshot.extras[unsureKey] != null) {
                        if (!thereRead) {
                            thereRead = true
                            // What the tracker shows of your highlights there: its own look-up, else the
                            // highlights it brings in (Readest, Literal, Readwise…).
                            thereNow = runCatching { t.existingHighlightTexts(session, link) }.getOrNull()
                                // (none back can mean it couldn't be read: then it's left for Send again)
                                ?: if (t.bringsHighlights) runCatching { t.highlights(session, link).takeIf { it.isNotEmpty() }?.joinToString("\n") { it.text } }.getOrNull() else null
                        }
                        val there = thereNow
                        store.update { s -> s.copy(extras = s.extras - unsureKey) }
                        when {
                            there == null -> {
                                store.log(t.id, "$name: a highlight was sent last time but ${t.name}'s answer was lost, and ${t.name} couldn't be checked, so it isn't sent again in case it's there. If it's missing on ${t.name}, use Send again on it.", error = true)
                                return kotlin.Result.success(null)
                            }
                            Highlights.foundIn(there, c.text) -> {
                                store.log(t.id, "$name: a highlight had gone through last time (the answer was lost), so not sent again")
                                return kotlin.Result.success(null)
                            }
                            else -> store.log(t.id, "$name: a highlight whose answer was lost last time isn't on ${t.name}, so it's sent now")
                        }
                    }
                    val first = try {
                        return kotlin.Result.success(t.postHighlight(session, link, clipPct, c, previous))
                    } catch (e: Exception) {
                        // Gone out, answer lost: it may be there. Looked for next time before sending again.
                        if (e is NetworkException && e.maybeSent && previous == null) {
                            store.update { s -> s.copy(extras = s.extras + (unsureKey to (System.currentTimeMillis() / 1000).toString())) }
                        }
                        if (transient(e)) throw e
                        // Nothing in this book can go there (no EPUB of it): said once, and tried again once there is one.
                        if (e is SkipException && "no EPUB" in (e.message ?: "")) throw e
                        e
                    }
                    if (c.text.length > LONG_CLIP) {
                        try {
                            val id = t.postHighlight(session, link, clipPct, c.copy(text = c.text.take(LONG_CLIP).trimEnd() + "\u2026"), previous)
                            store.log(t.id, "$name: a long highlight went cut to $LONG_CLIP characters (${t.name} didn't take it whole)")
                            return kotlin.Result.success(id)
                        } catch (e: Exception) { if (transient(e)) throw e }
                    }
                    val n = (store.snapshot.clipFails[key] ?: 0) + 1
                    store.update { s -> s.copy(clipFails = s.clipFails + (key to n), resend = s.resend - key) }
                    store.log(t.id, "$name: ${t.name} didn't take a highlight (${first.message})" + if (n >= CLIP_TRIES) "; left out from now on" else "; trying again next sync", error = true)
                    return kotlin.Result.failure(first)
                }
                val positions = ArrayList<Int>()
                var went = 0
                try {
                    // Sent again with no entry there to replace (no id, not keyed by ours): first look at
                    // what the tracker already has, so a note still there isn't doubled. A tracker that
                    // can't be read back gets none of these.
                    // Also one sent by hand for the first time (a single highlight, an older or a history
                    // one): where the tracker can be read back, it's looked for there first too, in case
                    // it was added there some other way. One never sent from here goes where it can't be read.
                    val unkeyed = again.filter { c ->
                        val k = "${t.id}|${c.id}"
                        store.snapshot.clipRemote[k] == null && !t.highlightsKeyedById &&
                            (k in store.snapshot.sentClippings || t.checksHighlights)
                    }
                    val there: String? = if (unkeyed.isNotEmpty() && t.checksHighlights) runCatching { t.existingHighlightTexts(session, link) }.getOrNull() else null
                    var alreadyThere = 0
                    var unread = 0
                    val againToSend = again.filter { c ->
                        if (c !in unkeyed) return@filter true
                        val neverSent = !Highlights.reallySent(store.snapshot, "${t.id}|${c.id}")
                        val go = if (there != null) !Highlights.foundIn(there, c.text) else neverSent && !t.checksHighlights
                        if (!go) {
                            if (there == null) unread++ else alreadyThere++
                            store.update { s -> s.copy(resend = s.resend - "${t.id}|${c.id}") }
                        }
                        go
                    }
                    if (alreadyThere > 0) store.log(t.id, "$name: $alreadyThere highlight${if (alreadyThere == 1) " is" else "s are"} still on ${t.name}, so not sent again")
                    if (unread > 0) store.log(t.id, "$name: couldn't read what's on ${t.name}, so $unread highlight${if (unread == 1) " wasn't" else "s weren't"} sent again (to avoid doubles)")
                    // Sent again: replace the earlier entry where the tracker allows, else post anew.
                    // (In book order too, so each is counted from the one before.)
                    for (c in againToSend.sortedBy { it.percent ?: 1.0 }) {
                        pace()
                        val key = "${t.id}|${c.id}"
                        val previous = store.snapshot.clipRemote[key]
                        val clipPct = at(c)
                        val r = post(c, clipPct, previous)
                        if (r.isFailure) continue
                        val id = r.getOrNull()
                        // A new entry (not an edit of the old one in place) moves the progress there.
                        if (id == null || id != previous) lastAt = clipPct
                        record(key, id, rawById[c.id] ?: c)
                        val first = key !in store.snapshot.sentClippings && previous == null
                        val what = when {
                            previous != null && id == previous -> "highlight updated"
                            first -> "highlight sent"
                            else -> "highlight sent again"
                        }
                        store.log(t.id, "$name: $what")
                        recordSent(t.id, doc, SendEvent(at = System.currentTimeMillis(), other = what))
                        sent.incrementAndGet()
                    }
                    if (sortedNew.isNotEmpty()) {
                        if (t.oneEntryPerHighlight) {
                            // One entry each, in book order, with its id kept, so an edit can replace it later.
                            for (c in sortedNew) {
                                pace()
                                if (byHand) byHandSent["${t.id}|$doc"] = (byHandSent["${t.id}|$doc"] ?: 0) + 1
                                val clipPct = at(c)
                                val r = post(c, clipPct, null)
                                if (r.isFailure) continue
                                val id = r.getOrNull()
                                record("${t.id}|${c.id}", id, rawById[c.id] ?: c)
                                lastAt = clipPct
                                positions += clipPct
                                went++
                            }
                        } else {
                            try {
                                t.postHighlights(session, link, pct, sortedNew)
                            } catch (e: NetworkException) {
                                // Sent together in one post (Micro.blog, Open Library notes…): with the answer
                                // lost it may be up, and can't be looked for, so it counts as sent and is said.
                                if (!e.maybeSent) throw e
                                store.log(t.id, "$name: ${sortedNew.size} highlight${if (sortedNew.size == 1) " was" else "s were"} sent but ${t.name}'s answer was lost, so they aren't sent again in case they're there. If they're missing on ${t.name}, use Send again.", error = true)
                            }
                            store.update { s -> s.copy(sentClippings = s.sentClippings + sortedNew.map { "${t.id}|${it.id}" }) }
                            stampSent(t.id, sortedNew.map { rawById[it.id] ?: it })
                            went = sortedNew.size
                        }
                    }
                    // Entries that also set your progress (Goodreads, StoryGraph) may have gone out before
                    // where you are: your real position goes last, so the tracker ends where you are.
                    val endedAt = lastAt
                    var restoredProgress: Int? = null
                    if (t.highlightEntriesSetProgress && endedAt != null) {
                        if (endedAt != pct) {
                            t.pushProgress(session, linkNow, pct, svc.visibility)
                            restoredProgress = pct
                            store.log(t.id, "$name: $pct% again after the highlights")
                        }
                        store.snapshot.link(t.id, doc)?.let { curr -> store.putLink(curr.copy(lastPercent = pct)) }
                    }
                    // Only the ones the tracker took (one it refused was counted as sent before).
                    if (went > 0) {
                        store.log(t.id, "$name: sent $went highlight${if (went == 1) "" else "s"}")
                        // "at 26%, 28%" where each went in as its own entry at its own place,
                        // followed by ", back to X%" if your real reading progress was restored.
                        val where = if (t.highlightEntriesSetProgress && positions.isNotEmpty()) {
                            val atStr = "at " + positions.distinct().joinToString(", ") { "$it%" }
                            if (restoredProgress != null) "$atStr, then your place ($restoredProgress%)" else atStr
                        } else null
                        recordSent(t.id, doc, SendEvent(at = System.currentTimeMillis(), highlights = went, other = where))
                        sent.addAndGet(went)
                    }
                } catch (e: AuthException) {
                    throw e
                } catch (e: NetworkException) {
                    throw e
                } catch (e: SkipException) {
                    val said = "hl.skip.${t.id}.$doc"
                    if (store.snapshot.extras[said] != e.message) {
                        store.log(t.id, "$name: highlights not sent (${e.message})")
                        store.update { s -> s.copy(extras = s.extras + (said to (e.message ?: ""))) }
                    }
                } catch (e: Exception) {
                    store.log(t.id, "$name: highlights not sent (${e.message})", error = true)
                }
                Thread.sleep(PAUSE_MS)
            }
        } catch (e: AuthException) {
            store.updateService(t.id) { it.copy(needsReauth = true, lastError = e.message) }
            store.log(t.id, e.message ?: "Sign in again", error = true)
        } catch (e: NetworkException) {
            netFail(t.id, "Couldn't reach ${t.name} for highlights; will retry", e)
        } finally {
            if (session.changed) {
                val credential = session.encode()
                store.updateService(t.id) { it.copy(credential = credential) }
            }
        }
    }
    return sent.get()
}
