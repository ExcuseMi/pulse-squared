package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
    private val plan = io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Plan(23 * 60 + 15, 7 * 60, 19 * 60 + 30, 7 * 60 + 30, 22 * 60 + 15, 7,
        io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Source.WATCH, full = true, day = LocalDate.of(2026, 12, 3), bed = 23 * 60 + 20, wake = 7 * 60 + 5)
    private fun page(ui: CategoryUi, auto: io.github.excusemi.pulsesquared.ui.sleep.AutoWindowUi? = null) = @androidx.compose.runtime.Composable {
        SleepContent(nights, today, sleepWindow = { SleepWindowCard(ui, auto) { _, _ -> } })
    }
    private val autoOn = io.github.excusemi.pulsesquared.ui.sleep.AutoWindowUi(true, plan)
    // The card is the page's last: to the bottom, so the switch and the four rows under it are in the picture.
    private val toAuto = { repeat(3) { composeRule.onNodeWithTag("sleep-window").performScrollTo().performTouchInput { swipeUp() } } }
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

    // The hours are on the watch: the plain case of the pictures.
    private val onWatch = mapOf("night_start" to "19:30", "night_end" to "07:30", "bedtime" to "23:20", "wake_time" to "07:05")
    @Test fun automaticOnWatchLight() = snap("sleep_window_auto_on_watch", false, before = toAuto, content = page(window(shown = onWatch), autoOn))
    @Test @Config(qualifiers = "+de") fun automaticOnWatchGerman() = snap("sleep_window_auto_on_watch_de", false, before = toAuto, content = page(window(shown = onWatch), autoOn))

    @Test fun theAutomaticHoursNotOnTheWatchYetAreSaidOnceUnderTheSwitch() {
        composeRule.setContent { page(window(), autoOn)() }
        composeRule.onNodeWithText("Track my nights automatically").assertExists()
        composeRule.onNodeWithText("New recording hours: 7:30 PM to 7:30 AM. They go to the watch after 2:00 PM, with the watch connected. For the app your night starts at 10:15 PM.").assertExists()
        // The four rows show what the watch has and say nothing themselves.
        composeRule.onAllNodesWithText("10:00 PM").assertCountEquals(1)
        composeRule.onAllNodesWithText("9:30 AM").assertCountEquals(1)
        composeRule.onAllNodesWithText("Set automatically", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("not on the watch yet", substring = true).assertCountEquals(0)
    }

    @Test fun theAutomaticHoursDueNowWaitOnlyForTheWatch() {
        composeRule.setContent { page(window(), autoOn.copy(wait = io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Wait.WATCH))() }
        composeRule.onNodeWithText("New recording hours: 7:30 PM to 7:30 AM. They go to the watch as soon as it is connected. For the app your night starts at 10:15 PM.").assertExists()
    }

    @Test fun theAutomaticHoursOnTheWatchSayWhatTheyDoAndNothingAboutAPlan() {
        composeRule.setContent { page(window(shown = onWatch), autoOn)() }
        composeRule.onNodeWithText("Starts early, so an early night is not missed: the watch records from 7:30 PM to 7:30 AM, 12 hours around your usual sleep. " +
            "For the app your night starts at 10:15 PM. Set on 3 Dec.").assertExists()
        composeRule.onAllNodesWithText("7:30 PM").assertCountEquals(1)
        composeRule.onAllNodesWithText("11:20 PM").assertCountEquals(1)
        composeRule.onAllNodesWithText("go to the watch", substring = true).assertCountEquals(0)
    }

    @Test fun onlyTheUsualTimesNotOnTheWatchYetAreNamedAlone() {
        composeRule.setContent { page(window(shown = onWatch + ("bedtime" to "22:00")), autoOn)() }
        composeRule.onNodeWithText("Your usual times: 11:20 PM and 7:05 AM. They go to the watch after 2:00 PM, with the watch connected.", substring = true).assertExists()
        composeRule.onAllNodesWithText("New recording hours", substring = true).assertCountEquals(0)
    }

    /** The switch is the card's first row, above the four times. */
    @Test fun theSwitchPromisesNoMoreThanUpToTwelveHours() {
        composeRule.setContent { page(window(shown = onWatch), autoOn)() }
        composeRule.onNodeWithText("The watch records up to 12 hours around your usual sleep").assertExists()
    }

    @Test fun theSwitchComesFirst() {
        composeRule.setContent { page(window(shown = onWatch), autoOn)() }
        val top = { n: androidx.compose.ui.test.SemanticsNodeInteraction -> n.fetchSemanticsNode().positionInRoot.y }
        org.junit.Assert.assertTrue(top(composeRule.onNodeWithText("Track my nights automatically")) < top(composeRule.onNodeWithText("7:30 PM")))
    }

    /** No block yet, in the quiet night: the first one waits for the night's read. */
    private val untilRead = io.github.excusemi.pulsesquared.ui.sleep.AutoWindowUi(true, null, io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Wait.SLEEP)
    @Test fun untilReadEnglish() = snapBoth("sleep_window_until_read", before = toAuto, content = page(window(), untilRead))
    @Test @Config(qualifiers = "+nl") fun untilReadDutch() = snapBoth("sleep_window_until_read_nl", before = toAuto, content = page(window(), untilRead))
    @Test fun inTheQuietNightItWaitsForTheRead() {
        composeRule.setContent { page(window(), untilRead)() }
        composeRule.onNodeWithText("The hours are set once your sleep is read from the watch.").assertExists()
        // No block: the rows are the watch's own, to change by hand.
        composeRule.onNodeWithText("10:00 PM").assertExists()
    }

    @Test fun hoursNotOnTheWatchInTheQuietNightWaitForTheRead() {
        composeRule.setContent { page(window(), autoOn.copy(wait = io.github.excusemi.pulsesquared.nightwindow.AutoNightWindow.Wait.SLEEP))() }
        composeRule.onNodeWithText("New recording hours: 7:30 PM to 7:30 AM. They go to the watch once your sleep is read from it. For the app your night starts at 10:15 PM.").assertExists()
    }
}
