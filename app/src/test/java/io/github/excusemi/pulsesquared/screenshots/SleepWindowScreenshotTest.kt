package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.catalog.shownSettings
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.sleep.SleepWindowCard
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Test
import org.robolectric.annotation.Config

/** Night starts and Night ends on the Sleep page's "Sleep recording hours" card, one value for them on the page; not on Profile and goals. */
class SleepWindowScreenshotTest : ScreenshotTest() {
    private val today = DemoMonth.TODAY
    private val h5600 = TestCaps.GBX_H5600
    private val values = mapOf("night_start" to "22:00", "night_end" to "09:30", "bedtime" to "23:00", "wake_time" to "07:00")
    private fun window(connected: Boolean = true, loading: Boolean = false, shown: Map<String, Any?> = values) =
        CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = shown, confirmed = shown), h5600, connected = connected, loading = loading, read = true)
    private val nights = DemoMonth.nights.take(10)
    private val plan = io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Plan(23 * 60 + 15, 7 * 60, 22 * 60 + 45, 7 * 60 + 30, 4,
        io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Source.WATCH, io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Kind.WORK,
        io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Why.ALARM, byKind = true, alarm = 6 * 60 + 45)
    private fun page(ui: CategoryUi, auto: io.github.excusemi.pulsesquared.ui.sleep.AutoWindowUi? = null) = @androidx.compose.runtime.Composable {
        SleepContent(nights, today, sleepWindow = { SleepWindowCard(ui, auto) { _, _ -> } })
    }
    private val autoOn = io.github.excusemi.pulsesquared.ui.sleep.AutoWindowUi(true, plan)
    private val toAuto = { composeRule.onNodeWithTag("auto-night-window").performScrollTo(); Unit }
    private val toCard = { composeRule.onNodeWithTag("sleep-window").performScrollTo(); Unit }

    @Test fun light() = snap("sleep_window", false, before = toCard, content = page(window()))
    @Test fun dark() = snap("sleep_window", true, before = toCard, content = page(window()))
    @Test @Config(qualifiers = "+nl") fun dutch() = snapBoth("sleep_window_nl", before = toCard, content = page(window()))
    @Test @Config(qualifiers = "+de") fun german() = snapBoth("sleep_window_de", before = toCard, content = page(window()))
    @Test fun readingLight() = snap("sleep_window_reading", false, before = toCard, content = page(window(loading = true)))

    /** Nothing read yet: the line has the card's padding. */
    @Test fun firstReadLight() = snap("sleep_window_first_read", false, before = toCard, content = page(window(loading = true, shown = emptyMap()), autoOn.copy(on = false)))

    @Test fun automaticLight() = snap("sleep_window_auto", false, before = toAuto, content = page(window(), autoOn))
    @Test fun automaticDark() = snap("sleep_window_auto", true, before = toAuto, content = page(window(), autoOn))
    @Test @Config(qualifiers = "+nl") fun automaticDutch() = snap("sleep_window_auto_nl", false, before = toAuto, content = page(window(), autoOn))

    // Day one, no night yet: the hours and the usual times are on the page all the same.
    private fun noNight() = @androidx.compose.runtime.Composable { SleepContent(emptyList(), today, sleepWindow = { SleepWindowCard(window()) { _, _ -> } }) }
    @Test fun noNightEnglish() = snapBoth("sleep_window_no_night", content = noNight())
    @Test @Config(qualifiers = "+nl") fun noNightDutch() = snapBoth("sleep_window_no_night_nl", content = noNight())
    @Test @Config(qualifiers = "+de") fun noNightGerman() = snapBoth("sleep_window_no_night_de", content = noNight())
    @Test fun theHoursAreThereBeforeTheFirstNight() {
        composeRule.setContent { noNight()() }
        composeRule.onNodeWithTag("sleep-window").assertExists()
    }

    @Test fun theAutomaticWindowSaysWhatItSet() {
        composeRule.setContent { page(window(), autoOn)() }
        composeRule.onNodeWithText("Tonight: before a workday. Set from your last 4 nights of the same kind", substring = true).assertExists()
        // One pair (Night starts, Night ends) shows what the watch has; the plan it did not write yet is named in the
        // row's text (review 12-18 slice 13 M1); the usual bedtime and wake-up hold the same and are not shown.
        composeRule.onAllNodesWithText("10:00 PM").assertCountEquals(1)
        composeRule.onAllNodesWithText("9:30 AM").assertCountEquals(1)
        composeRule.onNodeWithText("Set automatically. Planned 10:45 PM, not on the watch yet.").assertExists()
        composeRule.onNodeWithText("Set automatically. Planned 7:30 AM, not on the watch yet.").assertExists()
    }

    @Test fun theAutomaticWindowOnTheWatchSaysOnlySetAutomatically() {
        val onWatch = values + mapOf("night_start" to "22:45", "night_end" to "07:30")
        composeRule.setContent { page(window(shown = onWatch), autoOn)() }
        composeRule.onAllNodesWithText("10:45 PM").assertCountEquals(1)
        composeRule.onAllNodesWithText("7:30 AM").assertCountEquals(1)
        composeRule.onAllNodesWithText("Set automatically").assertCountEquals(2)
    }

    @Test fun aFreeNightAndALateAlarmAreSaid() {
        val p = plan.copy(kind = io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Kind.FREE, alarm = 9 * 60, alarmEnd = true, end = 9 * 60 + 30)
        composeRule.setContent { page(window(), autoOn.copy(plan = p))() }
        composeRule.onNodeWithText("Tonight: before a free day.", substring = true).assertExists()
        composeRule.onNodeWithText("The hours end after your 9:00 AM alarm.", substring = true).assertExists()
    }

    @Test fun offItSaysNothingMore() {
        composeRule.setContent { page(window(), autoOn.copy(on = false))() }
        composeRule.onNodeWithText("Set the hours automatically").assertExists()
        composeRule.onNodeWithText("10:00 PM").assertExists()
        composeRule.onNodeWithText("Tonight", substring = true).assertDoesNotExist()
    }

    @Test fun theRhythmCardDoesNotRepeatTheHours() {
        composeRule.setContent { page(window())() }
        composeRule.onNodeWithText("10:00 PM to 9:30 AM", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Sleep recording hours", ignoreCase = true).assertExists()
    }

    @Test fun profileAndGoalsNoLongerHasThem() {
        val ids = shownSettings(window()).map { it.id }
        assertFalse("night_start" in ids)
        assertFalse("night_end" in ids)
    }
}


