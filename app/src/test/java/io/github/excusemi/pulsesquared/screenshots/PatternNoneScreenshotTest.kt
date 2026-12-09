package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.ui.settings.AppFilterUi
import io.github.excusemi.pulsesquared.ui.settings.INSIGHTS_WEEKLY_TAG
import io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsContent
import io.github.excusemi.pulsesquared.ui.settings.PhoneAppFilterContent
import io.github.excusemi.pulsesquared.ui.settings.TypeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** Pattern choices with None first: the insights, an app's notification types, and the pick dialog. */
@Config(qualifiers = "+nl")
class PatternNoneScreenshotTest : ScreenshotTest() {
    private val filter = AppFilter(off = listOf("status"), style = BuzzPattern.IMPORTANT, typeStyles = mapOf("calls" to BuzzPattern.URGENT))
    private val ui = AppFilterUi(filter, namesSenders = false,
        types = listOf("msg" to "Berichten", "calls" to "Oproepen", "status" to "Statusupdates"), styles = BuzzPattern.DEFAULTS)

    @Test fun insightsDutch() = snap("pattern_none_insights", false) {
        Column(Modifier.padding(16.dp)) { InsightsSettingsContent(BuzzPattern.NORMAL, BuzzPattern.NONE) }
    }

    private fun dialog(name: String, open: () -> Unit, content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface(Modifier.fillMaxSize()) { content() } }
        }
        open()
        composeRule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_light_nl.png")
    }

    @Test fun insightsPickDutch() = dialog("pattern_none_insights_pick", { composeRule.onNodeWithTag(INSIGHTS_WEEKLY_TAG).performClick() }) {
        Column(Modifier.padding(16.dp)) { InsightsSettingsContent(BuzzPattern.NORMAL, BuzzPattern.NONE) }
    }

    @Test fun typesDutch() = snap("pattern_none_types", false, before = {
        composeRule.onNodeWithTag("pnf-type:status").performScrollTo(); Unit
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { PhoneAppFilterContent(ui, {}) }
    }

    @Test fun typePickDutch() = dialog("pattern_none_type_pick", { composeRule.onNodeWithTag("pnf-type:status").performScrollTo().performClick() }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { PhoneAppFilterContent(ui, {}) }
    }

    @Test fun aTypeChoiceSetsOffOrItsPattern() {
        val none = TypeChoice.apply(filter, "calls", BuzzPattern.NONE)
        assertTrue("calls" in none.off)
        // Its own pattern stays for when it comes back.
        assertEquals(BuzzPattern.URGENT, none.typeStyles["calls"])
        val asApp = TypeChoice.apply(filter, "status", null)
        assertFalse("status" in asApp.off)
        assertFalse("status" in asApp.typeStyles)
        val own = TypeChoice.apply(filter, "status", BuzzPattern.LIST)
        assertFalse("status" in own.off)
        assertEquals(BuzzPattern.LIST, own.typeStyles["status"])
    }
}
