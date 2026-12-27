package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.almanac.AlmanacSource
import io.github.excusemi.pulsesquared.almanac.AlmanacStatus
import io.github.excusemi.pulsesquared.catalog.Category
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.device.AlmanacRow
import io.github.excusemi.pulsesquared.ui.device.AlmanacUi
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.FUNCTIONS_ROW_TAG
import io.github.excusemi.pulsesquared.ui.device.HR_SENSOR_LINK_TAG
import io.github.excusemi.pulsesquared.ui.device.HrSensorLink
import io.github.excusemi.pulsesquared.ui.device.TimerLink
import io.github.excusemi.pulsesquared.ui.device.WATCH_SETTINGS_ROW_TAG
import io.github.excusemi.pulsesquared.ui.device.WatchSettingsContent
import io.github.excusemi.pulsesquared.ui.routines.HOLIDAY_LINE_TAG
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesLinks
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import io.github.excusemi.pulsesquared.ui.sleep.SleepTimesLink
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Where the settings live: the Watch tab, Watch settings with the heart rate sensor, wear detection, the wrist and Watch
 * widgets, Profile and goals with its link to the sensor, and the Routines tab during a holiday.
 */
class SettingsLayoutScreenshotTest : ScreenshotTest() {
    private fun ui(category: Category, values: Map<String, Any>) =
        CategoryUi(category, SaverState(shown = values, confirmed = values), TestCaps.GBX_H5600, connected = true)

    private val watch = ui(SettingsCatalog.WATCH, mapOf("auto_light" to true, "light_duration" to "short", "hr_measurement" to "always", "phone_hr_sensor" to "always",
        "wear_detection" to true, "wrist_side" to "left"))
    private val face = ui(SettingsCatalog.FACES, mapOf("watch_face" to "custom", "custom_slot" to "steps"))
    private val health = ui(SettingsCatalog.HEALTH, mapOf("profile_height_cm" to 178, "profile_weight_kg" to 74, "profile_birth_date" to "1990-04-21", "profile_sex" to "male",
        "energy_unit" to "kcal", "max_heart_rate" to 186, "resting_heart_rate" to 52, "vo2max" to 48, "training_background" to "regular",
        "max_heart_rate_by_you" to true, "resting_heart_rate_by_you" to false, "vo2max_by_you" to false, "step_goal" to 8000, "step_reminder" to true))

    private val tab = @Composable { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true, model = "GBX-H5600", onTheWatch = "Watch face"), DeviceLinks(), timer = TimerLink(600)) }
    private val settings = @Composable {
        WatchSettingsContent(watch, face, time = "13:40", functions = {}, worldTime = "Tokyo", hasWorldTime = true, almanac = AlmanacRow.PHONE_OR_TIDE,
            almanacUi = AlmanacUi(AlmanacStatus(AlmanacSource.ZONE, "Berlin")))
    }
    private val profile = @Composable {
        CategoryContent(health, afterSection = {
            when (it) {
                "heart" -> HrSensorLink {}
                "sleep" -> SleepTimesLink {}
            }
        })
    }
    private fun routines(links: RoutinesLinks = RoutinesLinks()) = @Composable {
        RoutinesContent(RoutinesUi(holiday = Holiday(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 30))), links)
    }
    private fun to(tag: String): () -> Unit = { composeRule.onNodeWithTag(tag).performScrollTo(); Unit }

    @Test fun tabLight() = snap("layout_watch_tab", false, content = tab)
    @Test fun tabDark() = snap("layout_watch_tab", true, content = tab)
    @Test @Config(qualifiers = LARGE_DE, fontScale = 1.5f) fun tabGerman() = snap("layout_watch_tab_de_font150", false, allowCut = LONG_DE, before = to(WATCH_SETTINGS_ROW_TAG), content = tab)

    @Test fun settingsLight() = snap("layout_watch_settings", false, content = settings)
    @Test fun settingsDark() = snap("layout_watch_settings", true, content = settings)
    @Test fun settingsEndLight() = snap("layout_watch_settings_end", false, before = to(FUNCTIONS_ROW_TAG), content = settings)
    @Test fun settingsEndDark() = snap("layout_watch_settings_end", true, before = to(FUNCTIONS_ROW_TAG), content = settings)
    @Test @Config(qualifiers = LARGE_DE, fontScale = 1.5f) fun settingsGerman() =
        snap("layout_watch_settings_de_font150", false, allowCut = LONG_DE, before = { to("setting:" + settingTitle("wrist_side"))() }, content = settings)
    @Test @Config(qualifiers = LARGE_DE, fontScale = 1.5f) fun settingsEndGerman() =
        snap("layout_watch_settings_end_de_font150", false, allowCut = LONG_DE, before = to(FUNCTIONS_ROW_TAG), content = settings)

    @Test fun profileLight() = snap("layout_profile", false, before = to(HR_SENSOR_LINK_TAG), content = profile)
    @Test fun profileDark() = snap("layout_profile", true, before = to(HR_SENSOR_LINK_TAG), content = profile)
    @Test @Config(qualifiers = LARGE_DE, fontScale = 1.5f) fun profileGerman() = snap("layout_profile_de_font150", false, allowCut = LONG_DE, before = to(HR_SENSOR_LINK_TAG), content = profile)

    @Test fun routinesLight() = snap("layout_routines_holiday", false, content = routines())
    @Test fun routinesDark() = snap("layout_routines_holiday", true, content = routines())
    @Test @Config(qualifiers = LARGE_DE, fontScale = 1.5f) fun routinesGerman() = snap("layout_routines_holiday_de_font150", false, content = routines())

    @Test fun theHolidayLineOpensWeekendsAndHolidays() {
        var opened = 0
        composeRule.setContent { routines(RoutinesLinks(freeDays = { opened++ }))() }
        composeRule.onNodeWithTag(HOLIDAY_LINE_TAG).performClick()
        assertEquals(1, opened)
    }

    private companion object {
        const val LARGE_DE = "de-w360dp-h740dp-420dpi"

        /** Rows whose German text is longer than two lines at font 1.5: the setting row's own limit, on every page. */
        val LONG_DE = setOf("Testbenachrichtigung senden", "Herzfrequenzsensor", "Alle Schlafdetails, Alarm sieht den Puls; höchster Verbrauch",
            "Element des Zifferblatts „Eigenes“", "Das Element oben rechts auf dem Zifferblatt „Eigenes“", "Ort für Sonnenauf- und -untergang",
            "Berlin, aus deiner Zeitzone, geht beim nächsten Zeit-Sync mit", "Untergrenze deiner Herzfrequenzzonen", "Deine Fitness für den Trainingsstatus",
            "Trainingshintergrund", "Schrittziel", "Schritte pro Tag", "Distanz", "Pro Monat, in km auf der Uhr", "Zeit", "Stunden pro Monat zu laufen",
            "Wie lange eine Atemübung dauert")
    }
}
