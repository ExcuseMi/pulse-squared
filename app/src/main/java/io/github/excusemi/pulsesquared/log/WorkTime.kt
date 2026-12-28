package io.github.excusemi.pulsesquared.log

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * The processor time of a part of the app, whatever threads its coroutines run on: all coroutine work shares the same
 * threads, so the threads alone ([CpuLine]) do not say which part worked. In a scope's or a withContext's context it
 * counts for [label] what runs in it, the coroutines started from there too; a part inside another one counts for itself
 * only. The cost is two reads of the thread's own clock each time a coroutine goes on or waits; nothing is written.
 * [label] is always a fixed text of the app, never a name a person chose.
 */
class WorkTime(private val label: String) : AbstractCoroutineContextElement(Key), ThreadContextElement<WorkTime.Part?> {
    companion object Key : CoroutineContext.Key<WorkTime> {
        private val used = ConcurrentHashMap<String, AtomicLong>()

        /** The part that runs on this thread now. */
        private val running = ThreadLocal<Part?>()

        /** This thread's processor time (ns); a test seam. */
        @Volatile internal var clock: () -> Long = { runCatching { android.os.Debug.threadCpuTimeNanos() }.getOrDefault(0L) }

        /** The time of each part since the app started, in ms. */
        fun all(): Map<String, Long> = used.mapValues { it.value.get() / 1_000_000 }

        internal fun resetForTest() = used.clear()
    }

    /** A part on a thread, counted up to [since] of the thread's clock. */
    class Part internal constructor(private val label: String, private var since: Long) {
        internal fun count(now: Long) {
            if (now > since) used.getOrPut(label) { AtomicLong() }.addAndGet(now - since)
            since = now
        }

        internal fun goOn(now: Long) { since = now }
    }

    override fun updateThreadContext(context: CoroutineContext): Part? {
        val now = clock()
        val outer = running.get()
        outer?.count(now)
        running.set(Part(label, now))
        return outer
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: Part?) {
        val now = clock()
        running.get()?.count(now)
        oldState?.goOn(now)
        running.set(oldState)
    }
}
