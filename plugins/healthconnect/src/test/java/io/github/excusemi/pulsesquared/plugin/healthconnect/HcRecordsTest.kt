package io.github.excusemi.pulsesquared.plugin.healthconnect

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class HcRecordsTest {
    private val steps = PlannedSteps("steps/2026-11-24T08:00", Instant.parse("2026-11-24T08:00:00Z"), Instant.parse("2026-11-24T09:00:00Z"), 812)

    @Test fun theClientRecordIdIsStablePerWatchAndRecordAndCarriesTheVersion() {
        val r = HcRecords.toRecord(Pending(steps, 3), H5600.key, "CASIO GBX-H5600", ZoneOffset.UTC) as StepsRecord
        assertEquals("${HcRecords.ID_PREFIX}/gshock-aabbccddeeff/steps/2026-11-24T08:00", r.metadata.clientRecordId)
        assertEquals(3L, r.metadata.clientRecordVersion)
        assertEquals(812L, r.count)
        val other = HcRecords.toRecord(Pending(steps, 0), "gshock-112233445566", null, ZoneOffset.UTC)
        assertNotEquals(r.metadata.clientRecordId, other.metadata.clientRecordId)
    }

    @Test fun sleepStagesMapToHealthConnectStages() {
        assertEquals(SleepSessionRecord.STAGE_TYPE_DEEP, HcRecords.stageType(SleepKind.DEEP))
        assertEquals(SleepSessionRecord.STAGE_TYPE_REM, HcRecords.stageType(SleepKind.REM))
        assertEquals(SleepSessionRecord.STAGE_TYPE_AWAKE, HcRecords.stageType(SleepKind.AWAKE))
    }

    @Test fun provenStagesAreWrittenAsHealthConnectStageTypesInsideTheSession() {
        val a = Instant.parse("2026-11-23T23:00:00Z")
        val sleep = PlannedSleep("sleep/2026-11-24", a, a.plusSeconds(4 * 3600), listOf(
            PlannedStage(a, a.plusSeconds(3600), SleepKind.LIGHT),
            PlannedStage(a.plusSeconds(3600), a.plusSeconds(7200), SleepKind.DEEP),
            PlannedStage(a.plusSeconds(7200), a.plusSeconds(10800), SleepKind.REM),
            PlannedStage(a.plusSeconds(10800), a.plusSeconds(14400), SleepKind.AWAKE),
        ))
        val r = HcRecords.toRecord(Pending(sleep, 0), H5600.key, null, ZoneOffset.UTC) as SleepSessionRecord
        assertEquals(
            listOf(SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM, SleepSessionRecord.STAGE_TYPE_AWAKE),
            r.stages.map { it.stage },
        )
        assertEquals(listOf(a, a.plusSeconds(3600), a.plusSeconds(7200), a.plusSeconds(10800)), r.stages.map { it.startTime })
        assertEquals("${HcRecords.ID_PREFIX}/${H5600.key}/sleep/2026-11-24", r.metadata.clientRecordId)
    }

    @Test fun workoutDistanceIsMetersAndTheNightsBreathingARespiratoryRate() {
        val a = Instant.parse("2026-11-24T07:00:00Z")
        val d = HcRecords.toRecord(Pending(PlannedDistance("distance/w1", a, a.plusSeconds(1800), 5250.0), 0), H5600.key, null, ZoneOffset.UTC) as DistanceRecord
        assertEquals(5250.0, d.distance.inMeters, 0.001)
        val r = HcRecords.toRecord(Pending(PlannedRespiratoryRate("resp/2026-11-24", a, 14.5), 0), H5600.key, null, ZoneOffset.UTC) as RespiratoryRateRecord
        assertEquals(14.5, r.rate, 0.001)
    }

    @Test fun theFingerprintChangesWithAValueAndNotOtherwise() {
        assertEquals(steps.fingerprint(), steps.copy().fingerprint())
        assertNotEquals(steps.fingerprint(), steps.copy(count = 813).fingerprint())
    }
}
