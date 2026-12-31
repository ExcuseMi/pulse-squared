package io.github.excusemi.pulsesquared.sync

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.history.HistoryStore
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.Session
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.WatchRoles
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.WatchIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a [SyncVisits] visit for each session of a sync watch that becomes ready, as the
 * button that connected it asks ([SyncVisits.Kind]); an always-connected watch's connection is never touched.
 */
class SyncVisitRunner(
    private val context: Context,
    private val repository: GShockRepository,
    private val sessionManager: SessionManager,
    /** Where each session's wait and visit run; a test gives its own clock. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** The actions a visit's button runs (its lower-right press, its find phone button); a test gives its own. */
    private val actionContainer: () -> io.github.excusemi.pulsesquared.ActionContainer = {
        EntryPointAccessors.fromApplication(context.applicationContext, SmartAlarmRunner.WatchEntry::class.java).actions()
    },
    /** The wall clock of a visit (its start and its end, for the flicker guard); a test gives its fake clock. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val seen = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    fun start() {
        scope.launch {
            // Every session: a short-link watch gets its visit whichever watches are connected.
            sessionManager.everySession().collect { session ->
                if (seen.add(session.id)) launch { onSession(session) }
            }
        }
    }

    /** Each watch's session: its role and why, once it is ready; a watch that connects when it asks gets its visit. */
    private suspend fun onSession(session: Session) {
        // A session that stays Connecting longer is still waited for (until it is Ready or ends): it is seen once, so
        // giving up here left a slow sync watch without its visit and without its let-go.
        val state = withTimeoutOrNull(READY_WAIT_MS) { session.state.first { it.phase !is SessionPhase.Connecting } }
            ?: run {
                val address = sessionManager.addressOfSession(session) ?: "a watch"
                AppLog.log(LogSource.App, "Session: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} still connecting after ${READY_WAIT_MS / 1000} s; its role's work waits for it")
                withTimeoutOrNull(SyncVisits.VISIT_LIMIT_MS) { session.state.first { it.phase !is SessionPhase.Connecting } } ?: run {
                    // A sync watch that never gets ready would hold its half-open link: it is let go, its next ask is a
                    // new session (and a new visit).
                    if (WatchRoles.isSync(address)) {
                        AppLog.log(LogSource.App, "Session: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} still connecting after ${(READY_WAIT_MS + SyncVisits.VISIT_LIMIT_MS) / 60_000} min; let go")
                        sessionManager.letGo(address, "still connecting")
                        return
                    }
                    session.state.first { it.phase !is SessionPhase.Connecting }
                }
            }
        if (state.phase !is SessionPhase.Ready) return
        // Its watch, known once it is ready: its key with several watches, else its reported or its link's address.
        val address = sessionManager.addressOfSession(session) ?: return
        val name = state.watch.name.ifBlank { null }
        AppLog.log(LogSource.App, "Session: ${name ?: io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} ready, ${WatchRoles.describe(address, name ?: WatchRoles.nameOf(address))}")
        // What its model has, kept for its pages while it is away (its own link's info, never the focused watch's).
        repository.onWatch(address) {
            io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.info?.let { info ->
                io.github.excusemi.pulsesquared.watchvalues.ModelCaps.record(AppStores.watchStore(context), WatchIds.of(address), info.name, info.info)
            }
        }
        if (WatchRoles.isSync(address)) {
            io.github.excusemi.pulsesquared.watch.PerWatch.visitStarted(address)
            try { visit(address, session) } finally { io.github.excusemi.pulsesquared.watch.PerWatch.visitEnded(address) }
        }
    }

    private suspend fun visit(address: String, session: Session) {
        val key = WatchIds.of(address)
        val name = session.state.value.watch.name.ifBlank { address }
        // Why it connected, from its own link: the session's button, and the connect button itself (the session's
        // NORMAL is also what it says when nothing was read).
        val normalPressed = runCatching { io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.isNormalButtonPressed() }.getOrNull() == true
        val kind = SyncVisits.kindOf(session.state.value.button, normalPressed)
        val who = io.github.excusemi.pulsesquared.session.WatchLabel.of(address) ?: name
        SyncVisits.run(address, name, object : SyncVisits.Steps {
            /**
             * [findPhone] or its lower-right press, run as its own work: null when they ran within [BUTTON_LIMIT_MS],
             * else why not.
             */
            private suspend fun button(findPhone: Boolean): String? {
                val done = kotlinx.coroutines.CompletableDeferred<String?>()
                actionContainer().runForVisit(context, address, findPhone, afterRun = { done.complete(null) }, notRun = { done.complete("not run: $it") })
                return withTimeoutOrNull(BUTTON_LIMIT_MS) { done.await() } ?: if (done.isCompleted) null else "not run within ${BUTTON_LIMIT_MS / 1000} s"
            }

            override suspend fun actions(): String = button(findPhone = false) ?: "its lower-right button's actions ran"

            override suspend fun findPhone(): String {
                button(findPhone = true)?.let { return it }
                val ringing = io.github.excusemi.pulsesquared.ui.actions.PhoneFinder.ringing
                if (!ringing.value) return "ran; the phone did not ring"
                // The ring ends when the phone is lifted or after 30 s (or when this watch's session ends): it is let go after.
                withTimeoutOrNull(RING_LIMIT_MS) { ringing.first { !it } }
                return "the phone rang until it was lifted or its time was up"
            }

            override suspend fun hold(): String {
                if (io.github.excusemi.pulsesquared.utils.AppForeground.inFront.value) {
                    // As a tap on its card: its pages open and the screens show it (its changes go out on its link).
                    io.github.excusemi.pulsesquared.session.WatchList.hide()
                    io.github.excusemi.pulsesquared.session.OpenedWatch.open(address)
                    AppLog.log(LogSource.App, "Sync visit: $who held: its pages opened (the app is in front)")
                } else {
                    AppLog.log(LogSource.App, "Sync visit: $who held: the app is in the background; nothing is shown, its link is kept")
                }
                return HeldVisits.hold(address, session.state.map { it.phase !is SessionPhase.Closed && it.link == LinkState.UP })
            }

            override suspend fun battery(): String = repository.onWatch(address) {
                // A GMW-B5000 family watch: its fact checks first, once per visit (its status transfer is then kept for the battery).
                val gmw = io.github.excusemi.pulsesquared.data.repository.Watches.of(address)?.takeIf { it.isGmwB5000 }
                if (gmw != null) runCatching { GmwProbeLog.run(context, address, who, gmw) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; AppLog.log(LogSource.App, "GMW probe: $who failed: ${it.message}") }
                // Its battery with its read-at, for its card, chip and pages, as an always-connected watch's card read
                // keeps it (the card loads it again when the read ends).
                var kept: Int? = null
                io.github.excusemi.pulsesquared.ui.devices.CardRead.run(address,
                    battery = { repository.getBatteryLevel() },
                    storeBattery = { level -> io.github.excusemi.pulsesquared.ui.actions.ActionRunner.keepBattery(context, address, level, name); kept = level },
                    health = {})
                val source = gmw?.lastGmwBattery?.let { "; ${it.line()}" }.orEmpty()
                kept?.let { "$it %, kept for its card$source" } ?: "not read (no answer within ${io.github.excusemi.pulsesquared.ui.devices.CardRead.BATTERY_TIMEOUT_MS / 1000} s, or it failed)"
            } ?: "no link"

            override suspend fun health(): String = repository.onWatch(address) {
                // What its pages show while it is away (alarms, cities, reminders, timer), read on its own link.
                io.github.excusemi.pulsesquared.watchkept.ClassicRead.run(context, repository, address, name)
                if (!io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(org.avmedia.gshockapi.driver.Keys.LIFELOG)) return@onWatch "none (the watch keeps no health data)"
                // Its profile (0x4F) when due, on its own link, before the LifeLog read: the read's store never waits for it
                // ([io.github.excusemi.pulsesquared.history.RestHrSources]).
                io.github.excusemi.pulsesquared.history.RestHrSources.readOnLinkIfDue(context, key)
                readLifeLog()
            } ?: "no link"

            override fun quietNight(): Boolean = io.github.excusemi.pulsesquared.utils.NightGuard.holdsNow(key) != null

            override suspend fun lifeLog(): String = repository.onWatch(address) {
                if (!io.github.excusemi.pulsesquared.watchvalues.WatchCaps.has(org.avmedia.gshockapi.driver.Keys.LIFELOG)) return@onWatch "none (the watch keeps no health data)"
                readLifeLog()
            } ?: "no link"

            private suspend fun readLifeLog(): String {
                val data = repository.getStepCount()
                withContext(Dispatchers.IO) {
                    HistoryStore.record(context, data, key)
                }
                AppStores.watchStore(context).put(key, KEY_LAST_SYNC, System.currentTimeMillis().toString())
                return "${data.currentDaySteps ?: "no"} steps today, stored under its own key"
            }

            override suspend fun settings(): String = repository.onWatch(address) {
                val queue = EntryPointAccessors.fromApplication(context.applicationContext, SmartAlarmRunner.WatchEntry::class.java).catalog().queue
                io.github.excusemi.pulsesquared.watchreset.WatchResetRunner.resume(address) { connected() }
                val before = queue.of(key).size
                if (before == 0) return@onWatch "nothing waiting"
                queue.sendTo(key) { connected() }
                "${before - queue.of(key).size} of $before waiting changes written"
            } ?: "no link"

            override fun letGo(reason: String) = sessionManager.letGo(address, reason)

            override fun connected(): Boolean = session.isActive && session.state.value.link == LinkState.UP
        }, log = { AppLog.log(LogSource.App, it) }, now = now, kind = kind)
    }

    companion object {
        /** When a sync watch's last visit read it (ms), in its watch store: the Devices card's "last sync". */
        const val KEY_LAST_SYNC = "sync_last_visit_ms"
        private const val READY_WAIT_MS = 60_000L

        /** A visit's button actions (or its phone finder) start at most this long after they were asked. */
        private const val BUTTON_LIMIT_MS = 60_000L

        /** The phone finder's ring (30 s) with room to spare. */
        private const val RING_LIMIT_MS = 45_000L
    }
}
