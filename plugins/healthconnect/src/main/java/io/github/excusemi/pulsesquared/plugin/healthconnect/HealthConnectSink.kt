package io.github.excusemi.pulsesquared.plugin.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import java.io.File
import java.time.Instant
import kotlin.reflect.KClass

/** Writes to the phone's Health Connect; reads back only this app's own heart rate ([OwnRecords]). */
class HealthConnectSink(private val context: Context) : HealthSink {

    override fun status(): SinkStatus = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> SinkStatus.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> SinkStatus.UPDATE_REQUIRED
        else -> SinkStatus.NOT_INSTALLED
    }

    override suspend fun granted(): Set<RecordType> {
        if (status() != SinkStatus.AVAILABLE) return emptySet()
        val have = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
        return RecordType.entries.filter { permission(it) in have }.toSet()
    }

    override suspend fun routeGranted(): Boolean {
        if (status() != SinkStatus.AVAILABLE) return false
        return ROUTE_PERMISSION in HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
    }

    override suspend fun write(watch: WatchId, watchModel: String?, records: List<Pending>) {
        if (records.isEmpty()) return
        val client = HealthConnectClient.getOrCreate(context)
        val hc = records.map { HcRecords.toRecord(it, watch.key, watchModel) }
        hc.chunked(CHUNK).forEach { client.insertRecords(it) }
    }

    override suspend fun delete(type: RecordType, clientRecordIds: List<String>) {
        if (clientRecordIds.isEmpty()) return
        HealthConnectClient.getOrCreate(context).deleteRecords(recordClass(type), emptyList(), clientRecordIds)
    }

    private val own = OwnRecords(context)
    override suspend fun ownHeartRate(from: Instant, to: Instant): List<OwnHeartRate> = own.heartRate(from, to)
    override suspend fun firstOwnHeartRate(from: Instant, to: Instant): Instant? = own.firstHeartRate(from, to)

    private fun sealFile(watch: WatchId) = File(context.noBackupFilesDir, "health_connect.${watch.key.filter { it.isLetterOrDigit() || it == '-' }}")
    override fun seal(watch: WatchId): String? = runCatching { sealFile(watch).takeIf { it.isFile }?.readText() }.getOrNull()
    override fun seal(watch: WatchId, value: String) { runCatching { sealFile(watch).writeText(value) } }

    companion object {
        private const val CHUNK = 500

        fun recordClass(type: RecordType): KClass<out Record> = when (type) {
            RecordType.STEPS -> StepsRecord::class
            RecordType.HEART_RATE -> HeartRateRecord::class
            RecordType.RESTING_HEART_RATE -> RestingHeartRateRecord::class
            RecordType.OXYGEN_SATURATION -> OxygenSaturationRecord::class
            RecordType.SLEEP -> SleepSessionRecord::class
            RecordType.EXERCISE -> ExerciseSessionRecord::class
            RecordType.TOTAL_CALORIES -> TotalCaloriesBurnedRecord::class
            RecordType.DISTANCE -> DistanceRecord::class
            RecordType.RESPIRATORY_RATE -> RespiratoryRateRecord::class
            RecordType.NUTRITION -> androidx.health.connect.client.records.NutritionRecord::class
        }

        /** Writing a workout's route with its session ([ExerciseSessionRecord.exerciseRoute]). Optional: without it, no route. */
        const val ROUTE_PERMISSION = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE

        /** android.health.connect.HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS (Android 14+). */
        const val MANAGE_HEALTH_PERMISSIONS = "android.health.connect.action.MANAGE_HEALTH_PERMISSIONS"

        /**
         * The screens where the person allows this app by hand, best first: from Android 14 the system's Health
         * Connect permissions of this app, then Health Connect's own manage screen.
         */
        fun manageIntents(context: Context): List<Pair<String, android.content.Intent>> = buildList {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                add("Health Connect permissions of this app" to android.content.Intent(MANAGE_HEALTH_PERMISSIONS).putExtra(android.content.Intent.EXTRA_PACKAGE_NAME, context.packageName))
            }
            runCatching { HealthConnectClient.getHealthConnectManageDataIntent(context) }.getOrNull()?.let { add("Health Connect manage data" to it) }
        }

        /** The write permission of [type]. */
        fun permission(type: RecordType): String = HealthPermission.getWritePermission(recordClass(type))

        fun permissions(types: Set<RecordType>): Set<String> = types.map { permission(it) }.toSet()
    }
}
