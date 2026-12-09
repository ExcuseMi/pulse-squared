package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.mqtt.MqttBroker
import io.github.excusemi.pulsesquared.mqtt.MqttConnection
import io.github.excusemi.pulsesquared.mqtt.MqttHub
import io.github.excusemi.pulsesquared.mqtt.MqttSession
import io.github.excusemi.pulsesquared.mqtt.Will
import io.github.excusemi.pulsesquared.plugin.api.ActorType
import io.github.excusemi.pulsesquared.plugin.api.EventActor
import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.EventRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** mqtt: prefixes and approval, the app's shared connection (joined), onConnect, messages, the will as goodbye. */
class MqttServiceTest {
    private val w = WatchId("gshock-aabbccddeeff")
    private val press = WatchEvent.Logged(
        EventRecord("e1", EventKind.WATCH_BUTTON_PRESSED, EventActor(ActorType.WATCH, w.key, "Watch"), 1_000L, "UTC", w, null, null, 0, null, null, emptyMap(), null, null, null, null, null, null),
    )

    private class Fake : MqttConnection {
        var events: MqttConnection.Events? = null
        var will: Will? = null
        var broker: MqttBroker? = null
        var closedWith: Will? = null
        override var connected = false
        val published = CopyOnWriteArrayList<Triple<String, String, Boolean>>()
        val subs = CopyOnWriteArrayList<String>()
        override fun connect(broker: MqttBroker, will: Will?, events: MqttConnection.Events) { this.broker = broker; this.will = will; this.events = events }
        override fun publish(topic: String, payload: String, retain: Boolean): Boolean { if (!connected) return false; published += Triple(topic, payload, retain); return true }
        override fun subscribe(filter: String): Boolean { subs += filter; return true }
        override fun unsubscribe(filter: String): Boolean = true
        override fun close(goodbye: Will?) { closedWith = goodbye; connected = false }
        fun up() { connected = true; events!!.connected() }
    }

    private val made = CopyOnWriteArrayList<Fake>()
    private val hub = MqttHub { Fake().also { made += it } }

    private fun plugin(code: String, prefixes: String = "pulsesquared/js, homeassistant", approved: Set<String> = setOf("mqtt:pulsesquared/js", "mqtt:homeassistant")) = StoredPlugin(
        "bridge",
        PluginFiles(
            mapOf(
                Manifest.FILE to """
                    id: bridge
                    name: Bridge
                    version: 0.1.0
                    spi: ${PluginApi.VERSION}
                    permissions:
                      events: [WATCH_BUTTON_PRESSED]
                      mqtt: [$prefixes]
                """.trimIndent(),
                "index.js" to code,
            ),
        ),
        on = true, approved = setOf("event:WATCH_BUTTON_PRESSED") + approved,
    )

    private fun runtime(p: StoredPlugin): Pair<JsRuntimePlugin, FakeHost> {
        val host = FakeHost()
        UserPluginStore(host.storage()).save(p)
        return JsRuntimePlugin(QuickJsEngine()) { 5_000L }.also { it.mqttHub = hub } to host
    }

    private fun lines(rt: JsRuntimePlugin, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 5_000
        while (true) {
            val all = rt.views["bridge"]?.runs.orEmpty().reversed().flatMap { r -> r.lines + listOfNotNull(r.error?.let { "error: $it" }) }
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private fun logs(all: List<String>) = all.filter { it.startsWith("log: ") }.map { it.removePrefix("log: ") }

    private val idle = object : MqttSession.Listener {
        override fun onConnected() {}
        override fun onConnectionLost(reason: String) {}
        override fun onMessage(topic: String, payload: String) {}
    }

    /** Home Assistant's connection, up: the one the plugins join. */
    private fun appConnection(): Fake {
        hub.open("home_assistant_mqtt", MqttBroker("broker.lan", 1883, clientId = "ha"), Will("pulsesquared/availability", "offline"), idle)
        return made.single().also { it.up() }
    }

    @Test fun onTheAppsConnectionItSubscribesPublishesOnConnectAndSaysGoodbye() = runBlocking {
        val code = """
            mqtt.will('pulsesquared/js/status', 'offline');
            mqtt.subscribe('pulsesquared/js/+/set', (topic, payload) => log(topic + '=' + payload));
            mqtt.onConnect(() => {
              mqtt.publish('homeassistant/sensor/sw/config', { name: 'Steps' }, { retain: true });
              log('has will ' + mqtt.hasWill + ', connected ' + mqtt.connected);
            });
        """.trimIndent()
        val c = appConnection()
        val (rt, host) = runtime(plugin(code))
        rt.activate(host)
        var all = lines(rt) { logs(it).isNotEmpty() }
        assertEquals(listOf("has will false, connected true"), logs(all))
        assertEquals(1, made.size)
        assertEquals(listOf("pulsesquared/js/+/set"), c.subs)
        assertEquals(Triple("homeassistant/sensor/sw/config", """{"name":"Steps"}""", true), c.published.single())
        assertTrue(all.toString(), all.contains("mqtt publish homeassistant/sensor/sw/config (16 bytes, retained)"))
        c.events!!.message("pulsesquared/js/light/set", "ON")
        all = lines(rt) { logs(it).size >= 2 }
        assertEquals("pulsesquared/js/light/set=ON", logs(all).last())
        // Turned off: the will goes out as its goodbye; the app's connection stays.
        rt.setOn("bridge", false)
        assertEquals(Triple("pulsesquared/js/status", "offline", true), c.published.last())
        assertTrue(c.connected)
    }

    @Test fun withoutABrokerItJoinsTheAppsConnectionAndItsWillIsNotOnIt() = runBlocking {
        val ha = hub.open("home_assistant_mqtt", MqttBroker("broker.lan", 1883, clientId = "ha"), Will("pulsesquared/availability", "offline"), idle)
        made.single().up()
        val code = """
            mqtt.will('pulsesquared/js/status', 'offline');
            mqtt.onConnect(() => log('has will ' + mqtt.hasWill));
        """.trimIndent()
        val (rt, host) = runtime(plugin(code))
        rt.activate(host)
        val all = lines(rt) { logs(it).isNotEmpty() }
        assertEquals(listOf("has will false"), logs(all))
        assertEquals(1, made.size)
        assertTrue(ha.connected)
    }

    @Test fun aTopicOutsideItsPrefixesOrNotApprovedIsRefusedAndNothingIsSent() = runBlocking {
        val code = """
            mqtt.onConnect(() => {});
            on('WATCH_BUTTON_PRESSED', () => {
              for (const t of ['other/x', 'homeassistant/x', 'pulsesquared/jsx', 'pulsesquared/js/+', 'pulsesquared/js//a']) {
                try { mqtt.publish(t, '1'); log('sent'); } catch (e) { log(e.message); }
              }
              try { mqtt.subscribe('pulsesquared/js/#', () => {}); } catch (e) { log(e.message); }
            });
        """.trimIndent()
        val c = appConnection()
        val (rt, host) = runtime(plugin(code, approved = setOf("mqtt:pulsesquared/js")))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { logs(it).size >= 6 }
        assertEquals(
            listOf(
                "not in manifest.yaml: mqtt:other/x", "not approved: mqtt:homeassistant", "not in manifest.yaml: mqtt:pulsesquared/jsx",
                "mqtt: a topic without wildcards or empty levels, at most 256 characters", "mqtt: a topic without wildcards or empty levels, at most 256 characters",
                "mqtt.subscribe(): only at the top level",
            ),
            logs(all),
        )
        assertTrue(c.published.isEmpty())
    }

    @Test fun noPrefixApprovedNoSessionAndTheCallsAreRefused() = runBlocking {
        val code = """
            on('WATCH_BUTTON_PRESSED', () => { try { mqtt.publish('pulsesquared/js/a', '1'); log('sent'); } catch (e) { log(e.message); } });
        """.trimIndent()
        val (rt, host) = runtime(plugin(code, approved = emptySet()))
        rt.activate(host)
        rt.onEvent(press)
        val all = lines(rt) { logs(it).isNotEmpty() }
        assertEquals(listOf("not approved: mqtt:pulsesquared/js"), logs(all))
        assertTrue(made.isEmpty())
    }

    @Test fun aManifestPrefixWithAWildcardIsAnError() {
        val r = ManifestParser.parse("id: b\nname: B\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  mqtt: [pulsesquared/#]\n")
        assertTrue(r.toString(), r is ManifestResult.Invalid && r.toString().contains("permissions.mqtt"))
        assertFalse(JsMqtt.validFilter("a/#/b"))
        assertTrue(JsMqtt.validFilter("a/+/b/#"))
    }

    @Test fun theCheckAcceptsTimersAndSubscriptionsAtTheTopLevelAndRefusesABadOne() = runBlocking {
        suspend fun check(code: String) = PluginCheck.check(
            PluginFiles(mapOf(Manifest.FILE to "id: c\nname: C\nversion: 1\nspi: ${PluginApi.VERSION}\npermissions:\n  timers: true\n  mqtt: [pulsesquared/c]\n", "index.js" to code)),
            QuickJsEngine(),
        )
        val ok = check("every(15, () => {}); at('07:30', () => {}); mqtt.subscribe('pulsesquared/c/#', () => {}); mqtt.will('pulsesquared/c/s', 'off'); mqtt.onConnect(() => {}); storage.keys();")
        assertTrue(ok.lines().toString(), ok.ok)
        val bad = check("every(1, () => {});")
        assertFalse(bad.lines().toString(), bad.ok)
    }
}
