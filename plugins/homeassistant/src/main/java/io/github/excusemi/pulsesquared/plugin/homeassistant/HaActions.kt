package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.ActionSpec
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.SourceField

/**
 * The plugin's actions for the app's bindings (plugin interface 0.4.20): turn on a scene (`scene.turn_on`) or run a
 * script (`script.turn_on`), through Home Assistant's websocket (the address and token on the plugin's page). Each
 * call is a log line. Without the websocket the step fails and says so.
 */
class HaActions(private val channel: () -> HaChannel?, private val log: (String) -> Unit) {
    suspend fun run(id: String, params: Map<String, String>): PluginResult<String> {
        if (id == NOTIFY) return notify(params)
        val domain = when (id) {
            SCENE -> "scene"
            SCRIPT -> "script"
            else -> return PluginResult.Failed(FailReason.NOT_SUPPORTED, "no action $id")
        }
        val entity = entityOf(domain, params[ENTITY]) ?: return PluginResult.Failed(FailReason.INVALID, "an entity id like $domain.evening")
        val ch = channel()?.takeIf { it.ready }
            ?: return PluginResult.Failed(FailReason.NOT_CONNECTED, "Home Assistant's address and token are not set, or it is not reached now").also { log("Action $domain.turn_on $entity: not connected") }
        val reply = ch.call(message(domain, entity))
        return if (reply.success) {
            log("Action $domain.turn_on $entity: done")
            PluginResult.Ok("$entity on")
        } else {
            log("Action $domain.turn_on $entity: refused (${reply.code})")
            PluginResult.Failed(FailReason.INVALID, "Home Assistant: ${reply.error ?: reply.code ?: "refused"}")
        }
    }

    /**
     * The app's "Send a message" by Home Assistant: `notify.<service>` with the message and a title. Not listed as a
     * step of its own ([specs]); the log names the service, never the text.
     */
    private suspend fun notify(params: Map<String, String>): PluginResult<String> {
        val service = serviceOf(params[SERVICE]) ?: return PluginResult.Failed(FailReason.INVALID, "a notify service like mobile_app_pixel")
        val text = params[MESSAGE].orEmpty()
        if (text.isBlank()) return PluginResult.Failed(FailReason.INVALID, "no message")
        val ch = channel()?.takeIf { it.ready }
            ?: return PluginResult.Failed(FailReason.NOT_CONNECTED, "Home Assistant is not connected").also { log("Notify notify.$service: not connected") }
        val reply = ch.call(notifyMessage(service, params[TITLE].orEmpty(), text))
        return if (reply.success) {
            log("Notify notify.$service: sent")
            PluginResult.Ok("notify.$service")
        } else {
            log("Notify notify.$service: refused (${reply.code})")
            PluginResult.Failed(FailReason.INVALID, "Home Assistant: ${reply.error ?: reply.code ?: "refused"}")
        }
    }

    companion object {
        const val NOTIFY = "notify"
        const val SERVICE = "service"
        const val TITLE = "title"
        const val MESSAGE = "message"

        /** "notify.mobile_app_x" or "mobile_app_x" as the service name; null when it is not one. */
        fun serviceOf(raw: String?): String? = raw?.trim()?.lowercase()?.removePrefix("notify.")?.takeIf { Regex("[a-z0-9_]{1,100}").matches(it) }

        fun notifyMessage(service: String, title: String, text: String): Map<String, Any?> = mapOf(
            "type" to "call_service", "domain" to "notify", "service" to service,
            "service_data" to (mapOf("message" to text) + (if (title.isNotBlank()) mapOf("title" to title) else emptyMap())),
        )

        const val SCENE = "scene_on"
        const val SCRIPT = "script_run"
        const val ENTITY = "entity"

        /** The person's [raw] entity as `<domain>.<id>`: "evening" or "scene.evening"; null when it is not one. */
        fun entityOf(domain: String, raw: String?): String? {
            val t = raw?.trim()?.lowercase().orEmpty()
            if (t.isEmpty()) return null
            val full = if ('.' in t) t else "$domain.$t"
            return full.takeIf { Regex("$domain\\.[a-z0-9_]+").matches(it) }
        }

        fun message(domain: String, entity: String): Map<String, Any?> =
            mapOf("type" to "call_service", "domain" to domain, "service" to "turn_on", "target" to mapOf("entity_id" to entity))

        fun specs(t: (String) -> String) = listOf(
            ActionSpec(SCENE, t("action_scene"), t("action_scene_about"), listOf(SourceField(ENTITY, t("action_scene_entity")).needed())),
            ActionSpec(SCRIPT, t("action_script"), t("action_script_about"), listOf(SourceField(ENTITY, t("action_script_entity")).needed())),
        )
    }
}
