package io.github.excusemi.pulsesquared.providers.builtin.automations

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.excusemi.pulsesquared.conditions.LiveConditions
import io.github.excusemi.pulsesquared.conditions.When
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.plugin.api.ActionContext
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinSources
import io.github.excusemi.pulsesquared.providers.core.ActionRef
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.BindingEnv
import io.github.excusemi.pulsesquared.providers.core.BindingRules
import io.github.excusemi.pulsesquared.providers.core.BindingRun
import io.github.excusemi.pulsesquared.providers.core.BindingRunner
import io.github.excusemi.pulsesquared.providers.core.BindingStore
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.providers.core.Placeholders
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.RunContext
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.providers.core.StepResult
import io.github.excusemi.pulsesquared.providers.core.SubmitResult
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The bindings in the app: the provider `app:automations` with its actions and its
 * source, and the [BindingRunner] on [Events.live]. Each step is a Recent row (a request caused by the trigger's event,
 * so a chain of reactions stays under [Events.MAX_DEPTH]) and an App log line; each binding's last run is kept for its
 * page and Remote help. The watch button's list (WatchButton) runs its steps here too ([runStep]) behind its own rule.
 */
object LiveBindings {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var installed = false
    @Volatile private var app: Context? = null
    private val runner by lazy { BindingRunner(Env) }

    fun store(c: Context) = BindingStore(AppStores.watchStore(c.applicationContext))

    fun install(context: Context) {
        if (installed) return
        installed = true
        val c = context.applicationContext
        app = c
        LiveTriggers.install(c)
        ProviderRegistry.app.register(AutomationsProvider.supplier({ AutomationsProvider.ResWords(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c)) }, settings = {
            val hub = c.appEntry().pluginHub()
            hub.settingCatalog(WatchId(Events.currentWatch()))
        }, messages = { AutomationsProvider.sendsMessages(store(c).all()) },
            patterns = { io.github.excusemi.pulsesquared.ui.patterns.PatternText.choices(io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c), AppStores.buzzPatterns(c).all()) }))
        val kinds = TriggerKind.entries.flatMap { it.kinds.toList() }.toSet()
        scope.launch {
            Events.live.collect { e ->
                if (e.kind !in kinds || e.kind == EventKind.WATCH_BUTTON_PRESSED) return@collect
                runCatching { onEvent(c, e) }.onFailure { AppLog.failure(LogSource.App, "Automations: ${e.kind.name} not followed", it) }
            }
        }
    }

    private suspend fun onEvent(c: Context, e: Event) {
        val all = store(c).all()
        if (all.isEmpty()) return
        val watch = e.watch ?: runCatching { Events.currentWatch() }.getOrDefault("")
        val values = if (e.kind == EventKind.TRIGGER_FIRED) LiveTriggers.values(e.id) else emptyMap()
        runner.onEvent(all, e, watch, values) { b -> BindingWords.of(c.resources, b.trigger) }
    }

    /** The watch button's rule on [watch]: holds, and in words (rule "bind:button" kept per watch). */
    fun buttonGate(context: Context, watch: String): Pair<Boolean, String> = gate(context.applicationContext, Binding.BUTTON, watch, watch)

    /** The last run of the watch button on [watch], for its page and Remote help. */
    fun saveButtonRun(context: Context, watch: String, run: BindingRun) =
        runCatching { store(context).saveRun("${Binding.BUTTON}@$watch", run) }

    private fun gate(c: Context, id: String, ruleWatch: String, watch: String): Pair<Boolean, String> {
        val choice = WhenRunner.store(c).saved(ruleWatch, WhenFeature.BINDING, Binding.scopeOf(id)) ?: DEFAULT
        val rule = choice.rule(WhenFeature.BINDING)
        if (rule == null || rule.empty) return true to "no rule"
        val e = When.evaluate(rule, LiveConditions(c, watch).snapshot())
        return e.value to "rule " + e.reason.logText(e.value)
    }

    /** A binding's rule never set: Always (it runs at its trigger). */
    val DEFAULT = WhenChoice(on = true, preset = WhenPresets.ALWAYS)

    private object Env : BindingEnv {
        override fun now() = System.currentTimeMillis()
        override fun gate(b: Binding, watch: String) = gate(app!!, b.id, b.watch, watch)
        override fun action(key: String): ActionRef? = ProviderRegistry.app.action(key) ?: ProviderRegistry.app.refresh().let { ProviderRegistry.app.action(key) }
        override suspend fun run(step: ActionStep, ref: ActionRef, ctx: RunContext): StepResult = runStep(app!!, step, ref, ctx)
        override fun log(line: String) = AppLog.log(LogSource.App, line)
        override fun save(b: Binding, run: BindingRun) { runCatching { store(app!!).saveRun(b.id, run) } }
        override fun paused(watch: String) = io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(watch)
    }

    /**
     * One step: a Recent row (a request caused by the trigger's event), then the action, then its result. A chain of
     * reactions deeper than [Events.MAX_DEPTH] gives no request: the step fails without running.
     */
    suspend fun runStep(c: Context, step: ActionStep, ref: ActionRef, ctx: RunContext): StepResult {
        val what = mapOf(EventText.WHAT to EventField(c.getString(io.github.excusemi.pulsesquared.R.string.bind_result_what, ctx.trigger, ref.spec.name)))
        val request = Events.request(EventKind.WATCH_COMMAND_REQUESTED, Actor.app(), what, watch = ctx.watch, reason = "Automations: ${ctx.trigger}", causedBy = ctx.causedBy)
            ?: return StepResult.failed("a chain of more than ${Events.MAX_DEPTH} reactions")
        val r = try {
            act(c, step, ref, ctx.copy(causedBy = request.id))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            StepResult.thrown(e)
        }
        Events.result(request, if (r.ok) Outcome(OutcomeStatus.OK) else Outcome(OutcomeStatus.FAILED, why = r.text), what)
        return r
    }

    /** An action step of the watch button's list on [watch]: the press's own Recent row stands for it. */
    suspend fun runButtonStep(c: Context, step: ActionStep, watch: String, trigger: String): StepResult {
        val ref = Env.action(step.action) ?: return StepResult.failed("this action is not there any more")
        if (ref.provider.state != io.github.excusemi.pulsesquared.providers.core.ProviderState.ON) return StepResult.failed("${ref.provider.name} is off")
        val b = Binding(Binding.BUTTON, io.github.excusemi.pulsesquared.providers.core.Trigger(TriggerKind.WATCH_BUTTON), watch = watch)
        return try { act(c.applicationContext, step, ref, RunContext(b, watch, trigger, null)) } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Throwable) { StepResult.thrown(e) }
    }

    private suspend fun act(c: Context, raw: ActionStep, ref: ActionRef, ctx: RunContext): StepResult {
        val id = ref.provider.id
        // A trigger's fields fill the `{name}` placeholders of the person's texts ("{title} starts").
        val step = raw.copy(params = Placeholders.fill(raw.params, ctx.values))
        val watch = ctx.watch.takeIf { it.isNotBlank() && it != SourceStore.ALL }
        return when (id.kind) {
            "app" -> if (id == AutomationsProvider.ID) builtIn(c, ref.spec.id, step.params, ctx, watch) else StepResult.failed("no such action")
            "plugin" -> {
                val hub = c.appEntry().pluginHub()
                val pluginId = id.value.removePrefix("plugin:")
                val p = hub.runtime.plugin(pluginId)
                if (p == null || hub.runtime.state(pluginId) != PluginState.Active) return StepResult.failed("${ref.provider.name} is off")
                val r = withTimeoutOrNull(io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS) {
                    p.runAction(ref.spec.id, step.params, ActionContext(watch?.let(::WatchId), ctx.trigger, ctx.binding.id, ctx.causedBy))
                } ?: return StepResult.failed("no result in ${io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS / 1000} s")
                when (r) {
                    is PluginResult.Ok -> StepResult.plugin(true, r.value)
                    is PluginResult.Failed -> StepResult.plugin(false, r.message)
                }
            }
            "js" -> JsRuntimePlugin.runAction(id.value.removePrefix("js:"), ref.spec.id, step.params, watch?.let(::WatchId), ctx.trigger, ctx.binding.id)
                .fold({ StepResult.plugin(true, it) }, { StepResult.thrown(it) })
            else -> StepResult.failed("no such action")
        }
    }

    /** The app's own actions ([AutomationsProvider]). */
    private suspend fun builtIn(c: Context, id: String, p: Map<String, String>, ctx: RunContext, watch: String?): StepResult {
        val hub = c.appEntry().pluginHub()
        val target = watch ?: runCatching { Events.currentWatch() }.getOrDefault("").takeIf { it.isNotBlank() }
        return when (id) {
            AutomationsProvider.RING -> withContext(Dispatchers.Main) {
                io.github.excusemi.pulsesquared.ui.actions.PhoneFinder.ring(c, target?.let { hub.sessionOfWatch(WatchId(it)) })
                    .fold({ StepResult.done("ringing") }, { StepResult.failed("not rung (${it.javaClass.simpleName})") })
            }
            // A routine's buzz shows on the watch as a notification: held while notifications to the watch are paused.
            AutomationsProvider.BUZZ -> if (io.github.excusemi.pulsesquared.notifications.NotificationPause.held("routine buzz")) StepResult.done("no buzz, notifications to the watch are paused")
                else buzz(c, target,
                AppStores.buzzPatterns(c).get(p[AutomationsProvider.F_PATTERN] ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT),
                c.getString(io.github.excusemi.pulsesquared.R.string.bind_provider), ctx.trigger)
            AutomationsProvider.SEND -> {
                val out = messageSend(c, target, p, nightQuiet = ctx.binding.id != Binding.BUTTON).run(p, ctx.trigger)
                if (out.result.ok) StepResult.done("sent to ${out.recipients} recipient${if (out.recipients == 1) "" else "s"}")
                else StepResult.failed(io.github.excusemi.pulsesquared.messages.Recipients.hide(out.result.log).take(StepResult.TEXT_MAX))
            }
            AutomationsProvider.MESSAGE -> {
                val title = p[AutomationsProvider.F_TITLE].orEmpty().ifBlank { ctx.trigger }
                val text = p[AutomationsProvider.F_TEXT].orEmpty()
                // The source is declared only while an automation sends a message: a new one is there after a refresh.
                if (ProviderRegistry.app.source(AutomationsProvider.SOURCE_KEY) == null) ProviderRegistry.app.refresh()
                val out = BuiltinSources.submit(c, AutomationsProvider.SOURCE_KEY, BuiltinMessage(
                    title, text, key = "auto:${ctx.binding.id}:${System.currentTimeMillis()}", kind = "automation",
                    app = c.getString(io.github.excusemi.pulsesquared.R.string.bind_provider), reason = "Automations: ${ctx.trigger}", watch = target,
                ))
                when (val r = out.firstOrNull()) {
                    is SubmitResult.Delivered -> StepResult.done(listOfNotNull("sent to the watch".takeIf { r.watch }, "sent to the phone".takeIf { r.phone }).joinToString(" and ").ifEmpty { "sent" })
                    is SubmitResult.Held -> StepResult.done("${r.layer.log} (${r.detail})")
                    // Notifications to the watch paused: the message is dropped on purpose, the step did what it should.
                    is SubmitResult.Declined -> if (r.layer == io.github.excusemi.pulsesquared.providers.core.Layer.PAUSED) StepResult.done("not sent to the watch, ${r.detail}")
                        else StepResult.failed("${r.layer.log}: ${r.detail}")
                    null -> StepResult.failed("no watch")
                }
            }
            AutomationsProvider.SETTING -> AutomationSetting.write(c, hub, target, SettingsStep.values(p), ctx)
            AutomationsProvider.PHONE -> {
                val why = io.github.excusemi.pulsesquared.providers.core.PhoneReminders.show(c, target ?: "", AutomationsProvider.SOURCE_KEY, "${ctx.binding.id}:${System.currentTimeMillis()}",
                    c.getString(io.github.excusemi.pulsesquared.R.string.bind_provider), p[AutomationsProvider.F_TITLE].orEmpty().ifBlank { ctx.trigger }, p[AutomationsProvider.F_TEXT].orEmpty())
                if (why == null) StepResult.done("shown") else StepResult.failed(why)
            }
            else -> StepResult.failed("no such action")
        }
    }

    /**
     * Buzzes [target] as [pattern] says: the same call alert again under one id, the pattern's gap apart, the one
     * entry on the watch removed after; done with how many were written. Silent: nothing is sent.
     */
    private suspend fun buzz(c: Context, target: String?, asked: io.github.excusemi.pulsesquared.notifications.BuzzPattern, title: String, text: String): StepResult {
        // While the phone's Do Not Disturb is on: the pattern's Do Not Disturb pattern; a bare buzz has no list item worth keeping.
        val dnd = io.github.excusemi.pulsesquared.notifications.DndPatterns.pick(asked, io.github.excusemi.pulsesquared.notifications.PhoneDnd.filter(),
            io.github.excusemi.pulsesquared.notifications.DndWay.APP) { AppStores.buzzPatterns(c).get(it) }
        dnd.line?.let { AppLog.log(LogSource.App, "Buzz the watch: $it") }
        val pattern = dnd.pattern
        if (pattern.silent) return StepResult.done(if (dnd.line != null) "Do Not Disturb, no buzz" else "silent pattern, no buzz")
        val hub = c.appEntry().pluginHub()
        val w = target ?: return StepResult.failed("no watch")
        val address = hub.addressOf(WatchId(w)) ?: return StepResult.failed("the watch is not connected")
        // Decided per watch from its model: vibration, else beeps with the same count and gap.
        val way = hub.alertWay(address)
        io.github.excusemi.pulsesquared.notifications.AlertWay.line(pattern, pattern.logText(), io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: w, way)
            ?.let { AppLog.log(LogSource.App, it) }
        val nid = org.avmedia.gshockapi.NotificationIds.next()
        var sent = 0
        try {
            io.github.excusemi.pulsesquared.notifications.BuzzPlayer.play(pattern) { if (hub.buzzWatch(address, nid, title, text)) sent++; true }
        } finally {
            hub.deleteBuzz(address, nid)
        }
        val n = pattern.count
        return if (sent == 0) StepResult.failed("not written to the watch") else StepResult.done("$sent of $n ${if (way == io.github.excusemi.pulsesquared.notifications.AlertWay.BEEP) "beeps" else "buzzes"} (${pattern.logText()})")
    }

    /** The watch [target] told how a step of its button went: the sent pattern (Normal) when [ok], else the failure pattern (Important). */
    suspend fun buzzResult(c: Context, target: String?, ok: Boolean, title: String, text: String): Boolean =
        buzz(c.applicationContext, target, AppStores.buzzPatterns(c).get(if (ok) io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL
            else io.github.excusemi.pulsesquared.notifications.BuzzPattern.IMPORTANT), title, text).ok

    /**
     * "Send a message" in the app: the ways to send ([io.github.excusemi.pulsesquared.messages.MessageChannels]), the
     * phone's place where the app may use it, and the watch [target] buzzed as the step's patterns ([params]) say:
     * Normal when sent, Important when not, unless set. [nightQuiet]: no buzz while routines are paused for the night (a
     * routine's step; not the watch button's press).
     */
    fun messageSend(context: Context, target: String?, params: Map<String, String> = emptyMap(), nightQuiet: Boolean = false): io.github.excusemi.pulsesquared.messages.MessageSend {
        val c = context.applicationContext
        return io.github.excusemi.pulsesquared.messages.MessageSend(
            channel = { io.github.excusemi.pulsesquared.messages.MessageChannels.of(it) },
            location = {
                if (!io.github.excusemi.pulsesquared.watch.LastSeenAndroid.granted(c)) null
                else io.github.excusemi.pulsesquared.watch.LastSeenAndroid.fix(c)?.let { io.github.excusemi.pulsesquared.messages.MapLink.of(it.lat, it.lon) }
            },
            buzz = { r ->
                // A phone-only routine runs in the quiet night: the watch is not buzzed then.
                if (nightQuiet && io.github.excusemi.pulsesquared.utils.QuietNight.routinesPaused(target)) {
                    AppLog.log(LogSource.App, "Send a message: watch not buzzed, routines are paused for the night")
                    false
                } else {
                    val title = c.getString(if (r.ok) io.github.excusemi.pulsesquared.R.string.msg_buzz_sent else io.github.excusemi.pulsesquared.R.string.msg_buzz_failed)
                    val pattern = AppStores.buzzPatterns(c).get(io.github.excusemi.pulsesquared.messages.MessageStep.patternOf(params, r.ok))
                    buzz(c, target, pattern, title, c.getString(io.github.excusemi.pulsesquared.R.string.bind_act_send)).ok
                }
            },
            log = { AppLog.log(LogSource.App, it) },
            placeholders = { travel -> io.github.excusemi.pulsesquared.messages.MessagesRunner.placeholderValues(c, travel = travel) },
        )
    }

    /** Remote help's "bindings" part: each binding (trigger, watch, actions by key, its rule, any problem) and its last run. Never a message's text. */
    fun stateJson(context: Context): JsonObject {
        val c = context.applicationContext
        val s = store(c)
        val runs = s.runs()
        val rules = WhenRunner.store(c)
        fun runJson(r: BindingRun) = JsonObject().apply {
            addProperty("at", Instant.ofEpochMilli(r.at).toString())
            addProperty("trigger", r.trigger)
            addProperty("watch", r.watch)
            addProperty("end", r.end.name.lowercase())
            addProperty("detail", r.detail)
            add("steps", JsonArray().apply { r.steps.forEach { st -> add(JsonObject().apply { addProperty("action", st.action); addProperty("ok", st.ok); addProperty("result", st.text) }) } })
        }
        return JsonObject().apply {
            add("bindings", JsonArray().apply {
                s.all().forEach { b ->
                    add(JsonObject().apply {
                        addProperty("id", b.id)
                        addProperty("trigger", b.trigger.key)
                        addProperty("watch", b.watch)
                        addProperty("on", b.on)
                        add("actions", JsonArray().apply { b.actions.forEach { a -> add(JsonObject().apply { addProperty("action", a.action); addProperty("onFail", a.onFail.name.lowercase()); add("fields", JsonArray().apply { a.params.keys.forEach(::add) }) }) } })
                        val choice = rules.saved(b.watch, WhenFeature.BINDING, b.scope)
                        addProperty("rule", choice?.let { (it.preset ?: "custom") } ?: "always (never set)")
                        BindingRules.problem(b) { ProviderRegistry.app.action(it)?.spec }?.let { addProperty("problem", BindingRules.words(it)) }
                        runs[b.id]?.let { add("lastRun", runJson(it)) }
                    })
                }
            })
            add("watchButton", JsonObject().apply {
                runs.filterKeys { it.startsWith("${Binding.BUTTON}@") }.forEach { (k, r) ->
                    val w = k.substringAfter('@')
                    add(w, JsonObject().apply {
                        addProperty("rule", rules.saved(w, WhenFeature.BINDING, Binding.scopeOf(Binding.BUTTON))?.let { it.preset ?: "custom" } ?: "always (never set)")
                        // Each step's own "Only when" that is set: the step's kind (never its texts) and the rule's preset.
                        val plan = io.github.excusemi.pulsesquared.watchbutton.ButtonPlan.decode(runCatching { io.github.excusemi.pulsesquared.watch.AppStores.watchStore(c).get(w, io.github.excusemi.pulsesquared.watchbutton.WatchButton.KEY)?.value }.getOrNull())
                        add("stepRules", JsonArray().apply {
                            plan.steps.forEachIndexed { i, st ->
                                rules.saved(w, WhenFeature.BUTTON_STEP, io.github.excusemi.pulsesquared.watchbutton.ButtonStepRules.scopeOf(st))?.let { ch ->
                                    add(JsonObject().apply {
                                        addProperty("step", i + 1)
                                        addProperty("kind", if (st is io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Action) st.step.action else st.key)
                                        addProperty("rule", (ch.preset ?: "custom") + ": " + (ch.rule(WhenFeature.BUTTON_STEP)?.let(WhenRunner::describe) ?: "no rule"))
                                    })
                                }
                            }
                        })
                        add("lastRun", runJson(r))
                    })
                }
            })
            // The providers' triggers: each declared one and each fired or refused, its last fire per id (field names only).
            add("triggers", LiveTriggers.stateJson())
        }
    }
}
