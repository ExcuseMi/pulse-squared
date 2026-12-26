package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.time.Instant

/** Where records go. [HealthConnectSink] in the app; a fake in tests. */
interface HealthSink {
    fun status(): SinkStatus

    /** The record types the person allowed this app to write. */
    suspend fun granted(): Set<RecordType>

    /** True when the person allowed this app to write workout routes ([HealthConnectSink.ROUTE_PERMISSION]). */
    suspend fun routeGranted(): Boolean

    /** Writes [records] (inserts, or updates by clientRecordId); throws when Health Connect refuses. */
    suspend fun write(watch: WatchId, watchModel: String?, records: List<Pending>)

    /** Deletes this app's records of [type] with these [clientRecordIds] ([HcRecords.clientRecordId]); throws when refused. */
    suspend fun delete(type: RecordType, clientRecordIds: List<String>)

    /** This app's own heart rate records that begin from [from] up to [to], never another app's; throws when refused. */
    suspend fun ownHeartRate(from: Instant, to: Instant): List<OwnHeartRate>

    /** When the first of them begins; null: there is none. */
    suspend fun firstOwnHeartRate(from: Instant, to: Instant): Instant?

    /** A mark of the last write for [watch], on this phone and install only (in no backup): a ledger with another one is not the last. */
    fun seal(watch: WatchId): String?
    fun seal(watch: WatchId, value: String)
}

enum class SinkStatus { AVAILABLE, NOT_INSTALLED, UPDATE_REQUIRED }
