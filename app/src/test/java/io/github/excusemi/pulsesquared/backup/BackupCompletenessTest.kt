package io.github.excusemi.pulsesquared.backup

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.history.FoodDb
import io.github.excusemi.pulsesquared.history.FoodRow
import io.github.excusemi.pulsesquared.history.HistoryBatch
import io.github.excusemi.pulsesquared.history.HistoryDb
import io.github.excusemi.pulsesquared.history.HourRow
import io.github.excusemi.pulsesquared.history.HrSlotRow
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.RoutePointRow
import io.github.excusemi.pulsesquared.history.Spo2Row
import io.github.excusemi.pulsesquared.history.UploadSite
import io.github.excusemi.pulsesquared.history.WorkoutMapper
import io.github.excusemi.pulsesquared.history.WorkoutTestData
import io.github.excusemi.pulsesquared.history.WorkoutUploadMarks
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.ReadinessRow
import io.github.excusemi.pulsesquared.insights.WeekRow
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.messages.MessagesStore
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarStore
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailAccount
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailState
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailStore
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyState
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyStore
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySubscription
import io.github.excusemi.pulsesquared.providers.builtin.ntfy.PrefsKeyValueStore
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileStore
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import io.github.excusemi.pulsesquared.wakeup.WakeUpSettings
import io.github.excusemi.pulsesquared.wakeup.WakeUpStore
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.File
import java.util.TreeMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * A backup never misses data without saying so. Every store of [BackupInventory] gets data, Back-up maken writes its
 * file, the phone is wiped, Terugzetten reads the file: each stored item is the same again, or it is a line of
 * `src/test/resources/backup/left-out.txt` with its reason. An item that is neither fails by its name; so does a store
 * without data here, state in a place the inventory does not have, and a left-out line that no longer holds.
 */
@RunWith(RobolectricTestRunner::class)
class BackupCompletenessTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val locked: Context get() = app.createDeviceProtectedStorageContext()
    private fun kv() = AppStores.LocalKeyValueStore(app)

    private val address = "AA:BB:CC:DD:06:3D"
    private val watch = "gshock-aabbccdd063d"
    private val work = Place("area:878f16e8-06a7-400d-8806-17677a7b20de", "Work", 51.20, 4.40, 300)
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJhYmMifQ.c2lnbmF0dXJlLXNpZ25hdHVyZQ"

    @Before fun fresh() { closeDatabases(); noPluginListLook(); wipe() }

    /**
     * The plugin runtime the app started reads the list of official plugins from the network and writes its look when
     * the answer is in (kv/plugin.jsruntime.catalog.*, files/plugin_catalog): on an emptied phone that is state this
     * test did not put there. No look starts in this test, and one under way is over before the phone is emptied (the
     * background check waits its turn behind it).
     */
    private fun noPluginListLook() {
        JsRuntimePlugin.defaultCatalogFetch = null
        runBlocking { JsRuntimePlugin.checkInBackground(timeoutMs = 10 * 60_000L) }
    }
    @After fun done() = closeDatabases()

    // ---- The way through the backup. A backup of another kind (a full one with a password that carries the secrets)
    // gets its own test here with its own export and import and the same roundTrip, without the lines of category
    // "secret": those are then expected back.

    private fun backUp(file: File) { AppDataFiles.export(app, Uri.fromFile(file)) }

    private fun restore(file: File) {
        val content = (AppDataFiles.read(app, Uri.fromFile(file)) as ArchiveRead.Ok).content
        AppDataFiles.import(app, content, emptyMap())
    }

    @Test fun aBackupBringsEverythingBackExceptWhatLeftOutSays() = roundTrip(::backUp, ::restore) { true }

    private val password = "correct horse".toCharArray()

    private fun fullBackUp(file: File) { AppDataFiles.export(app, Uri.fromFile(file), password) }

    private fun fullRestore(file: File) {
        val locked = AppDataFiles.read(app, Uri.fromFile(file)) as ArchiveRead.Locked
        val content = (AppDataFiles.unlock(locked, password) as ArchiveRead.Ok).content
        AppDataFiles.import(app, content, emptyMap())
    }

    /** What a full backup carries besides the secrets: a JS plugin's switch and approvals as they were, the phone calendars shared. */
    private val fullCarries = setOf("kv/plugin.jsruntime.*.on", "kv/plugin.jsruntime.*.approved", "kv/plugin.jsruntime.calendar.phone.enabled")

    /** The full backup (sealed with a password) brings back every secret too: nothing to enter again. */
    @Test fun aFullBackupBringsBackTheSecretsToo() =
        roundTrip(::fullBackUp, ::fullRestore) { it.category != "secret" && it.pattern !in fullCarries }

    private fun roundTrip(export: (File) -> Unit, import: (File) -> Unit, staysBehind: (LeftOut) -> Boolean) {
        val leftOut = LeftOut.load().filter(staysBehind)
        seed()
        val before = snapshot()
        assertTrue("the test sees the preference files on disk", File(prefsDir(app), "wake_up.xml").isFile)

        val strangers = before.keys.filter { BackupInventory.of(it) == null }
        assertEquals("State in a place BackupInventory does not have: add the store there", emptyList<String>(), strangers)
        val empty = BackupInventory.stores.filter { s -> before.keys.none { BackupInventory.of(it) === s } }.map { it.id }
        assertEquals("Stores of BackupInventory without data in this test: fill them in seed()", emptyList<String>(), empty)

        val file = File.createTempFile("pulse-squared-backup", ".zip")
        try {
            offMain { export(file) }
            wipe()
            assertEquals("the wipe leaves nothing", emptyList<String>(), snapshot().keys.toList())
            offMain { import(file) }
        } finally {
            file.delete()
        }
        val after = snapshot()

        val lost = before.filter { (item, value) -> after[item] != value }.keys
        val silent = lost.filter { item -> leftOut.none { it.matches(item) } }
        assertEquals(
            "A backup and restore lost these without a reason. Carry them in the backup (backup/AppDataFiles.kt), or add a line " +
                "\"<item> <category>: <why>\" to src/test/resources/backup/left-out.txt",
            "", silent.joinToString("\n"),
        )
        // Something made again (a cache, a derived value) may happen to be the same; anything else that is the same came back.
        val back = before.keys.filter { it !in lost && leftOut.any { l -> l.matches(it) && l.category !in setOf("cache", "derived") } }
        assertEquals("left-out.txt says these stay behind, yet they came back: remove their lines", "", back.joinToString("\n"))
        val stale = leftOut.filter { l -> before.keys.none(l::matches) }.map { it.pattern }
        assertEquals("left-out.txt lines that match nothing this test stores: remove them, or store such an item in seed()", "", stale.joinToString("\n"))
    }

    // ---- Data in every store.

    private fun seed() {
        val s = kv()
        val watches = AppStores.watchStore(app)
        // The watch, app settings, plugin settings (plain, secret by name, secret by value), a JS plugin.
        s.putAll(mapOf(
            "DeviceAddresses" to address, "DeviceName_$address" to "CASIO GBX-H5600", "WatchAlias_$address" to "Orange",
            "watch.id.AABBCCDD063D" to watch, "LastDeviceName" to "CASIO GBX-H5600", "units_miles" to "false",
            io.github.excusemi.pulsesquared.widget.HomeWidgetWatch.KEY to watch,
            io.github.excusemi.pulsesquared.ui.today.TimelineFilter.KEY to "SLEEP=1,HEART=0,PLACES=1",
            "plugin.home_assistant_mqtt.ha.url" to "http://homeassistant.local:8123",
            "plugin.home_assistant_mqtt.ha.token" to jwt,
            "plugin.home_assistant_mqtt.broker.password" to "hunter2",
            "plugin.trmnl.url" to "https://trmnl.com/api/custom_plugins/11111111-2222-3333-4444-555555555555",
            "plugin.jsruntime.ids" to "hello",
            "plugin.jsruntime.hello.files" to """{"manifest.json":"{}","index.js":"log('hi')"}""",
            "plugin.jsruntime.hello.on" to "yes",
            "plugin.jsruntime.hello.approved" to "net",
            "plugin.jsruntime.hello.store" to """{"count":"3"}""",
            "plugin.jsruntime.hello.secret" to """{"pin":"pw-short-9"}""",
            // Fingerprints: an update the person declined, a Home Assistant dashboard the plugin made. No secrets.
            "plugin.jsruntime.hello.declined" to "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            "plugin.home_assistant_mqtt.dashboard.hash.$watch" to "2c26b46b68ffc68ff99b453c1d30413413422d706483bfa0f98a5e886266e7ae",
        ))
        // Per-watch values, a while-routine that names an area, a source's setup and its state.
        watches.put(watch, "today_layout", "steps,sleep,battery")
        watches.put(watch, "src.app:ntfy:n1", """{"on":true}""")
        watches.put(watch, "src.app:ntfy:n1.state", """{"held":[]}""")
        WhileStore(watches).save(watch, listOf(WhileRoutine(
            WhileRoutine.FACE, "Watch face", listOf("watch_face"),
            ValueRules(listOf(ValueRule(mapOf("watch_face" to "custom"), Rule(listOf(Condition.InArea(work.id))))), mapOf("watch_face" to "time_only")),
            on = true,
        )))
        // Every key and prefix the export rules name as this phone's own, and the ones Android's restore drops.
        s.putAll((exportRulesSet("PHONE_ONLY") + RestoreCleanup.PHONE_KEYS).associateWith { "1" })
        s.putAll(exportRulesList("PHONE_ONLY_PREFIXES").associate { "${it}probe" to "1" })

        // ntfy, Email, Messages: settings in the store, secrets in their own files.
        NtfyStore(s, PrefsKeyValueStore(app, NtfyRunner.SECRETS)).apply {
            saveSubscriptions(listOf(NtfySubscription("n1", "ps-garage-k3J9xQ2mZ7vT4bW8nR1yL6pH5sD0aF", name = "Garage", token = "tk_abcdefghijklmnop", user = "me", password = "pw1")))
            saveState("n1", NtfyState(lastId = "m1"))
        }
        EmailStore(s, PrefsKeyValueStore(app, EmailRunner.SECRETS)).apply {
            saveAccounts(listOf(EmailAccount("e1", name = "Mail", host = "imap.example.com", user = "me@example.com", password = "app-pw-1")))
            saveState("e1", EmailState(lastError = "none"))
        }
        MessagesStore(PrefsKeyValueStore(app, MessagesRunner.SECRETS)).apply {
            set(MessagesStore.TELEGRAM_TOKEN, "123456:AAbbCCdd"); set(MessagesStore.TALK_SERVER, "https://cloud.example.com")
            set(MessagesStore.TALK_USER, "me"); set(MessagesStore.TALK_PASSWORD, "pw2")
        }
        // Calendars: a private link (its address is a secret), the work mark, the phone calendars shared, a fetched body.
        CalendarStore(jsStorage(s), File(app.filesDir, "calendar")).apply {
            val link = add("Work", "https://calendar.example.com/private/abc123/basic.ics")
            setWork(setOf("link:${link.id}")); setEnabledPhone(setOf("7"))
            fetched(link.id, 1_764_000_000_000L, "BEGIN:VCALENDAR\nEND:VCALENDAR", null)
        }

        // Preference files. The exported ones: real settings, plus every key Back-up maken skips in them.
        WakeUpStore(app).apply { save(WakeUpSettings()); saveAlarms(listOf(WakeAlarm("a1", "Work"))) }
        prefs(app, "wake_up", "history" to "h", "mornings" to "m", "one_offs" to "o", "out_of_bed" to "b", "skips" to "s", "step_reads" to "r")
        prefs(app, "heart_zones", "method" to "PERCENT_MAX", "own_max" to 185, "targets" to "1:2", "birth" to "1990-01-02", "watch_max" to 180, "watch_rest" to 52, "live_hr" to true)
        prefs(app, "insights", "readiness" to true, "weekly" to true, "pattern" to "1", "weekly_pattern" to "2")
        prefs(app, "app_language", "tag" to "nl")
        prefs(app, "waypoints", "list" to """[{"name":"Car","lat":51.05,"lon":3.72,"at":1764000000000}]""")
        WorkoutUploadMarks.mark(app, UploadSite.STRAVA, listOf("$watch/1764000000000"))
        AppDataTransfer.EXPORT_PREFS.forEach { (name, skipped) -> prefs(app, name, *skipped.map { it to if (it in setOf("awake", "planned")) 1L else "x" }.toTypedArray()) }
        // The ones that stay.
        prefs(app, "notification_names", "com.example.chat" to "Ann\nBob")
        prefs(app, "notification_pause", "until" to 1_764_000_000_000L)
        prefs(app, "startup_line", "version" to "0.1.1")
        prefs(app, "location_provider_cache", "last" to "51.05,3.72,1700000000000,Europe/Brussels", "zone" to "Europe/Brussels,0", "gps_failed" to 1_764_000_000_000L)
        prefs(app, "wake_up_notice", "late" to true)
        prefs(app, "full_screen_watch", "allowed" to true)
        prefs(app, "plugin_exact_alarm", "at" to 1_764_000_000_000L)
        prefs(app, "remote_help_secrets", "wake_topic" to "ps-0123456789abcdef")
        prefs(app, "phone_finder", "alarm_volume_before" to 3)
        prefs(app, "watch_reset", "case@watch1" to "{}", "alerts@watch1" to "0100FF7F")
        prefs(app, "routines_ui", "collapsed" to "watch")
        prefs(app, "platform_sensing", "watched" to setOf(work.id))
        prefs(locked, "wake_up_boot", "next" to "1764000000000|a1", "log_lines" to "line", "rang" to 1_764_000_000_000L)

        // Files.
        PhonePlaces.of(app).restore(listOf(Place(PhonePlaces.HOME_ID, "Home", 51.05, 3.72, 150), work))
        file(app.noBackupFilesDir, "install.marker", "1")
        file(app.noBackupFilesDir, "health_connect.watch1", "seal")
        file(app.noBackupFilesDir, "lifelog/1@AA%3ABB%3ACC%3ADD%3AEE%3A01.early", "blocks")
        file(app.noBackupFilesDir, "androidx.work.workdb", "sqlite")
        file(app.filesDir, "plugin_storage/hello.json", """{"count":"3"}""")
        file(app.filesDir, "plugin_storage/hello@$watch.json", """{"count":"4"}""")
        file(app.filesDir, "plugin_storage/hello.shared.json", """{"count":"5"}""")
        file(app.filesDir, "plugin_ui/hello.json", "{}")
        file(app.filesDir, "plugin_catalog/official.json", "{}")
        file(app.filesDir, "plugin_calendars/js_hello.shifts.json", """{"name":"Shifts","events":[]}""")
        file(app.filesDir, "transfer.marker", "1")
        file(app.filesDir, "crash/lines.txt", "a crash")
        file(app.filesDir, "routines.json", """{"v":1,"routines":[{"id":"r1","on":false,"watch":"all","trigger":{"key":"app:watch/button"},"steps":[]}]}""")
        file(app.filesDir, "events/events.jsonl", "{}")
        file(app.filesDir, "events/context.json", "{}")
        file(app.filesDir, "definitions/official/watch-families.json", "{}")
        file(app.filesDir, "definitions/user/watch-families.json", "{}")
        file(app.filesDir, "health-log/1.log", "a line")
        file(app.filesDir, "applog/1.log", "a line")
        file(app.filesDir, "watchdata/watch-data.jsonl", "{}")
        file(app.filesDir, "updates/update.apk", "apk")
        file(app.filesDir, "Download/Pulse Squared/Strava/run.fit", "fit")
        app.getExternalFilesDir(null)?.let { file(it, "Download/Pulse Squared/Strava/run.fit", "fit") }
        file(app.cacheDir, "health-log-share/app-log.zip", "zip")
        file(app.cacheDir, "osmdroid/tiles/1.png", "png")

        // Databases: Room refuses the main thread.
        offMain {
            HistoryDb.forWatch(app, watch).dao().apply {
                upsert(HistoryBatch(
                    days = listOf(DayRow("2026-11-20", steps = 6420, hrRest = 54)),
                    hours = listOf(HourRow("2026-11-20", 9, steps = 800, hr = 71)),
                    nights = listOf(NightRow("2026-11-21", score = 54, totalMin = 388, breathing = 14.3f, stages = "2026-11-21T01:00,deep")),
                    hrSlots = listOf(HrSlotRow("2026-11-20", 540, 72)),
                    spo2 = listOf(Spo2Row("2026-11-20T03:00", "2026-11-20", 97)),
                    minutes = listOf(io.github.excusemi.pulsesquared.history.DayMinutes.Code("2026-11-20", 540, 0x10)),
                ))
                upsert(WorkoutMapper.map(WorkoutTestData.session(), 5L))
                putRoutePoints(listOf(RoutePointRow(1_764_000_000_000L, 1_764_000_000_000L, 51.05, 3.72, 5f)))
            }
            FoodDb.get(app).dao().putAll(listOf(FoodRow("f1", 1_764_000_000_000L, "2026-11-24", 250.0, name = "Soup", plugin = "kcal", watch = watch)))
            InsightsDb.get(app).dao().apply { putReadiness(ReadinessRow("2026-11-21", score = 70, asleepMin = 400)); putWeek(WeekRow("2026-11-16", "SLEEP:-40:3,4")) }
        }
    }

    /** The JS runtime's own storage, as the plugin host gives it: its keys under `plugin.jsruntime.`. */
    private fun jsStorage(s: KeyValueStore) = object : PluginStorage {
        private val p = "plugin.jsruntime."
        override fun get(key: String) = s.get(p + key)
        override fun put(key: String, value: String) = s.put(p + key, value)
        override fun delete(key: String) = s.delete(p + key)
        override fun putAll(values: Map<String, String?>) = s.putAll(values.mapKeys { p + it.key })
        override fun keys() = s.keys().filter { it.startsWith(p) }.map { it.removePrefix(p) }.toSet()
    }

    @Suppress("UNCHECKED_CAST")
    private fun exportRulesSet(name: String): Set<String> = exportRulesField(name) as Set<String>

    @Suppress("UNCHECKED_CAST")
    private fun exportRulesList(name: String): List<String> = exportRulesField(name) as List<String>

    /** The export rules' own lists, so a key added there is stored here without anyone remembering to. */
    private fun exportRulesField(name: String): Any = runCatching {
        ExportRules::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ExportRules)!!
    }.getOrElse { error("ExportRules.$name is gone: take the keys it left out from where they are now") }

    private fun prefs(c: Context, name: String, vararg values: Pair<String, Any>) {
        val e = c.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        for ((k, v) in values) when (v) {
            is String -> e.putString(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Boolean -> e.putBoolean(k, v)
            is Float -> e.putFloat(k, v)
            is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
            else -> error("no preference type for $k")
        }
        e.commit()
    }

    private fun file(dir: File, path: String, text: String) { File(dir, path).apply { parentFile!!.mkdirs(); writeText(text) } }

    // ---- What is on the phone: every item of every store, by its name.

    private fun snapshot(): Map<String, String> {
        shadowOf(Looper.getMainLooper()).idle()
        val out = TreeMap<String, String>()
        val store = LocalDataStorage.toJsonObject(app)
        store.keys().forEach { out["kv/$it"] = store.getString(it) }

        // Where a test phone keeps both kinds of preference files in one folder, a locked one is told by the inventory.
        val same = prefsDir(locked).canonicalPath == prefsDir(app).canonicalPath
        fun isLocked(name: String) = BackupInventory.of("locked-prefs/$name/") != null
        for (name in prefsNames(app)) if (!same || !isLocked(name)) {
            app.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (k, v) -> out["prefs/$name/$k"] = show(v) }
        }
        for (name in prefsNames(locked)) if (!same || isLocked(name)) {
            locked.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (k, v) -> out["locked-prefs/$name/$k"] = show(v) }
        }

        for ((id, dir) in folders()) dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val path = f.relativeTo(dir).path
            // Not state: the settings store's file (its keys are read above) and Room's lock file of an open database.
            if (!(id == "files/" && path.startsWith("datastore/")) && !(id == "cache/" && path.endsWith(".db.lck"))) out[id + path] = f.readText()
        }

        closeDatabases()
        val history = kv().keys().filter { it.startsWith("history.db@") }.map { it.removePrefix("history.db@") }
            .mapNotNull { w -> AppStores.watchStore(app).get(w, "history.db")?.value?.let { it to w } }.toMap()
        for (name in databases()) raw(name) { db ->
            val logical = history[name]?.let { "history@$it" } ?: name
            // An empty feed of the routines is no data: the app's start writes it in the background, at any moment of this test.
            for (table in tables(db)) rows(db, table).filterNot { name == "routine_state.db" && table == "feed" && it.endsWith("json=[]") }.takeIf { it.isNotEmpty() }?.let { out["db/$logical/$table"] = it.joinToString("\n") }
        }
        return out
    }

    private fun show(v: Any?): String = if (v is Set<*>) v.map { it.toString() }.sorted().toString() else "${v?.javaClass?.simpleName}:$v"

    private fun folders() = listOfNotNull("files/" to app.filesDir, "no_backup/" to app.noBackupFilesDir, "cache/" to app.cacheDir,
        app.getExternalFilesDir(null)?.let { "external/" to it })

    private fun prefsDir(c: Context) = File(c.dataDir, "shared_prefs")

    /** The preference files on disk, and the inventory's (one written with apply may not be on disk yet). */
    private fun prefsNames(c: Context): Set<String> {
        val kind = if (c === app) "prefs/" else "locked-prefs/"
        val listed = BackupInventory.stores.filter { it.id.startsWith(kind) }.map { it.id.removePrefix(kind).trimEnd('/') }
        return (prefsDir(c).listFiles().orEmpty().filter { it.extension == "xml" }.map { it.nameWithoutExtension } + listed).toSortedSet()
    }

    private fun databases() = app.databaseList().filter { n -> listOf("-wal", "-shm", "-journal").none { n.endsWith(it) } }.sorted()

    private fun <T> raw(name: String, use: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(app.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use(use)

    private fun tables(db: SQLiteDatabase): List<String> = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", null).use { c ->
        generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
    }.filter { it != "android_metadata" && it != "room_master_table" && !it.startsWith("sqlite_") }

    private fun rows(db: SQLiteDatabase, table: String): List<String> = db.rawQuery("SELECT * FROM `$table`", null).use { c ->
        fun cell(i: Int) = if (c.getType(i) == Cursor.FIELD_TYPE_BLOB) c.getBlob(i).joinToString("") { "%02x".format(it) } else c.getString(i)
        generateSequence { if (c.moveToNext()) (0 until c.columnCount).joinToString(", ") { "${c.getColumnName(it)}=${cell(it)}" } else null }.toList()
    }.sorted()

    // ---- A phone with nothing on it.

    private fun wipe() {
        closeDatabases()
        for (name in databases()) raw(name) { db -> tables(db).forEach { db.execSQL("DELETE FROM `$it`") } }
        for ((id, dir) in folders()) dir.listFiles().orEmpty().filter { !(id == "files/" && it.name == "datastore") }.forEach { it.deleteRecursively() }
        for (c in listOf(app, locked)) prefsNames(c).forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        kv().let { s -> s.putAll(s.keys().associateWith { null }) }
        WorkoutUploadMarks.reload(app)
    }

    /**
     * The databases the app holds open are closed and forgotten, so the files can be read and emptied here and the app
     * opens them again in this test's folder (a test process keeps what an earlier test opened).
     */
    private fun closeDatabases() {
        for (c in listOf(FoodDb::class.java, InsightsDb::class.java)) c.getDeclaredField("instance").apply { isAccessible = true }.let { f ->
            (f.get(null) as? RoomDatabase)?.close()
            f.set(null, null)
        }
        @Suppress("UNCHECKED_CAST")
        val open = HistoryDb::class.java.getDeclaredField("instances").apply { isAccessible = true }.get(null) as MutableMap<String, HistoryDb>
        open.values.forEach { it.close() }
        open.clear()
    }

    private fun <T> offMain(block: () -> T): T {
        val thread = Executors.newSingleThreadExecutor()
        try {
            return thread.submit<T>(block).get(120, TimeUnit.SECONDS)
        } finally {
            thread.shutdown()
        }
    }
}
