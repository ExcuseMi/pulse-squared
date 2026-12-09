package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.ui.BindingRow
import io.github.excusemi.pulsesquared.providers.ui.BindingsUi
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import org.junit.Test
import org.robolectric.annotation.Config

/** R4: the Routines tab of a phone with one H5600 and a paired watch the app refuses (GMW-B5000), at 360 dp. */
@Config(qualifiers = "w360dp-h740dp-420dpi")
class FixR4WatchCardScreenshotTest : ScreenshotTest() {
    private val paired = listOf("CASIO GBX-H5600", "CASIO GMW-B5000")

    private fun tab(name: String, watches: Int) = snap(name, false) {
        RoutinesContent(RoutinesUi(model = "GBX-H5600", watchName = "CASIO GBX-H5600", watches = watches),
            list = BindingsUi(rows = listOf(BindingRow("r1", str(R.string.bind_t_woke_up), listOf(str(R.string.bind_act_buzz))))))
    }

    @Test fun beforeEnglish() = tab("before_routines_en_360", paired.size)
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun beforeDutch() = tab("before_routines_nl_360", paired.size)
    @Test fun afterEnglish() = tab("after_routines_en_360", io.github.excusemi.pulsesquared.watch.WatchSupport.usableCount(paired))
    @Test @Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun afterDutch() = tab("after_routines_nl_360", io.github.excusemi.pulsesquared.watch.WatchSupport.usableCount(paired))
}
