package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.device.SEND_TIME_TAG
import io.github.excusemi.pulsesquared.ui.device.SWITCH_WATCH_TAG
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Watch tab's "Watches" and the Time page's "Send time now" are tapped rows as the other rows, not buttons. */
class DeviceActionRowsTest : ScreenshotTest() {
    private val ui = DeviceUi("CASIO GBX-H5600", 83, true)

    @Test fun noTextButtonOnTheTab() {
        composeRule.setContent { DeviceContent(ui, DeviceLinks()) }
        val buttons = composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        assertEquals(emptyList<String>(), buttons.map { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text } }.filter { it.isNotEmpty() })
        composeRule.onNodeWithTag(SWITCH_WATCH_TAG).assertHasClickAction()
        // Time is on Watch settings now, one row that opens its page; "Send time now" is there.
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.WATCH_SETTINGS_ROW_TAG).assertHasClickAction()
        composeRule.onNodeWithTag(SEND_TIME_TAG).assertDoesNotExist()
    }

    private val source = io.github.excusemi.pulsesquared.time.TimeSourceSettings()

    @Test fun theTimePageSendsAndWaitsWhileSending() {
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.device.TimeContent(source, null) }
        composeRule.onNodeWithTag(SEND_TIME_TAG).assertHasClickAction()
    }

    /** The watch away: "Send time now" is off and says why (no English exception in a snackbar, no "sent" in the log). */
    @Test fun withoutTheWatchTheRowIsOffAndSaysWhy() {
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.device.TimeContent(source, null, connected = false) }
        composeRule.onNodeWithTag(SEND_TIME_TAG).assertHasNoClickAction()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.device_send_time_away)).assertExists()
    }

    @Test fun whileSendingTheRowWaits() {
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.device.TimeContent(source, null, sending = true) }
        composeRule.onNodeWithTag(SEND_TIME_TAG).assertHasNoClickAction()
    }

    /** 14:03:27 on the phone's clock, which is 35 ms behind internet time. */
    private val phoneNow = java.time.LocalDateTime.of(2026, 11, 27, 14, 3, 26, 965_000_000).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val internet = io.github.excusemi.pulsesquared.time.ReferenceClock(35, io.github.excusemi.pulsesquared.time.TimeSource.NTP, roundTripMs = 23, phoneErrorMs = -35)
    private val lastSet = io.github.excusemi.pulsesquared.time.TimeSyncRecord(java.time.LocalDate.now().atTime(13, 3).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),io.github.excusemi.pulsesquared.time.TimeSource.NTP, 35, 23, 12, ackMs = 48, onSecond = true, ageMs = 4_000)
    private val phoneChosen = io.github.excusemi.pulsesquared.time.TimeSourceSettings(io.github.excusemi.pulsesquared.time.TimeSource.PHONE)

    @Composable private fun TimePage() = io.github.excusemi.pulsesquared.ui.device.TimeContent(source, lastSet, reference = internet, nowMs = { phoneNow })

    /** The clock to hold the watch next to goes on by itself, on the second of the reference time. */
    @Test fun theReferenceClockTicks() {
        var now = phoneNow
        composeRule.setContent { io.github.excusemi.pulsesquared.ui.device.TimeContent(source, lastSet, reference = internet, nowMs = { now }) }
        val clock = composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.device.REFERENCE_CLOCK_TAG)
        fun shown() = clock.fetchSemanticsNode().config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text }
        assertEquals("the phone's 14:03:26.965 plus 35 ms", true, ":03:27" in shown())
        now += 1_000
        composeRule.mainClock.advanceTimeBy(1_100)
        assertEquals(shown(), true, ":03:28" in shown())
    }

    /** The page says plainly when the watch was set, where the time comes from and the milliseconds: no Advanced fold. */
    @Test fun theSourceAndTheMillisecondsShowPlainly() {
        composeRule.setContent { TimePage() }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.time_accuracy_ntp, "1:03 PM")).assertExists()
        composeRule.onNodeWithText("May be up to", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Advanced", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.time_source)).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.time_detail_internet, "23", str(io.github.excusemi.pulsesquared.R.string.time_reference_phone_behind, "35"))).assertExists()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.time_detail_last, "+35")).assertExists()
    }

    @Test fun timeLight() = snap("device_time", false) { TimePage() }
    @Test fun timeDark() = snap("device_time", true) { TimePage() }
    /** The phone's clock was chosen: the clock and the source say so. */
    @Test fun timePhoneLight() = snap("device_time_phone", false) {
        io.github.excusemi.pulsesquared.ui.device.TimeContent(phoneChosen, lastSet.copy(source = io.github.excusemi.pulsesquared.time.TimeSource.PHONE), nowMs = { phoneNow })
    }
    /** Internet time was wanted and no server answered: the phone's clock, and the line says so. */
    @Test fun timeFallbackLight() = snap("device_time_fallback", false) {
        io.github.excusemi.pulsesquared.ui.device.TimeContent(source, null, reference = io.github.excusemi.pulsesquared.time.ReferenceClock(fallback = true), nowMs = { phoneNow })
    }
    @Test fun sendingLight() = snap("main_device_sending", false) { io.github.excusemi.pulsesquared.ui.device.TimeContent(source, null, sending = true, nowMs = { phoneNow }) }
}
