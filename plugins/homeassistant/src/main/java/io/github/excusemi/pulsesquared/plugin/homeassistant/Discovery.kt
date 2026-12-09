package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SettingType
import io.github.excusemi.pulsesquared.plugin.api.WatchValues

/**
 * Home Assistant MQTT discovery for one watch, built only from what the host says: the watch's capabilities, its
 * setting catalogue and its last values. One device per watch; entities only for what that watch has.
 */
class Discovery(
    private val topics: Topics,
    private val pluginVersion: String,
    /** Health entities too ("Share health data with Home Assistant"). */
    private val health: Boolean = true,
) {
    /** Config topic to retained JSON payload, in a stable order. */
    fun build(watch: PairedWatch, values: WatchValues, catalog: List<SettingInfo>, unsupported: Set<String> = emptySet()): Map<String, String> {
        val w = watch.id
        val out = LinkedHashMap<String, String>()
        val device = device(watch, values)
        fun put(component: String, obj: String, name: String, extra: Map<String, Any?>) {
            val m = LinkedHashMap<String, Any?>()
            m["name"] = name
            m["unique_id"] = topics.uniqueId(w, obj)
            m["availability"] = listOf(mapOf("topic" to topics.bridgeAvailability), mapOf("topic" to topics.availability(w)))
            m["availability_mode"] = "all"
            m["device"] = device
            m["origin"] = ORIGIN + ("sw_version" to pluginVersion)
            extra.forEach { (k, v) -> if (v != null) m[k] = v }
            out[topics.config(component, w, obj)] = Json.write(m)
        }

        for (e in Entities.valuesFor(watch.capabilities, health, unsupported)) {
            val extra = linkedMapOf<String, Any?>(
                "state_topic" to topics.state(w, e.obj),
                "device_class" to e.deviceClass,
                "unit_of_measurement" to e.unit,
                "state_class" to e.stateClass,
                "icon" to e.icon,
                "entity_category" to e.category,
            )
            if (e.component == "binary_sensor") { extra["payload_on"] = SettingValue.ON; extra["payload_off"] = SettingValue.OFF }
            // Only read on first discovery: the id the mobile app integration used ([ValueEntity.entityId]).
            extra["default_entity_id"] = Entities.defaultEntityId(e, watch.name)
            put(e.component, e.obj, e.name, extra)
        }

        for (s in catalog) {
            val obj = "setting_" + s.key
            val base = linkedMapOf<String, Any?>(
                "state_topic" to topics.settingState(w, s.key),
                "command_topic" to topics.settingSet(w, s.key),
                "entity_category" to "config",
            )
            val name = label(s.label)
            when (s.type) {
                SettingType.CHOICE -> if (s.choices.isNotEmpty()) put("select", obj, name, base + ("options" to s.choices))
                SettingType.BOOL -> put(
                    "switch", obj, name,
                    base + mapOf("payload_on" to SettingValue.ON, "payload_off" to SettingValue.OFF, "state_on" to SettingValue.ON, "state_off" to SettingValue.OFF),
                )
                SettingType.WHOLE -> {
                    val only = s.only
                    val range = s.range
                    when {
                        only != null -> if (only.isNotEmpty()) put("select", obj, name, base + ("options" to only.sorted().map { it.toString() }))
                        range != null -> put("number", obj, name, base + mapOf("min" to range.first, "max" to range.last, "step" to 1, "mode" to "box"))
                        else -> put("number", obj, name, base + mapOf("min" to Int.MIN_VALUE, "max" to Int.MAX_VALUE, "step" to 1, "mode" to "box"))
                    }
                }
                // Home Assistant has no MQTT time entity: a text with the HH:MM pattern.
                SettingType.TIME -> put("text", obj, name, base + mapOf("min" to 5, "max" to 5, "pattern" to SettingValue.TIME_PATTERN))
            }
        }

        if (Capability.NOTIFICATIONS in watch.capabilities) {
            put(
                "notify", "notify", "Notification",
                mapOf("command_topic" to topics.notify(w), "command_template" to NOTIFY_TEMPLATE, "icon" to "mdi:message-text"),
            )
        }
        put(
            "event", "button", "Button",
            mapOf("state_topic" to topics.button(w), "event_types" to listOf(EVENT_PRESS), "icon" to "mdi:gesture-tap-button"),
        )
        // A device trigger as well, so "the watch button was pressed" is offered in the automation editor.
        out[topics.config("device_automation", w, "button_press")] = Json.write(
            linkedMapOf(
                "automation_type" to "trigger", "type" to "button_short_press", "subtype" to "button_1",
                "topic" to topics.button(w), "payload" to Bridge.BUTTON_PAYLOAD, "device" to device,
                "origin" to ORIGIN + ("sw_version" to pluginVersion),
            ),
        )
        put(
            "button", "refresh", "Read values",
            mapOf("command_topic" to topics.refresh(w), "payload_press" to "PRESS", "icon" to "mdi:refresh", "entity_category" to "diagnostic"),
        )
        put(
            "sensor", "last_command", "Last command",
            mapOf(
                "state_topic" to topics.result(w), "value_template" to "{{ value_json.status }}",
                "json_attributes_topic" to topics.result(w), "icon" to "mdi:console", "entity_category" to "diagnostic",
            ),
        )
        return out
    }

    private fun device(watch: PairedWatch, values: WatchValues): Map<String, Any?> {
        val model = model(watch, values)
        val m = linkedMapOf<String, Any?>(
            "identifiers" to listOf(topics.deviceId(watch.id)),
            "name" to watch.name.ifBlank { model },
            "manufacturer" to "CASIO",
            "model" to model,
        )
        (values["watch.firmware"] as? String)?.takeIf { it.isNotBlank() }?.let { m["sw_version"] = it }
        return m
    }

    companion object {
        const val EVENT_PRESS = "press"

        /**
         * What Home Assistant's notify entity sends: the message as it is ([NotifyPayload]: "Title\nText" or JSON with
         * more fields). Its MQTT notify fills only `value` (the message) and drops a `title`; any other name in the
         * template is undefined and fails the action.
         */
        const val NOTIFY_TEMPLATE = "{{ value }}"

        /** The template variables Home Assistant's MQTT notify entity passes to [NOTIFY_TEMPLATE]. */
        val NOTIFY_TEMPLATE_VARIABLES = setOf("value", "this")
        const val ORIGIN_NAME = "Pulse Squared Home Assistant plugin"
        private val ORIGIN = mapOf("name" to ORIGIN_NAME, "support_url" to "https://github.com/ExcuseMi/pulse-squared/blob/main/docs/homeassistant.md")

        /**
         * The model the device of [watch] shows: the exact model the person picked (or the family) from the host,
         * else the watch's own model id, else its name without "CASIO".
         */
        fun model(watch: PairedWatch, values: WatchValues): String =
            watch.model.takeIf { it.isNotBlank() }
                ?: (values["watch.model"] as? String)?.takeIf { it.isNotBlank() } ?: watch.name.removePrefix("CASIO").trim().ifEmpty { watch.name }

        /** "watch_face" to "Watch face"; the host's label ("Watch face") stays as it is. */
        fun label(key: String): String = key.replace('_', ' ').replace('.', ' ').trim().replaceFirstChar { it.uppercase() }
    }
}
