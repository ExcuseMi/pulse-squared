package io.github.excusemi.pulsesquared.routine.model

/** A part of a routine: what a run record or a problem points at, and what the page scrolls to. */
sealed interface Part {
    data object Trigger : Part
    data class Condition(val index: Int) : Part
    data class Step(val id: String) : Part

    /** As text: "trigger", "condition:2", "step:s3"; read back by [of]. */
    val code: String
        get() = when (this) {
            Trigger -> "trigger"
            is Condition -> "condition:$index"
            is Step -> "step:$id"
        }

    companion object {
        fun of(code: String?): Part? = when {
            code == null -> null
            code == "trigger" -> Trigger
            code.startsWith("condition:") -> code.removePrefix("condition:").toIntOrNull()?.let(::Condition)
            code.startsWith("step:") -> Step(code.removePrefix("step:"))
            else -> null
        }
    }
}

enum class ProblemKind(val code: String) {
    /** A reference (calendar, place, app, option) that is not there any more. */
    REF_GONE("ref_gone"),
    PROVIDER_OFF("provider_off"),
    PROVIDER_MISSING("provider_missing"),
    /** The provider is there but no longer declares this trigger, condition or step. */
    SPEC_GONE("spec_gone"),
    PARAM_MISSING("param_missing"),
    PARAM_BAD("param_bad"),
    /** A step that only follows a trigger of another shape ([StepDef.needs]). */
    STEP_SHAPE("step_shape"),
    NO_STEPS("no_steps"),
    /** A step's text names a value its trigger does not give (after the trigger changed); [Problem.ref] the value. */
    VALUE_GONE("value_gone"),
}

/** One problem of [part]; [param] the param it is in, [ref] the reference that is gone. */
data class Problem(val part: Part, val kind: ProblemKind, val param: String? = null, val ref: Ref? = null) {
    /** For the log: "step:s2 ref_gone:calendar", never a label or an id of the reference. */
    val code: String get() = "${part.code} ${kind.code}" + (ref?.let { ":" + it.kind.substringBefore(':') } ?: "")
}

/**
 * Whether a routine works. [Degraded]: some references of a multi param are gone, or a step still needs a value while
 * another step is whole ([RoutineHealth.missing]); it runs for the rest. [Waiting]: a
 * kind of its references is not ready yet ([RefResolver.ready], the calendars at app start); it runs as [Ok] and is
 * checked again once that kind is there.
 */
sealed interface Health {
    val problems: List<Problem>

    data object Ok : Health { override val problems: List<Problem> get() = emptyList() }
    data object Waiting : Health { override val problems: List<Problem> get() = emptyList() }
    data class Degraded(override val problems: List<Problem>) : Health
    data class Broken(override val problems: List<Problem>) : Health

    val broken: Boolean get() = this is Broken

    /** Never complete yet: only a required value not filled in, or no step yet (as an idea or a new routine starts). */
    val unfinished: Boolean get() = broken && problems.all { it.kind == ProblemKind.PARAM_MISSING || it.kind == ProblemKind.NO_STEPS }

    /** It runs, but a step or a setting of it is left out: a value there is still to be filled in. */
    val leavesOut: Boolean get() = this is Degraded && problems.any { it.kind == ProblemKind.PARAM_MISSING }
}

/** Finds the things references point at. The app has one per kind; tests give their own. */
interface RefResolver {
    /** The reference [kind]/[id] as it is now (its label refreshed), or null when it is gone. */
    fun find(kind: String, id: String): Ref?

    /** Every one of [kind] whose label is [label] (ignoring case and outer spaces). */
    fun byLabel(kind: String, label: String): List<Ref>

    /** False while [kind] cannot be read yet (not yet opened): its references are then not gone, only unknown. */
    fun ready(kind: String): Boolean = true

    companion object {
        /** Everything resolves to itself: for previews and code that does not check references. */
        val ANY = object : RefResolver {
            override fun find(kind: String, id: String) = Ref(kind, id, id)
            override fun byLabel(kind: String, label: String) = emptyList<Ref>()
        }

        /** A resolver over fixed lists, for tests. */
        fun of(vararg refs: Ref): RefResolver = object : RefResolver {
            override fun find(kind: String, id: String) = refs.firstOrNull { it.kind == kind && it.id == id }
            override fun byLabel(kind: String, label: String) = refs.filter { it.kind == kind && it.label.trim().equals(label.trim(), ignoreCase = true) }
        }
    }
}

/** Checks a routine against the declarations and the references. Pure. */
object RoutineHealth {
    /** The kind of a [Problem.ref] that is a value a step's text names. */
    const val VALUE = "value"

    /** Whether [call] leaves a required one of [specs] empty: such a step can do nothing and is left out of a run. */
    fun missing(call: Call, specs: List<ParamSpec>): Boolean = specs.any { it.required && Params.empty(it.type, call.arg(it.id) ?: it.default) }

    fun of(r: Routine, catalog: RoutineCatalog, refs: RefResolver): Health {
        val broken = mutableListOf<Problem>()
        val degraded = mutableListOf<Problem>()
        var waiting = false
        // A step with nothing filled in holds back no other: broken only when no step is left to run.
        val leftOut = r.steps.filter { s -> catalog.step(s.call.key)?.let { missing(s.call, it.params) } == true }.map { it.id }
        val runs = leftOut.size < r.steps.size
        fun presence(part: Part, key: String): Boolean = when (catalog.providerState(key)) {
            ProviderPresence.OFF -> { broken += Problem(part, ProblemKind.PROVIDER_OFF); false }
            ProviderPresence.MISSING -> { broken += Problem(part, ProblemKind.PROVIDER_MISSING); false }
            ProviderPresence.ON -> true
        }
        fun params(part: Part, specs: List<ParamSpec>, call: Call) {
            for (p in specs) {
                val a = call.arg(p.id) ?: p.default
                if (a == null || Params.empty(p.type, a)) {
                    // The choice before it is what is missing.
                    if (Params.waits(call, p, specs)) continue
                    if (p.required) (if (part is Part.Step && runs) degraded else broken) += Problem(part, ProblemKind.PARAM_MISSING, p.id)
                    continue
                }
                if (!Params.valid(p.type, a)) { broken += Problem(part, ProblemKind.PARAM_BAD, p.id); continue }
                if (p.type == ParamType.WatchSettings && Params.hasEmptySetting(a)) degraded += Problem(part, ProblemKind.PARAM_MISSING, p.id)
                if (a is Arg.Refs) {
                    val known = a.v.filter { refs.ready(it.kind) }
                    if (known.size < a.v.size) waiting = true
                    val gone = known.filter { refs.find(it.kind, it.id) == null }
                    if (gone.isEmpty()) continue
                    val list = if (gone.size == a.v.size && p.required) broken else degraded
                    gone.forEach { list += Problem(part, ProblemKind.REF_GONE, p.id, it) }
                }
            }
        }
        val trigger = catalog.trigger(r.trigger.key)
        if (presence(Part.Trigger, r.trigger.key)) {
            if (trigger == null) broken += Problem(Part.Trigger, ProblemKind.SPEC_GONE) else params(Part.Trigger, trigger.params, r.trigger)
        }
        r.conditions.forEachIndexed { i, c ->
            val part = Part.Condition(i)
            if (!presence(part, c.call.key)) return@forEachIndexed
            val d = catalog.condition(c.call.key)
            if (d == null) broken += Problem(part, ProblemKind.SPEC_GONE) else params(part, d.params, c.call)
        }
        if (r.steps.isEmpty()) broken += Problem(Part.Trigger, ProblemKind.NO_STEPS)
        r.steps.forEach { s ->
            val part = Part.Step(s.id)
            if (!presence(part, s.call.key)) return@forEach
            val d = catalog.step(s.call.key)
            if (d == null) { broken += Problem(part, ProblemKind.SPEC_GONE); return@forEach }
            if (d.needs != null && trigger != null && trigger.shape != d.needs) broken += Problem(part, ProblemKind.STEP_SHAPE)
            params(part, d.params, s.call)
            // A text naming a value this trigger does not give: that part stays empty on the watch.
            if (trigger != null && !trigger.openValues) d.params.filter { (it.type as? ParamType.Text)?.placeholders == true }.forEach { p ->
                val text = (s.call.arg(p.id) as? Arg.Scalar)?.v ?: return@forEach
                io.github.excusemi.pulsesquared.routine.engine.RoutineText.unknown(text, trigger.values, app = s.call.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.SEND).filterNot { v ->
                    // A web link's body: its {text} is the message, not a value of the start.
                    s.call.key == io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.SEND && p.id == io.github.excusemi.pulsesquared.messages.MessageStep.BODY &&
                        v in io.github.excusemi.pulsesquared.routine.engine.RoutineText.BODY_KEEP
                }.forEach { v ->
                    degraded += Problem(part, ProblemKind.VALUE_GONE, p.id, Ref(VALUE, v, v))
                }
            }
        }
        return when {
            broken.isNotEmpty() -> Health.Broken(broken + degraded)
            degraded.isNotEmpty() -> Health.Degraded(degraded)
            waiting -> Health.Waiting
            else -> Health.Ok
        }
    }

    /** [r] with every reference's label refreshed from [refs] (a rename follows); gone ones keep their snapshot. */
    fun refreshLabels(r: Routine, refs: RefResolver): Routine {
        fun call(c: Call) = c.copy(args = c.args.mapValues { (_, a) ->
            if (a is Arg.Refs) Arg.Refs(a.v.map { ref -> refs.find(ref.kind, ref.id)?.let { ref.copy(label = it.label) } ?: ref }) else a
        })
        return r.copy(trigger = call(r.trigger), conditions = r.conditions.map { it.copy(call = call(it.call)) },
            steps = r.steps.map { it.copy(call = call(it.call)) })
    }
}
