package io.github.excusemi.pulsesquared.plugin.homeassistant

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DataUse
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.MeasurementInfo
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.RequestContext
import io.github.excusemi.pulsesquared.plugin.api.EventQuery
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.SettingType
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueType
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import java.time.Instant
import java.time.OffsetDateTime

/** Thread safe like the app's storage: the plugin writes from its own scope while a test reads. */
class MemStorage : PluginStorage {
    val map = LinkedHashMap<String, String>()
    override fun get(key: String) = synchronized(map) { map[key] }
    override fun put(key: String, value: String) { synchronized(map) { map[key] = value } }
    override fun delete(key: String) { synchronized(map) { map.remove(key) } }
    override fun keys(): Set<String> = synchronized(map) { map.keys.toSet() }
    override fun putAll(values: Map<String, String?>) { synchronized(map) { values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v } } }
}

/** A host as the app gives it, without a watch or Android: capabilities, catalogue and values are set by the test. */
class FakeHost : PluginHost {
    override val context: Context get() = error("no Android context in JVM tests")
    override val appVersion = "test"
    override val apiVersion = "0.1.0"

    val paired = mutableListOf<PairedWatch>()
    val values = HashMap<WatchId, MutableMap<String, Any?>>()
    val settingValues = HashMap<WatchId, MutableMap<String, Any?>>()
    val catalogs = HashMap<WatchId, List<SettingInfo>>()
    val commands = mutableListOf<Triple<WatchId, WatchCommand, Delivery>>()
    val notifications = mutableListOf<Pair<WatchId, WatchNotification>>()
    val statuses = mutableListOf<PluginStatus>()
    var answer: PluginResult<Delivered> = PluginResult.Ok(Delivered.NOW)
    val plugin = MemStorage()
    private val perWatch = HashMap<WatchId, MemStorage>()
    var needs: PluginNeeds? = null
    /** What declareConditions was last given, and each setCondition (id, value). */
    var declaredConditions: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec> = emptyList()
    val conditionsSet = mutableListOf<Pair<String, Boolean?>>()
    override fun declareConditions(conditions: List<io.github.excusemi.pulsesquared.plugin.api.ConditionSpec>) { declaredConditions = conditions }
    override fun setCondition(id: String, value: Boolean?, validForMs: Long?): PluginResult<Unit> {
        if (declaredConditions.none { it.id == id }) return PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.NOT_DECLARED, "not declared: $id")
        conditionsSet += id to value; return PluginResult.Ok(Unit)
    }

    /** What declareTriggers was last given, and each fireTrigger (id, watch, fields). */
    var declaredTriggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec> = emptyList()
    val triggersFired = mutableListOf<Triple<String, WatchId?, Map<String, String>>>()
    override fun declareTriggers(triggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec>) { declaredTriggers = triggers }
    override fun fireTrigger(id: String, watch: WatchId?, fields: Map<String, String>): PluginResult<Unit> {
        if (declaredTriggers.none { it.id == id }) return PluginResult.Failed(io.github.excusemi.pulsesquared.plugin.api.FailReason.NOT_DECLARED, "trigger $id is not declared")
        triggersFired += Triple(id, watch, fields); return PluginResult.Ok(Unit)
    }

    fun add(key: String, name: String, caps: Set<Capability>, catalog: List<SettingInfo>, connected: Boolean = true): WatchId {
        val id = WatchId(key)
        paired += PairedWatch(id, name, caps, connected)
        values[id] = LinkedHashMap()
        settingValues[id] = LinkedHashMap()
        catalogs[id] = catalog
        return id
    }

    fun setCaps(id: WatchId, caps: Set<Capability>) {
        val i = paired.indexOfFirst { it.id == id }
        paired[i] = paired[i].copy(capabilities = caps)
    }

    fun setModel(id: WatchId, model: String) {
        val i = paired.indexOfFirst { it.id == id }
        paired[i] = paired[i].copy(model = model)
    }


    /** The context the app would build from the state events of [paired], [values] and [settingValues]. */
    fun state(): EventContext = EventContext.of(paired, values, settingValues)

    override suspend fun context(): EventContext = state()

    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> {
        notifications += watch to notification
        return answer
    }

    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> {
        commands += Triple(watch, command, delivery)
        return answer
    }

    /** The why of each write, in order ([RequestContext]); a write without one has the empty context. */
    val contexts = mutableListOf<RequestContext>()

    /** Notifications given as received ([PluginHost.notificationReceived]), a subset of [notifications]. */
    val received = mutableListOf<Pair<WatchId, WatchNotification>>()

    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> {
        contexts += context
        return notify(watch, notification, delivery)
    }

    override suspend fun notificationReceived(watch: WatchId, notification: WatchNotification, delivery: Delivery, context: RequestContext): PluginResult<Delivered> {
        received += watch to notification
        return notify(watch, notification, delivery, context)
    }

    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery, context: RequestContext): PluginResult<Delivered> {
        contexts += context
        return command(watch, command, delivery)
    }

    /** Each [subscribe], in order (null: stopped). */
    val subscriptions = mutableListOf<EventQuery?>()
    var logAllowed = false
    override fun subscribe(query: EventQuery?) { subscriptions += query }
    override fun activityLogAllowed(): Boolean = logAllowed

    override fun valueCatalog(): List<ValueInfo> = (Entities.VALUE_KEYS.toList() + "watch.setting.watch_face").map { ValueInfo(it, it, DataUse.WATCH_INFO, ValueType.TEXT) }
    override fun settingCatalog(watch: WatchId): List<SettingInfo> = catalogs[watch].orEmpty()
    val measurements = HashMap<WatchId, List<MeasurementInfo>>()
    override fun measurementCatalog(watch: WatchId): List<MeasurementInfo> = measurements[watch].orEmpty()

    val hours = HashMap<WatchId, List<HourRecord>>()
    val heartRate = HashMap<WatchId, List<HeartRateSample>>()
    val workouts = HashMap<WatchId, List<WorkoutRecord>>()

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> {
        val all: List<HistoryRecord> = when (kind) {
            DataKind.Hours -> hours[watch].orEmpty().filter { range.contains(it.start) }
            DataKind.HeartRate -> heartRate[watch].orEmpty().filter { range.contains(it.time) }
            DataKind.Workouts -> workouts[watch].orEmpty().filter { range.contains(java.time.LocalDateTime.ofInstant(it.start, java.time.ZoneId.of("Europe/Brussels"))) }
            else -> emptyList()
        }
        return PluginResult.Ok(all as List<T>)
    }

    override fun storage(): PluginStorage = plugin
    override fun storage(watch: WatchId): PluginStorage = perWatch.getOrPut(watch) { MemStorage() }
    override fun missingPermissions(): Set<String> = emptySet()
    override fun requestPermissions() {}
    override fun declareNeeds(needs: PluginNeeds) { this.needs = needs }
    override fun status(status: PluginStatus) { statuses += status }

    fun remove(id: WatchId) {
        paired.removeAll { it.id == id }
        perWatch.remove(id)
    }
}

/** A broker connection that records what is published. */
class FakeLink(override var connected: Boolean = true, override val hasWill: Boolean = true) : MqttLink {
    data class Msg(val topic: String, val payload: String, val retain: Boolean)

    // Copy-on-write: the plugin publishes from its own scope while the test thread reads these.
    val published: MutableList<Msg> = java.util.concurrent.CopyOnWriteArrayList()
    val subscriptions: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()
    var listener: MqttLink.Listener? = null
    var config: BrokerConfig? = null
    var will: Will? = null
    var goodbye: Will? = null

    override fun connect(config: BrokerConfig, will: Will, listener: MqttLink.Listener) {
        this.config = config
        this.will = will
        this.listener = listener
    }

    override fun publish(topic: String, payload: String, retain: Boolean): Boolean {
        if (!connected) return false
        published += Msg(topic, payload, retain)
        if (retain) { if (payload.isEmpty()) retained.remove(topic) else retained[topic] = payload }
        return true
    }

    /** What a broker keeps: the last retained payload per topic (an empty one removes it). */
    val retained = LinkedHashMap<String, String>()

    /** Delivers the retained messages a new subscription matches at once, as a broker does. */
    var deliverRetained: ((String, String) -> Unit)? = null
    val unsubscriptions: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()

    override fun subscribe(filter: String): Boolean {
        subscriptions += filter
        if (!connected) return false
        deliverRetained?.let { d -> retained.filter { matches(filter, it.key) }.forEach { (t, p) -> d(t, p) } }
        return true
    }

    override fun unsubscribe(filter: String): Boolean { unsubscriptions += filter; return connected }

    override fun disconnect(goodbye: Will?) { this.goodbye = goodbye; connected = false }

    fun last(topic: String): Msg? = published.lastOrNull { it.topic == topic }

    companion object {
        /** MQTT topic filter matching: `+` one level, `#` the rest. */
        fun matches(filter: String, topic: String): Boolean {
            val f = filter.split('/')
            val t = topic.split('/')
            for (i in f.indices) {
                if (f[i] == "#") return true
                if (i >= t.size || (f[i] != "+" && f[i] != t[i])) return false
            }
            return f.size == t.size
        }
    }
    fun configs(): Map<String, String> = published.filter { it.topic.endsWith("/config") }.associate { it.topic to it.payload }
}

object Watches {
    val GBX_CAPS = setOf(
        Capability.ALWAYS_CONNECTED, Capability.NOTIFICATIONS, Capability.BATTERY, Capability.TEMPERATURE, Capability.STEPS,
        Capability.HEALTH_LOG, Capability.HEART_RATE, Capability.SLEEP, Capability.BLOOD_OXYGEN, Capability.WORKOUTS,
        Capability.HEALTH_SETTINGS, Capability.FIRMWARE_INFO, Capability.HOME_TIME, Capability.TIMER, Capability.ALARMS,
        Capability.WATCH_SETTINGS,
    )

    /** An ocean watch without health: battery, temperature, home time and its settings. */
    val OCW_CAPS = setOf(Capability.BATTERY, Capability.TEMPERATURE, Capability.HOME_TIME, Capability.WORLD_CITIES)

    val GBX_CATALOG = listOf(
        SettingInfo("watch_face", SettingType.CHOICE, choices = listOf("Activity", "Heart rate", "Tide")),
        SettingInfo("auto_light", SettingType.BOOL),
        SettingInfo("light_duration", SettingType.WHOLE, range = 1..5, only = setOf(1, 3)),
        SettingInfo("step_goal", SettingType.WHOLE, range = 1000..50000),
        SettingInfo("bedtime", SettingType.TIME),
    )

    val OCW_CATALOG = listOf(SettingInfo("button_tone", SettingType.BOOL))

    const val CONFIG_PASSWORD = "s3cr3t-Pa55word"

    fun config() = BrokerConfig(mode = ConnectMode.DIRECT, host = "broker.lan", port = 1883, username = "pulsesquared", password = CONFIG_PASSWORD, clientId = "pulsesquared-test")
}

/** Home Assistant's websocket API: records what is sent, keeps statistics rows by hour, knows the plugin's entities. */
class FakeChannel(var isReady: Boolean = true) : HaChannel {
    override val ready: Boolean get() = isReady
    val calls = mutableListOf<Map<String, Any?>>()
    val sent = mutableListOf<Map<String, Any?>>()
    val subs = mutableListOf<Pair<Map<String, Any?>, (Map<String, Any?>) -> Unit>>()

    /** Statistic id to hour start to its row (sum or mean). */
    val stats = HashMap<String, MutableMap<Instant, Map<String, Any?>>>()

    /** The entity registry: unique id to entity id, all from the mqtt platform. */
    val entities = LinkedHashMap<String, String>()

    fun imports() = calls.filter { it["type"] == "recorder/import_statistics" }

    /** Lovelace dashboards: url path to its id and config (null: never saved). */
    val dashboards = LinkedHashMap<String, Pair<String, Any?>>()

    /** Entity ids get_states answers. */
    val states = mutableListOf<String>()

    /** A Home Assistant error code every lovelace and registry call answers (an unauthorized token); null: none. */
    var refuse: String? = null

    fun calls(type: String) = calls.filter { it["type"] == type }

    @Suppress("UNCHECKED_CAST")
    override suspend fun call(message: Map<String, Any?>): HaReply {
        calls += message
        val type = message["type"] as String
        refuse?.let { if (type.startsWith("lovelace/") || type.startsWith("config/")) return HaReply.failed(it, "refused") }
        return when (type) {
            "get_states" -> HaReply(true, states.map { mapOf("entity_id" to it, "state" to "1") })
            "lovelace/dashboards/list" -> HaReply(true, dashboards.map { (path, d) -> mapOf("id" to d.first, "url_path" to path, "mode" to "storage") })
            "lovelace/dashboards/create" -> {
                val path = message["url_path"] as String
                dashboards[path] = "id_$path" to null
                HaReply(true, mapOf("id" to "id_$path", "url_path" to path))
            }
            "lovelace/dashboards/delete" -> {
                val path = dashboards.entries.firstOrNull { it.value.first == message["dashboard_id"] }?.key
                if (path == null) HaReply.failed("not_found", "test") else { dashboards.remove(path); HaReply(true) }
            }
            "lovelace/config" -> dashboards[message["url_path"]]?.second?.let { HaReply(true, it) } ?: HaReply.failed("config_not_found", "test")
            "lovelace/config/save" -> {
                val path = message["url_path"] as String
                val d = dashboards[path] ?: return HaReply.failed("not_found", "test")
                // As Home Assistant answers it later: through JSON.
                dashboards[path] = d.first to JsonReader.read(Json.write(message["config"]))
                HaReply(true)
            }
            "config/entity_registry/list" ->
                HaReply(true, entities.map { (u, e) -> mapOf("entity_id" to e, "unique_id" to u, "platform" to "mqtt") } + mapOf("entity_id" to "light.x", "unique_id" to "x", "platform" to "hue"))
            "recorder/statistics_during_period" -> {
                val ids = message["statistic_ids"] as List<String>
                HaReply(true, ids.filter { it in stats }.associateWith { id ->
                    stats.getValue(id).toSortedMap().map { (t, r) -> mapOf("start" to t.toEpochMilli().toDouble()) + r }
                })
            }
            "recorder/import_statistics" -> {
                val id = (message["metadata"] as Map<String, Any?>)["statistic_id"] as String
                (message["stats"] as List<Map<String, Any?>>).forEach {
                    stats.getOrPut(id) { mutableMapOf() }[OffsetDateTime.parse(it["start"] as String).toInstant()] = it - "start"
                }
                HaReply(true)
            }
            // A scene or script that is not there is refused as Home Assistant does.
            "call_service" -> if ((message["target"] as? Map<String, Any?>)?.get("entity_id") in missing) HaReply.failed("not_found", "Entity not found") else HaReply(true)
            else -> HaReply.failed("unknown_command", "test")
        }
    }

    /** Entity ids call_service does not find. */
    val missing = mutableSetOf<String>()

    override fun send(message: Map<String, Any?>): Boolean { sent += message; return isReady }

    val unsubscribed = mutableListOf<Int>()

    override fun subscribe(message: Map<String, Any?>, onEvent: (Map<String, Any?>) -> Unit): Int? {
        subs += message to onEvent
        return if (isReady) subs.size else null
    }

    override fun unsubscribe(id: Int): Boolean { unsubscribed += id; return isReady }
}
