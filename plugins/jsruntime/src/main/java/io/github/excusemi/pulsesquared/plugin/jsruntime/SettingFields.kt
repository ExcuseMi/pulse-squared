package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import it.krzeminski.snakeyaml.engine.kmp.nodes.MappingNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.Node
import it.krzeminski.snakeyaml.engine.kmp.nodes.ScalarNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.SequenceNode

/**
 * One typed value the person sets on a plugin's page: a plugin's own `settings` (manifest.yaml) or a pack's
 * `variables` (pack.yaml, shared by the plugins that list it under `uses`). [label] is a key of the plugin's strings
 * when it has one, else shown as written. Only [Type.BOOLEAN] is a switch; a [Type.CHOICE] shows its [options]. A
 * [Type.SECRET] (a token, a password) is a text kept apart: never exported, never in a log line or run record.
 * A [perWatch] one (manifest.yaml settings only) has a value per paired watch: the code reads `{watchId: value}`.
 * Several watches at once (the app's switch): a plugin runs once per watch it is on for, and each of its own settings
 * is that instance's ([instance]: a value per watch on the page, one value for the code), unless it is [shared] (a
 * connection setting: a URL, a token, a broker, the same for every watch).
 * A [Type.CALENDAR] (one) or [Type.CALENDARS] (several) is picked from the calendars shared with plugins: the id is
 * kept (`phone:<n>`, `link:<id>`, so a renamed calendar stays picked) and the code reads `{id, name}`.
 */
data class SettingField(
    val key: String,
    val type: Type,
    val label: String,
    val default: Any?,
    val options: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val description: String = "",
    val perWatch: Boolean = false,
    /** `shared: true` (manifest.yaml settings only): one value for all the plugin's instances (several watches). */
    val shared: Boolean = false,
    /** Several watches: each instance's own value (kept and shown per watch like [perWatch]; the code reads its watch's). */
    val instance: Boolean = false,
    /** `required: true`: the plugin cannot be switched on while it is empty or not valid ([filled]). Since 0.4.23. */
    val required: Boolean = false,
) {
    enum class Type { TEXT, NUMBER, BOOLEAN, CHOICE, SECRET, CALENDAR, CALENDARS }

    /** Picked from the shared calendars ([Type.CALENDAR], [Type.CALENDARS]). */
    val isCalendar: Boolean get() = type == Type.CALENDAR || type == Type.CALENDARS

    /** [value] as this field's type, or null when it is not one (out of range, not an option). */
    fun accept(value: Any?): Any? = when (type) {
        Type.TEXT, Type.SECRET -> (value as? String)?.take(MAX_TEXT)
        Type.BOOLEAN -> value as? Boolean ?: when ((value as? String)?.lowercase()) { "true" -> true; "false" -> false; else -> null }
        Type.CHOICE -> value?.toString()?.takeIf { it in options }
        // One calendar id, or "" for none.
        Type.CALENDAR -> (value as? String)?.trim()?.takeIf { it.isEmpty() || CALENDAR_ID.matches(it) }
        // The calendar ids, each once, in the order picked; empty for none.
        Type.CALENDARS -> (value as? List<*>)?.takeIf { l -> l.size <= MAX_CALENDARS && l.all { it is String && CALENDAR_ID.matches(it) } }?.map { it as String }?.distinct()
        Type.NUMBER -> ((value as? Number)?.toDouble() ?: (value as? String)?.trim()?.replace(',', '.')?.toDoubleOrNull())
            ?.takeIf { d -> !d.isNaN() && !d.isInfinite() && (min == null || d >= min) && (max == null || d <= max) }
            ?.let { d -> if (d == Math.floor(d) && kotlin.math.abs(d) < Int.MAX_VALUE) d.toInt() else d }
    }

    /**
     * Whether [value] fills this field when it is [required]: text not blank (a key ending in url or naming a webhook:
     * an http(s) address), a number, a calendar picked; a boolean or a choice always has a value. A per-watch one: a
     * value for at least one watch.
     */
    fun filled(value: Any?): Boolean {
        if (perWatch && value is Map<*, *>) return value.values.any { filled(it) }
        return when (type) {
            Type.TEXT, Type.SECRET -> (value as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { t ->
                val k = key.lowercase()
                !(k.endsWith("url") || k.contains("webhook")) || URL.matches(t)
            } ?: false
            Type.NUMBER -> accept(value) != null
            Type.CALENDAR -> (value as? String)?.isNotEmpty() == true
            Type.CALENDARS -> (value as? List<*>)?.isNotEmpty() == true
            Type.BOOLEAN, Type.CHOICE -> true
        }
    }

    companion object {
        private val URL = Regex("^https?://[^\\s/]+\\S*$", RegexOption.IGNORE_CASE)
        /** The first required field of [fields] not filled with [values]; null when every one is. */
        fun missing(fields: List<SettingField>, values: Map<String, Any?>): SettingField? = fields.firstOrNull { it.required && !it.filled(values[it.key]) }
        const val MAX_TEXT = 500
        const val MAX_CALENDARS = 50
        /** A shared calendar's id ([CalendarInfo.id]). */
        val CALENDAR_ID = Regex("(phone|link):[A-Za-z0-9_-]{1,40}")
        val FIELDS = setOf("key", "type", "label", "default", "options", "min", "max", "description", PER_WATCH, SHARED, REQUIRED)
        const val PER_WATCH = "per_watch"
        const val SHARED = "shared"
        const val REQUIRED = "required"
    }
}

/** Reads a `settings` / `variables` list of manifest.yaml or pack.yaml; every error names the file, line and field. */
object SettingFieldsParser {
    /** [perWatch]: whether a field may say `per_watch: true` (a plugin's own settings, not a pack's variables). */
    fun parse(node: Node?, file: String, field: String, errors: MutableList<ManifestError>, perWatch: Boolean = false): List<SettingField> {
        if (node == null) return emptyList()
        fun err(n: Node?, f: String, message: String) { errors += ManifestError(file, n?.startMark?.line?.plus(1), f, message) }
        if (node !is SequenceNode) { err(node, field, "a list of fields (- key: ..., type: ...)"); return emptyList() }
        val out = mutableListOf<SettingField>()
        node.value.forEachIndexed { i, item ->
            val at = "$field[$i]"
            if (item !is MappingNode) { err(item, at, "a mapping with key, type and label"); return@forEachIndexed }
            val map = ManifestParser.entries(item)
            map.forEach { (k, v) -> if (k !in SettingField.FIELDS) err(v.first, "$at.$k", "unknown field (known: ${SettingField.FIELDS.sorted().joinToString()})") }
            fun scalar(k: String): ScalarNode? = map[k]?.second?.let { it as? ScalarNode ?: run { err(it, "$at.$k", "a single value"); null } }
            val key = scalar("key")?.value?.trim()
            if (key == null) { err(item, "$at.key", "missing"); return@forEachIndexed }
            if (!Manifest.validId(key)) { err(map["key"]?.second, "$at.key", "lower case letters, digits and _ (at most 40)"); return@forEachIndexed }
            val typeName = scalar("type")?.value?.trim()
            val type = SettingField.Type.entries.firstOrNull { it.name.lowercase() == typeName }
            if (type == null) { err(map["type"]?.second ?: item, "$at.type", "one of ${SettingField.Type.entries.joinToString { it.name.lowercase() }}"); return@forEachIndexed }
            val options = map["options"]?.second?.let { n ->
                (n as? SequenceNode)?.value?.mapNotNull { (it as? ScalarNode)?.value?.trim() } ?: run { err(n, "$at.options", "a list of values"); null }
            }.orEmpty()
            if (type == SettingField.Type.CHOICE && options.isEmpty()) err(map["options"]?.second ?: item, "$at.options", "a choice needs its options")
            if (type != SettingField.Type.CHOICE && map["options"] != null) err(map["options"]?.second, "$at.options", "only for type choice")
            fun number(k: String): Double? = scalar(k)?.let { n -> n.value.trim().toDoubleOrNull() ?: run { err(n, "$at.$k", "a number"); null } }
            val min = number("min"); val max = number("max")
            if ((min != null || max != null) && type != SettingField.Type.NUMBER) err(map["min"]?.second ?: map["max"]?.second, "$at.min", "only for type number")
            val each = scalar(SettingField.PER_WATCH)?.let { n ->
                when (n.value.trim()) { "true" -> true; "false" -> false; else -> { err(n, "$at.${SettingField.PER_WATCH}", "true or false"); false } }
            } ?: false
            if (each && !perWatch) err(map[SettingField.PER_WATCH]?.second, "$at.${SettingField.PER_WATCH}", "only in manifest.yaml settings")
            val shared = scalar(SettingField.SHARED)?.let { n ->
                when (n.value.trim()) { "true" -> true; "false" -> false; else -> { err(n, "$at.${SettingField.SHARED}", "true or false"); false } }
            } ?: false
            if (shared && !perWatch) err(map[SettingField.SHARED]?.second, "$at.${SettingField.SHARED}", "only in manifest.yaml settings (a pack's variables are shared already)")
            if (shared && each) err(map[SettingField.SHARED]?.second, "$at.${SettingField.SHARED}", "not with ${SettingField.PER_WATCH}: a per-watch setting has a value per watch")
            val required = scalar(SettingField.REQUIRED)?.let { n ->
                when (n.value.trim()) { "true" -> true; "false" -> false; else -> { err(n, "$at.${SettingField.REQUIRED}", "true or false"); false } }
            } ?: false
            val draft = SettingField(key, type, scalar("label")?.value?.trim()?.ifEmpty { null } ?: key, null, options, min, max, scalar("description")?.value?.trim().orEmpty(), each && perWatch, shared && perWatch && !each, required = required)
            if (draft.isCalendar && map["default"] != null) err(map["default"]?.second, "$at.default", "a calendar setting has no default: the person picks")
            val default = if (draft.isCalendar) null else scalar("default")?.let { n ->
                draft.accept(n.value) ?: run { err(n, "$at.default", "not a value of type ${type.name.lowercase()}${if (type == SettingField.Type.CHOICE) " (one of its options)" else ""}"); null }
            }
            if (out.any { it.key == key }) err(map["key"]?.second, "$at.key", "$key twice")
            out += draft.copy(default = default ?: when (type) {
                SettingField.Type.TEXT, SettingField.Type.SECRET -> ""
                SettingField.Type.NUMBER -> min?.let { draft.accept(it) } ?: 0
                SettingField.Type.BOOLEAN -> false
                SettingField.Type.CHOICE -> options.firstOrNull()
                SettingField.Type.CALENDAR -> ""
                SettingField.Type.CALENDARS -> emptyList<String>()
            })
        }
        return out
    }
}

/**
 * The values set on the page: a plugin's own settings (`<id>.settings`) and a pack's variables
 * (`pack.<pack id>.variables`, shared by its plugins), as JSON in the runtime's storage. Unset: the default. A secret
 * field's value is under `<id>.secret` / `pack.<pack id>.secret` instead: a key named secret is never exported. A
 * per-watch field's values are under `<id>.watch_settings` (`<id>.watch_secret` for a secret), `{key: {watch id: value}}`.
 */
class SettingValues(private val storage: PluginStorage) {
    private val gson = Gson()

    /** A stored value: a text, number or boolean, or a list of texts (the ids of a calendars setting). */
    private fun value(v: com.google.gson.JsonElement?): Any? = when (v) {
        is JsonPrimitive -> if (v.isBoolean) v.asBoolean else if (v.isNumber) v.asDouble else v.asString
        is com.google.gson.JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString }
        else -> null
    }

    private fun read(key: String): Map<String, Any?> = storage.get(key)?.let { runCatching { gson.fromJson(it, JsonObject::class.java) }.getOrNull() }
        ?.entrySet()?.associate { (k, v) -> k to value(v) }.orEmpty()

    private fun write(key: String, values: Map<String, Any?>) = storage.put(key, gson.toJson(values))

    private fun readNested(key: String): Map<String, Map<String, Any?>> = storage.get(key)?.let { runCatching { gson.fromJson(it, JsonObject::class.java) }.getOrNull() }
        ?.entrySet()?.associate { (k, v) ->
            k to (v as? JsonObject)?.entrySet()?.associate { (w, x) -> w to value(x) }.orEmpty()
        }.orEmpty()

    private fun watchKey(id: String, secret: Boolean) = if (secret) "$id.watch_secret" else "$id.watch_settings"

    /** [fields] with their values: set ones that still fit the field, else the default. */
    private fun resolve(fields: List<SettingField>, stored: Map<String, Any?>): Map<String, Any?> = fields.associate { f -> f.key to (f.accept(stored[f.key]) ?: f.default) }

    private fun both(key: String, fields: List<SettingField>): Map<String, Any?> = resolve(fields, read(key) + read(secretKey(key)))

    fun own(id: String, fields: List<SettingField>): Map<String, Any?> = both("$id.settings", fields.filter { !it.perWatch })

    /**
     * The per-watch fields of plugin [id], each `{watch id: value}`: only the watches with a value set that fits. An
     * instance field ([SettingField.instance]) of the first watch [owner] that has no value of its own reads the
     * plugin's value of before (one watch at a time), so its setup goes on unchanged.
     */
    fun perWatch(id: String, fields: List<SettingField>, owner: String? = null): Map<String, Map<String, Any?>> {
        val each = fields.filter { it.perWatch }
        if (each.isEmpty()) return emptyMap()
        val stored = readNested(watchKey(id, false)) + readNested(watchKey(id, true))
        val before = if (owner != null && each.any { it.instance }) read("$id.settings") + read(secretKey("$id.settings")) else emptyMap()
        return each.associate { f ->
            val set = stored[f.key].orEmpty().mapNotNull { (w, v) -> f.accept(v)?.let { w to it } }.toMap()
            val first = if (f.instance && owner != null && owner !in set) f.accept(before[f.key])?.let { mapOf(owner to it) }.orEmpty() else emptyMap()
            f.key to set + first
        }
    }
    fun pack(packId: String, fields: List<SettingField>): Map<String, Any?> = both(packKey(packId), fields)

    /** Sets [key] of plugin [id] (null [packId]) or of pack [packId], of [watch] for a per-watch one; false when [value] does not fit [field]. */
    fun set(id: String, packId: String?, field: SettingField, value: Any?, watch: String? = null): Boolean {
        val v = field.accept(value) ?: return false
        if (field.perWatch != (watch != null) || (field.perWatch && packId != null)) return false
        if (watch != null) {
            val k = watchKey(id, field.type == SettingField.Type.SECRET)
            val all = readNested(k)
            write(k, all + (field.key to all[field.key].orEmpty() + (watch to v)))
            return true
        }
        val k = (packId?.let(::packKey) ?: "$id.settings").let { if (field.type == SettingField.Type.SECRET) secretKey(it) else it }
        write(k, read(k) + (field.key to v))
        return true
    }

    private fun packKey(packId: String) = "pack.$packId.variables"
    private fun secretKey(key: String) = key.substringBeforeLast('.') + ".secret"
}

/** A plugin's settings as its page and its code see them: its own fields, then the pack's variables it [Manifest.uses]. */
data class PluginSettings(val own: List<SettingField>, val packId: String?, val packName: String?, val variables: List<SettingField>) {
    val isEmpty: Boolean get() = own.isEmpty() && variables.isEmpty()

    /**
     * The values of its secret fields that are set: masked in every log line and run record ([Secrets]). [owner]: the
     * first watch, whose instance reads a value of before ([SettingValues.perWatch]): masked too.
     */
    fun secrets(store: SettingValues, id: String, owner: String? = null): List<String> {
        val keys = (own + variables).filter { it.type == SettingField.Type.SECRET }.map { it.key }.toSet()
        return values(store, id, owner).filterKeys { it in keys }.values.flatMap { v -> if (v is Map<*, *>) v.values else listOf(v) }
            .mapNotNull { (it as? String)?.takeIf { s -> s.isNotEmpty() } }
    }

    /**
     * Several watches: each own field that is not [SettingField.shared] (nor per-watch already) becomes the instance's
     * own ([SettingField.instance]): kept and shown per watch, read by each instance as one value.
     */
    fun forInstances(): PluginSettings = copy(own = own.map { if (!it.shared && !it.perWatch) it.copy(perWatch = true, instance = true) else it })

    /** Its values as kept, by key (a calendar setting: the id or ids); a per-watch one `{watch id: value}`. What its page shows. [owner]: [SettingValues.perWatch]. */
    fun values(store: SettingValues, id: String, owner: String? = null): Map<String, Any?> =
        packId?.let { store.pack(it, variables) }.orEmpty() + store.own(id, own) + store.perWatch(id, own, owner)

    /**
     * The `settings` object of its code: [values], with a calendar setting as `{id, name}` (null while none is picked)
     * and a calendars setting as a list of them. [names]: the shared calendars' names by id; one that is not shared
     * any more keeps its id with an empty name (it matches no event, so "none picked" never turns into "all").
     */
    fun forCode(store: SettingValues, id: String, names: Map<String, String>, watch: String? = null, owner: String? = null): Map<String, Any?> {
        val kinds = (own + variables).filter { it.isCalendar }.associate { it.key to it.type }
        if (kinds.isEmpty()) return ofInstance(values(store, id, owner), watch)
        fun one(v: Any?): Any? = (v as? String)?.takeIf { it.isNotEmpty() }?.let { mapOf("id" to it, "name" to names[it].orEmpty()) }
        fun shaped(type: SettingField.Type, v: Any?): Any? = if (type == SettingField.Type.CALENDAR) one(v) else (v as? List<*>).orEmpty().mapNotNull(::one)
        val perWatch = own.filter { it.perWatch && !it.instance }.mapTo(HashSet()) { it.key }
        return ofInstance(values(store, id, owner), watch).mapValues { (k, v) ->
            val type = kinds[k] ?: return@mapValues v
            if (k in perWatch) (v as? Map<*, *>).orEmpty().mapValues { (_, x) -> shaped(type, x) } else shaped(type, v)
        }
    }

    /** An instance's view of [values]: each instance field ([SettingField.instance]) as [watch]'s value, else its default. */
    private fun ofInstance(values: Map<String, Any?>, watch: String?): Map<String, Any?> {
        val each = own.filter { it.instance }
        if (each.isEmpty()) return values
        return values + each.associate { f -> f.key to ((values[f.key] as? Map<*, *>)?.get(watch) ?: f.default) }
    }

    companion object {
        /** From plugin [files]: its manifest and its pack's `pack.yaml` (kept with it as [JsModules.PACK_PREFIX]pack.yaml). */
        fun of(m: Manifest, files: Map<String, String>): PluginSettings {
            val pack = files[JsModules.PACK_PREFIX + PackParser.FILE]?.let { PackParser.parse(it).first }
            val vars = pack?.variables.orEmpty().filter { it.key in m.uses }
            return PluginSettings(m.settings, pack?.id, pack?.name, vars)
        }
    }
}
