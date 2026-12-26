package io.github.excusemi.pulsesquared.routine.engine

import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Health
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** With no routine on the engine reads nothing and plans nothing; what the last one left is still closed. */
class RoutineEngineIdleTest {
    private val t0 = 1_800_000_000_000L
    private val note = TriggerDef("app:phone/notification", "Notification", "", Group.PHONE_NOTIFICATIONS, Shape.MIRROR)
    private val arrived = TriggerDef("app:places/arrived", "Arrived", "", Group.PLACES, Shape.EVENT)
    private val prayer = TriggerDef("js:prayer_times/prayer", "Prayer", "", Group.OTHER, Shape.MOMENT, lateMinutes = 15)
    private val message = StepDef("app:watch/message", "Message", watch = true)

    /** Every call on the state is counted. */
    private var asked = 0
    private val memory = MemoryRoutineState()
    private val state = countingState(memory) { asked++ }

    private inner class Env : RoutineEnv {
        var routines = listOf<Routine>()
        var sent = 0
        var alarm: Long? = null
        override fun now() = t0
        override fun routines() = routines
        override val catalog = RoutineCatalog.of(listOf(note, arrived, prayer), listOf<ConditionDef>(), listOf(message))
        override fun health(r: Routine): Health = Health.Ok
        override fun holds(call: Call, watch: String): Boolean? = null
        override suspend fun step(step: StepCall, def: StepDef, ctx: StepContext): StepOutcome { sent++; return StepOutcome.done("sent") }
        override fun schedule(at: Long?) { alarm = at }
        override fun log(line: String) {}
    }

    private val env = Env()
    private val engine = RoutineEngine(env, state)
    private fun routine(t: TriggerDef, on: Boolean = true) = Routine("r_" + t.key.substringAfter('/'), on = on, trigger = Call(t.key), steps = listOf(StepCall("s1", Call(message.key))))
    private suspend fun calls(block: suspend () -> Unit): Int { asked = 0; block(); return asked }

    @Test fun withNoneOnNothingIsAskedAfterTheFirstPass() = runBlocking {
        env.routines = listOf(routine(note, on = false))
        engine.replan()
        assertEquals(0, calls {
            engine.wake(); engine.replan(); engine.fire(note.key, Fire("n1", t0)); engine.end(note.key, "n1"); engine.providersReady {}
            assertFalse(engine.mayBeOpen("n1")); assertFalse(engine.mayWaitForLink())
        })
        assertEquals(0, env.sent)
    }

    @Test fun oneThatRunsAtOnceCostsNothingBetweenItsFires() = runBlocking {
        env.routines = listOf(routine(note))
        engine.replan()
        assertEquals(0, calls { engine.wake(); engine.fire(arrived.key, Fire("home", t0)) })
        engine.fire(note.key, Fire("n1", t0))
        assertEquals(1, env.sent)
        assertEquals(0, calls { engine.wake() })
    }

    @Test fun turnedOffWithItsNotificationOnTheWatchStillEndsIt() = runBlocking {
        env.routines = listOf(routine(note))
        engine.fire(note.key, Fire("n1", t0))
        env.routines = listOf(routine(note, on = false))
        engine.replan()
        assertTrue(engine.mayBeOpen("n1"))
        engine.end(note.key, "n1")
        assertEquals(t0, memory.occurrences().single().end)
        assertEquals(0, calls { engine.end(note.key, "n2") })
        // On again: the same notification posted anew is a new one, not an update of the ended one.
        env.routines = listOf(routine(note))
        engine.fire(note.key, Fire("n1", t0 + 1))
        assertEquals(2, env.sent)
    }

    @Test fun turnedOffNothingPlannedIsLeft() = runBlocking {
        env.routines = listOf(routine(prayer))
        engine.publish(prayer.key, listOf(Moment("dawn", t0 + 60_000)))
        assertEquals(t0 + 60_000, env.alarm)
        env.routines = listOf(routine(prayer, on = false))
        engine.replan()
        assertNull(env.alarm)
        assertEquals(OccState.CANCELLED, memory.occurrences().single().state)
        // A plugin's feed that comes meanwhile is kept, and planned once one is on again.
        engine.publish(prayer.key, listOf(Moment("dawn", t0 + 120_000)))
        assertNull(env.alarm)
        env.routines = listOf(routine(prayer))
        engine.replan()
        assertEquals(t0 + 120_000, env.alarm)
    }

    @Test fun aRestartWithNoneOnClosesWhatWasOpen() = runBlocking {
        memory.put(Occurrence("r_prayer", Routine.ALL, prayer.key, "dawn", t0 + 60_000, 0, t0 + 60_000, t0 + 120_000, changedAt = t0))
        engine.wake()
        assertEquals(OccState.CANCELLED, memory.occurrences().single().state)
        assertEquals(0, calls { engine.wake() })
    }

    @Test fun aMessageLeftForAWatchStillWaitsForItsLink() = runBlocking {
        memory.addMessage(WatchMessageRecord(0, "k", "r1", "n1", "s1", "w1", t0, WatchMessageRecord.QUEUED, "T", "x", t0 + 60_000))
        memory.addMessage(WatchMessageRecord(0, "mail", "r1", "n2", "s1", "w1", t0, WatchMessageRecord.MIRROR_LATER, "T", "x", t0 + 60_000))
        assertTrue(engine.mayWaitForLink())
        assertTrue(engine.mayBeOpen("mail"))
    }

    @Test fun aFeedNoRoutineUsesIsForgotten() = runBlocking {
        env.routines = listOf(routine(prayer))
        engine.publish(prayer.key, listOf(Moment("dawn", t0 + 60_000)))
        env.routines = emptyList()
        engine.replan()
        engine.forgetFeed(prayer.key)
        env.routines = listOf(routine(prayer))
        engine.replan()
        assertNull("never planned from the old feed", env.alarm)
    }
}

/** [of], with [on] called at each call. */
internal fun countingState(of: RoutineState, on: () -> Unit): RoutineState =
    java.lang.reflect.Proxy.newProxyInstance(RoutineState::class.java.classLoader, arrayOf(RoutineState::class.java)) { _, m, args ->
        on()
        try { m.invoke(of, *(args ?: emptyArray())) } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
    } as RoutineState
