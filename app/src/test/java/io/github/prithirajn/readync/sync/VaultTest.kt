package io.github.prithirajn.readync.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class VaultTest {
    private fun sealed(plain: ByteArray, pw: String = "correct horse"): ByteArray {
        val out = ByteArrayOutputStream()
        Vault.seal(ByteArrayInputStream(plain), out, Vault.derive(pw, iterations = 10_000))
        return out.toByteArray()
    }

    private fun opened(bytes: ByteArray, pw: String = "correct horse"): ByteArray {
        val out = ByteArrayOutputStream()
        Vault.open(ByteArrayInputStream(bytes), out) { h -> Vault.derive(pw, h.salt, h.iterations) }
        return out.toByteArray()
    }

    private fun fails(message: String, block: () -> Unit) {
        try { block(); fail("should have failed") } catch (e: Exception) { assertEquals(message, e.message) }
    }

    @Test fun roundTripsAnySize() {
        for (n in listOf(0, 1, 1000, 256 * 1024, 256 * 1024 + 1, 700_000)) {
            val plain = Random(n).nextBytes(n)
            val s = sealed(plain)
            assertTrue(Vault.looksSealed(s))
            assertArrayEquals("size $n", plain, opened(s))
        }
    }

    @Test fun wrongPasswordWritesNothing() {
        val s = sealed(Random(1).nextBytes(600_000))
        val out = ByteArrayOutputStream()
        try {
            Vault.open(ByteArrayInputStream(s), out) { h -> Vault.derive("wrong", h.salt, h.iterations) }
            fail()
        } catch (e: Exception) { assertEquals("Wrong password, or the file is damaged", e.message) }
        assertEquals(0, out.size())
    }

    @Test fun cutShortOrChangedFails() {
        val s = sealed(Random(2).nextBytes(600_000)) // three pieces
        // The last piece dropped: the one before isn't sealed as the last.
        val lastLen = 600_000 - 2 * 256 * 1024 + 16 + 4
        fails("The backup is damaged") { opened(s.copyOf(s.size - lastLen)) }
        fails("The backup is cut short") { opened(s.copyOf(s.size - 10)) }
        val changed = s.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }
        fails("The backup is damaged") { opened(changed) }
        fails("That isn't a Readync backup") { opened("{\"format\":\"x\"}".toByteArray()) }
    }

    @Test fun keyKeptAndChecked() {
        val k = Vault.derive("a long password", iterations = 10_000)
        val back = Vault.Key.decode(k.encode())!!
        assertEquals(k.check(), back.check())
        assertEquals(k.check(), Vault.derive("a long password", k.salt, k.iterations).check())
        assertFalse(k.check() == Vault.derive("a long passwore", k.salt, k.iterations).check())
    }

    @Test fun onlyReadyncBackupsAreTouched() {
        assertTrue(BackupNames.isOurs("readync-backup-2026-12-11_203512.rdbk"))
        assertTrue(BackupNames.isOurs(BackupNames.make(java.time.LocalDateTime.of(2026, 12, 11, 20, 35, 12))))
        assertEquals("readync-backup-2026-12-11_203512.rdbk", BackupNames.make(java.time.LocalDateTime.of(2026, 12, 11, 20, 35, 12)))
        assertFalse(BackupNames.isOurs("holiday.jpg"))
        assertFalse(BackupNames.isOurs("readync-2026-12-11.tsbackup"))
    }

    @Test fun webDavListing() {
        val xml = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
            <d:response><d:href>/dav/Readync/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
            <d:response><d:href>/dav/Readync/readync-backup-2026-12-11_203512.rdbk</d:href><d:propstat><d:prop><d:getcontentlength>12345</d:getcontentlength><d:getlastmodified>Fri, 11 Dec 2026 15:05:12 GMT</d:getlastmodified></d:prop></d:propstat></d:response>
            <d:response><d:href>/dav/Readync/notes.txt</d:href></d:response>
            </d:multistatus>"""
        val l = WebDavPlace.parse(xml)
        assertEquals(1, l.size)
        assertEquals("readync-backup-2026-12-11_203512.rdbk", l[0].name)
        assertEquals(12345L, l[0].size)
        assertTrue(l[0].at > 0)
    }
}
