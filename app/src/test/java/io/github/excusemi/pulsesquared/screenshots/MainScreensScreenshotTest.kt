package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Outcome
import io.github.excusemi.pulsesquared.events.OutcomeStatus
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.avmedia.gshockapi.model.HeartRateSlot
import org.junit.Test
import org.robolectric.annotation.Config

/** The main screens of the redesign, light and dark: Today, Activities (list and one workout), Sleep, Device, Recent, the bottom bar. */
class MainScreensScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val now = System.currentTimeMillis()

    private val slots = (0 until 600).map { i ->
        val t = today.atStartOfDay().plusMinutes(i * 2L)
        HeartRateSlot(t, (58 + 18 * kotlin.math.sin(i / 40.0) + if (i in 300..330) 45 else 0).toInt())
    }
    private val days = (0 until 30).map { b ->
        val d = today.minusDays(b.toLong())
        // Walking, running and still kept on every day; cycle and other only on the last days (older days have the rest as other).
        val walk = 1800 + (b * 937) % 3600
        val run = if (b % 5 == 2) 900 else 0
        val cycle = 300 + (b * 311) % 1500
        val other = 400 + (b * 173) % 700
        DayRow(d.toString(), steps = if (b == 4) null else 4000 + (b * 1373) % 7000, hrRest = 52 + b % 6, hrMax = 120 + (b * 7) % 40,
            activeMin = if (b == 9) null else (walk + run + cycle + other) / 60, walkSec = if (b == 9) null else walk, runSec = if (b == 9) null else run,
            cycleSec = if (b in 1..3) cycle else null, otherSec = if (b in 1..3) other else null)
    }
    // A made-up day's activity, in the form the watch reads it.
    private val dayActivity = io.github.excusemi.pulsesquared.ui.today.DayActivity.of(3900, 0, 420, 600, 4920)
    private val nights = (1 until 30).map { b ->
        val d = today.minusDays(b.toLong() - 1)
        val start = d.minusDays(1).atTime(23, 10 + b % 30)
        val stages = listOf(0 to "light", 25 to "deep", 80 to "light", 150 to "rem", 175 to "light", 260 to "deep", 300 to "awake", 305 to "light", 380 to "rem", 420 to "light")
            .joinToString("\n") { (m, s) -> "${start.plusMinutes(m.toLong())},$s" }
        val end = 452 - b % 50
        // Totals that fit the timeline (a night whose timeline does not fit is shown without its hypnogram).
        NightRow(d.toString(), score = 70 + b % 20, fellAsleep = start.toString(), wokeUp = start.plusMinutes(end.toLong()).toString(),
            totalMin = end - 5, deepMin = 95, lightMin = 255 + end - 420, remMin = 65, awakeMin = 5, hr = 54, breathing = 14.2f, stages = stages)
    }
    private val workouts = listOf(
        WorkoutTestData.session(sport = 1, laps = 5, samples = 90),
        WorkoutTestData.session(start = WorkoutTestData.START - 2 * 86_400_000, sport = 8, kcal = null, distance = null),
        WorkoutTestData.session(start = WorkoutTestData.START - 5 * 86_400_000, sport = 11, hrAvg = null, distance = null),
    ).map { WorkoutMapper.map(it, 1L) }
    private val ha = Actor.plugin("home_assistant", "Home Assistant", null)

    private fun ev(ago: Long, kind: EventKind, actor: Actor, fields: Map<String, EventField>, outcome: Outcome? = null, reason: String? = null) =
        Event("r$ago", kind, actor, now - ago, "UTC", watch = "w", outcome = outcome, reason = reason, fields = fields)

    private val recent = listOf(
        ev(60_000, EventKind.PHONE_NOTIFICATION_RECEIVED, Actor.phone(), mapOf(EventText.APP to EventField("Signal"), EventText.ROUTED to EventField(EventText.SENT))),
        ev(300_000, EventKind.WATCH_VALUES_CHANGED, Actor.watch("w"), RecentWords.readFields(emptyMap(),
            mapOf("health.steps_today" to 6420, "health.sleep_total_min" to 388, "health.sleep_score" to 54, "watch.battery" to 83))),
        ev(600_000, EventKind.WATCH_HEALTH_READ_DONE, Actor.app("Health"), mapOf(
            EventText.STEPS_TODAY to EventField(6420L), EventText.STEPS_ADDED to EventField(1240L), EventText.NIGHT_DATE to EventField("2026-11-24"),
            EventText.NIGHT_MINUTES to EventField(388L), EventText.NIGHT_SCORE to EventField(54L))),
        ev(3_600_000, EventKind.WATCH_SETTING_CHANGE_DONE, ha, RecentWords.settingFields(mapOf("light_duration" to "long")), reason = "User went outside"),
        ev(3_700_000, EventKind.WATCH_SETTING_CHANGE_DONE, ha, RecentWords.settingFields(
            mapOf("step_goal" to 8000, "bedtime" to "23:00", "wake_time" to "07:00", "hr_measurement" to "always"))),
        ev(3_800_000, EventKind.WATCH_SETTING_CHANGE_FAILED, ha, RecentWords.settingFields(mapOf("light_duration" to "long")),
            Outcome(OutcomeStatus.FAILED, "TIMEOUT", "the watch did not answer in time")),
        ev(7_200_000, EventKind.WATCH_CONNECTION_CHANGED, Actor.watch("w"), mapOf(EventText.CONNECTED to EventField(true))),
        ev(86_400_000, EventKind.PLUGIN_ERROR_RECEIVED, Actor.plugin("trmnl", "TRMNL", null), mapOf(EventText.MESSAGE to EventField("Server not reachable"))),
    )
    // Today per hour to 20:00, and 30 days before it for the usual steps per hour.
    private val todaySteps = listOf(0, 0, 0, 0, 0, 0, 0, 310, 820, 540, 380, 460, 1180, 640, 300, 280, 520, 610, 240, 140)
    private val hourRows = todaySteps.mapIndexed { h, st -> io.github.excusemi.pulsesquared.history.HourRow(today.toString(), h, steps = st) } +
        (1..30).flatMap { b -> (7..22).map { h -> io.github.excusemi.pulsesquared.history.HourRow(today.minusDays(b.toLong()).toString(), h, steps = 200 + (h * 131 + b * 47) % 600) } }
    private val dayline = io.github.excusemi.pulsesquared.ui.today.DayTimelineModel.of(today, today.atTime(20, 0), emptyList(), null, hourRows, slots, emptyList(),
        listOf(java.time.LocalTime.of(10, 50), java.time.LocalTime.of(15, 30)))
    private val todayUi = TodayUi(
        steps = 6420, goal = 8000, distanceKm = 4.7f, kcal = 312, activeMin = 48, hrNow = 64, hrRest = 52, hrMin = 47, hrMax = 131,
        slots = slots, battery = 83, lastNight = nights.first(), lastWorkout = workouts.first().workout, days = days,
        activity = dayActivity, hours = hourRows, dayline = dayline,
    )
    // The steps card's active time is the watch's too: the same as the day's.
    private val todayDayUi = todayUi.copy(activeMin = 90)
    private val toDay = { composeRule.onNodeWithTag("today-day").performScrollTo(); Unit }
    // The trends at the bottom of Today: steps with the average line, heart, and the active time per day.
    private val toCompare = {
        composeRule.onNodeWithTag("today-trend-activity").performScrollTo()
        Unit
    }
    private val toMore = {
        composeRule.onNodeWithTag("today-more").performScrollTo()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today-more").performScrollTo()
        Unit
    }
    private val wo = WorkoutsUi(workouts = workouts.map { it.workout }, zone = ZoneOffset.UTC)


    private val alarm = io.github.excusemi.pulsesquared.ui.today.TodayAlarm(today.plusDays(1).atTime(8, 0).atZone(ZoneOffset.UTC), today = today)
    private val holidayAlarm = io.github.excusemi.pulsesquared.ui.today.TodayAlarm(today.plusDays(4).atTime(8, 0).atZone(ZoneOffset.UTC),
        io.github.excusemi.pulsesquared.notifications.Holiday(today.minusDays(2), today.plusDays(3)), today)
    private val face = io.github.excusemi.pulsesquared.ui.today.TodayFace("custom", "steps")
    @Test fun todayLight() = snap("main_today", false) { TodayContent(todayUi, today = today, alarm = alarm, face = face) }
    @Test fun todayDark() = snap("main_today", true) { TodayContent(todayUi, today = today, alarm = alarm, face = face) }
    // A narrow phone at a large font: the chips keep only their icons rather than push the title onto two lines.
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f) fun todayChipsNarrow() = snap("main_today_chips_narrow", false) { TodayContent(todayUi, today = today, alarm = alarm, face = face) }
    @Test fun todayMoreLight() = snap("main_today_more", false, before = toMore) { TodayContent(todayUi, today = today) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun todayHolidayDutch() = snap("main_today_holiday_nl", false) { TodayContent(todayUi, today = today, alarm = holidayAlarm) }
    @Test fun todayNoAlarmLight() = snap("main_today_no_alarm", false) { TodayContent(todayUi, today = today, alarm = io.github.excusemi.pulsesquared.ui.today.TodayAlarm(null, today = today)) }
    @Test fun todayDayLight() = snap("main_today_day", false, before = toDay) { TodayContent(todayDayUi, today = today) }
    @Test fun todayDayDark() = snap("main_today_day", true, before = toDay) { TodayContent(todayDayUi, today = today) }
    @Test fun todayTrendsLight() = snap("main_today_trends", false, before = toCompare) { TodayContent(todayDayUi, today = today) }
    @Test fun todayTrendsDark() = snap("main_today_trends", true, before = toCompare) { TodayContent(todayDayUi, today = today) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun todayDayDutchNarrow() = snap("main_today_day_nl_360", false, before = toDay) { TodayContent(todayDayUi, today = today) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun todayDayDutchNarrowDark() = snap("main_today_day_nl_360", true, before = toDay) { TodayContent(todayDayUi, today = today) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun todayTrendsDutchNarrow() = snap("main_today_trends_nl_360", true, before = toCompare) { TodayContent(todayDayUi, today = today) }
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f) fun todayTrendsLarge() = snap("main_today_trends_large", false, before = toCompare) { TodayContent(todayDayUi, today = today) }
    // The cards' four states: fresh; fresh and read again (only a thin line, values in the normal ink); stale and read
    // (the line and the stale ink); stale after a read that failed (the stale ink, no line).
    private val todayReadingUi = todayUi.copy(refreshing = true, readingLifeLog = true)
    private val todayStaleReadingUi = todayReadingUi.copy(stale = true)
    private val todayStaleUi = todayUi.copy(stale = true, backgroundLine = "10:17:05 FAILED")
    @Test fun todayReadingLight() = snap("main_today_reading", false) { TodayContent(todayReadingUi, today = today, alarm = alarm, face = face) }
    @Test fun todayReadingDark() = snap("main_today_reading", true) { TodayContent(todayReadingUi, today = today, alarm = alarm, face = face) }
    @Test fun todayStaleReadingLight() = snap("main_today_stale_reading", false) { TodayContent(todayStaleReadingUi, today = today, alarm = alarm, face = face) }
    @Test fun todayStaleReadingDark() = snap("main_today_stale_reading", true) { TodayContent(todayStaleReadingUi, today = today, alarm = alarm, face = face) }
    @Test fun todayStaleLight() = snap("main_today_stale", false) { TodayContent(todayStaleUi, today = today, alarm = alarm, face = face) }
    @Test fun todayStaleDark() = snap("main_today_stale", true) { TodayContent(todayStaleUi, today = today, alarm = alarm, face = face) }

    @Test @Config(qualifiers = "+nl") fun todayStaleReadingDutch() = snap("main_today_stale_reading_nl", false) { TodayContent(todayStaleReadingUi, today = today, alarm = alarm, face = face) }
    @Test @Config(qualifiers = "+nl") fun todayReadingDutch() = snap("main_today_reading_nl", false) { TodayContent(todayReadingUi, today = today, alarm = alarm, face = face) }

    @Test fun staleNumbersHaveTheClockFreshOnesNone() {
        composeRule.setContent { TodayContent(todayStaleReadingUi, today = today) }
        org.junit.Assert.assertEquals(2, composeRule.onAllNodesWithTag("stale-mark", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun freshNumbersHaveNoClock() {
        composeRule.setContent { TodayContent(todayReadingUi, today = today) }
        org.junit.Assert.assertEquals(0, composeRule.onAllNodesWithTag("stale-mark", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun aReadOfFreshValuesShowsOnlyTheLine() {
        composeRule.setContent { TodayContent(todayReadingUi, today = today) }
        org.junit.Assert.assertEquals(2, composeRule.onAllNodesWithTag("card-reading").fetchSemanticsNodes().size)
        org.junit.Assert.assertEquals(0, composeRule.onAllNodesWithTag("stale", useUnmergedTree = true).fetchSemanticsNodes().size)
        org.junit.Assert.assertEquals(0, composeRule.onAllNodesWithText(str(io.github.excusemi.pulsesquared.R.string.today_reading_heart)).fetchSemanticsNodes().size)
    }

    @Test fun staleValuesAfterAFailedReadHaveNoLine() {
        composeRule.setContent { TodayContent(todayStaleUi, today = today) }
        org.junit.Assert.assertEquals(0, composeRule.onAllNodesWithTag("card-reading").fetchSemanticsNodes().size)
        org.junit.Assert.assertEquals(2, composeRule.onAllNodesWithTag("stale", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
    @Test fun todayEmptyLight() = snap("main_today_empty", false) { TodayContent(TodayUi(backgroundLine = "10:17:05 FAILED", refreshing = true), today = today) }
    @Test fun todayEmptyDark() = snap("main_today_empty", true) { TodayContent(TodayUi(backgroundLine = "10:17:05 FAILED", refreshing = true), today = today) }
    @Test fun activitiesLight() = snap("main_activities", false) { ActivitiesContent(wo, WorkoutEvents()) }
    @Test fun activitiesDark() = snap("main_activities", true) { ActivitiesContent(wo, WorkoutEvents()) }
    @Test fun workoutLight() = snap("main_workout", false) { ActivitiesContent(wo.copy(selected = WorkoutDetail(workouts[0].workout, workouts[0].laps, workouts[0].samples)), WorkoutEvents()) }
    @Test fun workoutDark() = snap("main_workout", true) { ActivitiesContent(wo.copy(selected = WorkoutDetail(workouts[0].workout, workouts[0].laps, workouts[0].samples)), WorkoutEvents()) }
    @Test fun sleepLight() = snap("main_sleep", false) { SleepContent(nights, today) }
    @Test fun sleepDark() = snap("main_sleep", true) { SleepContent(nights, today) }
    @Test fun deviceLight() = snap("main_device", false) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3), button = io.github.excusemi.pulsesquared.ui.device.WatchButtonUi(listOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring))) }
    @Test fun deviceDark() = snap("main_device", true) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3), button = io.github.excusemi.pulsesquared.ui.device.WatchButtonUi(listOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring))) }
    @Test @Config(qualifiers = "+nl") fun deviceDutch() = snap("main_device_nl", false) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3), button = io.github.excusemi.pulsesquared.ui.device.WatchButtonUi(listOf(io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Ring))) }
    // The background-read banner in full at phone width (it was cut to one line: "Laatste lezing ... wordt o...").
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun todayBannerDutch() = snap("main_today_banner_nl", false) { TodayContent(TodayUi(backgroundLine = "10:17:05 FAILED"), today = today) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi", fontScale = 1.3f) fun todayBannerDutchLarge() = snap("main_today_banner_nl_large", false) { TodayContent(TodayUi(backgroundLine = "10:17:05 FAILED"), today = today) }
    @Test @Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f) fun todayBannerLarge() = snap("main_today_banner_large", false) { TodayContent(TodayUi(backgroundLine = "10:17:05 BUSY"), today = today) }
    @Test @Config(qualifiers = "+nl") fun todayDutch() = snap("main_today_nl", false) { TodayContent(todayUi, today = today) }
    @Test fun deviceDropsLight() = snap("main_device_drops", false) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3), drops = 3) }
    @Test fun deviceDropsDark() = snap("main_device_drops", true) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3), drops = 3) }
    // The texts in the run's language (a Dutch run has no English "Open the manual").
    private fun text(id: Int, vararg args: Any) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id, *args)
    private val openAbout = { Unit } // About this watch is always shown
    private val toAbout = { openAbout(); composeRule.onNodeWithText(text(io.github.excusemi.pulsesquared.R.string.device_open_manual)).performScrollTo(); Unit }
    private val toAboutKnown = { openAbout(); composeRule.onNodeWithText(text(io.github.excusemi.pulsesquared.R.string.device_manual_module, "3586")).performScrollTo(); Unit }
    @Test fun deviceAboutLight() = snap("main_device_about", false, before = toAboutKnown) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3)) }
    @Test fun deviceAboutDark() = snap("main_device_about", true, before = toAboutKnown) { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), latest = recent.take(3)) }
    @Test fun deviceAboutUnknownLight() = snap("main_device_about_unknown", false, before = toAbout) { DeviceContent(DeviceUi("CASIO OCW-S7000", 83, true), DeviceLinks()) }
    @Test fun deviceAboutUnknownDark() = snap("main_device_about_unknown", true, before = toAbout) { DeviceContent(DeviceUi("CASIO OCW-S7000", 83, true), DeviceLinks()) }
    @Test fun recentLight() = snap("main_recent", false) { io.github.excusemi.pulsesquared.ui.activity.ActivityContent(io.github.excusemi.pulsesquared.ui.activity.ActivityFeed.build(recent)) }
    @Test fun recentDark() = snap("main_recent", true) { io.github.excusemi.pulsesquared.ui.activity.ActivityContent(io.github.excusemi.pulsesquared.ui.activity.ActivityFeed.build(recent)) }
    @Test fun barLight() = snap("main_bottom_bar", false) { MainBottomBar(mainTabs(), Screens.Today.route) {} }
    @Test fun barDark() = snap("main_bottom_bar", true) { MainBottomBar(mainTabs(), Screens.Today.route) {} }
}
