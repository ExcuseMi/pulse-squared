package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.notifications.WeekendWindow
import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.wakeup.SmartValue
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SmartAlarmPlannerTest {
    /** The plan is for the watch that is connected, not for the one the app showed last. */
    @Test fun aConnectionIsPlannedForTheWatchThatIsConnected() {
        assertEquals("gshock-bbbb", SmartAlarmRunner.connectedKey("gshock-bbbb", "gshock-aaaa"))
        assertEquals("gshock-aaaa", SmartAlarmRunner.connectedKey(null, "gshock-aaaa"))
        assertEquals("gshock-aaaa", SmartAlarmRunner.connectedKey("", "gshock-aaaa"))
    }

    @Test fun theDefaultWeekendLeavesMondayAWorkDay() {
        // Fri 18:00 to Mon 07:00 (the default): only Saturday and Sunday are free.
        val def = FreeDays(WeekendWindow())
        assertEquals(DayKind.WORK, SmartAlarmPlanner.kindOf(LocalDate.of(2026, 11, 27), def))
        assertEquals(DayKind.WEEKEND, SmartAlarmPlanner.kindOf(LocalDate.of(2026, 11, 28), def))
        assertEquals(DayKind.WEEKEND, SmartAlarmPlanner.kindOf(LocalDate.of(2026, 11, 29), def))
        assertEquals(DayKind.WORK, SmartAlarmPlanner.kindOf(LocalDate.of(2026, 11, 30), def))
        assertEquals(DayKind.HOLIDAY, SmartAlarmPlanner.kindOf(LocalDate.of(2026, 11, 28), FreeDays(WeekendWindow(), Holiday(LocalDate.of(2026, 11, 28)))))
    }

    @Test fun storeRoundTrips() {
        val mem = HashMap<String, String>()
        val kv = object : io.github.excusemi.pulsesquared.watch.KeyValueStore {
            override fun get(key: String) = mem[key]
            override fun put(key: String, value: String) { mem[key] = value }
            override fun delete(key: String) { mem.remove(key) }
            override fun keys() = mem.keys.toSet()
            override fun putAll(values: Map<String, String?>) { values.forEach { (k, v) -> if (v == null) mem.remove(k) else mem[k] = v } }
        }
        val store = SmartAlarmStore(io.github.excusemi.pulsesquared.watch.WatchStore(kv))
        val s = WatchAlarmState(Held(SmartValue(true, 390, 30), SmartValue(false, 0), null), 3, Held(SlotValue(true, 408), attempted = SlotValue(false, 408)), failed = true, seenAt = 1_764_200_000_000L)
        store.save("w1", s)
        assertEquals(s, store.load("w1"))
        assertEquals(WatchAlarmState(), store.load("w2"))
        store.save("w1", WatchAlarmState())
        assertEquals(WatchAlarmState(), store.load("w1"))
    }

    /** Alarm 08:00 wants the smart alarm on: its read gave nothing, or no alarm slot is free for the backup: not written (the morning shows it). */
    @Test fun nothingWrittenCountsAsNotWrittenWhenWanted() {
        assertEquals(false, SmartAlarmRunner.writtenWithout(true))
        // Nothing wanted on (no wake-up alarm, or only turning off): nothing is missing.
        assertEquals(true, SmartAlarmRunner.writtenWithout(false))
        assertEquals(true, SmartAlarmRunner.writtenWithout(null))
    }
}
