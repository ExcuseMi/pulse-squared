package io.github.excusemi.pulsesquared.battery

import com.google.gson.Gson
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSignals
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSnapshot
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthState
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshot
import io.github.excusemi.pulsesquared.ui.time.HomeSnapshotStore
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The H5600 levels kept one step too high by earlier versions: one step down, once, no other watch. Made-up values. */
class BatteryCorrectionTest {
    private class Mem(val map: MutableMap<String, String> = LinkedHashMap()) : KeyValueStore {
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    private val h5600 = "gshock-aabbccddee01"
    private val other = "gshock-aabbccddee02"
    private val day = BatteryHistoryStore.DAY_MS
    private val start = LocalDate.parse("2026-03-02").atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** A store as an earlier version left it: a reading a day of [levels]. */
    private fun kept(levels: List<Int>, watch: String = h5600, name: String? = "CASIO GBX-H5600", kv: Mem = Mem()): Mem {
        val store = WatchStore(kv)
        val history = BatteryHistoryStore(store)
        val days = BatteryDaysStore(store) { ZoneOffset.UTC }
        levels.forEachIndexed { i, p -> history.add(watch, p, start + i * day).let { days.add(watch, it.last(), it) } }
        name?.let { store.put(watch, WatchBattery.NAME, it) }
        return kv
    }

    private fun readings(kv: Mem, watch: String = h5600) = BatteryHistoryStore(WatchStore(kv)).readings(watch).map { it.percent }
    private fun days(kv: Mem, watch: String = h5600) = BatteryDaysStore(WatchStore(kv)) { ZoneOffset.UTC }.load(watch)!!

    @Test fun readingsAndDaysGoOneStepDownOnce() {
        val kv = kept(listOf(100, 83, 67, 50, 33))
        BatteryCorrection.runAtStart(kv)
        assertEquals(listOf(83, 67, 50, 33, 17), readings(kv))
        assertEquals(listOf(83, 67, 50, 33, 17), days(kv).days.map { it.last })
        assertEquals(17, days(kv).floor)
        val once = kv.map.toMap()
        assertNull(BatteryCorrection.runAtStart(kv))
        assertEquals(once, kv.map)
    }

    @Test fun chgIsNoReading() {
        val kv = kept(listOf(33, 17))
        BatteryCorrection.runAtStart(kv)
        assertEquals(listOf(17), readings(kv))
        assertEquals(listOf(17, null), days(kv).days.map { it.last })
    }

    @Test fun aNewStoreIsMarkedSoItsReadingsStay() {
        val kv = Mem()
        BatteryCorrection.runAtStart(kv)
        kept(listOf(100, 83), kv = kv)
        BatteryCorrection.runAtStart(kv)
        assertEquals(listOf(100, 83), readings(kv))
    }

    @Test fun otherWatchesAndAnUnknownOneStay() {
        for (name in listOf("CASIO GMW-B5000", null)) {
            val kv = kept(listOf(100, 60), other, name)
            val before = kv.map.toMap()
            assertNull(BatteryCorrection.runAtStart(kv))
            assertEquals(before + (BatteryCorrection.MARKER to "1"), kv.map.toMap())
        }
    }

    @Test fun aWatchWithoutAKeptNameIsKnownByItsAddress() {
        val own = kept(listOf(83), name = null).also { it.map["DeviceName_AA:BB:CC:DD:EE:01"] = "CASIO DW-H5600" }
        BatteryCorrection.runAtStart(own)
        assertEquals(listOf(67), readings(own))
        val again = kept(listOf(83), name = null).also { it.map["watch.id.AABBCCDDEE99"] = h5600; it.map["DeviceName_AA:BB:CC:DD:EE:99"] = "CASIO DW-H5600" }
        BatteryCorrection.runAtStart(again)
        assertEquals("paired again", listOf(67), readings(again))
    }

    @Test fun damagedValuesStayAndTheRestIsCorrected() {
        val kv = kept(listOf(83)).also { it.map["battery_history@$other"] = "{"; it.map["${WatchBattery.NAME}@$other"] = """{"v":"CASIO DW-H5600","at":1}""" }
        BatteryCorrection.runAtStart(kv)
        assertEquals(listOf(67), readings(kv))
        assertEquals("{", kv.map["battery_history@$other"])
    }

    @Test fun theFirstFramesLevelIsNoneUntilTheNextRead() {
        val kv = Mem()
        val snapshots = HomeSnapshotStore(kv) { 5L }
        snapshots.save("AA:BB:CC:DD:EE:01", HomeSnapshot(batteryLevel = 100, temperature = 20, watchName = "CASIO GBX-H5600"))
        snapshots.save("AA:BB:CC:DD:EE:02", HomeSnapshot(batteryLevel = 60, watchName = "CASIO GMW-B5000"))
        BatteryCorrection.runAtStart(kv)
        assertEquals(0, snapshots.load("AA:BB:CC:DD:EE:01")!!.batteryLevel)
        assertEquals(20, snapshots.load("AA:BB:CC:DD:EE:01")!!.temperature)
        assertEquals(60, snapshots.load("AA:BB:CC:DD:EE:02")!!.batteryLevel)
    }

    /** The watch did not change over the update: the same raw level, now one step lower, is no fall, trend or charge. */
    @Test fun theFirstReadAfterTheUpdateShowsNoDrop() {
        val kv = kept(List(12) { 67 })
        BatteryCorrection.runAtStart(kv)
        val store = WatchStore(kv)
        val now = start + 12 * day
        val after = BatteryHistoryStore(store).add(h5600, 50, now)
        BatteryDaysStore(store) { ZoneOffset.UTC }.add(h5600, after.last(), after)
        assertEquals(SolarStatus.STEADY, SolarBattery.status(after, now, 17))
        val days = days(kv).days
        assertFalse(days.any { it.charged })
        assertEquals(0.0, days.sumOf { it.drain }, 0.0)
        val chart = BatteryLevelChart.of(days, LocalDate.parse("2026-03-14"), 30, Locale.ENGLISH, steps = true)!!
        assertEquals(setOf(3f), chart.level.filterNotNull().toSet())
    }

    /** [kept] before the update and the same watch read after it: whether the low battery rule, almost empty and the health trigger fire. */
    private fun tells(before: Int, after: Int): List<Boolean> {
        val kv = kept(listOf(before))
        kv.map["health.signals.state.$h5600"] = Gson().toJson(HealthState(batteryLastAtMs = start))
        BatteryCorrection.runAtStart(kv)
        val store = WatchStore(kv)
        val health = Gson().fromJson(kv.map["health.signals.state.$h5600"], HealthState::class.java)
        val family = io.github.excusemi.pulsesquared.catalog.FamilyBattery(listOf("usb", "solar"), 17)
        val snapshot = HealthSnapshot(h5600, start + day, ZoneOffset.UTC, emptyList(), emptyList(), emptyList(), null, BatteryNow(h5600, after, start + day, family = family, steps = true))
        return listOf(
            LowBatteryAlert.step(store.get(h5600, WatchBattery.ALERTED)?.value == "1", after, LowBatteryAlert.lineOf(true, 17)).fire,
            SoonEmptyAlert.byLevel(store.get(h5600, WatchBattery.SOON_ALERTED)?.value == "1", after).fire,
            HealthSignals.check(snapshot, health).signals.isNotEmpty(),
        )
    }

    @Test fun theChangeOfScaleTellsNothing() {
        assertEquals("2 bars read as before", listOf(false, false, false), tells(67, 50))
        // The trigger's own line is 1 bar now: it was shown as 2 and never told, so the next read tells it.
        assertEquals("1 bar, was shown as 2", listOf(true, false, true), tells(50, 33))
        assertEquals("Low, was shown as 1 bar", listOf(false, false, false), tells(33, 17))
    }

    @Test fun aRealFallAfterTheUpdateStillTells() {
        assertEquals("from 2 bars to 1", listOf(true, true, true), tells(67, 33))
        assertEquals("from 1 bar to Low", listOf(true, false, true), tells(50, 17))
    }
}
