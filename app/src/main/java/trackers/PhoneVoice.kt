package io.github.prithirajn.readync.trackers

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The phone's own offline voice reading a stretch of the book, for [VoiceMatch] (15 Dec). Only a
 * voice on the phone is used (nothing is sent anywhere, no voice is downloaded); with none for the
 * book's language there's simply no reading. Each sentence is read into a file in the cache, read
 * back as 16 kHz samples and the file deleted. Never on the main thread.
 */
class PhoneVoice private constructor(private val tts: TextToSpeech, private val dir: File) {

    /** [sentences] (book characters and text) read one after another: the samples and where each sentence is. */
    fun read(sentences: List<Triple<Int, Int, String>>, stop: () -> Boolean = { false }): Pair<ShortArray, List<VoiceMatch.Said>>? {
        val parts = ArrayList<ShortArray>(); val said = ArrayList<VoiceMatch.Said>()
        var at = 0
        for ((i, s) in sentences.withIndex()) {
            if (stop()) return null
            val pcm = say(s.third, "s$i") ?: continue
            parts += pcm; said += VoiceMatch.Said(at, at + pcm.size, s.first, s.second); at += pcm.size
        }
        if (at < VoiceMatch.RATE * 5) return null
        val all = ShortArray(at); var o = 0
        for (p in parts) { System.arraycopy(p, 0, all, o, p.size); o += p.size }
        return all to said
    }

    private fun say(text: String, id: String): ShortArray? {
        val f = File(dir, "$id.wav")
        val done = CountDownLatch(1)
        var ok = false
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { ok = true; done.countDown() }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { done.countDown() }
            override fun onError(utteranceId: String?, errorCode: Int) { done.countDown() }
        })
        if (tts.synthesizeToFile(text, null, f, id) != TextToSpeech.SUCCESS) return null
        if (!done.await(20, TimeUnit.SECONDS) || !ok) { f.delete(); return null }
        return try { wav16k(f) } finally { f.delete() }
    }

    fun close() {
        runCatching { tts.stop(); tts.shutdown() }
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        /**
         * The phone's offline voice for [language] (as the book gives it, e.g. "en"), started and ready;
         * null when the engine doesn't answer or has no offline voice for it. Blocking: never on the main thread.
         */
        fun open(context: Context, language: String?): PhoneVoice? {
            val ready = CountDownLatch(1)
            var status = TextToSpeech.ERROR
            var tts: TextToSpeech? = null
            Handler(Looper.getMainLooper()).post { tts = TextToSpeech(context.applicationContext) { s -> status = s; ready.countDown() } }
            if (!ready.await(15, TimeUnit.SECONDS) || status != TextToSpeech.SUCCESS) { runCatching { tts?.shutdown() }; return null }
            val t = tts ?: return null
            val want = Locale.forLanguageTag((language ?: "en").replace('_', '-'))
            val voice = pick(runCatching { t.voices }.getOrNull().orEmpty(), want)
            if (voice == null) { runCatching { t.shutdown() }; return null }
            t.voice = voice
            t.setSpeechRate(1.0f)
            val dir = File(context.cacheDir, "phone-voice").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            return PhoneVoice(t, dir)
        }

        /** An installed, offline voice for the language: the same country first, then the best quality. */
        internal fun pick(all: Collection<Voice>, want: Locale): Voice? =
            all.filter { v ->
                v.locale.language == want.language && !v.isNetworkConnectionRequired &&
                    v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
            }.sortedWith(compareBy<Voice>({ if (want.country.isNotEmpty() && it.locale.country == want.country) 0 else 1 }, { -it.quality }, { it.latency }))
                .firstOrNull()

        /** A WAV file's 16-bit samples, mono, at 16 kHz. */
        internal fun wav16k(f: File): ShortArray? = RandomAccessFile(f, "r").use { r ->
            val head = ByteArray(12); r.readFully(head)
            if (String(head, 0, 4) != "RIFF" || String(head, 8, 4) != "WAVE") return null
            var rate = 0; var channels = 1; var bits = 16
            var data: ByteArray? = null
            val b4 = ByteArray(4); val b8 = ByteArray(8)
            while (r.filePointer + 8 <= r.length()) {
                r.readFully(b8)
                val id = String(b8, 0, 4)
                val len = (b8[4].toInt() and 0xff) or ((b8[5].toInt() and 0xff) shl 8) or ((b8[6].toInt() and 0xff) shl 16) or ((b8[7].toInt() and 0xff) shl 24)
                val size = if (len < 0 || r.filePointer + len > r.length()) (r.length() - r.filePointer).toInt() else len
                when (id) {
                    "fmt " -> {
                        val fmt = ByteArray(size); r.readFully(fmt)
                        channels = (fmt[2].toInt() and 0xff) or ((fmt[3].toInt() and 0xff) shl 8)
                        rate = (fmt[4].toInt() and 0xff) or ((fmt[5].toInt() and 0xff) shl 8) or ((fmt[6].toInt() and 0xff) shl 16) or ((fmt[7].toInt() and 0xff) shl 24)
                        bits = (fmt[14].toInt() and 0xff) or ((fmt[15].toInt() and 0xff) shl 8)
                    }
                    "data" -> { data = ByteArray(size); r.readFully(data!!) }
                    else -> r.seek(r.filePointer + size)
                }
                if (size % 2 == 1 && r.filePointer < r.length()) r.seek(r.filePointer + 1)
                if (data != null && rate > 0) break
            }
            val d = data ?: return null
            if (bits != 16 || rate <= 0 || channels < 1) return null
            val frames = d.size / (2 * channels)
            val mono = DoubleArray(frames) { i ->
                var s = 0.0
                for (c in 0 until channels) { val o = (i * channels + c) * 2; s += ((d[o].toInt() and 0xff) or (d[o + 1].toInt() shl 8)).toShort().toDouble() }
                s / channels
            }
            if (rate == VoiceMatch.RATE) return ShortArray(frames) { mono[it].toInt().toShort() }
            val n = (frames.toLong() * VoiceMatch.RATE / rate).toInt()
            val step = rate.toDouble() / VoiceMatch.RATE
            ShortArray(n) { i ->
                val x = i * step; val k = x.toInt().coerceAtMost(frames - 1); val f2 = x - k
                val v = mono[k] * (1 - f2) + (if (k + 1 < frames) mono[k + 1] else mono[k]) * f2
                v.toInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }
}
