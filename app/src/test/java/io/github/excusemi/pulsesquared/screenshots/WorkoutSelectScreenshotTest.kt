package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import io.github.excusemi.pulsesquared.history.UploadSite
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSelection
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.history.WorkoutUploads
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.WORKOUTS_CLOSE_SELECTION_TAG
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ROW_TAG
import io.github.excusemi.pulsesquared.ui.health.history.UploadNote
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * All workouts in selection mode (three chosen, marks of earlier saves on the rows), the action sheet for 27
 * (with Strava's 25 at a time note) and the note after a save. A long press starts selection mode, a tap adds.
 */
class WorkoutSelectScreenshotTest : ScreenshotTest() {
    private val start = WorkoutTestData.START
    private val names = listOf("Running" to 1, "Walking" to 5, "Biking" to 8, "Trail Running" to 4, "Pool Swimming" to 9, "Hiking" to 12)
    private val workouts = List(30) { i ->
        val (name, sport) = names[i % names.size]
        WorkoutRow(start - i * 86_400_000L, sport, name, endMs = start - i * 86_400_000L + 2_700_000, totalSec = 2700, distance = 5.0 + i % 4,
            kcal = 420, hrAvg = 140 + i % 10, hrMax = 172)
    }
    private val saved = mapOf(
        UploadSite.STRAVA to workouts.drop(3).take(4).map(WorkoutUploads::key).toSet(),
        UploadSite.GARMIN to workouts.drop(4).take(1).map(WorkoutUploads::key).toSet(),
    )
    private val three = setOf(0, 1, 2).map { WorkoutUploads.key(workouts[it]) }.toSet()
    private fun ui(selection: Set<String>?) = WorkoutsUi(workouts = workouts, zone = ZoneOffset.UTC, nowMs = start, selection = selection, saved = saved,
        page = io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage.ALL)

    @Test fun selectingLight() = snap("workouts_selecting", false) { ActivitiesContent(ui(three), WorkoutEvents()) }
    @Test fun selectingDark() = snap("workouts_selecting", true) { ActivitiesContent(ui(three), WorkoutEvents()) }
    @Test @Config(qualifiers = "+nl") fun selectingDutch() = snap("workouts_selecting_nl", false) { ActivitiesContent(ui(three), WorkoutEvents()) }

    @Test fun listWithMarksLight() = snap("workouts_saved_marks", false) { ActivitiesContent(ui(null), WorkoutEvents()) }

    private val many = workouts.take(27).map(WorkoutUploads::key).toSet()

    private fun screen(name: String, dark: Boolean, content: @Composable () -> Unit) {
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface { content() } } }
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}.png")
    }

    @Test fun sheetLight() = screen("workouts_action_sheet", false) { ActivitiesContent(ui(many), WorkoutEvents(), actionSheet = true) }
    @Test fun sheetDark() = screen("workouts_action_sheet", true) { ActivitiesContent(ui(many), WorkoutEvents(), actionSheet = true) }
    @Test @Config(qualifiers = "+nl") fun sheetDutch() = screen("workouts_action_sheet_nl", false) { ActivitiesContent(ui(many), WorkoutEvents(), actionSheet = true) }

    private val note = UploadNote(UploadSite.STRAVA, 27, "Download/Pulse Squared/Strava 2026-12-06 1430")
    @Test fun noteLight() = screen("workouts_saved_note", false) { ActivitiesContent(ui(null).copy(uploadNote = note), WorkoutEvents()) }
    @Test fun noteDark() = screen("workouts_saved_note", true) { ActivitiesContent(ui(null).copy(uploadNote = note), WorkoutEvents()) }
    @Test @Config(qualifiers = "+nl") fun noteDutch() = screen("workouts_saved_note_nl", false) { ActivitiesContent(ui(null).copy(uploadNote = note), WorkoutEvents()) }

    /** A long press starts with that workout, a tap adds another, close leaves selection mode. */
    @Test fun longPressThenTapThenClose() {
        composeRule.setContent {
            var u by remember { mutableStateOf(ui(null)) }
            PulseSquaredTheme {
                ActivitiesContent(u, WorkoutEvents(
                    onStartSelection = { w -> u = u.copy(selection = WorkoutSelection.start(w)) },
                    onToggle = { w -> u = u.copy(selection = u.selection?.let { WorkoutSelection.toggle(it, w) }) },
                    onCloseSelection = { u = u.copy(selection = null) },
                    onSelect = { error("opened in selection mode") },
                ))
                lastUi = u
            }
        }
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[0])).performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(setOf(WorkoutUploads.key(workouts[0])), lastUi?.selection)
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[1])).performClick()
        composeRule.waitForIdle()
        assertEquals(setOf(0, 1).map { WorkoutUploads.key(workouts[it]) }.toSet(), lastUi?.selection)
        composeRule.onNodeWithTag(WORKOUTS_CLOSE_SELECTION_TAG).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(null, lastUi?.selection)
    }

    private var lastUi: WorkoutsUi? = null

    /** While choosing, each row is a checkbox to accessibility: chosen ones On and selected, the others Off. */
    @Test fun rowsSayTheirCheckedState() {
        composeRule.setContent { PulseSquaredTheme { ActivitiesContent(ui(three), WorkoutEvents()) } }
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[0]))
            .assert(androidx.compose.ui.test.isOn()).assert(androidx.compose.ui.test.isSelected())
            .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Checkbox))
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[3]))
            .assert(androidx.compose.ui.test.isOff()).assert(androidx.compose.ui.test.isNotSelected())
    }

    @Test fun rowsWithoutSelectionHaveNoCheckedState() {
        composeRule.setContent { PulseSquaredTheme { ActivitiesContent(ui(null), WorkoutEvents()) } }
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[0]))
            .assert(androidx.compose.ui.test.SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState))
    }

    // The newest a run with heart rate samples: the tab's first card draws its line.
    private val runBatch = io.github.excusemi.pulsesquared.history.WorkoutMapper.map(io.github.excusemi.pulsesquared.history.WorkoutTestData.session(sport = 1, laps = 5, samples = 90), 1L)
    private val tab get() = WorkoutsUi(workouts = listOf(runBatch.workout) + workouts.drop(1), zone = ZoneOffset.UTC, nowMs = start, saved = saved,
        last = io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail(runBatch.workout, runBatch.laps, runBatch.samples))

    @Test fun tabLight() = snap("workouts_tab", false) { ActivitiesContent(tab, WorkoutEvents(), onSettings = {}) }
    @Test fun tabDark() = snap("workouts_tab", true) { ActivitiesContent(tab, WorkoutEvents(), onSettings = {}) }
    @Test @Config(qualifiers = "+nl") fun tabDutch() = snap("workouts_tab_nl", false) { ActivitiesContent(tab, WorkoutEvents(), onSettings = {}) }
    /** The tab's end (Earlier, All workouts, Set up workouts): scrolled, so the last workout's card is under the title. */
    @Test @Config(qualifiers = "+nl") fun tabEndDutch() = snap("workouts_tab_end_nl", false, before = {
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUTS_SETTINGS_TAG).performScrollTo(); Unit }) { ActivitiesContent(tab, WorkoutEvents(), onSettings = {}) }
    @Test @Config(qualifiers = "+nl") fun overviewDutch() = snap("workouts_overview_nl", false) {
        ActivitiesContent(tab.copy(page = io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage.OVERVIEW), WorkoutEvents()) }

    /** The tab: the newest workout in its card, five more, All workouts; no 30-row list. */
    @Test fun theTabShowsTheLastAndFiveMore() {
        var page: io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage? = null
        composeRule.setContent { PulseSquaredTheme { ActivitiesContent(tab, WorkoutEvents(onPage = { page = it }), onSettings = {}) } }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUTS_LAST_TAG).assertExists()
        (1..5).forEach { composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[it])).assertExists() }
        composeRule.onNodeWithTag(WORKOUT_ROW_TAG + WorkoutUploads.key(workouts[6])).assertDoesNotExist()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUTS_ALL_TAG).performScrollTo().performClick()
        assertEquals(io.github.excusemi.pulsesquared.ui.health.history.WorkoutsPage.ALL, page)
    }

    @Test fun theMonthCountsThisMonthOnly() {
        val now = java.time.ZonedDateTime.of(2026, 12, 7, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val day = 86_400_000L
        val list = listOf(now - day, now - 3 * day, now - 10 * day).map { WorkoutRow(it, 1, "Running", distance = 5.0) }
        assertEquals(io.github.excusemi.pulsesquared.ui.activities.WorkoutMonth(2, 10.0, java.time.YearMonth.of(2026, 12), true),
            io.github.excusemi.pulsesquared.ui.activities.WorkoutMonth.of(list, now, ZoneOffset.UTC))
    }

    /** No workouts yet this month: the row counts the last workout's month, by name, never "none" under a workout. */
    @Test fun anEmptyMonthShowsTheLastWorkoutsMonth() {
        val now = java.time.ZonedDateTime.of(2026, 12, 8, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val day = 86_400_000L
        val list = listOf(now - 16 * day, now - 18 * day, now - 40 * day).map { WorkoutRow(it, 1, "Running", distance = 5.0) }
        val month = io.github.excusemi.pulsesquared.ui.activities.WorkoutMonth.of(list, now, ZoneOffset.UTC)
        assertEquals(io.github.excusemi.pulsesquared.ui.activities.WorkoutMonth(2, 10.0, java.time.YearMonth.of(2026, 11), false), month)
        assertEquals("November", month.name(java.util.Locale.ENGLISH, now, ZoneOffset.UTC))
        assertEquals("November", month.name(java.util.Locale.forLanguageTag("nl"), now, ZoneOffset.UTC))
        val jan = java.time.ZonedDateTime.of(2027, 1, 2, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals("November 2026", io.github.excusemi.pulsesquared.ui.activities.WorkoutMonth.of(list, jan, ZoneOffset.UTC).name(java.util.Locale.ENGLISH, jan, ZoneOffset.UTC))
    }

    /** The tab in a month without workouts yet: the row shows the last workout's month (NL). */
    @Test @Config(qualifiers = "+nl") fun tabEmptyMonthDutch() = snap("workouts_tab_empty_month_nl", false) {
        ActivitiesContent(tab.copy(nowMs = start + 40 * 86_400_000L), WorkoutEvents(), onSettings = {}) }
}
