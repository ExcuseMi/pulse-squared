package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import org.junit.Test
import org.robolectric.annotation.Config

/** R5: a routine on the Weather plugin's "Rain within 15 min" in the Routines list, at 360 dp. */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class FixR5RoutineNameScreenshotTest : ScreenshotTest() {
    private val trigger = Trigger(TriggerKind.FACT_TRUE, "js:weather/rain_within_15")

    private fun tab(name: String, title: String) = snap(name, false) {
        RoutinesContent(RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600"),
            list = BindingsUi(rows = listOf(BindingRow("rain", title, listOf(str(R.string.bind_act_buzz)),
                icon = io.github.excusemi.pulsesquared.routines.RoutineIcons.ofTrigger(trigger)))))
    }

    // Before: the name as 0.1.387 showed it (the condition's label and ": yes").
    @Test fun beforeEnglish() = tab("before_routine_name_en_360", "Rain within 15 min: yes")
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun beforeDutch() = tab("before_routine_name_nl_360", "Regen binnen 15 min: ja")

    // After: the name the app makes now (the plugin's label as it gives it in each language), and no ": yes".
    private fun made(label: String) = io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords.of(
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources, trigger, factName = { label })
    @Test fun afterEnglish() = tab("after_routine_name_en_360", made("Rain within 15 min").also { org.junit.Assert.assertEquals("Rain within 15 min", it) })
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterDutch() = tab("after_routine_name_nl_360", made("Regen binnen 15 min").also { org.junit.Assert.assertEquals("Regen binnen 15 min", it) })
}
