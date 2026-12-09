package io.github.excusemi.pulsesquared.providers.core

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.watch.WatchStore

/**
 * An app trigger: what starts a binding. [watch]: the trigger itself is about the
 * watch (a binding with it involves the watch already). [param]: what [Trigger.param] holds (an area's name, a fact's
 * key, a provider trigger's key); none for the others. [kinds]: the events it fires on.
 */
enum class TriggerKind(val key: String, val watch: Boolean, val param: TriggerParam = TriggerParam.NONE, vararg val kinds: EventKind) {
    WATCH_BUTTON("watch_button", true, TriggerParam.NONE, EventKind.WATCH_BUTTON_PRESSED),
    WATCH_CONNECTED("watch_connected", true, TriggerParam.NONE, EventKind.WATCH_CONNECTION_CHANGED),
    WATCH_DISCONNECTED("watch_disconnected", true, TriggerParam.NONE, EventKind.WATCH_CONNECTION_CHANGED),
    HOME_ENTERED("home_entered", false, TriggerParam.NONE, EventKind.HOME_ENTERED),
    HOME_LEFT("home_left", false, TriggerParam.NONE, EventKind.HOME_LEFT),
    AREA_ENTERED("area_entered", false, TriggerParam.AREA, EventKind.AREA_ENTERED),
    AREA_LEFT("area_left", false, TriggerParam.AREA, EventKind.AREA_LEFT),
    FELL_ASLEEP("fell_asleep", false, TriggerParam.NONE, EventKind.SLEEP_STARTED),
    WOKE_UP("woke_up", false, TriggerParam.NONE, EventKind.SLEEP_STOPPED),
    WAKEUP_ALARM_STOPPED("wakeup_alarm_stopped", false, TriggerParam.NONE, EventKind.WAKEUP_ALARM_STOPPED),
    AWAKE_CHECK_CONFIRMED("awake_check_confirmed", false, TriggerParam.NONE, EventKind.AWAKE_CHECK_CONFIRMED),
    AWAKE_CHECK_MISSED("awake_check_missed", false, TriggerParam.NONE, EventKind.AWAKE_CHECK_MISSED),
    /** Sleep left if going to bed now drops below [Trigger.param] minutes, once per evening ([io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger]). */
    SLEEP_LEFT("sleep_left", false, TriggerParam.MINUTES, EventKind.TRIGGER_FIRED),
    FACT_TRUE("fact_true", false, TriggerParam.FACT, EventKind.CONDITION_CHANGED),
    FACT_FALSE("fact_false", false, TriggerParam.FACT, EventKind.CONDITION_CHANGED),
    /** A provider's own trigger (`TRIGGER_FIRED`, plugin triggers too). */
    PROVIDER("provider", false, TriggerParam.PROVIDER, EventKind.TRIGGER_FIRED);

    companion object {
        fun of(key: String): TriggerKind? = entries.firstOrNull { it.key == key }

        /** What the trigger picker offers for a new binding: the watch button has its own binding, a provider trigger is picked by its provider. */
        val PICKABLE: List<TriggerKind> = entries.filter { it != WATCH_BUTTON && it != PROVIDER }
    }
}

enum class TriggerParam { NONE, AREA, FACT, PROVIDER, MINUTES }

/** A trigger with its [param] ("" for none). Stored as "<kind>" or "<kind>:<param>". */
data class Trigger(val kind: TriggerKind, val param: String = "") {
    val key: String get() = if (param.isEmpty()) kind.key else "${kind.key}:$param"

    /** Whether [e] fires it. */
    fun matches(e: Event): Boolean {
        if (e.kind !in kind.kinds) return false
        fun field(name: String) = e.fields[name]?.value
        return when (kind) {
            TriggerKind.WATCH_CONNECTED -> field(CONNECTED) == true
            TriggerKind.WATCH_DISCONNECTED -> field(CONNECTED) == false
            TriggerKind.AREA_ENTERED, TriggerKind.AREA_LEFT -> param.isNotEmpty() && (field(AREA) as? String).equals(param, ignoreCase = true)
            TriggerKind.FACT_TRUE -> field(KEY) == param && field(VALUE) == "yes"
            TriggerKind.FACT_FALSE -> field(KEY) == param && field(VALUE) == "no"
            TriggerKind.PROVIDER -> field(TRIGGER) == param
            TriggerKind.SLEEP_LEFT -> param.isNotEmpty() && field(TRIGGER) == io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger.PREFIX + param
            else -> true
        }
    }

    companion object {
        const val CONNECTED = "connected"
        const val AREA = "area"
        const val KEY = "key"
        const val VALUE = "value"
        const val TRIGGER = "trigger"

        fun of(key: String?): Trigger? {
            val k = key?.trim().orEmpty()
            val kind = TriggerKind.of(k.substringBefore(':')) ?: return null
            val param = k.substringAfter(':', "")
            if (kind.param == TriggerParam.MINUTES && param.toIntOrNull()?.takeIf { it > 0 } == null) return null
            return if (kind.param != TriggerParam.NONE && param.isEmpty()) null else Trigger(kind, if (kind.param == TriggerParam.NONE) "" else param)
        }
    }
}

/** What happens to the next steps when a step fails: they run anyway, or the run stops there. */
enum class OnFail { CONTINUE, STOP }

/** One action of a binding: the action's key ("<provider>/<id>"), the person's field values, and what a failure does. */
data class ActionStep(val action: String, val params: Map<String, String> = emptyMap(), val onFail: OnFail = OnFail.CONTINUE)

/**
 * A trigger and its ordered actions, for one watch or all ([SourceStore.ALL]).
 * Its "When" rule is under scope [scope] (`when.binding@bind:<id>`), kept with the binding's [watch]. The watch button's
 * list is the first binding ([BUTTON]); it keeps its own store ([io.github.excusemi.pulsesquared.watchbutton.ButtonPlan]).
 */
data class Binding(
    val id: String,
    val trigger: Trigger,
    val actions: List<ActionStep> = emptyList(),
    val watch: String = SourceStore.ALL,
    val on: Boolean = true,
) {
    val scope: String get() = scopeOf(id)

    /** For [watch] key [w]: this binding is for every watch or for that one. */
    fun isFor(w: String): Boolean = watch == SourceStore.ALL || watch == w

    companion object {
        /** The watch button's binding: its actions are the ButtonPlan of each watch. */
        const val BUTTON = "button"
        fun scopeOf(id: String) = "bind:$id"
        val ID = Regex("[a-z0-9_-]{1,40}")
    }
}

/** Why a binding cannot be kept or run. */
enum class BindingProblem {
    /**
     * Nothing on the watch and nothing for the person: the trigger is not the watch's, no action ends on the watch, and
     * none is a message sent or a Home Assistant action ([BindingRules.phoneSide]).
     */
    NO_WATCH,
    NO_ACTIONS,
    /** A trigger that needs a name or key has none. */
    NO_PARAM,
}

/** The rules a binding is checked against. Pure. */
object BindingRules {
    /** Whether [b] involves the watch: its trigger, or an action that ends on the watch ([ActionSpec.watch]). */
    fun involvesWatch(b: Binding, spec: (String) -> ActionSpec?): Boolean =
        b.trigger.kind.watch || b.actions.any { spec(it.action)?.watch == true }

    /** The Home Assistant connection's provider: its actions run on the phone and may make a routine of their own. */
    const val HOME_ASSISTANT = "plugin:home_assistant_mqtt"

    /** An action that ends on the phone side and may be all a routine does: "Send a message", or a Home Assistant action. */
    fun phoneSide(action: String): Boolean =
        action == io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.key(io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider.SEND) ||
            action.substringBefore('/') == HOME_ASSISTANT

    /** [b] does nothing on the watch, only phone-side steps ([phoneSide]): a phone-only routine. */
    fun phoneOnly(b: Binding, spec: (String) -> ActionSpec?): Boolean =
        b.actions.isNotEmpty() && !involvesWatch(b, spec) && b.actions.any { phoneSide(it.action) }

    /** The first problem of [b]; null when it may be kept and run. A phone-only routine ([phoneOnly]) may. */
    fun problem(b: Binding, spec: (String) -> ActionSpec?): BindingProblem? = when {
        b.trigger.kind.param != TriggerParam.NONE && b.trigger.param.isBlank() -> BindingProblem.NO_PARAM
        b.actions.isEmpty() -> BindingProblem.NO_ACTIONS
        !involvesWatch(b, spec) && b.actions.none { phoneSide(it.action) } -> BindingProblem.NO_WATCH
        else -> null
    }

    /** The App log's words for [p]. */
    fun words(p: BindingProblem): String = when (p) {
        BindingProblem.NO_WATCH -> "refused: nothing on the watch (the trigger is not the watch's, no action ends on the watch, and none sends a message or runs a Home Assistant action)"
        BindingProblem.NO_ACTIONS -> "no actions"
        BindingProblem.NO_PARAM -> "the trigger has no area or fact"
    }

    /** [list] with [step] moved one place up ([by] -1) or down (+1). */
    fun <T> move(list: List<T>, index: Int, by: Int): List<T> {
        val j = index + by
        if (index !in list.indices || j !in list.indices) return list
        return list.toMutableList().apply { add(j, removeAt(index)) }
    }
}

/** The bindings as kept: `bind.list` under [SourceStore.ALL], one JSON list; and each binding's last run. */
class BindingStore(private val watches: WatchStore) {
    private val gson = Gson()

    fun all(): List<Binding> = decode(runCatching { watches.get(SourceStore.ALL, LIST)?.value }.getOrNull())

    fun get(id: String): Binding? = all().firstOrNull { it.id == id }

    fun save(list: List<Binding>) = watches.put(SourceStore.ALL, LIST, encode(list))

    /** Adds or replaces [b] (by id). */
    fun put(b: Binding) {
        val list = all()
        save(if (list.any { it.id == b.id }) list.map { if (it.id == b.id) b else it } else list + b)
    }

    fun remove(id: String) = save(all().filter { it.id != id })

    /** A new id: "b1", "b2", ... */
    fun newId(): String {
        val taken = all().map { it.id }.toSet()
        return generateSequence(1) { it + 1 }.map { "b$it" }.first { it !in taken }
    }

    /** The last run of each binding (the watch button's by "button@<watch>"). */
    fun runs(): Map<String, BindingRun> = runCatching {
        val o = JsonParser.parseString(watches.get(SourceStore.ALL, RUNS)?.value ?: return emptyMap()).asJsonObject
        o.entrySet().associate { (k, v) -> k to gson.fromJson(v, BindingRun::class.java) }
    }.getOrDefault(emptyMap())

    fun saveRun(key: String, run: BindingRun) {
        val all = runs() + (key to run)
        watches.put(SourceStore.ALL, RUNS, JsonObject().apply { all.forEach { (k, v) -> add(k, gson.toJsonTree(v)) } }.toString())
    }

    companion object {
        const val LIST = "bind.list"
        const val RUNS = "bind.runs"

        fun encode(list: List<Binding>): String = JsonArray().apply {
            list.forEach { b ->
                add(JsonObject().apply {
                    addProperty("id", b.id)
                    addProperty("trigger", b.trigger.key)
                    addProperty("watch", b.watch)
                    addProperty("on", b.on)
                    add("actions", JsonArray().apply {
                        b.actions.forEach { a ->
                            add(JsonObject().apply {
                                addProperty("action", a.action)
                                if (a.onFail != OnFail.CONTINUE) addProperty("onFail", a.onFail.name.lowercase())
                                if (a.params.isNotEmpty()) add("params", JsonObject().apply { a.params.forEach { (k, v) -> addProperty(k, v) } })
                            })
                        }
                    })
                })
            }
        }.toString()

        /** The list stored as [encode]; a binding that does not read (an unknown trigger) is left out, never the others. */
        fun decode(text: String?): List<Binding> {
            val arr = runCatching { JsonParser.parseString(text ?: return emptyList()).asJsonArray }.getOrNull() ?: return emptyList()
            return arr.mapNotNull { e ->
                runCatching {
                    val o = e.asJsonObject
                    val id = o.get("id").asString
                    val trigger = Trigger.of(o.get("trigger")?.asString) ?: return@runCatching null
                    val actions = o.getAsJsonArray("actions")?.mapNotNull { x ->
                        val a = x.asJsonObject
                        val key = a.get("action")?.asString ?: return@mapNotNull null
                        ActionStep(key, a.getAsJsonObject("params")?.entrySet()?.associate { (k, v) -> k to v.asString }.orEmpty(),
                            if (a.get("onFail")?.asString == "stop") OnFail.STOP else OnFail.CONTINUE)
                    }.orEmpty()
                    Binding(id, trigger, actions, o.get("watch")?.asString ?: SourceStore.ALL, o.get("on")?.asBoolean ?: true)
                }.getOrNull()
            }.distinctBy { it.id }
        }
    }
}
