package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Problem
import io.github.excusemi.pulsesquared.routine.model.ProblemKind
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineIds
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What a step is given. [silent]: an earlier routine of the same wake already alerted, this one goes in quietly.
 * [update]: the occurrence changed (a phone notification updated): the step replaces what it did, without an alert.
 * [sendOn]: an update with something new to tell, so what sends it on elsewhere runs again.
 */
data class StepContext(
    val routine: Routine,
    val run: String,
    val occurrence: Occurrence,
    val trigger: TriggerDef,
    val watch: String,
    val values: Map<String, String>,
    val silent: Boolean = false,
    val update: Boolean = false,
    val sendOn: Boolean = false,
    val causedBy: String? = null,
)

/** What a step did: [code] an English reason ("sent", "queued_for_link", "paused"), [message] the watch's id of it. */
data class StepOutcome(val ok: Boolean, val code: String, val message: Int? = null, val alerted: Boolean = false) {
    companion object {
        fun done(code: String = "done", message: Int? = null, alerted: Boolean = false) = StepOutcome(true, code, message, alerted)
        fun failed(code: String) = StepOutcome(false, code)
    }
}

/** The engine's world: the routines, the declarations, conditions, steps, the alarm and the log. Tests give their own. */
interface RoutineEnv {
    fun now(): Long
    fun routines(): List<Routine>
    val catalog: RoutineCatalog
    fun health(r: Routine): Health

    /** Whether condition [call] holds on [watch] now; null when unknown (it then does not hold a routine back). */
    fun holds(call: Call, watch: String): Boolean?

    /** When [call]'s value on [watch] next changes by the clock alone (a time window's edge); null when it does not. */
    fun nextEdge(call: Call, watch: String, now: Long): Long? = null

    /** The provider's own filter on a fire (an app chip's people and words); true by default. */
    fun accepts(r: Routine, trigger: TriggerDef, attrs: Map<String, List<String>>, values: Map<String, String>): Boolean = true

    suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome

    /** Takes what occurrence [o] put on the watch off it (its moment left the feed before its deadline). */
    suspend fun retract(o: Occurrence) {}

    /** The one alarm: wake the engine at [at] (null: nothing planned). */
    fun schedule(at: Long?)

    /**
     * An App log line, in English: ids and codes, the routine's own name ([routineName]) and a condition by its kind
     * ("At a place"), never its args (a place's name stays out of the uploaded log).
     */
    fun log(line: String)

    /** The English name of condition kind [key] ("At a place"), for the App log; null: the catalog's. */
    fun conditionKind(key: String): String? = null

    /** Routine [id]'s own name for the App log; null: none (its ids alone). */
    fun routineName(id: String): String? = null

    /** A run was recorded (the app emits its event). */
    fun recorded(r: Run) {}

    /** How deep in a chain of reactions the event [causedBy] is. */
    fun depth(causedBy: String?): Int = 0

    /**
     * False while the providers may still be registering (app start): a provider missing or off, or a declaration
     * gone, is then not yet known to be so, and no broken run is recorded for it.
     */
    fun providersReady(): Boolean = true
}

/**
 * Runs the routines: occurrences of their triggers fire once each, are held by a condition and wait or are skipped,
 * expire at their deadline, and run their steps in order. Every outcome is a [Run] record and one App log line with
 * ids and codes only. All calls are serial; the occurrence's claim makes a fire happen once even across processes.
 */
class RoutineEngine(private val env: RoutineEnv, val state: RoutineState) {
    private val lock = Mutex()
    private val recent = HashMap<String, ArrayDeque<Long>>()

    /** Fires of a trigger not declared yet while the providers register: fired again once they are ready. */
    private val early = ArrayList<Pair<String, Fire>>()

    /**
     * What the routines left when the last one went off: the [keys] of what has not ended yet (a notification on the
     * watch, one that waits for its link) and until when a message waits for its watch. Null while a routine is on.
     */
    private class Left(val keys: Set<String>, val queuedUntil: Long)
    private var left: Left? = null

    /** The runs the last process left ([cutOff]) were looked at. */
    private var started = false

    /** Nothing planned and nothing waits: a wake finds nothing to do. */
    private var nothingOpen = false

    /**
     * Whether a routine is on. With none, the first call after the last went off (or the app's start) closes what is
     * open; the calls after it read nothing.
     */
    private suspend fun needed(): Boolean {
        if (!started) { started = true; cutOff() }
        if (env.routines().any { it.on }) { left = null; return true }
        if (left == null) {
            early.clear()
            replanLocked()
            wakeLocked()
            val messages = state.messages(null, 500)
            left = Left(
                state.occurrences().filter { it.end == null }.map { it.source }.toSet() + messages.filter { it.outcome == WatchMessageRecord.MIRROR_LATER }.map { it.key },
                messages.filter { it.outcome == WatchMessageRecord.QUEUED }.maxOfOrNull { it.until } ?: 0,
            )
        }
        return false
    }

    /** Whether something of [key] (a phone notification) may still be open: always while a routine is on. */
    suspend fun mayBeOpen(key: String): Boolean = lock.withLock { needed() || key in left?.keys.orEmpty() }

    /** Whether a message may wait for its watch's next link: always while a routine is on. */
    suspend fun mayWaitForLink(): Boolean = lock.withLock { needed() || (left?.queuedUntil ?: 0) > env.now() }

    /** No routine that is on uses [trigger]'s feed any more: a later one starts from a new feed, not from this old one. */
    suspend fun forgetFeed(trigger: String) = lock.withLock { state.removeFeed(trigger) }

    /**
     * A MOMENT trigger's provider published its upcoming moments (replacing the ones before). [edit]: published for a
     * routine saved in the editor ([replan]).
     */
    suspend fun publish(trigger: String, moments: List<Moment>, edit: Boolean = false) = lock.withLock {
        state.putFeed(trigger, RoutinePlanner.encodeFeed(moments))
        replanAllLocked(edit)
    }

    /**
     * The routines or the providers changed: plan again and fire what is due (a routine turned on inside its late window).
     * [edit]: a routine was saved in the editor; one only unfinished then ([Health.unfinished]) is not recorded broken.
     */
    suspend fun replan(edit: Boolean = false) = lock.withLock { replanAllLocked(edit) }

    /**
     * The providers are registered: [mark] (refresh the registry, mark them ready) runs under the engine's lock, so no
     * pass judges with the registry before it and the readiness after it; then the routines are judged.
     */
    suspend fun providersReady(mark: () -> Unit) = lock.withLock {
        mark()
        replanAllLocked()
    }

    private suspend fun replanAllLocked(edit: Boolean = false) {
        if (!needed()) return
        replanLocked(edit)
        wakeLocked()
    }

    /** The alarm, the 15-min safety net, or a fact that changed: fire what is due, recheck what waits. */
    suspend fun wake() = lock.withLock { if (needed() && !nothingOpen) wakeLocked() }

    /** An EVENT happened, or a MIRROR began or changed. */
    suspend fun fire(trigger: String, f: Fire) = lock.withLock { if (needed()) fireLocked(trigger, f) }

    private suspend fun fireLocked(trigger: String, f: Fire, schedule: Boolean = true) {
        val def = env.catalog.trigger(trigger) ?: run {
            if (!ready() && early.size < EARLY_MAX) early += trigger to f
            if (schedule) scheduleLocked()
            return
        }
        // No routine that is on starts on it, and nothing waits that it could end.
        if (nothingOpen && env.routines().none { it.on && it.trigger.key == trigger }) return
        val now = env.now()
        endWaiting(trigger, f, now)
        val batch = Batch()
        for (r in env.routines()) {
            if (!r.on || r.trigger.key != trigger) continue
            if (f.watch != null && !r.isFor(f.watch)) continue
            if (!RoutinePlanner.matches(def, r.trigger, f.attrs)) continue
            if (!runCatching { env.accepts(r, def, f.attrs, f.values) }.getOrDefault(true)) continue
            val health = env.health(r)
            // Broken only until the providers are registered: kept as it is, judged by the replan once they are.
            val hold = early(health)
            if (health is Health.Broken && !hold) { broken(r, health, f.watch ?: r.watch, now); continue }
            val watch = r.watch
            if (def.shape == Shape.MIRROR) {
                val before = state.occurrences(r.id).filter { it.source == f.key && it.watch == watch && it.end == null && it.state != OccState.CANCELLED }
                    .maxByOrNull { it.instant }
                if (before != null) {
                    val news = if (f.news != News.FIRST) f.news else if (told(before, f)) News.SAME else News.NEW
                    when (before.state) {
                        OccState.FIRED -> if (news != News.NEW) {
                            val o = before.copy(values = f.values, changedAt = now)
                            if (hold) state.put(o) else update(r, def, o, f, sendOn = news == News.SOON && take(r.id, now))
                            continue
                        }
                        OccState.PENDING, OccState.WAITING -> {
                            val o = before.copy(values = f.values, deadline = f.until ?: before.deadline)
                            state.put(o)
                            if (!hold) process(o, def, batch, f.causedBy)
                            continue
                        }
                        // Skipped or expired: a new post of the same notification (a chat's next message) is judged
                        // again once the conditions hold; while they still do not, or when nothing of it changed, it
                        // is dropped without a record (a progress notification's updates add no rows).
                        else -> if (news == News.SAME || heldBy(r, watch, waiting = false) != null) continue
                    }
                    // News under the same key: judged and run as a new one. The same occurrence, so what a step put on
                    // the watch for it is replaced. One that asks for no alert goes in silently.
                    val again = before.copy(state = OccState.PENDING, values = f.values, fireAt = f.at, deadline = f.until, run = null, causedBy = f.causedBy, changedAt = now)
                    state.put(again)
                    if (!hold) process(again, def, if (news == News.QUIET) Batch().apply { alerted = true } else batch, f.causedBy)
                    continue
                }
            }
            val deadline = f.until ?: if (def.shape == Shape.MIRROR) null else f.at + EVENT_WAIT_MS
            val o = Occurrence(r.id, watch, trigger, f.key, f.at, 0, f.at, deadline, OccState.PENDING, f.values, causedBy = f.causedBy, changedAt = now, firedBy = f.watch)
            if (state.occurrence(o.id) != null) continue
            state.put(o)
            if (!hold) process(o, def, batch, f.causedBy)
        }
        if (schedule) scheduleLocked()
    }

    /**
     * "Do it later" ends as soon as what started it no longer holds: a fire of [trigger] expires the waiting
     * occurrences of the routines whose trigger it ends ([TriggerDef.endedBy]: left ends arrived, at the same place).
     * The start's own limit (12 h) stays the outer one.
     */
    private fun endWaiting(trigger: String, f: Fire, now: Long) {
        val waiting = state.occurrences(states = setOf(OccState.WAITING))
        if (waiting.isEmpty()) return
        val routines = env.routines().associateBy { it.id }
        for (o in waiting) {
            val def = env.catalog.trigger(o.trigger) ?: continue
            if (def.endedBy != trigger || def.shape != Shape.EVENT) continue
            val r = routines[o.routine] ?: continue
            if (r.trigger.key != o.trigger || (f.watch != null && !r.isFor(f.watch))) continue
            // Another watch's opposite fire ends nothing: a sync watch letting go does not end the kept watch's wait.
            if (o.firedBy != null && f.watch != null && !o.firedBy.equals(f.watch, ignoreCase = true)) continue
            val attrs = def.endedByFlip?.let { flip ->
                f.attrs + (flip to f.attrs[flip].orEmpty().map { v -> if (v == FLIP_ON) FLIP_OFF else if (v == FLIP_OFF) FLIP_ON else v })
            } ?: f.attrs
            if (!RoutinePlanner.matches(def, r.trigger, attrs)) continue
            if (state.claim(o.id, setOf(OccState.WAITING), o.copy(state = OccState.EXPIRED, changedAt = now))) record(o, RunEnd.EXPIRED, null, "ended", now)
        }
    }

    /** A MIRROR's object is gone (the notification removed), or an EVENT's thing ended: what waits for it stops. */
    suspend fun end(trigger: String, key: String): Unit = lock.withLock {
        if (!needed() && key !in left?.keys.orEmpty()) return
        early.removeAll { it.first == trigger && it.second.key == key }
        val now = env.now()
        for (o in state.occurrences().filter { it.trigger == trigger && it.source == key && it.end == null }) {
            when {
                o.state == OccState.WAITING -> {
                    val gone = o.copy(state = OccState.EXPIRED, end = now, changedAt = now)
                    if (state.claim(o.id, setOf(OccState.WAITING), gone)) record(o, RunEnd.EXPIRED, null, "ended", now)
                }
                o.state == OccState.PENDING -> state.claim(o.id, setOf(OccState.PENDING), o.copy(state = OccState.CANCELLED, end = now, changedAt = now))
                else -> state.put(o.copy(end = now))
            }
        }
        scheduleLocked()
    }

    private suspend fun replanLocked(edit: Boolean = false) {
        val now = env.now()
        val routines = env.routines()
        val healthy = HashMap<String, Boolean>()
        for (r in routines) {
            val h = env.health(r)
            // Broken only until the providers are registered: planned as it was, its open occurrences kept.
            healthy[r.id] = h !is Health.Broken || early(h)
            // A save in the editor leaves a routine unfinished between steps (no value picked, no step yet): not recorded
            // then; any other plan (a publish, the providers, the safety net) records it.
            if (r.on && h is Health.Broken && !(edit && h.unfinished)) broken(r, h, r.watch, now)
            if (r.on && (h is Health.Ok || h is Health.Degraded)) worksAgain(r)
        }
        val feeds = state.feeds().mapValues { RoutinePlanner.decodeFeed(it.value) }
        val plan = RoutinePlanner.plan(routines, env.catalog::trigger, { healthy[it.id] == true }, feeds, state.occurrences(), now)
        state.delete(plan.delete)
        plan.put.forEach(state::put)
        plan.cancel.forEach { o -> state.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.CANCELLED, changedAt = now)) }
        for (o in plan.retract) {
            if (!state.claim(o.id, setOf(OccState.FIRED), o.copy(state = OccState.CANCELLED, end = now, changedAt = now))) continue
            env.log("Routine ${o.routine}${who(o.routine)}: occurrence ${o.id} left its feed, its message comes off the watch")
            runCatching { env.retract(o) }.onFailure { if (it is CancellationException) throw it }
        }
        state.prune(now)
    }

    private suspend fun wakeLocked() {
        // The fires kept while the providers registered, once they are ready (by the replan, the retry or the grace).
        if (early.isNotEmpty() && ready()) {
            val kept = early.toList()
            early.clear()
            kept.forEach { (trigger, f) -> fireLocked(trigger, f, schedule = false) }
        }
        val now = env.now()
        val batch = Batch()
        val open = state.occurrences(states = setOf(OccState.PENDING, OccState.WAITING)).sortedWith(compareBy({ it.fireAt }, { it.instant }))
        for (o in open) {
            if (o.state == OccState.PENDING && o.fireAt > now) continue
            val def = env.catalog.trigger(o.trigger)
            if (def == null) {
                if (!ready()) continue
                state.claim(o.id, setOf(o.state), o.copy(state = OccState.CANCELLED, changedAt = now))
                continue
            }
            // Due while the phone could not run it, and now past its late window: missed, once.
            if (o.state == OccState.PENDING && o.deadline != null && now > o.deadline) {
                if (state.claim(o.id, setOf(OccState.PENDING), o.copy(state = OccState.MISSED, changedAt = now))) record(o, RunEnd.MISSED, null, "late", now)
                continue
            }
            process(o, def, batch, o.causedBy)
        }
        scheduleLocked()
    }

    /** The occurrences that fire in one go: the first to alert buzzes, the rest go in silently. */
    private class Batch { var alerted = false }

    private suspend fun process(o: Occurrence, def: TriggerDef, batch: Batch, causedBy: String?) {
        val now = env.now()
        val r = env.routines().firstOrNull { it.id == o.routine }
        if (r == null || !r.on || r.trigger.key != o.trigger) {
            state.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.CANCELLED, changedAt = now))
            return
        }
        val health = env.health(r)
        if (health is Health.Broken) {
            if (early(health)) return
            state.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.CANCELLED, changedAt = now))
            broken(r, health, o.watch, now)
            return
        }
        if (env.depth(causedBy) + 1 > MAX_DEPTH) {
            if (state.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.SKIPPED, changedAt = now))) record(o, RunEnd.TOO_DEEP, null, "chain", now)
            return
        }
        val held = heldBy(r, o.watch, waiting = o.state == OccState.WAITING)
        if (held != null) {
            val part = Part.Condition(held.index)
            val why = "condition:${held.value.call.key}"
            val label = conditionWords(held.value)
            val otherwise = r.otherwise ?: def.defaultOtherwise
            val waitUntil = waitDeadline(o, otherwise)
            when {
                otherwise is Otherwise.Wait && (waitUntil == null || now <= waitUntil) -> {
                    if (o.state == OccState.PENDING &&
                        state.claim(o.id, setOf(OccState.PENDING), o.copy(state = OccState.WAITING, changedAt = now))) record(o, RunEnd.HELD, part, why, now, label = label)
                }
                o.state == OccState.WAITING -> {
                    if (state.claim(o.id, setOf(OccState.WAITING), o.copy(state = OccState.EXPIRED, changedAt = now))) record(o, RunEnd.EXPIRED, part, why, now, label = label)
                }
                else -> if (state.claim(o.id, setOf(OccState.PENDING), o.copy(state = OccState.SKIPPED, changedAt = now))) record(o, RunEnd.SKIPPED, part, why, now, label = label)
            }
            return
        }
        // Past its wait (the phone could not run at its deadline): expired, never fired late, now that nothing holds it back.
        if (o.state == OccState.WAITING) {
            val until = waitDeadline(o, r.otherwise ?: def.defaultOtherwise)
            if (until != null && now > until) {
                if (state.claim(o.id, setOf(OccState.WAITING), o.copy(state = OccState.EXPIRED, changedAt = now))) record(o, RunEnd.EXPIRED, null, "late", now)
                return
            }
        }
        if (def.shape != Shape.MIRROR && !take(r.id, now)) {
            if (state.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.SKIPPED, changedAt = now))) record(o, RunEnd.RATE, null, "rate", now)
            return
        }
        val runId = RoutineIds.run()
        // Kept until it is recorded: a process that ends in between leaves it for the next one ([cutOff]).
        // Not for a forwarded phone notification: it is handed on in one go, and a busy chat would write each time.
        val keep = def.shape != Shape.MIRROR
        if (keep) running(runId, o.id, emptyList())
        // The claim: only the one that moves it to FIRED runs the steps, and it is marked before the first step.
        if (!state.claim(o.id, setOf(OccState.PENDING, OccState.WAITING), o.copy(state = OccState.FIRED, run = runId, changedAt = now))) {
            if (keep) state.putValue(RUNNING + runId, null)
            return
        }
        val steps = runSteps(r, def, o, runId, StepContext(r, runId, o, def, o.watch, o.values, silent = batch.alerted, causedBy = causedBy), batch)
        val failed = steps.firstOrNull { it.ok == false }
        record(o, if (failed == null) RunEnd.FIRED else RunEnd.FAILED_STEP, failed?.let { Part.Step(it.step) }, failed?.code.orEmpty(), now, runId, steps)
        if (keep) state.putValue(RUNNING + runId, null)
    }

    /** Run [id] of [occurrence] goes on, with the steps it did so far. */
    private fun running(id: String, occurrence: String, done: List<StepRecord>) = state.putValue(RUNNING + id, JsonObject().apply {
        addProperty("occurrence", occurrence)
        add("steps", JsonArray().apply {
            done.forEach { s -> add(JsonObject().apply { addProperty("step", s.step); s.ok?.let { addProperty("ok", it) }; addProperty("code", s.code) }) }
        })
    }.toString())

    /**
     * The runs that were going on when the last process ended are recorded as cut off, never run again (a message may
     * have gone out): the steps done, the one it was at as not known, the rest as not run. One not claimed yet is still
     * open and runs as any other.
     */
    private fun cutOff() {
        for ((key, json) in state.values(RUNNING)) {
            val id = key.removePrefix(RUNNING)
            runCatching {
                val kept = JsonParser.parseString(json).asJsonObject
                val o = state.occurrence(kept.get("occurrence").asString)?.takeIf { it.state == OccState.FIRED && it.run == id } ?: return@runCatching
                if (state.run(id) != null) return@runCatching
                val done = kept.getAsJsonArray("steps").map { it.asJsonObject }.map { StepRecord(it.get("step").asString, it.get("ok")?.asBoolean, it.get("code").asString) }
                val left = env.routines().firstOrNull { it.id == o.routine }?.steps.orEmpty().filter { s -> done.none { it.step == s.id } }
                val rest = left.mapIndexed { i, s -> StepRecord(s.id, null, if (i == 0) RunEnd.CUT_OFF.code else "not_run") }
                record(o, RunEnd.CUT_OFF, null, "", o.changedAt, id, done + rest)
            }
            state.putValue(key, null)
        }
    }

    /**
     * The first condition of [r] that does not hold on [watch], null when all do. An unknown one does not hold a new
     * occurrence back; one that waits ([waiting]) keeps waiting on it (a weather fact gone stale before its refresh).
     */
    private fun heldBy(r: Routine, watch: String, waiting: Boolean): IndexedValue<ConditionCall>? = r.conditions.withIndex().firstOrNull { (_, c) ->
        val h = runCatching { env.holds(c.call, watch) }.getOrNull() ?: return@firstOrNull waiting
        if (c.not) h else !h
    }

    /**
     * The first post known of [f]'s key is what [before] told already: the same title and text, its time not after [before]'s
     * last change. So after a restart of the phone the notifications that come back alert nothing.
     */
    private fun told(before: Occurrence, f: Fire): Boolean =
        listOf("title", "text").all { before.values[it] == f.values[it] } && f.time <= before.changedAt

    /** [sendOn]: at most [PER_MINUTE] of a routine a minute, as its events. */
    private suspend fun update(r: Routine, def: TriggerDef, o: Occurrence, f: Fire, sendOn: Boolean) {
        state.put(o)
        val ctx = StepContext(r, o.run ?: RoutineIds.run(), o, def, o.watch, o.values, silent = true, update = true, sendOn = sendOn, causedBy = f.causedBy)
        runSteps(r, def, o, ctx.run, ctx, Batch().apply { alerted = true }, log = sendOn)
    }

    private suspend fun runSteps(r: Routine, def: TriggerDef, o: Occurrence, runId: String, ctx0: StepContext, batch: Batch, log: Boolean = true): List<StepRecord> {
        val out = mutableListOf<StepRecord>()
        var stopped = false
        for (s in r.steps) {
            if (stopped) { out += StepRecord(s.id, null, "not_run"); continue }
            val sd = env.catalog.step(s.call.key)
            val missing = sd != null && RoutineHealth.missing(s.call, sd.params)
            // Said by the run itself, not again by each silent update of it.
            if (missing && ctx0.update) continue
            val res = when {
                sd == null -> StepOutcome.failed("step_gone")
                // Nothing to do it with: left out and named, the other steps run.
                missing -> StepOutcome.failed(NOT_FILLED_IN)
                else -> try {
                    env.step(s, sd, ctx0.copy(silent = batch.alerted))
                } catch (e: CancellationException) { throw e } catch (e: Throwable) { StepOutcome.failed("thrown:" + e.javaClass.simpleName) }
            }
            if (res.alerted) batch.alerted = true
            out += StepRecord(s.id, res.ok, res.code, res.message)
            if (log) env.log("Routine ${r.id} $runId${who(r.id)} step ${s.id} ${stepWords(s.call.key, r.trigger.key)}: ${if (res.ok) "done" else "failed"}, ${res.code}")
            if (!res.ok && s.stopOnFail) stopped = true
            // A silent update is no run of its own.
            if (!ctx0.update && def.shape != Shape.MIRROR) running(runId, o.id, out)
        }
        return out
    }

    private fun waitDeadline(o: Occurrence, otherwise: Otherwise): Long? {
        val max = (otherwise as? Otherwise.Wait)?.maxMinutes?.let { (if (o.state == OccState.WAITING) o.changedAt else env.now()) + it * RoutinePlanner.MIN }
        return listOfNotNull(o.deadline, max).minOrNull()
    }

    private fun broken(r: Routine, h: Health, watch: String, now: Long) {
        // At start a provider not registered yet looks missing: judged once the providers are there.
        if (h.problems.any(::startOrder) && !ready()) return
        val why = h.problems.joinToString(",") { it.code }
        val last = state.runs(r.id, 1).firstOrNull()
        if (last?.end == RunEnd.BROKEN && last.why == why) return
        val run = Run(RoutineIds.run(), r.id, watch, now, "", RunEnd.BROKEN, h.problems.firstOrNull()?.part, why)
        state.addRun(run)
        env.log("Routine ${r.id} ${run.id}${who(r.id)}: broken ($why)")
        runCatching { env.recorded(run) }
    }

    private fun ready(): Boolean = runCatching { env.providersReady() }.getOrDefault(true)

    /** Broken only by what the providers' registration decides, while they may still be registering. */
    private fun early(h: Health): Boolean = h is Health.Broken && h.problems.any(::startOrder) &&
        // A step not filled in holds back no other, so it decides nothing here.
        h.problems.all { startOrder(it) || it.part is Part.Step && it.kind == ProblemKind.PARAM_MISSING } && !ready()

    /** Its last run was [RunEnd.BROKEN] and it is healthy now: said once per broken run (kept in [state]). */
    private fun worksAgain(r: Routine) {
        val last = state.runs(r.id, 1).firstOrNull()?.takeIf { it.end == RunEnd.BROKEN } ?: return
        val key = HEALED + r.id
        if (state.values(key)[key] == last.id) return
        state.putValue(key, last.id)
        env.log("Routine ${r.id}: works again")
    }

    private fun record(o: Occurrence, end: RunEnd, part: Part?, why: String, now: Long, id: String = RoutineIds.run(), steps: List<StepRecord> = emptyList(), label: String? = null) {
        val run = Run(id, o.routine, o.watch, now, o.id, end, part, why, steps, o.values)
        state.addRun(run)
        val where = when (part) {
            is Part.Condition -> " (condition ${part.index + 1}: ${label ?: why.removePrefix("condition:")})"
            is Part.Step -> " (step ${part.id}: $why)"
            else -> if (why.isNotEmpty()) " ($why)" else ""
        }
        val tail = if (end == RunEnd.FIRED) ", ${steps.size} step(s)" else ""
        env.log("Routine ${o.routine} $id${who(o.routine)}: ${end.code}$where$tail, occurrence ${o.id}")
        runCatching { env.recorded(run) }
    }

    /** Routine [id]'s name after its ids in a log line (the ids stay: the log's links to the routine use them). */
    private fun who(id: String): String = named(runCatching { env.routineName(id) }.getOrNull())

    /** A condition in a log line: its kind's name ("At a place"), never its args; its key without a name. */
    private fun conditionWords(c: ConditionCall): String =
        (io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.LOG_NAMES[c.call.key]
            ?: runCatching { env.conditionKind(c.call.key) }.getOrNull() ?: env.catalog.condition(c.call.key)?.name)
            ?.takeIf { it.isNotBlank() }?.let { if (c.not) "not: $it" else it } ?: c.call.key

    /** A step in a log line: its name in a routine on [trigger], else its key. */
    private fun stepWords(key: String, trigger: String): String = env.catalog.step(key)?.on(trigger)?.name?.takeIf { it.isNotBlank() } ?: key

    private fun scheduleLocked() {
        val now = env.now()
        val routines by lazy { env.routines().associateBy { it.id } }
        // One held while the providers register (its trigger not declared yet, its routine broken only until then) is
        // judged by the replan once they are, not by an alarm that would wake at once again and again.
        val notReady = !ready()
        fun held(o: Occurrence): Boolean = notReady && (env.catalog.trigger(o.trigger) == null || routines[o.routine]?.let { early(env.health(it)) } == true)
        val all = state.occurrences(states = setOf(OccState.PENDING, OccState.WAITING))
        nothingOpen = all.isEmpty() && early.isEmpty()
        val open = all.filterNot(::held)
        // Something held: woken again soon (in Doze nothing else may wake us), until the providers are ready.
        val retry = if (notReady && (open.size < all.size || early.isNotEmpty())) now + HELD_RETRY_MS else null
        val times = listOfNotNull(retry) + open.mapNotNull { o ->
            when (o.state) {
                OccState.PENDING -> o.fireAt
                else -> {
                    val r = routines[o.routine]
                    val otherwise = r?.otherwise ?: env.catalog.trigger(o.trigger)?.defaultOtherwise ?: Otherwise.Skip
                    val edges = r?.conditions?.mapNotNull { c -> runCatching { env.nextEdge(c.call, o.watch, now) }.getOrNull() }.orEmpty()
                    (edges + listOfNotNull(waitDeadline(o, otherwise)?.plus(1))).minOrNull()
                }
            }
        }
        env.schedule(times.minOrNull()?.coerceAtLeast(now))
    }

    @Synchronized private fun take(id: String, now: Long): Boolean {
        val q = recent.getOrPut(id) { ArrayDeque() }
        while (q.isNotEmpty() && q.first() < now - 60_000) q.removeFirst()
        if (q.size >= PER_MINUTE) return false
        q.addLast(now)
        return true
    }

    companion object {
        const val PER_MINUTE = 6
        const val MAX_DEPTH = 5

        /** The code of a step left out because a required value is empty (its words: StepFail.NOT_FILLED_IN). */
        const val NOT_FILLED_IN = "failed:not_filled_in"

        /** The problems that depend on the providers being registered ([RoutineEnv.providersReady]). */
        private val START_ORDER = setOf(ProblemKind.PROVIDER_MISSING, ProblemKind.PROVIDER_OFF, ProblemKind.SPEC_GONE)

        /** A start-order problem: [START_ORDER], or a plugin's calendar gone (listed only while its plugin runs). */
        private fun startOrder(p: Problem): Boolean = p.kind in START_ORDER ||
            p.kind == ProblemKind.REF_GONE && p.ref?.kind == RefKinds.CALENDAR && p.ref.id.let { it.startsWith("plugin:") || it.startsWith("js:") }

        /** While something is held for the providers, the engine is woken at least this often. */
        const val HELD_RETRY_MS = 30_000L

        /** At most this many early fires kept. */
        private const val EARLY_MAX = 200

        /** The broken run whose end was logged ([worksAgain]), by routine. */
        private const val HEALED = "healed:"

        /** A run that goes on, by its id ([running]). */
        private const val RUNNING = "running:"

        /** A routine's name after its ids: " (\"Rain soon\")", nothing without one. Pure. */
        fun named(name: String?): String = name?.trim()?.takeIf { it.isNotEmpty() }?.let { " (\"$it\")" } ?: ""

        /** An EVENT without its own deadline waits at most this long for its conditions. */
        const val EVENT_WAIT_MS = 12 * 3_600_000L

        /** The on and off of a param an ending fire has the other way round ([TriggerDef.endedByFlip]). */
        private const val FLIP_ON = "on"
        private const val FLIP_OFF = "off"
    }
}
