package io.github.excusemi.pulsesquared.plugin.healthconnect

import kotlinx.coroutines.test.runTest
import io.github.excusemi.pulsesquared.plugin.api.Capability
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.NightRecord
import io.github.excusemi.pulsesquared.plugin.api.PairedWatch
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.SleepStage
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class HealthWriterTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-24T12:00:00Z"), ZoneOffset.UTC)
    private val day = LocalDate.parse("2026-11-24")
    private val read = HistoryRange(LocalDateTime.parse("2026-11-24T08:00"), LocalDateTime.parse("2026-11-24T11:00"))
    private val allKinds = DataKind.ALL.toSet()

    private fun host() = FakeHost().apply {
        records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500), HourRecord(day.atTime(9, 0), steps = 900))
        records[DataKind.HeartRate] = listOf(HeartRateSample(day.atTime(8, 0), 60), HeartRateSample(day.atTime(8, 2), 62))
    }

    @Test fun aSecondReadOfTheSameHoursWritesNothing() = runTest {
        val host = host(); val sink = FakeSink()
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        assertEquals(3, sink.written.size)
        assertTrue(sink.written.all { it.version == clock.millis() })
        writer.healthRead(H5600, read, allKinds)
        assertEquals("one call per record type", 2, sink.batches.size)
        assertEquals(listOf(
            "Health Connect: batch 2026-11-24T08:00 to 2026-11-24T10:00: steps 2 ok, heart rate 1 ok",
            "Health Connect: wrote steps 2, heart rate 1",
            "Health Connect: nothing new (3 records written before)",
        ), host.logs)
    }

    /** One refused type does not stop the others; what was written is kept, the refused type is tried again. */
    @Test fun aFailedTypeDoesNotBlockTheOthers() = runTest {
        val host = host(); val sink = FakeSink().apply { failType[RecordType.HEART_RATE] = IllegalArgumentException("bad sample") }
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        assertEquals(setOf(RecordType.STEPS), sink.written.map { it.record.type }.toSet())
        assertTrue(host.logs.toString(), host.logs.any { it == "Health Connect: batch 2026-11-24T08:00 to 2026-11-24T10:00: steps 2 ok, heart rate 1 failed (IllegalArgumentException: bad sample)" })
        assertTrue(host.statuses.last() is PluginStatus.Error)
        sink.failType.clear()
        writer.healthRead(H5600, read, allKinds)
        assertEquals("only the failed type again", listOf(RecordType.HEART_RATE), sink.batches.last().map { it.record.type })
        assertTrue(host.statuses.last() is PluginStatus.Ok)
    }

    private val run = WorkoutRecord("r1", Instant.parse("2026-11-24T09:00:00Z"), Instant.parse("2026-11-24T09:30:00Z"), 1, "Run")
    private fun pos(t: String, lat: Double = 52.0) = io.github.excusemi.pulsesquared.plugin.api.RoutePosition(Instant.parse(t), lat, 5.0, 4.0)

    /** With the route permission the session gets its route: only positions in the session, in time order, one per time. */
    @Test fun aWorkoutsRouteIsAttachedClippedSortedAndDeduped() = runTest {
        val host = host(); val sink = FakeSink(allowed = setOf(RecordType.EXERCISE)).apply { route = true }
        host.routes[H5600] = listOf(pos("2026-11-24T09:10:00Z"), pos("2026-11-24T08:59:00Z"), pos("2026-11-24T09:00:00Z"),
            pos("2026-11-24T09:10:00Z", 52.1), pos("2026-11-24T09:30:00Z"), pos("2026-11-24T09:31:00Z"))
        HealthWriter(host, sink, clock, host::log).workoutStored(H5600, run)
        val session = sink.written.single().record as PlannedExercise
        assertEquals("the end is not in the session", listOf("2026-11-24T09:00:00Z", "2026-11-24T09:10:00Z").map(Instant::parse), session.route.map { it.time })
        assertEquals(PlannedLocation(Instant.parse("2026-11-24T09:00:00Z"), 52.0, 5.0, 4.0), session.route.first())
        assertTrue(host.logs.toString(), host.logs.any { it.endsWith("workouts 1 ok; 1 route with 2 points") })
        val hc = HcRecords.toRecord(sink.written.single(), H5600.key, null, ZoneOffset.UTC) as androidx.health.connect.client.records.ExerciseSessionRecord
        assertEquals(2, (hc.exerciseRouteResult as androidx.health.connect.client.records.ExerciseRouteResult.Data).exerciseRoute.route.size)
    }

    /** Without the route permission workouts are written as before, without a route and without reading it. */
    @Test fun withoutTheRoutePermissionWritesGoOnWithoutARoute() = runTest {
        val host = host(); val sink = FakeSink().apply { route = false }
        host.routes[H5600] = listOf(pos("2026-11-24T09:10:00Z"))
        HealthWriter(host, sink, clock, host::log).workoutStored(H5600, run)
        assertEquals(emptyList<PlannedLocation>(), (sink.written.single { it.record is PlannedExercise }.record as PlannedExercise).route)
        assertEquals(0, host.routeCalls)
        assertTrue(host.logs.none { "route" in it })
        assertTrue(host.statuses.last() is PluginStatus.Ok)
    }

    /** A session written before its route (or before routes came) is written again once the route is there, then not again. */
    @Test fun aSessionIsWrittenAgainOnceItsRouteArrives() = runTest {
        val host = host(); val sink = FakeSink(allowed = setOf(RecordType.EXERCISE))
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.workoutStored(H5600, run)
        assertEquals("the same fingerprint as before routes", "PlannedExercise(key=exercise/r1, start=2026-11-24T09:00:00Z, end=2026-11-24T09:30:00Z, exerciseType=56, title=Run)", sink.written.single().record.toString())
        sink.route = true
        host.routes[H5600] = listOf(pos("2026-11-24T09:05:00Z"), pos("2026-11-24T09:06:00Z"))
        writer.workoutStored(H5600, run)
        writer.workoutStored(H5600, run)
        assertEquals("without the route below any version", listOf(-1, clock.millis()), sink.written.map { it.version })
        assertEquals(2, (sink.written.last().record as PlannedExercise).route.size)
    }

    /** An older host (before plugin interface 0.4.24) is not asked for routes. */
    @Test fun anOlderHostIsNotAskedForRoutes() = runTest {
        val host = object : io.github.excusemi.pulsesquared.plugin.api.PluginHost by host() {
            override val apiVersion = "0.4.23"
            override suspend fun workoutRoute(watch: io.github.excusemi.pulsesquared.plugin.api.WatchId, start: Instant, end: Instant) =
                throw AssertionError("not asked")
        }
        val sink = FakeSink(allowed = setOf(RecordType.EXERCISE)).apply { route = true }
        HealthWriter(host, sink, clock) {}.workoutStored(H5600, run)
        assertEquals(1, sink.written.size)
    }

    /** The hour still running is written up to now, never ending in the future. */
    @Test fun theCurrentHoursStepsEndNow() = runTest {
        val host = host().apply { records[DataKind.Hours] = listOf(HourRecord(day.atTime(11, 0), steps = 300), HourRecord(day.atTime(12, 0), steps = 40)) }
        val sink = FakeSink()
        val at = Clock.fixed(Instant.parse("2026-11-24T12:20:00Z"), ZoneOffset.UTC)
        HealthWriter(host, sink, at, host::log).healthRead(H5600, HistoryRange(day.atTime(11, 0), day.atTime(12, 0)), setOf(DataKind.Hours))
        val steps = sink.written.map { it.record as PlannedSteps }
        assertEquals(listOf(Instant.parse("2026-11-24T12:00:00Z"), Instant.parse("2026-11-24T12:20:00Z")), steps.map { it.end })
    }

    @Test fun aChangedHourIsAnUpdateOfTheSameRecordWithTheNextVersion() = runTest {
        val host = host(); val sink = FakeSink()
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500), HourRecord(day.atTime(9, 0), steps = 1400))
        writer.healthRead(H5600, read, allKinds)
        val second = sink.batches.last()
        assertEquals(listOf("steps/2026-11-24T09:00"), second.map { it.record.key })
        assertEquals(clock.millis() + 1, second.single().version)
    }

    @Test fun aNewWriterOnTheSameStorageStillKnowsWhatWasWritten() = runTest {
        val host = host(); val sink = FakeSink()
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        assertEquals("nothing written the second time", 3, sink.written.size)
    }

    @Test fun nothingIsWrittenWithoutPermissionAndItIsLoggedOnce() = runTest {
        val host = host(); val sink = FakeSink(allowed = emptySet())
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        writer.healthRead(H5600, read, allKinds)
        assertTrue(sink.written.isEmpty())
        assertEquals(1, host.logs.size)
        assertTrue(host.storage(H5600).keys().isEmpty())
    }

    @Test fun onlyTheAllowedTypesAreWritten() = runTest {
        val host = host(); val sink = FakeSink(allowed = setOf(RecordType.STEPS))
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        assertEquals(setOf(RecordType.STEPS), sink.written.map { it.record.type }.toSet())
    }

    @Test fun nothingIsWrittenWhenHealthConnectIsMissing() = runTest {
        val host = host(); val sink = FakeSink(status = SinkStatus.NOT_INSTALLED)
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aWatchWithoutHealthDataGetsNothing() = runTest {
        val host = host().apply { paired = listOf(PairedWatch(H5600, "CASIO GW-B5600", setOf(Capability.ALARMS), true)) }
        val sink = FakeSink()
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf("Health Connect: nothing written for ${H5600.key}: no capabilities for the watch (it records no health data here)"), host.logs)
    }

    @Test fun aFailedWriteIsLoggedOnceAndRetriedNextTime() = runTest {
        val host = host(); val sink = FakeSink().apply { fail = IllegalStateException("refused") }
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        writer.healthRead(H5600, read, allKinds)
        assertEquals(1, host.logs.count { HealthWriter.WRITE_FAILED in it })
        sink.fail = null
        writer.healthRead(H5600, read, allKinds)
        assertEquals(3, sink.written.size)
    }

    @Test fun theSameWorkoutStoredTwiceIsWrittenOnce() = runTest {
        val host = host(); val sink = FakeSink()
        val plugin = HealthConnectPlugin({ sink })
        plugin.activate(host)
        val w = WorkoutRecord("w9", Instant.parse("2026-11-24T07:00:00Z"), Instant.parse("2026-11-24T07:30:00Z"), 1, "Run", kcal = 300)
        plugin.onEvent(WatchEvent.WorkoutStored(H5600, w))
        plugin.onEvent(WatchEvent.WorkoutStored(H5600, w))
        assertEquals(listOf("exercise/w9", "kcal/w9"), sink.written.map { it.record.key })
        assertTrue(host.needs!!.healthReads)
    }

    @Test fun nothingIsWrittenWhenThePluginIsOff() = runTest {
        val host = host(); val sink = FakeSink()
        val plugin = HealthConnectPlugin({ sink })
        plugin.onEvent(WatchEvent.HealthRead(H5600, read, allKinds))
        plugin.activate(host)
        plugin.deactivate()
        plugin.onEvent(WatchEvent.HealthRead(H5600, read, allKinds))
        assertTrue(sink.written.isEmpty())
    }

    private val night = NightRecord(
        day, fellAsleep = LocalDateTime.parse("2026-11-23T23:10"), wokeUp = LocalDateTime.parse("2026-11-24T06:40"), breathing = 14.5f,
        stages = listOf(SleepStage(LocalDateTime.parse("2026-11-23T23:10"), "light"), SleepStage(LocalDateTime.parse("2026-11-24T01:00"), "deep")),
        stagesConfirmed = true,
    )
    private val workout = WorkoutRecord("w1", Instant.parse("2026-11-24T09:00:00Z"), Instant.parse("2026-11-24T09:30:00Z"), 1, "Run",
        kcal = 300, distance = 5.0, distanceM = 5000.0)

    private fun fullHost() = host().apply {
        records[DataKind.Nights] = listOf(night)
        records[DataKind.Workouts] = listOf(workout)
    }

    @Test fun aSecondReadOfNightsAndWorkoutsWritesNoDuplicate() = runTest {
        val host = fullHost(); val sink = FakeSink()
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        assertEquals(
            listOf("distance/w1", "exercise/w1", "hr/2026-11-24T08:00Z", "kcal/w1", "resp/2026-11-24", "sleep/2026-11-24", "steps/2026-11-24T08:00", "steps/2026-11-24T09:00"),
            sink.written.map { it.record.key }.sorted(),
        )
        assertEquals(2, (sink.written.first { it.record.key == "sleep/2026-11-24" }.record as PlannedSleep).stages.size)
        val first = sink.written.size
        writer.healthRead(H5600, read, allKinds)
        HealthWriter(host, sink, clock, host::log).workoutStored(H5600, workout)
        assertEquals(first, sink.written.size)
    }

    @Test fun unprovenStagesDistanceAndEnergyAreNotWritten() = runTest {
        val host = host().apply {
            records[DataKind.Nights] = listOf(night.copy(stagesConfirmed = false))
            records[DataKind.Workouts] = listOf(workout.copy(unconfirmed = setOf(WorkoutRecord.DISTANCE, WorkoutRecord.KCAL)))
        }
        val sink = FakeSink()
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        val types = sink.written.map { it.record.type }.toSet()
        assertTrue("no distance or energy: $types", RecordType.DISTANCE !in types && RecordType.TOTAL_CALORIES !in types)
        assertTrue((sink.written.single { it.record.type == RecordType.SLEEP }.record as PlannedSleep).stages.isEmpty())
    }

    @Test fun aRevokedPermissionIsACleanStatusLineAndNoCrash() = runTest {
        val host = host(); val sink = FakeSink()
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        assertEquals(PluginStatus.Ok("Last write 12:00"), host.statuses.last())
        sink.allowed = emptySet()
        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(10, 0), steps = 300))
        writer.healthRead(H5600, read, allKinds)
        assertEquals(PluginStatus.Error("Health Connect has no write permission for this app"), host.statuses.last())
        assertEquals("the first read only", 3, sink.written.size)
    }

    @Test fun aPermissionRemovedDuringTheWriteIsAStatusLineAndTheRecordsAreTriedAgain() = runTest {
        val host = host(); val sink = FakeSink().apply { fail = SecurityException("revoked") }
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        assertEquals(PluginStatus.Error("Health Connect has no write permission for this app"), host.statuses.last())
        assertTrue("nothing marked as written", host.storage(H5600).keys().none { it.startsWith(WriteLedger.PREFIX) && "hrp" !in it } && !WriteLedger(host.storage(H5600)).knows(day))
        sink.fail = null
        writer.healthRead(H5600, read, allKinds)
        assertEquals(3, sink.written.size)
    }

    @Test fun healthConnectFailingToAnswerThePermissionQuestionIsAStatusLine() = runTest {
        val host = host(); val sink = FakeSink().apply { grantedFails = IllegalStateException("binder died") }
        HealthWriter(host, sink, clock, host::log).healthRead(H5600, read, allKinds)
        assertTrue(sink.written.isEmpty())
        assertEquals(PluginStatus.Error("Health Connect did not say which permissions it has (IllegalStateException)"), host.statuses.last())
    }

    @Test fun theCountsPerTypeGrowWithEachWrite() = runTest {
        val host = host(); val sink = FakeSink()
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, allKinds)
        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500), HourRecord(day.atTime(9, 0), steps = 1400))
        writer.healthRead(H5600, read, allKinds)
        assertEquals(mapOf(RecordType.STEPS to 3L, RecordType.HEART_RATE to 1L), HealthWriter.counts(host.storage()))
    }

    /** Each reading at its own time; a day that has readings loses its 23:59:59 value once, never twice in Health Connect. */
    @Test fun bloodOxygenIsWrittenAtTheTimeOfEachReading() = runTest {
        val host = host(); val sink = FakeSink()
        val yesterday = day.minusDays(1)
        host.records[DataKind.Days] = listOf(io.github.excusemi.pulsesquared.plugin.api.DayRecord(yesterday, spo2 = 97))
        val range = HistoryRange.days(yesterday, day)
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, range, setOf(DataKind.Days))
        assertEquals(listOf("spo2/$yesterday"), sink.written.filter { it.record.type == RecordType.OXYGEN_SATURATION }.map { it.record.key })
        host.records[DataKind.Oxygen] = listOf(
            io.github.excusemi.pulsesquared.plugin.api.OxygenReading(yesterday.atTime(3, 12), 96),
            io.github.excusemi.pulsesquared.plugin.api.OxygenReading(yesterday.atTime(5, 40), 97),
        )
        writer.healthRead(H5600, range, setOf(DataKind.Days, DataKind.Oxygen))
        val o2 = sink.batches.last().filter { it.record.type == RecordType.OXYGEN_SATURATION }.map { it.record as PlannedOxygen }
        assertEquals(listOf(yesterday.atTime(3, 12).toInstant(ZoneOffset.UTC), yesterday.atTime(5, 40).toInstant(ZoneOffset.UTC)), o2.map { it.time })
        assertEquals(listOf(RecordType.OXYGEN_SATURATION to listOf("pulsesquared/${H5600.key}/spo2/$yesterday")), sink.deleted)
        writer.healthRead(H5600, range, setOf(DataKind.Days, DataKind.Oxygen))
        assertEquals("deleted once", 1, sink.deleted.size)
    }

    /**
     * The rename to Pulse Squared: a record the ledger has from before (no prefix in its entry) keeps its old
     * clientRecordId, so it is updated in place, never written a second time; a new record gets the new prefix, and
     * the entry of a changed old record keeps the old prefix after.
     */
    @Test fun recordsWrittenBeforeTheRenameKeepTheirIds() = runTest {
        val host = host(); val sink = FakeSink()
        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500), HourRecord(day.atTime(9, 0), steps = 900))
        val before = RecordPlanner(clock.zone).steps(host.records[DataKind.Hours]!!.map { it as HourRecord })
        // The ledger as the version before the rename wrote it: "<version>:<fingerprint>".
        before.forEach { host.storage(H5600).put(WriteLedger.storageKey(it.key), "0:${it.fingerprint()}") }
        val writer = HealthWriter(host, sink, clock, host::log)
        writer.healthRead(H5600, read, setOf(DataKind.Hours))
        assertEquals("unchanged old records are not written again", emptyList<Pending>(), sink.written)

        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(8, 0), steps = 500), HourRecord(day.atTime(9, 0), steps = 1400), HourRecord(day.atTime(10, 0), steps = 50))
        writer.healthRead(H5600, read, setOf(DataKind.Hours))
        val ids = sink.written.map { HcRecords.toRecord(it, H5600.key, null, ZoneOffset.UTC).metadata.clientRecordId to it.version }
        assertEquals(listOf(
            "${HcRecords.OLD_ID_PREFIX}/${H5600.key}/steps/2026-11-24T09:00" to clock.millis(),
            "pulsesquared/${H5600.key}/steps/2026-11-24T10:00" to clock.millis(),
        ), ids)

        host.records[DataKind.Hours] = listOf(HourRecord(day.atTime(9, 0), steps = 1500))
        writer.healthRead(H5600, read, setOf(DataKind.Hours))
        val again = sink.batches.last().single()
        assertEquals("the old record stays under its id", HcRecords.OLD_ID_PREFIX to clock.millis() + 1, again.idPrefix to again.version)
    }
}
