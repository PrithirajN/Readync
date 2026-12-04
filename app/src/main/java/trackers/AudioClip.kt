package io.github.prithirajn.readync.trackers

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.RandomAccessFile

/**
 * A stretch of an audiobook, decoded on the phone (4 Dec): only the part asked for is fetched
 * (the player seeks with range requests), turned into 16 kHz mono sound for finding pauses and
 * for the on-device model to listen to. Nothing is kept.
 */
object AudioClip {
    const val RATE = 16_000

    /** [length] seconds of the file at [url] from [from] seconds in, sent with [headers]; null when it can't be read. */
    fun read(url: String, headers: Map<String, String>, from: Double, length: Double): ShortArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(url, headers)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val startUs = (from.coerceAtLeast(0.0) * 1_000_000).toLong()
            val endUs = startUs + (length * 1_000_000).toLong()
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(mime).apply { configure(format, null, null, 0); start() }
            val info = MediaCodec.BufferInfo()
            var outRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val out = ShortArrayBuilder(((length + 1) * RATE).toInt())
            var inputDone = false
            // Resampling to 16 kHz: the next output sample, as a frame index at the source's rate from the clip's start.
            var next = 0.0
            val deadline = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0 || ex.sampleTime > endUs + 500_000) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    codec.outputFormat.let { f -> outRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                } else if (o >= 0) {
                    if (info.size > 0 && info.presentationTimeUs + 2_000_000 >= startUs) {
                        val sb = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = info.size / 2 / channels
                        val step = outRate.toDouble() / RATE
                        val first = (info.presentationTimeUs - startUs) * outRate / 1_000_000.0
                        // Silence where the decoder skipped ahead, so times stay true.
                        while (next < first) { out.add(0); next += step }
                        while (next < first + frames) {
                            val f = (next - first).toInt()
                            if (f >= 0) {
                                var sum = 0
                                for (c in 0 until channels) sum += sb.get(f * channels + c)
                                out.add((sum / channels).toShort())
                            }
                            next += step
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || out.size >= (length * RATE).toInt()) break
                }
            }
            return out.toArray().takeIf { it.size > RATE * 5 }?.let { if (it.size > (length * RATE).toInt()) it.copyOf((length * RATE).toInt()) else it }
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ex.release() }
        }
    }

    /** [pcm] (16 kHz mono) from [from] to [to] seconds, as a WAV file. */
    fun wav(pcm: ShortArray, from: Double, to: Double, file: File): File {
        val a = (from * RATE).toInt().coerceIn(0, pcm.size); val b = (to * RATE).toInt().coerceIn(a, pcm.size)
        val bytes = (b - a) * 2
        RandomAccessFile(file, "rw").use { f ->
            f.setLength(0)
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVE".toByteArray()).put("fmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(bytes)
            f.write(h.array())
            val body = java.nio.ByteBuffer.allocate(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in a until b) body.putShort(pcm[i])
            f.write(body.array())
        }
        return file
    }

    private class ShortArrayBuilder(cap: Int) {
        private var a = ShortArray(maxOf(cap, 1024))
        var size = 0; private set
        fun add(v: Short) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
        fun toArray(): ShortArray = a.copyOf(size)
    }
}
