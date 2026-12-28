package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.Edition
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.Store
import io.github.prithirajn.readync.trackers.GoogleBooksTracker

/**
 * 5.28.2: the public versions have no Google sign-in for Google Books any more. Whoever had it:
 *  - Play Books version: carries on, reading the Play Books app on the phone.
 *  - Main download: Google Books is taken off the list, its books stay in the Library, and a notice
 *    says how to get the Play Books version, which picks it up again by itself ([MOVED]).
 * Looked at on every start, since a restored backup can bring the old sign-in back.
 */
object PlayBooksMove {
    const val MOVED = "playbooks.moved"
    const val TOLD = "playbooks.told"
    private const val ID = "googlebooks"

    fun run(store: Store) {
        if (Edition.full) return
        store.update { s -> moved(s, Edition.playBooks) }
    }

    internal fun moved(s: Snapshot, playBooks: Boolean): Snapshot {
        val svc = s.service(ID)
        val here = svc.linked && GoogleBooksTracker.isLocalLink(svc.credential)
        if (playBooks) {
            if (here || (!svc.linked && s.extras[MOVED] == null)) return s
            val l = GoogleBooksTracker.localLink()
            return clean(s).copy(
                services = s.services + (ID to svc.copy(linked = true, credential = l.credential, account = l.account, needsReauth = false, lastError = null, importReading = true)),
                extras = s.extras - MOVED - TOLD,
            )
        }
        if (!svc.linked) return s
        return clean(s).copy(services = s.services - ID, extras = s.extras + (MOVED to "1") - TOLD)
    }

    /** Nothing waits to be sent to Google Books, and no match there is asked about. */
    private fun clean(s: Snapshot) = s.copy(
        pending = s.pending.filterValues { it.service != ID },
        links = s.links.filterValues { it.service != ID || (it.externalId != null && it.confirmed) || it.source == LinkSource.NONE },
    )
}
