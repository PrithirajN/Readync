package io.github.prithirajn.readync.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finding KOReader books on a KOSync server by their file names (KOReader's "Filename" matching). */
class KosyncFindTest {
    @Test fun theIdIsTheFileNamesMd5() {
        val md5 = java.security.MessageDigest.getInstance("MD5").digest("Dune - Frank Herbert.epub".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(md5, KosyncFind.idOf("Dune - Frank Herbert.epub"))
    }

    @Test fun theUsualNamesAreTried() {
        val c = KosyncFind.candidates("The Way of Kings", "Brandon Sanderson")
        assertEquals("The Way of Kings - Brandon Sanderson.epub", c.first())
        assertTrue("Brandon Sanderson - The Way of Kings.epub" in c)
        assertTrue("The Way of Kings - Brandon Sanderson.kepub.epub" in c)
        assertTrue("The Way of Kings.epub" in c)
        assertTrue("The Way of Kings - Sanderson, Brandon.epub" in c)
        val sub = KosyncFind.candidates("Mistborn: The Final Empire", "Brandon Sanderson")
        assertTrue("Mistborn_ The Final Empire - Brandon Sanderson.epub" in sub)
        assertTrue("Mistborn - Brandon Sanderson.epub" in sub)
        assertTrue(c.size < 60)
    }

    @Test fun aBookFromItsFileName() {
        assertEquals("The Way of Kings" to "Brandon Sanderson", KosyncFind.fromFileName("The Way of Kings - Brandon Sanderson.kepub.epub"))
        assertEquals("Mistborn: The Final Empire" to "Brandon Sanderson", KosyncFind.fromFileName("Mistborn_ The Final Empire - Brandon Sanderson.epub"))
        assertEquals("Piranesi" to null, KosyncFind.fromFileName("Piranesi.epub"))
    }
}
