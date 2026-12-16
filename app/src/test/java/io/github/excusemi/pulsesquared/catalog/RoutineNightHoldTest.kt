package io.github.excusemi.pulsesquared.catalog

import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationSetting
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchKeys
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Routines run at night. Only the steps that would break the watch's sleep detection wait: the
 * basic packet 0x13 (it carries the night hours) and the heart rate measurement are held until the night is read
 * ("held until the night is read") and sent once after the night read; every other write goes ("night write allowed").
 * The night window is 23:00 to 07:00, the guard holds until 09:00 when the night is not read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoutineNightHoldTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val watch = WatchKeys.of("AA:AA:AA:AA:AA:01")
    private val logs = mutableListOf<String>()
    private val guardLines = mutableListOf<String>()
    private val written = mutableListOf<Pair<String, Any>>()
    private val light = SettingsCatalog.find("auto_light")!!

    @Before fun setUp() {
        NightGuard.install { null }
        NightGuard.log = { guardLines += it }
        NightGuard.known = { mapOf("bedtime" to "23:00", "wake_time" to "07:00") }
    }

    @After fun tearDown() {
        NightGuard.reset()
        NightRefusals.clear()
    }

    private fun at(h: Int, m: Int = 0) { NightGuard.clock = { LocalTime.of(h, m) } }

    private fun kotlinx.coroutines.test.TestScope.queue(connected: () -> Boolean = { true }) = SettingQueue(
        WaitingStore(WatchStore(Mem())), read = { emptyMap() }, write = { s, v -> written += s.id to v; WriteOutcome.Done },
        watch = { watch }, connected = connected, busy = { false }, scope = backgroundScope, log = { logs += it }, refused = { },
    )

    @Test fun aRoutinesLightIsHeldAcrossMidnightAndSentOnceAfterTheNight() = runTest {
        val q = queue()
        // A minute before the window: written now, nothing held.
        at(22, 59)
        assertNull(q.holdUntilNightRead(light, false, watch))
        // Asleep at 23:10: the routine's "light off" waits.
        at(23, 10)
        assertNotNull(q.holdUntilNightRead(light, false, watch))
        assertEquals(Waiting(false), q.of(watch)["auto_light"])
        // Each check of the routine after midnight: the same value, said once.
        at(0, 30)
        assertNotNull(q.holdUntilNightRead(light, false, watch))
        at(9, 0)
        assertNotNull(q.holdUntilNightRead(light, false, watch))
        assertEquals(1, logs.count { it.startsWith("Settings: auto_light false held until the night is read") })
        // The watch reconnects inside the quiet night: still held, not written, not dropped.
        q.send()
        assertEquals(emptyList<Pair<String, Any>>(), written)
        // The guard is over (09:01, 2 h after the window's last minute 07:00): sent once.
        at(9, 1)
        q.send()
        q.send()
        assertEquals(listOf("auto_light" to false), written)
        assertTrue(logs.toString(), logs.any { it.startsWith("Settings: auto_light written after the night read") })
    }

    @Test fun aRuleSwitchKeptForAnAwayWatchIsHeldAtNightNotDropped() = runTest {
        val q = queue()
        // Kept by day for the watch that is away (a "When" rule of the hourly signal).
        at(21, 0)
        val signal = SettingsCatalog.find("hourly_signal")!!
        assertTrue(q.keepFor(watch, signal, false, auto = false))
        // It comes back at 02:00: held for the night read, then sent.
        at(2, 0)
        q.send()
        assertEquals(emptyList<Pair<String, Any>>(), written)
        assertEquals(Waiting(false), q.of(watch)["hourly_signal"])
        at(9, 5)
        q.send()
        assertEquals(listOf("hourly_signal" to false), written)
    }

    @Test fun anEventRoutineHoldsOnlyTheSleepHoursSettings() {
        val values = mapOf<String, Any>("auto_light" to false, "hourly_signal" to false, "hr_measurement" to "always", "watch_face" to "custom", "notification_sound" to "silent")
        at(2, 0)
        assertEquals(setOf("auto_light", "hourly_signal", "hr_measurement"), AutomationSetting.NightHold.of(values, watch).keys)
        // The face and the sound go at night, each said as allowed.
        assertNull(NightGuard.refusalNow(setOf("watch_face"), watch))
        assertTrue(guardLines.toString(), guardLines.any { it.startsWith("night write allowed: watch face") })
        // By day nothing is held; at the window's edges as the guard says.
        at(12, 0)
        assertEquals(emptyMap<String, Any>(), AutomationSetting.NightHold.of(values, watch))
        at(22, 59)
        assertEquals(emptyMap<String, Any>(), AutomationSetting.NightHold.of(values, watch))
        at(23, 0)
        assertEquals(3, AutomationSetting.NightHold.of(values, watch).size)
    }
}
