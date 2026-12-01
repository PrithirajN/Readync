package io.github.prithirajn.readync.sync

/**
 * Whether the app is on screen, for work started in the app itself (a sync you pulled for, the
 * Threads and price checks after it): once the app has been in the background a little while,
 * that work stops at its next step and a background job takes over. Android closes a background
 * app that keeps using the CPU outside a job ("excessive CPU", 29 Nov 02:10, twice), but lets a
 * job run.
 */
object AppVisibility {
    @Volatile private var backgroundSince = 0L

    /** Called once from the app's start: follows the whole app going to and from the background. */
    fun follow() {
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> backgroundSince = System.currentTimeMillis()
                androidx.lifecycle.Lifecycle.Event.ON_START -> backgroundSince = 0L
                else -> {}
            }
        })
    }

    /** True when the app has been in the background longer than [ms]. */
    fun awayFor(ms: Long): Boolean = backgroundSince != 0L && System.currentTimeMillis() - backgroundSince > ms
}
