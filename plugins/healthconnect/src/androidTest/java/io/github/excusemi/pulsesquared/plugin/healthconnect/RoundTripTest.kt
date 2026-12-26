package io.github.excusemi.pulsesquared.plugin.healthconnect

import android.content.Intent
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Length
import androidx.test.platform.app.InstrumentationRegistry
import io.github.excusemi.pulsesquared.plugin.api.DataKind
import io.github.excusemi.pulsesquared.plugin.api.DayRecord
import io.github.excusemi.pulsesquared.plugin.api.HeartRateSample
import io.github.excusemi.pulsesquared.plugin.api.HistoryRange
import io.github.excusemi.pulsesquared.plugin.api.HourRecord
import io.github.excusemi.pulsesquared.plugin.api.NightRecord
import io.github.excusemi.pulsesquared.plugin.api.OxygenReading
import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import io.github.excusemi.pulsesquared.plugin.api.SleepStage
import io.github.excusemi.pulsesquared.plugin.api.WorkoutRecord
import kotlinx.coroutines.runBlocking
import io.github.excusemi.pulsesquared.plugin.api.WatchId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

/**
 * A round trip through a real Health Connect, on an emulator and only by hand (src/androidTest/run.sh): the plugin's
 * own classes write made-up data, then it is read back, by the same app and by another one (the same test installed
 * under a second application id). Every value goes to logcat under [TAG].
 */
class RoundTripTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val zone = ZoneId.systemDefault()
    private val client by lazy { HealthConnectClient.getOrCreate(app) }

    /** The first made-up day; run.sh gives both apps the same. */
    private val day: LocalDate = InstrumentationRegistry.getArguments().getString("day")?.let(LocalDate::parse) ?: LocalDate.now().minusDays(12)
    private val sink = HealthConnectSink(app)
    private val host = FakeHost()
    private val cases = Cases(day, zone)

    /**
     * Allows what the test needs, first on Health Connect's own screen: only an app allowed there is in its list of
     * data sources, and an aggregate leaves out every app that is not (a grant by adb gives the permission alone).
     */
    @Before fun allow() {
        if (InstrumentationRegistry.getArguments().getString("daily") == "refused") return
        fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val ui = inst.uiAutomation
        if (!granted("android.permission.health.WRITE_DISTANCE")) {
            val open = "am start -W -f 0x10008000 -a ${HealthConnectSink.MANAGE_HEALTH_PERMISSIONS} --es ${Intent.EXTRA_PACKAGE_NAME} ${app.packageName}"
            ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(open)).use { it.readBytes() }
            var tapped = false
            for (i in 1..40) {
                if (granted("android.permission.health.WRITE_DISTANCE")) break
                if (!tapped) {
                    var n = ui.rootInActiveWindow?.findAccessibilityNodeInfosByText("Allow all")?.firstOrNull()
                    while (n != null && !n.isClickable) n = n.parent
                    tapped = n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
                }
                Thread.sleep(500)
            }
            assertTrue("not allowed on Health Connect's screen", granted("android.permission.health.WRITE_DISTANCE"))
            Thread.sleep(1_000)
        }
        app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
            .filter { it.startsWith("android.permission.health.") && !granted(it) }
            .forEach { p -> runCatching { ui.grantRuntimePermission(app.packageName, p) }.onFailure { say("not granted $p: $it") } }
    }

    /** What the app does after a read of the watch: HealthWriter with its ledger, into the phone's Health Connect. */
    @Test fun write(): Unit = runBlocking {
        val writer = HealthWriter(host, sink, log = ::say)
        host.routes[H5600] = cases.route
        host.records[DataKind.Workouts] = cases.workouts
        host.records[DataKind.Hours] = cases.hours
        host.records[DataKind.HeartRate] = cases.heartRate
        host.records[DataKind.Nights] = cases.nights
        host.records[DataKind.Days] = cases.days
        host.records[DataKind.Oxygen] = cases.oxygen
        writer.healthRead(H5600, HistoryRange(cases.clockChange.minusDays(1).atStartOfDay(), LocalDateTime.now()), DataKind.ALL.toSet() - DataKind.Food)
        assertEquals("written without a refusal: ${host.logs}", emptyList<String>(), WriteLedger(host.storage(H5600)).pending(RecordPlanner(zone).let { p ->
            cases.workouts.flatMap { w -> p.workout(w, if (w === cases.routed) cases.route else emptyList()) }
        }).map { it.record.key })

        // The same workout once more: by the same app, and by one that lost its ledger.
        writer.workoutStored(H5600, cases.twice)
        HealthWriter(FakeHost(), sink, log = ::say).workoutStored(H5600, cases.twice)
        // Its distance corrected later.
        writer.workoutStored(H5600, cases.changed.copy(distance = 7.35, distanceM = 7350.0))
        checkAll(null)
    }

    /** A workout corrected three times; run.sh then deletes the app and installs it again. */
    @Test fun correctBeforeReinstall(): Unit = runBlocking {
        val writer = HealthWriter(host, sink, log = ::say)
        for (km in listOf(5.0, 5.1, 5.2, 5.3)) writer.workoutStored(H5600, cases.reinstalled.copy(distance = km, distanceM = km * 1000))
        assertEquals(listOf(5300.0), reinstalledDistance("before the app was deleted"))
    }

    /** A new install has no ledger, Health Connect still has the old records: a correction must reach it. */
    @Test fun correctAfterReinstall(): Unit = runBlocking {
        reinstalledDistance("installed again")
        HealthWriter(host, sink, log = ::say).workoutStored(H5600, cases.reinstalled.copy(distance = 6.0, distanceM = 6000.0))
        assertEquals(listOf(6000.0), reinstalledDistance("corrected to 6000 m after that"))
    }

    private suspend fun reinstalledDistance(step: String): List<Double> {
        val found = records<DistanceRecord>(cases.reinstalled.start, cases.reinstalled.end!!, app.packageName)
        say("REINSTALL, $step: ${found.map { "${m(it)} version ${it.metadata.clientRecordVersion}" }}")
        return found.map { it.distance.inMeters }
    }

    private val proofAt: Instant = cases.reinstalled.start.plusSeconds(40_000)

    /** One heart rate record of this app at the proof's time ([readOwnOnly]). */
    @Test fun insertForProof(): Unit = runBlocking { insertProof(day.minusDays(1).atStartOfDay(zone).toInstant()); insertProof(proofAt); insertProof(Instant.now().minusSeconds(400L * 86_400)) }

    private suspend fun insertProof(at: Instant) {
        client.insertRecords(listOf(HeartRateRecord(at, null, at.plusSeconds(60), null, listOf(HeartRateRecord.Sample(at, 60)), other("proof-${at.epochSecond}"))))
    }

    /** Without any read permission in its manifest: an app reads its own records, and none of another app's, however it asks. */
    @Test fun readOwnOnly(): Unit = runBlocking {
        val reads = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().filter { ".READ_" in it }
        assertEquals(emptyList<String>(), reads)
        insertForProof()
        val other = requireNotNull(InstrumentationRegistry.getArguments().getString("writer"))
        val ever = Instant.EPOCH to Instant.now()
        suspend fun ask(origin: String?) = runCatching { records<HeartRateRecord>(ever.first, ever.second, origin).groupingBy { it.metadata.dataOrigin.packageName }.eachCount() }
        val state = android.app.ActivityManager.RunningAppProcessInfo().also(android.app.ActivityManager::getMyMemoryState).importance
        val mine = ask(app.packageName); val all = ask(null); val theirs = ask(other); val steps = runCatching { records<StepsRecord>(ever.first, ever.second, other).size }
        say("OWN READ, no read permission, process importance $state: own $mine, no filter $all, asked for the other app $theirs, its steps $steps")
        assertEquals(setOf(app.packageName), mine.getOrThrow().keys)
        // The one of 400 days ago itself, and the way the plugin reads.
        val own = sink.ownHeartRate(Instant.EPOCH, Instant.now()).size
        val old = records<HeartRateRecord>(Instant.EPOCH, Instant.now().minusSeconds(399L * 86_400), app.packageName)
        say("OWN READ, 400 days ago: ${old.map { "${it.metadata.clientRecordId} ${it.startTime} ${it.samples.map { s -> s.beatsPerMinute }}" }}; its first is of ${sink.firstOwnHeartRate(Instant.EPOCH, Instant.now())}")
        assertEquals(listOf("other/proof-${old.single().startTime.epochSecond}" to listOf(60L)), old.map { it.metadata.clientRecordId to it.samples.map { s -> s.beatsPerMinute } })
        assertEquals(3, own)
        assertTrue(other !in all.getOrDefault(emptyMap()) && theirs.getOrDefault(emptyMap()).isEmpty())
    }

    /** Only schedules the read; run.sh runs it once this process is gone and the app is closed. */
    @Test fun scheduleBackgroundRead() {
        val job = android.app.job.JobInfo.Builder(BackgroundReadJob.ID, android.content.ComponentName(app, BackgroundReadJob::class.java)).setMinimumLatency(3_600_000).build()
        assertEquals(android.app.job.JobScheduler.RESULT_SUCCESS, app.getSystemService(android.app.job.JobScheduler::class.java).schedule(job))
    }

    /** The write permission taken away (run.sh): what a read answers. */
    @Test fun readRefused(): Unit = runBlocking {
        say("OWN READ without the write permission: ${runCatching { records<HeartRateRecord>(Instant.EPOCH, Instant.now(), app.packageName).size }}")
    }

    /** What Health Connect does with a second insert of one clientRecordId, by its version. */
    @Test fun versions(): Unit = runBlocking {
        val at = cases.reinstalled.start.plusSeconds(20_000)
        suspend fun put(meters: Double, version: Long): Double {
            val meta = Metadata.autoRecorded(Device(type = Device.TYPE_WATCH), "other/versions", version)
            client.insertRecords(listOf(DistanceRecord(at, null, at.plusSeconds(600), null, Length.meters(meters), meta)))
            return records<DistanceRecord>(at, at.plusSeconds(600), app.packageName).single().distance.inMeters
        }
        say("VERSIONS: 100 m at 5 reads ${put(100.0, 5)}, 200 m at 5 reads ${put(200.0, 5)}, 300 m at 4 reads ${put(300.0, 4)}, 400 m at 6 reads ${put(400.0, 6)}")

        // A session written long ago as version 0 with its route, then by an empty ledger without: the route stays.
        val start = at.plusSeconds(3600)
        val full = PlannedExercise("exercise/versions", start, start.plusSeconds(600), 79, "Walking", listOf(PlannedLocation(start.plusSeconds(5), 56.0, 3.0)))
        val bare = WriteLedger(MemoryStorage()).pending(listOf(full.copy(route = emptyList())))
        sink.write(H5600, null, listOf(Pending(full, 0)))
        sink.write(H5600, null, bare)
        val old = routeSize(start, start.plusSeconds(600))
        // The same through the writer: the workout with a route of the first step, by an app that lost ledger and route.
        HealthWriter(FakeHost(), sink, log = ::say).workoutStored(H5600, cases.routed)
        val routed = routeSize(cases.routed.start, cases.routed.end!!)
        say("ROUTE after a first write without it (version ${bare.single().version}): $old of 1 and $routed of ${cases.route.size} points")
        assertEquals(1 to cases.route.size, old to routed)
    }

    private suspend fun routeSize(from: Instant, to: Instant): Int =
        (records<ExerciseSessionRecord>(from, to, app.packageName).single().exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route?.size ?: 0

    /** The same data as another app sees it (the argument writer: the app that wrote it). */
    @Test fun readAsAnotherApp(): Unit = runBlocking {
        val writer = requireNotNull(InstrumentationRegistry.getArguments().getString("writer"))
        assertTrue(writer != app.packageName)
        checkAll(writer)
    }

    /**
     * The other way round: a ride of 38.2 km as sports apps write it, one short distance record after the other. Only
     * the aggregate (or the sum of all) is the ride; one record is a few metres.
     */
    @Test fun rideInManyRecords(): Unit = runBlocking {
        val start = cases.manyStart
        for ((n, step) in listOf(1, 5, 10, 15, 30, 60).withIndex()) {
            val from = start.plusSeconds(n * 10_800L)
            val end = from.plusSeconds(RIDE_SEC)
            // Slower at both ends, uneven between; the sum is the ride.
            val spans = (0 until RIDE_SEC step step.toLong()).map { it to minOf(it + step, RIDE_SEC) }
            fun speed(s: Double) = (1 + 0.25 * sin(s * 2 * PI / 700)) * minOf(1.0, (s + 5) / 30, (RIDE_SEC - s + 5) / 30)
            val weights = spans.map { (a, b) -> speed((a + b) / 2.0) * (b - a) }
            val list = spans.mapIndexed { i, (a, b) ->
                DistanceRecord(from.plusSeconds(a), null, from.plusSeconds(b), null, Length.meters(38_200.0 * weights[i] / weights.sum()), other("ride$step-$i"))
            }
            client.insertRecords(listOf(ExerciseSessionRecord(from, null, end, null, other("ride$step"), ExerciseSessionRecord.EXERCISE_TYPE_BIKING, "Ride")))
            list.chunked(500).forEach { client.insertRecords(it) }
            val back = records<DistanceRecord>(from, end, app.packageName).sortedBy { it.startTime }
            val total = aggregate(from, end, app.packageName)[DistanceRecord.DISTANCE_TOTAL]!!.inMeters
            say(
                "RIDE IN MANY: ${back.size} records of $step s: first ${m(back.first())}, last ${m(back.last())}, " +
                    "sum ${"%.1f".format(back.sumOf { it.distance.inMeters })}, aggregate ${"%.1f".format(total)}",
            )
            assertEquals(38_200.0, total, 1.0)
            assertEquals(38_200.0, back.sumOf { it.distance.inMeters }, 1.0)
        }
    }

    /** A second app's distance over the first of those rides, 60 m counted from steps; run by the writer app. */
    @Test fun insertStepDistance(): Unit = runBlocking {
        val from = cases.manyStart.plusSeconds(2 * 10_800L)
        client.insertRecords(listOf(DistanceRecord(from, null, from.plusSeconds(RIDE_SEC), null, Length.meters(60.0), other("steps-over-ride"))))
    }

    /** The ride with that over it; run by the app that wrote the ride. */
    @Test fun stepDistanceOverTheRide(): Unit = runBlocking {
        val counter = requireNotNull(InstrumentationRegistry.getArguments().getString("writer"))
        val from = cases.manyStart.plusSeconds(2 * 10_800L)
        val end = from.plusSeconds(RIDE_SEC)
        val all = aggregate(from, end, null)
        say(
            "TWO APPS OVER ONE RIDE: aggregate of all apps ${all[DistanceRecord.DISTANCE_TOTAL]?.inMeters} from ${all.dataOrigins.map { it.packageName }}, " +
                "of the ride's app ${aggregate(from, end, app.packageName)[DistanceRecord.DISTANCE_TOTAL]?.inMeters}, " +
                "of the step app ${aggregate(from, end, counter)[DistanceRecord.DISTANCE_TOTAL]?.inMeters}",
        )
        assertEquals(38_200.0, aggregate(from, end, app.packageName)[DistanceRecord.DISTANCE_TOTAL]!!.inMeters, 1.0)
    }

    /** Deletes everything this test app wrote. */
    @Test fun clean(): Unit = runBlocking {
        val ever = TimeRangeFilter.before(Instant.now().plusSeconds(60))
        RecordType.entries.map(HealthConnectSink::recordClass).forEach { client.deleteRecords(it, ever) }
    }

    /** Health Connect adds up only for an app with the read permission: the reader's checks have the sums. */
    private val sumsAllowed get() = app.checkSelfPermission("android.permission.health.READ_STEPS") == PackageManager.PERMISSION_GRANTED

    private suspend fun checkAll(writer: String?) {
        val origin = writer ?: app.packageName
        val who = if (writer == null) "same app" else "other app"
        fun off(i: Instant) = zone.rules.getOffset(i)
        for ((name, w) in cases.expected) {
            val end = RecordPlanner.endOf(w)!!
            val sessions = records<ExerciseSessionRecord>(w.start, end, origin)
            val distances = records<DistanceRecord>(w.start, end, origin)
            val sums = if (sumsAllowed) aggregate(w.start, end, origin) else null
            val total = sums?.get(DistanceRecord.DISTANCE_TOTAL)?.inMeters
            val kcal = sums?.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL)?.inKilocalories
            say(
                "$name ($who): written ${w.distanceM} m, ${w.kcal} kcal, ${w.start} to $end; read ${sessions.size} session " +
                    "type ${sessions.map { it.exerciseType }} ${sessions.map { "${it.startTime}${it.startZoneOffset} to ${it.endTime}${it.endZoneOffset}" }}, distances ${distances.map { m(it) }}; " +
                    "aggregate $total m, $kcal kcal, ${sums?.get(StepsRecord.COUNT_TOTAL)} steps, heart rate " +
                    "${sums?.get(HeartRateRecord.BPM_MIN)}/${sums?.get(HeartRateRecord.BPM_AVG)}/${sums?.get(HeartRateRecord.BPM_MAX)}",
            )
            val s = sessions.single()
            assertEquals(name, listOf(w.start, end, off(w.start), off(end)), listOf(s.startTime, s.endTime, s.startZoneOffset, s.endZoneOffset))
            assertEquals(name, SportTypes.exerciseType(w.sportName), s.exerciseType)
            val d = distances.single()
            assertEquals(name, listOf(w.start, end, off(w.start), off(end)), listOf(d.startTime, d.endTime, d.startZoneOffset, d.endZoneOffset))
            assertEquals(name, w.distanceM!!, d.distance.inMeters, 0.001)
            if (sums != null) {
                assertEquals(name, w.distanceM!!, total!!, 0.001)
                assertEquals(name, w.kcal!!.toDouble(), kcal!!, 0.001)
            }
        }

        val w = cases.routed
        val route = records<ExerciseSessionRecord>(w.start, w.end!!, origin).single().let {
            // A list read gives another app no route: it is read with the session's id.
            if (it.exerciseRouteResult is ExerciseRouteResult.Data) it else client.readRecord(ExerciseSessionRecord::class, it.metadata.id).record
        }.exerciseRouteResult
        say("route ($who): written ${cases.route.size} points; read $route".take(300))
        if (writer == null || route is ExerciseRouteResult.Data) {
            assertEquals(cases.route.map { Triple(it.time, it.latitude, it.longitude) }, (route as ExerciseRouteResult.Data).exerciseRoute.route.map { Triple(it.time, it.latitude, it.longitude) })
        }

        val from = day.atStartOfDay(zone).toInstant()
        val to = day.plusDays(3).atStartOfDay(zone).toInstant()
        val steps = records<StepsRecord>(from, to, origin)
        val stepSum = if (sumsAllowed) aggregate(from, to, origin)[StepsRecord.COUNT_TOTAL] else null
        say("steps ($who): ${steps.map { "${it.count} ${it.startTime}${it.startZoneOffset} to ${it.endTime}${it.endZoneOffset}" }}, aggregate $stepSum")
        assertEquals(cases.hours.map { Triple(it.steps!!.toLong(), cases.at(it.start), cases.at(it.start.plusHours(1))) }, steps.map { Triple(it.count, it.startTime, it.endTime) })
        assertEquals(steps.map { off(it.startTime) }, steps.map { it.startZoneOffset })
        if (sumsAllowed) assertEquals(cases.hours.sumOf { it.steps!! }.toLong(), stepSum)

        val hr = records<HeartRateRecord>(from, to, origin)
        say("heart rate ($who): ${hr.map { "${it.samples.size} samples ${it.startTime}${it.startZoneOffset} to ${it.endTime}${it.endZoneOffset}" }}")
        assertEquals(cases.heartRate.map { cases.at(it.time) to it.bpm.toLong() }, hr.flatMap { it.samples }.map { it.time to it.beatsPerMinute })
        assertEquals(hr.map { off(it.startTime) }, hr.map { it.startZoneOffset })

        val night = records<SleepSessionRecord>(from, to, origin).single()
        say("night ($who): ${night.startTime}${night.startZoneOffset} to ${night.endTime}${night.endZoneOffset} stages ${night.stages.map { "${it.stage} ${it.startTime} to ${it.endTime}" }}")
        val n = cases.nights.single()
        assertEquals(listOf(cases.at(n.fellAsleep!!), cases.at(n.wokeUp!!), off(night.startTime), off(night.endTime)), listOf(night.startTime, night.endTime, night.startZoneOffset, night.endZoneOffset))
        assertEquals(n.stages.map { cases.at(it.start) to HcRecords.stageType(RecordPlanner.sleepKind(it.stage)!!) }, night.stages.map { it.startTime to it.stage })
        assertEquals(n.stages.drop(1).map { cases.at(it.start) } + cases.at(n.wokeUp!!), night.stages.map { it.endTime })

        val rest = records<RestingHeartRateRecord>(from, to, origin)
        val oxygen = records<OxygenSaturationRecord>(from, to, origin)
        val breaths = records<RespiratoryRateRecord>(from, to, origin)
        say("resting ($who): ${rest.map { "${it.beatsPerMinute} ${it.time}${it.zoneOffset}" }}")
        say("oxygen ($who): ${oxygen.map { "${it.percentage} ${it.time}${it.zoneOffset}" }}")
        say("breathing ($who): ${breaths.map { "${it.rate} ${it.time}${it.zoneOffset}" }}")
        assertEquals(cases.days.map { Triple(it.hrRest!!.toLong(), cases.at(it.date.atTime(23, 59, 59)), off(cases.at(it.date.atTime(23, 59, 59)))) }, rest.map { Triple(it.beatsPerMinute, it.time, it.zoneOffset) })
        assertEquals(cases.oxygen.map { it.percent.toDouble() to cases.at(it.time) } + (95.0 to cases.at(day.plusDays(1).atTime(23, 59, 59))), oxygen.map { it.percentage.value to it.time })
        assertEquals(oxygen.map { off(it.time) }, oxygen.map { it.zoneOffset })
        assertEquals(listOf(14.5), breaths.map { it.rate })
        assertEquals(listOf(night.startTime.plusSeconds(java.time.Duration.between(night.startTime, night.endTime).seconds / 2)), breaths.map { it.time })
        assertEquals(breaths.map { off(it.time) }, breaths.map { it.zoneOffset })

        if (!sumsAllowed) return
        val walk = cases.walk
        val ofApp = bpm(walk.start, walk.end!!, origin)
        say("heart rate during the walk ($who): written ${cases.bpmOf(cases.heartRate, walk.start, walk.end!!)}, aggregate of the app $ofApp, of all apps ${bpm(walk.start, walk.end!!, null)}")
        assertEquals(cases.bpmOf(cases.heartRate, walk.start, walk.end!!), ofApp)
    }

    /** Lowest, average and highest of the aggregate. */
    private suspend fun bpm(from: Instant, to: Instant, origin: String?): List<Long?> =
        aggregate(from, to, origin).let { r -> listOf(r[HeartRateRecord.BPM_MIN], r[HeartRateRecord.BPM_AVG], r[HeartRateRecord.BPM_MAX]) }

    private val secondWatch = WatchId("gshock-112233445566")

    /** Heart rate as the app wrote it before: one record per day, under either id prefix, and of a second watch. */
    @Test fun dailyHeartRateFromBefore(): Unit = runBlocking {
        cases.replaced.forEachIndexed { i, d -> insertDaily(d, HcRecords.OLD_ID_PREFIX.takeIf { i == 1 } ?: HcRecords.ID_PREFIX) }
        cases.reinstalledDays.forEach { insertDaily(it, HcRecords.ID_PREFIX) }
        insertDaily(cases.replaced[0].minusDays(1), HcRecords.ID_PREFIX, secondWatch)
    }

    private suspend fun insertDaily(d: LocalDate, prefix: String, watch: WatchId = H5600, version: Long = 3) {
        val points = cases.allDay(d).map { HeartRateRecord.Sample(cases.at(it.time), it.bpm.toLong()) }
        val meta = Metadata.autoRecorded(Device(type = Device.TYPE_WATCH, manufacturer = "Casio"), HcRecords.clientRecordId(watch.key, "hr/$d", prefix), version)
        val from = points.first().time; val to = points.last().time
        client.insertRecords(listOf(HeartRateRecord(from, zone.rules.getOffset(from), to, zone.rules.getOffset(to), points, meta)))
    }

    /** The moments with a sample of this watch in Health Connect on [d]. */
    private suspend fun momentsOf(d: LocalDate, watch: WatchId = H5600): List<Instant> =
        records<HeartRateRecord>(cases.at(d.atStartOfDay()), cases.at(d.plusDays(1).atStartOfDay()), app.packageName)
            .filter { "/${watch.key}/" in it.metadata.clientRecordId.orEmpty() }.flatMap { it.samples }.map { it.time }

    /** The day as it must be: every sample of [Cases.allDay] at its moment, once. */
    private suspend fun assertWhole(step: String, days: List<LocalDate>, watch: WatchId = H5600) {
        val got = days.map { momentsOf(it, watch) }
        say("$step: samples and different times per day ${got.map { it.size to it.distinct().size }}")
        days.zip(got).forEach { (d, m) -> assertEquals("$step $d", cases.allDay(d).map { cases.at(it.time) }, m.sorted()) }
    }

    /** One read of the watch's [days] with [heartRate], and the steps of a later day so that something is written. */
    private suspend fun sync(on: FakeHost, to: HealthSink, zone: ZoneId, days: List<LocalDate>, heartRate: List<HeartRateSample>, log: (String) -> Unit = ::say) {
        on.records[DataKind.HeartRate] = heartRate
        on.records[DataKind.Hours] = listOf(HourRecord(cases.reinstalledDays.last().plusDays(1).atTime(8, 0), steps = 100 + stepCount++))
        HealthWriter(on, to, java.time.Clock.system(zone), log).healthRead(H5600, HistoryRange.days(days.first(), maxOf(days.last(), cases.reinstalledDays.last().plusDays(1))), setOf(DataKind.HeartRate, DataKind.Hours))
    }
    private var stepCount = 0

    /** The daily records replaced: in another time zone, from a part of the day, stopped at each step; then a sync with one new sample, timed. */
    @Test fun replaceDailyHeartRate(): Unit = runBlocking {
        val days = cases.replaced
        val (x, y) = days
        val away = ZoneId.of("Pacific/Auckland")
        // Right after the update the phone is in another time zone, and the app has a part of the days.
        sync(host, sink, away, days, cases.allDay(x).take(300) + cases.allDay(y).filterNot { it.time.hour == 12 })
        assertWhole("REPLACE, in another time zone with a part of each day", days)
        sync(host, sink, away, days, cases.allDay(x) + cases.allDay(y))
        assertWhole("REPLACE, moved for good, all samples", days)
        sync(host, sink, zone, days, cases.allDay(x) + cases.allDay(y))
        assertWhole("REPLACE, back home", days)
        repeat(4) { sync(host, sink, zone, days, cases.allDay(x) + cases.allDay(y)) }
        assertWhole("REPLACE, a second watch's day", listOf(x.minusDays(1)), secondWatch)

        // Stopped before the first, second, ... call to Health Connect, each time from the daily record and an empty ledger.
        for (stop in 0..5) {
            client.deleteRecords(HeartRateRecord::class, TimeRangeFilter.between(cases.at(y.atStartOfDay()), cases.at(y.plusDays(1).atStartOfDay())))
            insertDaily(y, HcRecords.OLD_ID_PREFIX, version = 10L + stop)
            var left = stop
            fun step() { if (left-- <= 0) throw IllegalStateException("stopped") }
            val stops = object : HealthSink by sink {
                override suspend fun write(watch: WatchId, watchModel: String?, records: List<Pending>) { step(); sink.write(watch, watchModel, records) }
                override suspend fun delete(type: RecordType, clientRecordIds: List<String>) { step(); sink.delete(type, clientRecordIds) }
                override suspend fun ownHeartRate(from: Instant, to: Instant): List<OwnHeartRate> { step(); return sink.ownHeartRate(from, to) }
                override suspend fun firstOwnHeartRate(from: Instant, to: Instant): Instant? { step(); return sink.firstOwnHeartRate(from, to) }
            }
            val fresh = FakeHost()
            sync(fresh, stops, zone, listOf(y), cases.allDay(y), log = {})
            val between = momentsOf(y)
            assertEquals("stopped at $stop: nothing gone", 720, between.distinct().size)
            sync(fresh, sink, zone, listOf(y), cases.allDay(y), log = {})
            assertWhole("REPLACE, stopped at step $stop (${between.size} samples then), after the next sync", listOf(y))
        }

        val growing = cases.reinstalledDays.last().plusDays(1)
        val took = (301..320).map { n ->
            val t = System.nanoTime()
            sync(host, sink, zone, listOf(y, growing), cases.allDay(y) + cases.allDay(growing).take(n), log = {})
            (System.nanoTime() - t) / 1_000_000
        }
        say("SYNC TIME: the first with 300 samples ${took.first()} ms, then one new sample each: median ${took.drop(1).sorted()[9]} ms, longest ${took.drop(1).max()} ms")
        assertEquals(320, momentsOf(growing).size)
        assertEquals(320, momentsOf(growing).distinct().size)
    }

    /** An empty ledger while the days are in Health Connect, daily or in pieces; the watch gives a part of them. */
    @Test fun reinstalledWithHeartRate(): Unit = runBlocking {
        val days = cases.reinstalledDays
        // The watch holds only the end of the first day, and there is an hour it does not have.
        val part = days.flatMap { cases.allDay(it) }.drop(503).filterNot { it.time.toLocalDate() == days.last() && it.time.hour == 9 }
        sync(FakeHost(), sink, ZoneId.of("America/New_York"), days, part)
        assertWhole("REINSTALL with daily heart rate, in another time zone", days)
        sync(FakeHost(), sink, zone, days, part)
        assertWhole("REINSTALL with heart rate in pieces", days)
        assertEquals("no daily record left", 0, records<HeartRateRecord>(Instant.EPOCH, Instant.now(), app.packageName).count { HeartRateMerge.idOf(it.metadata.clientRecordId.orEmpty())?.day in days })
    }

    /** Reading refused, while the ledger is empty and the app has less than Health Connect: nothing fuller is replaced, a new day arrives and grows. */
    @Test fun writesWithoutALook(): Unit = runBlocking {
        val days = cases.reinstalledDays
        val refuses = object : HealthSink by sink {
            override suspend fun ownHeartRate(from: Instant, to: Instant): List<OwnHeartRate> = throw SecurityException("refused by the test")
            override suspend fun firstOwnHeartRate(from: Instant, to: Instant): Instant? = throw SecurityException("refused by the test")
        }
        val new = days.last().plusDays(2)
        val fresh = FakeHost()
        val part = days.flatMap { cases.allDay(it) }.filter { it.time.minute % 10 == 4 }
        sync(fresh, refuses, zone, days, part)
        assertWhole("WITHOUT A LOOK, less than what is there", days)
        for (n in listOf(3, 8)) sync(fresh, refuses, zone, listOf(new), cases.allDay(new).take(n))
        val got = momentsOf(new)
        say("WITHOUT A LOOK, a new day that grew: ${got.size} samples")
        assertEquals(cases.allDay(new).take(8).map { cases.at(it.time) }, got.sorted())
        sync(fresh, sink, zone, days + new, part + cases.allDay(new).take(9))
        assertWhole("WITHOUT A LOOK, then with one", days)
        assertEquals(9, momentsOf(new).size)
    }

    /** One writer, as the plugin has, and the phone's time zone changes while it lives. */
    @Test fun oneWriterThroughATimeZoneChange(): Unit = runBlocking {
        val before = ZoneId.systemDefault()
        val away = ZoneId.of(if (before.id == "Pacific/Auckland") "Europe/Brussels" else "Pacific/Auckland")
        fun phone(z: ZoneId) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("cmd alarm set-timezone ${z.id}").close()
            repeat(50) { if (ZoneId.systemDefault() != z) Thread.sleep(100) }
            assertEquals("the phone's time zone", z, ZoneId.systemDefault())
        }
        val on = FakeHost()
        val writer = HealthWriter(on, sink, log = ::say)
        suspend fun read(z: ZoneId): Pair<LocalDateTime, Instant> {
            val t = LocalDateTime.now(z).minusMinutes(3).withSecond(0).withNano(0)
            on.records[DataKind.HeartRate] = on.records[DataKind.HeartRate].orEmpty() + HeartRateSample(t, 77)
            on.records[DataKind.Hours] = listOf(HourRecord(t.toLocalDate().minusDays(1).atTime(9, 0), steps = 70 + stepCount++))
            writer.healthRead(H5600, HistoryRange.days(t.toLocalDate().minusDays(1), t.toLocalDate()), setOf(DataKind.HeartRate, DataKind.Hours))
            return t to t.atZone(z).toInstant()
        }
        try {
            read(before)
            phone(away)
            val (local, at) = read(away)
            val got = records<HeartRateRecord>(at.minusSeconds(900), at.plusSeconds(60), app.packageName).filter { r -> r.samples.any { it.time == at } }
            val nine = local.toLocalDate().minusDays(1).atTime(9, 0).atZone(away).toInstant()
            val steps = records<StepsRecord>(nine, nine.plusSeconds(3600), app.packageName).filter { it.startTime == nine }
            say("ONE WRITER, $before to $away: $local is at $at ${got.map { it.startZoneOffset }}, steps of 9:00 at ${steps.map { "${it.startTime}${it.startZoneOffset}" }}")
            assertEquals(1, got.size)
            assertEquals(1, steps.size)
        } finally {
            phone(before)
        }
    }

    /** From Brussels to New York and back in the middle of 10 minutes, a read every 15 minutes for 2 days: each sample once, at its moment, but for the times shown again. */
    @Test fun westAndBack(): Unit = runBlocking {
        val home = ZoneId.of("Europe/Brussels"); val away = ZoneId.of("America/New_York")
        // Days without any other record: of this app's own, those of another watch tell the time zone too.
        val first = day.minusDays(34)
        val start = first.atTime(8, 0).atZone(home).toInstant()
        val there0 = records<HeartRateRecord>(start.minusSeconds(4 * 86_400L), start.plusSeconds(6 * 86_400L), app.packageName)
        say("WEST AND BACK, there before from ${first.minusDays(4)} to ${first.plusDays(6)}: ${there0.size} records")
        assertEquals("the days are empty", 0, there0.size)
        var minute = 0
        val clock = object : java.time.Clock() {
            override fun getZone(): ZoneId = if (minute in 607..1812) away else home
            override fun withZone(z: ZoneId): java.time.Clock = fixed(instant(), z)
            override fun instant(): Instant = start.plusSeconds(minute * 60L)
        }
        val on = FakeHost(listOf(io.github.excusemi.pulsesquared.plugin.api.PairedWatch(secondWatch, "CASIO GBX-H5600", HEALTH_CAPS, true)))
        val writer = HealthWriter(on, sink, clock) { on.log(it) }
        val shown = sortedMapOf<LocalDateTime, Int>(); val truth = sortedMapOf<Instant, Long>()
        var latest = LocalDateTime.MIN
        while (minute <= 2 * 1440) {
            val t = LocalDateTime.now(clock)
            shown[t] = 50 + minute / 2 % 120
            if (t > latest) { truth[clock.instant()] = shown.getValue(t).toLong(); latest = t }
            if (minute % 30 == 0 || minute % 30 == 14) {
                on.records[DataKind.HeartRate] = shown.map { HeartRateSample(it.key, it.value) }
                writer.healthRead(secondWatch, HistoryRange.days(t.toLocalDate().minusDays(1), t.toLocalDate()), setOf(DataKind.HeartRate))
            }
            minute += 2
        }
        val got = records<HeartRateRecord>(start, clock.instant().plusSeconds(1), app.packageName).filter { "/${secondWatch.key}/" in it.metadata.clientRecordId.orEmpty() }
        val there = got.flatMap { it.samples }.map { it.time to it.beatsPerMinute }.sortedBy { it.first }
        say("WEST AND BACK: ${there.size} samples at ${there.map { it.first }.distinct().size} times, ${truth.size} expected, offsets ${got.groupingBy { it.startZoneOffset }.eachCount()}")
        // By local day and offset: samples and records.
        val byDay = got.groupBy { "${LocalDateTime.ofInstant(it.startTime, it.startZoneOffset).toLocalDate()} ${it.startZoneOffset}" }.toSortedMap().mapValues { (_, l) -> l.sumOf { it.samples.size } to l.size }
        say("WEST AND BACK, by day: $byDay; missing ${(truth.toList() - there.toSet()).size}, not expected ${(there - truth.toList().toSet()).size}")
        assertEquals(mapOf("$first +01:00" to (304 to 61), "$first -05:00" to (176 to 36), "${first.plusDays(1)} -05:00" to (247 to 50), "${first.plusDays(1)} +01:00" to (293 to 59), "${first.plusDays(2)} +01:00" to (241 to 49)), byDay.toMap())
        assertEquals(truth.toList(), there)
        assertTrue(got.all { it.startZoneOffset == it.endZoneOffset })
    }

    /** Another app's heart rate over the same days (argument daily yes: written now; no: still as it was). */
    @Test fun anotherAppsHeartRate(): Unit = runBlocking {
        val days = cases.replaced + cases.reinstalledDays
        if (InstrumentationRegistry.getArguments().getString("daily") == "yes") client.insertRecords(days.map { d ->
            val t = cases.at(d.atTime(10, 0))
            HeartRateRecord(t, null, t.plusSeconds(600), null, listOf(HeartRateRecord.Sample(t, 41), HeartRateRecord.Sample(t.plusSeconds(500), 42)), other("hr-$d"))
        })
        val got = records<HeartRateRecord>(cases.at(days.first().atStartOfDay()), cases.at(days.last().plusDays(1).atStartOfDay()), app.packageName)
        say("ANOTHER APP'S RECORDS: ${got.size} with ${got.map { r -> r.samples.map { it.beatsPerMinute } }.distinct()}")
        assertEquals(days.map { listOf(41L, 42L) }, got.map { r -> r.samples.map { it.beatsPerMinute } })
    }

    /** Workouts that begin on and between the 10 minutes, and the whole day, as another app sees them (argument daily: before the replacement). */
    @Test fun workoutHeartRateAsAnotherApp(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val writer = requireNotNull(args.getString("writer"))
        val daily = args.getString("daily") == "yes"
        for (d in cases.replaced) {
            val all = cases.allDay(d)
            for ((from, to) in listOf("10:00" to "10:40", "10:03" to "10:43", "10:07" to "10:27", "10:01" to "10:09", "00:00" to "23:59")) {
                val a = cases.at(d.atTime(java.time.LocalTime.parse(from)))
                val b = cases.at(d.atTime(java.time.LocalTime.parse(to)))
                val right = cases.bpmOf(all, a, b)
                val got = bpm(a, b, writer)
                say("${if (daily) "BEFORE" else "AFTER"} $d $from to $to: right $right, another app gets $got")
                if (from == "00:00" || (!daily && from == "10:00")) assertEquals(right, got)
                if (daily && from != "00:00") assertEquals(listOf(null, null, null), got)
            }
        }
    }

    private suspend inline fun <reified T : Record> records(from: Instant, to: Instant, origin: String?): List<T> {
        val out = ArrayList<T>()
        var page: String? = null
        do {
            val r = client.readRecords(
                ReadRecordsRequest(T::class, TimeRangeFilter.between(from, to), origin?.let { setOf(DataOrigin(it)) }.orEmpty(), pageSize = 1000, pageToken = page),
            )
            out += r.records
            page = r.pageToken?.takeIf { it.isNotEmpty() }
        } while (page != null)
        return out
    }

    private suspend fun aggregate(from: Instant, to: Instant, origin: String?) = client.aggregate(
        AggregateRequest(
            setOf(
                DistanceRecord.DISTANCE_TOTAL, TotalCaloriesBurnedRecord.ENERGY_TOTAL, StepsRecord.COUNT_TOTAL,
                HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MAX,
            ),
            TimeRangeFilter.between(from, to),
            origin?.let { setOf(DataOrigin(it)) }.orEmpty(),
        ),
    )

    private fun other(id: String) = Metadata.activelyRecorded(Device(type = Device.TYPE_WATCH), clientRecordId = "other/$id")
    private fun m(d: DistanceRecord) = "%.1f m".format(d.distance.inMeters)
    private fun say(line: String) { Log.i(TAG, line) }

    private companion object {
        const val TAG = "HcRoundTrip"
        const val RIDE_SEC = 2 * 3600L + 15 * 60 + 21
    }
}

private fun workout(at: LocalDateTime, sec: Long, sport: Int, name: String, km: Double, kcal: Long = 300, timerSec: Long = sec): WorkoutRecord {
    val start = at.atZone(ZoneId.systemDefault()).toInstant()
    // As HistoryRecords.workout makes it from a stored row.
    return WorkoutRecord("${start.toEpochMilli()}-$sport", start, start.plusSeconds(sec), sport, name, timerSec.toInt(), distance = km, distanceM = km * 1000.0, kcal = kcal)
}

/** The made-up data, from [day] on; the route is in the open sea. */
private class Cases(day: LocalDate, private val zone: ZoneId) {
    fun at(t: LocalDateTime): Instant = t.atZone(zone).toInstant()

    /** The last day before [day] on which the clock changed (or a day before all, in a zone without). */
    val clockChange: LocalDate = zone.rules.previousTransition(at(day.atStartOfDay()))?.let { LocalDate.ofInstant(it.instant, zone) } ?: day.minusDays(30)

    val walk = workout(day.atTime(9, 0), 40 * 60 + 23, 5, "Walking", 3.91, 210)
    val ride = workout(day.atTime(14, 0), 2 * 3600 + 15 * 60 + 21, 8, "Biking", 38.2, 910)
    val midnight = workout(day.plusDays(1).atTime(23, 30), 3600, 1, "Running", 10.5, 720)
    val paused = workout(day.plusDays(3).atTime(10, 0), 4200, 5, "Walking", 4.2, 250, timerSec = 3000)
    val routed = workout(day.plusDays(4).atTime(8, 0), 3600, 4, "Trail running", 9.87, 690)
    val twice = workout(day.plusDays(5).atTime(8, 0), 3000, 5, "Walking", 5.0)
    val changed = workout(day.plusDays(6).atTime(8, 0), 3600, 12, "Trekking", 7.0)
    val treadmill = workout(day.plusDays(6).atTime(18, 0), 1800, 6, "Treadmill walking", 2.5)
    val reinstalled = workout(day.plusDays(8).atTime(9, 0), 3600, 5, "Walking", 5.0)
    val clock = workout(clockChange.atTime(1, 30), 3 * 3600, 5, "Walking", 12.0, 800)
    val workouts = listOf(walk, ride, midnight, paused, routed, twice, changed, treadmill, clock)
    val expected = listOf(
        "walk" to walk, "ride" to ride, "across midnight" to midnight, "with a pause" to paused, "with a route" to routed, "written twice" to twice,
        "distance changed" to changed.copy(distance = 7.35, distanceM = 7350.0), "treadmill walk" to treadmill, "clock change" to clock,
    )
    val route = (0 until 120).map { RoutePosition(routed.start.plusSeconds(it * 30L), 56.0 + it * 0.0005, 3.0 + it * 0.0005, 5.0) }

    val hours = listOf(9 to 4600, 10 to 350, 14 to 40, 23 to 12).map { (h, n) -> HourRecord(day.atTime(h, 0), steps = n) }

    /** A day with many samples and one with a single one. */
    val heartRate = (0 until 60).map { HeartRateSample(day.atTime(8, 50).plusMinutes(it * 2L), 80 + it % 40) } + HeartRateSample(day.plusDays(2).atTime(12, 0), 61)
    val nights = listOf(
        NightRecord(
            day.plusDays(1), fellAsleep = day.atTime(23, 10), wokeUp = day.plusDays(1).atTime(7, 5), breathing = 14.5f, stagesConfirmed = true,
            stages = listOf(
                SleepStage(day.atTime(23, 10), "light"), SleepStage(day.plusDays(1).atTime(0, 20), "deep"), SleepStage(day.plusDays(1).atTime(1, 45), "rem"),
                SleepStage(day.plusDays(1).atTime(3, 0), "awake"), SleepStage(day.plusDays(1).atTime(3, 12), "light"),
            ),
        ),
    )

    /** The first day has readings (its own value is left out), the second only the day's value. */
    val days = listOf(DayRecord(day, hrRest = 54, spo2 = 97), DayRecord(day.plusDays(1), hrRest = 52, spo2 = 95))
    val oxygen = listOf(OxygenReading(day.atTime(3, 14), 96), OxygenReading(day.atTime(16, 2), 97))

    /** Days whose heart rate is one record at first: replaced by a ledger that knows it, and found by an empty one. */
    val replaced = listOf(day.minusDays(10), day.minusDays(9))
    val reinstalledDays = listOf(day.minusDays(7), day.minusDays(6), day.minusDays(5))

    /** A sample every 2 minutes, day and night. */
    fun allDay(d: LocalDate) = (0 until 720).map { HeartRateSample(d.atStartOfDay().plusMinutes(it * 2L), 55 + (it * 7 + it / 9) % 90) }

    /** Lowest, average and highest of [samples] from [from] up to [to]; Health Connect gives the average without its decimals. */
    fun bpmOf(samples: List<HeartRateSample>, from: Instant, to: Instant): List<Long> =
        samples.filter { at(it.time) >= from && at(it.time) < to }.map { it.bpm.toLong() }.let { listOf(it.min(), it.average().toLong(), it.max()) }

    /** Rides in many records: six of them, three hours apart. */
    val manyStart: Instant = at(day.plusDays(9).atTime(1, 0))
}
