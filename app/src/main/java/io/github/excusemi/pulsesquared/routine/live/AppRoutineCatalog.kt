package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.core.ActionSpec
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderState
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.ConditionDef
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.Option
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.ProviderPresence
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef

/**
 * Every declaration in the app at one moment: the app's own ([BuiltinRoutines]) and each provider's
 * ([Provider.routines], plugins included), with the app's actions as steps. Built again when the providers change or
 * the language does; lookups are by key.
 */
class AppRoutineCatalog(builtin: BuiltinRoutines, private val providers: List<Provider>) : RoutineCatalog {
    private val facts: List<Pair<Provider, io.github.excusemi.pulsesquared.providers.core.ConditionSpec>> =
        providers.filter { it.state == ProviderState.ON }.flatMap { p -> p.conditions.map { p to it } }

    private val triggers: List<TriggerDef> = builtin.triggers() +
        builtin.factTrigger(facts.map { (p, c) -> Option(c.key(p.id), c.name) }) +
        providers.flatMap { it.routines.triggers } +
        // A Kotlin plugin with the notification control: its messages (Home Assistant's notify) are a trigger.
        providers.filter { it.origin == io.github.excusemi.pulsesquared.providers.core.Origin.KOTLIN_PLUGIN && io.github.excusemi.pulsesquared.providers.core.Role.SOURCE in it.roles }
            .map { builtin.pluginMessage(it.id.value, it.name) }
    private val conditions: List<ConditionDef> = builtin.conditions() +
        // A JS plugin's yes/no facts are read by the conditions it declares.
        facts.filter { (p, _) -> p.origin != io.github.excusemi.pulsesquared.providers.core.Origin.JS_PLUGIN }.map { (p, c) -> builtin.factCondition(c.key(p.id), c.name) } +
        providers.flatMap { it.routines.conditions }
    private val steps: List<StepDef> = builtin.steps() + providers.flatMap { p -> p.actions.mapNotNull { a -> step(p, a) } } +
        providers.flatMap { it.routines.steps }
    // Only when the ideas are asked: the phone app is looked up for them.
    private val suggestions: List<SuggestionDef> by lazy { builtin.suggestions() +
        providers.filter { it.origin == io.github.excusemi.pulsesquared.providers.core.Origin.KOTLIN_PLUGIN && io.github.excusemi.pulsesquared.providers.core.Role.SOURCE in it.roles }
            .map { builtin.pluginMessageSuggestion(it.id.value, it.name) } +
        providers.flatMap { it.routines.suggestions } }

    private val byTrigger = triggers.associateBy { it.key }
    private val byCondition = conditions.associateBy { it.key }
    private val byStep = steps.associateBy { it.key }

    override fun trigger(key: String) = byTrigger[key]
    override fun condition(key: String) = byCondition[key]
    override fun step(key: String) = byStep[key]
    /** Offered: a condition's change only while a plugin gives conditions; a routine already on it keeps its trigger. */
    override fun triggers() = if (facts.isEmpty()) triggers.filter { it.key != BuiltinRoutines.FACT } else triggers
    override fun conditions() = conditions
    override fun steps() = steps
    override fun suggestions() = suggestions

    override fun providerState(key: String): ProviderPresence {
        val provider = key.substringBeforeLast('/')
        if (provider.startsWith("app:")) return ProviderPresence.ON
        val p = providers.firstOrNull { it.id.value == provider } ?: return ProviderPresence.MISSING
        return if (p.state == ProviderState.ON) ProviderPresence.ON else ProviderPresence.OFF
    }

    companion object {
        /** The app's own actions by their step keys. */
        private val APP_STEPS = mapOf(
            AutomationsProvider.BUZZ to BuiltinRoutines.BUZZ,
            AutomationsProvider.SETTING to BuiltinRoutines.SETTINGS,
            AutomationsProvider.RING to BuiltinRoutines.RING,
            AutomationsProvider.PHONE to BuiltinRoutines.PHONE_NOTE,
            AutomationsProvider.SEND to BuiltinRoutines.SEND,
            AutomationsProvider.FLASHLIGHT to BuiltinRoutines.FLASHLIGHT,
            AutomationsProvider.PLAY_PAUSE to BuiltinRoutines.PLAY_PAUSE,
            AutomationsProvider.NEXT_TRACK to BuiltinRoutines.NEXT_TRACK,
            AutomationsProvider.PREVIOUS_TRACK to BuiltinRoutines.PREVIOUS_TRACK,
            AutomationsProvider.PHOTO to BuiltinRoutines.PHOTO,
            AutomationsProvider.WAYPOINT to BuiltinRoutines.WAYPOINT,
        )

        /** The action id of the app's step [key]; null for another key. */
        fun appAction(key: String): String? = APP_STEPS.entries.firstOrNull { it.value == key }?.key

        /** A provider's action as a step; the app's own under its step key. */
        fun step(p: Provider, a: ActionSpec): StepDef? {
            val key = if (p.id == AutomationsProvider.ID) APP_STEPS[a.id] ?: return null else a.key(p.id)
            val phoneSide = key == BuiltinRoutines.SEND || p.id.value == HOME_ASSISTANT
            return StepDef(key, a.name, a.fields.map(::param), watch = a.watch, phoneSide = phoneSide, about = a.description?.takeIf { it.isNotBlank() })
        }

        /** A provider's field as a param: texts take placeholders, a pattern field the alert patterns. */
        fun param(f: FieldSpec): ParamSpec {
            val type: ParamType = when {
                f.id in AutomationsProvider.PATTERN_FIELDS -> if (f.id in AutomationsProvider.NONE_FIELDS)
                    ParamType.Enum(f.choices.map { Option(it.first, it.second, was = io.github.excusemi.pulsesquared.ui.patterns.PatternText.was(it.first)) }) else ParamType.AlertPattern
                f.id == AutomationsProvider.F_SETTINGS -> ParamType.WatchSettings
                f.type == FieldType.TEXT -> ParamType.Text(2000, placeholders = true)
                f.type == FieldType.NUMBER -> ParamType.Number(-1e9, 1e9)
                f.type == FieldType.SWITCH -> ParamType.Switch
                else -> ParamType.Enum(f.choices.map { Option(it.first, it.second) })
            }
            return ParamSpec(f.id, f.name, type, required = f.required, default = f.default?.let { Arg.Scalar(it) }.let { d ->
                if (d != null && type is ParamType.Enum) Arg.Ids(listOf(d.v)) else d
            }, help = f.description, after = f.after)
        }

        /** The Home Assistant connection's provider: its actions run on the phone and may make a routine of their own. */
        const val HOME_ASSISTANT = "plugin:home_assistant_mqtt"

        /** The group a provider's declarations default to. */
        val DEFAULT_GROUP = Group.OTHER
    }
}
