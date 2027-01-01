package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.log.StepReasons
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.plugin.api.ActionContext
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugins.PluginState
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationSetting
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.SettingsStep
import io.github.excusemi.pulsesquared.providers.core.ActionRef
import io.github.excusemi.pulsesquared.watch.AppStores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A step's result: [ok], and [text] (what it did, or why it failed); [why]: the reason as the run keeps it ([StepFail]);
 * [code]: what the run keeps of one that did not fail.
 */
data class StepResult(val ok: Boolean, val text: String, val why: StepFail? = null, val code: String = "done") {
    companion object {
        /** It left the phone and nothing said how it went: no failure, and not said as done. */
        fun sentUnknown() = StepResult(true, StepReasons.SENT_UNKNOWN, code = SENT_UNKNOWN)
        const val SENT_UNKNOWN = "sent_unknown"

        fun done(text: String = "done") = StepResult(true, text)
        fun failed(text: String, why: StepFail? = StepFail.of(text)) = StepResult(false, text, why)

        /** The most of a plugin's own result text a step keeps (the log, the run record). */
        const val TEXT_MAX = 80

        /** A step that threw [t]: its class name only (a message can hold a URL or a value), as AppLog.failure does. */
        fun thrown(t: Throwable) = failed(t.javaClass.simpleName)

        /** A plugin's own result: its text cut to [TEXT_MAX], else [empty]. */
        fun plugin(ok: Boolean, text: String?, empty: String = if (ok) "done" else "failed", why: StepFail? = null) =
            StepResult(ok, text.orEmpty().trim().take(TEXT_MAX).ifBlank { empty }, why)
    }
}

/** Who runs an action: the routine's [routine] id, the [watch] ("" for none), its name for the Recent row, the event behind it. */
data class ActionRun(val routine: String, val watch: String, val trigger: String, val causedBy: String?)

/**
 * The app's and the plugins' actions as routine steps: each is a Recent row (a request caused by the trigger's event,
 * so a chain of reactions stays under [Events.MAX_DEPTH]), then the action, then its result.
 */
object AppActions {
    /** Runs action [ref] with [params] (placeholders already filled). Fails without running when the chain is too deep. */
    suspend fun run(c: Context, params: Map<String, String>, ref: ActionRef, ctx: ActionRun): StepResult {
        // The app's own action by its string, so the row reads in the language it is shown in; a plugin's by its name.
        val action: Any = (if (ref.provider.id == AutomationsProvider.ID) AutomationsProvider.actionNameId(ref.spec.id) else null)
            ?.let { io.github.excusemi.pulsesquared.i18n.StoredWhat.Ref(it) } ?: ref.spec.name
        val what = io.github.excusemi.pulsesquared.i18n.StoredWhat.of(c, R.string.bind_result_what,
            // The English row (the App log) never carries the person's own name of the routine.
            io.github.excusemi.pulsesquared.i18n.StoredWhat.Worded(ctx.trigger, "routine ${ctx.routine}"), action)
        val request = Events.request(EventKind.WATCH_COMMAND_REQUESTED, Actor.app(), what, watch = ctx.watch, reason = "Routine ${ctx.routine}", causedBy = ctx.causedBy)
            ?: return StepResult.failed(StepReasons.chain(Events.MAX_DEPTH))
        val r = try {
            act(c, params, ref, ctx.copy(causedBy = request.id))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            StepResult.thrown(e)
        }
        Events.result(request, if (r.ok) Outcome(OutcomeStatus.OK, why = r.text.takeIf { r.code == StepResult.SENT_UNKNOWN }) else Outcome(OutcomeStatus.FAILED, why = r.text), what)
        return r
    }

    private suspend fun act(c: Context, params: Map<String, String>, ref: ActionRef, ctx: ActionRun): StepResult {
        val id = ref.provider.id
        val watch = ctx.watch.takeIf { it.isNotBlank() }
        return when (id.kind) {
            "app" -> if (id == AutomationsProvider.ID) builtIn(c, ref.spec.id, params, ctx, watch) else StepResult.failed(StepReasons.NO_SUCH_ACTION)
            "plugin" -> {
                val hub = c.appEntry().pluginHub()
                val pluginId = id.value.removePrefix("plugin:")
                val p = hub.runtime.plugin(pluginId)
                if (p == null || hub.runtime.state(pluginId) != PluginState.Active) return StepResult.failed(StepReasons.off(ref.provider.name), StepFail.PLUGIN_OFF)
                val r = withTimeoutOrNull(io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS) {
                    p.runAction(ref.spec.id, params, ActionContext(watch?.let(::WatchId), ctx.trigger, ctx.routine, ctx.causedBy))
                } ?: return StepResult.failed(StepReasons.noResult(io.github.excusemi.pulsesquared.plugin.api.ActionSpec.TIMEOUT_MS / 1000), StepFail.NO_ANSWER)
                when (r) {
                    is PluginResult.Ok -> StepResult.plugin(true, r.value)
                    is PluginResult.Failed -> StepResult.plugin(false, r.message, why = StepFail.of(r.reason))
                }
            }
            "js" -> JsRuntimePlugin.runAction(id.value.removePrefix("js:"), ref.spec.id, params, watch?.let(::WatchId), ctx.trigger, ctx.routine)
                .fold({ StepResult.plugin(true, it) }, { StepResult.thrown(it) })
            else -> StepResult.failed(StepReasons.NO_SUCH_ACTION)
        }
    }

    /** The app's own actions ([AutomationsProvider]). */
    private suspend fun builtIn(c: Context, id: String, p: Map<String, String>, ctx: ActionRun, watch: String?): StepResult {
        val hub = c.appEntry().pluginHub()
        val target = watch ?: runCatching { Events.currentWatch() }.getOrDefault("").takeIf { it.isNotBlank() }
        return when (id) {
            AutomationsProvider.RING -> withContext(Dispatchers.Main) {
                io.github.excusemi.pulsesquared.ui.actions.PhoneFinder.ring(c, target?.let { hub.sessionOfWatch(WatchId(it)) })
                    .fold({ StepResult.done("ringing") }, { AppLog.log(LogSource.App, "Routine: the phone did not ring (${it.javaClass.simpleName})"); StepResult.failed(StepReasons.NOT_RUNG) })
            }
            // A routine's buzz shows on the watch as a notification: held while notifications to the watch are paused.
            AutomationsProvider.BUZZ -> if (io.github.excusemi.pulsesquared.notifications.NotificationPause.held("routine buzz")) StepResult.done("no buzz, notifications to the watch are paused")
                else buzz(c, target, AppStores.buzzPatterns(c).get(p[AutomationsProvider.F_PATTERN]), buzzTitle(c, ctx.trigger), "", source = ctx.routine)
            AutomationsProvider.SEND -> {
                val out = messageSend(c, target, p).run(p, ctx.trigger)
                when (val r = out.result) {
                    io.github.excusemi.pulsesquared.messages.SendResult.Sent -> StepResult.done("sent to ${out.recipients} recipient${if (out.recipients == 1) "" else "s"}")
                    is io.github.excusemi.pulsesquared.messages.SendResult.Unknown -> StepResult.sentUnknown()
                    // The details stand in the message's own App log line; here only why, in words of the app's language.
                    is io.github.excusemi.pulsesquared.messages.SendResult.Failed -> StepFail.of(r.failure).let { (why, text) -> StepResult.failed(text, why) }
                }
            }
            AutomationsProvider.SETTING -> AutomationSetting.write(c, hub, target, SettingsStep.values(p), ctx)
            AutomationsProvider.PHONE -> {
                val why = io.github.excusemi.pulsesquared.providers.core.PhoneReminders.show(c, target ?: "", AutomationsProvider.key(AutomationsProvider.PHONE),
                    "${ctx.routine}:${System.currentTimeMillis()}", c.getString(R.string.bind_provider), p[AutomationsProvider.F_TITLE].orEmpty().ifBlank { ctx.trigger },
                    p[AutomationsProvider.F_TEXT].orEmpty())
                if (why == null) StepResult.done("shown") else StepResult.failed(why)
            }
            AutomationsProvider.FLASHLIGHT -> thrown {
                io.github.excusemi.pulsesquared.watchbutton.Torch.press(c, target, io.github.excusemi.pulsesquared.watchbutton.TorchRule.want(p[AutomationsProvider.F_TORCH]))
            }
            AutomationsProvider.PLAY_PAUSE -> thrown { io.github.excusemi.pulsesquared.watchbutton.MediaKeys.press(c, io.github.excusemi.pulsesquared.watchbutton.MediaKey.PLAY_PAUSE, target) }
            AutomationsProvider.NEXT_TRACK -> thrown { io.github.excusemi.pulsesquared.watchbutton.MediaKeys.press(c, io.github.excusemi.pulsesquared.watchbutton.MediaKey.NEXT, target) }
            AutomationsProvider.PREVIOUS_TRACK -> thrown { io.github.excusemi.pulsesquared.watchbutton.MediaKeys.press(c, io.github.excusemi.pulsesquared.watchbutton.MediaKey.PREVIOUS, target) }
            AutomationsProvider.PHOTO -> thrown { io.github.excusemi.pulsesquared.photo.ButtonCamera.press(c, target) }
            AutomationsProvider.WAYPOINT -> when (val r = io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.saveFromButton(c, target)) {
                is io.github.excusemi.pulsesquared.waypoints.WaypointResult.Saved -> StepResult.done("saved")
                is io.github.excusemi.pulsesquared.waypoints.WaypointResult.NotSaved -> StepResult.failed(r.why)
            }
            else -> StepResult.failed(StepReasons.NO_SUCH_ACTION)
        }
    }

    /** An action that throws with why it did not happen (the flashlight, a media key, the camera). */
    private suspend fun thrown(block: suspend () -> Unit): StepResult =
        try { block(); StepResult.done() } catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e } catch (e: Throwable) { StepResult.failed(e.message ?: e.javaClass.simpleName) }

    /** A bare buzz says which [routine] it is (the time comes under it), else "Routines". */
    internal fun buzzTitle(c: Context, routine: String): String = routine.ifBlank { c.getString(R.string.bind_provider) }

    /**
     * Buzzes [target] once, or rings it like a call ([asked]): one call alert, its entry on the watch marked read after a
     * buzz (a ring ends by itself). Only in the list: nothing is sent.
     */
    private suspend fun buzz(c: Context, target: String?, asked: BuzzPattern, title: String, text: String, source: String = "app"): StepResult {
        // While the phone's Do Not Disturb is on: what the person chose for it; a bare buzz has no list item worth keeping.
        val dnd = io.github.excusemi.pulsesquared.notifications.DndPatterns.pick(asked, io.github.excusemi.pulsesquared.notifications.PhoneDnd.filter(),
            io.github.excusemi.pulsesquared.notifications.DndWay.APP) { AppStores.buzzPatterns(c).get(it) }
        dnd.line?.let { AppLog.log(LogSource.App, "Buzz the watch: $it") }
        if (dnd.pattern.silent) return StepResult.done(if (dnd.line != null) "Do Not Disturb, no buzz" else "silent pattern, no buzz")
        val hub = c.appEntry().pluginHub()
        val w = target ?: return StepResult.failed(StepReasons.NO_WATCH)
        val address = hub.addressOf(WatchId(w)) ?: return StepResult.failed(StepReasons.NOT_CONNECTED)
        val on = io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(address)
        val pattern = on?.playable(dnd.pattern) ?: dnd.pattern
        // Decided per watch from its model: vibration, else a beep.
        val way = hub.alertWay(address)
        io.github.excusemi.pulsesquared.notifications.AlertWay.line(pattern, io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: w, way)
            ?.let { AppLog.log(LogSource.App, it) }
        val nid = org.avmedia.gshockapi.NotificationIds.next()
        val did = if (way == io.github.excusemi.pulsesquared.notifications.AlertWay.BEEP) "beep" else "buzz"
        return ringOrBuzz(
            if (pattern.ring && on != null) ({ on.longBuzz(io.github.excusemi.pulsesquared.plugins.buzzNote(c, nid, title, text), source) }) else null, did,
            buzz = { hub.buzzWatch(address, nid, title, text, io.github.excusemi.pulsesquared.plugins.PluginHub.ROUTINE_BUZZ) },
            delete = { hub.deleteBuzz(address, nid, io.github.excusemi.pulsesquared.plugins.PluginHub.ROUTINE_BUZZ) },
        )
    }

    /**
     * [ring]: a ring ends by itself, no delete (that would mark it read); null of it: it could not ring, so it is a buzz.
     * A [buzz] ([did]: its word) is followed by its [delete], never while the watch still buzzes.
     */
    internal suspend fun ringOrBuzz(ring: (suspend () -> org.avmedia.gshockapi.casio.NotificationSender.Outcome?)?, did: String,
        buzz: suspend () -> Boolean, delete: suspend () -> Unit, buzzMs: Long = BUZZ_MS): StepResult {
        ring?.invoke()?.let { out ->
            return if (out == org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT) StepResult.done("ring sent") else StepResult.failed(StepReasons.NOT_WRITTEN_TO_WATCH)
        }
        var sent = false
        try {
            sent = buzz()
            if (sent) kotlinx.coroutines.delay(buzzMs)
        } finally {
            delete()
        }
        return if (sent) StepResult.done("$did sent") else StepResult.failed(StepReasons.NOT_WRITTEN_TO_WATCH)
    }

    /** Longer than one buzz of the watch. */
    private const val BUZZ_MS = 2_000L

    /** The watch [target] told how an action went ([ok]), with one buzz. */
    suspend fun buzzResult(c: Context, target: String?, ok: Boolean, title: String, text: String): Boolean =
        buzz(c.applicationContext, target, AppStores.buzzPatterns(c).get(BuzzPattern.NORMAL), title, text).ok

    /**
     * "Send a message" in the app: the ways to send ([io.github.excusemi.pulsesquared.messages.MessageChannels]), the
     * phone's place where the app may use it, and the watch [target] buzzed as the step's patterns ([params]) say:
     * Buzz, unless set. At night too: a buzz is no setting write.
     */
    fun messageSend(context: Context, target: String?, params: Map<String, String> = emptyMap()): io.github.excusemi.pulsesquared.messages.MessageSend {
        val c = context.applicationContext
        return io.github.excusemi.pulsesquared.messages.MessageSend(
            channel = { io.github.excusemi.pulsesquared.messages.MessageChannels.of(it) },
            location = {
                // A current position, else a last known one up to half an hour old with its age said; never an older one.
                val m = io.github.excusemi.pulsesquared.messages.MessageLocation
                if (!io.github.excusemi.pulsesquared.services.PhonePosition.granted(c)) null
                else io.github.excusemi.pulsesquared.watch.LastSeenAndroid.fix(c, m.FRESH_MS, staleOk = false, fallbackMs = m.RECENT_MS)?.let { f ->
                    m.text(f.lat, f.lon, f.timeMs?.let { System.currentTimeMillis() - it }) { min -> c.getString(R.string.msg_location_age, min.toInt()) }
                }
            },
            buzz = { r ->
                val title = c.getString(if (r.ok) R.string.msg_buzz_sent else R.string.msg_buzz_failed)
                val pattern = AppStores.buzzPatterns(c).get(io.github.excusemi.pulsesquared.messages.MessageStep.patternOf(params, r.ok))
                RoutineHold.watch(c) { buzz(c, target, pattern, title, c.getString(R.string.bind_act_send)).ok }
            },
            log = { AppLog.log(LogSource.App, it) },
            placeholders = { zone -> io.github.excusemi.pulsesquared.messages.MessagesRunner.placeholderValues(c, zoneId = zone) },
        )
    }
}
