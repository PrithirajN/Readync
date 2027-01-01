package io.github.prithirajn.readync.sync

/**
 * Whose cover a book shows (30 Dec: covers picked by hand went back to the source's own). One you choose
 * is noted as yours, and the store keeps it whatever a source reports ([io.github.prithirajn.readync.data.Store]).
 */
object Covers {
    /** Extras: the cover you chose for a book. */
    const val MINE = "cover.mine."
    /** Extras: the cover its source last gave for a book (its hash). */
    private const val SAID = "cover.said."

    /**
     * The cover for a book its source reports with [theirs], while it shows [here]. The source's is taken
     * when it's a new one there; a source repeating itself doesn't undo a cover changed here. What it
     * said is noted in [notes]; [extras] holds what was noted before.
     */
    fun reported(document: String, here: String?, theirs: String?, extras: Map<String, String>, notes: MutableMap<String, String>): String? {
        if (theirs == null) return here
        val said = theirs.hashCode().toString()
        val before = extras[SAID + document]
        if (before != said) notes[SAID + document] = said
        return if (here == null || here == theirs || before != null && before != said) theirs else here
    }
}
