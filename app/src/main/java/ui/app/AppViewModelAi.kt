package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.counted
import io.github.prithirajn.readync.sync.sentencesBefore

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

// ---- On-device AI ----

/** The model file in use (name, size in bytes), or null when none is set up. */
internal fun AppViewModel.aiModel(): Pair<String, Long>? = io.github.prithirajn.readync.ai.LocalModel.file(getApplication<android.app.Application>())?.let { it.name to it.length() }

/** Whether the AI helpers can be offered (a model is set up). */
internal fun AppViewModel.aiReady(): Boolean = aiModel() != null

/** Copies the chosen model file into the app, then loads it once to check it works on this phone. */
internal fun AppViewModel.installModel(uri: android.net.Uri, name: String, onProgress: (Float) -> Unit, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = io {
            // The model already in use stays if the new one can't be fetched or added.
            val before = io.github.prithirajn.readync.ai.LocalModel.file(getApplication<android.app.Application>())?.path
            runCatching {
                io.github.prithirajn.readync.ai.LocalModel.install(getApplication<android.app.Application>(), uri, name) { p -> onProgress(p) }
                // Loading it now shows straight away whether this phone can run it.
                io.github.prithirajn.readync.ai.LocalModel.get(getApplication<android.app.Application>()) ?: throw IllegalStateException("The model didn't load")
                Unit
            }.exceptionOrNull()?.let { e ->
                // A new model that won't load on this phone isn't kept.
                val now = io.github.prithirajn.readync.ai.LocalModel.file(getApplication<android.app.Application>())?.path
                if (now != null && now != before) io.github.prithirajn.readync.ai.LocalModel.remove(getApplication<android.app.Application>())
                e.message ?: "That model can't run on this phone"
            }
        }
        if (error == null) notify("On-device AI is ready", name) else notify("Couldn't use that model", error, error = true)
        done(error)
    }
}

/**
 * Downloads a ready-made model into the app in the background (it carries on while you use the
 * rest of the app, with a notification), then loads it once to check it works on this phone.
 */
internal fun AppViewModel.downloadModel(choice: io.github.prithirajn.readync.ai.LocalModel.Choice) =
    io.github.prithirajn.readync.ai.ModelDownload.start(getApplication<android.app.Application>(), choice)

internal fun AppViewModel.removeModel(done: () -> Unit = {}) {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.ai.LocalModel.remove(getApplication<android.app.Application>()) }
        notify("On-device AI removed")
        done()
    }
}

/** Runs [block] with the model off the main thread; [done] gets its answer, or why there's none. */
internal fun <T> AppViewModel.withModel(none: String, block: (io.github.prithirajn.readync.ai.TextModel) -> T?, done: (T?, String?) -> Unit) {
    viewModelScope.launch {
        val result: Pair<T?, String?> = io {
            val m = runCatching { io.github.prithirajn.readync.ai.Ai.model() }.getOrNull()
            if (m == null) {
                Pair<T?, String?>(null, "Set up a model under Sync → On-device AI first")
            } else {
                val r = runCatching { block(m) }
                val v = r.getOrNull()
                if (v != null) Pair<T?, String?>(v, null)
                else Pair<T?, String?>(null, r.exceptionOrNull()?.message?.let { "The model couldn't answer ($it)" } ?: none)
            }
        }
        done(result.first, result.second)
    }
}

/** The AI's pick for a book the rules couldn't match on [trackerId], when there is one (not dismissed). */
internal fun AppViewModel.aiSuggestion(trackerId: String, document: String): io.github.prithirajn.readync.data.AiSuggestion? =
    store.snapshot.aiSuggestions[io.github.prithirajn.readync.data.Link.key(trackerId, document)]?.takeIf { it.id.isNotEmpty() }

internal fun AppViewModel.acceptSuggestion(tracker: Tracker, document: String) {
    val key = io.github.prithirajn.readync.data.Link.key(tracker.id, document)
    val sug = store.snapshot.aiSuggestions[key]?.takeIf { it.id.isNotEmpty() } ?: return
    linkBook(tracker, document, RemoteBook(sug.id, sug.title, sug.author, uuid = sug.uuid, coverUrl = sug.coverUrl))
}

/** Not that one: hidden, and not suggested again for this book on this tracker. */
internal fun AppViewModel.dismissSuggestion(trackerId: String, document: String) {
    val key = io.github.prithirajn.readync.data.Link.key(trackerId, document)
    viewModelScope.launch {
        io { store.update { s -> s.copy(aiSuggestions = s.aiSuggestions + (key to io.github.prithirajn.readync.data.AiSuggestion("", "", null))) } }
    }
}

/** A tidied description and a two-sentence one, to choose from. */
internal fun AppViewModel.aiDescriptions(document: String, done: (Pair<String?, String?>?, String?) -> Unit) {
    val b = store.snapshot.books[document]
    val text = b?.description ?: run { done(null, "This book has no description"); return }
    withModel("The model couldn't tidy this description", { m ->
        val tidy = io.github.prithirajn.readync.ai.Assistant.tidyDescription(m, text)
        val short = io.github.prithirajn.readync.ai.Assistant.shortDescription(m, b.displayTitle, text)
        if (tidy == null && short == null) null else tidy to short
    }, done)
}

/** Uses [text] as the book's description (shown here, and sent when adding the book to a tracker). */
internal fun AppViewModel.useDescription(document: String, text: String, how: String) {
    viewModelScope.launch {
        io { store.update { s -> s.books[document]?.let { b -> s.copy(books = s.books + (document to b.copy(description = text, descriptionSource = how))) } ?: s } }
    }
}

internal fun AppViewModel.aiSummarizeHighlights(document: String, done: (io.github.prithirajn.readync.ai.Assistant.HighlightSummary?, String?) -> Unit) {
    val b = store.snapshot.books[document] ?: return
    val clips = io.github.prithirajn.readync.sync.Highlights.forBook(store.snapshot, document).map { it.clip }.sortedBy { it.percent ?: 0.0 }
    withModel("The model couldn't summarise these highlights", { m -> io.github.prithirajn.readync.ai.Assistant.summarizeHighlights(m, b, clips) }, done)
}

internal fun AppViewModel.aiExpandNote(document: String, quote: String, note: String, done: (String?, String?) -> Unit) {
    val title = store.snapshot.books[document]?.displayTitle ?: "this book"
    withModel("The model couldn't write that out", { m -> io.github.prithirajn.readync.ai.Assistant.expandNote(m, title, quote, note) }, done)
}

internal fun AppViewModel.aiDraftReview(document: String, rating: Double?, done: (String?, String?) -> Unit) {
    val b = store.snapshot.books[document] ?: return
    val clips = io.github.prithirajn.readync.sync.Highlights.forBook(store.snapshot, document).map { it.clip }.sortedBy { it.percent ?: 0.0 }
    // Your own recent reviews of other books, for your voice.
    val mine = store.snapshot.books.values.filter { it.document != document && !it.review.isNullOrBlank() }.sortedByDescending { it.finishedAt ?: it.timestamp }.mapNotNull { it.review }
    withModel("The model couldn't draft a review", { m -> io.github.prithirajn.readync.ai.Assistant.draftReview(m, b, rating, clips, mine) }, done)
}

internal fun AppViewModel.aiFindPassage(pageText: String, hint: String, done: (String?, String?) -> Unit) =
    withModel("Couldn't find that passage on the page", { m -> io.github.prithirajn.readync.ai.Assistant.findPassage(m, pageText, hint) }, done)

internal fun AppViewModel.aiCleanScan(text: String, done: (String?, String?) -> Unit) =
    withModel("The model couldn't clean this up without changing the words", { m -> io.github.prithirajn.readync.ai.Assistant.cleanScan(m, text) }, done)

/** Which sentences of a review give the story away (indexes into its sentences); empty when none. */
internal fun AppViewModel.aiSpoilers(document: String, review: String, done: (List<Int>?, String?) -> Unit) {
    val title = store.snapshot.books[document]?.displayTitle ?: "this book"
    withModel("The model couldn't check this review", { m -> io.github.prithirajn.readync.ai.Assistant.spoilerSentences(m, title, review) }, done)
}

/** A messy file title and author, as a clean title, author and series. */
internal fun AppViewModel.aiTidyTitle(title: String, author: String, done: (io.github.prithirajn.readync.ai.Assistant.CleanTitle?, String?) -> Unit) =
    withModel("Nothing to tidy, or the model's answer added words that weren't there", { m ->
        io.github.prithirajn.readync.ai.Assistant.tidyTitle(m, title, author.ifBlank { null })
    }, done)

/** Where you were in a book you're coming back to: the pages before your place (from the app's copy) and your highlights so far. */
/** The food in a book, from the app's copy (up to where you are, so nothing ahead is given away). */
internal fun AppViewModel.aiFoods(document: String, done: (String?, String?) -> Unit) {
    val b = store.snapshot.books[document] ?: return
    val app = getApplication<android.app.Application>()
    val upTo = if (b.status == io.github.prithirajn.readync.data.ReadStatus.FINISHED) 1.0 else b.percentage
    withModel("The model couldn't find the food", { m ->
        val food = Regex("(?i)\\b(ate|eat|eating|dinner|supper|breakfast|lunch|feast|stew|soup|bread|cake|pie|tea|coffee|wine|ale|roast|cooked|cooking|kitchen|meal|curry|rice|biryani|dal|fish|meat|cheese|honey|sweets?|pudding|biscuits?|spices?)\\b")
        val passages = io.github.prithirajn.readync.source.BookCopies.sentencesMatching(app, document, food, upTo, 70)
        io.github.prithirajn.readync.ai.Assistant.foods(m, b, passages)
    }, done)
}

internal fun AppViewModel.aiCatchUp(document: String, done: (String?, String?) -> Unit) {
    val b = store.snapshot.books[document] ?: return
    val clips = io.github.prithirajn.readync.sync.Highlights.forBook(store.snapshot, document).map { it.clip }
    val days = b.timestamp.takeIf { it > 0 }?.let { ((System.currentTimeMillis() / 1000 - it) / 86_400).toInt() }
    val app = getApplication<android.app.Application>()
    withModel("The model couldn't put that together", { m ->
        // The pages just before your place, from the app's copy of the book when it has one.
        val before = runCatching { io.github.prithirajn.readync.source.BookCopies.textBefore(app, document, b.percentage, (m.readChars * 0.7).toInt()) }.getOrNull()
        io.github.prithirajn.readync.ai.Assistant.catchUp(m, b, clips, days, before?.first, before?.second)
    }, done)
}

/**
 * Who or what [term] is in a book, from only what comes before where you are: your highlights
 * and notes up to your place, and (when the book's EPUB is on this phone) the sentences that
 * mention it in the chapters you've read. So nothing ahead is given away.
 */
internal fun AppViewModel.aiWhoIs(document: String, term: String, done: (String?, String?) -> Unit) {
    val st = store.snapshot
    val b = st.books[document] ?: return
    val t = term.trim()
    if (t.length < 2) { done(null, "Type a name or a word from the book"); return }
    val clips = io.github.prithirajn.readync.sync.Highlights.forBook(st, document).map { it.clip }
        .filter { (it.percent ?: 0.0) <= b.percentage + 0.005 }
    viewModelScope.launch {
        val app = getApplication<android.app.Application>()
        // From the app's copy of the book first, else KOReader's file on this phone.
        val passages = io {
            runCatching { io.github.prithirajn.readync.source.BookCopies.mentionsBefore(app, document, t, b.percentage) }.getOrDefault(emptyList())
                .ifEmpty { runCatching { SyncEngine(store).sentencesBefore(st, document, t, b.percentage) }.getOrDefault(emptyList()) }
        }
        withModel("The model couldn't answer that", { m -> io.github.prithirajn.readync.ai.Assistant.whoIs(m, b, t, clips, passages) }, done)
    }
}

/**
 * A timed reading session from the reading timer: its minutes and pages go into the day's
 * reading (and your streak), and the book moves to the page you stopped on.
 */
internal fun AppViewModel.logTimedSession(document: String, minutes: Int, startPage: Int, endPage: Int, done: (String?) -> Unit) {
    val st = store.snapshot
    val b = st.books[document] ?: run { done("That book isn't here any more"); return }
    val pages = (endPage - startPage).coerceAtLeast(0)
    viewModelScope.launch {
        io {
            val day = java.time.LocalDate.now().toString()
            store.update { s ->
                val days = s.readingDays[document].orEmpty()
                val prev = days[day]
                val next = io.github.prithirajn.readync.data.ReadDay(
                    pages = ((prev?.pages ?: 0) + pages).takeIf { it > 0 },
                    minutes = ((prev?.minutes ?: 0) + minutes).takeIf { it > 0 },
                    reached = b.pageCount?.takeIf { it > 0 && endPage > 0 }?.let { (endPage.toDouble() / it).coerceIn(0.0, 1.0) } ?: prev?.reached,
                    source = "timer",
                )
                s.copy(
                    readingDays = s.readingDays + (document to (days + (day to next))),
                    pagesByDay = if (pages > 0) s.pagesByDay + (day to ((s.pagesByDay[day] ?: 0) + pages)) else s.pagesByDay,
                )
            }
        }
        val moved = endPage > startPage && endPage > 0
        when {
            !moved -> { notify("Session saved", "$minutes min"); done(null) }
            ManualBooks.isManual(b) -> setPage(document, endPage) { e -> done(e) }
            b.pageCount != null -> overrideProgress(document, null, endPage, null) { e -> done(e) }
            else -> { notify("Session saved", "$minutes min, $pages pages"); done(null) }
        }
    }
}

/** This month in reading, as a few sentences to share. */
internal fun AppViewModel.aiMonthRecap(done: (String?, String?) -> Unit) {
    val s = store.snapshot.counted()
    val m0 = io.github.prithirajn.readync.sync.Shelves.month()
    fun inMonth(t: Long?) = t != null && t > 0 && io.github.prithirajn.readync.sync.Shelves.month(t * 1000) == m0
    // Books brought in from a history count too (held only means they aren't sent to trackers).
    val books = s.books.values.toList()
    val finished = books.filter { it.status == ReadStatus.FINISHED && inMonth(it.finishDay) }
    val reading = books.filter { it.status == ReadStatus.READING && inMonth(it.timestamp) }.sortedByDescending { it.timestamp }
    val pages = io.github.prithirajn.readync.sync.Shelves.pagesThisMonth(s, null)
    val highlights = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips).filter { it.id !in s.clipHidden && inMonth(it.createdAt) }.distinctBy { it.id }.size
    withModel("The model couldn't write a recap that kept to your numbers", { m ->
        io.github.prithirajn.readync.ai.Assistant.monthRecap(m, io.github.prithirajn.readync.sync.Shelves.monthName(), finished, reading, pages, highlights)
    }, done)
}

/** Up to three books from your to-read and paused shelves, fitting what you've loved lately. */
internal fun AppViewModel.aiNextReads(done: (List<io.github.prithirajn.readync.ai.Assistant.NextRead>?, String?) -> Unit) {
    val books = store.snapshot.books.values
    val candidates = books.filter { it.status == ReadStatus.TO_READ || it.status == ReadStatus.PAUSED }
        .sortedByDescending { it.timestamp }
    if (candidates.isEmpty()) { done(null, "Nothing on your to-read or paused shelves to choose from"); return }
    val loved = books.filter { it.status == ReadStatus.FINISHED && (it.rating ?: 0.0) >= 4.0 }
        .sortedByDescending { it.finishedAt ?: it.timestamp }
        .ifEmpty { books.filter { it.status == ReadStatus.FINISHED }.sortedByDescending { it.finishedAt ?: it.timestamp }.take(5) }
    withModel("The model couldn't pick from your shelves", { m -> io.github.prithirajn.readync.ai.Assistant.nextReads(m, candidates, loved) }, done)
}

/** An answer about your reading, from your library and highlights, worked out on the phone. */
internal fun AppViewModel.aiAsk(question: String, done: (String?, String?) -> Unit) {
    val s = store.snapshot
    val clips = (s.cpClips + s.paperClips + s.kindleClips + s.libbyClips + s.hooplaClips + s.everandClips + s.moonClips + s.historyClips + s.koClips).filter { it.id !in s.clipHidden }.distinctBy { it.id }
    withModel("The model couldn't answer that", { m -> io.github.prithirajn.readync.ai.Assistant.ask(m, question, s.books.values, clips) }, done)
}

internal fun AppViewModel.linkBook(tracker: Tracker, document: String, book: RemoteBook) {
    viewModelScope.launch {
        val error = try {
            io {
                // A match chosen now replaces any AI suggestion for it.
                store.update { s -> s.copy(aiSuggestions = s.aiSuggestions - io.github.prithirajn.readync.data.Link.key(tracker.id, document)) }
                if (tracker.matchesByDocument) {
                    // Seekquel keeps the book under CrossPoint's id: tell it which book that is.
                    val svc = store.snapshot.service(tracker.id)
                    val session = Session(svc.credential).also { it.visibility = svc.visibility }
                    val b = store.snapshot.books[document]
                    tracker.linkToBook(session, document, b?.title, b?.author, book, b?.percent ?: 0)
                    if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) }
                    store.putLink(
                        SyncEngine.linkFor(tracker.id, document, book, LinkSource.MANUAL).copy(externalId = document, externalUuid = book.id)
                    )
                } else {
                    store.putLink(SyncEngine.linkFor(tracker.id, document, book, LinkSource.MANUAL))
                }
                SyncEngine.queue(store, tracker.id, listOf(document))
                runCatching { SyncEngine.propagateMatch(store, document, tracker.id, book) }
            }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't link the book"
        }
        if (error == null) {
            notify("Linked on ${tracker.name}", book.title)
            syncNow(quiet = true)
        } else {
            notify("${tracker.name}: couldn't link", error, error = true)
        }
    }
}

internal fun AppViewModel.neverSync(tracker: Tracker, document: String) {
    viewModelScope.launch {
        val before = store.snapshot
        notifyUndo("Won't sync to ${tracker.name}", before, document)
        io {
            store.update { s ->
                // The match is kept (only paused), so Sync again picks the same book back up.
                val old = s.link(tracker.id, document)
                val link = (old ?: Link(tracker.id, document, null)).copy(source = LinkSource.NONE, note = "Not synced",
                    updatedAt = System.currentTimeMillis())
                s.copy(links = s.links + (link.key to link), pending = s.pending - link.key)
            }
        }
    }
}

internal fun AppViewModel.resetLink(tracker: Tracker, document: String) {
    viewModelScope.launch {
        io {
            store.update { s ->
                val old = s.link(tracker.id, document)
                // A book it was matched to before stays matched; with none, it's matched afresh.
                if (old?.externalId != null) s.copy(links = s.links + (old.key to old.copy(source = LinkSource.MANUAL, note = null)))
                else s.copy(links = s.links - Link.key(tracker.id, document))
            }
            SyncEngine.queue(store, tracker.id, listOf(document))
        }
        syncNow(quiet = true)
    }
}
