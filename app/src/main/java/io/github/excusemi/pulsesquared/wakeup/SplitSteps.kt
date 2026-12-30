package io.github.excusemi.pulsesquared.wakeup

/**
 * The watch's steps in the awake check when a walk falls on both sides of a read: the two planned reads around the
 * question cut a stretch in two that one read of the 4 min reads covers whole, and each part alone may be too few.
 * The parts of one watch are added up, each once, when all their steps came after the stop (the read before them began
 * after it too) and they span at most [SPAN_MS]. A few stray steps over a longer time stay too few. One read's own
 * steps count as they always did.
 */
class SplitSteps {
    /** The steps [n] a read found, made between the end of the read before it ([from]) and its own end. */
    private data class Part(val from: Long, val n: Long)
    private data class Read(val started: Long, val done: Long)

    private var stop: Long? = null
    private val last = mutableMapOf<String, Read>()
    private val parts = mutableMapOf<String, List<Part>>()

    /**
     * A read of [watch] from [started] to [done] found [added] new steps; [stopped]: when the alarm of the awake check
     * was stopped, null outside it. The steps to judge: [added], or more with the parts before it.
     */
    fun read(watch: String, started: Long, done: Long, added: Long, stopped: Long?): Long {
        if (stopped != stop) { stop = stopped; last.clear(); parts.clear() }
        if (stopped == null) return added
        val before = last.put(watch, Read(started, done)) ?: return added
        // Also a phone clock set back: nothing is added up over it.
        if (before.started < stopped || done < before.done) { parts.remove(watch); return added }
        val kept = (parts[watch].orEmpty() + Part(before.done, added)).filter { it.n > 0 && done - it.from <= SPAN_MS }
        parts[watch] = kept
        return maxOf(added, kept.sumOf { it.n })
    }

    /** The steps so far gave a sign: they count no second time. */
    fun used() = parts.clear()

    companion object {
        /** What one of the 4 min reads covers at most: its period, the minute until the next look, and the read itself. */
        const val SPAN_MS = io.github.excusemi.pulsesquared.ui.health.WakeWindowReads.MS + 60_000L + 30_000L
    }
}
