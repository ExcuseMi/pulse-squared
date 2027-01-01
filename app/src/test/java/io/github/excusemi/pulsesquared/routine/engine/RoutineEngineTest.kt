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
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The engine with a fake clock: leads get their own minute, the late window, feeds republished, moved and removed,
 * the claim, conditions that wait or skip and expire, mirrors, the first of several buzzing, and the records.
 */
class RoutineEngineTest {
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    private val rain = TriggerDef("js:weather/precipitation", "Rain", "", Group.WEATHER, Shape.MOMENT, lead = "before", tolerance = 90, params = listOf(
        ParamSpec("kinds", "Kinds", ParamType.Enum(listOf(Option("any", "Any"), Option("rain", "Rain"), Option("snow", "Snow")), multi = true), default = Arg.Ids(listOf("any"))),
        ParamSpec("before", "Before", ParamType.Duration(listOf(15, 30), multi = true), default = Arg.Ids(listOf("15"))),
    ))
    private val prayer = TriggerDef("js:prayer_times/prayer", "Prayer", "", Group.OTHER, Shape.MOMENT, lead = "before", lateMinutes = 15, params = listOf(
        ParamSpec("before", "Before", ParamType.Duration(listOf(0, 10), multi = true), default = Arg.Ids(listOf("0"))),
    ))
    private val clock = TriggerDef("app:time/at", "At a time", "", Group.OTHER, Shape.MOMENT, lateMinutes = 10, retracts = false)
    private val arrived = TriggerDef("app:places/arrived", "Arrived", "", Group.PLACES, Shape.EVENT)
    private val note = TriggerDef("app:phone/notification", "Notification", "", Group.PHONE_NOTIFICATIONS, Shape.MIRROR)
    private val agenda = TriggerDef("app:calendar/event", "Event", "", Group.AGENDA, Shape.MOMENT, lateMinutes = 15, params = listOf(
        ParamSpec("calendars", "Calendars", ParamType.Refs(RefKinds.CALENDAR)),
    ))
    private val message = StepDef("app:watch/message", "Message", watch = true)
    private val fail = StepDef("app:test/fail", "Fail")
    private val asleep = ConditionDef("app:sleep/asleep", "Asleep", "")
    private val atPlace = ConditionDef("app:places/at", "At a place", "I am at {place}")
    private val catalog = RoutineCatalog.of(listOf(rain, prayer, clock, arrived, note, agenda), listOf(asleep, atPlace), listOf(message, fail))

    private inner class Env : RoutineEnv {
        var now = t0
        var routines = listOf<Routine>()
        val facts = HashMap<String, Boolean?>()
        val sent = mutableListOf<Triple<String, StepContext, Boolean>>()
        val retracted = mutableListOf<Occurrence>()
        val lines = mutableListOf<String>()
        var alarm: Long? = null
        var refs: RefResolver = RefResolver.ANY
        override fun now() = now
        override fun routines() = routines
        override var catalog: RoutineCatalog = this@RoutineEngineTest.catalog
        var ready = true
        val recorded = mutableListOf<Run>()
        override fun providersReady() = ready
        override fun recorded(r: Run) { recorded += r }
        override fun health(r: Routine): Health = RoutineHealth.of(r, catalog, refs)
        override fun holds(call: Call, watch: String) = facts[call.key]
        override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome {
            if (def == fail) return StepOutcome.failed("nope")
            sent += Triple(ctx.routine.id, ctx, ctx.silent)
            return StepOutcome.done("sent", message = sent.size, alerted = !ctx.silent && !ctx.update)
        }
        override suspend fun retract(o: Occurrence) { retracted += o }
        override fun schedule(at: Long?) { alarm = at }
        override fun log(line: String) { lines += line }
        val names = HashMap<String, String>()
        override fun routineName(id: String): String? = names[id]
    }

    private fun routine(id: String, trigger: TriggerDef, args: Map<String, Arg> = emptyMap(), on: Boolean = true, conditions: List<ConditionCall> = emptyList(),
        otherwise: Otherwise? = null, steps: List<StepCall> = listOf(StepCall("s1", Call(message.key)))) =
        Routine(id, on = on, trigger = Call(trigger.key, args), conditions = conditions, otherwise = otherwise, steps = steps)

    private fun engine(vararg r: Routine): Pair<Env, RoutineEngine> {
        val env = Env().apply { routines = r.toList() }
        return env to RoutineEngine(env, MemoryRoutineState())
    }

    private fun spell(key: String, at: Long, kind: String = "rain") = Moment(key, at, attrs = mapOf("kinds" to listOf(kind)), values = mapOf("start" to at.toString()))

    /** The process ends while a step runs (its message may have gone out): the next one says so once and sends nothing again. */
    @Test fun aRunCutOffByTheEndOfTheProcessIsRecordedAndNotRunAgain() = runBlocking {
        val r = routine("r1", clock, steps = listOf(StepCall("s1", Call(message.key)), StepCall("s2", Call(fail.key)), StepCall("s3", Call(message.key))))
        val next = routine("r2", clock)
        val state = MemoryRoutineState()
        val at = kotlinx.coroutines.CompletableDeferred<Unit>()
        val env = Env().apply { routines = listOf(r, next) }
        val stuck = RoutineEngine(object : RoutineEnv by env {
            override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome =
                if (step.id == "s2") { at.complete(Unit); kotlinx.coroutines.awaitCancellation() } else env.step(step, def, ctx)
        }, state)
        val process = launch { stuck.publish(clock.key, listOf(Moment("time:08:00:d1", t0))) }
        at.await()
        process.cancel()
        process.join()
        assertEquals(1, env.sent.size)
        assertEquals("nothing recorded yet", 0, state.runs().size)

        val again = Env().apply { routines = listOf(r, next); now = t0 + 2 * min }
        val e = RoutineEngine(again, state)
        e.wake()
        val run = state.runs("r1").single()
        assertEquals(RunEnd.CUT_OFF, run.end)
        assertEquals(t0, run.at)
        assertEquals(listOf(true to "sent", null to "cut_off", null to "not_run"), run.steps.map { it.ok to it.code })
        assertEquals("the one that waited behind it runs, inside its window", listOf("r2"), again.sent.map { it.first })
        e.wake(); RoutineEngine(again, state).replan()
        assertEquals(1, state.runs("r1").size)
        assertEquals(1, again.sent.size)
        assertEquals("nothing left behind", emptyMap<String, String>(), state.values("running:"))
    }

    /** A busy chat: a forwarded phone notification writes no record of a run that goes on, any other run does. */
    @Test fun aForwardedNotificationKeepsNoRunningRecord() = runBlocking {
        for ((def, kept) in listOf(note to false, clock to true)) {
            val memory = MemoryRoutineState()
            val written = mutableListOf<String>()
            val state = object : RoutineState by memory {
                override fun putValue(key: String, json: String?) { if (key.startsWith("running:")) written += key; memory.putValue(key, json) }
            }
            val env = Env().apply { routines = listOf(routine("r1", def)) }
            val e = RoutineEngine(env, state)
            if (def === note) e.fire(note.key, Fire("key1", t0)) else e.publish(clock.key, listOf(Moment("time:08:00:d1", t0)))
            assertEquals(def.key, 1, memory.runs("r1").size)
            assertEquals(def.key, kept, written.isNotEmpty())
        }
    }

    @Test fun eachLeadHasItsOwnMinute() = runBlocking {
        val (env, e) = engine(routine("r1", rain, mapOf("before" to Arg.Ids(listOf("15", "30")))))
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        assertEquals(t0 + 30 * min, env.alarm)
        env.now = t0 + 30 * min; e.wake()
        assertEquals(1, env.sent.size)
        assertEquals(t0 + 45 * min, env.alarm)
        env.now = t0 + 45 * min; e.wake()
        assertEquals(2, env.sent.size)
        assertEquals(listOf(30, 15), env.sent.map { it.second.occurrence.lead })
        assertNull(env.alarm)
    }

    @Test fun lateWindowFiresThenMisses() = runBlocking {
        val (env, e) = engine(routine("r1", prayer))
        e.publish(prayer.key, listOf(Moment("prayer:dhuhr", t0 + 5 * min), Moment("prayer:asr", t0 + 20 * min)))
        env.now = t0 + 24 * min; e.wake()
        assertEquals("asr is 4 min late, inside 15", listOf(t0 + 20 * min), env.sent.map { it.second.occurrence.instant })
        val ends = e.state.runs().map { it.end }.sorted()
        assertEquals(listOf(RunEnd.FIRED, RunEnd.MISSED), ends)
    }

    @Test fun sameFeedAgainFiresOnceAndTwoInstantsFireTwice() = runBlocking {
        val (env, e) = engine(routine("r1", prayer))
        val feed = listOf(Moment("prayer:dhuhr", t0 + 10 * min), Moment("prayer:dhuhr", t0 + 70 * min))
        e.publish(prayer.key, feed)
        env.now = t0 + 10 * min; e.wake()
        e.publish(prayer.key, feed)
        e.wake()
        assertEquals(1, env.sent.size)
        env.now = t0 + 70 * min; e.publish(prayer.key, feed)
        assertEquals("the same name at another instant is another occurrence", 2, env.sent.size)
    }

    @Test fun movedWithinToleranceIsTheSameAndBeyondIsNew() = runBlocking {
        val (env, e) = engine(routine("r1", rain))
        e.publish(rain.key, listOf(spell("s", t0 + 60 * min)))
        e.publish(rain.key, listOf(spell("s", t0 + 80 * min)))
        assertEquals("moved 20 min, within 90: one pending, due at its new time", listOf(t0 + 65 * min), e.state.occurrences(states = setOf(OccState.PENDING)).map { it.fireAt })
        env.now = t0 + 65 * min; e.wake()
        e.publish(rain.key, listOf(spell("s", t0 + 90 * min)))
        e.wake()
        assertEquals("refined after it fired: no second fire", 1, env.sent.size)
    }

    /** A time routine's time changed: its moment leaves the clock's feed, but what it sent stays on the watch. */
    @Test fun anEditedTimeTakesNothingBack() = runBlocking {
        val (env, e) = engine(routine("r1", clock))
        e.publish(clock.key, listOf(Moment("time:08:00:d1", t0 + 10 * min)))
        env.now = t0 + 10 * min; e.wake()
        assertEquals(1, env.sent.size)
        env.now = t0 + 12 * min
        e.publish(clock.key, listOf(Moment("time:08:30:d1", t0 + 40 * min)))
        assertEquals(emptyList<Occurrence>(), env.retracted)
        assertEquals(OccState.FIRED, e.state.occurrences().single { it.source == "time:08:00:d1" }.state)
        assertEquals("the new time is planned", listOf(t0 + 40 * min), e.state.occurrences(states = setOf(OccState.PENDING)).map { it.fireAt })
    }

    /** Review 01-01 routines 1: a feed that lacks a moment for one publish (a start, a plugin off and on, a failed read). */
    @Test fun aReminderThatRanDoesNotRunAgainWhenItsMomentComesBack() = runBlocking {
        val (env, e) = engine(routine("r1", rain))
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        env.now = t0 + 45 * min; e.wake()
        assertEquals(1, env.sent.size)
        e.publish(rain.key, emptyList())
        env.now = t0 + 46 * min
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        e.wake()
        assertEquals("back at the same instant: it ran already", 1, env.sent.size)
        assertEquals(1, e.state.runs("r1").count { it.end == RunEnd.FIRED })
    }

    /** One that had not run yet is planned again, and one that really moved reminds again. */
    @Test fun aMomentThatComesBackUnrunOrMovedStillRuns() = runBlocking {
        val (env, e) = engine(routine("r1", rain))
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        e.publish(rain.key, emptyList())
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        env.now = t0 + 45 * min; e.wake()
        assertEquals("cancelled before it ran: it runs", 1, env.sent.size)
        e.publish(rain.key, emptyList())
        e.publish(rain.key, listOf(spell("a", t0 + 100 * min)))
        env.now = t0 + 85 * min; e.wake()
        assertEquals("moved: it reminds again", 2, env.sent.size)
    }

    @Test fun movedOutOfTheFeedIsCancelledAndAFiredOneIsRetracted() = runBlocking {
        val (env, e) = engine(routine("r1", rain))
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min), spell("b", t0 + 200 * min)))
        env.now = t0 + 45 * min; e.wake()
        e.publish(rain.key, emptyList())
        assertEquals(listOf("a"), env.retracted.map { it.source })
        assertEquals(OccState.CANCELLED, e.state.occurrences().single { it.source == "b" }.state)
        assertNull(env.alarm)
    }

    @Test fun argsFilterTheFeed() = runBlocking {
        val (env, e) = engine(routine("r1", rain, mapOf("kinds" to Arg.Ids(listOf("snow")))), routine("r2", rain))
        e.publish(rain.key, listOf(spell("a", t0 + 15 * min, "rain"), spell("b", t0 + 15 * min, "snow")))
        assertEquals(listOf("r1:b", "r2:a", "r2:b"), env.sent.map { it.first + ":" + it.second.occurrence.source }.sorted())
    }

    @Test fun turningOnInsideTheLateWindowFires() = runBlocking {
        val off = routine("r1", prayer, on = false)
        val (env, e) = engine(off)
        e.publish(prayer.key, listOf(Moment("prayer:dhuhr", t0)))
        env.now = t0 + 5 * min; e.wake()
        assertEquals(0, env.sent.size)
        env.routines = listOf(off.copy(on = true)); e.replan()
        assertEquals(1, env.sent.size)
        env.routines = listOf(off.copy(on = false)); e.replan()
        env.routines = listOf(off.copy(on = true)); e.replan()
        assertEquals("fired once, never again", 1, env.sent.size)
    }

    @Test fun twoWakesAtOnceFireOnce() = runBlocking {
        val env = Env().apply { routines = listOf(routine("r1", prayer)) }
        val state = MemoryRoutineState()
        val a = RoutineEngine(env, state)
        val b = RoutineEngine(env, state)
        a.publish(prayer.key, listOf(Moment("p", t0 + min)))
        env.now = t0 + min
        listOf(async { a.wake() }, async { b.wake() }, async { a.wake() }).awaitAll()
        assertEquals(1, env.sent.size)
    }

    @Test fun heldWaitsThenFiresOnAChange() = runBlocking {
        val (env, e) = engine(routine("r1", rain, conditions = listOf(ConditionCall(Call(asleep.key), not = true))))
        env.facts[asleep.key] = true
        e.publish(rain.key, listOf(spell("a", t0 + 15 * min)))
        assertEquals(0, env.sent.size)
        val held = e.state.runs().single()
        assertEquals(RunEnd.HELD, held.end)
        assertEquals(Part.Condition(0), held.part)
        assertEquals("condition:app:sleep/asleep", held.why)
        assertEquals("rechecked at its deadline", t0 + 15 * min + 1, env.alarm)
        env.now = t0 + 5 * min; env.facts[asleep.key] = false; e.wake()
        assertEquals(1, env.sent.size)
        assertEquals(listOf(RunEnd.FIRED, RunEnd.HELD), e.state.runs().map { it.end })
    }

    @Test fun heldUntilItsDeadlineExpires() = runBlocking {
        val (env, e) = engine(routine("r1", rain, conditions = listOf(ConditionCall(Call(asleep.key), not = true))))
        env.facts[asleep.key] = true
        e.publish(rain.key, listOf(spell("a", t0 + 15 * min)))
        env.now = t0 + 16 * min; e.wake()
        val expired = e.state.runs().first()
        assertEquals(RunEnd.EXPIRED, expired.end)
        assertEquals(Part.Condition(0), expired.part)
        assertEquals(0, env.sent.size)
    }

    @Test fun unknownDoesNotHoldBack() = runBlocking {
        val (env, e) = engine(routine("r1", rain, conditions = listOf(ConditionCall(Call(asleep.key), not = true))))
        e.publish(rain.key, listOf(spell("a", t0 + 15 * min)))
        assertEquals(1, env.sent.size)
    }

    @Test fun anEventSkipsByDefault() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, conditions = listOf(ConditionCall(Call(asleep.key)))))
        env.facts[asleep.key] = false
        e.fire(arrived.key, Fire("home", t0))
        assertEquals(RunEnd.SKIPPED, e.state.runs().single().end)
        env.facts[asleep.key] = true; e.wake()
        assertEquals(0, env.sent.size)
        e.fire(arrived.key, Fire("home", t0 + min))
        assertEquals(1, env.sent.size)
    }

    @Test fun anEventMayWaitWhenAsked() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, conditions = listOf(ConditionCall(Call(asleep.key))), otherwise = Otherwise.Wait(30)))
        env.facts[asleep.key] = false
        e.fire(arrived.key, Fire("home", t0))
        assertEquals(t0 + 30 * min + 1, env.alarm)
        env.now = t0 + 31 * min; e.wake()
        assertEquals(listOf(RunEnd.EXPIRED, RunEnd.HELD), e.state.runs().map { it.end })
    }

    /** Review 12-18 slice 03 M3: a waiting occurrence first looked at after its wait (the phone was off) expires, not fires late. */
    @Test fun aWaitingOneLookedAtAfterItsWaitExpires() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, conditions = listOf(ConditionCall(Call(asleep.key))), otherwise = Otherwise.Wait(30)))
        env.facts[asleep.key] = false
        e.fire(arrived.key, Fire("home", t0))
        // The phone was off at the deadline; at its next look nothing holds it back any more.
        env.facts[asleep.key] = true
        env.now = t0 + 8 * 60 * min; e.wake()
        assertEquals(0, env.sent.size)
        assertEquals(listOf(RunEnd.EXPIRED, RunEnd.HELD), e.state.runs().map { it.end })
        assertEquals("late", e.state.runs().first().why)
    }

    /** After a restart of the phone nothing is remembered, and the kept occurrences still say fired. */
    @Test fun whatComesBackAfterARestartAlertsNothing() = runBlocking {
        val pill = mapOf("title" to "Pills", "text" to "Take one")
        val (env, e) = engine(routine("r1", note))
        e.fire(note.key, Fire("sbn:1", t0, values = pill, news = News.FIRST, time = t0))
        env.now = t0 + 60 * min
        e.fire(note.key, Fire("sbn:1", env.now, values = pill, news = News.FIRST, time = t0))
        assertEquals(listOf(false, true), env.sent.map { it.second.update })
        env.now = t0 + 120 * min
        e.fire(note.key, Fire("sbn:1", env.now, values = pill, news = News.FIRST, time = env.now))
        assertFalse("a later time is news", env.sent.last().second.update)
        e.fire(note.key, Fire("sbn:1", env.now, values = pill + ("text" to "Take two"), news = News.FIRST))
        assertFalse("another text is news", env.sent.last().second.update)
        assertEquals(3, e.state.runs("r1").size)
    }

    /** "Only alert once" is about a second alert: one held back so far has had none. */
    @Test fun onlyAlertOnceStillAlertsWhereItDidNotYet() = runBlocking {
        val (env, e) = engine(routine("r1", note, conditions = listOf(ConditionCall(Call(asleep.key), not = true))))
        env.facts[asleep.key] = true
        e.fire(note.key, Fire("sbn:1", t0, news = News.FIRST))
        env.facts[asleep.key] = false
        repeat(2) { e.fire(note.key, Fire("sbn:1", t0 + min, news = News.CHANGED)) }
        assertEquals("once with its alert, then silent", listOf(false, true), env.sent.map { it.third })
    }

    @Test fun whatComesTooSoonIsSentOnAtMostSoOftenAMinute() = runBlocking {
        val (env, e) = engine(routine("r1", note))
        repeat(10) { e.fire(note.key, Fire("sbn:1", t0 + it, news = if (it == 0) News.FIRST else News.SOON)) }
        assertEquals(RoutineEngine.PER_MINUTE, env.sent.count { it.second.sendOn })
    }

    /** An update that is no news stays silent and is no run; [newsUnderTheSameKeyRunsAsANewOne] is the other half of the rule. */
    @Test fun mirrorUpdatesInPlaceAndEndsWhatWaits() = runBlocking {
        val (env, e) = engine(routine("r1", note), routine("r2", note, conditions = listOf(ConditionCall(Call(asleep.key), not = true)), otherwise = Otherwise.Wait()))
        env.facts[asleep.key] = true
        e.fire(note.key, Fire("sbn:1", t0, values = mapOf("text" to "a")))
        e.fire(note.key, Fire("sbn:1", t0 + min, values = mapOf("text" to "b"), news = News.QUIET))
        assertEquals(listOf(false, true), env.sent.map { it.second.update })
        assertEquals("b", env.sent.last().second.values["text"])
        assertEquals("an update is no new run", 1, e.state.runs("r1").size)
        e.end(note.key, "sbn:1")
        assertEquals(RunEnd.EXPIRED, e.state.runs("r2").first().end)
        assertEquals("ended", e.state.runs("r2").first().why)
        env.facts[asleep.key] = false; e.wake()
        e.fire(note.key, Fire("sbn:1", t0 + 2 * min))
        assertEquals("posted again after its removal: a new occurrence for both", 4, env.sent.size)
    }

    /** An app that reuses one id: its next reminder alerts and is a run of its own, in the place of the first on the watch. */
    @Test fun newsUnderTheSameKeyRunsAsANewOne() = runBlocking {
        val (env, e) = engine(routine("r1", note))
        e.fire(note.key, Fire("sbn:1", t0, values = mapOf("text" to "a"), news = News.NEW))
        e.fire(note.key, Fire("sbn:1", t0 + min, values = mapOf("text" to "b"), news = News.NEW))
        assertEquals("both alert, neither as an update", listOf(false, false), env.sent.map { it.second.update || it.third })
        assertEquals("b", env.sent.last().second.values["text"])
        assertEquals(listOf(RunEnd.FIRED, RunEnd.FIRED), e.state.runs("r1").map { it.end })
        assertEquals("the same occurrence: its message is replaced", 1, env.sent.map { it.second.occurrence.id }.distinct().size)
        for (quiet in listOf(News.SOON, News.CHANGED, News.QUIET, News.SAME)) e.fire(note.key, Fire("sbn:1", t0 + 2 * min, news = quiet))
        assertEquals("the rest only updates", List(4) { true }, env.sent.drop(2).map { it.second.update && it.third })
        assertEquals("only what came too soon is sent on", listOf(true, false, false, false), env.sent.drop(2).map { it.second.sendOn })
        assertEquals(2, e.state.runs("r1").size)
    }

    @Test fun newsUnderTheSameKeyIsJudgedByTheConditionsAgain() = runBlocking {
        val awake = listOf(ConditionCall(Call(asleep.key), not = true))
        val (env, e) = engine(routine("r1", note, conditions = awake), routine("r2", note, conditions = awake, otherwise = Otherwise.Wait()))
        env.facts[asleep.key] = false
        e.fire(note.key, Fire("sbn:1", t0, news = News.NEW))
        assertEquals(2, env.sent.size)
        env.facts[asleep.key] = true
        e.fire(note.key, Fire("sbn:1", t0 + min, news = News.NEW))
        assertEquals("held for both", 2, env.sent.size)
        assertEquals(RunEnd.SKIPPED, e.state.runs("r1").first().end)
        assertEquals(RunEnd.HELD, e.state.runs("r2").first().end)
        env.facts[asleep.key] = false; e.wake()
        assertEquals("the one that waits goes now, with its alert", listOf("r2" to false), env.sent.drop(2).map { it.first to it.second.update })
        // The skipped one: the same post again is nothing new, a change without an alert goes in silently.
        e.fire(note.key, Fire("sbn:1", t0 + 2 * min, news = News.SAME))
        assertEquals(1, env.sent.count { it.first == "r1" })
        e.fire(note.key, Fire("sbn:1", t0 + 3 * min, news = News.QUIET))
        assertEquals(listOf(false, true), env.sent.filter { it.first == "r1" }.map { it.third })
    }

    @Test fun ofSeveralAtOnceTheFirstBuzzes() = runBlocking {
        val (env, e) = engine(routine("r1", rain, conditions = listOf(ConditionCall(Call(asleep.key), not = true))),
            routine("r2", prayer, args = mapOf("before" to Arg.Ids(listOf("10"))), conditions = listOf(ConditionCall(Call(asleep.key), not = true))))
        env.facts[asleep.key] = true
        e.publish(rain.key, listOf(spell("a", t0 + 15 * min)))
        e.publish(prayer.key, listOf(Moment("p", t0 + 10 * min)))
        env.facts[asleep.key] = false; e.wake()
        assertEquals(listOf(false, true), env.sent.map { it.third })
    }

    @Test fun brokenIsRecordedOncePerCause() = runBlocking {
        val gone = routine("r1", arrived, steps = listOf(StepCall("s1", Call("js:gone/x"))))
        val (env, e) = engine(gone)
        e.fire(arrived.key, Fire("home", t0))
        e.fire(arrived.key, Fire("home", t0 + min))
        e.replan()
        assertEquals(listOf(RunEnd.BROKEN), e.state.runs().map { it.end })
        assertEquals("step:s1 provider_missing", e.state.runs().single().why)
        assertEquals(0, env.sent.size)
    }

    /** At app start a plugin's provider registers after the first plan: no broken run, and none once it is there. */
    @Test fun aProviderNotRegisteredYetAtStartIsNotBroken() = runBlocking {
        val (env, e) = engine(routine("r1", soon))
        env.ready = false
        e.replan()
        e.fire(soon.key, Fire("x", t0))
        assertEquals(emptyList<Run>(), e.state.runs())
        assertEquals(emptyList<Run>(), env.recorded)
        env.catalog = RoutineCatalog.of(listOf(soon), steps = listOf(message))
        env.ready = true
        e.replan()
        assertEquals("the early fire fired once ready", listOf(RunEnd.FIRED), e.state.runs().map { it.end })
        assertFalse(env.lines.any { "broken" in it || "works again" in it })
    }

    /** A provider still missing once the providers are registered (plugin removed): broken, recorded. */
    @Test fun aProviderStillMissingOnceReadyIsBroken() = runBlocking {
        val (env, e) = engine(routine("r1", soon))
        env.ready = false
        e.replan()
        assertEquals(emptyList<Run>(), e.state.runs())
        env.ready = true
        e.replan()
        assertEquals(listOf(RunEnd.BROKEN), e.state.runs().map { it.end })
        assertEquals("trigger provider_missing", e.state.runs().single().why)
        assertEquals(1, env.recorded.size)
    }

    private val soon = TriggerDef("js:rain/rain_soon", "Rain soon", "", Group.WEATHER, Shape.EVENT)
    private val withSoon = RoutineCatalog.of(listOf(rain, prayer, clock, arrived, note, agenda, soon), listOf(asleep, atPlace), listOf(message, fail))
    private val noRain = RoutineCatalog.of(listOf(prayer, clock, arrived, note, agenda), listOf(asleep, atPlace), listOf(message, fail))

    /** An app start (an update) while it waits on a condition: its provider registers late, it waits on, then fires. */
    @Test fun aWaitingOccurrenceSurvivesAnAppStart() = runBlocking {
        val (env, e) = engine(routine("r1", soon, conditions = listOf(ConditionCall(Call(asleep.key), not = true)), otherwise = Otherwise.Wait()))
        env.catalog = withSoon
        env.facts[asleep.key] = true
        e.fire(soon.key, Fire("x", t0))
        assertEquals(1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        env.catalog = catalog; env.ready = false; env.now = t0 + min
        e.replan(); e.wake()
        assertEquals("still waiting", 1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        env.catalog = withSoon; env.ready = true; env.facts[asleep.key] = false
        e.replan()
        assertEquals(listOf(RunEnd.FIRED, RunEnd.HELD), e.state.runs().map { it.end }.sortedBy { it.name })
        assertEquals(1, env.sent.size)
    }

    /** A fire of a trigger whose provider is not registered yet: fired once the providers are ready. */
    @Test fun anEventInTheStartWindowFiresAfterReady() = runBlocking {
        val (env, e) = engine(routine("r1", soon))
        env.ready = false
        e.fire(soon.key, Fire("x", t0))
        assertEquals(0, env.sent.size)
        env.catalog = withSoon; env.ready = true
        e.replan()
        assertEquals(listOf(RunEnd.FIRED), e.state.runs().map { it.end })
        assertEquals(1, env.sent.size)
    }

    /** A known trigger, a step's provider not registered yet: kept pending, fired once it is there. */
    @Test fun aFireWithAStepNotRegisteredYetWaitsForReady() = runBlocking {
        val late = StepDef("js:late/x", "Late")
        val (env, e) = engine(routine("r1", arrived, steps = listOf(StepCall("s1", Call(late.key)))))
        env.ready = false
        e.fire(arrived.key, Fire("home", t0))
        assertEquals(emptyList<Run>(), e.state.runs())
        assertEquals(1, e.state.occurrences(states = setOf(OccState.PENDING)).size)
        assertEquals("only the retry while held, no busy alarm", t0 + RoutineEngine.HELD_RETRY_MS, env.alarm)
        env.catalog = RoutineCatalog.of(listOf(arrived), listOf(asleep), listOf(message, late))
        env.ready = true
        e.replan()
        assertEquals(listOf(RunEnd.FIRED), e.state.runs().map { it.end })
    }

    /** The same, its step's provider still missing once ready: broken then, the occurrence cancelled. */
    @Test fun aFireWithAStepStillMissingIsBrokenAfterReady() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, steps = listOf(StepCall("s1", Call("js:late/x")))))
        env.ready = false
        e.fire(arrived.key, Fire("home", t0))
        assertEquals(emptyList<Run>(), e.state.runs())
        env.ready = true
        e.replan()
        assertEquals(listOf(RunEnd.BROKEN), e.state.runs().map { it.end })
        assertEquals(1, e.state.occurrences(states = setOf(OccState.CANCELLED)).size)
    }

    /** A timed occurrence whose late window passes while its provider registers: missed once ready, not cancelled. */
    @Test fun aTimedOccurrencePastItsWindowInTheStartWindowIsMissed() = runBlocking {
        val (env, e) = engine(routine("r1", rain, mapOf("before" to Arg.Ids(listOf("15")))))
        e.publish(rain.key, listOf(spell("a", t0 + 30 * min)))
        assertEquals(1, e.state.occurrences(states = setOf(OccState.PENDING)).size)
        env.catalog = noRain; env.ready = false; env.now = t0 + 10 * 60 * min
        e.replan(); e.wake()
        assertEquals("kept", 1, e.state.occurrences(states = setOf(OccState.PENDING)).size)
        env.catalog = catalog; env.ready = true
        e.replan()
        assertEquals(listOf(RunEnd.MISSED), e.state.runs().map { it.end })
    }

    /** A plugin's calendar is listed only while its plugin runs: not gone before the providers are ready. */
    @Test fun aPluginCalendarIsNotGoneBeforeReady() = runBlocking {
        val plug = Ref(RefKinds.CALENDAR, "js:cal.c1", "Plugin calendar")
        val (env, e) = engine(routine("r1", agenda, mapOf("calendars" to Arg.Refs(listOf(plug)))))
        env.refs = RefResolver.of()
        env.ready = false
        e.replan()
        assertEquals(emptyList<Run>(), e.state.runs())
        env.ready = true
        e.replan()
        assertEquals("trigger ref_gone:calendar", e.state.runs().single().why)
    }

    /** A WAITING one whose wait ended during the start window: no alarm at once (no busy loop), expired once ready. */
    @Test fun aWaitingOccurrencePastItsWaitSetsNoAlarmBeforeReady() = runBlocking {
        val (env, e) = engine(routine("r1", soon, conditions = listOf(ConditionCall(Call(asleep.key), not = true)), otherwise = Otherwise.Wait(30)))
        env.catalog = withSoon
        env.facts[asleep.key] = true
        e.fire(soon.key, Fire("x", t0))
        assertEquals(1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        env.catalog = catalog; env.ready = false; env.now = t0 + 60 * min
        e.replan(); e.wake()
        assertEquals("only the retry while held, no busy alarm", t0 + 60 * min + RoutineEngine.HELD_RETRY_MS, env.alarm)
        assertEquals(1, e.state.occurrences(states = setOf(OccState.WAITING)).size)
        env.catalog = withSoon; env.ready = true
        e.replan()
        assertEquals(listOf(RunEnd.EXPIRED, RunEnd.HELD), e.state.runs().map { it.end }.sortedBy { it.name })
    }

    /** Held during the start window, then turned off or deleted: cancelled once ready, no run. */
    @Test fun aHeldFireOfARoutineTurnedOffOrDeletedIsCancelled() = runBlocking {
        for (deleted in listOf(false, true)) {
            val r = routine("r1", arrived, steps = listOf(StepCall("s1", Call("js:late/x"))))
            val (env, e) = engine(r)
            env.ready = false
            e.fire(arrived.key, Fire("home", t0))
            assertEquals(1, e.state.occurrences(states = setOf(OccState.PENDING)).size)
            env.routines = if (deleted) emptyList() else listOf(r.copy(on = false))
            env.ready = true
            e.replan()
            assertEquals(emptyList<Run>(), e.state.runs())
            assertEquals(1, e.state.occurrences(states = setOf(OccState.CANCELLED)).size)
            assertEquals(0, env.sent.size)
        }
    }

    /** A start-order problem next to a real one: not held as live, not recorded before ready, broken with both after. */
    @Test fun aMixedStartOrderAndRealProblemIsBrokenOnceReady() = runBlocking {
        val (env, e) = engine(routine("r1", agenda, mapOf("calendars" to Arg.Refs(listOf(work))), steps = listOf(StepCall("s1", Call("js:late/x")))))
        env.refs = RefResolver.of()
        env.ready = false
        e.publish(agenda.key, listOf(Moment("ev1", t0 + 5 * min, attrs = mapOf("calendars" to listOf("c1")))))
        assertEquals(emptyList<Run>(), e.state.runs())
        assertEquals("not planned", 0, e.state.occurrences(states = setOf(OccState.PENDING)).size)
        env.ready = true
        e.replan()
        assertEquals("trigger ref_gone:calendar,step:s1 provider_missing", e.state.runs().single().why)
    }

    /** An early fire whose thing ended before the providers were ready is not fired after. */
    @Test fun anEndedEarlyFireIsDropped() = runBlocking {
        val (env, e) = engine(routine("r1", soon))
        env.ready = false
        e.fire(soon.key, Fire("x", t0))
        e.end(soon.key, "x")
        env.catalog = withSoon; env.ready = true
        e.replan()
        assertEquals(0, env.sent.size)
    }

    /** Something held: the retry, or a real alarm before it. Once ready (the grace over too): the real alarm alone. */
    @Test fun theHeldRetryIsTheMinWithRealAlarmsAndEndsAtReady() = runBlocking {
        val held = routine("r1", arrived, steps = listOf(StepCall("s1", Call("js:late/x"))))
        val (env, e) = engine(held, routine("r2", prayer))
        env.ready = false
        e.fire(arrived.key, Fire("home", t0))
        e.publish(prayer.key, listOf(Moment("p", t0 + 5 * 60 * min)))
        assertEquals("the retry before the real alarm", t0 + RoutineEngine.HELD_RETRY_MS, env.alarm)
        e.publish(prayer.key, listOf(Moment("p", t0 + 5_000)))
        assertEquals("a real alarm before the retry", t0 + 5_000, env.alarm)
        e.publish(prayer.key, listOf(Moment("p", t0 + 5 * 60 * min)))
        // The hub never gets ready: the grace ends it, the held one is judged and the real alarm stays.
        env.ready = true; env.now = t0 + 3 * min
        e.wake()
        assertEquals(t0 + 5 * 60 * min, env.alarm)
        e.replan()
        assertEquals(listOf(RunEnd.BROKEN), e.state.runs().map { it.end })
        assertEquals(t0 + 5 * 60 * min, env.alarm)
    }

    /** The registry refreshed and ready set in one step under the engine's lock: no broken run from a pass between. */
    @Test fun providersReadyUnderTheLockJudgesWithTheNewRegistry() = runBlocking {
        val (env, e) = engine(routine("r1", soon))
        env.ready = false
        e.fire(soon.key, Fire("x", t0))
        e.providersReady { env.catalog = withSoon; env.ready = true }
        assertEquals(listOf(RunEnd.FIRED), e.state.runs().map { it.end })
        assertFalse(env.lines.any { "broken" in it })
    }

    /** A fire kept alone (its trigger not declared yet) sets the retry; at the retry's wake once ready it fires. */
    @Test fun anEarlyFireAloneSetsTheRetryAndAWakeFiresIt() = runBlocking {
        val (env, e) = engine(routine("r1", soon))
        env.ready = false
        e.fire(soon.key, Fire("x", t0))
        assertEquals(t0 + RoutineEngine.HELD_RETRY_MS, env.alarm)
        env.catalog = withSoon; env.ready = true; env.now = t0 + RoutineEngine.HELD_RETRY_MS
        e.wake()
        assertEquals(listOf(RunEnd.FIRED), e.state.runs().map { it.end })
        assertNull(env.alarm)
    }

    private val work = Ref(RefKinds.CALENDAR, "c1", "Work")

    /** The calendars before the runtime opened them: none known, and not ready. */
    private val notOpen = object : RefResolver {
        override fun find(kind: String, id: String): Ref? = null
        override fun byLabel(kind: String, label: String) = emptyList<Ref>()
        override fun ready(kind: String) = kind != RefKinds.CALENDAR
    }

    /** At app start the calendars open after the first plan: the routine waits, then works on the next publish. */
    @Test fun calendarsNotOpenYetWaitThenWorkOnThePublish() = runBlocking {
        val (env, e) = engine(routine("r1", agenda, mapOf("calendars" to Arg.Refs(listOf(work)))))
        val feed = listOf(Moment("ev1", t0 + 5 * min, attrs = mapOf("calendars" to listOf("c1"))))
        env.refs = notOpen
        e.publish(agenda.key, feed)
        e.replan()
        assertEquals("no broken run while the calendars open", emptyList<Run>(), e.state.runs())
        assertEquals("its occurrence stays planned", 1, e.state.occurrences(states = setOf(OccState.PENDING)).size)
        env.refs = RefResolver.of(work)
        env.now = t0 + 10 * min
        e.publish(agenda.key, feed)
        assertEquals(listOf(RunEnd.FIRED), e.state.runs().map { it.end })
        assertEquals(1, env.sent.size)
        assertFalse(env.lines.any { "works again" in it })
    }

    @Test fun aBrokenRoutineThatWorksAgainIsLoggedOnce() = runBlocking {
        val (env, e) = engine(routine("r1", agenda, mapOf("calendars" to Arg.Refs(listOf(work)))))
        env.refs = RefResolver.of()
        e.replan()
        assertEquals("trigger ref_gone:calendar", e.state.runs().single().why)
        env.refs = RefResolver.of(work)
        e.replan()
        e.replan()
        assertEquals(listOf("Routine r1: works again"), env.lines.filter { "works again" in it })
        val r = env.routines.single()
        env.routines = listOf(r.copy(steps = listOf(StepCall("s1", Call("js:gone/x")))))
        e.replan()
        env.routines = listOf(r)
        e.replan()
        assertEquals("a second broken run, a second line", 2, env.lines.count { "works again" in it })
    }

    /** Editing a routine that is on: each save in between (no value picked, no step yet) adds nothing to its history. */
    @Test fun anEditInBetweenRecordsNoBrokenRun() = runBlocking {
        val r = routine("r1", prayer)
        val (env, e) = engine(r)
        env.routines = listOf(r.copy(steps = emptyList()))
        e.publish(prayer.key, listOf(Moment("p", t0 + 60 * min)), edit = true)
        e.replan(edit = true)
        env.routines = listOf(r.copy(steps = listOf(StepCall("s1", Call(message.key)), StepCall("s2", Call("js:gone/x")))))
        e.replan(edit = true)
        assertEquals("only the real problem (a provider gone) is recorded", listOf("step:s2 provider_missing"), e.state.runs().map { it.why })
        env.routines = listOf(r)
        e.replan(edit = true)
        assertEquals(1, env.recorded.size)
        assertFalse(env.lines.any { "no_steps" in it })
    }

    /** Left unfinished after the edit: the next plan that is not a save (a publish, the safety net) records it. */
    @Test fun anUnfinishedRoutineIsRecordedByTheNextPlanThatIsNotAnEdit() = runBlocking {
        val (env, e) = engine(routine("r1", prayer, steps = emptyList()))
        e.replan(edit = true)
        assertEquals(emptyList<Run>(), e.state.runs())
        e.publish(prayer.key, listOf(Moment("p", t0 + 60 * min)))
        assertEquals(listOf("trigger no_steps"), e.state.runs().map { it.why })
        assertEquals(1, env.recorded.size)
    }

    /** A MOMENT routine whose value turns bad (a plugin update) is recorded by the publish, not hidden. */
    @Test fun aMomentRoutineGoingBadOnAPublishIsRecorded() = runBlocking {
        val r = routine("r1", rain)
        val (env, e) = engine(r)
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        assertEquals(emptyList<Run>(), e.state.runs())
        env.routines = listOf(r.copy(trigger = Call(rain.key, mapOf("before" to Arg.Ids(listOf("soon"))))))
        e.publish(rain.key, listOf(spell("a", t0 + 60 * min)))
        assertEquals(listOf("trigger param_bad"), e.state.runs().map { it.why })
        // A bad value is recorded on a save too: it is not an unfinished one.
        e.replan(edit = true)
        assertEquals(1, env.recorded.size)
    }

    /** Still incomplete when it is due: broken then, recorded once. */
    @Test fun anIncompleteRoutineIsBrokenWhenItIsDue() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, steps = emptyList()))
        e.replan(edit = true)
        assertEquals(emptyList<Run>(), e.state.runs())
        e.fire(arrived.key, Fire("home", t0))
        assertEquals(listOf("trigger no_steps"), e.state.runs().map { it.why })
        assertEquals(1, env.recorded.size)
    }

    @Test fun aFailedStepAndStopOnFail() = runBlocking {
        val (env, e) = engine(routine("r1", arrived, steps = listOf(StepCall("s1", Call(fail.key), stopOnFail = true), StepCall("s2", Call(message.key)))))
        e.fire(arrived.key, Fire("home", t0))
        val run = e.state.runs().single()
        assertEquals(RunEnd.FAILED_STEP, run.end)
        assertEquals(Part.Step("s1"), run.part)
        assertEquals(listOf(false, null), run.steps.map { it.ok })
        assertEquals(0, env.sent.size)
    }

    @Test fun rateGuard() = runBlocking {
        val (env, e) = engine(routine("r1", arrived))
        repeat(8) { e.fire(arrived.key, Fire("home", t0 + it)) }
        assertEquals(RoutineEngine.PER_MINUTE, env.sent.size)
        assertEquals(2, e.state.runs().count { it.end == RunEnd.RATE })
    }

    @Test fun logLinesCarryTheIdsAndNoMomentData() = runBlocking {
        val (env, e) = engine(routine("r1", rain, conditions = listOf(ConditionCall(Call(asleep.key), not = true))))
        env.facts[asleep.key] = true
        e.publish(rain.key, listOf(Moment("spell:secret", t0 + 15 * min, values = mapOf("title" to "Private title"))))
        env.facts[asleep.key] = false; e.wake()
        assertTrue(env.lines.any { it.startsWith("Routine r1 n") && it.contains(": held (condition 1: not: Asleep), occurrence ") })
        assertFalse(env.lines.any { "Private" in it || "secret" in it })
        assertTrue(e.state.runs().all { it.routine == "r1" })
    }

    /** The routine's name and the condition's kind; a place's name (an arg) never goes into the uploaded log. */
    @Test fun logLinesNameTheRoutineAndTheConditionKindWithoutItsPlace() = runBlocking {
        val (env, e) = engine(routine("r1", rain, conditions = listOf(ConditionCall(Call(atPlace.key, mapOf("place" to Arg.Ids(listOf("Sample place"))))))))
        env.names["r1"] = "Rain soon"
        env.facts[atPlace.key] = false
        e.publish(rain.key, listOf(Moment("spell:1", t0 + 15 * min)))
        val held = env.lines.single { ": held" in it }
        assertTrue(held, Regex("""^Routine r1 n\S+ \("Rain soon"\): held \(condition 1: At a place\), occurrence \S+$""").matches(held))
        assertFalse(env.lines.any { "Sample place" in it })
        env.facts[atPlace.key] = true; e.wake()
        assertTrue(env.lines.joinToString("\n"), env.lines.any { Regex("""^Routine r1 n\S+ \("Rain soon"\) step s1 \S.*: done, sent$""").matches(it) })
    }

    @Test fun aRoutineWithoutANameKeepsItsIdAlone() {
        assertEquals("", RoutineEngine.named(null))
        assertEquals("", RoutineEngine.named("  "))
        assertEquals(" (\"Rain soon\")", RoutineEngine.named(" Rain soon "))
    }

    /** A message that waits for its watch (its connection setup is held) does not hold the engine: another event fires at once. */
    @Test fun aMessageThatWaitsForItsWatchDoesNotHoldTheNextEvent() = runBlocking {
        val (env, _) = engine(routine("r1", clock), routine("r2", arrived))
        val state = MemoryRoutineState()
        val setupOver = kotlinx.coroutines.CompletableDeferred<Unit>()
        val handoff = io.github.excusemi.pulsesquared.routine.live.MessageHandoff(this, limitMs = 200, paused = { false }, log = {})
        val e = RoutineEngine(object : RoutineEnv by env {
            override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome {
                if (ctx.routine.id != "r1") return env.step(step, def, ctx)
                val m = WatchMessageRecord(0, "k", "r1", ctx.run, step.id, "w1", env.now, WatchMessageRecord.QUEUED, "T", "", env.now + min)
                // Not known to wait: handed over after the limit.
                val out = handoff.send(m, state, waits = false, record = true, linkUp = { true }, keptId = { 5 }) { setupOver.await(); org.avmedia.gshockapi.casio.NotificationSender.Outcome.SENT }
                return StepOutcome.done(if (out == null) "queued_for_link" else "sent")
            }
        }, state)
        kotlinx.coroutines.withTimeout(5_000) {
            e.publish(clock.key, listOf(Moment("time:08:00:d1", t0)))
            e.fire(arrived.key, Fire("home", t0))
        }
        assertEquals("the second routine ran while the message waits", listOf("r2"), env.sent.map { it.first })
        assertEquals("queued_for_link", state.runs("r1").single().steps.single().code)
        assertEquals(WatchMessageRecord.QUEUED, state.messages().single().outcome)
        setupOver.complete(Unit)
        kotlinx.coroutines.withTimeout(5_000) { while (state.messages().single().outcome != WatchMessageRecord.SENT) kotlinx.coroutines.delay(5) }
        assertEquals(5, state.messages().single().id)
    }

    /** A waiting routine is looked at again at its condition's next edge on its own watch; none waiting, no look. */
    @Test fun aWaitingRoutineIsPlannedAtTheEdgeOfItsWatch() = runBlocking {
        val env = Env().apply { routines = listOf(routine("r1", arrived, conditions = listOf(ConditionCall(Call(asleep.key))), otherwise = Otherwise.Wait(30)).copy(watch = "w1")) }
        val e = RoutineEngine(object : RoutineEnv by env {
            override fun nextEdge(call: Call, watch: String, now: Long): Long? = if (watch == "w1") t0 + 5 * min else t0 + 1
        }, MemoryRoutineState())
        e.replan()
        assertEquals(null, env.alarm)
        env.facts[asleep.key] = false
        e.fire(arrived.key, Fire("home", t0))
        assertEquals(t0 + 5 * min, env.alarm)
        env.now = t0 + 5 * min; env.facts[asleep.key] = true
        e.wake()
        assertEquals(1, env.sent.size)
        assertEquals(null, env.alarm)
    }
}
