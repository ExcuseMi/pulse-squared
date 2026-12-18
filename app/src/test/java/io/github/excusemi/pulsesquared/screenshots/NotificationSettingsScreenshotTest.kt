package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.WatchSound
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.patterns.BuzzPatternsContent
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsContent
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.PhoneEventAlerts
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch sound and vibration: the groups (Alerts, Quiet, Notification text, Other sounds), the modes shown per event,
 * Watch alerts off, a watch without vibration, an event's dialog; and Alert patterns' "How the watch alerts".
 */
class NotificationSettingsScreenshotTest : ScreenshotTest() {
    private val words = listOf("off", "custom_per_event", "on")
    private fun cat(mode: Int, vibration: Int = mode) = CategoryUi(SettingsCatalog.NOTIFICATIONS,
        SaverState(shown = mapOf("notification_sound_mode" to words[mode], "notification_vibration_mode" to words[vibration], "notification_pattern" to "pattern_b",
            "notification_language" to "left_to_right", "notification_off_at_night" to "except_night", "hourly_signal" to true)),
        TestCaps.H5600_PLAIN, connected = true)
    /** Other notifications without sound (0x7FFD), calls with sound. */
    private fun ui(mode: Int, vibration: Int = mode) = NotificationSettingsUi(sounds = NotificationSoundCodec.Setting(mode, vibration, 0x7FFD, 0x4002, 2))
    // Going quiet is the routine "Watch sound"; the hourly signal offers one.
    private val quiet = io.github.excusemi.pulsesquared.routines.RoutineFixtures.soundRoutine(WatchSound.DEFAULT_RULES,
        mapOf("notification_sound_mode" to "on", "notification_vibration_mode" to "on"), "Watch sound")

    @Composable private fun Screen(mode: Int, vibration: Int = mode, canVibrate: Boolean = true) =
        WithRoutineButtons(mapOf(io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.SOUND to quiet)) {
            NotificationSettingsContent(ui(mode, vibration), cat(mode, vibration), canVibrate = canVibrate)
        }

    private val toEnd: () -> Unit = { composeRule.onNodeWithText(str(R.string.alarms_hourly)).performScrollTo(); Unit }

    @Test fun customLight() = snap("notification_settings_custom", false) { Screen(NotificationSoundCodec.CUSTOM) }
    @Test fun customDark() = snap("notification_settings_custom", true) { Screen(NotificationSoundCodec.CUSTOM) }
    @Test @Config(qualifiers = "+nl") fun customDutch() = snap("notification_settings_custom_nl", false) { Screen(NotificationSoundCodec.CUSTOM) }
    @Test fun customEndLight() = snap("notification_settings_custom_end", false, before = toEnd) { Screen(NotificationSoundCodec.CUSTOM) }
    @Test @Config(qualifiers = "+nl") fun customEndDutch() = snap("notification_settings_custom_end_nl", false, before = toEnd) { Screen(NotificationSoundCodec.CUSTOM) }
    @Test fun alertsOffLight() = snap("notification_settings_alerts_off", false) { Screen(0) }
    @Test fun noVibrationLight() = snap("notification_settings_no_vibration", false) { Screen(NotificationSoundCodec.CUSTOM, canVibrate = false) }
    @Test fun noAnswerLight() = snap("notification_settings_no_answer", false) {
        NotificationSettingsContent(NotificationSettingsUi(message = "The watch did not answer. Connect the watch and try again."),
            CategoryUi(SettingsCatalog.NOTIFICATIONS, capabilities = TestCaps.H5600_PLAIN, connected = false))
    }

    /** No mode rows, no From the phone group: calls and notifications are on Alert patterns. */
    @Test fun noModeRowsAndNoPhoneGroup() {
        composeRule.setContent { Screen(NotificationSoundCodec.CUSTOM) }
        composeRule.onNodeWithText("Custom (per event)").assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.notify_event_call)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.notify_alerts_switch)).assertExists()
    }

    /** Sound On, vibration Off: every event shows sound only. */
    @Test fun modesShownPerEvent() {
        composeRule.setContent { Screen(2, 0) }
        composeRule.onNodeWithTag("setting:" + str(R.string.notify_event_step_reminder)).assert(hasText("Sound only"))
    }

    @Test fun alertsOffHidesTheEvents() {
        var to: Boolean? = null
        composeRule.setContent { NotificationSettingsContent(ui(0), cat(0), onAlerts = { to = it }) }
        composeRule.onNodeWithText(str(R.string.notify_alerts_off_sub)).assertExists()
        composeRule.onNodeWithText(str(R.string.notify_event_step_reminder)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.notify_alerts_switch)).performClick()
        assertEquals(true, to)
    }

    /** An event's dialog in a picture; then [pick] is tapped: what it sends. */
    private fun dialog(name: String, pick: String, canVibrate: Boolean = true): List<Triple<Int, Boolean?, Boolean?>> {
        val sent = mutableListOf<Triple<Int, Boolean?, Boolean?>>()
        composeRule.setContent {
            io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) {
                androidx.compose.material3.Surface {
                    NotificationSettingsContent(ui(NotificationSoundCodec.CUSTOM), cat(NotificationSoundCodec.CUSTOM),
                        onEvent = { e, so, vi -> sent += Triple(e, so, vi) }, canVibrate = canVibrate)
                }
            }
        }
        composeRule.onNodeWithTag("setting:" + str(R.string.notify_event_step_reminder)).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/${name}_light.png")
        composeRule.onAllNodesWithText(pick).onLast().performClick()
        return sent
    }

    @Test fun choiceDialog() = assertEquals(listOf(Triple(4, false, true)), dialog("notification_settings_choice", "Vibration only"))
    /** A watch without vibration: "Sound" and "Off" only, the vibration never written. */
    @Test fun noVibrationDialog() = assertEquals(listOf(Triple(4, false, null)), dialog("notification_settings_choice_no_vibration", "Off", canVibrate = false))

    // Alert patterns with "How the watch alerts".
    @Composable private fun Patterns(canVibrate: Boolean = true, mode: Int = NotificationSoundCodec.CUSTOM, onEvent: (Int, Boolean?, Boolean?) -> Unit = { _, _, _ -> }) =
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            BuzzPatternsContent(io.github.excusemi.pulsesquared.notifications.BuzzPattern.DEFAULTS) {
                PhoneEventAlerts(ui(mode), onEvent, canVibrate = canVibrate)
            }
        }

    @Test fun alertsOffTheRowsWaitWithTheNote() {
        composeRule.setContent { PhoneEventAlerts(ui(0)) }
        composeRule.onNodeWithText(str(R.string.notify_how_alerts_off)).assertExists()
        // Shown disabled: TalkBack reads them as disabled, and a tap does nothing.
        for (row in listOf(R.string.notify_how_calls, R.string.notify_how_notifications)) {
            composeRule.onNodeWithTag("setting:" + str(row)).assertIsNotEnabled().assertHasNoClickAction()
        }
    }

    @Test fun alertsOnTheRowsAreEnabled() {
        composeRule.setContent { PhoneEventAlerts(ui(NotificationSoundCodec.CUSTOM)) }
        for (row in listOf(R.string.notify_how_calls, R.string.notify_how_notifications)) {
            composeRule.onNodeWithTag("setting:" + str(row)).assertIsEnabled().assertHasClickAction()
        }
    }

    @Test fun patternsAlertsOffLight() = snap("buzz_patterns_watch_alerts_off", false) { Patterns(mode = 0) }

    @Test fun thePageReadsAgainWhenItShows() {
        var resumed = 0
        composeRule.setContent { PhoneEventAlerts(ui(NotificationSoundCodec.CUSTOM), onResume = { resumed++ }) }
        composeRule.waitForIdle()
        assertEquals(1, resumed)
    }

    @Test fun patternsLight() = snap("buzz_patterns_watch", false) { Patterns() }
    @Test fun patternsDark() = snap("buzz_patterns_watch", true) { Patterns() }
    @Test @Config(qualifiers = "+nl") fun patternsDutch() = snap("buzz_patterns_watch_nl", false) { Patterns() }
    @Test fun patternsNoVibration() = snap("buzz_patterns_watch_no_vibration", false) { Patterns(canVibrate = false) }

    /** Calls reads Sound only, Notifications Vibration only (sound 0x7FFD, vibration 0x4002); no Off is offered; a pick sends event 1. */
    @Test fun patternsRowsSendTheWatchBits() {
        val sent = mutableListOf<Triple<Int, Boolean?, Boolean?>>()
        composeRule.setContent { Patterns { e, so, vi -> sent += Triple(e, so, vi) } }
        composeRule.onNodeWithTag("setting:" + str(R.string.notify_how_notifications)).assert(hasText("Vibration only"))
        composeRule.onNodeWithTag("setting:" + str(R.string.notify_how_calls)).assert(hasText("Sound only"))
        composeRule.onNodeWithTag("setting:" + str(R.string.notify_how_notifications)).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Off").assertDoesNotExist()
        composeRule.onAllNodesWithText("Sound and vibration").onLast().performClick()
        assertEquals(listOf(Triple(1, true, true)), sent)
    }

    /** emu476: with the watch's value not read the group was just gone; it says why in its place. */
    @Test fun notReadTheGroupSaysWhy() {
        val note = str(R.string.watchset_no_answer_connect)
        composeRule.setContent { PhoneEventAlerts(io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsUi(message = note)) }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.watchhealth.PHONE_ALERTS_NOT_READ_TAG).assertExists()
        composeRule.onNodeWithText(note).assertExists()
    }

    @Test fun notReadWithTheWatchAwaySaysToConnect() {
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.design.LocalWatchConnected provides false) {
                PhoneEventAlerts(io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsUi())
            }
        }
        composeRule.onNodeWithText(str(R.string.load_not_connected)).assertExists()
    }
}
