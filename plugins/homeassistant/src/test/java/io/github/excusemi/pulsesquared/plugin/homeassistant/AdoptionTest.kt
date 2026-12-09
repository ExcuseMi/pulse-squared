package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A reinstall wipes the app's storage, the broker keeps the retained discovery configs. A watch without kept ids takes
 * over its device in Home Assistant from them (else Home Assistant got a second device and 84 entities as *_2):
 * one device of its model is taken, several are the person's choice, none gives new ids. Other retained topics stay.
 */
class AdoptionTest {
    /** The node a watch had before the reinstall, published with the old prefix. */
    private val oldNode = "gshock-c59306726024"
    private val otherNode = "gshock-0a0b0c0d0e0f"
    private val newKey = "gshock-aabbccddeeff"
    private val foreignTopic = "homeassistant/sensor/0x00158d0001a2b3c4/temperature/config"
    private val foreign = """{"name":"Temperature","unique_id":"0x00158d0001a2b3c4_temperature","device":{"identifiers":["zigbee2mqtt_0x00158d0001a2b3c4"],"manufacturer":"Aqara","model":"WSDCGQ11LM"},"origin":{"name":"Zigbee2MQTT"}}"""

    private fun gbx(host: FakeHost, key: String) = host.add(key, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also {
        host.values[it]!!["watch.battery"] = 80
    }

    /** The retained configs an earlier install left for a watch at [node]: published as that install did. */
    private fun publishedBefore(node: String, legacyOrigin: Boolean = false, name: String = "CASIO GBX-H5600", ocw: Boolean = false): Map<String, String> {
        val host = FakeHost()
        if (ocw) host.add(node, "CASIO OCW-S7000", Watches.OCW_CAPS, Watches.OCW_CATALOG) else gbx(host, node)
        host.paired[0] = host.paired[0].copy(name = name)
        host.plugin.put(Bridge.TOPICS_KEY + node, "x")
        val l = FakeLink()
        Bridge(host, host::state, l, Watches.config(), "0.1.3") {}.onConnected()
        val configs = l.retained.filterKeys { it.endsWith("/config") }
        return if (!legacyOrigin) configs else configs.mapValues { it.value.replace(Discovery.ORIGIN_NAME, "Smart Sync Home Assistant plugin") }
    }

    private class Run(val host: FakeHost, val link: FakeLink, val bridge: Bridge, val delayed: MutableList<() -> Unit>, val choices: MutableList<Map<WatchId, List<Adoption.Candidate>>>)

    /** The app after a reinstall: nothing stored, a broker holding [retained]. */
    private fun reinstall(retained: Map<String, String>): Run {
        val host = FakeHost()
        val link = FakeLink()
        link.retained.putAll(retained)
        link.retained[foreignTopic] = foreign
        val delayed = mutableListOf<() -> Unit>()
        val choices = mutableListOf<Map<WatchId, List<Adoption.Candidate>>>()
        val b = Bridge(
            host, host::state, link, Watches.config(), "0.1.6", later = { _, block -> delayed += block },
            adoptScanMs = Bridge.ADOPT_SCAN_MS, onChoices = { choices += it },
        ) {}
        link.deliverRetained = { t, p -> runBlocking { b.handle(t, p) } }
        return Run(host, link, b, delayed, choices)
    }

    private fun Run.runLater() { val d = delayed.toList(); delayed.clear(); d.forEach { it() } }

    private fun uniqueIds(configs: Collection<String>): Set<String> =
        configs.mapNotNull { Regex("\"unique_id\":\"([^\"]+)\"").find(it)?.groupValues?.get(1) }.toSet()

    private fun configsOf(l: FakeLink) = l.published.filter { it.topic.endsWith("/config") && it.topic != foreignTopic && it.payload.isNotEmpty() }

    @Test fun aReinstalledWatchTakesOverItsDeviceFromTheRetainedConfigs() {
        val before = publishedBefore(oldNode, legacyOrigin = true)
        val r = reinstall(before)
        val w = gbx(r.host, newKey)
        r.bridge.onConnected()
        // The link is up at once (availability, commands); the watch waits for the scan.
        assertTrue(r.link.subscriptions.contains(r.bridge.topics.commandFilter))
        assertEquals(Bridge.ONLINE, r.link.last(r.bridge.topics.bridgeAvailability)?.payload)
        assertTrue(Adoption.filter("homeassistant") in r.link.subscriptions)
        assertTrue("published before the scan ended", configsOf(r.link).isEmpty())
        r.runLater()
        val now = configsOf(r.link)
        assertTrue(now.size > 30)
        assertEquals(uniqueIds(before.values), uniqueIds(now.map { it.payload }))
        assertTrue(now.all { it.topic.split('/')[2] == oldNode })
        assertTrue(r.link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$oldNode/state/battery") != null)
        assertEquals(ExternalIds.ID_PREFIX, r.host.storage(w).get(HaIds.KEY_PREFIX))
        assertEquals(oldNode, r.host.storage(w).get(HaIds.KEY_NODE))
        assertTrue(Adoption.filter("homeassistant") in r.link.unsubscriptions)
        assertEquals(foreign, r.link.retained[foreignTopic])
        assertFalse(r.link.published.any { it.topic == foreignTopic })
        assertTrue(r.choices.last().isEmpty())
        // Kept from now on: the next start does not look again.
        val next = FakeLink()
        Bridge(r.host, r.host::state, next, Watches.config(), "0.1.6", adoptScanMs = Bridge.ADOPT_SCAN_MS) {}.onConnected()
        assertFalse(Adoption.filter("homeassistant") in next.subscriptions)
        assertEquals(uniqueIds(before.values), uniqueIds(configsOf(next).map { it.payload }))
    }

    @Test fun twoDevicesOfTheModelAreThePersonsChoice() {
        val r = reinstall(publishedBefore(oldNode) + publishedBefore(otherNode))
        val w = gbx(r.host, newKey)
        r.bridge.onConnected()
        r.runLater()
        assertTrue("published before the choice", configsOf(r.link).isEmpty())
        val open = r.bridge.choices()[w]!!
        assertEquals(setOf(oldNode, otherNode), open.map { it.ids.node }.toSet())
        assertTrue(open.all { it.name == "CASIO GBX-H5600" && it.entities > 30 })
        assertEquals(open, r.choices.last()[w])
        assertNull(r.host.storage(w).get(HaIds.KEY_NODE))
        // A wake, a value change, history or statistics while the choice is open send nothing either.
        r.host.hours[w] = listOf(HourRecord(LocalDate.now().atTime(0, 0), steps = 10))
        r.bridge.heartbeat()
        r.bridge.sync(w)
        runBlocking { r.bridge.syncHistory(r.host.paired[0]) }
        assertTrue(r.link.published.none { it.payload.isNotEmpty() && (it.topic.contains("/$newKey/") || it.topic.contains("/$otherNode/")) })
        val ch = FakeChannel()
        assertEquals(0, runBlocking { StatsSync(r.host, { ch }, {}, ids = r.bridge.ids).sync(r.host.paired[0]) })
        assertTrue(ch.calls.isEmpty())
        val pick = open.first { it.ids.node == otherNode }
        assertTrue(r.bridge.choose(w, pick))
        assertTrue(configsOf(r.link).all { it.topic.split('/')[2] == otherNode })
        assertEquals(otherNode, r.host.storage(w).get(HaIds.KEY_NODE))
        assertTrue(r.choices.last().isEmpty())
        // The other device was not this watch's: none of its topics emptied.
        assertFalse(r.link.published.any { it.topic.contains("/$oldNode/") })
    }

    @Test fun aNewDeviceWhenThePersonSaysNo() {
        val r = reinstall(publishedBefore(oldNode) + publishedBefore(otherNode))
        val w = gbx(r.host, newKey)
        r.bridge.onConnected()
        r.runLater()
        assertTrue(r.bridge.choose(w, null))
        val ids = uniqueIds(configsOf(r.link).map { it.payload })
        assertTrue(ids.size > 30 && ids.all { it.startsWith("${ExternalIds.ID_PREFIX}_${newKey}_") })
        assertFalse(r.bridge.choose(w, null))
    }

    @Test fun withoutADeviceOfItsModelTheWatchGetsNewIds() {
        // Only an ocean watch of this plugin and another integration's device: neither is this watch.
        val r = reinstall(publishedBefore(otherNode, ocw = true, name = "CASIO OCW-S7000"))
        val w = gbx(r.host, newKey)
        r.bridge.onConnected()
        r.runLater()
        val ids = uniqueIds(configsOf(r.link).map { it.payload })
        assertTrue(ids.size > 30)
        assertTrue(ids.toString(), ids.all { it.startsWith("${ExternalIds.ID_PREFIX}_${newKey}_") })
        assertEquals(newKey, r.host.storage(w).get(HaIds.KEY_NODE))
        assertTrue(r.link.published.none { it.topic == foreignTopic || it.topic.contains("/$otherNode/") })
        assertTrue(r.bridge.choices().isEmpty())
    }

    @Test fun twoReinstalledWatchesNeverTakeTheSameDevice() {
        val r = reinstall(publishedBefore(oldNode))
        val a = gbx(r.host, newKey)
        val b = gbx(r.host, "gshock-112233445566")
        r.bridge.onConnected()
        r.runLater()
        assertEquals(setOf(a, b), r.bridge.choices().keys)
        val one = r.bridge.choices()[a]!!.single()
        assertTrue(r.bridge.choose(a, one))
        assertFalse("two watches on one device", r.bridge.choose(b, one))
        assertTrue(r.bridge.choose(b, null))
        assertEquals(oldNode, r.host.storage(a).get(HaIds.KEY_NODE))
        assertEquals("gshock-112233445566", r.host.storage(b).get(HaIds.KEY_NODE))
    }

    @Test fun aDropDuringTheScanDecidesNothingAndTheNextConnectionLooksAgain() {
        val r = reinstall(publishedBefore(oldNode))
        val w = gbx(r.host, newKey)
        r.bridge.onConnected()
        r.link.connected = false
        r.runLater()
        assertNull(r.host.storage(w).get(HaIds.KEY_NODE))
        r.link.connected = true
        r.bridge.onConnected()
        r.runLater()
        assertEquals(oldNode, r.host.storage(w).get(HaIds.KEY_NODE))
    }

    @Test fun aWatchWithKeptIdsDoesNotLook() {
        val r = reinstall(publishedBefore(oldNode))
        val w = gbx(r.host, newKey)
        r.host.storage(w).putAll(mapOf(HaIds.KEY_PREFIX to ExternalIds.ID_PREFIX, HaIds.KEY_NODE to newKey))
        r.bridge.onConnected()
        assertFalse(Adoption.filter("homeassistant") in r.link.subscriptions)
        assertTrue(configsOf(r.link).size > 30)
    }

    @Test fun onlyThisPluginsConfigsCount() {
        val ours = publishedBefore(oldNode).entries.first { it.key.contains("/battery/") }
        assertEquals(HaIds.Ids(ExternalIds.ID_PREFIX, oldNode), Adoption.entry("homeassistant", ours.key, ours.value)?.ids)
        assertNull(Adoption.entry("homeassistant", foreignTopic, foreign))
        assertNull(Adoption.entry("homeassistant", ours.key, ours.value.replace(Discovery.ORIGIN_NAME, "Someone else")))
        assertNull(Adoption.entry("homeassistant", ours.key, ours.value.replace("\"CASIO\"", "\"Acme\"")))
        assertNull(Adoption.entry("homeassistant", ours.key.replace(oldNode, otherNode), ours.value))
    }

    @Test fun throughHomeAssistantTheScanEndsItsSubscription() {
        val ch = FakeChannel()
        val l = HaLink { ch }
        assertTrue(l.subscribe(Adoption.filter("homeassistant")))
        assertTrue(l.unsubscribe(Adoption.filter("homeassistant")))
        assertEquals(listOf(ch.subs.size), ch.unsubscribed)
        assertFalse(l.unsubscribe(Adoption.filter("homeassistant")))
    }

    /** The plugin as the app runs it: the reinstalled watch shows up under its old device, the count names it. */
    @Test fun thePluginAdoptsAfterAReinstall() = runTest {
        val before = publishedBefore(oldNode)
        val host = FakeHost()
        gbx(host, newKey)
        Watches.config().save(host.plugin)
        val link = FakeLink()
        link.retained.putAll(before)
        link.deliverRetained = { t, p -> link.listener!!.onMessage(t, p) }
        val plugin = HomeAssistantPlugin({ link }, {})
        plugin.activate(host)
        link.listener!!.onConnected()
        val until = System.currentTimeMillis() + 15_000
        while (plugin.connect.value !is ConnectResult.Connected && System.currentTimeMillis() < until) Thread.sleep(20)
        val n = (plugin.connect.value as ConnectResult.Connected).entities!!
        assertTrue("entities announced: $n", n > 30)
        assertEquals(uniqueIds(before.values), uniqueIds(configsOf(link).map { it.payload }))
        plugin.onEvent(WatchEvent.Disconnected(host.paired[0].id))
        assertTrue(configsOf(link).all { it.topic.split('/')[2] == oldNode })
        plugin.deactivate()
    }
}
