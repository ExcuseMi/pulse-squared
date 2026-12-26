package io.github.excusemi.pulsesquared.plugin.healthconnect

import androidx.health.connect.client.records.ExerciseSessionRecord
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.NightRecord
import io.github.excusemi.pulsesquared.plugin.api.OxygenReading
import io.github.excusemi.pulsesquared.plugin.api.SleepStage
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class RecordPlannerTest {
    private val planner = RecordPlanner(ZoneOffset.UTC)
    private fun t(s: String) = LocalDateTime.parse(s)
    private fun i(s: String) = Instant.parse(s)

    @Test fun stepsAreOneRecordPerHourAndAGapIsNeverZero() {
        val got = planner.steps(listOf(
            HourRecord(t("2026-11-24T08:00"), steps = 812),
            HourRecord(t("2026-11-24T09:00"), steps = null),
            HourRecord(t("2026-11-24T10:00"), steps = 0),
        ))
        assertEquals(listOf(PlannedSteps("steps/2026-11-24T08:00", i("2026-11-24T08:00:00Z"), i("2026-11-24T09:00:00Z"), 812)), got)
    }

    /** The hour still running ends now (Health Connect refuses an end in the future); an hour not begun is left out. */
    @Test fun theCurrentHourEndsNowAndALaterHourIsSkipped() {
        val p = RecordPlanner(ZoneOffset.UTC) { i("2026-11-24T10:25:00Z") }
        val got = p.steps(listOf(
            HourRecord(t("2026-11-24T09:00"), steps = 100),
            HourRecord(t("2026-11-24T10:00"), steps = 50),
            HourRecord(t("2026-11-24T11:00"), steps = 5),
        ))
        assertEquals(listOf(
            PlannedSteps("steps/2026-11-24T09:00", i("2026-11-24T09:00:00Z"), i("2026-11-24T10:00:00Z"), 100),
            PlannedSteps("steps/2026-11-24T10:00", i("2026-11-24T10:00:00Z"), i("2026-11-24T10:25:00Z"), 50),
        ), got)
    }

    @Test fun heartRateIsOneRecordPerTenMinutesOnTheClockWithItsSamplesInOrder() {
        val got = RecordPlanner(ZoneOffset.UTC) { i("2026-11-26T00:00:00Z") }.heartRate(listOf(
            HeartRateSample(t("2026-11-24T10:02"), 70),
            HeartRateSample(t("2026-11-24T10:00"), 64),
            HeartRateSample(t("2026-11-24T10:04"), 0),
            HeartRateSample(t("2026-11-24T10:10"), 80),
            HeartRateSample(t("2026-11-24T10:30"), 0),
            HeartRateSample(t("2026-11-25T00:01"), 55),
        ))
        assertEquals("no record for a piece without a sample", listOf("hr/2026-11-24T10:00Z", "hr/2026-11-24T10:10Z", "hr/2026-11-25T00:00Z"), got.map { it.key })
        assertEquals(listOf(64L, 70L), got[0].samples.map { it.bpm })
        assertEquals("from its first to its last sample", i("2026-11-24T10:00:00Z") to i("2026-11-24T10:02:00Z"), got[0].start to got[0].end)
        assertEquals(got[1].start, got[1].end)
    }

    /** Every 2 minutes of the days around both clock changes, in zones of whole, half and quarter hours. */
    @Test fun noTwoHeartRatePiecesShareAKeyOrATimeWhenTheClockChanges() {
        for (id in listOf("Europe/Brussels", "Asia/Kathmandu", "Australia/Lord_Howe", "America/St_Johns")) {
            val zone = java.time.ZoneId.of(id)
            for (day in listOf("2026-03-07", "2026-03-28", "2026-04-04", "2026-10-03", "2026-10-24", "2026-10-31").map(LocalDate::parse)) {
                val samples = (0 until 3 * 720).map { HeartRateSample(day.atStartOfDay().plusMinutes(it * 2L), 60 + it % 50) }
                val got = RecordPlanner(zone) { i("2026-12-01T00:00:00Z") }.heartRate(samples)
                assertEquals("$id $day keys", got.size, got.map { it.key }.distinct().size)
                val times = got.flatMap { p -> p.samples.map { it.time } }
                assertEquals("$id $day no sample twice, in order", times.distinct().sorted(), times)
                assertTrue("$id $day a piece is under 10 minutes", got.all { java.time.Duration.between(it.start, it.end) < RecordPlanner.HR_PIECE })
            }
        }
    }

    /** After a flight west the last readings and the night are still to come in the new time zone. */
    @Test fun whatIsStillToComeWaits() {
        val at = RecordPlanner(ZoneOffset.UTC) { i("2026-11-24T06:00:00Z") }
        assertEquals(listOf("spo2/2026-11-24T05:59"), at.oxygen(listOf(OxygenReading(t("2026-11-24T05:59"), 96), OxygenReading(t("2026-11-24T06:01"), 97))).map { it.key })
        fun night(woke: String) = at.night(NightRecord(LocalDate.parse("2026-11-24"), fellAsleep = t("2026-11-23T23:00"), wokeUp = t(woke), breathing = 14f))
        assertEquals(0, night("2026-11-24T06:10").size)
        assertEquals(2, night("2026-11-24T06:00").size)
    }

    @Test fun restingHeartRateAndOxygenOnlyForFinishedDays() {
        val got = planner.days(listOf(
            DayRecord(LocalDate.parse("2026-11-23"), hrRest = 52, spo2 = 97),
            DayRecord(LocalDate.parse("2026-11-24"), hrRest = 50, spo2 = 96),
        ), today = LocalDate.parse("2026-11-24"))
        assertEquals(listOf("rhr/2026-11-23", "spo2/2026-11-23"), got.map { it.key })
    }

    @Test fun sleepWithoutProvenStagesIsTheSessionAlone() {
        val night = NightRecord(
            LocalDate.parse("2026-11-24"), fellAsleep = t("2026-11-23T23:10"), wokeUp = t("2026-11-24T06:40"),
            stages = listOf(SleepStage(t("2026-11-23T23:10"), "light"), SleepStage(t("2026-11-24T01:00"), "deep")),
            stagesConfirmed = false,
        )
        val got = planner.night(night).first() as PlannedSleep
        assertEquals(i("2026-11-23T23:10:00Z"), got.start)
        assertEquals(i("2026-11-24T06:40:00Z"), got.end)
        assertTrue(got.stages.isEmpty())
    }

    @Test fun provenStagesLastUntilTheNextOneAndTheLastUntilWaking() {
        val night = NightRecord(
            LocalDate.parse("2026-11-24"), fellAsleep = t("2026-11-23T23:10"), wokeUp = t("2026-11-24T06:40"),
            stages = listOf(SleepStage(t("2026-11-24T01:00"), "Deep"), SleepStage(t("2026-11-23T23:10"), "light")),
            stagesConfirmed = true,
        )
        val got = planner.night(night).first() as PlannedSleep
        assertEquals(listOf(
            PlannedStage(i("2026-11-23T23:10:00Z"), i("2026-11-24T01:00:00Z"), SleepKind.LIGHT),
            PlannedStage(i("2026-11-24T01:00:00Z"), i("2026-11-24T06:40:00Z"), SleepKind.DEEP),
        ), got.stages)
    }

    @Test fun anUnknownStageDropsAllStagesButKeepsTheSession() {
        val night = NightRecord(
            LocalDate.parse("2026-11-24"), fellAsleep = t("2026-11-23T23:10"), wokeUp = t("2026-11-24T06:40"),
            stages = listOf(SleepStage(t("2026-11-23T23:10"), "light"), SleepStage(t("2026-11-24T01:00"), "stage 7")),
            stagesConfirmed = true,
        )
        assertTrue((planner.night(night).first() as PlannedSleep).stages.isEmpty())
    }

    @Test fun aNightWithoutBothEndsIsNotWritten() {
        assertTrue(planner.night(NightRecord(LocalDate.parse("2026-11-24"), fellAsleep = t("2026-11-23T23:10"), breathing = 14f)).isEmpty())
    }

    @Test fun aWorkoutIsItsSessionEnergyAndDistanceEachOnlyWhenTheUnitIsProven() {
        val w = WorkoutRecord("w1", i("2026-11-24T07:00:00Z"), i("2026-11-24T07:45:00Z"), 1, "Run", kcal = 420, distance = 7.2, distanceM = 7200.0)
        assertEquals(listOf(
            PlannedExercise("exercise/w1", w.start, w.end!!, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "Run"),
            PlannedCalories("kcal/w1", w.start, w.end!!, 420.0),
            PlannedDistance("distance/w1", w.start, w.end!!, 7200.0),
        ), planner.workout(w))
        assertEquals(listOf("exercise/w1", "distance/w1"), planner.workout(w.copy(unconfirmed = setOf(WorkoutRecord.KCAL))).map { it.key })
        assertEquals(listOf("exercise/w1", "kcal/w1"), planner.workout(w.copy(unconfirmed = setOf(WorkoutRecord.DISTANCE))).map { it.key })
        // The raw distance alone has no stated unit: without meters nothing is written.
        assertEquals(listOf("exercise/w1", "kcal/w1"), planner.workout(w.copy(distanceM = null)).map { it.key })
    }

    @Test fun theNightsBreathingRateIsOneRecordAtTheMiddleOfTheSession() {
        val night = NightRecord(LocalDate.parse("2026-11-24"), fellAsleep = t("2026-11-23T23:00"), wokeUp = t("2026-11-24T07:00"), breathing = 14.5f)
        val got = planner.night(night)
        assertEquals(listOf("sleep/2026-11-24", "resp/2026-11-24"), got.map { it.key })
        assertEquals(PlannedRespiratoryRate("resp/2026-11-24", i("2026-11-24T03:00:00Z"), 14.5), got[1])
        for (bad in listOf(0f, 2f, 255f, Float.NaN)) {
            assertEquals("breathing $bad", listOf("sleep/2026-11-24"), planner.night(night.copy(breathing = bad)).map { it.key })
        }
    }

    @Test fun aWorkoutWithoutEndUsesItsDurationAndWithNeitherIsSkipped() {
        val w = WorkoutRecord("w2", i("2026-11-24T07:00:00Z"), null, 3, "Walk", totalSec = 600)
        assertEquals(i("2026-11-24T07:10:00Z"), (planner.workout(w)[0] as PlannedExercise).end)
        assertTrue(planner.workout(w.copy(totalSec = null)).isEmpty())
    }

    @Test fun sportNamesMapToExerciseTypes() {
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL, SportTypes.exerciseType("Treadmill run"))
        assertEquals("the watch's sport 6", ExerciseSessionRecord.EXERCISE_TYPE_WALKING, SportTypes.exerciseType("Treadmill walking"))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY, SportTypes.exerciseType("Indoor bike"))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_BIKING, SportTypes.exerciseType("Cycling"))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, SportTypes.exerciseType("Pool swim"))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, SportTypes.exerciseType("Sport 42"))
    }
}
