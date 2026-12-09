package io.github.excusemi.pulsesquared.ui.activities

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.history.RoutePoint
import io.github.excusemi.pulsesquared.runlocation.Fix
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.runlocation.PhoneDistance
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The full screen live page: its map and numbers, waiting and paused, the info dialog, following, the screen kept on, back when the session ends. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ActiveWorkoutPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val start = 1_000_000L
    private val points = List(10) { RoutePoint(51.0 + it * 0.0003, -30.0) }
    private val running = LiveWorkout.Session("w1", start, meters = 1234, stretches = listOf(points), current = points.last(),
        recent = List(30) { start + 600_000L - 29_000L + it * 1_000L to 3.0 })

    @After fun tearDown() = LiveWorkout.resetForTest()

    /** The sketch for the map, with a stand-in for a drag ("pan") that stops the following. */
    private val map: @androidx.compose.runtime.Composable (io.github.excusemi.pulsesquared.plugin.workoutroutes.LiveRoute, Boolean, () -> Unit, androidx.compose.ui.Modifier) -> Unit = { r, follow, panned, m ->
        Box(m) {
            r.drawn()?.let { io.github.excusemi.pulsesquared.plugin.workoutroutes.RouteSketch(it, m) }
            Text(if (follow) "following" else "free")
            TextButton(onClick = panned) { Text("pan") }
        }
    }

    private fun show(s: LiveWorkout.Session, now: Long = start + 605_000L) = rule.setContent {
        PulseSquaredTheme { io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes(live = map) { ActiveWorkoutPage(s, now, miles = false, onBack = {}) } }
    }

    @Test fun runningShowsTheMapAndTheNumbers() {
        show(running)
        rule.onNodeWithTag(ACTIVE_WORKOUT_PAGE_MAP_TAG).assertExists()
        rule.onNodeWithText("Active workout").assertExists()
        rule.onNodeWithText("10:05", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("1.23", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("pace", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Waiting for GPS").assertDoesNotExist()
        rule.onNodeWithText("Paused").assertDoesNotExist()
    }

    @Test fun waitingForGpsHasNoMap() {
        show(LiveWorkout.Session("w1", start))
        rule.onNodeWithText("Waiting for GPS").assertExists()
        rule.onNodeWithTag(ACTIVE_WORKOUT_PAGE_MAP_TAG).assertDoesNotExist()
        rule.onNodeWithText("pace", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun pausedSaysSoAndHidesPace() {
        show(running.copy(paused = true, pausedAtMs = start + 300_000L))
        rule.onNodeWithText("Paused").assertExists()
        rule.onNodeWithText("5:00", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("pace", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theInfoIconOpensTheSameDialog() {
        show(running)
        rule.onNodeWithTag(ACTIVE_WORKOUT_INFO_TAG).performClick()
        rule.onNodeWithText("About the active workout").assertExists()
        rule.onNodeWithText("This is measured by the phone, not the watch.", substring = true).assertExists()
    }

    @Test fun aDragStopsFollowingAndTheButtonBringsItBack() {
        show(running)
        rule.onNodeWithText("following").assertExists()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.plugin.workoutroutes.LIVE_FOLLOW_TAG).assertDoesNotExist()
        rule.onNodeWithText("pan").performClick()
        rule.onNodeWithText("free").assertExists()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.plugin.workoutroutes.LIVE_FOLLOW_TAG).performClick()
        rule.onNodeWithText("following").assertExists()
        rule.onNodeWithTag(io.github.excusemi.pulsesquared.plugin.workoutroutes.LIVE_FOLLOW_TAG).assertDoesNotExist()
    }

    @Test fun theRouteKeepsTheScreenOnAndGoesBackWhenTheSessionEnds() {
        var now = start + 10_000L
        LiveWorkout.clock = { now }
        val state = PhoneDistance.State(PhoneDistance.Phase.RUNNING, "w1", startedAtMs = start)
        LiveWorkout.onState(state)
        LiveWorkout.onPosition(Fix(now, 51.0, -30.0, 5f), true)
        var backs = 0
        rule.setContent {
            PulseSquaredTheme { io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes(live = map) { ActiveWorkoutRoute(onBack = { backs++ }) } }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(ACTIVE_WORKOUT_PAGE_MAP_TAG).assertExists()
        assertTrue("the screen stays on", rule.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).let { c ->
            generateSequence(listOf(c)) { vs -> vs.flatMap { v -> (v as? android.view.ViewGroup)?.let { g -> List(g.childCount, g::getChildAt) }.orEmpty() }.takeIf { it.isNotEmpty() } }
                .flatten().any { it.keepScreenOn }
        })
        assertEquals(0, backs)
        rule.runOnUiThread { LiveWorkout.onState(state.copy(phase = PhoneDistance.Phase.IDLE)) }
        rule.waitForIdle()
        assertEquals(1, backs)
    }

    @Test fun theRouteGoesBackWhenNoSessionRuns() {
        var backs = 0
        rule.setContent { PulseSquaredTheme { ActiveWorkoutRoute(onBack = { backs++ }) } }
        rule.waitForIdle()
        assertEquals(1, backs)
    }
}
