package io.github.excusemi.pulsesquared.battery

import io.github.excusemi.pulsesquared.ui.battery.BatteryUseText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The summary as text to share: its numbers and the model, nothing else. */
@RunWith(RobolectricTestRunner::class)
class BatteryShareTest {
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val full = BatterySummary(30, 9.2, 640, 27, 8.0, BatteryDirection.UP, 12, 26, 12.1, 7.0, 64.2, WorkoutUse(4, 180))
    private fun text(s: BatterySummary, model: String? = "DW-H5600") = BatteryUseText.share(res, s, model)

    @Test fun everything() = assertEquals("DW-H5600 · Last 30 days, 27 days measured\nAbout 9% per day (heart rate always on: 12%, otherwise: 7%)\n64 buzzes a day · 3 h of workouts", text(full))
    @Test @Config(qualifiers = "nl") fun dutch() =
        assertEquals("DW-H5600 · Afgelopen 30 dagen, 27 dagen gemeten\nOngeveer 9% per dag (hartslag altijd aan: 12%, anders: 7%)\n64 trillingen per dag · 3 u training", text(full))
    @Test @Config(qualifiers = "de") fun german() =
        assertEquals("DW-H5600 · Letzte 30 Tage, 27 Tage gemessen\nCa. 9% pro Tag (Herzfrequenz immer an: 12%, sonst: 7%)\n64 Vibrationen pro Tag · 3 Std. Workouts", text(full))

    @Test fun whatIsNotKnownIsLeftOut() {
        assertEquals("DW-H5600 · Last 7 days, 5 days measured\nAbout 9% per day", text(BatterySummary(7, 9.2, 100, 5, null, null, 0, 0, null, null, null, null)))
        assertEquals("DW-H5600 · Last 30 days, 27 days measured\nAbout 9% per day\n3 h of workouts", text(full.copy(withHr = null, buzzes = null)))
    }

    @Test fun noAverageNothingToShare() = assertNull(text(full.copy(perDay = null)))

    /** A name a person gave, or anything that is no model of the table, stays out. */
    @Test fun onlyAModelNameIsShared() {
        for (name in listOf("Sam's watch", "AA:BB:CC:00:11:22", null)) assertEquals(text(full, "DW-H5600")!!.removePrefix("DW-H5600 · "), text(full, name))
    }
}
