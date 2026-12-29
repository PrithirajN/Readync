package io.github.prithirajn.readync.source

import android.content.Context
import io.github.prithirajn.readync.trackers.LibraryBook

/** This edition doesn't include Kindle: the same shape, with nothing behind it (see KindleClient here). */
object KindleSent {
    const val SENT = "sent"
    fun books(@Suppress("UNUSED_PARAMETER") ctx: Context?, @Suppress("UNUSED_PARAMETER") asked: Boolean = false): List<LibraryBook> = emptyList()
    fun forget(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean = true
}
