package io.github.excusemi.pulsesquared.catalog

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * One watch family's profile: [match] are parts of the watch name, [buttons] the place of each button (A to D),
 * [variants] the colour variants the person picks the exact model from (the watch reports only its family),
 * [module] the number of its manual, [pairing] the steps that put it in pairing mode.
 */
data class FamilyProfile(
    val id: String,
    val match: List<String>,
    val buttons: Map<String, String>,
    val measurements: Map<String, FamilyMeasurement>,
    val variants: List<WatchVariant> = emptyList(),
    val module: String? = null,
    val pairing: List<StartStep> = emptyList(),
    val battery: FamilyBattery? = null,
) {
    /** The family's entry for [id]; null when the profile does not say (unknown, kept as before). */
    fun of(id: String): FamilyMeasurement? = measurements[id]
}

/**
 * How a family's battery charges ([charging]: "solar", "usb") and the level its own LOW mark stands for in percent
 * ([low]: a watch that reads its battery in steps calls its lowest step LOW, above the app's own 15 %).
 */
data class FamilyBattery(val charging: List<String> = emptyList(), val low: Int? = null) {
    /** Light is its only charger: a low battery means "put it in the light", not "charge it". */
    val solarOnly: Boolean get() = "solar" in charging && charging.none { it != "solar" }

    companion object {
        val CHARGERS = setOf("solar", "usb")
    }
}

enum class Gathering { AUTO, MANUAL, DURING_ACTIVITY }

/** When it is gathered. */
enum class When { INTERVAL, CONTINUOUS, OVERNIGHT, AFTER_WAKING, DAILY, AFTER_ACTIVITY, IN_ACTIVITY, ON_DEMAND, ON_READ }

/** One measurement on one family; null fields are unknown. */
data class FamilyMeasurement(
    val supported: Boolean?,
    val gathering: Gathering? = null,
    val whenGathered: When? = null,
    /** For [When.INTERVAL]. */
    val minutes: Int? = null,
    /** Conditions on settings of [SettingsCatalog], each must hold. */
    val requirements: List<Cond> = emptyList(),
    val history: List<HistoryMinimum> = emptyList(),
    /** How to start it on the watch ([Gathering.MANUAL]). */
    val steps: List<StartStep> = emptyList(),
    /** Minutes after the event until the watch has it; null: with the next read. */
    val availableAfter: IntRange? = null,
)

/** At least [count] [of] in the last [inDays] days, the last one among them when [includesLast]. */
data class HistoryMinimum(val count: Int, val of: String, val inDays: Int, val includesLast: Boolean = false)

/** Press [button], then [then]; without a button, [text] is a thing to do. */
/** One step: press [button] then [then], or do [text]; [lang] the same words per language tag ("nl"), English being [then] or [text]. */
data class StartStep(val button: String?, val then: String? = null, val text: String? = null, val lang: Map<String, String> = emptyMap())

/**
 * The family profiles (assets/definitions/watch-families.json), laid user over official over built-in: a layer replaces a
 * family's measurement entries by id and adds families. A layer that does not parse, has a newer schema or fails
 * [problems] is left out, so the built-in file always stays in use. Official and user files sit in the app's files
 * folder (definitions/official, definitions/user); [DefinitionsUpdate] writes the official one. An official file whose
 * [version] is not above the built-in one (an app update brought a newer set) is left out.
 */
object FamilyProfiles {
    const val SCHEMA = 1
    const val ASSET = "definitions/watch-families.json"
    private const val FILE = "watch-families.json"

    @Volatile private var loaded: List<FamilyProfile>? = null

    /** The profiles in use: built-in from the app's assets with the layers of the files folder. */
    fun get(context: Context): List<FamilyProfile> = loaded ?: run {
        val builtIn = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        val official = officialFile(context).takeIf { it.isFile }?.readText()?.takeIf { newer(it, builtIn) }
        layered(builtIn, official, File(context.filesDir, "definitions/user/$FILE").takeIf { it.isFile }?.readText()).first.also { loaded = it }
    }

    fun builtIn(context: Context): String = context.assets.open(ASSET).bufferedReader().use { it.readText() }

    fun officialFile(context: Context) = File(context.filesDir, "definitions/official/$FILE")

    /** The set's version (top-level "version"); 0 when it has none or does not parse. */
    fun version(text: String): Int = runCatching { JsonParser.parseString(text).asJsonObject.int("version") }.getOrNull() ?: 0

    private fun newer(text: String, than: String) = version(text) > version(than)

    /**
     * Why [candidate] may not replace the official set, or null when it may: it must parse with a known schema, say
     * [expectedVersion] and be newer than the set in use ([builtIn] or the newer [current]), keep every family id of
     * both, and have no [problems] laid over [builtIn].
     */
    fun refusal(candidate: String, expectedVersion: Int, builtIn: String, current: String?): String? = runCatching {
        val families = parse(candidate)
        val version = version(candidate)
        val inUse = listOfNotNull(builtIn, current).maxOf { version(it) }
        if (version != expectedVersion) return "the file says version $version, the signed index $expectedVersion"
        if (version <= inUse) return "version $version is not newer than $inUse in use"
        val ids = families.map { it.id }.toSet()
        val lost = listOfNotNull(builtIn, current).flatMap { t -> parse(t).map { it.id } }.distinct().filter { it !in ids }
        if (lost.isNotEmpty()) return "families missing: " + lost.joinToString()
        problems(families).ifEmpty { problems(merge(parse(builtIn), families)) }.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }.getOrElse { it.message ?: it.javaClass.simpleName }

    /** Drop the loaded profiles, so the next [get] reads the files again (after a refresh). */
    fun reload() { loaded = null }

    /** For tests and screens without a context. */
    fun set(profiles: List<FamilyProfile>) { loaded = profiles }

    fun family(profiles: List<FamilyProfile>, watchName: String): FamilyProfile? =
        profiles.firstOrNull { f -> watchName.isNotBlank() && f.match.any { watchName.contains(it, ignoreCase = true) } }

    /** The profiles and the layers left out, with why. */
    fun layered(builtIn: String, official: String? = null, user: String? = null): Pair<List<FamilyProfile>, List<String>> {
        var profiles = parse(builtIn)
        problems(profiles).let { require(it.isEmpty()) { "built-in family profiles: " + it.joinToString("; ") } }
        val refused = mutableListOf<String>()
        for ((name, text) in listOf("official" to official, "user" to user)) {
            if (text == null) continue
            runCatching {
                val merged = merge(profiles, parse(text))
                problems(merged).let { require(it.isEmpty()) { it.joinToString("; ") } }
                merged
            }.onSuccess { profiles = it }.onFailure { refused += "$name: ${it.message}" }
        }
        return profiles to refused
    }

    private fun merge(base: List<FamilyProfile>, layer: List<FamilyProfile>): List<FamilyProfile> {
        val out = LinkedHashMap(base.associateBy { it.id })
        for (f in layer) {
            val b = out[f.id]
            out[f.id] = if (b == null) f else b.copy(
                match = f.match.ifEmpty { b.match }, buttons = b.buttons + f.buttons, measurements = b.measurements + f.measurements,
                variants = WatchVariants.merge(b.variants, f.variants),
                module = f.module ?: b.module, pairing = f.pairing.ifEmpty { b.pairing },
                battery = f.battery ?: b.battery,
            )
        }
        return out.values.toList()
    }

    /**
     * What is wrong, in words: unknown measurement ids, requirements naming settings that do not exist, steps with
     * buttons the family does not name, an unsupported one that says how; and the
 * variants' problems ([WatchVariants.problems]).
     */
    fun problems(profiles: List<FamilyProfile>, settingIds: Set<String> = SettingsCatalog.ALL.map { it.id }.toSet()): List<String> {
        val out = mutableListOf<String>()
        profiles.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { out += "family $it: listed twice" }
        for (f in profiles) for ((id, m) in f.measurements) {
            val at = "${f.id} $id"
            if (Measurements.find(id) == null) out += "$at: unknown measurement"
            for (c in m.requirements) {
                Conditions.settingsIn(c).filter { it !in settingIds }.forEach { out += "$at: requirement names unknown setting $it" }
                Conditions.capabilitiesIn(c).filter { it !in Capabilities.KNOWN }.forEach { out += "$at: unknown capability $it" }
                Conditions.appStatesIn(c).filter { it !in AppStates.KNOWN }.forEach { out += "$at: unknown app state $it" }
            }
            m.history.filter { it.count <= 0 || it.inDays < it.count }.forEach { out += "$at: history minimum $it is not possible" }
            m.steps.forEach { s ->
                if (s.button == null && s.text.isNullOrBlank()) out += "$at: an empty step"
                if (s.button != null && s.button !in f.buttons) out += "$at: button ${s.button} has no place in ${f.id}"
            }
            if (m.supported == false && (m.gathering != null || m.steps.isNotEmpty() || m.requirements.isNotEmpty())) out += "$at: not supported, yet says how"
        }
        for (f in profiles) {
            f.pairing.forEach { s ->
                if (s.button == null && s.text.isNullOrBlank()) out += "${f.id} pairing: an empty step"
                s.lang.filterValues { it.isBlank() }.keys.forEach { out += "${f.id} pairing: an empty $it text" }
                if (s.button != null && s.button !in f.buttons) out += "${f.id} pairing: button ${s.button} has no place in ${f.id}"
            }
            f.battery?.let { bat ->
                bat.charging.filter { it !in FamilyBattery.CHARGERS }.forEach { out += "${f.id} battery: unknown charging $it" }
                if (bat.low != null && bat.low !in 1..50) out += "${f.id} battery: low ${bat.low} is not 1 to 50"
            }
            if (f.module != null && !(f.module.length == 4 && f.module.all { it in '0'..'9' })) out += "${f.id}: module ${f.module} is not 4 digits"
        }
        return out + WatchVariants.problems(profiles)
    }

    fun parse(text: String): List<FamilyProfile> {
        val o = JsonParser.parseString(text).asJsonObject
        val schema = o.int("schema") ?: error("no schema")
        require(schema <= SCHEMA) { "schema $schema is newer than $SCHEMA" }
        require(o.str("kind") == "watch-families") { "not a watch families file" }
        return o.arr("families")?.map { e ->
            val f = e.asJsonObject
            FamilyProfile(
                id = f.need("id"),
                match = f.arr("match")?.map { it.asString }.orEmpty(),
                buttons = f.obj("buttons")?.entrySet()?.associate { (k, v) -> k to v.asString }.orEmpty(),
                measurements = f.obj("measurements")?.entrySet()?.associate { (k, v) -> k to measurement(k, v.asJsonObject) }.orEmpty(),
                variants = f.arr("variants")?.map { WatchVariants.parse(f.need("id"), it.asJsonObject) }.orEmpty(),
                module = f.str("module"),
                pairing = f.arr("pairing")?.map(::step).orEmpty(),
                battery = f.obj("battery")?.let { b -> FamilyBattery(b.arr("charging")?.map { it.asString }.orEmpty(), b.int("low")) },
            )
        }.orEmpty()
    }

    private fun measurement(id: String, m: JsonObject) = FamilyMeasurement(
        supported = m.get("supported")?.takeIf { !it.isJsonNull }?.asBoolean,
        gathering = m.str("gathering")?.let { g -> Gathering.entries.firstOrNull { it.name == g } ?: error("$id: unknown gathering $g") },
        whenGathered = m.str("when")?.let { w -> When.entries.firstOrNull { it.name.equals(w, ignoreCase = true) } ?: error("$id: unknown when $w") },
        minutes = m.int("minutes"),
        requirements = m.arr("requirements")?.map(::cond).orEmpty(),
        history = m.arr("history")?.map { e -> e.asJsonObject.let { HistoryMinimum(it.int("count") ?: 0, it.need("of"), it.int("inDays") ?: 0, it.get("includesLast")?.asBoolean ?: false) } }.orEmpty(),
        steps = m.arr("steps")?.map(::step).orEmpty(),
        availableAfter = m.obj("availableAfter")?.let { (it.int("min") ?: 0)..(it.int("max") ?: 0) },
    )

    private fun step(e: JsonElement) = e.asJsonObject.let { o ->
        val lang = o.get("lang")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()
            ?.associate { (tag, v) -> tag to (if (v.isJsonPrimitive) v.asString else "") }.orEmpty()
        StartStep(o.str("press"), o.str("then"), o.str("do"), lang)
    }

    /**
     * A condition of the settings catalog's language ([Cond]) as JSON: `{"eq": id, "value": v}`, `{"in": id, "values": [..]}`,
     * `{"range": id, "min": a, "max": b}`, `{"capability": name}`, `{"firmware": {"min", "max"}}`, `{"app": key, "value": v}`,
     * `{"and": [..]}`, `{"or": [..]}`, `{"not": {..}}`.
     */
    fun cond(e: JsonElement): Cond {
        val o = e.asJsonObject
        return when {
            o.has("eq") -> Cond.Eq(o.need("eq"), value(o.get("value") ?: error("eq without value")))
            o.has("in") -> Cond.In(o.need("in"), o.arr("values")?.map(::value)?.toSet() ?: error("in without values"))
            o.has("range") -> Cond.Range(o.need("range"), o.int("min") ?: error("range without min"), o.int("max") ?: error("range without max"))
            o.has("capability") -> Cond.Capability(o.need("capability"))
            o.has("firmware") -> o.obj("firmware")!!.let { Cond.Firmware(it.str("min"), it.str("max")) }
            o.has("app") -> Cond.AppState(o.need("app"), o.get("value")?.let(::value) ?: true)
            o.has("and") -> Cond.And(o.arr("and")!!.map(::cond))
            o.has("or") -> Cond.Or(o.arr("or")!!.map(::cond))
            o.has("not") -> Cond.Not(cond(o.get("not")))
            else -> error("unknown condition ${o.keySet()}")
        }
    }

    private fun value(e: JsonElement): Any {
        val p = e.asJsonPrimitive
        return when {
            p.isBoolean -> p.asBoolean
            p.isNumber -> p.asDouble.let { d -> if (d == Math.floor(d) && Math.abs(d) < Int.MAX_VALUE) d.toInt() else d }
            else -> p.asString
        }
    }

    private fun JsonObject.str(k: String): String? = get(k)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.int(k: String): Int? = get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
    private fun JsonObject.arr(k: String): JsonArray? = get(k)?.takeIf { it.isJsonArray }?.asJsonArray
    private fun JsonObject.obj(k: String): JsonObject? = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.need(k: String): String = str(k) ?: error("missing $k")
}
