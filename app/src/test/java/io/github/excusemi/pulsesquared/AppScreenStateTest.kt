package io.github.excusemi.pulsesquared

import io.github.excusemi.pulsesquared.session.ConnectionButton
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.ui.health.resolveDistanceKm
import org.avmedia.gshockapi.model.StepCounterData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppScreenStateTest {
    private fun screenFor(state: SessionState) = AppScreenState.navigationFor(state)

    private fun ready(
        entry: EntryReason,
        button: ConnectionButton = ConnectionButton.NORMAL,
        runningActions: Boolean = false
    ) = SessionState(
        phase = SessionPhase.Ready(entry),
        button = button,
        isRunningActions = runningActions
    )

    @Test
    fun startsOnInitialScreen() {
        assertEquals(AppScreen.INITIAL, screenFor(SessionState()).screen)
    }

    @Test
    fun connectingStaysOnPreConnectionScreen() {
        val state = SessionState(phase = SessionPhase.Connecting)
        assertEquals(AppScreen.PRE_CONNECTION, screenFor(state).screen)
    }

    @Test
    fun readySessionOpensTheScreenForItsEntryReason() {
        assertEquals(AppScreen.MAIN_NAVIGATION, screenFor(ready(EntryReason.NORMAL)).screen)
        assertEquals(AppScreen.CONTENT_SELECTOR, screenFor(ready(EntryReason.CONTENT_SELECTOR)).screen)
        assertEquals(AppScreen.RUN_ACTIONS, screenFor(ready(EntryReason.RUN_ACTIONS)).screen)
    }

    @Test
    fun runningActionsShowsRunActionsScreenThenReturnsToEntryScreen() {
        val running = ready(EntryReason.CONTENT_SELECTOR, ConnectionButton.ALWAYS_CONNECTED, runningActions = true)
        assertEquals(AppScreen.RUN_ACTIONS, screenFor(running).screen)

        assertEquals(
            AppScreen.CONTENT_SELECTOR,
            screenFor(running.copy(isRunningActions = false)).screen
        )
    }

    @Test
    fun connectionEndingNormallyReturnsToInitialScreen() {
        val state = SessionState(
            phase = SessionPhase.Closed("Watch Disconnected"),
            button = ConnectionButton.NORMAL
        )
        assertEquals(AppScreen.INITIAL, screenFor(state).screen)
    }

    @Test
    fun failedAttemptStaysOnPreConnectionScreen() {
        val state = SessionState(phase = SessionPhase.Closed("Connection Failed"))
        assertEquals(AppScreen.PRE_CONNECTION, screenFor(state).screen)
        assertNull(screenFor(state).errorMessage)
    }

    @Test
    fun errorGoesToPreConnectionScreenAndRetainsMessage() {
        val state = SessionState(
            phase = SessionPhase.Closed("Connection failed", isError = true),
            button = ConnectionButton.NORMAL
        )

        assertEquals(AppScreen.PRE_CONNECTION, screenFor(state).screen)
        assertEquals("Connection failed", screenFor(state).errorMessage)
    }

    @Test
    fun blankErrorReasonHasNoMessage() {
        val state = SessionState(phase = SessionPhase.Closed("", isError = true))
        assertNull(screenFor(state).errorMessage)
    }

    @Test
    fun entryReasonFollowsTheConnectionButton() {
        assertEquals(EntryReason.NORMAL, EntryReason.forButton(ConnectionButton.NORMAL))
        assertEquals(EntryReason.RUN_ACTIONS, EntryReason.forButton(ConnectionButton.FROM_ACTION))
        assertEquals(EntryReason.RUN_ACTIONS, EntryReason.forButton(ConnectionButton.AUTOMATIC_SYNC))
        assertEquals(EntryReason.CONTENT_SELECTOR, EntryReason.forButton(ConnectionButton.FIND))
        assertEquals(EntryReason.BACKGROUND, EntryReason.forButton(ConnectionButton.ALWAYS_CONNECTED))
    }

    @Test
    fun rejectsImplausibleWatchDistanceForCurrentSteps() {
        val stepData = StepCounterData(
            hourlySteps = emptyList(),
            dailyHistory = emptyList(),
            currentDaySteps = 5306,
            distanceMeters = 1900,
        )

        val actual = resolveDistanceKm(stepData, strideMeters = 0.76f)
        val expected = (5306f * 0.76f) / 1000f

        assertEquals(expected, actual, 0.05f)
    }

    @Test
    fun alwaysConnectedConnectionStaysOnTheInitialScreen() {
        assertEquals(AppScreen.INITIAL, screenFor(ready(EntryReason.BACKGROUND)).screen)
        assertEquals(
            AppScreen.INITIAL,
            AppScreenState.navigationFor(ready(EntryReason.BACKGROUND), appInForeground = false).screen
        )
    }

    @Test
    fun alwaysConnectedConnectionWithTheAppInFrontStaysOnTheFirstPageUntilOpenOnConnectLatches() {
        val state = ready(EntryReason.BACKGROUND, ConnectionButton.ALWAYS_CONNECTED)
        assertEquals(AppScreen.INITIAL, AppScreenState.navigationFor(state, appInForeground = true).screen)
    }

    @Test
    fun foregroundDoesNotChangeOtherScreens() {
        assertEquals(AppScreen.RUN_ACTIONS, AppScreenState.navigationFor(ready(EntryReason.RUN_ACTIONS), appInForeground = true).screen)
        assertEquals(AppScreen.INITIAL, AppScreenState.navigationFor(SessionState(), appInForeground = true).screen)
        val running = ready(EntryReason.BACKGROUND, ConnectionButton.ALWAYS_CONNECTED, runningActions = true)
        assertEquals(AppScreen.RUN_ACTIONS, AppScreenState.navigationFor(running, appInForeground = true).screen)
    }
}

/**
 * The Devices page is the landing page; a tap on a watch card opens that watch's screens, and they stay open on its
 * stored data whatever the connection does (the app is master), until the top-bar chip goes back to the Devices page.
 */
class OpenedWatchScreenStateTest {
    private val nav = { s: SessionState, opened: Boolean -> AppScreenState.navigationFor(s, watchOpened = opened).screen }

    /**
     * emu476: after an update the tabs showed by the session alone (no watch opened); the watch away ended it and the
     * app fell back to the watch list without tabs. The main screens shown by a ready session keep its watch opened.
     */
    @Test
    fun mainScreensShownByTheSessionKeepItsWatchOpened() {
        val a = "D5:74:52:8C:E2:D3"
        val main = AppScreen.MAIN_NAVIGATION
        fun step(screen: AppScreen = main, inFront: Boolean = true, opened: String? = null, pinned: String? = null, shown: String? = a,
            pinnedActive: Boolean = true, others: Boolean = false) = AppScreenState.pinStep(screen, inFront, opened, pinned, shown, pinnedActive, others)
        assertEquals(AppScreenState.Companion.Pin.Open(a), step())
        assertEquals("a watch already opened stays", AppScreenState.Companion.Pin.Keep, step(opened = "AA:BB"))
        assertEquals("the watch list: nothing opened", AppScreenState.Companion.Pin.Keep, step(screen = AppScreen.INITIAL))
        assertEquals(AppScreenState.Companion.Pin.Keep, step(screen = AppScreen.WATCH_LIST))
        assertEquals("a button's own screen", AppScreenState.Companion.Pin.Keep, step(screen = AppScreen.RUN_ACTIONS))
        assertEquals("no ready watch (a plugin page)", AppScreenState.Companion.Pin.Keep, step(shown = null))
        // Once opened, a drop keeps the tabs (navigationFor with an opened watch).
        assertEquals(AppScreen.MAIN_NAVIGATION, nav(SessionState(phase = SessionPhase.Closed("Watch disconnected")), true))
    }

    /** Review: never in the background (a reconnect behind Home opens nothing). */
    @Test
    fun theAutoOpenNeverPinsInTheBackground() {
        assertEquals(AppScreenState.Companion.Pin.Keep,
            AppScreenState.pinStep(AppScreen.MAIN_NAVIGATION, false, null, null, "D5:74:52:8C:E2:D3", false, false))
    }

    /** Review: watch A pinned and gone, watch B connected: A is let go, so the focus moves to B. */
    @Test
    fun aPinnedWatchWhoseSessionClosedGivesWayToAnotherConnectedWatch() {
        val a = "D5:74:52:8C:E2:D3"
        assertEquals(AppScreenState.Companion.Pin.Release, AppScreenState.pinStep(AppScreen.MAIN_NAVIGATION, true, a, a, null, false, true))
        assertEquals("no other watch: A stays opened", AppScreenState.Companion.Pin.Keep, AppScreenState.pinStep(AppScreen.MAIN_NAVIGATION, true, a, a, null, false, false))
        assertEquals("A still active: stays", AppScreenState.Companion.Pin.Keep, AppScreenState.pinStep(AppScreen.MAIN_NAVIGATION, true, a, a, a, true, true))
        assertEquals("opened by the person: never let go here", AppScreenState.Companion.Pin.Keep, AppScreenState.pinStep(AppScreen.MAIN_NAVIGATION, true, a, null, null, false, true))
    }

    @Test
    fun withoutAnOpenedWatchTheAppLandsOnTheDevicesPage() {
        assertEquals(AppScreen.INITIAL, nav(SessionState(), false))
        assertEquals(AppScreen.INITIAL, nav(SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND)), false))
    }

    @Test
    fun anOpenedWatchShowsItsScreensConnectedOrNot() {
        assertEquals(AppScreen.MAIN_NAVIGATION, nav(SessionState(), true))
        assertEquals(AppScreen.MAIN_NAVIGATION, nav(SessionState(phase = SessionPhase.Connecting), true))
        assertEquals(AppScreen.MAIN_NAVIGATION, nav(SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND)), true))
        assertEquals(AppScreen.MAIN_NAVIGATION, nav(SessionState(phase = SessionPhase.Closed("Watch disconnected")), true))
        assertEquals(AppScreen.MAIN_NAVIGATION, nav(SessionState(phase = SessionPhase.Closed("Connection failed", isError = true)), true))
    }

    @Test
    fun theDevicesPageAndButtonFlowsStillWin() {
        assertEquals(AppScreen.WATCH_LIST, AppScreenState.navigationFor(SessionState(), watchListOpen = true, watchOpened = true).screen)
        assertEquals(AppScreen.RUN_ACTIONS, nav(SessionState(phase = SessionPhase.Ready(EntryReason.RUN_ACTIONS)), true))
    }
}

class HaScreenStateTest {
    private val ready = SessionState(
        phase = SessionPhase.Ready(EntryReason.NORMAL),
        button = ConnectionButton.ALWAYS_CONNECTED
    )

    /** A plugin's screen is a page of the main screens (inside its tab): they stay whatever the watch does. */
    @Test
    fun homeAssistantScreenStaysWhateverTheWatchDoes() {
        val closed = ready.copy(phase = SessionPhase.Closed("Watch disconnected"))
        assertEquals(AppScreen.MAIN_NAVIGATION, AppScreenState.navigationFor(ready, pluginOpen = true).screen)
        assertEquals(AppScreen.MAIN_NAVIGATION, AppScreenState.navigationFor(closed, pluginOpen = true).screen)
        assertEquals(AppScreen.MAIN_NAVIGATION, AppScreenState.navigationFor(SessionState(), pluginOpen = true).screen)
        assertEquals(AppScreen.MAIN_NAVIGATION, AppScreenState.navigationFor(ready, pluginOpen = false).screen)
    }
}
