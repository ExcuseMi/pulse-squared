package io.github.excusemi.pulsesquared.ui.devices

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watchkept.KeptAlarm
import io.github.excusemi.pulsesquared.watchkept.KeptChanges
import io.github.excusemi.pulsesquared.watchkept.WatchKeptStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The LCD's alarm mark follows the kept alarms at once, and the opened watch (review 12-18 slice 13 L11): no wait for
 * the next hour.
 */
@RunWith(RobolectricTestRunner::class)
class LcdKeptFollowTest {
    @get:Rule val composeRule = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val a = "AA:BB:CC:DD:EE:01"
    private val b = "AA:BB:CC:DD:EE:02"
    private val clock = Clock.fixed(Instant.parse("2026-12-18T10:30:00Z"), ZoneOffset.UTC)

    @After fun close() { OpenedWatch.close(); LcdLanguage.read = saved }
    private val saved = LcdLanguage.read

    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Test fun storingKeptValuesMovesTheCount() {
        val store = WatchKeptStore(Mem())
        val before = KeptChanges.version.value
        store.alarms(a, listOf(KeptAlarm(7, 0, true)))
        assertTrue(KeptChanges.version.value > before)
    }

    @Test fun theAlarmMarkFollowsTheKeptAlarmsAndTheOpenedWatch() {
        val kept = WatchKeptStore(AppStores.LocalKeyValueStore(context))
        kept.alarms(a, listOf(KeptAlarm(7, 0, true)))
        kept.alarms(b, listOf(KeptAlarm(7, 0, false)))
        OpenedWatch.open(a)
        var info: LcdInfo? = null
        composeRule.setContent {
            CompositionLocalProvider(LocalLcdClock provides clock) {
                info = rememberLcdInfo(LcdTime.of(clock, true))
            }
        }
        composeRule.waitUntil(5_000) { info?.alarm == true }
        // The last alarm turned off: the mark goes at once, the hour unchanged.
        kept.alarms(a, listOf(KeptAlarm(7, 0, false)))
        composeRule.waitUntil(5_000) { info?.alarm == false }
        kept.alarms(a, listOf(KeptAlarm(7, 0, true)))
        composeRule.waitUntil(5_000) { info?.alarm == true }
        // Another watch opened: its own alarms.
        OpenedWatch.open(b)
        composeRule.waitUntil(5_000) { info?.alarm == false }
        assertEquals(false, info?.alarm)
    }

    /** A new weekday language shows on the next change of the kept values, not when the page is left. */
    @Test fun theWeekdayLanguageFollows() {
        var kept: String? = "FRENCH"
        LcdLanguage.read = { kept }
        var t: LcdTime? = null
        composeRule.setContent {
            CompositionLocalProvider(LocalLcdClock provides clock) { t = rememberLcdTime(ticking = false) }
        }
        composeRule.waitUntil(5_000) { t?.language == "FRENCH" }
        kept = "GERMAN"
        KeptChanges.changed()
        composeRule.waitUntil(5_000) { t?.language == "GERMAN" }
        OpenedWatch.open(b)
        kept = null
        KeptChanges.changed()
        composeRule.waitUntil(5_000) { t?.language == null }
    }
}
