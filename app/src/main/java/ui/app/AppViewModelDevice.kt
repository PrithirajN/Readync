package io.github.prithirajn.readync.ui

import android.net.Uri
import androidx.lifecycle.viewModelScope
import io.github.prithirajn.readync.source.CrossPointDevice
import io.github.prithirajn.readync.source.Opds
import io.github.prithirajn.readync.sync.DeviceSends
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Send to CrossPoint (8 Dec): the screen's side of DeviceSends.

/** A book here sent to the reader: its own copy, or (a web novel) made into one EPUB. */
internal fun AppViewModel.sendBookToDevice(document: String, webNovel: Boolean) {
    val s = store.snapshot
    val book = s.books[document] ?: return
    val job = DeviceSends.Job(DeviceSends.newId(), if (webNovel) DeviceSends.Kind.WEBNOVEL else DeviceSends.Kind.COPY, book.displayTitle, book.author, document)
    viewModelScope.launch(Dispatchers.IO) { DeviceSends.add(getApplication(), store, job) }
    notify("Sending to your CrossPoint", "Open File transfer on the reader (same Wi-Fi). It waits for the reader if it isn't there yet.")
}

/** A file shared to the app or picked in the add sheet. */
internal fun AppViewModel.sendFileToDevice(uri: Uri, name: String?) {
    viewModelScope.launch(Dispatchers.IO) {
        val job = DeviceSends.fromUri(getApplication(), store, uri, name)
        withContext(Dispatchers.Main) {
            if (job == null) notify("Couldn't read that file", error = true)
            else notify("Sending “${job.title}” to your CrossPoint", "Open File transfer on the reader (same Wi-Fi).")
        }
    }
}

/** A book from one of your catalogs, straight to the reader. */
internal fun AppViewModel.sendOpdsToDevice(server: Opds.Server, acq: Opds.Acquisition, title: String, author: String?) {
    val job = DeviceSends.Job(DeviceSends.newId(), DeviceSends.Kind.OPDS, title, author, source = listOf(server.id, acq.href, acq.type ?: "").joinToString("\u0001"))
    viewModelScope.launch(Dispatchers.IO) { DeviceSends.add(getApplication(), store, job) }
    notify("Sending “$title” to your CrossPoint", "Open File transfer on the reader (same Wi-Fi).")
}

internal fun AppViewModel.retryDeviceSend(id: String) = viewModelScope.launch(Dispatchers.IO) { DeviceSends.retry(getApplication(), store, id) }

internal fun AppViewModel.removeDeviceSend(id: String) = viewModelScope.launch(Dispatchers.IO) { DeviceSends.remove(store, id) }

/** New chapters of this web novel go to the reader by themselves (after each sync). */
internal fun AppViewModel.setDeviceAuto(document: String, on: Boolean) = viewModelScope.launch(Dispatchers.IO) {
    store.update { s -> s.copy(extras = if (on) s.extras + (DeviceSends.autoKey(document) to "1") else s.extras - DeviceSends.autoKey(document)) }
}

/** Looks for the reader on this Wi-Fi now; [done] gets what answered (null for none). */
internal fun AppViewModel.findReader(done: (CrossPointDevice.Found?) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
    val found = CrossPointDevice.discover().firstOrNull()
    if (found != null) store.update { s -> s.copy(extras = s.extras + (DeviceSends.HOST to found.host) + (DeviceSends.HOST_NAME to found.name)) }
    withContext(Dispatchers.Main) { done(found) }
}

/** An address typed in ("192.168.1.40" or "crosspoint.local"); [done] gets whether it answered. */
internal fun AppViewModel.setReaderAddress(host: String, done: (Boolean) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
    val h = host.trim().removePrefix("http://").trimEnd('/')
    val ok = h.isNotEmpty() && CrossPointDevice.status(h) != null
    if (h.isNotEmpty()) store.update { s -> s.copy(extras = s.extras + (DeviceSends.HOST to h)) }
    withContext(Dispatchers.Main) { done(ok) }
}

/** The folder on the reader new books go to ("/" for its top level). */
internal fun AppViewModel.setReaderFolder(folder: String) = viewModelScope.launch(Dispatchers.IO) {
    val f = "/" + folder.trim().trim('/')
    store.update { s -> s.copy(extras = s.extras + (DeviceSends.FOLDER to f)) }
}

// ---- web novels on the reader (8 Dec) ----

/** Downloads a story to the reader as one book, or adds its new chapters; [range] null keeps the one remembered. */
internal fun AppViewModel.shelfGet(url: String, title: String, range: io.github.prithirajn.readync.source.NovelShelf.Range? = null, fresh: Boolean = false) {
    val job = DeviceSends.shelfJob(if (fresh) "fresh" else "get", title, url, range)
    viewModelScope.launch(Dispatchers.IO) { DeviceSends.add(getApplication(), store, job) }
    notify(if (fresh) "Downloading “$title” again" else "“$title” to your CrossPoint", "Open File transfer on the reader (same Wi-Fi). It waits for the reader if it isn't there yet.")
}

/** Check all (count new chapters) or Update all (add them). */
internal fun AppViewModel.shelfAll(update: Boolean) {
    val job = DeviceSends.shelfJob(if (update) "updateAll" else "check", if (update) "Update all web novels" else "Check all web novels")
    viewModelScope.launch(Dispatchers.IO) { DeviceSends.add(getApplication(), store, job) }
}

/** Stops the web novel job between chapters (what's fetched is kept). */
internal fun AppViewModel.shelfStop() = io.github.prithirajn.readync.source.NovelShelf.stop.set(true)

internal fun AppViewModel.setShelfImages(on: Boolean) = viewModelScope.launch(Dispatchers.IO) {
    store.update { s -> s.copy(extras = if (on) s.extras - DeviceSends.SHELF_IMAGES else s.extras + (DeviceSends.SHELF_IMAGES to "0")) }
}

/** Reads the reader's web novel index now. */
internal fun AppViewModel.loadShelf(done: (Boolean) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
    val host = DeviceSends.reader(store)
    val lib = host?.let { runCatching { io.github.prithirajn.readync.source.NovelShelf.loadLibrary(it) }.getOrNull() }
    if (lib != null) store.update { s -> s.copy(extras = s.extras + (DeviceSends.SHELF_LIB to lib.toString())) }
    withContext(Dispatchers.Main) { done(lib != null) }
}

/** One page of search, browse or link results; [page] 1-based. Errors come back as text. */
internal fun AppViewModel.shelfFind(
    site: io.github.prithirajn.readync.source.NovelShelf.Src, query: String, list: String?, genre: String, page: Int,
    done: (List<io.github.prithirajn.readync.source.NovelShelf.Found>, String?) -> Unit,
) = viewModelScope.launch(Dispatchers.IO) {
    val shelf = io.github.prithirajn.readync.source.NovelShelf
    val r = runCatching {
        val link = shelf.storyLink(query)
        when {
            list != null -> shelf.browsePage(list, genre, page)
            link != null -> if (page == 1) listOf(shelf.peek(link)) else emptyList()
            else -> shelf.searchPage(site, query, page)
        }
    }
    withContext(Dispatchers.Main) { done(r.getOrDefault(emptyList()), r.exceptionOrNull()?.message) }
}
