package io.github.excusemi.pulsesquared.backup

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.history.HistorySnapshot
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One watch in an export: its id, the name the app shows, and how much history it has. */
data class ArchiveWatch(val id: String, val name: String?, val days: Int, val nights: Int, val workouts: Int, val firstDate: String?, val lastDate: String?)

/** What an export holds: shown before an import. [leftOut] names the secrets to enter again (never their values). */
data class ArchiveManifest(
    val format: Int,
    val app: String,
    val createdAt: Long,
    val watches: List<ArchiveWatch>,
    val settings: Int,
    val jsPlugins: Int,
    val leftOut: List<String>,
    /** The food entries plugins wrote ([AppDataContent.food]); 0 in a file from before them. */
    val food: Int = 0,
    /** A full backup ([FullBackup]): secrets and plugin approvals in it. Only what the file's password opened counts ([AppDataContent.full]). */
    val full: Boolean = false,
    /**
     * The secret preference files ([AppDataTransfer.SECRET_PREFS]): written only into a full backup, taken only from
     * one its password opened ([AppDataTransfer.importSecretPrefs]).
     */
    val secretPrefs: Map<String, Map<String, PrefValue>> = emptyMap(),
)

/** One value of an Android SharedPreferences file, typed: [t] is s, i, l, b, f or set. */
data class PrefValue(val t: String, val s: String? = null, val set: List<String>? = null) {
    companion object {
        fun of(v: Any?): PrefValue? = when (v) {
            is String -> PrefValue("s", v)
            is Int -> PrefValue("i", v.toString())
            is Long -> PrefValue("l", v.toString())
            is Boolean -> PrefValue("b", v.toString())
            is Float -> PrefValue("f", v.toString())
            is Set<*> -> PrefValue("set", set = v.filterIsInstance<String>().sorted())
            else -> null
        }
    }
}

/**
 * A whole export: [settings] are store keys and values, [history] each watch's rows by its id.
 */
data class AppDataContent(
    val manifest: ArchiveManifest,
    val settings: Map<String, String>,
    val history: Map<String, HistorySnapshot>,
    /** The SharedPreferences files it carries ([AppDataTransfer.EXPORT_PREFS]), each by its name, key to value. */
    val prefs: Map<String, Map<String, PrefValue>> = emptyMap(),
    /** The JS plugins' stores (files/plugin_storage), each by its file name, as text. */
    val pluginStores: Map<String, String> = emptyMap(),
    /** The food entries plugins wrote (food.db): food.json to read back, food.csv to read. */
    val food: List<io.github.excusemi.pulsesquared.history.FoodRow> = emptyList(),
    /** Home and the areas (no_backup/phone_places.json); empty in a file from before them. */
    val places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList(),
    /** The routines as routines.json has them ([io.github.excusemi.pulsesquared.routine.model.RoutineJson]); null: none in the file. */
    val routines: String? = null,
    /** Opened from a sealed full backup with its password ([FullBackup.read]); never read from a file's own words. */
    val full: Boolean = false,
    /**
     * The secret preference files ([AppDataTransfer.SECRET_PREFS]): written only into a full backup, taken only from
     * one its password opened ([AppDataTransfer.importSecretPrefs]).
     */
    val secretPrefs: Map<String, Map<String, PrefValue>> = emptyMap(),
)

sealed interface ArchiveRead {
    data class Ok(val content: AppDataContent) : ArchiveRead

    /** A file of a newer app: its [format] is above [AppDataArchive.FORMAT]. */
    data class Newer(val format: Int) : ArchiveRead

    /** Not a Pulse Squared export, or damaged. */
    data object NotOurs : ArchiveRead

    /** A full backup ([FullBackup]): its password opens it. */
    class Locked(val file: ByteArray) : ArchiveRead

    /** A full backup the password given did not open. */
    data object WrongPassword : ArchiveRead
}

/**
 * The export file: a zip with `manifest.json` (format, app version, date, what it holds), `settings.json` and
 * `history/<watch>.json`. The format number goes up when an older app could not read the file right; an older app
 * refuses a newer file instead of guessing. Android-free.
 */
object AppDataArchive {
    /**
     * 3: the history's step reminder times are local; in a file of format 2 they are UTC, and in one of format 1 each also
     * has its hour and minute swapped.
     */
    const val FORMAT = 3
    const val MIME = "application/zip"
    private const val MANIFEST = "manifest.json"
    private const val SETTINGS = "settings.json"
    private const val HISTORY = "history/"
    /** The SharedPreferences files ([AppDataContent.prefs]). */
    private const val PREFS = "move/prefs.json"
    /** The secret preference files ([AppDataContent.secretPrefs]), in a full backup only. */
    private const val SECRET_PREFS = "move/secret_prefs.json"
    /** The JS plugins' stores ([AppDataContent.pluginStores]). */
    private const val STORES = "plugin_storage/"
    /** The food entries ([AppDataContent.food]): JSON to import, CSV for a spreadsheet. */
    private const val FOOD = "food.json"
    private const val FOOD_CSV = "food.csv"
    /** Home and the areas ([AppDataContent.places]); an older app skips the entry. */
    private const val PLACES = "move/places.json"
    /** The routines ([AppDataContent.routines]). */
    private const val ROUTINES = "move/routines.json"
    private val placesType = object : TypeToken<List<io.github.excusemi.pulsesquared.phoneevents.Place>>() {}.type
    private val foodType = object : TypeToken<List<io.github.excusemi.pulsesquared.history.FoodRow>>() {}.type

    /**
     * A store's file name: what the runtime writes ([io.github.excusemi.pulsesquared.plugin.jsruntime.PluginStoreFiles]):
     * `<id>.json`, a watch's `<id>@<watch>.json` and `storage.shared`'s `<id>.shared.json`. Anything else in a file is not taken.
     */
    private val STORE_NAME = Regex("[A-Za-z0-9_]{1,40}(\\.shared|@[A-Za-z0-9._-]{1,120})?\\.json")

    fun storeNameOk(name: String): Boolean = STORE_NAME.matches(name)

    /** No entry is read past this (a damaged or hostile file cannot fill the memory). */
    const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    /** The parts of one file, and their size in all as unpacked. */
    const val MAX_ENTRIES = 2_000
    const val MAX_TOTAL_BYTES = 512L * 1024 * 1024

    private val gson: Gson = GsonBuilder().serializeNulls().create()
    private val mapType = object : TypeToken<Map<String, String>>() {}.type

    fun fileName(date: String): String = "pulse-squared-$date.zip"

    private val prefsType = object : TypeToken<Map<String, Map<String, PrefValue>>>() {}.type

    fun write(out: OutputStream, content: AppDataContent) {
        ZipOutputStream(out.buffered()).use { zip ->
            fun entry(name: String, json: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(json.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry(MANIFEST, gson.toJson(content.manifest))
            entry(SETTINGS, gson.toJson(content.settings))
            content.history.forEach { (watch, rows) -> entry(HISTORY + safeName(watch) + ".json", gson.toJson(Named(watch, rows))) }
            if (content.prefs.isNotEmpty()) entry(PREFS, gson.toJson(content.prefs))
            if (content.manifest.full && content.secretPrefs.isNotEmpty()) entry(SECRET_PREFS, gson.toJson(content.secretPrefs))
            content.pluginStores.filterKeys(::storeNameOk).forEach { (name, text) -> entry(STORES + name, text) }
            if (content.food.isNotEmpty()) {
                entry(FOOD, gson.toJson(content.food))
                entry(FOOD_CSV, foodCsv(content.food))
            }
            if (content.places.isNotEmpty()) entry(PLACES, gson.toJson(content.places))
            content.routines?.let { entry(ROUTINES, it) }
        }
    }

    /** The watch id is kept inside the entry: its file name is only a safe spelling of it. */
    private class Named(val watch: String?, val rows: HistorySnapshot?)

    fun read(input: InputStream): ArchiveRead {
        var manifest: ArchiveManifest? = null
        var settings: Map<String, String> = emptyMap()
        val history = LinkedHashMap<String, HistorySnapshot>()
        var prefs: Map<String, Map<String, PrefValue>> = emptyMap()
        var secretPrefs: Map<String, Map<String, PrefValue>> = emptyMap()
        val stores = LinkedHashMap<String, String>()
        var food: List<io.github.excusemi.pulsesquared.history.FoodRow> = emptyList()
        var places: List<io.github.excusemi.pulsesquared.phoneevents.Place> = emptyList()
        var routines: String? = null
        try {
            val zip = ZipInputStream(input.buffered())
            try {
                var entries = 0
                var total = 0L
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    // A file of our own holds a few dozen parts: one with far more, or far larger in all, is not read on.
                    if (++entries > MAX_ENTRIES) return ArchiveRead.NotOurs
                    val bytes = readBounded(zip) ?: return ArchiveRead.NotOurs
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) return ArchiveRead.NotOurs
                    val text = bytes.toString(Charsets.UTF_8)
                    when {
                        e.name == MANIFEST -> {
                            val read = gson.fromJson(text, ArchiveManifest::class.java)
                            // A newer file is refused before the rest is read: its layout may differ.
                            if (read != null && read.format > FORMAT) return ArchiveRead.Newer(read.format)
                            manifest = read
                        }
                        e.name == SECRET_PREFS -> secretPrefs = gson.fromJson<Map<String, Map<String, PrefValue>>>(text, prefsType).orEmpty()
                            .mapValues { (_, m) -> m.orEmpty().filterValues { it?.t != null } }
                        e.name == PREFS -> prefs = gson.fromJson<Map<String, Map<String, PrefValue>>>(text, prefsType).orEmpty()
                            .mapValues { (_, m) -> m.orEmpty().filterValues { it?.t != null } }
                        e.name.startsWith(STORES) && storeNameOk(e.name.removePrefix(STORES)) -> stores[e.name.removePrefix(STORES)] = text
                        e.name == FOOD -> food = gson.fromJson<List<io.github.excusemi.pulsesquared.history.FoodRow>>(text, foodType).orEmpty().filter(::foodOk)
                        e.name == PLACES -> places = gson.fromJson<List<io.github.excusemi.pulsesquared.phoneevents.Place>>(text, placesType).orEmpty().filterNotNull()
                        e.name == ROUTINES -> routines = text
                        e.name == SETTINGS -> settings = gson.fromJson<Map<String, String>>(text, mapType).orEmpty().filterValues { it != null }
                        e.name.startsWith(HISTORY) && e.name.endsWith(".json") -> {
                            val n = gson.fromJson(text, Named::class.java)
                            val w = n?.watch?.takeIf { it.isNotBlank() }
                            if (w != null) history[w] = complete(n.rows ?: HistorySnapshot())
                        }
                    }
                }
            } finally {
                zip.close()
            }
        } catch (e: Exception) {
            return ArchiveRead.NotOurs
        }
        val m = manifest?.takeIf { it.format in 1..FORMAT && it.watches != null } ?: return ArchiveRead.NotOurs
        // An older file's step reminder times are put right here, once and in the order of the versions: what is read is
        // this format. The file does not say its zone: the phone's is taken, as at the update of the history itself.
        val zone = java.time.ZoneId.systemDefault()
        val rows = history.mapValues { (_, s) ->
            val turned = if (m.format < 2) s.remindersPutRight() else s
            if (m.format < 3) turned.remindersToLocal(zone) else turned
        }
        // A manifest written by hand can leave out what the app always writes: Gson then gives null where Kotlin says never.
        @Suppress("USELESS_ELVIS")
        val whole = m.copy(format = FORMAT, app = m.app ?: "", leftOut = m.leftOut.orEmpty(), secretPrefs = m.secretPrefs ?: emptyMap())
        return ArchiveRead.Ok(AppDataContent(whole, settings, rows, prefs, stores, food, places, secretPrefs = secretPrefs, routines = routines))
    }

    /** JSON can leave a list out: Gson then gives null where Kotlin says never. */
    @Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
    private fun complete(s: HistorySnapshot) = HistorySnapshot(
        s.days ?: emptyList(), s.hours ?: emptyList(), s.nights ?: emptyList(), s.hrSlots ?: emptyList(), s.spo2 ?: emptyList(),
        s.workouts ?: emptyList(), s.laps ?: emptyList(), s.samples ?: emptyList(), s.routePoints ?: emptyList(), s.minuteDays ?: emptyList(),
    )

    private fun readBounded(zip: ZipInputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(chunk)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY_BYTES) return null
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }

    /** A food row of a file as Gson made it: the non-null fields there (a damaged row is left out). */
    @Suppress("SENSELESS_COMPARISON")
    private fun foodOk(r: io.github.excusemi.pulsesquared.history.FoodRow?): Boolean =
        r != null && r.id != null && r.id.isNotBlank() && r.date != null && r.plugin != null && r.kcal.isFinite()

    /** The entries as CSV (time in UTC ISO, the local date, then the fields), one row each. */
    fun foodCsv(rows: List<io.github.excusemi.pulsesquared.history.FoodRow>): String = buildString {
        fun cell(v: Any?): String = when (v) {
            null -> ""
            is Double -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
            else -> v.toString().let { t -> if (t.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + t.replace("\"", "\"\"") + "\"" else t }
        }
        append("id,time,date,kcal,name,amount,unit,protein,carbs,fat,plugin,watch\n")
        rows.sortedBy { it.timeMs }.forEach { r ->
            append(listOf(r.id, java.time.Instant.ofEpochMilli(r.timeMs).toString(), r.date, r.kcal, r.name, r.amount, r.unit, r.protein, r.carbs, r.fat, r.plugin, r.watch).joinToString(",") { cell(it) })
            append('\n')
        }
    }

    private fun safeName(watch: String) = watch.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
}
