package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.Glance
import io.github.excusemi.pulsesquared.notifications.WatchNotifications
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Occurrence
import io.github.excusemi.pulsesquared.routine.engine.RoutineState
import io.github.excusemi.pulsesquared.routine.engine.RoutineText
import io.github.excusemi.pulsesquared.routine.engine.StepContext
import io.github.excusemi.pulsesquared.routine.engine.StepOutcome
import io.github.excusemi.pulsesquared.routine.engine.WatchMessageRecord
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.watch.AppStores
import org.avmedia.gshockapi.casio.NotificationSender

/**
 * The steps in the app: a message on the watch (queued for the link while the watch is away, until its deadline),
 * forwarding a phone notification to the mirror layer, and the app's and plugins' actions. Each message to the watch
 * is recorded with its routine, run and step.
 */
object AppSteps {
    /** A message without a deadline of its own is over after this long. */
    const val OWN_MAX_AGE_MS = 12 * 3_600_000L

    suspend fun run(c: Context, step: StepCall, def: StepDef, ctx: StepContext, state: RoutineState): StepOutcome = when (step.call.key) {
        B.MESSAGE -> message(c, step, ctx, state)
        B.FORWARD -> forward(c, step, ctx, state)
        // An update without an alert: only its entry on the watch follows it, and with something new to tell what sends it
        // on. The rest (a buzz, the phone rings) ran for the notification already.
        else -> if (ctx.update && ctx.trigger.key == B.NOTIFICATION && !(ctx.sendOn && sendsOn(step.call.key))) StepOutcome.done("not_again")
            else action(c, step, def, ctx)
    }

    /** Whether the step [key] tells it elsewhere: Send a message (web calls too) and Home Assistant's actions. */
    internal fun sendsOn(key: String): Boolean = key == B.SEND || key.startsWith(AppRoutineCatalog.HOME_ASSISTANT + "/")

    /** [params] of a step of a silent update: Send a message does not buzz the watch about it either. */
    internal fun unheard(params: Map<String, String>): Map<String, String> = params +
        listOf(io.github.excusemi.pulsesquared.messages.MessageStep.SENT_PATTERN, io.github.excusemi.pulsesquared.messages.MessageStep.FAILED_PATTERN).associateWith { BuzzPattern.NONE }

    /** When a message of [ctx] is over: the occurrence's end, else its moment, else its deadline, else 12 h from now. */
    fun until(ctx: StepContext, now: Long): Long {
        val o = ctx.occurrence
        return listOfNotNull(o.end, o.instant.takeIf { it > now && ctx.trigger.shape == io.github.excusemi.pulsesquared.routine.model.Shape.MOMENT }, o.deadline)
            .firstOrNull { it > now } ?: (now + OWN_MAX_AGE_MS)
    }

    /** The key of a step's message: an update of the occurrence replaces it, its end deletes it. */
    fun key(o: Occurrence, step: String) = "rt:${o.id}:$step"

    private suspend fun message(c: Context, step: StepCall, ctx: StepContext, state: RoutineState): StepOutcome {
        val now = System.currentTimeMillis()
        val format = format(c)
        val title = RoutineText.fill(Params.text(step.call.arg(B.TITLE)).orEmpty(), ctx.values, ctx.trigger.values, format)
        val text = RoutineText.fill(Params.text(step.call.arg(B.TEXT)).orEmpty(), ctx.values, ctx.trigger.values, format)
        val asked = if (ctx.silent || ctx.update) BuzzPattern.LIST else Params.text(step.call.arg(B.PATTERN)) ?: BuzzPattern.NORMAL
        val key = key(ctx.occurrence, step.id)
        val until = until(ctx, now)
        val hub = runCatching { c.appEntry().pluginHub() }.getOrNull() ?: return StepOutcome.failed("no_hub")
        val app = c.getString(io.github.excusemi.pulsesquared.R.string.bind_provider)
        val targets = targets(c, ctx.watch, hub)
        if (targets.isEmpty()) return StepOutcome.failed("no_watch")
        var alerted = false
        var codes = mutableListOf<String>()
        var id: Int? = null
        for (w in targets) {
            val record = WatchMessageRecord(0, key, ctx.routine.id, ctx.run, step.id, w, now, WatchMessageRecord.QUEUED, title, text, until)
            // Not connected, or gone on its kept session: queued, sent when it is back.
            val address = hub.linkedAddressOf(WatchId(w))
            if (address == null) {
                state.addMessage(record)
                codes += "queued_for_link"
                continue
            }
            val n = PluginHub.toAppNotification(WatchNotification(NotificationKind.GENERIC, app, title, text), Glance.Kind.ROUTINE, app).copy(key = key)
            // A silent update is the same entry, as with a forwarded notification ([forward]).
            val recorded = !(ctx.update && ctx.trigger.key == B.NOTIFICATION)
            val waits = io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.notificationsWait == true || WatchNotifications.forWatch(address)?.let { it.putBackAhead() || ((ctx.silent || ctx.update) && it.rings(key)) } == true
            val out = handoff.send(record, state, waits, recorded, linkUp = { linkUp(c, address) }, keptId = { WatchNotifications.forWatch(address)?.let { kept(it, key) } ?: 0 }) {
                WatchNotifications.forWatch(address)?.send(n, AppStores.buzzPatterns(c).get(asked), what = "routine", until = until, source = ctx.routine.id)
                    ?: NotificationSender.Outcome.WRITE_FAILED
            }
            if (out == null) {
                codes += "queued_for_link"
                if (asked != BuzzPattern.LIST) alerted = true
                continue
            }
            val sent = out == NotificationSender.Outcome.SENT
            val outcome = when {
                sent -> WatchMessageRecord.SENT
                out == NotificationSender.Outcome.EMPTY -> WatchMessageRecord.PAUSED
                else -> WatchMessageRecord.FAILED
            }
            val watchId = WatchNotifications.forWatch(address)?.let { kept(it, key) } ?: 0
            if (recorded) state.addMessage(record.copy(outcome = outcome, id = watchId))
            if (sent) { id = watchId; if (asked != BuzzPattern.LIST) alerted = true }
            codes += outcome
        }
        val ok = codes.any { it == WatchMessageRecord.SENT || it == "queued_for_link" || it == WatchMessageRecord.PAUSED }
        return StepOutcome(ok, codes.distinct().joinToString("+"), id, alerted)
    }

    /** The messages on their way: none holds the engine while it waits for its watch. */
    private val handoff = MessageHandoff(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO))

    private fun linkUp(c: Context, address: String): Boolean = runCatching { c.appEntry().repository().isConnectedTo(address) }.getOrDefault(true)

    private fun kept(w: WatchNotifications, key: String): Int? = runCatching { w.keptId(key) }.getOrNull()

    /** The watches a step of [watch] goes to: that one, or every connected one, else the watch seen last (for its next link). */
    fun targets(c: Context, watch: String, hub: PluginHub): List<String> {
        if (watch != Routine.ALL) return listOf(watch)
        val live = hub.connectedWatches().map { it.first.key }
        if (live.isNotEmpty()) return live
        val last = io.github.excusemi.pulsesquared.utils.LocalDataStorage.get(c, "LastDeviceAddress", "").orEmpty()
        return listOfNotNull(io.github.excusemi.pulsesquared.watch.WatchIds.of(last).takeIf { it.isNotBlank() })
    }

    /** What a queued message's send at a new link leaves ([queuedOutcome]): its record and its log words. */
    internal data class QueuedSend(val outcome: String, val said: String)

    /**
     * What a queued message's send at a new link leaves. Still queued (tried again at the next link, until its time is
     * over) only when it surely did not reach the watch: held back before a byte went out, or the link down by the end.
     * A write that went out unconfirmed is never sent again (it may be on the watch): failed, said as unconfirmed.
     */
    internal fun queuedOutcome(out: NotificationSender.Outcome, linkUp: Boolean): QueuedSend = when {
        out == NotificationSender.Outcome.SENT -> QueuedSend(WatchMessageRecord.SENT, "sent on the new link")
        out == NotificationSender.Outcome.HELD_TOO_LONG || (out == NotificationSender.Outcome.WRITE_FAILED && !linkUp) ->
            QueuedSend(WatchMessageRecord.QUEUED, "not sent on the new link (${out.name}); it waits for the next link")
        out == NotificationSender.Outcome.WRITE_FAILED -> QueuedSend(WatchMessageRecord.FAILED, "unconfirmed on the new link (it may be on the watch); not sent again")
        else -> QueuedSend(WatchMessageRecord.FAILED, "failed on the new link (${out.name})")
    }

    /** A new link of [watch]: its queued messages that are not over go out, the first alerting and the rest silent. */
    suspend fun sendQueued(c: Context, watch: String, state: RoutineState) {
        val now = System.currentTimeMillis()
        val queued = state.queued(watch, now)
        if (queued.isEmpty()) return
        val hub = runCatching { c.appEntry().pluginHub() }.getOrNull() ?: return
        val address = hub.addressOf(WatchId(watch)) ?: return
        val w = WatchNotifications.forWatch(address) ?: return
        val app = c.getString(io.github.excusemi.pulsesquared.R.string.bind_provider)
        var first = true
        for (m in queued) {
            val n = PluginHub.toAppNotification(WatchNotification(NotificationKind.GENERIC, app, m.title, m.text), Glance.Kind.ROUTINE, app).copy(key = m.key)
            val pattern = AppStores.buzzPatterns(c).get(if (first) BuzzPattern.NORMAL else BuzzPattern.LIST)
            val out = handoff.sendQueued(m, state, linkUp = { linkUp(c, address) }, keptId = { kept(w, m.key) ?: 0 }) { w.send(n, pattern, what = "routine", until = m.until) }
            if (out == NotificationSender.Outcome.SENT) first = false
        }
    }

    /** [o]'s moment left its feed before its deadline: its messages come off the watch and out of the queue. */
    suspend fun retract(c: Context, o: Occurrence) {
        val hub = runCatching { c.appEntry().pluginHub() }.getOrNull() ?: return
        for ((_, address) in hub.connectedWatches()) {
            val w = WatchNotifications.forWatch(address) ?: continue
            (w.keys() + w.waiting()).distinct().filter { it.startsWith("rt:${o.id}:") }.forEach { w.removed(it) }
        }
        LiveRoutines.engine?.state?.let { s ->
            s.messages(null, 500).filter { it.key.startsWith("rt:${o.id}:") && it.outcome == WatchMessageRecord.QUEUED }
                .forEach { s.setOutcome(it.key, it.watch, WatchMessageRecord.EXPIRED, 0) }
        }
    }

    /** The phone notifications forwarded lately, by key and watch: the strongest pattern wins when two routines forward one to a watch. */
    private val forwarded = ForwardGuard()

    /** The phone call [key] ended ([ForwardGuard.forget]). */
    fun callEnded(key: String) = forwarded.forget(key)

    /** The notification [key] was posted again with news: it goes out as a new one. */
    fun newAgain(key: String) = forwarded.forget(key)

    private fun forward(c: Context, step: StepCall, ctx: StepContext, state: RoutineState): StepOutcome {
        val key = ctx.occurrence.source
        val posted = PhoneMirror.posted(key) ?: return StepOutcome.failed("notification_gone")
        val rings = posted.n.type == io.github.excusemi.pulsesquared.notifications.PhoneNotificationType.RINGING
        val pattern = AppStores.buzzPatterns(c).get(if (ctx.silent || ctx.update) BuzzPattern.LIST else PhoneRoutines.alertOf(step.call, rings))
        val now = System.currentTimeMillis()
        val all = posted.routed(pattern, ctx.watch, Params.switch(step.call.arg(B.APP_NAME)))
        // Only the watches that did not get it lately with this pattern or a stronger one: a routine for watch B still
        // forwards what a routine for watch A just sent there. None connected: guarded by the routine's watch.
        val targets = all.to.ifEmpty { listOf(ForwardGuard.later(ctx.watch)) }
        val fresh = forwarded.take(key, targets, pattern.strength, now, ctx.update)
        if (fresh.isEmpty()) return StepOutcome.done("already_forwarded")
        val way = PhoneMirror.Way.of(posted.n, all.to.size)
        val routed = if (all.to.isEmpty()) all else all.copy(to = all.to.filter { it in fresh }, patterns = all.patterns.filterKeys { k -> fresh.any { it.uppercase() == k } })
        PhoneMirror.forwarded(key, way, ctx.update, routed.end.takeIf { routed.to.isNotEmpty() })
        org.avmedia.gshockapi.ProgressEvents.onNext("AppNotification", routed)
        // An earlier post of it that still waited: the watch gets it with this one.
        routed.to.forEach { mirrorSent(key, io.github.excusemi.pulsesquared.watch.WatchIds.of(it), state) }
        // Recorded as a message of this run, so "Sent to the watch" lists it and its why page opens; an update is the same entry.
        if (!ctx.update) forwardRecords(key, ctx, step.id, routed.to.map { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) }, now, way).forEach(state::addMessage)
        return StepOutcome.done(forwardCode(way, ctx.update), alerted = !ctx.update && !pattern.silent)
    }

    /** The step's result code of a forward that got as far as [way]: with no watch connected nothing was sent yet. */
    internal fun forwardCode(way: PhoneMirror.Way, update: Boolean): String = when (way) {
        PhoneMirror.Way.SENT -> if (update) "updated" else "forwarded"
        PhoneMirror.Way.WAITS -> "waits_for_watch"
        PhoneMirror.Way.NOT_SENT -> "no_watch"
    }

    /** The phone notification [key] reached [watch] (a key): its record that waited for a link says sent. */
    fun mirrorSent(key: String, watch: String, state: RoutineState? = LiveRoutines.engine?.state) { state?.mirrored(key, watch, WatchMessageRecord.SENT) }

    /** The phone notification [key] is gone from the phone: a record that still waits for a link never goes out. */
    fun mirrorGone(key: String, state: RoutineState? = LiveRoutines.engine?.state) { state?.mirrored(key, null, WatchMessageRecord.EXPIRED) }

    /**
     * The records of a forwarded phone notification [key] (its status bar key) for the [watches] (keys) it went to: the
     * app and who as title ("Chat: Sam"), what as text, as the fire carried them. None connected: one record for [StepContext.watch],
     * marked [WatchMessageRecord.MIRROR_LATER] (the mirror layer sends it on the next link, not the routine queue), or
     * [WatchMessageRecord.EXPIRED] for a call ([PhoneMirror.Way.NOT_SENT]).
     */
    fun forwardRecords(key: String, ctx: StepContext, step: String, watches: List<String>, now: Long, way: PhoneMirror.Way): List<WatchMessageRecord> {
        val v = ctx.values
        val title = listOfNotNull(v["app"], v["title"]).filter { it.isNotBlank() }.joinToString(": ")
        val text = v["text"].orEmpty()
        val until = now + OWN_MAX_AGE_MS
        val later = if (way == PhoneMirror.Way.NOT_SENT) WatchMessageRecord.EXPIRED else WatchMessageRecord.MIRROR_LATER
        if (watches.isEmpty()) return listOf(WatchMessageRecord(0, key, ctx.routine.id, ctx.run, step, ctx.watch, now, later, title, text, until))
        return watches.distinct().map { w -> WatchMessageRecord(0, key, ctx.routine.id, ctx.run, step, w, now, WatchMessageRecord.SENT, title, text, until) }
    }

    /** An app or plugin action, run as the routines of before ran it (the step's args as its fields). */
    private suspend fun action(c: Context, step: StepCall, def: StepDef, ctx: StepContext): StepOutcome {
        val actionKey = AppRoutineCatalog.appAction(step.call.key)?.let { io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(it) } ?: step.call.key
        val ref = ProviderRegistry.app.action(actionKey) ?: return StepOutcome.failed(StepFail.code(StepFail.ACTION_GONE))
        val params = step.call.args.mapValues { (_, a) ->
            when (a) {
                is Arg.Scalar -> a.v
                is Arg.Ids -> a.v.joinToString(",")
                is Arg.Refs -> a.v.joinToString(",") { it.id }
            }
        }
        // The action fills the app's values itself ({near}, {distance}: the message asks for the location), and a web
        // body's {text} is the message: neither is removed here.
        val texts = params.mapValues { (k, v) -> RoutineText.fill(v, ctx.values, ctx.trigger.values, format(c), keep = keepOf(actionKey), keepAlways = keepAlwaysOf(actionKey, k)) }
        val run: suspend () -> StepResult = {
            AppActions.run(c, if (ctx.update && actionKey == SEND_KEY) unheard(texts) else texts, ref, ActionRun(ctx.routine.id, if (ctx.watch == Routine.ALL) "" else ctx.watch, ctx.routine.name ?: ctx.trigger.name, ctx.causedBy))
        }
        val r = if (forWatch(actionKey)) run() else RoutineHold.during(c) { run() }
        if (!r.ok) io.github.excusemi.pulsesquared.log.AppLog.log(LogSource.App, "Routine ${ctx.routine.id} ${ctx.run}: step ${step.id} failed: ${r.text}")
        return if (r.ok) StepOutcome.done(r.code) else StepOutcome.failed(StepFail.code(r.why))
    }

    private val SEND_KEY get() = io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(
        io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND)

    /** Whether the action [actionKey] only writes to the watch and waits for it: the phone is not held awake for it ([RoutineHold]). */
    internal fun forWatch(actionKey: String): Boolean = with(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider) {
        actionKey == key(SETTING) || actionKey == key(BUZZ)
    }

    /** The placeholders the action [actionKey] fills itself: only Send a message ({near}, {distance}). */
    internal fun keepOf(actionKey: String): Set<String> = if (actionKey == SEND_KEY) RoutineText.APP_VALUES else emptySet()

    /** Send a message's web body keeps its {text} (the message); any other action's param is filled as it is. */
    internal fun keepAlwaysOf(actionKey: String, param: String): Set<String> =
        if (actionKey == SEND_KEY && param == io.github.excusemi.pulsesquared.messages.MessageStep.BODY) RoutineText.BODY_KEEP else emptySet()

    /** Times as the app shows them (its 12/24 h setting), distances in km. */
    fun format(c: Context): RoutineText.Format = object : RoutineText.Format {
        override fun time(ms: Long): String = io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderText.time(ms, java.time.ZoneId.systemDefault(),
            io.github.excusemi.pulsesquared.utils.AppClock.hour24(c))
        override fun distance(metres: Double): String = "%.1f km".format(metres / 1000)
        override fun number(v: Double): String = RoutineText.number(v, io.github.excusemi.pulsesquared.i18n.AppLanguage.resources(c).configuration.locales[0])
    }
}
