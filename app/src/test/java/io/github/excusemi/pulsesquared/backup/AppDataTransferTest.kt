package io.github.excusemi.pulsesquared.backup

import androidx.room.Room
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.HistoryBatch
import io.github.excusemi.pulsesquared.history.HistoryDb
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
        // A JS plugin comes back off and not approved; this phone's own state is not taken.
        assertNull(fresh.get("plugin.jsruntime.hello.on"))
        assertNull(fresh.get("plugin.jsruntime.hello.approved"))
        assertNull(fresh.get("update_status"))
    }

    @Test fun theJsPluginStoresComeAlongAsTheirFilesAndOnlyThose() {
        val big = "{\"days\":\"" + "x".repeat(3 * 1024 * 1024) + "\"}"
        val content = AppDataTransfer.collect(phone(), { db().dao() }, "0.1.99", 1L)
            .copy(pluginStores = mapOf("kcal.json" to big, "kcal@gshock-aabb.json" to "{}", "../evil.json" to "{}"))
        val back = readOk(ByteArrayOutputStream().also { AppDataArchive.write(it, content) }.toByteArray()).pluginStores
        assertEquals(setOf("kcal.json", "kcal@gshock-aabb.json"), back.keys)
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

    @Test fun aNewerFormatIsRefused() {
        val bytes = zip("manifest.json" to """{"format":${AppDataArchive.FORMAT + 1},"app":"9.0","createdAt":1,"watches":[],"settings":0,"jsPlugins":0,"leftOut":[]}""",
            "settings.json" to """{"units_miles":"true"}""")
        assertEquals(ArchiveRead.Newer(AppDataArchive.FORMAT + 1), AppDataArchive.read(ByteArrayInputStream(bytes)))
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

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()
}
