package io.github.prithirajn.readync.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import io.github.prithirajn.readync.source.KoStickers
import io.github.prithirajn.readync.source.StickerPacks
import kotlinx.coroutines.launch

// Sticker packs: adding them (zip, folder, photos, free packs), taking them off, and sending them to the reader.

private fun plural(n: Int) = if (n == 1) "1 sticker" else "$n stickers"

/** A pack from a zip of pictures; the pack is named after the zip. */
internal fun AppViewModel.importStickerZip(uri: Uri, done: () -> Unit) {
    viewModelScope.launch {
        try {
            val n = io {
                val app = getApplication<Application>()
                val file = displayName(uri).orEmpty()
                val (title, pics) = app.contentResolver.openInputStream(uri)?.use { StickerPacks.fromPackZip(it) } ?: throw IllegalStateException("Couldn't read the file")
                // A WhatsApp pack (.wastickers) is named by its title.txt; its WebP stickers are made PNG for the reader.
                val pack = StickerPacks.safePack(title ?: file.substringBeforeLast('.').ifBlank { "pack" })
                val whatsApp = title != null || file.endsWith(".wastickers", ignoreCase = true)
                pack to pics.count { (name, b) -> StickerPacks.add(pack, name, if (whatsApp) stickerPng(b) ?: b else b) }
            }
            if (n.second == 0) notify("No stickers in that file", "It needs a zip of PNG, JPG or WebP pictures, or a WhatsApp .wastickers pack.", error = true)
            else notify("Pack \u201C${n.first}\u201D added", plural(n.second))
        } catch (e: Exception) {
            notify("Couldn't add the pack", e.message, error = true)
        }
        done()
    }
}

/** A pack from a folder of pictures (the folder's own pictures, not its subfolders'); named after the folder. */
internal fun AppViewModel.importStickerFolder(tree: Uri, done: () -> Unit) {
    viewModelScope.launch {
        try {
            val n = io {
                val cr = getApplication<Application>().contentResolver
                val root = android.provider.DocumentsContract.getTreeDocumentId(tree)
                val name = root.substringAfterLast('/').substringAfterLast(':').ifBlank { "pack" }
                val pack = StickerPacks.safePack(name)
                val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
                var added = 0
                cr.query(kids, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cur ->
                    while (cur.moveToNext() && added < StickerPacks.MAX_PICTURES) {
                        val file = cur.getString(1) ?: continue
                        if (!StickerPacks.isPicture(file) || cur.getLong(2) > StickerPacks.MAX_BYTES) continue
                        val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, cur.getString(0))
                        val b = runCatching { cr.openInputStream(doc)?.use { it.readBytes() } }.getOrNull() ?: continue
                        if (StickerPacks.add(pack, file, b)) added++
                    }
                }
                pack to added
            }
            if (n.second == 0) notify("No stickers in that folder", "It needs PNG, JPG or WebP pictures.", error = true)
            else notify("Pack \u201C${n.first}\u201D added", plural(n.second))
        } catch (e: Exception) {
            notify("Couldn't add the pack", e.message, error = true)
        }
        done()
    }
}

/** Your own pictures as stickers, in the pack "mine": made smaller, the middle kept square. */
internal fun AppViewModel.stickersFromPhotos(uris: List<Uri>, done: () -> Unit) {
    if (uris.isEmpty()) { done(); return }
    viewModelScope.launch {
        val n = io {
            val cr = getApplication<Application>().contentResolver
            var added = 0
            for ((i, u) in uris.take(StickerPacks.MAX_PICTURES).withIndex()) {
                val bytes = runCatching { cr.openInputStream(u)?.use { it.readBytes() } }.getOrNull() ?: continue
                val png = runCatching { squarePng(bytes, 320) }.getOrNull() ?: continue
                val name = displayName(u)?.substringBeforeLast('.') ?: "photo-${System.currentTimeMillis() / 1000}-$i"
                if (StickerPacks.add("mine", name, png)) added++
            }
            added
        }
        if (n == 0) notify("Couldn't make stickers from those pictures", error = true) else notify("Added to \u201Cmine\u201D", plural(n))
        done()
    }
}

/** The middle square of a picture, [size] across, as a PNG. */
private fun squarePng(bytes: ByteArray, size: Int): ByteArray? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
    val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val side = minOf(src.width, src.height)
    val crop = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    val out = android.graphics.Bitmap.createScaledBitmap(crop, minOf(size, side), minOf(size, side), true)
    return java.io.ByteArrayOutputStream().also { out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

private fun AppViewModel.displayName(uri: Uri): String? = runCatching {
    getApplication<Application>().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

/** A free pack's reactions, fetched once. */
internal fun AppViewModel.addFreeStickerPack(free: StickerPacks.Free, done: () -> Unit) {
    viewModelScope.launch {
        val n = io {
            var added = 0
            for ((code, name) in StickerPacks.REACTIONS) {
                val ref = free.id + "/" + name
                if (KoStickers.has(ref)) { added++; continue }
                val b = runCatching { io.github.prithirajn.readync.net.Http.bytes(free.url(code), maxBytes = StickerPacks.MAX_BYTES) }.getOrNull() ?: continue
                if (StickerPacks.add(free.id, name, b)) added++
            }
            added
        }
        if (n == 0) notify("Couldn't get ${free.title}", "Check your connection and try again.", error = true)
        else notify("${free.title} added", plural(n) + if (n < StickerPacks.REACTIONS.size) " (some didn't come; try again for the rest)" else "")
        done()
    }
}

internal fun AppViewModel.removeStickerPack(pack: String, done: () -> Unit) {
    viewModelScope.launch {
        io { StickerPacks.remove(pack) }
        notify("Pack \u201C$pack\u201D taken off this phone", "Highlights that used it show no sticker till it's back.")
        done()
    }
}

/** Puts a pack into KOnnotation's sticker folder on the reader, over SSH. */
internal fun AppViewModel.sendStickerPack(pack: String, done: (ok: Boolean, message: String) -> Unit) {
    val acct = store.snapshot.koSsh ?: return done(false, "Connect KOReader over SSH first.")
    viewModelScope.launch {
        try {
            val n = io {
                io.github.prithirajn.readync.source.KoSshClient(acct).connect().use { c ->
                    val d = io.github.prithirajn.readync.sync.KoSshSync.probe(c, acct.koDir)
                    val dir = StickerPacks.readerDir(d.koDir, pack)
                    var sent = 0
                    for ((name, f) in StickerPacks.files(pack)) {
                        c.write("$dir/$name", f.readBytes())
                        sent++
                    }
                    sent
                }
            }
            done(true, "Sent ${plural(n)} to the reader, into konnotation/figurinhas/${StickerPacks.safePack(pack)}. If KOnnotation doesn't list it yet, restart KOReader.")
        } catch (e: Exception) {
            done(false, e.message ?: "Couldn't reach the reader")
        }
    }
}


/** A sticker as a PNG at most 512 across (a WebP from WhatsApp or Telegram; an animated one's first frame). */
internal fun stickerPng(bytes: ByteArray): ByteArray? = runCatching {
    val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val k = minOf(1f, 512f / maxOf(src.width, src.height))
    val bmp = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true) else src
    java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}.getOrNull()

/** Where WhatsApp keeps the stickers you've saved, for the folder picker to open at. */
internal val WHATSAPP_STICKERS: Uri = Uri.parse(
    "content://com.android.externalstorage.documents/document/primary%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia%2FWhatsApp%20Stickers"
)

/**
 * WhatsApp's stickers folder (Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers: every
 * sticker you've received or saved, as WebP) as the pack "WhatsApp", made PNG for the reader.
 */
internal fun AppViewModel.importWhatsAppStickers(tree: Uri, done: () -> Unit) {
    viewModelScope.launch {
        try {
            val n = io {
                val cr = getApplication<Application>().contentResolver
                val root = android.provider.DocumentsContract.getTreeDocumentId(tree)
                val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
                var added = 0
                cr.query(kids, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cur ->
                    while (cur.moveToNext() && added < StickerPacks.MAX_PICTURES) {
                        val file = cur.getString(1) ?: continue
                        if (!StickerPacks.isPicture(file) || cur.getLong(2) > StickerPacks.MAX_BYTES) continue
                        val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, cur.getString(0))
                        val b = runCatching { cr.openInputStream(doc)?.use { it.readBytes() } }.getOrNull() ?: continue
                        val png = stickerPng(b) ?: continue
                        if (StickerPacks.add("WhatsApp", file, png)) added++
                    }
                }
                added
            }
            if (n == 0) notify("No stickers there", "Pick WhatsApp's \u201CWhatsApp Stickers\u201D folder (Android › media › com.whatsapp › WhatsApp › Media).", error = true)
            else notify("Pack \u201CWhatsApp\u201D added", plural(n))
        } catch (e: Exception) {
            notify("Couldn't add the stickers", e.message, error = true)
        }
        done()
    }
}

/** Your Telegram bot's token, kept on this phone only (it reads sticker packs, nothing else). */
internal const val TG_TOKEN = "stickers.tgToken"

/**
 * A Telegram sticker pack from its link (t.me/addstickers/NAME), through Telegram's Bot API with a
 * bot you made (@BotFather gives its token; Telegram has no other way to fetch a pack). Still
 * stickers come as they are; animated and video ones as their still picture. Made PNG for the reader.
 */
internal fun AppViewModel.addTelegramStickers(link: String, token: String, done: (Boolean) -> Unit) {
    viewModelScope.launch {
        try {
            val name = link.trim().substringAfter("addstickers/").substringBefore('?').substringBefore('/').trim()
            require(name.isNotBlank() && Regex("[A-Za-z0-9_]+").matches(name)) { "That isn't a sticker pack link (t.me/addstickers/…)" }
            val tok = token.trim()
            require(Regex("""\d+:[A-Za-z0-9_-]{30,}""").matches(tok)) { "That doesn't look like a bot token (numbers, a colon, then letters)" }
            setExtra(TG_TOKEN, tok)
            val (title, n) = io {
                fun get(url: String): ByteArray {
                    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    c.connectTimeout = 15_000; c.readTimeout = 30_000
                    try {
                        val code = c.responseCode
                        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
                        if (code !in 200..299) {
                            val why = runCatching { org.json.JSONObject(String(body)).optString("description") }.getOrNull().orEmpty()
                            throw IllegalStateException(if (code == 401) "Telegram didn't accept that bot token" else if (code == 400 && "STICKERSET_INVALID" in why) "Telegram has no pack called $name" else "Telegram answered $code ${why.take(80)}")
                        }
                        return body
                    } finally { c.disconnect() }
                }
                val api = "https://api.telegram.org/bot$tok"
                val set = org.json.JSONObject(String(get("$api/getStickerSet?name=$name"))).getJSONObject("result")
                val title = set.optString("title").ifBlank { name }
                val pack = StickerPacks.safePack(title)
                val stickers = set.optJSONArray("stickers") ?: org.json.JSONArray()
                var added = 0
                for (i in 0 until minOf(stickers.length(), StickerPacks.MAX_PICTURES)) {
                    val st = stickers.getJSONObject(i)
                    val moving = st.optBoolean("is_animated") || st.optBoolean("is_video")
                    val id = if (moving) (st.optJSONObject("thumbnail") ?: st.optJSONObject("thumb"))?.optString("file_id") else st.optString("file_id")
                    if (id.isNullOrBlank()) continue
                    val path = runCatching { org.json.JSONObject(String(get("$api/getFile?file_id=$id"))).getJSONObject("result").optString("file_path") }.getOrNull()
                    if (path.isNullOrBlank()) continue
                    val bytes = runCatching { get("https://api.telegram.org/file/bot$tok/$path") }.getOrNull() ?: continue
                    val png = stickerPng(bytes) ?: continue
                    if (StickerPacks.add(pack, "sticker-${(i + 1).toString().padStart(3, '0')}", png)) added++
                }
                pack to added
            }
            if (n == 0) { notify("No stickers came from that pack", error = true); done(false) }
            else { notify("Pack \u201C$title\u201D added", plural(n)); done(true) }
        } catch (e: Exception) {
            notify("Couldn't add the Telegram pack", e.message, error = true)
            done(false)
        }
    }
}
