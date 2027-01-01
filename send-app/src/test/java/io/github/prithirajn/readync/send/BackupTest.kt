package io.github.prithirajn.readync.send

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The app makes exactly what readync.github.io/send makes from the same backup (its mihon.js
 * output, run in Node, is pasted below), sealed so Readync's MihonSend.open opens it.
 */
class BackupTest {
    private val backup = Base64.getDecoder().decode("H4sIALWxHWsC/+PazMQx+9PiH7d/NRytEuLSL8ksyUnVT0xKluJxzkjMzCtOLFfwTczTEghJLCkuzc5UcCvNyszNL8n34s8oKSkottLXr9BP1ssqSG9ilOZi1U/O0DcU4gRqLShJLVIwVGA0YPBlYGiwh8saIWSNoLIMDnBZY4SsMVTWASFrgpA1UWAw4AGZjJA1RciaAmVBehcAZeW52MF69UyFuOG69WAqJjhMYuThYFrAtmkXmynIsgVsjIfY+KCuEWh4sn7NMhO4gIlAw8HudctMuH4xclQLcesn5+dmJusXJ6YnSrEEA0mQW9jBfGAosINEFJRRwwAqawSTRQ0DqKwxTBY1DKCyJjBZE5jJyLKmMFlTqOwCZFkzmKwZVPYAsqw5TNYcGjoPHA6xCcD1CjQsa78D9LwZB6sQu35pXlFqYooUj19qGTBE/QtS81JTmhiluFj0S1GTAAPU+0L8XLzB+bmpCsmJJanp+UWVAN/iX9R8AgAA")
    private val fromPage = JSONArray("""[{"src":"8829874235981232411","u":"/title/abc","t":"Chainsaw Man","ch":[["/ch/1","Chapter 1",1,1,0,0],["/ch/2","Chapter 2",2,1,0,0],["/ch/3","Chapter 3",3,1,0,1797000000],["/ch/4","Chapter 4",4,0,12,1797003600]],"a":"Tatsuki Fujimoto","c":"https://x/c.jpg","f":true,"tr":[[2,"105778",3]]},{"src":"123","u":"/comic/saga","t":"Saga","ch":[["/saga/1","Saga #1",1,1,0,0],["/saga/2","Saga #2",2,1,0,0],["/saga/3","Saga #3",3,1,0,0],["/saga/4","Saga #4",4,1,0,0],["/saga/5","Saga #5",5,1,0,0],["/saga/6","Saga #6",6,1,0,1797100000]]}]""")
    private val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })

    /** Numbers compared as numbers (1 and 1.0 alike), the rest as JSON. */
    private fun same(a: Any?, b: Any?): Boolean = when {
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { same(a.opt(it), b.opt(it)) }
        a is JSONObject && b is JSONObject -> a.keys().asSequence().toSet().let { k -> k == b.keys().asSequence().toSet() && k.all { same(a.opt(it), b.opt(it)) } }
        else -> a == b
    }

    @Test fun matchesTheWebPage() {
        val p = Backup.progress(backup, "Tablet")
        // The page doesn't send these two yet.
        p.getJSONArray("s").let { a -> for (i in 0 until a.length()) { a.getJSONObject(i).remove("st"); a.getJSONObject(i).remove("n") } }
        assertTrue("app: ${p.getJSONArray("s")}\npage: $fromPage", same(p.getJSONArray("s"), fromPage))
        assertEquals("Tablet", p.getString("from"))
    }

    /** Opened the way Readync opens it (MihonSend.open). */
    @Test fun sealedForReadync() {
        val text = Backup.seal(Backup.progress(backup, "Tablet"), key)
        assertTrue(text.startsWith("rdy1:"))
        val all = Base64.getDecoder().decode(text.removePrefix("rdy1:"))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"), GCMParameterSpec(128, all, 0, 12))
        val json = JSONObject(GZIPInputStream(c.doFinal(all, 12, all.size - 12).inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8))
        assertEquals(2, json.getJSONArray("s").length())
        assertEquals("8829874235981232411", json.getJSONArray("s").getJSONObject(0).getString("src"))
    }

    @Test fun refusesWhatIsntABackup() {
        for (b in listOf(ByteArray(0), "hello world".toByteArray())) assertTrue(runCatching { Backup.progress(b, "x") }.exceptionOrNull() is Backup.NotABackup)
    }

    @Test fun pairingLink() {
        val k = key
        val p = PairLink.parse("https://readync.github.io/send/#t=rdy-abcdefghij&k=$k")
        assertNotNull(p); assertEquals("rdy-abcdefghij", p!!.first); assertEquals(k, p.second); assertEquals(Prefs.RELAY, p.third)
        assertNull(PairLink.parse("https://readync.github.io/send/"))
        assertNull(PairLink.parse("https://example.com/#t=x&k=y"))
    }

    @Test fun updatesCompareVersions() {
        assertEquals("1.2.0", Updates.versionIn("Readync 4.91.0. Readync Send 1.2.0 below."))
        assertTrue(Updates.isNewer("1.0.1", "1.0.0")); assertTrue(!Updates.isNewer("1.0.0", "1.0.0")); assertTrue(Updates.isNewer("1.10", "1.9.9"))
        assertTrue(Updates.isNewer("1.2.0", "1.2.0-test1")); assertTrue(!Updates.isNewer("1.1.0", "1.2.0-test1")); assertTrue(!Updates.isNewer("1.2.0-test1", "1.2.0"))
    }
}
