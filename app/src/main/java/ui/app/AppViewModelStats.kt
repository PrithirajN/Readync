package io.github.prithirajn.readync.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** A day you mean to finish a book by (or none), for its forecast on Stats. */
internal fun AppViewModel.setFinishBy(document: String, day: java.time.LocalDate?) {
    viewModelScope.launch {
        io { store.update { s -> s.copy(extras = if (day == null) s.extras - "finishBy:$document" else s.extras + ("finishBy:$document" to day.toEpochDay().toString())) } }
    }
}

/** The stamps you've been shown on Stats, so a new one is celebrated once. */
internal fun AppViewModel.markStampsSeen(ids: Collection<String>) {
    viewModelScope.launch {
        io { store.update { s ->
            val had = s.extras["stamps.seen"]?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty()
            s.copy(extras = s.extras + ("stamps.seen" to (had + ids).sorted().joinToString(",")))
        } }
    }
}

/** Shows the sample library in place of yours (nothing is saved or sent while it's up). */
internal fun AppViewModel.startSample() {
    viewModelScope.launch { val s = io { io.github.prithirajn.readync.data.SampleLibrary.build() }; store.startDemo(s) }
}

/** Back to your own library. */
internal fun AppViewModel.endSample() { store.endDemo() }

/** One small value kept with the library (card dismissals and the like); null removes it. */
internal fun AppViewModel.setExtra(key: String, value: String?) {
    viewModelScope.launch { io { store.update { s -> s.copy(extras = if (value == null) s.extras - key else s.extras + (key to value)) } } }
}
