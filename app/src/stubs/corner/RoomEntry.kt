package io.github.prithirajn.readync

import android.content.Context

/** Where Library's room button goes: the reading room. */
object RoomEntry {
    const val label = "Walk into your reading room"
    fun open(context: Context) = LibraryRoomActivity.open(context)
}
