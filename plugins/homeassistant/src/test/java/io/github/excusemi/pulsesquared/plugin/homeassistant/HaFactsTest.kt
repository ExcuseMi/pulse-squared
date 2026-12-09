package io.github.excusemi.pulsesquared.plugin.homeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Facts mapped from Home Assistant entities: each comparison (equals, not equals, greater than), not known for
 * `unknown`, `unavailable` or a number that is not one; the list kept and checked; at run time declared to the app,
 * followed with `subscribe_entities` and each change set once, unknown when the websocket goes.
 */
class HaFactsTest {
    private val home = FactMapping("f1", "Someone home", "zone.home", FactOp.GREATER, "0")
    private val door = FactMapping("f2", "Door open", "binary_sensor.front_door", FactOp.EQUALS, "on")
    private val away = FactMapping("f3", "Not away", "person.anna", FactOp.NOT_EQUALS, "not_home")

    @Test fun theComparisons() {
        assertEquals(true, home.evaluate("2"))
        assertEquals(false, home.evaluate("0"))
        assertEquals(true, door.evaluate(" On "))
        assertEquals(false, door.evaluate("off"))
        assertEquals(true, away.evaluate("home"))
        assertEquals(false, away.evaluate("not_home"))
    }

    @Test fun whatHomeAssistantDoesNotKnowIsNotKnown() {
        assertNull(home.evaluate(null))
        assertNull(door.evaluate("unavailable"))
        assertNull(away.evaluate("unknown"))
        assertNull("greater than a word: not known", home.evaluate("many"))
        assertNull(home.copy(value = "x").evaluate("3"))
        assertEquals("a decimal comma", true, home.copy(value = "1,5").evaluate("2"))
    }

    @Test fun theListIsKeptAndChecked() {
        val list = listOf(home, door, away)
        assertEquals(list, FactMappings.parse(FactMappings.write(list)))
        assertEquals("f4", FactMappings.nextId(list))
        assertEquals("f2", FactMappings.nextId(listOf(home, away)))
        assertEquals("facts_problem_entity", FactMappings.problem(list, "X", "zone home", FactOp.EQUALS, "1"))
        assertEquals("facts_problem_number", FactMappings.problem(list, "X", "sensor.t", FactOp.GREATER, "warm"))
        assertEquals("facts_problem_name", FactMappings.problem(list, " ", "sensor.t", FactOp.EQUALS, "1"))
        assertNull(FactMappings.problem(list, "Warm", "sensor.t", FactOp.GREATER, "21.5"))
        assertEquals(emptyList<FactMapping>(), FactMappings.parse("not json"))
        assertEquals("zone.home > 0", home.describe)
    }

    @Test fun theFactsFollowTheEntities() {
        val host = FakeHost()
        val ch = FakeChannel()
        val lines = mutableListOf<String>()
        val facts = HaFacts({ host }, { ch }, { lines += it })
        FactMappings.save(host.plugin, listOf(home, door))
        facts.start(host.plugin)
        assertEquals(listOf("f1", "f2"), host.declaredConditions.map { it.id })
        assertEquals("Someone home", host.declaredConditions[0].name)

        facts.onReady()
        val (msg, onEvent) = ch.subs.last()
        assertEquals("subscribe_entities", msg["type"])
        assertEquals(listOf("zone.home", "binary_sensor.front_door"), msg["entity_ids"])
        onEvent(mapOf("a" to mapOf("zone.home" to mapOf("s" to "1"), "binary_sensor.front_door" to mapOf("s" to "off"))))
        assertEquals(listOf("f1" to true, "f2" to false), host.conditionsSet.takeLast(2))
        // A change of one entity sets only its fact; the same value again sets nothing.
        host.conditionsSet.clear()
        onEvent(mapOf("c" to mapOf("zone.home" to mapOf("+" to mapOf("s" to "0")))))
        onEvent(mapOf("c" to mapOf("zone.home" to mapOf("+" to mapOf("lc" to 5)))))
        assertEquals(listOf("f1" to false), host.conditionsSet)
        assertEquals(mapOf("f1" to false, "f2" to false), facts.values.value)
        assertTrue(lines.toString(), lines.any { it == "fact f1 (zone.home > 0): no, state 0" })

        // The websocket goes: every fact is unknown.
        host.conditionsSet.clear()
        facts.onLost()
        assertEquals(listOf("f1" to null, "f2" to null), host.conditionsSet)
    }

    @Test fun aNewMappingIsDeclaredAndFollowed() {
        val host = FakeHost()
        val ch = FakeChannel()
        val facts = HaFacts({ host }, { ch }, {})
        facts.start(host.plugin)
        assertEquals(emptyList<Any>(), host.declaredConditions)
        facts.setMappings(host.plugin, listOf(away))
        assertEquals(listOf("f3"), host.declaredConditions.map { it.id })
        assertEquals(listOf(away), FactMappings.load(host.plugin))
        assertEquals(listOf("person.anna"), ch.subs.last().first["entity_ids"])
        ch.subs.last().second(mapOf("a" to mapOf("person.anna" to mapOf("s" to "home"))))
        assertEquals("f3" to true, host.conditionsSet.last())
    }

    @Test fun withoutTheWebsocketTheFactsAreNotKnown() {
        val host = FakeHost()
        val facts = HaFacts({ host }, { null }, {})
        FactMappings.save(host.plugin, listOf(home))
        facts.start(host.plugin)
        facts.setMappings(host.plugin, listOf(home))
        assertEquals(mapOf("f1" to null), facts.values.value)
    }
}
