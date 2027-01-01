package io.github.prithirajn.readync.ui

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

/** The least time between background changes reaching the screens. */
private const val GAP_MS = 120L

class AppViewModel(app: Application) : AndroidViewModel(app) {
    internal val store = (app as ReadyncApp).store

    internal val _state = MutableStateFlow(store.snapshot)
    val state: StateFlow<Snapshot> = _state

    /** A short message shown as a toast. */
    val toast = MutableStateFlow<Toast?>(null)

    /**
     * Every job the screens start runs here (it stands in for the usual viewModelScope, cancelled
     * with the screen the same way): an error that escapes one is written to the sync log and shown
     * as a short message instead of closing the app.
     */
    val viewModelScope: kotlinx.coroutines.CoroutineScope by lazy {
        kotlinx.coroutines.CoroutineScope(baseScope().coroutineContext + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            runCatching { store.log(null, "Something went wrong: ${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""}", error = true) }
            toast.value = Toast("Something went wrong", e.message?.take(160), error = true)
        })
    }

    /** A message at the bottom; [onUndo] adds an Undo button that reverses what was just done. */
    data class Toast(
        val title: String,
        val detail: String? = null,
        val error: Boolean = false,
        val id: Long = System.nanoTime(),
        val onUndo: (() -> Unit)? = null,
    )

    /**
     * New state for the screens. A change you make (on the screen's thread) shows at once; changes
     * pouring in from a sync or a background job are passed on at most every [GAP_MS], the newest
     * each time, so the whole screen isn't redrawn dozens of times a second while it scrolls.
     */
    internal val main = android.os.Handler(android.os.Looper.getMainLooper())
    internal val latest = java.util.concurrent.atomic.AtomicReference<Snapshot?>(null)
    internal val queued = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastEmit = 0L
    internal val emit = Runnable {
        queued.set(false)
        lastEmit = android.os.SystemClock.uptimeMillis()
        latest.getAndSet(null)?.let { _state.value = it }
    }

    internal val listener: (Snapshot) -> Unit = { s ->
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            latest.set(null)
            main.removeCallbacks(emit); queued.set(false)
            lastEmit = android.os.SystemClock.uptimeMillis()
            _state.value = s
        } else {
            latest.set(s)
            if (queued.compareAndSet(false, true)) {
                val wait = (lastEmit + GAP_MS - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
                main.postDelayed(emit, wait)
            }
        }
    }

    init {
        store.addListener(listener)
        store.update { Shelves.recordPages(it) }
        // Manga and comic volumes take the trackers' names (also for ones added before this was done).
        viewModelScope.launch { io { runCatching { SyncEngine.adoptTrackerNames(store) } } }
    }

    override fun onCleared() {
        main.removeCallbacks(emit)
        store.removeListener(listener)
    }

    fun notify(title: String, detail: String? = null, error: Boolean = false) {
        toast.value = Toast(title, detail, error)
    }

    /**
     * Shows [title] with Undo: puts back the book [document], its matches and queued updates
     * as they were in [before].
     */
    internal fun notifyUndo(title: String, before: Snapshot, document: String, extra: (() -> Unit)? = null) {
        toast.value = Toast(title, onUndo = {
            viewModelScope.launch {
                io {
                    extra?.invoke()
                    store.update { s ->
                        s.copy(
                            books = s.books + before.books.filterKeys { it == document },
                            links = s.links.filterValues { it.document != document } + before.links.filterValues { it.document == document },
                            pending = s.pending + before.pending.filterValues { it.document == document },
                            paperClips = (s.paperClips + before.paperClips.filter { it.document == document }).distinctBy { it.id },
                        )
                    }
                }
                notify("Undone")
            }
        })
    }

    // ---- what each tracker says ----

    /** One tracker's view of a book: what it shows now (when it can be read) and what was sent. */
    data class TrackerView(val tracker: Tracker, val link: Link?, val remote: RemoteState?, val error: String?)

    /** What an imported file turned out to be: reading data (merged in) or a full backup (needs its password). */
    sealed class Incoming {
        data class Data(val read: io.github.prithirajn.readync.sync.AccountData.Read) : Incoming()
        object FullBackup : Incoming()
        /** A backup made on a schedule (11 Dec): sealed in pieces, opened with its password. */
        object SealedBackup : Incoming()
    }

    // ---- physical books, tracked by hand (sync/ManualBooks) ----

    /**
     * A book to add, from the user's Hardcover or Seekquel: [shelf] names the shelf it's on
     * there ("Reading", "Want to Read"), or null for a catalog search hit.
     */
    data class AddCandidate(
        /** Null for a book found on Open Library, or on Goodreads when it isn't linked (by ISBN): added without a match. */
        val tracker: Tracker?,
        val book: RemoteBook,
        val shelf: String?,
        val fraction: Double? = null,
        val status: ReadStatus? = null,
        /** Where it was found, when that isn't [tracker]. */
        val found: String? = null,
    ) {
        val from: String get() = tracker?.name ?: found ?: "Open Library"
    }

    /**
     * With an empty [query]: what's on your Hardcover and Seekquel shelves. Otherwise those
     * shelves filtered by the query first, then both catalogs.
     */
    /** Shelves fetched for Add a book, kept a few minutes so each search doesn't download them again. */
    internal val shelfCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<AddCandidate>>>()

    // ---- For parts of the app outside the public code ----

    internal val appStore get() = store

    // ---- adding a book to trackers that don't have it (sync/AddToTracker) ----

    internal val detailsCache = HashMap<String, io.github.prithirajn.readync.source.BookDetails>()

    /** A series as a catalogue knows it: its name, a cover, where it was found, and whether it's a comic. */
    data class SeriesHit(val name: String, val coverUrl: String?, val source: String, val comic: Boolean?)

    internal val coversLooking = java.util.Collections.synchronizedSet(HashSet<String>())

    internal var pendingKoKey: Pair<String, String>? = null

    /** What "Match chapters" shows: the audiobook's tracks, the book's chapters (from its EPUB), and how they're matched now. */
    data class ChapterLinker(
        val tracks: io.github.prithirajn.readync.trackers.Anchors.Tracks,
        val headings: List<io.github.prithirajn.readync.source.EpubText.Heading>,
        val map: io.github.prithirajn.readync.trackers.Anchors.ChapterMap?,
    )

    internal var pairing: Job? = null

    /** One book a source would bring in, for the preview: whether it's already here (and as what). */
    data class ImportPreview(val book: io.github.prithirajn.readync.trackers.LibraryBook, val already: String?)

    /** Looks up a book's description (and a missing cover) the first time its sheet opens. */
    // ---- the book menu: fixes saved on crosspoint-sync (see sync/BookEditor) ----

    internal val editor get() = BookEditor(store)

}

/** Extras key: the app is used without a CrossPoint account ("1"). */
const val NO_CROSSPOINT = "noCrossPoint"

/** Extras key: pairs of books you said aren't the same ("docA|docB", one per line). */
const val NOT_SAME = "notSame"

/** The lifecycle's own scope for this view model ([AppViewModel.viewModelScope] adds error handling to it). */
private fun androidx.lifecycle.ViewModel.baseScope(): kotlinx.coroutines.CoroutineScope = viewModelScope
