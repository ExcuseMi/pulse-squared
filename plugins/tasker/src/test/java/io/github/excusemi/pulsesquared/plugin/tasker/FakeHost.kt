package io.github.excusemi.pulsesquared.plugin.tasker

import android.content.Context
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.Delivered
import io.github.excusemi.pulsesquared.plugin.api.Delivery
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HistoryRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginNeeds
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.PluginStorage
import io.github.excusemi.pulsesquared.plugin.api.SettingInfo
import io.github.excusemi.pulsesquared.plugin.api.ValueInfo
import io.github.excusemi.pulsesquared.plugin.api.WatchCommand
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import io.github.excusemi.pulsesquared.plugin.api.WatchNotification

class MemStorage : PluginStorage {
    val map = LinkedHashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String) { map[key] = value }
    override fun delete(key: String) { map.remove(key) }
    override fun keys(): Set<String> = map.keys.toSet()
    override fun putAll(values: Map<String, String?>) { values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v } }
}

/** A host that records the plugin's writes and answers with [answer]; no watch, no Android. */
class FakeHost : PluginHost {
    override val context: Context get() = error("no Android context in JVM tests")
    override val appVersion = "test"
    override val apiVersion = "0.1.0"

    val paired = mutableListOf<PairedWatch>()
    val values = HashMap<WatchId, Map<String, Any?>>()
    val catalogs = HashMap<WatchId, List<SettingInfo>>()
    val notified = mutableListOf<Triple<WatchId, WatchNotification, Delivery>>()
    val commands = mutableListOf<Triple<WatchId, WatchCommand, Delivery>>()
    var answer: PluginResult<Delivered> = PluginResult.Ok(Delivered.NOW)
    var needs: PluginNeeds? = null
    val statuses = mutableListOf<PluginStatus>()
    private val store = MemStorage()

    fun addWatch(key: String, name: String, connected: Boolean = true): WatchId {
        val id = WatchId(key)
        paired += PairedWatch(id, name, setOf(Capability.NOTIFICATIONS, Capability.STEPS, Capability.HEART_RATE), connected)
        return id
    }


    /** The context the app would build from the state events of [paired] and [values]. */
    fun state(): EventContext = EventContext.of(paired, values)

    override suspend fun context(): EventContext = state()
    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> {
        notified += Triple(watch, notification, delivery); return answer
    }
    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> {
        commands += Triple(watch, command, delivery); return answer
    }
    override fun valueCatalog() = emptyList<ValueInfo>()
    override fun settingCatalog(watch: WatchId): List<SettingInfo> = catalogs[watch].orEmpty()
    override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "test")
    override fun storage(): PluginStorage = store
    override fun storage(watch: WatchId): PluginStorage = store
    override fun missingPermissions(): Set<String> = emptySet()
    override fun requestPermissions() {}
    override fun declareNeeds(needs: PluginNeeds) { this.needs = needs }
    override fun status(status: PluginStatus) { statuses += status }
    var declaredTriggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec> = emptyList()
    val fired = mutableListOf<Triple<String, WatchId?, Map<String, String>>>()
    override fun declareTriggers(triggers: List<io.github.excusemi.pulsesquared.plugin.api.TriggerSpec>) { declaredTriggers = triggers }
    override fun fireTrigger(id: String, watch: WatchId?, fields: Map<String, String>): PluginResult<Unit> {
        if (declaredTriggers.none { it.id == id }) return PluginResult.Failed(FailReason.NOT_DECLARED, "trigger $id is not declared")
        fired += Triple(id, watch, fields); return PluginResult.Ok(Unit)
    }
}
