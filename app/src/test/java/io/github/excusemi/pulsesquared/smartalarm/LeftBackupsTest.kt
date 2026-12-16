package io.github.excusemi.pulsesquared.smartalarm

import io.github.excusemi.pulsesquared.wakeup.Held
import io.github.excusemi.pulsesquared.wakeup.SlotValue
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LeftBackupsTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val now = "gshock-aabbccddee01"
    private val earlier = "gshock-aabbccddee02"
    private val other = "gshock-aabbccddee03"
    private val paired = listOf("AA:BB:CC:DD:EE:01", "AA:BB:CC:DD:EE:03")

    private fun kv() = Mem().also { kv ->
        val s = SmartAlarmStore(WatchStore(kv))
        s.save(now, WatchAlarmState(slot = 3, backup = Held(SlotValue(true, 9 * 60 + 33))))
        s.save(earlier, WatchAlarmState(slot = 2, backup = Held(SlotValue(true, 6 * 60 + 48))))
        s.save(other, WatchAlarmState(slot = 4, backup = Held(SlotValue(true, 7 * 60 + 3))))
    }

    @Test fun onlyTheBackupsOfWatchesNotPairedNowAreLeft() {
        val kv = kv()
        assertEquals(listOf(LeftBackups.Left(earlier, 2, SlotValue(true, 6 * 60 + 48))), LeftBackups(kv).of(now, paired))
    }

    @Test fun aFailedWriteCountsAndAnOffBackupDoesNot() {
        val kv = kv()
        val s = SmartAlarmStore(WatchStore(kv))
        s.save(earlier, WatchAlarmState(slot = 2, backup = Held(SlotValue(false, 0), attempted = SlotValue(true, 6 * 60 + 48))))
        assertEquals(listOf(LeftBackups.Left(earlier, 2, SlotValue(true, 6 * 60 + 48))), LeftBackups(kv).of(now, paired))
        s.save(earlier, WatchAlarmState(slot = 2, backup = Held(SlotValue(false, 0))))
        assertEquals(emptyList<LeftBackups.Left>(), LeftBackups(kv).of(now, paired))
    }

    @Test fun settledBackupsAreForgotten() {
        val kv = kv()
        LeftBackups(kv).forget(listOf(earlier))
        assertEquals(emptyList<LeftBackups.Left>(), LeftBackups(kv).of(now, paired))
        assertNull(SmartAlarmStore(WatchStore(kv)).load(earlier).slot)
        // The watch's own state stays.
        assertEquals(3, SmartAlarmStore(WatchStore(kv)).load(now).slot)
    }

    @Test fun theAlarmsSetInTheAppAreKeptPerWatch() {
        val own = OwnAlarms(WatchStore(Mem()))
        assertEquals(emptyMap<Int, Int>(), own.load(now))
        own.record(now, mapOf(2 to 7 * 60 + 3))
        own.record(now, mapOf(1 to 6 * 60, 2 to 8 * 60))
        assertEquals(mapOf(1 to 6 * 60, 2 to 8 * 60), own.load(now))
        assertEquals(emptyMap<Int, Int>(), own.load(other))
        assertEquals(emptyMap<Int, Int>(), OwnAlarms.decode("x,1:,:3"))
    }
}
