package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.notifications.Holiday
import io.github.excusemi.pulsesquared.smartalarm.FreeDays
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhenTest {
    /** 2026-11-30 is a Monday. */
    private fun at(h: Int, m: Int = 0, day: Int = 30) = LocalDateTime.of(2026, 11, day, h, m)
    private fun snap(h: Int, m: Int = 0, day: Int = 30) = ConditionsSnapshot(at(h, m, day), worn = true)

    private class FakeSource(var now: ConditionsSnapshot) : ConditionsSource {
        override fun snapshot() = now
    }

    private val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val workHours = Rule(listOf(Condition.Days(weekdays), Condition.TimeWindow(9 * 60, 17 * 60)))

    // Time windows

    @Test fun windowStartInEndOut() {
        val w = Condition.TimeWindow(9 * 60, 17 * 60)
        assertTrue(w.holds(snap(9)))
        assertTrue(w.holds(snap(16, 59)))
        assertFalse(w.holds(snap(17)))
        assertFalse(w.holds(snap(8, 59)))
    }

    @Test fun windowCrossesMidnight() {
        val w = Condition.TimeWindow(22 * 60, 7 * 60)
        assertTrue(w.holds(snap(22)))
        assertTrue(w.holds(snap(23, 59)))
        assertTrue(w.holds(snap(0)))
        assertTrue(w.holds(snap(6, 59)))
        assertFalse(w.holds(snap(7)))
        assertFalse(w.holds(snap(12)))
        assertFalse(w.holds(snap(21, 59)))
    }

    @Test fun equalWindowIsEmpty() {
        val w = Condition.TimeWindow(8 * 60, 8 * 60)
        assertFalse(w.holds(snap(8)))
        assertFalse(w.holds(snap(20)))
    }

    @Test fun windowNotWhen() {
        val quiet = Condition.TimeWindow(22 * 60, 7 * 60, Mode.NOT_WHEN)
        assertEquals(false, quiet.met(snap(23)))
        assertEquals(true, quiet.met(snap(12)))
    }

    // Days and free days

    @Test fun days() {
        val d = Condition.Days(weekdays)
        assertTrue(d.holds(snap(12, day = 30)))
        assertFalse(d.holds(snap(12, day = 28))) // Saturday
        assertEquals(true, Condition.Days(weekdays, Mode.NOT_WHEN).met(snap(12, day = 29))) // Sunday
    }

    @Test fun freeKindFromFreeDays() {
        val free = FreeDays()
        assertEquals(FreeKind.WORK, FreeKind.of(at(12, day = 27), free)) // Friday noon
        assertEquals(FreeKind.WEEKEND, FreeKind.of(at(18, day = 27), free)) // Friday 18:00
        assertEquals(FreeKind.WEEKEND, FreeKind.of(at(12, day = 29), free))
        assertEquals(FreeKind.WEEKEND, FreeKind.of(at(6, 59, day = 30), free))
        assertEquals(FreeKind.WORK, FreeKind.of(at(7, day = 30), free))
        val holiday = FreeDays(holiday = Holiday(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 4)))
        assertEquals(FreeKind.HOLIDAY, FreeKind.of(at(12, day = 30), holiday))
        assertEquals(FreeKind.HOLIDAY, FreeKind.of(at(12, day = 28), FreeDays(holiday = Holiday(LocalDate.of(2026, 11, 28)))))
    }

    @Test fun freeDayCondition() {
        val c = Condition.FreeDay(Mode.NOT_WHEN)
        assertEquals(true, c.met(snap(12).copy(freeDay = FreeKind.WORK)))
        assertEquals(false, c.met(snap(12).copy(freeDay = FreeKind.WEEKEND)))
        assertEquals(false, c.met(snap(12).copy(freeDay = FreeKind.HOLIDAY)))
        assertNull(c.met(snap(12)))
    }

    // Areas

    @Test fun areasAndAway() {
        val home = snap(12).copy(areas = setOf("home"))
        val away = snap(12).copy(areas = emptySet())
        val unknown = snap(12)
        assertEquals(true, Condition.InArea("home").met(home))
        assertEquals(false, Condition.InArea("work").met(home))
        assertEquals(true, Condition.InArea("home", Mode.NOT_WHEN).met(away))
        assertEquals(false, Condition.Away().met(home))
        assertEquals(true, Condition.Away().met(away))
        assertNull(Condition.Away().met(unknown))
        assertNull(Condition.InArea("home").met(unknown))
        assertNull(Condition.InArea("home", Mode.NOT_WHEN).met(unknown))
    }

    @Test fun otherFacts() {
        val s = snap(12).copy(asleep = true, driving = false, dark = true, dnd = false)
        assertEquals(true, Condition.Asleep().met(s))
        assertEquals(false, Condition.Asleep(Mode.NOT_WHEN).met(s))
        assertEquals(true, Condition.Driving(Mode.NOT_WHEN).met(s))
        assertEquals(true, Condition.Dark().met(s))
        assertEquals(false, Condition.Dnd().met(s))
        val none = snap(12)
        listOf(Condition.Asleep(), Condition.Driving(), Condition.Dark(), Condition.Dnd(), Condition.FreeDay())
            .forEach { assertNull(it.kind.name, it.met(none)) }
    }

    // Evaluation

    @Test fun allMetIsOn() {
        val e = When.evaluate(workHours, snap(10))
        assertTrue(e.value)
        assertEquals(ReasonKind.MET, e.reason.kind)
        assertEquals(workHours.conditions, e.reason.parts)
        assertEquals("on: mon tue wed thu fri, 09:00 to 17:00", e.reason.logText(e.value))
    }

    @Test fun notMetIsOffAndNamesTheFailures() {
        val e = When.evaluate(workHours, snap(12, day = 28)) // Saturday noon
        assertFalse(e.value)
        assertEquals(ReasonKind.NOT_MET, e.reason.kind)
        assertEquals(listOf(workHours.conditions[0]), e.reason.parts)
        val night = When.evaluate(workHours, snap(20, day = 28))
        assertEquals(workHours.conditions, night.reason.parts)
        assertEquals("off: not mon tue wed thu fri, not 09:00 to 17:00", night.reason.logText(night.value))
    }

    @Test fun notWhenReasonTexts() {
        val r = Rule(listOf(Condition.FreeDay(Mode.NOT_WHEN)))
        val off = When.evaluate(r, snap(12).copy(freeDay = FreeKind.WEEKEND))
        assertEquals("off: free day", off.reason.logText(off.value))
        val on = When.evaluate(r, snap(12).copy(freeDay = FreeKind.WORK))
        assertEquals("on: not free day", on.reason.logText(on.value))
        val area = When.evaluate(Rule(listOf(Condition.InArea("home"))), snap(12).copy(areas = setOf("home")))
        assertEquals("on: in home", area.reason.logText(area.value))
    }

    @Test fun unknownFallsBackToBase() {
        val r = Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60), Condition.Driving(Mode.NOT_WHEN), Condition.Away(Mode.NOT_WHEN)), base = true)
        val e = When.evaluate(r, snap(12))
        assertTrue(e.value)
        assertTrue(e.usedBase)
        assertEquals(ReasonKind.UNKNOWN, e.reason.kind)
        assertEquals(r.conditions.drop(1), e.reason.parts)
        assertEquals("on: unknown driving, away", e.reason.logText(e.value))
        assertFalse(When.evaluate(r.copy(base = false), snap(12)).value)
    }

    @Test fun unknownLocationIsNotAway() {
        val r = Rule(listOf(Condition.Away()), base = false)
        val e = When.evaluate(r, snap(12))
        assertEquals(ReasonKind.UNKNOWN, e.reason.kind)
        assertFalse(e.value)
        assertTrue(When.evaluate(r, snap(12).copy(areas = emptySet())).value)
    }

    @Test fun knownFailureWinsOverUnknown() {
        val r = Rule(listOf(Condition.TimeWindow(8 * 60, 21 * 60), Condition.Driving(Mode.NOT_WHEN)), base = true)
        val e = When.evaluate(r, snap(23))
        assertFalse(e.value)
        assertEquals(ReasonKind.NOT_MET, e.reason.kind)
        assertEquals(listOf(r.conditions[0]), e.reason.parts)
    }

    @Test fun notWornGivesBase() {
        val s = snap(10).copy(worn = false)
        val e = When.evaluate(workHours.copy(base = false), s)
        assertFalse(e.value)
        assertEquals(ReasonKind.NOT_WORN, e.reason.kind)
        assertEquals("off: not worn", e.reason.logText(e.value))
        assertTrue(When.evaluate(workHours.copy(base = true), snap(20).copy(worn = false)).value)
    }

    @Test fun wornUnknownIsNoGuard() {
        assertEquals(ReasonKind.MET, When.evaluate(workHours, snap(10).copy(worn = null)).reason.kind)
    }

    @Test fun noConditionsGivesBase() {
        val e = When.evaluate(Rule(emptyList(), base = false), snap(10))
        assertFalse(e.value)
        assertEquals(ReasonKind.NO_CONDITIONS, e.reason.kind)
        assertEquals("off: no conditions", e.reason.logText(e.value))
    }

    @Test fun fakeSourceDrivesEvaluation() {
        val src = FakeSource(snap(10))
        assertTrue(When.evaluate(workHours, src.snapshot()).value)
        src.now = snap(18)
        assertFalse(When.evaluate(workHours, src.snapshot()).value)
    }

    // Dwell

    @Test fun dwell() {
        val t = 1_000_000_000L
        assertEquals(When.Dwell.Same, When.dwell(t, current = true, proposed = true, now = t + 1))
        assertEquals(When.Dwell.Switch, When.dwell(null, current = true, proposed = false, now = t))
        assertEquals(When.Dwell.Hold(t + When.MIN_DWELL_MS), When.dwell(t, current = true, proposed = false, now = t + 60_000L))
        assertEquals(When.Dwell.Switch, When.dwell(t, current = true, proposed = false, now = t + When.MIN_DWELL_MS))
        assertEquals(When.Dwell.Switch, When.dwell(t, current = false, proposed = true, now = t - 1)) // the clock went back
        assertEquals(When.Dwell.Hold(t + 10), When.dwell(t, current = false, proposed = true, now = t + 5, minDwellMs = 10))
    }

    // Presets

    @Test fun threePresetsPerFeatureAllValid() {
        assertEquals(4, WhenPresets.of(WhenFeature.STEP_REMINDER).size)
        assertEquals(4, WhenPresets.of(WhenFeature.HOURLY_SIGNAL).size)
        WhenPresets.all.forEach { assertEquals(it.id, emptyList<RuleProblem>(), WhenPresets.validate(it.feature, it.rule)) }
        WhenPresets.all.groupBy { it.feature }.values.forEach { ps -> assertEquals(ps.size, ps.map { it.id }.toSet().size) }
    }

    @Test fun workHoursPreset() {
        val r = WhenPresets.of(WhenFeature.STEP_REMINDER).first { it.id == "work_hours" }.rule
        assertTrue(When.evaluate(r, snap(9)).value)
        assertFalse(When.evaluate(r, snap(17)).value)
        assertFalse(When.evaluate(r, snap(10, day = 29)).value)
    }

    @Test fun validationFollowsTheMatrix() {
        assertEquals(
            listOf(RuleProblem.NotAllowed(Condition.Dnd())),
            WhenPresets.validate(WhenFeature.STEP_REMINDER, Rule(listOf(Condition.Driving(), Condition.Dnd()))),
        )
        val area = Condition.InArea("home")
        assertEquals(listOf(RuleProblem.NotAllowed(area), RuleProblem.NotAllowed(Condition.Driving())),
            WhenPresets.validate(WhenFeature.HOURLY_SIGNAL, Rule(listOf(Condition.Dnd(), area, Condition.Driving()))))
        assertTrue(WhenPresets.validate(WhenFeature.STEP_REMINDER, Rule(listOf(Condition.Days(weekdays), Condition.Away(), area))).isEmpty())
        assertTrue(WhenPresets.validate(WhenFeature.AUTO_LIGHT, Rule(listOf(Condition.Dark(), Condition.Asleep(Mode.NOT_WHEN)))).isEmpty())
        // Auto light's value rules may use the clock too; not a provider's fact.
        assertTrue(WhenPresets.validate(WhenFeature.AUTO_LIGHT, Rule(listOf(Condition.TimeWindow(0, 60)))).isEmpty())
        assertEquals(1, WhenPresets.validate(WhenFeature.AUTO_LIGHT, Rule(listOf(Condition.Dnd()))).size)
    }

    @Test fun validationChecksValues() {
        val f = WhenFeature.STEP_REMINDER
        assertEquals(listOf(RuleProblem.BadTime(Condition.TimeWindow(60, 60))), WhenPresets.validate(f, Rule(listOf(Condition.TimeWindow(60, 60)))))
        assertEquals(1, WhenPresets.validate(f, Rule(listOf(Condition.TimeWindow(0, 1440)))).size)
        assertEquals(1, WhenPresets.validate(f, Rule(listOf(Condition.TimeWindow(-1, 60)))).size)
        assertEquals(listOf(RuleProblem.NoDays(Condition.Days(emptySet()))), WhenPresets.validate(f, Rule(listOf(Condition.Days(emptySet())))))
        assertEquals(listOf(RuleProblem.NoAreaId(Condition.InArea(" "))), WhenPresets.validate(f, Rule(listOf(Condition.InArea(" ")))))
        assertTrue(WhenPresets.validate(f, Rule(listOf(Condition.TimeWindow(22 * 60, 7 * 60)))).isEmpty())
    }

    // JSON

    @Test fun jsonKnownAndUnknown() {
        val full = ConditionsSnapshot(at(9, 5), FreeKind.HOLIDAY, asleep = false, driving = true, areas = setOf("work", "city"),
            dark = false, dnd = true, worn = true).toJson()
        assertEquals("09:05", full["time"])
        assertEquals("2026-11-30", full["date"])
        assertEquals("monday", full["day"])
        assertEquals(true, full["freeDay"])
        assertEquals("holiday", full["dayKind"])
        assertEquals(listOf("city", "work"), full["areas"])
        assertEquals(false, full["away"])
        assertEquals(true, full["driving"])
        assertEquals(true, full["dnd"])
        val empty = ConditionsSnapshot(at(9)).toJson()
        listOf("freeDay", "dayKind", "asleep", "driving", "areas", "away", "dark", "dnd", "worn").forEach {
            assertTrue(it, empty.containsKey(it))
            assertNull(it, empty[it])
        }
        assertEquals(true, ConditionsSnapshot(at(9), areas = emptySet()).toJson()["away"])
    }

    /** An area by its short id, which the log keeps readable; never whole (it would be masked as a token). */
    @Test fun anAreaHasItsShortIdInTheLog() {
        val area = listOf(Condition.InArea("area:0a1b2c3d-1111-4222-8333-444455556666"))
        for ((kind, expected) in listOf(ReasonKind.MET to "on: in area 0a1b2c3d", ReasonKind.NOT_MET to "off: not in area 0a1b2c3d")) {
            val line = Reason(kind, area).logText(kind == ReasonKind.MET)
            assertEquals(expected, line)
            assertEquals(expected, io.github.excusemi.pulsesquared.events.EventRedaction.text(line))
        }
    }
}
