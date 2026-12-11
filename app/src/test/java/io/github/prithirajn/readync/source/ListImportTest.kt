package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Test

class ListImportTest {
    @Test fun goodreadsExportTakesToReadOnly() {
        val csv = "Book Id,Title,Author,Author l-f,Additional Authors,ISBN,ISBN13,My Rating,Exclusive Shelf\n" +
            "1,\"Piranesi\",Susanna Clarke,\"Clarke, Susanna\",,=\"1635575630\",=\"9781635575637\",0,to-read\n" +
            "2,Dune,Frank Herbert,\"Herbert, Frank\",,=\"\",=\"\",5,read\n"
        val rows = ListImport.fromCsv(csv)
        assertEquals(1, rows.size)
        assertEquals("Piranesi", rows[0].title)
        assertEquals("Susanna Clarke", rows[0].author)
        assertEquals("9781635575637", rows[0].isbn)
    }

    @Test fun plainRowsAndLinks() {
        val rows = ListImport.fromCsv("The Hobbit,J. R. R. Tolkien,978-0-261-10221-7\nhttps://www.bookswagon.com/book/x/9780007525546\n")
        assertEquals(2, rows.size)
        assertEquals("9780261102217", rows[0].isbn)
        assertEquals("https://www.bookswagon.com/book/x/9780007525546", rows[1].link)
    }

    @Test fun headerWithTargetAndSemicolons() {
        val rows = ListImport.fromCsv("title;author;target price\n\"A \"\"quoted\"\" book\";Someone;₹299\n")
        assertEquals("A \"quoted\" book", rows[0].title)
        assertEquals(299.0, rows[0].target!!, 0.0)
    }
}
