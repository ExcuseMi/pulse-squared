package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.providers.core.RemindOn
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.ui.PATTERN_TAG
import io.github.excusemi.pulsesquared.providers.ui.SourcePage
import io.github.excusemi.pulsesquared.providers.ui.SourcePageUi
import io.github.excusemi.pulsesquared.testnotification.TEST_PATTERN_TAG
import io.github.excusemi.pulsesquared.testnotification.TestNotificationContent
import io.github.excusemi.pulsesquared.testnotification.TestNotificationForm
import io.github.excusemi.pulsesquared.testnotification.TestNotificationUi
import io.github.excusemi.pulsesquared.ui.patterns.BuzzPatternsContent
import io.github.excusemi.pulsesquared.ui.patterns.PatternActions
import io.github.excusemi.pulsesquared.ui.patterns.TRY_TAG
import io.github.excusemi.pulsesquared.ui.surf.SURF_PATTERN_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The Alert pattern row everywhere the watch gets a notification: a source's page (Home Assistant notify, ntfy, email,
 * weather, plugins) by Show on, the test notification's own page, and the editor's "Try on the watch".
 */
class AlertPatternRowsScreenshotTest : ScreenshotTest() {
    private val patterns = BuzzPattern.DEFAULTS

    @Composable
    private fun Source(remindOn: RemindOn = RemindOn.WATCH) = SourcePage(
        SourcePageUi("Home Assistant", SourceSetup(on = true, remindOn = remindOn, pattern = BuzzPattern.IMPORTANT), watchCount = 2, patterns = patterns),
        whenCard = { note -> WhenContent(WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "not_asleep_driving"), connected = true), gateNote = note) },
    )

    @Test fun sourcePageLight() = snap("alert_pattern_source", false) { Source() }
    @Test fun sourcePageDark() = snap("alert_pattern_source", true) { Source() }
    @Test @Config(qualifiers = "+nl") fun sourcePageDutch() = snap("alert_pattern_source_nl", false) { Source() }

    @Test fun onThePhoneOnlyThereIsNoPatternRow() {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme { androidx.compose.material3.Surface { Source(RemindOn.PHONE) } } }
        composeRule.onNodeWithTag(PATTERN_TAG).assertDoesNotExist()
    }

    private val form = TestNotificationForm(app = "Pulse²", title = "Test", text = "A test notification", shortText = "Test", timestamp = "20261203T120000",
        pattern = BuzzPattern.URGENT)

    @Composable
    private fun TestPage() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TestNotificationContent(TestNotificationUi(form, connected = true, supported = true, patterns = patterns))
    }

    @Test fun testNotificationLight() = snap("alert_pattern_test_notification", false, before = { composeRule.onNodeWithTag(TEST_PATTERN_TAG).performScrollTo() }) { TestPage() }
    @Test @Config(qualifiers = "+nl") fun testNotificationDutch() =
        snap("alert_pattern_test_notification_nl", false, before = { composeRule.onNodeWithTag(TEST_PATTERN_TAG).performScrollTo() }) { TestPage() }

    @Test fun theWatchTabHasTheTestNotification() =
        snap("alert_pattern_routines", false, before = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.TEST_NOTIFICATION_ROW_TAG).performScrollTo() }) {
            io.github.excusemi.pulsesquared.ui.device.DeviceContent(io.github.excusemi.pulsesquared.ui.device.DeviceUi(name = "CASIO GBX-H5600"), io.github.excusemi.pulsesquared.ui.device.DeviceLinks())
        }

    private fun shot(name: String) { composeRule.waitForIdle(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png") }

    @Test fun theEditorTriesThePatternAsItIsNow() {
        var tried: BuzzPattern? = null
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface { Column(Modifier.padding(16.dp)) { BuzzPatternsContent(patterns, PatternActions(tryOn = { tried = it }, connected = true)) } }
            }
        }
        composeRule.onNodeWithTag("bz:normal").performClick()
        shot("alert_pattern_editor_try_light")
        composeRule.onNodeWithTag(TRY_TAG).assertIsEnabled().performClick()
        assertEquals(BuzzPattern.NORMAL_PATTERN, tried)
    }

    @Test fun withoutAWatchTheTryIsOff() {
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface { Column(Modifier.padding(16.dp)) { BuzzPatternsContent(patterns, PatternActions(connected = false)) } }
            }
        }
        composeRule.onNodeWithTag("bz:urgent").performClick()
        composeRule.onNodeWithTag(TRY_TAG).assertIsNotEnabled()
        shot("alert_pattern_editor_away_light")
    }

    @Test fun surfAndInsightsHaveTheRow() {
        val spot = io.github.excusemi.pulsesquared.tide.Place("Biarritz", 43.48, -1.56)
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsContent(BuzzPattern.URGENT, BuzzPattern.NONE, patterns)
                        io.github.excusemi.pulsesquared.ui.surf.SurfSectionContent(io.github.excusemi.pulsesquared.ui.surf.SurfUi(spot = spot,
                            alert = io.github.excusemi.pulsesquared.surf.SurfAlertState(true, spot), patterns = patterns), io.github.excusemi.pulsesquared.ui.surf.SurfActions())
                    }
                }
            }
        }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.settings.INSIGHTS_READINESS_TAG).assertExists()
        composeRule.onNodeWithTag(SURF_PATTERN_TAG).performScrollTo()
        shot("alert_pattern_surf_insights_light")
        assertTrue(str(R.string.bz_pattern).isNotEmpty())
    }
}
