package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.findOnKosync
import io.github.prithirajn.readync.sync.copyBooksFromKoSsh
import io.github.prithirajn.readync.sync.pullLibrera
import io.github.prithirajn.readync.sync.pullKoboFile
import io.github.prithirajn.readync.sync.pullAudible
import io.github.prithirajn.readync.sync.pullCpBookmarks
import io.github.prithirajn.readync.sync.pullEverand
import io.github.prithirajn.readync.sync.pullHoopla
import io.github.prithirajn.readync.sync.pullKindle
import io.github.prithirajn.readync.sync.pullKoHighlights
import io.github.prithirajn.readync.sync.pullLibby
import io.github.prithirajn.readync.sync.pullManga
import io.github.prithirajn.readync.sync.pollMihonSend
import io.github.prithirajn.readync.sync.pushToKoSsh
import io.github.prithirajn.readync.sync.volumesFor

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

// ---- reading data, without sign-ins ----

internal fun AppViewModel.exportAccountData(uri: android.net.Uri, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = try {
            io {
                val bytes = io.github.prithirajn.readync.sync.AccountData.export(
                    store.snapshot, io.github.prithirajn.readync.BuildConfig.VERSION_NAME, io.github.prithirajn.readync.BuildConfig.VERSION_CODE,
                )
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Couldn't write the file")
            }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't save your reading data"
        }
        if (error == null) notify("Reading data saved", "No sign-ins in it, but it has your reading and highlights: keep it private.")
        else notify("Couldn't save", error, error = true)
        done(error)
    }
}

internal fun AppViewModel.readIncoming(uri: android.net.Uri, done: (Incoming?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val r = io {
                val cr = getApplication<Application>().contentResolver
                // A scheduled backup can be large: only its start is read to tell it apart.
                val head = cr.openInputStream(uri)?.use { i -> ByteArray(8).also { b -> var n = 0; while (n < 8) { val r = i.read(b, n, 8 - n); if (r < 0) break; n += r } } }
                    ?: throw IllegalStateException("Couldn't read the file")
                if (io.github.prithirajn.readync.sync.Vault.looksSealed(head)) return@io Incoming.SealedBackup
                val bytes = cr.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Couldn't read the file")
                val format = runCatching { org.json.JSONObject(String(bytes)).optString("format") }.getOrDefault("")
                if (format == "tracker-sync-backup") Incoming.FullBackup
                else Incoming.Data(io.github.prithirajn.readync.sync.AccountData.read(bytes))
            }
            done(r, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't read that file")
        }
    }
}

internal fun AppViewModel.mergeAccountData(read: io.github.prithirajn.readync.sync.AccountData.Read, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            var m: io.github.prithirajn.readync.sync.AccountData.Merged? = null
            io { store.update { s -> io.github.prithirajn.readync.sync.AccountData.merge(s, read.incoming).also { m = it }.snapshot } }
            val r = m
            notify(
                "Reading data brought in",
                if (r == null) null else listOf(
                    "${r.added} book${if (r.added == 1) "" else "s"} added",
                    "${r.updated} updated",
                    "${r.highlights} highlight${if (r.highlights == 1) "" else "s"}",
                ).joinToString(", ") + ". Nothing was sent to your trackers.",
            )
            done(null)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't bring it in")
        }
    }
}

// ---- reading history from elsewhere ----

/**
 * A history file read and matched against the library, not brought in yet: a Goodreads,
 * StoryGraph or Hardcover export (or any CSV with title and author columns), KOReader's
 * statistics.sqlite3, or a ZIP holding one.
 */
internal fun AppViewModel.readHistoryFile(uri: android.net.Uri, done: (io.github.prithirajn.readync.sync.HistoryImport.Plan?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val plan = io {
                val app = getApplication<Application>()
                val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(chunk); if (n < 0) break
                        buf.write(chunk, 0, n)
                        if (buf.size() > 50L * 1024 * 1024) throw IllegalStateException("That file is over 50 MB")
                    }
                    buf.toByteArray()
                } ?: throw IllegalStateException("Couldn't read the file")
                val (source, entries, byAi) = historyEntries(bytes)
                if (entries.isEmpty()) throw IllegalStateException(
                    if (source.id == io.github.prithirajn.readync.sync.HistoryImport.KINDLE.id) "No highlights found in that file"
                    else if (aiReady()) "No books found in that file: not even the on-device AI could tell which column is the title"
                    else "No books found in that file. If it's a CSV with unusual column names, set up the on-device AI (the gear on Sync › On-device AI) and it can work them out",
                )
                io.github.prithirajn.readync.sync.HistoryImport.plan(store.snapshot, source, entries).copy(columnsByAi = byAi)
            }
            done(plan, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't read that file")
        }
    }
}

internal fun AppViewModel.historyEntries(bytes: ByteArray): Triple<io.github.prithirajn.readync.sync.HistoryImport.Source, List<io.github.prithirajn.readync.sync.HistoryImport.Entry>, List<Pair<String, String>>> {
    val HI = io.github.prithirajn.readync.sync.HistoryImport
    fun ko(b: ByteArray) = Triple(HI.KOREADER, HI.fromKoreader(koreaderBooks(b)), emptyList<Pair<String, String>>())
    val sqlite = "SQLite format 3".toByteArray()
    fun isSqlite(b: ByteArray) = b.size > 16 && b.copyOfRange(0, sqlite.size).contentEquals(sqlite)
    if (isSqlite(bytes)) return ko(bytes)
    // A Kindle's "My Clippings.txt" (UTF-8, or UTF-16 once Windows' Notepad has saved it).
    val plain = if (bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) String(bytes, Charsets.UTF_16) else String(bytes, Charsets.UTF_8)
    val KC = io.github.prithirajn.readync.sync.KindleClippings
    if (KC.looksLike(plain)) return Triple(HI.KINDLE, KC.read(plain), emptyList())
    if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
        // A ZIP: KOReader's statistics database inside it, else a CSV export.
        var csv: ByteArray? = null
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.lowercase()
                if (name.endsWith(".sqlite3") || name.endsWith(".sqlite") || name.endsWith(".db")) {
                    val inner = zip.readBytes()
                    if (isSqlite(inner)) return ko(inner)
                } else if (name.endsWith(".csv") && csv == null) csv = zip.readBytes()
            }
        }
        csv?.let { return csvHistory(String(it, Charsets.UTF_8)) }
        throw IllegalStateException("No KOReader statistics or CSV export in that ZIP")
    }
    return csvHistory(String(bytes, Charsets.UTF_8))
}

/**
 * A CSV export read by its column names; when those don't say enough (another app's export,
 * a spreadsheet of your own), the on-device model, if set up, works out which column is which
 * from the header and a few rows, and only what the file's values bear out is used. Returns
 * the columns the model added, to show before anything's brought in.
 */
internal fun AppViewModel.csvHistory(text: String): Triple<io.github.prithirajn.readync.sync.HistoryImport.Source, List<io.github.prithirajn.readync.sync.HistoryImport.Entry>, List<Pair<String, String>>> {
    val HI = io.github.prithirajn.readync.sync.HistoryImport
    val (header, sample) = HI.preview(text, 6)
    val known = HI.columns(header)
    if (!HI.needsHelp(known)) return HI.fromCsv(text, cols = known).let { Triple(it.first, it.second, emptyList()) }
    val model = runCatching { io.github.prithirajn.readync.ai.Ai.model() }.getOrNull()
    val suggested = model?.let { m -> runCatching { io.github.prithirajn.readync.ai.Assistant.csvColumns(m, header, sample) }.getOrNull() }
    val cols = if (suggested == null) known else HI.checkColumns(known, suggested, header, sample)
    val added = cols.filterKeys { it !in known }.map { (f, c) -> f.label to (header.getOrNull(c) ?: "column ${c + 1}") }
    val (source, entries) = HI.fromCsv(text, cols = cols)
    return Triple(source, entries, added)
}

/** The books in KOReader's statistics database (settings/statistics.sqlite3), with pages read and first and last read. */
internal fun AppViewModel.koreaderBooks(bytes: ByteArray): List<io.github.prithirajn.readync.sync.HistoryImport.KoBook> {
    val file = java.io.File(getApplication<Application>().cacheDir, "koreader-stats-${System.nanoTime()}.sqlite3")
    file.writeBytes(bytes)
    try {
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
        try {
            val withPages = """SELECT b.title, b.authors, COALESCE(NULLIF(b.pages, 0), MAX(p.total_pages)), b.total_read_pages,
                                      MIN(p.start_time), COALESCE(MAX(p.start_time), b.last_open), b.id
                               FROM book b LEFT JOIN page_stat_data p ON p.id_book = b.id GROUP BY b.id"""
            val plain = "SELECT title, authors, pages, total_read_pages, NULL, last_open, id FROM book"
            // Day by day: pages turned and minutes spent on each book each day, in this phone's time zone.
            val perDay = HashMap<Long, MutableMap<String, io.github.prithirajn.readync.data.ReadDay>>()
            runCatching {
                db.rawQuery(
                    """SELECT id_book, date(start_time, 'unixepoch', 'localtime') AS d, COUNT(DISTINCT page), SUM(duration)
                       FROM page_stat_data WHERE start_time > 0 GROUP BY id_book, d""", null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val day = if (c.isNull(1)) continue else c.getString(1)
                        val minutes = Math.round(c.getLong(3) / 60.0).toInt()
                        perDay.getOrPut(c.getLong(0)) { HashMap() }[day] = io.github.prithirajn.readync.data.ReadDay(
                            pages = c.getInt(2).takeIf { it > 0 }, minutes = minutes.takeIf { it > 0 }, source = "KOReader",
                        )
                    }
                }
            }
            val cursor = runCatching { db.rawQuery(withPages, null) }.getOrNull()
                ?: runCatching { db.rawQuery(plain, null) }.getOrNull()
                ?: throw IllegalStateException("That database doesn't have KOReader's reading statistics")
            val out = ArrayList<io.github.prithirajn.readync.sync.HistoryImport.KoBook>()
            cursor.use { c ->
                while (c.moveToNext()) {
                    fun intAt(i: Int) = if (c.isNull(i)) null else c.getLong(i)
                    val title = if (c.isNull(0)) null else c.getString(0)
                    if (title.isNullOrBlank()) continue
                    out += io.github.prithirajn.readync.sync.HistoryImport.KoBook(
                        title = title,
                        authors = if (c.isNull(1)) null else c.getString(1),
                        pages = intAt(2)?.toInt(),
                        readPages = intAt(3)?.toInt(),
                        firstRead = intAt(4)?.takeIf { it > 0 },
                        lastRead = intAt(5)?.takeIf { it > 0 },
                        days = intAt(6)?.let { perDay[it] } ?: emptyMap(),
                    )
                }
            }
            return out
        } finally {
            db.close()
        }
    } finally {
        file.delete()
    }
}

/** The linked trackers whose whole history can be read straight from them. */
internal fun AppViewModel.historyTrackers(): List<io.github.prithirajn.readync.trackers.Tracker> =
    listOf(io.github.prithirajn.readync.trackers.HardcoverTracker, io.github.prithirajn.readync.trackers.SeekquelTracker)
        .filter { store.snapshot.service(it.id).linked }

internal fun AppViewModel.readHistoryFrom(tracker: io.github.prithirajn.readync.trackers.Tracker, done: (io.github.prithirajn.readync.sync.HistoryImport.Plan?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val plan = io {
                val svc = store.snapshot.service(tracker.id)
                val session = io.github.prithirajn.readync.trackers.Session(svc.credential)
                val items = when (tracker) {
                    io.github.prithirajn.readync.trackers.HardcoverTracker -> io.github.prithirajn.readync.trackers.HardcoverTracker.history(session)
                    // With your Seekquel account signed in: reviews, your notebook and every reading day too.
                    io.github.prithirajn.readync.trackers.SeekquelTracker -> io.github.prithirajn.readync.trackers.SeekquelTracker.history(session)
                    else -> tracker.library(session)
                }
                // A sign-in renewed on the way (BookOrbit, Audiobookshelf) is kept.
                if (session.changed) store.updateService(tracker.id) { it.copy(credential = session.encode()) }
                if (items.isEmpty()) throw IllegalStateException("No books on your ${tracker.name} shelves")
                // Books this app brought in from that tracker already are part of it: not matched again.
                io.github.prithirajn.readync.sync.HistoryImport.plan(
                    store.snapshot,
                    io.github.prithirajn.readync.sync.HistoryImport.Source(tracker.id, tracker.name),
                    io.github.prithirajn.readync.sync.HistoryImport.fromLibrary(items),
                )
            }
            done(plan, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't read your ${tracker.name} shelves")
        }
    }
}

internal fun AppViewModel.applyHistory(plan: io.github.prithirajn.readync.sync.HistoryImport.Plan, withWantToRead: Boolean, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            var r: io.github.prithirajn.readync.sync.HistoryImport.Result? = null
            io { store.update { s -> io.github.prithirajn.readync.sync.HistoryImport.apply(s, plan, withWantToRead).also { r = it }.snapshot } }
            val res = r
            if (res != null) {
                store.log(null, "Brought in ${plan.source.name} history: ${res.added} new, ${res.filled} filled in")
                notify(
                    "${plan.source.name} history brought in",
                    listOfNotNull(
                        "${res.added} book${if (res.added == 1) "" else "s"} added",
                        "${res.filled} filled in",
                        res.highlights.takeIf { it > 0 }?.let { "$it highlight${if (it == 1) "" else "s"}" },
                        res.days.takeIf { it > 0 }?.let { "$it reading day${if (it == 1) "" else "s"}" },
                    ).joinToString(", ") + ". Nothing was sent to your trackers.",
                )
            }
            done(null)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't bring it in")
        }
    }
}

internal suspend fun <T> AppViewModel.io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

// ---- crosspoint-sync account ----

internal fun AppViewModel.signIn(server: String, username: String, password: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = try {
            io {
                val base = CrossPointClient.resolveServer(server)
                val account = Account(base, username.trim(), CrossPointClient.md5(password))
                if (!CrossPointClient(account).verify()) throw IllegalStateException("Wrong username or password")
                store.update { it.copy(account = account, cursor = 0L) }
            }
            SyncWorker.schedule(getApplication(), store.snapshot.settings)
            syncNow(quiet = true)
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't sign in"
        }
        done(error)
    }
}

internal fun AppViewModel.signOut() {
    SyncWorker.cancel(getApplication<android.app.Application>())
    viewModelScope.launch {
        io { store.update { Snapshot() } }
    }
}

/** The crosspoint-sync health light: checks the sign-in live, then explains the light. */
internal fun AppViewModel.checkCrossPoint() {
    viewModelScope.launch {
        io {
            val account = store.snapshot.account ?: return@io
            try {
                if (CrossPointClient(account).verify()) {
                    store.update { it.copy(sourceOkAt = System.currentTimeMillis(), sourceError = null) }
                } else {
                    store.update { it.copy(sourceError = Health.describeSource(AuthException("rejected"))) }
                }
            } catch (e: Exception) {
                store.update { it.copy(sourceError = Health.describeSource(e)) }
            }
        }
        Health.source(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

// ---- an extra KOSync server ----

internal fun AppViewModel.addKosync(server: String, username: String, password: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        val error = try {
            io {
                val account = KosyncClient.signIn(server, username, password)
                store.update { it.copy(kosync = account, kosyncOkAt = System.currentTimeMillis(), kosyncError = null, kosyncRotation = 0) }
            }
            null
        } catch (e: Exception) {
            e.message ?: "Couldn't sign in"
        }
        done(error)
        if (error == null) {
            notify("KOSync server added", "Checking your books on it now.")
            syncNow(quiet = true)
        }
    }
}

// ---- Moon+ Reader, through WebDAV (Koofr…) ----

internal fun AppViewModel.addMoon(server: String, email: String, appPassword: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        var found = false
        val error = try {
            io {
                val address = server.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }.trimEnd('/')
                val account = io.github.prithirajn.readync.data.Account(address, email.trim(), appPassword.trim())
                val client = io.github.prithirajn.readync.source.MoonReaderClient(account)
                if (!client.verify()) throw IllegalStateException("The server rejected that email and app password. Check them (an app password, not your main one) and try again.")
                val folder = runCatching { client.findFolder() }.getOrNull()
                found = folder != null
                store.update {
                    it.copy(
                        moon = account, moonFolder = folder, moonOkAt = System.currentTimeMillis(),
                        moonError = if (folder == null) Health.MOON_NO_FILES else null,
                        moonSeen = emptyMap(), moonMods = emptyMap(),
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
            if (found) notify("Moon+ Reader connected", "Reading its progress now.")
            else notify("Connected", "No Moon+ Reader sync files there yet. Turn on WebDAV sync in Moon+ Reader with the same account, then read a page.")
            syncNow(quiet = true)
        }
    }
}

// ---- KOSync documents linked to a book by hand ----

/** What KOSync holds for a document ID (position, device, when), to check it's the right book before linking. */
internal fun AppViewModel.kosyncPeek(id: String, done: (io.github.prithirajn.readync.source.KosyncProgress?, String?) -> Unit) {
    val account = store.snapshot.kosync ?: return done(null, "Add your KOSync server under Sync first")
    viewModelScope.launch {
        try {
            val p = io { KosyncClient(account).progress(id.trim().lowercase()) }
            done(p, if (p == null) "KOSync has nothing under that ID. Check it's copied exactly from your KOSync dashboard." else null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't reach KOSync")
        }
    }
}

/** Every document on the KOSync server, newest first, when the server can list them (null when it can't). */
internal fun AppViewModel.kosyncDocuments(done: (List<io.github.prithirajn.readync.source.KosyncProgress>?) -> Unit) {
    val account = store.snapshot.kosync ?: return done(null)
    viewModelScope.launch {
        val list = runCatching { io { KosyncClient(account).documents() } }.getOrNull()
        done(list?.sortedByDescending { it.timestamp })
    }
}

internal fun AppViewModel.linkKosync(document: String, id: String) {
    val clean = id.trim().lowercase()
    if (clean.isEmpty() || clean == document) return
    viewModelScope.launch {
        io { store.update { s -> s.copy(kosyncIds = s.kosyncIds + (document to ((s.kosyncIds[document] ?: emptyList()) + clean).distinct())) } }
        notify("KOSync document linked", "Its position is checked with this book's on every sync.")
        syncNow(quiet = true)
    }
}

internal fun AppViewModel.unlinkKosync(document: String, id: String) {
    viewModelScope.launch {
        io {
            store.update { s ->
                val left = (s.kosyncIds[document] ?: emptyList()) - id
                s.copy(kosyncIds = if (left.isEmpty()) s.kosyncIds - document else s.kosyncIds + (document to left))
            }
        }
    }
}

/** The KOSync ID KOReader gives a file when it matches by file name: the MD5 of the name. */
/** Looks for your books on the KOSync server (its list, your books under their file names, [names] typed); then a sync. */
internal fun AppViewModel.findOnKosync(names: List<String>, onDone: (io.github.prithirajn.readync.sync.KosyncFind.Report?, String?) -> Unit) {
    viewModelScope.launch {
        val r = runCatching { io { io.github.prithirajn.readync.sync.SyncEngine(store).findOnKosync(names, again = true) } }
        onDone(r.getOrNull(), r.exceptionOrNull()?.message)
        if (r.getOrNull()?.let { it.listed + it.named + it.guessed } ?: 0 > 0) syncNow(quiet = true)
    }
}

internal fun AppViewModel.kosyncIdForFileName(name: String): String = io.github.prithirajn.readync.source.CrossPointClient.md5(name.trim())

internal fun AppViewModel.removeKosync() {
    viewModelScope.launch { io { store.update { it.copy(kosync = null, kosyncOkAt = 0L, kosyncError = null) } } }
}

// ---- Amazon Kindle source ----

internal fun AppViewModel.saveKindleAccount(domain: String, cookies: String, userAgent: String?, done: () -> Unit) {
    viewModelScope.launch {
        io {
            val account = io.github.prithirajn.readync.data.KindleAccount(
                domain = domain,
                cookies = cookies,
                userAgent = userAgent,
                name = "Kindle ($domain)",
            )
            store.update { it.copy(kindle = account, kindleOkAt = 0L, kindleError = null, kindleTriedAt = 0L) }
        }
        done()
        notify("Kindle linked", "Checking your reading progress and highlights.")
        syncNow(quiet = false)
    }
}

internal fun AppViewModel.removeKindle() {
    viewModelScope.launch {
        io {
            store.update { it.copy(kindle = null, kindleOkAt = 0L, kindleError = null, kindleClips = emptyList()) }
            io.github.prithirajn.readync.source.KindleSent.forget(getApplication<Application>())
        }
        notify("Kindle disconnected", "Your books remain in your library.")
    }
}

internal fun AppViewModel.setKindleHighlights(sync: Boolean) {
    viewModelScope.launch {
        io {
            store.update { s -> s.copy(kindle = s.kindle?.copy(syncHighlights = sync)) }
        }
    }
}

/** The Kindle health light: checks the Amazon session live and pulls any new books/progress. */
internal fun AppViewModel.checkKindle() {
    viewModelScope.launch {
        io {
            io.github.prithirajn.readync.sync.Primary.within("kindle") { SyncEngine(store).pullKindle(force = true) }
        }
        Health.kindle(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

// ---- Mihon and MangaUpdates ----

/** Keeps access to Mihon's backup folder and reads it now. */
internal fun AppViewModel.setMihonFolder(uri: android.net.Uri) {
    viewModelScope.launch {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        io { store.update { it.copy(mihon = io.github.prithirajn.readync.data.MihonSource(folder = uri.toString()), mihonOkAt = 0L, mihonError = null) } }
        notify("Mihon linked", "Reading its newest backup.")
        io { io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() } }
        syncNow(quiet = true)
    }
}

internal fun AppViewModel.setLibreraFolder(uri: android.net.Uri) {
    viewModelScope.launch {
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        io { store.update { io.github.prithirajn.readync.source.Librera.set(it, uri.toString()) } }
        notify("Librera linked", "Reading its progress files.")
        checkLibrera()
    }
}

internal fun AppViewModel.checkLibrera() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.Primary.within("librera") { SyncEngine(store).pullLibrera() } }
        syncNow(quiet = true)
    }
}

internal fun AppViewModel.removeLibrera() {
    viewModelScope.launch {
        io { store.update { io.github.prithirajn.readync.source.Librera.set(it, null) } }
        notify("Librera removed", "Its books stay in your library.")
    }
}

/** A Kobo's library file (23 Dec): the folder that has it (the Kobo's drive by cable, or a sync app's folder). */
internal fun AppViewModel.setKoboFileFolder(uri: android.net.Uri) {
    viewModelScope.launch {
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        io { store.update { io.github.prithirajn.readync.source.KoboFile.set(it, uri.toString()) } }
        notify("Kobo linked", "Reading its library file.")
        checkKoboFile()
    }
}

internal fun AppViewModel.checkKoboFile() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.Primary.within("kobofile") { SyncEngine(store).pullKoboFile() } }
        syncNow(quiet = true)
    }
}

/** The Kobo over Wi-Fi (an SSH server on it): its address, and Readync's key (made once) or its empty root password. */
internal fun AppViewModel.setKoboSsh(host: String, port: Int, user: String, blank: Boolean) {
    viewModelScope.launch {
        val kf = io.github.prithirajn.readync.source.KoboFile
        io {
            val old = kf.ssh(store.snapshot)
            val key = if (blank || old?.privateKey != null) null else io.github.prithirajn.readync.source.KoSshClient.newKey()
            store.update { kf.setSsh(it, host, port, user, blank, key) }
        }
        notify("Kobo over Wi-Fi saved", if (blank) "Reading its library file." else "Add Readync's key on the Kobo, then Check now.")
        checkKoboFile()
    }
}

internal fun AppViewModel.removeKoboFile() {
    viewModelScope.launch {
        io { store.update { io.github.prithirajn.readync.source.KoboFile.setSsh(io.github.prithirajn.readync.source.KoboFile.set(it, null), null) } }
        notify("Kobo removed", "Its books stay in your library.")
    }
}

internal fun AppViewModel.removeMihon() {
    viewModelScope.launch {
        val folder = store.snapshot.mihon?.folder
        io {
            folder?.let { f -> runCatching { getApplication<Application>().contentResolver.releasePersistableUriPermission(android.net.Uri.parse(f), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            store.update { it.copy(mihon = null, mihonOkAt = 0L, mihonError = null) }
        }
        notify("Mihon disconnected", "Your volumes remain in your library.")
    }
}

internal fun AppViewModel.checkMihon() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() } }
        Health.mihon(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

internal fun AppViewModel.linkMangaUpdates(username: String, password: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val token = io { io.github.prithirajn.readync.source.MangaUpdates.login(username.trim(), password) }
            io { store.update { it.copy(mangaUpdates = io.github.prithirajn.readync.data.MangaUpdatesAccount(username.trim(), token), mangaUpdatesOkAt = System.currentTimeMillis(), mangaUpdatesError = null) } }
            done(null)
            notify("MangaUpdates linked", "Chapters you read in Mihon go to your Reading list.")
            syncNow(quiet = true)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't sign in to MangaUpdates")
        }
    }
}

internal fun AppViewModel.removeMangaUpdates() {
    viewModelScope.launch {
        io { store.update { it.copy(mangaUpdates = null, mangaUpdatesOkAt = 0L, mangaUpdatesError = null, muSent = emptyMap()) } }
        notify("MangaUpdates disconnected", "Nothing was changed on MangaUpdates.")
    }
}

internal fun AppViewModel.linkMangaDex(username: String, password: String, clientId: String, clientSecret: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            io { io.github.prithirajn.readync.source.MangaDexAccount.link(store, username, password, clientId, clientSecret) }
            done(null)
            notify("MangaDex linked", "Chapters you read here are marked read there.")
            syncNow(quiet = true)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't sign in to MangaDex")
        }
    }
}

internal fun AppViewModel.removeMangaDex() {
    viewModelScope.launch {
        io { io.github.prithirajn.readync.source.MangaDexAccount.unlink(store) }
        notify("MangaDex disconnected", "Nothing was changed on MangaDex.")
    }
}

// ---- Manga and comics you log by hand ----

/**
 * Notes where you are in a manga or comic read somewhere the app can't see. [page] is the page
 * you're on (0 when you finished [at]). Volumes and trackers follow on the spot.
 */
internal fun AppViewModel.logReading(
    title: String, comic: Boolean, at: Double, page: Int, fromStart: Boolean, done: (String?) -> Unit = {},
    /** Start and finish days you gave (chapter or issue -> unix seconds); unset ones are noted as you log. */
    dates: Map<Double, Pair<Long?, Long?>> = emptyMap(),
) {
    val t = title.trim()
    if (t.isEmpty() || at <= 0) { done("Give the title and the chapter or issue"); return }
    // The sheet closes at once; the volumes and trackers follow in the background.
    done(null)
    viewModelScope.launch {
        io {
            val key = io.github.prithirajn.readync.sync.MangaSources.loggedKey(t)
            val nowS = System.currentTimeMillis() / 1000
            store.update { st ->
                val prev = st.logged[key]
                // Chapters read since the last log count as read now; on a first log, only this one.
                val before = prev?.let { it.at - (if (it.finished) 0.0 else 1.0) } ?: (kotlin.math.floor(at) - 1)
                // Days: the ones you gave win; else this one started now (if not noted before), and finished now when it's done.
                val d = (prev?.dates ?: emptyMap()).toMutableMap()
                for ((n, v) in dates) d[n] = v
                val cur = d[at]
                if (at !in dates) d[at] = (cur?.first ?: nowS) to (if (page <= 0) (cur?.second ?: nowS) else cur?.second)
                st.copy(logged = st.logged + (key to io.github.prithirajn.readync.data.LoggedSeries(
                    title = prev?.title ?: t, comic = comic, at = at, page = page.coerceAtLeast(0), fromStart = fromStart,
                    before = minOf(before, at - 1), loggedAt = nowS, author = prev?.author, dates = d,
                )))
            }
        }
        notify("Logged", if (page > 0) "${if (comic) "Issue #" else "Chapter "}${io.github.prithirajn.readync.sync.ComicIssues.label(at)}, page $page" else "Finished ${if (comic) "issue #" else "chapter "}${io.github.prithirajn.readync.sync.ComicIssues.label(at)}")
        io { io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() } }
        syncNow(quiet = true)
    }
}

/**
 * Series names matching what you type, found the forgiving way the trackers search (typos and
 * capitals don't matter): your own series first, then Hardcover, Seekquel and (for manga)
 * MangaDex, each as its series name ("Something is Killing the Children", not "… #5").
 */
internal fun AppViewModel.seriesSuggestions(query: String, comic: Boolean, done: (List<SeriesHit>) -> Unit) {
    val q = query.trim()
    if (q.length < 2) { done(emptyList()); return }
    viewModelScope.launch {
        val out = io {
            val s = store.snapshot
            val hits = LinkedHashMap<String, SeriesHit>()
            fun add(name: String, cover: String?, source: String, isComic: Boolean?) {
                val clean = io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(name)
                val k = io.github.prithirajn.readync.sync.Matcher.baseTitle(clean)
                if (k.isBlank()) return
                val had = hits[k]
                if (had == null) hits[k] = SeriesHit(clean, cover, source, isComic)
                else if (had.coverUrl == null && cover != null) hits[k] = had.copy(coverUrl = cover)
            }
            val want = io.github.prithirajn.readync.sync.Matcher.baseTitle(q)
            (s.logged.values.map { it.title to it.comic } + s.comicMaps.values.map { it.title to true } + s.mangaMaps.values.map { it.title to false })
                .filter { (t, _) -> io.github.prithirajn.readync.sync.Matcher.baseTitle(t).contains(want) }
                .forEach { (t, c) -> add(t, null, "yours", c) }
            val hc = s.service("hardcover").takeIf { it.linked && !it.needsReauth }
            // A series' volumes give its name and cover; its single issues are passed over.
            hc?.let { svc -> runCatching { io.github.prithirajn.readync.trackers.HardcoverTracker.search(io.github.prithirajn.readync.trackers.Session(svc.credential), q, null) }.getOrNull() }
                ?.take(15)?.sortedBy { if (io.github.prithirajn.readync.sync.Matcher.isSingleIssue(it.title, it.pages)) 1 else 0 }?.forEach { add(it.title, it.coverUrl, "Hardcover", null) }
            val sq = s.service("seekquel").takeIf { it.linked && !it.needsReauth }
            sq?.let { svc -> runCatching { io.github.prithirajn.readync.trackers.SeekquelTracker.search(io.github.prithirajn.readync.trackers.Session(svc.credential), q, null) }.getOrNull() }
                ?.take(15)?.sortedBy { if (io.github.prithirajn.readync.sync.Matcher.isSingleIssue(it.title, it.pages)) 1 else 0 }?.forEach { add(it.title, it.coverUrl, "Seekquel", null) }
            if (!comic) runCatching { io.github.prithirajn.readync.source.MangaDex.searchTitles(q) }.getOrNull()?.forEach { add(it, null, "MangaDex", false) }
            hits.values.take(6)
        }
        done(out)
    }
}

/**
 * The volume a chapter or issue is in, for filling in the ones before it: (volume number, its
 * chapters or issues). Looks the series up (Hardcover, Seekquel, MangaDex) when it's new here.
 */
internal fun AppViewModel.volumeFor(title: String, comic: Boolean, number: Double, done: (Pair<String, List<Double>>?) -> Unit) {
    viewModelScope.launch {
        val r = io {
            val base = io.github.prithirajn.readync.sync.Matcher.baseTitle(io.github.prithirajn.readync.sync.MangaSources.seriesTitleOf(title))
            val s = store.snapshot
            val key = (if (comic) s.comicMaps.entries.firstOrNull { io.github.prithirajn.readync.sync.Matcher.baseTitle(it.value.title) == base }?.key
                else s.mangaMaps.entries.firstOrNull { io.github.prithirajn.readync.sync.Matcher.baseTitle(it.value.title) == base }?.key)
                ?: ("-3:" + io.github.prithirajn.readync.sync.MangaSources.loggedKey(title).removePrefix("logged:"))
            runCatching { SyncEngine(store).volumesFor(key, title, comic, number) }.getOrNull()
        }
        done(r?.firstOrNull { (_, ns) -> ns.any { kotlin.math.abs(it - number) < 1e-6 } })
    }
}

/**
 * Sets the days you read one chapter or issue you've already read, without moving your place:
 * editing #1's days while you're on #5 leaves #2–#4 read and you on #5. The volume's own days
 * follow (its first issue's start, its last issue's finish).
 */
internal fun AppViewModel.setIssueDays(title: String, comic: Boolean, number: Double, started: Long?, finished: Long?) {
    viewModelScope.launch {
        io {
            val key = io.github.prithirajn.readync.sync.MangaSources.loggedKey(title)
            store.update { st ->
                val l = st.logged[key]
                    // Not logged yet (it came from Mihon or AniList): a log that only holds days.
                    // Only this one, as read (it is), so nothing else changes.
                    ?: io.github.prithirajn.readync.data.LoggedSeries(title, comic, number, 0, false, number, System.currentTimeMillis() / 1000)
                st.copy(logged = st.logged + (key to l.copy(dates = l.dates + (number to (started to finished)))))
            }
            io.github.prithirajn.readync.sync.Primary.within("mihon") { SyncEngine(store).pullManga() }
        }
        notify("Days saved", "${if (comic) "Issue #" else "Chapter "}${io.github.prithirajn.readync.sync.ComicIssues.label(number)}")
        syncNow(quiet = true)
    }
}

/**
 * Sets which chapters or issues one volume holds, keeping the volumes before it as they are and
 * the ones after it where they still fit (later ones follow at this one's size).
 */
internal fun AppViewModel.setVolumeRange(key: String, volume: String, from: Double, to: Double, done: (String?) -> Unit) {
    val s = store.snapshot
    val cur = s.comicCustom[key] ?: s.comicMaps[key] ?: s.mangaMaps[key]?.let { m ->
        io.github.prithirajn.readync.source.ComicCollections.Map(m.title, m.volumes.map { v -> io.github.prithirajn.readync.source.ComicCollections.Volume(v.number, v.chapters.map { it.number }) }, m.source, m.at)
    }
    val vols = cur?.volumes.orEmpty().sortedBy { it.number.toDoubleOrNull() ?: Double.MAX_VALUE }
    val vn = volume.toDoubleOrNull() ?: return done("That volume has no number")
    if (from <= 0 || to < from) return done("The last one can't be before the first")
    val before = vols.filter { (it.number.toDoubleOrNull() ?: 0.0) < vn }
    val prevEnd = before.lastOrNull()?.issues?.maxOrNull()
    if (prevEnd != null && from <= prevEnd) return done("Vol. ${before.last().number} ends at ${io.github.prithirajn.readync.sync.ComicIssues.label(prevEnd)}; this one starts after it")
    val after = vols.filter { (it.number.toDoubleOrNull() ?: 0.0) > vn }.takeWhile { v -> (v.issues.minOrNull() ?: 0.0) > to }
    val ranges = (before.map { (it.issues.min()) to it.issues.max() } + listOf(from to to) + after.map { it.issues.min() to it.issues.max() })
    // Volumes numbered from 1 in order: the ones before are kept whole, so this one keeps its number.
    if (before.size + 1 != vn.toInt()) {
        // Gaps in what's known before it: fill them at the usual size so the numbering holds.
        return done("Set the volumes before this one first (under Sync \u2192 Manga & comics)")
    }
    setComicVolumes(key, ranges.map { (a, b) -> a to b }, done)
}

/** Finished the next chapter or issue of a logged series. */
internal fun AppViewModel.logNext(key: String) {
    val l = store.snapshot.logged[key] ?: return
    val next = if (l.finished) kotlin.math.floor(l.at) + 1 else l.at
    logReading(l.title, l.comic, next, 0, l.fromStart)
}

internal fun AppViewModel.removeLog(key: String) {
    viewModelScope.launch {
        io { store.update { it.copy(logged = it.logged - key) } }
        notify("Log removed", "Volumes already in your library stay.")
    }
}

// ---- Audible ----

/** Amazon's sign-in page for [store], set up to register this phone as an Audible device. */
internal fun AppViewModel.startAudibleSignIn(store: io.github.prithirajn.readync.source.AudibleClient.Companion.Store) =
    io.github.prithirajn.readync.source.AudibleClient.startSignIn(store)

internal fun AppViewModel.finishAudibleSignIn(signIn: io.github.prithirajn.readync.source.AudibleClient.Companion.SignIn, code: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val acct = io { io.github.prithirajn.readync.source.AudibleClient.finishSignIn(signIn, code) }
            io { store.update { it.copy(audible = acct, audibleOkAt = 0L, audibleError = null) } }
            done(null)
            notify("Audible linked", "Bringing in what you're listening to.")
            syncNow(quiet = false)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't link Audible")
        }
    }
}

/** Unlinks Audible, and removes this phone from your Audible devices. */
internal fun AppViewModel.removeAudible() {
    viewModelScope.launch {
        val acct = store.snapshot.audible
        io {
            acct?.let { runCatching { io.github.prithirajn.readync.source.AudibleClient(it).deregister() } }
            store.update { it.copy(audible = null, audibleOkAt = 0L, audibleError = null) }
        }
        notify("Audible disconnected", "Your books remain in your library.")
    }
}

/** The Audible health light: checks your library live. */
internal fun AppViewModel.checkAudible() {
    viewModelScope.launch {
        io { SyncEngine(store).pullAudible() }
        Health.audible(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

/** Finished Audible titles brought in as past reading, or not (23 Dec); on, they're read now. */
internal fun AppViewModel.setAudibleHistory(on: Boolean) {
    viewModelScope.launch {
        io { store.update { s -> s.copy(extras = if (on) s.extras + (io.github.prithirajn.readync.sync.AUDIBLE_HISTORY to "1") else s.extras - io.github.prithirajn.readync.sync.AUDIBLE_HISTORY) } }
        if (on) checkAudible()
    }
}

// ---- Libby (OverDrive) ----

internal fun AppViewModel.startLibbySetupCode(done: (LibbyClient.SetupCodeSession?, String?) -> Unit) {
    viewModelScope.launch {
        try {
            val session = io { LibbyClient.startSetupCode() }
            done(session, null)
        } catch (e: Exception) {
            done(null, e.message ?: "Couldn't get a Libby setup code")
        }
    }
}

internal fun AppViewModel.pollLibbySetupCode(session: LibbyClient.SetupCodeSession, done: (Boolean) -> Unit) {
    viewModelScope.launch {
        val account = io {
            runCatching { LibbyClient.pollSetupCode(session) }.getOrNull()
                // Once Libby has copied itself over, this setup has library cards of its own:
                // a fresh sign-in for it and a look at the shelf shows that, whatever the
                // code check says.
                ?: runCatching {
                    val (chip, identity) = LibbyClient.acquireChip(session.identity, session.chip)
                    LibbyClient(io.github.prithirajn.readync.data.LibbyAccount(identity = identity, chip = chip))
                        .fetchLibrary().account.takeIf { !it.name.isNullOrBlank() }
                }.getOrNull()
        }
        if (account != null) {
            io { store.update { it.copy(libby = account, libbyOkAt = 0L, libbyError = null) } }
            done(true)
            notify("Libby linked", "Bringing in your Libby loans.")
            syncNow(quiet = false)
        } else {
            done(false)
        }
    }
}

internal fun AppViewModel.connectLibbyWithInput(input: String, chipHint: String? = null, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val account = io { LibbyClient.connectWithToken(input, chipHint) }
            io { store.update { it.copy(libby = account, libbyOkAt = 0L, libbyError = null) } }
            done(null)
            notify("Libby linked", "Bringing in your Libby loans.")
            syncNow(quiet = false)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't link your Libby account")
        }
    }
}

internal fun AppViewModel.removeLibby() {
    viewModelScope.launch {
        io { store.update { it.copy(libby = null, libbyOkAt = 0L, libbyError = null, libbyClips = emptyList(), libbyNoPages = emptySet()) } }
        notify("Libby disconnected", "Your books remain in your library.")
    }
}

// ---- KOReader on another device, over its SSH server ----

/** A new sign-in key for KOReader (kept until replaced): the line to add to its settings/SSH/authorized_keys. */
internal fun AppViewModel.koSshKey(): String {
    store.snapshot.koSsh?.publicKey?.let { return it }
    val (priv, pub) = io.github.prithirajn.readync.source.KoSshClient.newKey()
    pendingKoKey = priv to pub
    return pub
}
/**
 * Connects to KOReader at [host]:[port] (with Readync's key, or KOReader's "Login without
 * password" when [noPassword]), finds it, and keeps the connection. [done] gets what was found, or why not.
 */
internal fun AppViewModel.connectKoSsh(host: String, port: Int, noPassword: Boolean, done: (ok: Boolean, message: String) -> Unit) {
    viewModelScope.launch {
        val old = store.snapshot.koSsh
        val key = if (noPassword) null else (pendingKoKey ?: old?.privateKey?.let { it to (old.publicKey ?: "") } ?: io { io.github.prithirajn.readync.source.KoSshClient.newKey() })
        val acct = io.github.prithirajn.readync.data.KoSshAccount(
            host = host.trim(), port = port, privateKey = key?.first, publicKey = key?.second?.takeIf { it.isNotBlank() } ?: old?.publicKey,
            noPassword = noPassword, enabled = true, koDir = old?.takeIf { it.host == host.trim() }?.koDir,
        )
        try {
            val d = io {
                io.github.prithirajn.readync.source.KoSshClient(acct).connect().use { c -> io.github.prithirajn.readync.sync.KoSshSync.probe(c, acct.koDir) }
            }
            pendingKoKey = null
            io { store.update { it.copy(koSsh = acct.copy(koDir = d.koDir), koSshError = null, koSshOkAt = 0L) } }
            val v = d.version?.substringBefore('-')?.let { " $it" } ?: ""
            done(true, "Found KOReader$v on ${d.deviceName}." + if (!d.canImport) " Update it to 2025.04 or later so it can take highlights in." else "")
            notify("KOReader connected", "Reading its books and highlights.")
            syncNow(quiet = false)
        } catch (e: Exception) {
            done(false, e.message ?: "Couldn't connect")
        }
    }
}

/**
 * Puts Readync's key into KOReader's settings/SSH/authorized_keys itself, signing in once with
 * KOReader's "Login without password" (on for that moment), then connects with the key.
 */
internal fun AppViewModel.installKoSshKey(host: String, port: Int, done: (ok: Boolean, message: String) -> Unit) {
    viewModelScope.launch {
        val pub = koSshKey()
        try {
            io {
                val open = io.github.prithirajn.readync.data.KoSshAccount(host = host.trim(), port = port, noPassword = true)
                io.github.prithirajn.readync.source.KoSshClient(open).connect().use { c ->
                    val d = io.github.prithirajn.readync.sync.KoSshSync.probe(c, null)
                    val path = "${d.koDir}/settings/SSH/authorized_keys"
                    val old = c.readOrNull(path)?.toString(Charsets.UTF_8).orEmpty()
                    if (!old.lines().any { it.trim() == pub.trim() }) {
                        c.write(path, (old.trimEnd().let { if (it.isEmpty()) "" else "$it\n" } + pub.trim() + "\n").toByteArray())
                    }
                }
            }
            connectKoSsh(host, port, noPassword = false) { ok, msg ->
                done(ok, if (ok) "$msg Readync's key is in. You can turn \"Login without password\" off again now." else msg)
            }
        } catch (e: Exception) {
            done(false, (e.message ?: "Couldn't sign in") + " (\"Login without password\" has to be on for this step.)")
        }
    }
}

internal fun AppViewModel.removeKoSsh() {
    viewModelScope.launch {
        io { store.update { it.copy(koSsh = null, koSshOkAt = 0L, koSshError = null, koSshInfo = null, koSshBooks = emptyMap(), koHlMods = it.koHlMods.filterKeys { k -> !k.startsWith("ssh:") }) } }
        notify("KOReader over Wi-Fi disconnected", "Highlights already brought in stay.")
    }
}

internal fun AppViewModel.setKoSshEnabled(on: Boolean) {
    viewModelScope.launch { io { store.update { s -> s.copy(koSsh = s.koSsh?.copy(enabled = on)) } } }
}

/** Reads KOReader there and gives it what's waiting, now. */
internal fun AppViewModel.checkKoSsh() {
    viewModelScope.launch {
        io {
            store.update { it.copy(extras = it.extras - io.github.prithirajn.readync.sync.fullReadKey(io.github.prithirajn.readync.sync.FULL_KOHL)) }
            val e = SyncEngine(store)
            runCatching { e.pullKoHighlights() }
            runCatching { e.pullCpBookmarks() }
            runCatching { e.pushToKoSsh() }
        }
        Health.koSsh(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
            ?: notify("KOReader over Wi-Fi", "Checked.")
    }
}

/** Copies your library's books' EPUBs from KOReader's device ([doc] alone, or all). */
internal fun AppViewModel.copyBooksFromKoSsh(doc: String? = null, done: (String) -> Unit = {}) {
    viewModelScope.launch {
        val msg = try {
            val n = io { SyncEngine(store).copyBooksFromKoSsh(doc) }
            if (n == 0) (if (doc == null) "Every book already has its file here, or none of KOReader's books are in your library." else "That book's file isn't on the device.")
            else "Copied $n book file${if (n == 1) "" else "s"} from KOReader."
        } catch (e: Exception) { e.message ?: "Couldn't copy from KOReader" }
        done(msg)
    }
}

// ---- Book files (EPUBs kept here) ----

/**
 * Keeps the EPUB at [uri] as [doc]'s file. [done] says whether it's the very file on your
 * e-reader (exact places) or another copy (places found by their words).
 */
internal fun AppViewModel.attachBookFile(doc: String, uri: android.net.Uri, done: (String) -> Unit) {
    viewModelScope.launch {
        val msg = try {
            io {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw io.github.prithirajn.readync.net.ServiceException("Couldn't open that file")
                io.github.prithirajn.readync.source.EpubText.open(bytes) ?: throw io.github.prithirajn.readync.net.ServiceException("That isn't an EPUB Readync can read")
                val (k, v) = io.github.prithirajn.readync.source.BookFiles.save(doc, bytes)
                store.update { it.copy(koBooks = it.koBooks + (k to v)) }
                if (v.substringAfterLast('|') == doc) "Same file as your e-reader: highlights and bookmarks go on their exact words."
                else "Kept. It's another copy than your e-reader's, so places are found by their words."
            }
        } catch (e: Exception) { e.message ?: "Couldn't add that file" }
        done(msg)
    }
}

/** Adds several EPUBs at once, each to the book it is (by its KOReader document ID, else title and author). */
internal fun AppViewModel.addBookFiles(uris: List<android.net.Uri>, done: (String) -> Unit) {
    viewModelScope.launch {
        val msg = io {
            var matched = 0
            val missed = ArrayList<String>()
            for (u in uris) {
                val name = runCatching { getApplication<Application>().contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull() ?: "a file"
                val bytes = runCatching { getApplication<Application>().contentResolver.openInputStream(u)?.use { it.readBytes() } }.getOrNull()
                if (bytes == null || io.github.prithirajn.readync.source.EpubText.open(bytes) == null) { missed += name; continue }
                val doc = io.github.prithirajn.readync.sync.BookFileMatch.match(store.snapshot, bytes)
                if (doc == null) { missed += name; continue }
                val (k, v) = io.github.prithirajn.readync.source.BookFiles.save(doc, bytes)
                store.update { it.copy(koBooks = it.koBooks + (k to v)) }
                matched++
            }
            listOfNotNull(
                if (matched > 0) "Added $matched book file${if (matched == 1) "" else "s"}." else null,
                if (missed.isNotEmpty()) "Not matched to a book: ${missed.take(5).joinToString(", ")}${if (missed.size > 5) " and ${missed.size - 5} more" else ""}. Add those from the book's own page." else null,
            ).joinToString(" ").ifEmpty { "Nothing added." }
        }
        done(msg)
    }
}

internal fun AppViewModel.removeBookFile(doc: String) {
    viewModelScope.launch {
        io {
            val k = io.github.prithirajn.readync.source.BookFiles.key(doc)
            io.github.prithirajn.readync.source.BookFiles.remove(k)
            store.update { it.copy(koBooks = it.koBooks - k) }
        }
    }
}

internal fun AppViewModel.removeAllBookFiles() {
    viewModelScope.launch {
        io {
            io.github.prithirajn.readync.source.BookFiles.removeAll()
            store.update { it.copy(koBooks = it.koBooks.filterKeys { k -> !k.startsWith(io.github.prithirajn.readync.source.BookFiles.PREFIX) }) }
        }
    }
}

// ---- Everand ----

/** Links Everand with the sign-in everand.com kept after you signed in there (its cookies). */
internal fun AppViewModel.connectEverand(cookies: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val account = io { io.github.prithirajn.readync.source.EverandClient.connect(cookies) }
            io { store.update { it.copy(everand = account, everandOkAt = 0L, everandError = null) } }
            done(null)
            notify("Everand linked", "Bringing in what you're reading and listening to on Everand.")
            syncNow(quiet = false)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't link Everand")
        }
    }
}

internal fun AppViewModel.removeEverand() {
    viewModelScope.launch {
        io { store.update { it.copy(everand = null, everandOkAt = 0L, everandError = null, everandClips = emptyList()) } }
        notify("Everand disconnected", "Your books remain in your library.")
    }
}

internal fun AppViewModel.setEverandHighlights(sync: Boolean) {
    viewModelScope.launch { io { store.update { s -> s.copy(everand = s.everand?.copy(syncHighlights = sync)) } } }
}

internal fun AppViewModel.setEverandEnabled(on: Boolean) {
    viewModelScope.launch { io { store.update { s -> s.copy(everand = s.everand?.copy(enabled = on)) } } }
}

/** The Everand health light: checks your titles live. */
internal fun AppViewModel.checkEverand() {
    viewModelScope.launch {
        io { SyncEngine(store).pullEverand() }
        Health.everand(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

// ---- hoopla ----

/** Links hoopla with the sign-in token from hoopladigital.com (caught when you sign in there, or pasted). */
internal fun AppViewModel.connectHoopla(token: String, done: (String?) -> Unit) {
    viewModelScope.launch {
        try {
            val account = io { io.github.prithirajn.readync.source.HooplaClient.connect(token) }
            io { store.update { it.copy(hoopla = account, hooplaOkAt = 0L, hooplaError = null) } }
            done(null)
            notify("hoopla linked", "Bringing in what you're reading on hoopla.")
            syncNow(quiet = false)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't link hoopla")
        }
    }
}

/** Unlinks hoopla; the books stay, its highlights go. */
internal fun AppViewModel.removeHoopla() {
    viewModelScope.launch {
        io { store.update { it.copy(hoopla = null, hooplaOkAt = 0L, hooplaError = null, hooplaClips = emptyList()) } }
        notify("hoopla disconnected", "Your books remain in your library.")
    }
}

internal fun AppViewModel.setHooplaHighlights(sync: Boolean) {
    viewModelScope.launch { io { store.update { s -> s.copy(hoopla = s.hoopla?.copy(syncHighlights = sync)) } } }
}

internal fun AppViewModel.setHooplaEnabled(on: Boolean) {
    viewModelScope.launch { io { store.update { s -> s.copy(hoopla = s.hoopla?.copy(enabled = on)) } } }
}

/** The hoopla health light: checks your borrows live. */
internal fun AppViewModel.checkHoopla() {
    viewModelScope.launch {
        io { SyncEngine(store).pullHoopla() }
        Health.hoopla(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

internal fun AppViewModel.setLibbyHighlights(sync: Boolean) {
    viewModelScope.launch {
        io { store.update { s -> s.copy(libby = s.libby?.copy(syncHighlights = sync)) } }
    }
}

internal fun AppViewModel.setLibbyBorrowedTag(sync: Boolean) {
    viewModelScope.launch {
        io { store.update { s -> s.copy(libby = s.libby?.copy(syncBorrowedTag = sync)) } }
        if (sync) syncNow(quiet = false)
    }
}

/** The Libby health light: checks the Libby shelf live and pulls in any new loans. */
internal fun AppViewModel.checkLibby() {
    viewModelScope.launch {
        io { SyncEngine(store).pullLibby() }
        Health.libby(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

/** Opens Libby Reading Journey exports (.json): position, highlights and borrow dates. */
internal fun AppViewModel.importLibbyJourney(uris: List<android.net.Uri>, done: (String?) -> Unit) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
        try {
            val r = io {
                val texts = uris.map { u ->
                    getApplication<Application>().contentResolver.openInputStream(u)?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: throw io.github.prithirajn.readync.net.ServiceException("Couldn't open that file")
                }
                io.github.prithirajn.readync.sync.LibbyJourney.import(store, texts)
            }
            done(null)
            notify(
                "Libby journey read",
                buildString {
                    append("${r.books} book${if (r.books == 1) "" else "s"}")
                    if (r.added > 0) append(", ${r.added} new")
                    if (r.highlights > 0) append(" · ${r.highlights} highlight${if (r.highlights == 1) "" else "s"}")
                },
            )
            syncNow(quiet = true)
        } catch (e: Exception) {
            done(e.message ?: "Couldn't read that file")
        }
    }
}

/** The KOSync health light: checks the sign-in live, then explains the light. */
internal fun AppViewModel.checkKosync() {
    viewModelScope.launch {
        io {
            val account = store.snapshot.kosync ?: return@io
            try {
                if (KosyncClient(account).verify()) {
                    store.update { it.copy(kosyncOkAt = System.currentTimeMillis(), kosyncError = null) }
                } else {
                    store.update { it.copy(kosyncError = Health.describeKosync(AuthException("rejected"))) }
                }
            } catch (e: Exception) {
                store.update { it.copy(kosyncError = Health.describeKosync(e)) }
            }
        }
        Health.kosync(store.snapshot)?.let { notify(it.title, it.detail, error = it.level == Health.Level.BAD) }
    }
}

// ---- Audiobooks (Audiobookshelf, Spotify, Jellyfin, Emby): where you're listening, calibration, Resume ----

/** The audiobook services this book is matched on (confirmed), for its Audiobook card. A Jellyfin or Emby match to an ebook shows no card. */
internal fun AppViewModel.audiobookLinks(s: Snapshot, document: String): List<Pair<Tracker, io.github.prithirajn.readync.data.Link>> =
    listOf(io.github.prithirajn.readync.trackers.AudiobookshelfTracker, io.github.prithirajn.readync.trackers.BookOrbitTracker, io.github.prithirajn.readync.trackers.SpotifyTracker, io.github.prithirajn.readync.trackers.JellyfinTracker, io.github.prithirajn.readync.trackers.EmbyTracker).mapNotNull { t ->
        val svc = s.service(t.id)
        val link = s.link(t.id, document)?.takeIf { it.externalId != null && it.confirmed && it.source != LinkSource.NONE }
        if (svc.linked && link != null) t to link else null
    }

/** The audiobook's tracks and where you're listening, from [trackerId]. */
internal fun AppViewModel.audiobookTracks(document: String, trackerId: String, done: (io.github.prithirajn.readync.trackers.Anchors.Tracks?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io {
            runCatching {
                val s = store.snapshot
                val link = s.link(trackerId, document) ?: return@runCatching null
                val session = Session(s.service(trackerId).credential)
                val t = when (trackerId) {
                    io.github.prithirajn.readync.trackers.SpotifyTracker.id -> io.github.prithirajn.readync.trackers.SpotifyTracker.tracks(session, link)
                    io.github.prithirajn.readync.trackers.JellyfinTracker.id -> io.github.prithirajn.readync.trackers.JellyfinTracker.tracks(session, link)
                    io.github.prithirajn.readync.trackers.EmbyTracker.id -> io.github.prithirajn.readync.trackers.EmbyTracker.tracks(session, link)
                    io.github.prithirajn.readync.trackers.BookOrbitTracker.id -> io.github.prithirajn.readync.trackers.BookOrbitTracker.tracks(session, link)
                    else -> io.github.prithirajn.readync.trackers.AudiobookshelfTracker.tracks(session, link)
                }
                if (session.changed) store.updateService(trackerId) { it.copy(credential = session.encode()) }
                t
            }
        }
        done(r.getOrNull(), r.exceptionOrNull()?.message)
    }
}

internal fun AppViewModel.audiobookChapters(document: String, trackerId: String, done: (ChapterLinker?, String?) -> Unit) {
    viewModelScope.launch {
        val r = io {
            runCatching {
                val A = io.github.prithirajn.readync.trackers.Anchors
                val s = store.snapshot
                val link = s.link(trackerId, document) ?: return@runCatching null
                val session = Session(s.service(trackerId).credential)
                val isSpotify = trackerId == io.github.prithirajn.readync.trackers.SpotifyTracker.id
                // Jellyfin and Emby keep no EPUB with an audiobook: the book's copy on this phone, as for Spotify.
                val media = listOf(io.github.prithirajn.readync.trackers.JellyfinTracker, io.github.prithirajn.readync.trackers.EmbyTracker).firstOrNull { it.id == trackerId }
                val phoneOnly = isSpotify || media != null
                val tracks = (if (isSpotify) io.github.prithirajn.readync.trackers.SpotifyTracker.tracks(session, link)
                    else if (media != null) media.tracks(session, link, withPlace = false)
                    else if (trackerId == io.github.prithirajn.readync.trackers.BookOrbitTracker.id) io.github.prithirajn.readync.trackers.BookOrbitTracker.tracks(session, link, withPlace = false)
                    else io.github.prithirajn.readync.trackers.AudiobookshelfTracker.tracks(session, link, withPlace = false))
                    ?: throw io.github.prithirajn.readync.net.ServiceException("No chapters for this audiobook")
                val bytes = (if (phoneOnly) A.phoneCopy(document) else if (trackerId == io.github.prithirajn.readync.trackers.BookOrbitTracker.id) io.github.prithirajn.readync.trackers.BookOrbitTracker.epubBytes(session, link) else io.github.prithirajn.readync.trackers.AudiobookshelfTracker.epub(session, link))
                    ?: throw io.github.prithirajn.readync.net.ServiceException(
                        if (phoneOnly) "Keep a copy of the book first (⋯ › Keep a copy), so its chapters can be read" else "No EPUB for it on the server or this phone; keep a copy of the book first (⋯ › Keep a copy)")
                val headings = io.github.prithirajn.readync.source.EpubText.outline(bytes)
                if (headings.isEmpty()) throw io.github.prithirajn.readync.net.ServiceException("Couldn't read the book's chapters")
                if (session.changed) store.updateService(trackerId) { it.copy(credential = session.encode()) }
                ChapterLinker(tracks, headings, A.chapterMap(session, link.externalId))
            }
        }
        done(r.getOrNull(), r.exceptionOrNull()?.message)
    }
}

/** Chapters matched by hand ([pairs]: track index -> heading index); null goes back to matching them automatically. */
internal fun AppViewModel.setAudiobookChapters(document: String, trackerId: String, linker: ChapterLinker, pairs: Map<Int, Int>?) {
    viewModelScope.launch {
        io {
            val A = io.github.prithirajn.readync.trackers.Anchors
            val s = store.snapshot
            val link = s.link(trackerId, document) ?: return@io
            val id = link.externalId ?: return@io
            val session = Session(s.service(trackerId).credential)
            val map = pairs?.let { p ->
                val total = linker.tracks.totalMs.coerceAtLeast(1)
                val list = p.entries.sortedBy { it.key }.mapNotNull { (ti, hi) ->
                    val t = linker.tracks.tracks.getOrNull(ti) ?: return@mapNotNull null
                    val h = linker.headings.getOrNull(hi) ?: return@mapNotNull null
                    io.github.prithirajn.readync.trackers.Anchors.ChapterPair(ti, h.spine, h.share, t.startMs.toDouble() / total)
                }
                io.github.prithirajn.readync.trackers.Anchors.ChapterMap(list, manual = true, at = System.currentTimeMillis() / 1000)
            }
            A.setChapterMap(session, id, map)
            store.updateService(trackerId) { it.copy(credential = session.encode()) }
            if (trackerId != io.github.prithirajn.readync.trackers.SpotifyTracker.id) SyncEngine.queue(store, trackerId, listOf(document))
        }
        notify(if (pairs == null) "Chapters are matched automatically again" else "Chapters matched; places go chapter by chapter now")
    }
}

/**
 * "Not the right spot?": where you are now in the book matches the start of track [track] (or
 * clears it with null), so reading and listening places map through it from now on.
 */
internal fun AppViewModel.calibrateAudiobook(document: String, trackerId: String, tracks: io.github.prithirajn.readync.trackers.Anchors.Tracks, track: Int?) {
    viewModelScope.launch {
        io {
            val s = store.snapshot
            val link = s.link(trackerId, document) ?: return@io
            val book = s.books[document] ?: return@io
            val id = link.externalId ?: return@io
            val session = Session(s.service(trackerId).credential)
            val anchor = track?.let { i ->
                val t = tracks.tracks.getOrNull(i) ?: return@let null
                val audio = if (tracks.totalMs > 0) t.startMs.toDouble() / tracks.totalMs else return@let null
                io.github.prithirajn.readync.trackers.Anchors.Anchor(io.github.prithirajn.readync.trackers.Anchors.readerToChars(document, book.percentage), audio)
            }
            io.github.prithirajn.readync.trackers.Anchors.set(session, id, anchor)
            store.updateService(trackerId) { it.copy(credential = session.encode()) }
            // Your place goes to Audiobookshelf again, through the new mapping.
            if (trackerId != io.github.prithirajn.readync.trackers.SpotifyTracker.id) SyncEngine.queue(store, trackerId, listOf(document))
        }
        notify(if (track == null) "Back to matching by length" else "Matched: you're at the start of that track")
    }
}

/** Resume in Spotify: plays from your place (or where you stopped listening, if further). [open] gets a link to open when it couldn't play itself. */
internal fun AppViewModel.resumeSpotify(document: String, open: (String, String) -> Unit, done: (String?) -> Unit) {
    viewModelScope.launch {
        val S = io.github.prithirajn.readync.trackers.SpotifyTracker
        val r = io {
            runCatching {
                val s = store.snapshot
                val link = s.link(S.id, document) ?: return@runCatching null
                val session = Session(s.service(S.id).credential)
                val res = S.resume(session, link, s.books[document]?.percentage)
                if (session.changed) store.updateService(S.id) { it.copy(credential = session.encode()) }
                res
            }
        }
        val res = r.getOrNull()
        when {
            r.isFailure -> done(r.exceptionOrNull()?.message ?: "Couldn't reach Spotify")
            res == null -> done("Spotify has no listening place for this audiobook")
            res.playing -> done(null)
            else -> {
                // No device playing (or no Premium): Spotify opens on the track, then it's started at the spot once it shows up.
                open(res.appUri, res.webUrl)
                if (res.reason == "PREMIUM_REQUIRED") done("Spotify only lets apps start playback with Premium: opened the track, at ${res.place.chapterName}")
                else {
                    val played = io { runCatching { S.playWhenDeviceAppears(Session(store.snapshot.service(S.id).credential), res.place) }.getOrDefault(false) }
                    done(if (played) null else "Opened ${res.place.chapterName} in Spotify; press play there")
                }
            }
        }
    }
}

/** Send to Readync: a new pairing for another device (its topic and key), checked every 15 minutes from now on. */
internal fun AppViewModel.pairMihonSend() {
    viewModelScope.launch {
        io {
            if (store.snapshot.mangaLinks.sendPair == null) {
                val (topic, key) = io.github.prithirajn.readync.source.MihonSend.newPair()
                store.update { it.copy(mangaLinks = it.mangaLinks.copy(sendPair = io.github.prithirajn.readync.data.MihonSendPair(topic, key, pairedAt = System.currentTimeMillis() / 1000))) }
            }
            io.github.prithirajn.readync.sync.MihonSendWorker.schedule(getApplication())
        }
    }
}

/** Another device unpaired: its link stops working here; the volumes it brought stay. */
internal fun AppViewModel.unpairMihonSend() {
    viewModelScope.launch {
        io {
            store.update { it.copy(mangaLinks = it.mangaLinks.copy(sendPair = null)) }
            io.github.prithirajn.readync.source.MihonSend.forget()
            io.github.prithirajn.readync.sync.MihonSendWorker.cancel(getApplication())
        }
        notify("Device unpaired", "Its link no longer reaches Readync. Your volumes remain in your library.")
    }
}

/** Looked for now ("Check now"), and synced when something came. */
internal fun AppViewModel.checkMihonSend() {
    viewModelScope.launch {
        val came = io { io.github.prithirajn.readync.sync.Primary.within("mihon") { io.github.prithirajn.readync.sync.SyncEngine(store).pollMihonSend() } }
        val p = store.snapshot.mangaLinks.sendPair
        when {
            p?.error != null -> notify("Couldn't check", p.error, error = true)
            came -> { notify("Reading came in", "From ${p?.from ?: "your other device"}: ${p?.series ?: 0} series. Sending it on to your trackers."); syncNow(quiet = true) }
            else -> notify("Nothing new yet", "Share a Mihon backup to Send to Readync on your other device.")
        }
    }
}
