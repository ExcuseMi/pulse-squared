package io.github.excusemi.pulsesquared.routines

import io.github.excusemi.pulsesquared.autolight.LightControls
import io.github.excusemi.pulsesquared.autolight.LightValue
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules

/**
 * The routine "Watch light" (id [WhileRoutine.LIGHT]): its settings and the two ready-made light routines. Pure.
 */
object LightRoutine {
    /** The settings the routine keeps on a watch with [c]: auto light, and its light duration where the watch has one. */
    fun sets(c: LightControls): List<String> = listOfNotNull(c.autoLight, c.duration?.takeIf { c.durations.isNotEmpty() })

    /** A [LightValue] (on, a position in the watch's durations) as the routine's values. */
    fun values(v: LightValue, c: LightControls): Map<String, String> = buildMap {
        put(c.autoLight, SettingValue.encode(v.on))
        if (c.duration != null && c.durations.isNotEmpty()) put(c.duration, SettingValue.encode(c.durations[v.duration.coerceIn(0, c.durations.lastIndex)]))
    }

    /** The light's ready-made routines; [key] in the log and the store. */
    enum class Template(val key: String) {
        /** "Light after dark": on with the long light while dark, otherwise off with the short one. */
        AFTER_DARK("light_after_dark"),
        /** "Light off while asleep": off with the short light, on top of the dark case; alone, otherwise as the watch is now. */
        OFF_ASLEEP("light_off_asleep"),
    }

    private val DARK = Rule(listOf(Condition.Dark()))
    private val ASLEEP = Rule(listOf(Condition.Asleep()))

    private fun on(c: LightControls) = values(LightValue(true, 1), c)
    private fun off(c: LightControls) = values(LightValue(false, 0), c)

    /** The case of [t]: whether [rule] is it (dark, or asleep, only when). */
    private fun isCase(t: Template, rule: Rule): Boolean = rule.groups.size == 1 && rule.conditions.size == 1 && rule.conditions[0].let { x ->
        x.mode == Mode.ONLY_WHEN && when (t) { Template.AFTER_DARK -> x is Condition.Dark; Template.OFF_ASLEEP -> x is Condition.Asleep }
    }

    /** The routine that sets the light on this watch (ours, else any that sets auto light), from [all]. */
    fun owner(all: List<WhileRoutine>, c: LightControls): WhileRoutine? =
        all.firstOrNull { it.id == WhileRoutine.LIGHT } ?: all.firstOrNull { c.autoLight in it.sets }

    /** Whether [t] is there already: the light's routine has its case. */
    fun done(t: Template, all: List<WhileRoutine>, c: LightControls): Boolean =
        owner(all, c)?.cases?.rules?.any { isCase(t, it.rule) } == true

    /** What a tap on [t] made: the routine, whether it is new, and the case's place (from 0). */
    data class Applied(val routine: WhileRoutine, val new: Boolean, val case: Int)

    /**
     * [t] made real in [all]: a new routine "Watch light" ([name]) on, or its case added to the routine that sets the
     * light, at its usual place (asleep first, then dark). A new routine's Otherwise: off with the short light for
     * [Template.AFTER_DARK]; the watch's values [now] for [Template.OFF_ASLEEP] (off and short when not read).
     */
    fun apply(t: Template, all: List<WhileRoutine>, c: LightControls, now: Map<String, String>, name: String): Applied {
        val case = when (t) {
            Template.AFTER_DARK -> ValueRule(on(c), DARK)
            Template.OFF_ASLEEP -> ValueRule(off(c), ASLEEP)
        }
        val owner = owner(all, c)
        if (owner == null) {
            val otherwise = when (t) {
                Template.AFTER_DARK -> off(c)
                Template.OFF_ASLEEP -> sets(c).associateWith { now[it] ?: off(c).getValue(it) }
            }
            return Applied(WhileRoutine(WhileRoutine.LIGHT, name, sets(c), ValueRules(listOf(case), otherwise), on = true), true, 0)
        }
        // Its values for the routine's settings: a setting the template does not set is left as it is in the case.
        val value = owner.sets.associateWith { case.value[it] ?: SettingValue.LEAVE }
        val at = when (t) {
            Template.OFF_ASLEEP -> 0
            Template.AFTER_DARK -> owner.cases.rules.indexOfFirst { isCase(Template.OFF_ASLEEP, it.rule) } + 1
        }
        val list = owner.cases.rules.toMutableList().apply { add(at, ValueRule(value, case.rule)) }
        return Applied(owner.copy(cases = owner.cases.copy(rules = list), on = true), false, at)
    }
}
