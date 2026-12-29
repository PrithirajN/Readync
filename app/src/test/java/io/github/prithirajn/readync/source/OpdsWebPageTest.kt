package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpdsWebPageTest {
    @Test fun calibreWebPagesBecomeTheServer() {
        assertEquals("http://192.168.1.5:8787", Opds.webPageRoot("http://192.168.1.5:8787/mobile"))
        assertEquals("http://192.168.1.5:8080", Opds.webPageRoot("http://192.168.1.5:8080/browse/category/allbooks"))
        assertEquals("http://nas.local:8080/calibre", Opds.webPageRoot("http://nas.local:8080/calibre/mobile?num=25"))
        assertEquals("https://books.example.org", Opds.webPageRoot("https://books.example.org/book/12"))   // Calibre-Web
    }

    @Test fun catalogsAndBareAddressesAreLeftAlone() {
        assertNull(Opds.webPageRoot("http://192.168.1.5:8080/opds"))
        assertNull(Opds.webPageRoot("http://192.168.1.5:8080"))
        assertNull(Opds.webPageRoot("https://www.gutenberg.org/ebooks.opds/"))
        assertNull(Opds.webPageRoot("http://komga.local:25600/opds/v1.2/catalog"))
    }

    @Test fun browserPartAfterHashIsDropped() {
        val t = Opds.catalogTries("http://192.168.1.5:8080/#library_id=Calibre_Library&panel=book_list")
        assertEquals("http://192.168.1.5:8080", t[0])
        assertEquals("http://192.168.1.5:8080/opds", t[1])
        assertEquals(listOf("http://192.168.1.5:8080/opds"), Opds.catalogTries("http://192.168.1.5:8080/opds#x"))
        assertEquals("http://192.168.1.5:8787/opds", Opds.catalogTries("http://192.168.1.5:8787/mobile")[1])
    }

    @Test fun serverNamesTidied() {
        assertEquals("calibre Library (1.2.3.4:9090)", Opds.shortServer("calibre Library (http://1.2.3.4:9090/](http://1.2.3.4:9090/opds"))
        assertEquals("calibre Library (1.2.3.4:8080)", Opds.shortServer("calibre Library (1.2.3.4:8080)"))
    }
}
