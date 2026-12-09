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

/** A fact's value a rule sees changed: [value] null is unknown; [why] for the log ("stale", "new value"). */
data class FactChange(val key: String, val value: Boolean?, val before: Boolean?, val fact: Fact?, val why: String)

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
    private val _all = MutableStateFlow<Map<String, Fact>>(emptyMap())
    val all: StateFlow<Map<String, Fact>> = _all

    @Volatile var onChange: (List<FactChange>) -> Unit = {}

    private data class Optional(val v: Boolean?)

    /** Sets [key]; returns its change, if the value a rule sees changed. */
    fun put(key: String, value: Boolean?, validUntil: Long?, at: Long = clock()): FactChange? = putAll(mapOf(key to (value to validUntil)), at).firstOrNull()

    /** Sets several facts at once (one provider's run): their changes are told together. */
    fun putAll(values: Map<String, Pair<Boolean?, Long?>>, at: Long = clock()): List<FactChange> {
        val changes = synchronized(this) {
            values.mapNotNull { (key, v) ->
                val f = Fact(key, v.first, at, v.second)
                facts[key] = f
                tell(f, f.current(clock()), "new value")
            }.also { publish() }
        }
        if (changes.isNotEmpty()) runCatching { onChange(changes) }
        return changes
    }

    /** Forgets the facts whose key starts with [prefix] (a calendar no longer shared): each one known goes unknown. */
    fun removeAll(prefix: String, keep: Set<String> = emptySet()): List<FactChange> {
        val changes = synchronized(this) {
            facts.keys.filter { it.startsWith(prefix) && it !in keep }.mapNotNull { k ->
                facts.remove(k)
                val before = told.remove(k)?.v
                if (before != null) FactChange(k, null, before, null, "gone") else null
            }.also { publish() }
        }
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

    private fun tell(f: Fact, now: Boolean?, why: String): FactChange? {
        val before = told[f.key]
        if (before != null && before.v == now) return null
        told[f.key] = Optional(now)
        // The first value ever known is a change too; a first unknown is not (nothing was known before).
        if (before == null && now == null) return null
        return FactChange(f.key, now, before?.v, f, why)
    }

    private fun publish() { _all.value = HashMap(facts) }

    companion object {
        /** The app's facts. */
        val app = FactStore()
    }
}
