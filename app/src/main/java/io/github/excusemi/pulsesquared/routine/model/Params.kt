package io.github.excusemi.pulsesquared.routine.model

/** Reading and checking args against their param types. Pure. */
object Params {
    private val TIME = Regex("""^([01]?\d|2[0-3]):([0-5]\d)$""")

    /** Whether [a] is a value [type] takes. */
    fun valid(type: ParamType, a: Arg): Boolean = when (type) {
        is ParamType.Enum -> if (type.dynamic) a is Arg.Refs && (type.multi || a.v.size <= 1)
            else a is Arg.Ids && (type.multi || a.v.size <= 1) && a.v.all { id -> type.options.any { it.means(id) } }
        is ParamType.Duration -> minutes(a).let { m -> m.isNotEmpty() && (type.multi || m.size == 1) && m.all { it in type.min..type.max } } &&
            a.texts.all { it.trim().toIntOrNull() != null }
        is ParamType.Number -> a is Arg.Scalar && a.v.replace(',', '.').toDoubleOrNull()?.let { it in type.min..type.max } == true
        ParamType.Time -> a is Arg.Scalar && TIME.matches(a.v.trim())
        is ParamType.Text -> a is Arg.Scalar && a.v.length <= type.max
        ParamType.Switch -> a is Arg.Scalar && (a.v == "true" || a.v == "false")
        is ParamType.Refs -> a is Arg.Refs && (type.multi || a.v.size <= 1) && a.v.all { it.kind == type.kind }
        ParamType.Callers -> a is Arg.Scalar
        ParamType.AlertPattern -> a is Arg.Scalar && a.v.isNotBlank()
        ParamType.WatchSettings -> a is Arg.Scalar
    }

    /** Nothing filled in: no arg, only blank texts, or a settings step with no setting ("{}"). */
    fun empty(type: ParamType, a: Arg?): Boolean =
        a == null || a.texts.all { it.isBlank() } || (type == ParamType.WatchSettings && a is Arg.Scalar && settingValues(a.v)?.isEmpty() == true)

    /**
     * A settings step holding a setting without a value (older routines kept "" for a newly ticked one): only that step
     * fails at its run, the routine's other steps run, so it is no bad param; the editor shows it as needing a value
     * ([RoutineHealth], degraded).
     */
    fun hasEmptySetting(a: Arg): Boolean = a is Arg.Scalar && settingValues(a.v)?.any { it.isBlank() } == true

    /** The values of a settings step's JSON object (catalog id to value); null when it is no object of texts. */
    private fun settingValues(json: String): List<String>? = runCatching {
        if (json.isBlank()) return@runCatching emptyList()
        com.google.gson.JsonParser.parseString(json).asJsonObject.entrySet().map { it.value.asString }
    }.getOrNull()

    /** The minutes of a duration arg (one or several). */
    fun minutes(a: Arg?): List<Int> = a?.texts?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()

    fun number(a: Arg?): Double? = (a as? Arg.Scalar)?.v?.replace(',', '.')?.toDoubleOrNull()

    fun text(a: Arg?): String? = (a as? Arg.Scalar)?.v

    fun switch(a: Arg?): Boolean = (a as? Arg.Scalar)?.v == "true"

    /** A time arg as minutes after midnight. */
    fun clock(a: Arg?): Int? = (a as? Arg.Scalar)?.v?.trim()?.let(TIME::matchEntire)?.let { m ->
        m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    /** The ids an enum or reference arg holds (references that are gone included: they match nothing). */
    fun ids(a: Arg?): List<String> = when (a) {
        is Arg.Ids -> a.v
        is Arg.Refs -> a.v.map { it.id }
        is Arg.Scalar -> listOf(a.v)
        null -> emptyList()
    }

    /** [call]'s arg [id], else the spec's default. */
    fun of(call: Call, spec: ParamSpec?): Arg? = call.arg(spec?.id ?: return null) ?: spec.default

    /** A new call to [key] with every param's default. */
    /** Whether [p] waits for another param of [call] that is still empty ([ParamSpec.after]). */
    fun waits(call: Call, p: ParamSpec, specs: List<ParamSpec>): Boolean =
        specs.firstOrNull { it.id == p.after }?.let { empty(it.type, of(call, it)) } == true

    /** What a part just added asks for by itself: its first required param with no value, never one that depends on a choice before it. */
    fun asksFirst(call: Call, specs: List<ParamSpec>): ParamSpec? =
        specs.firstOrNull { it.required && it.after == null && empty(it.type, of(call, it)) }

    fun defaults(key: String, params: List<ParamSpec>): Call = Call(key, params.mapNotNull { p -> p.default?.let { p.id to it } }.toMap())
}
