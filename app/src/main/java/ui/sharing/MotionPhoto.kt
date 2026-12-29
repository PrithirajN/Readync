package io.github.prithirajn.readync.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A quote as a photo, or as a motion photo: the still at the moment everything has settled, with
 * the video inside it. A motion photo is the format Pixel, Samsung and Google Photos use (a JPEG
 * whose XMP says a video follows it, the MP4 appended after the picture): galleries show it as a
 * photo that plays when you press it; anything that doesn't know the format just sees the photo.
 */
object MotionPhoto {
    /** The still frame of [scene] at [at] seconds, full size. */
    fun still(scene: QuoteVideo.Frames, at: Float): Bitmap =
        Bitmap.createBitmap(scene.w, scene.h, Bitmap.Config.ARGB_8888).also { scene.draw(Canvas(it), at) }

    /** The XMP that marks a JPEG as a motion photo with [videoLength] bytes of MP4 after it, shown from [stillUs]. */
    internal fun xmp(videoLength: Long, stillUs: Long): String = """<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Readync">
<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
<rdf:Description rdf:about=""
 xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
 xmlns:Container="http://ns.google.com/photos/1.0/container/"
 xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
 GCamera:MotionPhoto="1" GCamera:MotionPhotoVersion="1" GCamera:MotionPhotoPresentationTimestampUs="$stillUs"
 GCamera:MicroVideo="1" GCamera:MicroVideoVersion="1" GCamera:MicroVideoOffset="$videoLength" GCamera:MicroVideoPresentationTimestampUs="$stillUs">
<Container:Directory><rdf:Seq>
<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="0" Item:Padding="0"/></rdf:li>
<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="$videoLength" Item:Padding="0"/></rdf:li>
</rdf:Seq></Container:Directory>
</rdf:Description>
</rdf:RDF>
</x:xmpmeta>"""

    /** [jpeg] with the XMP segment (APP1) put right after its start-of-image marker. */
    internal fun withXmp(jpeg: ByteArray, xmp: String): ByteArray {
        require(jpeg.size > 2 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) { "not a JPEG" }
        val ns = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
        val body = xmp.toByteArray(Charsets.UTF_8)
        val len = 2 + ns.size + body.size
        require(len <= 0xFFFF) { "XMP too long" }
        val out = ByteArrayOutputStream(jpeg.size + len + 2)
        out.write(jpeg, 0, 2)
        out.write(0xFF); out.write(0xE1); out.write(len shr 8); out.write(len and 0xFF)
        out.write(ns); out.write(body)
        out.write(jpeg, 2, jpeg.size - 2)
        return out.toByteArray()
    }

    /** The photo alone, as a JPEG in the cache. */
    fun photo(context: Context, still: Bitmap): File {
        val f = File(File(context.cacheDir, "shares").apply { mkdirs() }, "quote-${System.currentTimeMillis()}.jpg")
        f.outputStream().use { still.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        return f
    }

    /** The motion photo: [still] as the picture, [video] inside it, shown from [stillAt] seconds. In the cache. */
    fun make(context: Context, still: Bitmap, video: File, stillAt: Float): File {
        val jpeg = ByteArrayOutputStream().also { still.compress(Bitmap.CompressFormat.JPEG, 94, it) }.toByteArray()
        val mp4 = video.readBytes()
        val stillUs = (stillAt * 1_000_000L).toLong()
        val head = withXmp(jpeg, xmp(mp4.size.toLong(), stillUs))
        // ".MP.jpg", as Pixel names them, so galleries that go by the name know it too.
        val f = File(File(context.cacheDir, "shares").apply { mkdirs() }, "Readync_${System.currentTimeMillis()}.MP.jpg")
        f.outputStream().use { it.write(head); it.write(mp4) }
        return f
    }

    /** Into Pictures/Readync. False on Android 9 and older (where that needs a permission). */
    fun save(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/" + io.github.prithirajn.readync.Edition.name)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val cr = context.contentResolver
        val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        cr.openOutputStream(uri)?.use { o -> file.inputStream().use { it.copyTo(o) } } ?: return false
        cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return true
    }

    fun share(context: Context, file: File, text: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".pages", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            clipData = android.content.ClipData.newRawUri("Quote", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share photo").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
