package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.stateIn
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-level Singleton manager providing the single source of truth for watch connection sessions.
 *
 * Invariants:
 * - Every connection gets its own [Session]; a closed session is never reused.
 * - [currentSession] keeps pointing at the last session after it closes, so observers can read the
 *   [SessionPhase.Closed] reason. It is replaced on the next connection.
 * - [sessionState] is derived from [currentSession], never copied by hand.
 */
@Singleton
class SessionManager @Inject constructor(
    private val repository: GShockRepository
) {
    private val lock = Any()
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _currentSession = MutableStateFlow<Session?>(null)
    val currentSession: StateFlow<Session?> = _currentSession.asStateFlow()

    private val _sessions = MutableStateFlow<Map<String, Session>>(emptyMap())

    /**
     * Each watch's latest session, by address (upper case), closed ones kept for their reason. The focused one is
     * [currentSession]: the opened watch's ([OpenedWatch]), else the active one shown so far, else another active one.
     */
    val sessions: StateFlow<Map<String, Session>> = _sessions.asStateFlow()

    /** The address (upper case) an event is for: its own, else its device's; null for an event of no watch. */
    private fun keyOf(device: BluetoothDevice?, address: String?): String? =
        (address ?: runCatching { device?.address }.getOrNull())?.uppercase()?.takeIf { it.isNotBlank() }

    /** The key of an event: its watch's address; null for an event that names no watch (the focused session's handling). */
    private fun keyed(device: BluetoothDevice?, address: String?): String? = keyOf(device, address)

    private fun addressOf(session: Session): String? =
        session.state.value.watch.address.ifBlank { session.device?.address.orEmpty() }.uppercase().takeIf { it.isNotBlank() }

    /**
     * The watch (address, upper case) of [session]: its key in [sessions], else its reported or its link's address;
     * null while not known. Work for a session takes it once, when the session is Ready, and carries it through.
     */
    fun addressOfSession(session: Session): String? =
        _sessions.value.entries.firstOrNull { it.value === session }?.key ?: addressOf(session)

    /** The session of the watch [address] (upper or lower case): its own; none for no address. */
    fun sessionOf(address: String?): Session? {
        if (address.isNullOrBlank()) return null
        return _sessions.value[address.uppercase()]
    }

    /**
     * Every session once, when it starts: each watch's own, and the focused one (a session made before its watch was
     * known). A focus change never gives a session again, and a watch that connects beside the focused one is not missed.
     */
    fun everySession(): kotlinx.coroutines.flow.Flow<Session> = kotlinx.coroutines.flow.flow {
        val seen = HashSet<String>()
        kotlinx.coroutines.flow.merge(
            _currentSession.map { listOfNotNull(it) },
            _sessions.map { it.values.toList() },
        ).collect { list -> list.forEach { if (seen.add(it.id)) emit(it) } }
    }

    /**
     * The active session of [key]. A session that started before its watch was known (an event without its watch) is
     * taken as [key]'s when it is the focused one and no other watch's.
     */
    private fun activeOf(key: String): Session? {
        _sessions.value[key]?.takeIf { it.isActive }?.let { return it }
        val current = _currentSession.value?.takeIf { it.isActive } ?: return null
        if (_sessions.value.values.any { it === current }) return null
        val of = addressOf(current)
        if (of != null && of != key) return null
        _sessions.value = _sessions.value + (key to current)
        return current
    }

    /** The active session of [key], or a new one for its watch; another watch's session stays. */
    private fun sessionOf(key: String, device: BluetoothDevice?): Session {
        activeOf(key)?.let { return it }
        refusedLogged.remove(key)
        val session = Session(id = UUID.randomUUID().toString(), repository = repository, device = device, keyed = true)
        Timber.i("Creating new watch Session ${session.id} for $key")
        _sessions.value = _sessions.value + (key to session)
        refocus()
        if (_currentSession.value !== session) {
            AppLog.log(LogSource.App, "Session: ${WatchLabel.of(key)} connects beside ${_currentSession.value?.let(::addressOf)?.let(WatchLabel::of) ?: "none"}; the focus stays")
        }
        return session
    }

    /**
     * The session the screens show. The opened watch's (none: nothing shows connected), else the one shown so far
     * while it is active, else another active one, else the last one shown (its close reason stays).
     */
    private fun refocus() {
        val map = _sessions.value
        val current = _currentSession.value
        val opened = OpenedWatch.address.value?.uppercase()
        val next = when {
            opened != null -> map[opened]
            current?.isActive == true && current.let(::addressOf)?.let(WatchRoles::isSync) != true -> current
            // A sync watch's visit is never focused by itself: only when the person opens it.
            else -> map.entries.firstOrNull { (k, v) -> v.isActive && !WatchRoles.isSync(k) }?.value ?: current
        }
        if (next === current) return
        _currentSession.value = next
        val key = next?.let(::addressOf)
        AppLog.log(LogSource.App, "Focus: ${io.github.excusemi.pulsesquared.session.WatchLabel.of(key, next?.state?.value?.watch?.name) ?: "no watch"}")
    }

    init {
        // The library runs per link: every watch connects on a link of its own with its driver, and a watch that
        // connects never ends another one's connection.
        runCatching { repository.concurrentWatches = true }
        // Told at once (no collector on a global flow); the focus follows the opened watch.
        OpenedWatch.listener = { onOpenedChanged() }
    }

    /** The person opened [address]'s screens (or went back to the Devices page): the focus follows. */
    fun onOpenedChanged() = synchronized(lock) { refocus() }

    /**
     * The current session if it has not closed, else null. [currentSession] keeps pointing at the
     * last session after it closes (so its close reason stays readable); use this when you need a
     * live connection.
     */
    val activeSession: Session? get() = _currentSession.value?.takeIf { it.isActive }

    /** True while the current session is [SessionPhase.Ready]: the watch is connected and initialized. */
    val isReady: Boolean get() = _currentSession.value?.state?.value?.phase is SessionPhase.Ready

    @OptIn(ExperimentalCoroutinesApi::class)
    val sessionState: StateFlow<SessionState> = _currentSession
        .flatMapLatest { session -> session?.state ?: flowOf(SessionState()) }
        .stateIn(managerScope, SharingStarted.Eagerly, SessionState())

    /**
     * Starts a new session in [SessionPhase.Connecting], closing the previous one if it is still
     * active.
     */
    fun createSession(device: BluetoothDevice? = null): Session = synchronized(lock) {
        val sessionId = UUID.randomUUID().toString()
        Timber.i("Creating new watch Session: $sessionId")

        _currentSession.value?.close("New session started")

        Session(
            id = sessionId,
            repository = repository,
            device = device
        ).also { _currentSession.value = it }
    }

    /**
     * A connection attempt started, or the BLE link came up. Makes sure there is an active session
     * in [SessionPhase.Connecting]. Idempotent: the library emits "ConnectionStarted" more than once
     * per attempt, and a session that is already active (Connecting or Ready) is kept, never
     * replaced. Only a missing or closed session is replaced.
     */
    fun onConnecting(device: BluetoothDevice? = null, address: String? = null): Session {
        keyed(device, address)?.let { key -> refused(key, device)?.let { return it } }
        return synchronized(lock) {
            keyed(device, address)?.let { return@synchronized sessionOf(it, device) }
            ensureActiveSession(device)
        }
    }

    /** Addresses whose refusal was logged; cleared when the watch gets a session again. */
    private val refusedLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * A watch that is not associated with the app or not bonded ([WatchPaired]) gets no session: its active one closes,
     * a closed one stands for it, and its link is let go. Null when [key] is admitted.
     */
    private fun refused(key: String, device: BluetoothDevice?): Session? {
        val why = WatchPaired.refusal(key) ?: return null
        if (refusedLogged.add(key)) AppLog.log(LogSource.App, "Session: ${WatchLabel.of(key)} refused ($why): no session, its link is let go")
        val session = synchronized(lock) {
            val own = _sessions.value[key]
            when {
                own == null -> Session(id = UUID.randomUUID().toString(), repository = repository, device = device, keyed = true).also {
                    _sessions.value = _sessions.value + (key to it)
                    it.close("Watch not paired ($why)", device)
                }
                own.isActive -> own.also { it.close("Watch not paired ($why)", device) }
                else -> own
            }.also { refocus() }
        }
        LinkKeeper.intendedDisconnect(key)
        runCatching { repository.disconnect(key) }.onFailure { Timber.e(it, "Disconnect of $key failed") }
        return session
    }

    /**
     * The watch finished initializing: the session becomes Ready and its [ConnectionButton] is
     * fixed. Uses the active session (normally the one created by [onConnecting]) or starts a new
     * one. Idempotent, so every subscriber of "WatchInitializationCompleted" may call it and get the
     * same session back, whatever the order they run in.
     *
     * Assumes the previous connection's "Disconnect" was processed before the next connection
     * initializes, as the rest of the app already does.
     *
     * @param entryReason defaults to [EntryReason.forButton] of the connection button.
     */
    fun onConnected(
        entryReason: EntryReason? = null,
        device: BluetoothDevice? = null,
        address: String? = null,
    ): Session {
        keyed(device, address)?.let { key -> refused(key, device)?.let { return it } }
        return connected(entryReason, device, address)
    }

    private fun connected(entryReason: EntryReason?, device: BluetoothDevice?, address: String?): Session = synchronized(lock) {
        // The button and how it connected are read from the watch's own link (with several watches, never the focused one's).
        val key = keyed(device, address)
        (key?.let { sessionOf(it, device) } ?: ensureActiveSession(device)).also { s ->
            val watch = key ?: keyOf(device, address) ?: addressOf(s)
            if (s.setReady(entryReason, watch = watch)) {
                val st = s.state.value
                AppLog.log(LogSource.App, "Session: ${watch?.let(WatchLabel::of) ?: "a watch"} ready, started by ${causeText(st.cause)} (button ${st.button?.name ?: "-"})")
            }
        }
    }

    private fun causeText(c: ConnectionCause): String = when (c) {
        ConnectionCause.USER -> "the person"
        ConnectionCause.WATCH -> "the watch"
        ConnectionCause.BACKGROUND_READ -> "a background read"
    }

    /** The watch reported its name ("DeviceName"). Ignored when no session is active. */
    fun onDeviceName(name: String, address: String? = null) {
        keyed(null, address)?.let { key ->
            synchronized(lock) { activeOf(key) }?.updateWatch { it.copy(name = name) } ?: Timber.w("Ignoring device name '$name': no active session of $key")
            return
        }
        activeSession?.updateWatch { it.copy(name = name) }
            ?: Timber.w("Ignoring device name '$name': no active session")
    }

    /** The watch reported its address ("DeviceAddress"). Ignored when no session is active. */
    fun onDeviceAddress(address: String, of: String? = null) {
        keyed(null, of ?: address)?.let { key ->
            synchronized(lock) { activeOf(key) }?.updateWatch { it.copy(address = address) } ?: Timber.w("Ignoring device address '$address': no active session of $key")
            return
        }
        activeSession?.updateWatch { it.copy(address = address) }
            ?: Timber.w("Ignoring device address '$address': no active session")
    }

    /**
     * The connection setup finished ("ConnectionSetupComplete"): the link is up and the watch
     * info is available. Ignored when no session is active.
     */
    fun onSetupComplete(device: BluetoothDevice?, address: String? = null) {
        keyed(device, address)?.let { key ->
            if (refused(key, device) != null) return
            val session = synchronized(lock) { activeOf(key) }
            if (session == null) {
                onConnecting(device, key).markSetupComplete()
                return
            }
            device?.let(session::attachDevice)
            session.onLinkRestored()
            session.markSetupComplete()
            return
        }
        val session = activeSession
        if (session == null) {
            Timber.w("Ignoring setup complete: no active session")
            return
        }
        if (session.state.value.link != LinkState.UP && isForDifferentDevice(session, device)) {
            // Another watch connected while the first was away: that visit is over.
            session.close("Another watch connected")
            onConnecting(device).markSetupComplete()
            return
        }
        device?.let(session::attachDevice)
        session.onLinkRestored()
        session.markSetupComplete()
    }

    /**
     * An API-level error ("ApiError"). Fatal only while no connection is established, i.e. while
     * connecting or with no session: then it closes the session with [reason]. Once the session is
     * Ready it is just a failed operation (an invalid time zone, a failed write), so it is logged
     * and the session stays up. If the library also disconnects, "Disconnect" closes it.
     */
    fun onApiError(reason: String, address: String? = null) {
        synchronized(lock) {
            keyed(null, address)?.let { key ->
                if (activeOf(key)?.state?.value?.phase is SessionPhase.Ready) {
                    Timber.w("Ignoring API error of $key while its session is Ready: $reason")
                    return
                }
                onDisconnected(reason = reason, address = key)
                return
            }
            val phase = activeSession?.state?.value?.phase
            if (phase is SessionPhase.Ready) {
                Timber.w("Ignoring API error while the session is Ready: $reason")
                return
            }
            onDisconnected(reason = reason)
        }
    }

    /**
     * The watch disconnected or the connection failed. Closes the current session. The first
     * reason wins: later events for an already-closed session are ignored. If no session exists
     * yet, a session is created and closed so the failure reason is still observable.
     */
    fun onDisconnected(
        device: BluetoothDevice? = null,
        reason: String = "Watch disconnected",
        isError: Boolean = false,
        address: String? = null,
        cause: String = "",
    ) {
        synchronized(lock) {
            keyed(device, address)?.let { key ->
                onWatchDisconnected(key, device, reason, isError, cause)
                return
            }
            if (_sessions.value.values.count { it.isActive } > 1) {
                // An event that names no watch while several are connected: it is no watch's to end.
                AppLog.log(LogSource.App, "Session: '$reason' without its watch ignored (${_sessions.value.values.count { it.isActive }} watches connected)")
                return
            }
            val current = _currentSession.value

            if (current == null) {
                createSession(device).close(reason, device, isError, cause)
                return
            }
            if (!current.isActive) {
                Timber.d("Ignoring '$reason': Session ${current.id} is already closed")
                return
            }
            if (isForDifferentDevice(current, device)) {
                Timber.w("Ignoring '$reason' for ${device?.address}: current session is for ${current.device?.address}")
                return
            }
            if (!isError && keepsAcrossDrops(current)) {
                // An always-connected watch drops by design: stay on the screen, keep the data, wait for it.
                if (current.state.value.link == LinkState.UP) {
                    Timber.i("Link dropped ('$reason'): session ${current.id} waits for the watch")
                    current.onLinkDropped()
                }
                return
            }
            current.close(reason, device, isError, cause)
        }
    }

    /**
     * An error the user should be told about. Closes the session with [reason] (blank means "use
     * the default message") and releases the connection. Components call this instead of
     * broadcasting an "Error" event. [error]: what failed, named in the App log (not on screen).
     */
    fun onError(reason: String = "", address: String? = null, error: Throwable? = null) {
        // A cancelled job (a page left during its read) is no failure of the watch: the session and its link stay.
        if (error is kotlinx.coroutines.CancellationException) {
            AppLog.log(LogSource.App, "Session: ${WatchLabel.of(address) ?: "the watch"}: ${errorText(error)}, no error; the session stays")
            return
        }
        val cause = errorText(error)
        if (!address.isNullOrBlank()) AppLog.log(LogSource.App, "Session: ${WatchLabel.of(address)} error (${closeWhy(reason, cause)})")
        onDisconnected(reason = reason, isError = true, address = address, cause = cause)
    }

    /**
     * The watch [address] asked the app to run its actions ("RunActions"): its own session runs them. Ignored without
     * an active session of that watch.
     */
    fun onRunActionsRequested(address: String? = null) {
        val session = sessionOf(address)?.takeIf { it.isActive }
        if (session == null) {
            Timber.w("Ignoring run-actions request: no active session of ${address ?: "the watch"}")
            return
        }
        AppLog.log(LogSource.App, "Session: ${WatchLabel.of(address) ?: address} asked to run its actions")
        session.beginRunActions()
    }

    /** The address of the watch of the active session (its reported one, else its link's), or null. */
    fun connectedAddress(): String? =
        activeSession?.let { it.state.value.watch.address.ifBlank { it.device?.address.orEmpty() } }?.takeIf { it.isNotBlank() }

    /** [onDisconnected] of one watch: the other watches' sessions stay. */
    private fun onWatchDisconnected(key: String, device: BluetoothDevice?, reason: String, isError: Boolean, cause: String = "") {
        // Its active session first, not a closed one kept under its key; an unkeyed one only when its address is known
        // and is this watch's (another watch's session, or one whose watch is not known yet, is never adopted here).
        val own = _sessions.value[key]
        val session = when {
            own == null -> activeOf(key)
            own.isActive -> own
            else -> {
                val current = _currentSession.value
                val unkeyedOfThis = current != null && current.isActive && _sessions.value.values.none { it === current } && addressOf(current) == key
                if (unkeyedOfThis) activeOf(key) else own
            }
        }
        if (session == null) {
            // No session yet: one is made and closed, so the failure reason is still observable.
            Session(id = UUID.randomUUID().toString(), repository = repository, device = device, keyed = true).also {
                _sessions.value = _sessions.value + (key to it)
                it.close(reason, device, isError, cause)
            }
            refocus()
            return
        }
        if (!session.isActive) {
            Timber.d("Ignoring '$reason' of $key: Session ${session.id} is already closed")
            return
        }
        if (!isError && keepsAcrossDrops(session)) {
            if (session.state.value.link == LinkState.UP) {
                Timber.i("Link dropped ('$reason'): session ${session.id} of $key waits for the watch")
                AppLog.log(LogSource.App, "Session: ${WatchLabel.of(key)} link dropped ($reason); its session is kept and waits for it (kept connected)")
                session.onLinkDropped()
            }
            return
        }
        AppLog.log(LogSource.App, "Session: ${WatchLabel.of(key)} ended (${closeWhy(reason, cause)})" +
            if (io.github.excusemi.pulsesquared.sync.HeldVisits.holds(key)) "; it was held, its next appearance is a new visit" else "")
        session.close(reason, device, isError, cause, address = key)
        refocus()
    }

    /** Lets [address] go once (its session ends, no reconnect wait); the others stay connected. */
    fun letGo(address: String, reason: String) {
        val key = address.uppercase()
        Timber.i("Letting $key go: $reason")
        AppLog.log(LogSource.App, "Session: ${WatchLabel.of(key)} let go ($reason)")
        // Only this watch's drop is intended: another watch's real drop in the next seconds still counts.
        LinkKeeper.intendedDisconnect(key)
        synchronized(lock) {
            _sessions.value[key]?.close(reason)
            refocus()
        }
        runCatching { repository.disconnect(key) }.onFailure { Timber.e(it, "Disconnect of $key failed") }
    }

    /**
     * The watch [address] was removed from the app: its session ends and its link is let go (it was left up and kept
     * the screens' focus); the other watches stay.
     */
    fun removed(address: String) {
        if (_sessions.value[address.uppercase()]?.isActive != true) return
        letGo(address, "watch removed")
    }

    /** The addresses (upper case) of every watch with an active session. */
    fun activeAddresses(): List<String> = _sessions.value.filterValues { it.isActive }.keys.toList()

    fun markPendingSave(component: ComponentId) {
        _currentSession.value?.markPendingSave(component)
    }

    fun clearPendingSave(component: ComponentId) {
        _currentSession.value?.clearPendingSave(component)
    }

    fun isPendingSave(component: ComponentId): Boolean =
        _currentSession.value?.isPendingSave(component) ?: false

    fun isPendingSaveFlow(component: ComponentId) =
        sessionState.map { it.isPendingSave(component) }.distinctUntilChanged()

    private fun ensureActiveSession(device: BluetoothDevice?): Session =
        activeSession ?: createSession(device)

    /** Ready session of the watch with "Keep connected in background" (by its reported or its link's address). */
    private fun keepsAcrossDrops(session: Session): Boolean {
        val state = session.state.value
        if (state.phase !is SessionPhase.Ready) return false
        return keepsLink(session)
    }

    /**
     * Whether the shown watch's link stays (the inactivity timeout leaves it): the opened watch's own session; none (it
     * is away) keeps nothing to let go, so true: another watch's link is never let go for it. A held short-link watch
     * is left to its own hold ([io.github.excusemi.pulsesquared.sync.HeldVisits]).
     */
    fun keepsLinkNow(): Boolean =
        activeSession?.let { keepsLink(it) || io.github.excusemi.pulsesquared.sync.HeldVisits.holds(addressOfSession(it)) } ?: true

    /** The inactivity timeout lets the shown watch go: only its own link, never another watch's. */
    fun disconnectShown() {
        val key = activeSession?.let(::addressOf) ?: return
        AppLog.log(LogSource.App, "Session: ${WatchLabel.of(key)} let go (inactivity)")
        LinkKeeper.intendedDisconnect(key)
        runCatching { repository.disconnect(key) }.onFailure { Timber.e(it, "Disconnect of $key failed") }
    }

    /**
     * Whether [session]'s watch keeps its link (inactivity, drops). A held short-link watch does not: its drop ends its
     * session, so its next appearance is a new session with its own visit.
     */
    private fun keepsLink(session: Session): Boolean =
        session.state.value.keepsLink || KeepConnected.holds(session.device?.address)

    private fun isForDifferentDevice(session: Session, device: BluetoothDevice?): Boolean {
        val sessionDevice = session.device ?: return false
        return device != null && sessionDevice.address != device.address
    }
}