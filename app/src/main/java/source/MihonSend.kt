package io.github.prithirajn.readync.source

import io.github.prithirajn.readync.net.Http
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * "Send to Readync" (13 Dec): Mihon on a device without Readync sends its reading here. The web
 * app at readync.github.io/send reads a Mihon backup there, keeps only what's been read, seals it
 * with the key from pairing (AES-GCM; the key travels only in the pairing link's "#" part) and
 * drops it in a private ntfy topic. Readync picks the newest one up, opens it and reads it like a
 * backup of its own. ntfy.sh keeps messages 12 hours (a large one as a file, 3 hours).
 */
object MihonSend {
    const val RELAY = "https://ntfy.sh"
    const val PAGE = "https://readync.github.io/send/"
    /** The small Send to Readync app, from the latest release. */
    const val APP = "https://github.com/PrithirajN/Readync/releases/download/send/Readync-Send.apk"

    /** Where the last one received is kept (the app's own files), set by the app. */
    @Volatile var dir: java.io.File? = null
    private fun file() = dir?.let { java.io.File(it, "mihon-sent.json") }

    fun keep(json: JSONObject) {
        val f = file() ?: return
        val tmp = java.io.File(f.path + ".part")
        tmp.writeText(json.toString())
        tmp.renameTo(f)
    }

    fun keptJson(): JSONObject? = file()?.takeIf { it.isFile }?.let { f -> runCatching { JSONObject(f.readText()) }.getOrNull() }
    fun kept(): List<MihonBackup.Series>? = keptJson()?.let { runCatching { series(it) }.getOrNull() }

    /** The last time anything was read in it (unix seconds); then when the backup was made, or sent where that isn't said. */
    private fun age(o: JSONObject): Pair<Long, Long> {
        val s = o.optJSONArray("s") ?: JSONArray()
        var read = 0L
        for (i in 0 until s.length()) { val ch = s.optJSONObject(i)?.optJSONArray("ch") ?: continue; for (j in 0 until ch.length()) read = maxOf(read, ch.optJSONArray(j)?.optLong(5) ?: 0L) }
        return read to (o.optLong("b").takeIf { it > 0 } ?: o.optLong("at"))
    }

    /** The chapter read last in what was sent, and when (unix seconds): for the log, so an old backup shows itself. */
    fun lastRead(o: JSONObject): Pair<String, Long>? {
        val s = o.optJSONArray("s") ?: return null
        var best: Pair<String, Long>? = null
        for (i in 0 until s.length()) {
            val one = s.optJSONObject(i) ?: continue; val ch = one.optJSONArray("ch") ?: continue
            for (j in 0 until ch.length()) { val c = ch.optJSONArray(j) ?: continue; val at = c.optLong(5); if (at > (best?.second ?: 0L)) best = (one.optString("t") + ", " + c.optString(1)) to at }
        }
        return best
    }

    /**
     * Whether [new] is an older backup than [have], from the same device, though it came later: an
     * automatic backup sent again after one just saved (30 Dec, a finished book stayed at 28%).
     */
    fun older(new: JSONObject, have: JSONObject?): Boolean {
        if (have == null || new.optString("from") != have.optString("from")) return false
        val a = age(new); val b = age(have)
        return a.first < b.first || a.first == b.first && a.second < b.second
    }

    fun forget() { file()?.delete() }

    /** A new pairing: a topic nobody can guess, and a key. */
    fun newPair(rng: SecureRandom = SecureRandom()): Pair<String, String> {
        val t = ByteArray(16).also { rng.nextBytes(it) }
        val k = ByteArray(32).also { rng.nextBytes(it) }
        val b = Base64.getUrlEncoder().withoutPadding()
        return ("rdy-" + b.encodeToString(t)) to b.encodeToString(k)
    }

    /** The link opened on the other device: the topic and key after "#", never sent to a server. */
    fun link(topic: String, key: String, relay: String = RELAY): String =
        PAGE + "#t=" + topic + "&k=" + key + (if (relay != RELAY) "&r=" + Http.enc(relay) else "")

    /** The sealed text opened: "rdy1:" + base64(iv + AES-GCM(gzip(JSON))). Throws when it isn't ours. */
    fun open(text: String, key: String): JSONObject {
        val body = text.trim()
        require(body.startsWith("rdy1:")) { "Not something Send to Readync made" }
        val all = Base64.getDecoder().decode(body.removePrefix("rdy1:"))
        require(all.size > 28) { "Too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"), GCMParameterSpec(128, all, 0, 12))
        val gz = cipher.doFinal(all, 12, all.size - 12)
        val json = GZIPInputStream(gz.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
        return JSONObject(json)
    }

    /** What was sent, as series the way a Mihon backup gives them. */
    fun series(o: JSONObject): List<MihonBackup.Series> {
        val arr = o.optJSONArray("s") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = s.optString("t").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val ch = s.optJSONArray("ch") ?: JSONArray()
            val tr = s.optJSONArray("tr") ?: JSONArray()
            MihonBackup.Series(
                source = s.optString("src").toLongOrNull() ?: 0L,
                url = s.optString("u"),
                title = title,
                author = s.optString("a").trim().takeIf { it.isNotEmpty() },
                coverUrl = s.optString("c").takeIf { it.startsWith("http") },
                favorite = if (s.has("f")) s.optBoolean("f", true) else true,
                complete = s.optLong("st") in MihonBackup.COMPLETE,
                lastListed = s.optDouble("n").takeIf { !it.isNaN() && it > 0 },
                chapters = (0 until ch.length()).mapNotNull { j ->
                    val c = ch.optJSONArray(j) ?: return@mapNotNull null
                    MihonBackup.Chapter(
                        url = c.optString(0),
                        name = c.optString(1),
                        number = if (c.isNull(2)) null else c.optDouble(2).takeIf { !it.isNaN() && it >= 0 },
                        read = c.optInt(3) == 1,
                        lastPage = c.optInt(4),
                        readAt = c.optLong(5).takeIf { it > 0 },
                    )
                },
                tracking = (0 until tr.length()).mapNotNull { j ->
                    val t = tr.optJSONArray(j) ?: return@mapNotNull null
                    MihonBackup.Tracking(t.optInt(0), t.optString(1).toLongOrNull() ?: 0L, t.optDouble(2).takeIf { !it.isNaN() } ?: 0.0)
                },
            )
        }
    }

    /**
     * One series read on two devices (this phone's Mihon and another): each chapter read on
     * either counts, the further page and the later time win. Different series are kept apart.
     */
    fun merge(a: List<MihonBackup.Series>, b: List<MihonBackup.Series>): List<MihonBackup.Series> {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val byKey = LinkedHashMap<String, MihonBackup.Series>()
        for (s in a + b) {
            val have = byKey[s.key]
            byKey[s.key] = if (have == null) s else {
                val ch = LinkedHashMap<String, MihonBackup.Chapter>()
                for (c in have.chapters + s.chapters) {
                    val k = c.url.ifEmpty { c.name }
                    val o = ch[k]
                    ch[k] = if (o == null) c else o.copy(
                        read = o.read || c.read,
                        lastPage = maxOf(o.lastPage, c.lastPage),
                        readAt = listOfNotNull(o.readAt, c.readAt).maxOrNull(),
                        opened = o.opened || c.opened,
                        number = o.number ?: c.number,
                    )
                }
                have.copy(complete = have.complete || s.complete, lastListed = listOfNotNull(have.lastListed, s.lastListed).maxOrNull(), chapters = ch.values.toList(), tracking = (have.tracking + s.tracking).distinctBy { it.trackerId })
            }
        }
        return byKey.values.toList()
    }

    /** One message waiting in the topic: its id and time, and its text or the file holding it. */
    data class Waiting(val id: String, val time: Long, val text: String?, val fileUrl: String?)

    /** ntfy's poll answer (one JSON event a line): the messages in it, oldest first. */
    fun waiting(lines: String, relay: String = RELAY): List<Waiting> = lines.lineSequence().mapNotNull { line ->
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
        if (o.optString("event") != "message") return@mapNotNull null
        val att = o.optJSONObject("attachment")
        // Only a file on the relay itself (ntfy.sh keeps a large message as one).
        val file = att?.optString("url")?.takeIf { it.startsWith(relay.trimEnd('/') + "/") }
        Waiting(o.optString("id"), o.optLong("time"), if (file == null) o.optString("message") else null, file)
    }.filter { it.id.isNotEmpty() }.toList()

    /** What arrived after [since] (a message id): of those that open with the key, the newest backup, not just the last one sent. Null when nothing new. */
    data class Received(val id: String, val time: Long, val json: JSONObject)

    fun check(topic: String, key: String, since: String?, relay: String = RELAY): Received? {
        val url = relay.trimEnd('/') + "/" + Http.enc(topic) + "/json?poll=1&since=" + (since?.takeIf { it.isNotBlank() }?.let(Http::enc) ?: "all")
        val r = Http.request("GET", url, timeoutMs = 20_000)
        if (!r.ok) throw io.github.prithirajn.readync.net.ServiceException("The relay answered HTTP ${r.code}")
        var lost = false; var best: JSONObject? = null; var last: Waiting? = null
        // Oldest first. The last one that opened is ticked off, so one after it that didn't come down is asked for again.
        for (w in waiting(r.body, relay).sortedBy { it.time }.takeLast(12)) {
            if (w.id == since) continue
            val text = w.text ?: w.fileUrl?.let { f -> Http.bytes(f, 20_000_000, timeoutMs = 30_000)?.toString(Charsets.UTF_8) }
            // A backup is there but didn't come down (the relay keeps one three hours): said, not passed over.
            if (text == null) { if (w.time > System.currentTimeMillis() / 1000 - 3 * 3600) lost = true; continue }
            val json = runCatching { open(text, key) }.getOrNull() ?: continue
            last = w; lost = false
            if (best == null || !older(json, best)) best = json
        }
        best?.let { b -> last?.let { return Received(it.id, it.time, b) } }
        if (lost) throw io.github.prithirajn.readync.net.ServiceException("Your other device sent a backup, but it couldn't be downloaded; it's tried again at the next sync")
        return null
    }
}
