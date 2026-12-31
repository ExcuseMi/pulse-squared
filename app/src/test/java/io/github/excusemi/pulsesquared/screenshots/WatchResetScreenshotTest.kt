package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.recent.recentWords
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import io.github.excusemi.pulsesquared.ui.watchreset.WATCH_RESET_ALL_TAG
import io.github.excusemi.pulsesquared.ui.watchreset.WATCH_RESET_KEEP_TAG
import io.github.excusemi.pulsesquared.ui.watchreset.WATCH_RESET_PUT_TAG
import io.github.excusemi.pulsesquared.ui.watchreset.WatchResetCard
import io.github.excusemi.pulsesquared.ui.watchreset.WatchResetRow
import io.github.excusemi.pulsesquared.ui.watchreset.WatchResetUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** The question after a reset of the watch on Today, and what still waits after the answer; made-up values. */
class WatchResetScreenshotTest : ScreenshotTest() {
    private var put = 0
    private var kept = 0
    private val values = listOf<Triple<String, Any, Any>>(Triple("auto_light", true, false), Triple("light_duration", "long", "short"), Triple("hr_measurement", "always", "activities"),
        Triple("night_start", "23:30", "22:00"), Triple("step_goal", 6500, 8000), Triple("profile_height_cm", 171, 160))

    @Composable private fun asks() = recentWords().let { w ->
        TodayContent(TodayUi(), watchReset = { WatchResetCard(WatchResetUi(values.map { (k, old, now) -> WatchResetRow(w.settingTitle(k), w.settingValue(k, old), w.settingValue(k, now)) }), { put++ }, { kept++ }) })
    }

    @Composable private fun waits() = recentWords().let { w ->
        TodayContent(TodayUi(), watchReset = {
            WatchResetCard(WatchResetUi(asks = false, night = listOf("auto_light", "night_start").map(w::settingTitle), link = listOf(w.settingTitle("light_duration")),
                failed = listOf(w.settingTitle("step_goal") to w.reason("The watch did not accept this"))), { put++ }, { kept++ })
        })
    }

    @Test fun askLightAndDark() = snapBoth("watch_reset") { asks() }
    @Test @Config(qualifiers = "nl-w412dp-h915dp-420dpi") fun askDutch() = snap("watch_reset_nl", false) { asks() }
    @Test @Config(qualifiers = "de-w360dp-h915dp-420dpi", fontScale = 1.3f) fun askGermanLarge() = snap("watch_reset_de_large", false) { asks() }
    @Test fun waiting() = snap("watch_reset_waits", false) { waits() }
    @Test @Config(qualifiers = "de-w360dp-h915dp-420dpi") fun waitingGerman() = snap("watch_reset_waits_de", false) { waits() }

    @Composable private fun gaveUp() = recentWords().let { w ->
        val why = w.reason("The watch did not answer. Nothing was changed.")
        TodayContent(TodayUi(), watchReset = {
            WatchResetCard(WatchResetUi(asks = false, failed = listOf(w.settingTitle("step_goal") to why, w.settingTitle("profile_height_cm") to why, str(R.string.watch_reset_alerts) to why)), { put++ }, { kept++ })
        })
    }

    /** The whole list, the choices per alert with it. */
    @Composable private fun whole() = recentWords().let { w ->
        TodayContent(TodayUi(), watchReset = { WatchResetCard(WatchResetUi(values.map { (k, old, now) -> WatchResetRow(w.settingTitle(k), w.settingValue(k, old), w.settingValue(k, now)) } +
            WatchResetRow(str(R.string.watch_reset_alerts), str(R.string.watch_reset_alerts_old), str(R.string.watch_reset_alerts_now))), { put++ }, { kept++ }) })
    }

    @Test @Config(qualifiers = "de-w360dp-h915dp-420dpi", fontScale = 1.3f) fun notPutBackGermanLargeDark() = snap("watch_reset_failed_de_large", true) { gaveUp() }
    @Test @Config(qualifiers = "de-w360dp-h1400dp-420dpi", fontScale = 1.3f) fun wholeListGermanLargeDark() =
        snap("watch_reset_all_de_large", true, { composeRule.onNodeWithTag(WATCH_RESET_ALL_TAG).performScrollTo().performClick() }) { whole() }

    @Composable private fun back(check: List<String> = emptyList()) = TodayContent(TodayUi(), watchReset = { io.github.excusemi.pulsesquared.ui.watchreset.WatchResetDoneCard(check) { kept++ } })
    @Test fun everythingIsBack() = snap("watch_reset_done", true) { back() }
    @Test @Config(qualifiers = "nl") fun everythingIsBackDutch() = snap("watch_reset_done_nl", false) { back() }
    @Test @Config(qualifiers = "de-w360dp-h915dp-420dpi", fontScale = 1.3f) fun everythingIsBackGermanLarge() = snap("watch_reset_done_de_large", true) { back() }

    @Composable private fun backButTwo() = recentWords().let { w -> back(listOf(w.settingTitle("profile_height_cm"), w.settingTitle("profile_weight_kg"))) }
    @Test fun someToCheck() = snap("watch_reset_done_check", false) { backButTwo() }
    @Test @Config(qualifiers = "nl") fun someToCheckDutch() = snap("watch_reset_done_check_nl", true) { backButTwo() }
    @Test @Config(qualifiers = "de-w360dp-h915dp-420dpi", fontScale = 1.3f) fun someToCheckGermanLarge() = snap("watch_reset_done_check_de_large", false) { backButTwo() }

    @Test fun oneTapPutsBackAndKeepAsksOnceMore() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { asks() } }
        composeRule.onNodeWithTag(WATCH_RESET_ALL_TAG).performScrollTo().performClick()
        composeRule.onNodeWithTag(WATCH_RESET_PUT_TAG).performScrollTo().performClick()
        assertEquals(1, put)
        composeRule.onNodeWithTag(WATCH_RESET_KEEP_TAG).performScrollTo().performClick()
        assertEquals(0, kept)
        composeRule.onNodeWithText(str(R.string.watch_reset_keep_do)).performClick()
        assertEquals(1, kept)
    }
}
