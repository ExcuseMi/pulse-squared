package io.github.excusemi.pulsesquared.conditions

import io.github.excusemi.pulsesquared.autoface.AutoFaceStore
import io.github.excusemi.pulsesquared.autolight.AutoLightStore
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Kept rules that do not read are never rebuilt over: set aside and logged once; a dropped rule is logged. */
class ValueRulesKeptTest {
    private class Mem : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    private val lines = mutableListOf<String>()
    private val before = ValueRulesCodec.log
    private val broken = "{\"rules\": [ broken"

    @Before fun catchLog() { ValueRulesCodec.log = { lines += it } }
    @After fun restoreLog() { ValueRulesCodec.log = before }

    @Test fun keptRulesThatDoNotReadAreSetAsideOnce() {
        val kv = Mem().apply { put("k", broken) }
        assertNull(ValueRulesCodec.read(kv, "k") { it })
        assertNull(ValueRulesCodec.read(kv, "k") { it })
        assertTrue(ValueRulesCodec.kept(kv, "k"))
        assertEquals(broken, kv.get("k"))
        assertEquals(broken, kv.get("k" + ValueRulesCodec.BACKUP))
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].contains(broken))
    }

    @Test fun theStoresTellKeptFromNone() {
        val face = Mem().apply { put(AutoFaceStore.RULES, broken) }
        AutoFaceStore(face).let { assertNull(it.rules); assertTrue(it.rulesKept) }
        assertEquals(broken, face.get(AutoFaceStore.RULES))
        val light = Mem().apply { put(AutoLightStore.RULES, broken) }
        AutoLightStore(light).let { assertNull(it.rules); assertTrue(it.rulesKept) }
        assertTrue(!AutoLightStore(Mem()).rulesKept)
        val hr = Mem().apply { put("hr_sensor_rules", broken) }
        assertEquals(HrSensor.DEFAULT_RULES, HrSensor.rulesIn(hr))
        assertTrue(HrSensor.rulesKept(hr))
        assertEquals(broken, hr.get("hr_sensor_rules"))
        assertEquals(broken, hr.get("hr_sensor_rules" + ValueRulesCodec.BACKUP))
    }

    @Test fun aRuleWithAnUnknownValueIsLogged() {
        val text = "{\"rules\":[{\"value\":\"loud\",\"rule\":\"\"},{\"value\":\"quiet\",\"rule\":\"\"}],\"otherwise\":\"keep\"}"
        val r = WatchSound.decodeRules(text)!!
        assertEquals(listOf(WatchSound.QUIET), r.rules.map { it.value })
        assertTrue(lines.toString(), lines.any { it.contains("\"loud\"") })
    }

    @Test fun aCaseKeepsItsOwnName() {
        val r = ValueRules(listOf(ValueRule("on", Rule(listOf(Condition.Asleep())), name = "Bedtime"), ValueRule("off", Rule(listOf(Condition.Driving())))), "off")
        val text = ValueRulesCodec.encode(r) { it }
        assertEquals(r, ValueRulesCodec.decode(text) { it })
        // Without a name of its own nothing is kept for it.
        assertEquals(1, Regex("\"name\"").findAll(text).count())
        assertTrue(ValueRulesEval.describe(r) { it }.startsWith("1. \"Bedtime\" on: "))
    }

    @Test fun rulesKeptBeforeNamesStillRead() {
        val old = "{\"rules\":[{\"value\":\"on\",\"rule\":\"\"}],\"otherwise\":\"off\"}"
        val r = ValueRulesCodec.decode(old) { it }!!
        assertNull(r.rules.single().name)
        assertEquals("on", r.rules.single().value)
    }
}
