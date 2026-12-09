package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale

/**
 * The app's own state as `_CHANGED` events (the watch's is [WatchFacts]): each is emitted only when the context does
 * not say it already, so a restart or a repeated check adds nothing. Android-free.
 */
object StateFacts {
    const val STATE = "state"
    const val WHY = "why"
    const val PORT = "port"
    const val AUTO = "auto"

    /** [kind] with [fields] by [actor] (for [watch], "" none), unless the context already says exactly that. */
    fun post(kind: EventKind, actor: Actor, fields: Map<String, EventField>, watch: String = ""): Event? {
        val w = watch.takeIf { it.isNotEmpty() }
        if (StateNames.says(Events.context.value, kind, actor, fields, w)) return null
        return Events.emit(kind, actor, fields, watch = watch)
    }

    /** A plugin's state word: ON, OFF, PAUSED (on, waiting for a dependency), FAILED, INCOMPATIBLE; and why. */
    fun pluginFields(state: PluginState, paused: Boolean): Map<String, EventField> = when {
        paused -> mapOf(STATE to EventField("PAUSED"))
        state == PluginState.Active -> mapOf(STATE to EventField("ON"))
        state == PluginState.Off -> mapOf(STATE to EventField("OFF"))
        state is PluginState.Failed -> mapOf(STATE to EventField("FAILED"), WHY to EventField(state.reason))
        state is PluginState.Incompatible -> mapOf(STATE to EventField("INCOMPATIBLE"), WHY to EventField("built for ${state.pluginVersion}"))
        else -> mapOf(STATE to EventField(state.toString()))
    }

    fun plugin(actor: Actor, state: PluginState, paused: Boolean): Event? = post(EventKind.PLUGIN_STATE_CHANGED, actor, pluginFields(state, paused))

    /** The tide port the app put on [watch]. */
    fun tidePort(watch: String, actor: Actor, port: String, auto: Boolean): Event? =
        post(EventKind.TIDE_PORT_CHANGED, actor, mapOf(PORT to EventField(port), AUTO to EventField(auto)), watch)

    /** The three locale states of [locale] (README "Context"); "" for a part the phone has none of. */
    fun localeFields(locale: PluginLocale): Map<EventKind, Map<String, EventField>> = mapOf(
        EventKind.LOCALE_CHANGED to mapOf(
            "language_tags" to EventField(locale.languageTags.joinToString(",")),
            "app_language" to EventField(locale.appLanguage.orEmpty()),
            "region" to EventField(locale.region.orEmpty()),
            "first_day_of_week" to EventField(locale.firstDayOfWeek.name),
        ),
        EventKind.UNITS_CHANGED to mapOf(
            "hour24" to EventField(locale.hour24),
            "measurement_system" to EventField(locale.measurementSystem.name),
            "temperature_unit" to EventField(locale.temperatureUnit.name),
        ) + locale.units.map { (k, v) -> "unit.$k" to EventField(v) },
        EventKind.TIMEZONE_CHANGED to mapOf("time_zone" to EventField(locale.timeZone)),
    )

    /** Each locale state of [locale] the context does not say yet. */
    fun locale(locale: PluginLocale): List<Event> =
        localeFields(locale).mapNotNull { (kind, fields) -> post(kind, Actor.app(), fields) }
}
