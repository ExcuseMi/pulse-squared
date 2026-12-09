package io.github.excusemi.pulsesquared.providers.plugin

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestTrigger
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.TriggerSpec
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.plugin.api.TriggerSpec as PluginTriggerSpec

/**
 * The plugins' triggers (plugin interface 0.4.21): a plugin fires only the triggers it declared
 * (`WatchPlugin.triggers`, `PluginHost.declareTriggers`, manifest.yaml `provides.triggers`). Pure: the checks; the
 * app's [io.github.excusemi.pulsesquared.providers.core.LiveTriggers] fires what passes.
 */
object PluginTriggers {
    /** A Kotlin plugin's trigger as the app keeps it; null for an id that is not one. Field names that are not valid are left out. */
    fun spec(t: PluginTriggerSpec): TriggerSpec? {
        if (!PluginTriggerSpec.ID.matches(t.id)) return null
        // Read back from the store by Gson, a missing list or text is null.
        @Suppress("USELESS_ELVIS") val fields = t.fields ?: emptyList()
        @Suppress("USELESS_ELVIS") val name = t.name ?: ""
        return TriggerSpec(t.id, name.ifBlank { t.id }, (t.description ?: "").ifBlank { null },
            fields.filter { PluginTriggerSpec.FIELD.matches(it) }.distinct().take(PluginTriggerSpec.MAX_FIELDS))
    }

    /** A JS plugin's trigger (manifest.yaml `provides.triggers`). */
    fun spec(t: ManifestTrigger): TriggerSpec = TriggerSpec(t.id, t.name, t.description.ifBlank { null }, t.fields)

    /**
     * The fields a fire of [id] keeps, or why it is refused: NOT_DECLARED for an id [declared] does not have, INVALID for
     * a field name that is not one or too many fields. With declared fields only those are kept; each value is cut at
     * [PluginTriggerSpec.VALUE_MAX].
     */
    fun check(declared: List<TriggerSpec>, id: String, fields: Map<String, String>): PluginResult<Map<String, String>> {
        val spec = declared.firstOrNull { it.id == id }
            ?: return PluginResult.Failed(FailReason.NOT_DECLARED, "trigger $id is not declared" + if (declared.isEmpty()) "" else " (one of ${declared.joinToString { it.id }})")
        fields.keys.firstOrNull { !PluginTriggerSpec.FIELD.matches(it) }?.let { return PluginResult.Failed(FailReason.INVALID, "field name $it: lower case letters, digits and _") }
        val kept = if (spec.fields.isEmpty()) fields else fields.filterKeys { it in spec.fields }
        if (kept.size > PluginTriggerSpec.MAX_FIELDS) return PluginResult.Failed(FailReason.INVALID, "at most ${PluginTriggerSpec.MAX_FIELDS} fields")
        return PluginResult.Ok(kept.mapValues { (_, v) -> v.take(PluginTriggerSpec.VALUE_MAX) })
    }
}

/**
 * What each Kotlin plugin declared last with `PluginHost.declareTriggers`, kept (also while it is off, so a binding on
 * one still names it): `providers.triggers.<provider id>` in the app's store.
 */
class DeclaredTriggers(private val kv: KeyValueStore) {
    private val gson = Gson()
    private val type = object : TypeToken<List<PluginTriggerSpec>>() {}.type
    private val cache = java.util.concurrent.ConcurrentHashMap<ProviderId, List<PluginTriggerSpec>>()

    fun of(id: ProviderId): List<PluginTriggerSpec>? = cache[id] ?: runCatching {
        kv.get(key(id))?.let { gson.fromJson<List<PluginTriggerSpec>>(it, type) }?.filterNotNull()
    }.getOrNull()?.also { cache[id] = it }

    /** Keeps [triggers] for [id]; true when they changed. Ids that are not valid or come twice are left out. */
    fun declare(id: ProviderId, triggers: List<PluginTriggerSpec>): Boolean {
        val clean = triggers.filter { PluginTriggerSpec.ID.matches(it.id) }.distinctBy { it.id }.take(PluginTriggerSpec.MAX)
        if (of(id) == clean) return false
        cache[id] = clean
        runCatching { kv.put(key(id), gson.toJson(clean)) }
        return true
    }

    companion object {
        fun key(id: ProviderId) = "providers.triggers.$id"
    }
}
