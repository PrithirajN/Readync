package io.github.prithirajn.readync.sync

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import io.github.prithirajn.readync.trackers.PlayBooksSeen

/**
 * Exact audiobook progress (5.27.0). Play Books shares where you are in an audiobook with Android
 * (its media session: position and length to the millisecond, for the whole book), as it does for
 * the lock screen. Android lets an app see media sessions only with Notification access, so this
 * is a notification listener that never looks at notifications: it only follows Play Books' player.
 *
 * Reading: while the player is open, the percent goes into PlayBooksSeen (the same store as the
 * screen reader, so finished, rereads and tracker sync work the same) and a sync is asked for.
 * Sending: PlayBooksWatcher opens the player, then [seek] jumps to the spot in one go (Play Books
 * doesn't list seeking among its controls, but does it; tested 27 Dec on 401521).
 *
 * Play Books only has an active session while its player is open on this phone; there's no way
 * to wake it from outside (its media browser refuses other apps), so the screen reader still opens it.
 */
object PlayBooksAudio {
    private const val PREFS = "playbooks_audio"

    fun component(c: Context) = ComponentName(c, PlayBooksListener::class.java)

    /** Notification access is on for Readync in Android's settings. */
    fun enabled(c: Context): Boolean {
        val on = android.provider.Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        val me = component(c)
        return on.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == me }
    }

    /** You turned it on from Readync (so Readync can say when Android turned it off). */
    fun wanted(c: Context) = io.github.prithirajn.readync.Edition.playBooks && c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("wanted", false)
    fun setWanted(c: Context, on: Boolean) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("wanted", on).apply()

    /** Play Books' player, when it's open and Readync may see it. */
    fun controller(c: Context): MediaController? = runCatching {
        if (!enabled(c)) return null
        c.getSystemService(MediaSessionManager::class.java).getActiveSessions(component(c)).firstOrNull { it.packageName == PlayBooksSeen.PACKAGE }
    }.getOrNull()

    data class Spot(val title: String, val author: String?, val positionMs: Long, val durationMs: Long, val playing: Boolean) {
        val percent get() = if (durationMs <= 0) 0 else (positionMs * 100 / durationMs).toInt().coerceIn(0, 100)
    }

    /** Where the open audiobook is now (the session's title is the chapter; the book is the album). */
    fun spot(mc: MediaController): Spot? {
        val md = mc.metadata ?: return null
        if (md.getString("type")?.let { it != "AUDIOBOOK" } == true) return null
        val title = md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: return null
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val st = mc.playbackState ?: return null
        if (dur <= 0 || st.state == PlaybackState.STATE_NONE) return null
        val playing = st.state == PlaybackState.STATE_PLAYING
        var pos = st.position
        if (playing && st.lastPositionUpdateTime > 0) pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        return Spot(title, md.getString(MediaMetadata.METADATA_KEY_ARTIST), pos.coerceIn(0, dur), dur, playing)
    }

    /**
     * Moves the open audiobook [title] to [percent]. Null when it went; otherwise why not (its player
     * isn't open yet, Readync can't see it, or another book is open). Doesn't wait for the player to
     * finish loading: the length is enough.
     */
    fun seek(c: Context, title: String, percent: Int): String? {
        if (!enabled(c)) return "no Notification access"
        val mc = controller(c) ?: return "no player"
        val md = mc.metadata ?: return "player not ready"
        val book = md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: return "player not ready"
        if (Matcher.bookKey(book) != Matcher.bookKey(title)) return "another book is open"
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 } ?: return "player not ready"
        mc.transportControls.seekTo(dur * percent.coerceIn(0, 100) / 100)
        return null
    }

    fun pause(c: Context) { controller(c)?.transportControls?.pause() }

    /** Keeps what the player shows, like the screen reader keeps a library row; true when it changed. */
    internal fun keep(c: Context, s: Spot): Boolean =
        PlayBooksSeen.keep(c, listOf(PlayBooksSeen.Row(s.title, s.author, s.percent, false)), null) > 0

    @Volatile private var lastSync = 0L

    /** A sync, at most once a minute (Play Books' books come in through Google Books' library read). */
    internal fun askSync(c: Context) {
        val now = System.currentTimeMillis()
        if (now - lastSync < 60_000) return
        lastSync = now
        runCatching {
            val app = c.applicationContext as? io.github.prithirajn.readync.ReadyncApp
            app?.store?.updateService(io.github.prithirajn.readync.trackers.GoogleBooksTracker.id) { if (it.linked) it.copy(importReading = true) else it }
        }
        SyncWorker.runNow(c.applicationContext)
    }
}

/**
 * Android hands media sessions only to notification listeners. This one ignores every
 * notification (nothing below reads them) and only follows Play Books' audiobook player.
 */
class PlayBooksListener : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaController? = null
    private var sessions: MediaSessionManager? = null

    private val changed = MediaSessionManager.OnActiveSessionsChangedListener { list -> follow(list) }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = note()
        override fun onMetadataChanged(metadata: MediaMetadata?) = note()
        override fun onSessionDestroyed() { player = null; main.removeCallbacks(tick) }
    }

    /** Once a minute while it plays. */
    private val tick = object : Runnable {
        override fun run() { note(); if (player?.playbackState?.state == PlaybackState.STATE_PLAYING) main.postDelayed(this, 60_000) }
    }

    override fun onListenerConnected() {
        runCatching {
            val m = getSystemService(MediaSessionManager::class.java)
            sessions = m
            m.addOnActiveSessionsChangedListener(changed, PlayBooksAudio.component(this), main)
            follow(m.getActiveSessions(PlayBooksAudio.component(this)))
        }
    }

    override fun onListenerDisconnected() {
        runCatching { sessions?.removeOnActiveSessionsChangedListener(changed) }
        player?.unregisterCallback(callback); player = null
        main.removeCallbacksAndMessages(null)
    }

    private fun follow(list: List<MediaController>?) {
        val books = list?.firstOrNull { it.packageName == PlayBooksSeen.PACKAGE }
        if (books?.sessionToken == player?.sessionToken) return
        player?.unregisterCallback(callback)
        player = books
        books?.registerCallback(callback, main)
        note()
    }

    private var lastKept = ""

    private fun note() {
        val mc = player ?: return
        val s = PlayBooksAudio.spot(mc) ?: return
        main.removeCallbacks(tick)
        // Just opened, the player can say 0 before it has loaded your place: not a real 0.
        if (!s.playing && s.positionMs < 1000) return
        if (s.playing) main.postDelayed(tick, 60_000)
        // Only a whole percent moving counts (Readync keeps percents), and not twice for the same one.
        val key = "${s.title}|${s.percent}"
        if (key == lastKept) return
        lastKept = key
        if (PlayBooksAudio.keep(applicationContext, s)) PlayBooksAudio.askSync(applicationContext)
    }
}
