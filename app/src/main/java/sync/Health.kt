package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.net.AuthException
import io.github.prithirajn.readync.net.NetworkException

/**
 * The health lights on the Services screen: one per linked tracker and one for
 * crosspoint-sync. Green is fine, amber wants a look, red is broken, grey is switched off.
 */
object Health {
    enum class Level { GOOD, WARN, BAD, OFF }

    /** A light's colour, a short title, and what it means for the user. */
    data class Status(val level: Level, val title: String, val detail: String)

    /** crosspoint-sync not reached for this long (while signed in) turns the light amber. */
    const val STALE_MS = 3 * 60 * 60 * 1000L

    fun tracker(s: Snapshot, id: String, name: String): Status? {
        val svc = s.service(id)
        if (!svc.linked) return null
        val failing = s.pending.values.count { it.service == id && it.tries > 0 }
        val waiting = s.pending.values.count { it.service == id }
        val toMatch = needsMatch(s, id)
        val review = toMatch.size
        return when {
            svc.needsReauth -> Status(Level.BAD, "$name needs you to sign in again", svc.lastError ?: "Its sign-in expired, so nothing is being sent. Tap Sign in.")
            !svc.enabled -> Status(Level.OFF, "Sync to $name is off", "Nothing is sent to $name until you switch it back on.")
            svc.lastError != null -> Status(Level.BAD, "$name had a problem", svc.lastError + if (failing > 0) "\n$failing update${if (failing == 1) "" else "s"} will be retried." else "")
            failing > 0 -> Status(Level.WARN, "$name is retrying", "$failing update${if (failing == 1) "" else "s"} didn't go through and will be tried again.")
            review > 0 -> Status(Level.WARN, "$name needs a match", "${titles(s, toMatch)} couldn't be matched on $name automatically. Open ${if (review == 1) "it" else "each"} in Library to pick one.")
            waiting > 0 -> Status(Level.GOOD, "$name is working", "$waiting update${if (waiting == 1) "" else "s"} will go out on the next sync.")
            else -> Status(Level.GOOD, "$name is healthy", if (svc.lastSync > 0) "Everything is up to date." else "Linked. It syncs on the next pass.")
        }
    }

    /** The books waiting for you to pick or confirm their match on tracker [id], newest first. */
    fun needsMatch(s: Snapshot, id: String): List<String> = s.links.values
        .filter { it.service == id && s.books[it.document]?.held != true && !io.github.prithirajn.readync.data.ownedByTracker(s.books[it.document], id) && ((it.externalId == null && it.note == "Needs a match") || (it.externalId != null && !it.confirmed && it.source != io.github.prithirajn.readync.data.LinkSource.NONE)) }
        .map { it.document }.distinct().sortedByDescending { s.books[it]?.timestamp ?: 0 }

    /** "Eden's Rise", "Eden's Rise and Slow Horses", "Eden's Rise, Slow Horses and 2 more". */
    fun titles(s: Snapshot, docs: List<String>): String {
        val names = docs.map { s.books[it]?.displayTitle ?: "a book" }
        return when (names.size) {
            0 -> "No book"
            1 -> names[0]
            2 -> "${names[0]} and ${names[1]}"
            else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
        }
    }

    fun source(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        if (s.account == null) return null
        val error = s.sourceError
        return when {
            error != null -> Status(Level.BAD, "crosspoint-sync had a problem", error)
            s.sourceOkAt == 0L -> Status(Level.WARN, "crosspoint-sync not reached yet", "It's checked on the next sync. Tap to check now.")
            now - s.sourceOkAt > STALE_MS -> Status(Level.WARN, "crosspoint-sync not reached lately", "The last good sync was a while ago; the phone may have been offline. Tap to check now.")
            else -> Status(Level.GOOD, "crosspoint-sync is healthy", "Your reading is coming through.")
        }
    }

    fun kosync(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val k = s.kosync ?: return null
        val host = k.server.removePrefix("https://").removePrefix("http://")
        val error = s.kosyncError
        return when {
            error != null -> Status(Level.BAD, "KOSync server had a problem", error)
            s.kosyncOkAt == 0L -> Status(Level.WARN, "KOSync server not checked yet", "$host is checked on the next sync. Tap to check now.")
            now - s.kosyncOkAt > STALE_MS -> Status(Level.WARN, "KOSync server not reached lately", "The last good check of $host was a while ago; the phone may have been offline. Tap to check now.")
            else -> Status(Level.GOOD, "KOSync server is healthy", "Newer progress on $host reaches your trackers.")
        }
    }

    fun moon(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        s.moon ?: return null
        val error = s.moonError
        return when {
            error == MOON_NO_FILES -> Status(Level.WARN, "No Moon+ Reader sync files yet", error)
            error != null -> Status(Level.BAD, "Moon+ Reader sync had a problem", error)
            s.moonOkAt == 0L -> Status(Level.WARN, "Moon+ Reader not checked yet", "It's checked on the next sync. Tap to check now.")
            now - s.moonOkAt > STALE_MS -> Status(Level.WARN, "Moon+ Reader not reached lately", "The last good check was a while ago; the phone may have been offline. Tap to check now.")
            else -> Status(Level.GOOD, "Moon+ Reader is healthy", "Newer progress in Moon+ Reader reaches your trackers.")
        }
    }

    fun koHl(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        s.koHl ?: return null
        val error = s.koHlError
        return when {
            error == KOHL_NO_FILES -> Status(Level.WARN, "No KOReader highlight files yet", error)
            error != null -> Status(Level.BAD, "KOReader highlights had a problem", error)
            s.koHlOkAt == 0L -> Status(Level.WARN, "KOReader highlights not checked yet", "They're checked on the next sync. Tap to check now.")
            now - s.koHlOkAt > STALE_MS -> Status(Level.WARN, "KOReader highlights not reached lately", "The last good check was a while ago; the phone may have been offline. Tap to check now.")
            // The storage hid a change (11 Dec): said, while every file is read on each sync.
            (s.extras[KOHL_STALE]?.toLongOrNull() ?: 0L) * 1000 > now - STALE_FOR_S * 1000 -> Status(Level.WARN, "Your storage isn't reporting KOReader's changes",
                "A KOReader file changed while your storage still gave its old date, size and tag, so Readync now reads every KOReader file on each sync (a little slower) for a week. Nothing is missed.")
            else -> Status(Level.GOOD, "KOReader highlights are healthy", "New highlights from KOReader come in on every sync.")
        }
    }

    fun koLocal(s: Snapshot): Status? {
        s.koLocal ?: return null
        val error = s.koLocalError
        return when {
            error == KOLOCAL_NO_FILES -> Status(Level.WARN, "No KOReader sidecars in that folder", error)
            error != null -> Status(Level.BAD, "Couldn't read KOReader's folder", error)
            s.koLocalOkAt == 0L -> Status(Level.WARN, "KOReader folder not read yet", "It's read on the next sync. Tap to read it now.")
            else -> Status(Level.GOOD, "KOReader folder is readable", "New highlights from KOReader on this device come in on every sync.")
        }
    }

    const val KOLOCAL_NO_FILES = "No KOReader sidecar folders (\u201C.sdr\u201D) found there. Pick the folder your books are in, or koreader/docsettings if KOReader keeps its book settings there. Open a book in KOReader once so it has one."

    const val KOHL_NO_FILES = "Connected, but no KOReader highlight files were found yet. Set HighlightSync or AnnotationSync to sync to this storage, sync a book in KOReader, or type the folder here."

    fun describeKoHl(e: Exception): String = when (e) {
        is AuthException -> "The WebDAV server rejected the email or app password. Remove KOReader highlights here and add them again with a new app password."
        is NetworkException -> "Couldn't reach the WebDAV server (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading KOReader's highlight files."
    }

    const val MOON_NO_FILES = "Connected, but no Moon+ Reader sync files were found yet. In Moon+ Reader, turn on sync to WebDAV with the same address and account, then read a page of any book."

    fun describeMoon(e: Exception): String = when (e) {
        is AuthException -> "The WebDAV server rejected the email or app password. Remove Moon+ Reader here and add it again with a new app password."
        is NetworkException -> "Couldn't reach the WebDAV server (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading Moon+ Reader's sync files."
    }

    fun describeKosync(e: Exception): String = when (e) {
        is AuthException -> "The KOSync server rejected your username or password. Remove it and add it again."
        is NetworkException -> "Couldn't reach the KOSync server (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading the KOSync server."
    }

    /** What went wrong reading crosspoint-sync, in words for the light. */
    fun describeSource(e: Exception): String = when (e) {
        is AuthException -> "The server rejected your username or password. Sign out and sign in again."
        is NetworkException -> "Couldn't reach the server (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading your progress."
    }

    fun kindle(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val k = s.kindle ?: return null
        val error = s.kindleError
        return when {
            !k.enabled -> Status(Level.OFF, "Kindle sync is off", "Nothing is read from ${k.domain} until you switch it back on.")
            error != null -> Status(Level.BAD, "Amazon Kindle needs attention", error)
            s.kindleOkAt == 0L -> Status(Level.WARN, "Amazon Kindle not checked yet", "${k.domain} is checked on the next sync. Tap to check now.")
            now - s.kindleOkAt > STALE_MS -> Status(Level.WARN, "Amazon Kindle not checked lately", "The last good check of ${k.domain} was a while ago. Tap to check now.")
            else -> Status(Level.GOOD, "Amazon Kindle is healthy", "Reading progress and highlights from ${k.domain} are syncing.")
        }
    }

    fun describeKindle(e: Exception): String = when (e) {
        is AuthException -> "Amazon requires you to sign in again. Tap Sign in on the Amazon Kindle card."
        is NetworkException -> "Couldn't reach Amazon Kindle (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading your Amazon Kindle library."
    }

    fun mihon(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val m = s.mihon ?: return null
        val error = s.mihonError
        return when {
            !m.enabled -> Status(Level.OFF, "Mihon sync is off", "Its backups aren't read until you switch it back on.")
            error != null -> Status(Level.BAD, "Mihon needs attention", error)
            s.mihonOkAt == 0L -> Status(Level.WARN, "Mihon not read yet", "Its newest backup is read on the next sync. Tap to read it now.")
            m.backupAt > 0 && now / 1000 - m.backupAt > 3 * 86_400 && m.folder.isBlank() -> Status(Level.WARN, "Mihon's backup is old", "The last backup you shared is from a few days ago. In Mihon, Create backup and share it to Readync (or choose its backup folder here).")
            m.backupAt > 0 && now / 1000 - m.backupAt > 3 * 86_400 -> Status(Level.WARN, "Mihon's backup is old", "The newest backup is from a few days ago. Mihon makes them on its own schedule (Settings \u2192 Data and storage \u2192 Automatic backups); daily keeps volumes current.")
            else -> Status(Level.GOOD, "Mihon is healthy", "Chapters you read in Mihon reach your trackers as volumes.")
        }
    }

    /** Mihon on another device, through Send to Readync. */
    fun mihonSend(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val p = s.mangaLinks.sendPair ?: return null
        val n = now / 1000
        return when {
            p.error != null -> Status(Level.WARN, "Couldn't check for sent reading", "${p.error}. It's tried again every 15 minutes.")
            p.receivedAt == 0L -> Status(Level.WARN, "Nothing sent yet", "On your other device, share a Mihon backup to Send to Readync.")
            n - p.sentAt > 7 * 86_400 -> Status(Level.WARN, "Last sent a while ago", "The last reading from ${p.from ?: "your other device"} was sent over a week ago.")
            else -> Status(Level.GOOD, "Your other device is paired", "What it sends reaches your trackers as volumes and issues.")
        }
    }

    fun mangaUpdates(s: Snapshot): Status? {
        val m = s.mangaUpdates ?: return null
        val error = s.mangaUpdatesError
        return when {
            !m.enabled -> Status(Level.OFF, "MangaUpdates is off", "Chapters aren't sent until you switch it back on.")
            error != null -> Status(Level.BAD, "MangaUpdates needs attention", error)
            else -> Status(Level.GOOD, "MangaUpdates is linked", "The chapter you're on in Mihon is sent to your Reading list.")
        }
    }

    fun anilist(s: Snapshot): Status? {
        val a = s.anilist ?: return null
        val error = s.anilistError
        return when {
            !a.read && !a.send -> Status(Level.OFF, "AniList is off", "Your list isn't read and nothing is sent until you switch one back on.")
            error != null -> Status(Level.BAD, "AniList needs attention", error)
            s.anilistOkAt == 0L -> Status(Level.WARN, "AniList not read yet", "Your list is read on the next sync. Tap to read it now.")
            else -> Status(Level.GOOD, "AniList is linked as ${a.name}", "Chapters Mihon sends to AniList from any device reach your trackers as volumes and issues.")
        }
    }

    fun mal(s: Snapshot): Status? {
        val a = s.mal ?: return null
        val error = s.malError
        return when {
            !a.read && !a.send -> Status(Level.OFF, "MyAnimeList is off", "Your list isn't read and nothing is sent until you switch one back on.")
            error != null -> Status(Level.BAD, "MyAnimeList needs attention", error)
            s.malOkAt == 0L -> Status(Level.WARN, "MyAnimeList not read yet", "Your list is read on the next sync. Tap to read it now.")
            else -> Status(Level.GOOD, "MyAnimeList is linked as ${a.name}", "Chapters on your MAL list reach your trackers as volumes; chapters read here go to MAL.")
        }
    }

    fun audible(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val a = s.audible ?: return null
        val label = "Audible ${a.store}"
        val error = s.audibleError
        return when {
            !a.enabled -> Status(Level.OFF, "Audible sync is off", "Nothing is read from $label until you switch it back on.")
            error != null -> Status(Level.BAD, "Audible needs attention", error)
            s.audibleOkAt == 0L -> Status(Level.WARN, "Audible not checked yet", "$label is checked on the next sync. Tap to check now.")
            now - s.audibleOkAt > STALE_MS -> Status(Level.WARN, "Audible not checked lately", "The last good check of $label was a while ago. Tap to check now.")
            else -> Status(Level.GOOD, "Audible is healthy", "What you're listening to on $label is syncing.")
        }
    }

    fun describeAudible(e: Exception): String = when (e) {
        is AuthException -> "Audible needs you to sign in again. Tap Sign in on the Audible page."
        is NetworkException -> "Couldn't reach Audible (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading your Audible library."
    }

    fun koSsh(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val k = s.koSsh ?: return null
        val error = s.koSshError
        return when {
            !k.enabled -> Status(Level.OFF, "KOReader over Wi-Fi is off", "Nothing is read from or given to KOReader on ${k.host} until you switch it back on.")
            error != null -> Status(Level.BAD, "KOReader over Wi-Fi needs attention", error)
            s.koSshOkAt == 0L -> Status(Level.WARN, "KOReader not reached yet", "It's reached on the next sync while the device is awake on this Wi-Fi. Tap to try now.")
            now - s.koSshOkAt > 7 * 86_400_000L -> Status(Level.WARN, "KOReader not reached lately", "The device hasn't been awake on this Wi-Fi with KOReader's SSH server on for a while. Tap to try now.")
            else -> Status(Level.GOOD, "KOReader over Wi-Fi is working", s.koSshInfo ?: "Highlights and bookmarks go both ways.")
        }
    }

    fun describeKoSsh(e: Exception): String = when (e) {
        is AuthException, is NetworkException -> e.message ?: "Couldn't reach KOReader"
        else -> e.message ?: "Something went wrong with KOReader over Wi-Fi."
    }

    fun hoopla(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val h = s.hoopla ?: return null
        val error = s.hooplaError
        return when {
            !h.enabled -> Status(Level.OFF, "hoopla sync is off", "Nothing is read from hoopla until you switch it back on.")
            error != null -> Status(Level.BAD, "hoopla needs attention", error)
            s.hooplaOkAt == 0L -> Status(Level.WARN, "hoopla not checked yet", "Your hoopla borrows are checked on the next sync. Tap to check now.")
            now - s.hooplaOkAt > STALE_MS -> Status(Level.WARN, "hoopla not checked lately", "The last good check of hoopla was a while ago. Tap to check now.")
            else -> Status(Level.GOOD, "hoopla is healthy", "Your hoopla borrows, progress and highlights are syncing.")
        }
    }

    fun describeHoopla(e: Exception): String = when (e) {
        is AuthException -> "hoopla needs you to sign in again. Tap Sign in again on the hoopla page."
        is NetworkException -> "Couldn't reach hoopla (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading your hoopla borrows."
    }

    fun everand(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val e = s.everand ?: return null
        val error = s.everandError
        return when {
            !e.enabled -> Status(Level.OFF, "Everand sync is off", "Nothing is read from Everand until you switch it back on.")
            error != null -> Status(Level.BAD, "Everand needs attention", error)
            s.everandOkAt == 0L -> Status(Level.WARN, "Everand not checked yet", "Your Everand titles are checked on the next sync. Tap to check now.")
            now - s.everandOkAt > STALE_MS -> Status(Level.WARN, "Everand not checked lately", "The last good check of Everand was a while ago. Tap to check now.")
            else -> Status(Level.GOOD, "Everand is healthy", "What you're reading and listening to on Everand is syncing.")
        }
    }

    fun describeEverand(e: Exception): String = when (e) {
        is AuthException -> "Everand needs you to sign in again. Tap Sign in again on the Everand page."
        is NetworkException -> "Couldn't reach Everand (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading your Everand titles."
    }

    fun libby(s: Snapshot, now: Long = System.currentTimeMillis()): Status? {
        val l = s.libby ?: return null
        val label = l.name ?: "Libby"
        val error = s.libbyError
        return when {
            !l.enabled -> Status(Level.OFF, "Libby sync is off", "Nothing is read from $label until you switch it back on.")
            error != null -> Status(Level.BAD, "Libby needs attention", error)
            s.libbyOkAt == 0L -> Status(Level.WARN, "Libby not checked yet", "$label is checked on the next sync. Tap to check now.")
            now - s.libbyOkAt > STALE_MS -> Status(Level.WARN, "Libby not checked lately", "The last good check of $label was a while ago. Tap to check now.")
            else -> Status(Level.GOOD, "Libby is healthy", "Loans, reading progress, and highlights from $label are syncing.")
        }
    }

    fun describeLibby(e: Exception): String = when (e) {
        is AuthException -> "Your Libby session expired. Tap Link on the Libby card to reconnect."
        is NetworkException -> "Couldn't reach Libby (${e.message ?: "offline"}). It's retried on the next sync."
        else -> e.message ?: "Something went wrong reading your Libby shelf."
    }
}
