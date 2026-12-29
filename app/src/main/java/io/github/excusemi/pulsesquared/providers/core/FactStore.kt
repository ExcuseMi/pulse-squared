package io.github.excusemi.pulsesquared.providers.core

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * One provider fact as kept: its [value] (null: the provider does not know), when it was worked out ([at]) and until
 * when it holds ([validUntil], null: until the provider says otherwise). Past [validUntil] it is stale: unknown.
 */
data class Fact(val key: String, val value: Boolean?, val at: Long, val validUntil: Long?) {
    fun stale(now: Long) = validUntil != null && now >= validUntil

    /** The value a rule sees at [now]: unknown once stale, never false. */
    fun current(now: Long): Boolean? = if (stale(now)) null else value
}

/**
 * A fact's value a rule sees changed: [value] null is unknown; [why] for the log ("stale", "new value"). [said]: what
 * the provider said last before this (also when it went stale since, before an app start or while it was forgotten); null: never known. A
 * trigger on the fact turning yes or no fires only when [value] differs from it ([edge]).
 */
data class FactChange(val key: String, val value: Boolean?, val before: Boolean?, val fact: Fact?, val why: String, val said: Boolean? = before) {
    /** A real turn of the fact: known now and not what the provider said last. */
    val edge: Boolean get() = value != null && value != said
}

/**
 * The providers' facts, app level: key (`<provider>/<condition>`) to value, time and validity. Pure apart from its
 * clock. A change of the value a rule sees (a new value, or one going stale) goes to [onChange] once: the app's side
 * turns it into a CONDITION_CHANGED event, which (debounced) rechecks the rules ([io.github.excusemi.pulsesquared.conditions.WhenFacts]).
 * A fact that goes stale changes only when [expire] runs (at [nextExpiry]).
 */
class FactStore(private val clock: () -> Long = System::currentTimeMillis) {
    private val facts = ConcurrentHashMap<String, Fact>()
    /** The value last told by [onChange] per key: a change is only a change against it. */
    private val told = ConcurrentHashMap<String, Optional>()
    /**
     * What a forgotten fact ([removeAll]) said last, per key: when its provider sets it again (a plugin that starts
     * after the app's start), the same value is no turn for a trigger.
     */
    private val gone = ConcurrentHashMap<String, Optional>()
    /** Keys known from before the app's start ([restore]) that their provider has not set again since. */
    private val restored = ConcurrentHashMap.newKeySet<String>()
    private val _all = MutableStateFlow<Map<String, Fact>>(emptyMap())
    val all: StateFlow<Map<String, Fact>> = _all

    @Volatile var onChange: (List<FactChange>) -> Unit = {}

    /** Every fact after a change of any ([putAll], [removeAll]): kept by the app across a restart ([restore]). */
    @Volatile var onKept: (Collection<Fact>) -> Unit = {}

    private data class Optional(val v: Boolean?)

    /** Sets [key]; returns its change, if the value a rule sees changed. */
    fun put(key: String, value: Boolean?, validUntil: Long?, at: Long = clock()): FactChange? = putAll(mapOf(key to (value to validUntil)), at).firstOrNull()

    /**
     * Sets several facts at once (one provider's run): their changes are told together. [first]: the provider was not
     * asked until now, so a value is news to the rules but no turn ([FactChange.edge]).
     */
    fun putAll(values: Map<String, Pair<Boolean?, Long?>>, at: Long = clock(), first: Boolean = false): List<FactChange> {
        val changes = synchronized(this) {
            values.mapNotNull { (key, v) ->
                val f = Fact(key, v.first, at, v.second)
                val prev = facts.put(key, f)
                restored.remove(key)
                val goneSaid = gone.remove(key)
                val said = if (first) f.value else if (prev != null) prev.value else goneSaid?.v
                tell(f, f.current(clock()), "new value", said)
            }.also { publish() }
        }
        runCatching { onKept(facts.values.toList()) }
        if (changes.isNotEmpty()) runCatching { onChange(changes) }
        return changes
    }

    /**
     * The facts kept before the app's start ([onKept]): known again at once, without a change (a While or face case on
     * a fact holds from the start, a trigger does not fire again for a value it fired for). One without an end of its
     * own holds [RESTORED_MS] at most, until its provider speaks again. A fact set meanwhile is not replaced.
     */
    fun restore(saved: Collection<Fact>, now: Long = clock()) {
        synchronized(this) {
            saved.forEach { s ->
                if (facts.containsKey(s.key)) return@forEach
                val f = if (s.validUntil == null && s.value != null) s.copy(validUntil = now + RESTORED_MS) else s
                facts[f.key] = f
                restored += f.key
                told[f.key] = Optional(f.current(now))
            }
            publish()
        }
    }

    /**
     * Forgets the facts whose key starts with [prefix] (a calendar no longer shared): each one known goes unknown.
     * [keepRestored]: a fact kept from before the app's start that still holds stays until its provider speaks again or
     * it runs out (a plugin that is not running yet right after the start).
     */
    fun removeAll(prefix: String, keep: Set<String> = emptySet(), keepRestored: Boolean = false): List<FactChange> {
        val changes = synchronized(this) {
            val now = clock()
            facts.keys.filter { k ->
                k.startsWith(prefix) && k !in keep && !(keepRestored && k in restored && facts[k]?.current(now) != null)
            }.mapNotNull { k ->
                restored.remove(k)
                facts.remove(k)?.let { gone[k] = Optional(it.value) }
                val before = told.remove(k)?.v
                if (before != null) FactChange(k, null, before, null, "gone") else null
            }.also { publish() }
        }
        runCatching { onKept(facts.values.toList()) }
        if (changes.isNotEmpty()) runCatching { onChange(changes) }
        return changes
    }

    /** The facts that went stale since the last look: their change to unknown is told now. */
    fun expire(now: Long = clock()): List<FactChange> {
        val changes = synchronized(this) { facts.values.filter { it.stale(now) }.mapNotNull { tell(it, null, "stale") } }
        if (changes.isNotEmpty()) runCatching { onChange(changes) }
        return changes
    }

    /** The earliest moment a known fact goes stale, after [now]; null when none will. */
    fun nextExpiry(now: Long = clock()): Long? = facts.values.filter { it.value != null && it.validUntil != null && it.validUntil > now }.minOfOrNull { it.validUntil!! }

    fun fact(key: String): Fact? = facts[key]

    /** Every fact's value a rule sees at [now] (stale: null). */
    fun values(now: Long = clock()): Map<String, Boolean?> = facts.values.associate { it.key to it.current(now) }

    private fun tell(f: Fact, now: Boolean?, why: String, said: Boolean? = f.value): FactChange? {
        val before = told[f.key]
        if (before != null && before.v == now) return null
        told[f.key] = Optional(now)
        // The first value ever known is a change too; a first unknown is not (nothing was known before).
        if (before == null && now == null) return null
        return FactChange(f.key, now, before?.v, f, why, said)
    }

    private fun publish() { _all.value = HashMap(facts) }

    companion object {
        /** The app's facts. */
        val app = FactStore()

        /** How long a restored fact without an end of its own holds ([restore]). */
        const val RESTORED_MS = 30 * 60_000L

        /** [facts] as kept text. Pure. */
        fun encode(facts: Collection<Fact>): String = com.google.gson.JsonArray().apply {
            facts.sortedBy { it.key }.forEach { f ->
                add(com.google.gson.JsonObject().apply {
                    addProperty("k", f.key)
                    f.value?.let { addProperty("v", it) }
                    addProperty("at", f.at)
                    f.validUntil?.let { addProperty("until", it) }
                })
            }
        }.toString()

        /** The facts of [text] ([encode]); none when it does not read. Pure. */
        fun decode(text: String?): List<Fact> = runCatching {
            com.google.gson.JsonParser.parseString(text ?: return emptyList()).asJsonArray.mapNotNull { e ->
                runCatching {
                    val o = e.asJsonObject
                    Fact(o.get("k").asString, o.get("v")?.takeIf { !it.isJsonNull }?.asBoolean, o.get("at").asLong, o.get("until")?.takeIf { !it.isJsonNull }?.asLong)
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }
}
