package io.github.excusemi.pulsesquared.watchbutton

import kotlin.coroutines.cancellation.CancellationException

/** One thing a press of the watch button does. */
sealed interface ButtonStep {
    /** How the step is stored. */
    val key: String

    /** Rings this phone ([io.github.excusemi.pulsesquared.ui.actions.PhoneFinder]). */
    data object Ring : ButtonStep { override val key = "ring" }

    /** Saves the phone's position as a waypoint ([io.github.excusemi.pulsesquared.waypoints.WaypointSaver]); only when added. */
    data object Waypoint : ButtonStep { override val key = "waypoint" }

    /** Media keys to the playing media app, like a headset's buttons ([MediaKeys]); only when added. */
    data object PlayPause : ButtonStep { override val key = "media_play_pause" }
    data object NextTrack : ButtonStep { override val key = "media_next" }
    data object PreviousTrack : ButtonStep { override val key = "media_previous" }

    /** Turns the phone's flashlight on or off ([Torch]); only when added. */
    data object Flashlight : ButtonStep { override val key = "flashlight" }

    /** Opens the camera screen, or takes the photo while it is open ([io.github.excusemi.pulsesquared.photo.ButtonCamera]); only when added. */
    data object Photo : ButtonStep { override val key = "photo" }

    /** An app plugin that takes the press (Home Assistant, Tasker): the press goes to it alone. */
    data class Plugin(val id: String) : ButtonStep { override val key = "$PLUGIN$id" }

    /** A JS plugin (a user plugin) that takes the press: it gets it as its step, in its place in the list. */
    data class UserPlugin(val id: String) : ButtonStep { override val key = "$USER$id" }

    /**
     * One of the providers' actions (buzz the watch, a message, a Home Assistant scene ...) with the person's field
     * values: the watch button is the first binding, so its list takes every action a binding does.
     */
    data class Action(val step: io.github.excusemi.pulsesquared.providers.core.ActionStep) : ButtonStep {
        override val key: String get() = ACTION + encode(step)
    }

    companion object {
        private const val PLUGIN = "plugin:"
        private const val USER = "js:"
        private const val ACTION = "act "

        /** The app's own steps, in the order they are offered; all but the ring are never in the list by themselves. */
        val OWN: List<ButtonStep> get() = listOf(Ring, Waypoint, PlayPause, NextTrack, PreviousTrack, Flashlight, Photo)

        /** "<action key>?<field>=<value>&...", URL encoded, with "!stop" when a failure stops the press: one line. */
        private fun encode(a: io.github.excusemi.pulsesquared.providers.core.ActionStep): String {
            fun e(t: String) = java.net.URLEncoder.encode(t, "UTF-8")
            return e(a.action) + (if (a.params.isEmpty()) "" else "?" + a.params.entries.joinToString("&") { (k, v) -> e(k) + "=" + e(v) }) +
                if (a.onFail == io.github.excusemi.pulsesquared.providers.core.OnFail.STOP) "!stop" else ""
        }

        private fun decodeAction(t: String): io.github.excusemi.pulsesquared.providers.core.ActionStep? = runCatching {
            fun d(x: String) = java.net.URLDecoder.decode(x, "UTF-8")
            val stop = t.endsWith("!stop")
            val body = t.removeSuffix("!stop")
            val action = d(body.substringBefore('?')).takeIf { '/' in it } ?: return null
            val params = body.substringAfter('?', "").split('&').filter { '=' in it }.associate { d(it.substringBefore('=')) to d(it.substringAfter('=')) }
            io.github.excusemi.pulsesquared.providers.core.ActionStep(action, params,
                if (stop) io.github.excusemi.pulsesquared.providers.core.OnFail.STOP else io.github.excusemi.pulsesquared.providers.core.OnFail.CONTINUE)
        }.getOrNull()

        fun of(key: String): ButtonStep? = when {
            key.startsWith(ACTION) -> decodeAction(key.removePrefix(ACTION))?.let(::Action)
            else -> OWN.firstOrNull { it.key == key } ?: other(key)
        }

        private fun other(key: String): ButtonStep? = when {
            key.startsWith(PLUGIN) && key.length > PLUGIN.length -> Plugin(key.removePrefix(PLUGIN))
            key.startsWith(USER) && key.length > USER.length -> UserPlugin(key.removePrefix(USER))
            else -> null
        }
    }
}

/**
 * The ordered list of what one press does, per watch. [removed] are the app plugins the person took out: an app plugin
 * that takes the press and was never taken out joins at the end, so one turned on later works without a visit here. A
 * JS plugin ([ButtonStep.UserPlugin]) never joins by itself: it is added by hand.
 * [pressPlugins] are the app plugins, [jsPlugins] the JS plugins that are on and take the press. Pure.
 */
data class ButtonPlan(val steps: List<ButtonStep> = listOf(ButtonStep.Ring), val removed: Set<String> = emptySet()) {

    /** The steps that run now: the stored ones whose plugin takes the press, then the new app plugins. */
    fun resolve(pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): List<ButtonStep> {
        val kept = steps.filter { (it !is ButtonStep.Plugin || it.id in pressPlugins) && (it !is ButtonStep.UserPlugin || it.id in jsPlugins) }
        val added = pressPlugins.filter { id -> id !in removed && kept.none { it is ButtonStep.Plugin && it.id == id } }.map { ButtonStep.Plugin(it) }
        return kept + added
    }

    /** What can be added: the app's own steps ([ButtonStep.OWN]) not in the list, and the plugins (app, then JS) that take the press and are not in it. */
    fun addable(pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): List<ButtonStep> {
        val now = resolve(pressPlugins, jsPlugins)
        return (ButtonStep.OWN + pressPlugins.map { ButtonStep.Plugin(it) } + jsPlugins.map { ButtonStep.UserPlugin(it) }).filter { it !in now }
    }

    /** The list as shown ([resolve]) with [step] at the end. */
    fun add(step: ButtonStep, pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): ButtonPlan {
        val now = resolve(pressPlugins, jsPlugins)
        if (step in now) return this
        // The shown list is written down (plugins that joined by themselves too), so every place stays where it is shown.
        return ButtonPlan(now + step + steps.filter { it !in now && it != step }, if (step is ButtonStep.Plugin) removed - step.id else removed)
    }

    /** The list as shown ([resolve]) with [step] first ("Find my phone" chosen on the page). */
    fun addFirst(step: ButtonStep, pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): ButtonPlan {
        val added = add(step, pressPlugins, jsPlugins)
        val now = added.resolve(pressPlugins, jsPlugins)
        return added.copy(steps = listOf(step) + now.filter { it != step } + added.steps.filter { it !in now && it != step })
    }

    fun remove(step: ButtonStep, pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): ButtonPlan {
        val now = resolve(pressPlugins, jsPlugins)
        return ButtonPlan(now.filter { it != step } + steps.filter { it !in now && it != step },
            if (step is ButtonStep.Plugin) removed + step.id else removed)
    }

    /** [step] one place up ([by] -1) or down ([by] +1) in the list as shown. */
    fun move(step: ButtonStep, by: Int, pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): ButtonPlan {
        val now = resolve(pressPlugins, jsPlugins).toMutableList()
        val i = now.indexOf(step)
        val j = i + by
        if (i < 0 || j !in now.indices) return this
        now.add(j, now.removeAt(i))
        return copy(steps = now + steps.filter { it !in now })
    }

    /** The list as shown ([resolve]) with [old] replaced by [new] in its place (an action's fields changed). */
    fun replace(old: ButtonStep, new: ButtonStep, pressPlugins: List<String>, jsPlugins: List<String> = emptyList()): ButtonPlan {
        val now = resolve(pressPlugins, jsPlugins)
        val i = now.indexOf(old)
        if (i < 0 || (new != old && new in now)) return this
        return copy(steps = now.toMutableList().apply { set(i, new) } + steps.filter { it !in now })
    }

    /** One line per step, then `-id` per removed plugin. */
    fun encode(): String = (steps.map { it.key } + removed.sorted().map { "-$it" }).joinToString("\n")

    companion object {
        /** The list stored as [encode]; null (never set) is the ring alone. */
        fun decode(text: String?): ButtonPlan {
            if (text == null) return ButtonPlan()
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            return ButtonPlan(
                lines.filter { !it.startsWith("-") }.mapNotNull(ButtonStep::of).distinct(),
                lines.filter { it.startsWith("-") }.map { it.removePrefix("-") }.toSet(),
            )
        }
    }
}

/** What holds the button now: the plugin [id] until [until] (ms of the clock). */
data class ButtonHeld(val id: String, val until: Long) {
    fun encode(): String = "$until $id"

    companion object {
        fun decode(text: String?): ButtonHeld? {
            val t = text?.trim().orEmpty()
            val until = t.substringBefore(' ').toLongOrNull() ?: return null
            return t.substringAfter(' ', "").takeIf { it.isNotBlank() }?.let { ButtonHeld(it, until) }
        }
    }
}

/** Where a hold is kept, so it outlives the app's process: the plugin and its end time as one text ([ButtonHeld.encode]); null: none. */
interface HoldMemory {
    fun load(): String?
    fun save(text: String?)
}

/**
 * The button held by one plugin at a time, for a time. Pure: the clock is passed in. With a [memory] the hold is kept
 * with its end time, so after the process restarts (a game going on) the button is still held until then.
 */
class ButtonHold(private val memory: HoldMemory? = null) {
    private var held: ButtonHeld? = memory?.let { m -> runCatching { ButtonHeld.decode(m.load()) }.getOrNull() }

    private fun set(h: ButtonHeld?) {
        held = h
        runCatching { memory?.save(h?.encode()) }
    }

    @Synchronized fun hold(id: String, ms: Long, now: Long) = set(ButtonHeld(id, now + ms))

    /** Lets go when [id] holds it. */
    @Synchronized fun release(id: String) { if (held?.id == id) set(null) }

    /** The plugin that holds it at [now]; an expired hold is gone. */
    @Synchronized fun current(now: Long): String? {
        val h = held ?: return null
        // Never longer than a hold can last: a clock set back does not keep the button held.
        if (now >= h.until || h.until - now > MAX_MS) { set(null); return null }
        return h.id
    }

    @Synchronized fun clear() = set(null)

    companion object {
        const val MAX_MS = io.github.excusemi.pulsesquared.plugin.jsruntime.JsButton.MAX_SECONDS * 1000L
    }
}

/**
 * What a press runs: the [steps], or, while the plugin [holder] holds the button and its step is among them, only
 * that step. [exclusive] says so (the log line).
 */
data class PressRun(val steps: List<ButtonStep>, val exclusive: ButtonStep.UserPlugin?) {
    companion object {
        fun of(steps: List<ButtonStep>, holder: String?): PressRun {
            val mine = holder?.let { id -> steps.filterIsInstance<ButtonStep.UserPlugin>().firstOrNull { it.id == id } }
            return if (mine != null) PressRun(listOf(mine), mine) else PressRun(steps, null)
        }
    }
}

/** The card's one line: nothing, the names when they fit, else the first and how many more. */
sealed interface ButtonSummary {
    data object Nothing : ButtonSummary
    data class Names(val names: List<String>) : ButtonSummary
    data class FirstAndMore(val first: String, val more: Int) : ButtonSummary

    companion object {
        /** Joined with [JOIN]; longer than [maxChars] is the first and a count. */
        const val JOIN = " + "
        const val MAX_CHARS = 34

        fun of(names: List<String>, maxChars: Int = MAX_CHARS): ButtonSummary = when {
            names.isEmpty() -> Nothing
            names.size == 1 || names.joinToString(JOIN).length <= maxChars -> Names(names)
            else -> FirstAndMore(names.first(), names.size - 1)
        }
    }
}

/** What a step's own "Only when" says at a press: [open] runs it, else it is skipped; [evaluation] why (null: no rule). */
data class StepGate(val open: Boolean, val evaluation: io.github.excusemi.pulsesquared.conditions.Evaluation? = null) {
    companion object {
        val OPEN = StepGate(true)
    }
}

/** The "Only when" of each step of the button ([io.github.excusemi.pulsesquared.conditions.WhenFeature.BUTTON_STEP]). Pure. */
object ButtonStepRules {
    /**
     * Where the rule of [step] is kept on its watch: by the step's key, so a move keeps it. An action's key holds the
     * person's texts (a message): it is kept as the action and a short hash of the key instead.
     */
    fun scopeOf(step: ButtonStep): String = "step:" + when (step) {
        is ButtonStep.Action -> "act:" + step.step.action + ":" + hash(step.key)
        else -> step.key
    }

    private fun hash(t: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(t.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

    /** [rule] at a press: none or one without conditions runs the step; else the rule on the facts now ([snapshot], read only then). */
    fun gate(rule: io.github.excusemi.pulsesquared.conditions.Rule?, snapshot: () -> io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot): StepGate {
        if (rule == null || rule.empty) return StepGate.OPEN
        val e = io.github.excusemi.pulsesquared.conditions.When.evaluate(rule, snapshot())
        return StepGate(e.value, e)
    }
}

/**
 * Runs [steps] one after the other, each on its own: a step that fails is [report]ed and the next one runs. A step
 * whose [gate] is closed does not run: it is [skipped] instead (a gate that cannot be read runs the step). A
 * cancelled press stops (it is not a failure of a step).
 */
suspend fun <T> runInOrder(
    steps: List<T>, run: suspend (T) -> Unit, report: (T, Throwable?) -> Unit,
    gate: (T) -> StepGate = { StepGate.OPEN }, skipped: (T, StepGate) -> Unit = { _, _ -> },
) {
    for (s in steps) {
        val g = runCatching { gate(s) }.getOrDefault(StepGate.OPEN)
        if (!g.open) { runCatching { skipped(s, g) }; continue }
        val error = try { run(s); null } catch (e: CancellationException) { throw e } catch (e: Throwable) { e }
        runCatching { report(s, error) }
    }
}
