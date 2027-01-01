package io.github.prithirajn.readync.ui

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import io.github.prithirajn.readync.sync.MoreExports

/**
 * AnkiDroid's own API for other apps (its FlashCardsContract content provider, 6 Dec): a deck per
 * book inside "Readync" and a note type "Readync card" (your note, then the passage; or the passage,
 * then where it's from), with the book's cover, made as they're needed. Cards from before 5.30.2 stay
 * in the plain "Readync" deck as they are. Needs AnkiDroid installed and its permission, which Readync
 * asks for when AnkiDroid is turned on.
 */
object AnkiBridge {
    const val PACKAGE = "com.ichi2.anki"
    const val PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    private const val AUTHORITY = "com.ichi2.anki.flashcards"
    private val NOTES = Uri.parse("content://$AUTHORITY/notes")
    private val MODELS = Uri.parse("content://$AUTHORITY/models")
    private val DECKS = Uri.parse("content://$AUTHORITY/decks")
    private val MEDIA = Uri.parse("content://$AUTHORITY/media")
    private const val SEP = "\u001f"
    private const val MODEL = "Readync card"

    fun installed(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)
    fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun install(app: Context) {
        MoreExports.ankiAdd = { card -> runCatching { add(app, card) }.getOrDefault(false) }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("anki", 0)

    /** The deck called [name], made when there's none (Anki makes the "Readync" above it). */
    private fun deck(c: Context, name: String): Long {
        c.contentResolver.query(DECKS, null, null, null, null)?.use { cur ->
            val n = cur.getColumnIndex("deck_name"); val id = cur.getColumnIndex("deck_id")
            while (cur.moveToNext()) if (n >= 0 && id >= 0 && cur.getString(n).equals(name, ignoreCase = true)) return cur.getLong(id)
        }
        val uri = c.contentResolver.insert(DECKS, ContentValues().apply { put("deck_name", name) }) ?: error("no deck")
        return uri.lastPathSegment!!.toLong()
    }

    /** The "Readync card" note type's id: found, else made with its card template. */
    private fun model(c: Context, deckId: Long): Long {
        prefs(c).getLong("model2", -1).takeIf { it > 0 }?.let { mid ->
            c.contentResolver.query(Uri.withAppendedPath(MODELS, mid.toString()), null, null, null, null)?.use { if (it.moveToFirst()) return mid }
        }
        c.contentResolver.query(MODELS, null, null, null, null)?.use { cur ->
            val name = cur.getColumnIndex("name"); val id = cur.getColumnIndex("_id")
            while (cur.moveToNext()) if (name >= 0 && id >= 0 && cur.getString(name) == MODEL) return cur.getLong(id).also { prefs(c).edit().putLong("model2", it).apply() }
        }
        val css = ".card { font-family: Georgia, serif; font-size: 20px; text-align: left; color: #15172b; background: #f8f4ea; line-height: 1.5; padding: 12px; } " +
            ".front { font-size: 22px; } .passage { margin: 14px 0; padding-left: 12px; border-left: 4px solid #ffd43b; } " +
            ".book { margin-top: 18px; font-size: 16px; overflow: hidden; } .book img { float: left; width: 64px; border-radius: 4px; margin-right: 12px; } small { opacity: .7; } " +
            ".nightMode.card, .night_mode .card { color: #eceefb; background: #15172b; }"
        val values = ContentValues().apply {
            put("name", MODEL)
            put("field_names", listOf("Front", "Back", "Book", "Cover").joinToString(SEP))
            put("num_cards", 1)
            put("css", css)
            put("deck_id", deckId)
            put("sort_field_index", 0)
            put("type", 0)
        }
        val uri = c.contentResolver.insert(MODELS, values) ?: error("no model")
        val mid = uri.lastPathSegment!!.toLong()
        c.contentResolver.update(Uri.parse("content://$AUTHORITY/models/$mid/templates/0"), ContentValues().apply {
            put("name", "Recall")
            put("question_format", "<div class=front>{{Front}}</div>")
            put("answer_format", "<div class=front>{{Front}}</div><hr id=answer>{{#Back}}<div class=passage>{{Back}}</div>{{/Back}}<div class=book>{{Cover}}{{Book}}</div>")
        }, null, null)
        prefs(c).edit().putLong("model2", mid).apply()
        return mid
    }

    /** The cover put in Anki's own media once, and the tag that shows it; "" when it can't be. */
    private fun cover(c: Context, url: String?): String {
        if (url == null) return ""
        val key = "cover:" + Integer.toHexString(url.hashCode())
        prefs(c).getString(key, null)?.let { return it }
        val tag = runCatching {
            val bytes = if (url.startsWith("file:")) java.io.File(Uri.parse(url).path!!).readBytes() else io.github.prithirajn.readync.net.Http.picture(url)
            // Small: it's shown 64 wide, and it syncs to AnkiWeb with the deck.
            val full = bytes?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) } ?: return@runCatching null
            val w = minOf(240, full.width); val small = android.graphics.Bitmap.createScaledBitmap(full, w, maxOf(1, full.height * w / full.width), true)
            val f = java.io.File(java.io.File(c.cacheDir, "shares").apply { mkdirs() }, "readync-cover-${key.substringAfter(':')}.jpg")
            f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
            val uri = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".pages", f)
            c.grantUriPermission(PACKAGE, uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val made = c.contentResolver.insert(MEDIA, ContentValues().apply { put("file_uri", uri.toString()); put("preferred_name", f.nameWithoutExtension) })
            f.delete()
            made?.path?.trim('/')?.takeIf { it.isNotEmpty() }?.let { "<img src=\"$it\">" }
        }.getOrNull()
        // A cover that didn't go is tried again with the book's next card.
        if (tag != null) prefs(c).edit().putString(key, tag).apply()
        return tag.orEmpty()
    }

    private fun add(c: Context, card: MoreExports.AnkiCard): Boolean {
        if (!installed(c) || !allowed(c)) return false
        // A name it won't take: the plain deck, rather than none of the cards.
        val did = runCatching { deck(c, card.deck) }.getOrElse { deck(c, "Readync") }
        val mid = model(c, did)
        val values = ContentValues().apply {
            put("mid", mid)
            put("flds", listOf(card.front, card.back, card.book, cover(c, card.coverUrl)).joinToString(SEP) { it.replace(SEP, " ") })
            put("tags", card.tags.joinToString(" "))
        }
        val note = c.contentResolver.insert(NOTES, values) ?: return false
        // Its card into the book's deck (a new note's card goes to the note type's last deck otherwise).
        runCatching { c.contentResolver.update(Uri.withAppendedPath(note, "cards/0"), ContentValues().apply { put("deck_id", did) }, null, null) }
        return true
    }
}
