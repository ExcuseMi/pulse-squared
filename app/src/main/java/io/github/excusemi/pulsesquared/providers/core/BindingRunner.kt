package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.Events
import kotlin.coroutines.cancellation.CancellationException

/** What one step did: [ok] null when it did not run (an earlier step failed and stopped the run). [text]: its result or why. */
data class StepRecord(val action: String, val name: String, val ok: Boolean?, val text: String)

/** How a run ended. */
enum class RunEnd(val log: String) {
    RAN("ran"),
    WHEN("skipped by its rule"),
    TOO_DEEP("dropped: a chain of more than ${Events.MAX_DEPTH} reactions"),
    REFUSED("refused"),
    RATE("skipped: more than ${BindingRunner.PER_MINUTE} runs a minute"),
    PAUSED("paused for the night"),
}

/** One run of a binding, kept as its last run (Remote help, the binding page). Never a message's text. */
data class BindingRun(
    val at: Long,
    val trigger: String,
    val watch: String,
    val end: RunEnd,
    val detail: String = "",
    val steps: List<StepRecord> = emptyList(),
)

/**
 * What a step's action is given: the binding, the watch it is about, the trigger in words and the event that fired it.
 * [values]: what the trigger carried (a provider trigger's fields), the `{name}` placeholders of the actions' texts.
 */
data class RunContext(val binding: Binding, val watch: String, val trigger: String, val causedBy: String?, val values: Map<String, String> = emptyMap())

/** A step's result: [ok], and [text] (what it did, or why it failed). */
data class StepResult(val ok: Boolean, val text: String) {
    companion object {
        fun done(text: String = "done") = StepResult(true, text)
        fun failed(why: String) = StepResult(false, why)

        /** The most of a plugin's own result text a step keeps (the log, the binding's last run). */
        const val TEXT_MAX = 80

        /** A step that threw [t]: its class name only (a message can hold a URL or a value), as AppLog.failure does. */
        fun thrown(t: Throwable) = failed(t.javaClass.simpleName)

        /** A plugin's own result: its text cut to [TEXT_MAX], else [empty]. */
        fun plugin(ok: Boolean, text: String?, empty: String = if (ok) "done" else "failed") =
            StepResult(ok, text.orEmpty().trim().take(TEXT_MAX).ifBlank { empty })
    }
}

/** The world of the runner: the rule, the actions, the log. Tests give their own. */
interface BindingEnv {
    fun now(): Long

    /** The binding's "When" rule on [watch]: holds, and in words ("rule holds", "rule: asleep"). */
    fun gate(b: Binding, watch: String): Pair<Boolean, String>

    fun action(key: String): ActionRef?

    /** Runs one step; an exception is a failure. */
    suspend fun run(step: ActionStep, ref: ActionRef, ctx: RunContext): StepResult

    fun log(line: String)

    fun save(b: Binding, run: BindingRun) {}

    /** Routines are paused on [watch] now (the quiet night, until the night is read): a trigger runs nothing. */
    fun paused(watch: String): Boolean = false
}

/**
 * Runs the bindings: an event that fires a binding's trigger, on a watch the
 * binding is for, runs its actions in order once its "When" rule holds. Each step is logged with its result; a failed
 * step stops the run only when it says so ([OnFail.STOP]). An event deeper than [Events.MAX_DEPTH] in a chain of
 * reactions runs nothing, and one binding runs at most [PER_MINUTE] times a minute (a loop through another system).
 * A binding with nothing on the watch is refused unless it is phone-only ([BindingRules.phoneOnly]); a phone-only one
 * runs during the quiet night too. Pure apart from [env].
 */
class BindingRunner(private val env: BindingEnv) {
    private val recent = HashMap<String, ArrayDeque<Long>>()

    /** The bindings of [all] that [e] fires on [watch]; the watch button's own list runs elsewhere. */
    fun matching(all: List<Binding>, e: Event, watch: String): List<Binding> =
        all.filter { it.on && it.id != Binding.BUTTON && it.isFor(watch) && it.trigger.matches(e) }

    /**
     * Every binding [e] fires, one after the other. [watch]: the watch [e] is about (its own, else the connected one).
     * [values]: what the trigger carried, for the actions' placeholders.
     */
    suspend fun onEvent(all: List<Binding>, e: Event, watch: String, values: Map<String, String> = emptyMap(), triggerText: (Binding) -> String): List<BindingRun> =
        matching(all, e, watch).map { b -> run(b, watch, triggerText(b), e.id, e.depth, values) }

    /** Runs [b] for [watch]; [depth] of the event that fired it; [values] what its trigger carried. */
    suspend fun run(b: Binding, watch: String, trigger: String, causedBy: String?, depth: Int, values: Map<String, String> = emptyMap()): BindingRun {
        val label = "Automations: \"$trigger\"" + (if (watch.isNotBlank()) " [$watch]" else "")
        fun end(run: BindingRun): BindingRun {
            env.log("$label: ${run.end.log}" + run.detail.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty())
            runCatching { env.save(b, run) }
            return run
        }
        val now = env.now()
        if (depth + 1 > Events.MAX_DEPTH) return end(BindingRun(now, trigger, watch, RunEnd.TOO_DEEP))
        // The quiet night: its trigger is skipped, not kept for later; said once per routine until routines resume. A
        // phone-only routine runs: it does nothing on the watch (a message step then does not buzz the watch, see LiveBindings).
        if (!BindingRules.phoneOnly(b) { env.action(it)?.spec } && runCatching { env.paused(watch) }.getOrDefault(false)) {
            if (pausedSaid.add(b.id)) env.log("Routine \"$trigger\": paused for the night" + if (watch.isNotBlank()) " [$watch]" else "")
            return BindingRun(now, trigger, watch, RunEnd.PAUSED)
        }
        pausedSaid.remove(b.id)
        BindingRules.problem(b) { env.action(it)?.spec }?.let { return end(BindingRun(now, trigger, watch, RunEnd.REFUSED, BindingRules.words(it))) }
        if (!take(b.id, now)) return end(BindingRun(now, trigger, watch, RunEnd.RATE))
        val (open, why) = runCatching { env.gate(b, watch) }.getOrElse { true to "rule not read, runs" }
        if (!open) return end(BindingRun(now, trigger, watch, RunEnd.WHEN, why))
        env.log("$label: $why, ${b.actions.size} action(s)")
        val ctx = RunContext(b, watch, trigger, causedBy, values)
        val steps = mutableListOf<StepRecord>()
        var stopped = false
        b.actions.forEachIndexed { i, step ->
            val ref = env.action(step.action)
            val name = ref?.spec?.name ?: step.action
            if (stopped) {
                steps += StepRecord(step.action, name, null, "not run: an earlier step failed")
                env.log("$label step ${i + 1} $name: not run, an earlier step failed")
                return@forEachIndexed
            }
            val r = when {
                ref == null -> StepResult.failed("this action is not there any more")
                ref.provider.state != ProviderState.ON -> StepResult.failed("${ref.provider.name} is off")
                else -> try { env.run(step, ref, ctx) } catch (e: CancellationException) { throw e } catch (e: Throwable) { StepResult.thrown(e) }
            }
            steps += StepRecord(step.action, name, r.ok, r.text)
            env.log("$label step ${i + 1} $name: " + (if (r.ok) "done" else "failed") + r.text.takeIf { it.isNotBlank() && it != "done" }?.let { ", $it" }.orEmpty())
            if (!r.ok && step.onFail == OnFail.STOP) stopped = true
        }
        val failed = steps.count { it.ok == false }
        return end(BindingRun(now, trigger, watch, RunEnd.RAN, if (failed == 0) "all ${steps.size} done" else "$failed of ${steps.size} failed", steps))
    }

    /** The routines said paused, until one runs again. */
    private val pausedSaid: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    @Synchronized private fun take(id: String, now: Long): Boolean {
        val q = recent.getOrPut(id) { ArrayDeque() }
        while (q.isNotEmpty() && q.first() < now - 60_000) q.removeFirst()
        if (q.size >= PER_MINUTE) return false
        q.addLast(now)
        return true
    }

    companion object {
        const val PER_MINUTE = 6
    }
}
