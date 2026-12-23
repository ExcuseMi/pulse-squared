package io.github.excusemi.pulsesquared.wakeup

import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import io.github.excusemi.pulsesquared.smartalarm.FreeRule
import io.github.excusemi.pulsesquared.smartalarm.Mode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The morning record: what each event of the alarm adds, and how the list is kept. */
class MorningsTest {
    private val alarm = Instant.parse("2026-11-29T08:00:00Z")
    private var now = alarm
    private val noted = mutableListOf<Pair<Instant, MorningStep>>()

    private val port = object : WakeUpController.Port {
        override fun keepRunning() = Unit
        override fun snoozeAlarm(at: Instant?) = Unit
        override fun backupAlarm(at: Instant?) = Unit
        override fun record(r: WakeUpRecord) = Unit
        override fun capped(alarm: Instant) = Unit
        override fun missed(alarm: Instant) = Unit
        override fun replan() = Unit
        override fun morning(alarm: Instant, steps: List<MorningStep>) { steps.forEach { noted += alarm to it } }
    }
    private val memory = object : WakeUpController.Memory {
        var kept: String? = null
        override fun load() = WakeCodec.decode(kept)
        override fun save(w: Wake) { kept = WakeCodec.encode(w) }
    }

    private fun controller(watch: Boolean, snoozes: Int = 1, awakeCheck: Boolean = false, proof: () -> WakeUpProof = { WakeUpProof.Steps(20) }) =
        WakeUpController(port, memory, { WakeUpMachine(snoozes, watchFirst = true, watchConnected = watch, awakeCheck = awakeCheck, newProof = proof) }, { now })

    private fun at(min: Long, sec: Long = 0) { now = alarm + Duration.ofMinutes(min).plusSeconds(sec) }
    private fun whats() = noted.map { it.second.what }

    @Test fun todaysMorningWatchThenPhoneThenTurnedOff() {
        val c = controller(watch = true)
        c.handle(WakeEvent.Fire(alarm, phone = true))
        at(5); c.handle(WakeEvent.Tick)
        at(6, 30); c.handle(WakeEvent.ProofStuck)
        at(12); c.handle(WakeEvent.TurnOff())
        assertEquals(listOf(MorningWhat.BUZZED, MorningWhat.PHONE_RANG, MorningWhat.SUM_INSTEAD, MorningWhat.TURNED_OFF, MorningWhat.NO_SIGN), whats())
        assertTrue(noted.all { it.first == alarm })
        assertEquals(alarm + Duration.ofMinutes(12), noted.last().second.at)
    }

    @Test fun stepsStopAndUpWithTheCount() {
        val c = controller(watch = false)
        c.handle(WakeEvent.Fire(alarm))
        at(1); c.handle(WakeEvent.Snooze)
        at(10); c.handle(WakeEvent.Tick)
        at(11); c.handle(WakeEvent.Proof(WakeUpProof.Steps(20, 20)))
        assertEquals(listOf(MorningWhat.RANG, MorningWhat.SNOOZED, MorningWhat.RANG_AGAIN, MorningWhat.PROOF_STEPS, MorningWhat.UP), whats())
        assertEquals(20, noted[3].second.n)
        assertEquals(alarm + Duration.ofMinutes(11), noted[4].second.at)
    }

    @Test fun stoppedOnTheWatchThenSeenUp() {
        val c = controller(watch = true)
        c.handle(WakeEvent.Fire(alarm, phone = false))
        at(2); c.handle(WakeEvent.Sign(strong = true, watchButton = true))
        // Up and about: steps keep coming, so "Still in bed?" does not ring.
        for (m in listOf(5L, 9L, 13L)) { at(m); c.handle(WakeEvent.Sign(strong = true, kind = SignKind.PHONE_STEPS)) }
        at(2 + WakeUpMachine.CHECK.toMinutes()); c.handle(WakeEvent.Tick)
        assertEquals(listOf(MorningWhat.BUZZED, MorningWhat.STOPPED_WATCH, MorningWhat.UP), whats())
        assertEquals(alarm + Duration.ofMinutes(2), noted.last().second.at)
    }

    /** Known up already in the window (the phone saw it), with or without the awake check: not needed, no watch ring. */
    @Test fun upAlreadyInTheWindowIsNotAWatchRing() {
        for (check in listOf(true, false)) {
            noted.clear(); memory.kept = null
            val c = controller(watch = true, awakeCheck = check)
            at(-30); c.handle(WakeEvent.Window(alarm))
            at(-9); c.handle(WakeEvent.Sign(strong = true, what = "up already", kind = SignKind.AWAKE))
            val m = Morning(alarm, noted.map { it.second })
            assertEquals(MorningWhat.UP_BEFORE, whats().first())
            assertTrue(MorningWhat.WOKE_IN_WINDOW !in whats())
            assertEquals(null, WakeResults.rangOn(m))
            assertTrue(WakeResults.notNeeded(m))
            assertEquals(null, WakeResults.missed(m))
        }
    }

    /** Two kinds of sign in the window: the watch's smart alarm woke you, still a watch ring, also with the awake check. */
    @Test fun twoSignsInTheWindowStayAWatchRing() {
        for (check in listOf(true, false)) {
            noted.clear(); memory.kept = null
            val c = controller(watch = true, awakeCheck = check)
            at(-30); c.handle(WakeEvent.Window(alarm))
            at(-9); c.handle(WakeEvent.Sign(strong = true, watchButton = true, kind = SignKind.WATCH_BUTTON))
            at(-8); c.handle(WakeEvent.Sign(strong = true, kind = SignKind.PHONE_STEPS))
            val m = Morning(alarm, noted.map { it.second })
            assertEquals(MorningWhat.WOKE_IN_WINDOW, whats().first())
            assertEquals(RangOn.WATCH, WakeResults.rangOn(m))
            assertTrue(!WakeResults.notNeeded(m))
        }
    }

    @Test fun aRepeatedEventAddsNothing() {
        val c = controller(watch = false)
        c.handle(WakeEvent.Fire(alarm))
        c.handle(WakeEvent.Fire(alarm))
        at(0, 20); c.handle(WakeEvent.Proof(WakeUpProof.Steps(20, 3)))
        assertEquals(listOf(MorningWhat.RANG), whats())
    }

    @Test fun keptNewestFirstAProblemOnceAndClearedWhenWritten() {
        val d = Duration.ofDays(1)
        var list = Mornings.add(emptyList(), alarm, listOf(MorningStep(alarm - d, MorningWhat.NOT_WRITTEN)), alarm)
        list = Mornings.add(list, alarm, listOf(MorningStep(alarm - Duration.ofHours(1), MorningWhat.NOT_WRITTEN)), alarm)
        assertEquals(1, list.single().steps.size)
        list = Mornings.add(list, alarm - d, listOf(MorningStep(alarm - d, MorningWhat.RANG)), alarm)
        list = Mornings.add(list, alarm - Duration.ofDays(40), listOf(MorningStep(alarm - Duration.ofDays(40), MorningWhat.RANG)), alarm)
        assertEquals(listOf(alarm, alarm - d), list.map { it.alarm })
        assertEquals(list, Mornings.decode(Mornings.encode(list)))
        assertEquals(listOf(alarm - d), Mornings.clear(list, alarm, MorningWhat.NOT_WRITTEN).map { it.alarm })
        // A morning still to come (a problem noted ahead) waits for its time.
        assertEquals(listOf(alarm - d), Mornings.shown(list, alarm - Duration.ofHours(2)).map { it.alarm })
        assertEquals(emptyList<Morning>(), Mornings.decode("not json"))
    }

    @Test fun aFreeDayOffIsNotedOnceItsTimePassed() {
        val zone = ZoneOffset.UTC
        val sunday = LocalDate.of(2026, 11, 29)
        fun on(day: LocalDate, h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone)
        val work = WakeAlarm("w", time = LocalTime.of(7, 0), days = WakeAlarm.EVERY_DAY, free = FreeRule(Mode.OFF))
        val holiday = FreeDays(holiday = Holiday(sunday.minusDays(3), sunday.plusDays(3)))
        // Before its time only yesterday's counts.
        assertEquals(listOf(on(sunday.minusDays(1), 7).toInstant()), Mornings.skipped(on(sunday, 6), listOf(work), holiday, emptyList()).map { it.at })
        val after = Mornings.skipped(on(sunday, 7, 30), listOf(work), holiday, emptyList())
        assertEquals(listOf(MorningWhat.SKIPPED_HOLIDAY, MorningWhat.SKIPPED_HOLIDAY), after.map { it.what })
        // A day with anything noted is not called skipped.
        val rang = Morning(on(sunday, 7).toInstant(), listOf(MorningStep(on(sunday, 7).toInstant(), MorningWhat.RANG)))
        assertEquals(1, Mornings.skipped(on(sunday, 7, 30), listOf(work), holiday, listOf(rang)).size)
        // The weekend without a holiday says weekend; work days are never skipped.
        assertEquals(listOf(MorningWhat.SKIPPED_WEEKEND, MorningWhat.SKIPPED_WEEKEND), Mornings.skipped(on(sunday, 7, 30), listOf(work), FreeDays(), emptyList()).map { it.what })
        val wednesday = LocalDate.of(2026, 11, 25)
        assertEquals(emptyList<MorningStep>(), Mornings.skipped(on(wednesday, 7, 30), listOf(work), FreeDays(), emptyList()))
    }
}
