package io.github.excusemi.pulsesquared.ui.activities

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabNav
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.runlocation.Fix
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.runlocation.PhoneDistance
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The active workout's bar over the main screens: there while a phone GPS workout runs (on a tab, a sub-page, an
 * app-wide page), gone without one and on the live page itself; Paused and Waiting for GPS; a tap opens the live page
 * in Workouts. The real host ([MainTabsHost]) with a stand-in for each page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ActiveWorkoutBannerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val start = 1_000_000L
    private val running = PhoneDistance.State(PhoneDistance.Phase.RUNNING, "w1", startedAtMs = start, meters = 2150)
    private lateinit var nav: TabNav

    @Before fun setUp() { LiveWorkout.resetForTest(); LiveWorkout.clock = { start + 754_000L } }
    @After fun tearDown() = LiveWorkout.resetForTest()

    private fun host() {
        rule.setContent {
            PulseSquaredTheme {
                MainTabsHost(mainTabs()) { p, n -> nav = n; Text("page ${p.tab}:${p.screen.route}") }
            }
        }
        rule.waitForIdle()
    }

    private fun runs() {
        LiveWorkout.onState(running)
        LiveWorkout.onPosition(Fix(start + 1_000L, 51.0, -30.0, 5f), true)
    }

    private fun onUi(block: () -> Unit) { rule.runOnUiThread(block); rule.waitForIdle() }

    @Test fun noSessionNoBar() {
        host()
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).assertDoesNotExist()
    }

    @Test fun aRunningSessionShowsTimeAndDistanceOnEveryPageAndGoesWhenItEnds() {
        runs()
        host()
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).assertExists()
        rule.onNodeWithText("Active workout").assertExists()
        rule.onNodeWithText("12:34, 2.15 km").assertExists()
        onUi { nav.open(Screens.Battery.route) }
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).assertExists()
        onUi { nav.open(Screens.Settings.route) }
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).assertExists()
        LiveWorkout.onState(PhoneDistance.State())
        rule.waitForIdle()
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).assertDoesNotExist()
    }

    @Test fun pausedAndWaiting() {
        LiveWorkout.onState(running)
        host()
        rule.onNodeWithText("Waiting for GPS").assertExists()
        LiveWorkout.onState(running.copy(phase = PhoneDistance.Phase.SUSPENDED))
        rule.mainClock.advanceTimeBy(2_500L)
        rule.waitForIdle()
        rule.onNodeWithText("Paused, 12:34").assertExists()
    }

    @Test fun aTapOpensTheLivePageInWorkoutsWhereTheBarIsNotShown() {
        runs()
        host()
        onUi { nav.open(Screens.Battery.route) }
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("page ${Screens.Activities.route}:${Screens.LiveWorkout.route}").assertExists()
        assertEquals(Screens.Activities.route, nav.currentTab)
        rule.onNodeWithTag(ACTIVE_WORKOUT_BANNER_TAG).assertDoesNotExist()
    }
}
