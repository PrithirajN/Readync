package io.github.prithirajn.readync.ui

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import io.github.prithirajn.readync.sync.MoreExports

/**
 * AnkiDroid's own API for other apps (its FlashCardsContract content provider, 6 Dec): a deck
 * called Readync and a note type "Readync highlight" (front: the passage; back: the book and your
 * note) made once, then a note added per highlight. Needs AnkiDroid installed and its permission,
 * which Readync asks for when AnkiDroid is turned on.
 */
object AnkiBridge {
    const val PACKAGE = "com.ichi2.anki"
    const val PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    private const val AUTHORITY = "com.ichi2.anki.flashcards"
    private val NOTES = Uri.parse("content://$AUTHORITY/notes")
    private val MODELS = Uri.parse("content://$AUTHORITY/models")
    private val DECKS = Uri.parse("content://$AUTHORITY/decks")
    private const val SEP = "\u001f"
    private const val MODEL = "Readync highlight"
    private const val DECK = "Readync"

    fun installed(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)
    fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun install(app: Context) {
        MoreExports.ankiAdd = { front, back, tags -> runCatching { add(app, front, back, tags) }.getOrDefault(false) }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("anki", 0)

    /** The Readync deck's id, made when there's none. */
    private fun deck(c: Context): Long {
        c.contentResolver.query(DECKS, null, null, null, null)?.use { cur ->
            val name = cur.getColumnIndex("deck_name"); val id = cur.getColumnIndex("deck_id")
            while (cur.moveToNext()) if (name >= 0 && id >= 0 && cur.getString(name) == DECK) return cur.getLong(id)
        }
        val uri = c.contentResolver.insert(DECKS, ContentValues().apply { put("deck_name", DECK) }) ?: error("no deck")
        return uri.lastPathSegment!!.toLong()
    }

    /** The "Readync highlight" note type's id: found, else made with its card template. */
    private fun model(c: Context, deckId: Long): Long {
        prefs(c).getLong("model", -1).takeIf { it > 0 }?.let { mid ->
            c.contentResolver.query(Uri.withAppendedPath(MODELS, mid.toString()), null, null, null, null)?.use { if (it.moveToFirst()) return mid }
        }
        c.contentResolver.query(MODELS, null, null, null, null)?.use { cur ->
            val name = cur.getColumnIndex("name"); val id = cur.getColumnIndex("_id")
            while (cur.moveToNext()) if (name >= 0 && id >= 0 && cur.getString(name) == MODEL) return cur.getLong(id).also { prefs(c).edit().putLong("model", it).apply() }
        }
        val css = ".card { font-family: Georgia, serif; font-size: 20px; text-align: left; color: #2b1d23; background: #fbf5ea; line-height: 1.5; } " +
            ".passage { font-style: italic; } small { color: #8a7a80; }"
        val values = ContentValues().apply {
            put("name", MODEL)
            put("field_names", listOf("Passage", "Book").joinToString(SEP))
            put("num_cards", 1)
            put("css", css)
            put("deck_id", deckId)
            put("sort_field_index", 0)
            put("type", 0)
        }
        val uri = c.contentResolver.insert(MODELS, values) ?: error("no model")
        val mid = uri.lastPathSegment!!.toLong()
        // Its one card: the passage, then the book and your note.
        c.contentResolver.update(Uri.parse("content://$AUTHORITY/models/$mid/templates/0"), ContentValues().apply {
            put("name", "Passage")
            put("question_format", "<div class=passage>{{Passage}}</div>")
            put("answer_format", "<div class=passage>{{Passage}}</div><hr id=answer>{{Book}}")
        }, null, null)
        prefs(c).edit().putLong("model", mid).apply()
        return mid
    }

    private fun add(c: Context, front: String, back: String, tags: Set<String>): Boolean {
        if (!installed(c) || !allowed(c)) return false
        val did = deck(c)
        val mid = model(c, did)
        val values = ContentValues().apply {
            put("mid", mid)
            put("flds", front + SEP + back)
            put("tags", tags.joinToString(" "))
        }
        val note = c.contentResolver.insert(NOTES, values) ?: return false
        // Its card into the Readync deck (a new note's card goes to the note type's last deck otherwise).
        runCatching { c.contentResolver.update(Uri.withAppendedPath(note, "cards/0"), ContentValues().apply { put("deck_id", did) }, null, null) }
        return true
    }
}
