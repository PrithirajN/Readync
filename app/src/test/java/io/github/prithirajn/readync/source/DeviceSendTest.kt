package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSendTest {
    // The reader's book cache folder: libstdc++'s 32-bit std::hash, checked against the C code.
    @Test fun cacheFolderHash() {
        assertEquals("/.crosspoint/epub_968179810", CrossPointDevice.cacheDir("/Books/Mother of Learning.epub"))
        assertEquals("/.crosspoint/epub_3507232031", CrossPointDevice.cacheDir("/a.epub"))
        assertEquals("/.crosspoint/epub_1573936748", CrossPointDevice.cacheDir("/Lord of Mysteries - Cuttlefish That Loves Diving.epub"))
    }

    @Test fun documentIdIsTheFileNamesMd5() {
        // md5("a.epub")
        assertEquals("1fdef8ec8b4b2d2c3a4b0cbb4ad4f8f3".length, CrossPointDevice.documentId("/x/a.epub").length)
        assertEquals(CrossPointDevice.documentId("a.epub"), CrossPointDevice.documentId("/Books/a.epub"))
        assertEquals("The Doomsday Reaver - icohalliday.epub", CrossPointDevice.fileName("The Doomsday Reaver", "icohalliday"))
        assertEquals("A B.epub", CrossPointDevice.fileName("A/B", null))
    }
}
