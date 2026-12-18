package io.github.prithirajn.readync.sync

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.provider.Settings

/**
 * Reading mode, for a reading session: the phone goes quiet (Do Not Disturb, priority only, put
 * back as it was after), and a soft rain-like hush plays if you want it. Both remembered.
 */
object ReadingMode {
    private fun prefs(c: Context) = c.getSharedPreferences("reading-mode", Context.MODE_PRIVATE)
    fun quietWanted(c: Context) = prefs(c).getBoolean("quiet", false)
    fun hushWanted(c: Context) = prefs(c).getBoolean("hush", false)
    fun setQuiet(c: Context, on: Boolean) = prefs(c).edit().putBoolean("quiet", on).apply()
    fun setHush(c: Context, on: Boolean) = prefs(c).edit().putBoolean("hush", on).apply()

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)
    fun allowed(c: Context) = nm(c).isNotificationPolicyAccessGranted
    fun askAccess(c: Context) { runCatching { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    private var before: Int? = null

    /** Do Not Disturb on (priority only), remembering what it was. */
    fun quiet(c: Context) {
        if (!allowed(c) || before != null) return
        val n = nm(c)
        before = n.currentInterruptionFilter
        if (n.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) runCatching { n.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
    }

    /** Back as it was before the session. */
    fun restore(c: Context) {
        val b = before ?: return
        before = null
        if (allowed(c)) runCatching { nm(c).setInterruptionFilter(b) }
    }

    @Volatile private var track: AudioTrack? = null
    @Volatile private var playing = false

    /** A soft, low hush like steady rain (brown noise, made on the phone), until [stopHush]. */
    fun hush() {
        if (playing) return
        playing = true
        Thread {
            val rate = 22050
            val size = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
            val t = runCatching { AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(size).build() }.getOrNull()
            // No audio output to be had (another app holds it, a device without one): quietly nothing.
            if (t == null) { playing = false; return@Thread }
            track = t
            runCatching { t.play() }
            val buf = ShortArray(2048)
            var last = 0.0
            val rnd = java.util.Random()
            var fade = 0.0
            while (playing) {
                for (i in buf.indices) {
                    last = (last + 0.02 * (rnd.nextDouble() * 2 - 1)) / 1.02
                    fade = (fade + 1.0 / (rate * 3)).coerceAtMost(1.0)
                    buf[i] = (last * 3.5 * fade * 9000).toInt().coerceIn(-32000, 32000).toShort()
                }
                if (runCatching { t.write(buf, 0, buf.size) }.getOrDefault(-1) < 0) break
            }
            runCatching { t.stop() }; runCatching { t.release() }; track = null
        }.apply { isDaemon = true }.start()
    }

    fun stopHush() { playing = false }
}
