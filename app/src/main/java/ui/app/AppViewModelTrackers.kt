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

internal fun AppViewModel.compareTrackers(document: String, done: (List<TrackerView>) -> Unit) {
    viewModelScope.launch {
        val out = io {
            val s = store.snapshot
            val book = s.books[document]
            Trackers.all.filter { s.service(it.id).linked && it.id != book?.origin }.map { t ->
                val link = s.link(t.id, document)
                if (link?.externalId == null || link.source == LinkSource.NONE) {
                    TrackerView(t, link, null, null)
                } else {
                    val svc = s.service(t.id)
                    val session = Session(svc.credential)
                    val r = runCatching {
                        t.state(session, link).let { st ->
                            if (st.percent == null && !t.readsProgress) st.copy(percent = runCatching { t.peekPercent(session, link) }.getOrNull()) else st
                        }
                    }
                    if (session.changed) store.updateService(t.id) { it.copy(credential = session.encode()) }
                    TrackerView(t, link, r.getOrNull(), r.exceptionOrNull()?.message)
                }
            }
        }
        done(out)
    }
}

/** Sends this book to one tracker again now, whatever was sent before. */
internal fun AppViewModel.sendTo(tracker: Tracker, document: String) {
    viewModelScope.launch {
        io {
            store.snapshot.link(tracker.id, document)?.let { store.putLink(it.copy(lastPercent = null, lastStatus = null)) }
            SyncEngine.queue(store, tracker.id, listOf(document))
        }
        notify("Sending to ${tracker.name}")
        syncNow(quiet = true)
    }
}

// ---- sync settings ----

internal fun AppViewModel.updateSettings(transform: (SyncSettings) -> SyncSettings) {
    viewModelScope.launch {
        val next = io { store.update { s -> s.copy(settings = transform(s.settings)) }.settings }
        SyncWorker.schedule(getApplication(), next, changed = true)
    }
}

// ---- backup ----

internal fun AppViewModel.exportBackup(uri: android.net.Uri, password: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = try {
            io {
                // Everything a scheduled backup has (photos, preferences, book files), sealed the same way (11 Dec).
                if (password.length < 6) throw IllegalStateException("Use a password of at least 6 characters")
                val app = getApplication<Application>()
                store.flush()
                val (file, _) = io.github.prithirajn.readync.sync.AutoBackup.make(app, store, io.github.prithirajn.readync.sync.Vault.derive(password), true, io.github.prithirajn.readync.BuildConfig.VERSION_NAME)
                try {
                    app.contentResolver.openOutputStream(uri, "wt")?.use { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
                        ?: throw IllegalStateException("Couldn't write the file")
                } finally { file.parentFile?.deleteRecursively() }
            }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't save the backup"
        }
        if (error == null) notify("Backup saved", "Keep the password: it's the only way to open the file.") else notify("Backup failed", error, error = true)
        done(error)
    }
}

internal fun AppViewModel.restoreBackup(uri: android.net.Uri, password: String, keepOtherPhone: Boolean = false, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = try {
            io {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Couldn't read the file")
                val restored = Backup.restore(bytes, password)
                // Moving phones: this one sends from now on. Readync staying on the other one too: that one keeps sending.
                store.replace(if (keepOtherPhone) io.github.prithirajn.readync.sync.PostingDevice.keep(restored) else io.github.prithirajn.readync.sync.PostingDevice.claim(getApplication(), restored))
            }
            SyncWorker.schedule(getApplication(), store.snapshot.settings, changed = true)
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't restore"
        }
        if (error == null) {
            notify("Restored", "Everything from the backup is back.")
            syncNow(quiet = true)
        }
        done(error)
    }
}

// ---- trackers ----

internal fun AppViewModel.linkTracker(tracker: Tracker, signIn: () -> SignInResult, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = try {
            saveLink(tracker, io(signIn))
            null
        } catch (e: Exception) {
            e.message ?: "Sign-in failed"
        }
        done(error)
    }
}

/** Play Books without Google's sign-in: on, reading what the Play Books app shows on this phone. */
internal fun AppViewModel.linkPlayBooks(done: () -> Unit) {
    val t = io.github.prithirajn.readync.trackers.GoogleBooksTracker
    viewModelScope.launch {
        io {
            val l = t.localLink()
            store.updateService(t.id) { it.copy(linked = true, enabled = true, credential = l.credential, account = l.account, needsReauth = false, lastError = null, importReading = true) }
        }
        done()
    }
}

/** The notice that Google Books left the main download was read. */
internal fun AppViewModel.playBooksMovedRead() {
    viewModelScope.launch { io { store.update { s -> s.copy(extras = s.extras + (io.github.prithirajn.readync.sync.PlayBooksMove.TOLD to "1")) } } }
}

internal suspend fun AppViewModel.saveLink(tracker: Tracker, result: SignInResult) {
    io {
        store.updateService(tracker.id) {
            // Private journals take highlights by default; public posts stay opt-in.
            val journal = tracker.highlights == HighlightSupport.PRIVATE_JOURNAL
            it.copy(linked = true, enabled = true, credential = result.credential, account = result.account,
                needsReauth = false, lastError = null,
                highlights = if (it.linked) it.highlights else journal,
                highlightsSince = if (it.highlightsSince > 0) it.highlightsSince else lastWeek())
        }
        // Books read in the last week go to the new tracker right away.
        SyncEngine.queue(store, tracker.id)
    }
    notify("${tracker.name} linked", "Signed in as ${result.account}")
    syncNow(quiet = true)
}

/**
 * Seekquel-style pairing: gets a code, shows it ([onCode]), then polls until it's approved
 * in the tracker's app, declined, or expired. [done] gets null on success, else a message.
 */
internal fun AppViewModel.startDeviceLink(tracker: Tracker, onCode: (DeviceLink) -> Unit, done: (String?) -> Unit) {
    pairing?.cancel()
    pairing = viewModelScope.launch {
        val error = try {
            val link = io { tracker.beginDeviceLink() }
            onCode(link)
            val deadline = System.currentTimeMillis() + link.expiresInSeconds * 1000L
            var outcome: String? = "The code expired. Start again."
            while (isActive && System.currentTimeMillis() < deadline) {
                delay(link.intervalSeconds.coerceAtLeast(2) * 1000L)
                val poll = try {
                    io { tracker.pollDeviceLink(link.deviceCode) }
                } catch (e: Exception) {
                    DevicePoll.Pending // a dropped poll isn't a failure; try again
                }
                when (poll) {
                    is DevicePoll.Linked -> { saveLink(tracker, poll.result); outcome = null; break }
                    is DevicePoll.Failed -> { outcome = poll.message; break }
                    DevicePoll.Pending -> Unit
                }
            }
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: "Couldn't start linking"
        }
        done(error)
    }
}

internal fun AppViewModel.cancelDeviceLink() {
    pairing?.cancel()
    pairing = null
}

internal fun AppViewModel.unlinkTracker(tracker: Tracker) {
    viewModelScope.launch {
        io {
            SyncEngine.forgetImported(store, tracker.id)
            store.update { s ->
                s.copy(
                    services = s.services - tracker.id,
                    links = s.links.filterValues { it.service != tracker.id },
                    pending = s.pending.filterValues { it.service != tracker.id },
                )
            }
        }
        notify("${tracker.name} unlinked")
    }
}

internal fun AppViewModel.setEnabled(tracker: Tracker, enabled: Boolean) {
    viewModelScope.launch { io { store.updateService(tracker.id) { it.copy(enabled = enabled) } } }
}

internal fun AppViewModel.setVisibility(tracker: Tracker, visibility: Visibility) {
    viewModelScope.launch { io { store.updateService(tracker.id) { it.copy(visibility = visibility) } } }
}

/** Turning highlights on sends the last week's, then everything new; never older ones. */
internal fun AppViewModel.setHighlights(tracker: Tracker, on: Boolean) {
    viewModelScope.launch {
        io {
            store.updateService(tracker.id) {
                // Posts others see (Fable) start from now, so turning it on doesn't post a week of old highlights.
                val since = if (tracker.highlightsIgnoreVisibility) System.currentTimeMillis() / 1000 else lastWeek()
                it.copy(highlights = on, highlightsSince = if (on && !it.highlights) since else it.highlightsSince)
            }
        }
        if (on) syncNow(quiet = true)
    }
}

/**
 * What [tracker] would bring in, before anything goes anywhere: its books (Want to Read left out,
 * as the import does), each marked when it's already here (on CrossPoint, or brought in before).
 */
internal fun AppViewModel.previewImport(tracker: Tracker, done: (List<ImportPreview>?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io {
            runCatching {
                val svc = store.snapshot.service(tracker.id)
                val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
                val list = tracker.library(session)
                if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) }
                val s = store.snapshot
                val own = s.books.values.filter { it.origin == null || it.origin == io.github.prithirajn.readync.sync.ManualBooks.ORIGIN }
                list.filter { it.status != null && it.status != io.github.prithirajn.readync.data.ReadStatus.TO_READ }
                    .sortedByDescending { it.updatedAt }
                    .map { b ->
                        val doc = SyncEngine.importedDocument(tracker.id, b.id)
                        val already = when {
                            doc in s.books -> "Already here"
                            b.keys.any { k -> k.startsWith("hash:") && own.any { it.document == k.removePrefix("hash:") } } ||
                                own.any { o -> o.title != null && io.github.prithirajn.readync.sync.Matcher.sameBook(b.title, b.author, o.title, o.author) } -> "On CrossPoint"
                            else -> null
                        }
                        ImportPreview(b, already)
                    }
            }
        }
        r.onSuccess { done(it, null) }.onFailure { done(null, it.message ?: "Couldn't read your ${tracker.name} library") }
    }
}

/** Turns on bringing in [tracker]'s reading, leaving out the books with these ids (picked in the preview). */
internal fun AppViewModel.startImport(tracker: Tracker, leftOut: Set<String>) {
    viewModelScope.launch {
        io {
            store.update { s ->
                val k = SyncEngine.skipKey(tracker.id)
                s.copy(extras = if (leftOut.isEmpty()) s.extras - k else s.extras + (k to leftOut.joinToString("\n")))
            }
            store.updateService(tracker.id) { it.copy(importReading = true) }
        }
        notify("Bringing in your ${tracker.name} reading", if (leftOut.isEmpty()) null else "${leftOut.size} left out")
        syncNow(quiet = true)
    }
}

/** The books left out in the preview come in after all. */
internal fun AppViewModel.bringLeftOut(tracker: Tracker) {
    viewModelScope.launch {
        io { store.update { s -> s.copy(extras = s.extras - SyncEngine.skipKey(tracker.id)) } }
        syncNow(quiet = true)
    }
}

/** Several found matches checked at once (Confirm matches): each book's first sync there goes ahead. */
internal fun AppViewModel.confirmMatches(pairs: List<Pair<String, String>>) {
    viewModelScope.launch {
        io {
            for ((trackerId, document) in pairs) {
                store.snapshot.link(trackerId, document)?.takeIf { it.externalId != null }?.let { store.putLink(it.copy(confirmed = true)) }
                SyncEngine.queue(store, trackerId, listOf(document))
            }
        }
        notify("${pairs.size} match${if (pairs.size == 1) "" else "es"} confirmed", "Sending to your trackers.")
        syncNow(quiet = true)
    }
}

/** Two books that looked the same but aren't: not suggested again. */
internal fun AppViewModel.notSameBooks(a: String, b: String) {
    viewModelScope.launch {
        io {
            store.update { s ->
                val key = listOf(a, b).sorted().joinToString("|")
                val had = s.extras[NOT_SAME]?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
                s.copy(extras = s.extras + (NOT_SAME to (had + key).distinct().takeLast(300).joinToString("\n")))
            }
        }
    }
}

/** Using the app without a CrossPoint account (reading only in other apps): past the sign-in. */
internal fun AppViewModel.startWithoutCrossPoint() {
    viewModelScope.launch {
        io { store.update { s -> s.copy(extras = s.extras + (NO_CROSSPOINT to "1")) } }
        AppActions.pending.value = AppAction.ServicePage("add-source")
    }
}

/** Back to the CrossPoint sign-in (from "Sign in with CrossPoint" on the Sources page). */
internal fun AppViewModel.wantCrossPoint() {
    viewModelScope.launch { io { store.update { s -> s.copy(extras = s.extras - NO_CROSSPOINT) } } }
}

/** Brings in (or, switched off, removes) the books the user is reading on [tracker]. */
internal fun AppViewModel.setImportReading(tracker: Tracker, on: Boolean) {
    viewModelScope.launch {
        io {
            store.updateService(tracker.id) { it.copy(importReading = on) }
            if (!on) SyncEngine.forgetImported(store, tracker.id)
        }
        if (on) syncNow(quiet = true)
    }
}

internal fun AppViewModel.lastWeek(): Long = System.currentTimeMillis() / 1000 - SyncEngine.RECENT_DAYS * SyncEngine.DAY

internal fun AppViewModel.syncTracker(tracker: Tracker) {
    viewModelScope.launch {
        val queued = io { SyncEngine.queue(store, tracker.id).pending.values.count { it.service == tracker.id } }
        notify("Syncing to ${tracker.name}", if (queued == 0) "No books read in the last week" else "$queued book${if (queued == 1) "" else "s"} queued")
        syncNow(quiet = true)
    }
}

/**
 * The first-run answers kept (13 Dec; 30 Dec: as many trackers as you use), then the Nearly there
 * page. CrossPoint is one of its rows when you picked it, so its own sign-in page is gone past.
 */
internal fun AppViewModel.finishFirstRun(reads: List<String>, trackers: List<String>, shares: List<String>) {
    viewModelScope.launch {
        io {
            store.update { s ->
                s.copy(extras = s.extras + mapOf(
                    FirstRun.ASKED to "1", FirstRun.READS to reads.joinToString(","), FirstRun.TRACKER to trackers.ifEmpty { listOf("none") }.joinToString(","),
                    FirstRun.SHARES to shares.joinToString(","), FirstRun.SETUP to "1", FirstRun.TOUR to "wait", NO_CROSSPOINT to "1",
                ))
            }
        }
    }
}

/** The Nearly there page left, everything connected or not: on to the Library, and the tour. */
internal fun AppViewModel.leaveSetup() {
    viewModelScope.launch {
        io { store.update { s -> s.copy(extras = s.extras - FirstRun.SETUP + (FirstRun.SINCE to java.time.LocalDate.now().toEpochDay().toString())) } }
    }
}

/**
 * The shelves picked for your Play Books books (GooglePicksSheet): Reading and Read ones come in
 * through Google Books' library read (kept on this phone, since Google gives no progress), Want to
 * read ones are added as Want to read, Leave out ones are forgotten. Then bringing in is turned on.
 */
internal fun AppViewModel.bringInPlayBooks(tracker: Tracker, books: List<io.github.prithirajn.readync.trackers.GoogleBooksTracker.PlayBook>, picks: Map<String, io.github.prithirajn.readync.data.ReadStatus?>) {
    viewModelScope.launch {
        val ctx = getApplication<android.app.Application>()
        io {
            io.github.prithirajn.readync.trackers.PlayBooksSeen.setPicks(ctx, picks.mapValues { (_, v) -> v?.takeIf { it != io.github.prithirajn.readync.data.ReadStatus.TO_READ } })
            for (b in books) {
                if (picks[b.id] != io.github.prithirajn.readync.data.ReadStatus.TO_READ) continue
                val s = store.snapshot
                if (s.books.values.any { it.title != null && io.github.prithirajn.readync.sync.Matcher.sameBook(b.title, b.author, it.title, it.author) }) continue
                runCatching {
                    val d = ManualBooks.add(store, ManualBooks.Pick(title = b.title, author = b.author, coverUrl = b.coverUrl, status = io.github.prithirajn.readync.data.ReadStatus.TO_READ, fraction = 0.0))
                    store.update { x -> x.books[d]?.let { bk -> x.copy(books = x.books + (d to bk.copy(status = io.github.prithirajn.readync.data.ReadStatus.TO_READ, startedAt = null))) } ?: x }
                }
            }
        }
        startImport(tracker, emptySet())
    }
}

/**
 * Books that came in from Play Books uploads with Google's grey "no image" cover (before 5.25.9):
 * the cover is dropped so Readync finds a real one.
 */
internal fun AppViewModel.dropPlayBooksPlaceholders(uploadedIds: Set<String>) {
    if (uploadedIds.isEmpty()) return
    viewModelScope.launch {
        io {
            store.update { s ->
                var changed = false
                val books = s.books.mapValues { (_, b) ->
                    val c = b.coverUrl
                    if (c != null && "books.google" in c && uploadedIds.any { "id=$it" in c }) { changed = true; b.copy(coverUrl = null) } else b
                }
                if (changed) s.copy(books = books) else s
            }
        }
    }
}
