package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutLapRow
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.history.WorkoutSampleRow
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.testnotification.TEST_SILENT_TAG
import io.github.excusemi.pulsesquared.testnotification.TestNotificationContent
import io.github.excusemi.pulsesquared.testnotification.TestNotificationUi
import io.github.excusemi.pulsesquared.testnotification.TestResult
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.activities.WORKOUT_CADENCE_CHART_TAG
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.detail.DayDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.Spo2Shown
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsContent
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.SILENT_WARNING_TAG
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Made-up data: a day's own step goal, strain and tolerance; blood oxygen on Today; the Nightly Recharge level; a run's
 * cadence chart and a tapped lap; the watch's silent mode on the sound page and after a test notification.
 */
@Config(qualifiers = "w360dp-h1100dp-420dpi")
class DataCoverageScreenshotTest : ScreenshotTest() {
    private companion object {
        /** The sound page as its own screenshots draw it: the width its event names fit in. */
        const val SOUND_PAGE = "w412dp-h1400dp-420dpi"
    }

    private val today = LocalDate.of(2026, 11, 24)
    private val day = DayRow(
        today.toString(), steps = 6420, stepGoal = 8000, hrRest = 52, cardioRatio = 0.9f, cardioFeedback = 2, cardioStrain = 340, cardioTolerance = 380,
    )

    // A day's detail: the goal it had with the share reached, strain and tolerance.
    @Test fun dayDetail() {
        snap("coverage_day_detail", false) { DayDetail(today, listOf(day), emptyList(), emptyList()) }
        composeRule.onNodeWithText("8,000 (80%)").assertExists()
        composeRule.onNodeWithText(str(R.string.cardio_strain)).assertExists()
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun dayDetailDutch() =
        snap("coverage_day_detail_nl", false) { DayDetail(today, listOf(day), emptyList(), emptyList()) }

    // Today's heart card: the cardio load with strain and tolerance, blood oxygen of this morning.
    private val ui = TodayUi(steps = 6420, goal = 8000, hrNow = 64, hrRest = 52, hrMin = 47, hrMax = 131, days = listOf(day),
        spo2 = Spo2Shown(97, LocalDateTime.of(2026, 11, 24, 7, 15)))
    private val toHeart = { composeRule.onNodeWithTag("today-spo2", useUnmergedTree = true).performScrollTo(); Unit }

    @Test fun todayHeart() {
        snap("coverage_today_heart", false, before = toHeart) { TodayContent(ui, today = today, layout = io.github.excusemi.pulsesquared.ui.today.TestLayouts.BIG) }
        composeRule.onNodeWithText("97%").assertExists()
        composeRule.onNodeWithTag("today-cardio-loads", useUnmergedTree = true).assertExists()
    }

    @Test fun todayHeartDark() = snap("coverage_today_heart", true, before = toHeart) { TodayContent(ui, today = today) }
    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun todayHeartDutch() =
        snap("coverage_today_heart_nl", false, before = toHeart) { TodayContent(ui, today = today) }

    /** A reading of yesterday evening (within 24 hours) says so; none: no row. */
    @Test fun todaySpo2Yesterday() {
        snap("coverage_today_spo2_yesterday", false, before = toHeart) {
            TodayContent(ui.copy(spo2 = Spo2Shown(95, LocalDateTime.of(2026, 11, 23, 22, 40))), today = today)
        }
        composeRule.onNodeWithText("yesterday", substring = true).assertExists()
    }

    // The Sleep tab: the watch's verdict, without its level byte.
    private val night = NightRow("2026-11-24", score = 78, fellAsleep = "2026-11-23T23:10:00", wokeUp = "2026-11-24T07:00:00", totalMin = 450,
        rechargeStatus = 5, rechargeLevel = 62, ansCharge = 2.4f, ansFeedback = 4, hrv = 41, hrvBaseline = 38)
    private val toVerdict = { composeRule.onNodeWithTag("sleep-verdict").performScrollTo(); Unit }

    @Test fun sleepRechargeLevel() {
        snap("coverage_sleep_recharge", false, before = toVerdict) { SleepContent(listOf(night), today) }
        // The level byte is not shown: its meaning is not known.
        composeRule.onNodeWithText("night recovery").assertExists()
        composeRule.onNodeWithText("level 62", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun sleepRechargeLevelDutch() =
        snap("coverage_sleep_recharge_nl", false, before = toVerdict) { SleepContent(listOf(night), today) }

    // A run with cadence per sample and laps with their other values; the second lap tapped.
    private val run = WorkoutRow(WorkoutTestData.START, 1, "Running", totalSec = 1500, distance = 4.5, avgPace = 333, hrAvg = 150, hrMax = 172,
        cadenceAvg = 170, cadenceMax = 184, bestPace = 301)
    private val samples = List(50) { i ->
        WorkoutSampleRow(WorkoutTestData.START, 1, i, elapsedSec = i * 30, pace = 320 + (i % 7) * 4, hr = 140 + (i % 10) * 2, cadence = 164 + (i % 9) * 2,
            totalDistance = i * 0.09)
    }
    private val laps = (0 until 4).map { i ->
        WorkoutLapRow(WorkoutTestData.START, 1, i, lapSec = 360, distance = 1.0, pace = 330 + i * 3, hrAvg = 148 + i, hrMax = 160 + i, hrMin = 132 + i,
            ascent = 4 + i, descent = 3, cadence = 168 + i)
    }
    private val workout = WorkoutsUi(workouts = listOf(run), selected = WorkoutDetail(run, laps, samples), zone = ZoneOffset.UTC)

    @Test fun runCadence() = snap("coverage_run_cadence", false, before = {
        composeRule.onNodeWithTag(WORKOUT_CADENCE_CHART_TAG).performScrollTo()
    }) { ActivitiesContent(workout, WorkoutEvents()) }

    @Test fun runLap() {
        snap("coverage_run_lap", false, before = {
            composeRule.onNodeWithTag("workout-lap-1").performScrollTo().performClick()
            composeRule.onNodeWithTag("workout-lap-more", useUnmergedTree = true).performScrollTo()
        }) { ActivitiesContent(workout, WorkoutEvents()) }
        composeRule.onNodeWithTag("workout-lap-more", useUnmergedTree = true).assertTextContains("max 161 bpm, min 133 bpm, 169 spm, ascent 5 m, descent 3 m")
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun runLapDutch() =
        snap("coverage_run_lap_nl", false, before = {
            composeRule.onNodeWithTag("workout-lap-1").performScrollTo().performClick()
            composeRule.onNodeWithTag("workout-lap-more", useUnmergedTree = true).performScrollTo()
        }) { ActivitiesContent(workout, WorkoutEvents()) }

    // The watch's sound page: the silent mode help; beep and vibration off for notifications: the warning.
    private val words = listOf("off", "custom_per_event", "on")
    private fun cat(mode: Int) = CategoryUi(SettingsCatalog.NOTIFICATIONS,
        SaverState(shown = mapOf("notification_sound_mode" to words[mode], "notification_vibration_mode" to words[mode], "notification_pattern" to "pattern_b")),
        TestCaps.H5600_PLAIN, connected = true)

    @Test @Config(qualifiers = SOUND_PAGE) fun soundPageSilentHelp() {
        snap("coverage_silent_help", false) {
            NotificationSettingsContent(NotificationSettingsUi(sounds = NotificationSoundCodec.Setting(2, 2, 0x7FFF, 0x7FFF, 2)), cat(2))
        }
        composeRule.onNodeWithText(str(R.string.silent_mode_help) + " " + str(R.string.silent_mode_app)).assertExists()
        composeRule.onNodeWithTag(SILENT_WARNING_TAG).assertDoesNotExist()
    }

    /** Notifications (event 1) with neither beep nor vibration: the warning under the alerts. */
    private val bothOff = NotificationSettingsUi(sounds = NotificationSoundCodec.Setting(NotificationSoundCodec.CUSTOM, NotificationSoundCodec.CUSTOM, 0x7FFD, 0x7FFD, 2))

    @Test @Config(qualifiers = SOUND_PAGE) fun soundPageSilentWarning() {
        snap("coverage_silent_warning", false) { NotificationSettingsContent(bothOff, cat(NotificationSoundCodec.CUSTOM)) }
        composeRule.onNodeWithTag(SILENT_WARNING_TAG).assertExists()
    }

    @Test @Config(qualifiers = "nl-$SOUND_PAGE") fun soundPageSilentWarningDutch() =
        snap("coverage_silent_warning_nl", false) { NotificationSettingsContent(bothOff, cat(NotificationSoundCodec.CUSTOM)) }

    // The test notification, sent: where to look when nothing was heard.
    @Test fun testNotificationSent() {
        snap("coverage_test_sent", false) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                TestNotificationContent(TestNotificationUi(connected = true, supported = true, result = TestResult.Sent))
            }
        }
        composeRule.onNodeWithTag(TEST_SILENT_TAG).assertExists()
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun testNotificationSentDutch() =
        snap("coverage_test_sent_nl", false) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                TestNotificationContent(TestNotificationUi(connected = true, supported = true, result = TestResult.Sent))
            }
        }

    // A breathing length of 1 min, which the app no longer offers (2 to 20): on the watch, and kept in a routine.
    private val breathingOne = mapOf<String, Any>("step_goal" to 8000, "monthly_run_km" to 100, "monthly_run_hours" to 10, "breathing_minutes" to 1)
    private val breathingTitle get() = str(R.string.catalog_set_breathing_minutes_title)

    @Test fun breathingOneOnTheWatch() {
        var picked: Pair<String, Any>? = null
        snap("coverage_breathing_unlisted", false, before = {
            composeRule.onNodeWithTag("setting:$breathingTitle", useUnmergedTree = true).performScrollTo()
        }) {
            io.github.excusemi.pulsesquared.ui.catalog.CategoryContent(
                CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = breathingOne, confirmed = breathingOne), TestCaps.H5600_PLAIN, connected = true),
                onChange = { id, v -> picked = id to v },
            )
        }
        composeRule.onNodeWithText("1 min", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(str(R.string.choice_not_between, 2, 20), useUnmergedTree = true).assertExists()
        // A pick from the list replaces it.
        composeRule.onNodeWithTag("setting:$breathingTitle").performClick()
        composeRule.onNodeWithText("5 min").performScrollTo().performClick()
        org.junit.Assert.assertEquals("breathing_minutes" to 5, picked)
    }

    @Test fun breathingOneInARoutine() {
        var raw = "1"
        val s = SettingsCatalog.find("breathing_minutes")!!
        snap("coverage_breathing_routine", false) {
            io.github.excusemi.pulsesquared.ui.design.SwFrame { io.github.excusemi.pulsesquared.ui.routines.SettingValueRow(s, "1", { raw = it }) }
        }
        composeRule.onNodeWithText("1 min", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(str(R.string.choice_not_between, 2, 20), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("setting:$breathingTitle").performClick()
        composeRule.onNodeWithText("5 min").performScrollTo().performClick()
        org.junit.Assert.assertEquals("5", raw)
    }

    @Test @Config(qualifiers = "nl-w360dp-h1100dp-420dpi") fun breathingOneInARoutineDutch() =
        snap("coverage_breathing_routine_nl", false) {
            io.github.excusemi.pulsesquared.ui.design.SwFrame {
                io.github.excusemi.pulsesquared.ui.routines.SettingValueRow(SettingsCatalog.find("breathing_minutes")!!, "1", {})
            }
        }
}
