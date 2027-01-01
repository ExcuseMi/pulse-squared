package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionCall
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 12-19 decisions in the engine: an all-day event at a time of day (T1), "Do it later" ends when the start is over
 * (T13), a waiting routine keeps waiting on an unknown condition (03-L8), a skipped notification judged again (03-I1).
 */
class RoutineDecisionsTest {
    private val min = 60_000L
    private val zone = ZoneId.of("Europe/Brussels")
    private val day = LocalDate.of(2026, 12, 21)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val t0 = at(day, 6)

    private val agenda = TriggerDef("app:calendar/event", "Event", "", Group.AGENDA, Shape.MOMENT, lead = "before", lateMinutes = 10, dayTime = "day_time",
        params = listOf(
            ParamSpec("before", "Before", ParamType.Duration(listOf(0, 10, 60, 1440), multi = true, lead = true), default = Arg.Ids(listOf("10"))),
            ParamSpec("day_time", "Time", ParamType.Time, required = false, default = Arg.Scalar("09:00")),
        ))
    private val arrived = TriggerDef("app:places/arrived", "Arrived", "", Group.PLACES, Shape.EVENT, endedBy = "app:places/left",
        params = listOf(ParamSpec("places", "Places", ParamType.Enum(listOf(Option("home", "Home"), Option("work", "Work")), multi = true))))
    private val left = TriggerDef("app:places/left", "Left", "", Group.PLACES, Shape.EVENT, endedBy = "app:places/arrived",
        params = listOf(ParamSpec("places", "Places", ParamType.Enum(listOf(Option("home", "Home"), Option("work", "Work")), multi = true))))
    private val fact = TriggerDef("app:fact", "Fact", "", Group.OTHER, Shape.EVENT, endedBy = "app:fact", endedByFlip = "to", params = listOf(
        ParamSpec("fact", "Fact", ParamType.Enum(listOf(Option("dark", "Dark")))),
        ParamSpec("to", "To", ParamType.Enum(listOf(Option("on", "On"), Option("off", "Off"))), default = Arg.Ids(listOf("on"))),
    ))
    private val connected = TriggerDef("app:watch/connected", "Connected", "", Group.WATCH, Shape.EVENT, endedBy = "app:watch/disconnected")
    private val disconnected = TriggerDef("app:watch/disconnected", "Disconnected", "", Group.WATCH, Shape.EVENT, endedBy = "app:watch/connected")
    private val button = TriggerDef("app:watch/button", "Button", "", Group.WATCH, Shape.EVENT)
    private val note = TriggerDef("app:phone/notification", "Notification", "", Group.PHONE_NOTIFICATIONS, Shape.MIRROR)
    private val message = StepDef("app:watch/message", "Message", watch = true)
    private val asleep = ConditionDef("app:sleep/asleep", "Asleep", "")
    private val catalog = RoutineCatalog.of(listOf(agenda, arrived, left, fact, connected, disconnected, button, note), listOf(asleep), listOf(message))

    private inner class Env : RoutineEnv {
        var now = t0
        var routines = listOf<Routine>()
        val facts = HashMap<String, Boolean?>()
        var sent = 0
        override fun now() = now
        override fun routines() = routines
        override val catalog: RoutineCatalog = this@RoutineDecisionsTest.catalog
        override fun health(r: Routine): Health = RoutineHealth.of(r, catalog, RefResolver.ANY)
        override fun holds(call: Call, watch: String) = facts[call.key]
        override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome { sent++; return StepOutcome.done() }
        override fun schedule(at: Long?) {}
        override fun log(line: String) {}
    }

    private fun routine(id: String, trigger: TriggerDef, args: Map<String, Arg> = emptyMap(), conditions: List<ConditionCall> = emptyList(),
        otherwise: Otherwise? = null) =
        Routine(id, on = true, trigger = Call(trigger.key, args), conditions = conditions, otherwise = otherwise, steps = listOf(StepCall("s1", Call(message.key))))

    private fun engine(vararg r: Routine): Pair<Env, RoutineEngine> {
        val env = Env().apply { routines = r.toList() }
        return env to RoutineEngine(env, MemoryRoutineState())
    }

    private val notAsleep = listOf(ConditionCall(Call("app:sleep/asleep"), not = true))

    // ---- T1: all-day events ----

    private fun wholeDay(d: LocalDate) = Moment("cal:1:e", d.atStartOfDay(zone).toInstant().toEpochMilli(), wholeDay = true)

    private fun timings(args: Map<String, Arg>, m: Moment) = RoutinePlanner.timings(agenda, Call(agenda.key, args), m, zone)

    @Test fun anAllDayEventFiresOnItsDayAtNineByDefault() {
        val t = timings(emptyMap(), wholeDay(day)).single()
        assertEquals(at(day, 9), t.fireAt)
        assertEquals("its late window after the time", at(day, 9, 10), t.until)
        assertEquals(0, t.lead)
    }

    @Test fun minutesUnderADayAreOneOccurrenceOnTheDay() {
        val t = timings(mapOf("before" to Arg.Ids(listOf("10", "60"))), wholeDay(day))
        assertEquals(listOf(at(day, 9)), t.map { it.fireAt })
    }

    @Test fun aLeadOfADayMovesItToTheDayBeforeAtTheSameTime() {
        val t = timings(mapOf("before" to Arg.Ids(listOf("1440", "0")), "day_time" to Arg.Scalar("07:30")), wholeDay(day))
        assertEquals(listOf(at(day.minusDays(1), 7, 30), at(day, 7, 30)), t.map { it.fireAt })
        assertEquals("may fire until its day starts", wholeDay(day).at, t.first().until)
    }

    /** A routine from before the time of day: its lead 10 already fired at 23:50; the event is not given again at 09:00. */
    @Test fun anAllDayEventDoneUnderTheOldLeadIsNotFiredAgain() {
        val m = wholeDay(day)
        val r = routine("r1", agenda)
        val done = Occurrence("r1", r.watch, agenda.key, m.key, m.at, 10, m.at - 10 * min, m.at, OccState.FIRED)
        fun plan(existing: List<Occurrence>) = RoutinePlanner.plan(listOf(r), { catalog.trigger(it) }, { true }, mapOf(agenda.key to listOf(m)),
            existing, now = m.at + 60 * min, zone = zone)
        assertTrue(plan(listOf(done)).put.isEmpty())
        assertEquals("without it, 09:00 that day", listOf(at(day, 9)), plan(emptyList()).put.map { it.fireAt })
        // A lead of a day is another day: still planned.
        val dayBefore = r.copy(trigger = Call(agenda.key, mapOf("before" to Arg.Ids(listOf("1440")))))
        val earlier = RoutinePlanner.plan(listOf(dayBefore), { catalog.trigger(it) }, { true }, mapOf(agenda.key to listOf(wholeDay(day.plusDays(2)))),
            listOf(done.copy(source = "cal:1:e", instant = wholeDay(day.plusDays(2)).at)), now = m.at + 60 * min, zone = zone)
        assertEquals(1, earlier.put.size)
    }

    /** Review 01-01 routines 2: the phone changed zone; the same whole day is another instant, not another event. */
    @Test fun aWholeDayReminderThatRanDoesNotRunAgainInAnotherZone() {
        val far = ZoneId.of("America/New_York")
        val event = day.plusDays(2)
        val r = routine("r1", agenda).let { it.copy(trigger = Call(agenda.key, mapOf("before" to Arg.Ids(listOf("1440"))))) }
        val there = Moment("cal:1:e", event.atStartOfDay(far).toInstant().toEpochMilli(), wholeDay = true)
        val before = wholeDay(event)
        val now = at(event.minusDays(1), 12)
        fun plan(old: Occurrence, m: Moment, z: ZoneId) = RoutinePlanner.plan(listOf(r), { catalog.trigger(it) }, { true }, mapOf(agenda.key to listOf(m)), listOf(old), now, z)
        val ran = Occurrence("r1", r.watch, agenda.key, before.key, before.at, 1440, at(event.minusDays(1), 9), before.at, OccState.FIRED, run = "run1")
        val p = plan(ran, there, far)
        assertTrue("it ran: nothing new", p.put.isEmpty())
        assertTrue(p.cancel.isEmpty() && p.retract.isEmpty())
        // One that waits moves with the zone: one occurrence, at the new zone's time.
        val open = plan(ran.copy(state = OccState.PENDING, run = null, fireAt = now + min), there, far)
        assertEquals(listOf(there.at), open.put.map { it.instant })
        assertEquals(1, open.delete.size)
        // The event moved a day in the same zone: another day, it reminds again.
        val moved = plan(ran, wholeDay(event.plusDays(1)), zone)
        assertEquals(listOf(wholeDay(event.plusDays(1)).at), moved.put.map { it.instant })
    }

    @Test fun aTimedEventKeepsItsLead() {
        val start = at(day, 14)
        val t = timings(emptyMap(), Moment("cal:1:t", start)).single()
        assertEquals(start - 10 * min, t.fireAt)
    }

    @Test fun aWholeDaySurvivesTheFeedKept() {
        val back = RoutinePlanner.decodeFeed(RoutinePlanner.encodeFeed(listOf(wholeDay(day), Moment("x", 5))))
        assertEquals(listOf(true, false), back.map { it.wholeDay })
    }

    @Test fun theEnginePlansTheAllDayEventAtItsTime() = runBlocking {
        val (env, e) = engine(routine("r1", agenda))
        // The engine plans in the phone's zone: the event's day and its 09:00 are of there, wherever the test runs.
        val phone = ZoneId.systemDefault()
        e.publish(agenda.key, listOf(wholeDay(day).copy(at = day.atStartOfDay(phone).toInstant().toEpochMilli())))
        val o = e.state.occurrences(states = setOf(OccState.PENDING)).single()
        assertEquals(day.atTime(9, 0).atZone(phone).toInstant().toEpochMilli(), o.fireAt)
        assertEquals(0, env.sent)
    }

    // ---- T13: "Do it later" ends when the start is over ----

    @Test fun leavingAgainEndsTheWaitOfArriving() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, mapOf("places" to Arg.Ids(listOf("home"))), notAsleep, Otherwise.Wait()))
        env.facts[asleep.key] = true
        e.fire(arrived.key, Fire("home:1", t0, mapOf("places" to listOf("home"))))
        assertEquals(1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        // Leaving another place ends nothing.
        e.fire(left.key, Fire("work:2", t0 + min, mapOf("places" to listOf("work"))))
        assertEquals(1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        e.fire(left.key, Fire("home:3", t0 + 2 * min, mapOf("places" to listOf("home"))))
        assertTrue(e.state.occurrences(states = setOf(OccState.WAITING)).isEmpty())
        assertEquals(RunEnd.EXPIRED, e.state.runs("r1").first().end)
        assertEquals("ended", e.state.runs("r1").first().why)
        env.facts[asleep.key] = false; e.wake()
        assertEquals(0, env.sent)
    }

    @Test fun aFactTurningOffEndsTheWaitOfItTurningOn() = runBlocking {
        val (env, e) = engine(routine("r1", fact, mapOf("fact" to Arg.Ids(listOf("dark")), "to" to Arg.Ids(listOf("on"))), notAsleep, Otherwise.Wait()))
        env.facts[asleep.key] = true
        e.fire(fact.key, Fire("fact:dark:1", t0, mapOf("fact" to listOf("dark"), "to" to listOf("on"))))
        e.fire(fact.key, Fire("fact:dark:2", t0 + min, mapOf("fact" to listOf("dark"), "to" to listOf("off"))))
        assertEquals(RunEnd.EXPIRED, e.state.runs("r1").first().end)
    }

    /** Two watches, a routine for every watch: the sync watch letting go does not end the kept watch's wait. */
    @Test fun anotherWatchsEndDoesNotEndTheWait() = runBlocking {
        val kept = "AA:00:00:00:00:01"
        val sync = "BB:00:00:00:00:01"
        val (env, e) = engine(routine("r1", connected, conditions = notAsleep, otherwise = Otherwise.Wait()))
        env.facts[asleep.key] = true
        e.fire(connected.key, Fire("link:$kept:1", t0, watch = kept))
        e.fire(connected.key, Fire("link:$sync:2", t0, watch = sync))
        assertEquals(2, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        e.fire(disconnected.key, Fire("unlink:$sync:3", t0 + min, watch = sync))
        val left = e.state.occurrences(states = setOf(OccState.WAITING))
        assertEquals("only the sync watch's wait ended", listOf("link:$kept:1"), left.map { it.source })
        env.facts[asleep.key] = false; env.now = t0 + 2 * min; e.wake()
        assertEquals(1, env.sent)
    }

    @Test fun aStartWithNoEndWaitsItsHours() = runBlocking {
        val (env, e) = engine(routine("r1", button, conditions = notAsleep, otherwise = Otherwise.Wait()))
        env.facts[asleep.key] = true
        e.fire(button.key, Fire("b:1", t0))
        env.now = t0 + 11 * 60 * min; env.facts[asleep.key] = false; e.wake()
        assertEquals(1, env.sent)
    }

    // ---- 03-L8: unknown keeps a waiting routine waiting ----

    @Test fun aWaitingRoutineKeepsWaitingOnAnUnknownCondition() = runBlocking {
        val (env, e) = engine(routine("r1", button, conditions = notAsleep, otherwise = Otherwise.Wait()))
        env.facts[asleep.key] = true
        e.fire(button.key, Fire("b:1", t0))
        env.facts[asleep.key] = null; env.now = t0 + min; e.wake()
        assertEquals(0, env.sent)
        assertEquals(1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        env.facts[asleep.key] = false; env.now = t0 + 2 * min; e.wake()
        assertEquals(1, env.sent)
    }

    @Test fun aNewFireIsNotHeldByAnUnknownCondition() = runBlocking {
        val (env, e) = engine(routine("r1", button, conditions = notAsleep, otherwise = Otherwise.Wait()))
        e.fire(button.key, Fire("b:1", t0))
        assertEquals(1, env.sent)
    }

    // ---- 03-I1: a skipped notification is judged again at its next post ----

    @Test fun aSkippedNotificationIsJudgedAgainAtItsNextPost() = runBlocking {
        val (env, e) = engine(routine("r1", note, conditions = notAsleep, otherwise = Otherwise.Skip))
        env.facts[asleep.key] = true
        e.fire(note.key, Fire("sbn:chat", t0))
        assertEquals(RunEnd.SKIPPED, e.state.runs("r1").single().end)
        // Still asleep: the next message adds no row.
        e.fire(note.key, Fire("sbn:chat", t0 + min))
        assertEquals(1, e.state.runs("r1").size)
        // Awake: the next message of the same chat reaches the watch.
        env.facts[asleep.key] = false
        e.fire(note.key, Fire("sbn:chat", t0 + 2 * min))
        assertEquals(1, env.sent)
        assertEquals(setOf(RunEnd.SKIPPED, RunEnd.FIRED), e.state.runs("r1").map { it.end }.toSet())
    }
}
