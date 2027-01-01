package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.LinkSource
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Snapshot
import io.github.prithirajn.readync.data.reviewTitled
import io.github.prithirajn.readync.data.reviewText
import io.github.prithirajn.readync.source.Clipping
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sentence above a review, from Seekquel; and what an Anki card asks. */
class OneLinerTest {
    private val b = Book("d", "Dune", "Frank Herbert", 1.0, ReadStatus.FINISHED, 1, rating = 4.0, review = "Long, dry, great.")
    private fun link(sent: String?) = Link("goodreads", "d", externalId = "1", source = LinkSource.AUTO, reviewSent = sent)
    private fun snap(b: Book, sent: String?) = Snapshot(books = mapOf("d" to b), links = link(sent).let { mapOf(it.key to it) })

    @Test fun theFirstTimeNothingOldIsEdited() {
        val s = takeOneLiners(snap(b, SyncEngine.reviewPrint(b)), listOf("d" to "Sand with a plan."))
        val nb = s.books.getValue("d")
        assertEquals("Sand with a plan.\n\nLong, dry, great.", nb.reviewText)
        assertEquals(SyncEngine.reviewPrint(nb), s.links.values.single().reviewSent)
        // Changed on Seekquel later: that goes out.
        val t = takeOneLiners(s, listOf("d" to "Worms."))
        assertEquals("Worms.", t.books.getValue("d").oneLiner)
        assertNotEquals(SyncEngine.reviewPrint(t.books.getValue("d")), t.links.values.single().reviewSent)
        // Taken away there: gone here.
        assertNull(takeOneLiners(t, listOf("d" to null)).books.getValue("d").oneLiner)
    }

    @Test fun yoursHereStays() {
        val s = takeOneLiners(snap(b.copy(oneLiner = "Mine."), null), listOf("d" to "Theirs."))
        assertEquals("Mine.", s.books.getValue("d").oneLiner)
    }

    /** History import used to put it on top of the review: taken off again, and not sent as a change. */
    @Test fun notTwice() {
        val old = b.copy(review = "Sand with a plan.\n\nLong, dry, great.")
        val s = takeOneLiners(snap(old, SyncEngine.reviewPrint(old)).copy(extras = mapOf("seekquel.oneLiners" to "{}")), listOf("d" to "Sand with a plan."))
        val nb = s.books.getValue("d")
        assertEquals("Long, dry, great.", nb.review); assertEquals(old.review, nb.reviewText)
        assertEquals(SyncEngine.reviewPrint(nb), s.links.values.single().reviewSent)
    }

    @Test fun aBookWithoutOneIsAsBefore() = assertEquals("4.0|" + "Long, dry, great.".hashCode(), SyncEngine.reviewPrint(b))

    @Test fun asAHeading() {
        val both = b.copy(oneLiner = "Sand with a *plan*.")
        val t = both.reviewTitled!!
        assertEquals("### Sand with a *plan*.\n\nLong, dry, great.", t)
        val md = io.github.prithirajn.readync.util.Markdown
        assertEquals("<b>Sand with a <i>plan</i>.</b><br><br>Long, dry, great.", md.toGoodreadsHtml(t))
        assertEquals("<h1>Sand with a <i>plan</i>.</h1><div>Long, dry, great.</div>", md.toTrixHtml(t))
        assertEquals("Sand with a plan." to "Long, dry, great.", md.titled(t))
        // Alone it's the review; without one nothing changes.
        assertEquals("Worms.", b.copy(oneLiner = "Worms.", review = null).reviewTitled); assertEquals(b.review, b.reviewTitled)
        assertEquals(null to "Long, dry, great.", md.titled(b.reviewTitled!!))
    }

    @Test fun aReviewWrittenThereIsntOurs() {
        fun link(sent: String?) = Link("goodreads", "d", "1", source = LinkSource.MANUAL, reviewSent = sent)
        val alone = b.copy(review = null, oneLiner = "Worms.")
        // Only counted as sent when it first came in, a rating, a refused one: whatever is there wasn't written here.
        for (p in listOf(null, SyncEngine.reviewPrint(alone), SyncEngine.reviewPrint(b.copy(review = null)), "x:" + SyncEngine.reviewPrint(b))) assertEquals(p, false, OneLinerPosts.ours(Snapshot(), link(p)))
        assertEquals(true, OneLinerPosts.ours(Snapshot(), link(SyncEngine.reviewPrint(b))))
        assertEquals(true, OneLinerPosts.ours(Snapshot(extras = mapOf("oneLiner.posted" to link(null).key)), link(null)))
    }

    @Test fun aRatingAloneKeepsPageboundsWords() {
        val theirs = JSONObject("""{"id":5,"review":"Mine, written there.","plot_rating":4,"overall_rating":3,"quality_rating":null}""")
        fun edit() = JSONObject("""{"overall_rating":4.5,"plot_rating":null,"quality_rating":null,"review":"","is_spoiler":false,"emojis":[],"is_edited":true}""")
        val t = io.github.prithirajn.readync.trackers.PageboundTracker
        edit().also { t.keepTheirs(it, theirs, rating = true, text = false) }.let {
            assertEquals("Mine, written there.", it.getString("review")); assertEquals(4, it.getInt("plot_rating")); assertEquals(4.5, it.getDouble("overall_rating"), 0.0); assertEquals(false, it.has("quality_rating"))
        }
        // Not known what's there: left out, never blanked.
        edit().also { t.keepTheirs(it, null, rating = true, text = false) }.let { assertEquals(false, it.has("review")); assertEquals(false, it.has("plot_rating")) }
        edit().put("review", "New.").also { t.keepTheirs(it, theirs, rating = true, text = true) }.let { assertEquals("New.", it.getString("review")) }
    }

    @Test fun keptWithTheBook() = assertEquals("Worms.", Book.fromJson(b.copy(oneLiner = "Worms.").toJson()).oneLiner)

    @Test fun whatACardAsks() {
        fun item(note: String?) = Highlights.Item(Clipping("h", "d", "Fear is a <page>.", note, "One", 1, page = 8), false, false, "Paper", emptyList(), emptyList())
        val c = MoreExports.ankiCard(b.copy(title = "Dune:: \"Part\" One"), item("What is fear?"))
        assertEquals("What is fear?", c.front); assertEquals("Fear is a &lt;page&gt;.", c.back); assertEquals("Readync::Dune: 'Part' One", c.deck)
        val d = MoreExports.ankiCard(b, item(null))
        assertEquals("Fear is a &lt;page&gt;.", d.front); assertEquals("", d.back); assertEquals("<b>Dune</b><br>Frank Herbert<br><small>One · p. 8</small>", d.book)
    }
}
