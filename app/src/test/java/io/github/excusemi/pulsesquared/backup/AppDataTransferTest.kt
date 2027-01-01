package io.github.excusemi.pulsesquared.backup

import androidx.room.Room
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryBatch
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HistorySnapshot
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Export data then Import data: the same history and settings on a fresh phone, never a secret in the file. */
@RunWith(RobolectricTestRunner::class)
class AppDataTransferTest {
    private class Mem(val map: MutableMap<String, String> = LinkedHashMap()) : KeyValueStore {
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    private val dbs = ArrayList<HistoryDb>()
    private fun db() = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), HistoryDb::class.java).allowMainThreadQueries().build().also { dbs += it }

    @After fun close() = dbs.forEach { it.close() }

    private val w1 = "gshock-aabbccddeeff"
    private val w2 = "gshock-112233445566"
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJhYmMifQ.c2lnbmF0dXJlLXNpZ25hdHVyZQ"
    private val trmnlUrl = "https://trmnl.com/api/custom_plugins/11111111-2222-3333-4444-555555555555"
    private val opaque = "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8"

    private fun phone(): Mem = Mem(linkedMapOf(
        "history.db@$w1" to "health_history.db",
        "history.db@$w2" to "health_history-$w2.db",
        "watch.id.AABBCCDDEEFF" to w1,
        "WatchAlias_AA:BB:CC:DD:EE:FF" to "Orange",
        "units_miles" to "false",
        "plugin.home_assistant_mqtt.ha.url" to "http://homeassistant.local:8123",
        "plugin.home_assistant_mqtt.ha.token" to jwt,
        "plugin.home_assistant_mqtt.broker.password" to "hunter2",
        "plugin.trmnl.url" to trmnlUrl,
        "plugin.trmnl.url@$w2" to "$trmnlUrl-2",
        "plugin.tasker.header" to "Authorization: Bearer abcdefghij123",
        "plugin.other.client" to opaque,
        "plugin.jsruntime.ids" to "hello",
        "plugin.jsruntime.hello.files" to """{"manifest.json":"{}","index.js":"log('hi')"}""",
        "plugin.jsruntime.hello.on" to "yes",
        "plugin.jsruntime.hello.approved" to "net",
        // A JS plugin's settings of type secret (SettingValues): a short value only its key's name gives away.
        // Its own store (storage.set) comes along.
        "plugin.jsruntime.hello.store" to """{"count":"3"}""",
        "plugin.jsruntime.hello.secret" to """{"pin":"pw-short-9"}""",
        "update_status" to "downloading",
    ))

    /** What each day asked of a watch goes along whole, per watch: no part of it looks like a secret. */
    @Test fun theDaysOfTheBatteryAreInTheBackup() {
        val from = Mem()
        val use = io.github.excusemi.pulsesquared.battery.DayUse(
            (10..29).map { io.github.excusemi.pulsesquared.battery.UseDay("2026-11-$it", 1300, 64, 1440, 1440, 1440, 480, 1440, 0) },
            1_795_000_000_000L, 1_795_780_800_000L, io.github.excusemi.pulsesquared.battery.UseSettings(true, false, null), mapOf("2026-11-01" to true), "2026-11-29")
        fun store(m: Mem) = io.github.excusemi.pulsesquared.battery.DayUseStore(io.github.excusemi.pulsesquared.watch.WatchStore(m))
        store(from).save(w1, use)
        val (kept, secret) = ExportRules.split(from.map)
        assertEquals(emptyList<String>(), secret)
        assertEquals(use, store(Mem(LinkedHashMap(kept))).load(w1))
        assertEquals(io.github.excusemi.pulsesquared.battery.DayUse(), store(Mem(LinkedHashMap(kept))).load(w2))
    }

    /** The day of the export and the days up to the import were not recorded whole: they count for nothing here. */
    @Test fun theDaysBetweenExportAndImportAreNotKnown() {
        val zone = java.time.ZoneId.systemDefault()
        fun at(day: Int, h: Int) = java.time.LocalDate.of(2026, 11, day).atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
        fun store(m: Mem) = io.github.excusemi.pulsesquared.battery.DayUseStore(io.github.excusemi.pulsesquared.watch.WatchStore(m))
        val from = Mem()
        store(from).save(w1, io.github.excusemi.pulsesquared.battery.DayUse((10..20).map { io.github.excusemi.pulsesquared.battery.UseDay("2026-11-$it", 900, 40) }, at(9, 12), at(20, 7)))
        val here = Mem()
        AppDataTransfer.apply(readOk(export(from, emptyMap())), emptyMap(), here, now = at(23, 18)) { error("no history") }
        val u = store(here).load(w1)
        assertEquals((10..19).toList(), (9..23).filter { u.counted(java.time.LocalDate.of(2026, 11, it), zone) != null })
        // The watch is there again on the 25th at noon: that day is not whole either.
        val later = u.connected(at(25, 12), at(27, 12), zone)
        assertEquals(listOf(26, 27), (20..27).filter { later.counted(java.time.LocalDate.of(2026, 11, it), zone) != null })
    }

    /** A backup of a version that read the H5600 one step too high is corrected; one of this version is taken as it is. */
    @Test fun anOlderBackupsH5600BatteryIsCorrected() {
        val history = "battery_history@$w1"
        val old = mapOf("watch.id.AABBCCDDEEFF" to w1, "DeviceName_AA:BB:CC:DD:EE:FF" to "CASIO GBX-H5600",
            history to com.google.gson.Gson().toJson(mapOf("v" to "[{\"atMs\":1000,\"percent\":83}]", "at" to 1000)))
        fun imported(settings: Map<String, String>, here: Mem): Int {
            val zip = ByteArrayOutputStream().also { AppDataArchive.write(it, AppDataTransfer.collect(Mem(settings.toMutableMap()), { error("no history") }, "0.1.1", 1L)) }
            val content = (AppDataArchive.read(ByteArrayInputStream(zip.toByteArray())) as ArchiveRead.Ok).content
            AppDataTransfer.apply(content, emptyMap(), here, now = 1L) { error("no history") }
            return io.github.excusemi.pulsesquared.battery.BatteryHistoryStore(io.github.excusemi.pulsesquared.watch.WatchStore(here)).readings(w1).single().percent
        }
        val marker = io.github.excusemi.pulsesquared.battery.BatteryCorrection.MARKER to "1"
        val here = Mem(linkedMapOf(marker))
        assertEquals(67, imported(old, here))
        assertEquals("imported again", 67, imported(old, here))
        io.github.excusemi.pulsesquared.battery.BatteryCorrection.runAtStart(here)
        assertEquals("the next start corrects nothing", 67, imported(old, here))
        assertEquals("a backup of this version", 83, imported(old + marker, here))
    }

    private val secrets = listOf(jwt, "hunter2", trmnlUrl, "abcdefghij123", opaque, "pw-short-9")

    private fun fill(db: HistoryDb) {
        db.dao().upsert(HistoryBatch(
            days = listOf(DayRow("2026-11-20", steps = 6420, hrRest = 54), DayRow("2026-11-21", steps = 1)),
            hours = listOf(HourRow("2026-11-20", 9, steps = 800, hr = 71)),
            nights = listOf(NightRow("2026-11-21", score = 54, totalMin = 388, breathing = 14.3f, stages = "2026-11-21T01:00,deep")),
            hrSlots = listOf(HrSlotRow("2026-11-20", 540, 72)),
            spo2 = listOf(Spo2Row("2026-11-20T03:00", "2026-11-20", 97)),
        ))
        db.dao().upsert(WorkoutMapper.map(WorkoutTestData.session(), 5L))
    }

    private fun export(kv: Mem, histories: Map<String, HistoryDb>): ByteArray {
        val content = AppDataTransfer.collect(kv, { histories.getValue(it).dao() }, "0.1.99", 1_764_000_000_000L)
        return ByteArrayOutputStream().also { AppDataArchive.write(it, content) }.toByteArray()
    }

    private fun readOk(bytes: ByteArray) = (AppDataArchive.read(ByteArrayInputStream(bytes)) as ArchiveRead.Ok).content

    @Test fun exportThenImportIntoAFreshStoreGivesTheSameHistory() {
        val a = db().also(::fill)
        val b = db().also { it.dao().putDay(DayRow("2026-10-01", steps = 3)) }
        val bytes = export(phone(), mapOf(w1 to a, w2 to b))

        val fresh = Mem()
        val freshDbs = mapOf(w1 to db(), w2 to db())
        AppDataTransfer.apply(readOk(bytes), emptyMap(), fresh) { freshDbs.getValue(it).dao() }

        assertEquals(a.dao().snapshot(), freshDbs.getValue(w1).dao().snapshot())
        assertEquals(b.dao().snapshot(), freshDbs.getValue(w2).dao().snapshot())
        assertEquals(1, freshDbs.getValue(w1).dao().allWorkouts().size)
        assertEquals(2, freshDbs.getValue(w1).dao().allLaps().size)
        // Settings, watch ids and names and the JS plugin come along; the history file names are this phone's choice.
        assertEquals("false", fresh.get("units_miles"))
        assertEquals(w1, fresh.get("watch.id.AABBCCDDEEFF"))
        assertEquals("Orange", fresh.get("WatchAlias_AA:BB:CC:DD:EE:FF"))
        assertEquals("http://homeassistant.local:8123", fresh.get("plugin.home_assistant_mqtt.ha.url"))
        assertEquals("hello", fresh.get("plugin.jsruntime.ids"))
        assertTrue(fresh.get("plugin.jsruntime.hello.files")!!.contains("log('hi')"))
        assertEquals("""{"count":"3"}""", fresh.get("plugin.jsruntime.hello.store"))
        assertNull(fresh.get("history.db@$w1"))
        // A JS plugin comes back off and not approved; the backup's switch and approvals are kept aside for the
        // runtime, which takes them only for the official repository's code.
        assertNull(fresh.get("plugin.jsruntime.hello.on"))
        assertNull(fresh.get("plugin.jsruntime.hello.approved"))
        assertEquals("yes", fresh.get("plugin.jsruntime.hello.restored_on"))
        assertEquals("net", fresh.get("plugin.jsruntime.hello.restored_approved"))
        assertNull(fresh.get("update_status"))
    }

    @Test fun aHistoryFileNameIsNoSecretToEnterAgain() {
        val kv = Mem(linkedMapOf("history.db@$w2" to "health_history-0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0.db", "units_miles" to "false"))
        val content = AppDataTransfer.collect(kv, { db().dao() }, "0.1.99", 1L)
        assertEquals(emptyList<String>(), content.manifest.leftOut)
        assertFalse(content.settings.keys.any { it.startsWith("history.db@") })
        assertEquals(listOf(w2), content.history.keys.toList())
        assertEquals(ExportRules.Verdict.LEFT_OUT, ExportRules.verdict("history.db@$w2", "health_history-$w2.db"))
    }

    @Test fun theJsPluginStoresComeAlongAsTheirFilesAndOnlyThose() {
        val big = "{\"days\":\"" + "x".repeat(3 * 1024 * 1024) + "\"}"
        val content = AppDataTransfer.collect(phone(), { db().dao() }, "0.1.99", 1L)
            .copy(pluginStores = mapOf("kcal.json" to big, "kcal@gshock-aabb.json" to "{}", "kcal.shared.json" to "{\"n\":\"1\"}",
                "../evil.json" to "{}", "kcal.other.json" to "{}", "kcal.shared@x.json" to "{}"))
        val back = readOk(ByteArrayOutputStream().also { AppDataArchive.write(it, content) }.toByteArray()).pluginStores
        assertEquals(setOf("kcal.json", "kcal@gshock-aabb.json", "kcal.shared.json"), back.keys)
        assertEquals("{\"n\":\"1\"}", back["kcal.shared.json"])
        assertEquals(big, back["kcal.json"])
    }

    @Test fun theManifestSaysWhatTheFileHolds() {
        val m = readOk(export(phone(), mapOf(w1 to db().also(::fill), w2 to db()))).manifest
        assertEquals(AppDataArchive.FORMAT, m.format)
        assertEquals("0.1.99", m.app)
        assertEquals(1_764_000_000_000L, m.createdAt)
        val orange = m.watches.single { it.id == w1 }
        assertEquals("Orange", orange.name)
        assertEquals(2, orange.days)
        assertEquals(1, orange.nights)
        assertEquals(1, orange.workouts)
        assertEquals("2026-11-20", orange.firstDate)
        assertEquals("2026-11-21", orange.lastDate)
        assertEquals(1, m.jsPlugins)
        assertTrue(m.leftOut.toString(), "home_assistant_mqtt: ha.token" in m.leftOut)
        assertTrue(m.leftOut.toString(), "trmnl: url" in m.leftOut)
    }

    @Test fun secretsAreAbsentFromTheExport() {
        val bytes = export(phone(), mapOf(w1 to db().also(::fill), w2 to db()))
        val text = StringBuilder()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z -> while (z.nextEntry != null) text.append(z.readBytes().decodeToString()) }
        for (s in secrets) assertFalse("$s is in the export", text.contains(s))
        assertTrue(text.contains("homeassistant.local"))
    }

    @Test fun anImportTakesNoSecretAndKeepsTheOnesThisPhoneHas() {
        val here = Mem(linkedMapOf("plugin.home_assistant_mqtt.ha.token" to jwt))
        val crafted = readOk(export(Mem(), emptyMap())).copy(settings = mapOf(
            "plugin.home_assistant_mqtt.ha.token" to "eyJx.eyJy.zzz", "plugin.jsruntime.x.approved" to "net", "units_miles" to "true",
        ))
        AppDataTransfer.apply(crafted, emptyMap(), here) { error("no history") }
        assertEquals(jwt, here.get("plugin.home_assistant_mqtt.ha.token"))
        assertNull(here.get("plugin.jsruntime.x.approved"))
        assertEquals("net", here.get("plugin.jsruntime.x.restored_approved"))
        assertEquals("true", here.get("units_miles"))
    }

    @Test fun mergeKeepsWhatIsThereReplaceDropsIt() {
        val bytes = export(phone(), mapOf(w1 to db().also(::fill), w2 to db()))
        val content = readOk(bytes)
        val merged = db().also { it.dao().putDay(DayRow("2026-01-01", steps = 9)) }
        val replaced = db().also { it.dao().putDay(DayRow("2026-01-01", steps = 9)) }
        AppDataTransfer.apply(content, mapOf(w1 to ImportMode.MERGE, w2 to ImportMode.REPLACE), Mem()) { if (it == w1) merged.dao() else replaced.dao() }
        assertEquals(listOf("2026-01-01", "2026-11-20", "2026-11-21"), merged.dao().allDays().map { it.date })
        assertEquals(emptyList<String>(), replaced.dao().allDays().map { it.date })
    }

    /**
     * The phone has the watch linked again (a new install: a new random address, so a new id) and then restores the
     * backup made with the watch at its old address: one watch, with the backup's history and values on the live link.
     */
    @Test fun aRestoreOntoThePhoneWithTheSameWatchLinkedGivesOneWatchWithItsHistory() {
        val old = "AA:BB:CC:DD:06:3D"
        val oldId = "gshock-aabbcc010203"      // decided at an earlier pairing, kept when it was paired again
        val oldOwn = "gshock-aabbccdd063d"     // what the old address wrote under its own id before that
        val live = "11:22:33:44:EA:86"
        val liveId = "gshock-11223344ea86"
        val here = Mem(linkedMapOf(
            "DeviceAddresses" to live, "LastDeviceAddress" to live, "DeviceName_$live" to "CASIO GBX-H5600",
            "watch.id.11223344EA86" to liveId, "battery@$liveId" to "83",
        ))
        val file = mapOf(
            "DeviceAddresses" to old, "LastDeviceAddress" to old, "DeviceName_$old" to "CASIO GBX-H5600",
            "WatchAlias_$old" to "Desk", "KeepConnected_$old" to "true",
            "watch.id.AABBCCDD063D" to oldId, "watch.id.AABBCC010203" to oldId, "watch.removed.AABBCC010203" to "1\tCASIO GBX-H5600",
            "battery@$oldId" to "80", "night_read@$oldId" to "x", "$oldId/wake_up.on" to "true", "lastTimeSync_$oldId" to "5",
            "per_watch_owner" to oldId, "units_miles" to "false",
        )
        val content = AppDataContent(
            ArchiveManifest(AppDataArchive.FORMAT, "0.1.99", 1L, emptyList(), file.size, 0, emptyList()), file,
            mapOf(
                oldId to HistorySnapshot(days = listOf(DayRow("2026-11-20", steps = 6420), DayRow("2026-11-21", steps = 7000))),
                oldOwn to HistorySnapshot(days = listOf(DayRow("2026-11-19", steps = 12))),
                old to HistorySnapshot(days = listOf(DayRow("2026-11-18", steps = 5))),
            ),
        )
        val liveDb = db().also { it.dao().putDay(DayRow("2026-12-10", steps = 300)) }
        val asked = HashSet<String>()

        val joined = AppDataTransfer.apply(content, emptyMap(), here) { asked += it; liveDb.dao() }

        // Every history of the file went to the live watch, its own day kept.
        assertEquals(setOf(liveId), asked)
        assertEquals(listOf("2026-11-18", "2026-11-19", "2026-11-20", "2026-11-21", "2026-12-10"), liveDb.dao().allDays().map { it.date })
        assertEquals(setOf(oldId, oldOwn, old), joined.keys)
        // One watch in the list, the live one; the old address names no watch.
        assertEquals(live, here.get("DeviceAddresses"))
        assertEquals("11:22:33:44:EA:86", here.get("LastDeviceAddress"))
        assertEquals(liveId, here.get("watch.id.11223344EA86"))
        assertNull(here.get("watch.id.AABBCCDD063D"))
        assertTrue(here.keys().none { "watch.removed." in it })
        // The values of the watch and of its address are the live watch's now.
        assertEquals("Desk", here.get("WatchAlias_$live"))
        assertEquals("true", here.get("KeepConnected_$live"))
        assertEquals("x", here.get("night_read@$liveId"))
        assertEquals("true", here.get("$liveId/wake_up.on"))
        assertEquals("5", here.get("lastTimeSync_$liveId"))
        assertEquals(liveId, here.get("per_watch_owner"))
        assertEquals("false", here.get("units_miles"))
        assertTrue(here.keys().toString(), here.keys().none { oldId in it || oldOwn in it || "AABBCCDD063D" in it || old in it })
    }

    /**
     * Restore before linking: a fresh phone restores the backup, then pairs the watch under its new address. The
     * backup's watch is marked restored (not linked here), the pairing joins it without asking, and the new address
     * takes its id: one watch, with the backup's history.
     */
    @Test fun aRestoreBeforeTheFirstPairingGivesOneWatchWithItsHistory() {
        val old = "AA:BB:CC:DD:06:3D"
        val oldId = "gshock-aabbccdd063d"
        val new = "11:22:33:44:EA:86"
        val file = mapOf("DeviceAddresses" to old, "DeviceName_$old" to "CASIO GBX-H5600", "watch.id.AABBCCDD063D" to oldId, "WatchAlias_$old" to "Desk")
        val content = AppDataContent(ArchiveManifest(AppDataArchive.FORMAT, "0.1.99", 1L, emptyList(), file.size, 0, emptyList()), file,
            mapOf(oldId to HistorySnapshot(days = listOf(DayRow("2026-11-28", steps = 6420), DayRow("2026-12-10", steps = 7000)))))
        val fresh = Mem()
        val dbs = HashMap<String, HistoryDb>()
        val historyOf = { id: String -> dbs.getOrPut(id) { db() }.dao() }

        assertTrue(AppDataTransfer.apply(content, emptyMap(), fresh, now = 5L, historyOf = historyOf).isEmpty())
        assertTrue(io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(fresh, old))
        assertFalse(io.github.excusemi.pulsesquared.backup.ExportRules.split(fresh.map).first.keys.any { it.startsWith("watch.restored.") })

        // The first pairing: the restored card is the one candidate; it has no link on this phone, so it is joined.
        val cards = listOf(io.github.excusemi.pulsesquared.ui.devices.DeviceItem("Desk", old, isLastUsed = false, modelName = "CASIO GBX-H5600", watchKey = oldId))
        val candidates = io.github.excusemi.pulsesquared.ui.devices.DevicesModel.rePairCandidates(new, "CASIO GBX-H5600", cards)
        val joined = io.github.excusemi.pulsesquared.ui.devices.DevicesModel.restoredMatch(candidates, associated = listOf(new)) {
            io.github.excusemi.pulsesquared.watch.RestoredWatches.isRestored(fresh, it)
        }
        assertEquals(old, joined?.address)
        val identity = io.github.excusemi.pulsesquared.watch.WatchIdentity(fresh)
        assertEquals(oldId, identity.sameWatch(new, old).id)
        assertEquals(oldId, identity.of(new))
        // The history the live watch reads from is the backup's; no second history was made.
        assertEquals(listOf("2026-11-28", "2026-12-10"), historyOf(identity.of(new)).allDays().map { it.date })
        assertEquals(setOf(oldId), dbs.keys)
    }

    @Test fun aRestoreOntoALinkedWatchMarksNothing() {
        val here = Mem(linkedMapOf("DeviceAddresses" to "11:22:33:44:EA:86", "DeviceName_11:22:33:44:EA:86" to "CASIO GBX-H5600"))
        val file = mapOf("DeviceAddresses" to "AA:BB:CC:DD:06:3D", "DeviceName_AA:BB:CC:DD:06:3D" to "CASIO GBX-H5600")
        AppDataTransfer.apply(AppDataContent(ArchiveManifest(AppDataArchive.FORMAT, "0.1.99", 1L, emptyList(), 2, 0, emptyList()), file, emptyMap()), emptyMap(), here) { error("no history") }
        assertTrue(here.keys().none { it.startsWith("watch.restored.") })
    }

    @Test fun aRestoreWithAnotherModelLinkedKeepsItsOwnWatch() {
        val here = Mem(linkedMapOf("DeviceAddresses" to "11:22:33:44:55:66", "DeviceName_11:22:33:44:55:66" to "CASIO DW-H5600"))
        val file = mapOf("DeviceAddresses" to "AA:BB:CC:DD:EE:FF", "DeviceName_AA:BB:CC:DD:EE:FF" to "CASIO GBX-H5600")
        val r = AppDataTransfer.rehome(file, setOf(w1), here.map)
        assertTrue(r.ids.isEmpty() && r.addresses.isEmpty())
    }

    /** Review 01-01 data 1: a file whose watches are none of the watches here adds to the list, never takes its place. */
    @Test fun anImportWithNoWatchOfThisPhoneKeepsTheWatchesHere() {
        val mine = "11:22:33:44:55:66"
        val here = Mem(linkedMapOf("DeviceAddresses" to mine, "DeviceName_$mine" to "CASIO DW-H5600"))
        val from = Mem(linkedMapOf("DeviceAddresses" to "AA:BB:CC:DD:EE:FF", "DeviceName_AA:BB:CC:DD:EE:FF" to "CASIO GBX-H5600", "units_miles" to "true"))
        AppDataTransfer.apply(readOk(export(from, emptyMap())), emptyMap(), here, now = 5L) { error("no history") }
        assertEquals(listOf(mine, "AA:BB:CC:DD:EE:FF"), here.map.getValue("DeviceAddresses").split(","))
        assertEquals("true", here.map["units_miles"])
        // The same watch at the same address, in a file from before a second watch was paired here.
        val two = Mem(linkedMapOf("DeviceAddresses" to "AA:BB:CC:DD:EE:FF,$mine"))
        AppDataTransfer.apply(readOk(export(Mem(linkedMapOf("DeviceAddresses" to "AA:BB:CC:DD:EE:FF")), emptyMap())), emptyMap(), two, now = 5L) { error("no history") }
        assertEquals(listOf("AA:BB:CC:DD:EE:FF", mine), two.map.getValue("DeviceAddresses").split(","))
    }

    /** Review 01-01 data 2: a merge of a file made earlier that day does not lower an hour's energy. */
    @Test fun aMergeOfAnOlderFileDoesNotLowerAnHoursEnergy() {
        val dao = db().dao()
        dao.putHour(HourRow("2026-11-20", 9, steps = 800, kcal = 120))
        dao.restore(io.github.excusemi.pulsesquared.history.HistorySnapshot(hours = listOf(HourRow("2026-11-20", 9, steps = 500, kcal = 80), HourRow("2026-11-20", 10, kcal = 60))), replace = false)
        assertEquals(listOf(120, 60), dao.allHours().map { it.kcal })
        dao.restore(io.github.excusemi.pulsesquared.history.HistorySnapshot(hours = listOf(HourRow("2026-11-20", 9, kcal = 80))), replace = true)
        assertEquals("a replace takes the file's", listOf(80), dao.allHours().map { it.kcal })
    }

    /** A file no password opened brings other code for a plugin that is on here: the plugin is off and not approved after it. */
    @Test fun anImportThatChangesAPluginsCodeLeavesItOffAndNotApproved() {
        fun here() = Mem(linkedMapOf("plugin.jsruntime.ids" to "hello", "plugin.jsruntime.hello.files" to """{"manifest.json":"{}","index.js":"log('mine')"}""",
            "plugin.jsruntime.hello.on" to "yes", "plugin.jsruntime.hello.approved" to "net read:HEALTH",
            "plugin.jsruntime.github.repos" to """[{"repo":"example/mine","branch":"main","trusted":true}]"""))
        val changed = here()
        val file = Mem(linkedMapOf("plugin.jsruntime.ids" to "hello", "plugin.jsruntime.hello.files" to """{"manifest.json":"{}","index.js":"log('hi')"}""",
            "plugin.jsruntime.hello.on" to "yes", "plugin.jsruntime.hello.approved" to "net",
            "plugin.jsruntime.github.repos" to """[{"repo":"example/mine","branch":"main","trusted":true},{"repo":"example/other","branch":"main","trusted":true}]"""))
        AppDataTransfer.apply(readOk(export(file, emptyMap())), emptyMap(), changed) { error("no history") }
        assertTrue(changed.get("plugin.jsruntime.hello.files")!!.contains("log('hi')"))
        assertNull(changed.get("plugin.jsruntime.hello.on"))
        assertNull(changed.get("plugin.jsruntime.hello.approved"))
        assertEquals("the backup's state waits aside for the runtime", "yes", changed.get("plugin.jsruntime.hello.restored_on"))
        // A repository is trusted only where this phone trusted it.
        val repos = com.google.gson.JsonParser.parseString(changed.get("plugin.jsruntime.github.repos")).asJsonArray.map { it.asJsonObject }
        assertEquals(listOf("example/mine" to true, "example/other" to false), repos.map { it.get("repo").asString to it.get("trusted").asBoolean })
        // The same code: the plugin goes on as it was.
        val same = here()
        AppDataTransfer.apply(readOk(export(here(), emptyMap())), emptyMap(), same) { error("no history") }
        assertEquals("yes", same.get("plugin.jsruntime.hello.on"))
        assertEquals("net read:HEALTH", same.get("plugin.jsruntime.hello.approved"))
    }

    /** A file no password opened that names another server: the token kept here for the old one goes, the same address keeps it. */
    @Test fun anImportThatChangesAServersAddressDoesNotKeepItsToken() {
        fun here() = Mem(linkedMapOf("plugin.home_assistant_mqtt.ha.url" to "http://homeassistant.local:8123", "plugin.home_assistant_mqtt.ha.token" to jwt,
            "plugin.home_assistant_mqtt.broker.host" to "broker.local", "plugin.home_assistant_mqtt.broker.password" to "hunter2"))
        val same = here()
        AppDataTransfer.apply(readOk(export(here(), emptyMap())), emptyMap(), same) { error("no history") }
        assertEquals(jwt, same.get("plugin.home_assistant_mqtt.ha.token"))
        assertEquals("hunter2", same.get("plugin.home_assistant_mqtt.broker.password"))
        val moved = here()
        val file = Mem(linkedMapOf("plugin.home_assistant_mqtt.ha.url" to "https://other.example.org", "plugin.home_assistant_mqtt.broker.host" to "other.example.org"))
        AppDataTransfer.apply(readOk(export(file, emptyMap())), emptyMap(), moved) { error("no history") }
        assertEquals("https://other.example.org", moved.get("plugin.home_assistant_mqtt.ha.url"))
        assertNull(moved.get("plugin.home_assistant_mqtt.ha.token"))
        assertNull(moved.get("plugin.home_assistant_mqtt.broker.password"))
    }

    @Test fun aNewerFormatIsRefused() {
        val bytes = zip("manifest.json" to """{"format":${AppDataArchive.FORMAT + 1},"app":"9.0","createdAt":1,"watches":[],"settings":0,"jsPlugins":0,"leftOut":[]}""",
            "settings.json" to """{"units_miles":"true"}""")
        assertEquals(ArchiveRead.Newer(AppDataArchive.FORMAT + 1), AppDataArchive.read(ByteArrayInputStream(bytes)))
    }

    /** A file with far more parts than the app ever writes is refused, not read into memory. */
    @Test fun aFileWithTooManyPartsIsRefused() {
        // A file as the app writes it, with parts added.
        val own = java.util.zip.ZipInputStream(ByteArrayInputStream(export(Mem(linkedMapOf("units_miles" to "true")), emptyMap()))).use { z ->
            generateSequence { z.nextEntry }.map { it.name to z.readBytes().toString(Charsets.UTF_8) }.toList()
        }
        fun file(n: Int) = zip(*(own + (1..n - own.size).map { "extra/$it.json" to "{}" }).toTypedArray())
        assertTrue(AppDataArchive.read(ByteArrayInputStream(file(AppDataArchive.MAX_ENTRIES))) is ArchiveRead.Ok)
        assertEquals(ArchiveRead.NotOurs, AppDataArchive.read(ByteArrayInputStream(file(AppDataArchive.MAX_ENTRIES + 1))))
    }

    /** A manifest written by hand, without the parts a newer app adds, reads as a file: it does not end the app. */
    @Test fun aManifestWithoutTheLaterPartsStillReads() {
        val bytes = zip("manifest.json" to """{"format":${AppDataArchive.FORMAT},"createdAt":1,"watches":[],"settings":1,"jsPlugins":0}""",
            "settings.json" to """{"units_miles":"true"}""")
        val content = readOk(bytes)
        assertEquals("true", content.settings["units_miles"])
        assertTrue(content.manifest.leftOut.isEmpty() && content.manifest.secretPrefs.isEmpty())
    }

    @Test fun anotherFileIsRefused() {
        assertEquals(ArchiveRead.NotOurs, AppDataArchive.read(ByteArrayInputStream("not a zip".toByteArray())))
        assertEquals(ArchiveRead.NotOurs, AppDataArchive.read(ByteArrayInputStream(zip("settings.json" to "{}"))))
        assertEquals(ArchiveRead.NotOurs, AppDataArchive.read(ByteArrayInputStream(zip("manifest.json" to "{broken"))))
    }

    @Test fun secretRules() {
        assertTrue(ExportRules.isSecret("plugin.x.mqtt_password", "a"))
        assertTrue(ExportRules.isSecret("plugin.x.hook", "https://example.com/hook/abc"))
        assertTrue(ExportRules.isSecret("plugin.x.hook", "https://user:pw@example.com"))
        assertTrue(ExportRules.isSecret("plugin.x.hook", "https://example.com/?k=1"))
        assertFalse(ExportRules.isSecret("plugin.x.host", "https://example.com/"))
        assertFalse(ExportRules.isSecret("plugin.x.host", "broker.local"))
        assertFalse(ExportRules.isSecret("watch.id.AABBCCDDEEFF", w1))
    }

    /** Settings whose values hold long ids, names or hashes: none of them a secret, each exported whole. */
    @Test fun structuredValuesWithIdsTopicsAndHashesAreExported() {
        val uuid = "3f2b8c1e-9a4d-4e6b-8f21-7c5d0a9e1b34"
        val sha = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
        val values = mapOf(
            "ntfy.subscriptions" to """[{"id":"n1","topic":"ps-garage-k3J9xQ2mZ7vT4bW8nR1yL6pH5sD0aF","server":"https://ntfy.sh","name":"Garage"}]""",
            "ntfy.subscriptions@2" to """[{"id":"$uuid","topic":"alerts","server":"https://ntfy.example.org"}]""",
            "plugin.jsruntime.hello.declined" to sha,
            "plugin.home_assistant_mqtt.dashboard.hash.gshock-aabbccdd063d" to sha,
            "routines" to """[{"id":"b3","when":{"waypoint":"$uuid"}}]""",
        )
        for ((k, v) in values) assertEquals(k, ExportRules.Verdict.EXPORT, ExportRules.verdict(k, v))
    }

    /** A secret stays out however it is wrapped: in a structured value, under a public-looking name, in a URL. */
    @Test fun secretsInsideStructuredValuesStillStayOut() {
        val values = mapOf(
            "routines" to """[{"id":"b3","url":"https://trmnl.com/api/custom_plugins/3f2b8c1e-9a4d-4e6b-8f21-7c5d0a9e1b34"}]""",
            "routines@2" to """[{"id":"b3","url":"http://ha.local:8123/api/webhook/k3J9xQ2mZ7vT4bW8nR1yL6pH5sD0aFgh"}]""",
            "routines@3" to """[{"id":"b3","header":"Bearer abcdefgh12345678"}]""",
            "plugin.x.cfg" to """{"note":"k3J9xQ2mZ7vT4bW8nR1yL6pH5sD0aFgh"}""",
            "plugin.x.cfg@2" to "k3J9xQ2mZ7vT4bW8nR1yL6pH5sD0aFgh",
            // A plugin's UUID can be its key: alone or in its own structured value it stays out.
            "plugin.x.device" to "3f2b8c1e-9a4d-4e6b-8f21-7c5d0a9e1b34",
            "plugin.x.cfg@3" to """{"device":"3f2b8c1e-9a4d-4e6b-8f21-7c5d0a9e1b34"}""",
            // A hash-like value under a key that does not say hash is a token like any other.
            "plugin.x.key2" to "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            "plugin.x.hash" to "not-hex-k3J9xQ2mZ7vT4bW8nR1yL6pH5sD0aFgh",
            "plugin.jsruntime.calendar.link.l1.secret_url" to "https://calendar.example.com/private/abc123/basic.ics",
        )
        for ((k, v) in values) assertEquals(k, ExportRules.Verdict.SECRET, ExportRules.verdict(k, v))
    }

    /** This phone's own moments and ids never travel: they also go when Android's restore cleans up. */
    @Test fun thePhoneOnlyKeysOfTheRestoreCleanupStayOutOfTheExport() {
        for (k in RestoreCleanup.PHONE_KEYS) assertEquals(k, ExportRules.Verdict.LEFT_OUT, ExportRules.verdict(k, "1"))
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()
}
