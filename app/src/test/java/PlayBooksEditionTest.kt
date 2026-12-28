import io.github.prithirajn.readync.sync.AppUpdater
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Play Books version follows its own releases, never the main download's (28 Dec). */
class PlayBooksEditionTest {
    private val settings = JSONObject(JSONObject(AppUpdater.playBooksConfig()).getString("additionalSettings"))

    @Test fun obtainiumFindsOnlyThePlayBooksReleases() {
        val title = Regex(settings.getString("filterReleaseTitlesByRegEx"))
        assertTrue(title.containsMatchIn("Readync 5.28.2 with Play Books"))
        for (other in listOf("Readync 5.28.2", "Send to Readync 1.1.0", "Readync 5.14.0")) assertFalse(title.containsMatchIn(other))
        assertTrue(Regex(settings.getString("apkFilterRegEx")).containsMatchIn("Readync-PlayBooks.apk"))
        assertFalse(Regex(settings.getString("apkFilterRegEx")).containsMatchIn("Readync.apk"))
        // Its tag gives exactly the version name the app reports.
        assertEquals("5.28.2-playbooks", Regex(settings.getString("versionExtractionRegEx")).find("v5.28.2-playbooks")?.value)
        assertTrue(settings.getBoolean("includePrereleases") && settings.getBoolean("fallbackToOlderReleases"))
    }

    @Test fun theLinkCarriesTheSettings() {
        val link = AppUpdater.playBooksLink()
        assertTrue(link.startsWith("obtainium://app/%7B")); assertFalse('+' in link.removePrefix("obtainium://app/"))
        val back = java.net.URI(link).path.removePrefix("/")
        assertEquals("io.github.prithirajn.trackersync.lite", JSONObject(back).getString("id"))
        assertEquals(link, AppUpdater.updateLink("PrithirajN/Readync", books = true))
        assertEquals("obtainium://add/https://github.com/PrithirajN/Readync", AppUpdater.updateLink("PrithirajN/Readync", books = false))
    }

    @Test fun aNewerVersionIsSeenFromEither() {
        assertTrue(AppUpdater.isNewer("5.28.3", "5.28.2-playbooks"))
        assertFalse(AppUpdater.isNewer("5.28.2", "5.28.2-playbooks"))
    }
}
