package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Triggers from Home Assistant (plugin interface 0.4.21): the topic `<base>/<watch>/trigger/<id>`, its optional JSON
 * fields, the names the person keeps on the page (declared to the app), and a message for an id not named refused.
 */
class HaTriggersTest {
    private val host = FakeHost()
    private val link = FakeLink()
    private val node = "gshock-aabbccddeeff"
    private val gbx = host.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG)
    private val lines = mutableListOf<String>()
    private val triggers = HaTriggers({ host }, { BrokerConfig.DEFAULT_BASE_TOPIC }) { lines += it }
    private val bridge = Bridge(host, host::state, link, Watches.config(), "0.1.0", onTrigger = triggers::fire) { lines += it }.also { it.onConnected() }
    private val base = BrokerConfig.DEFAULT_BASE_TOPIC

    private fun send(id: String, payload: String) = runTest { bridge.handle("$base/$node/trigger/$id", payload) }
    private fun results() = link.published.filter { it.topic == "$base/$node/result" }.map { it.payload }

    @Test fun theTopicIsParsed() {
        val t = Topics(base, "homeassistant")
        assertEquals(node to "doorbell", t.parseTrigger("$base/$node/trigger/doorbell"))
        assertNull(t.parseTrigger("$base/$node/trigger"))
        assertNull(t.parseTrigger("$base/$node/trigger/a/b"))
        assertNull(t.parseTrigger("$base/$node/set/notify"))
        assertNull(t.parseTrigger("other/$node/trigger/doorbell"))
        assertEquals("$base/+/trigger/+", t.triggerFilter)
        assertTrue(link.subscriptions.contains(t.triggerFilter))
    }

    @Test fun thePayloadGivesFields() {
        assertEquals(emptyMap<String, String>(), TriggerPayload.parse("").fields)
        assertEquals(mapOf("who" to "Ann", "floor" to "2", "open" to "true", "temp" to "21.5"), TriggerPayload.parse("""{"who":"Ann","floor":2,"open":true,"temp":21.5}""").fields)
        val odd = TriggerPayload.parse("""{"Who":"x","list":[1],"ok":"y"}""")
        assertEquals(mapOf("ok" to "y"), odd.fields)
        assertEquals(listOf("Who", "list"), odd.dropped)
        assertTrue(TriggerPayload.parse("PRESS").notJson)
    }

    @Test fun aNamedTriggerFiresForItsWatchWithItsFields() {
        triggers.setNames(host.plugin, listOf(TriggerName("doorbell", "Doorbell")))
        assertEquals(listOf("doorbell" to "Doorbell"), host.declaredTriggers.map { it.id to it.name })
        assertEquals("$base/<watch>/trigger/doorbell", host.declaredTriggers.single().description)
        send("doorbell", """{"who": "Ann"}""")
        assertEquals(Triple("doorbell", gbx, mapOf("who" to "Ann")), host.triggersFired.single())
        assertEquals("""{"target":"trigger/doorbell","status":"done"}""", results().single())
        // The values are the person's: only the field names in the log.
        assertTrue(lines.toString(), lines.any { it == "MQTT: trigger doorbell fired (fields who)" })
        assertTrue(lines.none { it.contains("Ann") })
    }

    @Test fun anIdNotNamedIsRefusedAndTheLogSaysWhere() {
        send("garage", "")
        assertEquals(emptyList<Any>(), host.triggersFired)
        assertTrue(results().single().contains("\"status\":\"refused\""))
        assertTrue(lines.toString(), lines.any { it.startsWith("MQTT: trigger garage refused") && it.contains("name it under Triggers") })
    }

    @Test fun theNamesAreKeptAndChecked() {
        val list = listOf(TriggerName("doorbell", "Doorbell"))
        TriggerNames.save(host.plugin, list)
        assertEquals(list, TriggerNames.load(host.plugin))
        assertEquals("triggers_problem_id", TriggerNames.problem(list, "Door bell", "X"))
        assertEquals("triggers_problem_taken", TriggerNames.problem(list, "doorbell", "X"))
        assertEquals("triggers_problem_name", TriggerNames.problem(list, "garage", " "))
        assertNull(TriggerNames.problem(list, "garage", "Garage"))
        triggers.start(host.plugin)
        assertEquals(listOf("doorbell"), host.declaredTriggers.map { it.id })
    }

    @Test fun aTriggerForAWatchNotPairedIsLeftAlone() = runTest {
        triggers.setNames(host.plugin, listOf(TriggerName("doorbell", "Doorbell")))
        bridge.handle("$base/gshock-000000000000/trigger/doorbell", "")
        assertEquals(emptyList<Any>(), host.triggersFired)
        assertTrue(lines.any { it == "MQTT: a trigger for a watch that is not paired" })
        assertEquals(WatchId(node), gbx)
    }
}
