package io.github.prithirajn.readync.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import io.github.prithirajn.readync.R
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A highlight as a photo of a real book: the passage printed on a page (an open book curving into
 * its spine, a single page, or an index card), marked with a highlighter, pen or pencil (or your
 * own strokes), lying on a desk or on a photo of yours, with light falling across it through
 * blinds, a window or leaves, and a camera's angle and focus.
 *
 * Everything is drawn on the phone: the page as a picture of its own (paper, grain, the text
 * showing through from the back of the leaf, the print, the mark, the shading into the binding),
 * then bent over a curved surface and seen through a camera (a bitmap mesh), then the light, the
 * focus and the grain of a photo on top.
 *
 * No text is made up. Around your passage goes, in this order of preference: the real text of its
 * page (read off a photo of the page), your other highlights from the same book, or nothing.
 */
object BookShot {

    enum class Format(val label: String, val w: Int, val h: Int) { STORY("Story", 1080, 1920), POST("Post", 1080, 1350), SQUARE("Square", 1080, 1080) }
    enum class Book(val label: String) { OPEN("Open book"), PAGE("Single page"), PRINTED("Printed card"), CARD("Index card"), DATAPAD("Datapad") }
    /**
     * One mark over part of the passage: a tool and colour over the words [from]..[to] (counted from
     * 0 in the passage as [words] splits it; -1 for the whole passage).
     */
    data class MarkSpan(val tool: Mark, val color: MarkColor, val from: Int = -1, val to: Int = -1) {
        val whole: Boolean get() = from < 0 || to < 0
    }

    /** A named look for the share sheet, under a group (Printed, Book or Studio), [dark] when asked. */
    class Preset(val name: String, val group: String, private val make: (Options, Boolean) -> Options) {
        /** This look over your last studio settings [o], dark or light, with where it's from shown or not. */
        fun apply(o: Options, dark: Boolean, source: Boolean): Options = make(o, dark).copy(source = source)
    }

    /** A printed card as it lies: flat, folded once across, or taped down at its corners. */
    enum class Finish(val label: String) { PLAIN("Plain"), FOLDED("Folded"), TAPED("Taped") }
    /** The running head: the book's title at the top or the foot of the page, or none. */
    enum class Head(val label: String) { TOP("Top"), BOTTOM("Bottom"), OFF("Off") }
    /** What's behind the desk, far off and out of focus. */
    enum class Room(val label: String) {
        NONE("Just the desk"), LIGHT("Pale"), DARK("Dark"), WALL("Wall"), BOOKSHELF("Bookshelf"), WINDOW("Window"), PLANTS("Plants"),
        BEDROOM("Bedroom"), CAFE("Café"), NIGHT_CITY("Night city"), PHOTO("Your photo"),
    }
    /** The book's boards: its own cover's colour, or a cloth binding. */
    enum class Cloth(val label: String, val color: Int?) {
        FROM_BOOK("From my cover", null), CHARCOAL("Charcoal", 0xFF2E2D2C.toInt()), OXBLOOD("Oxblood", 0xFF5C1A1C.toInt()),
        NAVY("Navy", 0xFF1D2840.toInt()), FOREST("Forest", 0xFF22392A.toInt()), CLOTH("Cloth", 0xFFB4A385.toInt()),
    }
    enum class Side(val label: String) { LEFT("Left page"), RIGHT("Right page") }
    enum class Light(val label: String) {
        NONE("Open sky"), SUNBEAM("Sunbeam"), BLINDS("Blinds"), WINDOW("Window"), LEAVES("Leaves"), LAMP("Lamp"),
        FLASH("Flash"), DAYLIGHT("Daylight"), CANDLE("Candle"), NEON("Neon signs"), MOON("Moonlight"), HOLO("Hologram"),
    }
    /** The light's colour: its own (sun, lamp, candle…), or a tint of your choosing. */
    enum class Tint(val label: String, val color: Int?) {
        AUTO("Natural", null), AMBER("Amber", 0xFFFFB45A.toInt()), ICE("Ice", 0xFFA8D8FF.toInt()), EMERALD("Emerald", 0xFF7DFFB0.toInt()),
        VIOLET("Violet", 0xFFC9A0FF.toInt()), CRIMSON("Crimson", 0xFFFF6A5A.toInt()), CYAN("Cyan", 0xFF5CF2FF.toInt()),
    }
    /** What's in the air, caught by the light. */
    enum class Air(val label: String) { NONE("Still"), DUST("Dust"), EMBERS("Embers"), MAGIC("Sparkles"), SNOW("Snow"), RAIN("Rain on glass"), STARS("Starfield") }
    enum class Angle(val label: String, val tilt: Float) { OVERHEAD("From above", 3f), SLIGHT("Leaning in", 20f), LOW("Low and close", 38f) }
    enum class Paper(val label: String, val color: Int) {
        WHITE("White", 0xFFF6F3EA.toInt()), CREAM("Cream", 0xFFF2E8D3.toInt()), IVORY("Ivory", 0xFFEEE4CB.toInt()),
        AGED("Aged", 0xFFE4D2AC.toInt()), PULP("Pulp", 0xFFE8DFCB.toInt()), RECYCLED("Recycled", 0xFFDEDACF.toInt()),
        PARCHMENT("Parchment", 0xFFE0C893.toInt()), COLD_PRESS("Cold press", 0xFFF3EFE4.toInt()), DARK("Black page", 0xFF16171B.toInt()),
    }
    enum class Ink(val label: String, val color: Int) { BLACK("Black", 0xFF1C1915.toInt()), SEPIA("Sepia", 0xFF3A2A1D.toInt()), NAVY("Navy", 0xFF1D2638.toInt()), BLOOD("Blood red", 0xFF5E1010.toInt()), SILVER("Silver", 0xFFD9DEE6.toInt()), GOLD("Gold", 0xFFE3B65A.toInt()) }
    enum class Mark(val label: String) { HIGHLIGHTER("Highlighter"), PEN("Pen"), PENCIL("Pencil"), NONE("No mark") }
    /** How your note is written on the page: pencilled or inked in the margin, or on a sticky note. */
    enum class NoteStyle(val label: String) { PENCIL("Pencil"), PEN("Pen"), STICKY("Sticky note") }
    /** Where your note goes on the page: right under the passage, sideways in the margin beside it, or at the top or foot of the page. */
    enum class NotePlace(val label: String) { UNDER("Under the passage"), SIDE("In the margin"), TOP("Top of page"), BOTTOM("Foot of page") }
    enum class MarkColor(val label: String, val color: Int) {
        YELLOW("Yellow", 0xFFFFE15A.toInt()), PINK("Pink", 0xFFFF8EB6.toInt()), GREEN("Green", 0xFFA6E86E.toInt()),
        ORANGE("Orange", 0xFFFFB357.toInt()), BLUE("Blue", 0xFF8DCBFF.toInt()), PURPLE("Purple", 0xFFC7A4FF.toInt()),
        RED("Crimson", 0xFFFF5A5A.toInt()), CYAN("Neon cyan", 0xFF5CF2FF.toInt()), GOLD("Gold", 0xFFFFC94A.toInt()),
    }
    enum class Desk(val label: String) {
        NONE("No desk"), OAK("Oak"), HONEY("Honey"), WALNUT("Walnut"), DARK("Dark wood"), STONE("Stone"), LEATHER("Leather"), METAL("Brushed steel"),
        MAP("Old map"), SAND("Desert sand"), SPACE("Deep space"), LINEN("Linen"), BEDSHEET("Bedsheet"),
        BOUCLE("Bouclé"), VELVET("Velvet"), CONCRETE("Concrete"), MARBLE("Marble"), SLATE("Slate"), BLACK("Black"),
        PLAIN("Plain"), PHOTO("Your photo"),
    }
    enum class Mode(val label: String, val hint: String) {
        CONTEXT("In context", "Your passage where it sits on the page, among the words around it."),
        APART("Set apart", "Your passage on its own, with the page's text above and below it."),
        QUOTE("Quote only", "Just the passage, alone on a quiet page."),
    }
    enum class Face(val label: String, val res: Int, val italicRes: Int?, val scale: Float) {
        GARAMOND("Garamond", R.font.book_garamond, R.font.book_garamond_italic, 1.12f),
        CRIMSON("Crimson", R.font.book_crimson, R.font.book_crimson_italic, 1.08f),
        BASKERVILLE("Baskerville", R.font.book_baskerville, null, 0.92f),
        SPECTRAL("Spectral", R.font.book_spectral, R.font.book_spectral_italic, 0.95f),
        CARDO("Cardo", R.font.book_cardo, R.font.book_cardo_italic, 1.02f),
        OLD_STANDARD("Old Standard", R.font.book_oldstandard, R.font.book_oldstandard_italic, 1.0f),
        LORA("Lora", R.font.lora, R.font.book_lora_italic, 0.95f),
        PLEX("Plex Serif", R.font.book_plex, R.font.book_plex_italic, 0.9f),
        CALADEA("Caladea", R.font.book_caladea, R.font.book_caladea_italic, 1.0f),
        INSTRUMENT("Instrument", R.font.book_instrument, R.font.book_instrument_italic, 1.12f),
        SAGA("Saga", R.font.book_youngserif, null, 0.88f),
        FUTURE("Future", R.font.book_jura, null, 0.98f),
        STARSHIP("Starship", R.font.book_tektur, null, 0.9f),
        TERMINAL("Terminal", R.font.book_plexmono, null, 0.82f),
        SYSTEM("System", R.font.book_pixelify, null, 0.95f),
    }

    data class Options(
        val format: Format = Format.POST,
        val book: Book = Book.OPEN,
        val side: Side = Side.RIGHT,
        val light: Light = Light.BLINDS,
        val strength: Float = 0.7f,
        val softness: Float = 0.5f,
        val warmth: Float = 0.7f,
        /** Which way the light falls, in degrees. */
        val lightAngle: Float = -30f,
        /** Where the light lands, -1 (one side) to 1 (the other). */
        val lightPos: Float = 0.1f,
        /** The time of day the light is set to (0 dawn, 0.5 noon, 1 night), when chosen that way. */
        val dayTime: Float = 0.3f,
        val angle: Angle = Angle.SLIGHT,
        val zoom: Float = DEFAULT_ZOOM,
        val rotate: Float = 1.5f,
        val focus: Float = 0.5f,
        val paper: Paper = Paper.CREAM,
        val grain: Float = 0.5f,
        val show: Float = 0.5f,
        val mode: Mode = Mode.CONTEXT,
        val face: Face = Face.GARAMOND,
        val size: Float = 1f,
        val spacing: Float = 1.45f,
        val ink: Ink = Ink.BLACK,
        val italic: Boolean = false,
        val mark: Mark = Mark.HIGHLIGHTER,
        val markColor: MarkColor = MarkColor.YELLOW,
        val desk: Desk = Desk.OAK,
        val photoBlur: Float = 0.3f,
        /** The photo's own grain, as a camera's sensor or film gives it. */
        val filmGrain: Float = 0.5f,
        val tint: Tint = Tint.AUTO,
        val air: Air = Air.NONE,
        val noteStyle: NoteStyle = NoteStyle.PENCIL,
        /** A bracket beside the passage and an arrow to your note, as you'd mark a book. */
        val noteLink: Boolean = true,
        val notePlace: NotePlace = NotePlace.UNDER,
        /** Moving the camera over the page, as a fraction of the book (not kept between shares). */
        val panX: Float = 0f,
        val panY: Float = 0f,
        // ---- the finer light: how wide the beam, haze in the air, the book's own shadow, the vignette ----
        val beamWidth: Float = 0.5f,
        val haze: Float = 0f,
        val shadowLength: Float = 0.5f,
        val shadowSoft: Float = 0.5f,
        val shadowDark: Float = 0.5f,
        val vignette: Float = 0.6f,
        // ---- the camera: a free tilt (degrees; below 0 = the angle's own) and exposure (-1 to 1) ----
        val tilt: Float = -1f,
        val exposure: Float = 0f,
        // ---- the book's shape: closed part way (0 wide open), curving into the spine, page edges curling ----
        val closeBook: Float = 0f,
        val spineCurve: Float = 1f,
        val leftCurl: Float = 0f,
        val rightCurl: Float = 0f,
        // ---- a printed card ----
        val cardDark: Boolean = false,
        val finish: Finish = Finish.PLAIN,
        val coffeeRing: Boolean = false,
        // ---- the page's set: the running head, the room above the text, the side margins ----
        val head: Head = Head.TOP,
        val headSpace: Float = 0.5f,
        val margins: Float = 0.5f,
        // ---- your note in the margin: its size and its slant (degrees) ----
        val noteSize: Float = 1f,
        val noteAngle: Float = -1.2f,
        // ---- what's behind the desk ----
        val room: Room = Room.NONE,
        val roomView: Float = 0.35f,
        val roomBlur: Float = 0.5f,
        // ---- things on the page: a ribbon bookmark, a pressed leaf, a turned-down corner ----
        val ribbon: Boolean = false,
        val leaf: Boolean = false,
        val dogEar: Boolean = false,
        /** Where it's from (the book's title and author) shown on the picture. */
        val source: Boolean = true,
        /** Several marks over chosen words (empty: [mark] in [markColor] over the whole passage). Not kept between pictures. */
        val marks: List<MarkSpan> = emptyList(),
        /** Kept for older saved settings; the cover is no longer laid on the desk beside the open book. */
        val coverOnDesk: Boolean = false,
        // ---- my book: its thickness from its page count, open where the passage is; its boards ----
        val myBook: Boolean = true,
        val cloth: Cloth = Cloth.FROM_BOOK,
        /** How far the boards stand out round the pages (0: none showing). */
        val coverRound: Float = 1f,
        // ---- wear on the pages: brown age spots, page flags ----
        val foxing: Boolean = false,
        val tabs: Boolean = false,
    ) {
        /** The camera's tilt in degrees: the free one when set, else the angle's own. */
        val tiltDeg: Float get() = if (tilt >= 0f) tilt else angle.tilt
        fun toJson(): JSONObject = JSONObject()
            .put("format", format.name).put("book", book.name).put("side", side.name).put("light", light.name)
            .put("strength", strength.toDouble()).put("softness", softness.toDouble()).put("warmth", warmth.toDouble())
            .put("lightAngle", lightAngle.toDouble()).put("lightPos", lightPos.toDouble()).put("dayTime", dayTime.toDouble())
            .put("angle", angle.name).put("zoom", zoom.toDouble()).put("rotate", rotate.toDouble()).put("focus", focus.toDouble())
            .put("paper", paper.name).put("grain", grain.toDouble()).put("show", show.toDouble()).put("mode", mode.name)
            .put("face", face.name).put("size", size.toDouble()).put("spacing", spacing.toDouble()).put("ink", ink.name)
            .put("italic", italic).put("mark", mark.name).put("markColor", markColor.name).put("desk", desk.name)
            .put("photoBlur", photoBlur.toDouble()).put("filmGrain", filmGrain.toDouble()).put("tint", tint.name).put("air", air.name)
            .put("noteStyle", noteStyle.name).put("noteLink", noteLink).put("notePlace", notePlace.name)
            .put("beamWidth", beamWidth.toDouble()).put("haze", haze.toDouble()).put("shadowLength", shadowLength.toDouble())
            .put("shadowSoft", shadowSoft.toDouble()).put("shadowDark", shadowDark.toDouble()).put("vignette", vignette.toDouble())
            .put("tilt", tilt.toDouble()).put("exposure", exposure.toDouble()).put("closeBook", closeBook.toDouble())
            .put("spineCurve", spineCurve.toDouble()).put("leftCurl", leftCurl.toDouble()).put("rightCurl", rightCurl.toDouble())
            .put("cardDark", cardDark).put("finish", finish.name).put("coffeeRing", coffeeRing).put("head", head.name)
            .put("headSpace", headSpace.toDouble()).put("margins", margins.toDouble()).put("noteSize", noteSize.toDouble())
            .put("noteAngle", noteAngle.toDouble()).put("room", room.name).put("roomView", roomView.toDouble()).put("roomBlur", roomBlur.toDouble())
            .put("ribbon", ribbon).put("leaf", leaf).put("dogEar", dogEar).put("source", source).put("coverOnDesk", coverOnDesk)
            .put("myBook", myBook).put("cloth", cloth.name).put("coverRound", coverRound.toDouble()).put("foxing", foxing).put("tabs", tabs)

        companion object {
            private inline fun <reified E : Enum<E>> JSONObject.e(k: String, d: E): E =
                optString(k).takeIf { it.isNotEmpty() }?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: d
            private fun JSONObject.f(k: String, d: Float): Float = if (has(k)) optDouble(k, d.toDouble()).toFloat() else d

            fun fromJson(o: JSONObject?): Options {
                val d = Options()
                if (o == null) return d
                return Options(
                    format = o.e("format", d.format), book = o.e("book", d.book), side = o.e("side", d.side), light = o.e("light", d.light),
                    strength = o.f("strength", d.strength), softness = o.f("softness", d.softness), warmth = o.f("warmth", d.warmth),
                    lightAngle = o.f("lightAngle", d.lightAngle), lightPos = o.f("lightPos", d.lightPos), dayTime = o.f("dayTime", d.dayTime),
                    angle = o.e("angle", d.angle), zoom = o.f("zoom", d.zoom), rotate = o.f("rotate", d.rotate), focus = o.f("focus", d.focus),
                    paper = o.e("paper", d.paper), grain = o.f("grain", d.grain), show = o.f("show", d.show), mode = o.e("mode", d.mode),
                    face = o.e("face", d.face), size = o.f("size", d.size), spacing = o.f("spacing", d.spacing), ink = o.e("ink", d.ink),
                    italic = o.optBoolean("italic", d.italic), mark = o.e("mark", d.mark), markColor = o.e("markColor", d.markColor),
                    desk = o.e("desk", d.desk), photoBlur = o.f("photoBlur", d.photoBlur),
                    filmGrain = o.f("filmGrain", d.filmGrain), tint = o.e("tint", d.tint), air = o.e("air", d.air),
                    noteStyle = o.e("noteStyle", d.noteStyle), noteLink = o.optBoolean("noteLink", d.noteLink), notePlace = o.e("notePlace", d.notePlace),
                    beamWidth = o.f("beamWidth", d.beamWidth), haze = o.f("haze", d.haze), shadowLength = o.f("shadowLength", d.shadowLength),
                    shadowSoft = o.f("shadowSoft", d.shadowSoft), shadowDark = o.f("shadowDark", d.shadowDark), vignette = o.f("vignette", d.vignette),
                    tilt = o.f("tilt", d.tilt), exposure = o.f("exposure", d.exposure), closeBook = o.f("closeBook", d.closeBook),
                    spineCurve = o.f("spineCurve", d.spineCurve), leftCurl = o.f("leftCurl", d.leftCurl), rightCurl = o.f("rightCurl", d.rightCurl),
                    cardDark = o.optBoolean("cardDark", d.cardDark), finish = o.e("finish", d.finish), coffeeRing = o.optBoolean("coffeeRing", d.coffeeRing),
                    head = o.e("head", d.head), headSpace = o.f("headSpace", d.headSpace), margins = o.f("margins", d.margins),
                    noteSize = o.f("noteSize", d.noteSize), noteAngle = o.f("noteAngle", d.noteAngle), room = o.e("room", d.room),
                    roomView = o.f("roomView", d.roomView), roomBlur = o.f("roomBlur", d.roomBlur),
                    ribbon = o.optBoolean("ribbon", d.ribbon), leaf = o.optBoolean("leaf", d.leaf), dogEar = o.optBoolean("dogEar", d.dogEar),
                    source = o.optBoolean("source", d.source), coverOnDesk = o.optBoolean("coverOnDesk", d.coverOnDesk),
                    myBook = o.optBoolean("myBook", d.myBook), cloth = o.e("cloth", d.cloth), coverRound = o.f("coverRound", d.coverRound),
                    foxing = o.optBoolean("foxing", d.foxing), tabs = o.optBoolean("tabs", d.tabs),
                ).let { r ->
                    // Out-of-range numbers (an older or damaged save) back inside what the controls allow.
                    r.copy(
                        strength = r.strength.coerceIn(0f, 1f), softness = r.softness.coerceIn(0f, 1f), warmth = r.warmth.coerceIn(0f, 1f),
                        lightAngle = r.lightAngle.coerceIn(-90f, 90f), lightPos = r.lightPos.coerceIn(-1f, 1f), dayTime = r.dayTime.coerceIn(0f, 1f),
                        zoom = r.zoom.coerceIn(0.5f, ZOOM_MAX), rotate = r.rotate.coerceIn(-ROTATE_MAX, ROTATE_MAX), focus = r.focus.coerceIn(0f, 1f),
                        grain = r.grain.coerceIn(0f, 1f), show = r.show.coerceIn(0f, 1f), size = r.size.coerceIn(0.75f, 1.4f),
                        spacing = r.spacing.coerceIn(1.2f, 1.8f), photoBlur = r.photoBlur.coerceIn(0f, 1f), filmGrain = r.filmGrain.coerceIn(0f, 1f),
                        beamWidth = r.beamWidth.coerceIn(0f, 1f), haze = r.haze.coerceIn(0f, 1f), shadowLength = r.shadowLength.coerceIn(0f, 1f),
                        shadowSoft = r.shadowSoft.coerceIn(0f, 1f), shadowDark = r.shadowDark.coerceIn(0f, 1f), vignette = r.vignette.coerceIn(0f, 1f),
                        tilt = if (r.tilt < 0f) -1f else r.tilt.coerceIn(0f, TILT_MAX), exposure = r.exposure.coerceIn(-1f, 1f), closeBook = r.closeBook.coerceIn(0f, 1f),
                        spineCurve = r.spineCurve.coerceIn(0f, 1.5f), leftCurl = r.leftCurl.coerceIn(-1f, 1f), rightCurl = r.rightCurl.coerceIn(-1f, 1f),
                        headSpace = r.headSpace.coerceIn(0f, 1f), margins = r.margins.coerceIn(0f, 1f), noteSize = r.noteSize.coerceIn(0.6f, 1.6f),
                        noteAngle = r.noteAngle.coerceIn(-15f, 15f), roomView = r.roomView.coerceIn(0f, 1f), roomBlur = r.roomBlur.coerceIn(0f, 1f),
                        coverRound = r.coverRound.coerceIn(0f, 1f),
                    )
                }
            }
        }
    }

    data class Content(
        val text: String,
        val author: String?,
        val title: String,
        /** For the running head on the passage's page. */
        val chapter: String?,
        /** The passage's page number, when known. */
        val page: Int?,
        /** Your other highlights from the same book, in book order: the page's text when its own isn't known. */
        val others: List<String> = emptyList(),
        /** Your note, pencilled in the margin when given. */
        val note: String? = null,
        /** The book's cover colour, for the boards around an open book. */
        val coverColor: Int? = null,
        /** The real text of the page before and after the passage, read off a photo of it. */
        val before: String? = null,
        val after: String? = null,
        /** The book's corners of speculative fiction (ORBIT, CITADEL, SPIRE, VOID, CHRONOS), for suggested moods. */
        val sectors: Set<String> = emptySet(),
        /** A note on its own, with no passage (a note on a bookmark): [text] is the note, written on a notes page. */
        val standalone: Boolean = false,
        /** The book's length, for how thick it is, and how far through it the passage is (0..1), for where it lies open. */
        val pageCount: Int? = null,
        val at: Float? = null,
    ) {
        val hasPage: Boolean get() = !before.isNullOrBlank() || !after.isNullOrBlank()
    }

    /**
     * A stroke drawn by hand on the page, in the page picture's own pixels (so it bends with the
     * page). [book] is the kind of page it was drawn on; it isn't drawn on another kind.
     */
    data class Stroke(val tool: Mark, val color: Int, val points: List<Float>, val book: Book? = null)

    /** A drawn photo, and where a point of it falls on its page (for drawing on it by hand). */
    class Shot(val bitmap: Bitmap, val pageAt: (Float, Float) -> FloatArray?)

    // ---- moods: a whole scene in one tap ----

    /** A whole scene in one tap; [sectors] are the kinds of book it suits; [everyday] ones aren't genre scenes. */
    data class Mood(val name: String, val from: Int, val to: Int, val sectors: Set<String> = emptySet(), val everyday: Boolean = false, val apply: (Options) -> Options)

    private fun Options.scene(light: Light, desk: Desk, paper: Paper, air: Air = Air.NONE, tint: Tint = Tint.AUTO, strength: Float = 0.75f, softness: Float = 0.55f, warmth: Float = 0.7f, angle: Float = lightAngle, pos: Float = lightPos) =
        copy(light = light, desk = desk, paper = paper, air = air, tint = tint, strength = strength, softness = softness, warmth = warmth, lightAngle = angle, lightPos = pos,
            book = if (book == Book.DATAPAD) Book.OPEN else book, ink = if (ink == Ink.SILVER) Ink.BLACK else ink,
            // A look sets its own room, haze and exposure; anything it doesn't name goes back to plain.
            room = if (room == Room.PHOTO) room else Room.NONE, haze = 0f, exposure = 0f, vignette = 0.6f, coffeeRing = false, tilt = -1f,
            // A look is a photo taken close: the page large in the frame, its words readable.
            zoom = LOOK_ZOOM, panX = 0f, panY = 0f,
            // The time-of-day dial follows the look's light (a lamp or candle is night; a low warm sun, evening).
            dayTime = dayFor(light, warmth))

    private fun dayFor(light: Light, warmth: Float): Float = when (light) {
        Light.LAMP, Light.CANDLE, Light.MOON, Light.NEON, Light.HOLO, Light.FLASH -> 0.97f
        Light.SUNBEAM -> if (warmth > 0.8f) 0.82f else 0.45f
        else -> if (warmth > 0.8f) 0.75f else if (warmth < 0.3f) 0.5f else 0.3f
    }

    val MOODS = listOf(
        // Fantasy
        Mood("Wizard's study", 0xFFFFB347.toInt(), 0xFF3B2416.toInt(), setOf("CITADEL", "SPIRE")) { it.scene(Light.CANDLE, Desk.LEATHER, Paper.PARCHMENT, Air.MAGIC, strength = 0.85f, warmth = 0.9f, pos = -0.3f).copy(markColor = MarkColor.GOLD) },
        Mood("Dragon's hoard", 0xFFFFC94A.toInt(), 0xFF5A1A0A.toInt(), setOf("CITADEL")) { it.scene(Light.CANDLE, Desk.STONE, Paper.AGED, Air.EMBERS, Tint.AMBER, strength = 0.9f, warmth = 1f, pos = 0.4f).copy(markColor = MarkColor.GOLD) },
        Mood("Elven glade", 0xFFC8F0B4.toInt(), 0xFF2E4A2A.toInt(), setOf("CITADEL")) { it.scene(Light.LEAVES, Desk.OAK, Paper.IVORY, Air.DUST, Tint.EMERALD, strength = 0.7f, softness = 0.6f, warmth = 0.4f, angle = -20f).copy(markColor = MarkColor.GREEN) },
        Mood("Grimdark keep", 0xFF8A9099.toInt(), 0xFF1A1A1E.toInt(), setOf("CITADEL", "VOID")) { it.scene(Light.MOON, Desk.STONE, Paper.AGED, Air.EMBERS, strength = 0.9f, softness = 0.7f, warmth = 0.1f, angle = 12f).copy(markColor = MarkColor.RED, focus = 0.6f) },
        Mood("Frozen north", 0xFFE8F4FF.toInt(), 0xFF5A7088.toInt(), setOf("CITADEL", "VOID")) { it.scene(Light.WINDOW, Desk.STONE, Paper.WHITE, Air.SNOW, Tint.ICE, strength = 0.65f, softness = 0.7f, warmth = 0.1f, angle = 6f).copy(markColor = MarkColor.BLUE) },
        // Progression and LitRPG
        Mood("Dungeon crawl", 0xFFFF8A3C.toInt(), 0xFF141414.toInt(), setOf("SPIRE")) { it.scene(Light.CANDLE, Desk.STONE, Paper.CREAM, Air.EMBERS, strength = 0.95f, softness = 0.5f, warmth = 0.95f, pos = 0.6f).copy(markColor = MarkColor.ORANGE) },
        Mood("System window", 0xFF5CF2FF.toInt(), 0xFF0A1830.toInt(), setOf("SPIRE")) { it.scene(Light.HOLO, Desk.METAL, Paper.DARK, Air.MAGIC, Tint.CYAN, strength = 0.8f).copy(book = Book.DATAPAD, face = Face.SYSTEM, ink = Ink.SILVER, markColor = MarkColor.CYAN, mark = Mark.HIGHLIGHTER) },
        // Science fiction
        Mood("Starship bridge", 0xFF7FD4FF.toInt(), 0xFF101A28.toInt(), setOf("ORBIT", "CHRONOS")) { it.scene(Light.HOLO, Desk.METAL, Paper.DARK, Air.STARS, Tint.ICE, strength = 0.75f).copy(book = Book.DATAPAD, face = Face.FUTURE, ink = Ink.SILVER, markColor = MarkColor.CYAN) },
        Mood("Neon city", 0xFFFF4FD8.toInt(), 0xFF2A0A40.toInt(), setOf("ORBIT", "CHRONOS")) { it.scene(Light.NEON, Desk.METAL, Paper.WHITE, Air.RAIN, strength = 0.85f, softness = 0.6f).copy(markColor = MarkColor.PINK, focus = 0.6f) },
        Mood("Deep space", 0xFF3A2A6E.toInt(), 0xFF05060C.toInt(), setOf("ORBIT")) { it.scene(Light.MOON, Desk.SPACE, Paper.WHITE, Air.STARS, Tint.VIOLET, strength = 0.6f, softness = 0.8f, warmth = 0.2f).copy(markColor = MarkColor.PURPLE) },
        Mood("Desert planet", 0xFFFFB066.toInt(), 0xFF8A4A1E.toInt(), setOf("ORBIT", "CHRONOS")) { it.scene(Light.SUNBEAM, Desk.SAND, Paper.AGED, Air.DUST, strength = 0.95f, softness = 0.35f, warmth = 1f, angle = -55f).copy(markColor = MarkColor.ORANGE) },
        // Horror and the weird
        Mood("Eldritch", 0xFF7DFFB0.toInt(), 0xFF0C1A12.toInt(), setOf("VOID")) { it.scene(Light.WINDOW, Desk.DARK, Paper.AGED, Air.DUST, Tint.EMERALD, strength = 0.85f, softness = 0.8f, warmth = 0.2f, angle = 20f).copy(markColor = MarkColor.GREEN, focus = 0.7f) },
        Mood("Wasteland", 0xFFD9A45A.toInt(), 0xFF3A2E22.toInt(), setOf("CHRONOS")) { it.scene(Light.SUNBEAM, Desk.SAND, Paper.RECYCLED, Air.DUST, Tint.AMBER, strength = 0.8f, softness = 0.6f, warmth = 0.8f, angle = 35f).copy(markColor = MarkColor.RED) },
        // Everyday
        Mood("Morning blinds", 0xFFF6E7C1.toInt(), 0xFFB88D60.toInt(), everyday = true) { it.scene(Light.BLINDS, Desk.OAK, Paper.CREAM, strength = 0.7f, softness = 0.45f, warmth = 0.45f, angle = -30f, pos = 0.1f).copy(dayTime = 0.25f) },
        Mood("Golden hour", 0xFFFFC46B.toInt(), 0xFF94612D.toInt(), everyday = true) { it.scene(Light.SUNBEAM, Desk.HONEY, Paper.IVORY, strength = 0.85f, softness = 0.5f, warmth = 0.95f, angle = -45f, pos = 0f).copy(dayTime = 0.82f) },
        Mood("Reading lamp", 0xFFFFB347.toInt(), 0xFF1C140F.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.DARK, Paper.CREAM, strength = 0.85f, softness = 0.6f, warmth = 0.9f, pos = -0.4f).copy(dayTime = 0.97f) },
        Mood("Rainy window", 0xFFBFCAD3.toInt(), 0xFF3D2618.toInt(), everyday = true) { it.scene(Light.WINDOW, Desk.WALNUT, Paper.IVORY, Air.RAIN, strength = 0.55f, softness = 0.85f, warmth = 0.15f, angle = 8f) },
        Mood("Lazy Sunday", 0xFFF4F1EA.toInt(), 0xFFCFC8BC.toInt(), everyday = true) { it.scene(Light.WINDOW, Desk.BEDSHEET, Paper.WHITE, strength = 0.5f, softness = 0.7f, warmth = 0.5f, angle = -15f).copy(angle = Angle.OVERHEAD) },
        Mood("Clean", 0xFFF6F3EA.toInt(), 0xFF2B2622.toInt(), everyday = true) { it.scene(Light.NONE, Desk.PLAIN, Paper.WHITE).copy(focus = 0.15f, grain = 0.3f) },
        // Rooms: the desk with some of the room behind it.
        Mood("Reading nook", 0xFFE8C894.toInt(), 0xFF3A2A1E.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.WALNUT, Paper.CREAM, strength = 0.8f, warmth = 0.85f, pos = -0.3f).copy(room = Room.BOOKSHELF, roomView = 0.3f, angle = Angle.SLIGHT) },
        Mood("Window seat", 0xFFDCE6EE.toInt(), 0xFFB8A890.toInt(), everyday = true) { it.scene(Light.DAYLIGHT, Desk.LINEN, Paper.IVORY, strength = 0.7f, softness = 0.8f, warmth = 0.35f, angle = -40f).copy(room = Room.WINDOW, roomView = 0.32f, angle = Angle.SLIGHT) },
        Mood("Bedside, late", 0xFFFFC98A.toInt(), 0xFF2A2420.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.BEDSHEET, Paper.CREAM, strength = 0.9f, warmth = 0.95f, pos = 0.4f).copy(room = Room.BEDROOM, roomView = 0.28f, exposure = -0.25f, vignette = 0.8f) },
        Mood("Café corner", 0xFFE0A86A.toInt(), 0xFF2E2018.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.DARK, Paper.IVORY, strength = 0.75f, warmth = 0.85f, pos = 0.2f).copy(room = Room.CAFE, roomView = 0.34f, roomBlur = 0.8f, angle = Angle.SLIGHT, coffeeRing = true) },
        Mood("Green room", 0xFFB9D3A8.toInt(), 0xFF4E7A44.toInt(), everyday = true) { it.scene(Light.LEAVES, Desk.CONCRETE, Paper.WHITE, strength = 0.7f, softness = 0.6f, warmth = 0.5f, angle = 20f).copy(room = Room.PLANTS, roomView = 0.3f, angle = Angle.SLIGHT) },
        Mood("City at night", 0xFF7AC8FF.toInt(), 0xFF0C1024.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.SLATE, Paper.CREAM, strength = 0.85f, warmth = 0.7f, pos = -0.5f).copy(room = Room.NIGHT_CITY, roomView = 0.36f, roomBlur = 0.7f, angle = Angle.SLIGHT, exposure = -0.2f) },
        Mood("Quiet wall", 0xFFD9CDBB.toInt(), 0xFFB88D60.toInt(), everyday = true) { it.scene(Light.DAYLIGHT, Desk.OAK, Paper.WHITE, strength = 0.55f, softness = 0.9f, warmth = 0.5f, angle = 30f).copy(room = Room.WALL, roomView = 0.3f, angle = Angle.SLIGHT) },
        Mood("Library desk", 0xFFC6914F.toInt(), 0xFF24180F.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.LEATHER, Paper.AGED, strength = 0.85f, warmth = 0.9f, pos = -0.2f).copy(room = Room.BOOKSHELF, roomView = 0.26f, roomBlur = 0.75f, angle = Angle.SLIGHT) },
        Mood("Sunday flat lay", 0xFFF1EEE9.toInt(), 0xFFE6DDCE.toInt(), everyday = true) { it.scene(Light.DAYLIGHT, Desk.BOUCLE, Paper.WHITE, strength = 0.6f, softness = 0.85f, warmth = 0.45f, angle = -50f).copy(angle = Angle.OVERHEAD, room = Room.NONE) },
        Mood("Candlelit study", 0xFFFFB347.toInt(), 0xFF1B0D1E.toInt(), everyday = true) { it.scene(Light.CANDLE, Desk.VELVET, Paper.AGED, strength = 0.9f, warmth = 0.95f, pos = -0.3f).copy(vignette = 0.9f, exposure = -0.15f) },
        Mood("Garden bench", 0xFFCFE0B4.toInt(), 0xFF6E4931.toInt(), everyday = true) { it.scene(Light.LEAVES, Desk.WALNUT, Paper.IVORY, strength = 0.8f, softness = 0.5f, warmth = 0.6f, angle = -25f).copy(haze = 0.25f) },
        Mood("Espresso bar", 0xFFB08060.toInt(), 0xFF121010.toInt(), everyday = true) { it.scene(Light.SUNBEAM, Desk.MARBLE, Paper.CREAM, strength = 0.75f, softness = 0.4f, warmth = 0.75f, angle = 35f).copy(book = Book.PRINTED, coffeeRing = true, room = Room.CAFE, roomView = 0.25f, angle = Angle.SLIGHT) },
        Mood("Midnight pen", 0xFF2A2F35.toInt(), 0xFF070707.toInt(), everyday = true) { it.scene(Light.LAMP, Desk.BLACK, Paper.CREAM, strength = 0.95f, softness = 0.35f, warmth = 0.8f, pos = 0f).copy(vignette = 1f, book = Book.PRINTED, cardDark = true) },
        Mood("Gallery white", 0xFFFFFFFF.toInt(), 0xFFDCD6CC.toInt(), everyday = true) { it.scene(Light.DAYLIGHT, Desk.PLAIN, Paper.COLD_PRESS, strength = 0.4f, softness = 0.95f, warmth = 0.4f).copy(room = Room.LIGHT, roomView = 0.3f, vignette = 0.15f, book = Book.PRINTED, finish = Finish.TAPED) },
        Mood("Through the blinds", 0xFFF6E7C1.toInt(), 0xFF3B2B21.toInt(), everyday = true) { it.scene(Light.BLINDS, Desk.DARK, Paper.IVORY, strength = 0.9f, softness = 0.3f, warmth = 0.75f, angle = -35f).copy(haze = 0.35f, angle = Angle.SLIGHT) },
        Mood("Overhead, studied", 0xFFF2E8D3.toInt(), 0xFF8B6140.toInt(), everyday = true) { it.scene(Light.DAYLIGHT, Desk.OAK, Paper.CREAM, strength = 0.55f, softness = 0.8f, warmth = 0.55f, angle = -25f).copy(angle = Angle.OVERHEAD, focus = 0.2f, mark = Mark.HIGHLIGHTER) },
        Mood("Sunlit", 0xFFF6F1E4.toInt(), 0xFFCFC3AA.toInt(), everyday = true) { it.scene(Light.DAYLIGHT, Desk.LINEN, Paper.WHITE, strength = 0.75f, softness = 0.8f, warmth = 0.6f, angle = -40f).copy(zoom = 1.5f, focus = 0.3f) },
        Mood("Golden page", 0xFFFFD08A.toInt(), 0xFF94612D.toInt(), everyday = true) { it.scene(Light.SUNBEAM, Desk.HONEY, Paper.IVORY, strength = 0.85f, softness = 0.5f, warmth = 0.95f, angle = -45f).copy(mode = Mode.QUOTE, italic = true, zoom = 1.6f, focus = 0.3f) },
        Mood("Flash at night", 0xFFF4F7FF.toInt(), 0xFF1A1918.toInt(), everyday = true) { it.scene(Light.FLASH, Desk.BLACK, Paper.WHITE, strength = 0.9f, softness = 0.2f, warmth = 0.2f).copy(shadowLength = 0.2f, shadowSoft = 0.15f, shadowDark = 0.8f, angle = Angle.OVERHEAD, filmGrain = 0.35f) },
    )

    /** The book's kinds of speculative fiction (by its genres, tags and description), for suggesting moods. */
    fun sectorsFor(s: io.github.prithirajn.readync.data.Snapshot, book: io.github.prithirajn.readync.data.Book?): Set<String> =
        book?.let { b -> runCatching { io.github.prithirajn.readync.sync.SffChart.sectorsOfBook(b, s.facts[b.document], s.webNovels.containsKey(b.document)).map { it.id }.toSet() }.getOrNull() } ?: emptySet()

    /** Moods for this book first (by its kind of speculative fiction), then the other genre scenes, then everyday ones. */
    /**
     * The share sheet's ready-made looks: printed cards, book photos and whole scenes. Each takes the
     * last studio settings as its start, so your type and paper carry over; [dark] for the dark kind.
     */
    fun presets(): List<Preset> {
        fun printed(name: String, f: (Options) -> Options) = Preset(name, "Printed") { o, dark ->
            f(o.copy(book = Book.PRINTED, cardDark = dark, finish = Finish.PLAIN, coffeeRing = false, angle = Angle.OVERHEAD, tilt = -1f, zoom = 1.18f, rotate = 1.5f, panX = 0f, panY = 0f,
                room = Room.NONE, haze = 0f, exposure = 0f, ribbon = false, leaf = false, dogEar = false)).let { r ->
                // A card on a table reads edge to edge: little focus fall-off and a light vignette, whatever the studio was last left at.
                r.copy(focus = min(r.focus, 0.12f), vignette = min(r.vignette, 0.3f))
            }
        }
        fun book(name: String, f: (Options) -> Options) = Preset(name, "Book") { o, dark ->
            val b = o.copy(book = if (o.book == Book.OPEN || o.book == Book.PAGE) o.book else Book.OPEN, paper = if (dark) Paper.DARK else if (o.paper == Paper.DARK) Paper.CREAM else o.paper,
                ink = if (dark) Ink.SILVER else if (o.ink == Ink.SILVER) Ink.BLACK else o.ink, mode = o.mode, tilt = -1f, zoom = 1.55f, rotate = 1.5f, panX = 0f, panY = 0f,
                room = Room.NONE, haze = 0f, exposure = 0f, ribbon = false, leaf = false, dogEar = false, closeBook = 0f, leftCurl = 0f, rightCurl = 0f, spineCurve = 1f, focus = 0.35f)
            f(b).let { r -> if (dark) r.copy(paper = Paper.DARK, ink = Ink.SILVER, exposure = r.exposure - 0.15f) else r }
        }
        val printed = listOf(
            printed("Printed") { it.scene(Light.DAYLIGHT, Desk.PLAIN, Paper.WHITE, strength = 0.4f, softness = 0.9f).copy(book = Book.PRINTED) },
            printed("Marble") { it.scene(Light.WINDOW, Desk.MARBLE, Paper.WHITE, strength = 0.5f, softness = 0.85f, warmth = 0.4f).copy(book = Book.PRINTED) },
            printed("Folded") { it.scene(Light.SUNBEAM, Desk.LINEN, Paper.CREAM, strength = 0.6f, softness = 0.6f, angle = -30f).copy(book = Book.PRINTED, finish = Finish.FOLDED) },
            printed("Taped") { it.scene(Light.DAYLIGHT, Desk.CONCRETE, Paper.WHITE, strength = 0.5f, softness = 0.9f).copy(book = Book.PRINTED, finish = Finish.TAPED) },
            printed("Café") { it.scene(Light.LAMP, Desk.DARK, Paper.IVORY, strength = 0.7f, warmth = 0.85f, pos = 0.3f).copy(book = Book.PRINTED, coffeeRing = true) },
            printed("Lamplight") { it.scene(Light.LAMP, Desk.WALNUT, Paper.CREAM, strength = 0.9f, warmth = 0.95f, pos = -0.4f).copy(book = Book.PRINTED, vignette = 0.85f, exposure = -0.1f) },
        )
        val books = listOf(
            book("Sunlit") { it.scene(Light.DAYLIGHT, Desk.OAK, it.paper, strength = 0.75f, softness = 0.8f, warmth = 0.6f, angle = -40f) },
            book("Blinds") { it.scene(Light.BLINDS, Desk.HONEY, it.paper, strength = 0.8f, softness = 0.35f, warmth = 0.7f, angle = -30f) },
            book("Leaves") { it.scene(Light.LEAVES, Desk.LINEN, it.paper, strength = 0.75f, softness = 0.5f, warmth = 0.55f, angle = 20f) },
            book("Golden hour") { it.scene(Light.SUNBEAM, Desk.HONEY, it.paper, strength = 0.85f, softness = 0.5f, warmth = 0.95f, angle = -45f).copy(haze = 0.2f) },
            book("Glass") { it.scene(Light.WINDOW, Desk.SLATE, it.paper, Air.RAIN, strength = 0.55f, softness = 0.85f, warmth = 0.2f, angle = 10f) },
            book("Epigraph") { it.scene(Light.DAYLIGHT, Desk.PLAIN, it.paper, strength = 0.4f, softness = 0.95f).copy(book = Book.PAGE, mode = Mode.QUOTE, italic = true, head = Head.OFF) },
            book("Chapter") { it.scene(Light.WINDOW, Desk.WALNUT, it.paper, strength = 0.6f, softness = 0.7f).copy(head = Head.TOP, headSpace = 0.9f, mode = Mode.CONTEXT) },
            book("Gutter") { it.scene(Light.SUNBEAM, Desk.OAK, it.paper, strength = 0.7f, softness = 0.5f, angle = 15f).copy(zoom = 2.5f, panX = if (it.side == Side.RIGHT) -0.22f else 0.22f, spineCurve = 1.4f, angle = Angle.SLIGHT) },
            book("Pencil") { it.scene(Light.DAYLIGHT, Desk.LINEN, Paper.CREAM, strength = 0.5f, softness = 0.9f).copy(mark = Mark.PENCIL, marks = emptyList()) },
            book("Half shade") { it.scene(Light.SUNBEAM, Desk.DARK, it.paper, strength = 0.95f, softness = 0.25f, warmth = 0.7f, angle = 60f, pos = 0.45f).copy(beamWidth = 1f, shadowDark = 0.8f) },
            book("Dog-ear") { it.scene(Light.WINDOW, Desk.OAK, it.paper, strength = 0.6f, softness = 0.7f).copy(dogEar = true) },
            book("Ribbon") { it.scene(Light.LAMP, Desk.LEATHER, it.paper, strength = 0.8f, warmth = 0.85f, pos = -0.3f).copy(ribbon = true) },
            book("Leaf") { it.scene(Light.LEAVES, Desk.WALNUT, it.paper, strength = 0.65f, softness = 0.6f, warmth = 0.75f).copy(leaf = true) },
            book("Pocket") { it.scene(Light.DAYLIGHT, Desk.BEDSHEET, it.paper, strength = 0.5f, softness = 0.85f).copy(book = Book.PAGE, zoom = 1.15f, margins = 0.25f, size = (it.size * 0.9f).coerceAtLeast(0.75f)) },
            book("Aged") { it.scene(Light.CANDLE, Desk.LEATHER, Paper.AGED, strength = 0.8f, warmth = 0.9f).copy(grain = 0.8f, show = 0.5f, ink = Ink.SEPIA) },
            book("Highlighted") { it.scene(Light.DAYLIGHT, Desk.PLAIN, it.paper, strength = 0.45f, softness = 0.9f).copy(mark = Mark.HIGHLIGHTER, markColor = MarkColor.entries.first(), marks = emptyList()) },
            book("Close-up") { it.scene(Light.SUNBEAM, Desk.OAK, it.paper, strength = 0.7f, softness = 0.5f, angle = -25f).copy(zoom = 3f, focus = 0.6f, angle = Angle.SLIGHT) },
            book("Angled") { it.scene(Light.WINDOW, Desk.WALNUT, it.paper, strength = 0.65f, softness = 0.7f).copy(angle = Angle.LOW, rotate = -8f, focus = 0.45f) },
            book("Spread") { it.scene(Light.DAYLIGHT, Desk.LINEN, it.paper, strength = 0.5f, softness = 0.85f).copy(book = Book.OPEN, zoom = 1.05f, angle = Angle.OVERHEAD) },
            book("Poem") { it.scene(Light.WINDOW, Desk.BOUCLE, Paper.IVORY, strength = 0.5f, softness = 0.9f).copy(book = Book.PAGE, mode = Mode.QUOTE, italic = true, spacing = 1.7f) },
            book("Dusk") { it.scene(Light.SUNBEAM, Desk.DARK, it.paper, strength = 0.8f, softness = 0.6f, warmth = 1f, angle = -70f, pos = 0.3f).copy(exposure = -0.3f, vignette = 0.9f, tint = Tint.AMBER) },
        )
        val studio = MOODS.filter { it.everyday }.map { m -> Preset(m.name, "Studio") { o, dark -> m.apply(o).let { r -> if (dark) r.copy(exposure = r.exposure - 0.35f, vignette = 0.95f) else r } } } +
            printed.map { p -> Preset(p.name, "Studio") { o, dark -> p.apply(o, dark, o.source) } }
        return printed + books + studio
    }

    fun moodsFor(sectors: Set<String>): List<Mood> {
        val suited = MOODS.filter { m -> m.sectors.any { it in sectors } }
        return suited + MOODS.filter { it !in suited && !it.everyday } + MOODS.filter { it.everyday } + printedMoods
    }

    /** The printed cards as looks too (light stock), so the studio's Looks has every look the share sheet has. */
    private val printedMoods: List<Mood> by lazy {
        presets().filter { it.group == "Printed" }.map { p -> Mood(p.name, 0xFFF3EFE4.toInt(), 0xFF9A9286.toInt(), everyday = true) { o -> p.apply(o, false, o.source) } }
    }

    /** The light at a time of day: low and warm at dawn and dusk, high and neutral at noon, a lamp at night. */
    fun atTime(o: Options, t: Float): Options {
        val tt = t.coerceIn(0f, 1f)
        if (tt > 0.9f) return o.copy(dayTime = tt, light = Light.LAMP, warmth = 0.9f, strength = 0.8f)
        val sunUp = sin(PI.toFloat() * (tt / 0.9f))
        return o.copy(
            dayTime = tt,
            light = if (o.light == Light.LAMP) Light.BLINDS else o.light,
            lightAngle = -70f + 140f * (tt / 0.9f),
            warmth = (1f - 0.65f * sunUp).coerceIn(0f, 1f),
            strength = (0.5f + 0.4f * sunUp).coerceIn(0f, 1f),
            softness = (0.75f - 0.35f * sunUp).coerceIn(0f, 1f),
        )
    }

    /** A different scene each time: light, surface, paper, angle and mark. */
    fun surprise(o: Options, rnd: java.util.Random = java.util.Random()): Options {
        fun <T> pick(list: List<T>) = list[rnd.nextInt(list.size)]
        return o.copy(
            light = pick(Light.entries.filter { it != Light.NONE }),
            strength = 0.5f + rnd.nextFloat() * 0.4f, softness = 0.3f + rnd.nextFloat() * 0.6f, warmth = rnd.nextFloat(),
            lightAngle = -70f + rnd.nextFloat() * 140f, lightPos = rnd.nextFloat() * 1.2f - 0.6f,
            desk = pick(Desk.entries.filter { it != Desk.PHOTO }), paper = pick(Paper.entries.filter { it != Paper.DARK }),
            air = pick(Air.entries), tint = if (rnd.nextInt(3) == 0) pick(Tint.entries) else Tint.AUTO,
            angle = pick(Angle.entries), rotate = rnd.nextFloat() * 10f - 5f, focus = 0.2f + rnd.nextFloat() * 0.6f,
            markColor = pick(MarkColor.entries), panX = 0f, panY = 0f,
        ).let { it.copy(dayTime = dayFor(it.light, it.warmth)) }
    }

    /**
     * The page's other text when its own isn't known: your other highlights from the same book (as
     * edited), the nearest to this one first, then put back in book order.
     */
    fun othersFor(s: io.github.prithirajn.readync.data.Snapshot, clip: io.github.prithirajn.readync.source.Clipping): List<String> {
        val p = clip.percent
        return io.github.prithirajn.readync.sync.Highlights.forBook(s, clip.document)
            .map { it.clip }
            .filter { it.id != clip.id && it.text.trim().length > 20 }
            .sortedBy { o -> if (p != null && o.percent != null) abs(o.percent - p) else 2.0 }
            .take(12)
            .sortedBy { it.percent ?: 2.0 }
            .map { it.text.trim() }
    }

    // ---- remembering your choices ----

    private fun prefs(context: Context) = context.getSharedPreferences("bookshot", Context.MODE_PRIVATE)

    fun saved(context: Context): Options = runCatching {
        val p = prefs(context)
        val o = Options.fromJson(p.getString("options", null)?.let { JSONObject(it) })
        // Pictures saved before the camera came in close start close too (once).
        if (!p.getBoolean("framed2", false)) { val n = o.copy(zoom = max(o.zoom, DEFAULT_ZOOM), panX = 0f, panY = 0f, rotate = o.rotate.coerceIn(-4f, 4f)); p.edit().putBoolean("framed2", true).putString("options", n.toJson().toString()).apply(); n } else o
    }.getOrDefault(Options())

    fun save(context: Context, o: Options) {
        runCatching { prefs(context).edit().putString("options", o.toJson().toString()).apply() }
    }

    /** Whether shared pictures carry the small "Tracker Sync" mark (off unless you turn it on). */
    fun markOn(context: Context): Boolean = runCatching { prefs(context).getBoolean("mark", false) }.getOrDefault(false)

    fun setMark(context: Context, on: Boolean) {
        runCatching { prefs(context).edit().putBoolean("mark", on).apply() }
    }

    // ---- helpers ----

    const val FIT_OPEN = 0.62f
    /** The closest the camera goes (a close-up of a few lines). */
    const val ZOOM_MAX = 3.2f
    /** Where the camera starts: the open book filling the frame, its quote page in front. */
    const val DEFAULT_ZOOM = 1.3f
    const val LOOK_ZOOM = 1.5f
    /** How far the camera can tilt and turn. */
    const val TILT_MAX = 70f
    const val ROTATE_MAX = 180f
    const val FIT_PAGE = 0.74f
    const val FIT_CARD = 0.8f
    const val FIT_PRINTED = 0.7f
    const val FIT_PAD = 0.7f
    /** How far "Close the book" goes before the book is shown shut, cover up (when its cover is known). */
    const val CLOSED_AT = 0.96f
    private const val PW = 900
    private const val PH = 1300
    private const val CW = 1200
    private const val CH = 760
    private const val PRW = 1000
    private const val PRH = 1250

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    private fun alpha(c: Int, a: Int) = (a.coerceIn(0, 255) shl 24) or (c and 0xFFFFFF)
    private fun smooth(e0: Float, e1: Float, x: Float): Float { val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /**
     * A soft copy, blurred by about [radius] pixels: halved (each halving averages four pixels, so
     * nothing turns blocky) until the radius is small, box-blurred three times there (as smooth as a
     * Gaussian), then doubled back up to size.
     */
    private fun blurred(src: Bitmap, radius: Float): Bitmap {
        if (radius < 0.5f) return src.copy(Bitmap.Config.ARGB_8888, true)
        var cur = src
        var r = radius
        val sizes = ArrayList<Pair<Int, Int>>()
        while (r > 4f && cur.width > 16 && cur.height > 16) {
            sizes += cur.width to cur.height
            val next = Bitmap.createScaledBitmap(cur, max(1, cur.width / 2), max(1, cur.height / 2), true)
            if (cur !== src) cur.recycle()
            cur = next
            r /= 2f
        }
        val w = cur.width; val h = cur.height
        val px = IntArray(w * h)
        cur.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val box = max(1, (r * 0.75f).roundToInt())
        repeat(3) { boxH(px, tmp, w, h, box); boxV(tmp, px, w, h, box) }
        val blurredSmall = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        if (cur !== src) cur.recycle()
        var up = blurredSmall
        for (i in sizes.indices.reversed()) {
            val (tw, th) = sizes[i]
            val next = Bitmap.createScaledBitmap(up, tw, th, true)
            if (next !== up) up.recycle()
            up = next
        }
        return if (up.width == src.width && up.height == src.height) up else Bitmap.createScaledBitmap(up, src.width, src.height, true)
    }

    /** [src] at [scale] of its size, halved step by step (each step averages) then set exactly. */
    private fun shrink(src: Bitmap, scale: Float): Bitmap {
        val tw = max(2, (src.width * scale).roundToInt()); val th = max(2, (src.height * scale).roundToInt())
        var cur = src
        while (cur.width / 2 >= tw && cur.height / 2 >= th) {
            val next = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
            if (cur !== src) cur.recycle()
            cur = next
        }
        val out = Bitmap.createScaledBitmap(cur, tw, th, true)
        if (cur !== src && cur !== out) cur.recycle()
        return out
    }

    /** One pass of a sliding box average along each row, channel by channel. */
    private fun boxH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var a = 0; var rr = 0; var g = 0; var b = 0
            for (k in -r..r) { val p = src[row + k.coerceIn(0, w - 1)]; a += p ushr 24; rr += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF }
            for (x in 0 until w) {
                dst[row + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val pOut = src[row + (x - r).coerceIn(0, w - 1)]
                val pIn = src[row + (x + r + 1).coerceIn(0, w - 1)]
                a += (pIn ushr 24) - (pOut ushr 24); rr += (pIn shr 16 and 0xFF) - (pOut shr 16 and 0xFF)
                g += (pIn shr 8 and 0xFF) - (pOut shr 8 and 0xFF); b += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }

    /** The same down each column. */
    private fun boxV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var a = 0; var rr = 0; var g = 0; var b = 0
            for (k in -r..r) { val p = src[k.coerceIn(0, h - 1) * w + x]; a += p ushr 24; rr += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF }
            for (y in 0 until h) {
                dst[y * w + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val pOut = src[(y - r).coerceIn(0, h - 1) * w + x]
                val pIn = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                a += (pIn ushr 24) - (pOut ushr 24); rr += (pIn shr 16 and 0xFF) - (pOut shr 16 and 0xFF)
                g += (pIn shr 8 and 0xFF) - (pOut shr 8 and 0xFF); b += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }

    private val fontCache = java.util.concurrent.ConcurrentHashMap<Int, Typeface>()
    private fun font(context: Context?, res: Int, fallbackItalic: Boolean): Typeface =
        fontCache[res] ?: (context?.let { runCatching { ResourcesCompat.getFont(it, res) }.getOrNull() }
            ?: Typeface.create(Typeface.SERIF, if (fallbackItalic) Typeface.ITALIC else Typeface.NORMAL)).also { if (context != null) fontCache[res] = it }

    private class Faces(val roman: Typeface, val italic: Typeface, val hand: Typeface, val sans: Typeface)

    private fun faces(context: Context?, f: Face): Faces {
        val roman = font(context, f.res, false)
        val italic = f.italicRes?.let { font(context, it, true) } ?: Typeface.create(roman, Typeface.ITALIC)
        val hand = font(context, R.font.caveat, false)
        val sans = font(context, R.font.inter, false)
        return Faces(roman, italic, hand, sans)
    }

    private fun layout(text: CharSequence, paint: TextPaint, width: Int, spacing: Float, justify: Boolean = true): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, spacing)
            .setIncludePad(false)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
            .setJustificationMode(if (justify) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE)
            .build()

    private fun lineHeight(l: StaticLayout): Float = l.height.toFloat() / l.lineCount.coerceAtLeast(1)

    /** Draws [count] lines of [l] starting at line [from], with the first at height [y]. */
    private fun drawRange(cv: Canvas, l: StaticLayout, x: Float, y: Float, from: Int, count: Int) {
        if (count <= 0 || from >= l.lineCount) return
        val last = min(l.lineCount - 1, from + count - 1)
        val top = l.getLineTop(from).toFloat()
        cv.save()
        cv.translate(x, y - top)
        cv.clipRect(-24f, top - 2f, l.width + 24f, l.getLineBottom(last) + 2f)
        l.draw(cv)
        cv.restore()
    }

    private fun clean(s: String) = s.trim().replace(Regex("\\s+"), " ")

    /** Paper with its fibres and specks. */
    private fun paper(bmp: Bitmap, cv: Canvas, color: Int, grain: Float, rnd: java.util.Random) {
        cv.drawColor(color)
        if (grain <= 0f) return
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        // Fine tooth, plus a soft mottle (paper is never one even tone).
        val mw = max(2, w / 18); val mh = max(2, h / 18)
        val mottle = FloatArray(mw * mh) { rnd.nextFloat() - 0.5f }
        val amp = 46f * grain
        val mAmp = 26f * grain
        for (y in 0 until h) {
            val fy = y.toFloat() / h * (mh - 1); val y0 = fy.toInt(); val y1 = min(mh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = x.toFloat() / w * (mw - 1); val x0 = fx.toInt(); val x1 = min(mw - 1, x0 + 1); val tx = fx - x0
                val m = (mottle[y0 * mw + x0] * (1 - tx) + mottle[y0 * mw + x1] * tx) * (1 - ty) + (mottle[y1 * mw + x0] * (1 - tx) + mottle[y1 * mw + x1] * tx) * ty
                val i = y * w + x
                val p = px[i]
                val n = ((rnd.nextFloat() - 0.5f) * amp + m * mAmp).toInt()
                px[i] = argb(255, (p shr 16 and 0xFF) + n, (p shr 8 and 0xFF) + n, (p and 0xFF) + (n * 0.85f).toInt())
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        // Fibres: short, faint, slightly curved strands.
        val fibre = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f }
        repeat((520 * grain * w * h / (PW * PH)).toInt()) {
            fibre.color = if (rnd.nextBoolean()) argb(18 + rnd.nextInt(22), 120, 95, 60) else argb(30 + rnd.nextInt(30), 255, 255, 250)
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val a = rnd.nextFloat() * 6.28f; val len = 6f + rnd.nextFloat() * 18f
            cv.drawPath(Path().apply { moveTo(x, y); quadTo(x + cos(a) * len * 0.5f + rnd.nextFloat() * 4 - 2, y + sin(a) * len * 0.5f + rnd.nextFloat() * 4 - 2, x + cos(a) * len, y + sin(a) * len) }, fibre)
        }
        if (color == Paper.PARCHMENT.color) {
            // Parchment: old stains, and edges browned with handling.
            val stain = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat(7) {
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = (0.08f + rnd.nextFloat() * 0.2f) * w
                stain.shader = RadialGradient(x, y, r, intArrayOf(argb(28 + rnd.nextInt(26), 120, 80, 30), argb(10, 120, 80, 30), 0x00000000), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
                cv.drawCircle(x, y, r, stain)
            }
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * 0.75f, intArrayOf(0x00000000, 0x00000000, 0x705A3510), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
            })
        }
        val speck = Paint()
        repeat((420 * grain * w * h / (PW * PH)).toInt()) {
            speck.color = argb(12 + rnd.nextInt(20), 90, 70, 40)
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val s = 1 + rnd.nextFloat() * 2
            cv.drawRect(x, y, x + s, y + s, speck)
        }
    }

    /** The passage's words as the marks count them. */
    fun words(text: String): List<String> = clean(text).split(' ').filter { it.isNotEmpty() }

    /** Where each word of [passage] starts and ends in it. */
    private fun wordSpans(passage: String): List<IntArray> {
        val out = ArrayList<IntArray>()
        var i = 0
        while (i < passage.length) {
            while (i < passage.length && passage[i] == ' ') i++
            if (i >= passage.length) break
            val st = i
            while (i < passage.length && passage[i] != ' ') i++
            out += intArrayOf(st, i)
        }
        return out
    }

    /**
     * The marks over the passage set in [l] (at [ox], [oy]), the passage running from [a] to [b] in
     * the layout's text and reading [passage]. Only lines in [lines] are drawn (the rest are off the page).
     */
    private fun markText(cv: Canvas, o: Options, l: StaticLayout, ox: Float, oy: Float, a: Int, b: Int, passage: String, size: Float, mr: java.util.Random, lines: IntRange = 0 until l.lineCount) {
        val spans = o.marks.ifEmpty { listOf(MarkSpan(o.mark, o.markColor)) }
        val ws = wordSpans(passage)
        // Drawn into a layer of their own, then laid on the page as ink is: darkening what's under it on
        // paper (the type shows through), glowing on a dark screen. Two passes overlapping read deeper.
        val dark = o.paper == Paper.DARK || o.book == Book.DATAPAD
        // (Multiply as a blend, not Porter-Duff's: that one wipes the page wherever the layer is empty.
        // Before Android 10, darken: the type still shows through, much as it would.)
        val layer = cv.saveLayer(null, Paint().apply {
            if (android.os.Build.VERSION.SDK_INT >= 29) blendMode = if (dark) android.graphics.BlendMode.SCREEN else android.graphics.BlendMode.MULTIPLY
            else xfermode = PorterDuffXfermode(if (dark) PorterDuff.Mode.SCREEN else PorterDuff.Mode.DARKEN)
        })
        for (sp in spans) {
            if (sp.tool == Mark.NONE) continue
            val (sa, sb) = if (sp.whole || ws.isEmpty()) a to b else {
                val f = sp.from.coerceIn(0, ws.size - 1); val t = sp.to.coerceIn(f, ws.size - 1)
                (a + ws[f][0]).coerceAtMost(b) to (a + ws[t][1]).coerceAtMost(b)
            }
            if (sb <= sa) continue
            val mo = o.copy(mark = sp.tool, markColor = sp.color)
            val la = l.getLineForOffset(sa); val lb = l.getLineForOffset(max(sa, sb - 1))
            for (line in max(la, lines.first)..min(lb, lines.last)) {
                val x0 = ox + if (line == la) l.getPrimaryHorizontal(sa) else l.getLineLeft(line)
                val x1 = ox + if (line == lb && l.getLineForOffset(sb) == lb) l.getPrimaryHorizontal(sb) else l.getLineRight(line)
                markLine(cv, mo, x0, x1, oy + l.getLineBaseline(line), size, mr)
            }
        }
        cv.restoreToCount(layer)
    }

    /**
     * The mark (highlighter, pen or pencil) on one line of the passage, drawn as the real thing leaves it
     * (23 Dec), into the passage's mark layer:
     * - a highlighter: a chisel tip's slanted ends, the stroke drifting a little off the line, streaks
     *   along it where the felt laid ink unevenly, ink pooled where the tip paused at each end and along
     *   its edges, and now and then a dry patch near the end;
     * - a pen: the line thick and thin with the hand's pressure, a dot of ink where it landed, a taper off;
     * - a pencil: graphite catching on the paper's tooth, so grainy and broken, laid in two light passes.
     */
    private fun markLine(cv: Canvas, o: Options, x0: Float, x1: Float, base: Float, size: Float, mr: java.util.Random) {
        if (x1 - x0 < 10) return
        val darkPage = o.paper == Paper.DARK || o.book == Book.DATAPAD
        when (o.mark) {
            Mark.HIGHLIGHTER -> {
                val col = o.markColor.color
                val l = x0 - 5 + mr.nextFloat() * 5; val r = x1 + 3 + mr.nextFloat() * 8
                val t = base - size * 0.8f + mr.nextFloat() * 4; val b = base + size * 0.26f + mr.nextFloat() * 4
                val drift = mr.nextFloat() * 6 - 3f
                val slant = (b - t) * (0.18f + mr.nextFloat() * 0.14f)
                val shape = Path().apply {
                    moveTo(l + slant, t)
                    quadTo((l + r) / 2, t - 1.5f + drift * 0.6f, r + slant * 0.4f, t + drift)
                    lineTo(r - slant * 0.6f, b + drift)
                    quadTo((l + r) / 2, b + 1.5f + drift * 0.4f, l, b)
                    close()
                }
                val base0 = if (darkPage) 120 + mr.nextInt(20) else 178 + mr.nextInt(24)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; alpha = base0 }
                cv.drawPath(shape, p)
                cv.save()
                cv.clipPath(shape)
                // Streaks along the stroke: the felt lays ink in faint lanes.
                val lanes = 7 + mr.nextInt(4)
                val laneH = (b - t + 4) / lanes
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
                for (k in 0 until lanes) {
                    val y = t - 2 + laneH * (k + 0.5f)
                    sp.color = col; sp.alpha = mr.nextInt(if (darkPage) 30 else 56)
                    sp.strokeWidth = laneH * (0.5f + mr.nextFloat() * 0.6f)
                    val w1 = mr.nextFloat() * 2 - 1
                    cv.drawPath(Path().apply { moveTo(l - 4, y + drift * (k.toFloat() / lanes)); quadTo((l + r) / 2, y + w1 + drift * 0.5f, r + 6, y + drift) }, sp)
                }
                // Ink pooled where the tip paused: at the start, at the end, and a little along the edges.
                val ends = Paint(Paint.ANTI_ALIAS_FLAG)
                val pool = argb(if (darkPage) 60 else 115, col shr 16 and 0xFF, col shr 8 and 0xFF, col and 0xFF)
                val none = col and 0xFFFFFF
                val ew = 10f + mr.nextFloat() * 8f
                ends.shader = LinearGradient(l, 0f, l + ew + slant, 0f, pool, none, Shader.TileMode.CLAMP)
                cv.drawRect(l - 6, t - 6, l + ew + slant, b + 10, ends)
                ends.shader = LinearGradient(r + slant * 0.4f, 0f, r - ew, 0f, pool, none, Shader.TileMode.CLAMP)
                cv.drawRect(r - ew, t - 6, r + slant + 6, b + 10, ends)
                // Now and then the pen runs a little dry near the end.
                if (!darkPage && mr.nextFloat() < 0.3f && r - l > 160) {
                    val dx = r - (40f + mr.nextFloat() * 90f)
                    ends.shader = null
                    ends.color = 0xFFFFFFFF.toInt(); ends.alpha = 30 + mr.nextInt(30)
                    ends.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                    cv.drawRect(dx, t - 4, dx + 18f + mr.nextFloat() * 22f, b + 6, ends)
                    ends.xfermode = null
                }
                cv.restore()
                val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; color = col; alpha = if (darkPage) 40 else 60 }
                cv.drawPath(shape, edge)
            }
            Mark.PEN -> {
                val ink = penInk(o.markColor.color)
                val y = base + size * 0.2f + mr.nextFloat() * 1.5f
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = ink }
                // Pressure along the line: thick and thin, never ruler-even.
                val ph1 = mr.nextFloat() * 6.28f; val ph2 = mr.nextFloat() * 6.28f
                var px = x0
                var py = y
                val step = 6f
                while (px < x1) {
                    val nx = min(x1, px + step)
                    val f = (nx - x0) / (x1 - x0)
                    val ny = y + sin(nx / 41f + ph1) * 1.4f + sin(nx / 13f + ph2) * 0.5f + mr.nextFloat() * 0.5f
                    val taper = if (f > 0.9f) 1f - (f - 0.9f) * 5f else 1f
                    p.strokeWidth = (2.4f + sin(nx / 57f + ph2) * 0.6f + mr.nextFloat() * 0.3f) * taper.coerceAtLeast(0.4f)
                    cv.drawLine(px, py, nx, ny, p)
                    px = nx; py = ny
                }
                // Where the pen landed: a little more ink.
                cv.drawCircle(x0 + 1f, y + 0.5f, 2.1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
            }
            Mark.PENCIL -> {
                val y = base + size * 0.2f
                val g = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
                // Two light passes; graphite catches on the tooth, so short broken grains, not a line.
                repeat(2) { pass ->
                    val off = pass * (0.8f + mr.nextFloat() * 0.8f)
                    var px = x0 + mr.nextFloat() * 3
                    while (px < x1) {
                        val len = 2f + mr.nextFloat() * 5f
                        if (mr.nextFloat() > 0.12f) {
                            g.strokeWidth = 1.2f + mr.nextFloat() * 1.3f
                            g.color = argb(70 + mr.nextInt(90), 72, 72, 76)
                            val yy = y + off + sin(px / 37f) * 1.4f + mr.nextFloat() * 1.4f - 0.7f
                            cv.drawLine(px, yy, min(x1, px + len), yy + mr.nextFloat() * 0.6f - 0.3f, g)
                        }
                        px += len * (0.7f + mr.nextFloat() * 0.5f)
                    }
                }
            }
            Mark.NONE -> Unit
        }
    }

    private fun penInk(c: Int) = argb(235, ((c shr 16 and 0xFF) * 0.55f).toInt(), ((c shr 8 and 0xFF) * 0.55f).toInt(), ((c and 0xFF) * 0.7f).toInt())

    // ---- your note ----

    private fun mix(a: Int, b: Int, t: Float) = argb(
        255,
        ((a shr 16 and 0xFF) * (1 - t) + (b shr 16 and 0xFF) * t).toInt(),
        ((a shr 8 and 0xFF) * (1 - t) + (b shr 8 and 0xFF) * t).toInt(),
        ((a and 0xFF) * (1 - t) + (b and 0xFF) * t).toInt(),
    )

    private fun darkPage(o: Options) = o.paper == Paper.DARK || o.book == Book.DATAPAD

    /** The note's ink: graphite or the pen's colour, light enough to read on a dark page; blue-black on a sticky note. */
    private fun noteInk(o: Options): Int = when {
        o.noteStyle == NoteStyle.STICKY -> 0xE6283550.toInt()
        darkPage(o) -> if (o.noteStyle == NoteStyle.PEN) mix(o.markColor.color, 0xFFFFFFFF.toInt(), 0.3f) else 0xD9D3D6DE.toInt()
        o.noteStyle == NoteStyle.PEN -> penInk(o.markColor.color)
        // Graphite dark enough to read through the light, shadow and grain of the photo.
        else -> 0xEB34343E.toInt()
    }

    /** [text] laid out in at most [lines] lines, ending in … when it runs longer. */
    private fun clamped(text: String, paint: TextPaint, width: Int, spacing: Float, lines: Int): StaticLayout {
        val l = layout(text, paint, width.coerceAtLeast(40), spacing, justify = false)
        if (l.lineCount <= lines) return l
        val cut = text.substring(0, l.getLineEnd(lines - 1)).trimEnd().trimEnd(',', ';', ':', '.', '-', '—')
        val cutL = layout("$cut…", paint, width.coerceAtLeast(40), spacing, justify = false)
        // The … can push a word onto another line: take one more word off until it fits.
        return if (cutL.lineCount <= lines) cutL else clamped(cut.substringBeforeLast(' ', cut.dropLast(1)), paint, width, spacing, lines)
    }

    /** A sticky note: the layout of what's written on it, how many lines show, and its size. */
    private class Sticky(val l: StaticLayout, val lines: Int, val w: Float, val h: Float)

    private fun sticky(text: String, f: Faces, o: Options, w: Float, fontSize: Float, lines: Int): Sticky {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.hand; textSize = fontSize; color = noteInk(o.copy(noteStyle = NoteStyle.STICKY)) }
        val l = clamped(text, p, (w - 56f).toInt(), 1.02f, lines)
        return Sticky(l, l.lineCount, w, max(w * 0.78f, l.height + 86f))
    }

    /** The sticky note stuck at ([x], [y]), turned [angle]°: in a pale shade of the mark's colour, lifting a little at the bottom. */
    private fun drawSticky(cv: Canvas, st: Sticky, o: Options, x: Float, y: Float, angle: Float) {
        val col = mix(o.markColor.color, 0xFFFFFFFF.toInt(), 0.38f)
        cv.save()
        cv.rotate(angle, x + st.w / 2, y + st.h / 2)
        cv.drawRect(x + 8f, y + 16f, x + st.w + 6f, y + st.h + 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x40000000; maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL)
        })
        cv.drawRect(x, y, x + st.w, y + st.h, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, y, 0f, y + st.h, intArrayOf(col, col, mix(col, 0xFF000000.toInt(), 0.08f)), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        })
        // The glued strip along the top, a shade deeper.
        cv.drawRect(x, y, x + st.w, y + 34f, Paint().apply { color = 0x12000000 })
        drawRange(cv, st.l, x + 28f, y + 48f, 0, st.lines)
        cv.restore()
    }

    /**
     * A bracket in the outer margin beside the passage (from [pTop] to [pBot]), as you'd mark a
     * book, and an arrow from it to your note at ([toX], [toY]).
     */
    private fun noteLink(cv: Canvas, o: Options, outerRight: Boolean, left: Float, right: Float, pTop: Float, pBot: Float, toX: Float, toY: Float, seed: Long) {
        if (pBot - pTop < 8f) return
        val r = java.util.Random(seed + 7)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            strokeWidth = if (o.noteStyle == NoteStyle.PEN) 2.8f else 2.3f; color = noteInk(o)
        }
        val bx = if (outerRight) right + 30f else left - 30f
        val dir = if (outerRight) 1f else -1f
        val mid = (pTop + pBot) / 2
        fun j() = r.nextFloat() * 2.4f - 1.2f
        val bracket = Path().apply {
            moveTo(bx - 12f * dir, pTop - 2f)
            quadTo(bx, pTop - 2f, bx + j(), pTop + 14f)
            lineTo(bx + j(), mid - 8f); lineTo(bx + 8f * dir, mid); lineTo(bx + j(), mid + 8f)
            lineTo(bx + j(), pBot - 14f)
            quadTo(bx, pBot + 2f, bx - 12f * dir, pBot + 2f)
        }
        cv.drawPath(bracket, p)
        val pencil = o.noteStyle == NoteStyle.PENCIL
        if (pencil) { val a = p.alpha; p.alpha = 60; cv.save(); cv.translate(0.8f, 1.2f); cv.drawPath(bracket, p); cv.restore(); p.alpha = a }
        if (toY < pBot + 40f) return
        // The arrow: down from the bracket's foot, curving in to the note.
        val sx = bx; val sy = pBot + 16f
        val c1x = sx + 18f * dir; val c1y = sy + (toY - sy) * 0.55f
        val c2x = toX + 70f * dir; val c2y = toY - 6f
        cv.drawPath(Path().apply { moveTo(sx, sy); cubicTo(c1x, c1y, c2x, c2y, toX, toY) }, p)
        val a = kotlin.math.atan2((toY - c2y).toDouble(), (toX - c2x).toDouble())
        for (side in listOf(-1, 1)) {
            val b = a + PI + side * 0.5
            cv.drawLine(toX, toY, toX + (16 * cos(b)).toFloat(), toY + (16 * sin(b)).toFloat(), p)
        }
    }

    /** Strokes you drew, on the page picture. */
    private fun drawStrokes(cv: Canvas, strokes: List<Stroke>) {
        for (s in strokes) {
            if (s.points.size < 4) continue
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
            when (s.tool) {
                Mark.HIGHLIGHTER -> { p.color = s.color; p.alpha = 190; p.strokeWidth = 30f; p.strokeCap = Paint.Cap.SQUARE; p.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) }
                Mark.PEN -> { p.color = penInk(s.color); p.strokeWidth = 3.2f; p.strokeCap = Paint.Cap.ROUND }
                else -> { p.color = 0xB355524E.toInt(); p.strokeWidth = 2.6f; p.strokeCap = Paint.Cap.ROUND }
            }
            val path = Path()
            path.moveTo(s.points[0], s.points[1])
            var i = 2
            while (i + 3 < s.points.size) {
                val mx = (s.points[i] + s.points[i + 2]) / 2; val my = (s.points[i + 1] + s.points[i + 3]) / 2
                path.quadTo(s.points[i], s.points[i + 1], mx, my); i += 2
            }
            path.lineTo(s.points[s.points.size - 2], s.points[s.points.size - 1])
            cv.drawPath(path, p)
        }
    }

    // ---- the page itself ----

    private class PageOut(
        val bitmap: Bitmap,
        val quoteY: Float,
        /** The real page text that comes before what's on this page, and after it (for the facing page). */
        val preceding: String = "",
        val following: String = "",
    )

    /**
     * One page. On the passage's page ([isQuote]), the passage set per [Options.mode]; on the facing
     * page, [filler] (from its end when [fromEnd], as the page before the passage's would be).
     */
    private fun page(c: Content, o: Options, f: Faces, side: Side, isQuote: Boolean, filler: String, fromEnd: Boolean, seed: Long, flat: Boolean = false): PageOut {
        val bmp = Bitmap.createBitmap(PW, PH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val rnd = java.util.Random(seed)
        paper(bmp, cv, o.paper.color, o.grain, rnd)
        // Marks go on after the type is printed (23 Dec): a highlighter over ink, not ink over a highlighter.
        val later = ArrayList<() -> Unit>()

        // Side margins: 0.5 is a book's usual; less runs the text wider, more sets it narrower.
        val mk = 0.55f + 0.9f * o.margins
        val left = (if (side == Side.LEFT) 92f else 128f) * mk
        val right = PW - (if (side == Side.LEFT) 128f else 92f) * mk
        val tw = (right - left).toInt()
        val fs = 26f * o.face.scale * o.size
        val ink = o.ink.color
        val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = fs; color = ink }
        // Room above the text (more when the running head sits at the top), and at the foot.
        var top = 168f + (o.headSpace - 0.5f) * 90f - (if (o.head != Head.TOP) 40f else 0f)
        var bottom = PH - 140f - (if (o.head == Head.BOTTOM) 30f else 0f)
        val passage = clean(c.text)
        // Your note: in the margin under the passage (room kept for it), or on a sticky note.
        val noteText = if (isQuote && !c.standalone) c.note?.let(::clean)?.takeIf { it.isNotEmpty() } else null
        var noteL: StaticLayout? = null
        var noteY = 0f
        // Under the passage: the room it takes, opened up in the text right after the passage.
        var underH = 0f
        var sideNote: StaticLayout? = null
        var stuck: Sticky? = null
        if (noteText != null) {
            if (o.noteStyle == NoteStyle.STICKY) stuck = sticky(noteText, f, o, min(tw * 0.62f, 420f), fs * 1.3f, 7)
            else {
                val np = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.hand; textSize = fs * 1.35f * o.noteSize; color = noteInk(o) }
                if (o.notePlace == NotePlace.SIDE) {
                    // Sideways up the outer margin, as long as the page allows, two lines at most.
                    sideNote = clamped(noteText, np, (PH - 360).coerceAtMost(760), 1.0f, 2)
                } else {
                    val nl = clamped(noteText, np, tw - 30, 1.05f, 4)
                    noteL = nl
                    when (o.notePlace) {
                        NotePlace.TOP -> { noteY = top - 8f; top += nl.height + 30f }
                        NotePlace.UNDER -> { underH = nl.height + 30f }
                        else -> { noteY = PH - 100f - nl.height; bottom = min(bottom, noteY - 34f) }
                    }
                }
            }
        }
        // Where the passage ends up on the page (for the bracket beside it, and to keep a sticky note off it).
        var pTop = -1f
        var pBot = -1f
        val pageText = listOfNotNull(c.before?.let(::clean), passage, c.after?.let(::clean)).filter { it.isNotEmpty() }.joinToString(" ")
        val others = c.others.joinToString(" ") { clean(it) }

        // Show-through: the back of the leaf, mirrored, faint and a little soft.
        if (o.show > 0f) {
            val back = Bitmap.createBitmap(PW, PH, Bitmap.Config.ARGB_8888)
            val bc = Canvas(back)
            val src = (if (c.hasPage) pageText else others.ifBlank { passage }).let { s -> (s + " ").repeat(max(1, 2600 / (s.length + 1))) }
            val bl = layout(src, body, tw, o.spacing)
            drawRange(bc, bl, left, top, 0, ((bottom - top) / lineHeight(bl)).toInt())
            val soft = blurred(back, 2.6f)
            back.recycle()
            cv.save(); cv.scale(-1f, 1f, PW / 2f, 0f)
            cv.drawBitmap(soft, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (255 * 0.10f * o.show).toInt() })
            cv.restore()
            soft.recycle()
        }

        // Running head and folio.
        val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.italic; textSize = fs * 0.62f; color = alpha(ink, 184); textAlign = Paint.Align.CENTER }
        val headText = if (side == Side.LEFT) c.title else (c.chapter?.takeIf { it.isNotBlank() } ?: c.author ?: c.title)
        // The running head at the top or the foot (the folio then goes to the other end), or none.
        val headY = if (o.head == Head.BOTTOM) PH - 74f else 104f
        if (o.head != Head.OFF && o.source) cv.drawText(TextUtils.ellipsize(headText, head, tw.toFloat(), TextUtils.TruncateAt.END).toString(), (left + right) / 2, headY, head)
        c.page?.let { p ->
            val num = if (isQuote) p else if (side == Side.LEFT) p - 1 else p + 1
            if (num > 0) {
                val fp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = fs * 0.62f; color = alpha(ink, 184); textAlign = if (side == Side.LEFT) Paint.Align.LEFT else Paint.Align.RIGHT }
                cv.drawText(num.toString(), if (side == Side.LEFT) left + 10 else right - 10, if (o.head == Head.BOTTOM) 104f else PH - 74f, fp)
            }
        }

        var quoteY = 0.45f
        var preceding = ""
        var following = ""
        val mr = java.util.Random(seed + 99)
        if (isQuote && c.standalone) {
            // A note with no passage: on a notes page, as at the back of a book, written on its rules.
            val mid = (left + right) / 2
            val hp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.italic; textSize = fs * 1.15f; color = alpha(ink, 225); textAlign = Paint.Align.CENTER }
            cv.drawText("Notes", mid, top + 24f, hp)
            val ref = listOfNotNull(c.chapter?.takeIf { it.isNotBlank() }, c.page?.let { "p. $it" }).joinToString("  ·  ")
            if (ref.isNotEmpty()) {
                val rp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = fs * 0.66f; color = alpha(ink, 170); letterSpacing = 0.1f; textAlign = Paint.Align.CENTER }
                cv.drawText(TextUtils.ellipsize(ref, rp, tw.toFloat(), TextUtils.TruncateAt.END).toString(), mid, top + 66f, rp)
            }
            val ruleTop = top + 110f
            val np = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.hand; textSize = fs * 1.5f; color = noteInk(o) }
            val probe = layout("Ag", np, tw, 1.12f, justify = false)
            val pitch = lineHeight(probe)
            val fit = ((PH - 120f - ruleTop) / pitch).toInt().coerceAtLeast(1)
            val rule = Paint().apply { color = alpha(ink, if (darkPage(o)) 60 else 38); strokeWidth = 1.6f }
            val base0 = probe.getLineBaseline(0) + 7f
            for (i in 0 until fit) cv.drawLine(left, ruleTop + base0 + i * pitch, right, ruleTop + base0 + i * pitch, rule)
            if (o.noteStyle == NoteStyle.STICKY) {
                val st = sticky(passage, f, o, tw * 0.82f, fs * 1.45f, 10)
                val sy = ruleTop + ((PH - 120f - ruleTop) - st.h) * 0.4f
                drawSticky(cv, st, o, mid - st.w / 2, sy, -2f)
                quoteY = (sy + st.h / 2) / PH
            } else {
                val nl = clamped(passage, np, tw - 20, 1.12f, fit)
                drawRange(cv, nl, left + 10f, ruleTop, 0, fit)
                quoteY = (ruleTop + nl.height / 2f) / PH
            }
        } else if (!isQuote) {
            if (filler.isNotBlank()) {
                val l = layout(filler, body, tw, o.spacing)
                val fit = ((bottom - top) / lineHeight(l)).toInt()
                val from = if (fromEnd) max(0, l.lineCount - fit) else 0
                drawRange(cv, l, left, top, from, fit)
            }
        } else if (o.mode == Mode.CONTEXT && c.hasPage) {
            // The passage where it sits in the book's own text, marked, with the page full around it.
            // (Only the real page: your other highlights aren't run together and passed off as it.)
            val before = clean(c.before.orEmpty())
            val after = clean(c.after.orEmpty())
            val full = StringBuilder()
            if (before.isNotEmpty()) full.append(before).append(' ')
            val a = full.length
            full.append(passage)
            val b = full.length
            if (after.isNotEmpty()) full.append(' ').append(after)
            val text = full.toString()
            val l = layout(text, body, tw, o.spacing)
            val lh = lineHeight(l)
            val fit = ((bottom - top - underH) / lh).toInt().coerceAtLeast(1)
            val la = l.getLineForOffset(a)
            val lb = l.getLineForOffset(max(a, b - 1))
            val s0 = (la - (fit * 0.38f).toInt()).coerceIn(0, max(0, l.lineCount - fit))
            val count = min(fit, l.lineCount - s0)
            val y0 = top - l.getLineTop(s0)
            if (underH > 0f && lb in s0 until s0 + count) {
                // Up to the passage's last line, then your note, then the rest of the page below it.
                val upTo = lb - s0 + 1
                drawRange(cv, l, left, top, s0, upTo)
                noteY = y0 + l.getLineBottom(lb) + 10f
                if (count > upTo) drawRange(cv, l, left, y0 + l.getLineTop(lb + 1) + underH, lb + 1, count - upTo)
            } else {
                if (underH > 0f) noteY = bottom - underH + 20f
                drawRange(cv, l, left, top, s0, count)
            }
            later += { markText(cv, o, l, left, y0, a, b, passage, fs, mr, s0 until s0 + count) }
            if (la <= s0 + count - 1 && lb >= s0) {
                pTop = y0 + l.getLineTop(max(la, s0))
                pBot = y0 + l.getLineBottom(min(lb, s0 + count - 1))
            }
            quoteY = (y0 + (l.getLineTop(la) + l.getLineBottom(lb)) / 2f) / PH
            preceding = text.substring(0, l.getLineStart(s0)).trim()
            following = text.substring(l.getLineEnd(s0 + count - 1)).trim()
        } else {
            // No real page yet: in context or set apart, the page around the passage is your other
            // highlights from this book (as the studio says), run on after one another.
            val beforeText = if (c.hasPage) clean(c.before.orEmpty()) else if (o.mode != Mode.QUOTE) others else ""
            val afterText = if (c.hasPage) clean(c.after.orEmpty()) else ""
            val alone = o.mode == Mode.QUOTE || (beforeText.isBlank() && afterText.isBlank())
            val qfs = if (alone) fs * 1.28f else fs
            val qp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = if (o.italic) f.italic else f.roman; textSize = qfs; color = ink }
            val qw = if (alone) tw - 40 else tw - 70
            val qx = if (alone) left + 20 else left + 35
            val ql = layout("“$passage”", qp, qw, o.spacing)
            val by = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = fs * 0.78f; color = ink; letterSpacing = 0.12f; textAlign = Paint.Align.RIGHT }
            val qh = ql.height + qfs * 1.6f
            val qy: Float
            if (!alone) {
                val lineH = fs * o.spacing
                val avail = ((bottom - top - qh - lineH * 2) / lineH).toInt().coerceAtLeast(0)
                val nBefore = (avail * 0.4f).toInt()
                var usedBefore = 0
                if (beforeText.isNotBlank()) {
                    val bl = layout(beforeText, body, tw, o.spacing)
                    // The real page: the lines just before the passage; your other highlights: their start.
                    val from = if (c.hasPage) max(0, bl.lineCount - nBefore) else 0
                    usedBefore = min(nBefore, bl.lineCount - from)
                    drawRange(cv, bl, left, top, from, usedBefore)
                    preceding = if (c.hasPage && from > 0) beforeText.substring(0, bl.getLineStart(from)).trim() else ""
                    if (!c.hasPage && usedBefore < bl.lineCount) {
                        // The rest of your other highlights go after the passage.
                        val rest = beforeText.substring(if (usedBefore > 0) bl.getLineEnd(usedBefore - 1) else 0).trim()
                        qy = top + usedBefore * lineH + lineH * 0.6f
                        val ay = qy + ql.height + lineH * 1.7f
                        val rl = layout(rest, body, tw, o.spacing)
                        drawRange(cv, rl, left, ay, 0, ((bottom - ay) / lineHeight(rl)).toInt())
                    } else qy = top + usedBefore * lineH + lineH * 0.6f
                } else qy = top + lineH * 0.6f
                if (underH > 0f) noteY = qy + ql.height + lineH * 1.2f
                if (afterText.isNotBlank()) {
                    val ay = qy + ql.height + lineH * 1.7f + underH
                    val al = layout(afterText, body, tw, o.spacing)
                    val n = ((bottom - ay) / lineHeight(al)).toInt()
                    drawRange(cv, al, left, ay, 0, n)
                    following = if (n in 1 until al.lineCount) afterText.substring(al.getLineEnd(n - 1)).trim() else ""
                }
            } else {
                qy = top + (bottom - top - qh - underH) * 0.42f
                if (underH > 0f) noteY = qy + qh + 10f
                if (c.hasPage) { preceding = clean(c.before.orEmpty()); following = clean(c.after.orEmpty()) }
            }
            cv.save(); cv.translate(qx, qy); ql.draw(cv); cv.restore()
            c.author?.takeIf { it.isNotBlank() && o.source }?.let { a -> cv.drawText("— " + a.uppercase(), qx + qw, qy + ql.height + qfs * 0.75f, by) }
            quoteY = (qy + ql.height / 2f) / PH
            pTop = qy; pBot = qy + ql.height
            val mqx = qx; val mqy = qy
            later += { markText(cv, o, ql, mqx, mqy, 1, 1 + passage.length, passage, qfs, mr) }
        }

        // Your note: in the margin under the passage, with a bracket and arrow to it; or stuck on.
        noteL?.let { nl ->
            cv.save(); cv.rotate(o.noteAngle, left, noteY)
            drawRange(cv, nl, left + 14f, noteY, 0, nl.lineCount)
            cv.restore()
            // Right under the passage it needs no arrow; above or below the text, a bracket and arrow to it.
            if (o.notePlace != NotePlace.UNDER && o.noteLink && pBot > pTop && pTop >= 0f) {
                val outerRight = side == Side.RIGHT
                val firstMid = noteY + (nl.getLineTop(0) + nl.getLineBottom(0)) / 2f
                val toX = if (outerRight) min(right - 4f, left + 14f + nl.getLineRight(0) + 18f) else left + 2f
                noteLink(cv, o, outerRight, left, right, pTop, pBot, toX, firstMid, seed)
            }
        }
        // Sideways in the outer margin, beside the passage, reading upwards as you'd turn the book to write it.
        sideNote?.let { sn ->
            val outerRight = side == Side.RIGHT
            val mid = if (pBot > pTop && pTop >= 0f) (pTop + pBot) / 2f else PH * 0.45f
            val len = (0 until sn.lineCount).maxOf { sn.getLineRight(it) }
            val cy = (mid + len / 2f).coerceIn(140f + len, PH - 110f)
            val x = if (outerRight) right + 24f else left - 24f - sn.height
            cv.save()
            cv.translate(x, cy)
            cv.rotate(-90f)
            drawRange(cv, sn, 0f, 0f, 0, sn.lineCount)
            cv.restore()
            // A bracket beside the passage, on the margin's inner edge.
            if (o.noteLink && pBot > pTop && pTop >= 0f) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.3f; color = noteInk(o); strokeCap = Paint.Cap.ROUND }
                val bx = if (outerRight) right + 10f else left - 10f
                val d = if (outerRight) -8f else 8f
                cv.drawPath(android.graphics.Path().apply {
                    moveTo(bx + d, pTop - 2f); quadTo(bx, pTop - 2f, bx, pTop + 12f)
                    lineTo(bx, pBot - 12f); quadTo(bx, pBot + 2f, bx + d, pBot + 2f)
                }, p)
            }
        }
        stuck?.let { st ->
            val below = PH - 64f - st.h
            val sy = when {
                pBot < 0f || pBot + 30f <= below -> below
                pTop - st.h - 30f >= 120f -> 120f
                else -> below
            }
            drawSticky(cv, st, o, right - st.w + 24f, sy, if (sy < 300f) 2.5f else -3f)
        }

        // Printed, not typed: the ink spreads a little into the paper and lies unevenly on it.
        inkify(bmp, if (darkPage(o)) 0 else o.paper.color, seed + 31)
        later.forEach { it() }
        if (flat) return PageOut(bmp, quoteY, preceding, following)
        // The page curving down into the binding, and its outer edge.
        val gx0 = if (side == Side.LEFT) PW.toFloat() else 0f
        val gx1 = if (side == Side.LEFT) PW - 220f else 220f
        cv.drawRect(0f, 0f, PW.toFloat(), PH.toFloat(), Paint().apply {
            shader = LinearGradient(gx0, 0f, gx1, 0f, intArrayOf(0x8C28190A.toInt(), 0x3828190A, 0x0D28190A, 0x0028190A), floatArrayOf(0f, 0.12f, 0.45f, 1f), Shader.TileMode.CLAMP)
        })
        val ex0 = if (side == Side.LEFT) 0f else PW.toFloat()
        val ex1 = if (side == Side.LEFT) 60f else PW - 60f
        cv.drawRect(0f, 0f, PW.toFloat(), PH.toFloat(), Paint().apply { shader = LinearGradient(ex0, 0f, ex1, 0f, 0x1F3C2814, 0x003C2814, Shader.TileMode.CLAMP) })
        return PageOut(bmp, quoteY, preceding, following)
    }

    /**
     * A printed quote card: light or dark stock, a small header, a large opening quote mark, the
     * passage set big, a hairline and where it's from. Folded once (a crease across its middle),
     * taped down at its top corners, or with a coffee ring where a cup stood on it.
     */
    private fun printed(c: Content, o: Options, f: Faces, seed: Long): PageOut {
        val bmp = Bitmap.createBitmap(PRW, PRH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val rnd = java.util.Random(seed)
        val dark = o.cardDark
        val stock = if (dark) 0xFF24211E.toInt() else (if (o.paper == Paper.DARK) Paper.CREAM.color else o.paper.color)
        paper(bmp, cv, stock, o.grain * (if (dark) 0.5f else 0.8f), rnd)
        val ink = if (dark) 0xFFEDE6D8.toInt() else o.ink.color
        val accent = if (dark) 0xFFE0A45A.toInt() else 0xFFB0763A.toInt()
        val left = 96f + (o.margins - 0.5f) * 80f
        val tw = (PRW - left * 2).toInt()
        val maxH = PRH - 520f
        // The passage as large as the card allows (a short one big, a long one smaller), then your size on top.
        val fs = run {
            val probe = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = if (o.italic) f.italic else f.roman }
            var size = 78f
            while (size > 40f) {
                probe.textSize = size * o.face.scale
                if (layout(clean(c.text), probe, (PRW - (96f + (o.margins - 0.5f) * 80f) * 2).toInt(), o.spacing, justify = false).height <= maxH * 0.92f) break
                size -= 3f
            }
            size * o.face.scale * o.size
        }
        val hp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.sans; textSize = 24f; color = accent; letterSpacing = 0.22f; isFakeBoldText = true }
        val headY = 120f + (o.headSpace - 0.5f) * 60f
        if (o.head != Head.OFF) {
            val ht = if (c.standalone) "A NOTE" else "BOOK QUOTE"
            cv.drawText("✦  $ht", left, if (o.head == Head.BOTTOM) PRH - 70f else headY, hp)
        }
        val qp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = if (o.italic) f.italic else f.roman; textSize = fs; color = ink }
        val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = fs * 2.2f; color = accent }
        val text = clean(c.text)
        var ql = layout(text, qp, tw, o.spacing, justify = false)
        if (ql.height > maxH) ql = clamped(text, qp, tw, o.spacing, (maxH / lineHeight(ql)).toInt().coerceAtLeast(2))
        val qy = (PRH - ql.height) * 0.46f
        cv.drawText("“", left - 8f, qy + fs * 0.35f, mark)
        cv.save(); cv.translate(left, qy); ql.draw(cv); cv.restore()
        val mr = java.util.Random(seed + 99)
        if (!c.standalone) markText(cv, o.copy(paper = if (dark) Paper.DARK else o.paper), ql, left, qy, 0, text.length, text, fs, mr)
        // A hairline, then where it's from.
        val ruleY = PRH - 210f
        cv.drawLine(left, ruleY, PRW - left, ruleY, Paint().apply { color = alpha(ink, 60); strokeWidth = 2f })
        val src = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = 30f; color = alpha(ink, 190) }
        val from = "From “" + c.title + "”" + (c.author?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
        if (o.source) cv.drawText(TextUtils.ellipsize(from, src, tw.toFloat(), TextUtils.TruncateAt.END).toString(), left, ruleY + 56f, src)
        c.note?.takeIf { !c.standalone && it.isNotBlank() }?.let { n ->
            val np = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.hand; textSize = 40f * o.noteSize; color = if (dark) 0xDDE0A45A.toInt() else noteInk(o) }
            val nl = clamped("→ " + clean(n), np, tw - 40, 1f, 2)
            cv.save(); cv.rotate(o.noteAngle, left, ruleY - nl.height - 40f); drawRange(cv, nl, left + 20f, ruleY - nl.height - 40f, 0, nl.lineCount); cv.restore()
        }
        if (o.finish == Finish.FOLDED) {
            // A crease across the middle: a light ridge and a shaded fall either side.
            val y = PRH * 0.5f
            cv.drawRect(0f, y - 90f, PRW.toFloat(), y + 90f, Paint().apply {
                shader = LinearGradient(0f, y - 90f, 0f, y + 90f, intArrayOf(0x00000000, 0x14000000, 0x30FFFFFF, 0x24000000, 0x00000000), floatArrayOf(0f, 0.42f, 0.5f, 0.56f, 1f), Shader.TileMode.CLAMP)
            })
        }
        if (o.coffeeRing) coffee(cv, PRW * (0.68f + rnd.nextFloat() * 0.18f), PRH * (0.12f + rnd.nextFloat() * 0.12f), 150f + rnd.nextFloat() * 30f, rnd)
        if (o.finish == Finish.TAPED) {
            // Two strips of paper tape over the top corners, a little translucent.
            val tape = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(150, 232, 220, 190) }
            for ((x, ang) in listOf(70f to -38f, PRW - 70f to 38f)) {
                cv.save(); cv.rotate(ang, x, 40f); cv.drawRect(x - 120f, 10f, x + 120f, 70f, tape); cv.restore()
            }
        }
        return PageOut(bmp, (qy + ql.height / 2f) / PRH)
    }

    /**
     * Makes type on a page look printed rather than drawn: each letter's ink softened into its neighbours
     * (as ink spreads into paper), lighter and darker in patches (ink never lies quite evenly), a touch
     * warm, and never as black as the screen's black. Only pixels darker than the paper are touched,
     * so the paper's own grain stays as it is. [paperColor] 0 (a dark page) leaves it alone.
     */
    private fun inkify(bmp: Bitmap, paperColor: Int, seed: Long) {
        if (paperColor == 0) return
        val w = bmp.width; val h = bmp.height
        val src = IntArray(w * h); bmp.getPixels(src, 0, w, 0, 0, w, h)
        val out = src.copyOf()
        val pr = paperColor shr 16 and 0xFF; val pg = paperColor shr 8 and 0xFF; val pb = paperColor and 0xFF
        val pl = (pr * 3 + pg * 6 + pb) / 10f
        val rnd = java.util.Random(seed)
        // Ink patchiness: a coarse random field (3 px cells), smoothed by sampling between cells.
        val cs = 3; val nw = w / cs + 2; val nh = h / cs + 2
        val field = FloatArray(nw * nh) { rnd.nextFloat() }
        // The press's pressure across the page: a slow swell, so some words sit a shade heavier (23 Dec).
        val ps = 48; val pw2 = w / ps + 2; val ph2 = h / ps + 2
        val press = FloatArray(pw2 * ph2) { 0.9f + rnd.nextFloat() * 0.16f }
        fun pressAt(x: Int, y: Int): Float {
            val fx = x.toFloat() / ps; val fy = y.toFloat() / ps
            val x0 = fx.toInt(); val y0 = fy.toInt(); val tx = fx - x0; val ty = fy - y0
            fun at(a: Int, b: Int) = press[min(ph2 - 1, b) * pw2 + min(pw2 - 1, a)]
            return (at(x0, y0) * (1 - tx) + at(x0 + 1, y0) * tx) * (1 - ty) + (at(x0, y0 + 1) * (1 - tx) + at(x0 + 1, y0 + 1) * tx) * ty
        }
        val cov = FloatArray(w * h)
        for (i in src.indices) {
            val p = src[i]
            val lum = ((p shr 16 and 0xFF) * 3 + (p shr 8 and 0xFF) * 6 + (p and 0xFF)) / 10f
            cov[i] = ((pl - lum) / pl * 1.15f).coerceIn(0f, 1f)
        }
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val p = src[i]
                val cv = cov[i]
                if (cv < 0.05f) {
                    // Feathering: beside a letter, ink now and then creeps a pixel into the fibres.
                    val nb = maxOf(maxOf(cov[i - 1], cov[i + 1]), maxOf(cov[i - w], cov[i + w]))
                    if (nb > 0.55f && rnd.nextFloat() < 0.16f) {
                        val k = 0.08f + rnd.nextFloat() * 0.14f
                        val q = src[if (cov[i - 1] == nb) i - 1 else if (cov[i + 1] == nb) i + 1 else if (cov[i - w] == nb) i - w else i + w]
                        val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
                        out[i] = (p and 0xFF000000.toInt()) or ((r + ((q shr 16 and 0xFF) - r) * k).toInt().coerceIn(0, 255) shl 16) or
                            ((g + ((q shr 8 and 0xFF) - g) * k).toInt().coerceIn(0, 255) shl 8) or (b + ((q and 0xFF) - b) * k).toInt().coerceIn(0, 255)
                    }
                    continue
                }
                val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
                // Spread: a little of the neighbours mixed in (softens the letter's edge by about a pixel).
                val a = src[i - 1]; val c = src[i + 1]; val u = src[i - w]; val d = src[i + w]
                val nr = ((a shr 16 and 0xFF) + (c shr 16 and 0xFF) + (u shr 16 and 0xFF) + (d shr 16 and 0xFF)) / 4f
                val ng = ((a shr 8 and 0xFF) + (c shr 8 and 0xFF) + (u shr 8 and 0xFF) + (d shr 8 and 0xFF)) / 4f
                val nbl = ((a and 0xFF) + (c and 0xFF) + (u and 0xFF) + (d and 0xFF)) / 4f
                var mr = r * 0.72f + nr * 0.28f; var mg = g * 0.72f + ng * 0.28f; var mb = b * 0.72f + nbl * 0.28f
                // Ink soaks into the paper rather than sitting on it: the paper's own tint shows through it.
                val soak = 0.22f * cv
                mr = mr * (1 - soak) + mr * (pr / 255f) * soak; mg = mg * (1 - soak) + mg * (pg / 255f) * soak; mb = mb * (1 - soak) + mb * (pb / 255f) * soak
                // Uneven ink: lifted toward the paper by a patchy amount, more where the ink is thin,
                // a shade heavier or lighter with the press, and pitted where the paper's tooth took none.
                val n = field[(y / cs) * nw + x / cs]
                var lift = cv * (0.08f + 0.2f * n) + (1f - cv) * 0.12f
                lift = (lift + (1f - pressAt(x, y)) * 0.6f).coerceIn(0f, 0.6f)
                if (cv > 0.6f && rnd.nextFloat() < 0.045f) lift += 0.18f + rnd.nextFloat() * 0.22f
                mr += (pr - mr) * lift; mg += (pg - mg) * lift; mb += (pb - mb) * lift
                // A touch warm, as printing ink on cream paper reads.
                out[i] = (p and 0xFF000000.toInt()) or ((mr + 5f * cv).toInt().coerceIn(0, 255) shl 16) or ((mg + 2f * cv).toInt().coerceIn(0, 255) shl 8) or (mb - 3f * cv).toInt().coerceIn(0, 255)
            }
        }
        bmp.setPixels(out, 0, w, 0, 0, w, h)
    }

    /** Where a cup stood: a ring darker at its rim, broken in places. */
    private fun coffee(cv: Canvas, cx: Float, cy: Float, r: Float, rnd: java.util.Random) {
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        var a = rnd.nextFloat() * 360f
        repeat(7) {
            val sweep = 30f + rnd.nextFloat() * 40f
            ring.strokeWidth = 5f + rnd.nextFloat() * 7f; ring.color = argb(46 + rnd.nextInt(40), 120, 74, 30)
            cv.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), a, sweep, false, ring); a += sweep + 8f + rnd.nextFloat() * 20f
        }
        cv.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(14, 120, 74, 30) })
    }

    /** An index card: ruled in blue under a red line, the passage written on the rules. */
    private fun card(c: Content, o: Options, f: Faces, seed: Long): PageOut {
        val bmp = Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val rnd = java.util.Random(seed)
        paper(bmp, cv, if (o.paper == Paper.CREAM) 0xFFFBF8F0.toInt() else o.paper.color, o.grain * 0.7f, rnd)
        val fs = 34f * o.face.scale * o.size
        // A note on its own is handwritten on the card; a passage is set in type, in quotes.
        val alone = c.standalone
        val qp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (alone) f.hand else if (o.italic) f.italic else f.roman
            textSize = if (alone) fs * 1.3f else fs; color = if (alone) noteInk(o.copy(noteStyle = if (o.noteStyle == NoteStyle.STICKY) NoteStyle.PEN else o.noteStyle)) else o.ink.color
        }
        val left = 90f
        val tw = CW - 180
        val shown = if (alone) clean(c.text) else "“" + clean(c.text) + "”"
        val ql = layout(shown, qp, tw, o.spacing, justify = false)
        val pitch = lineHeight(ql)
        val firstBase = 190f + pitch * 0.9f
        // The rules, in step with the writing; the red line above them.
        val rule = Paint().apply { color = 0x664A7FC8; strokeWidth = 2f }
        var y = firstBase + 8f
        while (y < CH - 30) { cv.drawLine(0f, y, CW.toFloat(), y, rule); y += pitch }
        cv.drawLine(0f, 150f, CW.toFloat(), 150f, Paint().apply { color = 0x99D2504E.toInt(); strokeWidth = 3f })
        val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.italic; textSize = fs * 0.62f; color = alpha(o.ink.color, 190) }
        if (o.source) cv.drawText(TextUtils.ellipsize((if (alone) "Note  ·  " else "") + c.title + (c.page?.let { "  ·  p. $it" } ?: ""), head, tw.toFloat(), TextUtils.TruncateAt.END).toString(), left, 118f, head)
        val rules = ((CH - 60 - (firstBase - pitch * 0.9f)) / pitch).toInt().coerceAtLeast(2)
        val qy = firstBase - ql.getLineBaseline(0)
        val noteText = if (alone) null else c.note?.let(::clean)?.takeIf { it.isNotEmpty() }
        val np = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.hand; textSize = pitch * 0.78f; color = noteInk(o) }
        val st = if (noteText != null && o.noteStyle == NoteStyle.STICKY) sticky(noteText, f, o, 380f, 40f, 5) else null
        val nl = if (noteText != null && st == null) clamped("→ $noteText", np, tw, 1f, 3) else null
        val hasAuthor = !alone && !c.author.isNullOrBlank() && o.source
        // Room on the rules for the note under the passage (and its byline); a sticky note keeps the corner.
        val maxLines = when {
            nl != null -> (rules - (if (hasAuthor) 1 else 0) - nl.lineCount).coerceAtLeast(2)
            st != null -> ((CH - st.h - 40f - (firstBase - pitch * 0.9f)) / pitch).toInt().coerceIn(2, rules)
            else -> rules
        }
        val ql2 = if (ql.lineCount > maxLines) clamped(shown, qp, tw, o.spacing, maxLines) else ql
        drawRange(cv, ql2, left, qy, 0, maxLines)
        val mr = java.util.Random(seed + 99)
        val used = min(ql2.lineCount, maxLines)
        if (!alone) clean(c.text).let { ps -> markText(cv, o, ql2, left, qy, 1, min(1 + ps.length, ql2.text.length), ps, fs, mr, 0 until used) }
        c.author?.takeIf { hasAuthor && it.isNotBlank() }?.let {
            val by = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.roman; textSize = fs * 0.7f; color = o.ink.color; letterSpacing = 0.1f; textAlign = Paint.Align.RIGHT }
            cv.drawText("— " + it.uppercase(), CW - 90f, (qy + ql2.getLineBaseline(used - 1) + pitch).coerceAtMost(CH - 40f), by)
        }
        nl?.let { n ->
            // Written on the rules under it, a little uneven, as by hand.
            val firstLine = used + (if (hasAuthor) 1 else 0)
            for (i in 0 until n.lineCount) {
                val baseY = firstBase + pitch * (firstLine + i)
                if (baseY > CH - 24f) break
                cv.save(); cv.translate(left + 16f, baseY - n.getLineBaseline(i) - 4f); cv.rotate(-0.6f)
                cv.clipRect(-10f, n.getLineTop(i).toFloat() - 2f, n.width + 10f, n.getLineBottom(i).toFloat() + 2f)
                n.draw(cv); cv.restore()
            }
        }
        st?.let { drawSticky(cv, it, o, CW - it.w - 36f, CH - it.h - 30f, 3.5f) }
        // A slightly darker edge where the card has been handled.
        cv.drawRect(0f, 0f, CW.toFloat(), CH.toFloat(), Paint().apply {
            shader = RadialGradient(CW / 2f, CH / 2f, CW * 0.7f, intArrayOf(0x00000000, 0x00000000, 0x268A6A3A), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        })
        return PageOut(bmp, (qy + ql.height / 2f) / CH)
    }

    private const val DW = 1000
    private const val DH = 1440

    /** A datapad: the passage on its screen (glowing when the screen is dark), in a slim metal frame. */
    private fun datapad(c: Content, o: Options, f: Faces, seed: Long): PageOut {
        val screen = page(c, o.copy(show = 0f), f, Side.RIGHT, true, "", false, seed, flat = true)
        val bmp = Bitmap.createBitmap(DW, DH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val frame = RectF(0f, 0f, DW.toFloat(), DH.toFloat())
        cv.drawRoundRect(frame, 70f, 70f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, DW.toFloat(), DH.toFloat(), intArrayOf(0xFF3A3F47.toInt(), 0xFF1B1E23.toInt(), 0xFF2C3037.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        })
        cv.drawRoundRect(RectF(6f, 6f, DW - 6f, DH - 6f), 64f, 64f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = 0x55FFFFFF })
        val inset = RectF(48f, 70f, DW - 48f, DH - 70f)
        val glass = Path().apply { addRoundRect(inset, 22f, 22f, Path.Direction.CW) }
        cv.save(); cv.clipPath(glass)
        cv.drawBitmap(screen.bitmap, null, inset, Paint(Paint.FILTER_BITMAP_FLAG))
        val darkScreen = o.paper == Paper.DARK
        if (darkScreen) {
            // The text's glow on a dark screen.
            val glow = blurred(screen.bitmap, 9f)
            cv.drawBitmap(glow, null, inset, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN); alpha = 150 })
            glow.recycle()
            // Faint scan lines.
            val scan = Paint().apply { color = 0x10FFFFFF }
            var y = inset.top
            while (y < inset.bottom) { cv.drawRect(inset.left, y, inset.right, y + 1.5f, scan); y += 6f }
        }
        // A status line across the top of the screen, and glare across the glass.
        val status = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.sans; textSize = 22f; color = if (darkScreen) 0x99BFEFFF.toInt() else 0x99404040.toInt(); letterSpacing = 0.12f }
        cv.drawText(TextUtils.ellipsize(c.title.uppercase(), status, inset.width() * 0.6f, TextUtils.TruncateAt.END).toString(), inset.left + 36f, inset.top + 44f, status)
        status.textAlign = Paint.Align.RIGHT
        c.page?.let { cv.drawText("P. $it", inset.right - 36f, inset.top + 44f, status) }
        cv.drawRect(inset, Paint().apply {
            shader = LinearGradient(inset.left, inset.top, inset.right, inset.bottom, intArrayOf(0x22FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x14FFFFFF), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        })
        cv.restore()
        cv.drawCircle(DW / 2f, 36f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0C0D10.toInt() })
        val quoteY = (inset.top + screen.quoteY * inset.height()) / DH
        screen.bitmap.recycle()
        return PageOut(bmp, quoteY)
    }

    // ---- the camera ----

    private class Cam(val o: Options, val w: Int, val h: Int, val kind: Book, val bw: Float, val bh: Float, val cx: Float, val cy: Float) {
        val tilt = Math.toRadians(o.tiltDeg.toDouble()).toFloat()
        val rot = Math.toRadians(o.rotate.toDouble()).toFloat()
        // The camera's distance (in page pixels): near enough that the far edge of the page is visibly smaller, as in a phone photo.
        val d = 1800f
        val fit = when (kind) {
            // Far enough back that the desk shows around the book (and an open book's spine and facing page).
            Book.OPEN -> w * FIT_OPEN / PW
            Book.PAGE -> w * FIT_PAGE / PW
            Book.CARD -> w * FIT_CARD / CW
            Book.PRINTED -> w * FIT_PRINTED / PRW
            Book.DATAPAD -> w * FIT_PAD / DW
        } * o.zoom

        /** How far a page edge curls (up for more than 0, down below), over the outer eighth of the page. */
        private fun curl(amount: Float, edgeness: Float): Float =
            if (amount == 0f || edgeness <= 0f) 0f else amount * 120f * edgeness * edgeness

        fun z(u: Float): Float = when (kind) {
            Book.OPEN -> {
                val t = abs(u - 0.5f) * 2f
                // The pages' rise out of the spine (how far they curve into it), the left half lifted
                // as the book is closed part way, and each outer edge's curl.
                var zz = (70f * (1f - exp(-t * 9f)) * (1f - 0.55f * t) - 6f) * o.spineCurve
                if (u < 0.5f) zz += o.closeBook * (0.5f - u) * bw * 0.95f
                zz += curl(o.leftCurl, ((0.14f - u) / 0.14f).coerceIn(0f, 1f)) + curl(o.rightCurl, ((u - 0.86f) / 0.14f).coerceIn(0f, 1f))
                zz
            }
            Book.PAGE -> 8f * sin(PI.toFloat() * u) * o.spineCurve + curl(o.leftCurl, ((0.14f - u) / 0.14f).coerceIn(0f, 1f)) + curl(o.rightCurl, ((u - 0.86f) / 0.14f).coerceIn(0f, 1f))
            Book.CARD -> 4f * sin(PI.toFloat() * u * 1.3f)
            // A printed card: almost flat; folded once, a soft ridge along its middle.
            Book.PRINTED -> 3f * sin(PI.toFloat() * u) + curl(o.rightCurl * 0.5f, ((u - 0.86f) / 0.14f).coerceIn(0f, 1f))
            Book.DATAPAD -> 0f
        }

        fun project(u: Float, v: Float, zz: Float, out: FloatArray, at: Int = 0) {
            val x = (u - cx) * bw
            val y = (v - cy) * bh
            val y1 = y * cos(tilt) - zz * sin(tilt)
            val z1 = y * sin(tilt) + zz * cos(tilt)
            val s = d / (d - z1) * fit
            val px = x * s; val py = y1 * s
            out[at] = w / 2f + px * cos(rot) - py * sin(rot)
            out[at + 1] = h / 2f + px * sin(rot) + py * cos(rot)
        }

        fun poly(points: List<Triple<Float, Float, Float>>): Path {
            val p = Path(); val a = FloatArray(2)
            points.forEachIndexed { i, (u, v, zz) -> project(u, v, zz, a); if (i == 0) p.moveTo(a[0], a[1]) else p.lineTo(a[0], a[1]) }
            p.close(); return p
        }

        /** The point on the page surface under a point of the picture ([sx], [sy]), as fractions; null off the page. */
        fun unproject(sx: Float, sy: Float): FloatArray? {
            var u = cx; var v = cy
            val p = FloatArray(2); val pu = FloatArray(2); val pv = FloatArray(2)
            val e = 1e-3f
            repeat(14) {
                project(u, v, z(u), p)
                val ex = sx - p[0]; val ey = sy - p[1]
                if (ex * ex + ey * ey < 0.05f) return@repeat
                project(u + e, v, z(u + e), pu)
                project(u, v + e, z(u), pv)
                val a = (pu[0] - p[0]) / e; val b = (pv[0] - p[0]) / e
                val c = (pu[1] - p[1]) / e; val dd = (pv[1] - p[1]) / e
                val det = a * dd - b * c
                if (abs(det) < 1e-6f) return null
                u += (dd * ex - b * ey) / det
                v += (-c * ex + a * ey) / det
            }
            return if (u in -0.02f..1.02f && v in -0.02f..1.02f) floatArrayOf(u, v) else null
        }
    }

    /** The camera and page size of the last picture drawn, so touches on it can be put on the page. */
    private class Frame(val cam: Cam, val texW: Int, val texH: Int)
    @Volatile private var lastFrame: Frame? = null

    /** Where a point of the last picture ([x], [y] in its pixels) falls on the page, in the page's own pixels. */
    fun pageAt(x: Float, y: Float): FloatArray? {
        val f = lastFrame ?: return null
        val uv = f.cam.unproject(x, y) ?: return null
        return floatArrayOf(uv[0] * f.texW, uv[1] * f.texH)
    }

    // ---- desks ----

    private fun desk(cv: Canvas, o: Options, w: Int, h: Int, rnd: java.util.Random, photo: Bitmap?) {
        val woods = mapOf(
            Desk.OAK to (0xFFB88D60.toInt() to 0xFF8B6140.toInt()), Desk.HONEY to (0xFFC6914F.toInt() to 0xFF94612D.toInt()),
            Desk.WALNUT to (0xFF6E4931.toInt() to 0xFF3D2618.toInt()), Desk.DARK to (0xFF3B2B21.toInt() to 0xFF1C140F.toInt()),
        )
        val full = Paint()
        if (o.desk == Desk.PHOTO && photo != null) {
            val scale = max(w.toFloat() / photo.width, h.toFloat() / photo.height)
            val m = Matrix().apply { setScale(scale, scale); postTranslate((w - photo.width * scale) / 2, (h - photo.height * scale) / 2) }
            val placed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(placed).drawBitmap(photo, m, Paint(Paint.FILTER_BITMAP_FLAG))
            val soft = if (o.photoBlur > 0.02f) blurred(placed, 2f + o.photoBlur * 40f) else placed
            cv.drawBitmap(soft, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            if (soft != placed) soft.recycle()
            placed.recycle()
            return
        }
        val wood = woods[o.desk]
        when {
            wood != null -> {
                full.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), wood.first, wood.second, Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                val streak = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
                var y = -20f
                while (y < h + 20) {
                    streak.color = if (rnd.nextFloat() < 0.35f) 0x12FFE6BE else 0x211E0F05
                    streak.strokeWidth = 1f + rnd.nextFloat() * 4f
                    val p = Path().apply {
                        moveTo(-20f, y)
                        cubicTo(w * 0.3f, y + rnd.nextFloat() * 26 - 13, w * 0.65f, y + rnd.nextFloat() * 26 - 13, w + 20f, y + rnd.nextFloat() * 18 - 9)
                    }
                    cv.drawPath(p, streak)
                    y += 6f + rnd.nextFloat() * 14f
                }
                val plank = 260f + rnd.nextFloat() * 80f
                val seam = Paint().apply { color = 0x59140A04 }
                var py = plank * 0.6f
                while (py < h) { cv.drawRect(0f, py, w.toFloat(), py + 3f, seam); py += plank }
            }
            o.desk == Desk.STONE -> {
                // Dark slate: mottled, with a few fine cracks.
                full.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF4A4C50.toInt(), 0xFF26272A.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                val blot = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(40) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 40f + rnd.nextFloat() * 180f
                    blot.shader = RadialGradient(x, y, r, intArrayOf(if (rnd.nextBoolean()) 0x18FFFFFF else 0x22000000, 0x00000000), null, Shader.TileMode.CLAMP)
                    cv.drawCircle(x, y, r, blot)
                }
                val crack = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f; color = 0x50000000 }
                repeat(5) {
                    var x = rnd.nextFloat() * w; var y = rnd.nextFloat() * h; var a = rnd.nextFloat() * 6.28f
                    val path = Path().apply { moveTo(x, y) }
                    repeat(14) { a += (rnd.nextFloat() - 0.5f) * 0.9f; x += cos(a) * 26; y += sin(a) * 26; path.lineTo(x, y) }
                    cv.drawPath(path, crack)
                }
            }
            o.desk == Desk.LEATHER -> {
                full.shader = RadialGradient(w * 0.4f, h * 0.35f, h * 0.9f, 0xFF5A3420.toInt(), 0xFF22140C.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                val pebble = Paint()
                repeat(26000) {
                    pebble.color = if (rnd.nextBoolean()) 0x14FFE0C0 else 0x1E000000
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                    cv.drawCircle(x, y, 1.2f + rnd.nextFloat() * 1.6f, pebble)
                }
                // Tooled border, as a desk blotter has.
                cv.drawRect(28f, 28f, w - 28f, h - 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = 0x55C9A25A })
            }
            o.desk == Desk.METAL -> {
                full.shader = LinearGradient(0f, 0f, w.toFloat(), h * 0.6f, intArrayOf(0xFF2E3238.toInt(), 0xFF5A6068.toInt(), 0xFF24272C.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                val brush = Paint()
                repeat(5000) {
                    brush.color = if (rnd.nextBoolean()) 0x0FFFFFFF else 0x14000000
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                    cv.drawRect(x, y, x + 60f + rnd.nextFloat() * 220f, y + 1f, brush)
                }
                // Panel seams and a row of rivets.
                val seam = Paint().apply { color = 0x66000000; strokeWidth = 3f }
                val panel = h * 0.62f
                cv.drawLine(0f, panel, w.toFloat(), panel, seam)
                cv.drawLine(0f, panel + 3f, w.toFloat(), panel + 3f, Paint().apply { color = 0x22FFFFFF; strokeWidth = 1f })
                val rivet = Paint(Paint.ANTI_ALIAS_FLAG)
                var x = 40f
                while (x < w) {
                    rivet.shader = RadialGradient(x - 2, panel + 24f - 2, 9f, 0xFFB8C0CA.toInt(), 0xFF3A3F46.toInt(), Shader.TileMode.CLAMP)
                    cv.drawCircle(x, panel + 24f, 7f, rivet); x += 140f
                }
            }
            o.desk == Desk.MAP -> {
                // An old map: parchment, a coastline, contour lines and a compass rose.
                cv.drawColor(0xFFD9C08A.toInt())
                val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x665A3A18; strokeWidth = 2.2f }
                val cx = w * (0.3f + rnd.nextFloat() * 0.4f); val cy = h * (0.3f + rnd.nextFloat() * 0.4f)
                for (ring in 0 until 7) {
                    val path = Path()
                    val base = 140f + ring * 70f
                    for (k in 0..72) {
                        val a = k / 72f * 6.283f
                        val r = base * (1f + 0.22f * sin(a * 3 + ring) + 0.12f * sin(a * 7 + ring * 2f))
                        val px = cx + cos(a) * r * 1.3f; val py = cy + sin(a) * r
                        if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    ink.strokeWidth = if (ring == 0) 3.2f else 1.4f
                    ink.alpha = if (ring == 0) 150 else 70
                    cv.drawPath(path, ink)
                }
                val grid = Paint().apply { color = 0x225A3A18; strokeWidth = 1.2f }
                var g = 0f
                while (g < w) { cv.drawLine(g, 0f, g, h.toFloat(), grid); g += 180f }
                g = 0f
                while (g < h) { cv.drawLine(0f, g, w.toFloat(), g, grid); g += 180f }
                val rx = w * 0.82f; val ry = h * 0.84f
                val rose = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x885A3A18.toInt(); strokeWidth = 2f; style = Paint.Style.STROKE }
                cv.drawCircle(rx, ry, 60f, rose)
                for (k in 0 until 8) {
                    val a = k * PI.toFloat() / 4; val len = if (k % 2 == 0) 90f else 50f
                    cv.drawLine(rx, ry, rx + cos(a) * len, ry + sin(a) * len, rose)
                }
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                    shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * 0.75f, intArrayOf(0x00000000, 0x00000000, 0x885A3510.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                })
            }
            o.desk == Desk.SAND -> {
                full.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFFE2B47A.toInt(), 0xFFB27A44.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                // Wind ripples, lit on one side.
                val ripple = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
                var y = 10f
                while (y < h + 40) {
                    val path = Path().apply {
                        moveTo(-20f, y)
                        var x = -20f
                        while (x < w + 20) { x += 60f; lineTo(x, y + sin(x / 90f + y / 40f) * 12f) }
                    }
                    ripple.color = 0x30FFF0D0; cv.drawPath(path, ripple)
                    cv.save(); cv.translate(0f, 5f); ripple.color = 0x2A6A3A10; cv.drawPath(path, ripple); cv.restore()
                    y += 26f + rnd.nextFloat() * 18f
                }
                val grains = Paint()
                repeat(20000) { val x = rnd.nextFloat() * w; val yy = rnd.nextFloat() * h; grains.color = if (rnd.nextBoolean()) 0x22FFFFFF else 0x22603010; cv.drawRect(x, yy, x + 1.5f, yy + 1.5f, grains) }
            }
            o.desk == Desk.SPACE -> {
                // Deep space: a nebula's coloured haze and stars of every size.
                cv.drawColor(0xFF05060C.toInt())
                val haze = Paint(Paint.ANTI_ALIAS_FLAG)
                val tones = intArrayOf(0x553A2A9E, 0x44B03A8E, 0x332A8EB0, 0x449E3A3A)
                repeat(12) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 160f + rnd.nextFloat() * 420f
                    haze.shader = RadialGradient(x, y, r, intArrayOf(tones[rnd.nextInt(tones.size)], 0x00000000), null, Shader.TileMode.CLAMP)
                    cv.drawCircle(x, y, r, haze)
                }
                val star = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(900) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                    val big = rnd.nextFloat() < 0.04f
                    val r = if (big) 2.2f + rnd.nextFloat() * 2.5f else 0.6f + rnd.nextFloat() * 1.2f
                    star.shader = null
                    star.color = argb(120 + rnd.nextInt(135), 220 + rnd.nextInt(35), 220 + rnd.nextInt(35), 255)
                    cv.drawCircle(x, y, r, star)
                    if (big) {
                        star.shader = RadialGradient(x, y, r * 7, 0x66CFE0FF, 0x00000000, Shader.TileMode.CLAMP)
                        cv.drawCircle(x, y, r * 7, star)
                    }
                }
            }
            o.desk == Desk.LINEN -> {
                cv.drawColor(0xFFD8D0C2.toInt())
                val t = Paint()
                repeat(9000) {
                    val hz = rnd.nextBoolean()
                    t.color = if (rnd.nextBoolean()) 0x1AFFFFFF else 0x145A4B37
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val len = 20f + rnd.nextFloat() * 60f
                    if (hz) cv.drawRect(x, y, x + len, y + 1f, t) else cv.drawRect(x, y, x + 1f, y + len, t)
                }
            }
            o.desk == Desk.BEDSHEET -> {
                cv.drawColor(0xFFEDEBE6.toInt())
                repeat(9) {
                    val x0 = rnd.nextFloat() * w
                    full.shader = LinearGradient(x0 - 160, 0f, x0 + 160, h * 0.3f, intArrayOf(0x00000000, alpha(0x50463C, 15 + rnd.nextInt(26)), 0x40FFFFFF, 0x00000000), floatArrayOf(0f, 0.5f, 0.56f, 1f), Shader.TileMode.CLAMP)
                    cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                }
            }
            o.desk == Desk.BOUCLE -> {
                // Bouclé: a cream throw of little looped bumps, each lit on top.
                cv.drawColor(0xFFE6DDCE.toInt())
                val loop = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(14000) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 2.5f + rnd.nextFloat() * 4f
                    loop.color = 0x22594A35; cv.drawCircle(x + 1f, y + 1.5f, r, loop)
                    loop.color = 0x30FFFFFF; cv.drawCircle(x, y, r * 0.7f, loop)
                }
            }
            o.desk == Desk.VELVET -> {
                // Velvet: deep colour with a sheen where the pile turns, crushed in soft folds.
                full.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF3B1E3A.toInt(), 0xFF1B0D1E.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                repeat(7) {
                    val x0 = rnd.nextFloat() * w
                    full.shader = LinearGradient(x0 - 220, 0f, x0 + 220, h * 0.4f, intArrayOf(0x00000000, 0x2EE0A8DC, 0x00000000), null, Shader.TileMode.CLAMP)
                    cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                }
            }
            o.desk == Desk.CONCRETE -> {
                cv.drawColor(0xFF9C9A96.toInt())
                val blot = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(30) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 60f + rnd.nextFloat() * 220f
                    blot.shader = RadialGradient(x, y, r, intArrayOf(if (rnd.nextBoolean()) 0x16FFFFFF else 0x1A000000, 0x00000000), null, Shader.TileMode.CLAMP)
                    cv.drawCircle(x, y, r, blot)
                }
                blot.shader = null
                // Air holes, as cast concrete has.
                repeat(600) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 0.8f + rnd.nextFloat() * 3f
                    blot.color = 0x40000000; cv.drawCircle(x, y, r, blot)
                    blot.color = 0x22FFFFFF; cv.drawCircle(x - 0.6f, y - 0.6f, r * 0.5f, blot)
                }
                val sp = Paint(); repeat(30000) { sp.color = if (rnd.nextBoolean()) 0x12FFFFFF else 0x14000000; val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; cv.drawRect(x, y, x + 1.5f, y + 1.5f, sp) }
            }
            o.desk == Desk.MARBLE -> {
                // White marble: a faint warm cloud and grey veins that wander and branch.
                cv.drawColor(0xFFF1EEE9.toInt())
                val cloud = Paint(Paint.ANTI_ALIAS_FLAG)
                repeat(16) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 160f + rnd.nextFloat() * 380f
                    cloud.shader = RadialGradient(x, y, r, intArrayOf(0x14786A5A, 0x00000000), null, Shader.TileMode.CLAMP)
                    cv.drawCircle(x, y, r, cloud)
                }
                val vein = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
                repeat(6) { n ->
                    var x = rnd.nextFloat() * w; var y = -40f; var a = 1.1f + rnd.nextFloat() * 0.9f
                    val path = Path().apply { moveTo(x, y) }
                    while (y < h + 40 && x > -60 && x < w + 60) { a += (rnd.nextFloat() - 0.5f) * 0.5f; x += cos(a) * 30; y += sin(a).coerceAtLeast(0.2f) * 30; path.lineTo(x, y) }
                    vein.strokeWidth = if (n < 2) 3f else 1.3f; vein.color = if (n < 2) 0x55746C64 else 0x3A746C64
                    cv.drawPath(path, vein)
                    vein.strokeWidth *= 4f; vein.color = 0x10746C64; cv.drawPath(path, vein)
                }
            }
            o.desk == Desk.SLATE -> {
                full.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF3A4048.toInt(), 0xFF2A2F35.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
                // Split layers: faint parallel bands.
                val band = Paint()
                var y = 0f
                while (y < h) { band.color = if (rnd.nextBoolean()) 0x0CFFFFFF else 0x12000000; val bh = 8f + rnd.nextFloat() * 40f; cv.drawRect(0f, y, w.toFloat(), y + bh, band); y += bh }
                val sp = Paint(); repeat(20000) { sp.color = if (rnd.nextBoolean()) 0x0EFFFFFF else 0x12000000; val x = rnd.nextFloat() * w; val yy = rnd.nextFloat() * h; cv.drawRect(x, yy, x + 1.5f, yy + 1.5f, sp) }
            }
            o.desk == Desk.BLACK -> {
                full.shader = RadialGradient(w * 0.5f, h * 0.45f, maxOf(w, h) * 0.8f, 0xFF1A1918.toInt(), 0xFF070707.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
            }
            // No desk: the book on nothing but a soft, dark backdrop (or the room, which then fills the frame).
            o.desk == Desk.NONE -> {
                full.shader = RadialGradient(w / 2f, h * 0.45f, max(w, h) * 0.75f, 0xFF3A3632.toInt(), 0xFF121110.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
            }
            // Plain: a clean, pale seamless backdrop (as a photographer's paper roll), a touch darker at the foot.
            o.desk == Desk.PLAIN -> {
                full.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFFF0ECE4.toInt(), 0xFFD8D2C6.toInt(), Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), full)
            }
            else -> cv.drawColor(0xFF2B2622.toInt())
        }
        room(cv, o, w, h, rnd, photo)
    }

    /**
     * What's behind the desk: the far side of the room across the top of the picture (more of it
     * the more you let into view), out of focus, the desk's back edge catching the light.
     */
    /** How far down the picture the room behind the desk reaches (0 with no room in view). */
    private fun roomTop(o: Options, h: Int): Float =
        if (o.room == Room.NONE || o.roomView < 0.02f) 0f
        else if (o.desk == Desk.NONE) h.toFloat()
        else (h * o.roomView * (0.35f + 0.65f * (o.tiltDeg / 40f).coerceIn(0.2f, 1f))).toInt().coerceIn(8, h - 8).toFloat()

    private fun room(cv: Canvas, o: Options, w: Int, h: Int, rnd: java.util.Random, photo: Bitmap?) {
        if (o.room == Room.NONE || o.roomView < 0.02f) return
        // Seen from straight above there's no room in view; tilting brings it in.
        val rh = roomTop(o, h).toInt()
        val k = 3
        val bw = max(2, w / k); val bh = max(2, rh / k)
        val r = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val rc = Canvas(r)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val fw = bw.toFloat(); val fh = bh.toFloat()
        fun wall(top: Int, bottom: Int) { p.shader = LinearGradient(0f, 0f, 0f, fh, top, bottom, Shader.TileMode.CLAMP); rc.drawRect(0f, 0f, fw, fh, p); p.shader = null }
        when (o.room) {
            Room.LIGHT -> wall(0xFFF4F1EC.toInt(), 0xFFDCD6CC.toInt())
            Room.DARK -> wall(0xFF1E1C1A.toInt(), 0xFF0E0D0C.toInt())
            Room.WALL -> {
                wall(0xFFD9CDBB.toInt(), 0xFFBFB09A.toInt())
                // A frame on the wall and a skirting board.
                p.color = 0xFF6B5440.toInt(); rc.drawRect(fw * 0.58f, fh * 0.12f, fw * 0.82f, fh * 0.62f, p)
                p.color = 0xFFE9E2D4.toInt(); rc.drawRect(fw * 0.6f, fh * 0.15f, fw * 0.8f, fh * 0.59f, p)
                p.color = 0xFF9C8A70.toInt(); rc.drawRect(fw * 0.63f, fh * 0.2f, fw * 0.77f, fh * 0.52f, p)
                p.color = 0x33000000; rc.drawRect(0f, fh * 0.9f, fw, fh, p)
            }
            Room.BOOKSHELF -> {
                wall(0xFF3A2A1E.toInt(), 0xFF24180F.toInt())
                val spines = intArrayOf(0xFF7A2E24.toInt(), 0xFF2E4A5E.toInt(), 0xFFB08A48.toInt(), 0xFF3E5A3A.toInt(), 0xFFD8CDB4.toInt(), 0xFF5A3A5E.toInt(), 0xFF8A5A30.toInt(), 0xFF1E1E22.toInt())
                val rows = 3
                for (row in 0 until rows) {
                    val sy = fh * row / rows; val shelf = fh / rows
                    var x = 0f
                    while (x < fw) {
                        val sw = 3f + rnd.nextFloat() * 6f; val tall = shelf * (0.62f + rnd.nextFloat() * 0.3f)
                        p.color = spines[rnd.nextInt(spines.size)]; rc.drawRect(x, sy + shelf - tall - 3f, x + sw, sy + shelf - 3f, p)
                        x += sw + 0.6f
                    }
                    p.color = 0xFF4A3220.toInt(); rc.drawRect(0f, sy + shelf - 3f, fw, sy + shelf, p)
                }
            }
            Room.WINDOW -> {
                wall(0xFFE4DCCF.toInt(), 0xFFCFC5B5.toInt())
                p.shader = LinearGradient(0f, 0f, 0f, fh, 0xFFBFD8EC.toInt(), 0xFFF2F0E6.toInt(), Shader.TileMode.CLAMP)
                rc.drawRect(fw * 0.18f, fh * 0.06f, fw * 0.82f, fh * 0.98f, p); p.shader = null
                p.color = 0xFFF8F6F0.toInt()
                rc.drawRect(fw * 0.49f, fh * 0.06f, fw * 0.51f, fh * 0.98f, p); rc.drawRect(fw * 0.18f, fh * 0.48f, fw * 0.82f, fh * 0.5f, p)
                p.color = 0x667A9A6A; rc.drawCircle(fw * 0.32f, fh * 0.9f, fh * 0.3f, p); rc.drawCircle(fw * 0.7f, fh * 0.95f, fh * 0.25f, p)
            }
            Room.PLANTS -> {
                wall(0xFFE6E0D4.toInt(), 0xFFD0C8B8.toInt())
                repeat(5) { n ->
                    val px = fw * (0.1f + n * 0.2f + rnd.nextFloat() * 0.06f)
                    p.color = 0xFFB0674A.toInt(); rc.drawRect(px - 8f, fh * 0.75f, px + 8f, fh, p)
                    repeat(9) {
                        val a = (-2.6f + rnd.nextFloat() * 2.2f); val len = fh * (0.3f + rnd.nextFloat() * 0.4f)
                        p.color = if (rnd.nextBoolean()) 0xFF4E7A44.toInt() else 0xFF2F5A30.toInt()
                        rc.save(); rc.rotate(Math.toDegrees(a.toDouble()).toFloat() + 90f, px, fh * 0.76f)
                        rc.drawOval(px - 4f, fh * 0.76f - len, px + 4f, fh * 0.76f, p); rc.restore()
                    }
                }
            }
            Room.BEDROOM -> {
                wall(0xFFD8CEC4.toInt(), 0xFFC2B6A8.toInt())
                p.color = 0xFF8C7A68.toInt(); rc.drawRoundRect(fw * 0.1f, fh * 0.2f, fw * 0.9f, fh * 0.7f, 10f, 10f, p)
                p.color = 0xFFF2EEE8.toInt(); rc.drawRoundRect(fw * 0.16f, fh * 0.5f, fw * 0.44f, fh * 0.85f, 14f, 14f, p); rc.drawRoundRect(fw * 0.56f, fh * 0.5f, fw * 0.84f, fh * 0.85f, 14f, 14f, p)
                p.color = 0xFFE8E2D8.toInt(); rc.drawRect(0f, fh * 0.78f, fw, fh, p)
                p.shader = RadialGradient(fw * 0.95f, fh * 0.25f, fh * 0.5f, 0x88FFD9A0.toInt(), 0x00000000, Shader.TileMode.CLAMP); rc.drawRect(0f, 0f, fw, fh, p); p.shader = null
            }
            Room.CAFE -> {
                wall(0xFF5A3E2C.toInt(), 0xFF2E2018.toInt())
                // Hanging bulbs and their bokeh, a counter.
                repeat(6) { n ->
                    val bx = fw * (0.08f + n * 0.17f); val by = fh * (0.25f + rnd.nextFloat() * 0.2f)
                    p.shader = RadialGradient(bx, by, fh * 0.28f, intArrayOf(0xEEFFD9A0.toInt(), 0x55FFB060, 0x00000000), floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
                    rc.drawCircle(bx, by, fh * 0.28f, p)
                }
                p.shader = null; p.color = 0xFF3A2618.toInt(); rc.drawRect(0f, fh * 0.72f, fw, fh, p)
            }
            Room.NIGHT_CITY -> {
                wall(0xFF0C1024.toInt(), 0xFF1A1830.toInt())
                repeat(70) {
                    val bx = rnd.nextFloat() * fw; val by = fh * (0.3f + rnd.nextFloat() * 0.7f); val rr = 3f + rnd.nextFloat() * 9f
                    val col = intArrayOf(0xFFFFC870.toInt(), 0xFFFF6A8A.toInt(), 0xFF7AC8FF.toInt(), 0xFFFFF0D0.toInt())[rnd.nextInt(4)]
                    p.shader = RadialGradient(bx, by, rr, intArrayOf(col, alpha(col, 60), 0x00000000), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
                    rc.drawCircle(bx, by, rr, p)
                }
                p.shader = null
            }
            Room.PHOTO -> {
                if (photo != null) {
                    val sc = max(fw / photo.width, fh / photo.height)
                    rc.drawBitmap(photo, Matrix().apply { setScale(sc, sc); postTranslate((fw - photo.width * sc) / 2, (fh - photo.height * sc) / 2) }, Paint(Paint.FILTER_BITMAP_FLAG))
                } else wall(0xFFE0DAD0.toInt(), 0xFFC8C0B4.toInt())
            }
            Room.NONE -> {}
        }
        // Far off: out of focus by your setting.
        val soft = if (o.roomBlur > 0.02f) blurred(r, 1f + o.roomBlur * 9f) else r
        cv.drawBitmap(soft, null, RectF(0f, 0f, w.toFloat(), rh.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        if (soft != r) soft.recycle()
        r.recycle()
        // The desk's back edge: a lit lip and a shadow under it into the room.
        cv.drawRect(0f, rh - 30f, w.toFloat(), rh.toFloat(), Paint().apply { shader = LinearGradient(0f, rh - 30f, 0f, rh.toFloat(), 0x00000000, 0x55000000, Shader.TileMode.CLAMP) })
        cv.drawRect(0f, rh.toFloat(), w.toFloat(), rh + 3f, Paint().apply { color = 0x33FFFFFF })
        cv.drawRect(0f, rh + 3f, w.toFloat(), rh + 60f, Paint().apply { shader = LinearGradient(0f, rh + 3f, 0f, rh + 60f, 0x30000000, 0x00000000, Shader.TileMode.CLAMP) })
    }

    // ---- light ----

    private fun light(cv: Canvas, o: Options, w: Int, h: Int, cam: Cam? = null, deskZ: Float = 0f) {
        if (o.light == Light.NONE || o.strength <= 0f) return
        val s = 4
        val lw = (w + s - 1) / s
        val lh = (h + s - 1) / s
        // How high each point of the picture stands (the curving pages over the desk), on a coarse grid:
        // the light's pattern falls on the surface, so it shifts where the page rises and breaks at the book's edge.
        val gs = 4
        val gw = lw / gs + 2; val gh = lh / gs + 2
        val zmap = FloatArray(gw * gh)
        if (cam != null) for (gy in 0 until gh) for (gx in 0 until gw) {
            val uv = cam.unproject(gx * gs * s.toFloat(), gy * gs * s.toFloat())
            zmap[gy * gw + gx] = if (uv != null && uv[0] in 0f..1f && uv[1] in 0f..1f) cam.z(uv[0]) else deskZ
        }
        fun zAt(i: Int, j: Int): Float {
            val fx = i / gs.toFloat(); val fy = j / gs.toFloat()
            val x0 = fx.toInt().coerceIn(0, gw - 2); val y0 = fy.toInt().coerceIn(0, gh - 2)
            val tx = fx - x0; val ty = fy - y0
            val a = zmap[y0 * gw + x0]; val b = zmap[y0 * gw + x0 + 1]; val c2 = zmap[(y0 + 1) * gw + x0]; val d2 = zmap[(y0 + 1) * gw + x0 + 1]
            return (a * (1 - tx) + b * tx) * (1 - ty) + (c2 * (1 - tx) + d2 * tx) * ty
        }
        val zk = if (cam != null) cam.fit / s * 2.2f else 0f
        val th = Math.toRadians(o.lightAngle.toDouble())
        val ct = cos(th).toFloat(); val st = sin(th).toFloat()
        val rnd = java.util.Random(42)
        // Leaves: twigs of small pointed leaves.
        val leaves = ArrayList<FloatArray>()
        if (o.light == Light.LEAVES) repeat(9) {
            var x0 = rnd.nextFloat() * lw; var y0 = rnd.nextFloat() * lh; var dir = rnd.nextFloat() * 6.28f
            for (i in 0 until 26) {
                x0 += cos(dir) * 5; y0 += sin(dir) * 5; dir += (rnd.nextFloat() - 0.5f) * 0.6f
                val sideSign = if (i % 2 == 1) 1 else -1
                val a = dir + sideSign * (0.6f + rnd.nextFloat() * 0.5f)
                val len = 4f + rnd.nextFloat() * 7f
                leaves += floatArrayOf(x0 + cos(a) * len, y0 + sin(a) * len, len, len * (0.32f + rnd.nextFloat() * 0.12f), a)
            }
        }
        val shade = IntArray(lw * lh)
        val glow = IntArray(lw * lh)
        val strength = o.strength
        val wm = o.warmth
        val lamp = o.light == Light.LAMP || o.light == Light.CANDLE
        val glowA = when (o.light) {
            Light.CANDLE -> 0.5f + 0.3f * wm
            Light.NEON, Light.HOLO -> 0.55f
            Light.MOON -> 0.3f
            Light.FLASH -> 0.42f
            Light.DAYLIGHT -> 0.2f + 0.15f * wm
            else -> if (lamp) 0.38f + 0.35f * wm else 0.16f + 0.3f * wm
        }
        // The light's colour: a tint you chose, else its own.
        val own = when (o.light) {
            Light.CANDLE -> argb(255, 255, (150 + 40 * (1 - wm)).toInt(), (70 + 60 * (1 - wm)).toInt())
            Light.MOON -> 0xFF9DB8FF.toInt()
            Light.HOLO -> 0xFF6FE8FF.toInt()
            Light.FLASH -> 0xFFF4F7FF.toInt()
            else -> argb(255, 255, (196 + 40 * (1 - wm)).toInt(), (120 + 120 * (1 - wm)).toInt())
        }
        val tintColor = o.tint.color ?: own
        val gR = tintColor shr 16 and 0xFF; val gG = tintColor shr 8 and 0xFF; val gB = tintColor and 0xFF
        val shG = (14 + 6 * (1 - wm)).toInt()
        val shadowA = when (o.light) { Light.FLASH -> 0.5f; Light.DAYLIGHT -> 0.4f; Light.CANDLE -> 0.78f; Light.NEON -> 0.72f; Light.MOON -> 0.7f; Light.HOLO -> 0.6f; else -> 0.62f }
        val shB = if (o.light == Light.MOON || o.light == Light.HOLO) 48 else 30
        val off = o.lightPos * lh * 0.5f
        // How wide the beam (or the window) is: 0.5 is as before.
        val bw = 0.45f + 1.1f * o.beamWidth
        for (j in 0 until lh) for (i in 0 until lw) {
            // The pattern as it lands at this point's height: moved across the beam by how high the surface stands.
            val lift = if (cam != null) zAt(i, j) * zk else 0f
            val x = i - lw / 2f + st * lift; val y = j - lh / 2f - ct * lift
            val fi = x + lw / 2f; val fj = y + lh / 2f
            val u = x * ct + y * st
            val v = -x * st + y * ct
            var l = when (o.light) {
                Light.SUNBEAM -> 1f - smooth(lh * 0.16f * bw, lh * 0.22f * bw, abs(v - off))
                Light.BLINDS -> {
                    val inWin = 1f - smooth(lh * 0.34f * bw, lh * 0.4f * bw, abs(v - off))
                    val per = lh * 0.075f
                    val fr = (((v - off) / per) % 1f + 1f) % 1f
                    inWin * smooth(0f, 0.08f, fr) * (1f - smooth(0.55f, 0.63f, fr))
                }
                Light.WINDOW -> {
                    val du = abs(u); val dv = abs(v - off)
                    val inWin = (1f - smooth(lw * 0.3f * bw, lw * 0.33f * bw, du)) * (1f - smooth(lh * 0.3f * bw, lh * 0.33f * bw, dv))
                    inWin * min(smooth(lw * 0.008f, lw * 0.016f, du), smooth(lh * 0.006f, lh * 0.014f, dv))
                }
                Light.LEAVES -> 1f - smooth(lh * 0.38f * bw, lh * 0.5f * bw, abs(v - off))
                Light.FLASH -> {
                    // On-camera flash: bright in the middle, falling off to the corners, hard-edged shadows.
                    val dd = Math.hypot((fi - lw * (0.5f + 0.2f * o.lightPos)).toDouble(), (fj - lh * 0.45f).toDouble()).toFloat() / (lh * 0.75f * bw)
                    exp(-dd * dd * 1.4f)
                }
                Light.DAYLIGHT -> {
                    // Soft daylight from a side: an even fall-off across the page, no pattern.
                    0.35f + 0.65f * smooth(-lw * 0.9f * bw, lw * 0.9f * bw, -u)
                }
                Light.LAMP -> {
                    val lx = lw * (0.15f + 0.35f * (1f + o.lightPos)); val ly = lh * 0.1f
                    val dd = Math.hypot((fi - lx).toDouble(), (fj - ly).toDouble()).toFloat() / (lh * 0.7f)
                    exp(-dd * dd * 2.4f)
                }
                Light.CANDLE -> {
                    // A flame low on one side: a warm pool that falls off fast, and a second smaller one.
                    val lx = lw * (0.5f + 0.42f * o.lightPos); val ly = lh * 0.92f
                    val d1 = Math.hypot((fi - lx).toDouble(), (fj - ly).toDouble()).toFloat() / (lh * 0.55f)
                    val d2 = Math.hypot((fi - (lw - lx)).toDouble(), (fj - lh * 0.05f).toDouble()).toFloat() / (lh * 0.35f)
                    max(exp(-d1 * d1 * 2.2f), 0.35f * exp(-d2 * d2 * 3f))
                }
                Light.NEON -> {
                    // Signs on both sides: their glow across the page (coloured below), a dark middle.
                    val side = abs(fi - lw / 2f) / (lw / 2f)
                    0.15f + 0.85f * smooth(0.25f, 1f, side) * (0.75f + 0.25f * sin(fj / (lh * 0.05f) + o.lightAngle / 30f))
                }
                Light.MOON -> {
                    // Cold light through a tall window.
                    val du = abs(u); val dv = abs(v - off)
                    val inWin = (1f - smooth(lw * 0.22f, lw * 0.3f, du)) * (1f - smooth(lh * 0.36f, lh * 0.44f, dv))
                    inWin * min(smooth(lw * 0.006f, lw * 0.014f, du), 1f)
                }
                Light.HOLO -> {
                    // A projector's glow from below, with its scan lines.
                    val dd = Math.hypot((fi - lw * (0.5f + 0.3f * o.lightPos)).toDouble(), (fj - lh * 1.05f).toDouble()).toFloat() / (lh * 0.85f)
                    exp(-dd * dd * 1.6f) * (0.82f + 0.18f * sin(j * 1.6f))
                }
                Light.NONE -> 1f
            }
            if (o.light == Light.LEAVES && l > 0f) {
                for (lf in leaves) {
                    val dx = fi - lf[0]; val dy = fj - lf[1]
                    val p = dx * cos(lf[4]) + dy * sin(lf[4]); val q = -dx * sin(lf[4]) + dy * cos(lf[4])
                    val pp = abs(p) / lf[2]; val qq = abs(q) / lf[3]
                    if (pp < 1f && qq < 1f - pp * pp) l *= 0.15f
                }
            }
            val k = j * lw + i
            shade[k] = argb((255 * (1 - l) * strength * shadowA).toInt(), 18, shG, shB)
            glow[k] = if (o.light == Light.NEON && o.tint == Tint.AUTO) {
                // Magenta from the left, cyan from the right.
                if (i < lw / 2) argb((255 * l * strength * glowA).toInt(), 255, 70, 200) else argb((255 * l * strength * glowA).toInt(), 70, 230, 255)
            } else argb((255 * l * strength * glowA).toInt(), gR, gG, gB)
        }
        val soft = 1f + o.softness * 7f
        fun place(px: IntArray, mode: PorterDuff.Mode?) {
            val small = Bitmap.createBitmap(px, lw, lh, Bitmap.Config.ARGB_8888)
            val softer = blurred(small, soft)
            val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { if (mode != null) xfermode = PorterDuffXfermode(mode) }
            cv.drawBitmap(softer, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), p)
            if (softer != small) softer.recycle()
            small.recycle()
        }
        place(shade, null)
        place(glow, PorterDuff.Mode.SCREEN)
        // Haze: the light caught in the air between the camera and the desk. A shaft along the beam,
        // stronger the more the camera tilts (there's more air in view).
        if (o.haze > 0.01f) {
            val small = Bitmap.createBitmap(glow, lw, lh, Bitmap.Config.ARGB_8888)
            val wide = blurred(small, 6f + 10f * o.haze)
            val tiltK = 0.5f + o.tiltDeg / 40f
            cv.drawBitmap(wide, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (200 * o.haze * tiltK).toInt().coerceIn(0, 230); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            })
            // Rays from the light's side, fanned.
            val ray = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
            val r2 = java.util.Random(11)
            val ox = w / 2f - ct * w; val oy = h / 2f - st * h - h * 0.4f
            repeat(7) {
                val a = th + (r2.nextFloat() - 0.5f) * 0.5f
                val ex = ox + cos(a).toFloat() * w * 2.2f; val ey = oy + sin(a).toFloat() * w * 2.2f + h
                ray.shader = LinearGradient(ox, oy, ex, ey, intArrayOf(argb((60 * o.haze * tiltK).toInt(), gR, gG, gB), 0x00000000), null, Shader.TileMode.CLAMP)
                ray.strokeWidth = w * (0.03f + 0.06f * r2.nextFloat()) * bw
                cv.drawLine(ox, oy, ex, ey, ray)
            }
            if (wide != small) wide.recycle()
            small.recycle()
        }
    }

    // ---- what's in the air ----

    private fun air(cv: Canvas, o: Options, w: Int, h: Int) {
        if (o.air == Air.NONE) return
        val rnd = java.util.Random(7L + o.air.ordinal)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun glowDot(x: Float, y: Float, r: Float, core: Int, halo: Int) {
            p.color = -1
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(x, y, r * 4f, intArrayOf(core, halo, 0x00000000), floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(x, y, r * 4f, p)
            p.shader = null
        }
        when (o.air) {
            Air.DUST -> repeat(160) {
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 1f + rnd.nextFloat() * 2.6f
                glowDot(x, y, r, argb(110 + rnd.nextInt(100), 255, 246, 225), argb(40, 255, 240, 210))
            }
            Air.EMBERS -> repeat(70) {
                val x = rnd.nextFloat() * w; val y = h * (0.2f + rnd.nextFloat() * 0.8f); val r = 1.5f + rnd.nextFloat() * 3f
                // A short rising streak behind each ember.
                p.color = argb(70, 255, 140, 40); p.strokeWidth = r; p.strokeCap = Paint.Cap.ROUND
                cv.drawLine(x, y, x - 6f + rnd.nextFloat() * 12f, y + 14f + rnd.nextFloat() * 22f, p)
                glowDot(x, y, r, argb(230, 255, 214, 120), argb(120, 255, 110, 30))
            }
            Air.MAGIC -> repeat(55) {
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 2f + rnd.nextFloat() * 5f
                val gold = rnd.nextBoolean()
                val core = if (gold) argb(240, 255, 236, 170) else argb(240, 200, 245, 255)
                glowDot(x, y, r * 0.6f, core, if (gold) argb(90, 255, 190, 80) else argb(90, 110, 210, 255))
                // A four-pointed glint.
                p.color = core; p.strokeWidth = 1.4f
                cv.drawLine(x - r * 3, y, x + r * 3, y, p); cv.drawLine(x, y - r * 3, x, y + r * 3, p)
            }
            Air.SNOW -> repeat(220) {
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 1.5f + rnd.nextFloat() * 4.5f
                glowDot(x, y, r * 0.7f, argb(200, 255, 255, 255), argb(70, 230, 240, 255))
            }
            Air.RAIN -> {
                // Rain running down glass between you and the book: streaks and beads.
                p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
                repeat(140) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val len = 30f + rnd.nextFloat() * 90f
                    p.color = argb(40 + rnd.nextInt(40), 220, 235, 255); p.strokeWidth = 1f + rnd.nextFloat() * 1.5f
                    cv.drawLine(x, y, x + len * 0.08f, y + len, p)
                }
                p.style = Paint.Style.FILL
                repeat(90) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 2f + rnd.nextFloat() * 6f
                    p.color = -1
                    p.shader = RadialGradient(x - r * 0.3f, y - r * 0.3f, r, intArrayOf(0x66FFFFFF, 0x22FFFFFF, 0x33000000), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
                    cv.drawCircle(x, y, r, p); p.shader = null
                }
            }
            Air.STARS -> repeat(120) {
                // Points of light drifting out of focus in front of the lens.
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h; val r = 2f + rnd.nextFloat() * 10f
                val c = if (rnd.nextBoolean()) argb(70, 160, 210, 255) else argb(60, 255, 200, 240)
                p.color = -1
                p.shader = RadialGradient(x, y, r, intArrayOf(c, c, 0x00000000), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
                cv.drawCircle(x, y, r, p); p.shader = null
            }
            Air.NONE -> Unit
        }
    }

    // ---- things on the page ----

    /** A photo printed across a page, with a thin rule and a small caption (the book's title). */
    private fun platePage(cv: Canvas, plate: Bitmap, o: Options, f: Faces, c: Content) {
        val l = 110f; val r = PW - 110f; val t = 190f; val b = PH * 0.74f
        val dst = RectF(l, t, r, b)
        val sc = max(dst.width() / plate.width, dst.height() / plate.height)
        val sw = dst.width() / sc; val sh = dst.height() / sc
        val src = android.graphics.Rect(((plate.width - sw) / 2).toInt(), ((plate.height - sh) / 2).toInt(), ((plate.width + sw) / 2).toInt(), ((plate.height + sh) / 2).toInt())
        // Printed on paper: a touch flatter and warmer than the photo, the paper's grain over it.
        cv.drawBitmap(plate, src, dst, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0.85f) }.also { m ->
                m.postConcat(android.graphics.ColorMatrix(floatArrayOf(0.92f, 0f, 0f, 0f, 14f, 0f, 0.9f, 0f, 0f, 12f, 0f, 0f, 0.86f, 0f, 10f, 0f, 0f, 0f, 1f, 0f)))
            })
        })
        cv.drawRect(dst, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = alpha(o.ink.color, 90) })
        val cap = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.italic; textSize = 24f; color = alpha(o.ink.color, 170); textAlign = Paint.Align.CENTER }
        if (o.source) cv.drawText(TextUtils.ellipsize(c.title, cap, (r - l), TextUtils.TruncateAt.END).toString(), PW / 2f, b + 46f, cap)
    }

    /** A photo as a small white-bordered print tucked on the page's lower corner. */
    private fun tucked(cv: Canvas, plate: Bitmap, w: Int, h: Int) {
        val pw = w * 0.34f; val ph = pw * 1.18f
        val cx = w - pw * 0.62f; val cy = h - ph * 0.55f
        cv.save(); cv.rotate(5f, cx, cy)
        val r = RectF(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2)
        cv.drawRect(RectF(r.left + 6f, r.top + 10f, r.right + 6f, r.bottom + 10f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000; maskFilter = android.graphics.BlurMaskFilter(14f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
        cv.drawRect(r, Paint().apply { color = 0xFFF8F6F1.toInt() })
        val img = RectF(r.left + pw * 0.06f, r.top + pw * 0.06f, r.right - pw * 0.06f, r.top + pw * 0.94f)
        val sc = max(img.width() / plate.width, img.height() / plate.height)
        val sw = img.width() / sc; val sh = img.height() / sc
        cv.drawBitmap(plate, android.graphics.Rect(((plate.width - sw) / 2).toInt(), ((plate.height - sh) / 2).toInt(), ((plate.width + sw) / 2).toInt(), ((plate.height + sh) / 2).toInt()), img, Paint(Paint.FILTER_BITMAP_FLAG))
        cv.restore()
    }

    /** A ribbon bookmark lying down the page, a pressed leaf, and a turned-down corner, as chosen. */
    private fun pageExtras(cv: Canvas, o: Options, w: Int, h: Int, open: Boolean, rnd: java.util.Random) {
        val bookPage = o.book == Book.OPEN || o.book == Book.PAGE
        if (o.foxing && bookPage) {
            // Foxing: rust-brown age spots, more of them toward the edges, and the edges themselves browned.
            val spot = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat(46) {
                val edge = rnd.nextFloat() < 0.6f
                val x = if (edge) (if (rnd.nextBoolean()) rnd.nextFloat() * w * 0.12f else w - rnd.nextFloat() * w * 0.12f) else rnd.nextFloat() * w
                val y = rnd.nextFloat() * h
                val r = 3f + rnd.nextFloat() * rnd.nextFloat() * 16f
                spot.shader = RadialGradient(x, y, r, intArrayOf(argb(70 + rnd.nextInt(60), 150, 92, 40), argb(0, 150, 92, 40)), null, Shader.TileMode.CLAMP)
                cv.drawCircle(x, y, r, spot)
            }
            spot.shader = null
            for ((x0, x1) in listOf(0f to 70f, w.toFloat() to w - 70f)) cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(x0, 0f, x1, 0f, argb(40, 140, 90, 40), argb(0, 140, 90, 40), Shader.TileMode.CLAMP) })
            for ((y0, y1) in listOf(0f to 60f, h.toFloat() to h - 60f)) cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, y0, 0f, y1, argb(34, 140, 90, 40), argb(0, 140, 90, 40), Shader.TileMode.CLAMP) })
        }
        if (o.coffeeRing && bookPage) {
            val cx = w * (if (open) (if (o.side == Side.LEFT) 0.3f else 0.78f) else 0.72f) + rnd.nextFloat() * 40f
            val cy = h * (0.12f + rnd.nextFloat() * 0.1f)
            coffee(cv, cx, cy, 120f + rnd.nextFloat() * 30f, rnd)
        }
        if (o.ribbon) {
            // From the top edge near the gutter, down and off the foot, a gentle S; satin with a sheen.
            val x0 = if (open) w / 2f + 40f else w * 0.82f
            val rw = 34f
            val path = Path().apply {
                moveTo(x0 - rw / 2, -10f)
                cubicTo(x0 - rw / 2 + 60f, h * 0.35f, x0 - rw / 2 - 70f, h * 0.65f, x0 - rw / 2 + 30f, h + 10f)
                lineTo(x0 + rw / 2 + 30f, h + 10f)
                cubicTo(x0 + rw / 2 - 70f, h * 0.65f, x0 + rw / 2 + 60f, h * 0.35f, x0 + rw / 2, -10f)
                close()
            }
            cv.save(); cv.translate(8f, 10f)
            cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000; maskFilter = android.graphics.BlurMaskFilter(10f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
            cv.restore()
            cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8E1F2A.toInt() })
            cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(x0 - rw, 0f, x0 + rw, 0f, intArrayOf(0x00FFFFFF, 0x44FFFFFF, 0x00FFFFFF, 0x30000000), floatArrayOf(0f, 0.4f, 0.6f, 1f), Shader.TileMode.CLAMP) })
        }
        if (o.leaf) {
            // A pressed leaf near the foot of the page: dried, with its veins.
            val cx = w * (if (open) 0.16f else 0.2f); val cy = h * 0.86f
            val len = h * 0.16f; val wid = len * 0.42f
            cv.save(); cv.rotate(-32f + rnd.nextFloat() * 10f, cx, cy)
            val leaf = Path().apply {
                moveTo(cx, cy - len / 2)
                cubicTo(cx + wid, cy - len * 0.25f, cx + wid * 0.8f, cy + len * 0.3f, cx, cy + len / 2)
                cubicTo(cx - wid * 0.8f, cy + len * 0.3f, cx - wid, cy - len * 0.25f, cx, cy - len / 2)
                close()
            }
            cv.drawPath(leaf, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x30000000; maskFilter = android.graphics.BlurMaskFilter(6f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
            cv.drawPath(leaf, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(cx, cy - len / 2, cx, cy + len / 2, 0xFFB8862E.toInt(), 0xFF8A4E1C.toInt(), Shader.TileMode.CLAMP) })
            val vein = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66F4D9A0; strokeWidth = 2.2f; style = Paint.Style.STROKE }
            cv.drawLine(cx, cy - len / 2, cx, cy + len / 2 + 30f, vein)
            for (k in 1..5) { val y = cy - len / 2 + len * k / 6.5f; vein.strokeWidth = 1.3f; cv.drawLine(cx, y + 14f, cx + wid * 0.6f, y - 6f, vein); cv.drawLine(cx, y + 14f, cx - wid * 0.6f, y - 6f, vein) }
            cv.restore()
        }
        if (o.dogEar) {
            // The outer top corner turned down: the corner cut away, the flap folded over onto the page.
            val s = w * (if (open) 0.06f else 0.12f)
            val right = !open || o.side != Side.LEFT
            val ex = if (right) w.toFloat() else 0f
            val sx = if (right) -1f else 1f
            cv.drawPath(Path().apply { moveTo(ex, 0f); lineTo(ex + sx * s, 0f); lineTo(ex, s); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            val flap = Path().apply { moveTo(ex + sx * s, 0f); lineTo(ex, s); lineTo(ex + sx * s, s); close() }
            cv.save(); cv.translate(sx * 4f, 6f)
            cv.drawPath(flap, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38000000; maskFilter = android.graphics.BlurMaskFilter(8f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
            cv.restore()
            val pc = if (o.book == Book.PRINTED && o.cardDark) 0xFF2E2A26.toInt() else o.paper.color
            cv.drawPath(flap, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(ex + sx * s, 0f, ex, s, alpha(pc, 255), argb(255, ((pc shr 16 and 0xFF) * 0.86f).toInt(), ((pc shr 8 and 0xFF) * 0.84f).toInt(), ((pc and 0xFF) * 0.8f).toInt()), Shader.TileMode.CLAMP) })
        }
    }

    // ---- the photo ----

    /**
     * Draws the photo. Blocking and heavy; call off the main thread. [strokes] are what you drew on
     * the page; [mark] adds the small "Tracker Sync" mark in the corner.
     */
    fun render(context: Context?, c: Content, o: Options, photo: Bitmap? = null, strokes: List<Stroke> = emptyList(), mark: Boolean = false, plate: Bitmap? = null, cover: Bitmap? = null): Bitmap =
        shoot(context, c, o, photo, strokes, mark, plate = plate, cover = cover).bitmap

    /**
     * Draws the photo, keeping how its camera saw the page, so a touch on this very picture lands
     * on the right spot of its page (whatever else is drawn meanwhile).
     */
    fun shoot(context: Context?, c: Content, o: Options, photo: Bitmap? = null, strokes: List<Stroke> = emptyList(), mark: Boolean = false, draft: Boolean = false, plate: Bitmap? = null, cover: Bitmap? = null): Shot =
        // One at a time: a draft and the finished picture can be asked for together, and they share the page cache.
        synchronized(shootLock) { shootNow(context, c, o, photo, strokes, mark, draft, plate, cover) }

    private val shootLock = Any()

    /**
     * The book's pages as last drawn, and what they were drawn for. Moving, zooming or turning the
     * book (or the focus and grain) doesn't change the pages, so they're drawn once and reused:
     * that's what lets the picture follow your fingers.
     */
    private var pageCache: Triple<Any, Bitmap, Float>? = null

    private fun shootNow(context: Context?, c: Content, o: Options, photo: Bitmap?, strokes: List<Stroke>, mark: Boolean, draft: Boolean, plate: Bitmap? = null, cover: Bitmap? = null): Shot {
        val w = o.format.w
        val h = o.format.h
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val seed = c.text.hashCode().toLong()
        val rnd = java.util.Random(seed)
        val f = faces(context, o.face)
        desk(cv, o, w, h, rnd, photo)
        // Closed all the way, with its cover to hand: the book lies shut, cover up.
        val closed = (o.book == Book.OPEN || o.book == Book.PAGE) && o.closeBook >= CLOSED_AT && cover != null && !cover.isRecycled
        // (The book's cover shows only when the book is shut: an open book is that book, so no second copy lies beside it.)

        val kind = if (closed) Book.PAGE else o.book
        val open = kind == Book.OPEN
        val quoteSide = if (open) o.side else Side.RIGHT
        val myStrokes = if (closed) emptyList() else strokes.filter { it.book == null || it.book == kind }
        val pageKey = listOf(c, o.copy(panX = 0f, panY = 0f, zoom = 1f, rotate = 0f, focus = 0f, filmGrain = 0f), myStrokes, plate?.let { System.identityHashCode(it) }, if (closed) System.identityHashCode(cover) else 0)
        val cached = pageCache?.takeIf { it.first == pageKey && !it.second.isRecycled }
        val tex: Bitmap
        val quoteY: Float
        if (cached != null) { tex = cached.second; quoteY = cached.third } else if (closed) {
            // The cover as the book's top board: printed edge to edge, a little sheen and a hinge crease near the spine.
            tex = Bitmap.createBitmap(PW, PH, Bitmap.Config.ARGB_8888)
            val tc = Canvas(tex)
            tc.drawBitmap(cover, null, RectF(0f, 0f, PW.toFloat(), PH.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            tc.drawRect(0f, 0f, PW.toFloat(), PH.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, PW.toFloat(), PH.toFloat(), intArrayOf(0x26FFFFFF, 0x00000000, 0x1A000000), null, Shader.TileMode.CLAMP) })
            tc.drawRect(PW * 0.05f, 0f, PW * 0.065f, PH.toFloat(), Paint().apply { color = 0x2E000000 })
            quoteY = 0.5f
        } else when (kind) {
            Book.CARD -> { val cd = card(c, o, f, seed); tex = cd.bitmap; quoteY = cd.quoteY }
            Book.PRINTED -> { val pr = printed(c, o, f, seed); tex = pr.bitmap; quoteY = pr.quoteY }
            Book.DATAPAD -> { val dp = datapad(c, o, f, seed); tex = dp.bitmap; quoteY = dp.quoteY }
            Book.PAGE -> { val p = page(c, o, f, Side.RIGHT, true, "", false, seed); tex = p.bitmap; quoteY = p.quoteY }
            Book.OPEN -> {
                val qp = page(c, o, f, quoteSide, true, "", false, seed)
                // The facing page: the real page's text before or after (as a book's would be), else
                // the rest of your other highlights, else just its show-through.
                val facing = when {
                    c.hasPage -> if (quoteSide == Side.RIGHT) qp.preceding else qp.following
                    else -> c.others.joinToString(" ") { clean(it) }.let { s -> if (s.length > 900) s.substring(s.length / 2) else "" }
                }
                val other = page(c, o, f, if (quoteSide == Side.LEFT) Side.RIGHT else Side.LEFT, false, if (plate != null) "" else facing, fromEnd = c.hasPage && quoteSide == Side.RIGHT, seed = seed + 1)
                // Your photo printed on the facing page, as a plate in a book.
                if (plate != null && !plate.isRecycled) platePage(Canvas(other.bitmap), plate, o, f, c)
                tex = Bitmap.createBitmap(2 * PW, PH, Bitmap.Config.ARGB_8888)
                val tc = Canvas(tex)
                tc.drawBitmap(if (quoteSide == Side.LEFT) qp.bitmap else other.bitmap, 0f, 0f, null)
                tc.drawBitmap(if (quoteSide == Side.LEFT) other.bitmap else qp.bitmap, PW.toFloat(), 0f, null)
                qp.bitmap.recycle(); other.bitmap.recycle()
                quoteY = qp.quoteY
            }
        }
        if (cached == null && !closed) {
            // Your strokes, only on the kind of page they were drawn on (the open book's pages are twice as wide).
            myStrokes.takeIf { it.isNotEmpty() }?.let { drawStrokes(Canvas(tex), it) }
            // On a single page or a card, your photo is a print tucked on it.
            if (plate != null && !plate.isRecycled && !open) tucked(Canvas(tex), plate, tex.width, tex.height)
            pageExtras(Canvas(tex), o, tex.width, tex.height, open, java.util.Random(seed + 7))
        }
        if (cached == null) {
            pageCache?.second?.let { old -> if (old !== tex) old.recycle() }
            pageCache = Triple(pageKey, tex, quoteY)
        }

        // Framed on the passage; the pan moves the camera over the book.
        val onQuote = ((o.zoom - 0.9f) / 0.6f).coerceIn(0f, 1f)
        val cx = (if (open) 0.5f + ((if (quoteSide == Side.LEFT) 0.25f else 0.75f) - 0.5f) * onQuote else 0.5f) + o.panX
        val cy = quoteY * 0.6f + 0.5f * 0.4f + o.panY
        // A shut book lies flat: no curve into the spine, no curling page edges, not half closed.
        val camO = if (closed) o.copy(spineCurve = 0.25f, leftCurl = 0f, rightCurl = 0f, closeBook = 0f) else o
        val cam = Cam(camO, w, h, kind, tex.width.toFloat(), tex.height.toFloat(), cx, cy)
        val frame = Frame(cam, tex.width, tex.height)
        lastFrame = frame

        // The book's shadow on the desk, soft.
        run {
            val k = 14f
            val small = Bitmap.createBitmap(max(2, (w / k).toInt()), max(2, (h / k).toInt()), Bitmap.Config.ARGB_8888)
            val sc = Canvas(small)
            sc.scale(1f / k, 1f / k)
            // The shadow falls away from the light: its length, softness and darkness are yours.
            val la = Math.toRadians(o.lightAngle.toDouble())
            val reach = 8f + 60f * o.shadowLength
            sc.translate((kotlin.math.sin(la) * reach * 0.6f + 10f * o.shadowLength).toFloat(), (14f + reach * 0.7f).toFloat())
            val pad = 0.012f
            sc.drawPath(cam.poly(listOf(Triple(-pad, -pad, 0f), Triple(1 + pad, -pad, 0f), Triple(1 + pad, 1 + pad, 0f), Triple(-pad, 1 + pad, 0f))), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xBF000000.toInt() })
            val soft = blurred(small, 0.8f + 3.6f * o.shadowSoft)
            val dark = 0.35f + 1.3f * o.shadowDark
            cv.drawBitmap(soft, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = ((if (kind == Book.CARD || kind == Book.PRINTED) 150 else 216) * dark).toInt().coerceIn(0, 255) })
            soft.recycle(); small.recycle()
        }
        // The book's depth: the page block under the open pages (thicker on the side already read or still
        // to come, by where the passage is), the boards round it, and the edges of the leaves.
        if (kind == Book.OPEN || kind == Book.PAGE) {
            val total = if (o.myBook) ((c.pageCount ?: 320) * 0.3f).coerceIn(16f, 150f) else 26f
            val at = if (o.myBook) (c.at ?: 0.5f).coerceIn(0.04f, 0.96f) else 0.5f
            val dL = if (open) total * at else 0f
            val dR = if (closed) total else if (open) total * (1f - at) else (total * (1f - at)).coerceAtLeast(10f)
            fun depth(u: Float): Float = if (!open) dR else if (u < 0.46f) dL else if (u > 0.54f) dR else dL + (dR - dL) * ((u - 0.46f) / 0.08f)
            // Boards: the cover's own colour deepened as a binding is, or a cloth of your choosing.
            val board = o.cloth.color ?: (c.coverColor ?: 0xFF3A2E28.toInt()).let { bc -> argb(255, ((bc shr 16 and 0xFF) * 0.42f).toInt() + 14, ((bc shr 8 and 0xFF) * 0.42f).toInt() + 12, ((bc and 0xFF) * 0.42f).toInt() + 10) }
            if (o.coverRound > 0.02f && (open || closed)) {
                val mu = (0.004f + 0.026f * o.coverRound) * (if (open) 1f else 1.6f); val mv = 0.006f + 0.04f * o.coverRound
                val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = board }
                if (open) {
                    cv.drawPath(cam.poly(listOf(Triple(-mu, -mv, -dL - 4f), Triple(0.5f, -mv, -dL - 4f), Triple(0.5f, 1 + mv, -dL - 4f), Triple(-mu, 1 + mv, -dL - 4f))), bp)
                    cv.drawPath(cam.poly(listOf(Triple(0.5f, -mv, -dR - 4f), Triple(1 + mu, -mv, -dR - 4f), Triple(1 + mu, 1 + mv, -dR - 4f), Triple(0.5f, 1 + mv, -dR - 4f))), bp)
                } else cv.drawPath(cam.poly(listOf(Triple(-mu * 0.3f, -mv, -dR - 4f), Triple(1 + mu, -mv, -dR - 4f), Triple(1 + mu, 1 + mv, -dR - 4f), Triple(-mu * 0.3f, 1 + mv, -dR - 4f))), bp)
            }
            val edgeCol = if (closed) 0xFFE9DFC9.toInt() else o.paper.color.let { pc -> argb(255, ((pc shr 16 and 0xFF) * 0.9f).toInt(), ((pc shr 8 and 0xFF) * 0.88f).toInt(), ((pc and 0xFF) * 0.82f).toInt()) }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = edgeCol }
            val leaves = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f; color = 0x22000000 }
            fun top(u: Float) = if (closed) 0f else cam.z(u)
            // The foot of the block (towards the camera), its leaves drawn as fine lines.
            run {
                val pts = ArrayList<Triple<Float, Float, Float>>()
                for (i in 0..24) { val u = i / 24f; pts += Triple(u, 1f, top(u)) }
                for (i in 24 downTo 0) { val u = i / 24f; pts += Triple(u, 1f, -depth(u)) }
                cv.drawPath(cam.poly(pts), fill)
                val lines = (max(dL, dR) / 6f).toInt().coerceIn(2, 18)
                for (k in 1 until lines) {
                    val f = k / lines.toFloat()
                    val path = Path(); val a = FloatArray(2)
                    for (i in 0..24) { val u = i / 24f; cam.project(u, 1f, top(u) - (top(u) + depth(u)) * f, a); if (i == 0) path.moveTo(a[0], a[1]) else path.lineTo(a[0], a[1]) }
                    cv.drawPath(path, leaves)
                }
            }
            // The fore-edges at the outer sides, a shade darker.
            val sideFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(255, ((edgeCol shr 16 and 0xFF) * 0.9f).toInt(), ((edgeCol shr 8 and 0xFF) * 0.9f).toInt(), ((edgeCol and 0xFF) * 0.88f).toInt()) }
            if (open) cv.drawPath(cam.poly(listOf(Triple(0f, 0f, top(0f)), Triple(0f, 1f, top(0f)), Triple(0f, 1f, -dL), Triple(0f, 0f, -dL))), sideFill)
            cv.drawPath(cam.poly(listOf(Triple(1f, 0f, top(1f)), Triple(1f, 1f, top(1f)), Triple(1f, 1f, -dR), Triple(1f, 0f, -dR))), sideFill)
            // Page flags: little coloured tabs sticking out of the fore-edge, tucked between the leaves.
            if (o.tabs) {
                val tabCols = intArrayOf(0xEEFFD54A.toInt(), 0xEEFF8EB6.toInt(), 0xEE8DCBFF.toInt(), 0xEEA6E86E.toInt())
                val spots = if (open) listOf(1.0f to 0.2f, 1.0f to 0.42f, 0.0f to 0.3f, 1.0f to 0.66f) else listOf(1.0f to 0.2f, 1.0f to 0.42f, 1.0f to 0.66f)
                spots.forEachIndexed { i, (side, v) ->
                    val d = (if (side > 0.5f) dR else dL) * (0.25f + 0.15f * i % 3)
                    val zt = top(side) - d.coerceAtMost(6f)
                    val (u0, u1) = if (side > 0.5f) 0.955f to 1.032f else 0.045f to -0.032f
                    cv.drawPath(cam.poly(listOf(Triple(u0, v, zt), Triple(u1, v, zt), Triple(u1, v + 0.045f, zt), Triple(u0, v + 0.045f, zt))), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tabCols[i % tabCols.size] })
                }
            }
        }

        // The pages, bent over their curve and seen through the camera.
        val nx = if (open) 40 else 16
        val ny = 14
        // Shown smaller than it's drawn: shrink the page in halvings first, so small type stays clean
        // instead of breaking into pixels (a mesh samples without averaging).
        val shownScale = cam.fit
        val texShown = if (shownScale < 0.9f) shrink(tex, (shownScale * 1.25f).coerceIn(0.25f, 1f)) else tex
        val verts = FloatArray((nx + 1) * (ny + 1) * 2)
        for (j in 0..ny) for (i in 0..nx) { val u = i.toFloat() / nx; cam.project(u, j.toFloat() / ny, cam.z(u), verts, (j * (nx + 1) + i) * 2) }
        cv.drawBitmapMesh(texShown, nx, ny, verts, 0, null, 0, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        if (texShown !== tex) texShown.recycle()
        // A mesh's edge isn't smoothed: trace it with a thin smooth line in the paper's edge colour.
        if (kind != Book.DATAPAD) {
            val edge = Path()
            fun at(i: Int, j: Int) = (j * (nx + 1) + i) * 2
            edge.moveTo(verts[at(0, 0)], verts[at(0, 0) + 1])
            for (i in 1..nx) edge.lineTo(verts[at(i, 0)], verts[at(i, 0) + 1])
            for (j in 1..ny) edge.lineTo(verts[at(nx, j)], verts[at(nx, j) + 1])
            for (i in nx - 1 downTo 0) edge.lineTo(verts[at(i, ny)], verts[at(i, ny) + 1])
            for (j in ny - 1 downTo 1) edge.lineTo(verts[at(0, j)], verts[at(0, j) + 1])
            edge.close()
            val paperEdge = o.paper.color.let { pc -> argb(255, ((pc shr 16 and 0xFF) * 0.86f).toInt(), ((pc shr 8 and 0xFF) * 0.84f).toInt(), ((pc and 0xFF) * 0.8f).toInt()) }
            cv.drawPath(edge, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f; color = paperEdge; strokeJoin = Paint.Join.ROUND })
        }
        // (The pages stay in the cache for the next picture.)

        light(cv, o, w, h, cam, if (kind == Book.OPEN || kind == Book.PAGE) -40f else -6f)
        air(cv, o, w, h)

        // Your own marks on the page (a note in the margin, its bracket and arrow, your pen strokes):
        // they must stay readable, so focus and vignette go easier when there are any.
        val annotated = myStrokes.isNotEmpty() || (!c.standalone && !c.note.isNullOrBlank())
        // Focus: sharp across the passage, softening above and below it. (Left out of a quick draft.)
        if (o.focus > 0.01f && !draft) {
            val soft = blurred(out, if (annotated) 2f + o.focus * 9f else 3f + o.focus * 22f)
            // With a note: sharp over most of the page, so a note far below the passage isn't lost in the blur.
            val band = if (annotated) 0.34f + 0.06f * (1 - o.focus) else 0.13f + 0.12f * (1 - o.focus)
            val layer = cv.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
            cv.drawBitmap(soft, 0f, 0f, null)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
                    intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000, 0x00000000, 0xFF000000.toInt(), 0xFF000000.toInt()),
                    floatArrayOf(0f, (0.5f - band - 0.18f).coerceIn(0f, 1f), 0.5f - band, 0.5f + band, (0.5f + band + 0.18f).coerceIn(0f, 1f), 1f),
                    Shader.TileMode.CLAMP)
            })
            cv.restoreToCount(layer)
            soft.recycle()
        }

        // Exposure: brighter or darker overall, as the camera's dial would.
        if (abs(o.exposure) > 0.01f) {
            val e = 1f + o.exposure * 0.55f
            val add = if (o.exposure > 0f) o.exposure * 18f else 0f
            val src = out.copy(Bitmap.Config.ARGB_8888, false)
            cv.drawBitmap(src, 0f, 0f, Paint().apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(floatArrayOf(e, 0f, 0f, 0f, add, 0f, e, 0f, 0f, add, 0f, 0f, e, 0f, add, 0f, 0f, 0f, 1f, 0f))
            })
            src.recycle()
        }
        // A photo's finish: vignette (yours to set; gentler over your own marks) and sensor grain.
        if (o.vignette > 0.01f) {
            val va = ((if (annotated) 0x4D else 0x73) * o.vignette / 0.6f).toInt().coerceIn(0, 230)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = RadialGradient(w / 2f, h / 2f, h * 0.8f, intArrayOf(0x00000000, 0x00000000, va shl 24), floatArrayOf(0f, (if (annotated) 0.5f else 0.375f) * (1.2f - 0.4f * o.vignette), 1f), Shader.TileMode.CLAMP)
            })
        }
        if (o.filmGrain > 0.01f && !draft) {
            // Grain as film has it: fine specks plus clumps a couple of pixels across, stronger in
            // the mid-tones than in the brightest and darkest parts.
            val px = IntArray(w * h)
            out.getPixels(px, 0, w, 0, 0, w, h)
            val cw = w / 2 + 1
            val clumps = FloatArray(cw * (h / 2 + 1)) { rnd.nextFloat() - 0.5f }
            val fine = 22f * o.filmGrain
            val clump = 34f * o.filmGrain
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val p = px[i]
                val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
                val lum = (r * 3 + g * 6 + b) / 2550f
                val mid = 0.45f + 2.2f * lum * (1f - lum)
                val n = (((rnd.nextFloat() - 0.5f) * fine + clumps[(y / 2) * cw + x / 2] * clump) * mid).toInt()
                px[i] = argb(255, r + n, g + n, b + n)
            }
            out.setPixels(px, 0, w, 0, 0, w, h)
        }
        if (mark) {
            val mp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = f.sans; textSize = 22f; color = 0xBFFFFFFF.toInt(); letterSpacing = 0.16f; isFakeBoldText = true; textAlign = Paint.Align.RIGHT; setShadowLayer(6f, 0f, 1f, 0x66000000) }
            cv.drawText(io.github.prithirajn.readync.Edition.name.uppercase(), w - 40f, h - 36f, mp)
        }
        return Shot(out) { x, y -> frame.cam.unproject(x, y)?.let { uv -> floatArrayOf(uv[0] * frame.texW, uv[1] * frame.texH) } }
    }

    /** The photo as JPEG bytes, for a tracker that takes a picture with a quote (Fable). */
    fun png(context: Context?, c: Content, o: Options, mark: Boolean = false): ByteArray {
        val bmp = render(context, c, o, mark = mark)
        val bytes = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 92, bytes)
        bmp.recycle()
        return bytes.toByteArray()
    }
}
