package io.github.prithirajn.readync

import io.github.prithirajn.readync.sync.PrintPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrintEditionTest {
    // Binti's editions on Open Library (25 Dec 2026), trimmed: no hardcover; paperbacks with no language.
    private val binti = """{"entries":[
        {"title":"Binti","physical_format":"paperback","number_of_pages":311},
        {"title":"Binti","physical_format":"paperback","number_of_pages":120},
        {"title":"Binti","physical_format":"paperback","number_of_pages":180},
        {"title":"Binti","physical_format":"E-book","number_of_pages":96,"languages":[{"key":"/languages/eng"}]},
        {"title":"Binti","number_of_pages":112,"languages":[{"key":"/languages/eng"}]}
    ]}"""

    @Test fun englishPrintWhenNoHardcover() {
        assertNull(PrintPages.openLibraryHardcover(binti))
        assertEquals(112, PrintPages.openLibraryEnglishPrint(binti))
    }
}
