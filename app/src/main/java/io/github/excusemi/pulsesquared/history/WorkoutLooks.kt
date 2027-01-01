package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.data.repository.Watches
import io.github.excusemi.pulsesquared.utils.AppForeground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * A look for workouts at the moment a person may look for one: the app comes to the front, or its Workouts page
 * opens. The watch says by itself when it holds workouts and those are read at the setup of a link and at every
 * health read; this look is for one it did not say. Each connected watch is asked when its last look ended over ten
 * minutes ago ([org.avmedia.gshockapi.io.WorkoutReadTrigger.OPENED_EVERY_MS]), as an automatic read: nothing shows
 * on a page but a workout it found. In the quiet night only the Workouts page a person opened looks ([opened] with
 * page), not the app coming to the front, on that page or another. Never while a wake-up rings, is due within a
 * minute or has its awake check open ([wakeUp]), nor again within those ten minutes of a look that started.
 */
object WorkoutLooks {
    /** Asks each watch with a link; how many started a look. A test seam. */
    @Volatile internal var look: (page: Boolean) -> Int = { page -> Watches.all().count { w -> runCatching { w.lookForWorkouts(page) }.getOrDefault(false) } }

    /** Why no look now because of the wake-up ([io.github.excusemi.pulsesquared.wakeup.WakeUpNear.why]); null: free. Set at the app's start. */
    @Volatile var wakeUp: () -> String? = { null }

    /** Monotonic ms. A test seam. */
    @Volatile internal var now: () -> Long = { System.nanoTime() / 1_000_000 }

    private val lastStarted = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE / 2)

    /** [page]: a person opened the Workouts page; else the app came to the front (on that page too). How many watches started a look. */
    fun opened(page: Boolean): Int {
        if (runCatching { wakeUp() }.getOrNull() != null) return 0
        val t = now()
        val last = lastStarted.get()
        if (t - last < org.avmedia.gshockapi.io.WorkoutReadTrigger.OPENED_EVERY_MS) return 0
        // Taken before the ask: two that come together (the page and the app's front) make one look.
        if (!lastStarted.compareAndSet(last, t)) return 0
        val started = runCatching { look(page) }.getOrDefault(0)
        if (started == 0) lastStarted.compareAndSet(t, last)
        return started
    }

    internal fun resetForTest() { lastStarted.set(Long.MIN_VALUE / 2); wakeUp = { null }; now = { System.nanoTime() / 1_000_000 } }

    fun install(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
        scope.launch { AppForeground.inFront.collect { front -> if (front) opened(page = false) } }
    }
}
