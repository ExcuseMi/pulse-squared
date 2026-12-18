package io.github.excusemi.pulsesquared.providers.plugin

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.providers.core.ConditionSpec
import io.github.excusemi.pulsesquared.providers.core.FactChange
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.plugin.api.ConditionSpec as PluginConditionSpec

/**
 * The plugins' facts for "When" rules (plugin interface 0.4.19): a plugin sets only the conditions it declared
 * (`WatchPlugin.conditions`, `PluginHost.declareConditions`, manifest.yaml `provides.conditions`), each as
 * `<provider>/<id>` in the app's [FactStore], the same store the built-in facts use. While a plugin is off its facts
 * are unknown ([sync], [forget]). Pure apart from the store.
 */
object PluginFacts {
    /** A Kotlin plugin's condition as the app keeps it; null for an id that is not one. */
    fun spec(c: PluginConditionSpec): ConditionSpec? {
        // Read from storage by Gson: a field may be null whatever its type says; such a condition is left out, not
        // every plugin provider with it.
        val id: String? = c.id
        if (id == null || !PluginConditionSpec.ID.matches(id)) return null
        val name: String? = c.name
        val description: String? = c.description
        return ConditionSpec(id, name?.takeIf { it.isNotBlank() } ?: id, description?.takeIf { it.isNotBlank() }, c.validMinutes?.takeIf { it in 1..PluginConditionSpec.MAX_VALID_MINUTES })
    }

    /**
     * Sets [provider]'s fact [id] to [value] (null: unknown) for [validForMs] (null: the declared validity, else until
     * the next one), if [declared] has it. NOT_DECLARED for an id it does not; INVALID for a time that is not positive or
     * over a week.
     */
    fun set(store: FactStore, provider: ProviderId, declared: List<ConditionSpec>, id: String, value: Boolean?, validForMs: Long?, now: Long): PluginResult<Unit> {
        val spec = declared.firstOrNull { it.id == id }
            ?: return PluginResult.Failed(FailReason.NOT_DECLARED, "condition $id is not declared" + if (declared.isEmpty()) "" else " (one of ${declared.joinToString { it.id }})")
        if (validForMs != null && (validForMs <= 0 || validForMs > MAX_VALID_MS)) return PluginResult.Failed(FailReason.INVALID, "validForMs from 1 to $MAX_VALID_MS")
        val valid = validForMs ?: spec.validMinutes?.let { it * 60_000L }
        store.put(spec.key(provider), value, valid?.let { now + it }, now)
        return PluginResult.Ok(Unit)
    }

    /** Every fact of [provider] is unknown now (the plugin stopped). */
    fun forget(store: FactStore, provider: ProviderId): List<FactChange> = store.removeAll("$provider/")

    /**
     * The plugins' facts follow the registry: a fact of a plugin provider that is not on, or no longer declares it, is
     * forgotten (unknown). Built-in facts are left alone. A fact kept from before the app's start that still holds stays
     * until its plugin speaks again or it runs out: right after the start the plugins are not running yet.
     */
    fun sync(store: FactStore, providers: List<Provider>): List<FactChange> {
        val keep = providers.filter { it.id.kind != ProviderId.APP && it.state == ProviderState.ON }.flatMap { p -> p.conditions.map { it.key(p.id) } }.toSet()
        return listOf("plugin:", "js:").flatMap { store.removeAll(it, keep, keepRestored = true) }
    }

    /** A week, as `ConditionSpec.MAX_VALID_MINUTES`. */
    const val MAX_VALID_MS = PluginConditionSpec.MAX_VALID_MINUTES * 60_000L
}

/**
 * What each Kotlin plugin declared last with `PluginHost.declareConditions`, kept (also while it is off, so a rule that
 * uses one still names it): `providers.conditions.<provider id>` in the app's store.
 */
class DeclaredConditions(private val kv: KeyValueStore) {
    private val gson = Gson()
    private val type = object : TypeToken<List<PluginConditionSpec>>() {}.type
    private val cache = java.util.concurrent.ConcurrentHashMap<ProviderId, List<PluginConditionSpec>>()

    fun of(id: ProviderId): List<PluginConditionSpec>? = cache[id] ?: runCatching {
        kv.get(key(id))?.let { gson.fromJson<List<PluginConditionSpec>>(it, type) }?.filterNotNull()
    }.getOrNull()?.also { cache[id] = it }

    /** Keeps [conditions] for [id]; true when they changed. Ids that are not valid or come twice are left out. */
    fun declare(id: ProviderId, conditions: List<PluginConditionSpec>): Boolean {
        val clean = conditions.filter { PluginConditionSpec.ID.matches(it.id) }.distinctBy { it.id }.take(PluginConditionSpec.MAX)
        if (of(id) == clean) return false
        cache[id] = clean
        runCatching { kv.put(key(id), gson.toJson(clean)) }
        return true
    }

    companion object {
        fun key(id: ProviderId) = "providers.conditions.$id"
    }
}
