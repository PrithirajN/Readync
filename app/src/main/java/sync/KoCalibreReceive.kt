package io.github.prithirajn.readync.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.prithirajn.readync.R
import io.github.prithirajn.readync.ReadyncApp
import io.github.prithirajn.readync.source.KoCalibre
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Receiving from KOReader's own "Calibre wireless connect" (see [KoCalibre]), 20 Dec: Readync
 * listens for a while (15 minutes, shown in a notification), KOReader on a reader on the same
 * network (home Wi-Fi or this phone's hotspot) connects, and its books' settings files are taken
 * and kept here; the next sync reads them like KOReader's files on this phone. Settings in
 * [Snapshot.extras]: the password, and how the last one went.
 */
object KoCalibreReceive {
    /** Whether something came in this way, or by KOReader's exports ([KoWifiReceive]): both are kept here and read by the KOReader sync. */
    fun received(s: io.github.prithirajn.readync.data.Snapshot): Boolean =
        s.extras.containsKey(OK_AT) || s.extras.containsKey(KoWifiReceive.OK_AT)

    /**
     * Whether KOReader's own data comes in by any of its ways: a folder here, a sync plugin, SSH, Calibre
     * or its exports. The one place that says so: the sync had its own list without the exports, so books
     * received that way alone never reached the library (28 Dec).
     */
    fun readerOn(s: io.github.prithirajn.readync.data.Snapshot): Boolean =
        s.koHl != null || s.koLocal != null || s.koSsh?.enabled == true || received(s)

    const val PASSWORD = "koCal.password"
    const val INFO = "koCal.info"
    const val OK_AT = "koCal.okAt"
    const val ERROR = "koCal.error"
    const val UNTIL = "koCal.until"
    private const val CHANNEL = "ko-calibre"
    internal const val NOTE = 7311
    private const val WORK = "ko-calibre-receive"
    const val MINUTES = 15

    /** True only while this app's listener runs (an update or a stopped app leaves "until" behind; this says it's gone). */
    @Volatile var running = false

    /** Received books' settings files, kept until read: "<dir>/index.json" (key -> file, time) and the files. */
    @Volatile var dir: File? = null

    fun start(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<KoCalibreWorker>().build())
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    internal fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            ?.createNotificationChannel(NotificationChannel(CHANNEL, "Receiving from KOReader", NotificationManager.IMPORTANCE_LOW))
    }

    internal fun note(context: Context, text: String): ForegroundInfo {
        channel(context)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(io.github.prithirajn.readync.ui.NotifyLook.icon(R.drawable.ic_stat_sync)).setColor(io.github.prithirajn.readync.ui.NotifyLook.color)
            .setContentTitle("Waiting for KOReader")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTE, n)
    }

    /** Keeps what came in, replacing what an earlier connection brought for the same files. */
    fun save(r: KoCalibre.Received) = saveItems(r.items, r.deviceName)

    /** Keeps books' settings files (also from KOReader's XMNote export over Wi-Fi, [KoWifiReceive]). */
    @Synchronized
    fun saveItems(items: List<KoCalibre.Item>, device: String) {
        val d = dir ?: return
        d.mkdirs()
        val idx = index()
        for (it in items) {
            val name = Integer.toHexString(it.key.hashCode()) + "-" + it.key.length + ".lua"
            File(d, name).writeText(it.text)
            idx.put(it.key, JSONObject().put("file", name).put("time", it.time).put("device", device))
        }
        File(d, "index.json").writeText(idx.toString())
    }

    @Synchronized
    fun index(): JSONObject = dir?.let { File(it, "index.json") }?.takeIf { it.exists() }
        ?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: JSONObject()

    /** What's kept: key -> (text, time, device). */
    @Synchronized
    fun kept(): List<Triple<String, Pair<String, Long>, String>> {
        val d = dir ?: return emptyList()
        val idx = index()
        return idx.keys().asSequence().mapNotNull { k ->
            val o = idx.optJSONObject(k) ?: return@mapNotNull null
            val text = File(d, o.optString("file")).takeIf { it.exists() }?.readText() ?: return@mapNotNull null
            Triple(k, text to o.optLong("time"), o.optString("device", "KOReader"))
        }.toList()
    }

    /** One line for the card: what came in. */
    fun describe(r: KoCalibre.Received): String = listOfNotNull(
        r.deviceName,
        "${r.items.size} book${if (r.items.size == 1) "" else "s"}' settings",
        if (r.koDir == null) "KOReader's folder not reachable: set its Calibre inbox to the reader's whole storage" else null,
        if (r.outside > 0) "${r.outside} outside the inbox" else null,
    ).joinToString(" \u00B7 ")
}

/** Listens for KOReader for [KoCalibreReceive.MINUTES] minutes (see [KoCalibreReceive]). */
class KoCalibreWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo = KoCalibreReceive.note(applicationContext, "Starting\u2026")

    override suspend fun doWork(): Result = io.github.prithirajn.readync.sync.AppBusy.job("KOReader over calibre") { work() }

    private suspend fun work(): Result {
        val app = applicationContext as ReadyncApp
        val store = app.store
        val until = System.currentTimeMillis() + KoCalibreReceive.MINUTES * 60_000L
        store.update { it.copy(extras = it.extras + (KoCalibreReceive.UNTIL to until.toString())) }
        runCatching { setForeground(KoCalibreReceive.note(applicationContext, "In KOReader: Calibre \u203A Connect. Listening for ${KoCalibreReceive.MINUTES} minutes.")) }
        // Broadcasts on Wi-Fi reach an app only while it holds this.
        val lock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createMulticastLock("readync-koreader")?.apply { setReferenceCounted(false); runCatching { acquire() } }
        var got = 0
        val listener = KoCalibre.Listener("Readync on ${Build.MODEL}", { c ->
            try {
                c.handshake(store.snapshot.extras[KoCalibreReceive.PASSWORD])
                val r = KoCalibre.collect(c)
                c.finish()
                KoCalibreReceive.save(r)
                got++
                store.update { it.copy(extras = it.extras + mapOf(
                    KoCalibreReceive.INFO to KoCalibreReceive.describe(r),
                    KoCalibreReceive.OK_AT to System.currentTimeMillis().toString(),
                ) - KoCalibreReceive.ERROR) }
                store.log(null, "KOReader (Calibre connection): ${KoCalibreReceive.describe(r)}")
                SyncWorker.runNow(applicationContext)
            } catch (e: Exception) {
                store.update { it.copy(extras = it.extras + (KoCalibreReceive.ERROR to (e.message ?: "The connection from KOReader broke off"))) }
                store.log(null, "KOReader (Calibre connection): ${e.message}", error = true)
            }
        })
        KoCalibreReceive.running = true
        try {
            withContext(Dispatchers.IO) { listener.start() }
            while (System.currentTimeMillis() < until && !isStopped) {
                delay(2_000)
                if (got > 0) runCatching { setForeground(KoCalibreReceive.note(applicationContext, "Received from KOReader $got time${if (got == 1) "" else "s"}. Still listening.")) }
            }
        } finally {
            KoCalibreReceive.running = false
            listener.stop()
            runCatching { lock?.release() }
            store.update { it.copy(extras = it.extras - KoCalibreReceive.UNTIL) }
        }
        return Result.success()
    }
}
