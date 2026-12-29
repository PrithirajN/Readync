package io.github.prithirajn.readync.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListHeadingTest {
    @Test fun headings() {
        for (t in listOf("Best Reads Of 2026", "Top 10 Books I Read in 2026", "My favourite books", "March wrap up", "Books of 2025", "Most anticipated releases of 2027", "TBR"))
            assertTrue(t, PostBooks.listHeading(t))
    }

    @Test fun books() {
        for (t in listOf("Daughter of Crows", "The Martian Chronicles", "Akira, Vol. 4", "Pachinko", "The Book Thief", "Sisters in Yellow", "The Best of Us", "Kim Jiyoung, Born 1982"))
            assertFalse(t, PostBooks.listHeading(t))
    }
}
