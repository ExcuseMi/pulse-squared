package io.github.excusemi.pulsesquared.catalog

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementHintsTest {
    private val profiles = FamilyProfiles.parse(File("src/main/assets/${FamilyProfiles.ASSET}").readText())
    private val gbx = FamilyProfiles.family(profiles, "CASIO GBX-H5600")
    private val on = mapOf<String, Any?>("hr_measurement" to "always", "profile_height_cm" to 180, "profile_weight_kg" to 75)

    @Test fun aManualValueWithoutKnownStepsHasNoHint() {
        assertNull(MeasurementHints.hint("blood_oxygen", gbx, on))
        assertNull(MeasurementHints.hint("breathing_exercise", gbx, on))
    }

    @Test fun aRequirementNotMetNamesItAndLinksItsSetting() {
        val h = MeasurementHints.hint("heart_rate", gbx, on + ("hr_measurement" to "off"))!!
        assertEquals("Needs Heart rate measurement: Always or Activity & night time", h.text)
        assertEquals("hr_measurement", h.setting)
    }

    @Test fun aSettingNotReadIsNeverCalledUnmet() {
        val h = MeasurementHints.hint("heart_rate", gbx, emptyMap())!!
        assertNull(h.setting)
    }

    @Test fun waitingSaysWhenItComes() {
        assertEquals("After waking, 1 to 2 h, or at once when you open Nightly Recharge on the watch; needs 3 nights in 28 days, the last one included", MeasurementHints.hint("nightly_recharge", gbx, on)?.text)
    }

    @Test fun unsupportedAndUnknown() {
        assertEquals("This watch does not measure this", MeasurementHints.hint("floors", gbx, on)?.text)
        assertNull("not in the profile: as before", MeasurementHints.hint("resting_heart_rate", gbx, on))
        assertNull("unknown family: as before", MeasurementHints.hint("blood_oxygen", FamilyProfiles.family(profiles, "CASIO GW-B5600"), on))
        assertTrue(MeasurementHints.hint("steps", gbx, on)!!.text.isNotBlank())
    }
}
