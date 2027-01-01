package io.github.excusemi.pulsesquared.backup

import io.github.excusemi.pulsesquared.battery.BatteryCorrection
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistorySnapshot
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.RestoredWatches
import io.github.excusemi.pulsesquared.watch.WatchIdentity
import io.github.excusemi.pulsesquared.watch.WatchKeys

/** How Import data treats one watch's history: laid over what is there, or in its place. */
enum class ImportMode { MERGE, REPLACE }

/**
 * Export data and Import data on the app's stores: the key-value store (settings, watch ids and names, plugin
 * settings, JS plugins) and each watch's history. Secrets are never written ([ExportRules]); an import writes no
 * secret either and keeps the ones this phone has. Blocking: call off the main thread. Android-free.
 */
object AppDataTransfer {
    private const val HISTORY_KEY = ExportRules.HISTORY_FILE

    /** The watches with a history of their own on this phone. */
    fun watches(keys: Set<String>): List<String> = keys.filter { it.startsWith(HISTORY_KEY) }.map { it.removePrefix(HISTORY_KEY) }
        .filter { it.isNotBlank() && it != io.github.excusemi.pulsesquared.watch.WatchStore.ALL }.sorted()

    /** [full]: a full backup's settings ([ExportRules.takenInFull]), to be sealed with a password ([FullBackup]); nothing is left out to enter again. */
    fun collect(kv: KeyValueStore, historyOf: (String) -> HistoryDao, app: String, now: Long, full: Boolean = false): AppDataContent {
        val all = kv.keys().mapNotNull { k -> kv.get(k)?.let { k to it } }.toMap()
        val (settings, secrets) = if (full) ExportRules.splitFull(all).first to emptyList() else ExportRules.split(all)
        val history = watches(all.keys).associateWith { historyOf(it).snapshot() }
        val manifest = ArchiveManifest(
            format = AppDataArchive.FORMAT, app = app, createdAt = now,
            watches = history.map { (w, h) -> summary(w, nameOf(all, w), h) },
            settings = settings.size, jsPlugins = jsPlugins(settings), leftOut = secrets.map(ExportRules::describe).distinct(), full = full,
        )
        return AppDataContent(manifest, settings, history, full = full)
    }

    /**
     * Writes [content] into the stores: settings over the ones here (secrets kept), each watch's history per [modes]
     * (merge when not named). A watch of the file that is linked here already ([rehome]) lands on that watch: its
     * history, its values and its addresses' values, never a second watch. Returns the ids that joined a linked one.
     */
    fun apply(
        content: AppDataContent, modes: Map<String, ImportMode>, kv: KeyValueStore,
        now: Long = System.currentTimeMillis(), historyOf: (String) -> HistoryDao,
    ): Map<String, String> {
        // A file of a version that read the H5600's battery one step too high.
        val file = content.settings + BatteryCorrection.changes(content.settings)
        // A file written by hand or by another tool could carry a secret: it is not taken. A JS plugin's switch and
        // approvals are kept aside as the backup's ([ExportRules.restoredKey]): the runtime takes them only for the
        // official repository's code. A full backup its password opened ([AppDataContent.full]) is taken whole. Which file holds a watch's history is this phone's own choice: the other phone's file name is not taken.
        val taken = file.filter { (k, v) ->
            !k.startsWith(HISTORY_KEY) && (if (content.full) ExportRules.takenInFull(k, v) else ExportRules.verdict(k, v) == ExportRules.Verdict.EXPORT)
        }
        val settings = (if (content.full) taken else taken.filterKeys { ExportRules.restoredKey(it) == null })
            // The days between the backup and now were not recorded.
            .let { it + io.github.excusemi.pulsesquared.battery.DayUseStore.restored(it, now) }
        val restored = if (content.full) emptyMap() else taken.mapNotNull { (k, v) -> ExportRules.restoredKey(k)?.let { it to v } }.toMap()
        // Each JS plugin of the file: the backup's state in place of an earlier import's (a missing switch is off).
        val plugins = settings.keys.filter(ExportRules::isJsCode).map { it.removeSuffix("files") }
        val aside: Map<String, String?> = plugins.flatMap { p -> listOf("${p}restored_on", "${p}restored_approved") }.associateWith { restored[it] } + restored
        val here = kv.keys().mapNotNull { k -> kv.get(k)?.let { k to it } }.toMap()
        val r = rehome(file, content.history.keys, here)
        val put = rehomed(settings, r, here).let { if (content.full) it else untrusted(it, here) }
        kv.putAll(put)
        // A file no password opened: what this phone approved or signed in to does not go on for what the file changed.
        if (!content.full) unsealed(put, here).takeIf { it.isNotEmpty() }?.let(kv::putAll)
        if (aside.isNotEmpty()) kv.putAll(aside)
        // The file's watches that joined no watch here are not linked on this phone: the first pairing of the model joins them.
        val linked = addressesIn(here).map(::norm).toSet()
        RestoredWatches.mark(kv, addressesIn(settings).filter { a -> norm(a) !in linked && r.addresses.keys.none { norm(it) == norm(a) } }, now)
        // Several ids of the file can be one watch here: a replace first, the others laid over it.
        content.history.entries.sortedByDescending { modes[it.key] == ImportMode.REPLACE }.groupBy { r.ids[it.key] ?: it.key }
            .forEach { (watch, parts) -> parts.forEachIndexed { i, (from, rows) -> historyOf(watch).restore(rows, i == 0 && modes[from] == ImportMode.REPLACE) } }
        return r.ids
    }

    /** A server's address and the secret this phone keeps for that server. */
    private val ADDRESS_SECRETS = mapOf(
        "plugin.home_assistant_mqtt.ha.url" to "plugin.home_assistant_mqtt.ha.token",
        "plugin.home_assistant_mqtt.broker.host" to "plugin.home_assistant_mqtt.broker.password",
        "plugin.home_assistant_mqtt.broker.port" to "plugin.home_assistant_mqtt.broker.password",
        "plugin.home_assistant_mqtt.broker.tls" to "plugin.home_assistant_mqtt.broker.password",
        "plugin.home_assistant_mqtt.broker.websocket" to "plugin.home_assistant_mqtt.broker.password",
        "plugin.home_assistant_mqtt.broker.path" to "plugin.home_assistant_mqtt.broker.password",
        "log_upload_address" to "log_upload_token",
    )

    private const val REPOS = "plugin.jsruntime.github.repos"

    /**
     * What goes with the settings [put] of a file no password opened, against this phone's store [here] (null: the key
     * goes). A JS plugin whose code the file changed is off and not approved (the backup's state waits aside for the
     * runtime, which takes it for the official repository's code only); a server whose address the file changed loses
     * the token or password kept here for it, so the connection asks again. The same code or address keeps them. Pure.
     */
    fun unsealed(put: Map<String, String>, here: Map<String, String>): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        for ((k, v) in put) {
            if (here[k] == v) continue
            if (ExportRules.isJsCode(k)) k.removeSuffix("files").let { p -> out["${p}on"] = null; out["${p}approved"] = null }
            val at = k.indexOf('@').let { if (it < 0) "" else k.substring(it) }
            ADDRESS_SECRETS[k.substringBefore('@')]?.let { out[it + at] = null }
        }
        return out
    }

    /** [put] with no plugin repository trusted that is not trusted here already: the trust is this phone's own choice. Pure. */
    fun untrusted(put: Map<String, String>, here: Map<String, String>): Map<String, String> {
        val repos = put[REPOS] ?: return put
        fun list(text: String?) = runCatching { com.google.gson.JsonParser.parseString(text).asJsonArray.map { it.asJsonObject } }.getOrNull()
        val mine = list(here[REPOS]).orEmpty().filter { it.get("trusted")?.asBoolean == true }.mapNotNull { it.get("repo")?.asString?.lowercase() }.toSet()
        // A list that does not read is not taken.
        val file = list(repos) ?: return put - REPOS
        file.forEach { o -> if (o.get("trusted")?.asBoolean == true && o.get("repo")?.asString?.lowercase() !in mine) o.addProperty("trusted", false) }
        return put + (REPOS to com.google.gson.JsonArray().apply { file.forEach(::add) }.toString())
    }

    /** The file's watch ids ([ids]) and addresses ([addresses]) that are a watch linked here, to that watch's. */
    data class Rehome(val ids: Map<String, String>, val addresses: Map<String, String>)

    /**
     * Which watches of the file ([file]: its settings, [history]: its history ids) are linked here already ([here]: this
     * phone's store). A watch is the linked one at the same address; else, its address not linked here (a watch
     * paired again gets a new address), the one linked watch of the same model, when the file lists one of that model
     * too. Each file id of it (its own, the ids its addresses would have had, a history kept by address) goes to the
     * linked watch's id. Pure.
     */
    fun rehome(file: Map<String, String>, history: Set<String>, here: Map<String, String>): Rehome {
        val linked = addressesIn(here)
        val listed = addressesIn(file)
        val byId = (listed + file.keys.filter { it.startsWith(ID_KEY) }.map { it.removePrefix(ID_KEY) })
            .distinctBy(::norm).groupBy { idIn(file, it) }
        val pairs = LinkedHashMap<String, String>()
        for ((id, addresses) in byId) linked.firstOrNull { l -> addresses.any { norm(it) == norm(l) } }?.let { pairs[id] = it }
        val freeLinked = linked.filter { l -> pairs.values.none { norm(it) == norm(l) } }
        val freeIds = byId.keys.filter { id -> id !in pairs && byId.getValue(id).any { a -> listed.any { norm(it) == norm(a) } } }
        for (model in freeIds.map { modelIn(file, byId.getValue(it)) }.filter { it.isNotBlank() }.distinct()) {
            val ids = freeIds.filter { modelIn(file, byId.getValue(it)) == model }
            val live = freeLinked.filter { modelIn(here, listOf(it)) == model }
            if (ids.size == 1 && live.size == 1) pairs[ids[0]] = live[0]
        }
        val ids = LinkedHashMap<String, String>()
        val addresses = LinkedHashMap<String, String>()
        val linkedIds = linked.map { idIn(here, it) }.toSet()
        for ((id, at) in pairs) {
            val to = idIn(here, at)
            val own = byId.getValue(id)
            (listOf(id) + own.map(WatchKeys::of) + history.filter { h -> own.any { norm(it) == norm(h) } })
                .filter { it != to && (it == id || it !in linkedIds) }.forEach { ids[it] = to }
            own.filter { norm(it) != norm(at) }.forEach { addresses[it] = at }
        }
        return Rehome(ids, addresses)
    }

    /**
     * [settings] with the watches of [r] on the linked ones: keys and values of a file id or address take the linked
     * watch's, the watch list keeps the watches here, a removed mark of a linked watch's old address is not taken. Pure.
     */
    fun rehomed(settings: Map<String, String>, r: Rehome, here: Map<String, String>): Map<String, String> {
        if (r.ids.isEmpty() && r.addresses.isEmpty()) {
            // No watch of the file is one here: the list still keeps the watches here, the file's come after them.
            if (ADDRESSES !in settings) return settings
            return settings + (ADDRESSES to (addressesIn(here) + addressesIn(settings)).distinctBy(::norm).joinToString(","))
        }
        val out = LinkedHashMap<String, String>()
        for ((k, v) in settings) {
            if (k == ADDRESSES) continue
            if (k.startsWith(WatchIdentity.REMOVED) && r.addresses.keys.any { norm(it) == k.removePrefix(WatchIdentity.REMOVED) }) continue
            out[rehomeKey(k, r)] = rehomeValue(v, r)
        }
        val list = (addressesIn(here) + addressesIn(settings).map { a -> r.addresses.entries.firstOrNull { norm(it.key) == norm(a) }?.value ?: a })
            .distinctBy(::norm)
        if (list.isNotEmpty()) out[ADDRESSES] = list.joinToString(",")
        return out
    }

    private fun rehomeKey(key: String, r: Rehome): String {
        var k = key
        // A history kept by address has the address as its id: in a key that address is the address's, below.
        for ((from, to) in r.ids.filterKeys { ':' !in it }) k = when {
            k.endsWith("@$from") || k.endsWith("_$from") -> k.removeSuffix(from) + to
            k.startsWith("$from/") -> to + k.removePrefix(from)
            else -> k
        }
        // An address in a key is upper case ("watch.id.AABBCCDDEEFF"); an id's lower case hex is no address.
        for ((from, to) in r.addresses) k = k.replace(colon(from), colon(to), ignoreCase = true).replace(norm(from), norm(to))
        return k
    }

    // An address first: a history kept by address has that address as its id too.
    private fun rehomeValue(value: String, r: Rehome): String =
        r.addresses.entries.firstOrNull { value.length >= 12 && norm(it.key) == norm(value) }?.let { colon(it.value) } ?: r.ids[value] ?: value

    /** The watch addresses a store lists. */
    private fun addressesIn(kv: Map<String, String>): List<String> =
        kv[ADDRESSES].orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }.distinctBy(::norm)

    /** The id of the watch at [address] in a store: the decided one ([WatchIdentity]), else its own. */
    private fun idIn(kv: Map<String, String>, address: String): String =
        kv[ID_KEY + norm(address)]?.takeIf { it.isNotBlank() } ?: WatchKeys.of(address)

    /** "GBX-H5600" for the watch at one of [addresses], from the name it says; "" when none is kept. */
    private fun modelIn(kv: Map<String, String>, addresses: List<String>): String = addresses.firstNotNullOfOrNull { a ->
        kv.entries.firstOrNull { it.key.startsWith(NAME) && norm(it.key.removePrefix(NAME)) == norm(a) }?.value?.takeIf { it.isNotBlank() }
    }?.removePrefix("CASIO")?.trim().orEmpty()

    /** "AA:BB:CC:DD:EE:FF" in upper case, however it was written. */
    private fun colon(address: String) = norm(address).chunked(2).joinToString(":")

    /**
     * The SharedPreferences files Export data carries besides the key-value store: settings and records, nothing
     * secret; per file the keys left out (this phone's moment: the alarm's running state, what to put back after it).
     */
    val EXPORT_PREFS: Map<String, Set<String>> = mapOf(
        "wake_up" to setOf("state", "awake", "hr_restore", "heavy_for", "awake_check_for", "planned_from", "planned"),
        ZONES_PREFS to emptySet(),
        "insights" to setOf(io.github.excusemi.pulsesquared.insights.InsightLog.READINESS_KEY, io.github.excusemi.pulsesquared.insights.InsightLog.WEEK_KEY),
        "app_language" to emptySet(),
        // The waypoints saved with the watch button: the person's own positions, on this phone and in its export only.
        io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.PREFS to emptySet(),
        io.github.excusemi.pulsesquared.history.WorkoutUploadMarks.PREFS to emptySet(),
    )

    /**
     * The secret preference files a full backup carries: ntfy's, Email's and the messages' accounts and tokens.
     * plugin_secrets travels as settings (the app's store reads it as part of itself, [io.github.excusemi.pulsesquared.watch.SecretSplitStore]);
     * Remote help's wake topic is this install's own and stays.
     */
    val SECRET_PREFS: Set<String> = setOf(
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRunner.SECRETS,
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailRunner.SECRETS,
        io.github.excusemi.pulsesquared.messages.MessagesRunner.SECRETS,
    )

    /** The secret preference files of [all] (by name) for a full backup, typed. Pure. */
    fun exportSecretPrefs(all: Map<String, Map<String, Any?>>): Map<String, Map<String, PrefValue>> =
        SECRET_PREFS.mapNotNull { name ->
            all[name].orEmpty().mapNotNull { (k, v) -> PrefValue.of(v)?.let { k to it } }.toMap().takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap()

    /**
     * The tokens and passwords of the secret preference files [all] (by name) a normal backup leaves out, as
     * [ExportRules.describe] writes one: "message_secrets: talk.password", "ntfy_secrets: token". Never a value. Pure.
     */
    fun secretPrefsLeftOut(all: Map<String, Map<String, Any?>>): List<String> = SECRET_PREFS.flatMap { name ->
        all[name].orEmpty().filter { (k, v) -> k.substringAfterLast('.') in setOf("token", "password") && (v as? String)?.isNotBlank() == true }.keys.sorted()
            // One line for several ntfy topics or mail accounts: "ntfy.secret.<id>.token".
            .map { k -> "$name: " + if (".secret." in k) k.substringAfterLast('.') else k }.distinct()
    }

    /** What an import writes of a file's secret preference files: nothing unless its password opened it ([AppDataContent.full]). Pure. */
    fun importSecretPrefs(content: AppDataContent): Map<String, Map<String, PrefValue>> =
        if (!content.full) emptyMap() else content.secretPrefs.filter { (name, values) -> name in SECRET_PREFS && values.isNotEmpty() }

    /** What of the preference files [all] (by name) goes into an export, typed. Pure. */
    fun exportPrefs(all: Map<String, Map<String, Any?>>): Map<String, Map<String, PrefValue>> =
        EXPORT_PREFS.mapNotNull { (name, skip) ->
            val values = all[name].orEmpty().filterKeys { it !in skip }.mapNotNull { (k, v) -> PrefValue.of(v)?.let { k to it } }.toMap()
            values.takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap()

    /**
     * What an import takes of a file's preference files: the same files and keys only (never a secret from a hand-made
     * file). [ids]: the file's watch ids that are a watch linked here ([apply]); the zones' per-watch keys go to it. The
     * profile read times stay out: each watch's profile is asked again here. Pure.
     */
    fun importPrefs(prefs: Map<String, Map<String, PrefValue>>, ids: Map<String, String> = emptyMap()): Map<String, Map<String, PrefValue>> =
        prefs.mapNotNull { (name, values) ->
            val skip = EXPORT_PREFS[name] ?: return@mapNotNull null
            values.filterKeys { it !in skip }
                .let { if (name == ZONES_PREFS) rehomeWatchKeys(it.filterKeys { k -> !k.startsWith(io.github.excusemi.pulsesquared.history.RestHrSources.READ_AT) }, ids) else it }
                .takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap()

    private const val ZONES_PREFS = "heart_zones"

    /** The per-watch resting heart rate keys ("rest_by_hand@<id>", [io.github.excusemi.pulsesquared.history.RestHrSources.KEY_PREFIXES]) on the ids of [ids]. Pure. */
    private fun <V> rehomeWatchKeys(values: Map<String, V>, ids: Map<String, String>): Map<String, V> =
        if (ids.isEmpty()) values else values.mapKeys { (k, _) ->
            val prefix = io.github.excusemi.pulsesquared.history.RestHrSources.KEY_PREFIXES.firstOrNull { k.startsWith(it) }
            prefix?.let { ids[k.removePrefix(it)]?.let { to -> it + to } } ?: k
        }

    /**
     * Home and the areas after an import: the file's (by id, kept as they were so the routines and the area history
     * find them), then the ones here it does not have. An area made here again by the same name (case ignored) gives
     * way to the file's, so no name is there twice; home is the file's when it has one. A damaged place is not taken.
     * Importing one file twice gives the same list. Pure.
     */
    fun mergePlaces(here: List<Place>, file: List<Place>): List<Place> {
        val ok = file.filter(::placeOk).distinctBy { it.id }.map { p ->
            p.copy(radiusM = p.radiusM.coerceIn(PhonePlaces.MIN_RADIUS, PhonePlaces.MAX_RADIUS), name = p.name.trim().take(PhonePlaces.MAX_NAME))
        }.distinctBy { if (it.id == PhonePlaces.HOME_ID) it.id else it.name.lowercase() }
        if (ok.isEmpty()) return here
        val ids = ok.map { it.id }.toSet()
        val names = ok.filter { it.id != PhonePlaces.HOME_ID }.map { it.name.lowercase() }.toSet()
        val home = ok.firstOrNull { it.id == PhonePlaces.HOME_ID } ?: here.firstOrNull { it.id == PhonePlaces.HOME_ID }
        val areas = ok.filter { it.id != PhonePlaces.HOME_ID } +
            here.filter { it.id != PhonePlaces.HOME_ID && it.id !in ids && it.name.trim().lowercase() !in names }
        return listOfNotNull(home) + areas
    }

    @Suppress("SENSELESS_COMPARISON")
    private fun placeOk(p: Place?): Boolean = p != null && p.id != null && p.id.isNotBlank() && p.name != null && p.name.isNotBlank() &&
        p.lat.isFinite() && p.lon.isFinite() && p.lat in -90.0..90.0 && p.lon in -180.0..180.0

    fun summary(watch: String, name: String?, h: HistorySnapshot): ArchiveWatch {
        val dates = (h.days.map { it.date } + h.nights.map { it.date }).sorted()
        return ArchiveWatch(watch, name, h.days.size, h.nights.size, h.workouts.size, dates.firstOrNull(), dates.lastOrNull())
    }

    /** The JS plugins in [settings]: the runtime keeps their ids in one key. */
    fun jsPlugins(settings: Map<String, String>): Int = settings["plugin.jsruntime.ids"]?.split(',')?.count { it.isNotBlank() } ?: 0

    /** The name a watch has in the app: the name given to it, else the one it says; null when neither is kept. */
    fun nameOf(all: Map<String, String>, watch: String): String? {
        val address = all.entries.firstOrNull { it.key.startsWith(ID_KEY) && it.value == watch }?.key?.removePrefix(ID_KEY) ?: return null
        fun byAddress(prefix: String) = all.entries.firstOrNull { it.key.startsWith(prefix) && norm(it.key.removePrefix(prefix)) == address }?.value?.takeIf { it.isNotBlank() }
        return byAddress(ALIAS) ?: byAddress(NAME)
    }

    private const val ID_KEY = WatchIdentity.KEY
    private const val ADDRESSES = "DeviceAddresses"
    private const val ALIAS = "WatchAlias_"
    private const val NAME = "DeviceName_"
    private fun norm(address: String) = address.filter { it.isLetterOrDigit() }.uppercase()
}
