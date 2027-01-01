package io.github.prithirajn.readync.send

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The pairing and what was last sent, kept in this app's own settings. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("send", Context.MODE_PRIVATE)
    var topic: String? get() = p.getString("topic", null); set(v) = p.edit().putString("topic", v).apply()
    var key: String? get() = p.getString("key", null); set(v) = p.edit().putString("key", v).apply()
    var relay: String get() = p.getString("relay", null) ?: RELAY; set(v) = p.edit().putString("relay", v).apply()
    var name: String get() = p.getString("name", null) ?: Build.MODEL.orEmpty(); set(v) = p.edit().putString("name", v).apply()
    var folder: String? get() = p.getString("folder", null); set(v) = p.edit().putString("folder", v).apply()
    /** The newest automatic backup already sent: its name, date and size. */
    var folderSent: String? get() = p.getString("folderSent", null); set(v) = p.edit().putString("folderSent", v).apply()
    var lastAt: Long get() = p.getLong("lastAt", 0); set(v) = p.edit().putLong("lastAt", v).apply()
    var lastSeries: Int get() = p.getInt("lastSeries", 0); set(v) = p.edit().putInt("lastSeries", v).apply()
    var lastHow: String? get() = p.getString("lastHow", null); set(v) = p.edit().putString("lastHow", v).apply()
    /** When Mihon made the backup last sent (its file's time); 0 when not known. */
    var lastMade: Long get() = p.getLong("lastMade", 0); set(v) = p.edit().putLong("lastMade", v).apply()
    var error: String? get() = p.getString("error", null); set(v) = p.edit().putString("error", v).apply()
    var checkedUpdatesAt: Long get() = p.getLong("updatesAt", 0); set(v) = p.edit().putLong("updatesAt", v).apply()
    var newVersion: String? get() = p.getString("newVersion", null); set(v) = p.edit().putString("newVersion", v).apply()
    val paired get() = !topic.isNullOrBlank() && !key.isNullOrBlank()

    fun unpair() = p.edit().remove("topic").remove("key").remove("relay").remove("lastAt").remove("lastSeries").remove("lastHow").remove("error").apply()

    companion object { const val RELAY = "https://ntfy.sh" }
}

/** Pairing from Readync's link (readync.github.io/send/#t=…&k=…): the topic and key, or null. */
object PairLink {
    fun parse(text: String): Triple<String, String, String>? {
        val frag = text.trim().substringAfter('#', "")
        if (frag.isEmpty()) return null
        val q = frag.split('&').mapNotNull { it.split('=', limit = 2).takeIf { p -> p.size == 2 }?.let { (k, v) -> k to java.net.URLDecoder.decode(v, "UTF-8") } }.toMap()
        val t = q["t"] ?: return null
        val k = q["k"] ?: return null
        if (!Regex("^[A-Za-z0-9_-]{8,64}$").matches(t) || !Regex("^[A-Za-z0-9_-]{40,48}$").matches(k)) return null
        val r = q["r"]?.takeIf { it.startsWith("https://") } ?: Prefs.RELAY
        return Triple(t, k, r)
    }
}

/** Reads, seals and sends a backup; notes how it went; says so in a quiet notification. */
object Sender {
    private val pool = Executors.newSingleThreadExecutor()

    class Result(val series: Int, val chapters: Int)

    /** Sends now (call off the main thread). Throws on failure, with the reason. */
    fun send(context: Context, bytes: ByteArray, how: String, madeAt: Long? = null): Result {
        val prefs = Prefs(context)
        val topic = prefs.topic ?: throw IllegalStateException("Not paired with your phone yet")
        val key = prefs.key ?: throw IllegalStateException("Not paired with your phone yet")
        val progress = Backup.progress(bytes, prefs.name, madeAt = madeAt)
        val text = Backup.seal(progress, key)
        val url = prefs.relay.trimEnd('/') + "/" + URLEncoder.encode(topic, "UTF-8")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20_000; c.readTimeout = 60_000
            c.setRequestProperty("Content-Type", "text/plain")
            c.outputStream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code !in 200..299) throw java.io.IOException("The relay answered $code")
        } finally { c.disconnect() }
        val s = progress.getJSONArray("s")
        val chapters = (0 until s.length()).sumOf { s.getJSONObject(it).getJSONArray("ch").length() }
        prefs.lastAt = System.currentTimeMillis(); prefs.lastSeries = s.length(); prefs.lastHow = how; prefs.lastMade = madeAt ?: 0L; prefs.error = null
        notify(context, "Sent to Readync", "${s.length()} series, $chapters chapters and issues")
        return Result(s.length(), chapters)
    }

    /**
     * A backup saved here (Mihon's save screen): sent at once in the background. When it can't
     * go now (offline, say), it's tried again when there's a connection.
     */
    fun sendFileSoon(context: Context, file: File, how: String) {
        val app = context.applicationContext
        pool.execute {
            try { send(app, file.readBytes(), how, file.lastModified().takeIf { it > 0 }) }
            catch (e: Backup.NotABackup) { fail(app, e.message ?: "That isn't a Mihon backup") }
            catch (e: Exception) {
                Prefs(app).error = "Waiting for a connection: ${e.message ?: "couldn't send"}"
                WorkManager.getInstance(app).enqueueUniqueWork(
                    "send-file", ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<SendFileWorker>()
                        .setInputData(workDataOf("path" to file.path, "how" to how))
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                        .build(),
                )
            }
        }
    }

    fun fail(context: Context, why: String) {
        Prefs(context).error = why
        notify(context, "Couldn't send to Readync", why)
    }

    private fun notify(context: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("sent", "Sent to Readync", NotificationManager.IMPORTANCE_LOW))
        val open = android.app.PendingIntent.getActivity(context, 0, android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        nm.notify(1, NotificationCompat.Builder(context, "sent").setSmallIcon(R.drawable.ic_send).setContentTitle(title).setContentText(text)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
    }
}

/** A backup that couldn't go at once, sent when there's a connection. */
class SendFileWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val f = File(inputData.getString("path") ?: return Result.success())
        if (!f.isFile) return Result.success()
        return try { Sender.send(applicationContext, f.readBytes(), inputData.getString("how") ?: "saved", f.lastModified().takeIf { it > 0 }); Result.success() }
        catch (e: Backup.NotABackup) { Sender.fail(applicationContext, e.message ?: "That isn't a Mihon backup"); Result.success() }
        catch (e: Exception) { if (runAttemptCount < 8) Result.retry() else { Sender.fail(applicationContext, e.message ?: "Couldn't send"); Result.success() } }
    }
}
