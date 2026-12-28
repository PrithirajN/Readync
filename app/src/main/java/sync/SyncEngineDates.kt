package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.SendEvent
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.NetworkException
import io.github.prithirajn.readync.trackers.Session
import io.github.prithirajn.readync.trackers.Trackers

/**
 * Read days a tracker didn't keep, tried again once a day (25 Dec diagnostics: Untethered Sky, Time War
 * and Tender Is the Flesh kept "Dates not set on StoryGraph" from before StoryGraph's dates were fixed,
 * and The Devils "Goodreads didn't keep the finish date"; a finished book never changes again, so its
 * days were never sent again). For finished books only; a start day only where none went yet.
 */
internal fun SyncEngine.retryDates() {
    if (!PostingDevice.isThis(store.snapshot)) return
    val today = java.time.LocalDate.now().toString()
    for (t in Trackers.all) {
        if (!t.takesDates) continue
        val svc = store.snapshot.service(t.id)
        if (!svc.linked || !svc.enabled || svc.needsReauth || resting(t.id)) continue
        val waiting = store.snapshot.links.values.filter { l ->
            l.service == t.id && l.externalId != null && l.note?.startsWith("Dates not set on") == true &&
                store.snapshot.extras["dates.again.${l.key}"] != today
        }
        if (waiting.isEmpty()) continue
        val session = Session(svc.credential).also { it.visibility = svc.visibility }
        for (l in waiting.take(5)) {
            if (SyncEngine.syncWanted) return
            val b = store.snapshot.books[l.document] ?: continue
            if (b.status != ReadStatus.FINISHED || b.held) continue
            val finished = day(b.finishedAt) ?: continue
            val startSent = l.datesSent?.substringBefore('|')?.takeIf { it.isNotBlank() }
                ?: store.snapshot.sent[l.key]?.lastOrNull { it.other?.contains("started ") == true }?.let { "sent" }
            val started = if (startSent == null) day(b.startedAt)?.takeIf { !it.isAfter(finished) } else null
            store.update { s -> s.copy(extras = s.extras + ("dates.again.${l.key}" to today)) }
            try {
                t.setDates(session, l, started, finished)
                val key = "${started ?: l.datesSent?.substringBefore('|').orEmpty()}|$finished"
                store.putLink(l.copy(datesSent = key, note = null))
                val what = listOfNotNull(started?.let { "started $it" }, "finished $finished").joinToString(", ")
                store.log(t.id, "${b.displayTitle}: $what (tried again)")
                recordSent(t.id, b.document, SendEvent(at = System.currentTimeMillis(), other = what))
            } catch (e: AuthException) {
                throw e
            } catch (e: NetworkException) {
                return
            } catch (e: Exception) {
                store.putLink(l.copy(note = "Dates not set on ${t.name}: ${e.message}"))
            }
        }
        SyncEngine.keepSession(store, t.id, session)
    }
}
