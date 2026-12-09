package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStrings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Save and connect" shows its progress and result: a failed connect its reason, a good one what Home Assistant got. */
class ConnectResultTest {
    private val host = FakeHost().also {
        val w = it.add("gshock-aabbccddeeff", "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG)
        it.values[w]!!["watch.battery"] = 80
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!ok() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("timed out: $what", ok())
    }

    @Test fun aFailedConnectShowsItsReasonInTheResultAndTheStatusLine() = runTest {
        Watches.config().save(host.plugin)
        val link = FakeLink(connected = false)
        val plugin = HomeAssistantPlugin({ link }, {})
        plugin.activate(host)
        assertEquals(ConnectResult.Connecting("broker.lan"), plugin.connect.value)
        assertEquals("Connecting to broker.lan...", plugin.connect.value.text(HaTexts.of(null)))
        link.listener!!.onConnectionLost("Not authorized to connect (5)")
        assertEquals(ConnectResult.Failed("Login refused"), plugin.connect.value)
        assertEquals(PluginStatus.Error("Not connected: Login refused"), host.statuses.last())
        link.listener!!.onConnectionLost("Unable to connect to server / UnknownHostException: broker.lan")
        assertEquals("Broker not reachable", plugin.connect.value.text(HaTexts.of(null)))
        plugin.deactivate()
    }

    @Test fun aGoodConnectShowsHowManyEntitiesHomeAssistantGot() = runTest {
        Watches.config().save(host.plugin)
        val link = FakeLink()
        val plugin = HomeAssistantPlugin({ link }, {})
        plugin.activate(host)
        link.listener!!.onConnected()
        waitFor("connected") { plugin.connect.value is ConnectResult.Connected }
        val n = (plugin.connect.value as ConnectResult.Connected).entities!!
        assertEquals(link.configs().count { it.value.isNotEmpty() }, n)
        assertTrue("entities announced: $n", n > 10)
        assertEquals("Connected, $n sensors and controls in Home Assistant", plugin.connect.value.text(HaTexts.of(null)))
        // The app's plugin list says it plainly; the count stays on the plugin's own page.
        assertEquals(PluginStatus.Ok("Connected"), host.statuses.last())
        plugin.deactivate()
    }

    private fun reason(text: String, broker: String = "Broker") = ConnectResult.reason(text, broker, HaTexts.of(null))

    @Test fun theReasonsInThePersonsWords() {
        assertEquals("Login refused", reason("Bad user name or password (4)"))
        assertEquals("TLS error", reason("SSLHandshakeException: Trust anchor for certification path not found"))
        assertEquals("Broker not reachable", reason("MqttException: Unable to connect to server / ConnectException: failed"))
        assertEquals("Home Assistant not reachable", reason("SocketTimeoutException: timeout", "Home Assistant"))
        assertEquals("something else", reason("something else"))
        assertEquals("Aanmelden geweigerd", ConnectResult.reason("401", "Broker") { k, a -> PluginStrings(HaTexts.TABLE, listOf("nl")).t(k, a) })
    }
}
