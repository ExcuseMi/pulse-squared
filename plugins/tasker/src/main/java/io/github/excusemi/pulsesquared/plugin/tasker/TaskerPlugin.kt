package io.github.excusemi.pulsesquared.plugin.tasker

import io.github.excusemi.pulsesquared.plugin.api.ActionContext
import io.github.excusemi.pulsesquared.plugin.api.ActionSpec
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.SourceField
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginDependency
import io.github.excusemi.pulsesquared.plugin.api.RequiredApp
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin

/** Where the plugin's events go: Tasker and the other Locale hosts on the phone ([AndroidSignals]), or a test. */
internal interface Signals {
    fun started(host: PluginHost)
    fun stopped()

    /** The app's state as the plugin last read it from the context, for the receivers and edit screens. */
    fun state(context: EventContext) {}
    fun event(fired: Fired)

    /** A value a state depends on may have changed: the hosts query the states again. */
    fun stateChanged()

    /** Sends [request] to Tasker ([RunTask]); null when sent, else why not. */
    fun runTask(request: RunTask.Request): String? = RunTask.NOT_HERE
}

/**
 * Tasker, MacroDroid and Automate (the Locale plugin contract): watch events and states for their profiles, watch
 * actions for their tasks. No server; nothing leaves the phone.
 */
class TaskerPlugin internal constructor(private val signals: Signals) : WatchPlugin {
    constructor() : this(AndroidSignals)

    override val id = "tasker"
    override val name = "Tasker"
    override val summary = TaskerTexts.EN.getValue("plugin.summary")
    override val description = TaskerTexts.EN.getValue("plugin.description")
    override val setupNeeds = TaskerTexts.EN.getValue("plugin.setup_needs")
    override val infoUrl = "https://github.com/ExcuseMi/pulse-squared/blob/main/plugins/tasker/docs/tasker.md"
    override val sourceUrl = "https://github.com/ExcuseMi/pulse-squared/tree/main/plugins/tasker"
    override val issuesUrl = "https://github.com/ExcuseMi/pulse-squared/issues"
    override val author = "ExcuseMi"
    override val license = "Apache-2.0"
    override val apiVersion = PluginApi.VERSION
    override val version = VERSION

    override val strings = TaskerTexts.TABLE
    override val access = PluginAccess(
        reads = setOf(DataUse.STEPS, DataUse.HEART_RATE, DataUse.WORKOUTS, DataUse.BATTERY_AND_TEMPERATURE, DataUse.WATCH_INFO),
        controls = setOf(Control.NOTIFICATIONS, Control.WATCH_SETTINGS, Control.WATCH_FACE, Control.BUTTON_PRESS),
        sendsTo = listOf(TaskerTexts.EN.getValue("plugin.sends_to.0")),
        stores = listOf(TaskerTexts.EN.getValue("plugin.stores.0")),
        uses = setOf(
            Capability.NOTIFICATIONS, Capability.BATTERY, Capability.STEPS, Capability.HEALTH_LOG, Capability.HEART_RATE,
            Capability.WORKOUTS, Capability.HEALTH_SETTINGS, Capability.WATCH_SETTINGS, Capability.ALARMS, Capability.TIMER,
        ),
    )

    /** Tasker, or MacroDroid or Automate (the same plugin contract): without one of them nothing here can be used. */
    override val dependencies = listOf<PluginDependency>(
        RequiredApp(TASKER_PACKAGE, TaskerTexts.EN.getValue("plugin.setup_needs"), alternatives = listOf(MACRODROID_PACKAGE, AUTOMATE_PACKAGE)),
    )

    private val mapper = EventMapper()

    @Volatile private var host: PluginHost? = null

    override suspend fun activate(host: PluginHost) {
        this.host = host
        host.declareNeeds(PluginNeeds(values = ValueKeys.ALL, buttonPress = true))
        val state = refresh(host)
        state.pairedWatches().forEach { mapper.seed(state.values(it.id, host.valueCatalog())) }
        signals.started(host)
        // The triggers its "Fire a Pulse Squared trigger" actions named, for the app's picker.
        TaskerTriggers.declare(host)
        host.status(PluginStatus.Ok(TaskerTexts.of(host)("status.ready", emptyMap())))
    }

    override suspend fun deactivate() {
        signals.stopped()
        host = null
    }

    override suspend fun onEvent(event: WatchEvent) {
        val h = host ?: return
        // Every event may follow a change of state: the context first, so a later query answers from it.
        val state = refresh(h)
        mapper.map(event) { state.watchName(it) }?.let(signals::event)
        when (event) {
            is WatchEvent.Connected, is WatchEvent.Disconnected, is WatchEvent.ValuesUpdated, WatchEvent.EventsLost -> signals.stateChanged()
            else -> Unit
        }
    }

    private suspend fun refresh(h: PluginHost): EventContext = h.context().also(signals::state)

    /** "Run a Tasker task" for the person's bindings (plugin interface 0.4.20). */
    override val actions: List<ActionSpec> get() {
        val t = TaskerTexts.of(host)
        return listOf(ActionSpec(RunTask.ID, t("action.run_task", emptyMap()), t("action.run_task.about", emptyMap()),
            listOf(SourceField(RunTask.FIELD, t("action.run_task.field", emptyMap())).needed())))
    }

    override suspend fun runAction(id: String, params: Map<String, String>, ctx: ActionContext): PluginResult<String> {
        if (id != RunTask.ID) return PluginResult.Failed(FailReason.NOT_SUPPORTED, RunTask.noAction(id))
        val name = params[RunTask.FIELD]
        RunTask.problem(name)?.let { return PluginResult.Failed(FailReason.INVALID, it) }
        val why = signals.runTask(RunTask.request(name!!, ctx.trigger, "${System.nanoTime()}"))
        return if (why == null) PluginResult.Ok(RunTask.asked(name)) else PluginResult.Failed(FailReason.NOT_SUPPORTED, why)
    }

    companion object {
        const val VERSION = "0.1.5"
        const val TASKER_PACKAGE = "net.dinglisch.android.taskerm"
        const val MACRODROID_PACKAGE = "com.arlosoft.macrodroid"
        const val AUTOMATE_PACKAGE = "com.llamalab.automate"
    }
}
