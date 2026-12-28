import io.github.prithirajn.readync.ui.starsAt
import org.junit.Assert.assertEquals
import org.junit.Test

/** A tap on the stars: the left third of a star is its half, the rest (its middle too) the whole star. */
class StarsAtTest {
    @Test fun aTapGivesTheStarUnderIt() {
        for (star in 1..5) {
            for (across in listOf(0.4f, 0.48f, 0.5f, 0.52f, 0.95f)) assertEquals(star.toDouble(), starsAt((star - 1 + across) / 5f), 0.0)
            for (across in listOf(0.05f, 0.3f)) assertEquals(star - 0.5, starsAt((star - 1 + across) / 5f), 0.0)
        }
        assertEquals(0.5, starsAt(0f), 0.0)
        assertEquals(5.0, starsAt(1f), 0.0)
        assertEquals(5.0, starsAt(3f), 0.0)
        assertEquals(0.5, starsAt(-1f), 0.0)
    }
}
