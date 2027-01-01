package io.github.excusemi.pulsesquared.routine.model

/**
 * The subject a routine is listed under on the Routines page: its trigger's group. Stored by [id] in manifests;
 * the page orders groups as declared here.
 */
enum class Group(val id: String) {
    AGENDA("agenda"),
    WEATHER("weather"),
    HEALTH("health"),
    PLACES("places"),
    PHONE_NOTIFICATIONS("phone_notifications"),
    MESSAGES("messages"),
    WATCH("watch"),
    SLEEP("sleep"),
    OTHER("other");

    companion object {
        fun of(id: String?): Group = entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: OTHER
    }
}

/**
 * How a trigger happens. [MOMENT]: the provider publishes upcoming moments and the app schedules them (calendar
 * events, prayer times, rain spells). [EVENT]: it happens now (arrived, a message came in). [MIRROR]: an event with a
 * lifecycle on an outside object: begin, update, end (a phone notification).
 */
enum class Shape { MOMENT, EVENT, MIRROR }

/** One option of an enum param: its stored [id] and its label in the app's language. */
data class Option(val id: String, val label: String, /** What it does, under it in a list. */ val line: String = "", /** Older ids, still in saved routines, that mean this one. */ val was: Set<String> = emptySet()) {
    /** Whether a saved [id] is this option. */
    fun means(id: String?): Boolean = id == this.id || id in was
}

/** What kind of value a param takes; drawn by the routine page, checked by [Params]. */
sealed interface ParamType {
    /** Options to pick; [dynamic]: the provider gives them when the page opens, and they are stored as [Ref]s. */
    data class Enum(val options: List<Option>, val multi: Boolean = false, val dynamic: Boolean = false) : ParamType

    /**
     * Minutes, from [picks] or typed within [min]..[max]. [lead]: a time before a start, said "10 min before" and 0 "at
     * the start" (a calendar event's lead).
     */
    data class Duration(val picks: List<Int>, val min: Int = 0, val max: Int = 7 * 24 * 60, val multi: Boolean = false, val lead: Boolean = false) : ParamType

    data class Number(val min: Double, val max: Double, val step: Double = 1.0, val unit: String? = null) : ParamType

    /** A clock time "HH:MM". */
    data object Time : ParamType

    data class Text(val max: Int = 200, val placeholders: Boolean = false, val lines: Int = 1) : ParamType

    data object Switch : ParamType

    /** A reference param: things the person has elsewhere in the app ([RefKinds]). */
    data class Refs(val kind: String, val multi: Boolean = true) : ParamType

    /** Who calls: everyone, or the people and words of an app's filter ([io.github.excusemi.pulsesquared.notifications.AppFilter], as JSON). */
    data object Callers : ParamType

    /** How the watch alerts: only in the list, a buzz, a ring. */
    data object AlertPattern : ParamType

    /** The watch settings group editor (a settings step). */
    data object WatchSettings : ParamType
}

/** The reference kinds the app resolves. */
object RefKinds {
    const val CALENDAR = "calendar"
    const val PLACE = "place"
    const val APP = "app"
    const val NTFY = "ntfy"
    const val EMAIL = "email"
    const val CONTACT = "contact"

    /** A dynamic enum's option of [paramPath] ("js:prayer_times/prayer/prayers"). */
    fun option(paramPath: String) = "option:$paramPath"
    fun isOption(kind: String) = kind.startsWith("option:")
}

/**
 * A param of a trigger, condition or step. [label]: in the app's language. [default]: what a new call gets.
 * [help]: a line under it.
 */
data class ParamSpec(
    val id: String,
    val label: String,
    val type: ParamType,
    val required: Boolean = true,
    val default: Arg? = null,
    val help: String? = null,
    /** The param of the same call that must be chosen first (a message's "To" after its way of sending): until then this one is not asked or missed. */
    val after: String? = null,
)

/** A value a fire carries, a `{id}` placeholder in a step's texts. */
data class ValueSpec(val id: String, val label: String, val type: ValueType = ValueType.TEXT)

/** How a value is formatted in a text: TIME epoch ms as a clock time, DURATION minutes, DISTANCE metres. */
enum class ValueType { TEXT, TIME, DURATION, DISTANCE, NUMBER }

/**
 * A trigger a provider declares. [key]: "<provider>/<id>". [sentence]: its words with `{param}` places ("Als {kinds}
 * binnen {before} begint"). [lead]: the duration param whose minutes are taken off each moment's time (a MOMENT
 * only). [lateMinutes]: how long after a lead-0 moment it may still fire (null: 0). [tolerance]: a moment with the
 * same key moved by at most this many minutes is the same occurrence (a rain spell refined). [defaultOtherwise]:
 * Wait for MOMENT, Skip for the others, unless set. [retracts]: a fired moment that leaves the feed before its deadline
 * takes its message off the watch (an event deleted); false when the feed comes from the routines' own args (the
 * clock's times), so a moment gone means a routine was edited, and an edit never takes back what was sent.
 */
data class TriggerDef(
    val key: String,
    val name: String,
    val sentence: String,
    val group: Group,
    val shape: Shape,
    val params: List<ParamSpec> = emptyList(),
    val values: List<ValueSpec> = emptyList(),
    val lead: String? = null,
    val lateMinutes: Int? = null,
    val tolerance: Int = 0,
    val defaultOtherwise: Otherwise = if (shape == Shape.MOMENT) Otherwise.Wait() else Otherwise.Skip,
    /** Whether the trigger itself is about the watch (connected, button): a routine on it needs no watch step. */
    val watch: Boolean = false,
    val retracts: Boolean = true,
    /**
     * The title and text a new routine's message starts with: what it is, then its values, short enough for the
     * watch's two lines (about 15 and 14 characters); null: made from [name] and [values].
     */
    val message: Pair<String, String>? = null,
    /** How often it fires and at what, where the sentence cannot say it ("Once a day at most"); shown under it. */
    val about: String? = null,
    /**
     * The time param that places a whole-day moment ([io.github.excusemi.pulsesquared.routine.engine.Moment.wholeDay]):
     * it fires on its day at that time, a lead of whole days moves it that many days earlier at the same time (minutes
     * under a day do not move it). Null: a whole-day moment is planned as any other.
     */
    val dayTime: String? = null,
    /**
     * The trigger whose fire ends what waits on this one ("Do it later"): arrived ended by left. [endedByFlip]: a param
     * whose on/off the ending fire has the other way round (a fact turning on ended by it turning off).
     */
    val endedBy: String? = null,
    val endedByFlip: String? = null,
    /** Its values are known only when it fires (a Kotlin plugin that declares none): no {name} of a text is called wrong. */
    val openValues: Boolean = false,
    /** The plugin it is picked under in the list of starts ("Home Assistant"); null: its [group]. */
    val from: String? = null,
) {
    fun param(id: String) = params.firstOrNull { it.id == id }
}

/**
 * A condition a provider declares. [fact]: the fact key it reads (null: the app evaluates it). [op]: for a number or
 * text fact, how it is compared with the first param ([LT], [GT], [EQ], [IN], [WITHIN] for a time); null: a yes/no fact as it is.
 * [sentence] and [notSentence] follow "Only if" ("je niet slaapt"); [line] and [notLine] stand alone, as a row says them
 * ("Je slaapt niet"). Without them a row says the sentence with a capital.
 */
data class ConditionDef(
    val key: String,
    val name: String,
    val sentence: String,
    val notSentence: String = sentence,
    val group: Group = Group.OTHER,
    val params: List<ParamSpec> = emptyList(),
    val fact: String? = null,
    val op: String? = null,
    val line: String? = null,
    val notLine: String? = null,
    /** What it goes by, where its name cannot say it; shown where it is picked and under its row. */
    val about: String? = null,
) {
    fun param(id: String) = params.firstOrNull { it.id == id }

    /** What a row says, standing alone; [not]: the condition turned around. */
    fun line(not: Boolean): String =
        (if (not) notLine else line)?.takeIf { it.isNotBlank() } ?: (if (not) notSentence else sentence).replaceFirstChar { it.uppercase() }

    companion object {
        const val LT = "lt"
        const val GT = "gt"
        const val EQ = "eq"
        const val IN = "in"
        /** A time fact (epoch ms) at most the first param's minutes ahead (a passed one counts while the fact holds). */
        const val WITHIN = "within"
        val OPS = setOf(LT, GT, EQ, IN, WITHIN)
    }
}

/** What a provider declares for routines: its triggers, conditions, steps and suggested routines. */
data class RoutineDecls(
    val triggers: List<TriggerDef> = emptyList(),
    val conditions: List<ConditionDef> = emptyList(),
    val steps: List<StepDef> = emptyList(),
    val suggestions: List<SuggestionDef> = emptyList(),
)

/**
 * A step a provider declares. [watch]: it ends on the watch. [needs]: it only follows a trigger of that shape
 * (forwarding a phone notification needs a MIRROR). [phoneSide]: it may be all a routine does (send a message, a
 * Home Assistant action). [under]: the step as a trigger (by its key) has it, with a name or params of its own.
 */
data class StepDef(
    val key: String,
    val name: String,
    val params: List<ParamSpec> = emptyList(),
    val watch: Boolean = false,
    val needs: Shape? = null,
    val phoneSide: Boolean = false,
    val under: Map<String, StepDef> = emptyMap(),
    /** What it does, where its name cannot say it (a plugin's own words); shown under it. */
    val about: String? = null,
) {
    fun param(id: String) = params.firstOrNull { it.id == id }

    /** The step in a routine on the trigger [key]. */
    fun on(key: String?): StepDef = under[key] ?: this
}

/**
 * A ready-made routine a provider offers, off until the person takes it. [asks]: arg paths the person fills first
 * ("trigger.calendars").
 */
data class SuggestionDef(
    val key: String,
    val title: String,
    val about: String,
    val group: Group,
    val routine: Routine,
    val asks: List<String> = emptyList(),
)

/** Every declaration by key: the providers that are there now. Pure lookups; the app builds one from its registry. */
interface RoutineCatalog {
    fun trigger(key: String): TriggerDef?
    fun condition(key: String): ConditionDef?
    fun step(key: String): StepDef?

    /** The state of the provider of [key]: on, off (installed, turned off), or missing. */
    fun providerState(key: String): ProviderPresence

    fun triggers(): List<TriggerDef>
    fun conditions(): List<ConditionDef>
    fun steps(): List<StepDef>
    fun suggestions(): List<SuggestionDef> = emptyList()

    companion object {
        /** A catalog of fixed lists, for tests and previews. */
        fun of(triggers: List<TriggerDef>, conditions: List<ConditionDef> = emptyList(), steps: List<StepDef> = emptyList(),
            suggestions: List<SuggestionDef> = emptyList(), off: Set<String> = emptySet()): RoutineCatalog = object : RoutineCatalog {
            override fun trigger(key: String) = triggers.firstOrNull { it.key == key }
            override fun condition(key: String) = conditions.firstOrNull { it.key == key }
            override fun step(key: String) = steps.firstOrNull { it.key == key }
            override fun providerState(key: String): ProviderPresence {
                val p = key.substringBeforeLast('/')
                return when {
                    p in off -> ProviderPresence.OFF
                    (triggers.map { it.key } + conditions.map { it.key } + steps.map { it.key }).any { it.substringBeforeLast('/') == p } -> ProviderPresence.ON
                    else -> ProviderPresence.MISSING
                }
            }
            override fun triggers() = triggers
            override fun conditions() = conditions
            override fun steps() = steps
            override fun suggestions() = suggestions
        }
    }
}

enum class ProviderPresence { ON, OFF, MISSING }
