package io.github.excusemi.pulsesquared.nightwindow

import io.github.excusemi.pulsesquared.catalog.WriteOutcome
import io.github.excusemi.pulsesquared.utils.NightGuard
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Asleep in the evening before the night window: the window starts then, within 12 h, and comes back after the night. */
class EarlyNightTest {
    private fun t(h: Int, m: Int = 0, day: Int = 7) = LocalDateTime.of(2026, 12, day, h, m)
    private val start = 22 * 60
    private val end = 9 * 60

    @Test fun eveningOnlyFromThreeHoursBeforeTheWindow() {
        assertEquals("asleep at 20:32, now 20:34: from 20:30, the end 08:30 for 12 h",
            EarlyNight.Move(20 * 60 + 30, 8 * 60 + 30, start, end), EarlyNight.move(t(20, 34), t(20, 32), start, end))
        assertEquals("21:30 is within 12 h: the end stays", EarlyNight.Move(21 * 60 + 30, end, start, end), EarlyNight.move(t(21, 31), t(21, 30), start, end))
        assertNull("an afternoon nap", EarlyNight.move(t(16, 0), t(15, 50), start, end))
        assertNull("asleep since the afternoon, still asleep at 19:30", EarlyNight.move(t(19, 30), t(18, 30), start, end))
        assertNull("inside the window", EarlyNight.move(t(22, 30), t(22, 20), start, end))
        assertNull("after midnight", EarlyNight.move(t(1, 0, day = 8), t(0, 50, day = 8), start, end))
        assertEquals("a window starting after midnight", EarlyNight.Move(23 * 60, 7 * 60, 60, 7 * 60), EarlyNight.move(t(23, 2), t(23, 0), 60, 7 * 60))
    }

    @Test fun theSetWindowComesBackAfterTheNightUnlessItChanged() {
        val m = EarlyNight.Move(20 * 60 + 30, 8 * 60 + 30, start, end)
        assertEquals("the quiet night holds", EarlyNight.Restore.WAIT, EarlyNight.restoreDue(t(9, 30, 8), m, true, m.start, m.end))
        assertEquals("over, but within the night's hours (until 11:00)", EarlyNight.Restore.WAIT, EarlyNight.restoreDue(t(10, 0, 8), m, false, m.start, m.end))
        assertEquals(EarlyNight.Restore.WRITE, EarlyNight.restoreDue(t(11, 2, 8), m, false, m.start, m.end))
        assertEquals("other hours set meanwhile", EarlyNight.Restore.DROP, EarlyNight.restoreDue(t(11, 2, 8), m, false, 23 * 60, 7 * 60))
    }

    // ---- The run, with the night guard ----

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val lines = ArrayList<String>()
    private val store = EarlyNightRunner.Store(WatchStore(Mem()))
    private var onWatch: Map<String, Any?> = mapOf("night_start" to "22:00", "night_end" to "09:00")
    private val writes = ArrayList<Map<String, String>>()
    /** A write as the catalog does it: refused by the night guard when it holds. */
    private val fake = object : EarlyNightRunner.Io {
        override fun known() = onWatch
        override suspend fun write(values: Map<String, String>): Map<String, WriteOutcome> {
            NightGuard.refusalNow(values.keys, "w")?.let { why -> return values.mapValues { WriteOutcome.Failed(why) } }
            writes += values
            onWatch = onWatch + values
            return values.mapValues { WriteOutcome.Done }
        }
    }
    private var asleep: LocalDateTime? = null

    private fun at(time: LocalDateTime) {
        NightGuard.date = { time.toLocalDate() }
        NightGuard.clock = { LocalTime.of(time.hour, time.minute) }
    }

    private suspend fun tick(now: LocalDateTime) {
        at(now)
        EarlyNightRunner.run(store, "w", now, NightGuard.quiet("w"), NightGuard.phoneAsleepSince(), fake)
    }

    @Before fun setUp() {
        NightGuard.install { null }
        NightGuard.known = { onWatch }
        NightGuard.phoneAsleepSince = { asleep }
        EarlyNightRunner.log = { lines += it }
    }

    @After fun tearDown() {
        NightGuard.reset()
        EarlyNightRunner.log = { io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, it) }
    }

    @Test fun asleepAtHalfPastEightTheWindowStartsThenOneWriteAndBackAfterTheNight() = runBlocking {
        tick(t(20, 0))
        assertTrue("awake: nothing", writes.isEmpty())
        asleep = t(20, 32)
        at(t(20, 34))
        assertEquals("the quiet night holds from the asleep", NightGuard.Side.PHONE, NightGuard.quiet("w")?.by)
        assertTrue("another 0x13 write is refused", NightGuard.refusalNow(setOf("auto_light"), "w") != null)
        assertTrue("the night window too, without the permit", NightGuard.refusalNow(NightGuard.NIGHT, "w") != null)
        tick(t(20, 34))
        assertEquals(listOf(mapOf("night_start" to "20:30", "night_end" to "08:30")), writes)
        assertEquals("Early night: asleep at 20:32 before the night window, it starts now: 20:30 to 08:30 (was 22:00 to 09:00), " +
            "the end earlier to stay within 12 h; the set hours come back after the night [w]", lines.last())
        assertTrue("the permit is gone", NightGuard.refusalNow(NightGuard.NIGHT, "w") != null)
        tick(t(20, 40))
        tick(t(23, 0))
        assertEquals("one write an evening", 1, writes.size)
        // Up in the morning: the quiet night is over by the phone's wake-up after the window; the set hours at 10:31.
        asleep = null
        NightGuard.phoneWokeAt = { t(8, 40, day = 8) }
        tick(t(9, 30, day = 8))
        assertEquals("still within the night's hours", 1, writes.size)
        tick(t(11, 2, day = 8))
        assertEquals(mapOf("night_start" to "22:00", "night_end" to "09:00"), writes.last())
        assertEquals("Early night: the night window back to 22:00 to 09:00 [w]", lines.last())
        assertNull(store.move("w"))
    }

    @Test fun theWatchsOwnWindowAlreadyStartedNoWrite() = runBlocking {
        onWatch = mapOf("night_start" to "20:00", "night_end" to "08:00")
        asleep = t(20, 30)
        tick(t(20, 32))
        assertTrue(writes.isEmpty())
        NightGuard.permitEarlyStart("w")
        at(t(20, 33))
        assertTrue("inside the window the permit does not open the guard", NightGuard.refusalNow(NightGuard.NIGHT, "w") != null)
    }
}
