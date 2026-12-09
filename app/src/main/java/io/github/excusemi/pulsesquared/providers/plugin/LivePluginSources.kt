package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.WhenFacts
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.PluginKind
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.PhoneReminders
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.SourceMessage
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The plugins' sources in the app: the adapters in the [ProviderRegistry], the route every plugin notification takes
 * ([PluginSources]) and its rechecks of held messages (when a watch connects, when a "When" fact changes, and at the
 * earliest deadline while the app runs).
 */
class LivePluginSources(private val hub: PluginHub, private val scope: CoroutineScope) {
    val declared = DeclaredSources(hub.kv)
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
                    runCatching { p.provides?.sources }.getOrNull(), state, runCatching { p.conditions }.getOrDefault(emptyList()),
                    runCatching { p.actions }.getOrDefault(emptyList()), runCatching { p.triggers }.getOrDefault(emptyList()), content = runCatching { p.content }.getOrDefault(emptyList()))
            }
        },
        js = { JsRuntimePlugin.providedSources() },
        declared = declared,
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

    /** The plugins' calendars changed (published, removed, a plugin started or stopped): the registry, Manage calendars, reminders and facts follow. */
    private fun calendarsChanged() {
        ProviderRegistry.app.refresh()
        runCatching { JsRuntimePlugin.pluginCalendarsChanged() }
        runCatching { io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersRunner.poke(hub.context, "calendars changed") }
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

    private val env = object : PluginRouteEnv {
        override fun now() = System.currentTimeMillis()
        override fun snapshot(watch: String) = LiveConditions(hub.context, watch).snapshot()
        override fun showsNotifications(watch: String) = TabCaps.of(hub.watchName(WatchId(watch)).orEmpty()).notifications
        override fun connected(watch: String) = hub.isConnected(WatchId(watch))
        override fun sendPhone(watch: String, source: SourceRef, msg: SourceMessage): String? =
            PhoneReminders.show(hub.context, watch, source.key, msg.key.orEmpty(), msg.app ?: source.provider.name, msg.title, msg.text)
        override fun sender(provider: ProviderId): WatchSend? = senderOf(provider)
        override fun watches(): List<String> = WhenRunner.watches(hub.context).filter { it != SourceStore.ALL }
        override fun log(line: String) = AppLog.log(LogSource.App, line)
    }

    val sources = PluginSources(SourceStore(hub.watchStore), WhenRunner.store(hub.context), ProviderRegistry.app, env)

    /**
     * The write of a held message: the plugin's own request through the watch queue (a JS plugin's by the runtime, as
     * that plugin); null while the plugin is off, so it waits until its deadline.
     */
    private fun senderOf(provider: ProviderId): WatchSend? {
        val (pluginId, actor) = when (provider.kind) {
            "plugin" -> {
                val id = provider.value.removePrefix("plugin:")
                if (hub.runtime.state(id) != PluginState.Active) return null
                id to hub.actorOf(id)
            }
            "js" -> {
                val id = provider.value.removePrefix("js:")
                val p = JsRuntimePlugin.providedSources()?.firstOrNull { it.id == id && it.running } ?: return null
                JsRuntimePlugin.RUNTIME_ID to Actor.plugin(p.id, p.name, p.version, PluginKind.USER).copy(via = listOf(JsRuntimePlugin.RUNTIME_ID))
            }
            else -> return null
        }
        return hubSender(hub, pluginId, actor, null)
    }

    private var timer: Job? = null

    /** Registers the adapters and starts the rechecks. Once, at the hub's start. */
    fun install() {
        current = this
        ProviderRegistry.app.register(providers)
        io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarData.add(calendars)
        JsRuntimePlugin.pluginCalendars = { calendars.rows() }
        JsRuntimePlugin.onUserPluginRunning = { id, on -> scope.launch { runningChanged(ProviderId.js(id), if (on) "runs" else "stopped") } }
        scope.launch {
            var before: Map<String, PluginState> = emptyMap()
            hub.runtime.states.collect { now ->
                val changed = (now.keys + before.keys).filter { (now[it] == PluginState.Active) != (before[it] == PluginState.Active) }
                before = now
                // The runtime's own state is every JS plugin's.
                changed.forEach { id -> runningChanged(if (id == JsRuntimePlugin.RUNTIME_ID) null else ProviderId.plugin(id), if (now[id] == PluginState.Active) "runs" else "stopped") }
            }
        }
        scope.launch { WhenFacts.changes.collect { recheck(null, it.kind.name.lowercase()) } }
        recheck(null, "app start")
    }

    /** Held messages of the plugins' sources tried again ([watch] null: every watch); the next try at the earliest deadline. */
    fun recheck(watch: String?, why: String) {
        scope.launch {
            val next = runCatching { sources.recheck(watch) }.onFailure { AppLog.failure(LogSource.App, "Sources: plugin messages not checked ($why)", it) }.getOrNull()
            if (next != null) {
                timer?.cancel()
                timer = scope.launch {
                    delay((next - System.currentTimeMillis()).coerceIn(1_000L, MAX_WAIT_MS))
                    recheck(null, "deadline")
                }
            }
        }
    }

    companion object {
        const val MAX_WAIT_MS = 15 * 60_000L
        const val CALENDAR_DIR = "plugin_calendars"

        /** The app's instance once installed (Remote help reads the plugins' calendars). */
        @Volatile var current: LivePluginSources? = null
    }
}

/**
 * The pipeline's delivery step for plugin [pluginId]: a request through the watch queue (busy gate, round robin, time
 * limit) by [actor] (null: the plugin itself), caused by [causedBy]. Only the pipeline calls it.
 */
fun hubSender(hub: PluginHub, pluginId: String, actor: Actor?, causedBy: String?, first: Pair<SourceMessage, WatchNotification>? = null) = WatchSend { w, m, pattern ->
    val watch = WatchId(w)
    // The plugin's own notification as it gave it (its time), for the message it came as.
    val n = first?.takeIf { it.first === m }?.second ?: WatchNotification(m.kind, m.app.orEmpty(), m.title, m.text)
    hub.scheduler.submit(pluginId, watch, Delivery.Now, "notification", request = EventKind.WATCH_NOTIFICATION_REQUESTED, reason = m.reason, causedBy = causedBy, actor = actor) {
        hub.showNotification(watch, n, io.github.excusemi.pulsesquared.watch.AppStores.buzzPatterns(hub.context).get(pattern))
    }
}
