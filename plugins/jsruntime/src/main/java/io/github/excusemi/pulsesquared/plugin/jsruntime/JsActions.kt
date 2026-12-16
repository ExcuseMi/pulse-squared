package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.Gson
import com.google.gson.JsonObject

/**
 * A JS plugin's actions (plugin interface 0.5.0): manifest.yaml `provides.actions` and `actions.on(id, async (params,
 * ctx) => "result text")`. The app runs one in a person's binding ([JsRuntimePlugin.runAction]); the handler's result,
 * or its error, comes back through `actions.done` with the run's ticket, now or after the code awaited a request.
 * Pure: the checks.
 */
object JsActions {
    const val ON = "actions.on"
    const val DONE = "actions.done"
    /** The longest result text kept (the binding's last run, the App log). */
    const val TEXT_MAX = 200

    // Why a run did not happen: technical words, as a plugin result's message is (the binding's last run, the App log).
    const val OFF = "the plugins are off"
    fun notRunning(id: String) = "$id is not running"
    fun noAction(id: String, action: String) = "$id has no action $action"
    fun noHandler(id: String, action: String) = "$id has no handler for $action (actions.on)"
    fun noResult(ms: Long) = "no result in ${ms / 1000} s"

    /** One handler's end: [ok] it returned ([text] its result) or threw ([text] why). */
    data class Done(val ticket: String, val ok: Boolean, val text: String)

    private fun obj(argsJson: String): JsonObject = runCatching { Gson().fromJson(argsJson, JsonObject::class.java) }.getOrNull() ?: JsonObject()

    /** `actions.on(id)` of [m]: the id, refused when `provides.actions` does not declare it. */
    fun on(m: Manifest, argsJson: String): String {
        val id = obj(argsJson).get("id")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        val actions = m.routines.actions
        if (actions.isEmpty()) throw JsRefused("$ON: action $id is not declared (manifest.yaml provides.actions)")
        if (actions.none { it.id == id }) throw JsRefused("$ON: id is one of ${actions.joinToString { it.id }}")
        return id
    }

    /** `actions.done`, sent by the prelude only. */
    fun done(argsJson: String): Done {
        val a = obj(argsJson)
        return Done(
            a.get("ticket")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
            a.get("ok")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
            a.get("text")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty().take(TEXT_MAX),
        )
    }

    /** The params a handler gets: each of the action's params by its id, typed as the param says (a number, true or false, a text). */
    fun paramsJson(spec: RoutineAction?, params: Map<String, String>): String = JsonObject().apply {
        for ((k, v) in params) {
            when (spec?.params?.firstOrNull { it.id == k }?.type) {
                "number", "duration" -> v.toDoubleOrNull()?.let { addProperty(k, it) } ?: addProperty(k, v)
                "switch" -> addProperty(k, v == "true")
                else -> addProperty(k, v)
            }
        }
    }.toString()

    /** The ctx a handler gets: the watch, the trigger in words and the binding's id. */
    fun ctxJson(watch: String?, trigger: String, binding: String): String = JsonObject().apply {
        addProperty("watch", watch)
        addProperty("trigger", trigger)
        addProperty("binding", binding)
    }.toString()
}
