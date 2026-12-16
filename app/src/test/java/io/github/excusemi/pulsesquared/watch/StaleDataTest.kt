package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistorySnapshot
import io.github.excusemi.pulsesquared.history.NightRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What belongs to no linked watch, with made-up addresses: a watch paired again, a restore's leftovers. */
class StaleDataTest {
    private class Mem(vararg kv: Pair<String, String>) : KeyValueStore {
        val m = LinkedHashMap(kv.toMap())
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    // The watch linked now: paired again at ...02, it kept the id of its first address ...01.
    private val now = "D1:00:00:00:00:02"
    private val id = "gshock-d10000000001"
    private val oldId = "gshock-e10000000009"
    private val oldAddress = "E1:00:00:00:00:09"

    private fun store() = Mem(
        "DeviceAddresses" to "$now,${now.lowercase()}",
        "LastDeviceAddress" to now,
        "watch.id.D10000000002" to id,
        "watch.id.D10000000001" to id,
        "watch.id.E10000000009" to oldId,
        "watch.removed.E10000000009" to "1\tGBX-H5600",
        "watch.restored.E10000000009" to "1",
        "night.read@$id" to "x",
        "night.read@$oldId" to "x",
        "history.db@$oldId" to "health_history-$oldId.db",
        "DeviceName_$now" to "CASIO GBX-H5600",
        "DeviceName_$oldAddress" to "CASIO GBX-H5600",
        "alias.$oldAddress" to "Old",
        "$oldId/hr_sensor" to "on",
        "lastTimeSync_$oldId" to "t",
        "plugin.weather.city@$oldId" to "Ghent",
        "plugin.weather.note.gshock-e10000000009" to "a plugin's own key",
        "while.list@$oldId" to "[]",
        "while.list@$id" to "[]",
        "places.list" to "[]",
        "night_hours" to "22:00-09:00",
    )

    private fun find(kv: KeyValueStore, databases: List<String> = emptyList(), history: (String) -> HistorySnapshot? = { HistorySnapshot() },
        plugins: List<String> = emptyList(), prefs: Map<String, Set<String>> = emptyMap()) =
        StaleData.find(StaleData.Input(kv, listOf(now), databases, history, prefs, plugins))

    @Test fun oldAddressAndOldIdKeysAreFoundCurrentAndGlobalKeysStay() {
        val items = find(store())
        val keys = items.filter { it.category == StaleData.Category.KEYS }.map { it.name }.toSet()
        assertEquals(setOf("night.read@$oldId", "history.db@$oldId", "DeviceName_$oldAddress", "alias.$oldAddress", "$oldId/hr_sensor", "lastTimeSync_$oldId",
            "plugin.weather.city@$oldId"), keys)
        val marks = items.filter { it.category == StaleData.Category.MARKS }.map { it.name }.toSet()
        assertEquals("marks of addresses not linked, the linked one's stays", setOf("watch.id.D10000000001", "watch.id.E10000000009", "watch.removed.E10000000009", "watch.restored.E10000000009"), marks)
        val all = items.map { it.name }
        listOf("night.read@$id", "DeviceName_$now", "while.list@$id", "while.list@$oldId", "places.list", "night_hours", "watch.id.D10000000002",
            "plugin.weather.note.gshock-e10000000009", "LastDeviceAddress").forEach { assertFalse("$it kept", it in all) }
    }

    @Test fun theWatchListsSecondSpellingIsFound() {
        val list = find(store()).filter { it.category == StaleData.Category.ADDRESS_LIST }
        assertEquals(listOf(now.lowercase()), list.map { it.name })
        assertEquals(listOf(now), DeviceAddressList.parse("$now, ${now.lowercase()}"))
        assertEquals("an entry of a watch not linked goes too", listOf(oldAddress), find(store().apply { m["DeviceAddresses"] = "$now,$oldAddress" })
            .filter { it.category == StaleData.Category.ADDRESS_LIST }.map { it.name })
    }

    @Test fun theWatchListKeepsOneEntryPerWatch() {
        assertNull("another spelling is the same watch", DeviceAddressList.add(now, now.lowercase()))
        assertEquals("$now,$oldAddress", DeviceAddressList.add(now, oldAddress.lowercase()))
        assertEquals("every spelling goes", "", DeviceAddressList.remove("$now,${now.lowercase()}", now))
        assertEquals("a list with two spellings is cleaned on the next add", now, DeviceAddressList.add("$now,${now.lowercase()}", now))
    }

    @Test fun aLastWatchOfAnOldAddressPointsAtTheLinkedOne() {
        val i = find(store().apply { m["LastDeviceAddress"] = oldAddress }).single { it.category == StaleData.Category.LAST_WATCH }
        assertEquals(now, i.into)
    }

    @Test fun oldHistoryFilesCountTheRowsTheLinkedWatchLacks() {
        val cur = "health_history-$id.db"
        val old = "health_history-$oldId.db"
        val empty = "health_history-none.db"
        val h = mapOf(
            cur to HistorySnapshot(days = listOf(DayRow("2026-01-02", steps = 10))),
            old to HistorySnapshot(days = listOf(DayRow("2026-01-01", steps = 5), DayRow("2026-01-02", steps = 99)), nights = listOf(NightRow("2026-01-01"))),
            empty to HistorySnapshot(),
        )
        val items = find(store(), listOf(cur, "$cur-wal", old, empty), { h[it] }).filter { it.category == StaleData.Category.HISTORY }
        assertEquals(listOf(old, empty), items.map { it.name })
        val o = items.single { it.name == old }
        assertEquals(3, o.rows)
        assertEquals("a day the watch has is not laid over", 2, o.merge)
        assertEquals(cur, o.into)
        assertNull(items.single { it.name == empty }.kept)
    }

    @Test fun withSeveralWatchesAnOldHistoryWithRowsStays() {
        val kv = store()
        val old = "health_history-$oldId.db"
        val items = StaleData.find(StaleData.Input(kv, listOf(now, "D2:00:00:00:00:03"), listOf(old), { HistorySnapshot(days = listOf(DayRow("2026-01-01"))) }))
        assertTrue(items.single { it.name == old }.kept!!.contains("unclear"))
    }

    @Test fun pluginFilesAndPrefsOfOldWatchesAreFound() {
        val items = find(store(), plugins = listOf("plugin_storage/history@C5_00_00_00_00_07.json", "plugin_storage/history@$oldId.json",
            "plugin_storage/history@$id.json", "plugin_storage/history@D1_00_00_00_00_02.json", "plugin_storage/history.json", "plugin_ui/history@$oldId.json"),
            prefs = mapOf("heart_zones" to setOf("zones@$oldId", "zones@$id", "zones")))
        assertEquals(listOf("plugin_storage/history@C5_00_00_00_00_07.json", "plugin_storage/history@$oldId.json", "plugin_ui/history@$oldId.json"),
            items.filter { it.category == StaleData.Category.PLUGIN_FILES }.map { it.name })
        assertEquals(listOf("zones@$oldId"), items.filter { it.category == StaleData.Category.PREFS }.map { it.name })
    }

    @Test fun noLinkedWatchFindsNothing() {
        assertTrue(StaleData.find(StaleData.Input(store(), emptyList())).isEmpty())
    }
}
