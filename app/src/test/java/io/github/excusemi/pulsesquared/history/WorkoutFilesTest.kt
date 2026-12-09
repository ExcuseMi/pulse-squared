package io.github.excusemi.pulsesquared.history

import io.github.excusemi.pulsesquared.plugin.api.RoutePosition
import java.time.Instant
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class WorkoutFilesTest {
    private val start = Instant.parse("2026-11-22T07:26:00Z").toEpochMilli()
    private val run = WorkoutRow(start, 1, "Running", endMs = start + 1_200_000, totalSec = 1200, distance = 3.0, kcal = 250, hrAvg = 150, hrMax = 172, cadenceAvg = 170, lapCount = 2)
    /** One sample every 10 s for 20 min: heart rate 120 + n/2, 2.5 m/s, 170 spm. */
    private val samples = List(121) { n -> WorkoutSampleRow(start, 1, n, elapsedSec = n * 10, hr = 120 + n / 2, cadence = 170, totalDistance = n * 0.025) }
    private val laps = listOf(
        WorkoutLapRow(start, 1, 0, lapSec = 600, manual = true, distance = 1.5, hrAvg = 140, hrMax = 160, cadence = 168),
        WorkoutLapRow(start, 1, 1, lapSec = 600, distance = 1.5, hrAvg = 160, hrMax = 172, cadence = 172),
    )
    /** A phone route in two stretches, a position every 5 s, the second after a 60 s gap. */
    private val route = listOf(
        List(60) { RoutePosition(Instant.ofEpochMilli(start + it * 5_000L), 52.0 + it * 1e-4, 4.0 + it * 1e-4) },
        List(100) { RoutePosition(Instant.ofEpochMilli(start + 360_000L + it * 5_000L), 52.01 + it * 1e-4, 4.01) },
    )

    private fun track(withRoute: Boolean = true) = WorkoutTrack.of(run, laps, samples, if (withRoute) route else emptyList())

    private fun dom(text: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        .parse(text.byteInputStream()).documentElement

    private fun Element.kids(): List<Element> = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()
    private fun Element.all(name: String): List<Element> = getElementsByTagNameNS("*", name).let { l -> (0 until l.length).map { l.item(it) as Element } }

    @Test fun trackMatchesTheWatchValuesByTime() {
        val t = track()
        assertTrue(t.hasRoute)
        assertEquals(160, t.points.size)
        val p = t.points[3] // 15 s: between the samples of 10 s and 20 s
        assertEquals(120, p.hr) // nearest sample: 10 s and 20 s are as near, the earlier one counts
        assertEquals(37.5, p.distanceM!!, 0.01) // in between 25 m and 50 m
        assertEquals(170, p.cadence)
        assertEquals(setOf(0, 1), t.points.map { it.segment }.toSet())
        assertTrue(t.points.zipWithNext().all { (a, b) -> b.distanceM!! >= a.distanceM!! })
    }

    @Test fun lapsFollowTheLapTimesAndShareTheEnergy() {
        val t = track()
        assertEquals(listOf(start to start + 600_000, start + 600_000 to start + 1_200_000), t.laps.map { it.fromMs to it.toMs })
        val totals = t.lapTotals()
        assertEquals(250L, totals.sumOf { it.kcal!! })
        assertEquals(1500.0, totals[0].distanceM!!, 0.01)
        assertEquals(listOf(600, 600), totals.map { it.timerSec })
    }

    @Test fun withoutLapsOneLapForTheWhole() {
        val t = WorkoutTrack.of(run, emptyList(), samples, emptyList())
        assertEquals(1, t.laps.size)
        assertEquals(3000.0, t.lapTotals().single().distanceM!!, 0.01)
        assertEquals(121, t.points.size)
        assertNull(t.points.first().lat)
    }

    @Test fun fileName() {
        assertEquals("pulse-squared-running-2026-11-22-0826.gpx", WorkoutFiles.name(run, WorkoutFormat.GPX, ZoneId.of("Europe/Amsterdam")))
        assertEquals("pulse-squared-trail-running-2026-11-22-0726.fit", WorkoutFiles.name(run.copy(sportName = "Trail Running"), WorkoutFormat.FIT, ZoneId.of("UTC")))
        assertEquals(listOf(WorkoutFormat.TCX, WorkoutFormat.FIT, WorkoutFormat.CSV), WorkoutFormat.offered(false))
    }

    @Test fun gpxHasTheRouteInSegmentsWithHeartRate() {
        val root = dom(WorkoutFiles.gpx(track())!!)
        assertEquals("http://www.topografix.com/GPX/1/1", root.namespaceURI)
        assertEquals("1.1", root.getAttribute("version"))
        assertEquals(2, root.all("trkseg").size)
        val pts = root.all("trkpt")
        assertEquals(160, pts.size)
        assertEquals("52.0000000", pts[0].getAttribute("lat"))
        assertEquals("2026-11-22T07:26:00Z", pts[0].all("time").single().textContent)
        val hr = pts[0].getElementsByTagNameNS("http://www.garmin.com/xmlschemas/TrackPointExtension/v1", "hr")
        assertEquals("120", hr.item(0).textContent)
        // GPX 1.1 order in trkpt: ele, time, ..., extensions
        assertEquals(listOf("time", "extensions"), pts[0].kids().map { it.localName })
        assertNull(WorkoutFiles.gpx(track(withRoute = false)))
    }

    @Test fun tcxFollowsTheSchemaOrder() {
        val root = dom(WorkoutFiles.tcx(track()))
        assertEquals("http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2", root.namespaceURI)
        val activity = root.all("Activity").single()
        assertEquals("Running", activity.getAttribute("Sport"))
        assertEquals("2026-11-22T07:26:00Z", activity.kids().first().textContent)
        val tcxLaps = activity.all("Lap")
        assertEquals(2, tcxLaps.size)
        val order = listOf("TotalTimeSeconds", "DistanceMeters", "MaximumSpeed", "Calories", "AverageHeartRateBpm", "MaximumHeartRateBpm",
            "Intensity", "Cadence", "TriggerMethod", "Track", "Notes", "Extensions")
        tcxLaps.forEach { lap ->
            val names = lap.kids().map { it.localName }
            assertEquals(names.sortedBy { order.indexOf(it) }, names)
            assertTrue(names.containsAll(listOf("TotalTimeSeconds", "DistanceMeters", "Calories", "Intensity", "TriggerMethod")))
        }
        assertEquals("Manual", tcxLaps[0].kids().first { it.localName == "TriggerMethod" }.textContent)
        assertEquals("1500.0", tcxLaps[0].kids().first { it.localName == "DistanceMeters" }.textContent)
        val tp = root.all("Trackpoint")
        assertEquals(160, tp.size)
        val tpOrder = listOf("Time", "Position", "AltitudeMeters", "DistanceMeters", "HeartRateBpm", "Cadence", "SensorState", "Extensions")
        tp.forEach { p -> val names = p.kids().map { it.localName }; assertEquals(names.sortedBy { tpOrder.indexOf(it) }, names) }
        assertEquals(listOf("Time", "Position", "DistanceMeters", "HeartRateBpm", "Extensions"), tp[0].kids().map { it.localName })
        assertEquals("85", tp[0].getElementsByTagNameNS("http://www.garmin.com/xmlschemas/ActivityExtension/v2", "RunCadence").item(0).textContent)
        // Points split over the laps by time, none lost.
        assertEquals(160, tcxLaps.sumOf { it.all("Trackpoint").size })
    }

    @Test fun tcxWithoutRouteHasNoPositions() {
        val root = dom(WorkoutFiles.tcx(WorkoutTrack.of(run.copy(sport = 8, sportName = "Biking"), emptyList(), samples, emptyList())))
        assertEquals("Biking", root.all("Activity").single().getAttribute("Sport"))
        assertTrue(root.all("Position").isEmpty())
        assertEquals("170", root.all("Trackpoint").first().kids().first { it.localName == "Cadence" }.textContent)
    }

    @Test fun csvOneRowPerPoint() {
        val lines = WorkoutFiles.csv(track()).trimEnd().lines()
        assertEquals("time_utc,elapsed_s,heart_rate_bpm,latitude,longitude,distance_m,cadence_spm", lines[0])
        assertEquals(161, lines.size)
        assertEquals("2026-11-22T07:26:15Z,15,120,52.0003000,4.0003000,37.5,170", lines[4])
        val noRoute = WorkoutFiles.csv(track(withRoute = false)).trimEnd().lines()
        assertEquals("2026-11-22T07:26:10Z,10,120,,,25.0,170", noRoute[2])
    }

    @Test fun crcOfTheFitSpec() {
        // The header of the FIT SDK's Activity.fit example: 14 bytes, CRC over the first 12.
        val h = byteArrayOf(0x0E, 0x10, 0x43, 0x08, 0x78, 0x06, 0x09, 0x00, '.'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'T'.code.toByte())
        // Any data followed by its own CRC gives 0.
        val c = FitEncoder.crc(h, 0, h.size)
        val withCrc = h + byteArrayOf((c and 0xFF).toByte(), (c shr 8).toByte())
        assertEquals(0, FitEncoder.crc(withCrc, 0, withCrc.size))
        assertEquals(0xBB3D, FitEncoder.crc("123456789".toByteArray(), 0, 9)) // CRC-16/ARC check value
    }

    @Test fun fitDecodesWithValidCrcsAndCounts() {
        val bytes = WorkoutFit.write(track())
        val fit = FitRead.parse(bytes)
        assertEquals(14, bytes[0].toInt())
        assertArrayEquals(".FIT".toByteArray(), bytes.copyOfRange(8, 12))
        assertEquals(bytes.size - 16, fit.dataSize)
        assertEquals(1, fit.count(WorkoutFit.FILE_ID))
        assertEquals(2, fit.count(WorkoutFit.EVENT))
        assertEquals(160, fit.count(WorkoutFit.RECORD))
        assertEquals(2, fit.count(WorkoutFit.LAP))
        assertEquals(1, fit.count(WorkoutFit.SESSION))
        assertEquals(1, fit.count(WorkoutFit.ACTIVITY))
        val first = fit.messages.first { it.global == WorkoutFit.RECORD }.values
        assertEquals(WorkoutFit.stamp(start), first[253])
        assertEquals(WorkoutFit.semicircles(52.0), first[0])
        assertEquals(52.0, first[0]!! * 180.0 / (1L shl 31), 1e-6)
        assertEquals(120L, first[3])
        assertEquals(85L, first[4])
        val session = fit.messages.single { it.global == WorkoutFit.SESSION }.values
        assertEquals(1L, session[5]) // running
        assertEquals(300_000L, session[9]) // 3 km in cm
        assertEquals(1_200_000L, session[8])
        assertEquals(2L, session[26])
        assertEquals(4L, fit.messages.first { it.global == WorkoutFit.FILE_ID }.values[0]) // activity file
    }

    @Test fun fitWithoutRouteLeavesPositionsOut() {
        val fit = FitRead.parse(WorkoutFit.write(track(withRoute = false)))
        assertEquals(121, fit.count(WorkoutFit.RECORD))
        val r = fit.messages.first { it.global == WorkoutFit.RECORD }.values
        assertNull(r[0])
        assertNotNull(r[3])
    }

    /**
     * What Strava's and Garmin Connect's uploads read of an activity file: file_id first (activity, a manufacturer
     * that is allowed for devices of others: 255 development, a product, a serial, time_created); the timer start
     * before the records; records with rising timestamps inside the workout, each with position, heart rate and
     * distance; laps, then the session (start, sport, times, laps), then the activity (one session) last.
     */
    @Test fun fitHasWhatStravaAndGarminConnectRead() {
        val t = track()
        val fit = FitRead.parse(WorkoutFit.write(t))
        val first = fit.messages.first()
        assertEquals(WorkoutFit.FILE_ID, first.global)
        assertEquals(4L, first.values[0]) // type activity
        assertEquals(255L, first.values[1]) // manufacturer development
        assertNotNull(first.values[2]) // product
        assertNotNull(first.values[3]) // serial number
        assertEquals(WorkoutFit.stamp(start), first.values[4]) // time_created

        val order = fit.messages.map { it.global }
        val events = fit.messages.filter { it.global == WorkoutFit.EVENT }.map { it.values }
        assertEquals(listOf(0L, 0L), listOf(events.first()[0], events.first()[1])) // timer start
        assertEquals(listOf(0L, 4L), listOf(events.last()[0], events.last()[1])) // timer stop all
        assertTrue(order.indexOf(WorkoutFit.EVENT) < order.indexOf(WorkoutFit.RECORD))

        val records = fit.messages.filter { it.global == WorkoutFit.RECORD }.map { it.values }
        val times = records.map { it[253]!! }
        assertTrue("timestamps rise", times.zipWithNext().all { (a, b) -> b > a })
        assertTrue(times.first() >= WorkoutFit.stamp(start) && times.last() <= WorkoutFit.stamp(t.endMs))
        assertTrue("position, heart rate and distance on every record", records.all { it[0] != null && it[1] != null && it[3] != null && it[5] != null })
        assertTrue(records.map { it[5]!! }.zipWithNext().all { (a, b) -> b >= a })

        val laps = fit.messages.filter { it.global == WorkoutFit.LAP }.map { it.values }
        assertTrue(order.lastIndexOf(WorkoutFit.RECORD) < order.indexOf(WorkoutFit.LAP))
        laps.forEachIndexed { i, l ->
            assertEquals(i.toLong(), l[254])
            assertNotNull(l[253]); assertNotNull(l[2]); assertNotNull(l[7]); assertNotNull(l[8])
            assertEquals(1L, l[25])
        }
        assertEquals(WorkoutFit.stamp(start), laps.first()[2])

        val session = fit.messages.single { it.global == WorkoutFit.SESSION }.values
        assertTrue(order.lastIndexOf(WorkoutFit.LAP) < order.indexOf(WorkoutFit.SESSION))
        assertEquals(listOf(8L, 1L), listOf(session[0], session[1])) // event session, stop
        assertEquals(WorkoutFit.stamp(start), session[2])
        assertEquals(WorkoutFit.stamp(t.endMs), session[253])
        assertEquals(listOf(1L, 0L), listOf(session[5], session[6])) // running, generic
        assertEquals(1_200_000L, session[7])
        assertEquals(listOf(0L, laps.size.toLong()), listOf(session[25], session[26]))
        assertEquals(150L, session[16]); assertEquals(172L, session[17])

        val activity = fit.messages.last()
        assertEquals(WorkoutFit.ACTIVITY, activity.global)
        assertEquals(1L, activity.values[1]) // one session
        assertEquals(listOf(26L, 1L), listOf(activity.values[3], activity.values[4])) // event activity, stop
        assertEquals(session[8], activity.values[0])
    }

    /** The watch's sports as the FIT sport and sub sport the sites map to their own (Run, Walk, Ride, Swim, Hike, Workout). */
    @Test fun fitSportsAsTheSitesReadThem() {
        val expected = mapOf(
            1 to (1L to 0L), 2 to (1L to 1L), 4 to (1L to 3L), 5 to (11L to 0L), 8 to (2L to 0L), 9 to (5L to 17L),
            10 to (5L to 18L), 11 to (10L to 0L), 12 to (17L to 0L), 99 to (0L to 0L),
        )
        expected.forEach { (sport, pair) ->
            val w = run.copy(sport = sport)
            val fit = FitRead.parse(WorkoutFit.write(WorkoutTrack.of(w, emptyList(), samples.map { it.copy(sport = sport) }, emptyList())))
            val session = fit.messages.single { it.global == WorkoutFit.SESSION }.values
            assertEquals("sport $sport", pair, session[5] to session[6])
            assertEquals("lap sport $sport", pair.first, fit.messages.single { it.global == WorkoutFit.LAP }.values[25])
        }
    }

    /** A workout without samples or route (a gym session) still has a start and an end record, and one lap. */
    @Test fun fitWithoutSamplesStillHasATimeLine() {
        val t = WorkoutTrack.of(run, emptyList(), emptyList(), emptyList())
        val fit = FitRead.parse(WorkoutFit.write(t))
        val records = fit.messages.filter { it.global == WorkoutFit.RECORD }.map { it.values }
        assertEquals(listOf(WorkoutFit.stamp(start), WorkoutFit.stamp(t.endMs)), records.map { it[253] })
        assertEquals(listOf(0L, 300_000L), records.map { it[5] })
        assertEquals(1, fit.count(WorkoutFit.LAP))
        assertEquals(1, fit.count(WorkoutFit.SESSION))
    }
}

/** Reads a FIT file back: checks both CRCs and gives each message's fields (invalid values as null). Normal headers only. */
internal object FitRead {
    class Message(val global: Int, val values: Map<Int, Long?>)
    class File(val dataSize: Int, val messages: List<Message>) { fun count(global: Int) = messages.count { it.global == global } }

    fun parse(b: ByteArray): File {
        fun u(i: Int) = b[i].toLong() and 0xFF
        val headerSize = u(0).toInt()
        assertEquals(14, headerSize)
        assertEquals(u(12) or (u(13) shl 8), FitEncoder.crc(b, 0, 12).toLong())
        val size = (u(4) or (u(5) shl 8) or (u(6) shl 16) or (u(7) shl 24)).toInt()
        assertEquals(b.size, headerSize + size + 2)
        val end = headerSize + size
        assertEquals(u(end) or (u(end + 1) shl 8), FitEncoder.crc(b, 0, end).toLong())
        class Def(val global: Int, val fields: List<Triple<Int, Int, Int>>)
        val defs = HashMap<Int, Def>()
        val out = mutableListOf<Message>()
        var i = headerSize
        while (i < end) {
            val h = u(i++).toInt()
            assertEquals("compressed or developer headers are not written", 0, h and 0xA0)
            val local = h and 0x0F
            if (h and 0x40 != 0) {
                i++ // reserved
                assertEquals(0L, u(i++)) // little endian
                val global = (u(i) or (u(i + 1) shl 8)).toInt(); i += 2
                val n = u(i++).toInt()
                defs[local] = Def(global, List(n) { Triple(u(i + 3 * it).toInt(), u(i + 3 * it + 1).toInt(), u(i + 3 * it + 2).toInt()) })
                i += 3 * n
            } else {
                val d = defs[local] ?: error("data before definition")
                val values = LinkedHashMap<Int, Long?>()
                d.fields.forEach { (num, sz, type) ->
                    var v = 0L
                    for (k in 0 until sz) v = v or (u(i + k) shl (8 * k))
                    i += sz
                    val t = FitType.entries.first { it.code == type }
                    values[num] = if (v == t.invalid) null else if (t == FitType.SINT32) v.toInt().toLong() else v
                }
                out += Message(d.global, values)
            }
        }
        assertEquals(end, i)
        return File(size, out)
    }
}
