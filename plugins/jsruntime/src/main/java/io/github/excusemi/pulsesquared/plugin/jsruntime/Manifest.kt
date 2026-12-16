package io.github.excusemi.pulsesquared.plugin.jsruntime

import io.github.excusemi.pulsesquared.plugin.api.EventKind
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import it.krzeminski.snakeyaml.engine.kmp.api.LoadSettings
import it.krzeminski.snakeyaml.engine.kmp.composer.Composer
import it.krzeminski.snakeyaml.engine.kmp.exceptions.MarkedYamlEngineException
import it.krzeminski.snakeyaml.engine.kmp.nodes.MappingNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.Node
import it.krzeminski.snakeyaml.engine.kmp.nodes.ScalarNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.SequenceNode
import it.krzeminski.snakeyaml.engine.kmp.parser.ParserImpl
import it.krzeminski.snakeyaml.engine.kmp.scanner.StreamReader

/**
 * A JS plugin's `manifest.yaml`: the same things a Kotlin plugin states (id, name, version, the plugin interface
 * version it targets, what it uses), and its strings (i18n, reserved). [main] is its code file, `index.js` unless named.
 */
data class Manifest(
    val id: String,
    val name: String,
    val version: String,
    val spi: String,
    val main: String = DEFAULT_MAIN,
    val description: String = "",
    val author: String = "",
    /** The event kinds it may receive ([EventKind] names). */
    val events: List<String> = emptyList(),
    /** The actions it may call: `watch.setSetting:<setting key>`, `phone.notify`. */
    val actions: List<String> = emptyList(),
    /** Its texts per BCP 47 language tag, for `t()` (`strings/<tag>.json` files add to them, [JsTexts.table]). */
    val strings: Map<String, Map<String, String>> = emptyMap(),
    /** Its own settings, set on its page ([SettingField]). */
    val settings: List<SettingField> = emptyList(),
    /** The variables of its pack it reads (pack.yaml `variables`). */
    val uses: List<String> = emptyList(),
    /** The hosts `fetch` may reach (`permissions.fetch`), HTTPS only. */
    val fetch: List<String> = emptyList(),
    /** Whether it sets timers (`permissions.timers: true`). */
    val timers: Boolean = false,
    /** Whether it keeps values in its store (`permissions.storage: true`). */
    val storage: Boolean = false,
    /** The record kinds `history` may read (`permissions.history`: days, hours, heart_rate, ...). */
    val history: List<String> = emptyList(),
    /** The topic prefixes `mqtt.*` may use (`permissions.mqtt`: pulsesquared/myplugin, homeassistant). */
    val mqtt: List<String> = emptyList(),
    /** The kinds of data `context()` gives it (`permissions.reads`: STEPS, BATTERY_AND_TEMPERATURE, ...). */
    val reads: List<String> = emptyList(),
    /** The message names `emit` may send (`permissions.emits`: stress.detected). */
    val emits: List<String> = emptyList(),
    /** The message names it receives with `on("plugin:<name>")` (`permissions.listens`). */
    val listens: List<String> = emptyList(),
    /** Minutes before an event that `CALENDAR_EVENT_SOON` is delivered (`calendarLeadMinutes`, at most [JsCalendar.MAX_LEADS], 0 to [JsCalendar.MAX_LEAD]). */
    val calendarLeadMinutes: List<Int> = emptyList(),
    /** Where its blocks (`ui.show`) show besides its page (`permissions.ui`: today; page is implied). */
    val ui: List<String> = emptyList(),
    /** Whether it scans for nearby Bluetooth devices (`permissions.bluetooth: true`, [JsBluetooth]). */
    val bluetooth: Boolean = false,
    /** Its calendars (`provides.calendars`, plugin interface 0.4.19), published with `calendars.publish`. */
    val calendars: List<ManifestCalendar> = emptyList(),
    /** What it declares for routines (`provides.facts`, `conditions`, `moments`, `triggers`, `actions`, `suggestions`, plugin interface 0.5.0). */
    val routines: ManifestRoutines = ManifestRoutines(),
    /** What it can put on the watch (`provides.content`, plugin interface 0.4.22), written with `content.set`. */
    val content: List<ManifestContent> = emptyList(),
    /** The stored records it may read as files (`permissions.files`: workouts, [JsWorkoutFile]); needs the same kind under [history]. */
    val files: List<String> = emptyList(),
    /** Whether it signs the person in at a service it may `fetch` (`permissions.signin: true`, [JsSignIn]). */
    val signin: Boolean = false,
    /** Whether it writes the app's food entries (`permissions.food: write`, plugin interface 0.4.27, [JsFood]). */
    val food: Boolean = false,
    /** Still being tried out (`beta: true`, plugin interface [BETA_SINCE]): marked "Beta" by its name. Absent: not beta. */
    val beta: Boolean = false,
) {
    /** Every permission the person approves, in the order shown: events first, then actions, then the services. */
    val permissions: List<String> get() = events.filter { it !in JsTexts.LOCALE_KINDS && it !in JsLifecycle.KINDS && it != JsCalendar.SOON }.map { EVENT_PREFIX + it } + actions +
        fetch.map { JsFetch.PREFIX + it } + history.map { JsHistory.PREFIX + it } + mqtt.map { JsMqtt.PREFIX + it } + reads.map { JsState.PREFIX + it } + listOfNotNull(JsTimers.PERMISSION.takeIf { timers }, JsStorage.PERMISSION.takeIf { storage }) +
        emits.map { JsMessages.EMIT_PREFIX + it } + listens.map { JsMessages.LISTEN_PREFIX + it } +
        listOfNotNull(JsUi.PERMISSION_TODAY.takeIf { JsUi.TODAY in ui }) + listOfNotNull(JsBluetooth.PERMISSION.takeIf { bluetooth }) +
        files.map { JsWorkoutFile.PREFIX + it } + listOfNotNull(JsSignIn.PERMISSION.takeIf { signin }, JsFood.PERMISSION.takeIf { food })

    companion object {
        const val FILE = "manifest.yaml"
        const val DEFAULT_MAIN = "index.js"
        const val EVENT_PREFIX = "event:"
        /** The plugin interface that knows `beta`. */
        const val BETA_SINCE = "0.4.27"
        /** A plugin's or a pack's own id; `__` is kept for the pack's id before a plugin's ([PluginTree.fullId]). */
        val ID = Regex("[a-z0-9_]{1,40}")
        fun validId(id: String): Boolean = ID.matches(id) && "__" !in id
    }
}

/**
 * What a JS plugin can put on the watch (`provides.content`): slot kinds (FACE, CUSTOM_ITEM, WORLD_CITY) under a [name]
 * (may be a key of its strings). The person picks it for a slot on the Watch tab (On the watch); `content.set` writes.
 */
data class ManifestContent(val slots: List<String>, val name: String = "") {
    companion object {
        val FIELDS = setOf("slots", "name")
        /** The plugin interface that has `provides.content`. */
        const val SINCE = "0.4.22"
        const val MAX = 6
    }
}

/** One calendar of a JS plugin (`provides.calendars`): [name] may be a key of its strings; `calendars.publish` may rename it. */
data class ManifestCalendar(val id: String, val name: String) {
    companion object {
        val FIELDS = setOf("id", "name")
        const val MAX = 10
    }
}

/** A problem in a plugin's files: [file], [line] (1 based, null when not known) and [field]. */
data class ManifestError(val file: String, val line: Int?, val field: String?, val message: String) {
    override fun toString(): String = file + (line?.let { ":$it" } ?: "") + (field?.let { " $it" } ?: "") + ": " + message
}

/** A manifest's name, version and plugin interface as written ([ManifestParser.header]); each null when missing. */
data class ManifestHeader(val name: String?, val version: String?, val spi: String?)

sealed interface ManifestResult {
    data class Ok(val manifest: Manifest) : ManifestResult
    data class Invalid(val errors: List<ManifestError>) : ManifestResult
}

/**
 * Reads and checks `manifest.yaml` (the schema is this parser: known fields only, their types, the id rule, a
 * compatible [PluginApi] version, known event kinds and actions). Every error names the file, line and field.
 */
object ManifestParser {
    val FIELDS = setOf("id", "name", "version", "spi", "main", "description", "author", "permissions", "strings", "settings", "uses", "calendarLeadMinutes", "provides", "beta")
    /** The roles under `provides` this app knows (more come with later plugin interfaces). */
    val PROVIDES_FIELDS = setOf("calendars", "content") + ManifestRoutines.ROLES
    val PERMISSION_FIELDS = setOf("events", "actions", "fetch", "timers", "storage", "history", "mqtt", "reads", "emits", "listens", "ui", "bluetooth", "files", "signin", "food")
    private val ACTION = Regex("""watch\.setSetting:[a-z0-9_.]+|phone\.notify""")

    fun parse(text: String, file: String = Manifest.FILE): ManifestResult {
        val errors = mutableListOf<ManifestError>()
        fun err(node: Node?, field: String?, message: String) { errors += ManifestError(file, node?.startMark?.line?.plus(1), field, message) }
        val (root, bad) = mapping(text, file)
        if (root == null) return ManifestResult.Invalid(listOfNotNull(bad))
        val map = entries(root)
        map.forEach { (k, v) -> if (k !in FIELDS) err(v.first, k, "unknown field (known: ${FIELDS.sorted().joinToString()})") }

        fun text(key: String, required: Boolean): String? {
            val (keyNode, node) = map[key] ?: run { if (required) err(root, key, "missing"); return null }
            if (node !is ScalarNode || node.value.isBlank()) { err(node ?: keyNode, key, "a text"); return null }
            return node.value.trim()
        }
        fun list(parent: Map<String, Pair<Node, Node?>>, key: String, field: String): List<Pair<String, Node>> {
            val node = parent[key]?.second ?: return emptyList()
            if (node !is SequenceNode) { err(node, field, "a list ([a, b] or one '- item' per line)"); return emptyList() }
            return node.value.mapNotNull { n -> (n as? ScalarNode)?.let { it.value.trim() to n } ?: run { err(n, field, "a text"); null } }
        }

        val id = text("id", true)?.also { if (!Manifest.validId(it)) err(map["id"]?.second, "id", "lower case letters, digits and _ (at most 40, no __)") }
        val name = text("name", true)
        val version = text("version", true)
        val spi = text("spi", true)?.also {
            if (!PluginApi.compatible(it)) err(map["spi"]?.second, "spi", "this app runs plugin interface ${PluginApi.VERSION}; $it is not compatible")
        }
        val main = text("main", false)?.also { if (!it.endsWith(".js") || it.contains('/')) err(map["main"]?.second, "main", "a .js file next to the manifest") }

        val perms = map["permissions"]?.second
        var events = emptyList<String>()
        var actions = emptyList<String>()
        var fetch = emptyList<String>()
        var timers = false
        var storage = false
        var history = emptyList<String>()
        var mqtt = emptyList<String>()
        var reads = emptyList<String>()
        var emits = emptyList<String>()
        var listens = emptyList<String>()
        var ui = emptyList<String>()
        var bluetooth = false
        var files = emptyList<String>()
        var signin = false
        var food = false
        fun flag(p: Map<String, Pair<Node, Node?>>, key: String): Boolean = p[key]?.second?.let { n ->
            when ((n as? ScalarNode)?.value?.trim()) { "true" -> true; "false" -> false; else -> { err(n, "permissions.$key", "true or false"); false } }
        } ?: false
        if (perms != null) {
            if (perms !is MappingNode) err(perms, "permissions", "a mapping with events and actions")
            else {
                val p = entries(perms)
                p.forEach { (k, v) -> if (k !in PERMISSION_FIELDS) err(v.first, "permissions.$k", "unknown field (known: ${PERMISSION_FIELDS.joinToString()})") }
                val kinds = EventKind.entries.map { it.name }.toSet() + JsTexts.LOCALE_KINDS + JsLifecycle.KINDS + JsCalendar.SOON + JsWorkout.KINDS
                events = list(p, "events", "permissions.events").mapNotNull { (k, n) -> k.takeIf { it in kinds } ?: run { err(n, "permissions.events", "unknown event kind $k"); null } }
                actions = list(p, "actions", "permissions.actions").mapNotNull { (a, n) ->
                    a.takeIf { ACTION.matches(it) } ?: run { err(n, "permissions.actions", "unknown action $a (watch.setSetting:<setting>, phone.notify)"); null }
                }
                fetch = list(p, "fetch", "permissions.fetch").mapNotNull { (h, n) ->
                    h.takeIf { JsFetch.validHost(it) } ?: run { err(n, "permissions.fetch", "a host name in lower case (api.example.com), no scheme, path, port or IP address: $h"); null }
                }.distinct()
                mqtt = list(p, "mqtt", "permissions.mqtt").mapNotNull { (t, n) ->
                    t.trim('/').takeIf { JsMqtt.validPrefix(it) } ?: run { err(n, "permissions.mqtt", "a topic prefix of letters, digits, _ and - levels (pulsesquared/myplugin), no wildcard: $t"); null }
                }.distinct()
                reads = list(p, "reads", "permissions.reads").mapNotNull { (k, n) ->
                    k.takeIf { JsState.use(it) != null } ?: run { err(n, "permissions.reads", "a kind of data (${JsState.USES.joinToString { it.name }}): $k"); null }
                }.distinct()
                fun names(key: String) = list(p, key, "permissions.$key").mapNotNull { (n, node) ->
                    n.takeIf { JsMessages.validName(it) } ?: run { err(node, "permissions.$key", "a message name: lower case letters, digits, . and _, starting with a letter, at most ${JsMessages.MAX_NAME} characters (stress.detected): $n"); null }
                }.distinct()
                emits = names("emits")
                listens = names("listens")
                timers = flag(p, "timers")
                storage = flag(p, "storage")
                bluetooth = flag(p, "bluetooth")
                history = list(p, "history", "permissions.history").mapNotNull { (k, n) ->
                    k.takeIf { it in JsHistory.KINDS } ?: run { err(n, "permissions.history", "a record kind (${JsHistory.KINDS.keys.joinToString()}): $k"); null }
                }.distinct()
                ui = list(p, "ui", "permissions.ui").mapNotNull { (k, n) ->
                    k.takeIf { it in JsUi.PLACES } ?: run { err(n, "permissions.ui", "where its blocks show (${JsUi.PLACES.joinToString()}): $k"); null }
                }.distinct()
                files = list(p, "files", "permissions.files").mapNotNull { (k, n) ->
                    k.takeIf { it in JsWorkoutFile.KINDS } ?: run { err(n, "permissions.files", "the records it reads as files (${JsWorkoutFile.KINDS.joinToString()}): $k"); null }
                }.distinct()
                files.filter { it !in history }.forEach { err(p["files"]?.second, "permissions.files", "$it needs $it under permissions.history too") }
                signin = flag(p, "signin")
                food = p["food"]?.second?.let { n ->
                    ((n as? ScalarNode)?.value?.trim() == JsFood.WRITE).also { if (!it) err(n, "permissions.food", "write (to write food entries; reading them is food under permissions.history)") }
                } ?: false
                if (signin && fetch.isEmpty()) err(p["signin"]?.second, "permissions.signin", "needs the sign-in page's host under permissions.fetch")
            }
        }

        val strings = mutableMapOf<String, Map<String, String>>()
        map["strings"]?.second?.let { s ->
            if (s !is MappingNode) err(s, "strings", "a mapping of language tags (en: ..., nl: ...)")
            else entries(s).forEach { (lang, pair) ->
                val table = pair.second
                if (table !is MappingNode) err(table ?: pair.first, "strings.$lang", "a mapping of keys to texts")
                else strings[lang] = entries(table).mapNotNull { (k, v) -> (v.second as? ScalarNode)?.value?.let { k to it } ?: run { err(v.first, "strings.$lang.$k", "a text"); null } }.toMap()
            }
        }

        val settings = SettingFieldsParser.parse(map["settings"]?.second, file, "settings", errors, perWatch = true)
        val uses = list(map, "uses", "uses").mapNotNull { (k, n) -> k.takeIf { Manifest.validId(it) } ?: run { err(n, "uses", "a variable key of pack.yaml"); null } }
        uses.filter { u -> settings.any { it.key == u } }.forEach { err(map["uses"]?.second, "uses", "$it is also one of its settings: give one another key") }

        // CALENDAR_EVENT_SOON: the read CALENDAR (its permission) and the lead times.
        val leads = map["calendarLeadMinutes"]?.second?.let { n ->
            if (n !is SequenceNode) { err(n, "calendarLeadMinutes", "a list of minutes ([10] or [10, 60])"); return@let emptyList<Int>() }
            val v = n.value.mapNotNull { x -> (x as? ScalarNode)?.value?.trim()?.toIntOrNull()?.takeIf { it in 0..JsCalendar.MAX_LEAD } ?: run { err(x, "calendarLeadMinutes", "whole minutes from 0 to ${JsCalendar.MAX_LEAD}"); null } }
            if (v.size > JsCalendar.MAX_LEADS) err(n, "calendarLeadMinutes", "at most ${JsCalendar.MAX_LEADS} values")
            v.distinct()
        }.orEmpty()
        if (JsCalendar.SOON in events) {
            if (JsCalendar.KIND !in reads) err(map["permissions"]?.second, "permissions.reads", "${JsCalendar.SOON} needs ${JsCalendar.KIND} under permissions.reads")
            if (leads.isEmpty()) err(map["permissions"]?.second, "calendarLeadMinutes", "${JsCalendar.SOON} needs calendarLeadMinutes: [10] (minutes before the event)")
        }

        map["provides"]?.second?.let { n ->
            if (n !is MappingNode) err(n, "provides", "a mapping with facts, conditions, moments, triggers, actions, suggestions, calendars or content")
            else entries(n).forEach { (k, v) -> if (k !in PROVIDES_FIELDS) err(v.first, "provides.$k", "unknown field (known: ${PROVIDES_FIELDS.joinToString()})") }
        }
        val routines = ManifestRoutines.parse(map["provides"]?.second, file, errors)
        val calendars = calendars(map["provides"]?.second, file, errors, spi)
        val content = content(map["provides"]?.second, file, errors, spi)
        val beta = map["beta"]?.second?.let { n ->
            when ((n as? ScalarNode)?.value?.trim()) { "true" -> true; "false" -> false; else -> { err(n, "beta", "true or false"); false } }
                .also { if (it && spi != null && !PluginApi.atLeast(spi, Manifest.BETA_SINCE)) err(n, "beta", "needs spi: ${Manifest.BETA_SINCE} or newer") }
        } ?: false

        if (errors.isNotEmpty() || id == null || name == null || version == null || spi == null) return ManifestResult.Invalid(errors)
        return ManifestResult.Ok(Manifest(id, name, version, spi, main ?: Manifest.DEFAULT_MAIN, text("description", false).orEmpty(), text("author", false).orEmpty(), events, actions, strings, settings, uses, fetch, timers, storage, history, mqtt, reads, emits, listens, leads, ui, bluetooth, calendars, routines, content, files, signin, food, beta))
    }

    /** `provides.calendars` ([ManifestCalendar]); every error names the file, line and field. */
    private fun calendars(node: Node?, file: String, errors: MutableList<ManifestError>, spi: String?): List<ManifestCalendar> {
        val list = roleList(node, "calendars", file, errors, spi, ManifestCalendar.MAX) ?: return emptyList()
        fun err(n: Node?, f: String, message: String) { errors += ManifestError(file, n?.startMark?.line?.plus(1), f, message) }
        val out = mutableListOf<ManifestCalendar>()
        list.value.forEachIndexed { i, item ->
            val at = "provides.calendars[$i]"
            val m = roleItem(item, at, ManifestCalendar.FIELDS, file, errors) ?: return@forEachIndexed
            val id = roleId(m, item, at, out.map { it.id }, file, errors) ?: return@forEachIndexed
            val name = (m["name"]?.second as? ScalarNode)?.value?.trim()?.ifEmpty { null }
            if (name == null) err(m["name"]?.second ?: item, "$at.name", "missing (a text, or a key of its strings)")
            out += ManifestCalendar(id, name ?: id)
        }
        return out
    }

    /** `provides.content` ([ManifestContent]): each entry's slots are kinds a plugin may fill; every error names the file, line and field. */
    private fun content(node: Node?, file: String, errors: MutableList<ManifestError>, spi: String?): List<ManifestContent> {
        val list = roleList(node, "content", file, errors, spi, ManifestContent.MAX, ManifestContent.SINCE) ?: return emptyList()
        fun err(n: Node?, f: String, message: String) { errors += ManifestError(file, n?.startMark?.line?.plus(1), f, message) }
        val out = mutableListOf<ManifestContent>()
        list.value.forEachIndexed { i, item ->
            val at = "provides.content[$i]"
            val m = roleItem(item, at, ManifestContent.FIELDS, file, errors) ?: return@forEachIndexed
            val slotsNode = m["slots"]?.second
            if (slotsNode !is SequenceNode || slotsNode.value.isEmpty()) { err(slotsNode ?: item, "$at.slots", "a list of slot kinds: ${CONTENT_KINDS.joinToString()}"); return@forEachIndexed }
            val slots = slotsNode.value.mapNotNull { n ->
                val k = (n as? ScalarNode)?.value?.trim()
                if (k == null || k !in CONTENT_KINDS) { err(n, "$at.slots", "one of ${CONTENT_KINDS.joinToString()} (plugins fill these so far)"); null } else k
            }.distinct()
            val name = (m["name"]?.second as? ScalarNode)?.value?.trim().orEmpty()
            if (slots.isNotEmpty()) out += ManifestContent(slots, name)
        }
        return out
    }

    /** The slot kinds a JS plugin may fill ([io.github.excusemi.pulsesquared.plugin.api.ContentSlots.FOR_PLUGINS]). */
    private val CONTENT_KINDS = io.github.excusemi.pulsesquared.plugin.api.ContentSlots.KINDS.filter { it in io.github.excusemi.pulsesquared.plugin.api.ContentSlots.FOR_PLUGINS }

    /** The list under `provides.<role>` of interface [since] (0.4.19 by default); null when absent or not a list (an error then). */
    private fun roleList(node: Node?, role: String, file: String, errors: MutableList<ManifestError>, spi: String?, max: Int, since: String = "0.4.19"): SequenceNode? {
        if (node !is MappingNode) return null
        val list = entries(node)[role]?.second ?: return null
        fun err(n: Node?, f: String, message: String) { errors += ManifestError(file, n?.startMark?.line?.plus(1), f, message) }
        if (spi != null && !PluginApi.atLeast(spi, since)) err(list, "provides.$role", "needs spi: $since or newer")
        if (list !is SequenceNode) { err(list, "provides.$role", "a list (- id: ..., name: ...)"); return null }
        if (list.value.size > max) err(list, "provides.$role", "at most $max")
        return list
    }

    private fun roleItem(item: Node, at: String, fields: Set<String>, file: String, errors: MutableList<ManifestError>): Map<String, Pair<Node, Node?>>? {
        if (item !is MappingNode) { errors += ManifestError(file, item.startMark?.line?.plus(1), at, "a mapping with id and name"); return null }
        val m = entries(item)
        m.forEach { (k, v) -> if (k !in fields) errors += ManifestError(file, v.first.startMark?.line?.plus(1), "$at.$k", "unknown field (known: ${fields.sorted().joinToString()})") }
        return m
    }

    private fun roleId(m: Map<String, Pair<Node, Node?>>, item: Node, at: String, taken: List<String>, file: String, errors: MutableList<ManifestError>): String? {
        fun err(n: Node?, f: String, message: String) { errors += ManifestError(file, n?.startMark?.line?.plus(1), f, message) }
        val id = (m["id"]?.second as? ScalarNode)?.value?.trim()
        if (id == null) { err(item, "$at.id", "missing"); return null }
        if (!Manifest.validId(id)) { err(m["id"]?.second, "$at.id", "lower case letters, digits and _ (at most 40)"); return null }
        if (id in taken) err(m["id"]?.second, "$at.id", "$id twice")
        return id
    }

    /**
     * The name, version and plugin interface of a manifest read leniently: also one this app refuses (built for another
     * interface, a field it no longer knows), so the page and the log can still name it and say why it does not run.
     * Null when it is no YAML mapping.
     */
    fun header(text: String): ManifestHeader? {
        val root = mapping(text, Manifest.FILE).first ?: return null
        val map = entries(root)
        fun scalar(key: String) = (map[key]?.second as? ScalarNode)?.value?.trim()?.ifEmpty { null }
        return ManifestHeader(scalar("name"), scalar("version"), scalar("spi"))
    }

    /** [text] as a YAML mapping, else null and the error (file and line). */
    internal fun mapping(text: String, file: String): Pair<MappingNode?, ManifestError?> {
        val root = try {
            val settings = LoadSettings(label = file)
            Composer(settings, ParserImpl(settings, StreamReader(settings, text))).getSingleNode()
        } catch (e: MarkedYamlEngineException) {
            return null to ManifestError(file, e.problemMark?.line?.plus(1), null, e.problem ?: "not YAML")
        } catch (e: Exception) {
            return null to ManifestError(file, null, null, e.message ?: "not YAML")
        }
        return (root as? MappingNode)?.let { it to null } ?: (null to ManifestError(file, root?.startMark?.line?.plus(1), null, "a mapping of fields (id: ..., name: ...)"))
    }

    /** The fields of [node] by key: the key node (for its line) and the value node. */
    internal fun entries(node: MappingNode): Map<String, Pair<Node, Node?>> =
        node.value.associate { t -> ((t.keyNode as? ScalarNode)?.value ?: "?") to (t.keyNode to t.valueNode) }
}
