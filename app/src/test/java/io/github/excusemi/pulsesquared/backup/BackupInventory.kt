package io.github.excusemi.pulsesquared.backup

import java.io.File

/**
 * Every place the app keeps state on the phone. [BackupCompletenessTest] fills each one, makes a backup, wipes the
 * phone and restores: what does not come back must be a line of `src/test/resources/backup/left-out.txt`.
 *
 * An item of a store is named `<store id><key, file or table>`:
 * - `kv/<key>`: the settings store (DataStore file files/datastore/CASIO_GOOGLE_SYNC_STORAGE), per-watch keys as `<name>@<watch>`
 * - `prefs/<file>/<key>`: a SharedPreferences file; `locked-prefs/` for the device-protected ones
 * - `files/`, `no_backup/`, `cache/`, `external/`: a file under filesDir, noBackupFilesDir, cacheDir, getExternalFilesDir
 * - `db/<database>/<table>`: a Room table; a watch's history is `db/history@<watch>/<table>`
 *
 * A new store goes here, gets data in [BackupCompletenessTest] and then either travels in the backup or gets a line
 * with its reason in left-out.txt. [SourceScan] finds the stores the sources name and fails for one that is not here.
 */
internal object BackupInventory {
    /** [scanned] false: the sources do not name it in a way [SourceScan] reads (a library's file, a folder next to another). */
    class Store(val id: String, val what: String, val scanned: Boolean = true)

    const val KV = "kv/"
    const val KV_FILE = "CASIO_GOOGLE_SYNC_STORAGE"
    const val HISTORY = "db/history@"

    val stores: List<Store> = listOf(
        Store(KV, "the settings store: settings, watch ids and names, per-watch values, routines, plugin settings, JS plugins"),

        Store("prefs/wake_up/", "wake-up alarms, their settings and records, the running alarm's state"),
        Store("prefs/heart_zones/", "heart rate zones: method, own maximum, targets, profile facts"),
        Store("prefs/insights/", "readiness and weekly insight switches and patterns, their log marks"),
        Store("prefs/app_language/", "the app's language"),
        Store("prefs/waypoints/", "waypoints saved with the watch button"),
        Store("prefs/workout_uploads/", "which workouts were saved for Strava or Garmin"),
        Store("prefs/notification_names/", "names seen in phone notifications"),
        Store("prefs/notification_pause/", "notifications paused until"),
        Store("prefs/startup_line/", "the app version of the last start"),
        Store("prefs/location_provider_cache/", "the last phone position"),
        Store("prefs/wake_up_notice/", "a late alarm to tell about"),
        Store("prefs/full_screen_watch/", "whether full-screen alarms were allowed at the last look"),
        Store("prefs/plugin_exact_alarm/", "the plugins' next exact alarm"),
        Store("prefs/plugin_secrets/", "the plugins' tokens and passwords, private calendar links (the settings store's secret half)"),
        Store("prefs/ntfy_secrets/", "ntfy tokens, users and passwords"),
        Store("prefs/email_secrets/", "Email users and app passwords"),
        Store("prefs/message_secrets/", "the Messages accounts: Telegram bot token, Nextcloud Talk server, user, password"),
        Store("prefs/remote_help_secrets/", "Remote help's wake topic (testing build)"),
        Store("prefs/phone_finder/", "Find phone: the alarm volume before a ring, while it rings"),
        Store("prefs/watch_reset/", "a watch's settings of before a reset, until the question is answered; its choices per alert"),
        Store("prefs/routines_ui/", "Which routine groups are closed"),
        Store("prefs/platform_sensing/", "the areas the platform watches (foss build)"),
        Store("locked-prefs/wake_up_boot/", "the next alarm's copy for a locked phone after a restart"),

        Store("files/transfer.marker", "tells the next phone that a copy came straight from this one"),
        Store("files/routines.json", "the routines"),
        Store("files/plugin_storage/", "the JS plugins' stores, one file per plugin, per watch and shared"),
        Store("files/plugin_ui/", "the blocks JS plugins show", scanned = false),
        Store("files/plugin_catalog/", "the cached list of official plugins", scanned = false),
        Store("files/plugin_calendars/", "calendars plugins published"),
        Store("files/calendar/", "the last body fetched of each calendar link"),
        Store("files/crash/", "the crash log"),
        Store("files/events/", "the event store and its context"),
        Store("files/definitions/", "watch definitions: the downloaded official file, a user file"),
        Store("files/health-log/", "the health log files to share"),
        Store("files/applog/", "the App log (testing build)"),
        Store("files/watchdata/", "the watch data kept while it is shared (testing build)"),
        Store("files/updates/", "a downloaded update"),
        Store("files/Download/", "workout files saved for upload, when the phone has no external files folder"),
        Store("external/", "workout files saved for upload", scanned = false),

        Store("no_backup/phone_places.json", "Home and the areas"),
        Store("no_backup/install.marker", "the mark that this install is not a restored one"),
        Store("no_backup/health_connect.", "per watch: the mark that this phone itself wrote the list of what is in its Health Connect"),
        Store("no_backup/lifelog/", "LifeLog blocks the watch sent that are not in the history yet"),
        Store("no_backup/androidx.work.workdb", "WorkManager's scheduled work (library)", scanned = false),

        Store("cache/health-log-share/", "files made for a share sheet"),
        Store("cache/osmdroid/", "map tiles"),

        Store(HISTORY, "each watch's history: days, hours, nights, heart rate, SpO2, workouts, routes"),
        Store("db/food.db/", "food entries plugins wrote"),
        Store("db/insights.db/", "readiness per morning and insights per week"),
    )

    fun of(item: String): Store? = stores.firstOrNull { item == it.id || item.startsWith(it.id) }
}

/** One line of left-out.txt: `<item pattern> <category>: <reason>`; `*` in the pattern stands for any text. */
internal class LeftOut(val pattern: String, val reason: String) {
    private val regex = Regex(pattern.split('*').joinToString(".*") { Regex.escape(it) })
    fun matches(item: String) = regex.matches(item)
    val category: String get() = reason.substringBefore(':').trim()
    override fun toString() = "$pattern $reason"

    companion object {
        /**
         * - secret: never in a plain backup; the person enters it again (a full backup with a password may carry it)
         * - phone only: means nothing on another phone or install
         * - cache: fetched or made again
         * - derived: made again from data that does travel
         * - log: a record of this install
         * - kept aside: travels, comes back under another key for the app to judge
         * - gap: the person's own data that does not come back; a known hole to close
         */
        val CATEGORIES = setOf("secret", "phone only", "cache", "derived", "log", "kept aside", "gap")

        fun load(): List<LeftOut> {
            val text = LeftOut::class.java.getResource("/backup/left-out.txt")?.readText() ?: error("src/test/resources/backup/left-out.txt is missing")
            return text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
                val pattern = line.substringBefore(' ')
                val reason = line.substringAfter(' ', "").trim()
                require(reason.substringBefore(':').trim() in CATEGORIES && reason.substringAfter(':', "").isNotBlank()) {
                    "left-out.txt: \"$line\" needs a reason \"<category>: <why>\" with a category of $CATEGORIES"
                }
                LeftOut(pattern, reason)
            }
        }
    }
}

/** The stores the main sources name: preference files, databases, files under the app's folders. */
internal object SourceScan {
    private val repo = File("..").canonicalFile

    private val roots: List<File> =
        File(repo, "app/src").listFiles().orEmpty().filter { it.isDirectory && it.name != "androidTest" && !Regex("test([A-Z].*)?").matches(it.name) } +
            File(repo, "plugins").listFiles().orEmpty().map { File(it, "src/main") } +
            File(repo, "plugin-api/src/main") + File(repo, "mqtt/src/main") +
            File(repo, "gshockapi").walkTopDown().maxDepth(3).filter { it.isDirectory && it.name == "main" && it.parentFile.name == "src" }

    val sources: List<Pair<File, String>> by lazy {
        roots.filter { it.isDirectory }.flatMap { r -> r.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList() }
            .map { it to it.readText() }
    }

    /** A place a source file names a store: its id as in [BackupInventory] (null: not told from the source) and what was written. */
    class Found(val file: String, val expr: String, val id: String?) {
        val site get() = "$file:$expr"
    }

    /** The text of a name: a literal (its first folder), or a constant looked up in its file or in the class before the dot. */
    fun resolve(expr: String, text: String): String? {
        val e = expr.trim()
        Regex("^\"([^\"]*)\"$").matchEntire(e)?.let { m -> return m.groupValues[1].substringBefore('/').takeIf { it.isNotEmpty() && '$' !in it } }
        if (!Regex("[A-Za-z_][\\w.]*").matches(e)) return null
        val parts = e.split('.')
        val name = parts.last()
        if (!name.first().isUpperCase()) return null
        val decl = Regex("""\bval\s+${Regex.escape(name)}\s*(?::\s*String)?\s*=\s*"([^"$]*)"""")
        val where = if (parts.size == 1) listOf(text) else {
            val owner = Regex("""\b(class|object|interface)\s+${Regex.escape(parts[parts.size - 2])}\b""")
            sources.map { it.second }.filter { owner.containsMatchIn(it) }
        }
        return where.firstNotNullOfOrNull { decl.find(it)?.groupValues?.get(1) }?.substringBefore('/')
    }

    private val PREFS = Regex("""(createDeviceProtectedStorageContext\(\)\s*\.\s*)?getSharedPreferences\(\s*([^,()]+?)\s*,""")
    private val PREFS_STORE = Regex("""PrefsKeyValueStore\(\s*[^,()]+,\s*([^,()]+?)\s*\)""")
    private val DATASTORE = Regex("""preferencesDataStore\(\s*(?:name\s*=\s*)?([^,()]+?)\s*[,)]""")
    private val ROOM = Regex("""Room\.databaseBuilder\(\s*[^,]+,\s*[^,]+,\s*([^,()]+?)\s*\)""")
    private val DIR_FILE = Regex("""\b(filesDir|noBackupFilesDir|cacheDir)\s*,\s*("[^"]*"|[\w.]+)\s*\)""")
    private val SIBLING = Regex("""File\(\s*[\w.]*parentFile\s*,\s*("[^"]*"|[\w.]+)\s*\)""")
    private val DIR_WORD = Regex(
        """\b(filesDir|noBackupFilesDir|cacheDir|externalCacheDir|codeCacheDir|getExternalFilesDir|getDir|openFileOutput|getFileStreamPath|""" +
            """getDatabasePath|openOrCreateDatabase|dataDir|obbDir|externalMediaDirs|databaseList|deleteDatabase|preferencesDataStoreFile)\b""",
    )
    private val DIR_ID = mapOf("filesDir" to "files/", "noBackupFilesDir" to "no_backup/", "cacheDir" to "cache/")

    /** Every store the sources name, and every mention of an app folder that names none ([Found.id] null). */
    fun found(): List<Found> = sources.flatMap { (file, text) ->
        val out = ArrayList<Found>()
        PREFS.findAll(text).forEach { m ->
            val kind = if (m.groupValues[1].isNotEmpty()) "locked-prefs/" else "prefs/"
            out += Found(file.name, m.groupValues[2], resolve(m.groupValues[2], text)?.let { "$kind$it" })
        }
        PREFS_STORE.findAll(text).forEach { m -> out += Found(file.name, m.groupValues[1], resolve(m.groupValues[1], text)?.let { "prefs/$it" }) }
        DATASTORE.findAll(text).forEach { m -> out += Found(file.name, m.groupValues[1], resolve(m.groupValues[1], text)?.let { "datastore:$it" }) }
        ROOM.findAll(text).forEach { m -> out += Found(file.name, m.groupValues[1], resolve(m.groupValues[1], text)?.let { "db/$it" }) }
        val parsed = DIR_FILE.findAll(text).toList()
        parsed.forEach { m -> out += Found(file.name, "${m.groupValues[1]}, ${m.groupValues[2]}", resolve(m.groupValues[2], text)?.let { DIR_ID.getValue(m.groupValues[1]) + it }) }
        SIBLING.findAll(text).forEach { m -> out += Found(file.name, "parentFile, ${m.groupValues[1]}", resolve(m.groupValues[1], text)?.let { "sibling:$it" }) }
        val starts = parsed.map { it.range.first }.toSet()
        DIR_WORD.findAll(text).filter { it.range.first !in starts && !text.lineAt(it.range.first).trimStart().startsWith("import ") }
            .forEach { m -> out += Found(file.name, m.value, null) }
        out
    }

    private fun String.lineAt(i: Int): String = substring(lastIndexOf('\n', i).coerceAtLeast(0), indexOf('\n', i).let { if (it < 0) length else it })
}
