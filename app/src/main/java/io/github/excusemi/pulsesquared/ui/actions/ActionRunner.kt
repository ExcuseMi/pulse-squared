package io.github.excusemi.pulsesquared.ui.actions

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.ActionContainer
import io.github.excusemi.pulsesquared.session.ConnectionButton
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ActionRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val actionContainer: ActionContainer,
    private val pluginHub: io.github.excusemi.pulsesquared.plugins.PluginHub,
    private val backgroundHealthSync: io.github.excusemi.pulsesquared.ui.health.BackgroundHealthSync,
    private val api: io.github.excusemi.pulsesquared.data.repository.GShockRepository,
    private val fixedPorts: io.github.excusemi.pulsesquared.ui.watchhealth.FixedPortsWriter,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun setupActionSubscriptions() {
        // Everything here is driven by the Session: actions run once per Session when it is Ready,
        // and again whenever the watch asks for them. There is no ordering dependency on other
        // subscribers of the connection events. Each session once (a focus change never runs them again), each as its
        // own watch's work: the watch is taken when the session is Ready and every step names it.
        scope.launch {
            sessionManager.everySession().collect { session ->
                launch { runActionsWhenReady(session) }
                launch { runActionsOnRequest(session) }
            }
        }
        Timber.i("Action subscriptions registered at process scope (no UI required)")
    }

    /** The watch of a Ready [session], "" while not known (one watch at a time: the one link, as before). */
    private fun watchOf(session: Session): String = sessionManager.addressOfSession(session).orEmpty()

    private suspend fun runActionsWhenReady(session: Session) {
        val state = session.state.first { it.phase !is SessionPhase.Connecting }
        if (state.phase !is SessionPhase.Ready) return
        val address = watchOf(session).ifBlank { state.watch.address.uppercase() }
        // Several watches: a sync watch gets its visit ([io.github.excusemi.pulsesquared.sync.SyncVisitRunner]), not these.
        if (address.isNotBlank() && io.github.excusemi.pulsesquared.session.WatchRoles.isSync(address)) return
        val name = state.watch.name.ifBlank { address }

        // The plugins (Home Assistant, ...) get the watch values after each connection.
        pluginHub.onSync(address)
        // The battery and the health read fill the watch's card ("Reading..." meanwhile), with or without a screen.
        scope.launch(Dispatchers.IO) {
            api.onWatch(address) {
                io.github.excusemi.pulsesquared.ui.devices.CardRead.run(address, battery = { api.getBatteryLevel() }, storeBattery = { storeBattery(address, it, state.watch.name) },
                    health = { backgroundHealthSync.runIfDue(address) })
                // A watch that connects only now and then: its sync, and what its pages show while it is away (read on
                // its own link, never the focused watch's).
                io.github.excusemi.pulsesquared.watchkept.ClassicRead.run(context, api, address, state.watch.name)
                // Fixed tide ports: today's high tides into the own points, once a day (after the reads, off their link time).
                runCatching { fixedPorts.refreshOnConnect() }.onFailure { Timber.w(it, "Tide fixed ports refresh failed ($name)") }
                // Heart rate sensor: after the health read, so the night's record is known.
                io.github.excusemi.pulsesquared.hrsensor.HrSensor.atConnection(context)
                // The watch shows 12 or 24 hours as the phone does.
                io.github.excusemi.pulsesquared.ui.settings.WatchClock.followNow(context)
                // A Units change made while the watch was away.
                io.github.excusemi.pulsesquared.ui.settings.WatchUnits.followNow(context)
            }
        }

        when (state.button) {
            ConnectionButton.FROM_ACTION -> actionContainer.runActionsForActionButton(context, address)
            ConnectionButton.AUTOMATIC_SYNC -> actionContainer.runActionsForAutoTimeSetting(context, address)
            ConnectionButton.FIND -> {
                // The session waits for the ring its button really started or joined (by its id, maybe after a read
                // retry): its end is seen even when it fails at once, another ring's end does not move it. No ring
                // started (actions not read, no link): the screen leaves at once.
                actionContainer.runActionFindPhone(context, address,
                    onRing = { ring -> scope.launch { leaveFindPhoneWhenRingEnds(session, ring) } },
                    notRun = { session.leaveFindPhone() })
            }
            ConnectionButton.NORMAL -> actionContainer.runActionForConnection(context, address)
            ConnectionButton.ALWAYS_CONNECTED -> actionContainer.runActionForAlwaysConnected(context, address)
            null -> Unit
        }
    }

    /**
     * Runs the actions each time an always-connected watch requests it (the session's
     * `isRunningActions` turns on), and clears the flag when they have been started. Ends with the
     * session.
     */
    private suspend fun runActionsOnRequest(session: Session) {
        session.state
            .takeWhile { it.phase !is SessionPhase.Closed }
            .map { it.isRunningActions }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                val address = watchOf(session)
                backgroundHealthSync.onConnection(address)
                actionContainer.runActionsForActionButton(context, address, afterRun = { session.endRunActions() }, notRun = { session.endRunActions() })
            }
    }

    private fun storeBattery(address: String, level: Int, watchName: String) = keepBattery(context, address, level, watchName)

    companion object {
        /**
         * The battery level of [address] kept with its read-at (its battery history) and on its stored snapshot (the
         * Devices card and the first frame of its screens); a sync visit keeps it the same way.
         */
        fun keepBattery(context: Context, address: String, level: Int, watchName: String) {
            io.github.excusemi.pulsesquared.battery.WatchBattery.recordAsked(context, address, level, watchName)
            val store = io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context))
            val a = address.uppercase()
            store.save(a, (store.load(a) ?: io.github.excusemi.pulsesquared.ui.time.HomeSnapshot()).copy(batteryLevel = level))
        }
    }
}

/**
 * The Find phone screen of [session] (its watch's find phone button) leaves once its [ring] ended, by any path
 * ([PhoneFinder.endedRing], also an end before this looks); nothing when the session closes first.
 */
internal suspend fun leaveFindPhoneWhenRingEnds(session: Session, ring: Long,
    ended: kotlinx.coroutines.flow.StateFlow<Long> = PhoneFinder.endedRing) {
    val rang = kotlinx.coroutines.flow.merge(
        ended.filter { it >= ring }.map { true },
        session.state.filter { it.phase is SessionPhase.Closed }.map { false },
    ).first()
    if (rang) session.leaveFindPhone()
}
