package io.github.excusemi.pulsesquared.watchbutton

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.GateWords
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.RunEnd
import io.github.excusemi.pulsesquared.providers.core.StepRecord
import io.github.excusemi.pulsesquared.plugin.jsruntime.ButtonLink
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.ui.actions.PhoneFinder
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** A plugin that takes the press: its id and name. */
data class PressPlugin(val id: String, val name: String)

/**
 * What the phone-finder button of the watch does: one ordered list per watch ([ButtonPlan]), the one editor is the
 * Watch button page (Device tab). A press runs every step in order, each on its own, and each result is a Recent row.
 * A JS plugin gets the press only as its step ([ButtonStep.UserPlugin]); while one holds the button ([ButtonHold]) the
 * press goes to it alone.
 */
@Singleton
class WatchButton @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val pluginHub: PluginHub,
    private val sessionManager: SessionManager,
) {
    private val _version = MutableStateFlow(0)

    /** Bumped on every change of a list or of the hold, so the card and the page read it again. */
    val version: StateFlow<Int> = _version

    private val store get() = AppStores.watchStore(context)
    // Kept in the app's preferences: a restart of the process during a game keeps the button with the plugin.
    private val hold = ButtonHold(object : HoldMemory {
        private val prefs get() = context.getSharedPreferences("watch_button_hold", Context.MODE_PRIVATE)
        override fun load(): String? = prefs.getString("held", null)
        override fun save(text: String?) = prefs.edit().apply { if (text == null) remove("held") else putString("held", text) }.apply()
    })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var clock: () -> Long = System::currentTimeMillis

    init {
        JsRuntimePlugin.buttonLink = Link()
    }

    /** What the JS runtime asks of the list. */
    private inner class Link : ButtonLink {
        override fun planned(): Boolean = runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.current()?.findButtonUserDefined == true }.getOrDefault(false)
        // Several watches: bound on any connected watch's list (the runtime asks without a watch).
        override fun bound(id: String): Boolean = watchesNow().any { ButtonStep.UserPlugin(id) in storedPlan(it).steps }
        override fun hold(id: String, ms: Long) = holdFor(id, ms)
        override fun release(id: String) = releaseFor(id)
    }

    /** Plugin [id] holds the button for [ms]: a press goes to it alone, until it ends, runs out or the plugin stops. */
    fun holdFor(id: String, ms: Long) {
        hold.hold(id, ms, clock())
        _version.value++
        scope.launch { delay(ms + 100); _version.value++ }
    }

    fun releaseFor(id: String) {
        hold.release(id)
        _version.value++
    }

    /** The JS plugin that holds the button now, or null. */
    fun holder(): String? = hold.current(clock())

    /** The name of the JS plugin that holds the button now, or null. */
    fun holderName(): String? = holder()?.let { id -> jsPlugins().firstOrNull { it.id == id }?.name ?: id }

    private fun storedPlan(watch: String): ButtonPlan = ButtonPlan.decode(runCatching { store.get(watch, KEY)?.value }.getOrNull())

    /** The list of [watch]. */
    fun plan(watch: String): ButtonPlan = storedPlan(watch)

    fun save(watch: String, plan: ButtonPlan) {
        if (watch.isBlank()) return
        store.put(watch, KEY, plan.encode())
        _version.value++
    }

    private fun jsRuntime(): JsRuntimePlugin? = runCatching { pluginHub.runtime.plugin(JS_RUNTIME) as? JsRuntimePlugin }.getOrNull()

    fun pressPlugins(): List<PressPlugin> = runCatching { pluginHub.buttonPluginIds().map { PressPlugin(it, pluginHub.nameOf(it)) } }.getOrDefault(emptyList())

    /** The JS plugins that can be bound: on, listening to the press and approved for it. */
    fun jsPlugins(): List<PressPlugin> = runCatching { jsRuntime()?.buttonPlugins()?.map { PressPlugin(it.id, it.name) } }.getOrNull().orEmpty()

    /** The keys of the watches whose list counts now: each connected always-connected watch, else the connected one. */
    private fun watchesNow(): List<String> =
        io.github.excusemi.pulsesquared.watch.PerWatch.live().map(io.github.excusemi.pulsesquared.watch.WatchIds::of)

    /** The key of the watch [address]; null: one watch at a time, the connected one. */
    private fun keyOf(address: String?): String =
        if (address.isNullOrBlank()) CurrentWatch.key() else io.github.excusemi.pulsesquared.watch.WatchIds.of(address)

    /** The names of what the press of the watch [address] does now, for the run screen. */
    fun names(address: String?): List<String> {
        val plugins = pressPlugins()
        val js = jsPlugins()
        return plan(keyOf(address)).resolve(plugins.map { it.id }, js.map { it.id }).map { name(it, plugins + js) }
    }

    /**
     * The press of the watch [address] (the one whose button it was, null with one watch at a time): the fact, then
     * that watch's list in order (only the holder's step while a plugin holds the button).
     */
    fun press(address: String?) {
        val plugins = pressPlugins()
        val js = jsPlugins()
        val key = keyOf(address)
        val trigger = context.getString(R.string.bind_t_watch_button)
        // The button's binding rule ("When", scope bind:button): never set, it is Always, so a press runs as before.
        val (open, why) = runCatching { LiveBindings.buttonGate(context, key) }.getOrDefault(true to "no rule")
        val now = clock()
        if (!open) {
            AppLog.log(LogSource.App, "Automations: \"$trigger\" [$key]: ${RunEnd.WHEN.log} ($why)")
            LiveBindings.saveButtonRun(context, key, BindingRun(now, trigger, key, RunEnd.WHEN, why))
            pluginHub.buttonPressed(address) { }
            return
        }
        val run = PressRun.of(plan(key).resolve(plugins.map { it.id }, js.map { it.id }), holder())
        pluginHub.buttonPressed(address) { target ->
            run.exclusive?.let { reportHeld(name(it, js)) }
            val records = mutableListOf<StepRecord>()
            // Each step's own "Only when": the facts are read once, at the first step that has a rule.
            val snapshot by lazy { LiveConditions(context, key).snapshot() }
            val rules = WhenRunner.store(context)
            runInOrder(run.steps, run = { step -> runStep(step, target, address, key, trigger) }, report = { step, error ->
                val n = name(step, plugins + js)
                records += StepRecord(step.key, n, error == null, error?.message ?: "done")
                report(n, error)
            }, gate = { step ->
                ButtonStepRules.gate(rules.saved(key, WhenFeature.BUTTON_STEP, ButtonStepRules.scopeOf(step))?.rule(WhenFeature.BUTTON_STEP)) { snapshot }
            }, skipped = { step, g ->
                val n = name(step, plugins + js)
                val why = skipWords(g)
                AppLog.log(LogSource.App, "Automations: \"$trigger\" [$key]: step ${run.steps.indexOf(step) + 1} $n ${RunEnd.WHEN.log} (rule ${g.evaluation?.reason?.logText(false) ?: "not met"})")
                records += StepRecord(step.key, n, null, context.getString(R.string.button_step_skipped, why))
                reportSkipped(n, why)
            })
            val failed = records.count { it.ok == false }
            val skipped = records.count { it.ok == null }
            val ran = records.size - skipped
            LiveBindings.saveButtonRun(context, key, BindingRun(now, trigger, key, RunEnd.RAN,
                (if (failed == 0) "all $ran done" else "$failed of $ran failed") + if (skipped > 0) ", $skipped skipped by their rule" else "", records))
        }
    }

    /** Why a step was skipped, in the app's words ("not at home"). */
    private fun skipWords(g: StepGate): String = GateWords.why(context.resources, g.evaluation,
        runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(context).all() }.getOrDefault(emptyList()),
        io.github.excusemi.pulsesquared.utils.AppClock.hour24(context), context.resources.configuration.locales[0])

    /** The rule of [step] goes with it: dropped when it is removed, moved when its key changes (an action's fields). */
    fun stepRemoved(watch: String, step: ButtonStep) {
        if (watch.isBlank()) return
        runCatching { WhenRunner.store(context).deleteChoice(watch, WhenFeature.BUTTON_STEP, ButtonStepRules.scopeOf(step)) }
    }

    fun stepReplaced(watch: String, old: ButtonStep, new: ButtonStep) {
        if (watch.isBlank()) return
        runCatching { WhenRunner.store(context).moveChoice(watch, WhenFeature.BUTTON_STEP, ButtonStepRules.scopeOf(old), ButtonStepRules.scopeOf(new)) }
    }

    private suspend fun runStep(step: ButtonStep, target: suspend () -> io.github.excusemi.pulsesquared.plugin.api.WatchId?, address: String?, key: String, trigger: String) {
        when (step) {
            // A provider's action: the same as in any binding (its Recent row is the press's own, below).
            is ButtonStep.Action -> {
                val r = LiveBindings.runButtonStep(context, step.step, key, trigger)
                check(r.ok) { r.text }
            }
            // The ring stops when the session of the watch that asked ends.
            ButtonStep.Ring -> withContext(Dispatchers.Main) { PhoneFinder.ring(context, sessionManager.sessionOf(address)).getOrThrow() }
            // The phone's position now, kept; the watch that was pressed buzzes once either way.
            ButtonStep.Waypoint -> when (val r = io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.saveFromButton(context, key)) {
                is io.github.excusemi.pulsesquared.waypoints.WaypointResult.Saved -> Unit
                is io.github.excusemi.pulsesquared.waypoints.WaypointResult.NotSaved -> error(r.why)
            }
            // A media key to the playing media app; nothing to skip is a failure (logged, the failure buzz).
            ButtonStep.PlayPause, ButtonStep.NextTrack, ButtonStep.PreviousTrack -> MediaKeys.press(context, MediaKey.of(step)!!, key)
            ButtonStep.Flashlight -> Torch.press(context, key)
            // Opens the camera screen, or takes the photo while it is in front.
            ButtonStep.Photo -> io.github.excusemi.pulsesquared.photo.ButtonCamera.press(context, key)
            is ButtonStep.Plugin -> {
                val w = target() ?: error(context.getString(R.string.button_result_no_watch))
                check(pluginHub.pressTo(step.id, w)) { context.getString(R.string.button_result_not_taken) }
            }
            is ButtonStep.UserPlugin -> {
                val w = target() ?: error(context.getString(R.string.button_result_no_watch))
                check(jsRuntime()?.press(step.id, w) == true) { context.getString(R.string.button_result_not_taken) }
            }
        }
    }

    private fun name(step: ButtonStep, plugins: List<PressPlugin>): String = when (step) {
        is ButtonStep.Action -> actionName(step)
        ButtonStep.Ring -> context.getString(R.string.button_ring)
        ButtonStep.Waypoint -> context.getString(R.string.wp_action)
        ButtonStep.PlayPause, ButtonStep.NextTrack, ButtonStep.PreviousTrack -> context.getString(MediaKeys.titleOf(MediaKey.of(step)!!))
        ButtonStep.Flashlight -> context.getString(R.string.torch_action)
        ButtonStep.Photo -> context.getString(R.string.photo_action)
        is ButtonStep.Plugin -> plugins.firstOrNull { it.id == step.id }?.name ?: step.id
        is ButtonStep.UserPlugin -> plugins.firstOrNull { it.id == step.id }?.name ?: step.id
    }

    /** The name of an action step: its provider's (the registry's); its key while the provider is gone. */
    fun actionName(step: ButtonStep.Action): String =
        runCatching { io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app.action(step.step.action)?.spec?.name }.getOrNull() ?: step.step.action

    /** One Recent row per step: done, or failed with the reason. */
    private fun report(name: String, error: Throwable?) = row(context.getString(R.string.button_result_what, name), error)

    /** One Recent row: [name] was skipped by its own rule, [why]. */
    private fun reportSkipped(name: String, why: String) {
        val what = mapOf(EventText.WHAT to EventField(context.getString(R.string.button_result_what, name)))
        val request = Events.request(EventKind.WATCH_COMMAND_REQUESTED, Actor.app(), what) ?: return
        Events.result(request, Outcome(OutcomeStatus.SKIPPED, why = why), what)
    }

    /** One Recent row: the press went to [name] only. */
    private fun reportHeld(name: String) = row(context.getString(R.string.button_result_held, context.getString(R.string.button_ring), name), null)

    private fun row(text: String, error: Throwable?) {
        val what = mapOf(EventText.WHAT to EventField(text))
        val request = Events.request(EventKind.WATCH_COMMAND_REQUESTED, Actor.app(), what) ?: return
        Events.result(request, if (error == null) Outcome(OutcomeStatus.OK) else Outcome(OutcomeStatus.FAILED, why = error.message ?: error.javaClass.simpleName), what)
    }

    companion object {
        const val KEY = "watch_button"
        const val JS_RUNTIME = "jsruntime"

        /**
         * True for a watch whose phone-finder button runs the list: the always-connected families (H5600, ECB), whose
         * press reaches the app as a request to run the actions (RunActionsIO). Other watches have no such button.
         */
        fun hasButton(watchName: String): Boolean =
            watchName.isNotBlank() && io.github.excusemi.pulsesquared.session.WatchModelOverride.isAlwaysConnected(watchName)
    }
}
