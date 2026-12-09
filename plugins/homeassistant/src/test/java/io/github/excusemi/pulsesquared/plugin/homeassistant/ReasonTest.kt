package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An automation's reason (and the event it reacts to) reaches the host with each command; without one there is none. */
class ReasonTest {
    private val host = FakeHost()
    private val link = FakeLink()
    private val node = "gshock-aabbccddeeff"
    private val gbx = host.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG)
    private val bridge = Bridge(host, host::state, link, Watches.config(), "0.1.0") {}.also { it.onConnected() }

    private fun send(rest: String, payload: String) = runTest { bridge.handle("${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/set/$rest", payload) }

    private fun results() = link.published.filter { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/result" }.map { it.payload }

    @Test fun aSettingWithAReasonIsARequestWithThatReason() {
        send("setting/watch_face", """{"value": "Tide", "reason": "User went outside", "caused_by": "e42"}""")
        assertEquals(WatchCommand.ChangeSettings(mapOf("watch_face" to "Tide")), host.commands.single().second)
        assertEquals(RequestContext("User went outside", "e42"), host.contexts.single())
        assertEquals("""{"target":"setting/watch_face","value":"Tide","status":"done"}""", results().single())
    }

    @Test fun aWrappedValueOfEachTypeIsCheckedAsThePlainOne() {
        send("setting/auto_light", """{"value": false, "reason": "r"}""")
        send("setting/step_goal", """{"value": 12000}""")
        send("setting/bedtime", """{"value": "22:30"}""")
        send("setting/step_goal", """{"value": 999, "reason": "too low"}""")
        assertEquals(
            listOf(mapOf("auto_light" to false), mapOf("step_goal" to 12000), mapOf("bedtime" to "22:30")),
            host.commands.map { (it.second as WatchCommand.ChangeSettings).values },
        )
        assertTrue(results().last().contains("\"status\":\"refused\""))
    }

    @Test fun withoutAReasonThereIsNone() {
        send("setting/watch_face", "Tide")
        send("notify", """{"message": "x", "reason": "  "}""")
        send("notify", "Door\nopen")
        send("refresh", "PRESS")
        assertEquals(4, host.contexts.size)
        assertTrue("${host.contexts}", host.contexts.all { it.reason == null && it.causedBy == null })
    }

    @Test fun aNotificationIsGivenAsReceivedWithItsReason() {
        send("notify", """{"title": "Door", "message": "Front door open", "data": {"reason": "Door sensor"}}""")
        assertEquals(gbx to "Door", host.received.single().let { it.first to it.second.title })
        assertEquals(RequestContext("Door sensor"), host.contexts.single())
        assertEquals("""{"target":"notify","status":"done"}""", results().single())
    }

    @Test fun readNowCarriesItsReason() {
        send("refresh", """{"reason": "Leaving home"}""")
        assertEquals(WatchCommand.RefreshValues, host.commands.single().second)
        assertEquals("Leaving home", host.contexts.single().reason)
    }
}
