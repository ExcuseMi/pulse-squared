package io.github.excusemi.pulsesquared.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Removed watches: which still have data, and deleting all of it, never a paired watch's. */
class RemovedWatchDataTest {
    private class Mem : KeyValueStore {
        val m = sortedMapOf<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val kv = Mem()
    private val identity = WatchIdentity(kv) { 1_795_000_000_000L }
    private val data = RemovedWatchData(kv, identity)
    private val store = WatchStore(kv)

    private val removedAddress = "AA:00:00:00:00:01"
    private val removed = WatchKeys.of(removedAddress)
    private val pairedAddress = "BB:00:00:00:00:02"
    private val paired = WatchKeys.of(pairedAddress)

    /** Everything a watch leaves behind: its values, plugins', features', address values and the history file name. */
    private fun fill(id: String, address: String) {
        store.put(id, "plugins.caps", "SLEEP,STEPS")
        store.put(id, AppStores.KEY_LAST_SYNC, "2026-11-30T08:00:00+01:00")
        store.put(id, io.github.excusemi.pulsesquared.battery.DayUseStore.KEY, "{}")
        store.put(id, "history.db", "health_history-$id.db")
        store.put(id, "address.WatchAlias_", "Running watch")
        store.put(id, "plugin.health_connect.written", "12")
        store.put(id, "plugin.home_assistant_mqtt.ha.node", id)
        kv.put("$id/feature_on.insights", "on")
        kv.put("$id/plugin_on.trmnl", "off")
        kv.put("lastTimeSync_$id", "x")
        kv.put("lastTimeZone_$id", "Europe/Brussels|1")
        kv.put("watch_notifications.list.$id", "[]")
        kv.put("WatchRole_${address.uppercase()}", "SYNC")
        kv.put("home.snapshot.${address.uppercase()}", "{}")
    }

    private fun mentions(k: String, id: String, address: String) = k.contains(id) || k.contains(address.uppercase()) || k.contains(address.filter { it.isLetterOrDigit() })

    @Test fun deletingTakesEveryValueOfTheWatchAndNothingElse() {
        fill(removed, removedAddress)
        fill(paired, pairedAddress)
        identity.ownWatch(pairedAddress)
        identity.forget(removedAddress, "GBX-H5600")
        // A plugin's store for all watches is the plugin's own (Home Assistant empties its topics when told).
        kv.put("plugin.home_assistant_mqtt.topics.$removed", "a\nb")
        kv.put("plugin.home_assistant_mqtt.broker", "tcp://x")
        val pairedBefore = kv.m.filterKeys { mentions(it, paired, pairedAddress) }
        val files = listOf("health_history-$removed.db", "health_history-$paired.db")

        assertEquals(listOf("health_history-$removed.db"), data.historyFiles(removed, files))
        val d = data.delete(removed, listOf(pairedAddress))!!

        assertEquals(listOf("plugin.home_assistant_mqtt.topics.$removed"), kv.m.keys.filter { mentions(it, removed, removedAddress) })
        assertEquals(pairedBefore, kv.m.filterKeys { mentions(it, paired, pairedAddress) })
        assertEquals("tcp://x", kv.get("plugin.home_assistant_mqtt.broker"))
        assertEquals(5, d.values)
        assertEquals(2, d.pluginValues)
        assertEquals(5, d.featureValues)
        assertEquals(2, d.addressValues)
        assertEquals(2, d.identity)
        assertTrue(data.list(listOf(pairedAddress), files - "health_history-$removed.db").isEmpty())
        // Paired again later, it is a new watch: nobody asks "Same watch as X?" and it has no values.
        assertTrue(identity.removed(listOf(pairedAddress)).isEmpty())
        assertNull(store.get(removed, "plugins.caps"))
    }

    @Test fun aPairedWatchIsNeverListedNorDeleted() {
        fill(paired, pairedAddress)
        identity.ownWatch(pairedAddress)
        val before = kv.m.toMap()
        assertTrue(data.list(listOf(pairedAddress), listOf("health_history-$paired.db")).isEmpty())
        assertNull(data.delete(paired, listOf(pairedAddress)))
        assertEquals(before, kv.m.toMap())
    }

    @Test fun theOwnIdOfAWatchPairedAgainIsNotARemovedWatch() {
        // Paired again at a new address, it took its old id; a value written under the new address's own id is not a watch.
        val newAddress = "CC:00:00:00:00:03"
        fill(paired, pairedAddress)
        identity.forget(pairedAddress, "GBX-H5600")
        identity.sameWatch(newAddress, pairedAddress)
        kv.put("lastTimeSync_${WatchKeys.of(newAddress)}", "x")
        assertTrue(data.list(listOf(newAddress)).isEmpty())
        assertNull(data.delete(WatchKeys.of(newAddress), listOf(newAddress)))
    }

    @Test fun theOldAddressOfAWatchPairedAgainIsListedOnlyWithHistoryOfItsOwn() {
        // Paired at a second address, then a third ("Replace" twice): one watch, its id from the first.
        val second = "CC:00:00:00:00:03"; val third = "CC:00:00:00:00:04"; val left = WatchKeys.of(second)
        fill(paired, pairedAddress)
        identity.ownWatch(pairedAddress)
        identity.sameWatch(second, pairedAddress); identity.forget(pairedAddress, "GBX-H5600")
        kv.put("SyncsToday_$left", "x"); store.put(left, "plugins.caps", "SLEEP")
        identity.sameWatch(third, second); identity.forget(second, "GBX-H5600")
        assertTrue(data.list(listOf(third)).isEmpty())
        assertTrue(data.joinedAnother(left))
        // History of its own is data: never dropped.
        assertEquals(listOf(left), data.list(listOf(third), listOf("health_history-$left.db")).map { it.id })
        // The watch removed and its data deleted: what was left under the old address goes with it, no card comes back.
        identity.forget(third, "GBX-H5600")
        data.delete(paired, emptyList())
        assertTrue(kv.m.keys.none { it.contains(left) })
        assertTrue(data.list(emptyList()).isEmpty())
    }

    /** An address that joined the removed watch, whose own id is now a paired watch's: that watch keeps everything. */
    @Test fun anIdAPairedWatchHasNowIsNeverTakenAlong() {
        val moved = "CC:00:00:00:00:03"; val id = WatchKeys.of(moved)
        fill(removed, removedAddress); fill(id, pairedAddress)
        identity.sameWatch(pairedAddress, moved)
        identity.sameWatch(moved, removedAddress)
        identity.forget(removedAddress, "GBX-H5600")
        val before = kv.m.filterKeys { mentions(it, id, pairedAddress) }
        assertTrue(before.isNotEmpty())
        data.delete(removed, listOf(pairedAddress))!!
        assertEquals(before, kv.m.filterKeys { mentions(it, id, pairedAddress) })
    }

    @Test fun watchesRemovedBeforeTheMarksAreFoundWithTheirLastSeen() {
        // Removed before 0.1.333: values but no removal mark and no id decided.
        val old = WatchKeys.of("DD:00:00:00:00:04")
        store.put(old, "plugins.caps", "SLEEP")
        store.put(old, AppStores.KEY_LAST_SYNC, "2026-10-01T08:00:00+02:00")
        kv.put("DeviceName_DD:00:00:00:00:04", "CASIO DW-H5600")
        // Only its history file is left.
        val fileOnly = WatchKeys.of("EE:00:00:00:00:05")
        identity.forget(removedAddress, "GBX-H5600")
        store.put(removed, "plugins.caps", "SLEEP")

        val list = data.list(emptyList(), listOf("health_history-$fileOnly.db", "health_history-none.db"))
        assertEquals(listOf(removed, old, fileOnly), list.map { it.id })
        assertEquals("GBX-H5600", list[0].name)
        assertEquals(1_795_000_000_000L, list[0].removedAtMs)
        assertEquals("CASIO DW-H5600", list[1].name)
        assertNull(list[1].removedAtMs)
        assertEquals(java.time.OffsetDateTime.parse("2026-10-01T08:00:00+02:00").toInstant().toEpochMilli(), list[1].lastSeenMs)
        assertEquals("", list[2].name)
        assertEquals("EE:00:00:00:00:05", list[2].address)
        assertNull(list[2].lastSeenMs)
    }

    @Test fun keptValuesAreWhatDeleteTakesWithoutTheNameAndTheTimesSeen() {
        fill(removed, removedAddress)
        identity.forget(removedAddress, "GBX-H5600")
        // A watch name and the times it was seen are no settings.
        store.put(removed, "address.DeviceName_", "CASIO GBX-H5600")
        store.put(removed, LastSeenStore.KEY, "[]")
        store.put(removed, "health.last_read.read_at", "2026-11-30T08:05:00+01:00")
        kv.put("WatchAlias_${removedAddress.uppercase()}", "Running watch")
        // values 1 (plugins.caps), plugin 2, feature 5, address 2 (role, snapshot).
        assertEquals(11, data.keptValues(removed, emptyList()))
        assertTrue(data.hasHomeAssistantDevice(removed))
        val d = data.delete(removed, emptyList())!!
        assertTrue(d.total > 10)
        assertEquals(0, data.keptValues(removed, emptyList()))
        assertTrue(!data.hasHomeAssistantDevice(removed))
    }

    @Test fun aWatchWithOnlyItsNameKeepsNoValues() {
        identity.forget(removedAddress, "GBX-H5600")
        store.put(removed, "address.WatchAlias_", "Running watch")
        store.put(removed, "history.db", "health_history-$removed.db")
        store.put(removed, AppStores.KEY_LAST_SYNC, "2026-11-30T08:00:00+01:00")
        assertEquals(0, data.keptValues(removed, emptyList()))
        assertTrue(!data.hasHomeAssistantDevice(removed))
    }

    @Test fun aPairedWatchKeepsNothingToDelete() {
        fill(paired, pairedAddress)
        identity.ownWatch(pairedAddress)
        assertEquals(0, data.keptValues(paired, listOf(pairedAddress)))
    }

    @Test fun lastSeenIsTheLatestLinkSyncOrReadToTheMinute() {
        identity.forget(removedAddress, "GBX-H5600")
        store.put(removed, AppStores.KEY_LAST_SYNC, "2026-11-30T08:00:00+01:00")
        val drop = java.time.OffsetDateTime.parse("2026-12-01T21:47:00+01:00").toInstant().toEpochMilli()
        LastSeenStore(store).add(removed, LastSeenPoint(drop, dropped = true))
        store.put(removed, "health.last_read.read_at", "2026-12-01T21:40:12+01:00")
        assertEquals(drop, data.list(emptyList()).single().lastSeenMs)
    }

    @Test fun theModelIsThePickedOneElseTheWatchNamesFamily() {
        identity.forget(removedAddress, "Running watch")
        store.put(removed, "address.DeviceName_", "CASIO GBX-H5600")
        assertEquals("GBX-H5600", data.list(emptyList()).single().model)
        WatchModelStore(store).choose(removed, "GBX-H5600-1")
        assertEquals("GBX-H5600-1", data.list(emptyList()).single().model)
        // Nothing known: no model.
        val other = WatchKeys.of("DD:00:00:00:00:07")
        store.put(other, "plugins.caps", "SLEEP")
        assertEquals(null, data.list(emptyList()).single { it.id == other }.model)
    }

    @Test fun aHistoryFileAnotherWatchNamesIsNotDeleted() {
        store.put(removed, "history.db", "health_history-shared.db")
        store.put(paired, "history.db", "health_history-shared.db")
        assertTrue(data.historyFiles(removed, listOf("health_history-shared.db")).isEmpty())
    }
}
