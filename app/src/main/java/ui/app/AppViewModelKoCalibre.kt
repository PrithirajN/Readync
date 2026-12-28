package io.github.prithirajn.readync.ui

import io.github.prithirajn.readync.sync.KoCalibreReceive

/** Listening for KOReader's "Calibre wireless connect" for a while (see [KoCalibreReceive]). */
internal fun AppViewModel.koCalibreStart() = KoCalibreReceive.start(getApplication())

internal fun AppViewModel.koCalibreStop() {
    KoCalibreReceive.stop(getApplication())
    store.update { it.copy(extras = it.extras - KoCalibreReceive.UNTIL) }
}

/** The password KOReader's Calibre connection must give (KOReader: Calibre › Wireless settings › Set password); blank for none. */
internal fun AppViewModel.setKoCalibrePassword(p: String) {
    store.update { s -> s.copy(extras = if (p.isBlank()) s.extras - KoCalibreReceive.PASSWORD else s.extras + (KoCalibreReceive.PASSWORD to p)) }
}

/** Where you read in KOReader (the KOReader page's question): "here", "reader", "plugin", or null. */
internal fun AppViewModel.setKoWhere(where: String?) {
    store.update { s -> s.copy(extras = if (where == null) s.extras - KO_WHERE else s.extras + (KO_WHERE to where)) }
}

// KOReader over Wi-Fi with nothing installed: its XMNote export and WebDAV (KoWifiReceive).
internal fun AppViewModel.koWifiStart() = io.github.prithirajn.readync.sync.KoWifiReceive.start(getApplication())

internal fun AppViewModel.koWifiStop() {
    io.github.prithirajn.readync.sync.KoWifiReceive.stop(getApplication())
    store.update { it.copy(extras = it.extras - io.github.prithirajn.readync.sync.KoWifiReceive.UNTIL) }
}
