package io.github.excusemi.pulsesquared.plugin.healthconnect

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** [Pending] records as Health Connect records: recorded automatically by a watch, with a stable clientRecordId. */
object HcRecords {
    /** The start of the clientRecordId of every record written from now on. */
    const val ID_PREFIX = "pulsesquared"

    /**
     * The start of the clientRecordIds written before the rename to Pulse Squared. Read only: a record the ledger
     * ([WriteLedger]) has from then keeps its id, so a change of it is an update of that record, never a second one.
     */
    const val OLD_ID_PREFIX = "smartsync"

    fun clientRecordId(watchKey: String, key: String, prefix: String = ID_PREFIX): String = "$prefix/$watchKey/$key"

    fun toRecord(p: Pending, watchKey: String, watchModel: String?, zone: ZoneId = ZoneId.systemDefault()): Record {
        (p.record as? PlannedNutrition)?.let { return nutrition(it, p, zone) }
        val meta = Metadata.autoRecorded(
            device = Device(type = Device.TYPE_WATCH, manufacturer = "Casio", model = watchModel),
            clientRecordId = clientRecordId(watchKey, p.record.key, p.idPrefix),
            clientRecordVersion = p.version,
        )
        fun off(t: Instant): ZoneOffset = zone.rules.getOffset(t)
        return when (val r = p.record) {
            is PlannedSteps -> StepsRecord(r.start, off(r.start), r.end, off(r.end), r.count, meta)
            is PlannedHeartRate -> HeartRateRecord(
                // The offset of where they were taken, not of where the phone is now.
                r.start, r.offset, r.end, r.offset,
                r.samples.map { HeartRateRecord.Sample(it.time, it.bpm) }, meta,
            )
            is PlannedRestingHeartRate -> RestingHeartRateRecord(r.time, off(r.time), r.bpm, meta)
            is PlannedOxygen -> OxygenSaturationRecord(r.time, off(r.time), Percentage(r.percent), meta)
            is PlannedSleep -> SleepSessionRecord(
                startTime = r.start, startZoneOffset = off(r.start), endTime = r.end, endZoneOffset = off(r.end),
                metadata = meta,
                stages = r.stages.map { SleepSessionRecord.Stage(it.start, it.end, stageType(it.stage)) },
            )
            is PlannedExercise -> ExerciseSessionRecord(
                startTime = r.start, startZoneOffset = off(r.start), endTime = r.end, endZoneOffset = off(r.end),
                metadata = meta, exerciseType = r.exerciseType, title = r.title,
                exerciseRoute = r.route.takeIf { it.isNotEmpty() }?.let { route ->
                    ExerciseRoute(route.map { ExerciseRoute.Location(it.time, it.lat, it.lon, it.accuracyM?.let(Length::meters)) })
                },
            )
            is PlannedCalories -> TotalCaloriesBurnedRecord(r.start, off(r.start), r.end, off(r.end), Energy.kilocalories(r.kcal), meta)
            is PlannedDistance -> DistanceRecord(r.start, off(r.start), r.end, off(r.end), Length.meters(r.meters), meta)
            is PlannedRespiratoryRate -> RespiratoryRateRecord(r.time, off(r.time), r.rate, meta)
            is PlannedNutrition -> error("written by nutrition()")
        }
    }

    /** A food entry as a NutritionRecord: entered by the person (through a plugin), one minute long, macros when given. */
    fun nutrition(r: PlannedNutrition, p: Pending, zone: ZoneId = ZoneId.systemDefault()): androidx.health.connect.client.records.NutritionRecord {
        val meta = Metadata.manualEntry(clientRecordId = clientRecordId(HealthWriter.FOOD_KEY, r.key, p.idPrefix), clientRecordVersion = p.version)
        val end = r.time.plusSeconds(60)
        return androidx.health.connect.client.records.NutritionRecord(
            startTime = r.time, startZoneOffset = zone.rules.getOffset(r.time), endTime = end, endZoneOffset = zone.rules.getOffset(end),
            metadata = meta,
            energy = Energy.kilocalories(r.kcal),
            protein = r.protein?.let { androidx.health.connect.client.units.Mass.grams(it) },
            totalCarbohydrate = r.carbs?.let { androidx.health.connect.client.units.Mass.grams(it) },
            totalFat = r.fat?.let { androidx.health.connect.client.units.Mass.grams(it) },
            name = r.name,
        )
    }

    fun stageType(kind: SleepKind): Int = when (kind) {
        SleepKind.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
        SleepKind.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
        SleepKind.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
        SleepKind.REM -> SleepSessionRecord.STAGE_TYPE_REM
    }
}
