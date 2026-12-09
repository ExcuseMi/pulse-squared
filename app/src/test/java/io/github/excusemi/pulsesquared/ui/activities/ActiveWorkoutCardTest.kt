package io.github.excusemi.pulsesquared.ui.activities

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.history.RoutePoint
import io.github.excusemi.pulsesquared.runlocation.LiveWorkout
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** The live card on Workouts: waiting, running with its numbers, paused, gone; its info dialog. The sketch stands in for the map. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ActiveWorkoutCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val start = 1_000_000L
    private val points = List(10) { RoutePoint(51.0 + it * 0.0003, -30.0) }
    private val running = LiveWorkout.Session("w1", start, meters = 1234, stretches = listOf(points), current = points.last(),
        recent = List(30) { start + 600_000L - 29_000L + it * 1_000L to 3.0 })

    private fun show(s: LiveWorkout.Session?, now: Long = start + 605_000L, onOpen: (() -> Unit)? = null, powerSaving: Boolean = false, onTurnOff: () -> Unit = {}) = rule.setContent {
        PulseSquaredTheme {
            io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes {
                ActivitiesContent(WorkoutsUi(loaded = true), WorkoutEvents(), live = s?.let { it to now }, onOpenLive = onOpen,
                    powerSaving = powerSaving, onTurnOffPowerSaving = onTurnOff)
            }
        }
    }

    @Test fun runningShowsMapTimeDistanceAndPace() {
        show(running)
        rule.onNodeWithTag(ACTIVE_WORKOUT_TAG).assertExists()
        rule.onNodeWithTag(ACTIVE_WORKOUT_MAP_TAG).assertExists()
        rule.onNodeWithText("10:05", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("1.23", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("pace", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Waiting for GPS").assertDoesNotExist()
        rule.onNodeWithText("Paused").assertDoesNotExist()
    }

    @Test fun waitingForGpsHasNoMapAndNoPace() {
        show(LiveWorkout.Session("w1", start))
        rule.onNodeWithText("Waiting for GPS").assertExists()
        rule.onNodeWithTag(ACTIVE_WORKOUT_MAP_TAG).assertDoesNotExist()
        rule.onNodeWithText("pace", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun pausedSaysSoAndHidesPace() {
        show(running.copy(paused = true, pausedAtMs = start + 300_000L))
        rule.onNodeWithText("Paused").assertExists()
        rule.onNodeWithText("5:00", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("pace", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun noSessionNoCard() {
        show(null)
        rule.onNodeWithTag(ACTIVE_WORKOUT_TAG).assertDoesNotExist()
    }

    @Test fun theInfoIconExplainsWhereTheNumbersComeFrom() {
        show(running)
        rule.onNodeWithText("This is measured by the phone", substring = true).assertDoesNotExist()
        rule.onNodeWithTag(ACTIVE_WORKOUT_INFO_TAG).performClick()
        rule.onNodeWithText("About the active workout").assertExists()
        rule.onNodeWithText("This is measured by the phone, not the watch. The watch's own numbers, like heart rate, come in when the workout is saved.").assertExists()
    }

    @Test fun aTapOnTheCardOpensTheLivePage() {
        var opened = 0
        show(running, onOpen = { opened++ })
        rule.onNodeWithText("10:05", useUnmergedTree = true).performClick()
        assertEquals(1, opened)
    }

    @Test fun theLiveViewGivesThePluginTheRouteSoFarAndThePosition() {
        val v = liveView(running.copy(stretches = listOf(points.take(3), emptyList(), points.drop(5))))
        assertTrue(v.live)
        assertEquals(listOf(3, 5), v.phoneRoute.map { it.size })
        assertEquals(points.last().lat, v.current!!.latitude, 1e-9)
    }

    @Test fun withWorkoutRoutesOffTheCardHasNoMap() {
        rule.setContent {
            PulseSquaredTheme {
                io.github.excusemi.pulsesquared.testutil.WithWorkoutRoutes(on = false) {
                    ActivitiesContent(WorkoutsUi(loaded = true), WorkoutEvents(), live = running to start + 605_000L)
                }
            }
        }
        rule.onNodeWithTag(ACTIVE_WORKOUT_TAG).assertExists()
        rule.onNodeWithTag(ACTIVE_WORKOUT_MAP_TAG).assertDoesNotExist()
        rule.onNodeWithText("1.23", useUnmergedTree = true).assertExists()
    }

    @Test fun fastIsSpeedSlowIsPace() {
        val fast = running.copy(recent = List(30) { start + 600_000L - 29_000L + it * 1_000L to 8.0 })
        assertEquals("28.8" to "km/h", ActiveWorkoutText.of(fast, start + 600_000L, miles = false, Locale.US).pace)
        assertEquals("5:33" to "min/km", ActiveWorkoutText.of(running, start + 600_000L, miles = false, Locale.US).pace)
        assertNull(ActiveWorkoutText.of(running, start + 700_000L, miles = false, Locale.US).pace)
    }

    @Test fun powerSavingShowsALineWithTurnOff() {
        var turnedOff = 0
        show(running, powerSaving = true, onTurnOff = { turnedOff++ })
        rule.onNodeWithText("Power saving is on: GPS may stop with the screen off").assertExists()
        rule.onNodeWithText("Turn off").performClick()
        assertEquals(1, turnedOff)
    }

    @Test fun noPowerSavingNoLine() {
        show(running)
        rule.onNodeWithTag(ACTIVE_WORKOUT_POWER_TAG).assertDoesNotExist()
    }

    @Test fun theStartQuestionOffersTurnOffKeepRunningAndNotNow() {
        val asked = mutableListOf<String>()
        rule.setContent {
            PulseSquaredTheme {
                GpsPowerDialog(io.github.excusemi.pulsesquared.runlocation.GpsPower.Check(true, null, true),
                    onTurnOff = { asked += "off" }, onKeepRunning = { asked += "keep" }, onNotNow = { asked += "no" })
            }
        }
        rule.onNodeWithText("Power saving is on").assertExists()
        rule.onNodeWithText("GPS may stop with the screen off during your workout.").assertExists()
        rule.onNodeWithText("Turn off").performClick()
        rule.onNodeWithText("Keep GPS running").performClick()
        rule.onNodeWithText("Not now").performClick()
        assertEquals(listOf("off", "keep", "no"), asked)
    }

    @Test fun batteryOptimisationAloneAsksOnlyToKeepRunning() {
        rule.setContent {
            PulseSquaredTheme { GpsPowerDialog(io.github.excusemi.pulsesquared.runlocation.GpsPower.Check(false, null, true), {}, {}, {}) }
        }
        rule.onNodeWithText("Battery optimisation is on").assertExists()
        rule.onNodeWithText("Keep GPS running").assertExists()
        rule.onNodeWithText("Turn off").assertDoesNotExist()
    }

    @Test fun aRefusedStartAsksForLocationAllTheTime() {
        var opened = 0
        rule.setContent { PulseSquaredTheme { GpsLocationDialog(onOpen = { opened++ }, onNotNow = {}) } }
        rule.onNodeWithText("Allow location all the time").assertExists()
        rule.onNodeWithText("In Location, choose Allow all the time.").assertExists()
        rule.onNodeWithText("Open settings").performClick()
        assertEquals(1, opened)
    }
}
