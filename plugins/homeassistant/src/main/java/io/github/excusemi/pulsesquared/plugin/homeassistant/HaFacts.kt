package io.github.excusemi.pulsesquared.plugin.homeassistant

import io.github.excusemi.pulsesquared.plugin.api.ConditionSpec
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How a mapping compares an entity's state with its value. */
enum class FactOp(val wire: String, val sign: String) {
    EQUALS("equals", "="), NOT_EQUALS("not_equals", "≠"), GREATER("greater", ">");

    companion object {
        fun of(wire: String?) = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One fact the person maps from a Home Assistant entity ("Someone home" = `zone.home` greater than 0): a condition the
 * app offers in its "When" rules under the plugin's name. [id] is the condition's id (`f1`, `f2`, ...), kept when the
 * mapping is edited so a rule that uses it stays.
 */
data class FactMapping(val id: String, val name: String, val entity: String, val op: FactOp, val value: String) {
    /** "zone.home > 0". */
    val describe: String get() = "$entity ${op.sign} $value"

    fun spec() = ConditionSpec(id, name, describe)

    /**
     * The fact for the entity's [state]: null (not known) for no state, `unknown`, `unavailable`, or a comparison of
     * numbers where one is not a number. Text compares without case and outer spaces.
     */
    fun evaluate(state: String?): Boolean? {
        val s = state?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in NOT_KNOWN } ?: return null
        return when (op) {
            FactOp.EQUALS -> s.equals(value.trim(), ignoreCase = true)
            FactOp.NOT_EQUALS -> !s.equals(value.trim(), ignoreCase = true)
            FactOp.GREATER -> {
                val a = s.toDoubleOrNull() ?: return null
                val b = value.trim().replace(',', '.').toDoubleOrNull() ?: return null
                a > b
            }
        }
    }

    companion object {
        val NOT_KNOWN = setOf("unknown", "unavailable", "none")
    }
}

/** The mappings as kept in the plugin's storage (one JSON list), and their checks. Pure apart from the storage. */
object FactMappings {
    const val KEY = "facts.mappings"
    const val MAX = 20
    val ENTITY = Regex("[a-z0-9_]+\\.[a-z0-9_]+")

    fun load(storage: PluginStorage?): List<FactMapping> = parse(storage?.get(KEY))

    fun save(storage: PluginStorage?, list: List<FactMapping>) {
        if (list.isEmpty()) storage?.delete(KEY) else storage?.put(KEY, write(list))
    }

    fun write(list: List<FactMapping>): String = Json.write(list.map { mapOf("id" to it.id, "name" to it.name, "entity" to it.entity, "op" to it.op.wire, "value" to it.value) })

    fun parse(text: String?): List<FactMapping> {
        val list = text?.let { runCatching { JsonReader.read(it) }.getOrNull() } as? List<*> ?: return emptyList()
        return list.mapNotNull { e ->
            val m = e as? Map<*, *> ?: return@mapNotNull null
            val id = m["id"] as? String ?: return@mapNotNull null
            val op = FactOp.of(m["op"] as? String) ?: return@mapNotNull null
            FactMapping(id, m["name"] as? String ?: id, m["entity"] as? String ?: return@mapNotNull null, op, m["value"] as? String ?: "")
        }.filter { ConditionSpec.ID.matches(it.id) }.distinctBy { it.id }.take(MAX)
    }

    /** The key ([HaTexts]) of what is wrong with a new mapping, null when it can be added. */
    fun problem(list: List<FactMapping>, name: String, entity: String, op: FactOp, value: String): String? = when {
        list.size >= MAX -> "facts_problem_max"
        name.isBlank() -> "facts_problem_name"
        !ENTITY.matches(entity.trim()) -> "facts_problem_entity"
        value.isBlank() -> "facts_problem_value"
        op == FactOp.GREATER && value.trim().replace(',', '.').toDoubleOrNull() == null -> "facts_problem_number"
        else -> null
    }

    /** A new mapping's id: the first `f<n>` not taken (an id of a removed mapping is given again only after a restart of the list). */
    fun nextId(list: List<FactMapping>): String = generateSequence(1) { it + 1 }.map { "f$it" }.first { id -> list.none { it.id == id } }
}

/**
 * The facts at run time: declared to the app ([PluginHost.declareConditions]), the entities' states followed through
 * Home Assistant's websocket (`subscribe_entities`, the connection the plugin already has), and each change of a fact
 * set in the app ([PluginHost.setCondition]) with a log line. Without the websocket (a broker only, no address and
 * token) or while it is down, every fact is unknown.
 */
class HaFacts(
    private val host: () -> PluginHost?,
    private val channel: () -> HaChannel?,
    private val log: (String) -> Unit,
) {
    private val states = ConcurrentHashMap<String, String>()
    @Volatile private var sub: Int? = null
    @Volatile var mappings: List<FactMapping> = emptyList()
        private set
    private val _values = MutableStateFlow<Map<String, Boolean?>>(emptyMap())

    /** Each mapping's fact now (by id; absent or null: not known), for the plugin's page. */
    val values: StateFlow<Map<String, Boolean?>> get() = _values

    /** Loads the mappings and declares them (the plugin turned on). */
    fun start(storage: PluginStorage?) {
        mappings = FactMappings.load(storage)
        declare()
    }

    private fun declare() { runCatching { host()?.declareConditions(mappings.map { it.spec() }) } }

    /** The person changed the list: kept, declared, followed again. */
    fun setMappings(storage: PluginStorage?, list: List<FactMapping>) {
        mappings = list
        FactMappings.save(storage, list)
        declare()
        log("facts: " + list.joinToString { "${it.id} ${it.describe}" }.ifEmpty { "none" })
        _values.value = _values.value.filterKeys { k -> list.any { it.id == k } }
        if (channel()?.ready == true) follow() else recompute()
    }

    /** The websocket is up: follow the mapped entities (their states now come first). */
    fun onReady() = follow()

    /** The websocket is down (or the plugin stops): every fact is unknown until it is back. */
    fun onLost() {
        sub = null
        states.clear()
        recompute()
    }

    private fun follow() {
        val ch = channel() ?: return
        sub?.let { runCatching { ch.unsubscribe(it) } }
        sub = null
        states.clear()
        val entities = mappings.map { it.entity }.distinct()
        if (entities.isEmpty()) { recompute(); return }
        sub = ch.subscribe(mapOf("type" to "subscribe_entities", "entity_ids" to entities)) { e -> handle(e) }
        if (sub == null) log("facts: could not follow ${entities.size} entities")
        recompute()
    }

    /**
     * One event of `subscribe_entities`: `a` the entities with their state (`s`) at the start, `c` changes
     * (`+` with a new `s`), `r` removed entities.
     */
    fun handle(event: Map<String, Any?>) {
        (event["a"] as? Map<*, *>)?.forEach { (id, v) -> ((v as? Map<*, *>)?.get("s"))?.let { states[id.toString()] = it.toString() } }
        (event["c"] as? Map<*, *>)?.forEach { (id, v) ->
            (((v as? Map<*, *>)?.get("+") as? Map<*, *>)?.get("s"))?.let { states[id.toString()] = it.toString() }
        }
        (event["r"] as? List<*>)?.forEach { states.remove(it.toString()) }
        recompute()
    }

    @Synchronized
    private fun recompute() {
        val before = _values.value
        val now = mappings.associate { m -> m.id to m.evaluate(states[m.entity]) }
        _values.value = now
        val h = host() ?: return
        for (m in mappings) {
            val v = now[m.id]
            if (m.id in before && before[m.id] == v) continue
            val r = runCatching { h.setCondition(m.id, v) }.getOrNull()
            log("fact ${m.id} (${m.describe}): ${word(v)}" + (states[m.entity]?.let { ", state $it" } ?: "") +
                if (r is PluginResult.Failed) ", not set: ${r.message}" else "")
        }
    }

    private fun word(v: Boolean?) = when (v) { true -> "yes"; false -> "no"; null -> "unknown" }
}
