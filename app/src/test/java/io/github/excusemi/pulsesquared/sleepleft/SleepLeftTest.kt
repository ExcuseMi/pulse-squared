package io.github.excusemi.pulsesquared.sleepleft

import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionKind
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.RuleCodec
import io.github.excusemi.pulsesquared.conditions.When
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.providers.core.LiveTriggers
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sleep left if going to bed now: the sum, the evening's window, the trigger once per evening, the condition. */
class SleepLeftTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val day = LocalDate.of(2026, 12, 5)
    private fun at(h: Int, m: Int = 0, plusDays: Long = 0) = day.plusDays(plusDays).atTime(h, m).atZone(zone)
    private val alarm7 = at(7, plusDays = 1)

    private fun of(now: ZonedDateTime, alarm: ZonedDateTime? = alarm7, bed: Int? = 23 * 60, wake: Int? = 7 * 60 + 30, latency: Int? = null,
                   asleep: Boolean? = false, slept: ZonedDateTime? = null) =
        SleepLeft.of(SleepLeftInputs(now, alarm, bed, wake, latency, asleep, slept?.toInstant()))

    @Test fun nowPlusTheTimeToFallAsleepUntilTheAlarm() {
        // 23:05 + 15 min (the default) to 07:00: 7 h 40 min.
        val s = of(at(23, 5))!!
        assertEquals(7 * 60 + 40, s.minutes)
        assertEquals(alarm7, s.wake)
        assertTrue(s.fromAlarm)
        // A learned 25 min to fall asleep.
        assertEquals(7 * 60 + 30, of(at(23, 5), latency = 25)!!.minutes)
        // Never under nothing, the window still open until the alarm.
        assertEquals(0, of(at(6, 55, plusDays = 1))!!.minutes)
    }

    @Test fun withoutAnAlarmTheUsualWakeTime() {
        val s = of(at(22), alarm = null)!!
        assertEquals(at(7, 30, plusDays = 1), s.wake)
        assertFalse(s.fromAlarm)
        assertEquals(9 * 60 + 15, s.minutes)
        // No alarm and no usual wake time: nothing to say.
        assertNull(of(at(22), alarm = null, wake = null))
        // An alarm the day after tomorrow is not tonight's: the usual wake time.
        assertEquals(at(7, 30, plusDays = 1), of(at(22), alarm = at(7, plusDays = 2))!!.wake)
    }

    @Test fun theWindowOpensThreeHoursBeforeTheUsualBedtime() {
        assertNull(of(at(19, 59)))
        assertTrue(of(at(20, 0)) != null)
        // A bedtime of 22:30 opens it at 19:30; without history at 20:00.
        assertTrue(of(at(19, 30), bed = 22 * 60 + 30) != null)
        assertNull(of(at(19, 59), bed = null))
        assertTrue(of(at(20, 0), bed = null) != null)
        // A bedtime in the daytime is not taken as one.
        assertEquals(20 * 60, SleepLeft.windowStart(14 * 60))
        assertEquals(21 * 60 + 30, SleepLeft.windowStart(30))
        // In the daytime nothing shows, also with a nap alarm in the afternoon.
        assertNull(of(at(10), alarm = at(15)))
        assertNull(of(at(16), alarm = alarm7))
        // After the wake time: closed until the evening.
        assertNull(of(at(7, 31, plusDays = 1), alarm = null))
    }

    @Test fun theWindowEndsOnceAsleep() {
        assertNull(of(at(23, 30), asleep = true))
        // Woke up in the night after falling asleep this evening: still closed.
        assertNull(of(at(2, plusDays = 1), asleep = false, slept = at(23, 40)))
        // A sleep of last night does not close tonight's window.
        assertTrue(of(at(22), slept = at(23, 40, plusDays = -1)) != null)
        // Asleep not known (Sleep off): shown until the wake time.
        assertTrue(of(at(22), asleep = null) != null)
    }

    @Test fun theTimeToFallAsleepIsLearnedFromTheNights() {
        fun night(d: Int, inBed: String, asleep: String) = NightRow("2026-11-0$d", fellAsleep = asleep, wokeUp = "2026-11-0${d}T07:00:00",
            stages = "$inBed,awake\n$asleep,light")
        val nights = listOf(
            night(1, "2026-10-31T23:00:00", "2026-10-31T23:10:00"),
            night(2, "2026-11-01T23:00:00", "2026-11-01T23:20:00"),
            night(3, "2026-11-02T23:00:00", "2026-11-02T23:30:00"),
        )
        assertEquals(20, SleepLeft.latency(nights))
        assertNull(SleepLeft.latency(nights.take(2)))
        // A night whose timeline starts at falling asleep counts as 0; a stray of hours not at all.
        val more = nights + night(4, "2026-11-03T23:00:00", "2026-11-03T23:00:00") + night(5, "2026-11-04T20:00:00", "2026-11-04T23:00:00")
        assertEquals(20, SleepLeft.latency(more))
    }

    @Test fun theTriggerFiresOncePerEveningForEachThreshold() {
        val s = of(at(23, 30))!! // 7 h 15 min left
        val ts = listOf(420, 480, 360)
        assertEquals(listOf(480), SleepLeftTrigger.due(ts, s, emptySet()))
        val fired = SleepLeftTrigger.keep(setOf("2026-12-04:480"), s, listOf(480))
        assertEquals(setOf("2026-12-05:480"), fired)
        // Not again this evening; 7 h comes when it is crossed.
        assertTrue(SleepLeftTrigger.due(ts, of(at(23, 40))!!, fired).isEmpty())
        val later = of(at(23, 46))!! // 6 h 59 min
        assertEquals(listOf(420), SleepLeftTrigger.due(ts, later, fired))
        // The next evening it may fire again.
        val tomorrow = of(at(23, 30, plusDays = 1), alarm = at(7, plusDays = 2))!!
        assertEquals(listOf(480), SleepLeftTrigger.due(ts, tomorrow, fired))
        // 7 h is 16 min away: looked at again in 5 min at the latest; a threshold a minute away, in a minute.
        assertEquals(SleepLeftTrigger.CHECK_MS, SleepLeftTrigger.nextCheckMs(ts, s, fired))
        assertEquals(SleepLeftTrigger.CHECK_MS, SleepLeftTrigger.nextCheckMs(ts, null, fired))
        assertEquals(60_000L, SleepLeftTrigger.nextCheckMs(listOf(435), s, emptySet()))
    }

    @Test fun theTriggerNeverFiresOnceAsleep() {
        assertTrue(SleepLeftTrigger.due(listOf(600), of(at(23, 30), asleep = true), emptySet()).isEmpty())
        assertTrue(SleepLeftTrigger.due(listOf(600), of(at(1, plusDays = 1), slept = at(23, 50)), emptySet()).isEmpty())
        // Outside the window neither.
        assertTrue(SleepLeftTrigger.due(listOf(24 * 60), of(at(12)), emptySet()).isEmpty())
    }

    @Test fun aRoutineOnTheTriggerMatchesItsOwnThresholdOnly() {
        fun fired(key: String) = Event("e1", EventKind.TRIGGER_FIRED, Actor.app("Sleep left"), 1L, "UTC", fields = mapOf(LiveTriggers.TRIGGER to EventField(key)))
        val seven = Trigger(TriggerKind.SLEEP_LEFT, "420")
        assertTrue(seven.matches(fired(SleepLeftTrigger.key(420))))
        assertFalse(seven.matches(fired(SleepLeftTrigger.key(480))))
        assertFalse(Trigger(TriggerKind.PROVIDER, "plugin:x/y").matches(fired(SleepLeftTrigger.key(420))))
        assertFalse(seven.matches(Event("e2", EventKind.SLEEP_STARTED, Actor.phone(), 1L, "UTC")))
    }

    @Test fun theConditionHoldsUnderItsHoursInTheWindowOnly() {
        val now = LocalDateTime.of(2026, 12, 5, 23, 30)
        val c = Condition.SleepLeft(420)
        assertTrue(c.met(ConditionsSnapshot(now, sleepLeftMin = 400))!!)
        assertFalse(c.met(ConditionsSnapshot(now, sleepLeftMin = 420))!!)
        // Outside the window (or asleep): it does not hold, "not when" does.
        assertFalse(c.met(ConditionsSnapshot(now))!!)
        assertTrue(c.copy(mode = Mode.NOT_WHEN).met(ConditionsSnapshot(now))!!)
        assertTrue(When.evaluate(Rule(listOf(c)), ConditionsSnapshot(now, sleepLeftMin = 300)).value)
        assertFalse(When.evaluate(Rule(listOf(c)), ConditionsSnapshot(now, sleepLeftMin = 500)).value)
        // Kept and read back with its hours.
        val r = Rule(listOf(Condition.SleepLeft(390, Mode.NOT_WHEN)))
        assertEquals(r, RuleCodec.decode(RuleCodec.encode(r)))
        // Routines and the watch button's steps may use it.
        assertTrue(ConditionKind.SLEEP_LEFT in WhenFeature.BINDING.allowed)
        assertTrue(ConditionKind.SLEEP_LEFT in WhenFeature.BUTTON_STEP.allowed)
        assertTrue(WhenPresets.validate(WhenFeature.BINDING, Rule(listOf(c))).isEmpty())
    }
}
