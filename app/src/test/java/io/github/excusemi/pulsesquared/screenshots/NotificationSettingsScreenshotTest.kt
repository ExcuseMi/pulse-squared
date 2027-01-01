package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import io.github.excusemi.pulsesquared.ui.watchhealth.NOTIFICATION_TEXT
import io.github.excusemi.pulsesquared.ui.watchhealth.NOTIFICATION_TEXT_IDS
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsContent
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationSettingsUi
import io.github.excusemi.pulsesquared.ui.watchhealth.NotificationTextGroup
import io.github.excusemi.pulsesquared.ui.watchhealth.PhoneEventAlerts
import org.avmedia.gshockapi.io.NotificationSoundCodec
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch sound and vibration: the groups (Alerts, Quiet, Other sounds), the modes shown per event,
 * Watch alerts off, a watch without vibration, an event's dialog; and Alerts' "How the watch alerts" and "Notification text".
 */
class NotificationSettingsScreenshotTest : ScreenshotTest() {
    private val words = listOf("off", "custom_per_event", "on")
    private fun cat(mode: Int, vibration: Int = mode, popUp: String? = "simple") = CategoryUi(SettingsCatalog.NOTIFICATIONS,
        SaverState(shown = listOfNotNull(popUp?.let { "notification_popup_size" to it }).toMap() + mapOf("notification_sound_mode" to words[mode], "notification_vibration_mode" to words[vibration], "notification_pattern" to "pattern_b",
            "notification_language" to "left_to_right", "notification_off_at_night" to "except_night", "button_tone" to true, "button_vibration" to false, "hourly_signal" to true)),
        TestCaps.H5600_PLAIN, connected = true)
    /** Other notifications without sound (0x7FFD), calls with sound. */
    private fun ui(mode: Int, vibration: Int = mode) =
        NotificationSettingsUi(sounds = NotificationSoundCodec.Setting(mode, vibration, 0x7FFD, 0x4002, 2))
    // Going quiet is the routine "Watch sound"; the hourly signal offers one.
    private val quiet = io.github.excusemi.pulsesquared.routines.RoutineFixtures.soundRoutine(WatchSound.DEFAULT_RULES,
        mapOf("notification_sound_mode" to "on", "notification_vibration_mode" to "on"), "Watch sound")

    @Composable private fun Screen(mode: Int, vibration: Int = mode, canVibrate: Boolean = true) =
        WithRoutineButtons(mapOf(io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.SOUND to quiet)) {
            NotificationSettingsContent(ui(mode, vibration), cat(mode, vibration), canVibrate = canVibrate)
        }

    private val toEnd: () -> Unit = { composeRule.onNodeWithText(str(R.string.alarms_hourly)).performScrollTo(); Unit }

    @Test fun custom() = snapBoth("notification_settings_custom") { Screen(NotificationSoundCodec.CUSTOM) }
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
    /** The group's own category, with the values of a watch that has both ([popUp] null: an answer without the pop-up size). */
    private fun text(popUp: String? = "simple") = CategoryUi(NOTIFICATION_TEXT,
        SaverState(shown = mapOf("notification_language" to "left_to_right") + listOfNotNull(popUp?.let { "notification_popup_size" to it })),
        TestCaps.H5600_PLAIN, connected = true)

    @Composable private fun Patterns(canVibrate: Boolean = true, mode: Int = NotificationSoundCodec.CUSTOM, text: CategoryUi = text(),
        onText: (String, Any) -> Unit = { _, _ -> }, onEvent: (Int, Boolean?, Boolean?) -> Unit = { _, _, _ -> }) =
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            BuzzPatternsContent(io.github.excusemi.pulsesquared.notifications.DndChoice.ALWAYS) {
                PhoneEventAlerts(ui(mode), onEvent, canVibrate = canVibrate)
                NotificationTextGroup(text, onText)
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

    @Test fun patterns() = snapBoth("buzz_patterns_watch") { Patterns() }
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

    // Notification text, between "How the watch alerts" and "Try on the watch".
    private val popUpRow get() = composeRule.onNodeWithTag("setting:" + settingTitle("notification_popup_size"))
    private val toTry: () -> Unit = { composeRule.onNodeWithText(str(R.string.bz_try_away)).performScrollTo(); Unit }
    private val openPopUp: () -> Unit = {
        popUpRow.performScrollTo()
        popUpRow.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }
    @Test fun textGroup() = snapBoth("buzz_patterns_text", before = toTry) { Patterns() }
    @Test @Config(qualifiers = "+nl") fun textGroupDutch() = snapBoth("buzz_patterns_text_nl", before = toTry) { Patterns() }
    private fun popUpDialog(name: String) {
        composeRule.setContent { ThemedFrame(false) { Patterns() } }
        openPopUp()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        composeRule.onNodeWithText(str(R.string.catalog_line_notification_popup_size_full)).assertExists()
        composeRule.onNodeWithText(str(R.string.catalog_line_notification_popup_size_simple)).assertExists()
    }
    @Test fun popUpChoices() = popUpDialog("buzz_patterns_popup_choice_light")
    @Test @Config(qualifiers = "+nl") fun popUpChoicesDutch() = popUpDialog("buzz_patterns_popup_choice_light_nl")

    @Test fun theTextGroupStandsBetweenHowTheWatchAlertsAndTry() {
        composeRule.setContent { Patterns() }
        fun top(id: Int) = composeRule.onNodeWithText(str(id), ignoreCase = true).fetchSemanticsNode().positionInRoot.y
        val tops = listOf(R.string.notify_group_how, R.string.notify_group_text, R.string.bz_try).map(::top)
        assertEquals(tops.sorted(), tops)
    }

    /** Picking Full sends the setting's id and value; nothing is sent by showing the page. */
    @Test fun pickingFullSendsIt() {
        val sent = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { Patterns(onText = { id, v -> sent += id to v }) }
        openPopUp()
        assertEquals(emptyList<Pair<String, Any>>(), sent)
        composeRule.onAllNodesWithText(str(R.string.catalog_opt_notification_popup_size_full)).onLast().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<Pair<String, Any>>("notification_popup_size" to "full"), sent)
    }

    /** A watch whose answer has no pop-up size: no row; the text direction stays. */
    @Test fun anAnswerWithoutThePopUpSizeHidesTheRow() {
        composeRule.setContent { Patterns(text = text(popUp = null)) }
        popUpRow.assertDoesNotExist()
        composeRule.onNodeWithText(settingTitle("notification_language")).assertExists()
    }

    private fun waiting() = text("full").let { it.copy(saver = it.saver.copy(waiting = setOf("notification_popup_size"))) }

    /** A change the watch has not taken yet says so, between the row and the try buttons; only the setting that waits. */
    @Test fun aWaitingPopUpSizeSaysSo() {
        var ui by androidx.compose.runtime.mutableStateOf(waiting())
        composeRule.setContent { Patterns(text = ui) }
        val line = composeRule.onNodeWithText(str(R.string.write_waiting_what, settingTitle("notification_popup_size")))
        fun top(n: androidx.compose.ui.test.SemanticsNodeInteraction) = n.fetchSemanticsNode().positionInRoot.y
        val tops = listOf(top(popUpRow), top(line), top(composeRule.onNodeWithText(str(R.string.bz_try), ignoreCase = true)))
        assertEquals(tops.sorted(), tops)
        ui = text("full")
        composeRule.waitForIdle()
        line.assertDoesNotExist()
    }
    @Test fun textGroupWaiting() = snapBoth("buzz_patterns_text_waiting", before = toTry) { Patterns(text = waiting()) }
    @Test @Config(qualifiers = "+nl") fun textGroupWaitingDutch() = snapBoth("buzz_patterns_text_waiting_nl", before = toTry) { Patterns(text = waiting()) }

    @Test fun aWatchWithoutTheSettingsHasNoTextGroup() {
        composeRule.setContent { NotificationTextGroup(text().copy(capabilities = TestCaps.of("GMW-B5000"))) }
        composeRule.onNodeWithText(str(R.string.notify_group_text), ignoreCase = true).assertDoesNotExist()
    }

    /** Never read, the watch away: the group says so, no row with a value the watch never gave. */
    @Test fun withoutValuesTheTextGroupSaysToConnect() {
        composeRule.setContent { NotificationTextGroup(CategoryUi(NOTIFICATION_TEXT, capabilities = TestCaps.H5600_PLAIN, read = true)) }
        composeRule.onNodeWithText(str(R.string.notify_group_text), ignoreCase = true).assertExists()
        composeRule.onNodeWithText(str(R.string.load_connect_settings)).assertExists()
        composeRule.onNodeWithText(settingTitle("notification_language")).assertDoesNotExist()
    }

    /** The whole category, as Watch sound and vibration reads it: the two rows are not on that page. */
    @Test fun watchSoundHasNoTextGroup() {
        composeRule.setContent { Screen(NotificationSoundCodec.CUSTOM) }
        composeRule.onNodeWithText(str(R.string.notify_group_text), ignoreCase = true).assertDoesNotExist()
        for (id in NOTIFICATION_TEXT_IDS) composeRule.onNodeWithText(settingTitle(id)).assertDoesNotExist()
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
