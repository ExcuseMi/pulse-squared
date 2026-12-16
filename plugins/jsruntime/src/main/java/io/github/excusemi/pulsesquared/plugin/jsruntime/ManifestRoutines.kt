package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import it.krzeminski.snakeyaml.engine.kmp.nodes.MappingNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.Node
import it.krzeminski.snakeyaml.engine.kmp.nodes.ScalarNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.SequenceNode

/**
 * A param of a trigger, condition or action (plugin interface 0.5.0). [label], [help] and the [optionLabels] are keys
 * of the plugin's strings (the app's language once [JsRuntimePlugin.providedSources] resolved them). [default]: the
 * value as texts (one for a scalar type, several for a multi enum or duration). [match]: `attr` (the app filters on
 * the fire's tags) or `plugin` (the plugin reads it with `routines.uses`).
 */
data class RoutineParam(
    val id: String,
    val type: String,
    val label: String,
    val required: Boolean = true,
    val default: List<String>? = null,
    val help: String = "",
    val options: List<String> = emptyList(),
    val optionLabels: Map<String, String> = emptyMap(),
    val multi: Boolean = false,
    val dynamic: Boolean = false,
    val match: String = ManifestRoutines.MATCH_ATTR,
    val picks: List<Int> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val unit: String = "",
    val placeholders: Boolean = false,
    val lines: Int = 1,
)

/** A value a fire or moment carries, a `{id}` placeholder in a step's texts. */
data class RoutineValue(val id: String, val type: String, val label: String)

/** A typed fact the plugin sets with `facts.set`. */
data class RoutineFact(val id: String, val type: String, val unit: String = "", val options: List<String> = emptyList(), val validMinutes: Int? = null)

/**
 * A condition the person can pick: [fact] compared by [op] with the first param (null: a yes/no fact as it is).
 * [sentence]/[notSentence] follow "Only if"; [line]/[notLine] stand alone, as a row says them (empty: the sentence).
 */
data class RoutineCondition(
    val id: String, val fact: String, val op: String?, val name: String, val sentence: String, val notSentence: String, val params: List<RoutineParam>,
    val line: String = "", val notLine: String = "",
)

/** A trigger: `provides.moments` ([shape] moment) or `provides.triggers` (event or mirror). */
data class RoutineTrigger(
    val id: String,
    val shape: String,
    val group: String,
    val name: String,
    val sentence: String,
    val params: List<RoutineParam> = emptyList(),
    val values: List<RoutineValue> = emptyList(),
    val lead: String? = null,
    val late: Int? = null,
    val tolerance: Int = 0,
    val otherwise: String? = null,
)

/** A step the person can add; [watch]: it ends on the watch itself. */
data class RoutineAction(val id: String, val name: String, val watch: Boolean = false, val params: List<RoutineParam> = emptyList())

/** A ready-made routine, made off. [routine]: its JSON (trigger, conditions, steps); [asks]: arg paths filled first. */
data class RoutineSuggestion(val id: String, val group: String, val title: String, val about: String, val routine: String, val asks: List<String> = emptyList())

/** Everything a plugin declares for routines (`provides` in manifest.yaml, plugin interface 0.5.0). */
data class ManifestRoutines(
    val facts: List<RoutineFact> = emptyList(),
    val conditions: List<RoutineCondition> = emptyList(),
    val triggers: List<RoutineTrigger> = emptyList(),
    val actions: List<RoutineAction> = emptyList(),
    val suggestions: List<RoutineSuggestion> = emptyList(),
) {
    fun trigger(id: String) = triggers.firstOrNull { it.id == id }
    fun fact(id: String) = facts.firstOrNull { it.id == id }

    /** The same declarations with every text key put through [label] (the plugin's strings in the app's language). */
    fun labelled(label: (String) -> String): ManifestRoutines {
        fun p(x: RoutineParam) = x.copy(label = label(x.label), help = x.help.takeIf { it.isNotEmpty() }?.let(label).orEmpty(),
            optionLabels = x.options.associateWith { o -> label(x.optionLabels[o] ?: o) })
        return copy(
            conditions = conditions.map { c -> c.copy(name = label(c.name), sentence = label(c.sentence), notSentence = label(c.notSentence),
                line = c.line.takeIf { it.isNotEmpty() }?.let(label).orEmpty(), notLine = c.notLine.takeIf { it.isNotEmpty() }?.let(label).orEmpty(), params = c.params.map(::p)) },
            triggers = triggers.map { t -> t.copy(name = label(t.name), sentence = label(t.sentence), params = t.params.map(::p), values = t.values.map { it.copy(label = label(it.label)) }) },
            actions = actions.map { a -> a.copy(name = label(a.name), params = a.params.map(::p)) },
            suggestions = suggestions.map { s -> s.copy(title = label(s.title), about = label(s.about), routine = ManifestRoutines.labelTexts(s.routine, label)) },
        )
    }

    companion object {
        const val SINCE = "0.5.0"
        const val MATCH_ATTR = "attr"
        const val MATCH_PLUGIN = "plugin"
        val GROUPS = listOf("agenda", "weather", "health", "places", "phone_notifications", "messages", "watch", "sleep", "other")
        val PARAM_TYPES = setOf("enum", "duration", "number", "time", "text", "switch", "calendar", "place", "app", "ntfy", "contact", "pattern")
        val VALUE_TYPES = setOf("text", "time", "duration", "distance", "number")
        val FACT_TYPES = setOf("bool", "number", "text", "enum", "time")
        /** `within`: a time fact (epoch ms) at most the param's minutes ahead; a passed one counts while the fact holds. */
        val OPS = setOf("lt", "gt", "eq", "in", "within")
        val SHAPES = setOf("event", "mirror")
        const val MAX = 40
        const val MAX_PARAMS = 8
        const val MAX_VALUES = 12
        const val MAX_VALID_MINUTES = 7 * 24 * 60
        private val ID = Regex("[a-z0-9_]{1,40}")
        private val PARAM_FIELDS = setOf("id", "type", "label", "required", "default", "help", "options", "labels", "multi", "dynamic", "match", "picks", "min", "max", "step", "unit", "placeholders", "lines")
        private val FACT_FIELDS = setOf("id", "type", "unit", "options", "validMinutes")
        private val CONDITION_FIELDS = setOf("id", "fact", "op", "name", "sentence", "notSentence", "line", "notLine", "params")
        private val MOMENT_FIELDS = setOf("id", "group", "name", "sentence", "lead", "late", "tolerance", "otherwise", "params", "values")
        private val TRIGGER_FIELDS = setOf("id", "group", "shape", "name", "sentence", "params", "values", "otherwise")
        private val ACTION_FIELDS = setOf("id", "name", "watch", "params")
        private val SUGGESTION_FIELDS = setOf("id", "group", "title", "about", "routine", "asks")
        val ROLES = setOf("facts", "conditions", "moments", "triggers", "actions", "suggestions")

        /** A YAML node as plain values: a map, a list or a text. */
        fun plain(n: Node?): Any? = when (n) {
            is ScalarNode -> n.value
            is SequenceNode -> n.value.map(::plain)
            is MappingNode -> n.value.associate { ((it.keyNode as? ScalarNode)?.value ?: "?") to plain(it.valueNode) }
            else -> null
        }

        /** The text values under [json]'s step args put through [label] (a suggestion's message texts are string keys). */
        fun labelTexts(json: String, label: (String) -> String): String {
            @Suppress("UNCHECKED_CAST")
            val r = runCatching { Gson().fromJson(json, Map::class.java) as Map<String, Any?> }.getOrNull() ?: return json
            val steps = (r["steps"] as? List<*>)?.map { s ->
                val m = s as? Map<*, *> ?: return@map s
                val args = (m["args"] as? Map<*, *>)?.mapValues { (_, v) -> if (v is String) label(v) else v }
                if (args == null) m else m + ("args" to args)
            }
            return Gson().toJson(if (steps == null) r else r + ("steps" to steps))
        }

        /** Parses the routine roles under `provides` ([node]); every error names the file, line and field. */
        fun parse(node: Node?, file: String, errors: MutableList<ManifestError>): ManifestRoutines {
            if (node !is MappingNode) return ManifestRoutines()
            val roles = ManifestParser.entries(node)
            fun err(n: Node?, f: String, message: String) { errors += ManifestError(file, n?.startMark?.line?.plus(1), f, message) }

            fun items(role: String, fields: Set<String>): List<Triple<String, Node, Map<String, Any?>>> {
                val list = roles[role]?.second ?: return emptyList()
                if (list !is SequenceNode) { err(list, "provides.$role", "a list (- id: ...)"); return emptyList() }
                if (list.value.size > MAX) err(list, "provides.$role", "at most $MAX")
                val seen = HashSet<String>()
                return list.value.mapIndexedNotNull { i, item ->
                    val at = "provides.$role[$i]"
                    @Suppress("UNCHECKED_CAST")
                    val m = plain(item) as? Map<String, Any?> ?: run { err(item, at, "a mapping with an id"); return@mapIndexedNotNull null }
                    m.keys.filter { it !in fields }.forEach { err(item, "$at.$it", "unknown field (known: ${fields.sorted().joinToString()})") }
                    val id = (m["id"] as? String)?.trim()
                    if (id == null || !ID.matches(id)) { err(item, "$at.id", "lower case letters, digits and _ (at most 40)"); return@mapIndexedNotNull null }
                    if (!seen.add(id)) err(item, "$at.id", "$id twice")
                    Triple(at, item, m)
                }
            }

            fun text(m: Map<String, Any?>, k: String, at: String, item: Node, required: Boolean = true): String? {
                val v = m[k] ?: run { if (required) err(item, "$at.$k", "missing (a key of its strings)"); return null }
                return (v as? String)?.trim()?.ifEmpty { null } ?: run { err(item, "$at.$k", "a text (a key of its strings)"); null }
            }
            fun int(m: Map<String, Any?>, k: String, at: String, item: Node, range: IntRange): Int? = m[k]?.let { v ->
                (v as? String)?.trim()?.toIntOrNull()?.takeIf { it in range } ?: run { err(item, "$at.$k", "whole minutes from ${range.first} to ${range.last}"); null }
            }
            fun flag(m: Map<String, Any?>, k: String, at: String, item: Node): Boolean = when (m[k]) {
                null -> false
                "true" -> true
                "false" -> false
                else -> { err(item, "$at.$k", "true or false"); false }
            }
            fun strings(v: Any?): List<String>? = when (v) {
                null -> null
                is List<*> -> v.map { it?.toString()?.trim().orEmpty() }
                else -> listOf(v.toString().trim())
            }
            fun group(m: Map<String, Any?>, at: String, item: Node): String = (m["group"] as? String)?.trim()?.let { g ->
                if (g in GROUPS) g else { err(item, "$at.group", "one of ${GROUPS.joinToString()}"); "other" }
            } ?: "other"

            fun params(v: Any?, at: String, item: Node): List<RoutineParam> {
                if (v == null) return emptyList()
                val list = v as? List<*> ?: run { err(item, "$at.params", "a list of params"); return emptyList() }
                if (list.size > MAX_PARAMS) err(item, "$at.params", "at most $MAX_PARAMS")
                val ids = HashSet<String>()
                return list.mapIndexedNotNull { i, x ->
                    val pat = "$at.params[$i]"
                    val m = x as? Map<*, *> ?: run { err(item, pat, "a mapping {id, type, label}"); return@mapIndexedNotNull null }
                    m.keys.map { it.toString() }.filter { it !in PARAM_FIELDS }.forEach { err(item, "$pat.$it", "unknown field (known: ${PARAM_FIELDS.sorted().joinToString()})") }
                    val id = (m["id"] as? String)?.trim()
                    if (id == null || !ID.matches(id)) { err(item, "$pat.id", "lower case letters, digits and _"); return@mapIndexedNotNull null }
                    if (!ids.add(id)) err(item, "$pat.id", "$id twice")
                    val type = (m["type"] as? String)?.trim()
                    if (type == null || type !in PARAM_TYPES) { err(item, "$pat.type", "one of ${PARAM_TYPES.sorted().joinToString()}"); return@mapIndexedNotNull null }
                    @Suppress("UNCHECKED_CAST") val mm = m as Map<String, Any?>
                    val label = text(mm, "label", pat, item) ?: id
                    fun num(k: String): Double? = mm[k]?.let { n -> (n as? String)?.trim()?.toDoubleOrNull() ?: run { err(item, "$pat.$k", "a number"); null } }
                    val options = strings(mm["options"]).orEmpty()
                    val dynamic = flag(mm, "dynamic", pat, item)
                    if (type == "enum" && options.isEmpty() && !dynamic) err(item, "$pat.options", "an enum lists its options (or is dynamic: true)")
                    options.filter { !ID.matches(it) }.forEach { err(item, "$pat.options", "$it: lower case letters, digits and _") }
                    val labels: Map<String, String> = when (val l = mm["labels"]) {
                        null -> options.associateWith { it }
                        is String -> options.associateWith { l.trim() + it }
                        is Map<*, *> -> options.associateWith { o -> (l[o] as? String)?.trim() ?: o }
                        else -> { err(item, "$pat.labels", "a prefix of string keys, or {option: key}"); emptyMap() }
                    }
                    val match = (mm["match"] as? String)?.trim() ?: MATCH_ATTR
                    if (match != MATCH_ATTR && match != MATCH_PLUGIN) err(item, "$pat.match", "attr or plugin")
                    val picks = strings(mm["picks"]).orEmpty().mapNotNull { p -> p.toIntOrNull()?.takeIf { it >= 0 } ?: run { err(item, "$pat.picks", "whole minutes"); null } }
                    val default = strings(mm["default"])
                    if (default != null && type == "enum" && !dynamic) default.filter { it !in options }.forEach { err(item, "$pat.default", "$it is not one of its options") }
                    RoutineParam(
                        id, type, label, required = mm["required"]?.let { it == "true" } ?: true, default = default,
                        help = (mm["help"] as? String)?.trim().orEmpty(), options = options, optionLabels = labels,
                        multi = flag(mm, "multi", pat, item), dynamic = dynamic, match = match, picks = picks, min = num("min"), max = num("max"),
                        step = num("step"), unit = (mm["unit"] as? String)?.trim().orEmpty(), placeholders = flag(mm, "placeholders", pat, item),
                        lines = (mm["lines"] as? String)?.toIntOrNull()?.coerceIn(1, 10) ?: 1,
                    )
                }
            }

            fun values(v: Any?, at: String, item: Node): List<RoutineValue> {
                if (v == null) return emptyList()
                val list = v as? List<*> ?: run { err(item, "$at.values", "a list of {id, type, label}"); return emptyList() }
                if (list.size > MAX_VALUES) err(item, "$at.values", "at most $MAX_VALUES")
                return list.mapIndexedNotNull { i, x ->
                    val m = x as? Map<*, *> ?: run { err(item, "$at.values[$i]", "a mapping {id, type, label}"); return@mapIndexedNotNull null }
                    val id = (m["id"] as? String)?.trim()?.takeIf { ID.matches(it) } ?: run { err(item, "$at.values[$i].id", "lower case letters, digits and _"); return@mapIndexedNotNull null }
                    val type = (m["type"] as? String)?.trim() ?: "text"
                    if (type !in VALUE_TYPES) err(item, "$at.values[$i].type", "one of ${VALUE_TYPES.joinToString()}")
                    RoutineValue(id, type, (m["label"] as? String)?.trim() ?: id)
                }
            }

            val facts = items("facts", FACT_FIELDS).map { (at, item, m) ->
                val type = (m["type"] as? String)?.trim() ?: "bool"
                if (type !in FACT_TYPES) err(item, "$at.type", "one of ${FACT_TYPES.joinToString()}")
                RoutineFact(m["id"] as String, type, (m["unit"] as? String)?.trim().orEmpty(), strings(m["options"]).orEmpty(),
                    int(m, "validMinutes", at, item, 1..MAX_VALID_MINUTES))
            }
            val conditions = items("conditions", CONDITION_FIELDS).mapNotNull { (at, item, m) ->
                val fact = text(m, "fact", at, item) ?: return@mapNotNull null
                val f = facts.firstOrNull { it.id == fact } ?: run { err(item, "$at.fact", "$fact is not one of provides.facts"); return@mapNotNull null }
                val op = (m["op"] as? String)?.trim()
                val ps = params(m["params"], at, item)
                when {
                    op == null && f.type != "bool" -> err(item, "$at.op", "a ${f.type} fact is compared: op ${OPS.joinToString()}")
                    op != null && op !in OPS -> err(item, "$at.op", "one of ${OPS.joinToString()}")
                    op == "within" && f.type != "time" -> err(item, "$at.op", "within compares a time fact")
                    op != null && ps.isEmpty() -> err(item, "$at.params", "op $op compares with the first param")
                }
                val name = text(m, "name", at, item) ?: return@mapNotNull null
                val sentence = text(m, "sentence", at, item, required = false) ?: name
                RoutineCondition(m["id"] as String, fact, op, name, sentence, text(m, "notSentence", at, item, required = false) ?: sentence, ps,
                    line = text(m, "line", at, item, required = false).orEmpty(), notLine = text(m, "notLine", at, item, required = false).orEmpty())
            }
            fun trigger(at: String, item: Node, m: Map<String, Any?>, shape: String): RoutineTrigger? {
                val name = text(m, "name", at, item) ?: return null
                val ps = params(m["params"], at, item)
                val lead = (m["lead"] as? String)?.trim()
                if (lead != null && ps.none { it.id == lead && it.type == "duration" }) err(item, "$at.lead", "$lead is not a duration param")
                ps.filter { it.match == MATCH_PLUGIN && it.type !in setOf("enum", "duration", "number", "time") }
                    .forEach { err(item, "$at.params", "${it.id}: match plugin is for enum, duration, number and time params") }
                val otherwise = (m["otherwise"] as? String)?.trim()
                if (otherwise != null && otherwise != "wait" && otherwise != "skip") err(item, "$at.otherwise", "wait or skip")
                return RoutineTrigger(m["id"] as String, shape, group(m, at, item), name, text(m, "sentence", at, item, required = false) ?: name, ps, values(m["values"], at, item),
                    lead, int(m, "late", at, item, 0..24 * 60), int(m, "tolerance", at, item, 0..24 * 60) ?: 0, otherwise)
            }
            val moments = items("moments", MOMENT_FIELDS).mapNotNull { (at, item, m) -> trigger(at, item, m, "moment") }
            val triggers = items("triggers", TRIGGER_FIELDS).mapNotNull { (at, item, m) ->
                val shape = (m["shape"] as? String)?.trim() ?: "event"
                if (shape !in SHAPES) { err(item, "$at.shape", "event or mirror (a moment is under provides.moments)"); return@mapNotNull null }
                trigger(at, item, m, shape)
            }
            (moments + triggers).groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { err(node, "provides.triggers", "$it is a moment and a trigger") }
            val actions = items("actions", ACTION_FIELDS).mapNotNull { (at, item, m) ->
                RoutineAction(m["id"] as String, text(m, "name", at, item) ?: return@mapNotNull null, flag(m, "watch", at, item), params(m["params"], at, item))
            }
            val suggestions = items("suggestions", SUGGESTION_FIELDS).mapNotNull { (at, item, m) ->
                val r = m["routine"] as? Map<*, *> ?: run { err(item, "$at.routine", "a routine {trigger, conditions, steps}"); return@mapNotNull null }
                val t = r["trigger"] as? Map<*, *>
                if (t == null || t["key"] !is String) { err(item, "$at.routine.trigger", "a trigger {key, args}"); return@mapNotNull null }
                RoutineSuggestion(m["id"] as String, group(m, at, item), text(m, "title", at, item) ?: return@mapNotNull null,
                    text(m, "about", at, item, required = false).orEmpty(), Gson().toJson(r), strings(m["asks"]).orEmpty())
            }
            return ManifestRoutines(facts, conditions, moments + triggers, actions, suggestions)
        }
    }
}
