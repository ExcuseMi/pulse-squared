package io.github.excusemi.pulsesquared.routine.live

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestRoutines
import io.github.excusemi.pulsesquared.plugin.jsruntime.RoutineParam
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineDecls
import io.github.excusemi.pulsesquared.routine.model.RoutineJson
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.routine.model.ValueSpec
import io.github.excusemi.pulsesquared.routine.model.ValueType

/**
 * A JS plugin's declarations for routines (manifest.yaml `provides`, texts already in the app's language) as the
 * app's [RoutineDecls], under its provider id ("js:weather"): keys "<provider>/<id>", facts "<provider>/<fact>". Pure.
 */
object PluginRoutineDecls {
    fun of(provider: String, r: ManifestRoutines): RoutineDecls {
        fun key(id: String) = "$provider/$id"
        val triggers = r.triggers.map { t ->
            val k = key(t.id)
            TriggerDef(
                k, t.name, t.sentence, Group.of(t.group),
                when (t.shape) { "moment" -> Shape.MOMENT; "mirror" -> Shape.MIRROR; else -> Shape.EVENT },
                t.params.map { param(k, it) }, t.values.map { ValueSpec(it.id, it.label, valueType(it.type)) },
                lead = t.lead, lateMinutes = t.late, tolerance = t.tolerance,
            ).let { d -> when (t.otherwise) { "wait" -> d.copy(defaultOtherwise = Otherwise.Wait()); "skip" -> d.copy(defaultOtherwise = Otherwise.Skip); else -> d } }
        }
        val conditions = r.conditions.map { c ->
            val k = key(c.id)
            ConditionDef(k, c.name, c.sentence, c.notSentence, Group.OTHER, c.params.map { param(k, it) }, fact = key(c.fact), op = c.op,
                line = c.line.ifEmpty { null }, notLine = c.notLine.ifEmpty { null })
        }
        val steps = r.actions.map { a ->
            val k = key(a.id)
            StepDef(k, a.name, a.params.map { param(k, it) }, watch = a.watch, phoneSide = !a.watch)
        }
        val byKey = triggers.associateBy { it.key }
        val suggestions = r.suggestions.mapNotNull { s ->
            val routine = suggestion(provider, key(s.id), s.routine) ?: return@mapNotNull null
            SuggestionDef(key(s.id), s.title, s.about, Group.of(s.group).takeIf { s.group.isNotEmpty() } ?: byKey[routine.trigger.key]?.group ?: Group.OTHER,
                routine, s.asks)
        }
        return RoutineDecls(triggers, conditions, steps, suggestions)
    }

    /** The routine of a suggestion: a key without a provider is [provider]'s own; made off, with its origin. */
    fun suggestion(provider: String, origin: String, json: String): Routine? = runCatching {
        val o = JsonParser.parseString(json).asJsonObject
        fun call(e: JsonObject): Call? {
            val k = e.get("key")?.asString?.trim() ?: return null
            return RoutineJson.call(e.deepCopy().apply { addProperty("key", if (':' in k) k else "$provider/$k") })
        }
        val trigger = call(o.getAsJsonObject("trigger")) ?: return null
        val conditions = o.getAsJsonArray("conditions")?.mapNotNull { e ->
            val c = e.asJsonObject
            call(c)?.let { ConditionCall(it, not = c.get("not")?.asBoolean == true) }
        }.orEmpty()
        val steps = o.getAsJsonArray("steps")?.mapIndexedNotNull { i, e -> call(e.asJsonObject)?.let { StepCall("s${i + 1}", it) } }.orEmpty()
        Routine(id = "suggestion", on = false, trigger = trigger, conditions = conditions, steps = steps, origin = origin)
    }.getOrNull()

    fun valueType(t: String): ValueType = when (t) {
        "time" -> ValueType.TIME
        "duration" -> ValueType.DURATION
        "distance" -> ValueType.DISTANCE
        "number" -> ValueType.NUMBER
        else -> ValueType.TEXT
    }

    /** One param; a dynamic enum's options are references of kind "option:<owner key>/<param>". */
    fun param(owner: String, p: RoutineParam): ParamSpec {
        val type: ParamType = when (p.type) {
            "enum" -> if (p.dynamic) ParamType.Enum(emptyList(), p.multi, dynamic = true)
                else ParamType.Enum(p.options.map { Option(it, p.optionLabels[it] ?: it) }, p.multi)
            "duration" -> ParamType.Duration(p.picks, (p.min ?: 0.0).toInt(), (p.max ?: (7 * 24 * 60.0)).toInt(), p.multi)
            "number" -> ParamType.Number(p.min ?: -1e9, p.max ?: 1e9, p.step ?: 1.0, p.unit.ifEmpty { null })
            "time" -> ParamType.Time
            "switch" -> ParamType.Switch
            "pattern" -> ParamType.AlertPattern
            "calendar" -> ParamType.Refs(RefKinds.CALENDAR, p.multi)
            "place" -> ParamType.Refs(RefKinds.PLACE, p.multi)
            "app" -> ParamType.Refs(RefKinds.APP, p.multi)
            "ntfy" -> ParamType.Refs(RefKinds.NTFY, p.multi)
            "contact" -> ParamType.Refs(RefKinds.CONTACT, p.multi)
            else -> ParamType.Text(2000, placeholders = p.placeholders, lines = p.lines)
        }
        val d = p.default?.takeIf { it.isNotEmpty() }
        val default: Arg? = when {
            d == null -> null
            type is ParamType.Enum && type.dynamic -> Arg.Refs(d.map { Ref(RefKinds.option("$owner/${p.id}"), it, it) })
            type is ParamType.Enum -> Arg.Ids(d)
            type is ParamType.Duration && type.multi -> Arg.Ids(d)
            else -> Arg.Scalar(d.first())
        }
        return ParamSpec(p.id, p.label, type, required = p.required, default = default, help = p.help.ifEmpty { null })
    }
}
