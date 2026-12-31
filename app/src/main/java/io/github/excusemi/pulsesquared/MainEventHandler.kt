package io.github.excusemi.pulsesquared

import io.github.excusemi.pulsesquared.di.appEntry
import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.catalog.SettingQueue
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationDelivery
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.services.NotificationMonitorService
import io.github.excusemi.pulsesquared.session.ConnectionCause
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.utils.ActivityProvider
import io.github.excusemi.pulsesquared.watch.CurrentWatch
import io.github.excusemi.pulsesquared.watch.LastSeenAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.AppNotification
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents
import timber.log.Timber

/**
 * App-level side effects of connection events. Navigation is not handled here: it is derived from
 * the watch Session by [AppScreenState].
 */
class MainEventHandler(
    private val context: GShockApplication,
    private val repository: GShockRepository,
    private val sessionManager: SessionManager,
    private val pluginHub: PluginHub,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun setupEventSubscription() {
        afterMeasuring()
        val eventActions = arrayOf(
            EventAction("WaitForConnection") { handleWaitForConnection() },
            EventAction("HomeTimeUpdated") {},
            EventAction("AppNotification") { handleAppNotification() },
            EventAction("LocationServicesDisabled") { handleLocationServicesDisabled() }
        )

        ProgressEvents.subscribe(eventActions)
        observeSessions()
        observeWatchFeatures()
        // Several watches: each sync watch that shows up gets its visit (time, health read, waiting writes, let go).
        io.github.excusemi.pulsesquared.sync.SyncVisitRunner(context, repository, sessionManager).start()
    }

    /** Each session once (a focus change never replays it), as its own watch's: the watch is taken when it is Ready. */
    private fun observeSessions() {
        scope.launch {
            sessionManager.everySession().collect { session ->
                launch { startNotificationServiceWhenReady(session) }
                launch { reportErrorWhenClosed(session) }
                launch { pluginEvents(session) }
            }
        }
    }

    /** The watch of [session] (its key in the session map, else its reported or link address); "" while not known. */
    private fun addressOf(session: Session, state: SessionState): String =
        sessionManager.addressOfSession(session) ?: state.watch.address.uppercase()

    /** A sync watch (by the session's own watch): its screens may show, but none of an always-connected watch's work runs on it. */
    private fun visiting(address: String): Boolean =
        address.isNotBlank() && io.github.excusemi.pulsesquared.session.WatchRoles.isSync(address)

    private suspend fun startNotificationServiceWhenReady(session: Session) {
        val state = session.state.first { it.phase !is SessionPhase.Connecting }
        val address = addressOf(session, state)
        if (visiting(address)) return
        if (state.phase is SessionPhase.Ready && supportsNotifications(address)) {
            if (!NotificationMonitorService.startService(context)) {
                val watch = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
                val on = watch.isNotBlank() && runCatching { io.github.excusemi.pulsesquared.routine.live.PhoneRoutines.forwarding(io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context).all.value, watch).isNotEmpty() }.getOrDefault(false)
                NotificationMonitorService.accessMissingLine(watch, on, granted = false)?.let { AppLog.log(LogSource.App, it) }
            }
        }
    }

    /** Whether the watch [address] shows phone notifications, on its own link; with one watch and no address yet, the one link's. */
    private fun supportsNotifications(address: String): Boolean =
        if (address.isBlank()) repository.supportsAppNotifications() else repository.supportsAppNotifications(address)

    /** The plugins hear when a watch is ready and when its session ends (they send to it only in between). */
    private suspend fun pluginEvents(session: Session) {
        val state = session.state.first { it.phase !is SessionPhase.Connecting }
        val address = addressOf(session, state)
        if (state.phase !is SessionPhase.Ready || visiting(address)) return
        val key = if (address.isBlank()) runCatching { CurrentWatch.key() }.getOrDefault("") else io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
        connection(key, true)
        LastSeenAndroid.record(context, key, dropped = false)
        pluginHub.onSessionReady(address, state.watch.name, state.cause)
        // Each always-connected watch's own work runs per watch ([watchFeatures]), and the smart alarm's connected watch
        // is the one its work runs for.
        io.github.excusemi.pulsesquared.flavor.Flavor.support.onWatchReady(context)
        // A long link drop is a disconnect and its return a connect ([io.github.excusemi.pulsesquared.session.LinkEvents]);
        // a close while already gone says nothing again.
        val link = io.github.excusemi.pulsesquared.session.LinkEvents { connected, at -> connection(key, connected, at) }
        try {
            link.follow(session.state)
        } finally {
            if (!link.gone) connection(key, false)
            LastSeenAndroid.record(context, key, dropped = true)
            pluginHub.onSessionClosed(key)
        }
    }

    /**
     * The work of each always-connected watch, whichever is focused: its wake-up alarms, its waiting setting changes
     * (then the "When" rules), its auto light and automatic face, each with its own settings, at each link up.
     */
    private fun observeWatchFeatures() {
        val seen = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
        scope.launch {
            sessionManager.sessions.collect { map ->
                map.forEach { (address, session) -> if (seen.add(session.id)) launch { watchFeatures(address, session) } }
            }
        }
    }

    private suspend fun watchFeatures(address: String, session: Session) {
        val state = session.state.first { it.phase !is SessionPhase.Connecting }
        // The map's key is the watch (the reported address may still be blank): never taken for an always-connected one.
        if (state.phase !is SessionPhase.Ready || visiting(address)) return
        val name = state.watch.name.ifBlank { address }
        val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
        var dropped = false
        try {
            session.state.takeWhile { it.phase !is SessionPhase.Closed }.map { it.link == LinkState.UP }.distinctUntilChanged().collect { up ->
                if (up) {
                    io.github.excusemi.pulsesquared.watch.PerWatch.linkUp(address)
                    AppLog.log(LogSource.App, "Watch features: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, name)} link up: wake-up alarms, waiting changes, auto light and automatic face run on it")
                    // Back on a kept session (its first link up is recorded with the session's ready).
                    if (dropped) LastSeenAndroid.record(context, key, dropped = false)
                    afterConnectOn(address)
                } else {
                    io.github.excusemi.pulsesquared.watch.PerWatch.linkDown(address)
                    runCatching { pluginHub.onLinkDown(key) }
                    // A kept session outlives its link: last seen is the drop, not the session's end.
                    dropped = true
                    AppLog.log(LogSource.App, "Last seen: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address, name)} link dropped on its kept session: its time stored now")
                    LastSeenAndroid.record(context, key, dropped = true)
                }
            }
        } finally {
            io.github.excusemi.pulsesquared.watch.PerWatch.linkDown(address)
        }
    }

    /** [afterConnect] for one watch, as that watch's work. */
    private fun afterConnectOn(address: String) {
        val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
        // Writes held while the watch was busy until this link go out with the waiting changes below.
        io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.onLink(key)
        runCatching { context.appEntry().backgroundHealthSync().readIfLeft(address) }
        // Each part after its delay, unless the watch is in a measurement or exercise screen by then (the setup's 0x28
        // says so): then none of it runs on this link, all of it runs when the watch is free again.
        // Each part belongs to this link: after a drop (and a quick return) the parts of the old link do not run, the
        // new link has its own.
        val link = io.github.excusemi.pulsesquared.watch.PerWatch.link(address)
        fun later(ms: Long, block: suspend () -> Unit) = scope.launch(Dispatchers.IO) {
            delay(ms)
            if (!io.github.excusemi.pulsesquared.watch.PerWatch.sameLink(address, link)) return@launch
            if (linkUpWaits(key)) return@launch
            block()
        }
        later(4_000) {
            repository.onWatch(address) {
                SmartAlarmRunner.connected(context)
                val queue = EntryPointAccessors.fromApplication(context.applicationContext, SmartAlarmRunner.WatchEntry::class.java).catalog().queue
                runCatching { queue.sendTo(key) { repository.isConnectedTo(address) } }
                // The old settings of a watch that was reset, when the person asked for them.
                io.github.excusemi.pulsesquared.watchreset.WatchResetRunner.resume(address)
            }
        }
        later(6_000) { repository.onWatch(address) { io.github.excusemi.pulsesquared.conditions.WhenRunner.connected(context) } }
        // The phone's clock was set while this watch was away (or its sync then failed): the time now.
        later(5_000) { runCatching { io.github.excusemi.pulsesquared.time.PhoneClock.sendIfPending(context, address) } }
        // Vibrate only during Do Not Disturb: the watch as the phone's Do Not Disturb wants it now.
        later(7_000) { repository.onWatch(address) { io.github.excusemi.pulsesquared.notifications.DndVibrate.connected(context) } }
        later(8_000) { repository.onWatch(address) { io.github.excusemi.pulsesquared.routines.WhileRunner.check(context) } }
        // The calendars again (the routines' feed and facts), when something uses them; the routines' queued messages go out on the link's own event.
        later(9_000) { io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRuntime.connected(context) }
        later(10_000) { repository.onWatch(address) { io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.connected(context) } }
    }

    /** Whether the link-up work of [key] waits for the end of a measurement (it runs again when the watch is free). */
    private fun linkUpWaits(key: String): Boolean {
        val gate = io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared
        if (!gate.measuring(key)) return false
        gate.held(key, io.github.excusemi.pulsesquared.catalog.WatchBusyGate.LINK_UP)
        return true
    }

    /** The link-up work of a watch that was measuring runs when it is free again. Once, at the app's start. */
    private fun afterMeasuring() {
        io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.onFree += { _, address, waited ->
            if (io.github.excusemi.pulsesquared.catalog.WatchBusyGate.LINK_UP in waited && address.isNotBlank() && repository.isConnectedTo(address)) afterConnectOn(address)
        }
    }

    private fun connection(key: String, connected: Boolean, at: Long? = null) {
        Events.emit(
            EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(key),
            mapOf(EventText.CONNECTED to EventField(connected)), watch = key, at = at,
        )
    }

    private suspend fun reportErrorWhenClosed(session: Session) {
        val closed = session.state.first { it.phase is SessionPhase.Closed }.phase
                as SessionPhase.Closed
        if (!closed.isError) return

        val message = closed.reason.ifBlank { context.getString(R.string.watch_connection_ended) }
        Timber.e("Session closed with an error: $message")
        // Only a connection the person started gets a message on screen; one the app or the watch started in the
        // background (a background read, a reconnect after sleep) ends in the App log only. The cause is that watch's own.
        val cause = errorCause(session)
        val label = io.github.excusemi.pulsesquared.session.WatchLabel.of(addressOf(session, session.state.value).ifBlank { null }) ?: "a watch"
        val why = io.github.excusemi.pulsesquared.session.closeWhy(closed.reason, closed.cause)
        AppLog.failure(LogSource.App, "Session closed with an error ($label, started by ${cause.name.lowercase()}): $why")
        if (!io.github.excusemi.pulsesquared.session.errorShowsSnackbar(cause)) return
        AppSnackbar(message)
    }

    /** Who started [session]: known once it was ready, else who is starting its own watch's connection now (its own link). */
    private fun errorCause(session: Session): ConnectionCause =
        io.github.excusemi.pulsesquared.session.errorCauseOf(session.state.value.cause, addressOf(session, session.state.value))

    private fun handleAppNotification() = sendToWatches()

    /**
     * Several watches: the notification goes to the connected always-connected watches its routine forwards it to,
     * each on its own link with its own list. One line says which watches it went to.
     */
    private fun sendToWatches() {
        // The watches that took it ([io.github.excusemi.pulsesquared.services.RoutedNotification], each by its own setting).
        val payload = ProgressEvents.getPayload("AppNotification")
        val routed = payload as? io.github.excusemi.pulsesquared.services.RoutedNotification
        val n = routed?.notification ?: payload as? AppNotification ?: return
        val targets = io.github.excusemi.pulsesquared.notifications.WatchNotifications.targets(
            routed?.to?.map { it.uppercase() }?.filter { it in sessionManager.activeAddresses() } ?: sessionManager.activeAddresses(),
            alwaysConnected = { !io.github.excusemi.pulsesquared.session.WatchRoles.isSync(it) },
            shows = { repository.supportsAppNotifications(it) },
        )
        AppLog.log(LogSource.App, "Phone notification from ${n.app}: to ${targets.joinToString().ifEmpty { "no watch" }}")
        targets.forEach { address ->
            val sent = PhoneNotificationDelivery.queueNow(scope) {
                // How this watch buzzes for it: the person's, type's or app's buzz pattern (silently past the app's limit).
                io.github.excusemi.pulsesquared.notifications.WatchNotifications.forWatch(address)
                    ?.send(routed?.shown ?: n, routed?.patterns?.get(address.uppercase()) ?: io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL_PATTERN,
                        routed?.dnd ?: io.github.excusemi.pulsesquared.notifications.DndWay.APP, what = "phone")
                    ?: org.avmedia.gshockapi.casio.NotificationSender.Outcome.WRITE_FAILED
            }
            scope.launch(Dispatchers.IO) {
                val outcome = runCatching { sent.await() }.getOrNull()
                PhoneNotificationDelivery.line(n.app, outcome)?.let { AppLog.log(LogSource.App, "$it [${io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: address}]") }
            }
        }
    }

    private fun handleWaitForConnection() {
        CoroutineScope(Dispatchers.Default).launch {
            context.companionDeviceCoordinator.checkPairedDevicesOrNotify()
        }
    }

    private fun handleLocationServicesDisabled() {
        CoroutineScope(Dispatchers.Main).launch {
            val activity = ActivityProvider.getCurrentActivity() ?: run {
                Timber.e("No activity available to show location services dialog")
                return@launch
            }

            AlertDialog.Builder(activity)
                .setTitle(R.string.location_off_title)
                .setMessage(R.string.location_off_text)
                .setPositiveButton(R.string.location_off_open) { _, _ ->
                    activity.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                .setNegativeButton(R.string.cancel, null)
                .setCancelable(false)
                .show()
        }
    }

}
