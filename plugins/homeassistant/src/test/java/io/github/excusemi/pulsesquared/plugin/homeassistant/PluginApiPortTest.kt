package io.github.excusemi.pulsesquared.plugin.homeassistant

import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.plugin.api.Control
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** The plugin on plugin-api 0.1.0: the health switch, its needs, the periodic wake-up, time stamps and its details page. */
class PluginApiPortTest {
    private val host = FakeHost()
    private val node = "gshock-aabbccddeeff"
    private val gbx = host.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also {
        host.values[it]!!.putAll(mapOf("watch.battery" to 80, "health.steps_today" to 1234, "health.sleep_total_min" to 431))
        host.settingValues[it]!!["watch_face"] = "Tide"
    }

    @Test fun healthOffRemovesTheHealthEntitiesAndSendsNoHealthValue() {
        val link = FakeLink()
        Bridge(host, host::state, link, Watches.config(), "0.1.0") {}.onConnected()
        val p = "homeassistant/sensor/$node"
        assertTrue(link.configs().getValue("$p/steps_today/config").isNotEmpty())

        val off = FakeLink()
        // Same storage: the topics published with health on are known and emptied.
        Bridge(host, host::state, off, Watches.config().copy(shareHealth = false), "0.1.0") {}.onConnected()
        val c = off.configs()
        listOf("steps_today", "heart_rate", "sleep_total", "spo2", "workout_sport").forEach {
            assertEquals("$it still in Home Assistant", "", c["$p/$it/config"])
        }
        assertTrue("the battery stays", c.getValue("$p/battery/config").isNotEmpty())
        assertTrue("the controls stay", c.getValue("homeassistant/select/$node/setting_watch_face/config").isNotEmpty())
        val states = off.published.filter { it.topic.startsWith("${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/") && it.payload.isNotEmpty() }.map { it.topic }
        assertFalse(states.toString(), states.any { it.endsWith("/steps_today") || it.endsWith("/sleep_total") })
        assertEquals("80", off.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/battery")?.payload)
    }

    @Test fun theSwitchIsOnUntilTurnedOffAndIsSaved() {
        val s = MemStorage()
        assertTrue(BrokerConfig.load(s).shareHealth)
        Watches.config().copy(shareHealth = false).save(s)
        assertFalse(BrokerConfig.load(s).shareHealth)
    }

    @Test fun needsFollowTheSwitchAndTheWayOfConnecting() {
        val on = HomeAssistantPlugin.needs(Watches.config())
        assertTrue(on.settings && on.buttonPress && on.healthReads)
        assertTrue("health.steps_today" in on.values!!)
        assertNull("direct without the Home Assistant API: no wake-up", on.wakeEveryMinutes)

        val off = HomeAssistantPlugin.needs(Watches.config().copy(shareHealth = false))
        assertFalse(off.healthReads)
        assertTrue(off.values!!.none { it.startsWith("health.") || it.startsWith("workout.") })
        assertTrue("watch.battery" in off.values!!)

        val through = Watches.config().copy(mode = ConnectMode.THROUGH_HA, haUrl = "https://ha.example", haToken = "t")
        assertEquals(HomeAssistantPlugin.HEARTBEAT_WAKE_MIN, HomeAssistantPlugin.needs(through).wakeEveryMinutes)
        val directWithApi = Watches.config().copy(haUrl = "https://ha.example", haToken = "t")
        assertEquals(HomeAssistantPlugin.GAP_WAKE_MIN, HomeAssistantPlugin.needs(directWithApi).wakeEveryMinutes)
        assertNull(HomeAssistantPlugin.needs(directWithApi.copy(shareHealth = false)).wakeEveryMinutes)
    }

    @Test fun aWakeWithoutALastWillSendsTheStatesAgain() = runTest {
        Watches.config().save(host.plugin)
        // A watch with kept ids: a wake sends its states at once (one without looks for its device first, AdoptionTest).
        host.storage(gbx).putAll(mapOf(HaIds.KEY_PREFIX to ExternalIds.ID_PREFIX, HaIds.KEY_NODE to node))
        val link = FakeLink(hasWill = false)
        val plugin = HomeAssistantPlugin({ link }, {})
        plugin.activate(host)
        assertEquals(HomeAssistantPlugin.needs(Watches.config()), host.needs)
        val n = link.published.size
        plugin.onEvent(WatchEvent.Wake)
        assertTrue(link.published.drop(n).any { it.topic == "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/battery" && it.payload == "80" })
        plugin.deactivate()
    }

    @Test fun aRePairedWatchLeavesHomeAssistantUnderItsOldIdAndShowsUnderItsNewOne() = runTest {
        Watches.config().save(host.plugin)
        val link = FakeLink()
        val plugin = HomeAssistantPlugin({ link }, {})
        plugin.activate(host)
        link.listener!!.onConnected()
        // The first publish runs on the plugin's own scope after the connection.
        val until = System.currentTimeMillis() + 10_000
        while (link.published.count { it.topic.contains(node) } < 30 && System.currentTimeMillis() < until) Thread.sleep(20)
        val old = link.published.filter { it.retain && it.topic.contains(node) && it.payload.isNotEmpty() }.map { it.topic }.toSet()
        assertTrue(old.size > 30)
        // The host moved the watch's data to its new address: only the new id is paired now.
        val newNode = "gshock-c51422f1e489"
        host.remove(gbx)
        val moved = host.add(newNode, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG)
        host.values[moved]!!["watch.battery"] = 80
        plugin.onEvent(WatchEvent.WatchRePaired(gbx, moved))
        old.forEach { assertEquals("$it emptied", "", link.last(it)?.payload) }
        // The new id has no kept ids: it is published once its device was looked for (none left: new ids).
        val shown = System.currentTimeMillis() + 10_000
        while (link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$newNode/state/battery") == null && System.currentTimeMillis() < shown) Thread.sleep(20)
        assertEquals("80", link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$newNode/state/battery")?.payload)
        assertFalse(host.plugin.keys().any { it == Bridge.TOPICS_KEY + node })
        plugin.deactivate()
    }

    /** The plugin keeps the app's state from the context: each event reads it again, so a new value is published. */
    @Test fun anEventPublishesTheStateTheContextHoldsNow() = runTest {
        Watches.config().save(host.plugin)
        host.storage(gbx).putAll(mapOf(HaIds.KEY_PREFIX to ExternalIds.ID_PREFIX, HaIds.KEY_NODE to node))
        val link = FakeLink()
        val plugin = HomeAssistantPlugin({ link }, {})
        plugin.activate(host)
        link.listener!!.onConnected()
        val battery = "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/battery"
        val face = "${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/setting/watch_face"
        val until = System.currentTimeMillis() + 10_000
        while (link.last(battery) == null && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals("80", link.last(battery)?.payload)
        host.values[gbx]!!["watch.battery"] = 42
        plugin.onEvent(WatchEvent.ValuesUpdated(gbx, io.github.excusemi.pulsesquared.plugin.api.WatchValues(gbx), io.github.excusemi.pulsesquared.plugin.api.ValueCause.CONNECTION, setOf("watch.battery")))
        assertEquals("42", link.last(battery)?.payload)
        host.settingValues[gbx]!!["watch_face"] = "Activity"
        plugin.onEvent(WatchEvent.SettingChanged(gbx, "watch_face", "Activity"))
        assertEquals("Activity", link.last(face)?.payload)
        plugin.deactivate()
    }

    @Test fun settingStatesComeFromTheHostsSettings() {
        val link = FakeLink()
        Bridge(host, host::state, link, Watches.config(), "0.1.0") {}.onConnected()
        assertEquals("Tide", link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/setting/watch_face")?.payload)
    }

    @Test fun aLocalTimeGetsThePhonesOffsetAndATimeWithOffsetKeepsIt() {
        val e = Entities.VALUES.first { it.key == "health.recorded_at" }
        val zone = ZoneId.of("Europe/Brussels")
        val local = Entities.convert(e, "2026-11-24T07:12:00", zone, ValueType.LOCAL_DATE_TIME) as String
        assertEquals(OffsetDateTime.parse("2026-11-24T07:12:00+01:00"), OffsetDateTime.parse(local))
        val withOffset = Entities.convert(e, "2026-11-24T07:12:00Z", zone, ValueType.DATE_TIME) as String
        assertEquals(OffsetDateTime.parse("2026-11-24T07:12:00Z"), OffsetDateTime.parse(withOffset))
        val sync = Entities.VALUES.first { it.key == "app.last_sync" }
        assertEquals(Convert.TIMESTAMP, sync.convert)
        Entities.VALUES.filter { it.deviceClass == "timestamp" }.forEach { assertEquals(it.key, Convert.TIMESTAMP, it.convert) }
    }

    @Test fun theDetailsPageHasItsMetadataAndAccessIsEverythingButLocation() {
        val p = HomeAssistantPlugin()
        listOf(p.summary, p.description, p.setupNeeds, p.author, p.license).forEach { assertTrue(it.isNotBlank()) }
        val sentences = p.description.split(". ").size
        assertTrue("2 to 3 sentences: ${p.description}", sentences in 2..3)
        assertTrue(p.infoUrl!!.endsWith("/docs/homeassistant.md"))
        listOf(p.infoUrl, p.sourceUrl, p.issuesUrl).forEach { assertTrue(it!!.startsWith("https://github.com/ExcuseMi/pulse-squared/")) }
        assertTrue(java.io.File("../../docs/homeassistant.md").isFile)
        assertEquals(DataUse.ALL - DataUse.PHONE_LOCATION - DataUse.CALENDAR, p.access.reads)
        assertEquals(Control.ALL, p.access.controls)
    }

    @Test fun theTimeSyncIsNamedSoAndTheLastHealthReadHasItsOwnEntity() {
        val sync = Entities.VALUES.single { it.key == "app.last_sync" }
        assertEquals("entity id unchanged", "last_sync" to "Last time sync", sync.entityId to sync.name)
        val read = Entities.VALUES.single { it.key == "health.read_at" }
        assertEquals("last_health_read" to "Last health read", read.entityId to read.name)
        assertEquals("timestamp", read.deviceClass)
        host.values[gbx]!!["health.read_at"] = "2026-11-25T19:20:05+01:00"
        val link = FakeLink()
        Bridge(host, host::state, link, Watches.config(), "0.1.0") {}.onConnected()
        assertEquals("2026-11-25T19:20:05+01:00", link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$node/state/last_health_read")?.payload)
    }
}
