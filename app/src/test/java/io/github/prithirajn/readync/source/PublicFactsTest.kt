package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicFactsTest {
    @Test fun librarySubjectsBecomeGenres() {
        val g = PublicFacts.genres(listOf("Fiction", "Fiction, fantasy, epic", "Accessible book", "Protected DAISY", "nyt:hardcover-fiction=2020",
            "Dungeons", "Fantasy fiction", "Humorous fiction", "In library", "Fiction, general"))
        assertEquals(listOf("Fantasy, epic", "Dungeons", "Fantasy", "Humorous"), g)
        assertTrue(g.none { it.equals("fiction", true) })
    }
}
