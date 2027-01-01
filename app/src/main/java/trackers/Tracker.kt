package io.github.prithirajn.readync.trackers

import io.github.prithirajn.readync.data.Link
import io.github.prithirajn.readync.data.ReadStatus
import io.github.prithirajn.readync.data.Visibility
import org.json.JSONObject

// Patterns used inside functions, built once (not on every call).
private val RX_1 = Regex("\\b(1[5-9]\\d\\d|20\\d\\d)\\b")

/** A search hit on a tracker. */
data class RemoteBook(
    val id: String,
    val title: String,
    val author: String?,
    val uuid: String? = null,
    val coverUrl: String? = null,
    val pages: Int? = null,
    /** How many ratings the tracker shows; breaks ties between editions with the same title. */
    val popularity: Int? = null,
    // Shown when picking a match by hand, to tell editions apart. Each tracker fills what it has.
    /** Average rating out of 5. */
    val rating: Double? = null,
    val ratingsCount: Int? = null,
    val reviewsCount: Int? = null,
    /** People who've read or shelved it (Hardcover). */
    val readers: Int? = null,
    val year: Int? = null,
    /** Paperback, Kindle Edition, Audiobook… */
    val format: String? = null,
    val editions: Int? = null,
    /** Already on one of the user's shelves on this tracker (set by the app, not the tracker). */
    val onShelf: Boolean = false,
    /** What this copy holds, on your own server: "Ebook", "Audiobook", "Read-along" (BookOrbit). */
    val kinds: List<String> = emptyList(),
    /** Only an audiobook: never matched by itself to a book you read. */
    val audioOnly: Boolean = false,
    /** "Binti #1". */
    val series: String? = null,
    val narrator: String? = null,
    /** An audiobook's length. */
    val minutes: Int? = null,
    /** Which of the server's libraries it's in. */
    val library: String? = null,
    /** Its cover, fetched with your sign-in and kept only for this list (a file on the phone). */
    val coverFile: String? = null,
)

/** "12,345", "12.3k", "1.2M" → a number; null when there's none. */
fun parseCount(raw: String?): Int? {
    val t = raw?.trim()?.replace(",", "")?.lowercase() ?: return null
    val m = Regex("^(\\d+(?:\\.\\d+)?)\\s*([km])?$").find(t) ?: return null
    val n = m.groupValues[1].toDoubleOrNull() ?: return null
    val mult = when (m.groupValues[2]) { "k" -> 1_000.0; "m" -> 1_000_000.0; else -> 1.0 }
    return Math.round(n * mult).toInt()
}

/** First of [keys] that holds a number (or a numeric string). For APIs whose field names vary. */
fun JSONObject.firstNumber(vararg keys: String): Double? {
    for (k in keys) {
        when (val v = opt(k)) {
            is Number -> return v.toDouble()
            is String -> v.trim().toDoubleOrNull()?.let { return it }
        }
    }
    return null
}

/** A four-digit year from the first of [keys] that has one ("2016", "2016-05-03", 2016). */
fun JSONObject.firstYear(vararg keys: String): Int? {
    for (k in keys) {
        val v = opt(k) ?: continue
        if (v == JSONObject.NULL) continue
        RX_1.find(v.toString())?.let { return it.groupValues[1].toInt() }
    }
    return null
}

/** What the tracker shows for a linked book. [percent] is null where it can't be read back. */
data class RemoteState(val status: ReadStatus?, val percent: Int?)

/** How a tracker signs in. */
enum class SignInKind {
    PASSWORD, WEBVIEW, TOKEN, DEVICE_CODE,

    /** A server address, then a username and password or an API key ([Tracker.serverLogin]). */
    SERVER,

    /** Your own app's client ID, then the service's sign-in page (OAuth with PKCE, [Tracker.oauthStart]). */
    OAUTH,

    /** Google's own sheet on the phone (Play services' authorization for a scope): Google Books. */
    GOOGLE,

    /** No password: your email, then the code the service emails you ([Tracker.requestSignInCode], [Tracker.signInWithCode]). */
    EMAIL_CODE,
}

/** What a [SignInKind.SERVER] sign-in asks for. */
data class ServerLogin(
    val serverPlaceholder: String,
    /** Null when there's no username (an API key alone). */
    val userLabel: String?,
    val secretLabel: String,
    /** Shown as dots, like a password. */
    val secretIsPassword: Boolean = true,
    /** Where to find what's asked for. */
    val help: String,
    /** What's kept on this phone. */
    val keptNote: String,
    /** Filled in already (a public server). */
    val defaultServer: String? = null,
    /** The username may be left empty (an API key instead of a password). */
    val userOptional: Boolean = false,
    /** What the first field is called (a Bluesky account's host, not a server you run). */
    val serverLabel: String = "Server address",
)

/** A sign-in page opened for [SignInKind.OAUTH], and what finishing it needs. */
data class OAuthStart(val url: String, val redirectUri: String, val verifier: String, val state: String)

/**
 * Where you are in a book on a service you also read or listen on (Audiobookshelf, Jellyfin…).
 * [updatedAt] is unix seconds; positions older than the book's own are ignored.
 */
data class RemotePosition(val fraction: Double, val finished: Boolean, val updatedAt: Long)

/**
 * The exact place in a CrossPoint book (KOReader's XPointer, "/body/DocFragment[12]/…") and its
 * fraction, for services that need it (Readest, BookOrbit, KOSync). Set up by the sync engine.
 */
object ExactPositions {
    @Volatile var lookup: ((document: String) -> Pair<String, Double>?)? = null
    fun of(document: String): Pair<String, Double>? = runCatching { lookup?.invoke(document) }.getOrNull()
}

/**
 * Where a highlight's words are in its book as KOReader writes places (start and end XPointers,
 * "/body/DocFragment[12]/body/div/p[3]/text()[1].42"), worked out from the book's file here.
 * Null without the file, or when its words aren't found. Set up by the sync engine.
 */
object HighlightPlaces {
    @Volatile var lookup: ((document: String, clip: io.github.prithirajn.readync.source.Clipping) -> Pair<String, String>?)? = null
    fun of(document: String, clip: io.github.prithirajn.readync.source.Clipping): Pair<String, String>? = runCatching { lookup?.invoke(document, clip) }.getOrNull()
}

/** A page bookmark on a service ([Tracker.syncsBookmarks]): its id there, its place (a KOReader XPointer; empty when it can't be worked out, so it isn't taken for deleted), a label, and when made (unix seconds). */
/** The book a tracker has behind a document of ours: its catalogue's, one only you have there, or none; and its page. */
data class Behind(val kind: Kind, val url: String? = null) { enum class Kind { CATALOGUE, PRIVATE, NONE } }

data class RemoteBookmark(val id: String, val xpath: String, val title: String?, val createdAt: Long)

/** "https://" added when missing, trailing slashes dropped. */
fun serverBase(server: String): String {
    var u = server.trim()
    if (!u.contains("://")) u = "https://$u"
    return u.trimEnd('/')
}

/** Random URL-safe text (PKCE verifiers, OAuth state). */
fun randomUrlSafe(bytes: Int = 48): String {
    val b = ByteArray(bytes)
    java.security.SecureRandom().nextBytes(b)
    return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b)
}

/** The PKCE challenge for [verifier] (S256). */
fun pkceChallenge(verifier: String): String =
    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
    )

fun md5Hex(s: String): String =
    java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

/** An ISO-8601 time ("2026-11-11T10:00:00Z", with or without fractions or an offset) as unix seconds; 0 when unreadable. */
fun isoSeconds(v: Any?): Long {
    val t = (v as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
    return runCatching { java.time.OffsetDateTime.parse(t).toEpochSecond() }.getOrNull()
        ?: runCatching { java.time.Instant.parse(t).epochSecond }.getOrNull()
        ?: runCatching { java.time.LocalDateTime.parse(t).toEpochSecond(java.time.ZoneOffset.UTC) }.getOrNull()
        ?: 0
}

/**
 * A day kept as midnight UTC ("2026-12-28T00:00:00.000Z": BookOrbit's start and finish days), as that same day
 * here. West of Greenwich midnight UTC is the evening before, so every day went to the trackers one early
 * (29 Dec, a report from the US). A real moment, and a day that's already right here, stay as they are.
 */
fun daySeconds(v: Any?, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long {
    val at = isoSeconds(v)
    if (at <= 0 || at % 86_400 != 0L) return at
    val utc = java.time.Instant.ofEpochSecond(at)
    val day = utc.atZone(java.time.ZoneOffset.UTC).toLocalDate()
    return if (utc.atZone(zone).toLocalDate() == day) at else day.atStartOfDay(zone).toEpochSecond()
}

/** A pairing started on a tracker: the user approves [userCode] at [verificationUri]. */
data class DeviceLink(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

sealed class DevicePoll {
    data class Linked(val result: SignInResult) : DevicePoll()
    object Pending : DevicePoll()
    data class Failed(val message: String) : DevicePoll()
}

/** What "Only me" can do on a tracker. */
enum class PrivacySupport {
    /** The progress request itself has a visibility flag (Pagebound). */
    PER_UPDATE_FLAG,

    /** No flag: Only me sends status changes and skips progress posts (StoryGraph, Goodreads). */
    SKIP_PROGRESS,

    /** Progress is sent privately; a public mode isn't known yet (Fable). */
    PRIVATE_ONLY,
}

/**
 * A tracker's login, as a JSON object the adapter reads and updates (refreshed tokens,
 * new cookies). The sync engine saves it back encrypted when [changed] is set.
 */
class Session(json: String?) {
    val data: JSONObject = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    /** The service's "Who can see updates" setting for this pass; not saved with the login. */
    var visibility: Visibility = Visibility.PRIVATE
    var changed: Boolean = false
        private set

    /** The login as it was last saved: how [renewed] finds whose it is. */
    private var saved: String? = json

    fun put(key: String, value: Any?) {
        data.put(key, value ?: JSONObject.NULL)
        changed = true
        // Saved straight away wherever the login was used (a refreshed token, new cookies): some
        // places that use a login didn't save it, and a site that replaces its token on renewal
        // then asked you to sign in again.
        val now = encode()
        val was = saved
        if (was != null && was != now) {
            runCatching { renewed?.invoke(was, now) }
            saved = now
        }
    }

    fun encode(): String = data.toString()

    companion object {
        /** Set by the app: (login before, login now) saved to the service that holds the one before. */
        @Volatile var renewed: ((String, String) -> Unit)? = null
    }
}

/** What a tracker takes from the finish flow. */
enum class ReviewSupport { NONE, RATING, RATING_AND_TEXT }

/** Where highlights can go on a tracker. */
enum class HighlightSupport {
    NONE,

    /** A private place, like StoryGraph's reading journal. */
    PRIVATE_JOURNAL,

    /** Only a public post (Goodreads status, Pagebound forum): needs "Everyone". */
    PUBLIC_POST,
}

data class SignInResult(val credential: String, val account: String)

/**
 * A book on the user's own shelves on a tracker that can act as a source. [fraction] is 0–1;
 * [updatedAt] is unix seconds.
 */
data class LibraryBook(
    val id: String,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    val status: ReadStatus?,
    val fraction: Double?,
    val updatedAt: Long,
    /** Every id the tracker gives this book ("book:7", "work:70"…), to recognise it later. */
    val keys: Set<String> = emptySet(),
    /** When it was finished there (unix seconds), for finished books. */
    val finishedAt: Long? = null,
    val startedAt: Long? = null,
    /** Your rating there (stars out of 5), when the tracker shares it. */
    val rating: Double? = null,
    /** Print page count, when the tracker has one. */
    val pageCount: Int? = null,
    /** "ebook", "audiobook", "physical"… as the tracker names it. */
    val mediaKind: String? = null,
    val description: String? = null,
    /** Your review there, when the tracker shares it (for bringing your history in). */
    val review: String? = null,
    /** Your one-sentence verdict there (Seekquel). */
    val oneLiner: String? = null,
    /** Day by day, when the tracker keeps it ("2024-03-09" -> that day), for bringing your history in. */
    val days: Map<String, io.github.prithirajn.readync.data.ReadDay> = emptyMap(),
    /** Your highlights there, when the tracker shares them, for bringing your history in. */
    val quotes: List<io.github.prithirajn.readync.data.ImportedQuote> = emptyList(),
)

/**
 * How you're reading a book ("physical", "ebook", "audiobook"), when you said (a book added by
 * hand, 20 Dec), by its document; for trackers that keep the format on your entry. Set by the app.
 */
object BookFormat {
    @Volatile var of: (document: String) -> String? = { null }
}

interface Tracker {
    /**
     * The smallest rating step this tracker takes (stars). Ratings here can be finer (Seekquel
     * gives tenths), so each tracker gets the nearest step it has: 4.3 is 4.5 at half stars and
     * 4.25 at quarter stars; exact halfway rounds up.
     */
    val ratingStep: Double get() = 0.5

    /** [rating] at this tracker's step, between one step and 5. */
    fun stepRating(rating: Double): Double {
        val n = Math.round(rating / ratingStep + 1e-9).toDouble()
        // Rounded to hundredths so 43 × 0.1 is sent as 4.3, not 4.300000000000001.
        return (Math.round(n * ratingStep * 100) / 100.0).coerceIn(ratingStep, 5.0)
    }

    val id: String
    val name: String
    val signInKind: SignInKind
    val privacy: PrivacySupport

    /** Shown with a Beta badge. */
    val beta: Boolean get() = signInKind == SignInKind.WEBVIEW || signInKind == SignInKind.DEVICE_CODE

    /** The line under a beta service's settings (a default one is shown when null). */
    val betaNote: String? get() = null

    /**
     * It's often off or out of reach (calibre on your computer): not answering is no error, it's left alone
     * for a while and caught up the next time, however long that takes.
     */
    val oftenAway: Boolean get() = false

    /** One line under its name in the list, before it's linked. */
    val hint: String? get() = null

    /** For TOKEN sign-in: where the token is made (opened from the sheet), and how it's asked for. */
    val tokenUrl: String? get() = null
    val tokenLabel: String get() = "API token"
    val tokenPlaceholder: String get() = ""
    val tokenNote: String get() = "The token is stored encrypted on this phone. You can revoke it on $name any time."

    /** For SERVER sign-in. */
    val serverLogin: ServerLogin? get() = null
    fun signInWithServer(server: String, user: String, secret: String): SignInResult = throw UnsupportedOperationException()

    /** For OAUTH sign-in: how to make the app whose client ID is asked for. */
    val oauthHelp: String get() = ""
    fun oauthStart(clientId: String): OAuthStart = throw UnsupportedOperationException()
    /** Swaps the [code] the sign-in page gave for a login. */
    fun oauthFinish(clientId: String, code: String, start: OAuthStart): SignInResult = throw UnsupportedOperationException()

    /**
     * False for a service nothing is sent to (Spotify, which only says where you are): no updates
     * are queued or sent, it only brings positions in ([bringsPositions]).
     */
    val writes: Boolean get() = true

    /** True when only its library is read: books aren't matched there and nothing is sent (Play Books without Google's sign-in). */
    val libraryOnly: Boolean get() = false

    /** False when it keeps statuses only (Micro.blog's shelves, Reader's archive): no progress is sent. */
    val takesProgress: Boolean get() = true

    /**
     * Progress that waited longer than this (seconds) isn't sent: on a tracker where it's a post
     * others see (Goodreads, Fable), a day-old update would land in your friends' feeds as new.
     * Null: always sent. (ShelfSync 1.7.0.)
     */
    val progressFreshFor: Long? get() = null

    /**
     * True when it can say where you are in a linked book ([position]), so reading or listening
     * further there moves the book here (through the main-source check: asked about, unless you
     * said to always use it).
     */
    val bringsPositions: Boolean get() = false
    fun position(session: Session, link: Link): RemotePosition? = null

    /** True when [state] returns the remote percentage (enables never-go-backwards). */
    val readsProgress: Boolean

    /**
     * For a tracker that isn't [readsProgress]: [state] may still say how far you are there (null when it
     * couldn't be read). A place further along than what was last sent isn't moved back.
     */
    val seesFurther: Boolean get() = false

    /**
     * A place further along there counts even when it's older than the book's own here: listened or read
     * ahead there before the reader last synced (crosspoint-sync e069b6f, 5a1ee49).
     */
    val furthestWins: Boolean get() = false
    val statuses: Set<ReadStatus>

    /** For WEBVIEW sign-in: the page to open, and the cookie that proves the user is signed in. */
    val signInUrl: String? get() = null
    val cookieUrl: String? get() = null
    val sessionCookie: String? get() = null

    /** One line under the privacy setting explaining what Only me means here. */
    val privacyNote: String

    fun signInWithPassword(email: String, password: String): SignInResult =
        throw UnsupportedOperationException()

    /** A web sign-in that can also be done with an email and password ([signInWithPassword]). */
    val passwordToo: Boolean get() = false

    fun signInWithCookies(cookieHeader: String, userAgent: String): SignInResult =
        throw UnsupportedOperationException()

    fun signInWithToken(token: String): SignInResult = throw UnsupportedOperationException()

    /** For EMAIL_CODE sign-in: asks the service to email a login code to [email]. */
    fun requestSignInCode(email: String): Unit = throw UnsupportedOperationException()

    /** For EMAIL_CODE sign-in: the emailed [code] exchanged for a session. */
    fun signInWithCode(email: String, code: String): SignInResult = throw UnsupportedOperationException()

    /** For TOKEN sign-in: where to get the token, shown on the sign-in sheet. */
    val tokenHelp: String get() = ""

    fun beginDeviceLink(): DeviceLink = throw UnsupportedOperationException()
    fun pollDeviceLink(deviceCode: String): DevicePoll = throw UnsupportedOperationException()

    /**
     * True when the tracker knows books by CrossPoint's own document id (Seekquel speaks
     * KOSync), so nothing is searched: every book links to itself.
     */
    val matchesByDocument: Boolean get() = false

    /** For DEVICE_CODE sign-in: where the user enters the code. */
    val pairingHelp: String get() = ""

    /**
     * For [matchesByDocument] trackers: the user picked [book] by hand, so tell the tracker
     * this document is that book. Others link locally and need nothing here.
     */
    fun linkToBook(session: Session, document: String, title: String?, author: String?, book: RemoteBook, percent: Int) {}

    fun search(session: Session, title: String, author: String?): List<RemoteBook>

    /** [books] with more to tell them apart by (covers, year, length), for picking a match by hand. */
    fun describe(session: Session, books: List<RemoteBook>): List<RemoteBook> = books

    /**
     * Books already on the user's reading and to-read shelves. Matching tries these first,
     * so the edition the user already shelved wins over another edition from search.
     */
    fun shelfCandidates(session: Session): List<RemoteBook> = emptyList()
    fun state(session: Session, link: Link): RemoteState
    fun setStatus(session: Session, link: Link, status: ReadStatus)

    /**
     * A finished book read again ("Read again"): back to Reading there as a new read. By default
     * just the status; trackers that keep reads (Hardcover) start a fresh one, the old left as is.
     */
    fun startReread(session: Session, link: Link) = setStatus(session, link, ReadStatus.READING)

    /**
     * Highlights here are stored under Readync's own id for each (Seekquel, Readest) or matched by
     * place and words (BookOrbit): sending one again replaces it, never doubles it.
     */
    val highlightsKeyedById: Boolean get() = false

    /** Whether [existingHighlightTexts] can read back what's already there. */
    val checksHighlights: Boolean get() = false

    /**
     * Everything already posted for this book (its notes and quotes), as one block of text to look
     * a passage up in; null when it can't be read. Only for trackers with [checksHighlights].
     */
    fun existingHighlightTexts(session: Session, link: Link): String? = null

    /** Whether [highlights] brings highlights made there back here. */
    val bringsHighlights: Boolean get() = false

    /** Highlights made in this app for the book (with their notes), to keep here as your own. */
    fun highlights(session: Session, link: Link): List<io.github.prithirajn.readync.source.Clipping> = emptyList()
    fun pushProgress(session: Session, link: Link, percent: Int, visibility: Visibility)

    /** Whether a progress update can carry the day you read (yesterday's reading on yesterday). */
    val datesProgress: Boolean get() = false

    /**
     * Progress read on [readAt] (unix seconds) that is only now being sent: dated that day where the
     * tracker allows it ([datesProgress]); otherwise sent as usual and dated today by the tracker.
     */
    fun pushProgressOn(session: Session, link: Link, percent: Int, visibility: Visibility, readAt: Long) = pushProgress(session, link, percent, visibility)

    /**
     * For a tracker that doesn't report progress to apps ([readsProgress] false): the percentage
     * its own site shows, read the way the page gets it, for the "What each tracker says" view.
     * Best effort; null when it can't be found. Never used to decide what's sent.
     */
    fun peekPercent(session: Session, link: Link): Int? = null

    /**
     * For a tracker that keeps a daily reading streak (Fable): marks the book as read today when
     * you read it but the whole-number percentage didn't move, so no progress went out. Once a
     * day per book; true when it was sent just now (not when it already had today).
     */
    fun readToday(session: Session, link: Link): Boolean = false

    /**
     * True when each highlight entry also sets your reading progress there (a Goodreads status
     * update, a StoryGraph journal entry): entries go out at each highlight's own position (not behind what's there), and
     * your real position is sent again after them.
     */
    val highlightEntriesSetProgress: Boolean get() = false

    /**
     * After adding a book: which of its details the tracker didn't keep ("cover", "description"…),
     * read back from it, or null when it can't tell. Named in the Add sheet and the activity log.
     */
    fun missingAfterAdd(session: Session, document: String, remoteId: String, details: io.github.prithirajn.readync.source.BookDetails): List<String>? = null

    /** Whether a book it doesn't have can be added to it from the app. */
    val addsBooks: Boolean get() = false

    /** What adding a book there means ("Added to StoryGraph's catalogue; volunteer librarians may review it"). */
    val addBookNote: String? get() = null

    /**
     * Creates the book on the tracker from [details] (for [document], the book here) and returns
     * it, to match the book to. Throws when the tracker refuses.
     */
    fun addBook(session: Session, document: String, details: io.github.prithirajn.readync.source.BookDetails): RemoteBook =
        throw io.github.prithirajn.readync.net.ServiceException("$name doesn't let apps add books")

    /** The tracker's own add-a-book page, to open in the app filled in when adding through its form fails. */
    val addBookPage: String? get() = null

    /** The new book's id in the address the site goes to after it's created. */
    val addedBookId: Regex? get() = null

    /** The tracker's own book id for what [addedBookId] found (Hardcover's addresses carry a name, not the id). */
    fun resolveAddedId(session: Session, found: String): String = found

    /** The sign-in cookies to open [addBookPage] as you: (site address, "name=value") pairs. */
    fun webCookies(session: Session): List<Pair<String, String>> = emptyList()

    /** Whether a highlight sent on its own (with its id kept) can be deleted there. */
    val deletesHighlights: Boolean get() = false

    /** Deletes the entry [remoteId] that a highlight became. */
    fun deleteHighlight(session: Session, remoteId: String) {
        throw io.github.prithirajn.readync.net.ServiceException("$name can't delete highlights from apps")
    }

    /** Whether a progress update can carry new highlights in the same entry ([pushProgressWithHighlights]). */
    val progressCarriesHighlights: Boolean get() = false

    /** Progress and [clips] in one entry; false when they don't fit, so the caller sends progress alone. */
    fun pushProgressWithHighlights(
        session: Session, link: Link, percent: Int, visibility: Visibility,
        clips: List<io.github.prithirajn.readync.source.Clipping>,
    ): Boolean = false

    /** True when [library] can list the user's books, so they can be sent on to other trackers. */
    val readsLibrary: Boolean get() = false

    /** True when [highlights] works for a book brought in by [library] (its link's externalId = the id there). */
    val highlightsForOwnBooks: Boolean get() = false

    /** The user's books with their status and progress. Only for [readsLibrary] trackers. */
    fun library(session: Session): List<LibraryBook> = emptyList()

    /**
     * The library ids (as in [LibraryBook.keys]) of a book this app sent there, so it's
     * recognised when the library is read back. Empty until the tracker has matched it.
     */
    fun libraryKeys(session: Session, link: Link): Set<String> = emptySet()

    /** Ratings (out of 5) and review text, from the finish flow. */
    val reviews: ReviewSupport get() = ReviewSupport.NONE

    /** True where a review can have a heading or a title: your one-liner goes there ("### …" first in the text). */
    val titlesReviews: Boolean get() = false

    /**
     * The words of your review there now: "" when there's none (or when sending never replaces one), null
     * when it can't be told. Asked before a one-liner goes alone, so it doesn't replace a review written there.
     */
    fun reviewThere(session: Session, link: Link): String? = null

    /** Saves a rating and/or review text; a null leaves that part as it is there. */
    fun setReview(session: Session, link: Link, rating: Double?, text: String?): Unit =
        throw UnsupportedOperationException()

    /** True when [setDates] puts real start and finish days on the tracker. */
    val takesDates: Boolean get() = false

    /** Whether a start day can go on its own, before the book is finished (StoryGraph: only with a finish). */
    val takesStartAlone: Boolean get() = true

    /** The days you started and finished this book (null leaves that date as it is). */
    fun setDates(session: Session, link: Link, started: java.time.LocalDate?, finished: java.time.LocalDate?) {}

    /** Editions with this ISBN (13 or 10 digits), for adding a physical book by its barcode. */
    fun findByIsbn(session: Session, isbn: String): List<RemoteBook> = emptyList()

    /** A rating can be taken off there: [setReview] with 0 stars. */
    val clearsRatings: Boolean get() = false

    val highlights: HighlightSupport get() = HighlightSupport.NONE

    /**
     * True when the service keeps page bookmarks Readync can read and add ([bookmarks],
     * [addBookmark]): your CrossPoint bookmarks go there, and ones made there come to CrossPoint.
     */
    val syncsBookmarks: Boolean get() = false
    fun bookmarks(session: Session, link: Link): List<RemoteBookmark> = emptyList()
    /** Adds a bookmark at [xpath] (a KOReader XPointer) with [title]; returns its id there. */
    fun addBookmark(session: Session, link: Link, xpath: String, title: String?): String? = null
    /** Deletes a bookmark this app put there or brought from there ([RemoteBookmark.id]). */
    fun deleteBookmark(session: Session, link: Link, remoteId: String) {}

    /**
     * True when highlights go out as posts whose audience is set on the post itself (Fable), so
     * they don't depend on "Who can see updates" (which this tracker doesn't let apps choose).
     */
    val highlightsIgnoreVisibility: Boolean get() = false

    /** One line under the highlights switch saying where they go. */
    val highlightsNote: String get() = ""

    /**
     * The book's own page on this tracker's site, to check the match is the right book and edition.
     * Null when there's no page to open. May ask the tracker (a slug or edition it doesn't keep in the link).
     */
    fun bookPageUrl(session: Session, link: Link): String? = null

    /**
     * For [matchesByDocument] trackers: which book stands behind the document there, if any. They take
     * progress for one they have no book for, so a link alone doesn't say. Null when it couldn't be asked.
     */
    fun behind(session: Session, link: Link): Behind? = null

    /** For diagnostics: what the service holds for this book, as a short line of its own fields (never keys). */
    fun diagnose(session: Session, link: Link): String? = null

    // ---- Your shelves, favourites and owned books ----

    /** Your shelves go here as its own shelves, tags, lists or collections. */
    val takesShelves: Boolean get() = false
    /** What a shelf is called here, for the settings line ("shelf", "tag", "list", "collection"). */
    val shelfWord: String get() = "shelf"
    /** It has favourites (a shelf, list or button). */
    val takesFavorites: Boolean get() = false
    /** It can mark a book as one you own. */
    val takesOwned: Boolean get() = false

    /** Puts the book on (or takes it off) your shelf [name] there. True when something changed. */
    fun setOnShelf(session: Session, link: Link, name: String, on: Boolean): Boolean = false
    /** Adds the book to (or takes it off) your favourites there. True when something changed. */
    fun setFavorite(session: Session, link: Link, on: Boolean): Boolean = false
    /** Marks the book as owned (or not) there. True when something changed. */
    fun setOwned(session: Session, link: Link, owned: Boolean): Boolean = false

    /** True when each highlight is its own entry there anyway (so each is sent alone, keeping its id). */
    val oneEntryPerHighlight: Boolean get() = false

    /** True when [postHighlight] can replace an entry it sent before, given that entry's id. */
    val updatesHighlights: Boolean get() = false

    /**
     * Sends one highlight as its own entry and returns the entry's id there (when known), or,
     * with [previousId], replaces that entry where the tracker allows; otherwise posts again.
     */
    fun postHighlight(
        session: Session,
        link: Link,
        percent: Int,
        clip: io.github.prithirajn.readync.source.Clipping,
        previousId: String?,
    ): String? {
        postHighlights(session, link, percent, listOf(clip))
        return null
    }

    /** Sends a batch of new highlights for one book as one entry (or a few, if long). */
    fun postHighlights(session: Session, link: Link, percent: Int, entries: List<io.github.prithirajn.readync.source.Clipping>): Unit =
        throw UnsupportedOperationException()
}

/** Formats highlights the same way for every tracker; splits into parts of at most [limit] chars. */
fun formatHighlights(entries: List<io.github.prithirajn.readync.source.Clipping>, limit: Int): List<String> {
    val blocks = entries.sortedBy { it.createdAt }.map { c ->
        buildString {
            // A spoiler going to a public post with no spoiler setting of its own: said first.
            if (c.spoilerWarning) append("\u26A0\uFE0F Spoiler warning\n\n")
            append(quoted(c.text))
            c.note?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\nNote: ").append(it) }
            val where = listOfNotNull(
                c.chapter?.trim()?.takeIf { it.isNotEmpty() },
                io.github.prithirajn.readync.sync.HighlightPosition.label(c),
            ).joinToString(" \u00B7 ")
            if (where.isNotEmpty()) append("\n\u2014 ").append(where)
        }
    }
    val parts = ArrayList<String>()
    val cur = StringBuilder()
    for (b in blocks) {
        val piece = if (b.length > limit) b.take(limit - 1) + "\u2026" else b
        if (cur.isNotEmpty() && cur.length + 2 + piece.length > limit) {
            parts.add(cur.toString()); cur.setLength(0)
        }
        if (cur.isNotEmpty()) cur.append("\n\n")
        cur.append(piece)
    }
    if (cur.isNotEmpty()) parts.add(cur.toString())
    return parts
}

object Trackers {
    val all: List<Tracker> =
        listOf(
            HardcoverTracker, FableTracker, PageboundTracker, StoryGraphTracker, GoodreadsTracker, SeekquelTracker, LibraryThingTracker,
            LiteralTracker, BookWyrmTracker, OpenLibraryTracker, GoogleBooksTracker, KitsuTracker, NeoDBTracker, PopfeedTracker, UnderstoryTracker, OkuTracker,
            // Reading apps and servers, as crosspoint-sync connects them.
            ReadwiseReaderTracker, ReadwiseBooksTracker, StorytellerTracker, BookFusionTracker, AudiobookshelfTracker, JellyfinTracker, EmbyTracker,
            BookOrbitTracker, SpotifyTracker, ReadestTracker, EmbertaleTracker, KavitaTracker, KomgaTracker, MicroblogTracker,
            BookLoreTracker, CalibreWebTracker, StumpTracker, KoboTracker, PocketBookTracker, PlexTracker, StorytelTracker, CalibreTracker,
        )
    fun byId(id: String): Tracker? = all.firstOrNull { it.id == id }
}

/** The reason a server gave for refusing a request ("message", "error", "errors"), shortened. */
fun serverReason(body: String?): String? {
    if (body.isNullOrBlank()) return null
    val o = runCatching { org.json.JSONObject(body) }.getOrNull() ?: return body.trim().takeIf { it.length in 1..160 && !it.startsWith("<") }
    fun text(v: Any?): String? = when (v) {
        null, org.json.JSONObject.NULL -> null
        is String -> v
        is org.json.JSONArray -> (0 until v.length()).mapNotNull { text(v.opt(it)) }.joinToString("; ")
        is org.json.JSONObject -> v.keys().asSequence().mapNotNull { k -> text(v.opt(k))?.let { "$k $it" } }.joinToString("; ")
        else -> v.toString()
    }?.takeIf { it.isNotBlank() }
    return (text(o.opt("message")) ?: text(o.opt("error")) ?: text(o.opt("errors")))?.take(160)
}

/**
 * A percentage (0–100) found anywhere in [v] under a key that names one ("current_percentage",
 * "percent", "percentComplete"…), preferring the deepest, most specific match; a page/total
 * pair counts too. Null when there's none.
 */
fun findPercent(v: Any?, depth: Int = 0): Int? {
    if (depth > 8) return null
    when (v) {
        is org.json.JSONObject -> {
            for (k in v.keys()) {
                val key = k.lowercase()
                if ((key.contains("percent") || key == "progress_percentage") && !key.contains("rating")) {
                    val n = v.opt(k)
                    val d = when (n) { is Number -> n.toDouble(); is String -> n.toDoubleOrNull(); else -> null }
                    if (d != null && d in 0.0..100.0) return Math.round(if (d <= 1.0 && key.contains("fraction")) d * 100 else d).toInt()
                }
            }
            for (k in v.keys()) findPercent(v.opt(k), depth + 1)?.let { return it }
        }
        is org.json.JSONArray -> for (i in 0 until v.length()) findPercent(v.opt(i), depth + 1)?.let { return it }
    }
    return null
}

/** A passage in quotation marks, cleanly stripping doubled or tripled marks from dialogue highlights. */
fun quoted(text: String): String {
    // Invisible characters at the ends (zero-width spaces, byte-order marks) don't hide a quote mark.
    var t = text.trim { it.isWhitespace() || it in "\u200B\u200C\u200D\u2060\uFEFF" }
    if (t.isEmpty()) return ""
    val quotes = "\"\u201C\u201D\u201E\u201F\u2018\u2019\u201A\u201B'\u00AB\u00BB\u2033"
    val startsWithQuote = t.first() in quotes

    // If it already starts with a quotation mark, strip any trailing redundant duplicates
    if (startsWithQuote) {
        while (t.length > 1 && t.last() in quotes && t[t.length - 2] in quotes) {
            t = t.substring(0, t.length - 1).trimEnd()
        }
        return t
    }

    // Text did not start with a quote, but may end with dialogue quotes: strip them before wrapping
    while (t.isNotEmpty() && t.last() in quotes) {
        t = t.substring(0, t.length - 1).trimEnd()
    }
    return "\u201C$t\u201D"
}


/**
 * Renewing a sign-in where the site hands out a new refresh token each time and refuses (or signs
 * you out for) the old one used again (Readest, Kitsu, Kobo, PocketBook, Spotify, Hardcover).
 * A sync, the book page and an import can each hold their own copy of the session: one renewal at
 * a time per tracker, and a copy holding a token another copy already swapped takes that copy's
 * newer tokens instead of using the old one ("sign in again" out of nowhere before).
 */
object Renewals {
    private class Newest(val values: JSONObject, val from: LinkedHashSet<String>)
    private val newest = HashMap<String, Newest>()
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun <T> run(tracker: String, session: Session, refreshKey: String, keys: List<String>, renew: () -> T): T =
        synchronized(locks.getOrPut(tracker) { Any() }) {
            val mine = session.data.optString(refreshKey).takeIf { it.isNotEmpty() && !session.data.isNull(refreshKey) }
            val n = synchronized(newest) { newest[tracker] }
            if (n != null && mine != null && mine in n.from) {
                for (k in keys) if (n.values.has(k)) session.put(k, n.values.opt(k))
            }
            val before = session.data.optString(refreshKey).takeIf { it.isNotEmpty() && !session.data.isNull(refreshKey) }
            val out = renew()
            val after = session.data.optString(refreshKey).takeIf { it.isNotEmpty() && !session.data.isNull(refreshKey) }
            if (before != null && after != null && after != before) synchronized(newest) {
                val prev = newest[tracker]
                val from = prev?.takeIf { before == prev.values.optString(refreshKey) || before in prev.from }?.from ?: LinkedHashSet()
                from.add(before)
                while (from.size > 20) from.remove(from.first())
                newest[tracker] = Newest(JSONObject().also { j -> keys.forEach { k -> j.put(k, session.data.opt(k) ?: JSONObject.NULL) } }, from)
            }
            out
        }
}
