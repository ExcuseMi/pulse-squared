package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.tide.NearPort
import io.github.excusemi.pulsesquared.tide.SentPort
import io.github.excusemi.pulsesquared.tide.TidePorts
import io.github.excusemi.pulsesquared.ui.watchhealth.TideActions
import io.github.excusemi.pulsesquared.ui.watchhealth.TideContent
import io.github.excusemi.pulsesquared.ui.watchhealth.TideUi
import org.avmedia.gshockapi.io.TideSettingCodec
import org.avmedia.gshockapi.io.TideStations
import org.avmedia.gshockapi.io.TideUserPointCodec
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Test

/** Tide on the watch: automatic (Oostende from this app), own point (the points shown, one never set), a port another app sent, no answer. */
class TideScreenshotTest : ScreenshotTest() {
    private val oostende = TideStations.ALL.first { it.name == "Oostende" }
    private val points = listOf(
        TideUserPointCodec.Point(4, 20, 51.23, 2.93, 1f, false),
        TideUserPointCodec.FACTORY, // never set: "Not set", not the factory numbers
        TideUserPointCodec.Point(11, 5, 50.1, -5.5, 0f, true),
    )
    private val sent = SentPort("Oostende", TidePorts.hash(oostende), 1, 1_795_599_900_000L, true)

    private fun ui(source: Int, message: String? = null, sent: SentPort? = this.sent) = TideUi(
        setting = TideSettingCodec.Setting(source, 100, 1, false), points = points, names = listOf("Oostende pier", "", "Home beach"),
        sent = sent, near = NearPort(oostende, 3.0), stations = TideStations.ALL, message = message,
    )

    @Composable private fun Screen(ui: TideUi) = TideContent(ui, {}, TideActions())

    @Test fun portLight() = snap("tide", false) { Screen(ui(4, "Oostende sent to the watch and selected.")) }
    @Test fun portDark() = snap("tide", true) { Screen(ui(4)) }
    @Test fun ownPointLight() = snap("tide_own_point", false) { Screen(ui(1)) }
    @Test fun ownPointDark() = snap("tide_own_point", true) { Screen(ui(1)) }
    @Test fun otherAppLight() = snap("tide_other_app", false) { Screen(ui(4, sent = null)) }
    @Test fun otherAppDark() = snap("tide_other_app", true) { Screen(ui(4, sent = null)) }
    @Test fun aPortSentEarlierIsShownLikeAnyOtherWithoutBlame() {
        composeRule.setContent { TideContent(ui(4, sent = null), {}, TideActions()) }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.tide_sent_earlier)).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.tide_unknown)).assertDoesNotExist()
    }

    private val fixed by lazy {
        val z = TideStations.ALL.first { it.name == "Zeebrugge" }
        val v = TideStations.ALL.first { it.name == "Vlissingen" }
        ui(1).copy(
            mode = io.github.excusemi.pulsesquared.tide.TideMode.FIXED, picks = listOf(oostende, z, v, null),
            points = listOf(TideUserPointCodec.Point(4, 41, z.latitude, z.longitude, 1f, false), TideUserPointCodec.Point(5, 12, v.latitude, v.longitude, 1f, false), TideUserPointCodec.FACTORY),
            message = "Fixed ports written to the watch.",
        )
    }

    @Test fun fixedLight() = snap("tide_fixed", false) { Screen(fixed) }
    @Test fun fixedDark() = snap("tide_fixed", true) { Screen(fixed) }
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun fixedDutchNarrow() = snap("tide_fixed_nl_360", false) { Screen(fixed) }
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun fixedDutchNarrowDark() = snap("tide_fixed_nl_360", true) { Screen(fixed) }

    /** Automatic, four ports: Oostende sent (shown), Zeebrugge and Vlissingen in own points 1 and 2, none left for 3. */
    private val auto by lazy {
        val z = TideStations.ALL.first { it.name == "Zeebrugge" }
        val v = TideStations.ALL.first { it.name == "Vlissingen" }
        ui(4).copy(
            autoPicks = listOf(oostende, z, v, null),
            points = listOf(TideUserPointCodec.Point(4, 41, z.latitude, z.longitude, 1f, false), TideUserPointCodec.Point(5, 12, v.latitude, v.longitude, 1f, false), TideUserPointCodec.FACTORY),
            message = "Nearby ports 2 to 4 written to the watch.",
        )
    }

    @Test fun autoFourLight() = snap("tide_auto_four", false) { Screen(auto) }
    @Test fun autoFourDark() = snap("tide_auto_four", true) { Screen(auto) }
    @Test @org.robolectric.annotation.Config(qualifiers = "nl-w360dp-h740dp-420dpi") fun autoFourDutchNarrow() = snap("tide_auto_four_nl_360", false) { Screen(auto) }

    @Test fun noAnswerLight() = snap("tide_no_answer", false) {
        Screen(TideUi(message = "Could not read the tide setting. Connect the watch and try again."))
    }
}
