package io.github.excusemi.pulsesquared.providers.plugin

import io.github.excusemi.pulsesquared.plugin.api.SourceFieldType
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsProvided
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

/**
 * A Kotlin plugin as the adapter sees it: [notifies] it has the notification control (its messages are a routine
 * trigger); [conditions] its static conditions (`WatchPlugin.conditions`).
 */
data class KotlinPluginInfo(
    val id: String, val name: String, val notifies: Boolean, val state: ProviderState,
    val conditions: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec> = emptyList(),
    /** Its actions, routine steps (`WatchPlugin.actions`, plugin interface 0.4.20). */
    val actions: List<io.github.excusemi.pulsesquared.plugin.api.ActionSpec> = emptyList(),
    /** Its triggers, routine triggers (`WatchPlugin.triggers`, plugin interface 0.4.21). */
    val triggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec> = emptyList(),
    /** What it can put on the watch (`WatchPlugin.content`, plugin interface 0.4.22). */
    val content: List<io.github.excusemi.pulsesquared.plugin.api.ContentSpec> = emptyList(),
)

/**
 * The plugin adapters: every Kotlin plugin and every JS plugin is a provider (`plugin:<id>`, `js:<id>`) in the
 * registry, on the same interface as a built-in, when it declares something: the notification control (role SOURCE,
 * its messages a routine trigger), conditions (`WatchPlugin.conditions`, [DeclaredConditions], `provides.conditions`,
 * role CONDITION), published calendars ([calendars], role DATA), actions, triggers, content, routine declarations.
 * A plugin that is off or failed stays listed with its state.
 */
class PluginProviders(
    private val kotlin: () -> List<KotlinPluginInfo>,
    private val js: () -> List<JsProvided>?,
    private val declaredConditions: DeclaredConditions? = null,
    private val declaredTriggers: DeclaredTriggers? = null,
    /** The plugins that wrote the face or its item directly (implicit content role, [io.github.excusemi.pulsesquared.providers.core.ContentStore.implicit]). */
    private val implicitContent: () -> Set<String> = { emptySet() },
    private val calendars: (ProviderId) -> List<String> = { emptyList() },
) : ProviderSupplier {
    override fun providers(): List<Provider> = kotlinProviders() + jsProviders()

    private fun kotlinProviders(): List<Provider> = runCatching { kotlin() }.getOrDefault(emptyList()).mapNotNull { p ->
        val id = ProviderId.plugin(p.id)
        val conditions = (declaredConditions?.of(id) ?: p.conditions).mapNotNull(PluginFacts::spec).distinctBy { it.id }
        val triggers = (declaredTriggers?.of(id) ?: p.triggers).mapNotNull(PluginTriggers::spec).distinctBy { it.id }
            .take(io.github.excusemi.pulsesquared.plugin.api.TriggerSpec.MAX)
        provider(id, p.name, p.notifies, conditions, runCatching { calendars(id) }.getOrDefault(emptyList()), Origin.KOTLIN_PLUGIN, p.state,
            p.actions.mapNotNull(::action).distinctBy { it.id }.take(io.github.excusemi.pulsesquared.plugin.api.ActionSpec.MAX), triggers,
            content(p.content.mapNotNull { c -> content(c.slots, c.name) }, implicit = id.value in implicit()),
            routines = io.github.excusemi.pulsesquared.routine.model.RoutineDecls(triggers = triggers.map { t -> routineTrigger(id, t, p.name) }))
    }

    private fun provider(
        id: ProviderId, name: String, notifies: Boolean, conditions: List<io.github.excusemi.pulsesquared.providers.core.ConditionSpec>,
        cals: List<String>, origin: Origin, state: ProviderState, actions: List<ActionSpec> = emptyList(),
        triggers: List<io.github.excusemi.pulsesquared.providers.core.TriggerSpec> = emptyList(), content: List<ContentSpec> = emptyList(),
        logLabel: String = name, routines: io.github.excusemi.pulsesquared.routine.model.RoutineDecls = io.github.excusemi.pulsesquared.routine.model.RoutineDecls(),
    ): Provider? {
        val hasRoutines = routines.triggers.isNotEmpty() || routines.conditions.isNotEmpty() || routines.steps.isNotEmpty()
        if (!notifies && conditions.isEmpty() && cals.isEmpty() && actions.isEmpty() && triggers.isEmpty() && content.isEmpty() && !hasRoutines) return null
        val roles = buildSet {
            if (notifies) add(Role.SOURCE)
            if (conditions.isNotEmpty()) add(Role.CONDITION)
            if (cals.isNotEmpty()) add(Role.DATA)
            if (actions.isNotEmpty()) add(Role.ACTION)
            if (triggers.isNotEmpty() || routines.triggers.isNotEmpty()) add(Role.TRIGGER)
            if (routines.conditions.isNotEmpty()) add(Role.CONDITION)
            if (routines.steps.isNotEmpty()) add(Role.ACTION)
            if (content.isNotEmpty()) add(Role.CONTENT)
        }
        return Provider(id, name, roles, origin, state, conditions = conditions, calendars = cals, actions = actions, triggers = triggers, content = content,
            logLabel = logLabel, routines = routines)
    }

    private fun jsProviders(): List<Provider> = runCatching { js() }.getOrNull().orEmpty().mapNotNull { p ->
        val id = ProviderId.js(p.id)
        val decls = io.github.excusemi.pulsesquared.routine.live.PluginRoutineDecls.of(id.value, p.routines)
        // Its yes/no facts are kept in the app's fact store, named after the condition that reads them.
        val facts = p.routines.facts.filter { it.type == "bool" }.map { f ->
            io.github.excusemi.pulsesquared.providers.core.ConditionSpec(f.id, p.routines.conditions.firstOrNull { it.fact == f.id }?.name ?: f.id, null, f.validMinutes)
        }
        provider(id, p.name, false, facts, runCatching { calendars(id) }.getOrDefault(emptyList()),
            Origin.JS_PLUGIN, if (p.running) ProviderState.ON else ProviderState.OFF,
            content = content(p.content.mapNotNull { c -> content(c.slots, c.name) }, implicit = p.setsFace || id.value in implicit()),
            // The App log is English: its id, not the names in the app's language.
            logLabel = p.id, routines = decls)
    }

    private fun implicit(): Set<String> = runCatching { implicitContent() }.getOrDefault(emptySet())

    companion object {
        /** A Kotlin plugin's action as the app keeps it; null for an id that is not one. Never [ActionSpec.watch]: a plugin's action alone does not involve the watch. */
        fun action(a: io.github.excusemi.pulsesquared.plugin.api.ActionSpec): ActionSpec? {
            if (!io.github.excusemi.pulsesquared.plugin.api.ActionSpec.ID.matches(a.id)) return null
            return ActionSpec(a.id, a.name.ifBlank { a.id }, a.description.ifBlank { null }, a.fields.map(::field))
        }

        private fun field(f: io.github.excusemi.pulsesquared.plugin.api.SourceField) = FieldSpec(f.id, f.name, when (f.type) {
            SourceFieldType.NUMBER -> FieldType.NUMBER
            SourceFieldType.SWITCH -> FieldType.SWITCH
            SourceFieldType.CHOICE -> FieldType.CHOICE
            else -> FieldType.TEXT
        }, f.default, f.description.ifBlank { null }, f.choices.map { it to it }, required = f.required)

        /** A Kotlin plugin's trigger (old shape) as a routine trigger: an event, its fields as text values. */
        fun routineTrigger(id: ProviderId, t: io.github.excusemi.pulsesquared.providers.core.TriggerSpec, from: String? = null) = io.github.excusemi.pulsesquared.routine.model.TriggerDef(
            t.key(id), t.name, t.name, io.github.excusemi.pulsesquared.routine.model.Group.MESSAGES, io.github.excusemi.pulsesquared.routine.model.Shape.EVENT,
            values = t.fields.map { io.github.excusemi.pulsesquared.routine.model.ValueSpec(it, it) },
            // Home Assistant and Tasker name their fields only when they fire: any {name} may be filled.
            openValues = t.fields.isEmpty(), from = from,
        )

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
    }
}
