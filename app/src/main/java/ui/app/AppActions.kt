package io.github.prithirajn.readync.ui

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Things asked of the app from outside a screen: a shortcut, a notification, a shared link,
 * the Quick Settings tile. MainActivity sets one; the app picks it up and clears it.
 */
sealed interface AppAction {
    data class Rate(val document: String) : AppAction
    data object Services : AppAction
    data object AddBook : AppAction
    /** In a shop: the add sheet with the barcode scanner open, to check a book. */
    data object CheckBook : AppAction
    data class AddFromShare(val query: String) : AppAction
    /** A story's page shared from AO3, Royal Road, Scribble Hub, Wattpad…: added as a book. */
    data class AddStory(val url: String) : AppAction
    data object Snap : AppAction
    data object Sync : AppAction
    /** Open a book's page in the Library (from the Highlights tab). */
    data class OpenBook(val document: String) : AppAction
    /** Open a book's page on its Journal tab (from the journal notification, the Library's "Write a line"). */
    data class OpenJournal(val document: String) : AppAction
    /** New & upcoming, on the Activity tab (from its notification). */
    data object Releases : AppAction
    /** The SFF tab, opened at a story ([storyId]) when there is one (from its notification). */
    data class Sff(val storyId: String? = null) : AppAction
    /** One of the Services tab's screens ("kohl": KOReader highlights). */
    data class ServicePage(val page: String) : AppAction
    /** Catalogs › Posts, with a shared post's link (in [PostShare]). */
    data object Posts : AppAction
    /** Catalogs › Deals (a shop's page shared, a price notification). */
    data object Deals : AppAction
    /** Discover › Catalogs (your OPDS catalogs), from Sync › Devices. */
    data object Catalogs : AppAction
    /** The Highlights tab (the Library's "see all", a highlight notification). */
    data object Highlights : AppAction
    /** Real spines from a photo of a shelf; [fromRoom]: closing it goes back to the reading room. */
    data class ScanShelf(val fromRoom: Boolean = false) : AppAction
    /** Stats, with the week's recap open (from the Sunday notification); Stats clears it. */
    data object Recap : AppAction
    /** The Stats tab (from Getting started and the tips). */
    data object StatsTab : AppAction
    /** A Google sign-in finished in the browser after Readync was closed (GoogleWebSignIn): link [trackerId] with it. */
    data class GoogleSignedIn(val trackerId: String, val refreshToken: String, val email: String?) : AppAction
}

/** Which of the Catalogs tab's views to show (Search, Posts, Deals), when something outside it asks. */
object CatalogsGo {
    val mode = MutableStateFlow<String?>(null)
    /** A search to run in the catalogs (from Discover's search box). */
    val query = MutableStateFlow<String?>(null)
}

/** Discover's sections, in the order its pills show them. */
enum class DiscoverSection(val label: String) { NEWS("News"), RELEASES("Releases"), DEALS("Deals"), CATALOGS("Catalogs") }

/** Which Discover section to show, when something outside it asks (a notification, a share). */
object DiscoverGo {
    val section = MutableStateFlow<DiscoverSection?>(null)
}

/** What Deals should open when something outside it asks: a price watch's key, or "alerts" for Deals › Alerts. */
object DealsGo {
    val open = MutableStateFlow<String?>(null)
}

object AppActions {
    val pending = MutableStateFlow<AppAction?>(null)
}
