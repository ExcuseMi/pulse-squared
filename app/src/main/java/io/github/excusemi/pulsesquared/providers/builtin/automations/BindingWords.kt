package io.github.excusemi.pulsesquared.providers.builtin.automations

import android.content.res.Resources
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.core.TriggerRef

/** A trigger in the app's words: "Arrived home", "Arrived at Work", "Rain within 30 min", "Doorbell (Home Assistant)". */
object BindingWords {
    fun kindName(res: Resources, k: TriggerKind): String = res.getString(when (k) {
        TriggerKind.WATCH_BUTTON -> R.string.bind_t_watch_button
        TriggerKind.WATCH_CONNECTED -> R.string.bind_t_watch_connected
        TriggerKind.WATCH_DISCONNECTED -> R.string.bind_t_watch_disconnected
        TriggerKind.HOME_ENTERED -> R.string.bind_t_home_entered
        TriggerKind.HOME_LEFT -> R.string.bind_t_home_left
        TriggerKind.AREA_ENTERED -> R.string.bind_t_area_entered
        TriggerKind.AREA_LEFT -> R.string.bind_t_area_left
        TriggerKind.FELL_ASLEEP -> R.string.bind_t_fell_asleep
        TriggerKind.WOKE_UP -> R.string.bind_t_woke_up
        TriggerKind.WAKEUP_ALARM_STOPPED -> R.string.bind_t_wakeup_alarm_stopped
        TriggerKind.AWAKE_CHECK_CONFIRMED -> R.string.bind_t_awake_check_confirmed
        TriggerKind.AWAKE_CHECK_MISSED -> R.string.bind_t_awake_check_missed
        TriggerKind.SLEEP_LEFT -> R.string.bind_t_sleep_left
        TriggerKind.FACT_TRUE -> R.string.bind_t_fact_true
        TriggerKind.FACT_FALSE -> R.string.bind_t_fact_false
        TriggerKind.PROVIDER -> R.string.bind_t_provider
    }).let { if (k == TriggerKind.PROVIDER) it.replace("%1\$s", "") else it }

    /**
     * [t] in words; [factName]: a fact's name by its key (the registry's), else the key; [triggerName]: a provider
     * trigger's name by its key ("Doorbell (Home Assistant)"; a built-in's without its provider), else the key.
     */
    fun of(res: Resources, t: Trigger, factName: (String) -> String? = ::registryFact, triggerName: (String) -> String? = { registryTrigger(res, it) }): String = when (t.kind) {
        TriggerKind.AREA_ENTERED -> res.getString(R.string.bind_t_area_entered_at, t.param)
        TriggerKind.AREA_LEFT -> res.getString(R.string.bind_t_area_left_at, t.param)
        // "Rain within 15 min" (yes goes without saying), "Rain within 15 min: no"; a condition no plugin declares says so, never its key.
        TriggerKind.FACT_TRUE, TriggerKind.FACT_FALSE -> factName(t.param)?.let { if (t.kind == TriggerKind.FACT_TRUE) it else res.getString(R.string.bind_t_fact_false_of, it) }
            ?: if (io.github.excusemi.pulsesquared.providers.core.FactUse.missing(t.param)) res.getString(R.string.when_f_gone_short)
            else if (t.kind == TriggerKind.FACT_TRUE) t.param else res.getString(R.string.bind_t_fact_false_of, t.param)
        TriggerKind.PROVIDER -> res.getString(R.string.bind_t_provider, triggerName(t.param) ?: t.param)
        TriggerKind.SLEEP_LEFT -> res.getString(R.string.bind_t_sleep_left_of, hours(res, t.param.toIntOrNull() ?: 0))
        else -> kindName(res, t.kind)
    }

    /**
     * [t] as the start of a sentence: "When you wake up", "When you arrive at Work", "When rain within 15 min starts".
     * The routine's conditions follow it ([io.github.excusemi.pulsesquared.conditions.ruleSentence]).
     */
    fun sentence(res: Resources, t: Trigger, factName: (String) -> String? = ::registryFact, triggerName: (String) -> String? = { registryTrigger(res, it) }): String = when (t.kind) {
        TriggerKind.WATCH_BUTTON -> res.getString(R.string.bind_w_watch_button)
        TriggerKind.WATCH_CONNECTED -> res.getString(R.string.bind_w_watch_connected)
        TriggerKind.WATCH_DISCONNECTED -> res.getString(R.string.bind_w_watch_disconnected)
        TriggerKind.HOME_ENTERED -> res.getString(R.string.bind_w_home_entered)
        TriggerKind.HOME_LEFT -> res.getString(R.string.bind_w_home_left)
        TriggerKind.AREA_ENTERED -> res.getString(R.string.bind_w_area_entered, t.param)
        TriggerKind.AREA_LEFT -> res.getString(R.string.bind_w_area_left, t.param)
        TriggerKind.FELL_ASLEEP -> res.getString(R.string.bind_w_fell_asleep)
        TriggerKind.WOKE_UP -> res.getString(R.string.bind_w_woke_up)
        TriggerKind.WAKEUP_ALARM_STOPPED -> res.getString(R.string.bind_w_wakeup_alarm_stopped)
        TriggerKind.AWAKE_CHECK_CONFIRMED -> res.getString(R.string.bind_w_awake_check_confirmed)
        TriggerKind.AWAKE_CHECK_MISSED -> res.getString(R.string.bind_w_awake_check_missed)
        TriggerKind.SLEEP_LEFT -> res.getString(R.string.bind_w_sleep_left, hours(res, t.param.toIntOrNull() ?: 0))
        TriggerKind.FACT_TRUE, TriggerKind.FACT_FALSE -> (factName(t.param) ?: res.getString(R.string.when_f_gone_short)).let {
            res.getString(if (t.kind == TriggerKind.FACT_TRUE) R.string.bind_w_fact_true else R.string.bind_w_fact_false, it.replaceFirstChar { c -> c.lowercase() })
        }
        TriggerKind.PROVIDER -> res.getString(R.string.bind_w_provider, triggerName(t.param) ?: t.param)
    }

    /** "7 h", "6 h 30 min": a threshold of sleep left. */
    fun hours(res: Resources, minutes: Int): String = when {
        minutes < 60 -> res.getString(R.string.when_v_minutes, minutes)
        minutes % 60 == 0 -> res.getString(R.string.rules_v_hours, minutes / 60)
        else -> res.getString(R.string.rules_v_hours_minutes, minutes / 60, minutes % 60)
    }

    /** A fact's name, its plugin on or off (an off plugin keeps its manifest's labels). */
    fun registryFact(key: String): String? = io.github.excusemi.pulsesquared.providers.core.FactUse.label(key)

    /** "Weather plugin is off" for a routine whose condition comes from a plugin that is off; null otherwise. */
    fun factOff(res: Resources, t: Trigger): String? = t.takeIf { it.kind == TriggerKind.FACT_TRUE || it.kind == TriggerKind.FACT_FALSE }
        ?.let { io.github.excusemi.pulsesquared.providers.core.FactUse.offPlugin(it.param) }?.let { res.getString(R.string.bind_fact_plugin_off, it) }

    fun registryTrigger(res: Resources, key: String): String? = runCatching { ProviderRegistry.app.trigger(key)?.let { name(res, it) } }.getOrNull()

    /** A provider trigger's name: a plugin's with the plugin's name after it, a built-in's alone ("An event of Work starts"). */
    fun name(res: Resources, r: TriggerRef): String = if (r.provider.id.builtIn) r.spec.name else res.getString(R.string.bind_t_provider_of, r.spec.name, r.provider.name)
}

/**
 * One row of the trigger picker: the [trigger] it gives, its [name], and the [group] it is listed under (a provider's
 * name; null: the app's own). [fields]: what a provider trigger carries, `{name}` placeholders for the actions.
 */
data class TriggerChoice(val trigger: Trigger, val name: String, val group: String? = null, val fields: List<String> = emptyList(), val calendar: String? = null)

/**
 * The trigger picker's rows: the app's own triggers first (an area or a fact picked on the page after), then every
 * provider's triggers (providers that are on), each under its provider's name.
 */
object TriggerChoices {
    fun of(res: Resources, registry: ProviderRegistry = ProviderRegistry.app): List<TriggerChoice> {
        val app = TriggerKind.PICKABLE.map { TriggerChoice(Trigger(it), BindingWords.kindName(res, it)) }
        val providers = registry.triggers().map { r ->
            // A calendar's start and end carry the calendar's name: the picker asks for the calendar after "An event starts".
            val cal = TriggerPicker.calendarOf(r.key)?.let { id -> r.provider.sources.firstOrNull { it.id == id }?.name ?: id }
            TriggerChoice(Trigger(TriggerKind.PROVIDER, r.key), r.spec.name, r.provider.name, r.spec.fields, cal)
        }
        return app + providers
    }

    /** The row of [choices] that is [t]: the very trigger, else the row of its kind (an area or a fact picked after); null for none (a provider trigger that is gone). */
    fun selected(choices: List<TriggerChoice>, t: Trigger): Int? =
        choices.indexOfFirst { it.trigger == t }.takeIf { it >= 0 }
            ?: choices.indexOfFirst { t.kind != TriggerKind.PROVIDER && it.trigger.kind == t.kind && it.trigger.param.isEmpty() }.takeIf { it >= 0 }
}

/** The trigger picker's groups, in order; [OTHER] is one group per connection or plugin, under its name. */
enum class TriggerGroup { WATCH, PLACES, YOU, WAKEUP, CONDITIONS, CALENDAR, OTHER }

/** What an entry of the trigger picker asks for after it: a place, a condition or a calendar. */
enum class TriggerStep { ARRIVE, LEAVE, TURNS_YES, TURNS_NO, EVENT_STARTS, EVENT_ENDS, SLEEP_LEFT }

/**
 * One entry of the trigger picker: the [trigger] it gives, or the [step] that picks its place, condition or calendar
 * after; [choice]: the listed trigger it stands for (a connection's or a plugin's); [button]: the watch
 * button, which has a page of its own.
 */
data class TriggerEntry(val id: String, val group: TriggerGroup, val trigger: Trigger? = null, val step: TriggerStep? = null, val choice: TriggerChoice? = null, val button: Boolean = false)

/** One choice of a second step ([TriggerStep]): its [name], the [trigger] it gives, its [group] and heading ("" for none). */
data class TriggerOption(val id: String, val name: String, val trigger: Trigger, val group: String = "", val groupName: String = "")

/** A condition a trigger can be on: its key, its name and who gives it. */
data class FactChoice(val key: String, val name: String, val provider: String)

/**
 * The trigger picker: grouped like "Add a condition", with what has variants
 * parameterised. "Arrive at a place" and "Leave a place" ask for the place after (home, or an area), "A condition
 * turns yes / no" for the condition, "An event starts / ends" for the calendar. Every pick ends in the same [Trigger]
 * as the old one-row-per-trigger list. Pure.
 */
object TriggerPicker {
    const val BUTTON = "button"
    private val CALENDAR_PREFIX = io.github.excusemi.pulsesquared.providers.core.ProviderId.CALENDAR.toString() + "/"

    /** The calendar id of a calendar trigger's key ("app:calendar/starts:<id>"); null for any other key. */
    fun calendarOf(key: String): String? = key.takeIf { it.startsWith(CALENDAR_PREFIX) }?.substringAfter('/')?.substringAfter(':', "")?.takeIf { it.isNotEmpty() }

    private fun edgeOf(key: String): TriggerStep? = key.takeIf { calendarOf(it) != null }?.substringAfter('/')?.let {
        if (it.startsWith("starts:")) TriggerStep.EVENT_STARTS else if (it.startsWith("ends:")) TriggerStep.EVENT_ENDS else null
    }

    /** The entries, in group order; [button]: the watch button is offered (a new routine on a watch with one). */
    fun entries(choices: List<TriggerChoice>, button: Boolean = false): List<TriggerEntry> {
        val out = mutableListOf<TriggerEntry>()
        fun kind(k: TriggerKind, g: TriggerGroup) { out += TriggerEntry(k.key, g, Trigger(k)) }
        kind(TriggerKind.WATCH_CONNECTED, TriggerGroup.WATCH)
        kind(TriggerKind.WATCH_DISCONNECTED, TriggerGroup.WATCH)
        if (button) out += TriggerEntry(BUTTON, TriggerGroup.WATCH, button = true)
        out += TriggerEntry("arrive", TriggerGroup.PLACES, step = TriggerStep.ARRIVE)
        out += TriggerEntry("leave", TriggerGroup.PLACES, step = TriggerStep.LEAVE)
        kind(TriggerKind.FELL_ASLEEP, TriggerGroup.YOU)
        kind(TriggerKind.WOKE_UP, TriggerGroup.YOU)
        out += TriggerEntry("sleep_left", TriggerGroup.YOU, step = TriggerStep.SLEEP_LEFT)
        kind(TriggerKind.WAKEUP_ALARM_STOPPED, TriggerGroup.WAKEUP)
        kind(TriggerKind.AWAKE_CHECK_CONFIRMED, TriggerGroup.WAKEUP)
        kind(TriggerKind.AWAKE_CHECK_MISSED, TriggerGroup.WAKEUP)
        out += TriggerEntry("turns_yes", TriggerGroup.CONDITIONS, step = TriggerStep.TURNS_YES)
        out += TriggerEntry("turns_no", TriggerGroup.CONDITIONS, step = TriggerStep.TURNS_NO)
        val provided = choices.filter { it.trigger.kind == TriggerKind.PROVIDER }
        if (provided.any { edgeOf(it.trigger.param) == TriggerStep.EVENT_STARTS }) out += TriggerEntry("event_starts", TriggerGroup.CALENDAR, step = TriggerStep.EVENT_STARTS)
        if (provided.any { edgeOf(it.trigger.param) == TriggerStep.EVENT_ENDS }) out += TriggerEntry("event_ends", TriggerGroup.CALENDAR, step = TriggerStep.EVENT_ENDS)
        provided.filter { calendarOf(it.trigger.param) == null }.forEach { out += TriggerEntry(it.trigger.key, TriggerGroup.OTHER, it.trigger, choice = it) }
        return out
    }

    /** The heading id of an entry's group: one per connection or plugin. */
    fun groupId(e: TriggerEntry): String = if (e.group == TriggerGroup.OTHER) "other:" + e.choice?.group.orEmpty() else e.group.name

    /**
     * The choices of [step]: home ([home] its name) then the [areas] for a place; the [facts] (grouped like "Add a
     * condition": calendar, weather, then by provider) for a condition; the calendars of [choices] for an event.
     */
    fun options(step: TriggerStep, home: String, areas: List<String>, facts: List<FactChoice>, choices: List<TriggerChoice>,
                calendarGroup: String = "", weatherGroup: String = "", hours: (Int) -> String = { "${it / 60} h" + (if (it % 60 != 0) " ${it % 60} min" else "") }): List<TriggerOption> = when (step) {
        TriggerStep.ARRIVE, TriggerStep.LEAVE -> {
            val arrive = step == TriggerStep.ARRIVE
            listOf(TriggerOption("home", home, Trigger(if (arrive) TriggerKind.HOME_ENTERED else TriggerKind.HOME_LEFT))) +
                areas.map { TriggerOption("area:$it", it, Trigger(if (arrive) TriggerKind.AREA_ENTERED else TriggerKind.AREA_LEFT, it)) }
        }
        TriggerStep.TURNS_YES, TriggerStep.TURNS_NO -> {
            val kind = if (step == TriggerStep.TURNS_YES) TriggerKind.FACT_TRUE else TriggerKind.FACT_FALSE
            facts.map { f ->
                val (id, name) = when (io.github.excusemi.pulsesquared.conditions.WhenPicker.groupOf(f.key)) {
                    io.github.excusemi.pulsesquared.conditions.PickGroup.CALENDAR -> "CALENDAR" to calendarGroup
                    io.github.excusemi.pulsesquared.conditions.PickGroup.WEATHER -> "WEATHER" to weatherGroup
                    else -> "other:" + f.provider to f.provider
                }
                TriggerOption(f.key, f.name, Trigger(kind, f.key), id, name)
            }.sortedBy { o -> when (o.group) { "CALENDAR" -> 0; "WEATHER" -> 1; else -> 2 } }
        }
        TriggerStep.EVENT_STARTS, TriggerStep.EVENT_ENDS -> choices.filter { edgeOf(it.trigger.param) == step }
            .map { TriggerOption(it.trigger.param, it.calendar ?: calendarOf(it.trigger.param).orEmpty(), it.trigger) }
        TriggerStep.SLEEP_LEFT -> io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.CHOICES
            .map { m -> TriggerOption(m.toString(), hours(m), Trigger(TriggerKind.SLEEP_LEFT, m.toString())) }
    }

    /** The entry [t] was picked from: the very trigger's, else the step that gives it; null for none (a trigger that is gone). */
    fun entryOf(entries: List<TriggerEntry>, t: Trigger): TriggerEntry? =
        entries.firstOrNull { it.trigger == t } ?: stepOf(t)?.let { s -> entries.firstOrNull { it.step == s } }

    /** The step whose options hold [t]; null for a trigger without one. */
    fun stepOf(t: Trigger): TriggerStep? = when (t.kind) {
        TriggerKind.HOME_ENTERED, TriggerKind.AREA_ENTERED -> TriggerStep.ARRIVE
        TriggerKind.HOME_LEFT, TriggerKind.AREA_LEFT -> TriggerStep.LEAVE
        TriggerKind.FACT_TRUE -> TriggerStep.TURNS_YES
        TriggerKind.FACT_FALSE -> TriggerStep.TURNS_NO
        TriggerKind.PROVIDER -> edgeOf(t.param)
        TriggerKind.SLEEP_LEFT -> TriggerStep.SLEEP_LEFT
        else -> null
    }
}
