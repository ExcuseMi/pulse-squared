package io.github.excusemi.pulsesquared.ui.alarms

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.mockk.mockk
import org.avmedia.gshockapi.io.SmartAlarmCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The smart alarm lives on the Alarms tab, for the H5600 family only, and no longer in Watch health settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class SmartAlarmCardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theAlarmsPageHasTheSmartAlarmForTheH5600FamilyOnly() {
        assertTrue(smartAlarmShownFor("CASIO GBX-H5600"))
        assertTrue(smartAlarmShownFor("CASIO DW-H5600"))
        assertFalse(smartAlarmShownFor("CASIO GW-B5600"))
        assertFalse(smartAlarmShownFor("CASIO OCW-S7000"))
        assertFalse(smartAlarmShownFor(""))
    }

    @Test fun theSmartAlarmShowsTimeOnSnoozeAndWakeWindow() {
        val smart = io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.ALARMS,
            io.github.excusemi.pulsesquared.catalog.SaverState(shown = mapOf("smart_alarm" to true, "smart_alarm_time" to "06:30", "smart_alarm_window_min" to 30, "smart_alarm_snooze" to false)),
            io.github.excusemi.pulsesquared.catalog.TestCaps.H5600_PLAIN, connected = true)
        rule.setContent { WatchAlarmsSection(WatchAlarmsUi(smart = smart)) }
        rule.onNodeWithText("SMART ALARM").assertIsDisplayed()
        // The phone of the test shows 12 hours, so the row does too.
        rule.onNodeWithText("6:30 AM").assertIsDisplayed()
        rule.onNodeWithText("Snooze").assertIsDisplayed()
        rule.onNodeWithText("30 min").assertIsDisplayed()
    }

    /** While a wake-up alarm is on it sets the smart alarm and the backup slot: both read-only, saying who sets them. */
    @Test fun aWakeUpAlarmThatIsOnMakesTheSmartAlarmAndTheBackupReadOnly() {
        val smart = io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(io.github.excusemi.pulsesquared.catalog.SettingsCatalog.ALARMS,
            io.github.excusemi.pulsesquared.catalog.SaverState(shown = mapOf("smart_alarm" to true, "smart_alarm_time" to "06:30", "smart_alarm_window_min" to 30, "smart_alarm_snooze" to false)),
            io.github.excusemi.pulsesquared.catalog.TestCaps.H5600_PLAIN, connected = true)
        val changes = mutableListOf<String>()
        val alarms = List(4) { org.avmedia.gshockapi.model.Alarm(7, it, true) }
        rule.setContent { WatchAlarmsSection(WatchAlarmsUi(alarms, smart = smart, managed = true, backupSlot = 3),
            WatchAlarmsEvents(onToggle = { i, _ -> changes += "alarm $i" }, onSmart = { id, _ -> changes += id })) }
        // One line says who sets the smart alarm, its values in short; its rows show on a tap, read-only.
        rule.onAllNodesWithText("Set by your wake-up alarm").assertCountEquals(1)
        rule.onNodeWithTag("setting:Smart alarm").assertDoesNotExist()
        // The backup slot says why its time is 3 min after the wake-up alarm.
        rule.onNodeWithText("Backup for your 7:00 AM wake-up alarm: rings 3 min later, unless you are already up").assertIsDisplayed()
        rule.onNodeWithTag(SET_BY_WAKEUP_TAG).performClick()
        rule.onNodeWithText("Hide").assertIsDisplayed()
        rule.onNodeWithTag("setting:Smart alarm").performClick()
        rule.onNodeWithTag("alarm:3").performClick()
        assertEquals(emptyList<String>(), changes)
    }

    /** The Alarms page counts the watch's own alarms in one line: the backup only while a wake-up alarm is on. */
    @Test fun theWatchSlotsAreCountedInOneLine() {
        val a = listOf(org.avmedia.gshockapi.model.Alarm(6, 45, true), org.avmedia.gshockapi.model.Alarm(8, 0, false),
            org.avmedia.gshockapi.model.Alarm(12, 30, false), org.avmedia.gshockapi.model.Alarm(7, 3, true))
        assertEquals(WatchSlotsCount(true, 1, 2), WatchSlotsCount.of(a, managed = true, backupSlot = 3))
        assertEquals(WatchSlotsCount(false, 2, 2), WatchSlotsCount.of(a, managed = false, backupSlot = 3))
        assertEquals(null, WatchSlotsCount.of(emptyList(), managed = true, backupSlot = 3))
        rule.setContent { androidx.compose.material3.Text(watchSlotsLine(WatchSlotsCount(true, 1, 2))) }
        rule.onNodeWithText("1 used as a backup, 1 on, 2 free").assertIsDisplayed()
    }

    @Test fun watchHealthSettingsNoLongerHasTheSmartAlarm() {
        val health = io.github.excusemi.pulsesquared.catalog.SettingsCatalog.HEALTH
        assertFalse(health.settings.any { it.id.startsWith("smart_alarm") })
        rule.setContent { io.github.excusemi.pulsesquared.ui.catalog.CategoryContent(io.github.excusemi.pulsesquared.ui.catalog.CategoryUi(health,
            capabilities = io.github.excusemi.pulsesquared.catalog.TestCaps.H5600_PLAIN, connected = true)) }
        rule.onNodeWithText("Smart alarm", substring = true).assertDoesNotExist()
    }
}
