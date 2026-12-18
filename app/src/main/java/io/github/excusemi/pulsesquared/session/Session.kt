package io.github.excusemi.pulsesquared.session

import android.bluetooth.BluetoothDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import timber.log.Timber

/**
 * The button that started the connection of the watch [address], read on that watch's own link; null when it has
 * none. This is the only place in the app that reads the button flags: everything else asks the [Session]. The flags
 * are valid from the watch's "ButtonPressedInfoReceived" on, so this is called when a connection is initialized.
 */
internal fun GShockRepository.connectionButtonOf(address: String): ConnectionButton? {
    val w = runCatching { watch(address) }.getOrNull() ?: return null
    return when {
        w.isActionButtonPressed() -> ConnectionButton.FROM_ACTION
        w.isAutoTimeStarted() -> ConnectionButton.AUTOMATIC_SYNC
        w.isFindPhoneButtonPressed() -> ConnectionButton.FIND
        w.isAlwaysConnectedConnectionPressed() -> ConnectionButton.ALWAYS_CONNECTED
        else -> ConnectionButton.NORMAL
    }
}

/**
 * Who started the connection of the watch [watch] now being initialized: a background window of the app (of [watch]
 * when named, else any), the watch by itself (the connection kind 13/14 its own link read), else the person.
 * [automaticConnect] is the library's answer on that watch's link (none named: no link is read); tests pass their own.
 */
internal fun currentConnectionCause(
    watch: String? = null,
    automaticConnect: () -> Boolean = { runCatching { linkOf(watch)?.connectionSetup?.automatic }.getOrNull() == true },
): ConnectionCause = when {
    BackgroundConnection.activeFor(watch) -> ConnectionCause.BACKGROUND_READ
    automaticConnect() -> ConnectionCause.WATCH
    else -> ConnectionCause.USER
}

/**
 * Who started the connection of [watch] that ended with an error: the session's cause once it was ready, else who is
 * starting that watch's connection now (on its own link). Only one the person started shows a message on screen.
 */
internal fun errorCauseOf(sessionCause: ConnectionCause, watch: String?): ConnectionCause =
    sessionCause.takeIf { it != ConnectionCause.USER } ?: currentConnectionCause(watch = watch?.takeIf { it.isNotBlank() })

/** What failed, for the App log: [error]'s message, else its cause's, else its class; blank without [error]. */
internal fun errorText(error: Throwable?): String {
    if (error == null) return ""
    return error.message?.takeIf { it.isNotBlank() } ?: error.cause?.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName.ifBlank { error.javaClass.name }
}

/** Why a session ended, for the App log: [reason] and [cause] when they say something, else "no reason given". */
internal fun closeWhy(reason: String, cause: String = ""): String =
    listOf(reason, cause).filter { it.isNotBlank() }.distinct().joinToString(": ").ifBlank { "no reason given" }

/** Whether a connection ended by an error shows it on screen: only one the person started. */
internal fun errorShowsSnackbar(cause: ConnectionCause): Boolean = cause == ConnectionCause.USER

/** The own link of the watch [watch] (address); null without one. */
private fun linkOf(watch: String?): org.avmedia.gshockapi.WatchApi? = io.github.excusemi.pulsesquared.data.repository.Watches.of(watch)

/** The watch's setup of one link: whether it is done now ([done]); [await] waits for it, looking every [pollMs]. */
class LinkSetup(val done: () -> Boolean, private val pollMs: Long = 100) {
    suspend fun await() { while (!done()) delay(pollMs) }

    companion object {
        /**
         * The setup of a link is done for the pages' reads: the kind is known and the library's own setup steps have
         * ended (done, after a deferral or a hold too, or ended by their watchdog), on every kind. Not running is not
         * enough: before the kind's setup starts, deferred by a transfer or held for a busy watch it does not run either.
         * The watch's `47 01` counts too, when it comes first; the reads never wait for it (on kinds 13 and 14 it comes
         * 15 to 16 s after the link, kinds 0 and 10 get none).
         */
        fun done(s: org.avmedia.gshockapi.ConnectionSetupState): Boolean = s.done || (s.kind != null && s.ended)
    }
}

/** The setup of the current link of the watch [address] ([LinkSetup.done]); null without a link. */
internal fun linkSetupOf(address: String): LinkSetup? =
    runCatching { linkOf(address) }.getOrNull()?.let { w -> LinkSetup({ LinkSetup.done(w.connectionSetup) }) }

/**
 * Connection-scoped Session object managing a single active watch connection lifetime.
 * Owns its own [CoroutineScope], connection state, watch snapshot, and component pending save flags.
 *
 * A Session is single-use: once [close]d it never becomes active again. All mutators are no-ops on
 * a closed session, so late callbacks from an old connection cannot resurrect it or leave stale
 * pending-save marks behind. A new connection gets a new Session (see [SessionManager]).
 */
class Session(
    val id: String,
    private val repository: GShockRepository,
    device: BluetoothDevice? = null,
    initialWatch: WatchSnapshot = WatchSnapshot(),
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val reconnectWindowMs: Long = RECONNECT_WINDOW_MS,
    /** How long the watch is away before the screen shows it ([SessionState.shownLink]). */
    private val linkBarAfterMs: Long = LINK_BAR_AFTER_MS,
    /** Monotonic, counting the phone's sleep too: the time away from a drop. */
    private val clock: () -> Long = ::elapsed,
    /** The wall clock, for when the watch was judged gone ([SessionState.lostAt]). */
    private val wall: () -> Long = System::currentTimeMillis,
    /** One watch's own session: an error close lets only its own watch go. */
    private val keyed: Boolean = false,
    /** The watch's setup of its current link, by address ([linkSetupOf]); a test seam. */
    private val setupOf: (String) -> LinkSetup? = ::linkSetupOf,
) {
    companion object {
        /** How long an always-connected watch may stay away before the session shows "disconnected". */
        const val RECONNECT_WINDOW_MS = 3 * 60 * 1000L
        /** The watch ends the link after every transfer and is back in 2 to 4 s: a drop shorter than this shows no bar. */
        const val LINK_BAR_AFTER_MS = 5_000L
        /** How long the pages' reads wait for the watch's setup of a link ([SessionState.watchSetUp]) before they go on. */
        const val SETUP_WAIT_MS = 25_000L
    }

    /** The connected device. May be attached after creation, once the library reports it. */
    @Volatile
    var device: BluetoothDevice? = device
        private set

    val sessionScope = scope

    private val _state = MutableStateFlow(
        SessionState(
            phase = SessionPhase.Connecting,
            watch = initialWatch
        )
    )
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** True until [close] is called. */
    val isActive: Boolean get() = _state.value.phase !is SessionPhase.Closed

    private val hookLock = Any()
    private val closeHooks = mutableListOf<() -> Unit>()
    private var hooksRan = false

    /** The button that started this connection; null until the session is Ready. */
    val button: ConnectionButton? get() = _state.value.button

    /**
     * Moves the session from [SessionPhase.Connecting] to [SessionPhase.Ready] and fixes its
     * [button] for the rest of the session. Returns false (and changes nothing) if the session is
     * already Ready or Closed, so repeated "initialized" events cannot change the button.
     *
     * @param button overrides the button read from the repository (for tests).
     * @param entryReason defaults to [EntryReason.forButton] of the button.
     * @param cause overrides who started the connection (for tests); see [currentConnectionCause].
     */
    fun setReady(
        entryReason: EntryReason? = null,
        button: ConnectionButton? = null,
        cause: ConnectionCause? = null,
        /** The session's watch (address): one of several watches reads its button and its window on its own link. */
        watch: String? = null,
    ): Boolean {
        // Every watch runs on its own link, one watch at a time too: the button and the cause are read on it.
        val own = watch?.takeIf { it.isNotBlank() }
        val resolvedButton = button ?: own?.let { repository.connectionButtonOf(it) } ?: ConnectionButton.NORMAL
        val resolvedReason = entryReason ?: EntryReason.forButton(resolvedButton)
        val resolvedCause = cause ?: currentConnectionCause(watch = own)

        var transitioned = false
        _state.update {
            if (it.phase is SessionPhase.Connecting) {
                transitioned = true
                it.copy(phase = SessionPhase.Ready(resolvedReason), button = resolvedButton, cause = resolvedCause)
            } else {
                transitioned = false
                it
            }
        }
        return transitioned
    }

    fun updateWatch(transform: (WatchSnapshot) -> WatchSnapshot) {
        updateIfActive { it.copy(watch = transform(it.watch)) }
    }

    /** Records the connected device, used to tear the connection down and to match disconnects. */
    fun attachDevice(device: BluetoothDevice) {
        if (isActive) this.device = device
    }

    /** The user moved on from the entry screen (e.g. unlocked the cover) to the main navigation. */
    fun enterMainNavigation() {
        updateIfActive {
            if (it.phase is SessionPhase.Ready) it.copy(phase = SessionPhase.Ready(EntryReason.NORMAL))
            else it
        }
    }

    /**
     * The phone stopped ringing: a session the watch's find phone button opened (the Find phone screen) moves on to
     * the main screens, so neither the app nor a relaunch stays on a finished Find phone screen. Others are unchanged.
     */
    fun leaveFindPhone() {
        updateIfActive {
            val phase = it.phase
            if (it.button == ConnectionButton.FIND && phase is SessionPhase.Ready && phase.entryReason == EntryReason.CONTENT_SELECTOR)
                it.copy(phase = SessionPhase.Ready(EntryReason.NORMAL))
            else it
        }
    }

    /** The watch asked the app to run its actions ("RunActions"). Only meaningful while Ready. */
    fun beginRunActions() {
        updateIfActive {
            if (it.phase is SessionPhase.Ready) it.copy(isRunningActions = true) else it
        }
    }

    fun endRunActions() {
        updateIfActive { it.copy(isRunningActions = false) }
    }

    /**
     * The link of an always-connected watch dropped while the session is Ready: the session stays, shows
     * [LinkState.RECONNECTING] and, after [reconnectWindowMs] without the watch, [LinkState.LOST].
     * What the screen shows ([SessionState.shownLink]: Reconnecting in the header, then the Watch disconnected bar)
     * waits [linkBarAfterMs]: the watch ends the link after every transfer and is back in 2 to 4 s, which shows nothing. Returns false (nothing changed) when the session is not Ready.
     */
    fun onLinkDropped(): Boolean {
        val applied = updateIfActive {
            if (it.phase is SessionPhase.Ready && it.link == LinkState.UP) it.copy(link = LinkState.RECONNECTING, linkBarShown = false, watchSetUp = false) else it
        }
        if (!applied || _state.value.link != LinkState.RECONNECTING) return false
        setupWait?.cancel()
        linkAwaySince = clock()
        linkTimer?.cancel()
        // A delay does not run while the phone sleeps: the lines say the real time away ([clock] from the drop), and the
        // window counts from the drop too.
        linkTimer = sessionScope.launch {
            val barAfter = linkBarAfterMs.coerceAtMost(reconnectWindowMs)
            delay(barAfter)
            if (updateIfActive { if (it.link == LinkState.RECONNECTING) it.copy(linkBarShown = true) else it } &&
                _state.value.link == LinkState.RECONNECTING) {
                logLinkBar("Link: Reconnecting shown in the header, the watch is away ${seconds(away(barAfter))} (longer than a link change after a transfer)")
            }
            delay(reconnectWindowMs - away(barAfter).coerceAtMost(reconnectWindowMs))
            updateIfActive { if (it.link == LinkState.RECONNECTING) it.copy(link = LinkState.LOST, linkBarShown = true, lost = it.lost + 1, lostAt = wall()) else it }
            if (_state.value.link == LinkState.LOST) logLinkBar("Link: Watch disconnected bar shown, away ${seconds(away(reconnectWindowMs))}")
        }
        return true
    }

    /** The same watch is back: the screen and the data are exactly as they were. */
    fun onLinkRestored() {
        linkTimer?.cancel()
        val before = _state.value
        // Away past the window while the timer could not run (the phone slept): gone all the same, from drop + window.
        val late = clock() - linkAwaySince - reconnectWindowMs
        updateIfActive {
            when {
                it.link == LinkState.UP -> it
                it.link == LinkState.RECONNECTING && late >= 0 -> it.copy(link = LinkState.UP, linkBarShown = false, lost = it.lost + 1, lostAt = wall() - late)
                else -> it.copy(link = LinkState.UP, linkBarShown = false)
            }
        }
        if (before.link != LinkState.UP && _state.value.link == LinkState.UP) {
            val away = seconds(clock() - linkAwaySince)
            logLinkBar(when {
                !before.linkBarShown -> "Link: back after $away, nothing shown"
                before.link == LinkState.LOST -> "Link: back after $away, Watch disconnected bar hidden"
                else -> "Link: back after $away, Reconnecting gone from the header"
            })
        }
        followWatchSetup()
    }

    @Volatile private var setupWait: Job? = null

    /**
     * The link is up ([markSetupComplete], [onLinkRestored]): [SessionState.watchSetUp] is false until the watch's setup
     * of this link is done ([LinkSetup.done]), at most [SETUP_WAIT_MS]; the pages' reads wait for it ([SessionState.readsReady]),
     * so a read never goes out in front of the setup. Nothing else waits on it: the setup, the time sync and the
     * alarm check run as before. No link known (a test, the watch not named yet): nothing to wait for.
     */
    private fun followWatchSetup() {
        setupWait?.cancel()
        setupWait = null
        val address = _state.value.watch.address.ifBlank { runCatching { device?.address }.getOrNull().orEmpty() }
        val setup = address.takeIf { it.isNotBlank() }?.let { runCatching { setupOf(it) }.getOrNull() }
        if (setup == null || runCatching { setup.done() }.getOrDefault(true)) {
            updateIfActive { if (it.watchSetUp) it else it.copy(watchSetUp = true) }
            return
        }
        if (!updateIfActive { it.copy(watchSetUp = false) }) return
        setupWait = sessionScope.launch {
            val done = kotlinx.coroutines.withTimeoutOrNull(SETUP_WAIT_MS) { setup.await() } != null
            if (!done && _state.value.link == LinkState.UP) logLinkBar("Link: the watch's setup did not end in ${SETUP_WAIT_MS / 1000} s; the pages read now")
            updateIfActive { if (it.link == LinkState.UP) it.copy(watchSetUp = true) else it }
        }
    }

    /** How long the watch has been away by [clock], at least [waited] (the time the timer itself waited). */
    private fun away(waited: Long): Long = maxOf(waited, clock() - linkAwaySince)

    private fun seconds(ms: Long) = String.format(java.util.Locale.ROOT, "%.1f s", ms / 1000.0)

    private fun logLinkBar(line: String) {
        val watch = _state.value.watch.address.ifBlank { runCatching { device?.address }.getOrNull().orEmpty() }
        io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App,
            "$line [${WatchLabel.of(watch) ?: watch}]")
    }

    @Volatile private var linkAwaySince = 0L

    @Volatile private var linkTimer: Job? = null

    fun markSetupComplete() {
        updateIfActive { it.copy(isSetupComplete = true) }
        followWatchSetup()
    }

    fun markPendingSave(component: ComponentId) {
        updateIfActive { it.copy(pendingSaves = it.pendingSaves + component) }
    }

    fun clearPendingSave(component: ComponentId) {
        updateIfActive { it.copy(pendingSaves = it.pendingSaves - component) }
    }

    fun isPendingSave(component: ComponentId): Boolean =
        _state.value.isPendingSave(component)

    /**
     * Registers [hook] to run once when the session closes, and returns a handle whose `close()`
     * unregisters it (idempotent; a no-op once the hook has run). If the session has already
     * closed, the hook runs immediately and the returned handle does nothing.
     */
    fun registerCloseHook(hook: () -> Unit): AutoCloseable {
        val runNow = synchronized(hookLock) {
            if (hooksRan) true else {
                closeHooks.add(hook)
                false
            }
        }
        if (runNow) {
            runHook(hook)
            return AutoCloseable { }
        }
        return AutoCloseable {
            synchronized(hookLock) { closeHooks.remove(hook) }
        }
    }

    /**
     * Closes the session. Idempotent: only the first call has any effect, so the first (usually
     * most informative) reason wins.
     *
     * @param deviceHint device to tear down when the session was created without one, e.g. the
     * payload of the "Disconnect" event.
     */
    fun close(
        reason: String = "Disconnected",
        deviceHint: BluetoothDevice? = null,
        isError: Boolean = false,
        cause: String = "",
        /** The watch the closing event named (its key), for an error close of a session that does not know it. */
        address: String? = null,
    ) {
        var alreadyClosed = false
        _state.update {
            if (it.phase is SessionPhase.Closed) {
                alreadyClosed = true
                it
            } else {
                alreadyClosed = false
                it.copy(
                    phase = SessionPhase.Closed(reason, isError, cause),
                    pendingSaves = emptySet(),
                    isRunningActions = false
                )
            }
        }
        if (alreadyClosed) return

        Timber.i("Closing Session $id: $reason")

        val hooks = synchronized(hookLock) {
            hooksRan = true
            closeHooks.toList().also { closeHooks.clear() }
        }
        hooks.forEach { runHook(it) }

        if (isError) {
            // An error close has no device payload: release the connection itself.
            // Its own watch's link (also for a session not made keyed): the library's single link only when no watch is known.
            val own = _state.value.watch.address.ifBlank { address ?: (device ?: deviceHint)?.address.orEmpty() }.takeIf { it.isNotBlank() }
            runCatching { if (own != null) repository.disconnect(own) else repository.disconnect() }
                .onFailure { e -> Timber.e(e, "Error disconnecting GShockAPI in Session") }
        }
        (device ?: deviceHint)?.let {
            runCatching {
                repository.teardownConnection(it)
            }.onFailure { e ->
                Timber.e(e, "Error tearing down GShockAPI connection in Session")
            }
        }

        sessionScope.cancel("Session closed: $reason")
    }

    private fun runHook(hook: () -> Unit) {
        runCatching { hook() }
            .onFailure { e -> Timber.e(e, "Error executing session close hook") }
    }

    /** Applies [transform] unless the session is closed. Returns whether it was applied. */
    private fun updateIfActive(transform: (SessionState) -> SessionState): Boolean {
        var applied = false
        _state.update {
            if (it.phase is SessionPhase.Closed) {
                applied = false
                it
            } else {
                applied = true
                transform(it)
            }
        }
        return applied
    }
}

/** [android.os.SystemClock.elapsedRealtime]; off a device (the unit tests) a monotonic clock of the JVM. */
private fun elapsed(): Long = runCatching { android.os.SystemClock.elapsedRealtime() }.getOrElse { System.nanoTime() / 1_000_000 }
