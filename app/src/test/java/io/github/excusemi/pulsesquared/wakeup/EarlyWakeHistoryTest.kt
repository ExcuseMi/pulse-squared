package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A morning that ends before its alarm (woken in the smart window) is kept, counted and shown like any other. */
@RunWith(RobolectricTestRunner::class)
class EarlyWakeHistoryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = WakeUpStore(context)
    private val now = Instant.parse("2026-11-26T08:00:00Z")

    @Before fun clear() { context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun upBeforeTheAlarmIsTheLastMorning() {
        val yesterday = WakeUpRecord(now - Duration.ofDays(1), now - Duration.ofDays(1) + Duration.ofMinutes(62))
        store.record(yesterday, now - Duration.ofHours(20))
        val early = WakeUpRecord(now + Duration.ofMinutes(13), now - Duration.ofMinutes(5))
        store.record(early, now)
        assertEquals(listOf(yesterday, early), store.history(now))
        // Up 18 minutes before the alarm: this week's morning, as 0 minutes.
        assertEquals(WakeWeek(2, 2, 31), wakeWeek(store.history(now), now.atZone(ZoneOffset.UTC)))
        assertEquals(WakeWeek(1, 1, 0), wakeWeek(listOf(early), now.atZone(ZoneOffset.UTC)))
        // The last line and the first mornings row are the same morning.
        store.addMorning(yesterday.alarm, listOf(MorningStep(yesterday.up!!, MorningWhat.UP)), now - Duration.ofHours(20))
        store.addMorning(early.alarm, listOf(MorningStep(now - Duration.ofMinutes(6), MorningWhat.WOKE_IN_WINDOW), MorningStep(early.up!!, MorningWhat.UP)), now)
        val first = Mornings.shown(store.mornings(now), now).first()
        assertEquals(store.history(now).last().alarm, first.alarm)
        assertEquals(store.history(now).last().up, first.steps.last { it.what == MorningWhat.UP }.at)
    }

    /** Through the machine: woken in the watch's window, then the alarm turned off before its time. */
    @Test fun wokenInTheWindowByTheMachineIsTheLastMorning() {
        val alarm = now + Duration.ofMinutes(20)
        val wm = WakeUpMachine(snoozes = 1, watchFirst = true) { WakeUpProof.Sum(3, 4) }
        val early = wm.window(Wake(), alarm, now - Duration.ofMinutes(10)).wake
        val signEvent = WakeEvent.Sign(true, kind = SignKind.AWAKE)
        val up = wm.sign(early, now - Duration.ofMinutes(5), strong = true, kind = SignKind.AWAKE)
        store.addMorning(alarm, Mornings.steps(early, signEvent, up, now - Duration.ofMinutes(5)), now - Duration.ofMinutes(5))
        val off = wm.turnOff(up.wake, now)
        assertEquals(WakeUpRecord(alarm, now - Duration.ofMinutes(5)), off.record)
        store.record(off.record!!, now)
        store.addMorning(alarm, Mornings.steps(up.wake, WakeEvent.TurnOff(), off, now), now)
        assertEquals(listOf(off.record), store.history(now))
        assertEquals(WakeWeek(1, 1, 0), wakeWeek(store.history(now), now.atZone(ZoneOffset.UTC)))
        assertEquals(listOf(alarm), Mornings.shown(store.mornings(now), now).map { it.alarm })
    }

    /** An alarm turned off in its early window with no sign of being up is no morning: not Last, not a no-sign row, not counted. */
    @Test fun turnedOffInTheEarlyWindowIsNoMorning() {
        val alarm = now + Duration.ofMinutes(20)
        val wm = WakeUpMachine(snoozes = 1, watchFirst = true) { WakeUpProof.Sum(3, 4) }
        val early = wm.window(Wake(), alarm, now - Duration.ofMinutes(10)).wake
        assertTrue(early.state is WakeState.Early)
        val off = wm.turnOff(early, now)
        assertEquals(WakeUpRecord(alarm, null), off.record)
        store.record(off.record!!, now)
        store.addMorning(alarm, Mornings.steps(early, WakeEvent.TurnOff(), off, now), now)
        assertEquals(emptyList<WakeUpRecord>(), store.history(now))
        assertEquals(WakeWeek(0, 0, null), wakeWeek(listOf(off.record!!), now.atZone(ZoneOffset.UTC)))
        assertEquals(emptyList<Morning>(), Mornings.shown(store.mornings(now), now))
        assertEquals(emptyList<WakeUpRecord>(), keepHistory(listOf(off.record!!), now))
    }

    /** Turned off before its time without a time up: stored, and a morning once its alarm time came. */
    @Test fun turnedOffEarlyIsAMorningAtItsAlarmTime() {
        val alarm = now + Duration.ofMinutes(20)
        store.record(WakeUpRecord(alarm, null), now)
        assertEquals(emptyList<WakeUpRecord>(), store.history(now))
        val after = alarm + Duration.ofMinutes(1)
        assertEquals(listOf(WakeUpRecord(alarm, null)), store.history(after))
        assertEquals(WakeWeek(1, 0, null), wakeWeek(store.history(after), after.atZone(ZoneOffset.UTC)))
        assertEquals(WakeWeek(1, 0, null), wakeWeek(listOf(WakeUpRecord(alarm, null)), after.atZone(ZoneOffset.UTC)))
    }

    @Test fun aRecordFarAheadIsNotKept() {
        assertEquals(emptyList<WakeUpRecord>(), keepHistory(listOf(WakeUpRecord(now + Duration.ofDays(2), now)), now))
    }
}
