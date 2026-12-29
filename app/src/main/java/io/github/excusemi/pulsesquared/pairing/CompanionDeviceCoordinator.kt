package io.github.excusemi.pulsesquared.pairing

import io.github.excusemi.pulsesquared.session.BackgroundConnection
import io.github.excusemi.pulsesquared.session.CompanionPresence
import io.github.excusemi.pulsesquared.session.LinkHolders
import io.github.excusemi.pulsesquared.session.LinkKeeper
import io.github.excusemi.pulsesquared.session.LinkRedial
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import kotlinx.coroutines.isActive
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.RestoredWatches
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents
import io.github.excusemi.pulsesquared.session.WatchPaired
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

private const val BACKGROUND_INTERVAL_MS = 5 * 60_000L
private const val BACKGROUND_WINDOW_MS = 60_000L
/** An alarm this long into a redial try counts as a guard strike: sooner it is the wait's own alarm racing its timeout. */
private const val TRY_STRIKE_AFTER_MS = 20_000L

@Singleton
class CompanionDeviceCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: GShockRepository
) {
    /** Where the coordinator's work runs; a test gives its own (virtual time). */
    @androidx.annotation.VisibleForTesting
    internal var coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + io.github.excusemi.pulsesquared.log.WorkTime("connections"))

    /** The wall clock of the redial and the connect windows; a test gives its own. */
    @Volatile internal var clock: () -> Long = System::currentTimeMillis
    @Volatile private var activeScanAddresses: Set<String>? = null

    /** Addresses with an attempt loop running: a second request for the same watch joins the first. */
    private val connecting = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Addresses whose running attempt was joined by a later trigger: logged once per attempt. */
    private val joinedLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Addresses whose current link the app has initialised (its attempt's [GShockRepository.waitForConnection] returned
     * on it). Being initialised is an attempt running ([connecting]). Cleared when the link drops or a new one starts:
     * a link the library brought back by itself is initialised once, by one attempt.
     */
    private val initialised = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Per address, the link's generation: bumped by a drop and by a second ConnectionStarted without a drop between (a
     * new link). An attempt marks its link [initialised] only when the generation is the one it started on, so a link
     * that came up while another was being initialised is never marked without its own initialisation.
     */
    private val linkGen = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Addresses whose current generation has seen its ConnectionStarted. */
    private val started = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun gen(address: String): Long = linkGen[address] ?: 0L

    /**
     * Per address, bumped when the watch is removed, disassociated or its bond fails ([forget]): an attempt window that
     * started before ends at its next try, so no retry connects a watch that is gone (emu479b: 20 s later it had a session).
     */
    private val stops = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun stopGen(address: String): Long = stops[address] ?: 0L

    /**
     * [address] is removed, disassociated or its bond failed: its waiting redial and its alarm go, and a running attempt
     * window ends at its next try (an attempt in flight is refused by the session layer, [WatchPaired]).
     */
    fun forget(address: String, why: String) {
        val a = address.uppercase()
        stops.merge(a, 1L, Long::plus)
        val redial = redials.remove(a)
        redial?.cancel()
        pokes.remove(a)
        RedialAlarm.cancel(context, a)
        clearAway(a)
        val running = a in connecting
        AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a)} $why: its retries stop" +
            when {
                redial != null && running -> " (a redial and an attempt were running)"
                redial != null -> " (a redial was waiting)"
                running -> " (an attempt was running)"
                else -> ""
            })
    }

    internal fun isInitialised(address: String) = address in initialised

    /** Every interval, opens a short background window for each always-connected watch. */
    private fun startBackgroundArming() {
        coordinatorScope.launch {
            while (isActive) {
                delay(BACKGROUND_INTERVAL_MS)
                activeScanAddresses.orEmpty().forEach { address ->
                    val name = LocalDataStorage.getDeviceName(context, address)?.takeIf { it.isNotBlank() }
                        ?: return@forEach
                    if (io.github.excusemi.pulsesquared.session.WatchModelOverride.isAlwaysConnected(name) && !KeepConnected.keeps(name, address)) {
                        BackgroundReadPermission.arm(address, BACKGROUND_WINDOW_MS)
                    }
                }
            }
        }
    }

    init {
        startBackgroundArming()
        ProgressEvents.subscribe(
            arrayOf(
                EventAction("DeviceAppeared") {
                    val address = ProgressEvents.getPayload("DeviceAppeared") as? String
                    if (address.isNullOrBlank()) {
                        Timber.e("DeviceAppeared triggered without a valid address")
                    } else {
                        onDeviceAppeared(address.uppercase())
                    }
                },
                EventAction("Disconnect") {
                    (ProgressEvents.getPayload("Disconnect") as? android.bluetooth.BluetoothDevice)?.address?.let { onLinkDropped(it.uppercase()) }
                },
                EventAction("ConnectionStarted") {
                    // A new link: its setup starts over, it is not initialised yet.
                    ProgressEvents.getAddress("ConnectionStarted")?.let { onConnectionStarted(it.uppercase()) }
                },
                EventAction("ConnectionSetupComplete") {
                    // Back: the redial ends (an attempt running now finishes first, it is not cancellable).
                    (ProgressEvents.getPayload("ConnectionSetupComplete") as? android.bluetooth.BluetoothDevice)?.address
                        ?.let { redials.remove(it.uppercase())?.cancel(); RedialAlarm.cancel(context, it.uppercase()); onLinkReady(it.uppercase()) }
                },
                EventAction("DeviceDisappeared") {
                    val address = ProgressEvents.getPayload("DeviceDisappeared") as? String
                    if (address.isNullOrBlank()) {
                        Timber.e("DeviceDisappeared triggered without a valid address")
                    } else {
                        Timber.i("Device disappeared: $address")
                    }
                }
            )
        )
    }

    /** Companion presence reported [address] (upper case): its connect at once when admitted, the redial told. */
    internal fun onDeviceAppeared(normalizedAddress: String) {
        Timber.i("Device appeared: $normalizedAddress")
        // No screen may have run in this process (reboot, killed app): the stored setting decides.
        KeepConnected.ensureLoaded(context)
        val name = LocalDataStorage.getDeviceName(context, normalizedAddress).orEmpty()
        val background = backgroundRead(BackgroundReadPermission.consume(normalizedAddress), name, normalizedAddress)
        // Not a supported model: its presence does nothing, not even a visit.
        if (!io.github.excusemi.pulsesquared.watch.WatchSupport.allows(name)) {
            Timber.i("Ignoring DeviceAppeared for $normalizedAddress ($name): not a supported watch")
            return
        }
        // Its model not known (no stored name, nothing kept): never a visit; its role is decided when
        // its link says its model (the visit runner, at its session's start).
        if (!io.github.excusemi.pulsesquared.session.WatchRoles.known(normalizedAddress, name)) {
            AppLog.log(LogSource.App, "Watch ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress, name)} appeared: its model is not known yet; not a sync visit, its role is decided when its link says its model")
        }
        onPresenceAppeared(normalizedAddress)
        when (onAppeared(normalizedAddress, name, background, clock()) { repository.isConnectedTo(it) }) {
            // Its presence flickering right after its visit (or while it runs): once per window in the log.
            Appeared.VISITED_RECENTLY ->
                io.github.excusemi.pulsesquared.sync.SyncVisits.ignoredLine(normalizedAddress, clock())
                    ?.let { AppLog.log(LogSource.App, "Sync visit: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress, name)} $it") }
            Appeared.CONNECTED_ALREADY -> Unit
            Appeared.VISIT -> {
                AppLog.log(LogSource.App, "Sync visit: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress, name)} appeared, connecting beside the others")
                coordinatorScope.launch { connectWithRetries(normalizedAddress, background = true) }
            }
            // The watch list is open for a pairing or another watch: this one waits.
            Appeared.LIST_HOLDS -> Timber.i("Watch list open: $normalizedAddress does not connect now")
            // Without Keep connected (as upstream), or while another watch is chosen: a tap on its card first.
            Appeared.NOT_ADMITTED ->
                Timber.i("Ignoring DeviceAppeared for $normalizedAddress ($name): Keep connected is off or another watch is chosen; a tap on its card connects it")
            Appeared.CONNECT -> coordinatorScope.launch { connectWithRetries(normalizedAddress, background) }
        }
    }

    /** A link of [address] starts: not initialised; a second start without a drop between is a new link. */
    internal fun onConnectionStarted(address: String) {
        initialised.remove(address)
        if (!started.add(address)) linkGen.merge(address, 1L, Long::plus)
    }

    /**
     * The link of [address] is ready. With no attempt running (the library brought it back by itself after a drop), the
     * link still up and not initialised, the app initialises it (kind, setup, time, LifeLog): one
     * [GShockRepository.waitForConnection] on that link, never a dial and never a release ([initialiseLink]).
     */
    internal fun onLinkReady(address: String) {
        if (address in connecting || address in initialised) return
        if (!repository.isConnectedTo(address)) {
            Timber.i("Link of $address is not up: nothing to initialise")
            return
        }
        AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} came back by itself with no attempt running: the app initialises its link")
        coordinatorScope.launch { initialiseLink(address) }
    }

    /**
     * Initialises the link of [address] the library brought up: one [GShockRepository.waitForConnection] while it is
     * still up. In the background as a redial is (a kept watch as well as a visiting one); a failure ends nothing (the
     * library's own reconnect goes on).
     */
    private suspend fun initialiseLink(address: String) {
        if (!io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(context, address)) return
        if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.holds()) return
        if (WatchPaired.refusal(address) != null) return
        if (!connecting.add(address)) return
        val startGen = gen(address)
        try {
            if (!repository.isConnectedTo(address) || address in initialised) return
            BackgroundConnection.during(true, address) {
                try {
                    initialiseOnce(address)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Timber.w("Initialising the link of $address failed: ${error.message}")
                }
            }
        } finally {
            joinedLogged.remove(address)
            connecting.remove(address)
        }
        afterAttempt(address, startGen)
    }

    /** One [GShockRepository.waitForConnection]; marks the link initialised when it is up and still the same link. */
    private suspend fun initialiseOnce(address: String) {
        val startGen = gen(address)
        repository.waitForConnection(address)
        // Before the attempt ends ([connecting]): a later trigger on this link skips.
        if (repository.isConnectedTo(address) && gen(address) == startGen) initialised.add(address)
    }

    /**
     * An attempt on [address] ended. A new link came up while it ran (its ready event found the attempt running): that
     * link is initialised now.
     */
    private fun afterAttempt(address: String, startGen: Long) {
        if (gen(address) != startGen) onLinkReady(address)
    }

    /** Connects [address] now (a watch chosen from the watch list), retrying while it advertises. */
    fun connectNow(address: String) {
        val a = address.uppercase()
        coordinatorScope.launch {
            // It joined an attempt that runs: too late in it, the redial's next try has the full window.
            if (!connectWithRetries(a, background = false)) plans[a]?.ask()
        }
    }

    /** The app's own reconnects of kept watches whose link dropped ([LinkRedial]), by address. */
    private val redials = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** The schedule of each running redial ([LinkRedial.Plan]): a presence event starts its back-off over. */
    private val plans = java.util.concurrent.ConcurrentHashMap<String, LinkRedial.Plan>()

    /**
     * Companion presence reported [address]: a waiting redial counts the watch as seen (its back-off starts over).
     * The event's own connect is the try at once, whatever the redial's gap.
     */
    internal fun onPresenceAppeared(address: String, now: Long = clock()) {
        val a = address.uppercase()
        val plan = plans[a] ?: return
        // Its redial already ended (connected, removed): a plan left over arms nothing.
        if (redials[a]?.isActive != true) return
        if (!plan.presenceAppeared(now)) return
        // The wait running now ends sooner: its alarm too, and the waiting redial reads its new end.
        RedialAlarm.set(context, a, plan.dueAt)
        cuts[a]?.trySend(Unit)
        AppLog.log(LogSource.App, "Reconnect: companion presence reported ${io.github.excusemi.pulsesquared.session.WatchLabel.of(a)}: " +
            "the next try is at most ${LinkRedial.RECENT_CAP_MS / 60_000} min away, besides the connect it starts now")
    }

    /** Wakes a waiting redial to read its plan's new end ([LinkRedial.Plan.dueAt]) after a presence event. */
    private val cuts = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.channels.Channel<Unit>>()

    /** Wakes a waiting redial at once: its phone alarm went off, or the person asked to reconnect. */
    private val pokes = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.channels.Channel<Unit>>()

    /**
     * The link of [address] dropped. A kept watch normally comes back by itself (a presence event, then the link);
     * when it is still down a minute later the app connects it, and keeps trying while it stays down ([LinkRedial]).
     * A redial that runs already goes on: a failed try ends in a drop of its own, and before, that drop started the
     * redial again at its first gap, so it never backed off (a try every 80 s for two hours on 28 Nov).
     */
    internal fun onLinkDropped(address: String) {
        initialised.remove(address)
        started.remove(address)
        linkGen.merge(address, 1L, Long::plus)
        // A watch that connects when it asks is never redialed: the end of its visit is its drop, and it comes back by
        // itself: only a new appearance after the flicker guard is a visit ([io.github.excusemi.pulsesquared.sync.SyncVisits.due]).
        if (io.github.excusemi.pulsesquared.session.WatchRoles.isSync(address)) {
            Timber.i("Link of sync watch $address dropped: no redial, it connects when it asks")
            return
        }
        synchronized(redialStart) {
            val running = redials[address]?.isActive == true
            if (!LinkRedial.startsOnDrop(KeepConnected.holds(address), LinkKeeper.intendedRecently(address), running)) return
            startRedial(address, clock(), firstTry = 0, now = false)
        }
    }

    /**
     * The redial's alarm went off ([RedialAlarm]): the waiting redial tries now. A process started anew has none: it
     * takes the redial up where a long outage is (its later gaps), with a try now.
     */
    fun onRedialAlarm(address: String, afterUpdate: Boolean = false, guard: Boolean = false) {
        KeepConnected.ensureLoaded(context)
        synchronized(redialStart) { redialOnAlarm(address.uppercase(), afterUpdate, guard) }
    }

    /**
     * Held from the look at [redials] to the redial's start, never over a wait or a dial: the process start, its alarm
     * and Bluetooth coming on may ask at the same moment, and one redial is started.
     */
    private val redialStart = Any()

    private fun redialOnAlarm(a: String, afterUpdate: Boolean, guard: Boolean) {
        if (redials[a]?.isActive == true) {
            // Only a try of the running loop: an older loop's try still ending is no try of this one.
            val running = tries[a]?.takeIf { it.job === redials[a] }
            when {
                // A guard, or the try ran long enough to have been frozen; else the wait's alarm raced its own end.
                running != null -> if (guard || clock() - running.startedAt > TRY_STRIKE_AFTER_MS) onGuardDuringTry(a, running)
                // A guard that went off as its try ended: the wait's own alarm replaced it, its wake was enough.
                guard -> Unit
                else -> pokes[a]?.trySend(Unit)
            }
            return
        }
        if (!mayConnect()) {
            RedialAlarm.cancel(context, a)
            letSleep(a)
            return
        }
        val now = clock()
        val known = downFrom(a, now)
        val since = known ?: now
        // A let-go keeps Keep connected on (it only marks the time): a watch let go around or after its drop is not redialed.
        val letGo = !afterUpdate && LinkKeeper.intendedAt(a).let { it != 0L && it >= since - io.github.excusemi.pulsesquared.session.LinkDropCause.INTENDED_MS }
        if (!KeepConnected.holds(a) || repository.isConnectedTo(a) || letGo) {
            RedialAlarm.cancel(context, a)
            clearAway(a)
            letSleep(a)
            return
        }
        if (known == null) markAway(a, now)
        AppLog.log(LogSource.App, redialLine(afterUpdate, LinkRedial.downText(clock() - since)))
        startRedial(a, LinkRedial.Plan(since, LinkRedial.GAPS_MIN.size).also { it.ask() }, now = true)
    }

    /**
     * The redial of [address] waits (its alarm is set) or ended: its wake lock goes, unless the watch is connected or an
     * attempt runs (its setup and first read, another trigger's try): then the lock runs out by its own time.
     */
    private fun letSleep(address: String) {
        if (address !in connecting && !repository.isConnectedTo(address)) RedialAlarm.release(address)
    }

    /** A try of the redial, running since [startedAt]; [guarded]: its guard alarm went off once already. */
    private class TryInFlight(val startedAt: Long, val job: kotlinx.coroutines.Job?) { @Volatile var guarded = false }

    /** The redial try running now, by address: its guard alarm ([RedialAlarm.EXTRA_GUARD]) finds it here. */
    private val tries = java.util.concurrent.ConcurrentHashMap<String, TryInFlight>()

    /**
     * The alarm of [address] went off while its try [running] had not ended: Android froze the cached app mid-try (its
     * delays stop, emu481) and the alarm woke it. The try goes on, never a second one beside it. The first time the
     * guard is set again (a new freeze); the second time the try is stuck: the redial starts its loop again on its plan
     * (the next wait and its alarm), the stuck try ends by itself and a later try joins it while it runs ([claimAttempt]).
     */
    private fun onGuardDuringTry(address: String, running: TryInFlight) {
        val label = LocalDataStorage.getDeviceName(context, address)?.takeIf { it.isNotBlank() } ?: io.github.excusemi.pulsesquared.session.WatchLabel.of(address)
        val ranS = (clock() - running.startedAt) / 1000
        if (!running.guarded) {
            running.guarded = true
            RedialAlarm.set(context, address, clock() + RedialAlarm.TRY_GUARD_MS, guard = true)
            // The try ended meanwhile: the guard must not replace the wait's alarm, nor stay after the redial.
            if (tries[address] !== running) {
                val active = redials[address]?.isActive == true
                val due = if (active) plans[address]?.dueAt ?: 0L else 0L
                when {
                    !active -> RedialAlarm.cancel(context, address)
                    // A wait runs: its alarm back. None yet: the loop sets it as its wait starts.
                    due != 0L -> RedialAlarm.set(context, address, due)
                }
                return
            }
            AppLog.log(LogSource.App, "Reconnect: $label: its alarm woke the app during its try (started ${ranS} s ago, the app was likely frozen): the try goes on")
            return
        }
        val plan = plans[address] ?: return
        // It ended meanwhile: its loop goes on by itself.
        if (tries[address] !== running) return
        // Not a try of the new loop: its alarms poke it again.
        tries.remove(address, running)
        AppLog.log(LogSource.App, "Reconnect: $label: its try started ${ranS} s ago has not ended: the redial goes on from its next wait")
        startRedial(address, plan, now = false)
    }

    /** The person asked to reconnect (the evening check's action): a waiting redial tries now, else one starts now. */
    fun reconnectNow(address: String) {
        val a = address.uppercase()
        if (repository.isConnectedTo(a)) return
        AppLog.log(LogSource.App, "Reconnect: asked from the notification")
        synchronized(redialStart) {
            if (redials[a]?.isActive == true) pokeAsked(a)
            else startRedial(a, LinkRedial.Plan(io.github.excusemi.pulsesquared.session.LinkOutages.downSince(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(a)) ?: clock(), firstTry = 2)
                .also { it.ask() }, now = true)
        }
    }

    /**
     * The app ended the link of [address] itself ([io.github.excusemi.pulsesquared.session.BusyRelink]): a kept watch
     * is connected again now, a waiting redial tries now. Nothing while it is connected (the drop starts the redial).
     */
    fun relinkNow(address: String, why: String = "the app's own relink after it ended the busy link") {
        val a = address.uppercase()
        if (!KeepConnected.holds(a) || repository.isConnectedTo(a)) return
        AppLog.log(LogSource.App, "Reconnect: ${LocalDataStorage.getDeviceName(context, a)?.takeIf { it.isNotBlank() } ?: a}: $why, it connects it now")
        synchronized(redialStart) {
            if (redials[a]?.isActive == true) pokeAsked(a)
            else startRedial(a, clock(), firstTry = 0, now = true)
        }
    }

    /** The running redial of [address] tries now, for the full window ([LinkRedial.Plan.ask], also a try running now). */
    private fun pokeAsked(address: String) {
        plans[address]?.ask()
        pokes[address]?.trySend(Unit)
    }

    private fun startRedial(address: String, droppedAt: Long, firstTry: Int, now: Boolean) =
        startRedial(address, LinkRedial.Plan(droppedAt, firstTry), now)

    /** Runs the redial of [address] on [plan]; [now]: the first try at once, else after [firstWait] or the plan's first wait. */
    internal fun startRedial(address: String, plan: LinkRedial.Plan, now: Boolean, firstWait: Long? = null) {
        if (!mayConnect()) {
            Timber.i("Reconnect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} waits for the Bluetooth permission")
            RedialAlarm.cancel(context, address)
            return
        }
        val droppedAt = plan.droppedAt
        val letGoBefore = LinkKeeper.intendedAt(address)
        val poke = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val cut = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val job = coordinatorScope.launch {
            var waitNow = !now
            var first = true
            // The wait planned right after a failed try (its log line names it), used by the next wait.
            var planned: Long? = firstWait
            // A watch that was in a measurement or exercise screen refuses connections until it ends: the tries keep
            // the gate's gaps (2, 5, then 10 min), never faster.
            fun planWait(): Long = plan.nextWait(clock(), LinkKeeper.presentNow(address), powerSaving(),
                io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.reconnectGapMs(io.github.excusemi.pulsesquared.watch.WatchIds.of(address)))
            try {
                while (isActive) {
                    if (waitNow) {
                        val wait = planned ?: planWait()
                        planned = null
                        // The app's wait does not run while the phone sleeps: the alarm wakes it for the try.
                        plan.dueAt = clock() + wait
                        RedialAlarm.set(context, address, plan.dueAt)
                        letSleep(address)
                        // A presence event may bring the end closer ([onPresenceAppeared]); a poke ends it at once.
                        LinkRedial.waitUntil(poke, cut, { plan.dueAt }, clock, first)
                        plan.dueAt = 0L
                    }
                    waitNow = true
                    first = false
                    val tryIndex = plan.tried()
                    val name = LocalDataStorage.getDeviceName(context, address)?.takeIf { it.isNotBlank() }
                    val step = LinkRedial.step(
                        kept = KeepConnected.holds(address),
                        connected = repository.isConnectedTo(address),
                        letGo = LinkKeeper.intendedAt(address) != letGoBefore,
                        bluetoothOn = bluetoothOn(),
                        admitted = io.github.excusemi.pulsesquared.session.WatchList.admits(address) &&
                            KeepConnected.admits(name.orEmpty(), address, background = false, waitingFor = OpenOnConnect.waiting.value),
                    )
                    if (step == LinkRedial.Step.STOP) {
                        clearAway(address)
                        break
                    }
                    if (WatchPaired.of(address) == WatchPaired.State.NOT_ASSOCIATED) {
                        AppLog.log(LogSource.App, "Reconnect: ${name ?: io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} is not associated with the app: the redial ends")
                        break
                    }
                    if (step == LinkRedial.Step.WAIT) {
                        AppLog.log(LogSource.App, "Reconnect: ${name ?: address} waits (${if (bluetoothOn() == false) "Bluetooth is off" else "the watch list holds connections back"})")
                        plan.notDialled()
                        continue
                    }
                    // The app's update installs: no try (the connect would return at once), one line per hold.
                    if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.holds()) {
                        if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.firstNotice(address)) {
                            AppLog.log(LogSource.App, io.github.excusemi.pulsesquared.session.LinksBeforeInstall.heldLine(name ?: address))
                        }
                        plan.notDialled()
                        continue
                    }
                    val present = LinkKeeper.presentNow(address)
                    val down = LinkRedial.downText(clock() - droppedAt)
                    RedialAlarm.hold(context, address)
                    // The try waits in coroutine delays, which stop while Android freezes the cached app (a wake lock does
                    // not prevent that, emu481): a guard alarm under the try wakes it. The next wait's alarm replaces it.
                    val inFlight = TryInFlight(clock(), coroutineContext[kotlinx.coroutines.Job])
                    tries[address] = inFlight
                    RedialAlarm.set(context, address, inFlight.startedAt + RedialAlarm.TRY_GUARD_MS, guard = true)
                    if (LinkRedial.rearmsPresence(tryIndex, present)) {
                        // Its event is our own echo, no sighting: the back-off goes on ([LinkRedial.Plan.rearmed]).
                        plan.rearmed(clock())
                        rearmPresence(address, name, present)
                    }
                    AppLog.log(LogSource.App, "Reconnect: ${name ?: address} not back $down after the link dropped: the app connects it " +
                        "(try ${tryIndex + 1}, presence ${when (present) { true -> "says present"; false -> "says away"; null -> "unknown" }})")
                    // Not cancelled half way: a connection that comes up finishes its setup.
                    val window = plan.Window(tryIndex, alone = !comesBackByItself(address))
                    val own = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            connectWithRetries(address, background = true, onAttempt = window::attempt) { joined ->
                                if (joined) LinkRedial.WINDOW_MS else window.ms()
                            }
                        }
                    } finally {
                        tries.remove(address, inFlight)
                    }
                    if (repository.isConnectedTo(address)) break
                    // Replaced while its try ran (a stuck try, [onGuardDuringTry]): the new loop plans the next wait.
                    if (!isActive) break
                    if (!own) {
                        // Another trigger's attempt was running: nothing was tried or waited for here. The running attempt
                        // may still connect it (that ends the redial); if not, the next try comes after the same wait.
                        plan.joined()
                        val wait = planWait()
                        planned = wait
                        AppLog.log(LogSource.App, "Reconnect: ${name ?: address}: an attempt was already running, this try does not count; " +
                            "if that one does not connect it, next try in ${LinkRedial.downText(wait)} (about ${clockIn(wait)})")
                        continue
                    }
                    val key = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
                    val measuring = io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.measuring(key)
                    if (measuring) io.github.excusemi.pulsesquared.catalog.WatchBusyGate.shared.reconnectTried(key)
                    val wait = planWait()
                    planned = wait
                    AppLog.log(LogSource.App, "Reconnect: ${name ?: address} not connected in ${(clock() - inFlight.startedAt) / 1000} s, next try in ${LinkRedial.downText(wait)} (about ${clockIn(wait)})" +
                        (if (measuring) " (expected: ${org.avmedia.gshockapi.io.WatchQuiet.BUSY} when its link ended, it takes no connection then)" else "") +
                        (if (wait > LinkRedial.RECENT_CAP_MS && powerSaving()) " (battery saver on: longer gaps)" else ""))
                }
            } finally {
                pokes.remove(address, poke)
                cuts.remove(address, cut)
                if (redials[address] == null || redials[address] == coroutineContext[kotlinx.coroutines.Job]) {
                    RedialAlarm.cancel(context, address)
                    letSleep(address)
                }
            }
        }
        pokes[address] = poke
        cuts[address] = cut
        plans[address] = plan
        redials.put(address, job)?.cancel()
        // A loop replaced on the same plan ([onGuardDuringTry]) leaves the plan to its successor; a loop whose entry
        // was already taken (connected, forget) takes its plan along.
        job.invokeOnCompletion { redials.remove(address, job); if (redials[address] == null) plans.remove(address, plan) }
    }

    /** The time of day [waitMs] from now, in whole minutes, for the log. */
    private fun clockIn(waitMs: Long) = java.time.LocalTime.now().plusSeconds(waitMs / 1000).withNano(0).withSecond(0)

    /**
     * Stops and starts the companion presence observation of [address]: a presence that says present while the link
     * stays down sends no new event, asked again it reports the watch anew (and its event connects it).
     */
    @SuppressLint("NewApi", "MissingPermission")
    private fun rearmPresence(address: String, name: String?, present: Boolean?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            repository.stopObservingDevicePresence(context, address)
            repository.startObservingDevicePresence(context, address)
        }.onSuccess {
            AppLog.log(LogSource.App, "Reconnect: companion presence of ${name ?: address} asked again (it ${if (present == true) "said present" else "gave no event"} while the link stayed down)")
        }.onFailure { AppLog.log(LogSource.App, "Reconnect: asking companion presence again failed: ${it.message}") }
    }

    /** The phone saves battery: the redial's gaps may grow past [LinkRedial.RECENT_CAP_MS]. */
    private fun powerSaving(): Boolean = runCatching {
        context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
    }.getOrDefault(false)

    /**
     * Whether the return of [address] is reported without a dial, as it is now: by companion presence, or by the app's
     * registered scan, which finds nothing with Location off or without its permission. Only reads; not known counts as no.
     */
    private fun comesBackByItself(address: String): Boolean = runCatching {
        LinkHolders.presenceOf(address) == CompanionPresence.Available ||
            (address in activeScanAddresses.orEmpty() && isLocationEnabled() && mayScanInBackground())
    }.getOrDefault(false)

    /** Android 12 and later: without it (the person took "Nearby devices" away) nothing is dialled, and no alarm is set for it. */
    private fun mayConnect(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** The permission a scan without a screen needs (Android 10 and 11 give it nothing without the background location). */
    private fun mayScanInBackground(): Boolean {
        fun has(p: String) = context.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> has(android.Manifest.permission.BLUETOOTH_SCAN)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                has(android.Manifest.permission.ACCESS_FINE_LOCATION) && has(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else -> has(android.Manifest.permission.ACCESS_FINE_LOCATION) || has(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    private fun bluetoothOn(): Boolean? = runCatching {
        context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.state
            ?.let { it == android.bluetooth.BluetoothAdapter.STATE_ON }
    }.getOrNull()

    /**
     * Connects [normalizedAddress], retrying for [windowMs] (read again before each attempt; its argument: whether another
     * trigger, a presence event or a tap, joined this window since it started); [onAttempt]: an attempt starts. False when no window of this call's own ran because an
     * attempt was already running ([claimAttempt]); true otherwise.
     */
    private suspend fun connectWithRetries(normalizedAddress: String, background: Boolean, onAttempt: () -> Unit = {}, windowMs: (joined: Boolean) -> Long = { CONNECTION_WINDOW_MS }): Boolean {
        // Only the DW-H5600 and GBX-H5600: another model is never connected, whatever asked for it.
        if (!io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(context, normalizedAddress)) {
            AppLog.log(LogSource.App, "Watch ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress, LocalDataStorage.getDeviceName(context, normalizedAddress))} is not supported: not connected")
            return true
        }
        if (!mayConnect()) {
            Timber.i("Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress)} waits for the Bluetooth permission")
            return true
        }
        // The app's update installs (its links were ended for it): no new link until the process ends or the hold runs out.
        if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.holds()) {
            if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.firstNotice(normalizedAddress)) {
                AppLog.log(LogSource.App, io.github.excusemi.pulsesquared.session.LinksBeforeInstall.heldLine(
                    io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress, LocalDataStorage.getDeviceName(context, normalizedAddress)) ?: "the watch"))
            }
            return true
        }
        val stop = stopGen(normalizedAddress)
        if (!claimAttempt(normalizedAddress, stop)) return false
        val startGen = gen(normalizedAddress)
        try {
            attemptConnection(normalizedAddress, background, onAttempt, windowMs, stop)
        } finally {
            joinedLogged.remove(normalizedAddress)
            connecting.remove(normalizedAddress)
            // After the claim is let go, and only its own: a waiting request never sees "no window" while this one runs.
            windowStops.remove(normalizedAddress, stop)
        }
        afterAttempt(normalizedAddress, startGen)
        return true
    }

    /** The stop count ([stops]) each running attempt window started with, by address. */
    private val windowStops = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Claims the attempt of [address] for a request made at stop count [stop]. One attempt at a time: a later trigger
     * joins a running window (false). A window started before the watch was removed ([forget]) is never joined: it
     * ends at its next try, and this request waits for that, then runs a fresh window of its own (a watch removed and
     * added again at once).
     */
    private suspend fun claimAttempt(address: String, stop: Long): Boolean {
        val waitUntil = clock() + STOPPED_WINDOW_WAIT_MS
        var told = false
        while (true) {
            if (connecting.add(address)) {
                windowStops[address] = stop
                return true
            }
            val running = windowStops[address]
            if (running == null || running == stop) {
                // One attempt at a time: a second trigger (presence, redial, a tap) never closes the running one.
                if (joinedLogged.add(address)) {
                    AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)} has an attempt running; later triggers join it")
                }
                return false
            }
            if (!told) {
                told = true
                AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)}: the attempt running started before its removal; a new one starts when it ends")
            }
            if (clock() > waitUntil) {
                AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(address)}: the attempt from before its removal did not end in ${STOPPED_WINDOW_WAIT_MS / 1000} s; this request is dropped")
                return false
            }
            delay(CONNECTION_RETRY_DELAY_MS)
        }
    }

    private suspend fun attemptConnection(normalizedAddress: String, background: Boolean, onAttempt: () -> Unit, windowMs: (Boolean) -> Long, stop: Long) {
        // Our own gate is gone: an always-connected watch is always admitted. A background window only marks the read.
        Timber.i("Stopping foreground BLE discovery before connecting to $normalizedAddress")
        repository.stopScan()
        // Only this watch counts. Any other connected watch must not block this one. A link that is up but not
        // initialised (the library reconnected by itself) is initialised now.
        if (repository.isConnectedTo(normalizedAddress)) {
            if (normalizedAddress in initialised) {
                Timber.i("Device already connected. Skipping wait.")
                return
            }
            AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress)} is connected but not initialised: initialising it")
        }

        BackgroundConnection.during(background, normalizedAddress) { attemptInWindow(normalizedAddress, onAttempt, windowMs, stop) }
    }

    private suspend fun attemptInWindow(normalizedAddress: String, onAttempt: () -> Unit, windowMs: (Boolean) -> Long, stop: Long) {
        // Like the official app: while the watch is advertising, retry quickly. A refused
        // attempt fails within about 0.1 s, so a short interval is enough.
        val startedAt = clock()
        var attempt = 0
        while (clock() - startedAt < windowMs(normalizedAddress in joinedLogged) && !(repository.isConnectedTo(normalizedAddress) && normalizedAddress in initialised)) {
            if (io.github.excusemi.pulsesquared.session.LinksBeforeInstall.holds()) break
            if (!io.github.excusemi.pulsesquared.session.WatchList.admits(normalizedAddress)) {
                Timber.i("Watch list open: stopping the attempts for $normalizedAddress")
                break
            }
            // Removed, disassociated or its bond failed since the window started: no more tries.
            if (stopGen(normalizedAddress) != stop) {
                Timber.i("${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress)} was removed or its bond failed: its attempts stop")
                return
            }
            // Removed (or its bond refused and its association undone): no more tries. The bond is not waited for: a
            // first pairing connects at once, as before.
            if (WatchPaired.of(normalizedAddress) == WatchPaired.State.NOT_ASSOCIATED) {
                AppLog.log(LogSource.App, "Connect: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress)} is not associated with the app: its attempts stop")
                return
            }
            attempt++
            onAttempt()
            try {
                Timber.i("$normalizedAddress connection attempt $attempt")
                initialiseOnce(normalizedAddress)
                // No read and no release here: BackgroundHealthSync reads the LifeLog of every connection
                // and the keep-alive holds the watch (a second reader plus a release cuts the link).
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w("Attempt $attempt refused for ${io.github.excusemi.pulsesquared.session.WatchLabel.of(normalizedAddress)}: ${error.message}")
                // A failing release must not end the attempts of this window.
                // Several watches: only this watch's attempt is released, the others stay connected.
                runCatching {
                    repository.disconnect(normalizedAddress)
                }.onFailure { Timber.w("Release after attempt $attempt failed: ${it.message}") }
                delay(CONNECTION_RETRY_DELAY_MS)
            }
        }
        Timber.i("Advertising window closed without a connection for $normalizedAddress")
    }

    /**
     * Bluetooth was turned on again: turning it off dropped the registered scan, so it is registered again, and a kept
     * watch is connected now, not at the end of its redial's wait (up to hours).
     */
    fun onBluetoothOn() {
        activeScanAddresses = null
        coordinatorScope.launch {
            syncAssociations()
            LocalDataStorage.getDeviceAddresses(context).forEach { relinkNow(it, "Bluetooth is on again") }
        }
    }

    /**
     * The process started, whatever started it (a reboot, a kill, an alarm, the app opened). The registered scan is gone
     * after a reboot, companion presence is not known in a new process, and Android tells nothing new of a watch that
     * was near all along: both ways to notice a watch are set up here, and a kept watch that is not linked gets its
     * redial. Without a paired watch nothing runs. The screen's [init] still follows, once the permissions are there.
     */
    fun onProcessStart(): kotlinx.coroutines.Job? {
        if (LocalDataStorage.getDeviceAddresses(context).isEmpty()) return null
        return coordinatorScope.launch {
            try {
                syncAssociations(atStart = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Presence and scan not set up at the start")
            }
            // Again: a watch may have its name only since the sync.
            KeepConnected.load(context)
            KeepConnected.kept.value.forEach { redialAtStart(it) }
        }
    }

    /**
     * The redial of a kept watch that is not linked as the process starts: its drop came with the end of the process
     * before, or its redial ended there. Not with Bluetooth off ([onBluetoothOn] connects it), nor for a watch let go
     * or a redial running already, nor without the permission ([init] asks again once it is allowed). An outage known
     * from before, or from an earlier start, goes on at its later gaps, as at [onRedialAlarm].
     */
    private fun redialAtStart(address: String) {
        synchronized(redialStart) {
            if (!KeepConnected.holds(address) || repository.isConnectedTo(address) || redials[address]?.isActive == true) return
            if (!mayConnect() || bluetoothOn() == false || LinkKeeper.intendedAt(address) != 0L || WatchPaired.refusal(address) != null) return
            val now = clock()
            val known = downFrom(address, now)
            val since = known ?: now
            if (known == null) markAway(address, now)
            // Away for hours and its return is reported: the long gaps go on, a process started often adds no try each time.
            val soon = LinkRedial.capped(now - since, saver = false) || !comesBackByItself(address)
            AppLog.log(LogSource.App, startLine(io.github.excusemi.pulsesquared.session.WatchLabel.of(address, LocalDataStorage.getDeviceName(context, address)) ?: "the watch",
                known?.let { LinkRedial.downText(now - it) }))
            // The alarm of the process before makes the next try ([onRedialAlarm]): set again here, each start would put it off.
            if (!soon && RedialAlarm.isSet(context, address)) return
            startRedial(address, LinkRedial.Plan(since, if (known == null) 0 else LinkRedial.GAPS_MIN.size).also { it.ask() }, now = false,
                firstWait = if (soon) LinkRedial.GAPS_MIN.first() * 60_000L else null)
        }
    }

    /** Since when [address] is not linked: its drop, else the first process start that found it so; null when not known. */
    private fun downFrom(address: String, now: Long): Long? {
        val watch = io.github.excusemi.pulsesquared.watch.WatchIds.of(address)
        return io.github.excusemi.pulsesquared.session.LinkOutages.downSince(context, watch)?.coerceAtMost(now)
            ?: io.github.excusemi.pulsesquared.session.LinkOutages.awaySince(context, watch, now)
    }

    private fun markAway(address: String, now: Long) =
        io.github.excusemi.pulsesquared.session.LinkOutages.markAway(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(address), now)

    private fun clearAway(address: String) =
        io.github.excusemi.pulsesquared.session.LinkOutages.clearAway(context, io.github.excusemi.pulsesquared.watch.WatchIds.of(address))

    suspend fun init() {
        cleanupLocalStorage()
        syncAssociations()
        // The names are known now: a first start that found no always-connected watch before tries again.
        KeepConnected.load(context)
        // The permission or Bluetooth may be there only now: what the process start left out starts here.
        KeepConnected.kept.value.forEach { redialAtStart(it) }
    }

    private suspend fun cleanupLocalStorage() {
        val repositoryAssociations = repository.getAssociations(context)
        val localAddresses = LocalDataStorage.getDeviceAddresses(context)
        val kv = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context)
        val identity = io.github.excusemi.pulsesquared.watch.WatchIdentity(kv)
        // Android names an association's address in lower case, the watch list in upper case: the same watch.
        localAddresses.filter { a -> repositoryAssociations.none { io.github.excusemi.pulsesquared.watch.DeviceAddressList.same(it, a) } }.forEach { address ->
            // Brought by a restore and not paired here yet: it has no association by nature, and its pairing finds its
            // history by this entry. Paired here at another address already (a join cut short): the entry is old.
            if (RestoredWatches.isRestored(kv, address) && repositoryAssociations.none { identity.of(it) == identity.of(address) }) {
                Timber.i("Restored watch ${io.github.excusemi.pulsesquared.session.WatchLabel.unnamed(address)} waits to be paired: its entry stays")
                return@forEach
            }
            Timber.i("Cleaning up orphaned local association: $address")
            LocalDataStorage.removeDeviceAddress(context, address)
            RestoredWatches.clear(kv, address)
        }
    }

    private fun isLocationEnabled(): Boolean {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return LocationManagerCompat.isLocationEnabled(locationManager)
    }

    /** One sync at a time: the process start's and the screen's never register the scan twice. */
    private val syncing = kotlinx.coroutines.sync.Mutex()

    /**
     * [atStart]: at the process start, maybe without a screen: Location off is not told (the screen's [init] does), and
     * a scan that would find nothing now is not registered, so [init] registers it once it may.
     */
    suspend fun syncAssociations(atStart: Boolean = false) = syncing.withLock { syncNow(atStart) }

    @SuppressLint("NewApi")
    private suspend fun syncNow(atStart: Boolean) {
        val systemAssociations = repository.getAssociationsWithNames(context)
        val kv = io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context)
        systemAssociations.forEach { association ->
            // Android's "aa:bb:..." is the watch the list keeps as "AA:BB:...": one entry, one name key.
            val address = association.address.uppercase()
            LocalDataStorage.addDeviceAddress(context, address)
            // Linked here now: from here on it is a watch like any other.
            if (RestoredWatches.isRestored(kv, address)) RestoredWatches.clear(kv, address)
            association.name?.let { LocalDataStorage.setDeviceName(context, address, it) }
        }

        if (LocalDataStorage.get(context, "LastDeviceAddress", "").isNullOrEmpty()) {
            systemAssociations.firstOrNull()?.let {
                LocalDataStorage.put(context, "LastDeviceAddress", it.address.uppercase())
            }
        }

        // CDM is authoritative for newly paired devices; local storage updates may
        // still be in flight when this synchronization runs. A watch the app does not support is left out: its
        // association stays (its card and Remove need it), but its presence is not observed and it is not scanned for.
        // Nor is a restored one not paired here yet: its old address never comes.
        val activeAddresses = (
                LocalDataStorage.getDeviceAddresses(context).filterNot { RestoredWatches.isRestored(kv, it) } + systemAssociations.map { it.address }
                ).map { it.uppercase() }.toSet()
                .filter { io.github.excusemi.pulsesquared.watch.WatchSupport.allowsAddress(context, it) }.toSet()

        recordPresence(activeAddresses)

        // Companion presence (Android 12+) needs no location: it is observed whatever the Location setting; only the
        // fallback scans below need it.
        val cdm = context.getSystemService(android.companion.CompanionDeviceManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.myAssociations.forEach { associationInfo ->
                val address = associationInfo.deviceMacAddress?.toString()?.uppercase() ?: return@forEach
                manageDevicePresence(cdm, address, address in activeAddresses)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            val systemAddresses = cdm.associations.map { it.uppercase() }.toSet()
            systemAddresses.forEach { address ->
                val shouldObserve = address in activeAddresses
                try {
                    if (shouldObserve) {
                        repository.startObservingDevicePresence(context, address)
                        Timber.d("CDM presence started (legacy) for $address")
                    } else {
                        @Suppress("DEPRECATION")
                        cdm.stopObservingDevicePresence(address)
                        Timber.d("CDM presence stopped (legacy) for $address")
                    }
                } catch (error: Exception) {
                    if (shouldObserve) {
                        Timber.e(error, "Legacy presence failed for $address")
                        LinkHolders.record(address, CompanionPresence.Unavailable(CompanionPresence.Why.OBSERVING_FAILED))
                    }
                }
            }
        } else {
            Timber.i("CDM presence observation not available on API ${Build.VERSION.SDK_INT}, relying on the PendingIntent scan")
        }

        if (!isLocationEnabled()) {
            if (atStart) return
            Timber.w("Location Services disabled, notifying the user.")
            ProgressEvents.onNext("LocationServicesDisabled")
            return
        }
        if (atStart && (activeAddresses.isEmpty() || bluetoothOn() != true || !mayScanInBackground())) return
        startFallbackScan(activeAddresses.toList())
    }

    /** Which watches companion presence can hold ([LinkHolders]): associated ones from Android 12, none before. */
    @SuppressLint("NewApi")
    private fun recordPresence(activeAddresses: Set<String>) {
        val associated: Set<String> = runCatching {
            val cdm = context.getSystemService(android.companion.CompanionDeviceManager::class.java)
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    cdm.myAssociations.mapNotNull { it.deviceMacAddress?.toString()?.uppercase() }.toSet()
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> @Suppress("DEPRECATION") cdm.associations.map { it.uppercase() }.toSet()
                else -> emptySet()
            }
        }.getOrDefault(emptySet())
        activeAddresses.forEach { address ->
            LinkHolders.record(address, when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> CompanionPresence.Unavailable(CompanionPresence.Why.OLD_ANDROID)
                address in associated -> CompanionPresence.Available
                else -> CompanionPresence.Unavailable(CompanionPresence.Why.NOT_ASSOCIATED)
            })
        }
    }

    @SuppressLint("NewApi")
    private fun manageDevicePresence(
        cdm: android.companion.CompanionDeviceManager,
        address: String,
        shouldObserve: Boolean
    ) {
        try {
            if (shouldObserve) {
                repository.startObservingDevicePresence(context, address)
                Timber.d("CDM presence started for $address")
            } else {
                @Suppress("DEPRECATION")
                cdm.stopObservingDevicePresence(address)
                Timber.d("CDM presence stopped for $address")
            }
        } catch (error: Throwable) {
            if (shouldObserve) {
                Timber.e(error, "CDM presence management failed for $address")
                LinkHolders.record(address, CompanionPresence.Unavailable(CompanionPresence.Why.OBSERVING_FAILED))
            }
        }
    }

    @SuppressLint("NewApi")
    suspend fun checkPairedDevicesOrNotify() {
        val associations = repository.getAssociationsWithNames(context)
        if (associations.isEmpty() && LocalDataStorage.getDeviceAddresses(context).isEmpty()) {
            ProgressEvents.onNext("NoPairedDevices")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startFallbackScan(addresses: List<String>) {
        val normalizedAddresses = addresses.map { it.uppercase() }.toSet()
        if (activeScanAddresses == normalizedAddresses) {
            Timber.d("Fallback scan already running for these addresses. Skipping restart.")
            return
        }

        val intent = Intent(context, BleScanReceiver::class.java)
        val pendingIntent = android.app.PendingIntent.getBroadcast(
            context,
            0,
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )
        repository.startFallbackScan(context, addresses, pendingIntent)
        activeScanAddresses = normalizedAddresses.takeIf { addresses.isNotEmpty() }
    }

    /**
     * What a companion presence event ("DeviceAppeared") of a watch leads to ([onAppeared]). [VISITED_RECENTLY]: a
     * sync watch within the flicker guard after its visit, or while its visit runs.
     */
    enum class Appeared { VISIT, VISITED_RECENTLY, CONNECTED_ALREADY, LIST_HOLDS, NOT_ADMITTED, CONNECT }

    companion object {
        private const val CONNECTION_RETRY_DELAY_MS = 200L
        /** The longest a request waits for a window that ends because its watch was removed, before it gives up. */
        private const val STOPPED_WINDOW_WAIT_MS = 60_000L
        private const val CONNECTION_WINDOW_MS = 120_000L

        /**
         * The decision at a companion presence event of [address] ([name] its stored name): a sync watch (several
         * watches) visits beside the others when due and not connected; another watch connects when the watch list and
         * Keep connected admit it. [connected]: whether a watch has its link now. Pure apart from the app's state objects.
         * The role is the stored one of [address] ([io.github.excusemi.pulsesquared.session.WatchRoles]: its stored
         * name, else the model kept at its last connection, else the person's choice); a watch whose role is not known
         * is never a visit.
         */
        /**
         * Whether a presence event of [address] is a background read: inside an armed window ([armed]) and not a watch
         * Keep connected holds (its return is a normal one, never "a background read").
         */
        /** The line of a redial alarm that starts the tries in a new process; [down]: how long the link is down. */
        internal fun redialLine(afterUpdate: Boolean, down: String): String =
            if (afterUpdate) "Reconnect: after the update the watch is not back yet: the tries go on"
            else "Reconnect: the app started again while the watch was down since $down ago: the tries go on"

        /** The line of a redial that starts with the process; [down]: how long the link is down, null when not known. */
        internal fun startLine(label: String, down: String?): String =
            "Reconnect: the app started and $label is not linked" + down?.let { " (down since $it ago)" }.orEmpty() + ": the app looks for it"

        internal fun backgroundRead(armed: Boolean, name: String, address: String): Boolean = armed && !KeepConnected.keeps(name, address)

        internal fun onAppeared(address: String, name: String, background: Boolean, now: Long, connected: (String) -> Boolean): Appeared = when {
            io.github.excusemi.pulsesquared.session.WatchRoles.isSync(address) -> when {
                !io.github.excusemi.pulsesquared.sync.SyncVisits.due(address, now) -> Appeared.VISITED_RECENTLY
                connected(address) -> Appeared.CONNECTED_ALREADY
                else -> Appeared.VISIT
            }
            !io.github.excusemi.pulsesquared.session.WatchList.admits(address) -> Appeared.LIST_HOLDS
            !KeepConnected.admits(name, address, background, OpenOnConnect.waiting.value) -> Appeared.NOT_ADMITTED
            else -> Appeared.CONNECT
        }
    }
}

object CompanionDeviceEventGate {
    private const val DEDUP_WINDOW_MS = 5_000L
    private val lastEmittedTime = mutableMapOf<Pair<String, String>, Long>()
    private val cdmLastFiredTime = mutableMapOf<Pair<String, String>, Long>()

    /** The wall clock; a test gives its own. */
    @Volatile internal var clock: () -> Long = System::currentTimeMillis

    /**
     * [eventType] of [address] is let through: the other kinds of that watch start over, so a real return right after
     * a disappearance (appeared, disappeared, appeared within the window) is not taken for a duplicate.
     */
    private fun passed(address: String, eventType: String) {
        lastEmittedTime.keys.removeAll { it.first == address && it.second != eventType }
        cdmLastFiredTime.keys.removeAll { it.first == address && it.second != eventType }
    }

    @Synchronized
    internal fun resetForTest() { lastEmittedTime.clear(); cdmLastFiredTime.clear(); clock = System::currentTimeMillis }

    @Synchronized
    fun recordCdmEvent(address: String, eventType: String): Boolean {
        val key = address to eventType
        val now = clock()
        if (now - (lastEmittedTime[key] ?: 0L) < DEDUP_WINDOW_MS) {
            Timber.d("CompanionDeviceEventGate: suppressing duplicate CDM $eventType for $address")
            return false
        }
        passed(address, eventType)
        lastEmittedTime[key] = now
        cdmLastFiredTime[key] = now
        return true
    }

    @Synchronized
    fun recordBleEvent(address: String, eventType: String): Boolean {
        val key = address to eventType
        val now = clock()
        if (now - (cdmLastFiredTime[key] ?: 0L) < DEDUP_WINDOW_MS) {
            Timber.d("CompanionDeviceEventGate: suppressing BLE $eventType for $address (CDM already active)")
            return false
        }
        if (now - (lastEmittedTime[key] ?: 0L) < DEDUP_WINDOW_MS) {
            Timber.d("CompanionDeviceEventGate: suppressing duplicate BLE $eventType for $address")
            return false
        }
        passed(address, eventType)
        lastEmittedTime[key] = now
        return true
    }
}