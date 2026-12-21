package io.github.excusemi.pulsesquared.sleepleft

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Sleep left drops below" planned at its crossing (alarm minus the time to fall asleep minus the threshold) on a fake
 * clock: each look's now is the inputs' own. The owner's case: an alarm at 11:00, under 9 h, nothing to fall asleep.
 */
class SleepLeftPlanTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val day = LocalDate.of(2026, 12, 18)
    private fun at(h: Int, m: Int = 0, s: Int = 0, plusDays: Long = 0): ZonedDateTime = day.plusDays(plusDays).atTime(h, m, s).atZone(zone)
    private val alarm11 = at(11, plusDays = 1)
    private val key = "2026-12-18:540"

    private fun inputs(now: ZonedDateTime, alarm: ZonedDateTime? = alarm11, latency: Int? = 0, asleep: Boolean? = false) =
        SleepLeftInputs(now, alarm, usualBedtime = 23 * 60, usualWake = 8 * 60, latencyMin = latency, asleep = asleep)

    private fun look(now: ZonedDateTime, fired: Set<String> = emptySet(), planned: Map<String, SleepLeftTrigger.Planned> = emptyMap(),
                     alarm: ZonedDateTime? = alarm11, ts: List<Int> = listOf(540), latency: Int? = 0) =
        SleepLeftTrigger.look(inputs(now, alarm, latency), ts, fired, planned)

    @Test fun firesAtTheAlarmMinusTheThreshold() {
        // In the evening: planned at 02:00, the next look then.
        val evening = look(at(23))
        assertTrue(evening.fire.isEmpty())
        assertEquals(at(2, plusDays = 1), evening.plan.getValue(key).at)
        assertEquals(at(2, plusDays = 1), evening.next)
        // In the daytime before: the same crossing, from the window's opening on.
        assertEquals(at(2, plusDays = 1), look(at(12)).plan.getValue(key).at)
        // A second early nothing; on the dot it fires.
        val early = look(at(1, 59, 59, plusDays = 1), planned = evening.plan)
        assertTrue(early.fire.isEmpty())
        assertEquals(at(2, plusDays = 1), early.next)
        val onTime = look(at(2, plusDays = 1), planned = evening.plan)
        assertEquals(listOf(540), onTime.fire)
        assertEquals(at(2, plusDays = 1), onTime.dueAt[540])
        // The time to fall asleep comes off too: 15 min, 01:45.
        assertEquals(at(1, 45, plusDays = 1), look(at(23), latency = null).plan.getValue(key).at)
        // A threshold over the evening's sleep left is reached as the window opens (20:00).
        assertEquals(at(20), look(at(12), ts = listOf(16 * 60)).plan.getValue("2026-12-18:960").at)
    }

    @Test fun lateWithinTheWindowFiresLaterIsMissed() {
        val plan = look(at(23)).plan
        // The phone slept past the alarm: 5 min late still fires.
        val late = look(at(2, 5, plusDays = 1), planned = plan)
        assertEquals(listOf(540), late.fire)
        // 21 min late (the reported 02:21:56): missed, marked so it is not fired later that night.
        val missed = look(at(2, 21, 56, plusDays = 1), planned = plan)
        assertTrue(missed.fire.isEmpty())
        assertEquals(at(2, plusDays = 1), missed.missed[540])
        assertTrue(key in missed.kept)
        // A routine saved (or the app started) after the crossing: missed past the late window, as the time triggers.
        assertTrue(look(at(3, plusDays = 1)).fire.isEmpty())
        assertEquals(listOf(540), look(at(2, 9, plusDays = 1)).fire)
    }

    @Test fun plannedAgainAfterAnAlarmChange() {
        val plan = look(at(23)).plan
        // The alarm moved to 12:00: 03:00.
        val later = look(at(0, 30, plusDays = 1), planned = plan, alarm = at(12, plusDays = 1))
        assertEquals(at(3, plusDays = 1), later.plan.getValue(key).at)
        assertEquals(at(3, plusDays = 1), later.next)
        // The 02:00 alarm comes (it was not cancelled in time): nothing yet.
        assertTrue(look(at(2, plusDays = 1), planned = later.plan, alarm = at(12, plusDays = 1)).fire.isEmpty())
        // Moved to 10:00 at 00:30: 01:00.
        assertEquals(at(1, plusDays = 1), look(at(0, 30, plusDays = 1), planned = plan, alarm = at(10, plusDays = 1)).plan.getValue(key).at)
        // Moved to 10:00 at 01:30, its crossing behind: sleep left only now dropped under, so it fires now, not late.
        val moved = look(at(1, 30, plusDays = 1), planned = plan, alarm = at(10, plusDays = 1))
        assertEquals(listOf(540), moved.fire)
        assertEquals(at(1, 30, plusDays = 1), moved.dueAt[540])
    }

    @Test fun oncePerNight() {
        val plan = look(at(23)).plan
        val first = look(at(2, plusDays = 1), planned = plan)
        assertEquals(listOf(540), first.fire)
        // Not again that night, also not after the alarm moved; tonight's crossing is no longer planned.
        val again = look(at(2, 30, plusDays = 1), fired = first.kept, planned = first.plan, alarm = at(10, 30, plusDays = 1))
        assertTrue(again.fire.isEmpty())
        assertFalse(key in again.plan)
        assertTrue(look(at(3, plusDays = 1), fired = first.kept, planned = again.plan).fire.isEmpty())
        // The next evening it is planned (its alarm known by then), and fires.
        val morning = look(at(11, 30, plusDays = 1), fired = first.kept, alarm = at(11, plusDays = 2))
        assertEquals(at(2, plusDays = 2), morning.plan.getValue("2026-12-19:540").at)
        assertEquals(listOf(540), look(at(2, plusDays = 2), fired = first.kept, planned = morning.plan, alarm = at(11, plusDays = 2)).fire)
    }

    @Test fun neverOnceAsleep() {
        val l = SleepLeftTrigger.look(inputs(at(2, plusDays = 1), asleep = true), listOf(540), emptySet(), emptyMap())
        assertTrue(l.fire.isEmpty())
        assertTrue(l.missed.isEmpty())
    }

    @Test fun withoutTheExactAlarmTheLooksHopIntoTheLateWindow() {
        val now = at(23)
        val crossing = at(2, plusDays = 1)
        assertEquals(crossing, SleepLeftTrigger.hop(now, crossing, exact = true))
        // 3 h away: 4/7 of it; Android may bring it 3/4 of that later, which is the crossing at the latest.
        val first = SleepLeftTrigger.hop(now, crossing, exact = false)
        assertEquals(now.plus(java.time.Duration.ofHours(3).multipliedBy(4).dividedBy(7)), first)
        assertFalse(first.plus(java.time.Duration.between(now, first).multipliedBy(3).dividedBy(4)).isAfter(crossing))
        // 15 min away: 12 min, at most 9 min later, inside the late window; 10 min away: the crossing itself.
        assertEquals(at(1, 57, plusDays = 1), SleepLeftTrigger.hop(at(1, 45, plusDays = 1), crossing, exact = false))
        assertEquals(crossing, SleepLeftTrigger.hop(at(1, 50, plusDays = 1), crossing, exact = false))
    }

    @Test fun notTwiceWithinTwelveHoursWhenTheEveningsDateMoves() {
        // Fired at 02:00 under the evening of the 18th; a learned bedtime after midnight now dates the window the 19th.
        val l = SleepLeftTrigger.look(SleepLeftInputs(at(2, 30, plusDays = 1), alarm11, usualBedtime = 3 * 60 + 30, usualWake = 8 * 60, latencyMin = 0,
            asleep = false), listOf(540), setOf(key), emptyMap(), mapOf(540 to at(2, plusDays = 1).toInstant()))
        assertTrue(l.now != null && l.now!!.evening != day)
        assertTrue(l.fire.isEmpty())
        assertEquals(listOf(540), l.recent)
        assertTrue(l.missed.isEmpty())
        // A day later it fires again.
        val next = SleepLeftTrigger.look(inputs(at(2, plusDays = 2), at(11, plusDays = 2)), listOf(540), emptySet(), emptyMap(),
            mapOf(540 to at(2, plusDays = 1).toInstant()))
        assertEquals(listOf(540), next.fire)
    }

    @Test fun theConditionsCrossingsAreLookedAtNotFired() {
        val l = SleepLeftTrigger.look(inputs(at(23)), emptyList(), emptySet(), emptyMap(), conditions = listOf(600))
        assertTrue(l.fire.isEmpty())
        assertTrue(l.plan.isEmpty())
        // A second after the crossing (01:00), so the condition's whole minutes are under it by then.
        assertEquals(at(1, 0, 1, plusDays = 1), l.conditionAt.first())
        assertEquals(at(1, 0, 1, plusDays = 1), l.next)
        // With a trigger at 9 h: the first of both.
        assertEquals(at(1, 0, 1, plusDays = 1), SleepLeftTrigger.look(inputs(at(23)), listOf(540), emptySet(), emptyMap(), conditions = listOf(600)).next)
        assertEquals(at(2, plusDays = 1), SleepLeftTrigger.look(inputs(at(1, 30, plusDays = 1)), listOf(540), emptySet(), emptyMap(), conditions = listOf(600)).next)
        // The condition holds from that look on.
        val s = SleepLeft.of(inputs(at(1, 0, 1, plusDays = 1)))!!
        assertTrue(io.github.excusemi.pulsesquared.conditions.Condition.SleepLeft(600).met(
            io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot(at(1, 0, 1, plusDays = 1).toLocalDateTime(), sleepLeftMin = s.minutes))!!)
        assertFalse(io.github.excusemi.pulsesquared.conditions.Condition.SleepLeft(600).met(
            io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot(at(0, 59, 59, plusDays = 1).toLocalDateTime(),
                sleepLeftMin = SleepLeft.of(inputs(at(0, 59, 59, plusDays = 1)))!!.minutes))!!)
    }

    @Test fun theRulesSleepLeftConditionsAreFound() {
        val rule = io.github.excusemi.pulsesquared.conditions.Rule(listOf(io.github.excusemi.pulsesquared.conditions.Condition.SleepLeft(450)))
        val choice = com.google.gson.JsonObject().apply { addProperty("on", true); add("preset", com.google.gson.JsonNull.INSTANCE)
            addProperty("custom", io.github.excusemi.pulsesquared.conditions.RuleCodec.encode(rule)) }.toString()
        val raw = com.google.gson.JsonObject().apply { addProperty("v", choice) }.toString()
        val found = io.github.excusemi.pulsesquared.providers.core.FactUse.conditions(listOf(raw))
        assertEquals(listOf(450), found.filterIsInstance<io.github.excusemi.pulsesquared.conditions.Condition.SleepLeft>().map { it.minutes })
    }
}
