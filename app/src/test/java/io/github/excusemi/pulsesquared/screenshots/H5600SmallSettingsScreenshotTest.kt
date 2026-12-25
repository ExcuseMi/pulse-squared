package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsSection
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.device.H5600FirmwareRow
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutListUi
import io.github.excusemi.pulsesquared.ui.watchhealth.WorkoutSettingsListContent
import org.avmedia.gshockapi.io.H5600Version
import org.avmedia.gshockapi.model.Alarm
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The small H5600 settings: the countdown timer on the Alarms page, the running goal and breathing length on Profile and
 * goals, the place for sunrise and sunset on Watch settings under Time and functions, the stride reset on Workouts on the watch and the
 * software versions on About this watch.
 */
class H5600SmallSettingsScreenshotTest : ScreenshotTest() {
    private val smart = CategoryUi(SettingsCatalog.ALARMS,
        SaverState(shown = mapOf("smart_alarm" to true, "smart_alarm_time" to "07:00", "smart_alarm_window_min" to 30, "smart_alarm_snooze" to true,
            "countdown_timer" to 600)),
        TestCaps.H5600_PLAIN, connected = true)
    private val alarms = @Composable {
        SwFrame { WatchAlarmsSection(WatchAlarmsUi(listOf(Alarm(6, 45, true, name = "Work"), Alarm(8, 0, false, false)), smart = smart)) }
    }

    private val healthValues = mapOf<String, Any>(
        "profile_height_cm" to 178, "profile_weight_kg" to 74, "profile_sex" to "male", "phone_hr_sensor" to "always",
        "max_heart_rate" to 186, "resting_heart_rate" to 52, "vo2max" to 48, "training_background" to "regular",
        "max_heart_rate_by_you" to true, "resting_heart_rate_by_you" to false, "vo2max_by_you" to false,
        "bedtime" to "23:00", "wake_time" to "07:00", "step_goal" to 8000, "step_reminder" to true,
        "monthly_run_km" to 100, "monthly_run_hours" to 10, "breathing_minutes" to 3,
    )
    private val health = @Composable {
        CategoryContent(CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = healthValues, confirmed = healthValues), TestCaps.H5600_PLAIN, connected = true))
    }

    private val dwValues = mapOf<String, Any>("auto_light" to true, "light_duration" to "short")
    private val watch = @Composable {
        io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent(CategoryUi(SettingsCatalog.WATCH, SaverState(shown = dwValues, confirmed = dwValues), TestCaps.of("DW-H5600"), connected = true),
            null, time = "From the phone, last set 1:40 PM", worldTime = "Tokyo", hasWorldTime = true, almanac = io.github.excusemi.pulsesquared.ui.device.AlmanacRow.PHONE,
            almanacUi = io.github.excusemi.pulsesquared.ui.device.AlmanacUi(io.github.excusemi.pulsesquared.almanac.AlmanacStatus(io.github.excusemi.pulsesquared.almanac.AlmanacSource.ZONE, "Berlin")))
    }

    private val workouts = @Composable { WorkoutSettingsListContent(WorkoutListUi(activities = listOf(1, 2, 6, 14), phoneLocation = false), {}, {}, {}) }
    private val toStride: () -> Unit = { composeRule.onNodeWithTag("stride-reset").performScrollTo(); Unit }

    private val about = @Composable { SwFrame { H5600FirmwareRow(H5600Version.Version(18, 9, 4)) } }

    @Test fun alarmsTimerLight() = snap("h5600_alarms_timer", false, content = alarms)
    @Test fun alarmsTimerDark() = snap("h5600_alarms_timer", true, content = alarms)
    @Test @Config(qualifiers = "+nl") fun alarmsTimerDutch() = snap("h5600_alarms_timer_nl", false, content = alarms)
    /** The Timer page with its quick start times, and the Watch tab's Timer row, at 360 dp in Dutch. */
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun timerPageDutch360() = snap("fixtimer_timer_page_360", false) {
        io.github.excusemi.pulsesquared.ui.alarms.TimerPageContent(smart, { _, _ -> })
    }
    @Test @Config(qualifiers = "nl-w360dp-h800dp-420dpi") fun watchTabTimerRowDutch360() = snap("fixtimer_watch_tab_360", false,
        before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.TIMER_ROW_TAG).performScrollTo(); Unit }) {
        io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi("CASIO GBX-H5600", 83, true),
            io.github.excusemi.pulsesquared.ui.device.DeviceLinks(), timer = io.github.excusemi.pulsesquared.ui.device.TimerLink(600))
    }

    @Test fun healthLight() = snap("h5600_health_running_breathing", false, before = { scrollToEnd() }, content = health)
    @Test fun healthDark() = snap("h5600_health_running_breathing", true, before = { scrollToEnd() }, content = health)
    @Test @Config(qualifiers = "+nl") fun healthDutch() = snap("h5600_health_running_breathing_nl", false, before = { scrollToEnd() }, content = health)

    @Test fun watchAlmanacLight() = snap("h5600_watch_almanac", false, content = watch)
    @Test fun watchAlmanacDark() = snap("h5600_watch_almanac", true, content = watch)
    @Test @Config(qualifiers = "+nl") fun watchAlmanacDutch() = snap("h5600_watch_almanac_nl", false, content = watch)

    @Test fun strideLight() = snap("h5600_workouts_stride", false, before = toStride, content = workouts)
    @Test fun strideDark() = snap("h5600_workouts_stride", true, before = toStride, content = workouts)
    @Test @Config(qualifiers = "+nl") fun strideDutch() = snap("h5600_workouts_stride_nl", false, before = toStride, content = workouts)

    @Test fun aboutLight() = snap("h5600_about_firmware", false, content = about)
    @Test fun aboutDark() = snap("h5600_about_firmware", true, content = about)
    @Test @Config(qualifiers = "+nl") fun aboutDutch() = snap("h5600_about_firmware_nl", false, content = about)

    /** The last sections of Profile and goals: the running goal and the breathing exercise. */
    private fun scrollToEnd() {
        composeRule.onNodeWithTag("setting:" + androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(io.github.excusemi.pulsesquared.R.string.catalog_set_breathing_minutes_title), useUnmergedTree = true).performScrollTo()
    }
}
