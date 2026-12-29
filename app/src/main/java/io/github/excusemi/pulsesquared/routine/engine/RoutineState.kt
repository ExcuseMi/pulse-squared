package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.Routine

/**
 * The routines' runtime state: occurrences, run records, watch messages and the published feeds. Never exported;
 * deleting it loses no setting. [claim] is the one way an occurrence leaves an open state, so two wakes at once fire it
 * once.
 */
interface RoutineState {
    fun occurrence(id: String): Occurrence?
    fun occurrences(routine: String? = null, states: Set<OccState>? = null): List<Occurrence>

    /** Writes [o] as it is (insert or replace by id). */
    fun put(o: Occurrence)

    /** Moves [id] from one of [from] to [o]'s state and fields, atomically; false when it was not in one of [from]. */
    fun claim(id: String, from: Set<OccState>, o: Occurrence): Boolean

    fun delete(ids: Collection<String>)

    fun addRun(r: Run)
    fun runs(routine: String? = null, limit: Int = 200): List<Run>
    fun run(id: String): Run?

    fun addMessage(m: WatchMessageRecord)
    fun messages(watch: String? = null, limit: Int = 100): List<WatchMessageRecord>

    /** Messages kept for [watch]'s next link ([WatchMessageRecord.QUEUED]) and not over at [now], oldest first. */
    fun queued(watch: String, now: Long): List<WatchMessageRecord> =
        messages(watch, 500).filter { it.outcome == WatchMessageRecord.QUEUED && it.until > now }.sortedBy { it.sentAt }

    /** The message [key] on [watch] went out (or was dropped): its outcome and the watch's id of it. Only one that is [from] now. */
    fun setOutcome(key: String, watch: String, outcome: String, id: Int, from: String = WatchMessageRecord.QUEUED)

    /**
     * The forwarded phone notification [key] that waited for a link ([WatchMessageRecord.MIRROR_LATER]) of [watch] (or of
     * any watch; null: whichever) ended as [outcome].
     */
    fun mirrored(key: String, watch: String?, outcome: String) =
        messages(null, 500).filter { it.key == key && it.outcome == WatchMessageRecord.MIRROR_LATER }.map { it.watch }.distinct()
            .filter { watch == null || it == watch || it == Routine.ALL }
            .forEach { setOutcome(key, it, outcome, 0, from = WatchMessageRecord.MIRROR_LATER) }

    /** A MOMENT trigger's last published feed, as JSON (the planner reads it again when a routine changes). */
    fun putFeed(trigger: String, json: String)
    fun removeFeed(trigger: String)
    fun feed(trigger: String): String?
    fun feeds(): Map<String, String>

    /**
     * What the plugins said that must outlast a restart, by key: their typed facts ("fact:<key>") and the options of
     * their dynamic params ("options:<path>"); and the engine's own ("healed:<routine>", "running:<run>"). [json] null removes it.
     */
    fun putValue(key: String, json: String?)
    fun values(prefix: String): Map<String, String>

    /** Drops what is old: occurrences [OCC_KEEP_MS] past their deadline, runs and messages past their keep. */
    fun prune(now: Long)

    companion object {
        const val OCC_KEEP_MS = 14 * 24 * 3_600_000L
        const val RUN_KEEP_MS = 30 * 24 * 3_600_000L
        const val RUNS_PER_ROUTINE = 200
        const val MESSAGE_KEEP_MS = 14 * 24 * 3_600_000L
    }
}

/** The state in memory: tests, and the app before its database opens. */
class MemoryRoutineState : RoutineState {
    private val occ = LinkedHashMap<String, Occurrence>()
    private val runs = ArrayList<Run>()
    private val messages = ArrayList<WatchMessageRecord>()
    private val feeds = HashMap<String, String>()
    private val kv = HashMap<String, String>()

    @Synchronized override fun occurrence(id: String) = occ[id]
    @Synchronized override fun occurrences(routine: String?, states: Set<OccState>?) =
        occ.values.filter { (routine == null || it.routine == routine) && (states == null || it.state in states) }
    @Synchronized override fun put(o: Occurrence) { occ[o.id] = o }
    @Synchronized override fun claim(id: String, from: Set<OccState>, o: Occurrence): Boolean {
        val cur = occ[id] ?: return false
        if (cur.state !in from) return false
        occ[id] = o
        return true
    }
    @Synchronized override fun delete(ids: Collection<String>) { ids.forEach { occ.remove(it) } }
    @Synchronized override fun addRun(r: Run) { runs += r }
    @Synchronized override fun runs(routine: String?, limit: Int) = runs.asReversed().filter { routine == null || it.routine == routine }.sortedByDescending { it.at }.take(limit)
    @Synchronized override fun run(id: String) = runs.firstOrNull { it.id == id }
    @Synchronized override fun addMessage(m: WatchMessageRecord) { messages += m }
    @Synchronized override fun messages(watch: String?, limit: Int) = messages.asReversed().filter { watch == null || it.watch == watch }.sortedByDescending { it.sentAt }.take(limit)
    @Synchronized override fun setOutcome(key: String, watch: String, outcome: String, id: Int, from: String) {
        messages.replaceAll { if (it.key == key && it.watch == watch && it.outcome == from) it.copy(outcome = outcome, id = id) else it }
    }
    @Synchronized override fun putFeed(trigger: String, json: String) { feeds[trigger] = json }
    @Synchronized override fun removeFeed(trigger: String) { feeds.remove(trigger) }
    @Synchronized override fun feed(trigger: String) = feeds[trigger]
    @Synchronized override fun feeds(): Map<String, String> = HashMap(feeds)
    @Synchronized override fun putValue(key: String, json: String?) { if (json == null) kv.remove(key) else kv[key] = json }
    @Synchronized override fun values(prefix: String): Map<String, String> = kv.filterKeys { it.startsWith(prefix) }
    @Synchronized override fun prune(now: Long) {
        occ.values.removeAll { !it.state.open && maxOf(it.deadline ?: 0, it.instant) + RoutineState.OCC_KEEP_MS < now }
        runs.removeAll { it.at + RoutineState.RUN_KEEP_MS < now }
        val keep = runs.groupBy { it.routine }.values.flatMap { l -> l.sortedByDescending { it.at }.take(RoutineState.RUNS_PER_ROUTINE) }.toSet()
        runs.retainAll(keep)
        messages.removeAll { it.sentAt + RoutineState.MESSAGE_KEEP_MS < now }
    }
}
