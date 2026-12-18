package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.excusemi.pulsesquared.history.UploadSite
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSelection
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.history.WorkoutUploads
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.WORKOUTS_SELECT_LIST_TAG
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ROW_TAG
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Selection mode lists every workout, not the first 100 (review 12-18 slice 13 L3): a workout past 100, chosen by
 * "Select not yet saved", is on the list ticked and can be unticked there.
 */
class WorkoutSelectAllTest : ScreenshotTest() {
    private val start = WorkoutTestData.START
    private val workouts = List(150) { i ->
        WorkoutRow(start - i * 86_400_000L, 1, "Running", endMs = start - i * 86_400_000L + 1_800_000, totalSec = 1800, distance = 5.0, kcal = 300)
    }

    @Test fun aWorkoutPastTheFirstHundredIsShownTickedAndCanBeUnticked() {
        val last = workouts.last()
        val key = WorkoutUploads.key(last)
        var final: WorkoutsUi? = null
        composeRule.setContent {
            var u by remember {
                mutableStateOf(WorkoutsUi(workouts = workouts, zone = ZoneOffset.UTC, nowMs = start, page = WorkoutsPage.ALL,
                    selection = WorkoutSelection.addNotSaved(emptySet(), workouts, emptySet())))
            }
            PulseSquaredTheme {
                ActivitiesContent(u, WorkoutEvents(onToggle = { w -> u = u.copy(selection = u.selection?.let { WorkoutSelection.toggle(it, w) }) }))
            }
            final = u
        }
        assertEquals(150, final?.selection?.size)
        composeRule.onNodeWithTag(WORKOUTS_SELECT_LIST_TAG).performScrollToNode(hasTestTag(WORKOUT_ROW_TAG + key))
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + key).assert(isOn()).performClick()
        composeRule.waitForIdle()
        assertEquals(149, final?.selection?.size)
        assertEquals(false, final?.selection?.contains(key))
        // Only the rows on screen are composed.
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[0])).assertDoesNotExist()
    }

    @Test fun manyWorkoutsLight() = snap("workouts_selecting_all", false) {
        ActivitiesContent(WorkoutsUi(workouts = workouts, zone = ZoneOffset.UTC, nowMs = start, page = WorkoutsPage.ALL,
            selection = setOf(WorkoutUploads.key(workouts[1]))), WorkoutEvents())
    }

    @Test fun manyWorkoutsDark() = snap("workouts_selecting_all", true) {
        ActivitiesContent(WorkoutsUi(workouts = workouts, zone = ZoneOffset.UTC, nowMs = start, page = WorkoutsPage.ALL,
            selection = setOf(WorkoutUploads.key(workouts[1]))), WorkoutEvents())
    }

    /** A long press on workout 140 opens the list on it, not at the top. */
    @Test fun opensOnTheFirstChosenWorkout() {
        val key = WorkoutUploads.key(workouts[140])
        composeRule.setContent {
            PulseSquaredTheme {
                ActivitiesContent(WorkoutsUi(workouts = workouts, zone = ZoneOffset.UTC, nowMs = start, page = WorkoutsPage.ALL,
                    selection = setOf(key)), WorkoutEvents())
            }
        }
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + key).assertIsDisplayed().assert(isOn())
    }
}
