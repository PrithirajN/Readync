package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the places found by listening agree, and your "Not the right spot?" point winning over them. */
class AnchorsFitTest {
    private val link = Link(service = "jellyfin", document = "doc", externalId = "item1")

    /** Places heard along an audiobook read a little slower at the start: the same edition. */
    private val sameEdition = listOf(0.1 to 0.09, 0.2 to 0.185, 0.3 to 0.28, 0.4 to 0.38, 0.5 to 0.48, 0.6 to 0.585, 0.7 to 0.69, 0.8 to 0.795)
        .map { Anchors.Anchor(it.first, it.second) }

    /**
     * Places heard in another edition: still in order (crossing ones are dropped as they come in),
     * but off any line through the places around them, by more than narration speed explains.
     */
    private val jumpy = listOf(0.1 to 0.15, 0.22 to 0.18, 0.34 to 0.35, 0.46 to 0.41, 0.58 to 0.62, 0.7 to 0.68, 0.82 to 0.87)
        .map { Anchors.Anchor(it.first, it.second) }

    private fun session(heard: List<Anchors.Anchor>): Session {
        val s = Session(null)
        heard.forEach { Anchors.addHeard(s, "item1", it) }
        return s
    }

    @Test fun sameEditionFits() {
        val f = Anchors.fit(sameEdition, sameEdition)
        assertEquals(sameEdition.size, f.checked)
        assertEquals(sameEdition.size, f.agree)
        assertFalse(f.otherEdition)
    }

    @Test fun fewPlacesNeverCallIt() {
        val wild = listOf(Anchors.Anchor(0.1, 0.4), Anchors.Anchor(0.2, 0.41), Anchors.Anchor(0.6, 0.45))
        assertFalse(Anchors.fit(wild, wild).otherEdition)
    }

    @Test fun placesThatJumpAboutLookLikeAnotherEdition() {
        val f = Anchors.fit(jumpy, jumpy)
        assertTrue("agree ${f.agree} of ${f.checked}", f.otherEdition)
    }

    @Test fun oneStrayPlaceIsNotAnotherEdition() {
        val one = sameEdition.toMutableList().also { it[3] = Anchors.Anchor(0.4, 0.45) }
        val f = Anchors.fit(one, one)
        assertEquals(one.size - 1, f.agree)
        assertFalse(f.otherEdition)
    }

    @Test fun anotherEditionLeavesHeardPlacesOutOfTheMapping() {
        val s = session(jumpy)
        assertTrue(Anchors.otherEdition(s, link))
        assertTrue(Anchors.points(s, link).isEmpty())
        assertEquals(0.5, Anchors.textToAudio(0.5, Anchors.points(s, link)), 1e-9)
    }

    @Test fun sameEditionKeepsHeardPlacesInTheMapping() {
        val s = session(sameEdition)
        assertFalse(Anchors.otherEdition(s, link))
        assertEquals(sameEdition.size, Anchors.points(s, link).size)
        assertEquals(0.48, Anchors.textToAudio(0.5, Anchors.points(s, link)), 1e-9)
    }

    @Test fun yourPointDropsHeardPlacesOnItsWrongSide() {
        val s = session(sameEdition)
        // You say 50% of the book is at 60% of the audio: the places heard at 0.5 and 0.6 of the book cross it.
        Anchors.set(s, "item1", Anchors.Anchor(0.5, 0.6))
        val left = Anchors.heard(s, "item1")
        assertTrue(left.all { (it.text < 0.5 && it.audio < 0.6) || (it.text > 0.5 && it.audio > 0.6) })
        assertEquals(sameEdition.size - 2, left.size)
    }

    @Test fun yourPointStartsListeningOverForAnotherEdition() {
        val s = session(jumpy)
        s.put("heardAt", org.json.JSONObject().put("item1", org.json.JSONObject().put("a", 100.0)))
        Anchors.set(s, "item1", Anchors.Anchor(0.5, 0.5))
        assertTrue(Anchors.heard(s, "item1").isEmpty())
        assertFalse(Anchors.otherEdition(s, link))
        // When it last listened is forgotten too, so listening starts again at once.
        assertFalse(s.data.getJSONObject("heardAt").has("item1"))
    }
}
