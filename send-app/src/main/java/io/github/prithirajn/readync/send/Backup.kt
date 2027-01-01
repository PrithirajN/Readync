package io.github.prithirajn.readync.send

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What a Mihon backup says you've read, the way readync.github.io/send makes it (send/mihon.js):
 * each series with something read in it and only the chapters started, then sealed for Readync
 * ("rdy1:" + base64(iv + AES-GCM(gzip(JSON)))). Field numbers follow Mihon's backup models.
 */
object Backup {

    /** One protobuf message: field number -> its values, in order. */
    private class Msg(val f: Map<Int, List<Any>>) {
        fun bytes(n: Int) = f[n]?.firstOrNull() as? ByteArray
        fun str(n: Int) = bytes(n)?.toString(Charsets.UTF_8)
        fun long(n: Int) = f[n]?.firstOrNull() as? Long
        fun bool(n: Int) = (long(n) ?: 0L) != 0L
        fun has(n: Int) = f.containsKey(n)
        fun float(n: Int): Float? = (f[n]?.firstOrNull() as? Fixed32)?.let { Float.fromBits(it.v) }
        fun msgs(n: Int): List<Msg> = f[n].orEmpty().mapNotNull { (it as? ByteArray)?.let(::read) }
    }

    private class Fixed32(val v: Int)

    private fun read(b: ByteArray): Msg {
        val out = LinkedHashMap<Int, MutableList<Any>>()
        var i = 0
        fun varint(): Long {
            var r = 0L; var shift = 0
            while (true) {
                if (i >= b.size) throw IllegalArgumentException("cut short")
                val x = b[i++].toInt() and 0xFF
                r = r or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
                if (shift > 63) throw IllegalArgumentException("bad number")
            }
        }
        while (i < b.size) {
            val key = varint()
            val no = (key ushr 3).toInt()
            val v: Any = when ((key and 7).toInt()) {
                0 -> varint()
                1 -> { if (i + 8 > b.size) throw IllegalArgumentException("cut short"); i += 8; 0L }
                2 -> {
                    val n = varint().toInt()
                    if (n < 0 || i + n > b.size) throw IllegalArgumentException("cut short")
                    b.copyOfRange(i, i + n).also { i += n }
                }
                5 -> {
                    if (i + 4 > b.size) throw IllegalArgumentException("cut short")
                    var x = 0
                    for (k in 0 until 4) x = x or ((b[i + k].toInt() and 0xFF) shl (8 * k))
                    i += 4
                    Fixed32(x)
                }
                else -> throw IllegalArgumentException("not a backup")
            }
            out.getOrPut(no) { ArrayList() } += v
        }
        return Msg(out)
    }

    private fun gunzipIfNeeded(bytes: ByteArray): ByteArray =
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes

    /** Why a file can't be sent, in words. */
    class NotABackup(message: String) : Exception(message)

    /** The reading in a backup, as JSON for Readync. Throws [NotABackup] when it isn't one. */
    fun progress(bytes: ByteArray, from: String, now: Long = System.currentTimeMillis(), madeAt: Long? = null): JSONObject {
        if (bytes.isEmpty()) throw NotABackup("The file is empty")
        val raw = runCatching { gunzipIfNeeded(bytes) }.getOrElse { throw NotABackup("That file isn't a Mihon backup (it didn't unpack)") }
        val top = runCatching { read(raw) }.getOrElse { throw NotABackup("That file isn't a Mihon backup") }
        if (!top.has(1)) throw NotABackup(if (top.f.isNotEmpty()) "That backup has no library in it" else "That file isn't a Mihon backup")
        val series = JSONArray()
        for (m in top.msgs(1)) {
            val title = m.str(3)?.trim().orEmpty()
            if (title.isEmpty()) continue
            val history = HashMap<String, Long>()
            for (h in m.msgs(104)) h.str(1)?.let { history[it] = h.long(2) ?: 0L }
            val ch = JSONArray()
            for (c in m.msgs(16)) {
                val url = c.str(1).orEmpty()
                val read = c.bool(4)
                val page = c.long(6) ?: 0L
                val at = history[url] ?: 0L
                if (!read && page <= 0 && at <= 0) continue
                val n = c.float(9)?.toDouble()?.takeIf { it >= 0 }?.let { Math.round(it * 1000) / 1000.0 }
                ch.put(JSONArray().put(url).put(c.str(2).orEmpty()).put(n ?: JSONObject.NULL).put(if (read) 1 else 0).put(page).put(if (at > 0) at / 1000 else 0))
            }
            if (ch.length() == 0) continue
            val s = JSONObject().put("src", (m.long(1) ?: 0L).toString()).put("u", m.str(2).orEmpty()).put("t", title).put("ch", ch)
            m.str(5)?.trim()?.takeIf { it.isNotEmpty() }?.let { s.put("a", it) }
            m.str(9)?.takeIf { it.startsWith("http") }?.let { s.put("c", it) }
            if (m.has(100)) s.put("f", m.bool(100))
            // Whether the series is finished, and the last chapter listed (only the ones you've read are sent).
            m.long(8)?.takeIf { it > 0 }?.let { s.put("st", it) }
            m.msgs(16).mapNotNull { it.float(9)?.toDouble()?.takeIf { n -> n >= 0 } }.maxOrNull()?.let { s.put("n", Math.round(it * 1000) / 1000.0) }
            val tr = JSONArray()
            for (t in m.msgs(18)) {
                val id = t.long(100) ?: t.long(3) ?: 0L
                tr.put(JSONArray().put((t.long(1) ?: 0L).toInt()).put(id.toString()).put((t.float(6) ?: 0f).toDouble()))
            }
            if (tr.length() > 0) s.put("tr", tr)
            series.put(s)
        }
        return JSONObject().put("v", 1).put("at", now).put("from", from.ifBlank { "Another device" }).put("s", series)
            // When Mihon made the backup: an old one sent again doesn't pass for today's reading.
            .also { o -> madeAt?.takeIf { it > 0 }?.let { o.put("b", it) } }
    }

    /** Sealed with the pairing key: only Readync on your phone can open it. */
    fun seal(progress: JSONObject, keyB64Url: String, rng: SecureRandom = SecureRandom()): String {
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(progress.toString().toByteArray(Charsets.UTF_8)) } }.toByteArray()
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(keyB64Url), "AES"), GCMParameterSpec(128, iv))
        return "rdy1:" + Base64.getEncoder().encodeToString(iv + cipher.doFinal(gz))
    }
}
