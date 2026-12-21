package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.UserPlugin
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification

class MemStorage : PluginStorage {
    val map = LinkedHashMap<String, String>()
    override fun get(key: String) = map[key]
    /** Each write takes this long, not interruptible (a busy settings file). */
    @Volatile var putMillis = 0L
    override fun put(key: String, value: String) { if (putMillis > 0) Thread.sleep(putMillis); map[key] = value }
    override fun delete(key: String) { map.remove(key) }
    override fun keys(): Set<String> = map.keys.toSet()
    override fun putAll(values: Map<String, String?>) { values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v } }
}

/** One write a JS plugin asked for: as whom ([by], null = the runtime itself), what and why. */
data class Write(val by: UserPlugin?, val watch: WatchId, val what: Any, val context: RequestContext?)

/** What a test plugin said with `watch.setSetting('note', text)` (the observable effect tests use since watch.notify is gone). */
val Write.note: String get() = (what as WatchCommand.ChangeSettings).values["note"].toString()

/** A host that records writes (with the user plugin they were asked for) and subscriptions; no watch, no Android. */
class FakeHost(private val by: UserPlugin? = null, private val root: FakeHost? = null) : PluginHost {
    override val context: Context get() = error("no Android context in JVM tests")
    override val appVersion = "test"
    override val apiVersion = io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION

    val writes: MutableList<Write> get() = root?.writes ?: ownWrites
    private val ownWrites = mutableListOf<Write>()
    val subscriptions = mutableListOf<EventQuery?>()
    private val store = MemStorage()

    override fun userPlugin(plugin: UserPlugin): PluginHost = FakeHost(plugin, root ?: this)

    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> =
        notify(watch, notification, delivery, RequestContext())
    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> {
        writes += Write(by, watch, notification, context); return PluginResult.Ok(Delivered.NOW)
    }
    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> =
        command(watch, command, delivery, RequestContext())
    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery, context: RequestContext): PluginResult<Delivered> {
        writes += Write(by, watch, command, context); return PluginResult.Ok(Delivered.NOW)
    }
    /** `message` calls: the source and message (each also a write, as the default `message` gives it). */
    val messages: MutableList<Pair<String, io.github.excusemi.pulsesquared.plugin.api.SourceMessage>> get() = root?.messages ?: ownMessages
    private val ownMessages = mutableListOf<Pair<String, io.github.excusemi.pulsesquared.plugin.api.SourceMessage>>()
    /** `sourceSkipped` calls: source, watch, reason. */
    val skips: MutableList<Triple<String, WatchId?, String>> get() = root?.skips ?: ownSkips
    private val ownSkips = mutableListOf<Triple<String, WatchId?, String>>()
    /** What `sourceSettings` gives (one setup for every known source). */
    var settingsNow: io.github.excusemi.pulsesquared.plugin.api.SourceSettings? = null

    override suspend fun message(source: String, watch: WatchId, message: io.github.excusemi.pulsesquared.plugin.api.SourceMessage, context: RequestContext): PluginResult<Delivered> {
        messages += source to message
        return notify(watch, WatchNotification(message.kind, message.app.orEmpty(), message.title, message.text), Delivery.Now, RequestContext(message.reason ?: context.reason, context.causedBy))
    }
    override fun sourceSkipped(source: String, watch: WatchId?, reason: String) { skips += Triple(source, watch, reason) }
    override fun sourceSettings(source: String, watch: WatchId) = root?.settingsNow ?: settingsNow
    /** `setCondition` calls: id, value, valid for (ms). */
    val conditions: MutableList<Triple<String, Boolean?, Long?>> get() = root?.conditions ?: ownConditions
    private val ownConditions = mutableListOf<Triple<String, Boolean?, Long?>>()
    /** `publishCalendar` calls: id, name, events. */
    val calendarsPublished: MutableList<Triple<String, String, List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>>> get() = root?.calendarsPublished ?: ownCalendars
    private val ownCalendars = mutableListOf<Triple<String, String, List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>>>()
    /** `routineCall`s: the call's name and its checked arguments. */
    private val ownRoutineCalls = mutableListOf<Pair<String, String>>()
    val routineCalls: MutableList<Pair<String, String>> get() = root?.routineCalls ?: ownRoutineCalls
    /** What `routines.uses` gives. */
    var usesNow = "[{\"minutes\":\"10\"}]"
    /** Called on each `routineCall`, while the call is made. */
    var onRoutineCall: ((name: String) -> Unit)? = null
    override fun routineCall(name: String, json: String): PluginResult<String> {
        (root?.onRoutineCall ?: onRoutineCall)?.invoke(name)
        routineCalls += name to json
        return PluginResult.Ok(if (name == "routines.uses") root?.usesNow ?: usesNow else "{}")
    }
    override fun setCondition(id: String, value: Boolean?, validForMs: Long?): PluginResult<Unit> { conditions += Triple(id, value, validForMs); return PluginResult.Ok(Unit) }
    /** `setContent` calls: slot, watch key, value. */
    val contents: MutableList<Triple<String, String, String>> get() = root?.contents ?: ownContents
    private val ownContents = java.util.Collections.synchronizedList(mutableListOf<Triple<String, String, String>>())
    override suspend fun setContent(slot: String, watch: WatchId, value: String): PluginResult<io.github.excusemi.pulsesquared.plugin.api.Delivered> {
        contents += Triple(slot, watch.key, value); return PluginResult.Ok(io.github.excusemi.pulsesquared.plugin.api.Delivered.NOW)
    }
    override fun publishCalendar(id: String, name: String, events: List<io.github.excusemi.pulsesquared.plugin.api.CalendarEvent>): PluginResult<Unit> {
        calendarsPublished += Triple(id, name, events); return PluginResult.Ok(Unit)
    }
    /** `fireTrigger` calls: id, watch, fields. */
    val triggersFired: MutableList<Triple<String, WatchId?, Map<String, String>>> get() = root?.triggersFired ?: ownTriggers
    private val ownTriggers = mutableListOf<Triple<String, WatchId?, Map<String, String>>>()
    override fun fireTrigger(id: String, watch: WatchId?, fields: Map<String, String>): PluginResult<Unit> { triggersFired += Triple(id, watch, fields); return PluginResult.Ok(Unit) }
    override fun subscribe(query: EventQuery?) { subscriptions += query }
    var localeNow = io.github.excusemi.pulsesquared.plugin.api.PluginLocale(listOf("nl-BE"), region = "BE", timeZone = "Europe/Brussels")
    override fun locale(): io.github.excusemi.pulsesquared.plugin.api.PluginLocale = root?.locale() ?: localeNow
    var catalogNow = emptyList<ValueInfo>()
    override fun valueCatalog() = catalogNow
    override fun settingCatalog(watch: WatchId): List<SettingInfo> = emptyList()
    /** What [history] answers; each query is kept in [historyAsked]. */
    var historyAnswer: (WatchId, DataKind<*>, HistoryRange) -> PluginResult<List<HistoryRecord>> = { _, _, _ -> PluginResult.Failed(FailReason.NOT_SUPPORTED, "test") }
    val historyAsked = java.util.concurrent.CopyOnWriteArrayList<Triple<WatchId, DataKind<*>, HistoryRange>>()
    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> {
        historyAsked += Triple(watch, kind, range)
        return historyAnswer(watch, kind, range) as PluginResult<List<T>>
    }
    /** The food entries written (as the app keeps them: `js:<id>` owns each); [history] of food answers from here when [historyAnswer] fails. */
    val food: MutableMap<String, io.github.excusemi.pulsesquared.plugin.api.FoodRecord> get() = root?.food ?: ownFood
    private val ownFood = java.util.concurrent.ConcurrentHashMap<String, io.github.excusemi.pulsesquared.plugin.api.FoodRecord>()
    private val owner: String get() = by?.let { "js:${it.id}" } ?: "plugin:test"
    override suspend fun addFood(entry: io.github.excusemi.pulsesquared.plugin.api.FoodEntry, watch: WatchId?): PluginResult<String> {
        val id = "f${food.size + 1}"
        food[id] = io.github.excusemi.pulsesquared.plugin.api.FoodRecord(id, entry.time, entry.kcal, entry.name, entry.amount, entry.unit, entry.protein, entry.carbs, entry.fat, owner, watch)
        return PluginResult.Ok(id)
    }
    override suspend fun updateFood(id: String, entry: io.github.excusemi.pulsesquared.plugin.api.FoodEntry): PluginResult<Unit> {
        val old = food[id]?.takeIf { it.plugin == owner } ?: return PluginResult.Failed(FailReason.INVALID, "no food entry $id of this plugin")
        food[id] = old.copy(time = entry.time, kcal = entry.kcal, name = entry.name, amount = entry.amount, unit = entry.unit)
        return PluginResult.Ok(Unit)
    }
    override suspend fun removeFood(id: String): PluginResult<Unit> {
        food[id]?.takeIf { it.plugin == owner } ?: return PluginResult.Failed(FailReason.INVALID, "no food entry $id of this plugin")
        food.remove(id)
        return PluginResult.Ok(Unit)
    }
    override fun storage(): PluginStorage = root?.storage() ?: store
    override fun storage(watch: WatchId): PluginStorage = storage()
    override fun missingPermissions(): Set<String> = emptySet()
    override fun requestPermissions() {}
    val needs = mutableListOf<PluginNeeds>()
    override fun declareNeeds(needs: PluginNeeds) { this.needs += needs }
    var contextNow = io.github.excusemi.pulsesquared.plugin.api.EventContext.EMPTY
    override suspend fun context(): io.github.excusemi.pulsesquared.plugin.api.EventContext = root?.context() ?: contextNow
    val statuses = java.util.concurrent.CopyOnWriteArrayList<PluginStatus>()
    override fun status(status: PluginStatus) { statuses += status }
}
