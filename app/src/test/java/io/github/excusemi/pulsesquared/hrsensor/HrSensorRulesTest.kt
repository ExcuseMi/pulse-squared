package io.github.excusemi.pulsesquared.hrsensor

import io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.time.LocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What is left of the Automatic of before: a phone that still has it stored, and when a night counts as read. */
@RunWith(RobolectricTestRunner::class)
class HrSensorRulesTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
    }

    @Before fun clear() { AppLog.clear(); AppLog.resetRepeats(); AppLog.clearedAt = 0 }
    @After fun clearAgain() = AppLog.clear()

    private fun said() = AppLog.recentLines().count { "Automatic is gone" in it }

    @Test fun aStoredAutomaticIsActivityAndNightTimeAfterTheQuietNight() {
        val kv = Mem().apply { put("hr_sensor", "auto") }
        assertNull("no choice any more", Mode.of("auto"))
        assertEquals("shown as value 1 from the start", Mode.WORKOUTS, HrSensor.modeIn(kv))
        // In the quiet night: nothing is written and nothing said, it stays as it is.
        assertTrue(HrSensor.settleOldAutomatic(kv, quiet = true, nowMs = 5))
        assertEquals(mapOf("hr_sensor" to "auto"), kv.m.toMap())
        assertEquals(0, said())
        // The next connection after it: the choice, in one line.
        assertFalse(HrSensor.settleOldAutomatic(kv, quiet = false, nowMs = 9))
        assertEquals(mapOf("hr_sensor" to "workouts", "hr_sensor_set_at" to "9"), kv.m.toMap())
        assertFalse(HrSensor.settleOldAutomatic(kv, quiet = false, nowMs = 12))
        assertEquals(1, said())
    }

    @Test fun anotherChoiceAndNoneStayAsTheyAre() {
        for (v in listOf("always", "workouts", "off")) {
            val kv = Mem().apply { put("hr_sensor", v) }
            assertFalse(HrSensor.settleOldAutomatic(kv, quiet = true, nowMs = 5))
            assertEquals(mapOf("hr_sensor" to v), kv.m.toMap())
        }
        val none = Mem()
        assertFalse(HrSensor.settleOldAutomatic(none, quiet = false, nowMs = 5))
        assertNull(HrSensor.modeIn(none))
        assertEquals(0, said())
    }

    /** Routines and the health messages still ask it. */
    @Test fun aNightCountsAsReadOnlyByItsOwnRecordOrAReadAfterIt() {
        val spans = listOf(NightGuard.DEFAULT)
        fun at(h: Int, m: Int = 0, day: Int = 29) = LocalDateTime.of(2026, 11, day, h, m)
        assertTrue(HrSensor.nightRead(at(9, 45), spans, true, at(8), null))
        assertFalse("a wake-up runs", HrSensor.nightRead(at(9, 45), spans, false, at(8), null))
        assertFalse("the night before", HrSensor.nightRead(at(9, 45), spans, true, at(8, day = 28), null))
        assertFalse("read before the window ended", HrSensor.nightRead(at(9, 45), spans, true, null, at(9)))
        assertTrue("read after it, no night", HrSensor.nightRead(at(9, 45), spans, true, null, at(9, 40)))
    }
}
