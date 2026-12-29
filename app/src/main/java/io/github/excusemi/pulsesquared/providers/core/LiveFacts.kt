package io.github.excusemi.pulsesquared.providers.core

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.RuleCodec
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.watch.AppStores
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The app's side of the [FactStore]: each change of a fact's value is an App log line and a CONDITION_CHANGED event
 * (which, debounced, rechecks the rules), and a fact going stale is told at its time while the app runs.
 */
object LiveFacts {
    /** The CONDITION_CHANGED field of what the provider said before (a routine fires on a real turn only). */
    const val SAID = "said_before"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timer: Job? = null
    @Volatile private var installed = false

    /** Where the facts are kept across a restart ([FactStore.restore]). */
    const val KEPT = "provider_facts"

    private val kept = Any()

    /**
     * Whether [now] is written over [last], the facts as kept: when a value, an end or a fact changed, else at most every
     * [KEPT_AT_MS] (a provider that works its facts out every few minutes only moves the time they are from).
     */
    fun toKeep(last: Collection<Fact>, now: Collection<Fact>): Boolean {
        val before = last.associateBy { it.key }
        return before.size != now.size || now.any { f -> before[f.key].let { it == null || it.copy(at = f.at) != f || f.at - it.at >= KEPT_AT_MS } }
    }

    const val KEPT_AT_MS = 60 * 60_000L

    /** [keep]: where the facts are kept across a restart (the app's store); null: not kept. */
    fun install(store: FactStore = FactStore.app, keep: io.github.excusemi.pulsesquared.watch.KeyValueStore? = null) {
        if (installed) return
        installed = true
        keep?.let { kv ->
            val saved = runCatching { FactStore.decode(kv.get(KEPT)) }.getOrDefault(emptyList())
            if (saved.isNotEmpty()) {
                store.restore(saved)
                AppLog.log(LogSource.App, "Facts: ${saved.size} kept from before the start (${saved.count { it.current(System.currentTimeMillis()) != null }} still valid)")
            }
            var last: Collection<Fact> = saved
            store.onKept = { all ->
                synchronized(kept) { if (toKeep(last, all)) runCatching { kv.put(KEPT, FactStore.encode(all)) }.onSuccess { last = all } }
            }
        }
        store.onChange = { changes ->
            changes.forEach { ch ->
                AppLog.log(LogSource.App, line(ch))
                runCatching {
                    Events.emit(EventKind.CONDITION_CHANGED, Actor.app(), mapOf(
                        "key" to EventField(ch.key),
                        "value" to EventField(word(ch.value)),
                        // What the provider said last (also before a stale gap or the app's start): a trigger fires on a real turn only.
                        SAID to EventField(word(ch.said)),
                    ), watch = "")
                }
            }
            schedule(store)
        }
        schedule(store)
    }

    /** "Fact js:weather/windy: no, was unknown (new value, valid until 15:00)"; a calendar's fact by the calendar's name. */
    fun line(ch: FactChange, zone: ZoneId = ZoneId.systemDefault(), key: (String) -> String = io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarFacts::logKey): String =
        "Fact ${key(ch.key)}: ${word(ch.value)}, was ${word(ch.before)} (${ch.why}" +
            (ch.fact?.validUntil?.takeIf { ch.value != null }?.let { ", valid until " + hm(it, zone) } ?: "") + ")"

    fun word(v: Boolean?) = when (v) { true -> "yes"; false -> "no"; null -> "unknown" }

    private fun hm(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).let { "%02d:%02d".format(java.util.Locale.ROOT, it.hour, it.minute) }

    /** A wait until the next fact goes stale, then its change. */
    @Synchronized
    private fun schedule(store: FactStore) {
        timer?.cancel()
        val next = store.nextExpiry() ?: return
        timer = scope.launch {
            delay((next - System.currentTimeMillis()).coerceAtLeast(1_000L))
            store.expire()
            schedule(store)
        }
    }

    /** Remote help's "facts" part: each fact's value, age and validity, and its name. */
    fun stateJson(store: FactStore = FactStore.app, registry: ProviderRegistry = ProviderRegistry.app, now: Long = System.currentTimeMillis()): JsonObject = JsonObject().apply {
        val declared = registry.conditions().associateBy { it.key }
        val keys = (declared.keys + store.all.value.keys).sorted()
        for (k in keys) add(k, JsonObject().apply {
            val f = store.fact(k)
            declared[k]?.let { addProperty("name", it.spec.name) } ?: addProperty("declared", false)
            addProperty("value", word(f?.current(now)))
            if (f != null) {
                addProperty("said", word(f.value))
                addProperty("ageMin", (now - f.at) / 60_000)
                addProperty("stale", f.stale(now))
                f.validUntil?.let { addProperty("validUntil", Instant.ofEpochMilli(it).toString()) }
            } else addProperty("said", "never")
        })
    }
}

/**
 * Which provider facts the person's rules use, so a provider works them out only then (the weather fetches only for a
 * rule or a source of its own). [changed] tells the providers that a rule changed.
 */
object FactUse {
    private val listeners = CopyOnWriteArrayList<(Context) -> Unit>()

    fun listen(l: (Context) -> Unit) { listeners += l }

    /** Tests: the runners of an earlier app listen no more. */
    internal fun resetForTest() = listeners.clear()

    fun changed(context: Context) = listeners.forEach { runCatching { it(context.applicationContext) } }

    /** The fact keys of the custom rules in [raw] (the stored "when." values, each a watch store envelope). Pure. */
    fun keys(raw: Iterable<String>): Set<String> = conditions(raw).filterIsInstance<Condition.Fact>().mapTo(LinkedHashSet()) { it.key }

    /** The conditions of the custom rules in [raw] (a preset has none of its own here). Pure. */
    fun conditions(raw: Iterable<String>): List<Condition> = raw.flatMap { r ->
        runCatching {
            val env = JsonParser.parseString(r).asJsonObject
            val choice = JsonParser.parseString(env.get("v").asString).asJsonObject
            if (choice.get("preset")?.takeIf { !it.isJsonNull } != null) emptyList()
            else RuleCodec.decode(choice.get("custom")?.asString)?.all.orEmpty()
        }.getOrDefault(emptyList())
    }

    /**
     * The minutes of the sleep left conditions of any rule on any watch and of the While routines that are on: the
     * crossings [io.github.excusemi.pulsesquared.sleepleft.SleepLeftRunner] looks at. Reads the whole store.
     */
    fun sleepLeftMinutes(context: Context): Set<Int> = runCatching {
        val kv = AppStores.LocalKeyValueStore(context.applicationContext)
        (conditions(kv.keys().filter { it.startsWith("when.") && !it.substringBefore('@').endsWith(".state") }.mapNotNull { kv.get(it) }) + whileConditions(kv))
            .filterIsInstance<Condition.SleepLeft>().map { it.minutes }.toSortedSet()
    }.getOrDefault(emptySet())

    /**
     * The fact keys used by any rule on any watch, and by the routines that are on ("Rain within 15 min turns
     * yes"). Reads the whole store: not on the main thread, not often.
     */
    fun used(context: Context): Set<String> = runCatching {
        val kv = AppStores.LocalKeyValueStore(context.applicationContext)
        keys(kv.keys().filter { it.startsWith("when.") && !it.substringBefore('@').endsWith(".state") }.mapNotNull { kv.get(it) }) + routineFacts(context) + whileFacts(kv)
    }.getOrDefault(emptySet())

    /** The facts of the While routines' cases that are on, on any watch. */
    private fun whileFacts(kv: io.github.excusemi.pulsesquared.watch.KeyValueStore): Set<String> =
        whileConditions(kv).filterIsInstance<Condition.Fact>().map { it.key }.toSet()

    /** The conditions of the While routines' cases that are on, on any watch. */
    private fun whileConditions(kv: io.github.excusemi.pulsesquared.watch.KeyValueStore): List<Condition> = runCatching {
        kv.keys().filter { it.startsWith(io.github.excusemi.pulsesquared.routines.WhileStore.LIST + "@") }.flatMap { k ->
            val text = runCatching { JsonParser.parseString(kv.get(k)).asJsonObject.get("v").asString }.getOrNull()
            io.github.excusemi.pulsesquared.routines.WhileStore.decode(text).filter { it.on }.flatMap { r -> r.cases.rules.flatMap { it.rule.all } }
        }
    }.getOrDefault(emptyList())

    /**
     * The facts the routines that are on use: a "fact turned" trigger's facts and every condition's key (a provider's
     * fact is a condition under its own key; the calendars' "in an event" names the calendar provider).
     */
    private fun routineFacts(context: Context): Set<String> = runCatching {
        val B = io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
        io.github.excusemi.pulsesquared.routine.store.RoutineStore.of(context).all.value.filter { it.on }.flatMap { r ->
            val turned = if (r.trigger.key == B.FACT) r.trigger.arg(B.FACT_PARAM)?.texts.orEmpty() else emptyList()
            turned + r.conditions.map { it.call.key }
        }.toSet()
    }.getOrDefault(emptySet())

    /** Whether a rule uses a fact of [provider]. */
    fun usesProvider(context: Context, provider: ProviderId): Boolean = used(context).any { it.startsWith("$provider/") }

    /**
     * Whether fact [key] belongs to a built-in that is not in the app any more ("app:weather/rain_within_15"): a rule or
     * a trigger on it never holds or fires, and shows as needing a new condition. A plugin's fact is never gone here (the
     * plugin may be off, or not loaded yet).
     */
    fun gone(key: String, registry: ProviderRegistry = ProviderRegistry.app): Boolean =
        key.startsWith("app:") && key !in builtinConditions && registry.provider(SourceKeys.provider(key)) == null

    /** The routines' own conditions ("app:places/at", "app:sleep/asleep"): in the app, though no provider declares them. */
    private val builtinConditions: Set<String> by lazy {
        runCatching { io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines({ "" }).conditions().map { it.key }.toSet() }.getOrDefault(emptySet())
    }

    /** Fact [key]'s name, its plugin on or off ("Rain within 15 min"); null where the app knows no such condition. */
    fun label(key: String, registry: ProviderRegistry = ProviderRegistry.app): String? =
        runCatching { registry.declaredCondition(key)?.spec?.name }.getOrNull()

    /** The name of the plugin of fact [key] while that plugin is off or failed; null while it is on or unknown. */
    fun offPlugin(key: String, registry: ProviderRegistry = ProviderRegistry.app): String? =
        runCatching { registry.declaredCondition(key)?.provider?.takeIf { it.state != ProviderState.ON }?.name }.getOrNull()

    /**
     * Whether fact [key] can be named by nothing: a built-in that is [gone], or a plugin's condition that no installed
     * plugin declares. Shown as "Condition no longer available", never as its raw key.
     */
    fun missing(key: String, registry: ProviderRegistry = ProviderRegistry.app): Boolean =
        gone(key, registry) || (!key.startsWith("app:") && label(key, registry) == null)

    private val toldGone = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** One App log line per used fact that is [gone], once per key while the app runs. */
    fun logGone(context: Context, registry: ProviderRegistry = ProviderRegistry.app, log: (String) -> Unit = { AppLog.log(LogSource.App, it) }) {
        used(context).filter { gone(it, registry) && toldGone.add(it) }.sorted().forEach {
            log("Condition $it is not in the app any more: the routines and rules that use it treat it as unknown until it is replaced")
        }
    }
}
