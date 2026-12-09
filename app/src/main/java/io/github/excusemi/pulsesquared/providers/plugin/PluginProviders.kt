package io.github.excusemi.pulsesquared.providers.plugin

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.plugin.api.SourceFieldType
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsApi
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingField
import io.github.excusemi.pulsesquared.providers.core.ActionSpec
import io.github.excusemi.pulsesquared.providers.core.ContentSpec
import io.github.excusemi.pulsesquared.providers.core.SlotKind
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Origin
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.plugin.api.SourceSpec as PluginSourceSpec

/**
 * A Kotlin plugin as the adapter sees it: [notifies] it has the notification control; [provides] its static sources;
 * [conditions] its static conditions (`WatchPlugin.conditions`).
 */
data class KotlinPluginInfo(
    val id: String, val name: String, val notifies: Boolean, val provides: List<PluginSourceSpec>?, val state: ProviderState,
    val conditions: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec> = emptyList(),
    /** Its actions for bindings (`WatchPlugin.actions`, plugin interface 0.4.20). */
    val actions: List<io.github.excusemi.pulsesquared.plugin.api.ActionSpec> = emptyList(),
    /** Its triggers for bindings (`WatchPlugin.triggers`, plugin interface 0.4.21). */
    val triggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec> = emptyList(),
    /** What it can put on the watch (`WatchPlugin.content`, plugin interface 0.4.22). */
    val content: List<io.github.excusemi.pulsesquared.plugin.api.ContentSpec> = emptyList(),
)

/**
 * The plugin adapters: every Kotlin plugin ([WatchPlugin.provides][io.github.excusemi.pulsesquared.plugin.api.WatchPlugin.provides],
 * [DeclaredSources]) and every JS plugin (manifest.yaml `provides.sources`) with the notification control or
 * `watch.notify` is a provider (`plugin:<id>`, `js:<id>`) in the registry, on the same interface as a built-in. One
 * that declares no source has the implicit default, named after it. Its conditions (`WatchPlugin.conditions`,
 * [DeclaredConditions], `provides.conditions`) give it role CONDITION, its published calendars ([calendars]) role DATA.
 * A plugin that is off or failed stays listed with its state (its rows show "Plugin off").
 */
class PluginProviders(
    private val kotlin: () -> List<KotlinPluginInfo>,
    private val js: () -> List<JsProvided>?,
    private val declared: DeclaredSources,
    private val declaredConditions: DeclaredConditions? = null,
    private val declaredTriggers: DeclaredTriggers? = null,
    /** The plugins that wrote the face or its item directly (implicit content role, [io.github.excusemi.pulsesquared.providers.core.ContentStore.implicit]). */
    private val implicitContent: () -> Set<String> = { emptySet() },
    private val calendars: (ProviderId) -> List<String> = { emptyList() },
) : ProviderSupplier {
    override fun providers(): List<Provider> = kotlinProviders() + jsProviders()

    private fun kotlinProviders(): List<Provider> = runCatching { kotlin() }.getOrDefault(emptyList()).mapNotNull { p ->
        val id = ProviderId.plugin(p.id)
        val specs = (declared.of(id) ?: p.provides).orEmpty().mapNotNull(::spec)
        val conditions = (declaredConditions?.of(id) ?: p.conditions).mapNotNull(PluginFacts::spec).distinctBy { it.id }
        val triggers = (declaredTriggers?.of(id) ?: p.triggers).mapNotNull(PluginTriggers::spec).distinctBy { it.id }
            .take(io.github.excusemi.pulsesquared.plugin.api.TriggerSpec.MAX)
        provider(id, p.name, specs, p.notifies, conditions, runCatching { calendars(id) }.getOrDefault(emptyList()), Origin.KOTLIN_PLUGIN, p.state,
            p.actions.mapNotNull(::action).distinctBy { it.id }.take(io.github.excusemi.pulsesquared.plugin.api.ActionSpec.MAX), triggers,
            content(p.content.mapNotNull { c -> content(c.slots, c.name) }, implicit = id.value in implicit()))
    }

    private fun provider(
        id: ProviderId, name: String, specs: List<SourceSpec>, notifies: Boolean, conditions: List<io.github.excusemi.pulsesquared.providers.core.ConditionSpec>,
        cals: List<String>, origin: Origin, state: ProviderState, actions: List<ActionSpec> = emptyList(),
        triggers: List<io.github.excusemi.pulsesquared.providers.core.TriggerSpec> = emptyList(), content: List<ContentSpec> = emptyList(),
        logLabel: String = name,
    ): Provider? {
        if (specs.isEmpty() && !notifies && conditions.isEmpty() && cals.isEmpty() && actions.isEmpty() && triggers.isEmpty() && content.isEmpty()) return null
        val roles = buildSet {
            if (specs.isNotEmpty() || notifies) add(Role.SOURCE)
            if (conditions.isNotEmpty()) add(Role.CONDITION)
            if (cals.isNotEmpty()) add(Role.DATA)
            if (actions.isNotEmpty()) add(Role.ACTION)
            if (triggers.isNotEmpty()) add(Role.TRIGGER)
            if (content.isNotEmpty()) add(Role.CONTENT)
        }
        val sources = if (specs.isEmpty() && notifies) listOf(PluginSources.defaultSpec(name).copy(logName = logLabel)) else specs
        return Provider(id, name, roles, sources, origin, state, conditions = conditions, calendars = cals, actions = actions, triggers = triggers, content = content, logLabel = logLabel)
    }

    private fun jsProviders(): List<Provider> = runCatching { js() }.getOrNull().orEmpty().mapNotNull { p ->
        val id = ProviderId.js(p.id)
        provider(id, p.name, p.sources.map(::spec), p.notifies, p.conditions.map(PluginFacts::spec), runCatching { calendars(id) }.getOrDefault(emptyList()),
            Origin.JS_PLUGIN, if (p.running) ProviderState.ON else ProviderState.OFF, p.actions.map(::action), p.triggers.map(PluginTriggers::spec),
            content(p.content.mapNotNull { c -> content(c.slots, c.name) }, implicit = p.setsFace || id.value in implicit()),
            // The App log is English: its id and its sources' ids, not the names in the app's language.
            logLabel = p.id)
    }

    private fun implicit(): Set<String> = runCatching { implicitContent() }.getOrDefault(emptySet())

    companion object {
        /** A Kotlin plugin's source as the app keeps it; null for an id that is not one. */
        fun spec(s: PluginSourceSpec): SourceSpec? {
            if (!PluginSourceSpec.ID.matches(s.id)) return null
            return SourceSpec(
                id = s.id, name = s.name.ifBlank { s.id }, description = s.description.ifBlank { null }, urgent = s.urgent, kind = s.kind,
                fields = s.fields.map { f ->
                    FieldSpec(f.id, f.name, when (f.type) {
                        SourceFieldType.NUMBER -> FieldType.NUMBER
                        SourceFieldType.SWITCH -> FieldType.SWITCH
                        SourceFieldType.CHOICE -> FieldType.CHOICE
                        else -> FieldType.TEXT
                    }, f.default, f.description.ifBlank { null }, f.choices.map { it to it })
                },
                defaultWhen = s.defaultWhen?.takeIf { it in WHENS }, defaultWait = s.defaultWait?.takeIf { it in SourceSetup.WAITS },
                phoneCapable = s.phoneCapable,
            )
        }

        /** A JS plugin's source (manifest.yaml `provides.sources`). */
        fun spec(s: ManifestSource): SourceSpec = SourceSpec(
            id = s.id, name = s.name, description = s.description.ifBlank { null }, urgent = s.urgent,
            kind = s.kind?.let(JsApi.NOTIFY_KINDS::get) ?: NotificationKind.GENERIC,
            fields = s.fields.map { f ->
                FieldSpec(f.key, f.label, when (f.type) {
                    SettingField.Type.NUMBER -> FieldType.NUMBER
                    SettingField.Type.BOOLEAN -> FieldType.SWITCH
                    SettingField.Type.CHOICE -> FieldType.CHOICE
                    else -> FieldType.TEXT
                }, f.default?.toString(), f.description.ifBlank { null }, f.options.map { it to it }, required = f.required)
            },
            defaultWhen = s.whenPreset, defaultWait = s.wait, logName = s.id,
        )

        /** A Kotlin plugin's action as the app keeps it; null for an id that is not one. Never [ActionSpec.watch]: a plugin's action alone does not involve the watch. */
        fun action(a: io.github.excusemi.pulsesquared.plugin.api.ActionSpec): ActionSpec? {
            if (!io.github.excusemi.pulsesquared.plugin.api.ActionSpec.ID.matches(a.id)) return null
            return ActionSpec(a.id, a.name.ifBlank { a.id }, a.description.ifBlank { null }, a.fields.map(::field))
        }

        /** A JS plugin's action (manifest.yaml `provides.actions`). */
        fun action(a: io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestAction): ActionSpec =
            ActionSpec(a.id, a.name, a.description.ifBlank { null }, a.fields.map(::field))

        private fun field(f: io.github.excusemi.pulsesquared.plugin.api.SourceField) = FieldSpec(f.id, f.name, when (f.type) {
            SourceFieldType.NUMBER -> FieldType.NUMBER
            SourceFieldType.SWITCH -> FieldType.SWITCH
            SourceFieldType.CHOICE -> FieldType.CHOICE
            else -> FieldType.TEXT
        }, f.default, f.description.ifBlank { null }, f.choices.map { it to it })

        private fun field(f: SettingField) = FieldSpec(f.key, f.label, when (f.type) {
            SettingField.Type.NUMBER -> FieldType.NUMBER
            SettingField.Type.BOOLEAN -> FieldType.SWITCH
            SettingField.Type.CHOICE -> FieldType.CHOICE
            else -> FieldType.TEXT
        }, f.default?.toString(), f.description.ifBlank { null }, f.options.map { it to it })

        /** Declared content (slot kinds a plugin may fill) and, for a plugin that set the face before, the implicit face and item. */
        fun content(declared: List<ContentSpec>, implicit: Boolean): List<ContentSpec> {
            val kinds = declared.flatMap { it.kinds }.toSet()
            val extra = if (implicit) IMPLICIT_KINDS - kinds else emptySet()
            return declared + listOfNotNull(extra.takeIf { it.isNotEmpty() }?.let { ContentSpec(it) })
        }

        /** One declared content entry: only the kinds plugins may fill ([SlotKind.forPlugins]); null when none is left. */
        fun content(slots: List<String>, name: String): ContentSpec? =
            slots.mapNotNull { SlotKind.of(it.trim().uppercase().substringBefore(':')) }.filter { it.forPlugins }.toSet()
                .takeIf { it.isNotEmpty() }?.let { ContentSpec(it, name.trim()) }

        /** What `watch.setSetting` / `ChangeSettings` of a content key fills. */
        val CONTENT_KEYS = mapOf("watch_face" to SlotKind.FACE, "custom_slot" to SlotKind.CUSTOM_ITEM)
        private val IMPLICIT_KINDS = setOf(SlotKind.FACE, SlotKind.CUSTOM_ITEM)

        private val WHENS = setOf(WhenPresets.ALWAYS, PluginSourceSpec.WHEN_NOT_ASLEEP_DRIVING)
    }
}

/**
 * What each Kotlin plugin declared last with `PluginHost.declareSources`, kept (also while it is off, so its rows
 * stay): `providers.sources.<provider id>` in the app's store.
 */
class DeclaredSources(private val kv: KeyValueStore) {
    private val gson = Gson()
    private val type = object : TypeToken<List<PluginSourceSpec>>() {}.type
    private val cache = java.util.concurrent.ConcurrentHashMap<ProviderId, List<PluginSourceSpec>>()

    fun of(id: ProviderId): List<PluginSourceSpec>? = cache[id] ?: runCatching {
        kv.get(key(id))?.let { gson.fromJson<List<PluginSourceSpec>>(it, type) }?.filterNotNull()
    }.getOrNull()?.also { cache[id] = it }

    /** Keeps [sources] for [id]; true when they changed. Ids that are not valid or twice are left out. */
    fun declare(id: ProviderId, sources: List<PluginSourceSpec>): Boolean {
        val clean = sources.filter { PluginSourceSpec.ID.matches(it.id) }.distinctBy { it.id }.take(MAX)
        if (of(id) == clean) return false
        cache[id] = clean
        runCatching { kv.put(key(id), gson.toJson(clean)) }
        return true
    }

    companion object {
        const val MAX = 20
        fun key(id: ProviderId) = "providers.sources.$id"
    }
}
