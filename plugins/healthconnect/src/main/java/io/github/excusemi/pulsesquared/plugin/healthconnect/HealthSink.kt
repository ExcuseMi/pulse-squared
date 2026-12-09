package io.github.excusemi.pulsesquared.plugin.healthconnect

import io.github.excusemi.pulsesquared.plugin.api.WatchId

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
}

enum class SinkStatus { AVAILABLE, NOT_INSTALLED, UPDATE_REQUIRED }
