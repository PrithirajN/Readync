package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.net.ServiceException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The sealed file a scheduled backup is (11 Dec). Large (book files, photos), so it is sealed in
 * pieces rather than in one go: Android's AES-GCM keeps the whole of a message in memory to open
 * it, and a backup can be hundreds of MB.
 *
 * Layout: "RDYNCBK2", the header's length (4 bytes) and the header ("kdf=…;iterations=…;salt=…;
 * nonce=…;piece=…"), then pieces, each its length (4 bytes) and AES-256-GCM of up to [PIECE] bytes.
 * Each piece's nonce is the prefix and its number; its additional data is the header, its number
 * and whether it's the last. So pieces can't be reordered, swapped between files, cut short or
 * added to without opening failing.
 *
 * The key: PBKDF2-SHA256 of your password and the header's salt. A schedule keeps the key (sealed by
 * the phone's Keystore), never the password.
 */
object Vault {
    private val MAGIC = "RDYNCBK2".toByteArray()
    const val ITERATIONS = 200_000
    private const val PIECE = 256 * 1024
    const val MIN_PASSWORD = 8

    /** A key made from a password, with the salt it was made with. */
    class Key(val salt: ByteArray, val iterations: Int, internal val bytes: ByteArray) {
        /** A check value for the key (not the key): "is this the password the backups use?". */
        fun check(): String = Base64.getEncoder().encodeToString(Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(bytes, "HmacSHA256")); doFinal("readync-backup-check".toByteArray())
        })

        fun encode(): String = "${b64(salt)}|$iterations|${b64(bytes)}"

        companion object {
            fun decode(s: String): Key? = runCatching {
                val p = s.split('|')
                Key(unb64(p[0]), p[1].toInt(), unb64(p[2]))
            }.getOrNull()
        }
    }

    fun derive(password: String, salt: ByteArray = random(16), iterations: Int = ITERATIONS): Key {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return Key(salt, iterations, bytes)
    }

    /** Whether [stream] begins as a sealed backup does. */
    fun looksSealed(head: ByteArray): Boolean = head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)

    /** Seals everything [plain] gives into [out] with [key]. */
    fun seal(plain: InputStream, out: OutputStream, key: Key) {
        val prefix = random(4)
        val header = "kdf=PBKDF2WithHmacSHA256;iterations=${key.iterations};salt=${b64(key.salt)};nonce=${b64(prefix)};piece=$PIECE".toByteArray()
        val d = DataOutputStream(out)
        d.write(MAGIC); d.writeInt(header.size); d.write(header)
        val k = SecretKeySpec(key.bytes, "AES")
        val buf = ByteArray(PIECE)
        var n = fill(plain, buf)
        var index = 0L
        while (true) {
            // Read one ahead, to know whether this piece is the last.
            val next = ByteArray(PIECE)
            val m = if (n == PIECE) fill(plain, next) else 0
            val last = m == 0
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, nonce(prefix, index)))
            c.updateAAD(aad(header, index, last))
            val sealed = c.doFinal(buf, 0, n)
            d.writeInt(sealed.size); d.write(sealed)
            if (last) break
            System.arraycopy(next, 0, buf, 0, m); n = m; index++
        }
        d.flush()
    }

    /** The header of a sealed file: what's needed to make its key from a password. */
    class Header(val raw: ByteArray, val salt: ByteArray, val iterations: Int, val prefix: ByteArray)

    fun header(input: DataInputStream): Header {
        val magic = ByteArray(MAGIC.size)
        try { input.readFully(magic) } catch (e: EOFException) { throw ServiceException("That isn't a Readync backup") }
        if (!magic.contentEquals(MAGIC)) throw ServiceException("That isn't a Readync backup")
        val len = input.readInt()
        if (len !in 1..4096) throw ServiceException("The backup is damaged")
        val raw = ByteArray(len).also { input.readFully(it) }
        val o = String(raw).split(';').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        val salt = o["salt"] ?: throw ServiceException("The backup is damaged")
        val nonce = o["nonce"] ?: throw ServiceException("The backup is damaged")
        val iterations = o["iterations"]?.toIntOrNull()?.takeIf { it in 10_000..10_000_000 } ?: throw ServiceException("The backup is damaged")
        return Header(raw, unb64(salt), iterations, unb64(nonce))
    }

    /**
     * Opens a sealed file into [out]. [keyFor] makes the key from the header (from the password).
     * A wrong password fails on the first piece, before anything is written.
     */
    fun open(sealed: InputStream, out: OutputStream, keyFor: (Header) -> Key) {
        val d = PeekData(java.io.PushbackInputStream(sealed, 1))
        val h = header(d)
        val k = SecretKeySpec(keyFor(h).bytes, "AES")
        var index = 0L
        var lastSeen = false
        while (!lastSeen) {
            val len = try { d.readInt() } catch (e: EOFException) { throw ServiceException("The backup is cut short") }
            if (len < 16 || len > PIECE + 16) throw ServiceException("The backup is damaged")
            val piece = ByteArray(len)
            try { d.readFully(piece) } catch (e: EOFException) { throw ServiceException("The backup is cut short") }
            // Whether it's the last is in what's sealed: try as the last only when nothing follows.
            val more = d.peek()
            val plain = try {
                Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce(h.prefix, index)))
                    updateAAD(aad(h.raw, index, !more)); doFinal(piece)
                }
            } catch (e: AEADBadTagException) {
                throw ServiceException(if (index == 0L) "Wrong password, or the file is damaged" else "The backup is damaged")
            }
            out.write(plain)
            lastSeen = !more
            index++
        }
        out.flush()
    }

    /** A DataInputStream that can tell whether anything is left. */
    private class PeekData(private val pb: java.io.PushbackInputStream) : DataInputStream(pb) {
        fun peek(): Boolean { val b = pb.read(); if (b < 0) return false; pb.unread(b); return true }
    }

    private fun fill(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return n
    }

    private fun nonce(prefix: ByteArray, index: Long) = ByteBuffer.allocate(12).put(prefix).putLong(index).array()
    private fun aad(header: ByteArray, index: Long, last: Boolean) =
        ByteBuffer.allocate(header.size + 9).put(header).putLong(index).put(if (last) 1 else 0).array()

    private fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)

    /** A short fingerprint of a file's bytes, to tell backups apart. */
    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val r = input.read(buf); if (r < 0) break; md.update(buf, 0, r) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
