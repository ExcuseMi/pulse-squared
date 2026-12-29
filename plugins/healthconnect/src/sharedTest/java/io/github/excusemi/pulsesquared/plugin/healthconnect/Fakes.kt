package io.github.excusemi.pulsesquared.plugin.healthconnect

import android.content.Context
import androidx.health.connect.client.records.HeartRateRecord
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
import java.time.Instant
import java.time.ZoneOffset

val H5600 = WatchId("gshock-aabbccddeeff")
val HEALTH_CAPS = setOf(Capability.HEALTH_LOG, Capability.STEPS, Capability.HEART_RATE, Capability.SLEEP, Capability.WORKOUTS, Capability.BLOOD_OXYGEN)

/** The app's plugin storage in memory: like it, a write with a key outside A-Z, a-z, 0-9, '.', '_', '-' is refused whole, and one after which it would hold more than [MAX_KEYS] too. */
class MemoryStorage : PluginStorage {
    val map = sortedMapOf<String, String>()
    val refused = mutableListOf<String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String) = putAll(mapOf(key to value))
    override fun delete(key: String) { map.remove(key) }
    override fun keys(): Set<String> = map.keys.toSet()
    override fun putAll(values: Map<String, String?>) {
        values.keys.filterNot { KEY.matches(it) }.takeIf { it.isNotEmpty() }?.let { refused += it; return }
        if ((map.keys + values.filterValues { it != null }.keys - values.filterValues { it == null }.keys).size > MAX_KEYS) { refused += "over $MAX_KEYS keys"; return }
        values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
    }

    private companion object {
        val KEY = Regex("[A-Za-z0-9._-]{1,200}")
        const val MAX_KEYS = 2000
    }
}

/** A host with stored records per kind; only what the plugin uses does anything. */
class FakeHost(var paired: List<PairedWatch> = listOf(PairedWatch(H5600, "CASIO GBX-H5600", HEALTH_CAPS, true))) : PluginHost {
    val records = mutableMapOf<DataKind<*>, List<HistoryRecord>>()
    val logs = mutableListOf<String>()

    /** Kinds whose history cannot be read now. */
    val failing = mutableSetOf<DataKind<*>>()
    val statuses = mutableListOf<PluginStatus>()
    var needs: PluginNeeds? = null
    private val shared = MemoryStorage()
    private val perWatch = mutableMapOf<WatchId, MemoryStorage>()

    override val context: Context get() = throw UnsupportedOperationException("no context in tests")
    override val appVersion = "test"
    override val apiVersion = io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION

    /** The context the app would build from the state events of [paired]. */
    override suspend fun context(): EventContext = EventContext.of(paired)
    override suspend fun notify(watch: WatchId, notification: WatchNotification, delivery: Delivery): PluginResult<Delivered> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "test")
    override suspend fun command(watch: WatchId, command: WatchCommand, delivery: Delivery): PluginResult<Delivered> =
        PluginResult.Failed(FailReason.NOT_SUPPORTED, "test")
    override fun valueCatalog() = emptyList<ValueInfo>()
    override fun settingCatalog(watch: WatchId) = emptyList<SettingInfo>()

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : HistoryRecord> history(watch: WatchId, kind: DataKind<T>, range: HistoryRange): PluginResult<List<T>> =
        if (kind in failing) PluginResult.Failed(FailReason.NOT_SUPPORTED, "test") else PluginResult.Ok((records[kind].orEmpty() as List<T>).filter { range.contains(timeOf(it)) })

    /** Route positions by watch ([PluginHost.workoutRoute]); [routeCalls] counts the reads. */
    val routes = mutableMapOf<WatchId, List<io.github.excusemi.pulsesquared.plugin.api.RoutePosition>>()
    var routeCalls = 0
    override suspend fun workoutRoute(watch: WatchId, start: java.time.Instant, end: java.time.Instant): PluginResult<List<io.github.excusemi.pulsesquared.plugin.api.RoutePosition>> {
        routeCalls++
        return PluginResult.Ok(routes[watch].orEmpty().filter { !it.time.isBefore(start) && !it.time.isAfter(end) })
    }

    override fun storage(): PluginStorage = shared
    override fun storage(watch: WatchId): PluginStorage = perWatch.getOrPut(watch) { MemoryStorage() }
    override fun missingPermissions(): Set<String> = emptySet()
    override fun requestPermissions() = Unit
    override fun declareNeeds(needs: PluginNeeds) { this.needs = needs }
    override fun status(status: PluginStatus) { statuses += status }

    /** The plugin's log lines (HealthWriter's log). */
    fun log(line: String) { logs += line }

    private fun timeOf(r: HistoryRecord): java.time.LocalDateTime = when (r) {
        is io.github.excusemi.pulsesquared.plugin.api.HourRecord -> r.start
        is io.github.excusemi.pulsesquared.plugin.api.HeartRateSample -> r.time
        is io.github.excusemi.pulsesquared.plugin.api.DayRecord -> r.date.atTime(12, 0)
        is io.github.excusemi.pulsesquared.plugin.api.NightRecord -> r.date.atTime(12, 0)
        is io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord -> java.time.LocalDateTime.ofInstant(r.start, java.time.ZoneOffset.UTC)
        is io.github.excusemi.pulsesquared.plugin.api.FoodRecord -> java.time.LocalDateTime.ofInstant(r.time, java.time.ZoneOffset.UTC)
        is io.github.excusemi.pulsesquared.plugin.api.OxygenReading -> r.time
    }

}

class FakeSink(
    var status: SinkStatus = SinkStatus.AVAILABLE,
    var allowed: Set<RecordType> = RecordType.entries.toSet(),
) : HealthSink {
    val batches = mutableListOf<List<Pending>>()
    var fail: Exception? = null
    var grantedFails: Exception? = null
    /** The route permission ([HealthConnectSink.ROUTE_PERMISSION]). */
    var route: Boolean = false
    val written: List<Pending> get() = batches.flatten()

    override fun status() = status
    override suspend fun granted(): Set<RecordType> {
        grantedFails?.let { throw it }
        return if (status == SinkStatus.AVAILABLE) allowed else emptySet()
    }
    override suspend fun routeGranted(): Boolean = status == SinkStatus.AVAILABLE && route

    /** The watch and the device name each batch was written with. */
    val writers = mutableListOf<Pair<WatchId, String?>>()

    /** A failure for one record type only. */
    val failType = mutableMapOf<RecordType, Exception>()

    override suspend fun write(watch: WatchId, watchModel: String?, records: List<Pending>) {
        step()
        fail?.let { throw it }
        records.firstNotNullOfOrNull { failType[it.record.type] }?.let { throw it }
        batches += records
        calls += "write ${records.first().record.type} ${records.size}"
        writers += watch to watchModel
        for (p in records) {
            val r = HcRecords.toRecord(p, watch.key, watchModel, ZoneOffset.UTC) as? HeartRateRecord ?: continue
            insert(OwnHeartRate(r.metadata.clientRecordId!!, p.version, r.startZoneOffset, r.endZoneOffset, r.samples.map { BpmSample(it.time, it.beatsPerMinute) }, watchModel))
        }
    }

    /** The calls to Health Connect that still work before the app is stopped; null: all. */
    var stopAfter: Int? = null
    private fun step() { stopAfter?.let { if (it <= 0) throw IllegalStateException("stopped") else stopAfter = it - 1 } }

    /** The heart rate records Health Connect has, by clientRecordId; they stay when the app is installed again. */
    val heartRate = sortedMapOf<String, OwnHeartRate>()
    var refuseRead: Exception? = null
    var reads = 0

    /** What no backup has: gone with the app. */
    val seals = mutableMapOf<WatchId, String>()

    /** As Health Connect: a lower version changes nothing. */
    fun insert(r: OwnHeartRate) { if ((heartRate[r.id]?.version ?: Long.MIN_VALUE) <= r.version) heartRate[r.id] = r }

    override suspend fun ownHeartRate(from: Instant, to: Instant): List<OwnHeartRate> {
        reads++
        step()
        refuseRead?.let { throw it }
        return heartRate.values.filter { it.start >= from && it.start < to }.sortedBy { it.start }
    }
    override suspend fun firstOwnHeartRate(from: Instant, to: Instant) = ownHeartRate(from, to).firstOrNull()?.start
    override fun seal(watch: WatchId) = seals[watch]
    override fun seal(watch: WatchId, value: String) { seals[watch] = value }

    /** Deleted clientRecordIds, by type. */
    val deleted = mutableListOf<Pair<RecordType, List<String>>>()
    var failDelete: Exception? = null

    /** Writes and deletes in their order. */
    val calls = mutableListOf<String>()
    override suspend fun delete(type: RecordType, clientRecordIds: List<String>) {
        step()
        fail?.let { throw it }
        failDelete?.let { throw it }
        calls += "delete $type ${clientRecordIds.size}"
        deleted += type to clientRecordIds
        clientRecordIds.forEach(heartRate::remove)
    }
}
