package io.github.prithirajn.readync.ui

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * Frames to an MP4 (H.264), for Wrapped's videos (4 Dec): each frame, a picture of the scene as it
 * animates, is drawn onto the encoder's surface as it comes, so nothing piles up in memory. Times
 * are the frames' real ones, so the video plays at the speed the story did.
 */
internal class SceneVideo(val file: File, srcW: Int, srcH: Int) {
    /** 720 wide (even sizes, as encoders want), the scene's own shape. */
    val w = 720
    val h = ((720f * srcH / srcW).toInt() / 16) * 16
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var started = false
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val surface: android.view.Surface

    init {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 5_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = codec.createInputSurface()
        codec.start()
    }

    fun frame(bmp: Bitmap) {
        val c = if (Build.VERSION.SDK_INT >= 23) surface.lockHardwareCanvas() else surface.lockCanvas(null)
        c.drawColor(android.graphics.Color.rgb(0x1A, 0x12, 0x16))
        c.drawBitmap(bmp, null, Rect(0, 0, w, h), paint)
        surface.unlockCanvasAndPost(c)
        drain(false)
    }

    fun finish(): File {
        runCatching { codec.signalEndOfInputStream() }
        drain(true)
        runCatching { codec.stop() }; runCatching { codec.release() }; runCatching { surface.release() }
        if (started) runCatching { muxer.stop() }
        runCatching { muxer.release() }
        return file
    }

    fun abandon() { runCatching { finish() }; file.delete() }

    private fun drain(end: Boolean) {
        val until = System.currentTimeMillis() + if (end) 3000 else 0
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!end || System.currentTimeMillis() > until) return }
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true }
                i >= 0 -> {
                    val buf = codec.getOutputBuffer(i)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started && buf != null) { buf.position(info.offset); buf.limit(info.offset + info.size); muxer.writeSampleData(track, buf, info) }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    companion object {
        fun cacheFile(context: Context, name: String): File {
            val dir = File(context.cacheDir, "shares").apply { mkdirs() }
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
            return File(dir, "$name-${System.currentTimeMillis()}.mp4")
        }

        /** Into Movies/Readync, where the gallery shows it. */
        fun save(context: Context, f: File): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, f.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/" + io.github.prithirajn.readync.Edition.name)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val cr = context.contentResolver
            val uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            cr.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: return false
            cr.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            return true
        }

        fun share(context: Context, f: File, text: String) {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".pages", f)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, text)
                clipData = ClipData.newRawUri("Wrapped", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share your Wrapped").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
