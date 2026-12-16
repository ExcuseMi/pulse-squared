package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinConditions
import io.github.excusemi.pulsesquared.routine.engine.MemoryRoutineState
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Otherwise
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.ValueType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A JS plugin's manifest as the app's routine declarations, `routines.uses`, typed facts kept, and `within`. */
class PluginRoutineDeclsTest {
    private val manifest = """
        id: weather
        name: Weather
        version: 1.0.0
        spi: 0.5.0
        provides:
          facts:
            - {id: rain_at, type: time, validMinutes: 60}
          conditions:
            - {id: rain_within, fact: rain_at, op: within, name: Rain within, sentence: "rain within {n}",
               params: [{id: n, type: duration, picks: [15, 30], default: 15, label: Within}]}
          moments:
            - id: precipitation
              group: weather
              name: Rain coming
              sentence: "If {kinds} starts within {before}"
              lead: before
              tolerance: 90
              params:
                - {id: kinds, type: enum, multi: true, options: [any, rain], labels: k_, default: [any], label: What}
                - {id: before, type: duration, picks: [15, 30], default: 15, label: Before}
                - {id: who, type: enum, dynamic: true, default: [mine], label: Who}
              values: [{id: start, type: time, label: Start}]
          triggers:
            - {id: rain_today, shape: event, otherwise: wait, name: Rain today, sentence: "at {at}", params: [{id: at, type: time, default: "08:00", match: plugin, label: At}]}
          actions:
            - {id: scene, name: Scene, params: [{id: n, type: number, min: 1, max: 9, label: N}]}
          suggestions:
            - id: rain_soon
              group: weather
              title: Rain soon
              routine:
                trigger: {key: precipitation, args: {kinds: [any], before: 15}}
                conditions: [{key: "app:places/at", args: {places: [{kind: place, id: home, label: Home}]}, not: true}]
                steps: [{key: "app:watch/message", args: {title: Rain, text: "{start}"}}]
    """.trimIndent() + "\n"

    private val decls = PluginRoutineDecls.of("js:weather", (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest.routines)

    @After fun clear() = FactValues.clear()

    @Test fun triggersConditionsStepsAndSuggestionsGetTheirKeys() {
        val p = decls.triggers.first { it.key == "js:weather/precipitation" }
        assertEquals(Shape.MOMENT, p.shape)
        assertEquals(Group.WEATHER, p.group)
        assertEquals("before", p.lead)
        assertEquals(90, p.tolerance)
        assertEquals(ValueType.TIME, p.values.single().type)
        assertEquals(Arg.Ids(listOf("any")), p.param("kinds")!!.default)
        val who = p.param("who")!!
        assertTrue((who.type as ParamType.Enum).dynamic)
        assertEquals(RefKinds.option("js:weather/precipitation/who"), (who.default as Arg.Refs).v.single().kind)
        val today = decls.triggers.first { it.key == "js:weather/rain_today" }
        assertEquals(Shape.EVENT, today.shape)
        assertEquals(Otherwise.Wait(), today.defaultOtherwise)
        assertEquals(Arg.Scalar("08:00"), today.param("at")!!.default)
        val c = decls.conditions.single()
        assertEquals("js:weather/rain_within" to "js:weather/rain_at", c.key to c.fact)
        assertEquals(ConditionDef.WITHIN, c.op)
        assertEquals(listOf("js:weather/scene"), decls.steps.map { it.key })
        assertTrue(decls.steps.single().phoneSide)
        val s = decls.suggestions.single()
        assertEquals("js:weather/rain_soon", s.key)
        assertEquals("js:weather/precipitation", s.routine.trigger.key)
        assertFalse(s.routine.on)
        assertEquals("js:weather/rain_soon", s.routine.origin)
        assertEquals("app:places/at", s.routine.conditions.single().call.key)
        assertTrue(s.routine.conditions.single().not)
        assertEquals("home", (s.routine.conditions.single().call.arg("places") as Arg.Refs).v.single().id)
        assertEquals(listOf("s1"), s.routine.steps.map { it.id })
    }

    @Test fun usesGivesTheArgsOfRoutinesThatAreOn() {
        val on = Routine("r1", on = true, trigger = Call("js:weather/rain_today", mapOf("at" to Arg.Scalar("07:30"), "k" to Arg.Ids(listOf("a", "b")))))
        val off = on.copy(id = "r2", on = false)
        val other = on.copy(id = "r3", trigger = Call("js:weather/precipitation"))
        assertEquals("""[{"at":"07:30","k":["a","b"]}]""", PluginRoutineCalls.uses(listOf(on, off, other), "js:weather/rain_today"))
    }

    @Test fun withinHoldsUpToItsMinutesAheadAndForAPassedTime() {
        val def = decls.conditions.single()
        val call = Call(def.key, mapOf("n" to Arg.Scalar("15")))
        val now = 1_000_000_000L
        fun holds(t: Long?) = BuiltinConditions.fact(def.fact!!, def, call, io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot(java.time.LocalDateTime.of(2026, 1, 1, 12, 0)),
            BuiltinConditions.Extra(values = if (t == null) emptyMap() else mapOf(def.fact!! to t), now = now))
        assertEquals(true, holds(now + 10 * 60_000))
        assertEquals(true, holds(now - 60_000))
        assertEquals(false, holds(now + 20 * 60_000))
        assertNull(holds(null))
        assertEquals(now + 5 * 60_000, BuiltinConditions.withinEdge(def, call, now + 20 * 60_000, now))
        assertNull(BuiltinConditions.withinEdge(def, call, now + 10 * 60_000, now))
    }

    @Test fun typedFactsOutlastARestart() {
        val state = MemoryRoutineState()
        FactValues.attach(state)
        assertTrue(FactValues.set("js:weather/rain_at", 123L, null))
        assertFalse(FactValues.set("js:weather/rain_at", 123L, null))
        FactValues.set("js:weather/temp", 4.5, Long.MAX_VALUE)
        FactValues.set("js:air/level", "poor", null)
        FactValues.clear()
        FactValues.attach(state)
        assertEquals(123L, FactValues.get("js:weather/rain_at"))
        assertEquals(4.5, FactValues.get("js:weather/temp"))
        assertEquals("poor", FactValues.get("js:air/level"))
        FactValues.set("js:air/level", null, null)
        FactValues.clear()
        FactValues.attach(state)
        assertNull(FactValues.get("js:air/level"))
    }
}
