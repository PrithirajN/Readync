package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Demo
import io.github.prithirajn.readync.data.Store

/**
 * Saves tracker logins renewed while in use (see Session.renewed), wherever the app used them.
 * Sites like Goodreads hand back new cookies on nearly every answer: changes are gathered and
 * saved together a moment later, so a sync doesn't rewrite your data on every request.
 */
object SessionKeeper {
    private val lock = Any()
    /** The login saved before -> the newest one. */
    private val pending = LinkedHashMap<String, String>()
    /** A newer login -> the saved one it came from (renewed again before being saved). */
    private val from = HashMap<String, String>()
    private var queued = false
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "session-keeper").apply { isDaemon = true }
    }

    fun renewed(store: Store, was: String, now: String) {
        if (Demo.on) return
        synchronized(lock) {
            val orig = from.remove(was) ?: was
            pending[orig] = now
            from[now] = orig
            if (queued) return
            queued = true
        }
        timer.schedule({ runCatching { save(store) } }, 1500, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun save(store: Store) {
        val todo = synchronized(lock) {
            queued = false
            LinkedHashMap(pending).also { pending.clear(); from.clear() }
        }
        if (todo.isEmpty()) return
        store.update { st ->
            var services = st.services
            for ((orig, latest) in todo) {
                val id = services.entries.firstOrNull { it.value.linked && it.value.credential == orig }?.key ?: continue
                services = services + (id to services.getValue(id).copy(credential = latest))
            }
            if (services === st.services) st else st.copy(services = services)
        }
    }
}
