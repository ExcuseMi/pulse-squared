package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.log.AppLog
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each wake-up alarm ends with one "Wake-up result" line, and the tally of the last 30 days counts rang and missed. */
@RunWith(RobolectricTestRunner::class)
class WakeResultTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store get() = WakeUpStore(context)
    private val controller get() = WakeUpRuntime.controller(context)

    @Before fun clear() {
        context.getSharedPreferences("wake_up", Context.MODE_PRIVATE).edit().clear().commit()
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // The process's one controller keeps the context it was made with: each test's application gets its own.
        WakeUpRuntime::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
        AppLog.clear()
    }

    private fun results() = AppLog.recentLines().filter { "Wake-up result: " in it }.map { it.substringAfter("Wake-up result: ") }
    private fun clock(at: Instant) = WakeUpRuntime.clock(context, at)

    private fun done(p: WakeUpProof): WakeUpProof = when (p) {
        is WakeUpProof.Steps -> p.copy(count = p.needed)
        is WakeUpProof.Sum -> p.submit(p.a + p.b)
        is WakeUpProof.Upright -> p.copy(complete = true)
        is WakeUpProof.WatchButton -> p.copy(count = p.needed)
    }

    /** The phone rings, stopped with the proof: rang on the phone, awake when stopped. */
    @Test fun aNormalRing() {
        val alarm = Instant.now().minusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        controller.handle(WakeEvent.Fire(alarm, phone = true))
        val ringing = controller.state.value as WakeState.Ringing
        controller.handle(WakeEvent.Proof(done(ringing.proof)))
        controller.handle(WakeEvent.TurnOff())
        val line = results().single()
        assertTrue(line, line.startsWith("${clock(alarm)} alarm, rang on phone, awake at "))
        assertEquals(WakeTally(1, 1, emptyList()), WakeResults.tally(store.mornings(), Instant.now()))
    }

    /** A watch-only alarm with no watch connected: the phone rings instead, turned off without a sign of being up. */
    @Test fun noWatchConnected() {
        val alarm = Instant.now().minusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        controller.handle(WakeEvent.Fire(alarm, phone = false))
        assertTrue(controller.state.value is WakeState.Ringing)
        controller.handle(WakeEvent.TurnOff())
        assertEquals(listOf("${clock(alarm)} alarm, rang on phone, no sign of being up"), results())
    }

    /**
     * The app is killed before the ring and its alarm never goes off: the next start (a planning) finds it missed,
     * once, with its result line and in the tally.
     */
    @Test fun phoneKilledBeforeTheRingIsFoundAtTheNextStart() {
        store.saveAlarms(listOf(WakeAlarm("wake-1", time = LocalTime.of(6, 45), level = WakeLevel.WATCH_THEN_PHONE,
            free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.SAME, 6 * 60 + 45))))
        val evening = ZonedDateTime.now().minusDays(1)
        val planned = (WakeUpRuntime.replan(context, evening) as WakeUpScheduler.Result.Planned).next.instant
        assertEquals(planned, store.planned)
        // Within its late margin the alarm may still come: not missed yet.
        WakeUpRuntime.replan(context, planned.plusSeconds(60).atZone(evening.zone))
        assertEquals(planned, store.planned)
        assertTrue(results().isEmpty())
        // The next start, an hour after its time.
        val start = planned.plus(Duration.ofHours(1)).atZone(evening.zone)
        WakeUpRuntime.replan(context, start)
        assertEquals(listOf("${clock(planned)} alarm, missed: it never went off (the phone was off or the app was stopped), found at the next start"), results())
        WakeUpRuntime.replan(context, start.plusMinutes(5))
        assertEquals(1, results().size)
        val tally = WakeResults.tally(store.mornings(start.toInstant()), start.toInstant())
        assertEquals(1, tally.alarms)
        assertEquals(MorningWhat.NOT_FIRED, WakeResults.missed(tally.missed.single()))
    }

    /** emu479b: an alarm found at a start as never gone off, then fired late, has one result line, not two. */
    @Test fun aLateFireAfterNeverWentOffIsNoSecondResult() {
        val alarm = Instant.now().minus(Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        WakeUpRuntime.note(context, alarm, listOf(MorningStep(alarm, MorningWhat.NOT_FIRED)))
        controller.handle(WakeEvent.Fire(alarm, phone = true))
        assertTrue("no 'came too late' after 'never went off': ${results()}", results().isEmpty())
    }

    /** The reverse order: "came too late" first, then a start that looks for passed alarms: still one line. */
    @Test fun neverWentOffIsNotFoundAfterALateFire() {
        val alarm = Instant.now().minus(Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        store.planned = alarm
        controller.handle(WakeEvent.Fire(alarm, phone = true))
        WakeUpRuntime.replan(context, ZonedDateTime.now())
        assertEquals(listOf("${clock(alarm)} alarm, missed: it came too late (the phone was off or asleep)"), results())
    }

    /** A late fire with no result yet: its one line says it came too late. */
    @Test fun aLateFireAloneHasItsResult() {
        val alarm = Instant.now().minus(Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        controller.handle(WakeEvent.Fire(alarm, phone = true))
        assertEquals(listOf("${clock(alarm)} alarm, missed: it came too late (the phone was off or asleep)"), results())
    }

    /** An alarm that fired is not missed, however late the next planning comes. */
    @Test fun aFiredAlarmIsNotMissed() {
        val alarm = Instant.parse("2026-12-09T06:45:00Z")
        assertEquals(alarm, WakeResults.passed(alarm, Instant.parse("2026-12-08T06:45:00Z"), alarm.plus(Duration.ofHours(2))))
        assertEquals(null, WakeResults.passed(alarm, alarm, alarm.plus(Duration.ofHours(2))))
        assertEquals(null, WakeResults.passed(alarm, null, alarm.plus(Duration.ofMinutes(10))))
    }

    /** The tally: the last 30 days, rang (watch, phone or both) and missed; skipped mornings and ones to come are no alarm. */
    @Test fun theTallyCounts() {
        val now = Instant.parse("2026-12-10T12:00:00Z")
        fun day(n: Long) = now.minus(Duration.ofDays(n)).minus(Duration.ofHours(5))
        fun m(n: Long, vararg what: MorningWhat) = Morning(day(n), what.map { MorningStep(day(n), it) })
        val mornings = listOf(
            m(0, MorningWhat.BUZZED, MorningWhat.STOPPED_WATCH, MorningWhat.UP),
            m(1, MorningWhat.BUZZED, MorningWhat.PHONE_RANG, MorningWhat.PROOF_SUM),
            m(2, MorningWhat.RANG, MorningWhat.SNOOZED, MorningWhat.RANG_AGAIN),
            m(3, MorningWhat.MISSED),
            m(4, MorningWhat.SKIPPED_WEEKEND),
            m(5, MorningWhat.NOT_FIRED),
            m(6, MorningWhat.WOKE_IN_WINDOW, MorningWhat.UP),
            m(7, MorningWhat.UP_BEFORE, MorningWhat.UP),
            m(31, MorningWhat.MISSED),
            Morning(now.plus(Duration.ofHours(18)), listOf(MorningStep(now, MorningWhat.NOT_WRITTEN))),
        )
        val t = WakeResults.tally(mornings, now)
        assertEquals(6, t.alarms)
        assertEquals(4, t.rang)
        assertEquals(listOf(day(3), day(5)), t.missed.map { it.alarm })
        assertEquals(RangOn.WATCH, WakeResults.rangOn(mornings[0]))
        assertEquals(RangOn.BOTH, WakeResults.rangOn(mornings[1]))
        assertEquals(RangOn.PHONE, WakeResults.rangOn(mornings[2]))
        // Up before the alarm, nothing rang: neither rung nor missed.
        assertEquals(null, WakeResults.rangOn(mornings[7]))
        assertTrue(WakeResults.notNeeded(mornings[7]))
        assertEquals(null, WakeResults.missed(mornings[7]))
        assertEquals("11:00 alarm, not needed: up before it at 10:51", WakeResults.line("11:00", mornings[7], "10:51"))
        assertEquals("11:00 alarm, rang on watch, awake at 10:51", WakeResults.line("11:00", mornings[6], "10:51"))
        assertEquals("11:00 alarm, nothing rang, no sign of being up", WakeResults.line("11:00", null, null))
    }
}
