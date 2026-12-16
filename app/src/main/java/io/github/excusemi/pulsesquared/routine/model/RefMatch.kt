package io.github.excusemi.pulsesquared.routine.model

/**
 * Matching an imported routine's references to the things on this phone: by id (and kind), else by its label when
 * exactly one thing of that kind has it (ignoring case and outer spaces), else it stays as it is: broken, with its
 * label, for the person to pick. Nothing is ever dropped. Pure.
 */
object RefMatch {
    /** How one reference was matched. */
    enum class How { ID, LABEL, NONE }

    data class Result(val routine: Routine, val matches: List<Pair<Ref, How>>) {
        val unmatched: List<Ref> get() = matches.filter { it.second == How.NONE }.map { it.first }
    }

    fun ref(r: Ref, refs: RefResolver): Pair<Ref, How> {
        refs.find(r.kind, r.id)?.let { return r.copy(label = it.label.ifBlank { r.label }) to How.ID }
        val named = if (r.label.isBlank()) emptyList() else refs.byLabel(r.kind, r.label)
        if (named.size == 1) return r.copy(id = named[0].id, label = named[0].label) to How.LABEL
        return r to How.NONE
    }

    fun routine(r: Routine, refs: RefResolver): Result {
        val matches = mutableListOf<Pair<Ref, How>>()
        fun call(c: Call) = c.copy(args = c.args.mapValues { (_, a) ->
            if (a is Arg.Refs) Arg.Refs(a.v.map { old -> ref(old, refs).also { matches += it.first to it.second }.first }) else a
        })
        val out = r.copy(trigger = call(r.trigger), conditions = r.conditions.map { it.copy(call = call(it.call)) },
            steps = r.steps.map { it.copy(call = call(it.call)) })
        return Result(out, matches)
    }
}
