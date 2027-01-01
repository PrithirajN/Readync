package io.github.prithirajn.readync.ui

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// AppViewModel functions for this part of the app, as extensions (split out of AppViewModel.kt).

/** Runs [action] off the main thread, says [success] (or what went wrong), and syncs after when asked. */
internal fun AppViewModel.runEdit(success: String?, syncAfter: Boolean = false, done: (String?) -> Unit = {}, action: () -> Unit) = edit(success, done, syncAfter, action)

/** Runs [block] in the background (the app's own scope), then [then] on the main thread with its result. */
internal fun <T> AppViewModel.inBackground(block: () -> T, then: (kotlin.Result<T>) -> Unit) {
    viewModelScope.launch { then(io { runCatching(block) }) }
}

/** "These look like the same book" › Join: the copy folds into the one that stays (furthest place, all highlights). */
internal fun AppViewModel.joinSameBook(a: String, b: String) {
    val s = store.snapshot
    val x = s.books[a] ?: return
    val y = s.books[b] ?: return
    val m = io.github.prithirajn.readync.sync.SameBook.order(x, y)
    merge(m.other.document, m.keep.document, stats = true) { err -> if (err == null) notify("Joined into \u201C${m.keep.displayTitle}\u201D") }
}

internal fun AppViewModel.keepBooksApart(a: String, b: String) =
    edit("Kept as two books", {}) { io.github.prithirajn.readync.sync.SameBook.keepApart(store, a, b) }

/** Every book waiting to be turned on goes to your trackers from now on. */
internal fun AppViewModel.turnOnWaiting() {
    viewModelScope.launch {
        val n = io {
            val list = io.github.prithirajn.readync.sync.SameBook.waiting(store.snapshot)
            for (b in list) {
                if (b.held) SyncEngine.release(store, b.document) else turnOnTrackers(b.document)
            }
            list.size
        }
        notify("Turned on $n book${if (n == 1) "" else "s"}; they go to your trackers now")
        syncNow(quiet = true)
    }
}

/** "Not now": asked again only when more books are waiting. */
internal fun AppViewModel.dismissWaiting() = edit(null, {}) {
    store.update { s -> s.copy(waitingSeen = io.github.prithirajn.readync.sync.SameBook.waiting(s).size) }
}

/** Every linked tracker on for [document] (off ones turned back on, kept matches reused). */
internal fun AppViewModel.turnOnTrackers(document: String) {
    val book = store.snapshot.books[document] ?: return
    for (t in io.github.prithirajn.readync.trackers.Trackers.all) {
        val svc = store.snapshot.service(t.id)
        if (!svc.linked || !svc.enabled || book.origin == t.id) continue
        val key = io.github.prithirajn.readync.data.Link.key(t.id, document)
        val old = store.snapshot.links[key]
        if (old == null || old.source == io.github.prithirajn.readync.data.LinkSource.NONE) {
            if (old?.externalId != null) store.putLink(old.copy(source = io.github.prithirajn.readync.data.LinkSource.MANUAL, note = null))
            else store.update { s -> s.copy(links = s.links - key) }
            SyncEngine.queue(store, t.id, listOf(document))
        }
    }
}

internal fun AppViewModel.enableAllTrackers(document: String) {
    viewModelScope.launch {
        val book = store.snapshot.books[document] ?: return@launch
        io {
            for (t in io.github.prithirajn.readync.trackers.Trackers.all) {
                val svc = store.snapshot.service(t.id)
                if (!svc.linked || !svc.enabled) continue
                if (book.origin == t.id) continue
                val key = io.github.prithirajn.readync.data.Link.key(t.id, document)
                val old = store.snapshot.links[key]
                if (old == null || old.source == io.github.prithirajn.readync.data.LinkSource.NONE) {
                    if (old?.externalId != null) {
                        store.putLink(old.copy(source = io.github.prithirajn.readync.data.LinkSource.MANUAL, note = null))
                    } else {
                        store.update { s -> s.copy(links = s.links - key) }
                    }
                    SyncEngine.queue(store, t.id, listOf(document))
                }
            }
        }
        notify("Enabled all trackers for this book")
        syncNow(quiet = true)
    }
}


/** A book that isn't on Hardcover or Seekquel: typed in; the trackers match it by title. */
internal fun AppViewModel.addTypedBook(title: String, author: String, pages: Int?, done: (String?, String?) -> Unit) {
    viewModelScope.launch {
        var doc: String? = null
        val error = try {
            io { doc = ManualBooks.add(store, ManualBooks.Pick(title, author, pages = pages)) }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't add the book"
        }
        if (error == null) {
            notify("Added", title.trim())
            syncNow(quiet = true)
        }
        done(doc, error)
    }
}

internal fun AppViewModel.setPage(document: String, page: Int, done: (String?) -> Unit) =
    edit("On page $page", done, syncAfter = true) { ManualBooks.setPage(store, document, page) }

internal fun AppViewModel.setPercent(document: String, percent: Int, done: (String?) -> Unit) =
    edit("At $percent%", done, syncAfter = true) { ManualBooks.setPercent(store, document, percent) }

/** A tracked book's progress set by hand; it wins until a source reports newer reading. */
internal fun AppViewModel.overrideProgress(document: String, percent: Int?, page: Int?, status: ReadStatus?, done: (String?) -> Unit) =
    edit("Progress saved; it goes to your trackers now", done, syncAfter = true) {
        io.github.prithirajn.readync.sync.ProgressOverride.set(store, document, percent, page, status)
    }

/** Starts a new reading session at 0% for a previously finished book. */
internal fun AppViewModel.reReadBook(document: String, done: (String?) -> Unit) =
    edit("Started re-reading; it goes to your trackers now", done, syncAfter = true) {
        // Marked first, so trackers that have it as Finished are moved back to Reading.
        store.update { s -> s.copy(rereads = s.rereads + (document to System.currentTimeMillis() / 1000)) }
        val b = store.snapshot.books[document]
        if (b != null && ManualBooks.isManual(b)) {
            ManualBooks.setPercent(store, document, 0)
            ManualBooks.setStatus(store, document, ReadStatus.READING)
        } else {
            io.github.prithirajn.readync.sync.ProgressOverride.set(store, document, percent = 0, status = ReadStatus.READING)
        }
    }

/** A physical book you've started on your reader: move everything to the reader's copy, or keep both. */
internal fun AppViewModel.continueOnReader(physical: String) =
    edit("Moved to the reader's copy; your trackers carry on from there", {}, syncAfter = true) {
        io.github.prithirajn.readync.sync.Handoff.accept(store, physical)
    }

internal fun AppViewModel.keepBothCopies(physical: String) =
    edit(null, {}) { io.github.prithirajn.readync.sync.Handoff.keepBoth(store, physical) }

// ---- Posts on their way (Sync › Sharing's "next up") ----

/** A coming post put up now (X: opened with it, one tap to post). [done] gets what to say. */
internal fun AppViewModel.postUpcomingNow(ref: io.github.prithirajn.readync.ui.UpcomingPosts.Ref, done: (String) -> Unit) {
    viewModelScope.launch {
        val app = getApplication<Application>()
        val said = when (ref) {
            is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.X -> io.github.prithirajn.readync.sync.XQueue.open(app, java.io.File(ref.path))
            is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.Threads ->
                io { runCatching { ThreadsAuto.postNow(app, store, ref.ids.first()) }.getOrElse { it.message ?: "Couldn't post" } } ?: "Posted to Threads"
            is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.Pro ->
                io { runCatching { io.github.prithirajn.readync.ui.ProPosts.postNow(app, store, ref) }.getOrElse { it.message ?: "Couldn't post" } } ?: "Posted"
        }
        done(said)
    }
}

/** A coming post taken out of the queue without posting. */
internal fun AppViewModel.skipUpcoming(ref: io.github.prithirajn.readync.ui.UpcomingPosts.Ref) {
    when (ref) {
        is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.X -> io.github.prithirajn.readync.sync.XQueue.remove(java.io.File(ref.path))
        is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.Threads -> ThreadsAuto.leaveOut(store, ref.ids)
        is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.Pro -> io.github.prithirajn.readync.ui.ProPosts.skip(store, ref)
    }
    // The lists that show what's coming read the store; a change there redraws them.
    store.update { it.copy(extras = it.extras + ("posts.changed" to System.currentTimeMillis().toString())) }
}

/** One highlight left out of a coming post; the rest still go. */
internal fun AppViewModel.leaveOutOfUpcoming(ref: io.github.prithirajn.readync.ui.UpcomingPosts.Ref, id: String) {
    when (ref) {
        is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.Threads -> ThreadsAuto.leaveOut(store, listOf(id))
        is io.github.prithirajn.readync.ui.UpcomingPosts.Ref.Pro -> io.github.prithirajn.readync.ui.ProPosts.leaveOut(store, id)
        else -> {}
    }
    store.update { it.copy(extras = it.extras + ("posts.changed" to System.currentTimeMillis().toString())) }
}

/** New words for a post waiting for X. */
internal fun AppViewModel.editXPost(path: String, text: String) {
    io.github.prithirajn.readync.sync.XQueue.edit(java.io.File(path), text)
    store.update { it.copy(extras = it.extras + ("posts.changed" to System.currentTimeMillis().toString())) }
}

internal fun AppViewModel.syncNow(quiet: Boolean = false) {
    // A sync of yours is what ends the app tour.
    if (!quiet) Tour.done("sync")
    viewModelScope.launch {
        // Told as soon as your trackers are up to date; the extras finish quietly after.
        var told = false
        // A sync you started shows as a Live Update (its step, the time it's taking) until your
        // trackers are up to date; the extras after it run quietly.
        val app = getApplication<Application>()
        val started = System.currentTimeMillis()
        val live = if (quiet) null else viewModelScope.launch {
            var last: String? = "\u0000"
            while (true) {
                val step = store.snapshot.syncStep
                if (step != last) { last = step; io.github.prithirajn.readync.ui.LiveUpdates.sync(app, step, started) }
                kotlinx.coroutines.delay(500)
            }
        }
        val Away = io.github.prithirajn.readync.sync.AppVisibility
        val result = io {
            // Leaving the app mid-sync: it stops at its next step and a background job finishes it.
            SyncEngine(store).apply { stopCheck = { Away.awayFor(15_000) } }.runThen({ r ->
                told = true
                live?.cancel(); io.github.prithirajn.readync.ui.LiveUpdates.cancel(app, io.github.prithirajn.readync.ui.LiveUpdates.SYNC_ID)
                if (!quiet) viewModelScope.launch { notify(r.message, error = r.needsAttention.isNotEmpty()) }
            }, extras = false)
        }
        // The extras as a background job (it survives you leaving the app; a busy app in the background doesn't).
        runCatching { io.github.prithirajn.readync.sync.ExtrasWorker.enqueue(app) }
        // Stopped because you left: the rest as a background job.
        if (Away.awayFor(15_000)) {
            runCatching { io.github.prithirajn.readync.sync.SyncWorker.runNow(app) }
            runCatching { io.github.prithirajn.readync.sync.ThreadsWorker.schedule(app, 0) }
            live?.cancel(); io.github.prithirajn.readync.ui.LiveUpdates.cancel(app, io.github.prithirajn.readync.ui.LiveUpdates.SYNC_ID)
            return@launch
        }
        live?.cancel(); io.github.prithirajn.readync.ui.LiveUpdates.cancel(app, io.github.prithirajn.readync.ui.LiveUpdates.SYNC_ID)
        if (!quiet && !told) notify(result.message, error = result.needsAttention.isNotEmpty())
        // New highlights out to Threads, when you've turned that on.
        // In the app while you're in it; left, a background job does it.
        if (Away.awayFor(5_000)) runCatching { io.github.prithirajn.readync.sync.ThreadsWorker.schedule(app, 0) }
        else io { runCatching { ThreadsAuto.run(getApplication(), store) } }
        if (!Away.awayFor(5_000)) io { runCatching { io.github.prithirajn.readync.sync.Notices.priceDrops(getApplication(), store) } }
    }
}

// ---- Threads ----

/** Connects your Threads account with a token from your Meta app (made long-lasting with the app's secret, when given). */
internal fun AppViewModel.connectThreads(token: String, secret: String?, done: (String?) -> Unit) {
    viewModelScope.launch {
        val err = try {
            io {
                var t = token.trim()
                if (!secret.isNullOrBlank()) t = io.github.prithirajn.readync.sync.ThreadsClient.exchange(t, secret.trim())
                val me = io.github.prithirajn.readync.sync.ThreadsClient.me(t)
                store.update { it.copy(threadsToken = t, threadsUserId = me.id, threadsUser = me.username, threadsTokenAt = System.currentTimeMillis() / 1000, threadsError = null) }
            }
            null
        } catch (e: Exception) { e.message ?: "Couldn't connect to Threads" }
        done(err)
    }
}

internal fun AppViewModel.disconnectThreads() = store.update { it.copy(threadsToken = null, threadsUserId = null, threadsUser = null, threadsAuto = false, threadsError = null) }

/** New highlights of this book posted to Threads by themselves (off for every book to start with). */
internal fun AppViewModel.setThreadsForBook(document: String, on: Boolean) = ThreadsAuto.setBook(store, document, on)

internal fun AppViewModel.setThreadsOptions(perDay: Int? = null, notes: Boolean? = null, withNote: Boolean? = null, anyLook: Boolean? = null, perSession: Boolean? = null, topic: String? = null, ai: Boolean? = null, aiCaptions: Boolean? = null) = store.update { s ->
    s.copy(
        threadsAi = ai ?: s.threadsAi, threadsAiCaptions = aiCaptions ?: s.threadsAiCaptions,
        threadsPerSession = perSession ?: s.threadsPerSession, threadsTopic = topic ?: s.threadsTopic,
        threadsPerDay = (perDay ?: s.threadsPerDay).coerceIn(1, 25), threadsNotes = notes ?: s.threadsNotes,
        threadsWithNote = withNote ?: s.threadsWithNote, threadsAnyLook = anyLook ?: s.threadsAnyLook,
    )
}

/**
 * Marks the book Did not finish, where you are in it (or at [percent] when given), with your
 * rating and why, when given. It goes to your trackers as DNF.
 */
internal fun AppViewModel.markDnf(document: String, percent: Int?, rating: Double?, review: String?, done: (String?) -> Unit) {
    viewModelScope.launch {
        val err = try {
            io {
                val b = store.snapshot.books[document] ?: throw IllegalStateException("That book isn't in your library any more")
                if (ManualBooks.isManual(b)) {
                    percent?.let { ManualBooks.setPercent(store, document, it) }
                    ManualBooks.setStatus(store, document, ReadStatus.DNF)
                } else io.github.prithirajn.readync.sync.ProgressOverride.set(store, document, percent = percent, status = ReadStatus.DNF)
                if (rating != null || !review.isNullOrBlank()) FinishFlow.save(store, document, rating, review?.trim()?.ifBlank { null })
                // Set aside as you chose on the sheet: off your bookcases, if you keep them.
                if (DnfPrefs.offShelves(store.snapshot)) runCatching { CollectionHooks.takeOffShelves(store, document) }
            }
            null
        } catch (e: Exception) { e.message ?: "Couldn't mark it" }
        if (err == null) {
            val s = store.snapshot
            val b = s.books[document]
            if (b != null && DnfPrefs.scene(s)) DnfScenes.show.value = DnfScenes.Shown(b.displayTitle, b.coverUrl, percent ?: b.percent, DnfScenes.styleFor(s, b))
            notify("Marked Did not finish", "It goes to your trackers now.")
            syncNow(quiet = true)
        }
        done(err)
    }
}

/** What happens when a book is set aside: its scene, off your bookcases, counted toward the year. */
internal fun AppViewModel.setDnfScene(on: Boolean) = store.update { DnfPrefs.withScene(it, on) }
// ---- Bluesky, Mastodon, X ----

internal fun AppViewModel.updateSocials(change: (io.github.prithirajn.readync.sync.Socials.Config) -> io.github.prithirajn.readync.sync.Socials.Config) =
    store.update { s -> io.github.prithirajn.readync.sync.Socials.withConfig(s, change(io.github.prithirajn.readync.sync.Socials.config(s))) }

/** Signs in to Bluesky to check the handle and app password, then keeps them (posting switched on). */
internal fun AppViewModel.connectBluesky(handle: String, appPassword: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val b = io.github.prithirajn.readync.sync.Socials.Bluesky(on = true, handle = handle.removePrefix("@"), appPassword = appPassword)
        val r = io { runCatching { io.github.prithirajn.readync.sync.BlueskyClient.session(b) } }
        r.onSuccess { (_, did) -> updateSocials { it.copy(bluesky = b.copy(did = did)) } }
        done(r.exceptionOrNull()?.let { it.message ?: "Couldn't sign in to Bluesky" })
    }
}

/** Checks the Mastodon token on its server, then keeps it (posting switched on). */
internal fun AppViewModel.connectMastodon(server: String, token: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val m = io.github.prithirajn.readync.sync.Socials.Mastodon(on = true, server = server.removePrefix("https://").removePrefix("http://").trimEnd('/'), token = token)
        val r = io { runCatching { io.github.prithirajn.readync.sync.MastodonClient.whoAmI(m) } }
        r.onSuccess { acct -> updateSocials { it.copy(mastodon = m.copy(account = acct)) } }
        done(r.exceptionOrNull()?.let { it.message ?: "Couldn't check that token" })
    }
}

/** Any change to the app's data (for settings kept outside the usual fields). */
internal fun AppViewModel.updateSnapshot(change: (Snapshot) -> Snapshot) = store.update(change)

/** [work] off the main thread with the app and its data, then [done] with what it gave back. */
internal fun <T> AppViewModel.background(work: (android.content.Context, io.github.prithirajn.readync.data.Store) -> T, done: (T) -> Unit) {
    viewModelScope.launch { done(io { work(getApplication(), store) }) }
}

/** The daily "Ready to post on X" notification: on or off, and its time. */
internal fun AppViewModel.setXDaily(on: Boolean, hour: Int, minute: Int) {
    updateSocials { it.copy(x = io.github.prithirajn.readync.sync.Socials.XDaily(on, hour, minute)) }
    io.github.prithirajn.readync.sync.XDailyWorker.schedule(getApplication(), on, hour, minute)
}

/** Threads posts end with a link to Readync's public repo, or don't (the full edition only). */
internal fun AppViewModel.setThreadsCredit(on: Boolean) = store.update { ThreadsAuto.withCredit(it, on) }
/** A finish celebrated: not shown again. */
internal fun AppViewModel.markFinishCelebrated(document: String) = store.update { FinishCelebrations.mark(it, document) }
internal fun AppViewModel.setDnfOffShelves(on: Boolean) = store.update { DnfPrefs.withOffShelves(it, on) }
internal fun AppViewModel.setDnfCounts(on: Boolean) = store.update { DnfPrefs.withCounts(it, on) }

/** The review's slides, to see before posting. */
internal fun AppViewModel.reviewSlides(document: String, theme: Int, done: (List<android.graphics.Bitmap>) -> Unit) {
    viewModelScope.launch {
        val b = store.snapshot.books[document] ?: run { done(emptyList()); return@launch }
        done(io { runCatching { ThreadsAuto.reviewSlides(getApplication(), b, theme) }.getOrDefault(emptyList()) })
    }
}

/** Posts the book's rating and review to Threads. */
internal fun AppViewModel.postReviewToThreads(document: String, theme: Int, wording: Int, done: (String?) -> Unit) {
    viewModelScope.launch {
        val err = io { ThreadsAuto.postReview(getApplication(), store, document, theme, wording) }
        if (err == null) notify("Posted to Threads", null)
        done(err)
    }
}

/** This phone sends from now on (Services › Send from this phone), and the other phones are told through the phone link. */
internal fun AppViewModel.takeOverSending() {
    val app = getApplication<Application>()
    store.update { io.github.prithirajn.readync.sync.PostingDevice.takeOver(app, it) }
    viewModelScope.launch { io { io.github.prithirajn.readync.sync.PhoneLink.claim(app, store) } }
}


/** Readwise's own highlights brought onto your books here, or not (23 Dec); on, they're fetched now. */
internal fun AppViewModel.setReadwiseIn(on: Boolean) {
    viewModelScope.launch {
        val n = io {
            store.update { s -> s.copy(extras = if (on) s.extras + (io.github.prithirajn.readync.sync.Exports.RW_IN to "1") else s.extras - io.github.prithirajn.readync.sync.Exports.RW_IN) }
            if (on) runCatching { io.github.prithirajn.readync.sync.Exports.pullReadwise(store, force = true) }.getOrNull() else null
        }
        if (on) notify(if (n == null) "Couldn't reach Readwise; it tries again after the next sync" else if (n == 0) "Nothing new from Readwise for books here" else "$n highlight${if (n == 1) "" else "s"} from Readwise")
    }
}
