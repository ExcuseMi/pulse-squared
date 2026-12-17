package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.BreathingShown
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_GUESSED_TAG
import io.github.excusemi.pulsesquared.ui.detail.DayDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.avmedia.gshockapi.model.WorkoutLap
import org.junit.Test
import org.robolectric.annotation.Config

/** Made-up data: the newest breathing exercise on Today and in a day's detail; a walk's one-minute laps; a guessed sport's note. */
@Config(qualifiers = "w360dp-h1100dp-420dpi")
class ProtocolGapsScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val day = DayRow(
        today.toString(), steps = 6420, spo2 = 97, breathingAt = "2026-11-24T07:40:00", breathingSec = 180, breathingOptimalSec = 70,
        breathingVeryGoodSec = 50, breathingGoodSec = 40,
    )
    private val ui = TodayUi(
        steps = 6420, goal = 8000, hrNow = 64, hrRest = 52, hrMin = 47, hrMax = 131, days = listOf(day),
        breathing = BreathingShown.newest(listOf(day)),
    )

    private val toBreathing = { composeRule.onNodeWithTag("today-breathing").performScrollTo(); Unit }

    @Test fun todayBreathing() {
        snap("gaps_today_breathing", false, before = toBreathing) { TodayContent(ui, today = today) }
        composeRule.onNodeWithText("3:00").assertExists()
        composeRule.onNodeWithText("Optimal 1:10, very good 0:50, good 0:40").assertExists()
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun todayBreathingDutch() =
        snap("gaps_today_breathing_nl", false, before = toBreathing) { TodayContent(ui, today = today) }

    @Test fun todayBreathingDark() = snap("gaps_today_breathing", true, before = toBreathing) { TodayContent(ui, today = today) }

    @Test fun dayDetailBreathing() {
        snap("gaps_day_breathing", false) { DayDetail(today, listOf(day), emptyList(), emptyList()) }
        composeRule.onNodeWithText("7:40 AM, 3:00 total").assertExists()
        composeRule.onNodeWithText("Optimal zone").assertExists()
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun dayDetailBreathingDutch() =
        snap("gaps_day_breathing_nl", false) { DayDetail(today, listOf(day), emptyList(), emptyList()) }

    private val minute = WorkoutLap(index = 0, atSeconds = 60, lapSeconds = 60, manual = false, distance = 0.08, pace = 750, hrAvg = 96, cadence = 110)

    private fun walk(sport: Int): WorkoutsUi {
        val batch = WorkoutMapper.map(WorkoutTestData.session(sport = sport, laps = 2).copy(minuteLaps = List(8) { minute.copy(index = it, pace = 740 + it) }), 1L)
        val laps = batch.laps.filter { it.idx < io.github.excusemi.pulsesquared.history.WorkoutLapRow.MINUTE_IDX_BASE }
        val minutes = batch.laps.filter { it.idx >= io.github.excusemi.pulsesquared.history.WorkoutLapRow.MINUTE_IDX_BASE }
            .map { it.copy(idx = it.idx - io.github.excusemi.pulsesquared.history.WorkoutLapRow.MINUTE_IDX_BASE) }
        return WorkoutsUi(workouts = listOf(batch.workout), selected = WorkoutDetail(batch.workout, laps, emptyList(), minuteLaps = minutes), zone = ZoneOffset.UTC)
    }

    private val toMinuteLaps = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ALL_MINUTE_LAPS_TAG).performScrollTo(); Unit }

    @Test fun walkMinuteLaps() {
        snap("gaps_walk_minute_laps", false, before = toMinuteLaps) { ActivitiesContent(walk(5), WorkoutEvents()) }
        // The row under the minute laps counts those only; the 2 real laps fit their card and have no such row.
        composeRule.onNodeWithText("All 8 laps per minute").assertExists()
        composeRule.onNodeWithText("All 8 laps").assertDoesNotExist()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.activities.WORKOUT_ALL_LAPS_TAG).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun walkMinuteLapsDutch() =
        snap("gaps_walk_minute_laps_nl", false, before = toMinuteLaps) { ActivitiesContent(walk(5), WorkoutEvents()) }

    @Test fun guessedSportSaysValuesMayBeOff() {
        snap("gaps_guessed_sport", false) { ActivitiesContent(walk(6), WorkoutEvents()) }
        composeRule.onNodeWithTag(WORKOUT_GUESSED_TAG).assertTextContains("Values may be off", substring = true)
    }

    /** An autumn clock-change night (Europe/Brussels), its stages in the watch's order: 8 hours passed, not 7. */
    private val autumn = io.github.excusemi.pulsesquared.history.NightRow(
        "2027-10-31", score = 80, fellAsleep = "2027-10-30T22:30:00", wokeUp = "2027-10-31T05:30:00", totalMin = 480, deepMin = 55,
        lightMin = 225, remMin = 200, awakeMin = 0, hr = 52, breathing = 14.0f, inBedMin = 480,
        stages = "2027-10-30T22:30:00,light\n2027-10-31T02:15:00,deep\n2027-10-31T02:10:00,rem",
    )

    private fun inBrussels(block: () -> Unit) {
        val saved = io.github.excusemi.pulsesquared.history.SleepTimeline.zone
        io.github.excusemi.pulsesquared.history.SleepTimeline.zone = { java.time.ZoneId.of("Europe/Brussels") }
        try { block() } finally { io.github.excusemi.pulsesquared.history.SleepTimeline.zone = saved }
    }

    @Test fun autumnNightOnTheSleepTab() = inBrussels {
        snap("gaps_sleep_autumn_night", false) { io.github.excusemi.pulsesquared.ui.sleep.SleepContent(listOf(autumn), LocalDate.of(2027, 10, 31)) }
        composeRule.onNodeWithText("Night 10:30 PM to 5:30 AM (8 h 00)").assertExists()
        val h = io.github.excusemi.pulsesquared.history.HypnogramModel.of(autumn)!!
        org.junit.Assert.assertEquals(java.time.LocalDateTime.of(2027, 10, 31, 5, 30), h.timeAt(h.endMin))
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun autumnNightOnTheSleepTabDutch() = inBrussels {
        snap("gaps_sleep_autumn_night_nl", false) { io.github.excusemi.pulsesquared.ui.sleep.SleepContent(listOf(autumn), LocalDate.of(2027, 10, 31)) }
    }
}
