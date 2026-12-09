package io.github.excusemi.pulsesquared.screenshots

import java.io.File
import java.time.LocalDate
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.catalog.MeasurementHints
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.junit.Test

/** Empty values with the reason from the family profile: steps to start a measurement, a requirement with its setting, a wait. */
class EmptyValueHintsScreenshotTest : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 24)
    private val gbx = FamilyProfiles.family(FamilyProfiles.parse(File("src/main/assets/${FamilyProfiles.ASSET}").readText()), "CASIO GBX-H5600")
    private val settings = mapOf<String, Any?>("hr_measurement" to "off", "profile_height_cm" to 180, "profile_weight_kg" to 75)
    private val hints = { id: String -> MeasurementHints.hint(id, gbx, settings) }
    private val hintsOn = { id: String -> MeasurementHints.hint(id, gbx, settings + ("hr_measurement" to "always")) }
    private val todayUi = TodayUi(steps = 3120, distanceKm = 2.3f, kcal = 140, activeMin = 22, battery = 83)
    private val night = NightRow(today.toString(), score = 71, fellAsleep = "2026-11-23T23:20", wokeUp = "2026-11-24T06:55", totalMin = 455, deepMin = 90, lightMin = 240, remMin = 80, awakeMin = 15)

    @Test fun todayLight() = snap("hints_today", false) { TodayContent(todayUi, today = today, hints = hints) }
    @Test fun todayDark() = snap("hints_today", true) { TodayContent(todayUi, today = today, hints = hints) }
    @Test fun sleepLight() = snap("hints_sleep", false) { SleepContent(listOf(night), today, hints = hintsOn) }
    @Test fun sleepDark() = snap("hints_sleep", true) { SleepContent(listOf(night), today, hints = hintsOn) }
}
