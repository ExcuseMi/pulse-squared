package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The plugins as providers in the app: the adapters in the [ProviderRegistry] ([PluginProviders]), their triggers,
 * conditions and calendars.
 */
class LivePluginProviders(private val hub: PluginHub, private val scope: CoroutineScope) {
    val declaredConditions = DeclaredConditions(hub.kv)
    val declaredTriggers = DeclaredTriggers(hub.kv)

    /** The plugins' calendars (role DATA): kept in private app data, used while their plugin runs. */
    val calendars = PluginCalendars(java.io.File(hub.context.filesDir, CALENDAR_DIR)) { running(it) }

    val providers = PluginProviders(
        kotlin = {
            hub.runtime.ids().mapNotNull { id ->
                val p = hub.runtime.plugin(id) ?: return@mapNotNull null
                if (runCatching { p.isRuntime }.getOrDefault(false)) return@mapNotNull null
                val state = when (hub.runtime.state(id)) {
                    PluginState.Active -> ProviderState.ON
                    is PluginState.Failed -> ProviderState.FAILED
                    else -> ProviderState.OFF
                }
                KotlinPluginInfo(id, hub.nameOf(id), runCatching { Control.NOTIFICATIONS in p.access.controls }.getOrDefault(false),
                    state, runCatching { p.conditions }.getOrDefault(emptyList()),
                    runCatching { p.actions }.getOrDefault(emptyList()), runCatching { p.triggers }.getOrDefault(emptyList()), content = runCatching { p.content }.getOrDefault(emptyList()))
            }
        },
        js = { JsRuntimePlugin.providedSources() },
        declaredConditions = declaredConditions,
        calendars = { calendars.of(it) },
        declaredTriggers = declaredTriggers,
        implicitContent = { runCatching { io.github.excusemi.pulsesquared.providers.core.ContentStore(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(hub.context)).implicit() }.getOrDefault(emptySet()) },
    )

    /** `PluginHost.declareTriggers` of a Kotlin plugin: kept (also while it is off). */
    fun declareTriggers(provider: ProviderId, pluginId: String, list: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec>) {
        if (!declaredTriggers.declare(provider, list)) return
        hub.log(pluginId, "triggers: " + list.joinToString { it.id }.ifEmpty { "none" })
        ProviderRegistry.app.refresh()
    }

    /**
     * `PluginHost.fireTrigger` and `triggers.fire`: only a declared trigger of a running plugin ([PluginTriggers.check]).
     * A refused fire is a log line and kept for Remote help; a fired one is a TRIGGER_FIRED event by [actor].
     */
    fun fireTrigger(provider: ProviderId, name: String, actor: Actor, id: String, watch: String?, fields: Map<String, String>): io.github.excusemi.pulsesquared.plugin.api.PluginResult<Unit> {
        val key = io.github.excusemi.pulsesquared.providers.core.SourceKeys.of(provider, id)
        if (!running(provider)) return io.github.excusemi.pulsesquared.plugin.api.PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.STOPPED, "$name is off")
        val p = ProviderRegistry.app.provider(provider)?.takeIf { it.triggers.any { t -> t.id == id } } ?: ProviderRegistry.app.refresh().firstOrNull { it.id == provider }
        return when (val r = PluginTriggers.check(p?.triggers.orEmpty(), id, fields)) {
            is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Failed -> {
                io.github.excusemi.pulsesquared.providers.core.LiveTriggers.refused(key, r.message, name)
                r
            }
            is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok -> {
                io.github.excusemi.pulsesquared.providers.core.LiveTriggers.fire(key, watch, r.value, actor, name)
                io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok(Unit)
            }
        }
    }

    /** Whether [provider]'s plugin runs now: its facts count and its calendars are used only then. */
    fun running(provider: ProviderId): Boolean = when (provider.kind) {
        "plugin" -> hub.runtime.state(provider.value.removePrefix("plugin:")) == PluginState.Active
        "js" -> JsRuntimePlugin.providedSources()?.any { it.id == provider.value.removePrefix("js:") && it.running } == true
        else -> false
    }

    /** [provider] as the registry has it now, refreshed once when it is not listed as on with condition [id]. */
    private fun declaredFor(provider: ProviderId, id: String): List<io.github.excusemi.pulsesquared.providers.core.ConditionSpec> {
        val p = ProviderRegistry.app.provider(provider)
        if (p != null && p.state == ProviderState.ON && p.conditions.any { it.id == id }) return p.conditions
        val fresh = ProviderRegistry.app.refresh().firstOrNull { it.id == provider }
        return if (fresh?.state == ProviderState.ON) fresh.conditions else emptyList()
    }

    /** `PluginHost.setCondition` and `conditions.set`: only a declared condition of a running plugin. */
    fun setCondition(provider: ProviderId, id: String, value: Boolean?, validForMs: Long?): io.github.excusemi.pulsesquared.plugin.api.PluginResult<Unit> =
        PluginFacts.set(FactStore.app, provider, declaredFor(provider, id), id, value, validForMs, System.currentTimeMillis())

    /** `PluginHost.declareConditions` of a Kotlin plugin: kept; facts it no longer declares are unknown. */
    fun declareConditions(provider: ProviderId, pluginId: String, list: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec>) {
        if (!declaredConditions.declare(provider, list)) return
        hub.log(pluginId, "conditions: " + list.joinToString { it.id }.ifEmpty { "none" })
        PluginFacts.sync(FactStore.app, ProviderRegistry.app.refresh())
    }

    /** `PluginHost.publishCalendar` and `calendars.publish`: kept, a line when it changed, and the calendars' users told. */
    fun publishCalendar(provider: ProviderId, pluginId: String, plugin: String, id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): io.github.excusemi.pulsesquared.plugin.api.PluginResult<Unit> {
        val r = calendars.publish(provider, plugin, id, name, events, System.currentTimeMillis())
        return when (r) {
            is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Failed -> {
                hub.log(pluginId, "calendar $id not published: ${r.message}")
                r
            }
            is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok -> {
                r.value?.let { line -> hub.log(pluginId, line); calendarsChanged() }
                io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok(Unit)
            }
        }
    }

    fun removeCalendar(provider: ProviderId, pluginId: String, id: String) {
        if (!calendars.remove(provider, id)) return
        hub.log(pluginId, "calendar $id removed")
        calendarsChanged()
    }

    /** The plugins' calendars changed (published, removed, a plugin started or stopped): the registry, Manage calendars, the routines and facts follow. */
    private fun calendarsChanged() {
        ProviderRegistry.app.refresh()
        runCatching { JsRuntimePlugin.pluginCalendarsChanged() }
        runCatching { io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRuntime.poke(hub.context) }
    }

    /** A plugin started or stopped: its facts are unknown while it does not run, and its calendars follow. */
    private fun runningChanged(provider: ProviderId?, why: String) {
        val list = ProviderRegistry.app.refresh()
        PluginFacts.sync(FactStore.app, list)
        if (provider == null || calendars.of(provider).isNotEmpty()) {
            if (calendars.published().isNotEmpty()) {
                AppLog.log(LogSource.App, "Plugin calendars: " + (provider?.let { "$it $why" } ?: why) + ", " +
                    calendars.published().count { running(ProviderId(it.provider)) } + " of " + calendars.published().size + " used")
                calendarsChanged()
            }
        }
    }

    /** Registers the adapters and follows the plugins starting and stopping. Once, at the hub's start. */
    fun install() {
        current = this
        ProviderRegistry.app.register(providers)
        io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.add(calendars)
        JsRuntimePlugin.pluginCalendars = { calendars.rows() }
        JsRuntimePlugin.onUserPluginRunning ={ id, on -> scope.launch { runningChanged(ProviderId.js(id), if (on) "runs" else "stopped") } }
        scope.launch {
            var before: Map<String, PluginState> = emptyMap()
            hub.runtime.states.collect { now ->
                val changed = (now.keys + before.keys).filter { (now[it] == PluginState.Active) != (before[it] == PluginState.Active) }
                before = now
                // The runtime's own state is every JS plugin's.
                changed.forEach { id -> runningChanged(if (id == JsRuntimePlugin.RUNTIME_ID) null else ProviderId.plugin(id), if (now[id] == PluginState.Active) "runs" else "stopped") }
            }
        }
    }

    companion object {
        const val CALENDAR_DIR = "plugin_calendars"

        /** The app's instance once installed (Remote help reads the plugins' calendars). */
        @Volatile var current: LivePluginProviders? = null
    }
}
