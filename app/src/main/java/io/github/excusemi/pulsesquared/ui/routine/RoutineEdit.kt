package io.github.excusemi.pulsesquared.ui.routine

import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineIds
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef

/**
 * Where an argument of a routine is: the trigger's param, a condition's (by its index) or a step's (by its id).
 * As text "trigger.<param>", "condition.<i>.<param>", "step.<id>.<param>" (a suggestion's asks).
 */
data class ArgPath(val part: Part, val param: String) {
    val code: String get() = when (part) {
        Part.Trigger -> "trigger.$param"
        is Part.Condition -> "condition.${part.index}.$param"
        is Part.Step -> "step.${part.id}.$param"
    }

    companion object {
        fun of(code: String): ArgPath? {
            val p = code.split('.')
            return when {
                p.size == 2 && p[0] == "trigger" -> ArgPath(Part.Trigger, p[1])
                p.size == 3 && p[0] == "condition" -> p[1].toIntOrNull()?.let { ArgPath(Part.Condition(it), p[2]) }
                p.size == 3 && p[0] == "step" -> ArgPath(Part.Step(p[1]), p[2])
                else -> null
            }
        }
    }
}

/** Changes the routine page makes, and what it offers. Pure. */
object RoutineEdit {
    fun call(r: Routine, part: Part): Call? = when (part) {
        Part.Trigger -> r.trigger
        is Part.Condition -> r.conditions.getOrNull(part.index)?.call
        is Part.Step -> r.steps.firstOrNull { it.id == part.id }?.call
    }

    fun get(r: Routine, path: ArgPath): Arg? = call(r, path.part)?.arg(path.param)

    /** [r] with [a] at [path] (null: the arg removed). */
    fun set(r: Routine, path: ArgPath, a: Arg?): Routine = when (val part = path.part) {
        Part.Trigger -> r.copy(trigger = r.trigger.with(path.param, a))
        is Part.Condition -> r.copy(conditions = r.conditions.mapIndexed { i, c -> if (i == part.index) c.copy(call = c.call.with(path.param, a)) else c })
        is Part.Step -> r.copy(steps = r.steps.map { s -> if (s.id == part.id) s.copy(call = s.call.with(path.param, a)) else s })
    }

    /** [r] with the reference [ref] (by id) at [path] put in place of the one it holds; null takes it out. */
    fun setRef(r: Routine, path: ArgPath, id: String, ref: io.github.excusemi.pulsesquared.routine.model.Ref?): Routine {
        val list = (get(r, path) as? Arg.Refs)?.v ?: return r
        val next = if (ref == null) list.filter { it.id != id } else list.map { if (it.id == id) ref else it }
        return set(r, path, Arg.Refs(next))
    }

    /** The spec of the param at [path]. */
    fun spec(r: Routine, path: ArgPath, catalog: RoutineCatalog): ParamSpec? = when (val part = path.part) {
        Part.Trigger -> catalog.trigger(r.trigger.key)?.param(path.param)
        is Part.Condition -> r.conditions.getOrNull(part.index)?.let { catalog.condition(it.call.key) }?.param(path.param)
        is Part.Step -> r.steps.firstOrNull { it.id == part.id }?.let { catalog.step(it.call.key) }?.on(r.trigger.key)?.param(path.param)
    }

    /** Whether the arg at [path] holds nothing yet (no value and no default). */
    fun empty(r: Routine, path: ArgPath, catalog: RoutineCatalog): Boolean {
        val spec = spec(r, path, catalog)
        val a = get(r, path) ?: spec?.default
        return a == null || if (spec != null) Params.empty(spec.type, a) else a.texts.all { it.isBlank() }
    }

    /** [d] added at the end; [not]: turned around (dark picked as by day). */
    fun addCondition(r: Routine, d: ConditionDef, not: Boolean = false): Routine = r.copy(conditions = r.conditions + ConditionCall(Params.defaults(d.key, d.params), not = not))

    fun removeCondition(r: Routine, index: Int): Routine = r.copy(conditions = r.conditions.filterIndexed { i, _ -> i != index })

    fun turnAround(r: Routine, index: Int): Routine = r.copy(conditions = r.conditions.mapIndexed { i, c -> if (i == index) c.copy(not = !c.not) else c })

    fun addStep(r: Routine, d: StepDef): Routine = r.copy(steps = r.steps + StepCall(RoutineIds.step(r.steps.map { it.id }), Params.defaults(d.key, d.params)))

    fun removeStep(r: Routine, id: String): Routine = r.copy(steps = r.steps.filter { it.id != id })

    /** What the routine does when a condition does not hold: its own choice, else its trigger's default. */
    fun otherwise(r: Routine, t: TriggerDef?): Otherwise = r.otherwise ?: t?.defaultOtherwise ?: Otherwise.Skip

    /**
     * The routine's choice after "Wait" ([wait]) or "Skip" is picked: a Wait it has already keeps its limit; a switch to
     * Wait takes the trigger's own Wait (with its limit) when it has one. Pure.
     */
    fun pickOtherwise(r: Routine, t: TriggerDef?, wait: Boolean): Otherwise =
        if (!wait) Otherwise.Skip else (otherwise(r, t) as? Otherwise.Wait) ?: (t?.defaultOtherwise as? Otherwise.Wait) ?: Otherwise.Wait()

    /** The steps that may follow [t]: one that needs another shape is not offered. */
    fun steps(catalog: RoutineCatalog, t: TriggerDef?): List<StepDef> = catalog.steps().filter { it.needs == null || it.needs == t?.shape }.map { it.on(t?.key) }

    /** The conditions offered: those that are not about the trigger's own thing (being asleep after falling asleep). */
    fun conditions(catalog: RoutineCatalog, t: TriggerDef?): List<ConditionDef> = catalog.conditions().filter { c ->
        t == null || !(t.key == BuiltinRoutines.FELL_ASLEEP && c.key == BuiltinRoutines.ASLEEP)
    }

    /**
     * A new routine on [t], off: its params' defaults and one step that ends on the watch (passing a phone notification
     * on, a message with the trigger's first text value as title), none for a trigger about the watch itself.
     */
    fun new(t: TriggerDef, catalog: RoutineCatalog, id: String = RoutineIds.routine()): Routine {
        val step: StepCall? = when {
            t.shape == Shape.MIRROR -> catalog.step(BuiltinRoutines.FORWARD)?.on(t.key)?.let { StepCall("s1", Params.defaults(it.key, it.params)) }
            t.watch -> null
            else -> catalog.step(BuiltinRoutines.MESSAGE)?.let { d ->
                val (title, text) = t.message ?: message(t)
                val call = Params.defaults(d.key, d.params).with(BuiltinRoutines.TITLE, Arg.Scalar(title)).let { c -> if (text.isEmpty()) c else c.with(BuiltinRoutines.TEXT, Arg.Scalar(text)) }
                StepCall("s1", call)
            }
        }
        return Routine(id, on = false, trigger = Params.defaults(t.key, t.params), steps = listOfNotNull(step))
    }

    /** About how many characters the watch shows of a message's first line. */
    const val TITLE_FITS = 15

    /**
     * The message of a start that names none (a plugin's): its name with its first two values, or, when the name is too
     * long for the watch's first line, its first value that is a text and the one after it.
     */
    fun message(t: TriggerDef): Pair<String, String> {
        val v = t.values
        val first = v.firstOrNull { it.id == BuiltinRoutines.TITLE } ?: v.firstOrNull { it.type == io.github.excusemi.pulsesquared.routine.model.ValueType.TEXT }
        return if (t.name.length <= TITLE_FITS || first == null) t.name to v.take(2).joinToString(", ") { "{${it.id}}" }
        else "{${first.id}}" to (v - first).firstOrNull()?.let { "{${it.id}}" }.orEmpty()
    }

    /**
     * [r] on trigger [t]: the trigger's params start from their defaults (kept when it is the same trigger), the
     * conditions and steps that go with [t] stay, the others go; with no step left it gets [new]'s. Texts that name a
     * value [t] does not give stay as they are: the page flags them.
     */
    fun changeTrigger(r: Routine, t: TriggerDef, catalog: RoutineCatalog): Routine {
        if (r.trigger.key == t.key) return r
        val conditions = conditions(catalog, t).map { it.key }.toSet()
        val steps = steps(catalog, t).map { it.key }.toSet()
        val kept = r.steps.filter { it.call.key in steps }
        return r.copy(trigger = Params.defaults(t.key, t.params), conditions = r.conditions.filter { it.call.key in conditions },
            otherwise = null, steps = kept.ifEmpty { new(t, catalog, r.id).steps })
    }

    /** The routine of suggestion [s], new and off; its origin says where it came from. */
    fun fromSuggestion(s: SuggestionDef, id: String = RoutineIds.routine()): Routine = s.routine.copy(id = id, on = false, origin = s.key)

    /** The asks of [s] that are still empty in [r], in order. */
    fun openAsks(r: Routine, asks: List<String>, catalog: RoutineCatalog): List<ArgPath> =
        asks.mapNotNull(ArgPath::of).filter { empty(r, it, catalog) }.filter { path ->
            // One that depends on a choice still to be made is asked after it.
            spec(r, path, catalog)?.after?.let { empty(r, path.copy(param = it), catalog) } != true
        }

    /** The group a routine is listed under: its trigger's, else Other. */
    fun group(r: Routine, catalog: RoutineCatalog): Group = catalog.trigger(r.trigger.key)?.group ?: Group.OTHER
}

/** One routine on the Routines page. [next]: its next moment (epoch ms), null when none is known. */
data class RoutineRow(val routine: Routine, val title: String, val group: Group, val health: Health, val next: Long? = null,
    /** Its sentence ("When ... "), with its conditions: search finds a named routine by it too. */
    val sentence: String = "")

/** A group of the page with its rows; [broken]: how many of them do not work (said in the header even when closed). */
data class RoutineGroup(val group: Group, val rows: List<RoutineRow>) {
    val broken: Int get() = rows.count { it.health.broken && !it.health.unfinished }
}

/** The Routines page's list: rows by group in the groups' order, on before off, then by title. Pure. */
object RoutineListing {
    fun groups(rows: List<RoutineRow>, query: String = ""): List<RoutineGroup> {
        val shown = io.github.excusemi.pulsesquared.ui.design.Picker.search(rows, query) { listOf(it.title, it.routine.name.orEmpty(), it.sentence) }
        return Group.entries.mapNotNull { g ->
            shown.filter { it.group == g }.takeIf { it.isNotEmpty() }
                ?.sortedWith(compareBy<RoutineRow>({ !it.routine.on }, { it.title.lowercase() }))
                ?.let { RoutineGroup(g, it) }
        }
    }
}
