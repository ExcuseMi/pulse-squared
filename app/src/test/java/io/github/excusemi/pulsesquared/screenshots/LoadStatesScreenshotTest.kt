package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsSection
import io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsUi
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.design.Load
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import org.avmedia.gshockapi.model.Alarm
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Every screen tells "still reading" from "this is the data": until the watch (or the storage) answered there is one
 * line that says so, and no row, switch, "Not set" or "--" that looks like a value. Not connected and failed say so too.
 */
class LoadStatesScreenshotTest : ScreenshotTest() {
    private val h5600 = TestCaps.GBX_H5600
    private fun smart(connected: Boolean, loading: Boolean) = CategoryUi(SettingsCatalog.ALARMS, SaverState(), h5600, connected = connected, loading = loading)

    private val alarmsLoading = @Composable { io.github.excusemi.pulsesquared.ui.design.SwFrame { WatchAlarmsSection(WatchAlarmsUi(smart = smart(true, true), loading = true)) } }
    private val alarmsAway = @Composable { io.github.excusemi.pulsesquared.ui.design.SwFrame { WatchAlarmsSection(WatchAlarmsUi(smart = smart(false, false), connected = false)) } }
    private val alarmsFailed = @Composable { io.github.excusemi.pulsesquared.ui.design.SwFrame { WatchAlarmsSection(WatchAlarmsUi()) } }
    private val healthLoading = @Composable { CategoryContent(CategoryUi(SettingsCatalog.HEALTH, SaverState(), h5600, connected = true, loading = true)) }
    private val healthAway = @Composable { CategoryContent(CategoryUi(SettingsCatalog.HEALTH, SaverState(), h5600, connected = false, read = true)) }
    private val healthFailed = @Composable { CategoryContent(CategoryUi(SettingsCatalog.HEALTH, SaverState(), h5600, connected = true, read = true)) }
    private val todayLoading = @Composable { TodayContent(TodayUi(refreshing = true)) }
    private val todayAway = @Composable { TodayContent(TodayUi(connected = false)) }
    private val todayConnect = @Composable { TodayContent(TodayUi(connected = false), onConnect = {}) }
    private val firstRun = @Composable {
        TodayContent(TodayUi(connected = false), onConnect = {}, firstRun = { io.github.excusemi.pulsesquared.ui.today.FirstRunContent(profileDone = true, appsDone = false, connected = false) })
    }
    @Test fun todayConnectLight() = snap("today_empty_connect", false, content = todayConnect)
    @Test fun todayConnectDark() = snap("today_empty_connect", true, content = todayConnect)
    @Test fun firstRunLight() = snap("today_first_run", false, content = firstRun)
    @Test fun firstRunDark() = snap("today_first_run", true, content = firstRun)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun firstRunDutch() = snap("today_first_run_nl", false, content = firstRun)

    @Test fun anEmptyTodayHasConnect() {
        var tapped = 0
        composeRule.setContent { TodayContent(TodayUi(connected = false), onConnect = { tapped++ }) }
        composeRule.onNodeWithTag("today-connect").performClick()
        org.junit.Assert.assertEquals(1, tapped)
    }

    @Test fun theFirstRunIsSkippableAndSaysDoneWhenBothStepsAre() {
        var finished = 0
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.today.FirstRunContent(profileDone = true, appsDone = true, onFinish = { finished++ }) }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.firstrun_done)).performClick()
        org.junit.Assert.assertEquals(1, finished)
    }

    @Test fun alarmsLoadingLight() = snap("load_alarms_reading", false, content = alarmsLoading)
    @Test fun alarmsLoadingDark() = snap("load_alarms_reading", true, content = alarmsLoading)
    @Test fun alarmsAwayLight() = snap("load_alarms_not_connected", false, content = alarmsAway)
    @Test fun alarmsFailedLight() = snap("load_alarms_failed", false, content = alarmsFailed)
    @Test fun healthLoadingLight() = snap("load_health_reading", false, content = healthLoading)
    @Test fun healthAwayLight() = snap("load_health_not_connected", false, content = healthAway)
    @Test fun healthFailedLight() = snap("load_health_failed", false, content = healthFailed)
    @Test fun todayLoadingLight() = snap("load_today_reading", false, content = todayLoading)
    @Test fun todayAwayLight() = snap("load_today_not_connected", false, content = todayAway)

    @Test
    fun whatWasReadDecidesTheState() {
        assertEquals(Load.Ready, Load.of(hasData = true, reading = true, connected = false))
        assertEquals(Load.Reading, Load.of(hasData = false, reading = true, connected = true))
        assertEquals("connecting or reading is said as reading, never as not connected", Load.Reading, Load.of(hasData = false, reading = true, connected = false))
        assertEquals(Load.NotConnected, Load.of(hasData = false, reading = false, connected = false))
        assertEquals(Load.Failed, Load.of(hasData = false, reading = false, connected = true))
    }

    @Test
    fun alarmsBeingReadShowTheLineAndNoAlarm() {
        composeRule.setContent { alarmsLoading() }
        composeRule.onNodeWithTag("load-reading").assertExists()
        composeRule.onNodeWithText(str(R.string.load_reading)).assertExists()
        composeRule.onNodeWithTag("alarm:0").assertDoesNotExist()
        composeRule.onAllNodesWithText("00:00").assertCountEquals(0)
        // Neither the smart alarm's rows nor the hourly signal: their switches would look off.
        composeRule.onNodeWithText(str(R.string.alarms_hourly)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.not_set)).assertDoesNotExist()
        composeRule.onNodeWithTag("setting:" + settingTitle("smart_alarm")).assertDoesNotExist()
    }

    @Test
    fun alarmsWithoutTheWatchSayToConnectIt() {
        composeRule.setContent { alarmsAway() }
        composeRule.onNodeWithText(str(R.string.alarms_connect)).assertExists()
        composeRule.onNodeWithText(str(R.string.load_reading)).assertDoesNotExist()
        composeRule.onNodeWithTag("alarm:0").assertDoesNotExist()
    }

    @Test
    fun alarmsThatWereReadShowNoLine() {
        composeRule.setContent { WatchAlarmsSection(WatchAlarmsUi(listOf(Alarm(6, 45, true, name = "Work")), loading = true)) }
        composeRule.onNodeWithTag("alarm:0").assertExists()
        composeRule.onNodeWithTag("load-reading").assertDoesNotExist()
    }

    @Test
    fun alarmsNotReadSaySoWithATryAgain() {
        var again = 0
        composeRule.setContent { WatchAlarmsSection(WatchAlarmsUi(), io.github.excusemi.pulsesquared.ui.alarms.WatchAlarmsEvents(onRefresh = { again++ })) }
        composeRule.onNodeWithText(str(R.string.alarms_failed)).assertExists()
        composeRule.onNodeWithText(str(R.string.load_try_again)).performClick()
        assertEquals(1, again)
    }

    @Test
    fun aSettingsPageBeingReadShowsTheLineAndNoValue() {
        composeRule.setContent { healthLoading() }
        // The page's own line, in place of the values (the top bar's work indicator says the same words).
        composeRule.onNode(androidx.compose.ui.test.hasText(str(R.string.load_reading)) and
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("load-reading")), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(str(R.string.not_set)).assertDoesNotExist()
        composeRule.onNodeWithTag("setting:" + settingTitle("step_reminder")).assertDoesNotExist()
    }

    @Test
    fun aSettingsPageWithoutTheWatchSaysToConnectIt() {
        composeRule.setContent { healthAway() }
        composeRule.onNodeWithText(str(R.string.load_connect_settings)).assertExists()
        composeRule.onNodeWithText(str(R.string.not_set)).assertDoesNotExist()
        composeRule.onNodeWithTag("setting:" + settingTitle("step_reminder")).assertDoesNotExist()
    }

    @Test
    fun aSettingsPageThatWasNotAnsweredSaysSo() {
        composeRule.setContent { healthFailed() }
        composeRule.onNodeWithText(str(R.string.load_failed_settings)).assertExists()
        composeRule.onNodeWithText(str(R.string.load_try_again)).assertExists()
    }

    @Test
    fun todayBeingReadShowsTheLineAndNoDashes() {
        composeRule.setContent { todayLoading() }
        composeRule.onNodeWithText(str(R.string.load_reading)).assertExists()
        composeRule.onAllNodesWithText("--").assertCountEquals(0)
        composeRule.onNodeWithTag("today-first-sync").assertDoesNotExist()
    }

    @Test
    fun todayWithoutTheWatchSaysToConnectIt() {
        composeRule.setContent { todayAway() }
        composeRule.onNodeWithText(str(R.string.today_connect)).assertExists()
        composeRule.onAllNodesWithText("--").assertCountEquals(0)
    }

    @Test
    fun todayBeforeTheStorageAnsweredSaysLoading() {
        composeRule.setContent { TodayContent(TodayUi(stored = false)) }
        composeRule.onNodeWithText(str(R.string.load_loading)).assertExists()
        composeRule.onNodeWithTag("today-first-sync").assertDoesNotExist()
    }
}
