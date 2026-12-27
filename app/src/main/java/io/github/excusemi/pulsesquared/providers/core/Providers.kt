package io.github.excusemi.pulsesquared.providers.core


/**
 * The provider framework's types. A provider is built in ("app:calendar") or a plugin
 * ("plugin:home_assistant", "js:github_notifications"); both declare themselves the same way ([Provider]). The UI
 * names a built-in by its name only, never as a plugin.
 */
@JvmInline
value class ProviderId(val value: String) {
    /** "app", "plugin" or "js". */
    val kind: String get() = value.substringBefore(':')
    val builtIn: Boolean get() = kind == APP

    override fun toString() = value

    companion object {
        const val APP = "app"
        val CALENDAR = ProviderId("app:calendar")
        val PHONE = ProviderId("app:phone")
        fun plugin(id: String) = ProviderId("plugin:$id")
        fun js(id: String) = ProviderId("js:$id")
    }
}

/**
 * What a provider can do; one provider may fill several. [SOURCE]: it sends messages (a Kotlin plugin's notify, a
 * routine trigger of its own). [exclusive]: one owner at a time (a watch content slot); the built-in is the default and
 * a "<thing> from" choice shows only when a compatible alternative is installed. The others are additive. [DATA]: data
 * the app uses, calendars first; calendars are additive (a plugin's calendars sit next to the phone's and the links).
 */
enum class Role(val exclusive: Boolean = false) { SOURCE, CONDITION, ACTION, TRIGGER, CONTENT(exclusive = true), EXPORT, DATA }

/** Where a provider comes from: the app itself, a Kotlin plugin, or a JS plugin. */
enum class Origin { BUILT_IN, KOTLIN_PLUGIN, JS_PLUGIN }

/** A provider that is off or failed keeps its configuration; its rows show "Plugin off" (a plugin only). */
enum class ProviderState { ON, OFF, FAILED }

/** One field of a provider's action; a routine step's param ([io.github.excusemi.pulsesquared.routine.live.AppRoutineCatalog.param]). Values are kept as text. */
data class FieldSpec(
    val id: String,
    val name: String,
    val type: FieldType = FieldType.TEXT,
    val default: String? = null,
    val description: String? = null,
    /** For [FieldType.CHOICE]: value to its title. */
    val choices: List<Pair<String, String>> = emptyList(),
    /** The step needs a value. */
    val required: Boolean = false,
    /** The field that is chosen first; before that this one means nothing. */
    val after: String? = null,
)

enum class FieldType { TEXT, NUMBER, SWITCH, CHOICE }

/**
 * A fact a provider declares for "When" rules (role CONDITION). Its key is "<providerId>/<id>". [validMinutes]: how
 * long one value holds at most (the FactStore's validity when the provider gives none). [group]: a sub-heading in the
 * picker ("Pollen"); null: none.
 */
data class ConditionSpec(
    val id: String,
    val name: String,
    val description: String? = null,
    val validMinutes: Int? = null,
    val group: String? = null,
) {
    fun key(provider: ProviderId) = SourceKeys.of(provider, id)
}

/**
 * Something a provider can do as a routine's step (role ACTION). Its key is "<providerId>/<id>". [fields]: what the
 * person fills in. [watch]: it ends on the watch (a buzz, a watch setting). Additive: every provider's actions are
 * there side by side.
 */
data class ActionSpec(
    val id: String,
    val name: String,
    val description: String? = null,
    val fields: List<FieldSpec> = emptyList(),
    val watch: Boolean = false,
) {
    fun key(provider: ProviderId) = SourceKeys.of(provider, id)
}

/**
 * Something a Kotlin plugin tells the app has happened (role TRIGGER): "Doorbell rang". Its key is "<providerId>/<id>",
 * fired by a TRIGGER_FIRED event ([LiveTriggers]); a routine trigger of its own
 * ([io.github.excusemi.pulsesquared.providers.plugin.PluginProviders.routineTrigger]). [fields]: the names of the values
 * a fire carries. Additive: every provider's triggers are there side by side.
 */
data class TriggerSpec(
    val id: String,
    val name: String,
    val description: String? = null,
    val fields: List<String> = emptyList(),
) {
    fun key(provider: ProviderId) = SourceKeys.of(provider, id)
}

/** A declared trigger with its provider. */
data class TriggerRef(val provider: Provider, val spec: TriggerSpec) {
    val key: String get() = spec.key(provider.id)
}

/** A declared action with its provider. */
data class ActionRef(val provider: Provider, val spec: ActionSpec) {
    val key: String get() = spec.key(provider.id)
}

/** A declared condition with its provider. */
data class ConditionRef(val provider: Provider, val spec: ConditionSpec) {
    val key: String get() = spec.key(provider.id)
}

/** A provider as the registry lists it. [logLabel]: its name in the App log's lines. */
data class Provider(
    val id: ProviderId,
    val name: String,
    val roles: Set<Role>,
    val origin: Origin = Origin.BUILT_IN,
    val state: ProviderState = ProviderState.ON,
    val icon: String? = null,
    val logLabel: String = name,
    val conditions: List<ConditionSpec> = emptyList(),
    /** The calendars it publishes (role DATA): their ids as Manage calendars has them. */
    val calendars: List<String> = emptyList(),
    /** What it can do as a routine's step (role ACTION). */
    val actions: List<ActionSpec> = emptyList(),
    /** What it can put on the watch (role CONTENT, exclusive per slot). */
    val content: List<ContentSpec> = emptyList(),
    /** What it tells the app has happened (role TRIGGER, Kotlin plugins). */
    val triggers: List<TriggerSpec> = emptyList(),
    /** Its triggers, conditions, steps and suggestions for routines. */
    val routines: io.github.excusemi.pulsesquared.routine.model.RoutineDecls = io.github.excusemi.pulsesquared.routine.model.RoutineDecls(),
)

/** "<providerId>/<id>": "app:automations/buzz_watch". */
object SourceKeys {
    fun of(provider: ProviderId, source: String) = "$provider/$source"
    fun provider(key: String) = ProviderId(key.substringBefore('/'))
    fun source(key: String) = key.substringAfter('/', "")
}
