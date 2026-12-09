package io.github.excusemi.pulsesquared.providers.core

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Declares providers: a built-in one, or the adapter of the Kotlin and JS plugins. The same for both. */
fun interface ProviderSupplier {
    fun providers(): List<Provider>
}

/**
 * Every provider, built in or plugin, through one path: each [ProviderSupplier] declares its own, [refresh] merges them
 * into [all] (Phone first, then Calendars, then the others by name). A provider that is off or failed stays listed with
 * its state, so its configuration and its rows stay.
 */
class ProviderRegistry {
    private val suppliers = CopyOnWriteArrayList<ProviderSupplier>()
    private val _all = MutableStateFlow<List<Provider>>(emptyList())
    val all: StateFlow<List<Provider>> = _all

    fun register(s: ProviderSupplier) {
        if (s !in suppliers) suppliers += s
        refresh()
    }

    /** Asks every supplier again (a plugin turned on, a calendar shared). */
    fun refresh(): List<Provider> {
        val list = suppliers.flatMap { runCatching { it.providers() }.getOrDefault(emptyList()) }
            .distinctBy { it.id }
            .sortedWith(compareBy<Provider>({ order(it.id) }, { it.name.lowercase() }))
        _all.value = list
        return list
    }

    fun provider(id: ProviderId): Provider? = _all.value.firstOrNull { it.id == id }

    /** The source [key] names exactly; null for an unknown one. */
    fun source(key: String): SourceRef? {
        val p = provider(SourceKeys.provider(key)) ?: return null
        return p.source(SourceKeys.source(key))?.let { SourceRef(p, it) }
    }

    /** Every condition (fact) of every provider that is on, in the registry's order. */
    fun conditions(): List<ConditionRef> = _all.value.filter { it.state == ProviderState.ON }.flatMap { p -> p.conditions.map { ConditionRef(p, it) } }

    /** The condition [key] names; null for an unknown one (its provider gone or off). */
    fun condition(key: String): ConditionRef? = conditions().firstOrNull { it.key == key }

    /** The condition [key] names, its provider on or off (a plugin that is off keeps its manifest's labels); null for an unknown one. */
    fun declaredCondition(key: String): ConditionRef? {
        val p = provider(SourceKeys.provider(key)) ?: return null
        return p.conditions.map { ConditionRef(p, it) }.firstOrNull { it.key == key }
    }

    /** Every action of every provider that is on, in the registry's order. */
    fun actions(): List<ActionRef> = _all.value.filter { it.state == ProviderState.ON }.flatMap { p -> p.actions.map { ActionRef(p, it) } }

    /** The action [key] names, its provider on or off (a binding shows "Plugin off"); null for an unknown one. */
    fun action(key: String): ActionRef? {
        val p = provider(SourceKeys.provider(key)) ?: return null
        return p.actions.firstOrNull { it.id == SourceKeys.source(key) }?.let { ActionRef(p, it) }
    }

    /** Every trigger of every provider that is on, in the registry's order. */
    fun triggers(): List<TriggerRef> = _all.value.filter { it.state == ProviderState.ON }.flatMap { p -> p.triggers.map { TriggerRef(p, it) } }

    /** The trigger [key] names, its provider on or off (a binding shows "Plugin off"); null for an unknown one. */
    fun trigger(key: String): TriggerRef? {
        val p = provider(SourceKeys.provider(key)) ?: return null
        return p.triggers.firstOrNull { it.id == SourceKeys.source(key) }?.let { TriggerRef(p, it) }
    }

    /** Every source of every provider. */
    fun sources(): List<SourceRef> = _all.value.flatMap { p -> p.sources.map { SourceRef(p, it) } }

    private fun order(id: ProviderId) = when (id) {
        ProviderId.PHONE -> 0
        ProviderId.CALENDAR -> 1
        else -> 2
    }

    companion object {
        /** The app's registry. */
        val app = ProviderRegistry()
    }
}
