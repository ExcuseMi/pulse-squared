package io.github.excusemi.pulsesquared.plugin.tasker

import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.TriggerSpec

/**
 * The action "Fire a Pulse Squared trigger" (plugin interface 0.4.21): a Tasker task starts the app's bindings on one
 * of the plugin's triggers. The triggers are the ones the person set up in Tasker (an id and a name): each is kept in
 * the plugin's storage (`trigger.<id>` = its name) and declared to the app ([PluginHost.declareTriggers]), so it shows
 * in the app's trigger picker under Tasker. Pure apart from the host.
 */
object TaskerTriggers {
    private const val PREFIX = "trigger."

    /** What is wrong with [id] and [name], null when they can be used. */
    fun problem(id: String, name: String): String? = when {
        !TriggerSpec.ID.matches(id.trim()) -> "the trigger id is lower case letters, digits and _ (at most 40)"
        name.isBlank() -> "the trigger has no name"
        else -> null
    }

    /** "who=Ann\nfloor=2" as fields; a line without `=` or with a name that is not one is left out. */
    fun fields(text: String): Map<String, String> = text.lines().mapNotNull { l ->
        val i = l.indexOf('=')
        if (i <= 0) return@mapNotNull null
        val k = l.substring(0, i).trim()
        if (!TriggerSpec.FIELD.matches(k)) null else k to l.substring(i + 1).trim().take(TriggerSpec.VALUE_MAX)
    }.toMap().entries.take(TriggerSpec.MAX_FIELDS).associate { it.toPair() }

    /** The triggers kept, by id. */
    fun kept(host: PluginHost): List<TriggerSpec> = runCatching {
        val s = host.storage()
        s.keys().filter { it.startsWith(PREFIX) }.sorted().mapNotNull { k ->
            val id = k.removePrefix(PREFIX)
            s.get(k)?.let { TriggerSpec(id, it, "Tasker") }
        }.filter { TriggerSpec.ID.matches(it.id) }.take(TriggerSpec.MAX)
    }.getOrDefault(emptyList())

    /** Declares the kept triggers (the plugin turned on). */
    fun declare(host: PluginHost) { runCatching { host.declareTriggers(kept(host)) } }

    /** Keeps [id] named [name] and declares the list again when it changed. */
    fun remember(host: PluginHost, id: String, name: String) {
        val s = host.storage()
        if (s.get(PREFIX + id) == name) return
        s.put(PREFIX + id, name)
        declare(host)
    }
}
