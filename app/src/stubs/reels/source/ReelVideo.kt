package io.github.prithirajn.readync.source

import android.content.Context
import java.io.File

/** A post's picture ([video]) and sound ([audio]). */
data class Clip(val video: File?, val audio: File?)

/** Downloading a post's video to read it (pro only): not in this edition. */
object ReelVideo {
    const val available = false
    fun download(context: Context, url: String, progress: (String) -> Unit): Clip? = null
    fun clean(context: Context) {}
    fun stop() {}
}
