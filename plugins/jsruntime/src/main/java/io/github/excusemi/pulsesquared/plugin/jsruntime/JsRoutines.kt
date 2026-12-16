package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * A JS plugin's calls for routines (plugin interface 0.5.0): `moments.publish`, `triggers.fire`, `triggers.update`,
 * `triggers.end`, `facts.set`, `options.set` and `routines.uses`, each checked against manifest.yaml `provides`. Pure:
 * the checks give the call's arguments again in one shape, which the runner hands to the app ([JsSourceCalls.routine]).
 */
object JsRoutines {
    const val PUBLISH = "moments.publish"
    const val FIRE = "triggers.fire"
    const val UPDATE = "triggers.update"
    const val END = "triggers.end"
    const val FACT = "facts.set"
    const val OPTIONS = "options.set"
    const val USES = "routines.uses"
    val NAMES = setOf(PUBLISH, FIRE, UPDATE, END, FACT, OPTIONS, USES)

    const val KEY_MAX = 200
    const val VALUE_MAX = 500
    const val MAX_MOMENTS = 500
    const val MAX_OPTIONS = 100
    const val LABEL_MAX = 80

    private fun obj(argsJson: String): JsonObject = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()
    private fun JsonObject.str(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive }?.asString?.trim()

    /** [argsJson] of call [name] checked against [m]: the arguments as the app takes them. Throws [JsRefused]. */
    fun check(m: Manifest, name: String, argsJson: String): String {
        val a = obj(argsJson)
        val r = m.routines
        return when (name) {
            PUBLISH -> {
                val t = trigger(r, a, name, moment = true)
                val list = a.get("list")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw JsRefused("$name(trigger, list): list is a list of {key, at}")
                if (list.size() > MAX_MOMENTS) throw JsRefused("$name: at most $MAX_MOMENTS moments")
                JsonObject().apply {
                    addProperty("trigger", t.id)
                    add("list", JsonArray().apply { list.forEachIndexed { i, e -> add(occurrence(t, e, "$name: list[$i]", moment = true)) } })
                }.toString()
            }
            FIRE, UPDATE -> {
                val t = trigger(r, a, name, moment = false)
                if (name == UPDATE && t.shape != "mirror") throw JsRefused("$name: ${t.id} is not a mirror trigger (shape: mirror)")
                occurrence(t, a, name, moment = false).apply {
                    addProperty("trigger", t.id)
                    a.str("watch")?.ifEmpty { null }?.let { addProperty("watch", it) }
                }.toString()
            }
            END -> {
                val t = trigger(r, a, name, moment = false)
                val key = a.str("key")?.ifEmpty { null }?.take(KEY_MAX) ?: throw JsRefused("$name(trigger, key): a key")
                JsonObject().apply { addProperty("trigger", t.id); addProperty("key", key) }.toString()
            }
            FACT -> fact(r, a)
            OPTIONS -> {
                val t = trigger(r, a, name, moment = null)
                val param = a.str("param").orEmpty()
                val p = t.params.firstOrNull { it.id == param } ?: throw JsRefused("$name: param is one of ${t.params.joinToString { it.id }}")
                if (p.type != "enum" || !p.dynamic) throw JsRefused("$name: ${p.id} is not a dynamic enum (dynamic: true)")
                val list = a.get("list")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw JsRefused("$name(trigger, param, list): list is a list of {id, label}")
                if (list.size() > MAX_OPTIONS) throw JsRefused("$name: at most $MAX_OPTIONS options")
                JsonObject().apply {
                    addProperty("trigger", t.id); addProperty("param", p.id)
                    add("list", JsonArray().apply {
                        list.forEachIndexed { i, e ->
                            val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: throw JsRefused("$name: list[$i] is {id, label}")
                            val id = o.str("id")?.ifEmpty { null }?.take(KEY_MAX) ?: throw JsRefused("$name: list[$i].id missing")
                            add(JsonObject().apply { addProperty("id", id); addProperty("label", (o.str("label")?.ifEmpty { null } ?: id).take(LABEL_MAX)) })
                        }
                    })
                }.toString()
            }
            USES -> JsonObject().apply { addProperty("trigger", trigger(r, a, name, moment = null).id) }.toString()
            else -> throw JsRefused("unknown call $name")
        }
    }

    private fun trigger(r: ManifestRoutines, a: JsonObject, name: String, moment: Boolean?): RoutineTrigger {
        val id = a.str("trigger").orEmpty()
        val list = r.triggers.filter { moment == null || (it.shape == "moment") == moment }
        val what = if (moment == true) "provides.moments" else "provides.triggers"
        if (list.isEmpty()) throw JsRefused("$name: $id is not declared (manifest.yaml $what)")
        return list.firstOrNull { it.id == id } ?: throw JsRefused("$name: trigger is one of ${list.joinToString { it.id }}")
    }

    private fun instant(e: JsonElement?, what: String): Long? {
        if (e == null || e.isJsonNull) return null
        val d = runCatching { e.asDouble }.getOrNull()
        if (d == null || d.isNaN() || d < 0) throw JsRefused("$what is epoch milliseconds or a Date")
        return d.toLong()
    }

    /** One moment or fire: key, at (moments) or until (fires), attrs on the trigger's params, values it declares. */
    private fun occurrence(t: RoutineTrigger, e: JsonElement, at: String, moment: Boolean): JsonObject {
        val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: throw JsRefused("$at is {key, ...}")
        val key = o.str("key")?.ifEmpty { null } ?: throw JsRefused("$at.key missing")
        if (key.length > KEY_MAX) throw JsRefused("$at.key is at most $KEY_MAX characters")
        return JsonObject().apply {
            addProperty("key", key)
            if (moment) {
                addProperty("at", instant(o.get("at"), "$at.at") ?: throw JsRefused("$at.at missing"))
                instant(o.get("end"), "$at.end")?.let { addProperty("end", it) }
            } else instant(o.get("until"), "$at.until")?.let { addProperty("until", it) }
            o.get("attrs")?.takeIf { !it.isJsonNull }?.let { x ->
                if (!x.isJsonObject) throw JsRefused("$at.attrs is {param: [ids]}")
                add("attrs", JsonObject().apply {
                    x.asJsonObject.entrySet().forEach { (k, v) ->
                        if (t.params.none { it.id == k }) throw JsRefused("$at.attrs: $k is not a param of ${t.id}")
                        val ids = if (v.isJsonArray) v.asJsonArray.map { it.asString } else listOf(v.asString)
                        add(k, JsonArray().apply { ids.forEach { add(it.take(KEY_MAX)) } })
                    }
                })
            }
            o.get("values")?.takeIf { !it.isJsonNull }?.let { x ->
                if (!x.isJsonObject) throw JsRefused("$at.values is {id: value}")
                add("values", JsonObject().apply {
                    x.asJsonObject.entrySet().forEach { (k, v) ->
                        val spec = t.values.firstOrNull { it.id == k } ?: throw JsRefused("$at.values: $k is not declared (one of ${t.values.joinToString { it.id }})")
                        if (v.isJsonNull) return@forEach
                        if (!v.isJsonPrimitive) throw JsRefused("$at.values.$k is a text or a number")
                        val s = if (spec.type == "text") v.asString.take(VALUE_MAX) else v.asDouble.let { d -> if (d.isNaN()) throw JsRefused("$at.values.$k is a number") else d.toLong().toString() }
                        addProperty(k, s)
                    }
                })
            }
        }
    }

    private fun fact(r: ManifestRoutines, a: JsonObject): String {
        val id = a.str("id").orEmpty()
        if (r.facts.isEmpty()) throw JsRefused("$FACT: fact $id is not declared (manifest.yaml provides.facts)")
        val f = r.fact(id) ?: throw JsRefused("$FACT: id is one of ${r.facts.joinToString { it.id }}")
        val v = a.get("value")?.takeIf { !it.isJsonNull }
        val minutes = a.get("validMinutes")?.takeIf { !it.isJsonNull }?.let { n ->
            val d = runCatching { n.asDouble }.getOrNull()
            if (d == null || d.isNaN() || d <= 0 || d > ManifestRoutines.MAX_VALID_MINUTES) throw JsRefused("$FACT: validMinutes from 1 to ${ManifestRoutines.MAX_VALID_MINUTES}")
            d
        } ?: f.validMinutes?.toDouble()
        return JsonObject().apply {
            addProperty("id", f.id)
            addProperty("type", f.type)
            minutes?.let { addProperty("validMs", (it * 60_000).toLong()) }
            if (v == null) return@apply
            if (!v.isJsonPrimitive) throw JsRefused("$FACT: value is a ${f.type} or null")
            val p = v.asJsonPrimitive
            when (f.type) {
                "bool" -> if (p.isBoolean) addProperty("value", p.asBoolean) else throw JsRefused("$FACT: ${f.id} is true, false or null")
                "number" -> if (p.isNumber && !p.asDouble.isNaN()) addProperty("value", p.asDouble) else throw JsRefused("$FACT: ${f.id} is a number or null")
                "time" -> if (p.isNumber && p.asDouble >= 0) addProperty("value", p.asDouble.toLong()) else throw JsRefused("$FACT: ${f.id} is a time (epoch ms or a Date) or null")
                "enum" -> if (p.asString in f.options) addProperty("value", p.asString) else throw JsRefused("$FACT: ${f.id} is one of ${f.options.joinToString()}")
                else -> addProperty("value", p.asString.take(VALUE_MAX))
            }
        }.toString()
    }
}

/** What a JS plugin's calls reach of the app ([JsRuntimePlugin] gives them): calendars, watch content and routines. */
interface JsSourceCalls {
    /** `calendars.publish` (checked, [JsProvides]): null when the app took it, else why not. */
    fun publishCalendar(id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): String? = "this app has no calendars from plugins"

    /** `content.set` (checked, [JsContent]): null when the app took it (it logs how the write ended), else why not. */
    fun setContent(slot: String, value: String, watch: String?): String? = "this app has no watch content for plugins"

    /** A routines call [name] ([JsRoutines], checked): the app's answer as JSON, or why it refused (a failure). */
    fun routine(name: String, json: String): Result<String> = Result.failure(IllegalStateException("this app has no routines for plugins"))
}
