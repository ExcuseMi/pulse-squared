package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.WatchId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rename to Pulse Squared in Home Assistant, once per watch: a watch published under an older prefix first has every
 * retained discovery config emptied (Home Assistant removes those entities and frees their entity ids), and only after
 * the wait the configs come back under the new ids with the same default_entity_id, so the entity ids (and their
 * history) stay. An older version's default base topic moves along; one the person typed stays.
 */
class RenameTest {
    private val node = "gshock-aabbccddeeff"
    private val later = mutableListOf<Pair<Long, () -> Unit>>()

    private fun host() = FakeHost().also { h ->
        h.add(node, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also { h.values[it]!!.putAll(mapOf("watch.battery" to 80, "watch.firmware" to "1.02")) }
    }

    private fun bridge(h: FakeHost, l: FakeLink, cfg: BrokerConfig = Watches.config()) =
        Bridge(h, h::state, l, cfg, "0.1.0", later = { ms, f -> later += ms to f }) {}

    private fun runLater() { while (later.isNotEmpty()) later.removeAt(0).second() }

    private fun field(payload: String, name: String) = Regex(""""$name":"([^"]+)"""").find(payload)?.groupValues?.get(1)

    /** What the version before published: the same topics (they carry the node, not the prefix), the old ids. */
    private fun before(prefix: String): Pair<FakeHost, FakeLink> {
        val fresh = host()
        val l = FakeLink()
        bridge(fresh, l).onConnected()
        runLater()
        val h = host()
        h.plugin.put(Bridge.TOPICS_KEY + node, fresh.plugin.get(Bridge.TOPICS_KEY + node)!!)
        h.storage(WatchId(node)).putAll(mapOf(HaIds.KEY_PREFIX to prefix, HaIds.KEY_NODE to node))
        // The broker holds the old configs: the new ones with the old prefix in their ids.
        val old = FakeLink()
        l.retained.forEach { (t, p) -> old.retained[t] = p.replace("\"${ExternalIds.ID_PREFIX}_", "\"${prefix}_") }
        return h to old
    }

    @Test fun anOldPrefixIsEmptiedFirstThenPublishedUnderTheNewIdsWithTheSameEntityIds() {
        for (prefix in ExternalIds.OLD_ID_PREFIXES) {
            later.clear()
            val (h, l) = before(prefix)
            val oldConfigs = l.retained.filterKeys { it.endsWith("/config") }
            assertTrue(oldConfigs.size > 30)
            val entityIds = oldConfigs.mapValues { field(it.value, "default_entity_id") }
            assertTrue(oldConfigs.values.mapNotNull { field(it, "unique_id") }.all { it.startsWith("${prefix}_${node}_") })

            bridge(h, l).onConnected()
            // Every old config emptied, nothing published under the old or the new ids yet.
            val emptied = l.published.filter { it.topic.endsWith("/config") }
            assertEquals(oldConfigs.keys, emptied.map { it.topic }.toSet())
            assertTrue(emptied.all { it.payload.isEmpty() && it.retain })
            assertFalse(l.published.any { "/$node/state/" in it.topic })
            assertEquals(prefix, h.storage(WatchId(node)).get(HaIds.KEY_PREFIX))
            assertEquals(listOf(Bridge.RENAME_DELAY_MS), later.map { it.first })

            l.published.clear()
            runLater()
            val now = l.retained.filterKeys { it.endsWith("/config") }
            assertEquals(oldConfigs.keys, now.keys)
            assertTrue(now.values.mapNotNull { field(it, "unique_id") }.all { it.startsWith("${ExternalIds.ID_PREFIX}_${node}_") })
            assertTrue(now.values.all { it.contains("\"${ExternalIds.ID_PREFIX}_$node\"") })
            assertEquals("the entity ids stay", entityIds, now.mapValues { field(it.value, "default_entity_id") })
            assertEquals(ExternalIds.ID_PREFIX, h.storage(WatchId(node)).get(HaIds.KEY_PREFIX))
            assertTrue(l.retained["pulsesquared/$node/state/battery"] == "80")

            // Once: the next connection empties nothing.
            val next = FakeLink().also { it.retained.putAll(l.retained) }
            bridge(h, next).onConnected()
            assertTrue(next.published.none { it.topic.endsWith("/config") && it.payload.isEmpty() })
        }
    }

    @Test fun aBrokerGoneMidwayTriesAgainUnderTheOldIds() {
        val (h, l) = before("squarewave")
        l.connected = false
        bridge(h, l).onConnected()
        assertEquals("squarewave", h.storage(WatchId(node)).get(HaIds.KEY_PREFIX))
        assertTrue(later.isEmpty())
        l.connected = true
        bridge(h, l).onConnected()
        assertEquals(1, later.size)
        runLater()
        assertEquals(ExternalIds.ID_PREFIX, h.storage(WatchId(node)).get(HaIds.KEY_PREFIX))
    }

    @Test fun anOlderVersionsDefaultBaseTopicMovesAndItsRetainedTopicsAreEmptied() {
        for (old in ExternalIds.OLD_BASE_TOPICS) {
            val s = MemStorage()
            s.put(BrokerConfig.KEY_BASE_TOPIC, old)
            val cfg = BrokerConfig.load(s)
            assertEquals(ExternalIds.BASE_TOPIC, cfg.baseTopic)
            assertEquals(ExternalIds.BASE_TOPIC, s.get(BrokerConfig.KEY_BASE_TOPIC))
            assertEquals(old, s.get(BrokerConfig.KEY_OLD_BASE_TOPIC))
        }
        val typed = MemStorage().apply { put(BrokerConfig.KEY_BASE_TOPIC, "home/watches") }
        assertEquals("home/watches", BrokerConfig.load(typed).baseTopic)
        assertNull(typed.get(BrokerConfig.KEY_OLD_BASE_TOPIC))

        // On the broker: the old bridge availability and the old state topics are emptied, the new ones published.
        val h = host()
        h.storage(WatchId(node)).putAll(mapOf(HaIds.KEY_PREFIX to ExternalIds.ID_PREFIX, HaIds.KEY_NODE to node))
        h.plugin.put(Bridge.TOPICS_KEY + node, "squarewave/$node/state/battery\nsquarewave/$node/availability")
        h.plugin.put(BrokerConfig.KEY_BASE_TOPIC, "squarewave")
        val cfg = Watches.config().copy(baseTopic = BrokerConfig.load(h.plugin).baseTopic)
        val l = FakeLink()
        bridge(h, l, cfg).onConnected()
        val empty = l.published.filter { it.payload.isEmpty() }.map { it.topic }.toSet()
        assertEquals(setOf("squarewave/bridge/availability", "squarewave/$node/state/battery", "squarewave/$node/availability"), empty)
        assertEquals("80", l.retained["pulsesquared/$node/state/battery"])
        assertNull(h.plugin.get(BrokerConfig.KEY_OLD_BASE_TOPIC))
        val again = FakeLink()
        bridge(h, again, cfg).onConnected()
        assertTrue(again.published.none { it.topic.startsWith("squarewave/") })
    }

    @Test fun aClientIdOfAnOlderVersionIsReplacedOnce() {
        for (old in ExternalIds.OLD_CLIENT_ID_PREFIXES) {
            val s = MemStorage().apply { put(BrokerConfig.KEY_CLIENT_ID, old + "1a2b3c4d") }
            val cfg = BrokerConfig.load(s)
            assertTrue(cfg.clientId, cfg.clientId.startsWith(ExternalIds.CLIENT_ID_PREFIX))
            assertEquals(cfg.clientId, BrokerConfig.load(s).clientId)
        }
    }

    /** After a reinstall: a device published under an older prefix and origin is still found, then moves once. */
    @Test fun anAdoptedDeviceUnderAnOldPrefixMovesToo() {
        val (_, l) = before("squarewave")
        val legacy = l.retained.mapValues { it.value.replace(Discovery.ORIGIN_NAME, "Squarewave Home Assistant plugin") }
        val entries = legacy.mapNotNull { (t, p) -> Adoption.entry("homeassistant", t, p) }
        assertTrue(entries.size > 30)
        assertTrue(entries.all { it.ids == HaIds.Ids("squarewave", node) })
    }
}
