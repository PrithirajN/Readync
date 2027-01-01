package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.bookmarkPage
import io.github.prithirajn.readync.sync.copyBooksFromKoSsh
import io.github.prithirajn.readync.sync.highlightFromBookmark
import io.github.prithirajn.readync.sync.pullCpBookmarks
import io.github.prithirajn.readync.sync.pullKoHighlights
import io.github.prithirajn.readync.sync.pullMoon

import io.github.prithirajn.readync.ui.AppViewModel.*
import io.github.prithirajn.readync.data.bookLike
import io.github.prithirajn.readync.data.finishDay
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.data.Account
import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Visibility
import io.github.prithirajn.readync.source.LibbyClient
import io.github.prithirajn.readync.source.CrossPointClient
import io.github.prithirajn.readync.source.KosyncClient
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.data.SyncSettings
import io.github.prithirajn.readync.source.Clipping
import io.github.prithirajn.readync.source.OpenLibrary
import io.github.prithirajn.readync.sync.Backup
import io.github.prithirajn.readync.sync.FinishFlow
import io.github.prithirajn.readync.sync.Isbn
import io.github.prithirajn.readync.trackers.RemoteState
import io.github.prithirajn.readync.trackers.Trackers
import io.github.prithirajn.readync.sync.BookEditor
import io.github.prithirajn.readync.sync.ManualBooks
import io.github.prithirajn.readync.sync.PageReader
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.trackers.HardcoverTracker
import io.github.prithirajn.readync.trackers.SeekquelTracker
import io.github.prithirajn.readync.sync.Health
import io.github.prithirajn.readync.sync.Highlights
import io.github.prithirajn.readync.sync.Matcher
import io.github.prithirajn.readync.source.BookDates
import io.github.prithirajn.readync.source.CoverCandidate
import io.github.prithirajn.readync.sync.SyncEngine
import io.github.prithirajn.readync.sync.Shelves
import io.github.prithirajn.readync.sync.SyncWorker
import io.github.prithirajn.readync.trackers.DeviceLink
import io.github.prithirajn.readync.trackers.DevicePoll
import io.github.prithirajn.readync.trackers.HighlightSupport
import io.github.prithirajn.readync.trackers.RemoteBook
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.SignInResult
import io.github.prithirajn.readync.trackers.Tracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("[^\\p{L}\\p{Nd}]+")

// AppViewModel functions for this part of the app, as extensions (split out of AppViewModel.kt).

// ---- finish flow ----

internal fun AppViewModel.saveReview(document: String, rating: Double?, review: String?, oneLiner: String? = null, done: (String?) -> Unit) =
    edit(if (rating != null) "Saved; goes to your trackers on the next sync" else if (review.isNullOrBlank() && oneLiner.isNullOrBlank()) "Removed" else "Review saved", done, syncAfter = true) {
        FinishFlow.save(store, document, rating, review, oneLiner)
    }

internal fun AppViewModel.dismissFinish(document: String) {
    viewModelScope.launch { io { FinishFlow.dismiss(store, document) } }
}

// ---- highlights from paper ----

/** The photo's lines of text, top to bottom, to pick the highlighted passage from. */
internal fun AppViewModel.readPassage(uri: android.net.Uri, photo: java.io.File, done: (List<String>?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val lines = withContext(Dispatchers.IO) { PageScanner.read(getApplication(), uri) }
            done(lines.sortedWith(compareBy({ it.top }, { it.left })).map { it.text.trim() }.filter { it.isNotEmpty() }, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't read the photo")
        } finally {
            runCatching { photo.delete() }
        }
    }
}

internal fun AppViewModel.addPaperHighlight(document: String, text: String, note: String?, done: (String?) -> Unit) = addPaperHighlight(document, text, note, null, done)

/**
 * Pen marks on a photographed page, read by the on-device model (one that can see): the passage
 * underlined, bracketed or circled (kept only when it's really in [pageText]), and any note
 * handwritten in the margin. Both null when it can't see or finds nothing.
 */
internal fun AppViewModel.aiPenMarks(imagePath: String, pageText: String, done: (String?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io {
            runCatching {
                val m = io.github.prithirajn.readync.ai.Ai.model() ?: return@runCatching null
                m.look(imagePath, "This is a photo of a book page someone marked with a pen or pencil. 1) Copy exactly the printed text they underlined, bracketed, circled or marked with a line in the margin (null if nothing is marked). 2) Copy any words they handwrote on the page (null if none). Answer with JSON only: {\"marked\":\"…\",\"note\":\"…\"}")
            }.getOrNull()
        }
        val o = r?.let { t -> runCatching { org.json.JSONObject(t.substring(t.indexOf('{'), t.lastIndexOf('}') + 1)) }.getOrNull() }
        fun str(k: String) = o?.takeIf { !it.isNull(k) }?.optString(k)?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        // The marked passage, as it is on the page: kept only when its words are there.
        val page = pageText.lowercase().filter { it.isLetterOrDigit() || it == ' ' }
        val marked = str("marked")?.takeIf { mk ->
            val ws = mk.lowercase().split(RX_1).filter { it.length >= 3 }
            ws.size >= 3 && ws.count { it in page } * 10 >= ws.size * 8
        }
        done(marked, str("note"))
    }
}

/** Keeps the text of a highlight's page (read off a photo), for book photos of it. */
internal fun AppViewModel.setClipPage(id: String, page: String?) {
    viewModelScope.launch {
        io { store.update { s -> s.copy(clipPages = if (page.isNullOrBlank()) s.clipPages - id else s.clipPages + (id to page.take(20_000))) } }
    }
}

internal fun AppViewModel.addPaperHighlight(document: String, text: String, note: String?, pageText: String?, done: (String?) -> Unit) {
    val t = text.trim()
    if (t.isEmpty()) { done("Pick or type the passage"); return }
    val takers = Trackers.all.filter { val s = store.snapshot.service(it.id); s.linked && s.highlights }
    edit(
        if (takers.isEmpty()) "Highlight saved" else "Highlight saved; it goes to ${takers.joinToString(", ") { it.name }}",
        done, syncAfter = true,
    ) {
        val clip = Clipping(
            "paper-" + java.util.UUID.randomUUID().toString().replace("-", "").take(16),
            document, t, note?.trim()?.ifEmpty { null }, null, System.currentTimeMillis() / 1000,
            // The page you're on now is where the passage is.
            percent = store.snapshot.books[document]?.percentage,
        )
        store.update { s -> s.copy(paperClips = s.paperClips + clip, clipPages = if (pageText.isNullOrBlank()) s.clipPages else s.clipPages + (clip.id to pageText.take(20_000))) }
    }
}

internal fun AppViewModel.removePaperHighlight(id: String) {
    viewModelScope.launch {
        val before = store.snapshot
        val doc = before.paperClips.firstOrNull { it.id == id }?.document ?: return@launch
        io { store.update { s -> s.copy(paperClips = s.paperClips.filter { it.id != id }) } }
        notifyUndo("Highlight removed", before, doc)
    }
}

// ---- highlights and notes under each book (see sync/Highlights) ----

/** CrossPoint's highlights, fetched when a book opens if a sync hasn't brought them yet. */
internal fun AppViewModel.loadHighlights() {
    val a = store.snapshot.account ?: return
    if (store.snapshot.cpClips.isNotEmpty()) return
    viewModelScope.launch {
        runCatching { io { CrossPointClient(a).clippings() } }.getOrNull()
            ?.let { cp -> io { store.update { it.copy(cpClips = cp) } } }
    }
}

/** Trackers this highlight went to that still take highlights: where a resend goes. */
internal fun AppViewModel.resendTargets(clipId: String): List<Tracker> = Trackers.all.filter { t ->
    val svc = store.snapshot.service(t.id)
    // A highlight posted by hand (Fable) is still updated there when you edit it.
    svc.linked && svc.enabled && (svc.highlights || store.snapshot.clipRemote["${t.id}|$clipId"] != null) &&
        Highlights.reallySent(store.snapshot, "${t.id}|$clipId")
}

/**
 * Trackers this highlight won't go to by itself, though they take highlights and the book is
 * matched there: one from a tracker's history, or made before Send highlights was turned on for
 * that tracker (only newer ones go on their own). Never really sent there and not queued.
 */
internal fun AppViewModel.firstSendTargets(clipId: String): List<Tracker> {
    val s = store.snapshot
    val clip = Highlights.all(s).firstOrNull { it.clip.id == clipId }?.clip ?: return emptyList()
    if (io.github.prithirajn.readync.sync.KoHighlightSync.isNote(clipId)) return emptyList()
    val book = s.books[clip.document]
    if (book?.held == true) return emptyList()
    val origin = book?.origin?.removePrefix("history:")
    return Trackers.all.filter { t ->
        val k = "${t.id}|$clipId"
        val svc = s.service(t.id)
        t.id != origin && svc.linked && svc.enabled && svc.highlights && s.link(t.id, clip.document)?.confirmed == true &&
            !Highlights.reallySent(s, k) && k !in s.resend &&
            (clipId.startsWith("hist-") || k in s.sentClippings || clip.createdAt < svc.highlightsSince)
    }
}

/**
 * Trackers one highlight of a held book (from a tracker's history) can be sent to by hand: any
 * that takes highlights, not the book's own, public-post ones with updates set to Everyone. The
 * book itself isn't sent.
 */
internal fun AppViewModel.heldSendTargets(clipId: String): List<Tracker> {
    val s = store.snapshot
    val clip = Highlights.all(s).firstOrNull { it.clip.id == clipId }?.clip ?: return emptyList()
    val book = s.books[clip.document] ?: return emptyList()
    if (!book.held || io.github.prithirajn.readync.sync.KoHighlightSync.isNote(clipId)) return emptyList()
    val origin = book.origin?.removePrefix("history:")
    return Trackers.all.filter { t ->
        val svc = s.service(t.id)
        val k = "${t.id}|$clipId"
        t.id != origin && t.highlights != io.github.prithirajn.readync.trackers.HighlightSupport.NONE && svc.linked && svc.enabled && !svc.needsReauth &&
            (t.highlights != io.github.prithirajn.readync.trackers.HighlightSupport.PUBLIC_POST || svc.visibility == Visibility.PUBLIC || t.highlightsIgnoreVisibility) &&
            !Highlights.reallySent(s, k) && k !in s.resend
    }
}

/** The book's match on [tracker] for sending one highlight: [done] gets it (title, author, confirmed) or why not. */
internal fun AppViewModel.findMatchFor(tracker: Tracker, document: String, done: (io.github.prithirajn.readync.data.Link?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io { runCatching { SyncEngine(store).matchOnly(tracker, document) } }
        done(r.getOrNull(), r.exceptionOrNull()?.message ?: if (r.getOrNull() == null) "Couldn't find the book on ${tracker.name}" else null)
    }
}

/** This highlight sent to [tracker] alone, its match there confirmed; the held book itself isn't sent. */
internal fun AppViewModel.sendHeldHighlight(tracker: Tracker, clipId: String, done: (String?) -> Unit) {
    val doc = Highlights.all(store.snapshot).firstOrNull { it.clip.id == clipId }?.clip?.document ?: return done("Not found")
    val k = "${tracker.id}|$clipId"
    edit("Sending it to ${tracker.name}", done, syncAfter = true) {
        store.snapshot.link(tracker.id, doc)?.let { if (!it.confirmed) store.putLink(it.copy(confirmed = true)) }
        store.update { s -> s.copy(sentClippings = s.sentClippings - k, resend = s.resend + k, clipFails = s.clipFails - k) }
    }
}

/**
 * What to fill in as the price paid for a book being added: from the price tracker when that
 * edition is already watched, else a quick look at the shops ([BookPrices.quote]).
 */
internal fun AppViewModel.priceQuote(title: String, author: String?, isbn: String?, format: String?, done: (io.github.prithirajn.readync.source.BookPrices.Quote?) -> Unit) {
    viewModelScope.launch {
        val s = store.snapshot
        val tracked = isbn?.let { i -> s.priceWatch.values.firstOrNull { w -> s.books[w.document]?.isbn == i || w.isbn == i } }
        val latest = tracked?.history?.filter { it.price != null && it.inStock }?.groupBy { it.store }?.values?.mapNotNull { it.maxByOrNull { p -> p.at } }
        if (!latest.isNullOrEmpty()) {
            val mrp = latest.mapNotNull { it.mrp }.maxOrNull()
            val low = latest.minByOrNull { it.price!! }!!
            return@launch done(io.github.prithirajn.readync.source.BookPrices.Quote(mrp, null, low.price, io.github.prithirajn.readync.source.BookPrices.shop(low.store)?.name))
        }
        done(io { runCatching { io.github.prithirajn.readync.source.BookPrices.quote(title, author, isbn, format) }.getOrNull() })
    }
}

/** Why a never-sent highlight hasn't gone: waiting for your check, older than Send highlights, or held with its book. */
internal fun AppViewModel.whyNotSent(clipId: String): String {
    val s = store.snapshot
    val clip = Highlights.all(s).firstOrNull { it.clip.id == clipId }?.clip ?: return ""
    if (s.books[clip.document]?.held == true) return "Not sent yet. It goes with the book when you tap Send to my trackers on its page."
    if (clipId in io.github.prithirajn.readync.sync.SpoilerCheck.waiting(s)) return "Not sent yet: Check highlights before sending is on, so it waits until you mark it Fine to send (or Spoiler)."
    val first = firstSendTargets(clipId)
    if (first.isNotEmpty()) {
        val names = first.joinToString(", ") { it.name }
        return if (clipId.startsWith("hist-")) "Not sent yet: it came from a tracker's history, so it doesn't go by itself to $names."
        else "Not sent yet: it was made before you turned on Send highlights for $names, and only newer ones go by themselves."
    }
    val on = Trackers.all.filter { s.service(it.id).let { v -> v.linked && v.enabled && v.highlights } }
    if (on.isEmpty()) return "Not sent yet: no tracker has Send highlights on (Sync › Trackers)."
    if (on.none { s.link(it.id, clip.document)?.confirmed == true }) return "Not sent yet: the book isn't matched on ${on.joinToString(", ") { it.name }} yet."
    return "Not sent yet. It goes out as you leave it, on the next sync, to trackers with Send highlights on."
}

/** Highlights made before Send highlights was turned on for [tracker] and never sent there, on matched books. */
internal fun AppViewModel.earlierUnsent(tracker: Tracker): List<String> {
    val s = store.snapshot
    val svc = s.service(tracker.id)
    if (!svc.linked || !svc.highlights) return emptyList()
    return Highlights.all(s).map { it.clip }.filter { c ->
        val k = "${tracker.id}|${c.id}"
        !io.github.prithirajn.readync.sync.KoHighlightSync.isNote(c.id) && c.createdAt < svc.highlightsSince &&
            s.books[c.document]?.let { it.held != true && it.origin?.removePrefix("history:") != tracker.id } == true &&
            s.link(tracker.id, c.document)?.confirmed == true && !Highlights.reallySent(s, k) && k !in s.resend && k !in s.sentClippings
    }.map { "${tracker.id}|${it.id}" }
}

/** Sends [earlierUnsent] to [tracker], each at its own place in its book. */
internal fun AppViewModel.sendEarlier(tracker: Tracker) {
    val keys = earlierUnsent(tracker)
    if (keys.isEmpty()) return
    edit("Sending ${keys.size} earlier highlight${if (keys.size == 1) "" else "s"} to ${tracker.name}", {}, syncAfter = true) {
        store.update { s -> s.copy(resend = s.resend + keys, clipFails = s.clipFails - keys.toSet()) }
    }
}

/** A highlight that was never sent (one from a tracker's history): sent now to [firstSendTargets]. */
internal fun AppViewModel.sendFirstTime(clipId: String, only: Tracker? = null, done: (String?) -> Unit) {
    val doc = Highlights.all(store.snapshot).firstOrNull { it.clip.id == clipId }?.clip?.document ?: return done("Not found")
    if (only != null) {
        // Just this one highlight, to just this tracker.
        val k = "${only.id}|$clipId"
        return edit("Sending it to ${only.name}", done, syncAfter = true) {
            store.update { s -> s.copy(sentClippings = s.sentClippings - k, resend = s.resend + k, clipFails = s.clipFails - k) }
        }
    }
    edit("Sending it to your trackers", done, syncAfter = true) { Highlights.queueNeverSent(store, doc, clipId) }
}

/** Saves your text and note; with [resend], sends it again, replacing the earlier entry where it can. */
internal fun AppViewModel.editHighlight(clipId: String, text: String, note: String?, resend: Boolean, done: (String?) -> Unit) {
    val targets = if (resend) resendTargets(clipId).map { it.id } else emptyList()
    edit(
        if (targets.isEmpty()) "Highlight saved" else "Saved; sending to ${targets.size} tracker${if (targets.size == 1) "" else "s"}",
        done, syncAfter = targets.isNotEmpty(),
    ) {
        noteToCrossPoint(clipId, note)
        Highlights.edit(store, clipId, text, note)
        if (targets.isNotEmpty()) Highlights.resend(store, clipId, targets)
    }
}

/** A changed note on a CrossPoint highlight is changed (or deleted) on crosspoint-sync too. */
internal fun AppViewModel.noteToCrossPoint(clipId: String, note: String?) {
    val clip = store.snapshot.cpClips.firstOrNull { it.id == clipId } ?: return
    val n = note?.trim()?.ifEmpty { null }
    if (n == clip.note) return
    val a = store.snapshot.account ?: throw IllegalStateException("Sign in to crosspoint-sync first")
    CrossPointClient(a).setClippingNote(clip.document, clip.id, n)
    Highlights.originalNote(store, clipId, n)
}

/**
 * Deletes a highlight's note: on crosspoint-sync too for a CrossPoint highlight, and it's sent
 * again (without the note) to trackers that replace the earlier entry.
 */
internal fun AppViewModel.deleteNote(clipId: String, done: (String?) -> Unit) {
    val inPlace = Highlights.deletable(store.snapshot, clipId).toSet() +
        Trackers.all.filter { it.updatesHighlights && store.snapshot.clipRemote["${it.id}|$clipId"] != null }.map { it.id }
    edit("Note deleted", done, syncAfter = inPlace.isNotEmpty()) {
        val s = store.snapshot
        val shown = Highlights.forBook(s, (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips).firstOrNull { it.id == clipId }?.document ?: "")
            .firstOrNull { it.clip.id == clipId }?.clip ?: throw IllegalStateException("That highlight is gone")
        noteToCrossPoint(clipId, null)
        Highlights.edit(store, clipId, shown.text, null)
        val targets = resendTargets(clipId).map { it.id }.filter { it in inPlace }
        if (targets.isNotEmpty()) Highlights.resend(store, clipId, targets)
    }
}

/**
 * Deletes a highlight here; [onCrossPoint] also deletes it on crosspoint-sync (and so on the
 * reader), and [fromTrackers] its entries on trackers that allow it, on the next sync.
 */
internal fun AppViewModel.deleteHighlight(clipId: String, onCrossPoint: Boolean, fromTrackers: Boolean, done: (String?) -> Unit) {
    val s = store.snapshot
    val clip = s.cpClips.firstOrNull { it.id == clipId }
    val trackers = if (fromTrackers) Highlights.deletable(s, clipId).size else 0
    edit(
        "Highlight deleted" + listOfNotNull(
            if (onCrossPoint && clip != null) "on CrossPoint" else null,
            if (trackers > 0) "on $trackers tracker${if (trackers == 1) "" else "s"} next sync" else null,
        ).joinToString(" and ").let { if (it.isEmpty()) "" else " (also $it)" },
        done, syncAfter = trackers > 0,
    ) {
        if (onCrossPoint && clip != null) {
            val a = store.snapshot.account ?: throw IllegalStateException("Sign in to crosspoint-sync first")
            CrossPointClient(a).deleteClipping(clip.document, clip.id)
        }
        Highlights.delete(store, clipId, fromTrackers)
    }
}

/**
 * Trackers this highlight can be posted to by hand: linked, taking highlights as posts others
 * see (Fable), with "Send highlights" off and this highlight not sent there yet.
 */
/**
 * Trackers with Send highlights off that this one highlight can still be posted to by hand:
 * any that takes highlights (Pagebound, Fable, Hardcover…), the book matched there, and for
 * ones that only post publicly, your updates there set to Everyone.
 */
internal fun AppViewModel.postTargets(clipId: String): List<Tracker> {
    val s = store.snapshot
    val doc = Highlights.all(s).firstOrNull { it.clip.id == clipId }?.clip?.document
    if (io.github.prithirajn.readync.sync.KoHighlightSync.isNote(clipId)) return emptyList()
    return Trackers.all.filter { t ->
        val svc = s.service(t.id)
        val k = "${t.id}|$clipId"
        t.highlights != io.github.prithirajn.readync.trackers.HighlightSupport.NONE && svc.linked && svc.enabled && !svc.needsReauth && !svc.highlights &&
            (t.highlights != io.github.prithirajn.readync.trackers.HighlightSupport.PUBLIC_POST || svc.visibility == Visibility.PUBLIC || t.highlightsIgnoreVisibility) &&
            (doc == null || s.link(t.id, doc)?.let { it.confirmed && it.externalId != null } == true) &&
            s.books[doc]?.origin?.removePrefix("history:") != t.id &&
            !Highlights.reallySent(s, k) && k !in s.resend
    }
}

/**
 * This book's highlights that went to [tracker] and can safely go again: ones it keeps under
 * Readync's id, ones whose entry Readync can rewrite in place, and, where the tracker can be
 * read back (StoryGraph, Hardcover), the rest, checked against what's there before sending.
 * Trackers that can't do any of these (Goodreads, Micro.blog) get none, so nothing doubles.
 */
internal fun AppViewModel.safeToResend(tracker: Tracker, document: String): List<String> {
    val s = store.snapshot
    val ids = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips)
        .filter { it.document == document }.map { it.id }.toSet()
    return ids.map { "${tracker.id}|$it" }.filter { k ->
        Highlights.reallySent(s, k) && (tracker.highlightsKeyedById || tracker.checksHighlights || (tracker.updatesHighlights && s.clipRemote[k] != null))
    }
}

/** How many of this book's highlights could go to [tracker] again (see [safeToResend]). */
internal fun AppViewModel.sentHighlightCount(tracker: Tracker, document: String): Int = safeToResend(tracker, document).size

/**
 * This book's highlights go to [tracker] again (for when they were removed there, say by redoing
 * the read on StoryGraph): replaced in place where the tracker allows, else only the ones it
 * doesn't have any more. Each keeps its place in the book and, on StoryGraph, its day.
 */
internal fun AppViewModel.resendBookHighlights(tracker: Tracker, document: String, done: (String?) -> Unit) =
    edit("Checking ${tracker.name} and sending what's missing", done, syncAfter = true) {
        val keys = safeToResend(tracker, document)
        store.update { s -> s.copy(resend = s.resend + keys, clipFails = s.clipFails - keys.toSet()) }
    }

/** Posts one highlight to [tracker] now (it goes out with this sync). */
internal fun AppViewModel.postHighlight(tracker: Tracker, clipId: String, done: (String?) -> Unit) {
    val k = "${tracker.id}|$clipId"
    // A history highlight marked "sent" only so it wouldn't go by itself is let go of that mark first.
    edit("Posting to ${tracker.name}", done, syncAfter = true) {
        store.update { s -> s.copy(sentClippings = if (Highlights.reallySent(s, k)) s.sentClippings else s.sentClippings - k) }
        Highlights.resend(store, clipId, listOf(tracker.id))
    }
}

/**
 * Trackers a book's highlights could still go to, with how many each hasn't had: linked and
 * able to take highlights, the book matched there, and (for public posts) your updates public.
 * Notes kept on bookmarks don't count.
 */
internal fun AppViewModel.unsentHighlights(document: String): List<Pair<Tracker, Int>> {
    val s = store.snapshot
    val clips = Highlights.forBook(s, document).map { it.clip }.filter { !io.github.prithirajn.readync.sync.KoHighlightSync.isNote(it.id) }
    if (clips.isEmpty()) return emptyList()
    return Trackers.all.mapNotNull { t ->
        val svc = s.service(t.id)
        if (!svc.linked || !svc.enabled || svc.needsReauth || t.highlights == io.github.prithirajn.readync.trackers.HighlightSupport.NONE) return@mapNotNull null
        if (t.highlights == io.github.prithirajn.readync.trackers.HighlightSupport.PUBLIC_POST && svc.visibility != Visibility.PUBLIC && !t.highlightsIgnoreVisibility) return@mapNotNull null
        val link = s.link(t.id, document) ?: return@mapNotNull null
        if (link.externalId == null || link.source == io.github.prithirajn.readync.data.LinkSource.NONE || !link.confirmed) return@mapNotNull null
        val n = clips.count { "${t.id}|${it.id}" !in s.sentClippings && "${t.id}|${it.id}" !in s.resend }
        if (n == 0) null else t to n
    }
}

/** Sends a book's highlights [trackers] haven't had yet (older ones included), each at its own place in the book. */
internal fun AppViewModel.sendBookHighlights(document: String, trackers: Collection<String>) {
    val s = store.snapshot
    val clips = Highlights.forBook(s, document).map { it.clip.id }.filter { !io.github.prithirajn.readync.sync.KoHighlightSync.isNote(it) }
    val keys = trackers.flatMap { t -> clips.map { "$t|$it" } }.filter { it !in s.sentClippings && it !in s.resend }
    if (keys.isEmpty()) return
    edit("Sending ${keys.size} highlight${if (keys.size == 1) "" else "s"}", {}, syncAfter = true) { store.update { it.copy(resend = it.resend + keys) } }
}

internal fun AppViewModel.resendHighlight(clipId: String) {
    val targets = resendTargets(clipId).map { it.id }
    if (targets.isEmpty()) return
    edit("Sending again", {}, syncAfter = true) { Highlights.resend(store, clipId, targets) }
}

internal fun AppViewModel.revertHighlight(clipId: String, done: (String?) -> Unit) =
    edit("Back to CrossPoint's text", done) { Highlights.revert(store, clipId) }

// ---- KOReader highlights, from HighlightSync / AnnotationSync files on WebDAV (Koofr…) ----

internal fun AppViewModel.addKoHighlights(server: String, email: String, appPassword: String, folder: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        var found = 0
        val error = try {
            io {
                val address = server.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }.trimEnd('/')
                val account = io.github.prithirajn.readync.data.Account(address, email.trim(), appPassword.trim())
                val client = io.github.prithirajn.readync.source.KoHighlightsClient(account)
                if (!client.verify()) throw IllegalStateException("The server rejected that email and app password. Check them (an app password, not your main one) and try again.")
                val hint = folder.trim().takeIf { it.isNotEmpty() }?.let { if (it.startsWith("/")) it else "/$it" }
                val folders = runCatching { client.findFolders(listOfNotNull(hint)) }.getOrDefault(emptyList())
                found = folders.size
                store.update {
                    it.copy(
                        koHl = account, koHlFolders = folders.ifEmpty { listOfNotNull(hint) }, koHlOkAt = System.currentTimeMillis(),
                        koHlError = if (folders.isEmpty()) Health.KOHL_NO_FILES else null, koHlMods = emptyMap(), koHlUnmatched = emptyList(),
                    )
                }
            }
            null
        } catch (e: Exception) {
            when (e) {
                is io.github.prithirajn.readync.net.NetworkException -> "Couldn't reach that address. Check it, and that you're online."
                else -> e.message ?: "Couldn't connect"
            }
        }
        done(error)
        if (error == null) {
            if (found > 0) notify("KOReader highlights connected", "Reading them now.")
            else notify("Connected", "No KOReader highlight files there yet. Check the plugin syncs to this storage, or type its folder.")
            syncNow(quiet = true)
        }
    }
}

/** Forgets the connection; the highlights already brought in stay unless [dropHighlights]. */
internal fun AppViewModel.removeKoHighlights(dropHighlights: Boolean = false) {
    viewModelScope.launch {
        io {
            store.update {
                it.copy(koHl = null, koHlFolders = emptyList(), koHlOkAt = 0L, koHlError = null, koHlMods = emptyMap(), koHlUnmatched = emptyList(),
                    koClips = if (dropHighlights) emptyList() else it.koClips)
            }
        }
    }
}

/** KOReader's sidecars from a folder on this device: the books folder, or koreader/docsettings. */
internal fun AppViewModel.setKoLocal(uri: android.net.Uri) {
    viewModelScope.launch {
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        io { store.update { it.copy(koLocal = uri.toString(), koLocalOkAt = 0L, koLocalError = null) } }
        io { runCatching { io.github.prithirajn.readync.sync.Primary.within("koreader") { SyncEngine(store).pullKoHighlights() } } }
        Health.koLocal(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
        syncNow(quiet = true)
    }
}

internal fun AppViewModel.removeKoLocal() {
    viewModelScope.launch {
        val folder = store.snapshot.koLocal
        io { store.update { s -> s.copy(koLocal = null, koLocalOkAt = 0L, koLocalError = null, koHlMods = s.koHlMods.filterKeys { !it.startsWith("local:") }) } }
        folder?.let { f -> runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(android.net.Uri.parse(f), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }
}

internal fun AppViewModel.setKoToCrossPoint(on: Boolean) {
    viewModelScope.launch {
        io { store.update { it.copy(koToCrossPoint = on) } }
        if (on) syncNow(quiet = true)
    }
}

/**
 * Names for books known only by KOReader's ID, from files you pick (a list of IDs and names,
 * or IDs with Calibre numbers plus a Calibre catalog). [done] gets what happened.
 */
/** A KOReader book known only by its ID: guesses at which book it is, from its highlights' own words. */
internal fun AppViewModel.guessKoBook(id: String, done: (List<io.github.prithirajn.readync.sync.BookGuess.Candidate>?) -> Unit) {
    viewModelScope.launch {
        val texts = store.snapshot.koUnnamed[id]?.split('\u001F')?.drop(1).orEmpty()
        val r = runCatching { io { io.github.prithirajn.readync.sync.BookGuess.guess(texts) } }.getOrNull()
        done(r)
    }
}

/** Books with a name like [query] (Hardcover, Royal Road, Google Books), to pick when naming a KOReader book. */
internal fun AppViewModel.lookUpBookName(query: String, done: (List<io.github.prithirajn.readync.sync.BookGuess.Candidate>?) -> Unit) {
    viewModelScope.launch {
        val hc = store.snapshot.service("hardcover").takeIf { it.linked && !it.needsReauth }?.let { io.github.prithirajn.readync.trackers.Session(it.credential) }
        done(runCatching { io { io.github.prithirajn.readync.sync.BookGuess.byName(query, hc) } }.getOrNull())
    }
}

/** Names a KOReader book known only by its ID; its highlights come in with that name on the next sync (now). */
internal fun AppViewModel.nameKoBook(id: String, title: String, author: String?) {
    val t = title.trim()
    if (t.isEmpty()) return
    viewModelScope.launch {
        io {
            store.update { s ->
                s.copy(
                    koTitles = s.koTitles + (id to (t + "\t" + (author?.trim().orEmpty()))),
                    koUnnamed = s.koUnnamed - id,
                )
            }
        }
        syncNow(quiet = true)
    }
}

internal fun AppViewModel.importBookNames(uris: List<android.net.Uri>, done: (String) -> Unit) {
    viewModelScope.launch {
        val msg = try {
            io {
                val app = getApplication<Application>()
                val texts = uris.take(10).mapNotNull { u ->
                    app.contentResolver.openInputStream(u)?.use { input ->
                        val b = input.readBytes()
                        if (b.size > 20 * 1024 * 1024) throw IllegalStateException("That file is over 20 MB")
                        String(b, Charsets.UTF_8)
                    }
                }
                val r = io.github.prithirajn.readync.sync.NameImport.read(texts)
                if (r.names.isEmpty()) {
                    if (r.unresolved > 0) "Those IDs point to ${r.unresolved} other numbers (Calibre's, say) but nothing gave those numbers names. Pick that file too: Calibre's CSV catalog, or the file listing the books."
                    else "No KOReader document IDs with names in there."
                } else {
                    var here = 0
                    store.update { s -> here = io.github.prithirajn.readync.sync.NameImport.relevant(s, r); io.github.prithirajn.readync.sync.NameImport.apply(s, r) }
                    "Named ${r.names.size} book${if (r.names.size == 1) "" else "s"}" + (if (here > 0) ", $here of them waiting here" else "") +
                        (if (r.unresolved > 0) "; ${r.unresolved} couldn't be named" else "") + ". Matching them now."
                }
            }
        } catch (e: Exception) {
            e.message ?: "Couldn't read that file"
        }
        done(msg)
        syncNow(quiet = true)
    }
}

/** The folder of your EPUBs on the KOReader highlights' WebDAV storage (null stops reading it). */
internal fun AppViewModel.setKoDavBooks(folder: String?) {
    viewModelScope.launch {
        val f = folder?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("/")) it else "/$it" }?.trimEnd('/')?.ifEmpty { "/" }
        io { store.update { s -> s.copy(koDavBooks = f, koBooks = if (f == null) s.koBooks.filterKeys { !it.startsWith("dav:") } else s.koBooks) } }
        if (f != null) syncNow(quiet = true)
    }
}

/** Looks for your EPUBs on that storage and reads that folder. */
internal fun AppViewModel.findKoDavBooks(done: () -> Unit) {
    viewModelScope.launch {
        val found = runCatching {
            io { store.snapshot.koHl?.let { io.github.prithirajn.readync.source.KoHighlightsClient(it).findBooksFolder() } }
        }.getOrNull()
        done()
        if (found == null) notify("No EPUBs found", "Type the folder they're in instead.")
        else { notify("Books found", "Reading EPUBs in $found."); setKoDavBooks(found) }
    }
}

/** Opens KOReader highlights' setup (under Services). */
internal fun AppViewModel.openKoHighlights() {
    AppActions.pending.value = AppAction.ServicePage("kohl")
}

/** "Not now" on the card offering KOReader's highlights. */
internal fun AppViewModel.dismissKoNudge() {
    viewModelScope.launch { io { store.update { it.copy(koNudgeOff = true) } } }
}

internal fun AppViewModel.setCpToKo(on: Boolean) {
    viewModelScope.launch {
        io { store.update { it.copy(cpToKo = on, cpToKoNote = null) } }
        if (on) syncNow(quiet = true)
    }
}

internal fun AppViewModel.checkKoHighlights() {
    viewModelScope.launch {
        // Check now reads every KOReader file again, whatever the storage says of them (11 Dec).
        io { store.update { it.copy(extras = it.extras - io.github.prithirajn.readync.sync.fullReadKey(io.github.prithirajn.readync.sync.FULL_KOHL)) } }
        io { runCatching { io.github.prithirajn.readync.sync.Primary.within("koreader") { SyncEngine(store).pullKoHighlights() } } }
        Health.koHl(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

internal fun AppViewModel.removeMoon() {
    viewModelScope.launch { io { store.update { it.copy(moon = null, moonFolder = null, moonOkAt = 0L, moonError = null, moonSeen = emptyMap(), moonMods = emptyMap()) } } }
}

internal fun AppViewModel.checkMoon() {
    viewModelScope.launch {
        io { store.update { it.copy(extras = it.extras - io.github.prithirajn.readync.sync.fullReadKey(io.github.prithirajn.readync.sync.FULL_MOON)) } }
        io { runCatching { io.github.prithirajn.readync.sync.Primary.within("moonreader") { SyncEngine(store).pullMoon() } } }
        Health.moon(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

// ---- CrossPoint bookmarks ----

internal fun AppViewModel.refreshBookmarks(doc: String) {
    viewModelScope.launch { io { runCatching { SyncEngine(store).pullCpBookmarks(listOf(doc), full = true) } } }
}

/** The bookmark's page text from the book's file (fetching the file from KOReader over Wi-Fi first when it can). */
internal fun AppViewModel.bookmarkPage(doc: String, b: io.github.prithirajn.readync.source.CrossPointClient.Bookmark, done: (io.github.prithirajn.readync.sync.SyncEngine.BookmarkText?, Boolean) -> Unit) {
    viewModelScope.launch {
        val t = io {
            val e = SyncEngine(store)
            e.bookmarkPage(doc, b) ?: run {
                if (store.snapshot.koSsh != null && io.github.prithirajn.readync.sync.KoPlacement.bookFor(store.snapshot, doc) == null) {
                    runCatching { e.copyBooksFromKoSsh(doc) }
                    e.bookmarkPage(doc, b)
                } else null
            }
        }
        // Whether there's a file at all (so "no file" isn't said when the place just wasn't found in it).
        val hasFile = t != null || io { runCatching { io.github.prithirajn.readync.sync.KoPlacement.bookFor(store.snapshot, doc) != null }.getOrDefault(false) }
        done(t, hasFile)
    }
}

/** Makes a highlight from a bookmark (see [SyncEngine.highlightFromBookmark]); [done] gets null, or why not. */
internal fun AppViewModel.highlightFromBookmark(
    doc: String, b: io.github.prithirajn.readync.source.CrossPointClient.Bookmark, text: String,
    place: io.github.prithirajn.readync.source.EpubText.Place?, note: String?, done: (String?) -> Unit,
) {
    viewModelScope.launch {
        val err = try {
            val ok = io { SyncEngine(store).highlightFromBookmark(doc, b, text, place, note) }
            if (ok) null else "Pick a passage first"
        } catch (e: Exception) { e.message ?: "Couldn't add the highlight" }
        done(err)
        if (err == null) { notify("Highlight added", "It's on CrossPoint now, and goes on to KOReader and your trackers with the next sync."); syncNow(quiet = true) }
    }
}

internal fun AppViewModel.tickBookmark(doc: String, id: String, done: Boolean) {
    viewModelScope.launch { io { store.update { s -> s.copy(bookmarkDone = if (done) s.bookmarkDone + "$doc|$id" else s.bookmarkDone - "$doc|$id") } } }
}

/** Deletes the bookmark on CrossPoint (so on the device, and in KOReader through its sync). */
internal fun AppViewModel.deleteBookmark(doc: String, id: String) {
    viewModelScope.launch {
        val ok = io {
            val a = store.snapshot.account ?: return@io false
            runCatching { io.github.prithirajn.readync.source.CrossPointClient(a).deleteBookmark(doc, id) }.isSuccess.also { ok ->
                if (ok) store.update { s -> s.copy(cpBookmarks = s.cpBookmarks + (doc to (s.cpBookmarks[doc] ?: emptyList()).filter { it.id != id })) }
            }
        }
        if (!ok) notify("Couldn't remove the bookmark", "Try again when you're online.", error = true)
    }
}

internal fun AppViewModel.setBookmarkRemoveWhenDone(on: Boolean) { viewModelScope.launch { io { store.update { it.copy(bookmarkRemoveWhenDone = on) } } } }
internal fun AppViewModel.setBookmarkAutoHighlight(on: Boolean) {
    viewModelScope.launch {
        io { store.update { it.copy(bookmarkAutoHighlight = on, extras = if (on) it.extras + ("bookmarkAutoSince" to (System.currentTimeMillis() / 1000).toString()) else it.extras) } }
    }
}

// ---- Highlight exports: Readwise, Notion, Obsidian ----

internal fun AppViewModel.connectReadwise(token: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val ok = io { runCatching { io.github.prithirajn.readync.sync.Exports.readwiseCheck(token) }.getOrDefault(false) }
        if (ok) { io { store.update { it.copy(readwiseToken = token.trim(), exportErrors = it.exportErrors - "readwise") } }; exportNow() }
        done(if (ok) null else "Readwise didn't accept that token. Copy it again from readwise.io/access_token.")
    }
}

internal fun AppViewModel.connectNotion(token: String, pageLink: String, done: (String?) -> Unit) {
    val parent = io.github.prithirajn.readync.sync.Exports.notionPageId(pageLink) ?: run { done("That isn't a Notion page link. Open the page, Share › Copy link, and paste it."); return }
    viewModelScope.launch {
        val err = io { io.github.prithirajn.readync.sync.Exports.notionCheck(token, parent) }
        // A link to a table of theirs: connected, and nothing is written until its columns are matched.
        if (err != null && io { io.github.prithirajn.readync.sync.Exports.notionIsTable(token, parent) }) {
            store.update { io.github.prithirajn.readync.sync.NotionOwn.wait(it).copy(notionToken = token.trim(), notionParent = parent, exportErrors = it.exportErrors - "notion") }
            done(null); return@launch
        }
        if (err == null) { io {
            // Your copy of the bookshelf: that's what goes on it, not a page per book.
            val copy = io.github.prithirajn.readync.sync.NotionShelf.isCopy(store, token.trim(), parent)
            store.update { it.copy(notionToken = token.trim(), notionParent = parent, exportErrors = it.exportErrors - "notion") }
            if (copy) io.github.prithirajn.readync.sync.NotionShelf.choose(store, io.github.prithirajn.readync.sync.NotionArt.Theme.PRINT)
        }; exportNow() }
        done(err)
    }
}

/** Something done with calibre, then what went wrong in words (null: nothing). */
internal fun AppViewModel.withCalibre(run: (io.github.prithirajn.readync.data.Store) -> Unit, done: (String?) -> Unit) {
    viewModelScope.launch {
        val err = io { runCatching { run(store); io.github.prithirajn.readync.sync.Calibre.run(store, force = true) }.exceptionOrNull() }
        done(err?.let { if (it is io.github.prithirajn.readync.sync.Calibre.CalibreException) it.message else if (it is io.github.prithirajn.readync.net.NetworkException) "calibre isn't answering. Is it open, with its Content server running, on this Wi-Fi?" else "Something went wrong talking to calibre (${it.message})." })
    }
}

/** The live Notion bookshelf in the look [t]: found, and filled, right away. */
internal fun AppViewModel.useNotionShelf(t: io.github.prithirajn.readync.sync.NotionArt.Theme, done: () -> Unit) {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.NotionShelf.choose(store, t) }
        exportNow { done() }
    }
}

/** Another page for the same connection: your copy of the bookshelf, say. Null when Readync can see it, else why not. */
internal fun AppViewModel.moveNotion(pageLink: String, done: (String?) -> Unit) {
    val parent = io.github.prithirajn.readync.sync.Exports.notionPageId(pageLink) ?: run { done("That isn't a Notion page link. Open the page, Share › Copy link, and paste it."); return }
    viewModelScope.launch {
        val err = io { store.snapshot.notionToken?.let { io.github.prithirajn.readync.sync.Exports.notionCheck(it, parent) } }
        if (err == null) { io {
            val copy = !io.github.prithirajn.readync.sync.NotionShelf.on(store.snapshot) && io.github.prithirajn.readync.sync.NotionShelf.isCopy(store, store.snapshot.notionToken.orEmpty(), parent)
            store.update { io.github.prithirajn.readync.sync.NotionShelf.moved(it).copy(notionParent = parent, exportErrors = it.exportErrors - "notion") }
            if (copy) io.github.prithirajn.readync.sync.NotionShelf.choose(store, io.github.prithirajn.readync.sync.NotionArt.Theme.PRINT)
        }; exportNow() }
        done(err)
    }
}

internal fun AppViewModel.stopNotionShelf() = io.github.prithirajn.readync.sync.NotionShelf.stop(store)

/** The tables your Notion connection can see, or what went wrong. */
internal fun AppViewModel.notionTables(done: (List<io.github.prithirajn.readync.sync.NotionOwn.Table>?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io { runCatching { io.github.prithirajn.readync.sync.NotionOwn.tables(store.snapshot.notionToken.orEmpty()) } }
        done(r.getOrNull(), r.exceptionOrNull()?.let { if (it is io.github.prithirajn.readync.sync.Exports.ExportException) it.message else "Couldn't reach Notion" })
    }
}

internal fun AppViewModel.notionColumns(ds: String, done: (List<io.github.prithirajn.readync.sync.NotionOwn.Column>?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io { runCatching { io.github.prithirajn.readync.sync.NotionOwn.columns(store.snapshot.notionToken.orEmpty(), ds) } }
        done(r.getOrNull(), r.exceptionOrNull()?.let { if (it is io.github.prithirajn.readync.sync.Exports.ExportException) it.message else "Couldn't reach Notion" })
    }
}

/** A table of theirs from now on, with these columns: filled right away, under the live alert. */
internal fun AppViewModel.useNotionOwn(table: io.github.prithirajn.readync.sync.NotionOwn.Table, map: Map<io.github.prithirajn.readync.sync.NotionOwn.Field, String>, highlights: Boolean) {
    io.github.prithirajn.readync.sync.NotionOwn.choose(store, table, map, highlights)
    exportNow()
}

internal fun AppViewModel.stopNotionOwn() = io.github.prithirajn.readync.sync.NotionOwn.stop(store)

/** The live bookshelf in your vault in the look [t]: made, and filled, right away. */
internal fun AppViewModel.useObsidianShelf(t: io.github.prithirajn.readync.sync.NotionArt.Theme, done: () -> Unit) {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.ObsidianShelf.choose(store, t) }
        exportNow { done() }
    }
}

internal fun AppViewModel.stopObsidianShelf() = io.github.prithirajn.readync.sync.ObsidianShelf.stop(store)

internal fun AppViewModel.setObsidianFolder(uri: android.net.Uri) {
    runCatching {
        getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
    store.update { io.github.prithirajn.readync.sync.ObsidianShelf.moved(it).copy(obsidianFolder = uri.toString(), exportErrors = it.exportErrors - "obsidian") }
    exportNow()
}

/** Stops an export. Already exported highlights stay where they are; [fresh] forgets what was sent, so turning it on again sends everything. */
internal fun AppViewModel.stopExport(name: String) = store.update { s ->
    when (name) {
        "readwise" -> s.copy(readwiseToken = null, readwiseDone = emptySet())
        "notion" -> io.github.prithirajn.readync.sync.NotionOwn.forget(io.github.prithirajn.readync.sync.NotionShelf.forget(s)).copy(notionToken = null, notionParent = null, notionPages = emptyMap(), notionDone = emptySet())
        else -> io.github.prithirajn.readync.sync.ObsidianShelf.forget(s).copy(obsidianFolder = null, obsidianHashes = emptyMap())
    }.copy(exportErrors = s.exportErrors - name)
}

/** Brings every set-up export up to date now. */
internal fun AppViewModel.exportNow(done: () -> Unit = {}) {
    viewModelScope.launch {
        // The Notion bookshelf goes on in a job of its own, under a live alert, until everything is in.
        val job = io.github.prithirajn.readync.sync.ShelfJob
        if (io.github.prithirajn.readync.sync.NotionShelf.on(store.snapshot) && io.github.prithirajn.readync.sync.PostingDevice.isThis(store.snapshot) && job.start(getApplication())) job.running.first { !it }
        else io { runCatching { io.github.prithirajn.readync.sync.Exports.run(store) } }
        done()
    }
}

/** Posts a finished book's recap pictures to Threads as one carousel. */
// ---- Check highlights before sending ----

/** Turns the check on or off. Highlights not sent yet then wait to be checked; ones already sent stay as they are. */
internal fun AppViewModel.setCheckHighlights(on: Boolean) = store.update { it.copy(checkHighlights = on) }

internal fun AppViewModel.setSpoilerPublic(mode: String) = store.update { it.copy(spoilerPublic = mode) }

/** Marks highlights fine, a spoiler or not to send (null: not checked). They go on the next sync. */
internal fun AppViewModel.markHighlights(ids: Collection<String>, what: String?, send: Boolean = false) {
    store.update { io.github.prithirajn.readync.sync.SpoilerCheck.set(it, ids, what) }
    if (send) sendChecked(ids.size)
}

/** Sends what's just been checked, straight away (a sync, quietly told). */
internal fun AppViewModel.sendChecked(n: Int) = edit("Sending ${n} checked highlight${if (n == 1) "" else "s"}", {}, syncAfter = true) {}

internal fun AppViewModel.postRecapToThreads(document: String, slides: List<android.graphics.Bitmap>, text: String, passage: String?, done: (String?) -> Unit) {
    viewModelScope.launch {
        val err = io { ThreadsAuto.postRecap(getApplication(), store, document, slides, text, passage) }
        if (err == null) notify("Posted to Threads", null)
        done(err)
    }
}

/** Posts your newest highlight now, to see how it looks there. */
internal fun AppViewModel.postNewestToThreads(done: (String) -> Unit) {
    viewModelScope.launch {
        val newest = io.github.prithirajn.readync.sync.Highlights.all(store.snapshot).firstOrNull { b -> store.snapshot.books[b.clip.document]?.held != true }
        val msg = if (newest == null) "No highlights here yet."
            else io { runCatching { ThreadsAuto.run(getApplication(), store, only = newest.clip.id) }.getOrElse { it.message } } ?: "Nothing posted."
        done(msg)
    }
}
