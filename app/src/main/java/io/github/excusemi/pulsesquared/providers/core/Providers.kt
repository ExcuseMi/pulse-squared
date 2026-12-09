package io.github.excusemi.pulsesquared.providers.core

import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind

/**
 * The provider framework's types. A provider is built in ("app:calendar") or a plugin
 * ("plugin:home_assistant", "js:github_notifications"); both declare themselves the same way ([Provider]) and send
 * through the same pipeline ([SourcePipeline.submit]). The UI names a built-in by its name only, never as a plugin.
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
 * What a provider can do; one provider may fill several. [exclusive]: one owner at a time (a watch content slot); the
 * built-in is the default and a "<thing> from" choice shows only when a compatible alternative is installed. The others
 * are additive (every provider's sources, conditions and actions are there side by side). [DATA]: data the app uses,
 * calendars first; calendars are additive (a plugin's calendars sit next to the phone's and the links).
 */
enum class Role(val exclusive: Boolean = false) { SOURCE, CONDITION, ACTION, TRIGGER, CONTENT(exclusive = true), EXPORT, DATA }

/** Where a provider comes from: the app itself, a Kotlin plugin, or a JS plugin. */
enum class Origin { BUILT_IN, KOTLIN_PLUGIN, JS_PLUGIN }

/** A provider that is off or failed keeps its configuration; its rows show "Plugin off" (a plugin only). */
enum class ProviderState { ON, OFF, FAILED }

/** One setting a provider declares for its source; drawn by the app's [FieldRows]. Values are kept as text. */
data class FieldSpec(
    val id: String,
    val name: String,
    val type: FieldType = FieldType.TEXT,
    val default: String? = null,
    val description: String? = null,
    /** For [FieldType.CHOICE]: value to its title. */
    val choices: List<Pair<String, String>> = emptyList(),
    /** The source cannot be switched on while this field is empty (or not valid: [FieldRules.problem]). */
    val required: Boolean = false,
)

enum class FieldType { TEXT, NUMBER, SWITCH, CHOICE }

/** Required fields ([FieldSpec.required]): which one keeps a source from being switched on. Pure. */
object FieldRules {
    /** The first required field of [fields] that is empty or not valid with [values] (unset: its default); null when none. */
    fun missing(fields: List<FieldSpec>, values: Map<String, String>): FieldSpec? =
        fields.firstOrNull { f -> f.required && !filled(f.id, f.type == FieldType.NUMBER, values[f.id] ?: f.default) }

    /**
     * Whether [value] fills a required field: not blank, a number for a number, and for a field named like an address
     * ("url", "webhook") the shape of one (http(s)://host).
     */
    fun filled(id: String, number: Boolean, value: String?): Boolean {
        val t = value?.trim().orEmpty()
        if (t.isEmpty()) return false
        if (number) return t.replace(',', '.').toDoubleOrNull() != null
        val k = id.lowercase()
        if (k.endsWith("url") || k.contains("webhook")) return URL.matches(t)
        return true
    }

    private val URL = Regex("^https?://[^\\s/]+[^\\s]*$", RegexOption.IGNORE_CASE)
}

/** Which "When" rule gates a source: by default the source's own ([WhenFeature.SOURCE], scope "src:<key>"). */
data class WhenRef(val feature: WhenFeature, val scope: String?)

/**
 * A notification source a provider declares. Its key is "<providerId>/<id>". [urgent] gives the defaults When Always,
 * no wait and Remind on both (marked "Urgent"; everything stays changeable). [defaultWhen]: the preset id of a new
 * source (null: not asleep or driving, or Always when urgent); [defaultWait]: its wait in minutes (null: 30, or none
 * when urgent). [whenRef]: a built-in that had its own rule before keeps it (the calendars).
 */
data class SourceSpec(
    val id: String,
    val name: String,
    val description: String? = null,
    val urgent: Boolean = false,
    val kind: NotificationKind = NotificationKind.GENERIC,
    val fields: List<FieldSpec> = emptyList(),
    val defaultWhen: String? = null,
    val defaultWait: Int? = null,
    val phoneCapable: Boolean = true,
    val whenRef: WhenRef? = null,
    /**
     * Whether a source never set up is on (where the watch shows notifications). Off: everything new starts off; a
     * source the person made themselves (an ntfy subscription, an email rule) says true.
     */
    val defaultOn: Boolean = false,
    /**
     * No switch of its own: it is on while it is declared, and what uses it has the switch (the Automations source is
     * declared only while an automation sends a message).
     */
    val followsUse: Boolean = false,
    /** Its name in the App log, English; null: [name] (a name the person gave, or one in no language). */
    val logName: String? = null,
) {
    fun key(provider: ProviderId) = SourceKeys.of(provider, id)
}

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
 * Something a provider can do when a binding's trigger fires (role ACTION). Its key is "<providerId>/<id>". [fields]:
 * what the person fills in on the binding page. [watch]: it ends on the watch (a buzz, a message to the watch, a watch
 * setting); a binding needs the watch in its trigger or in one such action, or a phone-side step
 * ([BindingRules.phoneSide]). Additive: every provider's actions are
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
 * Something a provider tells the app has happened (role TRIGGER): "Doorbell rang", "An event of Work starts". Its key
 * is "<providerId>/<id>"; a binding on it is `Trigger(PROVIDER, key)`, fired by a TRIGGER_FIRED event. [fields]: the
 * names of the values a fire carries, `{name}` placeholders in the actions' texts. Additive: every provider's triggers
 * are there side by side. Never about the watch: a binding on one needs an action on the watch or a phone-side step.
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

/**
 * A provider as the registry lists it. [logLabel]: its name in the App log's lines ("Calendar reminders"). [page]: a
 * route that replaces the generic source page for every source (Phone forwarding keeps its own page).
 */
data class Provider(
    val id: ProviderId,
    val name: String,
    val roles: Set<Role>,
    val sources: List<SourceSpec> = emptyList(),
    val origin: Origin = Origin.BUILT_IN,
    val state: ProviderState = ProviderState.ON,
    val icon: String? = null,
    val logLabel: String = name,
    val ownPage: String? = null,
    val conditions: List<ConditionSpec> = emptyList(),
    /** The calendars it publishes (role DATA): their ids as Manage calendars has them. */
    val calendars: List<String> = emptyList(),
    /** What it can do in a binding (role ACTION). */
    val actions: List<ActionSpec> = emptyList(),
    /** What it can put on the watch (role CONTENT, exclusive per slot). */
    val content: List<ContentSpec> = emptyList(),
    /** What it tells the app has happened, for bindings (role TRIGGER). */
    val triggers: List<TriggerSpec> = emptyList(),
) {
    fun source(id: String): SourceSpec? = sources.firstOrNull { it.id == id }
}

/** "<providerId>/<sourceId>": "app:calendar/link:fam". */
object SourceKeys {
    /** A plugin's implicit source for its old notify calls. */
    const val DEFAULT = "default"

    fun of(provider: ProviderId, source: String) = "$provider/$source"
    fun provider(key: String) = ProviderId(key.substringBefore('/'))
    fun source(key: String) = key.substringAfter('/', "")
    fun default(provider: ProviderId) = of(provider, DEFAULT)

    /** The When scope of a source's own rule. */
    fun whenScope(key: String) = "src:$key"
}

/** Where a source's messages go: the watch, a notification on the phone, or both. */
enum class RemindOn(val key: String, val log: String) {
    WATCH("watch", "watch only"), PHONE("phone", "phone only"), BOTH("both", "watch and phone");

    val watch get() = this != PHONE
    val phone get() = this != WATCH

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: WATCH
    }
}

/**
 * One source's setup, for one watch or for all ("Same on all watches"). [waitMinutes]: how long a message may wait for
 * the rule or the watch ([UNTIL_DEADLINE]: until the message's deadline). [fields]: the provider's own. [isDefault]:
 * never changed by the person (the page says "Default", the first delivery logs it). The rule lives in the WhenStore.
 */
data class SourceSetup(
    val on: Boolean = false,
    val remindOn: RemindOn = RemindOn.WATCH,
    val waitMinutes: Int = DEFAULT_WAIT,
    val skipWords: String = "",
    val fields: Map<String, String> = emptyMap(),
    val isDefault: Boolean = false,
    /** How the watch alerts for its messages: an alert pattern's id (Normal: one buzz, as before). */
    val pattern: String = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL,
) {
    companion object {
        const val UNTIL_DEADLINE = -1
        const val DEFAULT_WAIT = 30
        val WAITS = listOf(0, 15, 30, 60, UNTIL_DEADLINE)
        /** A message without a deadline waits at most a day. */
        const val MAX_HOLD_MS = 24 * 3_600_000L

        /** The setup of a source never set up: on where the watch shows notifications (a phone-only one always). */
        fun defaults(spec: SourceSpec, showsNotifications: Boolean): SourceSetup = SourceSetup(
            on = spec.followsUse || spec.defaultOn && (showsNotifications || spec.urgent),
            remindOn = if (spec.urgent) RemindOn.BOTH else if (showsNotifications || !spec.phoneCapable) RemindOn.WATCH else RemindOn.PHONE,
            waitMinutes = spec.defaultWait ?: if (spec.urgent) 0 else DEFAULT_WAIT,
            fields = spec.fields.mapNotNull { f -> f.default?.let { f.id to it } }.toMap(),
            isDefault = true,
        )

        /** The preset of a new source's rule. */
        fun defaultWhen(spec: SourceSpec): String = spec.defaultWhen ?: if (spec.urgent) WhenPresets.ALWAYS else "not_asleep_driving"
    }
}

/**
 * A message of a source. [key] makes it one (dedupe for 24 h; null: none). [deadline]: when it is no use any more.
 * [summary]: what it is in the App log's words, never its title ("event at 15:00"); [reason]: why now ("10 min
 * before"); [deadlineText]: the deadline in the log's words ("the event starts"). [skipText]: what the skip words are
 * matched against (null: title and text). [watch]: the watch it is for (null: the one asked). [urgent]: this one
 * message is urgent (ntfy priority 5): the source's When rule and wait limit do not apply to it (When Always, no wait).
 */
data class SourceMessage(
    val title: String,
    val text: String,
    val kind: NotificationKind = NotificationKind.GENERIC,
    val app: String? = null,
    val key: String? = null,
    val deadline: Long? = null,
    val reason: String? = null,
    val watch: String? = null,
    val summary: String? = null,
    val deadlineText: String? = null,
    val skipText: String? = null,
    val urgent: Boolean = false,
)

/**
 * The step of the pipeline that decided, in order. The first ones decline, [WAITING] and [WATCH_AWAY] hold, the last
 * ones deliver (or fail). [PLUGIN_FILTER]: the provider skipped it itself (`sources.skipped`).
 */
enum class Layer(val log: String) {
    PLUGIN_FILTER("skipped by its provider"),
    OFF("off"),
    SKIP_WORD("skip word"),
    WHEN("rule"),
    DUPLICATE("already given"),
    NOT_SUPPORTED("not supported"),
    WAITING("waits for the rule"),
    WAIT_EXPIRED("wait over"),
    WATCH_AWAY("waits for the watch"),
    SENT_WATCH("sent to the watch"),
    SENT_PHONE("sent to the phone"),
    FAILED("failed"),
    /** Notifications to the watch paused (Watch controls): dropped, not sent after the pause. */
    PAUSED("paused");

    val held get() = this == WAITING || this == WATCH_AWAY
    val delivered get() = this == SENT_WATCH || this == SENT_PHONE
}

/** One decision, kept (the last [Outcomes.KEEP] per source and watch). Never a title or a text: [hash] of the key only. */
data class Outcome(val at: Long, val watch: String, val layer: Layer, val detail: String, val hash: String? = null)

/** What [SourcePipeline.submit] did with a message. */
sealed interface SubmitResult {
    /** Given now, to the watch and/or the phone. */
    data class Delivered(val watch: Boolean, val phone: Boolean) : SubmitResult
    /** Kept: it goes out once [layer] lets it, until [until]. */
    data class Held(val layer: Layer, val detail: String, val until: Long) : SubmitResult
    /** Not given: "<layer>: <detail>". */
    data class Declined(val layer: Layer, val detail: String) : SubmitResult
}
