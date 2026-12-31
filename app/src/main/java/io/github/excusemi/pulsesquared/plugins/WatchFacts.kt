package io.github.excusemi.pulsesquared.plugins

import java.util.concurrent.ConcurrentHashMap
import io.github.excusemi.pulsesquared.catalog.Measurements
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.ContextState
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.events.StateNames
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.log.RecentWords
import io.github.excusemi.pulsesquared.plugin.api.ContextNames
import io.github.excusemi.pulsesquared.plugin.api.ContextScope
import io.github.excusemi.pulsesquared.watchreset.WatchResets
import io.github.excusemi.pulsesquared.watchvalues.WatchSettingVariables

/**
 * The settings the app or a plugin wrote lately, by setting key, with the value: a read that then shows that value is
 * the app's write coming back, not a change made on the watch; another value is the watch's own. A mark lasts until that
 * read, [KEEP_MS] at most.
 */
object AppSettingWrites {
    const val KEEP_MS = 10 * 60_000L

    @Volatile var clock: () -> Long = System::currentTimeMillis
    private val marks = ConcurrentHashMap<String, Pair<Long, Any?>>()

    /** [key] was written by the app (a screen or a plugin), with [value] (null: any). */
    fun mark(key: String, value: Any? = null) { marks[key] = clock() to value }

    /** Was [key] written by the app lately, as [value] (null: any)? Takes the mark. */
    fun take(key: String, value: Any? = null): Boolean {
        val (at, wrote) = marks[key] ?: return false
        if (value != null && wrote != null && clock() - at <= KEEP_MS && !WatchFacts.same(wrote, value)) return false
        marks.remove(key)
        return clock() - at <= KEEP_MS
    }

    fun clear() = marks.clear()
}

/** What the watch itself did and how it is now, as events with the watch as actor and no reason. Android-free. */
object WatchFacts {
    /** The watch's button was pressed (the press that asks the app to run its actions). */
    fun buttonPressed(watch: String): Event? = Events.emit(EventKind.WATCH_BUTTON_PRESSED, Actor.watch(watch), watch = watch)

    /** The last write of each setting that reached the watch ("watch/key"): when it was known to, and its value. Memory only. */
    private class Written(val at: Long, val value: Any)
    private val written = ConcurrentHashMap<String, Written>()

    /**
     * The value the app or a plugin wrote to [key] of [watch] after [since] ([io.github.excusemi.pulsesquared.catalog.SettingWrites.clock]);
     * null: none. A read that started at [since] may hold the value of before that write, which is no change on the watch.
     */
    fun writtenSince(watch: String, key: String, since: Long): Any? = written["$watch/$key"]?.takeIf { it.at > since }?.value

    /** For tests. */
    fun clearWritten() = written.clear()

    /**
     * The settings a read found changed on the watch itself: a setting value ([WatchSettingVariables]) known before and
     * different now, that the app did not just write ([AppSettingWrites]). By setting key, with the new value.
     */
    fun settingChanges(before: Map<String, Any?>, fresh: Map<String, Any?>, appWrote: (String, Any) -> Boolean = AppSettingWrites::take): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for ((valueKey, now) in fresh) {
            val key = WatchSettingVariables.settingKeyOf(valueKey) ?: continue
            val was = before[valueKey] ?: continue
            if (now == null || same(was, now)) continue
            if (appWrote(key, now)) continue
            out[key] = now
        }
        return out
    }

    /**
     * A values read's settings: one WATCH_SETTING_CHANGED per setting the watch changed itself ([settingChanges], a
     * Recent row), and for every other setting value the context does not hold yet (seen first, or the app's write).
     * [since]: when the read started; a setting written after that is left out ([writtenSince]).
     */
    fun settingsRead(watch: String, before: Map<String, Any?>, read: Map<String, Any?>, since: Long = io.github.excusemi.pulsesquared.catalog.SettingWrites.clock()): List<Event> {
        val fresh = read.filterKeys { k -> WatchSettingVariables.settingKeyOf(k)?.let { writtenSince(watch, it, since) } == null }
        val byWatch = settingChanges(before, fresh)
        val values = fresh.mapNotNull { (k, v) -> WatchSettingVariables.settingKeyOf(k)?.let { key -> v?.let { key to it } } }.toMap()
        return settings(watch, values, from = WatchResets.From.KEPT) { key, known -> if (key in byWatch) EventText.Change.WATCH else if (!known) EventText.Change.FIRST else EventText.Change.WRITE }
    }

    /**
     * One WATCH_SETTING_CHANGED for each of [values] (setting key to value) that the context does not already say for
     * [watch]; [change] tells how each came about (given whether the context knew a value), [causedBy] the write's
     * request. Every catalogue setting goes here: a read of the screens ([io.github.excusemi.pulsesquared.catalog.CatalogStore]),
     * a values read, a write's result.
     */
    fun settings(watch: String, values: Map<String, Any>, causedBy: String? = null, reason: String? = null, from: WatchResets.From = WatchResets.From.READ, change: (String, Boolean) -> EventText.Change): List<Event> {
        if (watch.isBlank()) return emptyList()
        val ctx = Events.context.value
        val (same, other) = values.entries.partition { (k, v) ->
            StateNames.says(ctx, EventKind.WATCH_SETTING_CHANGED, Actor.watch(watch), RecentWords.settingFields(mapOf(k to v)), watch)
        }
        val changed = other.map { (k, v) ->
            val old = ctx.entries[StateNames.key(ContextScope.WATCH, watch, ContextNames.setting(k))]?.field?.value
            WatchResets.Change(k, old, v, change(k, known(ctx, watch, k)))
        }
        // The whole read at once: a watch that came back with factory settings is no change of the person's.
        val verdict = runCatching { WatchResets.seen(watch, changed, same.associate { it.key to it.value }, from) }
            .onFailure { timber.log.Timber.w(it, "Watch reset: a read was not judged") }.getOrDefault(WatchResets.Verdict())
        // There was no reset after all: what counted as one is told as changed on the watch.
        if (verdict.told.isNotEmpty()) runCatching { WatchResets.tell(watch, verdict.told) }
        val events = try { changed.filter { it.key !in verdict.skip }.mapNotNull { c ->
            Events.emit(
                EventKind.WATCH_SETTING_CHANGED, Actor.watch(watch),
                RecentWords.settingFields(mapOf(c.key to c.now)) + (EventText.CHANGE to EventField((if (c.key in verdict.reset) EventText.Change.RESET else c.how).name)),
                watch = watch, causedBy = causedBy, reason = reason,
            )
        } } finally { WatchResets.told(watch, changed) }
        runCatching { WatchResets.settle(watch) }
        return events
    }

    /**
     * Whether a settings write's result [r] put the values on the watch now: not one kept for the next connection, held
     * by a busy watch or the quiet night (those are no new value on the watch yet; its next read says what it has).
     */
    fun writtenNow(r: io.github.excusemi.pulsesquared.plugin.api.PluginResult<io.github.excusemi.pulsesquared.plugin.api.Delivered>): Boolean =
        r is io.github.excusemi.pulsesquared.plugin.api.PluginResult.Ok && r.value == io.github.excusemi.pulsesquared.plugin.api.Delivered.NOW

    /**
     * The settings the app or a plugin wrote: the watch's state now, after the write [causedBy] (where known). A number
     * for a value the watch can measure ([io.github.excusemi.pulsesquared.catalog.SettingsCatalog.MEASURED_BY_WATCH]) turns "set by hand" on in the same write:
     * known at once, as a reset may come before the next read ([WatchResets] puts back only a number set by hand).
     */
    fun settingsWritten(watch: String, values: Map<String, Any>, causedBy: String? = null, reason: String? = null): List<Event> {
        val all = byHand(values) + values
        // Before the events: a read that ends right after them finds it.
        val at = io.github.excusemi.pulsesquared.catalog.SettingWrites.clock()
        all.forEach { (k, v) -> written["$watch/$k"] = Written(at, v) }
        return settings(watch, all, causedBy, reason, if (reason in FOR_A_WHILE) WatchResets.From.TEMPORARY else WatchResets.From.WRITTEN) { _, _ -> EventText.Change.WRITE }
    }

    private fun byHand(values: Map<String, Any>): Map<String, Any> =
        io.github.excusemi.pulsesquared.catalog.SettingsCatalog.MEASURED_BY_WATCH.filterKeys { it in values }.values.associateWith { true }

    /** The reasons of writes that hold a setting for a while and are taken back by whoever wrote them. */
    private val FOR_A_WHILE = setOf(io.github.excusemi.pulsesquared.notifications.DndVibrate.REASON, io.github.excusemi.pulsesquared.nightwindow.EarlyNightRunner.REASON)

    /**
     * A read of the app's screens ([io.github.excusemi.pulsesquared.catalog.CatalogStore]): seen first, or changed on the
     * watch. [appKept]: the settings the app keeps itself (Heart rate sensor); the watch does not have them, so another
     * value is always the app's. A change on the watch is told by the watch setting behind it.
     */
    fun settingsSeen(watch: String, values: Map<String, Any?>, appKept: Set<String> = emptySet()): List<Event> =
        settings(watch, values.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()) { k, known ->
            if (!known) EventText.Change.FIRST else if (k in appKept || AppSettingWrites.take(k, values[k])) EventText.Change.WRITE else EventText.Change.WATCH
        }

    private fun known(ctx: ContextState, watch: String, key: String): Boolean =
        ctx.entries.containsKey(StateNames.key(ContextScope.WATCH, watch, ContextNames.setting(key)))

    /**
     * Value keys that are state: every value but a setting's (those are [EventKind.WATCH_SETTING_CHANGED]): every
     * measurement's ([Measurements]), what the watch is (`watch.*`) and the rest a plugin was served by the getters
     * (`app.last_sync`, `phone.battery`, `health.step_goal`, ...).
     */
    fun isStateValue(key: String): Boolean = WatchSettingVariables.settingKeyOf(key) == null

    /**
     * A values read's fields: what Recent names ([RecentWords.readFields]) and every other state value ([isStateValue])
     * that the context does not hold yet for [watch]; those others that a row could name are listed as
     * [EventText.NOT_SHOWN], so the row's words stay the read's. Empty when nothing changed.
     */
    fun valueFields(watch: String, before: Map<String, Any?>, fresh: Map<String, Any?>, skip: Set<String> = emptySet(), ctx: ContextState = Events.context.value): Map<String, EventField> {
        val named = RecentWords.readFields(before, fresh, skip)
        val extra = LinkedHashMap<String, EventField>()
        for ((k, v) in fresh) {
            if (k in named || !isStateValue(k)) continue
            val f = EventField.of(v) ?: continue
            if (ctx.entries[StateNames.key(ContextScope.WATCH, watch, k)]?.field?.value == f.value) continue
            extra[k] = f
        }
        if (named.isEmpty() && extra.isEmpty()) return emptyMap()
        val quiet = extra.keys.filter { it in RecentWords.NAMED_KEYS }
        return named + extra + if (quiet.isEmpty()) emptyMap() else mapOf(EventText.NOT_SHOWN to EventField(quiet.joinToString(",")))
    }

    /**
     * What [watch] is, when the context does not say it yet: paired, its name, capabilities and model (the picked one,
     * else the family's, as [io.github.excusemi.pulsesquared.plugin.api.PairedWatch.model]).
     */
    fun info(watch: String, paired: Boolean, name: String? = null, capabilities: Collection<String>? = null, model: String? = null): Event? {
        if (watch.isBlank()) return null
        val fields = buildMap {
            put(PAIRED, EventField(paired))
            name?.takeIf { it.isNotBlank() }?.let { put(NAME, EventField(it)) }
            capabilities?.let { put(CAPABILITIES, EventField(it.sorted().joinToString(","))) }
            model?.takeIf { it.isNotBlank() }?.let { put(MODEL, EventField(it)) }
        }
        if (StateNames.says(Events.context.value, EventKind.WATCH_INFO_CHANGED, Actor.watch(watch), fields, watch)) return null
        return Events.emit(EventKind.WATCH_INFO_CHANGED, Actor.watch(watch), fields, watch = watch)
    }

    const val PAIRED = "paired"
    const val NAME = "name"
    const val CAPABILITIES = "capabilities"
    const val MODEL = "model"

    /**
     * What the context must say of the watches after a restart: each of [paired] as it is, every other watch it calls
     * paired not paired, and only [connected] connected (a process that ended with a watch connected never said it
     * went). One event per state the context does not say yet.
     */
    fun reconcile(paired: List<io.github.excusemi.pulsesquared.plugin.api.PairedWatch>, connected: String?): List<Event> {
        val out = ArrayList<Event>()
        val keys = paired.map { it.id.key }.toSet()
        for (pw in paired) info(pw.id.key, true, pw.name, pw.capabilities.takeIf { it.isNotEmpty() }?.map { it.name }, pw.model)?.let(out::add)
        val ctx = Events.context.value
        val watches = ctx.entries.values.filter { it.scope == ContextScope.WATCH }.mapNotNullTo(LinkedHashSet()) { it.watch }
        for (w in watches) {
            fun has(name: String) = ctx.entries[StateNames.key(ContextScope.WATCH, w, name)]?.field?.value == true
            if (w !in keys && has(ContextNames.PAIRED)) info(w, paired = false)?.let(out::add)
            if (w != connected && has(ContextNames.CONNECTED)) {
                StateFacts.post(EventKind.WATCH_CONNECTION_CHANGED, Actor.watch(w), mapOf(EventText.CONNECTED to EventField(false)), w)?.let(out::add)
            }
        }
        return out
    }

    /** Kept values come back from JSON as doubles: 6420.0 is the 6420 just read. */
    internal fun same(a: Any, b: Any): Boolean = if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b
}
