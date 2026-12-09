package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.WatchId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ids Home Assistant keeps for a watch (unique ids, device identifier, node in the topics) never change: not at the
 * upgrade to kept ids, not when the watch is paired again. A re-pair gave a new address once and Home Assistant 84 new
 * entities (*_2), which broke automations.
 */
class HaIdsTest {
    private val host = FakeHost()
    private val link = FakeLink()

    /** A watch as the version before kept ids published it: node from its address, the old prefix. */
    private val installedNode = "gshock-c59306726024"

    private fun bridge(l: FakeLink = link) = Bridge(host, host::state, l, Watches.config(), "0.1.0") {}

    private fun uniqueIds(l: FakeLink = link): Set<String> =
        l.configs().values.mapNotNull { Regex("\"unique_id\":\"([^\"]+)\"").find(it)?.groupValues?.get(1) }.toSet()

    private fun deviceIds(l: FakeLink = link): Set<String> =
        l.configs().values.mapNotNull { Regex("\"identifiers\":\\[\"([^\"]+)\"\\]").find(it)?.groupValues?.get(1) }.toSet()

    private fun addGbx(key: String) = host.add(key, "CASIO GBX-H5600", Watches.GBX_CAPS, Watches.GBX_CATALOG).also {
        host.values[it]!!["watch.battery"] = 80
    }

    /** The pending [Bridge] delays (the rename's wait), run by hand. */
    private val later = mutableListOf<() -> Unit>()

    private fun delayed(l: FakeLink = link) = Bridge(host, host::state, l, Watches.config(), "0.1.0", later = { _, f -> later += f }) {}

    private fun runLater() { while (later.isNotEmpty()) later.removeAt(0)() }

    @Test fun aWatchPublishedBeforeKeptIdsMovesToTheNewPrefixOnce() {
        val w = addGbx(installedNode)
        // What the version before stored after publishing: the topics of the node.
        val config = "homeassistant/sensor/$installedNode/battery/config"
        host.plugin.put(Bridge.TOPICS_KEY + installedNode, config)
        delayed().onConnected()
        // First only the old config emptied, under the oldest prefix; nothing else for the watch yet.
        assertEquals(listOf(FakeLink.Msg(config, "", true)), link.published.filter { "/$installedNode/" in it.topic })
        assertEquals(ExternalIds.OLD_ID_PREFIXES.first(), host.storage(w).get(HaIds.KEY_PREFIX))
        runLater()
        val ids = uniqueIds()
        assertTrue(ids.size > 30)
        assertTrue(ids.toString(), ids.all { it.startsWith("${ExternalIds.ID_PREFIX}_${installedNode}_") })
        assertTrue("${ExternalIds.ID_PREFIX}_${installedNode}_battery" in ids)
        assertEquals(setOf("${ExternalIds.ID_PREFIX}_$installedNode"), deviceIds())
        assertTrue(link.configs().keys.all { it.split('/')[2] == installedNode })
        assertTrue(link.last("${BrokerConfig.DEFAULT_BASE_TOPIC}/$installedNode/state/battery") != null)
        assertEquals(ExternalIds.ID_PREFIX, host.storage(w).get(HaIds.KEY_PREFIX))
        assertEquals(installedNode, host.storage(w).get(HaIds.KEY_NODE))
    }

    @Test fun keptIdsStayWhenTheirTopicsAreGone() {
        val w = addGbx(installedNode)
        host.plugin.put(Bridge.TOPICS_KEY + installedNode, "x")
        bridge().onConnected()
        val first = uniqueIds()
        assertTrue(first.isNotEmpty())
        // The stored topics are no proof any more (emptied, rewritten): the kept ids decide, a later start too.
        host.plugin.keys().filter { it.startsWith(Bridge.TOPICS_KEY) }.forEach(host.plugin::delete)
        val next = FakeLink()
        bridge(next).onConnected()
        assertEquals(first, uniqueIds(next))
        assertEquals(ExternalIds.ID_PREFIX, host.storage(w).get(HaIds.KEY_PREFIX))
    }

    @Test fun aNewWatchGetsTheNewPrefixAndANodeFromItsWatchId() {
        addGbx("gshock-aabbccddeeff")
        bridge().onConnected()
        val ids = uniqueIds()
        assertTrue(ids.toString(), ids.all { it.startsWith("${ExternalIds.ID_PREFIX}_gshock-aabbccddeeff_") })
        assertEquals(setOf("${ExternalIds.ID_PREFIX}_gshock-aabbccddeeff"), deviceIds())
    }

    @Test fun twoWatchesOfOneModelGetDifferentIds() {
        val a = addGbx("gshock-aabbccddeeff")
        val b = addGbx("gshock-112233445566")
        bridge().onConnected()
        val all = link.configs()
        fun idsOf(w: WatchId) = all.filterKeys { it.split('/')[2] == w.key }.values
            .mapNotNull { Regex("\"unique_id\":\"([^\"]+)\"").find(it)?.groupValues?.get(1) }.toSet()
        assertTrue(idsOf(a).size > 30)
        assertEquals(idsOf(a).size, idsOf(b).size)
        assertTrue("shared unique ids", (idsOf(a) intersect idsOf(b)).isEmpty())
        assertEquals(2, deviceIds().size)
    }

    @Test fun aRePairWithANewAddressKeepsEveryUniqueId() {
        // The host keeps the watch's id across the re-pair; the plugin must give Home Assistant the same ids.
        val w = addGbx(installedNode)
        host.plugin.put(Bridge.TOPICS_KEY + installedNode, "x")
        val b = bridge()
        b.onConnected()
        val before = uniqueIds()
        val configs = link.configs().keys
        // Paired again: for a moment listed under the id of its new address, then found to be the same watch.
        val temp = addGbx("gshock-0a0b0c0d0e0f")
        b.sync(temp)
        host.remove(temp)
        link.published.clear()
        b.rePaired(temp, w)
        val emptied = link.published.filter { it.payload.isEmpty() }.map { it.topic }
        assertFalse("a topic of the watch was emptied: $emptied", emptied.any { it in configs || it.contains("/$installedNode/") })
        val next = FakeLink()
        bridge(next).onConnected()
        assertEquals(before, uniqueIds(next))
        assertEquals(setOf("${ExternalIds.ID_PREFIX}_$installedNode"), deviceIds(next))
    }
}
