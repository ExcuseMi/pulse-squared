package io.github.excusemi.pulsesquared

import io.github.excusemi.pulsesquared.session.BackgroundConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.utils.AppForeground
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.plugins.ui.PluginScreenState
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.session.KeepConnected
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.WatchList
import io.github.excusemi.pulsesquared.session.OpenedWatch
import javax.inject.Inject
import javax.inject.Singleton

enum class AppScreen {
    INITIAL,
    PRE_CONNECTION,
    CONTENT_SELECTOR,
    MAIN_NAVIGATION,
    RUN_ACTIONS,
    ERROR,

    /** The find-phone screen of the content selector (its button). */
    FIND_PHONE,

    /** The watch list opened from the connected screens: shown whatever the watch connection does, until left. */
    WATCH_LIST
}

data class AppNavigationState(
    val screen: AppScreen = AppScreen.INITIAL,
    val errorMessage: String? = null
)

/**
 * The screen to show, derived entirely from the watch [SessionState]. Nothing navigates imperatively:
 * the Session decides where the app is, and this maps it to a screen.
 */
@Singleton
class AppScreenState @Inject constructor(
    sessionManager: SessionManager,
    pluginScreenState: PluginScreenState,
    @ApplicationContext appContext: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val state: StateFlow<AppNavigationState> =
        combine(
            sessionManager.sessionState, pluginScreenState.open, AppForeground.inFront, WatchList.open, OpenedWatch.address
        ) { session, plugin, inFront, listOpen, opened ->
            navigationFor(session, plugin != null, inFront, listOpen, opened != null)
        }
            .distinctUntilChanged()
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                navigationFor(
                    sessionManager.sessionState.value, pluginScreenState.open.value != null, AppForeground.inFront.value,
                    WatchList.open.value, OpenedWatch.address.value != null
                )
            )

    init {
        // An always-connected watch that connects, or is connected, while the app is in front on the first
        // page opens the main screen when its "Open when the watch connects" switch is on, or when the
        // person tapped its name. Otherwise the app stays where it is (sync and HA run unchanged).
        scope.launch {
            combine(
                sessionManager.sessionState, AppForeground.inFront, pluginScreenState.open, OpenOnConnect.waiting,
                WatchList.open
            ) { session, inFront, plugin, waiting, listOpen ->
                OpenOnConnect.shouldOpen(session, inFront, plugin == null && !listOpen, waiting)
            }.collect { latch ->
                if (latch) sessionManager.activeSession?.let {
                    OpenOnConnect.consumed(it.state.value.watch.address)
                    it.enterMainNavigation()
                }
            }
        }
    }

    init {
        // A waited watch that opened its screens by itself (a button connection) is no longer waited for.
        scope.launch {
            combine(sessionManager.sessionState, OpenOnConnect.waiting) { session, waiting -> session to waiting }
                .collect { (session, waiting) ->
                    val phase = session.phase
                    if (phase is SessionPhase.Ready && phase.entryReason != EntryReason.BACKGROUND &&
                        OpenOnConnect.sameAddress(waiting, session.watch.address)
                    ) OpenOnConnect.consumed(session.watch.address)
                }
        }
    }

    companion object {
        internal fun navigationFor(
            session: SessionState,
            pluginOpen: Boolean = false,
            appInForeground: Boolean = false,
            watchListOpen: Boolean = false,
            /** A watch card was tapped: its screens show on its stored data until the chip goes back to the Devices page. */
            watchOpened: Boolean = false,
        ): AppNavigationState {
            val base = sessionScreen(session, pluginOpen, watchListOpen)
            return if (watchOpened && base.screen in setOf(AppScreen.INITIAL, AppScreen.PRE_CONNECTION, AppScreen.ERROR)) {
                base.copy(screen = AppScreen.MAIN_NAVIGATION)
            } else base
        }

        private fun sessionScreen(session: SessionState, pluginOpen: Boolean, watchListOpen: Boolean): AppNavigationState =
            if (watchListOpen) AppNavigationState(AppScreen.WATCH_LIST)
            // A plugin's screen is a page of the main screens: they stay whatever the watch connection does.
            else if (pluginOpen) AppNavigationState(AppScreen.MAIN_NAVIGATION)
            else when (val phase = session.phase) {
                SessionPhase.Disconnected -> AppNavigationState(AppScreen.INITIAL)

                // The pre-connection screen shows the connection progress.
                SessionPhase.Connecting -> AppNavigationState(
                    if (BackgroundConnection.active) AppScreen.INITIAL else AppScreen.PRE_CONNECTION
                )

                is SessionPhase.Ready -> AppNavigationState(
                    when {
                        session.isRunningActions -> AppScreen.RUN_ACTIONS
                        else -> when (phase.entryReason) {
                            EntryReason.NORMAL -> AppScreen.MAIN_NAVIGATION
                            EntryReason.CONTENT_SELECTOR -> AppScreen.CONTENT_SELECTOR
                            EntryReason.RUN_ACTIONS -> AppScreen.RUN_ACTIONS
                            // Stays on the first page; see OpenOnConnect for when it moves on.
                            EntryReason.BACKGROUND -> AppScreen.INITIAL
                        }
                    }
                )

                // A connection that ended normally returns to the start screen, which re-checks for
                // paired watches. A failed attempt or an error stays on the pre-connection screen.
                is SessionPhase.Closed -> when {
                    // A background connection never changes the screen, and its refusals are not errors
                    BackgroundConnection.active -> AppNavigationState(AppScreen.INITIAL)
                    else -> AppNavigationState(
                        screen = if (!phase.isError && session.button != null) {
                            AppScreen.INITIAL
                        } else {
                            AppScreen.PRE_CONNECTION
                        },
                        errorMessage = phase.reason.takeIf { phase.isError && it.isNotBlank() }
                    )
                }
            }
    }
}