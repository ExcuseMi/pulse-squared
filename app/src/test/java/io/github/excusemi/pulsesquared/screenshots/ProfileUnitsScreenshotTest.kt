package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import org.junit.Test
import org.robolectric.annotation.Config

/** Profile and goals of a DW-H5600 with its unit on the watch (energy), read as kcal. */
class ProfileUnitsScreenshotTest : ScreenshotTest() {
    private val values = mapOf<String, Any>(
        "profile_height_cm" to 180, "profile_weight_kg" to 80, "profile_birth_date" to "1990-01-01", "profile_sex" to "male",
        "energy_unit" to "kcal", "wrist_side" to "left", "wear_detection" to false,
    )
    private val ui = CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = values, confirmed = values), TestCaps.of("DW-H5600"), connected = true)

    @Test fun unitsLight() = snap("profile_units", false) { CategoryContent(ui) }
    @Test fun unitsDark() = snap("profile_units", true) { CategoryContent(ui) }
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun unitsDutch() =
        // The monthly running goal's title further down is cut at 360 in Dutch; not a row of this page part.
        snap("profile_units_nl_360", false, allowCut = setOf("Kilometers hardlopen per maand")) { CategoryContent(ui) }
}
