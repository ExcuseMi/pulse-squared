package io.github.excusemi.pulsesquared.session

enum class EntryReason {
    NORMAL,
    CONTENT_SELECTOR,
    RUN_ACTIONS,
    /** An always-connected watch connected by itself. The app stays on the initial screen. */
    BACKGROUND;

    companion object {
        /**
         * Where a connection opens: the Time screen for a normal connection, the run-actions screen
         * for connections started to run actions, and the content selector for the rest.
         */
        fun forButton(button: ConnectionButton): EntryReason = when (button) {
            ConnectionButton.NORMAL -> NORMAL
            ConnectionButton.ALWAYS_CONNECTED -> BACKGROUND
            ConnectionButton.FROM_ACTION, ConnectionButton.AUTOMATIC_SYNC -> RUN_ACTIONS
            ConnectionButton.FIND -> CONTENT_SELECTOR
        }
    }
}

sealed interface SessionPhase {
    data object Disconnected : SessionPhase
    data object Connecting : SessionPhase
    /** [entryReason] is the screen the connection is on; see [Session.enterMainNavigation]. */
    data class Ready(val entryReason: EntryReason = EntryReason.NORMAL) : SessionPhase
    /**
     * [isError] marks a failure the user should be told about; [reason] may then be blank. [cause]: what failed, for the
     * App log only (an exception's message or class), blank when not known.
     */
    data class Closed(val reason: String = "", val isError: Boolean = false, val cause: String = "") : SessionPhase
}

/**
 * The Bluetooth link of an always-connected watch while the session is Ready. The watch drops it by design (about
 * every 45 s): [RECONNECTING] keeps the screen and the session data and waits; [LOST] is the normal disconnected
 * state after the wait ran out, still on the same screen.
 */
enum class LinkState { UP, RECONNECTING, LOST }

data class WatchSnapshot(
    val name: String = "",
    val address: String = "",
    val model: String = ""
)

data class SessionState(
    val phase: SessionPhase = SessionPhase.Disconnected,
    /** Null until the session is Ready. Kept after the session closes. */
    val button: ConnectionButton? = null,
    val watch: WatchSnapshot = WatchSnapshot(),
    /**
     * True once the BLE link is up and the watch has reported its name and address
     * ("ConnectionSetupComplete"). Per-connection data can be loaded from then on.
     */
    val isSetupComplete: Boolean = false,
    /**
     * The watch's setup of the current link is done ([LinkSetup.done], or the wait for it ran out). False from the start
     * of each link of the session until then, and while the link is away. A page's read waits for it ([readsReady]),
     * so it never goes out in front of the setup. Memory only.
     */
    val watchSetUp: Boolean = true,
    /** True while actions requested by an always-connected watch are running. */
    val isRunningActions: Boolean = false,
    val pendingSaves: Set<ComponentId> = emptySet(),
    val link: LinkState = LinkState.UP,
    /**
     * True once the link has been away longer than [Session.LINK_BAR_AFTER_MS]: only then the screen shows it (Reconnecting in the header, later the Watch disconnected bar). The watch
     * ends the link after every transfer and is back within seconds; that drop shows nothing.
     */
    val linkBarShown: Boolean = false,
    /**
     * How often the watch was judged gone on this session ([LinkState.LOST], or back only after the window while the
     * phone slept), and when the last time was ([System.currentTimeMillis]): the watch's disconnected event ([LinkEvents]).
     */
    val lost: Int = 0,
    val lostAt: Long = 0L,
    /** Who started the connection; fixed when the session is Ready. */
    val cause: ConnectionCause = ConnectionCause.USER
) {
    val isAlwaysConnected: Boolean get() = button == ConnectionButton.ALWAYS_CONNECTED
    /** The watch with "Keep connected in background" ([KeepConnected]): its link stays up across drops and inactivity. */
    val keepsLink: Boolean get() = KeepConnected.holds(watch.address)

    /** The link as the screen shows it: [LinkState.UP] (nothing) until the watch has been away long enough. */
    val shownLink: LinkState get() = if (link != LinkState.UP && linkBarShown) link else LinkState.UP

    /** A page may read now: the session is Ready, the link is up and the watch's setup of it is done ([watchSetUp]). */
    val readsReady: Boolean get() = phase is SessionPhase.Ready && link == LinkState.UP && watchSetUp

    fun isPendingSave(component: ComponentId): Boolean = component in pendingSaves
    fun hasPendingSaves(): Boolean = pendingSaves.isNotEmpty()
}
