package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.SffFeedItem
import io.github.prithirajn.readync.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class SffClusterTest {
    private var n = 0
    private fun item(source: String, title: String, author: String? = null, summary: String? = null) =
        SffFeedItem(id = "i${n++}", category = "NEWS", source = source, title = title, author = author, summary = summary, publishedAt = 1_765_000_000L - n)

    private fun groups(vararg items: SffFeedItem) =
        SffArtifactAi.clusterAndRank(items.toList(), Snapshot(), 1_765_000_000L).map { c -> c.perspectives.map { it.title }.toSet() }.toSet()

    @Test fun differentStoriesWithTheSameNewsWordsStayApart() {
        val g = groups(
            item("Bloody Disgusting", "'Blue Eye Samurai' Season 2 Trailer Reveals Release Date", author = "Meagan Navarro"),
            item("Bloody Disgusting", "Italy's Oscar Submission 'The Return' Gets Official Trailer", author = "Meagan Navarro"),
            item("Bloody Disgusting", "Netflix Horror Series 'Wednesday' Season 3 Trailer Reveals Release Date", author = "Meagan Navarro"),
            item("Collider", "'Dune: Part Three' First Look Reveals Release Date", summary = "The Expanse fans and Stephen King readers…"),
            item("Tor.com", "Stephen King Announces New Novel", summary = "Dune fans…"),
        )
        assertEquals(5, g.size)
    }

    @Test fun theSameStoryFromTwoOutletsIsOne() {
        val g = groups(
            item("Bloody Disgusting", "'Blue Eye Samurai' Season 2 Trailer Reveals Release Date"),
            item("Collider", "'Blue Eye Samurai' Season 2 Gets Netflix Release Date and Bloody New Trailer"),
            item("Tor.com", "Brandon Sanderson Reveals Wind and Truth Cover"),
            item("Reactor", "Sanderson's Wind and Truth Cover Revealed"),
        )
        assertEquals(2, g.size)
        assertEquals(setOf(2), g.map { it.size }.toSet())
    }
}
