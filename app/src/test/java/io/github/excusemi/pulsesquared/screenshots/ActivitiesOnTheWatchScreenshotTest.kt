package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.time.ZoneOffset
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutListUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutSettingsListContent
import org.avmedia.gshockapi.io.ActivityModels
import androidx.compose.ui.test.assertCountEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Set up workouts (from the Workouts tab and the Watch tab), one page: the sports on the watch with a switch each (also
 * for the ones not on the watch) and a tap that opens one's settings, the heart rate zones, and distance (phone GPS,
 * stride). The Workouts tab holds the recorded sessions only.
 */
class ActivitiesOnTheWatchScreenshotTest : ScreenshotTest() {
    /** Walking first, then Running and the interval timer; the gym workout is off. */
    private val list = WorkoutListUi(activities = listOf(2, 1, 14))

    /** The names the page shows (the H5600's four). */
    private fun name(code: Int) = str(io.github.excusemi.pulsesquared.i18n.LibraryNames.activityRes(ActivityModels.H5600, code)!!)

    private val workouts = WorkoutsUi(
        workouts = listOf(WorkoutTestData.session(sport = 1, laps = 5, samples = 90), WorkoutTestData.session(start = WorkoutTestData.START - 86_400_000, sport = 8))
            .map { WorkoutMapper.map(it, 1L).workout },
        zone = ZoneOffset.UTC,
    )

    private val page = @androidx.compose.runtime.Composable { WorkoutSettingsListContent(list, {}, {}, {}) }
    private val away = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(LocalWatchConnected provides false) { WorkoutSettingsListContent(WorkoutListUi(), {}, {}, {}) }
    }

    @Test fun onTheWatchLight() = snap("activities_on_the_watch", false, content = page)
    @Test fun onTheWatchDark() = snap("activities_on_the_watch", true, content = page)
    @Test fun awayLight() = snap("activities_on_the_watch_away", false, content = away)
    @Test fun awayDark() = snap("activities_on_the_watch_away", true, content = away)

    /** The Workouts tab has no list of the watch's workouts. */
    @Test fun theWorkoutsTabHoldsOnlyWorkouts() {
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent(workouts, WorkoutEvents()) }
        ActivityModels.offered(ActivityModels.H5600).forEach { composeRule.onNodeWithTag("workout:$it").assertDoesNotExist() }
    }

    @Test
    fun everyOfferedWorkoutHasItsRowWithASwitch() {
        composeRule.setContent { page() }
        ActivityModels.offered(ActivityModels.H5600).forEach { code ->
            composeRule.onNodeWithTag("workout:$code").performScrollTo().assertExists()
            composeRule.onNodeWithContentDescription(name(code)).assertExists()
        }
        composeRule.onNodeWithText(name(2)).assertExists()
        composeRule.onNodeWithText(str(R.string.workoutset_off_sub)).assertExists()
    }

    @Test
    fun runningAndWalkingNameTheirAutomaticSettings() {
        composeRule.setContent { page() }
        composeRule.onAllNodesWithText(str(R.string.workoutset_auto_sub)).assertCountEquals(2)
        composeRule.onAllNodesWithText(str(R.string.workoutset_one_sub)).assertCountEquals(1)
    }

    @Test
    fun aSwitchIsOneWriteAndATapOpensTheSettings() {
        val changes = mutableListOf<Pair<Int, Boolean>>()
        val opened = mutableListOf<Int>()
        composeRule.setContent { WorkoutSettingsListContent(list, {}, {}, { opened += it }, onEnable = { c, on -> changes += c to on }) }
        composeRule.onNodeWithContentDescription(name(6)).performScrollTo().performClick()
        assertEquals(listOf(6 to true), changes)
        composeRule.onNodeWithTag("workout:1").assertHasClickAction().performClick()
        assertEquals(listOf(1), opened)
    }

    /** No order arrows: the watch lists its workouts with the last used first. */
    @Test
    fun thereAreNoOrderArrows() {
        composeRule.setContent { WorkoutSettingsListContent(list, {}, {}, {}) }
        composeRule.onAllNodesWithContentDescription(str(R.string.workoutset_down)).assertCountEquals(0)
    }

    /** The catalog keeps the workouts' switches for the plugins; the page is the one the Watch tab opens. */
    @Test
    fun theCatalogCategoryIsStillThere() {
        assertEquals("activity", SettingsCatalog.ACTIVITY.id)
        assertEquals(str(R.string.workoutset_title), str("catalog_cat_activity_title"))
    }

    // The whole page as the app opens it: the zones row with the zones now, and the phone's GPS.
    private val full = @androidx.compose.runtime.Composable {
        CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.watchhealth.LocalZonesNow provides io.github.excusemi.pulsesquared.zones.HeartZones.zones(185,
            io.github.excusemi.pulsesquared.zones.MaxSource.WATCH, io.github.excusemi.pulsesquared.zones.ZoneMethod.PERCENT_MAX, null)) {
            WorkoutSettingsListContent(list.copy(phoneLocation = true), {}, {}, {}, onZones = {})
        }
    }
    @Test fun setUpLight() = snap("workouts_set_up", false, content = full)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun setUpDutch() = snap("workouts_set_up_nl", false, content = full)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun setUpDutchEnd() = snap("workouts_set_up_end_nl", false,
        before = { composeRule.onNodeWithTag("stride-reset").performScrollTo(); Unit }, content = full)
}
