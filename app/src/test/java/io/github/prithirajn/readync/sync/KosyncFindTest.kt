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

    @Test fun aLowercaseTitleStillFindsItsCapitalisedFile() {
        assertEquals("Sometimes I Lie", KosyncFind.titleCase("sometimes I lie"))
        assertEquals("The Way of Kings", KosyncFind.titleCase("the way of kings"))
        assertEquals("Alice Feeney", KosyncFind.titleCase("Alice feeney"))
        val n = KosyncFind.namesFor("sometimes I lie", "Alice feeney")
        assertEquals("sometimes I lie - Alice feeney.epub", n.first())
        assertTrue("Sometimes I Lie - Alice Feeney.epub" in n.take(12))
    }

    @Test fun theTrackersTitleIsTriedToo() {
        val n = KosyncFind.namesFor("dune", null, listOf("Dune" to "Frank Herbert"))
        assertTrue("Dune - Frank Herbert.epub" in n.take(12))
    }

    @Test fun bookOrbitSeriesNamesAreTried() {
        val names = KosyncFind.namesFor("Because I Killed Him", "Some Author", seriesNumber = "1")
        assertTrue(names.contains("01.00 - Because I Killed Him.epub"))
        assertTrue(names.indexOf("01.00 - Because I Killed Him.epub") < 20)
        assertTrue(KosyncFind.namesFor("Half", null, seriesNumber = "2.5").contains("02.50 - Half.epub"))
        assertTrue(KosyncFind.namesFor("No Series", null).none { it.startsWith("0") })
    }

    @Test fun seriesNumberInFrontIsNotAnAuthor() {
        assertEquals("Because I Killed Him" to null, KosyncFind.fromFileName("01.00 - Because I Killed Him.epub"))
        assertEquals("The Way of Kings" to "Brandon Sanderson", KosyncFind.fromFileName("The Way of Kings - Brandon Sanderson.epub"))
    }
}
